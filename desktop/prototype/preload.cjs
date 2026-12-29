const { contextBridge, ipcRenderer } = require('electron');

let gestureMode;
window.addEventListener('click', event => {
  if (!event.isTrusted || !navigator.userActivation.isActive || event.target?.id !== 'start') return;
  if (!document.getElementById('consent')?.checked) return;
  gestureMode = document.getElementById('source')?.value;
  setTimeout(() => { gestureMode = undefined; }, 0);
}, { capture: true });

contextBridge.exposeInMainWorld('audioLab', {
  arm: mode => {
    if (gestureMode !== mode || !['system', 'microphone'].includes(mode)) {
      return Promise.reject(new Error('A consented Start click is required'));
    }
    gestureMode = undefined;
    return ipcRenderer.invoke('lab:arm', mode);
  },
  cancel: () => ipcRenderer.invoke('lab:cancel'),
  overlay: action => ipcRenderer.invoke('lab:overlay', action),
  onRestored: callback => {
    ipcRenderer.on('lab:restored', () => callback());
  },
});
