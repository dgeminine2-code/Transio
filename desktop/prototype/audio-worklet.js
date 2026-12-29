class AudioLabProcessor extends AudioWorkletProcessor {
  constructor(options) {
    super();
    this.frames = Math.round(sampleRate * 0.02);
    this.buffer = new ArrayBuffer(this.frames * 2);
    this.pcm = new DataView(this.buffer);
    this.offset = 0;
    this.sequence = 0;
    this.credits = 4;
    this.sumSquares = 0;
    if (options?.processorOptions?.measureTone) {
      const step = 2 * Math.PI * 523 / sampleRate;
      this.cos = Float32Array.from({ length: this.frames }, (_, i) => Math.cos(i * step));
      this.sin = Float32Array.from({ length: this.frames }, (_, i) => Math.sin(i * step));
      this.toneInPhase = 0;
      this.toneQuadrature = 0;
    }
    this.port.onmessage = event => {
      if (event.data === 'credit' && this.credits < 4) this.credits++;
    };
  }

  process(inputs) {
    const channels = inputs[0];
    if (!channels.length) return true;
    for (let i = 0; i < channels[0].length; i++) {
      let sample = 0;
      for (const channel of channels) sample += channel[i];
      sample = Math.max(-1, Math.min(1, sample / channels.length));
      this.sumSquares += sample * sample;
      if (this.cos) {
        this.toneInPhase += sample * this.cos[this.offset];
        this.toneQuadrature += sample * this.sin[this.offset];
      }
      this.pcm.setInt16(this.offset * 2, Math.round(sample * (sample < 0 ? 32768 : 32767)), true);
      if (++this.offset < this.frames) continue;
      const sequence = ++this.sequence;
      if (this.credits) {
        this.credits--;
        this.port.postMessage({ sequence, channels: channels.length, rms: Math.sqrt(this.sumSquares / this.frames),
          completedMs: (currentFrame + i + 1) * 1000 / sampleRate, pcm: this.buffer,
          toneAmplitude: this.cos ? Math.hypot(this.toneInPhase, this.toneQuadrature) * 2 / this.frames : 0 },
        [this.buffer]);
        this.buffer = new ArrayBuffer(this.frames * 2);
        this.pcm = new DataView(this.buffer);
      }
      // Reuse the buffer while out of credit. The sequence still advances to expose gaps.
      this.offset = 0;
      this.sumSquares = 0;
      this.toneInPhase = 0;
      this.toneQuadrature = 0;
    }
    return true;
  }
}
registerProcessor('transio-audio-lab', AudioLabProcessor);
