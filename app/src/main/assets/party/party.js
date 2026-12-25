// Collegamento alla festa (comune alle pagine degli amici): WebSocket col telefono, posto,
// ping ogni secondo, riconnessione da sola (il cookie riporta allo stesso posto per un minuto).
'use strict';
const Party = (() => {
  const P = {
    state: 'connecting', // connecting | seated | wait | lost | replaced | kick | bye | left
    seat: 0, name: '', color: '#888', pos: 0, game: '',
    rtt: -1, players: [], waiting: 0,
    // https: la pagina è già sicura? Porta https del telefono (0 = non ancora o non disponibile).
    // Serve ai sensori di movimento, che i browser danno solo alle pagine https.
    secure: location.protocol === 'https:', tls: 0,
    onchange: null,  // chiamata a ogni cambio di stato, posto, ping o lista
    onmessage: null, // messaggi del gioco
  };
  const FINAL = ['replaced', 'kick', 'bye', 'left'];
  const NAME_KEY = 'fdc_party_name';
  let ws = null, pingId = 0, pingTimer = 0, retry = 0, failsBeforeOpen = 0;
  const sent = new Map();
  const rtts = [];

  const changed = () => { if (P.onchange) P.onchange(P); };
  const send = o => { if (ws && ws.readyState === 1) ws.send(JSON.stringify(o)); };

  function connect() {
    if (ws && ws.readyState <= 1) return;
    let opened = false;
    ws = new WebSocket((P.secure ? 'wss://' : 'ws://') + location.host + '/ws');
    ws.binaryType = 'arraybuffer';
    ws.onopen = () => {
      opened = true; retry = 0; failsBeforeOpen = 0;
      send({ t: 'hello', name: localStorage.getItem(NAME_KEY) || '' });
      ping();
      clearInterval(pingTimer);
      pingTimer = setInterval(ping, 1000);
    };
    ws.onmessage = e => {
      if (typeof e.data !== 'string') return;
      let m; try { m = JSON.parse(e.data); } catch (_) { return; }
      handle(m);
    };
    ws.onclose = () => {
      clearInterval(pingTimer);
      sent.clear();
      if (FINAL.includes(P.state)) { changed(); return; }
      // Rifiutato più volte prima di aprirsi: cookie scaduto o tolto, la pagina chiede il codice.
      if (!opened && ++failsBeforeOpen >= 3) { location.reload(); return; }
      P.state = 'lost'; changed();
      setTimeout(connect, Math.min(4000, 400 * (++retry)));
    };
  }

  function handle(m) {
    switch (m.t) {
      case 'welcome':
        P.state = 'seated'; P.seat = m.seat; P.name = m.name; P.color = m.color; P.pos = 0; P.game = m.game || '';
        P.tls = m.tls || 0;
        if (!localStorage.getItem(NAME_KEY)) localStorage.setItem(NAME_KEY, m.name);
        break;
      case 'wait': P.state = 'wait'; P.seat = 0; P.pos = m.pos; break;
      case 'pong': {
        const t0 = sent.get(m.id);
        if (t0 === undefined) return;
        sent.delete(m.id);
        P.rtt = Math.round(performance.now() - t0);
        rtts.push(P.rtt); if (rtts.length > 20) rtts.shift();
        break;
      }
      case 'lobby': {
        P.players = m.players || []; P.waiting = m.waiting || 0;
        // Il nome giusto è quello del telefono (cambiato da qui o dal ⚙ del telefono).
        const me = P.state === 'seated' && P.players.find(p => p.seat === P.seat);
        if (me && me.name) P.name = me.name;
        break;
      }
      case 'tls': P.tls = m.port || 0; break;
      // left = il telefono ha liberato il posto («Esci dal pad»): niente riconnessione.
      case 'replaced': case 'kick': case 'bye': case 'left': P.state = m.t; break;
      default: if (P.onmessage) P.onmessage(m); return;
    }
    changed();
  }

  function ping() {
    pingId++;
    sent.set(pingId, performance.now());
    // I ping persi (Wi‑Fi addormentato) non devono accumularsi.
    if (sent.size > 10) sent.delete(sent.keys().next().value);
    send({ t: 'ping', id: pingId, rtt: P.rtt });
  }

  // Schermo riacceso o scheda tornata davanti: si ricollega subito invece di aspettare.
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden && !FINAL.includes(P.state) && (!ws || ws.readyState > 1)) connect();
  });

  /** Stessa pagina in https (stesso posto: il cookie vale anche lì); null se non c'è. */
  P.secureUrl = () => P.tls ? 'https://' + location.hostname + ':' + P.tls + location.pathname : null;
  P.start = connect;
  P.send = send;
  P.sendBinary = buf => { if (ws && ws.readyState === 1 && ws.bufferedAmount < 4096) ws.send(buf); };
  P.setName = n => {
    n = String(n || '').trim().slice(0, 12);
    if (!n) return;
    localStorage.setItem(NAME_KEY, n);
    send({ t: 'name', name: n });
    // Subito anche qui: prima Party.name restava quello vecchio e le pagine (Curva: 5 volte al secondo)
    // rimettevano nel campo il nome di prima, come se il cambio non fosse riuscito.
    P.name = n;
    changed();
  };
  P.leave = () => { send({ t: 'leave' }); P.state = 'left'; changed(); };
  /** Per provare la riconnessione: chiude la connessione, che si riapre da sola. */
  P.reconnect = () => { if (ws) ws.close(); };
  P.stats = () => {
    if (!rtts.length) return null;
    const min = Math.min(...rtts), max = Math.max(...rtts);
    const avg = rtts.reduce((a, b) => a + b, 0) / rtts.length;
    let jit = 0;
    for (let i = 1; i < rtts.length; i++) jit += Math.abs(rtts[i] - rtts[i - 1]);
    return { min, max, avg: Math.round(avg), jitter: rtts.length > 1 ? Math.round(jit / (rtts.length - 1)) : 0, n: rtts.length };
  };
  P.stateText = () => ({
    connecting: 'Collegamento…',
    seated: 'Collegato',
    wait: 'Posti pieni: sei ' + P.pos + '° in fila',
    lost: 'Collegamento perso: riprovo…',
    replaced: 'Aperto in un\'altra scheda',
    kick: 'Sei stato tolto dalla festa',
    bye: 'La festa è finita',
    left: 'Sei uscito dalla festa',
  })[P.state] || P.state;
  return P;
})();
