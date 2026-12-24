// Runs Vandaag next to the five apps with a tile and checks what only a phone can show.
const {execSync} = require('child_process'), fs = require('fs'), os = require('os'), path = require('path');
const NS = 'io.github.zonnestralen.', APP = NS + 'vandaag', DIR = path.join(__dirname, '..'), OUT = path.join(DIR, 'results'); fs.mkdirSync(OUT, {recursive:true});
const adb = c => execSync('adb ' + c, {encoding:'utf8', maxBuffer:5e7}), sleep = ms => new Promise(r => setTimeout(r, ms));
const shot = n => fs.writeFileSync(path.join(OUT, n + '.png'), execSync('adb exec-out screencap -p', {maxBuffer:5e7}));
let bad = 0; const is = (what, ok, more = '') => { if (!ok) bad++; console.log(ok ? 'ok  ' : 'FAIL', what, more); };
const xml = s => s.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;');

/** Taps a button of Android itself, such as "Update" in the installer's question. */
async function tap(re, seconds = 40, label = false) { // label: the words themselves can't be clicked, the row around them can
  for (let i = 0; i < seconds; i += 2) {
    try {
      adb('shell uiautomator dump /sdcard/ui.xml'); const ui = adb('shell cat /sdcard/ui.xml');
      for (const n of ui.match(/<node [^>]*>/g) || []) {
        const text = /\btext="([^"]*)"/.exec(n)[1], b = /bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/.exec(n);
        if (re.test(text) && (label || /clickable="true"/.test(n)) && !n.includes(APP)) { adb(`shell input tap ${(+b[1] + +b[3]) >> 1} ${(+b[2] + +b[4]) >> 1}`); return text; }
      }
    } catch (e) { /* the screen was moving */ }
    await sleep(2000);
  }
  return '';
}

(async () => {
  for (let i = 0; ; i++) { // just after starting, the emulator can be offline for a moment
    try { adb('wait-for-device'); adb('root'); await sleep(3000); adb('wait-for-device'); if (adb('shell id -u').trim() === '0') break; } catch (e) { if (i > 8) throw e; }
    if (i > 8) throw new Error('no root on the emulator'); await sleep(3000);
  }
  adb('shell settings put global hide_error_dialogs 1');
  // Some emulator starts have Wi-Fi without internet; reconnect until Android calls a network VALIDATED.
  const linked = () => /NetworkAgentInfo.*VALIDATED/.test(adb('shell dumpsys connectivity').replace(/NOT_VALIDATED/g, '')); let online = false;
  for (let i = 0; i < 6 && !online; i++) {
    if (i) { adb('shell cmd connectivity airplane-mode enable'); await sleep(3000); adb('shell cmd connectivity airplane-mode disable'); }
    for (let s = 0; s < 30 && !online; s++) { online = linked(); if (!online) await sleep(1000); }
  }
  is('emulator is online', online); if (!online) throw new Error('the emulator has no internet, so nothing was tested');

  let ws, id = 0; const wait = new Map();
  const connect = async (pkg = APP) => {
    ws?.close(); await sleep(5000); adb(`forward tcp:9333 localabstract:webview_devtools_remote_${adb('shell pidof ' + pkg).trim()}`);
    const page = (await (await fetch('http://127.0.0.1:9333/json')).json()).find(p => p.type === 'page'); ws = new WebSocket(page.webSocketDebuggerUrl);
    await new Promise(r => ws.onopen = r); ws.onmessage = e => { const m = JSON.parse(e.data); wait.get(m.id)?.(m.result); };
  };
  const run = async js => { const r = await new Promise(ok => { wait.set(++id, ok); ws.send(JSON.stringify({id, method:'Runtime.evaluate', params:{expression:`(async()=>{${js}})()`, awaitPromise:true, returnByValue:true, userGesture:true}})); }); if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text); return r.result.value; };
  const until = async (js, s = 60) => { for (let i = 0; i < s; i++) { if (await run('return !!(' + js + ')')) return true; await sleep(1000); } return false; };

  // ---------- an app without a tile, updated for real by Vandaag ----------
  const old = path.join(os.tmpdir(), 'old.apk'), r = await fetch('https://github.com/zonnestralen/trailmap/releases/download/dansrooster-4/Dansrooster.apk'); fs.writeFileSync(old, Buffer.from(await r.arrayBuffer()));
  adb('install ' + old); adb(`install ${DIR}/signed/Vandaag.apk`);
  adb(`shell am start -W -n ${APP}/.MainActivity`); await connect();
  is('knows the old build and the newest', await until(`newer(app('dansrooster')) && app('dansrooster').build === 4`), await run(`return JSON.stringify(app('dansrooster'))`));
  is('asks to update it for its tile', await until(`document.querySelector('[data-id=dansrooster]').textContent.includes('Update Dansrooster')`)); shot('1-first');
  await run(`window.seen = []; N.addListener('install', e => seen.push(e.state)); $('upd').click()`); await sleep(1200); shot('2-updates');
  // the switch of Android itself; it closes Vandaag, which then comes back on the same screen
  await run(`$('allowGo').click()`); is('the setting opens', !!(await tap(/^allow from this source$/i, 30, true))); await sleep(2500); shot('21-setting');
  adb('shell input keyevent BACK'); await sleep(2000); adb(`shell am start -W -n ${APP}/.MainActivity`); await connect();
  is('back on the updates, now allowed', await until(`$('updates').open && may && !$('all').disabled`, 20), await run(`return JSON.stringify([$('updates').open, may])`));
  const newest = await run(`return app('dansrooster').newest`);
  await run(`$('all').click()`); const button = await tap(/^(update|install)$/i); is('Android asks once', !!button, button); shot('3-asked');
  is('the update is installed', await until(`jobs.dansrooster?.state === 'done' && app('dansrooster').build === ${newest}`, 90), await run(`return JSON.stringify([jobs, seen.join(' '), app('dansrooster')])`)); shot('4-updated');
  await run(`seen.length = 0; jobs = {}; await install([app('dansrooster')])`);
  is('the next time without a question', await until(`jobs.dansrooster?.state === 'done'`, 90) && !(await run(`return seen.includes('ask')`)), await run(`return seen.filter((x, i) => x !== seen[i - 1]).join(' ')`));
  await run(`await N.install({id:'dansrooster', build:99999})`); is('a build that is not there says so', await until(`jobs.dansrooster?.state === 'failed'`, 30), await run('return jobs.dansrooster?.message')); await run('jobs = {}');

  // ---------- the five tiles ----------
  const now = Date.now(), prefs = {
    spits: {spits:`<string name="config">{}</string><int name="travel" value="3480"/><int name="delay" value="720"/><int name="usual" value="3300"/><long name="at" value="${now + 9e4}"/><boolean name="toWork" value="${+adb('shell date +%H') < 12}"/><string name="toName">Rotterdam</string><string name="via">A13 · A4</string><string name="alt">N44</string><int name="altGain" value="300"/>`},
    klimaat: {klimaat:`<string name="sensors">${xml(JSON.stringify([{id:'a', name:'GYM', glass:'old'}, {id:'b', name:'slaapkamer', glass:'old'}, {id:'c', name:'tuin', outdoor:true}]))}</string><string name="last">${xml(JSON.stringify({a:{t:now, temp:17, hum:48, bat:90}, b:{t:now, temp:18, hum:68, bat:90}, c:{t:now, temp:1, hum:90, bat:90}}))}</string>`},
    charge: {charge:`<string name="entry">${xml(JSON.stringify({pct:46, at:now}))}</string>`},
  };
  for (const a of ['spits', 'luchtig', 'klimaat', 'dansrooster', 'charge']) {
    adb(`install -r ${DIR}/signed/${a}.apk`);
    const home = `/data/data/${NS + a}`, user = adb(`shell stat -c %U ${home}`).trim();
    for (const [file, body] of Object.entries(prefs[a] || {})) {
      fs.writeFileSync('/tmp/p.xml', `<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>${body}</map>`); adb('push /tmp/p.xml /data/local/tmp/p.xml');
      adb(`shell "mkdir -p ${home}/shared_prefs && cat /data/local/tmp/p.xml > ${home}/shared_prefs/${file}.xml && chown -R ${user}:${user} ${home}/shared_prefs && restorecon -R ${home}/shared_prefs"`);
    }
  }
  adb(`shell am force-stop ${APP}`); adb(`shell am start -W -n ${APP}/.MainActivity`); await connect(); await until('!busy.size', 60);
  const all = JSON.parse(await run('return JSON.stringify(tiles)')); console.log(JSON.stringify(all, null, 1));
  is('traffic', all.spits?.tile?.value === '58 min' && all.spits.tile.level === 'warn'); is('condensation', all.klimaat?.tile?.rows?.length === 2 && all.klimaat.tile.rows[0].name === 'slaapkamer');
  is('dancing answers', !!all.dansrooster?.tile, all.dansrooster?.error); is('rain answers', !!all.luchtig?.tile || /answered 429/.test(all.luchtig?.error), all.luchtig?.error); is('charging answers', !!all.charge?.tile, all.charge?.error);
  shot('5-tiles'); await run('scrollTo(0, 9e5)'); await sleep(800); shot('6-apps'); await run('scrollTo(0, 0)');
  await run(`N.open({id:'dansrooster'})`); await sleep(9000); shot('7-opened'); is('a tap opens the app', adb('shell dumpsys activity activities').match(/topResumedActivity.*/)?.[0].includes('dansrooster'));
  await connect(NS + 'dansrooster'); await until('D.lessons.length && !busy'); await run(`await star(D.lessons.find(l => l.kind === 'lesson').id)`); // star a lesson in the app itself
  adb(`shell am start -W -n ${APP}/.MainActivity`); await connect(); await run('await refresh()');
  is('the starred lesson is on its tile', /^\d\d:\d\d$/.test(await run('return tiles.dansrooster.tile.value')), await run('return JSON.stringify(tiles.dansrooster)')); shot('71-lesson');
  const other = adb(`shell content call --uri content://${NS}spits.tile --method tile 2>&1 || true`); is('another app gets no tile', /SecurityException|same signature/.test(other) && !/58 min/.test(other), other.slice(0, 160));

  // ---------- the widget ----------
  adb(`shell am start -W -n ${APP}/.MainActivity`); await sleep(1500); await run(`$('gear').click(); await N.pin()`); await sleep(2500); shot('8-pin');
  is('Android offers the widget', !!(await tap(/^add( to home screen| automatically)?$/i, 20))); await sleep(3000); adb('shell input keyevent HOME'); await sleep(12000); shot('9-widget');
  is('the widget shows the tiles', (() => { adb('shell uiautomator dump /sdcard/ui.xml'); return adb('shell cat /sdcard/ui.xml').includes('+12 min delay'); })());

  adb(`shell cmd uimode night yes`); adb(`shell am start -W -n ${APP}/.MainActivity`); await sleep(3000); await run(`document.querySelector('dialog[open]')?.close()`); await sleep(1000); shot('91-dark');
  console.log(adb('logcat -d').split('\n').filter(l => /AndroidRuntime.*(FATAL|Exception|at io)|Capacitor\/Console.*(Error|Uncaught)/.test(l)).slice(0, 20).join('\n'));
  is('no crash', !/FATAL EXCEPTION[\s\S]{0,300}io\.github\.zonnestralen/.test(adb('logcat -d')));
  console.log(bad ? bad + ' failed' : 'all passed'); process.exit(bad ? 1 : 0);
})().catch(e => { console.error(e); try { shot('error'); } catch (x) { /* no emulator left */ } process.exit(1); });
