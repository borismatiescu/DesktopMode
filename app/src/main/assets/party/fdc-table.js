// fdc.table per gli amici della «Festa sul telefono»: la stessa API che ha la pagina sul telefono di
// chi ospita, sopra il WebSocket della festa. Autonomo (niente party.js): la pagina del gioco è di
// chiunque e una variabile globale «Party» potrebbe scontrarsi con le sue.
//
// Il telefono tiene l'ultimo stato: appena entrati (o rientrati dopo un buco di rete) arriva "sync"
// con lo stato e i propri dati segreti, e la pagina riparte da lì senza codice apposta.
(function () {
  'use strict';
  if (window.fdc && window.fdc.table) return;
  var NAME_KEY = 'fdc_party_name';
  var FINAL = { replaced: 'Gioco aperto in un\'altra scheda', kick: 'Sei stato tolto dalla festa', bye: 'La festa è finita', left: 'Sei uscito dalla festa' };
  var MAX_ACTION = 3800;
  // Numero della pagina (dato dal telefono nell'indirizzo dello script): se il gioco è cambiato o
  // ricominciato mentre eravamo scollegati, al rientro "sync" porta un numero diverso e si ricarica.
  var PAGE = (function () {
    var s = document.currentScript && document.currentScript.src || '';
    var m = /[?&]p=(\d+)/.exec(s);
    return m ? +m[1] : -1;
  })();
  var h = {}, cbs = [], ready = false, synced = false, lastV = -1, last = null, priv = null;
  var ws = null, conn = 'connecting', opened = false, fails = 0, retry = 0, pingId = 0, pingTimer = 0, rtt = -1;
  var sent = {}, pending = [];

  function cp(o) { return o === undefined ? null : JSON.parse(JSON.stringify(o)); }
  function emit(n, a, b) { (h[n] || []).slice().forEach(function (fn) { try { fn(a, b); } catch (e) { console.error(e); } }); }
  function send(o) { if (ws && ws.readyState === 1) { ws.send(JSON.stringify(o)); return true; } return false; }
  function diff(old, now) {
    now.forEach(function (p) { if (!old.some(function (o) { return o.seat === p.seat; })) emit('join', p); });
    old.forEach(function (o) { if (!now.some(function (p) { return p.seat === o.seat; })) emit('leave', o.seat); });
  }

  // ---------------------------------------------------------------- avvisi sopra il gioco
  // In uno shadow DOM: gli stili del gioco non li toccano e loro non toccano il gioco.
  var box = null, bar = null, cover = null;
  function ui() {
    if (box || !document.body) return;
    box = document.createElement('div');
    box.style.cssText = 'position:fixed;left:0;top:0;width:0;height:0;z-index:2147483647';
    var root = box.attachShadow ? box.attachShadow({ mode: 'open' }) : box;
    root.innerHTML = '<style>' +
      '.bar{position:fixed;left:0;right:0;top:0;padding:6px 10px;font:600 13px system-ui,sans-serif;color:#fff;background:#8a6100;text-align:center;display:none}' +
      '.cover{position:fixed;left:0;top:0;right:0;bottom:0;background:#0e0f14f2;color:#e6e8ec;display:none;align-items:center;justify-content:center;flex-direction:column;gap:14px;font:16px system-ui,sans-serif;text-align:center;padding:24px;box-sizing:border-box}' +
      '.cover b{font-size:20px}.cover button{font:15px system-ui,sans-serif;padding:9px 18px;border-radius:10px;border:0;background:#3d7be0;color:#fff}' +
      '</style><div class="bar"></div><div class="cover"></div>';
    bar = root.querySelector('.bar');
    cover = root.querySelector('.cover');
    document.body.appendChild(box);
  }
  function show() {
    ui();
    if (!bar) return;
    if (FINAL[conn]) {
      cover.innerHTML = '<b>' + FINAL[conn] + '</b>' + (conn === 'bye' || conn === 'kick' ? '' : '<button>Rientra</button>');
      var b = cover.querySelector('button');
      if (b) b.onclick = function () { location.reload(); };
      cover.style.display = 'flex';
      bar.style.display = 'none';
      return;
    }
    if (conn === 'wait') {
      cover.innerHTML = '<b>Posti pieni</b><span>Sei in fila: entri appena si libera un posto</span>';
      cover.style.display = 'flex';
      bar.style.display = 'none';
      return;
    }
    cover.style.display = 'none';
    var text = conn === 'lost' ? 'Collegamento perso: riprovo…' : conn === 'connecting' ? 'Collegamento…' : '';
    bar.textContent = text;
    bar.style.display = text ? 'block' : 'none';
  }
  document.addEventListener('DOMContentLoaded', show);

  // ---------------------------------------------------------------- collegamento
  function connect() {
    if (ws && ws.readyState <= 1) return;
    opened = false;
    ws = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws');
    ws.onopen = function () {
      opened = true; fails = 0; retry = 0;
      send({ t: 'hello', name: localStorage.getItem(NAME_KEY) || '' });
      clearInterval(pingTimer);
      ping();
      pingTimer = setInterval(ping, 2000);
    };
    ws.onmessage = function (e) {
      if (typeof e.data !== 'string') return;
      var m; try { m = JSON.parse(e.data); } catch (_) { return; }
      handle(m);
    };
    ws.onclose = function () {
      clearInterval(pingTimer);
      sent = {};
      if (FINAL[conn]) { show(); return; }
      conn = 'lost'; show();
      // Rifiutato più volte prima di aprirsi: se il telefono risponde è il cookie (scaduto o tolto) e la
      // pagina ricaricata chiede il codice; se non risponde è la rete (Wi‑Fi che si riaccende dopo lo
      // schermo spento) e si riprova: ricaricare ora darebbe la pagina d'errore del browser.
      if (!opened && ++fails >= 3) {
        fails = 0;
        fetch('/fdc-table.js', { cache: 'no-store' })
          .then(function (r) { if (r.ok) location.reload(); else setTimeout(connect, 2000); })
          .catch(function () { setTimeout(connect, 2000); });
        return;
      }
      setTimeout(connect, Math.min(4000, 400 * (++retry)));
    };
  }

  function ping() {
    pingId++;
    sent[pingId] = performance.now();
    send({ t: 'ping', id: pingId, rtt: rtt });
  }

  /** Pronto quando ci sono sia l'ultimo stato (sync) sia la lista dei giocatori (lobby, arriva subito dopo). */
  function maybeReady() {
    if (ready || !synced || !t.players.length) return;
    ready = true;
    cbs.splice(0).forEach(function (cb) { try { cb(t); } catch (x) { console.error(x); } });
    emit('players', t.players);
    if (last != null) emit('state', cp(last));
    if (priv != null) emit('private', cp(priv));
  }

  function seatOf(p) { return { seat: p.seat, name: p.name, color: p.color, connected: p.on !== false, host: p.seat === 0 }; }

  function handle(m) {
    switch (m.t) {
      case 'welcome':
        conn = 'seated';
        t.me = { seat: m.seat, name: m.name, color: m.color, connected: true, host: false };
        if (!localStorage.getItem(NAME_KEY)) localStorage.setItem(NAME_KEY, m.name);
        // Azioni fatte mentre la rete era giù: partono ora, nell'ordine.
        pending.splice(0).forEach(send);
        show();
        break;
      case 'sync':
        if (PAGE >= 0 && m.page !== PAGE) { location.reload(); return; }
        // Uno stato più nuovo può essere già arrivato (preparato dopo questo sync): quello resta.
        if (m.v == null || m.v >= lastV) { last = m.state; lastV = m.v == null ? lastV : m.v; }
        priv = m.private;
        synced = true;
        if (!ready) { maybeReady(); break; }
        emit('players', t.players);
        if (last != null) emit('state', cp(last));
        if (priv != null) emit('private', cp(priv));
        break;
      case 'lobby': {
        var old = t.players;
        t.players = (m.players || []).map(seatOf);
        var me = t.me && t.players.filter(function (p) { return p.seat === t.me.seat; })[0];
        if (me) t.me = me;
        diff(old, t.players);
        if (ready) emit('players', t.players); else maybeReady();
        break;
      }
      case 'state':
        if (m.v != null) { if (m.v < lastV) return; lastV = m.v; }
        last = m.d; emit('state', cp(m.d)); break;
      case 'private': priv = m.d; emit('private', cp(m.d)); break;
      case 'event': emit('event', cp(m.d)); break;
      case 'reload': location.reload(); break;
      case 'pong': {
        var t0 = sent[m.id];
        if (t0 === undefined) return;
        delete sent[m.id];
        rtt = Math.round(performance.now() - t0);
        break;
      }
      case 'wait': conn = 'wait'; show(); break;
      case 'replaced': case 'kick': case 'bye': case 'left': conn = m.t; show(); break;
    }
  }

  // Schermo riacceso o scheda tornata davanti: si ricollega subito invece di aspettare.
  document.addEventListener('visibilitychange', function () {
    if (!document.hidden && !FINAL[conn] && (!ws || ws.readyState > 1)) connect();
  });

  function hostOnly(n) { return function () { console.warn('fdc.table.' + n + ': solo il telefono di chi ospita'); return t; }; }

  var t = {
    isHost: false, me: null, players: [], game: document.title,
    ready: function (cb) { if (ready) setTimeout(function () { cb(t); }, 0); else cbs.push(cb); return t; },
    on: function (n, fn) { (h[n] = h[n] || []).push(fn); return t; },
    off: function (n, fn) { h[n] = (h[n] || []).filter(function (g) { return g !== fn; }); return t; },
    state: function () { if (!arguments.length) return cp(last); console.warn('fdc.table.state: solo il telefono di chi ospita'); return t; },
    'private': function () { if (!arguments.length) return cp(priv); console.warn('fdc.table.private: solo il telefono di chi ospita'); return t; },
    action: function (o) {
      // Col numero della pagina: un'azione partita un attimo prima di un cambio di gioco non va al gioco nuovo.
      var m = { t: 'act', d: o === undefined ? null : o };
      if (PAGE >= 0) m.p = PAGE;
      // In byte (il telefono conta i byte: accenti ed emoji ne valgono più di uno).
      var json = JSON.stringify(m);
      var size = window.TextEncoder ? new TextEncoder().encode(json).length : json.length * 3;
      if (size > MAX_ACTION) { console.warn('fdc.table.action: troppo grande (massimo 3 KB)'); return t; }
      // Solo da seduti: appena riaperto il collegamento il telefono scarta le azioni fino al welcome.
      if ((conn !== 'seated' || !send(m)) && pending.length < 30) pending.push(m);
      return t;
    },
    event: hostOnly('event'), menu: hostOnly('menu'), save: hostOnly('save'),
    saved: function () { return null; },
    player: function (s) { return t.players.filter(function (p) { return p.seat === s; })[0] || null; },
    setName: function (n) {
      n = String(n || '').trim().slice(0, 12);
      if (!n) return t;
      localStorage.setItem(NAME_KEY, n);
      send({ t: 'name', name: n });
      return t;
    },
    rtt: function () { return rtt; },
  };
  window.fdc = window.fdc || { version: 1 };
  window.fdc.table = t;
  connect();
})();
