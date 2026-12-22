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

/**
 * Tessera "FDC Telecomando", a portata di mano scorrendo dal quadrante: apre il touchpad
 * senza (Touchpad) o con il giroscopio (Puntatore).
 *
 * Niente pulsanti che mandano comandi direttamente dalla tessera (play/pausa, volume):
 * provati con un LoadAction, ma l'host tessere di Xiaomi non richiama la nostra app al tocco.
 * Play/pausa sta sul tasto fisico in basso, col touchpad aperto.
 */
class TouchpadTileService : TileService() {

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        SuspendToFutureAdapter.launchFuture {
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
            .addContent(button(ID_TOUCHPAD, "Touchpad", BLUE, open(gyro = false)))
            .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(10f)).build())
            .addContent(button(ID_GYRO, "Puntatore", PURPLE, open(gyro = true)))
            .build()

    private fun button(
        id: String,
        label: String,
        color: Int,
        action: ActionBuilders.Action,
    ): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Box.Builder()
            .setWidth(dp(BUTTON_WIDTH))
            .setHeight(dp(BUTTON_HEIGHT))
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(argb(color))
                            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(BUTTON_HEIGHT / 2)).build())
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
                            .setSize(sp(16f))
                            .setColor(argb(WHITE))
                            .build(),
                    )
                    .build(),
            )
            .build()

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

    private companion object {
        const val RESOURCES_VERSION = "1"

        const val ID_TOUCHPAD = "touchpad"
        const val ID_GYRO = "gyro"

        const val BUTTON_WIDTH = 140f
        const val BUTTON_HEIGHT = 52f

        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLUE = 0xFF1E5AA8.toInt()
        const val PURPLE = 0xFF6A3FA0.toInt()
    }
}
