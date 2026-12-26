package it.brm4t.desktopmode.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.EaseInBack
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import android.view.Surface
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import kotlin.math.cos
import kotlin.math.exp

/**
 * Movimenti dell'interfaccia del telefono, nello stile del Material 3 Expressive: niente
 * curve "piatte" ma molle che arrivano un po' oltre, rimbalzano e si fermano. Le entrate sono
 * a cascata (un tasto dopo l'altro), le uscite prendono un attimo di rincorsa e vanno via.
 */
internal object FdcMotion {
    /**
     * Molla smorzata come curva di [tween] (così si può ritardare, cosa che spring() non fa):
     * supera l'arrivo di circa il 18%, torna indietro e si assesta.
     */
    val Bounce = Easing { t ->
        if (t >= 1f) 1f else 1f - exp(-5.5f * t) * cos(10f * t)
    }

    /** Durata di un'entrata (lenta: il rimbalzo si deve vedere). */
    const val ENTER_MS = 720
    /** Durata di un'uscita. */
    const val EXIT_MS = 340
    /** Ritardo tra un tasto e il successivo nella cascata. */
    const val STAGGER_MS = 80

    /** Barra che si apre (tasti multimediali): si allunga con il rimbalzo e compare. */
    val barEnter: EnterTransition =
        expandVertically(tween(ENTER_MS, easing = Bounce), expandFrom = Alignment.Top) + fadeIn(tween(260))
    val barExit: ExitTransition =
        shrinkVertically(tween(EXIT_MS, delayMillis = 120, easing = EaseInBack), shrinkTowards = Alignment.Top) +
            fadeOut(tween(EXIT_MS, delayMillis = 60))
}

/**
 * Entrata a cascata da sinistra con rimbalzo (e uscita verso sinistra con rincorsa) per un elemento
 * dentro un AnimatedVisibility/AnimatedContent. [index] = posizione (0 entra per primo);
 * [delayMs] = attesa prima del primo (es. che i tasti vecchi siano quasi usciti).
 */
internal fun Modifier.cascade(scope: AnimatedVisibilityScope, index: Int, delayMs: Int = 0): Modifier = with(scope) {
    val inDelay = delayMs + index * FdcMotion.STAGGER_MS
    val outDelay = index * (FdcMotion.STAGGER_MS / 2)
    animateEnterExit(
        enter = slideInHorizontally(tween(FdcMotion.ENTER_MS, inDelay, FdcMotion.Bounce)) { -it * 2 } +
            scaleIn(tween(FdcMotion.ENTER_MS, inDelay, FdcMotion.Bounce), initialScale = 0.4f) +
            fadeIn(tween(220, inDelay)),
        exit = slideOutHorizontally(tween(FdcMotion.EXIT_MS, outDelay, EaseInBack)) { -it * 2 } +
            scaleOut(tween(FdcMotion.EXIT_MS, outDelay, EaseInBack), targetScale = 0.6f) +
            fadeOut(tween(FdcMotion.EXIT_MS, outDelay)),
    )
}

/**
 * Rotazione del telefono: la schermata nuova parte un po' girata "indietro" (come se non avesse
 * ancora finito di seguire il telefono), rimpicciolita e trasparente, poi si raddrizza con il
 * rimbalzo. Capovolgendo (180°) solo zoom. Va intorno a tutta la pagina.
 */
@Composable
internal fun RotationSettle(content: @Composable () -> Unit) {
    val view = LocalView.current
    // La configurazione cambia con la rotazione: rileggendola si rilegge anche l'angolo dello schermo.
    val config = LocalConfiguration.current
    val rotation = view.display?.rotation ?: Surface.ROTATION_0
    var lastRotation by remember { mutableIntStateOf(rotation) }
    var direction by remember { mutableFloatStateOf(0f) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(config.orientation, rotation) {
        if (rotation == lastRotation) return@LaunchedEffect
        // ROTATION_90 = telefono girato in senso antiorario: il contenuto "in ritardo" è ancora
        // un po' girato in senso antiorario (angolo negativo), e viceversa.
        direction = when ((rotation - lastRotation).mod(4)) {
            1 -> -1f
            3 -> 1f
            else -> 0f
        }
        lastRotation = rotation
        progress.snapTo(0f)
        progress.animateTo(1f, tween(FdcMotion.ENTER_MS, easing = FdcMotion.Bounce))
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val p = progress.value
            rotationZ = direction * 16f * (1f - p)
            val s = 0.84f + 0.16f * p
            scaleX = s
            scaleY = s
            alpha = (p * 2.5f).coerceIn(0f, 1f)
        },
    ) { content() }
}

/** Comparsa "a schiocco" sul posto (le voci dentro un riquadro che sta già entrando). */
internal fun Modifier.pop(scope: AnimatedVisibilityScope, index: Int, delayMs: Int = 0): Modifier = with(scope) {
    val inDelay = delayMs + index * FdcMotion.STAGGER_MS
    animateEnterExit(
        enter = scaleIn(tween(FdcMotion.ENTER_MS, inDelay, FdcMotion.Bounce), initialScale = 0.2f) + fadeIn(tween(200, inDelay)),
        exit = fadeOut(tween(FdcMotion.EXIT_MS / 2)),
    )
}
