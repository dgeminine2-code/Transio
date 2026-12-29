const { app, BrowserWindow, desktopCapturer, globalShortcut, ipcMain, net, protocol, screen, session } = require('electron');
const { join } = require('node:path');
const { pathToFileURL } = require('node:url');

const origin = 'transio-audio://lab';
const entry = origin + '/index.html';
const restoreShortcut = 'Control+Shift+F12';
const smokeMode = process.argv.find(arg => ['--smoke', '--smoke-mic', '--smoke-system'].includes(arg));
const partition = 'audio-feasibility';
let restoreTimer;

if (app.isPackaged) {
  app.quit();
} else {
  protocol.registerSchemesAsPrivileged([{ scheme: 'transio-audio',
    privileges: { standard: true, secure: true, supportFetchAPI: true } }]);
  if (smokeMode === '--smoke-mic') app.commandLine.appendSwitch('use-fake-device-for-media-stream');
  app.whenReady().then(boot).catch(error => {
    console.error('Audio prototype startup failed:', error.name);
    app.exit(1);
  });
}
app.on('window-all-closed', () => app.quit());
app.on('will-quit', () => {
  clearTimeout(restoreTimer);
  globalShortcut.unregister(restoreShortcut);
});

async function boot() {
  const lab = session.fromPartition(partition);
  lab.protocol.handle('transio-audio', request => {
    const url = new URL(request.url);
    if (url.host !== 'lab' || request.method !== 'GET' || url.search ||
        !/^\/(?:index\.html|assets\/[a-zA-Z0-9_.-]+\.(?:js|css))$/.test(url.pathname)) {
      return new Response(null, { status: 404 });
    }
    return net.fetch(pathToFileURL(join(__dirname, 'dist', url.pathname.slice(1))).href);
  });

  const win = new BrowserWindow({
    width: 540, height: 670, minWidth: 380, minHeight: 220,
    alwaysOnTop: true, frame: false, resizable: true, backgroundColor: '#171b17',
    webPreferences: { partition, preload: join(__dirname, 'preload.cjs'),
      contextIsolation: true, nodeIntegration: false, sandbox: true },
  });
  const contents = win.webContents;
  contents.setWindowOpenHandler(() => ({ action: 'deny' }));
  contents.on('will-navigate', event => event.preventDefault());
  contents.on('will-attach-webview', event => event.preventDefault());

  let grant;
  let clickThrough = false;
  let normalBounds;
  const permissionTrace = [];
  function trace(stage, details) {
    if (smokeMode && permissionTrace.length < 20) permissionTrace.push({ stage, ...details });
  }
  const mainFrame = frame => frame && !frame.parent && frame.url === entry && frame === contents.mainFrame;
  const ownOrigin = value => value === origin || value === origin + '/';
  const pending = mode => grant?.mode === mode && grant.expires > Date.now();
  const trusted = (sender, details) => sender === contents && details.isMainFrame === true &&
    (details.requestingUrl === undefined || details.requestingUrl === entry) && mainFrame(contents.mainFrame);

  lab.setPermissionCheckHandler((sender, permission, requestingOrigin, details) => {
    const trustedFrame = trusted(sender, details);
    const originMatches = ownOrigin(requestingOrigin);
    const granted = trustedFrame && originMatches &&
      permission === 'display-capture' && pending('system');
    trace('check', { permission, trustedFrame, originMatches, mediaType: details.mediaType, granted });
    return granted;
  });

  lab.setPermissionRequestHandler((sender, permission, callback, details) => {
    const microphone = permission === 'media' && pending('microphone') &&
      details.mediaTypes?.length === 1 && details.mediaTypes[0] === 'audio';
    // In Electron 39 the preliminary display request is "media", without physical device types.
    // The display handler below consumes its separate grant after checking the browser's gesture.
    const display = pending('system') && (permission === 'display-capture' ||
      (permission === 'media' && details.mediaTypes?.length === 0));
    const allowed = trusted(sender, details) &&
      (permission !== 'media' || ownOrigin(details.securityOrigin)) && (microphone || display);
    trace('request', { permission, microphone, display, allowed, main: details.isMainFrame,
      mediaTypes: details.mediaTypes, originMatches: ownOrigin(details.securityOrigin) });
    if (allowed && microphone) grant = undefined;
    callback(allowed);
  });

  lab.setDisplayMediaRequestHandler(async (request, callback) => {
    trace('display', { frame: !!mainFrame(request.frame), originMatches: ownOrigin(request.securityOrigin),
      grant: pending('system'), gesture: request.userGesture, audio: request.audioRequested, video: request.videoRequested });
    if (process.platform !== 'win32' || !mainFrame(request.frame) || !ownOrigin(request.securityOrigin) ||
        !pending('system') || !request.userGesture || !request.audioRequested || !request.videoRequested) {
      callback({});
      return;
    }
    const ticket = grant;
    try {
      const sources = await desktopCapturer.getSources({ types: ['screen'], thumbnailSize: { width: 0, height: 0 } });
      const primary = sources.find(source => source.display_id === String(screen.getPrimaryDisplay().id)) ??
        (sources.length === 1 ? sources[0] : undefined);
      trace('screen', { available: sources.length, primary: !!primary });
      if (grant !== ticket || !pending('system') || !mainFrame(request.frame) || !primary) {
        callback({});
        return;
      }
      grant = undefined;
      callback({ video: primary, audio: 'loopback' });
    } catch (error) {
      trace('displayError', { error: error.name });
      if (grant === ticket) grant = undefined;
      callback({});
    }
  });

  function handle(channel, listener) {
    ipcMain.handle(channel, (event, ...args) => {
      if (event.sender !== contents || !mainFrame(event.senderFrame)) throw new Error('Forbidden');
      return listener(...args);
    });
  }

  handle('lab:arm', (...args) => {
    if (args.length !== 1 || !['microphone', 'system'].includes(args[0])) throw new Error('Invalid source');
    grant = { mode: args[0], expires: Date.now() + 4_000 };
  });
  handle('lab:cancel', (...args) => {
    if (args.length) throw new Error('Invalid cancel');
    grant = undefined;
  });
  function restoreInput() {
    clearTimeout(restoreTimer);
    if (win.isDestroyed() || !clickThrough) return;
    clickThrough = false;
    win.setIgnoreMouseEvents(false);
    contents.send('lab:restored');
  }
  const shortcutRegistered = globalShortcut.register(restoreShortcut, restoreInput);
  handle('lab:overlay', (...args) => {
    if (args.length !== 1) throw new Error('Invalid overlay action');
    switch (args[0]) {
      case 'pin': win.setAlwaysOnTop(!win.isAlwaysOnTop()); break;
      case 'opacity': win.setOpacity(win.getOpacity() < 1 ? 1 : 0.75); break;
      case 'compact':
        if (normalBounds) {
          win.setBounds(normalBounds);
          normalBounds = undefined;
        } else {
          normalBounds = win.getBounds();
          win.setSize(420, 240);
        }
        break;
      case 'pass':
        clickThrough = true;
        win.setIgnoreMouseEvents(true);
        clearTimeout(restoreTimer);
        restoreTimer = setTimeout(restoreInput, 8_000);
        break;
      default: throw new Error('Invalid overlay action');
    }
    return { pinned: win.isAlwaysOnTop(), opacity: win.getOpacity(), compact: !!normalBounds, clickThrough,
      shortcutRegistered };
  });
  contents.on('render-process-gone', () => { grant = undefined; restoreInput(); });
  win.on('closed', () => { grant = undefined; clearTimeout(restoreTimer); });
  await win.loadURL(entry);

  if (smokeMode) await require('./smoke.cjs').run(app, win, smokeMode, permissionTrace);
}
