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
  // Controller "esterni" (scelti nel ⚙ del telefono): giocatori a parte, pad 1..3. Stesso formato + ts.
  const xpads = [null, null, null, null];

  function padObject(p, index) {
    p = p || vpad;
    index = index || 0;
    return {
      // Nome usato da Chrome per i pad Xbox: i motori di gioco che scelgono la mappatura dal nome
      // lo riconoscono come controller "standard" (levetta destra = assi 2 e 3). Gli esterni hanno un
      // nome loro, così una pagina sa che sono giocatori in più (non chi ha il telefono).
      id: index ? "Controller esterno " + index + " (STANDARD GAMEPAD)" : "Xbox 360 Controller (XInput STANDARD GAMEPAD)",
      index: index,
      connected: true,
      mapping: "standard",
      timestamp: index ? p.ts : vpadTs,
      axes: p.a.slice(0, 4),
      buttons: p.b.map((v) => ({ pressed: v > 0.5, touched: v > 0.05, value: v })),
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

  function announce(type, pad) {
    try {
      const ev = new pageWin.Event(type);
      pageWin.Object.defineProperty(ev, "gamepad", cloneInto({ value: pad || padObject(), enumerable: true }, pageWin));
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
        if (vpad || xpads.some(Boolean)) {
          const list = [vpad ? padObject() : null];
          for (let i = 1; i < 4; i++) list.push(xpads[i] ? padObject(xpads[i], i) : null);
          return cloneInto(list, pageWin);
        }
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

  // --- Blocco del mouse (Pointer Lock) ---
  // GeckoView su Android non blocca il mouse, e comunque il nostro cursore è simulato: lo facciamo noi.
  // La pagina chiede il blocco, l'app nasconde il cursore e ci manda gli spostamenti relativi, che
  // diventano mousemove/pointermove con movementX/Y sull'elemento bloccato (come su un PC).
  let lockEl = null; // elemento bloccato
  let lockX = 0; // punto fisso di clientX/Y mentre il mouse è bloccato (centro dell'elemento)
  let lockY = 0;
  let lockButtons = 0;
  const BUTTON_BITS = [1, 4, 2]; // tasto JS (0 sinistro, 1 centrale, 2 destro) → bit di "buttons"

  function fireDoc(type) {
    try {
      pageWin.document.dispatchEvent(new pageWin.Event(type));
    } catch (e) {}
  }

  function setLock(el) {
    const changed = !!lockEl !== !!el || (el && el !== lockEl);
    lockEl = el;
    lockButtons = 0;
    if (el) {
      try {
        const r = el.getBoundingClientRect();
        lockX = r.left + r.width / 2;
        lockY = r.top + r.height / 2;
      } catch (e) {}
    }
    if (changed) fireDoc("pointerlockchange");
  }

  try {
    exportFunction(
      function () {
        if (!port) {
          fireDoc("pointerlockerror");
          return pageWin.Promise.reject(new pageWin.Error("Pointer lock non disponibile"));
        }
        setLock(this);
        try {
          port.postMessage({ pointerLock: true });
        } catch (e) {}
        return pageWin.Promise.resolve();
      },
      pageWin.Element.prototype,
      { defineAs: "requestPointerLock" }
    );
    exportFunction(
      function () {
        if (!lockEl) return;
        setLock(null);
        try {
          port && port.postMessage({ pointerLock: false });
        } catch (e) {}
      },
      pageWin.Document.prototype,
      { defineAs: "exitPointerLock" }
    );
    const desc = new pageWin.Object();
    desc.get = exportFunction(function () {
      return lockEl;
    }, pageWin);
    desc.configurable = true;
    desc.enumerable = true;
    pageWin.Object.defineProperty(pageWin.Document.prototype, "pointerLockElement", desc);
  } catch (e) {}

  function lockedEvent(type, extra, pointer) {
    if (!lockEl) return;
    const init = {
      bubbles: true,
      cancelable: true,
      composed: true,
      clientX: lockX,
      clientY: lockY,
      screenX: lockX,
      screenY: lockY,
      button: 0,
      buttons: lockButtons,
    };
    Object.assign(init, extra);
    if (pointer) {
      init.pointerId = 1;
      init.pointerType = "mouse";
      init.isPrimary = true;
    }
    try {
      const Ctor = pointer ? pageWin.PointerEvent : type === "wheel" ? pageWin.WheelEvent : pageWin.MouseEvent;
      const ev = new Ctor(type, cloneInto(init, pageWin));
      // Se il costruttore ignora movementX/Y li impostiamo a mano (i giochi leggono solo quelli).
      if ("movementX" in extra && ev.movementX !== extra.movementX) {
        pageWin.Object.defineProperty(ev, "movementX", cloneInto({ value: extra.movementX }, pageWin));
        pageWin.Object.defineProperty(ev, "movementY", cloneInto({ value: extra.movementY }, pageWin));
      }
      lockEl.dispatchEvent(ev);
    } catch (e) {}
  }

  function lockedMove(dx, dy) {
    const m = { movementX: dx, movementY: dy };
    lockedEvent("pointermove", m, true);
    lockedEvent("mousemove", m, false);
  }

  function lockedButton(b, down) {
    const bit = BUTTON_BITS[b] || 0;
    if (down) lockButtons |= bit;
    else lockButtons &= ~bit;
    lockedEvent(down ? "pointerdown" : "pointerup", { button: b }, true);
    lockedEvent(down ? "mousedown" : "mouseup", { button: b }, false);
    if (!down && b === 0) lockedEvent("click", { button: 0 }, false);
  }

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
      // Controller esterno i (1..3): stato, oppure off = scollegato.
      if (msg && msg.gpx && msg.gpx.i >= 1 && msg.gpx.i <= 3) {
        const i = msg.gpx.i;
        if (msg.gpx.off) {
          if (xpads[i]) {
            const gone = padObject(xpads[i], i);
            xpads[i] = null;
            announce("gamepaddisconnected", gone);
          }
        } else {
          const isNew = !xpads[i];
          xpads[i] = { b: msg.gpx.b, a: msg.gpx.a, ts: performance.now() };
          if (isNew) announce("gamepadconnected", padObject(xpads[i], i));
        }
      }
      // Mouse bloccato: spostamenti, tasti e rotella dall'app; "unlock" = Esc, cambio finestra…
      if (msg && lockEl) {
        if (msg.pm) lockedMove(msg.pm[0], msg.pm[1]);
        if (typeof msg.pb === "number") lockedButton(msg.pb, !!msg.down);
        if (msg.pw) lockedEvent("wheel", { deltaX: msg.pw[0], deltaY: msg.pw[1], deltaMode: 0 }, false);
        if (msg.unlock) setLock(null);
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
      // Nessuna plancia su cui vedere la pagina (monitor, auto, browser web, telefono): si ferma
      // tutto quello che suona nel riquadro, non solo il video principale.
      if (msg && msg.pauseAll) {
        document.querySelectorAll("video, audio").forEach((m) => {
          if (!m.paused) m.pause();
        });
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
