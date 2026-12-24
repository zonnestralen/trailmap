'use strict';
// Long term: warming stripes, the trend, all records and the longest spells.
{
let at = null, G = null, month = 0;
const WHEN = [['year1', 'Whole year'], ['season12', 'Winter'], ['season3', 'Spring'], ['season6', 'Summer'], ['season9', 'Autumn']];
const PER = {TG:'warmer', TX:'warmer', TN:'warmer', RH:'wetter', SQ:'sunnier', FG:'windier'}, BACK = {TG:'colder', TX:'colder', TN:'colder', RH:'drier', SQ:'less sunny', FG:'calmer'};
let list = [];
function draw(){
  const {st, busy} = data(), k = S.longK, M = MEASURES[k], [, kind, m] = /^(\D+)(\d+)$/.exec(S.long) || [0, 'year', 1], winter = +m === 12, lab = y => yearLabel(y, winter), what = WHEN.find(w => w[0] === S.long)?.[1] || 'Whole year';
  chipRow($('longWhen'), WHEN, S.long, v => { S.long = v; at = null; save(); draw(); }); measureChips($('lmeasures'), k, v => { S.longK = v; at = null; save(); draw(); });
  list = K.series(st, k, kind, +m); records(st);
  const few = list.length < 5; for (const id of ['hero', 'heroEnds']) $(id).hidden = few; $('trendTitle').closest('.card').hidden = few;
  if (few) { $('longSay').textContent = busy ? 'Getting the figures…' : 'This station has too few years for this.'; $('longMore').textContent = ''; G = null; return; }
  const t = K.trend(list), subj = kind === 'year' ? place()[1] : `${what} in ${place()[1]}`, per = t && show(k, Math.abs(t.per10));
  $('longSay').textContent = !t ? `${subj}, ${lab(list[0].y)} to now` : !t.clear || !/[1-9]/.test(per) ? `${subj} shows no clear trend in ${M.long}.` : isTemp(k) ? `${subj} gets ${per} ${t.b > 0 ? PER[k] : BACK[k]} every ten years.` : `${subj} gets ${t.b > 0 ? PER[k] : BACK[k]}: ${per} ${t.b > 0 ? 'more' : 'less'} every ten years.`;
  const done = list.filter(o => !o.open), a = done.slice(0, 10), b = done.slice(-10), hi = done.reduce((x, o) => o.v > x.v ? o : x), lo = done.reduce((x, o) => o.v < x.v ? o : x);
  $('longMore').textContent = `First ten years: ${show(k, K.mean(a.map(o => o.v)))}. Last ten: ${show(k, K.mean(b.map(o => o.v)))}. ${cap(M.high)}: ${lab(hi.y)} with ${show(k, hi.v)}. ${cap(M.low)}: ${lab(lo.y)} with ${show(k, lo.v)}.`;
  $('hero').innerHTML = stripesSvg(k, list, 640, 200, at); fill($('heroEnds'), el('span', '', lab(list[0].y)), el('span', '', lab(list[list.length - 1].y)));
  $('trendTitle').textContent = `${cap(M.long)}, ${what.toLowerCase()}`; trendChart(k, t, lab);
}
function trendChart(k, t, lab){
  const W = widthOf($('trend')), H = 230, L = 38, R = 8, T = 10, B = 24, M = MEASURES[k], f = M.f, a = list[0].y, z = list[list.length - 1].y, vals = list.map(o => o.v * f), sc = scale(Math.min(...vals), Math.max(...vals)), run = K.running(list), c = stripeColors(k, list);
  const x = y => L + (W - L - R) * (y - a) / (z - a), y = v => T + (H - T - B) * (1 - (v * f - sc.lo) / (sc.hi - sc.lo));
  let s = sc.ticks.map(v => { const yy = T + (H - T - B) * (1 - (v - sc.lo) / (sc.hi - sc.lo)); return `<path d="M${L} ${f1(yy)}H${W - R}" stroke="var(--hair)"/><text x="${L - 6}" y="${f1(yy + 4)}" text-anchor="end">${minus(+v.toFixed(1))}</text>`; }).join('');
  for (let q = Math.ceil(a / 10) * 10; q <= z; q += z - a > 80 ? 20 : 10) s += `<text x="${f1(x(q))}" y="${H - 5}" text-anchor="middle">${q}</text>`;
  if (t) s += `<path d="M${f1(x(t.from))} ${f1(y(t.a + t.b * t.from))}L${f1(x(t.to))} ${f1(y(t.a + t.b * t.to))}" stroke="var(--acc)" stroke-width="2.500" stroke-linecap="round"/>`;
  let d = '', pen = false; run.forEach((v, i) => { if (!has(v)) { pen = false; return; } d += (pen ? 'L' : 'M') + f1(x(list[i].y)) + ' ' + f1(y(v)); pen = true; });
  if (d) s += `<path d="${d}" fill="none" stroke="var(--ink)" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"/>`;
  for (const o of list) s += `<circle cx="${f1(x(o.y))}" cy="${f1(y(o.v))}" r="${o.y === at ? 6 : 3.4}" fill="${o.open ? 'var(--card)' : c(o.v)}" stroke="${o.y === at ? 'var(--ink)' : 'var(--mute)'}" stroke-width="${o.y === at ? 2.5 : .8}"/>`;
  $('trend').innerHTML = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="${cap(M.long)} per year since ${a}, with the trend">${s}</svg>`; G = {x0:L, w:(W - L - R) / (z - a), a, z};
  legend($('trendKey'), [['', 'var(--ink)', 'Average of ten years'], t && ['', 'var(--acc)', 'Trend'], ['fill', c(list.reduce((q, o) => Math.max(q, o.v), -1e9)), 'One dot per year']].filter(Boolean));
  const o = list.find(q => q.y === at); if (!o) { fill($('trendRead'), 'Slide over the stripes or the graph to read a year.'); return; }
  const r = 1 + list.filter(q => q.v > o.v).length, l = 1 + list.filter(q => q.v < o.v).length; fill($('trendRead'), el('b', '', `${lab(o.y)}: ${show(k, o.v)}${o.open ? ' so far' : ''}`), el('br'), `${cap(rankWord(Math.min(r, l), r <= l ? M.high : M.low))} of ${list.length}`);
}
const read = y => { const o = list.reduce((b, q) => Math.abs(q.y - y) < Math.abs(b.y - y) ? q : b, list[0]); if (o && o.y !== at) { at = o.y; draw(); } };
touch($('hero'), x => { if (list.length) read(list[0].y + Math.floor(x / 640 * (list[list.length - 1].y - list[0].y + 1))); });
touch($('trend'), x => { if (G) read(Math.round(G.a + (x - G.x0) / G.w)); });

function records(st){
  options($('recMonth'), [[0, 'All months'], ...MON.map((m, i) => [i + 1, m])], month);
  const box = $('recList'), key = `${S.stn} ${st.days} ${month}`; if (box.dataset.key === key) return; box.dataset.key = key; box.textContent = '';
  const y = Y.parts(today()).y;
  for (const r of K.RECORDS) {
    const l = K.top(st, r.id, month); if (!l.length) continue;
    box.append(el('details', '', el('summary', '', el('span', '', r.name, el('small', '', dmy(l[0].n) + (r.sub ? `, ${r.sub}` : ''))), el('b', 'num', show(r.k, l[0].v, true))),
      el('ol', '', ...l.map((o, i) => el('li', Y.parts(o.n).y === y ? 'new' : '', el('span', 'mute', String(i + 1)), el('span', '', dmy(o.n)), el('b', '', show(r.k, o.v, true)))))));
  }
  fill($('spells'), ...K.spells(st).map(o => el('div', '', el('span', '', o.name, el('br'), el('span', 'small mute', `${dmy(o.r.a)} to ${dmy(o.r.b)}, ${o.sub}`)), el('b', '', `${o.r.days} days`))));
}
$('recMonth').onchange = e => { month = +e.target.value; records(data().st); };
$('shareTrend').onclick = e => share({title:$('longSay').textContent, sub:$('longMore').textContent, svg:$('trend').querySelector('svg'), keys:$('trendKey').items}, e.currentTarget);
Views.long = {draw, reset(){ at = null; }};
}
