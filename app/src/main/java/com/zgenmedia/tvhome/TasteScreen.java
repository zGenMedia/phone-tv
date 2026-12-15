package com.zgenmedia.tvhome;

import android.annotation.SuppressLint;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * The swipe tune. One poster at a time: right (or the right arrow) is "I'd watch that",
 * left is "not for me", down is "not sure". Films are asked about as films and shows as
 * shows. Every answer moves the viewer's genre scores (see {@link Taste}); Done tunes the
 * banner to what they liked and puts those kinds first in Top picks.
 */
final class TasteScreen implements Overlay {
    private static final String[] GENRES = {"Action", "Adventure", "Animation", "Comedy", "Crime", "Documentary", "Drama",
            "Family", "Fantasy", "Horror", "Mystery", "Romance", "Sci-Fi", "Thriller"};
    private static final int VOTE_YES = 1, VOTE_NO = -1, VOTE_UNSURE = 0;

    private final HomeActivity a;
    private final Ui ui;
    private final Taste taste;
    private final FrameLayout root;
    private final List<MediaItem> deck = new ArrayList<>();
    private final Random random = new Random();
    private boolean shows;
    private boolean fetching;
    private int genreTurn;
    private int answered;

    private FrameLayout card;
    private ImageView poster;
    private TextView name, about, yesStamp, noStamp, count;
    private TextView filmsChip, showsChip, done;
    private MediaItem current;

    TasteScreen(HomeActivity activity) {
        a = activity;
        ui = activity.ui;
        taste = new Taste(activity);
        root = new FrameLayout(activity);
        root.setClickable(true);
        root.setBackgroundColor(Ui.BG);
        genreTurn = random.nextInt(GENRES.length);
        build();
        more();
    }

    @Override public View view() { return root; }
    @Override public View firstFocus() { return card; }
    @Override public boolean onBack() { return false; }

    @Override
    public void rebuild() { build(); show(); if (a.usingRemote()) card.requestFocus(); }

    /** On the poster the arrows answer. Up reaches the Films / Shows choice; from the buttons the arrows move as usual. */
    @Override
    public boolean move(View focused, int direction) {
        if (focused == card) {
            if (direction == View.FOCUS_RIGHT) { decide(VOTE_YES); return true; }
            if (direction == View.FOCUS_LEFT) { decide(VOTE_NO); return true; }
            if (direction == View.FOCUS_DOWN) { decide(VOTE_UNSURE); return true; }
            if (direction == View.FOCUS_UP) { (shows ? showsChip : filmsChip).requestFocus(); return true; }
        }
        View next = HomeActivity.nextFocus(root, focused, direction);
        if (next != null && next != focused) next.requestFocus();
        return true;
    }

    // ------------------------------------------------------------------ the page

    private void build() {
        root.removeAllViews();
        int w = a.metrics().widthPixels, h = a.metrics().heightPixels;
        boolean land = w > h;

        LinearLayout column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(ui.dp(20), ui.dp(land ? 18 : 28), ui.dp(20), ui.dp(16));
        root.addView(column, new FrameLayout.LayoutParams(-1, -1));

        TextView heading = ui.label(a.getString(R.string.taste_title), land ? 22 : 20, Ui.TEXT, Ui.BOLD);
        heading.setGravity(Gravity.CENTER);
        column.addView(heading);

        LinearLayout kinds = new LinearLayout(a);
        kinds.setGravity(Gravity.CENTER);
        kinds.setPadding(0, ui.dp(10), 0, ui.dp(12));
        filmsChip = ui.label(a.getString(R.string.taste_films), 14, Ui.TEXT, Ui.MEDIUM);
        showsChip = ui.label(a.getString(R.string.taste_shows), 14, Ui.TEXT, Ui.MEDIUM);
        for (TextView chip : new TextView[]{filmsChip, showsChip}) {
            chip.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
            chip.setFocusable(true);
            chip.setClickable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(ui.dp(5), 0, ui.dp(5), 0);
            kinds.addView(chip, lp);
        }
        filmsChip.setOnClickListener(v -> switchKind(false));
        showsChip.setOnClickListener(v -> switchKind(true));
        styleChips();
        column.addView(kinds);

        // The poster: 2:3, as large as the screen allows under the words and buttons.
        int cardH = (int) (h * (land ? 0.52f : 0.50f));
        int cardW = Math.min(cardH * 2 / 3, w - ui.dp(60));
        cardH = cardW * 3 / 2;
        card = new FrameLayout(a);
        card.setBackground(ui.round(Ui.SURFACE, 16));
        card.setClipToOutline(true);
        ui.focusable(card);
        poster = new ImageView(a);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        card.addView(poster, new FrameLayout.LayoutParams(-1, -1));
        yesStamp = stamp(a.getString(R.string.taste_yes_stamp), 0xFF2ECC71, Gravity.TOP | Gravity.START, -14);
        noStamp = stamp(a.getString(R.string.taste_no_stamp), 0xFFE5484D, Gravity.TOP | Gravity.END, 14);
        card.addView(yesStamp);
        card.addView(noStamp);
        card.setOnClickListener(v -> { if (!a.usingRemote()) return; decide(VOTE_YES); });
        swipeable(card, cardW);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(cardW, cardH);
        column.addView(card, cl);

        name = ui.label("", 18, Ui.TEXT, Ui.BOLD);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, ui.dp(10), 0, 0);
        column.addView(name, new LinearLayout.LayoutParams(-1, -2));
        about = ui.label("", 13, Ui.MUTED, Ui.MEDIUM);
        about.setGravity(Gravity.CENTER);
        column.addView(about, new LinearLayout.LayoutParams(-1, -2));

        TextView hint = ui.label(a.getString(a.usingRemote() ? R.string.taste_hint_remote : R.string.taste_hint_touch), 12, Ui.MUTED, null);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, ui.dp(8), 0, ui.dp(6));
        column.addView(hint, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout buttons = new LinearLayout(a);
        buttons.setGravity(Gravity.CENTER);
        TextView no = ui.pill(a.getString(R.string.taste_no), 0x33FFFFFF, Ui.TEXT);
        TextView unsure = ui.pill(a.getString(R.string.taste_unsure), 0x33FFFFFF, Ui.TEXT);
        TextView yes = ui.pill(a.getString(R.string.taste_yes), 0x33FFFFFF, Ui.TEXT);
        done = ui.primary(a.getString(R.string.taste_done));
        no.setOnClickListener(v -> decide(VOTE_NO));
        unsure.setOnClickListener(v -> decide(VOTE_UNSURE));
        yes.setOnClickListener(v -> decide(VOTE_YES));
        done.setOnClickListener(v -> finish());
        for (TextView b : new TextView[]{no, unsure, yes, done}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(ui.dp(5), 0, ui.dp(5), 0);
            buttons.addView(b, lp);
        }
        column.addView(buttons);
        count = ui.label("", 12, Ui.MUTED, null);
        count.setGravity(Gravity.CENTER);
        count.setPadding(0, ui.dp(6), 0, 0);
        column.addView(count, new LinearLayout.LayoutParams(-1, -2));
        showCount();
    }

    private TextView stamp(String text, int colour, int gravity, float turn) {
        TextView t = ui.label(text, 26, colour, Ui.BOLD);
        android.graphics.drawable.GradientDrawable box = new android.graphics.drawable.GradientDrawable();
        box.setStroke(ui.dp(3), colour);
        box.setCornerRadius(ui.dp(8));
        box.setColor(0x66000000);
        t.setBackground(box);
        t.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(4));
        t.setRotation(turn);
        t.setAlpha(0f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, gravity);
        lp.setMargins(ui.dp(18), ui.dp(24), ui.dp(18), 0);
        t.setLayoutParams(lp);
        return t;
    }

    private void styleChips() {
        ui.chipStyle(filmsChip, !shows);
        ui.chipStyle(showsChip, shows);
    }

    private void switchKind(boolean toShows) {
        if (toShows == shows) return;
        shows = toShows;
        styleChips();
        deck.clear();
        current = null;
        show();
        more();
    }

    private void showCount() {
        count.setText(answered == 0 ? a.getString(R.string.taste_count_none)
                : a.getResources().getQuantityString(R.plurals.taste_count, answered, answered));
    }

    // ------------------------------------------------------------------ swiping

    /** Dragged sideways the poster leans and follows the finger; let go past a third of its width and it's an answer. */
    @SuppressLint("ClickableViewAccessibility")
    private void swipeable(View v, int width) {
        final float[] start = new float[2];
        final boolean[] dragging = new boolean[1];
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = e.getRawX(); start[1] = e.getRawY(); dragging[0] = false;
                    view.animate().cancel();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - start[0], dy = e.getRawY() - start[1];
                    if (!dragging[0] && Math.abs(dx) > ui.dp(8)) dragging[0] = true;
                    if (!dragging[0]) return true;
                    view.setTranslationX(dx);
                    view.setTranslationY(dy * 0.25f);
                    view.setRotation(dx / width * 14f);
                    float lean = Math.min(1f, Math.abs(dx) / (width * 0.35f));
                    yesStamp.setAlpha(dx > 0 ? lean : 0f);
                    noStamp.setAlpha(dx < 0 ? lean : 0f);
                    return true;
                }
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL: {
                    float dx = e.getRawX() - start[0], dy = e.getRawY() - start[1];
                    if (dragging[0] && Math.abs(dx) > width / 3f) { decide(dx > 0 ? VOTE_YES : VOTE_NO); return true; }
                    if (!dragging[0] && dy > ui.dp(80)) { decide(VOTE_UNSURE); return true; }
                    if (!dragging[0] && e.getActionMasked() == MotionEvent.ACTION_UP) view.performClick();
                    settle();
                    return true;
                }
                default: return false;
            }
        });
    }

    private void settle() {
        card.animate().translationX(0).translationY(0).rotation(0).setDuration(Motion.FAST).start();
        yesStamp.animate().alpha(0f).setDuration(Motion.FAST).start();
        noStamp.animate().alpha(0f).setDuration(Motion.FAST).start();
    }

    // ------------------------------------------------------------------ answers

    private void decide(int vote) {
        if (current == null) return;
        final MediaItem was = current;
        taste.answer(was, vote);
        answered++;
        showCount();
        current = null;
        int w = a.metrics().widthPixels;
        float to = vote == VOTE_YES ? w : vote == VOTE_NO ? -w : 0;
        if (vote == VOTE_YES) yesStamp.setAlpha(1f); else if (vote == VOTE_NO) noStamp.setAlpha(1f);
        card.animate().translationX(to).translationY(vote == VOTE_UNSURE ? a.metrics().heightPixels / 2f : card.getTranslationY())
                .rotation(vote == VOTE_YES ? 22f : vote == VOTE_NO ? -22f : 0f).alpha(0f)
                .setDuration(Motion.FAST * 2).withEndAction(() -> {
                    card.setTranslationX(0); card.setTranslationY(0); card.setRotation(0);
                    yesStamp.setAlpha(0f); noStamp.setAlpha(0f);
                    show();
                    card.setScaleX(0.92f); card.setScaleY(0.92f);
                    card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(Motion.FAST).start();
                }).start();
        if (deck.size() < 6) more();
    }

    /** Puts the next poster up, or a "looking" line while more are fetched. */
    private void show() {
        if (current == null && !deck.isEmpty()) current = deck.remove(0);
        if (current == null) {
            poster.setImageDrawable(null);
            name.setText(fetching ? a.getString(R.string.taste_loading) : a.getString(R.string.taste_out));
            about.setText("");
            return;
        }
        a.images.load(poster, current.poster(ui.dp(360)), ui.dp(360), false, null);
        name.setText(current.title);
        List<String> bits = new ArrayList<>();
        if (!current.year.isEmpty()) bits.add(current.year);
        if (!current.genres.isEmpty()) bits.add(current.genres);
        if (!current.rating.isEmpty()) bits.add("IMDb " + current.rating);
        about.setText(TextUtils.join("  ·  ", bits));
    }

    /** More posters: popular titles of the chosen kind, a different genre each time, never one already answered. */
    private void more() {
        if (fetching) return;
        fetching = true;
        final boolean forShows = shows;
        final String genre = genreTurn % 3 == 0 ? null : GENRES[genreTurn % GENRES.length];
        final int skip = random.nextInt(4) * 20;
        genreTurn++;
        final Set<String> seen = taste.answered();
        new Thread(() -> {
            List<MediaItem> found = new ArrayList<>();
            try {
                for (MediaItem m : CatalogRepository.browse(forShows ? "series" : "movie", "top", genre, skip)) {
                    if (m.id != null && m.id.startsWith("tt") && !seen.contains(m.id) && m.posterRef != null && !m.posterRef.isEmpty()) found.add(m);
                }
            } catch (Exception ignored) { /* the next try takes another genre */ }
            Collections.shuffle(found, random);
            a.main.post(() -> {
                fetching = false;
                if (forShows != shows) return; // the kind was changed while this was on its way
                for (MediaItem m : found) {
                    boolean there = current != null && current.id.equals(m.id);
                    for (MediaItem d : deck) there |= d.id.equals(m.id);
                    if (!there) deck.add(m);
                }
                if (current == null) show();
                if (deck.size() < 4 && !found.isEmpty()) more();
            });
        }, "phonetv-taste").start();
    }

    /** Done: the banner is tuned to the liked kinds, and the home screen takes them into account. */
    private void finish() {
        String words = taste.bannerWords(shows);
        if (words.isEmpty() && !shows) words = taste.bannerWords(true);
        if (!words.isEmpty()) {
            a.prefs.setHeroMood(words);
            a.toast(a.getString(R.string.taste_tuned, words));
            a.refreshMood();
        } else if (answered > 0) {
            a.toast(a.getString(R.string.taste_need_more));
        }
        a.closeOverlay();
        a.renderPreservingScroll();
    }
}
