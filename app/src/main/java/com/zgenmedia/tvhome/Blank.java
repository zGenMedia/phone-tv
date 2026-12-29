package com.zgenmedia.tvhome;

/**
 * What stands in for a poster nobody has: a film that was announced and never made has none
 * anywhere. The color comes from the title, so the same one looks the same each time and on
 * every version of Phone TV. The web copy is {@code blank} in docs/app/app.js.
 */
final class Blank {
    private Blank() { }

    private static final int[][] COLORS = {{0xFF43357A, 0xFF171327}, {0xFF1F566C, 0xFF0D1C25}, {0xFF6B3347, 0xFF221218}, {0xFF2F6A4F, 0xFF11231B},
            {0xFF6E5325, 0xFF231A0C}, {0xFF314A8C, 0xFF101729}, {0xFF683A6F, 0xFF221324}, {0xFF535B6E, 0xFF181B22}};

    /** The top color and the bottom one. */
    static int[] colors(String title) {
        long n = (title == null ? 0 : title.hashCode()) & 0xFFFFFFFFL;
        return COLORS[(int) (n % COLORS.length)];
    }

    /** The first letter that means something: "The Matrix" is an M. */
    static String letter(String title) {
        String t = title == null ? "" : title.trim().replaceFirst("(?i)^(the|a|an)\\s+(?=\\S)", "");
        for (int i = 0; i < t.length(); i += Character.charCount(t.codePointAt(i))) {
            int c = t.codePointAt(i);
            if (Character.isLetterOrDigit(c)) return new String(Character.toChars(c)).toUpperCase(java.util.Locale.ROOT);
        }
        return "";
    }
}
