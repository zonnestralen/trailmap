// Weerjaren: counters, winter score, heating demand, records, trend and calendar. No screen code.
// Like years.js it works on the stored days of one station, in KNMI's tenths.
(function(root){
'use strict';
const Y = typeof module !== 'undefined' ? require('./years.js') : root.Years, {has, num, parts, dim, at, lastDay} = Y;
const mean = a => a.length ? a.reduce((x, y) => x + y, 0) / a.length : null;

// Everything below is asked for on every tap, so remember it per loaded station (st is replaced, never changed).
const memo = new WeakMap();
const once = (st, key, f) => { let m = memo.get(st); if (!m) memo.set(st, m = new Map()); if (!m.has(key)) m.set(key, f()); return m.get(key); };
const firstYear = st => parts(st.start).y;

// ---------- days that count ----------
const COUNTERS = [
  {id:'frost', name:'Frost days', def:'Minimum below 0°', k:'TN', test:v => v < 0},
  {id:'ice', name:'Ice days', def:'Maximum below 0°, freezing all day', k:'TX', test:v => v < 0},
  {id:'warm', name:'Warm days', def:'Maximum 20° or more', k:'TX', test:v => v >= 200},
  {id:'summer', name:'Summer days', def:'Maximum 25° or more', k:'TX', test:v => v >= 250},
  {id:'tropical', name:'Tropical days', def:'Maximum 30° or more', k:'TX', test:v => v >= 300},
  {id:'dry', name:'Dry days', def:'Less than 1 mm of rain', k:'RH', test:v => v < 10},
  {id:'heat', name:'Heat waves', def:'At least 5 days of 25° or more in a row, 3 of them 30° or more', k:'TX', waves:true},
];
/** Heat waves of the whole history: [{a, b, days, top}], day numbers. */
const heatwaves = st => once(st, 'waves', () => {
  const out = []; let run = [];
  const close = () => { if (run.length >= 5 && run.filter(n => at(st, 'TX', n) >= 300).length >= 3) out.push({a:run[0], b:run[run.length - 1], days:run.length, top:Math.max(...run.map(n => at(st, 'TX', n)))}); run = []; };
  for (let i = 0; i < st.days; i++) { const v = st.TX[i]; if (has(v) && v >= 250) run.push(st.start + i); else close(); }
  close(); return out;
});
/** One counter for every year, up to the same calendar day: [{y, n}]. Years that miss over a tenth of the days are left out. */
function counter(st, id, cut){
  return once(st, `c${id}${cut.m}-${cut.d}`, () => {
    const c = COUNTERS.find(x => x.id === id), out = [], last = lastDay(st); if (last === null) return out;
    for (let y = firstYear(st); y <= parts(last).y; y++) {
      const a = num(y, 1, 1), b = num(y, cut.m, Math.min(cut.d, dim(y, cut.m))); let n = 0, ok = 0;
      for (let i = a; i <= b; i++) { const v = at(st, c.k, i); if (has(v)) { ok++; if (!c.waves && c.test(v)) n++; } }
      if (ok < (b - a + 1) * .9) continue;
      if (c.waves) n = heatwaves(st).filter(w => w.a >= a && w.b <= num(y, 12, 31) && w.a + 4 <= b).length;
      out.push({y, n});
    }
    return out;
  });
}
/** The part of the year that is compared: up to the last measured day for this year, else all of it. */
function cutoff(st, y){ const l = lastDay(st), p = l === null ? null : parts(l); return p && p.y === y ? {m:p.m, d:p.d, open:p.m < 12 || p.d < 31} : {m:12, d:31, open:false}; }

/** Longest run of days in a row for which test holds: {a, b, days}. A missing day ends a run. */
function spell(st, k, test, from = st.start, to = st.start + st.days - 1){
  let best = null, a = null;
  for (let n = from; n <= to + 1; n++) { const v = n <= to ? at(st, k, n) : null, ok = has(v) && test(v); if (ok && a === null) a = n; if (!ok && a !== null) { if (!best || n - a > best.days) best = {a, b:n - 1, days:n - a}; a = null; } }
  return best;
}

// ---------- winter score (Hellmann): all daily means below zero, November to March, without the minus sign ----------
const hellmann = st => once(st, 'hell', () => {
  const out = [], last = lastDay(st); if (last === null) return out;
  const p = parts(last), now = p.m >= 11 ? p.y : p.m <= 3 ? p.y - 1 : null, days = now === null ? null : last - num(now, 11, 1);
  for (let y = firstYear(st); y <= p.y; y++) {
    const a = num(y, 11, 1), b = num(y + 1, 3, 31); if (a > last) break;
    let s = 0, sofar = 0, ok = 0, cold = null; const to = Math.min(b, last);
    for (let n = a; n <= to; n++) { const v = at(st, 'TG', n); if (!has(v)) continue; ok++; if (v < 0) { s -= v; if (days !== null && n - a <= days) sofar -= v; } if (!cold || v < cold.v) cold = {n, v}; }
    if (ok < (to - a + 1) * .9) continue;
    out.push({y, s, sofar:days === null ? s : sofar, cold, open:to < b});
  }
  return out;
});
/** KNMI's names; below 100 it gives no limits, so neither does the app. s in tenths. */
const winterName = s => s > 3000 ? 'a severe winter' : s > 1600 ? 'a very cold winter' : s >= 1000 ? 'a cold winter' : '';

// ---------- heating demand: weighted degree days, 18° ----------
const weight = m => m >= 11 || m <= 2 ? 1.1 : m === 3 || m === 10 ? 1 : .8;
/** One month: {dd, days, full}; upto = last day of the month to count (to compare a month that is still running). */
function degreeDays(st, y, m, upto = 31){
  let s = 0, days = 0; const to = Math.min(upto, dim(y, m));
  for (let d = 1; d <= to; d++) { const v = at(st, 'TG', num(y, m, d)); if (has(v)) { days++; s += Math.max(0, 180 - v) / 10 * weight(m); } }
  return days ? {dd:s, days, full:days === dim(y, m)} : null;
}
/** Twelve months of y next to the average of the years before; a running month is compared up to the same day. */
function heating(st, y, count = 10){
  const months = [];
  for (let m = 1; m <= 12; m++) {
    const me = degreeDays(st, y, m), to = me && !me.full ? parts(lastDay(st)).m === m && parts(lastDay(st)).y === y ? parts(lastDay(st)).d : 31 : 31;
    const past = []; for (let q = y - 1; q >= y - count; q--) { const o = degreeDays(st, q, m, to); if (o && o.days >= to * .9 - 3) past.push(o.dd); }
    const whole = []; for (let q = y - 1; q >= y - count; q--) { const o = degreeDays(st, q, m); if (o && o.full) whole.push(o.dd); }
    const prev = degreeDays(st, y - 1, m, to);
    months.push({m, dd:me ? me.dd : null, open:!!me && !me.full, avg:mean(past), whole:mean(whole), prev:prev ? prev.dd : null});
  }
  const got = months.filter(o => has(o.dd) && has(o.avg));
  return {months, dd:got.reduce((a, o) => a + o.dd, 0), avg:got.reduce((a, o) => a + o.avg, 0), prev:got.every(o => has(o.prev)) ? got.reduce((a, o) => a + o.prev, 0) : null};
}
/** Your use in one month against a year earlier. The weather explains weather%; own% is the rest. */
function ownUse(ddNow, ddThen, now, then){
  if (!(ddNow > 0 && ddThen > 0 && now > 0 && then > 0)) return null;
  return {weather:(ddNow / ddThen - 1) * 100, use:(now / then - 1) * 100, own:(now / then / (ddNow / ddThen) - 1) * 100};
}

// ---------- records ----------
const RECORDS = [
  {id:'hot', name:'Hottest days', k:'TX', s:1}, {id:'cold', name:'Coldest nights', k:'TN', s:-1}, {id:'coldday', name:'Coldest days', sub:'by maximum', k:'TX', s:-1}, {id:'warmnight', name:'Warmest nights', k:'TN', s:1},
  {id:'wet', name:'Wettest days', k:'RH', s:1}, {id:'wind', name:'Windiest days', sub:'average over the day', k:'FG', s:1}, {id:'sun', name:'Sunniest days', k:'SQ', s:1},
];
/** The top days of one record, of all months or one: [{n, v}]. On a tie the oldest comes first. */
const top = (st, id, m = 0, len = 10) => once(st, `r${id}${m}${len}`, () => {
  const r = RECORDS.find(x => x.id === id), l = [];
  for (let i = 0; i < st.days; i++) { const v = st[r.k][i]; if (has(v) && (!m || parts(st.start + i).m === m)) l.push({n:st.start + i, v}); }
  return l.sort((a, b) => (b.v - a.v) * r.s || a.n - b.n).slice(0, len);
});
const spells = st => once(st, 'spells', () => [
  {name:'Longest dry spell', sub:'under 1 mm a day', r:spell(st, 'RH', v => v < 10)},
  {name:'Longest frost', sub:'freezing every night', r:spell(st, 'TN', v => v < 0)},
  {name:'Frozen solid', sub:'below zero day and night', r:spell(st, 'TX', v => v < 0)},
  {name:'Longest run of summer days', sub:'25° or more', r:spell(st, 'TX', v => v >= 250)},
].filter(o => o.r));
/**
 * The records of each calendar day for the morning notification, 'MMDD' -> [TX, year, TN, year, RH, year, FG, year].
 * This year's days take part too: today can't, because it isn't measured yet.
 */
function dateRecords(st){
  const o = {};
  for (let i = 0; i < st.days; i++) {
    const p = parts(st.start + i), key = String(p.m).padStart(2, '0') + String(p.d).padStart(2, '0'), r = o[key] || (o[key] = [null, 0, null, 0, null, 0, null, 0]);
    [['TX', 1], ['TN', -1], ['RH', 1], ['FG', 1]].forEach(([k, s], j) => { const v = st[k][i]; if (has(v) && (r[j * 2] === null || (v - r[j * 2]) * s > 0)) { r[j * 2] = v; r[j * 2 + 1] = p.y; } });
  }
  return o;
}

// ---------- the long term ----------
/** One figure per year for a period {kind, m}: [{y, v, open}]; open = the running one, up to its last day. */
const series = (st, k, kind, m) => once(st, `s${k}${kind}${m}`, () => {
  const out = [], last = lastDay(st); if (last === null) return out;
  for (let y = firstYear(st) - 1; y <= parts(last).y; y++) {
    const sl = Y.slots({kind, y, m}), a = Y.slotDay(sl[0], y), b = Y.slotDay(sl[sl.length - 1], y); if (a > last) break;
    const v = Y.stat(k, sl.map(s => at(st, k, Y.slotDay(s, y))), sl, y, sl.length - 1); if (has(v)) out.push({y, v, open:b > last});
  }
  return out;
});
/** Straight line through the finished years: {per10, a, b}, v = a + b * y. */
function trend(list){
  const l = list.filter(o => !o.open); if (l.length < 20) return null;
  const mx = mean(l.map(o => o.y)), my = mean(l.map(o => o.v)), b = l.reduce((s, o) => s + (o.y - mx) * (o.v - my), 0) / l.reduce((s, o) => s + (o.y - mx) ** 2, 0);
  // is it more than chance? the slope against its own standard error
  const a = my - b * mx, se = Math.sqrt(l.reduce((s, o) => s + (o.v - a - b * o.y) ** 2, 0) / (l.length - 2) / l.reduce((s, o) => s + (o.y - mx) ** 2, 0));
  return {a, b, per10:b * 10, clear:Math.abs(b) > 2 * se, from:l[0].y, to:l[l.length - 1].y};
}
/** Average of each year and the nine before it, for the calm line in the graph. */
const running = list => list.map(o => { const w = list.filter(q => !q.open && q.y > o.y - 10 && q.y <= o.y); return w.length >= 8 ? mean(w.map(q => q.v)) : null; });

// ---------- calendar ----------
/** What is usual on each calendar day (1991-2020, or all years when a station has fewer), over 15 days so it is calm. Key m*100+d. */
const usual = (st, k) => once(st, 'u' + k, () => {
  const sum = new Array(366).fill(0), c = new Array(366).fill(0), idx = p => num(2024, p.m, p.d) - num(2024, 1, 1);
  const add = (a, b) => { for (let i = 0; i < st.days; i++) { const p = parts(st.start + i), v = st[k][i]; if (p.y >= a && p.y <= b && has(v)) { sum[idx(p)] += v; c[idx(p)]++; } } };
  add(1991, 2020); if (c[0] < 25) { sum.fill(0); c.fill(0); add(0, 9999); }
  const o = {};
  for (let i = 0; i < 366; i++) { let s = 0, n = 0; for (let j = -7; j <= 7; j++) { const q = (i + j + 366) % 366; s += sum[q]; n += c[q]; } const p = parts(num(2024, 1, 1) + i); o[p.m * 100 + p.d] = n ? s / n : null; }
  return o;
});

/** How often something happened on this date: {years, frost, wet, sunny}. */
function odds(st, m, d){
  const o = {frost:[0, 0], warm:[0, 0], wet:[0, 0], sun:[0, 0]};
  for (let y = firstYear(st); y <= parts(lastDay(st) ?? st.start).y; y++) {
    if (d > dim(y, m)) continue; const n = num(y, m, d);
    for (const [id, k, t] of [['frost', 'TN', v => v < 0], ['warm', 'TX', v => v >= 200], ['wet', 'RH', v => v >= 10], ['sun', 'SQ', v => v >= 10]]) { const v = at(st, k, n); if (has(v)) { o[id][1]++; if (t(v)) o[id][0]++; } }
  }
  return o;
}

root.Climate = {COUNTERS, RECORDS, heatwaves, counter, cutoff, spell, hellmann, winterName, weight, degreeDays, heating, ownUse, top, spells, dateRecords, series, trend, running, usual, odds, mean};
if (typeof module !== 'undefined') module.exports = root.Climate;
})(typeof window !== 'undefined' ? window : globalThis);
