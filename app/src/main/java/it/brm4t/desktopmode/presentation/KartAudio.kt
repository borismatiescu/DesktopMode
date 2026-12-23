package it.brm4t.desktopmode.presentation

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Suoni di Curva. [loop] = continuo (motore, gomme); [volume] 0..1. */
enum class KartSound(val loop: Boolean, val volume: Float) {
    ENGINE(true, 0.32f),
    SKID(true, 0.22f),
    BEEP(false, 0.45f),
    GO(false, 0.5f),
    PICKUP(false, 0.4f),
    BOOST(false, 0.45f),
    SPARK(false, 0.3f),
    THROW(false, 0.4f),
    HIT(false, 0.55f),
    LAP(false, 0.4f),
    FINAL_LAP(false, 0.45f),
    FINISH(false, 0.5f),
}

/**
 * Suoni di Curva, sintetizzati in codice (niente file audio nell'APK): generati una volta in
 * background, salvati come WAV nella cache e suonati con [SoundPool]. Ogni kart ha il suo motore,
 * un giro continuo che cambia tono con la velocità, e le sue gomme ([setLoops]); il mix (chi si
 * sente e quanto) lo decide KartGame, come nei giochi a schermo diviso delle console.
 */
class KartAudio(private val context: Context) {
    // 4 motori + 4 gomme + suoni brevi: i giri continui hanno priorità più alta, così un bip
    // con i canali pieni toglie un altro suono breve e non zittisce un motore.
    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(MAX_KARTS * 2 + 6)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()
    private val ids = IntArray(KartSound.entries.size)
    private val ready = BooleanArray(KartSound.entries.size)
    @Volatile private var released = false
    private val engineStream = IntArray(MAX_KARTS)
    private val skidStream = IntArray(MAX_KARTS)
    private val lastRate = FloatArray(MAX_KARTS)
    private val lastVol = FloatArray(MAX_KARTS)
    private val lastSkidVol = FloatArray(MAX_KARTS)

    var enabled = true
        set(value) {
            field = value
            if (!value) stopLoops()
        }

    init {
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) {
                val i = ids.indexOf(sampleId)
                if (i >= 0) ready[i] = true
            }
        }
    }

    /** Genera (se mancano) e carica i suoni. Una volta, da una coroutine. */
    suspend fun prepare() {
        val files = withContext(Dispatchers.Default) {
            val dir = File(context.cacheDir, "curva_audio_v1")
            dir.mkdirs()
            KartSound.entries.map { s ->
                File(dir, s.name.lowercase() + ".wav").also { f ->
                    if (!f.exists() || f.length() < 100) {
                        val tmp = File(dir, f.name + ".tmp")
                        tmp.writeBytes(wav(KartSynth.make(s, RATE), RATE))
                        tmp.renameTo(f)
                    }
                }
            }
        }
        if (released) return
        files.forEachIndexed { i, f -> ids[i] = pool.load(f.path, 1) }
    }

    /** Suono breve; [rate] cambia il tono (0,5–2), [gain] 0..1 lo abbassa (kart lontani, altri giocatori). */
    fun play(s: KartSound, rate: Float = 1f, gain: Float = 1f) {
        if (!enabled || released || !ready[s.ordinal] || gain < MIN_GAIN) return
        val v = s.volume * gain.coerceAtMost(1f)
        pool.play(ids[s.ordinal], v, v, 1, 0, rate.coerceIn(0.5f, 2f))
    }

    /**
     * Suoni continui del kart [kart], a ogni fotogramma: [engineRate] = tono del motore (0 = spento),
     * [engineGain] = suo volume 0..1, [skidGain] = gomme che stridono (0 = niente derapata).
     * Un suono che non si sente (lontano) si ferma, e riparte quando torna vicino.
     */
    fun setLoops(kart: Int, engineRate: Float, engineGain: Float, skidGain: Float) {
        if (released || kart !in 0 until MAX_KARTS) return
        val on = enabled && engineRate > 0f && engineGain >= MIN_GAIN
        val rate = engineRate.coerceIn(0.5f, 2f)
        val ev = KartSound.ENGINE.volume * engineGain.coerceAtMost(1f)
        if (on && engineStream[kart] == 0 && ready[KartSound.ENGINE.ordinal]) {
            engineStream[kart] = pool.play(ids[KartSound.ENGINE.ordinal], ev, ev, 2, -1, rate)
            lastRate[kart] = engineRate
            lastVol[kart] = ev
        } else if (!on && engineStream[kart] != 0) {
            pool.stop(engineStream[kart])
            engineStream[kart] = 0
        }
        // Tono e volume si aggiornano solo se cambiano davvero (ogni chiamata a SoundPool ha un costo).
        val es = engineStream[kart]
        if (es != 0) {
            if (abs(engineRate - lastRate[kart]) > 0.02f) {
                pool.setRate(es, rate)
                lastRate[kart] = engineRate
            }
            if (abs(ev - lastVol[kart]) > 0.01f) {
                pool.setVolume(es, ev, ev)
                lastVol[kart] = ev
            }
        }
        val sk = enabled && skidGain >= MIN_GAIN
        val sv = KartSound.SKID.volume * skidGain.coerceAtMost(1f)
        if (sk && skidStream[kart] == 0 && ready[KartSound.SKID.ordinal]) {
            skidStream[kart] = pool.play(ids[KartSound.SKID.ordinal], sv, sv, 2, -1, 1f)
            lastSkidVol[kart] = sv
        } else if (!sk && skidStream[kart] != 0) {
            pool.stop(skidStream[kart])
            skidStream[kart] = 0
        } else if (sk && skidStream[kart] != 0 && abs(sv - lastSkidVol[kart]) > 0.01f) {
            pool.setVolume(skidStream[kart], sv, sv)
            lastSkidVol[kart] = sv
        }
    }

    fun stopLoops() {
        for (k in 0 until MAX_KARTS) setLoops(k, 0f, 0f, 0f)
    }

    fun release() {
        released = true
        pool.release()
    }

    private fun wav(samples: FloatArray, rate: Int): ByteArray {
        val n = samples.size
        val b = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(n * 2)
        for (s in samples) b.putShort((s.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        return b.array()
    }

    companion object {
        private const val RATE = 22050
        /** Kart con motore e gomme propri. */
        const val MAX_KARTS = 4
        /** Sotto questo volume un suono non si suona (e un giro continuo si ferma). */
        private const val MIN_GAIN = 0.03f
    }
}

/** Sintesi dei suoni di Curva: onde semplici, rumore filtrato, inviluppi. Deterministica (seme fisso). */
private object KartSynth {
    private const val TAU = (2 * PI).toFloat()

    fun make(s: KartSound, sr: Int): FloatArray = normalize(
        when (s) {
            KartSound.ENGINE -> engine(sr)
            KartSound.SKID -> skid(sr)
            KartSound.BEEP -> notes(sr, listOf(660f to 0.16f), 0.05f)
            KartSound.GO -> notes(sr, listOf(1320f to 0.45f), 0.1f)
            KartSound.PICKUP -> notes(sr, listOf(988f to 0.07f, 1319f to 0.2f), 0.08f)
            KartSound.BOOST -> whoosh(sr)
            KartSound.SPARK -> notes(sr, listOf(1760f to 0.05f), 0.04f)
            KartSound.THROW -> sweep(sr, 300f, 950f, 0.14f)
            KartSound.HIT -> hit(sr)
            KartSound.LAP -> notes(sr, listOf(784f to 0.1f, 1047f to 0.25f), 0.1f)
            KartSound.FINAL_LAP -> notes(sr, listOf(659f to 0.09f, 784f to 0.09f, 988f to 0.09f, 1319f to 0.35f), 0.15f)
            KartSound.FINISH -> notes(sr, listOf(523f to 0.12f, 659f to 0.12f, 784f to 0.12f, 1047f to 0.6f), 0.3f)
        },
        if (s.loop) 0.7f else 0.85f,
    )

    private fun normalize(a: FloatArray, peak: Float): FloatArray {
        var m = 0.0001f
        for (v in a) m = maxOf(m, abs(v))
        val k = peak / m
        for (i in a.indices) a[i] *= k
        return a
    }

    /**
     * Motore: dente di sega a 70 Hz con armoniche e un "borbottio" di scoppi; un secondo esatto con un
     * numero intero di cicli di ogni componente, così il giro continuo non ha stacchi.
     */
    private fun engine(sr: Int): FloatArray {
        val out = FloatArray(sr)
        val rnd = Random(11)
        var lp = 0f
        for (i in out.indices) {
            val t = i / sr.toFloat()
            val saw = 2f * ((t * 70f) % 1f) - 1f
            val pulse = sin(TAU * 35f * t)
            val h = sin(TAU * 140f * t) * 0.4f + sin(TAU * 210f * t) * 0.2f
            val putt = 0.75f + 0.25f * sin(TAU * 14f * t)
            lp += ((saw * 0.6f + pulse * 0.5f + h + (rnd.nextFloat() - 0.5f) * 0.15f) - lp) * 0.25f
            out[i] = lp * putt
        }
        return out
    }

    /** Gomme che stridono: rumore filtrato a banda alta con un tono che ondeggia. */
    private fun skid(sr: Int): FloatArray {
        val out = FloatArray(sr)
        val rnd = Random(12)
        var lp = 0f
        var hp = 0f
        for (i in out.indices) {
            val t = i / sr.toFloat()
            val n = rnd.nextFloat() * 2f - 1f
            lp += (n - lp) * 0.5f
            hp += (lp - hp) * 0.08f
            // Tono intero di cicli in un secondo (giro senza stacchi).
            val squeal = sin(TAU * 1200f * t + 3f * sin(TAU * 6f * t)) * 0.25f
            out[i] = (lp - hp) * 0.8f + squeal
        }
        return out
    }

    /** Turbo: soffio di rumore che sale, con un tono che sale sotto. */
    private fun whoosh(sr: Int): FloatArray {
        val out = FloatArray((sr * 0.7f).toInt())
        val rnd = Random(13)
        var lp = 0f
        var ph = 0f
        for (i in out.indices) {
            val p = i / out.size.toFloat()
            val e = sin(PI.toFloat() * p) * (1f - p * 0.3f)
            val a = 0.05f + 0.4f * p
            lp += ((rnd.nextFloat() * 2f - 1f) - lp) * a
            ph += (200f + 600f * p) / sr
            out[i] = (lp + sin(TAU * ph) * 0.35f) * e
        }
        return out
    }

    /** Colpo della palla: tonfo basso e un "uuu" che scende. */
    private fun hit(sr: Int): FloatArray {
        val out = FloatArray((sr * 0.6f).toInt())
        val rnd = Random(14)
        var lp = 0f
        var ph = 0f
        for (i in out.indices) {
            val t = i / sr.toFloat()
            lp += ((rnd.nextFloat() * 2f - 1f) - lp) * 0.08f
            val thud = (lp * 2f + sin(TAU * 70f * t)) * exp(-t / 0.06f)
            ph += (700f - 900f * t).coerceAtLeast(150f) / sr
            val down = sin(TAU * ph) * exp(-t / 0.25f) * 0.5f
            out[i] = thud + down
        }
        return out
    }

    private fun notes(sr: Int, seq: List<Pair<Float, Float>>, tail: Float): FloatArray {
        val total = seq.sumOf { it.second.toDouble() }.toFloat() + tail
        val out = FloatArray((sr * total).toInt())
        var at = 0f
        for ((f, d) in seq) {
            val s = (at * sr).toInt()
            for (k in 0 until out.size - s) {
                val tk = k / sr.toFloat()
                val e = minOf(1f, tk / 0.004f) * exp(-tk / (d * 0.9f + 0.04f))
                // Un filo di onda quadra: più "videogioco" del carillon di Tondino.
                out[s + k] += (sin(TAU * f * tk) + 0.3f * sin(TAU * 3f * f * tk) / 3f + 0.2f * sin(TAU * 2f * f * tk)) * e
            }
            at += d
        }
        return out
    }

    private fun sweep(sr: Int, from: Float, to: Float, len: Float): FloatArray {
        val out = FloatArray((sr * len).toInt())
        var ph = 0f
        for (i in out.indices) {
            val p = i / out.size.toFloat()
            ph += (from + (to - from) * p) / sr
            out[i] = sin(TAU * ph) * sin(PI.toFloat() * p)
        }
        return out
    }
}
