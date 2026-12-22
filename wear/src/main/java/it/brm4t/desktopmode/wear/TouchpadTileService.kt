package it.brm4t.desktopmode.wear

import androidx.concurrent.futures.SuspendToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers

/**
 * Tessera "FDC Telecomando", a portata di mano scorrendo dal quadrante:
 * - Touchpad / Puntatore: aprono il touchpad, senza o con il giroscopio;
 * - ⏯, Vol −, Vol +: comandi diretti al telefono, senza aprire l'app.
 *
 * I tre comandi diretti usano un LoadAction: il tocco fa richiedere di nuovo la tessera e
 * in [onTileRequest] arriva l'id del pulsante toccato; mandiamo il comando e ridisegniamo.
 */
class TouchpadTileService : TileService() {

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        // Fuori dal thread principale: sendOnce aspetta il Bluetooth.
        SuspendToFutureAdapter.launchFuture(Dispatchers.IO) {
            when (requestParams.currentState.lastClickableId) {
                ID_PLAY -> PointerSender.sendOnce(applicationContext, PointerSender.PLAY_PAUSE)
                ID_VOL_UP -> PointerSender.sendOnce(applicationContext, PointerSender.VOLUME_UP)
                ID_VOL_DOWN -> PointerSender.sendOnce(applicationContext, PointerSender.VOLUME_DOWN)
            }
            TileBuilders.Tile.Builder()
                .setResourcesVersion(RESOURCES_VERSION)
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout()))
                .build()
        }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> =
        SuspendToFutureAdapter.launchFuture {
            ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION).build()
        }

    private fun layout(): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(button(ID_TOUCHPAD, "Touchpad", 130f, 44f, 15f, BLUE, open(gyro = false)))
            .addContent(spacer())
            .addContent(button(ID_GYRO, "Puntatore", 130f, 44f, 15f, PURPLE, open(gyro = true)))
            .addContent(spacer())
            .addContent(
                LayoutElementBuilders.Row.Builder()
                    .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                    .addContent(button(ID_VOL_DOWN, "Vol −", 50f, 50f, 13f, GRAY, reload()))
                    .addContent(hSpacer())
                    .addContent(button(ID_PLAY, "⏯", 50f, 50f, 20f, GRAY, reload()))
                    .addContent(hSpacer())
                    .addContent(button(ID_VOL_UP, "Vol +", 50f, 50f, 13f, GRAY, reload()))
                    .build(),
            )
            .build()

    private fun button(
        id: String,
        label: String,
        width: Float,
        height: Float,
        textSize: Float,
        color: Int,
        action: ActionBuilders.Action,
    ): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Box.Builder()
            .setWidth(dp(width))
            .setHeight(dp(height))
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(argb(color))
                            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(height / 2)).build())
                            .build(),
                    )
                    .setClickable(ModifiersBuilders.Clickable.Builder().setId(id).setOnClick(action).build())
                    .build(),
            )
            .addContent(
                LayoutElementBuilders.Text.Builder()
                    .setText(label)
                    .setFontStyle(
                        LayoutElementBuilders.FontStyle.Builder()
                            .setSize(sp(textSize))
                            .setColor(argb(WHITE))
                            .build(),
                    )
                    .build(),
            )
            .build()

    private fun spacer() = LayoutElementBuilders.Spacer.Builder().setHeight(dp(6f)).build()
    private fun hSpacer() = LayoutElementBuilders.Spacer.Builder().setWidth(dp(6f)).build()

    /** Apre il touchpad (se è già aperto cambia solo modalità, vedi MainActivity.onNewIntent). */
    private fun open(gyro: Boolean): ActionBuilders.Action =
        ActionBuilders.LaunchAction.Builder()
            .setAndroidActivity(
                ActionBuilders.AndroidActivity.Builder()
                    .setPackageName(packageName)
                    .setClassName(MainActivity::class.java.name)
                    .addKeyToExtraMapping(
                        MainActivity.EXTRA_GYRO,
                        ActionBuilders.AndroidBooleanExtra.Builder().setValue(gyro).build(),
                    )
                    .build(),
            )
            .build()

    private fun reload(): ActionBuilders.Action = ActionBuilders.LoadAction.Builder().build()

    private companion object {
        const val RESOURCES_VERSION = "1"

        const val ID_TOUCHPAD = "touchpad"
        const val ID_GYRO = "gyro"
        const val ID_PLAY = "play"
        const val ID_VOL_UP = "vol_up"
        const val ID_VOL_DOWN = "vol_down"

        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLUE = 0xFF1E5AA8.toInt()
        const val PURPLE = 0xFF6A3FA0.toInt()
        const val GRAY = 0xFF3A3A3A.toInt()
    }
}
