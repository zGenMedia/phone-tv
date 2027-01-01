package com.zgenmedia.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * A short word on screen that goes by itself: "Added to History", "Nothing found".
 *
 * It slides in from the right like every other card, at the foot of the picture, and never takes the
 * remote. With no screen of ours to put it on, it is the system's own message instead.
 */
final class Said {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int SHORT = 2600, LONG = 4600;
    /** What was said last, for the tests. */
    static String last = "";

    private Said() { }

    static void say(Context c, int words) { say(c, c.getString(words)); }

    static void say(final Context c, final String words) {
        if (words == null || words.isEmpty()) return;
        last = words;
        Activity a = screen(c);
        FrameLayout on = a == null || a.isFinishing() || a.isDestroyed() ? null : a.findViewById(android.R.id.content);
        if (on == null) { Toast.makeText(c, words, words.length() > 44 ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show(); return; }
        // Over a film it goes on the player's own page, which knows a card is on the picture.
        ViewGroup page = a instanceof PlayerActivity && on.getChildAt(0) instanceof FrameLayout ? (ViewGroup) on.getChildAt(0) : on;
        View had = page.findViewById(R.id.said_line);
        if (had != null) { had.animate().cancel(); page.removeView(had); }
        float dp = a.getResources().getDisplayMetrics().density;
        final TextView t = new TextView(a);
        t.setId(R.id.said_line);
        t.setText(words);
        t.setTextColor(Ui.TEXT);
        t.setTextSize(15);
        t.setMaxLines(4);
        t.setMaxWidth((int) Math.min(420 * dp, a.getResources().getDisplayMetrics().widthPixels - 32 * dp));
        t.setPadding((int) (18 * dp), (int) (12 * dp), (int) (18 * dp), (int) (12 * dp));
        android.graphics.drawable.GradientDrawable back = new android.graphics.drawable.GradientDrawable();
        back.setColor(0xF0161922);
        back.setCornerRadius(16 * dp);
        back.setStroke((int) dp, 0x33FFFFFF);
        t.setBackground(back);
        t.setElevation(12 * dp);
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        android.view.WindowInsets edge = page.getRootWindowInsets();
        int foot = edge == null ? 0 : edge.getSystemWindowInsetBottom();
        lp.setMargins((int) (16 * dp), 0, (int) (16 * dp), (int) (28 * dp) + foot);
        page.addView(t, lp);
        Motion.slideIn(t);
        MAIN.postDelayed(() -> { if (t.getParent() != null) Motion.slideOut(t, () -> { if (t.getParent() != null) ((ViewGroup) t.getParent()).removeView(t); }); },
                words.length() > 44 ? LONG : SHORT);
    }

    /** True while one is up on this page. */
    static boolean on(View page) { return page.findViewById(R.id.said_line) != null; }

    private static Activity screen(Context c) {
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) return (Activity) c;
            c = ((ContextWrapper) c).getBaseContext();
        }
        return ReminderAlarm.front.get(); // asked from the background: the page that is up
    }
}
