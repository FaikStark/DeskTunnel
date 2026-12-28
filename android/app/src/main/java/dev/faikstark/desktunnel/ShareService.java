package dev.faikstark.desktunnel;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.Surface;

import org.json.JSONException;
import org.json.JSONObject;
import org.webrtc.DataChannel;
import org.webrtc.MediaStreamTrack;
import org.webrtc.PeerConnection;
import org.webrtc.RtpParameters;
import org.webrtc.RtpSender;
import org.webrtc.SurfaceTextureHelper;
import org.webrtc.VideoSource;
import org.webrtc.VideoTrack;

import java.util.Collections;

/** Ekran paylaşımı: kod ile, sunucu ile ya da USB kablosu ile. */
public class ShareService extends Service {
    /** Arayüzün okuduğu durum (yalnızca ana iş parçacığı). */
    static final class State {
        boolean active;
        String mode = "", status = "", code, room, peer, error;
    }

    static final State state = new State();
    static Runnable onChange;
    private static ShareService self;

    private Screen screen;
    private boolean control, lowData;
    private PeerConnection pc;
    private DataChannel dc;
    private VideoSource source;
    private VideoTrack track;
    private SurfaceTextureHelper helper;
    private Surface surface;
    private Signal ws;
    private UsbServer usb;
    private boolean connected, sent;
    private DisplayManager.DisplayListener rotation;
    private int shownW, shownH;

    static void changed() { if (onChange != null) onChange.run(); }

    static void stop(String why) {
        if (self != null) self.finish(why);
    }

    static void decide(boolean allow) {
        ShareService s = self;
        if (s == null || s.ws == null || state.peer == null) return;
        state.peer = null;
        if (allow) {
            s.offer();
            state.status = "Teklif hazırlanıyor…";
            s.watch(s.pc);
        } else {
            s.ws.send("{\"t\":\"deny\"}");
            state.status = "İstek reddedildi. Bekleniyor…";
        }
        s.notify("Paylaşım açık");
        changed();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        if (i == null) { stopSelf(); return START_NOT_STICKY; }
        if ("stop".equals(i.getAction())) { finish("Paylaşımı durdurdun."); return START_NOT_STICKY; }
        Notification n = notification("Paylaşım açık");
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(1, n);
        if (self != null) return START_NOT_STICKY;
        self = this;
        state.active = true;
        state.error = null;
        state.code = null;
        state.peer = null;
        state.mode = i.getStringExtra("mode");
        state.room = i.getStringExtra("room");
        state.status = "Hazırlanıyor…";
        control = i.getBooleanExtra("control", true);
        lowData = i.getBooleanExtra("lowData", false);
        try {
            MediaProjection p = getSystemService(MediaProjectionManager.class)
                    .getMediaProjection(i.getIntExtra("result", 0), i.getParcelableExtra("data"));
            p.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { if (self == ShareService.this) finish("Sistem ekran paylaşımını kapattı."); }
            }, Rtc.MAIN);
            screen = new Screen(this, p);
            if ("usb".equals(state.mode)) startUsb();
            else if ("server".equals(state.mode)) startServer(i.getStringExtra("addr"));
            else if ("phone".equals(state.mode)) startPhone();
            else startCode();
        } catch (Exception e) {
            finish("Paylaşım başlatılamadı: " + e.getMessage());
        }
        changed();
        return START_NOT_STICKY;
    }

    // ---- WebRTC ----
    private int[] captureSize() {
        DisplayMetrics m = Screen.metrics(this);
        return Frames.size(m.widthPixels, m.heightPixels, lowData ? 960 : 1280);
    }

    private void startCapture() {
        source = Rtc.factory(this).createVideoSource(true);
        track = Rtc.factory(this).createVideoTrack("screen", source);
        helper = SurfaceTextureHelper.create("capture", Rtc.egl().getEglBaseContext());
        source.getCapturerObserver().onCapturerStarted(true);
        surface = new Surface(helper.getSurfaceTexture());
        resizeCapture();
        helper.startListening(frame -> source.getCapturerObserver().onFrameCaptured(frame));
        rotation = new DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int id) { }
            @Override public void onDisplayRemoved(int id) { }
            @Override public void onDisplayChanged(int id) { if (id == 0) resizeCapture(); }
        };
        getSystemService(DisplayManager.class).registerDisplayListener(rotation, Rtc.MAIN);
    }

    private void resizeCapture() {
        int[] s = captureSize();
        if (screen == null || helper == null || (s[0] == shownW && s[1] == shownH)) return;
        shownW = s[0];
        shownH = s[1];
        helper.setTextureSize(shownW, shownH);
        screen.attach(surface, shownW, shownH);
    }

    private void offer() {
        connected = false;
        sent = false;
        PeerConnection made = Rtc.peer(this, new Rtc.Obs() {
            @Override void gathered() { publish(); }
            @Override void state(PeerConnection.PeerConnectionState s) { onState(s); }
        });
        pc = made;
        RtpSender sender = made.addTrack(track, Collections.singletonList("screen"));
        if (lowData) {
            RtpParameters p = sender.getParameters();
            for (RtpParameters.Encoding e : p.encodings) {
                e.maxBitrateBps = 400_000;
                e.maxFramerate = 12;
                e.scaleResolutionDownBy = 1.5;
            }
            sender.setParameters(p);
        }
        DataChannel channel = made.createDataChannel("ctl", new DataChannel.Init());
        dc = channel;
        Rtc.listen(channel, () -> Rtc.send(channel, hello()), m -> {
            if (control && ControlService.instance != null) ControlService.instance.handle(m);
        });
        made.createOffer(Rtc.sdp(d -> made.setLocalDescription(Rtc.sdp(null,
                () -> Rtc.MAIN.postDelayed(() -> { if (pc == made) publish(); }, 6000),
                this::finish), d), null, this::finish), new org.webrtc.MediaConstraints());
    }

    private JSONObject hello() {
        try {
            return new JSONObject().put("t", "hello").put("platform", "android");
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 40 saniyede bağlanamazsa nerede kaldığını söyleyip kapatır. */
    private void watch(PeerConnection made) {
        Rtc.MAIN.postDelayed(() -> {
            if (self == this && pc == made && !connected)
                finish("Bağlanılamadı. Takılan aşama: " + state.status);
        }, 40_000);
    }

    private void publish() {
        if (sent || pc == null || pc.getLocalDescription() == null) return;
        sent = true;
        if (ws != null) ws.send("{\"t\":\"sig\",\"data\":" + Rtc.json(pc.getLocalDescription()) + "}");
        Rtc.log("teklif gönderildi");
        state.status = "Teklif gönderildi, cevap bekleniyor…";
        changed();
    }

    private void onState(PeerConnection.PeerConnectionState s) {
        if (self != this) return;
        if (s == PeerConnection.PeerConnectionState.CONNECTED) {
            connected = true;
            state.status = "Bağlantı etkin" + (control ? " (kontrol açık)" : " (yalnızca izleme)");
            notify("Biri ekranını görüyor");
            screen.refresh();
            Rtc.MAIN.postDelayed(() -> { if (self == this && screen != null) screen.refresh(); }, 1500);
            changed();
        } else if (s == PeerConnection.PeerConnectionState.FAILED) {
            finish("Bağlantı kurulamadı ya da koptu. Ağ doğrudan bağlantıya izin vermiyor olabilir; sunucu ya da USB yöntemini dene.");
        } else if (s == PeerConnection.PeerConnectionState.DISCONNECTED) {
            PeerConnection was = pc;
            Rtc.MAIN.postDelayed(() -> {
                if (self == this && pc == was && was.connectionState() == PeerConnection.PeerConnectionState.DISCONNECTED) finish("Bağlantı koptu.");
            }, 8000);
        }
    }

    // ---- tanışma: kod ile ya da kendi sunucunla ----
    private void startCode() {
        startCapture();
        state.code = Seal.newCode();
        state.status = "Hazırlanıyor…";
        ws = new Link(state.code, true, listener());
    }

    private void startPhone() throws java.io.IOException {
        startCapture();
        state.room = String.valueOf(100000 + new java.security.SecureRandom().nextInt(900000));
        ws = new PhoneServer(state.room, listener());
    }

    private void startServer(String addr) {
        String url = WsClient.url(addr);
        startCapture();
        state.status = "Sunucuya bağlanılıyor…";
        ws = new WsClient(url, listener());
    }

    private WsClient.Listener listener() {
        return new WsClient.Listener() {
            @Override public void open() {
                Rtc.MAIN.post(() -> {
                    String room = state.mode.equals("code") ? state.code : state.room;
                    if (ws != null) ws.send("{\"t\":\"join\",\"room\":\"" + room + "\",\"role\":\"host\"}");
                });
            }
            @Override public void message(String t) { Rtc.MAIN.post(() -> serverMessage(t)); }
            @Override public void closed(String reason) { Rtc.MAIN.post(() -> { if (self == ShareService.this && !connected) finish(reason); }); }
        };
    }

    private void serverMessage(String text) {
        if (self != this) return;
        try {
            JSONObject m = new JSONObject(text);
            String t = m.optString("t");
            if (t.equals("joined")) state.status = "Hazır. Bağlanacak kişi bekleniyor…";
            else if (t.equals("error")) { finish(m.optString("msg")); return; }
            else if (t.equals("peer")) {
                state.peer = m.optString("name", "Bilinmeyen");
                state.status = "Bağlantı isteği var";
                notify("Bağlantı isteği: " + state.peer + " (onaylamak için dokun)");
            } else if (t.equals("sig") && pc != null) {
                Rtc.log("cevap geldi");
                state.status = "Cevap geldi, cihazlar birbirine ulaşmaya çalışıyor…";
                pc.setRemoteDescription(Rtc.sdp(null, null, this::finish), Rtc.parse(m.getJSONObject("data").toString(), "answer"));
            } else if (t.equals("peer-left") && !connected) {
                closePeer();
                state.peer = null;
                state.status = "Kullanıcı ayrıldı. Bekleniyor…";
            }
            changed();
        } catch (JSONException | IllegalArgumentException ignored) {
            // bozuk mesaj
        }
    }

    // ---- USB ----
    private void startUsb() {
        usb = new UsbServer(this, screen, control, lowData);
        state.code = usb.code;
        state.status = "Kabloyu tak, PC'de DeskTunnel'da \"USB kablo\" bölümünü aç";
    }

    // ---- kapanış ve bildirim ----
    private void closePeer() {
        DataChannel d = dc;
        PeerConnection p = pc;
        dc = null;
        pc = null;
        if (d != null) { d.unregisterObserver(); d.close(); d.dispose(); }
        if (p != null) p.dispose();
    }

    private void finish(String why) {
        if (self != this) return;
        self = null;
        state.active = false;
        state.code = null;
        state.peer = null;
        state.status = "";
        state.error = why;
        if (ws != null) ws.close();
        ws = null;
        if (usb != null) usb.close();
        usb = null;
        if (rotation != null) getSystemService(DisplayManager.class).unregisterDisplayListener(rotation);
        closePeer();
        if (helper != null) helper.stopListening();
        if (screen != null) screen.release();
        screen = null;
        if (surface != null) surface.release();
        if (track != null) track.dispose();
        if (source != null) source.dispose();
        if (helper != null) helper.dispose();
        helper = null;
        if (ControlService.instance != null) ControlService.instance.reset();
        stopForeground(true);
        stopSelf();
        changed();
    }

    @Override
    public void onDestroy() {
        finish("Paylaşım kapandı.");
        super.onDestroy();
    }

    private Notification notification(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("share", "Ekran paylaşımı", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, ShareService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "share").setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("DeskTunnel")
                .setContentText(text).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(false)
                .addAction(new Notification.Action.Builder(null, "Durdur", stop).build()).build();
    }

    void notify(String text) {
        getSystemService(NotificationManager.class).notify(1, notification(text));
    }

    static void message(String status, String notification) {
        if (self == null) return;
        state.status = status;
        self.notify(notification);
        changed();
    }
}
