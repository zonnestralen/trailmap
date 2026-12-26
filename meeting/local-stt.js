// Transcription on this PC: speech detection (Silero VAD), speech to text (NVIDIA Parakeet TDT 0.6B v3,
// 25 European languages, Dutch and English included) and who is speaking (speaker embeddings),
// all through sherpa-onnx. No sound leaves the computer.
// It sends the same kind of messages as ElevenLabs does, so the window treats both alike.
'use strict';

const path = require('path');
const fs = require('fs');

const RATE = 16000;
const WINDOW = 512; // samples per VAD step (Silero)

// The models, downloaded once into the app's data folder. Sizes are what is downloaded.
const MODELS = {
  asr: {
    dir: 'sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8',
    url: 'https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2',
    bytes: 488140948, archive: true,
    files: ['encoder.int8.onnx', 'encoder.int8.weights', 'decoder.int8.onnx', 'joiner.int8.onnx', 'tokens.txt'],
  },
  vad: {
    file: 'silero_vad.onnx',
    url: 'https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx',
    bytes: 643854,
  },
  speaker: {
    file: '3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx',
    url: 'https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx',
    bytes: 29596979,
  },
};
function modelsReady(root) {
  const a = MODELS.asr;
  return a.files.every((f) => fs.existsSync(path.join(root, a.dir, f)))
    && fs.existsSync(path.join(root, MODELS.vad.file)) && fs.existsSync(path.join(root, MODELS.speaker.file));
}

// ---------- who is speaking ----------
function norm(v) {
  let n = 0;
  for (const x of v) n += x * x;
  n = Math.sqrt(n) || 1;
  const out = new Float32Array(v.length);
  for (let i = 0; i < v.length; i++) out[i] = v[i] / n;
  return out;
}
function cos(a, b) { let s = 0; for (let i = 0; i < a.length; i++) s += a[i] * b[i]; return s; }
function mean(list) {
  const out = new Float32Array(list[0].length);
  for (const v of list) for (let i = 0; i < v.length; i++) out[i] += v[i];
  return norm(out);
}
// Live: each new piece of speech goes to the most similar voice so far, or becomes a new voice.
class Voices {
  constructor(newAt) { this.list = []; this.newAt = newAt; }
  assign(emb, long) {
    let best = -1, sim = -2;
    this.list.forEach((v, i) => { const s = cos(emb, v.c); if (s > sim) { sim = s; best = i; } });
    // Short bits of speech say too little about the voice to start a new speaker.
    if (best >= 0 && (sim >= this.newAt || !long)) {
      const v = this.list[best];
      if (long) { v.n++; for (let i = 0; i < emb.length; i++) v.sum[i] += emb[i]; v.c = norm(v.sum); }
      return best;
    }
    this.list.push({ sum: Float32Array.from(emb), c: emb, n: 1 });
    return this.list.length - 1;
  }
}
// After the meeting: group all pieces of speech again, now that every voice has been heard at length.
// Average-linkage clustering of the longer pieces; the short ones join the closest group.
function regroup(segs, joinAt) {
  const long = segs.filter((s) => s.emb && s.long);
  if (long.length < 2) return null;
  let groups = long.map((s) => ({ items: [s], c: s.emb }));
  // Pairwise average similarity, updated as groups merge.
  for (;;) {
    let bi = -1, bj = -1, bs = -2;
    for (let i = 0; i < groups.length; i++) {
      for (let j = i + 1; j < groups.length; j++) {
        let s = 0;
        for (const a of groups[i].items) for (const b of groups[j].items) s += cos(a.emb, b.emb);
        s /= groups[i].items.length * groups[j].items.length;
        if (s > bs) { bs = s; bi = i; bj = j; }
      }
    }
    if (bi < 0 || bs < joinAt) break;
    groups[bi].items.push(...groups[bj].items);
    groups.splice(bj, 1);
    if (groups.length === 1) break;
  }
  for (const g of groups) g.c = mean(g.items.map((s) => s.emb));
  // Keep the numbers people already saw: each group takes the live label most of its speech had.
  const taken = new Set(), label = new Map();
  const bySize = groups.slice().sort((a, b) => dur(b.items) - dur(a.items));
  for (const g of bySize) {
    const votes = new Map();
    for (const s of g.items) votes.set(s.sp, (votes.get(s.sp) || 0) + s.dur);
    const pick = [...votes].sort((a, b) => b[1] - a[1]).map((x) => x[0]).find((x) => !taken.has(x));
    let sp = pick;
    if (sp === undefined) { sp = 0; while (taken.has(sp) || segs.some((s) => s.sp === sp && !g.items.includes(s))) sp++; }
    taken.add(sp); label.set(g, sp);
  }
  const map = {};
  for (const s of segs) {
    let g = groups.find((x) => x.items.includes(s));
    if (!g && s.emb) g = groups.reduce((a, b) => (cos(s.emb, a.c) >= cos(s.emb, b.c) ? a : b));
    if (g) map[s.lid] = label.get(g);
  }
  return map;
}
function dur(items) { return items.reduce((n, s) => n + s.dur, 0); }

// ---------- turns within a long piece of speech ----------
// Frames of 20 ms; a pause is at least 0.25 s clearly quieter than the speech around it.
function splitAtPauses(x) {
  const F = 320, n = Math.floor(x.length / F);
  if (x.length < 4 * RATE) return [[0, x.length]];
  const e = new Float32Array(n);
  for (let i = 0; i < n; i++) { let s = 0; for (let k = i * F; k < (i + 1) * F; k++) s += x[k] * x[k]; e[i] = 10 * Math.log10(s / F + 1e-10); }
  const sm = new Float32Array(n);
  for (let i = 0; i < n; i++) { let s = 0, c = 0; for (let k = Math.max(0, i - 2); k <= Math.min(n - 1, i + 2); k++) { s += e[k]; c++; } sm[i] = s / c; }
  const sorted = Array.from(sm).sort((a, b) => a - b);
  const floor = sorted[Math.floor(n * 0.1)], loud = sorted[Math.floor(n * 0.7)];
  if (loud - floor < 8) return [[0, x.length]]; // no clear quiet moments
  const quiet = floor + (loud - floor) * 0.3;
  const cuts = [];
  let runStart = -1;
  for (let i = 0; i <= n; i++) {
    const q = i < n && sm[i] < quiet;
    if (q && runStart < 0) runStart = i;
    if (!q && runStart >= 0) {
      if (i - runStart >= 12 && runStart > 0 && i < n) cuts.push(Math.round((runStart + i) / 2) * F);
      runStart = -1;
    }
  }
  const out = [];
  let from = 0;
  for (const c of cuts) if (c - from >= 0.6 * RATE && x.length - c >= 0.6 * RATE) { out.push([from, c]); from = c; }
  out.push([from, x.length]);
  return out;
}

// ---------- the engine ----------
class Engine {
  constructor(sherpa, root, emit, opts = {}) {
    this.emit = emit;
    const threads = opts.threads || 4;
    const a = path.join(root, MODELS.asr.dir);
    this.asr = new sherpa.OfflineRecognizer({
      featConfig: { sampleRate: RATE, featureDim: 80 },
      modelConfig: {
        transducer: { encoder: path.join(a, 'encoder.int8.onnx'), decoder: path.join(a, 'decoder.int8.onnx'), joiner: path.join(a, 'joiner.int8.onnx') },
        tokens: path.join(a, 'tokens.txt'), modelType: 'nemo_transducer', numThreads: threads, debug: 0,
      },
      decodingMethod: 'greedy_search',
    });
    this.vadConfig = {
      sileroVad: { model: path.join(root, MODELS.vad.file), threshold: 0.5, minSilenceDuration: 0.45, minSpeechDuration: 0.25, maxSpeechDuration: 18, windowSize: WINDOW },
      sampleRate: RATE, numThreads: 1, debug: 0,
    };
    this.sherpa = sherpa;
    this.spk = new sherpa.SpeakerEmbeddingExtractor({ model: path.join(root, MODELS.speaker.file), numThreads: 2, debug: 0 });
    this.newVoiceAt = opts.newVoiceAt || 0.45;
    this.joinAt = opts.joinAt || 0.5;
    this.slowMs = opts.slowMs || 0;
    this.meetingId = null;
    this.jobs = [];
    this.busy = false;
    this.sid = null;
  }
  // A session is one stretch of recording (Start, or Resume after a pause). Speakers carry on within a meeting.
  start(sid, meetingId) {
    if (meetingId !== this.meetingId) { this.meetingId = meetingId; this.voices = new Voices(this.newVoiceAt); this.segs = []; this.lid = 0; }
    this.sid = sid;
    this.vad = new this.sherpa.Vad(this.vadConfig, 60);
    this.pendingIn = new Float32Array(0);
    this.total = 0;          // samples given to the VAD this session
    this.recent = [];        // the last 20 s, for partial text
    this.speechFrom = -1;
    this.lastPartial = 0;
    this.emit({ type: 'event', sid, m: { message_type: 'session_started', session_id: `local-${sid}` } });
    this.emit({ type: 'status', sid, state: 'open', backlogMs: 0 });
  }
  audio(int16) {
    if (this.sid === null) return;
    const f = new Float32Array(int16.length);
    for (let i = 0; i < int16.length; i++) f[i] = int16[i] / 32768;
    let buf = f;
    if (this.pendingIn.length) { buf = new Float32Array(this.pendingIn.length + f.length); buf.set(this.pendingIn); buf.set(f, this.pendingIn.length); }
    let i = 0;
    for (; i + WINDOW <= buf.length; i += WINDOW) {
      const w = buf.subarray(i, i + WINDOW);
      this.vad.acceptWaveform(w);
      this.total += WINDOW;
      this.recent.push(Float32Array.from(w));
      if (this.recent.length > (20 * RATE) / WINDOW) this.recent.shift();
      if (this.vad.isDetected()) { if (this.speechFrom < 0) this.speechFrom = this.total - Math.round(0.5 * RATE); }
      this.collect();
    }
    this.pendingIn = buf.slice(i);
    this.maybePartial();
  }
  collect() {
    while (!this.vad.isEmpty()) {
      const seg = this.vad.front(false);
      this.vad.pop();
      // Speech detection starts a little late: give the first word back a quarter of a second before it.
      const pre = this.earlier(seg.start - Math.round(0.25 * RATE), seg.start);
      // In a noisy or echoing room speech detection can run several turns together: split at the quiet moments.
      splitAtPauses(seg.samples).forEach(([from, to], k) => {
        let x = seg.samples.subarray(from, to), start = seg.start + from;
        if (k === 0 && pre.length) { const y = new Float32Array(pre.length + x.length); y.set(pre); y.set(x, pre.length); x = y; start -= pre.length; }
        this.jobs.push({ sid: this.sid, samples: Float32Array.from(x), start, lid: this.lid++ });
      });
      this.speechFrom = this.vad.isDetected() ? this.total - Math.round(0.3 * RATE) : -1;
    }
    this.run();
  }
  // Seconds of speech waiting to be written down, the piece being worked on included.
  // Sound from the last 20 seconds, by sample number (as counted for the VAD).
  earlier(from, to) {
    const first = this.total - this.recent.length * WINDOW;
    from = Math.max(from, first, 0);
    if (to <= from) return new Float32Array(0);
    const out = new Float32Array(to - from);
    for (let i = Math.floor((from - first) / WINDOW); i < this.recent.length; i++) {
      const at = first + i * WINDOW;
      if (at >= to) break;
      const c = this.recent[i];
      const a = Math.max(from, at), b = Math.min(to, at + WINDOW);
      out.set(c.subarray(a - at, b - at), a - from);
    }
    return out;
  }
  backlogSec() { return this.jobs.reduce((n, j) => n + (j.partial ? 0 : j.samples.length), this.current || 0) / RATE; }
  maybePartial() {
    // Text that is still being spoken, about once a second, only when nothing else is waiting.
    if (this.busy || this.jobs.length || this.speechFrom < 0 || !this.vad.isDetected()) return;
    const now = Date.now();
    if (now - this.lastPartial < 1000) return;
    const n = Math.min(this.total - this.speechFrom, 15 * RATE);
    if (n < 0.6 * RATE) return;
    this.lastPartial = now;
    const chunks = Math.ceil(n / WINDOW);
    const tail = this.recent.slice(-chunks);
    const buf = new Float32Array(tail.length * WINDOW);
    tail.forEach((c, k) => buf.set(c, k * WINDOW));
    this.jobs.push({ sid: this.sid, samples: buf, partial: true });
    this.run();
  }
  async run() {
    if (this.busy) return;
    this.busy = true;
    try {
      while (this.jobs.length) {
        const j = this.jobs.shift();
        this.current = j.partial ? 0 : j.samples.length;
        if (j.partial && this.jobs.length) continue; // old news: a finished piece is waiting
        const s = this.asr.createStream();
        s.acceptWaveform({ samples: j.samples, sampleRate: RATE });
        await this.asr.decodeAsync(s);
        if (this.slowMs) await new Promise((r) => setTimeout(r, this.slowMs * (j.samples.length / RATE))); // test hook: a slow PC
        const text = (this.asr.getResult(s).text || '').trim();
        if (j.partial) {
          if (text && j.sid === this.sid && this.speechFrom >= 0) this.emit({ type: 'event', sid: j.sid, m: { message_type: 'partial_transcript', text } });
          continue;
        }
        this.current = 0;
        this.final(j, text);
        const lag = this.backlogSec();
        this.emit({ type: 'lag', sid: j.sid, sec: lag });
      }
    } catch (e) {
      this.emit({ type: 'status', sid: this.sid, state: 'error', error: 'Local transcription failed: ' + e.message });
    } finally {
      this.busy = false;
    }
    if (this.drainWaiter && !this.jobs.length) { const w = this.drainWaiter; this.drainWaiter = null; w(); }
  }
  final(j, text) {
    const sec = j.samples.length / RATE;
    if (!text || /^[\s.,!?…-]*$/.test(text)) { this.emit({ type: 'event', sid: j.sid, m: { message_type: 'committed_transcript', segment_index: j.lid, text: '' } }); return; }
    let emb = null;
    try {
      const st = this.spk.createStream();
      st.acceptWaveform({ samples: j.samples, sampleRate: RATE });
      st.inputFinished();
      if (this.spk.isReady(st)) emb = norm(this.spk.compute(st, false));
    } catch {}
    const long = sec >= 1.2;
    const prev = this.segs[this.segs.length - 1];
    const sp = emb ? this.voices.assign(emb, long) : prev ? prev.sp : 0;
    this.segs.push({ lid: j.lid, emb, long, dur: sec, sp });
    const start = j.start / RATE, end = start + sec;
    this.emit({ type: 'event', sid: j.sid, m: {
      message_type: 'committed_transcript', segment_index: j.lid, text,
      words: [{ text, start, end, type: 'word', speaker_id: `speaker_${sp}` }],
    } });
  }
  // End of a stretch of recording: what is still being said becomes a last piece.
  stop() {
    if (this.sid === null || !this.vad) return;
    if (this.pendingIn.length) { const pad = new Float32Array(WINDOW); pad.set(this.pendingIn.subarray(0, WINDOW)); this.vad.acceptWaveform(pad); this.total += WINDOW; this.pendingIn = new Float32Array(0); }
    this.vad.flush();
    this.collect();
    this.speechFrom = -1;
    this.sid = null;
  }
  drain() { return new Promise((res) => { if (!this.jobs.length && !this.busy) res(); else this.drainWaiter = res; }); }
  // After the meeting: better speaker labels, as { segment number: speaker number } for what changed.
  regroup(meetingId) {
    if (meetingId !== this.meetingId || !this.segs) return {};
    const map = regroup(this.segs, this.joinAt) || {};
    const changed = {};
    for (const s of this.segs) if (map[s.lid] !== undefined && map[s.lid] !== s.sp) { changed[s.lid] = `speaker_${map[s.lid]}`; s.sp = map[s.lid]; }
    return changed;
  }
}

module.exports = { Engine, MODELS, modelsReady, regroup, Voices, splitAtPauses };
