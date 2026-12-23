'use strict';
{
const $ = id => document.getElementById(id), Y = Years, {has, show, MEASURES} = Y;
const Cap = window.Capacitor;
const plugin = n => { try { return Cap?.isNativePlatform?.() ? (Cap.registerPlugin ? Cap.registerPlugin(n) : Cap.Plugins?.[n]) : null; } catch (e) { return null; } };
const HTTPN = plugin('CapacitorHttp');
const store = {get(k, d){ try { const v = localStorage.getItem('w.' + k); return v ? JSON.parse(v) : d; } catch (e) { return d; } },
  set(k, v){ try { localStorage.setItem('w.' + k, JSON.stringify(v)); return true; } catch (e) { return false; } }};
const MON = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
const SEASON = {3:'Spring', 6:'Summer', 9:'Autumn', 12:'Winter'}, WD = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
const todayF = new Intl.DateTimeFormat('en-CA', {timeZone:'Europe/Amsterdam', year:'numeric', month:'2-digit', day:'2-digit'});
const today = () => Y.fromIso(todayF.format(new Date()));
const dm = n => { const p = Y.parts(n); return `${p.d} ${MON[p.m - 1].slice(0, 3)}`; };
const nth = n => n + (n % 100 > 10 && n % 100 < 14 ? 'th' : ['th', 'st', 'nd', 'rd'][n % 10] || 'th');
const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text !== undefined) e.textContent = text; return e; };
const temp = k => k === 'TG' || k === 'TX' || k === 'TN';

// ---------- network ----------
async function http(url, form){
  let d;
  if (HTTPN) { // native: no CORS
    const o = {url, method:form ? 'POST' : 'GET', responseType:'json', connectTimeout:15000, readTimeout:60000};
    if (form) { o.headers = {'Content-Type':'application/x-www-form-urlencoded'}; o.data = new URLSearchParams(form).toString(); }
    const r = await HTTPN.request(o);
    if (r.status !== 200) throw new Error('status ' + r.status);
    d = r.data;
  } else {
    const r = await fetch(url, form ? {method:'POST', body:new URLSearchParams(form)} : {cache:'no-store'});
    if (!r.ok) throw new Error('status ' + r.status);
    d = await r.text();
  }
  return typeof d === 'string' ? JSON.parse(d) : d;
}

// ---------- state ----------
const S = Object.assign({stn:344, k:'TG', kind:'month', count:10, add:true}, store.get('set', {}));
if (!STATIONS.some(s => s[0] === S.stn)) S.stn = 344;
let st = Y.empty(), fc = {}, p = Y.current(S.kind, today()), sel = null, hidden = [], tab = 'compare', C = null, cross = null, busy = false;
let day = Y.parts(today()), allDays = false, seenDay = today();
const save = () => store.set('set', S);
const place = () => STATIONS.find(s => s[0] === S.stn);

// ---------- data: saved on the phone, topped up from KNMI ----------
async function load(){ // what this phone already has
  const stn = S.stn; let d = store.get('d' + stn, null);
  if (!d) try { const r = await fetch(`data/${stn}.json`); if (r.ok) d = await r.json(); } catch (e) { /* only Rotterdam ships with the app */ }
  if (stn !== S.stn) return;
  st = d && d.days ? d : Y.empty(); fc = store.get('f' + stn, {});
}
function keep(stn, d){
  if (store.set('d' + stn, d)) return;
  // full: drop the other stations, they can be fetched again
  for (const s of STATIONS) if (s[0] !== stn) { localStorage.removeItem('w.d' + s[0]); localStorage.removeItem('w.got' + s[0]); localStorage.removeItem('w.from' + s[0]); }
  store.set('d' + stn, d);
}
async function knmi(stn, a, b){ return Y.rows(await http(Sources.KNMI, Sources.knmiBody(stn, Y.iso(a), Y.iso(b)))); }
let again = false, loading = Promise.resolve();
async function refresh(force){
  if (busy) { again = true; return; } // the running round looks once more when it is done
  busy = true;
  try { do { again = false; await loading; await round(force); force = false; } while (again); } finally { busy = false; }
  draw();
}
/** One round for the chosen station. Stops halfway when another station is chosen meanwhile. */
async function round(force){
  const [stn, name, lat, lon] = place(), t = today(), mine = () => stn === S.stn; let failed = null;
  try {
    const last = Y.lastDay(st), got = store.get('got' + stn, 0);
    // KNMI adds yesterday in the morning and corrects recent days for a while: ask the last 45 days again.
    if (force || last === null || (last < t - 1 && Date.now() - got > 30 * 60e3) || Date.now() - got > 12 * 3600e3) {
      if (last === null) say(`Downloading the history of ${name} from KNMI…`);
      const l = await knmi(stn, last === null ? Y.num(Y.parts(t).y - 11, 1, 1) : last - 45, t - 1);
      if (!mine()) return;
      if (last === null && !l.length) throw new Error('no data');
      st = Y.merge(st, l); keep(stn, st); store.set('got' + stn, Date.now()); draw();
    }
    // Older years of a newly chosen station, newest first, so the graph is there while they load.
    let done = store.get('from' + stn, null) ?? (Y.parts(st.start).y < 1960 ? 1901 : Y.parts(st.start).y); // Rotterdam ships complete
    while (done > 1901) {
      const a = Math.max(1901, done - 20), l = await knmi(stn, Y.num(a, 1, 1), Y.num(done - 1, 12, 31));
      if (!mine()) return;
      done = l.length ? a : 1901;
      if (l.length) { st = Y.merge(st, l); keep(stn, st); draw(); }
      store.set('from' + stn, done);
    }
  } catch (e) { failed = 'KNMI'; }
  if (!mine()) return;
  try {
    if (force || Date.now() - store.get('fgot' + stn, 0) > 3600e3) {
      const last = Y.lastDay(st), f = Y.forecast(await http(Sources.forecastUrl(lat, lon, last === null ? 7 : t - last)));
      if (!mine()) return;
      fc = f; store.set('f' + stn, f); store.set('fgot' + stn, Date.now());
    }
  } catch (e) { failed = failed ? 'KNMI and the forecast' : 'the forecast'; }
  if (!mine()) return;
  say(!failed ? '' : st.days ? `Could not reach ${failed}. You see the last saved figures.` : 'Could not reach KNMI. Check your connection and open the app again.');
}
function say(t){ $('msg').textContent = t; $('msg').hidden = !t; }

// ---------- names ----------
const label = (y, q = p) => q.kind === 'season' && q.m === 12 ? `${y}/${String(y + 1).slice(2)}` : String(y);
const partName = () => p.kind === 'month' ? MON[p.m - 1] : p.kind === 'season' ? SEASON[p.m] : '';
const title = () => (partName() + ' ' + label(p.y)).trim();
const diffText = (k, d, than) => { // d in stored tenths
  const M = MEASURES[k], a = show(k, Math.abs(d));
  if (!/[1-9]/.test(a)) return `the same as ${than}`;
  return k === 'RH' ? `${a} ${d > 0 ? 'more' : 'less'} rain than ${than}` : k === 'SQ' ? `${a} ${d > 0 ? 'more' : 'less'} sun than ${than}` : `${a} ${d > 0 ? M.more : M.less} than ${than}`;
};
const cap = s => s[0].toUpperCase() + s.slice(1);
const adds = () => S.add && MEASURES[S.k].sum;

// ---------- compare screen ----------
function draw(){
  if (tab === 'day') return drawDay();
  const M = MEASURES[S.k];
  C = Y.compare(st, {k:S.k, p, count:S.count, hidden, add:S.add, fc});
  if (sel !== null && !C.years.some(o => o.y === sel && !o.hidden)) sel = null;
  controls();
  const so = C.done || C.upto < 0 ? '' : ' so far';
  $('value').textContent = has(C.value) ? show(S.k, C.value) : '–';
  $('label').textContent = (M.sum ? 'of ' + M.long : M.long) + so;
  if (!st.days) { $('say').textContent = busy ? 'Getting the figures…' : 'No figures yet.'; $('more').textContent = ''; }
  else if (C.upto < 0) { $('say').textContent = `KNMI has no figures for ${title()} yet.`; $('more').textContent = C.fcTo >= 0 ? 'The dotted line is the forecast.' : ''; }
  else if (!has(C.value)) { $('say').textContent = 'This station is missing too many days here.'; $('more').textContent = ''; }
  else {
    const seen = C.years.filter(o => !o.hidden && has(o.stat)), hi = C.hiRank <= C.loRank, r = hi ? C.hiRank : C.loRank, word = hi ? M.high : M.low;
    $('say').textContent = !seen.length ? 'No earlier years to compare with.' : `${cap(diffText(S.k, C.value - C.avg, `the average of the ${seen.length === 1 ? 'year' : seen.length + ' years'} before`))}, and the ${r === 1 ? '' : nth(r) + ' '}${word} of ${C.of}.`;
    const bits = [];
    if (has(C.normal)) bits.push(`${cap(diffText(S.k, C.value - C.normal, 'normal (1991–2020)'))}.`);
    if (has(C.withFc)) { const s = C.sl[C.fcTo]; bits.push(`${C.fcTo === C.sl.length - 1 ? 'With the forecast, the whole ' + p.kind + ' ends at' : `With the forecast to ${dm(Y.slotDay(s, p.y))}:`} ${show(S.k, C.withFc)}.`); }
    if (!C.done) bits.push(`Measured up to ${dm(Y.slotDay(C.sl[C.upto], p.y))}.`);
    $('more').textContent = bits.join(' ');
  }
  $('chartTitle').textContent = cap(M.long) + (adds() ? ', added up' : p.kind === 'month' ? ' per day' : ', 7-day average');
  $('adds').hidden = !M.sum;
  chart(); chips(); ranks(); stripes();
}

const mix = o => { const i = C.years.findIndex(x => x.y === o.y), n = Math.max(1, C.years.length - 1); return `color-mix(in oklab, var(--old) ${Math.round(100 * i / n)}%, var(--new))`; };
let G = null; // geometry of the chart, for touch
function chart(){
  const W = Math.max(280, $('chart').clientWidth || 340), H = 270, L = 34, R = 12, T = 12, B = 24, n = C.sl.length, f = MEASURES[S.k].f;
  const vis = C.years.filter(o => !o.hidden), vals = [...vis.flatMap(o => o.draw), ...C.mine].filter(has).map(v => v * f);
  if (!vals.length) { $('chart').innerHTML = `<svg viewBox="0 0 ${W} ${H}"><text x="${W / 2}" y="${H / 2}" text-anchor="middle">Nothing to draw yet</text></svg>`; G = null; read(); $('key').textContent = ''; return; }
  let lo = Math.min(...vals), hi = Math.max(...vals); if (MEASURES[S.k].sum || S.k === 'FG') lo = 0; if (hi - lo < 2) hi = lo + 2;
  const raw = (hi - lo) / 5, mag = 10 ** Math.floor(Math.log10(raw)), stp = [1, 2, 5, 10].map(x => x * mag).find(x => x >= raw);
  lo = Math.floor(lo / stp + 1e-9) * stp; hi = Math.ceil(hi / stp - 1e-9) * stp;
  const x = i => L + (W - L - R) * (n < 2 ? 0 : i / (n - 1)), y = v => T + (H - T - B) * (1 - (v * f - lo) / (hi - lo));
  const path = (a, from = 0, to = n - 1) => { let d = '', pen = false; for (let i = from; i <= to; i++) { if (!has(a[i])) { pen = false; continue; } d += (pen ? 'L' : 'M') + x(i).toFixed(1) + ' ' + y(a[i]).toFixed(1); pen = true; } return d; };
  let s = '';
  for (let v = lo; v <= hi + stp / 2; v += stp) { const yy = T + (H - T - B) * (1 - (v - lo) / (hi - lo)); s += `<path d="M${L} ${yy.toFixed(1)}H${W - R}" stroke="var(--hair)"/><text x="${L - 6}" y="${(yy + 4).toFixed(1)}" text-anchor="end">${String(+v.toFixed(1)).replace('-', '−')}</text>`; }
  if (p.kind === 'month') [1, 8, 15, 22, 29].filter(d => d <= n).forEach(d => s += `<text x="${x(d - 1).toFixed(1)}" y="${H - 5}" text-anchor="middle">${d}</text>`);
  else C.sl.forEach((q, i) => { if (q.d === 1) { const w = (W - L - R) / Y.slots({kind:p.kind, y:p.y, m:p.m}).filter(z => z.d === 1).length; s += `<text x="${(x(i) + w / 2).toFixed(1)}" y="${H - 5}" text-anchor="middle">${p.kind === 'year' ? MON[q.m - 1][0] : MON[q.m - 1].slice(0, 3)}</text>`; } });
  const b = C.band.map((o, i) => o && [i, o]).filter(Boolean);
  if (vis.length > 1 && b.length > 1) s += `<path fill="var(--band)" d="M${b.map(([i, o]) => `${x(i).toFixed(1)} ${y(o.hi.v).toFixed(1)}`).join('L')}L${b.slice().reverse().map(([i, o]) => `${x(i).toFixed(1)} ${y(o.lo.v).toFixed(1)}`).join('L')}Z"/>`;
  const g = (d, c, w, o = '') => d ? `<path d="${d}" fill="none" stroke="${c}" stroke-width="${w}" stroke-linejoin="round" stroke-linecap="round" ${o}/>` : '';
  for (const o of vis.slice().reverse()) if (o.y !== sel) s += g(path(o.draw), mix(o), 1.2);
  if (vis.length > 1) s += g(path(C.band.map(o => o && o.avg)), 'var(--card)', 4) + g(path(C.band.map(o => o && o.avg)), 'var(--avg)', 1.8);
  const chosen = vis.find(o => o.y === sel);
  if (chosen) s += g(path(chosen.draw), 'var(--card)', 5) + g(path(chosen.draw), 'var(--sel)', 2.6);
  s += g(path(C.mine, 0, C.upto), 'var(--card)', 6) + g(path(C.mine, 0, C.upto), 'var(--me)', 3.2);
  if (C.fcTo > C.upto) s += g(path(C.mine, Math.max(0, C.upto), C.fcTo), 'var(--me)', 3, 'stroke-dasharray="0.1 6"');
  let e = C.upto; while (e >= 0 && !has(C.mine[e])) e--;
  if (e >= 0) { const far = x(e) > W - 70, up = y(C.mine[e]) > 40; s += `<circle cx="${x(e).toFixed(1)}" cy="${y(C.mine[e]).toFixed(1)}" r="5" fill="var(--me)" stroke="var(--card)" stroke-width="2"/><text class="me" x="${(x(e) + (far ? -2 : 0)).toFixed(1)}" y="${(y(C.mine[e]) + (up ? -12 : 22)).toFixed(1)}" text-anchor="${far ? 'end' : 'middle'}">${label(p.y)}</text>`; }
  if (cross !== null && cross < n) s += `<path d="M${x(cross).toFixed(1)} ${T}V${H - B}" stroke="var(--ink)" stroke-width="1"/>` + (has(C.mine[cross]) ? `<circle cx="${x(cross).toFixed(1)}" cy="${y(C.mine[cross]).toFixed(1)}" r="4.500" fill="var(--me)" stroke="var(--card)" stroke-width="2"/>` : '') + (chosen && has(chosen.draw[cross]) ? `<circle cx="${x(cross).toFixed(1)}" cy="${y(chosen.draw[cross]).toFixed(1)}" r="4.500" fill="var(--sel)" stroke="var(--card)" stroke-width="2"/>` : '');
  $('chart').innerHTML = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="${cap(MEASURES[S.k].long)} in ${title()} compared with ${vis.length} earlier years. The list below has the figures.">${s}</svg>`;
  G = {W, x, y, L, R, n, vis};
  key(chosen, vis); read(chosen);
}
function key(chosen, vis){
  const k = $('key'); k.textContent = '';
  const add = (cls, color, text) => { const s = el('span'), i = el('i', cls); if (cls !== 'fill') i.style.borderColor = color; s.append(i, text); k.append(s); };
  add('', 'var(--me)', label(p.y)); if (C.fcTo > C.upto) add('dots', 'var(--me)', 'Forecast');
  if (chosen) add('', 'var(--sel)', label(chosen.y));
  if (vis.length > 1) { add('', 'var(--avg)', 'Average'); add('fill', '', 'Lowest to highest'); }
  if (vis.length) add('', 'var(--new)', 'Earlier years, older is paler');
}
function read(chosen){
  const r = $('read'); r.textContent = ''; $('readDay').textContent = '';
  if (!G || cross === null) { r.append(el('span', 'full', 'Slide over the graph to read a day. Tap a line to pick its year.')); return; }
  const s = C.sl[cross], n = Y.slotDay(s, p.y), b = C.band[cross], dayFig = !adds() && p.kind === 'month';
  $('readDay').textContent = `${n === null ? '' : WD[new Date(n * Y.DAY).getUTCDay()] + ' '}${s.d} ${MON[s.m - 1]}${cross > C.upto && has(C.mine[cross]) ? ', forecast' : ''}`;
  const cell = (v, t) => { const d = el('div'); d.append(el('b', '', show(S.k, v, dayFig)), t); r.append(d); };
  cell(C.mine[cross], label(p.y));
  if (chosen) cell(chosen.draw[cross], label(chosen.y)); 
  if (b) { cell(b.avg, 'average'); cell(b.hi.v, `highest, ${label(b.hi.y)}`); if (!chosen) cell(b.lo.v, `lowest, ${label(b.lo.y)}`); }
}
{ // touch: slide = read a day, tap = pick the nearest line
  let down = null;
  const pos = e => { const r = $('chart').getBoundingClientRect(), k = G.W / r.width; return {x:(e.clientX - r.left) * k, y:(e.clientY - r.top) * k}; };
  const move = e => { if (!G) return; const i = Math.max(0, Math.min(G.n - 1, Math.round((pos(e).x - G.L) / (G.W - G.L - G.R) * (G.n - 1)))); if (i !== cross) { cross = i; chart(); } };
  $('chart').addEventListener('pointerdown', e => { down = {x:e.clientX, y:e.clientY}; move(e); });
  $('chart').addEventListener('pointermove', e => { if (down || e.pointerType === 'mouse') move(e); });
  addEventListener('pointercancel', () => { down = null; });
  addEventListener('pointerup', e => {
    if (!down) return; const tap = Math.hypot(e.clientX - down.x, e.clientY - down.y) < 8; down = null;
    if (!tap || !G || !e.target.closest?.('#chart')) return;
    const q = pos(e); let best = null;
    for (const o of G.vis) if (has(o.draw[cross])) { const d = Math.abs(G.y(o.draw[cross]) - q.y); if (d < 16 && (!best || d < best.d)) best = {d, y:o.y}; }
    if (best) pick(best.y, true);
  });
}
function pick(y, stay){ sel = sel === y && !stay ? null : y; chart(); chips(); ranks(); }
function chips(){
  const box = $('years'), left = box.scrollLeft; box.textContent = '';
  for (const o of C.years) {
    const b = el('button', 'chip year' + (o.hidden ? ' off' : '')), i = el('i'); i.style.background = o.y === sel ? 'currentColor' : mix(o);
    b.append(i, label(o.y)); b.setAttribute('aria-pressed', o.y === sel);
    b.onclick = () => { if (o.hidden) { hidden = hidden.filter(y => y !== o.y); sel = o.y; draw(); } else pick(o.y); };
    box.append(b);
  }
  box.scrollLeft = left;
  const pk = $('picked'), o = C.years.find(q => q.y === sel); pk.textContent = '';
  if (!o) { pk.append(el('span', 'mute', C.years.length ? (hidden.length ? 'Tap a crossed-out year to bring it back.' : 'Tap a year to highlight or hide it.') : 'KNMI has no earlier years for this station.')); return; }
  const t = el('span'); t.append(el('b', '', label(o.y) + ' '), has(o.stat) ? `${show(S.k, o.stat)}${C.done ? '' : ' at this point'}, ${diffText(S.k, o.stat - C.value, label(p.y))}${!C.done && has(o.whole) ? `. Whole ${p.kind}: ${show(S.k, o.whole)}` : ''}` : has(o.whole) ? `Whole ${p.kind}: ${show(S.k, o.whole)}` : 'Too many days are missing');
  const h = el('button', 'btn', 'Hide'); h.onclick = () => { hidden.push(o.y); sel = null; draw(); };
  pk.append(t, h);
}
function ranks(){
  const box = $('ranks'); box.textContent = '';
  const l = C.years.filter(o => !o.hidden && has(o.stat)).map(o => ({y:o.y, v:o.stat})); $('rankCard').hidden = !l.length || !has(C.value); if ($('rankCard').hidden) return;
  l.push({y:p.y, v:C.value, me:true}); l.sort((a, b) => b.v - a.v);
  const lo = l[l.length - 1].v, hi = l[0].v, at = v => hi === lo ? 50 : 4 + 92 * (v - lo) / (hi - lo);
  $('rankWhat').textContent = `${MEASURES[S.k].high} first${C.done ? '' : `, up to ${dm(Y.slotDay(C.sl[C.upto], p.y))}`}`;
  l.forEach((o, i) => {
    const r = el('button', 'rank' + (o.me ? ' me' : o.y === sel ? ' sel' : '')), t = el('span', 't'), u = el('u'), d = el('i');
    u.style.left = at(C.avg) + '%'; d.style.left = at(o.v) + '%'; t.append(u, d);
    r.append(el('span', 'mute small', String(i + 1)), el('span', 'y', label(o.y)), t, el('span', 'v', show(S.k, o.v)));
    if (o.me) r.disabled = true; else r.onclick = () => pick(o.y); r.style.color = 'inherit'; box.append(r);
  });
  box.append(el('p', 'small mute', 'The small line marks the average of the earlier years.'));
}
let stripeAt = null;
function stripes(){
  const a = C.all; $('stripeCard').hidden = a.length < 15; if (a.length < 15) return;
  const m = a.reduce((s, o) => s + o.v, 0) / a.length, sd = Math.sqrt(a.reduce((s, o) => s + (o.v - m) ** 2, 0) / a.length) || 1;
  $('stripeTitle').textContent = `Every year since ${label(a[0].y)}`;
  const box = $('stripes'); box.textContent = ''; box.setAttribute('aria-label', `One stripe per year, ${label(a[0].y)} to ${label(a[a.length - 1].y)}`);
  // years in between that miss too many days stay grey, so the time axis is true
  const by = new Map(a.map(o => [o.y, o]));
  for (let y = a[0].y; y <= a[a.length - 1].y; y++) {
    const i = el('i'), o = by.get(y); i.dataset.y = y;
    if (o) { const z = Math.max(-1, Math.min(1, (o.v - m) / sd / 2)), q = Math.round(Math.abs(z) * 100);
      i.style.background = temp(S.k) ? `color-mix(in oklab, ${z > 0 ? 'light-dark(#b3261e,#f0604f)' : 'light-dark(#1f5fae,#4d94e8)'} ${q}%, light-dark(#eceae6,#39444a))` : `color-mix(in oklab, light-dark(#14507f,#8cc4f5) ${Math.round((z + 1) * 50)}%, light-dark(#e3ebf0,#26343c))`;
    } else i.style.background = 'var(--track)';
    box.append(i);
  }
  $('ends').textContent = ''; $('ends').append(el('span', '', label(a[0].y)), el('span', '', label(a[a.length - 1].y)));
  $('stripeKey').textContent = temp(S.k) ? 'Red is warmer, blue is colder than the average of all these years.' : `The stronger the blue, the ${{RH:'wetter', SQ:'sunnier', FG:'windier'}[S.k]} the year.`;
  stripeRead(stripeAt);
}
function stripeRead(y){
  const a = C.all, o = a.find(q => q.y === y), M = MEASURES[S.k]; stripeAt = o ? y : null;
  document.querySelectorAll('#stripes i').forEach(i => i.classList.toggle('on', +i.dataset.y === stripeAt));
  const t = $('stripeRead'); t.textContent = '';
  const w = o || a.find(q => q.y === p.y); if (!w) { t.textContent = 'Slide over the stripes to read a year.'; return; }
  const h = 1 + a.filter(q => q.v > w.v).length, l = 1 + a.filter(q => q.v < w.v).length, hi = h <= l;
  const r = Math.min(h, l); t.append(el('b', '', label(w.y)), ` ${show(S.k, w.v)}, ${r === 1 ? '' : nth(r) + ' '}${hi ? M.high : M.low} of ${a.length}`);
}
$('stripes').addEventListener('pointerdown', e => stripeTouch(e)); $('stripes').addEventListener('pointermove', e => { if (e.pressure || e.pointerType === 'mouse') stripeTouch(e); });
function stripeTouch(e){ const r = $('stripes').getBoundingClientRect(), k = $('stripes').children, i = k[Math.max(0, Math.min(k.length - 1, Math.floor((e.clientX - r.left) / r.width * k.length)))]; if (i) stripeRead(+i.dataset.y); }

// ---------- this day ----------
const VERB = {TX:'Warmest', TN:'Coldest', RH:'Most rain', SQ:'Most sun', FG:'Most wind'};
function drawDay(){
  controls();
  const {list, rec} = Y.thisDay(st, day.m, day.d, fc, today()), name = `${day.d} ${MON[day.m - 1]}`;
  const past = list.filter(o => !o.est && has(o.TG)), now = list[0] && list[0].y === Y.parts(today()).y ? list[0] : null, ten = past.filter(o => o !== now).slice(0, 10);
  $('daySay').textContent = !past.length ? (busy ? 'Getting the figures…' : 'No figures yet.')
    : now && has(now.TG) && ten.length ? `${name}: ${now.est ? 'expected ' : ''}${show('TG', now.TG)} on average, ${diffText('TG', now.TG - ten.reduce((a, o) => a + o.TG, 0) / ten.length, `in the ${ten.length} years before`)}.`
    : ten.length ? `${name} was ${show('TG', ten.reduce((a, o) => a + o.TG, 0) / ten.length)} on average in the last ${ten.length} years.` : '';
  $('recSince').textContent = past.length ? `since ${past[past.length - 1].y}` : '';
  const R = $('recs'); R.textContent = '';
  for (const k of ['TX', 'TN', 'RH', 'SQ', 'FG']) if (rec[k]) { const d = el('div'); d.append(el('b', '', show(k, rec[k][k], true)), el('span', '', `${VERB[k]}, ${rec[k].y}`)); R.append(d); }
  const box = $('dayList'), ax = $('dayAxis'), shown = (allDays ? list : list.slice(0, 11)).filter(o => has(o.TX) && has(o.TN)); box.textContent = ax.textContent = '';
  if (shown.length) {
    const lo = Math.floor(Math.min(...shown.map(o => o.TN)) / 50) * 50, hi = Math.ceil(Math.max(...shown.map(o => o.TX)) / 50) * 50, x = v => 100 * (v - lo) / (hi - lo || 1);
    for (let v = lo; v <= hi; v += hi - lo > 250 ? 100 : 50) { const s = el('span', '', show('TG', v).replace('.0', '')); s.style.left = x(v) + '%'; ax.append(s); }
    shown.forEach((o, i) => {
      const r = el('div', 'day' + (i ? '' : ' first') + (o === now ? ' now' : '') + (o.est ? ' est' : '')), t = el('span', 't'), b = el('i'), v = el('span', 'v');
      b.style.left = x(o.TN) + '%'; b.style.width = x(o.TX) - x(o.TN) + '%'; t.append(b);
      if (has(o.TG)) { const u = el('u'); u.style.left = x(o.TG) + '%'; t.append(u); }
      v.append(`${show('TN', o.TN)} – ${show('TX', o.TX)}`, el('small', '', o.est ? 'forecast' : o.RH > 0 ? show('RH', o.RH, true) + ' rain' : has(o.RH) ? 'dry' : ''));
      r.append(el('span', '', String(o.y)), t, v); box.append(r);
    });
  }
  $('dayMore').hidden = allDays || list.length <= 11;
}

// ---------- controls ----------
const options = (s, list, value) => { const key = JSON.stringify(list); if (s.dataset.key !== key) { s.dataset.key = key; s.textContent = ''; for (const [v, t] of list) { const o = el('option', '', t); o.value = v; s.append(o); } } s.value = value; };
function limits(kind = p.kind){ const last = Y.current(kind, today()), a = st.days ? Y.parts(st.start).y : Y.parts(today()).y - 10; return {last, first:a}; }
const idx = q => q.y * 12 + q.m;
function controls(){
  document.querySelectorAll('[data-tab]').forEach(b => b.setAttribute('aria-selected', b.dataset.tab === tab));
  document.querySelectorAll('[data-kind]').forEach(b => b.setAttribute('aria-pressed', b.dataset.kind === p.kind));
  document.querySelectorAll('[data-add]').forEach(b => b.setAttribute('aria-pressed', !!b.dataset.add === S.add));
  $('kinds').style.visibility = tab === 'day' ? 'hidden' : '';
  options($('station'), STATIONS.map(s => [s[0], s[1]]), S.stn); $('count').value = S.count;
  const ms = $('measures'); if (!ms.children.length) for (const k in MEASURES) { const b = el('button', 'chip', MEASURES[k].name); b.dataset.k = k; b.onclick = () => { S.k = k; save(); draw(); b.scrollIntoView({block:'nearest', inline:'center'}); }; ms.append(b); }
  for (const b of ms.children) b.setAttribute('aria-pressed', b.dataset.k === S.k);
  const {last, first} = limits(), ys = []; for (let y = last.y; y >= first; y--) ys.push([y, label(y)]);
  $('part').hidden = p.kind === 'year';
  options($('part'), p.kind === 'month' ? MON.map((m, i) => [i + 1, m]) : [3, 6, 9, 12].map(m => [m, SEASON[m]]), p.m); options($('yr'), ys, p.y);
  $('prev').disabled = p.y <= first && p.m <= 3; $('next').disabled = idx(p) >= idx(last);
  options($('dm'), MON.map((m, i) => [i + 1, m]), day.m); options($('dd'), Array.from({length:Y.dim(2024, day.m)}, (_, i) => [i + 1, String(i + 1)]), day.d);
  const age = Math.max(store.get('got' + S.stn, 0), 0), l = Y.lastDay(st);
  $('age').textContent = l === null ? '' : `Newest day from KNMI: ${dm(l)} ${Y.parts(l).y}${age ? '' : ', saved with the app'}.`;
}
function go(q){ const {last, first} = limits(q.kind); if (idx(q) > idx(last)) q = {...last}; if (q.y < first) q.y = first; p = q; cross = null; sel = null; hidden = []; draw(); }
$('prev').onclick = () => go(Y.step(p, -1)); $('next').onclick = () => go(Y.step(p, 1));
$('part').onchange = e => { const m = +e.target.value, {last} = limits(); go({kind:p.kind, y:idx({y:p.y, m}) > idx(last) ? p.y - 1 : p.y, m}); };
$('yr').onchange = e => go({kind:p.kind, y:+e.target.value, m:p.m});
document.querySelectorAll('[data-kind]').forEach(b => b.onclick = () => {
  S.kind = b.dataset.kind; save();
  const t = today(), isNow = JSON.stringify(p) === JSON.stringify(Y.current(p.kind, t)); // stay in the time you were looking at
  go(isNow ? Y.current(S.kind, t) : S.kind === 'month' ? {kind:'month', y:p.y, m:p.m} : Y.current(S.kind, Y.num(p.y, p.m, 1)));
});
document.querySelectorAll('[data-add]').forEach(b => b.onclick = () => { S.add = !!b.dataset.add; save(); draw(); });
$('count').onchange = e => { S.count = +e.target.value; save(); hidden = []; draw(); };
$('station').onchange = async e => { S.stn = +e.target.value; save(); sel = cross = null; hidden = []; say(''); loading = load(); await loading; draw(); refresh(false); };
const moveDay = d => { day = Y.parts(Y.num(2024, day.m, day.d) + d); drawDay(); }; // 2024: a leap year, so 29 February takes part
$('dprev').onclick = () => moveDay(-1); $('dnext').onclick = () => moveDay(1);
$('dd').onchange = e => { day.d = +e.target.value; drawDay(); };
$('dm').onchange = e => { day.m = +e.target.value; day.d = Math.min(day.d, Y.dim(2024, day.m)); drawDay(); };
$('dayMore').onclick = () => { allDays = true; drawDay(); };
function showTab(t, push){ tab = t; $('v-compare').hidden = t !== 'compare'; $('v-day').hidden = t !== 'day'; if (push) history.pushState({tab:t}, ''); scrollTo(0, 0); draw(); }
document.querySelectorAll('[data-tab]').forEach(b => b.onclick = () => { if (b.dataset.tab === tab) return; if (b.dataset.tab === 'compare' && history.state?.tab === 'day') history.back(); else showTab(b.dataset.tab, true); });
addEventListener('popstate', () => showTab(history.state?.tab || 'compare'));
let width = innerWidth; addEventListener('resize', () => { if (innerWidth !== width) { width = innerWidth; if (tab === 'compare' && C) chart(); } });
document.addEventListener('visibilitychange', () => {
  if (document.hidden) return;
  if (today() !== seenDay) { // a new day: move along when the screen showed "now"
    if (JSON.stringify(p) === JSON.stringify(Y.current(p.kind, seenDay))) p = Y.current(p.kind, today());
    const o = Y.parts(seenDay); if (o.m === day.m && o.d === day.d) day = Y.parts(today());
    seenDay = today(); cross = null; draw();
  }
  refresh(false);
});

// ---------- update check (same approach as the other apps in this repo) ----------
const BUILD = parseInt('__BUILD__', 10) || 0; // filled in by the Android build
async function checkUpdate(manual){
  const out = $('updResult');
  if (!BUILD) { if (manual) out.textContent = 'Update check works in the Android app.'; return; }
  if (manual) out.textContent = 'Checking…';
  try {
    // All weerjaren-N tags in one call (a releases page can fill up with the other apps' builds).
    const j = await http('https://api.github.com/repos/zonnestralen/trailmap/git/matching-refs/tags/weerjaren-');
    const n = Math.max(0, ...j.map(r => /^refs\/tags\/weerjaren-(\d+)$/.exec(r.ref || '')).filter(Boolean).map(m => +m[1]));
    if (n > BUILD) {
      const url = `https://github.com/zonnestralen/trailmap/releases/download/weerjaren-${n}/Weerjaren.apk`;
      const html = `Build ${n} is available (you have ${BUILD}). <a href="${url}" target="_blank" rel="noopener">Download Weerjaren.apk</a>`;
      out.innerHTML = html; $('upd').innerHTML = html; $('upd').hidden = false;
      if (!manual) updPopup({title:'Update available', text:`Weerjaren build ${n} is ready (you have ${BUILD}).`, url, install:'Install', later:'Later'});
    } else if (manual) out.textContent = `You're on the latest build (${BUILD}).`;
  } catch (e) { if (manual) out.textContent = 'Could not reach GitHub. Try again later.'; }
}
$('updCheck').addEventListener('click', e => { e.preventDefault(); checkUpdate(true); });

// ---------- update pop-up on open (same snippet in every app of this repo) ----------
// Checks silently each time the app opens or comes back to the front (at most every 30 min);
// shows a pop-up once per app session when a newer build is on GitHub.
let updPopShown = false, updLastAuto = 0;
function updPopup(o){ // o: {title, text, url, install, later}
  if (updPopShown || document.getElementById('updPop')) return;
  updPopShown = true;
  const d = document.createElement('div'); d.id = 'updPop';
  d.style.cssText = 'position:fixed;inset:0;z-index:2147483000;background:rgba(0,0,0,.55);display:flex;align-items:center;justify-content:center;padding:24px';
  d.innerHTML = '<div style="background:#13233a;color:#eaf1fa;border-radius:14px;padding:18px 18px 14px;max-width:340px;width:100%;font:15px/1.45 system-ui,-apple-system,sans-serif;box-shadow:0 10px 34px rgba(0,0,0,.5)">'
    + '<div data-t style="font-weight:700;font-size:17px;margin-bottom:6px"></div><div data-x style="color:#9db0c8"></div>'
    + '<div style="display:flex;gap:10px;justify-content:flex-end;margin-top:18px">'
    + '<button data-l type="button" style="background:none;border:1px solid #233853;color:#eaf1fa;border-radius:9px;padding:9px 16px;font:inherit"></button>'
    + '<a data-i target="_blank" rel="noopener" style="background:#2370cd;color:#fff;border-radius:9px;padding:9px 18px;font:inherit;font-weight:700;text-decoration:none"></a></div></div>';
  d.querySelector('[data-t]').textContent = o.title; d.querySelector('[data-x]').textContent = o.text;
  d.querySelector('[data-l]').textContent = o.later; const a = d.querySelector('[data-i]'); a.textContent = o.install; a.href = o.url;
  const close = () => d.remove();
  d.querySelector('[data-l]').onclick = close; a.addEventListener('click', () => setTimeout(close, 300));
  d.addEventListener('click', e => { if (e.target === d) close(); });
  document.body.appendChild(d);
}
function updAuto(){ if (!BUILD || updPopShown || Date.now() - updLastAuto < 30 * 60e3) return; updLastAuto = Date.now(); checkUpdate(false); }
document.addEventListener('visibilitychange', () => { if (!document.hidden) updAuto(); });
setTimeout(updAuto, 3000);

// ---------- start ----------
(async () => { history.replaceState(null, ''); await load(); draw(); await refresh(false); })();
}
