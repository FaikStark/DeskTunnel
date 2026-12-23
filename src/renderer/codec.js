'use strict';
// Bağlantı kodunu (SDP) kısaltıp kopyalanabilir metne çevirir. Hem tarayıcıda hem Node'da çalışır.
(function (root) {
  const toB64 = (u8) => { let s = ''; for (const b of u8) s += String.fromCharCode(b); return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''); };
  const fromB64 = (t) => { const s = atob(t.replace(/-/g, '+').replace(/_/g, '/')); const u = new Uint8Array(s.length); for (let i = 0; i < s.length; i++) u[i] = s.charCodeAt(i); return u; };
  async function pipe(u8, stream) {
    const out = new Response(new Blob([u8]).stream().pipeThrough(stream));
    return new Uint8Array(await out.arrayBuffer());
  }
  async function encode(obj) {
    const z = await pipe(new TextEncoder().encode(JSON.stringify(obj)), new CompressionStream('deflate-raw'));
    return 'DT1.' + toB64(z);
  }
  async function decode(text) {
    const t = String(text || '').replace(/\s+/g, '');
    if (!t.startsWith('DT1.')) throw new Error('Kod geçersiz. "DT1." ile başlamalı, eksiksiz kopyala');
    try {
      const u = await pipe(fromB64(t.slice(4)), new DecompressionStream('deflate-raw'));
      const o = JSON.parse(new TextDecoder().decode(u));
      if (!o || typeof o.sdp !== 'string' || !['offer', 'answer'].includes(o.type)) throw new Error('x');
      return { type: o.type, sdp: o.sdp };
    } catch { throw new Error('Kod okunamadı. Eksik ya da bozuk kopyalanmış olabilir'); }
  }
  const api = { encode, decode };
  if (typeof module !== 'undefined' && module.exports) module.exports = api; else root.Codec = api;
})(typeof self !== 'undefined' ? self : globalThis);
