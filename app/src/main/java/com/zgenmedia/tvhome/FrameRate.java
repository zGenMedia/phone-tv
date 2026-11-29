package com.zgenmedia.tvhome;

import android.view.Display;
import android.view.Window;
import android.view.WindowManager;

/**
 * Matching the screen to the film.
 *
 * A film shot at 24 frames a second, shown on a screen refreshing 60 times a second, has to
 * hold some frames longer than others; slow pans stutter. A television that can run at 24 or
 * 48 doesn't have that problem, if it is asked to. Phones mostly have one rate and are left alone.
 */
final class FrameRate {

    private FrameRate() {}

    /**
     * The refresh rate to ask for, out of those the screen offers at its present size, or 0
     * to leave it be. Prefers an exact multiple of the film's rate, and of those the lowest.
     */
    static float best(float[] offered, float now, float film) {
        if (film <= 0 || offered == null) return 0;
        // Exactly first: 23.976 and 24 are different rates, and a screen with both should use the right one.
        // Failing that, the near miss (24 for 23.976) is still far better than 60.
        for (float slack : new float[]{EXACT, NEAR}) {
            if (multiple(now, film, slack)) return 0;
            float pick = 0;
            for (float rate : offered) {
                if (multiple(rate, film, slack) && (pick == 0 || rate < pick)) pick = rate;
            }
            if (pick != 0) return pick;
        }
        return 0;
    }

    private static final float EXACT = 0.0005f, NEAR = 0.01f;

    /** 23.976 on a 23.976, 47.95 or 119.88 screen; 25 on 50; and so on. */
    private static boolean multiple(float screen, float film, float slack) {
        if (screen < film * (1 - NEAR)) return false;
        float times = screen / film;
        return Math.round(times) >= 1 && Math.abs(times - Math.round(times)) < slack * Math.round(times);
    }

    /** Asks the screen behind this window to run at a rate that suits the film. True if it was asked to change. */
    static boolean match(Window window, float film) {
        Display display = window.getDecorView().getDisplay();
        if (display == null) return false;
        Display.Mode now = display.getMode();
        Display.Mode[] modes = display.getSupportedModes();
        float[] offered = new float[modes.length];
        int n = 0;
        for (Display.Mode m : modes) {
            if (m.getPhysicalWidth() == now.getPhysicalWidth() && m.getPhysicalHeight() == now.getPhysicalHeight()) offered[n++] = m.getRefreshRate();
        }
        float want = best(java.util.Arrays.copyOf(offered, n), now.getRefreshRate(), film);
        if (want == 0) return false;
        for (Display.Mode m : modes) {
            if (m.getPhysicalWidth() != now.getPhysicalWidth() || m.getPhysicalHeight() != now.getPhysicalHeight()) continue;
            if (Math.abs(m.getRefreshRate() - want) > 0.001f) continue;
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.preferredDisplayModeId = m.getModeId();
            window.setAttributes(lp);
            return true;
        }
        return false;
    }
}
