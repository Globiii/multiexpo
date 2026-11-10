package com.multiexpo;

/**
 * Prepares the ghost for the camera's 16-bit (RGBA4444) frame buffer, which the shooting screen must keep (32-bit
 * there blanked live view and rebooted the camera, 0.3.0). Drawn at partial opacity, a photo lands on 16 levels per
 * channel and bands. So the ghost is built here already in that format: alpha on one 4-bit level, every colour
 * channel on one of the 16 levels (multiples of 17, which survive the conversion to 4 bits exactly), with
 * Floyd-Steinberg error diffusion spreading the in-between values. The result is written raw and drawn 1:1, so
 * nothing changes it on the way.
 *
 * Colours are straight, not premultiplied by alpha: the camera's display hardware applies alpha itself. Camera test
 * 0.3.3 compared ordered/diffused premultiplied, straight and Android's plain drawing; straight looked best
 * (premultiplied leaves only 5 colour levels at 25 % and 9 at 50 %).
 * No android.* imports: tested by tools/test.sh.
 */
public final class GhostDither {
    private GhostDither() {}

    /** The 4-bit alpha level (0..15) closest to an opacity in percent. */
    public static int alphaLevel(int percent) {
        return Math.max(0, Math.min(15, Math.round(percent * 15 / 100f)));
    }

    /**
     * @param argb opaque source pixels (Android's getPixels order, 0xAARRGGBB), w x h; may be the same array as out
     * @param alphaLevel 0..15, from alphaLevel()
     * @param out pixels in Android's ARGB_8888 memory order (bytes R, G, B, A, so the int read little-endian is
     *            0xAABBGGRR), for Bitmap.copyPixelsFromBuffer
     */
    public static void render(int[] argb, int w, int h, int alphaLevel, int[] out) {
        // q[v]: nearest of the 16 levels (level * 17) for v in 0..255; no divisions in the pixel loop
        int[] q = new int[256];
        for (int v = 0; v < 256; v++)
            q[v] = (v * 15 + 127) / 255 * 17;
        // errors in 1/16 units, one slot of padding on each side; [channel][x + 1]
        int[][] cur = new int[3][w + 2], next = new int[3][w + 2];
        int alphaBits = alphaLevel * 17 << 24;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int p = argb[row + x];
                int o = alphaBits;
                for (int ch = 0; ch < 3; ch++) {
                    int c = (p >> (16 - 8 * ch)) & 0xFF;  // R, G, B
                    int[] ec = cur[ch], en = next[ch];
                    int want = (c << 4) + ec[x + 1];
                    int v = want >> 4;
                    int qv = q[v < 0 ? 0 : v > 255 ? 255 : v];
                    int e = want - (qv << 4);
                    ec[x + 2] += (e * 7) >> 4;
                    en[x] += (e * 3) >> 4;
                    en[x + 1] += (e * 5) >> 4;
                    en[x + 2] += e >> 4;
                    o |= qv << (8 * ch);  // R low byte, then G, then B
                }
                out[row + x] = o;
            }
            int[][] t = cur;
            cur = next;
            next = t;
            for (int ch = 0; ch < 3; ch++)
                java.util.Arrays.fill(next[ch], 0);
        }
    }

    /**
     * Another opacity for pixels render() made: only the alpha byte changes, because the colours are straight (not
     * premultiplied). A few ms instead of scaling and dithering again (0.7 s on the camera).
     */
    public static void setAlpha(int[] px, int count, int alphaLevel) {
        int alphaBits = alphaLevel * 17 << 24;
        for (int i = 0; i < count; i++)
            px[i] = (px[i] & 0x00FFFFFF) | alphaBits;
    }
}
