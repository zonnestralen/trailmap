'use strict';
// Compare: a month, season or year next to the same days in earlier years, or next to another place.
let openCompare; // the start screen jumps here
{
let p = Y.current(S.kind, today()), sel = null, hidden = [], C = null, C2 = null, cross = null, G = null, stripeAt = null, seen = today();
const label = (y, q = p) => yearLabel(y, q.kind === 'season' && q.m === 12);
const partName = () => p.kind === 'month' ? MON[p.m - 1] : p.kind === 'season' ? SEASON[p.m] : '';
const title = () => (partName() + ' ' + label(p.y)).trim();
const adds = () => S.add && MEASURES[S.k].sum;
const otherName = () => place(S.other)[1];

function draw(){
  const {st, fc, busy} = data(), M = MEASURES[S.k];
  C = Y.compare(st, {k:S.k, p, count:S.count, hidden, add:S.add, fc});
  const o = S.other && data(S.other); C2 = o && o.st.days ? Y.compare(o.st, {k:S.k, p, count:S.count, add:S.add, fc:o.fc}) : null;
  if (sel !== null && !C.years.some(q => q.y === sel && !q.hidden)) sel = null;
  controls();
  const so = C.done || C.upto < 0 ? '' : ' so far';
  $('value').textContent = show(S.k, C.ahead ? C.ahead.v : C.value);
  $('label').textContent = (M.sum ? 'of ' + M.long : M.long) + so + (C.ahead ? ` expected up to ${dm(Y.slotDay(C.sl[C.fcTo], p.y))}` : '');
  let say1 = '', more = '';
  if (!st.days) say1 = busy ? `Getting the figures of ${place()[1]} from KNMI…` : 'No figures yet.';
  else if (C.upto < 0) { const none = `KNMI has no figures for ${title()} yet`, A = C.ahead;
    say1 = A && A.n ? `${cap(diffText(S.k, A.v - A.avg, `these days in the ${A.n === 1 ? 'year' : A.n + ' years'} before`))}.` : none + '.'; if (C.fcTo >= 0) more = `${A && A.n ? none + ', so this' : 'The dotted line'} is the forecast.`; }
  else if (!has(C.value)) say1 = 'This station is missing too many days here.';
  else {
    const l = C.years.filter(q => !q.hidden && has(q.stat)), hi = C.hiRank <= C.loRank;
    say1 = !l.length ? 'No earlier years to compare with.' : `${cap(diffText(S.k, C.value - C.avg, `the average of the ${l.length === 1 ? 'year' : l.length + ' years'} before`))}, and the ${rankWord(hi ? C.hiRank : C.loRank, hi ? M.high : M.low)} of ${C.of}.`;
    const bits = [];
    if (has(C.normal)) bits.push(`${cap(diffText(S.k, C.value - C.normal, 'normal (1991–2020)'))}.`);
    if (has(C.withFc)) bits.push(`${C.fcTo === C.sl.length - 1 ? 'With the forecast, the whole ' + p.kind + ' ends at' : `With the forecast to ${dm(Y.slotDay(C.sl[C.fcTo], p.y))}:`} ${show(S.k, C.withFc)}.`);
    if (!C.done) bits.push(`Measured up to ${dm(Y.slotDay(C.sl[C.upto], p.y))}.`);
    more = bits.join(' ');
  }
  $('say').textContent = say1; $('more').textContent = more;
  $('chartTitle').textContent = cap(M.long) + (adds() ? ', added up' : p.kind === 'month' ? ' per day' : ', 7-day average');
  $('adds').hidden = !M.sum;
  chart(); chips(); duo(); ranks(); stripes();
}

const mix = o => { const i = C.years.findIndex(x => x.y === o.y), n = Math.max(1, C.years.length - 1); return `color-mix(in oklab, var(--old) ${Math.round(100 * i / n)}%, var(--new))`; };
function chart(){
  const W = widthOf($('chart')), H = 270, L = 34, R = 12, T = 12, B = 24, n = C.sl.length, f = MEASURES[S.k].f;
  const vis = C.years.filter(o => !o.hidden), two = C2 ? C2.mine : [], vals = [...vis.flatMap(o => o.draw), ...C.mine, ...two].filter(has).map(v => v * f);
  if (!vals.length) { $('chart').innerHTML = `<svg viewBox="0 0 ${W} ${H}"><text x="${W / 2}" y="${H / 2}" text-anchor="middle">Nothing to draw yet</text></svg>`; G = null; read(); legend($('key'), []); return; }
  let lo = Math.min(...vals), hi = Math.max(...vals); if (MEASURES[S.k].sum || S.k === 'FG') lo = 0; if (hi - lo < 2) hi = lo + 2;
  const sc = scale(lo, hi); ({lo, hi} = sc);
  const x = i => L + (W - L - R) * (n < 2 ? 0 : i / (n - 1)), y = v => T + (H - T - B) * (1 - (v * f - lo) / (hi - lo));
  const path = (a, from = 0, to = n - 1) => { let d = '', pen = false; for (let i = from; i <= to; i++) { if (!has(a[i])) { pen = false; continue; } d += (pen ? 'L' : 'M') + f1(x(i)) + ' ' + f1(y(a[i])); pen = true; } return d; };
  let s = '';
  for (const v of sc.ticks) { const yy = T + (H - T - B) * (1 - (v - lo) / (hi - lo)); s += `<path d="M${L} ${f1(yy)}H${W - R}" stroke="var(--hair)"/><text x="${L - 6}" y="${f1(yy + 4)}" text-anchor="end">${minus(+v.toFixed(1))}</text>`; }
  if (p.kind === 'month') [1, 8, 15, 22, 29].filter(d => d <= n).forEach(d => s += `<text x="${f1(x(d - 1))}" y="${H - 5}" text-anchor="middle">${d}</text>`);
  else { const w = (W - L - R) / C.sl.filter(z => z.d === 1).length; C.sl.forEach((q, i) => { if (q.d === 1) s += `<text x="${f1(x(i) + w / 2)}" y="${H - 5}" text-anchor="middle">${p.kind === 'year' ? MON[q.m - 1][0] : MO[q.m - 1]}</text>`; }); }
  const b = C.band.map((o, i) => o && [i, o]).filter(Boolean);
  if (vis.length > 1 && b.length > 1) s += `<path fill="var(--band)" d="M${b.map(([i, o]) => `${f1(x(i))} ${f1(y(o.hi.v))}`).join('L')}L${b.slice().reverse().map(([i, o]) => `${f1(x(i))} ${f1(y(o.lo.v))}`).join('L')}Z"/>`;
  const g = (d, c, w, o = '') => d ? `<path d="${d}" fill="none" stroke="${c}" stroke-width="${w}" stroke-linejoin="round" stroke-linecap="round" ${o}/>` : '';
  if (!C2) for (const o of vis.slice().reverse()) if (o.y !== sel) s += g(path(o.draw), mix(o), 1.2);
  if (vis.length > 1) { const a = path(C.band.map(o => o && o.avg)); s += g(a, 'var(--card)', 4) + g(a, 'var(--ink)', 1.8); }
  const chosen = vis.find(o => o.y === sel);
  if (chosen) s += g(path(chosen.draw), 'var(--card)', 5) + g(path(chosen.draw), 'var(--sel)', 2.6);
  const mine = (Q, c, w) => g(path(Q.mine, 0, Q.upto), 'var(--card)', w + 2.8) + g(path(Q.mine, 0, Q.upto), c, w) + (Q.fcTo > Q.upto ? g(path(Q.mine, Math.max(0, Q.upto), Q.fcTo), c, w - .2, 'stroke-dasharray="0.1 6"') : '');
  if (C2) s += mine(C2, 'var(--two)', 2.6);
  s += mine(C, 'var(--acc)', 3.2);
  let e = C.upto; while (e >= 0 && !has(C.mine[e])) e--;
  if (e >= 0) { const far = x(e) > W - 70, up = y(C.mine[e]) > 40; s += `<circle cx="${f1(x(e))}" cy="${f1(y(C.mine[e]))}" r="5" fill="var(--acc)" stroke="var(--card)" stroke-width="2"/><text class="me" x="${f1(x(e) - (far ? 2 : 0))}" y="${f1(y(C.mine[e]) + (up ? -12 : 22))}" text-anchor="${far ? 'end' : 'middle'}">${label(p.y)}</text>`; }
  if (cross !== null && cross < n) {
    const dot = (a, c) => has(a[cross]) ? `<circle cx="${f1(x(cross))}" cy="${f1(y(a[cross]))}" r="4.500" fill="${c}" stroke="var(--card)" stroke-width="2"/>` : '';
    s += `<path class="cross" d="M${f1(x(cross))} ${T}V${H - B}" stroke="var(--ink)" stroke-width="1"/>` + (C2 ? dot(C2.mine, 'var(--two)') : '') + (chosen ? dot(chosen.draw, 'var(--sel)') : '') + dot(C.mine, 'var(--acc)');
  }
  $('chart').innerHTML = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="${cap(MEASURES[S.k].long)} in ${title()} compared with ${vis.length} earlier years. The list below has the figures.">${s}</svg>`;
  G = {W, x, y, L, R, n, vis};
  legend($('key'), [['', 'var(--acc)', C2 ? `${place()[1]} ${label(p.y)}` : label(p.y)], C2 && ['', 'var(--two)', `${otherName()} ${label(p.y)}`], C.fcTo > C.upto && ['dots', 'var(--acc)', 'Forecast'], chosen && ['', 'var(--sel)', label(chosen.y)],
    vis.length > 1 && ['', 'var(--ink)', C2 ? `Average of ${place()[1]}` : 'Average'], vis.length > 1 && ['fill', '', 'Lowest to highest'], !C2 && vis.length && ['', 'var(--new)', 'Earlier years, older is paler']].filter(Boolean));
  read(chosen);
}
function read(chosen){
  const r = $('read'); r.textContent = ''; $('readDay').textContent = '';
  if (!G || cross === null) { r.append(el('span', 'full', `Slide over the graph to read a day.${C2 ? '' : ' Tap a line to pick its year.'}`)); return; }
  const s = C.sl[cross], n = Y.slotDay(s, p.y), b = C.band[cross], one = !adds() && p.kind === 'month', cells = [];
  $('readDay').textContent = `${n === null ? '' : weekday(n) + ' '}${s.d} ${MON[s.m - 1]}${cross > C.upto && has(C.mine[cross]) ? ', forecast' : ''}`;
  const cell = (v, t) => { if (cells.push(t) <= 4) r.append(el('div', '', el('b', '', show(S.k, v, one)), t)); };
  cell(C.mine[cross], C2 ? place()[1] : label(p.y));
  if (C2) cell(C2.mine[cross], otherName());
  if (chosen) cell(chosen.draw[cross], label(chosen.y));
  if (b) { cell(b.avg, 'average'); cell(b.hi.v, `highest, ${label(b.hi.y)}`); cell(b.lo.v, `lowest, ${label(b.lo.y)}`); }
}
touch($('chart'), (px, py, tap) => {
  if (!G) return;
  const i = Math.max(0, Math.min(G.n - 1, Math.round((px - G.L) / (G.W - G.L - G.R) * (G.n - 1)))); if (i !== cross) { cross = i; chart(); }
  if (!tap || C2) return; let best = null;
  for (const o of G.vis) if (has(o.draw[cross])) { const d = Math.abs(G.y(o.draw[cross]) - py); if (d < 16 && (!best || d < best.d)) best = {d, y:o.y}; }
  if (best) pick(best.y, true);
});
function pick(y, stay){ sel = sel === y && !stay ? null : y; chart(); chips(); ranks(); }
function chips(){
  const box = $('years'), left = box.scrollLeft; box.textContent = '';
  for (const o of C.years) {
    const i = el('i'), b = el('button', 'chip year' + (o.hidden ? ' off' : ''), i, label(o.y)); b.type = 'button'; i.style.background = o.y === sel ? 'currentColor' : mix(o);
    b.setAttribute('aria-pressed', o.y === sel);
    b.onclick = () => { if (o.hidden) { hidden = hidden.filter(y => y !== o.y); sel = o.y; draw(); } else pick(o.y); };
    box.append(b);
  }
  box.scrollLeft = left;
  const o = C.years.find(q => q.y === sel);
  if (!o) { fill($('picked'), el('span', 'mute', C.years.length ? (hidden.length ? 'Tap a crossed-out year to bring it back.' : 'Tap a year to highlight or hide it.') : 'KNMI has no earlier years for this station.')); return; }
  const h = el('button', 'btn', 'Hide'); h.type = 'button'; h.onclick = () => { hidden.push(o.y); sel = null; draw(); };
  fill($('picked'), el('span', '', el('b', '', label(o.y) + ' '), has(o.stat) ? `${show(S.k, o.stat)}${C.done ? '' : ' at this point'}, ${diffText(S.k, o.stat - C.value, label(p.y))}${!C.done && has(o.whole) ? `. Whole ${p.kind}: ${show(S.k, o.whole)}` : ''}` : has(o.whole) ? `Whole ${p.kind}: ${show(S.k, o.whole)}` : 'Too many days are missing'), h);
}
function duo(){
  const on = !!S.other; $('duoCard').hidden = !on; if (!on) return;
  const a = place()[1], b = otherName(), o = data(S.other), D = Y.places(data().st, o.st, p);
  $('duoTitle').textContent = `${a} and ${b}`; $('duo').textContent = '';
  if (!o.st.days) { $('duoSay').textContent = o.busy ? `Getting the figures of ${b} from KNMI…` : `No figures of ${b} yet.`; return; }
  if (D.to < 0 || !D.days) { $('duoSay').textContent = `No shared days in ${title()}.`; return; }
  $('duoSay').textContent = D.warmer >= D.colder ? `${a} was the warmer one on ${D.warmer} of ${D.days} days.` : `${b} was the warmer one on ${D.colder} of ${D.days} days.`;
  const th = (t, c) => { const i = c && el('i'); if (i) i.style.background = c; return el('th', '', i || null, t); };
  $('duo').append(el('tr', '', th(title()), th(a, 'var(--acc)'), th(b, 'var(--two)'), th('Differs')));
  for (const r of D.rows) { const d = has(r.a) && has(r.b) ? r.a - r.b : null, t = has(d) ? show(r.k, d) : '–'; $('duo').append(el('tr', '', el('td', '', MEASURES[r.k].name), el('td', '', show(r.k, r.a)), el('td', '', show(r.k, r.b)), el('td', '', d > 0 && /[1-9]/.test(t) ? '+' + t : t))); }
}
function ranks(){
  const box = $('ranks'); box.textContent = '';
  const l = C.years.filter(o => !o.hidden && has(o.stat)).map(o => ({y:o.y, v:o.stat})); $('rankCard').hidden = !l.length || !has(C.value); if ($('rankCard').hidden) return;
  l.push({y:p.y, v:C.value, me:true}); l.sort((a, b) => b.v - a.v);
  const lo = l[l.length - 1].v, hi = l[0].v, at = v => hi === lo ? 50 : 4 + 92 * (v - lo) / (hi - lo);
  $('rankWhat').textContent = `${MEASURES[S.k].high} first${C.done ? '' : `, up to ${dm(Y.slotDay(C.sl[C.upto], p.y))}`}`;
  l.forEach((o, i) => {
    const u = el('u'), d = el('i'), r = el('button', 'rank' + (o.me ? ' me' : o.y === sel ? ' sel' : ''), el('span', 'mute small', String(i + 1)), el('span', 'y', label(o.y)), el('span', 't', u, d), el('span', 'v', show(S.k, o.v)));
    r.type = 'button'; u.style.left = at(C.avg) + '%'; d.style.left = at(o.v) + '%'; if (o.me) r.disabled = true; else r.onclick = () => pick(o.y); box.append(r);
  });
  box.append(el('p', 'small mute', 'The small line marks the average of the earlier years.'));
}
function stripes(){
  const a = C.all; $('stripeCard').hidden = a.length < 15; if (a.length < 15) return;
  const what = p.kind === 'year' ? 'year' : partName();
  $('stripeTitle').textContent = `Every ${what} since ${label(a[0].y)}${C.done ? '' : `, up to ${dm(Y.slotDay(C.sl[C.upto], p.y))}`}`;
  $('stripes').innerHTML = stripesSvg(S.k, a, 360, 96, stripeAt);
  fill($('ends'), el('span', '', label(a[0].y)), el('span', '', label(a[a.length - 1].y)));
  $('stripeKey').textContent = isTemp(S.k) ? 'Red is warmer, blue is colder than the average of all these years.' : `The stronger the colour, the ${{RH:'wetter', SQ:'sunnier', FG:'windier'}[S.k]} the year.`;
  stripeRead();
}
function stripeRead(){
  const a = C.all, w = a.find(q => q.y === stripeAt) || a.find(q => q.y === p.y), M = MEASURES[S.k]; if (!w) { $('stripeRead').textContent = 'Slide over the stripes to read a year.'; return; }
  const h = 1 + a.filter(q => q.v > w.v).length, l = 1 + a.filter(q => q.v < w.v).length;
  fill($('stripeRead'), el('b', '', label(w.y)), ` ${show(S.k, w.v)}, ${rankWord(Math.min(h, l), h <= l ? M.high : M.low)} of ${a.length}`);
}
touch($('stripes'), x => { const a = C.all; if (!a.length) return; const y = a[0].y + Math.floor(x / 360 * (a[a.length - 1].y - a[0].y + 1)), o = a.find(q => q.y === y); if (o && y !== stripeAt) { stripeAt = y; stripes(); } });

// ---------- controls ----------
const limits = (kind = p.kind) => ({last:Y.current(kind, Y.reach(data().fc, today())), // the forecast opens the next month or year
   first:data().st.days ? Y.parts(data().st.start).y : Y.parts(today()).y - 10});
const idx = q => q.y * 12 + q.m;
function controls(){
  segment($('kinds'), p.kind, v => {
    const t = today(), isNow = JSON.stringify(p) === JSON.stringify(Y.current(p.kind, t)); S.kind = v; save(); // stay in the time you were looking at
    go(isNow ? Y.current(v, t) : v === 'month' ? {kind:v, y:p.y, m:p.m} : Y.current(v, Y.num(p.y, p.m, 1)));
  });
  segment($('adds'), S.add ? '1' : '', v => { S.add = !!v; save(); draw(); });
  measureChips($('measures'), S.k, k => { S.k = k; save(); draw(); });
  const {last, first} = limits(), ys = []; for (let y = last.y; y >= first; y--) ys.push([y, label(y)]);
  $('part').hidden = p.kind === 'year';
  options($('part'), p.kind === 'month' ? MON.map((m, i) => [i + 1, m]) : [3, 6, 9, 12].map(m => [m, SEASON[m]]), p.m); options($('yr'), ys, p.y);
  $('prev').disabled = p.y <= first && p.m <= 3; $('next').disabled = idx(p) >= idx(last);
  $('count').value = S.count; options($('other'), [[0, 'None'], ...STATIONS.filter(s => s[0] !== S.stn).map(s => [s[0], s[1]])], S.other);
}
function go(q){ const {last, first} = limits(q.kind); if (idx(q) > idx(last)) q = {...last}; if (q.y < first) q.y = first; p = q; cross = sel = stripeAt = null; hidden = []; draw(); }
$('prev').onclick = () => go(Y.step(p, -1)); $('next').onclick = () => go(Y.step(p, 1));
$('part').onchange = e => { const m = +e.target.value, {last} = limits(); go({kind:p.kind, y:idx({y:p.y, m}) > idx(last) ? p.y - 1 : p.y, m}); };
$('yr').onchange = e => go({kind:p.kind, y:+e.target.value, m:p.m});
$('count').onchange = e => { S.count = +e.target.value; save(); hidden = []; draw(); };
$('other').onchange = async e => { S.other = +e.target.value; save(); cross = null; if (S.other) await open(S.other); draw(); if (S.other) update(S.other); };
$('shareChart').onclick = e => share({title:`${cap(MEASURES[S.k].long)}, ${title()}${C2 ? `: ${place()[1]} and ${otherName()}` : ` in ${place()[1]}`}`, sub:C.ahead || has(C.value) ? `${show(S.k, C.ahead ? C.ahead.v : C.value)}${C.ahead ? ' expected' : C.done ? '' : ' so far'}. ${$('say').textContent}` : '', svg:$('chart').querySelector('svg'), keys:$('key').items}, e.currentTarget);
$('shareStripes').onclick = e => share({title:`${$('stripeTitle').textContent} in ${place()[1]}`, sub:`${cap(MEASURES[S.k].long)}. ${$('stripeRead').textContent}.`, svg:$('stripes').querySelector('svg'), tall:.42}, e.currentTarget);

openCompare = (k, q) => { S.k = k; S.kind = q.kind; save(); go(q); showTab('compare', true); };
Views.compare = {draw, reset(){ sel = cross = stripeAt = null; hidden = []; }, newDay(){ if (JSON.stringify(p) === JSON.stringify(Y.current(p.kind, seen))) p = Y.current(p.kind, today()); seen = today(); cross = null; }};
}
