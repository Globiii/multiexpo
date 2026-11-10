package com.multiexpo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * A full-screen picture with captions over it, inside the shooting activity (a new activity would release and reopen
 * the camera, 1-2 s): the finish screen, the review after each layer and the viewer of saved stacks. The picture is
 * drawn by a GhostView at full opacity, so it is dithered for the 16-bit frame buffer like the ghost.
 */
public class PictureScreen extends FrameLayout {
    private final GhostView picture;
    private final Captions captions;

    public PictureScreen(Context context) {
        super(context);
        setBackgroundColor(Color.BLACK);
        picture = new GhostView(context);
        picture.setOpacity(100);
        addView(picture, new LayoutParams(ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));
        captions = new Captions(context);
        addView(captions, new LayoutParams(ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));
    }

    /** Takes ownership of b (recycled when replaced); null shows black. */
    public void setPicture(Bitmap b) {
        picture.setBitmap(b);
    }

    /**
     * @param title top line, e.g. "Finish stack"
     * @param info second line, e.g. "4 layers  ·  Film"
     * @param options choices in a row at the bottom (null for none), the selected one boxed
     * @param legend button legend items ("KEY|Text"), drawn at the very bottom
     */
    public void setCaptions(String title, String info, String[] options, int selected, String... legend) {
        captions.title = title;
        captions.info = info;
        captions.options = options;
        captions.selected = selected;
        captions.legend = legend;
        captions.invalidate();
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

    private static final class Captions extends FilmView {
        private final Paint band = new Paint();
        private final Paint titleP = Theme.paint(Theme.AMBER, 20, Theme.MONO_BOLD);
        private final Paint infoP = Theme.paint(Theme.CREAM, 16, Theme.MONO);
        private final Paint optP = Theme.paint(Theme.CREAM, 20, Theme.SANS_BOLD);
        private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        String title = "", info = "";
        String[] options, legend = new String[0];
        int selected;

        Captions(Context c) {
            super(c);
            band.setColor(Theme.SCRIM);
            box.setStyle(Paint.Style.STROKE);
            box.setStrokeWidth(3);
            box.setColor(Theme.AMBER);
        }

        @Override
        protected void drawFilm(Canvas c) {
            int w = vw, h = vh;
            c.drawRect(0, 0, w, 54, band);
            c.drawText(title, 16, 24, titleP);
            c.drawText(info, 16, 46, infoP);
            float bottom = h - 8;
            if (legend.length > 0) {
                bottom = h - Theme.legend(null, 16, w - 16, 0, legend) * Theme.LEGEND_LINE - 12;  // may wrap
                c.drawRect(0, bottom, w, h, band);
                Theme.legendAtBottom(c, 16, w - 16, h - 8, legend);
            }
            if (options != null && options.length > 0) {
                float cell = (w - 32f) / options.length, top = bottom - 52;
                c.drawRect(0, top - 6, w, bottom, band);
                for (int i = 0; i < options.length; i++) {
                    float cx = 16 + cell * i + cell / 2;
                    float tw = optP.measureText(options[i]);
                    c.drawText(options[i], cx - tw / 2, top + 30, optP);
                    if (i == selected) {
                        r.set(cx - tw / 2 - 14, top + 4, cx + tw / 2 + 14, top + 42);
                        c.drawRect(r, box);
                    }
                }
            }
        }
    }
}
