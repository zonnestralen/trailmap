// Weerjaren: what is worth telling. One month in figures for the summary, and the stories on the start screen. No screen code.
(function(root){
'use strict';
const Y = typeof module !== 'undefined' ? require('./years.js') : root.Years, K = typeof module !== 'undefined' ? require('./climate.js') : root.Climate;
const {has, num, parts, dim, at, lastDay} = Y;

/** Place of year y in a list [{y, v}]: {rank, high, of, first, share}; share = the part of the years that went at least as far (0.02 = very rare). */
function rank(list, y){
  const me = list.find(o => o.y === y); if (!me || list.length < 2) return null;
  const hi = 1 + list.filter(o => o.v > me.v).length, lo = 1 + list.filter(o => o.v < me.v).length, high = hi <= lo;
  return {rank:Math.min(hi, lo), high, of:list.length, first:list[0].y, tie:list.some(o => o.y !== y && o.v === me.v), share:list.filter(o => high ? o.v >= me.v : o.v <= me.v).length / list.length};
}
/** The last month KNMI has completely. */
function lastMonth(st){
  const l = lastDay(st); if (l === null) return null;
  const p = parts(l), whole = p.d === dim(p.y, p.m); return whole ? {y:p.y, m:p.m} : p.m === 1 ? {y:p.y - 1, m:12} : {y:p.y, m:p.m - 1};
}
/**
 * One month: {y, m, upto (last measured day), done, days:[{d, n, TG}], per:{TG:{v, normal, all, rank}, ...}, hot, cold, wet, sunny, n:{frost, ice, ...}}.
 * null when nothing was measured in it.
 */
function month(st, y, m){
  const p = {kind:'month', y, m}, last = lastDay(st), a = num(y, m, 1), len = dim(y, m); if (last === null || a > last) return null;
  const to = Math.min(a + len - 1, last), days = [], per = {}, n = {};
  for (let i = 0; i < len; i++) days.push({d:i + 1, n:a + i, TG:a + i <= last ? at(st, 'TG', a + i) : null});
  if (!days.some(o => has(o.TG))) return null;
  for (const k of Y.VARS) { const C = Y.compare(st, {k, p, count:10}); per[k] = {v:C.value, normal:C.normal, all:C.all, rank:has(C.value) ? rank(C.all, y) : null}; }
  const best = (k, s) => { let r = null; for (let i = a; i <= to; i++) { const v = at(st, k, i); if (has(v) && (!r || (v - r.v) * s > 0)) r = {n:i, v}; } return r; };
  for (const c of K.COUNTERS) if (!c.waves) { let q = 0, ok = 0; for (let i = a; i <= to; i++) { const v = at(st, c.k, i); if (has(v)) { ok++; if (c.test(v)) q++; } } n[c.id] = ok ? q : null; }
  return {y, m, upto:to - a + 1, done:to === a + len - 1, days, per, hot:best('TX', 1), cold:best('TN', -1), wet:best('RH', 1), sunny:best('SQ', 1), n};
}
/** Besides the temperature: the measure in which this month was most unusual, or null when nothing was (among the outer fifth). */
function standout(M){
  const l = ['RH', 'SQ', 'FG'].map(k => ({k, ...M.per[k], r:M.per[k].rank})).filter(o => o.r && o.r.of >= 20 && o.r.share <= .2);
  return l.sort((a, b) => a.r.share - b.r.share)[0] || null;
}

/** The run of days up to the last measured one for which test holds. */
function running(st, k, test){ let c = 0; for (let n = lastDay(st); n !== null && n >= st.start; n--) { const v = at(st, k, n); if (!has(v) || !test(v)) break; c++; } return c; }

/**
 * Things worth knowing, the rarest first, one per subject: [{id, score, ...figures}].
 * today = day number, fc = the forecast per day.
 */
function stories(st, fc, today){
  const last = lastDay(st), out = []; if (last === null) return out;
  const p = parts(last), full = p.m === 1 ? p.y - 1 : p.y, cut = K.cutoff(st, full), group = {warm:'heat', summer:'heat', tropical:'heat', heat:'heat', frost:'cold', ice:'cold', dry:'rain'};
  // a day ahead that comes near the record of its date
  const rec = K.dateRecords(st); let near = null;
  for (let n = today + 1; n <= today + 7; n++) {
    const f = fc[n], q = parts(n), r = rec[String(q.m).padStart(2, '0') + String(q.d).padStart(2, '0')]; if (!f || !r) continue;
    for (const [k, i, s] of [['TX', 0, 1], ['TN', 2, -1]]) if (has(f[k]) && has(r[i])) { const over = (f[k] - r[i]) * s; if (over >= -10 && (!near || over > near.over)) near = {id:'ahead', group:'ahead', k, n, v:f[k], rec:r[i], recY:r[i + 1], over, score:over > 0 ? 1.2 : 1}; }
  }
  if (near) out.push(near);
  // this year's counters against the same part of every other year; January alone says little, so then the year before
  for (const c of K.COUNTERS) {
    const l = K.counter(st, c.id, cut).map(o => ({y:o.y, v:o.n})), r = rank(l, full), me = l.find(o => o.y === full); if (!r || l.length < 20) continue;
    if (r.high ? !me.v : c.id !== 'frost' || cut.m < 3) continue; // few hot days or none at all is no news
    out.push({id:'count', c:c.id, group:group[c.id], v:me.v, list:l, r, cut, y:full, score:1 - r.share + (c.id === 'summer' ? .001 : 0)});
  }
  { const C = Y.compare(st, {k:'TG', p:{kind:'year', y:full, m:1}, count:10}), r = has(C.value) && rank(C.all, full); if (r) out.push({id:'year', group:'year', v:C.value, list:C.all, r, cut, y:full, score:1 - r.share}); }
  // the last whole month
  const lm = lastMonth(st), M = month(st, lm.y, lm.m);
  if (M) { const s = standout(M), t = M.per.TG, a = t.rank && {k:'TG', ...t, r:t.rank}, b = s && (!a || s.r.share < a.r.share) ? s : a; if (b) out.push({id:'month', group:'month', k:b.k, v:b.v, list:b.all, r:b.r, y:lm.y, m:lm.m, score:1 - b.r.share}); }
  // the winter so far
  const w = K.hellmann(st), now = w[w.length - 1];
  if (now?.open && now.sofar > 0) { const l = w.map(o => ({y:o.y, v:o.sofar})), r = rank(l, now.y); if (r?.high) out.push({id:'winter', group:'cold', v:now.sofar, list:l, r, y:now.y, score:1 - r.share}); }
  for (const [c, k, test] of [['dry', 'RH', v => v < 10], ['wet', 'RH', v => v >= 10], ['frosty', 'TN', v => v < 0], ['hot', 'TX', v => v >= 250]]) { const d = running(st, k, test); if (d >= 5) out.push({id:'run', group:'run', c, days:d, n:last, score:Math.min(1.1, .7 + d * .025)}); }
  // always there: what this date once saw
  const {list, rec:on} = Y.thisDay(st, parts(today).m, parts(today).d), q = [['TX', 1], ['TN', -1]].map(([k, s]) => on[k] && {k, y:on[k].y, v:on[k][k], far:s * (on[k][k] - K.mean(list.filter(o => has(o[k])).map(o => o[k])))}).filter(Boolean).sort((a, b) => b.far - a.far)[0];
  if (q) out.push({id:'date', group:'date', ...q, n:today, score:.5});
  const seen = new Set(); return out.filter(o => o.score >= .6 || o.id === 'date').sort((a, b) => b.score - a.score).filter(o => !seen.has(o.group) && seen.add(o.group));
}
/** Another story first every day, but only from the strong ones. */
function turn(list, today){ const s = list.filter(o => o.score >= .85), i = s.length ? today % s.length : 0; return s.length > 1 && s[0].score < 1 ? [...s.slice(i), ...s.slice(0, i), ...list.slice(s.length)] : list; }

root.Moments = {rank, lastMonth, month, standout, running, stories, turn};
if (typeof module !== 'undefined') module.exports = root.Moments;
})(typeof window !== 'undefined' ? window : globalThis);
