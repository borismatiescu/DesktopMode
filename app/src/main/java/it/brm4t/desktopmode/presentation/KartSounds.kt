package it.brm4t.desktopmode.presentation

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Regia dei suoni di Curva: guarda la gara a ogni fotogramma e decide cosa suona e quanto forte
 * (KartAudio poi li suona). Tutti i kart sull'unico altoparlante, come nei giochi a schermo diviso
 * delle console:
 * - conto alla rovescia, via e "Ultimo giro!" una volta sola;
 * - ogni kart seguito da un riquadro è un "ascoltatore": gli altri kart si sentono in base alla
 *   distanza dall'ascoltatore più vicino (i robot lontani tacciono);
 * - il kart del telefono è il più forte, gli altri un po' più bassi, e il mix si abbassa quando
 *   si sentono più motori insieme (non gracchia);
 * - ogni kart ha un motore col suo tono, così quattro motori uguali non fanno "uà-uà";
 * - oggetto preso, scintille e giri solo per i giocatori veri (dei robot non interessano).
 */
class KartSoundDirector {
    /** Stato di un kart al fotogramma prima: i suoni partono sui cambi. */
    private class Heard {
        var lap = 0
        var item = KartItem.NONE
        var boost = false
        var stun = false
        var drift = 0
        var done = false
        var shield = false
        var slide = false

        fun clear() {
            lap = 0
            item = KartItem.NONE
            boost = false
            stun = false
            drift = 0
            done = false
            shield = false
            slide = false
        }
    }

    private val heard = Array(KartAudio.MAX_KARTS) { Heard() }
    /** Volume di ogni kart in questo fotogramma (riusato: niente array nuovi). */
    private val gains = FloatArray(KartAudio.MAX_KARTS)
    private var lastCountdown = -1
    /** "Ultimo giro!" già annunciato (una volta sola per gara, al primo giocatore che ci arriva). */
    private var finalLapSaid = false

    /** Gara nuova: si riparte da zero. */
    fun reset() {
        lastCountdown = -1
        finalLapSaid = false
        for (h in heard) h.clear()
    }

    /**
     * Un fotogramma: [ears] = kart seguiti dai riquadri; [friends] = posti degli amici in gara (con
     * il kart 0 del telefono sono i "giocatori veri").
     */
    fun update(a: KartAudio, r: KartRace, ears: IntArray, friends: Set<Int>) {
        if (r.phase == KartRace.Phase.COUNTDOWN) {
            val cd = ceil(-r.time).toInt()
            if (cd != lastCountdown && cd in 1..3) a.play(KartSound.BEEP)
            lastCountdown = cd
        } else if (lastCountdown > 0) {
            a.play(KartSound.GO)
            lastCountdown = 0
        }
        val n = minOf(r.karts.size, KartAudio.MAX_KARTS)
        // Volume di ogni kart: distanza dall'ascoltatore più vicino × peso (telefono 1, altri meno).
        val near = r.track.width * HEAR_NEAR
        val far = r.track.width * HEAR_FAR
        var total = 0f
        for (i in 0 until n) {
            val k = r.karts[i]
            var d = Float.MAX_VALUE
            for (e in ears) {
                if (e == i) {
                    d = 0f
                    break
                }
                val o = r.karts.getOrNull(e) ?: continue
                d = minOf(d, hypot(k.x - o.x, k.y - o.y))
            }
            val fall = (1f - (d - near) / (far - near)).coerceIn(0f, 1f)
            gains[i] = fall * fall * (if (i == 0) 1f else OTHER_GAIN)
            if (!k.done) total += gains[i]
        }
        val mix = 1f / sqrt(maxOf(1f, total))
        for (i in 0 until n) {
            val k = r.karts[i]
            val h = heard[i]
            val g = gains[i]
            val human = i == 0 || i in friends
            if (human && k.item != KartItem.NONE && h.item == KartItem.NONE) a.play(KartSound.PICKUP, gain = g)
            // Palla lanciata o olio lasciato (lo scudo ha il suo suono, quando si accende).
            if (k.item == KartItem.NONE && (h.item == KartItem.BALL || h.item == KartItem.OIL) && !k.done) a.play(KartSound.THROW, gain = g)
            h.item = k.item
            val shield = k.shield > 0f
            if (shield && !h.shield) a.play(KartSound.PICKUP, 0.7f, g)
            h.shield = shield
            val slide = k.slide > 0f
            if (slide && !h.slide) a.play(KartSound.HIT, 0.8f, g)
            h.slide = slide
            val boost = k.boost > 0f
            if (boost && !h.boost) a.play(KartSound.BOOST, gain = g)
            h.boost = boost
            val stun = k.stun > 0f
            if (stun && !h.stun) a.play(KartSound.HIT, gain = g)
            h.stun = stun
            // Scintille: un "ding" più acuto a ogni livello della derapata.
            val lv = if (k.drifting) KartRace.driftLevel(k.driftT) else 0
            if (human && lv > h.drift) a.play(KartSound.SPARK, 1f + 0.25f * lv, g)
            h.drift = lv
            if (k.maxLap > h.lap) {
                if (human && k.maxLap >= 2 && !k.done) {
                    val last = k.maxLap == r.laps && !finalLapSaid
                    if (last) finalLapSaid = true
                    a.play(if (last) KartSound.FINAL_LAP else KartSound.LAP, gain = maxOf(g, OTHER_GAIN))
                }
                h.lap = k.maxLap
            }
            if (human && k.done && !h.done) a.play(KartSound.FINISH, gain = maxOf(g, OTHER_GAIN))
            h.done = k.done
            // Motore: dal minimo (fermo) al massimo (turbo), col tono del kart; spento all'arrivo.
            val sp = (abs(k.forward) / r.maxSpeed).coerceIn(0f, 1.5f)
            val rate = if (k.done) 0f else (0.6f + 0.85f * sp) * ENGINE_TUNE[i]
            // Gomme che stridono: derapata, testacoda sull'olio, ruote che slittano alla partenza bruciata.
            val skid = (k.drifting || k.slide > 0f || k.spin > 0f) && !k.done
            a.setLoops(i, rate, g * mix, if (skid) g * mix else 0f)
        }
    }

    companion object {
        /** Fino a questa distanza (in larghezze di strada) un kart si sente pieno… */
        const val HEAR_NEAR = 1.5f
        /** …e da qui in poi non si sente più. */
        const val HEAR_FAR = 8f
        /** Volume dei kart che non sono del telefono (amici e robot). */
        const val OTHER_GAIN = 0.7f
        /** Tono di base del motore di ogni kart: diversi, così più motori vicini non battono fra loro. */
        val ENGINE_TUNE = floatArrayOf(1f, 1.1f, 0.91f, 1.2f)
    }
}
