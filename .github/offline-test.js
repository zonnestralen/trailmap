// Installs one app, switches the connection off and on, and checks that the app notices both.
// Usage: node offline-test.js <app> <apk>
const {execSync} = require('child_process');
const [name, apk] = process.argv.slice(2), APP = 'io.github.zonnestralen.' + name;
const adb = c => execSync('adb ' + c, {encoding:'utf8', maxBuffer:5e7}), sleep = ms => new Promise(r => setTimeout(r, ms));
let bad = 0; const is = (what, ok, more = '') => { if (!ok) bad++; console.log(ok ? 'ok  ' : 'FAIL', what, more); };

// prepare: runs while offline, makes the app want to refresh and calls hit() when it does.
// start and ready: runs once at the start, and what to wait for before the connection goes off.
// said: what the screen shows while offline.
const APPS = {
  trailmap: {
    // Zooming in while offline enlarges the saved tiles; once connected the map must fetch the sharp ones.
    prepare: `const old = window.fetch; window.fetch = (u, o) => { if (/\\.png|tile/i.test(String(u))) hit(); return old(u, o); };
      const m = document.getElementById('map'), b = m.getBoundingClientRect(); m.dispatchEvent(new MouseEvent('dblclick', {bubbles:true, clientX:b.left + b.width / 2, clientY:b.top + b.height / 2}));`,
    said: `document.getElementById('netdot').title === 'offline'`, back: `document.getElementById('netdot').title === 'online'`,
  },
  evidesnieuws: {
    start: `localStorage.setItem('en_bfDone', 'true')`, // skips the one-time archive of a year
    ready: `/^Bijgewerkt|mislukt/.test(document.getElementById('upd').textContent)`,
    prepare: `localStorage.setItem('en_fetched', '0'); new MutationObserver(() => { if (/ophalen…/.test(document.getElementById('upd').textContent)) hit(); }).observe(document.getElementById('upd'), {childList:true, characterData:true, subtree:true});`,
    said: `/^Geen internet/.test(document.getElementById('upd').textContent)`,
  },
  spits: {
    // A made-up key and places, set while offline; nothing is sent to TomTom, the page gets a refusal at once.
    before: `localStorage.setItem('spits.v1', JSON.stringify({key:'offline-test', homePos:{latitude:52.1, longitude:4.5}, workPos:{latitude:51.9, longitude:4.5}, homeName:'A', workName:'B'})); location.reload();`,
    prepare: `const old = window.fetch; window.fetch = (u, o) => { if (!String(u).includes('tomtom')) return old(u, o); hit(); return Promise.resolve(new Response('{}', {status:403})); };`,
  },
  charge: {
    prepare: `new MutationObserver(() => { if (document.getElementById('refresh').classList.contains('busy')) hit(); }).observe(document.getElementById('refresh'), {attributes:true});`,
    said: `/You're offline/.test(document.body.innerText)`, back: `!/You're offline/.test(document.body.innerText)`,
  },
  weerjaren: {
    prepare: `clearTimeout(later); later = 0; tries = 4; data().failed = 'KNMI'; const old = refresh; window.refresh = f => { hit(); return old(f); };`,
  },
};
const T = APPS[name];

(async () => {
  for (let i = 0; ; i++) try { adb('wait-for-device'); adb('root'); break; } catch (e) { if (i === 5) throw e; await sleep(4000); } // right after the start the connection can still be closed
  await sleep(3000); adb('wait-for-device'); adb('shell settings put global hide_error_dialogs 1');
  let ws, id = 0; const wait = new Map();
  const connect = async () => {
    ws?.close(); await sleep(6000);
    adb(`forward tcp:9333 localabstract:webview_devtools_remote_${adb('shell pidof ' + APP).trim()}`);
    const page = (await (await fetch('http://127.0.0.1:9333/json')).json()).find(p => p.type === 'page'); ws = new WebSocket(page.webSocketDebuggerUrl);
    await new Promise(r => ws.onopen = r); ws.onmessage = e => { const m = JSON.parse(e.data); wait.get(m.id)?.(m.result); };
  };
  const run = async js => { const r = await new Promise(ok => { wait.set(++id, ok); ws.send(JSON.stringify({id, method:'Runtime.evaluate', params:{expression:`(async()=>{${js}})()`, awaitPromise:true, returnByValue:true}})); }); if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text); return r.result.value; };
  const until = async (js, s = 20) => { for (let i = 0; i < s * 2; i++) { if (await run('return !!(' + js + ')')) return true; await sleep(500); } return false; };
  const air = on => adb('shell cmd connectivity airplane-mode ' + (on ? 'enable' : 'disable'));

  // Some emulator starts have Wi-Fi and mobile data without internet. Android marks a network VALIDATED once it works; until then, reconnect.
  const linked = () => /NetworkAgentInfo.*VALIDATED/.test(adb('shell dumpsys connectivity').replace(/NOT_VALIDATED/g, '')); let online = false;
  for (let i = 0; i < 6 && !online; i++) {
    if (i) { air(true); await sleep(3000); air(false); }
    for (let s = 0; s < 30 && !online; s++) { online = linked(); if (!online) await sleep(1000); }
  }
  if (!online) throw new Error('the emulator has no internet, so nothing was tested');

  adb(`install -r "${apk}"`);
  is('has the permission', adb('shell dumpsys package ' + APP).includes('android.permission.ACCESS_NETWORK_STATE: granted=true'));
  for (const p of ['POST_NOTIFICATIONS', 'ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION']) try { adb(`shell pm grant ${APP} android.permission.${p} 2>&1`); } catch (e) { /* this app does not ask for it */ }
  adb(`shell am start -W -n ${APP}/.MainActivity`); await connect(); if (T.start) await run(T.start); await sleep(10000);
  is('online at the start', await run('return navigator.onLine'));

  if (T.ready) is('first refresh done', await until(T.ready, 180));

  air(true);
  is('notices that the connection is gone', await until('!navigator.onLine'));
  if (T.said) is('says so on the screen', await until(T.said, 10));
  if (T.before) { await run(T.before); await connect(); is('still offline after a restart of the page', await run('return !navigator.onLine')); await sleep(3000); }
  await run(`window.hits = []; window.hit = () => hits.push(Date.now()); addEventListener('online', () => { window.backAt ??= Date.now(); }); ${T.prepare}`);
  await sleep(3000); is('does not refresh while offline', await run('return hits.length === 0'), await run('return hits.length'));

  air(false);
  is('notices that the connection is back', await until('navigator.onLine && window.backAt', 60));
  is('refreshes by itself', await until('hits.some(t => t >= backAt)', 15));
  const after = await run('return hits.find(t => t >= backAt) - backAt'); is('about 2 seconds later', after >= 1900 && after < 6000, after + ' ms');
  if (T.back) is('the offline message is gone', await until(T.back, 20));
  is('no crash', !new RegExp('FATAL EXCEPTION[\\s\\S]{0,300}' + APP).test(adb('logcat -d')));
  console.log(bad ? bad + ' failed' : 'all passed'); process.exit(bad ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
