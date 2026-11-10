package com.multiexpo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import java.nio.IntBuffer;

/**
 * The ghost: a screen-sized copy of the image so far, drawn semi-transparently over live view so the next shot can be
 * lined up. The image is fitted into the screen keeping its aspect ratio and centred, which is how the camera places
 * live view (camera-tested 0.3.1/0.3.2: lines up on both displays). Drawn unrotated, as the sensor saw it, whatever the
 * EXIF orientation says, because live view is never rotated either.
 *
 * The frame buffer is 16-bit (RGBA4444) on this screen, so the ghost is prepared for it (GhostDither) on a worker
 * thread: scaled to the exact device pixels it covers, alpha and colours on 4-bit levels with dithering, and drawn 1:1
 * without filtering. Until that is ready (after a new image, opacity change or display switch) the plain scaled image
 * is drawn.
 */
public class GhostView extends FilmView {
    private final Paint plain = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint exact = new Paint();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    /** Guards bitmap against being recycled while the worker scales it. */
    private final Object lock = new Object();
    private final HandlerThread thread = new HandlerThread("MultiExpoGhost");
    private final Handler worker;
    private Bitmap bitmap;
    /**
     * bitmap prepared for the frame buffer, the key (size, image) it was prepared for and the alpha level it has now.
     * The alpha is not part of the key: another opacity only rewrites the alpha bytes (setPreparedAlpha).
     */
    private Bitmap prepared;
    private String preparedKey, pendingKey;
    private int preparedAlpha;
    private int generation;
    private int opacity = 50;
    private String loggedPlacement;
    /** Device-pixel rectangle of the ghost: left, top, width, height (deviceRect()). */
    private final int[] dev = new int[4];

    public GhostView(Context context) {
        super(context);
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    /** Takes ownership of b (the previous bitmap is recycled); null clears the ghost. */
    public void setBitmap(Bitmap b) {
        synchronized (lock) {
            if (bitmap != null && bitmap != b)
                bitmap.recycle();
            bitmap = b;
        }
        generation++;
        dropPrepared();
        loggedPlacement = null;
        invalidate();
    }

    /** A copy of the current picture (for the finish screen and the review), or null. */
    public Bitmap copyBitmap() {
        synchronized (lock) {
            if (bitmap == null || bitmap.isRecycled())
                return null;
            try {
                // 16-bit: half the memory, and no loss on a frame buffer with 4 bits a channel (0.9.1: this copy
                // ran out of memory next to a running save)
                return bitmap.copy(Bitmap.Config.RGB_565, false);
            } catch (OutOfMemoryError e) {
                Logger.e("out of memory copying the ghost", e);
                return null;
            }
        }
    }

    /** Stops the worker and frees the bitmaps; the view is unusable afterwards. */
    public void close() {
        worker.removeCallbacksAndMessages(null);
        thread.quit();
        setBitmap(null);
    }

    /** @param percent 0..100 */
    public void setOpacity(int percent) {
        opacity = percent;
        plain.setAlpha(Math.round(percent * 255 / 100f));
        invalidate();
    }

    private void dropPrepared() {
        if (prepared != null)
            prepared.recycle();
        prepared = null;
        preparedKey = null;
    }

    @Override
    protected void drawFilm(Canvas c) {
        if (bitmap == null || bitmap.isRecycled())
            return;
        int bw = bitmap.getWidth(), bh = bitmap.getHeight();
        float scale = Math.min(vw / (float) bw, vh / (float) bh);
        float w = bw * scale, h = bh * scale;
        dst.set((vw - w) / 2, (vh - h) / 2, (vw + w) / 2, (vh + h) / 2);
        logPlacement(bw, bh);

        float s = Theme.H_SCALE;
        deviceRect(s);
        int alpha = GhostDither.alphaLevel(opacity);
        String key = dev[2] + "x" + dev[3] + " g" + generation;
        if (prepared != null && key.equals(preparedKey) && preparedAlpha != alpha)
            setPreparedAlpha(alpha);
        if (prepared != null && key.equals(preparedKey)) {
            c.save();
            c.scale(1 / s, 1f);  // undo FilmView's squeeze: draw device pixel for pixel
            c.drawBitmap(prepared, dev[0], dev[1], exact);
            c.restore();
            return;
        }
        if (!key.equals(pendingKey) && dev[2] > 0 && dev[3] > 0)
            prepare(key, dev[2], dev[3], alpha, generation);
        src.set(0, 0, bw, bh);
        c.drawBitmap(bitmap, src, dst, plain);  // until the prepared ghost is ready
    }

    /** Prepares the ghost on the worker; the result is used only if nothing changed meanwhile. */
    private void prepare(final String key, final int dw, final int dh, final int alpha, final int gen) {
        pendingKey = key;
        worker.removeCallbacksAndMessages(null);  // an older request is no longer wanted
        worker.post(new Runnable() {
            public void run() {
                long t0 = SystemClock.elapsedRealtime();
                int[] px;
                try {
                    px = new int[dw * dh];
                    synchronized (lock) {
                        if (bitmap == null || bitmap.isRecycled())
                            return;
                        Bitmap scaled = Bitmap.createScaledBitmap(bitmap, dw, dh, true);
                        scaled.getPixels(px, 0, dw, 0, 0, dw, dh);
                        if (scaled != bitmap)
                            scaled.recycle();
                    }
                    long t1 = SystemClock.elapsedRealtime();
                    GhostDither.render(px, dw, dh, alpha, px);
                    long t2 = SystemClock.elapsedRealtime();
                    final Bitmap out = Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888);
                    out.copyPixelsFromBuffer(IntBuffer.wrap(px));  // raw: R,G,B,A bytes as rendered
                    Logger.d("ghost prepared " + dw + "x" + dh + " alpha " + alpha + "/15: scale " + (t1 - t0)
                            + " ms, dither " + (t2 - t1) + " ms, total " + (SystemClock.elapsedRealtime() - t0) + " ms");
                    post(new Runnable() {
                        public void run() {
                            if (gen != generation || !key.equals(pendingKey)) {
                                out.recycle();  // the image or the settings changed meanwhile
                                return;
                            }
                            dropPrepared();
                            prepared = out;
                            preparedKey = key;
                            preparedAlpha = alpha;
                            pendingKey = null;
                            invalidate();
                        }
                    });
                } catch (OutOfMemoryError e) {
                    Logger.e("out of memory preparing the ghost", e);
                }
            }
        });
    }

    /** Another opacity for the prepared ghost, in place; if memory is short it is prepared again instead. */
    private void setPreparedAlpha(int alpha) {
        long t0 = SystemClock.elapsedRealtime();
        try {
            int[] px = new int[prepared.getWidth() * prepared.getHeight()];
            IntBuffer buf = IntBuffer.wrap(px);
            prepared.copyPixelsToBuffer(buf);  // raw, as copyPixelsFromBuffer wrote them
            GhostDither.setAlpha(px, px.length, alpha);
            buf.rewind();
            prepared.copyPixelsFromBuffer(buf);
            preparedAlpha = alpha;
            Logger.d("ghost alpha " + alpha + "/15 in " + (SystemClock.elapsedRealtime() - t0) + " ms");
        } catch (OutOfMemoryError e) {
            Logger.e("out of memory changing the ghost's opacity", e);
            dropPrepared();
        }
    }

    /**
     * The ghost's rectangle in device pixels, into dev: the image fitted and centred in the virtual frame (as drawFilm
     * places it), then squeezed by H_SCALE as FilmView does on the 16:9 panel.
     */
    private void deviceRect(float s) {
        int bw = bitmap.getWidth(), bh = bitmap.getHeight();
        int vwNow = Math.round(getWidth() / s), vhNow = getHeight();
        float scale = Math.min(vwNow / (float) bw, vhNow / (float) bh);
        float w = bw * scale, h = bh * scale;
        dev[0] = Math.round((vwNow - w) / 2 * s);
        dev[1] = Math.round((vhNow - h) / 2);
        dev[2] = Math.round((vwNow + w) / 2 * s) - dev[0];
        dev[3] = Math.round((vhNow + h) / 2) - dev[1];
    }

    private void logPlacement(int bw, int bh) {
        String placement = bw + "x" + bh + " -> [" + Math.round(dst.left) + "," + Math.round(dst.top) + "]-["
                + Math.round(dst.right) + "," + Math.round(dst.bottom) + "] in " + vw + "x" + vh
                + " (H_SCALE " + Theme.H_SCALE + ")";
        if (!placement.equals(loggedPlacement)) {
            loggedPlacement = placement;
            Logger.d("ghost " + placement);
        }
    }
}
