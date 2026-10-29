package com.multiexpo;

/**
 * The blend maths, in linear light (PLAN.md, "Blend modes").
 *
 * The composite stores light, not a picture: 16 bits per channel (char, unsigned), 1.0 = ONE = 4096, so there is room
 * for 4 stops over white and Film never clips while shooting. JPEG pixels go to linear light through a 256-entry
 * table, and back to 8-bit sRGB through a 65536-entry table, with the film shoulder (soft roll-off above 0.7) when the
 * stack has a Film layer, plain clipping otherwise.
 *
 * Modes, for layer n (1-based; the first layer is just copied in, whatever its mode):
 *  - FILM: adds the light;
 *  - AVERAGE: C = C * (n-1)/n + S/n, so every layer has an equal share and brightness stays steady;
 *  - LIGHTEN / DARKEN: the brighter / darker pixel, whole, by its linear luminance. Per channel (0.4.x) mixed the
 *    channels of different shots into colours neither had (blue + orange gave magenta), camera test 2026-10-29.
 * No android.* imports: tested by tools/test.sh.
 */
public final class Blend {
    private Blend() {}

    public static final int FILM = 0, AVERAGE = 1, LIGHTEN = 2, DARKEN = 3;
    public static final String[] NAMES = { "Film", "Average", "Lighten", "Darken" };

    /** Linear 1.0 in composite units. */
    public static final int ONE = 4096;
    /** Linear value up to which the film shoulder changes nothing. */
    static final double SHOULDER_START = 0.7;

    /** 8-bit sRGB -> linear, 0..ONE. */
    static final int[] TO_LINEAR = new int[256];
    static {
        for (int c = 0; c < 256; c++) {
            double v = c / 255.0;
            double lin = v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
            TO_LINEAR[c] = (int) Math.round(lin * ONE);
        }
    }

    private static byte[] clipped, shouldered;

    /** Linear composite value -> 8-bit sRGB (as a byte; read with & 0xFF). Built on first use (64 KB each). */
    public static synchronized byte[] output(boolean shoulder) {
        if (shoulder && shouldered == null)
            shouldered = buildOutput(true);
        if (!shoulder && clipped == null)
            clipped = buildOutput(false);
        return shoulder ? shouldered : clipped;
    }

    private static byte[] buildOutput(boolean shoulder) {
        byte[] t = new byte[65536];
        for (int v = 0; v < 65536; v++) {
            double x = v / (double) ONE;
            if (shoulder)
                x = shoulder(x);
            if (x > 1)
                x = 1;
            double s = x <= 0.0031308 ? 12.92 * x : 1.055 * Math.pow(x, 1 / 2.4) - 0.055;
            t[v] = (byte) Math.round(s * 255);
        }
        return t;
    }

    /** The film shoulder: unchanged up to SHOULDER_START, then bends smoothly (same slope at the join) towards 1. */
    static double shoulder(double x) {
        double k = SHOULDER_START;
        if (x <= k)
            return x;
        return k + (1 - k) * (1 - Math.exp(-(x - k) / (1 - k)));
    }

    /**
     * Blends one run of pixels of the new shot into the composite.
     * @param argb the shot's pixels (0xAARRGGBB), count of them
     * @param comp the composite, linear RGB interleaved (3 per pixel), same pixels; updated in place
     * @param n this layer's number, 1-based
     */
    public static void apply(int mode, int n, int[] argb, int count, char[] comp) {
        int[] lin = TO_LINEAR;
        if (n <= 1) {
            for (int i = 0, j = 0; i < count; i++, j += 3) {
                int p = argb[i];
                comp[j] = (char) lin[(p >> 16) & 0xFF];
                comp[j + 1] = (char) lin[(p >> 8) & 0xFF];
                comp[j + 2] = (char) lin[p & 0xFF];
            }
            return;
        }
        switch (mode) {
            case FILM:
                for (int i = 0, j = 0; i < count; i++, j += 3) {
                    int p = argb[i];
                    int r = comp[j] + lin[(p >> 16) & 0xFF];
                    int g = comp[j + 1] + lin[(p >> 8) & 0xFF];
                    int b = comp[j + 2] + lin[p & 0xFF];
                    comp[j] = (char) (r > 65535 ? 65535 : r);
                    comp[j + 1] = (char) (g > 65535 ? 65535 : g);
                    comp[j + 2] = (char) (b > 65535 ? 65535 : b);
                }
                break;
            case AVERAGE: {
                // (C * (n-1) + S) / n, the division as a multiplication by 2^32/n (no hardware divide assumed)
                long inv = ((1L << 32) + n - 1) / n;
                int keep = n - 1;
                for (int i = 0, j = 0; i < count; i++, j += 3) {
                    int p = argb[i];
                    comp[j] = (char) ((((long) comp[j] * keep + lin[(p >> 16) & 0xFF]) * inv) >>> 32);
                    comp[j + 1] = (char) ((((long) comp[j + 1] * keep + lin[(p >> 8) & 0xFF]) * inv) >>> 32);
                    comp[j + 2] = (char) ((((long) comp[j + 2] * keep + lin[p & 0xFF]) * inv) >>> 32);
                }
                break;
            }
            case LIGHTEN:
            case DARKEN: {
                boolean lighten = mode == LIGHTEN;
                for (int i = 0, j = 0; i < count; i++, j += 3) {
                    int p = argb[i];
                    int r = lin[(p >> 16) & 0xFF], g = lin[(p >> 8) & 0xFF], b = lin[p & 0xFF];
                    // Rec. 709 luminance weights in 1/256: 0.2126, 0.7152, 0.0722
                    int ys = 54 * r + 183 * g + 19 * b;
                    int yc = 54 * comp[j] + 183 * comp[j + 1] + 19 * comp[j + 2];
                    if (lighten ? ys > yc : ys < yc) {
                        comp[j] = (char) r;
                        comp[j + 1] = (char) g;
                        comp[j + 2] = (char) b;
                    }
                }
                break;
            }
            default:
                throw new IllegalArgumentException("blend mode " + mode);
        }
    }

    /** Composite -> opaque 0xAARRGGBB pixels through an output() table. */
    public static void toArgb(char[] comp, int count, byte[] out8, int[] argb) {
        for (int i = 0, j = 0; i < count; i++, j += 3)
            argb[i] = 0xFF000000 | (out8[comp[j]] & 0xFF) << 16 | (out8[comp[j + 1]] & 0xFF) << 8
                    | (out8[comp[j + 2]] & 0xFF);
    }

    /**
     * Halves a composite in both directions (2x2 average in linear light), e.g. the 1616x1080 working composite to
     * the 808x540 ghost composite. src rows are w wide; dst gets (w/2) x (rows/2).
     */
    public static void half(char[] src, int w, int rows, char[] dst, int dstOff) {
        int hw = w / 2;
        for (int y = 0; y + 1 < rows; y += 2) {
            int a = y * w * 3, b = a + w * 3, d = dstOff + (y / 2) * hw * 3;
            for (int x = 0; x < hw; x++, a += 6, b += 6, d += 3)
                for (int c = 0; c < 3; c++)
                    dst[d + c] = (char) ((src[a + c] + src[a + 3 + c] + src[b + c] + src[b + 3 + c] + 2) >> 2);
        }
    }
}
