package com.multiexpo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Plain-Java checks for StackGrid (run by tools/test.sh): order, numbering, dates, grid moves. */
public class StackGridTest {
    private static int failures;

    static void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }

    static final class S implements StackGrid.Dated {
        final String date;
        final int number;

        S(String date, int number) {
            this.date = date;
            this.number = number;
        }

        public String date() { return date; }

        public int number() { return number; }
    }

    public static void main(String[] args) {
        // order: newest first by date, a low number that filled a gap still sorts by its date
        List<S> l = new ArrayList<S>();
        l.add(new S("2026:10:29 09:08:12", 12));
        l.add(new S("2026:10:30 18:01:00", 3));    // newest, saved into a gap
        l.add(new S(null, 1));                     // 0.4.x, no date
        l.add(new S("2026:10:29 09:08:12", 13));   // same date: higher number first
        l.add(new S("0000:00:00 00:00:00", 7));    // unset clock: like no date
        l.add(new S("2025:01:02 03:04:05", 20));
        Collections.sort(l, StackGrid.NEWEST_FIRST);
        int[] want = { 3, 13, 12, 20, 7, 1 };
        for (int i = 0; i < want.length; i++)
            check(l.get(i).number == want[i], "order " + i + ": " + l.get(i).number + " want " + want[i]);

        check(StackGrid.number("MEX00012.JPG") == 12, "number");
        check(StackGrid.number("MEX00012.THM") == 12, "number thm");
        check(StackGrid.number("DSC00012.JPG") == -1, "number dsc");
        check(StackGrid.number("MEXabcde.JPG") == -1, "number junk");
        check(StackGrid.name(12).equals("MEX00012.JPG"), "name");
        check(StackGrid.nextNumber(-1) == 1 && StackGrid.nextNumber(0) == 1 && StackGrid.nextNumber(15) == 16,
                "next number");

        check(StackGrid.longDate("2026:10:29 09:08:12").equals("29.10.2026 09:08"), "long date");
        check(StackGrid.shortDate("2026:10:29 09:08:12").equals("29.10. 09:08"), "short date");
        check(StackGrid.longDate(null).equals("") && StackGrid.shortDate("garbage").equals(""), "no date");

        // grid moves: 10 items, 4 per row (rows 0-3, 4-7, 8-9)
        check(StackGrid.move(0, 10, 4, -1, 0) == 9, "left wraps");
        check(StackGrid.move(9, 10, 4, 1, 0) == 0, "right wraps");
        check(StackGrid.move(1, 10, 4, 0, 1) == 5, "down");
        check(StackGrid.move(6, 10, 4, 0, 1) == 9, "down into a short last row");
        check(StackGrid.move(9, 10, 4, 0, 1) == 9, "down on the last row stays");
        check(StackGrid.move(5, 10, 4, 0, -1) == 1, "up");
        check(StackGrid.move(2, 10, 4, 0, -1) == 2, "up on the first row stays");
        check(StackGrid.move(0, 0, 4, 1, 0) == 0, "empty");

        check(StackGrid.firstRow(0, 4, 3, 0) == 0, "first row");
        check(StackGrid.firstRow(13, 4, 3, 0) == 1, "scroll down one row");
        check(StackGrid.firstRow(2, 4, 3, 2) == 0, "scroll up");
        check(StackGrid.firstRow(9, 4, 3, 1) == 1, "visible: no scroll");

        System.out.println(failures == 0 ? "StackGridTest OK" : "StackGridTest: " + failures + " failures");
        if (failures > 0)
            System.exit(1);
    }
}
