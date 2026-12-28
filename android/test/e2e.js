'use strict';
// Emülatörde gerçek APK'yı sınar: paylaşım kodu üretimi ve PC'nin USB modülüyle görüntü + kontrol.
const assert = require('assert');
const fs = require('fs');
const { execFileSync } = require('child_process');
const { Phone, run } = require('../../src/usbphone');
const Link = require('../../src/renderer/link');

const PKG = 'dev.faikstark.desktunnel';
const apk = process.argv[2];
const adb = (...a) => execFileSync('adb', a, { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
const sh = (c) => adb('shell', c);
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const unescape = (s) => s.replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&#10;/g, '\n').replace(/&amp;/g, '&');

function dump() {
  try {
    sh('uiautomator dump /sdcard/ui.xml');
    const xml = adb('exec-out', 'cat', '/sdcard/ui.xml');
    return [...xml.matchAll(/<node [^>]*?text="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/g)]
      .map((m) => ({ text: unescape(m[1]), x: (+m[2] + +m[4]) >> 1, y: (+m[3] + +m[5]) >> 1 }));
  } catch { return []; }
}
async function find(re, tries = 30, scroll = true) {
  for (let i = 0; i < tries; i++) {
    const n = dump().find((x) => re.test(x.text));
    if (n) return n;
    // Sistem "yanıt vermiyor" pencereleri yavaş emülatörde çıkabilir
    const anr = dump().find((x) => /^Wait$/.test(x.text));
    if (anr) sh(`input tap ${anr.x} ${anr.y}`);
    else if (scroll && i % 3 === 2) sh('input swipe 500 1800 500 900 200');
    await wait(1000);
  }
  throw new Error('Ekranda bulunamadı: ' + re);
}
const tap = async (re) => { const n = await find(re); sh(`input tap ${n.x} ${n.y}`); await wait(1500); };
const shot = (name) => fs.writeFileSync('e2e-out/' + name + '.png', execFileSync('adb', ['exec-out', 'screencap', '-p'], { maxBuffer: 64 * 1024 * 1024 }));
const start = async () => { sh(`am force-stop ${PKG}`); sh(`am start -W -n ${PKG}/.MainActivity`); await wait(3000); };
const focus = () => sh('dumpsys window | grep mCurrentFocus || true').trim();

(async () => {
  fs.mkdirSync('e2e-out', { recursive: true });
  adb('install', '-r', apk);
  sh(`pm grant ${PKG} android.permission.POST_NOTIFICATIONS`);
  sh(`appops set ${PKG} PROJECT_MEDIA allow`);
  try {
    // 1) 10 haneli kod: PC kodu yazar, telefonda izin verilir, teklif gerçek ntfy.sh üzerinden gelir
    await start(); shot('1-ana');
    await tap(/^Ekranımı paylaş$/);
    await tap(/^10 haneli kodla paylaş$/);
    const code = (await find(/^[2-9A-HJ-NP-Z]{10}$/)).text;
    shot('2-kod');
    await wait(4000);
    const link = Link.socket(code, 'viewer');
    const inbox = [];
    link.onmessage = (e) => inbox.push(JSON.parse(e.data));
    await new Promise((res, rej) => { link.onopen = res; link.onerror = () => rej(new Error('ntfy.sh yok')); });
    link.send(JSON.stringify({ t: 'join', name: 'CI' }));
    await tap(/^İzin ver$/i);
    for (let i = 0; i < 30 && !inbox.some((m) => m.t === 'sig'); i++) await wait(1000);
    const sig = inbox.find((m) => m.t === 'sig');
    assert(sig, 'teklif gelmedi: ' + JSON.stringify(inbox));
    assert.strictEqual(sig.data.type, 'offer');
    assert(/m=video/.test(sig.data.sdp) && /m=application/.test(sig.data.sdp), sig.data.sdp);
    console.log('TAMAM 10 haneli kod: teklif', sig.data.sdp.length, 'bayt');
    link.close();

    // 1b) Telefondan telefona baştan sona: aynı emülatörde paylaşan + izleyen (gerçek ntfy.sh ve WebRTC)
    adb('root'); await wait(5000); adb('wait-for-device');
    adb('logcat', '-c');
    await start();
    await tap(/^Ekranımı paylaş$/);
    await tap(/^10 haneli kodla paylaş$/);
    const pair = (await find(/^[2-9A-HJ-NP-Z]{10}$/)).text;
    await wait(3000);
    console.log('LOG ' + sh(`am start -n ${PKG}/.ViewerActivity --es code ${pair} --es room ${pair} --es name CI2`));
    await wait(5000);
    // Ayrı görev: izleyici arkada çalışmaya devam ederken paylaşan ekranı öne gelir
    sh(`am start -n ${PKG}/.MainActivity -f 0x18000000`);
    await tap(/^İzin ver$/i);
    await wait(12000);
    // izleyici görevine geri dön ki görüntüyü çizsin
    sh('input keyevent KEYCODE_APP_SWITCH'); await wait(1500);
    sh('input keyevent KEYCODE_APP_SWITCH'); await wait(12000);
    const log = adb('logcat', '-d', '-s', 'DeskTunnel:I');
    fs.writeFileSync('e2e-out/baglanti.txt', log);
    console.log(log.replace(/^.*DeskTunnel: /gm, 'LOG ').split('\n').filter((l) => !/aday/.test(l)).join('\n'));
    shot('2b-telefondan-telefona');
    assert(/ICE CONNECTED/.test(log), 'telefondan telefona bağlanamadı');
    assert(/görüntü geldi/.test(log), 'bağlandı ama görüntü çizilmedi');
    console.log('TAMAM telefondan telefona bağlantı');

    // 1c) Telefon sunucu: paylaşan telefon sunucu olur, izleyici adres ve oda koduyla bağlanır
    adb('logcat', '-c');
    await start();
    await tap(/^Ekranımı paylaş$/);
    await tap(/^Bu telefonu sunucu yap$/);
    const room = (await find(/^\d{6}$/)).text;
    shot('2c-telefon-sunucu');
    console.log('LOG ' + dump().map((n) => n.text).filter(Boolean).join(' | '));
    sh(`am start -n ${PKG}/.ViewerActivity --es addr 127.0.0.1:8765 --es room ${room} --es name CI3`);
    await wait(4000);
    sh(`am start -n ${PKG}/.MainActivity -f 0x18000000`);
    await tap(/^İzin ver$/i);
    await wait(12000);
    sh('input keyevent KEYCODE_APP_SWITCH'); await wait(1500);
    sh('input keyevent KEYCODE_APP_SWITCH'); await wait(12000);
    const log2 = adb('logcat', '-d', '-s', 'DeskTunnel:I');
    console.log(log2.replace(/^.*DeskTunnel: /gm, 'LOG '));
    assert(/ICE CONNECTED/.test(log2) && /görüntü geldi/.test(log2), 'telefon sunucu ile bağlanamadı');
    console.log('TAMAM telefon sunucu ile bağlantı');

    // 2) USB modu
    // force-stop erişilebilirlik iznini sildiği için izin uygulama açıldıktan sonra verilir
    await start();
    sh(`settings put secure enabled_accessibility_services ${PKG}/${PKG}.ControlService`);
    sh('settings put secure accessibility_enabled 1');
    await wait(2000);
    await tap(/^USB kablo ile PC$/);
    await tap(/^USB modunu başlat$/);
    const usbCode = (await find(/^USB kodu: \d{6}$/)).text.slice(-6);
    shot('3-usb');
    await wait(5000); // uiautomator erişilebilirlik servisini kısa süre durdurur

    const phone = new Phone();
    await assert.rejects(() => phone.connect('000000', () => {}, () => {}), /Kod yanlış/);
    await wait(1000);
    const got = { frames: 0, keys: 0, bytes: 0, hello: null, sps: false };
    await phone.connect(usbCode, (type, data) => {
      if (type === 'J') { const m = JSON.parse(data.toString()); if (m.t === 'hello') got.hello = m; else console.log('telefon:', m.msg); return; }
      got.frames++; got.bytes += data.length;
      if (data[0] === 1) { got.keys++; if (data.subarray(1, 6).equals(Buffer.from([0, 0, 0, 1, 0x67]))) got.sps = true; }
    }, () => console.log('bağlantı kapandı'));
    await wait(5000);
    console.log('görüntü:', JSON.stringify(got), focus());
    assert.strictEqual(got.hello.control, true, 'erişilebilirlik servisi bağlı değil');
    assert(got.keys >= 1 && got.sps && got.frames > 5, 'H.264 görüntü gelmedi');
    console.log('TAMAM USB görüntü');

    // 3) Kontrol: ana ekran komutu ve dokunma
    assert(focus().includes(PKG), focus());
    phone.send({ t: 'key', k: 'home' });
    await wait(3000);
    assert(!focus().includes(PKG), 'ana ekran komutu çalışmadı: ' + focus());
    console.log('TAMAM tuş komutu');
    sh(`am start -W -n ${PKG}/.MainActivity`); await wait(2500);
    // "Paylaşımı durdur" dışında güvenli bir hedef: bildirim panelini aşağı sürükle
    phone.send({ t: 'mm', x: 0.5, y: 0.005 }); phone.send({ t: 'md', b: 0 });
    for (let i = 1; i <= 10; i++) { await wait(30); phone.send({ t: 'mm', x: 0.5, y: 0.005 + i * 0.07 }); }
    phone.send({ t: 'mu', b: 0 });
    await wait(3000);
    shot('4-dokunma');
    assert(/NotificationShade/.test(focus()), 'sürükleme çalışmadı: ' + focus());
    console.log('TAMAM dokunma ve sürükleme');
    phone.close();
    console.log('Emülatör testleri geçti');
  } catch (e) {
    try {
      console.log(adb('logcat', '-d', '-s', 'DeskTunnel:I', 'ActivityTaskManager:I').split('\n').filter((l) => /DeskTunnel|AndroidRuntime/.test(l) && !/aday/.test(l)).slice(-60).join('\n').replace(/^.*?(DeskTunnel|ActivityTaskManager): /gm, 'LOG '));
      console.log('LOG ekran: ' + dump().map((n) => n.text).filter(Boolean).join(' | '));
      console.log('LOG odak: ' + focus());
    } catch (x) { console.log('LOG okunamadı ' + x.message); }
    try { shot('hata'); fs.writeFileSync('e2e-out/logcat.txt', adb('logcat', '-d')); console.log(adb('logcat', '-d', '-s', 'AndroidRuntime:E').slice(-4000)); } catch { /* cihaz yok */ }
    console.error(e);
    process.exit(1);
  }
  process.exit(0);
})();
