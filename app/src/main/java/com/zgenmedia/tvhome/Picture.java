package com.zgenmedia.tvhome;

/**
 * How the picture is fitted to the screen.
 *
 * Nine of these are plain sizing: the ones Nuvio offers (fit, crop, stretch, two zooms,
 * fit to height, fit to width) and the two every TV remote has, 16:9 and 4:3, which draw
 * the picture in that shape whatever shape it came in. The tenth is the one Windows Media
 * Center called "Zoom 4" and TV makers call Panorama, Wide Zoom or Just: for an old 4:3
 * programme on a widescreen TV. Stretching it evenly makes everyone wide; cropping it
 * loses heads and captions. Panorama keeps the whole picture, top to bottom, holds the
 * middle (where faces are) close to its true shape, and spreads the stretch toward the
 * sides, where the eye forgives it.
 *
 * The maths for that lives here, in plain Java, so it can be checked without a screen;
 * {@link PanoramaView} draws with the same formula in a shader.
 */
final class Picture {
    static final int FIT = 0, FILL = 1, STRETCH = 2, SLIGHT_ZOOM = 3, CINEMA_ZOOM = 4, FIT_HEIGHT = 5, FIT_WIDTH = 6, PANORAMA = 7,
            WIDE = 8, CLASSIC = 9; // 16:9 and 4:3
    /**
     * In the order they're offered. 16:9 sits ahead of Stretch on purpose: on a 16:9 screen
     * the two draw the same picture, and "16:9" is the name people look for.
     */
    static final int[] MODES = {FIT, FILL, WIDE, CLASSIC, STRETCH, PANORAMA, SLIGHT_ZOOM, CINEMA_ZOOM, FIT_HEIGHT, FIT_WIDTH};
    static final int[] NAMES = {R.string.picture_fit, R.string.picture_fill, R.string.picture_stretch, R.string.picture_slight_zoom,
            R.string.picture_cinema_zoom, R.string.picture_fit_height, R.string.picture_fit_width, R.string.picture_panorama,
            R.string.picture_16_9, R.string.picture_4_3};

    /** A picture this close to the screen's own shape has nothing to gain from Panorama. */
    static final float WORTH_BENDING = 1.03f;
    /** Up to here (4:3 on any ordinary widescreen) Panorama shows the whole picture; narrower ones are zoomed a little. */
    private static final float WHOLE_PICTURE = 1.6f;
    /** How much of the widening the middle is spared. All of it would leave the edges stretched fourfold. */
    private static final float SPARED = 0.6f;

    private Picture() {}

    static int name(int mode) { return mode >= 0 && mode < NAMES.length ? NAMES[mode] : NAMES[FIT]; }

    /**
     * The size to draw the video at, centred, for every mode but Panorama. Larger than the
     * screen means the overflow is cropped.
     *
     * @param shape the video's width over its height
     * @return {width, height} in pixels
     */
    static int[] size(int mode, float shape, int screenW, int screenH) {
        if (shape <= 0) return new int[]{screenW, screenH};
        boolean wider = screenW / (float) screenH > shape; // the screen is wider than the picture: bars at the sides
        int fitW = wider ? Math.round(screenH * shape) : screenW;
        int fitH = wider ? screenH : Math.round(screenW / shape);
        switch (mode) {
            case FILL:        return wider ? new int[]{screenW, Math.round(screenW / shape)} : new int[]{Math.round(screenH * shape), screenH};
            case STRETCH:     return new int[]{screenW, screenH};
            case SLIGHT_ZOOM: return new int[]{Math.round(fitW * 1.15f), Math.round(fitH * 1.15f)};
            case CINEMA_ZOOM: return new int[]{Math.round(fitW * 1.33f), Math.round(fitH * 1.33f)};
            case FIT_HEIGHT:  return new int[]{Math.round(screenH * shape), screenH};
            case FIT_WIDTH:   return new int[]{screenW, Math.round(screenW / shape)};
            case WIDE:        return box(16f / 9f, screenW, screenH);
            case CLASSIC:     return box(4f / 3f, screenW, screenH);
            default:          return new int[]{fitW, fitH};
        }
    }

    /**
     * The mode after {@code mode} that looks different on this screen. A widescreen film on a
     * widescreen TV is drawn the same by Fit, Crop, Stretch and the two edge fits, so pressing
     * the button five times to see nothing change would read as broken; those are passed over.
     */
    static int next(int mode, float shape, int screenW, int screenH) {
        int at = 0;
        for (int i = 0; i < MODES.length; i++) if (MODES[i] == seen(mode, shape, screenW, screenH)) at = i;
        for (int step = 1; step <= MODES.length; step++) {
            int candidate = MODES[(at + step) % MODES.length];
            if (seen(candidate, shape, screenW, screenH) == candidate) return candidate;
        }
        return FIT;
    }

    /** The first mode in the list that draws the picture exactly as {@code mode} does here: the name to show for it. */
    static int seen(int mode, float shape, int screenW, int screenH) {
        for (int earlier : MODES) {
            if (earlier == mode) return mode;
            if (same(earlier, mode, shape, screenW, screenH)) return earlier;
        }
        return mode;
    }

    private static boolean same(int a, int b, float shape, int screenW, int screenH) {
        if (shape <= 0) return false;
        float widen = (screenW / (float) screenH) / shape;
        // Panorama only bends a picture narrower than the screen; otherwise it is Fit.
        boolean bendA = a == PANORAMA && widen > WORTH_BENDING, bendB = b == PANORAMA && widen > WORTH_BENDING;
        if (bendA || bendB) return bendA && bendB;
        int[] x = size(a == PANORAMA ? FIT : a, shape, screenW, screenH), y = size(b == PANORAMA ? FIT : b, shape, screenW, screenH);
        return Math.abs(x[0] - y[0]) <= 2 && Math.abs(x[1] - y[1]) <= 2;
    }

    /** The largest box of a given shape that fits the screen; the picture is drawn to fill it. */
    private static int[] box(float shape, int screenW, int screenH) {
        return screenW / (float) screenH > shape ? new int[]{Math.round(screenH * shape), screenH} : new int[]{screenW, Math.round(screenW / shape)};
    }

    // ------------------------------------------------------------------ panorama

    /**
     * How much taller than the screen the picture is drawn in Panorama. For an old TV show on
     * a widescreen this is 1: nothing is trimmed, top or bottom. Only a picture far narrower
     * than that (a phone video held upright) is zoomed, since its sides would otherwise
     * stretch past anything that looks like a picture.
     *
     * @param widen the screen's shape over the picture's: 1.33 for 4:3 on 16:9
     */
    static float panoramaZoom(float widen) { return Math.max(1f, widen / WHOLE_PICTURE); }

    /**
     * How steeply the middle of the screen reads across the picture: 1 is an even stretch,
     * {@code widen} would be the middle in its exact shape. It sits between, nearer exact.
     */
    static float panoramaCentre(float widen) { return 1f + (widen / panoramaZoom(widen) - 1f) * SPARED; }

    /**
     * Where across the picture (-1 left edge, 1 right edge) a place across the screen (-1 … 1) is taken from.
     * A cubic: steep in the middle (true shape), easing off toward the sides (stretched), edge on edge.
     */
    static float panoramaSource(float screenX, float centre) {
        return centre * screenX - (centre - 1f) * screenX * Math.abs(screenX) * Math.abs(screenX);
    }
}
