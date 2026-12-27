package dev.faikstark.desktunnel;

import java.io.IOException;
import java.io.OutputStream;

/** USB modu paketi: [tür 1 bayt][uzunluk 4 bayt, büyük uçlu][veri]. PC'de usbproto.js okur. */
final class Frames {
    static final int JSON = 'J';
    static final int VIDEO = 'V';

    static void write(OutputStream out, int type, byte[] data) throws IOException {
        int n = data.length;
        out.write(new byte[]{(byte) type, (byte) (n >>> 24), (byte) (n >>> 16), (byte) (n >>> 8), (byte) n});
        out.write(data);
        out.flush();
    }

    /** Paylaşılacak görüntü boyutu: uzun kenar en fazla max, 16'nın katı. */
    static int[] size(int w, int h, int max) {
        double k = Math.min(1.0, (double) max / Math.max(w, h));
        return new int[]{Math.max(16, (int) Math.round(w * k / 16) * 16), Math.max(16, (int) Math.round(h * k / 16) * 16)};
    }
}
