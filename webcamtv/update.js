'use strict';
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
  const how = 'Your browser is downloading WebcamTV.apk. Open that file, then tap Update.';
  $('upd').hidden = !newer(); $('updBarText').textContent = upd.sent ? how : `Build ${upd.newest} is ready`;
  $('updBarGo').textContent = upd.sent ? 'Again' : 'Update now'; $('updFail').hidden = !upd.failed || newer(); $('updFail').textContent = upd.failed;
  $('updBtn').disabled = upd.busy || !BUILD; $('updBtn').textContent = newer() ? (upd.sent ? 'Download again' : `Update now to build ${upd.newest}`) : upd.busy ? 'Checking…' : 'Check for updates';
  $('updState').textContent = !BUILD ? 'Updates work in the Android app.' : newer() ? (upd.sent ? how : `You have build ${BUILD}.`) : upd.busy ? `You have build ${BUILD}.` : upd.failed ? `${upd.failed} You have build ${BUILD}.` : `Up to date with build ${BUILD}, ${ago()}.`;
  $('updTitle').textContent = `Webcam TV build ${upd.newest} is ready`; $('updGo').textContent = upd.sent ? 'Download again' : 'Update now'; $('updLater').textContent = upd.sent ? 'Close' : 'Later'; $('updHave').textContent = upd.sent ? how : `You have build ${BUILD}.`;
  const l = upd.text.split('\n').filter(x => x.startsWith('- ')); $('updNew').hidden = !l.length || upd.sent;
  $('updList').replaceChildren(...l.map(x => Object.assign(document.createElement('li'), {textContent:x.slice(2)})));
}
/** Once per start, and never on top of something that is open. */
function popUpdate(){
  if (!newer() || upd.popped || document.hidden || document.querySelector('dialog[open]')) return;
  upd.popped = true; history.pushState({dlg:'updDlg'}, ''); $('updDlg').showModal();
}
async function api(path){
  const c = new AbortController(), t = setTimeout(() => c.abort(), 15000);
  try { const r = await fetch(API + path, {cache:'no-store', signal:c.signal}); if (!r.ok) throw new Error('GitHub answered ' + r.status); return await r.json(); } finally { clearTimeout(t); }
}
async function checkUpdate(){
  if (upd.busy || !BUILD) return; upd.busy = true; upd.failed = ''; upd.tried = Date.now(); drawUpdate();
  try {
    // All webcamtv-N tags in one call (a releases page can fill up with the other apps' builds).
    const n = Math.max(0, ...(await api('git/matching-refs/tags/webcamtv-')).map(r => +(/^refs\/tags\/webcamtv-(\d+)$/.exec(r.ref || '')?.[1] || 0)));
    if (!n) throw new Error('GitHub shows no builds');
    if (n > BUILD && (n !== upd.newest || !upd.text)) { // only offer it once the file is really there
      const r = await api('releases/tags/webcamtv-' + n);
      if ((r.assets || []).some(a => a.name === 'WebcamTV.apk')) { upd.newest = n; upd.text = r.body || ''; upd.sent = false; }
    } else upd.newest = n;
    localStorage.newest = upd.newest; localStorage.newestText = upd.text; localStorage.checked = Date.now();
  } catch (e) { upd.failed = navigator.onLine ? `Could not check for updates (${e.name === 'AbortError' ? 'no answer' : e.message}).` : 'Could not check for updates, because there is no connection.'; }
  upd.busy = false; drawUpdate(); popUpdate();
}
function install(){ // a link to another site opens in the phone's browser, which downloads the file
  visit(`https://github.com/zonnestralen/trailmap/releases/download/webcamtv-${upd.newest}/WebcamTV.apk`); upd.sent = true; drawUpdate();
}
$('upd').onclick = install; $('updGo').onclick = install; $('updLater').onclick = () => $('updDlg').close();
$('updBtn').onclick = () => { if (newer()) install(); else checkUpdate(); };
for (const id of ['set', 'updDlg']) $(id).addEventListener('close', () => setTimeout(popUpdate, 400)); // was waiting for this one to close
document.addEventListener('visibilitychange', () => { if (!document.hidden && Date.now() - upd.tried > 20e3) checkUpdate(); });
addEventListener('online', () => setTimeout(() => { if (upd.failed) checkUpdate(); }, 2000));
setInterval(() => { if ($('set').open) drawUpdate(); }, 30e3);
drawUpdate(); checkUpdate();
