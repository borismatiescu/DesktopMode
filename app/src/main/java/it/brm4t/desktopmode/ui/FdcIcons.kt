package it.brm4t.desktopmode.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Icone dell'interfaccia, tutte nello stesso stile: contorno su una griglia di 24, tratto 1,8,
 * estremi arrotondati. Prima al loro posto c'erano caratteri Unicode ed emoji (— □ ✕ ⚙ ♪ 📁 ▶❚❚),
 * che cambiano aspetto col font del telefono e non si allineano fra loro.
 *
 * Disegnate qui come percorsi SVG (nessuna libreria di icone: la "extended" di Material pesa
 * qualche MB). Si colorano con il tint di Icon, come le altre.
 */
object FdcIcons {
    val Minimize by icon("M5 12h14")
    val Maximize by icon(rect(5f, 5f, 14f, 14f, 2f))
    val Restore by icon(rect(5f, 8f, 11f, 11f, 2f), "M9 5h8a2 2 0 0 1 2 2v8")
    val Close by icon("M6 6l12 12M18 6L6 18")
    val Swap by icon("M4 8h14l-3-3M20 16H6l3 3")
    val Back by icon("M15 5l-7 7 7 7")
    val Forward by icon("M9 5l7 7-7 7")
    val Up by icon("M12 19V5M5 12l7-7 7 7")
    val Down by icon("M12 5v14M5 12l7 7 7-7")
    val ArrowLeft by icon("M19 12H5M11 6l-6 6 6 6")
    val ArrowRight by icon("M5 12h14M13 6l6 6-6 6")
    val ChevronUp by icon("M6 15l6-6 6 6")
    val ChevronDown by icon("M6 9l6 6 6-6")
    val Reload by icon("M20 11a8 8 0 1 0-2.3 5.7M20 4v7h-7")
    val Search by icon(circle(11f, 11f, 6.5f), "M16 16l4 4")
    val Settings by icon("M4 7h10M18 7h2M4 17h4M12 17h8", circle(16f, 7f, 2f), circle(10f, 17f, 2f))
    val Bell by icon("M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15z", "M10 20.5a2 2 0 0 0 4 0")
    val Volume by icon(SPEAKER, "M16.5 9a4 4 0 0 1 0 6M19 6.5a8 8 0 0 1 0 11")
    val VolumeDown by icon(SPEAKER, "M17 12h4")
    val VolumeUp by icon(SPEAKER, "M17 12h4M19 10v4")
    val Mute by icon(SPEAKER, "M17 10l4 4M21 10l-4 4")
    val Folder by icon("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z")
    val File by icon("M7 3h7l5 5v13H7z", "M14 3v5h5")
    val Doc by icon("M7 3h7l5 5v13H7z", "M14 3v5h5M10 13h6M10 17h6")
    val Image by icon(rect(3f, 5f, 18f, 14f, 2f), circle(9f, 10f, 1.6f), "M4 18l5-5 4 4 3-3 4 4")
    val Zip by icon(rect(4f, 4f, 16f, 16f, 2f), "M12 4v2M12 8v2M12 12v2", rect(10.5f, 14f, 3f, 3f, 0.5f))
    val Film by icon(rect(3f, 5f, 18f, 14f, 2f), "M10 9l5 3-5 3z")
    val Music by icon("M9 18V6l10-2v12", circle(7f, 18f, 2f), circle(17f, 16f, 2f))
    val Globe by icon(circle(12f, 12f, 8.5f), "M3.5 12h17M12 3.5c2.5 2.5 3.5 5.5 3.5 8.5s-1 6-3.5 8.5c-2.5-2.5-3.5-5.5-3.5-8.5s1-6 3.5-8.5z")
    val Note by icon("M6 4h12v16H6z", "M9 9h6M9 13h6M9 17h3")
    val Play by icon(fill = listOf("M8 5.5l10.5 6.5L8 18.5z"))
    val Pause by icon("M8.5 5.5v13M15.5 5.5v13")
    val PlayPause by icon("M14.5 6v12M19 6v12", fill = listOf("M3 6l8 6-8 6z"))
    val Previous by icon("M6.5 6v12", fill = listOf("M18 6l-8 6 8 6z"))
    val Next by icon("M17.5 6v12", fill = listOf("M6 6l8 6-8 6z"))
    val Rewind by icon("M11 17l-5-5 5-5M18 17l-5-5 5-5")
    val FastForward by icon("M13 17l5-5-5-5M6 17l5-5-5-5")
    val Power by icon("M12 3v8", "M6.3 7a8 8 0 1 0 11.4 0")
    val Lock by icon(rect(5f, 11f, 14f, 9f, 2f), "M8 11V8a4 4 0 0 1 8 0v3")
    val Plus by icon("M12 5v14M5 12h14")
    val Shift by icon("M12 4l8 8h-4v7H8v-7H4z")
    val Backspace by icon("M9 5h11v14H9l-6-7z", "M12 9l5 6M17 9l-5 6")
    val Enter by icon("M19 5v7H6", "M10 8l-4 4 4 4")
    val Keyboard by icon(rect(2f, 6f, 20f, 12f, 2f), "M6 10h.01M10 10h.01M14 10h.01M18 10h.01M7 14h10")
    val Windows by icon(rect(4f, 4f, 7f, 7f, 1.5f), rect(13f, 4f, 7f, 7f, 1.5f), rect(4f, 13f, 7f, 7f, 1.5f), rect(13f, 13f, 7f, 7f, 1.5f))
    val Exit by icon("M14 4h4a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-4M10 16l-4-4 4-4M6 12h10")
    val Pointer by icon("M5 3l14 7-6 2-2 6z")
    val Terminal by icon(rect(3f, 4f, 18f, 16f, 2f), "M7 9l3 3-3 3M12 15h5")
    val Trash by icon("M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13")
    val Copy by icon(rect(8f, 8f, 12f, 12f, 2f), "M16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2")
    val Paste by icon(rect(5f, 5f, 14f, 16f, 2f), "M9 5V4a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v1M9 11h6M9 15h4")
    val Eject by icon("M5 14l7-8 7 8z", "M5 18h14")
    val Usb by icon("M12 3v14M9 6l3-3 3 3M8 10v2l4 2M16 9v3l-4 2", circle(12f, 19f, 2f))
    val Wallpaper by icon(rect(3f, 4f, 18f, 13f, 2f), "M8 21h8M12 17v4")
    val Widget by icon(rect(4f, 4f, 7f, 9f, 2f), rect(13f, 4f, 7f, 5f, 2f), rect(13f, 11f, 7f, 9f, 2f), rect(4f, 15f, 7f, 5f, 2f))
    val Sort by icon("M7 4v16M4 17l3 3 3-3M14 6h6M14 12h4M14 18h2")
    val Check by icon("M5 12l5 5 9-10")
    val Mic by icon(rect(9f, 3f, 6f, 11f, 3f), "M5 11a7 7 0 0 0 14 0M12 18v3M8 21h8")
    val Pin by icon("M9 4h6l-1 6 3 3H7l3-3z", "M12 13v7")
    val Unpin by icon("M9 4h6l-1 6 3 3H7l3-3z", "M12 13v7M4 4l16 16")
    val Monitor by icon(rect(3f, 5f, 18f, 12f, 2f), "M8 21h8")
    val Download by icon("M12 4v11M7 10l5 5 5-5M5 20h14")
    val Pulse by icon("M3 12h4l2-5 4 10 2-5h6")
    val Temperature by icon("M10 4a2 2 0 0 1 4 0v9.5a4 4 0 1 1-4 0z", "M12 15v-5")
    val Edit by icon("M4 20h4L19 9l-4-4L4 16z", "M13 7l4 4")
    val Info by icon(circle(12f, 12f, 8.5f), "M12 11v5M12 8h.01")
    val More by icon("M6 12h.01M12 12h.01M18 12h.01")
    val NewFolder by icon("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z", "M12 10v6M9 13h6")
    val Fullscreen by icon("M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5")
    val Star by icon("M12 4l2.5 5.2 5.5.8-4 3.9 1 5.6-5-2.7-5 2.7 1-5.6-4-3.9 5.5-.8z")
    val Home by icon("M4 11l8-7 8 7", "M6 9.5V20h12V9.5")
    val Mouse by icon(rect(7f, 3f, 10f, 18f, 5f), "M12 7v3")
    val Gamepad by icon("M7 8h10a4 4 0 0 1 4 4l1 4a2 2 0 0 1-3.5 1.6L16 15H8l-2.5 2.6A2 2 0 0 1 2 16l1-4a4 4 0 0 1 4-4z", "M7 11v3M5.5 12.5h3M16 11.5h.01M18 13.5h.01")
    val Laptop by icon(rect(5f, 5f, 14f, 10f, 1.5f), "M3 18h18")
    val Phone by icon(rect(7f, 3f, 10f, 18f, 2f), "M11 18h2")
    val Tv by icon(rect(3f, 6f, 18f, 12f, 2f), "M9 3l3 3 3-3")
    val Headphones by icon("M4 15v-3a8 8 0 0 1 16 0v3", rect(3f, 14f, 4.5f, 6f, 1.5f), rect(16.5f, 14f, 4.5f, 6f, 1.5f))
    /** Assistente (AI): scintilla grande e piccola, come l'icona dell'app. */
    val Spark by icon("M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9z", "M19 15l.8 2.2L22 18l-2.2.8L19 21l-.8-2.2L16 18l2.2-.8z")
    val Stop by icon(fill = listOf(rect(7f, 7f, 10f, 10f, 2f)))
    val Cast by icon("M3 8V6a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-6", "M3 12a8 8 0 0 1 8 8M3 16a4 4 0 0 1 4 4M3 20h.01")

    private const val SPEAKER = "M4 10v4h4l5 4V6L8 10z"
}

/** Rettangolo con angoli arrotondati, come percorso SVG. */
private fun rect(x: Float, y: Float, w: Float, h: Float, r: Float): String =
    "M${x + r} ${y}h${w - 2 * r}a$r $r 0 0 1 $r ${r}v${h - 2 * r}a$r $r 0 0 1 -$r ${r}h-${w - 2 * r}a$r $r 0 0 1 -$r -${r}v-${h - 2 * r}a$r $r 0 0 1 $r -${r}z"

/** Cerchio, come percorso SVG (due archi). */
private fun circle(cx: Float, cy: Float, r: Float): String =
    "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 -${2 * r} 0z"

/** Icona creata la prima volta che serve: [strokes] a contorno, [fill] pieni. */
private fun icon(vararg strokes: String, fill: List<String> = emptyList()) = lazy {
    val b = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
    strokes.forEach {
        b.addPath(
            pathData = addPathNodes(it),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
    fill.forEach { b.addPath(pathData = addPathNodes(it), fill = SolidColor(Color.Black)) }
    b.build()
}
