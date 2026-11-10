package com.multiexpo;

/** Plain-Java checks for GhostDither (run by tools/test.sh). */
public class GhostDitherTest {
    private static int failures;

    static void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }

    /** Mean of a channel (shift 0 = R, 8 = G, 16 = B in the 0xAABBGGRR output) over a flat 32x32 grey. */
    static double mean(int grey, int alphaLevel, int shift) {
        int n = 32 * 32;
        int[] in = new int[n], out = new int[n];
        for (int i = 0; i < n; i++)
            in[i] = 0xFF000000 | grey << 16 | grey << 8 | grey;
        GhostDither.render(in, 32, 32, alphaLevel, out);
        double sum = 0;
        for (int p : out)
            sum += (p >>> shift) & 0xFF;
        return sum / n;
    }

    public static void main(String[] args) {
        check(GhostDither.alphaLevel(25) == 4 && GhostDither.alphaLevel(50) == 8 && GhostDither.alphaLevel(75) == 11,
                "alpha levels 25/50/75 %");
        check(GhostDither.alphaLevel(100) == 15 && GhostDither.alphaLevel(0) == 0, "alpha levels 0/100 %");

        int[] in = new int[64 * 64], out = new int[in.length];
        for (int i = 0; i < in.length; i++)
            in[i] = 0xFF000000 | (i * 7 & 0xFF) << 16 | (i * 13 & 0xFF) << 8 | (i * 29 & 0xFF);
        GhostDither.render(in, 64, 64, 8, out);
        boolean levels = true, alpha = true;
        for (int p : out) {
            alpha &= (p >>> 24) == 8 * 17;
            for (int s = 0; s < 24; s += 8)
                levels &= ((p >>> s) & 0xFF) % 17 == 0;
        }
        check(levels, "all channels on the 16 levels");
        check(alpha, "alpha 8/15 everywhere");

        // dithering keeps the average, not the nearest level, at any opacity (straight colour)
        for (int grey : new int[] { 0, 40, 100, 128, 200, 255 })
            for (int a : new int[] { 4, 8, 15 }) {
                double m = mean(grey, a, 8);
                check(Math.abs(m - grey) <= 4, "mean of grey " + grey + " at alpha " + a + " = " + m);
            }

        // changing the opacity afterwards gives exactly what rendering at that opacity would
        int[] other = new int[in.length];
        GhostDither.render(in, 64, 64, 4, other);
        GhostDither.setAlpha(out, out.length, 4);
        check(java.util.Arrays.equals(out, other), "setAlpha equals a fresh render at that alpha");

        // byte order: red input lands in the lowest byte
        int[] red = { 0xFFFF0000 }, o = new int[1];
        GhostDither.render(red, 1, 1, 15, o);
        check(o[0] == 0xFF0000FF, "red in the low byte: " + Integer.toHexString(o[0]));

        System.out.println(failures == 0 ? "GhostDitherTest OK" : failures + " failure(s)");
        if (failures > 0)
            System.exit(1);
    }
}
