package com.multiexpo;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;

/**
 * Plain-Java checks for MpfPreview (run by tools/test.sh): a synthetic JPEG with an MPF segment laid out like the
 * a6500's (little-endian, two entries), and, if MPF_SAMPLE names a real a6500 JPEG, that file too.
 */
public class MpfPreviewTest {
    private static int failures;

    static void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }

    static void le16(byte[] b, int i, int v) { b[i] = (byte) v; b[i + 1] = (byte) (v >> 8); }
    static void le32(byte[] b, int i, long v) { for (int k = 0; k < 4; k++) b[i + k] = (byte) (v >> (8 * k)); }

    public static void main(String[] args) throws Exception {
        // SOI, APP2 "MPF\0" + TIFF header + IFD with tag B002 -> 2 entries, then padding and a second "JPEG"
        int segLen = 2 + 4 + 8 + 2 + 12 + 4 + 32;
        byte[] f = new byte[2 + 2 + segLen + 100 + 50];
        f[0] = (byte) 0xFF; f[1] = (byte) 0xD8;
        f[2] = (byte) 0xFF; f[3] = (byte) 0xE2;
        f[4] = (byte) (segLen >> 8); f[5] = (byte) segLen;
        int s = 6;
        f[s] = 'M'; f[s + 1] = 'P'; f[s + 2] = 'F'; f[s + 3] = 0;
        int tiff = s + 4;
        f[tiff] = 'I'; f[tiff + 1] = 'I'; le16(f, tiff + 2, 0x2A); le32(f, tiff + 4, 8);
        le16(f, tiff + 8, 1);                       // one tag
        le16(f, tiff + 10, 0xB002); le16(f, tiff + 12, 7); le32(f, tiff + 14, 32); le32(f, tiff + 18, 26);
        le32(f, tiff + 22, 0);                      // next IFD
        int list = tiff + 26;
        le32(f, list + 4, 1000); le32(f, list + 8, 0);          // entry 0: the full image
        long prevAbs = f.length - 50;
        le32(f, list + 20, 50); le32(f, list + 24, prevAbs - tiff);  // entry 1: 50 bytes at the end
        f[(int) prevAbs] = (byte) 0xFF; f[(int) prevAbs + 1] = (byte) 0xD8;
        File tmp = File.createTempFile("mpf", ".jpg");
        FileOutputStream o = new FileOutputStream(tmp);
        o.write(f);
        o.close();
        RandomAccessFile r = new RandomAccessFile(tmp, "r");
        long[] found = MpfPreview.find(r);
        r.close();
        tmp.delete();
        check(found != null && found[0] == prevAbs && found[1] == 50,
                "synthetic MPF: " + (found == null ? "null" : found[0] + "+" + found[1]));

        String sample = System.getenv("MPF_SAMPLE");
        if (sample != null && new File(sample).exists()) {
            r = new RandomAccessFile(sample, "r");
            found = MpfPreview.find(r);
            boolean soi = false;
            if (found != null) {
                r.seek(found[0]);
                soi = r.readUnsignedShort() == 0xFFD8;
            }
            r.close();
            check(found != null && soi, "real a6500 JPEG " + sample + ": "
                    + (found == null ? "null" : found[0] + "+" + found[1]));
            if (found != null)
                System.out.println("  " + sample + ": preview at " + found[0] + ", " + found[1] + " bytes");
        }

        System.out.println(failures == 0 ? "MpfPreviewTest OK" : failures + " failure(s)");
        if (failures > 0)
            System.exit(1);
    }
}
