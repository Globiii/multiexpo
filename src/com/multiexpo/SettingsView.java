package com.multiexpo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

/**
 * The Fn panel over live view: one line per setting, the chosen line highlighted, its value between arrows.
 * Up/down choose the line, left/right change the value, Fn (or centre) closes (MainActivity handles the keys).
 */
public class SettingsView extends FilmView {
    private final Paint scrim = new Paint();
    private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint title = Theme.paint(Theme.AMBER, 18, Theme.MONO_BOLD);
    private final Paint label = Theme.paint(Theme.SAND, 19, Theme.SANS_BOLD);
    private final Paint value = Theme.paint(Theme.CREAM, 19, Theme.MONO_BOLD);
    private final Paint hint = Theme.paint(Theme.DUST, 14, Theme.MONO);
    private final RectF r = new RectF();

    private String[] labels = new String[0], values = new String[0], hints = new String[0];
    private int selected;

    public SettingsView(Context context) {
        super(context);
        scrim.setColor(Theme.SCRIM);
        box.setStyle(Paint.Style.STROKE);
        box.setStrokeWidth(2);
        box.setColor(Theme.AMBER);
    }

    /** @param hints one short explanation per line, shown under the chosen line */
    public void set(String[] labels, String[] values, String[] hints, int selected) {
        this.labels = labels;
        this.values = values;
        this.hints = hints;
        this.selected = selected;
        invalidate();
    }

    @Override
    protected void drawFilm(Canvas c) {
        int w = vw;
        float left = 60, right = w - 60, top = 70;
        float lineH = 54, bottom = top + 44 + labels.length * lineH + 30;
        c.drawRect(left, top, right, bottom, scrim);
        c.drawText("SETTINGS", left + 20, top + 30, title);
        for (int i = 0; i < labels.length; i++) {
            float y = top + 44 + i * lineH;
            if (i == selected) {
                r.set(left + 10, y, right - 10, y + lineH - 6);
                c.drawRect(r, box);
            }
            c.drawText(labels[i], left + 24, y + 30, label);
            String v = values[i];
            float vx = right - 40 - value.measureText(v);
            c.drawText(v, vx, y + 30, value);
            if (i == selected) {
                arrow(c, vx - 16, y + 24, -1);
                arrow(c, right - 26, y + 24, +1);
                c.drawText(hints[i], left + 24, y + 46, hint);
            }
        }
        Theme.legendAtBottom(c, 30, w - 30, vh - 60, "UP/DOWN|Choose", "LEFT/RIGHT|Change", "Fn|Close");
    }

    /** A small filled triangle pointing left (dir -1) or right (+1), drawn: no font glyphs needed. */
    private void arrow(Canvas c, float x, float cy, int dir) {
        android.graphics.Path p = new android.graphics.Path();
        p.moveTo(x + 5 * dir, cy);
        p.lineTo(x - 5 * dir, cy - 6);
        p.lineTo(x - 5 * dir, cy + 6);
        p.close();
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setColor(Theme.AMBER);
        c.drawPath(p, fill);
    }
}
