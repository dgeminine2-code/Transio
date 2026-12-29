import { readFileSync } from 'node:fs';
import { createContext, runInContext } from 'node:vm';
import { describe, expect, it } from 'vitest';
import { localTransport } from './local-transport.mjs';

function worklet(sampleRate) {
  const packets = [];
  let processorType;
  class TestProcessor {
    port = { postMessage: packet => packets.push(structuredClone(packet, { transfer: [packet.pcm] })) };
  }
  const context = createContext({ sampleRate, currentFrame: 0, AudioWorkletProcessor: TestProcessor,
    registerProcessor: (_name, type) => { processorType = type; } });
  runInContext(readFileSync(new URL('./audio-worklet.js', import.meta.url), 'utf8'), context);
  return { processor: new processorType(), packets };
}

describe('audio feasibility worklet', () => {
  it('frames 20 ms and downmixes to explicit little-endian mono PCM16', () => {
    const { processor, packets } = worklet(48_000);
    processor.process([[new Float32Array(960).fill(1), new Float32Array(960).fill(0)]]);
    expect(packets[0]).toMatchObject({ sequence: 1, channels: 2, rms: 0.5, completedMs: 20 });
    const data = new DataView(packets[0].pcm);
    expect(data.byteLength).toBe(1920);
    expect(data.getInt16(0, true)).toBe(16384);
  });

  it('keeps four credits and exposes sequence gaps across different sample rates', () => {
    const { processor, packets } = worklet(44_100);
    processor.process([[new Float32Array(882 * 8).fill(-1)]]);
    expect(packets.map(packet => packet.sequence)).toEqual([1, 2, 3, 4]);
    processor.port.onmessage({ data: 'credit' });
    processor.process([[new Float32Array(882).fill(-1)]]);
    expect(packets[4].sequence).toBe(9);
    expect(new DataView(packets[4].pcm).getInt16(0, true)).toBe(-32768);
  });
});

describe('in-memory transport', () => {
  it('holds at most four pending chunks and recovers without replaying old data', async () => {
    let acknowledge;
    const delivery = new Promise(resolve => { acknowledge = resolve; });
    const transport = localTransport(() => {
      if (transport.measurements.delivered > 0) acknowledge();
    });
    try {
      transport.connect();
      for (let n = 1; n <= 5; n++) transport.send({ sequence: n, pcm: new ArrayBuffer(8) });
      expect(transport.measurements.highWater).toBe(4);
      expect(transport.measurements.dropped).toBe(1);
      transport.disconnect();
      expect(transport.measurements.dropped).toBe(5);
      transport.connect();
      transport.send({ sequence: 6, pcm: new ArrayBuffer(8) });
      await delivery;
      expect(transport.measurements.delivered).toBe(1);
    } finally {
      transport.disconnect();
    }
  });
});
