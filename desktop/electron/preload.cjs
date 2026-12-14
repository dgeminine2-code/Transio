const {contextBridge,ipcRenderer}=require('electron');
contextBridge.exposeInMainWorld('transio',{health:()=>ipcRenderer.invoke('health')});
