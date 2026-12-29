const { setTimeout: wait } = require('node:timers/promises');

async function run(app, win, mode, permissionTrace) {
  const content = win.webContents;
  const read = script => content.executeJavaScript(script);
  const action = async id => {
    const point = await read(`(() => {
      const item = document.getElementById(${JSON.stringify(id)});
      item.scrollIntoView({ block: 'nearest' });
      const box = item.getBoundingClientRect();
      return [Math.round(box.x + box.width / 2), Math.round(box.y + box.height / 2)];
    })()`);
    win.focus();
    content.focus();
    const [x, y] = point;
    content.sendInputEvent({ type: 'mouseDown', x, y, button: 'left', clickCount: 1 });
    content.sendInputEvent({ type: 'mouseUp', x, y, button: 'left', clickCount: 1 });
    await wait(120);
  };
  const status = () => read("document.getElementById('status').textContent");
  const sample = () => read("JSON.parse(document.getElementById('metrics').dataset.values || 'null')");
  const processMetrics = () => app.getAppMetrics()
    .filter(metric => ['Browser', 'Tab', 'GPU', 'Utility'].includes(metric.type))
    .map(({ type, cpu, memory, name }) => ({ type, name, cpuPercent: cpu.percentCPUUsage,
      workingSetKiB: memory.workingSetSize }));
  const checks = {};
  const result = { platform: process.platform, electron: process.versions.electron,
    chromium: process.versions.chrome, mode, checks, permissionTrace };
  const assert = (value, name) => {
    checks[name] = Boolean(value);
    if (!value) throw new Error(name);
  };

  try {
    await wait(650);
    result.baseline = processMetrics();
    assert(await status() === 'Chưa thu', 'idleOnStartup');
    assert(await read(`audioLab.arm('invalid').then(() => false, () => true)`), 'invalidSourceDenied');
    assert(await read(`audioLab.overlay('invalid').then(() => false, () => true)`), 'invalidWindowActionDenied');
    assert(await read("typeof require === 'undefined'"), 'nodeDisabled');

    if (mode !== '--smoke') {
      const source = mode === '--smoke-mic' ? 'microphone' : 'system';
      await read(`document.getElementById('source').value = ${JSON.stringify(source)}`);
      await action('start');
      assert((await status()).startsWith('Cần xác nhận'), 'consentRequired');
      await action('consent');
    }

    await action('start');
    for (let index = 0; index < 30; index++) {
      if (await sample() || (await status()).startsWith('Không mở')) break;
      await wait(150);
    }
    result.captureStatus = await status();
    assert(await sample(), 'receivedStreamMetadata');
    if (mode === '--smoke-system') {
      await wait(500);
      result.beforeTone = await sample();
      await action('tone');
    }
    await wait(1_900);
    result.active = await sample();
    result.activeProcesses = processMetrics();
    assert(result.active.delivered > 15 && result.active.peakRms > 0.001, 'receivedAudioSignal');
    if (mode === '--smoke-system') {
      assert(result.active.peakTone > Math.max(0.002, result.beforeTone.peakTone * 1.5), 'knownToneDetected');
    }
    assert(result.active.videoTracksLive === 0, 'videoNotRetained');
    assert(result.active.queueHighWater <= 4, 'queueBounded');
    assert(result.active.pcmBytes === Math.round(result.active.contextHz * 0.02) * 2, 'pcmChunkSize');

    await action('transport');
    for (let index = 0; index < 10 && (await sample()).connected; index++) await wait(100);
    const disconnected = await sample();
    assert(!disconnected.connected, 'transportDisconnected');
    await wait(650);
    result.disconnected = await sample();
    assert(result.disconnected.delivered === disconnected.delivered, 'acksCeaseAfterInterruption');
    await action('transport');
    await wait(750);
    result.reconnected = await sample();
    assert(result.reconnected.delivered > result.disconnected.delivered, 'acksResume');
    assert(result.reconnected.sequenceGaps > 0, 'sequenceGapReported');
    await action('stop');
    assert(await status() === 'Đã dừng', 'stopped');
    assert(await read("document.getElementById('status').dataset.tracksClosed === 'true'"), 'tracksReleased');
    assert(await read("document.getElementById('level').value === 0"), 'meterCleared');

    if (mode === '--smoke') {
      assert(win.isAlwaysOnTop() && win.isResizable(), 'initialNativeWindowCapabilities');
      await action('pin');
      assert(!win.isAlwaysOnTop(), 'pinToggle');
      await action('opacity');
      assert(Math.abs(win.getOpacity() - 0.75) < 0.02, 'nativeOpacity');
      const expanded = win.getBounds();
      await action('compact');
      assert(win.getBounds().height === 240 && await read("document.getElementById('details').hidden"), 'nativeCompact');
      await action('compact');
      assert(win.getBounds().height === expanded.height, 'nativeBoundsRestored');
      win.setSize(510, 620);
      assert(win.getBounds().width === 510 && win.getBounds().height === 620, 'nativeResize');
      await action('pass');
      assert((await read("document.getElementById('overlay-status').textContent")).startsWith('Xuyên chuột'),
        'clickThroughRequested');
      await wait(8_200);
      assert((await read("document.getElementById('overlay-status').textContent")).startsWith('Đã khôi phục'),
        'clickThroughTimerRestored');
      const previousOpacity = win.getOpacity();
      await action('opacity');
      assert(win.getOpacity() > previousOpacity, 'interactsAfterRestore');
    }
    console.log(JSON.stringify(result));
    app.exit(0);
  } catch (error) {
    result.failure = error.message;
    result.captureStatus = await status().catch(() => null);
    console.error(JSON.stringify(result));
    app.exit(1);
  }
}
module.exports = { run };
