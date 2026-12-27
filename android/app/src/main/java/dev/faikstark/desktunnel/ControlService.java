package dev.faikstark.desktunnel;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Karşı taraftan gelen dokunma ve yazmayı uygular. Yalnızca paylaşım açıkken komut alır. */
public class ControlService extends AccessibilityService {
    static ControlService instance;

    private final List<float[]> points = new ArrayList<>();
    private float x = 0.5f, y = 0.5f;
    private long downAt, wheelAt;
    private double wheel;
    private boolean down;
    private String secret = "";
    private int secretNode;

    @Override protected void onServiceConnected() { instance = this; }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }

    @Override
    public boolean onUnbind(android.content.Intent i) {
        instance = null;
        return super.onUnbind(i);
    }

    void reset() {
        down = false;
        points.clear();
        secret = "";
    }

    /** PC sürümüyle aynı mesajlar: mm, md, mu, wh, kd, ku; ek olarak txt ve key. */
    void handle(JSONObject m) {
        switch (m.optString("t")) {
            case "mm": {
                double nx = m.optDouble("x"), ny = m.optDouble("y");
                if (Double.isNaN(nx) || Double.isNaN(ny)) return;
                x = (float) Math.max(0, Math.min(1, nx));
                y = (float) Math.max(0, Math.min(1, ny));
                if (down && points.size() < 400) points.add(new float[]{x, y});
                return;
            }
            case "md": {
                int b = m.optInt("b", -1);
                if (b == 2) performGlobalAction(GLOBAL_ACTION_BACK);
                else if (b == 1) performGlobalAction(GLOBAL_ACTION_HOME);
                else if (b == 0) {
                    down = true;
                    downAt = SystemClock.uptimeMillis();
                    points.clear();
                    points.add(new float[]{x, y});
                }
                return;
            }
            case "mu": {
                if (m.optInt("b", -1) != 0 || !down) return;
                down = false;
                stroke(points, Math.max(20, Math.min(5000, SystemClock.uptimeMillis() - downAt)));
                points.clear();
                return;
            }
            case "wh": {
                wheel += m.optDouble("dy", 0);
                long now = SystemClock.uptimeMillis();
                if (now - wheelAt < 180 || Math.abs(wheel) < 10) return;
                wheelAt = now;
                float dy = (float) Math.max(-0.35, Math.min(0.35, -wheel / 1000.0));
                wheel = 0;
                List<float[]> p = new ArrayList<>();
                p.add(new float[]{x, y});
                p.add(new float[]{x, Math.max(0.02f, Math.min(0.98f, y + dy))});
                stroke(p, 150);
                return;
            }
            case "kd": {
                int vk = m.optInt("vk");
                if (vk == 8) key("backspace");
                else if (vk == 13) key("enter");
                else if (vk == 27) key("back");
                return;
            }
            case "txt": {
                String s = m.optString("s");
                if (!s.isEmpty() && s.length() <= 500) type(s, 0);
                return;
            }
            case "key":
                key(m.optString("k"));
                return;
            default:
        }
    }

    private void key(String k) {
        switch (k) {
            case "back": performGlobalAction(GLOBAL_ACTION_BACK); break;
            case "home": performGlobalAction(GLOBAL_ACTION_HOME); break;
            case "recents": performGlobalAction(GLOBAL_ACTION_RECENTS); break;
            case "notifications": performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS); break;
            case "backspace": type("", 1); break;
            case "enter": {
                AccessibilityNodeInfo n = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (n == null) return;
                if (Build.VERSION.SDK_INT >= 30 && !n.isMultiLine()) n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
                else type("\n", 0);
                break;
            }
            default:
        }
    }

    private void stroke(List<float[]> p, long ms) {
        if (p.isEmpty()) return;
        DisplayMetrics d = Screen.metrics(this);
        Path path = new Path();
        path.moveTo(p.get(0)[0] * (d.widthPixels - 1), p.get(0)[1] * (d.heightPixels - 1));
        for (int i = 1; i < p.size(); i++) path.lineTo(p.get(i)[0] * (d.widthPixels - 1), p.get(i)[1] * (d.heightPixels - 1));
        dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(path, 0, ms)).build(), null, null);
    }

    private void type(String add, int delete) {
        AccessibilityNodeInfo n = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (n == null || !n.isEditable()) return;
        boolean password = n.isPassword();
        String old;
        if (password) {
            // Parola alanlarının metni okunamaz; yazılanlar burada tutulur
            if (secretNode != n.hashCode()) { secret = ""; secretNode = n.hashCode(); }
            old = secret;
        } else {
            old = n.isShowingHintText() || n.getText() == null ? "" : n.getText().toString();
        }
        int from = password ? -1 : n.getTextSelectionStart(), to = password ? -1 : n.getTextSelectionEnd();
        if (from < 0 || to < 0 || from > old.length() || to > old.length()) from = to = old.length();
        if (from > to) { int t = from; from = to; to = t; }
        if (delete > 0 && from == to && from > 0) from = old.offsetByCodePoints(from, -1);
        String next = old.substring(0, from) + add + old.substring(to);
        if (password) secret = next;
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, next);
        n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        Bundle sel = new Bundle();
        sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, from + add.length());
        sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, from + add.length());
        n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel);
    }
}
