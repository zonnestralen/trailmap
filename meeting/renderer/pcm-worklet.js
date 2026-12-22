// Turns microphone audio into 16 kHz mono 16-bit PCM chunks of 100 ms, plus a level for the meter.
class PcmWorklet extends AudioWorkletProcessor {
  constructor() {
    super();
    this.ratio = sampleRate / 16000;
    this.pos = 0;           // fractional read position into the incoming stream
    this.out = new Int16Array(1600);
    this.n = 0;
    this.peak = 0;
  }
  process(inputs) {
    const ch = inputs[0] && inputs[0][0];
    if (!ch) return true;
    // Average the samples that fall into each 16 kHz slot (simple low-pass + decimate).
    let i = this.pos;
    while (i < ch.length) {
      const a = Math.floor(i), b = Math.min(ch.length, Math.floor(i + this.ratio));
      let s = 0, c = 0;
      for (let k = a; k < Math.max(b, a + 1) && k < ch.length; k++) { s += ch[k]; c++; }
      const v = Math.max(-1, Math.min(1, c ? s / c : 0));
      this.peak = Math.max(this.peak, Math.abs(v));
      this.out[this.n++] = v < 0 ? v * 0x8000 : v * 0x7fff;
      if (this.n === this.out.length) {
        this.port.postMessage({ pcm: this.out.buffer, level: this.peak }, [this.out.buffer]);
        this.out = new Int16Array(1600);
        this.n = 0;
        this.peak = 0;
      }
      i += this.ratio;
    }
    this.pos = i - ch.length;
    return true;
  }
}
registerProcessor('pcm-worklet', PcmWorklet);
