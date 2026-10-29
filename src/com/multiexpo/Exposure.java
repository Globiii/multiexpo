package com.multiexpo;

/**
 * Formats the camera's raw exposure values for the info line. No android.* imports: tested by tools/test.sh.
 *
 * Units are as the OpenMemories stubs suggest and still need checking against the a6500's own display:
 *  - shutter speed: a fraction numerator/denominator (1/250 s = 1, 250; 2" = 2, 1)
 *  - aperture: f-number x 100 (F5.6 = 560)
 *  - ISO: plain number, 0 = AUTO
 */
public final class Exposure {
    private Exposure() {}

    public static String shutter(int n, int d) {
        if (n <= 0 || d <= 0)
            return "--";
        if (n == 1)
            return "1/" + d;
        if (n % d == 0)
            return (n / d) + "\"";
        // Slower than 1/4 s: Sony shows seconds with one decimal, e.g. 0.3", 1.3", 2.5".
        int tenths = Math.round(n * 10f / d);
        return (tenths / 10) + (tenths % 10 == 0 ? "" : "." + (tenths % 10)) + "\"";
    }

    public static String aperture(int fx100) {
        if (fx100 <= 0)
            return "F--";
        int tenths = Math.round(fx100 / 10f);
        if (tenths >= 100)  // F11, F16, F22: no decimals
            return "F" + Math.round(fx100 / 100f);
        return "F" + (tenths / 10) + "." + (tenths % 10);
    }

    /** @param setting the ISO setting (0 = AUTO); @param autoValue the ISO auto picked, or 0 if unknown */
    public static String iso(int setting, int autoValue) {
        if (setting > 0)
            return "ISO " + setting;
        if (autoValue > 0)
            return "ISO " + autoValue + " A";
        return "ISO AUTO";
    }

    /** Short mode label from the "scene-mode" camera parameter, for the info line. */
    public static String mode(String sceneMode) {
        if (sceneMode == null)
            return "";
        if (sceneMode.equals("manual-exposure"))
            return "M";
        if (sceneMode.equals("aperture-priority"))
            return "A";
        if (sceneMode.equals("shutter-speed"))
            return "S";
        if (sceneMode.equals("program-auto"))
            return "P";
        return sceneMode;
    }
}
