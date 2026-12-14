const { app, BrowserWindow, ipcMain, net } = require('electron');
const path = require('node:path');
const { pathToFileURL } = require('node:url');

app.whenReady().then(() => {
 const entry = path.join(__dirname, '../dist/index.html');
 const entryUrl = pathToFileURL(entry).href;
 const win = new BrowserWindow({
  width: 380,
  height: 460,
  alwaysOnTop: true,
  webPreferences: {
   preload: path.join(__dirname, 'preload.cjs'),
   contextIsolation: true,
   nodeIntegration: false,
   sandbox: true,
  },
 });
 win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
 win.webContents.on('will-navigate', event => event.preventDefault());
 win.webContents.session.setPermissionRequestHandler((_contents, _permission, callback) => callback(false));
 win.webContents.session.setPermissionCheckHandler(() => false);
 ipcMain.handle('health', async event => {
  const frame = event.senderFrame;
  if (event.sender !== win.webContents || !frame || frame.parent || frame.url !== entryUrl) {
   throw new Error('Forbidden');
  }
  const base = process.env.TRANSIO_API_URL || 'http://127.0.0.1:8080';
  const url = new URL('/api/v1/health', base);
  if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password) {
   throw new Error('Invalid backend URL');
  }
  const response = await net.fetch(url.href, {
   redirect: 'error',
   signal: AbortSignal.timeout(5000),
  });
  if (!response.ok) throw new Error('Backend unavailable');
  return response.json();
 });
 win.loadFile(entry);
});
app.on('window-all-closed', () => app.quit());
