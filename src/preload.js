'use strict';
const { contextBridge, ipcRenderer } = require('electron');
const call = (ch, ...a) => ipcRenderer.invoke(ch, ...a);
contextBridge.exposeInMainWorld('api', {
  relayStart: (port) => call('relayStart', port),
  relayStop: () => call('relayStop'),
  inputStart: () => call('inputStart'),
  inputStop: () => call('inputStop'),
  inputEvent: (m) => ipcRenderer.send('inputEvent', m),
  copy: (t) => call('copy', t),
  paste: () => call('paste'),
  info: () => call('info')
});
