package com.multiexpo;

import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Finds the 1616x1080 preview JPEG that the a6500 stores after the full image (MPF "Large Thumbnail", about 430 KB,
 * same framing as the full image). Decoding it is far faster than even a 1/8 decode of the 24 MP image, which still
 * has to read all of the full image's data.
 *
 * MPF (CIPA DC-007): an APP2 segment "MPF\0" followed by a TIFF-style header; tag 0xB002 lists one 16-byte entry per
 * image (attributes, size, offset, two dependent-image numbers). Offsets count from the TIFF header; the first
 * image's offset is 0. No android.* imports: tested by tools/test.sh.
 */
public final class MpfPreview {
    private MpfPreview() {}

    /** @return {file offset, length} of the largest image after the first, or null if the file has none. */
    public static long[] find(RandomAccessFile f) throws IOException {
        f.seek(0);
        if (f.readUnsignedShort() != 0xFFD8)
            return null;
        long pos = 2;
        while (pos + 4 <= f.length()) {
            f.seek(pos);
            int marker = f.readUnsignedShort();
            if ((marker & 0xFF00) != 0xFF00 || marker == 0xFFDA || marker == 0xFFD9)
                return null;  // image data starts: no MPF segment before it
            int len = f.readUnsignedShort();
            if (marker == 0xFFE2 && len >= 16) {
                byte[] seg = new byte[len - 2];
                f.readFully(seg);
                if (seg[0] == 'M' && seg[1] == 'P' && seg[2] == 'F' && seg[3] == 0)
                    return parse(seg, pos + 8, f.length());
            }
            pos += 2 + len;
        }
        return null;
    }

    /** @param seg the APP2 payload from "MPF\0"; @param tiffPos the file offset of its TIFF header */
    static long[] parse(byte[] seg, long tiffPos, long fileLength) {
        final int h = 4;  // TIFF header inside seg
        boolean little = seg[h] == 'I' && seg[h + 1] == 'I';
        long ifd = u32(seg, h + 4, little);
        if (h + ifd + 2 > seg.length)
            return null;
        int n = u16(seg, (int) (h + ifd), little);
        long[] best = null;
        for (int k = 0; k < n; k++) {
            int e = (int) (h + ifd + 2 + 12 * k);
            if (e + 12 > seg.length)
                return best;
            if (u16(seg, e, little) != 0xB002)
                continue;
            long count = u32(seg, e + 4, little);
            long list = u32(seg, e + 8, little);
            for (int j = 1; j < count / 16; j++) {  // entry 0 is the full image itself
                int p = (int) (h + list + 16 * j);
                if (p + 16 > seg.length)
                    break;
                long size = u32(seg, p + 4, little);
                long off = u32(seg, p + 8, little);
                long abs = tiffPos + off;
                if (off == 0 || size <= 0 || abs + size > fileLength)
                    continue;
                if (best == null || size > best[1])
                    best = new long[] { abs, size };
            }
        }
        return best;
    }

    private static int u16(byte[] b, int i, boolean little) {
        int a = b[i] & 0xFF, c = b[i + 1] & 0xFF;
        return little ? a | c << 8 : a << 8 | c;
    }

    private static long u32(byte[] b, int i, boolean little) {
        long v = 0;
        for (int k = 0; k < 4; k++)
            v |= (long) (b[i + k] & 0xFF) << (8 * (little ? k : 3 - k));
        return v;
    }
}
