package it.brm4t.desktopmode.web

import android.content.Context
import android.net.wifi.WifiManager
import java.net.Inet4Address
import java.net.NetworkInterface

/** Rete locale: indirizzo del telefono e Wi‑Fi senza risparmio energetico. */
object LanNet {
    /** IPv4 del telefono nella rete locale: prima il Wi‑Fi, poi l'hotspot. */
    fun localIp(): String? {
        val all = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }.getOrDefault(emptyList())
        val candidates = all.filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { nif ->
                nif.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .filter { it.isSiteLocalAddress }
                    .map { nif.name to it.hostAddress }
            }
        fun rank(name: String, ip: String?): Int = when {
            // Alcuni telefoni (HyperOS) chiamano wlanN anche l'hotspot: il suo indirizzo è quello del
            // "router" (finisce con .1), che un telefono collegato a un Wi‑Fi non ha mai. Con Wi‑Fi e
            // hotspot accesi insieme vince il Wi‑Fi (la rete di casa); con solo l'hotspot si usa quello.
            name.startsWith("wlan") && ip?.endsWith(".1") != true -> 0
            name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("wlan") -> 1
            name.startsWith("eth") -> 2
            // Rete mobile e VPN: non raggiungibili dagli altri dispositivi.
            name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun") -> 9
            else -> 5
        }
        return candidates.filter { rank(it.first, it.second) < 9 }.minByOrNull { rank(it.first, it.second) }?.second
    }

    /** "IP" o "IP:porta" (la 80 non si scrive). */
    fun address(port: Int): String? = localIp()?.let { if (port == 80) it else "$it:$port" }

    /**
     * Wi‑Fi senza risparmio energetico (già acceso): altrimenti video e comandi vanno a scatti.
     * Da rilasciare con `release()` quando il server si ferma.
     */
    fun lowLatencyLock(context: Context, tag: String): WifiManager.WifiLock? = runCatching {
        context.applicationContext.getSystemService(WifiManager::class.java)
            ?.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, tag)
            ?.apply {
                setReferenceCounted(false)
                acquire()
            }
    }.getOrNull()
}
