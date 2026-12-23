# DesktopMode (Forced Desktop Caster)

App Android che trasforma il telefono in un PC: con uno o due monitor collegati (cavo/hub o Miracast) mostra
sul monitor un desktop con finestre, browser, file, giochi, e il telefono diventa trackpad + tastiera.
Pacchetto `it.brm4t.desktopmode`, Kotlin + Jetpack Compose, minSdk 29, target 37, GeckoView (solo arm64),
Shizuku opzionale, KDE Connect integrato. ~30k righe.

## Regole di lavoro (importanti)

- **Lingua:** commenti nel codice, testi dell'interfaccia, messaggi di commit e risposte all'utente in **italiano**.
  Commenti che spiegano il *perché* (il codice ne è pieno: mantenerne lo stile).
- **Deploy dopo ogni modifica, sempre in RELEASE** (mai il "Run"/deploy dell'IDE, che installa la debug TEST_ONLY):
  1. **commit prima** (il `versionCode` = 106 + `git rev-list --count HEAD`, uguale in locale e nella CI;
     106 e non 100 perché sei commit sono stati riuniti in uno: il numero non deve mai scendere);
  2. `.\gradlew.bat :app:assembleRelease --console=plain` (in background, ~1 min);
  3. `adb install -r app\build\outputs\apk\release\app-release.apk`;
  4. `adb push app\build\outputs\apk\release\app-release.apk /sdcard/Download/ForcedDesktopCaster.apk`.
  Debug e release hanno la stessa firma (`keystore/`). Push su `main` solo quando l'utente conferma che va:
  la CI (`.github/workflows/build-apk.yml`) pubblica una Release con l'APK numerata col versionCode.
- **Commit con accenti da PowerShell:** usare `git commit -F file.txt` (file UTF-8); `-m` rovina le lettere accentate.
- **Comandi shell/adb:** un antivirus aziendale segnala alcuni comandi. NON usare `adb shell input` (tap/swipe/keyevent),
  `uiautomator`, `run-as`, `screencap`, né script lunghi con sleep/variabili/if. OK: comandi brevi in sola lettura
  (`adb devices`, `adb logcat -d ...`, `adb shell dumpsys ...`, `pidof`) e le build gradle.
- **Test dell'interfaccia li fa l'utente** sul telefono: installare, dire cosa provare, poi leggere il log.
- **Test unitari** (logica pura, sul PC, pochi secondi): `.\gradlew.bat :app:testDebugUnitTest --console=plain`,
  in `app/src/test/`. Lanciarli prima del commit quando si tocca codice coperto (WordEngine, SnapZone, KdeCert,
  WebShareAuth, DesktopBackup, Zips, mappa di Tondino). Niente Robolectric: le classi Android non vanno chiamate;
  per testare una funzione si stacca la parte pura (`internal`), come `DesktopBackup.isAllowedFile`.
- **Diagnosi:** log temporanei con tag `FDC-...` (es. `FDC-Kbd`), da togliere prima del commit finale.
- Lavorare un problema alla volta; per lavori grossi proporre prima il piano.

## Dispositivo di test

Xiaomi con HyperOS (Android 16/17), hub USB-C con due monitor esterni indipendenti (identificarli per `uniqueId`,
non per displayId che cambia a ogni collegamento). Tastiera Bluetooth + mouse 2.4G, SwiftKey come tastiera di sistema.

**Limiti di HyperOS (non riproporre soluzioni):**
- Modalità "External Apps" (app vere sul monitor) non va via cavo: Xiaomi blocca gli intent. Si usa **Internal Apps**
  (`CastMode.PRESENTATION`): tutto il desktop è disegnato dall'app.
- Con Shizuku: niente `am start --display`, niente spegnimento vero dello schermo, niente cambio Hz,
  niente `pm disable-user`/`pm uninstall --user 0` di app di sistema. Mai `wm size reset -d <id>`.
- Il **tasto Win fisico premuto da solo non arriva alle app** (lo consuma il sistema): Start = Ctrl+Esc.

## Mappa del codice (`app/src/main/java/it/brm4t/desktopmode/`)

- **Activity:** `MainActivity` (telefono: launcher, o trackpad quando c'è un monitor; focus sink, tasti fisici),
  `PhoneDesktopActivity` (plancia sul telefono), `DesktopActivity` (External Apps), `ShareReceiverActivity`.
- **desktop/**: `DesktopSession` (stato condiviso + TUTTE le preferenze), `CursorController` (+ backend di input),
  `ExternalMouse` (cattura del mouse, stack di viste), `GamepadInput`, `MediaKeys`/`MediaHub`, `ScreenLayout`,
  `DisplaySettings`, notifiche, `PresentationHost` (interfaccia plancia, `ZoomShortcuts`).
- **presentation/** (Internal Apps): `PresentationController` (finestre, app interne `APP_*`, `windowKey` per
  Alt+Tab/Win+frecce/Esc/Ctrl+Esc), `PresentationDesktop` (plancia e `when(appId)` → composable), `WindowLayouts`,
  app interne: `FireBrowser*` (GeckoView), `FilesApp`, `NotesApp`, `PdfViewer`, `ArchiveApp`, `ViewerApps`,
  `GameApp`/`Tondino*` (giochi, `InternalGame`), `BrowserGamePad`/`BrowserPadUi` (modalità gioco), `NavPad`,
  `ScreensApp` (impostazioni), `TerminalApp`, `MiniApps`/`MiniAppBridge` (mini-app HTML su 127.0.0.1).
- **ui/**: `TrackpadScreen` (schermata del telefono col monitor), `DirectKeyboard` (`DirectInputView`: scrittura nei
  campi del monitor), `PcKeyboard` (tastiera PC integrata), `NotificationsUi`, `PhoneLauncherScreen`, `KdeUi`.
- **kde/**: `KdeCore` (protocollo KDE Connect), `KdeConnect` (mouse, tastiera, MPRIS verso il PC).
- **car/** (Android Auto): `CarDisplay` (Surface dell'auto → schermo virtuale "Android Auto" che MainActivity
  tratta come monitor), `CarDesktopActivity` (il desktop sull'auto), `CarEntryActivity` (icona "Desktop Auto" =
  alias `.CarLauncher` con LAUNCHER+CAR_LAUNCHER: dall'auto apre CarDesktopActivity, dal telefono le impostazioni
  di Android Auto; spenta di default, si accende da ⚙ → Android Auto con `CarLauncher`; l'app è `isGame` e NON è Home).
  Come navigatore (Car App Library) Android Auto non la mostra.
- **shizuku/**: `ShizukuShell` + `ShellService` (uid 2000; se cambia aumentare `SERVICE_VERSION`), `AdvancedFeatures`.

**Aggiungere un'app interna:** costante `APP_X` in `PresentationController` → voce in `builtInApps` (o
`viewerApps`) con icona `R.drawable.ic_app_*` → ramo nel `when` di `PresentationDesktop` → stato `XState` in
`InternalWindow.state`; per ricevere testo implementare `TextTarget`; i giochi implementano `InternalGame`.

## Trappole note

- **Tastiera fisica e SwiftKey:** SwiftKey si prende tasti (Canc, lettere, Esc) nella sua fase anche senza campo.
  Per questo: `DirectInputView` senza tastiera di Android non dà InputConnection e intercetta in `onKeyPreIme`;
  la focus sink ha `FLAG_ALT_FOCUSABLE_IM` e usa `KeyCatcherView.onKeyPreIme`.
- Tastiere BT che si dichiarano anche gamepad: `GamepadInput.isGamepad` scarta i dispositivi con tasti alfabetici.
- **GeckoView + TextureView:** GeckoView 162 ricrea la Surface a ogni fotogramma; `skipPerFrameSurfaces()` in
  `FireBrowserApp` lo evita. Verificare se si aggiorna GeckoView. La TextureView serve (finestre sovrapposte).
- Log utili: `MiuiInputKeyEventLog` = tasto visto dal sistema; `MIUIInput [KeyEvent] ViewRootImpl` = tasto
  consegnato alla nostra finestra.
