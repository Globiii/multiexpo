package com.multiexpo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

/**
 * The shooting screen's info line over live view (both displays): mode, shutter, aperture and ISO on the left, the
 * stack status (layers, blend mode, ghost) on the right; background saves top right.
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

    public HudView(Context context) {
        super(context);
        strip.setColor(Theme.SCRIM);
        line.setColor(Theme.AMBER);
        box.setStyle(Paint.Style.STROKE);
        box.setStrokeWidth(2);
        box.setColor(Theme.AMBER);
    }

    /**
     * @param status right-aligned stack status, e.g. "3 layers · Film · ghost 50%"; "" for none
     * @param note top right, e.g. "SAVING 35%"; "" for none
     */
    public void set(String mode, String shutter, String aperture, String iso, String status, String note) {
        this.note = note;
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
            float tw = amber.measureText(note) + 16;
            c.drawRect(w - tw - 10, 10, w - 10, 36, strip);
            c.drawText(note, w - tw - 2, 29, amber);
        }
    }
}
