// The calculations of Weerjaren. With --live it also checks the real KNMI and Open-Meteo answers.
const Y = require('../years.js'), S = require('../sources.js');
let n = 0, bad = 0;
const is = (what, got, want) => { n++; if (JSON.stringify(got) !== JSON.stringify(want)) { bad++; console.log(`FAIL ${what}: got ${JSON.stringify(got)}, want ${JSON.stringify(want)}`); } };
/** Every day from a to b, each value from f(y, m, d). */
function make(a, b, f){ const l = []; for (let i = Y.fromIso(a); i <= Y.fromIso(b); i++) { const p = Y.parts(i), v = f(p.y, p.m, p.d); l.push({n:i, TG:v, TX:v + 30, TN:v - 30, RH:10, SQ:20, FG:50}); } return Y.merge(Y.empty(), l); }

is('leap February', Y.dim(2024, 2), 29);
is('day number and back', Y.iso(Y.fromIso('1956-10-01')), '1956-10-01');
is('minus sign', Y.show('TG', -12), '−1.2°');
is('no minus zero', Y.show('TG', -.4), '0.0°');
is('wind in km/h', Y.show('FG', 50), '18 km/h');
const rs = Y.rows([{station_code:344, date:'2026-12-01T00:00:00.000Z', TG:81, TX:100, TN:-5, RH:-1, SQ:null, FG:40}, {date:'20261202', TG:'70', RH:' ', SQ:-1}, {date:'2026-12-03T00:00:00.000Z', TG:null}]);
is('KNMI rows', rs.length, 2);
is('trace of rain is 0, frost stays', [rs[0].RH, rs[0].TN, rs[0].SQ], [0, -5, null]);
is('text numbers and both date forms', [rs[1].TG, rs[1].SQ, rs[1].n - rs[0].n], [70, 0, 1]);
let st = Y.merge(Y.empty(), rs);
is('a correction replaces', Y.at(Y.merge(st, [{n:rs[0].n, TG:85}]), 'TG', rs[0].n), 85);
is('an empty correction does not erase', Y.at(Y.merge(st, [{n:rs[0].n, TG:null}]), 'TG', rs[0].n), 81);
is('older days join in front', Y.at(Y.merge(st, [{n:rs[0].n - 5, TG:1}]), 'TG', rs[0].n), 81);

is('winter in January', Y.current('season', Y.fromIso('2027-01-10')), {kind:'season', y:2026, m:12});
is('winter in December', Y.current('season', Y.fromIso('2026-12-23')), {kind:'season', y:2026, m:12});
is('spring', Y.current('season', Y.fromIso('2026-05-31')), {kind:'season', y:2026, m:3});
is('month back over new year', Y.step({kind:'month', y:2026, m:1}, -1), {kind:'month', y:2025, m:12});
is('season after winter', Y.step({kind:'season', y:2026, m:12}, 1), {kind:'season', y:2027, m:3});
is('winter has 90 days', Y.slots({kind:'season', y:2026, m:12}).length, 90);
is('leap winter has 91', Y.slots({kind:'season', y:2023, m:12}).length, 91);
is('29 Feb is missing in 2025', Y.slotDay({y:0, m:2, d:29}, 2025), null);

// each year is as many tenths warm as its last two digits; up to 21 December 2026
st = make('1990-01-01', '2026-12-21', y => (y - 1990) * 2);
const p = {kind:'month', y:2026, m:12};
let c = Y.compare(st, {k:'TG', p, count:10});
is('ten years', c.years.map(o => o.y), [2025, 2024, 2023, 2022, 2021, 2020, 2019, 2018, 2017, 2016]);
is('so far runs to the 21st', [c.upto, c.done], [20, false]);
is('value, average', [c.value, c.avg], [72, 61]);
is('rank', [c.hiRank, c.loRank, c.of], [1, 11, 11]);
is('band', [c.band[0].lo.y, c.band[0].hi.y, c.band[0].avg], [2016, 2025, 61]);
is('normal 1991-2020', c.normal, 31);
is('all years', [c.all.length, c.all[0].y], [37, 1990]);
is('hidden years leave the average', Y.compare(st, {k:'TG', p, count:10, hidden:[2016, 2017]}).avg, 63);
const fc = {}; for (let i = 0; i < 6; i++) fc[Y.fromIso('2026-12-20') + i] = {TG:100, RH:30};
c = Y.compare(st, {k:'TG', p, count:10, fc});
is('forecast fills only days KNMI lacks', [c.full[19], c.full[20], c.full[21], c.full[24], c.full[25], c.fcTo], [72, 72, 100, 100, null, 24]);
is('forecast stays out of so far', c.value, 72);
is('with the forecast', +c.withFc.toFixed(2), +((21 * 72 + 400) / 25).toFixed(2));
c = Y.compare(st, {k:'RH', p, count:10, add:true, fc});
is('rain adds up, forecast on top', [c.mine[0], c.mine[20], c.mine[21], c.value], [10, 210, 240, 210]);
is('a gap in the forecast ends it', Y.compare(st, {k:'TG', p, count:1, fc:{[Y.fromIso('2026-12-24')]:{TG:1}}}).fcTo, -1);
is('a future month', (x => [x.upto, x.value, x.all.length])(Y.compare(st, {k:'TG', p:{kind:'month', y:2027, m:1}, count:10})), [-1, null, 0]);
const jan = {}; for (let i = 0; i < 12; i++) jan[Y.fromIso('2027-01-01') + i] = {TG:50, RH:10};
is('a future month in the forecast: expected against the same days', (x => [x.value, x.fcTo, x.ahead])(Y.compare(st, {k:'TG', p:{kind:'month', y:2027, m:1}, count:1, fc:jan})), [null, 11, {v:50, avg:Y.compare(st, {k:'TG', p:{kind:'month', y:2026, m:1}, count:1}).full.slice(0, 12).reduce((q, v) => q + v, 0) / 12, n:1}]);
is('a measured month has no expected figure', Y.compare(st, {k:'TG', p, count:10, fc:jan}).ahead, null);
is('the forecast reaches into the next year', [Y.iso(Y.reach(jan, Y.fromIso('2026-12-30'))), Y.iso(Y.reach({}, Y.fromIso('2026-12-30')))], ['2027-01-12', '2026-12-30']);
c = Y.compare(st, {k:'TG', p:{kind:'month', y:2023, m:10}, count:10});
is('a past month is done and compares with the years before', [c.done, c.years[0].y, c.value], [true, 2022, 66]);
is('year view is smoothed over whole line', Y.compare(st, {k:'TG', p:{kind:'year', y:2025, m:1}, count:10}).mine.length, 365);
is('missing days: no figure', Y.stat('TG', [1, null, null], Y.slots(p), 2026, 2), null);
is('running total stops at the last day', Y.cumulate([1, 2, null]), [1, 3, null]);
const w = Y.compare(st, {k:'TG', p:{kind:'season', y:2026, m:12}, count:10});
is('winter so far', [w.upto, w.value, w.years[0].y], [20, 72, 2025]);

const t = Y.thisDay(make('1990-01-01', '2026-12-21', (y, m, d) => y === 2015 ? 160 : 60), 12, 21);
is('this day', [t.list.length, t.list[0].y, t.rec.TX.y], [37, 2026, 2015]);
is('29 February only in leap years', Y.thisDay(st, 2, 29).list.length, 9);
const t2 = Y.thisDay(st, 12, 23, {[Y.fromIso('2026-12-23')]:{TG:999, TX:999, TN:0}}, Y.fromIso('2026-12-23'));
is('today is expected, never a record', [t2.list[0].est, t2.rec.TX.y], [true, 2025]);
is('forecast units', Y.forecast({daily:{time:['2026-12-23'], temperature_2m_mean:[5.24], temperature_2m_max:[7], temperature_2m_min:[null], precipitation_sum:[1.2], sunshine_duration:[7200], wind_speed_10m_mean:[18]}})[Y.fromIso('2026-12-23')], {TG:52, TX:70, TN:null, RH:12, SQ:20, FG:50});

const pl = Y.places(st, make('1990-01-01', '2026-12-10', (y, m, d) => d < 4 ? 90 : 50), p);
is('two places: only days both have', [pl.to, pl.days, pl.warmer, pl.colder], [9, 10, 7, 3]);
is('two places: values', pl.rows[0], {k:'TG', a:72, b:62});

(async () => {
  if (process.argv.includes('--live')) {
    const yest = Math.floor(Date.now() / Y.DAY) - 1;
    const r = await fetch(S.KNMI, {method:'POST', body:new URLSearchParams(S.knmiBody(344, Y.iso(yest - 400), Y.iso(yest)))});
    const text = await r.text(); console.log('KNMI', r.status, 'cors:', r.headers.get('access-control-allow-origin'), text.slice(0, 220));
    const l = Y.merge(Y.empty(), Y.rows(JSON.parse(text)));
    is('KNMI: 400 days', l.days > 390, true);
    is('KNMI: at most 5 days behind', yest - Y.lastDay(l) <= 5, true);
    for (const k of Y.VARS) is('KNMI has ' + k, l[k].filter(Y.has).length > 380, true);
    is('KNMI: tenths of a degree', Math.max(...l.TX) > 150 && Math.max(...l.TX) < 450, true);
    const f = await fetch(S.forecastUrl(51.962, 4.447, 3)), j = await f.json();
    console.log('Open-Meteo', f.status, JSON.stringify(j).slice(0, 200));
    if (f.status === 429) console.log('Open-Meteo: daily limit of this shared address, not checked');
    else { const o = Object.values(Y.forecast(j)); is('forecast days', o.length, 17); for (const k of Y.VARS) is('forecast has ' + k, o.slice(0, 15).every(d => Y.has(d[k])), true); }
  }
  console.log(`${n - bad} of ${n} checks passed`); process.exit(bad ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
