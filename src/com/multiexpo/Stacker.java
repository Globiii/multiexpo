package com.multiexpo;

import android.graphics.Bitmap;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/**
 * Builds the stack's images on two worker threads, so live view and the keys never wait:
 *
 *  - ghost thread: blends each layer's preview at 1/2 (808x540) into an in-memory linear composite and publishes it
 *    as the ghost; about a second per layer, so the ghost follows the shots closely;
 *  - composite thread: blends each layer's preview at full size (1616x1080, milestone 4's low-resolution composite)
 *    in strips of STRIP rows into the working files on the card (Stack), then saves the JPEG when asked. It runs at
 *    background priority: with both threads busy, the ghost took 4-6 s instead of about 3 (0.4.0 log).
 *
 * Both work from the Stack alone (sync()): whatever changed (new layers, Undo, resume after power-off), each compares
 * the layer ids it holds with the stack's and does what is needed. The main thread only changes the stack and calls
 * sync(). Callbacks arrive on the main thread.
 */
public final class Stacker {
    public interface Listener {
        /** A new ghost (the composite at screen size), or null for an empty stack. */
        void onGhost(Bitmap ghost, int layers);

        /** The working composite caught up or fell behind (for the info line). */
        void onProgress();

        /** The stack was saved to file and a new, empty stack begins. */
        void onSaved(File file);

        void onError(String message);
    }

    /** Rows per strip of the working composite (even: the ghost restore halves pairs of rows). */
    private static final int STRIP = 64;

    private final Stack stack;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread ghostThread = new HandlerThread("MultiExpoGhostStack");
    private final HandlerThread compThread = new HandlerThread("MultiExpoComposite",
            Process.THREAD_PRIORITY_BACKGROUND);
    private final Handler ghostWorker, compWorker;
    /** Held while the composite thread writes or commits a slot, and while the ghost reads slots to restore. */
    private final Object slotLock = new Object();
    private volatile boolean closed;

    // ghost thread only
    private char[] ghostComp, ghostPrev;
    private int[] ghostIds = new int[0], ghostPrevIds;
    private int gw, gh;
    private boolean ghostRestored;

    public Stacker(Stack stack, Listener listener) {
        this.stack = stack;
        this.listener = listener;
        ghostThread.start();
        compThread.start();
        ghostWorker = new Handler(ghostThread.getLooper());
        compWorker = new Handler(compThread.getLooper());
    }

    /** Something in the stack changed: both threads catch up. */
    public void sync() {
        ghostWorker.removeCallbacks(ghostSync);
        ghostWorker.post(ghostSync);
        compWorker.removeCallbacks(compSync);
        compWorker.post(compSync);
    }

    /** Stops after the current step; unfinished work is redone from the stack at the next start. */
    public void close() {
        closed = true;
        ghostWorker.removeCallbacksAndMessages(null);
        compWorker.removeCallbacksAndMessages(null);
        ghostThread.quit();
        compThread.quit();
    }

    // ---------------------------------------------------------------- ghost thread

    private final Runnable ghostSync = new Runnable() {
        public void run() {
            try {
                if (!ghostRestored) {
                    restoreGhost();
                    ghostRestored = true;
                }
                boolean changed = false;
                while (!closed) {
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
                        Logger.i("ghost: starting again from the first layer");
                        ghostComp = ghostPrev = null;
                        ghostIds = new int[0];
                        ghostPrevIds = null;
                        changed = true;
                    }
                }
                if (changed && !closed)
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
            post(null, 0);
            return;
        }
        long t0 = SystemClock.elapsedRealtime();
        int[] px = new int[gw * gh];
        Blend.toArgb(ghostComp, gw * gh, Blend.output(Stack.shoulder(layers, ghostIds.length)), px);
        Bitmap b = Bitmap.createBitmap(px, gw, gh, Bitmap.Config.ARGB_8888);
        Logger.d("ghost: " + ghostIds.length + " layers published in " + (SystemClock.elapsedRealtime() - t0) + " ms");
        post(b, ghostIds.length);
    }

    private void post(final Bitmap b, final int layers) {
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

    /** At start: the ghost of a resumed stack, from the working composites on the card (no re-decoding). */
    private void restoreGhost() throws IOException {
        synchronized (slotLock) {
            int[] ids = stack.curIds(), prevIds = stack.prevIds();
            int w = stack.width(), h = stack.height();
            if (ids.length == 0 || w == 0)
                return;
            long t0 = SystemClock.elapsedRealtime();
            gw = w / 2;
            gh = h / 2;
            ghostComp = readHalf(stack.slotFile(stack.curSlot()), w, h);
            ghostIds = ids;
            if (prevIds != null) {
                ghostPrev = prevIds.length == 0 ? null : readHalf(stack.slotFile(stack.prevSlot()), w, h);
                ghostPrevIds = prevIds;
            }
            Logger.i("ghost restored from the card: " + ids.length + " layers"
                    + (prevIds == null ? "" : ", undo " + prevIds.length) + " in "
                    + (SystemClock.elapsedRealtime() - t0) + " ms");
        }
    }

    private char[] readHalf(File f, int w, int h) throws IOException {
        char[] half = new char[(w / 2) * (h / 2) * 3];
        char[] strip = new char[w * STRIP * 3];
        byte[] bytes = new byte[strip.length * 2];
        InputStream in = new BufferedInputStream(new FileInputStream(f), 1 << 16);
        try {
            for (int y = 0; y < h; y += STRIP) {
                int rows = Math.min(STRIP, h - y);
                readStrip(in, bytes, strip, w * rows * 3);
                Blend.half(strip, w, rows, half, (y / 2) * (w / 2) * 3);
            }
        } finally {
            in.close();
        }
        return half;
    }

    // ---------------------------------------------------------------- composite thread

    private final Runnable compSync = new Runnable() {
        public void run() {
            try {
                while (!closed) {
                    Stack.Layer[] layers = stack.snapshot();
                    int[] cur = stack.curIds(), prev = stack.prevIds();
                    if (Stack.isPrefix(cur, layers)) {
                        if (cur.length < layers.length) {
                            if (!compBlend(layers, cur.length + 1))
                                break;
                            progress();
                            continue;
                        }
                        if (stack.saveRequested() && layers.length > 0) {
                            saveJpeg(layers);
                            continue;
                        }
                        if (layers.length == 0)
                            synchronized (slotLock) {
                                stack.deleteSlotFiles();  // a deleted stack's working files (Trash after centre)
                            }
                        break;
                    } else if (prev != null && Stack.isPrefix(prev, layers)) {
                        synchronized (slotLock) {
                            stack.commitUndo();
                        }
                        Logger.i("composite: undo to " + prev.length + " layers (" + stack.describe() + ")");
                        progress();
                    } else {
                        Logger.i("composite: starting again from the first layer");
                        synchronized (slotLock) {
                            stack.resetComposite();
                        }
                    }
                }
            } catch (OutOfMemoryError e) {
                Logger.e("composite: out of memory", e);
                stack.cancelSave();  // never leave the shutter blocked by a save that failed
                error("Out of memory building the composite.");
            } catch (Throwable t) {
                Logger.e("composite sync failed", t);
                stack.cancelSave();
                error("Composite failed: " + t.getMessage());
            }
        }
    };

    /**
     * Blends layer n (1-based) into the working composite, strip by strip: the current composite's strip from its
     * slot file, the layer's preview strip from a region decoder, the result into a free slot. Then commits it, unless
     * the layers changed meanwhile (the result is dropped and the next sync starts from the stack again).
     */
    private boolean compBlend(Stack.Layer[] layers, int n) throws IOException {
        Stack.Layer layer = layers[n - 1];
        long t0 = SystemClock.elapsedRealtime();
        byte[] jpeg = CardImages.previewBytes(layer.file);
        if (jpeg == null) {
            error("Layer " + n + ": its picture could not be read.");
            return false;
        }
        BitmapRegionDecoder dec = BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.length, false);
        try {
            int w = dec.getWidth(), h = dec.getHeight();
            if (n == 1) {
                stack.setSize(w, h);
            } else if (w != stack.width() || h != stack.height()) {
                error("Layer " + n + " is " + w + "x" + h + ", the stack " + stack.width() + "x" + stack.height() + ".");
                return false;
            }
            synchronized (slotLock) {
                int curSlot = stack.curSlot();
                int slot = stack.freeSlot();
                File outFile = stack.slotFile(slot);
                outFile.getParentFile().mkdirs();
                InputStream in = n > 1 ? new BufferedInputStream(new FileInputStream(stack.slotFile(curSlot)), 1 << 16)
                        : null;
                FileOutputStream fos = new FileOutputStream(outFile);
                OutputStream out = new BufferedOutputStream(fos, 1 << 16);
                long tDecode = 0, tBlend = 0, tIo = 0;
                try {
                    char[] comp = new char[w * STRIP * 3];
                    byte[] bytes = new byte[comp.length * 2];
                    int[] px = new int[w * STRIP];
                    android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                    o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                    Rect r = new Rect();
                    for (int y = 0; y < h; y += STRIP) {
                        if (closed)
                            return false;  // not committed: redone at the next start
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
                        tDecode += b - a;
                        tBlend += d - c;
                        tIo += (c - b) + (SystemClock.elapsedRealtime() - d);
                    }
                    out.flush();
                    fos.getFD().sync();
                } finally {
                    out.close();
                    if (in != null)
                        in.close();
                }
                boolean ok = stack.commit(slot, Stack.ids(layers, n));
                Logger.i("composite: layer " + n + " " + Blend.NAMES[layer.mode] + " " + w + "x" + h + " -> slot "
                        + slot + (ok ? "" : " (dropped: the layers changed)") + " in "
                        + (SystemClock.elapsedRealtime() - t0) + " ms (decode " + tDecode + ", blend " + tBlend
                        + ", card " + tIo + ")");
                return ok;
            }
        } finally {
            dec.recycle();
        }
    }

    /**
     * Writes the current composite as a JPEG to MULTIEXP/<mode>/, strip by strip (JpegWriter: no full-size Bitmap; the 7 MB
     * one Bitmap.compress needs did not fit the 24 MB heap, 0.4.0), then clears the stack.
     */
    private void saveJpeg(Stack.Layer[] layers) throws IOException {
        long t0 = SystemClock.elapsedRealtime();
        int w = stack.width(), h = stack.height();
        File root = new File(Environment.getExternalStorageDirectory(), "MULTIEXP");
        File dir = new File(root, folderFor(layers));
        dir.mkdirs();
        // numbers are unique across all mode folders (and the 0.4.x files directly in MULTIEXP/)
        String[] folders = { "", "FILM", "AVERAGE", "LIGHTEN", "DARKEN", "MIXED" };
        File file = null;
        for (int i = 1; i < 100000 && file == null; i++) {
            String name = CardNames.path("", i).replace("DSC", "MEX") + ".JPG";
            boolean taken = false;
            for (String f : folders)
                taken |= new File(new File(root, f), name).exists();
            if (!taken)
                file = new File(dir, name);
        }
        if (file == null)
            throw new IOException("no free file name in " + dir);
        // Card names must be 8.3 (LEARNINGS.md): "MEX00001.JPG.TMP" failed with ENOENT (0.4.1)
        File tmp = new File(dir, file.getName().replace(".JPG", ".TMP"));
        synchronized (slotLock) {
            byte[] out8 = Blend.output(Stack.shoulder(layers, layers.length));
            char[] comp = new char[w * STRIP * 3];
            byte[] bytes = new byte[comp.length * 2];
            int[] px = new int[w * STRIP];
            InputStream in = new BufferedInputStream(new FileInputStream(stack.slotFile(stack.curSlot())), 1 << 16);
            FileOutputStream fos = new FileOutputStream(tmp);
            try {
                OutputStream out = new BufferedOutputStream(fos, 1 << 16);
                JpegWriter jpeg = new JpegWriter(out, w, h, 95);
                for (int y = 0; y < h; y += STRIP) {
                    if (closed)
                        throw new IOException("closed while saving");
                    int rows = Math.min(STRIP, h - y);
                    readStrip(in, bytes, comp, w * rows * 3);
                    Blend.toArgb(comp, w * rows, out8, px);
                    jpeg.write(px, 0, rows);
                }
                jpeg.finish();
                out.flush();
                fos.getFD().sync();
            } finally {
                fos.close();
                in.close();
            }
        }
        if (!tmp.renameTo(file))
            throw new IOException("rename " + tmp + " failed");
        StringBuilder modes = new StringBuilder();
        for (Stack.Layer l : layers)
            modes.append(' ').append(Blend.NAMES[l.mode]);
        Logger.i("saved " + file + ": " + layers.length + " layers," + modes + ", " + w + "x" + h + " in "
                + (SystemClock.elapsedRealtime() - t0) + " ms");
        synchronized (slotLock) {
            stack.clear();
        }
        final File saved = file;
        main.post(new Runnable() {
            public void run() {
                if (!closed)
                    listener.onSaved(saved);
            }
        });
    }

    /** MULTIEXP/ subfolder (8.3) of a saved stack: its blend mode, or MIXED if its layers use more than one. */
    static String folderFor(Stack.Layer[] layers) {
        for (Stack.Layer l : layers)
            if (l.mode != layers[0].mode)
                return "MIXED";
        return Blend.NAMES[layers[0].mode].toUpperCase();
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

    private void progress() {
        main.post(new Runnable() {
            public void run() {
                if (!closed)
                    listener.onProgress();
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
