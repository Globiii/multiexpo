package com.multiexpo;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.TextView;

/**
 * The look of the app (0.9.0, design/redesign-concept.html): near-black ground, rounded cards one step lighter, light
 * text, one mint accent, orange for warnings. Solid colours only, each channel a multiple of 17: the frame buffer is
 * 16-bit (RGBA4444) on every screen, because live view runs under all of them, and these 16 levels are the ones that
 * arrive unchanged. No translucency, shadows or gradients (they band). Built-in typefaces only.
 */
public final class Theme {
    private Theme() {}

    public static final int GROUND = Color.rgb(17, 17, 17);
    public static final int CARD = Color.rgb(34, 34, 34);
    /** Progress bar tracks. */
    public static final int TRACK = Color.rgb(51, 51, 51);
    /** Outlines: key chips, buttons that are not chosen. */
    public static final int LINE = Color.rgb(102, 102, 102);
    public static final int TEXT = Color.rgb(238, 238, 238);
    /** Secondary text. */
    public static final int SOFT = Color.rgb(204, 204, 204);
    /** Labels and hints. */
    public static final int MUTED = Color.rgb(170, 170, 170);
    public static final int ACCENT = Color.rgb(102, 238, 187);
    public static final int WARN = Color.rgb(255, 187, 119);
    public static final int DANGER = Color.rgb(255, 170, 170);

    /**
     * Horizontal squeeze for the display in use. The app draws on a 640x480 (4:3) frame buffer; the viewfinder is
     * 4:3 but the a6500's rear panel is 16:9, so everything drawn there comes out 1.33x wide. Custom views draw
     * into a virtual width of getWidth() / H_SCALE and scale the canvas by H_SCALE. Set by Screen.update().
     */
    public static volatile float H_SCALE = 1f;

    public static final Typeface SANS = Typeface.SANS_SERIF;
    public static final Typeface SANS_BOLD = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);

    public static Paint paint(int color, float textSize, Typeface face) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setTextSize(textSize);
        p.setTypeface(face);
        return p;
    }

    // drawing helpers: main thread only (they share these)
    private static final Paint FILL = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint STROKE = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF RECT = new RectF();
    private static final Path PATH = new Path();
    static {
        STROKE.setStyle(Paint.Style.STROKE);
    }

    /** A filled rounded rectangle: the cards, pills and bars everything sits on. */
    public static void card(Canvas c, float left, float top, float right, float bottom, float radius, int color) {
        FILL.setColor(color);
        RECT.set(left, top, right, bottom);
        c.drawRoundRect(RECT, radius, radius, FILL);
    }

    /** A rounded outline, drawn inside the rectangle. */
    public static void outline(Canvas c, float left, float top, float right, float bottom, float radius, float width,
            int color) {
        STROKE.setColor(color);
        STROKE.setStrokeWidth(width);
        float h = width / 2;
        RECT.set(left + h, top + h, right - h, bottom - h);
        c.drawRoundRect(RECT, radius, radius, STROKE);
    }

    /** A small filled triangle centred at (cx, cy) pointing left (-1, 0), right (1, 0), up (0, -1) or down (0, 1). */
    public static void triangle(Canvas c, float cx, float cy, int dx, int dy, int color) {
        FILL.setColor(color);
        Path t = PATH;  // reused: no garbage from drawing
        t.reset();
        float a = 5;
        if (dx != 0) {
            t.moveTo(cx + a * dx, cy);
            t.lineTo(cx - a * dx, cy - a);
            t.lineTo(cx - a * dx, cy + a);
        } else {
            t.moveTo(cx, cy + a * dy);
            t.lineTo(cx - a, cy - a * dy);
            t.lineTo(cx + a, cy - a * dy);
        }
        t.close();
        c.drawPath(t, FILL);
    }

    /** Words onto lines no wider than width. */
    public static java.util.List<String> wrap(String text, float width, Paint p) {
        java.util.ArrayList<String> lines = new java.util.ArrayList<String>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (word.length() == 0)
                continue;
            String tryLine = line.length() == 0 ? word : line + " " + word;
            if (line.length() > 0 && p.measureText(tryLine) > width) {
                lines.add(line.toString());
                line.setLength(0);
                line.append(word);
            } else {
                line.setLength(0);
                line.append(tryLine);
            }
        }
        if (line.length() > 0)
            lines.add(line.toString());
        return lines;
    }

    /** The message pill: light text on a card with a thin outline. */
    public static void pill(TextView t) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(GROUND);
        bg.setStroke(1, LINE);
        bg.setCornerRadius(14);
        t.setBackgroundDrawable(bg);
        t.setTypeface(SANS);
        t.setTextColor(TEXT);
        t.setGravity(Gravity.CENTER);
    }

    private static final Paint KEY = paint(TEXT, 13, SANS_BOLD), ACTION = paint(SOFT, 15, SANS);
    private static final Paint KEY_SMALL = paint(TEXT, 11, SANS_BOLD), ACTION_SMALL = paint(SOFT, 12, SANS);
    /** Height of one legend line. */
    public static final int LEGEND_LINE = 28;
    /** Height of one line of the compact legend (legendGrid). */
    public static final int LEGEND_LINE_SMALL = 24;

    /**
     * The button legend: each item "KEY|What it does" as an outlined key chip and the action beside it. "LR" and "UD"
     * draw left/right and up/down arrows (the camera's fonts may lack the arrow glyphs). Items wrap onto a new line
     * (LEGEND_LINE lower) when they would pass right. The chips reach from 16 above the baseline to 5 below it.
     * @return the number of lines used
     */
    public static int legend(Canvas c, float left, float right, float baseline, String... items) {
        return legend(c, left, right, baseline, false, items);
    }

    private static int legend(Canvas c, float left, float right, float baseline, boolean small, String... items) {
        Paint keyP = small ? KEY_SMALL : KEY, actionP = small ? ACTION_SMALL : ACTION;
        float x = left;
        int lines = 1;
        for (String item : items) {
            float kw = keyWidth(item, small);
            String action = item.substring(item.indexOf('|') + 1);
            float width = kw + 6 + actionP.measureText(action) + 18;
            if (x > left && x + width - 18 > right) {
                x = left;
                baseline += small ? LEGEND_LINE_SMALL : LEGEND_LINE;
                lines++;
            }
            if (c != null) {  // null: only count the lines
                float up = small ? 13 : 16, down = small ? 4 : 5;
                outline(c, x, baseline - up, x + kw, baseline + down, 5, 1.5f, LINE);
                if (item.startsWith("LR|") || item.startsWith("UD|")) {
                    boolean lr = item.startsWith("LR|");
                    float cy = baseline - (up - down) / 2;
                    // side by side, also up and down: they would not fit above each other in the chip
                    triangle(c, x + kw / 2 - 7, cy, lr ? -1 : 0, lr ? 0 : -1, TEXT);
                    triangle(c, x + kw / 2 + 7, cy, lr ? 1 : 0, lr ? 0 : 1, TEXT);
                } else {
                    c.drawText(item.substring(0, item.indexOf('|')), x + (small ? 6 : 7), baseline, keyP);
                }
                c.drawText(action, x + kw + 6, baseline, actionP);
            }
            x += width;
        }
        return lines;
    }

    private static float keyWidth(String item, boolean small) {
        if (item.startsWith("LR|") || item.startsWith("UD|"))
            return 34;
        return (small ? KEY_SMALL : KEY).measureText(item.substring(0, item.indexOf('|'))) + (small ? 12 : 14);
    }

    /**
     * The compact legend as a grid: every column as wide as the widest item, the block centred between left and
     * right. Four columns if they fit, else two; rows LEGEND_LINE_SMALL apart. c null: only count the rows.
     * @return the number of rows
     */
    public static int legendGrid(Canvas c, float left, float right, float baseline, String... items) {
        float itemW = 0;
        for (String item : items)
            itemW = Math.max(itemW, keyWidth(item, true) + 6
                    + ACTION_SMALL.measureText(item.substring(item.indexOf('|') + 1)));
        int cols = 4;
        float gap = Math.min(20, (right - left - cols * itemW) / (cols - 1));
        if (gap < 6) {
            cols = 2;
            gap = Math.min(20, right - left - cols * itemW);
        }
        float x0 = left + (right - left - cols * itemW - (cols - 1) * gap) / 2;
        if (c != null)
            for (int i = 0; i < items.length; i++)
                legend(c, x0 + (i % cols) * (itemW + gap), right + 100, baseline + (i / cols) * LEGEND_LINE_SMALL,
                        true, items[i]);
        return (items.length + cols - 1) / cols;
    }

    /** Width of a one-line legend (no wrapping). */
    public static float legendWidth(String... items) {
        float w = 0;
        for (String item : items)
            w += keyWidth(item, false) + 6 + ACTION.measureText(item.substring(item.indexOf('|') + 1)) + 18;
        return Math.max(0, w - 18);
    }

    /** The legend with its last line's baseline at bottom (it grows upwards when it wraps). */
    public static void legendAtBottom(Canvas c, float left, float right, float bottom, String... items) {
        int lines = legend(null, left, right, 0, items);
        legend(c, left, right, bottom - (lines - 1) * LEGEND_LINE, items);
    }
}
