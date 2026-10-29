package com.multiexpo;

/**
 * Sony's file numbering: "DCIM/100MSDCF/DSC07269" = folder + "DSC" + a 5-digit number. Used to find a file the
 * camera wrote without reporting it. No android.* imports: tested by tools/test.sh.
 */
public final class CardNames {
    private CardNames() {}

    /** The file number in a stored path, or -1 if the name is not Sony's DSCnnnnn. */
    public static int number(String path) {
        if (path == null)
            return -1;
        String name = path.substring(path.lastIndexOf('/') + 1);
        int dot = name.indexOf('.');
        if (dot >= 0)
            name = name.substring(0, dot);
        if (name.length() != 8 || !name.startsWith("DSC"))
            return -1;
        try {
            return Integer.parseInt(name.substring(3));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** The folder part of a stored path ("DCIM/100MSDCF"), or "" if there is none. */
    public static String folder(String path) {
        int slash = path == null ? -1 : path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    /** The stored path of file number n in a folder, without extension, as the camera reports it. */
    public static String path(String folder, int n) {
        String digits = String.valueOf(n);
        while (digits.length() < 5)
            digits = "0" + digits;
        return (folder.length() > 0 ? folder + "/" : "") + "DSC" + digits;
    }
}
