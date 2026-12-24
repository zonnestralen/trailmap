// Rules of the sunshine and wind graphs. With --live it also checks the real Open-Meteo request, as written in app.js.
const P = require('../plume.js');
let n = 0, bad = 0;
const is = (what, got, want) => { n++; if (JSON.stringify(got) !== JSON.stringify(want)) { bad++; console.log(`FAIL ${what}: got ${JSON.stringify(got)}, want ${JSON.stringify(want)}`); } };
const near = (what, got, want, d) => is(`${what} (${got})`, Math.abs(got - want) <= d, true);
const day = s => Date.parse(s + 'T12:00:00Z') / 1000, fill = (a, b, v, w) => [...Array(a).fill(v), ...Array(b).fill(w)];

P.LIMITS.forEach((v, i) => { is('force ' + (i + 1) + ' begins', P.force(v), i + 1); is('just below ' + (i + 1), Math.floor(P.force(v - .01)), i); });
is('calm', P.force(0), 0); is('hurricane', P.force(200), 12);
for (let v = 0; v < 130; v++) is('stronger wind, higher line ' + v, P.force(v + 1) >= P.force(v), true);

// Sunrise and sunset in De Bilt, KNMI tables.
near('shortest day', P.daylight(52.1, day('2026-12-21')), 7.73, .06); near('longest day', P.daylight(52.1, day('2026-06-21')), 16.75, .06); near('equinox', P.daylight(52.1, day('2026-03-20')), 12.15, .08);
is('polar night and day', [P.daylight(80, day('2026-12-21')), P.daylight(80, day('2026-06-21'))], [0, 24]);

is('sunny from half of the daylight', P.sun(fill(4, 6, 3.9, 4), 8).sunny, 60);
is('never more sun than daylight', P.sun([9, 9], 8).hi, 8);
is('range', [P.sun([5, 1, 3], 8).mid, P.sun(fill(5, 5, 0, 6), 8).lo, P.sun(fill(5, 5, 0, 6), 8).hi], [3, 0, 6]);
const s = (mid, sunny) => ({mid, sunny});
is('sunniest day', P.sunniest([s(3, 80), s(6, 90), s(7, 60)]), 1);
is('runs do not agree: no sunniest day', P.sunniest([s(5, 69), s(4, 50)]), -1);

is('chance of strong wind', P.wind(fill(7, 3, 30, 39), 39).strong, 30);
is('rounded like the rest of the app', P.wind([38.5, 38.4], 39).strong, 50);
is('peaks stay as they came', (a => { P.wind(a, 39); return a; })([3, 1, 2]), [3, 1, 2]);
is('rain', P.rain(fill(6, 4, 0, 1)), {lo:0, mid:0, hi:1, wet:40});
is('range does not sort the runs themselves', (a => { P.range(a); return a; })([3, 1, 2]), [3, 1, 2]);
is('direction around north', P.mean([350, 10], [5, 5]), 0);
is('stronger wind counts more', P.mean([180, 270], [30, 1]), 182);
is('no direction', [P.mean([], []), P.mean([0, 180], [5, 5]), P.mean([null], [5])], [null, null, null]);
is('runs agree', P.agreed(fill(9, 1, 240, 60)) > 200, true);
is('runs disagree', P.agreed(fill(6, 4, 240, 60)), null);
is('agree around north', P.agreed([340, 350, 0, 10, 20]), 0);

(async () => {
  if (process.argv.includes('--live')) {
    const src = require('fs').readFileSync(__dirname + '/../app.js', 'utf8'), url = /`(https:\/\/ensemble-api[^`]+)`/.exec(src)[1].replace('${here.lat}', '52.158').replace('${here.lon}', '4.529');
    const r = await fetch(url);
    if (r.status === 429) console.log('::warning::Open-Meteo quota used up here, live check skipped');
    else {
      const h = (await r.json()).hourly; is('live status', r.status, 200);
      for (const v of ['temperature_2m', 'precipitation', 'sunshine_duration', 'wind_speed_10m', 'wind_gusts_10m', 'wind_direction_10m'])
        is('live runs ' + v, Object.keys(h || {}).filter(k => (k === v || k.startsWith(v + '_member')) && h[k].filter(x => x !== null).length > 300).length, 51);
    }
  }
  console.log(`${n - bad} of ${n} checks passed`); process.exit(bad ? 1 : 0);
})();
