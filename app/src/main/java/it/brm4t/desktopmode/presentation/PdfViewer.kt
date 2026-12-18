package it.brm4t.desktopmode.presentation

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** Livelli di zoom del PDF (1 = larghezza della finestra, al massimo [PDF_MAX_PAGE_DP]). */
private val PDF_ZOOM_LEVELS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 2.5f, 3f)

/** Larghezza massima della pagina a zoom 100% (su un monitor largo la pagina non diventa enorme). */
private val PDF_MAX_PAGE_DP = 1000.dp

/** Larghezza massima in pixel delle pagine disegnate (oltre si ingrandisce l'immagine: memoria). */
private const val PDF_MAX_RENDER_PX = 2400

/** PDF aperto nel lettore: file, zoom e pagina (si salvano con le finestre). */
class PdfState(val file: File) {
    var zoom by mutableFloatStateOf(1f)
    /** Pagina in cima alla finestra (da 0). */
    var page by mutableIntStateOf(0)
    var pageCount by mutableIntStateOf(0)
    /** Pagina a cui saltare (pulsanti ‹ ›), consumata dalla UI. */
    var jumpRequest by mutableStateOf<Int?>(null)

    /** Zoom a scatti: tastiera (Ctrl +/−/0), Ctrl+rotella, pinch. */
    fun zoomStep(direction: Int): Boolean {
        zoom = when {
            direction == 0 -> 1f
            direction > 0 -> PDF_ZOOM_LEVELS.firstOrNull { it > zoom + 0.01f } ?: PDF_ZOOM_LEVELS.last()
            else -> PDF_ZOOM_LEVELS.lastOrNull { it < zoom - 0.01f } ?: PDF_ZOOM_LEVELS.first()
        }
        return true
    }

    fun goTo(index: Int) {
        if (pageCount > 0) jumpRequest = index.coerceIn(0, pageCount - 1)
    }
}

/**
 * Documento aperto con [PdfRenderer] (non è thread-safe: tutte le chiamate passano dal [mutex]).
 * [ratios] = altezza/larghezza di ogni pagina, per riservare lo spazio prima di disegnarla.
 */
private class PdfDoc private constructor(
    private val fd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    val ratios: List<Float>,
) {
    private val mutex = Mutex()
    private var closed = false

    val pageCount: Int get() = ratios.size

    suspend fun render(index: Int, widthPx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (closed || index !in ratios.indices || widthPx <= 0) return@withLock null
            runCatching {
                renderer.openPage(index).use { p ->
                    val h = (widthPx.toFloat() * p.height / p.width.coerceAtLeast(1)).roundToInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
                    // Le pagine senza sfondo sarebbero trasparenti (nere sul nostro fondo).
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp.asImageBitmap()
                }
            }.getOrNull()
        }
    }

    suspend fun close() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (closed) return@withLock
            closed = true
            runCatching { renderer.close() }
            runCatching { fd.close() }
        }
    }

    companion object {
        fun open(file: File): PdfDoc {
            val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = try {
                PdfRenderer(fd)
            } catch (e: Exception) {
                fd.close()
                throw e
            }
            val ratios = (0 until renderer.pageCount).map { i ->
                renderer.openPage(i).use { it.height.toFloat() / it.width.coerceAtLeast(1) }
            }
            return PdfDoc(fd, renderer, ratios)
        }
    }
}

@Composable
fun PdfViewerApp(window: InternalWindow) {
    val state = window.state as PdfState
    SideEffect { window.title = state.file.name + " — PDF" }
    var doc by remember { mutableStateOf<PdfDoc?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    // Il documento vive finché la finestra è visibile (spostandola sull'altro monitor si riapre).
    DisposableEffect(state.file) {
        val scope = CoroutineScope(Dispatchers.IO)
        var opened: PdfDoc? = null
        val job = scope.launch {
            runCatching { PdfDoc.open(state.file) }
                .onSuccess { d ->
                    opened = d
                    withContext(Dispatchers.Main) {
                        state.pageCount = d.pageCount
                        doc = d
                    }
                }
                .onFailure { e ->
                    withContext(Dispatchers.Main) {
                        error = if (e is SecurityException) {
                            "Il PDF è protetto da password: non si può aprire qui"
                        } else {
                            "Impossibile aprire il PDF"
                        }
                    }
                }
        }
        onDispose {
            job.cancel()
            scope.launch {
                job.join()
                opened?.close()
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF3A3D44))) {
        PdfToolbar(state)
        val d = doc
        when {
            error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(error!!, color = Color(0xFFE6E8EC), fontSize = 14.sp)
            }
            d == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Caricamento…", color = Color(0xFFB0B4BC), fontSize = 13.sp)
            }
            else -> PdfPages(state, d)
        }
    }
}

@Composable
private fun PdfToolbar(state: PdfState) {
    Row(
        Modifier.fillMaxWidth().height(40.dp).background(Color(0xFF2A2D35)).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PdfButton("‹", enabled = state.page > 0) { state.goTo(state.page - 1) }
        Text(
            if (state.pageCount > 0) "Pagina ${state.page + 1} di ${state.pageCount}" else "",
            color = Color(0xFFE6E8EC),
            fontSize = 12.sp,
        )
        PdfButton("›", enabled = state.page < state.pageCount - 1) { state.goTo(state.page + 1) }
        Spacer(Modifier.weight(1f))
        PdfButton("−") { state.zoomStep(-1) }
        Text(
            "${(state.zoom * 100).roundToInt()}%",
            color = Color(0xFFE6E8EC),
            fontSize = 12.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { state.zoomStep(0) }
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        PdfButton("+") { state.zoomStep(1) }
    }
}

@Composable
private fun PdfButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF353943))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) Color.White else Color(0xFF55595F), fontSize = 15.sp)
    }
}

@Composable
private fun PdfPages(state: PdfState, doc: PdfDoc) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = state.page.coerceIn(0, (doc.pageCount - 1).coerceAtLeast(0)))
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { state.page = it }
    }
    LaunchedEffect(state.jumpRequest) {
        val target = state.jumpRequest ?: return@LaunchedEffect
        listState.scrollToItem(target)
        state.jumpRequest = null
    }
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val base = min(maxWidth - 32.dp, PDF_MAX_PAGE_DP)
        val pageWidth = base * state.zoom
        val renderPx = with(density) { pageWidth.roundToPx() }.coerceAtMost(PDF_MAX_RENDER_PX)
        // Pagina più larga della finestra: si scorre anche in orizzontale.
        val listWidth = if (pageWidth + 32.dp > maxWidth) pageWidth + 32.dp else maxWidth
        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            LazyColumn(
                state = listState,
                modifier = Modifier.width(listWidth).fillMaxHeight(),
                contentPadding = PaddingValues(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                items(doc.pageCount) { index ->
                    PdfPage(doc, index, pageWidth, renderPx)
                }
            }
        }
    }
}

@Composable
private fun PdfPage(doc: PdfDoc, index: Int, width: androidx.compose.ui.unit.Dp, renderPx: Int) {
    var bitmap by remember(index) { mutableStateOf<ImageBitmap?>(null) }
    // Al cambio di zoom resta la vecchia immagine finché la nuova non è pronta.
    LaunchedEffect(index, renderPx) {
        doc.render(index, renderPx)?.let { bitmap = it }
    }
    Box(
        Modifier
            .width(width)
            .height(width * doc.ratios[index])
            .background(Color.White),
    ) {
        bitmap?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        }
    }
}
