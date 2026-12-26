// Turns the RDW open parking data (opendata.rdw.nl, licence CC-0) into one compact file for the app.
// node tools/build-data.mjs out.json [folder with saved downloads]
//
// The file keeps every price that is valid today or starts within a year, so a new tariff on 1 January
// also appears on a phone that was offline that day.
import fs from 'node:fs';
import {fileURLToPath} from 'node:url';

const [, , OUT = 'tariffs.json', SAVED] = process.argv;
const SETS = {tariefdeel:'534e-5vdg', gebied:'adw6-9hsg', parkeergebied:'mz4f-59fw', gebiedregeling:'qtex-qwd8', regeling:'yefi-qfiq', tijdvak:'ixf8-gtwq',
  geometrie:'nsk3-v9n7', spec:'b3us-f26s', beheerder:'2uc2-nnv3', specialedag:'hpi4-mynq', inuit:'c653-u9z2', gps:'k3dr-ge3w'};
const PAGE = 50000, sleep = ms => new Promise(r => setTimeout(r, ms));

async function load(name){
  if (SAVED) return JSON.parse(fs.readFileSync(`${SAVED}/${name}.json`, 'utf8'));
  const all = [];
  for (let at = 0; ; at += PAGE) {
    let rows;
    for (let n = 1; !rows; n++) try {
      const r = await fetch(`https://opendata.rdw.nl/resource/${SETS[name]}.json?$order=:id&$limit=${PAGE}&$offset=${at}`, {signal:AbortSignal.timeout(180e3)});
      if (!r.ok) throw new Error(`${name}: ${r.status}`);
      rows = await r.json();
    } catch (e) { if (n === 5) throw e; await sleep(n * 5000); }
    all.push(...rows);
    if (rows.length < PAGE) return all;
  }
}

const FOREVER = 99999999;
const day = s => s ? Math.min(+s.replace(/-/g, '').slice(0, 8), FOREVER) : FOREVER;
const ymd = d => +d.toISOString().slice(0, 10).replace(/-/g, '');
const today = ymd(new Date()), yesterday = ymd(new Date(Date.now() - 864e5)), horizon = ymd(new Date(Date.now() + 366 * 864e5));
const live = (from, to) => { const a = day(from || '0'), b = day(to); return b > yesterday && a <= horizon && b > a && [a, b > horizon ? FOREVER : b]; };
const group = (rows, key) => { const m = new Map(); for (const r of rows) { const k = key(r); m.has(k) ? m.get(k).push(r) : m.set(k, [r]); } return m; };
const DAYS = {MAANDAG:0, DINSDAG:1, WOENSDAG:2, DONDERDAG:3, VRIJDAG:4, ZATERDAG:5, ZONDAG:6};
const KIND = {BETAALDP:'paid', VERGUNP:'permit', BLAUWEZ:'blue', GARAGEP:'garage', PARKRIDE:'pr', TERREINP:'lot'};

// ---------- shapes ----------
/** Douglas-Peucker, with the tolerance in degrees of latitude. */
function simplify(p, tol){
  if (p.length < 5) return p;
  const keep = new Uint8Array(p.length), stack = [[0, p.length - 1]], K = .614; // a degree east is shorter than a degree north
  keep[0] = keep[p.length - 1] = 1;
  while (stack.length) {
    const [a, b] = stack.pop(); let far = 0, at = 0;
    const ax = p[a][0] * K, ay = p[a][1], dx = p[b][0] * K - ax, dy = p[b][1] - ay, len = dx * dx + dy * dy;
    for (let i = a + 1; i < b; i++) {
      const x = p[i][0] * K - ax, y = p[i][1] - ay, t = len ? Math.max(0, Math.min(1, (x * dx + y * dy) / len)) : 0, d = Math.hypot(x - t * dx, y - t * dy);
      if (d > far) { far = d; at = i; }
    }
    if (far > tol) { keep[at] = 1; stack.push([a, at], [at, b]); }
  }
  return p.filter((_, i) => keep[i]);
}
/** The usual "encoded polyline" of five decimals: about a metre precise, two or three characters a point. */
function encode(ring){
  let out = '', px = 0, py = 0;
  const put = v => { v = v < 0 ? ~(v << 1) : v << 1; while (v >= 32) { out += String.fromCharCode((32 | v & 31) + 63); v >>= 5; } out += String.fromCharCode(v + 63); };
  for (const [lon, lat] of ring) { const x = Math.round(lon * 1e5), y = Math.round(lat * 1e5); put(y - py); put(x - px); px = x; py = y; }
  return out;
}
const inNL = ([lon, lat]) => lon > 3 && lon < 7.4 && lat > 50.6 && lat < 53.8;
/** WKT to polygons, each a list of rings (outline, then holes). */
function polygons(wkt){
  const out = [];
  for (const m of wkt.matchAll(/\(\s*(\([^()]+\)(?:\s*,\s*\([^()]+\))*)\s*\)/g)) {
    const rings = [...m[1].matchAll(/\(([^()]+)\)/g)].map(r => r[1].split(',').map(q => q.trim().split(/\s+/).slice(0, 2).map(Number)));
    if (rings[0].length < 4 || !rings[0].every(inNL)) continue;
    const small = rings.map(r => simplify(r, 1.3e-5)).filter(r => r.length > 3);
    if (small.length) out.push(small.map(encode));
  }
  return out;
}
const point = wkt => { const m = /^POINT\s*\(\s*([\d.]+)\s+([\d.]+)/.exec(wkt); return m && inNL([+m[1], +m[2]]) ? [+m[1], +m[2]] : null; };
const middle = wkt => { const p = [...wkt.matchAll(/([\d.]+) ([\d.]+)/g)].map(m => [+m[1], +m[2]]); return p.length && p.every(inNL) ? [p.reduce((s, q) => s + q[0], 0) / p.length, p.reduce((s, q) => s + q[1], 0) / p.length] : null; };

// ---------- the build ----------
const T = {}; for (const n of Object.keys(SETS)) T[n] = await load(n);
const key = r => r.areamanagerid + '/' + r.areaid;
const kinds = new Map(T.parkeergebied.map(r => [key(r), KIND[r.usageid]]));
const shapes = group(T.geometrie.filter(r => r.areageometryastext && live(r.startdatearea, r.enddatearea)), key);
const links = group(T.gebiedregeling, key), frames = group(T.tijdvak, r => r.areamanagerid + '/' + r.regulationid);
const parts = group(T.tariefdeel, r => r.areamanagerid + '/' + r.farecalculationcode);
const rules = group(T.regeling, r => r.areamanagerid + '/' + r.regulationid), specs = new Map(T.spec.map(r => [key(r), r]));
const doors = new Map(T.gps.filter(r => r.locationreferencetype === 'I-O' && live(r.startdatelocation, r.enddatelocation)).map(r => [r.locationreference, [+r.longitude, +r.latitude]]));
const entries = group(T.inuit.filter(r => live(r.startdateentranceorexit, r.enddateentranceorexit)), key);
const checked = new Map(JSON.parse(fs.readFileSync(fileURLToPath(new URL('../garages.json', import.meta.url)), 'utf8')).map(g => [g.id, g]));

// the number of each Q-Park garage on q-park.nl, with which the phone asks for its price
const qpark = JSON.parse(fs.readFileSync(fileURLToPath(new URL('../qpark.json', import.meta.url)), 'utf8'));
// a price that is known in advance (next) takes over on its first day
const ownOf = o => (c => ({...(c.fare && {fare:c.fare}), ...(c.day && {day:c.day}), ...(c.closed && {closed:c.closed}), ...(c.note && {note:c.note}), on:c.checked, by:c.source}))(o.next && day(o.next.from) <= today ? {...o, ...o.next} : o);

const data = {v:1, made:new Date().toISOString().slice(0, 10), towns:{}, fares:[], rules:[], areas:[], spots:[]};
const fareAt = new Map(), ruleAt = new Map();

/** A price: [from, to, [[start minute, end minute, amount, step], ...]] per period in which it is valid. */
function fare(manager, code){
  const k = manager + '/' + code; if (fareAt.has(k)) return fareAt.get(k);
  const all = (parts.get(k) || []).map(p => ({w:live(p.startdatefarepart, p.enddatefarepart), p})).filter(x => x.w), cuts = [...new Set(all.flatMap(x => x.w))].sort((a, b) => a - b), out = [];
  for (let i = 0; i + 1 < cuts.length; i++) {
    const at = all.filter(x => x.w[0] <= cuts[i] && x.w[1] >= cuts[i + 1]).map(({p}) => [+p.startdurationfarepart, +p.enddurationfarepart, +(+p.amountfarepart).toFixed(6), +p.stepsizefarepart]).sort((a, b) => a[0] - b[0]);
    // a price with a gap, an overlap or a step of nothing cannot be trusted
    if (at.length && at[0][0] === 0 && at.every((p, n) => p[3] > 0 && p[1] > p[0] && (!n || at[n - 1][1] === p[0]))) out.push([cuts[i], cuts[i + 1], at]);
  }
  const n = out.length ? data.fares.push(out) - 1 : -1; fareAt.set(k, n); return n;
}
/** A set of hours: {a:1 for a day ticket, t:[[weekdays as bits or the name of a special day, start, end, fare, longest stay, from, to]]}. */
function rule(manager, id){
  const k = manager + '/' + id; if (ruleAt.has(k)) return ruleAt.get(k);
  const info = (rules.get(k) || []).find(r => live(r.startdateregulation, r.enddateregulation)), m = new Map();
  for (const f of frames.get(k) || []) {
    const w = live(f.startdatetimeframe, f.enddatetimeframe); if (!w || !info) continue;
    const min = s => Math.floor(+s / 100) * 60 + +s % 100, s = min(f.starttimetimeframe), e = min(f.endtimetimeframe); if (!(e > s)) continue;
    const price = f.claimrightpossible === 'N' || !f.farecalculationcode ? -1 : fare(manager, f.farecalculationcode), d = DAYS[f.daytimeframe], rest = [s, e, price, +f.maxdurationright || 0, ...w];
    const g = (d === undefined ? f.daytimeframe : '') + '|' + rest; m.set(g, [d === undefined ? f.daytimeframe : (m.get(g)?.[0] || 0) | 1 << d, ...rest]);
  }
  const n = m.size ? data.rules.push({...(info.regulationtype === 'A' && {a:1}), t:[...m.values()]}) - 1 : -1; ruleAt.set(k, n); return n;
}
const rulesOf = k => {
  const seen = new Set(), out = [];
  for (const l of links.get(k) || []) { const w = live(l.startdatearearegulation, l.enddatearearegulation), n = w ? rule(l.areamanagerid, l.regulationid) : -1; if (n >= 0 && !seen.has(n + '|' + w)) { seen.add(n + '|' + w); out.push([n, ...w]); } }
  return out;
};
const clean = (s, town) => (s || '').replace(/\s+/g, ' ').replace(new RegExp(`\\s*\\((${town.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}|[^)]*)\\)$`), '').replace(/\uFFFD/g, '').trim();
/** "ZONE_B1_3" is Zone B1, "ZN_B2_8_P2 Rooseveldstraat" is Rooseveldstraat, "DEN HAAG-City Parking" is City Parking. */
const nice = s => s.replace(/^ZONE_([A-Z]+\d?)(_\d+)?$/i, 'Zone $1').replace(/^Z[A-Z]*_\S+ +(?=\S)/, '').replace(/^[A-Z' ]{3,}-(?=\S)/, '');
// the register lost the accents of this name
const names = new Map(T.beheerder.map(b => [b.areamanagerid, /^S.dwest-Frysl.n$/.test(b.areamanagerdesc) ? 'Súdwest-Fryslân' : b.areamanagerdesc])), used = new Set();

for (const g of T.gebied) {
  const w = live(g.startdatearea, g.enddatearea), k = key(g), kind = kinds.get(k); if (!w || !kind) continue;
  const town = names.get(g.areamanagerid) || '', name = nice(clean(g.areadesc, town) || g.areaid), wkt = (shapes.get(k) || []).map(s => s.areageometryastext);
  if (kind === 'paid' || kind === 'permit' || kind === 'blue') {
    const list = wkt.flatMap(polygons), t = data.towns[g.areamanagerid] ||= {n:town, paid:0, drawn:0};
    if (kind === 'paid' && !/^T_R/.test(g.areaid)) { t.paid++; if (list.length) t.drawn++; }
    if (!list.length) continue;
    const r = kind === 'paid' ? rulesOf(k) : [];
    data.areas.push({m:g.areamanagerid, id:g.areaid, n:name, ...(kind !== 'paid' && {k:kind}), ...(w[0] > today && {f:w[0]}), ...(w[1] !== FOREVER && {u:w[1]}), ...(r.length && {r}), p:list});
    used.add(g.areamanagerid);
  } else {
    const door = (entries.get(k) || []).filter(e => e.vehicleentrance !== '0').map(e => doors.get(e.entranceexitid)).find(p => p && inNL(p)) || wkt.map(point).find(Boolean) || wkt.map(middle).find(Boolean); if (!door || w[0] > today) continue;
    const c = checked.get(k), r = rulesOf(k), s = specs.get(k);
    // the newest start of any price in use: garages often stop reporting, and then an old price stays in the register
    const codes = r.flatMap(([n]) => data.rules[n].t.map(f => f[3])).filter(n => n >= 0), since = Math.max(0, ...codes.flatMap(n => data.fares[n].filter(f => f[0] <= today).map(f => f[0])));
    data.spots.push({m:g.areamanagerid, id:g.areaid, n:c?.name || (/^Q-Park/.test(town) && !/q-park/i.test(name) ? 'Q-Park ' : '') + name, k:kind, at:[+door[1].toFixed(5), +door[0].toFixed(5)], ...(r.length && {r, s:since}), ...(+s?.capacity && {c:+s.capacity}), ...(+s?.maximumvehicleheight >= 150 /* many say 1.00 m, which no car fits */ && {h:+s.maximumvehicleheight}),
      ...(c && {own:ownOf(c)}), ...(qpark[k] && {q:qpark[k]})});
    checked.delete(k);
    used.add(g.areamanagerid);
  }
}
// a garage that changed hands is in the register twice: near one with a current price, the other entry is the old one
const own = data.spots.filter(s => s.own || s.q), words = s => s.n.toLowerCase().split(/[^a-z0-9]+/).filter(w => w.length > 3 && !/^(garage|park|parking|centrum)$/.test(w));
const same = (o, s) => { const d = Math.hypot((o.at[0] - s.at[0]) * 111320, (o.at[1] - s.at[1]) * 68400); return d < 90 && (o.own || (s.m !== o.m && (d < 40 || words(s).some(w => words(o).includes(w))))); };
data.spots = data.spots.filter(s => s.own || s.q || s.k !== 'garage' || !own.some(o => same(o, s)));
for (const [id, p] of Object.entries(qpark)) if (typeof p === 'object') { const [m, area] = id.split('/'); used.add(m); data.spots.push({m, id:area, n:p.n, k:'garage', at:p.at, q:p.q}); }
// garages that are not in the register at all have their own place in garages.json
for (const [id, c] of checked) {
  if (!c.at) { console.warn(`${id} (${c.name}) is no longer in the register and has no place of its own`); continue; }
  const [m, area] = id.split('/'); used.add(m);
  data.spots.push({m, id:area, n:c.name, k:c.kind || 'garage', at:c.at, ...(c.spaces && {c:c.spaces}), ...(c.height && {h:c.height}), own:ownOf(c)});
}
for (const m of used) data.towns[m] ||= {n:names.get(m), paid:0, drawn:0};
for (const s of T.specialedag) { const d = day(s.datespecialday), t = data.towns[s.areamanagerid]; if (t && d >= yesterday && d <= horizon) (t.days ||= {})[d] = DAYS[s.namespecialday] ?? s.namespecialday; }

// A half download must never replace a good file
const paid = data.areas.filter(a => a.r).length, priced = data.spots.filter(s => s.r).length, town = n => data.areas.filter(a => a.r && data.towns[a.m].n === n).length;
console.log(`${paid} paid areas, ${data.areas.length - paid} other areas, ${data.spots.length} garages and lots of which ${priced} with a price; Leiden ${town('Leiden')}, Den Haag ${town("'s-Gravenhage")}`);
if (paid < 1000 || priced < 300 || town('Leiden') < 10 || town("'s-Gravenhage") < 40) throw new Error('Far fewer areas than expected, so this file is not used');
fs.writeFileSync(OUT, JSON.stringify(data));
console.log(`${OUT}: ${(fs.statSync(OUT).size / 1e6).toFixed(2)} MB`);
