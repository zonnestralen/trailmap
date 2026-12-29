// Drives the installed debug app through the WebView's debug port and checks what only a phone can show.
const {execSync} = require('child_process'), fs = require('fs'), path = require('path');
const APP = 'io.github.zonnestralen.parkeren', OUT = path.join(__dirname, '..', 'results'); fs.mkdirSync(OUT, {recursive:true});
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


  const place = (la, lo) => { for (let i = 0; i < 3; i++) adb(`emu geo fix ${lo} ${la}`); };
  const hero = () => run(`return $('place').textContent + ' | ' + $('town').textContent + ' | ' + $('hero').innerText.replace(/\\n+/g, ' / ')`);
  adb(`install -r ${path.join(__dirname, '..', 'android/app/build/outputs/apk/debug/app-debug.apk')}`);

  // Without permission the app must still work by tapping the map.
  await open(); is('prices are read', await until('D', 30), await run(`return D && D.areas.length + ' areas of ' + D.made`));
  await sleep(3000); shot('1-permission'); is('Android asks for the location', /GrantPermissionsActivity|permissioncontroller/.test(adb('shell dumpsys activity activities').split('\n').find(l => /ResumedActivity/.test(l)) || ''));
  back(); await sleep(1500); adb(`shell am force-stop ${APP}`);
  for (const p of ['ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION']) adb(`shell pm grant ${APP} android.permission.${p}`);

  place(52.1475, 4.4925); await open(); let there = false; for (let i = 0; i < 12 && !there; i++) { place(52.1475, 4.4925 + i * 1e-5); there = await until('me', 5); }
  is('location found', there, await run('return JSON.stringify(me)'));
  is('in Leiden, zone B1', await until(`shownArea?.id === 'ZONE_B1_3'`, 20), await hero()); is('street name from PDOK', await until(`addr.town === 'Leiden' && addr.street`, 30), await hero());
  is('map tiles', await until(`document.querySelectorAll('.leaflet-tile-loaded').length > 5`, 30)); await sleep(1500); shot('2-leiden');
  is('zones drawn', await run(`return shapes.getLayers().length > 1`));

  for (let i = 0; i < 12; i++) { place(52.0745, 4.3110 + i * 1e-5); if (await until(`me.la < 52.1`, 5)) break; }
  is('moved to Den Haag', await until(`shownArea?.id === 'T01I'`, 15), await hero()); await until(`addr.town === 'Den Haag'`, 20); await sleep(2500); shot('3-den-haag');
  is('cheaper places', await run(`return document.querySelectorAll('.opt').length > 0`), await run(`return $('near').innerText.replace(/\\n+/g, ' / ')`));
  await run(`document.querySelector('.opt').click()`); await sleep(2500); is('tapping one shows it', await run('return !!sel'), await hero()); shot('4-cheaper');
  is('Q-Park answers the phone itself', await until(`D.spots.some(g => g.live?.parts?.length)`, 40), await run(`const g = D.spots.find(g => g.live); return g && g.n + ' ' + C.garage(D, g, now()).hour`));
  back(); await sleep(1500); is('back returns to your place', await run(`return !sel && shownArea?.id === 'T01I'`));

  // A real tap in the middle of the map, a bit beside the blue dot
  const at = await run(`const r = $('map').getBoundingClientRect(), k = devicePixelRatio; return [(r.left + r.width * .25) * k, (r.top + r.height * .6) * k, screen.height * k, innerHeight * k]`);
  adb(`shell input tap ${Math.round(at[0])} ${Math.round(at[1] + Math.min(140, at[2] - at[3]))}`); await sleep(2500); is('a finger on the map chooses a place', await run('return !!sel'), await hero()); shot('5-tapped'); back(); await sleep(1200);
  // The large map: opened, a pin by holding a finger still, the route, and back in two steps
  await run(`$('grow').click()`); await sleep(1500); is('the map fills the screen', await run(`const r = $('mapBox').getBoundingClientRect(); return big && Math.abs(r.width - innerWidth) < 2 && r.height > innerHeight * .6`), await run(`const r = $('mapBox').getBoundingClientRect(); return [r.width, r.height, innerWidth, innerHeight].join()`));
  const hold = await run(`const r = $('map').getBoundingClientRect(), k = devicePixelRatio; return [(r.left + r.width * .3) * k, (r.top + r.height * .4) * k, screen.height * k, innerHeight * k]`), hx = Math.round(hold[0]), hy = Math.round(hold[1] + Math.min(140, hold[2] - hold[3]));
  adb(`shell input swipe ${hx} ${hy} ${hx} ${hy} 1200`); await sleep(2500); is('holding a finger still drops a pin', await run(`return big && !!sel && !!document.querySelector('.pick')`), await hero()); shot('51-large');
  is('a route button', await run(`return [...document.querySelectorAll('.acts button')].some(b => b.textContent === 'Route in Google Maps')`));
  back(); await sleep(1200); is('back drops the pin', await run('return big && !sel')); back(); await sleep(1200); is('back makes the map small', await run('return !big && !sel'));
  await run(`const g = D.spots.find(g => g.id === '546_LAM' && g.own); pick(...g.at, g); map.setView(g.at, 16)`); await sleep(2500); is('garage', /3\.70/.test(await hero()), await hero()); shot('6-garage'); back(); await sleep(1200);

  for (let i = 0; i < 12; i++) { place(52.1575, 4.5270 + i * 1e-5); if (await until(`me.la > 52.15`, 5)) break; }
  is('Leiderdorp is not called free', await until(`addr.town === 'Leiderdorp'`, 30) && /Check the sign/.test(await hero()), await hero()); await sleep(1500); shot('7-leiderdorp');
  adb('shell cmd uimode night yes'); await sleep(3000); is('dark', await run(`return Look.isDark() && true`)); shot('8-dark'); adb('shell cmd uimode night no'); await sleep(1000);

  await run(`$('gear').click()`); await sleep(900); shot('9-settings'); await run(`$('updBtn').click()`); await sleep(5000); is('update check answers', await run(`return !upd.busy && !!$('updState').textContent`), await run(`return $('updState').textContent`)); back(); await sleep(1200); is('back closes settings', await run(`return !$('set').open`));
  // A newer build: the pop-up, and the download outside the app
  await run(`upd.newest = 99999; upd.text = '- First'; upd.popped = false; drawUpdate(); popUpdate()`); await sleep(900); is('pop-up for a newer build', await run(`return $('updDlg').open`)); shot('90-pop-up'); back(); await sleep(1200); is('back closes it, the bar stays', await run(`return !$('updDlg').open && !$('upd').hidden`));
  // The daily list, over the phone's own connection. Before the first release it does not exist yet, and the list in the app stays.
  await run(`await renew(true)`); is('fetching the newest list', await run(`return !asking && D.areas.length > 1000`), await run(`return $('dataState').textContent`));
  // The route leaves the app, for Google Maps or, without it, the browser
  await run(`pick(52.0785, 4.3150); [...document.querySelectorAll('.acts button')].find(b => b.textContent === 'Route in Google Maps').click()`); await sleep(6000);
  const front = adb('shell dumpsys activity activities').split('\n').find(l => /ResumedActivity/.test(l)) || ''; is('the route opens outside the app', /maps|chrome|resolver/i.test(front), front.trim()); shot('52-route');
  adb('shell cmd connectivity airplane-mode enable'); adb(`shell am force-stop ${APP}`); await sleep(2000); await open(); is('works without a connection', await until('D && me', 60), await hero()); shot('91-offline'); adb('shell cmd connectivity airplane-mode disable');

  console.log(adb('logcat -d').split('\n').filter(l => /AndroidRuntime.*(FATAL|Exception|at io)|Capacitor\/Console.*(Error|Uncaught)/.test(l)).slice(0, 12).join('\n'));
  is('no crash', !new RegExp('FATAL EXCEPTION[\\s\\S]{0,300}' + APP).test(adb('logcat -d')));
  console.log(bad ? bad + ' failed' : 'all passed'); process.exit(bad ? 1 : 0);
})().catch(e => {
  console.error(e);
  // why the app is gone: a crash, or Android stopping it
  try { console.log(adb('logcat -d -b main,system,crash').split('\n').filter(l => /AndroidRuntime|FATAL|ANR in|ActivityManager.*(Killing|Force stopping|has died)|F DEBUG/.test(l) && !/VM exiting/.test(l)).slice(-60).join('\n')); } catch (x) { /* no emulator left */ }
  try { shot('error'); } catch (x) { /* no emulator left */ } process.exit(1); });
