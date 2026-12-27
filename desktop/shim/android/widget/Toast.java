package android.widget;

import android.content.Context;

/** A short word on screen. The computer app says where it should appear. */
public final class Toast {
    public static final int LENGTH_SHORT = 0, LENGTH_LONG = 1;
    public static volatile java.util.function.Consumer<String> shown = s -> { };
    private final String words;

    private Toast(String words) { this.words = words; }
    public static Toast makeText(Context c, String words, int length) { return new Toast(words); }
    public void show() { shown.accept(words); }
}
