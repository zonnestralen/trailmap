// Drives the installed debug app through the WebView's debug port and checks what only a phone can show.
const {execSync} = require('child_process'), fs = require('fs'), path = require('path');
const APP = 'io.github.zonnestralen.weerjaren', OUT = path.join(__dirname, '..', 'results'); fs.mkdirSync(OUT, {recursive:true});
const adb = c => execSync('adb ' + c, {encoding:'utf8', maxBuffer:5e7}), sleep = ms => new Promise(r => setTimeout(r, ms));
const shot = n => fs.writeFileSync(path.join(OUT, n + '.png'), execSync('adb exec-out screencap -p', {maxBuffer:5e7}));
let bad = 0; const is = (what, ok, more = '') => { if (!ok) bad++; console.log(ok ? 'ok  ' : 'FAIL', what, more); };
(async () => {
  adb('install -r ' + path.join(__dirname, '..', 'android/app/build/outputs/apk/debug/app-debug.apk')); adb(`shell pm grant ${APP} android.permission.POST_NOTIFICATIONS`);
  // The emulator's own launcher can hang while it starts; its "isn't responding" message would take the back key.
  adb('shell settings put global hide_error_dialogs 1');
  const clear = async () => { for (let i = 0; i < 10 && /mCurrentFocus.*(Not Responding|Error)/i.test(adb('shell dumpsys window')); i++) { console.log('closing a message of the emulator'); adb('shell am force-stop com.google.android.apps.nexuslauncher'); await sleep(1500); } };
  let ws, id = 0; const wait = new Map();
  const start = async () => {
    ws?.close();
    adb(`shell am start -W -n ${APP}/.MainActivity`); await sleep(6000);
    await clear();
    adb(`forward tcp:9333 localabstract:webview_devtools_remote_${adb('shell pidof ' + APP).trim()}`);
    const page = (await (await fetch('http://127.0.0.1:9333/json')).json()).find(p => p.type === 'page'); ws = new WebSocket(page.webSocketDebuggerUrl);
    await new Promise(r => ws.onopen = r); ws.onclose = () => { console.log('FAIL the app or the emulator stopped'); process.exit(1); }; ws.onmessage = e => { const m = JSON.parse(e.data); wait.get(m.id)?.(m.result); };
  };
  await start();
  const cdp = (method, params) => new Promise(ok => { wait.set(++id, ok); ws.send(JSON.stringify({id, method, params})); });
  const run = async js => { const r = await cdp('Runtime.evaluate', {expression:`(async()=>{${js}})()`, awaitPromise:true, returnByValue:true, userGesture:true}); if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text); return r.result.value; };
  const until = async (js, s = 60) => { for (let i = 0; i < s; i++) { if (await run('return !!(' + js + ')')) return true; await sleep(1000); } return false; };

  is('live KNMI answer through the phone', await until(`store.get('got344', 0) && !data().busy`), await run(`return $('age').textContent + ' failed: ' + data().failed`));
  is('newest day at most 5 days back', await run(`return today() - Y.lastDay(data().st) <= 5`));
  console.log('forecast days:', await run(`return Object.keys(data().fc).length`)); shot('0-start'); console.log('stories:', await run(`return Moments.stories(data().st, data().fc, today()).map(o => o.id + ' ' + o.score.toFixed(2)).join(', ')`));
  await run(`showTab('compare', true)`); await sleep(700); shot('1-compare');
  await run(`$('other').value = '260'; $('other').dispatchEvent(new Event('change'))`);
  is('De Bilt with its whole history', await until(`data(260).st.days > 45000 && !data(260).busy`, 120), await run(`return data(260).st.days + ' days, saved: ' + (localStorage['w.d260'] || '').length`));
  shot('2-two-places');
  for (const [i, t] of ['calendar', 'day', 'count', 'long'].entries()) { await run(`showTab('${t}', true)`); await sleep(700); console.log(t, 'draws in', await run(`const a = performance.now(); draw(); document.body.offsetHeight; return Math.round(performance.now() - a) + ' ms'`)); shot(`${i + 3}-${t}`); }
  // Back, with real taps on a freshly started app.
  const tap = async sel => { const [x, y] = await run(`const r = document.querySelector('${sel}').getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2]`); await cdp('Input.dispatchTouchEvent', {type:'touchStart', touchPoints:[{x, y}]}); await cdp('Input.dispatchTouchEvent', {type:'touchEnd', touchPoints:[]}); await sleep(900); };
  const back = async () => { await clear(); adb('shell input keyevent 4'); await sleep(1200); return run(`return tab + (document.querySelector('dialog[open]') ? ' with a dialog' : '')`); };
  const front = () => /ResumedActivity.*weerjaren/.test(adb('shell dumpsys activity activities')), at = [];
  ws.onclose = null; adb(`shell am force-stop ${APP}`); await sleep(1000); await start();
  for (let i = 0; i < 3; i++) {
    await tap('[data-tab=count]'); await tap('[data-tab=long]'); at.push(await run(`return tab`)); await tap('#gear'); at.push(await run(`return $('setDlg').open`)); at.push(await back()); at.push(await back());
  }
  is('back closes the settings, then returns to the start screen, three times', at.join() === Array(3).fill('long,true,long,home').join() && front(), at.join());
  await clear(); adb('shell input keyevent 4'); await sleep(1500); is('back on the start screen leaves the app', !front()); adb(`shell am start -W -n ${APP}/.MainActivity`); await sleep(1500);
  adb(`shell am start -n ${APP}/.MainActivity --es open summary`); await sleep(2500); shot('9-summary');
  is('the monthly message opens the summary', await run(`return $('sumDlg').open && !$('sumShare').disabled`)); is('back closes it', await back() === 'home');
  // A newer build, pretended by answering for GitHub.
  await cdp('Page.enable', {}); const fake = await cdp('Page.addScriptToEvaluateOnNewDocument', {source:`{ const real = window.fetch; window.fetch = (u, o) => !String(u).includes('api.github.com') ? real(u, o) : Promise.resolve(new Response(JSON.stringify(String(u).includes('matching-refs')
    ? [{ref:'refs/tags/weerjaren-2'}, {ref:'refs/tags/weerjaren-99999'}] : {body:'- First line\\n- Second line', assets:[{name:'Weerjaren.apk'}]}))); }`});
  await run(`setTimeout(() => location.reload(), 100)`); await sleep(6000);
  is('update pop-up with what is new', await run(`const d = document.querySelector('.up-dlg'); return d.open && d.querySelectorAll('li').length === 2 && d.textContent.includes('Weerjaren build 99999 is ready')`)); shot('90-update');
  await back(); is('back closes it and the bar stays', await run(`return !document.querySelector('.up-dlg').open && !document.querySelector('.up-bar').hidden`) && front()); shot('91-update-bar');
  await tap('.up-bar'); await sleep(4000); is('the bar opens the download outside the app', !front()); adb(`shell am start -W -n ${APP}/.MainActivity`); await sleep(1500);
  await cdp('Page.removeScriptToEvaluateOnNewDocument', fake); await run(`localStorage.removeItem('upd'); setTimeout(() => location.reload(), 100)`); await sleep(6000);
  adb('shell svc wifi disable'); adb('shell svc data disable'); await sleep(3000);
  is('no connection is said', await run(`store.set('got344', 0); store.set('fgot344', 0); await update(344); return !!data().failed && $('msg').textContent.includes('last saved')`));
  adb('shell svc wifi enable'); adb('shell svc data enable');
  is('gets the figures by itself once connected again', await until(`store.get('got344', 0) && !data().failed && !data().busy`, 90));
  await run(`S.alert.on = true; save(); await sendRecords()`);
  is('morning check is planned', adb('shell dumpsys alarm').includes(APP + '.CHECK'));
  let text = ''; try { text = await run(`return (await N.testAlert()).text`); } catch (e) { text = e.message; }
  if (/answered 429/.test(text)) console.log('forecast limit of this shared address, notification not checked'); else { await sleep(1500); is('notification', /^Sent/.test(text) && adb('shell dumpsys notification').includes('pkg=' + APP), text); adb('shell cmd statusbar expand-notifications'); await sleep(1500); shot('7-notification'); adb('shell cmd statusbar collapse'); await sleep(800); }
  await run(`showTab('compare'); await share({title:'Test', sub:'Shared from the emulator', svg:$('chart').querySelector('svg'), keys:$('key').items})`); await sleep(3500); shot('8-share');
  is('Android share sheet', /chooser|ResolverActivity/i.test(adb('shell dumpsys activity activities')), await run(`return $('msg').textContent`));
  // The 3rd of January, on the phone's own clock: the message about December.
  await run(`S.alert.monthly = true; save(); await sendRecords()`); await sleep(500); ws.onclose = null;
  adb('root'); await sleep(4000); adb('wait-for-device'); adb('shell settings put global auto_time 0'); adb('shell date 010312002027.00'); adb(`shell am broadcast -n ${APP}/.Alerts -a ${APP}.CHECK`); await sleep(4000);
  is('message on the 3rd: the summary is ready', /Your December summary is ready/.test(adb('shell dumpsys notification --noredact')));
  console.log(adb('logcat -d').split('\n').filter(l => /AndroidRuntime.*FATAL|Capacitor\/Console.*(Error|Uncaught)/.test(l)).slice(0, 10).join('\n'));
  console.log(adb('logcat -d').split('\n').filter(l => /Capacitor\/Console.*(KNMI|forecast):/.test(l)).join('\n'));
  is('the app never hung', !adb('logcat -d').includes('ANR in ' + APP));
  console.log(bad ? bad + ' failed' : 'all passed'); process.exit(bad ? 1 : 0);
})().catch(e => { console.error(e); try { shot('error'); } catch (x) { /* no emulator left */ } process.exit(1); });
