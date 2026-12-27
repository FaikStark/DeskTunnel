package dev.faikstark.desktunnel;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** 10 karakterlik kod ve mesaj şifreleme. PC'deki link.js ile birebir aynı. */
final class Seal {
    private static final String ABC = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RND = new SecureRandom();
    final String topic;
    private final SecretKeySpec key;

    static String newCode() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 10; i++) b.append(ABC.charAt(RND.nextInt(32)));
        return b.toString();
    }

    static String normalize(String v) {
        String c = v == null ? "" : v.toUpperCase(java.util.Locale.ROOT).replaceAll("[\\s-]", "");
        if (!c.matches("[" + ABC + "]{10}")) throw new IllegalArgumentException("Kod 10 karakter olmalı");
        return c;
    }

    Seal(String code) throws Exception {
        StringBuilder t = new StringBuilder("dt-");
        for (byte x : derive(code, "desktunnel-topic", 12)) t.append(String.format("%02x", x & 255));
        topic = t.toString();
        key = new SecretKeySpec(derive(code, "desktunnel-key", 32), "AES");
    }

    private static byte[] derive(String code, String salt, int n) throws Exception {
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(new PBEKeySpec(code.toCharArray(), salt.getBytes(StandardCharsets.UTF_8), 100000, n * 8)).getEncoded();
    }

    String seal(String json) throws Exception {
        Deflater d = new Deflater(9, true);
        d.setInput(json.getBytes(StandardCharsets.UTF_8));
        d.finish();
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        while (!d.finished()) z.write(buf, 0, d.deflate(buf));
        d.end();
        byte[] iv = new byte[12];
        RND.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] enc = c.doFinal(z.toByteArray());
        byte[] out = Arrays.copyOf(iv, 12 + enc.length);
        System.arraycopy(enc, 0, out, 12, enc.length);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(out);
    }

    String open(String text) throws Exception {
        byte[] u = Base64.getUrlDecoder().decode(text);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, u, 0, 12));
        Inflater in = new Inflater(true);
        in.setInput(c.doFinal(u, 12, u.length - 12));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        while (!in.finished()) {
            int n = in.inflate(buf);
            if (n == 0 && (in.needsInput() || in.needsDictionary())) break;
            out.write(buf, 0, n);
            if (out.size() > 200_000) throw new IllegalArgumentException();
        }
        in.end();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
