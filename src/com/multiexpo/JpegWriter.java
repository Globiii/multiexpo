package com.multiexpo;

import java.io.IOException;
import java.io.OutputStream;

/**
 * A baseline JPEG encoder that takes the image a few rows at a time, so no full-size bitmap ever exists. The app's
 * heap is 24 MB (0.4.0 log); Bitmap.compress needs the whole image as one Bitmap (7 MB at 1616x1080 already failed).
 *
 * Plain baseline JPEG: YCbCr 4:2:0 (colour at half resolution, as the camera's own JPEGs; half the work of 4:4:4,
 * which made a 24 MP save take minutes, 0.5.0), the standard tables of the JPEG specification (Annex K) scaled for the
 * quality as libjpeg does, AAN floating-point forward DCT. Each pixel is converted to YCbCr once, as its row arrives.
 * On the way it collects a 1/8 preview (thumb()) from the blocks' means, which the DCT gives for free.
 * Every row of MCUs ends with a restart marker (the stream is byte-aligned there and the DC predictions start again),
 * so a file can be continued from any such row by a new writer: checkpoint() and resume().
 * No android.* imports: tested by tools/test.sh against the JDK's JPEG decoder.
 */
public final class JpegWriter {
    private static final int[] ZIGZAG = {
            0, 1, 8, 16, 9, 2, 3, 10, 17, 24, 32, 25, 18, 11, 4, 5, 12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13, 6, 7,
            14, 21, 28, 35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51, 58, 59, 52, 45, 38, 31, 39,
            46, 53, 60, 61, 54, 47, 55, 62, 63 };
    private static final int[] LUMA_Q = {
            16, 11, 10, 16, 24, 40, 51, 61, 12, 12, 14, 19, 26, 58, 60, 55, 14, 13, 16, 24, 40, 57, 69, 56,
            14, 17, 22, 29, 51, 87, 80, 62, 18, 22, 37, 56, 68, 109, 103, 77, 24, 35, 55, 64, 81, 104, 113, 92,
            49, 64, 78, 87, 103, 121, 120, 101, 72, 92, 95, 98, 112, 100, 103, 99 };
    private static final int[] CHROMA_Q = {
            17, 18, 24, 47, 99, 99, 99, 99, 18, 21, 26, 66, 99, 99, 99, 99, 24, 26, 56, 99, 99, 99, 99, 99,
            47, 66, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99,
            99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99 };
    // Annex K.3 Huffman tables: code counts per length 1..16, then the values
    private static final int[] DC_LUMA_BITS = { 0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0 };
    private static final int[] DC_LUMA_VAL = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11 };
    private static final int[] DC_CHROMA_BITS = { 0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0 };
    private static final int[] DC_CHROMA_VAL = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11 };
    private static final int[] AC_LUMA_BITS = { 0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7d };
    private static final int[] AC_LUMA_VAL = {
            0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12, 0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07,
            0x22, 0x71, 0x14, 0x32, 0x81, 0x91, 0xa1, 0x08, 0x23, 0x42, 0xb1, 0xc1, 0x15, 0x52, 0xd1, 0xf0,
            0x24, 0x33, 0x62, 0x72, 0x82, 0x09, 0x0a, 0x16, 0x17, 0x18, 0x19, 0x1a, 0x25, 0x26, 0x27, 0x28,
            0x29, 0x2a, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49,
            0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69,
            0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7a, 0x83, 0x84, 0x85, 0x86, 0x87, 0x88, 0x89,
            0x8a, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98, 0x99, 0x9a, 0xa2, 0xa3, 0xa4, 0xa5, 0xa6, 0xa7,
            0xa8, 0xa9, 0xaa, 0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7, 0xb8, 0xb9, 0xba, 0xc2, 0xc3, 0xc4, 0xc5,
            0xc6, 0xc7, 0xc8, 0xc9, 0xca, 0xd2, 0xd3, 0xd4, 0xd5, 0xd6, 0xd7, 0xd8, 0xd9, 0xda, 0xe1, 0xe2,
            0xe3, 0xe4, 0xe5, 0xe6, 0xe7, 0xe8, 0xe9, 0xea, 0xf1, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7, 0xf8,
            0xf9, 0xfa };
    private static final int[] AC_CHROMA_BITS = { 0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 0x77 };
    private static final int[] AC_CHROMA_VAL = {
            0x00, 0x01, 0x02, 0x03, 0x11, 0x04, 0x05, 0x21, 0x31, 0x06, 0x12, 0x41, 0x51, 0x07, 0x61, 0x71,
            0x13, 0x22, 0x32, 0x81, 0x08, 0x14, 0x42, 0x91, 0xa1, 0xb1, 0xc1, 0x09, 0x23, 0x33, 0x52, 0xf0,
            0x15, 0x62, 0x72, 0xd1, 0x0a, 0x16, 0x24, 0x34, 0xe1, 0x25, 0xf1, 0x17, 0x18, 0x19, 0x1a, 0x26,
            0x27, 0x28, 0x29, 0x2a, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48,
            0x49, 0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68,
            0x69, 0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7a, 0x82, 0x83, 0x84, 0x85, 0x86, 0x87,
            0x88, 0x89, 0x8a, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98, 0x99, 0x9a, 0xa2, 0xa3, 0xa4, 0xa5,
            0xa6, 0xa7, 0xa8, 0xa9, 0xaa, 0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7, 0xb8, 0xb9, 0xba, 0xc2, 0xc3,
            0xc4, 0xc5, 0xc6, 0xc7, 0xc8, 0xc9, 0xca, 0xd2, 0xd3, 0xd4, 0xd5, 0xd6, 0xd7, 0xd8, 0xd9, 0xda,
            0xe2, 0xe3, 0xe4, 0xe5, 0xe6, 0xe7, 0xe8, 0xe9, 0xea, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7, 0xf8,
            0xf9, 0xfa };
    private static final double[] AAN = { 1.0, 1.387039845, 1.306562965, 1.175875602, 1.0, 0.785694958,
            0.541196100, 0.275899379 };

    /** RGB -> YCbCr as tables: three lookups and two additions per value instead of three multiplications. */
    private static final float[] Y_R = new float[256], Y_G = new float[256], Y_B = new float[256];
    private static final float[] CB_R = new float[256], CB_G = new float[256], HALF = new float[256];
    private static final float[] CR_G = new float[256], CR_B = new float[256];
    /** Bits needed for a coefficient's magnitude, for those below 4096 (all of them, in practice). */
    private static final byte[] BITS = new byte[4096];
    static {
        for (int v = 0; v < 256; v++) {
            Y_R[v] = 0.299f * v;
            Y_G[v] = 0.587f * v;
            Y_B[v] = 0.114f * v;
            CB_R[v] = -0.168736f * v;
            CB_G[v] = -0.331264f * v;
            HALF[v] = 0.5f * v;
            CR_G[v] = -0.418688f * v;
            CR_B[v] = -0.081312f * v;
        }
        for (int v = 1; v < 4096; v++)
            BITS[v] = (byte) (32 - Integer.numberOfLeadingZeros(v));
    }

    private final OutputStream out;
    private final int width, height;
    private final int[] lumaQ = new int[64], chromaQ = new int[64];
    /** Per natural-order position: 1 / (quantizer * AAN scale * 8), for the float DCT's output. */
    private final float[] lumaDiv = new float[64], chromaDiv = new float[64];
    private final int[][] dcLumaCode = huff(DC_LUMA_BITS, DC_LUMA_VAL), dcChromaCode = huff(DC_CHROMA_BITS, DC_CHROMA_VAL);
    private final int[][] acLumaCode = huff(AC_LUMA_BITS, AC_LUMA_VAL), acChromaCode = huff(AC_CHROMA_BITS, AC_CHROMA_VAL);

    /** Width rounded up to whole 16x16 MCUs; padding columns repeat the last pixel. */
    private final int wPad;
    /** The rows of the current 16-row band, as Y, Cb and Cr (level-shifted), wPad per row. */
    private final float[] yPlane, cbPlane, crPlane;
    private int bandRows, rowsDone;
    private final float[] blk = new float[64];
    private final int[] coef = new int[64];
    private int prevY, prevCb, prevCr;
    private int bitBuf, bitCnt;
    private final byte[] outBuf = new byte[8192];
    private int outLen;

    private final byte[] app1;
    /** The 1/8 preview: one pixel per whole 8x8 block. */
    private final int thumbW, thumbH;
    private final int[] thumb;
    /** Mean of the block quantize() just transformed (level-shifted Y, or Cb/Cr around 0). */
    private float blockMean;
    private final float[] mcuY = new float[4];
    private long colourNs;
    /** The row this writer was resumed at (its thumb() lacks the rows before), 0 for a writer that began the file. */
    private final int resumedAt;

    /** Writes the headers; then give all rows top to bottom with write(), then finish(). */
    public JpegWriter(OutputStream out, int width, int height, int quality) throws IOException {
        this(out, width, height, quality, null);
    }

    /** @param app1 an EXIF APP1 segment (Exif.app1) written instead of the JFIF header, or null */
    public JpegWriter(OutputStream out, int width, int height, int quality, byte[] app1) throws IOException {
        this(out, width, height, quality, app1, 0);
    }

    /**
     * Continues a file another writer of the same size and quality began: out appends to that file, cut off where
     * that writer's checkpoint() was taken, at row rowsDone. Give the rows from there on, then finish().
     */
    public static JpegWriter resume(OutputStream out, int width, int height, int quality, int rowsDone)
            throws IOException {
        if (rowsDone <= 0 || rowsDone % 16 != 0 || rowsDone >= height)
            throw new IllegalArgumentException("cannot resume at row " + rowsDone + " of " + height);
        return new JpegWriter(out, width, height, quality, null, rowsDone);
    }

    private JpegWriter(OutputStream out, int width, int height, int quality, byte[] app1, int resumeAt)
            throws IOException {
        if (width <= 0 || height <= 0 || width > 65535 || height > 65535)
            throw new IllegalArgumentException("size " + width + "x" + height);
        this.out = out;
        this.width = width;
        this.height = height;
        this.app1 = app1;
        thumbW = Math.max(1, width / 8);
        thumbH = Math.max(1, height / 8);
        thumb = new int[thumbW * thumbH];
        wPad = (width + 15) & ~15;
        yPlane = new float[wPad * 16];
        cbPlane = new float[wPad * 16];
        crPlane = new float[wPad * 16];
        quality = Math.max(1, Math.min(100, quality));
        int scale = quality < 50 ? 5000 / quality : 200 - quality * 2;
        for (int i = 0; i < 64; i++) {
            lumaQ[i] = Math.max(1, Math.min(255, (LUMA_Q[i] * scale + 50) / 100));
            chromaQ[i] = Math.max(1, Math.min(255, (CHROMA_Q[i] * scale + 50) / 100));
        }
        for (int row = 0, i = 0; row < 8; row++)
            for (int col = 0; col < 8; col++, i++) {
                double s = AAN[row] * AAN[col] * 8;
                lumaDiv[i] = (float) (1.0 / (lumaQ[i] * s));
                chromaDiv[i] = (float) (1.0 / (chromaQ[i] * s));
            }
        resumedAt = rowsDone = resumeAt;
        if (resumeAt == 0)
            writeHeaders();
    }

    /**
     * Hands everything encoded so far to the stream; what the file holds once the caller has flushed it can be
     * continued by resume(). Only between rows of MCUs: after a multiple of 16 rows.
     * @return the rows encoded so far
     */
    public int checkpoint() throws IOException {
        if (bandRows != 0)
            throw new IllegalStateException("checkpoint inside a band (" + bandRows + " rows)");
        flushBytes();
        return rowsDone;
    }

    /** False for a resumed writer: thumb() only has the rows it encoded itself. */
    public boolean thumbComplete() {
        return resumedAt == 0;
    }

    /** Adds rows (0xAARRGGBB, width each, alpha ignored) below those already given. */
    public void write(int[] argb, int offset, int rows) throws IOException {
        for (int r = 0; r < rows; r++) {
            if (rowsDone + bandRows >= height)
                throw new IllegalStateException("more rows than the image has");
            long t0 = System.nanoTime();
            int src = offset + r * width, dst = bandRows * wPad;
            for (int end = src + width; src < end; src++, dst++) {
                int p = argb[src];
                int rr = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                yPlane[dst] = Y_R[rr] + Y_G[g] + Y_B[b] - 128;
                cbPlane[dst] = CB_R[rr] + CB_G[g] + HALF[b];
                crPlane[dst] = HALF[rr] + CR_G[g] + CR_B[b];
            }
            for (int x = width; x < wPad; x++, dst++) {  // padding: the last pixel again
                yPlane[dst] = yPlane[dst - 1];
                cbPlane[dst] = cbPlane[dst - 1];
                crPlane[dst] = crPlane[dst - 1];
            }
            colourNs += System.nanoTime() - t0;
            if (++bandRows == 16)
                encodeBand();
        }
    }

    /** Encodes the last rows (the bottom band is padded by repeating the last row) and writes the end marker. */
    public void finish() throws IOException {
        if (rowsDone + bandRows != height)
            throw new IllegalStateException("got " + (rowsDone + bandRows) + " of " + height + " rows");
        if (bandRows > 0) {
            int last = (bandRows - 1) * wPad;
            for (int r = bandRows; r < 16; r++) {
                System.arraycopy(yPlane, last, yPlane, r * wPad, wPad);
                System.arraycopy(cbPlane, last, cbPlane, r * wPad, wPad);
                System.arraycopy(crPlane, last, crPlane, r * wPad, wPad);
            }
            int real = bandRows;
            bandRows = 16;
            encodeBand();
            rowsDone -= 16 - real;
        }
        if (bitCnt > 0)
            putBits(0x7F, 7);  // pad the last byte with 1 bits
        flushBytes();
        out.write(0xFF);
        out.write(0xD9);
        out.flush();
    }

    /** The image at 1/8 (0xAARRGGBB, thumbWidth() x thumbHeight()); complete after finish(). */
    public int[] thumb() {
        return thumb;
    }

    public int thumbWidth() {
        return thumbW;
    }

    public int thumbHeight() {
        return thumbH;
    }

    /** Time spent converting pixels to YCbCr so far, for the log. */
    public long colourMs() {
        return colourNs / 1000000;
    }

    // ---------------------------------------------------------------- encoding

    /** One row of 16x16 MCUs: four Y blocks, then one Cb and one Cr block averaged over 2x2 pixels. */
    private void encodeBand() throws IOException {
        for (int mx = 0; mx < wPad; mx += 16) {
            for (int by = 0, k = 0; by < 16; by += 8)
                for (int bx = 0; bx < 16; bx += 8, k++) {
                    for (int y = 0, i = 0; y < 8; y++) {
                        int row = (by + y) * wPad + mx + bx;
                        for (int x = 0; x < 8; x++, i++)
                            blk[i] = yPlane[row + x];
                    }
                    quantize(lumaDiv);
                    mcuY[k] = blockMean;
                    prevY = encodeBlock(prevY, dcLumaCode, acLumaCode);
                }
            subsample(cbPlane, mx);
            quantize(chromaDiv);
            float cb = blockMean;
            prevCb = encodeBlock(prevCb, dcChromaCode, acChromaCode);
            subsample(crPlane, mx);
            quantize(chromaDiv);
            prevCr = encodeBlock(prevCr, dcChromaCode, acChromaCode);
            thumbMcu(mx / 8, rowsDone / 8, cb, blockMean);
        }
        rowsDone += 16;
        bandRows = 0;
        if (rowsDone < height) {  // restart marker RSTn, n counting the rows of MCUs modulo 8
            if (bitCnt > 0)
                putBits(0x7F, 7);  // pad the last byte with 1 bits
            bitBuf = bitCnt = 0;
            putByte(0xFF);
            putByte(0xD0 + ((rowsDone / 16 - 1) & 7));
            prevY = prevCb = prevCr = 0;
        }
    }

    /** The four preview pixels of one MCU: each Y block's mean with the MCU's colour (blocks past the edge: none). */
    private void thumbMcu(int tx, int ty, float cb, float cr) {
        for (int k = 0; k < 4; k++) {
            int x = tx + (k & 1), y = ty + (k >> 1);
            if (x >= thumbW || y >= thumbH)
                continue;
            float l = mcuY[k] + 128.5f;
            thumb[y * thumbW + x] = 0xFF000000 | clamp(l + 1.402f * cr) << 16
                    | clamp(l - 0.344136f * cb - 0.714136f * cr) << 8 | clamp(l + 1.772f * cb);
        }
    }

    private static int clamp(float v) {
        return v < 0 ? 0 : v > 255 ? 255 : (int) v;
    }

    /** blk = the 8x8 chroma block of the MCU at column mx: each value the mean of 2x2 pixels. */
    private void subsample(float[] plane, int mx) {
        for (int y = 0, i = 0; y < 8; y++) {
            int a = 2 * y * wPad + mx, b = a + wPad;
            for (int x = 0; x < 8; x++, i++, a += 2, b += 2)
                blk[i] = (plane[a] + plane[a + 1] + plane[b] + plane[b + 1]) * 0.25f;
        }
    }

    /** DCT of blk, then coef = blk / quantizer, rounded. */
    private void quantize(float[] div) {
        fdct(blk);
        blockMean = blk[0] * (1 / 64f);  // the DC term is the sum of the 64 values
        for (int i = 0; i < 64; i++) {
            float q = blk[i] * div[i];
            coef[i] = (int) (q < 0 ? q - 0.5f : q + 0.5f);
        }
    }

    /** AAN forward DCT in place (rows, then columns); outputs are scaled by AAN factors * 8, undone in *Div. */
    private static void fdct(float[] d) {
        for (int pass = 0; pass < 2; pass++) {
            int step = pass == 0 ? 1 : 8, next = pass == 0 ? 8 : 1;
            for (int k = 0; k < 8; k++) {
                int o = k * next;
                float d0 = d[o], d1 = d[o + step], d2 = d[o + 2 * step], d3 = d[o + 3 * step];
                float d4 = d[o + 4 * step], d5 = d[o + 5 * step], d6 = d[o + 6 * step], d7 = d[o + 7 * step];
                float t0 = d0 + d7, t7 = d0 - d7, t1 = d1 + d6, t6 = d1 - d6;
                float t2 = d2 + d5, t5 = d2 - d5, t3 = d3 + d4, t4 = d3 - d4;
                float t10 = t0 + t3, t13 = t0 - t3, t11 = t1 + t2, t12 = t1 - t2;
                d[o] = t10 + t11;
                d[o + 4 * step] = t10 - t11;
                float z1 = (t12 + t13) * 0.707106781f;
                d[o + 2 * step] = t13 + z1;
                d[o + 6 * step] = t13 - z1;
                t10 = t4 + t5;
                t11 = t5 + t6;
                t12 = t6 + t7;
                float z5 = (t10 - t12) * 0.382683433f;
                float z2 = 0.541196100f * t10 + z5;
                float z4 = 1.306562965f * t12 + z5;
                float z3 = t11 * 0.707106781f;
                float z11 = t7 + z3, z13 = t7 - z3;
                d[o + 5 * step] = z13 + z2;
                d[o + 3 * step] = z13 - z2;
                d[o + step] = z11 + z4;
                d[o + 7 * step] = z11 - z4;
            }
        }
    }

    /** Huffman-codes coef (natural order) and returns the new DC predictor. */
    private int encodeBlock(int prevDc, int[][] dcCode, int[][] acCode) throws IOException {
        int dc = coef[0];
        int diff = dc - prevDc;
        int nb = bits(diff);
        putBits(dcCode[0][nb], dcCode[1][nb]);
        if (nb > 0)
            putBits(diff < 0 ? diff - 1 : diff, nb);
        int run = 0;
        for (int k = 1; k < 64; k++) {
            int v = coef[ZIGZAG[k]];
            if (v == 0) {
                run++;
                continue;
            }
            while (run > 15) {
                putBits(acCode[0][0xF0], acCode[1][0xF0]);  // ZRL: 16 zeros
                run -= 16;
            }
            nb = bits(v);
            int sym = run << 4 | nb;
            putBits(acCode[0][sym], acCode[1][sym]);
            putBits(v < 0 ? v - 1 : v, nb);
            run = 0;
        }
        if (run > 0)
            putBits(acCode[0][0x00], acCode[1][0x00]);  // EOB
        return dc;
    }

    private static int bits(int v) {
        if (v < 0)
            v = -v;
        if (v < 4096)
            return BITS[v];
        int n = 0;
        while (v != 0) {
            n++;
            v >>= 1;
        }
        return n;
    }

    /** Appends the low n bits of v, most significant first, stuffing 0x00 after every 0xFF byte. */
    private void putBits(int v, int n) throws IOException {
        bitBuf = (bitBuf << n) | (v & ((1 << n) - 1));
        bitCnt += n;
        while (bitCnt >= 8) {
            int b = (bitBuf >> (bitCnt - 8)) & 0xFF;
            putByte(b);
            if (b == 0xFF)
                putByte(0);
            bitCnt -= 8;
        }
        bitBuf &= (1 << bitCnt) - 1;
    }

    private void putByte(int b) throws IOException {
        if (outLen == outBuf.length)
            flushBytes();
        outBuf[outLen++] = (byte) b;
    }

    private void flushBytes() throws IOException {
        out.write(outBuf, 0, outLen);
        outLen = 0;
    }

    /** Code table from counts per length and values: [0][symbol] = code, [1][symbol] = length. */
    private static int[][] huff(int[] counts, int[] values) {
        int[][] t = new int[2][256];
        int code = 0, k = 0;
        for (int len = 1; len <= 16; len++) {
            for (int i = 0; i < counts[len - 1]; i++, k++) {
                t[0][values[k]] = code++;
                t[1][values[k]] = len;
            }
            code <<= 1;
        }
        return t;
    }

    // ---------------------------------------------------------------- headers

    private void writeHeaders() throws IOException {
        out.write(new byte[] { (byte) 0xFF, (byte) 0xD8 });  // SOI
        if (app1 != null)
            out.write(app1);  // EXIF files carry no JFIF segment
        else  // APP0 JFIF 1.01, no thumbnail, aspect 1:1
            out.write(new byte[] { (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0, 1, 1, 0, 0, 1, 0, 1, 0, 0 });
        // DQT: two 8-bit tables in zigzag order
        out.write(new byte[] { (byte) 0xFF, (byte) 0xDB, 0, (byte) 132 });
        out.write(0);
        for (int k = 0; k < 64; k++)
            out.write(lumaQ[ZIGZAG[k]]);
        out.write(1);
        for (int k = 0; k < 64; k++)
            out.write(chromaQ[ZIGZAG[k]]);
        // SOF0: 8-bit, height, width, 3 components; Y sampled 2x2 (table 0), Cb and Cr 1x1 (table 1): 4:2:0
        out.write(new byte[] { (byte) 0xFF, (byte) 0xC0, 0, 17, 8, (byte) (height >> 8), (byte) height,
                (byte) (width >> 8), (byte) width, 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1 });
        writeHuffman(0x00, DC_LUMA_BITS, DC_LUMA_VAL);
        writeHuffman(0x10, AC_LUMA_BITS, AC_LUMA_VAL);
        writeHuffman(0x01, DC_CHROMA_BITS, DC_CHROMA_VAL);
        writeHuffman(0x11, AC_CHROMA_BITS, AC_CHROMA_VAL);
        // DRI: a restart marker after every row of MCUs
        out.write(new byte[] { (byte) 0xFF, (byte) 0xDD, 0, 4, (byte) (wPad / 16 >> 8), (byte) (wPad / 16) });
        // SOS: 3 components, Y tables 0/0, Cb and Cr tables 1/1, full spectral range
        out.write(new byte[] { (byte) 0xFF, (byte) 0xDA, 0, 12, 3, 1, 0x00, 2, 0x11, 3, 0x11, 0, 63, 0 });
    }

    private void writeHuffman(int classAndId, int[] counts, int[] values) throws IOException {
        int len = 2 + 1 + 16 + values.length;
        out.write(new byte[] { (byte) 0xFF, (byte) 0xC4, (byte) (len >> 8), (byte) len, (byte) classAndId });
        for (int c : counts)
            out.write(c);
        for (int v : values)
            out.write(v);
    }
}
