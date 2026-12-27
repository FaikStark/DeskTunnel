'use strict';
// Çekirdek testler (Electron gerektirmez): node test/run.js
const assert = require('assert');
const { createServer } = require('../src/server');
const { toCommands } = require('../src/input');
const Link = require('../src/renderer/link');
const fakeNtfy = require('./fake-ntfy');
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
  // --- 10 karakterlik kod ve şifreleme ---
  const code = Link.newCode();
  assert(/^[2-9A-HJ-NP-Z]{10}$/.test(code));
  assert.strictEqual(Link.normalize(' ' + code.slice(0, 5).toLowerCase() + '-' + code.slice(5) + ' '), code);
  assert.throws(() => Link.normalize('ABC'), /10 karakter/);
  const k = await Link.derive(code);
  assert.deepStrictEqual(await Link.open(k.key, await Link.seal(k.key, { a: 'ğ' })), { a: 'ğ' });
  await assert.rejects(async () => Link.open((await Link.derive(Link.newCode())).key, await Link.seal(k.key, { a: 1 })));

  // --- kodla tanışma (sahte ntfy) ---
  const ntfy = fakeNtfy();
  const base = await ntfy.listen();
  const open = (role, c, waitMs) => {
    const s = Link.socket(c, role, base, waitMs); const got = [];
    s.onmessage = (e) => got.push(JSON.parse(e.data));
    return new Promise((res) => { s.onopen = () => res({ s, got, send: (m) => s.send(JSON.stringify(m)) }); });
  };
  const lh = await open('host', code); const lv = await open('viewer', code);
  lh.send({ t: 'join' }); lv.send({ t: 'join', name: 'PC' });
  await wait(400);
  assert(lh.got.some((m) => m.t === 'peer' && m.name === 'PC'));
  lh.send({ t: 'sig', data: { sdp: 'teklif' } }); await wait(300);
  assert(lv.got.some((m) => m.t === 'sig' && m.data.sdp === 'teklif'));
  lv.send({ t: 'sig', data: { sdp: 'cevap' } }); await wait(300);
  assert(lh.got.some((m) => m.t === 'sig' && m.data.sdp === 'cevap'));
  const other = await open('viewer', code); other.send({ t: 'join', name: 'X' }); await wait(400);
  assert(other.got.some((m) => m.t === 'error'), 'ikinci kişi reddedilmeli');
  lh.send({ t: 'deny' }); await wait(300);
  assert(lv.got.some((m) => m.t === 'denied'));
  const lost = await open('viewer', Link.newCode(), 300); lost.send({ t: 'join', name: 'Y' }); await wait(600);
  assert(lost.got.some((m) => m.t === 'error'), 'yanlış kod hata vermeli');
  for (const c of [lh, lv, other, lost]) c.s.close();
  await wait(300); ntfy.close();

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
