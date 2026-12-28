'use strict';
// Android (Java) çekirdeği ile PC (JS) çekirdeği uyumlu mu? Gerekli: javac. node android/test/interop.js
const assert = require('assert');
const { execFileSync, spawn } = require('child_process');
const fs = require('fs'); const os = require('os'); const path = require('path');
const { createServer } = require('../../src/server');
const Link = require('../../src/renderer/link');
const { Parser } = require('../../src/usbproto');

const out = fs.mkdtempSync(path.join(os.tmpdir(), 'dt-java-'));
const src = path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'dev', 'faikstark', 'desktunnel');
execFileSync('javac', ['-d', out, path.join(src, 'Seal.java'), path.join(src, 'Signal.java'), path.join(src, 'WsServer.java'), path.join(src, 'WsClient.java'), path.join(src, 'Frames.java'), path.join(__dirname, 'dev', 'faikstark', 'desktunnel', 'InteropMain.java')]);
const java = (...a) => execFileSync('java', ['-Dstdout.encoding=UTF-8', '-cp', out, 'dev.faikstark.desktunnel.InteropMain', ...a], { encoding: 'utf8', env: { ...process.env, LC_ALL: 'C.UTF-8' } }).trim();

(async () => {
  const obj = { type: 'offer', sdp: 'v=0\r\nğüşiöç\r\n'.repeat(60) };
  const code = Link.newCode();
  const keys = await Link.derive(code);
  const [topic, sealed] = java('seal', code, Buffer.from(JSON.stringify(obj)).toString('base64')).split(/\r?\n/);
  assert.strictEqual(topic, keys.topic);
  assert.deepStrictEqual(await Link.open(keys.key, sealed), obj);
  assert.deepStrictEqual(JSON.parse(Buffer.from(java('open', code, await Link.seal(keys.key, obj)), 'base64').toString()), obj);

  const got = [];
  const bytes = Buffer.from(java('frames'), 'base64');
  const p = new Parser((type, data) => got.push([type, data]));
  for (let i = 0; i < bytes.length; i += 1000) p.push(bytes.subarray(i, i + 1000));
  assert.strictEqual(got.length, 2);
  assert.strictEqual(got[0][0], 'J'); assert.strictEqual(got[0][1].toString(), '{"t":"hello"}');
  assert.strictEqual(got[1][0], 'V'); assert.strictEqual(got[1][1].length, 70000); assert.strictEqual(got[1][1][69999], 7);

  // parçalı gelen büyük mesaj eksiksiz birleşmeli
  const ntfy = require('../../test/fake-ntfy')();
  const base = await ntfy.listen();
  const long = 'ğ'.repeat(3000);
  const recv = spawn('java', ['-Dstdout.encoding=UTF-8', '-cp', out, 'dev.faikstark.desktunnel.InteropMain', 'recv', base.replace('http', 'ws') + '/konu/ws']);
  let first = ''; recv.stdout.on('data', (d) => { first += d; });
  await new Promise((r) => recv.on('exit', r));
  assert(first.includes('"open"'), first);
  const recv2 = spawn('java', ['-Dstdout.encoding=UTF-8', '-cp', out, 'dev.faikstark.desktunnel.InteropMain', 'recvbig', base.replace('http', 'ws') + '/buyuk/ws']);
  let got2 = ''; recv2.stdout.on('data', (d) => { got2 += d; if (got2.includes('open') && !recv2.sent) { recv2.sent = true; fetch(base + '/buyuk', { method: 'POST', body: long }); } });
  await new Promise((r) => recv2.on('exit', r));
  assert(got2.includes(long), 'parçalı mesaj birleşmedi: ' + got2.length);
  ntfy.close();

  // telefonun kendi sunucusu: tarayıcı istemcisiyle küçük ve büyük mesaj
  const phone = spawn('java', ['-cp', out, 'dev.faikstark.desktunnel.InteropMain', 'serve']);
  const phonePort = await new Promise((r) => phone.stdout.once('data', (d) => r(String(d).trim())));
  const echo = new WebSocket('ws://127.0.0.1:' + phonePort);
  await new Promise((r) => { echo.onopen = r; });
  for (const n of [5, 300, 70000]) {
    const back = new Promise((r) => { echo.onmessage = (e) => r(e.data); });
    echo.send('x'.repeat(n));
    assert.strictEqual((await back).length, n);
  }
  echo.close();
  await new Promise((r) => phone.on('exit', r));

  const srv = createServer(); const port = await srv.listen(0, '127.0.0.1');
  const child = spawn('java', ['-Dstdout.encoding=UTF-8', '-cp', out, 'dev.faikstark.desktunnel.InteropMain', 'ws', '127.0.0.1:' + port]);
  let log = ''; let viewer = null;
  child.stderr.on('data', (d) => process.stderr.write(d));
  child.stdout.on('data', (d) => {
    log += d;
    if (!viewer && log.includes('ready')) {
      viewer = new WebSocket('ws://127.0.0.1:' + port);
      viewer.onopen = () => viewer.send(JSON.stringify({ t: 'join', room: 'JAVA1234', role: 'viewer', name: 'PC' }));
      viewer.onmessage = (e) => { const m = JSON.parse(e.data); if (m.t === 'sig') { assert.strictEqual(m.data.sdp.length, 70000); viewer.send(JSON.stringify({ t: 'sig', data: { type: 'answer', sdp: 'y'.repeat(300) } })); } };
    }
  });
  const exit = await new Promise((r) => child.on('exit', r));
  assert.strictEqual(exit, 0, log);
  assert(/got 3\d\d/.test(log), log);
  if (viewer) viewer.close();
  await srv.close();
  console.log('Java-PC uyum testleri geçti');
})().catch((e) => { console.error(e); process.exit(1); });
