'use strict';
// Testler için ntfy.sh taklidi: GET /konu/ws abone, POST /konu yayın.
const http = require('http');
const crypto = require('crypto');

module.exports = () => {
  const subs = new Map();
  // ntfy.sh gibi: 1024 bayttan büyük mesaj parçalara bölünür
  const part = (first, p) => Buffer.concat([p.length < 126 ? Buffer.from([first, p.length]) : Buffer.from([first, 126, p.length >> 8, p.length & 255]), p]);
  const frame = (o) => {
    const p = Buffer.from(JSON.stringify(o)); const out = [];
    for (let i = 0; i < p.length; i += 1024) out.push(part((i + 1024 >= p.length ? 0x80 : 0) | (i ? 0 : 1), p.subarray(i, i + 1024)));
    return Buffer.concat(out);
  };
  const sockets = new Set();
  const server = http.createServer((req, res) => {
    let body = '';
    req.on('data', (d) => { body += d; });
    req.on('end', () => {
      const topic = req.url.split('?')[0].slice(1);
      for (const s of subs.get(topic) || []) s.write(frame({ event: 'message', message: body }));
      res.end('{}');
    });
  });
  server.on('upgrade', (req, socket) => {
    const topic = req.url.split('/')[1];
    const accept = crypto.createHash('sha1').update(req.headers['sec-websocket-key'] + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11').digest('base64');
    socket.write('HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ' + accept + '\r\n\r\n');
    if (!subs.has(topic)) subs.set(topic, new Set());
    subs.get(topic).add(socket); sockets.add(socket);
    socket.on('error', () => {});
    socket.on('data', (d) => { if ((d[0] & 15) === 8) socket.destroy(); });
    socket.on('close', () => { subs.get(topic).delete(socket); sockets.delete(socket); });
    socket.write(frame({ event: 'open' }));
  });
  return {
    listen: () => new Promise((r) => server.listen(0, '127.0.0.1', () => r('http://127.0.0.1:' + server.address().port))),
    close: () => { for (const s of sockets) s.destroy(); server.close(); }
  };
};
