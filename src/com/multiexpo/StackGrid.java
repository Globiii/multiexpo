package com.multiexpo;

import java.util.Comparator;

/**
 * The order, numbering and grid navigation of the saved stacks (GridScreen, SavedStacks).
 *
 * Order: by the time the first shot was taken (EXIF "yyyy:MM:dd HH:mm:ss", from the stack record or the save's EXIF),
 * newest first. Not by number: up to 0.7.3 a save took the lowest free number, so after a deletion a new save filled
 * the gap and showed up among the old ones. Not by file time either: the camera's Android clock is never set. Saves
 * without a date (0.4.x) come last, by number.
 * No android.* imports: tested by tools/test.sh.
 */
public final class StackGrid {
    private StackGrid() {}

    /** A saved stack's sort key. */
    public interface Dated {
        /** EXIF date "yyyy:MM:dd HH:mm:ss", or null if unknown. */
        String date();

        /** The nnnnn of MEXnnnnn.JPG. */
        int number();
    }

    /** Newest first; undated last; equal dates by number, highest first. */
    public static final Comparator<Dated> NEWEST_FIRST = new Comparator<Dated>() {
        public int compare(Dated a, Dated b) {
            String da = valid(a.date()) ? a.date() : null, db = valid(b.date()) ? b.date() : null;
            if (da != null && db != null) {
                int c = db.compareTo(da);  // the EXIF format sorts as text
                if (c != 0)
                    return c;
            } else if (da != null) {
                return -1;
            } else if (db != null) {
                return 1;
            }
            return b.number() < a.number() ? -1 : b.number() > a.number() ? 1 : 0;
        }
    };

    /** True for "yyyy:MM:dd HH:mm..." with digits where they belong (cameras write "0000:00:00 00:00:00" unset). */
    static boolean valid(String d) {
        if (d == null || d.length() < 16 || d.startsWith("0000"))
            return false;
        for (int i = 0; i < 16; i++) {
            char ch = d.charAt(i);
            boolean sep = i == 4 || i == 7 || i == 10 || i == 13;
            if (sep ? !(ch == ':' || ch == ' ' || ch == '-') : (ch < '0' || ch > '9'))
                return false;
        }
        return true;
    }

    /** The nnnnn of "MEXnnnnn.JPG" (any extension), or -1. */
    public static int number(String name) {
        if (name == null || name.length() < 8 || !name.startsWith("MEX"))
            return -1;
        try {
            return Integer.parseInt(name.substring(3, 8));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** "MEXnnnnn.JPG" for a number. */
    public static String name(int number) {
        String digits = String.valueOf(number);
        while (digits.length() < 5)
            digits = "0" + digits;
        return "MEX" + digits + ".JPG";
    }

    /** The number for a new save: one more than the highest in use, so numbers only ever grow. */
    public static int nextNumber(int highestInUse) {
        return Math.max(0, highestInUse) + 1;
    }

    /** "29.10.2026 09:08" from an EXIF date, or "" if there is none. */
    public static String longDate(String exif) {
        if (!valid(exif))
            return "";
        return exif.substring(8, 10) + "." + exif.substring(5, 7) + "." + exif.substring(0, 4) + " "
                + exif.substring(11, 16);
    }

    /** "29.10. 09:08" from an EXIF date, or "" if there is none. */
    public static String shortDate(String exif) {
        if (!valid(exif))
            return "";
        return exif.substring(8, 10) + "." + exif.substring(5, 7) + ". " + exif.substring(11, 16);
    }

    /**
     * Moves the selection in a grid of count items, cols per row: dx steps along the order (wrapping around at the
     * ends, like the full-screen viewer), dy whole rows (stopping at the first and last row).
     */
    public static int move(int index, int count, int cols, int dx, int dy) {
        if (count <= 0)
            return 0;
        if (dx != 0)
            return ((index + dx) % count + count) % count;
        int to = index + dy * cols;
        if (to < 0)
            return index % cols < count ? index % cols : 0;
        if (to >= count) {
            int lastRow = (count - 1) / cols;
            return index / cols == lastRow ? index : count - 1;
        }
        return to;
    }

    /** The first row to show so the selection is visible, scrolling as little as possible. */
    public static int firstRow(int index, int cols, int rows, int currentFirstRow) {
        int row = index / cols;
        if (row < currentFirstRow)
            return row;
        if (row >= currentFirstRow + rows)
            return row - rows + 1;
        return currentFirstRow;
    }
}
