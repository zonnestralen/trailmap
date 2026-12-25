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
const hm = fmt({hour:'2-digit', minute:'2-digit', hourCycle:'h23'}), wd = fmt({weekday:'short'}), wdl = fmt({weekday:'long'}), dnum = fmt({day:'numeric'}), dmon = fmt({day:'numeric', month:'long'}), dshort = fmt({day:'numeric', month:'short'});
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
  if (h) $('nowIcon').innerHTML = icon(code, day);
  const s = station && t - station.at < 5400 ? station : null; // older than an hour and a half is not "now"
  const temp = s ? s.temperature : h ? at(h.temperature_2m, t) : null;
  $('temp').textContent = ok(temp) ? (s ? temp.toFixed(1).replace('-', '−') : Math.round(temp)) + '°' : '–';
  const feels = s && ok(s.feeltemperature) ? s.feeltemperature : h ? at(h.apparent_temperature, t) : null;
  $('nowText').innerHTML = h ? SKY(code) : '';
  const f = (a, b) => `<div>${b}<b>${a}</b></div>`, felt = ok(feels) ? f(deg(feels), 'Feels like') : '';
  if (s) {
    const w = ok(s.windspeed) ? s.windspeed * 3.6 : null, g = ok(s.windgusts) ? s.windgusts * 3.6 : null;
    $('facts').innerHTML = felt + f(ok(w) ? bft(w) + ' Bft' : '–', 'Wind ' + esc(ok(s.winddirectiondegrees) ? comp(s.winddirectiondegrees) : '')) + f(ok(g) ? Math.round(g) + ' km/h' : '–', 'Gusts') + f(ok(s.rainFallLastHour) ? (+s.rainFallLastHour).toFixed(1) + ' mm' : '–', 'Rain last hour');
    $('stationLine').textContent = `Measured ${hm(s.at)} at KNMI ${String(s.stationname || 'station').replace(/^Meetstation\s+/i, '')}, ${Math.round(s.km)} km away`;
  } else if (h) {
    $('facts').innerHTML = felt + f(bft(at(h.wind_speed_10m, t)) + ' Bft', 'Wind ' + comp(at(h.wind_direction_10m, t))) + f(Math.round(at(h.wind_gusts_10m, t)) + ' km/h', 'Gusts') + f((at(h.precipitation, t) || 0).toFixed(1) + ' mm', 'Rain this hour');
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
  b.forEach((x, i) => { if (x.v >= .1) { const hh = Math.max(3, base - y(x.v)), r = Math.min(3, hh); s += `<path d="M${i * bw + 1} ${base}v${-(hh - r)}q0 ${-r} ${r} ${-r}h${bw - 2 - 2 * r}q${r} 0 ${r} ${r}v${hh - r}z" fill="${x.src === 'radar' ? 'var(--acc)' : 'var(--rain2)'}"/>`; } });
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
    if (r >= .1) { const rh = Math.max(3, r / rmax * (ROW.rain1 - ROW.rain0)); s += `<rect x="${cx - 9}" y="${ROW.rain1 - rh}" width="18" height="${rh}" rx="3" fill="var(--acc)"/><text class="ink" x="${cx}" y="${ROW.mm}" text-anchor="middle" font-size="12">${r.toFixed(1)}</text>`; }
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
const tone = n => n >= 6 ? 'var(--good)' : n >= 4 ? 'var(--warn)' : 'var(--bad)', runText = r => r.line.replace(/^\d+\/10: /, '').replace(/^./, c => c.toUpperCase());
/** One morning ahead: the score and four facts, and the reasons behind a tap. */
function morning(r, open){
  const fact = (v, name) => `<div><b>${esc(v)}</b>${name}</div>`;
  const day = `<div class="day"><b>${esc(dayName(r.at))}</b><span class="small mute">${esc(dshort(r.at))}</span>${r.best ? '<span class="tag best">Best</span>' : ''}${r.mayChange ? '<span class="tag">may change</span>' : ''}</div>`;
  if (r.error) return `<div class="morn"><div class="score"><div class="num" style="font-size:38px;width:44px">–</div><div>${day}<div class="small mute">${esc(r.error)}</div></div></div></div>`;
  return `<details class="morn" data-day="${dkey(r.at)}"${open ? ' open' : ''}><summary><div class="num" style="color:${tone(r.score)}" aria-label="${r.score} out of 10">${r.score}</div>${day}`
    + `<div class="facts">${fact(deg(r.feels), 'feels like')}${r.rain >= .05 ? fact(mm(r.rain), 'rain') : fact('Dry', 'rain')}${fact(r.bft + ' Bft', 'wind')}${fact(ok(r.sunChance) ? r.sunChance + '%' : '–', 'sunrise')}</div>`
    + `<svg class="turn" viewBox="0 0 24 24" aria-hidden="true"><path d="M6 9l6 6 6-6"/></svg></summary>`
    + `<div class="why">${esc(runText(r))}${r.sun ? `<div>${SUNRISE}${esc(r.sun)}</div>` : ''}<ul>${r.why.length ? r.why.map(w => `<li>${esc(w.text)}</li>`).join('') : '<li>Nothing counts against it.</li>'}${r.mayChange ? '<li>This is still days away, so the forecast may change.</li>' : ''}</ul></div></details>`;
}
function drawChecks(){
  if (!C) return;
  const card = (r, name) => r.error ? `<div class="score"><div class="num">–</div><div><b>${esc(name)}</b><div class="small mute">${esc(r.error)}</div></div></div>`
    : `<div class="score"><div class="num" style="color:${tone(r.score)}">${r.score}<small>of 10</small></div><div style="flex:1"><b>${esc(name)}</b><div>${esc(runText(r))}</div>`
      + (r.sun ? `<div style="font-size:15px">${SUNRISE}${esc(r.sun)}</div>` : '')
      + (r.why.length ? `<div class="small mute">${r.why.map(w => esc(w.text)).join(' · ')}</div>` : '') + '</div></div>';
  const ahead = C.mornings || [], listed = C.sunrise && ahead.some(m => m.at === C.sunrise.at); // the next sunrise only gets its own row while it is today's
  const runs = [C.now && [C.now, 'Now'], C.sunrise && !listed && [C.sunrise, `${dayName(C.sunrise.at)} at sunrise`]].filter(Boolean);
  const open = [...document.querySelectorAll('.morn[open]')].map(d => d.dataset.day); // a refresh leaves the reasons open
  $('runPlaceName').textContent = cfg.runPlace?.name || '';
  $('runBody').className = runs.length ? '' : 'mute';
  $('runBody').innerHTML = runs.map(r => card(...r)).join('') + (ahead.length ? '<h3 class="ahead">Mornings ahead, at sunrise</h3>' + ahead.map(m => morning(m, open.includes(dkey(m.at)))).join('') : '') || 'Could not get the weather for your run place.';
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
      g += `<g opacity="${on ? 1 : .35}"><path d="M${x0} ${base}v${-(h - 3)}q0 -3 3 -3h${bw - 6}q3 0 3 3v${h - 3}z" fill="var(${kind === 'day' ? '--sun' : '--acc'})"/><text class="ink" x="${x0 + bw / 2}" y="${y(s.score) - 4}" text-anchor="middle" font-size="12"${s === best ? ' font-weight="700"' : ''}>${s.score}</text></g>`;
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
  const link = 'It is not on this phone yet. <a href="https://github.com/zonnestralen/trailmap/releases/download/charge/ChargePlanner.apk" target="_blank" rel="noopener" style="color:var(--acc)">Download it</a>';
  try { if (!(await N.openCharge()).opened) $('chargeMsg').innerHTML = link; } catch (e) { $('chargeMsg').innerHTML = link; }
};

$('yearsBtn').onclick = async () => {
  const link = 'Weerjaren is not on this phone yet. <a href="https://github.com/zonnestralen/trailmap/releases/download/weerjaren/Weerjaren.apk" target="_blank" rel="noopener" style="color:var(--acc)">Download it</a>';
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
// One graph with four views. The tiles above it are the switch and show the chosen day in every view.
const VIEW = {temp:'Temperature', rain:'Rain', sun:'Sunshine', wind:'Wind'};
let P = null, pGot = 0, pDay = '', pView = store.get('plumeView', 'temp'), pGust = false, pShown = [];
if (!VIEW[pView]) pView = 'temp';
async function openPlume(){
  if (P && now() - pGot < 3600) { drawPlume(); return; } // the wind limit may have changed in Settings
  const c = store.get('plume', null);
  if (!P && c && c.v === 2 && c.lat === here.lat && c.lon === here.lon && now() - c.got < 43200) { P = c; pGot = c.got; drawPlume(); if (now() - pGot < 3600) return; }
  const u = `https://ensemble-api.open-meteo.com/v1/ensemble?latitude=${here.lat}&longitude=${here.lon}&hourly=temperature_2m,precipitation,sunshine_duration,wind_speed_10m,wind_gusts_10m,wind_direction_10m&models=ecmwf_ifs025_ensemble&timeformat=unixtime&timezone=Europe%2FAmsterdam&forecast_days=15`;
  try {
    const h = (await get(u)).hourly;
    const mem = v => Object.keys(h).filter(k => k === v || k.startsWith(v + '_member')).map(k => h[k]);
    const T = mem('temperature_2m'), R = mem('precipitation'), Su = mem('sunshine_duration'), V = mem('wind_speed_10m'), G3 = mem('wind_gusts_10m'), Di = mem('wind_direction_10m');
    const days = []; // the value at T is about the hour before T, so 00:00 belongs to the day before
    h.time.forEach((t, i) => { const k = dkey(t - 1); let d = days.find(x => x.k === k); if (!d) days.push(d = {k, t:t - 3600, i:[]}); d.i.push(i); });
    const full = (M, d) => M.filter(m => ok(m[d.i[d.i.length - 1]])), use = days.filter(d => d.i.length >= 20 && d.k >= dkey(now()) && full(T, d).length > 10).slice(0, 14);
    if (use.length < 2) throw new Error('empty');
    // One point per 3 hours is all a phone screen can show. Wind: the strongest of the 3 hours up to each point.
    const end = use[use.length - 1].t + 90000, keep = h.time.map((t, i) => i).filter(i => h.time[i] >= use[0].t && h.time[i] <= end && h.time[i] % 10800 === 0 && T.filter(m => ok(m[i])).length > 10);
    const r1 = v => Math.round(v * 10) / 10, top = (m, I, f = Math.max) => { const v = I.map(i => m[i]).filter(ok); return v.length ? r1(f(...v)) : null; }, three = M => M.map(m => keep.map(i => top(m, [i - 2, i - 1, i])));
    const sum = (M, d) => full(M, d).map(m => Math.round(d.i.reduce((s, i) => s + (m[i] || 0), 0) * 100) / 100);
    P = {v:2, lat:here.lat, lon:here.lon, got:now(), t:keep.map(i => h.time[i]), T:T.map(m => keep.map(i => ok(m[i]) ? r1(m[i]) : null)), V:three(V), G:three(G3),
      D:use.map(d => { // wind of today: only the hours still to come
        const I = d.i.filter(i => h.time[i] > now() - 1800), of = (M, J, f) => M.map(m => top(m, J, f)).filter(ok);
        return {k:d.k, t:d.t, hi:of(T, d.i), lo:of(T, d.i, Math.min), rain:sum(R, d), sun:sum(Su, d).map(s => Math.round(s / 36) / 100), v:of(V, I), g:of(G3, I), dir:Plume.agreed(Di.map((m, k) => Plume.mean(I.map(i => m[i]), I.map(i => V[k]?.[i]))))};
      })};
    pGot = P.got; store.set('plume', P); drawPlume();
  } catch (e) { if (pGot) $('plumeLine').textContent = `Could not refresh. This is from ${hm(pGot)}.`; else { P = null; $('plumeCard').hidden = true; $('plumeLine').textContent = 'Could not load the 14 day forecast. Open this screen again to retry.'; } }
}
const span = (a, b, u = '') => a === b ? `${a}${u}` : `${a} to ${b}${u}`, minus = v => String(v).replace('-', '−'), ENOUGH = 10;
const gridLine = (v, y, L0, w) => `<line x1="${L0}" x2="${w}" y1="${y}" y2="${y}" stroke="${v ? 'var(--hair)' : 'var(--mute)'}"/><text x="${L0 - 5}" y="${y + 4}" text-anchor="end" font-size="11">${minus(v)}</text>`;
/** Band of 8 in 10 runs, a thin line per run and a thick middle line. S = [{x, lo, mid, hi}], runs = lists of values along S. */
function plumeLines(S, runs, y, color, band){
  const p = f => S.map(s => s.x.toFixed(1) + ' ' + y(f(s)).toFixed(1));
  return `<path d="M${p(s => s.hi).join('L')}L${p(s => s.lo).reverse().join('L')}Z" fill="${band}"/>`
    + runs.map(m => `<path d="${S.map((s, i) => ok(m[i]) ? (i && ok(m[i - 1]) ? 'L' : 'M') + s.x.toFixed(1) + ' ' + y(m[i]).toFixed(1) : '').join('')}" fill="none" stroke="var(--mute)" stroke-width=".6" opacity=".35"/>`).join('')
    + `<path d="M${p(s => s.mid).join('L')}" fill="none" stroke="${color}" stroke-width="2.500" stroke-linejoin="round"/>`;
}
const windLimit = () => pGust ? Plume.HEAVY : cfg.windBft || 6;
/** Everything the tiles and the line above the graph say about one day; a view without data is null. */
function dayFacts(d){
  const has = l => l.length > ENOUGH, l = d[pGust ? 'g' : 'v'], five = v => Math.round(v / 5) * 5, m = v => v < .1 ? '0' : v < 9.95 ? v.toFixed(1) : String(Math.round(v));
  return {
    temp:has(d.hi) ? {hi:Plume.range(d.hi), lo:Plume.range(d.lo)} : null,
    rain:has(d.rain) ? {...Plume.rain(d.rain), m} : null,
    sun:has(d.sun) ? Plume.sun(d.sun, Plume.daylight(P.lat, d.t + 43200)) : null,
    wind:has(d.v) ? {avg:Plume.wind(d.v, 0), now:has(l) ? {...Plume.wind(l, pGust ? Plume.HEAVY : Plume.LIMITS[windLimit() - 1]), n:pGust ? five : bft} : null, dir:ok(d.dir) ? comp(d.dir) : ''} : null
  };
}
function tile(k, f){
  const r = Math.round;
  if (!f) return ['–', 'no data'];
  if (k === 'temp') return [minus(r(f.hi.mid)) + '°', `low ${minus(r(f.lo.mid))}°`];
  if (k === 'rain') return [f.wet + '%', f.hi < .1 ? 'dry' : `${f.m(f.mid)} mm`];
  if (k === 'sun') return [`${r(f.mid)} h`, `of ${r(f.max)}`];
  return [span(bft(f.avg.lo), bft(f.avg.hi)), 'Bft' + (f.dir ? ' ' + f.dir : '')];
}
function sentence(k, f){
  const r = Math.round, t = x => span(minus(r(x.lo)), minus(r(x.hi)), '°');
  if (!f) return 'The model has no data for this day.';
  if (k === 'temp') return `Highest likely ${t(f.hi)}, lowest ${t(f.lo)}`;
  if (k === 'rain') return f.hi < .1 ? 'Dry in nearly all runs' : `Likely ${span(f.m(f.lo), f.m(f.hi), ' mm')}, ${f.wet}% chance of 1 mm or more`;
  if (k === 'sun') return `Likely ${span(r(f.lo), r(f.hi))} of ${f.max.toFixed(1)} h, ${f.sunny}% chance of a sunny day`;
  if (!f.now) return 'The model has no gusts for this day.';
  return `Strongest ${span(f.now.n(f.now.lo), f.now.n(f.now.hi))} ${pGust ? 'km/h' : 'Bft'}, ${f.now.strong}% chance of ${windLimit()} or more`;
}
const LEGEND = (c, band, name = 'Middle', line = true) => `<span><i style="background:${c};height:3px;vertical-align:3px"></i>${name}</span><span><i style="background:${band}"></i>8 in 10 runs</span>` + (line ? '<span><i style="background:var(--mute);opacity:.6;height:1px;vertical-align:4px"></i>Each run</span>' : '');
const wide = s => `<span style="grid-column:1/-1">${s}</span>`;
function drawPlume(){
  const D = pShown = P.D.filter(d => d.k >= dkey(now())); // the saved forecast may be from yesterday evening
  if (D.length < 2) { $('plumeCard').hidden = true; return; }
  $('plumeCard').hidden = false;
  if (!D.some(d => d.k === pDay)) pDay = D[+hm(now()).slice(0, 2) >= 18 ? 1 : 0].k; // in the evening, tomorrow matters most
  const F = D.map(dayFacts), have = k => F.some(f => f[k]);
  if (!have(pView)) pView = 'temp';
  // Days are equally wide in every view, so a day stays in its place when you switch.
  const w = 340, L0 = 26, top = 20, base = 206, H = base + (pView === 'wind' ? 56 : 36), n = D.length, bw = (w - L0) / n, mid = i => L0 + (i + .5) * bw, x = t => L0 + (t - D[0].t) / 86400 * bw;
  const idx = P.t.map((t, i) => i).filter(i => P.t[i] >= D[0].t && P.t[i] <= D[0].t + n * 86400 + 3600);
  const along = (M, val = v => v) => idx.map(i => { const s = M.map(m => m[i]).filter(ok).sort((a, b) => a - b); return s.length > ENOUGH ? {i, x:Math.min(w, x(P.t[i])), lo:val(quant(s, .1)), mid:val(quant(s, .5)), hi:val(quant(s, .9)), a:val(s[0]), b:val(s[s.length - 1])} : null; }).filter(Boolean);
  let g = '', y, legend, head = VIEW[pView];
  const grid = (lo, hi, st) => { y = v => base - (v - lo) / (hi - lo) * (base - top); for (let v = lo; v <= hi; v += st) g += gridLine(v, y(v), L0, w); };
  const dash = d => `<path d="${d}" fill="none" stroke="var(--ink)" stroke-width="1.500" stroke-dasharray="5 4"/>`;
  if (pView === 'temp') {
    const S = along(P.T); head += ', °C';
    grid(Math.floor(Math.min(...S.map(s => s.a)) / 5) * 5, Math.ceil(Math.max(...S.map(s => s.b)) / 5) * 5, 5);
    g += plumeLines(S, P.T.map(m => S.map(s => m[s.i])), y, 'var(--warm)', 'var(--band)'); legend = LEGEND('var(--warm)', 'var(--band)');
  } else if (pView === 'rain') {
    const hi = Math.max(5, Math.ceil(Math.max(...F.map(f => f.rain ? f.rain.hi : 0)) / 5) * 5); head += ' per day, mm';
    grid(0, hi, hi <= 10 ? 5 : hi <= 30 ? 10 : 20);
    F.forEach((f, i) => { const r = f.rain; if (!r) return;
      if (r.hi >= .1) g += `<rect x="${mid(i) - 7}" y="${y(r.hi)}" width="14" height="${y(r.lo) - y(r.hi)}" rx="3" fill="var(--rain2)"/>`;
      g += `<rect x="${mid(i) - 8}" y="${y(r.mid) - 1.5}" width="16" height="3" rx="1.500" fill="var(--acc)"/>`; });
    legend = LEGEND('var(--acc)', 'var(--rain2)', 'Middle', false);
  } else if (pView === 'sun') {
    const I = F.map((f, i) => i).filter(i => F[i].sun), S = I.map(i => ({x:mid(i), ...F[i].sun})), hi = Math.ceil(Math.max(...S.map(s => s.max)) / 2) * 2, best = Plume.sunniest(S); head += ' per day, hours';
    grid(0, hi, hi > 10 ? 4 : 2);
    // Runs that are missing on some day would shift along: draw them only when every day has them all.
    const c = Math.min(...I.map(i => D[i].sun.length)), same = I.every(i => D[i].sun.length === c);
    g += plumeLines(S, same ? [...Array(c).keys()].map(k => I.map((i, q) => Math.min(D[i].sun[k], S[q].max))) : [], y, 'var(--sun)', 'var(--sunband)');
    g += dash('M' + S.map(s => s.x.toFixed(1) + ' ' + y(s.max).toFixed(1)).join('L'));
    if (best >= 0) g += `<circle cx="${S[best].x}" cy="${y(S[best].mid)}" r="5" fill="var(--sun)" stroke="var(--card)" stroke-width="2"/><text class="ink" x="${Math.min(w - 26, Math.max(L0 + 24, S[best].x))}" y="11" text-anchor="middle" font-size="12" font-weight="700">sunniest</text>`;
    legend = LEGEND('var(--sun)', 'var(--sunband)') + wide('<i class="dash"></i>Longest possible, from sunrise to sunset');
  } else {
    // Bft lines sit where that force begins.
    const limit = windLimit(), val = pGust ? v => v : Plume.force, M = pGust ? P.G : P.V, S = along(M, val), st = pGust ? 25 : 2; head = pGust ? 'Gusts, km/h' : 'Wind, Bft';
    grid(0, Math.min(pGust ? 999 : 12, Math.ceil(Math.max(limit + (pGust ? 5 : .5), ...S.map(s => s.b)) / st) * st), st);
    if (S.length > 1) g += plumeLines(S, M.map(m => S.map(s => ok(m[s.i]) ? val(m[s.i]) : null)), y, 'var(--acc)', 'var(--rainband)');
    g += dash(`M${L0} ${y(limit)}H${w}`);
    D.forEach((d, i) => { if (ok(d.dir)) g += `<path transform="translate(${mid(i).toFixed(1)} ${base + 46}) rotate(${d.dir + 180})" d="M0-8L5 6 0 3-5 6z" fill="var(--ink)"/>`; });
    legend = LEGEND('var(--acc)', 'var(--rainband)') + wide(`<i class="dash"></i>${pGust ? `${limit} km/h, heavy gusts` : `${limit} Bft, your limit for the drive home`}`) + (D.some(d => ok(d.dir)) ? wide('Arrows show where the wind blows to, on days when the runs agree.') : '');
  }
  if (pView === 'temp' || pView === 'wind') { const t = now(); if (t > D[0].t && t < D[0].t + 86400) g += `<line x1="${x(t)}" x2="${x(t)}" y1="${top}" y2="${base}" stroke="var(--mute)" stroke-width="1"/><text x="${Math.max(L0 + 10, x(t))}" y="${top - 6}" text-anchor="middle" font-size="11">now</text>`; }
  D.forEach((d, i) => { const t = d.t + 43200, we = /^S/.test(wd(t)); g += `<text class="${we ? 'ink' : ''}" x="${mid(i)}" y="${base + 15}" text-anchor="middle" font-size="11">${wd(t).slice(0, 2)}</text><text class="${we ? 'ink' : ''}" x="${mid(i)}" y="${base + 29}" text-anchor="middle" font-size="11">${dnum(t)}</text>`; });
  $('plumeHead').textContent = head; $('plumeLegend').innerHTML = legend; $('plumeSeg').hidden = pView !== 'wind';
  $('pAvg').setAttribute('aria-pressed', !pGust); $('pGust').setAttribute('aria-pressed', pGust);
  $('plumeChart').innerHTML = `<svg viewBox="0 0 ${w} ${H}" role="img" aria-label="${esc(head)}, 14 days">${g}<rect id="pCur" y="${top - 2}" width="${bw}" height="${H - top + 2}" rx="5" fill="var(--ink)" opacity=".09"/></svg>`;
  scrub($('plumeChart'), f => { pDay = D[Math.min(n - 1, Math.max(0, Math.floor((f * w - L0) / bw)))].k; pick(); });
  const pick = drawPlume.pick = () => {
    const i = D.findIndex(d => d.k === pDay), f = F[i], t = D[i].t + 43200;
    $('pCur').setAttribute('x', L0 + i * bw); $('dayPrev').disabled = i === 0; $('dayNext').disabled = i === n - 1;
    $('dayName').textContent = `${dayName(t)}${dayName(t) === wdl(t) ? '' : ', ' + wd(t)} ${dmon(t)}`;
    for (const k in VIEW) { const b = $('pv-' + k), [a, c] = tile(k, f[k]); b.querySelector('b').textContent = a; b.lastElementChild.textContent = c; b.disabled = !have(k); b.setAttribute('aria-pressed', k === pView); }
    $('plumeRead').textContent = sentence(pView, f[pView]);
  };
  pick();

  // How far ahead can you trust it: the first day on which 8 in 10 runs are more than 6 degrees apart.
  const apart = along(P.T), day = (s, i) => s.x > L0 + i * bw && s.x <= L0 + (i + 1) * bw, spread = D.map((d, i) => { const s = apart.filter(q => day(q, i)); return s.length ? s.reduce((a, q) => a + q.hi - q.lo, 0) / s.length : 0; });
  const k = spread.findIndex(v => v > 6), last = Math.max(...apart.slice(-8).map(s => s.hi)) - Math.min(...apart.slice(-8).map(s => s.lo));
  $('plumeLine').textContent = k < 0 ? 'Fairly certain temperatures for the whole period.' : k === 0 ? 'Uncertain from today on.' : `Fairly certain until ${wdl(D[k - 1].t + 43200)} ${dnum(D[k - 1].t + 43200)}. After that the runs drift up to ${Math.round(last)}° apart.`;
}
$('plumeViews').innerHTML = Object.entries({temp:'--warm', rain:'--acc', sun:'--sun', wind:'--acc'}).map(([k, c]) => `<button type="button" id="pv-${k}" style="--c:var(${c})"><span>${{temp:'Temp', rain:'Rain', sun:'Sun', wind:'Wind'}[k]}</span><b></b><span></span></button>`).join('');
for (const k in VIEW) $('pv-' + k).onclick = () => { pView = k; store.set('plumeView', k); if (P) drawPlume(); };
for (const [id, by] of [['dayPrev', -1], ['dayNext', 1]]) $(id).onclick = () => { const d = pShown[pShown.findIndex(d => d.k === pDay) + by]; if (d) { pDay = d.k; drawPlume.pick(); } };
$('pAvg').onclick = () => { pGust = false; drawPlume(); }; $('pGust').onclick = () => { pGust = true; drawPlume(); };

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
  x.lineCap = 'round'; const ink = Look.isDark() ? 'rgba(255,255,255,.9)' : 'rgba(18,36,59,.7)';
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
    if (here.gps) N?.seen?.({lat:here.lat, lon:here.lon})?.catch?.(() => {}); // for the widget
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
addEventListener('lookchange', () => { if (wMap && !$('v-wind').hidden) startAnim(); });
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
$('widgetBtn').onclick = async () => {
  let asked = false; try { asked = (await N.addWidget()).asked; } catch (e) { /* explain it below */ }
  $('widgetMsg').textContent = asked ? 'Confirm it in the window of your phone.' : 'Hold an empty spot on your home screen, choose Widgets, and pick Luchtig.';
};
$('permBtn').onclick = async () => { await N?.askNotifications?.(); $('permMsg').hidden = true; };
// Enter in a field must not close the page; only Done does.
$('setForm').addEventListener('keydown', e => { if (e.key === 'Enter' && e.target.matches('input')) { e.preventDefault(); e.target.blur(); } });
$('setForm').noValidate = true;
$('gear').onclick = () => { fillSettings(); drawUpdate(); dirty = false; history.pushState({...history.state, dlg:'set'}, ''); $('setDlg').showModal(); $('setDlg').scrollTop = 0; };
$('setDlg').addEventListener('close', async () => { if (history.state?.dlg) history.back(); if (dirty) { await saving; refresh(true); } });
addEventListener('popstate', () => { for (const d of ['setDlg', 'updDlg']) if ($(d).open) return $(d).close(); if ((history.state?.tab || 'today') !== tab) show(history.state?.tab || 'today'); });

// ---------- updates (the same layout and steps as Dansrooster) ----------
// Looks for a newer build at every start and every return to the app. A newer build gives a pop-up at each start,
// and a bar at the top that stays until it is installed.
const BUILD = parseInt('__BUILD__', 10) || 0; // filled in by the Android build
const API = 'https://api.github.com/repos/zonnestralen/trailmap/', saw = store.get('upd', {});
const upd = {newest:saw.newest || 0, text:saw.text || '', checked:saw.checked || 0, busy:false, failed:'', sent:false, popped:false, tried:0};
const newer = () => BUILD > 0 && upd.newest > BUILD;
function ago(){
  const m = Math.floor((now() - upd.checked) / 60);
  return !upd.checked ? 'not checked yet' : m < 1 ? 'checked just now' : m < 60 ? `checked ${m} min ago` : `checked ${wdl(upd.checked)} ${hm(upd.checked)}`;
}
function drawUpdate(){
  const how = 'Your browser is downloading Luchtig.apk. Open that file, then tap Update.', have = `You have build ${BUILD}.`;
  $('upd').hidden = !newer(); $('updBarText').textContent = upd.sent ? how : upd.failed ? upd.failed : `Build ${upd.newest} is ready`; $('updBarGo').textContent = upd.sent ? 'Again' : 'Update now';
  $('updBtn').disabled = upd.busy || !BUILD; $('updBtn').textContent = newer() ? (upd.sent ? 'Download again' : `Update now to build ${upd.newest}`) : upd.busy ? 'Checking…' : 'Check for updates';
  $('updState').textContent = !BUILD ? 'Updates work in the Android app.' : upd.sent && newer() ? how : upd.failed ? `${upd.failed} ${have}` : newer() || upd.busy ? have : `Up to date with build ${BUILD}, ${ago()}.`;
  $('updTitle').textContent = `Luchtig build ${upd.newest} is ready`; $('updHave').textContent = upd.sent ? how : upd.failed ? `${upd.failed} ${have}` : have;
  $('updGo').textContent = upd.sent ? 'Download again' : 'Update now'; $('updLater').textContent = upd.sent ? 'Close' : 'Later';
  const l = upd.text.split('\n').filter(x => x.startsWith('- ')); $('updNew').hidden = !l.length || upd.sent;
  $('updList').replaceChildren(...l.map(x => Object.assign(document.createElement('li'), {textContent:x.slice(2)})));
}
/** Once per start, and never on top of something that is open. */
function popUpdate(){
  if (!newer() || upd.popped || document.hidden || document.querySelector('dialog[open]')) return;
  upd.popped = true; history.pushState({...history.state, dlg:'upd'}, ''); $('updDlg').showModal();
}
async function checkUpdate(){
  if (upd.busy || !BUILD) return;
  upd.busy = true; upd.failed = ''; upd.tried = now(); drawUpdate();
  try {
    // All luchtig-N tags in one call (a releases page can fill up with the other apps' builds).
    const n = Math.max(0, ...(await get(API + 'git/matching-refs/tags/luchtig-')).map(r => +(/^refs\/tags\/luchtig-(\d+)$/.exec(r.ref || '')?.[1] || 0)));
    if (!n) throw new Error('GitHub shows no builds');
    if (n > BUILD && (n !== upd.newest || !upd.text)) { // only offer it once the file is really there
      const r = await get(API + 'releases/tags/luchtig-' + n);
      if ((r.assets || []).some(a => a.name === 'Luchtig.apk')) { upd.newest = n; upd.text = r.body || ''; upd.sent = false; }
    } else upd.newest = n;
    upd.checked = now(); store.set('upd', {newest:upd.newest, text:upd.text, checked:upd.checked});
  } catch (e) { console.warn('update check', e); upd.failed = newer() ? '' : navigator.onLine ? 'Could not check for updates.' : 'Could not check for updates, because there is no connection.'; }
  upd.busy = false; drawUpdate(); popUpdate();
}
async function install(){
  try { await N.download({url:`https://github.com/zonnestralen/trailmap/releases/download/luchtig-${upd.newest}/Luchtig.apk`}); upd.sent = true; upd.failed = ''; } catch (e) { upd.sent = false; upd.failed = 'The download could not be opened.'; }
  drawUpdate();
}
$('upd').onclick = install; $('updGo').onclick = install; $('updLater').onclick = () => $('updDlg').close();
$('updBtn').onclick = () => { if (newer()) install(); else checkUpdate(); };
$('updDlg').addEventListener('close', () => { if (history.state?.dlg) history.back(); });
$('setDlg').addEventListener('close', () => setTimeout(popUpdate, 400)); // was waiting for Settings to close
document.addEventListener('visibilitychange', () => { if (!document.hidden && now() - upd.tried > 20) checkUpdate(); });
addEventListener('online', () => setTimeout(() => { if (upd.failed) checkUpdate(); }, 2000));

// ---------- start ----------
(async () => {
  history.replaceState(null, ''); show('today');
  await loadConfig();
  // Show the last known weather at once, then refresh it.
  const c = store.get('w', null);
  if (c && now() - c.W.got < 6 * 3600) { here = c.here; W = c.W; station = store.get('station', null); draw(); }
  drawUpdate(); checkUpdate();
  await refresh(true);
  if (N && (cfg.commuteOn || cfg.runOn) && !store.get('asked', false)) { store.set('asked', true); N.askNotifications?.(); }
})();
}
