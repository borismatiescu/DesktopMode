package it.brm4t.desktopmode.presentation

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.shizuku.AdvancedPrefs
import it.brm4t.desktopmode.shizuku.AntiKill
import it.brm4t.desktopmode.shizuku.AutoPermissions
import it.brm4t.desktopmode.shizuku.ShizukuShell
import it.brm4t.desktopmode.shizuku.openOnPhone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Card = Color(0xFF1F2228)
private val Muted = Color(0xFFB0B4BC)
private val Good = Color(0xFF69F0AE)
private val Warn = Color(0xFFFFB74D)
private val Off = Color(0xFF6B7078)
private val ButtonOn = Color(0xFF6A55C8)
private val ButtonOff = Color(0xFF2E3138)

const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

/**
 * Sezione "Funzioni avanzate" dell'app Schermi: stato di Shizuku e, per ogni funzione,
 * cosa fa con Shizuku e cosa resta senza.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdvancedSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Molti stati (permessi, batteria) non sono osservabili: li rileggiamo ogni pochi secondi.
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        ShizukuShell.refresh()
        while (true) {
            delay(3_000)
            tick++
        }
    }
    val status = ShizukuShell.status
    val ready = ShizukuShell.ready
    var feedback by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Funzioni avanzate (Shizuku)", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Dot(if (ready) Good else if (status == ShizukuShell.Status.CONNECTING) Warn else Off)
            Text(status.label, color = Color.White, fontSize = 13.sp)
        }
        Text(
            "Facoltative: senza Shizuku l'app funziona lo stesso, con le alternative indicate sotto.",
            color = Muted,
            fontSize = 11.sp,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (status) {
                ShizukuShell.Status.NO_PERMISSION -> Button("Concedi il permesso (sul telefono)") { ShizukuShell.requestPermission() }
                ShizukuShell.Status.NOT_RUNNING, ShizukuShell.Status.DENIED, ShizukuShell.Status.TOO_OLD ->
                    Button("Apri Shizuku sul telefono") {
                        if (!openShizuku(context)) feedback = "Shizuku non è installato."
                    }
                else -> Unit
            }
            Button("Aggiorna stato") {
                ShizukuShell.refresh()
                tick++
            }
        }

        // --- Punto 2: input vero ---
        Feature("Mouse vero sui monitor") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("Attivo", AdvancedPrefs.realInput && ready, enabled = ready) { AdvancedPrefs.updateRealInput(true) }
                Choice("Tocchi simulati", !AdvancedPrefs.realInput || !ready) { AdvancedPrefs.updateRealInput(false) }
            }
            Note(
                if (ready) "Con Shizuku clic, passaggio del mouse e trascinamenti arrivano come da un mouse USB, " +
                    "e lo scorrimento a due dita diventa una rotella vera (pagine e liste scorrono in modo nativo)."
                else "Richiede Shizuku. Senza: tocchi simulati nella plancia (come sempre).",
            )
        }

        // --- Punto 7: permessi ---
        Feature("Permessi automatici") {
            val t = tick
            val acc = remember(t) { AutoPermissions.accessibilityEnabled(context) }
            val notif = remember(t) { AutoPermissions.notificationAccess(context) }
            val files = remember(t) { AutoPermissions.allFilesAccess() }
            val secure = remember(t) { AutoPermissions.hasSecureSettings(context) }
            StatusLine("Accessibilità (cursore nelle app)", acc)
            StatusLine("Accesso alle notifiche", notif)
            StatusLine("Accesso a tutti i file", files)
            StatusLine("Riattivazione automatica dell'accessibilità", secure)
            if (ready) {
                Button("Concedi tutto con Shizuku") {
                    scope.launch {
                        val failed = AutoPermissions.grantAllWithShizuku(context)
                        feedback = if (failed.isEmpty()) "Permessi concessi." else "Non riuscito: ${failed.joinToString()}"
                        tick++
                    }
                }
            } else if (!secure) {
                Note("Senza Shizuku: dal PC, una volta sola, poi l'accessibilità si riattiva da sé quando MIUI la spegne:")
                Text(
                    AutoPermissions.adbCommand(context),
                    color = Color(0xFFE6E8EC),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFF111317)).padding(8.dp),
                )
            }
            if (!acc && !ready) {
                Button("Apri impostazioni Accessibilità") {
                    openOnPhone(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            }
            if (!acc && secure) {
                Button("Riattiva accessibilità") {
                    scope.launch {
                        AutoPermissions.enableAccessibility(context)
                        tick++
                    }
                }
            }
        }

        // --- Punto 4: anti-kill ---
        Feature("Protezione dalla chiusura (MIUI)") {
            val exempt = remember(tick) { AntiKill.batteryExempt(context) }
            StatusLine("Escluso dall'ottimizzazione batteria", exempt)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (ready) {
                    Button("Proteggi con Shizuku") {
                        scope.launch {
                            val ok = AntiKill.enableWithShizuku(context)
                            feedback = if (ok) "Protezione attiva: Doze, background e standby sbloccati."
                            else "Protezione applicata in parte."
                            tick++
                        }
                    }
                } else if (!exempt) {
                    Button("Escludi dall'ottimizzazione (sul telefono)") { AntiKill.requestBatteryExemption(context) }
                }
                if (AntiKill.isXiaomi) Button("Avvio automatico Xiaomi") { AntiKill.openXiaomiAutostart(context) }
            }
            if (!ready) Note("Con Shizuku si sbloccano anche Doze, il lavoro in background e lo standby delle app.")
        }

        // --- Punto 3: risoluzione ---
        Feature("Risoluzione dei monitor") {
            Note(
                if (ready) "Scegli la risoluzione nelle impostazioni di ogni schermo, qui sopra: l'interfaccia viene " +
                    "disegnata a quella risoluzione e il monitor la adatta (segnale e Hz restano quelli nativi)."
                else "Richiede Shizuku. Senza: solo frequenza (Hz) e dimensione dell'interfaccia.",
            )
        }

        // --- Punto 8: installazione APK ---
        Feature("Installazione di APK") {
            Note(
                if (ready) "Apri un file .apk dall'app File: si installa direttamente, senza conferme sul telefono."
                else "Apri un file .apk dall'app File: si apre l'installer di Android sul telefono.",
            )
        }

        // --- Punto 10: stato del telefono (dettagli nell'app Attività) ---
        Feature("Stato del telefono") {
            Note(
                if (ready) "Temperature (scocca, CPU, GPU, batteria) e consumi nell'app Attività; la scocca anche nella taskbar."
                else "Temperatura della batteria e consumi nell'app Attività e nella taskbar. Con Shizuku anche scocca, CPU e GPU.",
            )
        }

        // --- Punto 6: attività ---
        Feature("Gestione attività") {
            Note(
                if (ready) "App \"Attività\" nel menu: memoria, finestre e app Android in esecuzione con chiusura forzata."
                else "App \"Attività\" nel menu: memoria e finestre della plancia. Con Shizuku anche le app Android in esecuzione.",
            )
        }

        feedback?.let { Text(it, color = Color(0xFFE6E8EC), fontSize = 12.sp) }
    }
}

private fun openShizuku(context: Context): Boolean {
    val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return false
    return openOnPhone(context, intent)
}

@Composable
private fun Feature(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = Color(0xFFD5D8DE), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun StatusLine(label: String, on: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Dot(if (on) Good else Off)
        Text(label + if (on) "" else " — no", color = if (on) Color(0xFFE6E8EC) else Muted, fontSize = 12.sp)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = Muted, fontSize = 11.sp)
}

@Composable
private fun Dot(color: Color) {
    Box(Modifier.size(9.dp).clip(CircleShape).background(color))
}

@Composable
private fun Choice(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label,
        color = if (enabled) Color.White else Muted,
        fontSize = 13.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected && enabled) ButtonOn else ButtonOff)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun Button(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label,
        color = if (enabled) Color.White else Muted,
        fontSize = 13.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (enabled) ButtonOn else ButtonOff)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}
