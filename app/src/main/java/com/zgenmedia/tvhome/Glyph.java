package com.zgenmedia.tvhome;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * The small line signs on the live TV menu and its playback buttons: a magnifier, a list, a
 * star and so on. Drawn with a few strokes each on a 24-unit square, so they stay sharp at any
 * size and take the colour they are given; there are no picture files behind them.
 */
final class Glyph extends Drawable {
    static final int SEARCH = 0, LIST = 1, HISTORY = 2, CAPTIONS = 3, SOUND = 4, PICTURE = 5, STAR = 6, STAR_ON = 7, GEAR = 8,
            PREVIOUS = 9, REWIND = 10, PAUSE = 11, PLAY = 12, FORWARD = 13, NEXT = 14;

    private final int kind;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF box = new RectF();

    Glyph(int kind, int color) {
        this.kind = kind;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        setColor(color);
    }

    void setColor(int color) {
        line.setColor(color);
        fill.setColor(color);
        invalidateSelf();
    }

    @Override
    public void draw(Canvas c) {
        float size = Math.min(getBounds().width(), getBounds().height()), u = size / 24f;
        c.save();
        c.translate(getBounds().left + (getBounds().width() - size) / 2f, getBounds().top + (getBounds().height() - size) / 2f);
        c.scale(u, u);
        line.setStrokeWidth(1.9f);
        path.rewind();
        switch (kind) {
            case SEARCH:
                c.drawCircle(10.5f, 10.5f, 6f, line);
                c.drawLine(15f, 15f, 20f, 20f, line);
                break;
            case LIST:
                for (int i = 0; i < 3; i++) {
                    float y = 6.5f + i * 5.5f;
                    c.drawCircle(4.5f, y, 1.2f, fill);
                    c.drawLine(8.5f, y, 20f, y, line);
                }
                break;
            case HISTORY:
                box.set(4f, 4f, 20f, 20f);
                c.drawArc(box, -60f, 300f, false, line);
                c.drawLine(12f, 7.5f, 12f, 12f, line);
                c.drawLine(12f, 12f, 15.2f, 14f, line);
                path.moveTo(3.2f, 4.2f); path.lineTo(4.4f, 9.2f); path.lineTo(9f, 7.2f);
                c.drawPath(path, line);
                break;
            case CAPTIONS:
                box.set(3f, 5.5f, 21f, 18.5f);
                c.drawRoundRect(box, 2.2f, 2.2f, line);
                box.set(6.6f, 9.6f, 11f, 14.4f);
                c.drawArc(box, 50f, 260f, false, line);
                box.set(13f, 9.6f, 17.4f, 14.4f);
                c.drawArc(box, 50f, 260f, false, line);
                break;
            case SOUND:
                path.moveTo(4f, 9.5f); path.lineTo(7.5f, 9.5f); path.lineTo(12f, 5.5f); path.lineTo(12f, 18.5f); path.lineTo(7.5f, 14.5f); path.lineTo(4f, 14.5f); path.close();
                c.drawPath(path, line);
                box.set(10f, 8f, 16.5f, 16f);
                c.drawArc(box, -55f, 110f, false, line);
                box.set(8.5f, 4.5f, 20.5f, 19.5f);
                c.drawArc(box, -50f, 100f, false, line);
                break;
            case PICTURE:
                box.set(3f, 6.5f, 15.5f, 17.5f);
                c.drawRoundRect(box, 1.8f, 1.8f, line);
                path.moveTo(15.5f, 11f); path.lineTo(21f, 7.5f); path.lineTo(21f, 16.5f); path.lineTo(15.5f, 13f);
                c.drawPath(path, line);
                break;
            case STAR:
            case STAR_ON:
                for (int i = 0; i < 10; i++) {
                    double a = -Math.PI / 2 + i * Math.PI / 5;
                    float r = i % 2 == 0 ? 8.6f : 3.7f, x = 12f + (float) Math.cos(a) * r, y = 12.6f + (float) Math.sin(a) * r;
                    if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                path.close();
                c.drawPath(path, kind == STAR_ON ? fill : line);
                if (kind == STAR_ON) c.drawPath(path, line);
                break;
            case GEAR:
                c.drawCircle(12f, 12f, 3f, line);
                c.drawCircle(12f, 12f, 6.6f, line);
                line.setStrokeWidth(2.6f);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    c.drawLine(12f + (float) Math.cos(a) * 7.4f, 12f + (float) Math.sin(a) * 7.4f, 12f + (float) Math.cos(a) * 9.6f, 12f + (float) Math.sin(a) * 9.6f, line);
                }
                break;
            case PREVIOUS:
                c.drawLine(6.5f, 6.5f, 6.5f, 17.5f, line);
                path.moveTo(18f, 6.5f); path.lineTo(9.5f, 12f); path.lineTo(18f, 17.5f); path.close();
                c.drawPath(path, fill);
                c.drawPath(path, line);
                break;
            case NEXT:
                c.drawLine(17.5f, 6.5f, 17.5f, 17.5f, line);
                path.moveTo(6f, 6.5f); path.lineTo(14.5f, 12f); path.lineTo(6f, 17.5f); path.close();
                c.drawPath(path, fill);
                c.drawPath(path, line);
                break;
            case REWIND:
                path.moveTo(11.5f, 7f); path.lineTo(4.5f, 12f); path.lineTo(11.5f, 17f); path.close();
                path.moveTo(19.5f, 7f); path.lineTo(12.5f, 12f); path.lineTo(19.5f, 17f); path.close();
                c.drawPath(path, fill);
                c.drawPath(path, line);
                break;
            case FORWARD:
                path.moveTo(4.5f, 7f); path.lineTo(11.5f, 12f); path.lineTo(4.5f, 17f); path.close();
                path.moveTo(12.5f, 7f); path.lineTo(19.5f, 12f); path.lineTo(12.5f, 17f); path.close();
                c.drawPath(path, fill);
                c.drawPath(path, line);
                break;
            case PAUSE:
                box.set(7f, 5.5f, 10.4f, 18.5f);
                c.drawRoundRect(box, 1f, 1f, fill);
                box.set(13.6f, 5.5f, 17f, 18.5f);
                c.drawRoundRect(box, 1f, 1f, fill);
                break;
            case PLAY:
                path.moveTo(8f, 5.5f); path.lineTo(19f, 12f); path.lineTo(8f, 18.5f); path.close();
                c.drawPath(path, fill);
                c.drawPath(path, line);
                break;
            default:
                break;
        }
        c.restore();
    }

    @Override public void setAlpha(int alpha) { line.setAlpha(alpha); fill.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter f) { line.setColorFilter(f); fill.setColorFilter(f); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
