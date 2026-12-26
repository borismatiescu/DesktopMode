package it.brm4t.desktopmode.ui

import android.view.Surface
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInBack
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import it.brm4t.desktopmode.desktop.DisplaySettings
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Movimenti dell'interfaccia del telefono, nello stile del Material 3 Expressive: molle che
 * arrivano un po' oltre, rimbalzano e si fermano; entrate a cascata, uscite con rincorsa.
 * Si scelgono nelle ⚙ (Elastiche / Semplici / Nessuna, e la velocità).
 *
 * Costo: ogni gruppo di tasti ha UNA sola animazione (un "orologio" 0..1) e ogni tasto ne ricava
 * il suo movimento dentro graphicsLayer, cioè solo in fase di disegno: niente ricomposizione né
 * nuova disposizione a ogni fotogramma (prima ogni tasto aveva tre animazioni e lo scorrimento
 * spostava il layout: sui telefoni medi, es. Galaxy A36, scattava).
 */
internal object FdcMotion {
    /**
     * Molla smorzata come curva di [tween] (così si può ritardare, cosa che spring() non fa):
     * supera l'arrivo di circa il 18%, torna indietro e si assesta.
     */
    val Bounce = Easing { t ->
        if (t >= 1f) 1f else 1f - exp(-5.5f * t) * cos(10f * t)
    }

    private val style get() = DisplaySettings.phoneMotion
    val off: Boolean get() = style == DisplaySettings.PhoneMotion.OFF
    val bouncy: Boolean get() = style == DisplaySettings.PhoneMotion.BOUNCY

    /** Durata con la velocità scelta; 0 con le animazioni spente. */
    private fun ms(base: Int): Int = if (off) 0 else (base * DisplaySettings.motionSpeed.factor).roundToInt()

    /** Entrata di un tasto (lenta con le elastiche: il rimbalzo si deve vedere). */
    val enterMs: Int get() = ms(if (bouncy) 720 else 300)
    /** Uscita di un tasto. */
    val exitMs: Int get() = ms(if (bouncy) 340 else 200)
    /** Ritardo tra un tasto e il successivo (niente cascata con le semplici). */
    val staggerMs: Int get() = if (bouncy) ms(80) else 0
    val enterEasing: Easing get() = if (bouncy) Bounce else FastOutSlowInEasing
    val exitEasing: Easing get() = if (bouncy) EaseInBack else FastOutLinearInEasing

    /** Barra multimediale: cade dall'alto (rimbalzando con le elastiche) e risale. */
    val dropMs: Int get() = ms(if (bouncy) 460 else 220)
    val liftMs: Int get() = ms(180)

    /** Tastiera PC: sale e riscende (mai elastica). */
    val panelInMs: Int get() = ms(260)
    val panelOutMs: Int get() = ms(200)
}

/** Avanzamento 0..1 di un pezzo lungo [duration] iniziato [elapsed] ms fa. */
private fun progress(elapsed: Float, duration: Int): Float =
    if (duration <= 0) 1f else (elapsed / duration).coerceIn(0f, 1f)

/**
 * Orologio di un gruppo di tasti che entra o esce insieme (dentro AnimatedContent/AnimatedVisibility).
 * Da qui [cascade] e [pop] ricavano la posizione di ogni tasto.
 */
internal class MotionGroup(
    private val clock: State<Float>,
    private val visible: () -> Boolean,
    private val enterTotal: Int,
    private val exitTotal: Int,
    val enterDelay: Int,
    val enterMs: Int,
    val exitMs: Int,
    val stagger: Int,
    val enterEasing: Easing,
    val exitEasing: Easing,
    val bouncy: Boolean,
) {
    val entering: Boolean get() = visible()
    /** Millisecondi passati dall'inizio dell'entrata o dell'uscita. */
    val elapsed: Float get() = if (entering) clock.value * enterTotal else (1f - clock.value) * exitTotal
}

/**
 * [items] = quanti tasti ci sono (per sapere quando finisce l'ultimo); [enterDelay] = attesa prima
 * del primo (es. che i tasti della pagina di prima siano quasi usciti).
 */
@Composable
internal fun AnimatedVisibilityScope.rememberMotionGroup(items: Int, enterDelay: Int = 0): MotionGroup {
    val enterMs = FdcMotion.enterMs
    val exitMs = FdcMotion.exitMs
    val stagger = FdcMotion.staggerMs
    val delay = if (FdcMotion.off) 0 else enterDelay
    val last = (items - 1).coerceAtLeast(0)
    val enterTotal = delay + last * stagger + enterMs
    val exitTotal = last * (stagger / 2) + exitMs
    val clock = transition.animateFloat(
        transitionSpec = {
            val total = if (targetState == EnterExitState.Visible) enterTotal else exitTotal
            if (total <= 0) snap() else tween(total, easing = LinearEasing)
        },
        label = "motion",
    ) { if (it == EnterExitState.Visible) 1f else 0f }
    return MotionGroup(
        clock, { transition.targetState == EnterExitState.Visible }, enterTotal, exitTotal,
        delay, enterMs, exitMs, stagger, FdcMotion.enterEasing, FdcMotion.exitEasing, FdcMotion.bouncy,
    )
}

/**
 * Entrata a cascata da sinistra (con rimbalzo e un filo di zoom con le elastiche) e uscita verso
 * sinistra con rincorsa. [index] = posizione nel gruppo (0 entra per primo ed esce per primo).
 */
internal fun Modifier.cascade(g: MotionGroup, index: Int): Modifier = graphicsLayer {
    val el = g.elapsed
    if (g.entering) {
        val t = progress(el - g.enterDelay - index * g.stagger, g.enterMs)
        val e = g.enterEasing.transform(t)
        translationX = -(1f - e) * size.width * 2f
        val s = if (g.bouncy) 0.4f + 0.6f * e else 1f
        scaleX = s
        scaleY = s
        alpha = (t * 3f).coerceIn(0f, 1f)
    } else {
        val t = progress(el - index * (g.stagger / 2), g.exitMs)
        val e = g.exitEasing.transform(t)
        translationX = -e * size.width * 2f
        val s = if (g.bouncy) 1f - 0.4f * e else 1f
        scaleX = s
        scaleY = s
        alpha = 1f - t
    }
}

/** Comparsa "a schiocco" sul posto (le voci dentro un riquadro che sta già entrando). */
internal fun Modifier.pop(g: MotionGroup, index: Int): Modifier = graphicsLayer {
    if (g.entering) {
        val t = progress(g.elapsed - g.enterDelay - index * g.stagger, g.enterMs)
        val s = if (g.bouncy) 0.2f + 0.8f * g.enterEasing.transform(t) else 1f
        scaleX = s
        scaleY = s
        alpha = (t * 4f).coerceIn(0f, 1f)
    } else {
        alpha = 1f - progress(g.elapsed, g.exitMs / 2)
    }
}

/**
 * Barra multimediale (tasto ♪): tutti i tasti insieme cadono dall'alto (e rimbalzano con le
 * elastiche); chiudendo risalgono e spariscono. Lo spazio della barra si apre e si chiude in un
 * colpo solo: allungarla un po' alla volta ridisponeva a ogni fotogramma anche il touchpad sotto.
 */
@Composable
internal fun DropDownVisibility(visible: Boolean, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(visible) }
    val drop = remember { Animatable(if (visible) 1f else 0f) }
    LaunchedEffect(visible) {
        if (visible) {
            shown = true
            val d = FdcMotion.dropMs
            if (d <= 0) drop.snapTo(1f) else drop.animateTo(1f, tween(d, easing = if (FdcMotion.bouncy) FdcMotion.Bounce else FastOutSlowInEasing))
        } else {
            val d = FdcMotion.liftMs
            if (d <= 0) drop.snapTo(0f) else drop.animateTo(0f, tween(d, easing = FastOutLinearInEasing))
            shown = false
        }
    }
    if (!shown) return
    Box(
        Modifier.graphicsLayer {
            val v = drop.value
            translationY = -(1f - v) * size.height * 1.3f
            alpha = (v * 2f).coerceIn(0f, 1f)
        },
    ) { content() }
}

/**
 * Pannello che sale dal basso e riscende (tastiera PC). Sempre movimento normale, senza rimbalzo
 * anche con le elastiche (una tastiera che rimbalza disturba); durata secondo la velocità scelta.
 * [shown] resta true finché l'uscita non è finita: va usato al posto di "aperta" per decidere se
 * comporre il pannello. [layer] lo sposta solo in disegno (lo spazio si prende e si lascia in un colpo).
 */
internal class RiseState(private val progress: Animatable<Float, *>, initiallyShown: Boolean) {
    var shown by mutableStateOf(initiallyShown)
        internal set

    val layer: Modifier = Modifier.graphicsLayer {
        val v = progress.value
        if (v == 1f) return@graphicsLayer
        translationY = (1f - v) * size.height
        alpha = (v * 2f).coerceIn(0f, 1f)
    }
}

@Composable
internal fun rememberRise(visible: Boolean): RiseState {
    val progress = remember { Animatable(if (visible) 1f else 0f) }
    val state = remember { RiseState(progress, visible) }
    LaunchedEffect(visible) {
        if (visible) {
            state.shown = true
            val d = FdcMotion.panelInMs
            if (d <= 0) progress.snapTo(1f) else progress.animateTo(1f, tween(d, easing = FastOutSlowInEasing))
        } else {
            val d = FdcMotion.panelOutMs
            if (d <= 0) progress.snapTo(0f) else progress.animateTo(0f, tween(d, easing = FastOutLinearInEasing))
            state.shown = false
        }
    }
    return state
}

/**
 * Rotazione del telefono: la schermata nuova parte un po' girata "indietro" (come se non avesse
 * ancora finito di seguire il telefono), rimpicciolita e trasparente, poi si raddrizza con il
 * rimbalzo. Capovolgendo (180°) solo zoom; con le animazioni semplici solo zoom e dissolvenza.
 * Va intorno a tutta la pagina.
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
        direction = if (!FdcMotion.bouncy) 0f else when ((rotation - lastRotation).mod(4)) {
            1 -> -1f
            3 -> 1f
            else -> 0f
        }
        lastRotation = rotation
        val d = FdcMotion.enterMs
        if (d <= 0) return@LaunchedEffect
        progress.snapTo(0f)
        progress.animateTo(1f, tween(d, easing = FdcMotion.enterEasing))
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val p = progress.value
            // Finita l'animazione niente livello trasformato (costo zero).
            if (p == 1f) return@graphicsLayer
            rotationZ = direction * 16f * (1f - p)
            val s = 0.84f + 0.16f * p
            scaleX = s
            scaleY = s
            alpha = (p * 2.5f).coerceIn(0f, 1f)
        },
    ) { content() }
}
