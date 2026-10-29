package com.multiexpo;

/** Plain-Java checks for Exposure (run by tools/test.sh; no JUnit, no android.jar). */
public class ExposureTest {
    private static int failures;

    static void eq(String expected, String actual) {
        if (!expected.equals(actual)) {
            failures++;
            System.out.println("FAIL expected <" + expected + "> got <" + actual + ">");
        }
    }

    public static void main(String[] args) {
        eq("1/250", Exposure.shutter(1, 250));
        eq("1/4000", Exposure.shutter(1, 4000));
        eq("2\"", Exposure.shutter(2, 1));
        eq("30\"", Exposure.shutter(30, 1));
        eq("0.3\"", Exposure.shutter(3, 10));
        eq("1.3\"", Exposure.shutter(13, 10));
        eq("2.5\"", Exposure.shutter(5, 2));
        eq("--", Exposure.shutter(0, 0));

        eq("F5.6", Exposure.aperture(560));
        eq("F1.8", Exposure.aperture(180));
        eq("F2.0", Exposure.aperture(200));
        eq("F11", Exposure.aperture(1100));
        eq("F22", Exposure.aperture(2200));
        eq("F--", Exposure.aperture(0));

        eq("ISO 400", Exposure.iso(400, 0));
        eq("ISO 400", Exposure.iso(400, 800));
        eq("ISO 800 A", Exposure.iso(0, 800));
        eq("ISO AUTO", Exposure.iso(0, 0));

        eq("M", Exposure.mode("manual-exposure"));
        eq("A", Exposure.mode("aperture-priority"));
        eq("S", Exposure.mode("shutter-speed"));
        eq("P", Exposure.mode("program-auto"));

        System.out.println(failures == 0 ? "ExposureTest OK" : failures + " failure(s)");
        if (failures > 0)
            System.exit(1);
    }
}
