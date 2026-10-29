package com.multiexpo;

/**
 * Shrinks an image by a whole factor while it streams past in strips (each output pixel the mean of factor x factor
 * input pixels), so a save can write a small preview (MEXnnnnn.THM) for the in-app viewer without ever holding the
 * full image. Averages the 8-bit sRGB values: plenty for a preview.
 * No android.* imports: tested by tools/test.sh.
 */
public final class ThumbMaker {
    private final int width, factor, tw, th;
    private final int[] out;
    private final int[] sumR, sumG, sumB, count;
    private int y, outRow;

    public ThumbMaker(int width, int height, int factor) {
        this.width = width;
        this.factor = factor;
        tw = Math.max(1, width / factor);
        th = Math.max(1, height / factor);
        out = new int[tw * th];
        sumR = new int[tw];
        sumG = new int[tw];
        sumB = new int[tw];
        count = new int[tw];
    }

    public int width() {
        return tw;
    }

    public int height() {
        return th;
    }

    /** Adds the next rows (0xAARRGGBB, width each). Columns and rows past the last full block are dropped. */
    public void add(int[] argb, int rows) {
        for (int r = 0; r < rows; r++, y++) {
            if (outRow >= th)
                return;
            // block by block: no division per pixel (0.6.0 added ~10 s to a 24 MP save with one)
            for (int t = 0, x = r * width; t < tw; t++) {
                int sr = 0, sg = 0, sb = 0;
                for (int k = 0; k < factor; k++, x++) {
                    int p = argb[x];
                    sr += (p >> 16) & 0xFF;
                    sg += (p >> 8) & 0xFF;
                    sb += p & 0xFF;
                }
                sumR[t] += sr;
                sumG[t] += sg;
                sumB[t] += sb;
                count[t] += factor;
            }
            if ((y + 1) % factor == 0) {
                for (int t = 0; t < tw; t++) {
                    int n = count[t], h = n / 2;
                    out[outRow * tw + t] = 0xFF000000 | (sumR[t] + h) / n << 16 | (sumG[t] + h) / n << 8
                            | (sumB[t] + h) / n;
                    sumR[t] = sumG[t] = sumB[t] = count[t] = 0;
                }
                outRow++;
            }
        }
    }

    /** The preview, tw x th (0xAARRGGBB); complete once all rows were added. */
    public int[] pixels() {
        return out;
    }
}
