'use strict';
{
const $ = id => document.getElementById(id);
const Cap = window.Capacitor;
const plugin = n => { try { return Cap?.isNativePlatform?.() ? (Cap.registerPlugin ? Cap.registerPlugin(n) : Cap.Plugins?.[n]) : null; } catch (e) { return null; } };
const HTTPN = plugin('CapacitorHttp');
// Browser preview: a stand-in for the native part (window.MOCK_LUCHTIG, set by tests).
const N = plugin('Luchtig') || window.MOCK_LUCHTIG || null;
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => '&#' + c.charCodeAt(0) + ';');
const store = {get(k, d){ try { const v = localStorage.getItem('l.' + k); return v ? JSON.parse(v) : d; } catch (e) { return d; } },
  set(k, v){ try { localStorage.setItem('l.' + k, JSON.stringify(v)); } catch (e) { /* full: the app works without its cache */ } }};
const calm = matchMedia('(prefers-reduced-motion:reduce)').matches;

// ---------- time and numbers ----------
const TZ = 'Europe/Amsterdam', now = () => Date.now() / 1000;
const fmt = o => { const f = new Intl.DateTimeFormat('en-GB', {timeZone:TZ, ...o}); return s => f.format(new Date(s * 1000)); };
const hm = fmt({hour:'2-digit', minute:'2-digit', hourCycle:'h23'}), wd = fmt({weekday:'short'}), wdl = fmt({weekday:'long'}), dnum = fmt({day:'numeric'});
const dkeyF = new Intl.DateTimeFormat('en-CA', {timeZone:TZ, year:'numeric', month:'2-digit', day:'2-digit'}), dkey = s => dkeyF.format(new Date(s * 1000));
const dayName = s => dkey(s) === dkey(now()) ? 'Today' : dkey(s) === dkey(now() + 86400) ? 'Tomorrow' : wdl(s);
const ok = v => v !== null && v !== undefined && !Number.isNaN(v);
const deg = v => ok(v) ? Math.round(v).toString().replace('-0', '0').replace('-', '−') + '°' : '–';
const mm = v => (v >= 9.95 ? Math.round(v) : Math.max(.1, v).toFixed(1).replace(/\.0$/, '')) + ' mm';
const BFT = [1, 6, 12, 20, 29, 39, 50, 62, 75, 89, 103, 118], bft = k => { const v = Math.round(k); let b = 0; while (b < 12 && v >= BFT[b]) b++; return b; };
const COMP = ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'], comp = d => COMP[Math.round(d / 45) % 8];
const km = (a, b, c, d) => { const r = Math.PI / 180, x = (d - b) * r * Math.cos((a + c) / 2 * r), y = (c - a) * r; return Math.hypot(x, y) * 6371; };
const quant = (s, q) => { const p = (s.length - 1) * q, i = Math.floor(p); return s[i] + (s[Math.min(i + 1, s.length - 1)] - s[i]) * (p - i); };

// ---------- network ----------
async function get(url, type = 'json'){
  let d;
  if (HTTPN) { // native: no CORS
    const r = await HTTPN.request({url, method:'GET', responseType:type, connectTimeout:10000, readTimeout:20000});
    if (r.status !== 200) throw new Error('status ' + r.status);
    d = r.data;
  } else {
    const r = await fetch(url, {cache:'no-store'});
    if (!r.ok) throw new Error('status ' + r.status);
    d = await r.text();
  }
  return type === 'json' && typeof d === 'string' ? JSON.parse(d) : d;
}
const failed = new Set();
function status(what, bad){
  bad ? failed.add(what) : failed.delete(what);
  $('msg').hidden = !failed.size;
  $('msg').textContent = failed.size ? 'Could not refresh: ' + [...failed].join(', ') + '. Showing the last data I have.' : '';
}

// ---------- settings and place ----------
let cfg = null, here = null;
async function loadConfig(){
  const r = N ? await N.getConfig() : null;
  cfg = r ? JSON.parse(r.cfg) : {locMode:'fixed', home:{name:'Leiderdorp', lat:52.158, lon:4.529}};
  $('permMsg').hidden = !r || r.notifications !== false;
}
function gps(){
  return new Promise(res => {
    if (!navigator.geolocation) return res(null);
    navigator.geolocation.getCurrentPosition(p => res({lat:+p.coords.latitude.toFixed(3), lon:+p.coords.longitude.toFixed(3), gps:true}), () => res(null), {timeout:12000, maximumAge:600000});
  });
}
async function locate(){
  if (cfg.locMode !== 'gps') return {...cfg.home};
  const g = await gps();
  if (g) { store.set('gps', g); return g; }
  return store.get('gps', null) || {...cfg.home};
}

// ---------- icons ----------
const CLOUD = 'M18 44a10 10 0 0 1 1-20 14 14 0 0 1 27 3 9 9 0 0 1 0 17z';
function icon(code, day, ink = 'currentColor'){
  const sun = day ? `<circle cx="24" cy="22" r="9" fill="#f7b733"/>` : `<path d="M30 12a12 12 0 1 0 9 19 11 11 0 0 1-9-19z" fill="#f3d98b"/>`;
  const cl = `<path d="${CLOUD}" fill="var(--cl,#a9bbcf)"/>`, drop = x => `<path d="M${x} 48l-3 8" stroke="#4a9bf0" stroke-width="3.500" stroke-linecap="round"/>`, fl = x => `<circle cx="${x}" cy="52" r="2.600" fill="#8fc4fa"/>`;
  let b;
  if (code <= 1) b = `<g transform="translate(-3 -2) scale(1.420)">${sun}</g>`;
  else if (code === 2) b = sun + `<g transform="translate(4 4)">${cl}</g>`;
  else if (code === 3) b = `<g transform="translate(0 4)">${cl}</g>`;
  else if (code === 45 || code === 48) b = cl + `<path d="M14 51h36M20 57h24" stroke="var(--cl,#a9bbcf)" stroke-width="3" stroke-linecap="round"/>`;
  else if ((code >= 71 && code <= 77) || code === 85 || code === 86) b = cl + fl(23) + fl(33) + fl(43);
  else if (code >= 95) b = cl + `<path d="M34 42l-7 10h7l-4 9 11-13h-7l4-6z" fill="#f7b733"/>`;
  else if (code >= 80) b = sun + cl + drop(27) + drop(40);
  else b = cl + drop(24) + drop(34) + drop(44);
  return `<svg viewBox="0 0 64 64" aria-hidden="true">${b}</svg>`;
}
const SKY = c => c === 0 ? 'Clear' : c === 1 ? 'Mostly clear' : c === 2 ? 'Partly cloudy' : c === 3 ? 'Cloudy' : c <= 48 ? 'Fog' : c <= 55 ? 'Drizzle' : c <= 57 ? 'Freezing drizzle' : c <= 65 ? 'Rain' : c <= 67 ? 'Freezing rain' : c <= 77 ? 'Snow' : c <= 82 ? 'Showers' : c <= 86 ? 'Snow showers' : 'Thunderstorm';

// ---------- today: data ----------
let W = null, radar = null, station = null;
async function loadWeather(){
  const u = `https://api.open-meteo.com/v1/forecast?latitude=${here.lat}&longitude=${here.lon}`
    + '&hourly=temperature_2m,apparent_temperature,precipitation,weather_code,wind_speed_10m,wind_gusts_10m,wind_direction_10m,sunshine_duration,is_day'
    + '&minutely_15=precipitation&timeformat=unixtime&timezone=Europe%2FAmsterdam&forecast_days=4';
  W = await get(u); W.got = now(); store.set('w', {here, W});
}
// Buienradar's text: "087|19:05" per 5 minutes; mm/h = 10^((value-109)/32).
function parseRaintext(s, t0){
  const out = [];
  for (const l of String(s).split(/\r?\n/)) {
    const m = /^\s*(\d+)\|(\d\d):(\d\d)\s*$/.exec(l); if (!m) continue;
    let t;
    if (!out.length) { // a clock time without a date: take the moment nearest to now
      const [h, mi] = hm(t0).split(':').map(Number);
      let d = (+m[2] * 60 + +m[3]) - (h * 60 + mi); if (d > 720) d -= 1440; if (d < -720) d += 1440;
      t = Math.floor(t0 / 60) * 60 + d * 60;
    } else t = out[out.length - 1].t + 300;
    out.push({t, v:+m[1] ? 10 ** ((+m[1] - 109) / 32) : 0});
  }
  return out;
}
async function loadRain(){
  const s = await get(`https://gpsgadget.buienradar.nl/data/raintext?lat=${here.lat.toFixed(2)}&lon=${here.lon.toFixed(2)}`, 'text');
  const r = parseRaintext(s, now());
  if (!r.length) throw new Error('empty');
  radar = r;
}
// Used only when Buienradar's list comes back empty: KNMI stations with their own page.
const STATIONS = [[6240, 52.30, 4.77], [6215, 52.12, 4.43], [6344, 51.95, 4.45], [6330, 51.98, 4.10], [6260, 52.10, 5.18], [6225, 52.47, 4.57], [6257, 52.50, 4.60], [6235, 52.92, 4.78], [6310, 51.45, 3.60], [6350, 51.57, 4.93], [6370, 51.45, 5.42], [6380, 50.92, 5.78], [6280, 53.13, 6.58], [6270, 53.22, 5.77], [6290, 52.27, 6.90], [6275, 52.07, 5.88], [6269, 52.45, 5.53], [6348, 51.97, 4.93], [6279, 52.73, 6.52], [6340, 51.45, 4.33], [6375, 51.65, 5.70], [6391, 51.50, 6.20]];
// Station times are Dutch clock times without a zone.
function amsterdam(iso){
  const t = Date.parse(iso + 'Z') / 1000; if (!t) return 0;
  for (const off of [3600, 7200]) if (hm(t - off) === iso.slice(11, 16)) return t - off;
  return t - 3600;
}
async function loadStation(){
  let list = [];
  try { list = (await get('https://data.buienradar.nl/2.0/feed/json'))?.actual?.stationmeasurements || []; } catch (e) { /* try the station's own page below */ }
  const near = l => l.filter(s => ok(s.temperature) && s.lat && s.lon).map(s => ({...s, km:km(here.lat, here.lon, s.lat, s.lon)})).sort((a, b) => a.km - b.km)[0];
  let s = near(list);
  if (!s) {
    const byKm = STATIONS.map(x => [km(here.lat, here.lon, x[1], x[2]), ...x]).sort((a, b) => a[0] - b[0]).slice(0, 3);
    for (const x of byKm) try {
      const o = await get('https://observations.buienradar.nl/1.0/actual/weatherstation/' + x[1]);
      if (ok(o?.temperature)) { s = {...o, km:x[0]}; break; }
    } catch (e) { /* next station */ }
  }
  if (!s) throw new Error('no station');
  s.at = amsterdam(s.timestamp);
  station = s; store.set('station', s);
}

// ---------- today: drawing ----------
const at = (arr, t) => { let b = -1, d = 1e9; W.hourly.time.forEach((x, i) => { if (Math.abs(x - t) < d) { d = Math.abs(x - t); b = i; } }); return b < 0 ? null : arr[b]; };
function drawNow(){
  const h = W?.hourly, t = now();
  $('where').textContent = here.gps ? 'My location' : here.name || 'My location';
  const code = h ? at(h.weather_code, t) : 3, day = h ? !!at(h.is_day, t) : true;
  $('hero').className = (day ? '' : 'night ') + (code >= 3 ? 'grey' : '');
  if (h) $('nowIcon').innerHTML = icon(code, day);
  const s = station && t - station.at < 5400 ? station : null; // older than an hour and a half is not "now"
  const temp = s ? s.temperature : h ? at(h.temperature_2m, t) : null;
  $('temp').textContent = ok(temp) ? (s ? temp.toFixed(1).replace('-', '−') : Math.round(temp)) + '°' : '–';
  const feels = s && ok(s.feeltemperature) ? s.feeltemperature : h ? at(h.apparent_temperature, t) : null;
  $('nowText').innerHTML = (h ? `<b>${SKY(code)}</b>` : '') + (ok(feels) ? `Feels like ${deg(feels)}` : '');
  const f = (a, b) => `<div><b>${a}</b>${b}</div>`;
  if (s) {
    const w = ok(s.windspeed) ? s.windspeed * 3.6 : null, g = ok(s.windgusts) ? s.windgusts * 3.6 : null;
    $('facts').innerHTML = f(ok(w) ? bft(w) + ' Bft' : '–', 'Wind ' + esc(ok(s.winddirectiondegrees) ? comp(s.winddirectiondegrees) : '')) + f(ok(g) ? Math.round(g) + ' km/h' : '–', 'Gusts') + f(ok(s.rainFallLastHour) ? (+s.rainFallLastHour).toFixed(1) + ' mm' : '–', 'Rain last hour');
    $('stationLine').textContent = `Measured ${hm(s.at)} at KNMI ${String(s.stationname || 'station').replace(/^Meetstation\s+/i, '')}, ${Math.round(s.km)} km away`;
  } else if (h) {
    $('facts').innerHTML = f(bft(at(h.wind_speed_10m, t)) + ' Bft', 'Wind ' + comp(at(h.wind_direction_10m, t))) + f(Math.round(at(h.wind_gusts_10m, t)) + ' km/h', 'Gusts') + f((at(h.precipitation, t) || 0).toFixed(1) + ' mm', 'Rain this hour');
    $('stationLine').textContent = 'No fresh station measurement, so these are forecast values';
  }
  $('age').textContent = W ? `Forecast from ${hm(W.got)}.` : '';
}

/** 24 quarters of an hour from now: radar as far as it reaches, then the model. */
function rainBins(){
  const t0 = Math.floor(now() / 900) * 900, out = [], q = W?.minutely_15, h = W?.hourly;
  for (let i = 0; i < 24; i++) {
    const a = t0 + i * 900, b = a + 900, r = (radar || []).filter(x => x.t >= a && x.t < b);
    const covered = radar && radar.length && radar[radar.length - 1].t >= b - 300 && radar[0].t <= Math.max(a, now()) + 300;
    let v = null, src = 'model';
    if (covered && r.length) { v = r.reduce((s, x) => s + x.v, 0) / r.length; src = 'radar'; }
    else if (q) { const k = q.time.indexOf(b); if (k >= 0) v = ok(q.precipitation[k]) ? q.precipitation[k] * 4 : null; }
    if (v === null && h) { const k = h.time.findIndex(x => x >= b); if (k >= 0) v = h.precipitation[k]; }
    out.push({t:a, v:ok(v) ? v : null, src});
  }
  return out;
}
function rainSummary(b){
  if (b.every(x => x.v === null)) return 'No rain data right now';
  const wet = b.map(x => x.v >= .1), i = wet.indexOf(true);
  if (i < 0) return 'Dry for the next 6 hours';
  // One shower with a dry quarter in the middle still reads as one shower.
  let e = i; while (e + 1 < b.length && (wet[e + 1] || wet[e + 2])) e++;
  const sum = b.slice(i, e + 1).reduce((s, x) => s + (x.v || 0) / 4, 0), later = wet.indexOf(true, e + 1), end = e === b.length - 1;
  const more = later > 0 ? `, more rain from ${hm(b[later].t)}` : '';
  if (i === 0) return end ? `Rain for the next 6 hours, ${mm(sum)}` : `Rain until ${hm(b[e].t + 900)}, ${mm(sum)}${more}`;
  return `Dry until ${hm(b[i].t)}, then ${mm(sum)}` + (end ? '' : ` until ${hm(b[e].t + 900)}`) + more;
}
function drawRain(){
  const b = rainBins();
  $('rainLine').textContent = rainSummary(b);
  const w = 340, base = 112, top = 14, max = Math.max(2, ...b.map(x => x.v || 0)) * 1.05, y = v => base - v / max * (base - top), bw = w / 24;
  let s = '';
  for (const [v, name] of [[2.5, 'moderate'], [10, 'heavy']]) if (v < max * .97) s += `<line x1="0" x2="${w}" y1="${y(v)}" y2="${y(v)}" stroke="var(--hair)"/><text x="${w}" y="${y(v) - 4}" text-anchor="end" font-size="11">${name}, ${v} mm/h</text>`;
  b.forEach((x, i) => { if (x.v >= .1) { const hh = Math.max(3, base - y(x.v)), r = Math.min(3, hh); s += `<path d="M${i * bw + 1} ${base}v${-(hh - r)}q0 ${-r} ${r} ${-r}h${bw - 2 - 2 * r}q${r} 0 ${r} ${r}v${hh - r}z" fill="${x.src === 'radar' ? 'var(--blue)' : 'var(--blue2)'}"/>`; } });
  s += `<line x1="0" x2="${w}" y1="${base}" y2="${base}" stroke="var(--mute)" opacity=".5"/>`;
  b.forEach((x, i) => { if (hm(x.t).endsWith(':00') && i < 23) s += `<text x="${i * bw}" y="${base + 16}" text-anchor="${i ? 'middle' : 'start'}" font-size="12">${hm(x.t)}</text>`; });
  $('rainChart').innerHTML = `<svg viewBox="0 0 ${w} ${base + 20}" role="img" aria-label="${esc($('rainLine').textContent)}">${s}<rect id="rainCur" y="${top - 6}" width="${bw}" height="${base - top + 6}" fill="var(--ink)" opacity=".1" visibility="hidden"/></svg>`;
  const n = b.filter(x => x.src === 'radar').length;
  const idle = !b.some(x => x.v >= .1) ? '' : n ? `Dark bars: rain radar, until ${hm(b[n - 1].t + 900)}. Light bars: forecast.` : 'From the forecast: the rain radar has no data now.';
  $('rainRead').textContent = idle;
  scrub($('rainChart'), f => {
    const i = Math.min(23, Math.max(0, Math.floor(f * 24))), c = $('rainCur');
    c.setAttribute('x', i * bw); c.setAttribute('visibility', 'visible');
    $('rainRead').innerHTML = `<b>${hm(b[i].t)}</b> ${b[i].v === null ? 'no data' : b[i].v < .1 ? 'dry' : b[i].v.toFixed(1) + ' mm/h'} (${b[i].src === 'radar' ? 'radar' : 'forecast'})`;
  }, () => { $('rainCur').setAttribute('visibility', 'hidden'); $('rainRead').textContent = idle; });
}
/** Drag or tap along a chart; f = 0..1 of its width. */
function scrub(el, on, off){
  const go = e => { const r = el.getBoundingClientRect(); on((e.clientX - r.left) / r.width); };
  el.onpointerdown = go; el.onpointermove = e => { if (e.pointerType === 'mouse' || e.buttons) go(e); };
  el.onpointerleave = e => { if (off && e.pointerType === 'mouse') off(); };
}

const COL = 50, ROW = {hour:14, icon:22, temp0:74, temp1:128, rain0:150, rain1:184, mm:200, wind:228, bft:248, sun:276};
function drawStrip(){
  const h = W.hourly, i0 = Math.max(0, h.time.findIndex(t => t > now() - 3600)), n = Math.min(48, h.time.length - i0), idx = [...Array(n).keys()].map(i => i + i0);
  const T = idx.map(i => h.temperature_2m[i]).filter(ok), lo = Math.min(...T), hi = Math.max(...T), y = v => ROW.temp1 - (v - lo) / Math.max(4, hi - lo) * (ROW.temp1 - ROW.temp0);
  const rmax = Math.max(3, ...idx.map(i => h.precipitation[i + 1] || 0)), x = k => k * COL + COL / 2;
  let s = '', line = '';
  idx.forEach((i, k) => {
    const t = h.time[i], cx = x(k), mid = hm(t) === '00:00';
    if (mid) s += `<line x1="${k * COL}" x2="${k * COL}" y1="0" y2="284" stroke="var(--hair)"/>`;
    s += `<text class="ink" x="${cx}" y="${ROW.hour}" text-anchor="middle" font-size="13"${mid ? ' font-weight="700"' : ''}>${mid ? wd(t) : hm(t).slice(0, 2)}</text>`;
    s += `<g transform="translate(${cx - 15} ${ROW.icon}) scale(.47)">${icon(h.weather_code[i], h.is_day[i]).replace(/<\/?svg[^>]*>/g, '')}</g>`;
    if (ok(h.temperature_2m[i])) { const ty = y(h.temperature_2m[i]); line += (line ? 'L' : 'M') + cx + ' ' + ty.toFixed(1); s += `<text class="ink" x="${cx}" y="${ty - 8}" text-anchor="middle" font-size="14" font-weight="600">${deg(h.temperature_2m[i])}</text>`; }
    // Rain and sun at time T are about the hour before T, so this hour's values sit one step on.
    const r = h.precipitation[i + 1] || 0, sun = Math.round((h.sunshine_duration[i + 1] || 0) / 60);
    if (r >= .1) { const rh = Math.max(3, r / rmax * (ROW.rain1 - ROW.rain0)); s += `<rect x="${cx - 9}" y="${ROW.rain1 - rh}" width="18" height="${rh}" rx="3" fill="var(--blue)"/><text class="ink" x="${cx}" y="${ROW.mm}" text-anchor="middle" font-size="12">${r.toFixed(1)}</text>`; }
    else s += `<circle cx="${cx}" cy="${ROW.rain1 - 2}" r="1.500" fill="var(--mute)" opacity=".6"/>`;
    const b = bft(h.wind_speed_10m[i]);
    if (ok(h.wind_direction_10m[i])) s += `<path transform="translate(${cx} ${ROW.wind - 6}) rotate(${h.wind_direction_10m[i] + 180})" d="M0-8L5 6 0 3-5 6z" fill="${b >= 6 ? 'var(--bad)' : 'var(--mute)'}"/>`;
    s += `<text class="ink" x="${cx}" y="${ROW.bft}" text-anchor="middle" font-size="13"${b >= 6 ? ' font-weight="700"' : ''}>${b}</text>`;
    s += `<text x="${cx}" y="${ROW.sun}" text-anchor="middle" font-size="12">${sun ? sun + 'm' : '·'}</text>`;
  });
  const w = n * COL;
  $('strip').innerHTML = `<svg width="${w}" height="284" viewBox="0 0 ${w} 284" role="img" aria-label="Temperature from ${deg(lo)} to ${deg(hi)} over the next ${n} hours"><path d="${line}" fill="none" stroke="var(--warm)" stroke-width="2.500" stroke-linejoin="round"/>${s}</svg>`;
  $('stripLabels').innerHTML = [['°C', 96], ['Rain', 164], ['mm', 189], ['Wind', 214], ['Bft', 237], ['Sun', 265]].map(([l, t]) => `<span style="top:${t}px">${l}</span>`).join('');
  const label = () => { const k = Math.min(n - 1, Math.round($('strip').scrollLeft / COL)); $('stripDay').textContent = dayName(h.time[idx[k]]); };
  $('strip').onscroll = label; label();
}

let C = null;
const SUNRISE = '<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="light-dark(#b36b00,#f7b733)" stroke-width="2" stroke-linecap="round" aria-hidden="true" style="vertical-align:-4px;margin-right:6px"><path d="M3 18h18M7 18a5 5 0 0 1 10 0M12 5v4M4.5 10.5l2 2M19.5 10.5l-2 2"/></svg>';
function drawChecks(){
  if (!C) return;
  const card = (r, name) => r.error ? `<div class="score"><div class="num">–</div><div><b>${esc(name)}</b><div class="small mute">${esc(r.error)}</div></div></div>`
    : `<div class="score"><div class="num" style="color:${r.score >= 6 ? 'var(--good)' : r.score >= 4 ? 'var(--amber)' : 'var(--bad)'}">${r.score}<small>of 10</small></div><div style="flex:1"><b>${esc(name)}</b><div>${esc(r.line.replace(/^\d+\/10: /, '').replace(/^./, c => c.toUpperCase()))}</div>`
      + (r.sun ? `<div style="font-size:15px">${SUNRISE}${esc(r.sun)}</div>` : '')
      + (r.why.length ? `<div class="small mute">${r.why.map(w => esc(w.text)).join(' · ')}</div>` : '') + '</div></div>';
  const runs = [C.now && [C.now, 'Now'], C.sunrise && [C.sunrise, `${dayName(C.sunrise.at)} at sunrise`]].filter(Boolean);
  $('runPlaceName').textContent = cfg.runPlace?.name || '';
  $('runBody').className = runs.length ? '' : 'mute';
  $('runBody').innerHTML = runs.map(r => card(...r)).join('') || 'Could not get the weather for your run place.';
  const d = C.commute;
  $('driveWhen').textContent = d ? `${dayName(d.at)} ${hm(d.at)}` : '';
  $('driveBody').className = d && !d.error ? '' : 'mute';
  $('driveBody').innerHTML = !d ? (C.commuteError ? 'Could not get the weather for your drive.' : 'No commute days chosen in Settings.')
    : d.error ? esc(d.error) : `<b style="color:${d.alert ? 'var(--bad)' : 'var(--good)'}">${esc(d.title)}</b><br>${esc(d.text)}`;
}
async function loadChecks(){
  if (!N) { $('runCard').hidden = $('driveCard').hidden = true; return; }
  C = JSON.parse((await N.checks()).checks); drawChecks();
}

// ---------- energy weather ----------
const wdayF = new Intl.DateTimeFormat('en-GB', {timeZone:TZ, hour:'2-digit', weekday:'short', hourCycle:'h23'}), WD = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
const clockOf = t => { const p = Object.fromEntries(wdayF.formatToParts(new Date(t * 1000)).map(x => [x.type, x.value])); return {h:+p.hour, wd:WD.indexOf(p.weekday)}; };
let En = store.get('energy', null);
async function loadEnergy(){
  if (!cfg.energyOn) { $('energyCard').hidden = true; return; }
  if (!En || now() - En.got > 3 * 3600) { // national weather for 7 days: no need to ask more often
    let h;
    try { h = Energy.hours(await get(Energy.url())); } catch (e) { drawEnergy(); throw e; } // keeps the last forecast, or says there is none
    if (!h.length) throw new Error('empty');
    En = {got:now(), h:h.map(x => ({t:x.t, sea:+x.sea.toFixed(2), land:+x.land.toFixed(2), sun:+x.sun.toFixed(2)}))}; store.set('energy', En);
  }
  drawEnergy();
}
function slotName(s){
  const today = dkey(s.t) === dkey(now()), tomorrow = dkey(s.t) === dkey(now() + 86400), d = {Sun:'Sunday', Mon:'Monday', Tue:'Tuesday', Wed:'Wednesday', Thu:'Thursday', Fri:'Friday', Sat:'Saturday'}[WD[s.wd]];
  if (s.kind === 'night') return s.t <= now() || today ? 'tonight' : tomorrow ? 'tomorrow night' : d + ' night';
  return s.t <= now() || today ? 'today' : tomorrow ? 'tomorrow' : d;
}
function drawEnergy(){
  $('energyCard').hidden = !cfg.energyOn; if (!cfg.energyOn) return;
  const S = En ? Energy.slots(En.h, now(), clockOf) : [], can = S.filter(s => Energy.allowed(s, cfg.energyWhen));
  if (!can.length) { $('energyLine').textContent = 'No energy forecast right now'; for (const i of ['energyRead', 'energyChart']) $(i).innerHTML = ''; $('energyLegend').hidden = true; return; }
  $('energyLegend').hidden = false;
  const next = can[0], best = can.reduce((a, s) => s.gw > a.gw + .3 ? s : a, next), up = t => t[0].toUpperCase() + t.slice(1);
  $('energyLine').textContent = `${next.score >= 6 ? 'Charge ' + slotName(next) : up(slotName(next))}: ${next.score}/10, ${Energy.why(next)}`;
  const idle = best === next ? 'That is the best moment of the coming 7 days.' : `Best moment: ${slotName(best)}, ${best.score}/10, ${Energy.why(best)}.`;
  $('energyRead').textContent = idle;
  // One column per evening: the day bar and the night that follows it.
  const cols = []; S.forEach(s => { let c = cols.find(c => c.k === (s.kind === 'night' ? dkey(s.t - 7200) : dkey(s.t))); if (!c) cols.push(c = {k:s.kind === 'night' ? dkey(s.t - 7200) : dkey(s.t), wd:s.wd}); c[s.kind] = s; });
  const w = 340, base = 104, top = 28, cw = w / cols.length, bw = Math.min(17, cw / 2 - 2), y = v => base - v / 10 * (base - top), hit = [];
  let g = `<line x1="0" x2="${w}" y1="${base}" y2="${base}" stroke="var(--mute)" opacity=".5"/>`;
  cols.forEach((c, i) => {
    const mid = cw * (i + .5);
    for (const [kind, x0] of [['day', mid - bw - 1], ['night', mid + 1]]) { const s = c[kind]; if (!s) continue;
      const on = can.includes(s), h = base - y(s.score);
      g += `<g opacity="${on ? 1 : .35}"><path d="M${x0} ${base}v${-(h - 3)}q0 -3 3 -3h${bw - 6}q3 0 3 3v${h - 3}z" fill="var(${kind === 'day' ? '--sun' : '--blue'})"/><text class="ink" x="${x0 + bw / 2}" y="${y(s.score) - 4}" text-anchor="middle" font-size="12"${s === best ? ' font-weight="700"' : ''}>${s.score}</text></g>`;
      if (s === best) g += `<text class="ink" x="${Math.min(w - 12, Math.max(12, x0 + bw / 2))}" y="10" text-anchor="middle" font-size="11" font-weight="700">best</text>`;
      hit.push({s, x0, x1:x0 + bw}); }
    g += `<text x="${mid}" y="${base + 16}" text-anchor="middle" font-size="12">${WD[c.wd]}</text>`;
  });
  $('energyChart').innerHTML = `<svg viewBox="0 0 ${w} ${base + 20}" role="img" aria-label="${esc(S.map(s => slotName(s) + ' ' + s.score).join(', '))}">${g}</svg>`;
  scrub($('energyChart'), f => {
    const x = f * w, m = hit.reduce((a, b) => Math.abs((b.x0 + b.x1) / 2 - x) < Math.abs((a.x0 + a.x1) / 2 - x) ? b : a), s = m.s;
    $('energyRead').innerHTML = `<b>${esc(up(slotName(s)))}: ${s.score}/10</b> wind ${(s.sea + s.land).toFixed(1)} GW${s.kind === 'day' ? `, sun ${s.sun.toFixed(1)} GW` : ''}`;
  }, () => { $('energyRead').textContent = idle; });
}
$('chargeBtn').onclick = async () => {
  const link = 'It is not on this phone yet. <a href="https://github.com/zonnestralen/trailmap/releases/download/charge/ChargePlanner.apk" target="_blank" rel="noopener" style="color:var(--blue)">Download it</a>';
  try { if (!(await N.openCharge()).opened) $('chargeMsg').innerHTML = link; } catch (e) { $('chargeMsg').innerHTML = link; }
};

$('yearsBtn').onclick = async () => {
  const link = 'Weerjaren is not on this phone yet. <a href="https://github.com/zonnestralen/trailmap/releases/download/weerjaren/Weerjaren.apk" target="_blank" rel="noopener" style="color:var(--blue)">Download it</a>';
  try { if (!(await N.openYears()).opened) $('yearsMsg').innerHTML = link; } catch (e) { $('yearsMsg').innerHTML = link; }
};

// ---------- radar ----------
// Buienradar's own map frames: Web Mercator pictures with fixed corners, past hour and two hours ahead.
const BR_BOUNDS = [[49.5, 0], [54.8, 10]];
let rMap = null, rFrames = [], rI = 0, rTimer = 0, rMark = null, rGot = 0;
const PLAY = '<svg width="22" height="22" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M7 4.500v15l13-7.500z"/></svg>', PAUSE = '<svg width="22" height="22" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M6 4.500h4v15H6zM14 4.500h4v15h-4z"/></svg>';
function baseMap(id, zoom){
  const m = L.map(id, {attributionControl:false, minZoom:6, maxZoom:12, zoomSnap:.5}).setView([here.lat, here.lon], zoom);
  L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {maxZoom:18}).addTo(m);
  L.control.attribution({prefix:false}).addAttribution('© OpenStreetMap').addTo(m);
  return m;
}
const hereMark = m => L.marker([here.lat, here.lon], {icon:L.divIcon({className:'here', iconSize:[16, 16]}), interactive:false, keyboard:false}).addTo(m);
async function buienradarFrames(){
  const j = await get('https://image-lite.buienradar.nl/3.0/metadata/RadarMapRainWebMercatorNl?history=12&forecast=24');
  const list = (j.times || j.Times || []).map(x => ({url:x.url || x.Url, t:utc(x.timestamp || x.Timestamp || '')})).filter(x => /^https:\/\/[^/]*\.buienradar\.nl\//.test(x.url) && x.t);
  if (!list.length) throw new Error('no frames');
  return list.map(x => ({...x, bounds:BR_BOUNDS}));
}
const utc = s => Date.parse(/Z$|[+-]\d\d:?\d\d$/.test(s) ? s : s + 'Z') / 1000; // these times carry no zone but are UTC
// Fallback: KNMI's open radar service, measured rain only.
function knmiFrames(){
  const R = 20037508.34, mx = x => x * R / 180, my = l => Math.log(Math.tan((90 + l) * Math.PI / 360)) / Math.PI * R;
  const end = Math.floor((now() - 420) / 300) * 300, out = [];
  for (let k = 12; k >= 0; k--) {
    const t = end - k * 300;
    out.push({t, bounds:BR_BOUNDS, url:'https://geoservices.knmi.nl/adagucserver?dataset=RADAR&service=WMS&version=1.3.0&request=GetMap&layers=RAD_NL25_PCP_CM&styles=precip-blue-transparent/nearest&crs=EPSG:3857&format=image/png&transparent=true&width=1000&height=' + Math.round(1000 * (my(54.8) - my(49.5)) / mx(10))
      + `&bbox=${mx(0)},${my(49.5)},${mx(10)},${my(54.8)}&time=${new Date(t * 1000).toISOString().replace('.000', '')}`});
  }
  return out;
}
const loadImg = f => new Promise((res, rej) => { const i = new Image(); i.onload = () => res(f); i.onerror = rej; i.src = f.url; });
async function openRadar(){
  if (!rMap) { rMap = baseMap('radarMap', 8.5); rMark = hereMark(rMap); $('radarPlay').innerHTML = PLAY; }
  rMap.invalidateSize();
  if (now() - rGot > 240) await loadRadar();
}
async function loadRadar(){
  $('radarTime').textContent = 'Loading radar…'; $('radarKind').textContent = '';
  let list, note = 'Darker is heavier. Buienradar, past hour and two hours ahead.';
  try { list = await buienradarFrames(); await loadImg(list[0]); }
  catch (e) { list = knmiFrames(); note = 'Buienradar does not answer. This is KNMI\'s radar, past hour only.'; }
  const got = (await Promise.allSettled(list.map(loadImg))).filter(r => r.status === 'fulfilled').map(r => r.value).sort((a, b) => a.t - b.t);
  if (!got.length) { $('radarTime').textContent = 'No radar now'; $('radarNote').textContent = 'Check your connection and open this screen again.'; return; }
  stopRadar(); rFrames.forEach(f => f.layer.remove());
  rFrames = got.map(f => ({...f, layer:L.imageOverlay(f.url, f.bounds, {opacity:0, interactive:false}).addTo(rMap)}));
  rGot = now(); $('radarNote').textContent = note; $('radarRange').max = rFrames.length - 1;
  let i = rFrames.findLastIndex(f => f.t <= now()); showFrame(i < 0 ? 0 : i);
  if (!calm && !$('v-radar').hidden) playRadar();
}
function showFrame(i){
  if (!rFrames.length) return;
  rFrames[rI]?.layer.setOpacity(0); rI = Math.min(i, rFrames.length - 1); const f = rFrames[rI]; f.layer.setOpacity(.8);
  $('radarRange').value = rI; const m = Math.round((f.t - now()) / 60);
  $('radarTime').textContent = hm(f.t); $('radarKind').textContent = Math.abs(m) < 4 ? 'now' : m < 0 ? `measured, ${-m} min ago` : `forecast, in ${m} min`;
  $('radarRange').setAttribute('aria-valuetext', hm(f.t));
}
function playRadar(){
  if (rFrames.length < 2) return;
  $('radarPlay').innerHTML = PAUSE; $('radarPlay').setAttribute('aria-label', 'Pause');
  const step = () => { const last = rI === rFrames.length - 1; showFrame(last ? 0 : rI + 1); rTimer = setTimeout(step, rI === rFrames.length - 1 ? 1500 : 260); };
  clearTimeout(rTimer); rTimer = setTimeout(step, 600);
}
function stopRadar(){ clearTimeout(rTimer); rTimer = 0; $('radarPlay').innerHTML = PLAY; $('radarPlay').setAttribute('aria-label', 'Play'); }
$('radarPlay').onclick = () => rTimer ? stopRadar() : playRadar();
$('radarRange').oninput = e => { stopRadar(); showFrame(+e.target.value); };

// ---------- plume ----------
let P = null, pGot = 0;
async function openPlume(){
  if (P && now() - pGot < 3600) { drawPlumeW(); return; } // the wind limit may have changed in Settings
  const c = store.get('plume', null);
  if (!P && c && c.D && c.lat === here.lat && c.lon === here.lon && now() - c.got < 43200) { P = c; pGot = c.got; drawPlume(); if (now() - pGot < 3600) return; }
  const u = `https://ensemble-api.open-meteo.com/v1/ensemble?latitude=${here.lat}&longitude=${here.lon}&hourly=temperature_2m,precipitation,sunshine_duration,wind_speed_10m,wind_gusts_10m,wind_direction_10m&models=ecmwf_ifs025_ensemble&timeformat=unixtime&timezone=Europe%2FAmsterdam&forecast_days=15`;
  try {
    const h = (await get(u)).hourly;
    const mem = v => Object.keys(h).filter(k => k === v || k.startsWith(v + '_member')).map(k => h[k]);
    const T = mem('temperature_2m'), R = mem('precipitation'), Su = mem('sunshine_duration'), V = mem('wind_speed_10m'), G3 = mem('wind_gusts_10m'), Di = mem('wind_direction_10m'), t0 = now() - 3600;
    // One point per 3 hours is all a phone screen can show.
    const keep = h.time.map((t, i) => i).filter(i => h.time[i] >= t0 && h.time[i] % 10800 === 0 && T.filter(m => ok(m[i])).length > 10);
    const days = [];
    h.time.forEach((t, i) => { const k = dkey(t - 1); let d = days.find(x => x.k === k); if (!d) days.push(d = {k, t:t - 1, i:[]}); d.i.push(i); });
    const full = (M, d) => M.filter(m => ok(m[d.i[d.i.length - 1]])), use = days.filter(d => d.i.length >= 20 && d.t >= now() - 86400 && full(R, d).length > 10).slice(0, 14);
    // Wind: the strongest of the 3 hours up to each point, and per day of the hours still to come.
    const peak = (m, I) => { const v = I.map(i => m[i]).filter(ok); return v.length ? Math.round(Math.max(...v) * 10) / 10 : null; }, three = M => M.map(m => keep.map(i => peak(m, [i - 2, i - 1, i])));
    P = {lat:here.lat, lon:here.lon, got:now(), t:keep.map(i => h.time[i]), T:T.map(m => keep.map(i => ok(m[i]) ? Math.round(m[i] * 10) / 10 : null)),
      R:use.map(d => ({t:d.t, s:R.map(m => d.i.reduce((s, i) => s + (m[i] || 0), 0)).sort((a, b) => a - b)})),
      V:three(V), G:three(G3), D:use.map(d => { const I = d.i.filter(i => h.time[i] > t0 + 1800), of = M => M.map(m => peak(m, I)).filter(ok); return {t:d.t,
        sun:full(Su, d).map(m => Math.round(d.i.reduce((s, i) => s + (m[i] || 0), 0) / 36) / 100), v:of(V), g:of(G3), dir:Plume.agreed(Di.map((m, k) => Plume.mean(I.map(i => m[i]), I.map(i => V[k]?.[i]))))}; })};
    if (!P.t.length || !P.R.length) throw new Error('empty');
    pGot = P.got; store.set('plume', P); drawPlume();
  } catch (e) { if (pGot) $('plumeLine').textContent = `Could not refresh. This is from ${hm(pGot)}.`; else { P = null; $('plumeLine').textContent = 'Could not load the 14 day forecast. Open this screen again to retry.'; } }
}
function drawPlume(){
  const n = P.t.length, w = 340, L0 = 26, H = 210, top = 8, base = H - 26;
  const S = P.t.map((t, i) => { const s = P.T.map(m => m[i]).filter(ok).sort((a, b) => a - b); return {t, lo:quant(s, .1), mid:quant(s, .5), hi:quant(s, .9), a:s[0], b:s[s.length - 1]}; });
  const t0 = P.t[0], t1 = P.t[n - 1], x = t => L0 + (t - t0) / (t1 - t0) * (w - L0), lo = Math.floor(Math.min(...S.map(s => s.a)) / 5) * 5, hi = Math.ceil(Math.max(...S.map(s => s.b)) / 5) * 5, y = v => base - (v - lo) / (hi - lo) * (base - top);
  const pts = f => S.map(s => x(s.t).toFixed(1) + ' ' + y(f(s)).toFixed(1));
  let g = '';
  for (let v = lo; v <= hi; v += 5) g += `<line x1="${L0}" x2="${w}" y1="${y(v)}" y2="${y(v)}" stroke="${v ? 'var(--hair)' : 'var(--mute)'}"/><text x="${L0 - 5}" y="${y(v) + 4}" text-anchor="end" font-size="11">${String(v).replace('-', '−')}</text>`;
  const mids = P.R.filter(d => d.t > t0 && d.t < t1);
  const noon = d => { const m = P.t.filter(t => dkey(t) === dkey(d.t)); return m.length ? x((m[0] + m[m.length - 1]) / 2) : -99; };
  g += `<path d="M${pts(s => s.hi).join('L')}L${pts(s => s.lo).reverse().join('L')}Z" fill="var(--band)"/>`;
  g += P.T.map(m => `<path d="${m.map((v, i) => ok(v) ? (i && ok(m[i - 1]) ? 'L' : 'M') + x(P.t[i]).toFixed(1) + ' ' + y(v).toFixed(1) : '').join('')}" fill="none" stroke="var(--mute)" stroke-width=".6" opacity=".35"/>`).join('');
  g += `<path d="M${pts(s => s.mid).join('L')}" fill="none" stroke="var(--warm)" stroke-width="2.200" stroke-linejoin="round"/>` + dayTicks(mids.filter(d => noon(d) > L0 + 12 && noon(d) < w - 12), noon, H - 8);
  $('plumeT').innerHTML = `<svg viewBox="0 0 ${w} ${H}" role="img" aria-label="Temperature plume for 14 days">${g}<line id="pCur" y1="${top}" y2="${base}" stroke="var(--ink)" visibility="hidden"/></svg>`;
  const idle = 'Slide along the chart to read a moment'; $('plumeTRead').textContent = idle;
  scrub($('plumeT'), f => {
    const t = t0 + (f * w - L0) / (w - L0) * (t1 - t0); let k = 0; S.forEach((s, i) => { if (Math.abs(s.t - t) < Math.abs(S[k].t - t)) k = i; });
    const s = S[k], c = $('pCur'); c.setAttribute('x1', x(s.t)); c.setAttribute('x2', x(s.t)); c.setAttribute('visibility', 'visible');
    $('plumeTRead').innerHTML = `<b>${wd(s.t)} ${dnum(s.t)}, ${hm(s.t)}</b> ${deg(s.mid)}, likely ${deg(s.lo)} to ${deg(s.hi)}`;
  }, () => { $('pCur').setAttribute('visibility', 'hidden'); $('plumeTRead').textContent = idle; });

  // Rain
  const D = P.R.map(d => ({t:d.t, lo:quant(d.s, .1), mid:quant(d.s, .5), hi:quant(d.s, .9), wet:Math.round(d.s.filter(v => v >= 1).length / d.s.length * 100)}));
  const rm = Math.max(5, Math.ceil(Math.max(...D.map(d => d.hi)) / 5) * 5), ry = v => base - v / rm * (base - top - 14), bw = (w - L0) / D.length, st = rm <= 10 ? 5 : rm <= 30 ? 10 : 20;
  g = '';
  for (let v = 0; v <= rm; v += st) g += `<line x1="${L0}" x2="${w}" y1="${ry(v)}" y2="${ry(v)}" stroke="${v ? 'var(--hair)' : 'var(--mute)'}"/><text x="${L0 - 5}" y="${ry(v) + 4}" text-anchor="end" font-size="11">${v}</text>`;
  D.forEach((d, i) => { const cx = L0 + (i + .5) * bw;
    if (d.hi >= .1) g += `<rect x="${cx - 7}" y="${ry(d.hi)}" width="14" height="${ry(d.lo) - ry(d.hi)}" rx="3" fill="var(--blue2)"/>`;
    g += `<rect x="${cx - 8}" y="${ry(d.mid) - 1.5}" width="16" height="3" rx="1.500" fill="var(--blue)"/>`; });
  g += dayTicks(D, (d, i) => L0 + (i + .5) * bw, H - 8);
  $('plumeR').innerHTML = `<svg viewBox="0 0 ${w} ${H}" role="img" aria-label="Rain per day for 14 days">${g}<rect id="rCur" y="${top}" width="${bw}" height="${base - top}" fill="var(--ink)" opacity=".1" visibility="hidden"/></svg>`;
  const idleR = 'Slide along the chart to read a day'; $('plumeRRead').textContent = idleR;
  scrub($('plumeR'), f => {
    const i = Math.min(D.length - 1, Math.max(0, Math.floor((f * w - L0) / bw))), d = D[i], c = $('rCur'), m = v => v < .1 ? '0' : v.toFixed(1); c.setAttribute('x', L0 + i * bw); c.setAttribute('visibility', 'visible');
    $('plumeRRead').innerHTML = `<b>${wd(d.t)} ${dnum(d.t)}</b> ${m(d.mid)} mm, likely ${m(d.lo)} to ${m(d.hi)}. Chance of rain ${d.wet}%`;
  }, () => { $('rCur').setAttribute('visibility', 'hidden'); $('plumeRRead').textContent = idleR; });

  // How far ahead can you trust it: the first day on which 8 in 10 runs are more than 6 degrees apart.
  const spread = D.map(d => { const s = S.filter(q => dkey(q.t) === dkey(d.t)); return s.length ? s.reduce((a, q) => a + q.hi - q.lo, 0) / s.length : 0; });
  const k = spread.findIndex(v => v > 6), last = Math.max(...S.slice(-8).map(s => s.hi)) - Math.min(...S.slice(-8).map(s => s.lo));
  $('plumeLine').textContent = k < 0 ? 'Fairly certain temperatures for the whole period.' : k === 0 ? 'Uncertain from today on.' : `Fairly certain until ${wdl(D[k - 1].t)} ${dnum(D[k - 1].t)}. After that the runs drift up to ${Math.round(last)}° apart.`;
  drawPlumeS(); drawPlumeW();
}
const dayTicks = (list, X, y) => list.map((d, i) => i % 2 ? '' : `<text x="${X(d, i)}" y="${y}" text-anchor="middle" font-size="11">${wd(d.t)} ${dnum(d.t)}</text>`).join('');
const gridLine = (v, y, L0, w) => `<line x1="${L0}" x2="${w}" y1="${y}" y2="${y}" stroke="${v ? 'var(--hair)' : 'var(--mute)'}"/><text x="${L0 - 5}" y="${y + 4}" text-anchor="end" font-size="11">${v}</text>`;
/** Band of 8 in 10 runs, a thin line per run and a thick middle line. S = [{x, lo, mid, hi}], runs = lists of values along S. */
function plumeLines(S, runs, y, color, band){
  const p = f => S.map(s => s.x.toFixed(1) + ' ' + y(f(s)).toFixed(1));
  return `<path d="M${p(s => s.hi).join('L')}L${p(s => s.lo).reverse().join('L')}Z" fill="${band}"/>`
    + runs.map(m => `<path d="${S.map((s, i) => ok(m[i]) ? (i && ok(m[i - 1]) ? 'L' : 'M') + s.x.toFixed(1) + ' ' + y(m[i]).toFixed(1) : '').join('')}" fill="none" stroke="var(--mute)" stroke-width=".6" opacity=".35"/>`).join('')
    + `<path d="M${p(s => s.mid).join('L')}" fill="none" stroke="${color}" stroke-width="2.500" stroke-linejoin="round"/>`;
}
function drawPlumeS(){
  const D = P.D.filter(d => d.sun.length > 10); $('plumeSCard').hidden = D.length < 2; if (D.length < 2) return;
  const w = 340, L0 = 26, H = 210, top = 22, base = H - 26, bw = (w - L0) / D.length, X = i => L0 + (i + .5) * bw;
  const S = D.map((d, i) => ({t:d.t, x:X(i), ...Plume.sun(d.sun, Plume.daylight(P.lat, d.t))}));
  const hi = Math.ceil(Math.max(...S.map(s => s.max)) / 2) * 2, y = v => base - v / hi * (base - top), st = hi > 10 ? 4 : 2, best = Plume.sunniest(S);
  let g = ''; for (let v = 0; v <= hi; v += st) g += gridLine(v, y(v), L0, w);
  // Runs that are missing on some day would shift along: draw them only when every day has them all.
  const n = Math.min(...D.map(d => d.sun.length)), same = D.every(d => d.sun.length === n);
  g += plumeLines(S, same ? [...Array(n).keys()].map(k => D.map((d, i) => Math.min(d.sun[k], S[i].max))) : [], y, 'var(--sun)', 'var(--sunband)');
  g += `<path d="M${S.map(s => s.x.toFixed(1) + ' ' + y(s.max).toFixed(1)).join('L')}" fill="none" stroke="var(--ink)" stroke-width="1.500" stroke-dasharray="5 4"/>` + dayTicks(D, (d, i) => X(i), H - 8);
  if (best >= 0) g += `<circle cx="${S[best].x}" cy="${y(S[best].mid)}" r="5" fill="var(--sun)" stroke="var(--card)" stroke-width="2"/><text class="ink" x="${Math.min(w - 26, Math.max(L0 + 24, S[best].x))}" y="12" text-anchor="middle" font-size="12" font-weight="700">sunniest</text>`;
  $('plumeS').innerHTML = `<svg viewBox="0 0 ${w} ${H}" role="img" aria-label="Hours of sunshine per day for 14 days">${g}<rect id="sCur" y="${top}" width="${bw}" height="${base - top}" fill="var(--ink)" opacity=".1" visibility="hidden"/></svg>`;
  const idle = 'Slide along the chart to read a day'; $('plumeSRead').textContent = idle;
  scrub($('plumeS'), f => {
    const i = Math.min(D.length - 1, Math.max(0, Math.floor((f * w - L0) / bw))), s = S[i], c = $('sCur'), a = Math.round(s.lo), b = Math.round(s.hi); c.setAttribute('x', L0 + i * bw); c.setAttribute('visibility', 'visible');
    $('plumeSRead').innerHTML = `<b>${wd(s.t)} ${dnum(s.t)}</b> ${a === b ? `about ${a}` : `${a} to ${b}`} of ${s.max.toFixed(1)} hours, ${s.sunny}% chance of a sunny day`;
  }, () => { $('sCur').setAttribute('visibility', 'hidden'); $('plumeSRead').textContent = idle; });
}
let pMode = 'avg';
function drawPlumeW(){
  const gust = pMode === 'gust', M = gust ? P.G : P.V, key = gust ? 'g' : 'v', D = P.D.filter(d => d[key].length > 10), idx = P.t.map((t, i) => i).filter(i => M.filter(m => ok(m[i])).length > 10);
  $('plumeWCard').hidden = !P.D.some(d => d.v.length > 10); if ($('plumeWCard').hidden) return;
  $('plumeWHead').textContent = gust ? 'Gusts, km/h' : 'Wind, Bft'; $('pAvg').setAttribute('aria-pressed', !gust); $('pGust').setAttribute('aria-pressed', gust);
  const limit = gust ? Plume.HEAVY : cfg.windBft || 6; $('plumeWLimit').textContent = gust ? `${limit} km/h, heavy gusts` : `${limit} Bft, your limit for the drive home`;
  if (!D.length || idx.length < 2) { $('plumeW').innerHTML = ''; $('plumeWRead').textContent = 'The model has no gusts right now.'; return; }
  // The same time scale as the temperature graph, so the days line up. Bft lines sit where that force begins.
  const w = 340, L0 = 26, H = 226, top = 8, base = H - 44, t0 = P.t[0], t1 = P.t[P.t.length - 1], x = t => L0 + (t - t0) / (t1 - t0) * (w - L0), val = gust ? v => v : Plume.force;
  const S = idx.map(i => { const s = M.map(m => m[i]).filter(ok).sort((a, b) => a - b); return {x:x(P.t[i]), lo:val(quant(s, .1)), mid:val(quant(s, .5)), hi:val(quant(s, .9)), b:val(s[s.length - 1])}; });
  const st = gust ? 25 : 2, hi = Math.min(gust ? 999 : 12, Math.ceil(Math.max(limit + (gust ? 5 : .5), ...S.map(s => s.b)) / st) * st), y = v => base - v / hi * (base - top);
  let g = ''; for (let v = 0; v <= hi; v += st) g += gridLine(v, y(v), L0, w);
  g += plumeLines(S, M.map(m => idx.map(i => ok(m[i]) ? val(m[i]) : null)), y, 'var(--blue)', 'var(--blueband)');
  g += `<line x1="${L0}" x2="${w}" y1="${y(limit)}" y2="${y(limit)}" stroke="var(--ink)" stroke-width="1.500" stroke-dasharray="5 4"/>`;
  const span = d => { const m = P.t.filter(t => dkey(t) === dkey(d.t)); return m.length ? [x(m[0]), x(m[m.length - 1])] : [-99, -99]; }, noon = d => (span(d)[0] + span(d)[1]) / 2;
  D.forEach(d => { const cx = noon(d); if (ok(d.dir) && cx > L0 && cx < w) g += `<path transform="translate(${cx.toFixed(1)} ${base + 14}) rotate(${d.dir + 180})" d="M0-8L5 6 0 3-5 6z" fill="var(--ink)"/>`; });
  g += dayTicks(D.filter(d => noon(d) > L0 + 12 && noon(d) < w - 12), noon, H - 6);
  $('plumeW').innerHTML = `<svg viewBox="0 0 ${w} ${H}" role="img" aria-label="${gust ? 'Gusts' : 'Wind'} for 14 days">${g}<rect id="wCur" y="${top}" height="${base - top}" fill="var(--ink)" opacity=".1" visibility="hidden"/></svg>`;
  const idle = 'Slide along the chart to read a day'; $('plumeWRead').textContent = idle;
  scrub($('plumeW'), f => {
    const at = f * w, d = D.reduce((a, b) => Math.abs(noon(b) - at) < Math.abs(noon(a) - at) ? b : a), [a, b] = span(d), c = $('wCur');
    c.setAttribute('x', a); c.setAttribute('width', Math.max(4, b - a)); c.setAttribute('visibility', 'visible');
    const s = Plume.wind(d[key], gust ? limit : Plume.LIMITS[limit - 1]), n = gust ? v => Math.round(v / 5) * 5 : bft, lo = n(s.lo), up = n(s.hi), u = gust ? 'km/h' : 'Bft';
    $('plumeWRead').innerHTML = `<b>${wd(d.t)} ${dnum(d.t)}</b> max ${lo === up ? lo : `${lo} to ${up}`} ${u}${ok(d.dir) ? ' from ' + comp(d.dir) : ''}, ${s.strong}% chance of ${limit} or more`;
  }, () => { $('wCur').setAttribute('visibility', 'hidden'); $('plumeWRead').textContent = idle; });
}
$('pAvg').onclick = () => { pMode = 'avg'; drawPlumeW(); }; $('pGust').onclick = () => { pMode = 'gust'; drawPlumeW(); };

// ---------- wind map ----------
// A 0.4 by 0.6 degree grid over the Netherlands and the coast, one Open-Meteo call for all points.
const G = {lat0:50.6, dy:.4, ny:9, lon0:2.8, dx:.6, nx:9}, SPEED = ['#cce3fd', '#cce3fd', '#cce3fd', '#9dc8f7', '#6aabf1', '#338ced', '#2370cd', '#1757ac', '#0e3d7e', '#081f45', '#081f45', '#081f45', '#081f45'];
let wMap = null, wMark = null, wind = null, wH = 0, wMode = 'avg', wLayer = null, wTimer = 0, wAnim = 0, parts = [];
async function openWind(){
  if (!wMap) {
    wMap = baseMap('windMap', 7.5); wMark = hereMark(wMap); $('windPlay').innerHTML = PLAY;
    const c = document.createElement('canvas'); c.id = 'windCanvas'; wMap.getContainer().appendChild(c);
    wMap.on('movestart zoomstart', stopAnim); wMap.on('moveend zoomend resize', startAnim);
    wMap.on('click', e => { const p = windAt(e.latlng.lat, e.latlng.lng); if (p) L.popup({closeButton:false}).setLatLng(e.latlng).setContent(windText(p)).openOn(wMap); });
    $('windLegend').innerHTML = ['0–2', 3, 4, 5, 6, 7, 8, '9+'].map((l, i) => `<span><i style="background:${SPEED[i + 2]}"></i>${l}${i === 7 ? ' Bft' : ''}</span>`).join('');
  }
  wMap.invalidateSize();
  if (!wind || now() - wind.got > 3600) {
    try {
      const la = [], lo = [];
      for (let j = 0; j < G.ny; j++) for (let i = 0; i < G.nx; i++) { la.push((G.lat0 + j * G.dy).toFixed(2)); lo.push((G.lon0 + i * G.dx).toFixed(2)); }
      const r = await get(`https://api.open-meteo.com/v1/forecast?latitude=${la}&longitude=${lo}&hourly=wind_speed_10m,wind_gusts_10m,wind_direction_10m&timeformat=unixtime&timezone=Europe%2FAmsterdam&forecast_days=3`);
      const t = r[0].hourly.time, i0 = Math.max(0, t.findIndex(x => x > now() - 1800)), cut = a => a.slice(i0, i0 + 25);
      wind = {got:now(), t:cut(t), s:r.map(p => cut(p.hourly.wind_speed_10m)), g:r.map(p => cut(p.hourly.wind_gusts_10m)), d:r.map(p => cut(p.hourly.wind_direction_10m))};
      $('windRange').max = wind.t.length - 1; wH = 0;
    } catch (e) { if (!wind) { $('windTime').textContent = 'No wind data now'; $('windHere').textContent = 'Check your connection and open this screen again.'; return; } }
  }
  showWind(wH);
}
/** Bilinear between the four grid points around a place; direction through its x and y parts. */
function windAt(lat, lon, h = wH){
  const fy = (lat - G.lat0) / G.dy, fx = (lon - G.lon0) / G.dx, j = Math.floor(fy), i = Math.floor(fx);
  if (!wind || j < 0 || i < 0 || j >= G.ny - 1 || i >= G.nx - 1) return null;
  let s = 0, g = 0, u = 0, v = 0;
  for (const [dj, di] of [[0, 0], [0, 1], [1, 0], [1, 1]]) {
    const w = (dj ? fy - j : 1 - fy + j) * (di ? fx - i : 1 - fx + i), k = (j + dj) * G.nx + i + di, a = (wind.d[k][h] || 0) * Math.PI / 180;
    s += w * (wind.s[k][h] || 0); g += w * (wind.g[k][h] || 0); u -= w * Math.sin(a); v -= w * Math.cos(a);
  }
  const l = Math.hypot(u, v) || 1;
  return {s, g, u:u / l, v:v / l, d:(Math.atan2(-u, -v) * 180 / Math.PI + 360) % 360};
}
const windText = p => `<b>${bft(p.s)} Bft</b> from ${comp(p.d)}, ${Math.round(p.s)} km/h, gusts ${Math.round(p.g)} km/h`;
function showWind(h){
  wH = h; $('windRange').value = h; const t = wind.t[h];
  $('windTime').textContent = h === 0 && Math.abs(now() - t) < 5400 ? `Now, ${hm(t)}` : `${dayName(t)} ${hm(t)}`; $('windRange').setAttribute('aria-valuetext', $('windTime').textContent);
  const p = windAt(here.lat, here.lon); $('windHere').innerHTML = p ? 'At your location: ' + windText(p) : 'Your location is outside this map.';
  // Colour field: one small picture, drawn row by row in Mercator so that it lines up with the map.
  const c = document.createElement('canvas'), n = 96, la0 = G.lat0, la1 = G.lat0 + (G.ny - 1) * G.dy - 1e-6, lo1 = G.lon0 + (G.nx - 1) * G.dx - 1e-6, my = l => Math.log(Math.tan((90 + l) * Math.PI / 360)), inv = m => Math.atan(Math.exp(m)) * 360 / Math.PI - 90;
  c.width = c.height = n; const x = c.getContext('2d'), im = x.createImageData(n, n);
  for (let r = 0; r < n; r++) { const la = inv(my(la1) + (my(la0) - my(la1)) * (r + .5) / n);
    for (let q = 0; q < n; q++) { const w = windAt(la, G.lon0 + (lo1 - G.lon0) * (q + .5) / n), col = SPEED[bft(wMode === 'gust' ? w.g : w.s)], o = (r * n + q) * 4;
      im.data[o] = parseInt(col.slice(1, 3), 16); im.data[o + 1] = parseInt(col.slice(3, 5), 16); im.data[o + 2] = parseInt(col.slice(5), 16); im.data[o + 3] = 125; } }
  x.putImageData(im, 0, 0);
  const url = c.toDataURL(), b = [[la0, G.lon0], [la1, lo1]];
  if (wLayer) wLayer.setUrl(url); else wLayer = L.imageOverlay(url, b, {interactive:false}).addTo(wMap);
  startAnim();
}
function stopAnim(){ cancelAnimationFrame(wAnim); wAnim = 0; const c = $('windCanvas'); if (c) c.getContext('2d').clearRect(0, 0, c.width, c.height); }
function startAnim(){
  stopAnim(); if (!wind || $('v-wind').hidden || document.hidden) return;
  const c = $('windCanvas'), box = wMap.getContainer(), W0 = box.clientWidth, H0 = box.clientHeight, dpr = Math.min(2, devicePixelRatio || 1), x = c.getContext('2d');
  c.width = W0 * dpr; c.height = H0 * dpr; c.style.width = W0 + 'px'; c.style.height = H0 + 'px'; x.scale(dpr, dpr);
  // The wind on a coarse screen grid, so a frame needs no map projection.
  const q = 24, cols = Math.ceil(W0 / q) + 1, rows = Math.ceil(H0 / q) + 1, f = [];
  for (let r = 0; r < rows; r++) for (let k = 0; k < cols; k++) { const l = wMap.containerPointToLatLng([k * q, r * q]); f.push(windAt(l.lat, l.lng)); }
  const field = (px, py) => f[Math.round(py / q) * cols + Math.round(px / q)];
  const born = () => ({x:Math.random() * W0, y:Math.random() * H0, a:Math.random() * 70}), count = Math.min(700, Math.round(W0 * H0 / 550));
  parts = Array.from({length:count}, born);
  const speed = p => .25 + (wMode === 'gust' ? p.g : p.s) / 22;
  x.lineCap = 'round'; const ink = matchMedia('(prefers-color-scheme:dark)').matches ? 'rgba(255,255,255,.9)' : 'rgba(18,36,59,.7)';
  if (calm) { // no motion: still arrows
    x.strokeStyle = ink; x.lineWidth = 2;
    for (let py = q; py < H0; py += q * 2) for (let px = q; px < W0; px += q * 2) { const p = field(px, py); if (!p) continue; const l = 6 + speed(p) * 3, ex = px + p.u * l, ey = py - p.v * l; x.beginPath(); x.moveTo(px - p.u * l, py + p.v * l); x.lineTo(ex, ey); x.lineTo(ex - (p.u * .8 - p.v * .6) * 5, ey + (p.v * .8 + p.u * .6) * 5); x.stroke(); }
    return;
  }
  const frame = () => {
    x.globalCompositeOperation = 'destination-in'; x.fillStyle = 'rgba(0,0,0,.93)'; x.fillRect(0, 0, W0, H0);
    x.globalCompositeOperation = 'source-over'; x.strokeStyle = ink; x.lineWidth = 1.6; x.beginPath();
    for (let i = 0; i < parts.length; i++) {
      const p = parts[i], w = field(p.x, p.y);
      if (!w || ++p.a > 70 || p.x < 0 || p.y < 0 || p.x > W0 || p.y > H0) { parts[i] = {...born(), a:Math.random() * 20}; continue; }
      const v = speed(w); x.moveTo(p.x, p.y); p.x += w.u * v; p.y -= w.v * v; x.lineTo(p.x, p.y);
    }
    x.stroke(); wAnim = requestAnimationFrame(frame);
  };
  wAnim = requestAnimationFrame(frame);
}
function stopWind(){ clearInterval(wTimer); wTimer = 0; $('windPlay').innerHTML = PLAY; $('windPlay').setAttribute('aria-label', 'Play'); }
$('windPlay').onclick = () => { if (wTimer) return stopWind(); if (!wind) return; $('windPlay').innerHTML = PAUSE; $('windPlay').setAttribute('aria-label', 'Pause'); wTimer = setInterval(() => showWind((wH + 1) % wind.t.length), 1500); };
$('windRange').oninput = e => { stopWind(); if (wind) showWind(+e.target.value); };
const windMode = m => { wMode = m; $('wAvg').setAttribute('aria-pressed', m === 'avg'); $('wGust').setAttribute('aria-pressed', m === 'gust'); if (wind) showWind(wH); };
$('wAvg').onclick = () => windMode('avg'); $('wGust').onclick = () => windMode('gust');

// ---------- tabs ----------
let tab = 'today';
function show(t){
  tab = t; for (const v of ['today', 'radar', 'plume', 'wind']) $('v-' + v).hidden = v !== t;
  document.querySelectorAll('nav button').forEach(b => b.setAttribute('aria-selected', b.dataset.tab === t));
  stopRadar(); stopWind(); stopAnim(); scrollTo(0, 0);
  openTab();
}
function openTab(){
  if (!here) return;
  const f = {radar:openRadar, plume:openPlume, wind:openWind}[tab]; if (f) f().catch(e => console.error(e));
  if (tab === 'radar' && rFrames.length && !rTimer && !calm) playRadar();
}
// Android's back button: settings, then a map, then out of the app.
document.querySelectorAll('nav button').forEach(b => b.onclick = () => { const t = b.dataset.tab; if (t === tab) return; if (tab === 'today') history.pushState({tab:t}, ''); else history.replaceState(t === 'today' ? null : {tab:t}, ''); show(t); });

// ---------- refresh ----------
let busy = false, again = false, lastAll = 0;
async function refresh(force){
  if (busy) { again ||= !!force; return; } busy = true; // new settings or a tap during a refresh: once more afterwards
  try {
    const p = await locate(), moved = !here || km(p.lat, p.lon, here.lat, here.lon) > 1;
    if (moved && here && W) { W = station = radar = null; }
    here = p;
    if (moved) { P = null; pGot = 0; for (const [m, k] of [[rMap, rMark], [wMap, wMark]]) if (m) { k.setLatLng([p.lat, p.lon]); m.setView([p.lat, p.lon]); } if (wind) wind.got = 0; }
    const full = force || !W || now() - W.got > 1500;
    const jobs = [['station', loadStation], ['rain radar', loadRain], full && ['forecast', loadWeather], full && ['run and drive checks', loadChecks], ['energy weather', loadEnergy]].filter(Boolean);
    await Promise.all(jobs.map(async ([name, f]) => { try { await f(); status(name, false); } catch (e) { console.warn(name, e); if (name === 'rain radar') radar = null; status(name, true); } if (W || station) draw(); }));
    if (!W) $('rainLine').textContent = 'No weather data. Check your connection and refresh.';
    if (!W && !station) $('stationLine').textContent = 'No measurement available';
    lastAll = now(); openTab();
  } finally { busy = false; if (again) { again = false; refresh(true); } }
}
function draw(){ drawNow(); if (W) { drawRain(); drawStrip(); } if (En) drawEnergy(); }
$('refresh').onclick = () => { $('stationLine').textContent = 'Refreshing…'; refresh(true); };
setInterval(() => { if (!document.hidden) refresh(false); }, 600e3); // the station measures every 10 minutes
document.addEventListener('visibilitychange', () => { if (document.hidden) { stopAnim(); stopRadar(); stopWind(); return; } if (now() - lastAll > 300) refresh(false); else openTab(); });

// ---------- settings ----------
const DAYS = ['Mo', 'Tu', 'We', 'Th', 'Fr', 'Sa', 'Su'], DAYL = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
const NUM = ['lead', 'duration', 'rainMm', 'windBft', 'runMin', 'windDrop', 'windCap', 'feelsMin', 'feelsMax', 'coldBelow', 'overcastFrom'], PLACE = {home:'Fixed place, when the phone\'s location is off', from:'From', to:'To', runPlace:'Run place'};
let dirty = false, saving = Promise.resolve();
function save(){ dirty = true; if (N) saving = saving.then(() => N.setConfig({cfg:JSON.stringify(cfg)})).catch(e => console.error(e)); }
function fillSettings(){
  $('useGps').checked = cfg.locMode === 'gps';
  for (const k of ['commuteOn', 'runOn', 'sunBonus', 'energyOn']) $(k).checked = !!cfg[k];
  $('energyWhen').value = cfg.energyWhen; $('commuteTime').value = cfg.commuteTime; for (const k of NUM) $(k).value = cfg[k];
  for (const k of ['commuteDays', 'runDays']) $(k).innerHTML = DAYS.map((d, i) => `<button type="button" data-day="${i + 1}" aria-label="${DAYL[i]}" aria-pressed="${(cfg[k] || []).includes(i + 1)}">${d}</button>`).join('');
  document.querySelectorAll('.place').forEach(el => { const k = el.dataset.place; el.innerHTML = `<label for="p-${k}">${esc(PLACE[k])}</label><div class="in"><input id="p-${k}" type="search" autocomplete="off" enterkeyhint="search" value="${esc(cfg[k]?.name)}"><button type="button">Find</button></div><ul></ul>`; });
}
$('useGps').onchange = e => { cfg.locMode = e.target.checked ? 'gps' : 'fixed'; save(); };
for (const k of ['commuteOn', 'runOn']) $(k).onchange = e => { cfg[k] = e.target.checked; if (cfg[k]) N?.askNotifications?.(); save(); };
$('energyOn').onchange = e => { cfg.energyOn = e.target.checked; save(); };
$('energyWhen').onchange = e => { cfg.energyWhen = e.target.value; save(); };
$('sunBonus').onchange = e => { cfg.sunBonus = e.target.checked; save(); };
$('commuteTime').onchange = e => { if (e.target.value) { cfg.commuteTime = e.target.value; save(); } else e.target.value = cfg.commuteTime; };
for (const k of NUM) $(k).onchange = e => { const i = e.target, v = parseFloat(i.value); if (Number.isFinite(v)) { cfg[k] = Math.min(+i.max, Math.max(+i.min, i.step === '0.1' ? v : Math.round(v))); if (k === 'feelsMin' && cfg.feelsMax < cfg[k]) cfg.feelsMax = cfg[k]; if (k === 'feelsMax' && cfg.feelsMin > cfg[k]) cfg.feelsMin = cfg[k]; save(); } $('feelsMin').value = cfg.feelsMin; $('feelsMax').value = cfg.feelsMax; i.value = cfg[k]; };
for (const k of ['commuteDays', 'runDays']) $(k).onclick = e => { const b = e.target.closest('[data-day]'); if (!b) return; const d = +b.dataset.day, s = new Set(cfg[k]); s.has(d) ? s.delete(d) : s.add(d); cfg[k] = [...s].sort(); b.setAttribute('aria-pressed', s.has(d)); save(); };
async function findPlace(el){
  const inp = el.querySelector('input'), ul = el.querySelector('ul'), q = inp.value.trim(); if (q.length < 2) return;
  ul.innerHTML = '<li class="small mute">Searching…</li>';
  try {
    const r = (await get('https://geocoding-api.open-meteo.com/v1/search?count=6&language=nl&name=' + encodeURIComponent(q))).results || [];
    r.sort((a, b) => (b.country_code === 'NL') - (a.country_code === 'NL'));
    ul.innerHTML = r.length ? '' : '<li class="small mute">Nothing found. Try the name of a town.</li>';
    for (const p of r.slice(0, 5)) { const li = document.createElement('li'), b = document.createElement('button'); b.type = 'button'; b.textContent = [p.name, p.admin2 || p.admin1, p.country_code].filter(Boolean).join(', ');
      b.onclick = () => { cfg[el.dataset.place] = {name:p.name, lat:+p.latitude.toFixed(3), lon:+p.longitude.toFixed(3)}; inp.value = p.name; ul.innerHTML = ''; save(); }; li.append(b); ul.append(li); }
  } catch (e) { ul.innerHTML = '<li class="small mute">Could not search. Check your connection.</li>'; }
}
document.querySelectorAll('.place').forEach(el => {
  el.addEventListener('click', e => { if (e.target.closest('.in button')) findPlace(el); });
  el.addEventListener('keydown', e => { if (e.key === 'Enter' && e.target.matches('input')) { e.preventDefault(); findPlace(el); } });
});
document.querySelectorAll('[data-test]').forEach(b => b.onclick = async () => {
  const k = b.dataset.test, m = $(k + 'Msg'); m.textContent = 'Sending…';
  try { await N?.askNotifications?.(); await saving; await N.test({kind:k}); m.textContent = 'Sent. Check your notifications.'; } catch (e) { m.textContent = 'Not sent: ' + (e.message || e); }
});
$('permBtn').onclick = async () => { await N?.askNotifications?.(); $('permMsg').hidden = true; };
// Enter in a field must not close the page; only Done does.
$('setForm').addEventListener('keydown', e => { if (e.key === 'Enter' && e.target.matches('input')) { e.preventDefault(); e.target.blur(); } });
$('setForm').noValidate = true;
$('gear').onclick = () => { fillSettings(); dirty = false; history.pushState({dlg:1}, ''); $('setDlg').showModal(); $('setDlg').scrollTop = 0; };
$('setDlg').addEventListener('close', async () => { if (history.state?.dlg) history.back(); if (dirty) { await saving; refresh(true); } });
addEventListener('popstate', () => { if ($('setDlg').open) return $('setDlg').close(); if ((history.state?.tab || 'today') !== tab) show(history.state?.tab || 'today'); });

// ---------- update check (same approach as the other apps in this repo) ----------
const BUILD = parseInt('__BUILD__', 10) || 0; // filled in by the Android build
async function checkUpdate(manual){
  const out = $('updResult');
  if (!BUILD) { if (manual) out.textContent = 'Update check works in the Android app.'; return; }
  if (manual) out.textContent = 'Checking…';
  try {
    // All luchtig-N tags in one call (a releases page can fill up with the other apps' builds).
    const j = await get('https://api.github.com/repos/zonnestralen/trailmap/git/matching-refs/tags/luchtig-');
    const n = Math.max(0, ...j.map(r => /^refs\/tags\/luchtig-(\d+)$/.exec(r.ref || '')).filter(Boolean).map(m => +m[1]));
    if (n > BUILD) {
      const url = `https://github.com/zonnestralen/trailmap/releases/download/luchtig-${n}/Luchtig.apk`;
      const html = `Build ${n} is available (you have ${BUILD}). <a href="${url}" target="_blank" rel="noopener">Download Luchtig.apk</a>`;
      out.innerHTML = html; $('upd').innerHTML = html; $('upd').hidden = false;
      if (!manual) updPopup({title:'Update available', text:`Luchtig build ${n} is ready (you have ${BUILD}).`, url, install:'Install', later:'Later'});
    } else if (manual) out.textContent = `You're on the latest build (${BUILD}).`;
  } catch (e) { if (manual) out.textContent = 'Could not reach GitHub. Try again later.'; }
}
$('updCheck').addEventListener('click', e => { e.preventDefault(); checkUpdate(true); });

// ---------- update pop-up on open (same snippet in every app of this repo) ----------
// Checks silently each time the app opens or comes back to the front (at most every 30 min);
// shows a pop-up once per app session when a newer build is on GitHub.
let updPopShown = false, updLastAuto = 0;
function updPopup(o){ // o: {title, text, url, install, later}
  if (updPopShown || document.getElementById('updPop')) return;
  updPopShown = true;
  const d = document.createElement('div'); d.id = 'updPop';
  d.style.cssText = 'position:fixed;inset:0;z-index:2147483000;background:rgba(0,0,0,.55);display:flex;align-items:center;justify-content:center;padding:24px';
  d.innerHTML = '<div style="background:#13233a;color:#eaf1fa;border-radius:14px;padding:18px 18px 14px;max-width:340px;width:100%;font:15px/1.45 system-ui,-apple-system,sans-serif;box-shadow:0 10px 34px rgba(0,0,0,.5)">'
    + '<div data-t style="font-weight:700;font-size:17px;margin-bottom:6px"></div><div data-x style="color:#9db0c8"></div>'
    + '<div style="display:flex;gap:10px;justify-content:flex-end;margin-top:18px">'
    + '<button data-l type="button" style="background:none;border:1px solid #233853;color:#eaf1fa;border-radius:9px;padding:9px 16px;font:inherit"></button>'
    + '<a data-i target="_blank" rel="noopener" style="background:#2370cd;color:#fff;border-radius:9px;padding:9px 18px;font:inherit;font-weight:700;text-decoration:none"></a></div></div>';
  d.querySelector('[data-t]').textContent = o.title; d.querySelector('[data-x]').textContent = o.text;
  d.querySelector('[data-l]').textContent = o.later; const a = d.querySelector('[data-i]'); a.textContent = o.install; a.href = o.url;
  const close = () => d.remove();
  d.querySelector('[data-l]').onclick = close; a.addEventListener('click', () => setTimeout(close, 300));
  d.addEventListener('click', e => { if (e.target === d) close(); });
  document.body.appendChild(d);
}
function updAuto(){ if (!BUILD || updPopShown || Date.now() - updLastAuto < 30 * 60e3) return; updLastAuto = Date.now(); checkUpdate(false); }
document.addEventListener('visibilitychange', () => { if (!document.hidden) updAuto(); });
setTimeout(updAuto, 3000);

// ---------- start ----------
(async () => {
  history.replaceState(null, ''); show('today');
  await loadConfig();
  // Show the last known weather at once, then refresh it.
  const c = store.get('w', null);
  if (c && now() - c.W.got < 6 * 3600) { here = c.here; W = c.W; station = store.get('station', null); draw(); }
  await refresh(true);
  if (N && (cfg.commuteOn || cfg.runOn) && !store.get('asked', false)) { store.set('asked', true); N.askNotifications?.(); }
})();
}
