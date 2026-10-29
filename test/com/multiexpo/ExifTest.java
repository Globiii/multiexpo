package com.multiexpo;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;

/**
 * Plain-Java checks for Exif (run by tools/test.sh): a synthetic EXIF block, and, if MPF_SAMPLE names a real a6500
 * JPEG, its EXIF copied into a JpegWriter file at EXIF_OUT (checked with exiftool by hand or by the caller).
 */
public class ExifTest {
    private static int failures;

    static void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) throws Exception {
        // FF E1 len "Exif\0\0" | II 2A 00 08000000 | IFD0: 1 entry, next IFD = 0x40
        byte[] seg = new byte[2 + 2 + 6 + 8 + 2 + 12 + 4];
        seg[0] = (byte) 0xFF; seg[1] = (byte) 0xE1;
        seg[2] = 0; seg[3] = (byte) (seg.length - 2);
        System.arraycopy("Exif\0\0".getBytes("ISO-8859-1"), 0, seg, 4, 6);
        int t = 10;
        seg[t] = 'I'; seg[t + 1] = 'I'; seg[t + 2] = 0x2A; seg[t + 4] = 8;
        seg[t + 8] = 1;
        int next = t + 8 + 2 + 12;
        seg[next] = 0x40;
        Exif.unlinkThumbnail(seg, t);
        check(seg[next] == 0 && seg[next + 1] == 0 && seg[next + 2] == 0 && seg[next + 3] == 0, "IFD1 link cut");

        File tmp = File.createTempFile("exif", ".jpg");
        FileOutputStream o = new FileOutputStream(tmp);
        o.write(new byte[] { (byte) 0xFF, (byte) 0xD8 });
        o.write(seg);
        o.write(new byte[] { (byte) 0xFF, (byte) 0xDA, 0, 2 });
        o.close();
        RandomAccessFile r = new RandomAccessFile(tmp, "r");
        byte[] found = Exif.app1(r);
        r.close();
        tmp.delete();
        check(found != null && found.length == seg.length, "APP1 found in a synthetic JPEG");

        String sample = System.getenv("MPF_SAMPLE"), outPath = System.getenv("EXIF_OUT");
        if (sample != null && new File(sample).exists() && outPath != null) {
            r = new RandomAccessFile(sample, "r");
            byte[] app1 = Exif.app1(r);
            r.close();
            check(app1 != null, "EXIF in the real JPEG");
            FileOutputStream out = new FileOutputStream(outPath);
            JpegWriter jw = new JpegWriter(out, 64, 48, 90, app1);
            int[] rows = new int[64 * 48];
            java.util.Arrays.fill(rows, 0xFF808080);
            jw.write(rows, 0, 48);
            jw.finish();
            out.close();
            System.out.println("  wrote " + outPath + " with " + (app1 == null ? 0 : app1.length) + " bytes of EXIF");
        }
        System.out.println(failures == 0 ? "ExifTest OK" : failures + " failure(s)");
        if (failures > 0)
            System.exit(1);
    }
}
