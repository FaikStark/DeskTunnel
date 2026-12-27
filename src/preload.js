'use strict';
const { contextBridge, ipcRenderer } = require('electron');
const call = (ch, ...a) => ipcRenderer.invoke(ch, ...a);
contextBridge.exposeInMainWorld('api', {
  relayStart: (port) => call('relayStart', port),
  relayStop: () => call('relayStop'),
  inputStart: () => call('inputStart'),
  inputStop: () => call('inputStop'),
  inputEvent: (m) => ipcRenderer.send('inputEvent', m),
  usbConnect: (code) => call('usbConnect', code),
  usbDisconnect: () => call('usbDisconnect'),
  usbSend: (m) => ipcRenderer.send('usbSend', m),
  onUsb: (cb) => { ipcRenderer.removeAllListeners('usb'); ipcRenderer.on('usb', (_e, m) => cb(m)); },
  copy: (t) => call('copy', t),
  paste: () => call('paste'),
  info: () => call('info')
});
