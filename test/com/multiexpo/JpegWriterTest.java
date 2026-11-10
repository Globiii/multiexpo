package com.multiexpo;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;

/** Plain-Java checks for JpegWriter (run by tools/test.sh): encode, decode with the JDK's own decoder, compare. */
public class JpegWriterTest {
    private static int failures;

    static void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }

    /** A test picture: gradients in all three channels, a hard edge, and some noise. */
    /** True: a smooth gradient instead of the harsh pattern. */
    static boolean smooth;
    /** True: the harsh pattern in grey, so only luminance (kept at full resolution) is tested. */
    static boolean grey;

    static int pixel(int x, int y, int w, int h) {
        int r = x * 255 / Math.max(1, w - 1);
        int g = y * 255 / Math.max(1, h - 1);
        if (smooth)
            return 0xFF000000 | r << 16 | g << 8 | (r + g) / 2;
        int b = (x / 7 + y / 5) % 2 == 0 ? 40 : 220;
        if (x > w / 2 && y > h / 2)
            b = (x * 31 + y * 17) & 0xFF;
        if (grey)
            return 0xFF000000 | b << 16 | b << 8 | b;
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    static int blockColour(int bx, int by) {
        return 0xFF000000 | (bx * 83 + by * 41 + 7 & 0xFF) << 16 | (bx * 29 + by * 113 + 90 & 0xFF) << 8
                | (bx * 157 + by * 59 + 200 & 0xFF);
    }

    static double psnr(int w, int h, int stripRows, int quality) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        JpegWriter jw = new JpegWriter(bytes, w, h, quality);
        int[] strip = new int[w * stripRows];
        for (int y = 0; y < h; y += stripRows) {
            int rows = Math.min(stripRows, h - y);
            for (int r = 0; r < rows; r++)
                for (int x = 0; x < w; x++)
                    strip[r * w + x] = pixel(x, y + r, w, h);
            jw.write(strip, 0, rows);
        }
        jw.finish();
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes.toByteArray()));
        if (img == null || img.getWidth() != w || img.getHeight() != h) {
            check(false, w + "x" + h + ": decoded " + (img == null ? "null" : img.getWidth() + "x" + img.getHeight()));
            return 0;
        }
        double se = 0;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int a = pixel(x, y, w, h), b = img.getRGB(x, y);
                for (int s = 0; s < 24; s += 8) {
                    int d = ((a >> s) & 0xFF) - ((b >> s) & 0xFF);
                    se += d * d;
                }
            }
        double mse = se / (w * h * 3.0);
        return 10 * Math.log10(255 * 255 / Math.max(mse, 1e-9));
    }

    public static void main(String[] args) throws Exception {
        double p = psnr(1616, 1080, 64, 92);
        System.out.println("  1616x1080 q92 in 64-row strips: PSNR " + Math.round(p * 10) / 10.0 + " dB");
        // a colour change every pixel: 4:2:0 cannot hold it. The JDK's encoder (also 4:2:0) gets 19.9 dB here too
        check(p > 19, "1616x1080 quality 92 PSNR " + p);
        grey = true;
        double pg = psnr(1616, 1080, 64, 92);
        System.out.println("  same pattern in grey (luminance only): PSNR " + Math.round(pg * 10) / 10.0 + " dB");
        check(pg > 32, "grey pattern PSNR " + pg);
        smooth = true;
        double ps = psnr(1616, 1080, 64, 92);
        smooth = false;
        System.out.println("  smooth gradient: PSNR " + Math.round(ps * 10) / 10.0 + " dB");
        check(ps > 48, "smooth gradient PSNR " + ps + " (the JDK's encoder: 51.1)");
        // sizes not a multiple of 8, odd strip heights, tiny images
        // sizes not a multiple of 16, odd strip heights, tiny images (still grey)
        for (int[] c : new int[][] { { 37, 29, 5 }, { 8, 8, 8 }, { 1, 1, 1 }, { 100, 17, 3 }, { 9, 65, 64 } }) {
            double q = psnr(c[0], c[1], c[2], 92);
            check(q > 28, c[0] + "x" + c[1] + " in " + c[2] + "-row strips: PSNR " + q);
        }
        check(psnr(64, 64, 8, 100) > psnr(64, 64, 8, 50), "higher quality, closer to the original");
        grey = false;
        smooth = true;
        check(psnr(37, 29, 5, 92) > 40, "odd size in colour (smooth)");
        smooth = false;
        // the 1/8 preview: one colour per 16x16 block comes back as that colour; partial blocks at the edges are left out
        int tw = 52, th = 37;
        JpegWriter t = new JpegWriter(new ByteArrayOutputStream(), tw, th, 92);
        int[] rows = new int[tw * th];
        for (int y = 0; y < th; y++)
            for (int x = 0; x < tw; x++)
                rows[y * tw + x] = blockColour(x / 16, y / 16);
        t.write(rows, 0, 20);
        t.write(rows, 20 * tw, th - 20);
        t.finish();
        check(t.thumbWidth() == 6 && t.thumbHeight() == 4, "preview size " + t.thumbWidth() + "x" + t.thumbHeight());
        int worst = 0;
        for (int y = 0; y < t.thumbHeight(); y++)
            for (int x = 0; x < t.thumbWidth(); x++) {
                int a = blockColour(x / 2, y / 2), b = t.thumb()[y * t.thumbWidth() + x];
                check((b >>> 24) == 0xFF, "preview pixel opaque");
                for (int s = 0; s < 24; s += 8)
                    worst = Math.max(worst, Math.abs(((a >> s) & 0xFF) - ((b >> s) & 0xFF)));
            }
        check(worst <= 1, "preview pixels are their blocks' colours (worst difference " + worst + ")");
        // a save continued after a stop: the file up to a checkpoint plus a resumed writer's output is the same file
        int rw = 100, rh = 77;
        int[] all = new int[rw * rh];
        for (int y = 0; y < rh; y++)
            for (int x = 0; x < rw; x++)
                all[y * rw + x] = pixel(x, y, rw, rh);
        ByteArrayOutputStream whole = new ByteArrayOutputStream(), parts = new ByteArrayOutputStream();
        JpegWriter w1 = new JpegWriter(whole, rw, rh, 92);
        w1.write(all, 0, rh);
        w1.finish();
        JpegWriter w2 = new JpegWriter(parts, rw, rh, 92);
        w2.write(all, 0, 48);
        check(w2.checkpoint() == 48, "checkpoint reports its rows");
        int cut = parts.size();
        w2.write(all, 48 * rw, 16);  // written after the checkpoint, lost with the stop
        w2.checkpoint();
        ByteArrayOutputStream resumed = new ByteArrayOutputStream();
        resumed.write(parts.toByteArray(), 0, cut);
        JpegWriter w3 = JpegWriter.resume(resumed, rw, rh, 92, 48);
        w3.write(all, 48 * rw, rh - 48);
        w3.finish();
        check(java.util.Arrays.equals(whole.toByteArray(), resumed.toByteArray()), "resumed file equals the whole one");
        check(w1.thumbComplete() && !w3.thumbComplete(), "a resumed writer's preview is marked incomplete");
        try {
            JpegWriter jw = new JpegWriter(new ByteArrayOutputStream(), 16, 16, 90);
            jw.write(new int[16 * 8], 0, 8);
            jw.finish();
            check(false, "finish with missing rows must throw");
        } catch (IllegalStateException expected) {
        }
        System.out.println(failures == 0 ? "JpegWriterTest OK" : failures + " failure(s)");
        if (failures > 0)
            System.exit(1);
    }
}
