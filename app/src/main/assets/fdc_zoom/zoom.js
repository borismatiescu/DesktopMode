// Zoom della pagina: l'app manda il livello (1 = 100%) e lo applichiamo con CSS "zoom".
// Gira anche nei riquadri (iframe) per il controller virtuale: zoom e icona solo nella pagina principale.
(function () {
  let zoom = 1;
  const isTop = window.top === window;

  function apply() {
    if (!isTop) return;
    const el = document.documentElement;
    if (!el) return;
    if (zoom === 1) {
      el.style.removeProperty("zoom");
    } else {
      el.style.setProperty("zoom", String(zoom), "important");
    }
  }

  // Video/audio da comandare: quello che suona, altrimenti il più grande visibile.
  function pickMedia() {
    const media = Array.from(document.querySelectorAll("video, audio"));
    let m = media.find((v) => !v.paused && !v.ended);
    if (!m) {
      let best = 0;
      for (const v of media) {
        const r = v.getBoundingClientRect();
        const area = r.width * r.height;
        if (area > best || (!m && v.tagName === "AUDIO")) {
          best = area;
          m = v;
        }
      }
    }
    return m;
  }

  let port = null;

  // Icona del sito (per schede, preferiti, cronologia): quella dichiarata, altrimenti /favicon.ico.
  function sendIcon() {
    if (!port || !isTop || !location.protocol.startsWith("http")) return;
    const link = document.querySelector(
      'link[rel~="icon"][href], link[rel="shortcut icon"][href], link[rel="apple-touch-icon"][href]'
    );
    const href = link && !link.href.endsWith(".svg") ? link.href : location.origin + "/favicon.ico";
    try {
      port.postMessage({ icon: href });
    } catch (e) {}
  }

  // --- Controller virtuale (Gamepad API) ---
  // L'app manda lo stato del pad (telefono o controller vero): la pagina lo vede come un controller
  // Xbox "standard" collegato. Finché l'app non manda niente, la pagina vede i controller veri.
  const pageWin = window.wrappedJSObject;
  let vpad = null; // { b: [17 valori 0..1], a: [4 assi -1..1] }
  let vpadTs = 0;
  let announced = false;
  let polled = false;

  function padObject() {
    return {
      // Nome usato da Chrome per i pad Xbox: i motori di gioco che scelgono la mappatura dal nome
      // lo riconoscono come controller "standard" (levetta destra = assi 2 e 3).
      id: "Xbox 360 Controller (XInput STANDARD GAMEPAD)",
      index: 0,
      connected: true,
      mapping: "standard",
      timestamp: vpadTs,
      axes: vpad.a.slice(0, 4),
      buttons: vpad.b.map((v) => ({ pressed: v > 0.5, touched: v > 0.05, value: v })),
      hapticActuators: [],
    };
  }

  function tellPolled() {
    if (polled) return;
    polled = true;
    try {
      port && port.postMessage({ gamepadPolled: true });
    } catch (e) {}
  }

  function announce(type) {
    try {
      const ev = new pageWin.Event(type);
      pageWin.Object.defineProperty(ev, "gamepad", cloneInto({ value: padObject(), enumerable: true }, pageWin));
      pageWin.dispatchEvent(ev);
    } catch (e) {}
  }

  try {
    const nav = pageWin.navigator;
    const original = nav.getGamepads;
    exportFunction(
      function () {
        // La pagina cerca un controller: l'app può passare il pad in modalità controller.
        tellPolled();
        if (vpad) return cloneInto([padObject(), null, null, null], pageWin);
        try {
          return original.call(nav);
        } catch (e) {
          return cloneInto([], pageWin);
        }
      },
      nav,
      { defineAs: "getGamepads" }
    );
    // (I giochi che aspettano solo l'evento "gamepadconnected" senza mai chiedere i controller:
    // modalità "Controller" forzata dal menu del pad.)
  } catch (e) {}

  try {
    port = browser.runtime.connectNative("fdcZoom");
    port.onMessage.addListener((msg) => {
      if (msg && typeof msg.zoom === "number") {
        zoom = msg.zoom;
        apply();
      }
      // Stato del controller virtuale (null = scollegato).
      if (msg && "gp" in msg) {
        if (msg.gp) {
          vpad = msg.gp;
          vpadTs = performance.now();
          if (!announced) {
            announced = true;
            announce("gamepadconnected");
          }
        } else if (vpad) {
          announce("gamepaddisconnected");
          vpad = null;
          announced = false;
        }
      }
      // Comandi del video (play/pausa, salti, volume): valgono in ogni riquadro, anche nei player
      // incorporati (iframe). L'app li manda solo al riquadro che ha il video; se non lo sa ancora
      // li manda a tutti e risponde solo chi un video ce l'ha.
      // Tasto X del controller: play/pausa del video (quello che suona, altrimenti il più grande visibile).
      if (msg && msg.playPause) {
        const m = pickMedia();
        if (m) {
          if (m.paused) m.play().catch(() => {});
          else m.pause();
        }
      }
      // Tasti multimediali del telefono: indietro/avanti di qualche secondo.
      if (msg && typeof msg.seek === "number") {
        const m = pickMedia();
        if (m && isFinite(m.currentTime)) {
          let t = m.currentTime + msg.seek;
          if (isFinite(m.duration)) t = Math.min(t, m.duration);
          m.currentTime = Math.max(0, t);
        }
      }
      // Menu volume del telefono: volume del video della pagina (0..1, 0 = muto).
      if (msg && typeof msg.volume === "number") {
        const m = pickMedia();
        if (m) {
          const v = Math.max(0, Math.min(1, msg.volume));
          m.muted = v === 0;
          if (v > 0) m.volume = v;
        }
      }
      // Barra di avanzamento del telefono / notifica: salto a un punto preciso (secondi).
      if (msg && typeof msg.seekTo === "number") {
        const m = pickMedia();
        if (m && isFinite(m.duration)) m.currentTime = Math.max(0, Math.min(msg.seekTo, m.duration));
        sendMedia(true);
      }
      if (!isTop) return;
      // Si scrive nella barra indirizzi: il campo della pagina perde il focus.
      if (msg && msg.blur) {
        const el = document.activeElement;
        if (el && el !== document.body && typeof el.blur === "function") el.blur();
      }
    });
  } catch (e) {
    // Senza collegamento con l'app la pagina resta al 100%.
  }

  // Stato del video/audio per la barra di avanzamento del telefono e la notifica: si manda
  // a ogni play/pausa/salto e, mentre suona, al massimo ogni 2 secondi.
  // Lo manda ogni riquadro che ha un video (anche un iframe incorporato, es. Vimeo o JW Player);
  // l'app mostra quello che suona. Un riquadro senza video non manda niente.
  let lastMedia = "";
  let lastMediaAt = 0;
  let sentAny = false;
  function sendMedia(force) {
    if (!port) return;
    const m = pickMedia();
    if (!m && !sentAny) return;
    const state = m
      ? {
          playing: !m.paused && !m.ended,
          pos: isFinite(m.currentTime) ? m.currentTime : 0,
          dur: isFinite(m.duration) ? m.duration : 0,
          // In un iframe il titolo è quello del player: l'app usa quello della scheda.
          title: isTop ? document.title || location.hostname : "",
          vol: m.muted ? 0 : m.volume,
          top: isTop,
        }
      : null;
    const key = state
      ? state.playing + "|" + Math.round(state.dur) + "|" + state.title + "|" + state.vol.toFixed(2)
      : "none";
    const now = performance.now();
    if (!force && key === lastMedia && now - lastMediaAt < 2000) return;
    if (!force && key === lastMedia && !(state && state.playing)) return;
    lastMedia = key;
    lastMediaAt = now;
    sentAny = state !== null;
    try {
      port.postMessage({ media: state });
    } catch (e) {}
  }
  for (const ev of ["play", "pause", "ended", "seeked", "durationchange", "emptied", "volumechange"]) {
    document.addEventListener(ev, () => sendMedia(true), true);
  }
  document.addEventListener("timeupdate", () => sendMedia(false), true);

  document.addEventListener("DOMContentLoaded", () => {
    apply();
    sendIcon();
  });
})();
