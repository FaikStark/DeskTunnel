package dev.faikstark.desktunnel;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Surface;

/** Tek bir MediaProjection + VirtualDisplay. Android 14 için VirtualDisplay yalnızca bir kez oluşturulur. */
final class Screen {
    private final Context context;
    private final MediaProjection projection;
    private VirtualDisplay display;
    private Surface surface;

    Screen(Context context, MediaProjection projection) {
        this.context = context;
        this.projection = projection;
    }

    static DisplayMetrics metrics(Context c) {
        DisplayMetrics m = new DisplayMetrics();
        c.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m);
        return m;
    }

    void attach(Surface s, int w, int h) {
        surface = s;
        int dpi = metrics(context).densityDpi;
        if (display == null) {
            display = projection.createVirtualDisplay("DeskTunnel", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, s, null, null);
        } else {
            display.resize(w, h, dpi);
            display.setSurface(s);
        }
    }

    void detach() {
        surface = null;
        if (display != null) display.setSurface(null);
    }

    /** Durağan ekranda yeni bir kare üretilmesini sağlar (bağlantı yeni kurulduğunda). */
    void refresh() {
        if (display != null && surface != null) {
            display.setSurface(null);
            display.setSurface(surface);
        }
    }

    void release() {
        if (display != null) display.release();
        display = null;
        projection.stop();
    }
}
