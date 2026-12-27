package dev.faikstark.desktunnel;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Aracı sunucu için küçük WebSocket istemcisi (yalnızca metin mesajları). */
final class WsClient implements Signal {
    interface Listener {
        void open();
        void message(String text);
        void closed(String reason);
    }

    private static final int MAX = 256 * 1024;
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final SecureRandom rnd = new SecureRandom();
    private final Listener listener;
    private volatile Socket socket;
    private volatile OutputStream out;
    private volatile boolean shut;

    /** "192.168.1.5" gibi bir girdiyi ws://192.168.1.5:8765 yapar. */
    static String url(String v) {
        String u = v == null ? "" : v.trim();
        if (u.isEmpty()) throw new IllegalArgumentException("Sunucu adresini yaz");
        if (!u.startsWith("ws://") && !u.startsWith("wss://")) u = "ws://" + u;
        String rest = u.substring(u.indexOf("://") + 3);
        if (!rest.matches(".*:\\d+(/.*)?")) u += ":8765";
        return u;
    }

    WsClient(String url, Listener listener) {
        this.listener = listener;
        new Thread(() -> run(url), "ws").start();
    }

    private void run(String url) {
        String reason = "Sunucu bağlantısı kapandı";
        try {
            URI uri = URI.create(url);
            boolean tls = "wss".equals(uri.getScheme());
            int port = uri.getPort() < 0 ? (tls ? 443 : 80) : uri.getPort();
            Socket s = new Socket();
            s.connect(new InetSocketAddress(uri.getHost(), port), 8000);
            if (tls) {
                SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(s, uri.getHost(), port, true);
                SSLParameters p = ssl.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");
                ssl.setSSLParameters(p);
                s = ssl;
            }
            socket = s;
            if (shut) { s.close(); return; }
            out = s.getOutputStream();
            byte[] key = new byte[16];
            rnd.nextBytes(key);
            String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
            out.write(("GET " + path + " HTTP/1.1\r\nHost: " + uri.getHost() + ":" + port
                    + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: "
                    + Base64.getEncoder().encodeToString(key) + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            StringBuilder head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) {
                head.append((char) in.readUnsignedByte());
                if (head.length() > 8192) throw new IOException("başlık");
            }
            if (!head.toString().startsWith("HTTP/1.1 101")) throw new IOException("Sunucu WebSocket kabul etmedi");
            listener.open();
            // Büyük mesajlar parçalara bölünebilir (ntfy.sh 1024 bayttan sonra böler): FIN gelene kadar biriktirilir
            java.io.ByteArrayOutputStream whole = new java.io.ByteArrayOutputStream();
            boolean text = false;
            while (!shut) {
                int first = in.readUnsignedByte();
                int op = first & 0x0f;
                boolean fin = (first & 0x80) != 0;
                long len = in.readUnsignedByte() & 0x7f;
                if (len == 126) len = in.readUnsignedShort();
                else if (len == 127) len = in.readLong();
                if (len < 0 || len > MAX) throw new IOException("çerçeve çok büyük");
                byte[] data = new byte[(int) len];
                in.readFully(data);
                if (op == 8) break;
                if (op == 9) frame(0x8a, data);
                if (op == 1) { whole.reset(); text = true; }
                if (op == 1 || (op == 0 && text)) {
                    if (whole.size() + data.length > MAX) throw new IOException("mesaj çok büyük");
                    whole.write(data);
                    if (fin) {
                        text = false;
                        listener.message(new String(whole.toByteArray(), StandardCharsets.UTF_8));
                    }
                }
            }
        } catch (Exception e) {
            reason = "Sunucuya bağlanılamadı: " + url;
        }
        boolean wasShut = shut;
        close();
        if (!wasShut) listener.closed(reason);
    }

    @Override
    public void send(String text) {
        frame(0x81, text.getBytes(StandardCharsets.UTF_8));
    }

    private void frame(int first, byte[] p) {
        if (writer.isShutdown()) return;
        writer.execute(() -> {
            try {
                OutputStream o = out;
                if (o == null) return;
                int head = p.length < 126 ? 2 : p.length < 65536 ? 4 : 10;
                byte[] f = new byte[head + 4 + p.length];
                f[0] = (byte) first;
                if (head == 2) f[1] = (byte) (0x80 | p.length);
                else if (head == 4) { f[1] = (byte) 0xfe; f[2] = (byte) (p.length >> 8); f[3] = (byte) p.length; }
                else { f[1] = (byte) 0xff; for (int i = 0; i < 8; i++) f[2 + i] = (byte) ((long) p.length >> (56 - 8 * i)); }
                byte[] mask = new byte[4];
                rnd.nextBytes(mask);
                System.arraycopy(mask, 0, f, head, 4);
                for (int i = 0; i < p.length; i++) f[head + 4 + i] = (byte) (p[i] ^ mask[i & 3]);
                o.write(f);
                o.flush();
            } catch (IOException ignored) {
                // okuma döngüsü kapanışı bildirir
            }
        });
    }

    @Override
    public void close() {
        shut = true;
        writer.shutdown();
        try { if (socket != null) socket.close(); } catch (IOException ignored) { /* kapalı */ }
    }
}
