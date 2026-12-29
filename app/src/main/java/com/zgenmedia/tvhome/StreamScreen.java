package com.zgenmedia.tvhome;

import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The sources for one movie or episode, from the user's add-ons. The title's artwork
 * fills the page with its logo in the open, and the sources sit in one frosted panel:
 * beside the logo on a wide screen, under it on a tall one. Along the top of the panel
 * each add-on that was asked has a chip with its own picture that shows it thinking, then
 * how many it found, and narrows the list when pressed. Each source is a card.
 *
 * A card answers "which one?" at a glance: a coloured tile for the picture quality,
 * badges for the extras (HDR, Atmos), then the file's name, where it comes from and how
 * big it is. Anything unusual is said in words: a source that opens in another app, or
 * one this device probably can't show. The one most likely to play well here is marked.
 *
 * A direct link plays in Phone TV's player, and so does a torrent (see TorrentEngine);
 * a web page or YouTube video opens where it belongs. Long-press any
 * playable source to send it to another video app.
 */
final class StreamScreen implements Overlay {
    private final HomeActivity a;
    private final Ui ui;
    private final FrameLayout root;
    private final MediaItem item;
    private final String episodeId, episodeLabel;
    private final String nextEpisodeId, nextLabel;
    /** "Play the first source" may act on this page. False when the viewer asked to see the list. */
    private final boolean mayAutoPlay;
    /** How many other sources ride along with an auto-played one, to fall back on. */
    private static final int SPARES = 40;

    private List<Addons.Stream> streams;  // null while loading
    private String onlyAddon;             // null: all add-ons
    private View firstFocus;
    /** The add-ons that were asked, in there installed order, and the ones yet to answer (null untill the first answer). */
    private final List<Addons.Addon> asked = new ArrayList<>();
    private java.util.Set<String> pending;
    /** Sources that have been on screen already: only new ones slide in. */
    private final java.util.Set<String> shownOnce = new java.util.HashSet<>();
    private LinearLayout tiles;

    StreamScreen(HomeActivity activity, MediaItem item, String episodeId, String episodeLabel, String nextEpisodeId, String nextLabel, boolean mayAutoPlay) {
        this.mayAutoPlay = mayAutoPlay;
        a = activity;
        ui = activity.ui;
        this.item = item;
        this.episodeId = episodeId;
        this.episodeLabel = episodeLabel == null ? "" : episodeLabel;
        this.nextEpisodeId = nextEpisodeId;
        this.nextLabel = nextLabel;
        root = new FrameLayout(activity);
        root.setClickable(true);
        Vod.of(activity).know(item);
        for (Addons.Addon one : Addons.of(activity).askable())
            if (one.serves("stream", item.isShow() ? "series" : "movie", episodeId != null ? episodeId : item.id)) asked.add(one);
        build();
        fetch();
    }

    @Override public View view() { return root; }
    @Override public View firstFocus() { return firstFocus; }
    @Override public boolean onBack() { return false; }
    @Override public void rebuild() { build(); if (a.usingRemote() && root.getVisibility() == View.VISIBLE && firstFocus != null) firstFocus.requestFocus(); }

    @Override
    public boolean move(View focused, int direction) {
        View next = HomeActivity.nextFocus(root, focused, direction);
        if (next != null && next != focused) next.requestFocus();
        return true;
    }

    /** The add-on whose sources go first. A title opened from the provider's own list plays the provider's copy. */
    private String firstAddon() { return Vod.of(a).chose(item.id) ? Addons.IPTV : a.prefs.firstAddon(); }

    private void fetch() {
        final String type = item.isShow() ? "series" : "movie";
        final String id = episodeId != null ? episodeId : item.id;
        final long asked = System.currentTimeMillis();
        Addons.of(a).streams(type, id, (soFar, done, waiting) -> {
            final List<Addons.Stream> found = soFar;
            // A torrent plays here like anything else, through the engine's address on this device.
            // On the rare processor the engine isn't built for, it goes to Stremio if that's installed, and isn't listed if not.
            // With a download service signed in, it is asked first and this device stays out of the swarm.
            // Without one, or when the service doesn't hold the file, the torrent plays here only if the viewer allows it.
            boolean allowed = a.prefs.torrentsHere(), engine = allowed && TorrentEngine.usable();
            boolean stremio = allowed && a.playerPackage(Prefs.PLAY_STREMIO) != null, service = !Debrid.signedIn(a.prefs).isEmpty();
            int[] numbers = CatalogRepository.numbered(episodeId);
            TorrentEngine.share(a.prefs.torrentSharing());
            for (java.util.Iterator<Addons.Stream> it = found.iterator(); it.hasNext(); ) {
                Addons.Stream s = it.next();
                // A link the add-on gave is left alone. An address handed out here earlier is worked out
                // again, since what is signed in or allowed may have changed since.
                if (s.infoHash == null || (s.playable() && !Debrid.gated(s.url) && !TorrentEngine.serves(s.url))) continue;
                s.url = null;
                String swarm = null;
                if (engine) {
                    try { swarm = TorrentEngine.address(a.getExternalCacheDir() != null ? a.getExternalCacheDir() : a.getCacheDir(), s.infoHash, s.fileIdx, s.sources, s.filename); }
                    catch (IOException noRoom) { /* the service may still have it */ }
                }
                if (service) {
                    try { s.url = Debrid.address(a.prefs, s, numbers == null ? 0 : numbers[0], numbers == null ? 0 : numbers[1], swarm); }
                    catch (IOException noGate) { s.url = swarm; }
                } else {
                    s.url = swarm;
                }
                if (s.url == null && !stremio) it.remove();
            }
            // The viewer's filters (Settings › Sources › Source filters): what's hidden never shows.
            filter(a.prefs, found);
            // The quality chosen in Settings goes to the top; everything else stays, underneath.
            VideoSupport.sortByPreference(found, StreamScreen::describe, a.prefs.preferredQuality());
            // Sources matching the viewer's words ("1080p", "cached") go first.
            matchFirst(a.prefs.autoPlayMatch(), found);
            // Then the viewer's chosen add-on ahead of the rest, each side keeping the order it was just given.
            final String first = firstAddon();
            if (!first.isEmpty()) {
                List<Addons.Stream> theirs = new ArrayList<>(), others = new ArrayList<>();
                for (Addons.Stream s : found) (first.equals(s.addon) ? theirs : others).add(s);
                found.clear();
                found.addAll(theirs);
                found.addAll(others);
            }
            final boolean firstPending = !first.isEmpty() && waiting.contains(first);
            final java.util.Set<String> still = new java.util.HashSet<>(waiting);
            a.main.post(() -> { pending = still; arrived(found, done, firstPending, System.currentTimeMillis() - asked); });
        });
    }

    /** Set once auto-play has started something, or the viewer has: later arrivals then only fill the list. */
    private boolean settled;
    private boolean stillAsking = true;

    /**
     * More sources are in. They go on screen straight away. If this visit is to auto-play,
     * it starts as soon as there is a direct link to start, without waiting for the slower
     * add-ons; with only torrents so far it gives the others a moment first, since a direct
     * link starts sooner than a torrent does.
     */
    private void arrived(List<Addons.Stream> found, boolean done, boolean firstPending, long waitedMs) {
        if (root.getParent() == null && streams != null) return; // the page was closed while an add-on was still answering
        streams = found;
        stillAsking = !done;
        if (!settled && mayAutoPlay && a.prefs.autoPlayFirst()) {
            // The viewer's chosen add-on hasn't answered yet. It goes first however slow it is; only its failing lets the others in.
            if (firstPending) { fillTiles(); return; }
            List<Addons.Stream> line = inOrder(found);
            boolean direct = !line.isEmpty() && line.get(0).infoHash == null && VideoSupport.likelyToShow(describe(line.get(0)));
            int again = sameAsLastTime(line);
            if (again > 0) line.add(0, line.remove(again));
            if (again >= 0) direct = true;
            if (!line.isEmpty() && (direct || done || waitedMs > Prefs.AUTOPLAY_WAITS_MS[a.prefs.autoPlayWait()])) {
                settled = true;
                a.closeOverlay();
                // Every other source rides along: if this one is dead, the player moves to the next by itself.
                play(line.get(0), line.subList(1, Math.min(line.size(), 1 + SPARES)));
                return;
            }
            if (!done) { fillTiles(); return; } // keep the "asking" page up; nothing to choose from yet
        }
        if (done) settled = true;
        // Redraw with what's here, leaving the remote on the source it was on.
        View f = a.focused();
        boolean had = f != null && HomeActivity.isInside(f, root);
        Addons.Stream on = null;
        for (Map.Entry<Addons.Stream, View> e : cards.entrySet()) if (e.getValue() == f) on = e.getKey();
        build();
        View same = on == null ? null : cards.get(on);
        if (had && a.usingRemote()) {
            if (same != null) same.requestFocus();
            else if (firstFocus != null) firstFocus.requestFocus();
        }
    }

    /**
     * The order sources are tried in. The viewer's chosen add-on's come first, then the
     * rest; within each, direct links (they start at once), then torrents, then anything
     * this device may not be able to show. The preferred quality has already been put on
     * top by the sort, and stays on top inside each of those.
     */
    private List<Addons.Stream> inOrder(List<Addons.Stream> found) {
        String first = firstAddon();
        List<Addons.Stream> out = new ArrayList<>();
        for (int pass = 0; pass < 2; pass++) {
            List<Addons.Stream> line = new ArrayList<>(), swarms = new ArrayList<>(), doubtful = new ArrayList<>();
            for (Addons.Stream s : found) {
                boolean chosen = !first.isEmpty() && first.equals(s.addon);
                if (!s.playable() || chosen != (pass == 0)) continue;
                // Through the viewer's download service a torrent is an ordinary link, and takes its place by quality.
                boolean swarm = s.infoHash != null && !Debrid.gated(s.url);
                (!VideoSupport.likelyToShow(describe(s)) ? doubtful : swarm ? swarms : line).add(s);
            }
            out.addAll(line);
            out.addAll(swarms);
            out.addAll(doubtful);
        }
        return out;
    }

    /** With only torrents answered, how long auto-play holds on for a direct link before starting one. */
    /** Each source's card on the page now, so focus can be put back on the same source after a redraw. */
    private final Map<Addons.Stream, View> cards = new java.util.IdentityHashMap<>();

    private void build() {
        root.removeAllViews();
        root.setBackgroundColor(Ui.BG);
        firstFocus = null;
        cards.clear();
        boolean land = a.land();

        // Artwork over the whole page, darkened only as far as the words on it need.
        String art = item.backdrop(land ? 1280 : 780);
        if (art != null) {
            ImageView back = new Art(a);
            back.setScaleType(ImageView.ScaleType.CENTER_CROP);
            root.addView(back, new FrameLayout.LayoutParams(-1, -1));
            a.images.load(back, art, land ? 1280 : 780, false, null);
            View shade = new View(a);
            shade.setBackground(Ui.fade(land, Ui.BG, land ? new float[]{0f, 0.42f, 1f} : new float[]{0f, 0.16f, 0.42f, 1f},
                    land ? new float[]{0.74f, 0.48f, 0.5f} : new float[]{0.45f, 0.12f, 0.74f, 0.92f}));
            root.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        }

        tiles = new LinearLayout(a);
        HorizontalScrollView strip = new HorizontalScrollView(a);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setFocusable(false);
        strip.setClipToPadding(false);
        strip.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(10));
        strip.addView(tiles);
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(16) + (land ? 0 : a.insetBottom));
        LinearLayout inside = new LinearLayout(a);
        inside.setOrientation(LinearLayout.VERTICAL);
        inside.addView(strip, new LinearLayout.LayoutParams(-1, -2));
        FrameLayout panel = new FrameLayout(a);
        if (land) {
            // Sideways: the title on the left, the panel down the right with a scroll of its own.
            LinearLayout split = new LinearLayout(a);
            split.setBaselineAligned(false);
            LinearLayout side = new LinearLayout(a);
            side.setGravity(Gravity.CENTER);
            side.setPadding(a.gutter(), a.insetTop + ui.dp(20), ui.dp(26), a.insetBottom + ui.dp(20));
            side.addView(about(), new LinearLayout.LayoutParams(-1, -2));
            split.addView(side, new LinearLayout.LayoutParams(0, -1, 2));
            frost(panel, art, 24, 24);
            inside.addView(scroller(list), new LinearLayout.LayoutParams(-1, 0, 1));
            panel.addView(inside, new FrameLayout.LayoutParams(-1, -1));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, -1, 3);
            plp.setMargins(0, a.insetTop + ui.dp(16), a.insetRight + ui.dp(16), a.insetBottom + ui.dp(16));
            split.addView(panel, plp);
            root.addView(split, new FrameLayout.LayoutParams(-1, -1));
        } else {
            // Upright: the title over the art, the panel under it, and the page itself scrolls.
            int tall = a.getResources().getDisplayMetrics().heightPixels;
            LinearLayout column = new LinearLayout(a);
            column.setOrientation(LinearLayout.VERTICAL);
            LinearLayout top = new LinearLayout(a);
            top.setGravity(Gravity.BOTTOM);
            top.setMinimumHeight((int) (tall * 0.40f));
            top.setPadding(a.gutter(), a.insetTop + ui.dp(64), a.insetRight + ui.dp(20), ui.dp(22));
            top.addView(about(), new LinearLayout.LayoutParams(-1, -2));
            column.addView(top, new LinearLayout.LayoutParams(-1, -2));
            frost(panel, null, 24, 0);
            panel.setMinimumHeight((int) (tall * 0.60f));
            inside.addView(list, new LinearLayout.LayoutParams(-1, -2));
            panel.addView(inside, new FrameLayout.LayoutParams(-1, -2));
            column.addView(panel, new LinearLayout.LayoutParams(-1, -2));
            root.addView(scroller(column), new FrameLayout.LayoutParams(-1, -1));
        }
        fillTiles();

        boolean asking = streams == null || (streams.isEmpty() && stillAsking);
        if (asking) {
            View line = Loading.line(a, a.getString(R.string.sources_loading, Math.max(1, asked.size())));
            line.setPadding(0, ui.dp(4), 0, ui.dp(12)); // this page has its own side margins
            list.addView(line);
            list.addView(Loading.rows(a, 4, 84));
        } else if (streams.isEmpty()) {
            list.addView(note(a.getString(R.string.sources_none)));
        } else {
            List<Addons.Stream> showing = new ArrayList<>();
            for (Addons.Stream s : streams) if (onlyAddon == null || onlyAddon.equals(s.addon)) showing.add(s);
            TextView how = ui.label(a.getResources().getQuantityString(a.usingRemote() ? R.plurals.sources_how_remote : R.plurals.sources_how_touch,
                    showing.size(), showing.size()), 12, Ui.MUTED, null);
            how.setPadding(ui.dp(2), 0, 0, ui.dp(10));
            list.addView(how);
            // The same pick auto-play would make: the first one that plays here and should show a picture.
            Addons.Stream best = null;
            for (Addons.Stream s : showing) if (s.playable() && VideoSupport.likelyToShow(describe(s))) { best = s; break; }
            int fresh = 0;
            for (Addons.Stream s : showing) {
                View card = card(s, s == best && showing.size() > 1);
                cards.put(s, card);
                list.addView(card);
                // One that wasn't here a moment ago slides up into place, each a beat after the last.
                if (shownOnce.add(sourceKey(s) + "\n" + s.url + "\n" + s.infoHash) && fresh < 12) {
                    card.setAlpha(0f);
                    card.setTranslationY(ui.dp(14));
                    card.animate().alpha(1f).translationY(0).setStartDelay(fresh++ * 35L).setDuration(220).start();
                }
            }
            // The remote starts on the one most likely to play well, so one press plays it.
            if (best != null) firstFocus = cards.get(best);
            // Some add-ons are still thinking: say so under what has arrived, quietly.
            if (stillAsking) {
                View line = Loading.line(a, a.getString(R.string.sources_more_coming));
                line.setPadding(0, ui.dp(10), 0, ui.dp(12));
                list.addView(line);
            }
        }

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
        if (firstFocus == null) firstFocus = tiles.getChildCount() > 0 && tiles.getChildAt(0).isFocusable() ? tiles.getChildAt(0) : back;
    }

    private ScrollView scroller(View inside) {
        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.setClipToPadding(false);
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> a.images.flush());
        scroll.addView(inside, new FrameLayout.LayoutParams(-1, -2));
        return scroll;
    }

    /**
     * The panel's glass. Blurring what is behind a view needs a newer Android than many TVs
     * have, so the art is drawn again inside it from a tiny copy that is blurred by hand.
     * Stretched over the panel it is only soft colour, wich is the look, on any device.
     */
    private void frost(FrameLayout panel, String art, int topRound, int bottomRound) {
        float t = ui.dp(topRound), b = ui.dp(bottomRound);
        float[] corners = {t, t, t, t, b, b, b, b};
        if (art != null) {
            ImageView soft = new ImageView(a);
            soft.setScaleType(ImageView.ScaleType.CENTER_CROP);
            panel.addView(soft, new FrameLayout.LayoutParams(-1, -1));
            a.images.load(soft, art, 120, false, () -> {
                if (soft.getDrawable() instanceof android.graphics.drawable.BitmapDrawable) soft.setImageBitmap(SourceArt.soften(((android.graphics.drawable.BitmapDrawable) soft.getDrawable()).getBitmap()));
            });
        }
        android.graphics.drawable.GradientDrawable tint = new android.graphics.drawable.GradientDrawable();
        tint.setColor(art != null ? 0xB80D0F15 : 0xD9141720);
        tint.setCornerRadii(corners);
        tint.setStroke(Math.max(1, ui.dp(1)), 0x1FFFFFFF);
        View glass = new View(a);
        glass.setBackground(tint);
        panel.addView(glass, new FrameLayout.LayoutParams(-1, -1));
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(0x00000000);
        shape.setCornerRadius(t); // an outline needs one radius; the square-bottomed one has nothing to clip
        panel.setBackground(shape);
        panel.setClipToOutline(bottomRound == topRound);
    }

    /** What is about to play, centered: its logo (its name untill the logo is in), the year and rating, and the episode. */
    private View about() {
        boolean land = a.land();
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setGravity(Gravity.CENTER_HORIZONTAL);
        final TextView name = ui.label(item.title, land ? 30 : 28, Ui.TEXT, Ui.BOLD);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(3);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setShadowLayer(ui.dp(4), 0, ui.dp(1), 0xCC000000);
        if (item.logo() != null) {
            final ImageView logo = new ImageView(a);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            logo.setVisibility(View.GONE);
            logo.setContentDescription(item.title);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, ui.dp(land ? 130 : 110));
            int side = land ? 0 : ui.dp(28);
            llp.setMargins(side, 0, side, 0);
            words.addView(logo, llp);
            a.images.load(logo, item.logo(), ui.dp(420), true, () -> { logo.setVisibility(View.VISIBLE); name.setVisibility(View.GONE); });
        }
        words.addView(name);
        List<String> facts = nonEmpty(item.year, item.genres, item.rating.isEmpty() ? "" : "★ " + item.rating);
        if (!facts.isEmpty()) {
            TextView meta = ui.label(TextUtils.join("  ·  ", facts), 13, Ui.TEXT, Ui.MEDIUM);
            meta.setGravity(Gravity.CENTER);
            meta.setShadowLayer(ui.dp(4), 0, ui.dp(1), 0xCC000000);
            meta.setPadding(0, ui.dp(12), 0, 0);
            words.addView(meta);
        }
        if (!episodeLabel.isEmpty()) {
            TextView what = ui.label(episodeLabel, 13, Ui.TEXT, Ui.BOLD);
            what.setGravity(Gravity.CENTER);
            what.setMaxLines(2);
            what.setEllipsize(TextUtils.TruncateAt.END);
            what.setBackground(ui.round(0x99101319, 12));
            what.setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6));
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-2, -2);
            wlp.topMargin = ui.dp(12);
            words.addView(what, wlp);
        } else if (item.summary != null && !item.summary.isEmpty()) {
            TextView plot = ui.label(item.summary, 13, Ui.TEXT_DIM, null);
            plot.setGravity(Gravity.CENTER);
            plot.setMaxLines(land ? 6 : 4);
            plot.setEllipsize(TextUtils.TruncateAt.END);
            plot.setShadowLayer(ui.dp(4), 0, ui.dp(1), 0xCC000000);
            plot.setPadding(0, ui.dp(10), 0, 0);
            words.addView(plot);
            words.addView(a.moreOf(plot, item.title), a.moreSpacing());
        }
        return words;
    }

    /**
     * A tile for every add-on that was asked, and one for all of them together. Each
     * shows the add-on's own picture, dots while it is thinking, then how many it found.
     * Pressing one narrows the list to it.
     */
    private void fillTiles() {
        if (tiles == null) return;
        View f = a.focused();
        Object held = f != null && f.getParent() == tiles ? f.getTag() : null;
        tiles.removeAllViews();
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, String> logos = new java.util.HashMap<>();
        for (Addons.Addon one : asked) { counts.put(one.name, 0); logos.put(one.name, one.logo); }
        int total = 0;
        if (streams != null) for (Addons.Stream s : streams) { counts.put(s.addon, counts.getOrDefault(s.addon, 0) + 1); total++; }
        boolean thinking = streams == null || stillAsking;
        tiles.addView(tile(null, a.getString(R.string.sources_all_tile), null, total, thinking && total == 0, onlyAddon == null));
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            boolean waiting = pending == null ? streams == null : pending.contains(e.getKey());
            tiles.addView(tile(e.getKey(), e.getKey(), logos.get(e.getKey()), e.getValue(), waiting && e.getValue() == 0, e.getKey().equals(onlyAddon)));
        }
        if (held != null && a.usingRemote()) { View same = tiles.findViewWithTag(held); if (same != null) same.requestFocus(); }
    }

    private View tile(final String addon, String label, String logo, int count, boolean waiting, boolean chosen) {
        LinearLayout tile = new LinearLayout(a);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setPadding(ui.dp(8), ui.dp(6), ui.dp(12), ui.dp(6));
        tile.setTag("addon:" + (addon == null ? "*" : addon));
        boolean empty = !waiting && count == 0 && streams != null;
        android.graphics.drawable.StateListDrawable fill = new android.graphics.drawable.StateListDrawable();
        fill.addState(new int[]{android.R.attr.state_focused}, ui.round(0x4DFFFFFF, 22));
        fill.addState(new int[]{}, ui.round(chosen ? 0x40FFFFFF : 0x1AFFFFFF, 22));
        tile.setBackground(ui.ripple(fill));
        ui.focusRing(tile, 22);
        tile.addView(SourceArt.avatar(a, addon == null ? null : label, logo, 28));
        TextView name = ui.label(label, 13, chosen ? Ui.TEXT : Ui.TEXT_DIM, chosen ? Ui.BOLD : Ui.MEDIUM);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(ui.dp(10), 0, ui.dp(10), 0);
        tile.addView(name, new LinearLayout.LayoutParams(-2, -2));
        name.setMaxWidth(ui.dp(170));
        if (waiting) {
            tile.addView(new Loading.Dots(a, ui.dp(5), Ui.ACCENT), new LinearLayout.LayoutParams(ui.dp(30), ui.dp(16)));
        } else {
            TextView n = ui.label(empty ? a.getString(R.string.sources_addon_none) : String.valueOf(count), 12, empty ? Ui.MUTED : Ui.ON_ACCENT, Ui.BOLD);
            if (!empty) {
                n.setBackground(ui.round(Ui.ACCENT, 10));
                n.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2));
                n.setMinWidth(ui.dp(28));
                n.setGravity(Gravity.CENTER);
            }
            tile.addView(n);
        }
        // One that found nothing has nothing to narrow to.
        boolean live = !empty && (addon == null || count > 0);
        tile.setAlpha(empty ? 0.55f : 1f);
        tile.setFocusable(live);
        tile.setClickable(live);
        tile.setContentDescription(label + ", " + (waiting ? a.getString(R.string.sources_addon_asking) : empty ? a.getString(R.string.sources_addon_none) : String.valueOf(count)));
        if (live) tile.setOnClickListener(v -> {
            onlyAddon = addon;
            Object tag = v.getTag();
            build();
            if (a.usingRemote()) { View same = tiles.findViewWithTag(tag); if (same != null) same.requestFocus(); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = ui.dp(8);
        tile.setLayoutParams(lp);
        return tile;
    }

    /** Everything an add-on said about a source, in one string, for reading its quality from. */
    private static final java.util.regex.Pattern CAM = java.util.regex.Pattern.compile("(?i)\\b(cam|camrip|hdcam|ts|telesync|hdts|tc|telecine|scr|screener)\\b");
    private static final java.util.regex.Pattern HDR = java.util.regex.Pattern.compile("(?i)\\b(hdr10\\+?|hdr|hlg)\\b");
    private static final java.util.regex.Pattern DV = java.util.regex.Pattern.compile("(?i)\\b(dv|dovi|dolby ?vision)\\b");
    private static final java.util.regex.Pattern UHD = java.util.regex.Pattern.compile("(?i)\\b(2160p|4k|uhd)\\b");

    /** Takes out what the viewer chose to hide, then trims to their longest list. */
    static void filter(Prefs prefs, List<Addons.Stream> found) {
        for (java.util.Iterator<Addons.Stream> it = found.iterator(); it.hasNext(); ) {
            String d = describe(it.next());
            if ((prefs.hideCam() && CAM.matcher(d).find()) || (prefs.hideHdr() && HDR.matcher(d).find())
                    || (prefs.hideDv() && DV.matcher(d).find()) || (prefs.hide4k() && UHD.matcher(d).find())) it.remove();
        }
        int most = prefs.maxSources();
        if (most > 0 && found.size() > most) found.subList(most, found.size()).clear();
    }

    /** Moves sources whose name or description contains any of the viewer's words to the front, in their order. */
    static void matchFirst(String words, List<Addons.Stream> found) {
        if (words == null || words.trim().isEmpty()) return;
        List<String> wanted = new ArrayList<>();
        for (String w : words.toLowerCase(java.util.Locale.ROOT).split("[,;]")) if (!w.trim().isEmpty()) wanted.add(w.trim());
        List<Addons.Stream> yes = new ArrayList<>(), no = new ArrayList<>();
        for (Addons.Stream st : found) {
            String d = describe(st).toLowerCase(java.util.Locale.ROOT);
            boolean hit = false;
            for (String w : wanted) hit |= d.contains(w);
            (hit ? yes : no).add(st);
        }
        found.clear();
        found.addAll(yes);
        found.addAll(no);
    }

    private static String describe(Addons.Stream s) {
        return s.name + " " + s.title + " " + (s.filename == null ? "" : s.filename);
    }

    private View card(Addons.Stream s, boolean best) {
        SourceLabel facts = SourceLabel.of(s);
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(ui.dp(12), ui.dp(12), ui.dp(14), ui.dp(12));
        card.setBaselineAligned(false);
        // Full-width cards: a ring and a lighter fill on focus, no zoom (zooming a full row crops it).
        card.setFocusable(true);
        card.setClickable(true);
        android.graphics.drawable.GradientDrawable rest = ui.round(best ? 0x2EFFFFFF : 0x1FFFFFFF, 16);
        if (best) rest.setStroke(ui.dp(1.5f), Ui.ACCENT);
        android.graphics.drawable.StateListDrawable fill = new android.graphics.drawable.StateListDrawable();
        fill.addState(new int[]{android.R.attr.state_focused}, ui.round(0x4DFFFFFF, 16));
        fill.addState(new int[]{}, rest);
        card.setBackground(ui.ripple(fill));
        ui.focusRing(card, 16);

        // Left: the quality on a tile of its own colour. An add-on that doesn't state one gets a plain play tile.
        boolean caution = s.playable() && !VideoSupport.likelyToShow(describe(s));
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(ui.dp(a.land() ? 68 : 58), ui.dp(a.land() ? 68 : 58));
        qlp.rightMargin = ui.dp(14);
        card.addView(SourceArt.quality(a, facts.quality), qlp);

        LinearLayout text = new LinearLayout(a);
        text.setOrientation(LinearLayout.VERTICAL);
        if (best) {
            TextView tag = ui.label(a.getString(R.string.sources_best), 10, Ui.ON_ACCENT, Ui.BOLD);
            tag.setLetterSpacing(0.04f);
            tag.setBackground(ui.round(Ui.ACCENT, 8));
            tag.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
            tlp.bottomMargin = ui.dp(6);
            text.addView(tag, tlp);
        }
        TextView name = ui.label(facts.name.isEmpty() ? s.addon : facts.name, 14, Ui.TEXT, Ui.MEDIUM);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setLineSpacing(0, 1.15f);
        text.addView(name);

        // Only the exceptions are spelled out: a source that plays right here needs no label.
        String note = !s.playable() ? a.getString(s.infoHash != null ? R.string.sources_torrent : s.ytId != null ? R.string.sources_youtube : R.string.sources_web)
                : caution ? a.getString(R.string.sources_may_not_show)
                : s.infoHash != null ? a.getString(R.string.sources_torrent_here) : null;
        // The extras as badges, each in its own colour, and the size beside them.
        LinearLayout badges = new LinearLayout(a);
        badges.setGravity(Gravity.CENTER_VERTICAL);
        for (String extra : facts.extras) badges.addView(SourceArt.badge(a, extra, SourceArt.tint(extra)));
        if (facts.size > 0) badges.addView(SourceArt.badge(a, Addons.sizeLabel(facts.size), 0xFFB4B8C2));
        if (badges.getChildCount() > 0) {
            HorizontalScrollView across = new HorizontalScrollView(a); // a narrow phone can have more badges than width
            across.setHorizontalScrollBarEnabled(false);
            across.setFocusable(false);
            across.addView(badges);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
            alp.topMargin = ui.dp(7);
            text.addView(across, alp);
        }
        if (!facts.more.isEmpty()) {
            TextView more = ui.label(facts.more, 12, Ui.MUTED, null);
            more.setMaxLines(2);
            more.setEllipsize(TextUtils.TruncateAt.END);
            more.setPadding(0, ui.dp(6), 0, 0);
            text.addView(more);
        }

        // Where it comes from, with the add-on's own picture; its label is kept whole, on one line.
        List<String> from = new ArrayList<>();
        String label = s.name.replaceAll("\\s+", " ").trim();
        from.add(label.isEmpty() ? s.addon : label.toLowerCase(java.util.Locale.ROOT).contains(s.addon.toLowerCase(java.util.Locale.ROOT)) ? label : s.addon + " · " + label);
        LinearLayout origin = new LinearLayout(a);
        origin.setGravity(Gravity.CENTER_VERTICAL);
        origin.setPadding(0, ui.dp(7), 0, 0);
        String logo = null;
        for (Addons.Addon one : asked) if (one.name.equals(s.addon)) logo = one.logo;
        origin.addView(SourceArt.avatar(a, s.addon, logo, 18));
        TextView meta = ui.label(TextUtils.join("  ·  ", from), 12, Ui.MUTED, Ui.MEDIUM);
        meta.setMaxLines(1);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        meta.setPadding(ui.dp(7), 0, 0, 0);
        origin.addView(meta, new LinearLayout.LayoutParams(0, -2, 1));
        text.addView(origin);
        if (facts.size > 0) from.add(Addons.sizeLabel(facts.size));

        if (note != null) {
            TextView warn = ui.label(note, 12, caution ? 0xFFFFB547 : Ui.TEXT_DIM, Ui.MEDIUM);
            warn.setPadding(0, ui.dp(5), 0, 0);
            text.addView(warn);
        }
        card.addView(text, new LinearLayout.LayoutParams(0, -2, 1));

        // Right: what pressing it does. A play button, or an arrow out for one that opens somewhere else.
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40));
        glp.leftMargin = ui.dp(12);
        card.addView(SourceArt.go(a, s.playable(), best), glp);

        card.setContentDescription(TextUtils.join(", ", nonEmpty(best ? a.getString(R.string.sources_best) : "", facts.quality,
                TextUtils.join(", ", facts.extras), facts.name, TextUtils.join(", ", from), note == null ? "" : note)));

        card.setOnClickListener(v -> choose(s));
        card.setOnLongClickListener(v -> { if (s.playable()) a.sourceMenu(s.url, item.title, item.poster(342)); return true; });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = ui.dp(8);
        card.setLayoutParams(lp);
        if (firstFocus == null) firstFocus = card;
        return card;
    }

    private static List<String> nonEmpty(String... parts) {
        List<String> out = new ArrayList<>();
        for (String p : parts) if (p != null && !p.isEmpty()) out.add(p);
        return out;
    }

    private void choose(Addons.Stream s) {
        if (s.playable()) {
            // Chosen by hand: that one plays. The rest still go along, in the usual order, so a dead
            // link moves on to the next instead of dropping the viewer back on this page.
            List<Addons.Stream> rest = inOrder(streams);
            rest.remove(s);
            play(s, rest.subList(0, Math.min(rest.size(), SPARES)));
            return;
        }
        if (s.infoHash != null) {
            // Only reached where the engine can't run: Stremio has one of its own.
            a.openWith(Prefs.PLAY_STREMIO, item, episodeId);
        } else if (s.ytId != null) {
            a.openUrl("https://www.youtube.com/watch?v=" + s.ytId, null);
        } else if (s.externalUrl != null) {
            a.openUrl(s.externalUrl, null);
        }
    }

    /** Where in the line the source played last time for this title sits, or -1 when it isn't offered now (or reuse is off). */
    private int sameAsLastTime(List<Addons.Stream> line) {
        String kept = a.prefs.lastSource(episodeId != null ? episodeId : item.id);
        if (kept == null) return -1;
        for (int i = 0; i < line.size(); i++) if (kept.equals(sourceKey(line.get(i)))) return i;
        return -1;
    }

    /** The same release from the same add-on, whatever its link looks like today (download-service links change). */
    static String sourceKey(Addons.Stream s) {
        return s.addon + "\n" + (s.name == null ? "" : s.name.trim()) + "\n" + (s.title == null ? "" : s.title.trim());
    }

    private void play(Addons.Stream s, List<Addons.Stream> spares) {
        a.prefs.keepLastSource(episodeId != null ? episodeId : item.id, sourceKey(s));
        // Tuned in from a channel: join where the channel is. Otherwise pick up where the viewer left off.
        // Asked to start at a saved scene: there, whatever was watched before.
        long live = a.liveOffset(item.id, episodeId), scene = a.sceneStart(item.id, episodeId);
        a.startPlayer(item, episodeId, episodeLabel, s.url, s.headers, s.addon,
                scene > 0 ? scene : live > 0 ? live : Progress.of(a).resumeAt(item.id, episodeId), nextEpisodeId, nextLabel, spares);
    }

    private TextView note(String text) {
        TextView t = ui.label(text, 14, Ui.MUTED, null);
        t.setLineSpacing(0, 1.25f);
        t.setPadding(0, ui.dp(16), 0, ui.dp(10));
        return t;
    }
}
