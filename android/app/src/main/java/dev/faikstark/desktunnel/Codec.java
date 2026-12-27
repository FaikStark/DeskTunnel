package dev.faikstark.desktunnel;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** PC'deki codec.js ile aynı bağlantı kodu: "DT1." + base64url(deflate-raw(json)). */
final class Codec {
    static String encode(String json) {
        Deflater d = new Deflater(9, true);
        d.setInput(json.getBytes(StandardCharsets.UTF_8));
        d.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        while (!d.finished()) out.write(buf, 0, d.deflate(buf));
        d.end();
        return "DT1." + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray());
    }

    static String decode(String text) {
        String t = text == null ? "" : text.replaceAll("\\s+", "");
        if (!t.startsWith("DT1.")) throw new IllegalArgumentException("Kod geçersiz. \"DT1.\" ile başlamalı, eksiksiz kopyala");
        try {
            Inflater in = new Inflater(true);
            in.setInput(Base64.getUrlDecoder().decode(t.substring(4)));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            while (!in.finished()) {
                int n = in.inflate(buf);
                if (n == 0 && (in.needsInput() || in.needsDictionary())) break;
                out.write(buf, 0, n);
                if (out.size() > 200_000) throw new IllegalArgumentException();
            }
            in.end();
            String s = new String(out.toByteArray(), StandardCharsets.UTF_8);
            if (!s.startsWith("{") || !s.endsWith("}")) throw new IllegalArgumentException();
            return s;
        } catch (Exception e) {
            throw new IllegalArgumentException("Kod okunamadı. Eksik ya da bozuk kopyalanmış olabilir");
        }
    }
}
