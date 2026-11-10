package com.multiexpo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.widget.FrameLayout;

/**
 * The blend mode chooser (left/right on the shooting screen): two example layers, what the chosen mode makes of them,
 * and what the mode does. The examples are CC0 photos from Wikimedia Commons (THIRD_PARTY_NOTICES.md), blended on the
 * PC with the app's own code (tools/blend.sh) into res/drawable-nodpi/mode_*.jpg: a night city and a sunset silhouette
 * for Film, Average and Lighten; for Darken, which needs bright areas to replace, a field under a bright sky and leaves. Each picture is a GhostView at full opacity, so
 * it is dithered for the 16-bit frame buffer like the ghost.
 */
public class ModeChooser extends FrameLayout {
    private static final int[] RESULTS = { R.drawable.mode_film, R.drawable.mode_average, R.drawable.mode_lighten,
            R.drawable.mode_darken };
    /** The example layers per mode. */
    private static final int[] LAYER1 = { R.drawable.mode_layer1, R.drawable.mode_layer1, R.drawable.mode_layer1,
            R.drawable.mode_darken_layer1 };
    private static final int[] LAYER2 = { R.drawable.mode_layer2, R.drawable.mode_layer2, R.drawable.mode_layer2,
            R.drawable.mode_darken_layer2 };
    /** Per mode: what it does, what it looks like, what it is for. */
    private static final String[][] TEXT = {
            { "Adds the light of every layer; bright parts roll off softly",
              "like negative film. Looks like a double exposure on film.",
              "Most stacks. Each layer is darkened for you (Fn: Film layers)." },
            { "Each layer gets an equal share of the light, so the",
              "brightness stays the same however many layers you add.",
              "Ghostly movement, many layers in the same light." },
            { "Keeps the brighter pixel: dark parts let the other layer",
              "through. Looks like light painting or star trails.",
              "Lights on dark: fireworks, car trails, stars, lamps." },
            { "Keeps the darker pixel: bright parts let the other layer",
              "through. No film equivalent.",
              "Dark shapes on bright: silhouettes against the sky." } };

    /** Device-pixel layout on the 640x480 frame buffer: three pictures in a row, room between them for + and =. */
    private static final int TOP = 70, PIC_W = 176, PIC_H = 118, X1 = 20, X2 = 232, X3 = 444;

    private final GhostView layer1, layer2, result;
    private final Captions captions;
    private int mode = -1;

    public ModeChooser(Context context) {
        super(context);
        setBackgroundColor(Theme.GROUND);
        layer1 = picture(context, X1, TOP, PIC_W, PIC_H);
        layer2 = picture(context, X2, TOP, PIC_W, PIC_H);
        result = picture(context, X3, TOP, PIC_W, PIC_H);
        captions = new Captions(context);
        addView(captions, new LayoutParams(LayoutParams.FILL_PARENT, LayoutParams.FILL_PARENT));
    }

    private GhostView picture(Context c, int x, int y, int w, int h) {
        GhostView v = new GhostView(c);
        v.setOpacity(100);
        LayoutParams lp = new LayoutParams(w, h, Gravity.TOP | Gravity.LEFT);
        lp.leftMargin = x;
        lp.topMargin = y;
        addView(v, lp);
        return v;
    }

    /** Shows the chooser's pictures for this mode (when it opens). */
    public void open(int mode) {
        this.mode = -1;
        setMode(mode);
    }

    public void setMode(int mode) {
        if (mode == this.mode)
            return;
        if (this.mode < 0 || LAYER1[mode] != LAYER1[this.mode]) {
            layer1.setBitmap(decode(LAYER1[mode]));
            layer2.setBitmap(decode(LAYER2[mode]));
        }
        this.mode = mode;
        result.setBitmap(decode(RESULTS[mode]));
        captions.invalidate();
    }

    /** Frees the pictures when the chooser closes (about 0.6 MB). */
    public void release() {
        layer1.setBitmap(null);
        layer2.setBitmap(null);
        result.setBitmap(null);
    }

    public void close() {
        layer1.close();
        layer2.close();
        result.close();
    }

    private Bitmap decode(int id) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeResource(getResources(), id, o);
    }

    private final class Captions extends FilmView {
        private final Paint title = Theme.paint(Theme.TEXT, 22, Theme.SANS_BOLD);
        private final Paint seg = Theme.paint(Theme.SOFT, 15, Theme.SANS);
        private final Paint segOn = Theme.paint(Theme.GROUND, 15, Theme.SANS_BOLD);
        private final Paint sign = Theme.paint(Theme.MUTED, 24, Theme.SANS);
        private final Paint label = Theme.paint(Theme.MUTED, 13, Theme.SANS);
        private final Paint labelOn = Theme.paint(Theme.ACCENT, 13, Theme.SANS_BOLD);
        private final Paint section = Theme.paint(Theme.MUTED, 11, Theme.SANS);
        private final Paint text = Theme.paint(Theme.TEXT, 15, Theme.SANS);

        Captions(Context c) {
            super(c);
        }

        @Override
        protected void drawFilm(Canvas c) {
            if (mode < 0)
                return;
            int w = vw, h = vh;
            float s = Theme.H_SCALE;  // device x -> virtual x: divide by s
            c.drawText("Blend mode", 20, 42, title);

            // the four modes as one segmented control, the chosen one filled
            float total = 0;
            for (String n : Blend.NAMES)
                total += seg.measureText(n) + 28;
            float x = w - 20 - total;
            Theme.card(c, x - 4, 16, w - 16, 54, 10, Theme.CARD);
            for (int i = 0; i < Blend.NAMES.length; i++) {
                float sw = seg.measureText(Blend.NAMES[i]) + 28;
                if (i == mode)
                    Theme.card(c, x, 20, x + sw, 50, 8, Theme.ACCENT);
                Paint p = i == mode ? segOn : seg;
                c.drawText(Blend.NAMES[i], x + (sw - p.measureText(Blend.NAMES[i])) / 2, 40, p);
                x += sw;
            }

            // layer 1 + layer 2 = result
            float mid = TOP + PIC_H / 2 + 8;
            c.drawText("+", ((X1 + PIC_W + X2) / 2f) / s - sign.measureText("+") / 2, mid, sign);
            c.drawText("=", ((X2 + PIC_W + X3) / 2f) / s - sign.measureText("=") / 2, mid, sign);
            c.drawText("Layer 1", X1 / s, TOP + PIC_H + 18, label);
            c.drawText("Layer 2", X2 / s, TOP + PIC_H + 18, label);
            c.drawText("Result", X3 / s, TOP + PIC_H + 18, labelOn);

            // what the mode does, and what it is good for
            float top = TOP + PIC_H + 32, bottom = h - 16 - Theme.LEGEND_LINE - 10;
            float split = 20 + (w - 52) * 0.6f;
            textCard(c, 20, top, split, bottom, "WHAT IT DOES", TEXT[mode][0] + " " + TEXT[mode][1]);
            textCard(c, split + 12, top, w - 20, bottom, "GOOD FOR", TEXT[mode][2]);

            Theme.legendAtBottom(c, 20, w - 20, h - 16, "LR|Change", "OK|Done", "SHUTTER|Shoot with it", "MENU|Back");
        }

        private void textCard(Canvas c, float l, float t, float r, float b, String name, String body) {
            Theme.card(c, l, t, r, b, 12, Theme.CARD);
            c.drawText(name, l + 14, t + 22, section);
            float y = t + 46;
            for (String line : Theme.wrap(body, r - l - 28, text)) {
                if (y > b - 8)
                    break;
                c.drawText(line, l + 14, y, text);
                y += 21;
            }
        }
    }
}
