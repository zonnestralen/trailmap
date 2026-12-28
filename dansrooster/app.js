'use strict';
// DansPlanner (first called Dansrooster; ids, tags and the file name keep that name, or installed apps would no longer find updates): shows what the native part read from the school's timetable (Logic.java works out styles, levels and dates).
const $ = id => document.getElementById(id), N = window.Capacitor?.Plugins?.Dansrooster;
const DAY = ['', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
const STYLE = {la:'Salsa', cuban:'Cuban', rueda:'Rueda', lady:'Ladies', fusion:'Bach.', domin:'Domin.', kizomba:'Kizom.', zouk:'Zouk', brazil:'Brazil', belly:'Belly', other:'Other'};
const STYLES = {la:'LA style', cuban:'Cuban', rueda:'Rueda', lady:'Ladystyling', fusion:'Bachata fusion', domin:'Bachata dominicana', kizomba:'Kizomba', zouk:'Zouk', brazil:'Brazilian', belly:'Belly dance', other:'Other'}, SALSA = ['la', 'cuban', 'rueda', 'lady'];
const LEVEL = ['All', 'Beginner', 'Intermediate', 'Advanced'];
let HOLIDAYS = []; // official school holidays, from Logic.java
const STAR = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 3.500l2.600 5.400 5.900.8-4.300 4.100 1 5.900-5.200-2.800-5.200 2.800 1-5.900-4.300-4.100 5.900-.8z"/></svg>';
const map = l => 'geo:0,0?q=' + encodeURIComponent(l.where || 'Rietschans 67, 2352 BB Leiderdorp');
let D = {lessons:[], periods:[], breaks:[]}, C = {stars:[], remind:true, lead:60, changes:true, parties:true, off:[]}, news = [], cal = {}, sabaki = false, allowed = true;
let F = {styles:SALSA, level:0, day:0, season:'', all:false}, month = '', day = '', tab = 'week', shown = null, busy = false, failed = '';
try { F = Object.assign(F, JSON.parse(localStorage.filter || '{}')); } catch (e) { /* start without filters */ }

// ---------- small helpers ----------
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`);
const now = () => { const p = Object.fromEntries(new Intl.DateTimeFormat('en-CA', {timeZone:'Europe/Amsterdam', year:'numeric', month:'2-digit', day:'2-digit', hour:'2-digit', minute:'2-digit', hourCycle:'h23'}).formatToParts(new Date()).map(x => [x.type, x.value])); return `${p.year}-${p.month}-${p.day}T${p.hour}:${p.minute}`; };
const today = () => now().slice(0, 10);
const date = (iso, o) => new Date(iso + 'T12:00Z').toLocaleDateString('en-GB', {timeZone:'UTC', ...o});
const short = iso => date(iso, {day:'numeric', month:'short'}), long = iso => date(iso, {weekday:'long', day:'numeric', month:'long'});
const apart = iso => Math.round((Date.parse(iso) - Date.parse(today())) / 864e5);
const near = iso => { const n = apart(iso); return n === 0 ? 'Today' : n === 1 ? 'Tomorrow' : long(iso); };
const starred = l => C.stars.includes(l.id), byId = id => D.lessons.find(l => l.id === id);
const ahead = l => l.dates.filter(d => d >= today());
const over = l => l.dates.length > 0 && !ahead(l).length;
const starBtn = l => `<button class="icon star" type="button" data-star="${l.id}" aria-pressed="${starred(l)}" aria-label="${starred(l) ? 'Remove from my lessons' : 'Add to my lessons'}">${STAR}</button>`;
const cls = l => l.style || l.kind;
const chosen = l => l.kind !== 'lesson' || F.styles.includes(l.style);
const inside = (d, list) => list.find(b => d >= b[0] && d <= b[1]);
/** In an official holiday that the dance school's own list of breaks does not cover: nobody knows for sure. */
const unsure = (l, d) => l.kind === 'lesson' && l.dates.length > 1 && !!inside(d, HOLIDAYS) && !inside(d, D.breaks);
/** Lesson 3 of 10; the first and the last one stand out. */
const nth = (l, i) => l.kind !== 'lesson' || l.dates.length < 2 ? '' : i === 0 ? `<em>first of ${l.dates.length} lessons</em>` : i === l.dates.length - 1 ? `<em>last of ${l.dates.length} lessons</em>` : `lesson ${i + 1} of ${l.dates.length}`;
const CHECK = '<br>School holiday: check with the school';
const REGION = {dos:'Dos Bailadores', leiden:'Leiden and towns around it', denhaag:'Den Haag', alphen:'Alphen aan den Rijn', snowworld:'SnowWorld in Zoetermeer', bimhuis:'Bimhuis in Amsterdam'}, AREA = {dos:'Leiderdorp', leiden:'Leiden area', denhaag:'Den Haag', alphen:'Alphen', snowworld:'SnowWorld', bimhuis:'Bimhuis'};
/** Is this party in a region that is switched on? */
const inRegion = l => !C.off.includes(l.away ? l.region : 'dos');
/** Venue, street and town: "SnowWorld, Buytenparklaan 30, Zoetermeer". */
const spot = l => l.away ? (!l.room || l.where.startsWith(l.room) ? l.where : `${l.room}, ${l.where}`) : l.where && !l.where.startsWith('Rietschans') ? l.where : 'Dos Bailadores, Rietschans 67, Leiderdorp';
const until = l => l.end ? 'until ' + l.end : '';
/** What is under the name of a party: the place, then what it costs. */
const about = l => `${l.cancelled ? '<em class="gone">Cancelled</em><br>' : ''}<span class="spot">${esc(spot(l))}</span>` + (l.away ? `${[l.who !== l.room ? esc(l.who) : '', esc(l.price), until(l), l.music === 'latin' ? 'style not stated' : l.music === 'mix' ? 'Latin mix' : '', l.weekly ? 'every week' : '', l.sabaki ? 'via Sabaki' : ''].filter(Boolean).join(', ')}`
  : [l.kind === 'trial' ? 'Free' : esc(l.price), esc(l.ticket), until(l), l.full ? 'sign-up closed' : ''].filter(Boolean).join(', '));
const sig = l => l.time + l.dates.join() + l.room + (l.kind === 'lesson' ? '' : l.where); // the place is in the event too

// ---------- the timetable ----------
const season = () => D.periods.some(p => p.id === F.season) ? F.season : D.period;
const fits = l => !F.level || !l.level || l.level === F.level;
const salsa = () => F.styles.length === SALSA.length && SALSA.every(s => F.styles.includes(s));
function row(l, sub, past = over(l)){
  return `<div class="item ${cls(l)}${l.cancelled ? ' cancelled' : ''}${past ? ' past' : ''}"><button class="open" type="button" data-open="${l.id}"><time>${l.time}</time><span><b>${esc(l.title)}</b><span>${sub}</span></span></button>${starBtn(l)}</div>`;
}
const place = l => [l.who, l.room].filter(Boolean).map(esc).join(', ') + (l.full ? ', sign-up closed' : '');
function week(){
  const every = D.lessons.filter(l => l.kind === 'lesson' && l.period === season()), all = every.filter(chosen), days = [...new Set(all.map(l => l.day))].sort();
  if (!days.includes(F.day)) F.day = 0;
  // What the filters leave out must be visible without opening them.
  const only = [F.level ? ['level', LEVEL[F.level]] : 0, season() !== D.period ? ['season', D.periods.find(p => p.id === season()).name] : 0, F.day ? ['day', DAY[F.day]] : 0].filter(Boolean);
  $('only').hidden = !only.length || !every.length; $('only').innerHTML = only.map(([k, t]) => `<button class="chip" type="button" data-drop="${k}" aria-label="Remove filter ${esc(t)}"><span>${esc(t)}</span><svg viewBox="0 0 12 12" aria-hidden="true"><path d="M2.500 2.500l7 7M9.500 2.500l-7 7"/></svg></button>`).join('');
  const hours = [...new Set(all.map(l => l.time.slice(0, 2)))].sort();
  $('grid').style.gridTemplateColumns = `22px repeat(${days.length},1fr)`;
  $('grid').innerHTML = !all.length ? '' : '<span></span>' + days.map(d => `<button class="d" type="button" data-day="${d}" aria-pressed="${F.day === d}" aria-label="${DAY[d]}">${DAY[d].slice(0, 3)}</button>`).join('') + hours.map(h => `<span class="h">${+h}</span>` + days.map(d => '<div class="cell">' + all.filter(l => l.day === d && l.time.startsWith(h)).map(l =>
    `<button class="tile ${l.style}${starred(l) ? ' on' : ''}${fits(l) && (!F.day || F.day === d) ? '' : ' dim'}" type="button" data-open="${l.id}" aria-label="${esc(`${l.title}, ${DAY[d]} ${l.time}`)}"><small>${l.time.endsWith(':00') ? STYLE[l.style] : l.time}</small><b${l.short.length > 2 ? ' class="w"' : ''}>${esc(l.short)}</b></button>`).join('') + '</div>').join('')).join('');
  const list = all.filter(l => fits(l) && (!F.day || l.day === F.day)), first = all.map(l => l.start).filter(Boolean).sort()[0], br = D.breaks.filter(b => b[1] >= today());
  $('facts').textContent = !all.length ? '' : [first > today() ? `Lessons start on ${long(first)}.` : '', ...br.map(b => b[0] === b[1] ? `No lessons on ${long(b[0])}.` : `No lessons from ${short(b[0])} to ${short(b[1])}.`)].filter(Boolean).join(' ');
  $('days').innerHTML = !all.length ? (every.length ? '<div class="empty"><b>No lessons in your styles</b><p>Choose which dance styles you want to see.</p><button class="btn wide" type="button" data-filter>Choose styles</button></div>' : busy ? '<div class="empty"><b>Getting the timetable…</b></div>' : `<div class="empty"><b>No lessons to show</b><p>${failed ? 'The timetable could not be loaded yet.' : 'The school has no lessons on its timetable at the moment.'}</p><button class="btn wide" type="button" data-again>Try again</button></div>`)
    : !list.length ? '<div class="empty"><b>Nothing fits this choice</b><p>Pick another level or day.</p><button class="btn wide" type="button" data-reset>Show everything</button></div>'
    : days.filter(d => list.some(l => l.day === d)).map(d => `<h2>${DAY[d]}</h2><div class="list">${list.filter(l => l.day === d).sort((a, b) => a.time < b.time ? -1 : a.time > b.time ? 1 : 0).map(l => row(l, place(l) + (l.start && l.start !== first && l.start > today() && apart(l.start) - apart(first) > 6 ? `<br>Starts ${short(l.start)}` : ''))).join('')}</div>`).join('');
  const n = coming()[0], el = $('next'); el.hidden = !n;
  if (n) { el.className = 'next l-hero ' + cls(n.l); el.dataset.open = n.l.id; el.innerHTML = `<span>${near(n.d)}${n.l.room ? ', ' + esc(n.l.room) : ''}</span><time class="l-num">${n.l.time}</time><b>${esc(n.l.title)}</b>`; }
}
/** Every date of the starred lessons and parties that is still to come, in order. A lesson stays until an hour after its start. */
function coming(){
  const t = now(), h = String(+t.slice(11, 13) - 1).padStart(2, '0'), from = +t.slice(11, 13) < 1 ? t.slice(0, 10) + 'T00:00' : t.slice(0, 11) + h + t.slice(13);
  return D.lessons.filter(l => starred(l) && !l.cancelled).flatMap(l => l.dates.map((d, i) => ({l, d, i}))).filter(x => x.d + 'T' + x.l.time > from).sort((a, b) => a.d + a.l.time < b.d + b.l.time ? -1 : 1);
}
// ---------- the calendar ----------
const addMonths = (m, n) => new Date(Date.UTC(+m.slice(0, 4), +m.slice(5) - 1 + n, 1)).toISOString().slice(0, 7);
const plus = (iso, n) => new Date(Date.parse(iso) + n * 864e5).toISOString().slice(0, 10);
const span = b => b[0] === b[1] ? short(b[0]) : `${short(b[0])} to ${short(b[1])}`;
/** What is on that day: starred lessons or all lessons in the chosen styles, and always the parties. */
const on = d => D.lessons.filter(l => l.dates.includes(d) && (l.kind !== 'lesson' ? inRegion(l) || starred(l) : (F.all ? chosen(l) && fits(l) : starred(l)))).sort((a, b) => a.time < b.time ? -1 : a.time > b.time ? 1 : 0);
function calendarTab(){
  const t = today(), dates = D.lessons.flatMap(l => l.dates).concat(t).sort(), min = dates[0].slice(0, 7), max = dates[dates.length - 1].slice(0, 7);
  if (!month) { month = t.slice(0, 7); day = t; }
  if (month < min) month = min; if (month > max) month = max;
  const first = month + '-01', end = plus(addMonths(month, 1) + '-01', -1), lead = (new Date(first).getUTCDay() + 6) % 7;
  if (!day.startsWith(month)) { day = first; for (let d = first; d <= end; d = plus(d, 1)) if (on(d).length) { day = d; break; } }
  let html = DAY.slice(1).map(d => `<span class="wd">${d.slice(0, 3)}</span>`).join('');
  for (let d = first, i = lead; d <= end; d = plus(d, 1), i++) {
    const l = on(d), off = inside(d, D.breaks), hol = !off && inside(d, HOLIDAYS), les = l.filter(x => x.kind === 'lesson'), row = Math.floor(i / 7) + 2, edge = x => x.dates.length > 1 && (x.dates[0] === d || x.dates[x.dates.length - 1] === d);
    const seen = [...new Set(les.map(x => x.style))].map(s => { const of = les.filter(x => x.style === s); return `<i class="${s}${of.some(edge) ? ' edge' : ''}"></i>`; });
    const marks = seen.join('') + (l.length > les.length ? '<i class="party dia"></i>' : '');
    const say = [long(d), les.length ? `${les.length} ${les.length > 1 ? 'lessons' : 'lesson'}` : '', l.length > les.length ? 'party' : '', off ? 'no lessons, school break' : hol ? 'school holiday' : ''].filter(Boolean).join(', ');
    html += `<button type="button" class="day${off ? ' off' : hol ? ' hol' : ''}${d === t ? ' now' : ''}${d < t ? ' gone' : ''}" style="grid-area:${row}/${i % 7 + 1}" data-date="${d}" aria-pressed="${d === day}" aria-label="${esc(say)}"><b>${+d.slice(8)}</b><span>${marks}${les.some(x => unsure(x, d)) ? '<u>?</u>' : ''}</span></button>`;
    if (off && (d === off[0] || i % 7 === 0 || d === first)) { let n = 1; while (i % 7 + n < 7 && plus(d, n) <= off[1] && plus(d, n) <= end) n++; if (n > 1) html += `<span class="none" style="grid-area:${row}/${i % 7 + 1}/auto/span ${n}">no lessons</span>`; }
  }
  const l = on(day), off = inside(day, D.breaks), hol = !off && inside(day, HOLIDAYS), here = b => b[1] >= first && b[0] <= end;
  const notes = [...D.breaks.filter(here).map(b => `No lessons ${b[0] === b[1] ? 'on' : 'from'} ${span(b)}. Courses move on a week.`), ...HOLIDAYS.filter(here).map(b => `Official school holiday: ${span(b)}.`)];
  const has = c => html.includes(c);
  $('cal').innerHTML = `<div class="l-seg" role="group" aria-label="Which lessons"><button type="button" data-all="" aria-pressed="${!F.all}">My lessons</button><button type="button" data-all="1" aria-pressed="${F.all}">All my styles</button></div>
    <div class="mon"><button class="icon" type="button" data-month="-1" aria-label="Month before"${month === min ? ' disabled' : ''}><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M15 5l-7 7 7 7"/></svg></button><h2>${date(first, {month:'long', year:'numeric'})}</h2><button class="icon" type="button" data-month="1" aria-label="Month after"${month === max ? ' disabled' : ''}><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M9 5l7 7-7 7"/></svg></button></div>
    <div class="month">${html}</div>
    <p class="key"><span><i class="la"></i>Lesson</span>${has(' edge') ? '<span><i class="la edge"></i>First or last</span>' : ''}<span><i class="party dia"></i>Party or trial evening</span>${has('<u>') ? '<span><u>?</u>Check with the school</span>' : ''}</p>
    ${notes.length ? `<p class="quiet">${notes.join(' ')}</p>` : ''}
    <h2>${near(day)}${Math.abs(apart(day)) < 2 && apart(day) >= 0 ? `<small>${long(day)}</small>` : ''}</h2>
    ${l.length ? `<div class="list">${l.map(x => row(x, x.kind === 'lesson' ? [nth(x, x.dates.indexOf(day)), place(x)].filter(Boolean).join('<br>') + (unsure(x, day) ? CHECK : '') : about(x), day < t)).join('')}</div>` : ''}
    ${off ? `<p class="quiet">The school has no lessons from ${span(off)}. Courses move on a week.</p>` : !l.length ? `<p class="quiet">${hol ? 'School holiday. ' : ''}${!F.all && !C.stars.length ? 'You have no starred lessons yet. Tap a star in the timetable, or look at all lessons.' : 'Nothing on this day.'}</p>` : ''}`;
}
// ---------- the filters ----------
function filters(){
  const of = D.lessons.filter(l => l.kind === 'lesson' && l.period === season()), n = s => of.filter(l => l.style === s && fits(l)).length, list = Object.keys(STYLES).filter(s => of.some(l => l.style === s)), left = of.filter(l => chosen(l) && fits(l)).length;
  const every = list.every(s => F.styles.includes(s)), chip = (on, data, text) => `<button class="chip" type="button" ${data} aria-pressed="${on}">${text}</button>`;
  $('fBody').innerHTML = `<div class="lhead"><h1 id="fTitle">Filters</h1><span></span><button class="l-icon" type="button" data-shut aria-label="Close"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18"/></svg></button></div>
    ${D.periods.length > 1 ? `<h2>Season</h2><select class="pick wide" id="season" aria-label="Season">${D.periods.map(p => `<option value="${p.id}"${p.id === season() ? ' selected' : ''}>${esc(p.name)}</option>`).join('')}</select>` : ''}
    <h2>Level</h2><div class="wrap" role="group" aria-label="Level">${LEVEL.map((t, i) => chip(F.level === i, `data-level="${i}"`, t)).join('')}</div>
    <h2>Dance styles</h2><div class="wrap" role="group" aria-label="Quick choice">${chip(salsa() && !every, 'data-set="salsa"', 'Only salsa')}${chip(every, 'data-set="all"', 'Everything')}</div>
    <div class="card styles">${list.map(s => `<label class="${s}"><input type="checkbox" data-sw="${s}"${F.styles.includes(s) ? ' checked' : ''}><i class="dot"></i><b>${STYLES[s]}</b><small>${n(s)}</small></label>`).join('')}</div>
    <div class="foot"><button class="btn main wide" type="button" data-shut>${left ? `Show ${left} ${left > 1 ? 'lessons' : 'lesson'} a week` : 'No lessons fit, close'}</button></div>`;
}

function mine(){
  const stars = D.lessons.filter(starred), all = coming();
  if (!stars.length) { $('mine').innerHTML = '<div class="empty"><b>No lessons yet</b><p>Tap the star of a lesson or party. You then see all its dates here and get a reminder before it starts.</p><button class="btn wide" type="button" data-tabto="week">Look at the timetable</button></div>'; return; }
  let html = '<h2>Lessons and parties</h2><div class="list">' + stars.map(l => row(l, l.kind === 'lesson' ? `${DAY[l.day]}, ${ahead(l).length ? `${ahead(l).length} of ${l.dates.length} lessons to go` : 'finished'}` : [l.start ? long(l.start) : '', esc(spot(l))].filter(Boolean).join('<br>'))).join('') + '</div>', head = '', breaks = D.breaks.filter(b => b[1] >= today()), open = false;
  const gap = b => `<div class="gap"><span>No lessons ${b[0] === b[1] ? 'on ' + short(b[0]) : `from ${short(b[0])} to ${short(b[1])}`}</span></div>`;
  for (const x of all) {
    const m = date(x.d, {month:'long', year:'numeric'});
    const due = breaks.filter(b => b[0] <= x.d && open); breaks = breaks.filter(b => b[0] > x.d);
    html += due.map(gap).join('');
    if (m !== head) { html += (open ? '</div>' : '') + `<h2>${m}</h2><div class="list">`; head = m; open = true; }
    html += row(x.l, [near(x.d), nth(x.l, x.i), x.l.kind === 'lesson' ? '' : esc(spot(x.l))].filter(Boolean).join('<br>') + (unsure(x.l, x.d) ? CHECK : ''));
  }
  $('mine').innerHTML = html + (open ? '</div>' : '');
}
function parties(){
  const every = D.lessons.filter(l => l.kind !== 'lesson' && !over(l)).sort((a, b) => a.start + a.time < b.start + b.time ? -1 : 1), all = every.filter(inRegion), days = [...new Set(all.map(l => l.start))];
  const n = r => every.filter(l => (l.away ? l.region : 'dos') === r).length;
  const bad = (D.sites || []).filter(s => s.failed && !C.off.includes(s.region));
  $('parties').innerHTML = `<div class="wrap" role="group" aria-label="Regions">${Object.keys(AREA).map(r => `<button class="chip" type="button" data-region="${r}" aria-pressed="${!C.off.includes(r)}" aria-label="${REGION[r]}, ${n(r)} parties">${AREA[r]}<small>${n(r)}</small></button>`).join('')}</div>`
    + (bad.length ? `<div class="note" role="status"><b>Not everything could be read</b>${bad.map(s => `<p>${esc(s.name)}: ${s.ok ? `last read on ${new Date(s.ok).toLocaleDateString('en-GB', {timeZone:'Europe/Amsterdam', weekday:'long', day:'numeric', month:'long'})}` : 'not read yet'}. Parties may be missing.</p>`).join('')}</div>` : '')
    + (!all.length ? `<div class="empty"><b>${every.length ? 'No parties in these regions' : 'No parties announced'}</b><p>${every.length ? 'Switch on another region above.' : 'New parties appear here as soon as an organiser announces them.'}</p></div>`
    : days.map(d => `<h2>${d ? near(d) : 'Date not known yet'}${d && apart(d) < 2 ? `<small>${long(d)}</small>` : ''}</h2><div class="list">${all.filter(l => l.start === d).map(l => row(l, about(l))).join('')}</div>`).join(''))
    + '<p class="quiet">Trial evenings at Dos Bailadores are free and you can come without a partner. Always check the page of a party before you go.</p>';
}
function draw(){
  document.querySelectorAll('main>section').forEach(s => { s.hidden = s.id !== 'v-' + tab; });
  document.querySelectorAll('[data-tab]').forEach(b => b.setAttribute('aria-selected', b.dataset.tab === tab));
  const off = Object.keys(STYLES).some(s => !F.styles.includes(s) && D.lessons.some(l => l.style === s)), k = (off ? 1 : 0) + (F.level ? 1 : 0);
  $('filter').hidden = tab !== 'week' && !(tab === 'cal' && F.all) || !D.lessons.length; $('filterN').textContent = k || ''; $('filter').setAttribute('aria-label', k ? `Filters, ${k} on` : 'Filters');
  $('title').textContent = {week:'Timetable', cal:'Calendar', mine:'My lessons', party:'Parties'}[tab];
  ({week, cal:calendarTab, mine, party:parties})[tab]();
  $('msg').hidden = !failed; $('msg').textContent = failed + (failed && D.lessons.length ? ' You see the last saved timetable.' : '');
  $('news').innerHTML = !news.length ? '' : `<div class="note">${news.map(n => `<p><b>${esc(n.title)}</b>${esc(n.text)}</p>`).join('')}<button class="btn" type="button" id="seen">Got it</button></div>`;
  $('age').textContent = D.got ? `Timetable of Dos Bailadores, checked ${new Date(D.got).toLocaleString('en-GB', {timeZone:'Europe/Amsterdam', weekday:'long', hour:'2-digit', minute:'2-digit'})}.` : '';
}

// ---------- one lesson ----------
async function openLesson(id){
  const l = byId(id); if (!l) return;
  shown = {id, end:l.end || '', text:'Loading the description…', note:''}; sheet(); if (!$('lesson').open) { history.pushState({...history.state, dlg:'lesson'}, ''); $('lesson').showModal(); } $('lesson').scrollTop = 0;
  const s = shown; if (l.away) { s.text = ''; return sheet(); }
  try { const r = await N.info({id}); s.text = r.text || 'The school gives no description.'; s.end = r.end; } catch (e) { s.text = 'The description could not be loaded. ' + (e.message || ''); }
  if (shown === s) sheet();
}
/** A lesson that was tapped on the widget: put away what is open and show it. */
async function tapped(){
  let id = ''; try { id = (await N.tapped()).id; } catch (e) { /* no widget here */ }
  if (!id || !byId(id) || shown?.id === id) return;
  const o = document.querySelector('dialog[open]:not(#lesson)'); if (o) { o.close(); await new Promise(r => setTimeout(r, 300)); } // its own step back in the history comes first
  openLesson(id);
}
function sheet(){
  const l = byId(shown.id); if (!l) return;
  const les = l.kind === 'lesson', many = l.dates.length > 1, c = cal[l.id], todo = ahead(l).length, t = today();
  const gaps = many ? D.breaks.filter(b => l.dates[0] < b[0] && l.dates[l.dates.length - 1] > b[1] && [0, 1, 2, 3, 4, 5, 6].some(i => { const d = new Date(Date.parse(b[0]) + i * 864e5); return d.toISOString().slice(0, 10) <= b[1] && (d.getUTCDay() || 7) === l.day; })) : [];
  const chips = [...l.dates.map(d => [d, `<li${d < t ? ' class="was"' : ''}>${short(d)}${unsure(l, d) ? ' ?' : ''}</li>`]), ...gaps.map(b => [b[0], '<li class="off">break</li>'])].sort((a, b) => a[0] < b[0] ? -1 : 1).map(x => x[1]).join('');
  const label = !c ? `Add to calendar${many && todo ? ` (${todo})` : ''}` : c.sig !== sig(l) ? 'Update calendar' : 'Remove from calendar';
  $('lBody').className = cls(l);
  $('lBody').innerHTML = `<div class="lhead"><h1 id="lTitle">${esc(l.title)}</h1>${starBtn(l)}<button class="l-icon" type="button" data-close aria-label="Close"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18"/></svg></button></div>
    <p class="when">${les && many ? DAY[l.day] + 's' : l.start ? near(l.start) : DAY[l.day]}, ${l.time}${shown.end ? ' to ' + shown.end : ''}</p>
    <dl class="fact">${[[l.away ? 'Organiser' : 'Teachers', l.who], ['Place', !l.away && l.kind !== 'lesson' ? spot(l) : ''], [l.away ? 'Place' : 'Room', l.away ? spot(l) : l.room], ['Music', l.away ? (l.music === 'latin' ? 'Latin, style not stated' : l.music === 'mix' ? 'Latin mix, with salsa' : 'Salsa') : ''], ['Style', l.style && (l.style === 'other' || l.style === 'brazil' ? l.tag : STYLES[l.style])], ['Price', l.kind === 'trial' ? 'Free' : [l.price, l.ticket && l.ticket.toLowerCase(), many && `for ${l.dates.length} lessons`].filter(Boolean).join(', ')]].filter(x => x[1]).map(x => `<dt>${x[0]}</dt><dd>${esc(x[1])}</dd>`).join('')}</dl>
    ${many ? `<ul class="dates" aria-label="Lesson dates">${chips}</ul>` : ''}${l.dates.some(d => d >= t && unsure(l, d)) ? '<p class="quiet">The dates with a question mark are in the official school holiday, but not in the break on the school\'s website. Check with the school.</p>' : ''}
    ${l.cancelled ? '<p class="when gone">Cancelled</p>' : ''}${l.note || l.weekly || l.byHand ? `<p class="quiet">${esc(l.note || (l.weekly ? 'This evening returns every week. The app does not know when a week is skipped, so check the page before you go.' : 'This date was looked up by hand on 25 December 2026. Check the page before you go.'))}</p>` : ''}<div class="acts">${l.away ? `<button class="btn main" type="button" data-go="${esc(l.url)}">${l.sabaki ? 'Open on Sabaki' : 'Open the page of this party'}</button>` : `<button class="btn main" type="button" data-signup${l.full ? ' disabled' : ''}>${l.full ? 'Sign-up is closed' : 'Sign up on the website'}</button>`}
    <button class="btn" type="button" data-cal${c || todo && !l.cancelled ? '' : ' disabled'}>${label}</button><button class="btn" type="button" data-go="${esc(map(l))}">Navigate there</button></div>
    <p class="quiet" role="status">${esc(shown.note || (l.full || l.away ? '' : `On the form, pick “${l.raw}”${les ? ` on ${DAY[l.day]} at ${l.time}` : ''}.`))}</p>
    <p class="about" lang="nl">${esc(shown.text)}</p>`;
}
async function calendar(b){
  const l = byId(shown.id), s = shown, c = cal[l.id]; b.disabled = true;
  try {
    const r = c && c.sig === sig(l) ? await N.removeCalendar({id:l.id}) : await N.addCalendar({id:l.id, end:s.end, sig:sig(l)});
    take(r); s.note = r.added ? `${r.added} ${r.added > 1 ? 'dates' : 'date'} added to your calendar ${r.name}.` : 'Removed from your calendar.';
  } catch (e) { s.note = e.message || String(e); }
  if (shown === s) sheet();
}

// ---------- stars, settings, taps ----------
const saveCfg = async () => { try { await N?.setCfg({cfg:JSON.stringify(C)}); } catch (e) { /* tried again at the next change */ } };
async function star(id){
  C.stars = C.stars.includes(id) ? C.stars.filter(x => x !== id) : [...C.stars, id]; saveCfg(); draw(); if (shown) sheet();
  if (C.stars.includes(id) && !localStorage.asked) { localStorage.asked = 1; try { await N?.askNotifications(); } catch (e) { /* settings say when they are off */ } }
}
const keep = () => { localStorage.filter = JSON.stringify(F); draw(); };
function showTab(t, push){ if (t !== tab && push) history.pushState({tab:t}, ''); tab = t; scrollTo(0, 0); draw(); }
function goTab(t){
  if (t === tab) return scrollTo(0, 0);
  if (t === 'week' && history.state?.tab) return history.back();
  if (history.state?.tab) { history.replaceState({tab:t}, ''); showTab(t); } else showTab(t, true);
}
document.addEventListener('click', e => {
  const b = e.target.closest('button'); if (!b) return; const d = b.dataset;
  if ('all' in d) { F.all = !!d.all; day = ''; return keep(); } if (d.month) { month = addMonths(month, +d.month); return draw(); } if (d.date) { day = d.date; return draw(); }
  if ('filter' in d) { filters(); history.pushState({...history.state, dlg:'filters'}, ''); return $('filters').showModal(); } if ('shut' in d) return $('filters').close();
  if (d.set) { F.styles = d.set === 'salsa' ? SALSA : Object.keys(STYLES); keep(); return filters(); }
  if (d.drop) { F[d.drop] = d.drop === 'season' ? '' : 0; return keep(); }
  if (d.region) { C.off = C.off.includes(d.region) ? C.off.filter(x => x !== d.region) : [...C.off, d.region]; saveCfg(); return draw(); }
  if (d.star) star(d.star); else if (d.open) openLesson(d.open); else if (d.tab) goTab(d.tab); else if (d.tabto) goTab(d.tabto);
  else if (d.level) { F.level = +d.level; keep(); filters(); } else if (d.day) { F.day = F.day === +d.day ? 0 : +d.day; keep(); }
  else if ('reset' in d) { F.level = F.day = 0; keep(); } else if ('again' in d) refresh();
  else if ('close' in d) $('lesson').close(); else if ('cal' in d) calendar(b);
  else if ('signup' in d) go(`https://widget.danceadmin.com/application-form/dosbailadores/?period_id=${byId(shown.id).period}&lang=nl`); else if (d.go) go(d.go);
  else if (b.id === 'seen') { news = []; N?.clearNews(); draw(); }
});
async function go(url){ try { await N.open({url}); } catch (e) { if (shown) { shown.note = e.message; sheet(); } } }
for (const id of ['lesson', 'filters']) $(id).addEventListener('click', e => { if (e.target === $(id)) $(id).close(); });
$('filters').addEventListener('change', e => {
  const s = e.target.dataset.sw, id = s ? `[data-sw="${s}"]` : '#season';
  if (s) F.styles = e.target.checked ? [...F.styles, s] : F.styles.filter(x => x !== s); else F.season = e.target.value;
  keep(); filters(); $('filters').querySelector(id).focus();
});
$('lesson').addEventListener('close', () => { shown = null; });
for (const id of ['lesson', 'filters', 'set', 'updDlg']) $(id).addEventListener('close', () => { if (history.state?.dlg) history.back(); });
addEventListener('popstate', () => { const o = document.querySelector('dialog[open]'); if (o && history.state?.dlg !== o.id) o.close(); const t = history.state?.tab || 'week'; if (t !== tab) showTab(t); });
/** How many parties only Sabaki knew, and when it was asked last. */
function sabState(){
  const s = (D?.sites || []).find(s => s.key === 'sabaki'), n = D ? D.lessons.filter(l => l.sabaki && !over(l)).length : 0;
  return !sabaki ? 'The key stays on this phone.' : s?.failed ? 'On, but Sabaki could not be read just now. The app tries again later.' : `On. ${n ? `${n} ${n > 1 ? 'parties' : 'party'} found that the other pages do not have.` : 'Nothing new at the moment.'}`;
}
function settings(){ $('sabOff').hidden = sabaki; $('sabStop').hidden = !sabaki; $('sabMsg').textContent = sabState(); $('remind').checked = C.remind; $('lead').value = C.lead; $('changes').checked = C.changes; $('partiesOn').checked = C.parties; $('test').disabled = !C.remind; $('remMsg').textContent = allowed ? 'Can come a few minutes later than planned.' : 'Notifications are off for DansPlanner in Android\'s settings.'; }
$('gear').onclick = () => { settings(); drawUpdate(); history.pushState({...history.state, dlg:'set'}, ''); $('set').showModal(); };
for (const [id, k] of [['remind', 'remind'], ['changes', 'changes'], ['partiesOn', 'parties']]) $(id).onchange = async e => { C[k] = e.target.checked; await saveCfg(); if (C[k]) try { await N?.askNotifications(); } catch (x) { /* shown below */ } settings(); };
async function setSabaki(key){
  $('sabSave').disabled = $('sabStop').disabled = true; $('sabMsg').textContent = key ? 'Asking Sabaki…' : '';
  try { const r = await N.setSabaki({key}), mine = {...C}; take(r); C = mine; $('sabKey').value = ''; draw(); settings(); } catch (e) { $('sabMsg').textContent = e.message; }
  $('sabSave').disabled = $('sabStop').disabled = false;
}
$('sabSave').onclick = () => $('sabKey').value.trim() ? setSabaki($('sabKey').value) : $('sabKey').focus(); $('sabStop').onclick = () => setSabaki('');
$('sabKey').onkeydown = e => { if (e.key === 'Enter') { e.preventDefault(); $('sabSave').click(); } };
$('lead').onchange = e => { C.lead = +e.target.value; saveCfg(); };
$('addW').onclick = async () => { try { await N.addWidget(); $('wMsg').textContent = 'Choose “Add” in the message of your phone.'; } catch (e) { $('wMsg').textContent = e.message; } };
$('test').onclick = async () => { try { await N.testReminder(); $('remMsg').textContent = 'Sent. Look at your notifications.'; } catch (e) { $('remMsg').textContent = e.message; } };

// ---------- data ----------
function take(r){ if (r.data?.lessons) { D = r.data; D.lessons = D.lessons.concat(D.events || []); } C = Object.assign(C, r.cfg); news = r.news || []; cal = r.cal || {}; allowed = r.allowed; sabaki = !!r.sabaki; HOLIDAYS = r.holidays || []; }
let last = 0;
async function refresh(){
  if (busy || !N) return; busy = true; draw();
  try { const r = await N.refresh(), mine = {...C}; take(r); C = mine; /* a star tapped while this ran stays */ failed = ''; last = Date.now(); } catch (e) { failed = e.message || 'The timetable could not be loaded.'; }
  busy = false; draw(); if (shown) sheet();
  try { const r = await N.parties(), mine = {...C}; take(r); C = mine; draw(); if (shown) sheet(); } catch (e) { /* the saved parties stay */ }
}
addEventListener('online', () => setTimeout(() => { if (failed) refresh(); }, 2000)); // the first seconds the connection often does not work yet
let seenDay = today();
document.addEventListener('visibilitychange', async () => {
  if (document.hidden) return;
  if (today() !== seenDay) { seenDay = today(); draw(); }
  if (N) tapped();
  if (Date.now() - last > 15 * 60e3) refresh(); else if (N) { try { take(await N.load()); draw(); } catch (e) { /* keep what is shown */ } }
});

// ---------- updates ----------
// Looks for a newer build at every start and every return to the app. A newer build gives a pop-up at each start,
// and a bar at the top that stays until it is installed.
const BUILD = parseInt('__BUILD__', 10) || 0; // filled in by the Android build
const API = 'https://api.github.com/repos/zonnestralen/trailmap/';
const upd = {newest:+localStorage.newest || 0, text:localStorage.newestText || '', busy:false, failed:'', sent:false, popped:false, tried:0};
const newer = () => BUILD > 0 && upd.newest > BUILD;
function ago(){
  const t = +localStorage.checked || 0, m = Math.floor((Date.now() - t) / 6e4);
  return !t ? 'not checked yet' : m < 1 ? 'checked just now' : m < 60 ? `checked ${m} min ago` : `checked ${new Date(t).toLocaleString('en-GB', {weekday:'long', hour:'2-digit', minute:'2-digit'})}`;
}
function drawUpdate(){
  const how = 'Your browser is downloading Dansrooster.apk. Open that file, then tap Update.';
  $('upd').hidden = !newer(); $('updBarText').textContent = upd.sent ? how : `Build ${upd.newest} is ready`;
  $('updBarGo').textContent = upd.sent ? 'Again' : 'Update now'; $('updFail').hidden = !upd.failed || newer(); $('updFail').textContent = upd.failed;
  $('updBtn').disabled = upd.busy || !BUILD; $('updBtn').textContent = newer() ? (upd.sent ? 'Download again' : `Update now to build ${upd.newest}`) : upd.busy ? 'Checking…' : 'Check for updates';
  $('updState').textContent = !BUILD ? 'Updates work in the Android app.' : newer() ? (upd.sent ? how : `You have build ${BUILD}.`) : upd.busy ? `You have build ${BUILD}.` : upd.failed ? `${upd.failed} You have build ${BUILD}.` : `Up to date with build ${BUILD}, ${ago()}.`;
  $('updTitle').textContent = `DansPlanner build ${upd.newest} is ready`; $('updGo').textContent = upd.sent ? 'Download again' : 'Update now'; $('updLater').textContent = upd.sent ? 'Close' : 'Later'; $('updHave').textContent = upd.sent ? how : `You have build ${BUILD}.`;
  const l = upd.text.split('\n').filter(x => x.startsWith('- ')); $('updNew').hidden = !l.length || upd.sent;
  $('updList').replaceChildren(...l.map(x => Object.assign(document.createElement('li'), {textContent:x.slice(2)})));
}
/** Once per start, and never on top of something that is open. */
function popUpdate(){
  if (!newer() || upd.popped || document.hidden || document.querySelector('dialog[open]')) return;
  upd.popped = true; history.pushState({...history.state, dlg:'updDlg'}, ''); $('updDlg').showModal();
}
async function api(path){
  const c = new AbortController(), t = setTimeout(() => c.abort(), 15000);
  try { const r = await fetch(API + path, {cache:'no-store', signal:c.signal}); if (!r.ok) throw new Error('GitHub answered ' + r.status); return await r.json(); } finally { clearTimeout(t); }
}
async function checkUpdate(){
  if (upd.busy || !BUILD) return; upd.busy = true; upd.failed = ''; upd.tried = Date.now(); drawUpdate();
  try {
    // All dansrooster-N tags in one call (a releases page can fill up with the other apps' builds).
    const n = Math.max(0, ...(await api('git/matching-refs/tags/dansrooster-')).map(r => +(/^refs\/tags\/dansrooster-(\d+)$/.exec(r.ref || '')?.[1] || 0)));
    if (!n) throw new Error('GitHub shows no builds');
    if (n > BUILD && (n !== upd.newest || !upd.text)) { // only offer it once the file is really there
      const r = await api('releases/tags/dansrooster-' + n);
      if ((r.assets || []).some(a => a.name === 'Dansrooster.apk')) { upd.newest = n; upd.text = r.body || ''; upd.sent = false; }
    } else upd.newest = n;
    localStorage.newest = upd.newest; localStorage.newestText = upd.text; localStorage.checked = Date.now();
  } catch (e) { upd.failed = navigator.onLine ? `Could not check for updates (${e.name === 'AbortError' ? 'no answer' : e.message}).` : 'Could not check for updates, because there is no connection.'; }
  upd.busy = false; drawUpdate(); popUpdate();
}
async function install(){
  const url = `https://github.com/zonnestralen/trailmap/releases/download/dansrooster-${upd.newest}/Dansrooster.apk`;
  try { await N.open({url}); upd.sent = true; upd.failed = ''; } catch (e) { upd.sent = false; upd.failed = 'The download could not be opened.'; }
  drawUpdate();
}
$('upd').onclick = install; $('updGo').onclick = install; $('updLater').onclick = () => $('updDlg').close();
$('updBtn').onclick = () => { if (newer()) install(); else checkUpdate(); };
for (const id of ['lesson', 'filters', 'set', 'updDlg']) $(id).addEventListener('close', () => setTimeout(popUpdate, 400)); // was waiting for this one to close
document.addEventListener('visibilitychange', () => { if (!document.hidden && Date.now() - upd.tried > 20e3) checkUpdate(); });
addEventListener('online', () => setTimeout(() => { if (upd.failed) checkUpdate(); }, 2000));
setInterval(() => { if ($('set').open) drawUpdate(); }, 30e3);

// ---------- start ----------
(async () => { history.replaceState(null, ''); if (N) try { take(await N.load()); } catch (e) { failed = e.message; } else failed = 'The timetable works in the Android app.'; draw(); refresh(); drawUpdate(); if (N) await tapped(); checkUpdate(); })();
