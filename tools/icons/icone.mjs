// Generatore delle icone delle app interne.
// Una sola definizione dei simboli (griglia 24x24, a livelli) e più "stili" che la vestono:
//   node tools/icons/icone.mjs anteprima      -> build/icone-anteprima.html (tutti gli stili a confronto)
//   node tools/icons/icone.mjs xml            -> i VectorDrawable ic_app_*.xml nello stile in uso (Vetro)
//   node tools/icons/icone.mjs kotlin         -> ui/GlassGlyphs.kt, i simboli per le icone di vetro vero
//   node tools/icons/icone.mjs liquido        -> build/icone-liquido.html (le tre varianti di vetro)
// Cambiando un simbolo rilanciare sia "xml" sia "kotlin".
// Perché un generatore: le icone sono 14 e ogni stile cambia colori, piastra e ombre di tutte;
// a mano i VectorDrawable divergerebbero subito.
import { writeFileSync, mkdirSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..')

// ---------- forme ----------
const n = (v) => +v.toFixed(2)
const rr = (x, y, w, h, r) =>
  `M${n(x + r)},${n(y)}h${n(w - 2 * r)}a${r},${r} 0 0 1 ${r},${r}v${n(h - 2 * r)}a${r},${r} 0 0 1 -${r},${r}` +
  `h-${n(w - 2 * r)}a${r},${r} 0 0 1 -${r},-${r}v-${n(h - 2 * r)}a${r},${r} 0 0 1 ${r},-${r}z`
const circle = (cx, cy, r) => `M${n(cx - r)},${n(cy)}a${r},${r} 0 1 0 ${n(2 * r)},0a${r},${r} 0 1 0 -${n(2 * r)},0z`
function gear(cx, cy, ro, ri, teeth) {
  const pts = []
  const step = (Math.PI * 2) / teeth, w = step * 0.2, g = step * 0.1
  for (let i = 0; i < teeth; i++) {
    const a = i * step
    for (const [r, t] of [[ri, a - w - g], [ro, a - w], [ro, a + w], [ri, a + w + g]])
      pts.push(`${n(cx + r * Math.cos(t))},${n(cy + r * Math.sin(t))}`)
  }
  return `M${pts.join('L')}z`
}

// FireBrowser: globo bianco (cerchio + meridiani) e solo il quarto in alto a destra arancione,
// fatto a fiamma: due lingue escono dal bordo verso l'alto e due rientrano verso il centro.
// Coordinate polari attorno al centro del globo (gradi: -90 = in alto, 0 = a destra).
function fireQuarter() {
  const P = (deg, rho) => { const a = (deg * Math.PI) / 180; return `${n(12 + rho * Math.cos(a))},${n(12 + rho * Math.sin(a))}` }
  const arc = (to) => `A9,9 0 0 1 ${P(to, 9)}`
  // Lingua sul bordo tra th0 e th1, alta h oltre il cerchio, con la punta che pende verso l'alto.
  const tongue = (th0, th1, h) => `C${P(th0 + 2, 9 + h * 0.45)} ${P(th0, 9 + h * 0.85)} ${P(th0 - 3, 9 + h)}` +
    `C${P(th0 + (th1 - th0) * 0.35, 9 + h * 0.8)} ${P(th1 - 4, 9.3)} ${P(th1, 9)}`
  // Bordo interno: dal fianco destro risale alla cima con due lingue verso il centro.
  const inner = `C${P(-4, 7)} ${P(-10, 5)} ${P(-20, 3.4)}C${P(-23, 5)} ${P(-27, 5.9)} ${P(-34, 6.1)}` +
    `C${P(-42, 4.4)} ${P(-50, 3)} ${P(-60, 2.2)}C${P(-63, 4.4)} ${P(-67, 5.9)} ${P(-73, 6.3)}C${P(-80, 6.7)} ${P(-86, 7.9)} ${P(-90, 9)}z`
  return `M${P(-90, 9)}${arc(-74)}${tongue(-74, -54, 2.4)}${arc(-44)}${tongue(-44, -24, 2)}${arc(0)}${inner}`
}

// ---------- simboli ----------
// Livelli, disegnati in quest'ordine: s (secondario), m (principale), t (secondario sopra m),
// d (dettaglio pieno), dl (dettaglio a tratto). ml = tratto col colore principale.
export const APPS = [
  { id: 'firebrowser', label: 'FireBrowser', c: ['#FF9A4D', '#E8384F'],
    m: [fireQuarter()],
    dl: [circle(12, 12, 9), 'M3,12h18 M12,3c2.5,2.5 3.6,5.6 3.6,9s-1.1,6.5 -3.6,9c-2.5,-2.5 -3.6,-5.6 -3.6,-9s1.1,-6.5 3.6,-9z'] },
  { id: 'files', label: 'File', c: ['#FFD166', '#F0960E'],
    s: ['M2.5,6.5a2,2 0 0 1 2,-2h4.6l2,2h8.4a2,2 0 0 1 2,2v9a2,2 0 0 1 -2,2h-15a2,2 0 0 1 -2,-2z'],
    m: [rr(2.5, 9, 19, 10.5, 2)] },
  { id: 'notes', label: 'Blocco note', c: ['#86E3A8', '#1F9D62'],
    m: [rr(5, 3, 14, 18, 2.2)],
    dl: ['M8.5,8.5h7 M8.5,12h7 M8.5,15.5h4'] },
  { id: 'tondino', label: 'Tondino', c: ['#FDE68A', '#F59E0B'],
    m: [circle(12, 12, 9)],
    d: [circle(9.2, 10, 1.3), circle(14.8, 10, 1.3)],
    dl: ['M8.6,14a4.2,4.2 0 0 0 6.8,0'] },
  { id: 'kart', label: 'Curva', c: ['#FDBA74', '#C2410C'],
    s: [rr(2.5, 13.5, 4, 7.5, 1.2), rr(17.5, 13.5, 4, 7.5, 1.2)],
    m: [rr(5.5, 12, 13, 7, 1.6), rr(3.5, 9.4, 17, 2, 0.8), circle(12, 5.6, 3.4)],
    d: [rr(8.9, 4.6, 6.2, 1.4, 0.6)] },
  { id: 'settings', label: 'Impostazioni', c: ['#9FB0C6', '#4B5A70'],
    m: [gear(12, 12, 9.5, 7.2, 8)],
    d: [circle(12, 12, 3)] },
  { id: 'tasks', label: 'Attività', c: ['#6EE7D8', '#0F9488'],
    m: [rr(3, 4, 18, 16, 2.5)],
    dl: ['M6,12.5h3l1.8,-4 2.8,7.5 1.8,-3.5h2.6'] },
  { id: 'terminal', label: 'Terminale', c: ['#8B95A7', '#2B3240'],
    m: [rr(3, 4, 18, 16, 2.5)],
    dl: ['M7,9.5l3,2.5 -3,2.5 M12.5,15h4.5'] },
  { id: 'photos', label: 'Foto', c: ['#F49AD8', '#8B5CF6'],
    m: [rr(3, 4.5, 18, 15, 2.5)],
    d: ['M5.5,17l4,-5 3.3,3.8 2.4,-2.4 3.3,3.6z', circle(15.5, 9, 1.8)] },
  { id: 'player', label: 'Lettore', c: ['#FF7B7B', '#C92A5A'],
    m: [circle(12, 12, 9)],
    d: ['M10,8.2L16,12 10,15.8z'] },
  { id: 'installer', label: 'Installa app', c: ['#7CB6FF', '#2563EB'],
    s: ['M3,14.5h4.5l1.2,2.2h6.6l1.2,-2.2H21v4.5a2,2 0 0 1 -2,2H5a2,2 0 0 1 -2,-2z'],
    m: ['M10.2,3h3.6v7h3.7L12,15.4 6.5,10h3.7z'] },
  { id: 'miniapp', label: 'Mini-app', c: ['#7AE6F5', '#0E88A8'],
    s: [rr(13, 13, 7.5, 7.5, 2)],
    m: [rr(3.5, 3.5, 7.5, 7.5, 2), rr(13, 3.5, 7.5, 7.5, 2), rr(3.5, 13, 7.5, 7.5, 2)],
    dl: ['M16.75,14.9v4.2 M14.65,17h4.2'] },
  { id: 'pdf', label: 'PDF', c: ['#FF8A65', '#D9363E'],
    m: ['M7,2.5h7.5l5,5V19.5a2,2 0 0 1 -2,2H7a2,2 0 0 1 -2,-2V4.5a2,2 0 0 1 2,-2z'],
    t: ['M14.5,2.5v3a2,2 0 0 0 2,2h3z'],
    d: [rr(3, 11.5, 12.5, 5.5, 1.2)] },
  { id: 'archive', label: 'Archivio', c: ['#D9AD7C', '#8A5A2B'],
    s: [rr(3, 4, 18, 4.8, 1.5)],
    m: [rr(4, 8, 16, 12.5, 2)],
    d: [rr(9.5, 11, 5, 2.2, 1.1)] },
  // Scintilla grande + piccola: il simbolo dell'AI (come nell'anteprima approvata).
  { id: 'assistant', label: 'Assistente', c: ['#C4A1FF', '#5B5BF0'],
    s: ['M18.5,14.5l1,2.5 2.5,1 -2.5,1 -1,2.5 -1,-2.5 -2.5,-1 2.5,-1z'],
    m: ['M10.5,2.5l2.2,6.3 6.3,2.2 -6.3,2.2 -2.2,6.3 -2.2,-6.3 -6.3,-2.2 6.3,-2.2z'] },
]

// ---------- colori ----------
const hex = (h) => [1, 3, 5].map((i) => parseInt(h.slice(i, i + 2), 16))
const toHex = (a) => '#' + a.map((v) => Math.round(Math.max(0, Math.min(255, v))).toString(16).padStart(2, '0')).join('').toUpperCase()
const mix = (a, b, t) => toHex(hex(a).map((v, i) => v + (hex(b)[i] - v) * t))

// ---------- disegno (SVG; lo stile sceglie colori e piastra) ----------
// Un colore è una stringa "#RRGGBB", { c, a } (con trasparenza) o { grad: [da, a], x1, y1, x2, y2 }.
let gid = 0
function paint(col, defs) {
  if (typeof col === 'string') return { v: col, a: 1 }
  if (col.grad) {
    const id = `g${gid++}`
    const [x1, y1, x2, y2] = col.xy ?? [3, 3, 21, 21]
    defs.push(`<linearGradient id="${id}" gradientUnits="userSpaceOnUse" x1="${x1}" y1="${y1}" x2="${x2}" y2="${y2}">` +
      `<stop offset="0" stop-color="${col.grad[0]}"/><stop offset="1" stop-color="${col.grad[1]}"/></linearGradient>`)
    return { v: `url(#${id})`, a: col.a ?? 1 }
  }
  return { v: col.c, a: col.a }
}
// Uscita: 'svg' (anteprima) o 'xml' (VectorDrawable). Le forme di Vetro passano tutte da qui,
// così anteprima e icone dell'app non possono divergere.
let OUT = 'svg'
function vdPath(d, col, w) {
  const kind = w ? 'stroke' : 'fill'
  const a = []
  let child = ''
  if (typeof col === 'string') a.push(`android:${kind}Color="${col}"`)
  else if (col.grad) {
    const [x1, y1, x2, y2] = col.xy ?? [3, 3, 21, 21]
    child = `\n        <aapt:attr name="android:${kind}Color">\n            <gradient android:type="linear" android:startX="${x1}" android:startY="${y1}" android:endX="${x2}" android:endY="${y2}"\n                android:startColor="${col.grad[0]}" android:endColor="${col.grad[1]}" />\n        </aapt:attr>\n    `
    if (col.a != null && col.a < 1) a.push(`android:${kind}Alpha="${col.a}"`)
  } else {
    a.push(`android:${kind}Color="${col.c}"`)
    if (col.a < 1) a.push(`android:${kind}Alpha="${col.a}"`)
  }
  if (w) a.push(`android:strokeWidth="${w}"`, 'android:strokeLineCap="round"', 'android:strokeLineJoin="round"')
  a.push(`android:pathData="${d}"`)
  return child ? `<path ${a.join(' ')}>${child}</path>` : `<path ${a.join(' ')} />`
}
function fillP(d, col, defs, extra = '') {
  if (OUT === 'xml') return vdPath(d, col, 0)
  const p = paint(col, defs)
  return `<path d="${d}" fill="${p.v}" fill-opacity="${p.a}" ${extra}/>`
}
function strokeP(d, col, w, defs) {
  if (OUT === 'xml') return vdPath(d, col, w)
  const p = paint(col, defs)
  return `<path d="${d}" fill="none" stroke="${p.v}" stroke-opacity="${p.a}" stroke-width="${w}" stroke-linecap="round" stroke-linejoin="round"/>`
}
/** Simbolo coi colori dati per livello; mode 'stroke' = solo contorni (Neon). */
function glyph(app, col, defs, mode = 'fill') {
  const out = []
  const L = (k) => app[k] ?? []
  if (mode === 'stroke') {
    for (const k of ['s', 'm', 't']) for (const d of L(k)) {
      out.push(strokeP(d, { c: col.glow, a: 0.22 }, 3.2, defs))
      out.push(fillP(d, { c: col.glow, a: 0.1 }, defs))
      out.push(strokeP(d, col.line, 1.3, defs))
    }
  } else {
    for (const d of L('s')) out.push(fillP(d, col.s, defs))
    for (const d of L('m')) out.push(fillP(d, col.m, defs))
    for (const d of L('t')) out.push(fillP(d, col.t ?? col.s, defs))
  }
  for (const d of L('d')) out.push(fillP(d, col.d, defs))
  for (const d of L('dl')) out.push(strokeP(d, col.d, 1.7, defs))
  return out.join('')
}
const SQUIRCLE = 'M15,3H33A12,12 0 0 1 45,15V33A12,12 0 0 1 33,45H15A12,12 0 0 1 3,33V15A12,12 0 0 1 15,3Z'
const ON_PLATE = 'translate(10.2 10.2) scale(1.15)'
function tf(t, s) {
  if (OUT !== 'xml') return `<g transform="${t}">${s}</g>`
  const [, tx, ty, sc] = t.match(/translate\(([\d.]+) ([\d.]+)\) scale\(([\d.]+)\)/)
  return `<group android:translateX="${tx}" android:translateY="${ty}" android:scaleX="${sc}" android:scaleY="${sc}">${s}</group>`
}

export const STYLES = [
  {
    key: 'vetro', name: 'Vetro',
    desc: 'Piastra scura semitrasparente come la barra a vetro, bordo sottile del colore dell\'app e simbolo pieno sfumato. Discreto, si sposa col tema scuro.',
    draw(app, defs) {
      const [c1, c2] = app.c
      return fillP(SQUIRCLE, { grad: ['#3A3E4A', '#1A1C22'], xy: [3, 3, 3, 45], a: 0.92 }, defs) +
        strokeP('M15,3.6H33A11.4,11.4 0 0 1 44.4,15V33A11.4,11.4 0 0 1 33,44.4H15A11.4,11.4 0 0 1 3.6,33V15A11.4,11.4 0 0 1 15,3.6Z', { c: c1, a: 0.55 }, 1.2, defs) +
        fillP('M15,3.6H33A11.4,11.4 0 0 1 44.4,15V20C34,23 14,23 3.6,20V15A11.4,11.4 0 0 1 15,3.6Z', { c: '#FFFFFF', a: 0.05 }, defs) +
        tf(ON_PLATE, glyph(app, { s: { c: c1, a: 0.5 }, m: { grad: [mix(c1, '#FFFFFF', 0.15), mix(c1, c2, 0.55)] }, t: mix(c1, '#FFFFFF', 0.45), d: '#FFFFFF' }, defs))
    },
  },
  {
    key: 'pieno', name: 'Pieno lucido',
    desc: 'Piastra sfumata più ricca con riflesso in alto, simbolo bianco pieno in due toni con ombra morbida e dettagli nel colore dell\'app. Stile "macOS".',
    draw(app, defs) {
      const [c1, c2] = app.c
      const shadow = glyph(app, { s: { c: '#000000', a: 0.16 }, m: { c: '#000000', a: 0.16 }, t: { c: '#000000', a: 0 }, d: { c: '#000000', a: 0 } }, defs)
      return fillP(SQUIRCLE, { grad: [mix(c1, '#FFFFFF', 0.1), mix(c2, '#000000', 0.12)], xy: [3, 3, 45, 45] }, defs) +
        fillP('M15,3H33A12,12 0 0 1 45,15V19C35,24 13,24 3,19V15A12,12 0 0 1 15,3Z', { c: '#FFFFFF', a: 0.16 }, defs) +
        tf('translate(10.2 11.2) scale(1.15)', shadow) +
        tf(ON_PLATE, glyph(app, { s: { c: '#FFFFFF', a: 0.62 }, m: '#FFFFFF', t: { c: '#FFFFFF', a: 0.7 }, d: mix(c2, '#000000', 0.05) }, defs))
    },
  },
  {
    key: 'fluent', name: 'Fluent (senza piastra)',
    desc: 'Niente quadrato dietro: l\'oggetto stesso è l\'icona, grande, sfumato e a due toni, come le icone di Windows 11. Il più "da PC".',
    draw(app, defs) {
      const [c1, c2] = app.c
      return tf('translate(2.4 2.4) scale(1.8)', glyph(app, {
        s: mix(c1, '#FFFFFF', 0.4), m: { grad: [mix(c1, '#FFFFFF', 0.1), c2] }, t: mix(c1, '#FFFFFF', 0.55), d: '#FFFFFF',
      }, defs))
    },
  },
  {
    key: 'neon', name: 'Neon',
    desc: 'Piastra quasi nera con bordo luminoso e simbolo a contorno brillante con alone. D\'effetto sugli sfondi scuri, più "gaming".',
    draw(app, defs) {
      const [c1] = app.c
      const glow = mix(c1, '#FFFFFF', 0.2)
      return fillP(SQUIRCLE, '#121318', defs) +
        `<path d="${SQUIRCLE}" fill="none" stroke="${glow}" stroke-opacity="0.25" stroke-width="3"/>` +
        `<path d="M15,4H33A11,11 0 0 1 44,15V33A11,11 0 0 1 33,44H15A11,11 0 0 1 4,33V15A11,11 0 0 1 15,4Z" fill="none" stroke="${glow}" stroke-width="1.1"/>` +
        tf(ON_PLATE, glyph(app, { glow, line: glow, d: glow }, defs, 'stroke'))
    },
  },
  {
    key: 'tonale', name: 'Tonale (cerchio)',
    desc: 'Cerchio pastello e simbolo pieno nella tinta scura dello stesso colore, come le icone a tema di Android (Material You). Morbido e ordinato.',
    draw(app, defs) {
      const [c1, c2] = app.c
      const tint = mix(c1, '#FFFFFF', 0.68)
      const ink = mix(c2, '#000000', 0.25)
      return fillP(circle(24, 24, 21.5), tint, defs) +
        tf(ON_PLATE, glyph(app, { s: mix(ink, tint, 0.55), m: ink, t: mix(ink, tint, 0.4), d: tint }, defs))
    },
  },
  {
    key: 'rilievo', name: 'Rilievo 3D',
    desc: 'Piastra sfumata con spessore sotto (sembra un tasto), filo di luce sul bordo alto e simbolo bianco con ombra netta. Allegro e tattile.',
    draw(app, defs) {
      const [c1, c2] = app.c
      const shadow = glyph(app, { s: { c: '#000000', a: 0.22 }, m: { c: '#000000', a: 0.22 }, t: { c: '#000000', a: 0 }, d: { c: '#000000', a: 0 } }, defs)
      return fillP('M15,5.5H33A12,12 0 0 1 45,17.5V34A12,12 0 0 1 33,46H15A12,12 0 0 1 3,34V17.5A12,12 0 0 1 15,5.5Z', mix(c2, '#000000', 0.35), defs) +
        fillP('M15,2H33A12,12 0 0 1 45,14V31A12,12 0 0 1 33,43H15A12,12 0 0 1 3,31V14A12,12 0 0 1 15,2Z', { grad: [c1, c2], xy: [24, 2, 24, 43] }, defs) +
        `<path d="M5,12.5A10.5,10.5 0 0 1 15,3.2H33A10.5,10.5 0 0 1 43,12.5" fill="none" stroke="#FFFFFF" stroke-opacity="0.45" stroke-width="1" stroke-linecap="round"/>` +
        tf('translate(10.9 10.4) scale(1.15)', shadow) +
        tf('translate(10.2 9.2) scale(1.15)', glyph(app, { s: { c: '#FFFFFF', a: 0.62 }, m: '#FFFFFF', t: { c: '#FFFFFF', a: 0.7 }, d: c2 }, defs))
    },
  },
]

export function svg(app, style, size) {
  const defs = []
  const body = style.draw(app, defs)
  return `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}" viewBox="0 0 48 48"><defs>${defs.join('')}</defs>${body}</svg>`
}

// ---------- anteprima ----------
function preview() {
  const sections = STYLES.map((st, i) => {
    const grid = APPS.map((a) => `<div class="ic">${svg(a, st, 52)}<span>${a.label}</span></div>`).join('')
    const bar = ['firebrowser', 'files', 'photos', 'player', 'installer', 'pdf', 'terminal']
      .map((id) => `<div class="tb${id === 'photos' ? ' on' : ''}">${svg(APPS.find((a) => a.id === id), st, 26)}</div>`).join('')
    const title = `<div class="title">${svg(APPS.find((a) => a.id === 'player'), st, 18)}<span>Lettore — vacanze.mp4</span><b>— ▢ ✕</b></div>`
    return `<section><h2>${i + 1}. ${st.name}</h2><p>${st.desc}</p>
      <div class="desk"><div class="grid">${grid}</div>${title}
      <div class="bar"><div class="start">⊞</div>${bar}<div class="tray">12:34</div></div></div>
      <div class="big">${['firebrowser', 'files', 'photos', 'installer'].map((id) => svg(APPS.find((a) => a.id === id), st, 110)).join('')}</div></section>`
  }).join('\n')
  return `<!doctype html><meta charset="utf-8"><title>Icone DesktopMode – proposte</title><style>
  body{margin:0;background:#0d0e12;color:#E8EAEE;font:15px system-ui,Segoe UI,sans-serif;padding:24px 40px}
  h1{font-weight:600} h2{margin:36px 0 4px;font-weight:600} p{color:#A3A8B3;margin:0 0 12px;max-width:900px}
  .desk{position:relative;border-radius:12px;overflow:hidden;padding:20px 20px 100px;
    background:radial-gradient(circle at 20% 20%,#3b2c6b 0,transparent 45%),radial-gradient(circle at 80% 70%,#0e5a6b 0,transparent 50%),#14161d}
  .grid{display:grid;grid-template-columns:repeat(7,92px);gap:14px 6px}
  .ic{display:flex;flex-direction:column;align-items:center;gap:6px;font-size:12px;text-shadow:0 1px 2px #000}
  .bar{position:absolute;left:0;right:0;bottom:0;height:44px;background:#101116e6;display:flex;align-items:center;gap:4px;padding:0 10px;backdrop-filter:blur(10px)}
  .start{width:36px;text-align:center;font-size:20px;color:#9cc4ff} .tb{width:40px;height:36px;display:flex;align-items:center;justify-content:center;border-radius:6px}
  .tb.on{background:#ffffff14;box-shadow:inset 0 -2px 0 #7CB6FF} .tray{margin-left:auto;color:#A3A8B3;font-size:13px}
  .title{position:absolute;right:24px;bottom:54px;width:360px;height:30px;background:#24262D;border-radius:8px 8px 0 0;display:flex;align-items:center;gap:8px;padding:0 10px;font-size:13px}
  .title b{margin-left:auto;font-weight:400;color:#A3A8B3;letter-spacing:6px}
  .big{display:flex;gap:28px;margin:16px 0 0;padding:16px;background:#1D1F25;border-radius:12px;width:max-content}
  </style><h1>Icone delle app interne – 6 proposte</h1>
  <p>Ogni stile mostra il desktop (52 px, come sul monitor), la barra sotto (26 px), la barra del titolo di una finestra (18 px) e quattro icone ingrandite. I simboli sono gli stessi in tutti gli stili: si possono anche cambiare singolarmente.</p>
  ${sections}`
}

// ---------- anteprima "vetro liquido" ----------
// La piastra qui NON è nel disegno: è un riquadro con backdrop-filter (sfoca ciò che c'è dietro),
// come farebbe l'app disegnandola in Compose sopra lo sfondo. Il disegno dà solo il simbolo.
const LIQUID = [
  {
    key: 'limpido', name: 'Limpido',
    desc: 'Vetro quasi trasparente: lo sfondo si vede bene, appena sfocato. Simbolo sfumato nel colore dell\'app, bordo di luce in alto a sinistra.',
    plate: 'backdrop-filter:blur(5px) saturate(1.6);background:linear-gradient(135deg,#ffffff2e,#ffffff08 55%,#ffffff14)',
    glyph: (c1, c2) => ({ s: { c: c1, a: 0.55 }, m: { grad: [mix(c1, '#FFFFFF', 0.25), mix(c1, c2, 0.4)] }, t: mix(c1, '#FFFFFF', 0.5), d: '#FFFFFF' }),
  },
  {
    key: 'smerigliato', name: 'Smerigliato colorato',
    desc: 'Vetro più sfocato e tinto del colore dell\'app (lo sfondo traspare come colore), simbolo bianco. Si riconoscono le app dal colore anche da lontano.',
    plate: (c1) => `backdrop-filter:blur(14px) saturate(1.8);background:linear-gradient(135deg,${c1}88,${c1}33 60%,${c1}55)`,
    glyph: (c1, c2) => ({ s: { c: '#FFFFFF', a: 0.6 }, m: '#FFFFFF', t: { c: '#FFFFFF', a: 0.75 }, d: mix(c2, '#000000', 0.1) }),
  },
  {
    key: 'scuro', name: 'Vetro scuro',
    desc: 'Come il Vetro scelto, ma la piastra è vetro vero: scura e sfocata, con lo sfondo che traspare. La più leggibile sugli sfondi chiari o pieni di dettagli.',
    plate: 'backdrop-filter:blur(12px) saturate(1.4);background:linear-gradient(160deg,#2a2d3699,#0d0e1299)',
    glyph: (c1, c2) => ({ s: { c: c1, a: 0.5 }, m: { grad: [mix(c1, '#FFFFFF', 0.15), mix(c1, c2, 0.55)] }, t: mix(c1, '#FFFFFF', 0.45), d: '#FFFFFF' }),
  },
]
function glyphSvg(app, cols, size) {
  const defs = []
  const body = tf('translate(4.2 4.2) scale(1.65)', glyph(app, cols, defs))
  return `<svg width="${size}" height="${size}" viewBox="0 0 48 48"><defs>${defs.join('')}</defs>${body}</svg>`
}
function liquidPreview() {
  const tile = (app, v, size) => {
    const [c1, c2] = app.c
    const plate = typeof v.plate === 'function' ? v.plate(c1) : v.plate
    return `<div class="lq" style="width:${size}px;height:${size}px;border-radius:${size * 0.27}px;${plate}">${glyphSvg(app, v.glyph(c1, c2), size * 0.62)}</div>`
  }
  const walls = ['w1', 'w2', 'w3']
  const sections = LIQUID.map((v, i) => {
    const desks = walls.map((w) => `<div class="desk ${w}"><div class="grid">${APPS.map((a) =>
      `<div class="ic">${tile(a, v, 56)}<span>${a.label}</span></div>`).join('')}</div></div>`).join('')
    const big = `<div class="desk w2 bigrow">${['firebrowser', 'files', 'photos', 'installer', 'terminal'].map((id) => tile(APPS.find((a) => a.id === id), v, 120)).join('')}</div>`
    return `<section><h2>${String.fromCharCode(65 + i)}. ${v.name}</h2><p>${v.desc}</p><div class="row">${desks}</div>${big}</section>`
  }).join('\n')
  return `<!doctype html><meta charset="utf-8"><title>Icone vetro liquido</title><style>
  body{margin:0;background:#0d0e12;color:#E8EAEE;font:15px system-ui,Segoe UI,sans-serif;padding:24px 40px}
  h2{margin:32px 0 4px;font-weight:600} p{color:#A3A8B3;margin:0 0 12px;max-width:900px}
  .row{display:flex;gap:12px}
  .desk{position:relative;border-radius:12px;overflow:hidden;padding:18px}
  .grid{display:grid;grid-template-columns:repeat(5,80px);gap:14px 4px}
  .ic{display:flex;flex-direction:column;align-items:center;gap:6px;font-size:11.5px;text-shadow:0 1px 3px #000}
  .lq{display:flex;align-items:center;justify-content:center;position:relative;
    box-shadow:0 6px 16px #0006, inset 1.2px 1.2px 0 #ffffffa0, inset -1px -1px 0 #ffffff30, inset 0 0 0 1px #ffffff1c}
  .lq::before{content:'';position:absolute;inset:0;border-radius:inherit;pointer-events:none;
    background:radial-gradient(120% 60% at 25% 0%,#ffffff40,transparent 55%)}
  .lq svg{position:relative;filter:drop-shadow(0 1px 1.5px #0005)}
  .bigrow{display:flex;gap:30px;margin-top:12px;width:max-content;padding:24px 30px}
  /* Sfondi "impegnativi": il vetro si giudica sopra colori e dettagli, non sul nero. */
  .w1{background:radial-gradient(circle at 15% 20%,#ff7a3d 0,transparent 30%),radial-gradient(circle at 80% 30%,#e8386e 0,transparent 35%),radial-gradient(circle at 50% 90%,#8b3dff 0,transparent 40%),#1a0b12}
  .w2{background:repeating-linear-gradient(115deg,#1e788c 0 22px,#14c8a0 22px 30px,#0b1226 30px 60px,#3a6bff 60px 70px)}
  .w3{background:linear-gradient(180deg,#8ec5ff 0,#e0f0ff 45%,#6b8f4e 46%,#3d5a2a 100%)}
  </style><h1>Icone in vetro liquido – 3 varianti</h1>
  <p>Ogni variante su tre sfondi: scuro colorato, a righe (per vedere la sfocatura) e chiaro tipo foto. La piastra sfoca davvero lo sfondo dietro.</p>
  ${sections}`
}

// ---------- simboli per Compose (icone di vetro vero) ----------
// Le piastre di vetro le disegna l'app (devono sfocare lo sfondo che c'è dietro): le servono solo
// forme e colori dei simboli, che i tre stili colorano a modo loro (vedi ui/GlassIcon.kt).
function kotlinGlyphs() {
  const roles = [['s', 'S', false], ['m', 'M', false], ['t', 'T', false], ['d', 'D', false], ['dl', 'D', true]]
  const argb = (h) => `0xFF${h.slice(1)}`
  const entries = APPS.map((a) => {
    const layers = roles.flatMap(([k, role, stroke]) => (a[k] ?? []).map((d) =>
      `            GlyphLayer(GlyphRole.${role}, ${stroke}, "${d}"),`))
    return `        "${a.id}" to Glyph(\n            Color(${argb(a.c[0])}), Color(${argb(a.c[1])}),\n            listOf(\n    ${layers.join('\n    ')}\n            ),\n        ),`
  }).join('\n')
  return `package it.brm4t.desktopmode.ui

// GENERATO da tools/icons/icone.mjs ("node tools/icons/icone.mjs kotlin"): non modificare a mano.
// Gli stessi simboli dei drawable ic_app_*.xml, su griglia 24x24.

import androidx.compose.ui.graphics.Color

internal object GlassGlyphs {
    /** Chiave = nome del drawable senza "ic_app_" (AppInfo.glyph). */
    val byId: Map<String, Glyph> = mapOf(
${entries}
    )
}
`
}

const mode = process.argv[2] ?? 'anteprima'
if (mode === 'kotlin') {
  const out = resolve(ROOT, 'app', 'src', 'main', 'java', 'it', 'brm4t', 'desktopmode', 'ui', 'GlassGlyphs.kt')
  writeFileSync(out, kotlinGlyphs())
  console.log(out)
} else if (mode === 'liquido') {
  const out = resolve(ROOT, 'build', 'icone-liquido.html')
  mkdirSync(dirname(out), { recursive: true })
  writeFileSync(out, liquidPreview())
  console.log(out)
} else if (mode === 'anteprima') {
  const out = resolve(ROOT, 'build', 'icone-anteprima.html')
  mkdirSync(dirname(out), { recursive: true })
  writeFileSync(out, preview())
  console.log(out)
} else if (mode === 'xml') {
  // node tools/icons/icone.mjs xml [stile]  -> app/src/main/res/drawable/ic_app_*.xml (stile scelto: vetro)
  const style = STYLES.find((s) => s.key === (process.argv[3] ?? 'vetro'))
  OUT = 'xml'
  for (const app of APPS) {
    const body = style.draw(app, []).replace(/(<path|<group|<\/group>)/g, '\n    $1')
    const xml = `<?xml version="1.0" encoding="utf-8"?>
<!-- Icona "${app.label}", stile ${style.name}. GENERATA da tools/icons/icone.mjs: non modificarla a mano,
     cambiare lo script e rilanciare "node tools/icons/icone.mjs xml". -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="48dp"
    android:height="48dp"
    android:viewportWidth="48"
    android:viewportHeight="48">${body}
</vector>
`
    const out = resolve(ROOT, 'app', 'src', 'main', 'res', 'drawable', `ic_app_${app.id}.xml`)
    writeFileSync(out, xml)
    console.log(out)
  }
}
