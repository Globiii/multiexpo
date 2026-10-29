package com.multiexpo;

/** Plain-Java checks for CardNames (run by tools/test.sh). */
public class CardNamesTest {
    private static int failures;

    static void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) {
        check(CardNames.number("DCIM/100MSDCF/DSC07269") == 7269, "number from a stored path");
        check(CardNames.number("DCIM/100MSDCF/DSC07269.JPG") == 7269, "number with an extension");
        check(CardNames.number("DCIM/100MSDCF/IMG_0001") == -1, "not a Sony name");
        check(CardNames.number(null) == -1, "null");
        check("DCIM/100MSDCF".equals(CardNames.folder("DCIM/100MSDCF/DSC07269")), "folder");
        check("DCIM/100MSDCF/DSC07270".equals(CardNames.path("DCIM/100MSDCF", 7270)), "path");
        check("DCIM/101MSDCF/DSC00042".equals(CardNames.path("DCIM/101MSDCF", 42)), "path pads to 5 digits");
        System.out.println(failures == 0 ? "CardNamesTest OK" : failures + " failure(s)");
        if (failures > 0)
            System.exit(1);
    }
}
