'use strict';
// Counters: frost to heat waves, the winter score and the heating demand, each year against the average.
let openCount; // the start screen jumps here
{
let chosen = null, y = Y.parts(today()).y, at = null, hellAt = null, heatAt = null, G = null, GH = null, GT = null;
const plural = (n, w) => `${n} ${n === 1 ? w.replace(/s$/, '') : w}`;
const tenBefore = (list, y) => list.filter(o => o.y < y && o.y >= y - 10).map(o => o.n);
const near = (n, a) => Math.abs(n - a) < .5 ? 'about as many as usual' : `${Math.abs(n - a).toFixed(Math.abs(n - a) < 3 ? 1 : 0)} ${n > a ? 'more' : 'fewer'} than usual`;

function draw(){
  const {st, busy} = data(), end = Y.parts(today()).y, first = st.days ? Y.parts(st.start).y : end, winter = S.part === 'winter', lastW = Y.parts(today()).m >= 11 ? end : end - 1;
  segment($('parts'), S.part, v => { S.part = v; save(); draw(); });
  // until you pick a year: the newest one with figures, so on 1 January still the year that just ended
  const top = winter ? lastW : end, last = Y.lastDay(st), auto = winter || last === null ? top : Y.parts(last).y; y = Math.max(first, Math.min(top, chosen ?? auto));
  options($('nyr'), Array.from({length:top - first + 1}, (_, i) => [top - i, yearLabel(top - i, winter)]), y); $('nprev').disabled = y <= first; $('nnext').disabled = y >= top;
  for (const id of ['days', 'winter', 'heat']) $('p-' + id).hidden = S.part !== id;
  if (!st.days) { for (const id of ['countSay', 'hellSay', 'heatSay']) $(id).textContent = busy ? 'Getting the figures…' : 'No figures yet.'; return; }
  ({days, winter:hell, heat})[S.part](st);
}

// ---------- days ----------
function days(st){
  const none = Y.parts(Y.lastDay(st)).y < y, cut = K.cutoff(st, y), c = K.COUNTERS.find(o => o.id === S.count1) || K.COUNTERS[0], until = cut.open ? ` up to ${cut.d} ${MON[cut.m - 1]}` : '';
  $('countSay').textContent = cut.open ? `${y} up to ${cut.d} ${MON[cut.m - 1]}, next to the same part of earlier years.` : none ? `KNMI has no figures for ${y} yet. The count starts with its first day.` : `The whole of ${y}, next to the 10 years before.`;
  const list = K.counter(st, c.id, cut), W = widthOf($('countChart')), prev = tenBefore(list, y), avg = prev.length ? K.mean(prev) : null, me = list.find(o => o.y === y);
  $('countTitle').textContent = `${c.name} per year${until}`;
  if (list.length) {
    G = barsSvg(list.map(o => ({y:o.y, v:o.n})), W, {on:at ?? y, avg, whole:true, aria:`${c.name} per year`}); $('countChart').innerHTML = G.svg;
    const o = list.find(q => q.y === (at ?? y));
    fill($('countRead'), el('b', '', `${at ?? y}: ${o ? plural(o.n, c.name.toLowerCase()) : none && (at ?? y) === y ? 'nothing counted yet' : 'too many days missing'}`), el('br'), o && prev.length ? `${o.n > avg ? 'Above' : o.n < avg ? 'Below' : 'Equal to'} the average of ${avg.toFixed(1)}. ${rankOf(list, o)}` : c.def);
    legend($('countKey'), [['fill', 'var(--acc)', String(at ?? y)], ['fill', 'var(--bar)', 'Other years'], ...(prev.length ? [['', 'var(--ink)', `Average of the ${prev.length} years before ${y}`]] : [])]);
  } else { G = null; $('countChart').textContent = ''; fill($('countRead'), 'This station has no figures for this.'); legend($('countKey'), []); }
  const w = c.id === 'heat' ? K.heatwaves(st).filter(o => Y.parts(o.a).y === (at ?? y)) : []; $('waves').hidden = c.id !== 'heat';
  fill($('waves'), ...(w.length ? w.map(o => el('div', '', el('span', '', `${dm(o.a)} to ${dm(o.b)}, ${o.days} days`), el('b', '', `up to ${show('TX', o.top)}`))) : c.id === 'heat' ? [el('span', 'mute', `No heat wave in ${at ?? y}${K.heatwaves(st).length ? `. The last one before it: ${(q => q ? dmy(q.a) : 'none')(K.heatwaves(st).filter(o => Y.parts(o.a).y < (at ?? y)).pop())}.` : '.'}`)] : []));
  const box = $('counters'); box.textContent = '';
  for (const q of K.COUNTERS) {
    const l = K.counter(st, q.id, cut), o = l.find(z => z.y === y), pr = tenBefore(l, y), b = el('button', 'count'); b.type = 'button'; b.setAttribute('aria-pressed', q.id === c.id);
    b.append(el('span', '', el('b', '', q.name), el('small', '', q.def), el('small', '', o && pr.length ? near(o.n, K.mean(pr)) : '')), el('span', 'n', o ? String(o.n) : '–'));
    b.insertAdjacentHTML('beforeend', spark(l.filter(z => z.y > y - 20 && z.y <= y), y));
    b.onclick = () => { S.count1 = q.id; save(); draw(); $('p-days').scrollIntoView({block:'start', behavior:matchMedia('(prefers-reduced-motion:reduce)').matches ? 'auto' : 'smooth'}); }; box.append(b);
  }
}
function rankOf(list, o){ const r = 1 + list.filter(q => q.n > o.n).length, l = 1 + list.filter(q => q.n < o.n).length, same = list.filter(q => q.n === o.n).length; if (same > list.length / 4) return `Seen in ${same} of ${list.length} years.`; return `${cap(rankWord(Math.min(r, l), r <= l ? 'most' : 'fewest'))} of ${list.length} years.`; }
/** Twenty small bars. */
function spark(l, y){
  const hi = Math.max(1, ...l.map(o => o.n)), w = 74 / 20;
  return `<svg viewBox="0 0 74 32" aria-hidden="true">${l.map(o => { const h = o.n ? Math.max(2, 30 * o.n / hi) : 1; return `<rect x="${f1((o.y - y + 19) * w)}" y="${f1(32 - h)}" width="${f1(w - 1.2)}" height="${f1(h)}" rx=".8" fill="${o.y === y ? 'var(--acc)' : 'var(--bar)'}"/>`; }).join('')}</svg>`;
}
touch($('countChart'), x => { if (!G) return; const n = G.yearAt(x); if (n !== at) { at = n; days(data().st); } });

// ---------- winter ----------
function hell(st){
  const list = K.hellmann(st), o = list.find(q => q.y === y), sc = v => (v / 10).toFixed(v < 1000 ? 1 : 0), lab = v => yearLabel(v, true);
  $('hellValue').textContent = o ? sc(o.s) : '–'; $('hellLabel').textContent = `cold points${o?.open ? ' so far' : ''}, winter ${lab(y)}`;
  if (!o) { $('hellSay').textContent = `Winter ${lab(y)} misses too many days.`; $('hellMore').textContent = ''; }
  else {
    const key = o.open ? 'sofar' : 's', done = list.filter(q => q === o || !q.open), r = 1 + done.filter(q => q[key] > o[key]).length, l = 1 + done.filter(q => q[key] < o[key]).length, ten = list.filter(q => q.y < y && q.y >= y - 10), avg = K.mean(ten.map(q => q[key])), nm = o.open ? '' : K.winterName(o.s);
    $('hellSay').textContent = `${o.open ? `At this point, the ${rankWord(Math.min(r, l), r <= l ? 'coldest' : 'mildest')} of ${done.length} winters` : `${nm ? cap(nm) + ', the' : 'The'} ${rankWord(Math.min(r, l), r <= l ? 'coldest' : 'mildest')} of ${done.length}`}${has(avg) ? `. The 10 before it had ${sc(avg)} on average${o.open ? ' by now' : ''}` : ''}.`;
    $('hellMore').textContent = o.cold ? `Coldest day ${o.open ? 'so far' : 'that winter'}: ${dmy(o.cold.n)}, ${show('TG', o.cold.v)} on average.` : '';
  }
  if (!list.length) return;
  const sel = hellAt ?? y, q = list.find(z => z.y === sel); GH = barsSvg(list.map(z => ({y:z.y, v:z.s / 10})), widthOf($('hellChart')), {on:sel, H:190, aria:'Winter score per winter'}); $('hellChart').innerHTML = GH.svg;
  fill($('hellRead'), el('b', '', `${lab(sel)}: ${q ? sc(q.s) : 'too many days missing'}${q?.open ? ' so far' : ''}`), el('br'), q?.cold ? `Coldest day ${dm(q.cold.n)}, ${show('TG', q.cold.v)}` : 'Slide over the bars to read a winter.');
  legend($('hellKey'), [['fill', 'var(--acc)', lab(sel)], ['fill', 'var(--bar)', 'Other winters']]);
  fill($('hellTop'), ...list.slice().sort((a, b) => b.s - a.s).slice(0, 8).map((z, i) => el('div', '', el('span', '', `${i + 1}. ${lab(z.y)}${K.winterName(z.s) ? ', ' + K.winterName(z.s).replace(/^a | winter$/g, '') : ''}`), el('b', '', sc(z.s)))));
}
touch($('hellChart'), x => { if (!GH) return; const n = GH.yearAt(x); if (n !== hellAt) { hellAt = n; hell(data().st); } });

// ---------- heating ----------
const pct = v => `${Math.abs(v).toFixed(0)}%`, moreLess = v => Math.round(v) === 0 ? 'as much heating as' : `${pct(v)} ${v > 0 ? 'more' : 'less'} heating than`;
function heat(st){
  const D = K.heating(st, y), got = D.months.some(o => has(o.dd)), open_ = D.months.some(o => o.open) || (y === Y.parts(today()).y);
  $('heatValue').textContent = got ? Math.round(D.dd).toLocaleString('en-GB') : '–'; $('heatLabel').textContent = `degree days in ${y}${open_ ? ' so far' : ''}`;
  $('heatSay').textContent = !got ? 'No figures for this year.' : D.avg > 0 ? `The weather asked for ${moreLess((D.dd / D.avg - 1) * 100)} the average of the 10 years before${D.prev > 0 ? `, and ${moreLess((D.dd / D.prev - 1) * 100)} ${y - 1}` : ''}.` : '';
  const W = widthOf($('heatChart')), H = 200, L = 34, R = 2, T = 10, B = 22, sc = scale(0, Math.max(10, ...D.months.flatMap(o => [o.dd || 0, o.whole || 0])), 4), w = (W - L - R) / 12, yy = v => T + (H - T - B) * (1 - v / sc.hi);
  let s = sc.ticks.map(v => `<path d="M${L} ${f1(yy(v))}H${W - R}" stroke="var(--hair)"/><text x="${L - 6}" y="${f1(yy(v) + 4)}" text-anchor="end">${v}</text>`).join('');
  D.months.forEach((o, i) => {
    const x = L + i * w, bar = (x, v, c) => v > 0 ? `<rect x="${f1(x)}" y="${f1(yy(v))}" width="${f1(w * .38)}" height="${f1(yy(0) - yy(v))}" rx="2" fill="${c}"/>` : '';
    if (heatAt === i) s += `<rect x="${f1(x)}" y="${T}" width="${f1(w)}" height="${H - T - B}" rx="6" fill="var(--track)"/>`;
    s += bar(x + w * .1, o.whole, 'var(--bar)') + bar(x + w * .52, o.dd, 'var(--acc)') + `<text x="${f1(x + w / 2)}" y="${H - 5}" text-anchor="middle">${w < 25 ? MON[i][0] : MO[i]}</text>`;
  });
  $('heatChart').innerHTML = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="Degree days per month in ${y} and on average">${s}</svg>`; GT = {L, w};
  legend($('heatKey'), [['fill', 'var(--acc)', String(y)], ['fill', 'var(--bar)', 'Average of the 10 years before, whole month']]);
  const o = heatAt === null ? null : D.months[heatAt];
  if (!o) fill($('heatRead'), 'Tap a month to read it. Twice the degree days means about twice the heating.');
  else fill($('heatRead'), el('b', '', `${MON[heatAt]} ${y}: ${has(o.dd) ? Math.round(o.dd) + ' degree days' + (o.open ? ' so far' : '') : 'not measured yet'}`), el('br'), has(o.dd) && o.avg > 0 ? `${cap(moreLess((o.dd / o.avg - 1) * 100))} average${o.open ? ' up to this day' : ''}${o.prev > 0 ? `, ${moreLess((o.dd / o.prev - 1) * 100)} ${y - 1}` : ''}.` : has(o.whole) ? `${Math.round(o.whole)} on average.` : '');
  use(st);
}
touch($('heatChart'), (x, _, tap) => { if (!GT) return; const i = Math.max(0, Math.min(11, Math.floor((x - GT.L) / GT.w))); if (i !== heatAt) { heatAt = i; heat(data().st); } });
let useM = null; // {y, m}
function use(st){
  const last = Y.lastDay(st), l = []; // finished months, newest first
  let q = Y.parts(last); if (q.d < Y.dim(q.y, q.m)) q = Y.step({kind:'month', y:q.y, m:q.m}, -1);
  for (let i = 0; i < 36; i++) { l.push([q.y * 100 + q.m, `${MON[q.m - 1]} ${q.y}`]); q = Y.step({kind:'month', y:q.y, m:q.m}, -1); }
  if (!useM || !l.some(o => o[0] === useM)) useM = l[0][0]; options($('useMonth'), l, useM);
  const yy = Math.floor(useM / 100), m = useM % 100, u = S.use, name = `${MON[m - 1]} `; $('useNowL').textContent = name + yy; $('useThenL').textContent = name + (yy - 1);
  for (const [id, key] of [['useNow', useM], ['useThen', useM - 100]]) { const i = $(id); if (document.activeElement !== i) i.value = u[key] ?? ''; i.oninput = () => { if (i.value.trim()) S.use[key] = i.value.trim(); else delete S.use[key]; save(); answer(st, yy, m); }; }
  answer(st, yy, m);
}
function answer(st, yy, m){
  const n = v => parseFloat(String(v ?? '').replace(/\s/g, '').replace(',', '.')), a = K.degreeDays(st, yy, m), b = K.degreeDays(st, yy - 1, m), r = a && b ? K.ownUse(a.dd, b.dd, n(S.use[yy * 100 + m]), n(S.use[(yy - 1) * 100 + m])) : null;
  const w = a && b && b.dd > 0 ? (a.dd / b.dd - 1) * 100 : null, mild = !b || b.dd < 40 || !a || a.dd < 40;
  $('useSay').textContent = mild ? 'Too warm a month to say something about heating.' : !r ? `The weather asked for ${moreLess(w)} ${MON[m - 1]} ${yy - 1}.` : Math.abs(r.own) < 3 ? 'It was the weather. Your own use stayed about the same.' : `Without the weather you used ${pct(r.own)} ${r.own > 0 ? 'more' : 'less'}.`;
  $('useMore').textContent = !mild && r ? `You used ${pct(r.use)} ${r.use > 0 ? 'more' : 'less'} than a year earlier. The weather asked for ${pct(r.weather)} ${r.weather > 0 ? 'more' : 'less'}.` : '';
}
$('useMonth').onchange = e => { useM = +e.target.value; use(data().st); };

const go = v => { chosen = v; at = hellAt = heatAt = null; draw(); };
$('nprev').onclick = () => go(y - 1); $('nnext').onclick = () => go(y + 1); $('nyr').onchange = e => go(+e.target.value);
$('shareCount').onclick = e => share({title:`${$('countTitle').textContent} in ${place()[1]}`, sub:$('countRead').innerText.replace('\n', '. '), svg:$('countChart').querySelector('svg'), keys:$('countKey').items}, e.currentTarget);
$('shareHell').onclick = e => share({title:`Winter score in ${place()[1]}`, sub:`${$('hellRead').innerText.replace('\n', '. ')}. The Hellmann number adds up the cold of all days below zero.`, svg:$('hellChart').querySelector('svg'), keys:$('hellKey').items}, e.currentTarget);
$('shareHeat').onclick = e => share({title:`Heating demand in ${place()[1]}, ${y}`, sub:$('heatSay').textContent, svg:$('heatChart').querySelector('svg'), keys:$('heatKey').items}, e.currentTarget);
openCount = (part, id, year) => { S.part = part; if (id) S.count1 = id; save(); chosen = year ?? null; at = hellAt = heatAt = null; showTab('count', true); };
Views.count = {draw, reset(){ at = hellAt = heatAt = null; }};
}
