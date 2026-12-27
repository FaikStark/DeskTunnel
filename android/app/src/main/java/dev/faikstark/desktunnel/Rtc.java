package dev.faikstark.desktunnel;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;
import org.webrtc.DataChannel;
import org.webrtc.DefaultVideoDecoderFactory;
import org.webrtc.DefaultVideoEncoderFactory;
import org.webrtc.EglBase;
import org.webrtc.IceCandidate;
import org.webrtc.MediaStream;
import org.webrtc.PeerConnection;
import org.webrtc.PeerConnectionFactory;
import org.webrtc.RtpReceiver;
import org.webrtc.SdpObserver;
import org.webrtc.SessionDescription;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.function.Consumer;

/** WebRTC ortak parçaları. Tüm geri çağrılar ana iş parçacığına taşınır. */
final class Rtc {
    static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static PeerConnectionFactory factory;
    private static EglBase egl;

    static synchronized EglBase egl() {
        if (egl == null) egl = EglBase.create();
        return egl;
    }

    static synchronized PeerConnectionFactory factory(Context c) {
        if (factory == null) {
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(c.getApplicationContext()).createInitializationOptions());
            factory = PeerConnectionFactory.builder()
                    .setVideoEncoderFactory(new DefaultVideoEncoderFactory(egl().getEglBaseContext(), true, true))
                    .setVideoDecoderFactory(new DefaultVideoDecoderFactory(egl().getEglBaseContext()))
                    .createPeerConnectionFactory();
        }
        return factory;
    }

    static class Obs implements PeerConnection.Observer {
        void gathered() { }
        void state(PeerConnection.PeerConnectionState s) { }
        void channel(DataChannel dc) { }
        void track(RtpReceiver r) { }

        @Override public void onSignalingChange(PeerConnection.SignalingState s) { }
        @Override public void onIceConnectionChange(PeerConnection.IceConnectionState s) { }
        @Override public void onIceConnectionReceivingChange(boolean b) { }
        @Override public void onIceGatheringChange(PeerConnection.IceGatheringState s) {
            if (s == PeerConnection.IceGatheringState.COMPLETE) MAIN.post(this::gathered);
        }
        @Override public void onIceCandidate(IceCandidate c) { }
        @Override public void onIceCandidatesRemoved(IceCandidate[] c) { }
        @Override public void onAddStream(MediaStream s) { }
        @Override public void onRemoveStream(MediaStream s) { }
        @Override public void onDataChannel(DataChannel dc) { MAIN.post(() -> channel(dc)); }
        @Override public void onRenegotiationNeeded() { }
        @Override public void onAddTrack(RtpReceiver r, MediaStream[] s) { MAIN.post(() -> track(r)); }
        @Override public void onConnectionChange(PeerConnection.PeerConnectionState s) { MAIN.post(() -> state(s)); }
    }

    static PeerConnection peer(Context c, Obs o) {
        PeerConnection.RTCConfiguration cfg = new PeerConnection.RTCConfiguration(Collections.singletonList(
                PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()));
        cfg.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;
        return factory(c).createPeerConnection(cfg, o);
    }

    static SdpObserver sdp(Consumer<SessionDescription> created, Runnable set, Consumer<String> fail) {
        return new SdpObserver() {
            @Override public void onCreateSuccess(SessionDescription d) { if (created != null) MAIN.post(() -> created.accept(d)); }
            @Override public void onSetSuccess() { if (set != null) MAIN.post(set); }
            @Override public void onCreateFailure(String e) { MAIN.post(() -> fail.accept(e)); }
            @Override public void onSetFailure(String e) { MAIN.post(() -> fail.accept(e)); }
        };
    }

    static String json(SessionDescription d) {
        try {
            return new JSONObject().put("type", d.type.canonicalForm()).put("sdp", d.description).toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static SessionDescription parse(String json, String expected) {
        try {
            JSONObject o = new JSONObject(json);
            if (!expected.equals(o.getString("type")))
                throw new IllegalArgumentException(expected.equals("offer") ? "Bu bir cevap kodu. Paylaşanın ilk kodunu yapıştır" : "Bu bir paylaşım kodu. Karşı tarafın cevap kodunu yapıştır");
            return new SessionDescription(SessionDescription.Type.fromCanonicalForm(expected), o.getString("sdp"));
        } catch (JSONException e) {
            throw new IllegalArgumentException("Kod okunamadı");
        }
    }

    static void send(DataChannel dc, JSONObject m) {
        if (dc != null && dc.state() == DataChannel.State.OPEN)
            dc.send(new DataChannel.Buffer(ByteBuffer.wrap(m.toString().getBytes(StandardCharsets.UTF_8)), false));
    }

    /** Kanal mesajlarını ve açılışı ana iş parçacığında iletir. */
    static void listen(DataChannel dc, Runnable opened, Consumer<JSONObject> onMessage) {
        dc.registerObserver(new DataChannel.Observer() {
            private boolean told;
            @Override public void onBufferedAmountChange(long p) { }
            @Override public void onStateChange() { MAIN.post(this::check); }
            private void check() {
                try {
                    if (!told && dc.state() == DataChannel.State.OPEN) { told = true; if (opened != null) opened.run(); }
                } catch (IllegalStateException ignored) { /* kapatıldı */ }
            }
            @Override public void onMessage(DataChannel.Buffer b) {
                byte[] data = new byte[b.data.remaining()];
                b.data.get(data);
                MAIN.post(() -> {
                    try { onMessage.accept(new JSONObject(new String(data, StandardCharsets.UTF_8))); }
                    catch (JSONException ignored) { /* bozuk mesaj */ }
                });
            }
        });
    }
}
