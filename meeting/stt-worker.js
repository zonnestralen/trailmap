// Runs the transcription on this PC in a process of its own, so the window stays smooth
// and a problem in the speech models cannot take the app down.
'use strict';

const port = process.parentPort;
let engine = null;
const emit = (m) => port.postMessage(m);

port.on('message', async (e) => {
  const m = e.data || {};
  try {
    switch (m.type) {
      case 'load': {
        if (engine) { emit({ type: 'loaded' }); break; }
        const sherpa = require('sherpa-onnx-node');
        const { Engine } = require('./local-stt');
        const t = Date.now();
        engine = new Engine(sherpa, m.root, emit, { threads: m.threads, slowMs: Number(process.env.MEETING_STT_SLOW) || 0 });
        emit({ type: 'loaded', ms: Date.now() - t });
        break;
      }
      case 'start': engine.start(m.sid, m.meetingId); break;
      case 'audio': if (engine) engine.audio(new Int16Array(m.pcm)); break;
      case 'stop': if (engine) engine.stop(); break;
      case 'drain': if (engine) await engine.drain(); emit({ type: 'drained', id: m.id }); break;
      case 'regroup': emit({ type: 'regrouped', id: m.id, map: engine ? engine.regroup(m.meetingId) : {} }); break;
    }
  } catch (err) {
    if (m.type === 'load') emit({ type: 'loadError', error: err.message });
    else emit({ type: 'status', sid: m.sid, state: 'error', error: 'Local transcription: ' + err.message });
    if (m.id) emit({ type: m.type === 'drain' ? 'drained' : 'regrouped', id: m.id, map: {} });
  }
});
