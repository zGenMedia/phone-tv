package com.zgenmedia.tvhome;

import android.app.AlertDialog;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * "What's on": the two home rows fed by the viewer's own TV guide (see {@link Epg}), and
 * the few settings behind them.
 *
 * The point is the same as Channels and Pick for me: fewer decisions. One row is the
 * viewer's favourite channels with what each is showing and how long is left; the other
 * is the films on, or about to start, across the channels they chose to look through.
 * Choosing a card leads to the title's own page, and from there to wherever it can be watched.
 */
final class GuideRows {
    /** Films starting later than this aren't "what's on" yet. */
    private static final long AHEAD = 6 * Epg.HOUR;
    private static final int FILMS = 20, LISTED = 60;

    private final HomeActivity a;
    private final Ui ui;
    /** Each card on screen knows how to bring its own time-left up to date; run once a minute. */
    private final List<Runnable> clocks = new ArrayList<>();
    private boolean reading;
    /** The guide in memory. Read from disk on a worker and handed over here, so drawing the home screen never waits on a file. */
    private Epg.Guide guide;
    private final Runnable minute = new Runnable() {
        @Override public void run() {
            for (Runnable r : clocks) r.run();
            a.main.postDelayed(this, Epg.MINUTE);
        }
    };

    GuideRows(HomeActivity a) {
        this.a = a;
        this.ui = a.ui;
        // The home screen's copy of the guide is a small file; having it before the first draw
        // means the rows are there from the start rather than popping in a moment later.
        if (configured()) guide = Epg.saved(a);
    }

    boolean configured() { return !a.prefs.epgUrl().isEmpty(); }

    /** True once a guide has been read and is in memory. */
    boolean ready() { return configured() && guide != null; }

    // ------------------------------------------------------------ keeping it current

    /** Called when the home screen comes back: starts the minute clock and fetches the guide if it has gone stale. */
    void resume() {
        a.main.removeCallbacks(minute);
        a.main.postDelayed(minute, Epg.MINUTE);
        if (!configured() || reading) return;
        reading = true;
        work(() -> {
            final Epg.Guide kept = Epg.saved(a);
            if (Epg.stale(kept)) {
                if (kept != null) a.main.post(() -> show(kept)); // yesterday's is better than nothing while today's is fetched
                load(true, null);
            } else {
                a.main.post(() -> { reading = false; show(kept); });
            }
        });
    }

    /** Puts a guide on the home screen, unless it is the one already there. */
    private void show(Epg.Guide g) {
        if (g == guide) return;
        guide = g;
        a.renderPreservingScroll();
    }

    void pause() { a.main.removeCallbacks(minute); }

    /** Another device in the household changed the guide's address or choices: read it as this device now has it. */
    void changedElsewhere() {
        if (!configured()) { Epg.forget(a); guide = null; a.renderPreservingScroll(); return; }
        if (!reading) read(true, null);
    }

    /** The page is being rebuilt: the old cards are gone, and their clocks with them. */
    void forgetCards() { clocks.clear(); }

    /**
     * Reads the guide off the main thread and redraws the home screen when it's in.
     *
     * @param download false after a change of favourites or group, which only needs the copy already here re-read
     * @param failed   told why, when it can't be read; null to fail quietly (a background refresh)
     */
    private void read(final boolean download, final Failed failed) {
        reading = true;
        work(() -> load(download, failed));
    }

    private void load(boolean download, final Failed failed) {
        Epg.Guide read = null;
        String why = null;
        try { read = Epg.refresh(a, a.prefs, download); }
        catch (IOException | RuntimeException e) { why = e.getMessage() == null ? e.toString() : e.getMessage(); }
        final Epg.Guide fresh = read;
        final String reason = why;
        a.main.post(() -> {
            reading = false;
            if (fresh != null) show(fresh);
            else if (failed != null) failed.because(reason);
        });
    }

    /** A thread of its own: a large guide can take a minute, and nothing else should queue behind it. */
    private static void work(final Runnable r) {
        new Thread(() -> {
            // Reading a guide is the heaviest thing the app does; it gives way to whatever the viewer is doing.
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }, "phonetv-guide").start();
    }

    private interface Failed { void because(String reason); }

    // ------------------------------------------------------------ home rows

    /** The viewer's favourite channels: what's on each now, and how much of it is left. */
    void channelsRow(LinearLayout column) {
        Epg.Guide g = configured() ? guide : null;
        if (g == null) return;
        List<Epg.Channel> mine = new ArrayList<>();
        for (String id : a.prefs.epgFavourites()) if (g.channel(id) != null) mine.add(g.channel(id));
        if (mine.isEmpty()) return;

        column.addView(a.rowTitle(a.getString(R.string.row_tv_channels)));
        LinearLayout row = a.rowContainer(column);
        int w = a.cardWidth(a.land() ? 280 : 236), h = w * 9 / 16;
        for (final Epg.Channel c : mine) {
            FrameLayout card = a.card();
            // Behind everything: the artwork of what's on, darkened so the words over it read.
            final ImageView art = new Art(a);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(art, new FrameLayout.LayoutParams(-1, -1));
            View shade = new View(a);
            shade.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x99000000, 0x33000000, 0xE6000000}));
            card.addView(shade, new FrameLayout.LayoutParams(-1, -1));
            final String[] drawn = {null}; // the picture address on the card now, so the clock only loads on a change
            LinearLayout text = new LinearLayout(a);
            text.setOrientation(LinearLayout.VERTICAL);
            text.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(12));

            // The channel: its logo when the guide has one, its name either way until the logo arrives.
            FrameLayout badge = new FrameLayout(a);
            final TextView name = ui.label(c.name, 12, Ui.TEXT, Ui.MEDIUM);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            badge.addView(name, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL | Gravity.START));
            if (!c.icon.isEmpty()) {
                final ImageView logo = new Ui.LogoView(a);
                logo.setVisibility(View.GONE);
                badge.addView(logo, new FrameLayout.LayoutParams(ui.dp(72), ui.dp(28), Gravity.CENTER_VERTICAL | Gravity.START));
                a.images.defer(card, () -> a.images.load(logo, c.icon, ui.dp(72), true,
                        () -> { logo.setVisibility(View.VISIBLE); name.setVisibility(View.GONE); }));
            }
            text.addView(badge, new LinearLayout.LayoutParams(-1, ui.dp(28)));

            View gap = new View(a);
            text.addView(gap, new LinearLayout.LayoutParams(-1, 0, 1));
            final TextView title = ui.label("", 14, Ui.TEXT, Ui.BOLD);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(title);
            final TextView when = ui.label("", 11, 0xFFD0D0D0, Ui.MEDIUM);
            when.setMaxLines(1);
            when.setEllipsize(TextUtils.TruncateAt.END);
            when.setPadding(0, ui.dp(3), 0, 0);
            text.addView(when);
            card.addView(text, new FrameLayout.LayoutParams(-1, -1));

            final View played = progress(card);
            final int width = w;
            Runnable clock = () -> {
                long now = System.currentTimeMillis();
                Epg.Show on = guide == null ? null : guide.on(c.id, now);
                if (on == null) {
                    title.setText(R.string.tv_nothing_listed);
                    when.setText("");
                    played.getLayoutParams().width = 0;
                } else {
                    Epg.Show next = guide.after(on);
                    title.setText(on.title);
                    String picture = on.imdb.startsWith("tt") ? MediaItem.catalog(on.imdb, on.film ? "movie" : "series", on.title, on.year).backdrop(width)
                            : on.icon.isEmpty() ? null : on.icon;
                    if (picture != null && !picture.equals(drawn[0])) {
                        drawn[0] = picture;
                        a.images.load(art, picture, width, false, null);
                    } else if (picture == null && drawn[0] != null) {
                        drawn[0] = null;
                        art.setImageDrawable(null);
                    }
                    String left = left(on.end - now);
                    when.setText(next == null ? left : a.getString(R.string.tv_left_then, left, next.title));
                    played.getLayoutParams().width = (int) (width * (now - on.start) / (float) (on.end - on.start));
                }
                played.requestLayout();
            };
            clock.run();
            clocks.add(clock);

            a.focusKey(card, "tv:" + c.id);
            card.setOnClickListener(v -> tuneIn(c));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
            lp.rightMargin = ui.dp(10);
            row.addView(card, lp);
        }
    }

    /** Films that are on, or start in the next few hours, on the channels the viewer chose to look through. */
    void filmsRow(LinearLayout column) {
        final Epg.Guide g = configured() ? guide : null;
        if (g == null) return;
        long now = System.currentTimeMillis();
        List<Epg.Show> films = g.films(now, AHEAD, FILMS);
        if (films.isEmpty()) return;

        column.addView(a.rowTitle(a.getString(R.string.row_tv_films)));
        LinearLayout row = a.rowContainer(column);
        int w = a.cardWidth(a.land() ? 280 : 236), h = w * 9 / 16;
        for (final Epg.Show s : films) {
            final Epg.Channel channel = g.channel(s.channel);
            final String on = channel == null ? "" : channel.name;
            FrameLayout card = a.card();
            a.wideArt(card, art(s), w, true);

            final TextView tag = ui.label("", 11, Ui.TEXT, Ui.MEDIUM);
            tag.setMaxLines(1);
            tag.setEllipsize(TextUtils.TruncateAt.END);
            tag.setPadding(ui.dp(7), ui.dp(3), ui.dp(7), ui.dp(3));
            tag.setBackground(ui.round(0xB3000000, 8));
            FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            at.setMargins(ui.dp(8), ui.dp(8), ui.dp(8), 0);
            card.addView(tag, at);

            final View played = progress(card);
            final int width = w;
            Runnable clock = () -> {
                long t = System.currentTimeMillis();
                boolean running = s.onAt(t);
                String time = running ? left(s.end - t) : t >= s.end ? a.getString(R.string.tv_ended) : DateFormat.getTimeFormat(a).format(new Date(s.start));
                tag.setText(on.isEmpty() ? time : on + "  ·  " + time);
                played.getLayoutParams().width = running ? (int) (width * (t - s.start) / (float) (s.end - s.start)) : 0;
                played.requestLayout();
            };
            clock.run();
            clocks.add(clock);

            a.focusKey(card, "tvfilm:" + s.channel + ":" + s.start);
            card.setOnClickListener(v -> film(s, channel));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
            lp.rightMargin = ui.dp(10);
            row.addView(card, lp);
        }
    }

    /** A film as a card can draw it: the catalog's artwork when its name was found there, else the guide's own picture. */
    private static MediaItem art(Epg.Show s) {
        if (s.imdb.startsWith("tt")) return MediaItem.catalog(s.imdb, "movie", s.title, s.year);
        MediaItem m = new MediaItem(MediaItem.Source.CATALOG);
        m.id = "";
        m.type = "movie";
        m.title = s.title;
        m.backdropRef = s.icon;
        return m;
    }

    /** The amber line along a card's foot, as on Continue watching; its width is set by the card's clock. */
    private View progress(FrameLayout card) {
        View track = new View(a);
        track.setBackgroundColor(0x55FFFFFF);
        card.addView(track, new FrameLayout.LayoutParams(-1, ui.dp(3), Gravity.BOTTOM));
        View fill = new View(a);
        fill.setBackgroundColor(0xFFE5A00D);
        card.addView(fill, new FrameLayout.LayoutParams(0, ui.dp(3), Gravity.BOTTOM | Gravity.START));
        return fill;
    }

    private String left(long ms) {
        int minutes = (int) Math.max(1, Math.round(ms / (double) Epg.MINUTE));
        return minutes >= 60 ? a.getString(R.string.tv_left_hours, minutes / 60, minutes % 60) : a.getString(R.string.tv_left_minutes, minutes);
    }

    // ------------------------------------------------------------ choosing something

    /**
     * A favourite channel: what's on it now and next. The show that's on can be opened when
     * the catalog knows it, which is where it can actually be watched from (an app that
     * carries it, or the viewer's sources).
     */
    private void tuneIn(Epg.Channel c) {
        Epg.Guide g = guide;
        long now = System.currentTimeMillis();
        final Epg.Show on = g == null ? null : g.on(c.id, now);
        StringBuilder lines = new StringBuilder();
        Epg.Show s = on;
        for (int i = 0; s != null && i < 4; i++, s = g.after(s)) {
            if (lines.length() > 0) lines.append('\n');
            lines.append(DateFormat.getTimeFormat(a).format(new Date(s.start))).append("   ").append(s.title);
        }
        if (lines.length() == 0) lines.append(a.getString(R.string.tv_nothing_listed));
        if (on == null) {
            a.showNotice(c.name, lines.toString(), new String[]{a.getString(R.string.close)}, new Runnable[]{null});
            return;
        }
        a.showNotice(c.name, lines.toString(), new String[]{a.getString(R.string.tv_find_title, on.title), a.getString(R.string.close)},
                new Runnable[]{() -> find(on), null});
    }

    /** Opens a programme's page in the catalog, looking its name up first if that hasn't been done. */
    private void find(final Epg.Show s) {
        if (s.imdb.startsWith("tt")) { a.showDetails(MediaItem.catalog(s.imdb, s.film ? "movie" : "series", s.title, s.year)); return; }
        a.toast(a.getString(R.string.tv_looking_up, s.title));
        work(() -> {
            String id = "";
            try {
                id = WatchExtras.findByName(s.title, s.year, !s.film);
                if (id.isEmpty()) id = WatchExtras.findByName(s.title, s.year, s.film); // filed the other way round
            } catch (IOException | org.json.JSONException | RuntimeException unknown) { /* said below */ }
            final String found = id;
            a.main.post(() -> {
                if (found.isEmpty()) { a.toast(a.getString(R.string.tv_not_in_catalog, s.title)); return; }
                s.imdb = found;
                a.showDetails(MediaItem.catalog(found, s.film ? "movie" : "series", s.title, s.year));
            });
        });
    }

    private void film(final Epg.Show s, Epg.Channel channel) {
        if (s.imdb.startsWith("tt")) { find(s); return; }
        java.text.DateFormat clock = DateFormat.getTimeFormat(a);
        String body = (channel == null ? "" : channel.name + "\n") + clock.format(new Date(s.start)) + " – " + clock.format(new Date(s.end));
        a.showNotice(s.year.isEmpty() ? s.title : s.title + " (" + s.year + ")", body,
                new String[]{a.getString(R.string.tv_find_title, s.title), a.getString(R.string.close)}, new Runnable[]{() -> find(s), null});
    }

    // ------------------------------------------------------------ settings

    /** One line for Settings: how many channels the guide has and how old it is. */
    String status() {
        Epg.Guide g = configured() ? guide : null;
        if (g == null) return a.getString(configured() ? R.string.tv_guide_not_read : R.string.off);
        long hours = (System.currentTimeMillis() - g.fetchedAt) / Epg.HOUR;
        return a.getResources().getQuantityString(R.plurals.tv_guide_channels, g.channelCount, g.channelCount)
                + "  ·  " + (hours < 1 ? a.getString(R.string.tv_guide_fresh) : a.getString(R.string.tv_guide_age, hours));
    }

    /** The guide's address: typed once, checked by reading the guide before it is kept. */
    void editAddress(final Runnable done) {
        final EditText box = new EditText(a);
        box.setHint(R.string.tv_guide_address_hint);
        box.setSingleLine(true);
        box.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        box.setText(a.prefs.epgUrl());
        a.keyboardOnSelect(box);
        String help = a.getString(R.string.tv_guide_help);
        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle(R.string.set_tv_guide_address)
                .setView(a.dialogForm(a.dialogText(help), box))
                .setPositiveButton(R.string.save, (d, w) -> {
                    final String typed = box.getText().toString().trim(), before = a.prefs.epgUrl();
                    if (typed.isEmpty()) {
                        a.prefs.setEpgUrl("");
                        Epg.forget(a);
                        guide = null;
                        a.renderPreservingScroll();
                        if (done != null) done.run();
                        return;
                    }
                    a.prefs.setEpgUrl(typed);
                    a.toast(a.getString(R.string.tv_guide_reading));
                    read(true, reason -> {
                        // A guide that can't be read isn't kept; the one that worked before stays.
                        a.prefs.setEpgUrl(before);
                        a.showNotice(a.getString(R.string.tv_guide_failed), reason, new String[]{a.getString(R.string.close)}, new Runnable[]{null});
                    });
                    if (done != null) done.run();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    void updateNow(Runnable done) {
        a.toast(a.getString(R.string.tv_guide_reading));
        read(true, reason -> a.showNotice(a.getString(R.string.tv_guide_failed), reason, new String[]{a.getString(R.string.close)}, new Runnable[]{null}));
        if (done != null) done.run();
    }

    /** The groups on offer: the big US networks, everything, then each country the guide's channel ids name. */
    List<String> groups() {
        List<String> out = new ArrayList<>();
        out.add(Epg.GROUP_US_MAJOR);
        out.add(Epg.GROUP_ALL);
        Epg.Guide g = guide;
        if (g != null) out.addAll(g.countries());
        if (!out.contains(a.prefs.epgGroup())) out.add(a.prefs.epgGroup());
        return out;
    }

    String groupName(String group) {
        if (Epg.GROUP_US_MAJOR.equals(group)) return a.getString(R.string.tv_group_us);
        if (Epg.GROUP_ALL.equals(group)) return a.getString(R.string.tv_group_all);
        String country = new Locale("", group.toUpperCase(Locale.ROOT)).getDisplayCountry();
        return country.isEmpty() ? group.toUpperCase(Locale.ROOT) : country;
    }

    void setGroup(String group) {
        a.prefs.setEpgGroup(group);
        read(false, null);
    }

    /**
     * Picks the favourite channels. A guide can list thousands, so the list is whatever
     * matches the words typed, shown as the viewer types; before anything is typed it is
     * the channels already chosen and then the first of the rest. Each line is a plain
     * row the remote can land on, ticked or not.
     */
    void pickChannels(final Runnable done) {
        if (guide == null) { a.toast(a.getString(R.string.tv_guide_not_read)); return; }
        // The full list of channels is large and kept apart from what the home screen uses; fetch it, then ask.
        work(() -> {
            final Epg.Guide everything = Epg.everything(a);
            a.main.post(() -> {
                if (everything == null) a.toast(a.getString(R.string.tv_guide_not_read));
                else pickChannels(Epg.byName(everything), done);
            });
        });
    }

    private void pickChannels(final List<Epg.Channel> all, final Runnable done) {
        final List<String> chosen = new ArrayList<>(a.prefs.epgFavourites());
        final EditText find = new EditText(a);
        find.setHint(R.string.tv_find_hint);
        find.setSingleLine(true);
        find.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        a.keyboardOnSelect(find);
        final TextView count = a.dialogText("");
        final LinearLayout rows = new LinearLayout(a);
        rows.setOrientation(LinearLayout.VERTICAL);

        final Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            String[] words = find.getText().toString().trim().toLowerCase(Locale.ROOT).split("\\s+");
            List<Epg.Channel> listed = new ArrayList<>();
            for (Epg.Channel c : all) if (chosen.contains(c.id)) listed.add(c);
            int matches = 0;
            for (Epg.Channel c : all) {
                if (chosen.contains(c.id)) continue;
                String name = c.name.toLowerCase(Locale.ROOT);
                boolean match = true;
                for (String w : words) match &= name.contains(w); // every word, in any order: "hbo east" finds "US: HBO HD (East)"
                if (!match) continue;
                matches++;
                if (listed.size() < LISTED) listed.add(c);
            }
            rows.removeAllViews();
            for (final Epg.Channel c : listed) {
                final boolean ticked = chosen.contains(c.id);
                TextView row = ui.label((ticked ? "✓   " : "      ") + c.name, 15, ticked ? Ui.TEXT : Ui.MUTED, ticked ? Ui.BOLD : Ui.MEDIUM);
                row.setPadding(ui.dp(12), ui.dp(11), ui.dp(12), ui.dp(11));
                row.setMaxLines(1);
                row.setEllipsize(TextUtils.TruncateAt.END);
                row.setFocusable(true);
                row.setClickable(true);
                row.setBackground(ui.ripple(ui.round(0x00000000, 10)));
                ui.focusRing(row, 10);
                row.setOnClickListener(v -> {
                    if (ticked) chosen.remove(c.id);
                    else if (chosen.size() >= Epg.FAVOURITES) { a.toast(a.getString(R.string.tv_five_at_most, Epg.FAVOURITES)); return; }
                    else chosen.add(c.id);
                    fill[0].run();
                });
                rows.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            count.setText(a.getString(R.string.tv_pick_count, chosen.size(), Epg.FAVOURITES)
                    + (matches > LISTED - chosen.size() ? "  ·  " + a.getString(R.string.tv_pick_more, matches) : ""));
        };
        find.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { fill[0].run(); }
        });
        fill[0].run();

        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle(a.getString(R.string.set_tv_channels_pick, Epg.FAVOURITES))
                .setView(a.dialogForm(find, count, rows))
                .setPositiveButton(R.string.save, (d, w) -> {
                    a.prefs.setEpgFavourites(chosen);
                    read(false, null);
                    if (done != null) done.run();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
