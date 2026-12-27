'use strict';
// USB modu paket okuyucu: [tür 1 bayt][uzunluk 4 bayt BE][veri]
const MAX = 8 * 1024 * 1024;

class Parser {
  constructor(onPacket) { this.onPacket = onPacket; this.chunks = []; this.size = 0; this.need = 5; }
  push(chunk) {
    this.chunks.push(chunk); this.size += chunk.length;
    if (this.size < this.need) return;
    let buf = Buffer.concat(this.chunks);
    for (;;) {
      if (buf.length < 5) { this.need = 5; break; }
      const len = buf.readUInt32BE(1);
      if (len > MAX) throw new Error('Geçersiz paket');
      if (buf.length < 5 + len) { this.need = 5 + len; break; }
      this.onPacket(String.fromCharCode(buf[0]), buf.subarray(5, 5 + len));
      buf = buf.subarray(5 + len);
    }
    this.chunks = [buf]; this.size = buf.length;
  }
}
module.exports = { Parser };
