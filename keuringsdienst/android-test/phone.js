// Drives the installed app through the WebView's debug port and checks what only a phone can show, with NPO's live data.
const {execSync} = require('child_process'), fs = require('fs'), path = require('path');
const APP = 'io.github.zonnestralen.keuringsdienst', OUT = path.join(__dirname, '..', 'results'); fs.mkdirSync(OUT, {recursive:true});
const adb = c => execSync('adb ' + c, {encoding:'utf8', maxBuffer:5e7}), sleep = ms => new Promise(r => setTimeout(r, ms));
const shot = n => fs.writeFileSync(path.join(OUT, n + '.png'), execSync('adb exec-out screencap -p', {maxBuffer:5e7}));
let bad = 0; const is = (what, ok, more = '') => { if (!ok) bad++; console.log(ok ? 'ok  ' : 'FAIL', what, more); };
(async () => {
  for (let i = 0; ; i++) try { adb('wait-for-device'); adb('root'); break; } catch (e) { if (i === 5) throw e; await sleep(4000); }
  await sleep(3000); adb('wait-for-device'); adb('shell settings put global hide_error_dialogs 1');
  let ws, id = 0; const wait = new Map();
  const connect = async () => {
    ws?.close(); await sleep(6000);
    adb(`forward tcp:9333 localabstract:webview_devtools_remote_${adb('shell pidof ' + APP).trim()}`);
    const page = (await (await fetch('http://127.0.0.1:9333/json')).json()).find(p => p.type === 'page'); ws = new WebSocket(page.webSocketDebuggerUrl);
    await new Promise(r => ws.onopen = r); ws.onmessage = e => { const m = JSON.parse(e.data); wait.get(m.id)?.(m.result); };
  };
  const open = async () => { adb(`shell am start -W -n ${APP}/.MainActivity`); await connect(); };
  const run = async js => { const r = await new Promise(ok => { wait.set(++id, ok); ws.send(JSON.stringify({id, method:'Runtime.evaluate', params:{expression:`(async()=>{${js}})()`, awaitPromise:true, returnByValue:true, userGesture:true}})); }); if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text); return r.result.value; };
  const until = async (js, s = 60) => { for (let i = 0; i < s; i++) { if (await run('return !!(' + js + ')')) return true; await sleep(1000); } return false; };
  const back = () => { const hung = /Application Not Responding: ([\w.]+)/.exec(adb('shell dumpsys window windows'))?.[1]; if (hung && hung !== APP) adb('shell am force-stop ' + hung); adb('shell input keyevent 4'); };
  const front = () => adb('shell dumpsys activity activities').split('\n').find(l => /ResumedActivity/.test(l)) || '';

  // Some emulator starts have Wi-Fi without internet. Android marks a network VALIDATED once it works; until then, reconnect.
  const linked = () => /NetworkAgentInfo.*VALIDATED/.test(adb('shell dumpsys connectivity').replace(/NOT_VALIDATED/g, '')); let online = false;
  for (let i = 0; i < 6 && !online; i++) {
    if (i) { adb('shell cmd connectivity airplane-mode enable'); await sleep(3000); adb('shell cmd connectivity airplane-mode disable'); }
    for (let s = 0; s < 30 && !online; s++) { online = linked(); if (!online) await sleep(1000); }
  }
  is('emulator is online', online); if (!online) throw new Error('the emulator has no internet, so nothing was tested');

  // ---------- the app as it was, called Keuringsdienst, and this build over it ----------
  const r = await fetch('https://github.com/zonnestralen/trailmap/releases/download/kvw-10/Keuringsdienst.apk'); if (!r.ok) throw new Error('kvw-10 ' + r.status);
  fs.writeFileSync('/tmp/old.apk', Buffer.from(await r.arrayBuffer())); adb('install -r /tmp/old.apk'); await open();
  is('the old app loads', await until(`document.querySelectorAll('.ep').length > 5`));
  await run(`localStorage.setItem('kvw.seen', '["dirty-tony_2","keuringsdienst-van-waarde_140"]')`); await sleep(1500);
  adb(`shell am force-stop ${APP}`); adb('install -r ' + path.join(__dirname, '..', 'signed', 'NPO-FAV.apk')); await open();
  is('live episodes on the phone', await until(`!busy && document.querySelectorAll('.ep').length > 5`), await run(`return document.querySelectorAll('.ep').length + ' episodes ' + failed`));
  is('installs over it and keeps what was watched', await run(`return seen.has('dirty-tony_2') && seen.has('keuringsdienst-van-waarde_140') && document.querySelectorAll('.ep.seen').length === 2`));
  is('Android asks about notifications', /permissioncontroller/i.test(front()), front().trim()); await sleep(500); shot('1-ask');
  adb(`shell am force-stop ${APP}`); adb(`shell pm grant ${APP} android.permission.POST_NOTIFICATIONS`); await open(); await until('!busy && S.got'); await sleep(3000); shot('2-list');
  is('pictures load', await until(`[...document.images].some(i => i.naturalWidth > 100)`, 20));
  // GitHub allows 60 questions an hour per address, and the runners share theirs. Then the app must say so, and gets the same answer through the runner.
  await until('!upd.busy && upd.tried', 20);
  if (await run('return /antwoordde (403|429)/.test(upd.failed)')) {
    const a = await fetch('https://api.github.com/repos/zonnestralen/trailmap/git/matching-refs/tags/npofav-', {headers:{authorization:'Bearer ' + process.env.GH_TOKEN}}); if (!a.ok) throw new Error('GitHub ' + a.status);
    console.log('GitHub refused this address:', await run('return updState.textContent')); await run(`const real = window.fetch; window.fetch = async () => new Response(${JSON.stringify(await a.text())}); await checkUpdate(); window.fetch = real`);
  }
  is('up to date', await until(`/nieuwste versie/.test(updState.textContent)`, 20), await run('return updState.textContent'));
  is('is called NPO-FAV', execSync(`$(ls -d $ANDROID_HOME/build-tools/*/ | sort -V | tail -1)aapt dump badging ${path.join(__dirname, '..', 'signed', 'NPO-FAV.apk')}`, {encoding:'utf8', maxBuffer:5e7}).includes("application-label:'NPO-FAV'"));

  // ---------- settings: search, add, hide ----------
  await run(`$('gear').click()`); await sleep(800); shot('3-settings');
  await run(`$('words').value = 'klokhuis'; $('words').oninput()`); is('search', await until(`found.some(s => s.slug === 'het-klokhuis')`, 20), await run('return found.map(s => s.name).join(", ")')); await sleep(1500);
  await run(`$('found').scrollIntoView()`); await sleep(800); shot('4-search');
  await run(`[...document.querySelectorAll('.hit')].find(d => d.textContent.startsWith('Het Klokhuis')).querySelector('button').click()`);
  is('added', await until(`!busy && S.eps['het-klokhuis']?.length > 5`, 30)); await run(`$('sw-dirty-tony').click()`); await sleep(1500);
  back(); await sleep(1500); is('back closes settings', await run(`return !document.querySelector('dialog[open]')`)); is('Dirty Tony is hidden', await run(`return ![...document.querySelectorAll('.show')].some(x => x.textContent === 'Dirty Tony')`));
  await run(`$('gear').click(); $('sw-dirty-tony').click()`); await until('!busy', 20); await run(`$('set').close()`); await sleep(1000);
  await run(`document.querySelector('.ep:not(.seen) .star').click()`); await sleep(1000); shot('5-later');
  await run(`document.querySelector('.ep.seen').scrollIntoView({block:'center'})`); await sleep(1200); shot('6-watched'); await run('scrollTo(0, 0)');
  await run(`document.querySelector('.chip').click()`); await sleep(500); is('watched can be hidden', await run(`return !document.querySelector('.ep.seen')`)); await run(`document.querySelector('.chip').click()`);
  const slug = await run(`const c = document.querySelector('.ep:not(.seen)'), s = [...cards].find(([, x]) => x.root === c)[0]; c.querySelector('.play').click(); return s`); await sleep(5000);
  is('an episode opens outside the app and is watched', !front().includes(APP) && await run(`return seen.has('${slug}')`), front().trim()); await open();
  adb('shell cmd uimode night yes'); await sleep(2500); shot('7-dark'); adb('shell cmd uimode night no');
  adb('shell cmd connectivity airplane-mode enable'); await sleep(3000); await run('await refresh()'); is('no connection is said, the list stays', await run(`return /Geen verbinding/.test(failed) && document.querySelectorAll('.ep').length > 5`), await run('return failed'));
  adb('shell cmd connectivity airplane-mode disable'); is('and refreshes once connected', await until('!failed && !busy', 60));

  // ---------- the check with the app closed: as if the newest two episodes of Het Klokhuis were not there yet ----------
  is('next check is planned', adb('shell dumpsys alarm').includes(APP + '.CHECK'));
  const title = await run(`return S.eps['het-klokhuis'][0].title`), gone = await run(`return S.eps['het-klokhuis'].slice(0, 2).map(e => e.slug)`);
  adb(`shell am force-stop ${APP}`); ws.onmessage = null; ws.close();
  const prefs = `/data/data/${APP}/shared_prefs/npofav.xml`; let xml = adb(`shell cat ${prefs}`);
  xml = xml.replace(/(<string name="known">)([\s\S]*?)(<\/string>)/, (m, a, k, z) => { for (const g of gone) k = k.replace(`&quot;${g}&quot;,`, ''); return a + k + z; });
  fs.writeFileSync('/tmp/prefs.xml', xml); adb('push /tmp/prefs.xml /data/local/tmp/prefs.xml'); adb(`shell "cat /data/local/tmp/prefs.xml > ${prefs}"`);
  const check = () => adb(`shell am broadcast --include-stopped-packages -a ${APP}.CHECK -n ${APP}/.Alerts`), shown = () => adb('shell dumpsys notification --noredact');
  check(); let told = false; for (let i = 0; i < 40 && !told; i++) { await sleep(1000); told = shown().includes('2 nieuwe afleveringen: ' + title); }
  is('new episodes give a notification', told, title); is('and only for that show', !/android.title=String \((Dirty Tony|Keuringsdienst)/.test(shown()));
  adb('shell cmd statusbar expand-notifications'); await sleep(1500); shot('8-notification'); adb('shell cmd statusbar collapse');
const posts = () => (shown().match(/mUpdateTimeMs=\d+/g) || []).join(); const first = posts(); check(); await sleep(12000); is('not twice', first && posts() === first, first);

  // ---------- a newer version, pretended ----------
  await open(); await run(`localStorage.newest = 9999; localStorage.newestText = '- Regel een\\n- Regel twee'; localStorage.checked = Date.now(); upd.newest = 9999; upd.text = localStorage.newestText; drawUpdate(); popUpdate()`); await sleep(1000);
  is('update pop-up', await run(`return $('updDlg').open && $('updList').children.length === 2`)); shot('9-update'); back(); await sleep(1200); is('back closes it and the bar stays', await run(`return !$('updDlg').open && !$('upd').hidden`)); shot('91-bar');
  await run(`$('updBtn').click()`); await sleep(5000); is('the button opens the download outside the app', !front().includes(APP), front().trim());
  is('no crash', !new RegExp('FATAL EXCEPTION[\\s\\S]{0,300}' + APP).test(adb('logcat -d')));
  console.log(bad ? bad + ' failed' : 'all passed'); process.exit(bad ? 1 : 0);
})().catch(e => {
  console.error(e);
  try { console.log(adb('logcat -d -b main,system,crash').split('\n').filter(l => /AndroidRuntime|FATAL|ANR in|has died/.test(l) && !/VM exiting/.test(l)).slice(-60).join('\n')); shot('error'); } catch (x) { /* no emulator left */ }
  process.exit(1); });
