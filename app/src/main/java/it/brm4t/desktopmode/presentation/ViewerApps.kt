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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    }

    /** Pinch sul touchpad: livello successivo o precedente; il centro visto resta al centro. */
    fun zoomStep(direction: Int): Boolean {
        val next = when {
            direction > 0 -> PHOTO_ZOOM_LEVELS.firstOrNull { it > zoom + 0.001f } ?: PHOTO_ZOOM_LEVELS.last()
            direction < 0 -> PHOTO_ZOOM_LEVELS.lastOrNull { it < zoom - 0.001f } ?: PHOTO_ZOOM_LEVELS.first()
            else -> 1f
        }
        pan = if (next == 1f) Offset.Zero else pan * (next / zoom)
        zoom = next
        return true
    }
}

private val PHOTO_ZOOM_LEVELS = listOf(1f, 1.25f, 1.5f, 2f, 3f, 4f, 6f)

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

    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .background(Color.Black)
            .onSizeChanged { boxSize = it }
            // Foto ingrandita: si sposta trascinando (scorrimento a due dita) o con la rotella.
            .pointerInput(state) {
                detectDragGestures { change, drag ->
                    if (state.zoom > 1f) {
                        change.consume()
                        state.pan = clampPan(state.pan + drag)
                    }
                }
            }
            .pointerInput(state) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Scroll && state.zoom > 1f) {
                            val d = event.changes.fold(Offset.Zero) { acc, c -> acc + c.scrollDelta }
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
        if (image != null) {
            val context = androidx.compose.ui.platform.LocalContext.current
            Text(
                "🖼 Usa come sfondo",
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x99000000))
                    .clickable { DesktopWallpaper.set(context, state.current) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        if (state.zoom != 1f) {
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
        if (state.siblings.size > 1) {
            SideArrow("‹", Modifier.align(Alignment.CenterStart)) { state.step(-1) }
            SideArrow("›", Modifier.align(Alignment.CenterEnd)) { state.step(+1) }
        }
    }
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
        seekRequest++
    }

    /**
     * Punto da cui riprendere (ms): la vista del video si ricrea passando all'altro monitor,
     * scollegandone uno o riaprendo l'app. Salvato con la sessione.
     */
    var resumeMs = 0
    /** Alla ripresa riparte da solo (false dopo un riavvio dell'app: resta in pausa). */
    var resumePlaying = true
}

@Composable
fun MediaPlayerApp(window: InternalWindow) {
    val state = window.state as MediaState
    val file = state.file
    SideEffect { window.title = file.name + " — Lettore" }
    var player by remember { mutableStateOf<VideoView?>(null) }
    var playing by remember { mutableStateOf(false) }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableFloatStateOf(0f) }
    var seeking by remember { mutableStateOf(false) }

    // Aggiorna la barra di avanzamento: solo mentre suona e la finestra è visibile
    // (in pausa o ridotta non c'è niente da aggiornare).
    val visible = !window.minimized
    LaunchedEffect(player, playing, visible) {
        val p = player ?: return@LaunchedEffect
        playing = p.isPlaying
        if (p.duration > 0) duration = p.duration
        if (!seeking) position = p.currentPosition.toFloat()
        while (playing && visible) {
            delay(500)
            playing = p.isPlaying
            if (!seeking) position = p.currentPosition.toFloat()
            if (p.duration > 0) duration = p.duration
            state.resumeMs = p.currentPosition
        }
    }

    fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.start()
        playing = p.isPlaying
        state.resumeMs = p.currentPosition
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
            val target = (p.currentPosition + state.seekSeconds * 1000).coerceIn(0, max)
            p.seekTo(target)
            position = target.toFloat()
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        setVideoPath(file.absolutePath)
                        setOnPreparedListener {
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
            Text(
                if (playing) "❚❚" else "▶",
                color = Color.White,
                fontSize = 16.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { togglePlay() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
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
                },
                valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color(0xFF3D7BE0)),
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
            )
            Text(formatTime(duration), color = Color(0xFFB0B4BC), fontSize = 11.sp)
            Spacer(Modifier.width(6.dp))
            Text(
                if (state.fullscreen) "🗗" else "⛶",
                color = if (state.fullscreen) Color(0xFF6EA8FE) else Color.White,
                fontSize = 16.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { state.fullscreen = !state.fullscreen }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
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
