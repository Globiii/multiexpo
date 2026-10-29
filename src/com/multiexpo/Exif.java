package com.multiexpo;

import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * The EXIF block of a shot, for the composite (PLAN.md: "EXIF copied from the first shot"). The APP1 segment is taken
 * whole, so every offset inside it (Sony's MakerNote included) stays valid; only the link to IFD1, the embedded
 * 160x120 thumbnail, is cut, so viewers do not show the first shot as the composite's thumbnail.
 * No android.* imports: tested by tools/test.sh.
 */
public final class Exif {
    private Exif() {}

    /** The JPEG's EXIF APP1 segment (from the FF E1 marker on), thumbnail unlinked; null if there is none. */
    public static byte[] app1(RandomAccessFile f) throws IOException {
        f.seek(0);
        if (f.readUnsignedShort() != 0xFFD8)
            return null;
        long pos = 2;
        while (pos + 4 <= f.length()) {
            f.seek(pos);
            int marker = f.readUnsignedShort();
            if ((marker & 0xFF00) != 0xFF00 || marker == 0xFFDA || marker == 0xFFD9)
                return null;
            int len = f.readUnsignedShort();
            if (marker == 0xFFE1 && len >= 16) {
                byte[] seg = new byte[2 + len];
                f.seek(pos);
                f.readFully(seg);
                if (seg[4] == 'E' && seg[5] == 'x' && seg[6] == 'i' && seg[7] == 'f' && seg[8] == 0 && seg[9] == 0) {
                    unlinkThumbnail(seg, 10);
                    return seg;
                }
            }
            pos += 2 + len;
        }
        return null;
    }

    /** Sets IFD0's "next IFD" offset to 0. @param tiff index of the TIFF header ("II" or "MM") in seg */
    static void unlinkThumbnail(byte[] seg, int tiff) {
        boolean little = seg[tiff] == 'I';
        long ifd0 = u32(seg, tiff + 4, little);
        int countAt = (int) (tiff + ifd0);
        if (ifd0 < 8 || countAt + 2 > seg.length)
            return;
        int n = little ? (seg[countAt] & 0xFF) | (seg[countAt + 1] & 0xFF) << 8
                : (seg[countAt] & 0xFF) << 8 | (seg[countAt + 1] & 0xFF);
        int next = countAt + 2 + 12 * n;
        if (next + 4 > seg.length)
            return;
        for (int k = 0; k < 4; k++)
            seg[next + k] = 0;
    }

    static long u32(byte[] b, int i, boolean little) {
        long v = 0;
        for (int k = 0; k < 4; k++)
            v |= (long) (b[i + k] & 0xFF) << (8 * (little ? k : 3 - k));
        return v;
    }
}
