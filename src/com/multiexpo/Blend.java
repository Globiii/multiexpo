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
 *  - LIGHTEN / DARKEN: the brighter / darker pixel, whole, by its linear luminance, with a soft transition: a pixel
 *    a stop or more brighter (darker) wins (94 % at 1 stop, over 99 % at 2), equally bright ones are mixed half and
 *    half. Per channel (0.4.x) mixed the channels of different shots into colours neither had (blue + orange gave
 *    magenta); a hard whole-pixel choice (0.4.4-0.6.2) flipped between the shots along a hard edge wherever both were
 *    about as bright (a "dome" in the sky of the chooser's example). The result is always a mix of the two pixels.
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

    /** log2 of a luminance (0..65535, ONE = 4096) in 1/64 stop. */
    private static final short[] LOG2 = new short[65536];
    /** Weight (0..256) of the new pixel by how many 1/64 stops it wins by, index d + SOFT_RANGE. */
    private static final int SOFT_RANGE = 8 * 64;
    private static final int[] SOFT = new int[2 * SOFT_RANGE + 1];
    /** Width of the soft transition in stops: 1/(1 + 2^(-4 d / width)). */
    static final double SOFT_STOPS = 1.0;
    static {
        for (int v = 0; v < 65536; v++)
            LOG2[v] = (short) Math.round(64 * Math.log(Math.max(v, 0.5)) / Math.log(2));
        for (int d = -SOFT_RANGE; d <= SOFT_RANGE; d++)
            SOFT[d + SOFT_RANGE] = (int) Math.round(256 / (1 + Math.pow(2, -4 * (d / 64.0) / SOFT_STOPS)));
    }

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
        apply(mode, n, argb, count, comp, null);
    }

    /**
     * @param weights null, or for Lighten/Darken receives each pixel's weight of the new shot (0..256): the debug mask
     *                of the desktop harness (tools/blend.sh). Other modes leave it alone.
     */
    public static void apply(int mode, int n, int[] argb, int count, char[] comp, int[] weights) {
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
                // C + (S - C) / n, the division as a multiplication by 65536/n rounded up: all in 32 bits (the camera's
                // CPU is 32-bit; three 64-bit multiplications per pixel were the slow part). S - C is -65535..4096, so
                // even at n = 2 (x 32768) the product fits.
                // shortcut: the weight is off by up to n/65536 (0.1 % at 64 layers), go back to 2^32/n in a long
                // if stacks ever get into the hundreds
                int inv = (65536 + n - 1) / n;
                for (int i = 0, j = 0; i < count; i++, j += 3) {
                    int p = argb[i];
                    int cr = comp[j], cg = comp[j + 1], cb = comp[j + 2];
                    comp[j] = (char) (cr + (((lin[(p >> 16) & 0xFF] - cr) * inv) >> 16));
                    comp[j + 1] = (char) (cg + (((lin[(p >> 8) & 0xFF] - cg) * inv) >> 16));
                    comp[j + 2] = (char) (cb + (((lin[p & 0xFF] - cb) * inv) >> 16));
                }
                break;
            }
            case LIGHTEN:
            case DARKEN: {
                int sign = mode == LIGHTEN ? 1 : -1;
                short[] log2 = LOG2;
                int[] soft = SOFT;
                for (int i = 0, j = 0; i < count; i++, j += 3) {
                    int p = argb[i];
                    int r = lin[(p >> 16) & 0xFF], g = lin[(p >> 8) & 0xFF], b = lin[p & 0xFF];
                    int cr = comp[j], cg = comp[j + 1], cb = comp[j + 2];
                    // Rec. 709 luminance (weights in 1/256: 0.2126, 0.7152, 0.0722), compared in stops
                    int ys = (54 * r + 183 * g + 19 * b) >> 8;
                    int yc = (54 * cr + 183 * cg + 19 * cb) >> 8;
                    int d = sign * (log2[ys] - log2[yc]);
                    int w = soft[d < -SOFT_RANGE ? 0 : d > SOFT_RANGE ? 2 * SOFT_RANGE : d + SOFT_RANGE];
                    if (weights != null)
                        weights[i] = w;
                    comp[j] = (char) (cr + (((r - cr) * w) >> 8));
                    comp[j + 1] = (char) (cg + (((g - cg) * w) >> 8));
                    comp[j + 2] = (char) (cb + (((b - cb) * w) >> 8));
                }
                break;
            }
            default:
                throw new IllegalArgumentException("blend mode " + mode);
        }
    }

    /**
     * Exposure compensation for each Film layer of a stack planned with n layers, in 1/3 EV (the camera's step):
     * -log2(n) stops, so n equal layers add up to one normal exposure: -3 for 2, -5 for 3, -6 for 4; 0 for n < 2.
     */
    public static int filmThirds(int n) {
        return n < 2 ? 0 : -(int) Math.round(3 * Math.log(n) / Math.log(2));
    }

    /**
     * The Film exposure for each of layersBefore + 1 layers as text (PLAN.md: about -1 stop for 2 layers, -2 for 4, the
     * film shooters' rule): each of n equal layers gets 1/n of the light, -log2(n) stops, in 1/3 stops as the camera
     * shows them. @param layersBefore one less than the planned layers; "" for one layer
     */
    public static String filmHint(int layersBefore) {
        int n = layersBefore + 1;
        if (n < 2)
            return "";
        int thirds = (int) Math.round(3 * Math.log(n) / Math.log(2));
        int whole = thirds / 3, rest = thirds % 3;
        return "-" + whole + (rest == 0 ? "" : rest == 1 ? ".3" : ".7") + " EV";
    }

    /** How many of these output pixels are pure white: with the film shoulder, only where the layers added up far past white. */
    public static int countWhite(int[] argb, int count) {
        int n = 0;
        for (int i = 0; i < count; i++)
            if (argb[i] == 0xFFFFFFFF)
                n++;
        return n;
    }

    /** Composite -> opaque 0xAARRGGBB pixels through an output() table. */
    public static void toArgb(char[] comp, int count, byte[] out8, int[] argb) {
        for (int i = 0, j = 0; i < count; i++, j += 3)
            argb[i] = 0xFF000000 | (out8[comp[j]] & 0xFF) << 16 | (out8[comp[j + 1]] & 0xFF) << 8
                    | (out8[comp[j + 2]] & 0xFF);
    }
}
