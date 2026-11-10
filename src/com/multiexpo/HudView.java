package com.multiexpo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;

/**
 * The shooting screen over live view (both displays), 0.9.0 design: the stack as pills top left (layers, blend mode,
 * a running series, the burnt-out warning), a background save as a card with a progress bar top right, and one
 * rounded bar at the bottom with mode, shutter, aperture, ISO, the ghost's opacity and the "Fn Settings" key. The full
 * button list is in the settings.
 *
 * Clean view (C2): draws one nearly transparent pixel and nothing else. Hiding the view (GONE) did not work: the
 * camera kept showing the old frame (0.7.6), apparently because it only shows a new frame when something is drawn.
 */
public class HudView extends FilmView {
    private static final int PAD = 16, SAVE_W = 210;
    private static final String[] KEYS = { "Fn|Settings" };

    private final Paint label = Theme.paint(Theme.MUTED, 11, Theme.SANS);
    private final Paint value = Theme.paint(Theme.TEXT, 19, Theme.SANS_BOLD);
    private final Paint chip = Theme.paint(Theme.GROUND, 15, Theme.SANS_BOLD);
    private final Paint pillBold = Theme.paint(Theme.TEXT, 14, Theme.SANS_BOLD);
    private final Paint pillSoft = Theme.paint(Theme.SOFT, 14, Theme.SANS);
    private final Paint pillAccent = Theme.paint(Theme.ACCENT, 14, Theme.SANS_BOLD);
    private final Paint pillWarn = Theme.paint(Theme.WARN, 14, Theme.SANS);
    private final Paint saveText = Theme.paint(Theme.SOFT, 13, Theme.SANS);
    private final Paint savePercent = Theme.paint(Theme.TEXT, 13, Theme.SANS_BOLD);
    private final Paint accent = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint();

    private String mode = "", shutter = "", aperture = "", iso = "", ghost = "";
    private String layers = "", blend = "", extra = "", warn = "", note = "";
    private boolean clean;
    /** Progress of the save in the card, 0..100; -1 for none. */
    private int percent = -1;

    public HudView(Context context) {
        super(context);
        accent.setColor(Theme.ACCENT);
        dot.setColor(android.graphics.Color.argb(17, 0, 0, 0));  // the lowest alpha the 4-bit frame buffer keeps
    }

    /** Clean view: nothing but one nearly invisible pixel, so the camera still shows the new (empty) frame. */
    public void setClean(boolean on) {
        if (on != clean) {
            clean = on;
            invalidate();
        }
    }

    /** Top right: what is being saved, with a progress bar (percent -1: none). note "" hides both. */
    public void setSave(String note, int percent) {
        if (note.equals(this.note) && percent == this.percent)
            return;  // nothing new: no redraw (a redraw of this full-screen view redraws the ghost under it too)
        this.note = note;
        this.percent = percent;
        invalidate();
    }

    /**
     * @param ghost the ghost's opacity, e.g. "50%" or "Off"
     * @param layers e.g. "2 layers"; blend e.g. "Film -1 EV auto"; extra e.g. "4 to go" (a series), "" for none;
     *               warn e.g. "Burnt out 4%", "" for none. Pills that do not fit beside the save card are left out,
     *               the later ones first.
     */
    public void set(String mode, String shutter, String aperture, String iso, String ghost, String layers,
            String blend, String extra, String warn) {
        if (mode.equals(this.mode) && shutter.equals(this.shutter) && aperture.equals(this.aperture)
                && iso.equals(this.iso) && ghost.equals(this.ghost) && layers.equals(this.layers)
                && blend.equals(this.blend) && extra.equals(this.extra) && warn.equals(this.warn))
            return;  // MainActivity.updateInfo() calls this on every event, mostly with the same values
        this.mode = mode;
        this.shutter = shutter;
        this.aperture = aperture;
        this.iso = iso;
        this.ghost = ghost;
        this.layers = layers;
        this.blend = blend;
        this.extra = extra;
        this.warn = warn;
        invalidate();
    }

    @Override
    protected void drawFilm(Canvas c) {
        int w = vw, h = vh;
        if (clean) {
            c.drawRect(w - 1, h - 1, w, h, dot);
            return;
        }
        boolean saving = note.length() > 0;
        float limit = saving ? w - PAD - SAVE_W - 8 : w - PAD;
        float x = pill(c, PAD, layers, pillBold, true, limit);
        x = pill(c, x, blend, pillSoft, false, limit);
        x = pill(c, x, extra, pillAccent, false, limit);
        pill(c, x, warn, pillWarn, false, limit);

        if (saving) {
            float l = w - PAD - SAVE_W, r = w - PAD;
            Theme.card(c, l, PAD, r, PAD + 50, 12, Theme.GROUND);
            c.drawText(note, l + 14, PAD + 21, saveText);
            if (percent >= 0) {
                String p = percent + "%";
                c.drawText(p, r - 14 - savePercent.measureText(p), PAD + 21, savePercent);
                Theme.card(c, l + 14, PAD + 33, r - 14, PAD + 37, 2, Theme.TRACK);
                Theme.card(c, l + 14, PAD + 33, l + 14 + (SAVE_W - 28) * percent / 100f, PAD + 37, 2, Theme.ACCENT);
            }
        }

        float l = PAD, r = w - PAD, t = h - PAD - 54;
        Theme.card(c, l, t, r, h - PAD, 14, Theme.GROUND);
        x = l + 16;
        if (mode.length() > 0) {
            float cw = chip.measureText(mode) + 16;
            Theme.card(c, x, t + 15, x + cw, t + 39, 6, Theme.ACCENT);
            c.drawText(mode, x + 8, t + 33, chip);
            x += cw + 20;
        }
        x = readout(c, x, t, "SHUTTER", shutter);
        x = readout(c, x, t, "APERTURE", aperture);
        x = readout(c, x, t, "ISO", iso);

        float keysW = Theme.legendWidth(KEYS);
        Theme.legend(c, r - 16 - keysW, r - 16, t + 33, KEYS);
        float gw = Math.max(label.measureText("GHOST"), value.measureText(ghost));
        float gx = r - 16 - keysW - 22 - gw;
        if (gx >= x)  // room left of the Fn key
            readout(c, gx, t, "GHOST", ghost);
    }

    /** A small label over its value in the bottom bar. @return the x for the next one */
    private float readout(Canvas c, float x, float top, String name, String v) {
        c.drawText(name, x, top + 19, label);
        c.drawText(v, x, top + 42, value);
        return x + Math.max(label.measureText(name), value.measureText(v)) + 24;
    }

    /** One pill at the top, if it has text and fits left of limit. @return the x for the next one */
    private float pill(Canvas c, float x, String text, Paint p, boolean withDot, float limit) {
        if (text.length() == 0)
            return x;
        float pw = p.measureText(text) + 28 + (withDot ? 14 : 0);
        if (x + pw > limit)
            return x;
        Theme.card(c, x, PAD, x + pw, PAD + 32, 16, Theme.GROUND);
        if (withDot)
            c.drawCircle(x + 17, PAD + 16, 4, accent);
        c.drawText(text, x + 14 + (withDot ? 14 : 0), PAD + 21, p);
        return x + pw + 8;
    }
}
