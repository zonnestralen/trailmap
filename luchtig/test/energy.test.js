// Rules of the energy score. With --live it also checks the real Open-Meteo request.
const E = require('../energy.js');
let n = 0, bad = 0;
const is = (what, got, want) => { n++; if (JSON.stringify(got) !== JSON.stringify(want)) { bad++; console.log(`FAIL ${what}: got ${JSON.stringify(got)}, want ${JSON.stringify(want)}`); } };
const f = new Intl.DateTimeFormat('en-GB', {timeZone:'Europe/Amsterdam', hour:'2-digit', weekday:'short', hourCycle:'h23'});
const clock = t => { const p = Object.fromEntries(f.formatToParts(new Date(t * 1000)).map(x => [x.type, x.value])); return {h:+p.hour, wd:['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'].indexOf(p.weekday)}; };
/** 9 days of the same weather from local midnight; ghi = strongest sun of the day, W/m2. */
function make(start, sea, land, ghi, edit){
  return E.POINTS.map(p => {
    const h = {time:[], wind_speed_10m:[], wind_speed_80m:[], wind_speed_120m:[], shortwave_radiation:[]};
    for (let i = 0; i < 216; i++) {
      const v = p[2] ? sea : land, hour = clock(start + i * 3600).h;
      h.time.push(start + i * 3600); h.wind_speed_10m.push(v / 1.3); h.wind_speed_80m.push(v); h.wind_speed_120m.push(v);
      h.shortwave_radiation.push(Math.max(0, ghi * Math.sin((hour - 6.5) / 13 * Math.PI)));
    }
    edit?.(h); return {hourly:h};
  });
}
const T = Date.parse('2026-12-21T23:00:00Z') / 1000; // Tuesday 22 December, 00:00
const S = (sea, land, ghi, now = T + 21 * 3600, edit) => E.slots(E.hours(make(T, sea, land, ghi, edit)), now, clock);
const first = (l, k) => l.find(s => s.kind === k);

for (const [v, w] of [[0, 0], [3, 0], [30, 0]]) is('turbine ' + v, E.turbine(v), w);
is('full power', E.turbine(15), .93);
is('storm: turbines stop', E.turbine(26) < E.turbine(20), true);
for (let v = 3, last = -1; v <= 23; v++) { is('more wind, more power ' + v, E.turbine(v) >= last, true); last = E.turbine(v); }
is('no wind at night', first(S(2, 2, 900), 'night').score, 1);
is('sun does not count at night', first(S(2, 2, 900), 'night').sun, 0);
is('windy night', first(S(13, 11, 0), 'night').score >= 9, true);
is('normal night', [4, 5, 6].includes(first(S(9.5, 7.5, 0), 'night').score), true);
is('sunny summer day', first(S(4, 4, 850), 'day').score, 10);
is('sunny winter day scores lower', first(S(4, 4, 250), 'day').score < 7, true);
is('storm scores below strong wind', first(S(27, 20, 0), 'night').gw < first(S(16, 13, 0), 'night').gw, true);
is('shares add up', [2, 3, 4].map(k => Math.round(E.POINTS.reduce((s, p) => s + p[k], 0) * 100)), [100, 100, 100]);

const l = S(9, 7, 200);
is('starts with tonight at 21:00', [l[0].kind, l[0].wd, clock(l[0].t).h], ['night', 2, 23]);
is('seven days and seven nights', [l.length, l.filter(s => s.kind === 'day').length], [14, 7]);
is('at 02:00 this is still the night of Monday', (x => [x.kind, x.wd])(S(9, 7, 200, T + 2 * 3600)[0]), ['night', 1]);
is('at 06:30 the night is over', S(9, 7, 200, T + 6.5 * 3600)[0].kind, 'day');
const sat = l.find(s => s.kind === 'day' && s.wd === 6), wed = l.find(s => s.kind === 'day' && s.wd === 3);
is('nights only', [E.allowed(l[0], 'nights'), E.allowed(sat, 'nights')], [true, false]);
is('weekends', [E.allowed(sat, 'weekends'), E.allowed(wed, 'weekends')], [true, false]);
is('always', E.allowed(wed, 'always'), true);
is('why', [E.why(first(S(14, 8, 0), 'night')), E.why(first(S(14, 13, 0), 'night')), E.why(first(S(3, 3, 900), 'day')), E.why(first(S(3, 3, 0), 'night'))], ['lots of wind at sea', 'lots of wind everywhere', 'lots of sun', 'little wind']);
// No high wind levels in the model: worked out from 10 m, close to the same score. No data at all: no slot.
is('from 10 m', Math.abs(first(S(9, 7, 0, undefined, h => { h.wind_speed_80m.fill(null); h.wind_speed_120m.fill(null); }), 'night').score - first(S(9, 7, 0), 'night').score) <= 2, true);
is('missing days are left out', S(9, 7, 0, undefined, h => { for (const k in h) if (k !== 'time') h[k].fill(null, 72); }).length < 6, true);
// Summer time ends on 25 October 2026: that night has nine hours and is still one night.
const D = Date.parse('2026-10-22T22:00:00Z') / 1000;
is('clock change', E.slots(E.hours(make(D, 9, 7, 200)), D + 12 * 3600, clock).map(s => s.kind[0]).join('').startsWith('dndndnd'), true);

(async () => {
  if (process.argv.includes('--live')) {
    const r = await fetch(E.url());
    if (r.status === 429) console.log('::warning::Open-Meteo quota used up here, live check skipped');
    else {
      const j = await r.json();
      is('live status', r.status, 200);
      if (r.ok) {
        const s = E.slots(E.hours(j), Date.now() / 1000, clock);
        is('live places', j.length, E.POINTS.length); is('live slots', s.length, 14);
        console.log('high levels missing:', j.map(p => p.hourly.wind_speed_80m.filter(v => v === null).length + '/' + p.hourly.wind_speed_120m.filter(v => v === null).length).join(' '));
        for (const x of s) console.log(new Date(x.t * 1000).toISOString().slice(0, 13), x.kind, x.score, `sea ${x.sea.toFixed(1)} land ${x.land.toFixed(1)} sun ${x.sun.toFixed(1)} GW`, E.why(x));
      } else console.log(j);
    }
  }
  console.log(`${n - bad} of ${n} checks passed`); process.exit(bad ? 1 : 0);
})();
