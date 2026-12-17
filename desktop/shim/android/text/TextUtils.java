package android.text;

public final class TextUtils {
    private TextUtils() { }
    public static boolean isEmpty(CharSequence s) { return s == null || s.length() == 0; }
    public static String join(CharSequence sep, Iterable<?> parts) {
        StringBuilder b = new StringBuilder();
        for (Object p : parts) { if (b.length() > 0) b.append(sep); b.append(p); }
        return b.toString();
    }
    public static String join(CharSequence sep, Object[] parts) { return join(sep, java.util.Arrays.asList(parts)); }
    public static boolean equals(CharSequence a, CharSequence b) { return a == b || (a != null && b != null && a.toString().contentEquals(b)); }
}
