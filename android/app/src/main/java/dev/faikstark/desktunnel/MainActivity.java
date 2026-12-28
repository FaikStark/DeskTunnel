package dev.faikstark.desktunnel;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.security.SecureRandom;

public class MainActivity extends Activity {
    private String page = "home";
    private Intent pending;
    private AlertDialog ask;
    private boolean visible;
    private String drawn = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        home();
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        ShareService.onChange = this::refresh;
        drawn = "";
        if (ShareService.state.active) sharing();
        else if (page.equals("share")) share();
        else if (page.equals("sharing")) home();
        askPeer();
    }

    @Override
    protected void onPause() {
        visible = false;
        super.onPause();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (page.equals("home") || page.equals("sharing")) super.onBackPressed();
        else home();
    }

    private void refresh() {
        if (ShareService.state.active) sharing();
        else if (page.equals("sharing")) home();
        askPeer();
    }

    private LinearLayout screenPage(boolean back) {
        LinearLayout l = Ui.page(this);
        LinearLayout head = new LinearLayout(this);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic);
        head.addView(logo, Ui.dp(this, 46), Ui.dp(this, 46));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(Ui.dp(this, 12), 0, 0, 0);
        names.addView(Ui.text(this, "DeskTunnel", 22, Ui.TEXT));
        names.addView(Ui.text(this, "Uzak masaüstü", 13, Ui.MUTED));
        head.addView(names);
        Ui.add(l, head);
        if (back) Ui.add(l, Ui.button(this, "← Geri", false, this::home));
        return l;
    }

    private void home() {
        page = "home";
        LinearLayout l = screenPage(false);
        if (ShareService.state.error != null) Ui.add(l, Ui.text(this, ShareService.state.error, 14, Ui.WARN));
        Ui.add(l, Ui.card(this, "Ekranımı paylaş", "Bu telefonu başka bir telefondan ya da PC'den yönettir.", () -> { ShareService.state.error = null; share(); }));
        Ui.add(l, Ui.card(this, "Başka cihaza bağlan", "Bir PC'nin ya da telefonun ekranını gör ve yönet.", this::connect));
        Ui.add(l, Ui.card(this, "USB kablo ile PC", "İnternetsiz ya da az internet: PC bu telefonu kabloyla yönetsin.", () -> { ShareService.state.error = null; usb(); }));
        Ui.add(l, Ui.text(this, "Yalnızca kendi cihazında ya da sahibinin izniyle kullan.", 12, Ui.MUTED));
    }

    private void controlRow(LinearLayout l) {
        if (ControlService.instance != null) {
            Ui.add(l, Ui.text(this, "✓ Dokunma izni açık: karşı taraf yönetebilir", 13, Ui.OK));
        } else {
            Ui.add(l, Ui.text(this, "Karşı tarafın dokunabilmesi için Ayarlar > Erişilebilirlik > DeskTunnel'ı aç. Açılmıyorsa: Uygulama bilgisi > ⋮ > \"Kısıtlanmış ayarlara izin ver\". İzin vermezsen yalnızca izlenirsin.", 13, Ui.WARN));
            Ui.add(l, Ui.button(this, "Erişilebilirlik ayarını aç", false, () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
            Ui.add(l, Ui.button(this, "Uygulama bilgisi", false, () -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + getPackageName())))));
        }
    }

    private void share() {
        page = "share";
        LinearLayout l = screenPage(true);
        controlRow(l);
        CheckBox control = Ui.add(l, Ui.check(this, "Karşı taraf kontrol edebilsin", true));
        CheckBox low = Ui.add(l, Ui.check(this, "Az internet modu (daha az veri, daha düşük kalite)", false));
        Ui.add(l, Ui.button(this, "10 haneli kodla paylaş", true, () -> request("code", control.isChecked(), low.isChecked(), "", "")));
        Ui.add(l, Ui.text(this, "Aynı Wi-Fi'daysanız (internet gerekmez):", 13, Ui.MUTED));
        Ui.add(l, Ui.button(this, "Bu telefonu sunucu yap", true, () -> request("phone", control.isChecked(), low.isChecked(), "", "")));
        Ui.add(l, Ui.text(this, "ya da PC sunucusu ile:", 13, Ui.MUTED));
        EditText addr = Ui.add(l, Ui.field(this, "Sunucu adresi (örn. 192.168.1.20:8765)", 1));
        EditText room = Ui.add(l, Ui.field(this, "Oda kodu", 1));
        room.setText(String.valueOf(100000 + new SecureRandom().nextInt(900000)));
        Ui.add(l, Ui.button(this, "Odayı aç", false, () -> {
            String r = room.getText().toString().trim();
            try {
                WsClient.url(addr.getText().toString());
                if (!r.matches("[A-Za-z0-9-]{4,32}")) throw new IllegalArgumentException("Oda kodu 4-32 harf/rakam olmalı");
                request("server", control.isChecked(), low.isChecked(), addr.getText().toString(), r);
            } catch (IllegalArgumentException e) {
                Ui.toast(this, e.getMessage());
            }
        }));
    }

    private void usb() {
        page = "share";
        LinearLayout l = screenPage(true);
        Ui.add(l, Ui.text(this, "1) Telefonda Geliştirici seçenekleri > USB hata ayıklama açık olmalı.\n(Geliştirici seçenekleri: Telefon hakkında > Yapım numarasına 7 kez dokun.)\n2) Aşağıdan USB modunu başlat.\n3) Kabloyu tak, PC'de DeskTunnel > USB kablo bölümüne ekrandaki kodu yaz.", 14, Ui.TEXT));
        Ui.add(l, Ui.button(this, "Geliştirici seçeneklerini aç", false, () -> {
            try { startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }
            catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
        }));
        controlRow(l);
        CheckBox low = Ui.add(l, Ui.check(this, "Düşük kalite (yavaş kablo/PC için)", false));
        Ui.add(l, Ui.button(this, "USB modunu başlat", true, () -> request("usb", true, low.isChecked(), "", "")));
    }

    @SuppressWarnings("deprecation")
    private void request(String mode, boolean control, boolean low, String addr, String room) {
        pending = new Intent(this, ShareService.class).putExtra("mode", mode).putExtra("control", control)
                .putExtra("lowData", low).putExtra("addr", addr).putExtra("room", room);
        startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), 1);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request != 1 || pending == null) return;
        if (result != RESULT_OK || data == null) {
            Ui.toast(this, "Ekran paylaşımı izni verilmedi");
            return;
        }
        page = "sharing";
        startForegroundService(pending.putExtra("result", result).putExtra("data", data));
        pending = null;
    }

    private void sharing() {
        ShareService.State s = ShareService.state;
        page = "sharing";
        String key = s.mode + "|" + s.status + "|" + s.code + "|" + s.peer;
        // Yalnızca değişince yeniden çiz; yapıştırılan cevap kodu silinmesin
        if (key.equals(drawn)) return;
        drawn = key;
        LinearLayout l = screenPage(false);
        Ui.add(l, Ui.text(this, s.status, 15, Ui.OK));
        if (s.mode.equals("usb") && s.code != null) {
            Ui.add(l, Ui.text(this, "USB kodu: " + s.code, 30, Ui.TEXT));
        } else if (s.mode.equals("phone")) {
            java.util.List<String> ips = WsServer.addresses();
            Ui.add(l, Ui.text(this, "Diğer telefonda \"Başka cihaza bağlan\" bölümünde sunucu ile bağlan:", 14, Ui.TEXT));
            Ui.add(l, Ui.text(this, "Sunucu adresi", 13, Ui.MUTED));
            if (ips.isEmpty()) Ui.add(l, Ui.text(this, "Ağ adresi yok: Wi-Fi'a bağlan, sonra paylaşımı yeniden başlat", 15, Ui.WARN));
            for (String ip : ips) Ui.add(l, Ui.text(this, ip, 28, Ui.TEXT));
            Ui.add(l, Ui.text(this, "Oda kodu", 13, Ui.MUTED));
            Ui.add(l, Ui.text(this, s.room, 36, Ui.TEXT)).setLetterSpacing(0.15f);
        } else if (s.mode.equals("server")) {
            Ui.add(l, Ui.text(this, "Oda kodu: " + s.room, 30, Ui.TEXT));
        } else if (s.code != null && !s.status.startsWith("Bağlantı etkin")) {
            Ui.add(l, Ui.text(this, "Kodu bağlanacak kişiye söyle:", 14, Ui.TEXT));
            Ui.add(l, Ui.text(this, s.code, 36, Ui.TEXT)).setLetterSpacing(0.15f);
            Ui.add(l, Ui.button(this, "Kodu kopyala", true, () -> Ui.copy(this, s.code)));
        }
        if (s.mode.equals("usb")) controlRow(l);
        Ui.add(l, Ui.button(this, "Paylaşımı durdur", false, () -> ShareService.stop("Paylaşımı durdurdun.")));
    }

    private void askPeer() {
        String name = ShareService.state.peer;
        if (name == null) {
            if (ask != null) ask.dismiss();
            ask = null;
        } else if (visible && ask == null) {
            ask = new AlertDialog.Builder(this).setTitle("Bağlantı isteği")
                    .setMessage("\"" + name + "\" ekranını görmek ve kontrol etmek istiyor. İzin veriyor musun?")
                    .setCancelable(false)
                    .setPositiveButton("İzin ver", (d, w) -> { ask = null; ShareService.decide(true); })
                    .setNegativeButton("Reddet", (d, w) -> { ask = null; ShareService.decide(false); }).show();
        }
    }

    private void connect() {
        page = "connect";
        LinearLayout l = screenPage(true);
        EditText code = Ui.add(l, Ui.field(this, "10 haneli kod", 1));
        code.setTextSize(24);
        code.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        Ui.add(l, Ui.button(this, "Panodan yapıştır", false, () -> code.setText(Ui.paste(this).trim())));
        Ui.add(l, Ui.button(this, "Kodla bağlan", true, () -> {
            try {
                String c = Seal.normalize(code.getText().toString());
                startActivity(new Intent(this, ViewerActivity.class).putExtra("code", c).putExtra("room", c).putExtra("name", Build.MODEL));
            } catch (IllegalArgumentException e) {
                Ui.toast(this, e.getMessage());
            }
        }));
        Ui.add(l, Ui.text(this, "ya da sunucu ile (telefon veya PC sunucusu):", 13, Ui.MUTED));
        EditText addr = Ui.add(l, Ui.field(this, "Sunucu adresi (örn. 192.168.1.20:8765)", 1));
        EditText room = Ui.add(l, Ui.field(this, "Oda kodu", 1));
        EditText name = Ui.add(l, Ui.field(this, "Adın", 1));
        name.setText(Build.MODEL);
        Ui.add(l, Ui.button(this, "Bağlan", false, () -> {
            try {
                WsClient.url(addr.getText().toString());
                if (room.getText().toString().trim().isEmpty()) throw new IllegalArgumentException("Oda kodunu yaz");
                startActivity(new Intent(this, ViewerActivity.class).putExtra("addr", addr.getText().toString())
                        .putExtra("room", room.getText().toString().trim()).putExtra("name", name.getText().toString().trim()));
            } catch (IllegalArgumentException e) {
                Ui.toast(this, e.getMessage());
            }
        }));
    }
}
