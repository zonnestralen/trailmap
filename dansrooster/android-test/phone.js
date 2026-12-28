// Drives the installed debug app through the WebView's debug port and checks what only a phone can show.
const {execSync} = require('child_process'), fs = require('fs'), path = require('path');
const APP = 'io.github.zonnestralen.dansrooster', OUT = path.join(__dirname, '..', 'results'); fs.mkdirSync(OUT, {recursive:true});
const adb = c => execSync('adb ' + c, {encoding:'utf8', maxBuffer:5e7}), sleep = ms => new Promise(r => setTimeout(r, ms));
const shot = n => fs.writeFileSync(path.join(OUT, n + '.png'), execSync('adb exec-out screencap -p', {maxBuffer:5e7}));
let bad = 0; const is = (what, ok, more = '') => { if (!ok) bad++; console.log(ok ? 'ok  ' : 'FAIL', what, more); };
(async () => {
  for (let i = 0; ; i++) try { adb('wait-for-device'); adb('root'); break; } catch (e) { if (i === 5) throw e; await sleep(4000); } // right after the start the connection can still be closed
  await sleep(3000); adb('wait-for-device');
  adb('shell settings put global hide_error_dialogs 1');
  // The emulator has no account, so give it a calendar of its own.
  adb(`shell "content insert --uri 'content://com.android.calendar/calendars?caller_is_syncadapter=true&account_name=test&account_type=LOCAL' --bind account_name:s:test --bind account_type:s:LOCAL --bind name:s:test --bind calendar_displayName:s:Test --bind calendar_access_level:i:700 --bind visible:i:1 --bind sync_events:i:1 --bind ownerAccount:s:test"`);
  let ws, id = 0; const wait = new Map();
  const connect = async () => {
    ws?.close(); await sleep(6000);
    adb(`forward tcp:9333 localabstract:webview_devtools_remote_${adb('shell pidof ' + APP).trim()}`);
    const page = (await (await fetch('http://127.0.0.1:9333/json')).json()).find(p => p.type === 'page'); ws = new WebSocket(page.webSocketDebuggerUrl);
    await new Promise(r => ws.onopen = r); ws.onmessage = e => { const m = JSON.parse(e.data); wait.get(m.id)?.(m.result); };
  };
  const open = async () => { adb(`shell am start -W -n ${APP}/.MainActivity`); await connect(); };
  const install = file => { adb('install -r ' + file); for (const p of ['POST_NOTIFICATIONS', 'READ_CALENDAR', 'WRITE_CALENDAR']) adb(`shell pm grant ${APP} android.permission.${p}`); };
  const run = async js => { const r = await new Promise(ok => { wait.set(++id, ok); ws.send(JSON.stringify({id, method:'Runtime.evaluate', params:{expression:`(async()=>{${js}})()`, awaitPromise:true, returnByValue:true, userGesture:true}})); }); if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text); return r.result.value; };
  const until = async (js, s = 60) => { for (let i = 0; i < s; i++) { if (await run('return !!(' + js + ')')) return true; await sleep(1000); } return false; };
  // The emulator's own launcher sometimes hangs, and Android's message about that then takes the back key. A message about this app stays, so that the test fails.
  const back = () => { const hung = /Application Not Responding: ([\w.]+)/.exec(adb('shell dumpsys window windows'))?.[1]; if (hung && hung !== APP) { console.log('closed the message that ' + hung + ' hangs'); adb('shell am force-stop ' + hung); } adb('shell input keyevent 4'); };
  const events = () => (adb(`shell content query --uri content://com.android.calendar/events --projection title:dtstart:deleted`).match(/^Row.*deleted=0/gm) || []);

  // Some emulator starts have Wi-Fi and mobile data without internet. Android marks a network VALIDATED once it works; until then, reconnect.
  const t0 = Date.now(), linked = () => /NetworkAgentInfo.*VALIDATED/.test(adb('shell dumpsys connectivity').replace(/NOT_VALIDATED/g, '')); let online = false;
  for (let i = 0; i < 6 && !online; i++) {
    if (i) { adb('shell cmd connectivity airplane-mode enable'); await sleep(3000); adb('shell cmd connectivity airplane-mode disable'); }
    for (let s = 0; s < 30 && !online; s++) { online = linked(); if (!online) await sleep(1000); }
  }
  is('emulator is online', online, Math.round((Date.now() - t0) / 1000) + ' s');
  if (!online) { console.log(adb('shell "ip addr; ping -c1 -W3 8.8.8.8; ping -c1 -W3 github.com; dumpsys connectivity | grep NetworkAgentInfo | cut -c1-900; true" 2>&1')); throw new Error('the emulator has no internet, so nothing was tested'); }

  // ---------- updating for real: the first release, then the newest release from the link in its pop-up, then this build ----------
  const get = async (url, name) => { const r = await fetch(url), f = path.join(require('os').tmpdir(), name); if (!r.ok) throw new Error(url + ' ' + r.status); fs.writeFileSync(f, Buffer.from(await r.arrayBuffer())); return f; };
  install(await get('https://github.com/zonnestralen/trailmap/releases/download/dansrooster-4/Dansrooster.apk', 'old.apk')); await open();
  is('first release loads', await until('D.lessons.length && !busy'));
  await run(`await star(D.lessons.find(l => l.kind === 'lesson').id)`); const mine = await run('return C.stars[0]'); await run('C.lead = 120; await saveCfg()'); await sleep(500);
  const link = await until(`document.querySelector('#updPop a')`, 15) && await run(`return document.querySelector('#updPop a').href`);
  is('first release shows its pop-up', !!link, link); shot('01-old-pop-up');
  if (link) { adb(`shell am force-stop ${APP}`); install(await get(link, 'newest.apk')); await open(); is('newest release installs over it and keeps the star', await run('return C.stars[0]') === mine && +link.match(/dansrooster-(\d+)/)[1] === await run('return BUILD'), 'build ' + await run('return BUILD')); }
  adb(`shell am force-stop ${APP}`); install(path.join(__dirname, '..', 'signed', 'Dansrooster.apk')); await open();
  is('this build installs over that and keeps the star', await run('return C.stars[0]') === mine, 'build ' + await run('return BUILD'));
  const tools = path.join(process.env.ANDROID_HOME, 'build-tools'), aapt = path.join(tools, fs.readdirSync(tools).sort((a, b) => a.localeCompare(b, 'en', {numeric:true})).pop(), 'aapt2');
  const label = /application-label:'([^']*)'/.exec(require('child_process').execFileSync(aapt, ['dump', 'badging', path.join(__dirname, '..', 'signed', 'Dansrooster.apk')], {encoding:'utf8', maxBuffer:1e8}))?.[1]; is('name under the icon', label === 'DansPlanner', label);
  is('a choice made in the old release is still there', await run('return C.lead') === 120, await run('return C.lead'));
  is('up to date', await until(`/^Up to date with build .*checked just now/.test($('updState').textContent)`, 20), await run(`return $('updState').textContent`));

  // This code again, but numbered 1, so that every release is newer.
  ws.close(); adb('uninstall ' + APP); install(path.join(__dirname, '..', 'android/app/build/outputs/apk/debug/app-debug.apk')); await open();
  const pop = `document.querySelector('dialog[open]')?.id === 'updDlg'`;
  is('pop-up at the start', await until(pop, 20), await run(`return $('updTitle').textContent + ' ' + $('updHave').textContent`)); shot('02-pop-up');
  back(); await sleep(1500); is('back closes it and the bar stays', await run(`return !(${pop}) && !$('upd').hidden`)); shot('03-bar');
  const before = await run(`return upd.tried`); adb('shell input keyevent 3'); await sleep(21000); adb(`shell am start -W -n ${APP}/.MainActivity`); await sleep(5000);
  is('checks again on return', await run(`return upd.tried`) > before);
  adb('shell cmd connectivity airplane-mode enable'); await sleep(3000);
  is('no connection is said', await run(`await checkUpdate(); return /there is no connection/.test(upd.failed)`), await run('return upd.failed'));
  adb('shell cmd connectivity airplane-mode disable'); is('checks by itself once connected', await until(`!upd.failed && !upd.busy && Date.now() - localStorage.checked < 60e3`, 60));
  await run(`$('gear').click()`); await sleep(800); shot('04-settings'); await run(`$('updBtn').click()`); await sleep(5000);
  const top = adb('shell dumpsys activity activities').split('\n').find(l => /ResumedActivity/.test(l)) || ''; is('the big button opens the download outside the app', !top.includes(APP) && await run('return upd.sent'), top.trim());
  adb(`shell am start -W -n ${APP}/.MainActivity`); await sleep(1500); await run(`$('set').close()`); await sleep(1000);

  is('live timetable on the phone', await until('D.lessons.length && !busy && !failed'), await run('return D.lessons.length + " lessons and parties, breaks " + JSON.stringify(D.breaks) + " " + failed')); shot('1-week');
  const pick = await run(`const l = D.lessons.find(l => l.kind === 'lesson' && ahead(l).length > 1); await star(l.id); await openLesson(l.id); return {id:l.id, title:l.title, n:ahead(l).length, text:shown.text}`); await sleep(1500);
  is('description', pick.text.length > 60 && !pick.text.startsWith('The description'), pick.title); shot('2-lesson');
  await run(`await calendar(document.querySelector('[data-cal]'))`); is('calendar filled', events().length === pick.n, events().length + ' of ' + pick.n + ': ' + await run('return shown.note')); shot('3-calendar');
  await run(`await calendar(document.querySelector('[data-cal]'))`); is('calendar emptied again', events().length === 0, await run('return shown.note'));
  back(); await sleep(1500); is('back closes the lesson', await run(`return !document.querySelector('dialog[open]')`));
  await run(`goTab('mine')`); await sleep(600); shot('4-mine'); back(); await sleep(1200); is('back returns to the timetable', await run(`return tab === 'week'`));
  const month1 = await run(`F.styles = Object.keys(STYLES); goTab('cal'); F.all = true; month = D.lessons.find(l => l.kind === 'lesson' && l.dates.length > 1).dates[0].slice(0, 7); day = ''; draw(); return {dots:document.querySelectorAll('.month i').length, styles:new Set(D.lessons.filter(l => l.style).map(l => l.style)).size}`);
  is('calendar shows lessons of several styles', month1.dots > 10 && month1.styles > 4, JSON.stringify(month1)); await sleep(600); shot('5-calendar');
  const brk = await run(`if (!D.breaks.length) return null; month = D.breaks[0][0].slice(0, 7); day = ''; draw(); return {off:document.querySelectorAll('.day.off').length, busy:[...document.querySelectorAll('.day.off i:not(.dia)')].length}`);
  is('no lessons in the break', !brk || brk.off > 0 && brk.busy === 0, JSON.stringify(brk)); await sleep(600); shot('6-break');
  await run(`goTab('week')`); await sleep(800); shot('7-all-styles');
  // Parties of the other organisers, read by the phone itself.
  is('parties elsewhere are read', await until(`D.sites?.every(s => s.tried) && D.events.length > 5`, 90), await run('return JSON.stringify({read:D.sites?.filter(s => !s.failed).map(s => s.key), failed:D.sites?.filter(s => s.failed).map(s => s.key + " " + s.why), parties:D.events?.map(e => e.start + " " + e.time + " " + e.title + " " + e.city)})'));
  is('most sites could be read', await run('return D.sites.filter(s => !s.failed).length >= 9'));
  // Sabaki with keys that do not exist: the real service must refuse the second one, and nothing may stay behind.
  await run(`$('gear').click()`); await sleep(500);
  const paste = key => run(`$('sabKey').value = ${JSON.stringify(key)}; $('sabSave').click()`), msg = () => run(`return $('sabMsg').textContent`);
  await paste('hello'); await sleep(800); is('a text without a key is refused', /does not look like/.test(await msg()), await msg());
  await paste('https://partner.sabaki.dance/mcp/u/sk_live_' + 'This_key_does_not_exist_123'); is('Sabaki refuses a key that does not exist', await until(`/does not accept/.test($('sabMsg').textContent)`, 60), await msg());
  await run(`$('sabMsg').scrollIntoView({block:'center'})`); await sleep(400); shot('80-sabaki');
  is('and it is not kept', await run(`const r = await N.load(); return !r.sabaki && !r.data.sites.some(s => s.key === 'sabaki') && r.data.events.length > 5`)); await run(`$('set').close()`); await sleep(600);
  await run(`goTab('party')`); await sleep(600); shot('8-parties');
  const sw = await run(`const n = () => document.querySelectorAll('#parties .item').length, a = n(); document.querySelector('[data-region=denhaag]').click(); const b = n(); const kept = C.off.join(); document.querySelector('[data-region=denhaag]').click(); return {a, b, kept, c:n()}`);
  is('a region can be switched off and on', sw.b < sw.a && sw.c === sw.a && sw.kept === 'denhaag', JSON.stringify(sw));
  const far = await run(`const e = D.events.find(e => !e.weekly && !e.cancelled); await openLesson(e.id); return {id:e.id, title:e.title}`); await sleep(900); shot('81-party');
  await run(`await calendar(document.querySelector('[data-cal]'))`); is('party in the calendar', events().length === 1 && events()[0].includes(far.title), events().join() + ' ' + await run('return shown.note'));
  const row = adb('shell content query --uri content://com.android.calendar/events --projection eventLocation:description'), place = await run(`return spot(byId(${JSON.stringify(far.id)}))`); is('with its place, also in the description', row.split(place).length === 3, place + ' | ' + row.trim().slice(0, 400)); await run(`await calendar(document.querySelector('[data-cal]'))`); is('and out of it', events().length === 0);
  back(); await sleep(1000); await run(`goTab('cal'); month = '${far.id.match(/\d{4}-\d\d/)[0]}'; day = '${far.id.match(/\d{4}-\d\d-\d\d/)[0]}'; draw()`); await sleep(500); shot('82-party-calendar'); is('party in the calendar tab', await run(`return document.querySelector('#cal .list')?.textContent.includes(${JSON.stringify(far.title)})`)); is('every party there shows its place', await run(`const p = document.querySelectorAll('#cal .item.party'); return p.length > 0 && [...p].every(x => x.querySelector('.spot')?.textContent)`));
  await run(`goTab('party')`); await sleep(500);
  const alarms = adb('shell dumpsys alarm'); is('check and reminder planned', alarms.includes(APP + '.CHECK') && alarms.includes(APP + '.REMIND'));
  await run('await N.testReminder()'); await sleep(1500); is('reminder shows', adb('shell dumpsys notification --noredact').includes(pick.title)); adb('shell cmd statusbar expand-notifications'); await sleep(1500); shot('9-reminder'); adb('shell cmd statusbar collapse'); await sleep(800);

  // The filters behind one button, and the widget: put it on the home screen the way a person does, tap it, and tap it again after Android has ended the app.
  await run(`F.styles = SALSA; F.level = 0; keep(); goTab('week')`); await sleep(500);
  is('the timetable starts high', await run(`return $('grid').getBoundingClientRect().top < innerHeight * .3`), await run(`return Math.round($('grid').getBoundingClientRect().top) + ' of ' + innerHeight`));
  await run(`$('filter').click()`); await sleep(700); shot('92-filters'); await run(`document.querySelector('#filters [data-level="1"]').click()`);
  back(); await sleep(1200); is('back closes the filters, the level is shown', await run(`return !document.querySelector('dialog[open]') && $('only').textContent === 'Beginner'`)); shot('93-filtered'); await run(`F.level = 0; keep()`);
  const drawn = adb(`shell am broadcast -n ${APP}/.WidgetShots`); is('widget drawn at every size', drawn.includes('data="drawn"'), drawn.slice(0, 1500));
  fs.writeFileSync(path.join(OUT, 'w-sizes.png'), execSync(`adb exec-out cat /data/data/${APP}/files/widget.png`, {maxBuffer:5e7}));
  const find = async (re, s = 20) => { for (let i = 0; i < s; i++) { try { adb('shell uiautomator dump /sdcard/ui.xml'); const n = adb('shell cat /sdcard/ui.xml').match(/<node [^>]*>/g).find(x => re.test(x)), b = n?.match(/bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/); if (b) return [(+b[1] + +b[3]) / 2 | 0, (+b[2] + +b[4]) / 2 | 0]; } catch (e) { /* the screen was still moving */ } await sleep(1000); } return null; };
  const press = at => adb(`shell input tap ${at[0]} ${at[1]}`), named = new RegExp(`text="${pick.title}"`);
  await run(`await N.addWidget()`); const add = await find(/text="Add to home screen"/i); shot('94-add'); is('Android offers to add the widget', !!add);
  if (add) {
    press(add); await sleep(3000); adb('shell input keyevent 3'); await sleep(2000); let at = await find(named); shot('w-home'); is('widget on the home screen shows the lesson', !!at);
    if (at) {
      press(at); await sleep(3000); is('tapping it opens that lesson', await run('return shown?.id') === pick.id); shot('95-tapped');
      adb('shell input keyevent 3'); await sleep(2000); adb(`shell am kill ${APP}`); await sleep(2000); is('Android ended the app', !adb(`shell "pidof ${APP} || true"`).trim());
      at = await find(named); press(at); await connect(); is('tapping it also starts the app at that lesson', await until(`shown?.id === '${pick.id}'`, 20)); await run(`$('lesson').close()`); await sleep(800);
      adb('shell cmd uimode night yes'); adb('shell input keyevent 3'); await sleep(3000); shot('w-night'); adb('shell cmd uimode night no');
      adb(`shell am start -W -n ${APP}/.MainActivity`); await sleep(3000); await run(`await star('${pick.id}'); const p = D.lessons.find(l => l.kind === 'party' && ahead(l).length); if (p) await star(p.id)`); await sleep(1000); adb('shell input keyevent 3'); await sleep(2500);
      is('widget follows the stars', !await find(named, 1)); shot('w-other'); adb(`shell am start -W -n ${APP}/.MainActivity`); await sleep(3000); await run(`await star('${pick.id}')`); await sleep(1000);
    }
  }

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
})().catch(e => {
  console.error(e);
  // why the app is gone: a crash, or Android stopping it
  try { console.log(adb('logcat -d -b main,system,crash').split('\n').filter(l => /AndroidRuntime|FATAL|ANR in|ActivityManager.*(Killing|Force stopping|has died)|F DEBUG/.test(l) && !/VM exiting/.test(l)).slice(-60).join('\n')); } catch (x) { /* no emulator left */ }
  try { shot('error'); } catch (x) { /* no emulator left */ } process.exit(1); });
