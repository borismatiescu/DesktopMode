package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.DesktopSession
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

// ---------------------------------------------------------------- Costanti

/** Campo di gioco in unità logiche (16:9): la grafica si adatta alla risoluzione della TV. */
private const val W = 1600f
private const val H = 900f
private const val PLAYER_R = 16f
private const val ORBIT_R = 58f
private const val MAX_ORBIT = 12
private const val START_ORBIT = 3
private const val PLAYER_SPEED = 440f
private const val DASH_SPEED = 1500f
private const val DASH_TIME = 0.16f
private const val DASH_COOLDOWN = 0.8f
private const val BOLT_SPEED = 1350f
private const val MAGNET_R = 130f
private const val START_LIVES = 3
private const val MAX_MULTIPLIER = 8
/** Uccisioni di fila (senza essere colpiti) per salire di un moltiplicatore. */
private const val KILLS_PER_LEVEL = 6
private const val MAX_PARTICLES = 500
private const val TWO_PI = (2 * PI).toFloat()

private const val K_DRIFTER = 0
private const val K_DART = 1
private const val K_SPLITTER = 2
private const val K_MINI = 3
private const val K_SHOOTER = 4
private const val K_BOSS = 5

private val Cyan = Color(0xFF5CE1E6)
private val Magenta = Color(0xFFE94BD8)
private val Orange = Color(0xFFFFA23A)
private val Lime = Color(0xFFB6F24A)
private val Violet = Color(0xFF9B7BFF)
private val BossRed = Color(0xFFFF4D5E)
private val BulletPink = Color(0xFFFF5C7A)

// ---------------------------------------------------------------- Entità

private class Enemy(
    val kind: Int,
    var x: Float,
    var y: Float,
    val r: Float,
    var hp: Int,
    val speed: Float,
    val points: Int,
) {
    val maxHp = hp
    var vx = 0f
    var vy = 0f
    /** Timer generico (carica del dardo, colpi del tiratore e del guardiano). */
    var t = 1f
    /** Secondo timer (il guardiano chiama rinforzi). */
    var t2 = 5f
    var charging = false
    /** Comparsa: finché è > 0 il nemico lampeggia, non si muove e non fa male. */
    var spawn = 0.7f
    var flash = 0f
    var angle = 0f
}

/** Frammento lanciato. */
private class Bolt(var x: Float, var y: Float, val vx: Float, val vy: Float) {
    var life = 1.3f
    var dead = false
}

/** Colpo nemico. */
private class Bullet(var x: Float, var y: Float, val vx: Float, val vy: Float) {
    var life = 6f
    var dead = false
}

/** Frammento a terra da raccogliere. */
private class Pickup(var x: Float, var y: Float) {
    var life = 9f
    var age = 0f
}

private class Particle(
    var x: Float,
    var y: Float,
    var vx: Float,
    var vy: Float,
    var life: Float,
    val max: Float,
    val color: Color,
    val size: Float,
)

// ---------------------------------------------------------------- Stato e logica

/**
 * "Orbita": arena vista dall'alto. I frammenti raccolti girano attorno al nucleo e fanno da scudo
 * (ogni nemico o colpo che li tocca ne rompe uno); lanciandoli diventano l'unica arma, e quelli
 * che mancano il bersaglio restano a terra da riprendere. Ondate sempre più fitte, un guardiano
 * ogni 4 ondate, moltiplicatore che sale finché non si viene colpiti.
 *
 * Gli input arrivano dal controller (GamepadInput) e dai comandi sul telefono (GamePhoneControls);
 * il motore gira solo mentre la partita è in corso e la finestra è visibile.
 */
class OrbitGame : InternalGame {
    enum class Phase { READY, PLAYING, PAUSED, OVER }

    var phase by mutableStateOf(Phase.READY)
        private set
    var score by mutableIntStateOf(0)
        private set
    var multiplier by mutableIntStateOf(1)
        private set
    var lives by mutableIntStateOf(START_LIVES)
        private set
    var wave by mutableIntStateOf(0)
        private set
    var best by mutableIntStateOf(DesktopSession.orbitBest)
        private set
    var newRecord by mutableStateOf(false)
        private set
    var banner by mutableStateOf<String?>(null)
        private set

    /** Cambia a ogni fotogramma: il Canvas si ridisegna (solo disegno, niente ricomposizione). */
    var frame by mutableLongStateOf(0L)
        private set

    // --- Input (scritti dal controller e dal telefono, letti a ogni fotogramma) ---

    /** Levetta sinistra del controller (-1..1). */
    override var padMove = Offset.Zero
    /** Levetta destra del controller: mira. */
    override var padAim = Offset.Zero
    /** Joystick virtuale del telefono. */
    override var touchMove = Offset.Zero
    override var keyUp = false
    override var keyDown = false
    override var keyLeft = false
    override var keyRight = false
    private var throwQueued = false
    private var dashQueued = false

    // --- Mondo ---

    private val rnd = Random(System.nanoTime())
    private var px = W / 2
    private var py = H / 2
    private var vx = 0f
    private var vy = 0f
    /** Direzione "di sguardo" (ultima direzione di movimento). */
    private var fx = 1f
    private var fy = 0f
    private var dashT = 0f
    private var dashCd = 0f
    private var dashX = 0f
    private var dashY = 0f
    private var invuln = 0f
    private var orbitCount = START_ORBIT
    private var orbitAngle = 0f
    private val enemies = ArrayList<Enemy>()
    private val newEnemies = ArrayList<Enemy>()
    private val bolts = ArrayList<Bolt>()
    private val bullets = ArrayList<Bullet>()
    private val pickups = ArrayList<Pickup>()
    private val particles = ArrayList<Particle>()
    private var toSpawn = 0
    private var bossPending = false
    private var spawnT = 0f
    private var breakT = 0f
    private var bannerT = 0f
    private var shardT = 0f
    private var shake = 0f
    private var streak = 0
    private var time = 0f

    // --- Azioni ---

    /** A / LANCIA: lancia i frammenti; a partita ferma inizia, in pausa riprende. */
    fun pressThrow() {
        when (phase) {
            Phase.READY, Phase.OVER -> start()
            Phase.PAUSED -> resume()
            Phase.PLAYING -> throwQueued = true
        }
    }

    fun pressDash() {
        if (phase == Phase.PLAYING) dashQueued = true
    }

    /** Controller: A / RT = lancia; X, Y, LB, RB, LT = scatto (solo alla pressione). */
    override fun onButton(button: GameButton, pressed: Boolean): Boolean {
        if (!pressed) return true
        when (button) {
            GameButton.A, GameButton.R2 -> pressThrow()
            else -> pressDash()
        }
        return true
    }

    @Composable
    override fun PhoneControls(modifier: Modifier, onTouchpad: () -> Unit) {
        GamePhoneControls(this, modifier, onTouchpad)
    }

    /** Start / Pausa. */
    override fun togglePause() {
        when (phase) {
            Phase.PLAYING -> pause()
            Phase.PAUSED -> resume()
            Phase.READY, Phase.OVER -> start()
        }
    }

    override fun pause() {
        if (phase == Phase.PLAYING) phase = Phase.PAUSED
        clearInput()
    }

    fun resume() {
        if (phase == Phase.PAUSED) phase = Phase.PLAYING
    }

    /** Indietro: in partita mette in pausa (true); in pausa o a gioco fermo lascia ridurre la finestra (false). */
    override fun handleBack(): Boolean {
        if (phase == Phase.PLAYING) {
            pause()
            return true
        }
        return false
    }

    private fun clearInput() {
        padMove = Offset.Zero
        padAim = Offset.Zero
        touchMove = Offset.Zero
        keyUp = false
        keyDown = false
        keyLeft = false
        keyRight = false
        throwQueued = false
        dashQueued = false
    }

    private fun start() {
        enemies.clear()
        newEnemies.clear()
        bolts.clear()
        bullets.clear()
        pickups.clear()
        particles.clear()
        px = W / 2
        py = H / 2
        vx = 0f
        vy = 0f
        dashT = 0f
        dashCd = 0f
        invuln = 1f
        orbitCount = START_ORBIT
        streak = 0
        time = 0f
        shake = 0f
        shardT = 1f
        breakT = 0f
        score = 0
        multiplier = 1
        lives = START_LIVES
        wave = 0
        newRecord = false
        throwQueued = false
        dashQueued = false
        nextWave()
        phase = Phase.PLAYING
    }

    private fun nextWave() {
        wave++
        bossPending = wave % 4 == 0
        toSpawn = if (bossPending) 2 + wave / 2 else 5 + wave * 3
        spawnT = 1f
        showBanner(if (bossPending) "Ondata $wave — Guardiano" else "Ondata $wave")
    }

    private fun showBanner(text: String) {
        banner = text
        bannerT = 2f
    }

    // --- Aggiornamento (dt in secondi) ---

    fun update(dt: Float) {
        if (phase != Phase.PLAYING) return
        time += dt
        updatePlayer(dt)
        updateBolts(dt)
        updateEnemies(dt)
        updateBullets(dt)
        updatePickups(dt)
        updateSpawns(dt)
        updateParticles(dt)
        shake = max(0f, shake - dt * 30f)
        if (bannerT > 0f) {
            bannerT -= dt
            if (bannerT <= 0f) banner = null
        }
        frame++
    }

    private fun updatePlayer(dt: Float) {
        var mx = padMove.x + touchMove.x + (if (keyRight) 1f else 0f) - (if (keyLeft) 1f else 0f)
        var my = padMove.y + touchMove.y + (if (keyDown) 1f else 0f) - (if (keyUp) 1f else 0f)
        val ml = hypot(mx, my)
        if (ml > 1f) {
            mx /= ml
            my /= ml
        }
        if (ml > 0.2f) {
            fx = mx / ml
            fy = my / ml
        }
        dashCd -= dt
        invuln -= dt
        if (dashQueued && dashCd <= 0f) {
            dashX = fx
            dashY = fy
            dashT = DASH_TIME
            dashCd = DASH_COOLDOWN
            invuln = max(invuln, DASH_TIME + 0.15f)
            burst(px, py, Cyan, 10, 220f)
        }
        dashQueued = false
        if (dashT > 0f) {
            dashT -= dt
            vx = dashX * DASH_SPEED
            vy = dashY * DASH_SPEED
            addParticle(px, py, 0f, 0f, 0.25f, Cyan, 6f)
        } else {
            val k = 1f - exp(-14f * dt)
            vx += (mx * PLAYER_SPEED - vx) * k
            vy += (my * PLAYER_SPEED - vy) * k
        }
        px = (px + vx * dt).coerceIn(PLAYER_R, W - PLAYER_R)
        py = (py + vy * dt).coerceIn(PLAYER_R, H - PLAYER_R)
        orbitAngle = (orbitAngle + dt * 2.8f) % TWO_PI
        if (throwQueued) throwShards(mx, my, hypot(mx, my))
        throwQueued = false
    }

    /** Mira: levetta destra, poi direzione di movimento, poi nemico più vicino, poi sguardo. */
    private fun throwShards(mx: Float, my: Float, ml: Float) {
        if (orbitCount <= 0) return
        var ax: Float
        var ay: Float
        val al = padAim.getDistance()
        if (al > 0.3f) {
            ax = padAim.x / al
            ay = padAim.y / al
        } else if (ml > 0.2f) {
            ax = mx / ml
            ay = my / ml
        } else {
            val near = nearestEnemy()
            if (near != null) {
                val d = max(1f, hypot(near.x - px, near.y - py))
                ax = (near.x - px) / d
                ay = (near.y - py) / d
            } else {
                ax = fx
                ay = fy
            }
        }
        val base = atan2(ay, ax)
        val n = orbitCount
        val spread = min(0.55f, 0.07f * (n - 1))
        for (i in 0 until n) {
            val a = if (n == 1) base else base - spread + 2f * spread * i / (n - 1)
            bolts += Bolt(px + cos(a) * 20f, py + sin(a) * 20f, cos(a) * BOLT_SPEED, sin(a) * BOLT_SPEED)
        }
        orbitCount = 0
        shake = max(shake, 3f)
    }

    private fun nearestEnemy(): Enemy? {
        var best: Enemy? = null
        var bestD = Float.MAX_VALUE
        for (e in enemies) {
            if (e.spawn > 0f) continue
            val d = hypot(e.x - px, e.y - py)
            if (d < bestD) {
                bestD = d
                best = e
            }
        }
        return best
    }

    private fun updateBolts(dt: Float) {
        for (b in bolts) {
            b.x += b.vx * dt
            b.y += b.vy * dt
            b.life -= dt
            for (e in enemies) {
                if (e.spawn > 0f || e.hp <= 0) continue
                if (hypot(e.x - b.x, e.y - b.y) < e.r + 8f) {
                    damage(e)
                    burst(b.x, b.y, Cyan, 5, 160f)
                    b.dead = true
                    break
                }
            }
            if (b.dead) continue
            // Fuori bersaglio: il frammento cade a terra e si può riprendere.
            val out = b.x < 0f || b.x > W || b.y < 0f || b.y > H
            if (out || b.life <= 0f) {
                pickups += Pickup(b.x.coerceIn(24f, W - 24f), b.y.coerceIn(24f, H - 24f))
                b.dead = true
            }
        }
        bolts.removeAll { it.dead }
    }

    private fun orbitX(i: Int, n: Int) = px + cos(orbitAngle + i * TWO_PI / n) * ORBIT_R
    private fun orbitY(i: Int, n: Int) = py + sin(orbitAngle + i * TWO_PI / n) * ORBIT_R

    /** true (e frammento rotto) se il punto tocca un frammento in orbita. */
    private fun hitsOrbit(x: Float, y: Float, r: Float): Boolean {
        val n = orbitCount
        for (i in 0 until n) {
            val ox = orbitX(i, n)
            val oy = orbitY(i, n)
            if (hypot(ox - x, oy - y) < r + 9f) {
                orbitCount--
                burst(ox, oy, Cyan, 6, 180f)
                return true
            }
        }
        return false
    }

    private fun updateEnemies(dt: Float) {
        val mult = 1f + (wave - 1) * 0.06f
        for (e in enemies) {
            if (e.hp <= 0) continue
            if (e.flash > 0f) e.flash -= dt
            if (e.spawn > 0f) {
                e.spawn -= dt
                continue
            }
            val dx = px - e.x
            val dy = py - e.y
            val d = max(1f, hypot(dx, dy))
            when (e.kind) {
                K_DRIFTER, K_MINI, K_SPLITTER -> {
                    val k = min(1f, dt * 2.5f)
                    e.vx += (dx / d * e.speed - e.vx) * k
                    e.vy += (dy / d * e.speed - e.vy) * k
                    e.angle += dt * (if (e.kind == K_SPLITTER) 1.2f else 3f)
                }
                K_DART -> {
                    e.t -= dt
                    if (!e.charging) {
                        // Mira: rallenta e si gira verso il giocatore, poi parte dritto.
                        e.vx *= 0.9f
                        e.vy *= 0.9f
                        e.angle = turnTowards(e.angle, atan2(dy, dx), dt * 4f)
                        if (e.t <= 0f) {
                            e.charging = true
                            e.t = 0.65f
                            e.vx = cos(e.angle) * e.speed
                            e.vy = sin(e.angle) * e.speed
                        }
                    } else if (e.t <= 0f) {
                        e.charging = false
                        e.t = max(0.55f, 1.1f - wave * 0.03f)
                    }
                }
                K_SHOOTER -> {
                    // Tiene le distanze e gira attorno, sparando ventagli di 3 colpi.
                    val want = when {
                        d > 420f -> 1f
                        d < 300f -> -1f
                        else -> 0f
                    }
                    val tx = dx / d * want * e.speed + (-dy / d) * e.speed * 0.6f
                    val ty = dy / d * want * e.speed + (dx / d) * e.speed * 0.6f
                    val k = min(1f, dt * 2f)
                    e.vx += (tx - e.vx) * k
                    e.vy += (ty - e.vy) * k
                    e.t -= dt
                    if (e.t <= 0f) {
                        e.t = max(1.4f, 2.6f - wave * 0.06f)
                        val a = atan2(dy, dx)
                        for (s in -1..1) fireBullet(e.x, e.y, a + s * 0.25f, 260f * mult)
                    }
                }
                K_BOSS -> {
                    val tx = W / 2 + cos(time * 0.4f) * 450f
                    val ty = H / 2 + sin(time * 0.7f) * 220f
                    val k = min(1f, dt * 1.5f)
                    e.vx += ((tx - e.x) * 0.8f - e.vx) * k
                    e.vy += ((ty - e.y) * 0.8f - e.vy) * k
                    e.angle += dt * 0.8f
                    e.t -= dt
                    if (e.t <= 0f) {
                        e.t = max(1.1f, 1.9f - wave * 0.03f)
                        val n = 12 + wave / 2
                        for (i in 0 until n) fireBullet(e.x, e.y, e.angle + i * TWO_PI / n, 210f * mult)
                    }
                    e.t2 -= dt
                    if (e.t2 <= 0f) {
                        e.t2 = 5f
                        repeat(2) { newEnemies += makeEnemy(K_DRIFTER, e.x, e.y).apply { spawn = 0.3f } }
                    }
                }
            }
            e.x += e.vx * dt
            e.y += e.vy * dt
            if (e.x < e.r || e.x > W - e.r) {
                e.x = e.x.coerceIn(e.r, W - e.r)
                e.vx = -e.vx * 0.5f
            }
            if (e.y < e.r || e.y > H - e.r) {
                e.y = e.y.coerceIn(e.r, H - e.r)
                e.vy = -e.vy * 0.5f
            }
            // Lo scudo di frammenti: ogni contatto rompe un frammento e ferisce il nemico.
            if (hypot(e.x - px, e.y - py) < e.r + ORBIT_R + 10f && hitsOrbit(e.x, e.y, e.r)) {
                damage(e)
                // Spinta indietro, così lo stesso nemico non si mangia tutto lo scudo in un attimo.
                e.vx = -dx / d * 320f
                e.vy = -dy / d * 320f
                e.charging = false
                e.t = max(e.t, 0.6f)
            }
            if (e.hp > 0 && invuln <= 0f && hypot(e.x - px, e.y - py) < e.r + PLAYER_R * 0.8f) hurt()
            if (phase != Phase.PLAYING) return
        }
        enemies.removeAll { it.hp <= 0 }
        if (newEnemies.isNotEmpty()) {
            enemies += newEnemies
            newEnemies.clear()
        }
    }

    private fun turnTowards(from: Float, to: Float, step: Float): Float {
        var diff = (to - from) % TWO_PI
        if (diff > PI) diff -= TWO_PI
        if (diff < -PI) diff += TWO_PI
        return from + diff.coerceIn(-step, step)
    }

    private fun fireBullet(x: Float, y: Float, a: Float, speed: Float) {
        bullets += Bullet(x, y, cos(a) * speed, sin(a) * speed)
    }

    private fun updateBullets(dt: Float) {
        for (b in bullets) {
            b.x += b.vx * dt
            b.y += b.vy * dt
            b.life -= dt
            if (b.life <= 0f || b.x < -20f || b.x > W + 20f || b.y < -20f || b.y > H + 20f) {
                b.dead = true
                continue
            }
            if (hypot(b.x - px, b.y - py) < ORBIT_R + 16f && hitsOrbit(b.x, b.y, 7f)) {
                b.dead = true
                continue
            }
            if (invuln <= 0f && hypot(b.x - px, b.y - py) < PLAYER_R + 6f) {
                b.dead = true
                hurt()
                if (phase != Phase.PLAYING) return
            }
        }
        bullets.removeAll { it.dead }
    }

    private fun updatePickups(dt: Float) {
        val magnet = if (dashT > 0f) MAGNET_R * 1.8f else MAGNET_R
        val it = pickups.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.age += dt
            p.life -= dt
            if (p.life <= 0f) {
                it.remove()
                continue
            }
            if (orbitCount >= MAX_ORBIT) continue
            val dx = px - p.x
            val dy = py - p.y
            val d = hypot(dx, dy)
            if (d < PLAYER_R + 14f) {
                orbitCount++
                score += 2 * multiplier
                addParticle(p.x, p.y, 0f, 0f, 0.3f, Cyan, 10f)
                it.remove()
            } else if (d < magnet) {
                val s = (560f * dt) / d
                p.x += dx * s
                p.y += dy * s
            }
        }
        // Frammenti nuovi ogni tanto, lontano dai bordi.
        shardT -= dt
        if (shardT <= 0f) {
            shardT = 1.6f
            if (pickups.size < 5) pickups += Pickup(80f + rnd.nextFloat() * (W - 160f), 80f + rnd.nextFloat() * (H - 160f))
        }
    }

    private fun updateSpawns(dt: Float) {
        if (breakT > 0f) {
            breakT -= dt
            if (breakT <= 0f) nextWave()
            return
        }
        if (toSpawn > 0) {
            spawnT -= dt
            if (spawnT <= 0f) {
                spawnOne()
                toSpawn--
                spawnT = if (wave % 4 == 0) 2f else max(0.3f, 1.25f - wave * 0.07f)
            }
        } else if (enemies.isEmpty()) {
            // Ondata superata: bonus e breve respiro.
            score += wave * 50 * multiplier
            showBanner("Ondata superata  +${wave * 50 * multiplier}")
            breakT = 2.2f
        }
    }

    private fun spawnOne() {
        val kind = if (bossPending) {
            bossPending = false
            K_BOSS
        } else {
            val roll = rnd.nextFloat()
            when {
                wave >= 5 && roll < 0.15f -> K_SHOOTER
                wave >= 3 && roll < 0.32f -> K_SPLITTER
                wave >= 2 && roll < 0.55f -> K_DART
                else -> K_DRIFTER
            }
        }
        // Dal bordo, lontano dal giocatore.
        var x: Float
        var y: Float
        var tries = 0
        do {
            val side = rnd.nextInt(4)
            val f = rnd.nextFloat()
            x = when (side) { 0 -> 50f; 1 -> W - 50f; else -> 50f + f * (W - 100f) }
            y = when (side) { 2 -> 50f; 3 -> H - 50f; else -> 50f + f * (H - 100f) }
            if (kind == K_BOSS) {
                x = W / 2
                y = 120f
            }
        } while (hypot(x - px, y - py) < 340f && ++tries < 10)
        enemies += makeEnemy(kind, x, y)
    }

    private fun makeEnemy(kind: Int, x: Float, y: Float): Enemy {
        val m = 1f + (wave - 1) * 0.06f
        return when (kind) {
            K_DART -> Enemy(kind, x, y, 16f, 1, 640f * m, 20).apply { t = 1f }
            K_SPLITTER -> Enemy(kind, x, y, 28f, 3, 85f * m, 30)
            K_MINI -> Enemy(kind, x, y, 11f, 1, 200f * m, 5).apply { spawn = 0f }
            K_SHOOTER -> Enemy(kind, x, y, 22f, 2, 170f * m, 30).apply { t = 2f }
            K_BOSS -> Enemy(kind, x, y, 70f, 20 + wave * 4, 140f, 500).apply { t = 2f; spawn = 1.2f }
            else -> Enemy(K_DRIFTER, x, y, 18f, 1, 150f * m, 10)
        }
    }

    private fun damage(e: Enemy) {
        e.hp--
        e.flash = 0.1f
        if (e.hp > 0) return
        score += e.points * multiplier
        streak++
        multiplier = min(MAX_MULTIPLIER, 1 + streak / KILLS_PER_LEVEL)
        val color = enemyColor(e.kind)
        burst(e.x, e.y, color, if (e.kind == K_BOSS) 60 else 14, if (e.kind == K_BOSS) 420f else 240f)
        when (e.kind) {
            K_SPLITTER -> repeat(2) { i ->
                newEnemies += makeEnemy(K_MINI, e.x + (i * 2 - 1) * 14f, e.y).apply {
                    vx = (i * 2 - 1) * 200f
                }
            }
            K_BOSS -> {
                shake = 18f
                repeat(8) { i ->
                    val a = i * TWO_PI / 8
                    pickups += Pickup((e.x + cos(a) * 60f).coerceIn(24f, W - 24f), (e.y + sin(a) * 60f).coerceIn(24f, H - 24f))
                }
            }
        }
        if (e.kind != K_BOSS && rnd.nextFloat() < 0.5f) pickups += Pickup(e.x, e.y)
    }

    private fun hurt() {
        lives--
        invuln = 1.6f
        streak = 0
        multiplier = 1
        shake = 14f
        burst(px, py, Color.White, 24, 300f)
        // Metà dello scudo si sparpaglia attorno: si può ancora riprendere.
        val drop = orbitCount / 2
        repeat(drop) { i ->
            val a = rnd.nextFloat() * TWO_PI
            val r = 90f + i * 12f
            pickups += Pickup((px + cos(a) * r).coerceIn(24f, W - 24f), (py + sin(a) * r).coerceIn(24f, H - 24f))
        }
        orbitCount -= drop
        if (lives <= 0) gameOver()
    }

    private fun gameOver() {
        phase = Phase.OVER
        banner = null
        if (score > best) {
            best = score
            DesktopSession.orbitBest = score
            newRecord = true
        }
        clearInput()
        frame++
    }

    private fun burst(x: Float, y: Float, color: Color, n: Int, speed: Float) {
        repeat(n) {
            val a = rnd.nextFloat() * TWO_PI
            val s = speed * (0.3f + rnd.nextFloat() * 0.7f)
            addParticle(x, y, cos(a) * s, sin(a) * s, 0.35f + rnd.nextFloat() * 0.4f, color, 3f + rnd.nextFloat() * 3f)
        }
    }

    private fun addParticle(x: Float, y: Float, vx: Float, vy: Float, life: Float, color: Color, size: Float) {
        if (particles.size >= MAX_PARTICLES) particles.removeAt(0)
        particles += Particle(x, y, vx, vy, life, life, color, size)
    }

    private fun updateParticles(dt: Float) {
        val it = particles.iterator()
        val drag = exp(-3f * dt)
        while (it.hasNext()) {
            val p = it.next()
            p.life -= dt
            if (p.life <= 0f) {
                it.remove()
                continue
            }
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.vx *= drag
            p.vy *= drag
        }
    }

    // ---------------------------------------------------------------- Disegno

    private val path = Path()
    private val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))

    /** Disegna il campo adattato all'area (letterbox 16:9), con il tremolio dello schermo. */
    fun draw(scope: DrawScope) = with(scope) {
        val s = min(size.width / W, size.height / H)
        val sx = if (shake > 0f) (rnd.nextFloat() - 0.5f) * shake * s else 0f
        val sy = if (shake > 0f) (rnd.nextFloat() - 0.5f) * shake * s else 0f
        val ox = (size.width - W * s) / 2 + sx
        val oy = (size.height - H * s) / 2 + sy
        withTransform({
            translate(ox, oy)
            scale(s, s, pivot = Offset.Zero)
        }) {
            drawField()
            drawPickups()
            drawBolts()
            enemies.forEach { drawEnemy(it) }
            bullets.forEach {
                drawCircle(BulletPink.copy(alpha = 0.3f), 13f, Offset(it.x, it.y))
                drawCircle(BulletPink, 7f, Offset(it.x, it.y))
            }
            particles.forEach {
                drawCircle(it.color.copy(alpha = (it.life / it.max).coerceIn(0f, 1f)), it.size, Offset(it.x, it.y))
            }
            if (phase != Phase.READY) drawPlayer()
            drawBossBar()
        }
    }

    private fun DrawScope.drawField() {
        drawRect(Color(0xFF0D1122), size = Size(W, H))
        val grid = Color(0x0FFFFFFF)
        var x = 80f
        while (x < W) {
            drawLine(grid, Offset(x, 0f), Offset(x, H), 1.5f)
            x += 80f
        }
        var y = 80f
        while (y < H) {
            drawLine(grid, Offset(0f, y), Offset(W, y), 1.5f)
            y += 80f
        }
        drawRect(Color(0x553D7BE0), size = Size(W, H), style = Stroke(8f))
        drawRect(Color(0xAA3D7BE0), size = Size(W, H), style = Stroke(2f))
    }

    private fun DrawScope.diamond(x: Float, y: Float, r: Float, color: Color, rot: Float) {
        path.reset()
        for (i in 0 until 4) {
            val a = rot + i * TWO_PI / 4
            val rr = if (i % 2 == 0) r else r * 0.6f
            if (i == 0) path.moveTo(x + cos(a) * rr, y + sin(a) * rr) else path.lineTo(x + cos(a) * rr, y + sin(a) * rr)
        }
        path.close()
        drawPath(path, color)
    }

    private fun DrawScope.polygon(x: Float, y: Float, r: Float, sides: Int, rot: Float, color: Color, stroke: Float) {
        path.reset()
        for (i in 0 until sides) {
            val a = rot + i * TWO_PI / sides
            if (i == 0) path.moveTo(x + cos(a) * r, y + sin(a) * r) else path.lineTo(x + cos(a) * r, y + sin(a) * r)
        }
        path.close()
        if (stroke > 0f) drawPath(path, color, style = Stroke(stroke)) else drawPath(path, color)
    }

    private fun DrawScope.drawPickups() {
        pickups.forEach { p ->
            // Negli ultimi 2 secondi lampeggia: sta per sparire.
            if (p.life < 2f && ((p.life * 8).toInt() % 2 == 0)) return@forEach
            val pulse = 1f + 0.15f * sin(p.age * 6f)
            drawCircle(Cyan.copy(alpha = 0.18f), 18f * pulse, Offset(p.x, p.y))
            diamond(p.x, p.y, 10f * pulse, Cyan, p.age * 2f)
        }
    }

    private fun DrawScope.drawBolts() {
        bolts.forEach { b ->
            val tail = Offset(b.x - b.vx * 0.035f, b.y - b.vy * 0.035f)
            drawLine(Cyan.copy(alpha = 0.3f), tail, Offset(b.x, b.y), 14f, StrokeCap.Round)
            drawLine(Color.White, tail, Offset(b.x, b.y), 5f, StrokeCap.Round)
        }
    }

    private fun enemyColor(kind: Int) = when (kind) {
        K_DART -> Orange
        K_SPLITTER, K_MINI -> Lime
        K_SHOOTER -> Violet
        K_BOSS -> BossRed
        else -> Magenta
    }

    private fun DrawScope.drawEnemy(e: Enemy) {
        val c = if (e.flash > 0f) Color.White else enemyColor(e.kind)
        val pos = Offset(e.x, e.y)
        if (e.spawn > 0f) {
            // Comparsa: anello tratteggiato che si stringe (preavviso, non fa male).
            val k = (e.spawn / 0.7f).coerceIn(0f, 1.7f)
            drawCircle(c.copy(alpha = (1f - k * 0.5f).coerceIn(0.2f, 1f)), e.r * (1f + k), pos, style = Stroke(3f, pathEffect = dash))
            return
        }
        drawCircle(c.copy(alpha = 0.16f), e.r * 1.7f, pos)
        when (e.kind) {
            K_DRIFTER -> {
                drawCircle(c, e.r, pos, style = Stroke(4f))
                drawCircle(c, e.r * 0.45f, pos)
            }
            K_MINI -> rotate(e.angle * 57.3f, pos) {
                drawRect(c, Offset(e.x - e.r, e.y - e.r), Size(e.r * 2, e.r * 2))
            }
            K_DART -> {
                if (!e.charging) {
                    // Preavviso della carica: linea di mira sempre più visibile.
                    val a = (1f - e.t).coerceIn(0f, 1f) * 0.5f
                    drawLine(c.copy(alpha = a), pos, Offset(e.x + cos(e.angle) * 260f, e.y + sin(e.angle) * 260f), 3f)
                }
                path.reset()
                path.moveTo(e.x + cos(e.angle) * e.r * 1.4f, e.y + sin(e.angle) * e.r * 1.4f)
                path.lineTo(e.x + cos(e.angle + 2.5f) * e.r, e.y + sin(e.angle + 2.5f) * e.r)
                path.lineTo(e.x + cos(e.angle + PI.toFloat()) * e.r * 0.4f, e.y + sin(e.angle + PI.toFloat()) * e.r * 0.4f)
                path.lineTo(e.x + cos(e.angle - 2.5f) * e.r, e.y + sin(e.angle - 2.5f) * e.r)
                path.close()
                drawPath(path, c)
            }
            K_SPLITTER -> rotate(e.angle * 57.3f, pos) {
                drawRect(c, Offset(e.x - e.r, e.y - e.r), Size(e.r * 2, e.r * 2), style = Stroke(5f))
                val inner = e.r * 0.25f * e.hp
                drawRect(c, Offset(e.x - inner, e.y - inner), Size(inner * 2, inner * 2))
            }
            K_SHOOTER -> {
                polygon(e.x, e.y, e.r, 6, e.angle, c, 4f)
                val charge = (1f - e.t / 2f).coerceIn(0.2f, 1f)
                drawCircle(c.copy(alpha = charge), e.r * 0.45f, pos)
            }
            K_BOSS -> {
                polygon(e.x, e.y, e.r, 6, e.angle, c, 8f)
                polygon(e.x, e.y, e.r * 0.6f, 6, -e.angle * 1.6f, c, 5f)
                drawCircle(c, e.r * 0.25f, pos)
            }
        }
    }

    private fun DrawScope.drawPlayer() {
        val pos = Offset(px, py)
        val n = orbitCount
        if (n > 0) {
            drawCircle(Cyan.copy(alpha = 0.12f), ORBIT_R, pos, style = Stroke(2f))
            for (i in 0 until n) diamond(orbitX(i, n), orbitY(i, n), 10f, Cyan, orbitAngle * 2f + i)
        }
        // Lampeggia mentre è invulnerabile dopo un colpo.
        val blink = invuln > 0f && dashT <= 0f && ((invuln * 10).toInt() % 2 == 0)
        if (!blink) {
            drawCircle(Color(0xFFBFF6FF).copy(alpha = 0.18f), PLAYER_R * 2.2f, pos)
            drawCircle(Color.White, PLAYER_R, pos)
            drawCircle(Cyan, 5f, Offset(px + fx * 8f, py + fy * 8f))
        }
        // Scatto in ricarica: arco attorno al nucleo.
        if (dashCd > 0f) {
            val k = 1f - dashCd / DASH_COOLDOWN
            drawArc(
                Color.White.copy(alpha = 0.35f), -90f, 360f * k, false,
                Offset(px - 26f, py - 26f), Size(52f, 52f), style = Stroke(3f),
            )
        }
    }

    private fun DrawScope.drawBossBar() {
        val boss = enemies.firstOrNull { it.kind == K_BOSS && it.spawn <= 0f } ?: return
        val w = 600f
        val x = (W - w) / 2
        drawRect(Color(0x55FFFFFF), Offset(x, 22f), Size(w, 10f))
        drawRect(BossRed, Offset(x, 22f), Size(w * boss.hp / boss.maxHp, 10f))
    }
}

// ---------------------------------------------------------------- Finestra sulla TV

@Composable
fun GameApp(window: InternalWindow, controller: PresentationController) {
    val game = window.state as OrbitGame
    SideEffect { window.title = "Orbita" }

    // Pausa automatica se la finestra è ridotta, coperta, c'è un pannello sopra
    // o il cursore è sull'altro monitor.
    val visible = controller.isForeground(window)
    LaunchedEffect(visible) { if (!visible) game.pause() }
    // TV scollegata (la Presentazione si chiude): pausa.
    DisposableEffect(game) { onDispose { game.pause() } }

    // Ciclo di gioco: solo mentre si gioca e la finestra è visibile (in pausa niente fotogrammi).
    val playing = game.phase == OrbitGame.Phase.PLAYING
    LaunchedEffect(playing, visible) {
        if (!playing || !visible) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                game.update(dt)
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF070912))) {
        // Testi proporzionati all'altezza della finestra (TV 720p, 1080p, 4K…).
        val unit = min(maxHeight.value / 9f, maxWidth.value / 16f)
        val fs = (unit / 3.2f).coerceAtLeast(10f)
        Canvas(Modifier.fillMaxSize()) {
            game.frame // lettura: ridisegna a ogni fotogramma
            game.draw(this)
        }

        if (game.phase != OrbitGame.Phase.READY) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = (unit / 2).dp, vertical = (unit / 4).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${game.score}", color = Color.White, fontSize = (fs * 1.3f).sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width((unit / 4).dp))
                Text(
                    "×${game.multiplier}",
                    color = if (game.multiplier > 1) Cyan else Color(0xFF6B7180),
                    fontSize = fs.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                Text("Ondata ${game.wave}", color = Color(0xFFB0B4BC), fontSize = fs.sp)
                Spacer(Modifier.weight(1f))
                Text(
                    "♥".repeat(game.lives.coerceAtLeast(0)) + "♡".repeat((START_LIVES - game.lives).coerceAtLeast(0)),
                    color = BulletPink,
                    fontSize = (fs * 1.2f).sp,
                )
                Spacer(Modifier.width((unit / 3).dp))
                Text("Record ${game.best}", color = Color(0xFF8A8F99), fontSize = (fs * 0.85f).sp)
            }
        }

        game.banner?.let {
            Text(
                it,
                color = Color.White.copy(alpha = 0.9f),
                fontSize = (fs * 1.5f).sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = (unit * 1.6f).dp),
            )
        }

        if (game.phase != OrbitGame.Phase.PLAYING) {
            // Clic col cursore sul riquadro = come A (inizia / riprendi).
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.6f))
                    .clickable { game.pressThrow() },
                contentAlignment = Alignment.Center,
            ) {
                GameOverlay(game, fs)
            }
        }
    }
}

@Composable
private fun GameOverlay(game: OrbitGame, fs: Float) {
    val dim = Color(0xFFB0B4BC)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy((fs * 0.6f).dp)) {
        when (game.phase) {
            OrbitGame.Phase.READY -> {
                Text("ORBITA", color = Cyan, fontSize = (fs * 3.4f).sp, fontWeight = FontWeight.Bold)
                Text(
                    "Raccogli i frammenti: ti girano attorno e fanno da scudo.\n" +
                        "Lanciali contro i nemici, poi riprendi quelli caduti a terra.",
                    color = Color.White, fontSize = fs.sp, textAlign = TextAlign.Center,
                )
                Text(
                    "Controller: levetta sinistra o croce = muovi · levetta destra = mira\n" +
                        "A / RT = lancia · X / LB = scatto · Start = pausa · B = esci",
                    color = dim, fontSize = (fs * 0.8f).sp, textAlign = TextAlign.Center,
                )
                Text(
                    "Tastiera: WASD o frecce = muovi · E / Spazio = lancia · Q = scatto · P = pausa",
                    color = dim, fontSize = (fs * 0.8f).sp, textAlign = TextAlign.Center,
                )
                Text("Telefono: joystick · LANCIA · SCATTO", color = dim, fontSize = (fs * 0.8f).sp)
                if (game.best > 0) Text("Record: ${game.best}", color = dim, fontSize = (fs * 0.9f).sp)
                Text("Premi A per iniziare", color = Color.White, fontSize = (fs * 1.2f).sp, fontWeight = FontWeight.SemiBold)
            }
            OrbitGame.Phase.PAUSED -> {
                Text("Pausa", color = Color.White, fontSize = (fs * 2.6f).sp, fontWeight = FontWeight.Bold)
                Text("A / Start = riprendi · B = riduci la finestra", color = dim, fontSize = fs.sp)
            }
            OrbitGame.Phase.OVER -> {
                Text("Partita finita", color = Color.White, fontSize = (fs * 2.4f).sp, fontWeight = FontWeight.Bold)
                Text("${game.score} punti · ondata ${game.wave}", color = Cyan, fontSize = (fs * 1.4f).sp)
                Text(
                    if (game.newRecord) "Nuovo record!" else "Record: ${game.best}",
                    color = if (game.newRecord) Lime else dim,
                    fontSize = (fs * 1.1f).sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text("A = gioca ancora · B = esci", color = dim, fontSize = fs.sp)
            }
            OrbitGame.Phase.PLAYING -> Unit
        }
    }
}

// ---------------------------------------------------------------- Comandi sul telefono

/**
 * Al posto del touchpad quando il gioco è in primo piano: joystick virtuale a sinistra,
 * LANCIA e SCATTO a destra (si usano insieme: ogni zona segue il proprio dito), Pausa e Touchpad in alto.
 */
@Composable
fun GamePhoneControls(game: OrbitGame, modifier: Modifier, onTouchpad: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .clip(shape)
            .background(Color(0xFF0B0D14))
            .border(1.dp, Color(0xFF2E3138), shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val playing = game.phase == OrbitGame.Phase.PLAYING
        Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Esc come su PC: in partita mette in pausa, in pausa riprende.
            GameSmallButton("Esc", Modifier.weight(0.6f)) {
                if (!game.handleBack() && game.phase == OrbitGame.Phase.PAUSED) game.togglePause()
            }
            GameSmallButton(if (playing) "❚❚  Pausa" else "▶  ${if (game.phase == OrbitGame.Phase.PAUSED) "Riprendi" else "Gioca"}", Modifier.weight(1f)) {
                game.togglePause()
            }
            GameSmallButton("Touchpad", Modifier.weight(1f), onClick = onTouchpad)
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GameJoystick(game, Cyan, "Muovi", Modifier.weight(1.2f).fillMaxHeight()) { game.touchMove = it }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val throwLabel = when (game.phase) {
                    OrbitGame.Phase.PLAYING -> "LANCIA"
                    OrbitGame.Phase.PAUSED -> "RIPRENDI"
                    else -> "INIZIA"
                }
                GamePadButton(throwLabel, Cyan, Modifier.weight(1.3f).fillMaxWidth()) { game.pressThrow() }
                GamePadButton("SCATTO", Orange, Modifier.weight(1f).fillMaxWidth()) { game.pressDash() }
            }
        }
    }
}
