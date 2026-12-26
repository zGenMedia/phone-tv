package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Build;
import android.view.ViewParent;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.PaintDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.StateListDrawable;
import android.graphics.drawable.shapes.RectShape;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.View;
import android.widget.TextView;

/**
 * View-building helpers shared by every screen.
 *
 * Every size goes through {@link #dp} / {@link #text} so the "Display size"
 * setting scales the whole UI uniformly, independent of the system font scale.
 * Colors that the user can change (background, accent) live in the static
 * theme fields and are set once by {@link #applyTheme} before views are built.
 */
final class Ui {
    static final int TEXT = 0xFFFFFFFF;
    static final int TEXT_DIM = 0xFFC4C7CE;
    static final int MUTED = 0xFFB4B8C2;
    static final int CHIP_SELECTED = 0xFFE8EAED;
    static final int ON_LIGHT = 0xFF101114;

    // Theme. Defaults are the look Phone TV has always had.
    static int BG = 0xFF0E0F13;
    static int SURFACE = 0xFF1E2027;
    static int PANEL = 0xFF16171C;
    static int ACCENT = 0xFFF1F3F4;
    static int ON_ACCENT = ON_LIGHT;
    static int RING = 0xFFFFFFFF;

    /** An accent the user can pick in Settings. */
    static final class Palette {
        final int name, accent, onAccent, ring;
        Palette(int name, int accent, int onAccent, int ring) { this.name = name; this.accent = accent; this.onAccent = onAccent; this.ring = ring; }
    }

    static final Palette[] PALETTES = {
            new Palette(R.string.accent_classic, 0xFFF1F3F4, ON_LIGHT, 0xFFFFFFFF),
            new Palette(R.string.accent_ember, 0xFFFFB547, 0xFF1A1205, 0xFFFFD08A),
            new Palette(R.string.accent_crimson, 0xFFE5484D, 0xFFFFFFFF, 0xFFFF9396),
            new Palette(R.string.accent_ocean, 0xFF3E8BFF, 0xFFFFFFFF, 0xFF9CC2FF),
            new Palette(R.string.accent_violet, 0xFF8E6BFF, 0xFFFFFFFF, 0xFFC2B0FF),
            new Palette(R.string.accent_emerald, 0xFF2FBF71, 0xFF04210F, 0xFF8BE3B1),
            new Palette(R.string.accent_rose, 0xFFF2619C, 0xFFFFFFFF, 0xFFFFA6C8),
    };

    static void applyTheme(Prefs prefs) {
        Palette p = PALETTES[Math.max(0, Math.min(PALETTES.length - 1, prefs.accent()))];
        ACCENT = p.accent;
        ON_ACCENT = p.onAccent;
        RING = p.ring;
        boolean black = prefs.pureBlack();
        BG = black ? 0xFF000000 : 0xFF0E0F13;
        SURFACE = black ? 0xFF15161A : 0xFF1E2027;
        PANEL = black ? 0xFF0B0B0D : 0xFF16171C;
    }

    /** The page background at the given opacity (0-255), for scrims that melt into it. */
    static int bg(int alpha) { return (BG & 0x00FFFFFF) | (alpha << 24); }

    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    static final Typeface BOLD = Typeface.create("sans-serif", Typeface.BOLD);

    /** Told whenever a focusable view gains focus, so the screen can scroll it into view smoothly. */
    interface FocusListener { void onFocused(View v); }

    FocusListener onFocus;

    static final int FOCUS_OUTLINE = 0, FOCUS_ZOOM = 1, FOCUS_BOTH = 2;
    static final float[] FOCUS_SCALES = {1.04f, 1.08f, 1.12f};
    static final float[] CARD_RADII = {2f, 8f, 12f, 20f};

    /** How a focused card shows itself; the user picks these in Settings. */
    int focusStyle = FOCUS_BOTH;
    /** The outline is drawn once, above the page, and glides between cards (see FocusGlide). */
    boolean floatingRing;
    float focusScale = FOCUS_SCALES[2];
    float cardRadius = CARD_RADII[2];

    private final Context ctx;
    private float scale;

    Ui(Context ctx, float scale) { this.ctx = ctx; this.scale = scale; }

    void setScale(float s) { scale = s; }

    int dp(float v) { return (int) (v * metrics().density * scale + 0.5f); }

    /** Sets text size in sp, scaled by the Display size setting and the system font scale. */
    void text(TextView t, float sp) {
        float font = ctx.getResources().getConfiguration().fontScale;
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp * metrics().density * font * scale);
    }

    TextView label(CharSequence s, float sp, int color, Typeface face) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextColor(color);
        text(t, sp);
        if (face != null) t.setTypeface(face);
        return t;
    }

    GradientDrawable round(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    static GradientDrawable gradient(GradientDrawable.Orientation o, int... colors) {
        return new GradientDrawable(o, colors);
    }

    /**
     * A scrim that fades one color through uneven stops, which GradientDrawable
     * can't do before Android 10. {@code alphas[i]} (0-1) applies at {@code stops[i]}
     * (0-1) along the axis; horizontal runs left to right, vertical top to bottom.
     */
    static Drawable fade(boolean horizontal, int rgb, float[] stops, float[] alphas) {
        final int[] colors = new int[alphas.length];
        for (int i = 0; i < alphas.length; i++) colors[i] = (rgb & 0x00FFFFFF) | (Math.round(alphas[i] * 255) << 24);
        PaintDrawable d = new PaintDrawable();
        d.setShape(new RectShape());
        d.setShaderFactory(new ShapeDrawable.ShaderFactory() {
            @Override public Shader resize(int w, int h) {
                return new LinearGradient(0, 0, horizontal ? w : 0, horizontal ? 0 : h, colors, stops, Shader.TileMode.CLAMP);
            }
        });
        return d;
    }

    /**
     * Shade for one corner of a picture: darkest at the bottom-left, gone well before the
     * middle. It sits under a block of text so the text reads and the rest of the picture is
     * left as it was made.
     */
    static Drawable corner(int rgb, float[] stops, float[] alphas) {
        final int[] colors = new int[alphas.length];
        for (int i = 0; i < alphas.length; i++) colors[i] = (rgb & 0x00FFFFFF) | (Math.round(alphas[i] * 255) << 24);
        PaintDrawable d = new PaintDrawable();
        d.setShape(new RectShape());
        d.setShaderFactory(new ShapeDrawable.ShaderFactory() {
            @Override public Shader resize(int w, int h) {
                Shader s = new android.graphics.RadialGradient(0, h * 0.70f, Math.max(1, w), colors, stops, Shader.TileMode.CLAMP);
                android.graphics.Matrix tall = new android.graphics.Matrix();
                tall.setScale(1f, h * 0.95f / Math.max(1, w), 0, h * 0.70f);
                s.setLocalMatrix(tall);
                return s;
            }
        });
        return d;
    }

    /** Touch ripple; pass null content to use it as a foreground over images. */
    Drawable ripple(Drawable content) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(20));
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, content == null ? mask : null);
    }

    TextView pill(CharSequence s, int bg, int fg) {
        TextView b = label(s, 13, fg, MEDIUM);
        b.setPadding(dp(16), dp(9), dp(16), dp(9));
        // Under the remote a button turns solid white with dark text and grows a little:
        // a colour change reads from across a room where a thin outline doesn't.
        StateListDrawable fill = new StateListDrawable();
        fill.addState(new int[]{android.R.attr.state_focused}, here(20));
        fill.addState(new int[]{}, round(bg, 20));
        b.setBackground(ripple(fill));
        b.setTextColor(new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_focused}, {}}, new int[]{0xFF111317, fg}));
        b.setFocusable(true);
        b.setClickable(true);
        b.setRevealOnFocusHint(false);
        b.setOnFocusChangeListener((view, has) -> {
            lift(view, has);
            if (has && onFocus != null) onFocus.onFocused(view);
        });
        return b;
    }

    /**
     * How a button looks under the remote: solid white with a thick band of the accent colour
     * round it. White alone got lost beside other light buttons; the band is what says "here".
     */
    GradientDrawable here(float radiusDp) {
        GradientDrawable d = round(Color.WHITE, radiusDp);
        d.setStroke(Math.max(4, dp(3f)), ACCENT);
        return d;
    }

    /** A button under the remote also grows and comes forward, so it stands out of its row. */
    static void lift(View v, boolean focused) {
        if (focused) makeRoom(v);
        Motion.scale(v, focused ? 1.12f : 1f);
        v.setTranslationZ(focused ? 12f : 0f);
    }

    /**
     * A choice chip (season, Library part, sort). Chosen: tinted with the accent and outlined.
     * Under the remote: solid white, like every button, so "chosen" and "here" never look alike.
     */
    void chipStyle(TextView chip, boolean chosen) {
        GradientDrawable picked = round((ACCENT & 0x00FFFFFF) | 0x4D000000, 18);
        picked.setStroke(Math.max(2, dp(1.5f)), ACCENT);
        StateListDrawable fill = new StateListDrawable();
        fill.addState(new int[]{android.R.attr.state_focused}, here(18));
        fill.addState(new int[]{}, chosen ? picked : round(0x26FFFFFF, 18));
        chip.setBackground(ripple(fill));
        chip.setTextColor(new ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{0xFF111317, TEXT}));
        chip.setTypeface(chosen ? BOLD : MEDIUM);
        chip.setForeground(null);
        chip.setRevealOnFocusHint(false);
        chip.setOnFocusChangeListener((view, has) -> {
            lift(view, has);
            if (has && onFocus != null) onFocus.onFocused(view);
        });
    }

    /** The main action on a screen, in the accent color. */
    TextView primary(CharSequence s) {
        // Not filled with the accent colour any more: a coloured button read as "the remote is
        // here" even after it had moved on. The main action is the brighter, bolder one;
        // colour and white are kept for where the remote actualy is.
        TextView b = pill(s, 0x59FFFFFF, TEXT);
        b.setTypeface(BOLD);
        return b;
    }

    /**
     * Cards and tiles: an outline, a slight zoom, or both on focus (see focusStyle),
     * so someone ten feet away with a remote can always see where they are.
     */
    void focusable(View v) {
        v.setFocusable(true);
        v.setClickable(true);
        StateListDrawable fx = new StateListDrawable();
        if (focusStyle != FOCUS_ZOOM) {
            if (floatingRing) v.setTag(R.id.ring_radius, (float) dp(cardRadius));
            else fx.addState(new int[]{android.R.attr.state_focused}, ring(cardRadius));
        }
        fx.addState(new int[]{}, ripple(null));
        v.setForeground(fx);
        // ScrollView's built-in reveal jumps instantly; we scroll ourselves (see FocusListener).
        v.setRevealOnFocusHint(false);
        v.setOnFocusChangeListener((view, has) -> {
            if (has) unclip(view);
            if (focusStyle != FOCUS_OUTLINE) Motion.scale(view, has ? focusScale : 1f);
            raise(view, has);
            if (has && onFocus != null) onFocus.onFocused(view);
        });
    }

    /**
     * Draws the focused card above its neighbours. A row draws its cards left to right, so a
     * card that grows on focus was overlapped by the one after it. Lifting it (and whatever
     * holds it in the row) a step in Z puts it on top; its shadow is kept off, the outline
     * does that job.
     */
    /**
     * A focused button grows a little and its outline sits just outside it. Whatever holds it
     * used to clip it to its own edges, so buttons at the end of a row or in a small bar showed
     * flat sides. Each holder up to the nearest scroller now lets it draw past its edges, and
     * the scroller lets it use its padding. Done once per holder.
     */
    static void unclip(View v) {
        ViewParent p = v.getParent();
        while (p instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) p;
            if (g instanceof android.widget.ScrollView || g instanceof android.widget.HorizontalScrollView
                    || g instanceof androidx.core.widget.NestedScrollView || g.getClass().getName().endsWith("RecyclerView")) {
                if (g.getClipToPadding()) g.setClipToPadding(false);
                return; // the scroller itself must keep clipping, or off-screen cards would show
            }
            if (g.getClipChildren()) g.setClipChildren(false);
            if (g.getClipToPadding()) g.setClipToPadding(false);
            p = g.getParent();
        }
    }

    /**
     * The same for a button that lifts, in a strip that scrolls sideways or not. Such a strip fits
     * its buttons exactly, so one that grew had its band cut flat along the strip's edges. The
     * strip gets a little room on each side, taken back from its margins so that nothing moves,
     * and still hides what is scrolled out of it.
     */
    static void makeRoom(View v) {
        ViewParent p = v.getParent();
        while (p instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) p;
            if (g instanceof android.widget.ScrollView || g instanceof androidx.core.widget.NestedScrollView || g.getClass().getName().endsWith("RecyclerView")) return;
            if (g instanceof android.widget.HorizontalScrollView) roomAround(g, v);
            if (g.getClipChildren()) g.setClipChildren(false);
            if (g.getClipToPadding()) g.setClipToPadding(false);
            p = g.getParent();
        }
    }

    private static void roomAround(android.view.ViewGroup strip, View button) {
        if (strip.getClipToOutline()) return; // done before
        // Its holder no longer clips it, so it clips itself.
        strip.setOutlineProvider(android.view.ViewOutlineProvider.BOUNDS);
        strip.setClipToOutline(true);
        if (!(strip.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams)) return;
        int need = Math.round(8 * strip.getResources().getDisplayMetrics().density + button.getWidth() * 0.06f);
        int l = Math.max(0, need - strip.getPaddingLeft()), t = Math.max(0, need - strip.getPaddingTop());
        int r = Math.max(0, need - strip.getPaddingRight()), b = Math.max(0, need - strip.getPaddingBottom());
        if (l + t + r + b == 0) return;
        android.view.ViewGroup.MarginLayoutParams lp = (android.view.ViewGroup.MarginLayoutParams) strip.getLayoutParams();
        lp.setMargins(lp.leftMargin - l, lp.topMargin - t, lp.rightMargin - r, lp.bottomMargin - b);
        strip.setPadding(strip.getPaddingLeft() + l, strip.getPaddingTop() + t, strip.getPaddingRight() + r, strip.getPaddingBottom() + b);
        strip.setLayoutParams(lp);
    }

    static void raise(View card, boolean up) {
        View at = card;
        while (at != null) {
            float z = up ? 8f : 0f;
            if (at.getTranslationZ() != z) {
                if (up && Build.VERSION.SDK_INT >= 28) { at.setOutlineAmbientShadowColor(Color.TRANSPARENT); at.setOutlineSpotShadowColor(Color.TRANSPARENT); }
                at.setTranslationZ(z);
            }
            ViewParent p = at.getParent();
            // Up to the card's place in its row; the row itself doesn't move.
            if (!(p instanceof View) || p.getParent() instanceof android.widget.HorizontalScrollView
                    || p.getParent() instanceof android.widget.ScrollView || p instanceof android.widget.ScrollView) break;
            at = (View) p;
        }
    }

    /**
     * The same focus treatment as {@link #focusable} for a round view such as an actor's photo:
     * the view is clipped to a circle and the ring follows it. The view must be laid out square.
     */
    void focusableCircle(View v) {
        GradientDrawable disc = new GradientDrawable();
        disc.setShape(GradientDrawable.OVAL);
        disc.setColor(SURFACE);
        v.setBackground(disc);
        v.setClipToOutline(true);
        v.setFocusable(true);
        v.setClickable(true);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Color.TRANSPARENT);
        ring.setStroke(Math.max(5, dp(4f)), Color.WHITE); // bold and white: a face is busy, a thin ring gets lost in it
        StateListDrawable fx = new StateListDrawable();
        fx.addState(new int[]{android.R.attr.state_focused}, ring);
        fx.addState(new int[]{}, ripple(null));
        v.setForeground(fx);
        v.setRevealOnFocusHint(false);
        v.setOnFocusChangeListener((view, has) -> {
            Motion.scale(view, has ? Math.max(focusScale, 1.12f) : 1f);
            if (has && onFocus != null) onFocus.onFocused(view);
        });
    }

    /** Ring only, for buttons and chips that already have their own ripple background. */
    void focusRing(View v, float radiusDp) {
        StateListDrawable fx = new StateListDrawable();
        fx.addState(new int[]{android.R.attr.state_focused}, ring(radiusDp));
        v.setForeground(fx);
        v.setRevealOnFocusHint(false);
        v.setOnFocusChangeListener((view, has) -> { if (has && onFocus != null) onFocus.onFocused(view); });
    }

    /**
     * A small round button (back arrow, search): under the remote it fills white inside the
     * accent band and its picture turns dark, the same as every other button.
     */
    void roundButton(View v, float radiusDp, int restColor) {
        StateListDrawable fill = new StateListDrawable();
        fill.addState(new int[]{android.R.attr.state_focused}, here(radiusDp));
        fill.addState(new int[]{}, round(restColor, radiusDp));
        v.setBackground(ripple(fill));
        v.setForeground(null);
        ColorStateList ink = new ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{0xFF111317, TEXT});
        if (v instanceof TextView) ((TextView) v).setTextColor(ink);
        if (v instanceof android.widget.ImageView) ((android.widget.ImageView) v).setImageTintList(ink);
        v.setFocusable(true);
        v.setRevealOnFocusHint(false);
        v.setOnFocusChangeListener((view, has) -> {
            lift(view, has);
            if (has && onFocus != null) onFocus.onFocused(view);
        });
    }

    GradientDrawable ring(float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.TRANSPARENT);
        d.setStroke(Math.max(3, dp(2.5f)), RING);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    /**
     * Text with a true outline around each letter (drawn as a stroke under the fill), for
     * subtitles that must read on any picture. Zero width: an ordinary TextView.
     */
    static final class OutlinedText extends android.widget.TextView {
        private float outlinePx;
        private boolean stroking;

        OutlinedText(Context c) { super(c); }

        void outline(float px) { outlinePx = px; invalidate(); }

        @Override public void invalidate() { if (!stroking) super.invalidate(); }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            if (outlinePx <= 0) { super.onDraw(canvas); return; }
            android.content.res.ColorStateList fill = getTextColors();
            android.graphics.Paint p = getPaint();
            stroking = true;
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            p.setStrokeWidth(outlinePx * 2);
            setTextColor(Color.BLACK);
            super.onDraw(canvas);
            p.setStyle(android.graphics.Paint.Style.FILL);
            setTextColor(fill);
            stroking = false;
            super.onDraw(canvas);
        }
    }

    /** An ImageView that places its picture by a rule the stock scale types don't offer. */
    abstract static class PlacedImageView extends Art {
        PlacedImageView(Context c) { super(c); setScaleType(ScaleType.MATRIX); }

        @Override protected boolean setFrame(int l, int t, int r, int b) {
            boolean changed = super.setFrame(l, t, r, b);
            place();
            return changed;
        }

        @Override public void setImageDrawable(Drawable d) { super.setImageDrawable(d); place(); }

        private void place() {
            Drawable d = getDrawable();
            if (d == null || getWidth() == 0 || d.getIntrinsicWidth() <= 0 || d.getIntrinsicHeight() <= 0) return;
            android.graphics.Matrix m = new android.graphics.Matrix();
            arrange(m, getWidth(), getHeight(), d.getIntrinsicWidth(), d.getIntrinsicHeight());
            setImageMatrix(m);
        }

        /** Fills {@code m} to map a picture of {@code iw x ih} into a view of {@code w x h}. */
        abstract void arrange(android.graphics.Matrix m, float w, float h, float iw, float ih);
    }

    /**
     * Fills its bounds like CENTER_CROP but keeps the top of the picture, so faces and
     * titles near the top of wide artwork aren't cut off in a short, wide banner.
     * {@code biasX} picks which part survives a sideways crop: 0 left, 0.5 centre, 1 right.
     */
    static final class TopCropImageView extends PlacedImageView {
        private final float biasX;

        TopCropImageView(Context c) { this(c, 0.5f); }

        TopCropImageView(Context c, float biasX) { super(c); this.biasX = biasX; }

        @Override void arrange(android.graphics.Matrix m, float w, float h, float iw, float ih) {
            float s = Math.max(w / iw, h / ih);
            m.setScale(s, s);
            m.postTranslate((w - iw * s) * biasX, 0);
        }
    }

    /** Fits a title logo inside its box, resting bottom-left so it lines up with the text under it. */
    static final class LogoView extends PlacedImageView {
        private float haloPx;
        private android.graphics.Bitmap halo, haloOf;
        private final int[] haloAt = new int[2];
        private final android.graphics.Paint haloPaint = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);

        LogoView(Context c) { super(c); }

        /**
         * Puts a soft dark copy of the logo's own shape behind it, a little larger than the
         * logo, so it reads on any picture without the picture having to be dimmed.
         *
         * @param px how far the dark spreads past the logo's edge, on screen
         */
        void halo(float px) { haloPx = px; haloOf = null; invalidate(); }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            Drawable d = getDrawable();
            if (haloPx > 0 && d instanceof android.graphics.drawable.BitmapDrawable) {
                android.graphics.Bitmap logo = ((android.graphics.drawable.BitmapDrawable) d).getBitmap();
                if (logo != haloOf) spread(logo);
                if (halo != null) {
                    canvas.save();
                    canvas.concat(getImageMatrix());
                    haloPaint.setColor(0xD9000000);
                    // Twice: one pass is a haze, two is dark enough under white lettering.
                    canvas.drawBitmap(halo, haloAt[0], haloAt[1], haloPaint);
                    canvas.drawBitmap(halo, haloAt[0], haloAt[1], haloPaint);
                    canvas.restore();
                }
            }
            super.onDraw(canvas);
        }

        /** The logo's outline, blurred outwards. Made once per picture. */
        private void spread(android.graphics.Bitmap logo) {
            haloOf = logo;
            halo = null;
            if (logo == null || logo.isRecycled() || getWidth() == 0) return;
            float[] m = new float[9];
            getImageMatrix().getValues(m);
            float scale = m[android.graphics.Matrix.MSCALE_X] <= 0 ? 1f : m[android.graphics.Matrix.MSCALE_X];
            android.graphics.Paint blur = new android.graphics.Paint();
            blur.setMaskFilter(new android.graphics.BlurMaskFilter(Math.max(1f, haloPx / scale), android.graphics.BlurMaskFilter.Blur.NORMAL));
            try { halo = logo.extractAlpha(blur, haloAt); }
            catch (RuntimeException noPixels) { halo = null; } // a picture held only on the graphics chip
        }

        @Override void arrange(android.graphics.Matrix m, float w, float h, float iw, float ih) {
            float s = Math.min(w / iw, h / ih);
            m.setScale(s, s);
            m.postTranslate(0, h - ih * s);
        }
    }

    private DisplayMetrics metrics() { return ctx.getResources().getDisplayMetrics(); }
}
