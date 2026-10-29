package com.multiexpo;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Environment;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * The saved stacks on the card, for the in-app viewer: MULTIEXP/<mode>/MEXnnnnn.JPG, newest (highest number) first.
 * The picture comes from the save's 750x500 preview (MEXnnnnn.THM); saves without one (before 0.6.0) are decoded at
 * 1/8, which takes a few seconds at 24 MP. The caption comes from the stack record (MEXnnnnn.JSN), if there is one.
 */
final class SavedStacks {
    private SavedStacks() {}

    private static final String[] FOLDERS = { "FILM", "AVERAGE", "LIGHTEN", "DARKEN", "MIXED", "" };

    static List<File> list() {
        File root = new File(Environment.getExternalStorageDirectory(), "MULTIEXP");
        ArrayList<File> all = new ArrayList<File>();
        for (String f : FOLDERS) {
            File[] files = new File(root, f).listFiles();
            for (int i = 0; files != null && i < files.length; i++) {
                String n = files[i].getName();
                if (n.startsWith("MEX") && n.endsWith(".JPG"))
                    all.add(files[i]);
            }
        }
        Collections.sort(all, new Comparator<File>() {
            public int compare(File a, File b) {
                return b.getName().compareTo(a.getName());  // MEXnnnnn: the name order is the number order
            }
        });
        return all;
    }

    /** A screen-sized picture of a saved stack, or null. Slow without a preview: call it off the main thread. */
    static Bitmap load(File jpg) {
        long t0 = SystemClock.elapsedRealtime();
        File thm = sibling(jpg, ".THM");
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap b = null;
        try {
            if (thm.exists())
                b = BitmapFactory.decodeFile(thm.getPath(), o);
            if (b == null) {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(jpg.getPath(), bounds);
                // at most ~1000 px wide: 1/8 of a 24 MP save, 1/2 of the 1616x1080 saves of 0.4.x (whole, 7 MB, they
                // ran out of memory next to a running save, 0.6.4)
                o.inSampleSize = 1;
                while (bounds.outWidth / o.inSampleSize > 1000)
                    o.inSampleSize *= 2;
                b = BitmapFactory.decodeFile(jpg.getPath(), o);
            }
        } catch (OutOfMemoryError e) {
            Logger.e("out of memory showing " + jpg, e);
        }
        Logger.d("viewer: " + jpg.getName() + (thm.exists() ? " (preview)" : " (decoded)") + " -> "
                + (b == null ? "null" : b.getWidth() + "x" + b.getHeight()) + " in "
                + (SystemClock.elapsedRealtime() - t0) + " ms");
        return b;
    }

    /** "4 layers  ·  Film  ·  2026:10:29 09:08" from the stack record, or the folder's mode without one. */
    static String describe(File jpg) {
        File jsn = sibling(jpg, ".JSN");
        String folder = jpg.getParentFile().getName();
        String mode = folder.equals("MULTIEXP") ? "low resolution (0.4)"
                : folder.charAt(0) + folder.substring(1).toLowerCase();
        if (!jsn.exists())
            return mode;
        try {
            FileInputStream in = new FileInputStream(jsn);
            byte[] b = new byte[(int) jsn.length()];
            try {
                int off = 0;
                while (off < b.length) {
                    int r = in.read(b, off, b.length - off);
                    if (r < 0)
                        break;
                    off += r;
                }
            } finally {
                in.close();
            }
            JSONObject o = new JSONObject(new String(b, "UTF-8"));
            JSONArray layers = o.getJSONArray("layers");
            String date = o.optString("date", "");
            return layers.length() + " layers  ·  " + mode + (date.length() >= 16 ? "  ·  " + date.substring(0, 16) : "");
        } catch (Throwable t) {
            Logger.w("stack record " + jsn + " unreadable", t);
            return mode;
        }
    }

    private static File sibling(File jpg, String ext) {
        String n = jpg.getName();
        return new File(jpg.getParentFile(), n.substring(0, n.length() - 4) + ext);
    }
}
