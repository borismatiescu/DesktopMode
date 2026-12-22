package it.brm4t.desktopmode.web

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface

/**
 * Encoder H.264 dell'immagine dello schermo virtuale.
 *
 * Usa l'encoder hardware del telefono (lo stesso di Miracast e della registrazione dello schermo):
 * il processore fa pochissimo. L'immagine arriva direttamente nella [surface] dell'encoder,
 * senza copie. Ogni pezzo prodotto va a [onConfig] (parametri SPS/PPS, una volta) e [onFrame].
 *
 * Profilo Baseline, niente fotogrammi B: ogni fotogramma si può mostrare appena arriva
 * (latenza minima) e lo decodificano tutti i browser.
 */
class H264Stream(
    val width: Int,
    val height: Int,
    private val onConfig: (H264Stream, ByteArray) -> Unit,
    private val onFrame: (ByteArray, Long, Boolean) -> Unit,
) {
    private val thread = HandlerThread("fdc-web-enc").apply { start() }
    private val handler = Handler(thread.looper)
    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    val surface: Surface

    @Volatile private var released = false

    private val callback = object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

            override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                if (released) return
                runCatching {
                    val buf = codec.getOutputBuffer(index)
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size).also { buf.get(it) }
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            onConfig(this@H264Stream, bytes)
                        } else {
                            onFrame(bytes, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                        }
                    }
                    codec.releaseOutputBuffer(index, false)
                }.onFailure { if (!released) Log.w(TAG, "Uscita dell'encoder", it) }
            }

            override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                Log.w(TAG, "Errore dell'encoder", e)
            }

            override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
    }

    init {
        codec.setCallback(callback, handler)
        // Alcuni encoder rifiutano profilo/livello espliciti: in quel caso riproviamo coi loro predefiniti.
        val configured = runCatching { codec.configure(format(true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }
        if (configured.isFailure) {
            Log.w(TAG, "Profilo Baseline rifiutato, uso quello predefinito", configured.exceptionOrNull())
            codec.reset()
            codec.setCallback(callback, handler)
            codec.configure(format(false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        surface = codec.createInputSurface()
        codec.start()
    }

    private fun format(baseline: Boolean): MediaFormat =
        MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            // ~0,1 bit per pixel a 30 fps (1080p ≈ 6 Mbit/s): col desktop fermo ne usa molto meno.
            setInteger(MediaFormat.KEY_BIT_RATE, (width * height * 3L).coerceIn(1_500_000L, 8_000_000L).toInt())
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            // Più di 30 fps non servono e consumerebbero batteria (lo schermo virtuale va a 60).
            setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, FPS.toFloat())
            // Un fotogramma completo ogni 2 secondi; chi si collega lo chiede subito (requestKeyFrame).
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            // Desktop fermo: l'encoder ripete l'ultimo fotogramma ogni 100 ms (costano pochi byte),
            // così il browser riceve sempre qualcosa e l'ultima modifica si vede subito.
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
            setInteger(MediaFormat.KEY_PRIORITY, 0) // tempo reale
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            if (baseline) {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel41)
            }
        }

    /** Un browser si è appena collegato: gli serve un fotogramma completo per partire. */
    fun requestKeyFrame() {
        if (released) return
        runCatching {
            codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        }
    }

    fun release() {
        if (released) return
        released = true
        handler.post {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { surface.release() }
            thread.quitSafely()
        }
    }

    companion object {
        private const val TAG = "FDC-Web"
        const val FPS = 30

        /** Crea l'encoder; null se il telefono non riesce (dimensione non supportata…). */
        fun create(
            width: Int,
            height: Int,
            onConfig: (H264Stream, ByteArray) -> Unit,
            onFrame: (ByteArray, Long, Boolean) -> Unit,
        ): H264Stream? = runCatching { H264Stream(width, height, onConfig, onFrame) }
            .onFailure { Log.w(TAG, "Encoder ${width}x$height non disponibile", it) }
            .getOrNull()
    }
}
