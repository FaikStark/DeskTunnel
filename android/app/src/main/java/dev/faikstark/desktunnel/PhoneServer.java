package dev.faikstark.desktunnel;

import org.json.JSONException;
import org.json.JSONObject;

/** Kontrol edilen telefonun kendisi sunucu olur. Tek oda, tek izleyici; PC'deki server.js ile aynı mesajlar. */
final class PhoneServer implements Signal, WsServer.Listener {
    static final int PORT = 8765;

    private final String room;
    private final WsClient.Listener listener;
    private final WsServer server;
    private WsServer.Conn viewer;
    private int wrong;
    private volatile boolean closed;

    PhoneServer(String room, WsClient.Listener listener) throws java.io.IOException {
        this.room = room;
        this.listener = listener;
        server = new WsServer(PORT, this);
        Rtc.MAIN.post(listener::open);
    }

    private static String msg(String t, String key, String value) {
        try {
            JSONObject o = new JSONObject().put("t", t);
            if (key != null) o.put(key, value);
            return o.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public synchronized void message(WsServer.Conn c, String text) {
        try {
            JSONObject m = new JSONObject(text);
            String t = m.optString("t");
            if (t.equals("join") && m.optString("role").equals("viewer") && viewer != c) {
                if (wrong >= 10) {
                    c.send(msg("error", "msg", "Çok fazla yanlış deneme. Diğer telefonda odayı yeniden aç"));
                } else if (!room.equals(m.optString("room"))) {
                    wrong++;
                    c.send(msg("error", "msg", "Oda kodu yanlış"));
                } else if (viewer != null) {
                    c.send(msg("error", "msg", "Bu odada zaten bir kullanıcı bağlı"));
                } else {
                    viewer = c;
                    c.send(msg("joined", null, null));
                    String name = m.optString("name", "Bilinmeyen");
                    listener.message(msg("peer", "name", name.substring(0, Math.min(40, name.length()))));
                }
            } else if (t.equals("sig") && c == viewer) {
                listener.message(text);
            }
        } catch (JSONException ignored) {
            // bozuk mesaj
        }
    }

    @Override
    public synchronized void gone(WsServer.Conn c) {
        if (c != viewer) return;
        viewer = null;
        if (!closed) listener.message(msg("peer-left", null, null));
    }

    @Override
    public synchronized void send(String text) {
        try {
            String t = new JSONObject(text).optString("t");
            if (t.equals("join")) {
                listener.message(msg("joined", null, null));
            } else if (viewer != null && t.equals("deny")) {
                viewer.send(msg("denied", null, null));
                viewer.close();
                viewer = null;
            } else if (viewer != null) {
                viewer.send(text);
            }
        } catch (JSONException ignored) {
            // bozuk mesaj
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (viewer != null) viewer.send(msg("gone", null, null));
        server.close();
    }
}
