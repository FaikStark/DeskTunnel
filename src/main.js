'use strict';
const { app, BrowserWindow, ipcMain, desktopCapturer, session, screen, shell, clipboard, Menu } = require('electron');
const path = require('path');
const { createServer, localAddresses } = require('./server');
const { Input, toCommands } = require('./input');
const { Phone, run: adb } = require('./usbphone');
const fs = require('fs');

let win = null;
let relay = null;
const input = new Input();
const phone = new Phone();
const smoke = (process.argv.find((a) => a.startsWith('--smoke=')) || '').slice(8);

if (!app.requestSingleInstanceLock()) app.quit();

function createWindow() {
  win = new BrowserWindow({
    width: 1100, height: 760, minWidth: 760, minHeight: 560, backgroundColor: '#0a0a0c', title: 'DeskTunnel', autoHideMenuBar: true,
    icon: path.join(__dirname, '..', 'assets', 'icon.ico'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, sandbox: true, nodeIntegration: false }
  });
  Menu.setApplicationMenu(null);
  win.loadFile(path.join(__dirname, 'renderer', 'index.html'));
  win.webContents.setWindowOpenHandler(({ url }) => { if (/^https:/i.test(url)) shell.openExternal(url); return { action: 'deny' }; });
  win.webContents.on('will-navigate', (e) => e.preventDefault());
}

app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
app.on('window-all-closed', () => app.quit());
app.on('before-quit', () => { phone.shutdown(); input.stop(); if (relay) relay.close(); });

app.whenReady().then(() => {
  // Ekran paylaşımı: birincil ekran seçilir (sistem seçicisi açılmaz). Yalnızca arayüzümüz isteyebilir.
  session.defaultSession.setDisplayMediaRequestHandler((_req, cb) => {
    desktopCapturer.getSources({ types: ['screen'] }).then((s) => {
      const primary = screen.getPrimaryDisplay();
      const pick = s.find((x) => String(x.display_id) === String(primary.id)) || s[0];
      cb(pick ? { video: pick } : {});
    }).catch(() => cb({}));
  });
  session.defaultSession.webRequest.onHeadersReceived((d, cb) => {
    cb({ responseHeaders: { ...d.responseHeaders, 'Content-Security-Policy': ["default-src 'self'; connect-src ws: wss: https://ntfy.sh; img-src 'self' data:; style-src 'self' 'unsafe-inline'; script-src 'self'; media-src 'self' blob:"] } });
  });
  createWindow();
  if (smoke) runSmoke();
});

// CI: pencere açılıyor mu, H.264 çözücü ve paketlenmiş adb çalışıyor mu
function runSmoke() {
  const errors = [];
  win.webContents.on('console-message', (_e, level, message) => { if (level >= 3) errors.push(message); });
  win.webContents.once('did-finish-load', async () => {
    const result = { errors };
    try {
      Object.assign(result, await win.webContents.executeJavaScript("(async () => ({ cards: document.querySelectorAll('.card').length, h264: (await VideoDecoder.isConfigSupported({ codec: 'avc1.42E01F' })).supported }))()"));
      result.adb = (await adb(['version'])).split('\n')[0];
    } catch (e) { errors.push(e.message); }
    fs.writeFileSync(smoke, JSON.stringify(result));
    phone.used = true;
    app.quit();
  });
}

const wrap = (fn) => async (_e, ...a) => { try { return { ok: true, data: await fn(...a) }; } catch (e) { return { ok: false, error: (e && e.message) || String(e) }; } };

// ---- aracı sunucu ----
ipcMain.handle('relayStart', wrap(async (port) => {
  if (relay) throw new Error('Sunucu zaten çalışıyor');
  const p = Number(port) || 8765;
  if (p < 1024 || p > 65535) throw new Error('Port 1024-65535 arasında olmalı');
  const r = createServer();
  try { await r.listen(p); } catch (e) { throw new Error(e.code === 'EADDRINUSE' ? 'Bu port kullanımda' : e.message); }
  relay = r;
  return { port: p, addresses: localAddresses() };
}));
ipcMain.handle('relayStop', wrap(async () => { if (relay) { await relay.close(); relay = null; } }));

// ---- uzaktan kontrol (yalnızca paylaşan tarafta) ----
ipcMain.handle('inputStart', wrap(async () => { input.start(); return process.platform === 'win32'; }));
ipcMain.handle('inputStop', wrap(async () => { input.stop(); }));
ipcMain.on('inputEvent', (_e, msg) => {
  const d = screen.getPrimaryDisplay();
  const sf = d.scaleFactor || 1;
  const px = { x: Math.round(d.bounds.x * sf), y: Math.round(d.bounds.y * sf), w: Math.round(d.bounds.width * sf), h: Math.round(d.bounds.height * sf) };
  const lines = toCommands(msg, px);
  if (lines.length) input.send(lines);
});

// ---- USB kablo ile telefon ----
const toUi = (m) => { if (win && !win.isDestroyed()) win.webContents.send('usb', m); };
ipcMain.handle('usbConnect', wrap(async (code) => {
  await phone.connect(code, (type, data) => {
    if (type === 'V') toUi({ key: data[0] === 1, video: data.subarray(1) });
    else { try { toUi({ json: JSON.parse(data.toString('utf8')) }); } catch { /* bozuk */ } }
  }, () => toUi({ closed: true }));
}));
ipcMain.handle('usbDisconnect', wrap(async () => phone.close()));
ipcMain.on('usbSend', (_e, m) => phone.send(m));

ipcMain.handle('copy', wrap(async (t) => { clipboard.writeText(String(t)); }));
ipcMain.handle('paste', wrap(async () => clipboard.readText()));
ipcMain.handle('info', wrap(async () => ({ version: app.getVersion(), platform: process.platform, addresses: localAddresses() })));
