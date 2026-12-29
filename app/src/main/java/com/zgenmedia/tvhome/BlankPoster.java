package com.zgenmedia.tvhome;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

/** A poster drawn from the title, for one that can't be had. Fills whatever picture it's put in. */
final class BlankPoster extends Drawable {
    private final String title, year, letter;
    private final int[] colors;
    private final Paint back = new Paint();
    private final TextPaint words = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private StaticLayout lines;

    /** @param title left out of the drawing when the card already writes it over the picture; see {@link #behind} */
    BlankPoster(String title, String year) { this(title, year, title); }

    /** Only the color and the letter, for a wide card with its title on top. */
    static BlankPoster behind(String title) { return new BlankPoster("", "", title); }

    private BlankPoster(String title, String year, String of) {
        this.title = title == null ? "" : title;
        this.year = year == null ? "" : year;
        letter = Blank.letter(of);
        colors = Blank.colors(of);
    }

    @Override
    protected void onBoundsChange(Rect b) {
        back.setShader(new LinearGradient(0, b.top, 0, b.bottom, colors[0], colors[1], Shader.TileMode.CLAMP));
        lines = null;
        if (title.isEmpty() || b.width() < 8) return;
        int pad = b.width() / 10;
        words.setTypeface(Ui.BOLD);
        words.setTextSize(b.width() / 7.5f);
        lines = StaticLayout.Builder.obtain(title, 0, title.length(), words, b.width() - 2 * pad)
                .setMaxLines(5).setEllipsize(TextUtils.TruncateAt.END).setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).build();
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        int w = b.width(), pad = w / 10;
        c.save();
        c.clipRect(b);
        c.drawRect(b, back);
        boolean wide = w > b.height();
        // The letter, large and faint, running off the corner.
        words.setTypeface(Ui.BOLD);
        words.setColor(0x1FFFFFFF);
        words.setTextSize((wide ? b.height() : w) * 1.15f);
        c.drawText(letter, b.right - words.measureText(letter) * 0.82f, b.top + words.getTextSize() * 0.82f, words);
        float y = b.bottom - pad;
        if (!year.isEmpty()) {
            words.setTypeface(Ui.MEDIUM);
            words.setTextSize(w / 10f);
            words.setColor(0xB3FFFFFF);
            c.drawText(year, b.left + pad, y, words);
            y -= w / 10f * 1.5f;
        }
        if (lines != null) {
            words.setTypeface(Ui.BOLD);
            words.setTextSize(w / 7.5f);
            words.setColor(Color.WHITE);
            c.translate(b.left + pad, y - lines.getHeight());
            lines.draw(c);
        }
        c.restore();
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter f) { }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
