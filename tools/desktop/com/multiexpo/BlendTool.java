package com.multiexpo;

import java.awt.image.BufferedImage;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * Desktop test harness (LIGHTEN-DARKEN.md, "Desktop test harness"): runs the app's own blend code on two or more JPEGs
 * and writes the result and, for Lighten and Darken, the debug mask of every layer after the first.
 *
 * It does what the app's save does (Stacker.runSave, "at save"): strips of STRIP rows, each layer's strip blended in
 * turn with Blend.apply, the composite turned into 8-bit sRGB with Blend.output and written by JpegWriter with the
 * first shot's EXIF. The blend, output and encoder classes are the app's own sources (tools/pure-sources.txt), compiled
 * for the PC; only the JPEG decoding differs (the JDK's decoder instead of Android's).
 *
 *   tools/blend.sh MODE OUT_DIR a.jpg b.jpg [c.jpg ...] [options] [param=value ...]
 *
 * MODE: film, average, lighten, darken. Options:
 *   --method old|new   old: Lighten/Darken as in app 0.6.3 (soft per pixel); new: the soft luminance mask (step 2+)
 *   --scale N          shrink the inputs N times first (box average) for quick runs; 1 = full size
 *   --png              also write result.png (lossless, for comparing at 100 %)
 *   param=value        a MaskConfig parameter by name or spec symbol: t=0.5, r=3, r_g=4, eps=0.01, T1=0.8, ...
 */
public final class BlendTool {
    private static final int STRIP = 32;           // as Stacker
    private static final int JPEG_QUALITY = 92;    // as Stacker

    public static void main(String[] args) throws Exception {
        if (args.length < 4) {
            usage();
            return;
        }
        int mode = modeOf(args[0]);
        File outDir = new File(args[1]);
        List<File> inputs = new ArrayList<File>();
        MaskConfig cfg = new MaskConfig();
        String method = "old";
        int scale = 1;
        boolean png = false;
        for (int i = 2; i < args.length; i++) {
            String a = args[i];
            if (a.equals("--method"))
                method = args[++i];
            else if (a.equals("--scale"))
                scale = Integer.parseInt(args[++i]);
            else if (a.equals("--png"))
                png = true;
            else if (a.contains("="))
                cfg.set(a.substring(0, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
            else
                inputs.add(new File(a));
        }
        if (inputs.size() < 2) {
            System.err.println("Give at least two JPEGs.");
            usage();
            System.exit(2);
        }
        for (File f : inputs)
            if (!f.isFile()) {
                System.err.println("No such file: " + f.getAbsolutePath());
                System.exit(2);
            }
        if (!method.equals("old") && !method.equals("new"))
            throw new IllegalArgumentException("--method old or new");
        boolean masked = mode == Blend.LIGHTEN || mode == Blend.DARKEN;
        if (masked && method.equals("new"))
            throw new UnsupportedOperationException("--method new: the soft luminance mask comes in step 2");
        outDir.mkdirs();

        long t0 = System.currentTimeMillis();
        int n = inputs.size();
        int[][] px = new int[n][];
        int w = 0, h = 0;
        for (int i = 0; i < n; i++) {
            BufferedImage img = ImageIO.read(inputs.get(i));
            if (img == null)
                throw new IllegalArgumentException("not an image: " + inputs.get(i));
            int iw = img.getWidth() / scale, ih = img.getHeight() / scale;
            if (i == 0) {
                w = iw;
                h = ih;
            } else if (iw != w || ih != h) {
                throw new IllegalArgumentException(inputs.get(i) + " is " + iw + "x" + ih + ", the first " + w + "x" + h);
            }
            px[i] = shrink(img, scale);
            System.out.println("layer " + (i + 1) + ": " + inputs.get(i).getName() + " " + w + "x" + h);
        }
        long tRead = System.currentTimeMillis() - t0;
        System.out.println(Blend.NAMES[mode] + ", " + n + " layers, method " + (masked ? method : "-")
                + (masked && method.equals("new") ? ", " + cfg : ""));

        // the app's save: strip by strip, every layer's strip in turn
        int[][] masks = new int[n][];
        if (masked)
            for (int i = 1; i < n; i++)
                masks[i] = new int[w * h];
        char[] comp = new char[w * STRIP * 3];
        int[] strip = new int[w * STRIP];
        int[] weights = new int[w * STRIP];
        int[] result = new int[w * h];
        byte[] out8 = Blend.output(Stack_shoulder(mode, n));
        long t1 = System.currentTimeMillis();
        for (int y = 0; y < h; y += STRIP) {
            int rows = Math.min(STRIP, h - y);
            for (int i = 0; i < n; i++) {
                System.arraycopy(px[i], y * w, strip, 0, w * rows);
                Blend.apply(mode, i + 1, strip, w * rows, comp, masks[i] != null ? weights : null);
                if (masks[i] != null)
                    System.arraycopy(weights, 0, masks[i], y * w, w * rows);
            }
            Blend.toArgb(comp, w * rows, out8, strip);
            System.arraycopy(strip, 0, result, y * w, w * rows);
        }
        long tBlend = System.currentTimeMillis() - t1;

        // result.jpg exactly as the app writes it (JpegWriter, quality 92, the first shot's EXIF)
        byte[] exif = null;
        RandomAccessFile first = new RandomAccessFile(inputs.get(0), "r");
        try {
            exif = Exif.app1(first);
        } finally {
            first.close();
        }
        File jpg = new File(outDir, "result.jpg");
        OutputStream out = new BufferedOutputStream(new FileOutputStream(jpg), 1 << 16);
        try {
            JpegWriter jw = new JpegWriter(out, w, h, JPEG_QUALITY, scale == 1 ? exif : null);
            for (int y = 0; y < h; y += STRIP) {
                int rows = Math.min(STRIP, h - y);
                jw.write(result, y * w, rows);
            }
            jw.finish();
        } finally {
            out.close();
        }
        System.out.println("wrote " + jpg);
        if (png)
            writeRgb(result, w, h, new File(outDir, "result.png"));
        for (int i = 1; i < n; i++)
            if (masks[i] != null)
                writeMask(masks[i], w, h, new File(outDir, "mask_L" + (i + 1) + ".png"));
        System.out.println("read " + tRead + " ms, blend " + tBlend + " ms (PC; the camera is far slower)");
    }

    /** As Stack.shoulder: the film shoulder only if a Film layer after the first is in the stack (all layers here). */
    private static boolean Stack_shoulder(int mode, int n) {
        return mode == Blend.FILM && n > 1;
    }

    private static int modeOf(String s) {
        for (int m = 0; m < Blend.NAMES.length; m++)
            if (Blend.NAMES[m].equalsIgnoreCase(s))
                return m;
        throw new IllegalArgumentException("mode: film, average, lighten or darken, not " + s);
    }

    /** The image's pixels (0xAARRGGBB), each output pixel the mean of scale x scale input pixels. */
    private static int[] shrink(BufferedImage img, int scale) {
        int w = img.getWidth() / scale, h = img.getHeight() / scale;
        int[] row = new int[img.getWidth() * scale];
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            img.getRGB(0, y * scale, img.getWidth(), scale, row, 0, img.getWidth());
            for (int x = 0; x < w; x++) {
                int r = 0, g = 0, b = 0;
                for (int dy = 0; dy < scale; dy++)
                    for (int dx = 0; dx < scale; dx++) {
                        int p = row[dy * img.getWidth() + x * scale + dx];
                        r += (p >> 16) & 0xFF;
                        g += (p >> 8) & 0xFF;
                        b += p & 0xFF;
                    }
                int q = scale * scale, half = q / 2;
                out[y * w + x] = 0xFF000000 | (r + half) / q << 16 | (g + half) / q << 8 | (b + half) / q;
            }
        }
        return out;
    }

    private static void writeRgb(int[] px, int w, int h, File f) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, w, h, px, 0, w);
        ImageIO.write(img, "png", f);
        System.out.println("wrote " + f);
    }

    /** A weight mask (0..256) as grayscale: white = the new shot, black = the composite so far. */
    private static void writeMask(int[] m, int w, int h, File f) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        byte[] data = ((java.awt.image.DataBufferByte) img.getRaster().getDataBuffer()).getData();
        for (int i = 0; i < m.length; i++)
            data[i] = (byte) Math.min(255, m[i] * 255 / 256 + (m[i] == 256 ? 1 : 0));
        ImageIO.write(img, "png", f);
        System.out.println("wrote " + f);
    }

    private static void usage() {
        System.out.println("usage: tools/blend.sh film|average|lighten|darken OUT_DIR a.jpg b.jpg [c.jpg ...]\n"
                + "       [--method old|new] [--scale N] [--png] [param=value ...]\n"
                + "params: " + new MaskConfig());
    }
}
