package dev.faikstark.desktunnel;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Telefonda çalışan küçük WebSocket sunucusu (yalnızca metin mesajları). */
final class WsServer {
    interface Listener {
        void message(Conn c, String text);
        void gone(Conn c);
    }

    private static final int MAX = 256 * 1024;

    static final class Conn {
        private final Socket socket;
        private final ExecutorService writer = Executors.newSingleThreadExecutor();

        private Conn(Socket s) { socket = s; }

        void send(String text) { frame(0x81, text.getBytes(StandardCharsets.UTF_8)); }

        private void frame(int first, byte[] p) {
            if (writer.isShutdown()) return;
            writer.execute(() -> {
                try {
                    OutputStream o = socket.getOutputStream();
                    ByteArrayOutputStream f = new ByteArrayOutputStream();
                    f.write(first);
                    if (p.length < 126) f.write(p.length);
                    else if (p.length < 65536) { f.write(126); f.write(p.length >> 8); f.write(p.length); }
                    else { f.write(127); for (int i = 7; i >= 0; i--) f.write((int) ((long) p.length >>> (8 * i))); }
                    f.write(p);
                    o.write(f.toByteArray());
                    o.flush();
                } catch (IOException ignored) {
                    // okuma döngüsü kapanışı bildirir
                }
            });
        }

        /** Sıradaki mesajlar gönderildikten sonra bağlantıyı kapatır. */
        void close() {
            if (writer.isShutdown()) return;
            writer.execute(() -> { try { socket.close(); } catch (IOException ignored) { /* kapalı */ } });
            writer.shutdown();
        }
    }

    private final ServerSocket server;
    private final Listener listener;
    private final Set<Conn> open = ConcurrentHashMap.newKeySet();
    private volatile boolean shut;

    WsServer(int port, Listener listener) throws IOException {
        this.listener = listener;
        server = new ServerSocket(port);
        new Thread(this::accept, "ws-server").start();
    }

    int port() { return server.getLocalPort(); }

    private void accept() {
        while (!shut) {
            try {
                Socket s = server.accept();
                if (open.size() >= 4) { s.close(); continue; }
                Conn c = new Conn(s);
                open.add(c);
                new Thread(() -> serve(c), "ws-client").start();
            } catch (IOException ignored) {
                // kapatıldı
            }
        }
    }

    private void serve(Conn c) {
        try {
            c.socket.setSoTimeout(8000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(c.socket.getInputStream()));
            StringBuilder head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) {
                head.append((char) in.readUnsignedByte());
                if (head.length() > 8192) throw new IOException("başlık");
            }
            Matcher m = Pattern.compile("(?im)^Sec-WebSocket-Key:\\s*(\\S+)").matcher(head);
            if (!m.find()) throw new IOException("websocket değil");
            String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((m.group(1) + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
            c.socket.getOutputStream().write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: "
                    + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            c.socket.setSoTimeout(0);
            ByteArrayOutputStream whole = new ByteArrayOutputStream();
            boolean text = false;
            while (!shut) {
                int first = in.readUnsignedByte(), second = in.readUnsignedByte();
                int op = first & 0x0f;
                long len = second & 0x7f;
                if (len == 126) len = in.readUnsignedShort();
                else if (len == 127) len = in.readLong();
                if ((second & 0x80) == 0 || len < 0 || len > MAX) throw new IOException("geçersiz çerçeve");
                byte[] mask = new byte[4];
                in.readFully(mask);
                byte[] data = new byte[(int) len];
                in.readFully(data);
                for (int i = 0; i < data.length; i++) data[i] ^= mask[i & 3];
                if (op == 8) break;
                if (op == 9) c.frame(0x8a, data);
                if (op == 1) { whole.reset(); text = true; }
                if (op == 1 || (op == 0 && text)) {
                    if (whole.size() + data.length > MAX) throw new IOException("mesaj çok büyük");
                    whole.write(data);
                    if ((first & 0x80) != 0) {
                        text = false;
                        listener.message(c, new String(whole.toByteArray(), StandardCharsets.UTF_8));
                    }
                }
            }
        } catch (Exception ignored) {
            // bağlantı koptu ya da hatalı istek
        }
        open.remove(c);
        c.close();
        if (!shut) listener.gone(c);
    }

    void close() {
        shut = true;
        try { server.close(); } catch (IOException ignored) { /* kapalı */ }
        for (Conn c : open) c.close();
    }

    /** Diğer telefonun yazacağı adres(ler). Wi-Fi ve erişim noktası önce; mobil veri adresleri atlanır. */
    static List<String> addresses() {
        List<String> wifi = new ArrayList<>(), other = new ArrayList<>();
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback() || n.getName().matches("(rmnet|ccmni|tun|dummy).*")) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || !a.isSiteLocalAddress()) continue;
                    (n.getName().matches("(wlan|ap|swlan|softap).*") ? wifi : other).add(a.getHostAddress());
                }
            }
        } catch (IOException ignored) {
            // ağ yok
        }
        return wifi.isEmpty() ? other : wifi;
    }
}
