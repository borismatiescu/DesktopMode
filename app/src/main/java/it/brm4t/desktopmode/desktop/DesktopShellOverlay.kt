package it.brm4t.desktopmode.desktop

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import it.brm4t.desktopmode.ui.NotificationPanel
import it.brm4t.desktopmode.ui.NowPlayingMini
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import it.brm4t.desktopmode.data.AppInfo
import it.brm4t.desktopmode.data.AppLauncher
import it.brm4t.desktopmode.ui.DesktopShell
import it.brm4t.desktopmode.ui.TASKBAR_HEIGHT_DP
import it.brm4t.desktopmode.ui.filterApps

/**
 * Taskbar + menu app sullo schermo esterno, come overlay di accessibilità:
 * resta SEMPRE sopra le finestre delle app.
 * Da chiusa occupa solo la barra in basso; con il menu aperto copre lo schermo
 * (così un click fuori dal menu lo chiude).
 */
@RequiresApi(Build.VERSION_CODES.R)
class DesktopShellOverlay(
    private val context: Context,
    private val wm: WindowManager,
    private val displayId: Int,
) {
    private val owner = OverlayLifecycleOwner()
    private var view: ComposeView? = null
    private val taskbarHeightPx = (TASKBAR_HEIGHT_DP * context.resources.displayMetrics.density).toInt()

    // --- Auto-nascondi: sparisce 1 s dopo che il cursore la lascia, riappare col cursore sul bordo basso ---
    private var taskbarVisible by mutableStateOf(true)
    private var cursorOverBar = false
    private val handler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { hideTaskbar() }

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        taskbarHeightPx,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.START
        fitInsetsTypes = 0
        title = "DesktopModeTaskbar"
    }

    /** Testo di ricerca del menu: lo scrive il pannello tastiera del telefono. */
    val searchTarget = object : TextTarget {
        override val fullEditor: Boolean get() = true
        override val text: String get() = DesktopSession.searchQuery
        override fun setText(text: String): Boolean {
            DesktopSession.searchQuery = text
            return true
        }

        override fun setSelection(start: Int, end: Int) {
            DesktopSession.searchSelection = start to end
        }

        override fun onKeyboardClosed() {
            DesktopSession.searchSelection = null
        }

        override fun submit(): Boolean {
            val first = filterApps(DesktopSession.apps, DesktopSession.searchQuery).firstOrNull() ?: return false
            launch(first)
            return true
        }

        override val closeOnSubmit: Boolean get() = true
    }

    fun attach() {
        DesktopSession.init(context)
        owner.start()
        val composeView = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                MaterialTheme {
                    DesktopShell(
                        apps = DesktopSession.apps,
                        openWindows = DesktopSession.taskbarApps(),
                        drawerOpen = DesktopSession.drawerOpen,
                        taskbarVisible = taskbarVisible,
                        query = DesktopSession.searchQuery,
                        searchSelection = DesktopSession.searchSelection,
                        onHome = { setPanels(drawer = !DesktopSession.drawerOpen, notifications = false) },
                        onDismissDrawer = { setPanels(drawer = false, notifications = false) },
                        onSearchClick = { DesktopSession.keyboardRequest++ },
                        onLaunch = ::launch,
                        isPinned = DesktopSession::isPinned,
                        onTogglePin = DesktopSession::togglePin,
                        onAppInfo = {
                            setPanels(drawer = false, notifications = false)
                            AppLauncher.openAppInfo(context, it, displayId)
                        },
                        onSwitch = {
                            scheduleHide()
                            DesktopSession.noteLaunched(it.packageName)
                            AppLauncher.bringToFront(context, it.packageName, displayId)
                        },
                        notificationsOpen = DesktopSession.notificationsOpen,
                        notificationCount = DesktopSession.notifications.size,
                        onBell = {
                            setPanels(drawer = false, notifications = !DesktopSession.notificationsOpen)
                        },
                        nowPlayingMini = DesktopSession.nowPlaying?.let { np ->
                            { NowPlayingMini(np, DesktopSession.notificationControl) }
                        },
                        notificationPanel = { modifier ->
                            NotificationPanel(
                                hasAccess = DesktopSession.notificationControl != null,
                                notifications = DesktopSession.notifications,
                                nowPlaying = DesktopSession.nowPlaying,
                                control = DesktopSession.notificationControl,
                                apps = DesktopSession.apps,
                                onOpen = ::openNotification,
                                onGrantAccess = ::requestNotificationAccess,
                                modifier = modifier,
                            )
                        },
                    )
                }
            }
        }
        try {
            wm.addView(composeView, params)
            view = composeView
            showTaskbar()
        } catch (e: Exception) {
            Log.w(TAG, "Impossibile mostrare la taskbar", e)
            owner.destroy()
        }
    }

    fun detach() {
        handler.removeCallbacks(hideRunnable)
        view?.let {
            try {
                wm.removeViewImmediate(it)
            } catch (_: Exception) {
            }
        }
        view = null
        owner.destroy()
        DesktopSession.drawerOpen = false
        DesktopSession.notificationsOpen = false
        DesktopSession.searchQuery = ""
        DesktopSession.searchSelection = null
    }

    /** Apre/chiude menu app e pannello notifiche (al massimo uno alla volta). */
    fun setPanels(drawer: Boolean, notifications: Boolean) {
        DesktopSession.drawerOpen = drawer
        DesktopSession.notificationsOpen = notifications && !drawer
        if (!drawer) {
            DesktopSession.searchQuery = ""
            DesktopSession.searchSelection = null
        }
        val anyOpen = anyPanelOpen()
        // Con un pannello aperto la finestra copre lo schermo (click fuori = chiudi).
        params.height = if (anyOpen) WindowManager.LayoutParams.MATCH_PARENT else taskbarHeightPx
        if (anyOpen) handler.removeCallbacks(hideRunnable) else scheduleHide()
        applyParams()
    }

    private fun anyPanelOpen() = DesktopSession.drawerOpen || DesktopSession.notificationsOpen

    /** Apre la notifica sulla TV (se è un'activity) e la rimuove se è "auto-cancel". */
    private fun openNotification(n: DesktopNotification) {
        setPanels(drawer = false, notifications = false)
        val pi = n.contentIntent
        if (pi == null) {
            // Nessuna azione: apriamo almeno l'app.
            AppLauncher.bringToFront(context, n.packageName, displayId)
        } else {
            val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                @Suppress("DEPRECATION")
                options.setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                )
            }
            try {
                pi.send(context, 0, null, null, null, null, options.toBundle())
            } catch (e: Exception) {
                Log.w(TAG, "Apertura notifica fallita", e)
                AppLauncher.bringToFront(context, n.packageName, displayId)
            }
        }
        if (n.autoCancel) DesktopSession.notificationControl?.dismiss(n.key)
        DesktopSession.noteLaunched(n.packageName)
    }

    /** Apre sul TELEFONO la schermata per concedere l'accesso alle notifiche. */
    private fun requestNotificationAccess() {
        setPanels(drawer = false, notifications = false)
        openNotificationAccessOnPhone(context)
    }

    /** Chiamato a ogni movimento del cursore (coordinate del display). */
    fun onCursorMoved(position: Offset) {
        val cursorHeight = DesktopSession.cursor.displaySize.height
        if (cursorHeight == 0) return
        // Se l'altezza nota al cursore e quella vera dello schermo non coincidono (es. risoluzione
        // cambiata) vale la più bassa: il bordo in basso si raggiunge sempre.
        val displayHeight = minOf(cursorHeight, realHeight().takeIf { it > 0 } ?: cursorHeight)
        if (!taskbarVisible && ScreenLayout.taskbarLocked) {
            showTaskbar()
            return
        }
        if (taskbarVisible) {
            val over = position.y >= displayHeight - taskbarHeightPx
            val wasOver = cursorOverBar
            // Aggiorna lo stato PRIMA di (ri)programmare: scheduleHide() lo controlla.
            cursorOverBar = over
            if (over && !wasOver) handler.removeCallbacks(hideRunnable)
            if (!over && wasOver) scheduleHide()
        } else if (position.y >= displayHeight - EDGE_PX) {
            cursorOverBar = true
            showTaskbar()
        }
    }

    private fun showTaskbar() {
        taskbarVisible = true
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        applyParams()
        scheduleHide()
    }

    private var realHeightCache = 0
    private var realHeightAt = 0L

    /** Altezza reale dello schermo della barra (px), riletta al massimo una volta al secondo. */
    private fun realHeight(): Int {
        val now = android.os.SystemClock.uptimeMillis()
        if (realHeightCache > 0 && now - realHeightAt < 1_000L) return realHeightCache
        realHeightAt = now
        realHeightCache = readRealHeight()
        return realHeightCache
    }

    private fun readRealHeight(): Int {
        val display = context.getSystemService(android.hardware.display.DisplayManager::class.java)
            ?.getDisplay(displayId) ?: return 0
        val size = android.graphics.Point()
        @Suppress("DEPRECATION")
        display.getRealSize(size)
        return size.y
    }

    private fun hideTaskbar() {
        // Barra sempre visibile (impostazione dell'app Schermi): non si nasconde.
        if (anyPanelOpen() || cursorOverBar || ScreenLayout.taskbarLocked) return
        taskbarVisible = false
        // Nascosta: i tocchi passano all'app sotto.
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        applyParams()
    }

    /** (Ri)avvia il conto alla rovescia per nascondere la barra. */
    private fun scheduleHide() {
        handler.removeCallbacks(hideRunnable)
        if (!cursorOverBar && !anyPanelOpen()) handler.postDelayed(hideRunnable, HIDE_DELAY_MS)
    }

    private fun applyParams() {
        view?.let {
            try {
                wm.updateViewLayout(it, params)
            } catch (e: Exception) {
                Log.w(TAG, "updateViewLayout taskbar fallito", e)
            }
        }
    }

    private fun launch(app: AppInfo) {
        setPanels(drawer = false, notifications = false)
        DesktopSession.noteLaunched(app.packageName)
        AppLauncher.launchOnDesktop(context, app, displayId, DesktopSession.cursor.displaySize, taskbarHeightPx)
    }

    private companion object {
        const val TAG = "DesktopShellOverlay"
        const val HIDE_DELAY_MS = 1_000L
        /** Quanto vicino al bordo basso (px) deve arrivare il cursore per far riapparire la barra. */
        const val EDGE_PX = 6
    }
}
