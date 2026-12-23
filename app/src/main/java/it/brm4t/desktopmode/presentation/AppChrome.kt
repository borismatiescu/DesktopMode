package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.ui.hoverClickable
import it.brm4t.desktopmode.ui.theme.Fdc

/*
 * Pezzi comuni delle app interne (File, Archivio, PDF, Note, Terminale, ...): prima ogni app
 * aveva il suo pulsante (ToolButton, FireButton, PdfButton, TermButton), la sua barra alta 36,
 * 40 o 48 e il suo "Cartella vuota" in un angolo. Colori e misure vengono da [Fdc].
 */

/** Barra strumenti di un'app: alta 40, fondo dell'app con una linea sottile sotto. */
@Composable
fun AppToolbar(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .drawBehind {
                drawRect(Fdc.Line, topLeft = Offset(0f, size.height - 1.dp.toPx()), size = Size(size.width, 1.dp.toPx()))
            }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        content = content,
    )
}

/**
 * Pulsante della barra strumenti: icona, scritta o entrambe. Velo al passaggio del mouse;
 * [primary] = pieno col colore d'accento (l'azione principale). Si allarga quanto serve
 * (prima "⏏ Espelli" stava in un quadrato di 32 e veniva tagliato).
 */
@Composable
fun ToolButton(
    icon: ImageVector?,
    label: String? = null,
    enabled: Boolean = true,
    primary: Boolean = false,
    active: Boolean = false,
    description: String? = label,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> Fdc.Text3.copy(alpha = 0.6f)
        primary -> Color.White
        active -> Fdc.accent
        else -> Fdc.Text2
    }
    Row(
        Modifier
            .sizeIn(minWidth = 32.dp, minHeight = 30.dp)
            .hoverClickable(
                shape = Fdc.R6,
                rest = if (primary) Fdc.accentFill else Color.Transparent,
                hover = if (primary) Fdc.accentFill.copy(alpha = 0.85f) else Fdc.Hover,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = if (label != null) 10.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) Icon(icon, contentDescription = if (label == null) description else null, tint = tint, modifier = Modifier.size(16.dp))
        if (icon != null && label != null) Spacer(Modifier.width(6.dp))
        if (label != null) {
            Text(
                label,
                color = if (primary) Color.White else if (enabled) Fdc.Text else Fdc.Text3,
                fontSize = 12.sp,
                fontWeight = if (primary) FontWeight.SemiBold else null,
                maxLines = 1,
            )
        }
    }
}

/** Chip di scelta (cartelle, filtri, ordinamento): scelto = velo d'accento con bordo. */
@Composable
fun AppChip(label: String, selected: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val shape = Fdc.R6
    Row(
        Modifier
            .hoverClickable(shape = shape, rest = if (selected) Fdc.accentSoft else Fdc.Raised, onClick = onClick)
            .then(if (selected) Modifier.border(1.dp, Fdc.accent.copy(alpha = 0.5f), shape) else Modifier)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (selected) Fdc.Text else Fdc.Text2, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, color = if (selected) Fdc.Text else Fdc.Text2, fontSize = 12.sp, maxLines = 1)
    }
}

/** Stato vuoto: icona in un cerchio, titolo, spiegazione e azioni facoltative, al centro. */
@Composable
fun EmptyState(icon: ImageVector, title: String, detail: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(Fdc.Raised), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Fdc.Text3, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text(title, color = Fdc.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        if (detail != null) {
            Spacer(Modifier.height(4.dp))
            Text(detail, color = Fdc.Text3, fontSize = 12.sp, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
    }
}

/** Icona di un file in elenco, per tipo (prima emoji 📁 🖼 🎬 📕, diverse da telefono a telefono). */
fun fileIcon(file: java.io.File): ImageVector = when {
    file.isDirectory -> it.brm4t.desktopmode.ui.FdcIcons.Folder
    else -> when (FileKind.of(file)) {
        FileKind.IMAGE -> it.brm4t.desktopmode.ui.FdcIcons.Image
        FileKind.MEDIA -> it.brm4t.desktopmode.ui.FdcIcons.Film
        FileKind.TEXT -> it.brm4t.desktopmode.ui.FdcIcons.Note
        FileKind.APK -> it.brm4t.desktopmode.ui.FdcIcons.Download
        FileKind.HTML -> it.brm4t.desktopmode.ui.FdcIcons.Globe
        FileKind.PDF -> it.brm4t.desktopmode.ui.FdcIcons.Doc
        FileKind.ZIP -> it.brm4t.desktopmode.ui.FdcIcons.Zip
        FileKind.TRACK -> it.brm4t.desktopmode.ui.FdcIcons.Gamepad
        FileKind.OTHER -> it.brm4t.desktopmode.ui.FdcIcons.File
    }
}

/** Colore dell'icona di un file: cartelle gialle, il resto grigio (come i gestori file dei PC). */
fun fileIconTint(file: java.io.File): Color = if (file.isDirectory) Color(0xFFF2B84B) else Fdc.Text2
