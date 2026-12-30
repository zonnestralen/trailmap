'use strict';
// Calendar: every day of a year as a coloured square; months across, days down.
{
let y = Y.parts(today()).y, seen = today(), at = null, G = null, keys = [];
const span = {TG:[-100, 300], TX:[-100, 350], TN:[-150, 250], RH:[0, 250], SQ:[0, 160], FG:[0, 140]};
// rain is mostly small amounts, so its colours climb quickly
const tint = (k, v, diff) => diff ? ramp('temp', .5 + v / 200) : ramp(RAMPOF[k], k === 'RH' ? Math.sqrt(v / span.RH[1]) : (v - span[k][0]) / (span[k][1] - span[k][0]));
function draw(){
  const {st, fc, busy} = data(), k = S.calK, diff = S.calDiff && isTemp(k), u = K.usual(st, k), last = Y.lastDay(st), M = MEASURES[k];
  const first = st.days ? Y.parts(st.start).y : y, end = Y.parts(Y.reach(fc, today())).y; y = Math.max(first, Math.min(end, y));
  measureChips($('cmeasures'), k, v => { S.calK = v; save(); draw(); });
  options($('cyr'), Array.from({length:end - first + 1}, (_, i) => [end - i, String(end - i)]), y); $('cprev').disabled = y <= first; $('cnext').disabled = y >= end;
  $('calMode').hidden = !isTemp(k); segment($('calMode'), diff ? '1' : '', v => { S.calDiff = !!v; save(); draw(); });
  $('calTitle').textContent = diff ? `${cap(M.long)} against usual` : cap(M.long);

  const W = widthOf($('cal')), L = 24, T = 20, cw = (W - L - 4) / 12, ch = 16, B = 26, H = T + 31 * ch + B, days = [];
  let s = '';
  for (let m = 1; m <= 12; m++) {
    const x = L + (m - 1) * cw, vals = [];
    s += `<text x="${f1(x + cw / 2 - 1)}" y="13" text-anchor="middle">${cw < 24 ? MON[m - 1][0] : MO[m - 1]}</text>`;
    for (let d = 1; d <= Y.dim(y, m); d++) {
      const n = Y.num(y, m, d), est = last === null || n > last, v = est ? fc[n]?.[k] : Y.at(st, k, n), q = has(v) ? {n, m, d, v, diff:has(u[m * 100 + d]) ? v - u[m * 100 + d] : null, est} : null;
      if (q) { days.push(q); if (!est) vals.push(q); }
      const c = q && (!diff || has(q.diff)) ? tint(k, diff ? q.diff : v, diff) : null;
      s += `<rect x="${f1(x)}" y="${T + (d - 1) * ch}" width="${f1(cw - 2)}" height="${ch - 2}" rx="3" fill="${c || 'var(--track)'}"${c ? est ? ' opacity=".55"' : '' : ' opacity=".5"'}/>`;
    }
    if (vals.length) { const t = M.sum ? vals.reduce((a, o) => a + o.v, 0) : K.mean(vals.map(o => diff ? o.diff : o.v)) || 0; s += `<text class="avg" x="${f1(x + cw / 2 - 1)}" y="${H - 9}" text-anchor="middle">${diff && t * M.f >= .05 ? '+' : ''}${minus((t * M.f).toFixed(M.dec))}</text>`; }
  }
  for (const d of [1, 5, 10, 15, 20, 25, 31]) s += `<text x="${L - 6}" y="${T + (d - 1) * ch + 11}" text-anchor="end">${d}</text>`;
  const cur = days.find(o => o.n === at);
  if (cur) s += `<rect x="${f1(L + (cur.m - 1) * cw - 1)}" y="${T + (cur.d - 1) * ch - 1}" width="${f1(cw)}" height="${ch}" rx="4" fill="none" stroke="var(--ink)" stroke-width="2.500"/>`;
  $('cal').innerHTML = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="${cap(M.long)} for every day of ${y}. The bottom row has the ${M.sum ? 'totals' : 'averages'} per month.">${s}</svg>`;
  G = {L, T, cw, ch, days};

  const real = days.filter(o => !o.est), best = f => real.reduce((a, o) => !a || f(o) > f(a) ? o : a, null), on = o => dm(o.n);
  if (!real.length) { const l = days.filter(o => has(o.diff)), w = l.filter(o => o.diff > 0).length, wet = days.filter(o => o.v >= 10).length;
    $('calSay').textContent = !days.length ? busy ? 'Getting the figures…' : `No figures for ${y} yet.` : isTemp(k) && l.length ? `${w} of the first ${l.length} days of ${y} are expected to be warmer than usual.` : k === 'RH' ? `Rain is expected on ${wet} of the first ${days.length} days of ${y}.` : `The first ${days.length} days of ${y} are in the forecast.`;
    $('calMore').textContent = days.length ? `KNMI has no figures for ${y} yet, so this is the forecast.` : ''; }
  else if (isTemp(k)) {
    const w = real.filter(o => o.diff > 0).length, a = best(o => o.diff), b = best(o => -o.diff);
    $('calSay').textContent = `${w} of ${real.length} days were warmer than usual.`;
    $('calMore').textContent = [a.diff > 0 && `Furthest above usual: ${on(a)}, ${show(k, a.diff)} warmer.`, b.diff < 0 && `Furthest below: ${on(b)}, ${show(k, -b.diff)} colder.`].filter(Boolean).join(' ');
  } else {
    const a = best(o => o.v);
    $('calSay').textContent = k === 'RH' ? `It rained 1 mm or more on ${real.filter(o => o.v >= 10).length} of ${real.length} days.` : k === 'SQ' ? `The sun shone at least an hour on ${real.filter(o => o.v >= 10).length} of ${real.length} days.` : `The wind averaged ${show(k, K.mean(real.map(o => o.v)))}.`;
    $('calMore').textContent = `${cap(M.high)} day: ${on(a)}, ${show(k, a.v, true)}.`;
  }
  // colour key
  const [lo, hi] = diff ? [-100, 100] : span[k], stops = Array.from({length:9}, (_, i) => tint(k, lo + (hi - lo) * i / 8, diff)), bar = el('i'); bar.style.background = `linear-gradient(90deg,${stops.join(',')})`;
  const txt = v => (diff && v > 0 ? '+' : '') + minus(Math.round(v * M.f)) + (M.unit === '°' ? '°' : M.unit);
  fill($('calKey'), txt(lo), bar, txt(hi) + (diff || k === 'SQ' ? '' : ' or more'));
  keys = [0, .25, .5, .75, 1].map(q => lo + (hi - lo) * q).map(v => ['fill', tint(k, v, diff), txt(v)]);
  const r = $('calRead'), b = $('calDay'); b.hidden = !cur;
  if (!cur) fill(r, `Tap a day to read it. The bottom row is the month's ${M.sum ? 'total' : 'average'}.`);
  else {
    const o = kk => cur.est ? fc[cur.n]?.[kk] : Y.at(st, kk, cur.n), rain = o('RH'), rest = [`${show('TN', o('TN'))} to ${show('TX', o('TX'))}`, has(rain) ? rain > 0 ? `${show('RH', rain, true)} rain` : 'dry' : null, has(o('SQ')) ? `${show('SQ', o('SQ'), true)} sun` : null, has(o('FG')) ? `wind ${show('FG', o('FG'))}` : null].filter(Boolean);
    fill(r, el('b', '', `${weekday(cur.n)} ${dm(cur.n)}: ${isTemp(k) ? `${show(k, cur.v)}, ${diffText(k, cur.diff, 'usual')}` : show(k, cur.v, true)}`), cur.est ? ' (forecast)' : '', el('br'), rest.join(', '));
    b.textContent = `See ${cur.d} ${MON[cur.m - 1]} in every year`; b.onclick = () => openDay(cur.m, cur.d);
  }
}
touch($('cal'), (x, yy) => { if (!G) return; const m = Math.floor((x - G.L) / G.cw) + 1, d = Math.floor((yy - G.T) / G.ch) + 1, o = G.days.find(q => q.m === m && q.d === d); if (o) { at = at === o.n ? null : o.n; draw(); } });
const go = v => { y = v; at = null; draw(); };
$('cprev').onclick = () => go(y - 1); $('cnext').onclick = () => go(y + 1); $('cyr').onchange = e => go(+e.target.value);
$('shareCal').onclick = e => share({title:`${$('calTitle').textContent}, ${y} in ${place()[1]}`, sub:`${$('calSay').textContent} ${$('calMore').textContent}`, svg:$('cal').querySelector('svg'), keys}, e.currentTarget);
Views.calendar = {draw, reset(){ at = null; }, newDay(){ if (y === Y.parts(seen).y) y = Y.parts(today()).y; seen = today(); }};
}
