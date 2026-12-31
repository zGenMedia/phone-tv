package com.zgenmedia.tvhome;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * A page of channels: one of the provider's groups, a search across every playlist, or the
 * channels and groups the viewer hid (to bring back).
 *
 * Big groups are drawn a screenful at a time and more as the page scrolls, so a group of three
 * thousand channels opens as fast as one of thirty.
 */
final class LiveScreen implements Overlay {
    static final int GROUP = 0, SEARCH = 1, HIDDEN = 2;
    private static final int AT_ONCE = 60;

    private final HomeActivity a;
    private final Ui ui;
    private final LiveTv live;
    private final int mode;
    private final String group;
    private final FrameLayout root;
    private LinearLayout column;
    private EditText searchBox;
    private View firstControl;
    private int shown = AT_ONCE;
    private String query = "";
    /** What the page lists now; worked out again only when the search changes. */
    private List<Iptv.Channel> current = new ArrayList<>();
    private final Runnable searchNow = this::look;
    private int asked;
    /** The page the last search finished for, or null while it is being worked out. */
    private List<Iptv.Channel> found = new ArrayList<>();

    LiveScreen(HomeActivity activity, LiveTv live, int mode, String group) {
        a = activity;
        ui = activity.ui;
        this.live = live;
        this.mode = mode;
        this.group = group;
        root = new FrameLayout(activity);
        root.setClickable(true);
        build();
    }

    @Override public View view() { return root; }
    @Override public View firstFocus() { return firstControl; }
    @Override public boolean onBack() { return false; }
    @Override public void rebuild() { build(); }

    @Override
    public boolean move(View focused, int direction) {
        View next = HomeActivity.nextFocus(root, focused, direction);
        if (next != null && next != focused) next.requestFocus();
        return true;
    }

    private void build() {
        root.removeAllViews();
        root.setBackgroundColor(Ui.BG);
        firstControl = null;
        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        column.setPadding(0, a.insetTop + ui.dp(58), 0, a.insetBottom + ui.dp(28));
        scroll.addView(column, new FrameLayout.LayoutParams(-1, -2));
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            a.images.flush();
            // Near the end of what's drawn: the next stretch of channels.
            if (column.getHeight() - (y + v.getHeight()) < ui.dp(600) && drawn < current.size()) { shown = drawn + AT_ONCE; draw(); }
        });
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        String heading = mode == SEARCH ? a.getString(R.string.live_search) : mode == HIDDEN ? a.getString(R.string.live_hidden_title) : LiveTv.groupName(a, group);
        TextView title = ui.label(heading, a.land() ? 28 : 22, Ui.TEXT, Ui.BOLD);
        title.setPadding(a.gutter(), 0, ui.dp(20), ui.dp(8));
        column.addView(title);

        if (mode == SEARCH) {
            searchBox = new EditText(a);
            searchBox.setSingleLine(true);
            searchBox.setHint(R.string.live_search_hint);
            searchBox.setText(query);
            searchBox.setTextColor(Ui.TEXT);
            searchBox.setHintTextColor(Ui.MUTED);
            searchBox.setBackground(ui.round(Ui.SURFACE, 12));
            searchBox.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10));
            // The keyboard opens when the box is chosen, not merely passed over with the remote.
            a.keyboardOnSelect(searchBox);
            searchBox.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) { }
                @Override public void onTextChanged(CharSequence s, int st, int b, int c) { }
                @Override public void afterTextChanged(Editable s) {
                    // Searched a moment after the typing stops, not on every letter.
                    query = s.toString();
                    a.main.removeCallbacks(searchNow);
                    a.main.postDelayed(searchNow, 250);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(a.gutter(), 0, a.insetRight + ui.dp(20), ui.dp(8));
            column.addView(searchBox, lp);
            firstControl = searchBox;
        } else if (mode == GROUP) {
            LinearLayout bar = new LinearLayout(a);
            bar.setPadding(a.gutter(), 0, 0, ui.dp(6));
            TextView hide = a.chip(a.getString(R.string.live_hide_group), false);
            hide.setOnClickListener(v -> { Iptv.of(a).hideGroup(group, true); a.closeOverlay(); a.renderPreservingScroll(); });
            bar.addView(hide, a.chipSpacing(6));
            column.addView(bar);
        } else {
            LinearLayout bar = new LinearLayout(a);
            bar.setPadding(a.gutter(), 0, 0, ui.dp(6));
            TextView all = a.chip(a.getString(R.string.live_show_all), false);
            all.setOnClickListener(v -> { Iptv.of(a).showAll(); Vod.of(a).lockChanged(); a.closeOverlay(); a.renderPreservingScroll(); });
            bar.addView(all, a.chipSpacing(6));
            column.addView(bar);
            firstControl = all;
        }
        refill();

        TextView back = ui.label("←", 17, Ui.TEXT, Ui.BOLD);
        back.setGravity(Gravity.CENTER);
        back.setBackground(ui.ripple(ui.round(0x66000000, 19)));
        back.setFocusable(true);
        back.setContentDescription(a.getString(R.string.close));
        ui.roundButton(back, 19, 0x66000000);
        back.setOnClickListener(v -> a.closeOverlay());
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(ui.dp(38), ui.dp(38), Gravity.TOP | Gravity.START);
        blp.setMargins(a.gutter() - ui.dp(4), a.insetTop + ui.dp(12), 0, 0);
        root.addView(back, blp);
    }

    /** A provider can have tens of thousands of channels. Going through them on the screen's own thread froze the box while someone typed. */
    private void look() {
        final int ticket = ++asked;
        final String q = query;
        Thread t = new Thread(() -> {
            final List<Iptv.Channel> got = Iptv.of(a).search(q, 300);
            a.main.post(() -> {
                if (ticket != asked) return; // more was typed since
                found = got;
                shown = AT_ONCE;
                refill();
            });
        }, "phonetv-channel-search");
        t.setDaemon(true);
        t.start();
    }

    private List<Iptv.Channel> channels() {
        Iptv tv = Iptv.of(a);
        if (mode == SEARCH) return found;
        if (mode == HIDDEN) {
            List<Iptv.Channel> out = new ArrayList<>();
            java.util.Set<String> hidden = new java.util.HashSet<>(tv.list("iptvHidden"));
            for (Iptv.Channel c : tv.channels()) if (hidden.contains(c.key)) out.add(c);
            return out;
        }
        return tv.inGroup(group);
    }

    /** Works the list out again (a search typed, a channel hidden or brought back) and draws it from the top. */
    private void refill() {
        current = channels();
        drawn = 0;
        // Keep the heading and the search box or bar; replace the rest.
        while (column.getChildCount() > 2) column.removeViewAt(2);
        if (mode == HIDDEN) {
            for (String g : Iptv.of(a).list("iptvHiddenGroups")) {
                TextView back = a.chip(a.getString(R.string.live_show_group, g.startsWith(Vod.HIDE) ? g.substring(Vod.HIDE.length()) : g), false);
                back.setOnClickListener(v -> { Iptv.of(a).hideGroup(g, false); Vod.of(a).lockChanged(); refill(); a.renderPreservingScroll(); });
                LinearLayout line = new LinearLayout(a);
                line.setPadding(a.gutter(), ui.dp(4), 0, ui.dp(4));
                line.addView(back);
                column.addView(line);
            }
        }
        if (current.isEmpty()) {
            if (mode == SEARCH && query.trim().isEmpty()) return;
            TextView none = ui.label(a.getString(mode == SEARCH ? R.string.live_search_none : R.string.live_group_empty), 14, Ui.MUTED, null);
            none.setPadding(a.gutter(), ui.dp(14), ui.dp(20), 0);
            column.addView(none);
            return;
        }
        draw();
    }

    /** How many of the list are on the page so far. */
    private int drawn;

    /** Adds the channels not drawn yet, up to {@link #shown}, below the ones already there. Focus stays where it was. */
    private void draw() {
        int[] plan = a.gridPlan(a.cardWidth(a.land() ? 150 : 128));
        // Whole rows only, so the next stretch starts a row of its own.
        int upTo = Math.min(current.size(), (shown + plan[0] - 1) / plan[0] * plan[0]);
        List<View> cells = new ArrayList<>();
        String lineUp = mode == GROUP ? group : null;
        for (int i = drawn; i < upTo; i++) {
            final Iptv.Channel c = current.get(i);
            if (mode == HIDDEN) {
                View cell = live.channelCell(c, c.group, plan[1], null);
                // Here, pressing a hidden channel brings it back.
                cardOf(cell).setOnClickListener(v -> { Iptv.of(a).hide(c, false); refill(); a.renderPreservingScroll(); });
                cells.add(cell);
            } else {
                cells.add(live.channelCell(c, lineUp, plan[1], this::refill));
            }
        }
        drawn = upTo;
        a.addGrid(column, cells, plan);
        if (firstControl == null && !cells.isEmpty()) firstControl = cardOf(cells.get(0));
    }

    /** The card inside a channel's cell: the part that takes focus and presses. */
    private static View cardOf(View cell) { return ((LinearLayout) cell).getChildAt(0); }
}
