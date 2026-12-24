'use strict';
// Weerjaren: what every screen shares. Names, network, the stored figures, small drawing helpers.
const $ = id => document.getElementById(id), Y = Years, K = Climate, {has, show, MEASURES} = Y;
const Cap = window.Capacitor;
const plugin = n => { try { return Cap?.isNativePlatform?.() ? (Cap.registerPlugin ? Cap.registerPlugin(n) : Cap.Plugins?.[n]) : null; } catch (e) { return null; } };
const HTTPN = plugin('CapacitorHttp');
const N = plugin('Weerjaren') || window.MOCK_WEERJAREN || null; // sharing and the morning notification
const store = {get(k, d){ try { const v = localStorage.getItem('w.' + k); return v ? JSON.parse(v) : d; } catch (e) { return d; } },
  set(k, v){ try { localStorage.setItem('w.' + k, JSON.stringify(v)); return true; } catch (e) { return false; } },
  drop(k){ localStorage.removeItem('w.' + k); }};
const Views = {}; // name -> {draw()}

// ---------- words ----------
const MON = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'], MO = MON.map(m => m.slice(0, 3));
const SEASON = {3:'Spring', 6:'Summer', 9:'Autumn', 12:'Winter'}, WD = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];
const todayF = new Intl.DateTimeFormat('en-CA', {timeZone:'Europe/Amsterdam', year:'numeric', month:'2-digit', day:'2-digit'});
const today = () => Y.fromIso(todayF.format(new Date()));
const dm = n => { const q = Y.parts(n); return `${q.d} ${MO[q.m - 1]}`; }, dmy = n => `${dm(n)} ${Y.parts(n).y}`;
const weekday = n => WD[new Date(n * Y.DAY).getUTCDay()];
const nth = n => n + (n % 100 > 10 && n % 100 < 14 ? 'th' : ['th', 'st', 'nd', 'rd'][n % 10] || 'th');
const rankWord = (r, word) => `${r === 1 ? '' : nth(r) + ' '}${word}`;
const cap = s => s[0].toUpperCase() + s.slice(1);
const yearLabel = (y, winter) => winter ? `${y}/${String(y + 1).slice(2)}` : String(y);
const isTemp = k => k === 'TG' || k === 'TX' || k === 'TN';
const minus = s => String(s).replace('-', '−');
/** d in stored tenths: "1.2° warmer than ..." */
const diffText = (k, d, than) => {
  const M = MEASURES[k], a = show(k, Math.abs(d));
  if (!/[1-9]/.test(a)) return `the same as ${than}`;
  return k === 'RH' ? `${a} ${d > 0 ? 'more' : 'less'} rain than ${than}` : k === 'SQ' ? `${a} ${d > 0 ? 'more' : 'less'} sun than ${than}` : `${a} ${d > 0 ? M.more : M.less} than ${than}`;
};

// ---------- small building blocks. Text always goes in as text, never as HTML ----------
const el = (tag, cls, ...kids) => { const e = document.createElement(tag); if (cls) e.className = cls; for (const c of kids) if (c || c === 0) e.append(c); return e; };
const fill = (box, ...kids) => { box.textContent = ''; for (const c of kids) if (c || c === 0) box.append(c); };
const options = (s, list, value) => { const key = JSON.stringify(list); if (s.dataset.key !== key) { s.dataset.key = key; s.textContent = ''; for (const [v, t] of list) { const o = el('option', '', t); o.value = v; s.append(o); } } s.value = value; };
/** A row of chips; list = [[value, text]]. Keeps the chosen one in sight. */
function chipRow(box, list, value, pick){
  const key = JSON.stringify(list);
  if (box.dataset.key !== key) { box.dataset.key = key; box.textContent = ''; for (const [v, t] of list) { const b = el('button', 'chip', t); b.type = 'button'; b.dataset.v = v; b.onclick = () => { pick(v); b.scrollIntoView({block:'nearest', inline:'center'}); }; box.append(b); } }
  for (const b of box.children) b.setAttribute('aria-pressed', b.dataset.v === String(value));
}
const measureChips = (box, value, pick) => chipRow(box, Object.keys(MEASURES).map(k => [k, MEASURES[k].name]), value, pick);
function segment(box, value, pick){ for (const b of box.children) { b.setAttribute('aria-pressed', b.dataset.v === String(value)); b.onclick = () => pick(b.dataset.v); } }
const legend = (box, items) => { fill(box, ...items.map(([cls, color, text]) => { const i = el('i', cls); if (cls !== 'fill') i.style.borderColor = color; else if (color) i.style.background = color; return el('span', '', i, text); })); box.items = items; };
/** Slide or tap over the SVG in box. fn(x, y, tap) in the SVG's own units. */
function touch(box, fn){
  let down = null;
  const go = (e, tap) => { const s = box.querySelector('svg'); if (!s) return; const r = s.getBoundingClientRect(), v = s.viewBox.baseVal; fn((e.clientX - r.left) / r.width * v.width, (e.clientY - r.top) / r.height * v.height, tap); };
  box.addEventListener('pointerdown', e => { down = {x:e.clientX, y:e.clientY}; if (!box.dataset.tap) go(e, false); });
  box.addEventListener('pointermove', e => { if (down && !box.dataset.tap || e.pointerType === 'mouse' && !e.buttons) go(e, false); });
  box.addEventListener('pointercancel', () => { down = null; });
  box.addEventListener('pointerup', e => { if (down && Math.hypot(e.clientX - down.x, e.clientY - down.y) < 8) go(e, true); down = null; });
}
/** Round steps for an axis from lo to hi. */
function scale(lo, hi, about = 5){
  if (hi - lo < 1e-9) hi = lo + 1;
  const raw = (hi - lo) / about, mag = 10 ** Math.floor(Math.log10(raw)), s = [1, 2, 5, 10].map(x => x * mag).find(x => x >= raw);
  lo = Math.floor(lo / s + 1e-9) * s; hi = Math.ceil(hi / s - 1e-9) * s;
  const ticks = []; for (let v = lo; v <= hi + s / 2; v += s) ticks.push(+v.toFixed(6)); return {lo, hi, ticks};
}
const widthOf = box => Math.max(280, Math.round(box.clientWidth) || 340);
const f1 = v => v.toFixed(1);

// ---------- colours of figures ----------
const darkQ = matchMedia('(prefers-color-scheme:dark)');
const RAMP = { // from low to high; light and dark are chosen apart, so the middle always sinks into the card
  temp:[['#123f7c', '#3d7fc4', '#a9cbe8', '#eeebe4', '#f3b183', '#d9572b', '#8c1c13'], ['#6fb4ff', '#3c82cc', '#28527f', '#3a4347', '#8a4a2c', '#dd6a3a', '#ff9d7a']],
  rain:[['#edf1f2', '#b4d3ec', '#5c9bd3', '#1f5fa5', '#0c2f5e'], ['#263238', '#28506f', '#2f7ab3', '#5fb0ec', '#c4e4ff']],
  sun:[['#e9ecec', '#f7e3a6', '#f6c343', '#e39a0c'], ['#263238', '#5e4d1f', '#b1861c', '#ffd257']],
  wind:[['#edf1f1', '#a9d5cf', '#3f9f95', '#0d5650'], ['#263238', '#205952', '#2f9c90', '#9ff0e3']],
};
function ramp(name, t){
  const c = RAMP[name][darkQ.matches ? 1 : 0], q = Math.max(0, Math.min(1, t)) * (c.length - 1), i = Math.min(c.length - 2, Math.floor(q)), f = q - i;
  const h = (s, j) => parseInt(s.slice(1 + j * 2, 3 + j * 2), 16);
  return '#' + [0, 1, 2].map(j => Math.round(h(c[i], j) + (h(c[i + 1], j) - h(c[i], j)) * f).toString(16).padStart(2, '0')).join('');
}
const RAMPOF = {TG:'temp', TX:'temp', TN:'temp', RH:'rain', SQ:'sun', FG:'wind'};
/** Stripes: each figure against the average of all, two standard deviations is full colour. */
function stripeColors(k, list){
  const m = K.mean(list.map(o => o.v)), sd = Math.sqrt(K.mean(list.map(o => (o.v - m) ** 2))) || 1;
  return v => ramp(RAMPOF[k], .5 + (v - m) / sd / 4.4);
}
/** SVG of one stripe per year. Years that miss too many days stay bare, so the time axis is true. */
function stripesSvg(k, list, W, H, on = null){
  const a = list[0].y, n = list[list.length - 1].y - a + 1, c = stripeColors(k, list), w = W / n;
  return `<svg viewBox="0 0 ${W} ${H}" preserveAspectRatio="none" role="img" aria-label="One stripe per year">${list.map(o => `<rect x="${((o.y - a) * w).toFixed(2)}" y="0" width="${(w + .4).toFixed(2)}" height="${H}" fill="${c(o.v)}"/>`).join('')}`
    + (on !== null ? `<rect x="${((on - a) * w).toFixed(2)}" y="1" width="${Math.max(3, w).toFixed(2)}" height="${H - 2}" fill="none" stroke="var(--ink)" stroke-width="2"/>` : '') + '</svg>';
}
/** Bars, one per year. o: {on, avg, H, label(y)}; list = [{y, v, open}], v in the unit of the axis. */
function barsSvg(list, W, o){
  const H = o.H || 170, L = 32, R = 4, T = 10, B = 22, a = list[0].y, n = list[list.length - 1].y - a + 1, top = Math.max(1, ...list.map(q => q.v)), sc = o.whole && top < 4 ? {hi:top, ticks:Array.from({length:top + 1}, (_, i) => i)} : scale(0, top, 4);
  const w = (W - L - R) / n, y = v => T + (H - T - B) * (1 - v / sc.hi), bw = Math.max(1.5, w - (w > 6 ? 2 : 1));
  let s = sc.ticks.map(v => `<path d="M${L} ${f1(y(v))}H${W - R}" stroke="var(--hair)"/><text x="${L - 6}" y="${f1(y(v) + 4)}" text-anchor="end">${+v.toFixed(1)}</text>`).join('');
  for (const q of list) if (q.v > 0) { const x = L + (q.y - a) * w + (w - bw) / 2, h = y(0) - y(q.v), r = Math.min(bw / 2, 3, h); s += `<path d="M${f1(x)} ${f1(y(0))}V${f1(y(q.v) + r)}q0 ${-r} ${r} ${-r}h${f1(bw - 2 * r)}q${r} 0 ${r} ${r}V${f1(y(0))}Z" fill="${q.y === o.on ? 'var(--me)' : 'var(--bar)'}"/>`; }
  if (has(o.avg)) s += `<path d="M${L} ${f1(y(o.avg))}H${W - R}" stroke="var(--ink)" stroke-width="1.500"/>`;
  const every = n > 45 ? 20 : n > 20 ? 10 : 5; for (let q = Math.ceil(a / every) * every; q < a + n; q += every) s += `<text x="${f1(L + (q - a + .5) * w)}" y="${H - 5}" text-anchor="middle">${q}</text>`;
  return {svg:`<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="${o.aria || 'Bars, one per year'}">${s}</svg>`, yearAt:x => Math.max(a, Math.min(a + n - 1, a + Math.floor((x - L) / w)))};
}

// ---------- network ----------
/** wait = how long an answer may take. A request that was sent while the connection changed can hang, and holds up the next try until then. */
async function http(url, form, wait = 60000){
  let d;
  if (HTTPN) { // native: no CORS
    const o = {url, method:form ? 'POST' : 'GET', responseType:'json', connectTimeout:15000, readTimeout:wait};
    if (form) { o.headers = {'Content-Type':'application/x-www-form-urlencoded'}; o.data = new URLSearchParams(form).toString(); }
    const r = await HTTPN.request(o);
    if (r.status !== 200) throw new Error('status ' + r.status);
    d = r.data;
  } else {
    const r = await fetch(url, {signal:AbortSignal.timeout(wait), ...(form ? {method:'POST', body:new URLSearchParams(form)} : {cache:'no-store'})});
    if (!r.ok) throw new Error('status ' + r.status);
    d = await r.text();
  }
  return typeof d === 'string' ? JSON.parse(d) : d;
}

// ---------- what is chosen; kept on the phone ----------
const S = Object.assign({stn:344, other:0, k:'TG', kind:'month', count:10, add:true, calK:'TG', calDiff:false, count1:'frost', part:'days', longK:'TG', long:'year1', dates:[], alert:{on:false, hour:8, close:10}, use:{}}, store.get('set', {}));
const known = n => STATIONS.some(s => s[0] === n);
if (!known(S.stn)) S.stn = 344;
if (!known(S.other) || S.other === S.stn) S.other = 0;
const save = () => store.set('set', S);
const place = (stn = S.stn) => STATIONS.find(s => s[0] === stn);

// ---------- the figures per station: on the phone first, topped up from KNMI ----------
const DB = new Map(); // stn -> {st, fc, busy, failed}
const data = (stn = S.stn) => DB.get(stn) || {st:EMPTY, fc:{}, busy:null, failed:''};
const EMPTY = Y.empty();
let onData = () => {}; // set by main.js: redraw
async function open(stn){
  if (DB.has(stn)) return DB.get(stn);
  const d = {st:EMPTY, fc:store.get('f' + stn, {}), busy:null, failed:''}; DB.set(stn, d);
  let s = store.get('d' + stn, null);
  if (!s) try { const r = await fetch(`data/${stn}.json`); if (r.ok) s = await r.json(); } catch (e) { /* only Rotterdam ships with the app */ }
  if (s && s.days) d.st = s;
  return d;
}
function keep(stn, st){
  if (store.set('d' + stn, st)) return;
  // full: drop the stations that aren't on screen, they can be fetched again
  for (const s of STATIONS) if (s[0] !== stn && s[0] !== S.stn && s[0] !== S.other) for (const k of ['d', 'got', 'from', 'f', 'fgot']) store.drop(k + s[0]);
  store.set('d' + stn, st);
}
const knmi = async (stn, a, b) => Y.rows(await http(Sources.KNMI, Sources.knmiBody(stn, Y.iso(a), Y.iso(b))));
/** Brings one station up to date. Asked twice at once, it runs once. */
async function update(stn, force){
  const d = await open(stn);
  if (!d.busy) d.busy = round(stn, d, force).finally(() => { d.busy = null; onData(stn); });
  return d.busy;
}
async function round(stn, d, force){
  const [, , lat, lon] = place(stn), t = today(), bad = [];
  try {
    const last = Y.lastDay(d.st), got = store.get('got' + stn, 0);
    // KNMI adds yesterday in the morning and corrects recent days for a while: ask the last 45 days again.
    if (force || last === null || (last < t - 1 && Date.now() - got > 30 * 60e3) || Date.now() - got > 12 * 3600e3) {
      onData(stn);
      const l = await knmi(stn, last === null ? Y.num(Y.parts(t).y - 11, 1, 1) : last - 45, t - 1);
      if (last === null && !l.length) throw new Error('no data');
      d.st = Y.merge(d.st, l); keep(stn, d.st); store.set('got' + stn, Date.now()); onData(stn);
    }
    // Older years of a newly chosen station, newest first, so the graph is there while they load.
    const first = Y.parts(d.st.start).y; let done = store.get('from' + stn, null) ?? (first < 1960 ? 1901 : first); // Rotterdam ships complete
    while (done > 1901) {
      const a = Math.max(1901, done - 20), l = await knmi(stn, Y.num(a, 1, 1), Y.num(done - 1, 12, 31));
      done = l.length ? a : 1901;
      if (l.length) { d.st = Y.merge(d.st, l); keep(stn, d.st); onData(stn); }
      store.set('from' + stn, done);
    }
  } catch (e) { bad.push('KNMI'); console.warn('KNMI:', e.message); }
  try {
    if (force || Date.now() - store.get('fgot' + stn, 0) > 3600e3) {
      const last = Y.lastDay(d.st), f = Y.forecast(await http(Sources.forecastUrl(lat, lon, last === null ? 7 : t - last), null, 12000));
      d.fc = f; store.set('f' + stn, f); store.set('fgot' + stn, Date.now());
    }
  } catch (e) { bad.push('the forecast'); console.warn('forecast:', e.message); }
  d.failed = bad.join(' and ');
}

// ---------- share a graph as a picture ----------
const resolved = color => { const p = el('i'); p.style.color = color; document.body.append(p); const c = getComputedStyle(p).color; p.remove(); return c; };
let fontData = null;
async function fontCss(){
  if (fontData === null) try { const b = await (await fetch('archivo.woff2')).blob(); fontData = await new Promise((ok, no) => { const r = new FileReader(); r.onload = () => ok(r.result); r.onerror = no; r.readAsDataURL(b); }); } catch (e) { fontData = ''; }
  return fontData ? `@font-face{font-family:Archivo;src:url(${fontData}) format("woff2");font-weight:100 900;font-stretch:62% 125%}` : '';
}
/** Breaks text into lines that fit w, for a picture. */
const measure = document.createElement('canvas').getContext('2d');
function wrapText(text, px, weight, w){ measure.font = `${weight} ${px}px Archivo, system-ui, sans-serif`; const out = ['']; for (const word of text.split(' ')) { const l = out[out.length - 1], t = l ? l + ' ' + word : word; if (measure.measureText(t).width > w && l) out.push(word); else out[out.length - 1] = t; } return out; }
/** An SVG element that needs no style sheet -> PNG data URL. */
async function raster(svg, W, H){
  const st = document.createElementNS('http://www.w3.org/2000/svg', 'style'); st.textContent = await fontCss() + 'text{font-variant-numeric:tabular-nums}'; svg.prepend(st);
  svg.setAttribute('width', W); svg.setAttribute('height', H); svg.setAttribute('font-family', 'Archivo, system-ui, sans-serif');
  const img = new Image(), c = document.createElement('canvas'); img.src = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(new XMLSerializer().serializeToString(svg)); await img.decode();
  c.width = W; c.height = H; c.getContext('2d').drawImage(img, 0, 0); return c.toDataURL('image/png');
}
/** o: {title, sub, svg: the element on screen, keys: legend items}. Returns a PNG data URL, 1080 wide. */
async function picture(o){
  const NSS = 'http://www.w3.org/2000/svg', W = 1080, P = 56, ink = resolved('var(--ink)'), mute = resolved('var(--mute)');
  await document.fonts?.ready;
  const wrap = (text, px, w) => wrapText(text, px, w, W - 2 * P);
  const svg = document.createElementNS(NSS, 'svg'), add = (tag, at, text) => { const e = document.createElementNS(NSS, tag); for (const k in at) e.setAttribute(k, at[k]); if (text !== undefined) e.textContent = text; svg.append(e); return e; };
  let y = P + 34;
  const back = add('rect', {x:0, y:0, width:W, fill:resolved('var(--card)')});
  for (const l of wrap(o.title, 46, 700)) { add('text', {x:P, y, 'font-size':46, 'font-weight':700, fill:ink}, l); y += 54; }
  y -= 8; for (const l of wrap(o.sub || '', 29, 400)) if (l) { add('text', {x:P, y, 'font-size':29, fill:mute}, l); y += 38; }
  // The graph itself, with every colour worked out: a picture has no style sheet.
  const v = o.svg.viewBox.baseVal, g = o.svg.cloneNode(true), from = [...o.svg.querySelectorAll('*')], to = [...g.querySelectorAll('*')];
  from.forEach((e, i) => { const q = getComputedStyle(e); for (const k of ['fill', 'stroke']) to[i].setAttribute(k, q[k]); if (e.tagName === 'text') { to[i].setAttribute('font-size', q.fontSize); to[i].setAttribute('font-weight', q.fontWeight); to[i].setAttribute('style', q.paintOrder !== 'normal' ? `paint-order:stroke;stroke-width:${q.strokeWidth}` : ''); } });
  const gh = Math.round((W - 2 * P) * (o.tall || v.height / v.width)); for (const [k, q] of Object.entries({x:P, y, width:W - 2 * P, height:gh})) g.setAttribute(k, q);
  g.setAttribute('overflow', 'visible'); svg.append(g); y += gh + 44;
  let kx = P; measure.font = '400 25px Archivo, system-ui, sans-serif';
  for (const [cls, color, text] of o.keys || []) {
    const w = measure.measureText(text).width + 78; if (kx + w > W - P && kx > P) { kx = P; y += 38; }
    if (cls === 'fill') add('rect', {x:kx, y:y - 19, width:34, height:20, fill:resolved(color || 'var(--band)')});
    else add('path', {d:`M${kx} ${y - 8}h34`, stroke:resolved(color), 'stroke-width':6, 'stroke-linecap':'round', ...(cls === 'dots' ? {'stroke-dasharray':'0.1 11'} : {})});
    add('text', {x:kx + 46, y, 'font-size':25, fill:mute}, text); kx += w;
  }
  if (o.keys?.length) y += 54;
  add('text', {x:P, y, 'font-size':23, fill:mute}, `${place()[1]}. Measured by KNMI. Made with Weerjaren.`);
  const H = y + P - 16; back.setAttribute('height', H);
  svg.setAttribute('viewBox', `0 0 ${W} ${H}`); return raster(svg, W, H);
}
/** Shares the picture of a graph, or the one that o.png() makes. */
async function share(o, button){
  if (button) button.disabled = true;
  try {
    const url = await (o.png ? o.png() : picture(o)), name = 'weerjaren-' + o.title.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') + '.png';
    if (N?.share) await N.share({name, data:url.split(',')[1], title:o.title});
    else { const a = el('a'); a.href = url; a.download = name; a.click(); } // in a browser: save it
  } catch (e) { say('Could not make the picture. ' + (e.message || '')); }
  finally { if (button) button.disabled = false; }
}
function say(t){ $('msg').textContent = t; $('msg').hidden = !t; }
