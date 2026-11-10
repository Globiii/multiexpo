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
    private final Paint hint = Theme.paint(Theme.SAND, 15, android.graphics.Typeface.SANS_SERIF);
    private final Paint rule = new Paint();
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
        rule.setColor(Theme.PERF);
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
        float left = 24, right = w - 24, lineH = 40, top = 62;  // five rows (0.8.0) where four were 46 high
        for (int i = 0; i < labels.length; i++) {
            float y = top + i * lineH;
            if (i == selected) {
                r.set(left, y, right, y + lineH - 6);
                c.drawRect(r, box);
            }
            c.drawText(labels[i], left + 16, y + 24, label);
            String v = values[i];
            float vx = right - 34 - value.measureText(v);
            c.drawText(v, vx, y + 24, value);
            if (i == selected) {
                arrow(c, vx - 16, y + 18, -1);
                arrow(c, right - 20, y + 18, +1);
            }
        }

        // the chosen setting's explanation, wrapped, in its own place under the list (0.7.7 cut it off in the row)
        float y = top + labels.length * lineH + 18;
        if (selected < hints.length) {
            int lines = 0;
            for (String line : wrap(hints[selected], right - left - 16, hint)) {
                if (lines++ == 2)
                    break;
                c.drawText(line, left + 16, y, hint);
                y += 20;
            }
        }

        // what each button does while shooting: equal columns, the block centred
        float sy = top + labels.length * lineH + 70;
        c.drawRect(left, sy - 22, right, sy - 21, rule);
        c.drawText("BUTTONS WHILE SHOOTING", left, sy, section);
        Theme.legendGrid(c, left, right, sy + 32, buttons);

        c.drawRect(0, h - Theme.LEGEND_LINE - 12, w, h, scrim);
        Theme.legendAtBottom(c, 16, w - 16, h - 8, "UD|Choose", "LR|Change", "Fn|Close", "MENU|Back");
    }

    /** Words onto lines no wider than width. */
    private static java.util.List<String> wrap(String text, float width, Paint p) {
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
