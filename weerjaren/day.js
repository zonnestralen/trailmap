'use strict';
// One day: a date through all the years, with your own days (birthdays, holidays) to choose from.
let openDay; // the start screen and the calendar jump here
{
let day = Y.parts(today()), mine = null, all = false, seen = today();
const VERB = {TX:'Warmest', TN:'Coldest', RH:'Most rain', SQ:'Most sun', FG:'Most wind'};
const fact = (v, t) => el('div', '', el('b', '', v), el('span', '', t));
function chips(){
  const t = Y.parts(today()), list = [{name:'Today', m:t.m, d:t.d}, {name:'Christmas Day', m:12, d:25}, ...S.dates], box = $('dates'); box.textContent = '';
  const cur = list.find(o => o === mine) || list.find(o => o.m === day.m && o.d === day.d && !o.y);
  for (const o of list) { const b = el('button', 'chip', o.name); b.type = 'button'; b.setAttribute('aria-pressed', o === cur); b.onclick = () => { day = {m:o.m, d:o.d}; mine = S.dates.includes(o) ? o : null; all = false; draw(); }; box.append(b); }
  const add = el('button', 'chip add', '+ Add a day'); add.type = 'button'; add.onclick = () => { $('dateForm').reset(); showDialog('dateDlg'); }; box.append(add);
}
function draw(){
  const {st, fc, busy} = data(), {list, rec} = Y.thisDay(st, day.m, day.d, fc, today()), name = `${day.d} ${MON[day.m - 1]}`;
  options($('dm'), MON.map((m, i) => [i + 1, m]), day.m); options($('dd'), Array.from({length:Y.dim(2024, day.m)}, (_, i) => [i + 1, String(i + 1)]), day.d); chips();
  const past = list.filter(o => !o.est && has(o.TG)), now = list[0] && list[0].y === Y.parts(today()).y ? list[0] : null, ten = past.filter(o => o !== now).slice(0, 10), avg = K.mean(ten.map(o => o.TG));
  $('daySay').textContent = !past.length ? (busy ? 'Getting the figures…' : 'No figures yet.')
    : now && has(now.TG) && ten.length ? `${name}: ${now.est ? 'expected ' : ''}${show('TG', now.TG)} on average, ${diffText('TG', now.TG - avg, `in the ${ten.length} years before`)}.`
    : ten.length ? `${name} was ${show('TG', avg)} on average in the last ${ten.length} years.` : '';
  that(list, past);
  $('recSince').textContent = past.length ? `since ${past[past.length - 1].y}` : '';
  fill($('recs'), ...['TX', 'TN', 'RH', 'SQ', 'FG'].filter(k => rec[k]).map(k => fact(show(k, rec[k][k], true), `${VERB[k]}, ${rec[k].y}`)));
  const o = past.length ? K.odds(st, day.m, day.d) : null; $('odds').textContent = '';
  if (o) for (const [id, t] of [['wet', 'Rain, 1 mm or more'], ['sun', 'An hour of sun or more'], ['frost', 'Frost'], ['warm', '20° or more']]) if (o[id][1]) { const u = el('u'); u.style.width = 100 * o[id][0] / o[id][1] + '%'; $('odds').append(el('span', '', t), el('i', '', u), el('span', 'num', `${o[id][0]} of ${o[id][1]} years`)); }
  years(list, now);
}
/** The very day of a saved date with a year. */
function that(list, past){
  $('thatCard').hidden = !mine; if (!mine) return;
  $('thatTitle').textContent = mine.name; $('that').textContent = '';
  const o = mine.y ? list.find(q => q.y === mine.y && !q.est) : null, n = mine.y && mine.d <= Y.dim(mine.y, mine.m) ? Y.num(mine.y, mine.m, mine.d) : null;
  if (!o) { $('thatSay').textContent = !mine.y ? 'Saved for every year.' : n > today() ? `${weekday(n)} ${dmy(n)} is still to come.` : `${place()[1]} has no figures for ${dmy(n)}.`; return; }
  const r = 1 + past.filter(q => q.TG > o.TG).length, l = 1 + past.filter(q => q.TG < o.TG).length;
  $('thatSay').textContent = `${weekday(n)} ${dmy(n)}${has(o.TG) ? `, the ${rankWord(Math.min(r, l), r <= l ? 'warmest' : 'coldest')} of ${past.length} on this date` : ''}.`;
  fill($('that'), has(o.TG) && fact(show('TG', o.TG), 'Average'), has(o.TX) && fact(`${show('TN', o.TN)} – ${show('TX', o.TX)}`, 'Minimum to maximum'), has(o.RH) && fact(o.RH > 0 ? show('RH', o.RH, true) : 'Dry', 'Rain'), has(o.SQ) && fact(show('SQ', o.SQ, true), 'Sun'), has(o.FG) && fact(show('FG', o.FG), 'Average wind'));
}
function years(list, now){
  const box = $('dayList'), ax = $('dayAxis'), full = list.filter(o => has(o.TX) && has(o.TN)), shown = all ? full : full.slice(0, 11); box.textContent = ax.textContent = '';
  if (!all && mine?.y) { const o = full.find(q => q.y === mine.y); if (o && !shown.includes(o)) shown.push(o); }
  $('dayMore').hidden = all || full.length <= 11; if (!shown.length) return;
  const lo = Math.floor(Math.min(...shown.map(o => o.TN)) / 50) * 50, hi = Math.ceil(Math.max(...shown.map(o => o.TX)) / 50) * 50, x = v => 100 * (v - lo) / (hi - lo || 1);
  for (let v = lo; v <= hi; v += hi - lo > 250 ? 100 : 50) { const s = el('span', '', show('TG', v).replace('.0', '')); s.style.left = x(v) + '%'; ax.append(s); }
  shown.forEach((o, i) => {
    const b = el('i'), t = el('span', 't', b); b.style.left = x(o.TN) + '%'; b.style.width = x(o.TX) - x(o.TN) + '%';
    if (has(o.TG)) { const u = el('u'); u.style.left = x(o.TG) + '%'; t.append(u); }
    box.append(el('div', 'day' + (i ? '' : ' first') + (o === now ? ' now' : mine?.y === o.y ? ' mine' : '') + (o.est ? ' est' : ''), el('span', '', String(o.y)), t,
      el('span', 'v', `${show('TN', o.TN)} – ${show('TX', o.TX)}`, el('small', '', o.est ? 'forecast' : o.RH > 0 ? show('RH', o.RH, true) + ' rain' : has(o.RH) ? 'dry' : ''))));
  });
}
const go = (m, d) => { day = {m, d}; mine = null; all = false; draw(); };
const move = n => { const q = Y.parts(Y.num(2024, day.m, day.d) + n); go(q.m, q.d); }; // 2024: a leap year, so 29 February takes part
$('dprev').onclick = () => move(-1); $('dnext').onclick = () => move(1);
$('dd').onchange = e => go(day.m, +e.target.value); $('dm').onchange = e => { const m = +e.target.value; go(m, Math.min(day.d, Y.dim(2024, m))); };
$('dayMore').onclick = () => { all = true; draw(); };
$('dateDrop').onclick = () => { S.dates = S.dates.filter(o => o !== mine); mine = null; save(); draw(); };
$('dateCancel').onclick = () => $('dateDlg').close();
$('dateForm').onsubmit = () => {
  const n = Y.fromIso($('dateDate').value), q = Y.parts(n), o = {name:$('dateName').value.trim() || dmy(n), y:q.y, m:q.m, d:q.d};
  S.dates.push(o); save(); day = {m:o.m, d:o.d}; mine = o; all = false; draw(); $('dates').scrollLeft = 1e4;
};
openDay = (m, d, own) => { go(m, d); mine = S.dates.includes(own) ? own : null; showTab('day', true); };
Views.day = {draw, reset(){}, newDay(){ const o = Y.parts(seen); if (!mine && o.m === day.m && o.d === day.d) day = Y.parts(today()); seen = today(); }};
}
