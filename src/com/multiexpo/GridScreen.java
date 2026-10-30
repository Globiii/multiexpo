package com.multiexpo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.List;

/**
 * The saved stacks as a grid of previews, newest first (Fn, Saved stacks). The wheel and left/right step through
 * them, up/down a row, OK opens one full-screen (MainActivity handles the keys).
 *
 * Each preview is decoded from the save's .THM on a worker, scaled to the exact device pixels of its cell and dithered
 * for the 16-bit frame buffer like the ghost (GhostDither at full opacity), then drawn 1:1. Only the visible cells are
 * kept (about 1 MB).
 */
public class GridScreen extends FilmView {
    public static final int COLS = 4, ROWS = 3;
    private static final int TOP = 62, GAP = 14, TEXT_H = 20;

    private final Paint band = new Paint();
    private final Paint titleP = Theme.paint(Theme.AMBER, 20, Theme.MONO_BOLD);
    private final Paint infoP = Theme.paint(Theme.CREAM, 16, Theme.MONO);
    private final Paint dateP = Theme.paint(Theme.SAND, 13, Theme.MONO);
    private final Paint emptyP = Theme.paint(Theme.SAND, 18, Theme.SANS_BOLD);
    private final Paint cellP = new Paint();
    private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint exact = new Paint();
    private final RectF r = new RectF();

    private final HandlerThread thread = new HandlerThread("MultiExpoGrid");
    private final Handler worker;
    private List<SavedStacks.Entry> entries;
    private int selected, firstRow;
    /** Prepared previews by index, each for the device size in its key; and the requests on their way. */
    private final HashMap<Integer, Bitmap> thumbs = new HashMap<Integer, Bitmap>();
    private final HashMap<Integer, String> thumbKeys = new HashMap<Integer, String>();
    private final HashMap<Integer, String> pending = new HashMap<Integer, String>();
    /** Bumped when the list changes or the grid closes: results of older requests are dropped. */
    private int generation;
    /** Device-pixel rectangle of a cell's picture: left, top, width, height. */
    private final int[] dev = new int[4];

    public GridScreen(Context context) {
        super(context);
        thread.start();
        worker = new Handler(thread.getLooper());
        band.setColor(Theme.SCRIM);
        cellP.setColor(Theme.PERF);
        box.setStyle(Paint.Style.STROKE);
        box.setStrokeWidth(3);
        box.setColor(Theme.AMBER);
    }

    /** Shows the list (null: still loading) with this one selected. */
    public void setEntries(List<SavedStacks.Entry> list, int select) {
        release();
        entries = list;
        selected = list == null || list.isEmpty() ? 0 : Math.max(0, Math.min(list.size() - 1, select));
        firstRow = StackGrid.firstRow(selected, COLS, ROWS, Math.max(0, selected / COLS - ROWS + 1));
        invalidate();
    }

    public List<SavedStacks.Entry> entries() {
        return entries;
    }

    public int selected() {
        return selected;
    }

    /** Moves the selection: dx along the order, dy rows. */
    public void move(int dx, int dy) {
        if (entries == null || entries.isEmpty())
            return;
        selected = StackGrid.move(selected, entries.size(), COLS, dx, dy);
        int row = StackGrid.firstRow(selected, COLS, ROWS, firstRow);
        if (row != firstRow) {
            firstRow = row;
            dropInvisible();
        }
        invalidate();
    }

    /** Frees the previews (the grid is hidden). */
    public void release() {
        generation++;
        worker.removeCallbacksAndMessages(null);
        pending.clear();
        for (Bitmap b : thumbs.values())
            b.recycle();
        thumbs.clear();
        thumbKeys.clear();
    }

    /** Stops the worker; the view is unusable afterwards. */
    public void close() {
        release();
        thread.quit();
    }

    private void dropInvisible() {
        int from = firstRow * COLS, to = from + ROWS * COLS;
        java.util.Iterator<Integer> it = thumbs.keySet().iterator();
        while (it.hasNext()) {
            Integer i = it.next();
            if (i < from || i >= to) {
                thumbs.get(i).recycle();
                thumbKeys.remove(i);
                it.remove();
            }
        }
        generation++;
        worker.removeCallbacksAndMessages(null);
        pending.clear();
    }

    @Override
    protected void drawFilm(Canvas c) {
        int w = vw, h = vh;
        c.drawColor(Theme.BLACK);
        int n = entries == null ? 0 : entries.size();
        c.drawRect(0, 0, w, 54, band);
        c.drawText("SAVED STACKS", 16, 24, titleP);
        if (n > 0) {
            String count = (selected + 1) + " / " + n;
            c.drawText(count, w - 16 - titleP.measureText(count), 24, titleP);
            SavedStacks.Entry e = entries.get(selected);
            c.drawText(e.name() + "  ·  " + e.describe(), 16, 46, infoP);
        } else {
            c.drawText(entries == null ? "Loading..." : "", 16, 46, infoP);
        }

        int legendTop = h - Theme.LEGEND_LINE - 12;
        c.drawRect(0, legendTop, w, h, band);
        if (n > 0)
            Theme.legendAtBottom(c, 16, w - 16, h - 8, "LR|Browse", "UD|Row", "OK|Open", "MENU|Back");
        else
            Theme.legendAtBottom(c, 16, w - 16, h - 8, "MENU|Back");
        if (entries != null && n == 0) {
            String t = "No saved stacks on the card yet.";
            c.drawText(t, (w - emptyP.measureText(t)) / 2, h / 2f, emptyP);
            return;
        }
        if (n == 0)
            return;

        // cell size: 3:2 pictures, as large as fits COLS x ROWS between the bands
        float availH = legendTop - 8 - TOP, availW = w - 2 * 16;
        float picH = Math.min((availH - (ROWS - 1) * GAP) / ROWS - TEXT_H, ((availW - (COLS - 1) * GAP) / COLS) * 2 / 3);
        float picW = picH * 3 / 2;
        float left = (w - (COLS * picW + (COLS - 1) * GAP)) / 2;
        float s = Theme.H_SCALE;
        for (int k = 0; k < ROWS * COLS; k++) {
            int i = firstRow * COLS + k;
            if (i >= n)
                break;
            float x = left + (k % COLS) * (picW + GAP), y = TOP + (k / COLS) * (picH + TEXT_H + GAP);
            dev[0] = Math.round(x * s);
            dev[1] = Math.round(y);
            dev[2] = Math.round((x + picW) * s) - dev[0];
            dev[3] = Math.round(y + picH) - dev[1];
            String key = dev[2] + "x" + dev[3];
            Bitmap b = thumbs.get(i);
            if (b != null && key.equals(thumbKeys.get(i))) {
                c.save();
                c.scale(1 / s, 1f);  // undo FilmView's squeeze: device pixel for pixel
                c.drawBitmap(b, dev[0], dev[1], exact);
                c.restore();
            } else {
                c.drawRect(x, y, x + picW, y + picH, cellP);
                if (!key.equals(pending.get(i)) && dev[2] > 0 && dev[3] > 0)
                    request(i, entries.get(i), key, dev[2], dev[3]);
            }
            SavedStacks.Entry e = entries.get(i);
            String d = StackGrid.shortDate(e.date);
            String label = (d.length() > 0 ? d : e.name()) + (e.layers > 0 ? "  x" + e.layers : "");
            c.drawText(label, x + 2, y + picH + 15, dateP);
            if (i == selected) {
                r.set(x - 5, y - 5, x + picW + 5, y + picH + TEXT_H + 1);
                c.drawRect(r, box);
            }
        }
    }

    /** Loads, scales and dithers one preview on the worker. */
    private void request(final int index, final SavedStacks.Entry e, final String key, final int dw, final int dh) {
        pending.put(index, key);
        final int gen = generation;
        worker.post(new Runnable() {
            public void run() {
                long t0 = SystemClock.elapsedRealtime();
                final Bitmap out = prepare(e, dw, dh);
                if (out != null)
                    Logger.d("grid: " + e.jpg.getName() + " " + dw + "x" + dh + " in "
                            + (SystemClock.elapsedRealtime() - t0) + " ms");
                post(new Runnable() {
                    public void run() {
                        if (gen != generation || !key.equals(pending.get(index))) {
                            if (out != null)
                                out.recycle();
                            return;
                        }
                        pending.remove(index);
                        if (out == null)
                            return;  // stays an empty cell; not asked again until the grid reopens
                        Bitmap old = thumbs.put(index, out);
                        if (old != null)
                            old.recycle();
                        thumbKeys.put(index, key);
                        invalidate();
                    }
                });
            }
        });
    }

    private static Bitmap prepare(SavedStacks.Entry e, int dw, int dh) {
        Bitmap src = SavedStacks.load(e.jpg, dw);
        if (src == null)
            return null;
        try {
            // fill the cell (3:2) keeping the aspect ratio: crop a 16:9 or 4:3 save in the middle
            int sw = src.getWidth(), sh = src.getHeight();
            int cw = sw, ch = sw * dh / dw;
            if (ch > sh) {
                ch = sh;
                cw = sh * dw / dh;
            }
            Bitmap crop = Bitmap.createBitmap(src, (sw - cw) / 2, (sh - ch) / 2, cw, ch);
            Bitmap scaled = Bitmap.createScaledBitmap(crop, dw, dh, true);
            int[] px = new int[dw * dh];
            scaled.getPixels(px, 0, dw, 0, 0, dw, dh);
            if (scaled != crop)
                scaled.recycle();
            if (crop != src)
                crop.recycle();
            GhostDither.render(px, dw, dh, 15, px);
            Bitmap out = Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888);
            out.copyPixelsFromBuffer(IntBuffer.wrap(px));  // raw: R,G,B,A bytes as rendered
            return out;
        } catch (OutOfMemoryError oom) {
            Logger.e("out of memory preparing the grid preview of " + e.jpg, oom);
            return null;
        } finally {
            src.recycle();
        }
    }
}
