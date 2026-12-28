'use strict';
// ---------- updates, the same layout and steps as Dansrooster ----------
// Looks for a newer build at every start and every return to the app. A newer build gives a pop-up at each start,
// and a bar at the top that stays until it is installed.
// The same file is in charge, klimaat, nieuws, spits and weerjaren (not in look/, because a change there republishes
// every app). The page needs <button data-update-bar hidden> where the bar goes, <div data-update-card> in its
// settings, and this script at the end of the page with the app's data-name, data-tag and data-file.
(() => {
  const BUILD = parseInt('__BUILD__', 10) || 0; // filled in by the Android build
  const {name, tag, file} = document.currentScript.dataset, REPO = 'zonnestralen/trailmap', nl = document.documentElement.lang === 'nl';
  const T = nl ? {
    how:`Je browser downloadt ${file}. Open dat bestand en tik op Bijwerken.`, have:`Je hebt build ${BUILD}.`, ready:n => `Build ${n} staat klaar`, title:n => `${name} build ${n} staat klaar`,
    now:'Nu bijwerken', nowTo:n => `Nu bijwerken naar build ${n}`, again:'Opnieuw', reload:'Download opnieuw', later:'Later', close:'Sluiten', news:'Wat is er nieuw',
    busy:'Controleren…', check:'Controleer op updates', dev:'Updates werken in de Android-app.', newest:a => `Je hebt de nieuwste versie, build ${BUILD}, ${a}.`,
    never:'nog niet gecontroleerd', just:'net gecontroleerd', min:m => `${m} min geleden gecontroleerd`, at:t => `gecontroleerd ${t}`, locale:'nl-NL',
    failed:w => `Controleren op updates lukte niet (${w}).`, silent:'geen antwoord', none:'GitHub toont geen builds', offline:'Controleren op updates lukte niet, want er is geen verbinding.'
  } : {
    how:`Your browser is downloading ${file}. Open that file, then tap Update.`, have:`You have build ${BUILD}.`, ready:n => `Build ${n} is ready`, title:n => `${name} build ${n} is ready`,
    now:'Update now', nowTo:n => `Update now to build ${n}`, again:'Again', reload:'Download again', later:'Later', close:'Close', news:'What is new',
    busy:'Checking…', check:'Check for updates', dev:'Updates work in the Android app.', newest:a => `Up to date with build ${BUILD}, ${a}.`,
    never:'not checked yet', just:'checked just now', min:m => `checked ${m} min ago`, at:t => `checked ${t}`, locale:'en-GB',
    failed:w => `Could not check for updates (${w}).`, silent:'no answer', none:'GitHub shows no builds', offline:'Could not check for updates, because there is no connection.'
  };

  const css = document.createElement('style');
  css.textContent = `
.up-bar.up-bar{position:sticky;top:calc(6px + env(safe-area-inset-top));z-index:4;display:flex;align-items:center;justify-content:space-between;gap:12px;width:100%;min-height:56px;margin:12px 0 0;padding:8px 8px 8px 16px;border:0;border-radius:16px;background:var(--soft);color:var(--ink);text-align:left;font:600 16px/1.25 var(--font);box-shadow:0 0 0 1px var(--hair);cursor:pointer}
.up-bar.up-bar[hidden]{display:none}
.up-bar b{flex:none;background:var(--acc);color:var(--on);border-radius:12px;padding:11px 16px;font-weight:700}
.up-btn.up-btn{display:block;box-sizing:border-box;width:100%;min-height:48px;margin:12px 0 0;padding:0 15px;border:0;border-radius:14px;background:var(--track);color:var(--ink);font:650 16px/1.2 var(--font);cursor:pointer}
.up-btn.up-go{min-height:54px;background:var(--acc);color:var(--on);font-size:17px}
.up-btn:disabled{opacity:.6}
.up-quiet.up-quiet{color:var(--mute);font-size:14px;line-height:1.45;margin:10px 2px 0;text-wrap:pretty}
[data-update-card] .up-quiet{text-align:center}[data-update-card] .up-btn{margin-top:0}
.up-dlg.up-dlg{border:0;padding:0;width:100%;max-width:640px;max-height:90dvh;margin:auto auto 0;border-radius:26px 26px 0 0;background:var(--bg);color:var(--ink);font:16px/1.45 var(--font);overscroll-behavior:contain}
.up-dlg::backdrop{background:#0a0c0e8c}
.up-dlg>div{padding:22px 18px calc(22px + env(safe-area-inset-bottom))}
.up-dlg h1{margin:0;font-size:26px;font-weight:800;font-stretch:112%;letter-spacing:-.02em;line-height:1.1;text-wrap:balance}
.up-dlg h2{margin:18px 0 6px;font-size:18px;font-weight:700}
.up-dlg ul{margin:0;padding-left:20px}.up-dlg li{margin:5px 0}.up-dlg li::marker{color:var(--acc)}
@media(prefers-reduced-motion:no-preference){.up-dlg[open]{animation:up-in .24s cubic-bezier(.2,.8,.3,1)}@keyframes up-in{from{transform:translateY(50px);opacity:.3}}}`;
  document.head.append(css);

  const el = (tagName, cls, text = '') => { const e = document.createElement(tagName); if (cls) e.className = cls; if (tagName === 'button') e.type = 'button'; e.textContent = text; return e; };
  const bar = document.querySelector('[data-update-bar]'), barText = el('span'), barGo = el('b');
  bar.classList.add('up-bar'); bar.append(barText, barGo);
  const card = document.querySelector('[data-update-card]'), btn = el('button', 'up-btn up-go'), state = el('p', 'up-quiet');
  state.setAttribute('role', 'status'); card.append(btn, state);
  const dlg = el('dialog', 'up-dlg'), body = el('div'), title = el('h1'), have = el('p', 'up-quiet'), news = el('div'), list = el('ul'), go = el('button', 'up-btn up-go'), later = el('button', 'up-btn');
  title.id = 'upTitle'; dlg.setAttribute('aria-labelledby', 'upTitle'); have.setAttribute('role', 'status');
  news.append(el('h2', '', T.news), list); body.append(title, have, news, go, later); dlg.append(body); document.body.append(dlg);

  let saw = {}; try { saw = JSON.parse(localStorage.upd || '{}'); } catch (e) { /* start again */ }
  const upd = {newest:saw.newest || 0, text:saw.text || '', checked:saw.checked || 0, busy:false, failed:'', sent:false, popped:false, tried:0};
  const newer = () => BUILD > 0 && upd.newest > BUILD;
  function ago(){
    const m = Math.floor((Date.now() - upd.checked) / 6e4);
    return !upd.checked ? T.never : m < 1 ? T.just : m < 60 ? T.min(m) : T.at(new Date(upd.checked).toLocaleString(T.locale, {weekday:'long', hour:'2-digit', minute:'2-digit'}));
  }
  function draw(){
    const n = upd.newest;
    bar.hidden = !newer(); barText.textContent = upd.sent ? T.how : T.ready(n); barGo.textContent = upd.sent ? T.again : T.now;
    btn.disabled = upd.busy || !BUILD; btn.textContent = newer() ? (upd.sent ? T.reload : T.nowTo(n)) : upd.busy ? T.busy : T.check;
    state.textContent = !BUILD ? T.dev : newer() ? (upd.sent ? T.how : T.have) : upd.busy ? T.have : upd.failed ? `${upd.failed} ${T.have}` : T.newest(ago());
    title.textContent = T.title(n); have.textContent = upd.sent ? T.how : T.have; go.textContent = upd.sent ? T.reload : T.now; later.textContent = upd.sent ? T.close : T.later;
    const l = upd.text.split('\n').filter(x => x.startsWith('- ')); news.hidden = !l.length || upd.sent; list.replaceChildren(...l.map(x => el('li', '', x.slice(2).trim())));
    document.getElementById('updBadge')?.classList.toggle('on', newer()); // the dot on the settings button, where an app has one
  }
  /** Once per start, and never on top of something that is open: the settings, a dialog or a sheet. */
  function pop(){
    if (!newer() || upd.popped || document.hidden || card.getClientRects().length || document.querySelector('dialog[open],.sheet.on')) return;
    upd.popped = true; history.pushState({...history.state, upd:1}, ''); dlg.showModal();
  }
  async function api(path){
    const c = new AbortController(), t = setTimeout(() => c.abort(), 15000);
    try { const r = await fetch(`https://api.github.com/repos/${REPO}/${path}`, {cache:'no-store', signal:c.signal}); if (!r.ok) throw new Error('GitHub ' + r.status); return await r.json(); } finally { clearTimeout(t); }
  }
  async function check(){
    if (upd.busy || !BUILD) return;
    upd.busy = true; upd.failed = ''; upd.tried = Date.now(); draw();
    try {
      // All tags of this app in one call (a releases page can fill up with the other apps' builds).
      const start = `refs/tags/${tag}-`, n = Math.max(0, ...(await api(`git/matching-refs/tags/${tag}-`)).map(r => String(r.ref).startsWith(start) ? +r.ref.slice(start.length) || 0 : 0));
      if (!n) throw new Error(T.none);
      if (n > BUILD && (n !== upd.newest || !upd.text)) { // only offer it once the file is really there
        const r = await api(`releases/tags/${tag}-${n}`);
        if ((r.assets || []).some(a => a.name === file)) { upd.newest = n; upd.text = r.body || ''; upd.sent = false; }
      } else upd.newest = n;
      upd.checked = Date.now();
      try { localStorage.upd = JSON.stringify({newest:upd.newest, text:upd.text, checked:upd.checked}); } catch (e) { /* storage full: asked again next time */ }
    } catch (e) { upd.failed = navigator.onLine ? T.failed(e.name === 'AbortError' ? T.silent : e.message) : T.offline; }
    upd.busy = false; draw(); pop();
  }
  function install(){ // Android hands a link to another site to the browser, which downloads it
    const a = el('a'); a.href = `https://github.com/${REPO}/releases/download/${tag}-${upd.newest}/${file}`; a.target = '_blank'; a.rel = 'noopener';
    document.body.append(a); a.click(); a.remove(); upd.sent = true; draw();
  }
  bar.onclick = install; go.onclick = install; later.onclick = () => dlg.close();
  btn.onclick = () => { if (newer()) install(); else check(); };
  // Android's back button closes the pop-up instead of the app
  dlg.addEventListener('close', () => { if (history.state?.upd) history.back(); });
  addEventListener('popstate', () => { if (dlg.open && !history.state?.upd) dlg.close(); setTimeout(pop, 400); }); // it may have waited for a sheet to close
  document.addEventListener('close', () => setTimeout(pop, 400), true);
  document.addEventListener('visibilitychange', () => { if (!document.hidden && Date.now() - upd.tried > 20e3) check(); });
  addEventListener('online', () => setTimeout(() => { if (upd.failed) check(); }, 2000)); // the first seconds the connection often does not work yet
  setInterval(() => { if (card.getClientRects().length) draw(); }, 30e3);
  draw(); check();
})();
