package com.zgenmedia.tvhome;

import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Sport from the viewer's own TV guide: their teams first, then what's on now, later today and in the coming days. */
final class SportsScreen implements Overlay {
    private static final int MOST = 240;
    private final HomeActivity a;
    private final Ui ui;
    private final LiveTv live;
    private final FrameLayout root;
    private View first;
    private List<Iptv.Airing> all;

    SportsScreen(HomeActivity activity, LiveTv live) {
        a = activity;
        ui = a.ui;
        this.live = live;
        root = new FrameLayout(a);
        root.setClickable(true);
        build();
        // A big guide takes a moment to go through: off the screen's own thread.
        Thread t = new Thread(() -> {
            final List<Iptv.Airing> found = Iptv.of(a).sport(MOST, System.currentTimeMillis());
            a.main.post(() -> { all = found; build(); if (root.isAttachedToWindow() && first != null && !root.isInTouchMode()) first.requestFocus(); });
        }, "phonetv-sports");
        t.setDaemon(true);
        t.start();
    }

    @Override public View view() { return root; }
    @Override public View firstFocus() { return first; }
    @Override public boolean onBack() { return false; }
    @Override public void rebuild() { build(); }
    @Override public boolean move(View focused, int direction) {
        View next = HomeActivity.nextFocus(root, focused, direction);
        if (next != null && next != focused) next.requestFocus();
        return true;
    }

    /** True when one of the teams plays: every word of its name is in the programme's. */
    static boolean plays(LiveGuide.Show s, List<String> teams) {
        String said = " " + Iptv.fold(s.title + " " + s.part + " " + s.about) + " ";
        for (String t : teams) {
            boolean all = true;
            for (String w : Iptv.fold(t).split(" ")) all &= said.contains(" " + w + " ");
            if (all) return true;
        }
        return false;
    }

    private void build() {
        root.removeAllViews();
        root.setBackgroundColor(Ui.BG);
        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        column.setPadding(0, a.insetTop + ui.dp(58), 0, a.insetBottom + ui.dp(28));
        scroll.addView(column, new FrameLayout.LayoutParams(-1, -2));
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        TextView title = ui.label(a.getString(R.string.sports), a.land() ? 28 : 22, Ui.TEXT, Ui.BOLD);
        title.setPadding(a.gutter(), 0, ui.dp(20), ui.dp(8));
        column.addView(title);
        LinearLayout bar = new LinearLayout(a);
        bar.setPadding(a.gutter(), 0, 0, ui.dp(6));
        final List<String> teams = a.prefs.teams();
        TextView follow = a.chip(a.getString(R.string.sports_follow) + (teams.isEmpty() ? "" : "  \u00b7  " + teams.size()), false);
        follow.setOnClickListener(v -> teams());
        bar.addView(follow, a.chipSpacing(6));
        column.addView(bar);
        first = follow;

        if (all == null) column.addView(Loading.line(a, a.getString(R.string.live_guide_loading)));
        else if (all.isEmpty()) {
            TextView none = ui.label(a.getString(R.string.sports_none), 14, Ui.TEXT_DIM, null);
            none.setPadding(a.gutter(), ui.dp(12), ui.dp(20), 0);
            column.addView(none);
        } else {
            long now = System.currentTimeMillis();
            List<Iptv.Airing> mine = new ArrayList<>(), on = new ArrayList<>(), today = new ArrayList<>(), later = new ArrayList<>();
            for (Iptv.Airing x : all) {
                if (x.show.end <= now) continue;
                if (!teams.isEmpty() && plays(x.show, teams)) mine.add(x);
                else if (x.show.on(now)) on.add(x);
                else if (android.text.format.DateUtils.isToday(x.show.start)) today.add(x);
                else later.add(x);
            }
            part(column, R.string.sports_teams, mine);
            part(column, R.string.sports_now, on);
            part(column, R.string.sports_today, today);
            part(column, R.string.sports_days, later);
        }
        TextView back = ui.label("\u2190", 17, Ui.TEXT, Ui.BOLD);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription(a.getString(R.string.close));
        ui.roundButton(back, 20, 0x66000000);
        back.setOnClickListener(v -> a.closeOverlay());
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(ui.dp(38), ui.dp(38), Gravity.TOP | Gravity.START);
        blp.setMargins(ui.dp(14), a.insetTop + ui.dp(10), 0, 0);
        root.addView(back, blp);
    }

    private void part(LinearLayout column, int name, List<Iptv.Airing> shows) {
        if (shows.isEmpty()) return;
        column.addView(a.rowTitle(a.getString(name)));
        int[] plan = a.gridPlan(a.cardWidth(a.land() ? 188 : 160));
        List<View> cells = new ArrayList<>();
        for (Iptv.Airing x : shows.subList(0, Math.min(60, shows.size()))) cells.add(live.airingCell(x, plan[1]));
        a.addGrid(column, cells, plan);
    }

    private void teams() {
        final EditText box = new EditText(a);
        box.setText(android.text.TextUtils.join(", ", a.prefs.teams()));
        box.setHint(R.string.sports_follow_hint);
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        a.keyboardOnSelect(box);
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.sports_follow).setView(a.dialogForm(a.dialogText(a.getString(R.string.sports_follow_hint)), box))
                .setPositiveButton(R.string.save, (d, w) -> { a.prefs.setTeams(box.getText().toString()); build(); }).setNegativeButton(R.string.cancel, null).show();
    }
}
