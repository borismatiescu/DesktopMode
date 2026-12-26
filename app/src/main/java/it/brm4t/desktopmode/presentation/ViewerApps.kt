package it.brm4t.desktopmode.presentation

import android.graphics.ImageDecoder
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import it.brm4t.desktopmode.ui.FdcIcons
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

// ---------------------------------------------------------------- Foto

/** Foto aperta + le altre foto della stessa cartella (per ◀ ▶). */
class ImageState(file: File) {
    var current by mutableStateOf(file)
    val siblings: List<File> by lazy {
        file.parentFile?.listFiles()
            ?.filter { it.isFile && FileKind.of(it) == FileKind.IMAGE }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()
    }

    /** Ingrandimento (1 = foto intera) e spostamento della foto ingrandita, in pixel. */
    var zoom by mutableFloatStateOf(1f)
        private set
    var pan by mutableStateOf(Offset.Zero)

    fun step(delta: Int) {
        val list = siblings
        val i = list.indexOf(current)
        if (i < 0 || list.isEmpty()) return
        current = list[(i + delta + list.size) % list.size]
        zoom = 1f
        pan = Offset.Zero
        cropping = false
    }

    // --- "Usa come sfondo": riquadro con le proporzioni del monitor da spostare sulla foto ---

    var cropping by mutableStateOf(false)
        private set
    /** Centro del riquadro, in frazioni della foto (0..1). */
    var cropCenter by mutableStateOf(Offset(0.5f, 0.5f))
    /** Dimensione del riquadro: 1 = il più grande che sta nella foto. */
    var cropScale by mutableFloatStateOf(1f)
        private set

    fun startCrop() {
        zoom = 1f
        pan = Offset.Zero
        cropCenter = Offset(0.5f, 0.5f)
        cropScale = 1f
        cropping = true
    }

    fun endCrop() {
        cropping = false
    }

    fun resizeCrop(value: Float) {
        cropScale = value.coerceIn(MIN_CROP_SCALE, 1f)
    }

    /** Pinch sul touchpad: livello successivo o precedente; il centro visto resta al centro. */
    fun zoomStep(direction: Int): Boolean {
        if (cropping) {
            // Ingrandire = vedere meno foto = riquadro più piccolo.
            resizeCrop(
                when {
                    direction > 0 -> cropScale / CROP_STEP
                    direction < 0 -> cropScale * CROP_STEP
                    else -> 1f
                },
            )
            return true
        }
        val next = when {
            direction > 0 -> PHOTO_ZOOM_LEVELS.firstOrNull { it > zoom + 0.001f } ?: PHOTO_ZOOM_LEVELS.last()
            direction < 0 -> PHOTO_ZOOM_LEVELS.lastOrNull { it < zoom - 0.001f } ?: PHOTO_ZOOM_LEVELS.first()
            else -> 1f
        }
        pan = if (next == 1f) Offset.Zero else pan * (next / zoom)
        zoom = next
        return true
    }

    /** Pinch continuo sul touchpad: zoom libero fra 100% e 600%; il centro visto resta al centro. */
    fun zoomTo(value: Float) {
        val next = value.coerceIn(PHOTO_ZOOM_LEVELS.first(), PHOTO_ZOOM_LEVELS.last())
        pan = if (next <= 1f) Offset.Zero else pan * (next / zoom)
        zoom = next
    }
}

private val PHOTO_ZOOM_LEVELS = listOf(1f, 1.25f, 1.5f, 2f, 3f, 4f, 6f)
private const val MIN_CROP_SCALE = 0.15f
private const val CROP_STEP = 1.25f

@Composable
fun ImageViewerApp(window: InternalWindow) {
    val state = window.state as ImageState
    SideEffect { window.title = state.current.name + " — Foto" }
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(state.current) {
        image = null
        error = null
        val file = state.current
        runCatching {
            withContext(Dispatchers.IO) {
                // Ridotta al massimo a 2560 px: basta per la TV e non esaurisce la memoria.
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    val max = maxOf(info.size.width, info.size.height)
                    if (max > 2560) {
                        val scale = 2560f / max
                        decoder.setTargetSize(
                            (info.size.width * scale).toInt(),
                            (info.size.height * scale).toInt(),
                        )
                    }
                }.asImageBitmap()
            }
        }.onSuccess { image = it }.onFailure { error = "Impossibile aprire l'immagine" }
    }

    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    // Spostamento massimo: metà della parte che esce dalla finestra.
    fun clampPan(p: Offset): Offset {
        val mx = boxSize.width * (state.zoom - 1f) / 2f
        val my = boxSize.height * (state.zoom - 1f) / 2f
        return Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my))
    }

    // Proporzioni dello sfondo = quelle del monitor principale (o di questo schermo).
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val screenRatio = (it.brm4t.desktopmode.desktop.DesktopSession.presentationHost as? PresentationController)?.areaSize
        ?.takeIf { it.width > 0 && it.height > 0 }
        ?.let { it.width.toFloat() / it.height }
        ?: (config.screenWidthDp.toFloat() / config.screenHeightDp.coerceAtLeast(1))
    val ratio = androidx.compose.runtime.rememberUpdatedState(screenRatio)
    val geometry = image?.let { cropGeometry(state, boxSize, it, screenRatio) }

    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .background(Color.Black)
            .onSizeChanged { boxSize = it }
            // Foto ingrandita: si sposta trascinando (scorrimento a due dita) o con la rotella.
            // Scegliendo lo sfondo si sposta invece il riquadro.
            .pointerInput(state) {
                detectDragGestures { change, drag ->
                    val img = image
                    if (state.cropping && img != null) {
                        change.consume()
                        cropGeometry(state, boxSize, img, ratio.value)?.let { g ->
                            state.cropCenter = g.clampCenter(
                                state.cropCenter + Offset(drag.x / g.photo.width, drag.y / g.photo.height),
                            )
                        }
                    } else if (state.zoom > 1f) {
                        change.consume()
                        state.pan = clampPan(state.pan + drag)
                    }
                }
            }
            .pointerInput(state) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type != PointerEventType.Scroll) continue
                        val d = event.changes.fold(Offset.Zero) { acc, c -> acc + c.scrollDelta }
                        if (state.cropping) {
                            // Rotella: riquadro più grande (giù) o più piccolo (su).
                            if (d.y != 0f) state.zoomStep(if (d.y < 0f) 1 else -1)
                            event.changes.forEach { it.consume() }
                        } else if (state.zoom > 1f) {
                            state.pan = clampPan(state.pan - d * 64.dp.toPx())
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        image?.let {
            Image(
                it,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = state.zoom
                    scaleY = state.zoom
                    val p = clampPan(state.pan)
                    translationX = p.x
                    translationY = p.y
                },
            )
        }
        error?.let { Text(it, color = Color(0xFFB0B4BC)) }
        val context = androidx.compose.ui.platform.LocalContext.current
        if (state.cropping && geometry != null) {
            // Fuori dal riquadro la foto si scurisce: si vede subito cosa diventerà sfondo.
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val f = geometry.frame
                val dim = Color(0xAA000000)
                drawRect(dim, Offset.Zero, androidx.compose.ui.geometry.Size(size.width, f.top))
                drawRect(dim, Offset(0f, f.bottom), androidx.compose.ui.geometry.Size(size.width, size.height - f.bottom))
                drawRect(dim, Offset(0f, f.top), androidx.compose.ui.geometry.Size(f.left, f.height))
                drawRect(dim, Offset(f.right, f.top), androidx.compose.ui.geometry.Size(size.width - f.right, f.height))
                // Terzi, come nelle fotocamere.
                val thin = Color.White.copy(alpha = 0.35f)
                for (i in 1..2) {
                    val x = f.left + f.width * i / 3f
                    val y = f.top + f.height * i / 3f
                    drawLine(thin, Offset(x, f.top), Offset(x, f.bottom), strokeWidth = 1.dp.toPx())
                    drawLine(thin, Offset(f.left, y), Offset(f.right, y), strokeWidth = 1.dp.toPx())
                }
                drawRect(
                    Color.White,
                    f.topLeft,
                    f.size,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()),
                )
            }
            Text(
                "Trascina il riquadro sulla parte da mostrare · pinch, rotella o −/+ per la dimensione",
                color = Color.White,
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x99000000))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
            Row(
                Modifier.align(Alignment.BottomCenter).padding(12.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
            ) {
                PhotoButton("−") { state.zoomStep(-1) }
                PhotoButton("+") { state.zoomStep(1) }
                PhotoButton("Annulla") { state.endCrop() }
                PhotoButton("Usa come sfondo", primary = true, icon = FdcIcons.Check) {
                    DesktopWallpaper.set(context, state.current, geometry.normalizedCrop)
                    state.endCrop()
                }
            }
        } else if (image != null) {
            // In basso al centro: non si sovrappone alle frecce ‹ › ai lati.
            PhotoButton("Usa come sfondo", Modifier.align(Alignment.BottomCenter).padding(12.dp), icon = FdcIcons.Wallpaper) {
                state.startCrop()
            }
        }
        if (state.zoom != 1f && !state.cropping) {
            Text(
                "${(state.zoom * 100).toInt()}%",
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x99000000))
                    .clickable { state.zoomStep(0) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        if (state.siblings.size > 1 && !state.cropping) {
            SideArrow("‹", Modifier.align(Alignment.CenterStart)) { state.step(-1) }
            SideArrow("›", Modifier.align(Alignment.CenterEnd)) { state.step(+1) }
        }
    }
}

/** Pulsante sopra la foto (semitrasparente; [primary] = azione principale, in blu). */
@Composable
private fun PhotoButton(
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    // Icona disegnata davanti al testo (prima c'erano le emoji ✓ e 🖼 nel testo).
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (primary) it.brm4t.desktopmode.ui.theme.Fdc.accentFill else Color(0x99000000))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label, color = Color.White, fontSize = 13.sp)
    }
}

/**
 * Misure del riquadro dello sfondo: [photo] = dove sta la foto intera nella finestra,
 * [frame] = il riquadro con le proporzioni del monitor (pixel della finestra).
 */
private class CropGeometry(
    val photo: androidx.compose.ui.geometry.Rect,
    val frame: androidx.compose.ui.geometry.Rect,
) {
    private val halfW = frame.width / 2f / photo.width
    private val halfH = frame.height / 2f / photo.height

    /** Centro (frazioni della foto) tenuto in modo che il riquadro resti dentro la foto. */
    fun clampCenter(c: Offset) = Offset(c.x.coerceIn(halfW, 1f - halfW), c.y.coerceIn(halfH, 1f - halfH))

    /** Parte scelta in frazioni della foto (0..1), per ritagliarla a piena risoluzione. */
    val normalizedCrop: android.graphics.RectF
        get() = android.graphics.RectF(
            (frame.left - photo.left) / photo.width,
            (frame.top - photo.top) / photo.height,
            (frame.right - photo.left) / photo.width,
            (frame.bottom - photo.top) / photo.height,
        )
}

private fun cropGeometry(state: ImageState, box: IntSize, image: ImageBitmap, ratio: Float): CropGeometry? {
    if (box.width <= 0 || box.height <= 0 || image.width <= 0 || image.height <= 0 || ratio <= 0f) return null
    // La foto intera (zoom 1) centrata nella finestra, come la disegna ContentScale.Fit.
    val s = minOf(box.width.toFloat() / image.width, box.height.toFloat() / image.height)
    val pw = image.width * s
    val ph = image.height * s
    val photo = androidx.compose.ui.geometry.Rect(
        Offset((box.width - pw) / 2f, (box.height - ph) / 2f),
        androidx.compose.ui.geometry.Size(pw, ph),
    )
    val fw = minOf(pw, ph * ratio) * state.cropScale
    val fh = fw / ratio
    val halfW = fw / 2f / pw
    val halfH = fh / 2f / ph
    val c = Offset(state.cropCenter.x.coerceIn(halfW, 1f - halfW), state.cropCenter.y.coerceIn(halfH, 1f - halfH))
    val center = Offset(photo.left + c.x * pw, photo.top + c.y * ph)
    val frame = androidx.compose.ui.geometry.Rect(
        Offset(center.x - fw / 2f, center.y - fh / 2f),
        androidx.compose.ui.geometry.Size(fw, fh),
    )
    return CropGeometry(photo, frame)
}

@Composable
private fun SideArrow(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .width(72.dp)
            .fillMaxHeight()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White.copy(alpha = 0.8f), fontSize = 48.sp)
    }
}

// ---------------------------------------------------------------- Video / audio

/** Stato del lettore video/audio (file + eventuale schermo intero). */
class MediaState(val file: File) {
    var fullscreen by mutableStateOf(false)
    /** Ogni incremento = play/pausa (tasto X del controller). */
    var playPauseRequest by mutableIntStateOf(0)

    /** Ogni incremento = salto di [seekSeconds] secondi (tasti multimediali del telefono). */
    var seekRequest by mutableIntStateOf(0)
    var seekSeconds = 0
        private set

    fun seekBy(seconds: Int) {
        seekSeconds = seconds
        seekTargetMs = -1
        seekRequest++
    }

    /** Salto a un punto preciso (barra di avanzamento del telefono, notifica). -1 = salto relativo. */
    var seekTargetMs = -1
        private set

    fun seekTo(ms: Int) {
        seekTargetMs = ms
        seekRequest++
    }

    // Stato letto dal telefono (barra di avanzamento, notifica): lo aggiorna il lettore.
    var playing by mutableStateOf(false)
    var positionMs by mutableIntStateOf(0)
    var durationMs by mutableIntStateOf(0)
    /** Quando è stata letta [positionMs] (elapsedRealtime). */
    var positionAt by mutableLongStateOf(0L)

    /**
     * Punto da cui riprendere (ms): la vista del video si ricrea passando all'altro monitor,
     * scollegandone uno o riaprendo l'app. Salvato con la sessione.
     */
    var resumeMs = 0
    /** Alla ripresa riparte da solo (false dopo un riavvio dell'app: resta in pausa). */
    var resumePlaying = true

    /** Volume del lettore (0..1, 0 = muto), dal menu volume del telefono. */
    var volume by mutableFloatStateOf(1f)
}

@Composable
fun MediaPlayerApp(window: InternalWindow) {
    val state = window.state as MediaState
    val file = state.file
    SideEffect { window.title = file.name + " — Lettore" }
    var player by remember { mutableStateOf<VideoView?>(null) }
    // Il MediaPlayer dentro la VideoView (serve per il volume): cambia se la vista lo ricrea.
    var mediaPlayer by remember { mutableStateOf<android.media.MediaPlayer?>(null) }
    LaunchedEffect(mediaPlayer, state.volume) {
        runCatching { mediaPlayer?.setVolume(state.volume, state.volume) }
    }
    var playing by remember { mutableStateOf(false) }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableFloatStateOf(0f) }
    var seeking by remember { mutableStateOf(false) }

    /** Copia lo stato nel [MediaState] per il telefono (barra di avanzamento e notifica). */
    fun report() {
        val p = player ?: return
        state.playing = p.isPlaying
        state.positionMs = p.currentPosition
        if (p.duration > 0) state.durationMs = p.duration
        state.positionAt = android.os.SystemClock.elapsedRealtime()
    }
    DisposableEffect(Unit) { onDispose { state.playing = false } }

    // Aggiorna la barra di avanzamento: solo mentre suona e la finestra è visibile
    // (in pausa o ridotta non c'è niente da aggiornare).
    val visible = !window.minimized
    LaunchedEffect(player, playing, visible) {
        val p = player ?: return@LaunchedEffect
        playing = p.isPlaying
        if (p.duration > 0) duration = p.duration
        if (!seeking) position = p.currentPosition.toFloat()
        report()
        // Ridotta a icona: si continua ad aggiornare il telefono, ma più di rado.
        while (playing) {
            delay(if (visible) 500 else 2_000)
            playing = p.isPlaying
            if (!seeking) position = p.currentPosition.toFloat()
            if (p.duration > 0) duration = p.duration
            state.resumeMs = p.currentPosition
            report()
        }
        report()
    }

    fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.start()
        playing = p.isPlaying
        state.resumeMs = p.currentPosition
        report()
        it.brm4t.desktopmode.desktop.DesktopSession.scheduleSavePresentation()
    }

    // Play/pausa dal controller: reagiamo solo alle richieste nuove.
    val handledRequest = remember { intArrayOf(state.playPauseRequest) }
    LaunchedEffect(state.playPauseRequest) {
        if (state.playPauseRequest != handledRequest[0]) {
            handledRequest[0] = state.playPauseRequest
            togglePlay()
        }
    }

    // ±10 s dal telefono.
    val handledSeek = remember { intArrayOf(state.seekRequest) }
    LaunchedEffect(state.seekRequest) {
        if (state.seekRequest != handledSeek[0]) {
            handledSeek[0] = state.seekRequest
            val p = player ?: return@LaunchedEffect
            val max = if (p.duration > 0) p.duration else Int.MAX_VALUE
            val target = if (state.seekTargetMs >= 0) {
                state.seekTargetMs.coerceIn(0, max)
            } else {
                (p.currentPosition + state.seekSeconds * 1000).coerceIn(0, max)
            }
            p.seekTo(target)
            position = target.toFloat()
            state.positionMs = target
            state.positionAt = android.os.SystemClock.elapsedRealtime()
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        setVideoPath(file.absolutePath)
                        setOnPreparedListener {
                            mediaPlayer = it
                            if (it.duration > 0) duration = it.duration
                            if (state.resumeMs > 0) {
                                seekTo(state.resumeMs)
                                position = state.resumeMs.toFloat()
                            }
                            if (state.resumePlaying) start()
                            playing = isPlaying
                        }
                        setOnCompletionListener {
                            playing = false
                            state.resumeMs = 0
                            state.playing = false
                        }
                        player = this
                    }
                },
                onRelease = {
                    // Ricordiamo dove eravamo (e se suonava) per la prossima vista.
                    val pos = it.currentPosition
                    // Finito (o quasi): la prossima volta riparte dall'inizio.
                    when {
                        it.duration > 0 && pos >= it.duration - 1_000 -> state.resumeMs = 0
                        // pos = 0: non ancora pronto, teniamo il punto già salvato.
                        pos > 0 -> state.resumeMs = pos
                    }
                    state.resumePlaying = it.isPlaying
                    mediaPlayer = null
                    it.stopPlayback()
                },
                // Click sul video = play/pausa.
                modifier = Modifier.fillMaxSize().clickable { togglePlay() },
            )
        }
        Row(
            Modifier.fillMaxWidth().height(48.dp).background(Color(0xFF1B1D22)).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (playing) FdcIcons.Pause else FdcIcons.Play,
                contentDescription = if (playing) "Pausa" else "Riproduci",
                tint = Color.White,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { togglePlay() }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(formatTime(position.toInt()), color = Color(0xFFB0B4BC), fontSize = 11.sp)
            Slider(
                value = position.coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
                onValueChange = {
                    seeking = true
                    position = it
                },
                onValueChangeFinished = {
                    player?.seekTo(position.toInt())
                    seeking = false
                    state.positionMs = position.toInt()
                    state.positionAt = android.os.SystemClock.elapsedRealtime()
                },
                valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = it.brm4t.desktopmode.ui.theme.Fdc.accentFill),
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
            )
            Text(formatTime(duration), color = Color(0xFFB0B4BC), fontSize = 11.sp)
            Spacer(Modifier.width(6.dp))
            Icon(
                if (state.fullscreen) FdcIcons.Restore else FdcIcons.Fullscreen,
                contentDescription = if (state.fullscreen) "Esci da schermo intero" else "Schermo intero",
                tint = if (state.fullscreen) it.brm4t.desktopmode.ui.theme.Fdc.accent else Color.White,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { state.fullscreen = !state.fullscreen }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .size(20.dp),
            )
        }
    }
}

private fun formatTime(ms: Int): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
