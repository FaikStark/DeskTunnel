'use strict';
// 10 karakterlik kodla tanışma. İki taraf ücretsiz ntfy.sh üzerinden şifreli mesajlaşır (WebRTC teklifi/cevabı);
// ekran görüntüsü buradan geçmez. Aracı sunucunun WebSocket'i gibi davranır. Android'deki Link.java ile aynı.
(function (root) {
  const ABC = '23456789ABCDEFGHJKLMNPQRSTUVWXYZ'; // karışan 0/O, 1/I yok
  const enc = new TextEncoder();
  const newCode = () => [...crypto.getRandomValues(new Uint8Array(10))].map((b) => ABC[b & 31]).join('');
  const normalize = (v) => {
    const c = String(v || '').toUpperCase().replace(/[\s-]/g, '');
    if (c.length !== 10 || [...c].some((x) => !ABC.includes(x))) throw new Error('Kod 10 karakter olmalı');
    return c;
  };
  const toB64 = (u8) => { let s = ''; for (const b of u8) s += String.fromCharCode(b); return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''); };
  const fromB64 = (t) => Uint8Array.from(atob(t.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0));
  const pipe = async (u8, stream) => new Uint8Array(await new Response(new Blob([u8]).stream().pipeThrough(stream)).arrayBuffer());

  async function derive(code) {
    const base = await crypto.subtle.importKey('raw', enc.encode(code), 'PBKDF2', false, ['deriveBits']);
    const bits = async (salt, n) => new Uint8Array(await crypto.subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt: enc.encode(salt), iterations: 100000 }, base, n * 8));
    const topic = 'dt-' + [...await bits('desktunnel-topic', 12)].map((b) => b.toString(16).padStart(2, '0')).join('');
    const key = await crypto.subtle.importKey('raw', await bits('desktunnel-key', 32), 'AES-GCM', false, ['encrypt', 'decrypt']);
    return { topic, key };
  }
  async function seal(key, obj) {
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const data = await pipe(enc.encode(JSON.stringify(obj)), new CompressionStream('deflate-raw'));
    const c = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, key, data));
    const out = new Uint8Array(12 + c.length); out.set(iv); out.set(c, 12);
    return toB64(out);
  }
  async function open(key, text) {
    const u = fromB64(text);
    const data = new Uint8Array(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: u.subarray(0, 12) }, key, u.subarray(12)));
    return JSON.parse(new TextDecoder().decode(await pipe(data, new DecompressionStream('deflate-raw'))));
  }

  // role: 'host' | 'viewer'. Dönen nesne WebSocket gibi kullanılır: send, close, onopen, onmessage, onerror.
  function socket(code, role, base = 'https://ntfy.sh', waitMs = 12000) {
    const me = toB64(crypto.getRandomValues(new Uint8Array(9)));
    let keys = null; let ws = null; let peer = null; let closed = false; let timer = null; let chain = Promise.resolve();
    const s = { onopen: null, onmessage: null, onerror: null, onclose: null };
    const emit = (m) => { if (!closed && s.onmessage) s.onmessage({ data: JSON.stringify(m) }); };
    const fail = () => { if (!closed && s.onerror) s.onerror(); };
    const publish = (m) => {
      const to = role === 'host' ? 'v' : 'h';
      chain = chain.then(async () => {
        const r = await fetch(`${base}/${keys.topic}-${to}?cache=no&firebase=no`, { method: 'POST', body: await seal(keys.key, { ...m, from: me }) });
        if (!r.ok) throw new Error(String(r.status));
      }).catch(fail);
    };
    const receive = (m) => {
      if (role === 'host') {
        if (m.t === 'peer') {
          if (peer && peer !== m.from) return publish({ t: 'error', msg: 'Bu koda zaten biri bağlanıyor', to: m.from });
          peer = m.from; publish({ t: 'seen', to: peer }); emit({ t: 'peer', name: m.name });
        } else if (m.from === peer) {
          if (m.t === 'gone') { peer = null; emit({ t: 'peer-left' }); } else if (m.t === 'sig') emit(m);
        }
      } else if (m.to === me) {
        clearTimeout(timer);
        if (m.t !== 'seen') emit(m);
      }
    };
    derive(normalize(code)).then((k) => {
      if (closed) return;
      keys = k;
      ws = new WebSocket(`${base.replace(/^http/, 'ws')}/${k.topic}-${role === 'host' ? 'h' : 'v'}/ws`);
      ws.onerror = fail;
      ws.onclose = () => { if (!closed && s.onclose) s.onclose(); };
      ws.onmessage = async (ev) => {
        try {
          const e = JSON.parse(ev.data);
          if (e.event === 'open') { if (s.onopen) s.onopen(); } else if (e.event === 'message') receive(await open(keys.key, e.message));
        } catch { /* başkasının ya da bozuk mesaj */ }
      };
    }).catch(fail);
    s.send = (text) => {
      const m = JSON.parse(text);
      if (m.t === 'join') {
        if (role === 'viewer') {
          publish({ t: 'peer', name: m.name });
          timer = setTimeout(() => emit({ t: 'error', msg: 'Bu kodla bekleyen cihaz bulunamadı. Kodu ve internet bağlantısını kontrol et' }), waitMs);
        }
        emit({ t: 'joined', role });
      } else if (m.t === 'deny') { publish({ t: 'denied', to: peer }); peer = null; }
      else publish({ ...m, to: peer });
    };
    s.close = () => {
      if (closed) return;
      if (keys && (role === 'viewer' || peer)) publish({ t: 'gone', to: peer });
      closed = true; clearTimeout(timer);
      if (ws) ws.close();
    };
    return s;
  }

  const api = { socket, newCode, normalize, derive, seal, open };
  if (typeof module !== 'undefined' && module.exports) module.exports = api; else root.Link = api;
})(typeof self !== 'undefined' ? self : globalThis);
