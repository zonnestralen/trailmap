'use strict';
// Parkeren: what parking costs where you are, and around you. The rules are in core.js, the figures in tariffs.json.
const $ = id => document.getElementById(id), C = Core;
const Cap = window.Capacitor;
const plugin = n => { try { return Cap?.isNativePlatform?.() ? (Cap.registerPlugin ? Cap.registerPlugin(n) : Cap.Plugins?.[n]) : null; } catch (e) { return null; } };
const HTTPN = plugin('CapacitorHttp');
const store = {get(k, d){ try { const v = localStorage.getItem('p.' + k); return v ? JSON.parse(v) : d; } catch (e) { return d; } }, set(k, v){ try { localStorage.setItem('p.' + k, JSON.stringify(v)); } catch (e) { /* full: then it is asked again next time */ } }};
const el = (tag, cls, ...kids) => { const e = document.createElement(tag); if (cls) e.className = cls; for (const c of kids) if (c || c === 0) e.append(c); return e; };
const now = () => C.wall(Date.now());

let D = null;                 // the register
let me = null;                // {la, lo, acc}: where the phone is
let gps = 'wait';             // wait, ok, denied, off
let sel = null;               // {la, lo, spot?}: a tapped place, instead of your own
let follow = true;            // the map moves along with you
const opt = Object.assign({spots:true, permit:true}, store.get('opt', {}));

// ---------- words ----------
const euro = v => '€' + v.toFixed(2), unit = {hour:'per hour', first:'for the first hour', day:'day ticket'};
const DAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
/** A moment as a person says it: "21:00", "tomorrow 09:00", "Monday 09:00". until: 00:00 is the end of the day before. */
function when(m, until){
  const t = now(), today = Math.floor(t / C.DAY); let d = Math.floor(m / C.DAY); const min = m - d * C.DAY;
  let clock = `${String(Math.floor(min / 60)).padStart(2, '0')}:${String(min % 60).padStart(2, '0')}`;
  if (until && min === 0) { d--; clock = 'midnight'; }
  const n = d - today; return n === 0 ? clock : n === 1 ? (clock === 'midnight' ? 'midnight tomorrow' : 'tomorrow ' + clock) : `${DAYS[C.weekday(d)]} ${clock}`;
}
const hoursText = m => m < 60 ? `${m} minutes` : m % 60 ? `${(m / 60).toFixed(1).replace('.0', '')} hours` : m === 60 ? '1 hour' : `${m / 60} hours`;
const dateText = s => new Date(s + 'T12:00Z').toLocaleDateString('en-GB', {day:'numeric', month:'long', year:'numeric', timeZone:'UTC'});
const far = m => m < 1000 ? `${Math.max(10, Math.round(m / 10) * 10)} m` : `${(m / 1000).toFixed(1)} km`;

// ---------- the answer ----------
const spotAt = () => sel || me;
function say(zone, num, small, lines, more){
  const words = !/^€/.test(num), n = el('div', 'l-num' + (words ? ' words' : ''), num); if (small) n.append(el('small', '', small));
  $('hero').replaceChildren(...(zone ? [el('div', 'zone', zone)] : []), n, ...lines.filter(Boolean).map(l => typeof l === 'string' ? el('p', 'say', l) : l), ...(more || []).filter(Boolean));
}
const care = text => el('p', 'say care', text);
const button = (text, main, go) => { const b = el('button', 'l-btn' + (main ? ' main' : ''), text); b.type = 'button'; b.onclick = go; return b; };
/** Opens a page outside the app: Android's browser, or Google Maps for a route. */
const visit = url => { const a = Object.assign(document.createElement('a'), {href:url, target:'_blank', rel:'noopener'}); document.body.append(a); a.click(); a.remove(); };
const drive = (la, lo) => visit(`https://www.google.com/maps/dir/?api=1&travelmode=driving&destination=${la},${lo}`);
const back = () => sel && button(me ? 'Back to me' : 'Close', false, drop);
const acts = (...b) => { const l = b.filter(Boolean); return l.length ? el('div', 'acts', ...l) : null; };
function stay(costs){
  return el('div', 'stay', ...costs.map((c, i) => el('div', '', el('span', '', hoursText([60, 120, 240][i])), el('b', '', c === undefined ? 'too long' : c === null ? 'unknown' : c === 0 ? 'free' : euro(c)))));
}
function drawArea(a, t){
  const s = C.status(D, a, t), hol = s.holiday && care('Today is a holiday and the register has no hours for it. Check the sign.'), day = s.ticket && s.kind !== 'day' ? `Day ticket ${euro(s.ticket.price)}.` : '';
  const go = acts(back(), sel && button('Route in Google Maps', true, () => drive(sel.la, sel.lo)));
  if (s.state === 'unsure') return say(a.n, 'Check the sign', '', ['This is a paid area, but its price is not in the register.', hol], [go]);
  if (s.state === 'always') return say(a.n, 'Free', '', ['The register says you never pay here. Check the sign for a longest stay.', hol], [go]);
  if (s.state === 'free') return say(a.n, 'Free now', '', [`Paid from ${when(s.from)}${s.next ? `: ${euro(s.next.hour)} ${unit[s.next.kind]}` : ''}.`, hol], [s.cost.some(Boolean) && stay(s.cost), go]);
  const until = s.until === null ? 'Paid day and night.' : `Paid until ${when(s.until, true)}.${s.again ? ` Then free until ${when(s.again)}.` : ''}`;
  const rest = [s.max && `Longest stay ${hoursText(s.max)}.`, s.changes && `From ${when(s.changes.at)}: ${euro(s.changes.hour)} ${unit[s.changes.kind]}.`, day].filter(Boolean).join(' ');
  say(a.n, euro(s.hour), unit[s.kind], [until, rest, hol], [s.kind !== 'day' && !(s.max && s.max <= 60) && stay(s.cost), go]);
}
function drawSpot(g, t){
  const i = C.garage(D, g, t), year = String(i.since || '').slice(0, 4), look = button('Look up the price', false, () => visit('https://www.google.com/search?q=' + encodeURIComponent(`parkeren ${g.n} ${D.towns[g.m]?.n || ''} tarief`)));
  const facts = [g.c && `${g.c} spaces.`, g.h && `Up to ${(g.h / 100).toFixed(2)} m high.`].filter(Boolean).join(' '), go = button('Route in Google Maps', true, () => drive(...g.at));
  if (i.closed) return say(g.n, 'Closed', '', [i.closed + '.', `Checked ${dateText(i.on)} (${i.by}).`], [acts(back())]);
  if (!i.known) return say(g.n, 'Price unknown', '', [i.more ? `Q-Park says: ${dutch(i.more)}.` : i.since ? `The register says ${i.hour ? `${euro(i.hour)} ${unit[i.kind]}` : 'free'}, but that is from ${year}.` : 'This garage does not share its price.', facts], [acts(back(), look, go)]);
  say(g.n, i.hour ? euro(i.hour) : 'Free', i.hour ? unit[i.kind] : i.later ? 'the first hour' : '', [i.day && i.kind !== 'day' ? `At most ${euro(i.day)} a day.` : '', i.low < i.hour && `From ${euro(i.low)} when it is quiet. This is the highest price.`, i.more?.length && `Q-Park also says: ${dutch(i.more)}.`, i.note, facts, i.live ? `From q-park.nl, ${whenAsked(i.live)}.` : i.on ? `Checked ${dateText(i.on)} (${i.by}).` : `In the register since ${year}.`], [i.kind !== 'day' && (i.hour > 0 || i.later) && stay([1, 2, 4].map(i.cost)), acts(back(), go)]);
}
function drawNothing(){
  const name = addr.town, t = name && C.townOf(D, name), go = acts(back(), sel && button('Route in Google Maps', true, () => drive(sel.la, sel.lo)));
  if (!name) return say('', 'Check the sign', '', ['The register has no paid zone at this spot.'], [go]);
  if (!t || !t.paid) return say(name, 'Check the sign', '', [`${name} has no paid zones in the national register, so the app can't tell what applies here.`], [go]);
  if (t.drawn < t.paid * .75) return say(name, 'Check the sign', '', [`${name} has paid zones that are not on the map, so this spot can still be a paid one.`], [go]);
  say(name, 'No paid zone', '', [`${name} has registered its paid zones, and this spot is outside them.`, 'Do watch for signs of a blue or permit zone.'], [go]);
}
let shownArea = null;
function draw(){
  const at = spotAt(), t = now(); shownArea = null;
  if (!D) return say('', 'One moment', '', ['Reading the prices.']);
  if (!at) { const off = gps === 'denied' || gps === 'off'; say('', off ? 'Where are you?' : 'Finding you', '', [gps === 'denied' ? 'The app may not use your location. You can allow it in Android\'s settings, or tap a place on the map.' : gps === 'off' ? 'Your location is not available right now. Tap a place on the map for its price.' : 'You can also tap a place on the map.'], [off && acts(button('Try again', true, locate))]); }
  else if (sel?.spot) drawSpot(sel.spot, t);
  else {
    const a = shownArea = C.areaAt(D, at.la, at.lo, t);
    if (!a) drawNothing();
    else if (a.k === 'permit') say(a.n, 'Permit holders', '', ['The register has a permit zone here and no price for visitors. Check the sign.'], [acts(back(), sel && button('Route in Google Maps', true, () => drive(sel.la, sel.lo)))]);
    else if (a.k === 'blue') say(a.n, 'Blue zone', '', ['Park with a disc. The sign shows how long and until when.'], [acts(back(), sel && button('Route in Google Maps', true, () => drive(sel.la, sel.lo)))]);
    else drawArea(a, t);
  }
  $('place').textContent = sel?.spot ? 'Garage' : !at ? 'Parkeren' : addr.street || (sel ? 'Chosen place' : 'You are here');
  if (sel?.spot && sel.spot.k !== 'garage') $('place').textContent = sel.spot.k === 'pr' ? 'P+R' : 'Car park';
  $('town').textContent = sel?.spot ? D.towns[sel.spot.m]?.n || '' : !at ? '' : [addr.town, !sel && me.acc > 60 && `location ±${Math.round(me.acc / 10) * 10} m`].filter(Boolean).join(', ');
  drawNear(at, t);
}
function drawNear(at, t){
  const box = $('near'), list = at && !sel?.spot && shownArea && !shownArea.k ? C.cheaper(D, [at.la, at.lo], shownArea, t).slice(0, 3) : [];
  box.hidden = !list.length; if (!list.length) return box.replaceChildren();
  const rows = list.map(f => { const b = el('button', 'opt', el('b', '', (f.spot || f.area).n), el('span', '', f.m < 25 ? 'right next to you' : `${far(f.m)}, ${f.walk} min walk`), el('strong', '', f.cost ? euro(f.cost) : 'Free')); b.type = 'button';
    // a little past the border, so that the tapped place is inside the area
    b.onclick = () => { if (f.spot) pick(f.spot.at[0], f.spot.at[1], f.spot); else { const p = inside(f.area, f.point); pick(p[0], p[1]); } map.flyTo([sel.la, sel.lo], Math.max(map.getZoom(), 16), {duration:.6}); scrollTo({top:0, behavior:'smooth'}); }; return b; });
  box.replaceChildren(el('h2', '', 'Cheaper nearby, for 2 hours from now'), el('div', 'list', ...rows));
}
/** A point just inside an area, near a point on its border. */
function inside(a, p){
  for (const r of [6, 12, 25]) for (let k = 0; k < 12; k++) { const q = [p[0] + r * Math.sin(k * Math.PI / 6) / 111320, p[1] + r * Math.cos(k * Math.PI / 6) / 68400]; if (C.areaAt(D, q[0], q[1], now()) === a) return q; }
  return label(a) || p;
}

// ---------- the street name ----------
let addr = {}, addrKey = '', addrNo = 0;
async function name(){
  const at = spotAt(); if (!at || sel?.spot) return;
  const key = at.la.toFixed(4) + ',' + at.lo.toFixed(4); if (key === addrKey) return; // about ten metres
  const no = ++addrNo; addrKey = key;
  try {
    const url = `https://api.pdok.nl/bzk/locatieserver/search/v3_1/reverse?lat=${at.la.toFixed(5)}&lon=${at.lo.toFixed(5)}&rows=1&type=adres&distance=400&fl=straatnaam,woonplaatsnaam,gemeentenaam`;
    const r = await get(url), a = (r.response?.docs || [])[0]; if (no !== addrNo) return;
    addr = a ? {street:a.straatnaam || '', town:a.gemeentenaam === "'s-Gravenhage" ? 'Den Haag' : a.gemeentenaam || a.woonplaatsnaam || ''} : {};
  } catch (e) { if (no === addrNo) { addr = {}; addrKey = ''; } }
  if (no === addrNo) draw();
}
async function get(url, ms = 15000){
  if (HTTPN) { const r = await HTTPN.get({url, responseType:'json', connectTimeout:ms, readTimeout:ms}); if (r.status !== 200) throw new Error('status ' + r.status); return typeof r.data === 'string' ? JSON.parse(r.data) : r.data; }
  const r = await fetch(url, {signal:AbortSignal.timeout(ms)}); if (!r.ok) throw new Error('status ' + r.status); return r.json();
}

// ---------- Q-Park ----------
// Q-Park gives the register no prices, so the phone asks its website about the garages in view, at most once in twelve hours each.
const QP = 'https://www.q-park.nl/api/ParkingFacility/GetTariffsForFacility?countryCode=NL&facilityId=', QKEEP = 12 * 36e5, qAsked = new Set();
/** The few words that come back most, in English. */
const dutch = l => l.join('. ').replace(/Maximaal avondtarief/gi, 'evening, at most').replace(/ of een gedeelte hiervan/g, '').replace(/ uur\b/g, '').replace(/€ (\d+),(\d\d)/g, '€$1.$2');
const whenAsked = t => Date.now() - t < 36e5 ? 'just now' : dateText(new Date(t).toISOString().slice(0, 10));
let qKept = store.get('qpark', {}), qBusy = 0, qList = [];
/** Puts the prices the phone still has on the garages; a price of more than a week old is not shown. */
function qApply(){ for (const g of D.spots) if (g.q) { const k = qKept[g.q]; if (k?.all && Date.now() - k.at < 7 * 864e5) g.live = k; else delete g.live; } }
function qAsk(list){
  if (!HTTPN && !window.TEST_QPARK) return;
  qList = list.filter(g => g.q && !qAsked.has(g.q) && !(Date.now() - (qKept[g.q]?.at || 0) < QKEEP)); while (qBusy < 3 && qList.length) qNext();
}
async function qNext(){
  const g = qList.shift(); if (!g) return; qAsked.add(g.q); qBusy++;
  try { qKept[g.q] = {...(C.qpark(await get((window.TEST_QPARK || QP) + g.q)) || {}), at:Date.now()}; } catch (e) { setTimeout(() => qAsked.delete(g.q), 6e4); /* no connection: the price stays as it was, and it may be asked again later */ }
  qBusy--;
  if (qList.length) return qNext();
  if (!qBusy) { for (const k in qKept) if (Date.now() - qKept[k].at > 7 * 864e5) delete qKept[k]; store.set('qpark', qKept); qApply(); draw(); paint(); }
}

// ---------- the map ----------
let map, base, shapes, tags, spots, mine, ring, pin;
const SCALE = [[2, 'p1', 'to €2'], [4, 'p2', '€4'], [6, 'p3', '€6'], [8, 'p4', '€8'], [Infinity, 'p5', 'more']];
const tint = {}; const colour = v => tint[v] ||= getComputedStyle(document.documentElement).getPropertyValue('--' + v).trim();
/** The border of a zone: its own colour, dark enough for a light map. */
const edge = v => tint['edge ' + v] ||= '#' + colour(v).slice(1).match(/../g).map(h => Math.round(parseInt(h, 16) * .72).toString(16).padStart(2, '0')).join('');
const look = s => s.state === 'free' || s.state === 'always' ? 'ok' : s.state === 'unsure' ? 'none' : SCALE.find(x => s.hour <= x[0])[1];
function startMap(){
  const last = store.get('last', null), at = last || [52.158, 4.492];
  map = L.map('map', {zoomControl:false, attributionControl:false, preferCanvas:true, minZoom:8, maxZoom:19, zoomSnap:.5, maxBounds:[[50.4, 2.8], [53.9, 7.6]]}).setView(at, 16.5); // from here on the map has every street name
  L.control.attribution({prefix:false}).addAttribution('© Kadaster, RDW').addTo(map);
  base = L.tileLayer('https://service.pdok.nl/brt/achtergrondkaart/wmts/v2_0/standaard/EPSG:3857/{z}/{x}/{y}.png', {maxZoom:19, minZoom:6}).addTo(map);
  shapes = L.layerGroup().addTo(map); tags = L.layerGroup().addTo(map); spots = L.layerGroup().addTo(map);
  map.on('moveend resize', paint); map.on('dragstart', () => { follow = false; $('locate').setAttribute('aria-pressed', false); });
  // a tap, or a long press where a tap would choose a garage or a mark
  for (const how of ['click', 'contextmenu']) map.on(how, e => pick(+e.latlng.lat.toFixed(6), +e.latlng.lng.toFixed(6)));
  new ResizeObserver(() => map.invalidateSize({animate:false})).observe($('map'));
  $('legend').replaceChildren(...[['ok', 'free'], ...SCALE.map(x => [x[1], x[2]]), ['none', 'unsure']].map(([c, t]) => { const i = el('i'); i.style.background = `var(--${c})`; return el('li', '', i, t); }));
}
/** A good spot for a label: the point of a small raster that lies deepest inside the largest part. */
function label(a){
  if (a.label !== undefined) return a.label;
  const [s, w, n, e] = a.box; let best = 0; a.label = null;
  for (let i = 1; i < 10; i++) for (let j = 1; j < 10; j++) { const y = s + (n - s) * i / 10, x = w + (e - w) * j / 10; if (!C.covers(a, y, x)) continue; const d = Math.min(...a.polys.flatMap(p => p.map(r => C.nearest([y, x], r).m))); if (d > best) { best = d; a.label = [y, x]; } }
  return a.label;
}
function paint(){
  if (!D || !map) return;
  const b = map.getBounds().pad(.15), z = map.getZoom(), t = now(), date = C.ymd(Math.floor(t / C.DAY)), [s, w, n, e] = [b.getSouth(), b.getWest(), b.getNorth(), b.getEast()];
  shapes.clearLayers(); tags.clearLayers(); spots.clearLayers();
  const view = D.areas.filter(a => C.valid(a, date) && a.box[0] < n && a.box[2] > s && a.box[1] < e && a.box[3] > w && (!a.k || opt.permit && z >= 13)).sort((x, y) => !x.k - !y.k || y.size - x.size);
  const taken = []; // no two labels on top of each other
  const room = (p, half) => { const q = map.latLngToContainerPoint(p); if (taken.some(o => Math.abs(o.x - q.x) < o.half + half && Math.abs(o.y - q.y) < 27)) return false; taken.push({x:q.x, y:q.y, half}); return true; };
  if (opt.spots && z >= 12.5) { const here = D.spots.filter(g => g.at[0] < n && g.at[0] > s && g.at[1] < e && g.at[1] > w); qAsk(here); for (const g of here.map(g => ({g, i:C.garage(D, g, t)})).sort((x, y) => y.i.known - x.i.known)) {
    const text = !g.i.known ? '' : g.i.closed ? 'closed' : g.i.hour ? euro(g.i.hour) : g.i.later ? '1h free' : 'free', big = z >= 14 && room(g.g.at, text ? 36 : 14);
    L.marker(g.g.at, {title:g.g.n, alt:g.g.n, keyboard:false, zIndexOffset:big && text ? 1000 : 0, icon:L.divIcon({className:'spot' + (text && !g.i.closed ? '' : ' no') + (big ? '' : ' dot'), html:`<b>${big ? text : ''}</b>`})}).on('click', () => pick(...g.g.at, g.g)).addTo(spots);
  } }
  for (const a of view) {
    const st = a.k ? null : C.status(D, a, t), kind = a.k ? 'none' : look(st);
    for (const p of a.polys) L.polygon(p, {interactive:false, color:edge(kind), weight:a.k ? 1 : 2.5, opacity:a.k ? .7 : .95, dashArray:a.k ? '4 4' : null, fillColor:colour(kind), fillOpacity:a.k ? .06 : {p4:.22, p5:.2}[kind] || .24, smoothFactor:1}).addTo(shapes);
  }
  if (z >= 14) for (const a of view.filter(a => !a.k).reverse()) {
    const st = C.status(D, a, t), p = label(a); if (!p || !map.getBounds().contains(p)) continue;
    const q = map.latLngToContainerPoint([a.box[2], a.box[1]]), r = map.latLngToContainerPoint([a.box[0], a.box[3]]); if (r.x - q.x < 34 || r.y - q.y < 20 || !room(p, 28)) continue;
    L.marker(p, {interactive:false, keyboard:false, icon:L.divIcon({className:'tag', html:`<b>${st.state === 'unsure' ? '?' : st.state === 'paid' ? euro(st.hour) : 'free'}</b>`})}).addTo(tags);
  }
}
/** Shows the price of another place; the back key returns to your own. */
function pick(la, lo, spot){
  if (!D) return; const first = !sel;
  sel = {la, lo, spot}; follow = false; $('locate').setAttribute('aria-pressed', false);
  if (first) history.pushState({...history.state, pick:1}, ''); addr = {}; addrKey = '';
  if (!pin) pin = L.marker([la, lo], {interactive:false, keyboard:false, zIndexOffset:900, icon:L.divIcon({className:'pick', iconSize:[30, 38], iconAnchor:[15, 37], html:'<svg viewBox="0 0 30 38"><path d="M15 36.5C10 29 2 22.500 2 14.500a13 13 0 0 1 26 0C28 22.500 20 29 15 36.500Z"/><circle cx="15" cy="14.500" r="4.500"/></svg>'})});
  if (spot) pin.remove(); else pin.setLatLng([la, lo]).addTo(map);
  draw(); name();
}
function unpick(){ if (!sel) return; sel = null; pin?.remove(); addr = {}; addrKey = ''; follow = !!me; show(true); draw(); name(); }

/** Lets go of the chosen place. In the large map, opened after choosing, the step before still has it; popstate skips that one. */
function drop(){ if (big && !bigFirst) { history.replaceState({...history.state, pick:0}, ''); bigFirst = true; unpick(); } else history.back(); }

// ---------- the large map ----------
let big = false, bigFirst = false, keep = false; // bigFirst: the large map was opened before the place was chosen
function grow(on){
  if (big === on) return; big = on; if (on) bigFirst = !sel; document.body.classList.toggle('big', on); scrollTo(0, 0);
  $('grow').setAttribute('aria-label', on ? 'Make the map small again' : 'Show the map on the whole screen');
}
$('grow').onclick = () => { if (big) { keep = bigFirst && !!sel; return history.go(keep ? -2 : -1); } history.pushState({...history.state, big:1}, ''); grow(true); };
$('zoomIn').onclick = () => map.zoomIn(1); $('zoomOut').onclick = () => map.zoomOut(1);

// ---------- where you are ----------
let watch = null, lastDraw = null;
function show(jump){
  if (!me || !map) return;
  if (!mine) { ring = L.circle([me.la, me.lo], {radius:me.acc, interactive:false, stroke:false, fillColor:'#1668e3', fillOpacity:.13}).addTo(map); mine = L.marker([me.la, me.lo], {interactive:false, keyboard:false, zIndexOffset:1000, icon:L.divIcon({className:'me', iconSize:[20, 20]})}).addTo(map); jump = true; }
  mine.setLatLng([me.la, me.lo]); ring.setLatLng([me.la, me.lo]).setRadius(me.acc > 25 ? me.acc : 0);
  if (follow && !sel) { map.setView([me.la, me.lo], jump ? Math.max(15, Math.min(17, map.getZoom())) : map.getZoom(), {animate:!jump}); $('locate').setAttribute('aria-pressed', true); }
}
function onPos(p){
  me = {la:p.coords.latitude, lo:p.coords.longitude, acc:p.coords.accuracy || 0}; const was = gps; gps = 'ok'; store.set('last', [+me.la.toFixed(3), +me.lo.toFixed(3)]);
  show(); if (sel) return;
  if (was !== 'ok' || !lastDraw || C.metres(lastDraw, [me.la, me.lo]) > 5) { lastDraw = [me.la, me.lo]; draw(); name(); }
}
function noPos(e){ if (me && e.code !== 1) return; gps = e.code === 1 ? 'denied' : 'off'; if (e.code === 1) me = null; draw(); }
function track(){
  if (watch !== null) navigator.geolocation.clearWatch(watch);
  watch = navigator.geolocation ? navigator.geolocation.watchPosition(onPos, noPos, {enableHighAccuracy:true, maximumAge:5000, timeout:20000}) : null;
  if (watch === null) noPos({code:2});
}
function locate(){ follow = true; if (gps !== 'ok') { gps = 'wait'; track(); } if (sel) drop(); else { show(true); draw(); } }
$('locate').onclick = locate;

// ---------- the figures ----------
// The app carries a list; every few days it fetches the newest one, which GitHub makes daily from the register.
const LIVE = 'https://github.com/zonnestralen/trailmap/releases/download/parkeren-data/tariffs.json';
const good = d => d?.v === 1 && d.areas?.length > 1000 && /^\d{4}-\d\d-\d\d$/.test(d.made);
const age = () => Math.round((Date.now() - Date.parse(D.made)) / 864e5);
async function load(){
  let kept = null; const own = await (await fetch('tariffs.json')).json();
  try { const r = await (await caches.open('tariffs')).match('/live'); if (r) { const d = await r.json(); if (good(d)) kept = d; } } catch (e) { /* nothing kept */ }
  D = C.open(kept && kept.made >= own.made ? kept : own); qApply(); fresh = ''; about();
}
let fresh = '', asking = false;
async function renew(force){
  if (asking || !D || !HTTPN && !window.TEST_LIVE || !force && (age() < 3 || Date.now() - store.get('asked', 0) < 6 * 36e5)) return;
  asking = true; store.set('asked', Date.now());
  try {
    const d = await get(window.TEST_LIVE || LIVE, 60000); if (!good(d)) throw new Error('incomplete');
    if (d.made > D.made) { await (await caches.open('tariffs')).put('/live', new Response(JSON.stringify(d))); D = C.open(d); qApply(); if (sel?.spot) sel.spot = D.spots.find(g => g.id === sel.spot.id && g.m === sel.spot.m) || null; }
    fresh = '';
  } catch (e) { fresh = ' The newest list could not be fetched.'; }
  asking = false; about(); draw(); paint();
}
function about(){
  const old = age() > 30; $('age').textContent = `Prices from the national parking register, read on ${dateText(D.made)}. The sign in the street always counts.`;
  $('dataState').textContent = `This list was read on ${dateText(D.made)}.${fresh}`;
  $('msg').hidden = !old; $('msg').textContent = old ? `These prices are ${age()} days old. With a connection the app fetches new ones.` : '';
}

// ---------- settings and the back key ----------
for (const [id, k] of [['oSpots', 'spots'], ['oPermit', 'permit']]) { $(id).checked = opt[k]; $(id).onchange = () => { opt[k] = $(id).checked; store.set('opt', opt); paint(); }; }
$('gear').onclick = () => { drawUpdate(); history.pushState({...history.state, dlg:'set'}, ''); $('set').showModal(); };
for (const id of ['set', 'updDlg']) $(id).addEventListener('close', () => { if (history.state?.dlg === id) history.back(); });
addEventListener('popstate', e => { for (const id of ['set', 'updDlg']) if ($(id).open && e.state?.dlg !== id) return $(id).close(); if (e.state?.dlg) return; grow(!!e.state?.big); if (keep) { keep = false; if (!e.state?.pick) history.pushState({...e.state, pick:1}, ''); return; } if (!e.state?.pick) unpick(); else if (!sel) history.back(); });

// ---------- start ----------
document.addEventListener('visibilitychange', () => { if (document.hidden) { if (watch !== null) navigator.geolocation.clearWatch(watch); watch = null; } else { track(); draw(); paint(); renew(); } });
let minute = 0; setInterval(() => { const m = now(); if (m !== minute && !document.hidden) { minute = m; draw(); if (m % 5 === 0) paint(); } }, 5000);
(async () => {
  history.replaceState(null, ''); startMap(); draw();
  try { await load(); } catch (e) { return say('', 'No prices', '', ['The list with prices could not be read. Install the app again, please.']); }
  draw(); paint(); track(); renew();
})();
