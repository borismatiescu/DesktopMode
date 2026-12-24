package it.brm4t.desktopmode.presentation

/**
 * Impostazioni grafiche di Curva: ogni miglioramento si accende o si spegne da solo (pannello
 * "Grafica" del menu), e la [quality] decide quanto costa ciò che è acceso.
 *
 * Kotlin puro: si salva come testo ([encode]/[decode]) e si prova con i test unitari.
 */
data class KartGfx(
    /** Stile della scena: [LOOK_TRACK] = quello scritto nella pista, [LOOK_CLASSIC] = la grafica di prima, poi i temi. */
    val look: Int = LOOK_TRACK,
    /** 0 automatica (secondo i riquadri), 1 bassa, 2 media, 3 alta. */
    val quality: Int = 0,
    /** Kart disegnati da ogni lato (immagini preparate all'avvio) invece che sempre da dietro. */
    val kart3d: Boolean = true,
    /** Nuvole, stelle e alone del sole. */
    val clouds: Boolean = true,
    /** File di montagne all'orizzonte. */
    val mountains: Boolean = true,
    /** Bordo pista: 0 niente, 1 poco, 2 tutto (alberi, rocce, gomme, cartelloni, lampioni, tribune). */
    val props: Int = 2,
    /** Fumo, polvere e scintille. */
    val particles: Boolean = true,
    /** Il campo visivo si allarga con la velocità e col turbo. */
    val fov: Boolean = true,
    /** Scossa dello schermo negli urti. */
    val shake: Boolean = true,
    /** Linee di velocità col turbo. */
    val speedLines: Boolean = true,
    /** Grana fine del terreno vicino alla camera. */
    val grain: Boolean = true,
    /** Scritte nuove (posizione grande, giro, 3-2-1 animato, podio) invece di quelle di prima. */
    val newHud: Boolean = true,
) {
    /**
     * Livello effettivo 0 (basso) … 2 (alto). In automatico dipende dai riquadri: con uno solo c'è
     * tutto il telefono per una vista, con 3–4 ogni cosa si disegna 3–4 volte.
     */
    fun level(views: Int): Int = when (quality) {
        1 -> 0
        2 -> 1
        3 -> 2
        else -> when {
            views <= 1 -> 2
            views == 2 -> 1
            else -> 0
        }
    }

    /** Tema della scena per la pista [trackTheme] (dal file); null = grafica di prima. */
    fun theme(trackTheme: String?): KartTheme? = when (look) {
        LOOK_CLASSIC -> null
        LOOK_TRACK -> KartTheme.byName(trackTheme) ?: KartTheme.NOTTE
        else -> KartTheme.ALL.getOrNull(look - 2) ?: KartTheme.NOTTE
    }

    fun encode(): String = listOf(
        "look=$look", "q=$quality", "k3=${b(kart3d)}", "cl=${b(clouds)}", "mo=${b(mountains)}", "pr=$props",
        "pa=${b(particles)}", "fov=${b(fov)}", "sh=${b(shake)}", "sl=${b(speedLines)}", "gr=${b(grain)}", "hud=${b(newHud)}",
    ).joinToString(";")

    /** Voci del pannello (etichetta, valore), nello stesso ordine di [change]. */
    fun rows(): List<Pair<String, String>> = listOf(
        "Stile" to LOOKS[look],
        "Qualità" to QUALITIES[quality],
        "Kart" to if (kart3d) "Da ogni lato" else "Da dietro",
        "Cielo" to if (clouds) "Nuvole e stelle" else "Semplice",
        "Montagne" to yes(mountains),
        "Bordo pista" to PROPS[props],
        "Fumo e scintille" to yes(particles),
        "Senso di velocità" to yes(fov),
        "Scosse" to yes(shake),
        "Linee del turbo" to yes(speedLines),
        "Grana del terreno" to yes(grain),
        "Scritte" to if (newHud) "Nuove" else "Di prima",
    )

    /** Riga [row] del pannello un passo avanti o indietro ([delta] = ±1); i sì/no si invertono. */
    fun change(row: Int, delta: Int): KartGfx = when (row) {
        0 -> copy(look = cycle(look, delta, LOOKS.size))
        1 -> copy(quality = cycle(quality, delta, QUALITIES.size))
        2 -> copy(kart3d = !kart3d)
        3 -> copy(clouds = !clouds)
        4 -> copy(mountains = !mountains)
        5 -> copy(props = cycle(props, delta, PROPS.size))
        6 -> copy(particles = !particles)
        7 -> copy(fov = !fov)
        8 -> copy(shake = !shake)
        9 -> copy(speedLines = !speedLines)
        10 -> copy(grain = !grain)
        11 -> copy(newHud = !newHud)
        else -> this
    }

    companion object {
        const val LOOK_TRACK = 0
        const val LOOK_CLASSIC = 1
        val LOOKS = listOf("Della pista", "Di prima") + listOf("Notte", "Giorno", "Tramonto", "Neve", "Deserto")
        val QUALITIES = listOf("Automatica", "Bassa", "Media", "Alta")
        val PROPS = listOf("Niente", "Poco", "Tutto")
        const val ROWS = 12

        private fun b(v: Boolean) = if (v) "1" else "0"
        private fun yes(v: Boolean) = if (v) "Sì" else "No"
        private fun cycle(v: Int, d: Int, n: Int) = ((v + d) % n + n) % n

        /** Legge le impostazioni salvate; ciò che manca o non torna resta com'è di serie. */
        fun decode(s: String?): KartGfx {
            if (s.isNullOrBlank()) return KartGfx()
            val m = s.split(';').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            val d = KartGfx()
            fun int(k: String, def: Int, n: Int) = m[k]?.toIntOrNull()?.takeIf { it in 0 until n } ?: def
            fun bool(k: String, def: Boolean) = when (m[k]) { "1" -> true; "0" -> false; else -> def }
            return KartGfx(
                look = int("look", d.look, LOOKS.size),
                quality = int("q", d.quality, QUALITIES.size),
                kart3d = bool("k3", d.kart3d),
                clouds = bool("cl", d.clouds),
                mountains = bool("mo", d.mountains),
                props = int("pr", d.props, PROPS.size),
                particles = bool("pa", d.particles),
                fov = bool("fov", d.fov),
                shake = bool("sh", d.shake),
                speedLines = bool("sl", d.speedLines),
                grain = bool("gr", d.grain),
                newHud = bool("hud", d.newHud),
            )
        }
    }
}

/**
 * Sterzo del touchpad (telefono; lo stesso conto è in kart.html per gli amici): spostamento orizzontale
 * dal punto d'appoggio diviso per [full] (trascinamento per sterzare tutto), lineare, con un filo di
 * zona morta per i tremolii del dito.
 */
internal fun steerFromDrag(dx: Float, full: Float): Float {
    val v = (dx / full).coerceIn(-1f, 1f)
    val dead = 0.04f
    return if (kotlin.math.abs(v) < dead) 0f else (v - dead * kotlin.math.sign(v)) / (1f - dead)
}

/**
 * Tema della scena (colori ARGB): cielo, nebbia, terreno, pista, bordo pista. [veg] dice che
 * vegetazione cresce attorno alla pista (alberi, pini, cactus…), [lamps] quanto sono accesi i lampioni.
 */
class KartTheme(
    val name: String,
    /** Cielo dall'alto all'orizzonte. */
    val sky: IntArray,
    val fog: Int,
    /** Sole o luna: direzione nel mondo (radianti), altezza (0 orizzonte, 1 in alto), raggio (frazione dell'altezza), colore. */
    val sunAz: Float, val sunEl: Float, val sunR: Float, val sunCol: Int,
    val stars: Boolean,
    val cloud: Int, val cloudAlpha: Float,
    /** Montagne dalla più lontana alla più vicina. */
    val mount: IntArray,
    /** Terreno fuori dal mondo, prato (due strisce), ghiaia, asfalto, cordoli, bordo. */
    val out: Int, val grassA: Int, val grassB: Int, val gravel: Int, val asphalt: Int,
    /** Cordolo colorato; 0 = colore d'accento. */
    val kerbA: Int, val kerbB: Int, val edge: Int,
    /** Fumo e polvere (RGB). */
    val smoke: Int, val dust: Int,
    val veg: List<Veg>,
    val leaf: IntArray, val trunk: Int, val rock: Int,
    val board: Int, val stand: Int,
    val lamps: Float,
    val fogDist: Float,
    val shadow: Float,
) {
    enum class Veg { TREE, PINE, ROCK, CACTUS, SNOW_PINE, BUSH }

    companion object {
        private fun c(v: Long) = v.toInt()

        val NOTTE = KartTheme(
            "notte", intArrayOf(c(0xFF04050B), c(0xFF0C1033), c(0xFF2B2150)), c(0xFF221D40),
            -0.9f, 0.62f, 0.026f, c(0xFF8088A8), true, c(0xFF1B1E3A), 0.55f,
            intArrayOf(c(0xFF1F1E46), c(0xFF151733), c(0xFF0B0E1F)),
            c(0xFF0A1413), c(0xFF0D1918), c(0xFF10201D), c(0xFF1C1D25), c(0xFF262832),
            0, c(0xFFDFE3EA), c(0xFFCFD4DE), c(0xFFAAAFCD), c(0xFF6E7896),
            listOf(Veg.TREE, Veg.TREE, Veg.PINE, Veg.ROCK),
            intArrayOf(c(0xFF143233), c(0xFF1C4544), c(0xFF29605D), c(0xFF0F2A2A), c(0xFF18403D)), c(0xFF2A1F18), c(0xFF3A3D4C),
            c(0xFF12141C), c(0xFF22242E), 1f, 2400f, 0.45f,
        )
        val GIORNO = KartTheme(
            "giorno", intArrayOf(c(0xFF2F6FD0), c(0xFF79B2EE), c(0xFFD4EBF8)), c(0xFFCFE4F1),
            -0.5f, 0.72f, 0.03f, c(0xFFFFEDBF), false, c(0xFFFFFFFF), 0.85f,
            intArrayOf(c(0xFFA9C1D8), c(0xFF7E9FB6), c(0xFF5F8A63)),
            c(0xFF4A9238), c(0xFF4F9A3C), c(0xFF5AA846), c(0xFFCDB88F), c(0xFF575A62),
            c(0xFFD93B3B), c(0xFFF4F4F4), c(0xFFF6F6F6), c(0xFFF5F5F5), c(0xFFBEAA82),
            listOf(Veg.TREE, Veg.TREE, Veg.PINE, Veg.ROCK),
            intArrayOf(c(0xFF2B6E2E), c(0xFF3B8C3E), c(0xFF5AAE52), c(0xFF24603A), c(0xFF33804C)), c(0xFF6B4A2F), c(0xFF8F9198),
            c(0xFFFFFFFF), c(0xFF9AA0AB), 0f, 3000f, 0.3f,
        )
        val TRAMONTO = KartTheme(
            "tramonto", intArrayOf(c(0xFF262A66), c(0xFFA8507E), c(0xFFFFB26E)), c(0xFFE8A07F),
            -0.35f, 0.1f, 0.06f, c(0xFFFF9E52), false, c(0xFFFF9C82), 0.6f,
            intArrayOf(c(0xFF94527C), c(0xFF63375F), c(0xFF3D2547)),
            c(0xFF355F33), c(0xFF3C6A39), c(0xFF457742), c(0xFF8C705C), c(0xFF3F3B46),
            c(0xFFE04A4A), c(0xFFF4E8DE), c(0xFFF4E8DE), c(0xFFFFE1CD), c(0xFFC89678),
            listOf(Veg.TREE, Veg.TREE, Veg.PINE, Veg.ROCK),
            intArrayOf(c(0xFF26432E), c(0xFF33573A), c(0xFF4A7347), c(0xFF21382A), c(0xFF2D4D36)), c(0xFF4A3020), c(0xFF6E5C68),
            c(0xFF2A1F2E), c(0xFF4A3A4E), 0.6f, 2600f, 0.5f,
        )
        val NEVE = KartTheme(
            "neve", intArrayOf(c(0xFF5D7FA8), c(0xFFA9C2DD), c(0xFFE6EEF5)), c(0xFFDCE6EF),
            -0.7f, 0.45f, 0.028f, c(0xFFFFF4E0), false, c(0xFFF2F6FA), 0.8f,
            intArrayOf(c(0xFFC9D6E3), c(0xFF9FB2C6), c(0xFF7D93A8)),
            c(0xFFE4ECF2), c(0xFFE8EFF5), c(0xFFDDE6EE), c(0xFF9AA3AE), c(0xFF4E535C),
            c(0xFF2F6FD0), c(0xFFF4F4F4), c(0xFFF6F6F6), c(0xFFFFFFFF), c(0xFFE6EEF6),
            listOf(Veg.SNOW_PINE, Veg.SNOW_PINE, Veg.PINE, Veg.ROCK),
            intArrayOf(c(0xFF2E5540), c(0xFF3C6A50), c(0xFF527F62), c(0xFF234536), c(0xFF2F5A45)), c(0xFF5A4030), c(0xFF77808C),
            c(0xFFFFFFFF), c(0xFF8C96A3), 0f, 2700f, 0.25f,
        )
        val DESERTO = KartTheme(
            "deserto", intArrayOf(c(0xFF3A7BC8), c(0xFF8FC0E8), c(0xFFF3E2C4)), c(0xFFEBD9B9),
            -0.2f, 0.78f, 0.032f, c(0xFFFFF0C8), false, c(0xFFFFF8EC), 0.5f,
            intArrayOf(c(0xFFD9B48A), c(0xFFC2905F), c(0xFFA86F45)),
            c(0xFFD7B47E), c(0xFFDDBB86), c(0xFFD2AE77), c(0xFFB58C5C), c(0xFF5B5550),
            c(0xFFE0762F), c(0xFFF6EEE2), c(0xFFF6EEE2), c(0xFFFFF0DC), c(0xFFD2AA78),
            listOf(Veg.CACTUS, Veg.CACTUS, Veg.BUSH, Veg.ROCK),
            intArrayOf(c(0xFF4F8A3C), c(0xFF5E9E48), c(0xFF77B45C), c(0xFF7A8A3C), c(0xFF8E9E4A)), c(0xFF6B4A2F), c(0xFFA2765A),
            c(0xFF3A2A22), c(0xFF9C7A5E), 0f, 3200f, 0.35f,
        )
        val ALL = listOf(NOTTE, GIORNO, TRAMONTO, NEVE, DESERTO)
        val NAMES = ALL.map { it.name }

        fun byName(n: String?): KartTheme? = ALL.firstOrNull { it.name == n?.trim()?.lowercase() }
    }
}
