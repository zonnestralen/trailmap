'use strict';
// The start screen: today, this month and one thing worth knowing. Each opens the screen behind it.
{
let at = 0, key = ''; // which story is shown, and of which day and station
const big = (id, v, label) => fill($(id), el('span', 'value', v), el('span', '', label));

// ---------- today ----------
/** From the coldest to the warmest this date has been, with today's minimum to maximum on it. */
function range(rec, o){
  if (!rec.TN || !rec.TX || !has(o.TN) || !has(o.TX)) return '';
  const W = widthOf($('hToday')) - 32, lo = Math.min(rec.TN.TN, o.TN), hi = Math.max(rec.TX.TX, o.TX), x = v => 5 + (W - 10) * (v - lo) / (hi - lo || 1), a = x(o.TN), b = Math.max(a + 8, x(o.TX)), mid = Math.max(74, Math.min(W - 74, (a + b) / 2));
  return `<svg viewBox="0 0 ${W} 62" aria-hidden="true"><path d="M5 27H${W - 5}" stroke="var(--track)" stroke-width="10" stroke-linecap="round"/><path d="M${f1(a)} 27H${f1(b)}" stroke="var(--acc)" stroke-width="10" stroke-linecap="round"/>`
    + `<text class="me" x="${f1(mid)}" y="14" text-anchor="middle">${show('TN', o.TN)} to ${show('TX', o.TX)}</text><text x="0" y="54">${show('TN', rec.TN.TN)} in ${rec.TN.y}</text><text x="${W}" y="54" text-anchor="end">${show('TX', rec.TX.TX)} in ${rec.TX.y}</text></svg>`;
}
function today1(){
  const {st, fc, busy} = data(), t = today(), q = Y.parts(t), {list, rec} = Y.thisDay(st, q.m, q.d, fc, t), now = list[0]?.y === q.y && has(list[0].TG) ? list[0] : null;
  const ten = list.filter(o => !o.est && o !== now && has(o.TG)).slice(0, 10), avg = K.mean(ten.map(o => o.TG)), date = `${q.d} ${MON[q.m - 1]}`;
  $('hDate').textContent = `${weekday(t)} ${date}`;
  if (now) big('hTodayBig', show('TG', now.TG), now.est ? 'expected average' : 'average temperature'); else big('hTodayBig', has(avg) ? show('TG', avg) : '–', 'usual on this date');
  $('hTodaySay').textContent = !st.days ? (busy ? 'Getting the figures from KNMI…' : 'No figures yet.') : now && ten.length ? `${cap(diffText('TG', now.TG - avg, `on ${date} in the ${ten.length} years before`))}.` : data().failed ? 'No forecast right now.' : '';
  $('hTodayBar').innerHTML = now ? range(rec, now) : '';
  // your own days in the next two weeks
  const near = S.dates.map(o => { const y = q.m * 100 + q.d > o.m * 100 + o.d ? q.y + 1 : q.y; return {o, y, in:Y.num(y, o.m, Math.min(o.d, Y.dim(y, o.m))) - t}; }).filter(z => z.in <= 14).sort((a, b) => a.in - b.in)[0];
  $('hOwn').hidden = !near;
  if (near) { $('hOwn').textContent = `${near.o.name} ${near.in === 0 ? 'is today' : near.in === 1 ? 'is tomorrow' : `is in ${near.in} days`}`; $('hOwn').onclick = () => openDay(near.o.m, near.o.d, near.o); }
}

// ---------- this month ----------
function month1(){
  const {st, fc} = data(), t = today(), last = Y.lastDay(st); let p = Y.current('month', t);
  if (last === null || last < Y.num(p.y, p.m, 2)) p = Y.step(p, -1); // one measured day says nothing about a month
  const C = Y.compare(st, {k:'TG', p, count:S.count, fc}), n = C.years.filter(o => has(o.stat)).length;
  $('hMonthTitle').textContent = `${MON[p.m - 1]}${C.done ? '' : ' so far'}`;
  big('hMonthBig', show('TG', C.value), 'average temperature');
  $('hMonthSay').textContent = has(C.value) && n ? `${cap(diffText('TG', C.value - C.avg, `the average of the ${n} years before`))}, and the ${rankWord(Math.min(C.hiRank, C.loRank), C.hiRank <= C.loRank ? 'warmest' : 'coldest')} of ${C.of}.` : '';
  $('hMonthChart').innerHTML = spark(C); $('hMonthGo').onclick = () => openCompare('TG', p);
}
function spark(C){
  const W = widthOf($('hMonthChart')), H = 92, n = C.sl.length, vals = [...C.mine, ...C.band.flatMap(o => o ? [o.lo.v, o.hi.v] : [])].filter(has); if (!vals.length) return '';
  const lo = Math.min(...vals), hi = Math.max(...vals), x = i => 4 + (W - 10) * i / (n - 1), y = v => 6 + (H - 12) * (1 - (v - lo) / (hi - lo || 1));
  const path = (a, i0, i1) => { let d = '', pen = false; for (let i = i0; i <= i1; i++) { if (!has(a[i])) { pen = false; continue; } d += (pen ? 'L' : 'M') + f1(x(i)) + ' ' + f1(y(a[i])); pen = true; } return d; };
  const line = (d, c, w, o = '') => d ? `<path d="${d}" fill="none" stroke="${c}" stroke-width="${w}" stroke-linecap="round" stroke-linejoin="round" ${o}/>` : '', b = C.band.map((o, i) => o && [i, o]).filter(Boolean);
  const e = C.upto >= 0 && has(C.mine[C.upto]) ? `<circle cx="${f1(x(C.upto))}" cy="${f1(y(C.mine[C.upto]))}" r="5" fill="var(--acc)" stroke="var(--card)" stroke-width="2"/>` : '';
  return `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="Each day of this month between the lowest and highest of earlier years">${b.length > 1 ? `<path fill="var(--band)" d="M${b.map(([i, o]) => `${f1(x(i))} ${f1(y(o.hi.v))}`).join('L')}L${b.slice().reverse().map(([i, o]) => `${f1(x(i))} ${f1(y(o.lo.v))}`).join('L')}Z"/>` : ''}`
    + line(path(C.band.map(o => o && o.avg), 0, n - 1), 'var(--ink)', 1.6) + line(path(C.mine, 0, C.upto), 'var(--acc)', 3) + (C.fcTo > C.upto ? line(path(C.mine, Math.max(0, C.upto), C.fcTo), 'var(--acc)', 2.8, 'stroke-dasharray="0.1 6"') : '') + e + '</svg>';
}

// ---------- worth knowing ----------
const THING = {frost:'frost days', ice:'ice days', warm:'warm days', summer:'summer days', tropical:'tropical days', dry:'dry days', heat:'heat waves'};
const place1 = (r, high, low) => r.rank === 1 && !r.tie ? `the ${r.high ? high : low} since ${r.first}` : `the ${rankWord(r.rank, r.high ? high : low)} of ${r.of} years`;
const bars = (l, y) => { const W = widthOf($('hMonthChart')); return barsSvg(l, W, {on:y, H:120}).svg; };
const stripes = (k, l, y) => `<div class="stripes">${stripesSvg(k, l, 360, 60, y)}</div><div class="ends"><span>${l[0].y}</span><span>${l[l.length - 1].y}</span></div>`;
/** {v, label, say, chart, go: what the card opens, cue} */
function tell(s){
  const M = MEASURES[s.k], upto = s.cut?.open ? ` up to ${s.cut.d} ${MON[s.cut.m - 1]}` : '';
  if (s.id === 'ahead') return {v:show(s.k, s.v), label:`expected on ${weekday(s.n)}`, say:`${s.over > 0 ? 'That would be a new record' : 'Close to the record'} for ${dm(s.n).replace(/ .*/, '')} ${MON[Y.parts(s.n).m - 1]}. The ${s.k === 'TX' ? 'warmest' : 'coldest'} so far was ${show(s.k, s.rec)} in ${s.recY}.`, go:() => openDay(Y.parts(s.n).m, Y.parts(s.n).d), cue:'See this date'};
  if (s.id === 'count') return {v:String(s.v), label:`${s.v === 1 ? THING[s.c].slice(0, -1) : THING[s.c]} in ${s.y}`, say:`${cap(place1(s.r, 'most', 'fewest'))}${upto ? ', counted' + upto : ''}.`, chart:bars(s.list, s.y), go:() => openCount('days', s.c, s.y), cue:'See all counters'};
  if (s.id === 'year') return {v:show('TG', s.v), label:`average in ${s.y}${upto ? ' so far' : ''}`, say:`${cap(place1(s.r, 'warmest', 'coldest'))}${upto ? ', compared' + upto : ''}.`, chart:stripes('TG', s.list, s.y), go:() => showTab('long', true), cue:'See the long term'};
  if (s.id === 'month') return {v:show(s.k, s.v), label:`${M.sum ? `of ${s.k === 'RH' ? 'rain' : 'sun'}` : M.long} in ${MON[s.m - 1]}`, say:`${s.r.rank === 1 && !s.r.tie ? `The ${s.r.high ? M.high : M.low} ${MON[s.m - 1]} since ${s.r.first}` : `The ${rankWord(s.r.rank, s.r.high ? M.high : M.low)} ${MON[s.m - 1]} of ${s.r.of}`}.`, chart:M.sum ? bars(s.list.map(o => ({y:o.y, v:o.v / 10})), s.y) : stripes(s.k, s.list, s.y), go:() => openCompare(s.k, {kind:'month', y:s.y, m:s.m}), cue:'Compare this month'};
  if (s.id === 'winter') return {v:(s.v / 10).toFixed(1), label:`cold points, winter ${yearLabel(s.y, true)}`, say:`At this point, ${s.r.rank === 1 && !s.r.tie ? `the coldest winter since ${s.r.first}` : `the ${rankWord(s.r.rank, 'coldest')} of ${s.r.of} winters`}.`, chart:bars(s.list.map(o => ({y:o.y, v:o.v / 10})), s.y), go:() => openCount('winter'), cue:'See the winter score'};
  if (s.id === 'run') return {v:String(s.days), label:{dry:'dry days in a row', wet:'days with rain in a row', frosty:'nights of frost in a row', hot:'days of 25° or more in a row'}[s.c], say:`Counted up to ${dm(s.n)}, the last day KNMI has measured.`, go:() => showTab('calendar', true), cue:'See the calendar'};
  return {v:show(s.k, s.v), label:`on this date in ${s.y}`, say:`The ${s.k === 'TX' ? 'warmest' : 'coldest'} ${Y.parts(s.n).d} ${MON[Y.parts(s.n).m - 1]} ${place()[1]} has measured.`, go:() => openDay(Y.parts(s.n).m, Y.parts(s.n).d), cue:'See this date'};
}
function story(){
  const {st, fc} = data(), t = today(), k = S.stn + '/' + t; if (k !== key) { key = k; at = 0; }
  const list = Moments.turn(Moments.stories(st, fc, t), t); $('hStory').hidden = !list.length; if (!list.length) return;
  at %= list.length; const o = tell(list[at]);
  big('hStoryBig', o.v, o.label); $('hStorySay').textContent = o.say; $('hStoryChart').innerHTML = o.chart || ''; $('hStoryGo').textContent = o.cue; $('hStoryGo').onclick = o.go;
  $('hNext').hidden = list.length < 2; $('hNext').setAttribute('aria-label', `Next fact, ${at + 1} of ${list.length} shown`); fill($('hDots'), ...list.map((_, i) => el('i', i === at ? 'on' : ''))); $('hDots').hidden = list.length < 2;
}
$('hTodayGo').onclick = () => { const q = Y.parts(today()); openDay(q.m, q.d); };
$('hNext').onclick = () => { at++; story(); };

// ---------- the summary of the last whole month ----------
function summary1(){
  const {st} = data(), l = Moments.lastMonth(st), M = l && Moments.month(st, l.y, l.m), ok = M && has(M.per.TG.v); $('hSum').hidden = !ok; if (!ok) return;
  $('hSumTitle').textContent = `${MON[l.m - 1]} in one picture`; $('hSumGo').onclick = () => openSummary(l.y, l.m);
  $('hSumDays').innerHTML = `<svg viewBox="0 0 ${M.days.length * 10} 26" preserveAspectRatio="none" aria-hidden="true">${M.days.map((o, i) => has(o.TG) ? `<rect x="${i * 10}" width="8.500" height="26" rx="2" fill="${ramp('temp', (o.TG + 100) / 400)}"/>` : '').join('')}</svg>`;
}
Views.home = {draw(){ today1(); month1(); story(); summary1(); }, reset(){ at = 0; }};
}
