package com.multiexpo;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;

/**
 * Base for the app's drawn screens: draws into a virtual width corrected for the display's aspect ratio
 * (Theme.H_SCALE), so circles stay round and text keeps its shape on the 16:9 rear panel.
 * Subclasses draw in drawFilm() using vw x vh instead of getWidth() x getHeight().
 */
public abstract class FilmView extends View {
    protected int vw, vh;

    public FilmView(Context context) {
        super(context);
    }

    @Override
    protected final void onDraw(Canvas c) {
        float s = Theme.H_SCALE;
        vw = Math.round(getWidth() / s);
        vh = getHeight();
        c.save();
        c.scale(s, 1f);
        drawFilm(c);
        c.restore();
    }

    protected abstract void drawFilm(Canvas c);
}
