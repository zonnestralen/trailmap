'use strict';
// Webcam TV: live cameras nearby, cast to the TV. The rules are in core.js; the TV's own page is tv/index.html.
const $ = id => document.getElementById(id), C = Core, Cap = window.Capacitor;
const TV = window.TEST_TV || (Cap?.isNativePlatform?.() ? (Cap.registerPlugin ? Cap.registerPlugin('Tv') : Cap.Plugins.Tv) : null);
const store = {get(k, d){ try { const v = localStorage.getItem('w.' + k); return v ? JSON.parse(v) : d; } catch (e) { return d; } }, set(k, v){ try { localStorage.setItem('w.' + k, JSON.stringify(v)); } catch (e) { /* full */ } }};
const el = (tag, cls, ...kids) => { const e = document.createElement(tag); if (cls) e.className = cls; for (const c of kids) if (c || c === 0) e.append(c); return e; };
const icon = p => `<svg viewBox="0 0 24 24" aria-hidden="true">${p}</svg>`;
const STAR = icon('<path d="M12 3.500l2.600 5.400 5.900.8-4.300 4.100 1 5.900-5.200-2.800-5.200 2.800 1-5.900-4.300-4.100 5.900-.8z"/>'), CAM = icon('<rect x="3" y="7" width="12" height="10" rx="2"/><path d="M15 11l6-3v8l-6-3"/>');
const visit = url => { const a = Object.assign(el('a'), {href:url, target:'_blank', rel:'noopener'}); document.body.append(a); a.click(); a.remove(); };

/** In the YouTube app, which has the cast button; in the browser only when that app is not there. */
async function youtube(id){ try { await TV.youtube({id}); } catch (e) { toast('The YouTube app is not on this phone, so this opens in the browser.'); visit('https://www.youtube.com/watch?v=' + id); } }

let cams = [], sunny = [], me = null, view = 'list', picked = '';
let favs = store.get('favs', []);
const opt = Object.assign({mins:5, sound:false, via:'app'}, store.get('opt', {}));
let tv = {ready:false, why:'', connected:false, connecting:false, name:''}, shown = null, pending = null; // shown: what the TV says; pending: waits for a connection

const all = () => [...cams, ...sunny]; // near and far; the map and the distances are only for near

// ---------- the TV ----------
function playing(){ return tv.connected && shown && shown.count && shown.state !== 'idle' ? all().find(c => c.yt === shown.yt) || shown : null; }
/** Straight from this app, or through the YouTube app with your own account there. */
const direct = () => tv.ready && opt.via !== 'youtube';
async function cast(list){
  if (!list.length) return;
  if (tv.ready && !direct()) { toast('Tap the cast button in YouTube.'); return youtube(list[0].yt); }
  if (!TV || !tv.ready) { // no direct casting on this phone: YouTube has its own cast button
    toast(tv.why === 'no-id' ? 'Direct casting is not set up yet, so this opens in YouTube. Tap the cast button there.' : 'Direct casting does not work on this phone, so this opens in YouTube.');
    return youtube(list[0].yt);
  }
  pending = C.play(list, opt.mins, opt.sound);
  if (tv.connected) return flush();
  try { await TV.choose(); } catch (e) { pending = null; toast(e.message); }
}
async function flush(){
  if (!pending || !tv.connected) return; const m = pending; pending = null;
  shown = {state:'loading', at:0, count:m.list.length, secs:m.secs, ...m.list[0]}; draw();
  send(m);
}
async function send(m){ try { await TV.send({text:JSON.stringify(m)}); } catch (e) { shown = null; draw(); toast('The TV did not answer. Try again.'); } }
async function choose(){ if (!TV || !tv.ready) return toast(tv.why === 'no-id' ? 'Direct casting is not set up yet.' : 'Direct casting works in the Android app, with Google Play services.'); try { await TV.choose(); } catch (e) { toast(e.message); } }
async function stopTv(){ pending = null; try { await TV.stop(); } catch (e) { toast(e.message); } }
function heard(s){
  const was = tv.connected; tv = {...tv, ...s};
  if (!tv.connected) { shown = null; if (!tv.connecting && s.failed) { pending = null; toast('Could not connect to the TV. Is the phone on the same Wi-Fi?'); } }
  else if (!was) { if (pending) flush(); else send({type:'ask'}); }
  draw();
}

// ---------- the screen ----------
const button = (text, main, go) => { const b = el('button', 'l-btn' + (main ? ' main' : ''), text); b.type = 'button'; b.onclick = go; return b; };
/** The two ways to the TV. The slideshow needs this app; YouTube uses the account you have there. */
function way(){
  const seg = el('div', 'l-seg'); seg.setAttribute('role', 'group'); seg.setAttribute('aria-label', 'Cast with');
  for (const [v, t] of [['app', 'This app'], ['youtube', 'YouTube app']]) { const b = el('button', '', t); b.type = 'button'; b.setAttribute('aria-pressed', opt.via === v); b.onclick = () => { opt.via = v; store.set('opt', opt); draw(); }; seg.append(b); }
  return el('div', 'way', el('span', '', 'Cast with'), seg);
}
const favCams = () => C.order(all(), favs, me).fav;
function hero(){
  const now = playing(), f = favCams(), n = [], acts = el('div', 'acts'), slides = f.length > 1;
  const show = main => button(`Slideshow of ${f.length} favourites`, main, () => cast(f));
  if (tv.connecting) n.push(el('div', 'l-num', 'Connecting'), el('p', '', 'One moment, the TV is starting.'));
  else if (now) {
    n.push(el('div', 'where', `On ${tv.name || 'your TV'}${shown.secs ? `, ${shown.at + 1} of ${shown.count}` : ''}`), el('div', 'l-num', now.town), el('p', '', shown.state === 'failed' ? 'No picture right now. The TV tries again in a minute.' : shown.state === 'loading' ? `${now.name}. The picture is coming.` : now.name));
    if (shown.count > 1) acts.append(button('Previous', false, () => send({type:'prev'})), button('Next', false, () => send({type:'next'}))); else if (slides) acts.append(show(false));
    acts.append(button('Stop', true, stopTv));
  } else {
    n.push(el('div', 'l-num', 'Pick a camera'), el('p', '', tv.connected && direct() ? `It plays on ${tv.name || 'your TV'}.` : !direct() ? 'It opens in YouTube, where you tap the cast button.' : 'Tap one and choose your TV.', slides || !direct() ? '' : ' With two or more stars you can also play a slideshow.'));
    if (tv.ready) n.push(way()); if (slides && direct()) acts.append(show(true)); if (tv.connected) acts.append(button('Disconnect', false, stopTv));
  }
  $('hero').replaceChildren(...n, ...(acts.children.length ? [acts] : []));
}
const pics = new Map(); // kept, so that pictures don't load again at every change
function picture(c){
  let p = pics.get(c.yt); if (p && Date.now() - p.at < 5 * 6e4) return p.box;
  const box = el('span', 'pic', 'no preview'), im = el('img'); im.alt = ''; im.loading = 'lazy'; im.onerror = () => im.remove();
  im.src = `https://i.ytimg.com/vi/${c.yt}/mqdefault_live.jpg?t=${Math.floor(Date.now() / 3e5)}`; box.append(im); pics.set(c.yt, {box, at:Date.now()}); return box;
}
// ---------- sunny places: local time and weather ----------
let air = {at:0, tried:0, by:{}}; // by camera; weather older than two hours is not shown
const there = c => { const w = Date.now() - air.at < 72e5 && air.by[c.id]; return [w && !w.day ? `${C.clock(c.tz, new Date())}, dark now` : C.clock(c.tz, new Date()), w && `${w.temp}°, ${w.text}`].filter(Boolean).join(', '); };
async function weather(){
  if (!sunny.length || Date.now() - air.at < 9e5 || Date.now() - air.tried < 3e4) return; air.tried = Date.now(); const list = sunny;
  try {
    const r = await fetch(`https://api.open-meteo.com/v1/forecast?latitude=${list.map(c => c.at[0])}&longitude=${list.map(c => c.at[1])}&current=temperature_2m,is_day,weather_code`, {signal:AbortSignal.timeout(15000)}), w = r.ok && C.weather(await r.json(), list.length);
    if (w) { air = {at:Date.now(), tried:Date.now(), by:Object.fromEntries(list.map((c, i) => [c.id, w[i]]))}; tick(); }
  } catch (e) { /* only the time is shown */ }
}
const tick = () => { for (const e of document.querySelectorAll('.there')) { const c = sunny.find(c => c.id === e.dataset.id); if (c) e.textContent = there(c); } };
setInterval(() => { if (!document.hidden) { tick(); weather(); } }, 20000);
function local(c){ const e = el('span', 'there', there(c)); e.dataset.id = c.id; return e; }
function card(c, pic){
  const on = favs.includes(c.id), go = el('button', 'go', pic || picture(c), el('span', 'txt', el('b', '', c.town), el('span', '', c.name), c.tz && local(c), el('span', '', [me && !c.tz && C.far(C.metres(me, c.at)), c.by].filter(Boolean).join(', ')))), star = el('button', 'l-icon star');
  go.type = star.type = 'button'; go.setAttribute('aria-label', `Play ${c.town}, ${c.name} on the TV`); go.onclick = () => cast([c]);
  star.innerHTML = STAR; star.setAttribute('aria-label', `Favourite: ${c.town}, ${c.name}`); star.setAttribute('aria-pressed', on);
  star.onclick = () => { favs = on ? favs.filter(x => x !== c.id) : [...favs, c.id]; store.set('favs', favs); draw(); };
  return el('article', 'cam' + (playing()?.yt === c.yt ? ' now' : ''), go, star);
}
function draw(){
  hero(); $('castBtn').classList.toggle('on', tv.connected); $('castBtn').setAttribute('aria-label', tv.connected ? 'Connected to ' + (tv.name || 'the TV') : 'Choose a TV');
  for (const b of $('view').children) b.setAttribute('aria-pressed', b.dataset.v === view);
  $('list').hidden = view !== 'list'; $('mapBox').hidden = view !== 'map'; $('foot').hidden = view !== 'list';
  const fav = favCams(), {rest} = C.order(cams, favs, me), far = sunny.filter(c => !favs.includes(c.id));
  if (view === 'list') $('list').replaceChildren(...(fav.length ? [el('h2', '', 'Favourites'), ...fav.map(c => card(c))] : []), ...(rest.length ? [el('h2', '', me ? 'Nearest first' : 'All cameras'), ...rest.map(c => card(c))] : []), ...[['Sunny places', far.filter(c => !c.lively)], ['Lively', far.filter(c => c.lively)]].flatMap(([t, l]) => l.length ? [el('h2', '', t), ...l.map(c => card(c))] : []));
  else drawMap();
  $('foot').textContent = me ? '' : 'Without your location the cameras are not sorted by distance.';
}
let tt; function toast(t){ $('toast').textContent = t; $('toast').classList.add('on'); clearTimeout(tt); tt = setTimeout(() => $('toast').classList.remove('on'), 4500); }

// ---------- the map ----------
let map, pins, mine;
function drawMap(){
  if (!map) {
    map = L.map('map', {zoomControl:false, attributionControl:false, minZoom:7, maxZoom:18, maxBounds:[[50.4, 2.8], [53.9, 7.6]]});
    L.control.attribution({prefix:false}).addAttribution('© Kadaster').addTo(map);
    L.tileLayer('https://service.pdok.nl/brt/achtergrondkaart/wmts/v2_0/standaard/EPSG:3857/{z}/{x}/{y}.png', {maxZoom:18, minZoom:6}).addTo(map);
    pins = L.layerGroup().addTo(map); map.fitBounds(cams.map(c => c.at), {padding:[36, 36]});
    map.on('click', () => { picked = ''; drawMap(); }); map.on('zoomend', drawMap);
    new ResizeObserver(() => map.invalidateSize({animate:false})).observe($('map'));
  }
  pins.clearLayers();
  // cameras close together share one mark until you zoom in
  const groups = []; for (const c of cams) { const p = map.latLngToContainerPoint(c.at), g = groups.find(g => Math.hypot(g.p.x - p.x, g.p.y - p.y) < 34); if (g) g.cams.push(c); else groups.push({p, cams:[c]}); }
  for (const g of groups) { const one = g.cams.length === 1 || map.getZoom() >= 18, c = g.cams[0], label = one ? `${c.town}, ${c.name}` : `${g.cams.length} cameras in ${c.town}`;
    L.marker(c.at, {title:label, alt:label, icon:L.divIcon({className:'pin' + (g.cams.some(x => x.id === picked) ? ' sel' : ''), html:`<i>${one ? CAM : g.cams.length}</i>`})}).on('click', () => { if (one) { picked = c.id; drawMap(); } else map.fitBounds(g.cams.map(x => x.at), {padding:[60, 60], maxZoom:18}); }).addTo(pins); }
  if (me) { mine ||= L.marker(me, {interactive:false, keyboard:false, icon:L.divIcon({className:'me', iconSize:[20, 20]})}).addTo(map); mine.setLatLng(me); }
  const c = cams.find(c => c.id === picked); $('mapCard').replaceChildren(...(c ? [card(c)] : []));
}
for (const b of $('view').children) b.onclick = () => { view = b.dataset.v; draw(); };

// ---------- the list of cameras ----------
// The app carries a list and fetches the newest one, because a camera gets a new address when its owner restarts the stream.
const LIVE = 'https://raw.githubusercontent.com/zonnestralen/trailmap/main/webcamtv/cams.json';
let asked = 0, ownN = 0; // ownN: the number of the app's own list; raise n in cams.json with every change
async function renew(){
  if (Date.now() - asked < 6 * 36e5) return; asked = Date.now();
  try { const r = await fetch(window.TEST_LIVE || LIVE, {cache:'no-store', signal:AbortSignal.timeout(15000)}), d = await r.json(); if (r.ok && C.good(d) && (d.n || 0) >= ownN) { d.sunny ??= sunny; store.set('cams', {...d, build:BUILD}); cams = d.cams; sunny = C.sunny(d); draw(); weather(); } }
  catch (e) { asked = 0; /* no connection, or not published yet: the list on the phone stays */ }
}
async function load(){ const own = await (await fetch('cams.json')).json(), kept = store.get('cams', null); ownN = own.n || 0; const d = C.good(kept) && kept.build === BUILD ? kept : own; cams = d.cams; sunny = C.sunny(d); }

const found = p => { const at = [p.coords.latitude, p.coords.longitude]; store.set('last', at.map(v => +v.toFixed(2))); if (me && C.metres(me, at) < 500) return; me = at; draw(); };
/** First the quick way, by Wi-Fi and masts; when that gives nothing, by GPS. */
function locate(){ navigator.geolocation?.getCurrentPosition(found, e => { if (e.code !== 1) navigator.geolocation.getCurrentPosition(found, () => {}, {enableHighAccuracy:true, maximumAge:6e5, timeout:60000}); }, {maximumAge:6e5, timeout:8000}); }

// ---------- settings and the back key ----------
function drawOpt(){ $('two').hidden = !tv.ready; $('oSound').checked = opt.sound; $('mins').replaceChildren(...[1, 3, 5, 10].map(m => { const b = el('button', '', m + ' min'); b.type = 'button'; b.setAttribute('aria-pressed', opt.mins === m); b.onclick = () => { opt.mins = m; store.set('opt', opt); drawOpt(); }; return b; })); }
$('oSound').onchange = () => { opt.sound = $('oSound').checked; store.set('opt', opt); };
$('castBtn').onclick = choose;
$('gear').onclick = () => { drawUpdate(); drawOpt(); history.pushState({dlg:'set'}, ''); $('set').showModal(); };
for (const id of ['set', 'updDlg']) $(id).addEventListener('close', () => { if (history.state?.dlg === id) history.back(); });
addEventListener('popstate', e => { for (const id of ['set', 'updDlg']) if ($(id).open && e.state?.dlg !== id) $(id).close(); });
document.addEventListener('visibilitychange', () => { if (!document.hidden) { draw(); locate(); renew(); weather(); if (tv.connected) send({type:'ask'}); } });

// ---------- start ----------
addEventListener('DOMContentLoaded', async () => {
  history.replaceState(null, ''); me = store.get('last', null); await load(); draw(); locate(); renew(); weather();
  if (!TV) return;
  TV.addListener('tv', heard); TV.addListener('said', m => { try { const s = JSON.parse(m.text); if (s.type === 'state') { shown = s; draw(); } } catch (e) { /* not ours */ } });
  try { heard(await TV.status()); } catch (e) { /* stays not ready */ }
});
