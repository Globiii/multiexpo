package com.multiexpo;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;
import android.os.Debug;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.StatFs;
import android.os.SystemClock;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;

/**
 * Builds the stack's images on two worker threads, so live view and the keys never wait:
 *
 *  - ghost thread: blends each layer's embedded preview at 1/2 (808x540) into an in-memory linear composite and
 *    publishes it as the ghost;
 *  - full-resolution thread (background priority, so the ghost stays quick): first the waiting saves, each written as
 *    a 24 MP JPEG strip by strip (JpegWriter, EXIF of the first layer); then, with the "per layer" setting, it keeps a
 *    full-resolution working composite on the card up to date after every shot, so a save only has to encode it.
 *    With "at save" (the default) a save renders the composite from the layers' files instead: no 144 MB working
 *    files, and the card measured ~6.5-9 MB/s (0.4.x logs), so each per-layer step costs about a minute.
 *
 * Both work from the Stack alone (sync()): whatever changed (new layers, Undo, resume after power-off), each compares
 * the layer ids it holds with the stack's and does what is needed. Full-resolution images are never decoded whole:
 * BitmapRegionDecoder gives STRIP rows at a time. Callbacks arrive on the main thread.
 */
public final class Stacker {
    public interface Listener {
        /** A new ghost (the composite at screen size), or null for an empty stack. */
        void onGhost(Bitmap ghost, int layers);

        /** The working composite or a save moved on; percent is the running save's, -1 if none. */
        void onProgress(int percent);

        /** A save is written. */
        void onSaved(File file, int layers);

        void onError(String message);
    }

    /** Rows per strip at full resolution: 6000 x 32 is 2.3 MB of strip buffers in the 24 MB heap. */
    private static final int STRIP = 32;
    private static final int JPEG_QUALITY = 92;
    /** The viewer's preview of a save is 1/8 of it: 750x500 at 24 MP. */
    private static final int THUMB_FACTOR = 8;

    private final Stack stack;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread ghostThread = new HandlerThread("MultiExpoGhostStack");
    private final HandlerThread fullThread = new HandlerThread("MultiExpoFullRes", Process.THREAD_PRIORITY_BACKGROUND);
    private final Handler ghostWorker, fullWorker;
    private volatile boolean closed;
    /**
     * The app is not in front (onPause): no work, so nothing runs while the camera switches to USB, playback or
     * power-off. 0.6.0: a save went on in the background, failed when the card went away, and was given up.
     */
    private volatile boolean paused;
    private volatile boolean perLayer;
    /** Per layer was given up for this run (card too full). */
    private boolean perLayerOff;

    // ghost thread only
    private char[] ghostComp, ghostPrev;
    private int[] ghostIds = new int[0], ghostPrevIds;
    private int gw, gh;

    public Stacker(Stack stack, Listener listener) {
        this.stack = stack;
        this.listener = listener;
        ghostThread.start();
        fullThread.start();
        ghostWorker = new Handler(ghostThread.getLooper());
        fullWorker = new Handler(fullThread.getLooper());
    }

    /** The "Full-res" setting: true blends every layer at full resolution right away, false renders at save. */
    public void setPerLayer(boolean on) {
        perLayer = on;
        sync();
    }

    /** onPause: stop after the current strip (the save starts again later); onResume: carry on. */
    public void setPaused(boolean p) {
        paused = p;
        if (!p)
            sync();
    }

    private boolean stopped() {
        return closed || paused;
    }

    /** Something in the stack changed: both threads catch up. */
    public void sync() {
        ghostWorker.removeCallbacks(ghostSync);
        ghostWorker.post(ghostSync);
        fullWorker.removeCallbacks(fullSync);
        fullWorker.post(fullSync);
    }

    /** Stops after the current step; unfinished work is redone from the stack at the next start. */
    public void close() {
        closed = true;
        ghostWorker.removeCallbacksAndMessages(null);
        fullWorker.removeCallbacksAndMessages(null);
        ghostThread.quit();
        fullThread.quit();
    }

    // ---------------------------------------------------------------- ghost thread

    private final Runnable ghostSync = new Runnable() {
        public void run() {
            try {
                boolean changed = false;
                while (!stopped()) {
                    Stack.Layer[] layers = stack.snapshot();
                    if (Stack.isPrefix(ghostIds, layers)) {
                        if (ghostIds.length == layers.length)
                            break;
                        int n = ghostIds.length + 1;
                        if (!ghostBlend(layers[n - 1], n)) {
                            error("Layer " + n + ": its picture could not be read.");
                            break;
                        }
                        ghostIds = Stack.ids(layers, n);
                        changed = true;
                    } else if (ghostPrevIds != null && Stack.isPrefix(ghostPrevIds, layers)) {
                        Logger.i("ghost: undo to " + ghostPrevIds.length + " layers");
                        ghostComp = ghostPrev;
                        ghostIds = ghostPrevIds;
                        ghostPrev = null;
                        ghostPrevIds = null;
                        changed = true;
                    } else {
                        // a new stack, a deleted one, or the app just started: (re)build from the previews
                        ghostComp = ghostPrev = null;
                        ghostIds = new int[0];
                        ghostPrevIds = null;
                        changed = true;
                    }
                }
                if (changed && !stopped())
                    publishGhost(stack.snapshot());
            } catch (OutOfMemoryError e) {
                Logger.e("ghost: out of memory", e);
                error("Out of memory building the ghost.");
            } catch (Throwable t) {
                Logger.e("ghost sync failed", t);
                error("Ghost failed: " + t.getMessage());
            }
        }
    };

    /** Blends layer n's preview at 1/2 into the ghost composite; the composite before it is kept for Undo. */
    private boolean ghostBlend(Stack.Layer layer, int n) {
        long t0 = SystemClock.elapsedRealtime();
        Bitmap b = CardImages.decodePreview(layer.file, 2);
        if (b == null)
            return false;
        long t1 = SystemClock.elapsedRealtime();
        int w = b.getWidth(), h = b.getHeight();
        if (ghostComp == null || n == 1) {
            gw = w;
            gh = h;
        } else if (w != gw || h != gh) {
            b.recycle();
            Logger.w("ghost: layer " + n + " is " + w + "x" + h + ", the stack " + gw + "x" + gh);
            return false;
        }
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        b.recycle();
        ghostPrev = ghostComp;
        ghostPrevIds = ghostIds;
        char[] next = new char[w * h * 3];
        if (ghostComp != null && n > 1)
            System.arraycopy(ghostComp, 0, next, 0, next.length);
        Blend.apply(layer.mode, n, px, w * h, next);
        ghostComp = next;
        Logger.d("ghost: layer " + n + " " + Blend.NAMES[layer.mode] + " decode " + (t1 - t0) + " ms, blend "
                + (SystemClock.elapsedRealtime() - t1) + " ms");
        return true;
    }

    private void publishGhost(Stack.Layer[] layers) {
        if (ghostComp == null || ghostIds.length == 0) {
            postGhost(null, 0);
            return;
        }
        long t0 = SystemClock.elapsedRealtime();
        int[] px = new int[gw * gh];
        Blend.toArgb(ghostComp, gw * gh, Blend.output(Stack.shoulder(layers, ghostIds.length)), px);
        Bitmap b = Bitmap.createBitmap(px, gw, gh, Bitmap.Config.ARGB_8888);
        Logger.d("ghost: " + ghostIds.length + " layers published in " + (SystemClock.elapsedRealtime() - t0) + " ms");
        postGhost(b, ghostIds.length);
    }

    private void postGhost(final Bitmap b, final int layers) {
        main.post(new Runnable() {
            public void run() {
                if (closed) {
                    if (b != null)
                        b.recycle();
                    return;
                }
                listener.onGhost(b, layers);
            }
        });
    }

    // ---------------------------------------------------------------- full-resolution thread

    private final Runnable fullSync = new Runnable() {
        public void run() {
            try {
                while (!stopped()) {
                    Stack.SaveJob job = stack.firstJob();
                    if (job != null) {
                        if (!runSave(job))
                            break;  // failed once: tried again at the next start
                        continue;
                    }
                    if (!perLayer || perLayerOff || !perLayerStep())
                        break;
                }
            } catch (OutOfMemoryError e) {
                Logger.e("full-res: out of memory (native heap " + Debug.getNativeHeapAllocatedSize() / 1024 / 1024
                        + " MB)", e);
                error("Out of memory at full resolution.");
            } catch (Throwable t) {
                Logger.e("full-res sync failed", t);
                error("Full resolution failed: " + t.getMessage());
            }
        }
    };

    /** One step of the per-layer composite. @return true if there may be more to do */
    private boolean perLayerStep() throws IOException {
        Stack.Layer[] layers = stack.snapshot();
        int[] cur = stack.curIds(), prev = stack.prevIds();
        if (Stack.isPrefix(cur, layers)) {
            if (cur.length == layers.length)
                return false;
            return blendLayer(layers, cur.length + 1);
        } else if (prev != null && Stack.isPrefix(prev, layers)) {
            stack.commitUndo();
            Logger.i("per layer: undo to " + prev.length + " layers (" + stack.describe() + ")");
            progress(-1);
        } else {
            Logger.i("per layer: composite does not match the layers; starting again from the first");
            stack.resetComposite();
        }
        return true;
    }

    /**
     * Per layer: blends layer n (1-based) at full resolution into a new working composite, strip by strip (the current
     * composite's strip from its file, the layer's strip from a region decoder on its JPEG). Then commits it, unless
     * the layers changed meanwhile (dropped; the next step starts from the stack again).
     */
    private boolean blendLayer(Stack.Layer[] layers, int n) throws IOException {
        Stack.Layer layer = layers[n - 1];
        File jpeg = CardImages.jpegFor(layer.file);
        if (jpeg == null) {
            error("Layer " + n + ": its picture is not on the card.");
            return false;
        }
        long t0 = SystemClock.elapsedRealtime();
        BitmapRegionDecoder dec = BitmapRegionDecoder.newInstance(jpeg.getPath(), false);
        long tOpen = SystemClock.elapsedRealtime() - t0;
        try {
            int w = dec.getWidth(), h = dec.getHeight();
            if (n > 1 && (w != stack.width() || h != stack.height())) {
                Logger.w("per layer: layer " + n + " is " + w + "x" + h + ", the composite " + stack.width() + "x"
                        + stack.height() + "; starting again");
                stack.resetComposite();
                return true;
            }
            long need = (long) w * h * 6;
            long free = freeCardBytes();
            if (free >= 0 && free < need + 50L * 1024 * 1024) {
                perLayerOff = true;
                error("Card too full for \"per layer\" (" + free / (1024 * 1024) + " MB free). The stack is saved "
                        + "\"at save\" instead.");
                return false;
            }
            int curSlot = stack.curSlot();
            int slot = stack.freeSlot();
            File outFile = stack.slotFile(slot);
            outFile.getParentFile().mkdirs();
            InputStream in = n > 1 ? new BufferedInputStream(new FileInputStream(stack.slotFile(curSlot)), 1 << 16)
                    : null;
            FileOutputStream fos = new FileOutputStream(outFile);
            OutputStream out = new BufferedOutputStream(fos, 1 << 16);
            long tDecode = 0, tBlend = 0, tRead = 0, tWrite = 0;
            try {
                char[] comp = new char[w * STRIP * 3];
                byte[] bytes = new byte[comp.length * 2];
                int[] px = new int[w * STRIP];
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Rect r = new Rect();
                for (int y = 0; y < h; y += STRIP) {
                    if (stopped() || !Stack.isPrefix(Stack.ids(layers, n), stack.snapshot()))
                        return !stopped();  // not committed: redone (or no longer wanted)
                    int rows = Math.min(STRIP, h - y);
                    long a = SystemClock.elapsedRealtime();
                    r.set(0, y, w, y + rows);
                    Bitmap strip = dec.decodeRegion(r, o);
                    strip.getPixels(px, 0, w, 0, 0, w, rows);
                    strip.recycle();
                    long b = SystemClock.elapsedRealtime();
                    if (in != null)
                        readStrip(in, bytes, comp, w * rows * 3);
                    long c = SystemClock.elapsedRealtime();
                    Blend.apply(layer.mode, n, px, w * rows, comp);
                    long d = SystemClock.elapsedRealtime();
                    writeStrip(out, bytes, comp, w * rows * 3);
                    long e = SystemClock.elapsedRealtime();
                    tDecode += b - a;
                    tRead += c - b;
                    tBlend += d - c;
                    tWrite += e - d;
                }
                long f = SystemClock.elapsedRealtime();
                out.flush();
                fos.getFD().sync();
                tWrite += SystemClock.elapsedRealtime() - f;
            } finally {
                out.close();
                if (in != null)
                    in.close();
            }
            if (n == 1)
                stack.setSize(w, h);
            boolean ok = stack.commit(slot, Stack.ids(layers, n));
            long mb = (long) w * h * 6 / (1024 * 1024);
            Logger.i("per layer: layer " + n + " " + Blend.NAMES[layer.mode] + " " + w + "x" + h + " -> slot " + slot
                    + (ok ? "" : " (dropped: the layers changed)") + " in " + (SystemClock.elapsedRealtime() - t0)
                    + " ms (open " + tOpen + ", decode " + tDecode + ", blend " + tBlend + ", card read " + tRead
                    + (n > 1 ? " = " + rate(mb, tRead) : "") + ", card write " + tWrite + " = " + rate(mb, tWrite) + ")");
            progress(-1);
            return true;
        } finally {
            dec.recycle();
        }
    }

    /**
     * Writes a finished stack as a full-resolution JPEG to MULTIEXP/<mode>/: from its per-layer composite if it has
     * one, otherwise rendered strip by strip from the layers' JPEGs (every layer's strip is decoded and blended in turn,
     * which gives exactly what blending layer after layer would, since every mode works pixel by pixel).
     */
    private boolean runSave(Stack.SaveJob job) throws IOException {
        long t0 = SystemClock.elapsedRealtime();
        Stack.Layer[] layers = job.layers;
        int n = layers.length;
        Logger.i("save " + job.id + ": " + n + " layers " + (job.slot >= 0 ? "from the per-layer composite (slot "
                + job.slot + ")" : "rendered from the files") + ", heap " + heapMb() + ", native "
                + Debug.getNativeHeapAllocatedSize() / (1024 * 1024) + " MB");
        deleteTmpFiles();  // one save at a time: any .TMP is left from one that was interrupted
        BitmapRegionDecoder[] decs = new BitmapRegionDecoder[job.slot >= 0 ? 0 : n];
        InputStream in = null;
        File tmp = null;
        try {
            int w = job.width, h = job.height;
            long tOpen = 0;
            for (int i = 0; i < decs.length; i++) {
                File jpeg = CardImages.jpegFor(layers[i].file);
                if (jpeg == null)
                    throw new IOException("layer " + (i + 1) + " (" + layers[i].file + ") is not on the card");
                long a = SystemClock.elapsedRealtime();
                decs[i] = BitmapRegionDecoder.newInstance(jpeg.getPath(), false);
                tOpen += SystemClock.elapsedRealtime() - a;
                if (i == 0) {
                    w = decs[0].getWidth();
                    h = decs[0].getHeight();
                } else if (decs[i].getWidth() != w || decs[i].getHeight() != h) {
                    throw new IOException("layer " + (i + 1) + " is " + decs[i].getWidth() + "x" + decs[i].getHeight()
                            + ", layer 1 " + w + "x" + h);
                }
            }
            if (decs.length > 0)
                Logger.d("save " + job.id + ": " + n + " decoders open in " + tOpen + " ms, native heap "
                        + Debug.getNativeHeapAllocatedSize() / (1024 * 1024) + " MB");
            if (job.slot >= 0)
                in = new BufferedInputStream(new FileInputStream(stack.slotFile(job.slot)), 1 << 16);

            byte[] exif = null;
            File first = CardImages.jpegFor(layers[0].file);
            if (first != null) {
                RandomAccessFile f = new RandomAccessFile(first, "r");
                try {
                    exif = Exif.app1(f);
                } finally {
                    f.close();
                }
            }

            File root = new File(Environment.getExternalStorageDirectory(), "MULTIEXP");
            File dir = new File(root, Stack.folderFor(layers));
            dir.mkdirs();
            File file = freeName(root, dir);
            // Card names must be 8.3 (LEARNINGS.md): "MEX00001.JPG.TMP" failed with ENOENT (0.4.1)
            tmp = new File(dir, file.getName().replace(".JPG", ".TMP"));
            FileOutputStream fos = new FileOutputStream(tmp);
            long tDecode = 0, tBlend = 0, tRead = 0, tEncode = 0;
            ThumbMaker thumb;
            try {
                OutputStream out = new BufferedOutputStream(fos, 1 << 16);
                JpegWriter jpeg = new JpegWriter(out, w, h, JPEG_QUALITY, exif);
                thumb = new ThumbMaker(w, h, THUMB_FACTOR);
                byte[] out8 = Blend.output(Stack.shoulder(layers, n));
                char[] comp = new char[w * STRIP * 3];
                byte[] bytes = in != null ? new byte[comp.length * 2] : null;
                int[] px = new int[w * STRIP];
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Rect r = new Rect();
                int lastPercent = -1;
                for (int y = 0; y < h; y += STRIP) {
                    if (stopped())
                        throw new IOException("app left while saving");  // the job stays queued
                    int rows = Math.min(STRIP, h - y);
                    if (in != null) {
                        long a = SystemClock.elapsedRealtime();
                        readStrip(in, bytes, comp, w * rows * 3);
                        tRead += SystemClock.elapsedRealtime() - a;
                    } else {
                        r.set(0, y, w, y + rows);
                        for (int i = 0; i < n; i++) {
                            long a = SystemClock.elapsedRealtime();
                            Bitmap strip = decs[i].decodeRegion(r, o);
                            strip.getPixels(px, 0, w, 0, 0, w, rows);
                            strip.recycle();
                            long b = SystemClock.elapsedRealtime();
                            Blend.apply(layers[i].mode, i + 1, px, w * rows, comp);
                            tDecode += b - a;
                            tBlend += SystemClock.elapsedRealtime() - b;
                        }
                    }
                    long a = SystemClock.elapsedRealtime();
                    Blend.toArgb(comp, w * rows, out8, px);
                    jpeg.write(px, 0, rows);
                    thumb.add(px, rows);
                    tEncode += SystemClock.elapsedRealtime() - a;
                    int percent = (int) ((long) (y + rows) * 100 / h);
                    if (percent != lastPercent) {
                        if (percent / 25 != lastPercent / 25 && lastPercent >= 0)
                            Logger.d("save " + job.id + ": " + percent + "% after "
                                    + (SystemClock.elapsedRealtime() - t0) + " ms (decode " + tDecode + ", blend "
                                    + tBlend + ", composite read " + tRead + ", encode " + tEncode + ")");
                        lastPercent = percent;
                        progress(percent);
                    }
                }
                jpeg.finish();
                out.flush();
                fos.getFD().sync();
            } finally {
                fos.close();
            }
            if (!tmp.renameTo(file))
                throw new IOException("rename " + tmp + " failed");
            tmp = null;
            writeExtras(file, layers, w, h, thumb);
            StringBuilder modes = new StringBuilder();
            for (Stack.Layer l : layers)
                modes.append(' ').append(Blend.NAMES[l.mode]);
            Logger.i("saved " + file + ": " + n + " layers," + modes + ", " + w + "x" + h + ", "
                    + file.length() / 1024 + " KB, EXIF " + (exif == null ? "none" : exif.length + " bytes") + " in "
                    + (SystemClock.elapsedRealtime() - t0) + " ms (decode " + tDecode + ", blend " + tBlend
                    + ", composite read " + tRead + ", encode " + tEncode + ")");
            stack.jobDone(job);
            final File saved = file;
            final int count = n;
            main.post(new Runnable() {
                public void run() {
                    if (!closed)
                        listener.onSaved(saved, count);
                }
            });
            progress(-1);
            return true;
        } catch (IOException e) {
            if (stopped())
                return false;
            if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) {
                Logger.w("save " + job.id + ": the card went away (" + e.getMessage() + "); tried again later");
                return false;  // not the stack's fault: never counted towards giving it up
            }
            return saveFailed(job, e);
        } catch (OutOfMemoryError e) {
            Logger.e("save " + job.id + ": out of memory, heap " + heapMb() + ", native "
                    + Debug.getNativeHeapAllocatedSize() / (1024 * 1024) + " MB", e);
            return saveFailed(job, new IOException("out of memory"));
        } finally {
            for (BitmapRegionDecoder d : decs)
                if (d != null)
                    d.recycle();
            if (in != null)
                in.close();
            if (tmp != null)
                tmp.delete();
        }
    }

    /**
     * A save that fails twice is given up (the shots stay on the card), so one bad stack cannot block all others.
     * @return true to go on with the next work, false to stop until the next start (the job stays first in line)
     */
    private boolean saveFailed(Stack.SaveJob job, IOException e) throws IOException {
        Logger.e("save " + job.id + " failed", e);
        progress(-1);
        if (stack.jobFailed(job) >= 2) {
            stack.jobDone(job);
            error("Saving a stack failed twice (" + e.getMessage() + "). Its shots are still on the card.");
            return true;
        }
        error("Saving failed (" + e.getMessage() + "). It is tried again at the next start.");
        return false;
    }

    /**
     * Next to a saved composite: MEXnnnnn.THM, a 750x500 preview for the in-app viewer, and MEXnnnnn.JSN, the stack
     * record (PLAN.md: source files, blend mode per layer, date; ".JSN" because card names must be 8.3). Neither is
     * needed for the composite itself, so a failure here is only logged.
     */
    private static void writeExtras(File file, Stack.Layer[] layers, int w, int h, ThumbMaker thumb) {
        String base = file.getName().substring(0, file.getName().length() - 4);
        try {
            FileOutputStream fos = new FileOutputStream(new File(file.getParentFile(), base + ".THM"));
            try {
                OutputStream out = new BufferedOutputStream(fos, 1 << 16);
                JpegWriter jw = new JpegWriter(out, thumb.width(), thumb.height(), 85);
                jw.write(thumb.pixels(), 0, thumb.height());
                jw.finish();
                out.flush();
            } finally {
                fos.close();
            }
        } catch (Throwable t) {
            Logger.w("preview of " + file + " not written", t);
        }
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("composite", file.getName());
            o.put("width", w);
            o.put("height", h);
            o.put("shoulder", Stack.shoulder(layers, layers.length));
            String date = null;
            File first = CardImages.jpegFor(layers[0].file);
            if (first != null)
                date = new android.media.ExifInterface(first.getPath()).getAttribute(
                        android.media.ExifInterface.TAG_DATETIME);
            if (date != null)
                o.put("date", date);  // the first shot's (the Android clock is never set on the camera)
            org.json.JSONArray ls = new org.json.JSONArray();
            for (Stack.Layer l : layers)
                ls.put(new org.json.JSONObject().put("file", l.file + ".JPG").put("mode", Blend.NAMES[l.mode]));
            o.put("layers", ls);
            FileOutputStream fos = new FileOutputStream(new File(file.getParentFile(), base + ".JSN"));
            try {
                fos.write(o.toString(2).getBytes("UTF-8"));
            } finally {
                fos.close();
            }
        } catch (Throwable t) {
            Logger.w("stack record of " + file + " not written", t);
        }
    }

    /** At start, with no save waiting: half-written saves and working files nothing refers to go. */
    static void cleanUp(Stack stack, File workDir) {
        deleteTmpFiles();
        stack.deleteSlotFiles();
        String[] left = workDir.list();
        if (left != null && left.length == 0)
            workDir.delete();
    }

    static void deleteTmpFiles() {
        File root = new File(Environment.getExternalStorageDirectory(), "MULTIEXP");
        File[] dirs = root.listFiles();
        for (int i = 0; dirs != null && i < dirs.length; i++) {
            File[] files = dirs[i].isDirectory() ? dirs[i].listFiles() : null;
            for (int k = 0; files != null && k < files.length; k++)
                if (files[k].getName().endsWith(".TMP")) {
                    Logger.i("deleting " + files[k] + " (an interrupted save)");
                    files[k].delete();
                }
        }
    }

    /**
     * A MEXnnnnn.JPG name in dir, one number higher than any save in the mode folders (or MULTIEXP/ itself, 0.4.x).
     * Up to 0.7.3 this was the lowest free number, so after a deletion a new save filled the gap and looked older
     * than it was in the viewer. A .TMP counts too, so a save never reuses the number of one being written.
     */
    private static File freeName(File root, File dir) throws IOException {
        String[] folders = { "", "FILM", "AVERAGE", "LIGHTEN", "DARKEN", "MIXED" };
        int highest = 0;
        for (String f : folders) {
            String[] names = new File(root, f).list();
            for (int i = 0; names != null && i < names.length; i++)
                if (names[i].endsWith(".JPG") || names[i].endsWith(".TMP"))
                    highest = Math.max(highest, StackGrid.number(names[i]));
        }
        int n = StackGrid.nextNumber(highest);
        if (n > 99999)
            throw new IOException("no free file name in " + root);
        return new File(dir, StackGrid.name(n));
    }

    // ---------------------------------------------------------------- shared

    /** Working composite files: 16-bit big-endian, RGB interleaved, rows top to bottom. */
    private static void readStrip(InputStream in, byte[] bytes, char[] comp, int count) throws IOException {
        int len = count * 2, off = 0;
        while (off < len) {
            int r = in.read(bytes, off, len - off);
            if (r < 0)
                throw new IOException("working composite ends early");
            off += r;
        }
        ByteBuffer.wrap(bytes, 0, len).asCharBuffer().get(comp, 0, count);  // big-endian, in one native copy
    }

    private static void writeStrip(OutputStream out, byte[] bytes, char[] comp, int count) throws IOException {
        ByteBuffer.wrap(bytes, 0, count * 2).asCharBuffer().put(comp, 0, count);
        out.write(bytes, 0, count * 2);
    }

    static long freeCardBytes() {
        try {
            StatFs fs = new StatFs(Environment.getExternalStorageDirectory().getPath());
            return (long) fs.getAvailableBlocks() * fs.getBlockSize();
        } catch (Throwable t) {
            Logger.w("free space unknown", t);
            return -1;
        }
    }

    private static String rate(long mb, long ms) {
        return ms <= 0 ? "?" : (mb * 10000 / ms) / 10.0 + " MB/s";
    }

    private static String heapMb() {
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024) + "/" + rt.maxMemory() / (1024 * 1024) + " MB";
    }

    private void progress(final int percent) {
        main.post(new Runnable() {
            public void run() {
                if (!closed)
                    listener.onProgress(percent);
            }
        });
    }

    private void error(final String message) {
        Logger.w("stacker: " + message);
        main.post(new Runnable() {
            public void run() {
                if (!closed)
                    listener.onError(message);
            }
        });
    }
}
