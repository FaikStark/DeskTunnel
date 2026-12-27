package dev.faikstark.desktunnel;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import org.json.JSONException;
import org.json.JSONObject;
import org.webrtc.DataChannel;
import org.webrtc.PeerConnection;
import org.webrtc.RendererCommon;
import org.webrtc.RtpReceiver;
import org.webrtc.SurfaceViewRenderer;
import org.webrtc.VideoTrack;

/** Uzak ekranı gösterir ve dokunuşları karşı tarafa gönderir (PC ya da telefon). */
public class ViewerActivity extends Activity {
    private PeerConnection pc;
    private DataChannel dc;
    private WsClient ws;
    private VideoTrack remote;
    private SurfaceViewRenderer video;
    private LinearLayout bar, status;
    private boolean connected, control = true, phoneTarget, sent, over;

    // PC'ye dokunma çevirisi
    private float startX, startY, lastY;
    private boolean moved, held, pressed, scrolling;
    private final Runnable longPress = () -> {
        held = true;
        video.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        mouse("md", 2);
        mouse("mu", 2);
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        String addr = getIntent().getStringExtra("addr");
        if (addr == null) byCode();
        else byServer(addr, getIntent().getStringExtra("room"), getIntent().getStringExtra("name"));
    }

    private void fail(String why) {
        if (over || isFinishing()) return;
        over = true;
        ShareService.state.error = why;
        Ui.toast(this, why);
        finish();
    }

    // ---- bağlantı ----
    private void byCode() {
        LinearLayout l = Ui.page(this);
        Ui.add(l, Ui.text(this, "1) Paylaşan kişinin kodunu yapıştır:", 15, Ui.TEXT));
        EditText offer = Ui.add(l, Ui.field(this, "DT1.…", 4));
        Ui.add(l, Ui.button(this, "Panodan yapıştır", false, () -> offer.setText(Ui.paste(this))));
        LinearLayout out = new LinearLayout(this);
        out.setOrientation(LinearLayout.VERTICAL);
        Button[] go = new Button[1];
        go[0] = Ui.add(l, Ui.button(this, "Cevap kodu üret", true, () -> {
            try {
                String json = Codec.decode(offer.getText().toString());
                Rtc.parse(json, "offer");
                go[0].setEnabled(false);
                Ui.add(out, Ui.text(this, "Hazırlanıyor…", 14, Ui.MUTED));
                makePeer(false);
                answer(json, false, out);
            } catch (IllegalArgumentException e) {
                Ui.toast(this, e.getMessage());
            }
        }));
        Ui.add(l, out);
    }

    private void byServer(String addr, String room, String name) {
        status = Ui.page(this);
        say("Sunucuya bağlanılıyor…");
        ws = new WsClient(WsClient.url(addr), new WsClient.Listener() {
            @Override public void open() {
                Rtc.MAIN.post(() -> {
                    try {
                        if (ws != null) ws.send(new JSONObject().put("t", "join").put("room", room).put("role", "viewer").put("name", name).toString());
                    } catch (JSONException ignored) { /* olmaz */ }
                });
            }
            @Override public void message(String t) { Rtc.MAIN.post(() -> serverMessage(t)); }
            @Override public void closed(String reason) { Rtc.MAIN.post(() -> { if (!connected) fail(reason); }); }
        });
    }

    private void say(String s) {
        status.removeAllViews();
        Ui.add(status, Ui.text(this, s, 16, Ui.TEXT));
        Ui.add(status, Ui.button(this, "İptal", false, this::finish));
    }

    private void serverMessage(String text) {
        if (isDestroyed()) return;
        try {
            JSONObject m = new JSONObject(text);
            String t = m.optString("t");
            if (t.equals("joined")) say("Odaya girildi. Paylaşan kişinin onayı bekleniyor…");
            else if (t.equals("error")) fail(m.optString("msg"));
            else if (t.equals("denied")) fail("Paylaşan kişi isteği reddetti.");
            else if (t.equals("gone")) fail("Paylaşan kişi ayrıldı.");
            else if (t.equals("sig") && pc == null) {
                say("Bağlanıyor…");
                makePeer(true);
                answer(m.getJSONObject("data").toString(), true, null);
            }
        } catch (JSONException | IllegalArgumentException e) {
            fail("Sunucudan bozuk mesaj geldi");
        }
    }

    private void makePeer(boolean overServer) {
        pc = Rtc.peer(this, new Rtc.Obs() {
            @Override void gathered() { publish(overServer); }
            @Override void state(PeerConnection.PeerConnectionState s) {
                if (isDestroyed()) return;
                if (s == PeerConnection.PeerConnectionState.CONNECTED && !connected) { connected = true; remoteView(); }
                else if (s == PeerConnection.PeerConnectionState.FAILED) fail("Bağlantı kurulamadı ya da koptu. Sunucu yöntemini ya da aynı Wi-Fi'ı dene.");
                else if (s == PeerConnection.PeerConnectionState.DISCONNECTED)
                    Rtc.MAIN.postDelayed(() -> { if (!isDestroyed() && pc != null && pc.connectionState() == PeerConnection.PeerConnectionState.DISCONNECTED) fail("Bağlantı koptu."); }, 8000);
            }
            @Override void track(RtpReceiver r) {
                if (r.track() instanceof VideoTrack) {
                    remote = (VideoTrack) r.track();
                    if (video != null) remote.addSink(video);
                }
            }
            @Override void channel(DataChannel channel) {
                dc = channel;
                Rtc.listen(channel, null, m -> {
                    if (m.optString("t").equals("hello")) {
                        phoneTarget = m.optString("platform").equals("android");
                        if (bar != null) toolbar();
                    }
                });
            }
        });
    }

    private LinearLayout codeOut;

    private void answer(String offerJson, boolean overServer, LinearLayout out) {
        codeOut = out;
        PeerConnection p = pc;
        p.setRemoteDescription(Rtc.sdp(null, () -> p.createAnswer(Rtc.sdp(d -> p.setLocalDescription(Rtc.sdp(null,
                () -> Rtc.MAIN.postDelayed(() -> { if (!isDestroyed()) publish(overServer); }, 6000),
                this::fail), d), null, this::fail), new org.webrtc.MediaConstraints()), this::fail), Rtc.parse(offerJson, "offer"));
    }

    private void publish(boolean overServer) {
        if (sent || isDestroyed() || pc == null || pc.getLocalDescription() == null) return;
        sent = true;
        String json = Rtc.json(pc.getLocalDescription());
        if (overServer) {
            if (ws != null) ws.send("{\"t\":\"sig\",\"data\":" + json + "}");
            return;
        }
        if (connected) return;
        String code = Codec.encode(json);
        codeOut.removeAllViews();
        Ui.add(codeOut, Ui.text(this, "2) Bu cevap kodunu paylaşan kişiye gönder. O \"Bağlan\" deyince bağlantı kurulur:", 15, Ui.TEXT));
        EditText own = Ui.add(codeOut, Ui.field(this, "", 4));
        own.setText(code);
        Ui.add(codeOut, Ui.button(this, "Cevap kodunu kopyala", true, () -> Ui.copy(this, code)));
    }

    // ---- uzak ekran ----
    private void remoteView() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff000000);
        root.setFitsSystemWindows(true);
        FrameLayout stage = new FrameLayout(this);
        video = new SurfaceViewRenderer(this);
        video.init(Rtc.egl().getEglBaseContext(), null);
        video.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT);
        video.setEnableHardwareScaler(false);
        stage.addView(video, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(Ui.CARD);
        root.addView(bar);
        setContentView(root);
        video.setOnTouchListener(this::touch);
        if (remote != null) remote.addSink(video);
        toolbar();
    }

    private void toolbar() {
        bar.removeAllViews();
        EditText keys = new EditText(this);
        keys.setHint("Buraya yaz, karşıda yazılır");
        keys.setTextColor(Ui.TEXT);
        keys.setHintTextColor(Ui.MUTED);
        keys.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        keys.setVisibility(View.GONE);
        keys.addTextChangedListener(new TextWatcher() {
            private String old = "";
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) {
                String now = e.toString();
                int same = 0;
                while (same < old.length() && same < now.length() && old.charAt(same) == now.charAt(same)) same++;
                for (int i = same; i < old.length(); i++) special("backspace", 8);
                if (now.length() > same) text(now.substring(same));
                old = now;
            }
        });
        keys.setOnEditorActionListener((v, id, ev) -> {
            if (ev == null || ev.getAction() == KeyEvent.ACTION_DOWN) special("enter", 13);
            return true;
        });
        bar.addView(keys);
        LinearLayout row = new LinearLayout(this);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.addView(row);
        bar.addView(scroll);
        tool(row, "✕", this::finish);
        tool(row, "⌨", () -> {
            boolean show = keys.getVisibility() != View.VISIBLE;
            keys.setVisibility(show ? View.VISIBLE : View.GONE);
            InputMethodManager im = getSystemService(InputMethodManager.class);
            if (show) { keys.requestFocus(); im.showSoftInput(keys, 0); }
            else im.hideSoftInputFromWindow(keys.getWindowToken(), 0);
        });
        Button[] c = new Button[1];
        c[0] = tool(row, control ? "Kontrol: açık" : "Kontrol: kapalı", () -> { control = !control; c[0].setText(control ? "Kontrol: açık" : "Kontrol: kapalı"); });
        tool(row, "⌫", () -> special("backspace", 8));
        tool(row, "Enter", () -> special("enter", 13));
        if (phoneTarget) {
            tool(row, "◀ Geri", () -> special("back", 27));
            tool(row, "● Ana", () -> special("home", 0));
            tool(row, "■ Uygulamalar", () -> special("recents", 0));
            tool(row, "Bildirimler", () -> special("notifications", 0));
        } else {
            tool(row, "Esc", () -> special("back", 27));
            tool(row, "Tab", () -> vk(9, false));
            tool(row, "Win", () -> vk(91, true));
        }
    }

    private Button tool(LinearLayout row, String label, Runnable r) {
        Button b = Ui.button(this, label, false, r);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMargins(6, 6, 6, 6);
        b.setMinWidth(Ui.dp(this, 52));
        b.setMinimumWidth(Ui.dp(this, 52));
        row.addView(b, p);
        return b;
    }

    // ---- girdi ----
    private void send(JSONObject m) {
        if (control) Rtc.send(dc, m);
    }

    private JSONObject msg(String t) {
        JSONObject m = new JSONObject();
        try { m.put("t", t); } catch (JSONException ignored) { /* olmaz */ }
        return m;
    }

    private void put(JSONObject m, String k, Object v) {
        try { m.put(k, v); } catch (JSONException ignored) { /* olmaz */ }
    }

    private void text(String s) {
        JSONObject m = msg("txt");
        put(m, "s", s);
        send(m);
    }

    private void vk(int code, boolean ext) {
        for (String t : new String[]{"kd", "ku"}) {
            JSONObject m = msg(t);
            put(m, "vk", code);
            put(m, "ext", ext);
            send(m);
        }
    }

    private void special(String name, int code) {
        if (phoneTarget) {
            JSONObject m = msg("key");
            put(m, "k", name);
            send(m);
        } else if (code > 0) {
            vk(code, false);
        }
    }

    private void move(float x, float y) {
        JSONObject m = msg("mm");
        put(m, "x", (double) Math.max(0, Math.min(1, x / video.getWidth())));
        put(m, "y", (double) Math.max(0, Math.min(1, y / video.getHeight())));
        send(m);
    }

    private void mouse(String t, int button) {
        JSONObject m = msg(t);
        put(m, "b", button);
        send(m);
    }

    private boolean touch(View v, MotionEvent e) {
        int action = e.getActionMasked();
        if (video.getWidth() == 0) return true;
        if (phoneTarget) {
            // Telefon hedefi: dokunuş olduğu gibi iletilir; süreyi karşı taraf ölçer
            if (action == MotionEvent.ACTION_DOWN) { move(e.getX(), e.getY()); mouse("md", 0); }
            else if (action == MotionEvent.ACTION_MOVE) move(e.getX(), e.getY());
            else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) { move(e.getX(), e.getY()); mouse("mu", 0); }
            return true;
        }
        // PC hedefi: dokun = sol tık, basılı tut = sağ tık, sürükle = sürükle, iki parmak = kaydır
        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        if (action == MotionEvent.ACTION_DOWN) {
            startX = e.getX();
            startY = e.getY();
            moved = held = pressed = scrolling = false;
            move(startX, startY);
            v.postDelayed(longPress, 500);
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            v.removeCallbacks(longPress);
            if (pressed) { mouse("mu", 0); pressed = false; }
            scrolling = true;
            lastY = e.getY(0);
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (scrolling) {
                float dy = lastY - e.getY(0);
                if (Math.abs(dy) > 6) {
                    JSONObject m = msg("wh");
                    put(m, "dy", Math.round(dy * 3));
                    send(m);
                    lastY = e.getY(0);
                }
            } else if (!held) {
                if (!moved && Math.hypot(e.getX() - startX, e.getY() - startY) > slop) {
                    moved = true;
                    v.removeCallbacks(longPress);
                    mouse("md", 0);
                    pressed = true;
                }
                if (moved) move(e.getX(), e.getY());
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            v.removeCallbacks(longPress);
            if (pressed) mouse("mu", 0);
            else if (action == MotionEvent.ACTION_UP && !held && !scrolling && !moved) { mouse("md", 0); mouse("mu", 0); }
        }
        return true;
    }

    @Override
    protected void onDestroy() {
        if (ws != null) ws.close();
        ws = null;
        if (remote != null && video != null) remote.removeSink(video);
        if (dc != null) { dc.unregisterObserver(); dc.close(); dc.dispose(); dc = null; }
        if (pc != null) { pc.dispose(); pc = null; }
        if (video != null) video.release();
        super.onDestroy();
    }
}
