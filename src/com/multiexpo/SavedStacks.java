package com.multiexpo;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Environment;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The saved stacks on the card, for the grid and the full-screen viewer: MULTIEXP/<mode>/MEXnnnnn.JPG, newest first by
 * the time the first shot was taken (StackGrid.NEWEST_FIRST). The picture comes from the save's 750x500 preview
 * (MEXnnnnn.THM); saves without one (before 0.6.0) are decoded at 1/8, which takes a few seconds at 24 MP. Date and
 * layers come from the stack record (MEXnnnnn.JSN); without one, the date from the save's EXIF (the first shot's,
 * copied since 0.5.0).
 */
final class SavedStacks {
    private SavedStacks() {}

    private static final String[] FOLDERS = { "FILM", "AVERAGE", "LIGHTEN", "DARKEN", "MIXED", "" };

    static final int SAVED = 0, SAVING = 1, QUEUED = 2;

    /** One saved stack, or a placeholder for one being saved or waiting to be saved. */
    static final class Entry implements StackGrid.Dated {
        /** The saved JPEG; for a placeholder the first layer's shot (may be null). */
        final File jpg;
        final int number;
        /** EXIF date of the first shot, or null. */
        final String date;
        /** Number of layers, or 0 if unknown. */
        final int layers;
        /** SAVED, SAVING or QUEUED */
        final int state;
        /** FILM, AVERAGE, LIGHTEN, DARKEN, MIXED, or MULTIEXP for the 0.4.x saves */
        final String folder;
        /** For a placeholder: the save job's id. */
        final int jobId;

        Entry(File jpg, int number, String date, int layers) {
            this(jpg, number, date, layers, SAVED, jpg.getParentFile().getName(), 0);
        }

        Entry(File jpg, int number, String date, int layers, int state, String folder, int jobId) {
            this.jpg = jpg;
            this.number = number;
            this.date = date;
            this.layers = layers;
            this.state = state;
            this.folder = folder;
            this.jobId = jobId;
        }

        boolean saved() {
            return state == SAVED;
        }

        public String date() { return date; }

        public int number() { return number; }

        /** "Film", "Mixed", ... from the folder; "Low resolution" for the 0.4.x saves in MULTIEXP/ itself. */
        String mode() {
            return folder.equals("MULTIEXP") ? "Low resolution" : folder.charAt(0) + folder.substring(1).toLowerCase();
        }

        /** "MEX00012", or "Saving" / "In queue" for a placeholder */
        String name() {
            if (state == SAVING)
                return "Saving";
            if (state == QUEUED)
                return "In queue";
            return jpg.getName().substring(0, jpg.getName().length() - 4);
        }

        /** "2 layers  ·  Film  ·  29.10.2026 09:08" */
        String describe() {
            String d = StackGrid.longDate(date);
            return (layers > 0 ? layers + (layers == 1 ? " layer" : " layers") + "  ·  " : "") + mode()
                    + (d.length() > 0 ? "  ·  " + d : "");
        }
    }

    /**
     * The stacks still to be saved (first: the one being saved), newest first, then all saved stacks, newest first.
     * Reads every stack record: call it off the main thread.
     */
    static List<Entry> list(Stack.SaveJob[] jobs) {
        List<Entry> saved = list();
        ArrayList<Entry> all = new ArrayList<Entry>();
        for (int k = jobs.length - 1; k >= 0; k--) {
            Stack.Layer[] ls = jobs[k].layers;
            File first = ls.length > 0 ? CardImages.jpegFor(ls[0].file) : null;
            String date = null;
            if (first != null) {
                try {
                    date = new android.media.ExifInterface(first.getPath()).getAttribute(
                            android.media.ExifInterface.TAG_DATETIME);
                } catch (Throwable t) {
                    date = null;
                }
            }
            all.add(new Entry(first, -1, StackGrid.valid(date) ? date : null, ls.length, k == 0 ? SAVING : QUEUED,
                    ls.length > 0 ? Stack.folderFor(ls) : "MIXED", jobs[k].id));
        }
        all.addAll(saved);
        return all;
    }

    /** All saved stacks, newest first. Reads every stack record: call it off the main thread. */
    static List<Entry> list() {
        long t0 = SystemClock.elapsedRealtime();
        File root = new File(Environment.getExternalStorageDirectory(), "MULTIEXP");
        ArrayList<Entry> all = new ArrayList<Entry>();
        for (String f : FOLDERS) {
            File[] files = new File(root, f).listFiles();
            for (int i = 0; files != null && i < files.length; i++) {
                String n = files[i].getName();
                int number = StackGrid.number(n);
                if (number >= 0 && n.endsWith(".JPG"))
                    all.add(entry(files[i], number));
            }
        }
        Collections.sort(all, StackGrid.NEWEST_FIRST);
        Logger.d("saved stacks: " + all.size() + " listed in " + (SystemClock.elapsedRealtime() - t0) + " ms");
        return all;
    }

    private static Entry entry(File jpg, int number) {
        String date = null;
        int layers = 0;
        File jsn = sibling(jpg, ".JSN");
        if (jsn.exists()) {
            try {
                JSONObject o = new JSONObject(readText(jsn));
                date = o.optString("date", null);
                if (o.has("layers"))
                    layers = o.getJSONArray("layers").length();
            } catch (Throwable t) {
                Logger.w("stack record " + jsn + " unreadable", t);
            }
        }
        if (!StackGrid.valid(date)) {
            try {
                date = new android.media.ExifInterface(jpg.getPath()).getAttribute(
                        android.media.ExifInterface.TAG_DATETIME);
            } catch (Throwable t) {
                date = null;
            }
        }
        return new Entry(jpg, number, StackGrid.valid(date) ? date : null, layers);
    }

    /** A screen-sized picture of a saved stack, or null. Slow without a preview: call it off the main thread. */
    static Bitmap load(File jpg) {
        return load(jpg, 1000);
    }

    /**
     * The stack's picture, at least about minWidth wide where the source allows (the preview is 750 wide), or null.
     * Off the main thread.
     */
    static Bitmap load(File jpg, int minWidth) {
        long t0 = SystemClock.elapsedRealtime();
        File thm = sibling(jpg, ".THM");
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap b = null;
        try {
            File src = thm.exists() ? thm : jpg;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(src.getPath(), bounds);
            // no wider than needed: 1/8 of a 24 MP save; the 1616x1080 saves of 0.4.x were decoded whole (7 MB) and
            // ran out of memory next to a running save (0.6.4)
            o.inSampleSize = 1;
            while (o.inSampleSize < 8 && bounds.outWidth / (o.inSampleSize * 2) >= minWidth)
                o.inSampleSize *= 2;
            if (src == jpg)
                while (bounds.outWidth / o.inSampleSize > 1000)
                    o.inSampleSize *= 2;
            b = BitmapFactory.decodeFile(src.getPath(), o);
        } catch (OutOfMemoryError e) {
            Logger.e("out of memory showing " + jpg, e);
        }
        Logger.d("viewer: " + jpg.getName() + (thm.exists() ? " (preview)" : " (decoded)") + " /" + o.inSampleSize
                + " -> " + (b == null ? "null" : b.getWidth() + "x" + b.getHeight()) + " in "
                + (SystemClock.elapsedRealtime() - t0) + " ms");
        return b;
    }

    /** Deletes a saved stack with its preview and record; the shots it was made from stay. */
    static boolean delete(File jpg) {
        if (!jpg.delete())
            return false;
        sibling(jpg, ".THM").delete();
        sibling(jpg, ".JSN").delete();
        return true;
    }

    private static String readText(File f) throws java.io.IOException {
        FileInputStream in = new FileInputStream(f);
        byte[] b = new byte[(int) f.length()];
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
        return new String(b, "UTF-8");
    }

    private static File sibling(File jpg, String ext) {
        String n = jpg.getName();
        return new File(jpg.getParentFile(), n.substring(0, n.length() - 4) + ext);
    }
}
