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
- **Festa sul telefono** (icona 🎉, senza monitor): giochi con gli amici solo sui telefoni. Il tuo telefono fa da
  server, gli amici entrano col QR dal browser e tutti vedono la stessa pagina; tu hai in più il menu ☰
  (Invita, Giocatori, Ricomincia, Cambia gioco). Esempi: Bugiardo, Quiz da telefono (anche con l'AI), Disegna e indovina.
- **Orologio Wear OS** (modulo `:wear`): touchpad col giroscopio, clic ruotando il polso, corona per scorrere.
- **Controller** (⚙ del telefono → Controller): per ogni controller collegato si sceglie **interno** (muove il
  desktop, è il tuo controller nei giochi) o **esterno** (un giocatore in più nelle pagine e nelle mini-app,
  senza toccare il desktop). «Quale controller è?»: premi un tasto e la sua riga si illumina.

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
| **Assistente** | AI che gira **sul telefono**, senza internet: chat con Gemma 4 E2B (Google, ~2,5 GB da scaricare una volta, GPU o CPU). Risposte a pezzi, Ferma, Rigenera, Copia, «In Note», chat salvate da riaprire, stile delle risposte e istruzioni personali. Le mini-app possono usarlo con `fdc.ai`. |
| **Mini-app** | Pagine HTML installate come app (vedi sotto), anche **giochi party** con gli amici dal browser. L'app «Mini-app» del menu Start ha gli **esempi** da installare (Scia, Quiz lampo, Disegna e indovina, e quelli della Festa sul telefono) e copia le **istruzioni per un'AI**. |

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
> Nell'app c'è già pronta: menu Start → **Mini-app** → «Copia».

<!-- ai:miniapp -->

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
   **Metti un'icona** nell'`<head>`: l'installatore la mostra e la usa come icona dell'app (si può sempre
   cambiare con una della lista). Deve essere un `data:` URL, in uno di questi due modi:
   - un'immagine PNG/JPEG/WebP in base64 (128–256 px, meglio se quadrata e piena fino agli angoli: riempie
     il cerchio; con lo sfondo trasparente va su un cerchio bianco con margine):
     `<link rel="icon" href="data:image/png;base64,iVBORw0…">`;
   - un'emoji dentro un SVG, disegnata sul colore di `<meta name="theme-color">`:
     `<link rel="icon" href="data:image/svg+xml,<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 100 100'><text y='.9em' font-size='90'>🐍</text></svg>">`.
   Altri SVG non si possono usare come icona (Android non li disegna). `apple-touch-icon` vince su `icon`.
4. **Interfaccia adattabile**: la finestra può essere piccola o a schermo intero su un monitor 2560×1440.
   Si usa con **mouse e tastiera** (anche il touchpad del telefono); prevedi scorciatoie da tastiera.
   **Non usare le unità `vh`, `vw`, `vmin`, `vmax`, `dvh`**: nel browser del desktop seguono lo schermo del
   telefono, non la finestra, e il testo viene enorme o minuscolo. Usa `%`, `px`/`rem`, flex/grid, oppure
   misure calcolate da `innerWidth`/`innerHeight` (aggiornate all'evento `resize`), per esempio due variabili
   CSS `--vh`/`--vw` impostate da JavaScript.
5. **Controller**: in modalità gioco la Gamepad API del browser riceve il controller o il pad del telefono.
6. **Salvataggi** in `localStorage`; per file veri (che l'utente vede nel gestore File) usa `window.fdc.files`.

**Il ponte `window.fdc`** (facoltativo). La pagina chiede i permessi con un meta nell'`<head>`;
l'utente li approva all'installazione:

```html
<meta name="fdc-permissions" content="files, notifications, apps, party, ai">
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
| `fdc.party.…` | `party` | gioco con gli amici dal browser del loro telefono: vedi [Mini-app party](#istruzioni-per-unai-creare-una-mini-app-party) |
| `fdc.ai.ask(domanda, opzioni?)` | `ai` | la risposta intera (testo) del modello sul telefono |
| `fdc.ai.stream(domanda, (pezzo, finora) => …, opzioni?)` | `ai` | come `ask`, ma chiama la funzione a ogni pezzo che arriva |
| `fdc.ai.json(domanda, opzioni?)` | `ai` | chiede una risposta in JSON e la restituisce già letta (oggetto o array) |
| `fdc.ai.status()` | `ai` | `{ ready, state, model, backend }`; `ready: false` = modello non scaricato |
| `fdc.ai.stop()` | `ai` | ferma le sue domande in corso (la Promise si chiude col testo scritto fin lì) |

**L'AI del telefono (`fdc.ai`).** È il modello dell'app Assistente (Gemma 4 E2B, ~2 miliardi di parametri,
gira sul telefono senza internet). Va bene per testi brevi, domande di quiz, riassunti, idee, traduzioni,
classificare o correggere frasi; **non** sa cose recenti e può sbagliare i fatti. Regole:
- Ogni domanda è **a sé** (nessuna memoria fra una e l'altra): metti nella domanda tutto il contesto che serve.
- Opzioni: `system` (istruzioni di ruolo, es. «Sei il presentatore di un quiz»), `temperature` (0 = sempre uguale,
  0,7 normale, fino a 1,5 = fantasioso), `maxTokens` (lunghezza massima della risposta, 16–4096).
- Le domande fanno la **coda** (il modello ne fa una alla volta, anche con la chat dell'Assistente): la prima
  può metterci qualche secondo in più perché carica il modello. Mostra sempre un «Sto pensando…».
- Se `fdc.ai.status()` dice `ready: false`, spiega all'utente di aprire **Assistente** dal menu Start e
  premere **Scarica**; fuori da DesktopMode (`window.fdc` assente) prevedi contenuti di riserva.
- Per dati strutturati usa `fdc.ai.json` con un esempio del formato nella domanda, e controlla il risultato
  (campi mancanti, risposte doppie): un modello piccolo a volte sbaglia.

```js
const q = await fdc.ai.json(
  'Inventa 3 domande facili di geografia italiana. Formato: ' +
  '[{"domanda":"...","risposte":["...","...","...","..."],"giusta":0}]',
  { temperature: 0.9 });
let testo = '';
await fdc.ai.stream('Racconta una favola di 5 righe su un gatto', p => { testo += p; out.textContent = testo; });
```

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
<!-- /ai:miniapp -->

---

## Istruzioni per un'AI: creare una mini-app party

> Copia questa sezione **e quella sopra** (mini-app) nella chat della tua AI, poi descrivi il gioco.
> Nell'app: menu Start → **Mini-app** → «Copia» su «Mini-app party» (le copia tutte e due).

<!-- ai:party -->

Una mini-app «party» è un gioco sul monitor a cui gli amici partecipano **dal browser del loro telefono**:
inquadrano il QR che il sistema mostra sopra la finestra (o aprono l'indirizzo e scrivono il codice di 4
lettere, o aprono il link che «Copia link» del riquadro mette negli appunti per mandarlo in chat), e il
loro browser diventa un pad. Niente da installare per loro; serve la stessa rete Wi‑Fi (o
l'hotspot del telefono). È lo stesso collegamento di Curva: **un solo gioco party alla volta**.

**Chi gioca:**
- **posto 0** = chi ha il telefono collegato al monitor. Tutto quello che ha (tastiera, controller, pad del
  telefono) è **un solo giocatore**: la pagina lo legge come tastiera normale (frecce, WASD, Spazio…) e con la
  Gamepad API (il pad del telefono, nella modalità gioco del browser, manda le frecce);
- **posti 1–7** = gli amici dal browser (di serie 3: `seats`). Anche chi ha il telefono può prendere uno di
  questi posti con **«Gioca col pad»** (pulsante sul touchpad del telefono durante la festa): usa lo stesso pad
  degli amici, utile quando il pad ha comandi che tastiera e controller non hanno (disegnare, scrivere,
  scegliere in segreto). Quel posto ha `phone: true` e arriva l'evento `host` (vedi la regola 8);
- **controller esterni** (fino a 3, scelti dall'utente nel ⚙ del telefono): non passano dalla festa ma dalla
  Gamepad API, come `navigator.getGamepads()[1..3]` con `id` che comincia con `"Controller esterno"`. Sono
  giocatori in più seduti davanti al monitor: falli entrare da soli in sala d'attesa («Controller 1»…) e
  non mescolarli con chi ha il telefono (gli altri pad, di solito l'indice 0).

**Regole per l'AI** (oltre a quelle delle mini-app):
1. Nel `<head>`: `<meta name="fdc-permissions" content="party">` e un'icona del gioco (vedi la regola 3 delle
   mini-app).
2. Chiama `fdc.party.start()` all'avvio e registra gli eventi **prima** (con `on`). Se `window.fdc` o
   `fdc.party` non ci sono (pagina aperta fuori dall'app) il gioco deve funzionare lo stesso da solo.
3. QR, indirizzo, codice e lista dei posti li mostra il **sistema** nel riquadro «Amici» in alto a destra della
   finestra: la pagina non deve disegnarli. Lascia libero quell'angolo nella sala d'attesa e nascondi il
   riquadro durante la partita con `fdc.party.panel('hidden')` (o `'mini'`).
4. Comandi veloci: leggi `fdc.party.input(posto)` a ogni fotogramma (è sempre l'ultimo arrivato), non
   accumulare gli eventi `input`. Per il resto (pronto, scelte, risposte) usa i messaggi.
5. Manda ai pad solo quando cambia qualcosa (ogni `send` è una chiamata): fase, punti, «fuori!».
6. Un amico può cadere e rientrare (il cookie gli ridà lo stesso posto per un minuto): gestisci `player`
   (`connected: false`) e `leave` (posto liberato davvero). Quando torna (`player` con `connected: true`)
   **rimandagli subito lo stato** (fase, domanda, cosa ha già risposto): la sua pagina può essere ripartita
   da zero (schermo spento, pad riaperto) e senza aspetterebbe la fase dopo.
7. Per sterzare **inclinando il telefono** (giochi di guida): nel pad un pulsante che chiama
   `fdc.pad.motion.start()` (serve un tocco; da http il pad passa da solo all'https) e sul monitor
   `fdc.party.input(posto).tilt` (`null` se l'amico non l'ha acceso). Lascia sempre anche i pulsanti.
8. Quando arriva l'evento `host` con `pad` = un posto, chi ha il telefono gioca **da quel posto** col pad: togli
   il giocatore del posto 0 (non deve giocare due volte); con `pad: null` rimettilo. All'avvio guarda anche
   `players()[0].pad`. Il posto del telefono è un amico come gli altri: può anche fare il turno di chi
   disegna, scrive o sceglie.

### Sul monitor: `fdc.party`

| Funzione | Risultato |
|---|---|
| `fdc.party.start({ seats, name, colors })` | apre la festa. `seats` = posti per gli amici (1–7, di serie 3), `name` = nome mostrato nei pad (di serie il titolo), `colors` = colori `#rrggbb` dei posti dallo 0 in poi (facoltativo). Risolve con `{ active, url, address, code, seats, players }`. Rifiutata se un altro gioco (Curva o un'altra mini-app) ha già la festa. |
| `fdc.party.stop()` | chiude la festa (si chiude anche da sola quando la finestra si chiude) |
| `fdc.party.on(tipo, f)` / `off(tipo, f)` | eventi (sotto); `'*'` = tutti |
| `fdc.party.input(posto)` | ultimo comando del posto, subito (non è una Promise): `{ x, y, a, b, c, d, start, tilt }` (`tilt` = `{ x, y }` da −1 a 1 se l'amico ha acceso l'inclinazione, altrimenti `null`) |
| `fdc.party.send(posto, dati)` | manda `dati` (qualsiasi valore JSON, fino a 16 KB) al pad di quel posto |
| `fdc.party.broadcast(dati)` | a tutti i pad |
| `fdc.party.players()` | `[{ seat, name, color, connected, rtt, host, phone }]`, compreso il posto 0 (`host: true`, `pad` = posto da cui gioca col pad o `null`). Il `name` del posto 0 è il nome scelto da chi ha il telefono (⚙ → «Il tuo nome nei giochi»): usa quello, non scrivere «Tu» fisso |
| `fdc.party.info()` | come la risposta di `start` |
| `fdc.party.panel(modo)` | riquadro Amici: `'full'` (QR e posti), `'mini'` (etichetta «Amici 2/3 · CODICE»), `'hidden'` |

| Evento | Contenuto |
|---|---|
| `join` | `{ seat, name, color, phone }`: un amico ha preso un posto (`phone: true` = è chi ha il telefono, col pad) |
| `host` | `{ pad }`: chi ha il telefono gioca col pad dal posto `pad` (`null` = di nuovo dal posto 0) |
| `leave` | `{ seat }`: posto liberato (uscito, tolto, o scollegato da più di un minuto) |
| `player` | `{ seat, name, connected }`: nome cambiato o collegamento perso/ritrovato |
| `input` | `{ seat, x, y, a, b, c, d, start, tilt }`: comandi cambiati (x e y da −1 a 1, y positivo = giù) |
| `message` | `{ seat, data }`: messaggio libero mandato dal pad |
| `stop` | la festa è stata chiusa |

### Nel browser degli amici: il pad

**Pad generico** (se la mini-app non ne ha uno suo): joystick, croce o **volante** (si sterza inclinando il
telefono: arriva come `x`, quindi va con ogni gioco), pulsanti **A** e **B**, tastiera (frecce o
WASD, Spazio = A, Shift = B, Invio = Start), sempre in orizzontale. Arrivano come `input`. La mini-app può
cambiarlo con un messaggio: `fdc.party.send(posto, { text: 'Tocca a te', a: 'Salta', b: 'Freno', show: 'pad', vibrate: 40 })`
(`show: 'lobby'` mostra la sala d'attesa invece dei pulsanti; tutti i campi sono facoltativi).

**Pad proprio**: una pagina completa dentro `<template id="fdc-pad"> … </template>` nello stesso file della
mini-app (non deve contenere un altro `</template>`). Il sistema la serve agli amici con già caricato
`fdc.pad`; script e stili dentro la pagina, niente risorse esterne.

| `fdc.pad` | |
|---|---|
| `fdc.pad.input({ x, y, a, b, c, d, start })` | comandi (anche solo una parte): veloci e binari, i pulsanti partono subito, gli assi al massimo 30 volte al secondo |
| `fdc.pad.send(dati)` | messaggio libero alla mini-app (evento `message`) |
| `fdc.pad.on('message', f)` | `f(dati)` per ogni `fdc.party.send/broadcast` del monitor |
| `fdc.pad.on('state', f)` | collegamento cambiato: leggi `fdc.pad.state` (`connecting`, `seated`, `wait`, `lost`, `replaced`, `kick`, `bye`, `left`) |
| `fdc.pad.seat`, `name`, `color`, `game`, `players`, `waiting`, `rtt` | il posto, il colore, il nome del gioco, la lista dei giocatori |
| `fdc.pad.stateText()` | stato in italiano («Posti pieni: sei 2° in fila»…) |
| `fdc.pad.release()`, `setName(n)`, `leave()` | molla tutto, cambia nome, esce |
| `fdc.pad.motion.start()` | accende l'inclinazione (dopo un tocco: su iPhone chiede il permesso). Da una pagina http passa alla stessa pagina in https e risolve `false`; `true` = accesa; rifiutata col motivo in italiano. Accesa, va con i comandi e la mini-app la legge in `input(posto).tilt` |
| `fdc.pad.motion.stop()`, `center()` | spegne; il modo in cui si tiene il telefono ora diventa «dritto» |
| `fdc.pad.motion.active`, `tilt`, `wanted`, `secure`, `ready`, `error`, `inverted` | accesa?, ultima `{ x, y }`, l'amico l'aveva accesa (su iPhone va ritoccato), pagina https?, si può chiedere?, motivo dell'ultimo errore, segni rovesciati (impostazione «Al contrario») |
| `fdc.pad.on('tilt', f)` / `on('motion', f)` | inclinazione nuova `f({ x, y })` (x positivo = a destra, come un volante; y positivo = verso di sé) / acceso o spento |

**Inclinazione e https.** I browser danno i sensori di movimento solo alle pagine https. Il telefono serve
anche in https (porte 8443–8446) con un certificato fatto da sé per il suo indirizzo: la **prima volta** il
browser dell'amico avvisa «la connessione non è privata» → Avanzate → Procedi (poi se lo ricorda finché
l'indirizzo del telefono non cambia). Il posto resta lo stesso: il cookie vale anche in https.

Il pad si collega da solo; quando la scheda va in secondo piano i comandi si mollano da soli.

### Esempio minimo

```html
<!doctype html>
<html lang="it">
<head>
  <meta charset="utf-8">
  <meta name="fdc-permissions" content="party">
  <title>Chi preme prima</title>
  <style>body{margin:0;height:100vh;display:grid;place-items:center;background:#111;color:#eee;font:28px system-ui}</style>
</head>
<body>
  <div id="t">Aspetto gli amici… (Spazio = via)</div>
  <!-- Pad degli amici: un pulsante grande. -->
  <template id="fdc-pad">
    <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
    <style>body{margin:0;height:100vh;background:#111}button{width:100%;height:100%;font-size:48px;border:0;color:#111}</style></head>
    <body><button id="b">PREMI!</button>
    <script>
      fdc.pad.on('state', () => document.getElementById('b').style.background = fdc.pad.color);
      document.getElementById('b').onpointerdown = () => fdc.pad.send('premuto');
    </script></body></html>
  </template>
  <script>
    const t = document.getElementById('t');
    let aperto = false, nomi = { 0: 'Tu' };
    const via = () => { aperto = true; t.textContent = 'ORA!'; };
    const vince = posto => { if (!aperto) return; aperto = false; t.textContent = 'Vince ' + nomi[posto] + ' (Spazio = ancora)'; };
    addEventListener('keydown', e => { if (e.key === ' ') aperto ? vince(0) : setTimeout(via, 1000 + Math.random() * 3000); });
    if (window.fdc && fdc.party) {
      fdc.party.on('join', e => nomi[e.seat] = e.name);
      fdc.party.on('message', e => { if (e.data === 'premuto') vince(e.seat); });
      fdc.party.start({ seats: 3 }).catch(e => t.textContent = e.message);
    }
  </script>
</body>
</html>
```

Esempi completi nella cartella [`miniapp-esempi/`](miniapp-esempi/), ognuno con il suo pad:
- [`scia.html`](miniapp-esempi/scia.html): scie, 1–4 giocatori, comandi veloci (`input`) con ◀ ▶;
- [`quiz.html`](miniapp-esempi/quiz.html): quiz con risposte segrete dal telefono (messaggi a ogni posto);
- [`disegna.html`](miniapp-esempi/disegna.html): disegna e indovina, il disegno col dito arriva in diretta
  (tratti a gruppi ogni 50 ms con `fdc.pad.send`).

Si installano dall'app (menu Start → **Mini-app** → Esempi) o scaricando il file e aprendolo dal gestore File.

**Come funziona (per chi tocca il codice):** il pad parla col telefono via WebSocket sul server della festa
(`web/Party.kt`, porte 8000–8003): i comandi sono binari, 4 byte `[2][x][y][pulsanti]` (x e y da −127 a 127,
pulsanti a bit 1 A, 2 B, 4 C, 8 D, 16 Start; con l'inclinazione accesa 2 byte in più `[tx][ty]`), i messaggi
JSON `{t:"m", d}`. Lo stesso server risponde anche in https (`web/LanTls.kt`, porte 8443–8446, `assets/party/motion.js`). Il telefono passa tutto alla
pagina della mini-app con uno stream SSE (`/__fdc/party`) dove gli `input` non ancora letti dello stesso posto
si fondono: una pagina lenta non accumula ritardo. Codice: `presentation/MiniAppParty.kt`, `MiniAppPartyCore.kt`,
`assets/party/pad.html`, `fdc-pad.js`.
<!-- /ai:party -->

---

## Istruzioni per un'AI: creare un gioco per la Festa sul telefono

> Copia questa sezione nella chat della tua AI e descrivi il gioco.
> Nell'app: menu Start → **Mini-app** → «Copia» su «Gioco per la Festa sul telefono».

<!-- ai:festa -->

La **Festa sul telefono** di DesktopMode è per giocare **senza monitor**, solo coi telefoni: chi ospita tocca
l'icona 🎉 nella pagina iniziale dell'app, gli amici inquadrano il QR (o aprono il link copiato) dal browser del
loro telefono, stessa rete Wi‑Fi o hotspot di chi ospita, niente da installare. Quando parte un gioco **tutti
vedono la stessa pagina**: chi ospita in un WebView a schermo intero (Chrome di Android), gli amici nel loro
browser (Chrome, Safari…). Il telefono di chi ospita fa da **arbitro**: tiene la verità, decide le fasi e
manda a tutti lo stato. Da 1 a 8 giocatori (chi ospita + 7 amici).

Un gioco è **un solo file `.html`**: l'utente lo apre dal gestore File (o con «Condividi / Apri con») e lo
installa come mini-app; da quel momento compare nell'elenco dei giochi della Festa.

**Regole per l'AI:**
1. **Tutto in un file**: HTML, CSS e JavaScript dentro la pagina; immagini come SVG o `data:` URL. Niente
   risorse da Internet (CDN, font, immagini, `fetch` verso altri siti): agli amici la pagina arriva con una
   regola di sicurezza che le blocca. Niente `<script type="module">` con `import` di file esterni.
2. Nel `<head>`: `<meta charset="utf-8">`, `<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">`,
   **`<meta name="fdc-party" content="telefono">`** (il segno che la fa comparire nella Festa), `<title>` (il nome
   del gioco), `<meta name="description">` (una riga) e un'icona: `<link rel="icon" href="data:image/svg+xml,<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 100 100'><text y='.9em' font-size='90'>🎲</text></svg>">`
   (un'emoji) con `<meta name="theme-color" content="#rrggbb">` per il colore. Se servono domande inventate
   dall'AI del telefono aggiungi `<meta name="fdc-permissions" content="ai">` (vedi `fdc.ai` sotto).
3. **La stessa pagina per tutti**: guarda `fdc.table.isHost`. Solo chi ospita fa i conti (punti, turni, tempo,
   risposte giuste); gli altri mandano le loro mosse con `action` e disegnano lo stato che arriva.
4. **Mai segreti nello stato**: lo stato lo vedono tutti. Le cose di uno solo (carte, parola da disegnare, la sua
   risposta) vanno con `private(posto, dati)`; quello che sa solo l'arbitro (la risposta giusta, chi ha scritto
   cosa) con `save(dati)`.
5. Registra gli eventi (`on('state')`, `on('private')`, `on('action')`…) **subito**, poi metti il resto in
   `fdc.table.ready(cb)`. In `ready` chi ospita legge `saved()` e, se `state()` è `null`, crea lo stato iniziale
   (sala d'attesa del gioco con «Inizia» solo per lui). Disegna **sempre dallo stato**: chi entra, rientra o
   ricarica la pagina riceve subito l'ultimo stato e i suoi dati privati e riparte da lì senza altro codice
   (anche la pagina di chi ospita: con `saved()` riprende la sua memoria).
6. Se `window.fdc` o `fdc.table` non ci sono (pagina aperta fuori dalla Festa) mostra una riga che spiega come
   si gioca (icona 🎉 di DesktopMode sul telefono) invece di un errore.
7. **Pensata per i telefoni in verticale**: colonna unica, larghezza fluida (`max-width` ~560 px al centro),
   pulsanti grandi (almeno 44 px), testo e campi da 16 px in su (sotto i 16 px Safari ingrandisce la pagina).
   Niente `vh`/`vw` (la barra del browser cambia l'altezza): usa flex, `%` e `min-height: 100%`.
   **Lascia libero l'angolo in alto a destra (52×52 px)**: sul telefono di chi ospita lì c'è il pulsante ☰
   della festa. Se usi l'attributo `hidden` su elementi con `display: flex/grid`, aggiungi
   `[hidden] { display: none !important; }`.
8. **Non rifare i campi di testo mentre si scrive**: lo stato arriva spesso (anche ogni secondo col timer) e un
   `innerHTML` che ricrea l'`<input>` chiude la tastiera e perde il testo. Tieni i campi in un elemento fisso
   (mostralo e nascondilo) e ridisegna solo il resto.
9. **Il tempo lo conta solo chi ospita**: i telefoni hanno orologi diversi. Metti nello stato i secondi che
   restano (es. `left`) e aggiornali una volta al secondo; gli altri li mostrano e basta.
10. Gli amici **cadono e rientrano** (schermo spento, rete): il posto resta loro per 15 minuti. Non aspettare chi
    ha `connected: false` per chiudere una fase; chi entra a partita iniziata gioca dal turno dopo.
11. Messaggi piccoli: un'`action` al massimo **3 KB** (un disegno va a pezzetti, ogni 50–100 ms); lo stato al
    massimo 256 KB, mandato solo quando cambia (e una volta al secondo col timer). Per le cose dal vivo che non
    devono restare (il tratto appena disegnato, un suono) c'è `event`: va subito a tutti; poi rimetti nello stato
    il risultato intero ogni secondo o due, così chi rientra lo rivede.
12. Nomi e colori dei giocatori da `fdc.table.players` (il posto 0 è chi ospita, col nome che ha scelto nel ⚙
    del telefono): non scrivere «Tu» o «Giocatore 1» fissi.
13. QR, inviti, lista dei giocatori, «manda via», Ricomincia, Cambia gioco e Chiudi li fa il **sistema** (menu ☰ di
    chi ospita): la pagina non li deve disegnare. Le voci del tuo gioco (salta, finisci, livello…) vanno nel
    menu con `fdc.table.menu([...])`.
14. Testi in italiano, semplici; spiega le regole in due righe nella sala d'attesa del gioco.

### `fdc.table` (uguale per chi ospita e per gli amici)

| | |
|---|---|
| `fdc.table.isHost` | `true` sul telefono di chi ospita (l'arbitro) |
| `fdc.table.me` | io: `{ seat, name, color, connected, host }` (pronto dopo `ready`) |
| `fdc.table.players` | tutti, posto 0 compreso: `[{ seat, name, color, connected, host }]` |
| `fdc.table.player(posto)` | uno solo, o `null` |
| `fdc.table.ready(f)` | `f(table)` appena si sa chi sei e qual è l'ultimo stato (subito se è già pronto) |
| `fdc.table.on(tipo, f)` / `off(tipo, f)` | eventi (sotto) |
| `fdc.table.state()` | ultimo stato (copia), o `null` |
| `fdc.table.state(dati)` | **solo chi ospita**: nuovo stato (qualsiasi valore JSON) a tutti, compreso sé (evento `state`); il telefono lo tiene per chi entra dopo |
| `fdc.table.private(posto, dati)` | **solo chi ospita**: dati segreti per quel posto (evento `private` solo lì; il posto 0 è chi ospita); restano per quando rientra |
| `fdc.table.private()` | i miei ultimi dati segreti, o `null` |
| `fdc.table.action(dati)` | la mia mossa all'arbitro (evento `action` sul telefono di chi ospita; anche chi ospita la può usare per le sue mosse, così il codice è lo stesso per tutti) |
| `fdc.table.event(dati)` | **solo chi ospita**: messaggio a tutti che non resta (evento `event`) |
| `fdc.table.save(dati)` / `saved()` | **solo chi ospita**: la sua memoria (risposte giuste, mazzo…), ritrovata se la pagina si ricarica |
| `fdc.table.menu([{ id, label }])` | **solo chi ospita**: fino a 8 voci del gioco nel menu ☰ (evento `menu`) |
| `fdc.table.setName(nome)` | cambia il mio nome (amici) |

| Evento | Chi lo riceve | Contenuto |
|---|---|---|
| `state` | tutti | `f(stato)` a ogni stato nuovo, e subito dopo `ready` se c'è già |
| `private` | il posto interessato | `f(dati)` |
| `action` | chi ospita | `f(posto, dati)` |
| `event` | tutti | `f(dati)` |
| `players` | tutti | `f(players)` chi c'è è cambiato (entrato, uscito, scollegato, nome) |
| `join` / `leave` | tutti | `f(player)` / `f(posto)` |
| `menu` | chi ospita | `f(id)` voce del gioco scelta nel menu ☰ |

**`fdc.ai`** (solo sul telefono di chi ospita, col permesso `ai` e il modello dell'Assistente scaricato):
`fdc.ai.status()` → `{ ready, state }`; `fdc.ai.ask(domanda, { system, temperature, maxTokens })` → testo;
`fdc.ai.json(domanda, opzioni)` → oggetto o lista già letti dal JSON della risposta. Lento (secondi): mostra a
tutti l'avanzamento nello stato e tieni pronto un elenco di riserva se `ready` è `false` o se la risposta è
venuta male (controlla ogni campo).

### Esempio minimo

```html
<!doctype html>
<html lang="it">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
  <meta name="fdc-party" content="telefono">
  <meta name="description" content="Chi tocca per primo quando diventa verde.">
  <link rel="icon" href="data:image/svg+xml,<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 100 100'><text y='.9em' font-size='90'>⚡</text></svg>">
  <title>Riflessi</title>
  <style>
    body { margin: 0; min-height: 100%; font: 20px system-ui; color: #fff; background: #222; }
    #b { position: fixed; inset: 0; border: 0; font: inherit; color: #fff; background: #444; padding-right: 52px; }
  </style>
</head>
<body>
  <button id="b">…</button>
  <script>
    const T = window.fdc && fdc.table, b = document.getElementById('b');
    if (!T) b.textContent = 'Si gioca dalla Festa sul telefono (icona 🎉 di DesktopMode)';
    else {
      // Stato: { fase: 'pronti' | 'attesa' | 'verde' | 'fine', vince, punti: { posto: n } }
      T.on('state', s => {
        b.style.background = s.fase === 'verde' ? '#16a34a' : s.fase === 'attesa' ? '#b91c1c' : '#444';
        const nome = p => (T.player(p) || { name: '?' }).name;
        b.textContent = s.fase === 'verde' ? 'ORA!' : s.fase === 'attesa' ? 'Aspetta il verde…'
          : s.fase === 'fine' ? 'Vince ' + nome(s.vince) + (T.isHost ? ' — tocca per rifare' : '')
          : T.isHost ? 'Tocca per partire' : 'Aspettiamo chi ospita…';
      });
      b.onclick = () => T.action({ tocco: true });   // stessa mossa per tutti, anche per chi ospita
      T.ready(() => {
        if (!T.isHost) return;
        let s = T.state() || { fase: 'pronti', punti: {} };
        const metti = n => { s = n; T.state(s); };
        if (!T.state()) metti(s);
        T.on('action', posto => {
          if (s.fase === 'verde') metti({ ...s, fase: 'fine', vince: posto, punti: { ...s.punti, [posto]: (s.punti[posto] || 0) + 1 } });
          else if ((s.fase === 'pronti' || s.fase === 'fine') && posto === 0) {
            metti({ ...s, fase: 'attesa' });
            setTimeout(() => metti({ ...s, fase: 'verde' }), 1500 + Math.random() * 3000);
          }
        });
      });
    }
  </script>
</body>
</html>
```

Esempi completi nella cartella [`miniapp-esempi/`](miniapp-esempi/):
- [`bugiardo.html`](miniapp-esempi/bugiardo.html): ognuno scrive una risposta falsa, poi si vota la vera
  (risposte vere nella memoria dell'arbitro, la propria risposta in privato);
- [`quiz-telefono.html`](miniapp-esempi/quiz-telefono.html): quiz a tempo con domande dell'AI (`fdc.ai`);
- [`disegna-telefono.html`](miniapp-esempi/disegna-telefono.html): disegna e indovina, il disegno dal vivo con
  `action` a pezzetti, `event` a tutti e lo stato intero ogni secondo e mezzo.

Si giocano subito dalla Festa (sono già nell'app) e si installano anche dall'app Mini-app.

**Come funziona (per chi tocca il codice):** stesso server degli amici di Curva e delle mini-app party
(`web/Party.kt`, porte 8000–8003, cookie, posti); senza gioco gli amici vedono `assets/party/festa.html`, con un
gioco la sua pagina con in testa `assets/party/fdc-table.js` (WebSocket: `{t:"act", d}` verso il telefono,
`state`/`private`/`event`/`sync`/`reload` verso gli amici). Sul telefono di chi ospita la pagina è servita su
`127.0.0.1:47799` col ponte delle mini-app: `fdc.table` manda le operazioni a lotti (`table.batch`) e riceve gli
eventi con uno stream SSE (`/__fdc/table`). L'ultimo stato, i privati e la memoria sono in
`festa/PhoneTable.kt` (parte pura, con i test); schermata e menu in `festa/PhonePartyUi.kt`.
<!-- /ai:festa -->

---

## Istruzioni per un'AI: creare una pista per Curva

> Copia questa sezione nella chat della tua AI e descrivi la pista che vuoi (forma, lunghezza, difficoltà).
> Nell'app: menu Start → **Mini-app** → «Copia» su «Pista per Curva».

<!-- ai:pista -->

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
<!-- /ai:pista -->

---

## Sviluppo

- `.\gradlew.bat :app:assembleRelease` per l'APK, `.\gradlew.bat :app:testDebugUnitTest` per i test.
- Regole di lavoro e mappa del codice: [`CLAUDE.md`](CLAUDE.md).
- La CI (`.github/workflows/build-apk.yml`) pubblica una Release a ogni push su `main`.
