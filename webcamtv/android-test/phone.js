// Drives the installed debug app through the WebView's debug port and checks what only a phone can show.
const {execSync} = require('child_process'), fs = require('fs'), path = require('path');
const APP = 'io.github.zonnestralen.webcamtv', OUT = path.join(__dirname, '..', 'results'); fs.mkdirSync(OUT, {recursive:true});
const adb = c => execSync('adb ' + c, {encoding:'utf8', maxBuffer:5e7, timeout:90000}), sleep = ms => new Promise(r => setTimeout(r, ms));
const shot = n => fs.writeFileSync(path.join(OUT, n + '.png'), execSync('adb exec-out screencap -p', {maxBuffer:5e7, timeout:60000}));
let bad = 0; const is = (what, ok, more = '') => { if (!ok) bad++; console.log(ok ? 'ok  ' : 'FAIL', what, more); };
(async () => {
  for (let i = 0; ; i++) try { adb('wait-for-device'); adb('root'); break; } catch (e) { if (i === 5) throw e; await sleep(4000); } // right after the start the connection can still be closed
  await sleep(3000); adb('wait-for-device');
  adb('shell settings put global hide_error_dialogs 1');
  let ws, id = 0; const wait = new Map();
  const connect = async () => {
    ws?.close(); await sleep(6000);
    adb(`forward tcp:9333 localabstract:webview_devtools_remote_${adb('shell pidof ' + APP).trim()}`);
    const page = (await (await fetch('http://127.0.0.1:9333/json', {signal:AbortSignal.timeout(20000)})).json()).find(p => p.type === 'page'); ws = new WebSocket(page.webSocketDebuggerUrl);
    await new Promise((r, no) => { ws.onopen = r; ws.onerror = () => no(new Error('the page does not let the test in')); }); ws.onmessage = e => { const m = JSON.parse(e.data); wait.get(m.id)?.(m.result); };
  };
  const open = async () => { adb(`shell am start -W -n ${APP}/.MainActivity`); await connect(); };
  const run = async js => { const r = await new Promise((ok, no) => { const t = setTimeout(() => no(new Error('no answer from the page in 60 s: ' + js.slice(0, 80))), 60000); wait.set(++id, x => { clearTimeout(t); ok(x); }); ws.send(JSON.stringify({id, method:'Runtime.evaluate', params:{expression:`(async()=>{${js}})()`, awaitPromise:true, returnByValue:true, userGesture:true}})); }); if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text); return r.result.value; };
  const until = async (js, s = 60) => { for (let i = 0; i < s; i++) { if (await run('return !!(' + js + ')')) return true; await sleep(1000); } return false; };
  const back = () => { const hung = /Application Not Responding: ([\w.]+)/.exec(adb('shell dumpsys window windows'))?.[1]; if (hung && hung !== APP) { console.log('closed the message that ' + hung + ' hangs'); adb('shell am force-stop ' + hung); } adb('shell input keyevent 4'); };
  // Some emulator starts have Wi-Fi and mobile data without internet. Android marks a network VALIDATED once it works; until then, reconnect.
  const t0 = Date.now(), linked = () => /NetworkAgentInfo.*VALIDATED/.test(adb('shell dumpsys connectivity').replace(/NOT_VALIDATED/g, '')); let online = false;
  for (let i = 0; i < 6 && !online; i++) {
    if (i) { adb('shell cmd connectivity airplane-mode enable'); await sleep(3000); adb('shell cmd connectivity airplane-mode disable'); }
    for (let s = 0; s < 30 && !online; s++) { online = linked(); if (!online) await sleep(1000); }
  }
  is('emulator is online', online, Math.round((Date.now() - t0) / 1000) + ' s');
  if (!online) { console.log(adb('shell "ip addr; ping -c1 -W3 8.8.8.8; ping -c1 -W3 github.com; dumpsys connectivity | grep NetworkAgentInfo | cut -c1-900; true" 2>&1')); throw new Error('the emulator has no internet, so nothing was tested'); }


  adb(`install -r ${path.join(__dirname, '..', 'android/app/build/outputs/apk/debug/app-debug.apk')}`);
  await open(); is('cameras are listed without a location', await until(`document.querySelectorAll('.cam').length === cams.length + sunny.length && cams.length > 5 && sunny.length > 3 && [...document.querySelectorAll('#list h2')].map(h => h.textContent).join() === 'All cameras,Sunny places,Lively'`, 30)); await sleep(2000); back(); await sleep(1500); adb(`shell am force-stop ${APP}`);
  for (const p of ['ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION']) adb(`shell pm grant ${APP} android.permission.${p}`);
  for (let i = 0; i < 3; i++) adb('emu geo fix 4.4925 52.1475');
  await open(); let there = false; for (let i = 0; i < 10 && !there; i++) { adb(`emu geo fix ${4.4925 + i * 1e-5} 52.1475`); there = await until('me', 5); }
  is('location found', there, await run('return JSON.stringify(me)')); is('nearest first', await until(`document.querySelector('.cam b').textContent === 'Leiden'`, 10));
  is('previews load', await until(`[...document.querySelectorAll('.cam img')].filter(i => i.naturalWidth > 200).length > 2`, 40)); shot('1-list');
  // Open-Meteo counts requests per address, and this machine shares its address with others. When it says no (429), a stand-in answer tests the rest; any other trouble fails.
  if (!await until('air.at', 45)) { const why = await run(`try { const r = await fetch('https://api.open-meteo.com/v1/forecast?latitude=28.9&longitude=-13.6&current=temperature_2m'); return r.status + ' ' + (await r.text()).slice(0, 200); } catch (e) { return String(e); }`); console.log('no weather, Open-Meteo answers:', why);
    if (/^429 /.test(why)) { is('without weather the time is shown', await run(`return [...document.querySelectorAll('.there')].every(e => /^\\d\\d:\\d\\d$/.test(e.textContent))`));
      await run(`const real = fetch; window.fetch = async () => new Response(JSON.stringify(sunny.map(() => ({current:{temperature_2m:21, weather_code:0, is_day:1}})))); air.tried = 0; try { await weather(); } finally { window.fetch = real; }`); } }
  is('local time and weather at the sunny places', await until(`[...document.querySelectorAll('.there')].filter(e => /^\\d\\d:\\d\\d.*°, [a-z]/.test(e.textContent)).length === sunny.length && sunny.length > 3`, 40), await run(`return [...document.querySelectorAll('.there')].map(e => e.textContent).join(' | ')`));
  await run(`[...document.querySelectorAll('#list h2')].at(-1).scrollIntoView()`); is('sunny previews load', await until(`[...document.querySelectorAll('.there')].every(e => e.closest('.cam').querySelector('img')?.naturalWidth > 200)`, 40)); await sleep(1500); is('the list stays where you scrolled', await run('return scrollY > 300'), await run('return scrollY')); shot('11-sunny');
  await run(`document.querySelectorAll('.there')[0].closest('.cam').querySelector('.star').click()`); await sleep(500); is('a sunny place can be a favourite', await run(`return favs[0] === sunny[0].id && favCams()[0] === sunny[0] && !!document.querySelector('#list h2 + .cam .there')`)); await run(`document.querySelector('.cam .star').click(); scrollTo(0, 0)`); await sleep(500);
  const st = await run('return JSON.stringify(await TV.status())'); is('the Cast part answers', /"ready":(true|false)/.test(st), st);
  await run(`document.querySelectorAll('.cam .star')[0].click(); document.querySelectorAll('.cam .star')[2].click()`); await sleep(800); is('two favourites', await run(`return favs.length === 2 && document.querySelector('#list h2').textContent === 'Favourites'`)); shot('2-stars');
  const rid = fs.readFileSync(path.join(__dirname, '..', 'receiver-id.txt'), 'utf8').trim();
  if (rid) is('casting is ready', /"ready":true/.test(st), st); else is('says that casting is not set up', /"why":"no-id"/.test(st), st);
  if (process.env.CAST_TEST) { await run(`$('castBtn').click()`); await sleep(3000); const w = adb('exec-out uiautomator dump /dev/tty'); is('the list of TVs opens', /Cast to/.test(w), (w.match(/text="[^"]+"/g) || []).slice(0, 6).join(' ')); shot('3-choose'); back(); await sleep(1500); }
  if (rid) { await run(`[...document.querySelectorAll('.way button')].find(b => b.textContent === 'YouTube app').click()`); await sleep(500); is('casting through YouTube can be chosen', await run(`return opt.via === 'youtube' && !/Slideshow/.test($('hero').innerText)`), await run(`return $('hero').innerText.replace(/\\n+/g, ' / ')`)); shot('31-youtube');
    await run(`document.querySelector('.way button').click()`); }
  await run(`document.querySelector('[data-v=map]').click()`); is('map tiles', await until(`document.querySelectorAll('.leaflet-tile-loaded').length > 4`, 30)); await sleep(1500); shot('4-map');
  await run(`document.querySelector('[data-v=list]').click()`); adb('shell cmd uimode night yes'); await sleep(3000); is('dark', await run('return Look.isDark()')); shot('5-dark'); adb('shell cmd uimode night no'); await sleep(1000);
  await run(`$('gear').click()`); await sleep(900); shot('6-settings'); await run(`$('updBtn').click()`); await sleep(5000); is('update check answers', await run(`return !upd.busy && !!$('updState').textContent`), await run(`return $('updState').textContent`)); back(); await sleep(1200); is('back closes settings', await run(`return !$('set').open`));
  await run(`upd.newest = 99999; upd.text = '- First'; upd.popped = false; drawUpdate(); popUpdate()`); await sleep(900); is('pop-up for a newer build', await run(`return $('updDlg').open`)); shot('7-pop-up'); back(); await sleep(1200); is('back closes it, the bar stays', await run(`return !$('updDlg').open && !$('upd').hidden`));
  if (!rid && !process.env.CAST_TEST) { await run(`document.querySelector('.cam .go').click()`); await sleep(6000); const front = adb('shell dumpsys activity activities').split('\n').find(l => /ResumedActivity/.test(l)) || ''; is('a camera opens outside the app', /youtube|chrome|resolver/i.test(front), front.trim()); }
  if (rid) { // last, because the browser that opens here keeps the emulator busy and in front of the app
    await run(`[...document.querySelectorAll('.way button')].find(b => b.textContent === 'YouTube app').click()`); // as on a phone that sends YouTube links to the browser
    adb('shell pm set-app-links-allowed --user 0 --package com.google.android.youtube false');
    const tap = async () => { adb('logcat -c'); await run(`document.querySelector('.cam .go').click()`); await sleep(5000); return adb('logcat -d').split('\n').filter(l => /START u0.*VIEW.*youtube\.com/.test(l)).map(l => l.slice(0, 520)); };
    const mine = l => l.includes('from uid ' + uid), uid = /uid:(\d+)/.exec(adb(`shell pm list packages -U ${APP}`))[1];
    let sent = await tap(); shot('8-youtube'); is('the camera opens in the YouTube app', sent.some(mine) && sent.filter(mine).every(l => /cmp=com\.google\.android\.youtube\//.test(l)), sent.filter(mine).join(' || '));
    for (const l of sent.filter(l => !mine(l))) { const u = /from uid (\d+)/.exec(l)?.[1]; console.log('then', u && adb('shell pm list packages --uid ' + u).trim(), l); } // what YouTube itself does next
    console.log('YouTube on this emulator:', /versionName=\S+/.exec(adb('shell dumpsys package com.google.android.youtube'))?.[0]);
    adb('shell am force-stop com.google.android.youtube'); adb('shell pm disable-user --user 0 com.google.android.youtube'); adb(`shell am force-stop ${APP}`); await open(); await until(`typeof tv === 'object' && tv.ready`, 20);
    sent = await tap(); is('without the YouTube app it opens in the browser', sent.length > 0 && !/cmp=com\.google\.android\.youtube\//.test(sent.join()), sent.join(' || ')); adb('shell pm enable com.google.android.youtube');
    adb('shell am force-stop com.android.chrome'); adb(`shell am force-stop ${APP}`); await open(); is('the choice is remembered', await until(`typeof tv === 'object' && tv.ready`, 20) && await run('return !direct()')); }
  adb('shell cmd connectivity airplane-mode enable'); adb(`shell am force-stop ${APP}`); await sleep(2000); await open(); is('works without a connection', await until(`document.querySelectorAll('.cam').length > 5`, 40)); adb('shell cmd connectivity airplane-mode disable');

  console.log(adb('logcat -d').split('\n').filter(l => /AndroidRuntime.*(FATAL|Exception|at io)|Capacitor\/Console.*(Error|Uncaught)/.test(l)).slice(0, 12).join('\n'));
  is('no crash', !new RegExp('FATAL EXCEPTION[\\s\\S]{0,300}' + APP).test(adb('logcat -d')));
  console.log(bad ? bad + ' failed' : 'all passed'); process.exit(bad ? 1 : 0);
})().catch(e => {
  console.error(e);
  // why the app is gone: a crash, or Android stopping it
  try { console.log(adb('logcat -d -b main,system,crash').split('\n').filter(l => /AndroidRuntime|FATAL|ANR in|ActivityManager.*(Killing|Force stopping|has died)|F DEBUG/.test(l) && !/VM exiting/.test(l)).slice(-60).join('\n')); } catch (x) { /* no emulator left */ }
  try { shot('error'); } catch (x) { /* no emulator left */ } process.exit(1); });
