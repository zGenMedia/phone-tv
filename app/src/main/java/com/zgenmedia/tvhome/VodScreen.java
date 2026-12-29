package com.zgenmedia.tvhome;

import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The movies, or the shows, that come with the viewer's playlists: the provider's categories
 * and their posters. On a wide screen the categories stand on the left and moving onto one
 * shows what is in it, so Right goes straight in; held upright they run along the top.
 */
final class VodScreen implements Overlay {
    private static final int AT_ONCE = 48, LISTED = 0;
    private static final int[] SORTS = {R.string.vod_sort_listed, R.string.sort_newest, R.string.sort_rating, R.string.sort_title};
    /** Categories opened with the PIN since Phone TV started. */
    private static final Set<String> opened = new HashSet<>();

    private final HomeActivity a;
    private final Ui ui;
    private final LiveTv live;
    private final boolean show;
    private final android.content.SharedPreferences sp;
    private final FrameLayout root;
    private LinearLayout groups, grid;
    private ScrollView gridScroll;
    private EditText box;
    private TextView heading;
    private View firstControl, onGroup;
    private List<Vod.Shelf> shelves;
    private List<Vod.Entry> current = new ArrayList<>();
    private String group, query = "";
    private int drawn, asked, sort;
    private boolean reading;
    private int[] plan;
    private final Runnable look = this::fill;

    VodScreen(HomeActivity activity, LiveTv live, boolean show) {
        a = activity;
        ui = activity.ui;
        this.live = live;
        this.show = show;
        sp = activity.getSharedPreferences("home", 0);
        group = sp.getString("vodGroup" + show, "");
        sort = sp.getInt("vodSort", LISTED);
        root = new FrameLayout(activity);
        root.setClickable(true);
        build();
        read();
    }

    @Override public View view() { return root; }
    @Override public View firstFocus() { return onGroup != null ? onGroup : firstControl; }
    @Override public boolean onBack() { return false; }

    @Override
    public void rebuild() {
        View f = a.focused();
        boolean inGrid = f != null && HomeActivity.isInside(f, grid);
        build();
        fillGroups();
        draw(true);
        if (a.usingRemote() && root.getVisibility() == View.VISIBLE) { View to = inGrid ? cell(0) : firstFocus(); if (to != null) to.requestFocus(); }
    }

    @Override
    public boolean move(View focused, int direction) {
        View next;
        boolean side = a.land() && HomeActivity.isInside(focused, groups), inGrid = HomeActivity.isInside(focused, grid);
        if (side && direction == View.FOCUS_RIGHT) next = shelfShown() == focused ? cell(0) : null;
        else if (side && direction == View.FOCUS_LEFT) next = null;
        else if (inGrid && direction == View.FOCUS_LEFT && a.land() && ((ViewGroup) focused.getParent().getParent()).getChildAt(0) == focused.getParent()) next = onGroup;
        else if (side) {
            int to = groups.indexOfChild(focused) + (direction == View.FOCUS_DOWN ? 1 : -1);
            next = to < 0 ? box : groups.getChildAt(to);
        } else if (direction == View.FOCUS_DOWN && !inGrid && a.land() && focused != null) next = onGroup != null ? onGroup : cell(0);
        else {
            next = HomeActivity.nextFocus(root, focused, direction);
            if (inGrid && direction == View.FOCUS_UP && next != null && (!HomeActivity.isInside(next, grid))) next = a.land() ? box : onGroup != null ? onGroup : box;
        }
        if (next != null && next != focused) next.requestFocus();
        return true;
    }

    private View shelfShown() { for (int i = 0; i < groups.getChildCount(); i++) if (group.equals(groups.getChildAt(i).getTag())) return groups.getChildAt(i); return null; }

    private View cell(int n) {
        for (int i = 0; i < grid.getChildCount(); i++) {
            View row = grid.getChildAt(i);
            if (row.getTag(R.id.focus_row) == null) { if (row.isFocusable()) return row; continue; }
            return ((ViewGroup) ((ViewGroup) row).getChildAt(n)).getChildAt(0);
        }
        return null;
    }

    // ------------------------------------------------------------ the page

    private void build() {
        root.removeAllViews();
        root.setBackgroundColor(Ui.BG);
        boolean land = a.land();
        LinearLayout all = new LinearLayout(a);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setPadding(0, a.insetTop + ui.dp(10), 0, 0);
        root.addView(all, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(a.gutter() - ui.dp(4), 0, a.insetRight + ui.dp(20), ui.dp(8));
        TextView back = ui.label("←", 17, Ui.TEXT, Ui.BOLD);
        back.setGravity(Gravity.CENTER);
        back.setFocusable(true);
        back.setContentDescription(a.getString(R.string.close));
        ui.roundButton(back, 19, 0x66000000);
        back.setOnClickListener(v -> a.closeOverlay());
        top.addView(back, new LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)));
        TextView title = ui.label(a.getString(show ? R.string.only_shows : R.string.only_movies), land ? 24 : 20, Ui.TEXT, Ui.BOLD);
        title.setPadding(ui.dp(12), 0, ui.dp(16), 0);
        top.addView(title);
        box = new EditText(a);
        box.setSingleLine(true);
        box.setHint(show ? R.string.vod_search_shows : R.string.vod_search_movies);
        box.setText(query);
        box.setTextColor(Ui.TEXT);
        box.setHintTextColor(Ui.MUTED);
        box.setTextSize(14);
        box.setBackground(ui.round(Ui.SURFACE, 12));
        box.setPadding(ui.dp(14), ui.dp(9), ui.dp(14), ui.dp(9));
        ui.focusRing(box, 12);
        a.keyboardOnSelect(box);
        box.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) { }
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (query.equals(s.toString())) return;
                query = s.toString();
                a.main.removeCallbacks(look);
                a.main.postDelayed(look, 300);
            }
        });
        top.addView(box, new LinearLayout.LayoutParams(0, -2, land ? 0.8f : 1));
        TextView order = a.chip(a.getString(SORTS[sort]), false);
        order.setOnClickListener(v -> { sort = (sort + 1) % SORTS.length; sp.edit().putInt("vodSort", sort).apply(); order.setText(SORTS[sort]); fill(); });
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-2, -2);
        olp.leftMargin = ui.dp(10);
        top.addView(order, olp);
        if (land) top.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 0.2f));
        all.addView(top);
        firstControl = box;

        groups = new LinearLayout(a);
        groups.setClipChildren(false);
        grid = new LinearLayout(a);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setClipChildren(false);
        grid.setPadding(0, 0, 0, a.insetBottom + ui.dp(28));
        gridScroll = new ScrollView(a);
        gridScroll.setVerticalScrollBarEnabled(false);
        gridScroll.setFocusable(false);
        gridScroll.addView(grid, new FrameLayout.LayoutParams(-1, -2));
        gridScroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            a.images.flushSoon();
            if (grid.getHeight() - (y + v.getHeight()) < ui.dp(700)) draw(false);
        });
        int side = ui.dp(230), gap = ui.dp(12);
        if (land) {
            LinearLayout body = new LinearLayout(a);
            groups.setOrientation(LinearLayout.VERTICAL);
            groups.setPadding(a.gutter(), ui.dp(4), ui.dp(8), a.insetBottom + ui.dp(28));
            ScrollView left = new ScrollView(a);
            left.setVerticalScrollBarEnabled(false);
            left.setFocusable(false);
            left.addView(groups, new FrameLayout.LayoutParams(-1, -2));
            body.addView(left, new LinearLayout.LayoutParams(side + a.gutter(), -1));
            body.addView(gridScroll, new LinearLayout.LayoutParams(0, -1, 1));
            all.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            groups.setPadding(a.gutter(), ui.dp(2), a.insetRight + ui.dp(20), ui.dp(6));
            HorizontalScrollView line = new HorizontalScrollView(a);
            line.setHorizontalScrollBarEnabled(false);
            line.setFocusable(false);
            line.addView(groups);
            all.addView(line);
            all.addView(gridScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        int from = land ? ui.dp(10) : a.gutter(), wide = a.metrics().widthPixels - (land ? side + a.gutter() : 0) - from - a.insetRight - ui.dp(16), want = a.cardWidth(land ? 116 : 104);
        int per = Math.max(2, (wide + gap) / (want + gap));
        plan = new int[]{per, (wide - gap * (per - 1)) / per, from};
    }

    /** The categories, read away from the screen: the list behind them can be a hundred thousand lines. */
    private void read() {
        reading = true;
        note(Loading.line(a, a.getString(R.string.vod_reading)));
        Thread t = new Thread(() -> {
            final List<Vod.Shelf> got = Vod.of(a).shelves(show);
            a.main.post(() -> {
                shelves = got;
                boolean had = false;
                for (Vod.Shelf s : got) had |= s.name.equals(group) && (!s.locked || opened.contains(s.name));
                if (!had) { group = ""; for (Vod.Shelf s : got) if (!s.locked) { group = s.name; break; } }
                View f = a.focused();
                boolean untouched = f == null || f == box || !HomeActivity.isInside(f, root);
                fillGroups();
                if (untouched && a.usingRemote() && onGroup != null && root.getParent() != null) onGroup.requestFocus();
                fill();
            });
        }, "phonetv-vod-shelves");
        t.setDaemon(true);
        t.start();
    }

    private void note(View v) { grid.removeAllViews(); grid.addView(v); drawn = 0; }

    private void fillGroups() {
        groups.removeAllViews();
        onGroup = null;
        if (shelves == null) return;
        for (final Vod.Shelf s : shelves) {
            final boolean shut = s.locked && !opened.contains(s.name), on = s.name.equals(group);
            TextView t = ui.label((shut ? "\uD83D\uDD12  " : "") + s.name + "   " + String.format(Locale.getDefault(), "%,d", s.count), 13, on ? Ui.TEXT : Ui.TEXT_DIM, on ? Ui.BOLD : Ui.MEDIUM);
            t.setTag(s.name);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setPadding(ui.dp(14), ui.dp(9), ui.dp(14), ui.dp(9));
            t.setFocusable(true);
            t.setClickable(true);
            ui.roundButton(t, 12, on ? 0x33FFFFFF : 0x00000000);
            t.setOnClickListener(v -> { if (shut) live.withPin(() -> { opened.add(s.name); open(s.name); }); else open(s.name); });
            t.setOnLongClickListener(v -> { options(s); return true; });
            // On a wide screen, resting on a category is enough to see what is in it.
            View.OnFocusChangeListener ring = t.getOnFocusChangeListener();
            t.setOnFocusChangeListener((v, has) -> {
                if (ring != null) ring.onFocusChange(v, has);
                a.main.removeCallbacks(rest);
                if (has && a.land() && a.usingRemote() && !shut && !s.name.equals(group)) { resting = s.name; a.main.postDelayed(rest, 220); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(a.land() ? -1 : -2, -2);
            if (a.land()) lp.bottomMargin = ui.dp(2); else lp.rightMargin = ui.dp(6);
            groups.addView(t, lp);
            if (on) onGroup = t;
        }
    }

    private String resting = "";
    private final Runnable rest = () -> open(resting);

    private void open(String name) {
        group = name;
        if (!query.isEmpty()) { query = ""; box.setText(""); }
        Vod.Shelf now = null;
        for (Vod.Shelf s : shelves) if (s.name.equals(name)) now = s;
        if (now != null && !now.locked) sp.edit().putString("vodGroup" + show, name).apply();
        for (int i = 0; i < groups.getChildCount(); i++) {
            TextView t = (TextView) groups.getChildAt(i);
            boolean on = name.equals(t.getTag());
            t.setTextColor(on ? Ui.TEXT : Ui.TEXT_DIM);
            t.setTypeface(on ? Ui.BOLD : Ui.MEDIUM);
            if (on) onGroup = t;
        }
        fill();
    }

    /** Holding a category: hide it, or lock it behind the PIN. */
    private void options(final Vod.Shelf s) {
        final Iptv tv = Iptv.of(a);
        a.showNotice(s.name, a.getResources().getQuantityString(R.plurals.company_titles, s.count, s.count),
                new String[]{a.getString(R.string.live_hide_group), a.getString(s.locked ? R.string.live_unlock : R.string.live_lock), a.getString(R.string.cancel)},
                new Runnable[]{() -> { tv.hideGroup(Vod.HIDE + s.name, true); again(); },
                        () -> live.withPin(() -> { tv.lock(s.name, !s.locked); again(); }), null});
    }

    private void again() { Vod.of(a).lockChanged(); read(); }

    // ------------------------------------------------------------ the posters

    private void fill() {
        if (shelves == null) return;
        final int ticket = ++asked;
        final String q = query.trim(), g = group;
        final int by = sort;
        reading = true;
        Thread t = new Thread(() -> {
            final List<Vod.Entry> got = q.isEmpty() ? Vod.of(a).titles(show, g) : Vod.of(a).search(show, q, 240);
            if (q.isEmpty()) Vod.order(got, by);
            a.main.post(() -> {
                if (ticket != asked) return;
                reading = false;
                current = got;
                View f = a.focused();
                boolean inGrid = f != null && HomeActivity.isInside(f, grid);
                gridScroll.scrollTo(0, 0);
                draw(true);
                if (inGrid && a.usingRemote()) { View c = cell(0); if (c != null) c.requestFocus(); else box.requestFocus(); }
            });
        }, "phonetv-vod-titles");
        t.setDaemon(true);
        t.start();
    }

    /** The next stretch of posters, or with {@code fresh} the first. */
    private void draw(boolean fresh) {
        if (fresh) { grid.removeAllViews(); drawn = 0; }
        if (reading) return;
        if (current.isEmpty()) {
            if (!fresh) return;
            TextView none = ui.label(a.getString(query.trim().isEmpty() ? R.string.vod_empty : R.string.vod_none), 14, Ui.MUTED, null);
            none.setPadding(plan[2], ui.dp(14), ui.dp(20), 0);
            note(none);
            return;
        }
        if (drawn >= current.size()) return;
        int upTo = Math.min(current.size(), drawn + (AT_ONCE + plan[0] - 1) / plan[0] * plan[0]);
        LinearLayout row = null;
        for (int i = drawn; i < upTo; i++) {
            if (i % plan[0] == 0) {
                row = new LinearLayout(a);
                row.setClipChildren(false);
                row.setPadding(plan[2], ui.dp(8), 0, ui.dp(8));
                row.setTag(R.id.focus_row, Boolean.TRUE);
                grid.addView(row);
            }
            final Vod.Entry e = current.get(i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(plan[1], -2);
            lp.rightMargin = ui.dp(12);
            row.addView(a.posterCell(e.item(), null, e.year.isEmpty() ? e.rating : e.rating.isEmpty() ? e.year : e.year + "  ·  " + e.rating, plan[1], () -> a.openFromPlaylist(e), null), lp);
        }
        drawn = upTo;
        a.main.post(a.images::flush);
    }
}
