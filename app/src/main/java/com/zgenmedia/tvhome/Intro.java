package com.zgenmedia.tvhome;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * The first second of Phone TV: its mark, its name, and a ring turning while the home page
 * gets its rows. It stays until there is something to show (and at least long enough to be
 * seen, never longer than a few seconds), then fades to the page underneath.
 *
 * Drawn, not laid out from images: the mark is the same shape as the app's icon, in the accent
 * the viewer chose, so it follows the theme and costs nothing to load.
 */
final class Intro extends View {
    interface Ready { boolean now(); }

    private static final long SHORTEST_MS = 900, LONGEST_MS = 6000, IN_MS = 420, OUT_MS = 280;

    private final Ui ui;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Path play = new Path();
    private final String name, line;
    private final long born = android.os.SystemClock.uptimeMillis();
    private final ValueAnimator turn;
    private Ready ready;
    private boolean leaving;
    private Shader wash, glow;
    private int washW, washH;

    private Intro(Context c, Ui ui, String name, String line) {
        super(c);
        this.ui = ui;
        this.name = name;
        this.line = line;
        setClickable(true); // touches stop here, not on the page loading underneath
        // A steady tick drives the ring and looks, each frame, at whether the page is ready.
        turn = ValueAnimator.ofFloat(0f, 1f);
        turn.setDuration(1100);
        turn.setRepeatCount(ValueAnimator.INFINITE);
        turn.setInterpolator(new android.view.animation.LinearInterpolator());
        turn.addUpdateListener(a -> invalidate());
    }

    /**
     * Looks ten times a second at whether the page is ready. A plain timer, not the ring's
     * animation: on a TV with animations switched off in Developer options the ring never
     * ticks, and the intro must still go.
     */
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            check();
            if (!leaving) postDelayed(this, 100);
        }
    };

    /** Puts the intro over everything in {@code root}. It removes itself. */
    static Intro show(FrameLayout root, Ui ui, String name, String line, Ready ready) {
        Intro i = new Intro(root.getContext(), ui, name, line);
        i.ready = ready;
        root.addView(i, new FrameLayout.LayoutParams(-1, -1));
        i.setElevation(ui.dp(40));
        i.turn.start();
        i.postDelayed(i.watch, 100);
        return i;
    }

    private void check() {
        if (leaving) return;
        long age = android.os.SystemClock.uptimeMillis() - born;
        if (age < SHORTEST_MS) return;
        if (age >= LONGEST_MS || ready == null || ready.now()) leave();
    }

    /** Fades out now, whatever the page is doing. */
    void leave() {
        if (leaving) return;
        leaving = true;
        animate().alpha(0f).setDuration(OUT_MS).start();
        // Taken away on a timer of its own, for the same reason as the watch above.
        postDelayed(() -> {
            turn.cancel();
            if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
        }, OUT_MS + 40);
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        turn.cancel();
    }

    @Override public boolean onTouchEvent(MotionEvent e) { return true; }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        int accent = Ui.ACCENT;
        if (wash == null || washW != w || washH != h) {
            washW = w;
            washH = h;
            // The page's own background, warmed at the top by the accent.
            wash = new LinearGradient(0, 0, 0, h, new int[]{mix(Ui.BG, accent, 0.16f), mix(Ui.BG, accent, 0.05f), Ui.BG}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
            glow = new RadialGradient(w / 2f, h * 0.44f, Math.max(w, h) * 0.42f, new int[]{(accent & 0xFFFFFF) | 0x2A000000, accent & 0xFFFFFF}, null, Shader.TileMode.CLAMP);
        }
        p.setStyle(Paint.Style.FILL);
        p.setShader(wash);
        c.drawRect(0, 0, w, h, p);
        p.setShader(glow);
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);

        // The mark and the name come up together over the first moments.
        float in = Math.min(1f, (android.os.SystemClock.uptimeMillis() - born) / (float) IN_MS);
        float eased = 1f - (1f - in) * (1f - in) * (1f - in);
        float s = Math.min(w, h) * 0.20f * (0.9f + 0.1f * eased); // the mark's width
        float cx = w / 2f, cy = h * 0.40f;
        int alpha = (int) (255 * eased);

        float mh = s * 0.66f, stroke = s * 0.085f;
        p.setColor(accent);
        p.setAlpha(alpha);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(stroke);
        box.set(cx - s / 2f, cy - mh / 2f, cx + s / 2f, cy + mh / 2f);
        c.drawRoundRect(box, s * 0.14f, s * 0.14f, p);
        p.setStyle(Paint.Style.FILL);
        float a = s * 0.14f, px = cx + s * 0.02f;
        play.rewind();
        play.moveTo(px - a * 0.85f, cy - a);
        play.lineTo(px + a * 0.95f, cy);
        play.lineTo(px - a * 0.85f, cy + a);
        play.close();
        c.drawPath(play, p);
        p.setColor(Ui.TEXT);
        p.setAlpha(alpha);
        box.set(cx - s * 0.2f, cy + mh / 2f + s * 0.08f, cx + s * 0.2f, cy + mh / 2f + s * 0.15f);
        c.drawRoundRect(box, s * 0.035f, s * 0.035f, p);

        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Ui.BOLD);
        text.setTextSize(s * 0.30f);
        text.setColor(Ui.TEXT);
        text.setAlpha(alpha);
        float nameY = cy + mh / 2f + s * 0.52f;
        c.drawText(name, cx, nameY, text);
        text.setTypeface(Ui.MEDIUM);
        text.setTextSize(s * 0.105f);
        text.setColor(Ui.TEXT_DIM);
        text.setAlpha((int) (alpha * 0.9f));
        c.drawText(line, cx, nameY + s * 0.20f, text);

        // The ring: a faint circle with a bright quarter going round it.
        float r = s * 0.09f, ry = nameY + s * 0.52f, turned = (Float) turn.getAnimatedValue() * 360f;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(2f, s * 0.018f));
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(Color.WHITE);
        p.setAlpha((int) (40 * eased));
        c.drawCircle(cx, ry, r, p);
        p.setColor(accent);
        p.setAlpha(alpha);
        box.set(cx - r, ry - r, cx + r, ry + r);
        c.drawArc(box, turned - 90f, 96f, false, p);
        p.setStrokeCap(Paint.Cap.BUTT);
    }

    private static int mix(int from, int to, float t) {
        int r = (int) (Color.red(from) + (Color.red(to) - Color.red(from)) * t), g = (int) (Color.green(from) + (Color.green(to) - Color.green(from)) * t),
                b = (int) (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t);
        return Color.rgb(r, g, b);
    }
}
