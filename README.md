# DesktopMode (Forced Desktop Caster)

App Android che trasforma il telefono in un PC. Colleghi uno o due monitor (cavo/hub USB-C o Miracast):
sul monitor compare un desktop con finestre, barra delle applicazioni, browser, file e giochi; il telefono
diventa trackpad e tastiera. Funziona anche con tastiera e mouse Bluetooth/USB.

Pacchetto `it.brm4t.desktopmode`, Kotlin + Jetpack Compose, Android 10 o successivo (minSdk 29).
Le APK pronte sono nelle [Release](../../releases) (una per ogni versione su `main`).

---

## Cosa fa

### Il desktop sul monitor
- **Finestre** spostabili e ridimensionabili, aggancio ai bordi (metà o quarti di schermo), Alt+Tab,
  Win+frecce, finestre affiancate. Con **due monitor** ogni schermo ha il suo desktop e le finestre passano da uno all'altro.
- **Menu Start** (Ctrl+Esc: il tasto Win da solo lo tiene il sistema), barra delle applicazioni, notifiche del
  telefono con risposta rapida, widget, sfondo e aspetto «vetro smerigliato».
- **Puntatore** guidato dal telefono, da un mouse vero o (con Shizuku) iniettato come mouse di sistema.

### Il telefono
- **Trackpad**: un dito muove, tocco = clic, due dita scorrono e fanno lo zoom, tre dita cambiano finestra.
- **Tastiera**: quella di Android scrive direttamente nei campi del monitor, oppure la **tastiera PC** integrata
  (tasti funzione, Ctrl/Alt, suggerimenti di parole).
- **Plancia sul telefono**: lo stesso desktop anche senza monitor. Touchpad sopra le altre app.
- **Orologio Wear OS** (modulo `:wear`): touchpad col giroscopio, clic ruotando il polso, corona per scorrere.

### Le app interne
| App | Cosa fa |
|---|---|
| **FireBrowser** | Browser completo (GeckoView) con schede, segnalibri, download, web app, notifiche dei siti e **modalità gioco** (controller o pad del telefono verso la pagina). |
| **File** | Gestore file con chiavette USB, copia/sposta, comprimi ed estrai zip, «Apri con» per ogni tipo di file. |
| **Blocco note** | Note di testo. |
| **Foto, Lettore, PDF, Archivio** | Visualizzatori che si aprono dai file (foto con ritaglio, audio/video, PDF, zip). |
| **Installa app** | Installa un'APK dal gestore file. |
| **Impostazioni** | Monitor, risoluzione, sensibilità, aspetto, backup del desktop, Shizuku, KDE Connect. |
| **Attività** | App e processi in esecuzione. |
| **Terminale** | Shell (con Shizuku, utente shell). |
| **Tondino** | Gioco col controller o col telefono come pad. |
| **Curva** | Gioco di kart: fino a 4 giocatori, schermo diviso, robot, oggetti, derapata con turbo, suoni, piste da file. Grafica regolabile (stili Notte, Giorno, Tramonto, Neve, Deserto, kart visti da ogni lato, bordo pista, effetti, qualità automatica). Gli amici giocano dal **browser del loro telefono** (QR sul monitor, nessuna app da installare). |
| **Mini-app** | Pagine HTML installate come app (vedi sotto). |

### Collegamenti
- **Trasmetti → Browser web**: il desktop si vede in un browser di un altro dispositivo della stessa rete
  (indirizzo + QR, codice di 4 lettere, video H.264).
- **Google Cast / Nest** e **Miracast** come monitor.
- **KDE Connect**: mouse, tastiera e controllo della musica verso il PC.
- **Android Auto**: il desktop sullo schermo dell'auto (icona «Desktop Auto», da accendere nelle impostazioni).
- **Shizuku** (facoltativo): mouse vero, risoluzione del monitor, permessi automatici, terminale.

---

## Istruzioni per un'AI: creare una mini-app

> Copia questa sezione nella chat della tua AI (Claude, ChatGPT, Gemini…) insieme alla descrizione di quello che vuoi.

Una mini-app di DesktopMode è **un solo file `.html`** (fino a 20 MB) che l'utente apre dal gestore file
(o con «Condividi / Apri con» dal telefono) e installa sul desktop. Gira in una finestra del browser interno
(GeckoView, motore Firefox recente), servita da `http://127.0.0.1:<porta>/` con un'origine tutta sua:
`localStorage` e IndexedDB funzionano e restano separati dalle altre mini-app.

**Regole per l'AI:**
1. **Tutto in un file**: HTML, CSS e JavaScript dentro la pagina. Immagini come SVG o `data:` URL.
2. **Niente risorse esterne** se non servono davvero (CDN, font, API): l'utente deve dare il permesso di Internet
   all'installazione, e senza quel permesso non si caricano. Se servono, metti gli indirizzi completi `https://…`
   nel codice: l'installatore li mostra all'utente.
3. **Metti un `<title>`**: diventa il nome dell'app sul desktop.
4. **Interfaccia adattabile**: la finestra può essere piccola o a schermo intero su un monitor 2560×1440.
   Si usa con **mouse e tastiera** (anche il touchpad del telefono); prevedi scorciatoie da tastiera.
5. **Controller**: in modalità gioco la Gamepad API del browser riceve il controller o il pad del telefono.
6. **Salvataggi** in `localStorage`; per file veri (che l'utente vede nel gestore File) usa `window.fdc.files`.

**Il ponte `window.fdc`** (facoltativo). La pagina chiede i permessi con un meta nell'`<head>`;
l'utente li approva all'installazione:

```html
<meta name="fdc-permissions" content="files, notifications, apps">
```

`window.fdc` esiste solo nelle mini-app installate: controllalo sempre (`if (window.fdc) …`), oppure aspetta
l'evento `fdcready` su `document`. Tutte le funzioni restituiscono una Promise; in caso di errore la Promise
è rifiutata con un messaggio in italiano.

| Funzione | Permesso | Risultato |
|---|---|---|
| `fdc.info()` | — | `{ name, permissions: [...], folder }` (`folder` = «Documenti/Mini-app/<nome>» o null) |
| `fdc.files.list()` | `files` | `[{ name, size, modified }]` della sua cartella |
| `fdc.files.read(nome)` | `files` | testo del file |
| `fdc.files.readDataUrl(nome)` | `files` | file come `data:` URL (immagini, binari) |
| `fdc.files.write(nome, testo)` | `files` | `true` |
| `fdc.files.writeDataUrl(nome, dataUrl)` / `writeBlob(nome, blob)` | `files` | `true` |
| `fdc.files.remove(nome)` | `files` | `true` se c'era |
| `fdc.notify(titolo, testo)` | `notifications` | notifica sul monitor e sul telefono |
| `fdc.openUrl(url)` | `apps` | apre un sito `http(s)` in FireBrowser |
| `fdc.openFile(nome)` | `apps` + `files` | apre un suo file con l'app giusta (foto, PDF, lettore…) |
| `fdc.openApp(id)` | `apps` | apre `browser`, `files`, `notes` o `settings` |

I file stanno **solo** nella cartella `Documenti/Mini-app/<nome dell'app>`: nomi semplici (niente `/`, niente
`..`, niente nomi che iniziano con il punto), massimo 20 MB l'uno.

Esempio minimo:

```html
<!doctype html>
<html lang="it">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta name="fdc-permissions" content="files">
  <title>Diario</title>
  <style>body{font:16px system-ui;margin:0;padding:16px;background:#111;color:#eee} textarea{width:100%;height:70vh}</style>
</head>
<body>
  <textarea id="t" placeholder="Scrivi…"></textarea>
  <button id="s">Salva (Ctrl+S)</button>
  <script>
    const t = document.getElementById('t');
    const save = () => window.fdc
      ? fdc.files.write('diario.txt', t.value)
      : localStorage.setItem('diario', t.value);
    document.getElementById('s').onclick = save;
    addEventListener('keydown', e => { if (e.ctrlKey && e.key === 's') { e.preventDefault(); save(); } });
    const load = () => window.fdc
      ? fdc.files.read('diario.txt').then(x => t.value = x).catch(() => {})
      : (t.value = localStorage.getItem('diario') || '');
    if (window.fdc) load(); else document.addEventListener('fdcready', load, { once: true });
    setTimeout(() => { if (!window.fdc) load(); }, 300);
  </script>
</body>
</html>
```

---

## Istruzioni per un'AI: creare una pista per Curva

> Copia questa sezione nella chat della tua AI e descrivi la pista che vuoi (forma, lunghezza, difficoltà).

Una pista è un file di testo JSON con estensione **`.pista`** (massimo 64 KB). Si apre dal gestore file del
desktop (o appena scaricata dal browser): Curva la controlla, la aggiunge e parte con quella pista.

```json
{
  "formato": "curva-pista-1",
  "nome": "Montagne",
  "tema": "neve",
  "mondo": 6000,
  "larghezza": 160,
  "giri": 3,
  "punti": [[900, 5000], [900, 3600], [1300, 2600], [900, 1600], [1200, 800], [2200, 700]],
  "turbo": [0.04, 0.42, 0.7],
  "oggetti": [0.22, 0.55, 0.88]
}
```

| Campo | Significato | Limiti |
|---|---|---|
| `formato` | sempre `"curva-pista-1"` | |
| `nome` | nome mostrato nel menu | fino a 40 caratteri |
| `mondo` | lato del quadrato del mondo (y cresce verso il basso) | 1000–20000 |
| `larghezza` | larghezza dell'asfalto | 60–400 (140–180 è comoda) |
| `scala` | facoltativa: moltiplica tutti i punti | 0.1–10, di serie 1 |
| `giri` | giri della gara | 1–9, di serie 3 |
| `punti` | linea centrale **chiusa** `[x, y]`: una curva morbida passa per tutti i punti, l'ultimo si ricollega al primo | da 4 a 300 punti |
| `turbo` | posizioni delle frecce turbo, come frazione del giro (0 = traguardo, 0.5 = metà) | fino a 20 valori fra 0 e 1 |
| `oggetti` | posizioni delle file di scatole degli oggetti | fino a 20 valori fra 0 e 1 |
| `tema` | facoltativo: aspetto della scena (cielo, terreno, alberi) | `notte` (di serie), `giorno`, `tramonto`, `neve`, `deserto` |

**Regole che il gioco controlla (altrimenti rifiuta il file con il motivo):**
- ogni punto deve stare dentro il mondo con un margine pari alla `larghezza` (x e y fra `larghezza` e `mondo − larghezza`);
- la pista deve essere lunga almeno **3000** unità;
- due tratti lontani lungo la pista non possono avvicinarsi a meno di **larghezza + 140**: niente incroci, niente
  «otto», niente tornanti troppo stretti (fra due rettilinei paralleli lascia almeno larghezza + 200 di spazio);
- il traguardo è sul **primo punto** e si corre verso il **secondo**: mettili su un tratto dritto.

**Consigli:** punti ogni 400–1200 unità; curve morbide = punti distribuiti con regolarità; a velocità normale un
kart fa circa 600 unità al secondo, quindi un giro di 6000–9000 unità dura 10–15 secondi. Metti un turbo all'uscita delle
curve e gli oggetti sui rettilinei. Esempi nella cartella [`piste/`](piste/).

---

## Sviluppo

- `.\gradlew.bat :app:assembleRelease` per l'APK, `.\gradlew.bat :app:testDebugUnitTest` per i test.
- Regole di lavoro e mappa del codice: [`CLAUDE.md`](CLAUDE.md).
- La CI (`.github/workflows/build-apk.yml`) pubblica una Release a ogni push su `main`.
