package it.brm4t.desktopmode.shizuku;

/**
 * Servizio avviato da Shizuku con i permessi della shell adb (uid 2000).
 * Gira in un processo separato dell'app; l'app lo chiama tramite ShizukuShell.
 */
interface IShellService {
    /** Richiesto da Shizuku per chiudere il servizio. */
    void destroy() = 16777114;

    /** Esegue [command] con sh -c. Ritorna "codice\nuscita" (uscita = stdout + stderr). */
    String exec(String command, long timeoutMs) = 1;

    /** Installa l'APK letto da [apk] (dimensione [size] byte) con pm install. Ritorna l'uscita di pm. */
    String installApk(in ParcelFileDescriptor apk, long size) = 3;

    /**
     * Inietta un evento del mouse sul display [displayId].
     * action: MotionEvent.ACTION_*; buttons: MotionEvent.BUTTON_*; vScroll/hScroll per la rotella.
     */
    boolean injectMouse(int displayId, int action, float x, float y, int buttons, int actionButton, float vScroll, float hScroll) = 4;
}
