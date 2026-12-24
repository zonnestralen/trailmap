'use strict';
// The monthly summary: one month as a poster, to look at and to share.
let openSummary, drawSummary;
{
let at = null; // {y, m}
const W = 1080, H = 1350, P = 64;
const name = () => `${MON[at.m - 1]} ${at.y}`;
const rankText = (k, r, what) => `the ${rankWord(r.rank, r.high ? MEASURES[k].high : MEASURES[k].low)} ${what} ${r.rank === 1 && !r.tie ? `since ${r.first}` : `of ${r.of}`}`;
/** The month in one or two sentences. */
function words(M){
  const t = M.per.TG, mon = MON[M.m - 1], s = Moments.standout(M), from = x => M.done ? cap(x) : 'So far ' + x;
  const a = !has(t.v) ? '' : has(t.normal) ? `${from(diffText('TG', t.v - t.normal, 'normal'))}${t.rank && t.rank.share <= .34 ? `, ${rankText('TG', t.rank, mon)}` : ''}.` : t.rank ? `${from(rankText('TG', t.rank, mon))}.` : '';
  const b = !s ? '' : `${a ? 'Also ' : ''}${rankText(s.k, s.r, mon)}: ${s.k === 'FG' ? show('FG', s.v) + ' on average' : `${show(s.k, s.v)} of ${s.k === 'RH' ? 'rain' : 'sun'}`}.`;
  return [a, a ? b : cap(b || ' ').trim()];
}
/** Six figures: the days that stood out, and what was counted. */
function facts(M){
  const day = o => `${weekday(o.n).slice(0, 3)} ${Y.parts(o.n).d}`, norm = k => has(M.per[k].normal) && M.done ? `normal ${show(k, M.per[k].normal)}` : M.done ? '' : 'so far', n = M.n;
  const count = n.tropical ? [n.tropical, 'tropical day', '30° or more'] : n.summer ? [n.summer, 'summer day', '25° or more'] : n.ice ? [n.ice, 'ice day', 'freezing all day'] : n.frost ? [n.frost, 'frost day', 'below 0° at night'] : n.warm ? [n.warm, 'warm day', '20° or more'] : has(n.dry) ? [n.dry, 'dry day', 'under 1 mm'] : null;
  const l = [M.hot && [show('TX', M.hot.v), 'Warmest day', day(M.hot)], M.cold && [show('TN', M.cold.v), 'Coldest night', day(M.cold)], count && [String(count[0]), cap(count[1]) + (count[0] === 1 ? '' : 's'), count[2]],
    has(M.per.RH.v) && [show('RH', M.per.RH.v), 'Rain', norm('RH')], has(M.per.SQ.v) && [show('SQ', M.per.SQ.v), 'Sun', norm('SQ')], M.wet && M.wet.v > 0 && [show('RH', M.wet.v, true), 'Wettest day', day(M.wet)], has(M.per.FG.v) && [show('FG', M.per.FG.v), 'Average wind', norm('FG')]];
  return l.filter(Boolean).slice(0, 6);
}
/** The poster as an SVG with every colour in place, so the same drawing serves the screen and the picture. */
function poster(M){
  const c = {card:resolved('var(--card)'), ink:resolved('var(--ink)'), mute:resolved('var(--mute)'), hair:resolved('var(--hair)'), me:resolved('var(--acc)'), track:resolved('var(--track)')};
  const e = s => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;'), T = (x, y, px, w, fill, text, more = '') => `<text x="${x}" y="${y}" font-size="${px}" font-weight="${w}" ${more} style="font-size:${px}px;fill:${fill}${more.includes('narrow') ? ';font-stretch:74%;letter-spacing:-.03em' : ''}">${e(text)}</text>`;
  let s = `<rect width="${W}" height="${H}" fill="${c.card}"/>`;
  // every such month since the start, along the top edge, this one marked
  const a = M.per.TG.all;
  if (a.length > 4) {
    const y0 = a[0].y, w = W / (a[a.length - 1].y - y0 + 1), col = stripeColors('TG', a), at0 = (M.y - y0 + .5) * w, x = Math.max(16, Math.min(W - 16, at0));
    s += a.map(o => `<rect x="${((o.y - y0) * w).toFixed(2)}" y="0" width="${(w + .6).toFixed(2)}" height="112" fill="${col(o.v)}"/>`).join('') + `<path d="M${(x - 13).toFixed(1)} 138h26l-13 -19z" fill="${c.ink}"/>`;
    const right = x > W / 2; s += T((right ? Math.min(W - 40, x - 24) : x + 24).toFixed(1), 140, 25, 500, c.mute, `Every ${MON[M.m - 1]} since ${y0}`, right ? 'text-anchor="end"' : '');
  }
  s += T(P - 3, 246, name().length > 13 ? 80 : 88, 700, c.ink, name(), 'data-w="narrow"') + T(P, 296, 32, 500, c.mute, `${place()[1]}${M.done ? '' : `, up to ${dm(Y.num(M.y, M.m, M.upto))}`}`);
  s += T(P - 6, 520, 208, 600, c.me, show('TG', M.per.TG.v), 'data-w="narrow"') + T(P, 578, 32, 600, c.ink, 'average temperature');
  // the days, Monday first, in the colours of the calendar
  const first = (new Date(M.days[0].n * Y.DAY).getUTCDay() + 6) % 7, cw = 58, gap = 7, gx = W - P - 7 * cw - 6 * gap, gy = 214;
  ['M', 'T', 'W', 'T', 'F', 'S', 'S'].forEach((d, i) => { s += T(gx + i * (cw + gap) + cw / 2, gy - 14, 23, 500, c.mute, d, 'text-anchor="middle"'); });
  for (const o of M.days) {
    const i = first + o.d - 1, x = gx + i % 7 * (cw + gap), y = gy + Math.floor(i / 7) * (cw + gap), t = has(o.TG) ? (o.TG + 100) / 400 : null, strong = t !== null && Math.abs(t - .5) > .27;
    s += `<rect x="${x}" y="${y}" width="${cw}" height="${cw}" rx="10" fill="${t === null ? c.track : ramp('temp', t)}"/>` + T(x + cw / 2, y + cw / 2 + 9, 25, 600, t === null ? c.mute : strong !== Look.isDark() ? '#ffffff' : '#15232a', has(o.TG) ? minus(Math.round(o.TG / 10)) : o.d, 'text-anchor="middle"' + (t === null ? ' opacity=".6"' : ''));
  }
  const weeks = Math.ceil((first + M.days.length) / 7); let y = Math.max(650, gy + weeks * (cw + gap) + 24);
  s += T(W - P, gy + weeks * (cw + gap) + 22, 23, 500, c.mute, 'Average of each day', 'text-anchor="end"'); y += 40;
  const [one, two] = words(M);
  if (one) for (const l of wrapText(one, 46, 700, W - 2 * P).slice(0, 3)) { s += T(P, y, 46, 700, c.ink, l); y += 56; }
  if (two) { y += 2; for (const l of wrapText(two, 34, 500, W - 2 * P).slice(0, 2)) { s += T(P, y, 34, 500, c.mute, l); y += 44; } }
  const f = facts(M), col = (W - 2 * P) / 3, top = H - 94 - Math.ceil(f.length / 3) * 176;
  f.forEach(([v, t, sub], i) => { const x = P + i % 3 * col, q = top + Math.floor(i / 3) * 176; s += `<path d="M${x} ${q}h${col - 28}" stroke="${c.hair}" stroke-width="2"/>` + T(x - 2, q + 78, 70, 600, c.ink, v, 'data-w="narrow"') + T(x, q + 114, 27, 600, c.ink, t) + (sub ? T(x, q + 146, 25, 400, c.mute, sub) : ''); });
  s += T(P, H - 44, 23, 400, c.mute, 'Measured by KNMI. Made with Weerjaren.');
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${W} ${H}" role="img" aria-label="${e(`${name()} in ${place()[1]}: ${show('TG', M.per.TG.v)} on average. ${one} ${two} ${f.map(o => `${o[1]} ${o[0]}`).join(', ')}.`).replace(/"/g, '')}">${s}</svg>`;
}
const months = () => { const st = data().st, last = Y.lastDay(st); if (last === null) return []; const l = Y.parts(last), out = []; for (let y = l.y, m = l.m; y > Y.parts(st.start).y || y === Y.parts(st.start).y && m >= Y.parts(st.start).m; m === 1 ? (y--, m = 12) : m--) out.push(y * 12 + m - 1); return out; };
drawSummary = async () => {
  if (!at) return;
  await Promise.all(['400', '600', '700'].map(w => document.fonts?.load(w + ' 40px Archivo'))).catch(() => {}); // the lines are broken by their real width
  const l = months(), i = at.y * 12 + at.m - 1, M = Moments.month(data().st, at.y, at.m), first = l.length ? Math.floor(l[l.length - 1] / 12) : at.y, lastY = l.length ? Math.max(at.y, Math.floor(l[0] / 12)) : at.y;
  options($('sumMonth'), MON.map((m, j) => [j + 1, m]), at.m); options($('sumYear'), Array.from({length:lastY - first + 1}, (_, j) => [lastY - j, String(lastY - j)]), at.y);
  $('sumPrev').disabled = !l.length || i <= l[l.length - 1]; $('sumNext').disabled = !l.length || i >= l[0];
  const ok = M && has(M.per.TG.v); $('sumShare').disabled = !ok; $('poster').hidden = !ok; $('sumNone').hidden = !!ok;
  if (ok) $('poster').innerHTML = poster(M); else $('sumNone').textContent = data().busy ? 'Getting the figures from KNMI…' : `${place()[1]} has too few figures for ${name()}.`;
};
const go = i => { const l = months(); if (l.length) i = Math.min(l[0], Math.max(l[l.length - 1], i)); at = {y:Math.floor(i / 12), m:i % 12 + 1}; drawSummary(); };
$('sumPrev').onclick = () => go(at.y * 12 + at.m - 2); $('sumNext').onclick = () => go(at.y * 12 + at.m);
$('sumMonth').onchange = e => go(at.y * 12 + +e.target.value - 1); $('sumYear').onchange = e => go(+e.target.value * 12 + at.m - 1);
$('sumShare').onclick = e => share({title:`${name()} in ${place()[1]}`, png:() => raster($('poster').querySelector('svg').cloneNode(true), W, H)}, e.currentTarget);
/** Opens on a month; without one on the last whole month. */
openSummary = (y, m) => { const l = Moments.lastMonth(data().st); at = y ? {y, m} : l || {y:Y.parts(today()).y, m:Y.parts(today()).m}; drawSummary(); if (!$('sumDlg').open) showDialog('sumDlg'); };
$('sumDlg').addEventListener('close', () => { at = null; });
}
