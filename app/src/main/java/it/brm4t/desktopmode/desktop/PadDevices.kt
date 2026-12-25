package it.brm4t.desktopmode.desktop

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import it.brm4t.desktopmode.presentation.FireTab
import org.json.JSONArray
import org.json.JSONObject

/**
 * Controller collegati al telefono: "interni" o "esterni" (scelta dell'utente nel ⚙ del telefono).
 *
 * - Interno (di serie): come sempre, muove il desktop e i giochi, ed è il pad 0 delle pagine in
 *   modalità gioco (insieme al pad del telefono).
 * - Esterno: un giocatore a parte. Non tocca mai il desktop, i menu o i giochi interni; nelle pagine
 *   (mini-app, siti con la Gamepad API) è un controller in più, `navigator.getGamepads()[1..3]`, con
 *   id "Controller esterno N (STANDARD GAMEPAD)". Così un amico col suo controller Bluetooth
 *   gioca a Scia senza spostare il cursore di chi ha il telefono.
 * Curva per ora prende i giocatori in più solo dal browser degli amici: un controller esterno lì
 * non guida (scelta annotata: integrarlo richiede posti, visuali e HUD di Curva).
 */
object PadDevices {
    /** Un controller collegato: [descriptor] resta uguale fra un collegamento e l'altro, [id] no. */
    data class Dev(val id: Int, val descriptor: String, val name: String)

    /** Controller veri (non tastiere che si dichiarano anche gamepad, non dispositivi virtuali). */
    fun connected(): List<Dev> = InputDevice.getDeviceIds().toList().mapNotNull { id ->
        val d = InputDevice.getDevice(id) ?: return@mapNotNull null
        if (!isController(d)) return@mapNotNull null
        Dev(id, d.descriptor, d.name ?: "Controller")
    }.distinctBy { it.descriptor }

    fun isController(d: InputDevice): Boolean {
        if (d.isVirtual || d.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC) return false
        val s = d.sources
        return s and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            s and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
    }

    fun isExternal(d: InputDevice?): Boolean = d != null && d.descriptor in DesktopSession.loadExternalPads()

    /** Posto del controller esterno nelle pagine (1..3); 0 = interno o senza posto. */
    fun slotOf(d: InputDevice?): Int {
        if (!isExternal(d)) return 0
        val ids = connected().filter { it.descriptor in DesktopSession.externalPads }.map { it.id }
        return PadMapping.slot(ids, d!!.id)
    }

    private var listening = false

    /**
     * Controller collegati o scollegati: i posti degli esterni cambiano (seguono l'ordine di
     * collegamento), quindi le pagine ripartono da zero. Prima un esterno spento restava nella
     * pagina come pad fermo, e quello dopo ereditava il suo stato.
     */
    fun listen(context: android.content.Context) {
        if (listening) return
        listening = true
        val im = context.applicationContext.getSystemService(android.hardware.input.InputManager::class.java) ?: return
        im.registerInputDeviceListener(
            object : android.hardware.input.InputManager.InputDeviceListener {
                override fun onInputDeviceAdded(deviceId: Int) = changed(deviceId)
                override fun onInputDeviceRemoved(deviceId: Int) = ExternalPads.reset()
                override fun onInputDeviceChanged(deviceId: Int) = Unit
                private fun changed(id: Int) {
                    if (isExternal(InputDevice.getDevice(id))) ExternalPads.reset()
                }
            },
            android.os.Handler(android.os.Looper.getMainLooper()),
        )
    }

    fun setExternal(descriptor: String, external: Boolean) {
        DesktopSession.setExternalPad(descriptor, external)
        // I posti cambiano: le pagine ripartono da zero (si ricollegano al primo tasto).
        ExternalPads.reset()
    }
}

/**
 * Stato dei controller esterni (pulsanti e assi come nella Gamepad API) e invio alla pagina in primo
 * piano tramite l'estensione zoom.js (`{gpx: {i, b, a}}`, `{gpx: {i, off: true}}` per scollegare).
 */
object ExternalPads {
    private class Pad {
        val b = FloatArray(17)
        val a = FloatArray(4)
    }

    private val pads = arrayOfNulls<Pad>(PadMapping.MAX_EXTERNAL + 1)
    private var lastTab: FireTab? = null

    /** Tasto di un controller esterno (posto [slot]): solo il pad della pagina, nient'altro. */
    fun onKey(slot: Int, e: KeyEvent, tab: FireTab?) {
        val index = PadMapping.standardButton(e.keyCode)
        if (index < 0 || e.repeatCount > 0) return
        val p = pad(slot)
        val v = if (e.action == KeyEvent.ACTION_DOWN) 1f else 0f
        if (p.b[index] == v) return
        p.b[index] = v
        send(slot, p, tab)
    }

    /** Levette, grilletti e croce "hat" di un controller esterno; [axis] = valore con zona morta. */
    fun onMotion(slot: Int, e: MotionEvent, tab: FireTab?, axis: (Int) -> Float) {
        val p = pad(slot)
        val before = p.b.copyOf() to p.a.copyOf()
        p.a[0] = axis(MotionEvent.AXIS_X)
        p.a[1] = axis(MotionEvent.AXIS_Y)
        if (e.device?.getMotionRange(MotionEvent.AXIS_RZ, e.source) != null) {
            p.a[2] = axis(MotionEvent.AXIS_Z)
            p.a[3] = axis(MotionEvent.AXIS_RZ)
        }
        p.b[6] = maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)).coerceIn(0f, 1f)
        p.b[7] = maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)).coerceIn(0f, 1f)
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        // La croce come "hat" (molti controller): solo se la manda, altrimenti arriva come tasti.
        if (e.device?.getMotionRange(MotionEvent.AXIS_HAT_X, e.source) != null) {
            p.b[12] = if (hy < -0.5f) 1f else 0f
            p.b[13] = if (hy > 0.5f) 1f else 0f
            p.b[14] = if (hx < -0.5f) 1f else 0f
            p.b[15] = if (hx > 0.5f) 1f else 0f
        }
        if (before.first.contentEquals(p.b) && before.second.contentEquals(p.a)) return
        send(slot, p, tab)
    }

    private fun pad(slot: Int): Pad = pads[slot] ?: Pad().also { pads[slot] = it }

    private fun send(slot: Int, p: Pad, tab: FireTab?) {
        // Cambiata la pagina in primo piano: quella di prima non deve tenere pulsanti premuti.
        if (tab !== lastTab) {
            lastTab?.let { old -> for (i in 1..PadMapping.MAX_EXTERNAL) post(old, off(i)) }
            lastTab = tab
        }
        tab ?: return
        post(
            tab,
            JSONObject().put(
                "gpx",
                JSONObject().put("i", slot)
                    .put("b", JSONArray(p.b.map { it.toDouble() }))
                    .put("a", JSONArray(p.a.map { it.toDouble() })),
            ),
        )
    }

    private fun off(i: Int) = JSONObject().put("gpx", JSONObject().put("i", i).put("off", true))

    private fun post(tab: FireTab, msg: JSONObject) {
        tab.zoomPorts.toList().forEach { runCatching { it.postMessage(msg) } }
    }

    /** Scollega tutti i pad esterni dalla pagina (posti cambiati, controller tolto). */
    fun reset() {
        lastTab?.let { old -> for (i in 1..PadMapping.MAX_EXTERNAL) post(old, off(i)) }
        lastTab = null
        pads.fill(null)
    }
}
