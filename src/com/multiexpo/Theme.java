package com.multiexpo;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.TextView;

/**
 * The look of the app: film stock meets camera LCD. Warm black, film cream, one amber accent; monospace figures,
 * bold sans names; sprocket holes and edge markings drawn with plain shapes (fast on the camera's CPU, and only
 * colours that survive the 16-bit frame buffer of the shooting screen). Built-in typefaces only.
 */
public final class Theme {
    private Theme() {}

    public static final int BLACK = Color.rgb(20, 17, 15);
    public static final int DEEP = Color.rgb(13, 11, 10);       // contact sheet film base
    public static final int CREAM = Color.rgb(239, 230, 210);
    public static final int SAND = Color.rgb(185, 173, 151);    // secondary text
    public static final int DUST = Color.rgb(122, 111, 98);     // hints, labels
    public static final int PERF = Color.rgb(42, 36, 31);       // sprocket holes on black
    public static final int PERF_TEXT = Color.rgb(84, 75, 66);  // quiet print, like text on a film's rebate
    public static final int AMBER = Color.rgb(232, 163, 61);
    public static final int RED = Color.rgb(200, 70, 43);
    /** Translucent black behind text over live view. */
    public static final int SCRIM = Color.argb(210, 20, 17, 15);

    /**
     * Horizontal squeeze for the display in use. The app draws on a 640x480 (4:3) frame buffer; the viewfinder is
     * 4:3 but the a6500's rear panel is 16:9, so everything drawn there comes out 1.33x wide. Custom views draw
     * into a virtual width of getWidth() / H_SCALE and scale the canvas by H_SCALE. Set by Screen.update().
     */
    public static volatile float H_SCALE = 1f;

    public static final Typeface MONO = Typeface.MONOSPACE;
    public static final Typeface MONO_BOLD = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
    public static final Typeface SANS_BOLD = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);

    /** The band colour of a brand's film box. */
    public static int brandColor(String brand) {
        if (brand == null)
            return AMBER;
        if (brand.startsWith("Kodak"))
            return Color.rgb(242, 183, 5);
        if (brand.startsWith("Fuji"))
            return Color.rgb(46, 139, 87);
        if (brand.startsWith("Ilford"))
            return Color.rgb(230, 230, 230);
        if (brand.startsWith("Cine"))
            return Color.rgb(200, 50, 45);
        if (brand.startsWith("Other"))
            return Color.rgb(196, 64, 64);
        if (brand.startsWith("Leica"))
            return Color.rgb(204, 0, 0);
        if (brand.startsWith("Sony"))
            return Color.rgb(160, 160, 170);
        return AMBER;
    }

    public static Paint paint(int color, float textSize, Typeface face) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setTextSize(textSize);
        p.setTypeface(face);
        return p;
    }

    /** Sprocket holes, about the proportions of 35 mm film: wider than tall, slightly rounded, evenly spaced. */
    public static final int PERF_W = 22, PERF_H = 16, PERF_STEP = 36;
    /** Distance from the screen edge to a top or bottom row of holes. */
    public static final int PERF_MARGIN = 10;

    /** A row of sprocket holes across the width, top edge at y. */
    public static void perforations(Canvas c, float y, float width, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        android.graphics.RectF r = new android.graphics.RectF();
        int n = (int) ((width - PERF_W) / PERF_STEP) + 1;
        float x = (width - ((n - 1) * PERF_STEP + PERF_W)) / 2;  // centred, the same gap at both ends
        for (int i = 0; i < n; i++, x += PERF_STEP) {
            r.set(x, y, x + PERF_W, y + PERF_H);
            c.drawRoundRect(r, 3, 3, p);
        }
    }

    /** Height of a top or bottom row of holes including its margins: content starts below / ends above this. */
    public static final int EDGE = PERF_MARGIN + PERF_H + 10;

    /** Top and bottom rows of holes framing a screen. */
    public static void filmEdges(Canvas c, float width, float height, int color) {
        perforations(c, PERF_MARGIN, width, color);
        perforations(c, height - PERF_MARGIN - PERF_H, width, color);
    }

    /** A small right-pointing triangle, the film counter's frame mark. */
    public static void frameMark(Canvas c, float x, float baseline, float size, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        Path t = new Path();
        t.moveTo(x, baseline - size);
        t.lineTo(x + size * 0.8f, baseline - size / 2);
        t.lineTo(x, baseline);
        t.close();
        c.drawPath(t, p);
    }

    /** Text panel: cream monospace on black. */
    public static TextView panel(TextView t, int textSizeSp) {
        t.setTypeface(MONO);
        t.setTextSize(textSizeSp);
        t.setTextColor(CREAM);
        t.setBackgroundColor(BLACK);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    /** The message pill: amber text, amber hairline, on the scrim. */
    public static void pill(TextView t) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(SCRIM);
        bg.setStroke(1, AMBER);
        bg.setCornerRadius(3);
        t.setBackgroundDrawable(bg);
        t.setTypeface(MONO);
        t.setTextColor(AMBER);
        t.setGravity(Gravity.CENTER);
    }

    private static final Paint LEGEND_KEY = paint(AMBER, 15, MONO_BOLD);
    private static final Paint LEGEND_TEXT = paint(CREAM, 17, Typeface.SANS_SERIF);
    private static final Paint LEGEND_BOX = new Paint(Paint.ANTI_ALIAS_FLAG);
    static {
        LEGEND_BOX.setStyle(Paint.Style.STROKE);
        LEGEND_BOX.setStrokeWidth(2);
        LEGEND_BOX.setColor(AMBER);
    }
    /** Height of one legend line. */
    public static final int LEGEND_LINE = 32;

    /**
     * The button legend: each item "KEY|What it does" as an amber key chip and the action in cream. "LR" and "UD"
     * draw left/right and up/down arrows (the camera's fonts may lack the arrow glyphs). Items wrap onto a new line
     * (LEGEND_LINE lower) when they would pass right.
     * @return the number of lines used
     */
    public static int legend(Canvas c, float left, float right, float baseline, String... items) {
        float x = left;
        int lines = 1;
        for (String item : items) {
            int bar = item.indexOf('|');
            String key = bar < 0 ? item : item.substring(0, bar);
            String action = bar < 0 ? "" : item.substring(bar + 1);
            boolean arrows = key.equals("LR") || key.equals("UD");
            float kw = arrows ? 30 : LEGEND_KEY.measureText(key) + 12;
            float width = kw + 8 + LEGEND_TEXT.measureText(action) + 22;
            if (x > left && x + width - 22 > right) {
                x = left;
                baseline += LEGEND_LINE;
                lines++;
            }
            if (c != null) {  // null: only count the lines
                c.drawRoundRect(new android.graphics.RectF(x, baseline - 18, x + kw, baseline + 6), 3, 3, LEGEND_BOX);
                if (arrows)
                    arrowPair(c, x + kw / 2, baseline - 6, key.equals("LR"));
                else
                    c.drawText(key, x + 6, baseline, LEGEND_KEY);
                c.drawText(action, x + kw + 8, baseline, LEGEND_TEXT);
            }
            x += width;
        }
        return lines;
    }

    /**
     * The legend as a grid: every column as wide as the widest item, the same gap between columns, the whole block
     * centred between left and right. Four columns if they fit, else two; rows LEGEND_LINE apart.
     * @return the number of rows
     */
    public static int legendGrid(Canvas c, float left, float right, float baseline, String... items) {
        float itemW = 0;
        for (String item : items)
            itemW = Math.max(itemW, legendWidth(item));
        // four columns, the gap shrinking from 28 down to 8 before falling back to two (the finder is narrower)
        int cols = 4;
        float gap = Math.min(28, (right - left - cols * itemW) / (cols - 1));
        if (gap < 8) {
            cols = 2;
            gap = Math.min(28, right - left - cols * itemW);
        }
        float blockW = cols * itemW + (cols - 1) * gap;
        float x0 = left + (right - left - blockW) / 2;
        int rows = (items.length + cols - 1) / cols;
        for (int i = 0; i < items.length; i++)
            legend(c, x0 + (i % cols) * (itemW + gap), right, baseline + (i / cols) * LEGEND_LINE, items[i]);
        return rows;
    }

    /** Width of a one-line legend (no wrapping). */
    public static float legendWidth(String... items) {
        float w = 0;
        for (String item : items) {
            int bar = item.indexOf('|');
            String key = bar < 0 ? item : item.substring(0, bar);
            String action = bar < 0 ? "" : item.substring(bar + 1);
            boolean arrows = key.equals("LR") || key.equals("UD");
            w += (arrows ? 30 : LEGEND_KEY.measureText(key) + 12) + 8 + LEGEND_TEXT.measureText(action) + 22;
        }
        return Math.max(0, w - 22);
    }

    /** The legend with its last line's baseline at bottom (it grows upwards when it wraps). */
    public static void legendAtBottom(Canvas c, float left, float right, float bottom, String... items) {
        int lines = legend(null, left, right, 0, items);
        legend(c, left, right, bottom - (lines - 1) * LEGEND_LINE, items);
    }

    /** Two small triangles pointing apart, centred at (cx, cy): left/right or up/down. */
    private static void arrowPair(Canvas c, float cx, float cy, boolean horizontal) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(AMBER);
        Path t = new Path();
        float a = 5, g = 2;  // half-size, gap from centre
        if (horizontal) {
            t.moveTo(cx - g, cy - a); t.lineTo(cx - g - a - 2, cy); t.lineTo(cx - g, cy + a); t.close();
            t.moveTo(cx + g, cy - a); t.lineTo(cx + g + a + 2, cy); t.lineTo(cx + g, cy + a); t.close();
        } else {
            t.moveTo(cx - a, cy - g); t.lineTo(cx, cy - g - a - 2); t.lineTo(cx + a, cy - g); t.close();
            t.moveTo(cx - a, cy + g); t.lineTo(cx, cy + g + a + 2); t.lineTo(cx + a, cy + g); t.close();
        }
        c.drawPath(t, p);
    }

    /** "28.10.26" from a camera time "2026-10-28 21:12:07", or "". */
    public static String edgeDate(String takenAt) {
        if (takenAt == null || takenAt.length() < 10)
            return "";
        return takenAt.substring(8, 10) + "." + takenAt.substring(5, 7) + "." + takenAt.substring(2, 4);
    }
}
