package com.multiexpo;

/** Plain-Java checks for ThumbMaker (run by tools/test.sh). */
public class ThumbMakerTest {
    private static int failures;

    static void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) {
        // 16x8 image, factor 8 -> 2x1; left half red 200, right half alternating 0 / 100 (mean 50)
        int w = 16, h = 8;
        int[] img = new int[w * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                img[y * w + x] = 0xFF000000 | (x < 8 ? 200 << 16 : ((x + y) % 2 == 0 ? 0 : 100) << 8);
        ThumbMaker t = new ThumbMaker(w, h, 8);
        t.add(img, 3);  // in uneven strips
        int[] rest = new int[w * 5];
        System.arraycopy(img, w * 3, rest, 0, rest.length);
        t.add(rest, 5);
        check(t.width() == 2 && t.height() == 1, "size " + t.width() + "x" + t.height());
        check(t.pixels()[0] == 0xFFC80000, "left block red 200: " + Integer.toHexString(t.pixels()[0]));
        check(t.pixels()[1] == 0xFF003200, "right block green mean 50: " + Integer.toHexString(t.pixels()[1]));

        // 6000x4000 / 8 = 750x500
        ThumbMaker big = new ThumbMaker(6000, 4000, 8);
        check(big.width() == 750 && big.height() == 500, "24 MP -> 750x500");
        System.out.println(failures == 0 ? "ThumbMakerTest OK" : failures + " failure(s)");
        if (failures > 0)
            System.exit(1);
    }
}
