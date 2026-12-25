// Sensori di movimento del telefono di un amico (sopra party.js): inclinazione per sterzare.
// Lo usano fdc-pad.js (fdc.pad.motion, pad delle mini-app) e kart.html (volante di Curva).
//
// I browser danno i sensori solo alle pagine https: PartyMotion.start() da una pagina http passa alla
// stessa pagina in https (il telefono la serve su un'altra porta; il posto resta grazie al cookie).
// La prima volta il browser avvisa del certificato fatto dal telefono: Avanzate → Procedi.
// http e https sono origini diverse (localStorage separati): la scelta viaggia nell'indirizzo (?motion=1).
//
// Inclinazione: x = come un volante (telefono in orizzontale davanti a sé) o rollio (telefono piatto),
// positivo a destra; y = avanti/indietro, positivo verso di sé (come gli assi del pad). -1..1, 35° = pieno.
'use strict';
const PartyMotion = (() => {
  const MOTION_KEY = 'fdc_motion', INVERT_KEY = 'fdc_motion_invert';
  const FULL = Math.sin(35 * Math.PI / 180);
  const clamp = v => Math.max(-1, Math.min(1, v));
  const handlers = {};
  const emit = (t, e) => (handlers[t] || []).slice().forEach(f => { try { f(e); } catch (x) { console.error(x); } });
  let active = false, error = '', zero = null, smooth = null, gotData = false, tilt = null, check = 0;

  function onMotion(e) {
    const g = e.accelerationIncludingGravity;
    if (!g || g.x == null || g.y == null) return;
    const len = Math.hypot(g.x, g.y, g.z || 0) || 9.81;
    // Dagli assi del telefono a quelli dello schermo (che ruota con l'orientamento).
    const ang = ((screen.orientation && screen.orientation.angle) || window.orientation || 0) * Math.PI / 180;
    let sx = (g.x * Math.cos(ang) - g.y * Math.sin(ang)) / len;
    let sy = (g.x * Math.sin(ang) + g.y * Math.cos(ang)) / len;
    // Su alcuni browser (iPhone) i segni sono rovesciati: si corregge dalle impostazioni ("Al contrario").
    if (localStorage.getItem(INVERT_KEY) === '1') { sx = -sx; sy = -sy; }
    smooth = smooth ? [smooth[0] * .6 + sx * .4, smooth[1] * .6 + sy * .4] : [sx, sy];
    if (!zero) zero = [0, smooth[1]];   // avanti/indietro: si parte da come lo si tiene adesso
    gotData = true;
    tilt = { x: clamp(-(smooth[0] - zero[0]) / FULL), y: clamp((smooth[1] - zero[1]) / FULL) };
    emit('tilt', tilt);
  }

  const M = {
    /**
     * Il browser ha i sensori? Nelle pagine http non si sa (Chrome nasconde DeviceMotionEvent fuori
     * dall'https): lì risponde sì, e start() passa all'https dove si scopre davvero.
     */
    get available() { return !window.isSecureContext || 'DeviceMotionEvent' in window; },
    /** Pagina https: i sensori si possono accendere qui. */
    get secure() { return !!window.isSecureContext; },
    /** Si possono chiedere: pagina https, o indirizzo https del telefono già pronto. */
    get ready() { return !!window.isSecureContext || !!Party.secureUrl(); },
    get active() { return active; },
    /** L'amico li aveva accesi: su iPhone serve un tocco per riaccenderli (permesso). */
    get wanted() { return localStorage.getItem(MOTION_KEY) === '1'; },
    /** Ultima inclinazione {x, y} (null = spenti). */
    get tilt() { return active ? tilt : null; },
    get error() { return error; },
    get inverted() { return localStorage.getItem(INVERT_KEY) === '1'; },
    set inverted(v) { localStorage.setItem(INVERT_KEY, v ? '1' : '0'); zero = null; smooth = null; },
    on(t, f) { (handlers[t] = handlers[t] || []).push(f); return M; },
    off(t, f) { handlers[t] = (handlers[t] || []).filter(g => g !== f); return M; },
    /**
     * Accende i sensori (da chiamare dopo un tocco: su iPhone chiede il permesso). Da una pagina http
     * passa all'https e risolve false; true = accesi. Rifiutata con il motivo in italiano.
     */
    async start() {
      error = '';
      if (active) return true;
      // Prima l'https: nelle pagine http Chrome nasconde proprio DeviceMotionEvent (sembrerebbe un
      // browser senza sensori). Errore trovato provando col telefono di un amico (25/12).
      if (!window.isSecureContext) {
        const u = Party.secureUrl();
        if (!u) throw new Error(error = 'Collegamento sicuro non ancora pronto: riprova tra qualche secondo');
        location.href = u + '?motion=1';
        return false;
      }
      if (!('DeviceMotionEvent' in window)) throw new Error(error = 'Questo browser non dà i sensori di movimento alle pagine: prova con Chrome');
      if (typeof DeviceMotionEvent.requestPermission === 'function') {
        const r = await DeviceMotionEvent.requestPermission();
        if (r !== 'granted') throw new Error(error = 'Permesso dei sensori negato');
      }
      addEventListener('devicemotion', onMotion);
      active = true; zero = null; smooth = null; gotData = false; tilt = null;
      localStorage.setItem(MOTION_KEY, '1');
      clearTimeout(check);
      check = setTimeout(() => {
        if (active && !gotData) { M.stop(); error = 'Il telefono non manda dati dai sensori'; emit('change', M); }
      }, 2000);
      emit('change', M);
      return true;
    },
    /** Spegne i sensori. */
    stop() {
      removeEventListener('devicemotion', onMotion);
      // Il controllo "nessun dato" di un avvio precedente non deve spegnere quello dopo.
      clearTimeout(check);
      const was = active;
      active = false; tilt = null; smooth = null;
      localStorage.removeItem(MOTION_KEY);
      if (was) emit('change', M);
    },
    /** Il modo in cui si tiene il telefono adesso diventa il centro (volante dritto). */
    center() { if (smooth) zero = smooth.slice(); },
  };

  // Arrivati in https dopo start(): si riaccendono da soli dove non serve il permesso (Android).
  if (new URLSearchParams(location.search).get('motion') === '1') {
    localStorage.setItem(MOTION_KEY, '1');
    history.replaceState(null, '', location.pathname);
  }
  if (window.isSecureContext && M.wanted && 'DeviceMotionEvent' in window &&
      typeof DeviceMotionEvent.requestPermission !== 'function') {
    setTimeout(() => M.start().catch(() => {}), 0);
  }
  // Il telefono dice dov'è l'https dopo il collegamento: chi aspetta può aggiornare i pulsanti.
  return M;
})();
