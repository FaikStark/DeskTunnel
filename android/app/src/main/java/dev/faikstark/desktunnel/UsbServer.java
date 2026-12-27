package dev.faikstark.desktunnel;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.util.DisplayMetrics;
import android.view.Surface;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/**
 * USB kablo modu: PC "adb forward" ile telefonun 127.0.0.1:27183 portuna bağlanır. İnternet gerekmez.
 * Telefondaki başka uygulamalar da bu porta erişebileceği için bağlanan ekrandaki kodu göndermek zorundadır.
 */
final class UsbServer {
    static final int PORT = 27183;
    final String code = String.valueOf(100000 + new SecureRandom().nextInt(900000));

    private final Context context;
    private final Screen screen;
    private final boolean control, lowData;
    private final ServerSocket server;
    private volatile Socket client;
    private volatile boolean shut;
    private int wrong;

    UsbServer(Context context, Screen screen, boolean control, boolean lowData) {
        this.context = context;
        this.screen = screen;
        this.control = control;
        this.lowData = lowData;
        try {
            server = new ServerSocket(PORT, 1, InetAddress.getByName("127.0.0.1"));
        } catch (IOException e) {
            throw new IllegalStateException("USB portu açılamadı");
        }
        new Thread(this::accept, "usb").start();
    }

    private void accept() {
        while (!shut) {
            try (Socket s = server.accept()) {
                client = s;
                serve(s);
            } catch (Exception ignored) {
                // istemci ayrıldı, yenisi beklenir
            }
            client = null;
            Rtc.MAIN.post(() -> {
                if (shut) return;
                if (ControlService.instance != null) ControlService.instance.reset();
                ShareService.message("Kablo bağlantısı bekleniyor…", "USB modu açık");
            });
        }
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        for (int c = in.read(); c != '\n'; c = in.read()) {
            if (c < 0 || o.size() > 16384) throw new IOException("kapandı");
            o.write(c);
        }
        return b.append(new String(o.toByteArray(), StandardCharsets.UTF_8)).toString();
    }

    private void serve(Socket s) throws Exception {
        s.setTcpNoDelay(true);
        s.setSoTimeout(5000);
        InputStream in = new BufferedInputStream(s.getInputStream());
        OutputStream out = s.getOutputStream();
        JSONObject auth = new JSONObject(line(in));
        if (!code.equals(auth.optString("code"))) {
            Frames.write(out, Frames.JSON, json("error", "Kod yanlış. Telefon ekranındaki 6 haneli kodu yaz"));
            if (++wrong >= 5) Rtc.MAIN.post(() -> ShareService.stop("Çok fazla yanlış kod denendi, USB modu kapatıldı."));
            return;
        }
        wrong = 0;
        s.setSoTimeout(0);
        Frames.write(out, Frames.JSON, new JSONObject().put("t", "hello").put("platform", "android")
                .put("control", control && ControlService.instance != null).toString().getBytes(StandardCharsets.UTF_8));
        Rtc.MAIN.post(() -> ShareService.message("PC kabloyla bağlı", "PC ekranını görüyor (USB)"));
        Thread video = new Thread(() -> stream(s, out), "usb-video");
        video.start();
        try {
            for (;;) {
                JSONObject m = new JSONObject(line(in));
                if (control) Rtc.MAIN.post(() -> { if (ControlService.instance != null) ControlService.instance.handle(m); });
            }
        } finally {
            s.close();
            video.join(3000);
        }
    }

    private static byte[] json(String t, String msg) throws JSONException {
        return new JSONObject().put("t", t).put("msg", msg).toString().getBytes(StandardCharsets.UTF_8);
    }

    /** Ekranı H.264 olarak kodlayıp gönderir. Telefon döndürülünce kodlayıcı yeni boyutla kurulur. */
    private void stream(Socket s, OutputStream out) {
        try {
            while (!s.isClosed() && !shut) encode(s, out);
        } catch (Exception e) {
            try {
                Frames.write(out, Frames.JSON, json("error", "Telefon görüntüyü kodlayamadı: " + e.getMessage()));
            } catch (Exception ignored) { /* bağlantı yok */ }
            try { s.close(); } catch (IOException ignored) { /* kapalı */ }
        }
    }

    private int[] size() {
        DisplayMetrics m = Screen.metrics(context);
        return Frames.size(m.widthPixels, m.heightPixels, lowData ? 960 : 1280);
    }

    private void encode(Socket s, OutputStream out) throws Exception {
        int[] wh = size();
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, wh[0], wh[1]);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, lowData ? 1_500_000 : 6_000_000);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 200_000);
        MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        Surface input = null;
        try {
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            input = codec.createInputSurface();
            codec.start();
            screen.attach(input, wh[0], wh[1]);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            byte[] config = new byte[0];
            long checked = System.currentTimeMillis();
            while (!s.isClosed() && !shut) {
                int i = codec.dequeueOutputBuffer(info, 100_000);
                if (i >= 0) {
                    ByteBuffer b = codec.getOutputBuffer(i);
                    byte[] data = new byte[info.size];
                    b.position(info.offset);
                    b.get(data);
                    codec.releaseOutputBuffer(i, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        config = data;
                    } else if (data.length > 0) {
                        boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                        int head = key ? config.length : 0;
                        byte[] p = new byte[1 + head + data.length];
                        p[0] = (byte) (key ? 1 : 0);
                        System.arraycopy(config, 0, p, 1, head);
                        System.arraycopy(data, 0, p, 1 + head, data.length);
                        Frames.write(out, Frames.VIDEO, p);
                    }
                }
                if (System.currentTimeMillis() - checked > 500) {
                    checked = System.currentTimeMillis();
                    int[] now = size();
                    if (now[0] != wh[0] || now[1] != wh[1]) return;
                }
            }
        } catch (IOException e) {
            s.close();
        } finally {
            screen.detach();
            try { codec.stop(); } catch (IllegalStateException ignored) { /* durmuş */ }
            codec.release();
            if (input != null) input.release();
        }
    }

    void close() {
        shut = true;
        try { server.close(); } catch (IOException ignored) { /* kapalı */ }
        try { if (client != null) client.close(); } catch (IOException ignored) { /* kapalı */ }
        // Görüntü iş parçacığı ekranı bırakmadan projeksiyon kapatılmasın diye kısa bir bekleme
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if ("usb-video".equals(t.getName())) try { t.join(1000); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
    }
}
