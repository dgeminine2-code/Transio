export function localTransport(onCredit) {
  let channel;
  const pending = new Set();
  let inFlight = 0;
  const measurements = { delivered: 0, dropped: 0, highWater: 0, maxMs: 0, totalMs: 0 };

  function disconnect() {
    if (!channel) return;
    channel.port1.close();
    channel.port2.close();
    channel = undefined;
    for (const timer of pending) clearTimeout(timer);
    measurements.dropped += inFlight;
    inFlight = 0;
    pending.clear();
  }

  function connect() {
    if (channel) return;
    const active = new MessageChannel();
    channel = active;
    active.port2.onmessage = ({ data: { sent } }) => {
      const timer = setTimeout(() => {
        pending.delete(timer);
        active.port2.postMessage({ sent });
      }, 25);
      pending.add(timer);
    };
    active.port1.onmessage = ({ data: { sent } }) => {
      inFlight--;
      const elapsed = performance.now() - sent;
      measurements.delivered++;
      measurements.totalMs += elapsed;
      measurements.maxMs = Math.max(measurements.maxMs, elapsed);
      onCredit();
    };
  }

  return {
    get connected() { return !!channel; },
    measurements,
    connect,
    disconnect,
    send(packet) {
      if (!channel) {
        // Withhold credit while disconnected. The AudioWorklet drops after four chunks.
        measurements.dropped++;
        return;
      }
      if (inFlight >= 4) {
        measurements.dropped++;
        onCredit();
        return;
      }
      inFlight++;
      measurements.highWater = Math.max(measurements.highWater, inFlight);
      channel.port1.postMessage({ packet, sent: performance.now() }, [packet.pcm]);
    },
  };
}
