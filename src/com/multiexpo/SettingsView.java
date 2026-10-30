package com.multiexpo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

/**
 * The Fn settings, a screen of its own: one line per setting, the chosen line highlighted, its value between arrows.
 * Up/down choose the line, left/right change the value, Fn (or centre) closes (MainActivity handles the keys).
 * Below the settings: what each button does on the shooting screen (0.7.7: moved here from a band over live view).
 */
public class SettingsView extends FilmView {
    private final Paint scrim = new Paint();
    private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint title = Theme.paint(Theme.AMBER, 18, Theme.MONO_BOLD);
    private final Paint label = Theme.paint(Theme.SAND, 19, Theme.SANS_BOLD);
    private final Paint value = Theme.paint(Theme.CREAM, 19, Theme.MONO_BOLD);
    private final Paint hint = Theme.paint(Theme.DUST, 14, Theme.MONO);
    private final RectF r = new RectF();

    private final Paint section = Theme.paint(Theme.AMBER, 15, Theme.MONO_BOLD);
    private String[] labels = new String[0], values = new String[0], hints = new String[0], buttons = new String[0];
    private int selected;

    public SettingsView(Context context) {
        super(context);
        scrim.setColor(Theme.SCRIM);
        box.setStyle(Paint.Style.STROKE);
        box.setStrokeWidth(2);
        box.setColor(Theme.AMBER);
    }

    /**
     * @param hints one short explanation per line, shown under the chosen line
     * @param buttons the shooting screen's buttons ("KEY|What it does"), listed below the settings
     */
    public void set(String[] labels, String[] values, String[] hints, int selected, String[] buttons) {
        this.buttons = buttons;
        this.labels = labels;
        this.values = values;
        this.hints = hints;
        this.selected = selected;
        invalidate();
    }

    @Override
    protected void drawFilm(Canvas c) {
        // a screen of its own (0.6.3: over live view its legend ran into the shooting screen's legend and info line)
        int w = vw, h = vh;
        c.drawColor(Theme.BLACK);
        c.drawRect(0, 0, w, 54, scrim);
        c.drawText("SETTINGS", 24, 34, title);
        float left = 24, right = w - 24, lineH = 56, top = 66;
        for (int i = 0; i < labels.length; i++) {
            float y = top + i * lineH;
            if (i == selected) {
                r.set(left, y, right, y + lineH - 8);
                c.drawRect(r, box);
            }
            c.drawText(labels[i], left + 16, y + 30, label);
            String v = values[i];
            float vx = right - 34 - value.measureText(v);
            c.drawText(v, vx, y + 30, value);
            if (i == selected) {
                arrow(c, vx - 16, y + 24, -1);
                arrow(c, right - 20, y + 24, +1);
                c.drawText(hints[i], left + 16, y + 49, hint);
            }
        }
        float y = top + labels.length * lineH + 22;
        c.drawText("BUTTONS WHILE SHOOTING", left, y, section);
        Theme.legend(c, left, right, y + 30, buttons);
        c.drawRect(0, h - Theme.LEGEND_LINE - 12, w, h, scrim);
        Theme.legendAtBottom(c, 16, w - 16, h - 8, "UD|Choose", "LR|Change", "Fn|Close", "MENU|Back");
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
