package com.multiexpo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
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

    /** Device-pixel layout on the 640x480 frame buffer. */
    private static final int TOP = 62, SRC_W = 176, SRC_H = 118, GAP = 14, RES_X = 222, RES_W = 404, RES_H = 250;

    private final GhostView layer1, layer2, result;
    private final Captions captions;
    private int mode = -1;

    public ModeChooser(Context context) {
        super(context);
        setBackgroundColor(Color.BLACK);
        layer1 = picture(context, 16, TOP, SRC_W, SRC_H);
        layer2 = picture(context, 16, TOP + SRC_H + GAP, SRC_W, SRC_H);
        result = picture(context, RES_X, TOP, RES_W, RES_H);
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
        private final Paint band = new Paint();
        private final Paint title = Theme.paint(Theme.AMBER, 15, Theme.MONO_BOLD);
        private final Paint name = Theme.paint(Theme.CREAM, 24, Theme.SANS_BOLD);
        private final Paint label = Theme.paint(Theme.SAND, 13, Theme.MONO);
        private final Paint text = Theme.paint(Theme.CREAM, 16, android.graphics.Typeface.SANS_SERIF);
        private final Paint use = Theme.paint(Theme.AMBER, 16, android.graphics.Typeface.SANS_SERIF);
        private final Paint arrow = new Paint(Paint.ANTI_ALIAS_FLAG);

        Captions(Context c) {
            super(c);
            band.setColor(Theme.SCRIM);
            arrow.setColor(Theme.AMBER);
        }

        @Override
        protected void drawFilm(Canvas c) {
            if (mode < 0)
                return;
            int w = vw, h = vh;
            float s = Theme.H_SCALE;  // device x -> virtual x: divide by s
            c.drawText("BLEND MODE", 16, 22, title);
            String n = Blend.NAMES[mode];
            float nw = name.measureText(n), cx = w / 2f;
            c.drawText(n, cx - nw / 2, 48, name);
            triangle(c, cx - nw / 2 - 20, 40, -1);
            triangle(c, cx + nw / 2 + 20, 40, +1);
            String count = (mode + 1) + " / " + Blend.NAMES.length;
            c.drawText(count, w - 16 - label.measureText(count), 22, label);

            c.drawText("Layer 1", 16 / s, TOP + SRC_H + 11, label);
            c.drawText("Layer 2", 16 / s, TOP + 2 * SRC_H + GAP + 11, label);
            c.drawText("= " + n, RES_X / s, TOP + RES_H + 13, label);

            float y = TOP + RES_H + 36;
            c.drawText(TEXT[mode][0], 16, y, text);
            c.drawText(TEXT[mode][1], 16, y + 21, text);
            c.drawText(TEXT[mode][2], 16, y + 46, use);

            c.drawRect(0, h - Theme.LEGEND_LINE - 12, w, h, band);
            Theme.legendAtBottom(c, 16, w - 16, h - 8, "LR|Mode", "OK|Done", "SHUTTER|Shoot", "MENU|Back");
        }

        private void triangle(Canvas c, float x, float cy, int dir) {
            android.graphics.Path p = new android.graphics.Path();
            p.moveTo(x + 7 * dir, cy - 7);
            p.lineTo(x - 7 * dir, cy - 14);
            p.lineTo(x - 7 * dir, cy);
            p.close();
            c.drawPath(p, arrow);
        }
    }
}
