package it.brm4t.desktopmode.web

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.util.Log

/**
 * Audio del telefono per il browser: cattura di quello che si sta riproducendo
 * (AudioPlaybackCapture, serve il consenso "registrazione dello schermo") e compressione AAC.
 *
 * Il suono non viene tolto al telefono: la cattura ne fa una copia.
 * Tempi calcolati dai campioni letti: sempre regolari, anche se la cattura si ferma nei silenzi.
 */
class AacStream(
    private val projection: MediaProjection,
    private val onConfig: (ByteArray) -> Unit,
    private val onFrame: (ByteArray, Long) -> Unit,
) {
    @Volatile private var running = true
    @Volatile private var record: AudioRecord? = null
    private val thread = Thread({ loop() }, "fdc-web-audio")

    fun start() = thread.start()

    @SuppressLint("MissingPermission") // RECORD_AUDIO chiesto prima del consenso (WebShareAudioConsent)
    private fun buildRecord(): AudioRecord {
        val capture = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(min, CHUNK) * 4)
            .setAudioPlaybackCaptureConfig(capture)
            .build()
    }

    private fun loop() {
        var codec: MediaCodec? = null
        try {
            val rec = buildRecord()
            record = rec
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, CHANNELS).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK * 2)
                }
                configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            rec.startRecording()
            val info = MediaCodec.BufferInfo()
            var samples = 0L
            while (running) {
                val inIdx = codec.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx) ?: break
                    buf.clear()
                    // Lettura bloccante: arriva quando c'è audio (o silenzio) da mandare.
                    val n = rec.read(buf, minOf(CHUNK, buf.remaining()))
                    if (n < 0) {
                        Log.w(TAG, "Cattura audio interrotta ($n)")
                        break
                    }
                    val pts = samples * 1_000_000L / RATE
                    samples += n / (CHANNELS * 2)
                    codec.queueInputBuffer(inIdx, 0, n, pts, 0)
                }
                while (true) {
                    val outIdx = codec.dequeueOutputBuffer(info, 0)
                    if (outIdx < 0) break
                    val out = codec.getOutputBuffer(outIdx)
                    if (out != null && info.size > 0) {
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size).also { out.get(it) }
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) onConfig(bytes)
                        else onFrame(bytes, info.presentationTimeUs)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                }
            }
        } catch (e: Exception) {
            if (running) Log.w(TAG, "Audio per il browser non disponibile", e)
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }

    fun release() {
        running = false
        // Sblocca la lettura in corso: il thread esce e rilascia tutto.
        runCatching { record?.stop() }
    }

    companion object {
        private const val TAG = "FDC-Web"
        const val RATE = 48_000
        const val CHANNELS = 2

        /** 1024 campioni stereo a 16 bit: un pacchetto AAC. */
        private const val CHUNK = 1024 * CHANNELS * 2
    }
}
