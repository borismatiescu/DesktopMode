package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import it.brm4t.desktopmode.ui.theme.Fdc

/**
 * Riquadro "Amici" del menu di Curva sul monitor: il riquadro comune ([PartyFriendsPanel]) coi
 * colori dei kart; i posti liberi li guidano i robot.
 */
@Composable
internal fun KartFriendsPanel(game: KartGame, colors: List<Color>, fs: Float) {
    PartyFriendsPanel(
        owner = game,
        colorOf = { colors.getOrElse(it) { Color.Gray } },
        fs = fs,
        emptySeat = "libero (robot)",
        modifier = Modifier.fillMaxWidth().clip(Fdc.R14).background(Color.White.copy(alpha = 0.05f)).padding((fs * 0.8f).dp),
        onRetry = game::retryParty,
    )
}
