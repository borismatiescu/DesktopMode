package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.ui.QrCode
import it.brm4t.desktopmode.ui.theme.Fdc
import it.brm4t.desktopmode.web.Party
import it.brm4t.desktopmode.web.PartyHost

/**
 * Riquadro "Amici" comune ai giochi party (Curva, mini-app): QR + indirizzo + codice per entrare
 * dal browser, e i posti (nome, ping; "Togli" per mandare via qualcuno, che dovrà rimettere il codice).
 *
 * Mostra la festa solo se è di [owner]: se la tiene un altro gioco lo dice, con "Riprova" ([onRetry]).
 * [colorOf] = colore del posto; [emptySeat] = testo di un posto libero (es. "libero (robot)").
 * Lo sfondo e la misura li decide chi lo usa ([modifier]).
 */
@Composable
internal fun PartyFriendsPanel(
    owner: PartyHost,
    colorOf: (Int) -> Color,
    fs: Float,
    emptySeat: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    header: @Composable () -> Unit = {
        Text("Amici dal browser", color = Fdc.Text, fontSize = (fs * 1.1f).sp, fontWeight = FontWeight.SemiBold)
    },
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy((fs * 0.5f).dp)) {
        header()
        val mine = Party.isOwner(owner)
        val other = Party.owner?.takeIf { Party.active && it !== owner }
        val url = Party.qrUrl
        when {
            other != null -> {
                Text(
                    "Il collegamento per gli amici è usato da «${other.title}»: chiudilo, poi Riprova.",
                    color = Fdc.Warning, fontSize = (fs * 0.85f).sp,
                )
                if (onRetry != null) {
                    Text(
                        "Riprova",
                        color = Fdc.Text, fontSize = (fs * 0.9f).sp,
                        modifier = Modifier.clip(Fdc.R6).background(Color.White.copy(alpha = 0.08f)).clickable(onClick = onRetry)
                            .padding(horizontal = (fs * 0.8f).dp, vertical = (fs * 0.3f).dp),
                    )
                }
            }
            !mine && Party.error != null -> Text(Party.error.orEmpty(), color = Fdc.Danger, fontSize = (fs * 0.85f).sp)
            !mine -> Text("Collegamento chiuso", color = Fdc.Text3, fontSize = (fs * 0.85f).sp)
            url == null -> Text("Collega il telefono al Wi‑Fi (o accendi l'hotspot) per far entrare gli amici.", color = Fdc.Text3, fontSize = (fs * 0.85f).sp)
            else -> Row(horizontalArrangement = Arrangement.spacedBy((fs * 0.9f).dp), verticalAlignment = Alignment.CenterVertically) {
                QrCode(url, Modifier.size((fs * 8.5f).dp))
                Column(verticalArrangement = Arrangement.spacedBy((fs * 0.25f).dp)) {
                    Text("Inquadra il QR, oppure apri", color = Fdc.Text3, fontSize = (fs * 0.8f).sp)
                    Text(Party.shortUrl.orEmpty(), color = Fdc.Text, fontSize = fs.sp, fontFamily = FontFamily.Monospace)
                    Text("e scrivi il codice", color = Fdc.Text3, fontSize = (fs * 0.8f).sp)
                    Text(
                        Party.code, color = Fdc.Text, fontSize = (fs * 2f).sp, fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace, letterSpacing = (fs * 0.3f).sp,
                    )
                    // Link completo (col codice) negli appunti del telefono: si incolla in una chat e
                    // chi lo apre entra senza scrivere niente (stessa rete Wi‑Fi).
                    val context = LocalContext.current
                    Text(
                        "📋 Copia link",
                        color = Fdc.Text, fontSize = (fs * 0.85f).sp,
                        modifier = Modifier.clip(Fdc.R6).background(Color.White.copy(alpha = 0.08f))
                            .clickable {
                                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("Festa", url))
                                android.widget.Toast.makeText(context, "Link copiato: incollalo in una chat", android.widget.Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = (fs * 0.6f).dp, vertical = (fs * 0.25f).dp),
                    )
                }
            }
        }
        if (mine) {
            val players = Party.players
            for (seat in 1..owner.seats.coerceIn(1, Party.MAX_SEATS)) {
                val p = players.firstOrNull { it.seat == seat }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size((fs * 0.65f).dp).clip(CircleShape).background(colorOf(seat).copy(alpha = if (p?.connected == true) 1f else 0.35f)))
                    Spacer(Modifier.width((fs * 0.5f).dp))
                    Text(
                        p?.name ?: emptySeat,
                        color = if (p != null) Fdc.Text else Fdc.Text3,
                        fontSize = (fs * 0.9f).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (p != null) {
                        Text(
                            when {
                                !p.connected -> "scollegato"
                                p.rtt >= 0 -> "${p.rtt} ms"
                                else -> "…"
                            },
                            color = if (!p.connected || p.rtt > 80) Fdc.Warning else Fdc.Text2,
                            fontSize = (fs * 0.8f).sp,
                        )
                        Text(
                            "Togli",
                            color = Fdc.Danger,
                            fontSize = (fs * 0.8f).sp,
                            modifier = Modifier.padding(start = (fs * 0.4f).dp).clip(Fdc.R6).clickable { Party.kick(seat) }
                                .padding(horizontal = (fs * 0.4f).dp, vertical = (fs * 0.15f).dp),
                        )
                    }
                }
            }
            if (Party.waiting > 0) Text("${Party.waiting} in attesa di un posto", color = Fdc.Text3, fontSize = (fs * 0.8f).sp)
        }
    }
}

/** Colore `#rrggbb` di un posto (quello mandato anche alle pagine degli amici). */
internal fun partySeatColor(owner: PartyHost, seat: Int): Color =
    runCatching { Color(android.graphics.Color.parseColor(owner.seatColor(seat))) }.getOrDefault(Color.Gray)
