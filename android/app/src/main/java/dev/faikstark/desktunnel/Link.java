package dev.faikstark.desktunnel;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 10 karakterlik kodla tanışma (ntfy.sh, şifreli). Aracı sunucu gibi davranır; PC'deki link.js ile aynı. */
final class Link implements Signal {
    private static final String BASE = "https://ntfy.sh";
    private final ExecutorService out = Executors.newSingleThreadExecutor();
    private final String me = UUID.randomUUID().toString().substring(0, 12);
    private final boolean host;
    private final WsClient.Listener listener;
    private volatile Seal seal;
    private volatile WsClient ws;
    private volatile String peer;
    private volatile boolean closed, answered;

    Link(String code, boolean host, WsClient.Listener listener) {
        this.host = host;
        this.listener = listener;
        out.execute(() -> {
            try {
                seal = new Seal(Seal.normalize(code));
                if (closed) return;
                ws = new WsClient(BASE.replaceFirst("^http", "ws") + "/" + seal.topic + (host ? "-h" : "-v") + "/ws", new WsClient.Listener() {
                    @Override public void open() { }
                    @Override public void message(String t) { receive(t); }
                    @Override public void closed(String reason) { if (!closed) listener.closed("Tanışma servisine ulaşılamadı. İnterneti kontrol et"); }
                });
            } catch (Exception e) {
                listener.closed("Kod hazırlanamadı");
            }
        });
    }

    private void emit(JSONObject m) {
        if (!closed) listener.message(m.toString());
    }

    private static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return o;
    }

    private void publish(JSONObject m) {
        if (out.isShutdown()) return;
        out.execute(() -> {
            try {
                m.put("from", me);
                HttpURLConnection c = (HttpURLConnection) new URL(BASE + "/" + seal.topic + (host ? "-v" : "-h") + "?cache=no&firebase=no").openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setDoOutput(true);
                c.setRequestMethod("POST");
                byte[] body = seal.seal(m.toString()).getBytes(StandardCharsets.US_ASCII);
                Rtc.log((host ? "A" : "B") + " gönderiyor " + m.optString("t") + " " + body.length + " bayt");
                try (OutputStream o = c.getOutputStream()) {
                    o.write(body);
                }
                if (c.getResponseCode() >= 300) throw new java.io.IOException("HTTP " + c.getResponseCode());
                c.disconnect();
            } catch (Exception e) {
                if (!closed) listener.closed("Tanışma servisine mesaj gönderilemedi");
            }
        });
    }

    private void receive(String text) {
        try {
            JSONObject e = new JSONObject(text);
            if (e.optString("event").equals("open")) {
                listener.open();
                return;
            }
            if (!e.optString("event").equals("message")) return;
            if (e.has("attachment")) Rtc.log((host ? "A" : "B") + " mesaj ek dosyaya çevrilmiş!");
            JSONObject m = new JSONObject(seal.open(e.getString("message")));
            Rtc.log((host ? "A" : "B") + " aldı " + m.optString("t"));
            String t = m.optString("t"), from = m.optString("from");
            if (host) {
                if (t.equals("peer")) {
                    if (peer != null && !peer.equals(from)) {
                        publish(obj("t", "error", "msg", "Bu koda zaten biri bağlanıyor", "to", from));
                        return;
                    }
                    peer = from;
                    publish(obj("t", "seen", "to", from));
                    emit(obj("t", "peer", "name", m.optString("name")));
                } else if (from.equals(peer)) {
                    if (t.equals("gone")) {
                        peer = null;
                        emit(obj("t", "peer-left"));
                    } else if (t.equals("sig")) {
                        emit(m);
                    }
                }
            } else if (m.optString("to").equals(me)) {
                answered = true;
                if (!t.equals("seen")) emit(m);
            }
        } catch (Exception x) {
            // başkasının ya da bozuk mesaj
            Rtc.log((host ? "A" : "B") + " mesaj okunamadı: " + x + " " + text.length());
        }
    }

    @Override
    public void send(String text) {
        try {
            JSONObject m = new JSONObject(text);
            String t = m.optString("t");
            if (t.equals("join")) {
                if (!host) {
                    publish(obj("t", "peer", "name", m.optString("name")));
                    Rtc.MAIN.postDelayed(() -> {
                        if (!answered) emit(obj("t", "error", "msg", "Bu kodla bekleyen cihaz bulunamadı. Kodu ve internet bağlantısını kontrol et"));
                    }, 12000);
                }
                emit(obj("t", "joined"));
            } else if (t.equals("deny")) {
                publish(obj("t", "denied", "to", peer));
                peer = null;
            } else {
                if (peer != null) m.put("to", peer);
                publish(m);
            }
        } catch (JSONException ignored) {
            // bozuk mesaj
        }
    }

    @Override
    public void close() {
        if (closed) return;
        if (seal != null && (!host || peer != null)) publish(peer == null ? obj("t", "gone") : obj("t", "gone", "to", peer));
        closed = true;
        out.shutdown();
        if (ws != null) ws.close();
    }
}
