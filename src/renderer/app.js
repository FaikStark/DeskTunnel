'use strict';
(() => {
  const root = document.getElementById('root');
  const ICE = [{ urls: 'stun:stun.l.google.com:19302' }];
  const h = (tag, attrs = {}, ...kids) => {
    const e = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs)) {
      if (k === 'onclick' || k === 'oninput' || k === 'onchange') e[k] = v;
      else if (k === 'class') e.className = v;
      else if (v === true) e.setAttribute(k, '');
      else if (v !== false && v != null) e.setAttribute(k, v);
    }
    for (const c of kids.flat()) if (c != null && c !== false) e.append(c.nodeType ? c : document.createTextNode(String(c)));
    return e;
  };
  const call = async (p) => { const r = await p; if (!r.ok) throw new Error(r.error); return r.data; };
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

  // ---- oturum durumu ----
  let S = null; // { role, pc, dc, ws, stream, control, pressed:Set, ended, peer, usb, decoder }
  let lowData = false;
  const newSessionKeep = () => { if (S) endSession(); S = { role: 'viewer', control: true, pressed: new Set(), ended: false }; return S; };
  const newSession = (role) => { endSession(); S = { role, pc: null, dc: null, ws: null, stream: null, control: true, pressed: new Set(), ended: false }; return S; };

  function endSession(msg) {
    const s = S; if (!s || s.ended) return;
    s.ended = true; S = null;
    try { if (s.dc) s.dc.close(); } catch { /* kapalı */ }
    try { if (s.pc) s.pc.close(); } catch { /* kapalı */ }
    try { if (s.ws) s.ws.close(); } catch { /* kapalı */ }
    if (s.usb) window.api.usbDisconnect();
    try { if (s.decoder) s.decoder.close(); } catch { /* kapalı */ }
    if (s.stream) s.stream.getTracks().forEach((t) => t.stop());
    window.api.inputStop();
    for (const id of ['remote', 'banner', 'modal']) { const e = document.getElementById(id); if (e) e.remove(); }
    window.onkeydown = null; window.onkeyup = null;
    home(msg);
  }

  async function waitIce(pc) {
    if (pc.iceGatheringState === 'complete') return;
    await new Promise((res) => {
      const t = setTimeout(res, 6000);
      pc.addEventListener('icegatheringstatechange', () => { if (pc.iceGatheringState === 'complete') { clearTimeout(t); res(); } });
    });
  }

  function makePC(s) {
    const pc = new RTCPeerConnection({ iceServers: ICE });
    s.pc = pc;
    pc.onconnectionstatechange = () => {
      if (!S || S !== s) return;
      if (pc.connectionState === 'connected') onConnected(s);
      else if (['failed', 'closed'].includes(pc.connectionState)) endSession('Bağlantı kesildi ya da kurulamadı. Ağ doğrudan bağlantıya izin vermiyor olabilir; sunucu yöntemini dene.');
      else if (pc.connectionState === 'disconnected') setTimeout(() => { if (S === s && pc.connectionState === 'disconnected') endSession('Bağlantı koptu.'); }, 8000);
    };
    return pc;
  }

  // ---- bağlantı kurulunca ----
  async function onConnected(s) {
    if (s.up) return; s.up = true;
    if (s.role === 'host') {
      if (lowData) await saveData(s.pc);
      if (s.control) { try { await call(window.api.inputStart()); } catch { /* desteklenmiyor */ } }
      document.body.append(h('div', { id: 'banner' }, 'Uzaktan bağlantı etkin' + (s.control ? ' (kontrol açık)' : ' (yalnızca izleme)'), h('button', { class: 'btn danger', onclick: () => endSession('Bağlantıyı sen kestin.') }, 'Kes')));
    } else {
      remoteView(s);
    }
  }

  // Az internet modu: düşük bit hızı, kare sayısı ve çözünürlük
  async function saveData(pc) {
    for (const sender of pc.getSenders()) {
      const p = sender.getParameters();
      for (const e of p.encodings || []) { e.maxBitrate = 400000; e.maxFramerate = 12; e.scaleResolutionDownBy = 1.5; }
      try { await sender.setParameters(p); } catch { /* desteklenmiyor */ }
    }
  }

  // ---- paylaşan tarafta kontrol mesajları ----
  function hostChannel(s, dc) {
    dc.onopen = () => dc.send(JSON.stringify({ t: 'hello', platform: 'win32' }));
    dc.onmessage = (ev) => {
      if (!s.control) return;
      let m; try { m = JSON.parse(ev.data); } catch { return; }
      if (m && m.t === 'kd') s.pressed.add(m.vk + ':' + (m.ext ? 1 : 0));
      if (m && m.t === 'ku') s.pressed.delete(m.vk + ':' + (m.ext ? 1 : 0));
      window.api.inputEvent(m);
    };
    dc.onclose = () => { for (const k of s.pressed) { const [vk, ext] = k.split(':'); window.api.inputEvent({ t: 'ku', vk: +vk, ext: ext === '1' }); } s.pressed.clear(); };
  }

  async function captureScreen() {
    try { return await navigator.mediaDevices.getDisplayMedia({ video: { frameRate: 30 }, audio: false }); }
    catch { throw new Error('Ekran yakalanamadı'); }
  }

  // ---- paylaşan: koda göre ----
  async function hostByCode(box, control) {
    const s = newSession('host'); s.control = control;
    s.stream = await captureScreen();
    const pc = makePC(s);
    s.stream.getTracks().forEach((t) => pc.addTrack(t, s.stream));
    s.dc = pc.createDataChannel('ctl'); hostChannel(s, s.dc);
    await pc.setLocalDescription(await pc.createOffer());
    await waitIce(pc);
    const code = await Codec.encode({ type: 'offer', sdp: pc.localDescription.sdp });
    const answer = h('textarea', { placeholder: 'Karşı tarafın "cevap kodu"nu buraya yapıştır' });
    const err = h('div', { class: 'err' });
    box.replaceChildren(
      h('p', {}, '1) Bu kodu bağlanacak kişiye gönder:'),
      h('textarea', { readonly: true }, code),
      h('div', { class: 'row' }, h('button', { class: 'btn', onclick: () => window.api.copy(code) }, 'Kodu kopyala')),
      h('p', {}, '2) Onun gönderdiği cevap kodunu yapıştır:'), answer,
      h('div', { class: 'row' }, h('button', { class: 'btn pri', onclick: async () => {
        err.textContent = '';
        try { await pc.setRemoteDescription(await Codec.decode(answer.value)); err.textContent = 'Bağlanıyor…'; }
        catch (e) { err.textContent = e.message; }
      } }, 'Bağlan'), h('button', { class: 'btn', onclick: async () => { answer.value = await call(window.api.paste()); } }, 'Panodan yapıştır'), h('button', { class: 'btn danger', onclick: () => endSession() }, 'İptal')),
      err);
  }

  // ---- bağlanan: koda göre ----
  async function viewerByCode(box) {
    const offer = h('textarea', { placeholder: 'Paylaşan kişinin gönderdiği kodu buraya yapıştır' });
    const err = h('div', { class: 'err' });
    box.replaceChildren(
      h('p', {}, '1) Paylaşan kişinin kodunu yapıştır:'), offer,
      h('div', { class: 'row' }, h('button', { class: 'btn', onclick: async () => { offer.value = await call(window.api.paste()); } }, 'Panodan yapıştır'),
        h('button', { class: 'btn pri', onclick: async () => {
          err.textContent = '';
          try {
            const o = await Codec.decode(offer.value);
            if (o.type !== 'offer') throw new Error('Bu bir cevap kodu. Paylaşanın ilk kodunu yapıştır');
            const s = newSession('viewer'); viewerPC(s);
            await s.pc.setRemoteDescription(o);
            await s.pc.setLocalDescription(await s.pc.createAnswer());
            await waitIce(s.pc);
            const code = await Codec.encode({ type: 'answer', sdp: s.pc.localDescription.sdp });
            box.replaceChildren(h('p', {}, '2) Bu cevap kodunu paylaşan kişiye gönder. O "Bağlan" deyince bağlantı kurulur:'),
              h('textarea', { readonly: true }, code),
              h('div', { class: 'row' }, h('button', { class: 'btn', onclick: () => window.api.copy(code) }, 'Kodu kopyala'), h('button', { class: 'btn danger', onclick: () => endSession() }, 'İptal')),
              h('div', { class: 'mut' }, 'Bekleniyor…'));
          } catch (e) { err.textContent = e.message; if (S) endSession(); }
        } }, 'Cevap kodu üret')),
      err);
  }

  function viewerPC(s) {
    const pc = makePC(s);
    pc.ontrack = (ev) => { s.remote = ev.streams[0] || new MediaStream([ev.track]); if (s.up) attach(s); };
    pc.ondatachannel = (ev) => {
      s.dc = ev.channel;
      s.dc.onmessage = (e) => { let m; try { m = JSON.parse(e.data); } catch { return; } if (m && m.t === 'hello') setPeer(s, m.platform); };
    };
    return pc;
  }

  // ---- sunucu ile ----
  const wsUrl = (v) => { let u = String(v || '').trim(); if (!u) throw new Error('Sunucu adresini yaz'); if (!/^wss?:\/\//.test(u)) u = 'ws://' + u; if (!/:\d+(\/|$)/.test(u.replace(/^wss?:\/\//, ''))) u += ':8765'; return u; };

  async function hostByServer(box, control, addr, room) {
    const s = newSession('host'); s.control = control;
    const url = wsUrl(addr);
    s.stream = await captureScreen();
    const ws = new WebSocket(url); s.ws = ws;
    const status = h('div', { class: 'mut' }, 'Sunucuya bağlanılıyor…');
    box.replaceChildren(h('p', {}, 'Oda kodu (karşı tarafa söyle):'), h('div', { class: 'big' }, room), status, h('div', { class: 'row' }, h('button', { class: 'btn danger', onclick: () => endSession() }, 'İptal')));
    ws.onopen = () => ws.send(JSON.stringify({ t: 'join', room, role: 'host' }));
    ws.onerror = () => { if (S === s) endSession('Sunucuya bağlanılamadı: ' + url); };
    ws.onclose = () => { if (S === s && !s.up) endSession('Sunucu bağlantısı kapandı.'); };
    ws.onmessage = async (ev) => {
      let m; try { m = JSON.parse(ev.data); } catch { return; }
      if (m.t === 'joined') status.textContent = 'Hazır. Bağlanacak kişi bekleniyor…';
      else if (m.t === 'error') endSession(m.msg);
      else if (m.t === 'peer') {
        if (!(await confirmBox('Bağlantı isteği', `"${m.name}" ekranını görmek${control ? ' ve kontrol etmek' : ''} istiyor. İzin veriyor musun?`))) { ws.send(JSON.stringify({ t: 'deny' })); status.textContent = 'İstek reddedildi. Bekleniyor…'; return; }
        const pc = makePC(s);
        s.stream.getTracks().forEach((t) => pc.addTrack(t, s.stream));
        s.dc = pc.createDataChannel('ctl'); hostChannel(s, s.dc);
        await pc.setLocalDescription(await pc.createOffer());
        await waitIce(pc);
        ws.send(JSON.stringify({ t: 'sig', data: { type: 'offer', sdp: pc.localDescription.sdp } }));
        status.textContent = 'Bağlanıyor…';
      } else if (m.t === 'sig' && s.pc && m.data && m.data.type === 'answer') {
        await s.pc.setRemoteDescription({ type: 'answer', sdp: String(m.data.sdp) });
      } else if (m.t === 'peer-left' && !s.up) { try { s.pc.close(); } catch { /* kapalı */ } s.pc = null; status.textContent = 'Kullanıcı ayrıldı. Bekleniyor…'; }
    };
  }

  async function viewerByServer(box, addr, room, name) {
    const s = newSession('viewer');
    const url = wsUrl(addr);
    const ws = new WebSocket(url); s.ws = ws;
    const status = h('div', { class: 'mut' }, 'Sunucuya bağlanılıyor…');
    box.replaceChildren(status, h('div', { class: 'row' }, h('button', { class: 'btn danger', onclick: () => endSession() }, 'İptal')));
    ws.onopen = () => ws.send(JSON.stringify({ t: 'join', room, role: 'viewer', name }));
    ws.onerror = () => { if (S === s) endSession('Sunucuya bağlanılamadı: ' + url); };
    ws.onclose = () => { if (S === s && !s.up) endSession('Sunucu bağlantısı kapandı.'); };
    ws.onmessage = async (ev) => {
      let m; try { m = JSON.parse(ev.data); } catch { return; }
      if (m.t === 'joined') status.textContent = 'Odaya girildi. Paylaşan kişinin onayı bekleniyor…';
      else if (m.t === 'error') endSession(m.msg);
      else if (m.t === 'denied') endSession('Paylaşan kişi isteği reddetti.');
      else if (m.t === 'gone') endSession('Paylaşan kişi ayrıldı.');
      else if (m.t === 'sig' && m.data && m.data.type === 'offer') {
        const pc = viewerPC(s);
        await pc.setRemoteDescription({ type: 'offer', sdp: String(m.data.sdp) });
        await pc.setLocalDescription(await pc.createAnswer());
        await waitIce(pc);
        ws.send(JSON.stringify({ t: 'sig', data: { type: 'answer', sdp: pc.localDescription.sdp } }));
        status.textContent = 'Bağlanıyor…';
      }
    };
  }

  // ---- bağlanan tarafın uzak ekranı ----
  const VK = { Enter: 13, Escape: 27, Backspace: 8, Tab: 9, Space: 32, ShiftLeft: 160, ShiftRight: 161, ControlLeft: 162, ControlRight: 163, AltLeft: 164, AltRight: 165, MetaLeft: 91, MetaRight: 92, CapsLock: 20,
    ArrowLeft: 37, ArrowUp: 38, ArrowRight: 39, ArrowDown: 40, Delete: 46, Home: 36, End: 35, PageUp: 33, PageDown: 34, Insert: 45,
    Semicolon: 186, Equal: 187, Comma: 188, Minus: 189, Period: 190, Slash: 191, Backquote: 192, BracketLeft: 219, Backslash: 220, BracketRight: 221, Quote: 222, IntlBackslash: 226 };
  const EXT = new Set(['ArrowLeft', 'ArrowUp', 'ArrowRight', 'ArrowDown', 'Delete', 'Home', 'End', 'PageUp', 'PageDown', 'Insert', 'ControlRight', 'AltRight', 'MetaLeft', 'MetaRight']);
  const vkOf = (code) => {
    if (/^Key[A-Z]$/.test(code)) return code.charCodeAt(3);
    if (/^Digit[0-9]$/.test(code)) return code.charCodeAt(5);
    if (/^F([1-9]|1[0-2])$/.test(code)) return 111 + Number(code.slice(1));
    return VK[code] || 0;
  };

  function attach(s) { const v = document.getElementById('vid'); if (v && s.remote && v.srcObject !== s.remote) { v.srcObject = s.remote; v.play().catch(() => {}); } }

  function setPeer(s, platform) {
    s.peer = platform;
    const keys = document.getElementById('phonekeys');
    if (keys) keys.hidden = platform !== 'android';
  }

  function remoteView(s) {
    let control = true;
    const usb = !!s.usb;
    const vid = usb ? h('canvas', { id: 'vid', tabindex: '0' }) : h('video', { id: 'vid', autoplay: true, muted: true, playsinline: true, tabindex: '0' });
    const send = (m) => {
      if (!control) return;
      if (usb) window.api.usbSend(m); else if (s.dc && s.dc.readyState === 'open') s.dc.send(JSON.stringify(m));
    };
    const ctl = h('button', { class: 'btn', onclick: () => { control = !control; ctl.textContent = control ? 'Kontrol: açık' : 'Kontrol: kapalı'; vid.focus(); } }, 'Kontrol: açık');
    const phoneBtn = (label, k) => h('button', { class: 'btn', onclick: () => { send({ t: 'key', k }); vid.focus(); } }, label);
    const keys = h('span', { id: 'phonekeys', class: 'keys' }, phoneBtn('◀ Geri', 'back'), phoneBtn('● Ana ekran', 'home'), phoneBtn('■ Uygulamalar', 'recents'), phoneBtn('Bildirimler', 'notifications'));
    keys.hidden = s.peer !== 'android';
    const el = h('div', { id: 'remote' }, h('div', { id: 'bar' }, h('strong', {}, 'DeskTunnel'), h('span', { class: 'mut' }, usb ? 'Telefon (USB kablo)' : 'Uzak ekran'), h('div', { class: 'sp' }), keys, ctl,
      h('button', { class: 'btn', onclick: () => (document.fullscreenElement ? document.exitFullscreen() : el.requestFullscreen()) }, 'Tam ekran'),
      h('button', { class: 'btn danger', onclick: () => endSession('Bağlantıyı kestin.') }, 'Bağlantıyı kes')), vid);
    document.body.append(el);
    if (!usb) attach(s);
    const pos = (e) => {
      const r = vid.getBoundingClientRect(); const vw = usb ? vid.width : vid.videoWidth, vh = usb ? vid.height : vid.videoHeight; if (!vw || !vh) return null;
      const k = Math.min(r.width / vw, r.height / vh); const cw = vw * k, ch = vh * k;
      const x = (e.clientX - r.left - (r.width - cw) / 2) / cw, y = (e.clientY - r.top - (r.height - ch) / 2) / ch;
      return x < 0 || x > 1 || y < 0 || y > 1 ? null : { x, y };
    };
    let pend = null;
    vid.onmousemove = (e) => { const p = pos(e); if (!p) return; if (!pend) requestAnimationFrame(() => { if (pend) send({ t: 'mm', ...pend }); pend = null; }); pend = p; };
    vid.onmousedown = (e) => { vid.focus(); const p = pos(e); if (p) { pend = null; send({ t: 'mm', ...p }); send({ t: 'md', b: e.button }); } e.preventDefault(); };
    vid.onmouseup = (e) => { const p = pos(e); if (p) { pend = null; send({ t: 'mm', ...p }); } send({ t: 'mu', b: e.button }); e.preventDefault(); };
    vid.oncontextmenu = (e) => e.preventDefault();
    vid.onwheel = (e) => { send({ t: 'wh', dy: Math.max(-1200, Math.min(1200, e.deltaY * (e.deltaMode === 1 ? 40 : 1))) }); e.preventDefault(); };
    window.onkeydown = (e) => {
      if (!control) return;
      // Telefona yazarken karakterler doğrudan metin olarak gider (Türkçe harfler dahil)
      if (s.peer === 'android') {
        const special = { Backspace: 'backspace', Enter: 'enter', Escape: 'back' }[e.key];
        if (special) send({ t: 'key', k: special });
        else if (e.key.length === 1 && (!e.ctrlKey || e.altKey) && !e.metaKey) send({ t: 'txt', s: e.key });
        else return;
        e.preventDefault(); return;
      }
      const vk = vkOf(e.code); if (!vk) return; send({ t: 'kd', vk, ext: EXT.has(e.code) }); e.preventDefault();
    };
    window.onkeyup = (e) => { const vk = vkOf(e.code); if (!vk || !control || s.peer === 'android') return; send({ t: 'ku', vk, ext: EXT.has(e.code) }); e.preventDefault(); };
    vid.focus();
  }

  // ---- USB kablo ile telefon ----
  const avcCodec = (au) => {
    for (let i = 0; i + 4 < au.length; i++) {
      if (au[i] === 0 && au[i + 1] === 0 && au[i + 2] === 1 && (au[i + 3] & 0x1f) === 7) {
        return 'avc1.' + [au[i + 4], au[i + 5], au[i + 6]].map((b) => b.toString(16).padStart(2, '0')).join('');
      }
    }
    return null;
  };

  function usbVideo(s, packet) {
    const data = packet.video;
    if (packet.key) {
      const codec = avcCodec(data) || s.codec;
      if (!codec) return;
      if (!s.decoder || s.decoder.state !== 'configured' || codec !== s.codec) {
        try { if (s.decoder) s.decoder.close(); } catch { /* kapalı */ }
        s.codec = codec;
        s.decoder = new VideoDecoder({
          output: (frame) => {
            const c = document.getElementById('vid');
            if (c) {
              if (c.width !== frame.displayWidth || c.height !== frame.displayHeight) { c.width = frame.displayWidth; c.height = frame.displayHeight; }
              c.getContext('2d').drawImage(frame, 0, 0);
            }
            frame.close();
          },
          error: () => { s.waitKey = true; }
        });
        s.decoder.configure({ codec, optimizeForLatency: true });
      }
      s.waitKey = false;
    }
    if (!s.decoder || s.decoder.state !== 'configured' || s.waitKey) return;
    s.decoder.decode(new EncodedVideoChunk({ type: packet.key ? 'key' : 'delta', timestamp: Math.round(performance.now() * 1000), data }));
  }

  function usbView() {
    const code = h('input', { placeholder: 'Telefondaki 6 haneli USB kodu', maxlength: '6', style: 'max-width:280px' });
    const err = h('div', { class: 'err' });
    const go = h('button', { class: 'btn pri', onclick: async () => {
      err.textContent = 'Bağlanıyor…'; go.disabled = true;
      const s = newSessionKeep(); s.usb = true; s.peer = 'android';
      const early = [];
      window.api.onUsb((m) => {
        if (S !== s) return;
        if (m.closed) endSession('Kablo bağlantısı kesildi ya da telefonda paylaşım durdu.');
        else if (m.video) { if (s.up) usbVideo(s, m); else early.push(m); }
        else if (m.json && m.json.t === 'error') endSession(m.json.msg);
        else if (m.json && m.json.t === 'hello') s.control = !!m.json.control;
      });
      try {
        await call(window.api.usbConnect(code.value));
        if (S !== s) return;
        s.up = true; remoteView(s);
        for (const m of early) usbVideo(s, m);
        if (!s.control) document.getElementById('bar').append(h('span', { class: 'err' }, 'Telefonda erişilebilirlik izni kapalı: yalnızca izleme'));
      } catch (e) { if (S === s) { s.ended = true; S = null; } err.textContent = e.message; go.disabled = false; }
    } }, 'Bağlan');
    root.replaceChildren(h('div', { class: 'wrap' }, head(true), h('div', { class: 'panel' }, h('h2', {}, 'USB kablo ile telefon'),
      h('p', {}, '1) Telefonda Geliştirici seçenekleri > "USB hata ayıklama"yı aç.'),
      h('p', {}, '2) Telefonda DeskTunnel > "USB kablo ile PC" > "USB modunu başlat".'),
      h('p', {}, '3) Kabloyu tak, telefondaki kodu buraya yaz. İnternet gerekmez.'),
      h('div', { class: 'row' }, code, go), err), NOTE));
  }

  // ---- yardımcı arayüz ----
  function confirmBox(title, text) {
    return new Promise((resolve) => {
      const done = (v) => { const m = document.getElementById('modal'); if (m) m.remove(); resolve(v); };
      document.body.append(h('div', { class: 'modal', id: 'modal' }, h('div', { class: 'box' }, h('h2', {}, title), h('p', {}, text),
        h('div', { class: 'row' }, h('button', { class: 'btn pri', onclick: () => done(true) }, 'İzin ver'), h('button', { class: 'btn', onclick: () => done(false) }, 'Reddet')))));
    });
  }
  const randomRoom = () => String(Math.floor(100000 + Math.random() * 900000));
  const head = (back) => h('div', { class: 'head' }, h('img', { src: '../../assets/logo.png' }), h('div', {}, h('h1', {}, 'DeskTunnel'), h('p', {}, 'Uzak masaüstü')), h('div', { style: 'flex:1' }), back ? h('button', { class: 'btn', onclick: () => home() }, '← Geri') : null);
  const NOTE = h('div', { class: 'note' }, 'Yalnızca kendi bilgisayarında ya da sahibinin izniyle kullan. "Kod ile" yöntemi sunucu gerektirmez ama bazı ağlarda (okul, mobil veri) doğrudan bağlantı kurulamayabilir; o zaman "Sunucu ile" yöntemini kullan.');

  function tabs(opts, cur, set) { return h('div', { class: 'tabs' }, opts.map(([k, l]) => h('button', { class: 'btn' + (k === cur ? ' on' : ''), onclick: () => set(k) }, l))); }

  function home(msg) {
    root.replaceChildren(h('div', { class: 'wrap' }, head(false),
      msg ? h('div', { class: 'note' }, msg) : null,
      h('div', { class: 'cards' },
        h('div', { class: 'card', onclick: () => hostView() }, h('h2', {}, 'Ekranımı paylaş'), h('p', {}, 'Bu bilgisayarın ekranını başkasına göster, istersen kontrol etmesine izin ver.')),
        h('div', { class: 'card', onclick: () => viewerView() }, h('h2', {}, 'Başka cihaza bağlan'), h('p', {}, 'Paylaşılan bir bilgisayar ya da telefon ekranını gör ve kontrol et.')),
        h('div', { class: 'card', onclick: () => usbView() }, h('h2', {}, 'USB kablo ile telefon'), h('p', {}, 'Android telefonu kabloyla yönet. İnternet gerekmez.')),
        h('div', { class: 'card', onclick: () => serverView() }, h('h2', {}, 'Sunucu kur'), h('p', {}, 'Bu bilgisayar aracı sunucu olsun. İki taraf buradan tanışıp doğrudan bağlanır. Ücretsiz.'))),
      NOTE));
  }

  function hostView(tab = 'code') {
    const box = h('div', {});
    const ctrl = h('input', { type: 'checkbox', checked: true, style: 'width:auto;margin-right:8px' });
    const addr = h('input', { placeholder: 'Sunucu adresi (örn. 192.168.1.20:8765)' });
    const room = h('input', { value: randomRoom() });
    const err = h('div', { class: 'err' });
    const low = h('input', { type: 'checkbox', style: 'width:auto;margin-right:8px', onchange: (e) => { lowData = e.target.checked; } });
    low.checked = lowData;
    const start = h('button', { class: 'btn pri', onclick: async () => { err.textContent = ''; try { if (tab === 'code') await hostByCode(box, ctrl.checked); else { if (!/^[A-Za-z0-9-]{4,32}$/.test(room.value)) throw new Error('Oda kodu 4-32 harf/rakam olmalı'); await hostByServer(box, ctrl.checked, addr.value, room.value.trim()); } } catch (e) { err.textContent = e.message; if (S) endSession(); } } }, tab === 'code' ? 'Paylaşımı başlat' : 'Odayı aç');
    box.append(h('div', { class: 'row' }, h('label', { style: 'margin:0;display:flex;align-items:center' }, ctrl, 'Karşı taraf kontrol edebilsin (kapalıysa yalnızca izler)')),
      h('div', { class: 'row' }, h('label', { style: 'margin:0;display:flex;align-items:center' }, low, 'Az internet modu (daha az veri, daha düşük kalite)')),
      ...(tab === 'server' ? [h('label', {}, 'Sunucu adresi'), addr, h('label', {}, 'Oda kodu'), room] : []),
      h('div', { class: 'row' }, start), err);
    root.replaceChildren(h('div', { class: 'wrap' }, head(true), h('div', { class: 'panel' }, h('h2', {}, 'Ekranımı paylaş'), tabs([['code', 'Kod ile (sunucusuz)'], ['server', 'Sunucu ile']], tab, (k) => hostView(k)), box), NOTE));
  }

  function viewerView(tab = 'code') {
    const box = h('div', {});
    if (tab === 'code') viewerByCode(box);
    else {
      const addr = h('input', { placeholder: 'Sunucu adresi (örn. 192.168.1.20:8765)' });
      const room = h('input', { placeholder: 'Oda kodu' });
      const name = h('input', { placeholder: 'Adın', value: 'Bir kullanıcı' });
      const err = h('div', { class: 'err' });
      box.append(h('label', {}, 'Sunucu adresi'), addr, h('label', {}, 'Oda kodu'), room, h('label', {}, 'Adın (karşı tarafa gösterilir)'), name,
        h('div', { class: 'row' }, h('button', { class: 'btn pri', onclick: async () => { err.textContent = ''; try { if (!room.value.trim()) throw new Error('Oda kodunu yaz'); await viewerByServer(box, addr.value, room.value.trim(), name.value.trim() || 'Bir kullanıcı'); } catch (e) { err.textContent = e.message; if (S) endSession(); } } }, 'Bağlan')), err);
    }
    root.replaceChildren(h('div', { class: 'wrap' }, head(true), h('div', { class: 'panel' }, h('h2', {}, 'Başka bilgisayara bağlan'), tabs([['code', 'Kod ile (sunucusuz)'], ['server', 'Sunucu ile']], tab, (k) => { if (S) endSession(); viewerView(k); }), box), NOTE));
  }

  async function serverView() {
    const info = h('div', {});
    const err = h('div', { class: 'err' });
    const port = h('input', { value: '8765', style: 'max-width:140px' });
    let running = false;
    const draw = (addrs, p) => {
      info.replaceChildren(running ? h('div', {}, h('p', { class: 'ok' }, 'Sunucu çalışıyor. Port: ' + p),
        h('p', {}, 'Aynı ağdaki cihazlar şu adreslerden bağlanır:'), ...(addrs.length ? addrs.map((a) => h('div', { class: 'big', style: 'font-size:20px;letter-spacing:1px' }, a + ':' + p)) : [h('div', { class: 'mut' }, 'Ağ adresi bulunamadı')]),
        h('div', { class: 'note' }, 'Farklı şehirdeki biri bağlanacaksa modemde bu porta yönlendirme (port forwarding) yapman ya da bir VPN kullanman gerekir. Okul gibi kısıtlı ağlarda bu çalışmayabilir.'),
        h('div', { class: 'row' }, h('button', { class: 'btn danger', onclick: async () => { try { await call(window.api.relayStop()); running = false; draw([], p); } catch (e) { err.textContent = e.message; } } }, 'Sunucuyu durdur')))
        : h('div', { class: 'row' }, h('label', { style: 'margin:0' }, 'Port'), port, h('button', { class: 'btn pri', onclick: async () => { err.textContent = ''; try { const r = await call(window.api.relayStart(port.value)); running = true; draw(r.addresses, r.port); } catch (e) { err.textContent = e.message; } } }, 'Sunucuyu başlat')));
    };
    draw([], 8765);
    root.replaceChildren(h('div', { class: 'wrap' }, head(true), h('div', { class: 'panel' }, h('h2', {}, 'Sunucu kur'), h('p', { class: 'mut' }, 'Sunucu yalnızca iki tarafın bağlantı bilgisini ileten küçük bir aracıdır. Ekran görüntüsü buradan geçmez.'), info, err), NOTE));
  }

  home();
})();
