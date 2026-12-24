package it.brm4t.desktopmode.web

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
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
    val fps: Int,
    /** Bit al secondo (già adattati a quello che l'encoder accetta). */
    val bitRate: Int,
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
            // Velocità scelta in WebShareVideo.bitRate (risoluzione, fps e qualità).
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            // Non più dei fotogrammi scelti: lo schermo virtuale ne disegna anche di più, e
            // codificarli tutti consumerebbe batteria per niente.
            setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat())
            // Un fotogramma completo ogni 2 secondi; chi si collega lo chiede subito (requestKeyFrame).
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            // Desktop fermo: l'encoder ripete l'ultimo fotogramma ogni 100 ms (costano pochi byte),
            // così il browser riceve sempre qualcosa e l'ultima modifica si vede subito.
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
            setInteger(MediaFormat.KEY_PRIORITY, 0) // tempo reale
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            if (baseline) {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                // Il livello deve bastare per misura e fps (il 4.1 arriva solo a 1080p30).
                setInteger(
                    MediaFormat.KEY_LEVEL,
                    when (WebShareVideo.avcLevel(width, height, fps)) {
                        41 -> MediaCodecInfo.CodecProfileLevel.AVCLevel41
                        42 -> MediaCodecInfo.CodecProfileLevel.AVCLevel42
                        51 -> MediaCodecInfo.CodecProfileLevel.AVCLevel51
                        else -> MediaCodecInfo.CodecProfileLevel.AVCLevel52
                    },
                )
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
        /**
         * Possibilità dell'encoder H.264 che usa [MediaCodec.createEncoderByType] (il primo
         * dell'elenco, quello hardware): per sapere quali misure e fps offrire.
         */
        val capabilities: MediaCodecInfo.VideoCapabilities? by lazy {
            runCatching {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                    .firstOrNull { it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) } }
                    ?.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities
            }.getOrNull()
        }

        /** L'encoder dichiara di farcela a [w]×[h] a [fps]? (Senza informazioni: si prova.) */
        fun supports(w: Int, h: Int, fps: Int): Boolean {
            val caps = capabilities ?: return true
            return runCatching { caps.areSizeAndRateSupported(w, h, fps.toDouble()) }.getOrDefault(true)
        }

        /** [bitRate] dentro i limiti dell'encoder. */
        fun clampBitRate(bitRate: Int): Int {
            val range = capabilities?.bitrateRange ?: return bitRate
            return bitRate.coerceIn(range.lower, range.upper)
        }

        /** Crea l'encoder; null se il telefono non riesce (dimensione non supportata…). */
        fun create(
            width: Int,
            height: Int,
            fps: Int,
            bitRate: Int,
            onConfig: (H264Stream, ByteArray) -> Unit,
            onFrame: (ByteArray, Long, Boolean) -> Unit,
        ): H264Stream? = runCatching { H264Stream(width, height, fps, bitRate, onConfig, onFrame) }
            .onFailure { Log.w(TAG, "Encoder ${width}x$height a $fps fps non disponibile", it) }
            .getOrNull()
    }
}
