package com.zgenmedia.tvhome;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * A row of buttons that goes onto a second line (and a third) when it doesn't fit across,
 * as it doesnt with large text on a small screen. Laid out one line at a time, each line's
 * buttons centred on it; a divider that would start a line is left off.
 *
 * It is still a LinearLayout to whatever adds buttons to it, so nothing that builds the row
 * had to change. {@link #below} and {@link #above} say where Down and Up go between lines,
 * since the line under may be shorter than the one the remote is on.
 */
final class WrapRow extends LinearLayout {
    /** Where each line starts, as an index into the children. */
    private final List<Integer> starts = new ArrayList<>();

    WrapRow(Context c) {
        super(c);
        setOrientation(HORIZONTAL);
    }

    private static boolean divider(View v) { return !v.isFocusable() && !(v instanceof android.widget.TextView); }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int room = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
        boolean bounded = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED;
        starts.clear();
        int x = 0, lineH = 0, total = 0, widest = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            measureChildWithMargins(v, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), 0, heightSpec, 0);
            LayoutParams lp = (LayoutParams) v.getLayoutParams();
            int w = v.getMeasuredWidth() + lp.leftMargin + lp.rightMargin, h = v.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;
            if (starts.isEmpty() || (bounded && x > 0 && x + w > room && !divider(v))) {
                // A new line: anything that was on the old one is done.
                if (!starts.isEmpty()) { total += lineH; widest = Math.max(widest, x); }
                starts.add(i);
                x = 0;
                lineH = 0;
                if (divider(v) && i > 0) continue; // no divider at the start of a line
            }
            if (bounded && x > 0 && x + w > room && divider(v)) continue; // nor at the end of one
            x += w;
            lineH = Math.max(lineH, h);
        }
        total += lineH;
        widest = Math.max(widest, x);
        int width = bounded ? MeasureSpec.getSize(widthSpec) : widest + getPaddingLeft() + getPaddingRight();
        setMeasuredDimension(width, resolveSize(total + getPaddingTop() + getPaddingBottom(), heightSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int room = r - l - getPaddingLeft() - getPaddingRight();
        int y = getPaddingTop();
        for (int line = 0; line < starts.size(); line++) {
            int from = starts.get(line), to = line + 1 < starts.size() ? starts.get(line + 1) : getChildCount();
            int lineH = 0;
            for (int i = from; i < to; i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                LayoutParams lp = (LayoutParams) v.getLayoutParams();
                lineH = Math.max(lineH, v.getMeasuredHeight() + lp.topMargin + lp.bottomMargin);
            }
            int x = getPaddingLeft();
            for (int i = from; i < to; i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                LayoutParams lp = (LayoutParams) v.getLayoutParams();
                int w = v.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
                boolean dropped = divider(v) && (i == from || x - getPaddingLeft() + w > room);
                if (dropped) { v.layout(0, 0, 0, 0); continue; }
                int top = y + (lineH - v.getMeasuredHeight()) / 2;
                v.layout(x + lp.leftMargin, top, x + lp.leftMargin + v.getMeasuredWidth(), top + v.getMeasuredHeight());
                x += w;
            }
            y += lineH;
        }
    }

    int lines() { return Math.max(1, starts.size()); }

    private int lineOf(View v) {
        int i = indexOfChild(v);
        if (i < 0) return -1;
        for (int line = starts.size() - 1; line >= 0; line--) if (i >= starts.get(line)) return line;
        return 0;
    }

    /** On the last line (or not in the row at all): Down from here is for whatever comes after the row. */
    boolean onLastLine(View v) {
        int line = lineOf(v);
        return line < 0 || line >= lines() - 1;
    }

    /** The button on the next line nearest under this one, or null on the last line. */
    View below(View v) { return nearest(lineOf(v) + 1, v); }

    /** The button on the line above nearest over this one, or null on the first line. */
    View above(View v) { return nearest(lineOf(v) - 1, v); }

    private View nearest(int line, View from) {
        if (line < 0 || line >= starts.size() || lineOf(from) < 0) return null;
        int start = starts.get(line), end = line + 1 < starts.size() ? starts.get(line + 1) : getChildCount();
        float x = from.getLeft() + from.getWidth() / 2f;
        View best = null;
        float gap = Float.MAX_VALUE;
        for (int i = start; i < end; i++) {
            View v = getChildAt(i);
            if (!v.isFocusable() || v.getVisibility() != VISIBLE || v.getWidth() == 0) continue;
            float d = Math.abs(v.getLeft() + v.getWidth() / 2f - x);
            if (d < gap) { gap = d; best = v; }
        }
        return best;
    }
}
