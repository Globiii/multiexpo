package com.multiexpo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * A picture with captions, inside the shooting activity (a new activity would release and reopen the camera, 1-2 s),
 * in two layouts (0.9.0 design):
 *  - the finish screen: the picture on the left, a panel on the right with the title, the blend mode, a warning and
 *    the choices as buttons;
 *  - the viewer of a saved stack: the picture edge to edge, a title card and a counter on top, the buttons in a bar
 *    at the bottom.
 * The picture is drawn by a GhostView at full opacity, so it is dithered for the 16-bit frame buffer like the ghost.
 */
public class PictureScreen extends FrameLayout {
    /** Virtual pixels: the finish panel's width and the margin around everything. */
    private static final int PANEL = 250, PAD = 16;

    private final GhostView picture;
    private final Captions captions;
    private boolean finish;
    /** Theme.H_SCALE when the picture was last placed: the finish layout depends on it. */
    private float laidOutScale;

    public PictureScreen(Context context) {
        super(context);
        setBackgroundColor(Theme.GROUND);
        picture = new GhostView(context);
        picture.setOpacity(100);
        addView(picture, new LayoutParams(ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));
        captions = new Captions(context);
        addView(captions, new LayoutParams(ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));
    }

    /** Takes ownership of b (recycled when replaced); null shows nothing. */
    public void setPicture(Bitmap b) {
        picture.setBitmap(b);
    }

    /**
     * The viewer of a saved stack.
     * @param counter e.g. "2 / 14", top right
     * @param legend button legend items ("KEY|Text") in the bar at the bottom
     */
    public void setViewer(String title, String info, String counter, String... legend) {
        captions.title = title;
        captions.info = info;
        captions.counter = counter;
        captions.options = null;
        captions.legend = legend;
        setFinishLayout(false);
        captions.invalidate();
    }

    /**
     * The finish screen.
     * @param modeName the stack's blend mode in its own card (left/right change it), or null for none
     * @param warn a warning under it, "" for none
     * @param options the choices as buttons, the selected one filled; "Discard" and "Delete" ones in the danger colour
     */
    public void setFinish(String title, String info, String modeName, String warn, String[] options, int selected,
            String... legend) {
        captions.title = title;
        captions.info = info;
        captions.modeName = modeName;
        captions.warn = warn;
        captions.options = options;
        captions.selected = selected;
        captions.legend = legend;
        setFinishLayout(true);
        captions.invalidate();
    }

    private void setFinishLayout(boolean on) {
        if (on != finish) {
            finish = on;
            requestLayout();
        }
    }

    public void close() {
        picture.close();
    }

    @Override
    public void invalidate() {
        super.invalidate();
        picture.invalidate();
        captions.invalidate();
    }

    /** The picture beside the panel (finish) or over the whole screen (viewer); the captions always over all of it. */
    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int w = right - left, h = bottom - top;
        float s = Theme.H_SCALE;
        laidOutScale = s;
        if (finish)
            picture.layout(Math.round(PAD * s), PAD, Math.round((w / s - PANEL - 2 * PAD) * s), h - PAD);
        else
            picture.layout(0, 0, w, h);
        captions.layout(0, 0, w, h);
    }

    private final class Captions extends FilmView {
        private final Paint titleP = Theme.paint(Theme.TEXT, 22, Theme.SANS_BOLD);
        private final Paint infoP = Theme.paint(Theme.MUTED, 14, Theme.SANS);
        private final Paint labelP = Theme.paint(Theme.MUTED, 11, Theme.SANS);
        private final Paint modeP = Theme.paint(Theme.TEXT, 18, Theme.SANS_BOLD);
        private final Paint warnP = Theme.paint(Theme.WARN, 13, Theme.SANS);
        private final Paint optP = Theme.paint(Theme.TEXT, 16, Theme.SANS_BOLD);
        private final Paint cardTitleP = Theme.paint(Theme.TEXT, 17, Theme.SANS_BOLD);
        private final Paint cardInfoP = Theme.paint(Theme.SOFT, 13, Theme.SANS);
        String title = "", info = "", counter = "", modeName, warn = "";
        String[] options, legend = new String[0];
        int selected;

        Captions(Context c) {
            super(c);
        }

        @Override
        protected void drawFilm(Canvas c) {
            if (Theme.H_SCALE != laidOutScale)  // the display changed (finder <-> panel): place the picture again
                post(new Runnable() {
                    public void run() { PictureScreen.this.requestLayout(); }
                });
            if (finish)
                drawFinish(c, vw, vh);
            else
                drawViewer(c, vw, vh);
        }

        private void drawFinish(Canvas c, int w, int h) {
            float l = w - PAD - PANEL, r = w - PAD;
            c.drawText(title, l, PAD + 24, titleP);
            float y = PAD + 46;
            for (String line : Theme.wrap(info, PANEL, infoP)) {
                c.drawText(line, l, y, infoP);
                y += 18;
            }
            y -= 4;
            if (modeName != null) {
                Theme.card(c, l, y, r, y + 52, 12, Theme.CARD);
                c.drawText("BLEND MODE", l + 14, y + 20, labelP);
                c.drawText(modeName, l + 14, y + 42, modeP);
                Theme.triangle(c, r - 38, y + 26, -1, 0, Theme.MUTED);
                Theme.triangle(c, r - 18, y + 26, 1, 0, Theme.MUTED);
                y += 60;
            }
            if (warn != null && warn.length() > 0) {
                Theme.card(c, l, y, r, y + 34, 12, Theme.CARD);
                c.drawText(warn, l + 14, y + 22, warnP);
            }
            int lines = Theme.legend(null, l, r, 0, legend);
            Theme.legendAtBottom(c, l, r, h - PAD - 6, legend);
            int n = options == null ? 0 : options.length;
            float by = h - PAD - lines * Theme.LEGEND_LINE - 10 - (n * 42 + (n - 1) * 8);
            for (int i = 0; i < n; i++, by += 50) {
                boolean danger = options[i].startsWith("Discard") || options[i].startsWith("Delete");
                if (i == selected) {
                    Theme.card(c, l, by, r, by + 42, 10, danger ? Theme.DANGER : Theme.ACCENT);
                    optP.setColor(Theme.GROUND);
                } else {
                    Theme.outline(c, l, by, r, by + 42, 10, 1.5f, Theme.LINE);
                    optP.setColor(danger ? Theme.DANGER : Theme.TEXT);
                }
                c.drawText(options[i], l + (PANEL - optP.measureText(options[i])) / 2, by + 27, optP);
            }
        }

        private void drawViewer(Canvas c, int w, int h) {
            float tw = Math.max(cardTitleP.measureText(title), cardInfoP.measureText(info)) + 28;
            Theme.card(c, PAD, PAD, PAD + tw, PAD + 52, 12, Theme.GROUND);
            c.drawText(title, PAD + 14, PAD + 23, cardTitleP);
            c.drawText(info, PAD + 14, PAD + 42, cardInfoP);
            if (counter.length() > 0) {
                float cw = cardInfoP.measureText(counter) + 28;
                Theme.card(c, w - PAD - cw, PAD, w - PAD, PAD + 32, 16, Theme.GROUND);
                c.drawText(counter, w - PAD - cw + 14, PAD + 21, cardInfoP);
            }
            if (legend.length > 0) {
                int lines = Theme.legend(null, PAD + 14, w - PAD - 14, 0, legend);
                Theme.card(c, PAD, h - PAD - lines * Theme.LEGEND_LINE - 14, w - PAD, h - PAD, 14, Theme.GROUND);
                Theme.legendAtBottom(c, PAD + 14, w - PAD - 14, h - PAD - 13, legend);
            }
        }
    }
}
