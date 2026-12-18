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
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Suoni di Tondino, tutti sintetizzati in codice (niente file audio esterni).
 * [loop] = suono continuo finché dura l'azione; [volume] 0..1 relativo.
 */
enum class TondinoSound(val loop: Boolean, val volume: Float) {
    SNORE(true, 0.55f),
    SHOWER(true, 0.32f),
    KEYS(true, 0.4f),
    TV(true, 0.38f),
    BIRDS(true, 0.3f),
    MUSIC(true, 0.11f),
    CASH(false, 0.55f),
    EAT(false, 0.6f),
    COIN(false, 0.4f),
    BLIP(false, 0.25f),
    POP(false, 0.35f),
    ALERT(false, 0.4f),
    WIN(false, 0.45f),
    LOSE(false, 0.45f),
    FAINT(false, 0.45f),
}

/**
 * Motore audio del gioco: genera i campioni una volta (in background), li salva come WAV nella
 * cache dell'app e li suona con [SoundPool], che li mescola. Un solo suono d'ambiente alla volta
 * (russare, doccia, tastiera, TV, uccellini) più la melodia di sottofondo a volume molto basso.
 */
class TondinoAudio(private val context: Context) {
    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(8)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()
    private val ids = IntArray(TondinoSound.entries.size)
    private val ready = BooleanArray(TondinoSound.entries.size)
    private var released = false

    var enabled = true
        set(value) {
            field = value
            apply()
        }

    private var wantLoop: TondinoSound? = null
    private var curLoop: TondinoSound? = null
    private var loopStream = 0
    private var wantMusic = false
    private var musicStream = 0

    init {
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) {
                val i = ids.indexOf(sampleId)
                if (i >= 0) ready[i] = true
                apply()
            }
        }
    }

    /** Genera (se mancano) e carica i suoni. Da chiamare una volta, da una coroutine. */
    suspend fun prepare() {
        val files = withContext(Dispatchers.Default) {
            val dir = File(context.cacheDir, "tondino_audio_v1")
            dir.mkdirs()
            TondinoSound.entries.map { s ->
                File(dir, s.name.lowercase() + ".wav").also { f ->
                    if (!f.exists() || f.length() < 100) {
                        val rate = if (s == TondinoSound.MUSIC) 16000 else 22050
                        val tmp = File(dir, f.name + ".tmp")
                        tmp.writeBytes(wav(TondinoSynth.make(s, rate), rate))
                        tmp.renameTo(f)
                    }
                }
            }
        }
        if (released) return
        files.forEachIndexed { i, f -> ids[i] = pool.load(f.path, 1) }
    }

    fun play(s: TondinoSound) {
        if (!enabled || released || !ready[s.ordinal]) return
        pool.play(ids[s.ordinal], s.volume, s.volume, 1, 0, 1f)
    }

    /** Suono d'ambiente continuo (null = nessuno). */
    fun setLoop(s: TondinoSound?) {
        wantLoop = s
        apply()
    }

    fun setMusic(on: Boolean) {
        wantMusic = on
        apply()
    }

    private fun apply() {
        if (released) return
        val l = if (enabled) wantLoop else null
        if (l != curLoop || (l != null && loopStream == 0)) {
            if (loopStream != 0) {
                pool.stop(loopStream)
                loopStream = 0
            }
            curLoop = l
            if (l != null && ready[l.ordinal]) loopStream = pool.play(ids[l.ordinal], l.volume, l.volume, 1, -1, 1f)
        }
        val m = enabled && wantMusic
        val mi = TondinoSound.MUSIC.ordinal
        if (m && musicStream == 0 && ready[mi]) {
            musicStream = pool.play(ids[mi], TondinoSound.MUSIC.volume, TondinoSound.MUSIC.volume, 0, -1, 1f)
        } else if (!m && musicStream != 0) {
            pool.stop(musicStream)
            musicStream = 0
        }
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
}

/** Sintesi dei suoni: rumore filtrato, onde semplici e inviluppi. Tutto deterministico (seme fisso). */
private object TondinoSynth {
    private const val TAU = (2 * PI).toFloat()

    fun make(s: TondinoSound, sr: Int): FloatArray = normalize(
        when (s) {
            TondinoSound.SNORE -> snore(sr)
            TondinoSound.SHOWER -> shower(sr)
            TondinoSound.KEYS -> keys(sr)
            TondinoSound.TV -> tv(sr)
            TondinoSound.BIRDS -> birds(sr)
            TondinoSound.MUSIC -> music(sr)
            TondinoSound.CASH -> cash(sr)
            TondinoSound.EAT -> eat(sr)
            TondinoSound.COIN -> notes(sr, listOf(988f to 0.08f, 1319f to 0.28f), 0.12f)
            TondinoSound.BLIP -> notes(sr, listOf(880f to 0.06f), 0.03f)
            TondinoSound.POP -> sweep(sr, 380f, 900f, 0.12f)
            TondinoSound.ALERT -> notes(sr, listOf(784f to 0.16f, 523f to 0.3f), 0.15f)
            TondinoSound.WIN -> notes(sr, listOf(523f to 0.13f, 659f to 0.13f, 784f to 0.13f, 1047f to 0.6f), 0.25f)
            TondinoSound.LOSE -> notes(sr, listOf(523f to 0.25f, 466f to 0.25f, 392f to 0.25f, 311f to 0.7f), 0.3f)
            TondinoSound.FAINT -> sweep(sr, 620f, 140f, 0.8f, vibrato = true)
        },
        if (s == TondinoSound.MUSIC) 0.7f else 0.85f,
    )

    private fun normalize(a: FloatArray, peak: Float): FloatArray {
        var m = 0.0001f
        for (v in a) m = maxOf(m, abs(v))
        val k = peak / m
        for (i in a.indices) a[i] *= k
        return a
    }

    private fun buf(sr: Int, seconds: Float) = FloatArray((sr * seconds).toInt())

    /** Russare: inspirazione ronzante a bassa frequenza, poi espirazione soffiata. */
    private fun snore(sr: Int): FloatArray {
        val out = buf(sr, 3.0f)
        val rnd = Random(1)
        var lp = 0f
        var lp2 = 0f
        for (i in out.indices) {
            val t = i / sr.toFloat()
            val noise = rnd.nextFloat() * 2f - 1f
            if (t < 1.4f) {
                val e = sin(PI.toFloat() * t / 1.4f).pow(1.5f)
                val saw = 2f * ((t * 52f) % 1f) - 1f
                lp += (noise * 0.6f + saw * 0.7f - lp) * 0.07f
                val flutter = 0.55f + 0.45f * sin(TAU * 26f * t)
                out[i] = lp * flutter * e
            } else if (t in 1.6f..2.8f) {
                val e = sin(PI.toFloat() * (t - 1.6f) / 1.2f)
                lp2 += (noise - lp2) * 0.04f
                out[i] = lp2 * e * 0.45f
            }
        }
        return out
    }

    /** Doccia: fruscio d'acqua (rumore filtrato) con qualche goccia. */
    private fun shower(sr: Int): FloatArray {
        val out = buf(sr, 2.0f)
        val rnd = Random(2)
        var lp = 0f
        var sm = 0f
        for (i in out.indices) {
            val t = i / sr.toFloat()
            val n = rnd.nextFloat() * 2f - 1f
            lp += (n - lp) * 0.12f
            sm += ((n - lp) - sm) * 0.55f
            out[i] = sm * (0.85f + 0.15f * sin(TAU * t))
        }
        repeat(14) {
            val start = rnd.nextInt(out.size - sr / 20)
            val f = 1500f + rnd.nextFloat() * 1800f
            for (k in 0 until sr / 25) {
                val tk = k / sr.toFloat()
                out[start + k] += sin(TAU * f * tk * (1f + tk * 8f)) * exp(-tk / 0.008f) * 0.35f
            }
        }
        return out
    }

    /** Tastiera: tasti a ritmo irregolare, ogni tanto la barra spaziatrice. */
    private fun keys(sr: Int): FloatArray {
        val out = buf(sr, 2.0f)
        val rnd = Random(3)
        var t = 0.04f
        var count = 0
        while (t < 1.94f) {
            val space = ++count % 9 == 0
            val start = (t * sr).toInt()
            val f = if (space) 520f else 1700f + rnd.nextFloat() * 1600f
            val amp = 0.5f + rnd.nextFloat() * 0.4f
            val len = sr / 30
            for (k in 0 until len) {
                if (start + k >= out.size) break
                val tk = k / sr.toFloat()
                val click = (rnd.nextFloat() * 2f - 1f) * exp(-tk / (if (space) 0.008f else 0.003f))
                val tone = sin(TAU * f * tk) * exp(-tk / (if (space) 0.02f else 0.007f)) * 0.5f
                out[start + k] += (click + tone) * amp
            }
            t += if (rnd.nextFloat() < 0.12f) 0.25f + rnd.nextFloat() * 0.2f else 0.06f + rnd.nextFloat() * 0.12f
        }
        return out
    }

    /** TV: voci finte e ovattate (sillabe a tono variabile), due "presentatori" che si alternano. */
    private fun tv(sr: Int): FloatArray {
        val out = buf(sr, 3.2f)
        val rnd = Random(4)
        var t = 0.05f
        var speaker = 0
        var phase = 0f
        while (t < 3.05f) {
            if (rnd.nextFloat() < 0.18f) speaker = 1 - speaker
            val base = if (speaker == 0) 135f else 215f
            val len = 0.1f + rnd.nextFloat() * 0.16f
            val bend = (rnd.nextFloat() - 0.5f) * 0.35f
            val start = (t * sr).toInt()
            val n = (len * sr).toInt()
            for (k in 0 until n) {
                if (start + k >= out.size) break
                val p = k / n.toFloat()
                val f0 = base * (1f + bend * p)
                phase += f0 / sr
                var v = 0f
                for (h in 1..6) v += sin(TAU * h * phase) / h
                out[start + k] += v * sin(PI.toFloat() * p)
            }
            t += len + if (rnd.nextFloat() < 0.15f) 0.2f + rnd.nextFloat() * 0.2f else 0.02f + rnd.nextFloat() * 0.06f
        }
        // Altoparlante piccolo: passa-basso + passa-alto, più un filo di fruscio.
        var lp = 0f
        var hp = 0f
        for (i in out.indices) {
            lp += (out[i] - lp) * 0.22f
            hp += (lp - hp) * 0.02f
            out[i] = (lp - hp) + (rnd.nextFloat() - 0.5f) * 0.03f
        }
        return out
    }

    /** Parco: cinguettii brevi e un filo di vento. */
    private fun birds(sr: Int): FloatArray {
        val out = buf(sr, 3.0f)
        val rnd = Random(5)
        var lp = 0f
        for (i in out.indices) {
            lp += ((rnd.nextFloat() * 2f - 1f) - lp) * 0.02f
            out[i] = lp * 0.25f
        }
        repeat(6) {
            var start = rnd.nextInt(out.size - sr / 2)
            val f = 2800f + rnd.nextFloat() * 1500f
            repeat(2 + rnd.nextInt(3)) {
                val n = sr / 25
                var ph = 0f
                for (k in 0 until n) {
                    if (start + k >= out.size) break
                    val p = k / n.toFloat()
                    ph += f * (1f + 0.45f * p) / sr
                    out[start + k] += sin(TAU * ph) * sin(PI.toFloat() * p) * 0.5f
                }
                start += n + sr / 30
            }
        }
        return out
    }

    /** Cassa: due bip dello scanner, cassetto e campanello. */
    private fun cash(sr: Int): FloatArray {
        val out = buf(sr, 1.1f)
        val rnd = Random(6)
        fun beep(at: Float) {
            val s = (at * sr).toInt()
            for (k in 0 until (0.07f * sr).toInt()) {
                val tk = k / sr.toFloat()
                out[s + k] += (sin(TAU * 1760f * tk) + 0.3f * sin(TAU * 5280f * tk)) * 0.5f
            }
        }
        beep(0f)
        beep(0.13f)
        var lp = 0f
        val clunk = (0.3f * sr).toInt()
        for (k in 0 until (0.05f * sr).toInt()) {
            lp += ((rnd.nextFloat() * 2f - 1f) - lp) * 0.2f
            out[clunk + k] += lp * exp(-k / (0.012f * sr)) * 1.2f
        }
        val bell = (0.34f * sr).toInt()
        for (k in 0 until out.size - bell) {
            val tk = k / sr.toFloat()
            val e = exp(-tk / 0.22f)
            out[bell + k] += (sin(TAU * 2093f * tk) + 0.7f * sin(TAU * 2637f * tk) + 0.5f * sin(TAU * 3136f * tk) + 0.3f * sin(TAU * 4186f * tk)) * e * 0.4f
        }
        return out
    }

    /** Mangiare: tre morsi croccanti. */
    private fun eat(sr: Int): FloatArray {
        val out = buf(sr, 0.9f)
        val rnd = Random(7)
        for (b in 0 until 3) {
            val s = (b * 0.28f * sr).toInt()
            var lp1 = 0f
            var lp2 = 0f
            for (k in 0 until (0.08f * sr).toInt()) {
                val n = rnd.nextFloat() * 2f - 1f
                lp1 += (n - lp1) * 0.35f
                lp2 += (n - lp2) * 0.05f
                out[s + k] += (lp1 - lp2) * exp(-k / (0.022f * sr))
            }
        }
        return out
    }

    /** Note in sequenza con timbro "carillon"; [tail] = coda dell'ultima nota. */
    private fun notes(sr: Int, seq: List<Pair<Float, Float>>, tail: Float): FloatArray {
        val total = seq.sumOf { it.second.toDouble() }.toFloat() + tail
        val out = buf(sr, total)
        var at = 0f
        for ((f, d) in seq) {
            val s = (at * sr).toInt()
            for (k in 0 until out.size - s) {
                val tk = k / sr.toFloat()
                val e = minOf(1f, tk / 0.004f) * exp(-tk / (d * 0.9f + 0.04f))
                out[s + k] += (sin(TAU * f * tk) + 0.25f * sin(TAU * 2f * f * tk)) * e
            }
            at += d
        }
        return out
    }

    private fun sweep(sr: Int, from: Float, to: Float, len: Float, vibrato: Boolean = false): FloatArray {
        val out = buf(sr, len)
        var ph = 0f
        for (i in out.indices) {
            val p = i / out.size.toFloat()
            val f = from + (to - from) * p
            ph += f * (if (vibrato) 1f + 0.04f * sin(TAU * 7f * i / sr) else 1f) / sr
            out[i] = sin(TAU * ph) * sin(PI.toFloat() * p).pow(0.6f) * (1f - p * 0.5f)
        }
        return out
    }

    /**
     * Melodia di sottofondo: 8 battute (Do – La min – Fa – Sol) a 120 bpm, carillon + basso.
     * Le code delle note "girano" sull'inizio del buffer: il loop non ha stacchi.
     */
    private fun music(sr: Int): FloatArray {
        val beat = 0.5f
        val out = buf(sr, beat * 32)
        val n = out.size
        val melody = intArrayOf(
            72, 76, 79, 76, 74, 72, -1, 67,
            69, 72, 76, 74, 72, 69, -1, -1,
            65, 69, 72, 77, 76, 74, 72, -1,
            71, 74, 79, 77, 74, 71, 67, -1,
        )
        val bass = intArrayOf(48, 45, 41, 43)
        fun freq(m: Int) = 440f * 2f.pow((m - 69) / 12f)
        fun note(m: Int, at: Float, amp: Float, decay: Float, harm: Float) {
            val f = freq(m)
            val s = (at * sr).toInt()
            val len = (decay * 5f * sr).toInt().coerceAtMost(n)
            for (k in 0 until len) {
                val tk = k / sr.toFloat()
                val e = minOf(1f, tk / 0.006f) * exp(-tk / decay)
                out[(s + k) % n] += (sin(TAU * f * tk) + harm * sin(TAU * 2f * f * tk)) * e * amp
            }
        }
        melody.forEachIndexed { i, m -> if (m > 0) note(m, i * beat, 0.5f, 0.38f, 0.3f) }
        for (bar in 0 until 8) {
            val root = bass[bar / 2]
            note(root, bar * 4 * beat, 0.45f, 0.7f, 0.1f)
            note(root + 7, (bar * 4 + 2) * beat, 0.3f, 0.6f, 0.1f)
        }
        return out
    }
}
