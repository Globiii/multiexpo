package com.multiexpo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;

/**
 * The Fn settings, a screen of its own (0.9.0 design): on the left one card per setting, the chosen one outlined with
 * its value between arrows; on the right the chosen setting's explanation and, small at the bottom, what each button
 * does on the shooting screen. Up/down choose the line, left/right change the value, Fn (or centre) closes
 * (MainActivity handles the keys).
 */
public class SettingsView extends FilmView {
    private static final int PAD = 20, TOP = 58, ROW_H = 42, ROW_STEP = 48;

    private final Paint title = Theme.paint(Theme.TEXT, 22, Theme.SANS_BOLD);
    private final Paint label = Theme.paint(Theme.TEXT, 16, Theme.SANS);
    private final Paint labelBold = Theme.paint(Theme.TEXT, 16, Theme.SANS_BOLD);
    private final Paint value = Theme.paint(Theme.SOFT, 16, Theme.SANS);
    private final Paint valueBold = Theme.paint(Theme.ACCENT, 16, Theme.SANS_BOLD);
    private final Paint section = Theme.paint(Theme.MUTED, 11, Theme.SANS);
    private final Paint sectionAccent = Theme.paint(Theme.ACCENT, 11, Theme.SANS_BOLD);
    private final Paint hint = Theme.paint(Theme.SOFT, 14, Theme.SANS);

    private String[] labels = new String[0], values = new String[0], hints = new String[0], buttons = new String[0];
    private int selected;

    public SettingsView(Context context) {
        super(context);
    }

    /**
     * @param hints one explanation per line, shown on the right for the chosen line
     * @param buttons the shooting screen's buttons ("KEY|What it does"), listed small at the bottom right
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
        int w = vw, h = vh;
        c.drawColor(Theme.GROUND);
        c.drawText("Settings", PAD, 40, title);
        float colW = (w - 3 * PAD) / 2f, right = PAD + colW;
        for (int i = 0; i < labels.length; i++) {
            float y = TOP + i * ROW_STEP;
            boolean chosen = i == selected;
            Theme.card(c, PAD, y, right, y + ROW_H, 10, Theme.CARD);
            c.drawText(labels[i], PAD + 14, y + 27, chosen ? labelBold : label);
            Paint vp = chosen ? valueBold : value;
            float vx = right - (chosen ? 32 : 14) - vp.measureText(values[i]);
            c.drawText(values[i], vx, y + 27, vp);
            if (chosen) {
                Theme.outline(c, PAD, y, right, y + ROW_H, 10, 2, Theme.ACCENT);
                Theme.triangle(c, vx - 14, y + 21, -1, 0, Theme.ACCENT);
                Theme.triangle(c, right - 16, y + 21, 1, 0, Theme.ACCENT);
            }
        }
        Theme.legendAtBottom(c, PAD, right, h - PAD - 6, "UD|Choose", "LR|Change", "Fn|Close");

        // right: the chosen setting's explanation in a card as tall as its text
        float l = right + PAD, r = w - PAD;
        if (selected < hints.length && selected < labels.length) {
            java.util.List<String> lines = Theme.wrap(hints[selected], r - l - 28, hint);
            Theme.card(c, l, TOP, r, TOP + 36 + lines.size() * 20, 12, Theme.CARD);
            c.drawText(labels[selected].toUpperCase(), l + 14, TOP + 22, sectionAccent);
            float y = TOP + 44;
            for (String line : lines) {
                c.drawText(line, l + 14, y, hint);
                y += 20;
            }
        }

        // and, small, what each button does while shooting
        int rows = Theme.legendGrid(null, l + 14, r - 14, 0, buttons);
        float top = h - PAD - (34 + rows * Theme.LEGEND_LINE_SMALL);
        Theme.card(c, l, top, r, h - PAD, 12, Theme.CARD);
        c.drawText("BUTTONS WHILE SHOOTING", l + 14, top + 20, section);
        Theme.legendGrid(c, l + 14, r - 14, top + 42, buttons);
    }
}
