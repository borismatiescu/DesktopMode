// fdc.pad: il pad di una mini-app party nel browser di un amico (sopra party.js e motion.js).
// - fdc.pad.input({x, y, a, b, c, d, start}): comandi veloci (binari, 4 byte), solo quello che cambia;
// - fdc.pad.send(dati) / fdc.pad.on('message', f): messaggi liberi (JSON) con la mini-app sul monitor;
// - fdc.pad.on('state', f): collegamento, posto, colore, giocatori (vedi Party in party.js);
// - fdc.pad.motion: inclinazione del telefono (PartyMotion in motion.js); accesa, va con i comandi
//   (6 byte) e la mini-app la legge in fdc.party.input(posto).tilt. Eventi 'tilt' e 'motion'.
// Si collega da solo al caricamento della pagina.
'use strict';
(() => {
  const handlers = {};
  const emit = (t, e) => (handlers[t] || []).slice().forEach(f => { try { f(e); } catch (x) { console.error(x); } });
  const cur = { x: 0, y: 0, a: false, b: false, c: false, d: false, start: false };
  let lastKey = '', lastAt = 0, timer = 0, started = false, wasSeated = false;

  const axis = v => Math.round(Math.max(-1, Math.min(1, Number(v) || 0)) * 127);
  const bits = s => (s.a ? 1 : 0) | (s.b ? 2 : 0) | (s.c ? 4 : 0) | (s.d ? 8 : 0) | (s.start ? 16 : 0);

  function flush(force) {
    clearTimeout(timer); timer = 0;
    if (Party.state !== 'seated') return;
    // Sensori accesi: 2 byte in più con l'inclinazione (senza, 4 byte come prima).
    const t = PartyMotion.tilt;
    const buf = t
      ? new Int8Array([2, axis(cur.x), axis(cur.y), bits(cur), axis(t.x), axis(t.y)])
      : new Int8Array([2, axis(cur.x), axis(cur.y), bits(cur)]);
    const key = buf.join(',');
    if (!force && key === lastKey) return;
    lastKey = key; lastAt = performance.now();
    Party.sendBinary(buf.buffer);
  }

  const pad = {
    get state() { return Party.state; },
    get seat() { return Party.seat; },
    get name() { return Party.name; },
    get color() { return Party.color; },
    get game() { return Party.game; },
    get players() { return Party.players; },
    /** Amici in fila per un posto. */
    get waiting() { return Party.waiting; },
    get rtt() { return Party.rtt; },
    stateText: () => Party.stateText(),
    on(t, f) { (handlers[t] = handlers[t] || []).push(f); return pad; },
    off(t, f) { handlers[t] = (handlers[t] || []).filter(g => g !== f); return pad; },
    /** Messaggio libero alla mini-app (arriva come evento "message"). */
    send(data) { Party.send({ t: 'm', d: data === undefined ? null : data }); },
    /** Cambia i comandi (anche solo una parte): i pulsanti partono subito, gli assi al massimo 30 volte al secondo. */
    input(s) {
      const btn = bits(cur);
      for (const k of Object.keys(cur)) if (s && k in s) cur[k] = (k === 'x' || k === 'y') ? Number(s[k]) || 0 : !!s[k];
      if (bits(cur) !== btn) return flush(false);
      const wait = 33 - (performance.now() - lastAt);
      if (wait <= 0) flush(false);
      else if (!timer) timer = setTimeout(() => flush(false), wait);
    },
    /** Molla tutto (scheda in secondo piano, finestra che perde il focus). */
    release() { pad.input({ x: 0, y: 0, a: false, b: false, c: false, d: false, start: false }); },
    get current() { return Object.assign({}, cur); },
    setName: n => Party.setName(n),
    leave: () => Party.leave(),
    start() { if (!started) { started = true; Party.start(); } },
    /** Sensori di movimento: available, secure, ready, active, wanted, tilt, error, inverted, start(), stop(), center(). */
    motion: PartyMotion,
  };

  // Inclinazione nuova: alla pagina (evento 'tilt') e al telefono (con i comandi, al massimo 30 al secondo).
  PartyMotion.on('tilt', t => { emit('tilt', t); pad.input({}); });
  PartyMotion.on('change', m => { flush(true); emit('motion', m); });

  Party.onmessage = m => { if (m.t === 'm') emit('message', m.d); };
  Party.onchange = p => {
    // Seduto di nuovo (riconnessione): il telefono riceve subito lo stato attuale dei comandi.
    const seated = p.state === 'seated';
    if (seated && !wasSeated) flush(true);
    wasSeated = seated;
    emit('state', p);
  };
  // Un messaggio perso (connessione intasata) non deve lasciare un tasto premuto: ogni secondo si
  // rimanda lo stato (il telefono lo inoltra alla mini-app solo se cambia).
  setInterval(() => flush(true), 1000);
  document.addEventListener('visibilitychange', () => { if (document.hidden) pad.release(); });
  addEventListener('blur', () => pad.release());

  window.fdc = window.fdc || {};
  window.fdc.pad = pad;
  if (document.readyState === 'complete') pad.start(); else addEventListener('load', () => pad.start());
})();
