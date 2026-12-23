'use strict';
// Aracı (sinyal) sunucusu. Bağımlılıksız küçük WebSocket sunucusu.
// Yalnızca iki tarafın bağlantı bilgisini (SDP) birbirine iletir; ekran görüntüsü buradan geçmez.
const http = require('http');
const crypto = require('crypto');
const os = require('os');

const GUID = '258EAFA5-E914-47DA-95CA-C5AB0DC85B11';
const MAX_FRAME = 256 * 1024;

function encode(text) {
  const p = Buffer.from(text);
  let h;
  if (p.length < 126) h = Buffer.from([0x81, p.length]);
  else if (p.length < 65536) { h = Buffer.alloc(4); h[0] = 0x81; h[1] = 126; h.writeUInt16BE(p.length, 2); }
  else { h = Buffer.alloc(10); h[0] = 0x81; h[1] = 127; h.writeBigUInt64BE(BigInt(p.length), 2); }
  return Buffer.concat([h, p]);
}

class Peer {
  constructor(socket) { this.socket = socket; this.buf = Buffer.alloc(0); this.room = null; this.role = null; this.alive = true; }
  send(obj) { if (this.alive) this.socket.write(encode(JSON.stringify(obj))); }
  close() { if (this.alive) { this.alive = false; try { this.socket.write(Buffer.from([0x88, 0])); } catch { /* kapalı */ } this.socket.destroy(); } }
}

function createServer() {
  const rooms = new Map(); // oda -> { host, viewer }
  const server = http.createServer((_req, res) => { res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8' }); res.end('DeskTunnel aracı sunucusu çalışıyor\n'); });

  const drop = (p) => {
    if (!p.alive && !p.room) return;
    p.alive = false;
    const r = p.room && rooms.get(p.room);
    if (!r) return;
    if (r.host === p) {
      if (r.viewer) r.viewer.send({ t: 'gone' });
      rooms.delete(p.room);
    } else if (r.viewer === p) {
      r.viewer = null;
      if (r.host) r.host.send({ t: 'peer-left' });
    }
  };

  const handle = (p, m) => {
    if (!m || typeof m !== 'object') return;
    if (m.t === 'join') {
      const room = String(m.room || '').slice(0, 32);
      if (!/^[A-Za-z0-9-]{4,32}$/.test(room)) return p.send({ t: 'error', msg: 'Geçersiz oda kodu' });
      if (p.room) return;
      if (m.role === 'host') {
        if (rooms.has(room)) return p.send({ t: 'error', msg: 'Bu oda kodu kullanımda' });
        rooms.set(room, { host: p, viewer: null });
        p.room = room; p.role = 'host';
        p.send({ t: 'joined', role: 'host' });
      } else if (m.role === 'viewer') {
        const r = rooms.get(room);
        if (!r) return p.send({ t: 'error', msg: 'Oda bulunamadı. Kod yanlış ya da paylaşan kişi hazır değil' });
        if (r.viewer) return p.send({ t: 'error', msg: 'Bu odada zaten bir kullanıcı bağlı' });
        r.viewer = p; p.room = room; p.role = 'viewer';
        p.send({ t: 'joined', role: 'viewer' });
        r.host.send({ t: 'peer', name: String(m.name || 'Bilinmeyen').slice(0, 40) });
      }
      return;
    }
    if (m.t === 'sig' && p.room) {
      const r = rooms.get(p.room);
      if (!r) return;
      const other = p.role === 'host' ? r.viewer : r.host;
      if (other) other.send({ t: 'sig', data: m.data });
      return;
    }
    if (m.t === 'deny' && p.role === 'host') {
      const r = rooms.get(p.room);
      if (r && r.viewer) { r.viewer.send({ t: 'denied' }); r.viewer.room = null; r.viewer = null; }
    }
  };

  server.on('upgrade', (req, socket) => {
    const key = req.headers['sec-websocket-key'];
    if (!key || String(req.headers.upgrade).toLowerCase() !== 'websocket') { socket.destroy(); return; }
    const accept = crypto.createHash('sha1').update(key + GUID).digest('base64');
    socket.write('HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ' + accept + '\r\n\r\n');
    const p = new Peer(socket);
    socket.setNoDelay(true);
    socket.on('data', (d) => {
      p.buf = Buffer.concat([p.buf, d]);
      if (p.buf.length > MAX_FRAME * 2) { p.close(); return; }
      for (;;) {
        const b = p.buf;
        if (b.length < 2) return;
        const op = b[0] & 0x0f; const masked = (b[1] & 0x80) !== 0;
        let len = b[1] & 0x7f; let off = 2;
        if (len === 126) { if (b.length < 4) return; len = b.readUInt16BE(2); off = 4; }
        else if (len === 127) { if (b.length < 10) return; len = Number(b.readBigUInt64BE(2)); off = 10; }
        if (len > MAX_FRAME) { p.close(); return; }
        if (!masked) { p.close(); return; }
        if (b.length < off + 4 + len) return;
        const mask = b.subarray(off, off + 4);
        const data = Buffer.from(b.subarray(off + 4, off + 4 + len));
        for (let i = 0; i < data.length; i++) data[i] ^= mask[i & 3];
        p.buf = b.subarray(off + 4 + len);
        if (op === 8) { p.close(); return; }
        if (op === 9) { try { socket.write(Buffer.concat([Buffer.from([0x8a, data.length]), data])); } catch { /* kapalı */ } continue; }
        if (op === 1) { let m; try { m = JSON.parse(data.toString('utf8')); } catch { continue; } handle(p, m); }
      }
    });
    const gone = () => { drop(p); p.alive = false; };
    socket.on('close', gone); socket.on('error', gone);
  });

  return {
    server,
    rooms,
    listen: (port, host) => new Promise((resolve, reject) => {
      server.once('error', reject);
      server.listen(port, host || '0.0.0.0', () => { server.removeListener('error', reject); resolve(server.address().port); });
    }),
    close: () => new Promise((resolve) => { for (const r of rooms.values()) { if (r.host) r.host.close(); if (r.viewer) r.viewer.close(); } rooms.clear(); server.close(() => resolve()); })
  };
}

function localAddresses() {
  const out = [];
  for (const list of Object.values(os.networkInterfaces())) {
    for (const a of list || []) if (a.family === 'IPv4' && !a.internal) out.push(a.address);
  }
  return out;
}

module.exports = { createServer, localAddresses };
