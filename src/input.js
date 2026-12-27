'use strict';
// Uzaktan gelen fare/klavye olaylarını Windows'ta uygular.
// Yerel (native) modül gerekmez: kalıcı bir PowerShell yardımcısına komut satırı gönderilir.
const { spawn } = require('child_process');
const fs = require('fs');
const os = require('os');
const path = require('path');

const PS = `
Add-Type -TypeDefinition @"
using System; using System.Runtime.InteropServices;
public class DT {
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint f, uint dx, uint dy, int d, UIntPtr e);
  [DllImport("user32.dll")] public static extern void keybd_event(byte vk, byte sc, uint f, UIntPtr e);
  [StructLayout(LayoutKind.Sequential)] public struct KI { public ushort vk; public ushort sc; public uint flags; public uint time; public IntPtr extra; }
  [StructLayout(LayoutKind.Sequential)] public struct MI { public int dx; public int dy; public uint data; public uint flags; public uint time; public IntPtr extra; }
  [StructLayout(LayoutKind.Explicit)] public struct U { [FieldOffset(0)] public MI mi; [FieldOffset(0)] public KI ki; }
  [StructLayout(LayoutKind.Sequential)] public struct INPUT { public uint type; public U u; }
  [DllImport("user32.dll")] public static extern uint SendInput(uint n, INPUT[] i, int size);
  public static void Text(string s) {
    foreach (char c in s) {
      if (c == '\\n') { keybd_event(13, 0, 0, UIntPtr.Zero); keybd_event(13, 0, 2, UIntPtr.Zero); continue; }
      INPUT[] i = new INPUT[2];
      i[0].type = 1; i[0].u.ki.sc = c; i[0].u.ki.flags = 4;
      i[1].type = 1; i[1].u.ki.sc = c; i[1].u.ki.flags = 6;
      SendInput(2, i, Marshal.SizeOf(typeof(INPUT)));
    }
  }
}
"@
[DT]::SetProcessDPIAware() | Out-Null
while (($l = [Console]::In.ReadLine()) -ne $null) {
  $p = $l.Split(' ')
  switch ($p[0]) {
    'm' { [DT]::SetCursorPos([int]$p[1], [int]$p[2]) | Out-Null }
    'b' { [DT]::mouse_event([uint32]$p[1], 0, 0, 0, [UIntPtr]::Zero) }
    'w' { [DT]::mouse_event(0x800, 0, 0, [int]$p[1], [UIntPtr]::Zero) }
    'k' { [DT]::keybd_event([byte]$p[1], 0, [uint32]$p[2], [UIntPtr]::Zero) }
    't' { [DT]::Text([Text.Encoding]::Unicode.GetString([Convert]::FromBase64String($p[1]))) }
  }
}
`;

const BUTTON = { 0: [0x02, 0x04], 1: [0x20, 0x40], 2: [0x08, 0x10] }; // [aşağı, yukarı]
const clamp = (n, a, b) => Math.max(a, Math.min(b, n));
const num = (v) => (typeof v === 'number' && Number.isFinite(v) ? v : null);

/** Gelen mesajı PowerShell komut satırlarına çevirir (saf fonksiyon, test edilebilir). */
function toCommands(msg, screenPx) {
  if (!msg || typeof msg !== 'object') return [];
  switch (msg.t) {
    case 'mm': {
      const x = num(msg.x); const y = num(msg.y);
      if (x === null || y === null) return [];
      return [`m ${Math.round(clamp(x, 0, 1) * (screenPx.w - 1) + screenPx.x)} ${Math.round(clamp(y, 0, 1) * (screenPx.h - 1) + screenPx.y)}`];
    }
    case 'md': case 'mu': {
      const b = BUTTON[msg.b];
      if (!b) return [];
      return [`b ${b[msg.t === 'md' ? 0 : 1]}`];
    }
    case 'wh': {
      const dy = num(msg.dy);
      return dy === null ? [] : [`w ${Math.round(clamp(-dy, -1200, 1200))}`];
    }
    case 'kd': case 'ku': {
      const vk = num(msg.vk);
      if (vk === null || vk < 1 || vk > 254) return [];
      const flags = (msg.ext ? 1 : 0) | (msg.t === 'ku' ? 2 : 0);
      return [`k ${vk | 0} ${flags}`];
    }
    case 'txt': {
      if (typeof msg.s !== 'string' || !msg.s || msg.s.length > 500) return [];
      return ['t ' + Buffer.from(msg.s, 'utf16le').toString('base64')];
    }
    default: return [];
  }
}

class Input {
  constructor() { this.proc = null; this.file = null; }
  start() {
    if (this.proc || process.platform !== 'win32') return;
    this.file = path.join(os.tmpdir(), 'desktunnel-input-' + process.pid + '.ps1');
    fs.writeFileSync(this.file, PS);
    this.proc = spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', this.file], { windowsHide: true, stdio: ['pipe', 'ignore', 'ignore'] });
    this.proc.on('exit', () => { this.proc = null; });
    this.proc.stdin.on('error', () => {});
  }
  send(lines) {
    if (!this.proc) return;
    try { this.proc.stdin.write(lines.join('\n') + '\n'); } catch { /* süreç kapandı */ }
  }
  stop() {
    if (this.proc) { try { this.proc.stdin.end(); this.proc.kill(); } catch { /* kapalı */ } this.proc = null; }
    if (this.file) { try { fs.unlinkSync(this.file); } catch { /* yok */ } this.file = null; }
  }
}

module.exports = { Input, toCommands };
