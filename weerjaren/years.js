// Weerjaren: the calculations. No screen code, so test/years.test.js can run it in Node.
// KNMI gives tenths (0.1 °C, 0.1 mm, 0.1 h, 0.1 m/s); everything here stays in tenths until show().
(function(root){
'use strict';
const DAY = 864e5;
const num = (y, m, d) => Math.round(Date.UTC(y, m - 1, d) / DAY);           // day number, m = 1..12
const parts = n => { const t = new Date(n * DAY); return {y:t.getUTCFullYear(), m:t.getUTCMonth() + 1, d:t.getUTCDate()}; };
const dim = (y, m) => new Date(Date.UTC(y, m, 0)).getUTCDate();             // days in month
const iso = n => new Date(n * DAY).toISOString().slice(0, 10);
const fromIso = s => num(+s.slice(0, 4), +s.slice(5, 7), +s.slice(8, 10));
const has = v => v !== null && v !== undefined && !Number.isNaN(v);

const VARS = ['TG', 'TX', 'TN', 'RH', 'SQ', 'FG'];
const MEASURES = {
  TG:{name:'Average', long:'average temperature', unit:'°', f:.1, dec:1, high:'warmest', low:'coldest', more:'warmer', less:'colder'},
  TX:{name:'Maximum', long:'maximum temperature', unit:'°', f:.1, dec:1, high:'warmest', low:'coldest', more:'warmer', less:'colder'},
  TN:{name:'Minimum', long:'minimum temperature', unit:'°', f:.1, dec:1, high:'mildest', low:'coldest', more:'milder', less:'colder'},
  RH:{name:'Rain', long:'rain', unit:' mm', f:.1, dec:0, sum:true, high:'wettest', low:'driest', more:'wetter', less:'drier'},
  SQ:{name:'Sun', long:'sunshine', unit:' h', f:.1, dec:0, sum:true, high:'sunniest', low:'dullest', more:'more', less:'less'},
  FG:{name:'Wind', long:'average wind', unit:' km/h', f:.36, dec:0, high:'windiest', low:'calmest', more:'windier', less:'calmer'},
};
/** 81 -> "8.1°". day = one single day, where rain and sun need a decimal. */
function show(k, v, day){
  if (!has(v)) return '–';
  const m = MEASURES[k], s = (v * m.f).toFixed(day && m.sum ? 1 : m.dec);
  return (Number(s) === 0 ? s.replace('-', '') : s.replace('-', '−')) + m.unit;
}

// ---------- the stored days of one station: {start, days, TG:[..], TX:[..], ...} ----------
const empty = () => Object.assign({start:0, days:0}, Object.fromEntries(VARS.map(k => [k, []])));
/** KNMI rows (fmt=json) -> [{n, TG, ...}]. -1 for rain and sun means "less than 0.05", so 0. */
function rows(json){
  if (!Array.isArray(json)) throw new Error('KNMI sent something unexpected');
  const out = [];
  for (const r of json) {
    const s = String(r.date || ''), n = /^\d{8}$/.test(s) ? num(+s.slice(0, 4), +s.slice(4, 6), +s.slice(6)) : /^\d{4}-\d\d-\d\d/.test(s) ? fromIso(s) : NaN;
    if (Number.isNaN(n)) continue;
    const o = {n}; let any = false;
    for (const k of VARS) {
      const raw = r[k], v = raw === null || raw === undefined || String(raw).trim() === '' ? null : Number(raw);
      o[k] = !has(v) ? null : v < 0 && (k === 'RH' || k === 'SQ') ? 0 : v;
      if (has(o[k])) any = true;
    }
    if (any) out.push(o);
  }
  return out;
}
/** Adds rows to the stored days; new figures replace old ones (KNMI corrects recent days). */
function merge(st, list){
  if (!list.length) return st;
  let a = Infinity, b = -Infinity;
  for (const r of list) { if (r.n < a) a = r.n; if (r.n > b) b = r.n; }
  if (st.days) { a = Math.min(a, st.start); b = Math.max(b, st.start + st.days - 1); }
  const o = {start:a, days:b - a + 1}, off = st.start - a;
  for (const k of VARS) { o[k] = new Array(o.days).fill(null); for (let i = 0; i < st.days; i++) o[k][off + i] = st[k][i]; }
  for (const r of list) for (const k of VARS) if (has(r[k])) o[k][r.n - a] = r[k];
  return o;
}
const at = (st, k, n) => { const i = n - st.start; return i >= 0 && i < st.days ? st[k][i] : null; };
/** The last day with a temperature: later days are not complete yet. */
function lastDay(st){ for (let i = st.days - 1; i >= 0; i--) if (has(st.TG[i])) return st.start + i; return null; }

/** Open-Meteo daily answer (asked in GMT, like KNMI's days) -> {dayNumber: {TG, ...}} in tenths. */
function forecast(j){
  const d = j.daily, o = {}, r = (v, f) => has(v) ? Math.round(v * f) : null;
  d.time.forEach((t, i) => { o[fromIso(t)] = {TG:r(d.temperature_2m_mean[i], 10), TX:r(d.temperature_2m_max[i], 10), TN:r(d.temperature_2m_min[i], 10),
    RH:r(d.precipitation_sum[i], 10), SQ:r(d.sunshine_duration[i], 1 / 360), FG:r(d.wind_speed_10m_mean[i], 10 / 3.6)}; });
  return o;
}

/** The newest day there is something to show for: today, or the end of the forecast. */
function reach(fc, n){ for (const d in fc) if (+d > n && has(fc[d]?.TG)) n = +d; return n; }

// ---------- periods: {kind:'month'|'season'|'year', y, m}, y and m are where it starts ----------
const LEN = {month:1, season:3, year:12};
/** The days of a period as [month offset, day]. 29 February only when the chosen year has one. */
function slots(p){
  const out = [];
  for (let o = 0; o < LEN[p.kind]; o++) { const m0 = p.m - 1 + o, y = p.y + Math.floor(m0 / 12), m = m0 % 12 + 1; for (let d = 1; d <= dim(y, m); d++) out.push({y:y - p.y, m, d}); }
  return out;
}
const slotDay = (s, y) => s.d > dim(y + s.y, s.m) ? null : num(y + s.y, s.m, s.d);
function current(kind, n){
  const {y, m} = parts(n);
  if (kind === 'month') return {kind, y, m};
  if (kind === 'year') return {kind, y, m:1};
  const s = m === 12 ? 12 : Math.floor(m / 3) * 3 || 12;
  return {kind, y:m < 3 ? y - 1 : y, m:s};
}
function step(p, dir){
  const t = p.y * 12 + p.m - 1 + dir * LEN[p.kind];
  return {kind:p.kind, y:Math.floor(t / 12), m:t % 12 + 1};
}

const line = (st, k, sl, y) => sl.map(s => { const n = slotDay(s, y); return n === null ? null : at(st, k, n); });
/** Total or mean of slots 0..upto; null when more than a tenth of the days is missing. */
function stat(k, vals, sl, y, upto){
  let sum = 0, c = 0, exist = 0;
  for (let i = 0; i <= upto; i++) { if (slotDay(sl[i], y) !== null) exist++; if (has(vals[i])) { sum += vals[i]; c++; } }
  if (!c || c < exist * .9) return null;
  return MEASURES[k].sum ? sum / c * exist : sum / c;
}
/** Running total. A missing day adds nothing; the line stops at the last known day. */
function cumulate(vals){
  let last = -1, t = 0; vals.forEach((v, i) => { if (has(v)) last = i; });
  if (vals.filter(has).length < (last + 1) * .9) return vals.map(() => null);
  return vals.map((v, i) => i > last ? null : (t += has(v) ? v : 0));
}
/** Centred 7-day mean, so that ten years of daily lines stay readable over a season or a year. */
function smooth(vals){
  return vals.map((x, i) => { if (!has(x)) return null; let s = 0, c = 0; for (let j = Math.max(0, i - 3); j <= Math.min(vals.length - 1, i + 3); j++) if (has(vals[j])) { s += vals[j]; c++; } return c > 3 ? s / c : null; });
}
const mean = a => a.length ? a.reduce((x, y) => x + y, 0) / a.length : null;

/** Everything the Compare screen needs. opt: {k, p, count, hidden:[years], add, fc} */
function compare(st, opt){
  const {k, p, count, hidden = [], add = false, fc = {}} = opt, sl = slots(p), M = MEASURES[k];
  const last = lastDay(st), first = st.start;
  const base = line(st, k, sl, p.y);
  let upto = -1; sl.forEach((s, i) => { const n = slotDay(s, p.y); if (n !== null && last !== null && n <= last) upto = i; });
  // measured days first, then the forecast for the days KNMI doesn't have yet
  let fcTo = -1;
  const full = base.map((v, i) => { if (i <= upto) return v; const f = fc[slotDay(sl[i], p.y)]?.[k]; if (has(f) && (fcTo === i - 1 || i === upto + 1)) { fcTo = i; return f; } return null; });
  const draw = v => add && M.sum ? cumulate(v) : p.kind === 'month' ? v : smooth(v);
  const mine = draw(full);
  const years = [];
  for (let y = p.y - 1; y >= p.y - count; y--) {
    const raw = line(st, k, sl, y); if (!raw.some(has)) continue;
    years.push({y, raw, draw:draw(raw), stat:upto >= 0 ? stat(k, raw, sl, y, upto) : null, whole:stat(k, raw, sl, y, sl.length - 1), hidden:hidden.includes(y)});
  }
  const vis = years.filter(o => !o.hidden), col = i => vis.map(o => ({y:o.y, v:o.draw[i]})).filter(o => has(o.v));
  const band = sl.map((_, i) => { const c = col(i); if (!c.length) return null; const lo = c.reduce((a, b) => b.v < a.v ? b : a), hi = c.reduce((a, b) => b.v > a.v ? b : a); return {lo, hi, avg:mean(c.map(o => o.v))}; });
  const value = upto >= 0 ? stat(k, base, sl, p.y, upto) : null;
  const known = vis.filter(o => has(o.stat)), avg = mean(known.map(o => o.stat));
  const hiRank = 1 + known.filter(o => o.stat > value).length, loRank = 1 + known.filter(o => o.stat < value).length;
  // the same days in every year KNMI has
  const all = [];
  if (upto >= 0) for (let y = parts(first).y - 1; y <= (last === null ? p.y : parts(last).y); y++) { const v = y === p.y ? value : stat(k, line(st, k, sl, y), sl, y, upto); if (has(v)) all.push({y, v}); }
  const norm = all.filter(o => o.y >= 1991 && o.y <= 2020);
  const withFc = fcTo > upto ? stat(k, full, sl, p.y, fcTo) : null;
  // nothing measured yet: what the forecast expects for the first days, next to the same days in earlier years
  const same = upto < 0 && fcTo >= 0 ? vis.map(o => stat(k, o.raw, sl, o.y, fcTo)).filter(has) : [];
  const ahead = upto < 0 && has(withFc) ? {v:withFc, avg:mean(same), n:same.length} : null;
  return {sl, upto, fcTo, full, mine, years, band, value, avg, of:known.length + 1, hiRank, loRank, all, ahead,
    normal:norm.length >= 27 ? mean(norm.map(o => o.v)) : null, withFc, done:upto === sl.length - 1};
}

/** Two stations over the same days of a period: {to: last shared slot, rows:[{k, a, b}], warmer, colder, days}. */
function places(a, b, p){
  const sl = slots(p), la = lastDay(a), lb = lastDay(b), end = la === null || lb === null ? -Infinity : Math.min(la, lb);
  let to = -1; sl.forEach((s, i) => { const n = slotDay(s, p.y); if (n !== null && n <= end) to = i; });
  if (to < 0) return {to, rows:[], warmer:0, colder:0, days:0};
  const l = (st, k) => stat(k, line(st, k, sl, p.y), sl, p.y, to), x = line(a, 'TG', sl, p.y), y = line(b, 'TG', sl, p.y); let warmer = 0, colder = 0, days = 0;
  for (let i = 0; i <= to; i++) if (has(x[i]) && has(y[i])) { days++; if (x[i] > y[i]) warmer++; if (x[i] < y[i]) colder++; }
  return {to, rows:VARS.map(k => ({k, a:l(a, k), b:l(b, k)})), warmer, colder, days};
}

/** One calendar day through the years, newest first, plus the records of all years. */
function thisDay(st, m, d, fc = {}, today = null){
  const last = lastDay(st), list = [], rec = {};
  if (last === null) return {list, rec};
  for (let y = parts(Math.max(last, today || last)).y; y >= parts(st.start).y; y--) {
    if (d > dim(y, m)) continue;
    const n = num(y, m, d), o = {y, n};
    const est = n > last; if (est && !fc[n]) continue;
    for (const k of VARS) o[k] = est ? fc[n][k] : at(st, k, n);
    o.est = est; if (VARS.some(k => has(o[k]))) list.push(o);
  }
  const best = (k, s) => list.reduce((a, o) => o.est || !has(o[k]) || (a && (o[k] - a[k]) * s <= 0) ? a : o, null);
  rec.TX = best('TX', 1); rec.TN = best('TN', -1); rec.RH = best('RH', 1); rec.SQ = best('SQ', 1); rec.FG = best('FG', 1);
  return {list, rec};
}

root.Years = {DAY, num, parts, dim, iso, fromIso, has, VARS, MEASURES, show, empty, rows, merge, at, lastDay, forecast, reach, slots, slotDay, current, step, stat, cumulate, smooth, compare, places, thisDay};
if (typeof module !== 'undefined') module.exports = root.Years;
})(typeof window !== 'undefined' ? window : globalThis);
