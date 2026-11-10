package com.multiexpo;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Environment;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Reading the camera's pictures back. Never decodes a full 24 MP image: everything comes from the 1616x1080 preview the
 * a6500 embeds in each JPEG (MpfPreview); a 1/8 decode of the full image took 4-4.5 s (0.3.1), the preview at 1/2
 * about 0.6 s (0.3.2).
 */
public final class CardImages {
    private CardImages() {}

    /**
     * The JPEG on the card for a stored path. Sony reports names without extension (DCIM/100MSDCF/DSC07180);
     * RAW-only shots have no JPEG and return null.
     */
    public static File jpegFor(String path) {
        if (path == null)
            return null;
        File root = Environment.getExternalStorageDirectory();
        String upper = path.toUpperCase();
        if (upper.endsWith(".JPG"))
            return new File(root, path);
        if (upper.endsWith(".ARW"))
            path = path.substring(0, path.length() - 4);
        File f = new File(root, path + ".JPG");
        if (f.exists())
            return f;
        f = new File(root, path + ".jpg");
        return f.exists() ? f : null;
    }

    /** The embedded preview JPEG's bytes, or null (with a log line) if the file or its preview is missing. */
    public static byte[] previewBytes(String path) {
        File jpeg = jpegFor(path);
        if (jpeg == null) {
            Logger.w("no JPEG for " + path);
            return null;
        }
        return previewBytes(jpeg);
    }

    static byte[] previewBytes(File jpeg) {
        RandomAccessFile f = null;
        try {
            f = new RandomAccessFile(jpeg, "r");
            long[] at = MpfPreview.find(f);
            if (at == null || at[1] > 4000000) {
                Logger.w("no MPF preview in " + jpeg.getName());
                return null;
            }
            byte[] data = new byte[(int) at[1]];
            f.seek(at[0]);
            f.readFully(data);
            return data;
        } catch (IOException e) {
            Logger.w("reading the preview of " + jpeg + " failed", e);
            return null;
        } finally {
            if (f != null)
                try { f.close(); } catch (IOException e) {}
        }
    }

    /** Width and height of the embedded preview (header only), or null. */
    public static int[] previewSize(String path) {
        byte[] data = previewBytes(path);
        if (data == null)
            return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        return o.outWidth > 0 ? new int[] { o.outWidth, o.outHeight } : null;
    }

    /** The preview decoded at 1/sample, ARGB_8888, or null. */
    public static Bitmap decodePreview(String path, int sample) {
        long t0 = SystemClock.elapsedRealtime();
        byte[] data = previewBytes(path);
        if (data == null)
            return null;
        try {
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            d.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, d);
            Logger.d("preview " + path + " /" + sample + " -> " + (b == null ? "null" : b.getWidth() + "x"
                    + b.getHeight()) + " in " + (SystemClock.elapsedRealtime() - t0) + " ms");
            return b;
        } catch (OutOfMemoryError e) {
            Logger.e("out of memory decoding the preview of " + path, e);
            return null;
        }
    }
}
