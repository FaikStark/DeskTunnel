'use strict';
// USB kablo ile telefon: adb port yönlendirme + telefondaki uygulamaya TCP bağlantısı. Electron gerektirmez.
const net = require('net');
const fs = require('fs');
const path = require('path');
const { execFile } = require('child_process');
const { Parser } = require('./usbproto');

const PORT = 27183;

function adbPath() {
  const bundled = process.resourcesPath && path.join(process.resourcesPath, 'adb', 'adb.exe');
  return bundled && fs.existsSync(bundled) ? bundled : 'adb';
}

const run = (args) => new Promise((resolve, reject) => {
  execFile(adbPath(), args, { timeout: 20000, windowsHide: true }, (err, out, errOut) => {
    if (err) reject(new Error(err.code === 'ENOENT' ? 'adb bulunamadı' : String(errOut || err.message).trim()));
    else resolve(out);
  });
});

function parseDevices(out) {
  return String(out).split('\n').slice(1).map((l) => l.trim().split(/\s+/)).filter((p) => p.length >= 2).map(([id, state]) => ({ id, state }));
}

class Phone {
  constructor() { this.socket = null; this.used = false; }

  async connect(code, onPacket, onClose) {
    this.close();
    const list = parseDevices(await run(['devices']));
    const ready = list.find((d) => d.state === 'device');
    this.used = true;
    if (!ready) {
      if (list.some((d) => d.state === 'unauthorized')) throw new Error('Telefon ekranında "USB hata ayıklamaya izin ver" penceresini onayla, sonra tekrar dene');
      throw new Error('Telefon bulunamadı. Kabloyu tak ve telefonda "USB hata ayıklama"yı aç');
    }
    await run(['-s', ready.id, 'forward', 'tcp:' + PORT, 'tcp:' + PORT]);
    await new Promise((resolve, reject) => {
      const socket = net.connect(PORT, '127.0.0.1');
      this.socket = socket;
      let greeted = false;
      const timer = setTimeout(() => socket.destroy(), 8000);
      const parser = new Parser((type, data) => {
        if (!greeted) {
          const m = type === 'J' ? JSON.parse(data.toString('utf8')) : {};
          if (m.t !== 'hello') { reject(new Error(m.msg || 'Telefon bağlantıyı reddetti')); socket.destroy(); return; }
          greeted = true; clearTimeout(timer); resolve();
        }
        onPacket(type, data);
      });
      socket.on('connect', () => { socket.setNoDelay(true); socket.write(JSON.stringify({ code: String(code).trim() }) + '\n'); });
      socket.on('data', (d) => { try { parser.push(d); } catch { socket.destroy(); } });
      socket.on('error', () => {});
      socket.on('close', () => {
        clearTimeout(timer);
        if (!greeted) reject(new Error('Telefondan cevap yok. Telefonda DeskTunnel > "USB kablo ile PC" > "USB modunu başlat" yap'));
        else if (this.socket === socket) onClose();
        if (this.socket === socket) this.socket = null;
      });
    });
  }

  send(msg) { if (this.socket && !this.socket.destroyed) this.socket.write(JSON.stringify(msg) + '\n'); }

  close() { const s = this.socket; this.socket = null; if (s) s.destroy(); }

  // Taşınabilir exe geçici klasörden çalışır; adb sunucusu açık kalırsa klasör kilitli kalır
  shutdown() {
    this.close();
    if (this.used && adbPath() !== 'adb') execFile(adbPath(), ['kill-server'], { windowsHide: true }, () => {});
  }
}

module.exports = { Phone, parseDevices, run, PORT };
