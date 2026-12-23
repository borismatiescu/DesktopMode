# Piste di Curva

Piste in più per il gioco di kart **Curva** (non stanno nell'APK per non appesantirlo).

**Come aggiungerle:** scarica il file `.pista` sul telefono (anche col browser del desktop) e aprilo
dal gestore file del desktop: Curva lo controlla, lo aggiunge e si apre con quella pista.
Nel menu del gioco la voce **Pista** passa da una all'altra; «Togli la pista» la rimuove.

**Formato** (JSON, massimo 64 KB): vedi il commento di `KartTrackDef` in
`app/src/main/java/it/brm4t/desktopmode/presentation/KartTrack.kt`.

- `punti`: linea centrale chiusa (da 4 a 300 punti), il traguardo è sul primo e si corre verso il secondo;
- `mondo`: lato del quadrato (1000–20000); `larghezza`: asfalto (60–400); `scala` facoltativa;
- `turbo`, `oggetti`: frazioni della pista (0..1).

Due tratti lontani lungo la pista non possono avvicinarsi a meno di larghezza + 140
(niente incroci, niente «otto»), e la pista deve essere lunga almeno 3000.
Il test `KartTest.pisteDellaCartella` controlla tutti i file di questa cartella.
