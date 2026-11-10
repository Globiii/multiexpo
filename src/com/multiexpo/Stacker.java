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

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Builds the stack's images on two worker threads, so live view and the keys never wait:
 *
 *  - ghost thread: blends each layer's embedded preview at 1/2 (808x540) into an in-memory linear composite and
 *    publishes it as the ghost;
 *  - full-resolution thread (background priority, so the ghost stays quick): the waiting saves, each rendered from
 *    its layers' files and written as a 24 MP JPEG strip by strip (JpegWriter, EXIF of the first layer). No working
 *    files on the card: a full-size composite kept up to date after every shot ("per layer", up to 0.7.8) cost 144 MB
 *    and about a minute of card I/O per shot, and only paid off from about 8 layers.
 *
 * Both work from the Stack alone (sync()): whatever changed (new layers, Undo, resume after power-off), the ghost
 * compares the layer ids it holds with the stack's and does what is needed. Full-resolution images are never decoded
 * whole: BitmapRegionDecoder gives STRIP rows at a time. Callbacks arrive on the main thread.
 */
public final class Stacker {
    public interface Listener {
        /**
         * A new ghost (the composite at screen size), or null for an empty stack.
         * @param burntPercent how much of a Film stack is burnt out to pure white, 0 for other stacks
         */
        void onGhost(Bitmap ghost, int layers, int burntPercent);

        /** A save moved on; percent is the running save's, -1 if none. */
        void onProgress(int percent);

        /** A save is written. */
        void onSaved(File file, int layers);

        void onError(String message);
    }

    /** Rows per strip at full resolution: 6000 x 32 is 2.3 MB of strip buffers in the 24 MB heap. */
    private static final int STRIP = 32;
    private static final int JPEG_QUALITY = 92;
    /** Rows the ghost is blended and published in at a time. */
    private static final int GHOST_BAND = 32;
    /** A save is not started with less than this free on the card (a 24 MP save is 10-15 MB, plus its extras). */
    private static final long MIN_SAVE_BYTES = 40L * 1024 * 1024;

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
    /**
     * A save failed: no second try until the app is in front again (setPaused(false)). Without this the next shot's
     * sync() retried at once, so one passing problem could use up both tries within seconds.
     */
    private volatile boolean saveHeld;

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

    /** onPause: stop after the current strip (the save goes on from there later); onResume: carry on. */
    public void setPaused(boolean p) {
        paused = p;
        if (!p) {
            saveHeld = false;
            sync();
        }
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
        // The heap is 24 MB and bitmaps live in it: the previous composite (for Undo) is kept only if there is room
        // for a second one; otherwise this layer is blended into the current composite in place (0.9.0: out of
        // memory here when the finish screen changed the blend mode).
        char[] base = n > 1 ? ghostComp : null, next;
        ghostPrev = null;  // the one before the previous goes first: at most two composites at a time
        ghostPrevIds = null;
        try {
            next = new char[w * h * 3];
            ghostPrev = ghostComp;
            ghostPrevIds = ghostIds;
        } catch (OutOfMemoryError e) {
            Logger.w("ghost: memory short, no Undo composite for layer " + n);
            next = ghostComp != null && ghostComp.length == w * h * 3 ? ghostComp : new char[w * h * 3];
        }
        int[] band = new int[w * GHOST_BAND];
        char[] strip = new char[w * GHOST_BAND * 3];
        for (int y = 0; y < h; y += GHOST_BAND) {
            int rows = Math.min(GHOST_BAND, h - y), count = w * rows, at = y * w * 3;
            b.getPixels(band, 0, w, 0, y, w, rows);
            if (base != null)
                System.arraycopy(base, at, strip, 0, count * 3);
            Blend.apply(layer.mode, n, band, count, strip);
            System.arraycopy(strip, 0, next, at, count * 3);
        }
        b.recycle();
        ghostComp = next;
        Logger.d("ghost: layer " + n + " " + Blend.NAMES[layer.mode] + " decode " + (t1 - t0) + " ms, blend "
                + (SystemClock.elapsedRealtime() - t1) + " ms");
        return true;
    }

    private void publishGhost(Stack.Layer[] layers) {
        if (ghostComp == null || ghostIds.length == 0) {
            postGhost(null, 0, 0);
            return;
        }
        long t0 = SystemClock.elapsedRealtime();
        boolean film = Stack.shoulder(layers, ghostIds.length);
        byte[] out8 = Blend.output(film);
        Bitmap b = Bitmap.createBitmap(gw, gh, Bitmap.Config.RGB_565);  // half the memory; shown at 4 bits anyway
        int[] band = new int[gw * GHOST_BAND];
        char[] strip = new char[gw * GHOST_BAND * 3];
        int white = 0;
        for (int y = 0; y < gh; y += GHOST_BAND) {  // in bands: no second full-size pixel array
            int rows = Math.min(GHOST_BAND, gh - y), count = gw * rows;
            System.arraycopy(ghostComp, y * gw * 3, strip, 0, count * 3);
            Blend.toArgb(strip, count, out8, band);
            if (film)
                white += Blend.countWhite(band, count);
            b.setPixels(band, 0, gw, 0, y, gw, rows);
        }
        int burnt = white * 100 / (gw * gh);
        Logger.d("ghost: " + ghostIds.length + " layers published in " + (SystemClock.elapsedRealtime() - t0) + " ms");
        postGhost(b, ghostIds.length, burnt);
    }

    private void postGhost(final Bitmap b, final int layers, final int burnt) {
        main.post(new Runnable() {
            public void run() {
                if (closed) {
                    if (b != null)
                        b.recycle();
                    return;
                }
                listener.onGhost(b, layers, burnt);
            }
        });
    }

    // ---------------------------------------------------------------- full-resolution thread

    private final Runnable fullSync = new Runnable() {
        public void run() {
            try {
                Stack.SaveJob job;
                while (!stopped() && !saveHeld && (job = stack.firstJob()) != null)
                    if (!runSave(job))
                        break;  // card away or full, app left, or failed once (saveHeld)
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

    /**
     * Writes a finished stack as a full-resolution JPEG to MULTIEXP/<mode>/, rendered strip by strip from the layers'
     * JPEGs (every layer's strip is decoded and blended in turn, which gives exactly what blending layer after layer
     * would, since every mode works pixel by pixel).
     * @return true to go on with the next save, false to stop for now (the job stays first in line)
     */
    private boolean runSave(Stack.SaveJob job) throws IOException {
        long t0 = SystemClock.elapsedRealtime();
        Stack.Layer[] layers = job.layers;
        int n = layers.length;
        if (cardFull()) {
            error("Card nearly full (" + freeCardBytes() / (1024 * 1024) + " MB free). The stack is saved once there "
                    + "is room.");
            return false;  // not the stack's fault: never counted towards giving it up
        }
        Logger.i("save " + job.id + ": " + n + " layers, heap " + heapMb() + ", native "
                + Debug.getNativeHeapAllocatedSize() / (1024 * 1024) + " MB");
        // an unfinished file of this save, good up to its last checkpoint: go on from there
        File partial = job.rows > 0 && job.quality == JPEG_QUALITY && job.tmp != null ? new File(job.tmp) : null;
        if (partial != null && partial.length() < job.bytes)
            partial = null;
        deleteTmpFiles(partial);  // one save at a time: any other .TMP is left from one that was interrupted
        BitmapRegionDecoder[] decs = new BitmapRegionDecoder[n];
        File tmp = null;
        boolean keepTmp = false;
        try {
            int w = 0, h = 0;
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
            Logger.d("save " + job.id + ": " + n + " decoders open in " + tOpen + " ms, native heap "
                    + Debug.getNativeHeapAllocatedSize() / (1024 * 1024) + " MB");

            int startRow = partial != null && job.rows % STRIP == 0 && job.rows < h ? job.rows : 0;
            byte[] exif = null;
            File first = CardImages.jpegFor(layers[0].file);
            if (first != null && startRow == 0) {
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
            File file;
            if (startRow > 0) {
                tmp = partial;
                file = new File(tmp.getParentFile(), tmp.getName().replace(".TMP", ".JPG"));
                Logger.i("save " + job.id + ": continuing " + tmp.getName() + " at row " + startRow + " of " + h);
            } else {
                file = freeName(root, dir);
                // Card names must be 8.3 (LEARNINGS.md): "MEX00001.JPG.TMP" failed with ENOENT (0.4.1)
                tmp = new File(dir, file.getName().replace(".JPG", ".TMP"));
            }
            // Written through a RandomAccessFile: a continued save starts writing at its checkpoint, over whatever
            // was written after it. Cutting the file there instead failed on the camera's card (0.9.0: ftruncate
            // EINVAL). The rows are the same as before, so the old bytes are simply written again.
            final RandomAccessFile raf = new RandomAccessFile(tmp, "rw");
            long tEncode = 0, tWait = 0;
            long[] times = new long[3];  // decode, blend, to sRGB: counted by the decode thread
            JpegWriter jpeg;
            StripSource source = null;
            try {
                raf.seek(startRow > 0 ? job.bytes : 0);
                OutputStream out = new BufferedOutputStream(new OutputStream() {
                    public void write(int b) throws IOException { raf.write(b); }
                    public void write(byte[] b, int off, int len) throws IOException { raf.write(b, off, len); }
                }, 1 << 16);
                jpeg = startRow > 0 ? JpegWriter.resume(out, w, h, JPEG_QUALITY, startRow)
                        : new JpegWriter(out, w, h, JPEG_QUALITY, exif);
                source = new StripSource(decs, layers, w, h, startRow, times);
                int lastPercent = -1;
                for (int y = startRow; y < h; y += STRIP) {
                    int rows = Math.min(STRIP, h - y);
                    long a = SystemClock.elapsedRealtime();
                    int[] px = source.take();
                    if (px == null) {  // the app was left
                        keepTmp = true;  // the job stays queued and goes on from its last checkpoint
                        if (y > startRow)
                            try {
                                checkpoint(job, jpeg, out, raf, tmp);
                            } catch (IOException e) {
                                Logger.w("save " + job.id + ": no checkpoint on leaving", e);
                            }
                        throw new IOException("app left while saving");
                    }
                    long b = SystemClock.elapsedRealtime();
                    jpeg.write(px, 0, rows);
                    source.giveBack(px);
                    tWait += b - a;
                    tEncode += SystemClock.elapsedRealtime() - b;
                    int percent = (int) ((long) (y + rows) * 100 / h);
                    if (percent != lastPercent) {
                        if (percent / 25 != lastPercent / 25 && lastPercent >= 0)
                            Logger.d("save " + job.id + ": " + percent + "% after "
                                    + (SystemClock.elapsedRealtime() - t0) + " ms (decode " + times[0] + ", blend "
                                    + times[1] + ", to sRGB " + times[2] + ", encode " + tEncode + ", waited "
                                    + tWait + ")");
                        if (percent / 10 != lastPercent / 10 && y + rows < h)
                            checkpoint(job, jpeg, out, raf, tmp);  // a power cut costs at most a tenth
                        lastPercent = percent;
                        progress(percent);
                    }
                }
                jpeg.finish();
                out.flush();
                if (raf.length() > raf.getFilePointer())  // cannot happen with the same rows; never leave a tail
                    throw new IOException("the unfinished file is longer than the save");
                raf.getFD().sync();
            } finally {
                if (source != null)
                    source.close();  // before the decoders it reads from are recycled
                raf.close();
            }
            long tDecode = times[0], tBlend = times[1], tOutput = times[2];
            if (!tmp.renameTo(file))
                throw new IOException("rename " + tmp + " failed");
            tmp = null;
            writeExtras(file, layers, w, h, jpeg);
            StringBuilder modes = new StringBuilder();
            for (Stack.Layer l : layers)
                modes.append(' ').append(Blend.NAMES[l.mode]);
            Logger.i("saved " + file + ": " + n + " layers," + modes + ", " + w + "x" + h + ", "
                    + file.length() / 1024 + " KB, EXIF " + (exif == null ? "none" : exif.length + " bytes") + " in "
                    + (SystemClock.elapsedRealtime() - t0) + " ms (decode " + tDecode + ", blend " + tBlend
                    + ", to sRGB " + tOutput + ", encode " + tEncode + " of which colour " + jpeg.colourMs()
                    + ", waited " + tWait + ")");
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
            keepTmp = true;  // good up to its last checkpoint, unless the save itself is at fault (below)
            if (stopped())
                return false;
            if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) {
                Logger.w("save " + job.id + ": the card went away (" + e.getMessage() + "); tried again later");
                return false;  // not the stack's fault: never counted towards giving it up
            }
            if (cardFull()) {
                error("Card full while saving. The stack is saved once there is room.");
                return false;  // nor is this
            }
            keepTmp = false;
            return saveFailed(job, e);
        } catch (OutOfMemoryError e) {
            Logger.e("save " + job.id + ": out of memory, heap " + heapMb() + ", native "
                    + Debug.getNativeHeapAllocatedSize() / (1024 * 1024) + " MB", e);
            return saveFailed(job, new IOException("out of memory"));
        } finally {
            for (BitmapRegionDecoder d : decs)
                if (d != null)
                    d.recycle();
            if (tmp != null && !keepTmp)
                tmp.delete();
        }
    }

    /** Makes the rows written so far safe on the card and records them: after a stop the save goes on from here. */
    private void checkpoint(Stack.SaveJob job, JpegWriter jpeg, OutputStream out, RandomAccessFile raf, File tmp)
            throws IOException {
        int rows = jpeg.checkpoint();
        out.flush();
        raf.getFD().sync();
        stack.checkpoint(job, tmp.getPath(), rows, raf.getFilePointer(), JPEG_QUALITY);
    }

    /**
     * Decodes and blends a save's strips on a thread of its own, one strip ahead of the encoder: the camera has four
     * cores (0.9.0 log) and decode + blend took as long as the encode, one after the other on one core. Two pixel
     * buffers go round between the two threads (free -> filled here -> ready -> encoded -> free).
     */
    private final class StripSource implements Runnable {
        private final ArrayBlockingQueue<int[]> ready = new ArrayBlockingQueue<int[]>(1);
        private final ArrayBlockingQueue<int[]> free = new ArrayBlockingQueue<int[]>(2);
        private final Thread thread = new Thread(this, "MultiExpoDecode");
        private final BitmapRegionDecoder[] decs;
        private final Stack.Layer[] layers;
        private final int w, h, startRow;
        private final long[] times;
        private volatile boolean cancelled;
        private volatile Throwable failure;

        StripSource(BitmapRegionDecoder[] decs, Stack.Layer[] layers, int w, int h, int startRow, long[] times) {
            this.decs = decs;
            this.layers = layers;
            this.w = w;
            this.h = h;
            this.startRow = startRow;
            this.times = times;
            free.add(new int[w * STRIP]);
            free.add(new int[w * STRIP]);
            thread.start();
        }

        public void run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            try {
                byte[] out8 = Blend.output(Stack.shoulder(layers, layers.length));
                char[] comp = new char[w * STRIP * 3];
                int[] px = new int[w * STRIP];
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Rect r = new Rect();
                for (int y = startRow; y < h && !cancelled; y += STRIP) {
                    int rows = Math.min(STRIP, h - y);
                    r.set(0, y, w, y + rows);
                    for (int i = 0; i < layers.length; i++) {
                        long a = SystemClock.elapsedRealtime();
                        Bitmap strip = decs[i].decodeRegion(r, o);
                        strip.getPixels(px, 0, w, 0, 0, w, rows);
                        strip.recycle();
                        long b = SystemClock.elapsedRealtime();
                        Blend.apply(layers[i].mode, i + 1, px, w * rows, comp);
                        times[0] += b - a;
                        times[1] += SystemClock.elapsedRealtime() - b;
                    }
                    int[] out = null;
                    while (out == null && !cancelled)
                        out = free.poll(200, TimeUnit.MILLISECONDS);
                    if (out == null)
                        return;
                    long a = SystemClock.elapsedRealtime();
                    Blend.toArgb(comp, w * rows, out8, out);
                    times[2] += SystemClock.elapsedRealtime() - a;
                    while (!cancelled && !ready.offer(out, 200, TimeUnit.MILLISECONDS)) {
                        // the encoder is behind: wait for it
                    }
                }
            } catch (Throwable t) {
                failure = t;
            }
        }

        /** The next strip's pixels, in order; null when the app was left. Fails with what the thread failed with. */
        int[] take() throws IOException {
            while (true) {
                if (stopped())
                    return null;
                int[] px;
                try {
                    px = ready.poll(200, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    throw new IOException("interrupted while saving");
                }
                if (px != null)
                    return px;
                Throwable t = failure;
                if (t instanceof OutOfMemoryError)
                    throw (OutOfMemoryError) t;
                if (t instanceof IOException)
                    throw (IOException) t;
                if (t != null)
                    throw new IOException("decoding failed: " + t);
                if (!thread.isAlive() && ready.isEmpty())
                    throw new IOException("the decode thread ended early");
            }
        }

        void giveBack(int[] px) {
            free.offer(px);
        }

        /** Stops the thread and waits for it: it must be gone before its decoders are recycled. */
        void close() {
            cancelled = true;
            try {
                thread.join();
            } catch (InterruptedException e) {
                // leaving anyway
            }
        }
    }

    /**
    /**
     * A save that fails twice is given up (the shots stay on the card), so one bad stack cannot block all others.
     * @return true to go on with the next save, false to stop until the app is opened again (the job stays first)
     */
    private boolean saveFailed(Stack.SaveJob job, IOException e) throws IOException {
        Logger.e("save " + job.id + " failed", e);
        progress(-1);
        if (stack.jobFailed(job) >= 2) {
            stack.jobDone(job);
            error("Saving a stack failed twice (" + e.getMessage() + "). Its shots are still on the card.");
            return true;
        }
        saveHeld = true;
        error("Saving failed (" + e.getMessage() + "). It is tried again when the app is opened again.");
        return false;
    }

    /**
     * Next to a saved composite: MEXnnnnn.THM, a 750x500 preview for the in-app viewer, and MEXnnnnn.JSN, the stack
     * record (PLAN.md: source files, blend mode per layer, date; ".JSN" because card names must be 8.3). Neither is
     * needed for the composite itself, so a failure here is only logged.
     */
    private static void writeExtras(File file, Stack.Layer[] layers, int w, int h, JpegWriter saved) {
        String base = file.getName().substring(0, file.getName().length() - 4);
        try {
            FileOutputStream fos = new FileOutputStream(new File(file.getParentFile(), base + ".THM"));
            try {
                int tw = saved.thumbWidth(), th = saved.thumbHeight();
                int[] thumb = saved.thumb();
                if (!saved.thumbComplete()) {  // the save was continued: its first rows are in no writer's preview
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = 8;
                    o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                    Bitmap b = BitmapFactory.decodeFile(file.getPath(), o);
                    tw = b.getWidth();
                    th = b.getHeight();
                    thumb = new int[tw * th];
                    b.getPixels(thumb, 0, tw, 0, 0, tw, th);
                    b.recycle();
                }
                OutputStream out = new BufferedOutputStream(fos, 1 << 16);
                JpegWriter jw = new JpegWriter(out, tw, th, 85);
                jw.write(thumb, 0, th);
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

    /** At start, with no save waiting: half-written saves go, and the working files "per layer" left (up to 0.7.8). */
    static void cleanUp() {
        deleteTmpFiles(null);
        File work = new File(Environment.getExternalStorageDirectory(), "MULTIEXP/WORK");
        File[] files = work.listFiles();
        for (int i = 0; files != null && i < files.length; i++)
            if (files[i].getName().endsWith(".RAW") && files[i].delete())
                Logger.i("deleted " + files[i] + " (a per-layer working file)");
        work.delete();  // only if it is empty now
    }

    /** @param keep a save's unfinished file that is to be continued, or null */
    static void deleteTmpFiles(File keep) {
        File root = new File(Environment.getExternalStorageDirectory(), "MULTIEXP");
        File[] dirs = root.listFiles();
        for (int i = 0; dirs != null && i < dirs.length; i++) {
            File[] files = dirs[i].isDirectory() ? dirs[i].listFiles() : null;
            for (int k = 0; files != null && k < files.length; k++)
                if (files[k].getName().endsWith(".TMP") && !files[k].equals(keep)) {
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

    /** Too little room for a save; false if the free space is unknown. */
    private static boolean cardFull() {
        long free = freeCardBytes();
        return free >= 0 && free < MIN_SAVE_BYTES;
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
