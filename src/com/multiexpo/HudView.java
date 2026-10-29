package com.multiexpo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

/**
 * The shooting screen's info line over live view (both displays): mode, shutter, aperture and ISO on the left, the
 * stack status (layers, blend mode, ghost) on the right; a background save as a band with a progress bar on top.
 */
public class HudView extends FilmView {
    private final Paint strip = new Paint();
    private final Paint line = new Paint();
    private final Paint mono = Theme.paint(Theme.CREAM, 20, Theme.MONO);
    private final Paint small = Theme.paint(Theme.SAND, 15, Theme.MONO);
    private final Paint amber = Theme.paint(Theme.AMBER, 15, Theme.MONO_BOLD);
    private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    private String mode = "", shutter = "", aperture = "", iso = "", status = "", note = "";
    /** Button legend items ("KEY|What it does"), drawn in a band above the info strip; null for none. */
    private String[] legend;
    /** Progress bar under the note, 0..100; -1 for none. */
    private int percent = -1;
    private final Paint bar = new Paint();
    private final Paint barBack = new Paint();

    public HudView(Context context) {
        super(context);
        strip.setColor(Theme.SCRIM);
        line.setColor(Theme.AMBER);
        box.setStyle(Paint.Style.STROKE);
        box.setStrokeWidth(2);
        box.setColor(Theme.AMBER);
        bar.setColor(Theme.AMBER);
        barBack.setColor(Theme.SCRIM);
    }

    public void setLegend(String[] items) {
        if (items != legend) {
            legend = items;
            invalidate();
        }
    }

    /** Top of the screen: what is being saved, with a progress bar (percent -1: none). note "" hides both. */
    public void setSave(String note, int percent) {
        this.note = note;
        this.percent = percent;
        invalidate();
    }

    /**
     * @param status right-aligned stack status, e.g. "3 layers · Film · ghost 50%"; "" for none
     */
    public void set(String mode, String shutter, String aperture, String iso, String status) {
        this.mode = mode;
        this.shutter = shutter;
        this.aperture = aperture;
        this.iso = iso;
        this.status = status;
        invalidate();
    }

    @Override
    protected void drawFilm(Canvas c) {
        int w = vw, h = vh;
        float top = h - 46;
        if (legend != null) {
            // the button legend in its own band right above the info strip, as AnalogSim draws them
            int lines = Theme.legend(null, 14, w - 14, 0, legend);
            c.drawRect(0, top - lines * Theme.LEGEND_LINE - 10, w, top, strip);
            Theme.legendAtBottom(c, 14, w - 14, top - 10, legend);
        }
        c.drawRect(0, top, w, h, strip);
        c.drawRect(0, top, w, top + 2, line);

        float base = h - 15, x = 14;
        if (mode.length() > 0) {
            float bw = small.measureText(mode) + 12;
            r.set(x, base - 19, x + bw, base + 5);
            c.drawRect(r, box);
            c.drawText(mode, x + 6, base, amber);
            x += bw + 16;
        }
        c.drawText(shutter, x, base, mono);
        x += mono.measureText(shutter) + 22;
        c.drawText(aperture, x, base, mono);
        x += mono.measureText(aperture) + 22;
        c.drawText(iso, x, base, small);

        if (status.length() > 0)
            c.drawText(status, w - 14 - amber.measureText(status), base, amber);
        if (note.length() > 0) {
            // a band across the top: the text, and a bar that fills as the save goes on
            c.drawRect(0, 0, w, 40, strip);
            c.drawText(note, 14, 22, mono);
            if (percent >= 0) {
                c.drawRect(14, 30, w - 14, 36, barBack);
                c.drawRect(14, 30, 14 + (w - 28) * percent / 100f, 36, bar);
            }
        }
    }
}
