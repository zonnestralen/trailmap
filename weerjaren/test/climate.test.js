// Counters, winter score, heating demand, records and trend, on made-up days and on the real Rotterdam history.
const Y = require('../years.js'), C = require('../climate.js');
let n = 0, bad = 0;
const is = (what, got, want) => { n++; if (JSON.stringify(got) !== JSON.stringify(want)) { bad++; console.log(`FAIL ${what}: got ${JSON.stringify(got)}, want ${JSON.stringify(want)}`); } };
const near = (what, got, want, by) => is(`${what} (${got})`, Math.abs(got - want) <= by, true);
function make(a, b, f){ const l = []; for (let i = Y.fromIso(a); i <= Y.fromIso(b); i++) l.push({n:i, ...{TG:100, TX:150, TN:50, RH:20, SQ:30, FG:40}, ...f(Y.iso(i))}); return Y.merge(Y.empty(), l); }
const between = (s, a, b) => s >= a && s <= b;

let st = make('2020-01-01', '2026-12-21', s => between(s, '2026-07-01', '2026-07-05') ? {TX:s < '2026-07-04' ? 300 : 250} : between(s, '2025-08-01', '2025-08-06') ? {TX:s < '2025-08-03' ? 310 : 260} : between(s, '2026-01-10', '2026-01-12') ? {TN:-20, TG:-10, TX:s === '2026-01-11' ? -5 : 5} : between(s, '2026-04-01', '2026-04-20') ? {RH:0} : {});
is('heat wave: 5 days, 3 tropical', C.heatwaves(st).map(w => [Y.iso(w.a), w.days, w.top]), [['2026-07-01', 5, 300]]);
const cut = C.cutoff(st, 2026);
is('this year stops at the last day', cut, {m:12, d:21, open:true});
is('an earlier year is whole', C.cutoff(st, 2025), {m:12, d:31, open:false});
const c = id => C.counter(st, id, cut).find(o => o.y === 2026).n;
is('frost, ice, tropical, summer, dry, waves', [c('frost'), c('ice'), c('tropical'), c('summer'), c('dry'), c('heat')], [3, 1, 3, 5, 20, 1]);
is('counting stops at the cut-off', C.counter(st, 'tropical', {m:7, d:2}).find(o => o.y === 2026).n, 2);
is('longest dry spell', (s => [Y.iso(s.a), s.days])(C.spell(st, 'RH', v => v < 10)), ['2026-04-01', 20]);
is('a spell can run to the last day', C.spell(st, 'RH', v => v >= 10, Y.fromIso('2026-05-01')).b, Y.fromIso('2026-12-21'));
is('winter score', C.hellmann(st).find(o => o.y === 2025).s, 30);
is('same point last winter: January is not reached', C.hellmann(st).find(o => o.y === 2025).sofar, 0);
is('this winter is open', C.hellmann(st).find(o => o.y === 2026).open, true);
is('winter names', [C.winterName(990), C.winterName(1000), C.winterName(1601), C.winterName(3001)], ['', 'a cold winter', 'a very cold winter', 'a severe winter']);
near('degree days: (18-10) x 30 x 1.1', C.degreeDays(st, 2025, 11).dd, 264, 1e-6);
near('running month up to the 21st', C.heating(st, 2026).months[11].avg, 8 * 21 * 1.1, 1e-6);
is('running month is open', C.heating(st, 2026).months.map(o => o.open).lastIndexOf(true), 11);
const u = C.ownUse(120, 100, 110, 100);
near('20% colder, 10% more used: own use fell', u.own, -8.33, .01); near('weather part', u.weather, 20, 1e-9);
is('no figures, no answer', C.ownUse(0, 100, 1, 1), null);
is('hottest day', C.top(st, 'hot').slice(0, 1).map(o => [Y.iso(o.n), o.v]), [['2025-08-01', 310]]);
is('record of one month', C.top(st, 'hot', 7)[0].v, 300);
is('records per date', C.dateRecords(st)['0111'].slice(0, 4), [150, 2020, -20, 2026]);
is('366 dates', Object.keys(C.dateRecords(st)).length, 366);
const up = make('1980-01-01', '2026-06-30', s => ({TG:100 + (+s.slice(0, 4) - 1980) * 4}));
near('trend 4 tenths a year', C.trend(C.series(up, 'TG', 'year', 1)).per10, 40, 1e-6);
is('unfinished year stays out', C.trend(C.series(up, 'TG', 'year', 1)).to, 2025);
near('usual day 1991-2020', C.usual(up, 'TG')[715], 100 + 25.5 * 4, 1e-6);
is('odds', C.odds(st, 1, 11).frost, [1, 7]);

// The real history that ships with the app, against facts known from KNMI
const r = require('../data/344.json');
is('Rotterdam: the hottest day is 25 July 2019', Y.iso(C.top(r, 'hot')[0].n), '2019-07-25');
is('Rotterdam: 1962/63 is the coldest winter', C.hellmann(r).reduce((a, o) => o.s > a.s ? o : a).y, 1962);
is('Rotterdam: that winter was severe', C.winterName(C.hellmann(r).find(o => o.y === 1962).s), 'a severe winter');
const t = C.trend(C.series(r, 'TG', 'year', 1));
is(`Rotterdam warms by 0.2 to 0.5 degrees per decade (${t.per10.toFixed(2)})`, t.per10 > 2 && t.per10 < 5 && t.clear, true);
is('Rotterdam: heating demand between 1900 and 3000 in 2020', (d => d > 1900 && d < 3000)(C.heating(r, 2020).dd), true);
is('Rotterdam: summer days exceed tropical days', C.counter(r, 'summer', {m:12, d:31}).every((o, i) => o.n >= C.counter(r, 'tropical', {m:12, d:31})[i].n), true);
// What is worth telling: the monthly summary and the stories on the start screen
const M = require('../moments.js'), l3 = [{y:1, v:5}, {y:2, v:9}, {y:3, v:9}, {y:4, v:1}];
is('rank from the top, shared', (o => [o.rank, o.high, o.tie, o.share])(M.rank(l3, 2)), [1, true, true, .5]);
is('rank from the bottom', (o => [o.rank, o.high, o.tie])(M.rank(l3, 4)), [1, false, false]);
is('last whole month', M.lastMonth(st), {y:2026, m:11});
is('last whole month on its last day', M.lastMonth(make('2026-01-01', '2026-04-30', () => ({}))), {y:2026, m:4});
is('last whole month in January', M.lastMonth(make('2025-11-01', '2026-01-05', () => ({}))), {y:2025, m:12});
const jan = M.month(st, 2026, 1), dec = M.month(st, 2026, 12);
is('month: counts, coldest night, whole', [jan.n.frost, jan.n.ice, Y.iso(jan.cold.n), jan.done, jan.days.length], [3, 1, '2026-01-10', true, 31]);
is('month: the running one stops at the last day', [dec.upto, dec.done, dec.days[21].TG], [21, false, null]);
is('month: nothing for a month to come', M.month(st, 2027, 1), null);
is('the run up to today', M.running(st, 'RH', v => v >= 10) > 200, true);
const nov = M.month(r, 2026, 11), t24 = Y.fromIso('2026-12-24'), tales = M.stories(r, {}, t24);
is('Rotterdam: November 2026 was the sunniest', (o => [o.k, o.r.rank, o.r.high])(M.standout(nov)), ['SQ', 1, true]);
is('stories: the rarest first, one per subject', [tales.every((o, i) => !i || o.score <= tales[i - 1].score), new Set(tales.map(o => o.group)).size === tales.length], [true, true]);
is('stories: most summer days ever', (o => [o.v, o.r.rank])(tales.find(o => o.c === 'summer')), [51, 1]);
is('stories: a record ahead comes first', (o => [o.id, o.over])(M.stories(r, {[t24 + 3]:{TX:152, TN:80}}, t24)[0]), ['ahead', 20]);
is('stories: a mild forecast is no news', M.stories(r, {[t24 + 3]:{TX:80, TN:40}}, t24).some(o => o.id === 'ahead'), false);
const ny = Y.merge(r, Array.from({length:Y.fromIso('2027-01-03') - Y.lastDay(r)}, (_, i) => ({n:Y.lastDay(r) + 1 + i, TG:60, TX:80, TN:30, RH:5, SQ:10, FG:40})));
is('stories: in January about the year that just ended', M.stories(ny, {}, Y.fromIso('2027-01-05')).filter(o => o.id === 'count' || o.id === 'year').map(o => [o.y, o.cut.open]).filter((o, i, l) => !i || o[0] !== l[0][0]), [[2026, false]]);
is('stories: every month of the history tells something', Array.from({length:24}, (_, i) => Y.num(2024, 1 + i, 15)).every(d => M.stories(r, {}, d).length > 0), true);
is('another story tomorrow', M.turn(tales, t24)[0].id !== M.turn(tales, t24 + 1)[0].id, true);
if (process.argv.includes('--show')) {
  console.log('waves', C.heatwaves(r).map(w => Y.iso(w.a) + ' ' + w.days).join(', ')); console.log(C.hellmann(r).slice(-12).map(o => [o.y, o.s / 10, o.sofar / 10])); console.log(C.spells(r).map(o => [o.name, o.r.days, Y.iso(o.r.a)]));
  for (const x of C.RECORDS) console.log(x.name, C.top(r, x.id).slice(0, 3).map(o => Y.iso(o.n) + ' ' + Y.show(x.k, o.v, true)).join(', ')); console.log(C.heating(r, 2026)); console.log(C.COUNTERS.map(q => [q.id, C.counter(r, q.id, C.cutoff(r, 2026)).slice(-6).map(o => o.n)])); 
}
console.log(`${n - bad} of ${n} checks passed`); process.exit(bad ? 1 : 0);
