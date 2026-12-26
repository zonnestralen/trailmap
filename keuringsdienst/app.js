'use strict';
// The phone (Store.java) keeps the shows and their episodes. What you watched, starred and hid lives here.
const Cap = window.Capacitor, native = !!Cap?.isNativePlatform?.();
const N = native ? (Cap.registerPlugin ? Cap.registerPlugin('Npo') : Cap.Plugins.Npo) : null;
const $ = id => document.getElementById(id);
const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
const icon = p => `<svg viewBox="0 0 24 24" aria-hidden="true">${p}</svg>`;
const CAST = icon('<path d="M2 8V6a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-6"/><path d="M2 12a9 9 0 0 1 8 8"/><path d="M2 16a5 5 0 0 1 4 4"/><path d="M2 20h.01"/>');
const STAR = icon('<path d="M12 3.500l2.600 5.400 5.900.8-4.300 4.100 1 5.900-5.200-2.800-5.200 2.800 1-5.900-4.300-4.100 5.900-.8z"/>'), CHECK = icon('<path d="M5 12.500l4.500 4.500L19 7.500"/>');
const EYE = icon('<path d="M3 3l18 18M10.600 5.100A9.800 9.800 0 0 1 12 5c5 0 8.500 4 9.500 7a13 13 0 0 1-2.600 4M6.500 6.600A12.700 12.700 0 0 0 2.500 12c1 3 4.500 7 9.500 7a9.600 9.600 0 0 0 4.700-1.200M9.900 9.900a3 3 0 0 0 4.200 4.200"/>');
const BELL = icon('<path d="M6 9.500a6 6 0 0 1 12 0c0 5 2 6.500 2 6.500H4s2-1.500 2-6.500M10 19.500a2.200 2.200 0 0 0 4 0"/>'), PLUS = icon('<path d="M12 5v14M5 12h14"/>');

const read = (key, or) => { try { return JSON.parse(localStorage.getItem(key)) ?? or; } catch (e) { return or; } };
const seen = new Set(read('kvw.seen', [])); // the name from when the app was called Keuringsdienst
let stars = read('stars', []);              // whole episodes, so that they stay when NPO's list moves on
let hide = read('hide', false), only = '';  // hide what was watched; only the show with this slug
let S = {shows:[], eps:{}, plus:true, got:0, allowed:true}, busy = false, failed = '', last = 0;
const saveSeen = () => localStorage.setItem('kvw.seen', JSON.stringify([...seen].slice(-3000)));
const starred = slug => stars.some(e => e.slug === slug);

// ---------- the list ----------
const fmt = s => { const d = new Date(s * 1000); return d.toLocaleDateString('nl-NL', {weekday:'short', day:'numeric', month:'short', ...(d.getFullYear() !== new Date().getFullYear() && {year:'numeric'})}); };
const cards = new Map(); // kept, so that pictures don't load again at every change
function card(ep, show){
  let c = cards.get(ep.slug);
  if (!c) {
    const root = el('article', 'ep'), open = el('button', 'open'), pic = el('span', 'pic'), tags = el('span', 'tags'), txt = el('span', 'txt'), acts = el('div', 'acts');
    const play = el('button', 'l-btn play'), star = el('button', 'l-icon star'), done = el('button', 'l-icon done');
    for (const b of [open, play, star, done]) b.type = 'button';
    c = {root, tags, txt, play, star, done};
    if (/^https:\/\//.test(ep.img)) { const im = el('img'); im.loading = 'lazy'; im.alt = ''; im.onerror = () => { im.remove(); cards.delete(ep.slug); }; im.src = ep.img; pic.append(im); }
    pic.append(tags); if (ep.min) pic.append(el('span', 'dur', ep.min + ' min'));
    open.append(pic, txt); star.innerHTML = STAR; done.innerHTML = CHECK; acts.append(play, star, done); root.append(open, acts);
    open.onclick = play.onclick = () => watch(c.ep); star.onclick = () => toggleStar(c.ep, c.show); done.onclick = () => toggleSeen(c.ep);
    cards.set(ep.slug, c);
  }
  c.ep = ep; c.show = show; const was = seen.has(ep.slug), kept = starred(ep.slug);
  c.root.classList.toggle('seen', was); c.play.classList.toggle('main', !was);
  c.play.innerHTML = CAST; c.play.append(was ? 'Opnieuw kijken' : 'Kijk & cast');
  c.star.setAttribute('aria-pressed', kept); c.star.setAttribute('aria-label', 'Later kijken: ' + ep.title);
  c.done.setAttribute('aria-pressed', was); c.done.setAttribute('aria-label', 'Bekeken: ' + ep.title);
  const now = Date.now() / 1000, tags = [];
  if (was) tags.push(el('i', '', 'Bekeken')); else if (ep.date > now - 8 * 86400) tags.push(el('i', '', 'Nieuw'));
  if (ep.plus && !(ep.freeFrom && ep.freeFrom <= now)) tags.push(el('i', 'plus', 'NPO Plus' + (ep.freeFrom ? ', gratis vanaf ' + fmt(ep.freeFrom) : '')));
  c.tags.replaceChildren(...tags);
  c.txt.replaceChildren(el('span', 'show', show.name), el('span', 'meta', [ep.season, ep.nr && 'Afl. ' + ep.nr, ep.date && fmt(ep.date)].filter(Boolean).join(' · ')), el('b', '', ep.title));
  if (ep.text) c.txt.append(el('span', 'sum', ep.text));
  return c.root;
}
function chip(html, text, on, tap){ const b = el('button', 'chip'); b.type = 'button'; b.innerHTML = html; b.append(text); b.setAttribute('aria-pressed', on); b.onclick = tap; return b; }
function empty(title, text, button, tap){ const d = el('div', 'empty'), b = el('button', 'l-btn main', button); b.type = 'button'; b.onclick = tap; d.append(el('b', '', title), el('p', '', text), b); return d; }
function draw(){
  const on = S.shows.filter(s => s.on), byShow = new Map(on.map(s => [s.slug, s]));
  if (only && !byShow.has(only)) only = '';
  const all = on.flatMap(s => (S.eps[s.slug] || []).map(ep => ({ep, show:s}))), pick = all.filter(x => !only || x.show.slug === only);
  const later = stars.filter(e => byShow.has(e.show) && (!only || e.show === only)).map(ep => ({ep, show:byShow.get(ep.show)})), top = new Set(later.map(x => x.ep.slug));
  const rest = pick.filter(x => !top.has(x.ep.slug) && !(hide && seen.has(x.ep.slug))).sort((a, b) => b.ep.date - a.ep.date);
  const todo = pick.filter(x => !seen.has(x.ep.slug)).length;

  $('refresh').classList.toggle('spin', busy);
  $('msg').hidden = !failed; $('msg').textContent = failed;
  $('hero').hidden = !pick.length; $('todo').textContent = todo;
  $('todoText').textContent = (todo === 1 ? 'aflevering' : 'afleveringen') + ' nog te kijken';
  $('age').textContent = S.got ? 'Bijgewerkt ' + new Date(S.got).toLocaleString('nl-NL', {...(new Date(S.got).toDateString() !== new Date().toDateString() && {weekday:'long'}), hour:'2-digit', minute:'2-digit'}) : '';
  const chips = [chip(EYE, 'Bekeken verbergen', hide, () => { hide = !hide; localStorage.setItem('hide', hide); draw(); })];
  if (on.length > 1) chips.push(chip('', 'Alles', !only, () => { only = ''; draw(); }), ...on.map(s => chip('', s.name, only === s.slug, () => { only = only === s.slug ? '' : s.slug; draw(); })));
  const x = $('chips').scrollLeft; $('chips').hidden = !all.length; $('chips').replaceChildren(...chips); $('chips').scrollLeft = x;

  const list = [];
  if (later.length) { list.push(el('h2', '', 'Later kijken'), ...later.map(x => card(x.ep, x.show))); if (rest.length) list.push(el('h2', '', 'Nieuwste eerst')); }
  list.push(...rest.map(x => card(x.ep, x.show)));
  if (!list.length) list.push(!S.shows.length ? empty('Nog geen programma\'s', 'Zoek een programma van NPO en voeg het toe.', 'Programma toevoegen', settings)
    : !on.length ? empty('Alle programma\'s staan verborgen', 'Zet er in Instellingen een aan.', 'Instellingen', settings)
    : pick.length ? empty('Alles bekeken', 'Bekeken afleveringen zijn verborgen.', 'Toon bekeken afleveringen', () => { hide = false; localStorage.setItem('hide', false); draw(); })
    : busy ? el('div', 'note', 'Afleveringen ophalen…') : empty('Geen afleveringen gevonden', 'NPO heeft nu niets dat je kunt kijken.', 'Opnieuw proberen', () => refresh()));
  const box = $('list'); // only touch the page where something changed
  if (list.length !== box.children.length || list.some((n, i) => n !== box.children[i])) box.replaceChildren(...list);
}
function toggleSeen(ep){
  if (seen.has(ep.slug)) seen.delete(ep.slug);
  else { seen.add(ep.slug); if (starred(ep.slug)) { stars = stars.filter(e => e.slug !== ep.slug); localStorage.setItem('stars', JSON.stringify(stars)); } } // done with it
  saveSeen(); draw();
}
function toggleStar(ep, show){
  const had = starred(ep.slug); stars = had ? stars.filter(e => e.slug !== ep.slug) : [{...ep, show:show.slug}, ...stars];
  localStorage.setItem('stars', JSON.stringify(stars)); draw(); toast(had ? 'Niet meer bij Later kijken' : 'Staat bovenaan bij Later kijken');
}
async function watch(ep){
  const url = 'https://npo.nl/start/afspelen/' + encodeURIComponent(ep.slug);
  try { if (N) { if (!(await N.open({url})).app) toast('NPO Start-app niet gevonden, geopend in de browser'); } else window.open(url, '_blank'); } catch (e) { return toast(e.message); }
  if (!seen.has(ep.slug)) { seen.add(ep.slug); saveSeen(); draw(); }
}
let tt;
function toast(t){ $('toast').textContent = t; $('toast').classList.add('on'); clearTimeout(tt); tt = setTimeout(() => $('toast').classList.remove('on'), 3500); }

// ---------- data ----------
function take(r){
  S = r; let changed = false; // a starred episode follows what NPO says about it now
  stars = stars.map(e => { const n = (S.eps[e.show] || []).find(x => x.slug === e.slug); if (n) changed = true; return n ? {...n, show:e.show} : e; });
  if (changed) localStorage.setItem('stars', JSON.stringify(stars));
}
let again = false;
async function refresh(slug = ''){
  if (!N) return; if (busy) { again = true; return; }
  busy = true; draw();
  try { const r = await N.refresh({slug}); take(r); failed = r.failed.length ? `${r.failed.join(' en ')} kon niet worden ververst.` : ''; if (!slug) last = r.failed.length ? 0 : Date.now(); }
  catch (e) { failed = 'Verversen lukte niet. ' + e.message; if (!slug) last = 0; }
  busy = false; draw(); if ($('set').open) drawShows();
  if (again) { again = false; refresh(); }
}
$('refresh').onclick = () => refresh();
addEventListener('online', () => setTimeout(() => { if (failed) refresh(); }, 2000)); // the first seconds the connection often does not work yet
document.addEventListener('visibilitychange', async () => {
  if (document.hidden) return;
  if (Date.now() - last > 30 * 60e3) refresh(); else if (N && !busy) try { take(await N.load()); draw(); if ($('set').open) drawShows(); } catch (e) { /* keep what is shown */ }
});

// ---------- settings ----------
let sure = '';
async function setShows(shows){ S.shows = shows; draw(); drawShows(); drawFound(); try { take(await N.setShows({shows:JSON.stringify(shows)})); } catch (e) { toast(e.message); } draw(); drawShows(); }
const change = (slug, to) => setShows(S.shows.map(s => s.slug === slug ? {...s, ...to} : s));
async function ask(){ try { await N.askNotifications(); } catch (e) { /* shown in the settings */ } }
function drawShows(){
  $('shows').replaceChildren(...S.shows.map(s => {
    const box = el('div', 'mine'), row = el('div', 'row'), label = el('label'), sw = el('input', 'l-switch'), sub = el('div', 'sub'), bell = el('button', 'l-btn bell'), del = el('button', 'l-btn' + (sure === s.slug ? ' sure' : ''), sure === s.slug ? 'Echt verwijderen' : 'Verwijderen');
    label.append(el('b', '', s.name), el('small', '', s.on ? 'Staat in de lijst' : 'Verborgen')); sw.type = 'checkbox'; sw.setAttribute('role', 'switch'); sw.checked = s.on; sw.id = 'sw-' + s.slug; label.htmlFor = sw.id;
    bell.type = del.type = 'button'; bell.innerHTML = BELL; bell.append(s.tell ? 'Melding aan' : 'Melding uit'); bell.setAttribute('aria-pressed', s.tell); bell.setAttribute('aria-label', 'Melding bij een nieuwe aflevering van ' + s.name); bell.disabled = !s.on;
    sw.onchange = async () => { await change(s.slug, {on:sw.checked}); if (S.shows.find(x => x.slug === s.slug)?.on) refresh(s.slug); };
    bell.onclick = () => { change(s.slug, {tell:!s.tell}); if (!s.tell) ask(); };
    del.onclick = () => { if (sure !== s.slug) { sure = s.slug; return drawShows(); } sure = ''; setShows(S.shows.filter(x => x.slug !== s.slug)); };
    row.append(label, sw); sub.append(bell, del); box.append(row, sub); return box;
  }));
  const tell = S.shows.some(s => s.on && s.tell);
  $('allowMsg').textContent = !S.shows.length ? 'Je hebt nog geen programma\'s.' : !tell ? '' : S.allowed ? 'De app kijkt vijf keer per dag of er iets nieuws is, tussen 8 en 23 uur.' : 'Meldingen staan uit voor NPO-FAV in de instellingen van Android.';
  $('plus').checked = S.plus;
}
$('plus').onchange = async e => { S.plus = e.target.checked; try { await N.setPlus({on:S.plus}); } catch (x) { return toast(x.message); } refresh(); };

let found = [], asked = '', wait;
function drawFound(){
  $('found').replaceChildren(...found.map(s => {
    const d = el('div', 'hit'), has = S.shows.some(x => x.slug === s.slug), b = el('button', 'l-btn' + (has ? '' : ' main'));
    if (/^https:\/\//.test(s.img)) { const im = el('img'); im.alt = ''; im.src = s.img; im.onerror = () => im.replaceWith(el('i')); d.append(im); } else d.append(el('i'));
    b.type = 'button'; b.disabled = has; b.innerHTML = has ? CHECK : PLUS; b.append(has ? 'Staat erin' : 'Voeg toe'); b.setAttribute('aria-label', (has ? 'Staat erin: ' : 'Voeg toe: ') + s.name);
    // A daily show would send a notification every day, so that starts switched off
    b.onclick = async () => { await setShows([...S.shows, {slug:s.slug, name:s.name, on:true, tell:!s.daily}]); toast(s.name + ' toegevoegd'); if (!s.daily) ask(); refresh(s.slug); };
    d.append(el('b', '', s.name), b); return d;
  }));
}
async function find(){
  const words = $('words').value.trim(); clearTimeout(wait); if (words === asked) return; asked = words;
  if (words.length < 2) { found = []; $('findMsg').textContent = ''; return drawFound(); }
  $('findMsg').textContent = 'Zoeken…';
  try { const r = await N.search({words}); if (asked !== words) return; found = r.shows; $('findMsg').textContent = found.length ? '' : 'NPO heeft geen programma met die naam.'; }
  catch (e) { if (asked !== words) return; found = []; asked = ''; $('findMsg').textContent = 'Zoeken lukte niet. ' + e.message; }
  drawFound();
}
$('words').oninput = () => { clearTimeout(wait); wait = setTimeout(find, 450); };
$('words').onkeydown = e => { if (e.key === 'Enter') { e.preventDefault(); asked = ''; find(); e.target.blur(); } };
function settings(){ sure = ''; drawShows(); drawFound(); drawUpdate(); history.pushState({dlg:'set'}, ''); $('set').showModal(); $('set').scrollTop = 0; }
$('gear').onclick = settings; $('done').onclick = () => $('set').close();
for (const id of ['set', 'updDlg']) $(id).addEventListener('close', () => { if (history.state?.dlg) history.back(); });
addEventListener('popstate', () => { const o = document.querySelector('dialog[open]'); if (o && history.state?.dlg !== o.id) o.close(); });

// ---------- updates ----------
// Looks for a newer build at every start and every return to the app. A newer build gives a pop-up at each start,
// a bar at the top and a button in Settings. The browser does the download.
const BUILD = parseInt('__BUILD__', 10) || 0; // filled in by the Android build
const API = 'https://api.github.com/repos/zonnestralen/trailmap/';
const upd = {newest:+localStorage.newest || 0, text:localStorage.newestText || '', busy:false, failed:'', sent:false, popped:false, tried:0};
const newer = () => BUILD > 0 && upd.newest > BUILD;
function ago(){
  const t = +localStorage.checked || 0, m = Math.floor((Date.now() - t) / 6e4);
  return !t ? 'nog niet gecontroleerd' : m < 1 ? 'net gecontroleerd' : m < 60 ? `${m} min geleden gecontroleerd` : `gecontroleerd ${new Date(t).toLocaleString('nl-NL', {weekday:'long', hour:'2-digit', minute:'2-digit'})}`;
}
function drawUpdate(){
  const how = 'Je browser downloadt NPO-FAV.apk. Open dat bestand en tik op Bijwerken.', have = `Je hebt build ${BUILD}.`;
  $('upd').hidden = !newer(); $('updBarText').textContent = upd.sent ? how : `Build ${upd.newest} staat klaar`;
  $('updBarGo').textContent = upd.sent ? 'Opnieuw' : 'Nu bijwerken'; $('updFail').hidden = !upd.failed || newer(); $('updFail').textContent = upd.failed;
  $('updBtn').disabled = upd.busy || !BUILD; $('updBtn').textContent = newer() ? (upd.sent ? 'Download opnieuw' : `Nu bijwerken naar build ${upd.newest}`) : upd.busy ? 'Controleren…' : 'Controleer op updates';
  $('updState').textContent = !BUILD ? 'Updates werken in de Android-app.' : newer() ? (upd.sent ? how : have) : upd.busy ? have : upd.failed ? `${upd.failed} ${have}` : `Je hebt de nieuwste versie, build ${BUILD}, ${ago()}.`;
  $('updTitle').textContent = `NPO-FAV build ${upd.newest} staat klaar`; $('updGo').textContent = upd.sent ? 'Download opnieuw' : 'Nu bijwerken'; $('updLater').textContent = upd.sent ? 'Sluiten' : 'Later'; $('updHave').textContent = upd.sent ? how : have;
  const l = upd.text.split('\n').filter(x => x.startsWith('- ')); $('updNew').hidden = !l.length || upd.sent;
  $('updList').replaceChildren(...l.map(x => el('li', '', x.slice(2))));
}
function popUpdate(){
  if (!newer() || upd.popped || document.hidden || document.querySelector('dialog[open]')) return;
  upd.popped = true; history.pushState({dlg:'updDlg'}, ''); $('updDlg').showModal();
}
async function api(path){
  const c = new AbortController(), t = setTimeout(() => c.abort(), 15e3);
  try { const r = await fetch(API + path, {cache:'no-store', signal:c.signal}); if (!r.ok) throw new Error('GitHub antwoordde ' + r.status); return await r.json(); } finally { clearTimeout(t); }
}
async function checkUpdate(){
  if (upd.busy || !BUILD) return; upd.busy = true; upd.failed = ''; upd.tried = Date.now(); drawUpdate();
  try {
    // All npofav-N tags in one call (a releases page can fill up with the other apps' builds). None yet: this is the first.
    const n = Math.max(0, ...(await api('git/matching-refs/tags/npofav-')).map(r => +(/^refs\/tags\/npofav-(\d+)$/.exec(r.ref || '')?.[1] || 0)));
    if (n > BUILD && (n !== upd.newest || !upd.text)) { // only offer it once the file is really there
      const r = await api('releases/tags/npofav-' + n);
      if ((r.assets || []).some(a => a.name === 'NPO-FAV.apk')) { upd.newest = n; upd.text = r.body || ''; upd.sent = false; }
    } else upd.newest = n;
    localStorage.newest = upd.newest; localStorage.newestText = upd.text; localStorage.checked = Date.now();
  } catch (e) { upd.failed = navigator.onLine ? `Controleren op updates lukte niet (${e.name === 'AbortError' ? 'geen antwoord' : e.message}).` : 'Controleren op updates lukte niet, want er is geen verbinding.'; }
  upd.busy = false; drawUpdate(); popUpdate();
}
async function install(){
  const url = `https://github.com/zonnestralen/trailmap/releases/download/npofav-${upd.newest}/NPO-FAV.apk`;
  try { await N.download({url}); upd.sent = true; upd.failed = ''; } catch (e) { upd.sent = false; upd.failed = 'De download kon niet worden geopend.'; }
  drawUpdate();
}
$('upd').onclick = install; $('updGo').onclick = install; $('updLater').onclick = () => $('updDlg').close();
$('updBtn').onclick = () => { if (newer()) install(); else checkUpdate(); };
$('set').addEventListener('close', () => setTimeout(popUpdate, 400)); // was waiting for this one to close
document.addEventListener('visibilitychange', () => { if (!document.hidden && Date.now() - upd.tried > 20e3) checkUpdate(); });
addEventListener('online', () => setTimeout(() => { if (upd.failed) checkUpdate(); }, 2000));
setInterval(() => { if ($('set').open) drawUpdate(); }, 30e3);

// ---------- start ----------
(async () => {
  history.replaceState(null, ''); localStorage.removeItem('kvw.episodes'); // the old app's copy, now kept by Store.java
  if (N) try { take(await N.load()); } catch (e) { failed = e.message; } else failed = 'De afleveringen werken in de Android-app.';
  draw(); drawUpdate(); checkUpdate(); await refresh();
  if (N && !localStorage.asked && S.shows.some(s => s.on && s.tell)) { localStorage.asked = 1; ask(); } // once
})();
