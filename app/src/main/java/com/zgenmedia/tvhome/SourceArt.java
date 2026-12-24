package com.zgenmedia.tvhome;

import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * The small pictures on the sources page: an add-on's round picture, the coloured tile
 * that says a source's quality, the badges for its extras and the button at the end of
 * its card. All drawn here, so the page has something to look at before any picture has
 * come down, and still does when an add-on has none.
 */
final class SourceArt {
    private SourceArt() {}

    private static final int[] HUES = {0xFF5B8DEF, 0xFF37B6A0, 0xFFE08A3C, 0xFFB16CEA, 0xFFE0607E, 0xFF6FB350, 0xFF4FB3D9, 0xFFD9A53A};

    /**
     * An add-on's picture in a circle. Untill it loads, or when the add-on has none, its
     * first letter on a colour that is always the same for that name. A null name is the
     * "all of them" tile, which gets the list drawing.
     */
    static View avatar(HomeActivity a, String name, String logo, int sizeDp) {
        Ui ui = a.ui;
        FrameLayout box = new FrameLayout(a);
        int size = ui.dp(sizeDp);
        box.setLayoutParams(new android.widget.LinearLayout.LayoutParams(size, size));
        if (name == null) {
            box.setBackground(ui.round(0x33FFFFFF, sizeDp / 2f));
            ImageView list = new ImageView(a);
            list.setImageDrawable(new Glyph(Glyph.LIST, Ui.TEXT));
            int pad = size / 4;
            list.setPadding(pad, pad, pad, pad);
            box.addView(list, new FrameLayout.LayoutParams(-1, -1));
            return box;
        }
        String clean = name.trim();
        box.setBackground(ui.round(HUES[Math.abs(clean.hashCode() % HUES.length)], sizeDp / 2f));
        final TextView letter = ui.label(clean.isEmpty() ? "?" : clean.substring(0, clean.offsetByCodePoints(0, 1)).toUpperCase(java.util.Locale.ROOT),
                sizeDp * 0.44f, 0xFFFFFFFF, Ui.BOLD);
        letter.setGravity(Gravity.CENTER);
        box.addView(letter, new FrameLayout.LayoutParams(-1, -1));
        if (logo != null && (logo.startsWith("https://") || logo.startsWith("http://"))) {
            final ImageView picture = new ImageView(a);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            picture.setBackground(ui.round(0xFF1E2027, sizeDp / 2f));
            picture.setClipToOutline(true);
            picture.setVisibility(View.INVISIBLE);
            box.addView(picture, new FrameLayout.LayoutParams(-1, -1));
            a.images.load(picture, logo, ui.dp(72), true, () -> { picture.setVisibility(View.VISIBLE); letter.setVisibility(View.GONE); });
        }
        return box;
    }

    /** The quality tile: gold for 4K, blue for 1080p, green for 720p, grey for the rest. */
    static View quality(HomeActivity a, String quality) {
        Ui ui = a.ui;
        int from, to;
        switch (quality) {
            case "4K": from = 0xFFF2B63C; to = 0xFFB9751A; break;
            case "1080p": from = 0xFF5A93FF; to = 0xFF2B57C4; break;
            case "720p": from = 0xFF35B9A3; to = 0xFF1B7A6E; break;
            case "SD": from = 0xFF7A8190; to = 0xFF4A505C; break;
            default: from = 0xFF474C59; to = 0xFF2C303A; break;
        }
        GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{from, to});
        fill.setCornerRadius(ui.dp(14));
        FrameLayout tile = new FrameLayout(a);
        tile.setBackground(fill);
        if (quality.isEmpty()) {
            ImageView play = new ImageView(a);
            play.setImageDrawable(new Glyph(Glyph.PLAY, 0xFFFFFFFF));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), Gravity.CENTER);
            tile.addView(play, lp);
        } else {
            boolean lines = quality.endsWith("p");
            TextView big = ui.label(lines ? quality.substring(0, quality.length() - 1) : quality, lines ? 17 : 20, 0xFFFFFFFF, Ui.BOLD);
            big.setGravity(Gravity.CENTER);
            big.setShadowLayer(ui.dp(2), 0, ui.dp(1), 0x55000000);
            tile.addView(big, new FrameLayout.LayoutParams(-1, -1));
        }
        return tile;
    }

    static int tint(String extra) {
        if (extra.startsWith("Dolby")) return 0xFFC59BFF;
        if (extra.startsWith("HDR")) return 0xFFFFB86B;
        if (extra.startsWith("Atmos")) return 0xFF7FD6F2;
        return 0xFFB4B8C2;
    }

    /** A small outlined label in the given colour. */
    static View badge(HomeActivity a, String text, int color) {
        Ui ui = a.ui;
        TextView t = ui.label(text, 11, color, Ui.BOLD);
        GradientDrawable edge = ui.round((color & 0x00FFFFFF) | 0x24000000, 8);
        edge.setStroke(ui.dp(1), (color & 0x00FFFFFF) | 0x80000000);
        t.setBackground(edge);
        t.setPadding(ui.dp(7), ui.dp(2), ui.dp(7), ui.dp(2));
        t.setMaxLines(1);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = ui.dp(6);
        t.setLayoutParams(lp);
        return t;
    }

    /** The round button at the end of a card: play, or an arrow out for one that opens in another app. */
    static View go(HomeActivity a, boolean plays, boolean best) {
        Ui ui = a.ui;
        FrameLayout box = new FrameLayout(a);
        box.setBackground(ui.round(best ? Ui.ACCENT : 0x29FFFFFF, 20));
        if (plays) {
            ImageView play = new ImageView(a);
            play.setImageDrawable(new Glyph(Glyph.PLAY, best ? Ui.ON_ACCENT : Ui.TEXT));
            box.addView(play, new FrameLayout.LayoutParams(ui.dp(18), ui.dp(18), Gravity.CENTER));
        } else {
            TextView out = ui.label("↗", 17, Ui.TEXT, Ui.BOLD);
            out.setGravity(Gravity.CENTER);
            box.addView(out, new FrameLayout.LayoutParams(-1, -1));
        }
        return box;
    }

    /** A picture as soft colour: shrunk to a thumbnail and averaged with its neighbours, three times over. */
    static android.graphics.Bitmap soften(android.graphics.Bitmap in) {
        if (in == null || in.getWidth() < 1) return in;
        int w = 72, h = Math.max(8, Math.min(144, 72 * in.getHeight() / in.getWidth())), r = 5;
        android.graphics.Bitmap small = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
        new android.graphics.Canvas(small).drawBitmap(in, null, new android.graphics.Rect(0, 0, w, h), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        int[] px = new int[w * h], out = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        for (int pass = 0; pass < 6; pass++) { // sideways, then up and down, three times
            boolean across = pass % 2 == 0;
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int red = 0, green = 0, blue = 0;
                for (int k = -r; k <= r; k++) {
                    int c = across ? px[y * w + Math.max(0, Math.min(w - 1, x + k))] : px[Math.max(0, Math.min(h - 1, y + k)) * w + x];
                    red += c >> 16 & 255; green += c >> 8 & 255; blue += c & 255;
                }
                int n = 2 * r + 1;
                out[y * w + x] = 0xFF000000 | red / n << 16 | green / n << 8 | blue / n;
            }
            int[] t = px; px = out; out = t;
        }
        small.setPixels(px, 0, w, 0, 0, w, h);
        return small;
    }
}
