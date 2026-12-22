'use strict';
/**
 * Energy weather: how much of the Netherlands' power will come from wind and sun, per day and per night.
 * No page code in here, so test/energy.test.js runs the same rules in Node.
 */
const Energy = (() => {
  // Installed at the end of 2025, GW (CBS table 82610ENG).
  const SEA = 4.7, LAND = 7.0, SUN = 25.9;
  const FULL = 10; // GW of wind and sun that earns a 10; the country uses about 13 GW on average
  // [lat, lon, share of sea wind, share of land wind, share of solar]
  const POINTS = [
    [51.7, 3.0, .32, 0, 0], [52.3, 4.0, .33, 0, 0], [52.65, 3.9, .22, 0, 0], [54.0, 6.0, .13, 0, 0],   // Borssele, Hollandse Kust, Gemini
    [52.55, 5.6, 0, .28, .12], [53.3, 6.8, 0, .17, .14], [52.85, 5.0, 0, .15, .10], [53.1, 5.6, 0, .11, .08], // Flevoland, Groningen, Wieringermeer, Friesland
    [51.9, 4.2, 0, .13, .12], [51.5, 3.9, 0, .10, .08], [51.6, 5.0, 0, .06, .16], [52.3, 6.6, 0, 0, .12], [51.3, 6.0, 0, 0, .08], // Rijnmond, Zeeland, Brabant, Twente, Limburg
  ];
  const url = () => 'https://api.open-meteo.com/v1/forecast?latitude=' + POINTS.map(p => p[0]) + '&longitude=' + POINTS.map(p => p[1])
    + '&hourly=wind_speed_10m,wind_speed_80m,wind_speed_120m,shortwave_radiation&wind_speed_unit=ms&timeformat=unixtime&timezone=Europe%2FAmsterdam&forecast_days=9';

  /** Share of full power from a wind farm, wind in m/s at turbine height. Turbines stop in a heavy storm. */
  function turbine(v){
    if (!(v > 3)) return 0;
    const p = v >= 12.5 ? 1 : (v ** 3 - 27) / (12.5 ** 3 - 27);
    return .93 * p * (v <= 23 ? 1 : v >= 28 ? 0 : (28 - v) / 5);
  }
  const ok = v => typeof v === 'number' && !Number.isNaN(v);
  /** Wind at about 100 m, or worked out from 10 m where the model has no higher level. */
  function hub(h, i, sea){
    const a = h.wind_speed_80m?.[i], b = h.wind_speed_120m?.[i];
    if (ok(a) && ok(b)) return (a + b) / 2;
    if (ok(a) || ok(b)) return ok(a) ? a : b;
    const c = h.wind_speed_10m?.[i];
    return ok(c) ? c * (sea ? 1.25 : 1.5) : NaN;
  }
  /** Hourly {t, sea, land, sun} in GW; hours without data are left out. */
  function hours(places){
    const t = places[0].hourly.time, out = [];
    t.forEach((at, i) => {
      let sea = 0, land = 0, sun = 0;
      POINTS.forEach((p, k) => {
        const h = places[k].hourly;
        if (p[2]) sea += SEA * p[2] * turbine2(hub(h, i, true));
        if (p[3]) land += LAND * p[3] * turbine2(hub(h, i, false));
        // Radiation at T is the average of the hour before T, so this hour's sun sits one step on.
        if (p[4]) { const r = h.shortwave_radiation[i + 1]; sun += ok(r) ? SUN * p[4] * r / 1000 * .9 : NaN; }
      });
      if (ok(sea + land + sun)) out.push({t:at, sea, land, sun});
    });
    return out;
  }
  const turbine2 = v => ok(v) ? turbine(v) : NaN;

  /** Days run 09:00 to 18:00, nights 23:00 to 07:00. clock(t) gives {h, wd}: Dutch hour and weekday, 0 = Sunday. */
  function slots(list, now, clock, nights = 7){
    const out = [];
    let cur = null;
    for (const x of list) {
      const {h, wd} = clock(x.t), kind = h >= 9 && h < 18 ? 'day' : h >= 23 || h < 7 ? 'night' : null;
      if (!kind) { cur = null; continue; }
      if (!cur || cur.kind !== kind) out.push(cur = {kind, t:x.t, wd, n:0, sea:0, land:0, sun:0, end:0});
      cur.n++; cur.end = x.t + 3600; cur.sea += x.sea; cur.land += x.land; cur.sun += x.sun;
      if (cur.n === 1 && kind === 'night' && h < 7) { cur.wd = (wd + 6) % 7; cur.t = x.t - 3600; } // the forecast starts at midnight: still last evening's night
    }
    return out.filter(s => s.end > now + 3600 && s.n >= (s.kind === 'day' ? 9 : 7)).slice(0, nights * 2).map(s => {
      const sea = s.sea / s.n, land = s.land / s.n, sun = s.kind === 'day' ? s.sun / s.n : 0, gw = sea + land + sun;
      return {kind:s.kind, t:s.t, end:s.end, wd:s.wd, sea, land, sun, gw, score:Math.max(1, Math.min(10, Math.round(1 + 9 * gw / FULL)))};
    });
  }
  /** when: nights, weekends (nights plus Saturday and Sunday by day) or always. */
  const allowed = (s, when) => s.kind === 'night' || when === 'always' || (when === 'weekends' && (s.wd === 0 || s.wd === 6));
  function why(s){
    const wind = s.sea + s.land, sea = s.sea / SEA;
    if (s.sun > 3 && wind > 3) return 'wind and sun together';
    if (s.sun > wind) return s.sun > 5 ? 'lots of sun' : 'some sun, little wind';
    if (wind > 6) return s.land / LAND > .55 ? 'lots of wind everywhere' : 'lots of wind at sea';
    if (wind > 2.5) return sea > .45 ? 'some wind, mostly at sea' : 'some wind';
    return s.kind === 'day' ? 'little wind and sun' : 'little wind';
  }
  return {url, hours, slots, allowed, why, turbine, POINTS};
})();
if (typeof module !== 'undefined') module.exports = Energy;
