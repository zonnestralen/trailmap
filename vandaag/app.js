'use strict';
const $ = id => document.getElementById(id);
const BUILD = parseInt('__BUILD__', 10) || 0; // filled in by the Android build
const N = window.MOCK || window.Capacitor?.Plugins?.Vandaag;
const HALF = ['charge', 'dansrooster'], TILES = ['spits', 'luchtig', 'charge', 'dansrooster', 'klimaat']; // order on screen
let apps = [], tiles = {}, icons = {}, busy = new Set(), checked = 0, checkFailed = '', jobs = {}, may = true, asked = 0;
let hidden = JSON.parse(localStorage.hidden || '[]');

const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; }; // text from other apps only ever goes in as text
const app = id => apps.find(a => a.id === id) || {id, name:id, build:-1, newest:0};
const newer = a => a.build >= 0 && a.newest > a.build;
const clock = ms => new Date(ms).toLocaleTimeString('nl-NL', {hour:'2-digit', minute:'2-digit', hour12:false});
const since = ms => new Date(ms).toDateString() === new Date().toDateString() ? clock(ms) : new Date(ms).toLocaleDateString('en-GB', {weekday:'short', day:'numeric', month:'short'});

// ---------- tiles ----------
function big(value) { // "52 min" gets a small unit
  const m = /^(\S+) (min|kWh)$/.exec(value), b = el('span', 'big', m ? m[1] : value); if (m) b.append(el('small', '', m[2])); return b;
}

function bars(b) {
  const box = el('div', 'chart'), row = el('div', 'barsbox'), v = b.v || [], top = Math.max(2, ...v.map(x => x || 0)); // a drizzle stays low
  const wet = v.filter(x => x > 0).length; row.setAttribute('role', 'img'); row.setAttribute('aria-label', wet ? `Most: ${Math.max(...v.map(x => x || 0))} ${b.unit}` : 'No rain');
  for (const x of v) { const i = el('i', x == null ? 'u' : ''); if (x != null) i.style.height = (x > 0 ? Math.max(7, x / top * 100) : 0) + '%'; row.append(i); }
  const hours = el('div', 'hours'); for (let k = 0; k <= 3; k++) hours.append(el('span', '', clock((b.from + b.step * v.length * k / 3) * 1000)));
  box.append(row, hours); return box;
}

function rows(list) {
  const box = el('div', 'rows');
  for (const r of list) {
    if (r.part == null) { const d = el('div', '', r.name); d.append(el('span', 'two', r.value)); box.append(d); continue; }
    const d = el('div', 'r ' + (r.level || '')), m = el('span', 'm'), i = el('i'); i.style.width = r.part * 100 + '%'; m.append(i);
    d.append(el('span', '', r.name), m, el('em', '', r.value)); box.append(d);
  }
  return box;
}

function tile(id) {
  const a = app(id), s = tiles[id] || {}, t = s.tile, b = el('button', 'tile' + (HALF.includes(id) ? ' half' : '')); b.type = 'button'; b.dataset.id = id;
  const lab = el('div', 'lab'); if (icons[id]) { const i = el('img'); i.src = icons[id]; i.alt = ''; lab.append(i); }
  lab.append(el('span', '', t?.label || a.name)); b.append(lab);
  const ask = (text, cta, go) => { b.append(el('p', '', text), el('span', 'cta', cta)); b.onclick = go; return b; };
  if (a.build < 0 || s.state === 'missing') return ask(`${a.name} is not on this phone.`, 'Install', openUpdates);
  if (s.state === 'old') return ask(newer(a) ? `Update ${a.name} to see it here.` : `${a.name} can't show itself here yet.`, newer(a) ? 'Update' : 'Open', newer(a) ? openUpdates : () => N.open({id}));
  b.onclick = () => N.open({id});
  if (!t) {
    if (s.error) b.append(el('p', 'err', s.error)); else b.append(el('div', 'wait'), el('div', 'wait'));
    return b;
  }
  b.classList.add(t.level || 'none');
  const late = Date.now() - t.at > 20 * 6e4; if (late) lab.append(el('time', '', since(t.at)));
  if (Date.now() - t.at > 3 * 36e5) b.classList.add('old');
  const top = el('div', 'top'); if (t.value && HALF.includes(id)) top.append(big(t.value)); top.append(el('b', '', HALF.includes(id) ? t.title.replace(' · ', '\n') : t.title)); if (t.value && !HALF.includes(id)) top.append(big(t.value)); b.append(top);
  if (t.text) b.append(el('p', '', t.text));
  if (t.extra) b.append(el('p', 'x', t.extra));
  if (t.bars && t.bars.v?.some(x => x > 0)) b.append(bars(t.bars)); // a dry day needs no graph
  if (t.rows?.length) b.append(rows(t.rows));
  if (t.nights?.length) { const n = el('div', 'nights'); for (const x of t.nights) { const c = el('span', x.on ? 'on' : '', x.name); c.setAttribute('aria-label', `${x.name}: ${x.on ? 'charge ' + x.value : 'no charging'}`); n.append(c); } b.append(n); }
  if (s.error) b.append(el('p', 'err', `Not refreshed: ${s.error}`));
  return b;
}

function drawTiles() {
  const had = document.activeElement?.dataset?.id;
  $('tiles').replaceChildren(...TILES.filter(id => !hidden.includes(id)).map(tile));
  if (had) $('tiles').querySelector(`[data-id="${had}"]`)?.focus({preventScroll:true});
  // one half tile on its own gets the whole width
  const h = [...document.querySelectorAll('.tile.half')]; if (h.length === 1) h[0].classList.remove('half');
}

async function refresh() {
  asked = Date.now(); $('reload').classList.add('busy');
  await Promise.all(TILES.filter(id => !hidden.includes(id) && app(id).build >= 0 && !busy.has(id)).map(async id => {
    busy.add(id);
    try { tiles[id] = await N.tile({id}); } catch (e) { tiles[id] = {...tiles[id], error:e.message}; }
    busy.delete(id); drawTiles();
  }));
  if (!busy.size) $('reload').classList.remove('busy');
}

// ---------- apps ----------
const pic = a => { const p = el('span', 'pic'); if (icons[a.id]) { const i = el('img'); i.src = icons[a.id]; i.alt = ''; p.append(i); } else p.textContent = a.name[0]; return p; };

function drawApps() {
  const list = apps.filter(a => a.id !== 'vandaag');
  $('apps').replaceChildren(...[...list.filter(a => a.build >= 0), ...list.filter(a => a.build < 0)].map(a => {
    const b = el('button', 'app' + (a.build < 0 ? ' miss' : '')); b.type = 'button'; b.append(pic(a), el('span', '', a.name));
    if (newer(a)) b.append(el('i', 'dot'));
    b.setAttribute('aria-label', a.name + (a.build < 0 ? ', not installed' : newer(a) ? ', update ready' : ''));
    b.onclick = a.build < 0 ? openUpdates : () => N.open({id:a.id}); return b;
  }));
}

async function loadIcons() {
  await Promise.all(apps.filter(a => a.build >= 0).map(async a => { try { const i = await N.icon({id:a.id}); if (i.src) icons[a.id] = i.src; } catch (e) { /* the first letter stays */ } }));
  drawTiles(); drawApps(); drawUpdates();
}

// ---------- updates ----------
const running = () => Object.values(jobs).some(j => ['wait', 'download', 'install', 'ask'].includes(j.state));
const SAY = {wait:'Waiting for its turn', install:'Installing…', ask:'Confirm it in the window of Android', done:'Updated'};

function drawUpdates() {
  const ready = apps.filter(newer), n = ready.length;
  $('upd').hidden = !n; $('updText').textContent = n === 1 ? `${ready[0].name} has an update` : `${n} updates are ready`;
  $('all').hidden = !n && !running(); $('all').disabled = running() || !may; $('all').textContent = running() ? 'Updating…' : n === 1 ? `Update ${ready[0].name}` : `Update all ${n} apps`;
  $('allow').hidden = may;
  $('uState').textContent = checkFailed ? `Could not check for new builds: ${checkFailed}.` : !checked ? 'Checking for new builds…' : `${n ? '' : 'Everything is up to date. '}Checked ${since(checked) === clock(checked) ? 'at ' : ''}${since(checked)}.`;
  const group = (title, list) => { if (!list.length) return []; const c = el('div', 'card'); c.append(...list.map(line)); return [el('h2', '', title), c]; };
  const busyOr = a => newer(a) || jobs[a.id] && jobs[a.id].state !== 'done' && a.build >= 0;
  $('uList').replaceChildren(...group('Ready', apps.filter(busyOr)), ...group('Up to date', apps.filter(a => a.build >= 0 && !busyOr(a))), ...group('Not on this phone', apps.filter(a => a.build < 0)));
}

function line(a) {
  const j = jobs[a.id], on = j && ['wait', 'download', 'install', 'ask'].includes(j.state), d = el('div', 'u'), mid = el('div'); d.dataset.id = a.id;
  mid.append(el('strong', '', a.name));
  mid.append(j?.state === 'failed' ? el('small', 'bad', j.message) : el('small', '', on ? (j.state === 'download' ? `Downloading, ${j.percent}%` : SAY[j.state]) : a.build < 0 ? 'Not installed' : newer(a) ? `Build ${a.build || '?'}, new is ${a.newest}` : (j?.state === 'done' ? 'Updated to build ' : 'Build ') + (a.build || '?')));
  d.append(pic(a), mid);
  if (!on && a.newest && (a.build < 0 || newer(a))) { const b = el('button', 'btn', a.build < 0 ? 'Install' : j?.state === 'failed' ? 'Try again' : 'Update'); b.type = 'button'; b.disabled = !may; b.setAttribute('aria-label', `${b.textContent} ${a.name}`); b.onclick = () => install([a]); d.append(b); }
  if (on && j.state === 'download') { const p = el('progress'); p.max = 100; p.value = j.percent; p.setAttribute('aria-label', a.name); d.append(p); }
  return d;
}

async function install(list) {
  for (const a of list) jobs[a.id] = {state:'wait'}; drawUpdates();
  for (const a of list) try { await N.install({id:a.id, build:a.newest}); } catch (e) { jobs[a.id] = {state:'failed', message:e.message}; }
  drawUpdates();
}

async function check() {
  if (!BUILD && !window.MOCK) return;
  try { const r = await N.check(); apps = r.apps; checked = r.checked; checkFailed = ''; } catch (e) { checkFailed = e.message; }
  drawApps(); drawTiles(); drawUpdates();
}

async function permission() { try { may = (await N.allowed()).allowed; } catch (e) { may = true; } drawUpdates(); }

// ---------- screens ----------
function show(id) { const d = $(id); if (d.open) return; history.pushState({dlg:id}, ''); d.showModal(); d.focus(); d.scrollTop = 0; }
for (const id of ['updates', 'set']) $(id).addEventListener('close', () => { if (history.state?.dlg === id) history.back(); });
addEventListener('popstate', () => { for (const d of document.querySelectorAll('dialog[open]')) if (history.state?.dlg !== d.id) d.close(); });
function openUpdates() { if ($('set').open) { $('set').close(); setTimeout(openUpdates, 150); return; } permission(); drawUpdates(); show('updates'); }
$('upd').onclick = openUpdates; $('toUpd').onclick = openUpdates; $('gear').onclick = () => show('set');
$('uClose').onclick = () => $('updates').close(); $('sClose').onclick = () => $('set').close();
$('pin').onclick = async () => { try { await N.pin(); } catch (e) { $('pinMsg').textContent = e.message; } };
$('all').onclick = () => install(apps.filter(newer)); $('allowGo').onclick = () => { localStorage.allowing = Date.now(); N.allow(); }; // Android closes Vandaag when the switch goes on
$('reload').onclick = () => { refresh(); check(); };

const dark = matchMedia('(prefers-color-scheme:dark)');
function theme() {
  const t = localStorage.theme || 'auto'; $('theme').value = t;
  if (t === 'auto') delete document.documentElement.dataset.theme; else document.documentElement.dataset.theme = t;
  const d = t === 'dark' || t === 'auto' && dark.matches; N?.bars?.({dark:d, colour:d ? '#121418' : '#f2f3f5'}); // --bg
}
$('theme').onchange = () => { localStorage.theme = $('theme').value; theme(); }; dark.onchange = theme;

const TILE_NAMES = {spits:'Traffic', luchtig:'Rain', charge:'Charging', dansrooster:'Next dance lesson', klimaat:'Condensation'};
for (const id of TILES) {
  const r = el('div', 'row'), l = el('label', '', TILE_NAMES[id]), c = el('input'); l.htmlFor = c.id = 'show-' + id; c.type = 'checkbox'; c.setAttribute('role', 'switch'); c.checked = !hidden.includes(id);
  c.onchange = () => { hidden = c.checked ? hidden.filter(x => x !== id) : [...hidden, id]; localStorage.hidden = JSON.stringify(hidden); drawTiles(); if (c.checked) refresh(); };
  r.append(l, c); $('which').append(r);
}

const date = () => { const d = new Date(), part = o => d.toLocaleDateString('en-GB', o); $('date').textContent = `${part({weekday:'long'})} ${d.getDate()} ${part({month:'short'})}`; };

async function start() {
  date(); theme(); $('ver').textContent = BUILD ? `Vandaag build ${BUILD}` : 'Vandaag';
  if (!N) { $('tiles').replaceChildren(el('p', 'quiet', 'Vandaag works as an Android app.')); return; }
  N.addListener?.('install', async e => {
    jobs[e.id] = e;
    if (e.state === 'done') { try { const r = await N.load(); apps = r.apps; } catch (x) { /* the next check corrects it */ } drawApps(); if (TILES.includes(e.id)) refresh(); if (!icons[e.id]) loadIcons(); }
    drawUpdates();
  });
  const r = await N.load(); apps = r.apps; tiles = r.tiles; checked = r.checked; drawTiles(); drawApps(); drawUpdates();
  if (Date.now() - (localStorage.allowing || 0) < 6e5) openUpdates();
  localStorage.removeItem('allowing'); loadIcons(); refresh(); check();
}
document.addEventListener('visibilitychange', async () => {
  if (document.hidden || !N) return;
  date(); if ($('updates').open) permission();
  try { apps = (await N.load()).apps; drawApps(); drawUpdates(); } catch (e) { /* what is on screen stays */ }
  if (Date.now() - asked > 2 * 6e4) { refresh(); check(); }
});
start();
