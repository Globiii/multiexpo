package com.multiexpo;

import java.lang.reflect.Field;

/**
 * Every parameter of the soft luminance mask for Lighten and Darken (LIGHTEN-DARKEN.md, "Parameters and defaults"),
 * in one place, so tuning never touches the algorithm. The defaults are the spec's starting values. The desktop
 * harness (tools/blend.sh) sets them by name, e.g. "t=0.5".
 * No android.* imports: shared by the app and the desktop harness.
 */
public final class MaskConfig {
    /** ε: black floor in the log difference, linear light (0.01 = about 6.6 stops below white). */
    public double epsilon = 0.01;
    /** r: blur radius of the difference d, in pixels of the 1/8-size mask (2 = about 16 full-resolution pixels). */
    public int blurRadius = 2;
    /** t: half-width of the soft switch, in stops. */
    public double t = 0.3;
    /** r_g: guided filter radius, in pixels of the 1/8-size mask. */
    public int guidedRadius = 4;
    /** ε_g: guided filter smoothness (luminance in 0..1). */
    public double guidedEpsilon = 0.001;
    /** T1: detail check starts, in stops (full resolution, per pixel). */
    public double detailStart = 0.8;
    /** T2: detail check is complete, in stops. */
    public double detailFull = 1.5;
    /** The mask's scale: 1/maskScale of the full image in each direction (inSampleSize 8 -> 750x500 at 24 MP). */
    public int maskScale = 8;

    /** Sets a parameter by its field name ("t", "blurRadius", ...) or its symbol in the spec ("r", "r_g", ...). */
    public void set(String name, String value) {
        String field = alias(name);
        try {
            Field f = MaskConfig.class.getField(field);
            if (f.getType() == int.class)
                f.setInt(this, Integer.parseInt(value));
            else
                f.setDouble(this, Double.parseDouble(value));
        } catch (NoSuchFieldException e) {
            throw new IllegalArgumentException("no mask parameter \"" + name + "\"; known: " + this);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String alias(String name) {
        if (name.equals("eps") || name.equals("ε"))
            return "epsilon";
        if (name.equals("r"))
            return "blurRadius";
        if (name.equals("r_g") || name.equals("rg"))
            return "guidedRadius";
        if (name.equals("eps_g") || name.equals("ε_g"))
            return "guidedEpsilon";
        if (name.equals("T1"))
            return "detailStart";
        if (name.equals("T2"))
            return "detailFull";
        return name;
    }

    @Override
    public String toString() {
        StringBuilder s = new StringBuilder();
        for (Field f : MaskConfig.class.getFields()) {
            try {
                if (s.length() > 0)
                    s.append(", ");
                s.append(f.getName()).append('=').append(f.get(this));
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        return s.toString();
    }
}
