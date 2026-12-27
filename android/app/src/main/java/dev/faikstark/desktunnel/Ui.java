package dev.faikstark.desktunnel;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Koyu, gümüş vurgulu basit arayüz parçaları (PC sürümüyle aynı renkler). */
final class Ui {
    static final int BG = 0xff09090b, CARD = 0xff111114, FIELD = 0xff18181c, LINE = 0xff26262c,
            TEXT = 0xffececf0, MUTED = 0xff8b8b96, SILVER = 0xffc9ccd3, ERR = 0xffff6b6b, OK = 0xff6bd28a, WARN = 0xfff2b84b;

    static int dp(Context c, int v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static GradientDrawable box(Context c, int fill, int stroke, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radius));
        if (stroke != 0) g.setStroke(dp(c, 1), stroke);
        return g;
    }

    /** Kaydırılabilir dikey sayfa kurar ve içini döndürür. */
    static LinearLayout page(Activity a) {
        ScrollView s = new ScrollView(a);
        s.setBackgroundColor(BG);
        s.setFitsSystemWindows(true);
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = dp(a, 18);
        l.setPadding(p, p, p, p);
        s.addView(l);
        a.setContentView(s);
        return l;
    }

    static <T extends View> T add(LinearLayout parent, T v) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(parent.getContext(), 10);
        parent.addView(v, p);
        return v;
    }

    static TextView text(Context c, String s, int size, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    static Button button(Context c, String s, boolean primary, Runnable r) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(primary ? Color.BLACK : TEXT);
        b.setBackground(box(c, primary ? SILVER : FIELD, primary ? 0 : LINE, 12));
        b.setMinHeight(dp(c, 48));
        b.setOnClickListener(v -> r.run());
        return b;
    }

    static LinearLayout card(Context c, String title, String sub, Runnable r) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(box(c, CARD, LINE, 16));
        int p = dp(c, 18);
        l.setPadding(p, p, p, p);
        TextView t = text(c, title, 18, TEXT);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        l.addView(t);
        l.addView(text(c, sub, 13, MUTED));
        l.setOnClickListener(v -> r.run());
        return l;
    }

    static EditText field(Context c, String hint, int lines) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        e.setBackground(box(c, FIELD, LINE, 10));
        int p = dp(c, 12);
        e.setPadding(p, p, p, p);
        e.setTextSize(lines > 1 ? 12 : 15);
        if (lines > 1) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            e.setMinLines(lines);
            e.setMaxLines(lines);
            e.setGravity(Gravity.TOP);
        } else {
            e.setSingleLine(true);
        }
        return e;
    }

    static CheckBox check(Context c, String s, boolean on) {
        CheckBox b = new CheckBox(c);
        b.setText(s);
        b.setTextColor(TEXT);
        b.setChecked(on);
        return b;
    }

    static void copy(Context c, String s) {
        ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("DeskTunnel", s));
        toast(c, "Kopyalandı");
    }

    static String paste(Context c) {
        ClipData d = ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE)).getPrimaryClip();
        if (d == null || d.getItemCount() == 0) return "";
        CharSequence s = d.getItemAt(0).coerceToText(c);
        return s == null ? "" : s.toString();
    }

    static void toast(Context c, String s) { Toast.makeText(c, s, Toast.LENGTH_LONG).show(); }
}
