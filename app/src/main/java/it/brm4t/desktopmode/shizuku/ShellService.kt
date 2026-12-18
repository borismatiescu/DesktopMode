package it.brm4t.desktopmode.shizuku

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import androidx.annotation.Keep
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Codice eseguito da Shizuku in un processo separato con i permessi della shell (uid 2000).
 * Qui NON c'è l'Application dell'app: solo Java/Android "nudo", niente stato condiviso.
 * Shizuku lo crea per riflessione: il costruttore senza argomenti va tenuto (vedi rules.keep).
 */
@Keep
class ShellService() : IShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(command: String, timeoutMs: Long): String {
        return try {
            val p = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
            // Lettura in un thread: un'uscita lunga riempirebbe il buffer e bloccherebbe il comando.
            val out = StringBuilder()
            val reader = thread(name = "shell-out") {
                runCatching {
                    p.inputStream.bufferedReader().use { r ->
                        val buf = CharArray(8192)
                        while (true) {
                            val n = r.read(buf)
                            if (n < 0) break
                            // Il risultato passa per il binder (limite ~1 MB): tagliamo.
                            if (out.length < MAX_OUTPUT) out.append(buf, 0, minOf(n, MAX_OUTPUT - out.length))
                        }
                    }
                }
            }
            val finished = p.waitFor(if (timeoutMs > 0) timeoutMs else DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)
            if (!finished) p.destroyForcibly()
            reader.join(1_000)
            val code = if (finished) p.exitValue() else -1
            "$code\n$out"
        } catch (e: Exception) {
            "-1\n${e.message}"
        }
    }

    override fun installApk(apk: ParcelFileDescriptor, size: Long): String {
        return try {
            val p = ProcessBuilder("pm", "install", "-r", "-S", size.toString()).redirectErrorStream(true).start()
            ParcelFileDescriptor.AutoCloseInputStream(apk).use { input ->
                p.outputStream.use { input.copyTo(it) }
            }
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor(120, TimeUnit.SECONDS)
            out.trim()
        } catch (e: Exception) {
            "Failure [${e.message}]"
        }
    }

    // --- Input ---

    private var downTime = 0L

    override fun injectMouse(
        displayId: Int, action: Int, x: Float, y: Float,
        buttons: Int, actionButton: Int, vScroll: Float, hScroll: Float,
    ): Boolean {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val props = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = if (buttons != 0) 1f else 0f
            size = 1f
            setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll)
            setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll)
        }
        val event = MotionEvent.obtain(
            if (buttons != 0 || action == MotionEvent.ACTION_UP) downTime else now,
            now, action, 1, arrayOf(props), arrayOf(coords),
            0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
        if (actionButton != 0) {
            runCatching {
                MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType).invoke(event, actionButton)
            }
        }
        return try {
            inject(event, displayId)
        } finally {
            event.recycle()
        }
    }

    private fun inject(event: InputEvent, displayId: Int): Boolean = runCatching {
        // InputEvent.setDisplayId è nascosto: lo chiamiamo per riflessione.
        InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType).invoke(event, displayId)
        val (target, method) = injector
        method.invoke(target, event, INJECT_ASYNC) as Boolean
    }.getOrDefault(false)

    /** InputManagerGlobal (Android 14+) o InputManager (prima): metodo nascosto injectInputEvent. */
    private val injector: Pair<Any, java.lang.reflect.Method> by lazy {
        val cls = runCatching { Class.forName("android.hardware.input.InputManagerGlobal") }
            .getOrElse { Class.forName("android.hardware.input.InputManager") }
        val instance = cls.getMethod("getInstance").invoke(null)!!
        instance to cls.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
    }

    private companion object {
        const val MAX_OUTPUT = 512 * 1024
        const val DEFAULT_TIMEOUT = 15_000L
        /** InputManager.INJECT_INPUT_EVENT_MODE_ASYNC */
        const val INJECT_ASYNC = 0
    }
}
