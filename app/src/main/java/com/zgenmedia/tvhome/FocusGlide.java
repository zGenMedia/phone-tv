package com.zgenmedia.tvhome;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

/**
 * The focus outline as one thing that travels, rather than a border each card switches on.
 *
 * It is drawn above the whole page. When focus moves to another card it glides there over
 * a fifth of a second, changing size on the way, and from then on it is pinned to that
 * card: it rides along as the page scrolls and grows with the card's zoom. Leaving the
 * cards (for a button, the top menu) fades it out, and it reappears in place, not flown
 * in from wherever it last was.
 *
 * Two things keep it in place. While it travels or fades it runs on the display's own
 * frame clock. Once it has arrived it stops asking for frames and re-measures its card
 * whenever the page draws or anything scrolls, and never otherwise, so a still screen
 * costs nothing.
 */
final class FocusGlide extends Drawable implements ViewTreeObserver.OnGlobalFocusChangeListener, ViewTreeObserver.OnPreDrawListener,
        ViewTreeObserver.OnScrollChangedListener, ViewTreeObserver.OnWindowFocusChangeListener {
    private static final long TRAVEL_MS = 200, FADE_MS = 120;
    /** A scroll settling slowly can sit on one pixel for many frames before its last few; this outlasts that. */
    private static final int STILL_FRAMES = 90;

    private final ViewGroup host;
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF shown = new RectF(), from = new RectF(), to = new RectF();

    private View aim;            // the card the outline belongs to now
    private float radius, opacity, fadeFrom; // fadeFrom: how visible it was when the current fade began
    private long movedAt, fadedAt;
    private boolean enabled, stepping;
    private int still; // frames in a row in which the card hasn't moved
    private final android.view.Choreographer.FrameCallback step = nanos -> {
        stepping = false;
        if (enabled && place()) nextFrame();
    };

    FocusGlide(ViewGroup host, float strokePx) {
        this.host = host;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(strokePx);
        host.getOverlay().add(this);
        host.getViewTreeObserver().addOnGlobalFocusChangeListener(this);
        host.getViewTreeObserver().addOnPreDrawListener(this);
        host.getViewTreeObserver().addOnScrollChangedListener(this);
        host.getViewTreeObserver().addOnWindowFocusChangeListener(this);
    }

    /** A notice opened over the page (or closed): the outline steps aside for it, and comes back after. */
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        if (enabled) { still = 0; nextFrame(); }
    }

    /** Off: cards draw their own outline, as they did before. */
    void setEnabled(boolean on) {
        enabled = on;
        if (!on) { aim = null; opacity = 0; invalidateSelf(); }
    }

    @Override public void onGlobalFocusChanged(View old, View now) {
        if (!enabled) return;
        Object r = now == null ? null : now.getTag(R.id.ring_radius);
        long t = SystemClock.uptimeMillis();
        if (!(r instanceof Float)) {
            // Not a card. Keep the place; just fade.
            if (aim != null) { aim = null; startFade(t); }
            return;
        }
        boolean wasShowing = aim != null || opacity > 0.05f;
        aim = now;
        radius = shapeOf(now, (Float) r);
        from.set(shown);
        movedAt = wasShowing ? t : t - TRAVEL_MS; // nothing to travel from: appear where it belongs
        still = 0;
        startFade(t);
    }

    private void startFade(long t) {
        fadedAt = t;
        fadeFrom = opacity;
        nextFrame();
    }

    private void nextFrame() {
        if (stepping) return;
        stepping = true;
        android.view.Choreographer.getInstance().postFrameCallback(step);
    }

    /** The page is about to draw: make sure the outline is where its card is now. */
    @Override public boolean onPreDraw() {
        if (enabled && place()) nextFrame();
        return true;
    }

    /** Something scrolled. If it carried the card, the outline goes with it, however long it had been still. */
    @Override public void onScrollChanged() {
        if (enabled && aim != null) { still = 0; nextFrame(); }
    }

    /**
     * Works out where the outline belongs this instant and how visible it is.
     *
     * @return true while it is still travelling or fading, and so wants another frame
     */
    private boolean place() {
        long t = SystemClock.uptimeMillis();
        if (aim != null && (!aim.isAttachedToWindow() || !aim.isFocused() || host.isInTouchMode() || !host.hasWindowFocus() || covered(aim))) {
            aim = null;
            fadedAt = t;
            fadeFrom = opacity;
        }
        if (aim == null && !host.isInTouchMode() && host.hasWindowFocus()) {
            // Back from a page that covered it (or from touch): the card still has focus, so no
            // focus change will say so. The outline comes back in place.
            View f = host.findFocus();
            Object r = f == null ? null : f.getTag(R.id.ring_radius);
            if (r instanceof Float && !covered(f)) {
                aim = f;
                radius = shapeOf(f, (Float) r);
                movedAt = t - TRAVEL_MS;
                fadedAt = t;
                fadeFrom = opacity;
            }
        }
        float fade = Math.min(1f, (t - fadedAt) / (float) FADE_MS);
        float before = opacity;
        opacity = aim == null ? Math.max(0f, fadeFrom - fade) : Math.min(1f, fadeFrom + fade);
        boolean changed = opacity != before;
        boolean busy = aim == null ? opacity > 0f : opacity < 1f;
        if (aim != null) {
            if (!measure(aim, to)) return busy;
            float p = Math.min(1f, (t - movedAt) / (float) TRAVEL_MS);
            float eased = Motion.STANDARD.getInterpolation(p);
            float l = from.left + (to.left - from.left) * eased, tp = from.top + (to.top - from.top) * eased;
            float rt = from.right + (to.right - from.right) * eased, b = from.bottom + (to.bottom - from.bottom) * eased;
            if (l != shown.left || tp != shown.top || rt != shown.right || b != shown.bottom) { shown.set(l, tp, rt, b); changed = true; }
            // Its card may still be moving after the journey is over, or only start to (the page scrolls
            // it into view a beat after focus lands). So it stays on the frame clock until the card has
            // been still for a while.
            still = changed ? 0 : still + 1;
            busy |= p < 1f || still < STILL_FRAMES;
        }
        if (changed) invalidateSelf();
        return busy;
    }

    /**
     * Whether a page opened over the card (Settings, a title's details). The card keeps its focus
     * underneath, but the outline belongs to the page on top; left showing, it floated over
     * Settings. A finger on the screen hides it too: it's for the remote.
     */
    private boolean covered(View card) {
        View branch = card;
        while (branch.getParent() instanceof View && branch.getParent() != host) branch = (View) branch.getParent();
        if (branch.getParent() != host) return false;
        for (int i = host.indexOfChild(branch) + 1; i < host.getChildCount(); i++) {
            View above = host.getChildAt(i);
            if (above.getVisibility() == View.VISIBLE && above.getWidth() >= host.getWidth() / 2 && above.getHeight() >= host.getHeight() / 2
                    && above.getTag(R.id.page_cover) != null) return true;
        }
        return false;
    }

    /**
     * Where a card is drawn, in the page's own coordinates: its zoom, every scroller it sits in,
     * and anything above it that is sliding into place. Each view's own matrix is asked for
     * rather than rebuilt from its scale and pivot, because a view that has never been asked
     * can still report a pivot of zero, and the outline then sits off its corner.
     *
     * @return false if the card is no longer under the page
     */
    private boolean measure(View card, RectF out) {
        out.set(0, 0, card.getWidth(), card.getHeight());
        View at = card;
        while (at != host) {
            if (!(at.getParent() instanceof View)) return false;
            at.getMatrix().mapRect(out);
            View parent = (View) at.getParent();
            out.offset(at.getLeft() - parent.getScrollX(), at.getTop() - parent.getScrollY());
            at = parent;
        }
        return true;
    }

    /**
     * The outline's corners follow the button's own: a pill or a round button gets a pill or a
     * circle. A card's corner size on a round button left square corners standing out past it,
     * which looked as if the button were cut off.
     */
    private static float shapeOf(View v, float cardRadius) {
        android.graphics.drawable.Drawable bg = v.getBackground();
        if (bg instanceof android.graphics.drawable.GradientDrawable) {
            android.graphics.drawable.GradientDrawable g = (android.graphics.drawable.GradientDrawable) bg;
            if (g.getShape() == android.graphics.drawable.GradientDrawable.OVAL) return Float.MAX_VALUE;
            if (android.os.Build.VERSION.SDK_INT >= 24) return Math.max(cardRadius, g.getCornerRadius());
        }
        return cardRadius;
    }

    @Override public void draw(Canvas canvas) {
        if (opacity <= 0f || shown.isEmpty()) return;
        stroke.setColor(Ui.RING);
        stroke.setAlpha(Math.round(255 * opacity));
        float half = stroke.getStrokeWidth() / 2f;
        // Never rounder than half the outline's own height: that is already a pill (or a circle).
        float r = Math.min(radius, Math.min(shown.width(), shown.height()) / 2f);
        canvas.drawRoundRect(shown.left + half, shown.top + half, shown.right - half, shown.bottom - half, r, r, stroke);
    }

    @Override public void setAlpha(int alpha) { /* its own fade decides */ }
    @Override public void setColorFilter(ColorFilter filter) { /* always the ring colour */ }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
