// The rules of parking: which area you are in, what it costs from a given moment, and what is cheaper nearby.
// No screen and no network in here, so that Node can test it. Times are "wall minutes": minutes since
// 1 January 1970 as a clock in the Netherlands shows them, so a day always has 1440 of them.
(root => {
const DAY = 1440, RAD = Math.PI / 180, FOREVER = 99999999;
const AMS = new Intl.DateTimeFormat('en-CA', {timeZone:'Europe/Amsterdam', year:'numeric', month:'2-digit', day:'2-digit', hour:'2-digit', minute:'2-digit', hourCycle:'h23'});
/** A real moment (ms) to wall minutes. */
const wall = ms => { const p = {}; for (const x of AMS.formatToParts(ms)) p[x.type] = +x.value; return Date.UTC(p.year, p.month - 1, p.day, p.hour, p.minute) / 6e4; };
const ymd = dayNo => +new Date(dayNo * DAY * 6e4).toISOString().slice(0, 10).replace(/-/g, '');
const weekday = dayNo => (dayNo + 3) % 7; // 0 = Monday; 1 January 1970 was a Thursday

// ---------- shapes ----------
function decode(s){
  const out = []; let i = 0, y = 0, x = 0;
  const next = () => { let v = 0, n = 0, c; do { c = s.charCodeAt(i++) - 63; v |= (c & 31) << n; n += 5; } while (c >= 32); return v & 1 ? ~(v >> 1) : v >> 1; };
  while (i < s.length) { y += next(); x += next(); out.push([y / 1e5, x / 1e5]); }
  return out;
}
const inRing = (la, lo, r) => { let hit = false; for (let i = 0, j = r.length - 1; i < r.length; j = i++) if ((r[i][0] > la) !== (r[j][0] > la) && lo < (r[j][1] - r[i][1]) * (la - r[i][0]) / (r[j][0] - r[i][0]) + r[i][1]) hit = !hit; return hit; };
const metres = (a, b) => Math.hypot((a[0] - b[0]) * 111320, (a[1] - b[1]) * 111320 * Math.cos(a[0] * RAD));
/** The nearest point of a ring's outline. */
function nearest(at, r){
  const kx = 111320 * Math.cos(at[0] * RAD), ky = 111320; let best = Infinity, point = r[0];
  for (let i = 1; i < r.length; i++) {
    const ax = (r[i - 1][1] - at[1]) * kx, ay = (r[i - 1][0] - at[0]) * ky, dx = (r[i][1] - r[i - 1][1]) * kx, dy = (r[i][0] - r[i - 1][0]) * ky, len = dx * dx + dy * dy;
    const t = len ? Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len)) : 0, d = Math.hypot(ax + t * dx, ay + t * dy);
    if (d < best) { best = d; point = [r[i - 1][0] + t * (r[i][0] - r[i - 1][0]), r[i - 1][1] + t * (r[i][1] - r[i - 1][1])]; }
  }
  return {m:best, point};
}
const size = r => { let s = 0; for (let i = 0, j = r.length - 1; i < r.length; j = i++) s += (r[j][1] - r[i][1]) * (r[j][0] + r[i][0]); return Math.abs(s / 2); };

/** Reads the file of build-data.mjs once: unpacks the shapes and gives each a box, so that searching is quick. */
function open(data){
  for (const a of data.areas) {
    a.polys = a.p.map(p => p.map(decode)); let s = 90, n = -90, w = 180, e = -180; a.size = 0;
    for (const p of a.polys) { a.size += size(p[0]); for (const [y, x] of p[0]) { s = Math.min(s, y); n = Math.max(n, y); w = Math.min(w, x); e = Math.max(e, x); } }
    a.box = [s, w, n, e]; delete a.p;
  }
  return data;
}
const covers = (a, la, lo) => la >= a.box[0] && la <= a.box[2] && lo >= a.box[1] && lo <= a.box[3] && a.polys.some(p => inRing(la, lo, p[0]) && !p.slice(1).some(h => inRing(la, lo, h)));
const valid = (x, date) => (x.f || 0) <= date && date < (x.u || FOREVER);
/** The area of a point. Towns draw small exceptions on top of a large zone, so the smallest one counts; a price goes before a permit. */
function areaAt(data, la, lo, now){
  const date = ymd(Math.floor(now / DAY)), hit = data.areas.filter(a => valid(a, date) && covers(a, la, lo)).sort((a, b) => a.size - b.size);
  return hit.find(a => !a.k) || hit.find(a => a.k === 'blue') || hit[0] || null;
}

// ---------- hours and prices ----------
/** Today's hours of a place: [{s, e, fare, max}] in minutes of that day, and whether it is a special day the register gives no hours for. */
function hours(data, place, dayNo, ticket){
  const date = ymd(dayNo), special = data.towns[place.m]?.days?.[date], out = []; let odd = false;
  for (const [n, from, to] of place.r || []) {
    const rule = data.rules[n]; if (date < from || date >= to || !!rule.a !== !!ticket) continue;
    const now = rule.t.filter(f => f[5] <= date && date < f[6]), named = typeof special === 'string' ? now.filter(f => f[0] === special) : [];
    const wd = typeof special === 'number' ? special : weekday(dayNo);
    if (typeof special === 'string' && !named.length) odd = true;
    for (const f of named.length ? named : now.filter(f => typeof f[0] === 'number' && f[0] >> wd & 1)) out.push({s:f[1], e:f[2], max:f[4], fare:data.fares[f[3]]?.find(p => p[0] <= date && date < p[1])?.[2] || null});
  }
  return {odd, list:out.sort((a, b) => a.s - b.s)};
}
/** What a stay of so many minutes costs with one price. */
function price(fare, minutes){
  let sum = 0;
  for (const [from, to, amount, step] of fare) if (minutes > from) sum += Math.ceil((Math.min(minutes, to) - from) / step - 1e-9) * amount;
  return Math.round(sum * 100 + 1e-6) / 100;
}
const same = (a, b) => a && b && (a === b || JSON.stringify(a) === JSON.stringify(b));
const free = f => f.fare && f.fare.every(p => p[2] === 0);
/** The paid stretches from now on, a week ahead, with midnight glued together: [{s, e, fare, max}] in wall minutes. */
function stretches(data, place, now){
  const out = [], d0 = Math.floor(now / DAY);
  for (let d = d0; d < d0 + 9; d++) for (const h of hours(data, place, d).list) {
    if (free(h)) continue;
    const last = out[out.length - 1], s = d * DAY + h.s, e = d * DAY + h.e;
    if (last && last.e >= s && last.max === h.max && (same(last.fare, h.fare) || !last.fare && !h.fare)) last.e = Math.max(last.e, e); else out.push({s:last && last.e > s ? last.e : s, e, fare:h.fare, max:h.max});
  }
  return out.filter(x => x.e > now && x.e > x.s);
}
/** The best day ticket you can buy now: {price, minutes}, or null. */
function ticket(data, place, now){
  const d = Math.floor(now / DAY), m = now - d * DAY, all = hours(data, place, d, true).list.filter(h => h.fare && h.s <= m && m < h.e && h.fare[0][3] >= 240 && h.fare[0][2] > 0).map(h => ({price:h.fare[0][2], minutes:h.fare[0][3]}));
  return all.sort((a, b) => a.price - b.price)[0] || null;
}
/** The price of parking from now for so many minutes: a number, or null when a part of it is not known. */
function cost(data, place, now, minutes){
  const end = now + minutes; let sum = 0;
  for (const x of stretches(data, place, now)) { if (x.s >= end) break; if (!x.fare) return null; sum += price(x.fare, Math.min(end, x.e) - Math.max(now, x.s)); }
  const t = ticket(data, place, now); if (t && t.minutes >= minutes) sum = Math.min(sum, t.price);
  return Math.round(sum * 100) / 100;
}
/** Everything the screen says about a place at one moment. state: 'paid', 'free' (now, later paid), 'always' (never paid) or 'unsure'. */
function status(data, place, now){
  const today = hours(data, place, Math.floor(now / DAY)), list = stretches(data, place, now), at = list.find(x => x.s <= now), next = list.find(x => x.s > now), t = ticket(data, place, now), out = {holiday:today.odd, ticket:t};
  if (!place.r || !(place.r.length)) return {...out, state:'unsure'};
  if (!list.length) return {...out, state:data.rules.length && place.r.some(([n]) => !data.rules[n].a && data.rules[n].t.length) ? 'always' : 'unsure'};
  if (!at) return {...out, state:'free', from:next.s, next:next.fare ? (({hour, kind}) => ({hour, kind}))(status(data, place, next.s)) : null, cost:[1, 2, 4].map(h => cost(data, place, now, h * 60))};
  // paid until the first gap, also when the price changes on the way
  let until = at.e; for (const x of list) if (x.s <= until && x.e > until) until = x.e;
  if (!at.fare) return {...out, state:'unsure', until};
  const change = list.find(x => x.s > now && x.s < until && x.fare && !same(x.fare, at.fare));
  return {...out, state:'paid', until:until - now > 7 * DAY ? null : until, again:list.find(x => x.s > until)?.s, max:at.max, ...hourly(at.fare), ...(t && t.price <= price(at.fare, 60) && {hour:t.price, kind:'day'}), changes:change ? {at:change.s, ...hourly(change.fare)} : null, cost:[1, 2, 4].map(h => at.max && h * 60 > at.max ? undefined : cost(data, place, now, h * 60))};
}
/** One hour in words: the price, and whether every hour costs the same or only the first. Kind 'day': one amount, however short you stay. */
function hourly(fare){
  const one = price(fare, 60), two = price(fare, 120), four = price(fare, 240), long = one > 0 && one === four;
  return {hour:one, kind:long ? 'day' : Math.abs(two - 2 * one) < .06 && Math.abs(four - 4 * one) < .12 ? 'hour' : 'first'};
}

// ---------- garages ----------
const OLD = 24 * 30.5; // days after which a garage price of the register counts as old
const dayOf = n => Date.UTC(Math.floor(n / 1e4), Math.floor(n / 100) % 100 - 1, n % 100) / 864e5;
/** What is known about a garage; later: the first hour is free and after that you pay. Known is true only for a price that was checked by hand or changed in the register in the last two years. */
function garage(data, g, now){
  const today = Math.floor(now / DAY), q = g.live;
  if (q) {
    const [one, two, four] = [1, 2, 4].map(h => qcost(q, now, h * 60)); if (one === null || four === null) return {known:false, live:q.at, more:q.all};
    const most = q.max.filter(x => counts([x[0], 0], now)).map(x => x[1]), day = most.length ? Math.max(...most) : 0;
    return {known:true, live:q.at, day, more:q.more, hour:one, kind:one > 0 && one === four ? 'day' : Math.abs(two - 2 * one) < .06 && Math.abs(four - 4 * one) < .12 ? 'hour' : 'first', low:qcost(q, now, 60, true), later:!one && four > 0, cost:h => qcost(q, now, h * 60)};
  }
  const own = g.own && dayOf(+g.own.on.replace(/-/g, '')) > today - 400 ? g.own : null;
  if (own?.closed) return {closed:own.closed, known:true, on:own.on, by:own.by};
  if (own) {
    const cost = h => { const c = price(own.fare, h * 60); return own.day ? Math.min(c, own.day) : c; }, now1 = hourly(own.fare);
    return {known:true, on:own.on, by:own.by, day:own.day, note:own.note, ...now1, later:!now1.hour && cost(24) > 0, cost};
  }
  if (!g.r) return {known:false};
  const list = stretches(data, g, now), at = list.find(x => x.s <= now), first = at || list[0], known = !!g.s && dayOf(g.s) > today - OLD;
  const t = ticket(data, g, now), out = {known, since:g.s || 0, day:t?.price};
  if (!list.length) return {...out, hour:0, kind:'hour', cost:() => 0};
  if (!first.fare) return {known:false};
  return {...out, ...hourly(first.fare), cost:h => cost(data, g, now, h * 60)};
}

// ---------- Q-Park ----------
const WEEK = {maandag:0, dinsdag:1, woensdag:2, donderdag:3, vrijdag:4, zaterdag:5, zondag:6}, NAME = Object.keys(WEEK).join('|'), ALWAYS = 999999;
/** The weekdays in a line such as "Maandag t/m woensdag & zondag": a list, and the line without them. */
function days(line){
  const set = new Set(), rest = line.replace(new RegExp(`(${NAME}) *(?:-|–|t/m|tot en met) *(${NAME})`, 'g'), (_, a, b) => { for (let d = WEEK[a]; ; d = (d + 1) % 7) { set.add(d); if (d === WEEK[b]) return ' '; } }).replace(new RegExp(NAME, 'g'), d => { set.add(WEEK[d]); return ' '; });
  return {on:set.size ? [...set] : [0, 1, 2, 3, 4, 5, 6], rest};
}
const clock = (h, m) => +h * 60 + +(m || 0);
/** What Q-Park's website says about one garage: {parts:[[weekdays, [start, end] of the clock or 0, from minute, to minute, amount, step, lowest amount]], max:[[weekdays, amount]], more:[lines we cannot count with], all:[every line]}. Null when it says nothing. */
function qpark(groups){
  const parts = [], max = [], more = [], all = [];
  // "Zaterdag (hele dag) & donderdag (18.00-21.00), per 19 minuten" is two lines in one
  const split = t => { const m = /^(.+? \(hele dag\)) (?:&|en) ([^(]+\([^)]+\))(.*)$/i.exec(String(t.Name || '').replace(/\s+/g, ' ')); return m ? [{...t, Name:m[1].replace(/ \(hele dag\)/i, '') + m[3]}, {...t, Name:m[2] + m[3]}] : [t]; };
  for (const g of Array.isArray(groups) ? groups : []) for (const t of (g?.Tariffs || []).flatMap(split)) {
    const name = String(t.Name || '').replace(/\s+/g, ' ').trim(), said = String(t.FormattedPrice || '').trim(), group = String(g.GroupName || ''), sums = [...said.matchAll(/(\d+)[,.](\d\d)/g)].map(m => +(m[1] + '.' + m[2]));
    if (!name || !said) continue;
    all.push(`${name}: ${said}`);
    // "Per 15 minuten" can stand in the heading, with only days and hours in the lines below it
    const {on, rest} = days(((/^per \d* ?(uur|minuten)/i.test(group) ? group + ' ' : '') + name).toLowerCase()), high = /^gratis$/i.test(said) ? 0 : sums.length ? Math.max(...sums) : NaN, low = sums.length > 1 ? Math.min(...sums) : high;
    let span = 0; const line = rest.replace(/\(excl\. koopavond\)/, ' ').replace(/of (?:een )?gedeelte (?:hiervan|daarvan)/g, ' ').replace(/(\d\d?)[.:](\d\d)(?: uur)? *(?:-|–|tot|t\/m) *(\d\d?)[.:](\d\d)(?: uur)?/, (_, a, b, c, d) => { span = [clock(a, b), clock(c, d)]; return ' '; }).replace(/[(),&:]| en /g, ' ').replace(/\s+/g, ' ').trim();
    const m = /^(?:(eerste|na) (\d+) (uur|uren|minuten) ?)?(?:per (?:(\d+) )?(uur|minuten))?$/.exec(line), usual = !/avond|nacht|event|evenement|abonnement|online/i.test(group);
    if (usual && !isNaN(high) && !span && /^(?:maximaal|max\.?) (?:dagtarief|per 24 uur)$/.test(line)) max.push([on, high]);
    else if (usual && !isNaN(high) && m && line) {
      const cut = m[2] ? m[2] * (m[3] === 'minuten' ? 1 : 60) : 0, step = m[5] ? (m[4] || 1) * (m[5] === 'uur' ? 60 : 1) : m[1] === 'eerste' ? cut : 0;
      if (step > 0) parts.push([on, span, m[1] === 'na' ? cut : 0, m[1] === 'eerste' ? cut : ALWAYS, high, step, low]); else more.push(`${name}: ${said}`);
    } else more.push(`${name}: ${said}`);
  }
  return all.length ? {parts, max, more, all} : null;
}
/** Whether a line counts at a wall minute; hours past midnight belong to the day on which they started. */
function counts([on, span], t){
  const d = Math.floor(t / DAY), m = t - d * DAY, today = on.includes(weekday(d)); if (!span) return today;
  const [a, b] = span; return b > a ? today && m >= a && m < b : today && m >= a || m < b && on.includes(weekday(d - 1));
}
/** What so many minutes cost from now, block by block, because the price can change on the way; null when a part is not known. */
function qcost(q, now, minutes, cheap){
  let sum = 0;
  for (let e = 0, n = 0; e < minutes; n++) {
    const fit = q.parts.filter(p => e >= p[2] && e < p[3] && counts(p, now + e)), best = fit.some(p => p[1]) ? fit.filter(p => p[1]) : fit; if (!best.length || n > 2000) return null;
    const p = best.reduce((x, y) => (cheap ? y[6] < x[6] : y[4] > x[4]) ? y : x); sum += cheap ? p[6] : p[4]; e += p[5];
  }
  const most = q.max.filter(x => counts([x[0], 0], now)).map(x => x[1]); return Math.round((most.length ? Math.min(sum, Math.max(...most)) : sum) * 100) / 100;
}

// ---------- cheaper nearby ----------
const DETOUR = 1.3; // streets are not straight lines
const walk = m => Math.max(1, Math.round(m * DETOUR / 80)); // minutes, at a calm 80 metres a minute
/** Places near a point where the same stay costs clearly less, the nearest first; each next one is cheaper than the one before. */
function cheaper(data, at, here, now, h = 2, reach = 1500){
  const own = here && cost(data, here, now, h * 60), date = ymd(Math.floor(now / DAY)), found = [];
  if (!own) return [];
  const [la, lo] = at, dy = reach / 111320, dx = dy / Math.cos(la * RAD);
  for (const a of data.areas) {
    if (a.k || a === here || !a.r || !valid(a, date) || a.box[0] > la + dy || a.box[2] < la - dy || a.box[1] > lo + dx || a.box[3] < lo - dx) continue;
    let near = {m:Infinity}; for (const p of a.polys) { const n = nearest(at, p[0]); if (n.m < near.m) near = n; }
    if (near.m > reach) continue;
    const s = status(data, a, now), c = s.state === 'always' ? 0 : s.state === 'unsure' || s.holiday || s.max && s.max < h * 60 ? null : cost(data, a, now, h * 60);
    if (c !== null) found.push({area:a, m:near.m, point:near.point, cost:c});
  }
  for (const g of data.spots) {
    const m = metres(at, g.at); if (m > reach) continue;
    const i = garage(data, g, now); if (!i.known || i.closed) continue;
    const c = i.cost(h); if (c !== null) found.push({spot:g, m, point:g.at, cost:c});
  }
  let best = own - .2; const out = []; // twenty cents is not worth a walk
  for (const f of found.sort((a, b) => a.m - b.m)) if (f.cost < best) { out.push({...f, walk:walk(f.m)}); best = f.cost - .2; }
  return out;
}
/** The register's name for a municipality: "'s-Gravenhage", "Bergen (NH)". */
const plain = s => (s || '').toLowerCase().normalize('NFD').replace(/[^a-z]/g, '').replace(/^gemeente/, '');
const townOf = (data, name) => { const k = plain(name); return Object.values(data.towns).filter(t => plain(t.n) === k).sort((a, b) => b.paid - a.paid)[0] || null; };

root.Core = {wall, ymd, weekday, decode, metres, nearest, open, covers, valid, areaAt, hours, price, stretches, ticket, cost, status, hourly, garage, qpark, cheaper, walk, townOf, DAY};
})(typeof window === 'undefined' ? globalThis : window);
if (typeof module !== 'undefined') module.exports = globalThis.Core;
