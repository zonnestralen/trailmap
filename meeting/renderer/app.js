// AI Meeting assist: the window. Records the mic, shows the live transcript, runs the side panel.
'use strict';
const $ = (id) => document.getElementById(id);

// ---------- state ----------
let meeting = null;      // the meeting on screen (live or from history)
let rec = 'idle';        // idle | rec | paused | done
let settings = {};
let elapsedBefore = 0;   // ms recorded before the current run (pauses excluded)
let runStart = 0;        // performance.now() at the start of the current run
let sessionOffset = 0;   // ms into the meeting where the current transcription session began
let groups = new Map();  // segment_index of the current session -> segments it produced
let commitIndex = 0;     // our own count of committed segments in this session
let pendingPlain = null; // a committed_transcript still waiting for its timestamped twin
let merges = {};         // speaker id -> speaker id (ElevenLabs merges speakers it split)
let audio = null;        // { stream, ctx, node }
let reconnects = 0;
let wantStt = false;
let saveTimer = null;
let reqSeq = 0;
const answerEls = new Map(); // reqId -> element receiving streamed text

const elapsed = () => elapsedBefore + (rec === 'rec' ? performance.now() - runStart : 0);

function newMeeting() {
  const now = Date.now();
  return { id: String(now), title: '', notes: '', started: now, ended: null, durationSec: 0,
    language: settings.language || 'auto', speakers: {}, segments: [], chat: [], summary: '',
    usage: { sttSec: 0, inTok: 0, cacheWrite: 0, cacheRead: 0, outTok: 0 }, audioFile: null };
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
const PALETTE = [['#e8efff', '#2346a8'], ['#e6f6ec', '#17703b'], ['#fdeee3', '#9a4a12'], ['#f1e9fd', '#6235a8'],
  ['#e3f4f7', '#106173'], ['#fde9f1', '#9c2456'], ['#f4f1df', '#6b5c0c'], ['#eceff3', '#3d4651']];
function speakerColor(sp) {
  const n = /(\d+)$/.exec(sp || '');
  return PALETTE[(n ? Number(n[1]) : 7) % PALETTE.length];
}
function resolve(sp) { let s = sp, guard = 0; while (s && merges[s] && guard++ < 20) s = merges[s]; return s; }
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
  if (!meeting) return;
  // A meeting without any content yet is not worth keeping.
  if (!meeting.segments.length && !meeting.summary && !meeting.chat.length && rec === 'idle') return;
  meeting.durationSec = Math.round(elapsed() / 1000);
  await api.saveMeeting(meeting);
  refreshHistory();
}

// ---------- transcript rendering ----------
function blocks() {
  const out = [];
  for (const s of meeting.segments) {
    const sp = resolve(s.sp);
    const last = out[out.length - 1];
    if (last && last.sp === sp && s.t - last.end < 60000) { last.text += ' ' + s.text; last.end = s.t; }
    else out.push({ sp, t: s.t, end: s.t, text: s.text });
  }
  return out;
}
function renderTranscript() {
  const box = $('transcript');
  const atBottom = box.scrollHeight - box.scrollTop - box.clientHeight < 80;
  const lines = $('lines');
  lines.textContent = '';
  for (const b of blocks()) {
    const row = document.createElement('div');
    row.className = 'line';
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
}
function renameSpeaker(chip, sp) {
  if (!sp) return;
  const input = document.createElement('input');
  input.className = 'spk-input';
  input.value = meeting.speakers[sp] || '';
  input.placeholder = speakerName(sp);
  chip.replaceWith(input);
  input.focus();
  let done = false;
  const finish = (save) => {
    if (done) return; done = true;
    const v = input.value.trim();
    if (save) { if (v) meeting.speakers[sp] = v.slice(0, 40); else delete meeting.speakers[sp]; scheduleSave(300); }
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
  const people = new Set(meeting.segments.map((s) => resolve(s.sp)).filter(Boolean)).size;
  const parts = [];
  if (meeting.started) parts.push(new Date(meeting.started).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' }));
  if (words) parts.push(`${words} words`, `${people} speaker${people === 1 ? '' : 's'}`);
  if (stt + ai > 0) parts.push(`cost so far about $${(stt + ai).toFixed(2)} (transcription $${stt.toFixed(2)}, AI $${ai.toFixed(2)})`);
  $('meta').textContent = parts.join(' · ');
}

// ---------- ElevenLabs events ----------
function wordsToSegments(words, fallbackText) {
  const out = [];
  let cur = null, lastSp = null;
  for (const w of words || []) {
    const sp = w.speaker_id || lastSp;
    if (w.type === 'word') lastSp = sp;
    if (!cur || (w.type === 'word' && sp !== cur.sp)) {
      if (cur && cur.text.trim()) out.push(cur);
      cur = { sp, t: Math.round(sessionOffset + (w.start || 0) * 1000), text: '' };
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
function replaceGroup(index, segs) {
  const old = groups.get(index);
  if (old && old.length) {
    const at = meeting.segments.indexOf(old[0]);
    if (at >= 0) { meeting.segments.splice(at, old.length, ...segs); groups.set(index, segs); return; }
  }
  meeting.segments.push(...segs);
  groups.set(index, segs);
}
function onStt(m) {
  if (!meeting) return;
  switch (m.message_type) {
    case 'session_started':
      reconnects = 0;
      if (bannerKind === 'error') banner('');
      break;
    case 'partial_transcript':
      $('partial').textContent = m.text ? m.text + ' …' : '';
      $('empty').hidden = true;
      break;
    case 'committed_transcript': {
      if (!m.text || !m.text.trim()) break;
      const segs = wordsToSegments(null, m.text);
      pendingPlain = commitIndex;
      replaceGroup(commitIndex++, segs);
      $('partial').textContent = '';
      renderTranscript(); scheduleSave();
      break;
    }
    case 'committed_transcript_with_timestamps': {
      const segs = wordsToSegments(m.words, m.text);
      if (!segs.length) break;
      // Same segment as the plain commit that came just before: upgrade it with words and speakers.
      if (pendingPlain !== null) { replaceGroup(pendingPlain, segs); pendingPlain = null; }
      else replaceGroup(commitIndex++, segs);
      $('partial').textContent = '';
      renderTranscript(); scheduleSave();
      break;
    }
    case 'diarized_transcript': {
      const segs = wordsToSegments(m.words, m.text);
      if (segs.length && Number.isInteger(m.segment_index)) { replaceGroup(m.segment_index, segs); renderTranscript(); scheduleSave(); }
      break;
    }
    case 'speakers_merged':
      if (m.from_speaker_id && m.to_speaker_id && m.from_speaker_id !== m.to_speaker_id) {
        merges[m.from_speaker_id] = m.to_speaker_id;
        for (const s of meeting.segments) if (s.sp === m.from_speaker_id) s.sp = m.to_speaker_id;
        if (meeting.speakers[m.from_speaker_id] && !meeting.speakers[m.to_speaker_id]) meeting.speakers[m.to_speaker_id] = meeting.speakers[m.from_speaker_id];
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
  if (s.state === 'error') banner(s.error, 'error');
  if (s.state === 'closed' && wantStt && rec === 'rec') {
    // Long meetings: the service ends a session after a while; carry on in a new one.
    if (reconnects++ < 20) setTimeout(() => { if (wantStt && rec === 'rec') startStt(); }, Math.min(8000, 800 * reconnects));
    else banner('Lost the connection to ElevenLabs. Check the internet connection, then press Pause and Resume.', 'error');
  }
});
async function startStt() {
  sessionOffset = elapsed();
  groups = new Map(); commitIndex = 0; pendingPlain = null;
  const r = await api.sttStart({ meetingId: meeting.id, language: meeting.language });
  if (!r.ok) { banner(r.error, 'error'); wantStt = false; }
  return r.ok;
}

// ---------- microphone ----------
async function startMic() {
  const constraints = { audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true, channelCount: 1 } };
  if (settings.micId) constraints.audio.deviceId = { exact: settings.micId };
  let stream;
  try { stream = await navigator.mediaDevices.getUserMedia(constraints); }
  catch (e) {
    if (settings.micId) { delete constraints.audio.deviceId; stream = await navigator.mediaDevices.getUserMedia(constraints); }
    else throw e;
  }
  const ctx = new AudioContext();
  await ctx.audioWorklet.addModule('pcm-worklet.js');
  const src = ctx.createMediaStreamSource(stream);
  const node = new AudioWorkletNode(ctx, 'pcm-worklet');
  const sink = ctx.createGain(); sink.gain.value = 0; // keep the graph running without playing anything
  node.port.onmessage = (e) => {
    if (rec !== 'rec') return;
    api.sttAudio(e.data.pcm);
    meeting.usage.sttSec = (meeting.usage.sttSec || 0) + 0.1;
    $('meterFill').style.width = Math.min(100, Math.round(Math.sqrt(e.data.level) * 120)) + '%';
  };
  src.connect(node); node.connect(sink); sink.connect(ctx.destination);
  audio = { stream, ctx, node };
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
  const st = $('status');
  st.className = 'status ' + (state === 'rec' ? 'rec' : state === 'paused' ? 'paused' : state === 'done' ? 'done' : 'idle');
  $('statusText').textContent = { idle: 'Ready', rec: 'Recording', paused: 'Paused', done: 'Ended' }[state];
  $('btnStart').hidden = state !== 'idle';
  $('btnPause').hidden = state !== 'rec';
  $('btnResume').hidden = state !== 'paused';
  $('btnStop').hidden = !(state === 'rec' || state === 'paused');
  $('btnNew').hidden = state !== 'done';
  $('btnHistory').disabled = state === 'rec' || state === 'paused';
  clearInterval(tick);
  const showTime = () => { $('timer').textContent = state === 'idle' ? '' : mmss(state === 'done' ? (meeting.durationSec || 0) * 1000 : elapsed()); };
  showTime();
  if (state === 'rec') tick = setInterval(showTime, 500);
  if (state !== 'idle') $('history').hidden = true;
}

async function start() {
  settings = await api.getSettings();
  if (!settings.hasElevenKey || !settings.hasClaudeKey) {
    openSettings();
    banner('Add your ElevenLabs and Claude API keys first. They are stored encrypted on this PC.', 'error');
    return;
  }
  meeting.title = $('title').value.trim() || meeting.title;
  meeting.notes = $('notes').value;
  meeting.started = Date.now();
  meeting.language = settings.language || 'auto';
  try { await startMic(); }
  catch (e) { banner('No access to a microphone: ' + (e.message || e.name) + '. Check Settings and Windows privacy settings.', 'error'); return; }
  if (settings.keepAudio) { await api.audioBegin(meeting.id); meeting.audioFile = meeting.id + '.wav'; }
  elapsedBefore = 0; runStart = performance.now(); merges = {};
  setRec('rec');
  wantStt = true; reconnects = 0;
  if (!(await startStt())) { await stop(true); return; }
  banner('Recording. Tell the people in the room that this meeting is being transcribed.');
  saveNow();
}
async function pause() {
  elapsedBefore = elapsed();
  setRec('paused');
  wantStt = false;
  await api.sttStop();
  $('partial').textContent = '';
  $('meterFill').style.width = '0';
  saveNow();
}
async function resume() {
  runStart = performance.now();
  setRec('rec');
  wantStt = true; reconnects = 0;
  await startStt();
}
async function stop(failed) {
  if (rec === 'rec') elapsedBefore = elapsed();
  wantStt = false;
  await api.sttStop();
  stopMic();
  if (settings.keepAudio) await api.audioEnd();
  // Give the last words a moment to arrive.
  await new Promise((r) => setTimeout(r, failed ? 0 : 1800));
  $('partial').textContent = '';
  meeting.ended = Date.now();
  meeting.durationSec = Math.round(elapsedBefore / 1000);
  setRec(meeting.segments.length ? 'done' : 'idle');
  banner('');
  await saveNow();
  updateSummaryButtons();
  if (!failed && meeting.segments.length) { showTab('summary'); writeSummary(); }
}

// ---------- Claude ----------
function transcriptForAI(fromMs) {
  return blocks().filter((b) => fromMs === undefined || b.end >= fromMs)
    .map((b) => `[${mmss(b.t)}] ${speakerName(b.sp)}: ${b.text}`).join('\n');
}
api.onClaudeDelta(({ reqId, text }) => {
  const el = answerEls.get(reqId);
  if (!el) return;
  el._raw = (el._raw || '') + text;
  el.classList.remove('thinking');
  el.innerHTML = window.renderMarkdown(el._raw);
  if (el._scroll) el._scroll.scrollTop = el._scroll.scrollHeight;
});
function addUsage(u) {
  if (!u) return;
  const m = meeting.usage;
  m.inTok += u.input_tokens || 0; m.outTok += u.output_tokens || 0;
  m.cacheWrite += u.cache_creation_input_tokens || 0; m.cacheRead += u.cache_read_input_tokens || 0;
  renderMeta();
}
function renderChat() {
  const chat = $('chat');
  chat.textContent = '';
  for (const c of meeting.chat) {
    const q = document.createElement('div'); q.className = 'q'; q.textContent = c.label || c.q;
    const a = document.createElement('div'); a.className = 'a md'; a.innerHTML = window.renderMarkdown(c.a);
    chat.append(q, a);
  }
  if (!meeting.chat.length) {
    const p = document.createElement('p'); p.className = 'muted';
    p.textContent = 'Ask anything about the meeting while it runs, or use the buttons above. Answers come from the transcript so far.';
    chat.append(p);
  }
  chat.scrollTop = chat.scrollHeight;
}
let asking = false;
async function ask(question, label, fromMs) {
  question = (question || '').trim();
  if (!question || asking) return;
  if (!meeting.segments.length && !$('partial').textContent) {
    banner('Nothing has been transcribed yet, so there is nothing to ask about.', 'error');
    return;
  }
  asking = true; $('askBtn').disabled = true;
  if (!meeting.chat.length) $('chat').textContent = '';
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
  asking = false; $('askBtn').disabled = false;
  a.classList.remove('thinking');
  if (r.ok) {
    a.innerHTML = window.renderMarkdown(r.text);
    meeting.chat.push({ q: question, label: label || undefined, a: r.text, at: Math.round(elapsed()) });
    addUsage(r.usage); scheduleSave(300);
  } else { a.classList.add('err'); a.textContent = r.error; }
  $('chat').scrollTop = $('chat').scrollHeight;
}
let summarizing = false;
async function writeSummary() {
  if (summarizing || !meeting.segments.length) return;
  summarizing = true;
  $('btnSummary').disabled = true; $('btnSummary').textContent = 'Writing…';
  $('summaryEdit').hidden = true; $('summary').hidden = false;
  const el = $('summary');
  el._raw = ''; el.innerHTML = '<p class="muted">Writing the summary…</p>';
  el._scroll = el;
  const reqId = ++reqSeq;
  answerEls.set(reqId, el);
  const r = await api.claude({ reqId, kind: 'summary', transcript: transcriptForAI(), notes: $('notes').value });
  answerEls.delete(reqId);
  summarizing = false; $('btnSummary').disabled = false; $('btnSummary').textContent = meeting.summary ? 'Rewrite' : 'Write summary';
  if (r.ok) {
    meeting.summary = r.text;
    // Untitled meeting: take the title Claude gave it.
    const t = /^\s*#\s+(.+)$/m.exec(r.text);
    if (t && !meeting.title) { meeting.title = t[1].trim().slice(0, 120); $('title').value = meeting.title; }
    addUsage(r.usage);
    await saveNow();
  } else {
    banner(r.error, 'error');
  }
  renderSummary();
}
function renderSummary() {
  const el = $('summary');
  if (meeting.summary) el.innerHTML = window.renderMarkdown(meeting.summary);
  else el.innerHTML = '<p class="muted">After you press Stop, the summary with decisions and action points is written here automatically. You can also write one in between.</p>';
  updateSummaryButtons();
}
function updateSummaryButtons() {
  const has = !!meeting.summary;
  $('btnSummary').textContent = has ? 'Rewrite' : 'Write summary';
  $('btnSummary').disabled = !meeting.segments.length || summarizing;
  $('btnEditSummary').hidden = !has;
  const saved = meeting.segments.length > 0;
  $('btnCopy').hidden = $('btnExportMd').hidden = $('btnExportDocx').hidden = !saved;
  $('btnDelete').hidden = !saved || rec === 'rec' || rec === 'paused';
  $('btnAudio').hidden = !meeting.audioFile || rec === 'rec' || rec === 'paused';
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
  if (rec === 'rec' || rec === 'paused') return;
  await saveNow();
  const m = await api.getMeeting(id);
  if (!m) return;
  meeting = Object.assign(newMeeting(), m);
  meeting.usage = Object.assign({ sttSec: 0, inTok: 0, cacheWrite: 0, cacheRead: 0, outTok: 0 }, m.usage || {});
  elapsedBefore = (m.durationSec || 0) * 1000;
  merges = {};
  showMeeting();
  setRec('done');
  drawHistory();
}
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
  $('modal').hidden = false;
}
async function saveSettings() {
  const patch = { language: $('setLang').value, keepAudio: $('setAudio').checked, micId: $('setMic').value };
  if ($('setEleven').value.trim()) patch.elevenKey = $('setEleven').value.trim();
  if ($('setClaude').value.trim()) patch.claudeKey = $('setClaude').value.trim();
  settings = await api.setSettings(patch);
  $('modal').hidden = true;
  if (settings.hasElevenKey && settings.hasClaudeKey) banner('');
}

// ---------- tabs and wiring ----------
function showTab(name) {
  document.querySelectorAll('.tab').forEach((t) => t.classList.toggle('active', t.dataset.tab === name));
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
$('btnNew').addEventListener('click', async () => { await saveNow(); startFresh(); });
$('btnHistory').addEventListener('click', () => { $('history').hidden = !$('history').hidden; if (!$('history').hidden) refreshHistory(); });
$('search').addEventListener('input', drawHistory);
$('btnSettings').addEventListener('click', openSettings);
$('setCancel').addEventListener('click', () => { $('modal').hidden = true; });
$('setSave').addEventListener('click', saveSettings);
$('bannerClose').addEventListener('click', () => banner(''));
$('title').addEventListener('input', () => { meeting.title = $('title').value.trim(); scheduleSave(); });
$('notes').addEventListener('input', () => { meeting.notes = $('notes').value; scheduleSave(); });
$('btnSummary').addEventListener('click', writeSummary);
$('btnEditSummary').addEventListener('click', () => {
  const ed = $('summaryEdit');
  if (ed.hidden) {
    ed.value = meeting.summary; ed.hidden = false; $('summary').hidden = true; $('btnEditSummary').textContent = 'Done';
  } else {
    meeting.summary = ed.value; ed.hidden = true; $('summary').hidden = false; $('btnEditSummary').textContent = 'Edit';
    renderSummary(); saveNow();
  }
});
$('btnCopy').addEventListener('click', async () => {
  const text = meeting.summary || transcriptForAI();
  await navigator.clipboard.writeText(text);
  $('btnCopy').textContent = 'Copied'; setTimeout(() => { $('btnCopy').textContent = 'Copy'; }, 1500);
});
const exportAs = async (fmt) => { await saveNow(); const r = await api.exportMeeting(meeting, fmt); if (r && r.error) banner(r.error, 'error'); };
$('btnExportMd').addEventListener('click', () => exportAs('md'));
$('btnExportDocx').addEventListener('click', () => exportAs('docx'));
$('btnAudio').addEventListener('click', () => api.showAudio(meeting.id));
$('btnDelete').addEventListener('click', async () => {
  const ok = await askConfirm('Delete this meeting?', `"${meeting.title || 'Untitled meeting'}" and its transcript, summary and audio are removed from this PC. This cannot be undone.`, 'Delete');
  if (!ok) return;
  await api.deleteMeeting(meeting.id);
  startFresh();
  refreshHistory();
});
window.addEventListener('beforeunload', () => { if (meeting && meeting.segments.length) api.saveMeeting(meeting); });

// ---------- update pop-up (once per launch) ----------
async function checkUpdate() {
  const u = await api.checkUpdate();
  if (!u || !u.build || u.latest <= u.build) return;
  $('updText').textContent = `AI Meeting assist build ${u.latest} is ready (you have ${u.build}). Download the installer and run it; your meetings and settings stay.`;
  $('upd').hidden = false;
  $('updGo').onclick = () => { api.openExternal(u.url); $('upd').hidden = true; };
  $('updLater').onclick = () => { $('upd').hidden = true; };
}

// Anything unexpected shows up in the banner instead of failing silently.
window.addEventListener('unhandledrejection', (e) => { console.error(e.reason); banner('Something went wrong: ' + ((e.reason && e.reason.message) || e.reason), 'error'); });
window.addEventListener('error', (e) => { banner('Something went wrong: ' + e.message, 'error'); });

// ---------- start ----------
(async function init() {
  settings = await api.getSettings();
  const info = await api.info();
  $('version').textContent = `AI Meeting assist build ${info.build || 'dev'}`;
  startFresh();
  refreshHistory();
  if (!settings.hasElevenKey || !settings.hasClaudeKey) banner('Welcome. Open Settings (⚙) to add your ElevenLabs and Claude API keys before the first meeting.');
  setTimeout(checkUpdate, 2500);
})();
