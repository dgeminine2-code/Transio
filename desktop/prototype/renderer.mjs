import workletUrl from './audio-worklet.js?url';
import { localTransport } from './local-transport.mjs';

const el = id => document.getElementById(id);
const lab = window.audioLab;
const sourceSelect = el('source');
const consent = el('consent');
const status = el('status');
const level = el('level');
let current;
let starting = false;

function showStatus(text, active = false) {
  status.textContent = text;
  status.dataset.active = String(active);
}
function controls() {
  el('start').disabled = !!current || starting;
  el('stop').disabled = !current;
  sourceSelect.disabled = !!current || starting;
  el('device').disabled = !!current || starting;
  consent.disabled = !!current || starting;
  el('tone').disabled = !current?.node || current.mode !== 'system';
  el('transport').disabled = !current?.node;
  el('transport').textContent = current?.transport?.connected ? 'Ngắt kênh đo' : 'Nối kênh đo';
}
function stopTracks(stream) {
  stream?.getTracks().forEach(track => track.stop());
}
function stop(message = 'Đã dừng') {
  const capture = current;
  if (!capture) return;
  current = undefined;
  void lab.cancel().catch(() => {});
  clearInterval(capture.timer);
  capture.transport?.disconnect();
  if (capture.node) capture.node.port.onmessage = null;
  capture.node?.port.close();
  capture.node?.disconnect();
  capture.input?.disconnect();
  stopTracks(capture.stream);
  status.dataset.tracksClosed = String(capture.stream?.getTracks().every(track => track.readyState === 'ended') ?? true);
  void capture.context.close().catch(() => {});
  level.value = 0;
  showStatus(message);
  controls();
}

async function findMicrophones() {
  const select = el('device');
  const selected = select.value;
  const devices = (await navigator.mediaDevices.enumerateDevices())
    .filter(device => device.kind === 'audioinput' && device.deviceId && device.deviceId !== 'default');
  select.replaceChildren(new Option('Mặc định', ''));
  for (const [index, device] of devices.entries()) {
    select.add(new Option(device.label || 'Microphone ' + (index + 1), device.deviceId));
  }
  if (devices.some(device => device.deviceId === selected)) select.value = selected;
  el('devices').dataset.count = String(devices.length);
}
el('devices').onclick = () => { void findMicrophones().catch(() => showStatus('Không liệt kê được microphone')); };

function report(capture) {
  const stats = capture.transport.measurements;
  const snapshot = {
    mode: capture.mode, contextHz: capture.context.sampleRate, trackHz: capture.settings.sampleRate ?? null,
    trackChannels: capture.settings.channelCount ?? null, inputChannels: capture.channels ?? null,
    videoTracksLive: capture.stream?.getVideoTracks().filter(track => track.readyState === 'live').length ?? 0,
    audioTracksLive: capture.stream?.getAudioTracks().filter(track => track.readyState === 'live').length ?? 0,
    pcmChannels: 1, chunkMs: 20, pcmBytes: capture.pcmBytes ?? 0,
    lastSequence: capture.sequence ?? 0, sequenceGaps: capture.gaps ?? 0, peakRms: capture.peakRms ?? 0,
    peakTone: capture.peakTone ?? 0, connected: capture.transport.connected,
    delivered: stats.delivered, disconnectedDrops: stats.dropped, queueHighWater: stats.highWater,
    roundTripMeanMs: stats.delivered ? stats.totalMs / stats.delivered : 0, roundTripMaxMs: stats.maxMs,
    chunkAgeMaxMs: capture.chunkAgeMax ?? 0,
  };
  el('metrics').dataset.values = JSON.stringify(snapshot);
  el('metrics').textContent = [
    'Track: ' + (snapshot.trackHz ?? 'N/D') + ' Hz • ' + (snapshot.trackChannels ?? 'N/D') + ' kênh',
    'AudioContext: ' + snapshot.contextHz + ' Hz • ' + (snapshot.inputChannels ?? 'N/D') + ' kênh đầu vào',
    'PCM16 LE mono • ' + snapshot.chunkMs + ' ms • ' + snapshot.pcmBytes + ' byte/chunk',
    'Chunk: ' + snapshot.lastSequence + ' • ACK: ' + snapshot.delivered + ' • Bỏ khi ngắt: ' +
      (snapshot.disconnectedDrops + snapshot.sequenceGaps),
    'Đỉnh RMS: ' + snapshot.peakRms.toFixed(4) + ' • RTT nội bộ TB: ' + snapshot.roundTripMeanMs.toFixed(1) +
      ' ms • Đệm: ' + snapshot.queueHighWater + '/4',
  ].join('\n');
}

async function start(event) {
  if (current || starting || !event.isTrusted || !navigator.userActivation.isActive) return;
  const mode = sourceSelect.value;
  if (mode !== 'synthetic' && !consent.checked) {
    showStatus('Cần xác nhận phiên thử riêng trước khi thu');
    return;
  }
  let context;
  try {
    context = new AudioContext();
  } catch {
    showStatus('Không tạo được AudioContext');
    return;
  }
  starting = true;
  const capture = { mode, context, settings: {} };
  current = capture;
  showStatus('Đang mở nguồn…', true);
  el('metrics').textContent = '';
  delete el('metrics').dataset.values;
  controls();
  try {
    const resumed = capture.context.resume();
    void resumed.catch(() => {});
    if (mode !== 'synthetic') {
      await lab.arm(mode);
      if (current !== capture) return;
      const deviceId = el('device').value;
      const stream = mode === 'system'
        ? await navigator.mediaDevices.getDisplayMedia({ video: true, audio: true })
        : await navigator.mediaDevices.getUserMedia({ audio: deviceId ? { deviceId: { exact: deviceId } } : true, video: false });
      if (current !== capture) {
        stopTracks(stream);
        return;
      }
      capture.stream = stream;
      // Electron needs a video carrier for display capture. Drop it before processing audio.
      stream.getVideoTracks().forEach(track => track.stop());
      const track = stream.getAudioTracks()[0];
      if (!track) throw new DOMException('No audio', 'NotFoundError');
      capture.settings = track.getSettings();
      track.addEventListener('ended', () => {
        if (current === capture) stop('Nguồn âm đã kết thúc');
      }, { once: true });
      if (mode === 'microphone') void findMicrophones().catch(() => {});
      capture.input = capture.context.createMediaStreamSource(new MediaStream([track]));
    } else {
      capture.input = oscillator(capture.context, 440, 0.12).output;
    }
    await resumed;
    await capture.context.audioWorklet.addModule(workletUrl);
    if (current !== capture) return;
    capture.node = new AudioWorkletNode(capture.context, 'transio-audio-lab',
      { processorOptions: { measureTone: mode === 'system' } });
    function credit() { capture.node.port.postMessage('credit'); }
    capture.transport = localTransport(credit);
    capture.transport.connect();
    capture.node.port.onmessage = ({ data }) => {
      if (current !== capture) return;
      capture.gaps = (capture.gaps ?? 0) + data.sequence - (capture.sequence ?? 0) - 1;
      capture.sequence = data.sequence;
      capture.channels = data.channels;
      capture.peakRms = Math.max(capture.peakRms ?? 0, data.rms);
      capture.peakTone = Math.max(capture.peakTone ?? 0, data.toneAmplitude);
      capture.pcmBytes = data.pcm.byteLength;
      capture.chunkAgeMax = Math.max(capture.chunkAgeMax ?? 0, capture.context.currentTime * 1000 - data.completedMs);
      level.value = Math.min(1, data.rms * 4);
      capture.transport.send(data);
    };
    capture.node.onprocessorerror = () => stop('Lỗi xử lý âm thanh');
    capture.input.connect(capture.node).connect(capture.context.destination);
    capture.timer = setInterval(() => report(capture), 250);
    showStatus(mode === 'synthetic' ? 'Đo tín hiệu tổng hợp' : 'ĐANG THU ÂM', true);
  } catch (error) {
    if (current === capture) stop('Không mở được nguồn (' + (error instanceof DOMException ? error.name : 'Error') + ')');
  } finally {
    starting = false;
    controls();
  }
}
function oscillator(context, hz, amplitude) {
  const wave = context.createOscillator();
  const gain = context.createGain();
  wave.frequency.value = hz;
  gain.gain.value = amplitude;
  wave.connect(gain);
  wave.start();
  return { wave, output: gain };
}
sourceSelect.onchange = () => { consent.checked = false; };
el('start').onclick = event => { void start(event); };
el('stop').onclick = () => stop();
el('close').onclick = () => { stop(); window.close(); };
el('tone').onclick = () => {
  if (current?.mode !== 'system') return;
  const context = current.context;
  const { wave, output } = oscillator(context, 523, 0.10);
  output.connect(context.destination);
  wave.onended = () => output.disconnect();
  wave.stop(context.currentTime + 2);
};
el('transport').onclick = () => {
  if (!current?.transport) return;
  if (current.transport.connected) current.transport.disconnect();
  else {
    current.transport.connect();
    for (let slot = 0; slot < 4; slot++) current.node.port.postMessage('credit');
  }
  controls();
};
for (const action of ['pin', 'opacity', 'compact', 'pass']) {
  el(action).onclick = async () => {
    try {
      const config = await lab.overlay(action);
      el('details').hidden = config.compact;
      el('overlay-status').textContent = config.clickThrough
        ? 'Xuyên chuột. Tự phục hồi sau 8 giây' + (config.shortcutRegistered ? ' hoặc Ctrl+Shift+F12.' : '.')
        : 'Ghim ' + (config.pinned ? 'bật' : 'tắt') + ' • Độ mờ ' + Math.round(config.opacity * 100) + '%';
    } catch { el('overlay-status').textContent = 'Không đổi được chế độ cửa sổ'; }
  };
}
lab.onRestored(() => { el('overlay-status').textContent = 'Đã khôi phục điều khiển chuột'; });
window.addEventListener('pagehide', () => stop());
document.addEventListener('visibilitychange', () => { if (document.hidden) stop('Đã dừng khi ẩn cửa sổ'); });
controls();
