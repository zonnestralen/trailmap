// AI Meeting assist: Electron main process.
// Holds the API keys, runs the transcription (on this PC, or through ElevenLabs), talks to Claude (side panel, summary),
// stores meetings as JSON in the user's app-data folder and exports them to Word / Markdown.
'use strict';

const { app, BrowserWindow, ipcMain, safeStorage, dialog, shell, session, powerSaveBlocker, nativeTheme, utilityProcess } = require('electron');
const os = require('os');
const { spawn } = require('child_process');
const path = require('path');
const fs = require('fs');
const WebSocket = require('ws');
const Anthropic = require('@anthropic-ai/sdk');
const { exportDocx, exportMarkdown, exportMarkdownDocx } = require('./export');
const { MODELS, modelsReady } = require('./local-stt');

const BUILD = Number(app.getVersion().split('.')[2] || 0);
// Test hooks: point the app at local mock servers and a scratch data folder.
const STT_URL = process.env.MEETING_STT_URL || 'wss://api.elevenlabs.io/v1/speech-to-text/realtime';
const CLAUDE_URL = process.env.MEETING_CLAUDE_URL || undefined;
const MODEL_BASE = process.env.MEETING_MODEL_URL || ''; // test hook: download the speech models from here
if (process.env.MEETING_DATA_DIR) app.setPath('userData', process.env.MEETING_DATA_DIR);
if (process.env.MEETING_FAKE_AUDIO) {
  app.commandLine.appendSwitch('use-fake-device-for-media-stream');
  app.commandLine.appendSwitch('use-fake-ui-for-media-stream');
  app.commandLine.appendSwitch('use-file-for-fake-audio-capture', process.env.MEETING_FAKE_AUDIO);
}

const MODEL = 'claude-sonnet-5-6';

let win;
const dataDir = () => app.getPath('userData');
const meetingsDir = () => {
  const d = path.join(dataDir(), 'meetings');
  fs.mkdirSync(d, { recursive: true });
  return d;
};

// ---------- settings (keys encrypted with Windows' own DPAPI via safeStorage) ----------
const settingsFile = () => path.join(dataDir(), 'settings.json');
const SECRET_KEYS = ['elevenKey', 'claudeKey'];
function readSettings() {
  let s = {};
  try { s = JSON.parse(fs.readFileSync(settingsFile(), 'utf8')); } catch {}
  for (const k of SECRET_KEYS) {
    if (s[k] && s[k].enc) {
      try { s[k] = safeStorage.decryptString(Buffer.from(s[k].enc, 'base64')); } catch { s[k] = ''; }
    } else if (s[k] && s[k].plain) s[k] = s[k].plain;
    else s[k] = '';
  }
  return { language: 'auto', keepAudio: false, micId: '', autoFocus: true, myName: '', sttEngine: 'local', aiDefault: true, ...s };
}
function writeSettings(patch) {
  const cur = readSettings();
  const next = { ...cur, ...patch };
  const out = { ...next };
  for (const k of SECRET_KEYS) {
    const v = next[k] || '';
    out[k] = safeStorage.isEncryptionAvailable()
      ? { enc: safeStorage.encryptString(v).toString('base64') }
      : { plain: v };
  }
  fs.mkdirSync(dataDir(), { recursive: true });
  fs.writeFileSync(settingsFile() + '.tmp', JSON.stringify(out, null, 2));
  fs.renameSync(settingsFile() + '.tmp', settingsFile());
  return publicSettings(next);
}
// The page never sees the keys themselves, only whether they are set.
function publicSettings(s = readSettings()) {
  return {
    language: s.language, keepAudio: !!s.keepAudio, micId: s.micId || '',
    autoFocus: s.autoFocus !== false, myName: s.myName || '',
    sttEngine: s.sttEngine === 'eleven' ? 'eleven' : 'local', aiDefault: s.aiDefault !== false,
    hasElevenKey: !!s.elevenKey, hasClaudeKey: !!s.claudeKey,
    elevenHint: s.elevenKey ? '…' + s.elevenKey.slice(-4) : '',
    claudeHint: s.claudeKey ? '…' + s.claudeKey.slice(-4) : '',
  };
}

// ---------- light, dark or automatic (chosen in the page; kept here too, so the window opens in the right colour) ----------
const themeFile = () => path.join(dataDir(), 'theme.txt');
function setTheme(t) { nativeTheme.themeSource = t === 'light' || t === 'dark' ? t : 'system'; }
ipcMain.on('theme', (e, t) => {
  if (t === nativeTheme.themeSource) return;
  setTheme(t);
  try { fs.writeFileSync(themeFile(), nativeTheme.themeSource); } catch {}
});

// ---------- window ----------
function createWindow() {
  win = new BrowserWindow({
    width: 1360, height: 860, minWidth: 980, minHeight: 620,
    title: 'AI Meeting assist',
    backgroundColor: nativeTheme.shouldUseDarkColors ? '#171820' : '#eeeef0',
    autoHideMenuBar: true,
    icon: path.join(__dirname, 'build', 'icon.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false },
  });
  win.on('close', (e) => {
    if (!recording) return;
    const stay = dialog.showMessageBoxSync(win, { type: 'question', buttons: ['Keep recording', 'Close'], defaultId: 0, cancelId: 0,
      title: 'AI Meeting assist', message: 'A meeting is still being recorded.',
      detail: 'Closing stops the recording. The transcript so far is kept.' }) === 0;
    if (stay) e.preventDefault();
  });
  win.loadFile(path.join(__dirname, 'renderer', 'index.html'));
  // Links (update download, help pages) open in the normal browser.
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https:\/\//.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
}

app.whenReady().then(() => {
  // Only the microphone and the Copy button may be asked for; everything else is refused.
  session.defaultSession.setPermissionRequestHandler((wc, perm, cb) => cb(perm === 'media' || perm === 'clipboard-sanitized-write'));
  repairAudio();
  try { setTheme(fs.readFileSync(themeFile(), 'utf8').trim()); } catch {}
  createWindow();
  setTimeout(warmUp, 1500);
});
app.on('window-all-closed', () => app.quit());
app.on('will-quit', () => { try { audioEnd(); } catch {} try { if (worker) worker.kill(); } catch {} });

// While a meeting is recorded the PC must not fall asleep, and closing the window asks first.
let recording = false, awake = null;
ipcMain.on('rec:state', (e, on) => {
  recording = !!on;
  if (on && awake === null) awake = powerSaveBlocker.start('prevent-app-suspension');
  if (!on && awake !== null) { powerSaveBlocker.stop(awake); awake = null; }
});

ipcMain.handle('app:info', () => ({ build: BUILD, version: app.getVersion() }));
ipcMain.handle('settings:get', () => publicSettings());
ipcMain.handle('settings:set', (e, patch) => {
  const clean = {};
  for (const k of ['language', 'keepAudio', 'micId', 'elevenKey', 'claudeKey', 'autoFocus', 'myName', 'sttEngine', 'aiDefault']) if (k in patch) clean[k] = patch[k];
  if (typeof clean.elevenKey === 'string') clean.elevenKey = clean.elevenKey.trim();
  if (typeof clean.claudeKey === 'string') clean.claudeKey = clean.claudeKey.trim();
  return writeSettings(clean);
});
ipcMain.handle('open:external', (e, url) => { if (/^https:\/\//.test(url)) shell.openExternal(url); });

// ---------- live transcription (ElevenLabs Scribe v2 Realtime) ----------
let stt = null; // { ws, sid, open, queue, ended }
// Sound recorded while there is no connection (at the start, or during a dropout): sent once connected.
const GAP_MAX = 300; // chunks of 100 ms, so 30 s
let gap = [];
function send(ch, msg) { if (win && !win.isDestroyed()) win.webContents.send(ch, msg); }

ipcMain.handle('stt:start', async (e, { sid, language, meetingId }) => {
  sttStop();
  localStop();
  const s = readSettings();
  if (s.sttEngine !== 'eleven') return localStart(sid, meetingId);
  if (!s.elevenKey) return { ok: false, error: 'Add your ElevenLabs API key in Settings first.' };
  const q = new URLSearchParams({
    model_id: 'scribe_v2_realtime',
    audio_format: 'pcm_16000',
    commit_strategy: 'vad',
    include_timestamps: 'true',
    diarize: 'true',
  });
  if (language && language !== 'auto') q.set('language_code', language);
  const ws = new WebSocket(`${STT_URL}?${q}`, { headers: { 'xi-api-key': s.elevenKey }, handshakeTimeout: 10000 });
  const me = { ws, sid, open: false, queue: gap, ended: false };
  gap = [];
  stt = me;
  let refused = false, pongs = 0, lastSeen = Date.now(), ping = null;
  ws.on('pong', () => { pongs++; lastSeen = Date.now(); });
  ws.on('open', () => {
    me.open = true;
    send('stt:status', { state: 'open', sid, backlogMs: me.queue.length * 100 });
    for (const m of me.queue) ws.send(m);
    me.queue = [];
    // Wifi that is gone without a word: notice it, so a new connection can be made.
    lastSeen = Date.now();
    ping = setInterval(() => {
      if (pongs && Date.now() - lastSeen > 20000) { ws.terminate(); return; }
      try { ws.ping(); } catch {}
    }, 5000);
  });
  ws.on('message', (data) => {
    let m;
    lastSeen = Date.now();
    try { m = JSON.parse(data.toString()); } catch { return; }
    send('stt:event', { sid, m });
  });
  ws.on('unexpected-response', (req, res) => {
    refused = true;
    const key = res.statusCode === 401 || res.statusCode === 403;
    send('stt:status', { state: 'error', sid, fatal: key, error: `ElevenLabs refused the connection (HTTP ${res.statusCode}).` + (key ? ' Check the API key in Settings.' : ' Trying again…') });
    ws.terminate(); // otherwise it never reports that it closed
  });
  ws.on('error', (err) => { if (!refused && !me.ended) send('stt:status', { state: 'error', sid, error: `No connection to ElevenLabs, trying again… (${err.message})` }); });
  ws.on('close', (code) => {
    clearInterval(ping);
    if (me.ended) return; // stopped on purpose
    if (stt === me) { stt = null; gap = me.queue.concat(gap).slice(-GAP_MAX); }
    send('stt:status', { state: 'closed', sid, code });
  });
  return { ok: true, provider: 'eleven' };
});

ipcMain.on('stt:audio', (e, buf) => {
  // buf: ArrayBuffer of 16 kHz mono 16-bit PCM
  const b = Buffer.from(buf);
  if (audioOut) {
    try { fs.writeSync(audioOut.fd, b); }
    catch (err) { // e.g. the disk is full: the transcript goes on
      try { audioEnd(); } catch {}
      audioOut = null;
      send('app:problem', `The audio file could not be written (${err.message}). The transcript goes on.`);
    }
  }
  if (local) { if (local.sid !== null) local.worker.postMessage({ type: 'audio', pcm: buf }); return; }
  const msg = JSON.stringify({ message_type: 'input_audio_chunk', audio_base_64: b.toString('base64'), commit: false, sample_rate: 16000 });
  if (stt && stt.open && stt.ws.readyState === WebSocket.OPEN) { stt.ws.send(msg); return; }
  const q = stt && !stt.open ? stt.queue : gap;
  q.push(msg);
  if (q.length > GAP_MAX) q.shift();
});

function sttStop() {
  if (!stt) return;
  const { ws } = stt;
  stt.ended = true;
  stt = null;
  try {
    if (ws.readyState === WebSocket.OPEN) {
      // Flush what is left as a final segment, then close.
      ws.send(JSON.stringify({ message_type: 'input_audio_chunk', audio_base_64: '', commit: true, sample_rate: 16000 }));
      setTimeout(() => { try { ws.close(); } catch {} }, 4000);
    } else ws.terminate();
  } catch {}
}
ipcMain.handle('stt:stop', () => { sttStop(); localStop(); gap = []; return true; });

// ---------- transcription on this PC ----------
// One helper process holds the speech models (about 1 GB in memory) for as long as the app runs.
const modelsDir = () => path.join(dataDir(), 'models');
let worker = null, workerReady = null; // Promise of { ok, error }
let local = null; // { worker, sid } while a local session runs
const waiting = new Map(); // request id -> resolve
let reqN = 0;
function threads() { return Math.max(2, Math.min(8, Math.floor((os.cpus().length || 4) / 2))); }
function startWorker() {
  if (workerReady) return workerReady;
  workerReady = new Promise((resolve) => {
    worker = utilityProcess.fork(path.join(__dirname, 'stt-worker.js'), [], { serviceName: 'AI Meeting assist transcription', stdio: 'pipe' });
    if (worker.stderr) worker.stderr.on('data', (d) => { if (!/WARNING/.test(String(d))) console.error('[stt]', String(d).trim()); });
    worker.on('message', (m) => {
      if (m.type === 'loaded') resolve({ ok: true });
      else if (m.type === 'loadError') {
        resolve({ ok: false, error: 'The speech model could not be loaded: ' + m.error + ' Download it again in Settings.' });
        const w = worker; workerReady = null; worker = null; try { w.kill(); } catch {}
      }
      else if (m.type === 'event') send('stt:event', { sid: m.sid, m: m.m });
      else if (m.type === 'status') send('stt:status', m);
      else if (m.type === 'lag') send('stt:status', { state: 'lag', sid: m.sid, sec: m.sec });
      else if (m.type === 'drained' || m.type === 'regrouped') { const w = waiting.get(m.id); waiting.delete(m.id); if (w) w(m.map || true); }
    });
    const me = worker;
    worker.on('exit', (code) => {
      if (worker !== me) return; // replaced already
      const was = local;
      worker = null; workerReady = null; local = null;
      for (const w of waiting.values()) w({});
      waiting.clear();
      resolve({ ok: false, error: `The transcription process stopped (code ${code}).` });
      if (was && was.sid !== null) send('stt:status', { state: 'error', sid: was.sid, fatal: true, error: 'Transcription on this PC stopped unexpectedly. Press Pause and Resume to try again.' });
    });
    worker.postMessage({ type: 'load', root: modelsDir(), threads: threads() });
  });
  return workerReady;
}
function ask(type, extra) {
  return new Promise((resolve) => {
    if (!worker) return resolve({});
    const id = ++reqN;
    waiting.set(id, resolve);
    worker.postMessage({ type, id, ...extra });
  });
}
async function localStart(sid, meetingId) {
  if (!modelsReady(modelsDir())) return { ok: false, needModels: true, error: 'Download the speech model first: Settings, Transcription.' };
  const r = await startWorker();
  if (!r.ok) return r;
  local = { worker, sid };
  worker.postMessage({ type: 'start', sid, meetingId });
  return { ok: true, provider: 'local' };
}
function localStop() {
  if (!local) return;
  if (local.sid !== null) local.worker.postMessage({ type: 'stop' });
  local.sid = null;
}
// Everything said has been written down (a slow PC can be behind).
ipcMain.handle('stt:drain', () => ask('drain'));
// After the meeting: who said what, looked at again with the whole meeting heard.
ipcMain.handle('stt:regroup', (e, meetingId) => ask('regroup', { meetingId }));
// Load the models while the window opens, so the first Start is quick.
function warmUp() { if (readSettings().sttEngine !== 'eleven' && modelsReady(modelsDir())) startWorker(); }

// ---------- downloading the speech models (once, about 520 MB) ----------
let dl = null; // { done, error, abort, finished }
const dlState = () => ({ ready: modelsReady(modelsDir()), busy: !!dl && !dl.error && !dl.finished, done: dl ? dl.done : 0,
  total: Object.values(MODELS).reduce((n, m) => n + m.bytes, 0), error: (dl && dl.error) || '' });
ipcMain.handle('models:state', () => dlState());
ipcMain.handle('models:cancel', () => { if (dl && dl.abort) dl.abort.abort(); return true; });
ipcMain.handle('models:download', () => {
  if (dl && !dl.error && !dl.finished) return dlState();
  dl = { done: 0, error: '', abort: new AbortController() };
  const me = dl;
  const tell = () => send('models:progress', dlState());
  (async () => {
    const root = modelsDir();
    fs.mkdirSync(root, { recursive: true });
    for (const m of Object.values(MODELS)) {
      const target = m.archive ? path.join(root, m.dir) : path.join(root, m.file);
      if (m.archive ? m.files.every((f) => fs.existsSync(path.join(target, f))) : fs.existsSync(target)) { me.done += m.bytes; tell(); continue; }
      const part = path.join(root, path.basename(m.url) + '.part');
      const r = await fetch(MODEL_BASE ? MODEL_BASE + path.basename(m.url) : m.url, { signal: me.abort.signal });
      if (!r.ok) throw new Error(`the server answered ${r.status}`);
      const out = fs.createWriteStream(part);
      let got = 0, last = 0;
      for await (const chunk of r.body) {
        if (!out.write(chunk)) await new Promise((res) => out.once('drain', res));
        got += chunk.length; me.done += chunk.length;
        if (Date.now() - last > 300) { last = Date.now(); tell(); }
      }
      await new Promise((res, rej) => out.end((err) => (err ? rej(err) : res())));
      if (!MODEL_BASE && got !== m.bytes) throw new Error('the download was incomplete');
      if (m.archive) {
        // Windows 10 and 11 come with tar, which unpacks .tar.bz2.
        const tar = process.platform === 'win32' ? path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'tar.exe') : 'tar';
        await new Promise((res, rej) => {
          const t = spawn(tar, ['-xjf', part, '-C', root], { windowsHide: true });
          t.on('error', rej);
          t.on('exit', (c) => (c === 0 ? res() : rej(new Error('unpacking failed (tar ' + c + ')'))));
        });
        fs.unlinkSync(part);
      } else fs.renameSync(part, target);
      tell();
    }
    me.finished = true;
    tell();
    warmUp();
  })().catch((err) => {
    me.error = me.abort.signal.aborted ? 'Download stopped.' : `The download failed: ${err.message}. Try again.`;
    try { for (const f of fs.readdirSync(modelsDir())) if (f.endsWith('.part')) fs.unlinkSync(path.join(modelsDir(), f)); } catch {}
    tell();
  });
  return dlState();
});


// ---------- optional audio file (off by default) ----------
let audioOut = null; // { fd, file, bytes }
ipcMain.handle('audio:begin', (e, meetingId) => {
  audioEnd();
  const file = path.join(meetingsDir(), `${safeId(meetingId)}.wav`);
  // New file: room for the WAV header. After a pause the same file is appended to.
  if (!fs.existsSync(file)) fs.writeFileSync(file, Buffer.alloc(44));
  audioOut = { fd: fs.openSync(file, 'a'), file };
  return true;
});
function audioEnd() {
  if (!audioOut) return null;
  const { fd, file } = audioOut;
  audioOut = null;
  fs.closeSync(fd);
  writeWavHeader(file);
  return path.basename(file);
}
function writeWavHeader(file) {
  const size = fs.statSync(file).size;
  const h = Buffer.alloc(44);
  h.write('RIFF', 0); h.writeUInt32LE(size - 8, 4); h.write('WAVE', 8);
  h.write('fmt ', 12); h.writeUInt32LE(16, 16); h.writeUInt16LE(1, 20); h.writeUInt16LE(1, 22);
  h.writeUInt32LE(16000, 24); h.writeUInt32LE(32000, 28); h.writeUInt16LE(2, 32); h.writeUInt16LE(16, 34);
  h.write('data', 36); h.writeUInt32LE(size - 44, 40);
  const w = fs.openSync(file, 'r+');
  fs.writeSync(w, h, 0, 44, 0);
  fs.closeSync(w);
}
// After a crash or power cut the audio file has no header yet and would not play.
function repairAudio() {
  try {
    for (const f of fs.readdirSync(meetingsDir())) {
      if (!f.endsWith('.wav')) continue;
      const file = path.join(meetingsDir(), f);
      if (fs.statSync(file).size <= 44) continue;
      const head = Buffer.alloc(4), r = fs.openSync(file, 'r');
      fs.readSync(r, head, 0, 4, 0);
      fs.closeSync(r);
      if (head.toString() !== 'RIFF') writeWavHeader(file);
    }
  } catch {}
}
ipcMain.handle('audio:end', () => audioEnd());

// ---------- meetings on disk ----------
function safeId(id) { return String(id).replace(/[^a-zA-Z0-9_-]/g, ''); }
ipcMain.handle('meetings:list', () => {
  const out = [];
  for (const f of fs.readdirSync(meetingsDir())) {
    if (!f.endsWith('.json')) continue;
    try {
      const m = JSON.parse(fs.readFileSync(path.join(meetingsDir(), f), 'utf8'));
      const text = (m.segments || []).map((s) => s.text).join(' ');
      out.push({ id: m.id, title: m.title, started: m.started, durationSec: m.durationSec || 0,
        hasSummary: !!m.summary, search: `${m.title}\n${m.notes || ''}\n${m.summary || ''}\n${text}`.toLowerCase() });
    } catch {}
  }
  return out.sort((a, b) => (b.started || 0) - (a.started || 0));
});
// Every meeting with a summary, for the list of all action points.
ipcMain.handle('actions:meetings', () => {
  const out = [];
  for (const f of fs.readdirSync(meetingsDir())) {
    if (!f.endsWith('.json')) continue;
    try {
      const m = JSON.parse(fs.readFileSync(path.join(meetingsDir(), f), 'utf8'));
      if (m.summary) out.push({ id: m.id, title: m.title, started: m.started, summary: m.summary, actionsDone: m.actionsDone || {} });
    } catch {}
  }
  return out.sort((a, b) => (b.started || 0) - (a.started || 0));
});
ipcMain.handle('actions:export', async (e, { markdown, format }) => {
  const ext = format === 'docx' ? 'docx' : 'md';
  const r = await dialog.showSaveDialog(win, {
    defaultPath: path.join(app.getPath('documents'), `Action points ${new Date().toISOString().slice(0, 10)}.${ext}`),
    filters: [ext === 'docx' ? { name: 'Word document', extensions: ['docx'] } : { name: 'Markdown', extensions: ['md'] }],
  });
  if (r.canceled || !r.filePath) return { ok: false };
  if (ext === 'docx') fs.writeFileSync(r.filePath, await exportMarkdownDocx(markdown, 'Action points'));
  else fs.writeFileSync(r.filePath, markdown, 'utf8');
  shell.showItemInFolder(r.filePath);
  return { ok: true, file: r.filePath };
});
ipcMain.handle('meetings:get', (e, id) => {
  try { return JSON.parse(fs.readFileSync(path.join(meetingsDir(), `${safeId(id)}.json`), 'utf8')); } catch { return null; }
});
function saveMeeting(m) {
  const file = path.join(meetingsDir(), `${safeId(m.id)}.json`);
  fs.writeFileSync(file + '.tmp', JSON.stringify(m));
  fs.renameSync(file + '.tmp', file);
  return true;
}
ipcMain.handle('meetings:save', (e, m) => saveMeeting(m));
ipcMain.on('meetings:saveSync', (e, m) => { try { saveMeeting(m); } catch {} e.returnValue = true; }); // when the window closes
ipcMain.handle('meetings:delete', (e, id) => {
  for (const ext of ['.json', '.wav']) {
    try { fs.unlinkSync(path.join(meetingsDir(), safeId(id) + ext)); } catch {}
  }
  return true;
});
ipcMain.handle('meetings:showAudio', (e, id) => {
  const f = path.join(meetingsDir(), `${safeId(id)}.wav`);
  if (fs.existsSync(f)) shell.showItemInFolder(f);
});

ipcMain.handle('export', async (e, { meeting, format }) => {
  const ext = format === 'docx' ? 'docx' : 'md';
  const base = (meeting.title || 'Meeting').replace(/[\\/:*?"<>|]/g, '').slice(0, 80) || 'Meeting';
  const r = await dialog.showSaveDialog(win, {
    defaultPath: path.join(app.getPath('documents'), `${base}.${ext}`),
    filters: [ext === 'docx' ? { name: 'Word document', extensions: ['docx'] } : { name: 'Markdown', extensions: ['md'] }],
  });
  if (r.canceled || !r.filePath) return { ok: false };
  if (ext === 'docx') fs.writeFileSync(r.filePath, await exportDocx(meeting));
  else fs.writeFileSync(r.filePath, exportMarkdown(meeting), 'utf8');
  shell.showItemInFolder(r.filePath);
  return { ok: true, file: r.filePath };
});

// ---------- Claude ----------
const SYSTEM = `You are the AI assistant inside "AI Meeting assist", a desktop app that transcribes in-room meetings live.
The user is a participant in the meeting. You receive the transcript so far (with speaker labels and minute marks), optional notes or an agenda from the user, and the user's request.
Rules:
- Answer in the language the user writes in. The meeting itself is usually Dutch, English, or a mix.
- Base everything on the transcript. If something is not in it, say so plainly instead of guessing.
- The transcript comes from speech recognition, so names and terms can be misspelled; read through obvious recognition errors.
- Refer to people by their speaker label as written in the transcript.
- Be brief: the user reads this while the meeting goes on. Use short bullet points where they help. Quote minute marks like [12:30] when pointing to a moment.`;

const SUMMARY_PROMPT = `The meeting has ended. Write the meeting report in the main language of the meeting, in Markdown, with exactly this structure:

# <short descriptive title of the meeting>

## Summary
3 to 6 sentences: what the meeting was about and how it went.

## Decisions
- One bullet per decision that was actually made. Write "None recorded." if there were none.

## Action points
- [ ] <who>: <what> (<deadline, only if one was mentioned>)
One bullet per action point. Use "Unassigned" when no owner was named. Write "None recorded." if there were none.

## Open questions
- Questions raised but not answered. Leave out this section if there were none.

## Key points by topic
Short bullets grouped under ### topic headings, in the order the topics came up.

Use the speaker labels as they appear in the transcript. Lines marked ★ are moments the user marked as important during the meeting: make sure the report covers what was said there. Do not invent facts.`;

let streams = new Map(); // reqId -> AbortController
ipcMain.on('claude:abort', (e, reqId) => { const c = streams.get(reqId); if (c) c.abort(); });

ipcMain.handle('claude:run', async (e, { reqId, kind, transcript, notes, question, history }) => {
  const s = readSettings();
  if (!s.claudeKey) return { ok: false, error: 'Add your Claude API key in Settings first.' };
  const client = new Anthropic({ apiKey: s.claudeKey, baseURL: CLAUDE_URL, maxRetries: 2 });
  // Stable first (cached), the request last.
  const context = `<notes>\n${notes || '(none)'}\n</notes>\n\n<transcript>\n${transcript || '(nothing transcribed yet)'}\n</transcript>`;
  const msgs = [];
  if (kind === 'summary') {
    msgs.push({ role: 'user', content: [
      { type: 'text', text: context, cache_control: { type: 'ephemeral' } },
      { type: 'text', text: SUMMARY_PROMPT },
    ] });
  } else {
    // Earlier questions in this meeting give the follow-ups their context.
    const prior = (history || []).slice(-6);
    const content = [{ type: 'text', text: context, cache_control: { type: 'ephemeral' } }];
    if (prior.length) content.push({ type: 'text', text: 'Earlier questions in this meeting:\n' + prior.map((h) => `Q: ${h.q}\nA: ${h.a}`).join('\n\n') });
    content.push({ type: 'text', text: question });
    msgs.push({ role: 'user', content });
  }
  const ctrl = new AbortController();
  streams.set(reqId, ctrl);
  try {
    const stream = client.beta.messages.stream({
      model: MODEL,
      max_tokens: kind === 'summary' ? 16000 : 4000,
      system: SYSTEM,
      output_config: { effort: kind === 'summary' ? 'medium' : 'low' },
      betas: ['server-side-fallback-2026-07-01'],
      fallbacks: 'default',
      messages: msgs,
    }, { signal: ctrl.signal });
    stream.on('text', (t) => send('claude:delta', { reqId, text: t }));
    const final = await stream.finalMessage();
    if (final.stop_reason === 'refusal') return { ok: false, error: 'Claude declined this request.' };
    let text = final.content.filter((b) => b.type === 'text').map((b) => b.text).join('');
    if (final.stop_reason === 'max_tokens') text += '\n\n*(Cut off here: the answer became too long.)*';
    return { ok: true, text, usage: final.usage };
  } catch (err) {
    if (ctrl.signal.aborted) return { ok: false, error: 'Stopped.' };
    if (err instanceof Anthropic.AuthenticationError) return { ok: false, error: 'Claude did not accept the API key. Check it in Settings.' };
    if (err instanceof Anthropic.RateLimitError) return { ok: false, error: 'Claude is busy (rate limit). Try again in a moment.' };
    if (err instanceof Anthropic.APIError) return { ok: false, error: `Claude error ${err.status || ''}: ${err.message}` };
    return { ok: false, error: err.message || String(err) };
  } finally {
    streams.delete(reqId);
  }
});

// ---------- update check (GitHub releases meeting-N) ----------
ipcMain.handle('update:check', async () => {
  try {
    const r = await fetch('https://api.github.com/repos/zonnestralen/trailmap/git/matching-refs/tags/meeting-', {
      headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'ai-meeting-assist' },
    });
    if (!r.ok) return null;
    const refs = await r.json();
    let n = 0;
    for (const x of refs) { const m = /refs\/tags\/meeting-(\d+)$/.exec(x.ref); if (m) n = Math.max(n, Number(m[1])); }
    let notes = '';
    if (n > BUILD) {
      // Only offer it once the installer is really there; its release text says what is new.
      const rr = await fetch(`https://api.github.com/repos/zonnestralen/trailmap/releases/tags/meeting-${n}`, {
        headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'ai-meeting-assist' },
      });
      if (rr.ok) {
        const rel = await rr.json();
        if (!(rel.assets || []).some((x) => x.name === 'AI-Meeting-Assist-Setup.exe')) n = BUILD;
        notes = rel.body || '';
      }
    }
    return { latest: n, build: BUILD, notes,
      url: `https://github.com/zonnestralen/trailmap/releases/download/meeting-${n}/AI-Meeting-Assist-Setup.exe` };
  } catch { return null; }
});
