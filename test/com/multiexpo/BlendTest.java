package com.multiexpo;

/** Plain-Java checks for Blend (run by tools/test.sh). */
public class BlendTest {
    private static int failures;

    static void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }

    static int grey(int v) {
        return 0xFF000000 | v << 16 | v << 8 | v;
    }

    /** Stacks flat greys with one mode; returns the composite's red value. */
    static int stack(int mode, int... greys) {
        char[] comp = new char[3];
        int[] px = new int[1];
        for (int n = 1; n <= greys.length; n++) {
            px[0] = grey(greys[n - 1]);
            Blend.apply(mode, n, px, 1, comp);
        }
        return comp[0];
    }

    static int out(int linear, boolean shoulder) {
        return Blend.output(shoulder)[linear] & 0xFF;
    }

    public static void main(String[] args) {
        int[] lin = Blend.TO_LINEAR;
        check(lin[0] == 0 && lin[255] == Blend.ONE, "linear ends 0 and ONE");
        check(Math.abs(lin[188] - 0.5 * Blend.ONE) < 20, "sRGB 188 is about half the light: " + lin[188]);
        for (int c = 0; c < 256; c++)
            check(out(lin[c], false) == c, "round trip of " + c);

        // Film adds light: two mid greys of half the light each make white
        check(stack(Blend.FILM, 188, 188) == lin[188] * 2, "film adds");
        check(stack(Blend.FILM, 255, 255, 255, 255, 255) == 5 * Blend.ONE, "film keeps headroom over white");
        check(stack(Blend.FILM, new int[17]) == 0, "film of blacks stays black");
        int[] many = new int[20];
        java.util.Arrays.fill(many, 255);
        check(stack(Blend.FILM, many) == 65535, "film saturates at 16x, no wrap-around");

        // Average: equal shares, steady brightness
        check(Math.abs(stack(Blend.AVERAGE, 255, 0) - Blend.ONE / 2) <= 1, "average of white and black");
        check(Math.abs(stack(Blend.AVERAGE, 255, 0, 0, 0) - Blend.ONE / 4) <= 2, "average of 4: white gets 1/4");
        int[] same = new int[50];
        java.util.Arrays.fill(same, 120);
        check(Math.abs(stack(Blend.AVERAGE, same) - lin[120]) <= 2, "50 equal layers keep their brightness: "
                + stack(Blend.AVERAGE, same) + " vs " + lin[120]);
        // huge layer numbers must not overflow
        char[] comp = { 65535, 65535, 65535 };
        Blend.apply(Blend.AVERAGE, 40000, new int[] { grey(255) }, 1, comp);
        check(comp[0] > 65000, "average at layer 40000 does not overflow: " + (int) comp[0]);

        // Lighten / Darken take whole pixels by luminance: never a colour that was in neither shot
        char[] c2 = new char[3];
        Blend.apply(Blend.LIGHTEN, 1, new int[] { 0xFFFF0000 }, 1, c2);   // red, luminance 0.21
        Blend.apply(Blend.LIGHTEN, 2, new int[] { 0xFF0000FF }, 1, c2);   // blue, 0.07: darker, not taken
        check(c2[0] == Blend.ONE && c2[1] == 0 && c2[2] == 0, "lighten keeps the whole brighter pixel (red), no magenta");
        Blend.apply(Blend.LIGHTEN, 3, new int[] { 0xFF00FF00 }, 1, c2);   // green, 0.72: brighter, taken whole
        check(c2[0] == 0 && c2[1] == Blend.ONE && c2[2] == 0, "lighten takes the brighter pixel whole (green)");
        Blend.apply(Blend.DARKEN, 4, new int[] { 0xFF2060E0 }, 1, c2);    // a blue darker than green: taken whole
        check(c2[0] == lin[0x20] && c2[1] == lin[0x60] && c2[2] == lin[0xE0], "darken takes the darker pixel whole");
        Blend.apply(Blend.DARKEN, 5, new int[] { 0xFFFFA040 }, 1, c2);    // orange, brighter: kept out
        check(c2[0] == lin[0x20] && c2[1] == lin[0x60] && c2[2] == lin[0xE0], "darken keeps the darker pixel");
        check(stack(Blend.DARKEN, 200, 50, 120) == lin[50], "darken keeps the darkest");
        check(stack(Blend.LIGHTEN, 50, 200, 120) == lin[200], "lighten keeps the brightest");

        // the first layer is copied whatever the mode
        check(stack(Blend.DARKEN, 200) == lin[200] && stack(Blend.AVERAGE, 200) == lin[200], "first layer copied");

        // Shoulder: unchanged up to 0.7, monotonic, never reaches white too early, smooth at the join
        int k = (int) (Blend.SHOULDER_START * Blend.ONE);
        check(out(k - 50, true) == out(k - 50, false), "shoulder leaves values below 0.7 alone");
        check(out(Blend.ONE, true) < 255, "white of one layer is not clipped: " + out(Blend.ONE, true));
        check(out(2 * Blend.ONE, true) > out(Blend.ONE, true), "two whites brighter than one");
        check(out(65535, true) == 255, "16x reaches white");
        boolean mono = true;
        for (int v = 1; v < 65536; v++)
            mono &= out(v, true) >= out(v - 1, true);
        check(mono, "shoulder output is monotonic");
        double d1 = Blend.shoulder(0.7001) - Blend.shoulder(0.7), d0 = 0.0001;
        check(Math.abs(d1 / d0 - 1) < 0.01, "shoulder slope 1 at the join");
        check(out(Blend.ONE + 1, false) == 255, "without shoulder, over white clips");

        // Film exposure hint: -1 EV for 2 layers, -2 for 4, in thirds between
        check(Blend.filmHint(0).equals(""), "no hint for the first layer");
        check(Blend.filmHint(1).equals("-1 EV"), "2 layers: " + Blend.filmHint(1));
        check(Blend.filmHint(2).equals("-1.7 EV"), "3 layers: " + Blend.filmHint(2));
        check(Blend.filmHint(3).equals("-2 EV"), "4 layers: " + Blend.filmHint(3));
        check(Blend.filmHint(7).equals("-3 EV"), "8 layers: " + Blend.filmHint(7));

        // toArgb
        int[] argb = new int[1];
        Blend.toArgb(new char[] { (char) Blend.ONE, 0, (char) lin[128] }, 1, Blend.output(false), argb);
        check(argb[0] == 0xFFFF0080, "toArgb: " + Integer.toHexString(argb[0]));

        // speed on this machine for one 1616x64 strip, for reference (the camera is far slower)
        int n = 1616 * 64;
        int[] strip = new int[n];
        for (int i = 0; i < n; i++)
            strip[i] = grey(i & 0xFF);
        char[] cs = new char[n * 3];
        long t0 = System.nanoTime();
        for (int rep = 0; rep < 17; rep++)
            Blend.apply(Blend.AVERAGE, 3, strip, n, cs);
        System.out.println("  1616x1080 average blend: " + (System.nanoTime() - t0) / 1000000 + " ms here");

        System.out.println(failures == 0 ? "BlendTest OK" : failures + " failure(s)");
        if (failures > 0)
            System.exit(1);
    }
}
