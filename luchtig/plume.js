'use strict';
/**
 * Rules for the sunshine and wind graphs of the 14 days screen.
 * No page code in here, so test/plume.test.js runs the same rules in Node.
 */
const Plume = (() => {
  const LIMITS = [1, 6, 12, 20, 29, 39, 50, 62, 75, 89, 103, 118]; // km/h where force 1 to 12 begins
  const HEAVY = 75; // km/h, from here KNMI speaks of heavy gusts
  const ok = v => typeof v === 'number' && !Number.isNaN(v), share = (a, f) => Math.round(a.filter(f).length / a.length * 100);
  const quant = (s, q) => { const p = (s.length - 1) * q, i = Math.floor(p); return s[i] + (s[Math.min(i + 1, s.length - 1)] - s[i]) * (p - i); };

  /** Wind force with decimals: 6.0 is where force 6 begins, 6.9 is almost 7. */
  function force(kmh){
    let b = 0; while (b < 12 && kmh >= LIMITS[b]) b++;
    if (b === 12) return 12;
    const lo = b ? LIMITS[b - 1] : 0;
    return b + (kmh - lo) / (LIMITS[b] - lo);
  }
  /** Hours between sunrise and sunset on the day of unix time t. */
  function daylight(lat, t){
    const r = Math.PI / 180, d = t / 86400 - 10957.5, g = (357.529 + .98560028 * d) * r;
    const l = (280.459 + .98564736 * d + 1.915 * Math.sin(g) + .02 * Math.sin(2 * g)) * r, dec = Math.asin(Math.sin(23.437 * r) * Math.sin(l));
    const c = (Math.sin(-.833 * r) - Math.sin(lat * r) * Math.sin(dec)) / (Math.cos(lat * r) * Math.cos(dec));
    return c >= 1 ? 0 : c <= -1 ? 24 : Math.acos(c) / r / 7.5;
  }
  /** One day of sunshine: hours = one total per run, max = daylight. Sunny = sun for at least half of the daylight. */
  function sun(hours, max){
    const s = hours.map(v => Math.min(v, max)).sort((a, b) => a - b);
    return {lo:quant(s, .1), mid:quant(s, .5), hi:quant(s, .9), max, sunny:share(s, v => v >= max / 2)};
  }
  /** Index of the sunniest day, or -1 when fewer than 7 in 10 runs make any day sunny. */
  function sunniest(days){
    let k = -1; days.forEach((d, i) => { if (d.sunny >= 70 && (k < 0 || d.mid > days[k].mid)) k = i; }); return k;
  }
  /** Strongest wind of one day, one value per run in km/h; from = the limit that counts as strong. */
  function wind(peaks, from){
    const s = peaks.slice().sort((a, b) => a - b);
    return {lo:quant(s, .1), mid:quant(s, .5), hi:quant(s, .9), strong:share(s, v => Math.round(v) >= from)};
  }
  /** Middle and the range of 8 in 10 runs. */
  function range(list){ const s = list.slice().sort((a, b) => a - b); return {lo:quant(s, .1), mid:quant(s, .5), hi:quant(s, .9)}; }
  /** One day of rain: mm per run; wet = chance of at least 1 mm. */
  const rain = list => ({...range(list), wet:share(list, v => v >= 1)});
  /** Average direction in degrees, stronger wind counts more; null without wind. */
  function mean(dirs, speeds){
    let x = 0, y = 0; dirs.forEach((d, i) => { if (ok(d) && ok(speeds[i])) { x += Math.sin(d * Math.PI / 180) * speeds[i]; y += Math.cos(d * Math.PI / 180) * speeds[i]; } });
    return Math.hypot(x, y) < .01 ? null : Math.round((Math.atan2(x, y) * 180 / Math.PI + 360) % 360);
  }
  /** The direction the runs agree on, or null: at least 8 in 10 runs within 45 degrees of it. */
  function agreed(dirs){
    const d = dirs.filter(ok), m = mean(d, d.map(() => 1));
    return m !== null && share(d, v => Math.abs((v - m + 540) % 360 - 180) <= 45) >= 80 ? m : null;
  }
  return {LIMITS, HEAVY, force, daylight, range, rain, sun, sunniest, wind, mean, agreed};
})();
if (typeof module !== 'undefined') module.exports = Plume;
