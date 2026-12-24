// Drives the installed debug app through the WebView's debug port and checks what only a phone can show.
const {execSync} = require('child_process'), fs = require('fs'), path = require('path');
const APP = 'io.github.zonnestralen.dansrooster', OUT = path.join(__dirname, '..', 'results'); fs.mkdirSync(OUT, {recursive:true});
const adb = c => execSync('adb ' + c, {encoding:'utf8', maxBuffer:5e7}), sleep = ms => new Promise(r => setTimeout(r, ms));
const shot = n => fs.writeFileSync(path.join(OUT, n + '.png'), execSync('adb exec-out screencap -p', {maxBuffer:5e7}));
let bad = 0; const is = (what, ok, more = '') => { if (!ok) bad++; console.log(ok ? 'ok  ' : 'FAIL', what, more); };
(async () => {
  adb('root'); await sleep(3000); adb('wait-for-device');
  adb('install -r ' + path.join(__dirname, '..', 'android/app/build/outputs/apk/debug/app-debug.apk'));
  for (const p of ['POST_NOTIFICATIONS', 'READ_CALENDAR', 'WRITE_CALENDAR']) adb(`shell pm grant ${APP} android.permission.${p}`);
  adb('shell settings put global hide_error_dialogs 1');
  // The emulator has no account, so give it a calendar of its own.
  adb(`shell "content insert --uri 'content://com.android.calendar/calendars?caller_is_syncadapter=true&account_name=test&account_type=LOCAL' --bind account_name:s:test --bind account_type:s:LOCAL --bind name:s:test --bind calendar_displayName:s:Test --bind calendar_access_level:i:700 --bind visible:i:1 --bind sync_events:i:1 --bind ownerAccount:s:test"`);
  let ws, id = 0; const wait = new Map();
  adb(`shell am start -W -n ${APP}/.MainActivity`); await sleep(6000);
  adb(`forward tcp:9333 localabstract:webview_devtools_remote_${adb('shell pidof ' + APP).trim()}`);
  const page = (await (await fetch('http://127.0.0.1:9333/json')).json()).find(p => p.type === 'page'); ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise(r => ws.onopen = r); ws.onmessage = e => { const m = JSON.parse(e.data); wait.get(m.id)?.(m.result); };
  const run = async js => { const r = await new Promise(ok => { wait.set(++id, ok); ws.send(JSON.stringify({id, method:'Runtime.evaluate', params:{expression:`(async()=>{${js}})()`, awaitPromise:true, returnByValue:true, userGesture:true}})); }); if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text); return r.result.value; };
  const until = async (js, s = 60) => { for (let i = 0; i < s; i++) { if (await run('return !!(' + js + ')')) return true; await sleep(1000); } return false; };
  const events = () => (adb(`shell content query --uri content://com.android.calendar/events --projection title:dtstart:deleted`).match(/^Row.*deleted=0/gm) || []);

  is('live timetable on the phone', await until('D.lessons.length && !busy'), await run('return D.lessons.length + " lessons and parties, breaks " + JSON.stringify(D.breaks) + " " + failed')); shot('1-week');
  const pick = await run(`const l = D.lessons.find(l => l.kind === 'lesson' && ahead(l).length > 1); await star(l.id); await openLesson(l.id); return {id:l.id, title:l.title, n:ahead(l).length, text:shown.text}`); await sleep(1500);
  is('description', pick.text.length > 60 && !pick.text.startsWith('The description'), pick.title); shot('2-lesson');
  await run(`await calendar(document.querySelector('[data-cal]'))`); is('calendar filled', events().length === pick.n, events().length + ' of ' + pick.n + ': ' + await run('return shown.note')); shot('3-calendar');
  await run(`await calendar(document.querySelector('[data-cal]'))`); is('calendar emptied again', events().length === 0, await run('return shown.note'));
  adb('shell input keyevent 4'); await sleep(1500); is('back closes the lesson', await run(`return !document.querySelector('dialog[open]')`));
  await run(`goTab('mine')`); await sleep(600); shot('4-mine'); adb('shell input keyevent 4'); await sleep(1200); is('back returns to the timetable', await run(`return tab === 'week'`));
  const month1 = await run(`F.styles = Object.keys(STYLES); goTab('cal'); F.all = true; month = D.lessons.find(l => l.kind === 'lesson' && l.dates.length > 1).dates[0].slice(0, 7); day = ''; draw(); return {dots:document.querySelectorAll('.month i').length, styles:new Set(D.lessons.filter(l => l.style).map(l => l.style)).size}`);
  is('calendar shows lessons of several styles', month1.dots > 10 && month1.styles > 4, JSON.stringify(month1)); await sleep(600); shot('5-calendar');
  const brk = await run(`if (!D.breaks.length) return null; month = D.breaks[0][0].slice(0, 7); day = ''; draw(); return {off:document.querySelectorAll('.day.off').length, busy:[...document.querySelectorAll('.day.off i:not(.dia)')].length}`);
  is('no lessons in the break', !brk || brk.off > 0 && brk.busy === 0, JSON.stringify(brk)); await sleep(600); shot('6-break');
  await run(`goTab('week')`); await sleep(800); shot('7-all-styles');
  await run(`goTab('party')`); await sleep(600); shot('8-parties');
  const alarms = adb('shell dumpsys alarm'); is('check and reminder planned', alarms.includes(APP + '.CHECK') && alarms.includes(APP + '.REMIND'));
  await run('await N.testReminder()'); await sleep(1500); is('reminder shows', adb('shell dumpsys notification --noredact').includes(pick.title)); adb('shell cmd statusbar expand-notifications'); await sleep(1500); shot('9-reminder'); adb('shell cmd statusbar collapse'); await sleep(800);

  // The background check with the app closed: pretend the starred lesson used to be in another room.
  await run(`localStorage.done = 1`); adb(`shell am force-stop ${APP}`); ws.onmessage = null; ws.close();
  const prefs = `/data/data/${APP}/shared_prefs/dansrooster.xml`, xml = adb(`shell cat ${prefs}`), at = xml.indexOf(`&quot;id&quot;:&quot;${pick.id}&quot;`);
  const from = xml.indexOf('&quot;room&quot;:&quot;', at), changed = xml.slice(0, from) + '&quot;room&quot;:&quot;Old room ' + xml.slice(from + '&quot;room&quot;:&quot;'.length);
  fs.writeFileSync('/tmp/prefs.xml', changed); adb('push /tmp/prefs.xml /data/local/tmp/prefs.xml'); adb(`shell "cat /data/local/tmp/prefs.xml > ${prefs}"`);
  adb(`shell am broadcast --include-stopped-packages -a ${APP}.CHECK -n ${APP}/.Alerts`);
  let told = false; for (let i = 0; i < 30 && !told; i++) { await sleep(1000); told = adb('shell dumpsys notification --noredact').includes(pick.title + ' changed'); }
  is('a changed room is noticed in the background', told); adb('shell cmd statusbar expand-notifications'); await sleep(1500); shot('91-changed'); adb('shell cmd statusbar collapse');
  console.log(adb('logcat -d').split('\n').filter(l => /AndroidRuntime.*(FATAL|Exception|at io)|Capacitor\/Console.*(Error|Uncaught)/.test(l)).slice(0, 12).join('\n'));
  is('no crash', !new RegExp('FATAL EXCEPTION[\\s\\S]{0,300}' + APP).test(adb('logcat -d')));
  console.log(bad ? bad + ' failed' : 'all passed'); process.exit(bad ? 1 : 0);
})().catch(e => { console.error(e); try { shot('error'); } catch (x) { /* no emulator left */ } process.exit(1); });
