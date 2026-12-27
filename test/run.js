'use strict';
// Çekirdek testler (Electron gerektirmez): node test/run.js
const assert = require('assert');
const { createServer } = require('../src/server');
const { toCommands } = require('../src/input');
const Codec = require('../src/renderer/codec');
const { Parser } = require('../src/usbproto');
const { parseDevices } = require('../src/usbphone');

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
function client(port) {
  const ws = new WebSocket('ws://127.0.0.1:' + port);
  const got = [];
  ws.onmessage = (e) => got.push(JSON.parse(e.data));
  const ready = new Promise((res, rej) => { ws.onopen = res; ws.onerror = rej; });
  return { ws, got, ready, send: (o) => ws.send(JSON.stringify(o)) };
}

(async () => {
  // --- kod sıkıştırma ---
  const sdp = 'v=0\r\n' + 'a=candidate:1 1 udp 2122260223 192.168.1.5 54321 typ host\r\n'.repeat(40);
  const code = await Codec.encode({ type: 'offer', sdp });
  assert(code.startsWith('DT1.') && code.length < sdp.length);
  assert.deepStrictEqual(await Codec.decode('  ' + code.slice(0, 20) + '\n' + code.slice(20) + ' '), { type: 'offer', sdp });
  await assert.rejects(() => Codec.decode('merhaba'), /geçersiz/);
  await assert.rejects(() => Codec.decode('DT1.AAAA'), /okunamadı/);

  // --- fare/klavye komutları ---
  const px = { x: 0, y: 0, w: 1920, h: 1080 };
  assert.deepStrictEqual(toCommands({ t: 'mm', x: 0.5, y: 0.5 }, px), ['m 960 540']);
  assert.deepStrictEqual(toCommands({ t: 'mm', x: 2, y: -1 }, px), ['m 1919 0']);
  assert.deepStrictEqual(toCommands({ t: 'md', b: 0 }, px), ['b 2']);
  assert.deepStrictEqual(toCommands({ t: 'mu', b: 2 }, px), ['b 16']);
  assert.deepStrictEqual(toCommands({ t: 'wh', dy: 100 }, px), ['w -100']);
  assert.deepStrictEqual(toCommands({ t: 'kd', vk: 65 }, px), ['k 65 0']);
  assert.deepStrictEqual(toCommands({ t: 'ku', vk: 37, ext: true }, px), ['k 37 3']);
  for (const bad of [null, 'x', { t: 'mm', x: 'a', y: 1 }, { t: 'md', b: 9 }, { t: 'kd', vk: 0 }, { t: 'kd', vk: 999 }, { t: 'rm -rf' }, { t: 'wh' }]) assert.deepStrictEqual(toCommands(bad, px), []);
  assert.deepStrictEqual(toCommands({ t: 'mm', x: 0.5, y: 0.5 }, { x: 1920, y: 0, w: 1920, h: 1080 }), ['m 2880 540']);

  // --- yazı ve USB paketleri ---
  assert.deepStrictEqual(toCommands({ t: 'txt', s: 'ğ' }, px), ['t HwE=']);
  assert.deepStrictEqual(toCommands({ t: 'txt', s: '' }, px), []);
  assert.deepStrictEqual(toCommands({ t: 'txt', s: 'x'.repeat(501) }, px), []);
  const packets = [];
  const parser = new Parser((t, d) => packets.push([t, d.toString()]));
  const pkt = Buffer.from([74, 0, 0, 0, 2, 104, 105]);
  for (const b of Buffer.concat([pkt, pkt])) parser.push(Buffer.from([b]));
  assert.deepStrictEqual(packets, [['J', 'hi'], ['J', 'hi']]);
  assert.throws(() => new Parser(() => {}).push(Buffer.from([86, 255, 255, 255, 255])));
  assert.deepStrictEqual(parseDevices('List of devices attached\nABC123\tdevice\nZZ\tunauthorized\n\n'), [{ id: 'ABC123', state: 'device' }, { id: 'ZZ', state: 'unauthorized' }]);

  // --- aracı sunucu ---
  const srv = createServer();
  const port = await srv.listen(0, '127.0.0.1');
  const host = client(port); const viewer = client(port);
  await Promise.all([host.ready, viewer.ready]);
  viewer.send({ t: 'join', room: 'ODA12345', role: 'viewer', name: 'Ali' });
  await wait(80);
  assert.strictEqual(viewer.got[0].t, 'error'); // oda yok
  host.send({ t: 'join', room: 'ODA12345', role: 'host' });
  await wait(80);
  assert.strictEqual(host.got[0].t, 'joined');
  viewer.send({ t: 'join', room: 'ODA12345', role: 'viewer', name: 'Ali' });
  await wait(80);
  assert.strictEqual(host.got[1].t, 'peer'); assert.strictEqual(host.got[1].name, 'Ali');
  const big = 'x'.repeat(70000); // 64 KB üstü çerçeve
  host.send({ t: 'sig', data: { type: 'offer', sdp: big } });
  await wait(120);
  const sig = viewer.got.find((m) => m.t === 'sig');
  assert(sig && sig.data.sdp.length === 70000);
  viewer.send({ t: 'sig', data: { type: 'answer', sdp: 'cevap' } });
  await wait(80);
  assert.strictEqual(host.got.find((m) => m.t === 'sig').data.sdp, 'cevap');
  // ikinci izleyici reddedilir
  const v2 = client(port); await v2.ready;
  v2.send({ t: 'join', room: 'ODA12345', role: 'viewer', name: 'Veli' });
  await wait(80);
  assert.strictEqual(v2.got[0].t, 'error');
  // ev sahibi çıkınca izleyiciye haber gider, oda silinir
  host.ws.close(); await wait(120);
  assert(viewer.got.some((m) => m.t === 'gone'));
  assert.strictEqual(srv.rooms.size, 0);
  // geçersiz oda kodu
  const v3 = client(port); await v3.ready;
  v3.send({ t: 'join', room: '../x', role: 'host' }); await wait(80);
  assert.strictEqual(v3.got[0].t, 'error');
  for (const c of [host, viewer, v2, v3]) { try { c.ws.close(); } catch { /* kapalı */ } }
  await srv.close();

  console.log('Tüm testler geçti');
})().catch((e) => { console.error('TEST HATASI:', e); process.exit(1); });
