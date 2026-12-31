package com.zgenmedia.tvhome;

import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONException;
import java.io.IOException;
import java.text.DateFormat;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The page for one movie or show: artwork, what it is, where to watch it and,
 * for shows, every season and episode.
 *
 * It opens instantly with what the row card already knew (title, year,
 * summary, artwork) and fills in runtime, cast and episodes when the catalog
 * answers. Phone TV never plays anything itself; every button hands the title
 * to an app the user has installed.
 */
final class DetailsScreen implements Overlay {
    private final HomeActivity a;
    private final Ui ui;
    private final MediaItem item;

    /** True when this page is the page for {@code m}. */
    boolean shows(MediaItem m) { return m != null && m.source == item.source && String.valueOf(m.id).equals(item.id); }
    private final FrameLayout root;

    private CatalogRepository.Details details; // null until fetched (always null for Plex items)
    private String loadError;
    private boolean loading;
    private int season = Integer.MIN_VALUE;

    private ScrollView scroll;
    private LinearLayout extras, episodeRow;
    private TextView metaLine, summary, credits, saveButton, watchedButton;
    private List<Library.Person> knownCast; // the cast as Wikidata lists it; null until fetched
    private ImageView artView;
    private int artRequest;
    private TitleExtras more;               // ratings, More like this, series, comments; null until fetched
    private View castHeading;
    private LinearLayout castShelf;
    private View primaryAction;
    private LinearLayout actionRow;
    /** The viewer's streaming apps that carry this title; empty until looked up, and when none do. */
    private List<Services.Match> services = new ArrayList<>();
    private final List<TextView> seasonChips = new ArrayList<>();
    // Episode thumbnails load as their cards scroll near; kept here rather than in the
    // home screen's lazy queue, which is cleared whenever the launcher rebuilds itself.
    private final List<View> pendingCards = new ArrayList<>();
    private final List<Runnable> pendingLoads = new ArrayList<>();

    DetailsScreen(HomeActivity activity, MediaItem item) {
        this.a = activity;
        this.ui = activity.ui;
        this.item = item;
        root = new FrameLayout(activity);
        root.setClickable(true);
        if (item.source == MediaItem.Source.CATALOG) {
            details = a.catalog.cachedDetails(item);
            unify();
            if (details == null) fetch();
            knownCast = a.people.cachedCast(item.id);
            if (knownCast == null || a.people.castStale(item.id)) fetchCast();
            fetchMore();
            findServices();
        }
        build();
    }

    @Override public View view() { return root; }
    @Override public View firstFocus() { return primaryAction; }
    @Override public boolean onBack() { return false; }

    @Override
    public void rebuild() {
        build();
        if (a.usingRemote() && root.getVisibility() == View.VISIBLE && primaryAction != null) primaryAction.requestFocus();
    }

    @Override
    public boolean move(View focused, int direction) {
        View next = HomeActivity.nextFocus(root, focused, direction);
        if (next != null && next != focused) next.requestFocus();
        return true;
    }

    private void fetch() {
        loading = true;
        loadError = null;
        new Thread(() -> {
            CatalogRepository.Details d = null;
            String error = null;
            try { d = a.catalog.details(item); }
            catch (IOException | JSONException e) { error = CatalogRepository.describe(e); }
            final CatalogRepository.Details got = d;
            final String err = error;
            a.main.post(() -> {
                loading = false;
                details = got;
                loadError = err;
                String before = item.backdropRef;
                unify();
                if (artView != null && item.backdropRef != null && !item.backdropRef.equals(before)) a.images.load(artView, item.backdrop(artRequest), artRequest, false, null);
                if (extras != null) { fillHeader(); fillExtras(); }
            });
        }, "phonetv-details").start();
    }

    /**
     * The catalog's own words and pictures for the title, whichever row it was opened from,
     * so a film found by search and the same film from a streaming row show the same page.
     */
    private void unify() {
        if (details == null) return;
        if (!details.backdropRef.isEmpty()) item.backdropRef = details.backdropRef;
        if (!details.logoRef.isEmpty()) item.logoRef = details.logoRef;
        if (!details.summary.isEmpty()) item.summary = details.summary;
    }

    private void fetchMore() {
        new Thread(() -> {
            TitleExtras found = TitleExtras.load(a, a.prefs, item);
            a.main.post(() -> {
                more = found;
                // TMDB's artwork, when that part is on, takes the place of the catalog's.
                if (!found.tmdbBackdrop.isEmpty() && artView != null) a.images.load(artView, found.tmdbBackdrop, artRequest, false, null);
                fillHeader();
                // The extra rows go under the cast; the remote stays wherever it was.
                if (details != null) addMore();
                if (details != null && episodeRow != null) { int s = season; season = Integer.MIN_VALUE; showSeason(s); }
            });
        }, "phonetv-extras").start();
    }

    /** Photos and parts for the cast. The names alone come with the details, so this only ever adds. */
    private void fetchCast() {
        new Thread(() -> {
            List<Library.Person> found;
            try { found = a.people.cast(item.id, item.isShow()); }
            catch (IOException | JSONException e) { return; } // the cast stays as plain names
            a.main.post(() -> { knownCast = found; fillCast(); });
        }, "phonetv-cast").start();
    }

    // ======================================================================= build

    private void build() {
        root.removeAllViews();
        root.setBackgroundColor(Ui.BG);
        seasonChips.clear();
        DisplayMetrics dm = a.metrics();
        boolean land = a.land();
        int screenW = dm.widthPixels, screenH = dm.heightPixels;

        // Artwork keeps its top edge. Landscape: it fills the right of the screen and melts
        // into the page on the left, where the details sit. Portrait: a band across the top.
        // Clear: the picture is shown whole and undimmed, and only the corner the words sit in is shaded.
        boolean clear = a.prefs.clearTitleArt();
        int artW = land ? (clear ? screenW : (int) (screenW * 0.78f)) : screenW;
        int artH = land ? screenH : Math.max(ui.dp(300), (int) (screenW * 0.86f));
        ImageView art = new Ui.TopCropImageView(a, land && !clear ? 1f : 0.5f);
        artView = art;
        root.addView(art, new FrameLayout.LayoutParams(artW, artH, Gravity.TOP | Gravity.END));
        int request = land ? artW : screenW * 7 / 4; // portrait crops 16:9 into a tall frame
        artRequest = request;
        String backdrop = item.backdrop(request);
        if (backdrop != null) a.images.load(art, backdrop, request, false, null);
        if (land && clear) {
            View shade = new View(a);
            shade.setBackground(Ui.corner(Ui.BG, new float[]{0f, 0.42f, 0.76f, 1f}, new float[]{0.84f, 0.66f, 0.28f, 0f}));
            root.addView(shade, new FrameLayout.LayoutParams((int) (screenW * 0.70f), -1, Gravity.START));
        } else if (land) {
            View side = new View(a);
            side.setBackground(Ui.fade(true, Ui.BG, new float[]{0f, 0.25f, 0.55f, 0.80f, 1f}, new float[]{1f, 0.90f, 0.62f, 0.22f, 0f}));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams((int) (artW * 0.62f), -1, Gravity.START);
            lp.leftMargin = screenW - artW;
            root.addView(side, lp);
        }
        View floor = new View(a);
        floor.setBackground(land && clear
                // Only the foot of the picture melts into the page, where the rows begin.
                ? Ui.fade(false, Ui.BG, new float[]{0f, 0.74f, 0.90f, 1f}, new float[]{0f, 0f, 0.72f, 1f})
                : land
                ? Ui.fade(false, Ui.BG, new float[]{0f, 0.45f, 0.78f, 1f}, new float[]{0f, 0.15f, 0.70f, 1f})
                : Ui.fade(false, Ui.BG, new float[]{0f, 0.35f, 0.62f, 0.85f, 1f}, new float[]{0.25f, 0f, 0.55f, 0.95f, 1f}));
        root.addView(floor, new FrameLayout.LayoutParams(-1, artH, Gravity.TOP));

        scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.setFillViewport(true);
        LinearLayout column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column, new FrameLayout.LayoutParams(-1, -2));
        if (land && clear) {
            // The picture is clear while the header is on screen. Scrolled down to the rows, it
            // dims behind them, so names and captions don't sit on a bright face.
            final View dim = new View(a);
            dim.setBackgroundColor(Ui.BG);
            dim.setAlpha(0f);
            root.addView(dim, root.indexOfChild(floor) + 1, new FrameLayout.LayoutParams(-1, -1));
            final float over = screenH * 0.5f;
            scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> dim.setAlpha(Math.min(0.84f, 0.84f * y / over)));
        }
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        // Header: sits at the bottom-left of the first screen, like the banner on the home screen.
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setGravity(Gravity.BOTTOM | Gravity.START);
        head.setPadding(a.gutter(), land ? a.insetTop + ui.dp(60) : (int) (artH * 0.56f), land ? 0 : a.insetRight + ui.dp(20), ui.dp(land ? 20 : 16));
        if (land) head.setMinimumHeight((int) (screenH * 0.82f));
        column.addView(head, new LinearLayout.LayoutParams(land ? (int) (screenW * 0.56f) : -1, -2));
        // Anything focused inside the header keeps the page at the top.
        head.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> scroll.setTag(R.id.top_zone, b));

        TextView title = ui.label(item.title, land ? 30 : 26, Ui.TEXT, Ui.BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        Ui.LogoView logo = new Ui.LogoView(a);
        logo.setVisibility(View.GONE);
        if (clear) {
            logo.halo(ui.dp(9));
            // Room for the dark to spread past the logo's own edges without being cut off.
            head.setClipChildren(false);
            head.setClipToPadding(false);
        }
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams((int) (screenW * (land ? 0.30f : 0.62f)), ui.dp(land ? 78 : 72));
        logoLp.bottomMargin = ui.dp(10);
        head.addView(logo, logoLp);
        head.addView(title);
        a.images.load(logo, item.logo(), screenW / 2, true, () -> { logo.setVisibility(View.VISIBLE); title.setVisibility(View.GONE); });

        metaLine = ui.label("", 13, 0xFFDADCE0, Ui.MEDIUM);
        metaLine.setPadding(0, ui.dp(6), 0, ui.dp(8));
        head.addView(metaLine);

        summary = ui.label("", land ? 15 : 14, Ui.TEXT_DIM, null);
        summary.setLineSpacing(0, 1.18f);
        // All of it wherever it fits. On its side the page must keep Play in sight, so there it
        // gets the lines left over by everything else in the header; past that, More opens the rest.
        summary.setMaxLines(land ? Math.max(4, (screenH - a.insetTop - ui.dp(330)) / Math.max(1, summary.getLineHeight())) : 14);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(summary);
        head.addView(a.moreOf(summary, item.title), a.moreSpacing());

        credits = ui.label("", 12, Ui.MUTED, null);
        credits.setLineSpacing(0, 1.2f);
        credits.setMaxLines(3);
        credits.setEllipsize(TextUtils.TruncateAt.END);
        credits.setPadding(0, ui.dp(8), 0, 0);
        head.addView(credits);

        if (clear) {
            // The words carry their own shadow now that the picture behind them is brighter.
            for (TextView words : new TextView[]{title, metaLine, summary, credits}) words.setShadowLayer(ui.dp(5), 0, ui.dp(1), 0xE6000000);
            summary.setTextColor(0xFFE8EAED);
            credits.setTextColor(0xFFC4C7CC);
        }

        head.addView(buildActions());

        // A second, quieter line: the Library and Watched switches.
        saveButton = watchedButton = null;
        {
            LinearLayout second = new LinearLayout(a);
            second.setGravity(Gravity.CENTER_VERTICAL);
            saveButton = shelfButton(second, () -> {
                if (a.library.has(item)) a.library.remove(item); else a.library.add(item);
                a.libraryChanged(true);
            });
            watchedButton = shelfButton(second, () -> {
                if (a.library.isWatched(item)) a.library.forget(item);
                else {
                    a.library.watched(item, "", a.getString(R.string.library_marked));
                    TraktSend.watched(a, item.id, item.isShow() ? "series" : "movie", null); // a film marked by hand; a whole show is never sent
                }
                a.libraryChanged(false);
            });
            labelShelfButtons();
            HorizontalScrollView secondStrip = new HorizontalScrollView(a);
            secondStrip.setHorizontalScrollBarEnabled(false);
            secondStrip.setClipToPadding(false);
            secondStrip.setPadding(0, ui.dp(10), a.insetRight + ui.dp(8), ui.dp(2));
            secondStrip.addView(second);
            head.addView(secondStrip);
        }

        extras = new LinearLayout(a);
        extras.setOrientation(LinearLayout.VERTICAL);
        extras.setPadding(0, 0, 0, a.insetBottom + ui.dp(28));
        column.addView(extras);

        // An on-screen way out for touch and mouse; remotes use Back.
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

        fillHeader();
        fillExtras();
    }

    private View buildActions() {
        actionRow = new LinearLayout(a);
        actionRow.setGravity(Gravity.CENTER_VERTICAL);
        fillActions();
        HorizontalScrollView strip = new HorizontalScrollView(a);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setClipToPadding(false);
        strip.setPadding(0, ui.dp(16), a.insetRight + ui.dp(8), ui.dp(4));
        strip.addView(actionRow);
        return strip;
    }

    /**
     * One button per way of watching that this device actually has. A streaming app that
     * carries the title comes first; then the viewer's chosen app; then the others that are
     * installed. An app that isn't here isn't mentioned.
     */
    private void fillActions() {
        LinearLayout row = actionRow;
        boolean hadFocus = row.hasFocus();
        row.removeAllViews();
        primaryAction = null;
        if (item.source == MediaItem.Source.PLEX) {
            addAction(row, a.getString(item.progressPercent > 0 ? R.string.details_resume_plex : R.string.details_play_plex), true, true, () -> a.openPlexItem(item));
        } else {
            if (!services.isEmpty()) {
                for (Services.Match match : services) {
                    boolean first = row.getChildCount() == 0;
                    addAction(row, first ? a.getString(R.string.details_watch_on, match.service.name) : match.service.name, first, true, () -> a.openService(match, item));
                }
            }
            // A show's button plays an episode, and says which: the one being watched, or the first.
            final CatalogRepository.Episode episode = upNext();
            for (String player : orderedPlayers()) {
                boolean first = row.getChildCount() == 0;
                String name = HomeActivity.playerName(player);
                String label = !first ? name : episode == null ? a.getString(R.string.details_watch_on, name)
                        : a.getString(R.string.details_watch_episode, Library.episodeLabel(episode.season, episode.number), name);
                addAction(row, label, first, true, () -> a.openWith(player, item, episode == null ? null : episode.id));
            }
            addAction(row, a.getString(R.string.details_trailer), false, true, () -> a.openTrailer(item, details != null && details.trailerId != null && !details.trailerId.isEmpty() ? details.trailerId
                    : more != null && !more.tmdbTrailer.isEmpty() ? more.tmdbTrailer : null));
            if (item.id != null && item.id.startsWith("tt")) addAction(row, a.getString(R.string.share), false, true, () -> a.share(Share.link(item), item.title, item.backdrop(1280)));
        }
        if (hadFocus && primaryAction != null) primaryAction.requestFocus();
    }

    /** Asks, off the main thread, which of the viewer's streaming apps has this title; the buttons follow. */
    private void findServices() {
        if (item.source == MediaItem.Source.PLEX) return;
        // A title opened from an "On Netflix" row always offers Netflix, whatever the lookups say.
        services = Services.withNoted(new ArrayList<>(), item, a::hasApp);
        if (!a.prefs.servicesFirst()) return;
        List<Services.Match> before = Services.remembered(item);
        if (before != null) { services = Services.withNoted(before, item, a::hasApp); return; }
        if (Services.onDevice(a::hasApp).isEmpty()) return; // no streaming app here: nothing to ask
        new Thread(() -> {
            final List<Services.Match> found = Services.withNoted(Services.find(a.prefs, item, a::hasApp), item, a::hasApp);
            a.main.post(() -> {
                services = found;
                if (actionRow != null && !found.isEmpty()) fillActions();
            });
        }, "phonetv-services").start();
    }

    private void addAction(LinearLayout row, String label, boolean primary, boolean installed, Runnable action) {
        TextView b = primary ? ui.primary(label) : ui.pill(label, 0x33FFFFFF, installed ? Ui.TEXT : Ui.MUTED);
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = ui.dp(8);
        row.addView(b, lp);
        if (primaryAction == null) primaryAction = b;
    }

    /** A switch on the second line. Its label is set by {@link #labelShelfButtons}. */
    private TextView shelfButton(LinearLayout row, Runnable flip) {
        TextView b = ui.pill("", 0x33FFFFFF, Ui.TEXT);
        b.setPadding(ui.dp(14), ui.dp(6), ui.dp(14), ui.dp(6));
        b.setOnClickListener(v -> { flip.run(); labelShelfButtons(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = ui.dp(8);
        row.addView(b, lp);
        return b;
    }

    /** The Library and Watched switches say what they are now; pressing again undoes it. */
    private void labelShelfButtons() {
        if (saveButton == null) return;
        saveButton.setText(a.getString(a.library.has(item) ? R.string.details_in_library : R.string.details_add_library));
        watchedButton.setText(a.getString(a.library.isWatched(item) ? R.string.details_watched : R.string.details_mark_watched));
    }

    /** The ways of watching that are on this device: the chosen one first, then the rest. */
    private List<String> orderedPlayers() {
        List<String> out = new ArrayList<>();
        String chosen = a.prefs.playWith();
        for (String p : HomeActivity.PLAYERS) if (p.equals(chosen) && a.playerPackage(p) != null) out.add(p);
        for (String p : HomeActivity.PLAYERS) if (!out.contains(p) && a.playerPackage(p) != null) out.add(p);
        return out;
    }

    // ===================================================================== content

    private void fillHeader() {
        List<String> parts = new ArrayList<>();
        if (!item.subtitle.isEmpty()) parts.add(item.subtitle);
        else parts.add(a.getString("episode".equals(item.type) ? R.string.meta_episode : item.isShow() ? R.string.meta_show : R.string.meta_movie));
        if (!item.year.isEmpty()) parts.add(item.year);
        String runtime = details == null ? "" : runtime(details.runtime);
        if (!runtime.isEmpty()) parts.add(runtime);
        if (more != null && !more.ratings.isEmpty()) {
            // MDBList: the viewer's sources, in their order (Settings › Sources › MDBList).
            for (String src : MdbList.shown(a.prefs)) {
                String v = more.ratings.get(src);
                if (v != null) parts.add(MdbList.shortLabel(src) + " " + v);
            }
        } else {
            String rating = details != null && !details.rating.isEmpty() ? details.rating : item.rating;
            if (!rating.isEmpty()) parts.add("IMDb " + rating);
            if (more != null && !more.tmdbRating.isEmpty()) parts.add("TMDB " + more.tmdbRating);
            if (more != null && !more.traktRating.isEmpty()) parts.add("Trakt " + more.traktRating);
        }
        String genres = details != null && !details.genres.isEmpty()
                ? TextUtils.join(", ", details.genres.subList(0, Math.min(3, details.genres.size()))) : item.genres;
        if (!genres.isEmpty()) parts.add(genres);
        if (item.source == MediaItem.Source.PLEX) parts.add("Plex");
        metaLine.setText(TextUtils.join("  ·  ", parts));

        String text = details != null && details.summary.length() > item.summary.length() ? details.summary : item.summary;
        if (more != null && !more.tmdbSummary.isEmpty()) text = more.tmdbSummary; // in the language chosen for TMDB
        summary.setText(text);
        summary.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);

        boolean directed = details != null && !details.directors.isEmpty();
        credits.setText(directed ? a.getString(R.string.details_director, TextUtils.join(", ", details.directors)) : "");
        credits.setVisibility(directed ? View.VISIBLE : View.GONE);
    }

    /** Everything below the header: a status line while loading, seasons and episodes for shows, then the cast. */
    private void fillExtras() {
        extras.removeAllViews();
        seasonChips.clear();
        episodeRow = null;
        castShelf = null;
        if (details == null) {
            if (loading) extras.addView(Loading.line(a, a.getString(R.string.details_loading)));
            else if (loadError != null) {
                extras.addView(note(a.getString(R.string.details_failed, loadError)));
                TextView retry = ui.pill(a.getString(R.string.retry), 0x26FFFFFF, Ui.TEXT);
                retry.setOnClickListener(v -> { fetch(); fillExtras(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.leftMargin = a.gutter();
                extras.addView(retry, lp);
            }
            return;
        }
        if (details.episodes.isEmpty()) { addScenes(); addCast(); addMore(); return; }

        List<Integer> seasons = details.seasons();
        // Opens on the season being watched, not always the first.
        CatalogRepository.Episode at = upNext();
        if (!seasons.contains(season)) season = at != null && seasons.contains(at.season) ? at.season : seasons.get(0);
        // A new episode on the way: say which, and when.
        CatalogRepository.Episode coming = HomeActivity.upcoming(details, System.currentTimeMillis());
        if (coming != null) {
            TextView soon = ui.label(a.getString(R.string.details_next_airs, Library.episodeLabel(coming.season, coming.number), day(coming.released)), 13, Ui.ACCENT, Ui.MEDIUM);
            soon.setPadding(a.gutter(), ui.dp(10), ui.dp(20), 0);
            extras.addView(soon);
        }
        TextView heading = ui.label(a.getString(R.string.details_episodes), 15, Ui.TEXT, Ui.MEDIUM);
        LinearLayout named = new LinearLayout(a);
        named.setGravity(Gravity.CENTER_VERTICAL);
        named.setPadding(a.gutter(), ui.dp(10), ui.dp(20), 0);
        named.addView(heading);
        seasonTick = a.chip("", false);
        seasonTick.setOnClickListener(v -> tickSeason(season));
        LinearLayout.LayoutParams stl = new LinearLayout.LayoutParams(-2, -2);
        stl.leftMargin = ui.dp(14);
        named.addView(seasonTick, stl);
        extras.addView(named);

        LinearLayout chips = strip(ui.dp(8), ui.dp(2));
        for (int number : seasons) {
            TextView chip = ui.label(number == 0 ? a.getString(R.string.details_specials) : a.getString(R.string.details_season, number), 13, Ui.TEXT, Ui.MEDIUM);
            chip.setPadding(ui.dp(14), ui.dp(7), ui.dp(14), ui.dp(7));
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setTag(number);
            ui.chipStyle(chip, false);
            View.OnFocusChangeListener base = chip.getOnFocusChangeListener();
            // Moving along the seasons with a remote switches season straight away.
            chip.setOnFocusChangeListener((v, has) -> { if (base != null) base.onFocusChange(v, has); if (has) showSeason(number); });
            chip.setOnClickListener(v -> showSeason(number));
            chip.setOnLongClickListener(v -> { tickSeason(number); return true; });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = ui.dp(6);
            chips.addView(chip, lp);
            seasonChips.add(chip);
        }
        episodeRow = strip(ui.dp(10), ui.dp(12));
        ((HorizontalScrollView) episodeRow.getParent()).setOnScrollChangeListener((v, x, y, ox, oy) -> flushThumbnails());
        int shown = season;
        season = Integer.MIN_VALUE; // force the first fill
        showSeason(shown);
        fillActions(); // the main button can now name the episode it plays
        addScenes();
        addCast();
        addMore();
    }

    // ------------------------------------------------------------ favorite scenes

    private LinearLayout scenesBox;

    private void addScenes() {
        scenesBox = new LinearLayout(a);
        scenesBox.setOrientation(LinearLayout.VERTICAL);
        scenesBox.setClipChildren(false);
        extras.addView(scenesBox);
        fillScenes();
    }

    /** Called when the player closes: a scene may have been saved while it played. */
    void refreshScenes() { if (scenesBox != null) fillScenes(); }

    /**
     * The viewer's saved scenes from this title, in watching order, with their top 10 when
     * there is one. Nothing at all when there are none: the player is where scenes are saved.
     */
    private void fillScenes() {
        scenesBox.removeAllViews();
        final Scenes store = Scenes.of(a);
        final List<Scenes.Scene> saved = store.forTitle(item.id);
        lookForOthers();
        if (saved.isEmpty()) {
            // None of the viewer's own, but other people have posted theirs: a way to see them.
            if (others != null && !others.isEmpty()) {
                LinearLayout head = sceneHead(a.getString(R.string.scenes_others_heading));
                headPill(head, othersLabel(), this::showOthers);
                scenesBox.addView(head);
            }
            return;
        }
        final List<Scenes.Scene> top = store.top(item.id);

        LinearLayout head = sceneHead(a.getString(R.string.scenes_heading, saved.size()));
        if (top.size() == Scenes.TOP) {
            headPill(head, a.getString(R.string.scenes_top_open), this::showTop);
            headPill(head, a.getString(R.string.scenes_top_share_long), () -> TopTen.share(a, item.id, item));
        } else if (saved.size() >= Scenes.TOP) {
            headPill(head, a.getString(R.string.scenes_top_make), () -> pickTop(new ArrayList<>()));
        } else {
            TextView more = ui.label(a.getString(R.string.scenes_top_needs, Scenes.TOP - saved.size()), 12, Ui.MUTED, null);
            more.setPadding(ui.dp(12), 0, 0, 0);
            head.addView(more);
        }
        if (others != null && !others.isEmpty()) headPill(head, othersLabel(), this::showOthers);
        scenesBox.addView(head);

        HorizontalScrollView shelf = new HorizontalScrollView(a);
        shelf.setHorizontalScrollBarEnabled(false);
        shelf.setClipToPadding(false);
        shelf.setClipChildren(false);
        shelf.setPadding(a.gutter(), ui.dp(10), a.insetRight + ui.dp(12), ui.dp(12));
        LinearLayout row = new LinearLayout(a);
        row.setClipChildren(false);
        shelf.addView(row);
        scenesBox.addView(shelf);
        int w = ui.dp(a.land() ? 220 : 188), h = w * 9 / 16;
        for (final Scenes.Scene s : saved) {
            LinearLayout cell = new LinearLayout(a);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setClipChildren(false);
            FrameLayout card = new FrameLayout(a);
            card.setBackground(ui.round(Ui.SURFACE, ui.cardRadius));
            card.setClipToOutline(true);
            ui.focusable(card);
            ImageView picture = new Art(a);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(picture, new FrameLayout.LayoutParams(-1, -1));
            showFrame(picture, store, s, w);
            TextView time = ui.label(Scenes.clock(s.atMs), 11, Ui.TEXT, Ui.BOLD);
            time.setPadding(ui.dp(7), ui.dp(2), ui.dp(7), ui.dp(2));
            time.setBackground(ui.round(0xB3000000, 6));
            FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
            tlp.setMargins(ui.dp(8), 0, 0, ui.dp(8));
            card.addView(time, tlp);
            int rank = store.rank(s);
            if (rank > 0) {
                TextView place = ui.label("#" + rank, 12, Ui.ON_ACCENT, Ui.BOLD);
                place.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2));
                place.setBackground(ui.round(Ui.ACCENT, 6));
                FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
                plp.setMargins(0, ui.dp(8), ui.dp(8), 0);
                card.addView(place, plp);
            }
            card.setOnClickListener(v -> a.playScene(item, s.episodeId, s.atMs));
            card.setOnLongClickListener(v -> { sceneOptions(s); return true; });
            card.setContentDescription(s.label(a) + (s.episodeLabel.isEmpty() ? "" : ", " + s.episodeLabel));
            cell.addView(card, new LinearLayout.LayoutParams(w, h));
            TextView name = ui.label(s.label(a), 13, Ui.TEXT, Ui.MEDIUM);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(ui.dp(2), ui.dp(10), ui.dp(2), 0);
            cell.addView(name, new LinearLayout.LayoutParams(w, -2));
            if (!s.episodeLabel.isEmpty()) {
                TextView which = ui.label(s.episodeLabel, 11, Ui.MUTED, null);
                which.setPadding(ui.dp(2), ui.dp(2), ui.dp(2), 0);
                cell.addView(which, new LinearLayout.LayoutParams(w, -2));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = ui.dp(12);
            row.addView(cell, lp);
        }
    }

    private LinearLayout sceneHead(String title) {
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(a.gutter(), ui.dp(12), ui.dp(20), 0);
        head.addView(ui.label(title, 15, Ui.TEXT, Ui.MEDIUM));
        return head;
    }

    private void headPill(LinearLayout head, String text, Runnable run) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = ui.dp(head.getChildCount() == 1 ? 14 : 8);
        head.addView(pill(text, run), lp);
    }

    // ------------------------------------------------------------ other people's top 10s

    /** Other people's posted lists for this title, once looked up; null until then. */
    private List<TopLists.Posted> others;
    private boolean lookedForOthers;

    /** Asks the site once per page, in the background, and adds the way in when there are some. */
    private void lookForOthers() {
        if (lookedForOthers || !item.id.matches("tt\\d{5,10}") || !TopLists.fromOthers(a)) return;
        lookedForOthers = true;
        final String id = item.id;
        Thread t = new Thread(() -> {
            List<TopLists.Posted> found;
            try { found = TopLists.forTitle(a, id); } catch (java.io.IOException offline) { found = null; }
            final List<TopLists.Posted> got = found;
            a.main.post(() -> {
                if (got == null || got.isEmpty() || scenesBox == null || a.isFinishing()) return;
                others = got;
                fillScenes();
            });
        }, "phonetv-top10");
        t.setDaemon(true);
        t.start();
    }

    private String othersLabel() { return a.getString(R.string.scenes_others, others.size()); }

    private void showOthers() {
        TopTen.choose(a, a.getString(R.string.scenes_others_title, item.title), others, false, null);
    }

    private TextView pill(String text, Runnable run) {
        TextView p = ui.pill(text, 0x26FFFFFF, Ui.TEXT);
        p.setOnClickListener(v -> run.run());
        return p;
    }

    /** The frame kept with the scene, or the title's artwork when there is none. */
    private void showFrame(final ImageView into, Scenes store, Scenes.Scene s, int w) {
        final java.io.File kept = store.picture(s.id);
        String art = item.backdrop(w);
        if (!kept.exists()) {
            if (art != null) a.images.load(into, art, w, false, null);
            return;
        }
        new Thread(() -> {
            final android.graphics.Bitmap frame = android.graphics.BitmapFactory.decodeFile(kept.getPath());
            into.post(() -> {
                if (frame != null) into.setImageBitmap(frame);
                else if (art != null) a.images.load(into, art, w, false, null);
            });
        }, "phonetv-scene-frame").start();
    }

    /** Held on a scene: play it, name it, or let it go. */
    private void sceneOptions(final Scenes.Scene s) {
        a.showNotice(s.label(a), (s.episodeLabel.isEmpty() ? "" : s.episodeLabel + "  ·  ") + a.getString(R.string.scene_starts_at, Scenes.clock(s.atMs)),
                new String[]{a.getString(R.string.scene_play), a.getString(R.string.scene_rename), a.getString(R.string.scene_remove), a.getString(R.string.cancel)},
                new Runnable[]{() -> a.playScene(item, s.episodeId, s.atMs), () -> renameScene(s), () -> removeScene(s), null});
    }

    private void renameScene(final Scenes.Scene s) {
        final android.widget.EditText box = new android.widget.EditText(a);
        box.setSingleLine(true);
        box.setText(s.name);
        box.setSelection(box.getText().length());
        box.setHint(R.string.scene_name_hint);
        a.keyboardOnSelect(box);
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.scene_rename)
                .setView(a.dialogForm(box))
                .setPositiveButton(R.string.save, (d, w) -> { Scenes.of(a).rename(s.id, box.getText().toString()); fillScenes(); })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void removeScene(final Scenes.Scene s) {
        boolean inTop = Scenes.of(a).rank(s) > 0;
        a.showNotice(a.getString(R.string.scene_remove_title), a.getString(inTop ? R.string.scene_remove_body_top : R.string.scene_remove_body),
                new String[]{a.getString(R.string.scene_remove), a.getString(R.string.cancel)},
                new Runnable[]{() -> { Scenes.of(a).remove(s.id); fillScenes(); }, null});
    }

    /** Making the top 10: number one, then two, down to ten. */
    private void pickTop(final List<String> placed) { TopTen.pick(a, item.id, item, placed, this::fillScenes); }

    /** The top 10 as a list: play any of them, share it, or change it. */
    private void showTop() { TopTen.show(a, item.id, item, this::fillScenes); }


    private View moreSection;

    /**
     * Under the cast: the film series in order, More like this, and what people on Trakt said.
     * Each row only when there is something in it.
     */
    private void addMore() {
        if (more == null) return;
        if (moreSection != null && moreSection.getParent() == extras) extras.removeView(moreSection);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        moreSection = box;
        int w = (int) (ui.dp(a.land() ? 116 : 100) * Prefs.CARD_SCALES[a.prefs.cardSize()]);
        if (!more.companies.isEmpty()) {
            // Who showed it and who made it. OK opens everything else from them; a long press saves.
            box.addView(heading(a.getString(R.string.details_companies)));
            LinearLayout row = shelfIn(box);
            int cw = (int) (ui.dp(a.land() ? 150 : 132) * Prefs.CARD_SCALES[a.prefs.cardSize()]);
            for (Library.Company c : more.companies) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cw, -2);
                lp.rightMargin = ui.dp(12);
                row.addView(a.companyCell(c, null, cw), lp);
            }
        }
        if (!more.series.isEmpty()) {
            box.addView(heading(more.seriesName.isEmpty() ? a.getString(R.string.details_series) : more.seriesName));
            LinearLayout row = shelfIn(box);
            for (MediaItem m : more.series) {
                boolean here = m.id.equals(item.id);
                View cell = a.posterCell(m, null, here ? a.getString(R.string.details_this_one) : m.year, w, () -> { if (!here) a.showDetails(m); }, null);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, -2);
                lp.rightMargin = ui.dp(12);
                row.addView(cell, lp);
            }
        }
        if (!more.related.isEmpty()) {
            box.addView(heading(a.getString(R.string.details_more_like)));
            LinearLayout row = shelfIn(box);
            for (MediaItem m : more.related) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, -2);
                lp.rightMargin = ui.dp(12);
                row.addView(a.posterCell(m, null, m.year, w, () -> a.showDetails(m), null), lp);
            }
        }
        if (!more.comments.isEmpty()) {
            box.addView(heading(a.getString(R.string.details_comments)));
            LinearLayout row = shelfIn(box);
            int cw = ui.dp(a.land() ? 320 : 260);
            for (TitleExtras.Comment c : more.comments) {
                LinearLayout card = new LinearLayout(a);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
                ui.focusable(card);
                card.setBackground(ui.ripple(ui.round(0x1AFFFFFF, 14)));
                TextView who = ui.label(c.user + (c.likes > 0 ? "  ·  ♥ " + c.likes : ""), 12, Ui.ACCENT, Ui.BOLD);
                card.addView(who);
                final boolean[] shown = {!c.spoiler};
                TextView text = ui.label(c.spoiler ? a.getString(R.string.details_spoiler) : c.text, 13, Ui.TEXT, null);
                text.setMaxLines(5);
                text.setEllipsize(TextUtils.TruncateAt.END);
                text.setLineSpacing(0, 1.15f);
                text.setPadding(0, ui.dp(6), 0, 0);
                card.addView(text);
                card.setOnClickListener(v -> {
                    if (!shown[0]) { shown[0] = true; text.setText(c.text); return; }
                    a.showNotice(c.user, c.text, new String[]{a.getString(R.string.close)}, new Runnable[]{null});
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cw, ui.dp(150));
                lp.rightMargin = ui.dp(12);
                row.addView(card, lp);
            }
        }
        if (box.getChildCount() > 0) { extras.addView(box); box.post(a.images::flush); }
    }

    private TextView heading(String text) {
        TextView h = ui.label(text, 15, Ui.TEXT, Ui.MEDIUM);
        h.setPadding(a.gutter(), ui.dp(16), ui.dp(20), 0);
        return h;
    }

    private LinearLayout shelfIn(LinearLayout parent) {
        HorizontalScrollView shelf = new HorizontalScrollView(a);
        shelf.setHorizontalScrollBarEnabled(false);
        shelf.setClipToPadding(false);
        shelf.setClipChildren(false);
        shelf.setPadding(a.gutter(), ui.dp(10), a.insetRight + ui.dp(12), ui.dp(12));
        shelf.setOnScrollChangeListener((v, x, y, ox, oy) -> a.images.flush());
        LinearLayout row = new LinearLayout(a);
        row.setClipChildren(false);
        shelf.addView(row);
        parent.addView(shelf);
        return row;
    }

    /** The cast as a shelf of round photos. Each opens that actor's page. */
    private void addCast() {
        TextView heading = ui.label(a.getString(R.string.details_cast_heading), 15, Ui.TEXT, Ui.MEDIUM);
        heading.setPadding(a.gutter(), ui.dp(12), ui.dp(20), 0);
        // Saving an actor is a long press, which nobody finds unless told: the heading says so.
        android.text.SpannableStringBuilder said = new android.text.SpannableStringBuilder(heading.getText());
        int from = said.length();
        said.append("   ").append(a.getString(R.string.details_cast_hold));
        said.setSpan(new android.text.style.ForegroundColorSpan(Ui.MUTED), from, said.length(), 0);
        said.setSpan(new android.text.style.RelativeSizeSpan(0.8f), from, said.length(), 0);
        heading.setText(said);
        extras.addView(heading);
        castHeading = heading;
        castShelf = strip(ui.dp(12), ui.dp(12));
        ((HorizontalScrollView) castShelf.getParent()).setOnScrollChangeListener((v, x, y, ox, oy) -> a.images.flush());
        fillCast();
    }

    private final java.util.Set<String> facesAsked = new java.util.HashSet<>();
    private static final int FACES_LOOKED_UP = 12;

    /**
     * The first of the cast who came without a photo get one looked up by name. What is
     * already known is put in at once; the rest are asked for off the main thread, and the
     * shelf is filled again when they are in.
     */
    private void findFaces(List<Library.Person> cast) {
        final List<String> ask = new ArrayList<>();
        for (int i = 0; i < cast.size() && i < FACES_LOOKED_UP; i++) {
            Library.Person p = cast.get(i);
            if (p.photo != null && !p.photo.isEmpty()) continue;
            Library.Person known = a.people.cachedFace(p.name);
            if (known != null) {
                p.photo = known.photo;
                if (p.id == null) p.id = known.id;
            } else if (facesAsked.add(p.name)) ask.add(p.name);
        }
        if (ask.isEmpty()) return;
        new Thread(() -> {
            boolean any = false;
            for (String name : ask) any |= !a.people.face(name).photo.isEmpty();
            if (any) a.main.post(this::fillCast);
        }, "phonetv-faces").start();
    }

    /** Fills the cast shelf from the catalog's names and whatever Wikidata has added so far. */
    private void fillCast() {
        if (castShelf == null || details == null) return;
        View focused = a.focused();
        int at = focused == null || !HomeActivity.isInside(focused, castShelf) ? -1 : castShelf.indexOfChild((View) focused.getParent());
        castShelf.removeAllViews();
        List<Library.Person> cast = People.billed(details.cast, knownCast, 60);
        findFaces(cast);
        int show = cast.isEmpty() ? View.GONE : View.VISIBLE;
        castHeading.setVisibility(show);
        ((View) castShelf.getParent()).setVisibility(show);
        int size = (int) (ui.dp(a.land() ? 88 : 72) * Prefs.CARD_SCALES[a.prefs.cardSize()]);
        for (Library.Person p : cast) {
            View cell = a.personCell(p, null, size, () -> { if (p.id != null) a.showPerson(p); else a.showPerson(p.name); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size + ui.dp(30), -2); // room for a name wider than the face
            lp.rightMargin = ui.dp(8);
            castShelf.addView(cell, lp);
        }
        // Photos arriving must not knock the remote off the actor it was on.
        if (at >= 0 && castShelf.getChildCount() > 0 && a.usingRemote()) {
            ((ViewGroup) castShelf.getChildAt(Math.min(at, castShelf.getChildCount() - 1))).getChildAt(0).requestFocus();
        }
        castShelf.post(a.images::flush);
    }

    private void showSeason(int number) {
        if (number == season || episodeRow == null) return;
        season = number;
        LinearLayout chips = seasonChips.isEmpty() ? null : (LinearLayout) seasonChips.get(0).getParent();
        for (TextView chip : seasonChips) {
            boolean on = Integer.valueOf(number).equals(chip.getTag());
            View.OnFocusChangeListener keep = chip.getOnFocusChangeListener();
            ui.chipStyle(chip, on);
            chip.setOnFocusChangeListener(keep); // the season switch on focus stays
            if (on && chips != null) chips.setTag(R.id.selected_chip, chip);
        }

        if (seasonTick != null) seasonTick.setText(a.getString(allWatched(aired(number)) ? R.string.season_unmark : R.string.season_mark, seasonName(number)));
        episodeRow.removeAllViews();
        pendingCards.clear();
        pendingLoads.clear();
        ((HorizontalScrollView) episodeRow.getParent()).scrollTo(0, 0);
        int w = ui.dp(a.land() ? 250 : 216), h = w * 9 / 16;
        for (CatalogRepository.Episode e : details.season(number)) {
            LinearLayout cell = new LinearLayout(a);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setClipChildren(false);

            FrameLayout card = new FrameLayout(a);
            card.setBackground(ui.round(Ui.SURFACE, ui.cardRadius));
            card.setClipToOutline(true);
            ui.focusable(card);
            ImageView thumb = new Art(a);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(thumb, new FrameLayout.LayoutParams(-1, -1));
            TextView badge = ui.label(String.valueOf(e.number), 11, Ui.TEXT, Ui.BOLD);
            badge.setPadding(ui.dp(7), ui.dp(2), ui.dp(7), ui.dp(2));
            badge.setBackground(ui.round(0xB3000000, 6));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            blp.setMargins(ui.dp(8), ui.dp(8), 0, 0);
            card.addView(badge, blp);
            String stars = more == null ? null : more.episodeRatings.get(e.season + ":" + e.number);
            if (stars != null) {
                TextView score = ui.label("★ " + stars, 11, Ui.TEXT, Ui.BOLD);
                score.setPadding(ui.dp(7), ui.dp(2), ui.dp(7), ui.dp(2));
                score.setBackground(ui.round(0xB3000000, 6));
                FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
                slp.setMargins(0, ui.dp(8), ui.dp(8), 0);
                card.addView(score, slp);
            }
            if (watchedEpisode(e)) {
                TextView tick = ui.label("✓", 13, Ui.ON_ACCENT, Ui.BOLD);
                tick.setGravity(Gravity.CENTER);
                tick.setBackground(ui.round(Ui.ACCENT, 11));
                FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.BOTTOM | Gravity.END);
                tlp.setMargins(0, 0, ui.dp(8), ui.dp(8));
                card.addView(tick, tlp);
            }
            long at = Progress.of(a).resumeAt(item.id, e.id);
            Progress.Entry entry = at > 0 ? Progress.of(a).get(item.id) : null;
            if (entry != null && entry.durationMs > 0) {
                View track = new View(a);
                track.setBackgroundColor(0x66000000);
                card.addView(track, new FrameLayout.LayoutParams(-1, ui.dp(4), Gravity.BOTTOM));
                View done = new View(a);
                done.setBackgroundColor(Ui.ACCENT);
                card.addView(done, new FrameLayout.LayoutParams((int) (w * entry.fraction()), ui.dp(4), Gravity.BOTTOM));
            }
            card.setOnClickListener(v -> openEpisode(e));
            card.setOnLongClickListener(v -> { episodeOptions(e); return true; });
            cell.addView(card, new LinearLayout.LayoutParams(w, h));
            if (!e.thumbnail.isEmpty()) {
                pendingCards.add(card);
                pendingLoads.add(() -> a.images.load(thumb, e.thumbnail, w, false, null));
            }

            TextView name = ui.label(e.title.isEmpty() ? a.getString(R.string.details_episode_n, e.number) : e.title, 13, Ui.TEXT, Ui.MEDIUM);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(ui.dp(2), ui.dp(10), ui.dp(2), 0);
            cell.addView(name, new LinearLayout.LayoutParams(w, -2));
            String aired = date(e.released);
            if (!aired.isEmpty() && e.unaired(System.currentTimeMillis())) aired = a.getString(R.string.details_airs, aired);
            String blurb = aired.isEmpty() ? e.overview : e.overview.isEmpty() ? aired : aired + "  ·  " + e.overview;
            TextView about = ui.label(blurb, 11, Ui.MUTED, null);
            about.setMaxLines(4);
            about.setEllipsize(TextUtils.TruncateAt.END);
            if (!e.overview.isEmpty()) {
                // Tapping the words opens all of it; so does holding the card, among other things.
                about.setOnClickListener(v -> a.showReading(name.getText().toString(), blurb));
                about.setFocusable(false);
            }
            about.setPadding(ui.dp(2), ui.dp(2), ui.dp(2), 0);
            cell.addView(about, new LinearLayout.LayoutParams(w, -2));

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = ui.dp(12);
            episodeRow.addView(cell, lp);
        }
        // The row starts at the episode being watched, with the one before it still in sight.
        final CatalogRepository.Episode at = upNext();
        final HorizontalScrollView shelf = (HorizontalScrollView) episodeRow.getParent();
        episodeRow.post(() -> {
            List<CatalogRepository.Episode> listed = details.season(number);
            int index = at == null || at.season != number ? -1 : listed.indexOf(at);
            if (index > 0 && index < episodeRow.getChildCount()) shelf.scrollTo(Math.max(0, episodeRow.getChildAt(index - 1).getLeft()), 0);
            flushThumbnails();
        });
    }

    /**
     * The episode to watch next: the one left unfinished, else the one after the last watched,
     * else the first. Null for a film, or before the episode list has arrived.
     */
    CatalogRepository.Episode upNext() {
        if (details == null || details.episodes.isEmpty()) return null;
        List<CatalogRepository.Episode> order = new ArrayList<>();
        for (int s : details.seasons()) if (s != 0) order.addAll(details.season(s));
        if (order.isEmpty()) return null;
        long now = System.currentTimeMillis();
        Progress.Entry left = Progress.of(a).get(item.id);
        int last = -1;
        for (int i = 0; i < order.size(); i++) {
            CatalogRepository.Episode e = order.get(i);
            if (left != null && e.id.equals(left.episodeId)) {
                if (!left.finished()) return e;
                last = Math.max(last, i);
            }
            if (watchedEpisode(e)) last = Math.max(last, i);
        }
        if (last < 0) return order.get(0);
        // Nothing after it yet (the end, or the next hasn't aired): stay on the last one watched.
        boolean more = last + 1 < order.size() && !order.get(last + 1).unaired(now);
        return order.get(more ? last + 1 : last);
    }

    private TextView seasonTick;

    /** The episodes of a season that have been on air: what "the whole season" means for one still running. */
    private List<CatalogRepository.Episode> aired(int number) {
        List<CatalogRepository.Episode> out = new ArrayList<>();
        for (CatalogRepository.Episode e : details.season(number)) if (!e.unaired(System.currentTimeMillis())) out.add(e);
        return out;
    }

    private boolean allWatched(List<CatalogRepository.Episode> list) {
        for (CatalogRepository.Episode e : list) if (!watchedEpisode(e)) return false;
        return !list.isEmpty();
    }

    private String seasonName(int number) { return number == 0 ? a.getString(R.string.details_specials) : a.getString(R.string.details_season, number); }

    private void tickSeason(int number) {
        List<CatalogRepository.Episode> all = aired(number);
        boolean on = !allWatched(all);
        tick(all, on);
        a.toast(a.getString(on ? R.string.season_marked : R.string.season_unmarked, seasonName(number)));
    }

    /** Marks these watched, or takes the marks off, here and on Trakt; the page shows it at once and the remote stays put. */
    private void tick(List<CatalogRepository.Episode> list, boolean on) {
        List<String> labels = new ArrayList<>();
        List<int[]> numbers = new ArrayList<>();
        for (CatalogRepository.Episode e : list) {
            if (watchedEpisode(e) == on) continue;
            labels.add(Library.episodeLabel(e.season, e.number));
            numbers.add(new int[]{e.season, e.number});
            if (on) Progress.of(a).finish(item.id, e.id);
        }
        if (labels.isEmpty()) return;
        a.library.tick(item, labels, on);
        TraktSend.episodes(a, item.id, numbers, on);
        watchedLabels = null;
        View f = a.focused();
        int held = -1;
        for (int i = 0; episodeRow != null && f != null && i < episodeRow.getChildCount(); i++) if (HomeActivity.isInside(f, (ViewGroup) episodeRow.getChildAt(i))) held = i;
        final int x = episodeRow == null ? 0 : ((HorizontalScrollView) episodeRow.getParent()).getScrollX(), keep = held;
        int shown = season;
        season = Integer.MIN_VALUE;
        showSeason(shown);
        if (episodeRow != null) episodeRow.post(() -> {
            ((HorizontalScrollView) episodeRow.getParent()).scrollTo(x, 0);
            if (keep >= 0 && keep < episodeRow.getChildCount() && a.usingRemote()) ((ViewGroup) episodeRow.getChildAt(keep)).getChildAt(0).requestFocus();
        });
        fillActions();
        a.libraryChanged(false);
    }

    /** Holding an episode: watched or not, the ones before it with it, the season, and what it is about. */
    private void episodeOptions(final CatalogRepository.Episode e) {
        final List<CatalogRepository.Episode> one = java.util.Collections.singletonList(e), before = new ArrayList<>();
        for (int s : details.seasons()) if (s != 0 && s <= e.season) for (CatalogRepository.Episode o : details.season(s)) if (s < e.season || o.number <= e.number) before.add(o);
        final boolean seen = watchedEpisode(e), whole = allWatched(aired(e.season));
        List<String> says = new ArrayList<>();
        List<Runnable> does = new ArrayList<>();
        says.add(a.getString(R.string.details_play_episode)); does.add(() -> openEpisode(e));
        says.add(a.getString(seen ? R.string.episode_unmark : R.string.details_mark_watched)); does.add(() -> tick(one, !seen));
        if (e.season > 0 && before.size() > 1 && !allWatched(before)) { says.add(a.getString(R.string.episode_mark_to_here)); does.add(() -> tick(before, true)); }
        says.add(a.getString(whole ? R.string.season_unmark : R.string.season_mark, seasonName(e.season))); does.add(() -> tickSeason(e.season));
        if (!e.overview.isEmpty()) { says.add(a.getString(R.string.episode_about)); does.add(() -> a.showReading(e.title, e.overview)); }
        says.add(a.getString(R.string.cancel)); does.add(null);
        a.showNotice(a.getString(R.string.details_episode_heading, e.season, e.number) + (e.title.isEmpty() ? "" : "  ·  " + e.title), "", says.toArray(new String[0]), does.toArray(new Runnable[0]));
    }

    private java.util.Set<String> watchedLabels;

    /** Watched here, in Phone TV's player, or as Plex or Trakt report it (any source the Library merges). */
    private boolean watchedEpisode(CatalogRepository.Episode e) {
        if (watchedLabels == null) {
            watchedLabels = a.library.seenEpisodes(item, a.remoteHistory());
        }
        return watchedLabels.contains(Library.episodeLabel(e.season, e.number));
    }

    /** Starts thumbnail downloads for episode cards within about a screen of the visible part of the row. */
    private void flushThumbnails() {
        if (episodeRow == null) return;
        HorizontalScrollView shelf = (HorizontalScrollView) episodeRow.getParent();
        int from = shelf.getScrollX() - shelf.getWidth() / 2, to = shelf.getScrollX() + shelf.getWidth() * 3 / 2;
        for (int i = pendingCards.size() - 1; i >= 0; i--) {
            View cell = (View) pendingCards.get(i).getParent();
            if (cell.getWidth() == 0 || cell.getRight() < from || cell.getLeft() > to) continue;
            pendingCards.remove(i);
            pendingLoads.remove(i).run();
        }
    }

    /** Opens one episode in the chosen app; with "Ask each time" it asks. */
    private void openEpisode(CatalogRepository.Episode e) {
        String with = a.prefs.playWith();
        if (!Prefs.PLAY_ASK.equals(with)) { a.openWith(with, item, e.id); return; }
        List<String> names = new ArrayList<>();
        List<Runnable> opens = new ArrayList<>();
        // A streaming app is handed the show; it keeps its own place in it.
        if (a.prefs.servicesFirst()) for (Services.Match match : services) { names.add(match.service.name); opens.add(() -> a.openService(match, item)); }
        for (String player : orderedPlayers()) { names.add(HomeActivity.playerName(player)); opens.add(() -> a.openWith(player, item, e.id)); }
        if (names.isEmpty()) { a.toast(a.getString(R.string.details_nothing_to_play)); return; }
        if (names.size() == 1) { opens.get(0).run(); return; }
        String[] labels = names.toArray(new String[0]);
        Runnable[] actions = opens.toArray(new Runnable[0]);
        String heading = a.getString(R.string.details_episode_heading, e.season, e.number) + (e.title.isEmpty() ? "" : "  ·  " + e.title);
        a.showNotice(heading, a.getString(R.string.details_open_with), labels, actions);
    }

    // ===================================================================== helpers

    /** A horizontal shelf attached to {@link #extras}; returns the row inside it. */
    private LinearLayout strip(int padTop, int padBottom) {
        HorizontalScrollView shelf = new HorizontalScrollView(a);
        shelf.setHorizontalScrollBarEnabled(false);
        shelf.setClipToPadding(false);
        shelf.setClipChildren(false);
        shelf.setPadding(a.gutter(), padTop, a.insetRight + ui.dp(12), padBottom);
        LinearLayout row = new LinearLayout(a);
        row.setClipChildren(false);
        shelf.addView(row);
        extras.addView(shelf);
        return row;
    }

    private TextView note(String text) {
        TextView t = ui.label(text, 12, Ui.MUTED, null);
        t.setPadding(a.gutter(), ui.dp(6), ui.dp(20), ui.dp(10));
        return t;
    }

    /** "148 min" becomes "2h 28m"; anything unexpected is shown as it came. */
    private static String runtime(String raw) {
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.isEmpty() || digits.length() > 4) return raw;
        int minutes = Integer.parseInt(digits);
        return minutes < 60 ? minutes + "m" : (minutes / 60) + "h " + (minutes % 60) + "m";
    }

    /** ISO timestamp to the device's medium date, e.g. "Apr 17, 2011". */
    /** The day an episode airs, in the viewer's own time zone and with the weekday: "Fri, Dec 4, 2026". */
    private static String day(String released) {
        long at = CatalogRepository.airTime(released);
        return at == 0 ? "" : new SimpleDateFormat("EEE, ", Locale.getDefault()).format(new Date(at)) + DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(at));
    }

    private static String date(String iso) {
        if (iso == null || iso.length() < 10) return "";
        try {
            Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso.substring(0, 10));
            return d == null ? "" : DateFormat.getDateInstance(DateFormat.MEDIUM).format(d);
        } catch (ParseException e) {
            return "";
        }
    }
}
