// AI Meeting assist: the window. Records the mic, shows the live transcript, runs the side panel.
'use strict';
const $ = (id) => document.getElementById(id);

// ---------- state ----------
let meeting = null;      // the meeting on screen (live or from history)
let rec = 'idle';        // idle | rec | paused | stopping | done
let settings = {};
let elapsedBefore = 0;   // ms recorded before the current run (pauses excluded)
let runStart = 0;        // performance.now() at the start of the current run
// Every (re)connection is a session of its own, with its own clock, segment numbers and speaker numbers.
// Its last words can still arrive after the next session has begun, so each keeps its own state:
// { sid, meeting, offset, groups (segment_index -> segments), next, pending, diarized, merges, base }
const sessions = new Map();
let sess = null;
let sidSeq = 0;
let audio = null;        // { stream, ctx, node }
let reconnects = 0;
let wantStt = false;
let saveTimer = null;
let reqSeq = 0;
const answerEls = new Map(); // reqId -> element receiving streamed text

const live = () => rec === 'rec' || rec === 'paused' || rec === 'stopping';
const elapsed = () => elapsedBefore + (rec === 'rec' ? performance.now() - runStart : 0);

function newMeeting() {
  const now = Date.now();
  return { id: String(now), title: '', notes: '', started: now, ended: null, durationSec: 0,
    language: settings.language || 'auto', speakers: {}, segments: [], chat: [], summary: '',
    usage: { sttSec: 0, inTok: 0, cacheWrite: 0, cacheRead: 0, outTok: 0 }, audioFile: null, marks: [], actionsDone: {},
    aiOff: settings.aiDefault === false };
}

// ---------- helpers ----------
function mmss(ms) {
  const s = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), x = s % 60;
  const p = (v) => String(v).padStart(2, '0');
  return h ? `${h}:${p(m)}:${p(x)}` : `${p(m)}:${p(x)}`;
}
function speakerName(sp) {
  if (!sp) return 'Unknown';
  if (meeting.speakers[sp]) return meeting.speakers[sp];
  const n = /(\d+)$/.exec(sp);
  return n ? `Speaker ${Number(n[1]) + 1}` : sp;
}
// background and text of each speaker's label, for the light and the dark theme
const PALETTE = [['#e8efff', '#2346a8', '#27335c', '#b9ccff'], ['#e6f6ec', '#17703b', '#1e4030', '#8fe0b0'], ['#fdeee3', '#9a4a12', '#4c3020', '#ffbf94'],
  ['#f1e9fd', '#6235a8', '#3d2f5c', '#d3bcff'], ['#e3f4f7', '#106173', '#1b3f49', '#8edbeb'], ['#fde9f1', '#9c2456', '#4f2438', '#ffb0cd'],
  ['#f4f1df', '#6b5c0c', '#403a1c', '#e3d48a'], ['#eceff3', '#3d4651', '#353b44', '#cdd5de']]
  .map(([bg, fg, bgDark, fgDark]) => [`light-dark(${bg}, ${bgDark})`, `light-dark(${fg}, ${fgDark})`]);
function speakerColor(sp) {
  const n = /(\d+)$/.exec(sp || '');
  return PALETTE[(n ? Number(n[1]) : 7) % PALETTE.length];
}
// Labels with the same name are one person (labels start again after a pause): use the first of them.
function person(sp) {
  const n = sp && meeting.speakers[sp];
  return n ? Object.keys(meeting.speakers).find((k) => meeting.speakers[k] === n) : sp;
}
let bannerKind = '';
function banner(text, kind) {
  bannerKind = text ? (kind || 'info') : '';
  $('bannerText').textContent = text;
  $('banner').className = 'banner' + (kind === 'error' ? ' error' : '');
  $('banner').hidden = !text;
}
function askConfirm(title, text, okLabel) {
  return new Promise((res) => {
    $('confirmTitle').textContent = title;
    $('confirmText').textContent = text;
    $('confirmYes').textContent = okLabel || 'OK';
    $('confirm').hidden = false;
    const done = (v) => { $('confirm').hidden = true; $('confirmYes').onclick = $('confirmNo').onclick = null; res(v); };
    $('confirmYes').onclick = () => done(true);
    $('confirmNo').onclick = () => done(false);
  });
}
function scheduleSave(delay = 1500) {
  if (!meeting) return;
  clearTimeout(saveTimer);
  saveTimer = setTimeout(saveNow, delay);
}
async function saveNow() {
  clearTimeout(saveTimer);
  if (!meeting || meeting.deleted) return;
  // A meeting without any content yet is not worth keeping.
  if (!meeting.segments.length && !meeting.summary && !meeting.chat.length && rec === 'idle') return;
  meeting.durationSec = Math.round(elapsed() / 1000);
  await api.saveMeeting(meeting);
  if (!$('history').hidden) refreshHistory(); // reads every meeting, so only when it is on screen
}

// ---------- transcript rendering ----------
function blocks() {
  const out = [];
  for (const s of meeting.segments) {
    const sp = person(s.sp);
    const last = out[out.length - 1];
    if (last && last.sp === sp && s.t - last.end < 60000) { last.text += ' ' + s.text; last.end = s.t; }
    else out.push({ sp, t: s.t, end: s.t, text: s.text });
  }
  return out;
}
function renderTranscript() {
  if (renaming) { renderMeta(); return; } // drawn again when the name is done
  const box = $('transcript');
  const atBottom = box.scrollHeight - box.scrollTop - box.clientHeight < 80;
  const lines = $('lines');
  lines.textContent = '';
  const all = blocks();
  const marks = meeting.marks || [];
  all.forEach((b, i) => {
    const next = all[i + 1];
    b.marked = marks.some((k) => k.t >= b.t - 1500 && (!next || k.t < next.t - 1500));
  });
  for (const [i, b] of all.entries()) {
    const row = document.createElement('div');
    row.className = 'line' + (b.marked ? ' marked' : '') + (i < all.length - 3 ? ' old' : '');
    const who = document.createElement('div');
    who.className = 'who';
    const chip = document.createElement('button');
    chip.className = 'spk';
    const [bg, fg] = speakerColor(b.sp);
    chip.style.background = bg; chip.style.color = fg;
    chip.textContent = speakerName(b.sp);
    chip.title = 'Click to rename';
    chip.addEventListener('click', () => renameSpeaker(chip, b.sp));
    const time = document.createElement('span');
    time.className = 'time';
    time.textContent = mmss(b.t);
    who.append(chip, time);
    const text = document.createElement('div');
    text.textContent = b.text;
    row.append(who, text);
    lines.append(row);
  }
  $('empty').hidden = meeting.segments.length > 0 || !!$('partial').textContent;
  if (atBottom) box.scrollTop = box.scrollHeight;
  renderMeta();
  renderTalk();
  updateJump();
}
// While people talk, scrolling up to read back must not be undone by every new line; this brings you back.
function updateJump() {
  const box = $('transcript');
  $('jump').hidden = !live() || box.scrollHeight - box.scrollTop - box.clientHeight < 80;
}
// Who has talked how much, by number of words: one glance shows who has not been heard yet.
function renderTalk() {
  const bar = $('talk');
  bar.textContent = '';
  const words = new Map();
  let total = 0;
  for (const s of meeting.segments) {
    const n = s.text.split(/\s+/).filter(Boolean).length;
    const p = person(s.sp) || '?';
    words.set(p, (words.get(p) || 0) + n); total += n;
  }
  if (total < 20 || words.size < 2) return;
  for (const [sp, n] of [...words].sort((a, b) => b[1] - a[1])) {
    const c = document.createElement('span');
    const [bg, fg] = speakerColor(sp);
    c.style.background = bg; c.style.color = fg;
    c.textContent = `${speakerName(sp)} ${Math.round(n / total * 100)}%`;
    bar.append(c);
  }
}
function updateLivebar() {
  $('livebar').hidden = !(live() || (meeting.segments.length > 0 && document.body.classList.contains('focus')));
  $('btnMark').hidden = !live();
  $('btnFocusExit').hidden = !document.body.classList.contains('focus');
}
// ---------- mark a moment ----------
function markMoment() {
  if (!live()) return;
  meeting.marks = meeting.marks || [];
  // At the start of what is being said now: the words being spoken are a few seconds behind.
  const t = Math.max(0, Math.round(elapsed()) - 4000);
  if (meeting.marks.some((k) => Math.abs(k.t - t) < 5000)) return;
  meeting.marks.push({ t });
  $('btnMark').classList.add('flash');
  $('btnMark').textContent = '★ Marked';
  setTimeout(() => { $('btnMark').classList.remove('flash'); $('btnMark').textContent = '★ Mark moment'; }, 1500);
  renderTranscript(); scheduleSave(300);
}
// ---------- focus view ----------
function setFocus(on) {
  document.body.classList.toggle('focus', !!on);
  if (on) { $('history').hidden = true; closeActions(); }
  updateLivebar();
  const box = $('transcript');
  box.scrollTop = box.scrollHeight;
}
let renaming = false; // a name is being typed in the transcript
function renameSpeaker(chip, sp) {
  if (!sp || renaming) return;
  const m = meeting;
  renaming = true;
  const input = document.createElement('input');
  input.className = 'spk-input';
  input.value = meeting.speakers[sp] || '';
  input.placeholder = speakerName(sp);
  input.setAttribute('list', 'names');
  $('names').textContent = '';
  for (const n of new Set(Object.values(meeting.speakers))) { const o = document.createElement('option'); o.value = n; $('names').append(o); }
  chip.replaceWith(input);
  input.focus();
  let done = false;
  const finish = (save) => {
    if (done) return; done = true; renaming = false;
    const v = input.value.trim();
    if (save && m === meeting) {
      const old = m.speakers[sp];
      for (const k of old ? Object.keys(m.speakers).filter((x) => m.speakers[x] === old) : [sp]) { if (v) m.speakers[k] = v.slice(0, 40); else delete m.speakers[k]; }
      scheduleSave(300);
    }
    renderTranscript();
  };
  input.addEventListener('keydown', (e) => { if (e.key === 'Enter') finish(true); if (e.key === 'Escape') finish(false); });
  input.addEventListener('blur', () => finish(true));
}
function renderMeta() {
  if (!meeting) { $('meta').textContent = ''; return; }
  const u = meeting.usage || {};
  const stt = (u.sttSec || 0) / 3600 * 0.22;
  const ai = ((u.inTok || 0) * 2 + (u.cacheWrite || 0) * 2.5 + (u.cacheRead || 0) * 0.1 + (u.outTok || 0) * 10) / 1e6;
  const words = meeting.segments.reduce((n, s) => n + s.text.split(/\s+/).filter(Boolean).length, 0);
  const people = new Set(meeting.segments.map((s) => person(s.sp)).filter(Boolean)).size;
  const parts = [];
  if (meeting.started) parts.push(new Date(meeting.started).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' }));
  if (words) parts.push(`${words} words`, `${people} speaker${people === 1 ? '' : 's'}`);
  if (meeting.sttEngine === 'local' && !stt) parts.push(ai > 0 ? `transcribed on this PC · AI cost about $${ai.toFixed(2)}` : 'transcribed on this PC');
  else if (stt + ai > 0) parts.push(`cost so far about $${(stt + ai).toFixed(2)} (transcription $${stt.toFixed(2)}, AI $${ai.toFixed(2)})`);
  $('meta').textContent = parts.join(' · ');
}

// ---------- ElevenLabs events ----------
// Speaker numbers start at 0 in every session and may be other people then, so they get new numbers here.
function ownSpeaker(ss, raw) {
  if (!raw) return null;
  let s = raw, guard = 0;
  while (ss.merges[s] && guard++ < 20) s = ss.merges[s];
  const n = /(\d+)$/.exec(s);
  return n ? `speaker_${ss.base + Number(n[1])}` : ss.base ? `${s}_${ss.sid}` : s;
}
function wordsToSegments(ss, words, fallbackText) {
  const out = [];
  let cur = null, lastSp = null;
  for (const w of words || []) {
    const sp = ownSpeaker(ss, w.speaker_id) || lastSp;
    if (w.type === 'word') lastSp = sp;
    if (!cur || (w.type === 'word' && sp !== cur.sp)) {
      if (cur && cur.text.trim()) out.push(cur);
      cur = { sp, t: Math.max(0, Math.round(ss.offset + (w.start || 0) * 1000)), text: '' };
    }
    cur.text += w.text;
  }
  if (cur && cur.text.trim()) out.push(cur);
  for (const s of out) s.text = s.text.replace(/\s+/g, ' ').trim();
  if (!out.length && fallbackText && fallbackText.trim()) {
    const prev = meeting.segments[meeting.segments.length - 1];
    out.push({ sp: prev ? prev.sp : null, t: Math.round(elapsed()), text: fallbackText.trim() });
  }
  return out;
}
function replaceGroup(ss, index, segs) {
  const { groups } = ss;
  const old = groups.get(index);
  if (old && old.length) {
    const at = meeting.segments.indexOf(old[0]);
    if (at >= 0) { meeting.segments.splice(at, old.length, ...segs); groups.set(index, segs); return; }
  }
  // Not there yet: after the closest earlier segment of this session, else at the end.
  let at = -1;
  for (const [i, g] of groups) if (i < index && g.length) at = Math.max(at, meeting.segments.indexOf(g[g.length - 1]));
  const later = [...groups].some(([i, g]) => i > index && g.length);
  meeting.segments.splice(later && at >= 0 ? at + 1 : meeting.segments.length, 0, ...segs);
  groups.set(index, segs);
}
function onStt({ sid, m }) {
  const ss = sessions.get(sid);
  if (!ss || ss.meeting !== meeting) return;
  switch (m.message_type) {
    case 'session_started':
      reconnects = 0;
      if (bannerKind === 'error') banner('');
      break;
    case 'partial_transcript':
      if (ss !== sess || !(rec === 'rec' || rec === 'stopping')) break;
      $('partial').textContent = m.text ? m.text + ' …' : '';
      $('empty').hidden = true;
      break;
    case 'committed_transcript': {
      // Empty commits (silence) have a number too.
      const index = Number.isInteger(m.segment_index) ? m.segment_index : ss.next;
      ss.next = index + 1;
      if (!m.text || !m.text.trim()) break;
      ss.pending.push({ index, text: m.text.trim() });
      if (!ss.diarized.has(index)) {
        const segs = wordsToSegments(ss, m.words, m.text);
        if (ss.local) for (const g of segs) g.lid = index; // the PC may give it another speaker after the meeting
        replaceGroup(ss, index, segs);
      }
      $('partial').textContent = '';
      renderTranscript(); scheduleSave();
      break;
    }
    case 'committed_transcript_with_timestamps': {
      const segs = wordsToSegments(ss, m.words, m.text);
      if (!segs.length) break;
      // The same segment as a plain commit that came before: upgrade it with the times.
      const at = Math.max(0, ss.pending.findIndex((p) => p.text === (m.text || '').trim()));
      const index = ss.pending.length ? ss.pending.splice(at, 1)[0].index : ss.next++;
      if (!ss.diarized.has(index)) replaceGroup(ss, index, segs); // who said what is known already
      $('partial').textContent = '';
      renderTranscript(); scheduleSave();
      break;
    }
    case 'diarized_transcript': {
      const segs = wordsToSegments(ss, m.words, m.text);
      if (segs.length && Number.isInteger(m.segment_index)) { ss.diarized.add(m.segment_index); replaceGroup(ss, m.segment_index, segs); renderTranscript(); scheduleSave(); }
      break;
    }
    case 'speakers_merged':
      if (m.from_speaker_id && m.to_speaker_id && m.from_speaker_id !== m.to_speaker_id) {
        const from = ownSpeaker(ss, m.from_speaker_id), to = ownSpeaker(ss, m.to_speaker_id);
        if (from === to) break;
        ss.merges[m.from_speaker_id] = m.to_speaker_id;
        for (const s of meeting.segments) if (s.sp === from) s.sp = to;
        if (meeting.speakers[from] && !meeting.speakers[to]) meeting.speakers[to] = meeting.speakers[from];
        delete meeting.speakers[from];
        renderTranscript(); scheduleSave();
      }
      break;
    case 'warning':
      if (m.warning || m.message) console.warn('stt warning', m);
      break;
    default:
      if (/error|exceeded|throttled|limited|overflow|exhausted|unaccepted|insufficient/.test(m.message_type || '')) {
        const t = m.message_type;
        if (t === 'insufficient_audio_activity' || t === 'commit_throttled') break; // harmless during silence
        const why = { auth_error: 'ElevenLabs did not accept the API key. Check it in Settings.',
          quota_exceeded: 'Your ElevenLabs credits are used up for now.',
          unaccepted_terms: 'Accept the speech-to-text terms in your ElevenLabs account first.',
          session_time_limit_exceeded: null }[t];
        if (why === null) break; // the app reconnects by itself
        banner(why || `Transcription problem: ${m.error || t}`, 'error');
        if (t === 'auth_error' || t === 'quota_exceeded' || t === 'unaccepted_terms') wantStt = false;
      }
  }
}
api.onSttEvent(onStt);
api.onSttStatus((s) => {
  if (!sess || s.sid !== sess.sid) return;
  if (s.state === 'open') sess.offset = elapsed() - (s.backlogMs || 0); // sound kept from before the connection comes first
  if (s.state === 'error' && live()) { banner(s.error, 'error'); if (s.fatal) wantStt = false; }
  if (s.state === 'lag') showLag(s.sec);
  if (s.state === 'closed' && wantStt && rec === 'rec') {
    // Long meetings: the service ends a session after a while; carry on in a new one. It keeps trying.
    reconnects++;
    const ended = sess;
    setTimeout(() => { if (wantStt && rec === 'rec' && sess === ended) startStt(); }, Math.min(10000, 500 * reconnects));
    if (reconnects > 5) banner('No connection to ElevenLabs. The app keeps trying; what is said now is not transcribed.', 'error');
  }
});
// A slow PC: the text comes later, but nothing is lost.
let lagShown = false;
const LAG = (sec) => `Your PC is ${Math.round(sec)} seconds behind with the text. Nothing is lost: it catches up when people pause, or after the meeting.`;
function showLag(sec) {
  if (rec === 'stopping') { $('statusText').textContent = sec > 1 ? `Finishing the text… ${Math.round(sec)} s to go` : 'Finishing…'; return; }
  if (sec > 10 && rec === 'rec') { banner(LAG(sec), 'warn'); lagShown = true; }
  else if (lagShown && sec < 5) { lagShown = false; if (bannerKind === 'warn' && /behind with the text/.test($('bannerText').textContent)) banner(''); }
}
async function startStt() {
  const used = [...meeting.segments.map((s) => s.sp), ...Object.keys(meeting.speakers)].map((x) => /(\d+)$/.exec(x || '')).filter(Boolean).map((x) => Number(x[1]) + 1);
  sess = { sid: ++sidSeq, meeting, offset: elapsed(), groups: new Map(), next: 0, pending: [], diarized: new Set(), merges: {}, base: Math.max(0, ...used) };
  sessions.set(sess.sid, sess);
  for (const k of sessions.keys()) if (k < sess.sid - 2) sessions.delete(k);
  const mine = sess;
  const r = await api.sttStart({ sid: sess.sid, language: meeting.language, meetingId: meeting.id });
  // On this PC the speakers keep their numbers for the whole meeting, also after a pause.
  if (r.provider === 'local') { mine.local = true; mine.base = 0; meeting.sttEngine = 'local'; }
  else if (r.ok) meeting.sttEngine = 'eleven';
  if (!r.ok) {
    banner(r.error, 'error'); wantStt = false;
    if (r.needModels) openSettings();
  }
  return r.ok;
}

// ---------- microphone ----------
async function startMic() {
  const constraints = { audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true, channelCount: 1 } };
  if (settings.micId) constraints.audio.deviceId = { exact: settings.micId };
  let stream;
  try { stream = await navigator.mediaDevices.getUserMedia(constraints); }
  catch (e) {
    if (settings.micId && e.name !== 'NotAllowedError') { delete constraints.audio.deviceId; stream = await navigator.mediaDevices.getUserMedia(constraints); }
    else throw e;
  }
  const ctx = new AudioContext();
  await ctx.audioWorklet.addModule('pcm-worklet.js');
  const src = ctx.createMediaStreamSource(stream);
  const node = new AudioWorkletNode(ctx, 'pcm-worklet');
  const sink = ctx.createGain(); sink.gain.value = 0; // keep the graph running without playing anything
  node.port.onmessage = (e) => {
    if (rec !== 'rec') return;
    hears(e.data.level);
    api.sttAudio(e.data.pcm);
    if (!(sess && sess.local)) meeting.usage.sttSec = (meeting.usage.sttSec || 0) + 0.1; // on this PC it costs nothing
    $('meterFill').style.width = Math.min(100, Math.round(Math.sqrt(e.data.level) * 120)) + '%';
  };
  src.connect(node); node.connect(sink); sink.connect(ctx.destination);
  // Unplugged or taken away by Windows: go on with the default microphone.
  stream.getAudioTracks()[0].onended = async () => {
    if (!audio || audio.stream !== stream) return;
    stopMic();
    if (!live() || rec === 'stopping') return;
    try { await startMic(); banner('The microphone was disconnected. Recording goes on with another one.', 'error'); }
    catch { banner('The microphone was disconnected. Plug it in again, then press Pause and Resume.', 'error'); }
  };
  audio = { stream, ctx, node };
  quiet = 0;
}
// A muted microphone gives perfect silence, which a real room never does.
let quiet = 0;
const MUTED = 'The microphone gives no sound at all. Is it muted, or is another one chosen in Settings?';
function hears(level) {
  if (level > 0.0005) { quiet = 0; if ($('bannerText').textContent === MUTED && !$('banner').hidden) banner(''); }
  else if (++quiet === 150) banner(MUTED, 'warn');
}
function stopMic() {
  if (!audio) return;
  audio.stream.getTracks().forEach((t) => t.stop());
  audio.ctx.close().catch(() => {});
  audio = null;
  $('meterFill').style.width = '0';
}

// ---------- recording controls ----------
let tick = null;
function setRec(state) {
  rec = state;
  api.setRecording(live());
  const st = $('status');
  st.className = 'status ' + (state === 'rec' ? 'rec' : state === 'paused' || state === 'stopping' ? 'paused' : state === 'done' ? 'done' : 'idle');
  $('statusText').textContent = { idle: 'Ready', rec: 'Recording', paused: 'Paused', stopping: 'Finishing…', done: 'Ended' }[state];
  $('btnStart').hidden = state !== 'idle';
  $('btnPause').hidden = state !== 'rec';
  $('btnResume').hidden = state !== 'paused';
  $('btnStop').hidden = !(state === 'rec' || state === 'paused');
  $('btnNew').hidden = state !== 'done';
  $('btnHistory').disabled = live();
  clearInterval(tick);
  const showTime = () => { $('timer').textContent = state === 'idle' ? '' : mmss(state === 'done' ? (meeting.durationSec || 0) * 1000 : elapsed()); };
  showTime();
  if (state === 'rec') tick = setInterval(showTime, 500);
  if (state !== 'idle') $('history').hidden = true;
  updateLivebar(); updateJump();
}

async function start() {
  if (rec !== 'idle' || start.busy) return;
  start.busy = true;
  try { await begin(); } finally { start.busy = false; }
}
async function begin() {
  settings = await api.getSettings();
  if (settings.sttEngine === 'eleven' && !settings.hasElevenKey) {
    openSettings();
    banner('Add your ElevenLabs API key first, or choose "On this PC" under Transcription.', 'error');
    return;
  }
  if (settings.sttEngine !== 'eleven' && !(await api.modelsState()).ready) {
    openSettings();
    banner('Download the speech model first (about 520 MB, once). Then everything is transcribed on this PC.', 'error');
    return;
  }
  meeting.title = $('title').value.trim() || meeting.title;
  meeting.notes = $('notes').value;
  meeting.started = Date.now();
  meeting.language = settings.language || 'auto';
  try { await startMic(); }
  catch (e) { banner('No access to a microphone: ' + (e.message || e.name) + '. Check Settings and Windows privacy settings.', 'error'); return; }
  if (settings.keepAudio) { await api.audioBegin(meeting.id); meeting.audioFile = meeting.id + '.wav'; }
  elapsedBefore = meeting.segments.length ? elapsedBefore : 0; runStart = performance.now();
  setRec('rec');
  $('notesBox').open = false;
  if (settings.autoFocus) setFocus(true);
  wantStt = true; reconnects = 0;
  if (!(await startStt())) { await stop(true); return; }
  banner('Recording. Tell the people in the room that this meeting is being transcribed.');
  saveNow();
}
async function pause() {
  if (rec !== 'rec') return;
  elapsedBefore = elapsed();
  setRec('paused');
  wantStt = false;
  await api.sttStop();
  $('partial').textContent = '';
  $('meterFill').style.width = '0';
  saveNow();
}
async function resume() {
  if (rec !== 'paused') return;
  if (!audio) {
    try { await startMic(); } catch (e) { banner('No access to a microphone: ' + (e.message || e.name), 'error'); return; }
  }
  runStart = performance.now();
  setRec('rec');
  wantStt = true; reconnects = 0;
  await startStt();
}
async function stop(failed) {
  if (rec !== 'rec' && rec !== 'paused') return;
  elapsedBefore = elapsed();
  setRec('stopping');
  wantStt = false;
  await api.sttStop();
  stopMic();
  await api.audioEnd();
  if (sess && sess.local) {
    // On this PC: wait until everything said has been written down, then look at the speakers again.
    $('partial').textContent = '';
    if (!failed) {
      await api.sttDrain();
      const map = await api.sttRegroup(meeting.id);
      relabel(map);
    }
  } else {
    // Give the last words a moment to arrive.
    await new Promise((r) => setTimeout(r, failed ? 0 : 1800));
    for (let i = 0; i < 9 && !failed && $('partial').textContent; i++) await new Promise((r) => setTimeout(r, 200));
  }
  $('partial').textContent = '';
  lagShown = false;
  meeting.ended = Date.now();
  meeting.durationSec = Math.round(elapsedBefore / 1000);
  setRec(meeting.segments.length ? 'done' : 'idle');
  if (!failed) banner('');
  if (meeting.segments.length || meeting.chat.length || meeting.audioFile) await saveNow();
  else await api.deleteMeeting(meeting.id); // nothing was said: don't leave an empty meeting in the history
  updateSummaryButtons();
  setFocus(false);
  if (!failed && meeting.segments.length) {
    showTab('summary');
    if (!meeting.aiOff) writeSummary();
  }
  setTimeout(popUpdate, 1500); // an update found during the meeting waited until now
}
// After the meeting the PC has heard every voice at length, and can tell them apart better.
function relabel(map) {
  if (!map || typeof map !== 'object') return;
  let n = 0;
  for (const s of meeting.segments) if (s.lid !== undefined && map[s.lid] && map[s.lid] !== s.sp) { s.sp = map[s.lid]; n++; }
  if (n) renderTranscript();
}

// ---------- Claude ----------
function transcriptForAI(fromMs) {
  const out = [];
  const marks = (meeting.marks || []).slice().sort((a, b) => a.t - b.t);
  let k = 0;
  for (const b of blocks()) {
    for (; k < marks.length && marks[k].t < b.t - 1500; k++) if (fromMs === undefined || marks[k].t >= fromMs) out.push(`[${mmss(marks[k].t)}] ★ The user marked this moment as important.`);
    if (fromMs === undefined || b.end >= fromMs) out.push(`[${mmss(b.t)}] ${speakerName(b.sp)}: ${b.text}`);
  }
  for (; k < marks.length; k++) if (fromMs === undefined || marks[k].t >= fromMs) out.push(`[${mmss(marks[k].t)}] ★ The user marked this moment as important.`);
  return out.join('\n');
}
api.onClaudeDelta(({ reqId, text }) => {
  const el = answerEls.get(reqId);
  if (!el) return;
  el._raw = (el._raw || '') + text;
  el.classList.remove('thinking');
  if (el._for && el._for !== meeting) return; // another meeting is on screen now
  el.innerHTML = window.renderMarkdown(el._raw);
  if (el._scroll) el._scroll.scrollTop = el._scroll.scrollHeight;
});
function addUsage(mt, u) {
  if (!u) return;
  const m = mt.usage;
  m.inTok += u.input_tokens || 0; m.outTok += u.output_tokens || 0;
  m.cacheWrite += u.cache_creation_input_tokens || 0; m.cacheRead += u.cache_read_input_tokens || 0;
  renderMeta();
}
// Claude can still be writing for a meeting that is no longer on screen: its answer goes to that meeting.
const working = new Map(); // meeting id -> { mt, n }
function work(mt, d) {
  const w = working.get(mt.id) || { mt, n: 0 };
  w.n += d;
  if (w.n > 0) working.set(mt.id, w); else working.delete(mt.id);
}
async function saveFor(mt) {
  if (mt === meeting) return saveNow();
  if (!mt.deleted) { await api.saveMeeting(mt); if (!$('history').hidden) refreshHistory(); }
}
function renderChat() {
  const chat = $('chat');
  chat.textContent = '';
  for (const c of meeting.chat) {
    const q = document.createElement('div'); q.className = 'q'; q.textContent = c.label || c.q;
    const a = document.createElement('div'); a.className = 'a md'; a.innerHTML = window.renderMarkdown(c.a);
    chat.append(q, a);
  }
  if (!meeting.chat.length || meeting.aiOff) {
    const p = document.createElement('p'); p.className = 'muted';
    p.textContent = meeting.aiOff
      ? 'AI is off for this meeting: nothing from it is sent to Claude. Switch AI on above to ask questions or get a summary.'
      : 'Ask anything about the meeting while it runs, or use the buttons above. Answers come from the transcript so far.';
    chat.append(p);
  }
  chat.scrollTop = chat.scrollHeight;
}
let asking = false;
async function ask(question, label, fromMs) {
  question = (question || '').trim();
  if (!question || asking || meeting.aiOff) return;
  if (!meeting.segments.length && !$('partial').textContent) {
    banner('Nothing has been transcribed yet, so there is nothing to ask about.', 'error');
    return;
  }
  const mt = meeting;
  asking = true; $('askBtn').disabled = true; work(mt, 1);
  if (!meeting.chat.length) $('chat').textContent = '';
  const at = Math.round(elapsed());
  const q = document.createElement('div'); q.className = 'q'; q.textContent = label || question;
  const a = document.createElement('div'); a.className = 'a md thinking';
  $('chat').append(q, a); $('chat').scrollTop = $('chat').scrollHeight;
  const reqId = ++reqSeq;
  a._scroll = $('chat');
  answerEls.set(reqId, a);
  const r = await api.claude({ reqId, kind: 'ask', transcript: transcriptForAI(fromMs), notes: $('notes').value,
    question: fromMs !== undefined ? `${question}\n(The transcript above only covers the last part of the meeting, from [${mmss(fromMs)}].)` : question,
    history: meeting.chat.slice(-6).map((c) => ({ q: c.q, a: c.a })) });
  answerEls.delete(reqId);
  asking = false; $('askBtn').disabled = !!meeting.aiOff; work(mt, -1);
  a.classList.remove('thinking');
  if (r.ok) {
    a.innerHTML = window.renderMarkdown(r.text);
    mt.chat.push({ q: question, label: label || undefined, a: r.text, at });
    addUsage(mt, r.usage); await saveFor(mt);
    if (mt === meeting && !a.isConnected) renderChat(); // opened again meanwhile
  } else { a.classList.add('err'); a.textContent = r.error; }
  $('chat').scrollTop = $('chat').scrollHeight;
}
const summarizing = new Set(); // meetings whose summary is being written
async function writeSummary() {
  const mt = meeting;
  if (summarizing.has(mt) || !mt.segments.length || mt.aiOff) return;
  closeEditor();
  summarizing.add(mt); work(mt, 1);
  updateSummaryButtons();
  const el = $('summary');
  el._raw = ''; el.innerHTML = '<p class="muted">Writing the summary…</p>';
  el._scroll = el; el._for = mt;
  const reqId = ++reqSeq;
  answerEls.set(reqId, el);
  const r = await api.claude({ reqId, kind: 'summary', transcript: transcriptForAI(), notes: $('notes').value });
  answerEls.delete(reqId);
  summarizing.delete(mt); work(mt, -1);
  if (r.ok) {
    mt.summary = r.text;
    // A rewritten summary keeps the action points that were already ticked off.
    for (const [i, l] of mt.summary.split('\n').entries()) {
      const x = TASK.exec(l);
      if (x && x[2] === ' ' && (mt.actionsDone || {})[x[4].trim()]) tickTask(mt, i, true, x[4].trim());
    }
    // Untitled meeting: take the title Claude gave it.
    const t = /^\s*#\s+(.+)$/m.exec(r.text);
    if (t && !mt.title) { mt.title = t[1].trim().slice(0, 120); if (mt === meeting) $('title').value = mt.title; }
    addUsage(mt, r.usage);
    await saveFor(mt);
  } else if (mt === meeting) {
    banner(r.error, 'error');
  }
  if (mt === meeting) renderSummary();
}
function renderSummary() {
  const el = $('summary');
  if (summarizing.has(meeting)) el.innerHTML = '<p class="muted">Writing the summary…</p>';
  else if (meeting.summary) el.innerHTML = window.renderMarkdown(meeting.summary, { tasks: true });
  else if (meeting.aiOff) el.innerHTML = '<p class="muted">AI is off for this meeting, so no summary is written. Switch AI on above to have Claude write one.</p>';
  else el.innerHTML = '<p class="muted">After you press Stop, the summary with decisions and action points is written here automatically. You can also write one in between.</p>';
  updateSummaryButtons();
  drawAi();
}
function updateSummaryButtons() {
  const has = !!meeting.summary;
  const busy = summarizing.has(meeting);
  $('btnSummary').textContent = busy ? 'Writing…' : has ? 'Rewrite' : 'Write summary';
  $('btnSummary').disabled = !meeting.segments.length || busy || !!meeting.aiOff;
  $('btnEditSummary').hidden = !has || busy;
  const saved = meeting.segments.length > 0;
  $('btnCopy').hidden = $('btnExportMd').hidden = $('btnExportDocx').hidden = !saved;
  $('btnDelete').hidden = !saved || live();
  $('btnAudio').hidden = !meeting.audioFile || live();
}

// ---------- history ----------
let historyCache = [];
async function refreshHistory() {
  historyCache = await api.listMeetings();
  drawHistory();
}
function drawHistory() {
  const q = $('search').value.trim().toLowerCase();
  const list = $('historyList');
  list.textContent = '';
  const items = historyCache.filter((h) => !q || q.split(/\s+/).every((w) => h.search.includes(w)));
  for (const h of items) {
    const d = document.createElement('div');
    d.className = 'hitem' + (meeting && h.id === meeting.id ? ' active' : '');
    const b = document.createElement('b'); b.textContent = h.title || 'Untitled meeting';
    const s = document.createElement('span');
    s.textContent = `${new Date(h.started).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' })} · ${Math.max(1, Math.round(h.durationSec / 60))} min`;
    d.append(b, s);
    d.addEventListener('click', () => openMeeting(h.id));
    list.append(d);
  }
  if (!items.length) {
    const p = document.createElement('p'); p.className = 'muted'; p.style.padding = '0 14px';
    p.textContent = q ? 'No meeting matches.' : 'Meetings you record appear here.';
    list.append(p);
  }
}
async function openMeeting(id) {
  if (live() || start.busy) return;
  closeEditor();
  await saveNow();
  const w = working.get(id);
  const m = w ? w.mt : await api.getMeeting(id);
  if (!m || live()) return;
  meeting = w ? w.mt : Object.assign(newMeeting(), m);
  meeting.usage = Object.assign({ sttSec: 0, inTok: 0, cacheWrite: 0, cacheRead: 0, outTok: 0 }, m.usage || {});
  closeActions();
  elapsedBefore = (m.durationSec || 0) * 1000;
  showMeeting();
  setRec('done');
  drawHistory();
}
// Per meeting: AI on (questions and summary through Claude) or off (nothing leaves the PC, with local transcription).
function drawAi() {
  const off = !!meeting.aiOff;
  $('aiOn').checked = !off;
  $('aiLabel').textContent = off ? 'AI off' : 'AI on';
  $('aiSwitch').title = off ? 'Nothing from this meeting is sent to Claude. Switch on for questions and a summary.' : 'Questions and the summary use Claude: the transcript text is sent to it. Switch off to keep this meeting on the PC.';
  for (const b of document.querySelectorAll('.quick button')) b.disabled = off;
  $('askInput').disabled = off; $('askBtn').disabled = off || asking;
  if (off) $('btnSummary').disabled = true;
}
$('aiOn').addEventListener('change', () => {
  meeting.aiOff = !$('aiOn').checked;
  scheduleSave(300);
  renderChat(); renderSummary();
});
function showMeeting() {
  $('title').value = meeting.title || '';
  $('notes').value = meeting.notes || '';
  $('notesBox').open = !!meeting.notes || !meeting.segments.length;
  $('partial').textContent = '';
  renderTranscript(); renderChat(); renderSummary();
}
function startFresh() {
  meeting = newMeeting();
  elapsedBefore = 0;
  showMeeting();
  setRec('idle');
  showTab('ask');
  drawHistory();
}

// ---------- settings ----------
async function openSettings() {
  settings = await api.getSettings();
  $('setEleven').value = ''; $('setClaude').value = '';
  $('elevenHint').textContent = settings.hasElevenKey ? `Saved (${settings.elevenHint}). Leave empty to keep it.` : 'Not set.';
  $('claudeHint').textContent = settings.hasClaudeKey ? `Saved (${settings.claudeHint}). Leave empty to keep it.` : 'Not set.';
  $('setLang').value = settings.language || 'auto';
  $('setAudio').checked = !!settings.keepAudio;
  $('setFocus').checked = settings.autoFocus !== false;
  $('setAi').checked = settings.aiDefault !== false;
  setEngine(settings.sttEngine || 'local');
  drawModels(await api.modelsState());
  $('setName').value = settings.myName || '';
  const sel = $('setMic');
  sel.textContent = '';
  const def = document.createElement('option'); def.value = ''; def.textContent = 'Windows default microphone'; sel.append(def);
  try {
    // Device names are only visible once the app has had mic access.
    let devs = await navigator.mediaDevices.enumerateDevices();
    if (devs.some((d) => d.kind === 'audioinput' && !d.label)) {
      try { const s = await navigator.mediaDevices.getUserMedia({ audio: true }); s.getTracks().forEach((t) => t.stop()); devs = await navigator.mediaDevices.enumerateDevices(); } catch {}
    }
    for (const d of devs.filter((x) => x.kind === 'audioinput' && x.deviceId !== 'default' && x.deviceId !== 'communications')) {
      const o = document.createElement('option'); o.value = d.deviceId; o.textContent = d.label || 'Microphone'; sel.append(o);
    }
  } catch {}
  sel.value = settings.micId || '';
  if (sel.value !== (settings.micId || '')) sel.value = '';
  drawUpdate();
  $('modal').hidden = false;
}
async function saveSettings() {
  const patch = { language: $('setLang').value, keepAudio: $('setAudio').checked, micId: $('setMic').value,
    autoFocus: $('setFocus').checked, myName: $('setName').value.trim().slice(0, 40),
    sttEngine: engineChoice, aiDefault: $('setAi').checked };
  if ($('setEleven').value.trim()) patch.elevenKey = $('setEleven').value.trim();
  if ($('setClaude').value.trim()) patch.claudeKey = $('setClaude').value.trim();
  settings = await api.setSettings(patch);
  $('modal').hidden = true;
  if (bannerKind === 'error' && /API key|speech model/.test($('bannerText').textContent)) banner('');
  setTimeout(popUpdate, 400);
}
// ---------- where the transcription runs ----------
let engineChoice = 'local';
function setEngine(v) {
  engineChoice = v === 'eleven' ? 'eleven' : 'local';
  for (const b of document.querySelectorAll('#setEngine button')) { const on = b.dataset.v === engineChoice; b.classList.toggle('on', on); b.setAttribute('aria-pressed', on); }
  $('engineLocal').hidden = engineChoice !== 'local';
  $('engineEleven').hidden = engineChoice !== 'eleven';
  $('setLangRow').hidden = engineChoice !== 'eleven'; // the PC's model recognises the language by itself
}
document.querySelectorAll('#setEngine button').forEach((b) => b.addEventListener('click', () => setEngine(b.dataset.v)));
const mb = (n) => `${Math.round(n / 1e6)} MB`;
function drawModels(st) {
  if (!st) return;
  $('modelState').textContent = st.ready ? 'Speech model ready on this PC.'
    : st.busy ? `Downloading… ${mb(st.done)} of ${mb(st.total)}`
    : st.error || `Not downloaded yet. About ${mb(st.total)}, once. After that the transcription works without internet.`;
  $('modelBar').hidden = !st.busy;
  $('modelFill').style.width = `${Math.min(100, Math.round((st.done / st.total) * 100))}%`;
  $('modelGet').hidden = st.ready || st.busy;
  $('modelGet').textContent = st.error ? 'Try again' : 'Download the speech model';
  $('modelStop').hidden = !st.busy;
}
api.onModelsProgress((st) => {
  drawModels(st);
  if (st.ready && bannerKind === 'error' && /speech model/.test($('bannerText').textContent)) banner('The speech model is ready. Press Start whenever you like.');
});
$('modelGet').addEventListener('click', async () => drawModels(await api.modelsDownload()));
$('modelStop').addEventListener('click', () => api.modelsCancel());

// ---------- tabs and wiring ----------
function showTab(name) {
  document.querySelectorAll('.tab').forEach((t) => { t.classList.toggle('active', t.dataset.tab === name); t.setAttribute('aria-pressed', t.dataset.tab === name); });
  $('tab-ask').hidden = name !== 'ask';
  $('tab-summary').hidden = name !== 'summary';
}
document.querySelectorAll('.tab').forEach((t) => t.addEventListener('click', () => showTab(t.dataset.tab)));
document.querySelectorAll('.quick button').forEach((b) => b.addEventListener('click', () => {
  if (b.dataset.q === 'catchup') {
    const from = Math.max(0, elapsed() - 10 * 60000);
    ask('Catch me up: what was discussed in this part of the meeting? Give the main points, any decisions, and anything that was asked of me or still needs an answer.', b.textContent, from);
  } else ask(b.dataset.q, b.textContent);
}));
$('askForm').addEventListener('submit', (e) => { e.preventDefault(); const v = $('askInput').value; $('askInput').value = ''; ask(v); });
$('askInput').addEventListener('keydown', (e) => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); $('askForm').requestSubmit(); } });
$('btnStart').addEventListener('click', start);
$('btnPause').addEventListener('click', pause);
$('btnResume').addEventListener('click', resume);
$('btnStop').addEventListener('click', () => stop(false));
$('btnNew').addEventListener('click', async () => { closeEditor(); await saveNow(); startFresh(); });
$('btnHistory').addEventListener('click', () => { closeActions(); $('history').hidden = !$('history').hidden; if (!$('history').hidden) refreshHistory(); });
$('search').addEventListener('input', drawHistory);
$('btnSettings').addEventListener('click', openSettings);
$('setCancel').addEventListener('click', () => { $('modal').hidden = true; setTimeout(popUpdate, 400); });
$('setSave').addEventListener('click', saveSettings);
$('bannerClose').addEventListener('click', () => banner(''));
$('title').addEventListener('input', () => { meeting.title = $('title').value.trim(); scheduleSave(); });
$('notes').addEventListener('input', () => { meeting.notes = $('notes').value; scheduleSave(); });
$('btnSummary').addEventListener('click', writeSummary);
$('btnEditSummary').addEventListener('click', () => {
  const ed = $('summaryEdit');
  if (ed.hidden) {
    edited = meeting;
    ed.value = meeting.summary; ed.hidden = false; $('summary').hidden = true; $('btnEditSummary').textContent = 'Done';
  } else {
    closeEditor(); renderSummary(); saveNow();
  }
});
// Keeps what was typed in the summary editor, with the meeting it belongs to.
let edited = null;
function closeEditor() {
  const ed = $('summaryEdit');
  if (ed.hidden) return;
  if (edited) edited.summary = ed.value;
  ed.hidden = true; $('summary').hidden = false; $('btnEditSummary').textContent = 'Edit';
}
$('btnCopy').addEventListener('click', async () => {
  if (!$('summaryEdit').hidden) meeting.summary = $('summaryEdit').value;
  const text = meeting.summary || transcriptForAI();
  await navigator.clipboard.writeText(text);
  $('btnCopy').textContent = 'Copied'; setTimeout(() => { $('btnCopy').textContent = 'Copy'; }, 1500);
});
const exportAs = async (fmt) => { if (!$('summaryEdit').hidden) meeting.summary = $('summaryEdit').value; await saveNow(); const r = await api.exportMeeting(meeting, fmt); if (r && r.error) banner(r.error, 'error'); };
$('btnExportMd').addEventListener('click', () => exportAs('md'));
$('btnExportDocx').addEventListener('click', () => exportAs('docx'));
$('btnAudio').addEventListener('click', () => api.showAudio(meeting.id));
$('btnDelete').addEventListener('click', async () => {
  const ok = await askConfirm('Delete this meeting?', `"${meeting.title || 'Untitled meeting'}" and its transcript, summary and audio are removed from this PC. This cannot be undone.`, 'Delete');
  if (!ok) return;
  meeting.deleted = true; // an answer that is still being written must not bring it back
  clearTimeout(saveTimer);
  $('summaryEdit').hidden = true; $('summary').hidden = false; $('btnEditSummary').textContent = 'Edit';
  await api.deleteMeeting(meeting.id);
  startFresh();
  refreshHistory();
});
window.addEventListener('beforeunload', () => {
  closeEditor();
  if (!meeting || meeting.deleted || !(meeting.segments.length || meeting.chat.length || meeting.summary)) return;
  meeting.durationSec = Math.round(elapsed() / 1000);
  api.saveMeetingNow(meeting);
});
api.onProblem((t) => banner(t, 'error'));

// ---------- ticking action points ----------
const TASK = /^(\s*[-*]\s+\[)( |x|X)(\]\s+)(.*)$/;
// Ticks an action point in a meeting's summary (the summary is where it lives, so exports show it too).
function tickTask(mt, line, done, text) {
  const lines = (mt.summary || '').split('\n');
  let n = line;
  if (!TASK.test(lines[n] || '') || (text !== undefined && TASK.exec(lines[n])[4].trim() !== text)) {
    n = lines.findIndex((l) => TASK.test(l) && TASK.exec(l)[4].trim() === text); // the summary changed since
  }
  if (n < 0) return false;
  const x = TASK.exec(lines[n]);
  lines[n] = x[1] + (done ? 'x' : ' ') + x[3] + x[4];
  mt.summary = lines.join('\n');
  mt.actionsDone = mt.actionsDone || {};
  if (done) mt.actionsDone[x[4].trim()] = Date.now(); else delete mt.actionsDone[x[4].trim()];
  return true;
}
$('summary').addEventListener('change', async (e) => {
  const box = e.target.closest('input[data-line]');
  if (!box || summarizing.has(meeting)) return;
  if (tickTask(meeting, Number(box.dataset.line), box.checked)) { await saveNow(); renderSummary(); }
});

// ---------- action points from all meetings ----------
let avData = [];   // [{ meeting summary info }]
let avState = 'open';
function parseActions(m) {
  const out = [];
  (m.summary || '').split('\n').forEach((l, line) => {
    const x = TASK.exec(l);
    if (!x) return;
    const text = x[4].trim();
    let rest = text.replace(/\*\*/g, ''), who = '', due = '';
    const c = /^([^:]{1,48}):\s+(.*)$/.exec(rest);
    if (c) { who = c[1].trim(); rest = c[2]; }
    const d = /\s*\(([^()]{1,60})\)\s*$/.exec(rest);
    if (d) { due = d[1].trim(); rest = rest.slice(0, d.index); }
    if (!rest || /^(none recorded|geen)\b/i.test(rest) || /^(none recorded|geen)\b/i.test(text)) return;
    out.push({ mt: m, line, text, who: who || 'Unassigned', what: rest.trim(), due, done: x[2] !== ' ', doneAt: (m.actionsDone || {})[text] });
  });
  return out;
}
async function openActions() {
  closeEditor();
  if (meeting && !live()) await saveNow();
  $('history').hidden = true;
  $('actionsView').hidden = false;
  document.querySelector('.body').classList.add('show-actions');
  $('btnActions').classList.add('on');
  avData = await api.actionMeetings();
  // A meeting on screen, or one Claude is still writing for, is newer than what is on disk.
  for (const mt of [meeting, ...[...working.values()].map((w) => w.mt)]) {
    if (!mt || !mt.summary) continue;
    const at = avData.findIndex((x) => x.id === mt.id);
    const v = { id: mt.id, title: mt.title, started: mt.started, summary: mt.summary, actionsDone: mt.actionsDone || {} };
    if (at >= 0) avData[at] = v; else avData.unshift(v);
  }
  fillWho();
  drawActions();
}
function closeActions() {
  $('actionsView').hidden = true;
  document.querySelector('.body').classList.remove('show-actions');
  $('btnActions').classList.remove('on');
}
function allActions() { return avData.flatMap(parseActions); }
function isMine(a) {
  const me = (settings.myName || '').trim().toLowerCase();
  return !!me && a.who.toLowerCase().split(/\s*(?:,|&|\band\b|\ben\b)\s*/).some((w) => w === me || w.split(/\s+/)[0] === me);
}
function fillWho() {
  const sel = $('avWho'), keep = sel.value;
  sel.textContent = '';
  const add = (v, t) => { const o = document.createElement('option'); o.value = v; o.textContent = t; sel.append(o); };
  add('', 'Everyone');
  if (settings.myName) add('\u0000me', `Mine (${settings.myName})`);
  const counts = new Map();
  for (const a of allActions()) counts.set(a.who, (counts.get(a.who) || 0) + (a.done ? 0 : 1));
  for (const [w, n] of [...counts].sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))) add(w, n ? `${w} (${n} open)` : w);
  sel.value = [...sel.options].some((o) => o.value === keep) ? keep : '';
}
function filteredActions() {
  const who = $('avWho').value, days = Number($('avWhen').value) || 0;
  const q = $('avSearch').value.trim().toLowerCase();
  const since = days ? Date.now() - days * 86400000 : 0;
  return allActions().filter((a) =>
    (avState === 'all' || (avState === 'done') === a.done) &&
    (!who || (who === '\u0000me' ? isMine(a) : a.who === who)) &&
    (!since || (a.mt.started || 0) >= since) &&
    (!q || q.split(/\s+/).every((w) => `${a.text} ${a.mt.title || ''}`.toLowerCase().includes(w))));
}
const dateOf = (t) => t ? new Date(t).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' }) : '';
function groupActions(items) {
  const byWho = $('avGroup').value === 'who';
  const groups = new Map();
  for (const a of items) {
    const k = byWho ? a.who : a.mt.id;
    if (!groups.has(k)) groups.set(k, []);
    groups.get(k).push(a);
  }
  const list = [...groups.values()];
  if (byWho) list.sort((a, b) => (a[0].who === 'Unassigned') - (b[0].who === 'Unassigned') || b.length - a.length);
  return { byWho, list };
}
function drawActions() {
  const list = $('avList');
  list.textContent = '';
  const items = filteredActions();
  const all = allActions();
  const open = all.filter((a) => !a.done).length;
  $('avCount').textContent = all.length ? `· ${open} open of ${all.length}` : '';
  for (const b of ['avCopy', 'avMd', 'avDocx']) $(b).disabled = !items.length;
  if (!items.length) {
    const p = document.createElement('div'); p.className = 'av-empty muted';
    p.textContent = !avData.length ? 'Action points appear here once a meeting has a summary.'
      : !all.length ? 'None of your meeting summaries has action points yet.'
      : avState === 'open' && !$('avWho').value && !$('avSearch').value ? 'Everything is done. Nice.' : 'No action point matches these filters.';
    list.append(p);
    return;
  }
  const { byWho, list: groups } = groupActions(items);
  for (const g of groups) {
    const h = document.createElement('div'); h.className = 'av-group';
    const b = document.createElement('b'); const s = document.createElement('span'); s.className = 'muted small';
    if (byWho) { b.textContent = g[0].who; s.textContent = `${g.filter((a) => !a.done).length} open`; }
    else { b.textContent = g[0].mt.title || 'Untitled meeting'; s.textContent = dateOf(g[0].mt.started); }
    h.append(b, s);
    if (!byWho) {
      const go = document.createElement('button'); go.className = 'link small'; go.textContent = 'Open meeting';
      go.disabled = live(); go.title = live() ? 'Available after the recording' : '';
      go.addEventListener('click', () => openMeeting(g[0].mt.id));
      h.append(go);
    }
    list.append(h);
    for (const a of g) list.append(actionRow(a, byWho));
  }
}
function actionRow(a, byWho) {
  const row = document.createElement('div');
  row.className = 'av-item' + (a.done ? ' done' : '');
  const box = document.createElement('input'); box.type = 'checkbox'; box.checked = a.done;
  box.title = a.done ? 'Mark as open again' : 'Mark as done';
  box.addEventListener('change', () => toggleAction(a, box.checked));
  const what = document.createElement('div'); what.className = 'what';
  if (!byWho) {
    const chip = document.createElement('span'); chip.className = 'spk';
    chip.style.background = 'var(--track)'; chip.style.color = 'var(--ink)';
    if (isMine(a)) { chip.style.background = 'var(--soft)'; chip.style.color = 'var(--acc)'; }
    chip.textContent = a.who;
    what.append(chip);
  }
  what.append(document.createTextNode(a.what));
  if (a.due) { const d = document.createElement('span'); d.className = 'due'; d.textContent = a.due; what.append(d); }
  const from = document.createElement('div'); from.className = 'from';
  if (byWho) {
    const go = document.createElement('button'); go.className = 'link'; go.textContent = a.mt.title || 'Untitled meeting';
    go.title = 'Open this meeting'; go.disabled = live();
    go.addEventListener('click', () => openMeeting(a.mt.id));
    from.append(go, document.createElement('br'));
  }
  from.append(document.createTextNode(a.done && a.doneAt ? `done ${dateOf(a.doneAt)}` : byWho ? dateOf(a.mt.started) : ''));
  row.append(box, what, from);
  return row;
}
async function toggleAction(a, done) {
  // The meeting on screen, or one Claude still writes for, is changed in memory; others on disk.
  const w = working.get(a.mt.id);
  let mt = meeting && meeting.id === a.mt.id ? meeting : w ? w.mt : await api.getMeeting(a.mt.id);
  if (!mt || !tickTask(mt, a.line, done, a.text)) { banner('This action point could not be found in its meeting any more.', 'error'); return openActions(); }
  if (mt === meeting) { await saveNow(); renderSummary(); } else await api.saveMeeting(mt);
  Object.assign(a.mt, { summary: mt.summary, actionsDone: mt.actionsDone });
  fillWho(); drawActions();
}
function actionsMarkdown() {
  const items = filteredActions();
  const { byWho, list: groups } = groupActions(items);
  const out = [`# Action points`, '', `${items.filter((a) => !a.done).length} open, ${items.filter((a) => a.done).length} done · ${dateOf(Date.now())}`, ''];
  for (const g of groups) {
    out.push(byWho ? `## ${g[0].who}` : `## ${g[0].mt.title || 'Untitled meeting'} (${dateOf(g[0].mt.started)})`, '');
    for (const a of g) out.push(`- [${a.done ? 'x' : ' '}] ${byWho ? '' : `**${a.who}**: `}${a.what}${a.due ? ` (${a.due})` : ''}${byWho ? ` · ${a.mt.title || 'Untitled meeting'}, ${dateOf(a.mt.started)}` : ''}`);
    out.push('');
  }
  return out.join('\n');
}
$('btnActions').addEventListener('click', () => { if ($('actionsView').hidden) openActions(); else closeActions(); });
$('avClose').addEventListener('click', closeActions);
document.querySelectorAll('#avState button').forEach((b) => b.addEventListener('click', () => {
  avState = b.dataset.v;
  document.querySelectorAll('#avState button').forEach((x) => { x.classList.toggle('on', x === b); x.setAttribute('aria-pressed', x === b); });
  drawActions();
}));
for (const id of ['avWho', 'avWhen', 'avGroup']) $(id).addEventListener('change', drawActions);
$('avSearch').addEventListener('input', drawActions);
$('avCopy').addEventListener('click', async () => {
  await navigator.clipboard.writeText(actionsMarkdown());
  $('avCopy').textContent = 'Copied'; setTimeout(() => { $('avCopy').textContent = 'Copy'; }, 1500);
});
const exportActions = async (fmt) => { const r = await api.exportActions(actionsMarkdown(), fmt); if (r && r.error) banner(r.error, 'error'); };
$('avMd').addEventListener('click', () => exportActions('md'));
$('avDocx').addEventListener('click', () => exportActions('docx'));

// ---------- focus view and live bar wiring ----------
$('btnFocus').addEventListener('click', () => setFocus(!document.body.classList.contains('focus')));
$('btnFocusExit').addEventListener('click', () => setFocus(false));
$('btnMark').addEventListener('click', markMoment);
$('jump').addEventListener('click', () => { const b = $('transcript'); b.scrollTop = b.scrollHeight; updateJump(); });
$('transcript').addEventListener('scroll', updateJump);
document.addEventListener('keydown', (e) => {
  const modal = !$('modal').hidden || !$('confirm').hidden || !$('updDlg').hidden;
  if (modal) return;
  if (e.ctrlKey && e.shiftKey && e.key.toLowerCase() === 'f') { e.preventDefault(); setFocus(!document.body.classList.contains('focus')); }
  else if (e.ctrlKey && !e.shiftKey && e.key.toLowerCase() === 'm') { e.preventDefault(); markMoment(); }
  else if (e.key === 'Escape' && !renaming) {
    if (!$('actionsView').hidden) closeActions();
    else if (document.body.classList.contains('focus')) setFocus(false);
  }
});

// ---------- updates, laid out like the dance app: a bar at the top, a pop-up once per start, a big button in Settings ----------
const upd = { u: null, busy: false, failed: '', sent: false, popped: false, checked: 0 };
const newer = () => !!(upd.u && upd.u.build && upd.u.latest > upd.u.build);
const SENT = 'Your browser is downloading the installer. Run it when it is done; your meetings and settings stay.';
function agoText() {
  const m = Math.floor((Date.now() - upd.checked) / 6e4);
  return !upd.checked ? 'not checked yet' : m < 1 ? 'checked just now' : m < 60 ? `checked ${m} min ago` : `checked ${new Date(upd.checked).toLocaleString('en-GB', { weekday: 'long', hour: '2-digit', minute: '2-digit' })}`;
}
function drawUpdate() {
  const u = upd.u, have = u && u.build ? u.build : 0;
  $('updBar').hidden = !newer();
  $('updBarText').textContent = upd.sent ? SENT : newer() ? `Build ${u.latest} is ready` : '';
  $('updBar').querySelector('b').textContent = upd.sent ? 'Again' : 'Update now';
  $('updCheck').disabled = upd.busy || (!!u && !u.build);
  $('updCheck').textContent = newer() ? (upd.sent ? 'Download again' : `Update now to build ${u.latest}`) : upd.busy ? 'Checking…' : 'Check for updates';
  $('updState').textContent = u && !u.build ? 'Updates work in the installed app.'
    : newer() ? (upd.sent ? SENT : `You have build ${have}.`)
    : upd.busy ? (have ? `You have build ${have}.` : '')
    : upd.failed ? `${upd.failed}${have ? ` You have build ${have}.` : ''}`
    : have ? `Up to date with build ${have}, ${agoText()}.` : '';
  if (!newer()) return;
  $('updTitle').textContent = `AI Meeting assist build ${u.latest} is ready`;
  $('updHave').textContent = upd.sent ? SENT : `You have build ${have}.`;
  $('updGo').textContent = upd.sent ? 'Download again' : 'Update now';
  $('updLater').textContent = upd.sent ? 'Close' : 'Later';
  const lines = (u.notes || '').split('\n').map((x) => x.trim()).filter((x) => x.startsWith('- '));
  $('updNew').hidden = !lines.length || upd.sent;
  $('updList').replaceChildren(...lines.map((x) => Object.assign(document.createElement('li'), { textContent: x.slice(2) })));
}
// Once per start, never during a recording or on top of something that is open.
function popUpdate() {
  if (!newer() || upd.popped || live() || !$('modal').hidden || !$('confirm').hidden) return;
  upd.popped = true;
  $('updDlg').hidden = false;
}
async function checkUpdate() {
  if (upd.busy) return;
  upd.busy = true; upd.failed = ''; drawUpdate();
  const u = await api.checkUpdate().catch(() => null);
  upd.busy = false;
  if (!u) upd.failed = navigator.onLine ? 'Could not check for updates (GitHub did not answer).' : 'Could not check for updates, because there is no connection.';
  else { if (!upd.u || u.latest !== upd.u.latest) upd.sent = false; upd.u = u; upd.checked = Date.now(); }
  drawUpdate(); popUpdate();
}
function install() {
  if (!newer()) return;
  api.openExternal(upd.u.url);
  upd.sent = true; drawUpdate();
}
$('updCheck').addEventListener('click', () => { if (newer()) install(); else checkUpdate(); });
$('updBar').addEventListener('click', install);
$('updGo').addEventListener('click', () => { install(); });
$('updLater').addEventListener('click', () => { $('updDlg').hidden = true; });
// Back at the window after a while (for instance the next morning): look again.
window.addEventListener('focus', () => { if (Date.now() - upd.checked > 30 * 60e3) checkUpdate(); });
setInterval(() => { if (!$('modal').hidden) drawUpdate(); }, 30e3);

// The window's own title bar follows the chosen theme.
const tellTheme = () => api.theme(document.documentElement.dataset.theme || 'system');
window.addEventListener('lookchange', tellTheme);
tellTheme();

// Anything unexpected shows up in the banner instead of failing silently.
window.addEventListener('unhandledrejection', (e) => { console.error(e.reason); banner('Something went wrong: ' + ((e.reason && e.reason.message) || e.reason), 'error'); });
window.addEventListener('error', (e) => { banner('Something went wrong: ' + e.message, 'error'); });

// ---------- start ----------
(async function init() {
  settings = await api.getSettings();
  const info = await api.info();
  startFresh();
  refreshHistory();
  if (settings.sttEngine !== 'eleven' && !(await api.modelsState()).ready) banner('Welcome. Open Settings to download the speech model (once), so meetings are transcribed on this PC. Add a Claude API key there for questions and summaries.');
  else if (!settings.hasClaudeKey) banner('Add your Claude API key in Settings for questions and summaries. Transcription works without it.');
  setTimeout(checkUpdate, 2500);
})();
