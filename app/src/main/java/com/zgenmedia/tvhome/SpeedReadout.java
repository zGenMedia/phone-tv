package com.zgenmedia.tvhome;

import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.FrameMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.util.Locale;

/**
 * A line of numbers in the corner saying how hard the device is working to draw the app:
 * how long a frame takes, how many are late, and how much there is on the page. Off unless
 * turned on in Settings; it is there so that "it feels slow" can be answered with what is slow.
 */
final class SpeedReadout implements Window.OnFrameMetricsAvailableListener {

    /** A frame that takes longer than two refreshes of a 60 Hz screen is one the eye catches. */
    private static final double LATE_MS = 33.4;
    private static final long EVERY_MS = 1000;

    private final Window window;
    private final ViewGroup page;
    private final TextView line;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int frames, late;
    private double total, worst;
    private long lastBuildMs;

    SpeedReadout(Window window, FrameLayout over, ViewGroup page, Ui ui) {
        this.window = window;
        this.page = page;
        line = new TextView(over.getContext());
        line.setTextSize(11);
        line.setTextColor(Color.WHITE);
        line.setBackgroundColor(0xB3000000);
        line.setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3));
        line.setFocusable(false);
        line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        over.addView(line, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
        window.addOnFrameMetricsAvailableListener(this, main);
        main.postDelayed(report, EVERY_MS);
    }

    void pageBuiltIn(long ms) { lastBuildMs = ms; }

    void stop() {
        main.removeCallbacks(report);
        try { window.removeOnFrameMetricsAvailableListener(this); } catch (IllegalArgumentException alreadyGone) { /* window closed first */ }
        if (line.getParent() instanceof ViewGroup) ((ViewGroup) line.getParent()).removeView(line);
    }

    @Override
    public void onFrameMetricsAvailable(Window w, FrameMetrics m, int dropped) {
        double ms = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1e6;
        frames++;
        total += ms;
        worst = Math.max(worst, ms);
        if (ms > LATE_MS) late++;
    }

    private final Runnable report = new Runnable() {
        @Override public void run() {
            line.bringToFront();
            line.setText(text(frames, total, worst, late, count(page), lastBuildMs));
            frames = late = 0;
            total = worst = 0;
            main.postDelayed(this, EVERY_MS);
        }
    };

    static String text(int frames, double total, double worst, int late, int views, long buildMs) {
        if (frames == 0) return String.format(Locale.US, "still · %d views · page built in %d ms", views, buildMs);
        return String.format(Locale.US, "%d frames/s · %.0f ms each · worst %.0f ms · %d%% late · %d views · page built in %d ms",
                frames, total / frames, worst, late * 100 / frames, views, buildMs);
    }

    static int count(View v) {
        int n = 1;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) n += count(((ViewGroup) v).getChildAt(i));
        return n;
    }
}
