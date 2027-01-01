package com.zgenmedia.tvhome;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.media3.common.PlaybackException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Live TV, at the top of the Channels tab: the viewer's own IPTV playlists, as favorites,
 * what they watched last, and the provider's groups.
 *
 * Nothing here is left unexplained. A playlist loading for the first time says so, with how
 * many channels have arrived and how far along it is, because a big one takes a minute and a
 * blank screen in the meantime looks broken. A playlist that fails says which server, and what
 * its answer means.
 */
final class LiveTv {
    /** The two line-ups that aren't a provider's group. */
    static final String FAVORITES = "★favorites", RECENT = "★recent", ALL = "★all";
    static final int REQUEST_LIVE = 46;

    private final HomeActivity a;
    private final Ui ui;
    /** What each loading playlist last said, by its id. Read on the main thread, written from the loader. */
    private final Map<String, String> loadingSays = new HashMap<>();
    private final List<TextView> loadingLines = new ArrayList<>();
    private final Runnable tick = this::showProgress;

    LiveTv(HomeActivity activity) {
        a = activity;
        ui = activity.ui;
    }

    /** Each loading playlist's line, brought up to date a few times a second while any is loading. */
    private void showProgress() {
        for (TextView t : loadingLines) {
            String said;
            synchronized (loadingSays) { said = loadingSays.get(String.valueOf(t.getTag())); }
            if (said != null) t.setText(said);
        }
        if (!loadingLines.isEmpty()) a.main.postDelayed(tick, 400);
    }

    // ------------------------------------------------------------ the section on the Channels tab

    void build(LinearLayout column) {
        loadingLines.clear();
        a.main.removeCallbacks(tick);
        Iptv tv = Iptv.of(a);
        column.addView(a.rowTitle(a.getString(R.string.live_title)));
        if (!tv.any()) {
            column.addView(invite());
            return;
        }
        if (!tv.inMemory()) {
            // The channels kept on the device are read in the background the first time; the tab redraws when they're in.
            column.addView(Loading.line(a, a.getString(R.string.live_opening)));
            Thread t = new Thread(() -> { tv.channels(); a.main.post(a::renderPreservingScroll); }, "phonetv-channels");
            t.setDaemon(true);
            t.start();
            return;
        }
        refreshStale();

        LinearLayout bar = a.rowContainer(column);
        final boolean asGuide = a.prefs.liveLayout() == Prefs.LIVE_GUIDE;
        if (asGuide) addChip(bar, a.getString(R.string.live_open_guide), "live:guide", () -> openGuide(null));
        addChip(bar, a.getString(R.string.live_search), "live:search", () -> a.showPage(new LiveScreen(a, this, LiveScreen.SEARCH, "")));
        addChip(bar, a.getString(R.string.live_playlists), "live:playlists", this::playlists);
        if (tv.sources().size() > 1) addChip(bar, tv.only().isEmpty() ? a.getString(R.string.live_all_playlists) : a.getString(R.string.live_only, tv.source(tv.only()).name), "live:only", this::pickOne);
        // What the provider has besides channels.
        int films = Vod.of(a).count(false), shows = Vod.of(a).count(true);
        if (films > 0) addChip(bar, a.getString(R.string.vod_movies, String.format(Locale.getDefault(), "%,d", films)), "live:movies", () -> a.showPage(new VodScreen(a, this, false)));
        if (shows > 0) addChip(bar, a.getString(R.string.vod_shows, String.format(Locale.getDefault(), "%,d", shows)), "live:shows", () -> a.showPage(new VodScreen(a, this, true)));
        if (LiveGuide.of(a).any()) addChip(bar, a.getString(R.string.sports), "live:sports", () -> a.showPage(new SportsScreen(a, this)));
        addChip(bar, a.getString(R.string.wall), "live:wall", () -> WallActivity.open(a, null));
        int hidden = tv.hiddenCount();
        if (hidden > 0) addChip(bar, a.getString(R.string.live_hidden, hidden), "live:hidden", () -> a.showPage(new LiveScreen(a, this, LiveScreen.HIDDEN, "")));

        for (Iptv.Source s : tv.sources()) if (Iptv.endsSoon(s)) {
            TextView end = ui.label(s.name + "  ·  " + Iptv.endsLine(a, s), 13, 0xFFFFC46B, Ui.MEDIUM);
            end.setPadding(a.gutter(), ui.dp(6), ui.dp(20), ui.dp(4));
            column.addView(end);
        }
        for (Iptv.Source s : tv.sources()) {
            if (tv.isLoading(s.id)) column.addView(loadingLine(s));
            else if (!s.error.isEmpty()) column.addView(problem(s));
        }
        if (Vod.of(a).loading() && Vod.of(a).count(false) + Vod.of(a).count(true) == 0) column.addView(Loading.line(a, a.getString(R.string.vod_loading)));

        List<Iptv.Channel> favorites = tv.favorites(), recent = tv.recent();
        if (!favorites.isEmpty()) channelRow(column, a.getString(R.string.live_favorites), favorites, FAVORITES);
        if (!recent.isEmpty()) channelRow(column, a.getString(R.string.live_recent), recent, RECENT);

        List<Iptv.Group> groups = tv.groups(false);
        if (groups.isEmpty()) return;
        if (asGuide) {
            // The groups are in the guide itself, down its left side. Here they are one chip away, for hiding and locking.
            addChip(bar, a.getString(R.string.live_groups, groups.size()), "live:groups", () -> manageGroups(groups));
            return;
        }
        column.addView(a.rowTitle(a.getString(R.string.live_groups, groups.size())));
        int[] plan = a.gridPlan(a.cardWidth(a.land() ? 188 : 160));
        List<View> cells = new ArrayList<>();
        for (Iptv.Group g : groups) cells.add(groupCell(g, plan[1]));
        a.addGrid(column, cells, plan);
    }

    /** No playlist yet: what Live TV is, and the two ways to add one. */
    private View invite() {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(ui.round(Ui.SURFACE, 16));
        c.setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(18));
        TextView body = ui.label(a.getString(R.string.live_invite), 14, Ui.TEXT_DIM, null);
        body.setLineSpacing(0, 1.25f);
        c.addView(body);
        LinearLayout buttons = new LinearLayout(a);
        buttons.setPadding(0, ui.dp(14), 0, 0);
        TextView add = ui.primary(a.getString(R.string.live_add));
        add.setOnClickListener(v -> addPlaylist());
        buttons.addView(add);
        TextView phone = ui.pill(a.getString(R.string.ha_setup_phone), 0x33FFFFFF, Ui.TEXT);
        phone.setOnClickListener(v -> a.setupFromBrowser());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = ui.dp(10);
        buttons.addView(phone, lp);
        c.addView(buttons);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
        cl.setMargins(a.gutter(), ui.dp(8), a.insetRight + ui.dp(20), ui.dp(8));
        c.setLayoutParams(cl);
        return c;
    }

    private void addChip(LinearLayout bar, String text, String key, Runnable run) {
        TextView chip = a.chip(text, false);
        chip.setOnClickListener(v -> run.run());
        chip.setTag(key);
        bar.addView(chip, a.chipSpacing(6));
    }

    private View loadingLine(Iptv.Source s) {
        TextView t = ui.label(a.getString(R.string.live_loading_start, s.name), 13, Ui.ACCENT, Ui.MEDIUM);
        t.setTag(s.id);
        t.setPadding(a.gutter(), ui.dp(6), ui.dp(20), ui.dp(4));
        loadingLines.add(t);
        a.main.removeCallbacks(tick);
        a.main.post(tick);
        return t;
    }

    private View problem(Iptv.Source s) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(ui.round(0x33FF7A90, 14));
        c.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        c.addView(ui.label(s.name, 14, Ui.TEXT, Ui.BOLD));
        TextView why = ui.label(s.error, 13, Ui.TEXT_DIM, null);
        why.setLineSpacing(0, 1.2f);
        c.addView(why);
        LinearLayout buttons = new LinearLayout(a);
        buttons.setPadding(0, ui.dp(10), 0, 0);
        TextView again = ui.pill(a.getString(R.string.retry), 0x33FFFFFF, Ui.TEXT);
        again.setOnClickListener(v -> load(s));
        buttons.addView(again);
        TextView edit = ui.pill(a.getString(R.string.live_edit), 0x33FFFFFF, Ui.TEXT);
        edit.setOnClickListener(v -> editPlaylist(s));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = ui.dp(8);
        buttons.addView(edit, lp);
        // A playlist that was mistyped, or isn't wanted after all: taken away, and its warning with it.
        TextView remove = ui.pill(a.getString(R.string.live_remove), 0x33FFFFFF, Ui.TEXT);
        remove.setOnClickListener(v -> { Iptv.of(a).remove(s.id); a.renderPreservingScroll(); });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2);
        rlp.leftMargin = ui.dp(8);
        buttons.addView(remove, rlp);
        c.addView(buttons);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
        cl.setMargins(a.gutter(), ui.dp(8), a.insetRight + ui.dp(20), ui.dp(4));
        c.setLayoutParams(cl);
        return c;
    }

    /** A shelf of channels: favorites or recents. */
    void channelRow(LinearLayout column, String title, List<Iptv.Channel> channels, String group) {
        column.addView(a.rowTitle(title));
        LinearLayout row = a.rowContainer(column);
        int w = a.cardWidth(a.land() ? 150 : 128);
        for (Iptv.Channel c : channels) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, -2);
            lp.rightMargin = ui.dp(10);
            row.addView(channelCell(c, group, w, null), lp);
        }
    }

    /** A provider's group: its name, how many channels, and the first few logos. A locked one shows a lock instead. */
    private View groupCell(final Iptv.Group g, int w) {
        LinearLayout cell = new LinearLayout(a);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setClipChildren(false);
        FrameLayout card = a.card();
        card.setContentDescription(g.name);
        LinearLayout logos = new LinearLayout(a);
        logos.setGravity(Gravity.CENTER);
        logos.setPadding(ui.dp(10), 0, ui.dp(10), 0);
        if (g.locked) {
            TextView lock = ui.label("🔒", 26, Ui.TEXT, null);
            logos.addView(lock);
        } else {
            int shown = 0;
            for (Iptv.Channel c : g.channels) {
                if (c.logo.isEmpty()) continue;
                ImageView logo = new ImageView(a);
                logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
                int s = w / 4;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
                lp.setMargins(ui.dp(4), 0, ui.dp(4), 0);
                logos.addView(logo, lp);
                a.images.defer(logo, () -> a.images.load(logo, c.logo, s, true, null));
                if (++shown == 3) break;
            }
            if (shown == 0) logos.addView(ui.label(initials(g.name), 22, Ui.MUTED, Ui.BOLD));
        }
        card.addView(logos, new FrameLayout.LayoutParams(-1, -1));
        card.setOnClickListener(v -> openGroup(g.name, g.locked));
        card.setOnLongClickListener(v -> { groupOptions(g); return true; });
        cell.addView(card, new LinearLayout.LayoutParams(w, w * 9 / 16));
        cell.addView(a.caption(g.name, 13, Ui.TEXT, 9));
        cell.addView(a.caption(a.getResources().getQuantityString(R.plurals.live_channels, g.channels.size(), g.channels.size()), 11, Ui.MUTED, 2));
        return cell;
    }

    /** A channel: its logo (or its name where there's none), its number, and a star when it's a favorite. */
    View channelCell(final Iptv.Channel c, final String group, int w, Runnable changed) {
        LinearLayout cell = new LinearLayout(a);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setClipChildren(false);
        FrameLayout card = a.card();
        card.setContentDescription(c.name);
        TextView fallback = ui.label(LiveSet.trimmed(c.name, new LiveSet(a).trims()), 13, Ui.MUTED, Ui.MEDIUM);
        fallback.setGravity(Gravity.CENTER);
        fallback.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        fallback.setMaxLines(3);
        fallback.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(fallback, new FrameLayout.LayoutParams(-1, -1));
        if (!c.logo.isEmpty()) {
            ImageView logo = new ImageView(a);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            logo.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10));
            card.addView(logo, new FrameLayout.LayoutParams(-1, -1));
            a.images.defer(card, () -> a.images.load(logo, c.logo, w, true, () -> fallback.setVisibility(View.GONE)));
        }
        if (Iptv.of(a).favorite(c)) {
            TextView star = ui.label("★", 11, Ui.ON_ACCENT, Ui.BOLD);
            star.setGravity(Gravity.CENTER);
            star.setBackground(ui.round(Ui.ACCENT, 99));
            int s = ui.dp(20);
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(s, s, Gravity.TOP | Gravity.END);
            slp.setMargins(0, ui.dp(6), ui.dp(6), 0);
            card.addView(star, slp);
        }
        card.setOnClickListener(v -> play(a, c, group));
        card.setOnLongClickListener(v -> { channelOptions(c, changed); return true; });
        cell.addView(card, new LinearLayout.LayoutParams(w, w * 9 / 16));
        cell.addView(a.caption((c.number > 0 ? c.number + "  " : "") + LiveSet.trimmed(c.name, new LiveSet(a).trims()), 12, Ui.TEXT, 8));
        return cell;
    }

    /** A programme found by search: its name, when it is on and where. On now, it plays; later, it can remind. */
    View airingCell(final Iptv.Airing one, int w) {
        final LiveGuide.Show s = one.show;
        final boolean on = s.on(System.currentTimeMillis());
        final String name = LiveSet.trimmed(one.channel.name, new LiveSet(a).trims());
        String day = android.text.format.DateUtils.isToday(s.start) ? "" : android.text.format.DateFormat.format("EEE ", s.start).toString();
        final String when = on ? a.getString(R.string.search_on_now) : day + android.text.format.DateFormat.getTimeFormat(a).format(new java.util.Date(s.start));
        LinearLayout cell = new LinearLayout(a);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setClipChildren(false);
        FrameLayout card = a.card();
        card.setContentDescription(s.title + ", " + when + ", " + name);
        TextView title = ui.label(s.title, 14, Ui.TEXT, Ui.BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(ui.dp(12), ui.dp(16), ui.dp(12), ui.dp(4));
        title.setMaxLines(3);
        title.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(title, new FrameLayout.LayoutParams(-1, -1));
        TextView at = ui.label(when, 10, on ? Ui.ON_ACCENT : Ui.TEXT, Ui.BOLD);
        at.setPadding(ui.dp(7), ui.dp(2), ui.dp(7), ui.dp(2));
        at.setBackground(ui.round(on ? Ui.ACCENT : 0x99000000, 7));
        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        alp.setMargins(ui.dp(8), ui.dp(8), 0, 0);
        card.addView(at, alp);
        card.setOnClickListener(v -> {
            if (on) { play(a, one.channel, one.channel.group); return; }
            a.showNotice(s.title, when + "  ·  " + name + (s.about.isEmpty() ? "" : "\n\n" + s.about),
                    new String[]{a.getString(R.string.search_watch_channel, name), a.getString(R.string.search_open_in_guide), a.getString(R.string.cancel)},
                    new Runnable[]{() -> play(a, one.channel, one.channel.group), () -> play(a, one.channel, one.channel.group, true), null});
        });
        cell.addView(card, new LinearLayout.LayoutParams(w, w * 9 / 16));
        cell.addView(a.caption(name, 12, Ui.TEXT_DIM, 8));
        return cell;
    }

    private static String initials(String name) {
        String n = Iptv.fold(name).toUpperCase(Locale.ROOT);
        return n.length() > 3 ? n.substring(0, 3) : n;
    }

    // ------------------------------------------------------------ holding a channel or a group

    void channelOptions(final Iptv.Channel c, final Runnable changed) {
        final Iptv tv = Iptv.of(a);
        boolean fav = tv.favorite(c);
        final Runnable after = () -> { if (changed != null) changed.run(); a.renderPreservingScroll(); };
        List<String> says = new ArrayList<>();
        List<Runnable> does = new ArrayList<>();
        says.add(a.getString(R.string.live_play)); does.add(() -> play(a, c, c.group));
        says.add(a.getString(fav ? R.string.live_unfavorite : R.string.live_favorite)); does.add(() -> { tv.setFavorite(c, !fav); after.run(); });
        says.add(a.getString(R.string.wall)); does.add(() -> WallActivity.open(a, c));
        if (tv.list("iptvRecent").contains(c.key)) {
            says.add(a.getString(R.string.live_forget_recent)); does.add(() -> { tv.forgetRecent(c); after.run(); });
            says.add(a.getString(R.string.live_forget_all)); does.add(() -> { tv.forgetRecent(null); after.run(); });
        }
        if (fav) { says.add(a.getString(R.string.live_move_fav)); does.add(() -> mover(c.name, by -> tv.moveFavorite(c, by), null, after)); }
        says.add(a.getString(R.string.live_move)); does.add(() -> mover(c.name, by -> tv.move(c, by), tv.isMoved(c.group) ? () -> tv.ownOrder(c.group) : null, after));
        says.add(a.getString(R.string.live_hide_channel)); does.add(() -> { tv.hide(c, true); a.toast(a.getString(R.string.live_hidden_one, c.name)); after.run(); });
        says.add(a.getString(R.string.cancel)); does.add(null);
        a.showNotice(c.name, c.group, says.toArray(new String[0]), does.toArray(new Runnable[0]));
    }

    private void groupOptions(final Iptv.Group g) {
        final Iptv tv = Iptv.of(a);
        a.showNotice(g.name, a.getResources().getQuantityString(R.plurals.live_channels, g.channels.size(), g.channels.size()),
                new String[]{a.getString(R.string.live_hide_group), a.getString(g.locked ? R.string.live_unlock : R.string.live_lock),
                        a.getString(R.string.live_keep_only), a.getString(R.string.cancel)},
                new Runnable[]{() -> { tv.hideGroup(g.name, true); a.renderPreservingScroll(); },
                        () -> withPin(() -> { tv.lock(g.name, !g.locked); a.renderPreservingScroll(); }),
                        this::keepOnly, null});
    }

    /** Thousands of groups, a few wanted: tick the ones to keep, and the rest are hidden (and can be shown again). */
    private void keepOnly() {
        final List<Iptv.Group> all = Iptv.of(a).groups(true);
        final String[] names = new String[all.size()];
        final boolean[] on = new boolean[all.size()];
        for (int i = 0; i < names.length; i++) { names[i] = all.get(i).name; on[i] = !all.get(i).hidden; }
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.live_keep_only_title)
                .setMultiChoiceItems(names, on, (d, which, checked) -> on[which] = checked)
                .setPositiveButton(R.string.save, (d, w) -> {
                    java.util.Set<String> wanted = new java.util.HashSet<>();
                    for (int i = 0; i < names.length; i++) if (on[i]) wanted.add(names[i]);
                    Iptv.of(a).keepOnly(wanted);
                    a.renderPreservingScroll();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /**
     * Opens the guide: every group down the left, the channel playing in the corner, and the
     * group's channels against time. It starts on the channel watched last, or the first of the
     * group asked for.
     */
    void openGuide(String group) {
        Iptv tv = Iptv.of(a);
        Iptv.Channel start = null;
        String in = group;
        if (group != null) {
            List<Iptv.Channel> list = tv.inGroup(group);
            if (!list.isEmpty()) start = list.get(0);
        } else {
            List<Iptv.Channel> recent = tv.recent();
            // The one watched last, in its own group, so the guide opens where the viewer left off.
            for (Iptv.Channel c : recent) if (!tv.locked(c.group)) { start = c; in = c.group; break; }
            if (start == null) for (Iptv.Group g : tv.groups(false)) if (!g.locked && !g.channels.isEmpty()) { start = g.channels.get(0); in = g.name; break; }
        }
        if (start == null) { a.toast(a.getString(R.string.live_guide_nothing)); return; }
        play(a, start, in, true);
    }

    /** The groups as a plain list: pick one to open it in the guide, or to hide or lock it. */
    private void manageGroups(final List<Iptv.Group> groups) {
        String[] names = new String[groups.size()];
        for (int i = 0; i < names.length; i++) names[i] = (groups.get(i).locked ? "\uD83D\uDD12  " : "") + groups.get(i).name + "  ·  " + groups.get(i).channels.size();
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(a.getString(R.string.live_groups, groups.size()))
                .setItems(names, (d, which) -> {
                    final Iptv.Group g = groups.get(which);
                    a.showNotice(g.name, a.getResources().getQuantityString(R.plurals.live_channels, g.channels.size(), g.channels.size()),
                            new String[]{a.getString(R.string.live_open_guide), a.getString(R.string.live_hide_group), a.getString(g.locked ? R.string.live_unlock : R.string.live_lock),
                                    a.getString(R.string.live_move_group), a.getString(R.string.live_keep_only), a.getString(R.string.cancel)},
                            new Runnable[]{() -> { if (g.locked) withPin(() -> openGuide(g.name)); else openGuide(g.name); },
                                    () -> { Iptv.of(a).hideGroup(g.name, true); a.renderPreservingScroll(); },
                                    () -> withPin(() -> { Iptv.of(a).lock(g.name, !g.locked); a.renderPreservingScroll(); }),
                                    () -> mover(g.name, by -> Iptv.of(a).moveGroup(g.name, by), Iptv.of(a).isMoved(g.name) ? () -> Iptv.of(a).ownOrder(g.name) : null, a::renderPreservingScroll),
                                    this::keepOnly, null});
                })
                .setNegativeButton(R.string.close, null).show();
    }

    /** Up, down or to the top, as often as it takes: the box stays until it is closed. */
    void mover(String name, java.util.function.IntConsumer move, Runnable own, Runnable after) {
        List<String> says = new ArrayList<>();
        says.add(a.getString(R.string.live_move_up)); says.add(a.getString(R.string.live_move_down)); says.add(a.getString(R.string.live_move_top));
        if (own != null) says.add(a.getString(R.string.live_move_own));
        final android.app.AlertDialog d = new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(a.getString(R.string.live_move_title, name))
                .setItems(says.toArray(new String[0]), null).setNegativeButton(R.string.close, null).create();
        d.show();
        d.getListView().setOnItemClickListener((l, v, which, id) -> {
            new LiveSet(a).set("sort", Iptv.AS_LISTED); // an order of one's own needs the list as it is kept
            if (which == 3) { own.run(); d.dismiss(); } else move.accept(which == 0 ? -1 : which == 1 ? 1 : 0);
            after.run();
        });
    }

    void openGroup(String name, boolean locked) {
        Runnable open = () -> a.showPage(new LiveScreen(a, this, LiveScreen.GROUP, name));
        if (locked) withPin(open); else open.run();
    }

    // ------------------------------------------------------------ the PIN

    /**
     * Runs {@code then} once the PIN is given. Without a PIN yet, the first time asks for one
     * to set (locked groups need one to mean anything).
     */
    void withPin(final Runnable then) {
        final Iptv tv = Iptv.of(a);
        final boolean setting = tv.pin().isEmpty();
        final EditText box = new EditText(a);
        box.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        box.setHint(R.string.live_pin_hint);
        a.keyboardOnSelect(box);
        new Pad.Builder(a, R.style.PhoneTvDialog)
                .setTitle(setting ? R.string.live_pin_set : R.string.live_pin_enter)
                .setView(a.dialogForm(box))
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String typed = box.getText().toString().trim();
                    if (setting) {
                        if (typed.length() < 4) { a.toast(a.getString(R.string.live_pin_short)); return; }
                        tv.setPin(typed);
                        then.run();
                    } else if (typed.equals(tv.pin())) {
                        then.run();
                    } else {
                        a.toast(a.getString(R.string.live_pin_wrong));
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ------------------------------------------------------------ playlists

    /** M3U link or Xtream login, typed here; or sent from a phone, which is easier with a remote. */
    void addPlaylist() {
        a.showNotice(a.getString(R.string.live_add), a.getString(R.string.live_add_body),
                new String[]{a.getString(R.string.live_add_m3u), a.getString(R.string.live_add_xtream), a.getString(R.string.ha_setup_phone), a.getString(R.string.cancel)},
                new Runnable[]{() -> editPlaylist(newSource(Iptv.M3U)), () -> editPlaylist(newSource(Iptv.XTREAM)), a::setupFromBrowser, null});
    }

    private static Iptv.Source newSource(String kind) {
        Iptv.Source s = new Iptv.Source();
        s.kind = kind;
        return s;
    }

    void editPlaylist(final Iptv.Source s) {
        final boolean xtream = Iptv.XTREAM.equals(s.kind);
        final EditText name = field(R.string.live_field_name, s.name, false), url = field(xtream ? R.string.live_field_server : R.string.live_field_link, s.url, false);
        final EditText user = field(R.string.live_field_user, s.user, false), pass = field(R.string.live_field_pass, s.pass, true);
        final EditText guide = field(R.string.live_field_guide, s.guide, false);
        List<View> form = new ArrayList<>();
        form.add(url);
        if (xtream) { form.add(user); form.add(pass); }
        form.add(name);
        form.add(guide);
        new Pad.Builder(a, R.style.PhoneTvDialog)
                .setTitle(xtream ? R.string.live_add_xtream : R.string.live_add_m3u)
                .setView(a.dialogForm(form.toArray(new View[0])))
                .setPositiveButton(R.string.save, (d, w) -> {
                    Iptv.Source got = xtream ? newSource(Iptv.XTREAM) : Iptv.fromLink(url.getText().toString());
                    got.id = s.id;
                    if (xtream) {
                        got.url = Iptv.server(url.getText().toString());
                        got.user = user.getText().toString().trim();
                        got.pass = pass.getText().toString().trim();
                    }
                    got.name = name.getText().toString().trim();
                    got.guide = guide.getText().toString().trim();
                    got.shiftMinutes = s.shiftMinutes;
                    String missing = check(got);
                    if (missing != null) { a.toast(missing); return; }
                    if (!s.id.isEmpty()) Iptv.of(a).remove(s.id);
                    load(Iptv.of(a).add(got));
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private String check(Iptv.Source s) {
        if (!s.url.matches("(?i)https?://\\S+")) return a.getString(R.string.live_need_link);
        if (Iptv.XTREAM.equals(s.kind) && (s.user.isEmpty() || s.pass.isEmpty())) return a.getString(R.string.live_need_login);
        return null;
    }

    private EditText field(int hint, String value, boolean secret) {
        EditText e = new EditText(a);
        e.setSingleLine(true);
        e.setHint(hint);
        e.setText(value);
        e.setInputType(secret ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        a.keyboardOnSelect(e);
        return e;
    }

    /** Every playlist together, or one of them by itself. */
    private void pickOne() {
        final Iptv tv = Iptv.of(a);
        final List<Iptv.Source> all = tv.sources();
        String[] names = new String[all.size() + 1];
        names[0] = a.getString(R.string.live_all_playlists);
        for (int i = 0; i < all.size(); i++) names[i + 1] = all.get(i).name;
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.live_only_title)
                .setItems(names, (d, which) -> { tv.setOnly(which == 0 ? "" : all.get(which - 1).id); a.renderPreservingScroll(); })
                .setNegativeButton(R.string.close, null)
                .show();
    }

    /** Each playlist: refresh it, change it, or take it away. */
    private void playlists() {
        final List<Iptv.Source> all = Iptv.of(a).sources();
        String[] names = new String[all.size() + 1];
        for (int i = 0; i < all.size(); i++) {
            Iptv.Source s = all.get(i);
            String when = s.loaded == 0 ? a.getString(R.string.live_never) : android.text.format.DateUtils.getRelativeTimeSpanString(s.loaded).toString();
            names[i] = s.name + "\n" + a.getResources().getQuantityString(R.plurals.live_channels, s.channels, s.channels) + "  ·  " + when + (s.ends > 0 ? "  ·  " + Iptv.endsLine(a, s) : "");
        }
        names[all.size()] = a.getString(R.string.live_add);
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.live_playlists)
                .setItems(names, (d, which) -> {
                    if (which == all.size()) { addPlaylist(); return; }
                    final Iptv.Source s = all.get(which);
                    a.showNotice(s.name, s.where(),
                            new String[]{a.getString(R.string.live_refresh), a.getString(R.string.live_edit), a.getString(R.string.live_remove), a.getString(R.string.cancel)},
                            new Runnable[]{() -> load(s), () -> editPlaylist(s),
                                    () -> { Iptv.of(a).remove(s.id); a.renderPreservingScroll(); }, null});
                })
                .setNegativeButton(R.string.close, null)
                .show();
    }

    // ------------------------------------------------------------ loading

    /** Playlists more than half a day old are brought up to date behind the screen. */
    private void refreshStale() {
        final java.lang.ref.WeakReference<HomeActivity> here = new java.lang.ref.WeakReference<>(a);
        Vod.of(a).changed = () -> {
            HomeActivity one = here.get();
            if (one != null && !one.isFinishing() && !one.isDestroyed()) one.main.post(one::renderPreservingScroll);
        };
        Vod.of(a).refresh();
        for (Iptv.Source s : Iptv.of(a).sources()) {
            if (Iptv.of(a).stale(s) && !Iptv.of(a).isLoading(s.id) && s.error.isEmpty()) load(s);
        }
    }

    /** Loads a playlist in the background; the tab shows how it's going and redraws when it's done. */
    void load(final Iptv.Source s) {
        final Iptv tv = Iptv.of(a);
        if (tv.isLoading(s.id)) return;
        synchronized (loadingSays) { loadingSays.put(s.id, a.getString(R.string.live_loading_start, s.name)); }
        Thread t = new Thread(() -> {
            String problem = tv.load(s, (src, step, channels, bytes, total) -> {
                String said;
                if ("login".equals(step)) said = a.getString(R.string.live_loading_login, src.name);
                else if ("connecting".equals(step)) said = a.getString(R.string.live_loading_start, src.name);
                else if (total > 0) said = a.getString(R.string.live_loading_part, src.name, String.format(Locale.getDefault(), "%,d", channels), (int) (bytes * 100 / total));
                else said = a.getString(R.string.live_loading_count, src.name, String.format(Locale.getDefault(), "%,d", channels));
                synchronized (loadingSays) { loadingSays.put(src.id, said); }
            });
            synchronized (loadingSays) { loadingSays.remove(s.id); }
            a.main.post(() -> {
                if (a.isFinishing()) return;
                if (problem == null) a.toast(a.getString(R.string.live_loaded, s.name, String.format(Locale.getDefault(), "%,d", s.channels)));
                a.renderPreservingScroll();
            });
        }, "phonetv-playlist");
        t.setDaemon(true);
        t.start();
        a.main.post(a::renderPreservingScroll); // the tab shows the line saying it's loading
    }

    /** What a phone's browser sent: an M3U link, or an Xtream login. */
    void fromPhone(String link, String server, String user, String pass) {
        Iptv.Source s;
        if (server != null && !server.trim().isEmpty()) {
            s = newSource(Iptv.XTREAM);
            s.url = Iptv.server(server);
            s.user = user == null ? "" : user.trim();
            s.pass = pass == null ? "" : pass.trim();
        } else {
            s = Iptv.fromLink(link);
        }
        String missing = check(s);
        if (missing != null) { a.toast(missing); return; }
        load(Iptv.of(a).add(s));
    }

    // ------------------------------------------------------------ playing

    /** A channel by its key, from a reminder. A locked group still wants its PIN. */
    void watch(final String key) {
        final Iptv tv = Iptv.of(a);
        Thread t = new Thread(() -> {
            tv.channels(); // read off the screen's thread: a big playlist takes a moment
            a.main.post(() -> {
                if (a.isFinishing()) return;
                final Iptv.Channel c = tv.channel(key);
                if (c == null) { a.toast(a.getString(R.string.remind_gone)); return; }
                if (tv.locked(c.group)) withPin(() -> play(a, c, c.group)); else play(a, c, c.group);
            });
        }, "phonetv-reminded");
        t.setDaemon(true);
        t.start();
    }

    /** What Live TV does when Phone TV starts, for those who asked for it in Settings › Live TV. */
    static void starting(final HomeActivity a, final boolean mayPlay) {
        final LiveSet set = new LiveSet(a);
        final Iptv tv = Iptv.of(a);
        if (!tv.any()) return;
        if (set.on("listsAtStart")) { for (Iptv.Source s : tv.sources()) a.liveTv().load(s); }
        if (set.on("guideAtStart")) LiveGuide.of(a).again(null);
        if (!mayPlay || !set.on("last")) return;
        // A big playlist takes a moment to read: off the screen's own thread.
        Thread t = new Thread(() -> {
            List<Iptv.Channel> lately = tv.recent();
            if (lately.isEmpty() || tv.locked(lately.get(0).group)) return; // a locked channel waits for its PIN
            a.main.post(() -> { if (!a.isFinishing()) play(a, lately.get(0), lately.get(0).group); });
        }, "phonetv-last-channel");
        t.setDaemon(true);
        t.start();
    }

    /** Plays a channel in Phone TV's player; up and down there step through {@code group}. */
    static void play(HomeActivity a, Iptv.Channel c, String group) { play(a, c, group, false); }

    /** As above; {@code guide} opens the player on its guide instead of on the picture alone. */
    static void play(HomeActivity a, Iptv.Channel c, String group, boolean guide) {
        Iptv.of(a).watched(c);
        Bundle h = new Bundle();
        for (Map.Entry<String, String> e : c.headerMap().entrySet()) h.putString(e.getKey(), e.getValue());
        ArrayList<Bundle> others = new ArrayList<>();
        for (String other : otherWays(a, c)) {
            Bundle b = new Bundle();
            b.putString(PlayerActivity.X_URL, other);
            b.putBundle(PlayerActivity.X_HEADERS, h);
            others.add(b);
        }
        Intent i = new Intent(a, PlayerActivity.class)
                .putExtra(PlayerActivity.X_URL, c.url).putExtra(PlayerActivity.X_HEADERS, h)
                .putExtra(PlayerActivity.X_TITLE, c.name).putExtra(PlayerActivity.X_TYPE, "live")
                .putExtra(PlayerActivity.X_LABEL, c.group).putExtra(PlayerActivity.X_LOGO, c.logo)
                .putExtra(PlayerActivity.X_LIVE, c.key).putExtra(PlayerActivity.X_LIVE_GROUP, group == null ? c.group : group)
                .putExtra(PlayerActivity.X_LIVE_GUIDE, guide).putExtra(PlayerActivity.X_REMOTE, a.usingRemote())
                .putParcelableArrayListExtra(PlayerActivity.X_SPARES, others);
        try { a.startActivityForResult(i, REQUEST_LIVE); }
        catch (RuntimeException e) { a.toast(a.getString(R.string.player_failed)); }
    }

    /**
     * Another way to ask for the same channel when the first doesn't play: an Xtream provider
     * serves each channel both as a plain stream and as HLS, and some only answer one.
     */
    static List<String> otherWays(Context c, Iptv.Channel ch) {
        List<String> out = new ArrayList<>();
        if (ch.url.endsWith(".ts")) out.add(ch.url.substring(0, ch.url.length() - 3) + ".m3u8");
        else if (ch.url.endsWith(".m3u8") && ch.url.contains("/live/")) out.add(ch.url.substring(0, ch.url.length() - 5) + ".ts");
        return out;
    }

    /** Why a channel didn't play, in words. */
    static String whyNot(Context c, PlaybackException e) {
        Throwable cause = e.getCause();
        if (cause instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
            int code = ((androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) cause).responseCode;
            if (code == 401 || code == 403) return c.getString(R.string.live_why_refused, code);
            if (code == 404) return c.getString(R.string.live_why_gone);
            return c.getString(R.string.live_why_code, code);
        }
        switch (e.errorCode) {
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED:
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT: return c.getString(R.string.live_why_network);
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED:
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED: return c.getString(R.string.live_why_format);
            default: return c.getString(R.string.live_why_other, e.getErrorCodeName().replace("ERROR_CODE_", "").replace('_', ' ').toLowerCase(Locale.ROOT));
        }
    }

    static String groupName(Context c, String group) {
        if (FAVORITES.equals(group)) return c.getString(R.string.live_favorites);
        if (RECENT.equals(group)) return c.getString(R.string.live_recent);
        if (ALL.equals(group)) return c.getString(R.string.live_all_channels);
        return TextUtils.isEmpty(group) ? c.getString(R.string.live_ungrouped) : group;
    }
}
