'use strict';
// Weerjaren: tabs, header, settings, the morning notification, updates and the start.
let tab = 'home', seenDay = today();
const calm = matchMedia('(prefers-reduced-motion:reduce)').matches;
function draw(){
  document.querySelectorAll('[data-tab]').forEach(b => b.setAttribute('aria-selected', b.dataset.tab === (tab === 'day' ? 'home' : tab))); // One day belongs to the start screen
  options($('station'), STATIONS.map(s => [s[0], s[1]]), S.stn);
  const {st} = data(), l = K.series(st, 'TG', 'year', 1); $('strip').innerHTML = l.length > 4 ? stripesSvg('TG', l, 640, 7) : '';
  Views[tab].draw(); drawSummary();
  const last = Y.lastDay(st), got = store.get('got' + S.stn, 0); $('age').textContent = last === null ? '' : `Measured by KNMI in ${place()[1]}, up to ${dmy(last)}.`;
  $('setAge').textContent = last === null ? '' : `${place()[1]}: ${dmy(st.start)} to ${dmy(last)}${got ? `, checked ${new Date(got).toLocaleString('en-GB', {day:'numeric', month:'short', hour:'2-digit', minute:'2-digit'})}` : ', saved with the app'}.`;
}
let due = 0;
onData = stn => { // new figures: draw once per frame, whatever comes in
  if (stn !== S.stn && stn !== S.other) return;
  const d = data(); say(d.failed ? d.st.days ? `Could not reach ${d.failed}. You see the last saved figures.` : 'Could not reach KNMI. Check your connection and open the app again.' : S.other && data(S.other).failed && !data(S.other).st.days ? `Could not get the figures of ${place(S.other)[1]}.` : '');
  if (!due) due = requestAnimationFrame(() => { due = 0; draw(); });
  if (stn === S.stn && !d.busy) sendRecords();
  if (!d.busy) retry(d.failed);
};
// No connection yet, such as just after the phone started or in a tunnel: try a few more times, and as soon as it is back.
let tries = 0, later = 0;
function retry(failed){
  if (!failed) { if (!data().failed && !(S.other && data(S.other).failed)) { tries = 0; clearTimeout(later); later = 0; } return; }
  if (!later && tries < 4) later = setTimeout(() => { later = 0; tries++; if (!document.hidden) refresh(false); }, [5, 15, 40, 120][tries] * 1000);
}
addEventListener('online', () => setTimeout(() => { if (data().failed || S.other && data(S.other).failed) { tries = 0; refresh(false); } }, 2000)); // the first seconds the connection often does not work yet
function refresh(force){ update(S.stn, force); if (S.other) update(S.other, force); }

function showTab(t, push){
  if (t !== tab && push) history.pushState({tab:t, deep:(history.state?.deep || 0) + 1}, ''); tab = t;
  document.querySelectorAll('main > section').forEach(s => { s.hidden = s.id !== 'v-' + t; }); scrollTo(0, 0); draw();
}
// Back returns to the start screen (or to the screen a jump came from), then leaves the app.
document.querySelectorAll('[data-tab]').forEach(b => b.onclick = () => {
  const t = b.dataset.tab; if (t === tab) return scrollTo({top:0, behavior:calm ? 'auto' : 'smooth'});
  if (t === 'home') return history.state?.deep ? history.go(-history.state.deep) : showTab(t);
  if (history.state?.tab) { history.replaceState({...history.state, tab:t}, ''); showTab(t); } else showTab(t, true);
});
function showDialog(id){ history.pushState({...history.state, dlg:id}, ''); $(id).showModal(); $(id).scrollTop = 0; }
for (const id of ['dateDlg', 'setDlg', 'sumDlg']) $(id).addEventListener('close', () => { if (history.state?.dlg) history.back(); });
addEventListener('popstate', () => { const o = document.querySelector('dialog[open]'); if (o && !history.state?.dlg) o.close(); const t = history.state?.tab || 'home'; if (t !== tab) showTab(t); });
$('station').onchange = async e => {
  S.stn = +e.target.value; if (S.other === S.stn) S.other = 0; save(); say(''); for (const v of Object.values(Views)) v.reset();
  await open(S.stn); draw(); update(S.stn);
};
let width = innerWidth; addEventListener('resize', () => { if (innerWidth !== width) { width = innerWidth; draw(); } });
darkQ.addEventListener('change', draw);
document.addEventListener('visibilitychange', () => {
  if (document.hidden) return;
  if (today() !== seenDay) { seenDay = today(); Views.compare.newDay(); Views.day.newDay(); draw(); }
  refresh(false);
});

// ---------- settings and the morning notification ----------
let sent = '';
/** The phone's own part does the morning check, so it needs the records of every date. */
async function sendRecords(){
  const {st} = data(); if (!N?.setAlert || !st.days) return;
  const [, name, lat, lon] = place(), cfg = JSON.stringify({...S.alert, name, lat, lon, since:Y.parts(st.start).y, records:S.alert.on ? K.dateRecords(st) : {}});
  if (cfg === sent) return; try { await N.setAlert({cfg}); sent = cfg; } catch (e) { /* asked again at the next change */ }
}
/** Did the message about the monthly summary open the app? */
async function opened(){ try { if ((await N?.opened?.())?.what === 'summary') { const p = Y.step(Y.current('month', today()), -1); openSummary(p.y, p.m); } } catch (e) { /* an app without this call */ } }
addEventListener('weerjaren-open', opened);
async function allowed(){ try { return (await N.notifications()).allowed; } catch (e) { return false; } }
function settings(){
  const a = S.alert, m = $('alertMsg'); $('alertOn').checked = a.on; $('alertClose').value = a.close; $('alertHour').value = a.hour; $('alertTest').disabled = !a.on; $('monthlyOn').checked = !!a.monthly;
  m.textContent = 'For rain and wind: from 90% of the record.';
  if (!N) { m.textContent = 'Messages work in the Android app.'; $('alertTest').disabled = true; }
  else if (a.on || a.monthly) allowed().then(ok => { if (!ok) m.textContent = 'Notifications are off for Weerjaren in Android\'s settings.'; });
}
options($('alertHour'), [6, 7, 8, 9, 10].map(h => [h, `${h}:00`]), S.alert.hour);
$('gear').onclick = () => { settings(); showDialog('setDlg'); };
for (const [id, k] of [['alertOn', 'on'], ['monthlyOn', 'monthly']]) $(id).onchange = async e => { S.alert[k] = e.target.checked; save(); settings(); if (S.alert[k]) { try { await N?.askNotifications?.(); } catch (x) { /* the text below the switch says so */ } settings(); } sendRecords(); };
$('alertHour').onchange = e => { S.alert.hour = +e.target.value; save(); sendRecords(); };
$('alertClose').onchange = e => { S.alert.close = +e.target.value; save(); sendRecords(); };
$('alertTest').onclick = async () => { const m = $('alertMsg'); m.textContent = 'Checking today…'; try { await sendRecords(); m.textContent = (await N.testAlert()).text; } catch (e) { m.textContent = 'Not sent: ' + (e.message || e); } };
$('again').onclick = async () => { const b = $('again'); b.disabled = true; b.textContent = 'Getting them…'; await update(S.stn, true); b.disabled = false; b.textContent = data().failed ? `Could not reach ${data().failed}` : 'Up to date'; setTimeout(() => { b.textContent = 'Get the newest figures'; }, 4000); };

// ---------- update check (same approach as the other apps in this repo) ----------
const BUILD = parseInt('__BUILD__', 10) || 0; // filled in by the Android build
async function checkUpdate(manual){
  const out = $('updResult');
  if (!BUILD) { if (manual) out.textContent = 'Update check works in the Android app.'; return; }
  if (manual) out.textContent = 'Checking…';
  try {
    // All weerjaren-N tags in one call (a releases page can fill up with the other apps' builds).
    const j = await http('https://api.github.com/repos/zonnestralen/trailmap/git/matching-refs/tags/weerjaren-');
    const n = Math.max(0, ...j.map(r => /^refs\/tags\/weerjaren-(\d+)$/.exec(r.ref || '')).filter(Boolean).map(m => +m[1]));
    if (n > BUILD) {
      const url = `https://github.com/zonnestralen/trailmap/releases/download/weerjaren-${n}/Weerjaren.apk`;
      const html = `Build ${n} is available (you have ${BUILD}). <a href="${url}" target="_blank" rel="noopener">Download Weerjaren.apk</a>`;
      out.innerHTML = html; $('upd').innerHTML = html; $('upd').hidden = false;
      if (!manual) updPopup({title:'Update available', text:`Weerjaren build ${n} is ready (you have ${BUILD}).`, url, install:'Install', later:'Later'});
    } else if (manual) out.textContent = `You're on the latest build (${BUILD}).`;
  } catch (e) { if (manual) out.textContent = 'Could not reach GitHub. Try again later.'; }
}
$('updCheck').addEventListener('click', e => { e.preventDefault(); checkUpdate(true); });

// ---------- update pop-up on open (same snippet in every app of this repo) ----------
// Checks silently each time the app opens or comes back to the front (at most every 30 min);
// shows a pop-up once per app session when a newer build is on GitHub.
let updPopShown = false, updLastAuto = 0;
function updPopup(o){ // o: {title, text, url, install, later}
  if (updPopShown || document.getElementById('updPop')) return;
  updPopShown = true;
  const d = document.createElement('div'); d.id = 'updPop';
  d.style.cssText = 'position:fixed;inset:0;z-index:2147483000;background:rgba(0,0,0,.55);display:flex;align-items:center;justify-content:center;padding:24px';
  d.innerHTML = '<div style="background:#13233a;color:#eaf1fa;border-radius:14px;padding:18px 18px 14px;max-width:340px;width:100%;font:15px/1.45 system-ui,-apple-system,sans-serif;box-shadow:0 10px 34px rgba(0,0,0,.5)">'
    + '<div data-t style="font-weight:700;font-size:17px;margin-bottom:6px"></div><div data-x style="color:#9db0c8"></div>'
    + '<div style="display:flex;gap:10px;justify-content:flex-end;margin-top:18px">'
    + '<button data-l type="button" style="background:none;border:1px solid #233853;color:#eaf1fa;border-radius:9px;padding:9px 16px;font:inherit"></button>'
    + '<a data-i target="_blank" rel="noopener" style="background:#2370cd;color:#fff;border-radius:9px;padding:9px 18px;font:inherit;font-weight:700;text-decoration:none"></a></div></div>';
  d.querySelector('[data-t]').textContent = o.title; d.querySelector('[data-x]').textContent = o.text;
  d.querySelector('[data-l]').textContent = o.later; const a = d.querySelector('[data-i]'); a.textContent = o.install; a.href = o.url;
  const close = () => d.remove();
  d.querySelector('[data-l]').onclick = close; a.addEventListener('click', () => setTimeout(close, 300));
  d.addEventListener('click', e => { if (e.target === d) close(); });
  document.body.appendChild(d);
}
function updAuto(){ if (!BUILD || updPopShown || Date.now() - updLastAuto < 30 * 60e3) return; updLastAuto = Date.now(); checkUpdate(false); }
document.addEventListener('visibilitychange', () => { if (!document.hidden) updAuto(); });
setTimeout(updAuto, 3000);

// ---------- start ----------
(async () => { history.replaceState(null, ''); await Promise.all([open(S.stn), S.other ? open(S.other) : null]); draw(); refresh(false); opened(); })();
