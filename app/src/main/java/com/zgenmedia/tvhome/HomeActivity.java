package com.zgenmedia.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.SearchManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.http.HttpResponseCache;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Phone TV home screen.
 *
 * Layout follows the Google TV "For you" tab, top to bottom:
 * <pre>
 *   top bar     search · tabs · clock · settings   (overlays content, hides on scroll)
 *   hero        featured titles, auto-advances, swipeable
 *   Your apps   favorites as 16:9 tiles
 *   rows        Plex (when linked) and catalog rows
 *   footer      version · Ko-fi
 * </pre>
 *
 * Pages that cover the whole screen (a title's details, Settings) are
 * {@link Overlay}s added above this layout; see {@link #openOverlay}.
 *
 * Views are built in code instead of XML so the screen can be rebuilt in one
 * pass when the size setting or orientation changes. Rows are short (at most a
 * few dozen cards) and artwork is lazy-loaded, so we skip RecyclerView and the
 * androidx dependency chain it brings; the APK stays around 150 KB.
 *
 * Copyright (c) 2026 zGenMedia, https://zgenmedia.com
 */
public class HomeActivity extends Activity {

    @Override
    protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Lang.wrap(base)); }


    static final String KOFI_URL = "https://ko-fi.com/zgenmedia/tiers";
    private static final String STREMIO_PACKAGE = "com.stremio.one";
    private static final String[] NUVIO_PACKAGES = {"com.nuvio.tv", "com.nuvio.app"};
    private static final String NUVIO_URL = "https://github.com/NuvioMedia";
    /** Share of the screen width the banner artwork takes when it sits beside the details. */
    private static final float HERO_ART_WIDTH = 0.72f;
    private static final String TVMATE_HINT = "tvmate";

    /** How long the remote rests on a tab before the tab opens by itself. */
    static final int TAB_FOLLOW_MS = 260;
    private static final int TAB_FOR_YOU = 0, TAB_MOVIES = 1, TAB_SHOWS = 2, TAB_LIBRARY = 3, TAB_APPS = 4, TAB_DISCOVER = 5, TAB_CHANNELS = 6;
    private static final int[] TAB_ORDER = {TAB_FOR_YOU, TAB_CHANNELS, TAB_MOVIES, TAB_SHOWS, TAB_LIBRARY, TAB_DISCOVER, TAB_APPS};
    private static final int[] TAB_LABELS = {R.string.tab_for_you, R.string.tab_movies, R.string.tab_shows, R.string.tab_library, R.string.tab_apps, R.string.tab_discover, R.string.tab_channels};

    private static final long HERO_INTERVAL_MS = 9_000;
    private static final long CONTENT_TTL_MS = 3 * 60 * 60 * 1000L;
    private static final long PLEX_POLL_MS = 2_000;
    private static final int REQUEST_TILE_IMAGE = 41, REQUEST_BACKUP_SAVE = 42, REQUEST_BACKUP_OPEN = 43, REQUEST_VOICE = 44, REQUEST_PLAYER = 45;

    // Rows on "For you" that can be switched off in Settings. Keys are stored; don't rename.
    static final String ROW_PLEX_CONTINUE = "plexContinue", ROW_PLEX_RECENT = "plexRecent", ROW_MEDIA_CONTINUE = "mediaContinue", ROW_MEDIA_RECENT = "mediaRecent",
            ROW_LIBRARY = "library", ROW_CONTINUE = "continue", ROW_TOP_PICKS = "topPicks", ROW_SHOWS = "popularShows", ROW_MOVIES = "popularMovies", ROW_TOP_RATED = "topRated",
            ROW_TRAKT = "trakt", ROW_TV_CHANNELS = "tvChannels", ROW_TV_FILMS = "tvFilms", ROW_UPCOMING = "upcoming",
            ROW_SAVED_PEOPLE = "savedPeople", ROW_SERVICES = "myServices", ROW_MORE = "more";
    /** The For you rows in their starting order; Settings › Home screen can rearrange and hide them. */
    static final String[] ROW_ORDER = {ROW_CONTINUE, ROW_UPCOMING, ROW_TV_CHANNELS, ROW_TV_FILMS, ROW_LIBRARY, ROW_SAVED_PEOPLE, ROW_TOP_PICKS, ROW_SERVICES, ROW_PLEX_CONTINUE, ROW_PLEX_RECENT, ROW_MEDIA_CONTINUE, ROW_MEDIA_RECENT, ROW_TRAKT, ROW_SHOWS, ROW_MOVIES, ROW_TOP_RATED, ROW_MORE};

    /**
     * More rows, one for each part of Phone TV that had no place on For you. They sit
     * together under a heading that folds away, so the page doesn't grow long, and that part
     * (ROW_MORE) has a place in the order like any row, so it can go anywhere. Each
     * has its own switch in Settings. Only History starts switched on.
     */
    static final String MORE_HISTORY = "history", MORE_TRENDING_MOVIES = "trendingMovies", MORE_TRENDING_SHOWS = "trendingShows",
            MORE_LIVE_RECENT = "liveRecent", MORE_SCENES = "scenes", MORE_ADDON_ROWS = "addonRows", MORE_PICK = "pickForMe";
    static final String[] MORE_ROWS = {MORE_HISTORY, MORE_LIVE_RECENT, MORE_SCENES, MORE_TRENDING_MOVIES, MORE_TRENDING_SHOWS, MORE_ADDON_ROWS, MORE_PICK};

    static int rowLabel(String key) {
        switch (key) {
            case ROW_MORE: return R.string.row_more;
            case MORE_HISTORY: return R.string.row_history;
            case MORE_TRENDING_MOVIES: return R.string.row_trending_movies;
            case MORE_TRENDING_SHOWS: return R.string.row_trending_shows;
            case MORE_LIVE_RECENT: return R.string.row_live_recent;
            case MORE_SCENES: return R.string.row_scenes;
            case MORE_ADDON_ROWS: return R.string.row_addon_rows;
            case MORE_PICK: return R.string.row_pick;
            case ROW_CONTINUE: return R.string.row_continue;
            case ROW_LIBRARY: return R.string.row_library;
            case ROW_TOP_PICKS: return R.string.row_top_picks;
            case ROW_PLEX_CONTINUE: return R.string.row_plex_continue;
            case ROW_PLEX_RECENT: return R.string.row_plex_recent;
            case ROW_MEDIA_CONTINUE: return R.string.row_media_continue;
            case ROW_MEDIA_RECENT: return R.string.row_media_recent;
            case ROW_TRAKT: return R.string.row_trakt_lists;
            case ROW_SHOWS: return R.string.row_popular_shows;
            case ROW_MOVIES: return R.string.row_popular_movies;
            case ROW_TV_CHANNELS: return R.string.row_tv_channels;
            case ROW_TV_FILMS: return R.string.row_tv_films;
            case ROW_UPCOMING: return R.string.row_upcoming;
            case ROW_SERVICES: return R.string.row_services;
            case ROW_SAVED_PEOPLE: return R.string.row_saved_people;
            default: return R.string.row_top_rated;
        }
    }

    /** Rows that can't be on the page at the moment aren't counted when one is moved, or a step past them would look like nothing. */
    private boolean rowPossible(String key) {
        if (key.equals(ROW_PLEX_CONTINUE) || key.equals(ROW_PLEX_RECENT)) return plex.isLinked();
        if (key.equals(ROW_MEDIA_CONTINUE) || key.equals(ROW_MEDIA_RECENT)) return MediaServer.of(this).on();
        if (key.equals(ROW_TV_CHANNELS) || key.equals(ROW_TV_FILMS)) return guide.configured();
        return true;
    }

    /** Show or hide a For you row, or move it to anywhere on the page. */
    void arrangeRow(String key, Runnable changed) {
        final List<String> seen = new ArrayList<>();
        for (String k : prefs.rowOrder(ROW_ORDER)) if (k.equals(key) || rowPossible(k) && prefs.rowShown(k)) seen.add(k);
        final int at = seen.indexOf(key);
        boolean shown = prefs.rowShown(key);
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        labels.add(getString(shown ? R.string.row_hide : R.string.row_show));
        acts.add(() -> { prefs.setRowShown(key, !shown); changed.run(); });
        if (at > 0) {
            labels.add(getString(R.string.row_move_up)); acts.add(() -> { placeRow(key, seen.get(at - 1), true); changed.run(); });
            labels.add(getString(R.string.row_move_top)); acts.add(() -> { placeRow(key, seen.get(0), true); changed.run(); });
        }
        if (at < seen.size() - 1) {
            labels.add(getString(R.string.row_move_down)); acts.add(() -> { placeRow(key, seen.get(at + 1), false); changed.run(); });
            labels.add(getString(R.string.row_move_bottom)); acts.add(() -> { placeRow(key, seen.get(seen.size() - 1), false); changed.run(); });
        }
        if (seen.size() > 3) { labels.add(getString(R.string.row_move_under)); acts.add(() -> pickRowPlace(key, seen, changed)); }
        labels.add(getString(R.string.cancel));
        acts.add(null);
        showNotice(getString(rowLabel(key)), getString(R.string.row_arrange_body, at + 1, seen.size()), labels.toArray(new String[0]), acts.toArray(new Runnable[0]));
    }

    /** The other rows as a list: the one chosen gets this row right under it. */
    private void pickRowPlace(String key, List<String> seen, Runnable changed) {
        final List<String> others = new ArrayList<>(seen);
        others.remove(key);
        String[] names = new String[others.size()];
        for (int i = 0; i < names.length; i++) names[i] = getString(rowLabel(others.get(i)));
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(getString(R.string.row_under_title, getString(rowLabel(key))))
                .setItems(names, (d, which) -> { placeRow(key, others.get(which), false); changed.run(); })
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** Puts a row right above or right under another one. */
    void placeRow(String key, String beside, boolean above) {
        List<String> order = prefs.rowOrder(ROW_ORDER);
        order.remove(key);
        order.add(order.indexOf(beside) + (above ? 0 : 1), key);
        prefs.setRowOrder(order);
    }

    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(() -> { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run(); }, "phonetv-io");
        t.setDaemon(true);
        return t;
    });

    Prefs prefs;
    Ui ui;
    ImageLoader images;
    AppRepository apps;
    private TileArt tileArt;
    CatalogRepository catalog;
    PlexClient plex;
    TraktClient trakt;
    SimklClient simkl;
    private SimklClient.Pin simklPin; // a Simkl sign-in waiting for the user, if any
    private HeroMood heroMood;
    Updater updater;
    boolean tvDevice;          // Shield, Fire TV, Google TV: remote-first, no touch
    private boolean autoFocusHero = true;

    // Remote navigation: named focus targets so focus survives a rebuild of the screen.
    final Map<String, View> focusTargets = new HashMap<>();
    private String restoreFocusKey;
    private boolean insetsWaiting; // insets changed while a text box was in use
    private int rowSeq, heroHeightPx, heroBackdropWidthPx, selectedChipId, heroWatchId;
    private volatile AlertDialog plexDialog;

    // Banner pieces kept so it can tuck itself away while the top menu has focus.
    private FrameLayout heroFrame;
    private View heroButtons, heroPager;
    private int heroFullHeightPx;
    private boolean heroCollapsed;
    Updater.Release readyUpdate;   // downloaded and verified, waiting for the user's tap
    private java.io.File readyApk;
    private List<MediaItem> moodItems = Collections.emptyList();
    private boolean moodLoading;

    private List<MediaItem> plexContinue = Collections.emptyList();
    private List<MediaItem> plexRecent = Collections.emptyList();
    private String plexError;   // last Plex failure, shown on the home screen until it clears
    private List<TraktClient.TraktRow> traktRows = Collections.emptyList();
    private List<String> traktErrors = Collections.emptyList();
    private volatile boolean plexLinking;

    // Screen state. "home" holds the launcher; pages (details, settings) are added to root above it.
    FrameLayout root, home;
    Overlay overlay; // the page on top, if any
    private FocusGlide focusGlide;
    GuideRows guide; // the viewer's own TV guide, when they've given its address
    HouseholdSync household;
    private Runnable tabFollow; // opens the tab the remote has come to rest on

    /** The page on top, if any. */
    Overlay topPage() { return overlay; }
    private final ArrayDeque<Overlay> pages = new ArrayDeque<>(); // every open page, newest first
    private final Map<Overlay, View> pageFocus = new HashMap<>();                     // where the remote was on a covered page
    private String overlayReturnKey;

    // The user's shelf, and watch history reported by services other than this app.
    Library library;
    People people;
    Studios studios;
    private List<MediaItem> plexHistory = Collections.emptyList();
    private List<MediaItem> traktPaused = Collections.emptyList();
    private List<Library.Watch> traktHistory = Collections.emptyList();
    private List<MediaItem> traktWatchlist = Collections.emptyList(), traktCollection = Collections.emptyList();
    private TraktClient.DeviceCode traktCode; // a Trakt sign-in waiting for the user, if any
    private String historyError;
    private boolean historyLoading;

    // TV link: what the phone's own screen does while a TV is attached (see syncTvLink).
    /** Set when Android wouldn't give the TV its own picture; cleared when the displays change. */
    static boolean tvLinkRefused;
    private android.hardware.display.DisplayManager displayManager;
    private boolean caseDismissed, refusalTold, resumed;
    private final android.hardware.display.DisplayManager.DisplayListener displayListener =
            new android.hardware.display.DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int id) { displaysChanged(); }
                @Override public void onDisplayRemoved(int id) { displaysChanged(); }
                @Override public void onDisplayChanged(int id) { }
            };
    private final Runnable screenSaver = () -> {
        if (overlay == null && resumed && hasWindowFocus()) openOverlay(saverPage());
    };
    private ScrollView scroll;
    private View topBar;
    private boolean topBarHidden;
    private int tab = TAB_FOR_YOU;
    int insetTop, insetBottom, insetLeft, insetRight;
    private String appFilter = "";
    private LinearLayout appGrid;
    private String tileImageTarget; // package awaiting a picked image

    // Hero carousel
    private final List<MediaItem> heroItems = new ArrayList<>();
    private int heroIndex;
    private boolean heroOnScreen = true;
    private ImageView[] heroArt;   // two stacked layers, cross-faded
    private int heroArtFront;
    private ImageView heroLogo;
    private TextView heroTitle, heroMeta, heroSummary;
    private LinearLayout heroDots;
    private final Runnable heroAdvance = new Runnable() {
        @Override public void run() {
            // Skip the transition when nobody can see it; saves decode work and battery.
            if (heroItems.size() > 1 && heroOnScreen && overlay == null && hasWindowFocus()) showHero((heroIndex + 1) % heroItems.size());
            main.postDelayed(this, HERO_INTERVAL_MS);
        }
    };

    // =================================================================== lifecycle

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!acceptDisplay()) { finish(); return; }
        // A device that has never run Phone TV gets the set-up guide; one that has is left as it is.
        android.content.SharedPreferences kept = getSharedPreferences("home", MODE_PRIVATE);
        if (!kept.contains("setupDone") && !kept.getAll().isEmpty()) SetupGuide.markDone(this);
        Lang.apply(this);
        Plugins.settled(this); // a fresh start: the device has the plug-ins it has
        prefs = new Prefs(this);
        ui = new Ui(this, prefs.scale());
        ImageLoader.fullColour = prefs.fullColourPictures();
        images = new ImageLoader(this);
        ImageLoader.setLimit(this, prefs.pictureStorageMb());
        tvDevice = isTvDevice() || isTvInstance();
        if (tvDevice) prefs.setDefaultSizeIndex(2);
        applyLook();
        ui.onFocus = this::reveal;
        apps = new AppRepository(this, prefs, tvDevice);
        tileArt = new TileArt(this, ui);
        catalog = new CatalogRepository(this, io);
        plex = new PlexClient(prefs);
        guide = new GuideRows(this);
        household = new HouseholdSync(this, prefs.store(), new HouseholdSync.Host() {
            @Override public String setup() throws JSONException { return setupJson(); }
            @Override public void merge(JSONObject theirs, JSONObject settings) { mergeFromHousehold(theirs, settings); }
        });
        trakt = new TraktClient(this, prefs);
        simkl = new SimklClient(this, prefs);
        library = Library.of(this);
        people = new People(this);
        studios = new Studios(this);
        heroMood = new HeroMood(this, new HeroMood.WikidataSource());
        updater = new Updater(this);
        ReminderAlarm.start(this);

        try { HttpResponseCache.install(new File(getCacheDir(), "http"), 20L * 1024 * 1024); }
        catch (IOException ignored) { /* runs fine uncached */ }

        // Phone TV was removed and put back: the setup kept through the reinstall comes back
        // before anything asks the viewer to set it up again.
        boolean cameBack = state == null && SetupGuide.wanted(this) && bringBack();

        setupWindow();
        apps.reload();
        apps.seedFavorites(STREMIO_PACKAGE, TVMATE_HINT, PlexClient.PACKAGE, "netflix", "youtube", "primevideo", "disney", "kodi");
        catalog.loadCached();
        render();
        // A fresh start opens on the intro, which stays until the home page has rows to show.
        // Coming back from another app, or a redraw after a rotation, goes straight to the page.
        if (state == null && prefs.introScreen() && root != null)
            Intro.show(root, ui, getString(R.string.app_name), getString(R.string.intro_line), () -> !catalog.isEmpty() || !catalog.isFetching());
        if (state == null && Profiles.several(this) && Profiles.askOnStart(this)) showProfiles();
        if (state == null && !cameBack && SetupGuide.wanted(this)) main.post(() -> showPage(new SetupGuide(this, true)));
        if (cameBack) main.post(() -> toast(getString(R.string.keep_came_back)));
        boolean shared = state == null && openShared(getIntent());
        if (state == null && !shared && !prefs.sharedLinkChecked()) {
            prefs.setSharedLinkChecked();
            sharedLinkCheckDue = true;
        }
        // Nothing else asked for on the way in: Live TV can bring itself up to date, and carry on where it was left.
        if (state == null && Features.on(this, Features.LIVE) && !SetupGuide.wanted(this)) {
            LiveTv.starting(this, !shared && !(Profiles.several(this) && Profiles.askOnStart(this)));
        }
        refreshContent();
        checkForUpdate(false);
        saidUpdated();
        if (!tvDevice) {
            displayManager = (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
            if (displayManager != null) displayManager.registerDisplayListener(displayListener, main);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        HomeServer.follow(this);
        refreshMedia(false);
        accountSyncQuietly();
        applySystemBars();
        keepKeeperOn();
        if (keeperAsked) {
            keeperAsked = false;
            if (homeKeeperEnabled()) { toast(getString(R.string.keeper_now_on)); if (overlay instanceof SettingsScreen) overlay.rebuild(); }
            else keeperDidNotTurnOn();
        }
        if (homeOnReturn) { homeOnReturn = false; goHome(); focusFirstRow(); }
        if (!plex.isLinked() && prefs.plexPendingPin() != 0 && !plexLinking) pollPlexPin(prefs.plexPendingPin(), null);
        boolean appsChanged = apps.reload();
        if (catalog.isOlderThan(CONTENT_TTL_MS)) refreshContent();
        // Coming back from Plex: what was watched or marked there should be gone from the row now.
        else if (plex.isLinked() && System.currentTimeMillis() - plexRefreshedAt > 15_000) refreshPlex();
        if (updater.due()) checkForUpdate(false);
        guide.resume();
        refreshUpcoming();
        household.open();
        if (appsChanged) renderPreservingScroll();
        else restartHeroTimer();
        resumed = true;
        scheduleTrailer();
        syncTvLink();
        restartScreenSaver();
    }

    /** The last time the setup was kept, so leaving and coming back quickly doesn't write it every time. */
    private long keptAt;

    /** Writes the encrypted copy of the setup that survives a reinstall. */
    private boolean erasing;

    void keepSetup(boolean now) {
        if (erasing) return;
        if (!prefs.keepThroughReinstall()) { Keep.forget(this); return; }
        long t = System.currentTimeMillis();
        if (!now && t - keptAt < 60_000) return;
        keptAt = t;
        final String json;
        try {
            JSONObject o = new JSONObject(setupJson());
            o.put("private", prefs.exportPrivate());
            o.put("addonsFull", Addons.of(this).exportKept());
            o.put("playlists", Iptv.of(this).exportKept());
            json = o.toString();
        } catch (JSONException | RuntimeException e) { return; }
        io.execute(() -> { try { Keep.save(this, json); } catch (IOException ignored) { /* tried again next time */ } });
    }

    /** Puts back a kept setup. True when there was one to put back. */
    private boolean bringBack() {
        String text = Keep.read(this);
        if (text == null) return false;
        try {
            JSONObject o = new JSONObject(text);
            JSONObject mine = o.optJSONObject("private");
            prefs.importSettings(o.getJSONObject("settings"));
            if (mine != null) prefs.importPrivate(mine);
            mergeData(o, false);
            Addons.of(this).importKept(o.optJSONArray("addonsFull"));
            Iptv.of(this).importKept(o.optJSONArray("playlists"));
            SetupGuide.markDone(this);
            Ui.applyTheme(prefs);
            return true;
        } catch (JSONException | RuntimeException e) {
            return false;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        keepSetup(false);
        accountSyncQuietly();
        resumed = false;
        guide.pause();
        household.rest();
        stopTrailer();
        forgetOldTrailers();
        main.removeCallbacks(heroAdvance);
        main.removeCallbacks(screenSaver);
    }

    /** Trailer records are kept only for titles the home screen still features. */
    private void forgetOldTrailers() {
        if (trailer == null || catalog.isEmpty()) return;
        java.util.Set<String> featured = new java.util.HashSet<>();
        for (String key : new String[]{CatalogRepository.MOVIES, CatalogRepository.SHOWS}) {
            List<MediaItem> list = catalog.get(key);
            if (list != null) for (MediaItem m : list) featured.add(m.id);
        }
        for (MediaItem m : moodItems) featured.add(m.id);
        for (MediaItem m : heroItems) featured.add(m.id);
        trailer.keepOnly(featured);
    }

    /**
     * Holds the screen to one direction when asked to. Left to itself Android turns the screen to
     * suit each page (the player wants landscape), which on a PC emulator flips the whole window
     * back and forth. TVs and emulators start out held to landscape; phones follow the hand.
     */
    void applyOrientation() {
        if (this instanceof TvHomeActivity) return; // a TV plugged into the phone is always landscape
        int want = prefs.orientation(tvDevice || isEmulator());
        setRequestedOrientation(want == Prefs.TURN_LANDSCAPE ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : want == Prefs.TURN_PORTRAIT ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }

    /** BlueStacks and other Android-on-PC players: a "PC" device, or one on an emulator's private network. */
    boolean isEmulator() {
        return getPackageManager().hasSystemFeature("android.hardware.type.pc")
                || SetupTransfer.behindEmulator(SetupTransfer.localAddress());
    }

    /** Pushes the look settings into the theme and the view helpers. Call before rebuilding views. */
    void applyLook() {
        applyOrientation();
        Ui.applyTheme(prefs);
        ui.setScale(prefs.scale());
        ui.focusStyle = prefs.focusStyle();
        ui.floatingRing = prefs.floatingOutline() && ui.focusStyle != Ui.FOCUS_ZOOM;
        if (focusGlide != null) focusGlide.setEnabled(ui.floatingRing);
        ui.focusScale = Ui.FOCUS_SCALES[prefs.focusZoom()];
        ui.cardRadius = Ui.CARD_RADII[prefs.cardCorners()];
        if (root != null) root.setBackgroundColor(Ui.BG);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        main.removeCallbacksAndMessages(null);
        if (images == null) return; // never got past onCreate (see acceptDisplay)
        if (displayManager != null) displayManager.unregisterDisplayListener(displayListener);
        if (household != null) household.close();
        images.shutdown();
        io.shutdownNow();
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) return;
        applySystemBars();
        // Android only lets an app read the clipboard while it is in front, so this is the moment.
        if (sharedLinkCheckDue) { sharedLinkCheckDue = false; main.post(this::openSharedFromClipboard); }
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        int what = drawnFor == null ? ~0 : drawnFor.diff(c);
        drawnFor = new Configuration(c);
        // A Bluetooth remote or keyboard waking up or going to sleep changes nothing on the page.
        int remote = ActivityInfo.CONFIG_KEYBOARD | ActivityInfo.CONFIG_KEYBOARD_HIDDEN | ActivityInfo.CONFIG_NAVIGATION | ActivityInfo.CONFIG_TOUCHSCREEN;
        if ((what & ~remote) == 0) return;
        renderPreservingScroll();
        rebuildPages(true);
    }

    /** What the page was last drawn for. */
    private Configuration drawnFor;

    /** Draws the open pages again, with the remote left where it was on each. */
    private void rebuildPages(boolean settingsToo) {
        for (Overlay page : pages) {
            if (page instanceof SettingsScreen) { if (settingsToo) page.rebuild(); continue; } // it keeps its own place
            final Place was = page == overlay ? placeIn((ViewGroup) page.view()) : null;
            page.rebuild();
            if (was != null) page.view().post(() -> { if (page == overlay) was.back(); });
        }
    }

    /** Where the remote is on a page, by position, for anything that has no name to find it by after a redraw. */
    private static final class Place {
        ViewGroup page;
        int at, of, x, y;

        void back() {
            List<View> now = page.getFocusables(View.FOCUS_DOWN);
            View best = now.size() == of && at >= 0 && at < of ? now.get(at) : null;
            if (best == null) {
                long nearest = Long.MAX_VALUE;
                int[] p = new int[2];
                for (View v : now) {
                    v.getLocationInWindow(p);
                    long dx = p[0] + v.getWidth() / 2 - x, dy = p[1] + v.getHeight() / 2 - y, far = dx * dx + 4 * dy * dy; // the same row before the same column
                    if (far < nearest) { nearest = far; best = v; }
                }
            }
            if (best != null) best.requestFocus();
        }
    }

    private Place placeIn(ViewGroup page) {
        View had = focused();
        if (had == null || !usingRemote() || !isInside(had, page)) return null;
        Place p = new Place();
        List<View> all = page.getFocusables(View.FOCUS_DOWN);
        int[] at = new int[2];
        had.getLocationInWindow(at);
        p.page = page;
        p.at = all.indexOf(had);
        p.of = all.size();
        p.x = at[0] + had.getWidth() / 2;
        p.y = at[1] + had.getHeight() / 2;
        return p;
    }

    /** Home pressed while already home: go back to the top of "For you", like a TV. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (Updater.ACTION_INSTALL_STATUS.equals(intent.getAction())) { onInstallStatus(intent); return; }
        if (openShared(intent)) return;
        // The icon in a TV's apps row: come back to where things were, as any app does.
        if (intent.getBooleanExtra(OpenActivity.JUST_OPEN, false)) return;
        goHome();
        caseDismissed = false; // Home on the phone puts the case screen back
        syncTvLink();
    }

    /**
     * As the Home app, Back never exits. When Phone TV is just an app (a Fire TV
     * or Shield without the home replacement on), Back at the top leaves it,
     * like any other TV app.
     */
    private boolean backKeyDown;

    /**
     * Back pressed twice within this long: straight to For you, from wherever. A TV remote's
     * two presses are often more than half a second apart, so this is generous.
     */
    static final long TWICE_MS = 900;
    /** When Back was last pressed, here or in the player, so two presses across both still count as twice. */
    static long lastBackAt = Long.MIN_VALUE / 4;
    /** "Not pressed lately": long enough ago that no press can be the second of two. */
    static final long NEVER = Long.MIN_VALUE / 4;
    /**
     * The second Back reached the player while it was already closing, and so never reached
     * this screen: For you is shown as soon as this screen is back in front.
     */
    static boolean homeOnReturn;

    @Override
    public void onBackPressed() {
        long now = android.os.SystemClock.uptimeMillis();
        boolean twice = now - lastBackAt < TWICE_MS;
        lastBackAt = now;
        boolean onForYou = overlay == null && tab == TAB_FOR_YOU && (scroll == null || scroll.getScrollY() == 0);
        if (twice && !onForYou) { goHome(); focusFirstRow(); return; }
        if (overlay != null) { if (!overlay.onBack()) closeOverlay(); return; }
        // Down a tab with the remote: Back goes up to that tab's place in the top menu, the way
        // it does on a TV. From the menu, Back carries on to For you as before.
        View at = focused();
        View menu = focusTargets.get("tab:" + tab);
        if (usingRemote() && at != null && menu != null && menu.isShown() && !isInside(at, topBar)) {
            if (scroll != null) Motion.glideY(scroll, 0);
            setTopBarVisible(true);
            menu.requestFocus();
            return;
        }
        boolean atTop = tab == TAB_FOR_YOU && (scroll == null || scroll.getScrollY() == 0);
        if (atTop && !isTvInstance() && !isDefaultHome() && !homeKeeperEnabled()) { moveTaskToBack(true); return; }
        goHome();
    }

    /** Remote MENU button: options for the focused app tile, otherwise Settings. */
    @Override
    public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
        if (keyCode == android.view.KeyEvent.KEYCODE_MENU) {
            if (overlay != null) return true;
            View focused = focused();
            Object tag = focused == null ? null : focused.getTag();
            if (tag instanceof AppRepository.App) showAppMenu((AppRepository.App) tag); else showSettings();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    /**
     * All D-pad movement on the home screen is decided here, not by ScrollView.
     *
     * ScrollView's own arrow handling only looks half a screen ahead: when the next
     * item is further than that it scrolls, takes focus for itself, and the following
     * key press restarts from the bottom of the page. On a tall screen that made Up
     * from the rows bounce back down instead of reaching the banner and the top menu.
     * We pick the next view ourselves and let {@link #reveal} glide it into place.
     */
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        e = Pad.asRemote(e);
        if (!(overlay instanceof CaseScreen) && RemoteButtons.free(e)) {
            String job = RemoteButtons.does(prefs.raw(), e.getKeyCode());
            if (!job.isEmpty()) {
                if (e.getAction() == android.view.KeyEvent.ACTION_UP && !e.isCanceled()) doJob(job);
                return true;
            }
        }
        if (overlay instanceof CaseScreen && !e.isSystem()) {
            // Volume, Back and Home pass through; anything else is for the case screen to answer.
            if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) ((CaseScreen) overlay).onInput(false);
            return true;
        }
        if (overlay instanceof ArtSaverScreen && !e.isSystem()) {
            // Any key wakes the screen; OK also opens the title that was showing.
            if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                MediaItem showing = ((ArtSaverScreen) overlay).current();
                closeOverlay();
                int k = e.getKeyCode();
                if (showing != null && (k == android.view.KeyEvent.KEYCODE_DPAD_CENTER || k == android.view.KeyEvent.KEYCODE_ENTER)) showDetails(showing);
            }
            restartScreenSaver();
            return true;
        }
        restartScreenSaver();
        // Esc on a keyboard and B on a game controller are Back.
        int key = e.getKeyCode();
        if (key == android.view.KeyEvent.KEYCODE_ESCAPE || key == android.view.KeyEvent.KEYCODE_BUTTON_B) {
            // Acted on when let go, and only if it was pressed here: the press that closed the player
            // lets go on this screen, and must not count a second time.
            if (e.getAction() == android.view.KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) backKeyDown = true;
            else if (e.getAction() == android.view.KeyEvent.ACTION_UP && backKeyDown && !e.isCanceled()) { backKeyDown = false; onBackPressed(); }
            return true;
        }
        // A remote's search or mic key, when the system passes it to the home screen.
        if (e.getKeyCode() == android.view.KeyEvent.KEYCODE_SEARCH && overlay == null) {
            if (e.getAction() == android.view.KeyEvent.ACTION_UP) startVoiceSearch();
            return true;
        }
        int direction = focusDirection(e.getKeyCode());
        boolean select = e.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_CENTER;
        if (direction != 0 && e.getAction() == android.view.KeyEvent.ACTION_DOWN) {
            long now = android.os.SystemClock.uptimeMillis();
            // A held arrow repeats faster than a card can glide and settle. Moving on every repeat
            // piles animation on animation and the page shudders; stepping at a steady pace keeps
            // each move whole. Sideways steps a little quicker than down, as a row is quicker to read.
            boolean across = direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT;
            if (e.getRepeatCount() > 0 && now - lastStepAt < (across ? STEP_ACROSS_MS : STEP_DOWN_MS)) return true;
            lastStepAt = now;
        }
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN && (direction != 0 || select)) {
            View focused = focused();
            if (overlay != null) {
                // A page is open: it owns the remote until it closes.
                if (focused == null || !isInside(focused, overlay.view())) {
                    View first = overlay.firstFocus();
                    if (first != null && first.requestFocus()) return true;
                } else if (direction != 0 && overlay.move(focused, direction)) {
                    return true;
                }
                return super.dispatchKeyEvent(e);
            }
            if (focused == null || focused == scroll) {
                // Nothing selected yet (e.g. after touch use): land on the banner, or the current tab.
                View t = focusTargets.get("hero:watch");
                if (t == null || !t.isShown()) t = focusTargets.get("tab:" + tab);
                if (t != null && t.requestFocus()) return true;
            } else if (direction != 0 && moveFocus(focused, direction)) {
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    /** The steady pace of a held arrow: one step per this many milliseconds. */
    private static final long STEP_ACROSS_MS = 80, STEP_DOWN_MS = 112;
    /** When the remote last moved focus; a redraw from the network waits until it rests. */
    private long lastStepAt;
    /** How long the remote has to rest before the page may be rebuilt under it. */
    private static final long REST_MS = 1_200;

    private static int focusDirection(int keyCode) {
        switch (keyCode) {
            case android.view.KeyEvent.KEYCODE_DPAD_UP: return View.FOCUS_UP;
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN: return View.FOCUS_DOWN;
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT: return View.FOCUS_LEFT;
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT: return View.FOCUS_RIGHT;
            default: return 0;
        }
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        restartScreenSaver();
        return super.dispatchTouchEvent(e);
    }

    /**
     * The tile with this focus name. Rows are numbered top to bottom, so a row appearing above
     * (the library row, after the first save) renumbers the ones below it; when the exact name
     * is gone, this finds the same title in the nearest row instead.
     */
    private View focusTarget(String key) {
        View exact = focusTargets.get(key);
        int colon = key.indexOf(':');
        if (exact != null || !key.startsWith("row") || colon < 0) return exact;
        String title = key.substring(colon);
        int row = rowNumber(key), nearest = Integer.MAX_VALUE;
        View best = null;
        for (Map.Entry<String, View> e : focusTargets.entrySet()) {
            String k = e.getKey();
            if (!k.startsWith("row") || !k.endsWith(title) || k.indexOf(':') != k.length() - title.length()) continue;
            int away = Math.abs(rowNumber(k) - row);
            if (away < nearest) { nearest = away; best = e.getValue(); }
        }
        return best;
    }

    private static int rowNumber(String key) {
        try { return Integer.parseInt(key.substring(3, key.indexOf(':'))); }
        catch (NumberFormatException e) { return 0; }
    }

    /** A row the D-pad moves along sideways: a scrolling shelf, or one line of a grid. */
    private static boolean isShelf(android.view.ViewParent p) {
        return p instanceof HorizontalScrollView || (p instanceof View && ((View) p).getTag(R.id.focus_row) != null);
    }

    /** The view under the remote, on the home screen or on a page above it. */
    View focused() { return root == null ? null : root.findFocus(); }

    static boolean isInside(View v, View ancestor) {
        for (android.view.ViewParent p = v.getParent(); p != null; p = p.getParent()) if (p == ancestor) return true;
        return v == ancestor;
    }

    /**
     * The D-pad rule every screen shares: Left and Right stay inside the current shelf
     * (or button group); Up and Down look across the whole page.
     */
    static View nextFocus(ViewGroup page, View focused, int direction) {
        android.view.FocusFinder finder = android.view.FocusFinder.getInstance();
        if (direction == View.FOCUS_UP || direction == View.FOCUS_DOWN) {
            View next = nextInContent(page, focused, direction);
            // Arriving at a strip of chips from another row: land on the chosen chip, not the nearest one.
            if (next != null && next.getParent() instanceof View) {
                View strip = (View) next.getParent();
                Object chosen = strip.getTag(R.id.selected_chip);
                if (chosen instanceof View && focused.getParent() != strip) return (View) chosen;
            }
            return next;
        }
        ViewGroup group = null;
        for (android.view.ViewParent p = focused.getParent(); p instanceof ViewGroup && p != page; p = p.getParent()) {
            if (isShelf(p)) { group = (ViewGroup) p; break; }
        }
        if (group == null && focused.getParent() instanceof ViewGroup) group = (ViewGroup) focused.getParent();
        return group == null ? null : finder.findNextFocus(group, focused, direction);
    }

    /**
     * The next thing above or below, looking through the scrolling part of a page first.
     *
     * A page's fixed pieces (the top menu, a title page's back arrow) sit over the
     * content and never move, so once the page has scrolled they are always "nearest
     * above". Left to plain geometry, Up from a row kept landing on the back arrow, one
     * press for the arrow and one for each row, and could stop there. So the row above
     * in the content wins; the fixed pieces are reached only when the content has
     * nothing further that way.
     */
    private static View nextInContent(ViewGroup page, View focused, int direction) {
        android.view.FocusFinder finder = android.view.FocusFinder.getInstance();
        for (android.view.ViewParent p = focused.getParent(); p instanceof ViewGroup && p != page; p = p.getParent()) {
            if (!(p instanceof ScrollView)) continue;
            View next = finder.findNextFocus((ViewGroup) p, focused, direction);
            if (next != null) return next;
            break;
        }
        return finder.findNextFocus(page, focused, direction);
    }

    /** @return true if the key was used (even when there was nowhere further to go). */
    private boolean moveFocus(View focused, int direction) {
        boolean horizontal = direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT;
        Object key = focused.getTag(R.id.focus_key);
        // Past the edge of the banner buttons, Left/Right page the carousel like a TV remote.
        if ("hero:watch".equals(key) && direction == View.FOCUS_LEFT) { stepHero(-1); return true; }
        if ("hero:tune".equals(key) && direction == View.FOCUS_RIGHT) { stepHero(1); return true; }

        // Leaving the top menu downwards: bring the banner's buttons back before looking for them.
        if (direction == View.FOCUS_DOWN) setHeroCollapsed(false);

        android.view.FocusFinder finder = android.view.FocusFinder.getInstance();
        View next = null;
        if (horizontal) {
            if (focused instanceof EditText) return false; // let the cursor move inside text boxes
            // Stay inside the current shelf or button group; never jump to another row sideways.
            ViewGroup group = null;
            boolean inTopBar = false;
            for (android.view.ViewParent p = focused.getParent(); p instanceof ViewGroup; p = p.getParent()) {
                if (group == null && isShelf(p)) group = (ViewGroup) p;
                if (p == topBar) inTopBar = true;
            }
            if (group == null && focused.getParent() instanceof ViewGroup) group = (ViewGroup) focused.getParent();
            if (group != null) next = finder.findNextFocus(group, focused, direction);
            if (next == null && inTopBar) next = finder.findNextFocus((ViewGroup) topBar, focused, direction);
        } else {
            next = nextInContent(home, focused, direction);
            // Reaching the top menu from the page always lands on the current tab.
            if (next != null && isInside(next, topBar) && !isInside(focused, topBar)) {
                View current = focusTargets.get("tab:" + tab);
                if (current != null) next = current;
            }
            // Arriving at a strip of chips (the Library's parts): land on the chosen one, not the nearest.
            if (next != null && next.getParent() instanceof View) {
                View strip = (View) next.getParent();
                Object chosen = strip.getTag(R.id.selected_chip);
                if (chosen instanceof View && focused.getParent() != strip) next = (View) chosen;
            }
            // Whatever the page looks like, Up with nothing above ends at the top menu. Never a dead end.
            if (next == null && direction == View.FOCUS_UP && !isInside(focused, topBar)) {
                View current = focusTargets.get("tab:" + tab);
                if (current != null && current.isShown()) next = current;
            }
        }
        if (next != null && next != focused) next.requestFocus();
        return true;
    }

    /** Names a focusable view so {@link #render} can return focus to it after rebuilding. */
    <T extends View> T focusKey(T v, String key) {
        v.setTag(R.id.focus_key, key);
        focusTargets.put(key, v);
        return v;
    }

    /**
     * Glides the focused view to its resting place: a little before the middle of its
     * shelf, and its shelf a little above the middle of the page. Works for the home
     * screen and for any page above it. Anything in a page's top zone (the banner, a
     * details header) scrolls that page back to the top instead.
     */
    void reveal(View v) {
        ScrollView page = null;
        HorizontalScrollView shelf = null;
        for (android.view.ViewParent p = v.getParent(); p != null; p = p.getParent()) {
            if (shelf == null && p instanceof HorizontalScrollView) shelf = (HorizontalScrollView) p;
            if (p instanceof ScrollView) { page = (ScrollView) p; break; }
        }
        // A strip fixed above a list (the add-ons over the sources, on a TV) scrolls sideways with no page around it.
        boolean onHome = page != null && page == scroll;
        if (onHome) setHeroCollapsed(false);

        android.graphics.Rect r = new android.graphics.Rect();
        if (shelf != null && shelf.getChildCount() > 0) {
            v.getDrawingRect(r);
            shelf.offsetDescendantRectToMyCoords(v, r);
            int visible = shelf.getWidth() - shelf.getPaddingLeft() - shelf.getPaddingRight();
            Motion.glideX(shelf, r.centerX() - shelf.getPaddingLeft() - (int) (visible * Motion.PIVOT));
            growRow(shelf, v);
        }
        if (page == null) return;
        v.getDrawingRect(r);
        page.offsetDescendantRectToMyCoords(v, r);
        Object zone = page.getTag(R.id.top_zone);
        int topZone = onHome ? heroHeightPx : zone instanceof Integer ? (Integer) zone : 0;
        int y = r.bottom <= topZone ? 0 : r.centerY() - (int) (page.getHeight() * Motion.PIVOT);
        Motion.glideY(page, y);
        if (onHome && y <= 0) setTopBarVisible(true);
    }

    /** TV on-screen keyboards only open on request; do it whenever a text box is selected. */
    void keyboardOnSelect(EditText box) {
        box.setOnClickListener(v -> showKeyboard(box));
        // Insets held back while typing are applied once the box is let go.
        box.setOnFocusChangeListener((v, has) -> { if (!has && insetsWaiting) root.post(root::requestApplyInsets); });
        box.setOnKeyListener((v, code, e) -> {
            boolean select = code == android.view.KeyEvent.KEYCODE_DPAD_CENTER || code == android.view.KeyEvent.KEYCODE_ENTER
                    || code == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER || code == android.view.KeyEvent.KEYCODE_BUTTON_A;
            if (select && e.getAction() == android.view.KeyEvent.ACTION_UP) { showKeyboard(box); return true; }
            return false;
        });
    }

    /** Phone TV's own keyboard, when the TV's doesn't come up. Kept so it is never opened twice. */
    private android.app.Dialog ownKeys;

    private void showKeyboard(final EditText box) {
        box.requestFocus();
        final android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        final boolean[] up = {false};
        // Asked for outright, not as a hint: on a wide screen a keyboard is allowed to ignore a hint, and on a TV it does.
        boolean asked = imm != null && imm.showSoftInput(box, 0, new android.os.ResultReceiver(main) {
            @Override protected void onReceiveResult(int result, android.os.Bundle data) {
                up[0] = result == android.view.inputmethod.InputMethodManager.RESULT_SHOWN || result == android.view.inputmethod.InputMethodManager.RESULT_UNCHANGED_SHOWN;
            }
        });
        if (!tvDevice) return;
        main.postDelayed(() -> { if (!up[0] && box.isAttachedToWindow() && box.hasFocus()) typeHere(box); }, asked ? 900 : 0);
    }

    void typeHere(EditText box) {
        if (isFinishing() || ownKeys != null && ownKeys.isShowing()) return;
        ownKeys = TvKeys.open(this, box);
    }

    private boolean isTvDevice() {
        android.app.UiModeManager ui = (android.app.UiModeManager) getSystemService(UI_MODE_SERVICE);
        android.content.pm.PackageManager pm = getPackageManager();
        return (ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION)
                || pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
                || pm.hasSystemFeature("amazon.hardware.fire_tv");
    }

    /** Amazon's boxes and sticks: their Settings menus are laid out differently from Android TV and Google TV. */
    boolean isFireTv() {
        return getPackageManager().hasSystemFeature("amazon.hardware.fire_tv") || "Amazon".equalsIgnoreCase(Build.MANUFACTURER);
    }

    boolean isDefaultHome() {
        android.content.pm.ResolveInfo home = getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        return home != null && home.activityInfo != null && getPackageName().equals(home.activityInfo.packageName);
    }

    boolean homeKeeperEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        // Android writes the service's name in full; some TV builds write it short ("package/.Service").
        return enabled.contains(getPackageName() + "/" + HomeKeeperService.class.getName())
                || enabled.contains(getPackageName() + "/." + HomeKeeperService.class.getSimpleName());
    }

    /**
     * Android 13 and later hold back some settings, Accessibility among them, from an app that
     * was installed from a file instead of a store. The system's own screen then asks "Use Phone
     * TV home?" and, on a TV, does nothing when OK is pressed. True when this install is held back.
     */
    boolean restrictedSettings() {
        if (Build.VERSION.SDK_INT < 33) return false;
        try {
            android.app.AppOpsManager ops = (android.app.AppOpsManager) getSystemService(APP_OPS_SERVICE);
            int mode = ops.unsafeCheckOpNoThrow("android:access_restricted_settings", android.os.Process.myUid(), getPackageName());
            return mode == android.app.AppOpsManager.MODE_ERRORED || mode == android.app.AppOpsManager.MODE_IGNORED;
        } catch (RuntimeException unknownHere) {
            return false;
        }
    }

    // ------------------------------------------------------------ Home button setup on the TV itself

    /** Phone TV may switch its own Home button service on: given once by the on-device setup. */
    private boolean maySetSecure() {
        return checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Puts the Home button service back when the TV has dropped it (an update of the app or of
     * the TV can), for a viewer who set it up and hasn't switched it off in Settings since.
     */
    private void keepKeeperOn() {
        if (!prefs.keeperWanted() || homeKeeperEnabled() || !maySetSecure()) return;
        try {
            String service = new android.content.ComponentName(this, HomeKeeperService.class).flattenToString();
            String now = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            Settings.Secure.putString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, SelfSetup.withService(now, service));
            Settings.Secure.putInt(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (RuntimeException refused) { /* the TV took the permission back; Settings shows it as off */ }
    }

    /** Settings › Home screen › Set up on this TV: the steps, and the ways to start. */
    void selfSetup() {
        if (!SelfSetup.available()) { explainHomeKeeper(); return; }
        final Intent developer = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
        boolean pairing = Build.VERSION.SDK_INT >= 30;
        showNotice(getString(R.string.self_setup_title), getString(pairing ? R.string.self_setup_body : R.string.self_setup_body_old),
                new String[]{getString(R.string.self_setup_try), getString(R.string.self_setup_phone), getString(R.string.self_setup_developer), getString(R.string.close)},
                new Runnable[]{() -> runSelfSetup(0, null), this::setupFromBrowser,
                        () -> { if (developer.resolveActivity(getPackageManager()) == null || !startSafely(developer)) toast(getString(R.string.self_setup_no_developer)); }, null});
    }

    private boolean selfSetupRunning;

    /** Runs the setup in the background and says how it went, here or over whatever is on screen. */
    void runSelfSetup(final int pairPort, final String pairCode) {
        if (selfSetupRunning) return;
        selfSetupRunning = true;
        toast(getString(R.string.self_setup_working));
        new Thread(() -> {
            final String said = SelfSetup.run(this, pairPort, pairCode, step -> {
                if ("allow-on-tv".equals(step)) main.post(() -> toast(getString(R.string.self_setup_allow)));
            });
            main.post(() -> {
                selfSetupRunning = false;
                if (said == null) {
                    prefs.setKeeperWanted(true);
                    keeperAsked = false;
                    Said.say(this, R.string.keeper_now_on);
                    if (overlay instanceof SettingsScreen) overlay.rebuild();
                } else if (SelfSetup.NEEDS_CODE.equals(said)) {
                    showNotice(getString(R.string.self_setup_title), getString(R.string.self_setup_needs_code),
                            new String[]{getString(R.string.self_setup_phone), getString(R.string.close)}, new Runnable[]{this::setupFromBrowser, null});
                } else {
                    Said.say(this, getString(R.string.self_setup_failed, said));
                    if (hasWindowFocus()) showNotice(getString(R.string.self_setup_title), getString(R.string.self_setup_failed, said), new String[]{getString(R.string.close)}, new Runnable[]{null});
                }
            });
        }, "phonetv-self-setup").start();
    }

    /** Set when the Accessibility screen was opened from here, so coming back without the service on can be explained. */
    private boolean keeperAsked;

    /** Back from the system's screen with the service still off: say why, and the ways round it. */
    private void keeperDidNotTurnOn() {
        String pkg = getPackageName();
        String allow = "adb shell appops set " + pkg + " ACCESS_RESTRICTED_SETTINGS allow";
        String direct = "adb shell settings put secure enabled_accessibility_services " + pkg + "/" + HomeKeeperService.class.getName()
                + "\nadb shell settings put secure accessibility_enabled 1";
        final Intent info = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
        AlertDialog.Builder b = new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.keeper_blocked_title)
                .setView(dialogForm(dialogText(getString(restrictedSettings() ? R.string.keeper_blocked_body : R.string.keeper_blocked_maybe)), dialogText(allow), dialogText(getString(R.string.keeper_blocked_or)), dialogText(direct)))
                .setNegativeButton(R.string.close, null);
        if (info.resolveActivity(getPackageManager()) != null) b.setPositiveButton(R.string.keeper_app_info, (d, w) -> startSafely(info));
        if (SelfSetup.available()) b.setNeutralButton(R.string.self_setup_title, (d, w) -> selfSetup());
        else b.setNeutralButton(R.string.keeper_open_settings, (d, w) -> openAccessibility());
        b.show();
    }

    /**
     * Settings › System › Check this device: measures, then shows what it found and what it
     * would set. In "adjust" mode it sets it too; otherwise the viewer can apply it from the
     * report, or just read it.
     */
    void checkDevice(Runnable after) { checkDevice(after, prefs.deviceCheckMode() == DeviceCheck.ADJUST); }

    /** As above; {@code adjust} says whether what it suggests is set straight away (the set-up guide does). */
    void checkDevice(Runnable after, final boolean adjust) {
        final TextView body = dialogText(getString(R.string.device_checking));
        final AlertDialog d = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.set_device_check).setView(dialogForm(body))
                .setNeutralButton(R.string.device_check_use, null)
                .setPositiveButton(R.string.close, null).create();
        d.show();
        final android.widget.Button use = d.getButton(AlertDialog.BUTTON_NEUTRAL);
        use.setVisibility(View.GONE); // until there's something to use
        io.execute(() -> {
            final DeviceCheck.Result r = DeviceCheck.run(this);
            main.post(() -> {
                if (!d.isShowing()) return;
                if (adjust) { DeviceCheck.apply(this, prefs, r); if (after != null) after.run(); }
                body.setText(deviceReport(r, adjust));
                if (!adjust) {
                    use.setVisibility(View.VISIBLE);
                    use.setOnClickListener(v -> {
                        DeviceCheck.apply(this, prefs, r);
                        toast(getString(R.string.device_check_applied));
                        d.dismiss();
                        if (after != null) after.run();
                    });
                }
            });
        });
    }

    private String deviceReport(DeviceCheck.Result r, boolean applied) {
        StringBuilder b = new StringBuilder();
        b.append(getString(R.string.device_latency, r.latencyMs < 0 ? getString(R.string.device_unreachable) : r.latencyMs + " ms")).append('\n');
        b.append(getString(R.string.device_speed, r.mbps < 0 ? getString(R.string.device_unreachable) : String.format(Locale.getDefault(), "%.1f Mbps", r.mbps))).append('\n');
        b.append(getString(R.string.device_space, r.freeMb >= 1024 ? String.format(Locale.getDefault(), "%.1f GB", r.freeMb / 1024f) : r.freeMb + " MB",
                r.totalMb >= 1024 ? String.format(Locale.getDefault(), "%.0f GB", r.totalMb / 1024f) : r.totalMb + " MB")).append('\n');
        b.append(getString(R.string.device_memory, r.memoryClassMb, getString(r.lowRam ? R.string.device_memory_low : R.string.device_memory_ok))).append("\n\n");
        b.append(getString(applied ? R.string.device_set_to : R.string.device_suggests)).append('\n');
        b.append("• ").append(getString(R.string.device_quality, r.quality == 0 ? getString(R.string.quality_any) : r.quality + "p")).append('\n');
        b.append("• ").append(getString(R.string.device_buffering, getString(r.fastBuffering == Prefs.FAST_ALWAYS ? R.string.device_buffering_always : R.string.device_buffering_auto), r.connections)).append('\n');
        b.append("• ").append(getString(R.string.device_pictures, r.pictureMb >= 1000 ? (r.pictureMb / 1000) + " GB" : r.pictureMb + " MB")).append('\n');
        b.append("• ").append(getString(r.fullColour ? R.string.picture_colour_full : R.string.picture_colour_light));
        return b.toString();
    }

    private int episodesInARow;

    /** After the player: another source, or the next episode, on a fresh sources page. */
    private void afterPlayer(Intent data, int resultCode, MediaItem watched) {
        // Another source, or another episode: the old sources page gives way to the new one.
        while (overlay instanceof StreamScreen) closeOverlay();
        MediaItem m = watched != null && watched.id.equals(data.getStringExtra(PlayerActivity.X_ID)) ? watched
                : MediaItem.catalog(data.getStringExtra(PlayerActivity.X_ID), data.getStringExtra(PlayerActivity.X_TYPE),
                data.getStringExtra(PlayerActivity.X_TITLE), "");
        // Asked for another source: show the list. (Auto-play would only pick the same one again.)
        showStreams(m, data.getStringExtra(PlayerActivity.X_EPISODE), resultCode != PlayerActivity.RESULT_OTHER_SOURCE);
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (images != null) images.trim(level);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == LiveTv.REQUEST_LIVE) {
            renderPreservingScroll(); // what was watched last moved to the front
            if (resultCode == PlayerActivity.RESULT_HOME) { goHome(); focusFirstRow(); }
            return;
        }
        if (requestCode == REQUEST_PLAYER) {
            sceneAfterPlayer(data);
            renderPreservingScroll(); // Continue watching changed
            for (Overlay page : pages) if (page instanceof DetailsScreen) ((DetailsScreen) page).refreshScenes(); // a scene may have been saved
            if (resultCode == PlayerActivity.RESULT_HOME) { plexInPlayer = null; playerItem = null; goHome(); focusFirstRow(); return; }
            MediaItem fromPlex = plexInPlayer, watched = playerItem;
            plexInPlayer = null;
            playerItem = null;
            if (fromPlex != null) {
                // Played from Plex: the row should show the new position; a failed play can go to the Plex app.
                main.postDelayed(this::refreshPlex, 1_500);
                if (resultCode == PlayerActivity.RESULT_OTHER_SOURCE) { openPlexApp(fromPlex); return; }
                if (data != null && resultCode == PlayerActivity.RESULT_NEXT) {
                    String onServer = data.getStringExtra(PlayerActivity.X_PLEX_NEXT), inCatalog = data.getStringExtra(PlayerActivity.X_EPISODE);
                    if (onServer != null) {
                        // The server has the next one: carry straight on from there.
                        MediaItem next = new MediaItem(MediaItem.Source.PLEX);
                        next.id = onServer;
                        next.type = "episode";
                        next.title = fromPlex.title;
                        next.subtitle = data.getStringExtra(PlayerActivity.X_LABEL) == null ? "" : data.getStringExtra(PlayerActivity.X_LABEL);
                        next.posterRef = fromPlex.posterRef;
                        next.backdropRef = fromPlex.backdropRef;
                        next.plexBaseUri = fromPlex.plexBaseUri;
                        next.plexToken = fromPlex.plexToken;
                        next.plexMachineId = fromPlex.plexMachineId;
                        playPlexHere(next);
                        return;
                    }
                    if (inCatalog != null && inCatalog.startsWith("tt")) {
                        // The server stops here but the show doesn't: the rest comes from the catalog.
                        MediaItem show = MediaItem.catalog(data.getStringExtra(PlayerActivity.X_ID), "series", data.getStringExtra(PlayerActivity.X_TITLE), "");
                        if (hasStreamAddon()) showStreams(show, inCatalog, true); else showDetails(show);
                        return;
                    }
                }
                if (data == null || resultCode != PlayerActivity.RESULT_OPEN_TITLE) { returnToTitle(fromPlex); return; }
                // A suggestion was picked while a Plex title played: handled just below, like any other.
            }
            if (data != null && resultCode == PlayerActivity.RESULT_OPEN_TITLE) {
                // Chosen from the player's suggestions: straight to that title's page.
                while (overlay instanceof StreamScreen) closeOverlay();
                showDetails(MediaItem.catalog(data.getStringExtra(PlayerActivity.X_OPEN_ID), data.getStringExtra(PlayerActivity.X_OPEN_TYPE),
                        data.getStringExtra(PlayerActivity.X_OPEN_TITLE), ""));
                return;
            }
            if (data == null || (resultCode != PlayerActivity.RESULT_NEXT && resultCode != PlayerActivity.RESULT_OTHER_SOURCE)) {
                // Back out of the player lands on the title's own page, wherever playback was started from.
                if (watched != null) returnToTitle(watched);
                return;
            }
            // Episodes playing one after another by themselves: now and then ask whether anyone's still there.
            if (resultCode == PlayerActivity.RESULT_NEXT && data.getBooleanExtra(PlayerActivity.X_BY_ITSELF, false)) episodesInARow++;
            else episodesInARow = 0;
            int ask = prefs.stillWatchingAfter();
            if (ask > 0 && episodesInARow >= ask) {
                final int played = episodesInARow;
                episodesInARow = 0;
                final Intent next = data;
                final MediaItem was = watched;
                showNotice(getString(R.string.still_title), getString(R.string.still_body, played),
                        new String[]{getString(R.string.still_yes), getString(R.string.still_no)},
                        new Runnable[]{() -> afterPlayer(next, resultCode, was), () -> { if (was != null) returnToTitle(was); }});
                return;
            }
            afterPlayer(data, resultCode, watched);
            return;
        }
        if (requestCode == REQUEST_VOICE) {
            java.util.ArrayList<String> heard = resultCode == RESULT_OK && data != null
                    ? data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS) : null;
            if (heard != null && !heard.isEmpty()) {
                // Said in Discover: a title or an actor. Said anywhere else: an app, a title or an actor.
                if (tab == TAB_DISCOVER) discoverQuery = heard.get(0); else { appFilter = heard.get(0); tab = TAB_APPS; }
                render();
            }
            return;
        }
        if (requestCode == REQUEST_LOCAL_FOLDER) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri tree = data.getData();
                // Kept across restarts, so the folder is asked for once.
                try { getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (SecurityException ignored) { /* this session only */ }
                prefs.setLocalFolder(tree.toString());
                localVideos();
            }
            return;
        }
        if (requestCode == REQUEST_BACKUP_SAVE || requestCode == REQUEST_BACKUP_OPEN) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                if (requestCode == REQUEST_BACKUP_SAVE) writeSetup(data.getData()); else readSetup(data.getData());
            }
            return;
        }
        if (requestCode != REQUEST_TILE_IMAGE || tileImageTarget == null) return;
        String pkg = tileImageTarget;
        tileImageTarget = null;
        if (resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri picked = data.getData();
            io.execute(() -> {
                boolean ok = tileArt.saveCustomImage(pkg, picked);
                main.post(() -> { if (ok) renderPreservingScroll(); else toast(getString(R.string.open_failed, picked.getLastPathSegment())); });
            });
        }
    }

    // ================================================================ setup backup

    /**
     * Saves the Library (titles, actors, history) and the settings to a file the user picks:
     * Google Drive, Downloads, a USB stick. Opening that file on another device with
     * "Restore setup" brings everything across. Sign-ins and the Plex link stay behind:
     * the file holds no tokens, so it is safe to keep in a shared folder.
     */
    /**
     * Uninstalling, with the choice put plainly: keep what was saved, for a later reinstall,
     * or remove it with the app. Android asks for the last word either way.
     */
    void offerUninstall() {
        boolean systemAsks = Build.VERSION.SDK_INT >= 29; // its uninstall box has "Keep app data" from Android 10
        showNotice(getString(R.string.uninstall_title), getString(systemAsks ? R.string.uninstall_body : R.string.uninstall_body_old),
                new String[]{getString(R.string.uninstall_keep), getString(R.string.uninstall_erase), getString(R.string.cancel)},
                new Runnable[]{() -> uninstall(true), () -> uninstall(false), null});
    }

    private void uninstall(boolean keep) {
        if (keep && Build.VERSION.SDK_INT < 29) {
            // This Android can't keep an app's data through an uninstall: a file is the way to carry it over.
            showNotice(getString(R.string.uninstall_keep), getString(R.string.uninstall_save_first),
                    new String[]{getString(R.string.set_setup_save), getString(R.string.cancel)}, new Runnable[]{this::saveSetup, null});
            return;
        }
        toast(getString(keep ? R.string.uninstall_tick : R.string.uninstall_untick));
        Intent remove = new Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:" + getPackageName()));
        if (!startSafely(remove)) {
            Intent info = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
            if (!startSafely(info)) toast(getString(R.string.keeper_no_settings));
        }
    }

    /** Back to how it was on first install: library, history, sign-ins, add-ons and settings all gone. */
    void offerEraseEverything() {
        showNotice(getString(R.string.erase_title), getString(R.string.erase_body),
                new String[]{getString(R.string.erase_do), getString(R.string.cancel)},
                new Runnable[]{() -> {
                    household.leave();
                    erasing = true;
                    Keep.forget(this);
                    ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).clearApplicationUserData();
                }, null});
    }

    // ------------------------------------------------------------ the setup in Google Drive

    private GoogleDrive.Code driveCode;

    /** The setup as Drive keeps it: everything a Wi-Fi transfer carries, less this device's own Google details. */
    private String setupForDrive() throws JSONException {
        JSONObject setup = new JSONObject(setupJson());
        JSONObject settings = setup.optJSONObject("settings");
        if (settings != null) {
            List<String> mine = new ArrayList<>();
            for (java.util.Iterator<String> k = settings.keys(); k.hasNext(); ) { String key = k.next(); if (GoogleDrive.mine(key)) mine.add(key); }
            for (String key : mine) settings.remove(key);
        }
        return setup.toString();
    }

    /** Settings › System › Your setup › Google Drive: set it up, sign in, then save or load. */
    void googleDrive() {
        final GoogleDrive drive = new GoogleDrive(prefs);
        if (!drive.hasClient()) { editDriveClient(drive, this::googleDrive); return; }
        if (!drive.signedIn()) { signInDrive(drive); return; }
        long at = drive.savedAt();
        String when = at == 0 ? getString(R.string.drive_never) : getString(R.string.drive_saved_at, android.text.format.DateUtils.getRelativeTimeSpanString(at));
        String[] lines = {getString(R.string.drive_save), getString(R.string.drive_load), getString(R.string.drive_client), getString(R.string.drive_sign_out)};
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(getString(R.string.drive_title) + " · " + when)
                .setItems(lines, (d, which) -> {
                    if (which == 0) driveSave(drive);
                    else if (which == 1) driveLoad(drive);
                    else if (which == 2) editDriveClient(drive, null);
                    else { drive.signOut(); toast(getString(R.string.drive_signed_out)); if (overlay instanceof SettingsScreen) overlay.rebuild(); }
                })
                .setNegativeButton(R.string.close, null).show();
    }

    private void editDriveClient(GoogleDrive drive, Runnable then) {
        askText(R.string.drive_client_id, R.string.drive_client_help, drive.clientId(), id -> {
            if (id.trim().isEmpty()) return;
            askText(R.string.drive_client_secret, R.string.drive_secret_help, drive.clientSecret(), secret -> {
                drive.setClient(id, secret);
                if (then != null && drive.hasClient()) then.run();
            });
        });
    }

    private void signInDrive(final GoogleDrive drive) {
        final TextView help = dialogText(getString(R.string.drive_signin_help));
        final TextView code = dialogText(getString(R.string.plex_link_waiting));
        code.setTextColor(Ui.TEXT);
        code.setTextSize(30);
        code.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        code.setGravity(Gravity.CENTER);
        final ImageView qr = new ImageView(this);
        qr.setBackgroundColor(0xFFFFFFFF);
        qr.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
        qr.setVisibility(View.GONE);
        LinearLayout qrRow = new LinearLayout(this);
        qrRow.setGravity(Gravity.CENTER);
        qrRow.addView(qr, new LinearLayout.LayoutParams(ui.dp(164), ui.dp(164)));
        final AlertDialog dialog = new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.drive_signin_title)
                .setView(dialogForm(help, code, qrRow))
                .setNegativeButton(R.string.plex_cancel_link, (d, w) -> driveCode = null).create();
        dialog.setOnDismissListener(d -> driveCode = null);
        dialog.show();
        new Thread(() -> {
            final GoogleDrive.Code c;
            try { c = drive.startSignIn(); }
            catch (IOException | JSONException e) {
                final String reason = CatalogRepository.describe(e);
                main.post(() -> { dialog.dismiss(); toast(getString(R.string.drive_failed, reason)); });
                return;
            }
            driveCode = c;
            main.post(() -> {
                code.setText(c.user);
                help.setText(getString(R.string.drive_signin_at, c.page.replace("https://", "")));
                android.graphics.Bitmap bmp = QrCode.of(c.page, ui.dp(200));
                if (bmp != null) { qr.setImageBitmap(bmp); qr.setVisibility(View.VISIBLE); }
            });
            try {
                while (driveCode == c) {
                    Thread.sleep(c.intervalSec * 1000L);
                    if (driveCode != c) return;
                    boolean done;
                    try { done = drive.pollSignIn(c); }
                    catch (GoogleDrive.Ended e) { throw e; }
                    catch (IOException | JSONException e) { continue; }
                    if (!done) continue;
                    main.post(() -> {
                        if (dialog.isShowing()) dialog.dismiss();
                        toast(getString(R.string.drive_signed_in));
                        if (overlay instanceof SettingsScreen) overlay.rebuild();
                        googleDrive();
                    });
                    return;
                }
            } catch (GoogleDrive.Ended e) {
                final String why = e.getMessage();
                main.post(() -> { if (dialog.isShowing()) dialog.dismiss(); toast(getString(R.string.drive_failed, "expired".equals(why) ? getString(R.string.trakt_signin_expired) : why)); });
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "phonetv-drive-signin").start();
    }

    private void driveSave(final GoogleDrive drive) {
        final String json;
        try { json = setupForDrive(); }
        catch (JSONException e) { toast(getString(R.string.setup_failed, e.getMessage())); return; }
        toast(getString(R.string.drive_saving));
        io.execute(() -> {
            String problem = null;
            try { drive.save(json); } catch (IOException | JSONException | RuntimeException e) { problem = CatalogRepository.describe(e); }
            final String p = problem;
            main.post(() -> {
                toast(p == null ? getString(R.string.drive_saved) : getString(R.string.drive_failed, p));
                if (overlay instanceof SettingsScreen) overlay.rebuild();
            });
        });
    }

    private void driveLoad(final GoogleDrive drive) {
        toast(getString(R.string.drive_loading));
        io.execute(() -> {
            String text = null, problem = null;
            try { text = drive.load(); } catch (IOException | JSONException | RuntimeException e) { problem = CatalogRepository.describe(e); }
            final String got = text, p = problem;
            main.post(() -> {
                if (p != null) { toast(getString(R.string.drive_failed, p)); return; }
                if (got == null) { toast(getString(R.string.drive_empty)); return; }
                // The loaded settings replace this device's; its own Google sign-in is put back after.
                String[] kept = drive.keep();
                applySetup(got);
                drive.putBack(kept);
            });
        });
    }

    void saveSetup() {
        Intent pick = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "PhoneTV-setup.json");
        try { startActivityForResult(pick, REQUEST_BACKUP_SAVE); }
        catch (android.content.ActivityNotFoundException e) { toast(getString(R.string.setup_no_picker)); }
    }

    void restoreSetup() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"});
        try { startActivityForResult(pick, REQUEST_BACKUP_OPEN); }
        catch (android.content.ActivityNotFoundException e) { toast(getString(R.string.setup_no_picker)); }
    }

    /** The whole setup as one JSON text: settings (no sign-ins) and the Library. */
    // ---- the optional account: settings and history that follow a person

    private boolean accountBusy;
    private long accountTried;

    /**
     * Brings this device and the account's copy together: history, add-ons and Live TV that
     * another device added or removed is done here too, and then this device's copy is sent
     * up. How this device looks and plays is its own and is never touched.
     *
     * @param said whether to say how it went (a press on a button) or stay quiet (in the background)
     */
    void accountSync(final boolean said) {
        final Account account = Account.of(this);
        if (!account.signedIn() || accountBusy) return;
        final Iptv tv = Iptv.of(this);
        if (account.listIsSomeoneElses()) {
            if (library.isEmpty() && Progress.of(this).isEmpty() && Addons.of(this).all().isEmpty() && !tv.any()) account.listIsOurs();
            else { if (said) whoseList(account); return; } // never in the background: it is a question
        }
        if (account.firstTime()) { library.forgetRemovals(); Progress.of(this).forgetRemovals(); }
        if (said) account.agree();
        accountBusy = true;
        accountTried = System.currentTimeMillis();
        final String shownBefore = accountShows();
        new Thread(() -> {
            String problem = null;
            try {
                final boolean news = account.sync(this, prefs, new Account.Playlists() {
                    @Override public JSONArray all() { return tv.exportKept(); }
                    @Override public void add(JSONObject o) { tv.add(Iptv.Source.of(o)); }
                    @Override public void remove(JSONObject o) { tv.remove(o.optString("id")); }
                }, BuildConfig.VERSION_NAME, work -> {
                    java.util.concurrent.FutureTask<Void> t = new java.util.concurrent.FutureTask<>(() -> { work.run(); return null; });
                    main.post(t);
                    t.get(20, java.util.concurrent.TimeUnit.SECONDS);
                });
                // The other device writes to the account often, mostly with nothing this page shows any different.
                if (news) main.post(() -> {
                    if (isFinishing() || isDestroyed() || shownBefore.equals(accountShows())) return;
                    renderPreservingScroll();
                    rebuildPages(false);
                });
            } catch (Account.Refused e) {
                problem = e.status == 401 || e.status == 400 || e.status == 403 ? getString(R.string.account_ended) : getString(R.string.account_sync_failed, e.getMessage());
            } catch (IOException | JSONException e) {
                problem = getString(R.string.account_sync_failed, String.valueOf(e.getMessage()));
            } catch (Exception e) {
                problem = getString(R.string.account_sync_failed, String.valueOf(e.getMessage()));
            }
            final String told = problem;
            main.post(() -> {
                accountBusy = false;
                final Runnable then = accountReady;
                accountReady = null;
                if (said) toast(told == null ? getString(R.string.account_synced) : told);
                if (then != null && told == null) then.run();
                if (said && overlay instanceof SettingsScreen) overlay.rebuild();
            });
        }, "phonetv-account").start();
    }

    /** Someone else's list is on this device: ask before it goes into the account that just signed in. */
    private void whoseList(final Account account) {
        showNotice(getString(R.string.account_whose), getString(R.string.account_whose_about, account.name()),
                new String[]{getString(R.string.account_whose_mine), getString(R.string.account_whose_both)},
                new Runnable[]{() -> {
                    library.startOver();
                    Progress.of(this).startOver();
                    for (Addons.Addon one : new ArrayList<>(Addons.of(this).all())) Addons.of(this).remove(one);
                    for (Iptv.Source one : Iptv.of(this).sources()) Iptv.of(this).remove(one.id);
                    account.listIsOurs();
                    render();
                    accountSync(true);
                }, () -> { library.forgetRemovals(); Progress.of(this).forgetRemovals(); account.listIsOurs(); accountSync(true); }});
    }

    /** Everything an account can change that is on show here. */
    private String accountShows() {
        StringBuilder s = new StringBuilder(library.face()).append(Progress.of(this).face());
        for (Addons.Addon a : Addons.of(this).all()) s.append(a.base).append('\n');
        Iptv tv = Iptv.of(this);
        for (Iptv.Source one : tv.sources()) s.append(one.id).append('\n');
        try { s.append(prefs.exportForAccount()); } catch (JSONException e) { /* then only the rest is compared */ }
        return s.toString();
    }

    /** In the background, and not more then once every few minutes. */
    private void accountSyncQuietly() {
        if (Account.of(this).signedIn() && System.currentTimeMillis() - accountTried > 5 * 60_000L) accountSync(false);
    }

    /** Create an account, or sign in to one, with a username and a password typed here. */
    void accountForm(final boolean fresh) { accountForm(fresh, ""); }

    /** What to do once an account that was just signed in to has been brought in, for the guide. */
    Runnable accountReady;

    /** @param typed the username to start with, so a slip in the password doesn't mean typing it all again */
    private void accountForm(final boolean fresh, String typed) {
        final EditText name = new EditText(this), pass = new EditText(this), again = new EditText(this);
        name.setText(typed);
        name.setSingleLine(true);
        name.setHint(R.string.account_name_hint);
        name.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        pass.setSingleLine(true);
        pass.setHint(R.string.account_pass_hint);
        pass.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyboardOnSelect(name);
        keyboardOnSelect(pass);
        // Asked for twice when it is new: there is no email to reset it by, so a typo would lock them out.
        again.setSingleLine(true);
        again.setHint(R.string.account_pass_again_hint);
        again.setInputType(pass.getInputType());
        again.setVisibility(fresh ? View.VISIBLE : View.GONE);
        keyboardOnSelect(again);
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(fresh ? R.string.account_create : R.string.account_sign_in)
                .setView(dialogForm(dialogText(getString(fresh ? R.string.account_create_about : R.string.account_sign_in_about)), name, pass, again))
                .setPositiveButton(fresh ? R.string.account_create : R.string.account_sign_in, (d, w) -> {
                    final String n = name.getText().toString().trim(), p = pass.getText().toString();
                    if (!Account.goodName(n)) { toast(getString(R.string.account_bad_name)); accountForm(fresh, n); return; }
                    if (!Account.goodPassword(p)) { toast(getString(R.string.account_bad_pass)); accountForm(fresh, n); return; }
                    if (fresh && !p.equals(again.getText().toString())) { toast(getString(R.string.account_pass_differ)); accountForm(true, n); return; }
                    toast(getString(R.string.account_working));
                    new Thread(() -> {
                        String problem = null;
                        try {
                            if (fresh) Account.of(this).create(n, p); else Account.of(this).signIn(n, p);
                        } catch (Account.Refused e) {
                            problem = "user_already_exists".equals(e.code) ? getString(R.string.account_name_taken)
                                    : "invalid_credentials".equals(e.code) ? getString(R.string.account_wrong)
                                    : e.status == 429 ? getString(R.string.account_slow_down)
                                    : getString(R.string.account_sync_failed, e.getMessage());
                        } catch (IOException | JSONException e) {
                            problem = getString(R.string.account_sync_failed, String.valueOf(e.getMessage()));
                        }
                        final String told = problem;
                        main.post(() -> {
                            if (told != null) { toast(told); if (!isFinishing()) accountForm(fresh, n); return; }
                            if (overlay instanceof SettingsScreen) overlay.rebuild();
                            accountSync(true);
                        });
                    }, "phonetv-account").start();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /**
     * Sign in on a phone and this device follows: a code and a picture of it for the
     * phone's camera, and a wait while the phone signs in (with Google, or a username)
     * and says yes.
     */
    void accountByPhone() { accountByPhone(false); }

    /** @param first from the guide: typing here instead, or making an account here, is offered beside it */
    void accountByPhone(final boolean first) {
        toast(getString(R.string.account_working));
        new Thread(() -> {
            final Account.Link link;
            try { link = Account.of(this).startLink(); }
            catch (IOException | JSONException e) { main.post(() -> toast(getString(R.string.account_sync_failed, String.valueOf(e.getMessage())))); return; }
            main.post(() -> {
                LinearLayout qrRow = new LinearLayout(this);
                qrRow.setGravity(Gravity.CENTER);
                android.graphics.Bitmap code = QrCode.of(link.page(), ui.dp(200));
                if (code != null) {
                    ImageView qr = new ImageView(this);
                    qr.setImageBitmap(code);
                    qr.setContentDescription(getString(R.string.share_qr_label));
                    qrRow.addView(qr, new LinearLayout.LayoutParams(ui.dp(200), ui.dp(200)));
                }
                TextView shown = dialogText(link.code.substring(0, 4) + " " + link.code.substring(4));
                shown.setTextSize(26);
                shown.setGravity(Gravity.CENTER);
                shown.setLetterSpacing(0.12f);
                final boolean[] open = {true};
                AlertDialog.Builder b = new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.account_phone_title)
                        .setView(dialogForm(dialogText(getString(R.string.account_phone_about)), qrRow, shown))
                        .setNegativeButton(R.string.cancel, null);
                if (first) b.setNeutralButton(R.string.account_here, (d, w) -> showNotice(getString(R.string.account_here), getString(R.string.account_here_about),
                        new String[]{getString(R.string.account_sign_in), getString(R.string.account_create), getString(R.string.cancel)},
                        new Runnable[]{() -> accountForm(false), () -> accountForm(true), null}));
                final android.app.Dialog box = b.show();
                box.setOnDismissListener(x -> open[0] = false);
                new Thread(() -> {
                    long until = System.currentTimeMillis() + 14 * 60_000L;
                    boolean in = false;
                    while (open[0] && !in && System.currentTimeMillis() < until) {
                        try { Thread.sleep(3_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                        try { in = Account.of(this).finishLink(link); } catch (IOException | JSONException e) { /* try again in a moment */ }
                    }
                    final boolean done = in;
                    main.post(() -> {
                        if (open[0]) box.dismiss();
                        if (!done) return;
                        if (overlay instanceof SettingsScreen) overlay.rebuild();
                        accountSync(true);
                    });
                }, "phonetv-account-link").start();
            });
        }, "phonetv-account").start();
    }

    void accountSignOut() {
        new Thread(() -> { Account.of(this).signOut(); main.post(() -> { toast(getString(R.string.account_signed_out)); if (overlay instanceof SettingsScreen) overlay.rebuild(); }); }, "phonetv-account").start();
    }

    void accountDelete() {
        showNotice(getString(R.string.account_delete), getString(R.string.account_delete_about),
                new String[]{getString(R.string.cancel), getString(R.string.account_delete_yes)},
                new Runnable[]{null, () -> new Thread(() -> {
                    String problem = null;
                    try { Account.of(this).delete(); } catch (IOException | JSONException e) { problem = getString(R.string.account_sync_failed, String.valueOf(e.getMessage())); }
                    final String told = problem;
                    main.post(() -> { toast(told == null ? getString(R.string.account_deleted) : told); if (overlay instanceof SettingsScreen) overlay.rebuild(); });
                }, "phonetv-account").start()});
    }

    /**
     * Everything that makes this install the user's own: every setting, the add-on list, and
     * for each profile its library and where it stopped watching. Sign-ins are left out on
     * purpose (see Prefs): the other device signs in for itself.
     */
    String setupJson() throws JSONException {
        String current = Profiles.currentId(this);
        JSONArray others = new JSONArray();
        for (Profiles.Profile p : Profiles.all(this)) {
            if (p.id.equals(current)) continue;
            others.put(new JSONObject().put("id", p.id).put("name", p.name).put("color", p.color)
                    .put("library", new JSONObject(new Library(this, p.id).export()))
                    .put("progress", new JSONArray(Progress.forProfile(this, p.id).export()))
                    .put("scenes", new JSONObject(Scenes.forProfile(this, p.id).export())));
        }
        return new JSONObject().put("phoneTvSetup", 1).put("version", BuildConfig.VERSION_NAME)
                .put("settings", prefs.exportSettings()).put("library", new JSONObject(library.export()))
                .put("progress", new JSONArray(Progress.of(this).export()))
                .put("scenes", new JSONObject(Scenes.of(this).export()))
                .put("profiles", others)
                // Only the names of what was signed in, so the other device can say what to sign in to again.
                .put("signIns", new JSONArray().put(plex.isLinked() ? "Plex" : "").put(trakt.signedIn() ? "Trakt" : ""))
                .put("addons", Addons.of(this).exportList())
                .put("addonsOff", Addons.of(this).exportOff()).toString();
    }

    private void writeSetup(Uri to) {
        final String json;
        try {
            // A file can be copied, shared or left on a USB stick: sign-ins stay out of it. Sent
            // straight to another device with the code, a set-up carries them, so that device just works.
            JSONObject setup = new JSONObject(setupJson());
            JSONObject settings = setup.optJSONObject("settings");
            if (settings != null) {
                for (String key : Prefs.signIns(settings.keys())) settings.remove(key);
            }
            json = setup.toString();
        } catch (JSONException e) {
            toast(getString(R.string.setup_failed, e.getMessage()));
            return;
        }
        io.execute(() -> {
            String problem = null;
            // Some file providers (Android TV's among them) reject "wt"; plain "w" is the fallback.
            // Anything a provider throws is reported, never allowed to take the launcher down.
            try (java.io.OutputStream out = openForWriting(to)) {
                if (out == null) throw new IOException("no file");
                out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception e) { problem = String.valueOf(e.getMessage()); }
            final String p = problem;
            main.post(() -> toast(p == null ? getString(R.string.setup_saved, library.titleCount(), library.peopleCount()) : getString(R.string.setup_failed, p)));
        });
    }

    private void readSetup(Uri from) {
        io.execute(() -> {
            String text;
            try (java.io.InputStream in = getContentResolver().openInputStream(from)) {
                if (in == null) throw new IOException("no file");
                text = new String(Http.readAll(in), java.nio.charset.StandardCharsets.UTF_8);
            } catch (Exception e) {
                final String p = String.valueOf(e.getMessage());
                main.post(() -> toast(getString(R.string.setup_failed, p)));
                return;
            }
            main.post(() -> applySetup(text));
        });
    }

    private java.io.OutputStream openForWriting(Uri to) throws IOException {
        try { return getContentResolver().openOutputStream(to, "wt"); }
        catch (IllegalArgumentException | UnsupportedOperationException e) { return getContentResolver().openOutputStream(to, "w"); }
    }

    /** Puts a setup in place: settings replaced, Library merged. */
    void applySetup(String text) {
        int added;
        boolean joined = false;
        try {
            JSONObject o = new JSONObject(text);
            if (o.optInt("phoneTvSetup") != 1) { toast(getString(R.string.setup_not_ours)); return; }
            prefs.importSettings(o.getJSONObject("settings"));
            added = mergeData(o, false);
            JSONArray links = o.optJSONArray("addons");
            if (links != null && links.length() > 0) {
                List<String> list = new ArrayList<>();
                for (int i = 0; i < links.length(); i++) list.add(links.optString(i));
                installAddons(list);
            }
            joined = o.optJSONObject("household") != null;
            household.accept(o);
        } catch (JSONException | RuntimeException e) {
            toast(getString(R.string.setup_not_ours));
            return;
        }
        Ui.applyTheme(prefs);
        applyLook();
        render();
        for (Overlay page : pages) page.rebuild();
        toast(getString(joined ? R.string.household_joined : R.string.setup_restored, added));
        if (joined) household.swapWithAll(); // give back what this device had that the other didn't
        remindSignIns(text);
    }

    /**
     * The part of a setup that only ever adds: every profile's library, history and
     * positions. Nothing already on this device is taken away.
     *
     * @return how many things are new here
     */
    private int mergeData(JSONObject o, boolean kept) throws JSONException {
        int added = taken(library, o.getJSONObject("library"), kept);
        JSONArray positions = o.optJSONArray("progress");
        if (positions != null) taken(Progress.of(this), positions, kept);
        JSONObject scenes = o.optJSONObject("scenes"); // absent from older versions' setups: nothing to add
        if (scenes != null) added += Scenes.of(this).merge(scenes.toString());
        JSONArray others = o.optJSONArray("profiles");
        String current = Profiles.currentId(this);
        for (int i = 0; others != null && i < others.length(); i++) {
            JSONObject p = others.getJSONObject(i);
            String id = p.optString("id");
            Profiles.adopt(this, id, p.optString("name"), p.optInt("color", Profiles.COLORS[i % Profiles.COLORS.length]));
            JSONObject theirLibrary = p.optJSONObject("library");
            JSONArray theirProgress = p.optJSONArray("progress");
            JSONObject theirScenes = p.optJSONObject("scenes");
            if (id.equals(current)) {
                if (theirLibrary != null) added += taken(library, theirLibrary, kept);
                if (theirProgress != null) taken(Progress.of(this), theirProgress, kept);
                if (theirScenes != null) added += Scenes.of(this).merge(theirScenes.toString());
            } else {
                if (theirLibrary != null) added += taken(new Library(this, id), theirLibrary, kept);
                if (theirProgress != null) taken(Progress.forProfile(this, id), theirProgress, kept);
                if (theirScenes != null) added += Scenes.forProfile(this, id).merge(theirScenes.toString());
            }
        }
        return added;
    }

    /**
     * Devices that keep in step also pass on what was taken away. Only adding what the other had
     * brought back everything removed here, a moment later: a show taken off Continue watching, a title
     * taken out of the Library. A setup file being restored still only adds.
     */
    private static int taken(Library mine, JSONObject theirs, boolean kept) throws JSONException {
        if (!kept) return mine.merge(theirs.toString());
        mine.mergeAccount(theirs.toString());
        return 0; // the caller compares before and after
    }
    private static void taken(Progress mine, JSONArray theirs, boolean kept) throws JSONException {
        if (kept) mine.mergeAccount(theirs.toString()); else mine.merge(theirs.toString());
    }

    /** A household has just been started here: say what to do on the other devices, since nothing happens until one joins. */
    void householdStarted() {
        showNotice(getString(R.string.household_started_title), getString(R.string.household_started_body),
                new String[]{getString(R.string.set_household_add), getString(R.string.close)}, new Runnable[]{this::sendSetup, null});
    }

    /** "Share now", with an answer: who was reached, or what to do when nobody was. */
    void shareWithHousehold(final Runnable after) {
        toast(getString(R.string.household_swapping));
        household.swapWithAll((reached, strangers, known) -> {
            String said;
            if (reached > 0) said = getResources().getQuantityString(R.plurals.household_shared, reached, reached);
            else if (known == 0) said = getString(R.string.household_nobody_known);
            else if (strangers > 0) said = getString(R.string.household_other_household);
            else said = getString(R.string.household_nobody_home);
            showNotice(getString(R.string.set_household_now), said, new String[]{getString(R.string.close)}, new Runnable[]{null});
            if (after != null) after.run();
        });
    }

    /**
     * Another device in the household has shared its setup (see HouseholdSync). Quiet by
     * design: no dialogs, no toasts, and the screen is only redrawn if something changed.
     *
     * @param settings the other device's settings that should replace this one's, already
     *                 chosen by the viewer's rule for disagreements
     */
    void mergeFromHousehold(JSONObject theirs, JSONObject settings) {
        boolean set = settings.length() > 0, changed;
        String before = library.face() + Progress.of(this).face();
        String guideBefore = prefs.epgUrl() + "|" + prefs.epgGroup() + "|" + prefs.epgFavourites();
        try {
            if (set) prefs.importSettings(settings);
            changed = mergeData(theirs, true) > 0;
            // History counts too, though it adds nothing "new". How far into a film somebody is on
            // another device doesn't: that is saved every few seconds while they watch.
            changed |= !before.equals(library.face() + Progress.of(this).face());
        } catch (JSONException | RuntimeException garbled) {
            return;
        }
        adoptAddons(theirs.optJSONArray("addons"));
        boolean switched = followAddonSwitches(theirs);
        if (!set && !changed && !switched) return;
        if (set) { Ui.applyTheme(prefs); applyLook(); }
        renderPreservingScroll();
        rebuildPages(set || switched);
        if (!guideBefore.equals(prefs.epgUrl() + "|" + prefs.epgGroup() + "|" + prefs.epgFavourites())) guide.changedElsewhere();
    }

    /**
     * An add-on that is on both devices keeps whatever this device has it set to, on or off.
     * The one exception is a device told that the other device wins: there, each shared
     * add-on is switched to match the other device.
     *
     * @return true if a switch was changed
     */
    private boolean followAddonSwitches(JSONObject theirs) {
        if (household.rule() != HouseholdSync.THEIRS || theirs.optInt("rule") == HouseholdSync.THEIRS) return false; // both giving way would swap them back and forth for ever
        JSONArray has = theirs.optJSONArray("addons"), off = theirs.optJSONArray("addonsOff");
        if (has == null || off == null) return false; // an older version on the other device: nothing said about switches
        Set<String> theirsAll = new HashSet<>(), theirsOff = new HashSet<>();
        for (int i = 0; i < has.length(); i++) theirsAll.add(has.optString(i));
        for (int i = 0; i < off.length(); i++) theirsOff.add(off.optString(i));
        boolean changed = false;
        for (Addons.Addon a : Addons.of(this).all()) {
            String link = a.base + "/manifest.json";
            if (!theirsAll.contains(link) || a.enabled == !theirsOff.contains(link)) continue;
            Addons.of(this).setEnabled(a, !theirsOff.contains(link));
            changed = true;
        }
        return changed;
    }

    /**
     * Installs the add-ons another device has that this one lacks, in the background. One
     * that is already here is left exactly as it is, switched off included.
     */
    private void adoptAddons(JSONArray links) {
        if (links == null) return;
        final List<String> missing = new ArrayList<>();
        Set<String> here = new HashSet<>();
        for (Addons.Addon a : Addons.of(this).all()) here.add(a.base);
        for (int i = 0; i < links.length(); i++) {
            String link = links.optString(i);
            String base = link.endsWith("/manifest.json") ? link.substring(0, link.length() - "/manifest.json".length()) : link;
            if (!link.isEmpty() && !here.contains(base)) missing.add(link);
        }
        if (missing.isEmpty()) return;
        new Thread(() -> {
            boolean any = false;
            for (String link : missing) {
                try { Addons.of(this).install(link); any = true; }
                catch (IOException | JSONException | RuntimeException unreachable) { /* tried again at the next swap */ }
            }
            if (any) main.post(() -> { renderPreservingScroll(); rebuildPages(overlay instanceof SettingsScreen); });
        }, "phonetv-home-addons").start();
    }

    /** Sign-ins never travel in a setup. If the other device had some that this one lacks, say so and offer the way there. */
    private void remindSignIns(String setup) {
        List<String> missing = new ArrayList<>();
        try {
            JSONArray had = new JSONObject(setup).optJSONArray("signIns");
            for (int i = 0; had != null && i < had.length(); i++) {
                String name = had.optString(i);
                if ("Plex".equals(name) && !plex.isLinked()) missing.add(name);
                if ("Trakt".equals(name) && !trakt.signedIn()) missing.add(name);
            }
        } catch (JSONException ignored) { /* an older setup names none */ }
        if (missing.isEmpty()) return;
        showNotice(getString(R.string.setup_sign_in_title), getString(R.string.setup_sign_in_body, TextUtils.join(", ", missing)),
                new String[]{getString(R.string.setup_sign_in_open), getString(R.string.close)},
                new Runnable[]{() -> showSettingsAt(SettingsScreen.SOURCES), null});
    }

    // ------------------------------------------------------ from a phone's browser

    /**
     * Opens the TV to one small web page on the home network so any phone or computer,
     * iPhones included, can paste in add-on links and keys. See {@link BrowserSetup}.
     */
    void setupFromBrowser() {
        final String ip = SetupTransfer.localAddress();
        if (ip.isEmpty() || SetupTransfer.behindEmulator(ip)) {
            showNotice(getString(R.string.browser_setup_title), getString(ip.isEmpty() ? R.string.browser_setup_offline : R.string.browser_setup_emulator),
                    new String[]{getString(R.string.close)}, new Runnable[]{null});
            return;
        }
        askPhone(getString(R.string.browser_setup_title), getString(R.string.browser_setup_help), null, null, null, null);
    }

    /** Puts to use what a phone's browser sent. Returns a line saying what was taken. */
    private String applyBrowserSetup(Map<String, String> f) {
        List<String> did = new ArrayList<>();
        List<String> links = new ArrayList<>();
        for (String line : String.valueOf(f.get("addons") == null ? "" : f.get("addons")).split("\\s+")) {
            if (line.startsWith("http://") || line.startsWith("https://") || line.startsWith("stremio://")) links.add(line);
        }
        if (!links.isEmpty()) { installAddons(links); did.add(getResources().getQuantityString(R.plurals.browser_setup_addons, links.size(), links.size())); }
        String adbCode = f.get("adbcode");
        if (adbCode != null && adbCode.replaceAll("\\D", "").length() == 6) {
            int adbPort = 0;
            try { adbPort = Integer.parseInt(String.valueOf(f.get("adbport")).replaceAll("\\D", "")); } catch (NumberFormatException none) { adbPort = 0; }
            if (SelfSetup.available()) { runSelfSetup(adbPort, adbCode); did.add(getString(R.string.self_setup_title)); }
        }
        String aiKey = f.get("aikey");
        if (aiKey != null && aiKey.trim().length() >= 8) { prefs.setAiKey(aiKey); did.add(getString(R.string.set_ai_key)); }
        String gdId = f.get("gdid"), gdSecret = f.get("gdsecret");
        if (gdId != null && gdSecret != null && !gdId.trim().isEmpty() && !gdSecret.trim().isEmpty()) {
            new GoogleDrive(prefs).setClient(gdId, gdSecret);
            did.add(getString(R.string.drive_title));
        }
        final String tmdb = f.get("tmdb");
        if (tmdb != null && tmdb.matches("[A-Za-z0-9]{16,64}")) {
            did.add(getString(R.string.set_tmdb));
            new Thread(() -> {
                boolean ok;
                try { Http.get("https://api.themoviedb.org/3/configuration?api_key=" + Uri.encode(tmdb)); ok = true; }
                catch (IOException e) { ok = false; }
                final boolean good = ok;
                main.post(() -> { if (good) prefs.setTmdbKey(tmdb); toast(getString(good ? R.string.tmdb_saved : R.string.tmdb_rejected)); });
            }, "phonetv-tmdb-check").start();
        }
        String user = f.get("traktUser"), lists = f.get("traktLists");
        boolean trakted = false;
        if (user != null && user.matches("[A-Za-z0-9_.-]{1,60}")) { prefs.setTraktUser(user); trakted = true; }
        if (lists != null && !lists.isEmpty()) {
            // Added to the lists already here, never in place of them.
            String have = prefs.traktLists();
            StringBuilder all = new StringBuilder(have);
            for (String line : lists.split("\\s+")) {
                if (!line.startsWith("http") || have.contains(line)) continue;
                if (all.length() > 0) all.append('\n');
                all.append(line);
            }
            prefs.saveTrakt(prefs.traktClientId(), all.toString());
            trakted = true;
        }
        if (trakted) { did.add("Trakt"); refreshTrakt(); refreshHistory(); }
        String m3u = f.get("iptvLink"), server = f.get("iptvServer");
        if ((m3u != null && !m3u.trim().isEmpty()) || (server != null && !server.trim().isEmpty())) {
            did.add(getString(R.string.live_title));
            liveTv().fromPhone(m3u, server, f.get("iptvUser"), f.get("iptvPass"));
        }
        String haToken = f.get("haToken");
        if (haToken != null && haToken.trim().length() >= 20) {
            did.add("Home Assistant");
            HomeAssistantSetup.connect(this, f.get("haUrl"), haToken);
        }
        return did.isEmpty() ? getString(R.string.browser_setup_nothing) : getString(R.string.browser_setup_got, TextUtils.join(", ", did));
    }

    // ------------------------------------------------- device to device, built in

    private SetupTransfer transfer;

    private SetupTransfer transfer() {
        if (transfer == null) transfer = new SetupTransfer(this);
        return transfer;
    }

    /**
     * This device offers its setup on the local network and shows a code. Nothing to install
     * or carry: the other device finds it in "Get setup from another device".
     */
    void sendSetup() {
        final String json;
        try {
            // Sent device to device, a setup also carries the household, so the device that takes it joins.
            JSONObject setup = new JSONObject(setupJson());
            household.invite(setup);
            json = setup.toString();
        } catch (JSONException e) { toast(getString(R.string.setup_failed, e.getMessage())); return; }
        final String code = SetupTransfer.newCode();
        final String name = SetupTransfer.deviceName(this);
        TextView body = dialogText(getString(R.string.setup_send_help));
        TextView codeView = dialogCode(code.substring(0, 3) + " " + code.substring(3));
        TextView where = dialogText("");
        where.setTextSize(13);
        LinearLayout form = dialogForm(body, codeView, where);
        AlertDialog dialog = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.setup_send_title).setView(form)
                .setNegativeButton(R.string.setup_stop, null).create();
        dialog.setOnDismissListener(d -> transfer().stopOffering());
        dialog.show();
        io.execute(() -> {
            try {
                int port = transfer().offer(name, code, json, new SetupTransfer.Offering() {
                    @Override public void sent(String to) {
                        main.post(() -> { if (dialog.isShowing()) dialog.dismiss(); toast(getString(R.string.setup_sent)); });
                    }
                    @Override public void ended(String why) {
                        main.post(() -> {
                            if (dialog.isShowing()) dialog.dismiss();
                            toast(getString("wrong".equals(why) ? R.string.setup_too_many : R.string.setup_offer_ended));
                        });
                    }
                });
                String ip = SetupTransfer.localAddress();
                // The usual port needn't be typed; only an unusual one is shown.
                String address = ip.isEmpty() ? "?" : port == SetupTransfer.PORT ? ip : ip + ":" + port;
                main.post(() -> where.setText(SetupTransfer.behindEmulator(ip)
                        ? getString(R.string.setup_send_emulator)
                        : getString(R.string.setup_send_where, name, address)));
            } catch (IOException | RuntimeException e) {
                main.post(() -> { if (dialog.isShowing()) dialog.dismiss(); toast(getString(R.string.setup_failed, String.valueOf(e.getMessage()))); });
            }
        });
    }

    /**
     * Lists devices on the network that are offering their setup. Picking one asks for its
     * code. A box for the address covers networks that block discovery.
     */
    void receiveSetup() {
        LinearLayout found = new LinearLayout(this);
        found.setOrientation(LinearLayout.VERTICAL);
        TextView looking = dialogText(getString(R.string.setup_looking));
        EditText address = new EditText(this);
        address.setHint(R.string.setup_address_hint);
        address.setSingleLine(true);
        address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        keyboardOnSelect(address);
        boolean emulator = SetupTransfer.behindEmulator(SetupTransfer.localAddress());
        LinearLayout form = dialogForm(dialogText(getString(emulator ? R.string.setup_get_help_emulator : R.string.setup_get_help)), looking, found, address);
        if (emulator) looking.setVisibility(View.GONE); // nothing can be found from in here; the address is typed
        AlertDialog dialog = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.setup_get_title).setView(form)
                .setPositiveButton(R.string.setup_use_address, null)
                .setNegativeButton(R.string.cancel, null).create();
        java.util.Map<String, View> rows = new java.util.HashMap<>();
        dialog.setOnDismissListener(d -> transfer().stopFinding());
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            // "192.168.1.20", or with a port when the sender showed one.
            String typed = address.getText().toString().trim().replace(" ", "");
            if (typed.isEmpty()) { address.setError(getString(R.string.setup_address_hint)); return; }
            int colon = typed.lastIndexOf(':');
            String host = colon > 0 ? typed.substring(0, colon) : typed;
            int port = SetupTransfer.PORT;
            try { if (colon > 0) port = Integer.parseInt(typed.substring(colon + 1)); }
            catch (NumberFormatException e) { address.setError(getString(R.string.setup_address_hint)); return; }
            dialog.dismiss();
            askCode(host, host, port);
        }));
        dialog.show();
        transfer().find(new SetupTransfer.Finding() {
            @Override public void found(String name, String host, int port) {
                main.post(() -> {
                    if (!dialog.isShowing() || rows.containsKey(name)) return;
                    looking.setText(R.string.setup_pick);
                    TextView row = ui.pill(name, 0x33FFFFFF, Ui.TEXT);
                    row.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10));
                    row.setOnClickListener(v -> { dialog.dismiss(); askCode(name, host, port); });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.topMargin = ui.dp(8);
                    found.addView(row, lp);
                    rows.put(name, row);
                    if (found.getChildCount() == 1) row.requestFocus();
                });
            }
            @Override public void lost(String name) {
                main.post(() -> { View row = rows.remove(name); if (row != null) found.removeView(row); });
            }
        });
    }

    private void askCode(String name, String host, int port) {
        EditText code = new EditText(this);
        code.setHint(R.string.setup_code_hint);
        code.setSingleLine(true);
        code.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        code.setTextSize(24);
        code.setLetterSpacing(0.2f);
        keyboardOnSelect(code);
        AlertDialog dialog = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(name).setView(dialogForm(dialogText(getString(R.string.setup_code_help)), code))
                .setPositiveButton(R.string.setup_get, null)
                .setNegativeButton(R.string.cancel, null).create();
        dialog.setOnShowListener(d -> {
            code.requestFocus();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String typed = code.getText().toString().replaceAll("\\D", "");
                if (typed.length() != 6) { code.setError(getString(R.string.setup_code_hint)); return; }
                v.setEnabled(false);
                io.execute(() -> {
                    try {
                        String json = SetupTransfer.fetch(host, port, typed);
                        // The address just fetched from is the sender's: the surest way for a new member to find the household again.
                        main.post(() -> { dialog.dismiss(); applySetup(json); household.know(host); });
                    } catch (SetupTransfer.WrongCode e) {
                        main.post(() -> { v.setEnabled(true); code.setError(getString(R.string.setup_wrong_code)); });
                    } catch (IOException | RuntimeException e) {
                        main.post(() -> { dialog.dismiss(); toast(getString(R.string.setup_failed, String.valueOf(e.getMessage()))); });
                    }
                });
            });
        });
        dialog.show();
    }

    TextView dialogText(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Ui.TEXT_DIM);
        t.setTextSize(15);
        t.setLineSpacing(0, 1.2f);
        t.setPadding(0, ui.dp(6), 0, ui.dp(6));
        return t;
    }

    private TextView dialogCode(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Ui.ACCENT);
        t.setTextSize(40);
        t.setLetterSpacing(0.15f);
        t.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, ui.dp(14), 0, ui.dp(10));
        return t;
    }

    LinearLayout dialogForm(View... parts) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0);
        for (View part : parts) form.addView(part, new LinearLayout.LayoutParams(-1, -2));
        if (tvDevice) otherWaysToType(form, parts);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        // A long report (a list of add-ons) is read with the remote too: when it doesn't fit, the
        // text takes focus first and Down moves through it, then on to the buttons.
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            boolean longer = form.getHeight() > scroll.getHeight() && !hasFocusable(form);
            if (longer && !scroll.isFocusable()) { scroll.setFocusable(true); if (usingRemote()) scroll.requestFocus(); }
        });
        LinearLayout holder = new LinearLayout(this);
        holder.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        return holder;
    }

    /** Under boxes to type in, on a TV: do it on a phone or computer, or with Phone TV's own keyboard. */
    private void otherWaysToType(LinearLayout form, View[] parts) {
        final List<EditText> boxes = new ArrayList<>();
        for (View v : parts) if (v instanceof EditText && (((EditText) v).getInputType() & android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_CLASS_TEXT) boxes.add((EditText) v);
        if (boxes.isEmpty()) return; // a PIN is quicker here
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        row.setPadding(0, ui.dp(10), 0, ui.dp(4));
        if (phoneCanReach()) {
            TextView phone = ui.pill(getString(R.string.type_on_phone), 0x26FFFFFF, Ui.TEXT);
            phone.setTag("type:phone");
            phone.setOnClickListener(v -> typeOnPhone(boxes));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = ui.dp(10);
            row.addView(phone, lp);
        }
        TextView keys = ui.pill(getString(R.string.type_here), 0x26FFFFFF, Ui.TEXT);
        keys.setOnClickListener(v -> {
            for (EditText b : boxes) if (b.getVisibility() == View.VISIBLE && b.getText().length() == 0) { b.requestFocus(); typeHere(b); return; }
            typeHere(boxes.get(0));
        });
        row.addView(keys);
        form.addView(row);
    }

    /** The same boxes on a phone's page. What comes back is put in them, and the notice's own button pressed. */
    private void typeOnPhone(final List<EditText> all) {
        final List<EditText> boxes = new ArrayList<>();
        List<BrowserSetup.Ask> asks = new ArrayList<>();
        for (EditText b : all) {
            if (b.getVisibility() != View.VISIBLE) continue;
            boolean secret = (b.getInputType() & android.text.InputType.TYPE_MASK_VARIATION) == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD;
            boxes.add(b);
            asks.add(new BrowserSetup.Ask(b.getHint() == null ? getString(R.string.type_text) : b.getHint().toString(), "", secret ? "" : b.getText().toString(), secret));
        }
        askPhone(getString(R.string.type_on_phone), getString(R.string.type_on_phone_body), asks, got -> {
            for (int i = 0; i < boxes.size(); i++) boxes.get(i).setText(got.get(i));
            View go = boxes.get(0).getRootView().findViewById(android.R.id.button1);
            if (go != null && go.isShown()) go.performClick();
        }, null, null);
    }

    interface Got { void got(List<String> answers); }

    /** Whether a phone on the same network could open a page here: not without a network, nor from inside an emulator. */
    boolean phoneCanReach() {
        String ip = SetupTransfer.localAddress();
        return !ip.isEmpty() && !SetupTransfer.behindEmulator(ip);
    }

    /** A picture to scan, black on white with room around it. */
    /** The picture and the address that open Phone TV on another screen in the house. */
    void showHomeServer() {
        final String at = HomeServer.address(SetupTransfer.localAddress());
        if (at.isEmpty()) { toast(getString(R.string.home_server_none)); return; }
        LinearLayout picture = qrPicture();
        ((ImageView) picture.findViewById(R.id.qr_picture)).setImageBitmap(QrCode.of(at, ui.dp(200)));
        TextView where = dialogText(at);
        where.setGravity(Gravity.CENTER);
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.home_server_open).setView(dialogForm(dialogText(getString(R.string.home_server_how)), picture, where))
                .setPositiveButton(R.string.close, null)
                .setNeutralButton(R.string.home_server_new, (d, w) -> { prefs.setHomeServer(false); HomeServer.follow(this); prefs.newHomeKey(); prefs.setHomeServer(true); HomeServer.follow(this); showHomeServer(); }).show();
    }

    private LinearLayout qrPicture() {
        ImageView qr = new ImageView(this);
        qr.setId(R.id.qr_picture);
        qr.setBackgroundColor(0xFFFFFFFF);
        qr.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6));
        qr.setContentDescription(getString(R.string.share_qr_label));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, ui.dp(8), 0, ui.dp(4));
        row.addView(qr, new LinearLayout.LayoutParams(ui.dp(176), ui.dp(176)));
        return row;
    }

    /**
     * Asks for something on a phone or computer: a picture to scan, which opens the page with the code
     * already in it, and the address and code for a computer.
     *
     * @param asks what to ask for; null for the page with everything
     * @param got  their answers, in order
     */
    void askPhone(String title, String help, List<BrowserSetup.Ask> asks, Got got, String other, Runnable otherWay) {
        final String ip = SetupTransfer.localAddress(), code = SetupTransfer.newCode();
        final LinearLayout picture = qrPicture();
        final TextView where = dialogText("");
        where.setGravity(Gravity.CENTER);
        final TextView log = dialogText("");
        log.setTextColor(Ui.ACCENT);
        log.setVisibility(View.GONE);
        AlertDialog.Builder b = new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(title)
                .setView(dialogForm(dialogText(help), picture, where, log))
                .setNegativeButton(asks == null ? R.string.setup_stop : R.string.cancel, null);
        if (other != null) b.setNeutralButton(other, (d, w) -> otherWay.run());
        final AlertDialog dialog = b.create();
        final BrowserSetup page = new BrowserSetup();
        dialog.setOnDismissListener(d -> page.stop());
        dialog.show();
        new Thread(() -> {
            try {
                int port = page.start(code, SetupTransfer.deviceName(this), asks, new BrowserSetup.Receiver() {
                    @Override public void received(Map<String, String> fields) {
                        main.post(() -> {
                            if (!dialog.isShowing()) return;
                            if (asks == null) { log.setVisibility(View.VISIBLE); log.setText(applyBrowserSetup(fields)); return; }
                            List<String> answers = new ArrayList<>();
                            for (int i = 0; i < asks.size(); i++) { String v = fields.get("a" + i); answers.add(v == null ? "" : v); }
                            // A moment, so the phone hears that it arrived before its page is taken away.
                            main.postDelayed(() -> { if (dialog.isShowing()) dialog.dismiss(); got.got(answers); }, 400);
                        });
                    }
                    @Override public void locked() { main.post(() -> { if (dialog.isShowing()) dialog.dismiss(); toast(getString(R.string.setup_too_many)); }); }
                });
                final String address = "http://" + ip + ":" + port;
                main.post(() -> {
                    ((ImageView) picture.findViewById(R.id.qr_picture)).setImageBitmap(QrCode.of(address + "/?c=" + code, ui.dp(200)));
                    where.setText(getString(R.string.phone_or_computer, address, code.substring(0, 3) + " " + code.substring(3)));
                });
            } catch (IOException e) {
                main.post(() -> { if (dialog.isShowing()) dialog.dismiss(); toast(getString(R.string.setup_failed, String.valueOf(e.getMessage()))); });
            }
        }, "phonetv-browser-setup-start").start();
    }

    private static boolean hasFocusable(View v) {
        if (v.isFocusable()) return true;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) if (hasFocusable(((ViewGroup) v).getChildAt(i))) return true;
        return false;
    }

    @Override
    public boolean onSearchRequested() { startVoiceSearch(); return true; }

    /** Voice search, also reached with a remote's search or mic key. */
    void startVoiceSearch() {
        Intent speak = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_prompt))
                .putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        try { startActivityForResult(speak, REQUEST_VOICE); }
        catch (android.content.ActivityNotFoundException | SecurityException e) { toast(getString(R.string.voice_missing)); }
    }

    /** After jumping to For you, the remote is put on the page, not left on a card that has gone. */
    private void focusFirstRow() {
        if (!usingRemote()) return;
        main.post(() -> { View menu = focusTargets.get("tab:" + TAB_FOR_YOU); if (menu != null && focused() == null) menu.requestFocus(); });
    }

    private void goHome() {
        boolean caseUp = overlay instanceof CaseScreen && ((CaseScreen) overlay).forTv();
        if (caseUp) return; // with a TV attached, Home on the phone is the case screen
        while (overlay != null) closeOverlay();
        if (tabFollow != null) main.removeCallbacks(tabFollow); // a tab the remote rested on on the way must not open after this
        if (tab != TAB_FOR_YOU) { tab = TAB_FOR_YOU; render(); }
        else if (scroll != null) { Motion.glideY(scroll, 0); setTopBarVisible(true); }
    }

    // ====================================================================== window

    private void setupWindow() {
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
        else legacyImmersiveFlags(false);

        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        home = new FrameLayout(this);
        root.addView(home, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        focusGlide = new FocusGlide(root, Math.max(3, ui.dp(2.5f)));
        showSpeed(prefs.speedReadout());
        prefs.noteExistingSetup(!Addons.of(this).all().isEmpty());
        focusGlide.setEnabled(ui.floatingRing);
        root.getViewTreeObserver().addOnGlobalLayoutListener(images::flush);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            int t, b, l, r;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                t = i.top; b = i.bottom; l = i.left; r = i.right;
            } else {
                t = in.getSystemWindowInsetTop(); b = in.getSystemWindowInsetBottom();
                l = in.getSystemWindowInsetLeft(); r = in.getSystemWindowInsetRight();
            }
            // Typing: the keyboard brings the navigation bar back, and on older Android its height
            // arrives as an inset. Rebuilding now would replace the text box and close the keyboard,
            // so the new insets wait until the box is let go.
            boolean typing = focused() instanceof EditText && (Build.VERSION.SDK_INT < 30 || in.isVisible(WindowInsets.Type.ime()));
            if (typing) {
                if (t != insetTop || b != insetBottom || l != insetLeft || r != insetRight) insetsWaiting = true;
                return in;
            }
            if (insetsWaiting || t != insetTop || b != insetBottom || l != insetLeft || r != insetRight) {
                insetsWaiting = false;
                insetTop = t; insetBottom = b; insetLeft = l; insetRight = r;
                // Rebuild after the insets pass finishes rather than mutating the tree mid-dispatch.
                main.post(() -> { renderPreservingScroll(); rebuildPages(true); });
            }
            return in;
        });
    }

    /** Hides status and navigation bars (the side buttons in landscape) when enabled. */
    void applySystemBars() {
        boolean hide = prefs.hideSystemBars();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            int bars = WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars();
            if (hide) {
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(bars);
            } else {
                c.show(bars);
            }
        } else {
            legacyImmersiveFlags(hide);
        }
    }

    @SuppressWarnings("deprecation") // pre-Android 11 path
    private void legacyImmersiveFlags(boolean hide) {
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (hide) flags |= View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    // ===================================================================== content

    /** Which tabs there are depends on which parts of Phone TV are switched on. */
    private boolean tabShown(int t) {
        boolean movies = Features.on(this, Features.MOVIES);
        switch (t) {
            case TAB_MOVIES: case TAB_SHOWS: case TAB_LIBRARY: case TAB_DISCOVER: return movies;
            case TAB_CHANNELS: return movies || Features.on(this, Features.LIVE);
            // Without movies and shows, For you already lists every app.
            case TAB_APPS: return movies;
            default: return true;
        }
    }

    /** A part was switched on or off: the menus follow, and a part newly on fetches what it shows. */
    void partsChanged() {
        if (Features.on(this, Features.MOVIES) && catalog.isEmpty()) refreshContent();
        render();
    }

    void refreshContent() {
        if (!Features.on(this, Features.MOVIES)) return; // nothing to fetch for a launcher by itself
        catalog.refresh((error, usedCacheOnly) -> {
            if (usedCacheOnly) toast(getString(R.string.offline_cached));
            news();
        });
        refreshPlex();
        refreshTrakt();
        refreshMood();
        loadAddonRows();
        refreshTraktPaused();
        if (tab == TAB_LIBRARY) refreshHistory();
    }

    // ==================================================================== updates

    /**
     * Checks the published manifest; a newer build is downloaded and verified in
     * the background so the "Update ready" card installs with a single tap.
     */
    void checkForUpdate(boolean manual) {
        if (BuildConfig.STORE) return; // the store keeps its edition up to date
        Runnable work = () -> {
            try {
                Updater.Release r = updater.check();
                if (r == null) { if (manual) main.post(() -> toast(getString(R.string.update_current, BuildConfig.VERSION_NAME))); return; }
                if (manual) main.post(() -> toast(getString(R.string.update_downloading, r.versionName)));
                java.io.File apk = updater.download(r);
                main.post(() -> {
                    readyUpdate = r;
                    readyApk = apk;
                    renderPreservingScroll();
                    // Asked for from Settings: show it there too, and go straight on to installing.
                    if (overlay instanceof SettingsScreen) overlay.rebuild();
                    if (manual) installUpdate();
                });
            } catch (IOException | JSONException e) {
                if (manual) { final String reason = CatalogRepository.describe(e); main.post(() -> toast(getString(R.string.update_failed, reason))); }
            }
        };
        // A check the user asked for answers now; it doesn't queue behind the home screen's loading.
        if (manual) new Thread(work, "phonetv-update").start(); else io.execute(work);
    }

    private boolean refetchedOnce;
    private AlertDialog updatingBox;

    /** One plain box from the press until Phone TV is back, so nobody wonders whether it's doing anything. Null takes it away. */
    private void updating(String version) {
        if (updatingBox != null) { try { updatingBox.dismiss(); } catch (RuntimeException gone) { /* the screen went first */ } updatingBox = null; }
        if (version == null || isFinishing()) return;
        updatingBox = new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(getString(R.string.update_working, version))
                .setMessage(R.string.update_working_about).setNegativeButton(R.string.close, null).create();
        updatingBox.show();
    }

    /** The first start after an update says so, once. */
    private void saidUpdated() {
        android.content.SharedPreferences own = getSharedPreferences("updates", MODE_PRIVATE);
        String was = own.getString("version", "");
        if (was.equals(BuildConfig.VERSION_NAME)) return;
        own.edit().putString("version", BuildConfig.VERSION_NAME).apply();
        if (!was.isEmpty()) toast(getString(R.string.update_done, BuildConfig.VERSION_NAME));
    }

    /** Where the one-time permission to install is on this kind of device, step by step. */
    String allowInstallsSteps() {
        return getString(isFireTv() ? R.string.unknown_steps_fire : tvDevice ? R.string.unknown_steps_tv : R.string.unknown_steps_phone);
    }

    boolean canInstall() { return updater.canInstall(); }

    /** Opens the screen with that switch, or the nearest there is: some TVs have no screen for one app. */
    void openInstallPermission() {
        Uri me = Uri.parse("package:" + getPackageName());
        if (Build.VERSION.SDK_INT >= 26 && startSafely(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, me))) return;
        if (isFireTv() && startSafely(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))) return;
        if (!startSafely(new Intent(Settings.ACTION_SETTINGS))) toast(getString(R.string.unknown_open_yourself));
    }

    /** Says why Phone TV needs to be allowed to install, and how, and carries on once it is. */
    void allowInstalls(final Runnable then) {
        final AlertDialog d = new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.unknown_title)
                .setView(dialogForm(dialogText(getString(R.string.unknown_why)), dialogText(allowInstallsSteps())))
                .setPositiveButton(R.string.unknown_open, null).setNeutralButton(R.string.unknown_done, null)
                .setNegativeButton(R.string.cancel, null).create();
        d.setOnShowListener(x -> { // it stays up behind the settings screen, with the steps on it
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> openInstallPermission());
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                if (!updater.canInstall()) { toast(getString(R.string.unknown_not_yet)); return; }
                d.dismiss();
                if (then != null) then.run();
            });
        });
        d.show();
    }

    void installUpdate() {
        if (readyApk == null) return;
        if (!updater.canInstall()) {
            allowInstalls(this::installUpdate);
            return;
        }
        final Updater.Release release = readyUpdate;
        final boolean missing = readyApk.length() == 0; // the device cleared it while it waited
        updating(release.versionName);
        new Thread(() -> {
            try {
                java.io.File apk = updater.ensure(release);
                main.post(() -> readyApk = apk);
                updater.install(this, release);
            }
            catch (IOException | RuntimeException e) {
                final String reason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                // Said in a box, not a passing line at the foot of the screen: the reason is the useful part.
                main.post(() -> { updating(null); showNotice(getString(R.string.update_failed_title), reason,
                        new String[]{getString(R.string.close)}, new Runnable[]{() -> { }}); });
            }
        }, "phonetv-install").start();
    }

    // ==================================================================== plug-ins

    /** Set while a plug-in is being added or removed, so a failure is explained as that and not as an update. */
    private boolean changingPlugins;
    /** The plug-in being added or removed, while {@link #changingPlugins}. */
    private String pluginChanging;

    /** Something needs a plug-in this device doesn't have: says what it is and how big, and offers to add it. */
    void offerPlugin(final String plugin) {
        showNotice(getString(R.string.plugin_needed, getString(Plugins.name(plugin))), getString(Plugins.about(plugin)) + "\n\n" + getString(R.string.plugin_how),
                new String[]{getString(R.string.plugin_add), getString(R.string.cancel)},
                new Runnable[]{() -> changePlugin(plugin, true), null});
    }

    /**
     * Adds or removes a plug-in. The base app is installed again together with the plug-ins
     * wanted, by the system's installer, which shows its one confirmation. Nothing set up is lost.
     */
    void changePlugin(final String plugin, final boolean add) {
        if (!updater.canInstall()) {
            allowInstalls(() -> changePlugin(plugin, add));
            return;
        }
        // Pressed again while the first is still downloading: once is enough.
        if (changingPlugins) { toast(getString(R.string.plugin_getting, getString(Plugins.name(pluginChanging == null ? plugin : pluginChanging)))); return; }
        changingPlugins = true;
        Plugins.ask(this, plugin, add);
        pluginChanging = plugin;
        toast(getString(add ? R.string.plugin_getting : R.string.plugin_removing, getString(Plugins.name(plugin))));
        new Thread(() -> {
            try {
                Updater.Release r = updater.latest();
                // Taking a plug-in away needs the base app; a release with only the complete download can't.
                if (!add && !r.base) throw new IOException(getString(R.string.plugin_cant_remove));
                if (add && Plugins.ENGINE.equals(plugin) && !r.has(plugin)) throw new IOException(getString(R.string.plugin_engine_none));
                changingPlugins = true;
                updater.download(r);
                updater.install(this, r);
            } catch (IOException | JSONException | RuntimeException e) {
                Plugins.settled(this);
                final String reason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                main.post(() -> pluginFailed(reason, add && !Plugins.ENGINE.equals(plugin)));
            }
        }, "phonetv-plugin").start();
    }

    /**
     * Says why, and for a plug-in that couldn't be added offers the complete Phone TV, which has
     * them all (all but the second engine, so that one is only explained).
     */
    private void pluginFailed(String reason, boolean adding) {
        changingPlugins = false;
        if (!adding) { showNotice(getString(R.string.plugin_failed_title), reason, new String[]{getString(R.string.close)}, new Runnable[]{null}); return; }
        showNotice(getString(R.string.plugin_failed_title), getString(R.string.plugin_failed_body, reason),
                new String[]{getString(R.string.plugin_complete), getString(R.string.close)},
                new Runnable[]{() -> new Thread(() -> {
                    try {
                        Updater.Release all = updater.latest(true);
                        updater.download(all);
                        updater.install(this, all);
                    } catch (IOException | JSONException | RuntimeException e) {
                        final String why = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                        main.post(() -> toast(getString(R.string.update_failed, why)));
                    }
                }, "phonetv-complete").start(), null});
    }

    @SuppressWarnings("deprecation") // getParcelableExtra(String) is the API 26-32 path
    private void onInstallStatus(Intent intent) {
        int status = intent.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -999);
        if (status == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) startSafely(confirm);
        } else if (status != android.content.pm.PackageInstaller.STATUS_SUCCESS) {
            updating(null);
            String msg = intent.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE);
            boolean plugins = changingPlugins;
            // Android couldn't read the file it was given: the saved copy was damaged. It is thrown
            // away and fetched fresh, once, by itself. Twice in a row is said plainly.
            boolean damaged = msg != null && (msg.contains("PARSE_FAILED") || msg.contains("asset path"));
            if (damaged) {
                updater.tidy(null);
                if (!plugins && !refetchedOnce && readyUpdate != null) {
                    refetchedOnce = true;
                    readyApk = new java.io.File("");
                    toast(getString(R.string.update_refetching));
                    installUpdate();
                    return;
                }
                msg = getString(R.string.update_damaged_twice);
            }
            Plugins.settled(this);
            if (plugins && status != android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED) pluginFailed(msg != null ? msg : "status " + status, !Plugins.ENGINE.equals(pluginChanging));
            else if (!plugins) toast(getString(R.string.update_failed, msg != null ? msg : "status " + status));
            changingPlugins = false;
        }
    }

    /**
     * "Update ready", at the top of the home screen. Under the remote the whole box
     * answers, not just its button: it lights up, gains a bright edge and says what OK
     * will do. A button changing shade alone was too easy to miss.
     */
    private View updateCard() {
        final LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
        final android.graphics.drawable.GradientDrawable resting = ui.round(0xFF1F2B3D, 14);
        final android.graphics.drawable.GradientDrawable lit = ui.round(0xFF2F4668, 14);
        lit.setStroke(Math.max(4, ui.dp(3f)), Ui.RING);
        c.setBackground(resting);
        c.addView(ui.label(getString(R.string.update_ready, readyUpdate.versionName), 14, Ui.TEXT, Ui.MEDIUM));
        if (!readyUpdate.notes.isEmpty()) {
            TextView notes = ui.label(readyUpdate.notes, 12, Ui.TEXT_DIM, null);
            notes.setPadding(0, ui.dp(4), 0, 0);
            c.addView(notes);
        }
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final TextView install = ui.primary(getString(R.string.update_install));
        install.setOnClickListener(v -> installUpdate());
        row.addView(install);
        final TextView hint = ui.label(getString(R.string.update_press_ok), 13, Ui.TEXT, Ui.MEDIUM);
        hint.setPadding(ui.dp(14), 0, 0, 0);
        hint.setVisibility(View.INVISIBLE); // keeps its room, so the box doesn't change size on focus
        row.addView(hint);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, -2);
        ilp.topMargin = ui.dp(10);
        c.addView(row, ilp);
        // The button keeps its own focus look (see Ui.pill); the box around it joins in.
        final View.OnFocusChangeListener own = install.getOnFocusChangeListener();
        install.setOnFocusChangeListener((v, has) -> {
            if (own != null) own.onFocusChange(v, has);
            c.setBackground(has ? lit : resting);
            hint.setVisibility(has && usingRemote() ? View.VISIBLE : View.INVISIBLE);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(gutter(), ui.dp(18), insetRight + ui.dp(20), 0);
        c.setLayoutParams(lp);
        return c;
    }

    /** Loads titles for the user's typed hero words. No-op when the hero is on trending. */
    /** The kinds the viewer swiped yes to go first; the rest keep their order. */
    private List<MediaItem> byTaste(List<MediaItem> items) {
        final Taste t = new Taste(this);
        List<MediaItem> out = new ArrayList<>(items);
        java.util.Map<String, Integer> score = new java.util.HashMap<>();
        for (MediaItem m : out) score.put(m.id, t.score(m));
        java.util.Collections.sort(out, (x, y) -> Integer.compare(score.get(y.id), score.get(x.id))); // stable: ties stay put
        return out;
    }

    void refreshMood() {
        String words = prefs.heroMood();
        if (words.isEmpty()) {
            if (!moodItems.isEmpty()) { moodItems = Collections.emptyList(); heroIndex = 0; renderPreservingScroll(); }
            return;
        }
        moodLoading = true;
        io.execute(() -> {
            List<MediaItem> found = Collections.emptyList();
            String error = null;
            // A first try often meets a busy or slow lookup ("drama 2010" came back empty once, then
            // worked): it's tried again by itself before anything is said.
            for (int attempt = 0; attempt < 3; attempt++) {
                error = null;
                try { found = heroMood.resolve(words, 16); }
                catch (Http.StatusException e) {
                    found = Collections.emptyList();
                    // Wikidata throttles busy periods with 429; say so plainly rather than show a status code.
                    error = e.code == 429 ? getString(R.string.mood_busy) : CatalogRepository.describe(e);
                }
                catch (IOException | JSONException e) { found = Collections.emptyList(); error = CatalogRepository.describe(e); }
                if (error == null && !found.isEmpty()) break;
                if (!words.equals(prefs.heroMood())) return; // changed again meanwhile
                try { Thread.sleep(1500L * (attempt + 1)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
            }
            final List<MediaItem> f = found;
            final String err = error;
            main.post(() -> {
                moodLoading = false;
                moodItems = f;
                heroIndex = 0;
                if (err != null) toast(getString(R.string.mood_failed, err));
                else if (f.isEmpty()) toast(getString(R.string.mood_empty, words));
                renderPreservingScroll();
            });
        });
    }

    private long plexRefreshedAt;

    private List<MediaItem> mediaContinue = Collections.emptyList(), mediaRecent = Collections.emptyList();
    private long mediaAt;

    /** What the viewer's Jellyfin or Emby server has to go on with, and what is new on it. */
    void refreshMedia(boolean now) {
        final MediaServer server = MediaServer.of(this);
        if (!server.on()) { mediaContinue = mediaRecent = Collections.emptyList(); return; }
        if (!now && System.currentTimeMillis() - mediaAt < 5 * 60_000L) return;
        mediaAt = System.currentTimeMillis();
        io.execute(() -> {
            try {
                final List<MediaItem> c = server.row(true), r = server.row(false);
                main.post(() -> { mediaContinue = c; mediaRecent = r; news(); });
            } catch (IOException | JSONException | RuntimeException away) { /* the rows stay as they were until it answers */ }
        });
    }

    /** Signing in to it: the address, a name and a password. The password is used once and not kept. */
    void mediaServer(final Runnable done) {
        final MediaServer server = MediaServer.of(this);
        if (server.on()) {
            showNotice(server.name(), prefs.mediaServer("url"), new String[]{getString(R.string.close), getString(R.string.media_sign_out)},
                    new Runnable[]{null, () -> { server.signOut(); mediaContinue = mediaRecent = Collections.emptyList(); Addons.of(this).askAgain(); done.run(); }});
            return;
        }
        final EditText at = new EditText(this), name = new EditText(this), word = new EditText(this);
        at.setHint(R.string.media_address); name.setHint(R.string.live_field_user); word.setHint(R.string.live_field_pass);
        at.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        word.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        for (EditText e : new EditText[]{at, name, word}) { e.setSingleLine(true); keyboardOnSelect(e); }
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.media_server).setView(dialogForm(dialogText(getString(R.string.media_server_how)), at, name, word))
                .setPositiveButton(R.string.media_sign_in, (d, w) -> io.execute(() -> {
                    try {
                        final String who = server.signIn(at.getText().toString(), name.getText().toString(), word.getText().toString());
                        main.post(() -> { toast(getString(R.string.media_signed_in, who)); Addons.of(this).askAgain(); refreshMedia(true); done.run(); });
                    } catch (IOException | JSONException | RuntimeException e) {
                        final String why = e instanceof Http.StatusException && (((Http.StatusException) e).code == 401 || ((Http.StatusException) e).code == 403) ? getString(R.string.media_refused) : CatalogRepository.describe(e);
                        main.post(() -> toast(getString(R.string.media_failed, why)));
                    }
                })).setNegativeButton(R.string.cancel, null).show();
    }

    void refreshPlex() {
        if (!plex.isLinked()) return;
        plexRefreshedAt = System.currentTimeMillis();
        io.execute(() -> {
            List<MediaItem> cont, recent;
            try {
                cont = plex.continueWatching();
                recent = plex.recentlyAdded();
            } catch (IOException | JSONException e) {
                final String reason = CatalogRepository.describe(e);
                main.post(() -> { plexError = reason; news(); });
                return;
            }
            final List<MediaItem> c = cont, r = recent;
            main.post(() -> { plexContinue = c; plexRecent = r; plexError = null; news(); });
        });
    }

    void disconnectPlex() {
        prefs.clearPlex();
        prefs.clearPlexPendingPin();
        plexContinue = Collections.emptyList();
        plexRecent = Collections.emptyList();
        plexError = null;
        renderPreservingScroll();
    }

    /** Opt-in rows from public Trakt lists; a no-op unless the user configured them. */
    /** Says what a refused Trakt request means and what to do, instead of a bare status number. */
    private String traktProblem(Exception e) {
        if (e instanceof Http.StatusException) {
            int code = ((Http.StatusException) e).code;
            if (code == 401 || code == 403) {
                return getString(trakt.signedIn() ? R.string.trakt_refused_signed_in : R.string.trakt_refused_profile, code);
            }
        }
        return CatalogRepository.describe(e);
    }

    void refreshTrakt() {
        if (!trakt.isConfigured() && !simkl.signedIn()) {
            if (!traktRows.isEmpty() || !traktErrors.isEmpty()) {
                traktRows = Collections.emptyList(); traktErrors = Collections.emptyList(); renderPreservingScroll();
            }
            return;
        }
        io.execute(() -> {
            List<String> errors = new ArrayList<>();
            List<TraktClient.TraktRow> rows = trakt.isConfigured() ? trakt.fetchAll(errors) : new ArrayList<>();
            rows.addAll(simkl.rows(errors));
            main.post(() -> { traktRows = rows; traktErrors = errors; news(); });
        });
    }

    boolean land() { return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE; }
    /** The space down the left of every page. Narrow, unless a TV that hides its edges needs the wide one. */
    int gutter() { return insetLeft + ui.dp(land() ? prefs.wideMargins() ? 40 : 24 : 20); }
    DisplayMetrics metrics() { return getResources().getDisplayMetrics(); }

    // ====================================================================== render

    private final Runnable restedRender = this::renderPreservingScroll;

    /** What the page on screen was drawn from. */
    private String drawnFrom = "";

    /**
     * Something came back from the network. At a start that happens half a dozen times within a few
     * seconds, and usualy with what was already on show, so the page is only drawn again for a
     * real difference, and once for all that arrive together.
     */
    void news() {
        main.removeCallbacks(newsDraw);
        main.postDelayed(newsDraw, 400);
    }

    private final Runnable newsDraw = () -> { if (!drawnFrom.equals(pageIsFrom())) renderPreservingScroll(); };

    private String pageIsFrom() {
        StringBuilder s = new StringBuilder(4096);
        for (String key : new String[]{CatalogRepository.MOVIES, CatalogRepository.SHOWS, CatalogRepository.TOP_RATED}) faces(s, catalog.get(key));
        faces(s, moodItems); faces(s, plexContinue); faces(s, plexRecent); faces(s, mediaContinue); faces(s, mediaRecent); faces(s, traktPaused);
        for (TraktClient.TraktRow row : traktRows) faces(s.append(row.title), row.items);
        for (Map.Entry<String, List<MediaItem>> row : addonRows.entrySet()) faces(s.append(row.getKey()), row.getValue());
        for (Map.Entry<String, List<MediaItem>> row : serviceRows.entrySet()) faces(s.append(row.getKey()), row.getValue());
        return s.append(traktErrors).append(plexError).append(moodLoading).append(catalog.lastError()).toString();
    }

    private static void faces(StringBuilder s, List<MediaItem> items) {
        for (MediaItem m : items) {
            s.append(m.id).append('|').append(m.title).append('|').append(m.subtitle).append('|').append(m.rating).append('|')
                    .append(m.posterRef).append('|').append(m.backdropRef).append('|').append(m.progressPercent).append('\n');
        }
        s.append('#');
    }

    void renderPreservingScroll() {
        // Rebuilding the page while someone is moving along it drops frames and can steal the card
        // they were on. News from the network (new episodes, Plex, lists) waits until the remote rests.
        long since = android.os.SystemClock.uptimeMillis() - lastStepAt;
        main.removeCallbacks(restedRender);
        if (since < REST_MS && overlay == null) { main.postDelayed(restedRender, REST_MS - since); return; }
        int y = scroll == null ? 0 : scroll.getScrollY();
        // Don't yank a remote user's focus (and the scroll position) back to the hero mid-browse.
        autoFocusHero = y == 0;
        render();
        autoFocusHero = true;
        if (y > 0) scroll.post(() -> scroll.scrollTo(0, y));
    }

    private SpeedReadout speed;

    /** Puts the speed readout in the corner, or takes it away. */
    void showSpeed(boolean on) {
        if (speed != null) { speed.stop(); speed = null; }
        if (on && root != null) speed = new SpeedReadout(getWindow(), root, root, ui);
    }

    void render() {
        // A reply from the network can arrive after the screen has closed; there is nothing left to draw on.
        if (root == null || isFinishing() || isDestroyed()) return;
        long began = android.os.SystemClock.uptimeMillis();
        build();
        if (speed != null) speed.pageBuiltIn(android.os.SystemClock.uptimeMillis() - began);
    }

    private void build() {
        main.removeCallbacks(heroAdvance);
        images.clearDeferred(home);
        View had = focused();
        Object key = had == null ? null : had.getTag(R.id.focus_key);
        restoreFocusKey = key instanceof String ? (String) key : null;
        final Place stood = placeIn(home);
        placeKept = stood != null;
        drawnFrom = pageIsFrom();
        if (drawnFor == null) drawnFor = new Configuration(getResources().getConfiguration());
        focusTargets.clear();
        guide.forgetCards();
        rowSeq = 0;
        heroHeightPx = 0;
        heroBackdropWidthPx = 0;
        heroWatchId = 0;
        heroFrame = null;
        heroArt = null;
        selectedChipId = View.generateViewId();
        home.removeAllViews();
        topBarHidden = false;
        heroOnScreen = true;

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusable(false); // focus belongs to the items, never the page itself
        scroll.setFillViewport(true);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column, new ViewGroup.LayoutParams(-1, -2));
        home.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            // A remote's scroll slows to a pixel or two a frame before it stops, so for it any step down counts.
            if (y > oldY + (usingRemote() ? 0 : 6) && y > ui.dp(48)) setTopBarVisible(false);
            // With a remote the menu comes back at the top of the page (or when the remote goes up to it), not on
            // every step up: part-way down it would sit on top of the banner's words.
            else if (y < ui.dp(16) || (!usingRemote() && y < oldY - 6)) setTopBarVisible(true);
            boolean was = heroOnScreen;
            heroOnScreen = y < metrics().heightPixels / 2;
            if (!heroOnScreen) stopTrailer();
            else if (!was) scheduleTrailer();
            images.flushSoon();
        });

        if (!tabShown(tab)) tab = TAB_FOR_YOU;
        if (tab == TAB_FOR_YOU && !Features.on(this, Features.MOVIES)) {
            // The launcher by itself: the apps kept close, what's on if there's a guide, then every app.
            column.setPadding(0, insetTop + ui.dp(62), 0, insetBottom + ui.dp(24));
            if (readyUpdate != null) column.addView(updateCard());
            column.addView(rowTitle(getString(R.string.row_your_apps)));
            column.addView(buildFavoritesRow());
            guide.channelsRow(column);
            buildAppsTab(column);
        } else if (tab == TAB_APPS) {
            column.setPadding(0, insetTop + ui.dp(62), 0, insetBottom + ui.dp(24));
            buildAppsTab(column);
        } else if (tab == TAB_LIBRARY) {
            column.setPadding(0, insetTop + ui.dp(54), 0, insetBottom + ui.dp(24));
            buildLibraryTab(column);
        } else if (tab == TAB_DISCOVER) {
            column.setPadding(0, insetTop + ui.dp(62), 0, insetBottom + ui.dp(24));
            buildDiscoverTab(column);
        } else if (tab == TAB_CHANNELS) {
            column.setPadding(0, insetTop + ui.dp(62), 0, insetBottom + ui.dp(24));
            if (Features.on(this, Features.LIVE)) liveTv().build(column);
            if (channelGuide == null) channelGuide = new ChannelGuide(this);
            channelGuide.build(column);
        } else {
            buildMediaTab(column);
        }
        topBar = buildTopBar();
        home.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        // Focus on another tab's place in the top menu isn't kept when the page changes: landing
        // there would open that tab again (Back twice to For you would bounce straight back).
        if (restoreFocusKey != null && restoreFocusKey.startsWith("tab:") && !restoreFocusKey.equals("tab:" + tab)) restoreFocusKey = "tab:" + tab;
        View target = restoreFocusKey == null ? null : focusTarget(restoreFocusKey);
        if (target != null) target.post(target::requestFocus);
        else if (stood != null) home.post(() -> { if (overlay == null) stood.back(); }); // what it was on is gone or has no name: what stands there now
    }

    /** The remote was somewhere on the page being replaced, so the banner doesn't claim it. */
    private boolean placeKept;

    private void buildMediaTab(LinearLayout column) {
        List<MediaItem> movies = catalog.get(CatalogRepository.MOVIES);
        List<MediaItem> shows = catalog.get(CatalogRepository.SHOWS);
        List<MediaItem> rated = catalog.get(CatalogRepository.TOP_RATED);

        heroItems.clear();
        if (tab == TAB_FOR_YOU && !moodItems.isEmpty()) {
            // The user asked for something specific ("asian romance"): it owns the hero.
            heroItems.addAll(moodItems.subList(0, Math.min(8, moodItems.size())));
        } else if (tab == TAB_FOR_YOU) {
            // Lead with what the user is already watching, then interleave movies and shows.
            for (int i = 0; i < Math.min(2, plexContinue.size()); i++) heroItems.add(plexContinue.get(i));
            for (int i = 0; i < 4; i++) {
                if (i < movies.size()) heroItems.add(movies.get(i));
                if (i < shows.size()) heroItems.add(shows.get(i));
            }
        } else {
            List<MediaItem> src = tab == TAB_MOVIES ? movies : shows;
            heroItems.addAll(src.subList(0, Math.min(7, src.size())));
        }
        if (heroIndex >= heroItems.size()) heroIndex = 0;

        if (prefs.showHero()) column.addView(buildHero());
        else column.setPadding(0, insetTop + ui.dp(58), 0, 0); // no banner: start below the top menu

        if (tab == TAB_FOR_YOU) {
            if (readyUpdate != null) column.addView(updateCard());
            column.addView(rowTitle(getString(R.string.row_your_apps)));
            column.addView(buildFavoritesRow());
            if (moodItems.size() > 8) posterRow(column, getString(R.string.row_more_mood, prefs.heroMood()), moodItems.subList(8, moodItems.size()));
            // The rows, in the order chosen in Settings › Home screen.
            for (String key : prefs.rowOrder(ROW_ORDER)) {
                if (!prefs.rowShown(key)) continue;
                switch (key) {
                    case ROW_CONTINUE: continueRow(column); break;
                    case ROW_UPCOMING: upcomingRow(column); break;
                    case ROW_TV_CHANNELS: guide.channelsRow(column); break;
                    case ROW_TV_FILMS: guide.filmsRow(column); break;
                    case ROW_LIBRARY: posterRow(column, getString(R.string.row_library), library.titles(Library.SORT_RECENT, Library.ONLY_ALL)); break;
                    case ROW_SAVED_PEOPLE: savedPeopleRow(column); break;
                    case ROW_SERVICES: servicesRows(column); break;
                    case ROW_TOP_PICKS: if (!catalog.isEmpty()) backdropRow(column, getString(R.string.row_top_picks), byTaste(slice(movies, 4, 20))); break;
                    case ROW_PLEX_CONTINUE: if (plex.isLinked()) backdropRow(column, getString(R.string.row_plex_continue), plexContinue); break;
                    case ROW_MEDIA_CONTINUE: if (!mediaContinue.isEmpty()) posterRow(column, getString(R.string.row_media_continue), mediaContinue); break;
                    case ROW_MEDIA_RECENT: if (!mediaRecent.isEmpty()) posterRow(column, getString(R.string.row_media_recent), mediaRecent); break;
                    case ROW_PLEX_RECENT: if (plex.isLinked()) posterRow(column, getString(R.string.row_plex_recent), plexRecent); break;
                    case ROW_TRAKT: for (TraktClient.TraktRow row : traktRows) posterRow(column, row.title, row.items); break;
                    case ROW_SHOWS: if (!catalog.isEmpty()) posterRow(column, getString(R.string.row_popular_shows), slice(shows, 4, 40)); break;
                    case ROW_MOVIES: if (!catalog.isEmpty()) posterRow(column, getString(R.string.row_popular_movies), slice(movies, 20, 48)); break;
                    case ROW_TOP_RATED: if (!catalog.isEmpty()) posterRow(column, getString(R.string.row_top_rated), rated); break;
                    case ROW_MORE: moreRows(column, movies, shows); break;
                    default: break;
                }
            }
            if (plex.isLinked()) {
                if (plexError != null) column.addView(noticeCard(getString(R.string.plex_status_title),
                        getString(R.string.plex_status_body, plexError), this::refreshPlex));
            } else if (apps.byPackage(PlexClient.PACKAGE) != null && !prefs.plexPromptDismissed()) {
                column.addView(plexPrompt());
            }
            if (!traktErrors.isEmpty()) column.addView(noticeCard(getString(R.string.trakt_status_title),
                    TextUtils.join("\n", traktErrors), this::refreshTrakt));
        }

        if (catalog.isEmpty()) {
            column.addView(statusCard());
        } else if (tab == TAB_FOR_YOU) {
            // rows are placed above, in the user's order
        } else if (tab == TAB_MOVIES) {
            backdropRow(column, getString(R.string.row_trending_movies), slice(movies, 7, 20));
            posterRow(column, getString(R.string.row_popular_movies), slice(movies, 20, 48));
            posterRow(column, getString(R.string.row_top_rated), rated);
            addonRowsFor(column, "movie");
        } else {
            backdropRow(column, getString(R.string.row_trending_shows), slice(shows, 7, 20));
            posterRow(column, getString(R.string.row_popular_shows), slice(shows, 20, 50));
            posterRow(column, getString(R.string.row_top_rated_shows), catalog.get(CatalogRepository.TOP_RATED_SHOWS));
            addonRowsFor(column, "series");
        }
        column.addView(footer());

        if (!heroItems.isEmpty()) { showHero(heroIndex); restartHeroTimer(); }
    }

    /**
     * The folding part of For you. The heading is a button: press it and the rows under
     * it fold away or come back, and it remembers wich. Rows with nothing to show yet are
     * left out, and with none at all the heading is too.
     */
    private void moreRows(LinearLayout column, List<MediaItem> movies, List<MediaItem> shows) {
        LinearLayout inside = new LinearLayout(this);
        inside.setOrientation(LinearLayout.VERTICAL);
        inside.setClipChildren(false);
        int rows = 0;
        for (String key : MORE_ROWS) {
            if (!prefs.rowShown(key)) continue;
            int before = inside.getChildCount();
            switch (key) {
                case MORE_HISTORY: {
                    List<MediaItem> seen = new ArrayList<>();
                    java.util.Set<String> ids = new java.util.HashSet<>();
                    for (Library.Watch w : library.history(remoteHistory(), Library.SORT_RECENT)) if (ids.add(w.item.id) && seen.size() < 30) seen.add(w.item);
                    posterRow(inside, getString(R.string.row_history), seen);
                    break;
                }
                case MORE_LIVE_RECENT: {
                    List<Iptv.Channel> recent = Iptv.of(this).recent();
                    List<Iptv.Channel> open = new ArrayList<>();
                    for (Iptv.Channel c : recent) if (!Iptv.of(this).locked(c.group) && open.size() < 20) open.add(c);
                    if (!open.isEmpty()) liveTv().channelRow(inside, getString(R.string.row_live_recent), open, LiveTv.RECENT);
                    break;
                }
                case MORE_SCENES: posterRow(inside, getString(R.string.row_scenes), Scenes.of(this).titles()); break;
                case MORE_TRENDING_MOVIES: if (!catalog.isEmpty()) backdropRow(inside, getString(R.string.row_trending_movies), slice(movies, 7, 20)); break;
                case MORE_TRENDING_SHOWS: if (!catalog.isEmpty()) backdropRow(inside, getString(R.string.row_trending_shows), slice(shows, 7, 20)); break;
                case MORE_ADDON_ROWS: addonRowsFor(inside, "movie"); addonRowsFor(inside, "series"); break;
                case MORE_PICK: inside.addView(pickCard()); break;
                default: break;
            }
            if (inside.getChildCount() > before) rows++;
        }
        if (rows == 0) return;
        final boolean open = prefs.moreRowsOpen();
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(ui.dp(14), ui.dp(10), ui.dp(16), ui.dp(10));
        head.setFocusable(true);
        head.setClickable(true);
        android.graphics.drawable.StateListDrawable fill = new android.graphics.drawable.StateListDrawable();
        fill.addState(new int[]{android.R.attr.state_focused}, ui.round(0x33FFFFFF, 14));
        fill.addState(new int[]{}, ui.round(0x14FFFFFF, 14));
        head.setBackground(ui.ripple(fill));
        ui.focusRing(head, 14);
        TextView arrow = ui.label(open ? "▾" : "▸", 15, Ui.TEXT, Ui.BOLD);
        arrow.setPadding(0, 0, ui.dp(10), 0);
        head.addView(arrow);
        head.addView(ui.label(getString(R.string.row_more), 15, Ui.TEXT, Ui.MEDIUM));
        TextView count = ui.label(getResources().getQuantityString(open ? R.plurals.row_more_open : R.plurals.row_more_folded, rows, rows), 12, Ui.MUTED, null);
        count.setPadding(ui.dp(12), 0, 0, 0);
        head.addView(count);
        head.setContentDescription(getString(R.string.row_more) + ", " + count.getText());
        focusKey(head, "more:head");
        head.setOnClickListener(v -> { prefs.setMoreRowsOpen(!open); renderPreservingScroll(); });
        head.setOnLongClickListener(v -> { arrangeRow(ROW_MORE, this::renderPreservingScroll); return true; });
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
        hlp.setMargins(gutter() - ui.dp(14), ui.dp(18), ui.dp(20), ui.dp(2));
        column.addView(head, hlp);
        if (open) column.addView(inside, new LinearLayout.LayoutParams(-1, -2));
    }

    /** Pick for me, as a card to press. */
    private View pickCard() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(rowTitle(getString(R.string.row_pick)));
        TextView go = chip(getString(R.string.row_pick_go), false);
        go.setOnClickListener(v -> pickForMe());
        focusKey(go, "more:pick");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(gutter(), ui.dp(10), 0, ui.dp(8));
        box.addView(go, lp);
        return box;
    }

    private static List<MediaItem> slice(List<MediaItem> l, int from, int to) {
        return from >= l.size() ? l : l.subList(from, Math.min(to, l.size()));
    }

    // ============================================================ continue watching

    /**
     * What was being watched in Phone TV's player: an unfinished movie or episode resumes where
     * it stopped; a finished episode offers the next one. Trakt's paused items (from any app
     * that reports to Trakt) join in when the user is signed in to Trakt.
     */
    private void continueRow(LinearLayout column) {
        List<MediaItem> items = new ArrayList<>();
        Map<String, Runnable> actions = new HashMap<>();
        final Map<String, Long> when = new HashMap<>();
        for (Progress.Entry e : Progress.of(this).recent()) {
            MediaItem m = e.item();
            when.put(m.id, e.updatedAt);
            if (e.finished()) {
                if (e.episodeId.isEmpty()) continue;
                CatalogRepository.Details d = catalog.cachedDetails(m);
                CatalogRepository.Episode next = d == null ? null : nextEpisode(d, e.episodeId);
                if (d != null && next == null) continue; // the show is done
                m.subtitle = next == null ? getString(R.string.continue_next) : getString(R.string.continue_next_episode, next.season, next.number);
                m.progressPercent = 0;
                actions.put(m.id, () -> openNextEpisode(m, e.episodeId));
            } else {
                m.subtitle = (e.episodeLabel.isEmpty() ? "" : e.episodeLabel + "  ·  ") + getString(R.string.continue_left, PlayerActivity.clock(e.durationMs - e.positionMs));
                m.progressPercent = Math.max(1, Math.round(e.fraction() * 100));
                actions.put(m.id, () -> resume(e));
            }
            items.add(m);
        }
        for (MediaItem m : traktPaused) {
            if (actions.containsKey(m.id) || Progress.of(this).removedSince(m.id, m.pausedAt)) continue;
            items.add(m);
            when.put(m.id, m.pausedAt);
            actions.put(m.id, () -> showDetails(m));
        }
        if (items.isEmpty()) return;
        // One line, newest first, wherever each was watched. One with no time known goes last.
        Collections.sort(items, (a, b) -> Long.compare(when.get(b.id), when.get(a.id)));
        column.addView(rowTitle(getString(R.string.row_continue)));
        LinearLayout row = rowContainer(column);
        int w = cardWidth(land() ? 280 : 236), h = w * 9 / 16;
        for (MediaItem m : items) {
            FrameLayout card = card();
            wideArt(card, m, w, true);
            if (m.progressPercent > 0) addProgressBar(card, w, m.progressPercent);
            if (m.subtitle != null && !m.subtitle.isEmpty()) {
                // "S2 E4 · 42:10 left" or "Next: S2 E5", in a small tag on the artwork.
                TextView tag = ui.label(m.subtitle, 11, Ui.TEXT, Ui.MEDIUM);
                tag.setMaxLines(1);
                tag.setEllipsize(TextUtils.TruncateAt.END);
                tag.setPadding(ui.dp(7), ui.dp(3), ui.dp(7), ui.dp(3));
                tag.setBackground(ui.round(0xB3000000, 8));
                FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
                tlp.setMargins(ui.dp(8), ui.dp(8), ui.dp(8), 0);
                card.addView(tag, tlp);
            }
            focusKey(card, "row" + rowSeq + ":" + m.id);
            Runnable go = actions.get(m.id);
            card.setOnClickListener(x -> go.run());
            card.setOnLongClickListener(x -> { continueOptions(m); return true; });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
            lp.rightMargin = ui.dp(10);
            row.addView(card, lp);
        }
    }

    /** Resume straight into the player when the saved link still works; otherwise pick a source again. */
    private void resume(Progress.Entry e) {
        final MediaItem m = e.item();
        String episode = e.episodeId.isEmpty() ? null : e.episodeId;
        if (e.url.isEmpty()) { showStreams(m, episode); return; }
        if (episode != null && catalog.cachedDetails(m) == null && !resumeAskedDetails) {
            // A show resumed straight from the home screen: fetch its episode list first (a moment),
            // so the player can offer Next episode and Episodes. If that fails, it plays without them.
            resumeAskedDetails = true;
            new Thread(() -> {
                try { catalog.details(m); } catch (IOException | JSONException | RuntimeException ignored) { /* plays without the list */ }
                main.post(() -> { resume(e); resumeAskedDetails = false; });
            }, "phonetv-resume").start();
            return;
        }
        String next = null, nextLabel = null;
        CatalogRepository.Details d = catalog.cachedDetails(m);
        if (episode != null && d != null) {
            CatalogRepository.Episode after = nextEpisode(d, episode);
            if (after != null) { next = after.id; nextLabel = Library.episodeLabel(after.season, after.number); }
        }
        startPlayer(m, episode, e.episodeLabel, e.url, e.headers, e.addon, e.positionMs, next, nextLabel);
    }

    private boolean resumeAskedDetails;

    private void openNextEpisode(MediaItem m, String lastEpisode) {
        io.execute(() -> {
            CatalogRepository.Details d;
            try { d = catalog.details(m); } catch (IOException | JSONException | RuntimeException ex) { d = null; }
            final CatalogRepository.Details found = d;
            main.post(() -> {
                CatalogRepository.Episode next = found == null ? null : nextEpisode(found, lastEpisode);
                if (next == null) { showDetails(m); return; }
                if (Prefs.PLAY_HERE.equals(prefs.playWith()) || Prefs.PLAY_ASK.equals(prefs.playWith())) showStreams(m, next.id);
                else openWith(prefs.playWith(), m, next.id);
            });
        });
    }

    void refreshTraktPaused() {
        if (!trakt.signedIn() && !simkl.signedIn()) { traktPaused = Collections.emptyList(); return; }
        io.execute(() -> {
            List<MediaItem> found = new ArrayList<>();
            try { if (trakt.signedIn()) found.addAll(trakt.paused()); } catch (IOException | JSONException | RuntimeException ignored) { }
            try { found.addAll(simkl.paused()); } catch (IOException | JSONException | RuntimeException ignored) { }
            main.post(() -> { traktPaused = found; if (tab == TAB_FOR_YOU) news(); });
        });
    }

    private void continueOptions(MediaItem m) {
        showNotice(m.title, m.subtitle, new String[]{getString(R.string.continue_details), getString(R.string.continue_remove)},
                new Runnable[]{() -> showDetails(m), () -> { Progress.of(this).remove(m.id); renderPreservingScroll(); }});
    }

    // ================================================================ add-on catalogs

    private final Map<String, List<MediaItem>> addonRows = new java.util.LinkedHashMap<>(); // "type|Add-on · Catalog" → titles
    private boolean addonRowsLoading;

    private void loadAddonRows() {
        if (addonRowsLoading) return;
        addonRowsLoading = true;
        io.execute(() -> {
            Map<String, List<MediaItem>> found = new java.util.LinkedHashMap<>();
            for (Addons.Addon a : Addons.of(this).all()) {
                if (!a.enabled || !a.resources.contains("catalog")) continue;
                for (Addons.Catalog c : a.catalogs) {
                    if (c.needsInput || !("movie".equals(c.type) || "series".equals(c.type))) continue;
                    try {
                        List<MediaItem> items = Addons.of(this).catalog(a, c);
                        if (!items.isEmpty()) found.put(c.type + "|" + c.name + " · " + a.name, items);
                    } catch (IOException | JSONException ignored) { /* skip this catalog */ }
                }
            }
            main.post(() -> {
                addonRowsLoading = false;
                addonRows.clear();
                addonRows.putAll(found);
                if (tab == TAB_MOVIES || tab == TAB_SHOWS) news();
                else if (tab == TAB_FOR_YOU && prefs.rowShown(ROW_SERVICES) && !Services.mine(prefs, this::hasApp).isEmpty()) news();
            });
        });
    }

    // ================================================================ on your services

    private final Map<String, List<MediaItem>> serviceRows = new HashMap<>();
    private final java.util.Set<String> serviceRowsAsked = new java.util.HashSet<>();

    /**
     * A row for each service the viewer has (Settings › Apps & services), like the home screen
     * of a TV that knows your subscriptions. What's on each comes from the add-ons' catalogs that
     * are about that service (a "Netflix" catalog), or, failing those, from TMDB when there's a key.
     */
    private void servicesRows(LinearLayout column) {
        java.util.Set<String> mine = Services.mine(prefs, this::hasApp);
        if (mine.isEmpty()) return;
        for (Services.Offer o : Services.offers(this)) {
            if (!mine.contains(o.name)) continue;
            List<List<MediaItem>> lists = new ArrayList<>();
            for (Map.Entry<String, List<MediaItem>> e : addonRows.entrySet()) {
                String named = e.getKey().substring(e.getKey().indexOf('|') + 1);
                int by = named.lastIndexOf(" · ");
                if (Services.mentions(by > 0 ? named.substring(0, by) : named, o.name)) lists.add(e.getValue());
            }
            List<MediaItem> items = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            // Films and shows taken in turn, so neither crowds the other out.
            for (int i = 0, added = 1; added > 0 && items.size() < 60; i++) {
                added = 0;
                for (List<MediaItem> l : lists) if (i < l.size()) { added++; if (seen.add(l.get(i).id)) items.add(l.get(i)); }
            }
            if (items.isEmpty()) {
                List<MediaItem> fromTmdb = serviceRows.get(o.name);
                if (fromTmdb != null) items.addAll(fromTmdb);
                else if (o.tmdb > 0 && !prefs.tmdbKey().isEmpty()) loadServiceRow(o);
            }
            for (MediaItem m : items) Services.noteOn(m.id, o.name);
            if (!items.isEmpty()) posterRow(column, getString(R.string.row_on_service, o.name), items);
        }
    }

    private void loadServiceRow(Services.Offer o) {
        if (!serviceRowsAsked.add(o.name)) return;
        final String key = prefs.tmdbKey();
        io.execute(() -> {
            List<MediaItem> films = new ArrayList<>(), shows = new ArrayList<>();
            try { films = tmdbByService(key, false, o.tmdb, 1); } catch (IOException | JSONException | RuntimeException none) { /* shows may still come */ }
            try { shows = tmdbByService(key, true, o.tmdb, 1); } catch (IOException | JSONException | RuntimeException none) { /* films may have */ }
            final List<MediaItem> both = new ArrayList<>();
            for (int i = 0; i < Math.max(films.size(), shows.size()); i++) {
                if (i < films.size()) both.add(films.get(i));
                if (i < shows.size()) both.add(shows.get(i));
            }
            main.post(() -> {
                serviceRows.put(o.name, both);
                if (!both.isEmpty() && tab == TAB_FOR_YOU) news();
            });
        });
    }

    private void addonRowsFor(LinearLayout column, String type) {
        for (Map.Entry<String, List<MediaItem>> e : addonRows.entrySet()) {
            if (!e.getKey().startsWith(type + "|")) continue;
            posterRow(column, e.getKey().substring(type.length() + 1), e.getValue());
        }
    }

    private void restartHeroTimer() {
        main.removeCallbacks(heroAdvance);
        if (heroItems.size() > 1) main.postDelayed(heroAdvance, HERO_INTERVAL_MS);
    }

    private void setTopBarVisible(boolean visible) {
        if (topBar == null || visible == !topBarHidden) return;
        topBarHidden = !visible;
        topBar.animate().translationY(visible ? 0 : -topBar.getHeight()).alpha(visible ? 1f : 0f).setDuration(200).start();
    }

    // ===================================================================== top bar

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(gutter() - ui.dp(4), insetTop + ui.dp(10), insetRight + ui.dp(land() ? prefs.wideMargins() ? 36 : 20 : 16), ui.dp(12));
        bar.setBackground(Ui.gradient(GradientDrawable.Orientation.TOP_BOTTOM, 0xCC000000, 0x00000000));

        if (tabShown(TAB_DISCOVER)) bar.addView(focusKey(roundIcon(android.R.drawable.ic_menu_search, v -> { tab = TAB_DISCOVER; render(); }), "top:search"),
                new LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)));

        HorizontalScrollView tabsScroller = new HorizontalScrollView(this);
        tabsScroller.setHorizontalScrollBarEnabled(false);
        LinearLayout tabs = new LinearLayout(this);
        tabs.setPadding(ui.dp(8), 0, 0, 0);
        // Tabs keep the numbers they were given as they were added; this is the order they're shown in.
        // Channels sits second: it's the tab for someone who doesn't want to choose.
        for (final int i : TAB_ORDER) {
            if (!tabShown(i)) continue;
            final int index = i;
            boolean selected = i == tab;
            // Google TV style: tabs are plain text (current one brighter); only the tab under
            // the remote or finger gets a light pill with dark text.
            TextView chip = ui.label(getString(TAB_LABELS[i]), 13, Ui.TEXT, selected ? Ui.BOLD : Ui.MEDIUM);
            int[][] states = {{android.R.attr.state_focused}, {android.R.attr.state_pressed}, {}};
            chip.setTextColor(new ColorStateList(states, new int[]{Ui.ON_LIGHT, Ui.ON_LIGHT, selected ? Ui.TEXT : Ui.MUTED}));
            android.graphics.drawable.StateListDrawable pill = new android.graphics.drawable.StateListDrawable();
            pill.addState(states[0], ui.here(16));
            pill.addState(states[1], ui.round(0xE6FFFFFF, 16));
            chip.setPadding(ui.dp(13), ui.dp(6), ui.dp(13), ui.dp(6));
            chip.setBackground(pill);
            chip.setRevealOnFocusHint(false);
            chip.setFocusable(true);
            focusKey(chip, "tab:" + i);
            if (selected) chip.setId(selectedChipId);
            if (heroWatchId != 0) chip.setNextFocusDownId(heroWatchId);
            chip.setOnFocusChangeListener((v, has) -> {
                Ui.lift(v, has);
                if (!has) return;
                setTopBarVisible(true);
                setHeroCollapsed(true);
                // Resting on a tab opens it. The short wait lets the remote pass over tabs on its way to another.
                main.removeCallbacks(tabFollow);
                if (index == tab || !prefs.tabsFollowFocus()) return;
                tabFollow = () -> { if (v.isFocused() && tab != index) v.performClick(); };
                main.postDelayed(tabFollow, TAB_FOLLOW_MS);
            });
            chip.setOnClickListener(v -> {
                if (tab == index) return;
                tab = index;
                heroIndex = 0;
                render();
                if (tab == TAB_LIBRARY) refreshHistory();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = ui.dp(2);
            tabs.addView(chip, lp);
        }
        tabsScroller.addView(tabs);
        bar.addView(tabsScroller, new LinearLayout.LayoutParams(0, -2, 1));

        TextClock clock = new TextClock(this);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("H:mm");
        clock.setTextColor(Ui.TEXT);
        clock.setTypeface(Ui.MEDIUM);
        ui.text(clock, 14);
        clock.setPadding(ui.dp(8), 0, ui.dp(10), 0);
        bar.addView(clock);
        if (!prefs.weatherPlace().isEmpty()) {
            final TextView air = ui.label(Weather.known(prefs), 14, Ui.TEXT_DIM, Ui.MEDIUM);
            air.setContentDescription(getString(R.string.set_group_weather));
            air.setPadding(0, 0, ui.dp(10), 0);
            bar.addView(air);
            if (Weather.old(prefs)) io.execute(() -> {
                try { Weather.refresh(prefs); main.post(() -> air.setText(Weather.known(prefs))); } catch (IOException | JSONException | RuntimeException noAnswer) { /* the clock stands alone until it answers */ }
            });
        }

        if (Profiles.several(this)) {
            TextView me = ProfileScreen.avatar(this, Profiles.current(this), 30, 13);
            me.setOnClickListener(v -> showProfiles());
            me.setOnFocusChangeListener((v, has) -> { Motion.scale(v, has ? 1.12f : 1f); if (has) { setTopBarVisible(true); setHeroCollapsed(true); } });
            if (heroWatchId != 0) me.setNextFocusDownId(heroWatchId);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ui.dp(30), ui.dp(30));
            mlp.rightMargin = ui.dp(8);
            bar.addView(focusKey(me, "top:profile"), mlp);
        }
        bar.addView(focusKey(roundIcon(android.R.drawable.ic_menu_preferences, v -> showSettings()), "top:settings"),
                new LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)));
        return bar;
    }

    private ImageView roundIcon(int res, View.OnClickListener onClick) {
        ImageView iv = new Art(this);
        iv.setImageResource(res);
        iv.setImageTintList(ColorStateList.valueOf(Ui.TEXT));
        iv.setPadding(ui.dp(7), ui.dp(7), ui.dp(7), ui.dp(7));
        ui.roundButton(iv, 18, 0x26FFFFFF);
        if (heroWatchId != 0) iv.setNextFocusDownId(heroWatchId);
        iv.setOnFocusChangeListener((v, has) -> { Ui.lift(v, has); if (has) { setTopBarVisible(true); setHeroCollapsed(true); } });
        iv.setOnClickListener(onClick);
        return iv;
    }

    // ======================================================================== hero

    // The touch listener only feeds a GestureDetector; taps still route through performClick().
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private View buildHero() {
        DisplayMetrics dm = metrics();
        boolean land = land();
        // A little over half the screen, so "Your apps" and the first row sit above the fold.
        int layout = prefs.heroLayout();
        boolean full = land && layout == Prefs.HERO_FULL;
        boolean detailsRight = land && layout == Prefs.HERO_DETAILS_RIGHT;
        int height = land ? (int) (dm.heightPixels * (full ? 0.70f : 0.58f)) : Math.max(ui.dp(330), (int) (dm.widthPixels * 0.82f));
        heroHeightPx = heroFullHeightPx = height;
        heroCollapsed = false;
        boolean sideArt = land && !full;
        FrameLayout hero = new FrameLayout(this);
        heroFrame = hero;
        hero.setLayoutParams(new LinearLayout.LayoutParams(-1, height));

        // Artwork always keeps its top edge (faces, title treatments) and crops from the bottom.
        // Two layers, so a new title fades in over the old one instead of blinking.
        float keep = sideArt ? (detailsRight ? 0f : 1f) : 0.5f;
        stopTrailer();
        FrameLayout art = new FrameLayout(this);
        heroArtBox = art;
        art.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        art.setBackground(Ui.gradient(GradientDrawable.Orientation.TL_BR, 0xFF2F3D56, 0xFF1D2331, 0xFF28223B));
        heroArt = new ImageView[]{new Ui.TopCropImageView(this, keep), new Ui.TopCropImageView(this, keep)};
        heroArtFront = 0;
        for (ImageView layer : heroArt) art.addView(layer, new FrameLayout.LayoutParams(-1, -1));
        if (sideArt) {
            // Landscape: artwork fills the side opposite the details and its inner edge
            // dissolves into the page, so the picture has no hard border (see Settings for the side).
            int w = (int) (dm.widthPixels * HERO_ART_WIDTH);
            heroBackdropWidthPx = w;
            hero.addView(art, new FrameLayout.LayoutParams(w, -1, detailsRight ? Gravity.START : Gravity.END));
            int fadeW = (int) (w * 0.48f);
            View fade = new View(this);
            fade.setBackground(detailsRight
                    ? Ui.fade(true, Ui.BG, new float[]{0f, 0.24f, 0.54f, 0.78f, 1f}, new float[]{0f, 0.16f, 0.56f, 0.86f, 1f})
                    : Ui.fade(true, Ui.BG, new float[]{0f, 0.22f, 0.46f, 0.76f, 1f}, new float[]{1f, 0.86f, 0.56f, 0.16f, 0f}));
            FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(fadeW, -1, Gravity.START);
            flp.leftMargin = detailsRight ? w - fadeW : dm.widthPixels - w;
            hero.addView(fade, flp);
        } else {
            // Portrait, or the full-width banner option: artwork fills the banner.
            hero.addView(art, new FrameLayout.LayoutParams(-1, -1));
            if (full) {
                View left = new View(this); // darken the left so the details stay readable
                left.setBackground(Ui.gradient(GradientDrawable.Orientation.LEFT_RIGHT, Ui.bg(0xF0), Ui.bg(0x80), Ui.bg(0)));
                hero.addView(left, new FrameLayout.LayoutParams((int) (dm.widthPixels * 0.65f), -1));
            }
        }

        // Scrims: top for the menu, bottom for the text block and the hand-off to the rows.
        View top = new View(this);
        top.setBackground(Ui.gradient(GradientDrawable.Orientation.TOP_BOTTOM, Ui.bg(0xB3), Ui.bg(0x40), Ui.bg(0)));
        hero.addView(top, new FrameLayout.LayoutParams(-1, (int) (height * 0.35f)));
        View bottom = new View(this);
        bottom.setBackground(land
                ? Ui.fade(false, Ui.BG, new float[]{0f, 0.40f, 0.75f, 1f}, new float[]{0f, 0.22f, 0.62f, 1f})
                : Ui.fade(false, Ui.BG, new float[]{0f, 0.30f, 0.55f, 0.80f, 1f}, new float[]{0f, 0f, 0.40f, 0.90f, 1f}));
        hero.addView(bottom, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.BOTTOM | Gravity.START);
        if (detailsRight) info.setPadding(ui.dp(28), 0, insetRight + ui.dp(40), ui.dp(18));
        else info.setPadding(gutter(), 0, ui.dp(20), ui.dp(land ? 18 : 16));
        hero.addView(info, new FrameLayout.LayoutParams(land ? (int) (dm.widthPixels * 0.44f) : -1, -2,
                Gravity.BOTTOM | (detailsRight ? Gravity.END : Gravity.START)));

        heroLogo = new Ui.LogoView(this);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(
                (int) (dm.widthPixels * (land ? 0.26f : 0.55f)), ui.dp(land ? 56 : 68));
        logoLp.bottomMargin = ui.dp(8);
        info.addView(heroLogo, logoLp);

        heroTitle = ui.label("", 26, Ui.TEXT, Ui.BOLD);
        heroTitle.setMaxLines(2);
        heroTitle.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(heroTitle);

        heroMeta = ui.label("", 12, 0xFFDADCE0, Ui.MEDIUM);
        heroMeta.setPadding(0, ui.dp(3), 0, ui.dp(5));
        info.addView(heroMeta);

        heroSummary = ui.label("", land ? 15 : 14, Ui.TEXT_DIM, null);
        heroSummary.setLineSpacing(0, 1.15f);
        // A phone on its side is wide but short: one line less keeps the title clear of the top menu.
        heroSummary.setMaxLines(land && dm.heightPixels < ui.dp(500) ? 2 : 3);
        heroSummary.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(heroSummary);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setPadding(0, ui.dp(14), 0, 0);
        TextView watch = ui.primary(getString(R.string.hero_watch));
        watch.setOnClickListener(v -> { MediaItem m = currentHero(); if (m != null) play(m); });
        buttons.addView(watch);
        TextView details = ui.pill(getString(R.string.hero_details), 0x40FFFFFF, Ui.TEXT);
        details.setOnClickListener(v -> { MediaItem m = currentHero(); if (m != null) showDetails(m); });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2);
        dlp.leftMargin = ui.dp(8);
        buttons.addView(details, dlp);
        String mood = prefs.heroMood();
        TextView tune = ui.pill(moodLoading ? getString(R.string.mood_loading)
                : mood.isEmpty() ? getString(R.string.hero_tune) : "✎  " + mood, 0x26FFFFFF, Ui.TEXT);
        tune.setOnClickListener(v -> tuneHero());
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.leftMargin = ui.dp(8);
        buttons.addView(tune, tlp);
        info.addView(buttons);
        // Focus plumbing: names for focus restore, an explicit Up path to the tabs, and
        // focusing any banner button brings the page (and the top menu) back to the top.
        heroWatchId = View.generateViewId();
        watch.setId(heroWatchId);
        focusKey(watch, "hero:watch");
        focusKey(details, "hero:details");
        focusKey(tune, "hero:tune");
        for (View b : new View[]{watch, details, tune}) b.setNextFocusUpId(selectedChipId);
        if (!heroItems.isEmpty() && restoreFocusKey == null && !placeKept && autoFocusHero && (tvDevice || !root.isInTouchMode())) watch.post(watch::requestFocus);

        // Dots with previous/next arrows for mouse users (BlueStacks, Chromebooks).
        LinearLayout pager = new LinearLayout(this);
        pager.setGravity(Gravity.CENTER_VERTICAL);
        pager.setPadding(0, ui.dp(10), 0, 0);
        pager.addView(focusKey(pagerArrow("‹", -1), "hero:prev"), new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)));
        heroDots = new LinearLayout(this);
        heroDots.setGravity(Gravity.CENTER_VERTICAL);
        heroDots.setPadding(ui.dp(6), 0, ui.dp(1), 0);
        pager.addView(heroDots);
        pager.addView(focusKey(pagerArrow("›", 1), "hero:next"), new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)));
        if (heroItems.size() < 2) pager.setVisibility(View.GONE);
        info.addView(pager);
        heroButtons = buttons;
        heroPager = pager;

        if (heroItems.isEmpty()) {
            heroTitle.setText(R.string.app_name);
            heroMeta.setText(catalog.isFetching() ? getString(R.string.status_loading_title) : "");
            heroSummary.setText(R.string.hero_placeholder_desc);
            buttons.setVisibility(View.GONE);
            heroWatchId = 0; // nothing to focus in the banner yet
        }

        GestureDetector gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (heroItems.size() < 2 || Math.abs(vx) < Math.abs(vy) * 1.5f) return false;
                return stepHero(vx < 0 ? 1 : -1);
            }
            @Override public boolean onSingleTapUp(MotionEvent e) { return hero.performClick(); }
        });
        hero.setOnClickListener(v -> { MediaItem m = currentHero(); if (m != null) showDetails(m); });
        // Tapping the banner is for fingers. Anything clickable is also focusable unless told otherwise,
        // and the remote could land on the whole banner: nothing lit up, and no way up to the menu.
        hero.setFocusable(false);
        hero.setOnTouchListener((v, e) -> gestures.onTouchEvent(e));
        return hero;
    }

    /**
     * While the top menu has focus the banner tucks away its buttons and shrinks a
     * little, so "Your apps" slides up, as on Google TV. Any focus in the page restores it.
     */
    private void setHeroCollapsed(boolean collapsed) {
        if (heroFrame == null || collapsed == heroCollapsed || tab == TAB_APPS) return;
        heroCollapsed = collapsed;
        // Moving down into the rows ends the trailer; coming back to the banner offers it again.
        if (collapsed) stopTrailer(); else scheduleTrailer();
        int vis = collapsed ? View.GONE : View.VISIBLE;
        if (!heroItems.isEmpty()) {
            if (heroButtons != null) heroButtons.setVisibility(vis);
            if (heroPager != null && heroItems.size() > 1) heroPager.setVisibility(vis);
        }
        heroHeightPx = collapsed ? (int) (heroFullHeightPx * 0.80f) : heroFullHeightPx;
        heroFrame.getLayoutParams().height = heroHeightPx;
        heroFrame.requestLayout();
    }

    private TextView pagerArrow(String glyph, int step) {
        TextView a = ui.label(glyph, 18, Ui.TEXT, Ui.BOLD);
        a.setGravity(Gravity.CENTER);
        a.setBackground(ui.ripple(ui.round(0x26FFFFFF, 14)));
        a.setFocusable(true);
        ui.focusRing(a, 14);
        a.setContentDescription(getString(step < 0 ? R.string.previous : R.string.next));
        a.setOnClickListener(v -> stepHero(step));
        return a;
    }

    /** Moves the carousel by one and holds auto-advance off for a moment. */
    private boolean stepHero(int step) {
        int n = heroItems.size();
        if (n < 2) return false;
        showHero((heroIndex + step + n) % n);
        restartHeroTimer();
        return true;
    }

    private MediaItem currentHero() { return heroItems.isEmpty() ? null : heroItems.get(Math.min(heroIndex, heroItems.size() - 1)); }

    private void showHero(int index) {
        if (heroItems.isEmpty() || heroArt == null) return;
        heroIndex = index;
        MediaItem m = heroItems.get(index);
        heroTitle.setText(m.title);
        heroTitle.setVisibility(View.VISIBLE);
        heroLogo.setImageDrawable(null);
        heroLogo.setVisibility(View.GONE);
        heroMeta.setText(meta(m));
        heroSummary.setText(m.summary);
        bannerRatings(m);

        int screenW = metrics().widthPixels;
        // Portrait crops a 16:9 backdrop into a tall frame, so it needs ~1.75x screen width.
        int backdropW = heroBackdropWidthPx > 0 ? heroBackdropWidthPx : land() ? screenW : screenW * 7 / 4;
        showHeroArt(m.backdrop(backdropW), backdropW);
        // The banner after this one: fetched now, so the change is a clean cross-fade with no wait.
        if (heroItems.size() > 1) {
            MediaItem next = heroItems.get((index + 1) % heroItems.size());
            images.prefetch(next.backdrop(backdropW), backdropW, false);
            images.prefetch(next.logo(), screenW / 2, true);
        }
        final ImageView logo = heroLogo;
        final TextView title = heroTitle;
        images.load(heroLogo, m.logo(), screenW / 2, true, () -> { logo.setVisibility(View.VISIBLE); title.setVisibility(View.GONE); });

        heroDots.removeAllViews();
        for (int i = 0; i < heroItems.size(); i++) {
            View dot = new View(this);
            dot.setBackground(ui.round(i == index ? 0xFFFFFFFF : 0x66FFFFFF, 3));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(i == index ? ui.dp(16) : ui.dp(5), ui.dp(5));
            p.rightMargin = ui.dp(5);
            heroDots.addView(dot, p);
        }
        scheduleTrailer();
    }

    // ------------------------------------------------------------ banner trailer

    private static final long TRAILER_DELAY_MS = 3_000;
    private FrameLayout heroArtBox;
    private HeroTrailer trailer;
    private final Runnable trailerStart = this::startTrailer;

    /** Three seconds on a title, and its trailer takes over from the picture (when it has one and trailers are on). */
    private void scheduleTrailer() {
        stopTrailer();
        if (prefs.heroTrailer() != Prefs.TRAILER_OFF && !heroItems.isEmpty()) main.postDelayed(trailerStart, TRAILER_DELAY_MS);
    }

    void stopTrailer() {
        main.removeCallbacks(trailerStart);
        if (trailer != null) trailer.stop();
    }

    private void startTrailer() {
        if (!resumed || overlay != null || !heroOnScreen || heroCollapsed || heroArtBox == null || heroItems.isEmpty() || !hasWindowFocus()) return;
        if (tab != TAB_FOR_YOU && tab != TAB_MOVIES && tab != TAB_SHOWS) return;
        final MediaItem m = heroItems.get(Math.min(heroIndex, heroItems.size() - 1));
        final FrameLayout box = heroArtBox;
        if (trailer == null) trailer = new HeroTrailer(this);
        final HeroTrailer t = trailer;
        new Thread(() -> {
            final String yt = t.lookup(m);
            if (yt.isEmpty()) return; // no trailer: the picture stays
            main.post(() -> {
                // Still on the same title, same banner, and nothing has covered it meanwhile?
                if (box != heroArtBox || heroItems.isEmpty() || heroItems.get(Math.min(heroIndex, heroItems.size() - 1)) != m) return;
                if (!resumed || overlay != null || !heroOnScreen || heroCollapsed) return;
                main.removeCallbacks(heroAdvance); // hold this title while its trailer loads and plays
                t.play(box, m.id, yt, prefs.heroTrailer() == Prefs.TRAILER_MUTED, new HeroTrailer.Listener() {
                    @Override public void onPlaying() { main.removeCallbacks(heroAdvance); }
                    @Override public void onFinished(boolean played) {
                        if (played && heroItems.size() > 1 && heroOnScreen && overlay == null) showHero((heroIndex + 1) % heroItems.size());
                        restartHeroTimer();
                    }
                });
            });
        }, "phonetv-trailer").start();
    }

    /** Loads the next banner image into the hidden layer and cross-fades to it once it's ready. */
    private void showHeroArt(String url, int widthPx) {
        if (url == null) return;
        final ImageView[] layers = heroArt;
        final ImageView front = layers[heroArtFront], back = layers[1 - heroArtFront];
        if (front.getDrawable() == null) { images.load(front, url, widthPx, false, null); return; }
        images.load(back, url, widthPx, false, () -> {
            if (layers != heroArt) return; // the banner was rebuilt while this was loading
            back.animate().cancel();
            back.setAlpha(0f);
            back.bringToFront();
            back.animate().alpha(1f).setDuration(Motion.CROSSFADE).setInterpolator(Motion.STANDARD).start();
            heroArtFront = back == layers[0] ? 0 : 1;
        });
    }

    /** With an MDBList key and "on the banner" on, the banner's line gains the viewer's ratings once they arrive. */
    private void bannerRatings(MediaItem m) {
        if (prefs.mdbKey().isEmpty() || !prefs.mdbOnBanner() || m.id == null || !m.id.startsWith("tt")) return;
        io.execute(() -> {
            java.util.Map<String, String> r = MdbList.ratings(this, prefs, m);
            if (r.isEmpty()) return;
            StringBuilder sb = new StringBuilder();
            for (String src : MdbList.shown(prefs)) {
                String v = r.get(src);
                if (v != null) sb.append("  ·  ").append(MdbList.shortLabel(src)).append(' ').append(v);
            }
            if (sb.length() == 0) return;
            main.post(() -> {
                if (heroMeta == null || currentHero() != m) return; // the banner moved on
                String base = meta(m);
                if (!m.rating.isEmpty()) base = base.replace("  ·  ★ " + m.rating, "");
                heroMeta.setText(base + sb);
            });
        });
    }

    String meta(MediaItem m) {
        StringBuilder sb = new StringBuilder();
        if (!m.subtitle.isEmpty()) sb.append(m.subtitle);
        else sb.append(getString("episode".equals(m.type) ? R.string.meta_episode : m.isShow() ? R.string.meta_show : R.string.meta_movie));
        if (!m.year.isEmpty()) sb.append("  ·  ").append(m.year);
        if (!m.genres.isEmpty()) sb.append("  ·  ").append(m.genres);
        if (!m.rating.isEmpty()) sb.append("  ·  ★ ").append(m.rating);
        if (m.source == MediaItem.Source.PLEX) sb.append("  ·  Plex");
        return sb.toString();
    }

    // ================================================================ apps / tiles

    private View buildFavoritesRow() {
        LinearLayout row = rowContainer(null);
        View scroller = (View) row.getParent();
        // The app tiles follow the Card size setting, and are as big as the wide cards under them or some part of that.
        int w = cardWidth((land() ? 280 : 236) * Prefs.APP_SIZES[prefs.appSize()] / 100f), h = w * 9 / 16;
        for (AppRepository.App a : apps.favorites()) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
            lp.rightMargin = ui.dp(10);
            row.addView(appTile(a, h, true), lp);
        }
        boolean empty = apps.favoriteCount() == 0;
        FrameLayout add = new FrameLayout(this);
        add.setBackground(ui.round(0x26FFFFFF, ui.cardRadius));
        add.setForeground(ui.ripple(null));
        add.setClipToOutline(true);
        TextView plus = ui.label(empty ? getString(R.string.fav_add_tile) : "+", empty ? 13 : 24, Ui.TEXT, null);
        plus.setGravity(Gravity.CENTER);
        add.addView(plus, new FrameLayout.LayoutParams(-1, -1));
        ui.focusable(add);
        focusKey(add, "fav:+");
        if (heroWatchId != 0) add.setNextFocusUpId(heroWatchId);
        add.setOnClickListener(v -> { tab = TAB_APPS; render(); toast(getString(R.string.fav_add_hint)); });
        row.addView(add, new LinearLayout.LayoutParams(empty ? w * 3 / 2 : h, h));
        return scroller;
    }

    private View appTile(AppRepository.App app, int heightPx, boolean onShelf) {
        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(ui.round(Ui.SURFACE, ui.cardRadius));
        tileArt.bind(tile, app, heightPx, prefs.tvStyleTiles());
        if (!onShelf && apps.isFavorite(app.pkg)) tile.addView(badge("★"), new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
        if (!onShelf && app.tvEdition) tile.addView(badge("TV"), new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        tile.setClipToOutline(true);
        ui.focusable(tile);
        tile.setTag(app); // read by the remote's MENU key
        focusKey(tile, (onShelf ? "fav:" : "app:") + app.pkg);
        if (onShelf && heroWatchId != 0) tile.setNextFocusUpId(heroWatchId); // Up from the shelf always reaches the banner
        tile.setOnClickListener(v -> { if (!launch(app)) toast(getString(R.string.open_failed, app.label)); });
        tile.setOnLongClickListener(v -> { showAppMenu(app); return true; });
        return tile;
    }

    private TextView badge(String s) {
        TextView b = ui.label(s, 9, Ui.TEXT, Ui.BOLD);
        b.setPadding(ui.dp(5), ui.dp(1), ui.dp(5), ui.dp(1));
        b.setBackground(ui.round(0x99000000, 6));
        return b;
    }

    // ===================================================================== discover

    private static final String[] GENRES = {"Action", "Adventure", "Animation", "Biography", "Comedy", "Crime", "Documentary",
            "Drama", "Family", "Fantasy", "History", "Horror", "Mystery", "Romance", "Sci-Fi", "Sport", "Thriller", "War", "Western"};
    private static final int BY_POPULAR = 0, BY_RATING = 1, BY_YEAR = 2, BY_SERVICE = 3;
    /** Streaming services for TMDB's "where to watch" (needs the user's TMDB key). TMDB provider ids. */
    private static final String[] SERVICES = {"Netflix", "Prime Video", "Disney+", "Max", "Apple TV+", "Hulu", "Paramount+", "Peacock"};
    private static final int[] SERVICE_IDS = {8, 9, 337, 1899, 350, 15, 531, 386};
    private String discoverQuery = "";
    private boolean discoverShows;
    private int discoverBy = BY_POPULAR, discoverPick = -1; // genre, year or service index; -1 = all
    private final List<MediaItem> discovered = new ArrayList<>();
    private String discoverKey = "", discoverError;
    private String discoverLoadingKey; // the choice a page is being fetched for, if any
    private boolean discoverEnd;

    /**
     * Search and browse: a search box for titles and actors on top; under it,
     * chips to pick movies or shows, how to sort, and a genre, year or streaming service,
     * and a grid of what matches that keeps going as far as the catalog does.
     */
    private void buildDiscoverTab(LinearLayout column) {
        int g = gutter();
        EditText box = new EditText(this);
        box.setSingleLine(true);
        box.setTextColor(Ui.TEXT);
        box.setHintTextColor(Ui.MUTED);
        box.setHint(R.string.discover_search_hint);
        ui.text(box, 14);
        box.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        box.setPadding(ui.dp(16), 0, ui.dp(16), 0);
        box.setBackground(ui.round(Ui.SURFACE, 22));
        box.setText(discoverQuery);
        keyboardOnSelect(box);
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.addView(box, new LinearLayout.LayoutParams(0, ui.dp(44), 1));
        ImageView mic = roundIcon(android.R.drawable.ic_btn_speak_now, v -> startVoiceSearch());
        mic.setContentDescription(getString(R.string.voice_search));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44));
        mlp.leftMargin = ui.dp(10);
        searchRow.addView(mic, mlp);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.setMargins(g, ui.dp(6), insetRight + ui.dp(20), ui.dp(4));
        column.addView(searchRow, slp);

        searchResults = new LinearLayout(this);
        searchResults.setOrientation(LinearLayout.VERTICAL);
        column.addView(searchResults);
        final LinearLayout browse = new LinearLayout(this);
        browse.setOrientation(LinearLayout.VERTICAL);
        column.addView(browse);
        appGrid = null;
        searchElsewhere(discoverQuery);
        browse.setVisibility(discoverQuery.trim().length() >= 3 ? View.GONE : View.VISIBLE);
        box.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence t, int a, int b, int c) {
                discoverQuery = t.toString();
                browse.setVisibility(discoverQuery.trim().length() >= 3 ? View.GONE : View.VISIBLE);
                searchElsewhere(discoverQuery);
            }
            @Override public void afterTextChanged(Editable e) {}
        });

        // One tap to stop choosing: a suggestion drawn from what they've watched.
        TextView pickForMe = ui.primary("🎲  " + getString(R.string.pick_title));
        focusKey(pickForMe, "disc:pick-for-me");
        pickForMe.setOnClickListener(v -> pickForMe());
        LinearLayout pickRow = new LinearLayout(this);
        pickRow.setPadding(g, ui.dp(10), 0, ui.dp(2));
        pickRow.addView(pickForMe);
        browse.addView(pickRow);

        // What to browse
        LinearLayout typeBar = chipBar(browse);
        addChoice(typeBar, "disc:type:0", getString(R.string.tab_movies), !discoverShows, () -> { discoverShows = false; discoverPick = discoverBy == BY_SERVICE ? discoverPick : -1; restartDiscover(); });
        addChoice(typeBar, "disc:type:1", getString(R.string.tab_shows), discoverShows, () -> { discoverShows = true; discoverPick = discoverBy == BY_SERVICE ? discoverPick : -1; restartDiscover(); });
        LinearLayout sortBar = chipBar(browse);
        String[] sorts = {getString(R.string.discover_popular), getString(R.string.discover_rated), getString(R.string.discover_year), getString(R.string.discover_service)};
        for (int i = 0; i < sorts.length; i++) {
            final int by = i;
            addChoice(sortBar, "disc:by:" + i, sorts[i], discoverBy == i, () -> { discoverBy = by; discoverPick = -1; restartDiscover(); });
        }
        LinearLayout pickBar = chipBar(browse);
        String[] picks;
        if (discoverBy == BY_YEAR) {
            int now = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);
            picks = new String[30];
            for (int i = 0; i < picks.length; i++) picks[i] = String.valueOf(now - i);
        } else if (discoverBy == BY_SERVICE) {
            picks = SERVICES;
        } else {
            picks = GENRES;
        }
        if (discoverBy != BY_YEAR && discoverBy != BY_SERVICE) {
            addChoice(pickBar, "disc:pick:-1", getString(R.string.discover_all_genres), discoverPick < 0, () -> { discoverPick = -1; restartDiscover(); });
        }
        if ((discoverBy == BY_YEAR || discoverBy == BY_SERVICE) && discoverPick < 0) discoverPick = 0;
        for (int i = 0; i < picks.length; i++) {
            final int pick = i;
            addChoice(pickBar, "disc:pick:" + i, picks[i], discoverPick == i, () -> { discoverPick = pick; restartDiscover(); });
        }

        if (discoverBy == BY_SERVICE && prefs.tmdbKey().isEmpty()) {
            browse.addView(emptyNote(getString(R.string.discover_needs_tmdb)));
            return;
        }
        String key = discoverShows + "|" + discoverBy + "|" + discoverPick;
        if (!key.equals(discoverKey)) { discoverKey = key; discovered.clear(); discoverEnd = false; discoverError = null; loadDiscover(); }
        boolean discoverLoading = discoverKey.equals(discoverLoadingKey);
        if (discovered.isEmpty()) {
            // While the first page loads, the grid's outline holds its place.
            if (discoverLoading) browse.addView(Loading.posters(this, gridPlan(cardWidth(land() ? 116 : 104)), 2));
            else browse.addView(emptyNote(discoverError != null ? discoverError : getString(R.string.library_none_match)));
            return;
        }
        int[] plan = gridPlan(cardWidth(land() ? 116 : 104));
        List<View> cells = new ArrayList<>();
        for (MediaItem m : discovered) cells.add(posterCell(m, "disc:t:" + m.id, m.year, plan[1], () -> showDetails(m), null));
        addGrid(browse, cells, plan);
        if (!discoverEnd) {
            TextView more = chip(getString(discoverLoading ? R.string.discover_loading : R.string.discover_more), false);
            focusKey(more, "disc:more");
            more.setOnClickListener(v -> loadDiscover());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(g, ui.dp(12), 0, ui.dp(12));
            browse.addView(more, lp);
        }
    }

    LinearLayout chipBar(LinearLayout parent) {
        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setClipToPadding(false);
        strip.setPadding(gutter(), ui.dp(8), insetRight + ui.dp(20), ui.dp(2));
        LinearLayout row = new LinearLayout(this);
        strip.addView(row);
        parent.addView(strip);
        return row;
    }

    void addChoice(LinearLayout row, String key, String label, boolean chosen, Runnable pick) {
        TextView chip = chip(label, chosen);
        focusKey(chip, key);
        chip.setOnClickListener(v -> { restoreFocusKey = key; pick.run(); });
        row.addView(chip, chipSpacing(6));
        if (chosen) row.setTag(R.id.selected_chip, chip);
    }

    private void restartDiscover() { renderPreservingScroll(); }

    private void loadDiscover() {
        final String key = discoverKey;
        if (key.equals(discoverLoadingKey)) return;
        discoverLoadingKey = key;
        final boolean shows = discoverShows;
        final int by = discoverBy, pick = discoverPick, skip = discovered.size();
        final String tmdb = prefs.tmdbKey();
        io.execute(() -> {
            List<MediaItem> page;
            String problem = null;
            try {
                String type = shows ? "series" : "movie";
                if (by == BY_SERVICE) page = tmdbByService(tmdb, shows, SERVICE_IDS[Math.max(0, pick)], skip / 20 + 1);
                else if (by == BY_YEAR) page = CatalogRepository.browse(type, "year", String.valueOf(java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) - Math.max(0, pick)), skip);
                else page = CatalogRepository.browse(type, by == BY_RATING ? "imdbRating" : "top", pick < 0 ? null : GENRES[pick], skip);
            } catch (IOException | JSONException | RuntimeException e) {
                page = new ArrayList<>();
                problem = getString(R.string.discover_failed, CatalogRepository.describe(e instanceof IOException || e instanceof JSONException ? e : new IOException(e.getMessage())));
            }
            final List<MediaItem> got = page;
            final String err = problem;
            main.post(() -> {
                if (key.equals(discoverLoadingKey)) discoverLoadingKey = null;
                if (!key.equals(discoverKey)) return; // the choice changed meanwhile
                java.util.Set<String> have = new java.util.HashSet<>();
                for (MediaItem m : discovered) have.add(m.id);
                int before = discovered.size();
                for (MediaItem m : got) if (have.add(m.id)) discovered.add(m);
                if (discovered.size() == before) discoverEnd = true;
                discoverError = err;
                if (tab == TAB_DISCOVER) renderPreservingScroll();
            });
        });
    }

    /** One page of what a streaming service carries (TMDB "where to watch"), as IMDb-numbered titles. */
    private static List<MediaItem> tmdbByService(String key, boolean shows, int provider, int page) throws IOException, JSONException {
        String kind = shows ? "tv" : "movie";
        String region = java.util.Locale.getDefault().getCountry().isEmpty() ? "US" : java.util.Locale.getDefault().getCountry();
        JSONObject o = new JSONObject(new String(Http.get("https://api.themoviedb.org/3/discover/" + kind + "?api_key=" + key
                + "&with_watch_providers=" + provider + "&watch_region=" + region + "&sort_by=popularity.desc&page=" + page), java.nio.charset.StandardCharsets.UTF_8));
        JSONArray results = o.optJSONArray("results");
        List<MediaItem> out = new ArrayList<>();
        if (results == null) return out;
        for (int i = 0; i < results.length(); i++) {
            JSONObject r = results.getJSONObject(i);
            try {
                JSONObject ext = new JSONObject(new String(Http.get("https://api.themoviedb.org/3/" + kind + "/" + r.getInt("id") + "/external_ids?api_key=" + key), java.nio.charset.StandardCharsets.UTF_8));
                String imdb = ext.optString("imdb_id", "");
                if (!imdb.startsWith("tt")) continue;
                String date = r.optString(shows ? "first_air_date" : "release_date", "");
                MediaItem m = MediaItem.catalog(imdb, shows ? "series" : "movie", r.optString(shows ? "name" : "title"), date.length() >= 4 ? date.substring(0, 4) : "");
                m.summary = r.optString("overview", "");
                out.add(m);
            } catch (IOException | JSONException skip) { /* one title fewer */ }
        }
        return out;
    }

    private void buildAppsTab(LinearLayout column) {
        int g = gutter();
        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setTextColor(Ui.TEXT);
        search.setHintTextColor(Ui.MUTED);
        search.setHint(Features.on(this, Features.MOVIES) ? R.string.apps_search_hint : R.string.apps_search_only);
        ui.text(search, 14);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setPadding(ui.dp(16), 0, ui.dp(16), 0);
        search.setBackground(ui.round(Ui.SURFACE, 22));
        search.setText(appFilter);
        keyboardOnSelect(search);
        // The box and a mic beside it. The mic opens the system's own speech screen, so it
        // works the same on phones and TV boxes, and needs no microphone permission here.
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.addView(search, new LinearLayout.LayoutParams(0, ui.dp(44), 1));
        ImageView mic = roundIcon(android.R.drawable.ic_btn_speak_now, v -> startVoiceSearch());
        mic.setContentDescription(getString(R.string.voice_search));
        mic.setOnFocusChangeListener(null);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44));
        mlp.leftMargin = ui.dp(10);
        searchRow.addView(mic, mlp);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.setMargins(g, ui.dp(6), insetRight + ui.dp(20), ui.dp(6));
        column.addView(searchRow, slp);

        TextView hint = ui.label(getString(R.string.apps_hint), 11, Ui.MUTED, null);
        hint.setPadding(g, ui.dp(2), ui.dp(20), ui.dp(14));
        column.addView(hint);

        // Actors and titles matching the search, above the apps. Filled from the network, so
        // they arrive a moment after typing stops.
        searchResults = new LinearLayout(this);
        searchResults.setOrientation(LinearLayout.VERTICAL);
        column.addView(searchResults);

        appGrid = new LinearLayout(this);
        appGrid.setOrientation(LinearLayout.VERTICAL);
        appGrid.setPadding(g - ui.dp(5), 0, insetRight + ui.dp(15), 0);
        column.addView(appGrid);
        renderAppGrid();
        searchElsewhere(appFilter);

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { appFilter = s.toString(); renderAppGrid(); searchElsewhere(appFilter); }
            @Override public void afterTextChanged(Editable e) {}
        });
    }

    private LinearLayout searchResults;
    private int searchTicket;                               // newer typing makes older answers stale
    private String shownSearch = "";
    private List<Library.Person> foundActors = Collections.emptyList();
    private List<MediaItem> foundTitles = Collections.emptyList();
    private List<Vod.Entry> foundOwn = Collections.emptyList();
    private List<Iptv.Channel> foundChannels = Collections.emptyList();
    private List<Iptv.Airing> foundAirings = Collections.emptyList();

    /** How long typing must pause before the network is asked. */
    private static final int SEARCH_PAUSE_MS = 300;
    private static final int SEARCHES_KEPT = 24;

    /** What one search found. Each part is null until its lookup has answered. */
    private static final class Found {
        List<MediaItem> films, shows;
        List<Library.Person> actors;
        List<Vod.Entry> own; // from the viewer's playlists
        List<Iptv.Channel> channels;
        List<Iptv.Airing> airings;

        boolean complete() { return films != null && shows != null && actors != null; }

        List<MediaItem> titles() {
            List<MediaItem> all = new ArrayList<>();
            if (films != null) all.addAll(films);
            if (shows != null) all.addAll(shows);
            return all;
        }
    }

    /** Recent searches, so going back to one (or deleting a letter) costs nothing. */
    private final Map<String, Found> searched = new java.util.LinkedHashMap<String, Found>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Found> eldest) { return size() > SEARCHES_KEPT; }
    };

    /** Three lookups at a time: films, shows and actors, none waiting on another. */
    private final ExecutorService lookups = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "search");
        t.setDaemon(true);
        return t;
    });

    /**
     * Looks the typed text up as movies, as shows (the catalog, which also matches cast
     * names) and as actors (Wikidata), once typing has paused. The three are asked at once
     * and each is shown as soon as it answers; titles don't wait for the slower actor search.
     */
    private void searchElsewhere(String typed) {
        final String q = typed.trim();
        final int ticket = ++searchTicket;
        if (q.length() < 3) { foundActors = Collections.emptyList(); foundTitles = Collections.emptyList(); foundOwn = Collections.emptyList(); foundChannels = Collections.emptyList(); foundAirings = Collections.emptyList(); shownSearch = ""; searchingFor = null; searchedFor = null; fillSearchResults(); return; }
        if (q.equalsIgnoreCase(shownSearch)) { fillSearchResults(); return; } // a rebuild of the tab, same words
        final String key = q.toLowerCase(Locale.ROOT);
        Found before = searched.get(key);
        if (before != null && before.complete()) { showFound(q, before); return; }
        searchingFor = q;
        searchedFor = null;
        fillSearchResults();
        main.postDelayed(() -> {
            if (ticket != searchTicket) return;
            final Found found = new Found();
            lookups.execute(() -> {
                final boolean kidsfilms = kidsNow();
                List<MediaItem> films = kidsfilms ? Profiles.forKids(titlesFor("movie", q)) : titlesFor("movie", q);
                main.post(() -> { found.films = films; landed(ticket, q, key, found); });
            });
            lookups.execute(() -> {
                final boolean kidsshows = kidsNow();
                List<MediaItem> shows = kidsshows ? Profiles.forKids(titlesFor("series", q)) : titlesFor("series", q);
                main.post(() -> { found.shows = shows; landed(ticket, q, key, found); });
            });
            if (Vod.of(this).any() && !kidsNow()) lookups.execute(() -> {
                final List<Vod.Entry> own = Vod.of(this).search(false, q, 15);
                own.addAll(Vod.of(this).search(true, q, 15));
                main.post(() -> { found.own = own; landed(ticket, q, key, found); });
            });
            if (Iptv.of(this).any() && !kidsNow()) lookups.execute(() -> {
                final List<Iptv.Channel> channels = Iptv.of(this).search(q, 20);
                main.post(() -> { found.channels = channels; landed(ticket, q, key, found); });
                final List<Iptv.Airing> airings = Iptv.of(this).programmes(q, 20, System.currentTimeMillis());
                main.post(() -> { found.airings = airings; landed(ticket, q, key, found); });
            });
            lookups.execute(() -> {
                List<Library.Person> actors;
                try { actors = people.search(q); } catch (IOException | JSONException | RuntimeException e) { actors = Collections.emptyList(); }
                final List<Library.Person> a = actors;
                main.post(() -> { found.actors = a; landed(ticket, q, key, found); });
            });
        }, SEARCH_PAUSE_MS);
    }

    private static List<MediaItem> titlesFor(String type, String q) {
        try { return CatalogRepository.search(type, q); }
        catch (IOException | JSONException | RuntimeException unanswered) { return Collections.emptyList(); } // the other type may still answer
    }

    /** One of the three lookups has answered. */
    private void landed(int ticket, String q, String key, Found found) {
        if (found.complete()) searched.put(key, found);
        if (ticket == searchTicket) showFound(q, found);
    }

    /** What is being looked up right now, and what the last finished search was for; either may be null. */
    private String searchingFor, searchedFor;

    private void showFound(String q, Found found) {
        foundTitles = found.titles();
        foundOwn = found.own == null ? Collections.<Vod.Entry>emptyList() : found.own;
        foundChannels = found.channels == null ? Collections.<Iptv.Channel>emptyList() : found.channels;
        foundAirings = found.airings == null ? Collections.<Iptv.Airing>emptyList() : found.airings;
        foundActors = found.actors == null ? Collections.<Library.Person>emptyList() : found.actors;
        if (found.complete()) { shownSearch = q; searchingFor = null; searchedFor = q; }
        fillSearchResults();
    }

    private void fillSearchResults() {
        if (searchResults == null) return;
        View focused = focused();
        boolean inside = focused != null && isInside(focused, searchResults);
        // More results can land while one is in focus; it keeps the focus.
        Object held = null;
        for (View at = focused; inside && held == null && at != searchResults; at = (View) at.getParent()) held = at.getTag(R.id.search_item);
        View again = null;
        searchResults.removeAllViews();
        int g = gutter();
        if (!foundActors.isEmpty()) {
            searchResults.addView(rowTitle(getString(R.string.search_actors)));
            LinearLayout row = searchShelf(g);
            int size = cardWidth(land() ? 88 : 72);
            for (Library.Person p : foundActors) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size + ui.dp(30), -2);
                lp.rightMargin = ui.dp(8);
                View cell = personCell(p, null, size, () -> showPerson(p));
                cell.setTag(R.id.search_item, "person:" + p.id);
                if (("person:" + p.id).equals(held)) again = cell;
                row.addView(cell, lp);
            }
        }
        if (!foundTitles.isEmpty()) {
            searchResults.addView(rowTitle(getString(R.string.search_titles)));
            LinearLayout row = searchShelf(g);
            int w = cardWidth(land() ? 116 : 104);
            for (MediaItem m : foundTitles) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, -2);
                lp.rightMargin = ui.dp(12);
                View cell = posterCell(m, null, m.year, w, () -> showDetails(m), null);
                cell.setTag(R.id.search_item, Library.key(m));
                if (Library.key(m).equals(held)) again = cell;
                row.addView(cell, lp);
            }
        }
        if (!foundOwn.isEmpty()) {
            searchResults.addView(rowTitle(getString(R.string.vod_search_row)));
            LinearLayout row = searchShelf(g);
            int w = cardWidth(land() ? 116 : 104);
            for (Vod.Entry e : foundOwn) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, -2);
                lp.rightMargin = ui.dp(12);
                View cell = posterCell(e.item(), null, e.year, w, () -> openFromPlaylist(e), null);
                cell.setTag(R.id.search_item, e.id());
                if (e.id().equals(held)) again = cell;
                row.addView(cell, lp);
            }
        }
        if (!foundChannels.isEmpty()) {
            searchResults.addView(rowTitle(getString(R.string.search_channels)));
            LinearLayout row = searchShelf(g);
            int w = cardWidth(land() ? 150 : 128);
            for (Iptv.Channel c : foundChannels) again = held(row, liveTv().channelCell(c, c.group, w, null), w, "channel:" + c.key, held, again);
        }
        if (!foundAirings.isEmpty()) {
            searchResults.addView(rowTitle(getString(R.string.search_airings)));
            LinearLayout row = searchShelf(g);
            int w = cardWidth(land() ? 190 : 168);
            for (Iptv.Airing one : foundAirings) again = held(row, liveTv().airingCell(one, w), w, "airing:" + one.channel.key + one.show.start, held, again);
        }
        // Say what is happening: still looking, or looked and found nothing. Silence reads as broken.
        if (searchingFor != null) {
            searchResults.addView(Loading.line(this, getString(R.string.search_looking, searchingFor)), 0);
        } else if (searchedFor != null && foundActors.isEmpty() && foundTitles.isEmpty() && foundOwn.isEmpty() && foundChannels.isEmpty() && foundAirings.isEmpty()) {
            searchResults.addView(emptyNote(getString(R.string.search_nothing, searchedFor)), 0);
        }
        if (searchResults.getChildCount() > 0) searchResults.addView(rowTitle(getString(R.string.search_apps)));
        if (inside && usingRemote()) {
            if (again != null) again.requestFocus();
            else if (searchResults.findFocus() == null) searchResults.requestFocus(View.FOCUS_DOWN);
        }
        searchResults.post(images::flush);
    }

    /** Adds one result to its row. @return it, when it is the one the remote was on; otherwise what was found before */
    private View held(LinearLayout row, View cell, int w, String key, Object held, View again) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, -2);
        lp.rightMargin = ui.dp(10);
        cell.setTag(R.id.search_item, key);
        row.addView(cell, lp);
        return key.equals(held) ? cell : again;
    }

    private LinearLayout searchShelf(int g) {
        HorizontalScrollView shelf = new HorizontalScrollView(this);
        shelf.setHorizontalScrollBarEnabled(false);
        shelf.setClipToPadding(false);
        shelf.setClipChildren(false);
        shelf.setPadding(g, ui.dp(8), insetRight + ui.dp(12), ui.dp(12));
        shelf.setOnScrollChangeListener((v, x, y, ox, oy) -> images.flushSoon());
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        shelf.addView(row);
        searchResults.addView(shelf);
        return row;
    }

    /** Rebuilds only the grid, so typing in the search box doesn't lose focus. */
    private void renderAppGrid() {
        if (appGrid == null) return;
        appGrid.removeAllViews();
        String q = appFilter.toLowerCase(Locale.ROOT).trim();
        // Compact fits one more across and Large one fewer, so the Apps page grows and shrinks with the cards too.
        int size = prefs.cardSize();
        int cols = land() ? (size == 0 ? 7 : size == 2 ? 5 : 6) : (size == 0 ? 4 : 3);
        int avail = metrics().widthPixels - appGrid.getPaddingLeft() - appGrid.getPaddingRight();
        int tileH = (avail / cols - ui.dp(10)) * 9 / 16;
        int count = 0;
        LinearLayout row = null;
        for (AppRepository.App app : apps.visible()) {
            if (!app.label.toLowerCase(Locale.ROOT).contains(q)) continue;
            if (count % cols == 0) {
                row = new LinearLayout(this);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                rlp.bottomMargin = ui.dp(10);
                appGrid.addView(row, rlp);
            }
            row.addView(appTile(app, tileH, false), gridCell(tileH));
            count++;
        }
        if (row != null) while (row.getChildCount() < cols) row.addView(new View(this), gridCell(tileH));
        if (count == 0) {
            TextView empty = ui.label(getString(R.string.apps_empty), 13, Ui.MUTED, null);
            empty.setPadding(ui.dp(5), ui.dp(12), 0, 0);
            appGrid.addView(empty);
        }
    }

    private LinearLayout.LayoutParams gridCell(int h) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, h, 1);
        lp.setMargins(ui.dp(5), 0, ui.dp(5), 0);
        return lp;
    }

    // ============================================================== library tab

    private static final String PART_SAVED = "saved", PART_ACTORS = "actors", PART_HISTORY = "history", PART_COMPANIES = "companies";
    private static final int PART_COMPANIES_INDEX = 3, PART_SCENES_INDEX = 4;
    private static final int[] TITLE_SORTS = {R.string.sort_recent, R.string.sort_title, R.string.sort_newest, R.string.sort_rating};
    private static final int[] TITLE_SORT_VALUES = {Library.SORT_RECENT, Library.SORT_TITLE, Library.SORT_NEWEST, Library.SORT_RATING};
    private static final int[] ONLY_LABELS = {R.string.only_all, R.string.only_movies, R.string.only_shows};
    private static final int FROM_ALL = 0, FROM_PHONE_TV = 1, FROM_TRAKT = 2;
    private static final int[] FROM_LABELS = {R.string.from_all, R.string.from_phone_tv, R.string.from_trakt};
    private static final int[] HISTORY_SORTS = {R.string.sort_last_watched, R.string.sort_title, R.string.sort_most_watched};
    private static final java.util.regex.Pattern PLEX_EPISODE = java.util.regex.Pattern.compile("^S\\d+ · E\\d+");

    /**
     * The user's shelf in three parts: saved titles, saved actors, and watch history.
     * Each part remembers its own order; the chips beside the part names change it.
     */
    private void buildLibraryTab(LinearLayout column) {
        column.setClipChildren(false);
        int part = prefs.librarySection();
        LinearLayout bar = rowContainer(column);
        rowSeq--; // a row of controls, not a shelf of titles
        String[] parts = {getString(R.string.library_saved, library.titleCount()),
                getString(R.string.library_actors, library.peopleCount()), getString(R.string.library_history),
                getString(R.string.library_companies, library.companyCount()), getString(R.string.library_scenes, Scenes.of(this).count())};
        // Networks & studios joined later as part 3, scenes as 4; History reads better last.
        int[] shownOrder = {0, 1, PART_COMPANIES_INDEX, PART_SCENES_INDEX, 2};
        for (int n = 0; n < shownOrder.length; n++) {
            final int index = shownOrder[n];
            TextView chip = chip(parts[index], index == part);
            chip.setOnClickListener(v -> { prefs.setLibrarySection(index); renderPreservingScroll(); });
            focusKey(chip, "lib:part:" + index);
            bar.addView(chip, chipSpacing(n == shownOrder.length - 1 ? 18 : 6));
            if (index == part) bar.setTag(R.id.selected_chip, chip);
        }

        if (part == PART_SCENES_INDEX) {
            // Each title with saved scenes; its page has the scenes themselves, and its top 10.
            Scenes scenes = Scenes.of(this);
            // The all-time top 10 (ten scenes from anything, in the viewer's order) and everyone else's.
            if (scenes.count() >= Scenes.TOP) {
                boolean made = scenes.top(Scenes.ALL).size() == Scenes.TOP;
                TextView allTime = chip(getString(made ? R.string.scenes_all_open : R.string.scenes_all_make), false);
                allTime.setOnClickListener(v -> TopTen.show(this, Scenes.ALL, null, this::renderPreservingScroll));
                focusKey(allTime, "lib:allTime");
                bar.addView(allTime, chipSpacing(6));
            }
            TextView byCode = chip(getString(R.string.scenes_open_code), false);
            byCode.setOnClickListener(v -> TopTen.askForCode(this));
            focusKey(byCode, "lib:openTop");
            bar.addView(byCode, chipSpacing(6));
            TextView browse = chip(getString(R.string.scenes_browse), false);
            browse.setOnClickListener(v -> TopTen.browse(this));
            focusKey(browse, "lib:browseTops");
            bar.addView(browse, chipSpacing(6));
            List<MediaItem> titles = scenes.titles();
            if (titles.isEmpty()) { column.addView(emptyNote(getString(R.string.library_scenes_empty))); return; }
            int[] plan = gridPlan(cardWidth(land() ? 116 : 104));
            List<View> cells = new ArrayList<>();
            for (MediaItem m : titles) {
                int n = scenes.forTitle(m.id).size();
                String caption = scenes.top(m.id).isEmpty() ? getResources().getQuantityString(R.plurals.scenes_count, n, n) : getString(R.string.scenes_with_top, n);
                cells.add(posterCell(m, "lib:s:" + m.id, caption, plan[1], () -> showDetails(m), null));
            }
            addGrid(column, cells, plan);
            return;
        }

        if (part == PART_COMPANIES_INDEX) {
            boolean byName = prefs.librarySort(PART_COMPANIES) % 2 == 1;
            bar.addView(cycleChip("lib:sort", new int[]{R.string.sort_recent, R.string.sort_name}, byName ? 1 : 0, PART_COMPANIES), chipSpacing(6));
            if (library.companyCount() > 0) {
                TextView clear = chip(getString(R.string.library_clear_companies), false);
                clear.setOnClickListener(v -> showNotice(getString(R.string.library_clear_companies_title),
                        getString(R.string.library_clear_companies_body),
                        new String[]{getString(R.string.library_clear_companies), getString(R.string.cancel)},
                        new Runnable[]{() -> { library.clearCompanies(); renderPreservingScroll(); }, null}));
                focusKey(clear, "lib:clearCompanies");
                bar.addView(clear, chipSpacing(6));
            }
            List<Library.Company> saved = library.companies(byName);
            if (saved.isEmpty()) { column.addView(emptyNote(getString(R.string.library_companies_empty))); return; }
            int[] plan = gridPlan(cardWidth(land() ? 168 : 150));
            List<View> cells = new ArrayList<>();
            for (Library.Company c : saved) cells.add(companyCell(c, "lib:c:" + c.id, plan[1]));
            addGrid(column, cells, plan);
            return;
        }

        if (part == 0) {
            int sort = prefs.librarySort(PART_SAVED) % TITLE_SORTS.length, only = prefs.librarySort(PART_SAVED + "Only") % ONLY_LABELS.length;
            bar.addView(cycleChip("lib:sort", TITLE_SORTS, sort, PART_SAVED), chipSpacing(6));
            bar.addView(cycleChip("lib:only", ONLY_LABELS, only, PART_SAVED + "Only"), chipSpacing(6));
            // With Trakt connected, its watchlist and collection sit on the same shelf, sorted together.
            boolean hasTrakt = !traktWatchlist.isEmpty() || !traktCollection.isEmpty();
            int from = hasTrakt ? prefs.librarySort(PART_SAVED + "From") % FROM_LABELS.length : FROM_PHONE_TV;
            if (hasTrakt) bar.addView(cycleChip("lib:from", FROM_LABELS, from, PART_SAVED + "From"), chipSpacing(6));
            List<MediaItem> titles = new ArrayList<>();
            java.util.Set<String> mine = new java.util.HashSet<>(), seen = new java.util.HashSet<>();
            for (MediaItem m : library.titles(Library.SORT_RECENT, Library.ONLY_ALL)) {
                mine.add(m.id);
                if (from != FROM_TRAKT && seen.add(m.id)) titles.add(m);
            }
            if (from != FROM_PHONE_TV) {
                for (MediaItem m : traktWatchlist) if (seen.add(m.id)) titles.add(m);
                for (MediaItem m : traktCollection) if (seen.add(m.id)) titles.add(m);
            }
            titles = Library.sortTitles(Library.filter(titles, only), TITLE_SORT_VALUES[sort]);
            if (titles.isEmpty()) { column.addView(emptyNote(getString(library.titleCount() == 0 && !hasTrakt ? R.string.library_saved_empty : R.string.library_none_match))); return; }
            int[] plan = gridPlan(cardWidth(land() ? 116 : 104));
            List<View> cells = new ArrayList<>();
            for (MediaItem m : titles) cells.add(posterCell(m, "lib:t:" + Library.key(m), m.year, plan[1], () -> showDetails(m), mine.contains(m.id) ? null : "Trakt"));
            addGrid(column, cells, plan);
        } else if (part == 1) {
            boolean byName = prefs.librarySort(PART_ACTORS) % 2 == 1;
            bar.addView(cycleChip("lib:sort", new int[]{R.string.sort_recent, R.string.sort_name}, byName ? 1 : 0, PART_ACTORS), chipSpacing(6));
            TextView add = chip(getString(R.string.library_add_actor), false);
            add.setOnClickListener(v -> askActorName());
            focusKey(add, "lib:add");
            bar.addView(add, chipSpacing(6));
            if (library.peopleCount() > 0) {
                TextView clear = chip(getString(R.string.library_clear_actors), false);
                clear.setOnClickListener(v -> showNotice(getString(R.string.library_clear_actors_title),
                        getString(R.string.library_clear_actors_body),
                        new String[]{getString(R.string.library_clear_actors), getString(R.string.cancel)},
                        new Runnable[]{() -> { library.clearPeople(); renderPreservingScroll(); }, null}));
                focusKey(clear, "lib:clearActors");
                bar.addView(clear, chipSpacing(6));
            }
            List<Library.Person> actors = library.people(byName);
            if (actors.isEmpty()) { column.addView(emptyNote(getString(R.string.library_actors_empty))); return; }
            int[] plan = gridPlan(cardWidth(land() ? 116 : 104));
            List<View> cells = new ArrayList<>();
            for (Library.Person p : actors) cells.add(personCell(p, "lib:p:" + p.id, plan[1], () -> showPerson(p)));
            addGrid(column, cells, plan);
        } else {
            int sort = prefs.librarySort(PART_HISTORY) % HISTORY_SORTS.length;
            bar.addView(cycleChip("lib:sort", HISTORY_SORTS, sort, PART_HISTORY), chipSpacing(6));
            if (library.historyCount() > 0) {
                TextView clear = chip(getString(R.string.library_clear), false);
                clear.setOnClickListener(v -> showNotice(getString(R.string.library_clear_title), getString(R.string.library_clear_body),
                        new String[]{getString(R.string.library_clear), getString(R.string.cancel)},
                        new Runnable[]{() -> { library.clearHistory(); renderPreservingScroll(); }, null}));
                focusKey(clear, "lib:clear");
                bar.addView(clear, chipSpacing(6));
            }
            column.addView(emptyNote(historySources()));
            if (!traktWatchlist.isEmpty()) {
                // The Trakt watchlist: what the user means to watch, above what they have. One shelf,
                // so the watched titles under it stay in view and the order chip visibly does something.
                // By title it goes A to Z with them; otherwise it keeps Trakt's order, newest added first.
                List<MediaItem> toWatch = new ArrayList<>(traktWatchlist);
                if (sort == Library.HISTORY_TITLE) Library.sortTitles(toWatch, Library.SORT_TITLE);
                posterRow(column, getString(R.string.library_watchlist, toWatch.size()), toWatch);
                column.addView(rowTitle(getString(R.string.library_watched)));
            }
            List<Library.Watch> history = library.history(remoteHistory(), sort);
            if (history.isEmpty()) {
                if (historyLoading) column.addView(Loading.line(this, getString(R.string.library_history_loading)));
                else column.addView(emptyNote(getString(R.string.library_history_empty)));
                return;
            }
            int[] plan = gridPlan(cardWidth(land() ? 116 : 104));
            List<View> cells = new ArrayList<>();
            for (Library.Watch w : history) {
                String when = DateUtils.getRelativeTimeSpanString(w.at, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString();
                String line = (w.episode.isEmpty() ? "" : w.episode + "  ·  ") + when;
                boolean own = w.item.source == MediaItem.Source.PLEX;
                cells.add(posterCell(w.item, "lib:h:" + w.key(), line, plan[1],
                        () -> { if (own) play(w.item); else showDetails(w.item); }, w.times > 1 ? w.via + "  ·  " + w.times + "×" : w.via));
            }
            addGrid(column, cells, plan);
        }
    }

    /** Says where the history comes from, so an empty or short list explains itself. */
    private String historySources() {
        List<String> on = new ArrayList<>();
        on.add(getString(R.string.app_name));
        if (plex.isLinked()) on.add("Plex");
        if (trakt.hasHistory()) on.add("Trakt");
        String line = getString(R.string.library_history_sources, TextUtils.join(", ", on));
        if (historyError != null) line += "\n" + historyError;
        else if (!trakt.hasHistory()) line += "  " + getString(R.string.library_history_trakt_hint);
        return line;
    }

    /** History reported by Plex and Trakt, in the library's own shape. */
    List<Library.Watch> remoteHistory() {
        List<Library.Watch> out = new ArrayList<>(traktHistory);
        for (MediaItem m : plexHistory) {
            Library.Watch w = new Library.Watch();
            w.item = m;
            w.via = "Plex";
            w.at = m.watchedAt;
            // Plex folds the episode into the item's subtitle ("S2 · E4 · Name"); a movie's has none.
            java.util.regex.Matcher episode = PLEX_EPISODE.matcher(m.subtitle == null ? "" : m.subtitle);
            if (episode.find()) w.episode = episode.group();
            out.add(w);
        }
        return out;
    }

    /** Fetches Plex and Trakt history in the background, then redraws the Library if it is showing. */
    void refreshHistory() {
        if (historyLoading || !(plex.isLinked() || trakt.hasHistory())) return;
        historyLoading = true;
        io.execute(() -> {
            // A source that fails keeps what it showed last time; one that is switched off is emptied.
            List<MediaItem> fromPlex = plex.isLinked() ? null : Collections.<MediaItem>emptyList();
            List<Library.Watch> fromTrakt = trakt.hasHistory() ? null : Collections.<Library.Watch>emptyList();
            List<MediaItem> toWatch = trakt.hasHistory() ? null : Collections.<MediaItem>emptyList();
            List<String> problems = new ArrayList<>();
            if (plex.isLinked()) {
                try { fromPlex = plex.history(); }
                catch (IOException | JSONException e) { problems.add("Plex: " + CatalogRepository.describe(e)); }
            }
            if (trakt.hasHistory()) {
                try { fromTrakt = trakt.history(); toWatch = trakt.watchlist(); }
                catch (IOException | JSONException e) { problems.add("Trakt: " + traktProblem(e)); }
            }
            List<MediaItem> owned = null;
            if (trakt.hasHistory()) {
                try { owned = trakt.collection(); }
                catch (IOException | JSONException e) { /* the collection is a bonus; the watchlist and history still show */ }
            } else owned = Collections.emptyList();
            final List<MediaItem> collectionResult = owned;
            final List<MediaItem> watchlistResult = toWatch;
            final List<MediaItem> plexResult = fromPlex;
            final List<Library.Watch> traktResult = fromTrakt;
            main.post(() -> {
                historyLoading = false;
                if (plexResult != null) plexHistory = plexResult;
                if (traktResult != null) traktHistory = traktResult;
                if (watchlistResult != null) traktWatchlist = watchlistResult;
                if (collectionResult != null) traktCollection = collectionResult;
                historyError = problems.isEmpty() ? null : TextUtils.join("\n", problems);
                if (tab == TAB_LIBRARY) renderPreservingScroll();
            });
        });
    }

    // ----------------------------------------------------------- grids and cells

    TextView chip(CharSequence text, boolean chosen) {
        TextView chip = ui.label(text, 13, Ui.TEXT, Ui.MEDIUM);
        chip.setPadding(ui.dp(14), ui.dp(7), ui.dp(14), ui.dp(7));
        chip.setFocusable(true);
        chip.setClickable(true);
        ui.chipStyle(chip, chosen);
        return chip;
    }

    LinearLayout.LayoutParams chipSpacing(float rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = ui.dp(rightDp);
        return lp;
    }

    /** A chip that steps through a few choices each time it is pressed, showing the current one. */
    private TextView cycleChip(String key, int[] labels, int current, String pref) {
        TextView chip = chip(getString(labels[current]) + "  ⇅", false);
        chip.setOnClickListener(v -> { prefs.setLibrarySort(pref, (current + 1) % labels.length); renderPreservingScroll(); });
        focusKey(chip, key + ":" + pref);
        return chip;
    }

    private TextView emptyNote(String text) {
        TextView t = ui.label(text, 13, Ui.MUTED, null);
        t.setLineSpacing(0, 1.25f);
        t.setPadding(gutter(), ui.dp(4), insetRight + ui.dp(24), ui.dp(10));
        return t;
    }

    /**
     * How many cells fit across the screen and how wide each should be to fill it exactly.
     * @return {cells per row, cell width in px}
     */
    int[] gridPlan(int idealWidth) {
        int gap = ui.dp(12);
        int available = metrics().widthPixels - gutter() - insetRight - ui.dp(16);
        int perRow = Math.max(2, (available + gap) / (idealWidth + gap));
        return new int[]{perRow, (available - gap * (perRow - 1)) / perRow};
    }

    /** Lays cells out left to right, wrapping into rows. Each row is a shelf to the D-pad. */
    void addGrid(LinearLayout column, List<View> cells, int[] plan) {
        LinearLayout row = null;
        for (int i = 0; i < cells.size(); i++) {
            if (i % plan[0] == 0) {
                row = new LinearLayout(this);
                row.setClipChildren(false);
                row.setPadding(gutter(), ui.dp(8), 0, ui.dp(10));
                row.setTag(R.id.focus_row, Boolean.TRUE);
                column.addView(row);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(plan[1], -2);
            lp.rightMargin = ui.dp(12);
            row.addView(cells.get(i), lp);
        }
        main.post(images::flush);
    }

    /**
     * A poster with its title underneath and up to two dim lines of detail.
     * @param key focus name on the home screen, or null on a page that keeps no names.
     */
    View posterCell(MediaItem m, String key, String line1, int width, Runnable onClick, String line2) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setClipChildren(false);
        FrameLayout card = card();
        TextView fallback = ui.label(m.title, 12, Ui.MUTED, null);
        fallback.setGravity(Gravity.CENTER);
        fallback.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        card.addView(fallback, new FrameLayout.LayoutParams(-1, -1));
        ImageView art = new Art(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        card.addView(art, new FrameLayout.LayoutParams(-1, -1));
        images.defer(card, () -> images.poster(art, m, width));
        card.setOnClickListener(v -> onClick.run());
        if (key != null) focusKey(card, key);
        cell.addView(card, new LinearLayout.LayoutParams(width, width * 3 / 2));
        cell.addView(caption(m.title, 12, Ui.TEXT, 8));
        if (line1 != null && !line1.isEmpty()) cell.addView(caption(line1, 11, Ui.MUTED, 1));
        if (line2 != null && !line2.isEmpty()) cell.addView(caption(line2, 11, Ui.MUTED, 1));
        return cell;
    }

    /**
     * An actor as a round photo with their name underneath, and the part they play when
     * that is known. Initials stand in for a missing photo. The same cell is used for a
     * title's cast and for saved actors.
     * @param key focus name on the home screen, or null on a page that keeps no names.
     */
    View personCell(Library.Person p, String key, int diameter, Runnable onClick) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setClipChildren(false);
        FrameLayout face = new FrameLayout(this);
        ui.focusableCircle(face);
        TextView initials = ui.label(initials(p.name), 22, Ui.MUTED, Ui.BOLD);
        initials.setGravity(Gravity.CENTER);
        face.addView(initials, new FrameLayout.LayoutParams(-1, -1));
        if (!p.photo.isEmpty()) {
            ImageView photo = new Ui.TopCropImageView(this);
            face.addView(photo, new FrameLayout.LayoutParams(-1, -1));
            images.defer(face, () -> images.load(photo, p.photo, diameter, false, null));
        }
        face.setContentDescription(p.role.isEmpty() ? p.name : p.name + ", " + p.role);
        face.setOnClickListener(v -> onClick.run());
        face.setOnLongClickListener(v -> { toggleSaved(p); return true; });
        if (key != null) focusKey(face, key);
        if (library.has(p)) {
            // Saved: a small star on the face, so it shows which actors are in the Library.
            FrameLayout ringed = new FrameLayout(this);
            ringed.setClipChildren(false);
            ringed.addView(face, new FrameLayout.LayoutParams(diameter, diameter));
            TextView star = ui.label("★", 11, Ui.ON_ACCENT, Ui.BOLD);
            star.setGravity(Gravity.CENTER);
            star.setBackground(ui.round(Ui.ACCENT, 99));
            int s = ui.dp(20);
            ringed.addView(star, new FrameLayout.LayoutParams(s, s, Gravity.TOP | Gravity.END));
            star.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            face.setContentDescription(face.getContentDescription() + ", " + getString(R.string.person_saved));
            cell.addView(ringed, new LinearLayout.LayoutParams(diameter, diameter));
        } else {
            cell.addView(face, new LinearLayout.LayoutParams(diameter, diameter));
        }
        TextView name = caption(p.name, 12, Ui.TEXT, 9);
        name.setMaxLines(2);
        cell.addView(name);
        if (!p.role.isEmpty()) cell.addView(caption(p.role, 11, Ui.MUTED, 2));
        return cell;
    }

    /**
     * For you: the actors, networks and studios the viewer saved, in one row, newest first.
     * Nothing at all until something is saved; then a press away from each one's page.
     */
    private void savedPeopleRow(LinearLayout column) {
        List<Library.Person> actors = library.people(false);
        List<Library.Company> companies = library.companies(false);
        if (actors.isEmpty() && companies.isEmpty()) return;
        column.addView(rowTitle(getString(R.string.row_saved_people)));
        LinearLayout row = rowContainer(column);
        int size = cardWidth(land() ? 96 : 84);
        for (Library.Person p : actors) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size + ui.dp(24), -2);
            lp.rightMargin = ui.dp(8);
            row.addView(personCell(p, "saved:p:" + p.id, size, () -> showPerson(p)), lp);
        }
        int w = cardWidth(land() ? 168 : 150);
        for (Library.Company c : companies) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, -2);
            lp.rightMargin = ui.dp(10);
            row.addView(companyCell(c, "saved:c:" + c.id, w), lp);
        }
    }

    /**
     * Long press on an actor: saves them, or takes them out of the Library if already saved.
     * A cast name the catalog gave without a Wikidata match is looked up first.
     */
    void toggleSaved(Library.Person p) {
        if (p.id != null && library.has(p)) {
            library.remove(p);
            toast(getString(R.string.person_removed, p.name));
            libraryChanged(false);
            return;
        }
        if (p.id != null) {
            library.add(p);
            toast(getString(R.string.person_added, p.name));
            libraryChanged(false);
            return;
        }
        new Thread(() -> {
            Library.Person found;
            try { found = people.find(p.name); } catch (IOException | JSONException e) { found = null; }
            final Library.Person who = found;
            main.post(() -> {
                if (who == null) { toast(getString(R.string.person_unknown, p.name)); return; }
                library.add(who);
                toast(getString(R.string.person_added, who.name));
                libraryChanged(false);
            });
        }, "phonetv-person").start();
    }

    TextView caption(String text, float sp, int color, float topDp) {
        TextView t = ui.label(text, sp, color, null);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(ui.dp(2), ui.dp(topDp), ui.dp(2), 0);
        return t;
    }

    static String initials(String name) {
        StringBuilder sb = new StringBuilder();
        for (String word : name.trim().split("\\s+")) if (!word.isEmpty() && sb.length() < 2) sb.append(Character.toUpperCase(word.charAt(0)));
        return sb.toString();
    }

    // ------------------------------------------------------------------ actors

    /** Opens an actor's page from a saved entry. */
    void showPerson(Library.Person p) { openOverlay(new PersonScreen(this, p, null)); }

    // ------------------------------------------------------ networks and studios

    void showCompany(Library.Company c) { openOverlay(new CompanyScreen(this, c)); }

    /** Saves a network or studio to the Library, or takes it out if it's there. */
    void toggleSaved(Library.Company c) {
        if (library.has(c)) { library.remove(c); toast(getString(R.string.company_removed, c.name)); }
        else { library.add(c); toast(getString(R.string.company_added, c.name)); }
        libraryChanged(false);
    }

    /**
     * A company's logo on a light tile. Logos are drawn for white paper, most of them dark
     * and see-through, so a light tile is the one background they all read on. A company
     * with no logo shows its name set in the same tile.
     */
    FrameLayout companyTile(Library.Company c, int width) {
        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(ui.round(0xFFECEDF1, ui.cardRadius));
        tile.setClipToOutline(true);
        TextView name = ui.label(c.name, width > ui.dp(140) ? 15 : 13, 0xFF1B1D24, Ui.BOLD);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(ui.dp(10), 0, ui.dp(10), 0);
        tile.addView(name, new FrameLayout.LayoutParams(-1, -1));
        if (!c.logo.isEmpty()) {
            ImageView logo = new Art(this);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int pad = width / 7;
            logo.setPadding(pad, pad / 2, pad, pad / 2);
            tile.addView(logo, new FrameLayout.LayoutParams(-1, -1));
            images.defer(tile, () -> images.load(logo, c.logo, width, true, () -> name.setVisibility(View.GONE)));
        }
        return tile;
    }

    /** A network or studio as a card: OK opens its page, a long press saves or removes it. */
    View companyCell(Library.Company c, String key, int width) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setClipChildren(false);
        FrameLayout card = card();
        card.addView(companyTile(c, width), new FrameLayout.LayoutParams(-1, -1));
        card.setContentDescription(c.name);
        card.setOnClickListener(v -> showCompany(c));
        card.setOnLongClickListener(v -> { toggleSaved(c); return true; });
        if (key != null) focusKey(card, key);
        cell.addView(card, new LinearLayout.LayoutParams(width, width * 9 / 16));
        cell.addView(caption(c.name, 12, Ui.TEXT, 8));
        cell.addView(caption(getString(Studios.NETWORK.equals(c.kind) ? R.string.company_network : R.string.company_studio), 11, Ui.MUTED, 1));
        return cell;
    }

    /** Opens an actor's page from just a name, e.g. one tapped in a title's cast. */
    void showPerson(String name) { openOverlay(new PersonScreen(this, null, name)); }

    private void askActorName() {
        float d = getResources().getDisplayMetrics().density;
        EditText name = new EditText(this);
        name.setHint(R.string.library_actor_hint);
        name.setSingleLine(true);
        name.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        keyboardOnSelect(name);
        FrameLayout form = new FrameLayout(this);
        form.setPadding((int) (24 * d), (int) (8 * d), (int) (24 * d), 0);
        form.addView(name);
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.library_add_actor)
                .setView(form)
                .setPositiveButton(R.string.library_find, (dlg, w) -> {
                    String typed = name.getText().toString().trim();
                    if (!typed.isEmpty()) showPerson(typed);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ================================================================ media rows

    /** Media card width: the given dp, scaled by Display size and by the Card size setting. */
    int cardWidth(float dp) { return (int) (ui.dp(dp) * Prefs.CARD_SCALES[prefs.cardSize()]); }

    private void backdropRow(LinearLayout column, String title, List<MediaItem> items) {
        if (kidsNow()) items = Profiles.forKids(items);
        if (items.isEmpty()) return;
        column.addView(rowTitle(title));
        LinearLayout row = rowContainer(column);
        int w = cardWidth(land() ? 280 : 236), h = w * 9 / 16;
        fillRow(row, items, WIDE_AT_ONCE, m -> {
            FrameLayout card = card();
            wideArt(card, m, w, true);
            if (m.progressPercent > 0) addProgressBar(card, w, m.progressPercent);
            bindItem(card, m);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
            lp.rightMargin = ui.dp(10);
            row.addView(card, lp);
        });
    }

    /** How many cards a row is built with: about two screens' worth. The rest are added as the end comes near. */
    private static final int POSTERS_AT_ONCE = 14, WIDE_AT_ONCE = 8;

    interface CardMaker { void add(MediaItem m); }

    /**
     * Builds a row a stretch at a time. A long row is mostly off the screen, and every card
     * in it is views to lay out and draw around; on a TV stick that adds up to a slow page.
     * So a row starts with what fits on a couple of screens and grows when focus, or a
     * finger, gets within a few cards of its end.
     */
    private void fillRow(LinearLayout row, List<MediaItem> items, int atOnce, CardMaker maker) {
        final int number = rowSeq;
        final int[] built = {0};
        final View shelf = (View) row.getParent();
        Runnable more = new Runnable() {
            @Override public void run() {
                int upTo = Math.min(items.size(), built[0] + atOnce), now = rowSeq;
                rowSeq = number; // cards are named after the row they belong to, not the last one built
                while (built[0] < upTo) maker.add(items.get(built[0]++));
                rowSeq = now;
                if (built[0] >= items.size()) shelf.setTag(R.id.row_more, null);
            }
        };
        shelf.setTag(R.id.row_more, more);
        more.run();
        // Focus is coming back to a card further along this row: build as far as it.
        String wanted = restoreFocusKey;
        if (wanted != null && wanted.startsWith("row" + number + ":")) {
            while (shelf.getTag(R.id.row_more) != null && !focusTargets.containsKey(wanted)) more.run();
        }
    }

    /** Adds the next stretch of a row when this card is near the end of what has been built. */
    private void growRow(HorizontalScrollView shelf, View card) {
        Object more = shelf.getTag(R.id.row_more);
        if (!(more instanceof Runnable) || shelf.getChildCount() == 0) return;
        ViewGroup row = (ViewGroup) shelf.getChildAt(0);
        View cell = card;
        while (cell.getParent() != row && cell.getParent() instanceof View) cell = (View) cell.getParent();
        if (row.indexOfChild(cell) >= row.getChildCount() - 4) { ((Runnable) more).run(); images.flush(); }
    }

    // ============================================================== new episodes

    private List<Upcoming.Coming> comingUp = Collections.emptyList();
    private long comingCheckedAt;
    private boolean comingChecking;

    /** The shows somebody here watches: in progress, in the history, or saved. Most recent first, each once. */
    private List<MediaItem> followedShows() {
        Map<String, MediaItem> shows = new java.util.LinkedHashMap<>();
        for (Progress.Entry e : Progress.of(this).recent()) {
            MediaItem m = e.item();
            if (m.isShow() && m.id.startsWith("tt")) shows.put(m.id, m);
        }
        for (Library.Watch w : library.history(remoteHistory(), Library.SORT_RECENT)) {
            if (w.item.isShow() && w.item.id.startsWith("tt") && !shows.containsKey(w.item.id)) shows.put(w.item.id, w.item);
        }
        for (MediaItem m : library.titles(Library.SORT_RECENT, Library.ONLY_ALL)) {
            if (m.isShow() && m.id.startsWith("tt") && !shows.containsKey(m.id)) shows.put(m.id, m);
        }
        List<MediaItem> out = new ArrayList<>(shows.values());
        return out.size() > Upcoming.SHOWS ? out.subList(0, Upcoming.SHOWS) : out;
    }

    /** Looks for new episodes in the background, a few times a day, and redraws only if the answer changed. */
    private void refreshUpcoming() {
        if (!prefs.rowShown(ROW_UPCOMING) || comingChecking) return;
        final List<MediaItem> shows = followedShows();
        final long now = System.currentTimeMillis();
        if (comingUp.isEmpty()) comingUp = Upcoming.remembered(this, shows, now);
        if (shows.isEmpty() || now - comingCheckedAt < 3 * 60 * 60_000L) return;
        comingChecking = true;
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            List<Upcoming.Coming> found = Upcoming.refresh(this, catalog, shows, now);
            main.post(() -> {
                comingChecking = false;
                comingCheckedAt = now;
                boolean same = found.size() == comingUp.size();
                for (int i = 0; same && i < found.size(); i++) {
                    Upcoming.Coming a = found.get(i), b = comingUp.get(i);
                    same = a.show.id.equals(b.show.id) && a.airs == b.airs;
                }
                comingUp = found;
                if (!same && tab == TAB_FOR_YOU && overlay == null) renderPreservingScroll();
            });
        }, "phonetv-upcoming");
        t.setDaemon(true);
        t.start();
    }

    private void upcomingRow(LinearLayout column) {
        if (comingUp.isEmpty()) return;
        column.addView(rowTitle(getString(R.string.row_upcoming)));
        LinearLayout row = rowContainer(column);
        int w = cardWidth(land() ? 280 : 236), h = w * 9 / 16;
        long now = System.currentTimeMillis();
        for (Upcoming.Coming c : comingUp) {
            FrameLayout card = card();
            wideArt(card, c.show, w, true);
            boolean out = c.airs <= now;
            TextView tag = ui.label(Library.episodeLabel(c.season, c.number) + "  ·  " + Upcoming.when(this, c.airs, now), 11, Ui.TEXT, Ui.MEDIUM);
            tag.setMaxLines(1);
            tag.setEllipsize(TextUtils.TruncateAt.END);
            tag.setPadding(ui.dp(7), ui.dp(3), ui.dp(7), ui.dp(3));
            // Out already: the tag is lit, so what can be watched tonight stands apart from what is only promised.
            tag.setBackground(ui.round(out ? Ui.ACCENT : 0xB3000000, 8));
            if (out) tag.setTextColor(0xFF000000);
            FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            tlp.setMargins(ui.dp(8), ui.dp(8), ui.dp(8), 0);
            card.addView(tag, tlp);
            focusKey(card, "row" + rowSeq + ":" + c.show.id);
            card.setOnClickListener(x -> showDetails(c.show));
            card.setContentDescription(c.show.title + ", " + tag.getText());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
            lp.rightMargin = ui.dp(10);
            row.addView(card, lp);
        }
    }

    /**
     * Fills a card with 16:9 artwork, a bottom scrim and the title (its logo when one exists).
     * @param lazy wait until the card is near the screen before downloading anything.
     */
    View wideArt(FrameLayout card, MediaItem m, int w, boolean lazy) {
        FrameLayout layer = new FrameLayout(this);
        ImageView art = new Art(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        layer.addView(art, new FrameLayout.LayoutParams(-1, -1));
        View scrim = new View(this);
        scrim.setBackground(Ui.gradient(GradientDrawable.Orientation.TOP_BOTTOM, 0x00000000, 0x00000000, 0xCC000000));
        layer.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        TextView name = ui.label(m.title, 13, Ui.TEXT, Ui.BOLD);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(ui.dp(10), 0, ui.dp(10), ui.dp(m.progressPercent > 0 ? 12 : 8));
        layer.addView(name, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        ImageView logo = new Ui.LogoView(this);
        logo.setVisibility(View.GONE);
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams((int) (w * 0.55f), ui.dp(32), Gravity.BOTTOM | Gravity.START);
        llp.leftMargin = ui.dp(10);
        llp.bottomMargin = ui.dp(8);
        layer.addView(logo, llp);
        card.addView(layer, new FrameLayout.LayoutParams(-1, -1));

        Runnable load = () -> {
            images.load(art, m.backdrop(w), w, false, null, () -> art.setImageDrawable(BlankPoster.behind(m.title)));
            images.load(logo, m.logo(), (int) (w * 0.55f), true,
                    () -> { logo.setVisibility(View.VISIBLE); name.setVisibility(View.GONE); });
        };
        if (lazy) images.defer(card, load); else load.run();
        return layer;
    }

    private void posterRow(LinearLayout column, String title, List<MediaItem> items) {
        if (kidsNow()) items = Profiles.forKids(items);
        if (items.isEmpty()) return;
        if (prefs.wideCards()) { backdropRow(column, title, items); return; }
        column.addView(rowTitle(title));
        LinearLayout row = rowContainer(column);
        boolean labels = prefs.posterLabels();
        int w = cardWidth(land() ? 116 : 104), h = w * 3 / 2;
        fillRow(row, items, POSTERS_AT_ONCE, m -> {
            FrameLayout card = card();
            TextView fallback = ui.label(m.title, 12, Ui.MUTED, null);
            fallback.setGravity(Gravity.CENTER);
            fallback.setPadding(ui.dp(8), 0, ui.dp(8), 0);
            card.addView(fallback, new FrameLayout.LayoutParams(-1, -1));
            ImageView art = new Art(this);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(art, new FrameLayout.LayoutParams(-1, -1));
            images.defer(card, () -> images.poster(art, m, w));
            bindItem(card, m);
            expandOnPause(card, m, w, h);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(labels ? -2 : w, labels ? -2 : h);
            lp.rightMargin = ui.dp(10);
            if (!labels) { row.addView(card, lp); return; }
            // Title under the poster: the card stays the focus target, the caption rides along.
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setClipChildren(false);
            cell.addView(card, new LinearLayout.LayoutParams(w, h));
            TextView caption = ui.label(m.title, 11, Ui.TEXT_DIM, null);
            caption.setMaxLines(1);
            caption.setEllipsize(TextUtils.TruncateAt.END);
            caption.setPadding(ui.dp(2), ui.dp(9), ui.dp(2), 0);
            cell.addView(caption, new LinearLayout.LayoutParams(w, -2));
            row.addView(cell, lp);
        });
    }

    /**
     * Rest on a poster for a moment and it widens to 16:9 to show the title's artwork,
     * then folds back when focus moves on. Remote and keyboard only; touch never focuses a card.
     */
    private void expandOnPause(FrameLayout card, MediaItem m, int w, int h) {
        int delayMs = prefs.expandDelay() * 1000;
        if (delayMs <= 0 || m.backdropRef == null || m.backdropRef.isEmpty()) return;
        final int wide = h * 16 / 9;
        final View[] layer = new View[1];
        Runnable expand = () -> {
            if (!card.isFocused() || !card.isAttachedToWindow()) return;
            if (layer[0] == null) {
                layer[0] = wideArt(card, m, wide, false);
                layer[0].setAlpha(0f);
            }
            layer[0].animate().alpha(1f).setDuration(Motion.MEDIUM).setInterpolator(Motion.STANDARD).start();
            Motion.width(card, wide, () -> reveal(card)); // keep the growing card on its pivot
        };
        View.OnFocusChangeListener base = card.getOnFocusChangeListener();
        card.setOnFocusChangeListener((v, has) -> {
            if (base != null) base.onFocusChange(v, has);
            main.removeCallbacks(expand);
            if (has) { main.postDelayed(expand, delayMs); return; }
            if (layer[0] != null) layer[0].animate().alpha(0f).setDuration(Motion.FAST).start();
            Motion.width(card, w, null);
        });
    }

    private void addProgressBar(FrameLayout card, int cardWidth, int percent) {
        FrameLayout.LayoutParams track = new FrameLayout.LayoutParams(-1, ui.dp(3), Gravity.BOTTOM);
        View bg = new View(this);
        bg.setBackgroundColor(0x55FFFFFF);
        card.addView(bg, track);
        View fill = new View(this);
        fill.setBackgroundColor(0xFFE5A00D); // Plex amber
        card.addView(fill, new FrameLayout.LayoutParams(cardWidth * percent / 100, ui.dp(3), Gravity.BOTTOM | Gravity.START));
    }

    FrameLayout card() {
        FrameLayout c = new FrameLayout(this);
        c.setBackground(ui.round(Ui.SURFACE, ui.cardRadius));
        c.setClipToOutline(true);
        c.setForeground(ui.ripple(null));
        ui.focusable(c);
        return c;
    }

    private void bindItem(View v, MediaItem m) {
        focusKey(v, "row" + rowSeq + ":" + m.id);
        // Your own library plays straight away (Continue watching); catalog titles show details first.
        boolean own = m.source == MediaItem.Source.PLEX;
        v.setOnClickListener(x -> { if (own) play(m); else showDetails(m); });
        v.setOnLongClickListener(x -> { if (own) showDetails(m); else play(m); return true; });
    }

    TextView rowTitle(String s) {
        TextView t = ui.label(s, 15, Ui.TEXT, Ui.MEDIUM);
        t.setPadding(gutter(), ui.dp(16), ui.dp(20), ui.dp(2));
        return t;
    }

    /** Horizontal shelf. Pass a parent to attach it; the returned row's parent is the scroller. */
    LinearLayout rowContainer(LinearLayout parent) {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        // Room above and below (and no clipping) so a zoomed card isn't cut off by its row.
        hs.setPadding(gutter(), ui.dp(10), insetRight + ui.dp(10), ui.dp(10));
        hs.setClipChildren(false);
        hs.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            // Dragged by a finger towards the end of what's built: add the next stretch.
            Object more = hs.getTag(R.id.row_more);
            if (more instanceof Runnable && hs.getChildCount() > 0 && x + hs.getWidth() * 2 > hs.getChildAt(0).getWidth()) ((Runnable) more).run();
            images.flushSoon();
        });
        rowSeq++;
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        hs.addView(row);
        if (parent != null) parent.addView(hs);
        return row;
    }

    private View statusCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(16));
        c.setBackground(ui.round(Ui.SURFACE, 14));
        String error = catalog.lastError();
        if (error != null && !catalog.isFetching()) {
            c.addView(ui.label(getString(R.string.status_error_title), 15, Ui.TEXT, Ui.MEDIUM));
            TextView body = ui.label(getString(R.string.status_error_body, error), 12, Ui.MUTED, null);
            body.setPadding(0, ui.dp(6), 0, ui.dp(12));
            c.addView(body);
            TextView retry = ui.primary(getString(R.string.retry));
            retry.setOnClickListener(v -> { refreshContent(); render(); });
            c.addView(retry, new LinearLayout.LayoutParams(-2, -2));
        } else {
            c.addView(ui.label(getString(R.string.status_loading_title), 15, Ui.TEXT, Ui.MEDIUM));
            TextView body = ui.label(getString(R.string.status_loading_body), 12, Ui.MUTED, null);
            body.setPadding(0, ui.dp(6), 0, 0);
            c.addView(body);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(gutter(), ui.dp(20), insetRight + ui.dp(20), 0);
        c.setLayoutParams(lp);
        return c;
    }

    /** Small card that explains a failure and offers a retry, instead of a silent toast. */
    private View noticeCard(String title, String body, Runnable retry) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
        c.setBackground(ui.round(Ui.SURFACE, 14));
        c.addView(ui.label(title, 14, Ui.TEXT, Ui.MEDIUM));
        TextView b = ui.label(body, 12, Ui.MUTED, null);
        b.setPadding(0, ui.dp(4), 0, ui.dp(10));
        c.addView(b);
        TextView again = ui.pill(getString(R.string.retry), 0x26FFFFFF, Ui.TEXT);
        again.setOnClickListener(v -> retry.run());
        c.addView(again, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(gutter(), ui.dp(18), insetRight + ui.dp(20), 0);
        c.setLayoutParams(lp);
        return c;
    }

    private View plexPrompt() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
        c.setBackground(ui.round(Ui.SURFACE, 14));
        c.addView(ui.label(getString(R.string.plex_prompt_title), 14, Ui.TEXT, Ui.MEDIUM));
        TextView body = ui.label(getString(R.string.plex_prompt_body), 12, Ui.MUTED, null);
        body.setPadding(0, ui.dp(4), 0, ui.dp(10));
        c.addView(body);
        LinearLayout actions = new LinearLayout(this);
        TextView link = ui.pill(getString(R.string.plex_prompt_link), 0xFFE5A00D, Ui.ON_LIGHT);
        link.setOnClickListener(v -> linkPlex());
        actions.addView(link);
        TextView later = ui.pill(getString(R.string.not_now), 0x26FFFFFF, Ui.TEXT);
        later.setOnClickListener(v -> { prefs.dismissPlexPrompt(); renderPreservingScroll(); });
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-2, -2);
        llp.leftMargin = ui.dp(8);
        actions.addView(later, llp);
        c.addView(actions);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(gutter(), ui.dp(18), insetRight + ui.dp(20), 0);
        c.setLayoutParams(lp);
        return c;
    }

    private View footer() {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setGravity(Gravity.CENTER_HORIZONTAL);
        f.setPadding(0, ui.dp(28), 0, insetBottom + ui.dp(24));
        f.addView(ui.label(getString(R.string.footer, BuildConfig.VERSION_NAME), 11, Ui.MUTED, null));
        TextView donate = ui.label(getString(R.string.footer_donate), 12, 0xFFFF8A80, Ui.MEDIUM);
        donate.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        donate.setBackground(ui.ripple(null));
        donate.setOnClickListener(v -> donate());
        if (!BuildConfig.STORE) f.addView(donate); // payment links are for the website edition

        return f;
    }

    // ===================================================================== TV link

    /** Overridden by {@link TvHomeActivity}, the copy of this screen that runs on an attached TV. */
    boolean isTvInstance() { return false; }

    /** False when this instance was started on a display it has no business on; it then ends at once. */
    boolean acceptDisplay() { return true; }

    /** Id of the display this instance is showing on. */
    @SuppressWarnings("deprecation") // getDefaultDisplay() is the only route before Android 11
    int displayId() {
        android.view.Display d = null;
        if (Build.VERSION.SDK_INT >= 30) {
            try { d = getDisplay(); }
            catch (UnsupportedOperationException notAttachedYet) { /* fall through to the window manager */ }
        }
        if (d == null) d = getWindowManager().getDefaultDisplay();
        return d == null ? android.view.Display.DEFAULT_DISPLAY : d.getDisplayId();
    }

    /** The TV or monitor plugged into (or cast from) this phone, if there is one. */
    android.view.Display externalDisplay() {
        if (displayManager == null) return null;
        for (android.view.Display d : displayManager.getDisplays(android.hardware.display.DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (d.getDisplayId() != android.view.Display.DEFAULT_DISPLAY) return d;
        }
        return null;
    }

    private void displaysChanged() {
        tvLinkRefused = false;
        refusalTold = false;
        caseDismissed = false;
        if (resumed) syncTvLink();
    }

    /**
     * Brings the phone's screen in line with the "Phone screen while on a TV" setting.
     *
     * Left alone, a phone mirrors itself to the TV, so both show the same thing. For
     * the phone to show a cooling loop (or nothing) the TV needs a picture of its own:
     * we start {@link TvHomeActivity} on the TV's display and cover this screen with a
     * {@link CaseScreen}. Phones that can only mirror refuse that start, and we fall
     * back to mirroring and say so once.
     */
    void syncTvLink() {
        if (tvDevice || displayManager == null) return;
        android.view.Display tv = externalDisplay();
        boolean caseUp = overlay instanceof CaseScreen && ((CaseScreen) overlay).forTv();
        boolean wanted = prefs.caseMode() != Prefs.CASE_MIRROR && tv != null && !tvLinkRefused && !caseDismissed
                && Build.VERSION.SDK_INT >= 26;
        if (!wanted) {
            if (caseUp) closeOverlay();
            if (tv == null) TvHomeActivity.end();
            if (tvLinkRefused && !refusalTold && prefs.caseMode() != Prefs.CASE_MIRROR) {
                refusalTold = true;
                showNotice(getString(R.string.case_refused_title), getString(R.string.case_refused_body),
                        new String[]{getString(R.string.close)}, new Runnable[]{null});
            }
            return;
        }
        // A running screen saver gives way to the TV screen; closing it comes back through here.
        if (overlay instanceof CaseScreen && !caseUp) { closeOverlay(); return; }
        if (overlay != null && !caseUp) return; // a page is open; applied when it closes
        if (!caseUp) openOverlay(new CaseScreen(this, true));
        if (!TvHomeActivity.alive && !startOnTv(new Intent(this, TvHomeActivity.class), tv)) {
            tvLinkRefused = true;
            syncTvLink();
        }
    }

    /** Starts one of our activities on the TV's display. @return false if Android refused. */
    @android.annotation.TargetApi(26)
    private boolean startOnTv(Intent intent, android.view.Display tv) {
        android.app.ActivityOptions options = android.app.ActivityOptions.makeBasic();
        options.setLaunchDisplayId(tv.getDisplayId());
        // Desktop-style modes open new windows small; ask for the whole screen.
        android.graphics.Point size = new android.graphics.Point();
        tv.getRealSize(size);
        options.setLaunchBounds(new android.graphics.Rect(0, 0, size.x, size.y));
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION), options.toBundle());
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Key presses go to the display that was used last, so after a tap on the phone
     * the remote would be talking to the phone. This makes the TV the active display again.
     */
    void returnRemoteToTv() {
        android.view.Display tv = externalDisplay();
        if (tv != null && TvHomeActivity.alive && Build.VERSION.SDK_INT >= 26) startOnTv(new Intent(this, TvFocusActivity.class), tv);
    }

    /** "Use this screen": the phone goes back to being a phone until Home is pressed on it. */
    void dismissCase() {
        caseDismissed = true;
        closeOverlay();
    }

    /** When this screen runs on a TV, apps it opens should appear on that TV as well. */
    @android.annotation.TargetApi(26)
    private Bundle launchOptions() {
        if (!isTvInstance() || Build.VERSION.SDK_INT < 26) return null;
        android.app.ActivityOptions options = android.app.ActivityOptions.makeBasic();
        options.setLaunchDisplayId(displayId());
        return options.toBundle();
    }

    /** Starts the idle countdown again; the screen saver shows when it runs out. */
    void restartScreenSaver() {
        main.removeCallbacks(screenSaver);
        int minutes = prefs == null ? 0 : prefs.saverMinutes();
        if (minutes > 0 && resumed) main.postDelayed(screenSaver, minutes * 60_000L);
    }

    /** Shows the cooling loop right now, as the screen saver would. */
    void previewScreenSaver() { openOverlay(saverPage()); }

    /** The chosen screen saver; artwork falls back to the loop until there are titles to show. */
    private Overlay saverPage() {
        if (prefs.saverStyle() == Prefs.SAVER_ART) {
            List<MediaItem> pool = new ArrayList<>(heroItems);
            pool.addAll(moodItems);
            for (String key : new String[]{CatalogRepository.MOVIES, CatalogRepository.SHOWS, CatalogRepository.TOP_RATED}) {
                List<MediaItem> got = catalog.get(key);
                if (got != null) pool.addAll(got);
            }
            for (List<MediaItem> row : addonRows.values()) pool.addAll(row);
            ArtSaverScreen art = new ArtSaverScreen(this, pool);
            if (art.hasArt()) return art;
        }
        return new CaseScreen(this, false);
    }

    // ============================================================ pages above home

    /** Opens the full-screen details page for a title. Back returns to where the user was. */
    void showDetails(MediaItem m) {
        liveKey = null; // browsing to a title is not tuning in to it
        openOverlay(new DetailsScreen(this, m));
    }

    void showSettings() {
        if (kidsNow() && Profiles.anyGrownUpPin(this)) {
            askPin(getString(R.string.profile_pin_grownup), typed -> { if (Profiles.grownUpFor(this, typed) != null) openOverlay(new SettingsScreen(this)); else toast(getString(R.string.profile_pin_wrong)); });
            return;
        }
        openOverlay(new SettingsScreen(this));
    }

    // ============================================================ channels

    private ChannelGuide channelGuide;
    /** The channel showing being tuned to: its title (and episode) and when its slot runs. */
    private String liveKey;
    private long liveStart, liveEnd;

    /**
     * Tunes in to a channel. {@code live} joins at the point the channel has reached;
     * otherwise the title starts from the top. A show first needs its episode worked out.
     */
    /**
     * OK on a channel. By default the title on now starts from its beginning, so nobody is
     * dropped into the middle of a film; when it has twenty minutes or less to run, the next
     * one starts instead. Settings › Playback can make OK join at the live point.
     */
    void tuneChannel(Channels.Channel c) {
        long now = System.currentTimeMillis();
        List<Channels.Slot> on = Channels.lineup(c, now, 2);
        if (on.isEmpty()) return;
        if (prefs.channelsJoinLive()) { tuneIn(c, on.get(0), true); return; }
        Channels.Slot current = on.get(0);
        if (current.end - now <= CHANNEL_NEARLY_OVER_MS && on.size() > 1) {
            toast(getString(R.string.channels_starting_next, on.get(1).item.title));
            tuneIn(c, on.get(1), false);
        } else {
            tuneIn(c, current, false);
        }
    }

    private static final long CHANNEL_NEARLY_OVER_MS = 20 * 60_000L;

    void tuneIn(Channels.Channel c, final Channels.Slot s, final boolean live) {
        final MediaItem m = s.item;
        if (!m.isShow()) { startTuned(m, null, s, live); return; }
        if (s.episodeId != null) { startTuned(m, s.episodeId, s, live); return; } // a real showing names its episode
        toast(getString(R.string.channels_finding_episode, m.title));
        new Thread(() -> {
            CatalogRepository.Episode ep = null;
            try { ep = Channels.episodeFor(s, catalog.details(m).episodes); }
            catch (IOException | JSONException e) { /* falls through to the title's page */ }
            final String episodeId = ep == null ? null : ep.id;
            main.post(() -> { if (episodeId == null) showDetails(m); else startTuned(m, episodeId, s, live); });
        }, "phonetv-tune").start();
    }

    private void startTuned(MediaItem m, String episodeId, Channels.Slot s, boolean live) {
        String with = prefs.playWith();
        // Phone TV's own player can join part-way through. Other apps can only be handed the title.
        boolean here = Prefs.PLAY_HERE.equals(with) || (Prefs.PLAY_ASK.equals(with) && hasStreamAddon());
        liveKey = null;
        if (here) {
            if (live) { liveKey = m.id + "|" + episodeId; liveStart = s.origin; liveEnd = s.end; }
            showStreams(m, episodeId);
            return;
        }
        if (Prefs.PLAY_ASK.equals(with)) { showDetails(m); return; }
        if (live) toast(getString(R.string.channels_handoff, playerName(with)));
        openWith(with, m, episodeId);
    }

    private String sceneKey;
    private long sceneAt;

    /** Plays a title from a scene: the sources page as usual, with the player starting at that moment. */
    void playScene(MediaItem m, String episodeId, long atMs) {
        String ep = episodeId == null || episodeId.isEmpty() ? null : episodeId;
        sceneKey = m.id + "|" + ep;
        sceneAt = Math.max(1, atMs);
        sceneStays = true;
        showStreams(m, ep, true);
    }

    /** True while the sources page being opened belongs to the scene asked for, so it keeps its moment. */
    private boolean sceneStays;
    /** Watched this far past the scene's moment, the scene has been seen: after that a new source picks up where the viewer is. */
    private static final long SCENE_SEEN_MS = 60_000;

    /**
     * Where a scene asked to start; 0 when no scene was asked for this. It is kept until the
     * scene has been watched, so a source that fails, or the next one tried after it, still
     * starts at the scene and not at the begining.
     */
    long sceneStart(String id, String episodeId) {
        if (sceneKey == null || !sceneKey.equals(id + "|" + episodeId)) return 0;
        return sceneAt;
    }

    /** Back from the player: the scene is done with once it was watched, and kept for the next source if it wasn't. */
    private void sceneAfterPlayer(Intent data) {
        if (sceneKey == null) return;
        long leftAt = data == null ? -1 : data.getLongExtra(PlayerActivity.X_LEFT_AT, -1);
        if (leftAt >= sceneAt + SCENE_SEEN_MS) { sceneKey = null; return; }
        // Kept for the sources page this return may open, and no longer than that.
        sceneStays = true;
        main.post(() -> sceneStays = false);
    }

    /** Shares a title's top 10: the list in the message, and a link that opens it in Phone TV (and posts it, when that's on). */
    void shareScenes(MediaItem m, List<Scenes.Scene> scenes) {
        TopTen.share(this, m.id, m);
    }

    /** Shares a link that goes out with a message of its own instead of "Title on Phone TV: link". */
    void shareWithText(String link, String subject, String text, String pictureUrl) {
        sharingText = text;
        share(link, subject, pictureUrl);
    }

    /** Shares words with no link at all. A TV with nowhere to send them shows them. */
    void shareText(String subject, String text) {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text);
        boolean anywhere = !tvDevice && send.resolveActivity(getPackageManager()) != null;
        if (anywhere && startSafely(Intent.createChooser(send, getString(R.string.share_title, subject)))) return;
        showNotice(subject, text, new String[]{getString(R.string.close)}, new Runnable[]{null});
    }

    /** Settings changed from outside the Settings screen (a setup that finished in the background): it shows them. */
    void settingsChanged() {
        if (overlay instanceof SettingsScreen) overlay.rebuild();
    }

    /** After scenes were added from someone else's list: the page or tab showing them catches up. */
    void refreshAfterScenes() {
        if (overlay instanceof DetailsScreen) ((DetailsScreen) overlay).refreshScenes();
        else if (overlay != null) overlay.rebuild();
        else if (prefs.librarySection() == PART_SCENES_INDEX) renderPreservingScroll();
    }

    /** The message a shared top 10 goes out with: the list itself, then the link. */
    String scenesMessage(MediaItem m, List<Scenes.Scene> scenes) {
        return TopTen.message(this, scenes, false, getString(R.string.scenes_share_subject, m.title), Share.link(m, scenes));
    }

    /** Set just before sharing something whose message is more than "Title on Phone TV: link". Used once. */
    private String sharingText;

    /**
     * Somebody's scenes, opened from a link: each can be played from its moment, and all of them
     * kept. A link to a list posted on the site opens the site's copy, which can be voted for;
     * if the site can't be reached, the scenes the link itself carries are shown.
     */
    void showSharedScenes(final MediaItem m, final List<Scenes.Scene> scenes) { showSharedScenes(m, scenes, ""); }

    void showSharedScenes(final MediaItem m, final List<Scenes.Scene> scenes, final String listId) {
        if (!listId.isEmpty()) {
            new Thread(() -> {
                TopLists.Posted p;
                try { p = TopLists.one(this, listId); } catch (IOException e) { p = null; }
                final TopLists.Posted got = p;
                main.post(() -> {
                    if (isFinishing()) return;
                    if (got != null) TopTen.showPosted(this, got, null);
                    else if (!scenes.isEmpty()) showSharedScenes(m, scenes, "");
                });
            }, "phonetv-top10").start();
            return;
        }
        String[] lines = new String[scenes.size()];
        for (int i = 0; i < lines.length; i++) lines[i] = (i + 1) + ".  " + TopTen.line(scenes.get(i), false);
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(getString(scenes.size() == Scenes.TOP ? R.string.scenes_shared_top : R.string.scenes_shared, m.title))
                .setItems(lines, (d, which) -> playScene(m, scenes.get(which).episodeId, scenes.get(which).atMs))
                .setPositiveButton(R.string.scenes_keep_all, (d, w) -> TopTen.keep(this, scenes, m))
                .setNegativeButton(R.string.close, null)
                .show();
    }

    /** How far into its slot a tuned-in title is right now, or 0 when this isn't one (or it has ended). */
    long liveOffset(String id, String episodeId) {
        if (liveKey == null || !liveKey.equals(id + "|" + episodeId)) return 0;
        long now = System.currentTimeMillis();
        if (now >= liveEnd) { liveKey = null; return 0; }
        long into = now - liveStart;
        return into < 20_000 ? 0 : into; // just started: simply start
    }

    // ================================================================ sharing

    private boolean sharedLinkCheckDue;

    /** Hands a link to whatever the user shares with (messages, mail…); a TV with nowhere to send it shows the link instead. */
    void share(String link, String subject) { share(link, subject, null); }

    /**
     * Shares a link with its picture attached (the poster, the actor's face), so the post or
     * message shows something even where the link alone would not get a preview. The picture
     * is fetched first; if that fails the link goes out by itself, as before.
     */
    void share(final String link, final String subject, final String pictureUrl) {
        if (tvDevice || pictureUrl == null || pictureUrl.isEmpty()) { shareNow(link, subject, null); return; }
        new Thread(() -> {
            Uri picture = null;
            try {
                byte[] data = Http.get(pictureUrl, new HashMap<String, String>(), 8_000);
                android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length);
                if (bmp != null) {
                    java.io.File dir = new java.io.File(getCacheDir(), "share");
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                    java.io.File file = new java.io.File(dir, "phone-tv-share.jpg");
                    try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                        // JPEG has no transparency: a see-through logo is set on white first.
                        android.graphics.Bitmap flat = android.graphics.Bitmap.createBitmap(bmp.getWidth(), bmp.getHeight(), android.graphics.Bitmap.Config.RGB_565);
                        android.graphics.Canvas canvas = new android.graphics.Canvas(flat);
                        canvas.drawColor(0xFFFFFFFF);
                        canvas.drawBitmap(bmp, 0, 0, null);
                        flat.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out);
                    }
                    picture = androidx.core.content.FileProvider.getUriForFile(this, getPackageName() + ".share", file);
                }
            } catch (IOException | RuntimeException | OutOfMemoryError noPicture) { /* the link still goes out */ }
            final Uri attached = picture;
            main.post(() -> shareNow(link, subject, attached));
        }, "phonetv-share").start();
    }

    private void shareNow(String link, String subject, Uri picture) {
        String text = sharingText != null ? sharingText : getString(R.string.share_text, subject, link);
        sharingText = null;
        Intent send = new Intent(Intent.ACTION_SEND).setType(picture == null ? "text/plain" : "image/jpeg")
                .putExtra(Intent.EXTRA_SUBJECT, subject)
                .putExtra(Intent.EXTRA_TEXT, text);
        if (picture != null) {
            send.putExtra(Intent.EXTRA_STREAM, picture).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(android.content.ClipData.newUri(getContentResolver(), subject, picture)); // lets the chooser show it
        }
        boolean anywhere = !tvDevice && send.resolveActivity(getPackageManager()) != null;
        if (anywhere && startSafely(Intent.createChooser(send, getString(R.string.share_title, subject)))) return;
        android.content.ClipboardManager clip = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clip != null) clip.setPrimaryClip(android.content.ClipData.newPlainText(subject, link));
        showShareCode(subject, link);
    }

    /**
     * Where there's no app to share to (a TV, mostly): the link as a QR code for a phone's
     * camera, with the link itself underneath for anyone who'd rather type or paste it.
     */
    private void showShareCode(String subject, String link) {
        android.graphics.Bitmap code = QrCode.of(link, ui.dp(200));
        if (code == null) {
            showNotice(getString(R.string.share_title, subject), getString(R.string.share_link_shown, link),
                    new String[]{getString(R.string.close)}, new Runnable[]{null});
            return;
        }
        ImageView qr = new ImageView(this);
        qr.setImageBitmap(code);
        qr.setContentDescription(getString(R.string.share_qr_label));
        LinearLayout qrRow = new LinearLayout(this);
        qrRow.setGravity(Gravity.CENTER);
        qrRow.addView(qr, new LinearLayout.LayoutParams(ui.dp(200), ui.dp(200)));
        TextView address = dialogText(link);
        address.setTextIsSelectable(false);
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(getString(R.string.share_title, subject))
                .setView(dialogForm(dialogText(getString(R.string.share_qr_help)), qrRow, address))
                .setPositiveButton(R.string.close, null)
                .show();
    }

    /**
     * The support page. A TV has no comfortable way to pay on it, so there it's a code for a phone.
     * Everything else, and anything that can't be told for sure, gets the page itself.
     */
    void donate() {
        if (!isTvDevice() && openUrl(KOFI_URL, null)) return;
        android.graphics.Bitmap code = QrCode.of(KOFI_URL, ui.dp(200));
        ImageView qr = new ImageView(this);
        qr.setImageBitmap(code);
        qr.setContentDescription(getString(R.string.donate_qr_label));
        LinearLayout qrRow = new LinearLayout(this);
        qrRow.setGravity(Gravity.CENTER);
        qrRow.addView(qr, new LinearLayout.LayoutParams(ui.dp(200), ui.dp(200)));
        TextView address = dialogText(KOFI_URL.replace("https://", ""));
        address.setTextIsSelectable(false);
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.settings_donate)
                .setView(dialogForm(dialogText(getString(R.string.donate_qr_help)), qrRow, address))
                .setPositiveButton(R.string.close, null)
                .show();
    }

    /** Opens what a link points at. True when the intent was one of ours, whether or not it was usable. */
    private boolean openShared(Intent intent) {
        // Watch, on a reminder: the channel, once this screen is up.
        final String watch = intent == null ? null : intent.getStringExtra(ReminderAlarm.X_WATCH);
        if (watch != null) {
            intent.removeExtra(ReminderAlarm.X_WATCH);
            main.post(() -> liveTv().watch(watch));
            return true;
        }
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction()) || intent.getData() == null) return false;
        Uri link = intent.getData();
        // An add-on's "Install" button (stremio://…/manifest.json), after setting it up on its page.
        if ("stremio".equals(link.getScheme()) && link.toString().contains("manifest.json")) {
            intent.setData(null);
            List<String> one = new ArrayList<>();
            one.add(link.toString());
            main.post(() -> installAddons(one));
            return true;
        }
        boolean ours = "phonetv".equals(link.getScheme()) || Share.looksLikeLink(link.toString());
        if (!ours) return false;
        intent.setData(null); // handled: a rotation or relaunch must not open it again
        Share.Target t = Share.parse(link);
        if (t == null) toast(getString(R.string.share_bad_link)); else openShared(t);
        return true;
    }

    /** A top 10's code (from its page) or any Phone TV link, typed or pasted: opened as if it had been tapped. */
    boolean openCodeOrLink(String typed) {
        String text = typed == null ? "" : typed.trim();
        if (text.toLowerCase(java.util.Locale.ROOT).matches("[a-z0-9]{6,12}")) { TopTen.open(this, text.toLowerCase(java.util.Locale.ROOT)); return true; }
        if (!Share.looksLikeLink(text)) return false;
        Share.Target t = Share.parse(Share.firstLink(text));
        if (t == null) return false;
        openShared(t);
        return true;
    }

    private void openShared(Share.Target t) {
        if (Share.PERSON.equals(t.type)) {
            if (t.id.isEmpty()) { showPerson(t.name); return; }
            Library.Person p = new Library.Person();
            p.id = t.id;
            p.name = t.name;
            showPerson(p);
        } else if (Share.COMPANY.equals(t.type)) {
            Library.Company c = new Library.Company();
            c.id = t.id;
            c.name = t.name;
            c.kind = t.kind;
            showCompany(c);
        } else if (Share.SCENES.equals(t.type)) {
            if (!t.listId.isEmpty()) TopTen.open(this, t.listId); else TopTen.openPerson(this, t.userId, "");
        } else {
            MediaItem m = MediaItem.catalog(t.id, t.type, t.name, "");
            showDetails(m);
            if (!t.scenes.isEmpty() || !t.listId.isEmpty()) main.postDelayed(() -> showSharedScenes(m, t.scenes, t.listId), 450);
        }
    }

    /**
     * The first time Phone TV opens after being installed: if the download page left a shared
     * link on the clipboard, go to what was shared. Looked at once, ever, and only acted on
     * when it is one of Phone TV's own links; anything else on the clipboard is ignored.
     */
    private void openSharedFromClipboard() {
        try {
            android.content.ClipboardManager clip = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            android.content.ClipData data = clip == null ? null : clip.getPrimaryClip();
            if (data == null || data.getItemCount() == 0) return;
            CharSequence text = data.getItemAt(0).coerceToText(this);
            if (!Share.looksLikeLink(text)) return;
            Share.Target t = Share.parse(Share.firstLink(text));
            if (t != null) openShared(t);
        } catch (RuntimeException ignored) { /* some devices refuse clipboard reads; the link still works when tapped */ }
    }

    // ========================================================== pick for me

    void pickForMe() { openOverlay(new PickScreen(this)); }

    /** What's popular now, movies and shows mixed: the fallback pool for a pick. */
    List<MediaItem> popular() {
        List<MediaItem> out = new ArrayList<>();
        for (String key : new String[]{CatalogRepository.MOVIES, CatalogRepository.SHOWS, CatalogRepository.TOP_RATED}) {
            List<MediaItem> got = catalog.get(key);
            if (got != null) out.addAll(got);
        }
        return out;
    }

    // ============================================================ profiles

    void showProfiles() { openOverlay(new ProfileScreen(this)); }

    /** Moves the household over to another person's saved titles, history and Continue watching. */
    /** Asks for a PIN and runs {@code then} with what was typed. */
    void askPin(String title, final java.util.function.Consumer<String> then) {
        final EditText box = new EditText(this);
        box.setSingleLine(true);
        box.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        box.setHint(R.string.profile_pin_hint);
        keyboardOnSelect(box);
        FrameLayout frame = new FrameLayout(this);
        frame.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0);
        frame.addView(box);
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(title).setView(frame)
                .setPositiveButton(android.R.string.ok, (d, w) -> then.accept(box.getText().toString().trim()))
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** True when this is a kids profile: rows show family titles only and Settings wants a grown-up's PIN. */
    boolean kidsNow() { return Profiles.current(this).kids; }

    void switchProfile(String id) {
        Profiles.Profile target = null;
        for (Profiles.Profile p : Profiles.all(this)) if (p.id.equals(id)) target = p;
        if (target != null && !target.pin.isEmpty() && !id.equals(Profiles.currentId(this))) {
            final Profiles.Profile to = target;
            askPin(getString(R.string.profile_pin_for, to.name), typed -> { if (Profiles.opens(to, typed)) openProfile(id); else toast(getString(R.string.profile_pin_wrong)); });
            return;
        }
        // Leaving a kids profile for one with no PIN still takes a grown-up's PIN, when there is one.
        if (target != null && kidsNow() && !target.kids && !id.equals(Profiles.currentId(this)) && Profiles.anyGrownUpPin(this)) {
            askPin(getString(R.string.profile_pin_grownup), typed -> { if (Profiles.grownUpFor(this, typed) != null) openProfile(id); else toast(getString(R.string.profile_pin_wrong)); });
            return;
        }
        openProfile(id);
    }

    private void openProfile(String id) {
        boolean changed = !id.equals(Profiles.currentId(this));
        Profiles.switchTo(this, id);
        if (overlay instanceof ProfileScreen) closeOverlay();
        if (!changed) return;
        library = Library.of(this);
        toast(getString(R.string.profile_switched, Profiles.current(this).name));
        render();
        refreshHistory();
    }

    void addProfile(Runnable done) {
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint(R.string.profile_name_hint);
        keyboardOnSelect(name);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0);
        box.addView(name);
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.profile_add)
                .setView(box)
                .setPositiveButton(R.string.save, (d, w) -> {
                    Profiles.add(this, name.getText().toString());
                    render(); // the top bar gains its profile button
                    if (done != null) done.run();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private boolean managing;

    void manageProfile(Profiles.Profile p, Runnable done) {
        List<String> options = new ArrayList<>();
        options.add(getString(R.string.profile_rename));
        if (!p.id.isEmpty()) options.add(getString(R.string.profile_remove));
        final int pinAt = options.size();
        options.add(getString(p.pin.isEmpty() ? R.string.profile_pin_set : R.string.profile_pin_remove));
        options.add(getString(p.kids ? R.string.profile_kids_off : R.string.profile_kids_on));
        // A profile with a PIN is changed only by someone who knows it; a kids profile only by a grown-up.
        if (!managing) {
            final Runnable again = () -> { managing = true; try { manageProfile(p, done); } finally { managing = false; } };
            if (!p.pin.isEmpty()) { askPin(getString(R.string.profile_pin_for, p.name), typed -> { if (Profiles.opens(p, typed)) again.run(); else toast(getString(R.string.profile_pin_wrong)); }); return; }
            if (kidsNow() && Profiles.anyGrownUpPin(this)) { askPin(getString(R.string.profile_pin_grownup), typed -> { if (Profiles.grownUpFor(this, typed) != null) again.run(); else toast(getString(R.string.profile_pin_wrong)); }); return; }
        }
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(p.name)
                .setItems(options.toArray(new String[0]), (d, which) -> {
                    if (which == pinAt) {
                        if (!p.pin.isEmpty()) { Profiles.setPin(this, p.id, ""); toast(getString(R.string.profile_pin_removed)); if (done != null) done.run(); return; }
                        askPin(getString(R.string.profile_pin_set), typed -> {
                            if (typed.isEmpty() || !Profiles.setPin(this, p.id, typed)) { toast(getString(R.string.profile_pin_rule)); return; }
                            toast(getString(R.string.profile_pin_saved));
                            if (done != null) done.run();
                        });
                    } else if (which == pinAt + 1) {
                        Profiles.setKids(this, p.id, !p.kids);
                        toast(getString(p.kids ? R.string.profile_kids_now_off : R.string.profile_kids_now_on, p.name));
                        if (p.id.equals(Profiles.currentId(this))) render();
                        if (done != null) done.run();
                    } else if (which == 0) {
                        EditText name = new EditText(this);
                        name.setSingleLine(true);
                        name.setText(p.name);
                        keyboardOnSelect(name);
                        FrameLayout box = new FrameLayout(this);
                        box.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0);
                        box.addView(name);
                        new Pad.Builder(this, R.style.PhoneTvDialog)
                                .setTitle(R.string.profile_rename)
                                .setView(box)
                                .setPositiveButton(R.string.save, (d2, w) -> { Profiles.rename(this, p.id, name.getText().toString()); render(); if (done != null) done.run(); })
                                .setNegativeButton(R.string.cancel, null)
                                .show();
                    } else {
                        new Pad.Builder(this, R.style.PhoneTvDialog)
                                .setTitle(getString(R.string.profile_remove_title, p.name))
                                .setMessage(R.string.profile_remove_message)
                                .setPositiveButton(R.string.profile_remove, (d2, w) -> {
                                    boolean wasCurrent = p.id.equals(Profiles.currentId(this));
                                    Profiles.remove(this, p.id);
                                    if (wasCurrent) { library = Library.of(this); refreshHistory(); }
                                    render();
                                    if (done != null) done.run();
                                })
                                .setNegativeButton(R.string.cancel, null)
                                .show();
                    }
                })
                .show();
    }

    /**
     * Shows a page above the home screen. Home stays built underneath with its
     * scroll position, so closing the page lands exactly where the user left off.
     */
    /** Opens a page above the home screen (one Back closes it). */
    void showPage(Overlay page) { openOverlay(page); }

    private LiveTv liveTv;

    /** Live TV from the viewer's own playlists, at the top of the Channels tab. */
    LiveTv liveTv() {
        if (liveTv == null) liveTv = new LiveTv(this);
        return liveTv;
    }

    private void openOverlay(Overlay page) {
        stopTrailer();
        if (overlay == null) {
            View focused = focused();
            Object key = focused == null ? null : focused.getTag(R.id.focus_key);
            overlayReturnKey = key instanceof String ? (String) key : null;
        } else {
            // Pages stack: the one underneath is hidden, not closed, so Back returns to it as it was.
            pageFocus.put(overlay, focused());
            overlay.view().setVisibility(View.GONE);
        }
        pages.push(page);
        overlay = page;
        main.removeCallbacks(heroAdvance);
        // Nothing underneath may take focus or be read out while a page is open.
        home.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        home.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        View v = page.view();
        v.setTag(R.id.page_cover, Boolean.TRUE);
        root.addView(v, new FrameLayout.LayoutParams(-1, -1));
        v.setAlpha(0f);
        v.setTranslationY(ui.dp(16));
        v.animate().alpha(1f).translationY(0).setDuration(Motion.MEDIUM - 90).setInterpolator(Motion.STANDARD).start();
        if (usingRemote()) { View first = page.firstFocus(); if (first != null) first.requestFocus(); }
    }

    /** Closes the page on top and returns to the one beneath it, or to the home screen. */
    void closeOverlay() {
        if (overlay == null) return;
        Overlay closing = pages.pop();
        if (closing instanceof SettingsScreen) keepSetup(true); // what was just changed is kept straight away
        pageFocus.remove(closing);
        final View v = closing.view();
        overlay = pages.peek();
        if (overlay != null) {
            overlay.view().setVisibility(View.VISIBLE);
            if (usingRemote()) {
                View back = pageFocus.remove(overlay);
                if (back == null || !back.isShown()) back = overlay.firstFocus();
                if (back != null) back.requestFocus();
            }
        } else {
            scheduleTrailer();
            home.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            home.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            if (usingRemote()) {
                // Same tile as before; the home screen may have been rebuilt meanwhile, hence the lookup by name.
                View back = overlayReturnKey == null ? null : focusTarget(overlayReturnKey);
                if (back == null || !back.isShown()) back = focusTargets.get("hero:watch");
                if (back == null || !back.isShown()) back = focusTargets.get("tab:" + tab);
                if (back != null) back.requestFocus();
            }
        }
        v.animate().alpha(0f).translationY(ui.dp(16)).setDuration(Motion.FAST).setInterpolator(Motion.STANDARD)
                .withEndAction(() -> root.removeView(v)).start();
        restartHeroTimer();
        restartScreenSaver();
        // Titles may have been saved from the TV while this screen sat behind the case screen.
        if (closing instanceof CaseScreen && ((CaseScreen) closing).forTv()) renderPreservingScroll();
        syncTvLink();
    }

    /**
     * The library changed while a page was open or a player was starting; the home screen
     * underneath catches up. Only saved titles appear on For you, so only they redraw it.
     */
    void libraryChanged(boolean savedTitles) {
        if (household != null) household.changedHere();
        // For you shows saved titles in one row and saved actors and studios in another: whichever changed is redrawn.
        boolean forYou = tab == TAB_FOR_YOU && prefs.rowShown(savedTitles ? ROW_LIBRARY : ROW_SAVED_PEOPLE);
        if (tab == TAB_LIBRARY || forYou) renderPreservingScroll();
    }

    /** True when the user is driving with a remote, keyboard or controller rather than touch. */
    boolean usingRemote() { return tvDevice || !root.isInTouchMode(); }

    /**
     * A small centred card with a message and a few actions; the first action takes focus.
     * Used when something can't be done, so a tap is never met with silence.
     */
    void showNotice(String title, String body, String[] labels, Runnable[] actions) {
        Dialog d = new Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        Pad.answer(d, null);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ui.round(Ui.PANEL, 18));
        card.setPadding(ui.dp(22), ui.dp(20), ui.dp(22), ui.dp(18));
        card.addView(ui.label(title, 18, Ui.TEXT, Ui.BOLD));
        TextView text = ui.label(body, 13, Ui.TEXT_DIM, null);
        text.setLineSpacing(0, 1.2f);
        text.setPadding(0, ui.dp(8), 0, ui.dp(16));
        card.addView(text);

        // Side by side only when they fit: four in a row squeezed the last one against the edge.
        boolean stacked = !land() || labels.length > 3;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        for (int i = 0; i < labels.length; i++) {
            final Runnable action = actions[i];
            TextView b = i == 0 ? ui.primary(labels[i]) : ui.pill(labels[i], 0x33FFFFFF, Ui.TEXT);
            b.setGravity(Gravity.CENTER);
            b.setOnClickListener(v -> { d.dismiss(); if (action != null) action.run(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(stacked ? -1 : -2, -2);
            if (stacked) lp.bottomMargin = ui.dp(8); else lp.rightMargin = ui.dp(8);
            row.addView(b, lp);
        }
        card.addView(row);

        int w = Math.min(metrics().widthPixels - ui.dp(32), ui.dp(460));
        d.setContentView(card, new ViewGroup.LayoutParams(w, -2));
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        d.show();
        if (row.getChildCount() > 0) row.getChildAt(0).requestFocus();
    }

    /** A long text in full, over the page: a finger scrolls it, and so do up and down on a remote. */
    void showReading(String title, String body) {
        Dialog d = new Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        Pad.answer(d, null);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ui.round(Ui.PANEL, 18));
        card.setPadding(ui.dp(24), ui.dp(20), ui.dp(24), ui.dp(18));
        TextView heading = ui.label(title, 20, Ui.TEXT, Ui.BOLD);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(heading);
        TextView text = ui.label(body, 16, Ui.TEXT_DIM, null);
        text.setLineSpacing(0, 1.3f);
        final ScrollView scroller = new ScrollView(this);
        scroller.setFocusable(false);
        scroller.addView(text);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1);
        slp.setMargins(0, ui.dp(10), 0, ui.dp(16));
        card.addView(scroller, slp);
        TextView close = ui.primary(getString(R.string.close));
        close.setGravity(Gravity.CENTER);
        close.setOnClickListener(v -> d.dismiss());
        close.setOnKeyListener((v, code, event) -> {
            if (code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN) scroller.smoothScrollBy(0, ui.dp(code == KeyEvent.KEYCODE_DPAD_UP ? -90 : 90));
            return true;
        });
        card.addView(close, new LinearLayout.LayoutParams(-2, -2));

        int w = Math.min(metrics().widthPixels - ui.dp(32), ui.dp(620)), tallest = metrics().heightPixels - insetTop - insetBottom - ui.dp(48);
        // As tall as the words need, up to the screen.
        text.measure(View.MeasureSpec.makeMeasureSpec(w - ui.dp(48), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        card.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        d.setContentView(card, new ViewGroup.LayoutParams(w, Math.min(tallest, card.getMeasuredHeight())));
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        d.setCanceledOnTouchOutside(true);
        d.show();
        close.requestFocus();
    }

    /**
     * The small "More" that goes under a text with a line limit. It is only there when words were
     * really left out, and opens all of them; tapping the text itself does the same.
     */
    TextView moreOf(final TextView words, final String title) {
        final TextView more = ui.label(getString(R.string.read_more), 13, Ui.ACCENT, Ui.BOLD);
        more.setPadding(ui.dp(12), ui.dp(5), ui.dp(12), ui.dp(5));
        ui.roundButton(more, 14, 0x33FFFFFF);
        more.setVisibility(View.GONE);
        final View.OnClickListener open = v -> showReading(title, words.getText().toString());
        more.setOnClickListener(open);
        words.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            android.text.Layout drawn = words.getLayout();
            final boolean cut = words.getVisibility() == View.VISIBLE && drawn != null && drawn.getLineCount() > 0
                    && drawn.getEllipsisCount(drawn.getLineCount() - 1) > 0;
            if (cut == (more.getVisibility() == View.VISIBLE)) return;
            more.post(() -> {
                more.setVisibility(cut ? View.VISIBLE : View.GONE);
                words.setOnClickListener(cut ? open : null);
                words.setClickable(cut);
                words.setFocusable(false);
            });
        });
        return more;
    }

    LinearLayout.LayoutParams moreSpacing() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = ui.dp(6);
        return lp;
    }

    // ==================================================================== dialogs

    private void showAppMenu(AppRepository.App app) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        int index = apps.favoriteIndex(app.pkg);
        if (index > 0) { labels.add(getString(R.string.menu_move_left)); actions.add(() -> apps.moveFavorite(app.pkg, -1)); }
        if (index >= 0 && index < apps.favoriteCount() - 1) { labels.add(getString(R.string.menu_move_right)); actions.add(() -> apps.moveFavorite(app.pkg, 1)); }
        labels.add(getString(index >= 0 ? R.string.menu_fav_remove : R.string.menu_fav_add));
        actions.add(() -> {
            boolean added = apps.toggleFavorite(app.pkg);
            toast(getString(added ? R.string.toast_fav_added : R.string.toast_fav_removed, app.label));
        });
        labels.add(getString(R.string.menu_rename));
        actions.add(() -> renameApp(app));
        labels.add(getString(R.string.menu_tile_image));
        actions.add(() -> pickTileImage(app.pkg));
        if (tileArt.hasCustomImage(app.pkg)) { labels.add(getString(R.string.menu_tile_reset)); actions.add(() -> tileArt.resetCustomImage(app.pkg)); }
        boolean hidden = apps.isHidden(app.pkg);
        labels.add(getString(hidden ? R.string.menu_unhide : R.string.menu_hide));
        actions.add(() -> apps.setHidden(app.pkg, !hidden));
        labels.add(getString(R.string.menu_app_info));
        actions.add(() -> startSafely(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.pkg))));
        labels.add(getString(R.string.menu_uninstall));
        actions.add(() -> { if (!startSafely(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.pkg)))) toast(getString(R.string.open_failed, app.label)); });

        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(app.label)
                .setItems(labels.toArray(new String[0]), (dialog, which) -> { actions.get(which).run(); renderPreservingScroll(); })
                .show();
    }

    private void renameApp(final AppRepository.App app) {
        final EditText box = new EditText(this);
        box.setText(app.label);
        box.setSingleLine(true);
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        keyboardOnSelect(box);
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.menu_rename).setView(dialogForm(box))
                .setPositiveButton(R.string.save, (d, w) -> { prefs.setAppName(app.pkg, box.getText().toString()); apps.reload(); renderPreservingScroll(); })
                .setNeutralButton(R.string.menu_rename_own, (d, w) -> { prefs.setAppName(app.pkg, ""); apps.reload(); renderPreservingScroll(); })
                .setNegativeButton(R.string.cancel, null).show();
    }

    // ------------------------------------------------------ the town for the weather, and the remote's spare buttons

    void pickTown(final Runnable done) {
        final EditText box = new EditText(this);
        box.setHint(R.string.weather_type);
        box.setSingleLine(true);
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        keyboardOnSelect(box);
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.weather_place).setView(dialogForm(box))
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    final String typed = box.getText().toString().trim();
                    if (typed.isEmpty()) return;
                    io.execute(() -> {
                        try {
                            final List<Weather.Place> found = Weather.find(typed);
                            main.post(() -> {
                                if (found.isEmpty()) { toast(getString(R.string.weather_none, typed)); return; }
                                String[] names = new String[found.size()];
                                for (int i = 0; i < names.length; i++) names[i] = found.get(i).name;
                                new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.weather_place)
                                        .setItems(names, (x, i) -> { prefs.setWeather(found.get(i).name, found.get(i).lat + "," + found.get(i).lon); done.run(); renderPreservingScroll(); }).show();
                            });
                        } catch (IOException | JSONException | RuntimeException e) { main.post(() -> toast(CatalogRepository.describe(e instanceof RuntimeException ? new IOException(e) : e))); }
                    });
                })
                .setNeutralButton(R.string.weather_turn_off, (d, w) -> { prefs.setWeather("", ""); done.run(); renderPreservingScroll(); })
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** Waits for a button to be pressed, then asks what it should do. */
    void learnButton(final Runnable done) {
        final int[] got = {0};
        final AlertDialog d = new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.button_add).setMessage(R.string.button_press)
                .setNegativeButton(R.string.cancel, null).create();
        Pad.answer(d, (x, code, e) -> {
            if (!RemoteButtons.free(e)) return false;
            if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) got[0] = code;
            else if (got[0] == code) { d.dismiss(); pickJob(code, done); }
            return true;
        });
        d.show();
    }

    void pickJob(final int key, final Runnable done) {
        final List<String> says = new ArrayList<>(), jobs = new ArrayList<>();
        for (int i = 0; i < RemoteButtons.ACTIONS.length; i++) { says.add(getString(RemoteButtons.NAMES[i])); jobs.add(RemoteButtons.ACTIONS[i]); }
        says.add(getString(R.string.button_app)); jobs.add(RemoteButtons.APP);
        if (!RemoteButtons.does(prefs.raw(), key).isEmpty()) { says.add(getString(R.string.button_usual)); jobs.add(""); }
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(RemoteButtons.name(key)).setItems(says.toArray(new String[0]), (d, which) -> {
            if (!RemoteButtons.APP.equals(jobs.get(which))) { RemoteButtons.set(prefs.raw(), key, jobs.get(which)); done.run(); return; }
            final List<AppRepository.App> all = apps.all();
            String[] names = new String[all.size()];
            for (int i = 0; i < names.length; i++) names[i] = all.get(i).label;
            new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.button_app)
                    .setItems(names, (x, i) -> { RemoteButtons.set(prefs.raw(), key, RemoteButtons.APP + all.get(i).pkg); done.run(); }).show();
        }).show();
    }

    String buttonJob(String job) {
        if (job.startsWith(RemoteButtons.APP)) { AppRepository.App app = apps.byPackage(job.substring(4)); return app == null ? job.substring(4) : app.label; }
        for (int i = 0; i < RemoteButtons.ACTIONS.length; i++) if (RemoteButtons.ACTIONS[i].equals(job)) return getString(RemoteButtons.NAMES[i]);
        return job;
    }

    private void doJob(String job) {
        if (job.startsWith(RemoteButtons.APP)) {
            AppRepository.App app = apps.byPackage(job.substring(4));
            if (app == null) toast(getString(R.string.button_gone)); else launch(app);
            return;
        }
        if (RemoteButtons.VOICE.equals(job)) { startVoiceSearch(); return; }
        if (RemoteButtons.SETTINGS.equals(job)) { showSettings(); return; }
        if (RemoteButtons.GUIDE.equals(job)) { liveTv().openGuide(null); return; }
        if (RemoteButtons.SAVER.equals(job)) { previewScreenSaver(); return; }
        int to = RemoteButtons.LIVE.equals(job) ? TAB_CHANNELS : RemoteButtons.SEARCH.equals(job) ? TAB_DISCOVER : RemoteButtons.LIBRARY.equals(job) ? TAB_LIBRARY : RemoteButtons.APPS.equals(job) ? TAB_APPS : TAB_FOR_YOU;
        if (!tabShown(to)) return;
        while (overlay != null) closeOverlay();
        tab = to;
        render();
    }

    private void pickTileImage(String pkg) {
        tileImageTarget = pkg;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        try { startActivityForResult(pick, REQUEST_TILE_IMAGE); }
        catch (RuntimeException e) { tileImageTarget = null; toast(getString(R.string.open_failed, "image picker")); }
    }

    // ------------------------------------------------------ Plex Home profiles

    void choosePlexProfile() {
        toast(getString(R.string.plex_profile_loading));
        io.execute(() -> {
            try {
                List<PlexClient.HomeUser> users = plex.homeUsers();
                main.post(() -> {
                    if (users.size() < 2) { toast(getString(R.string.plex_profile_single)); return; }
                    String[] names = new String[users.size()];
                    for (int i = 0; i < names.length; i++) {
                        PlexClient.HomeUser u = users.get(i);
                        names[i] = u.title + (u.needsPin ? getString(R.string.plex_profile_pin_suffix) : "");
                    }
                    new Pad.Builder(this, R.style.PhoneTvDialog)
                            .setTitle(R.string.plex_profile_title)
                            .setItems(names, (d, which) -> {
                                PlexClient.HomeUser u = users.get(which);
                                if (u.needsPin) askPlexPin(u); else switchPlexProfile(u, null);
                            }).show();
                });
            } catch (IOException e) {
                final String reason = CatalogRepository.describe(e);
                main.post(() -> toast(getString(R.string.plex_failed, reason)));
            }
        });
    }

    private void askPlexPin(PlexClient.HomeUser user) {
        EditText pin = new EditText(this);
        pin.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setSingleLine(true);
        keyboardOnSelect(pin);
        FrameLayout box = new FrameLayout(this);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, 0, pad, 0);
        box.addView(pin);
        AlertDialog dialog = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(getString(R.string.plex_profile_pin_title, user.title))
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> switchPlexProfile(user, pin.getText().toString()))
                .setNegativeButton(R.string.cancel, null)
                .create();
        if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
        pin.requestFocus();
    }

    private void switchPlexProfile(PlexClient.HomeUser user, String pin) {
        io.execute(() -> {
            try {
                String token = plex.switchUser(user, pin);
                prefs.setPlexProfile(token, user.title);
                try { plex.refreshServer(); } catch (IOException | JSONException ignored) { /* refreshPlex retries and reports */ }
                main.post(() -> {
                    toast(getString(R.string.plex_profile_switched, user.title));
                    plexContinue = Collections.emptyList();
                    plexRecent = Collections.emptyList();
                    refreshPlex();
                    renderPreservingScroll();
                });
            } catch (Http.StatusException e) {
                final boolean denied = e.code == 401 || e.code == 403;
                main.post(() -> toast(denied ? getString(R.string.plex_profile_wrong_pin) : getString(R.string.plex_failed, "HTTP " + e.code)));
            } catch (IOException e) {
                final String reason = CatalogRepository.describe(e);
                main.post(() -> toast(getString(R.string.plex_failed, reason)));
            }
        });
    }

    /**
     * The system's Accessibility screen. A Shield answers "no app for that" to the usual request,
     * so the TV settings app is asked for it by name, then its main screen, then any settings at all.
     */
    void openAccessibility() {
        keeperAsked = true;
        Intent[] ways = {
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                new Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.accessibility.AccessibilityActivity"),
                new Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.system.AccessibilityActivity"),
                new Intent(Intent.ACTION_MAIN).setPackage("com.android.tv.settings"),
                new Intent(Settings.ACTION_SETTINGS),
        };
        for (int i = 0; i < ways.length; i++) {
            Intent w = ways[i];
            if (w.resolveActivity(getPackageManager()) == null) continue;
            if (startSafely(w)) {
                if (i > 0) toast(getString(R.string.keeper_find_it));
                return;
            }
        }
        toast(getString(R.string.keeper_no_settings));
    }

    /** Explains the experimental home replacement and opens the system screen that turns it on. */
    void explainHomeKeeper() {
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.keeper_title)
                .setMessage(getString(isFireTv() ? R.string.keeper_body_fire : R.string.keeper_body, getPackageName() + "/" + HomeKeeperService.class.getName()))
                .setPositiveButton(R.string.keeper_open_settings, (d, w) -> openAccessibility())
                .setNegativeButton(R.string.close, null)
                .show();
    }

    /** Tune: swipe through posters, or type a few words. */
    void tuneHero() {
        final Taste taste = new Taste(this);
        Runnable swipe = () -> openOverlay(new TasteScreen(this));
        if (!taste.anything() && prefs.heroMood().isEmpty()) {
            showNotice(getString(R.string.mood_title), getString(R.string.tune_how),
                    new String[]{getString(R.string.tune_swipe), getString(R.string.tune_type), getString(R.string.cancel)},
                    new Runnable[]{swipe, this::tuneByWords, null});
            return;
        }
        // Already tuned: carry on, or forget it all and choose again (swipe or words).
        showNotice(getString(R.string.mood_title), getString(R.string.tune_how_again),
                new String[]{getString(R.string.tune_swipe), getString(R.string.tune_type), getString(R.string.tune_start_over), getString(R.string.cancel)},
                new Runnable[]{swipe, this::tuneByWords, () -> {
                    taste.reset();
                    prefs.setHeroMood("");
                    refreshMood();
                    renderPreservingScroll();
                    toast(getString(R.string.tune_cleared));
                    main.postDelayed(this::tuneHero, 400);
                }, null});
    }

    /** "Tune the hero": two or three words, e.g. "asian romance" or "latest spanish". */
    void tuneByWords() {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding((int) (24 * d), (int) (4 * d), (int) (24 * d), 0);
        TextView help = new TextView(this);
        help.setText(R.string.mood_help);
        help.setTextColor(Ui.MUTED);
        help.setTextSize(13);
        form.addView(help);
        EditText words = new EditText(this);
        words.setSingleLine(true);
        words.setHint(R.string.mood_hint);
        words.setText(prefs.heroMood());
        words.setImeOptions(EditorInfo.IME_ACTION_DONE);
        keyboardOnSelect(words);
        form.addView(words);

        AlertDialog dialog = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.mood_title)
                .setView(form)
                .setPositiveButton(R.string.mood_show, null)
                .setNeutralButton(R.string.mood_reset, (dlg, w) -> { prefs.setHeroMood(""); refreshMood(); })
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(x -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String text = words.getText().toString().trim();
            HeroMood.Query q = HeroMood.parse(text);
            if (text.isEmpty() || q.isEmpty()) { words.setError(getString(R.string.mood_not_understood)); return; }
            prefs.setHeroMood(text);
            if (!q.unknown.isEmpty()) toast(getString(R.string.mood_ignored, TextUtils.join(", ", q.unknown)));
            dialog.dismiss();
            refreshMood();
            renderPreservingScroll();
        }));
        // Enter / Done on the keyboard submits, so a remote user never has to reach the button.
        words.setOnEditorActionListener((v, action, e) -> { dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); return true; });
        if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
        words.requestFocus();
    }

    /** Advanced: Trakt Client ID + public list URLs. Casual users never need this. */
    /** The optional TMDB key: checked against TMDB before it's kept, so a typo shows up straight away. */
    void editTmdb(Runnable done) {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding((int) (24 * d), (int) (8 * d), (int) (24 * d), 0);
        TextView help = new TextView(this);
        help.setText(R.string.tmdb_help);
        help.setTextColor(Ui.MUTED);
        help.setTextSize(13);
        form.addView(help);
        EditText key = new EditText(this);
        key.setHint(R.string.tmdb_key_hint);
        key.setSingleLine(true);
        key.setText(prefs.tmdbKey());
        keyboardOnSelect(key);
        form.addView(key);
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.tmdb_title)
                .setView(form)
                .setPositiveButton(R.string.save, (dlg, w) -> {
                    final String typed = key.getText().toString().trim();
                    if (typed.isEmpty()) { prefs.setTmdbKey(""); if (done != null) done.run(); return; }
                    toast(getString(R.string.tmdb_checking));
                    io.execute(() -> {
                        boolean ok;
                        try { Http.get("https://api.themoviedb.org/3/configuration?api_key=" + Uri.encode(typed)); ok = true; }
                        catch (IOException e) { ok = false; }
                        final boolean good = ok;
                        main.post(() -> {
                            if (good) { prefs.setTmdbKey(typed); toast(getString(R.string.tmdb_saved)); }
                            else toast(getString(R.string.tmdb_rejected));
                            if (done != null) done.run();
                        });
                    });
                })
                .setNeutralButton(R.string.trakt_turn_off, (dlg, w) -> { prefs.setTmdbKey(""); if (done != null) done.run(); })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** A line of text from the viewer, for a setting. Empty is allowed: it turns the setting off. */
    void askText(int title, int help, String current, java.util.function.Consumer<String> done) {
        EditText box = new EditText(this);
        box.setSingleLine(true);
        box.setText(current);
        keyboardOnSelect(box);
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(title)
                .setView(dialogForm(dialogText(getString(help)), box))
                .setPositiveButton(R.string.save, (d, w) -> done.accept(box.getText().toString().trim()))
                .setNeutralButton(R.string.trakt_turn_off, (d, w) -> done.accept(""))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** Settings › Sources › MDBList key: checked against MDBList before it's kept. */
    void editMdbKey(Runnable done) {
        EditText key = new EditText(this);
        key.setHint(R.string.mdb_key_hint);
        key.setSingleLine(true);
        key.setText(prefs.mdbKey());
        keyboardOnSelect(key);
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.mdb_title)
                .setView(dialogForm(dialogText(getString(R.string.mdb_help)), key))
                .setPositiveButton(R.string.save, (dlg, w) -> {
                    final String typed = key.getText().toString().trim();
                    if (typed.isEmpty()) { prefs.setMdbKey(""); if (done != null) done.run(); return; }
                    toast(getString(R.string.tmdb_checking));
                    io.execute(() -> {
                        final boolean good = MdbList.works(typed);
                        main.post(() -> {
                            if (good) { prefs.setMdbKey(typed); toast(getString(R.string.mdb_saved)); }
                            else toast(getString(R.string.mdb_rejected));
                            if (done != null) done.run();
                        });
                    });
                })
                .setNeutralButton(R.string.trakt_turn_off, (dlg, w) -> { prefs.setMdbKey(""); if (done != null) done.run(); })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** The order ratings are shown in: a tap puts that rating first, so any order is a few taps. */
    void orderRatings(Runnable done) {
        java.util.List<String> order = prefs.mdbOrder();
        String[] names = new String[order.size()];
        for (int i = 0; i < names.length; i++) names[i] = (i + 1) + ".  " + MdbList.label(order.get(i));
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.mdb_order_title)
                .setItems(names, (dlg, which) -> {
                    order.add(0, order.remove(which));
                    prefs.setMdbOrder(order);
                    if (done != null) done.run();
                    orderRatings(done);
                })
                .setNegativeButton(R.string.close, null)
                .show();
    }

    void editTrakt() {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding((int) (24 * d), (int) (8 * d), (int) (24 * d), 0);
        TextView help = new TextView(this);
        help.setText(R.string.trakt_help);
        help.setTextColor(Ui.MUTED);
        help.setTextSize(13);
        form.addView(help);
        EditText clientId = new EditText(this);
        clientId.setHint(R.string.trakt_client_hint);
        clientId.setSingleLine(true);
        clientId.setText(prefs.traktClientId());
        keyboardOnSelect(clientId);
        form.addView(clientId);
        EditText lists = new EditText(this);
        lists.setHint(R.string.trakt_lists_hint);
        lists.setMinLines(3);
        lists.setGravity(Gravity.TOP | Gravity.START);
        lists.setText(prefs.traktLists());
        keyboardOnSelect(lists);
        form.addView(lists);
        EditText user = new EditText(this);
        user.setHint(R.string.trakt_user_hint);
        user.setSingleLine(true);
        user.setText(prefs.traktUser());
        keyboardOnSelect(user);
        form.addView(user);

        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.trakt_title)
                .setView(form)
                .setPositiveButton(R.string.save, (dlg, w) -> {
                    prefs.saveTrakt(clientId.getText().toString(), lists.getText().toString());
                    prefs.setTraktUser(user.getText().toString());
                    int valid = trakt.refs().size();
                    if (!prefs.traktLists().isEmpty() && valid == 0) toast(getString(R.string.trakt_no_valid_urls));
                    refreshTrakt();
                    refreshHistory();
                })
                .setNeutralButton(R.string.trakt_turn_off, (dlg, w) -> {
                    prefs.saveTrakt("", "");
                    prefs.setTraktUser("");
                    if (!trakt.signedIn()) { traktHistory = Collections.emptyList(); traktWatchlist = Collections.emptyList(); }
                    refreshTrakt();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /**
     * Trakt sign-in: a short code to enter at trakt.tv/activate on any phone or
     * computer. The app checks back by itself and closes the box once the user says yes.
     * Pressing Back keeps the code alive until it expires; opening this again shows the same one.
     */
    void signInTrakt() {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding((int) (24 * d), (int) (8 * d), (int) (24 * d), 0);
        TextView help = new TextView(this);
        help.setText(R.string.trakt_signin_help);
        help.setTextColor(Ui.TEXT_DIM);
        help.setTextSize(15);
        form.addView(help);
        TextView code = new TextView(this);
        code.setText(R.string.plex_link_waiting);
        code.setTextColor(0xFFED1C24); // Trakt red
        code.setTextSize(20);
        code.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        code.setGravity(Gravity.CENTER);
        code.setPadding(0, (int) (16 * d), 0, (int) (12 * d));
        form.addView(code, new LinearLayout.LayoutParams(-1, -2));
        TextView note = new TextView(this);
        note.setText(R.string.trakt_signin_note);
        note.setTextColor(Ui.MUTED);
        note.setTextSize(13);
        form.addView(note);

        AlertDialog dialog = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.trakt_signin_title)
                .setView(form)
                .setPositiveButton(R.string.plex_open_link, null)
                .setNegativeButton(R.string.plex_cancel_link, (dlg, w) -> traktCode = null)
                .create();
        dialog.setOnShowListener(x -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                TraktClient.DeviceCode c = traktCode;
                String url = c == null ? TraktClient.ACTIVATE_URL : TraktClient.ACTIVATE_URL + "/" + c.user;
                if (!openUrl(url, null)) toast(getString(R.string.plex_no_browser));
            });
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).requestFocus();
        });
        dialog.show();

        Runnable showCode = () -> { if (traktCode == null) return; code.setText(traktCode.user); code.setTextSize(40); code.setLetterSpacing(0.2f); };
        if (traktCode != null && System.currentTimeMillis() < traktCode.expiresAt) { showCode.run(); return; } // already being checked
        new Thread(() -> {
            TraktClient.DeviceCode c;
            try { c = trakt.startSignIn(); }
            catch (IOException | JSONException e) {
                final String reason = CatalogRepository.describe(e);
                main.post(() -> { dialog.dismiss(); toast(getString(R.string.trakt_signin_failed, reason)); });
                return;
            }
            traktCode = c;
            main.post(showCode);
            try {
                while (traktCode == c) {
                    Thread.sleep(c.intervalSec * 1000L);
                    if (traktCode != c) return; // cancelled
                    boolean done;
                    try { done = trakt.pollSignIn(c); }
                    catch (TraktClient.SignInEnded e) { throw e; }
                    catch (IOException | JSONException e) { continue; } // network blip: keep checking
                    if (!done) continue;
                    traktCode = null;
                    main.post(() -> {
                        if (dialog.isShowing()) dialog.dismiss();
                        String name = prefs.traktAccount();
                        toast(getString(R.string.trakt_signed_in, name.isEmpty() ? "Trakt" : name));
                        refreshHistory();
                        if (overlay instanceof SettingsScreen) overlay.rebuild();
                    });
                    return;
                }
            } catch (TraktClient.SignInEnded e) {
                traktCode = null;
                main.post(() -> { if (dialog.isShowing()) dialog.dismiss(); toast(getString(R.string.trakt_signin_expired)); });
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "phonetv-trakt-signin").start();
    }

    // ============================================================== download service

    /** Signed in: who as, and a way out. Not signed in: the ways in that the service offers. */
    void debridAccount(final String service, final Runnable done) {
        final String name = Debrid.name(service);
        if (!prefs.debridKey(service).isEmpty()) {
            String who = prefs.debridAccount(service);
            showNotice(name, getString(R.string.debrid_signed_in_as, who.isEmpty() ? name : who),
                    new String[]{getString(R.string.debrid_sign_out), getString(R.string.close)},
                    new Runnable[]{() -> {
                        prefs.signOutOfDebrid(service);
                        if (service.equals(prefs.debridFirst())) prefs.setDebridFirst("");
                        Debrid.forget();
                        toast(getString(R.string.debrid_signed_out, name));
                        if (done != null) done.run();
                    }, null});
            return;
        }
        if (!Debrid.hasCodeSignIn(service)) { debridKey(service, done); return; }
        showNotice(getString(R.string.debrid_sign_in_to, name), getString(R.string.debrid_ways, name),
                new String[]{getString(R.string.debrid_by_code), getString(R.string.debrid_by_key), getString(R.string.cancel)},
                new Runnable[]{() -> debridCode(service, done), () -> debridKey(service, done), null});
    }

    private volatile Debrid.Code debridCode;

    /** A short code to type on the service's site from a phone or computer; nothing to type on the TV. */
    private void debridCode(final String service, final Runnable done) {
        final String name = Debrid.name(service);
        float d = getResources().getDisplayMetrics().density;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding((int) (24 * d), (int) (8 * d), (int) (24 * d), 0);
        final TextView help = new TextView(this);
        help.setText(getString(R.string.debrid_code_wait));
        help.setTextColor(Ui.TEXT_DIM);
        help.setTextSize(15);
        form.addView(help);
        final TextView code = new TextView(this);
        code.setTextColor(Ui.ACCENT);
        code.setTextSize(40);
        code.setLetterSpacing(0.2f);
        code.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        code.setGravity(Gravity.CENTER);
        code.setPadding(0, (int) (16 * d), 0, (int) (12 * d));
        form.addView(code, new LinearLayout.LayoutParams(-1, -2));
        final AlertDialog dialog = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(getString(R.string.debrid_sign_in_to, name))
                .setView(form)
                .setNegativeButton(R.string.cancel, (dlg, w) -> debridCode = null)
                .create();
        dialog.setOnCancelListener(x -> debridCode = null);
        dialog.show();
        new Thread(() -> {
            final Debrid.Code c;
            try { c = Debrid.begin(service); }
            catch (IOException | JSONException e) {
                final String reason = CatalogRepository.describe(e);
                main.post(() -> { dialog.dismiss(); toast(getString(R.string.debrid_failed, name, reason)); });
                return;
            }
            debridCode = c;
            main.post(() -> {
                help.setText(getString(R.string.debrid_code_help, c.page.replaceFirst("^https?://", "")));
                code.setText(c.user);
            });
            try {
                while (debridCode == c && System.currentTimeMillis() < c.until) {
                    Thread.sleep(c.everySeconds * 1000L);
                    if (debridCode != c) return; // cancelled
                    boolean in;
                    try { in = Debrid.finish(prefs, service, c); }
                    catch (IOException | JSONException blip) { continue; } // a network blip: keep asking
                    if (!in) continue;
                    debridCode = null;
                    String who;
                    try { who = Debrid.account(service, prefs.debridKey(service)); } catch (IOException | JSONException unnamed) { who = ""; }
                    prefs.setDebridAccount(service, who);
                    main.post(() -> {
                        if (dialog.isShowing()) dialog.dismiss();
                        toast(getString(R.string.debrid_now_in, name));
                        if (done != null) done.run();
                    });
                    return;
                }
                if (debridCode == c) {
                    debridCode = null;
                    main.post(() -> { if (dialog.isShowing()) dialog.dismiss(); toast(getString(R.string.debrid_code_expired)); });
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
        }, "phonetv-debrid-signin").start();
    }

    /** The service's own key, pasted or typed. Checked with the service before it is kept. */
    private void debridKey(final String service, final Runnable done) {
        final String name = Debrid.name(service);
        float d = getResources().getDisplayMetrics().density;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding((int) (24 * d), (int) (8 * d), (int) (24 * d), 0);
        TextView help = new TextView(this);
        help.setText(getString(R.string.debrid_key_help, name, Debrid.keyPage(service)));
        help.setTextColor(Ui.MUTED);
        help.setTextSize(13);
        form.addView(help);
        final EditText key = new EditText(this);
        key.setHint(R.string.debrid_key_hint);
        key.setSingleLine(true);
        keyboardOnSelect(key);
        form.addView(key);
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(getString(R.string.debrid_sign_in_to, name))
                .setView(form)
                .setPositiveButton(R.string.save, (dlg, w) -> {
                    final String typed = key.getText().toString().trim();
                    if (typed.isEmpty()) return;
                    toast(getString(R.string.debrid_checking, name));
                    new Thread(() -> {
                        String who = null, why = "";
                        try { who = Debrid.account(service, typed); }
                        catch (IOException | JSONException e) { why = e instanceof Debrid.Refused ? getString(R.string.debrid_key_refused) : CatalogRepository.describe(e); }
                        final String account = who, reason = why;
                        main.post(() -> {
                            if (account == null) { toast(getString(R.string.debrid_failed, name, reason)); return; }
                            prefs.setDebridKey(service, typed);
                            prefs.setDebridAccount(service, account);
                            toast(getString(R.string.debrid_now_in, name));
                            if (done != null) done.run();
                        });
                    }, "phonetv-debrid-key").start();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** Simkl's own Client ID, which every viewer makes for themselves at simkl.com. */
    void editSimklId(Runnable done) {
        askText(R.string.set_simkl_id, R.string.simkl_id_help, prefs.simklClientId(), id -> {
            if (!id.equals(prefs.simklClientId())) { prefs.setSimklClientId(id); simkl.signOut(); }
            if (done != null) done.run();
        });
    }

    void signInSimkl() {
        if (!simkl.hasClientId()) { editSimklId(() -> { if (simkl.hasClientId()) signInSimkl(); }); return; }
        float d = getResources().getDisplayMetrics().density;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding((int) (24 * d), (int) (8 * d), (int) (24 * d), 0);
        TextView help = new TextView(this);
        help.setText(R.string.simkl_signin_help);
        help.setTextColor(Ui.TEXT_DIM);
        help.setTextSize(15);
        form.addView(help);
        TextView code = new TextView(this);
        code.setText(R.string.plex_link_waiting);
        code.setTextColor(Ui.TEXT);
        code.setTextSize(20);
        code.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        code.setGravity(Gravity.CENTER);
        code.setPadding(0, (int) (16 * d), 0, (int) (12 * d));
        form.addView(code, new LinearLayout.LayoutParams(-1, -2));

        AlertDialog dialog = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.simkl_signin_title)
                .setView(form)
                .setPositiveButton(R.string.plex_open_link, null)
                .setNegativeButton(R.string.plex_cancel_link, (dlg, w) -> simklPin = null)
                .create();
        dialog.setOnShowListener(x -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                SimklClient.Pin p = simklPin;
                if (!openUrl(p == null ? SimklClient.PIN_URL : SimklClient.PIN_URL + "/" + p.user, null)) toast(getString(R.string.plex_no_browser));
            });
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).requestFocus();
        });
        dialog.show();

        Runnable showCode = () -> { if (simklPin == null) return; code.setText(simklPin.user); code.setTextSize(40); code.setLetterSpacing(0.2f); };
        if (simklPin != null && System.currentTimeMillis() < simklPin.expiresAt) { showCode.run(); return; }
        new Thread(() -> {
            SimklClient.Pin p;
            try { p = simkl.startSignIn(); }
            catch (IOException | JSONException e) {
                final String reason = CatalogRepository.describe(e);
                main.post(() -> { dialog.dismiss(); toast(getString(R.string.simkl_signin_failed, reason)); });
                return;
            }
            simklPin = p;
            main.post(showCode);
            try {
                while (simklPin == p) {
                    Thread.sleep(p.intervalSec * 1000L);
                    if (simklPin != p) return;
                    boolean done;
                    try { done = simkl.pollSignIn(p); }
                    catch (SimklClient.SignInEnded e) { throw e; }
                    catch (IOException | JSONException e) { continue; }
                    if (!done) continue;
                    simklPin = null;
                    main.post(() -> {
                        if (dialog.isShowing()) dialog.dismiss();
                        String name = prefs.simklAccount();
                        toast(getString(R.string.trakt_signed_in, name.isEmpty() ? "Simkl" : name));
                        refreshTrakt();
                        refreshTraktPaused();
                        if (overlay instanceof SettingsScreen) overlay.rebuild();
                    });
                    return;
                }
            } catch (SimklClient.SignInEnded e) {
                simklPin = null;
                main.post(() -> { if (dialog.isShowing()) dialog.dismiss(); toast(getString(R.string.trakt_signin_expired)); });
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "phonetv-simkl-signin").start();
    }

    void signOutSimkl() {
        simkl.signOut();
        simklPin = null;
        refreshTrakt();
        refreshTraktPaused();
        if (overlay instanceof SettingsScreen) overlay.rebuild();
    }

    void signOutTrakt() {
        showNotice(getString(R.string.trakt_signout_title), getString(R.string.trakt_signout_body),
                new String[]{getString(R.string.trakt_signout), getString(R.string.cancel)},
                new Runnable[]{() -> {
                    io.execute(trakt::signOut);
                    traktHistory = Collections.emptyList();
                    traktWatchlist = Collections.emptyList();
                    prefs.clearTraktSignIn(); // at once, so the screens below redraw signed out
                    if (overlay instanceof SettingsScreen) overlay.rebuild();
                    if (tab == TAB_LIBRARY) renderPreservingScroll();
                }, null});
    }

    /**
     * Plex PIN link flow. Shows a large code with Copy and Open-link buttons and
     * polls plex.tv until the user approves it. The PIN and its code are
     * persisted and polled on their own thread, so pressing Back (or leaving the
     * app to enter the code) doesn't lose the session: reopening Connect Plex
     * shows the same code until it's approved, cancelled or expires.
     */
    void linkPlex() {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding((int) (24 * d), (int) (8 * d), (int) (24 * d), 0);
        TextView help = new TextView(this);
        help.setText(R.string.plex_link_help);
        help.setTextColor(Ui.TEXT_DIM);
        help.setTextSize(15);
        form.addView(help);
        TextView code = new TextView(this);
        code.setText(R.string.plex_link_waiting);
        code.setTextColor(0xFFE5A00D);
        code.setTextSize(20);
        code.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        code.setGravity(Gravity.CENTER);
        code.setPadding(0, (int) (16 * d), 0, (int) (12 * d));
        form.addView(code, new LinearLayout.LayoutParams(-1, -2));
        TextView note = new TextView(this);
        note.setText(R.string.plex_link_note);
        note.setTextColor(Ui.MUTED);
        note.setTextSize(13);
        form.addView(note);

        AlertDialog dialog = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.plex_link_title)
                .setView(form)
                .setPositiveButton(R.string.plex_copy_code, null)
                .setNeutralButton(R.string.plex_open_link, null)
                .setNegativeButton(R.string.plex_cancel_link, (dlg, w) -> { prefs.clearPlexPendingPin(); plexLinking = false; })
                .create();
        dialog.setOnShowListener(x -> {
            // Custom listeners so Copy and Open don't close the dialog.
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String pending = prefs.plexPendingCode();
                if (pending.isEmpty()) return;
                android.content.ClipboardManager cb = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cb != null) cb.setPrimaryClip(android.content.ClipData.newPlainText("Plex code", pending));
                toast(getString(R.string.plex_code_copied, pending));
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                if (!openUrl(PlexClient.LINK_URL, null)) toast(getString(R.string.plex_no_browser));
            });
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).requestFocus();
        });
        dialog.setOnCancelListener(x -> { if (prefs.plexPendingPin() != 0) toast(getString(R.string.plex_still_waiting)); });
        plexDialog = dialog;
        dialog.show();

        Runnable showCode = () -> { code.setText(prefs.plexPendingCode()); code.setTextSize(44); code.setLetterSpacing(0.3f); };
        long pending = prefs.plexPendingPin();
        if (pending != 0 && !prefs.plexPendingCode().isEmpty()) {
            // A link is already in progress: show the same code instead of starting over.
            showCode.run();
            if (!plexLinking) pollPlexPin(pending, dialog);
            return;
        }
        new Thread(() -> {
            try {
                PlexClient.Pin pin = plex.createPin();
                prefs.setPlexPendingPin(pin.id, pin.code, System.currentTimeMillis() + 10 * 60_000);
                main.post(showCode);
                pollPlexPin(pin.id, dialog);
            } catch (IOException | JSONException e) {
                final String reason = CatalogRepository.describe(e);
                main.post(() -> { dialog.dismiss(); toast(getString(R.string.plex_failed, reason)); });
            }
        }, "phonetv-plex-pin").start();
    }

    /** Polls a pending PIN until approved, cancelled or expired. Safe to call from any thread. */
    private void pollPlexPin(long pinId, AlertDialog dialog) {
        if (Looper.myLooper() == Looper.getMainLooper()) { new Thread(() -> pollPlexPin(pinId, dialog), "phonetv-plex-pin").start(); return; }
        plexLinking = true;
        try {
            String token = null;
            while (token == null && prefs.plexPendingPin() == pinId) {
                Thread.sleep(PLEX_POLL_MS);
                try { token = plex.pollPin(pinId); }
                catch (IOException | JSONException e) { /* transient network error: keep polling */ }
            }
            if (token == null) return; // cancelled or expired
            prefs.savePlexAccount(token);
            prefs.clearPlexPendingPin();
            PlexClient.Server server = null;
            String error = null;
            try { server = plex.refreshServer(); }
            catch (IOException | JSONException e) { error = CatalogRepository.describe(e); }
            final PlexClient.Server s = server;
            final String err = error;
            main.post(() -> {
                AlertDialog open = plexDialog; // may be a newer dialog than the one that started polling
                if (open != null && open.isShowing()) open.dismiss();
                if (s == null) toast(err != null ? getString(R.string.plex_failed, err) : getString(R.string.plex_no_server));
                else toast(getString(s.reachable ? R.string.plex_connected : R.string.plex_connected_offline, s.name));
                refreshPlex();
                renderPreservingScroll();
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            plexLinking = false;
        }
    }

    // ==================================================================== actions

    static final String[] PLAYERS = {Prefs.PLAY_HERE, Prefs.PLAY_STREMIO, Prefs.PLAY_NUVIO, Prefs.PLAY_PLEX};

    /** Brand name of a player app; these aren't translated. */
    static String playerName(String player) {
        switch (player) {
            case Prefs.PLAY_NUVIO: return "Nuvio";
            case Prefs.PLAY_PLEX: return "Plex";
            case Prefs.PLAY_HERE: return "Phone TV";
            default: return "Stremio";
        }
    }

    /** Package of the installed app behind a player, or null when Phone TV can't find one. */
    String playerPackage(String player) {
        switch (player) {
            case Prefs.PLAY_PLEX: return isInstalled(PlexClient.PACKAGE) ? PlexClient.PACKAGE : null;
            // Phone TV's own player counts as "installed" once an add-on that finds streams is.
            case Prefs.PLAY_HERE: return hasStreamAddon() ? getPackageName() : null;
            case Prefs.PLAY_NUVIO: return handlerOf("nuvio://meta", "nuvio", NUVIO_PACKAGES);
            default: return handlerOf("stremio:///detail", "stremio", STREMIO_PACKAGE);
        }
    }

    private boolean isInstalled(String pkg) {
        if (apps.byPackage(pkg) != null) return true;
        try { getPackageManager().getPackageInfo(pkg, 0); return true; }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { return false; }
    }

    /**
     * Finds an app by its known package names, then by asking who answers its link
     * scheme. The second step covers renamed builds (beta, TV, store flavors).
     */
    private String handlerOf(String link, String nameHint, String... knownPackages) {
        for (String pkg : knownPackages) if (isInstalled(pkg)) return pkg;
        Intent probe = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
        for (android.content.pm.ResolveInfo r : getPackageManager().queryIntentActivities(probe, 0)) {
            String pkg = r.activityInfo == null ? null : r.activityInfo.packageName;
            if (pkg != null && pkg.contains(nameHint)) return pkg;
        }
        return null;
    }

    /** Whether an app is on this device, as {@link Services} asks it. */
    boolean hasApp(String pkg) { return isInstalled(pkg); }

    /**
     * Opens a title in the streaming app that carries it: its own page there when the link is
     * known, the app's search for its name when not, and failing both, the app itself.
     */
    void openService(Services.Match match, MediaItem m) {
        Intent launcher = getPackageManager().getLeanbackLaunchIntentForPackage(match.pkg);
        if (launcher == null) launcher = getPackageManager().getLaunchIntentForPackage(match.pkg);
        List<Intent> ways = Services.intents(match, m.title, launcher);
        for (int i = 0; i < ways.size(); i++) {
            Intent way = ways.get(i);
            if (way == launcher) {
                // Nothing reaches the title itself: say so here, where it can be read, then open the app.
                final Intent open = way;
                showNotice(match.service.name, getString(R.string.service_only_app, match.service.name, m.title),
                        new String[]{getString(R.string.service_open_app, match.service.name), getString(R.string.cancel)},
                        new Runnable[]{() -> {
                            if (!startSafely(open)) { toast(getString(R.string.service_wont_open, match.service.name)); return; }
                            if (m.id != null && m.id.startsWith("tt")) { library.watched(m, "", match.service.name); libraryChanged(false); }
                        }, null});
                return;
            }
            // Only what the app says it answers to: a request it doesn't know can open nothing and say nothing.
            if (way.resolveActivity(getPackageManager()) == null || !startSafely(way)) continue;
            // Handed to a streaming app: it goes in the history, as a title handed to any other app does.
            if (m.id != null && m.id.startsWith("tt")) { library.watched(m, "", match.service.name); libraryChanged(false); }
            return;
        }
        toast(getString(R.string.service_wont_open, match.service.name));
    }

    /** "Watch": Plex items play; otherwise the user's chosen app, or the details page to choose. */
    void play(MediaItem m) {
        if (m.source == MediaItem.Source.PLEX) { openPlexItem(m); return; }
        String with = prefs.playWith();
        if (Prefs.PLAY_ASK.equals(with)) showDetails(m); else openWith(with, m, null);
    }

    /**
     * Hands a title (or one episode of a show) to an app. If the app isn't on the
     * device this says so instead of doing nothing.
     */
    boolean hasStreamAddon() {
        return !Addons.of(this).streamers().isEmpty();
    }

    /**
     * A title picked from a playlist's own movies or shows. Its page is the one it has everywhere
     * else in Phone TV when the catalog knows it; finding that out takes a moment.
     */
    void openFromPlaylist(final Vod.Entry e) {
        final long now = System.currentTimeMillis();
        if (now - openingAt < 8_000) return; // pressed twice
        openingAt = now;
        final Runnable say = () -> toast(getString(R.string.vod_opening, e.title));
        main.postDelayed(say, 900);
        lookups.execute(() -> {
            final MediaItem m = Vod.of(this).page(e);
            main.post(() -> {
                openingAt = 0;
                main.removeCallbacks(say);
                if (!isFinishing()) showDetails(m);
            });
        });
    }

    private long openingAt;

    void openWith(String player, MediaItem m, String episodeId) {
        if (Vod.of(this).chose(m.id)) { showStreams(m, episodeId); return; } // no other app has the viewer's playlist
        if (Prefs.PLAY_HERE.equals(player)) { showStreams(m, episodeId); return; }
        String pkg = playerPackage(player);
        if (pkg == null) { showMissingApp(player, m); return; }
        String type = m.isShow() ? "series" : "movie";
        boolean opened;
        switch (player) {
            case Prefs.PLAY_PLEX:
                // Plex has no public "open by IMDb id" link, so hand the title to its search.
                opened = startSafely(new Intent(Intent.ACTION_SEARCH).setPackage(pkg).putExtra(SearchManager.QUERY, m.title));
                break;
            case Prefs.PLAY_NUVIO:
                // That app's links only reach a title's page. For one episode its TV edition takes the same
                // extras its own Continue watching row uses, which open that episode's sources.
                opened = (episodeId != null && "com.nuvio.tv".equals(pkg) && openNuvioEpisode(pkg, m, episodeId))
                        || openUrl("nuvio://meta?type=" + type + "&id=" + Uri.encode(m.id), pkg);
                break;
            default:
                // Pinned to Stremio's own package: other apps also register the stremio:// scheme.
                opened = openUrl("stremio:///detail/" + type + "/" + m.id + (episodeId == null ? "" : "/" + Uri.encode(episodeId)), pkg);
        }
        // Phone TV can't see what the player does next; opening a title is what counts as watching it.
        if (opened) { library.watched(m, Library.episodeLabel(episodeId), playerName(player)); libraryChanged(false); return; }
        // The link wasn't accepted (very old or unusual build): open the app and tell the user what to look for.
        AppRepository.App app = apps.byPackage(pkg);
        if (app != null && launch(app)) toast(getString(R.string.opening_search, playerName(player), m.title));
        else showMissingApp(player, m);
    }

    private boolean openNuvioEpisode(String pkg, MediaItem m, String episodeId) {
        Intent start = getPackageManager().getLaunchIntentForPackage(pkg);
        if (start == null) start = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (start == null) return false;
        String[] parts = episodeId.split(":");
        int season = -1, episode = -1;
        try {
            season = Integer.parseInt(parts[parts.length - 2]);
            episode = Integer.parseInt(parts[parts.length - 1]);
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException ignored) { /* the app reads them from the id too */ }
        start.putExtra("contentId", m.id).putExtra("contentType", "series").putExtra("launchMode", "stream")
                .putExtra("videoId", episodeId).putExtra("name", m.title)
                .putExtra("season", season).putExtra("episode", episode);
        String poster = m.poster(400), backdrop = m.backdrop(1280);
        if (poster != null) start.putExtra("poster", poster);
        if (backdrop != null) start.putExtra("backdrop", backdrop);
        // Already running: bring it forward and let it act on the new extras.
        start.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return startSafely(start);
    }

    void openPlexItem(MediaItem m) {
        boolean playable = "movie".equals(m.type) || "episode".equals(m.type);
        // Without the Plex app there's still a way to watch: straight from the server.
        if (playable && (prefs.plexPlaysHere() || !isInstalled(PlexClient.PACKAGE))) { playPlexHere(m); return; }
        openPlexApp(m);
    }

    /** Plays a Plex movie or episode in Phone TV's player, straight from the user's server. */
    private void playPlexHere(MediaItem m) {
        new Thread(() -> {
            try {
                PlexClient.Stream s = plex.stream(m);
                main.post(() -> {
                    Bundle server = new Bundle();
                    server.putString("base", s.base);
                    server.putString("token", s.token);
                    server.putString("client", s.clientId);
                    server.putString("key", s.ratingKey);
                    server.putString("fallback", s.transcoded);
                    plexInPlayer = m;
                    Intent i = new Intent(this, PlayerActivity.class)
                            .putExtra(PlayerActivity.X_URL, s.direct).putExtra(PlayerActivity.X_PLEX, server)
                            .putExtra(PlayerActivity.X_TYPE, "episode".equals(m.type) ? "series" : "movie")
                            .putExtra(PlayerActivity.X_TITLE, m.title).putExtra(PlayerActivity.X_LABEL, m.subtitle)
                            .putExtra(PlayerActivity.X_ADDON, "Plex").putExtra(PlayerActivity.X_RESUME, m.viewOffsetMs)
                            .putExtra(PlayerActivity.X_BACKDROP, m.backdrop(1280)); // shown while the film starts
                    try {
                        Bundle onThisScreen = launchOptions();
                        if (onThisScreen != null) startActivityForResult(i, REQUEST_PLAYER, onThisScreen);
                        else startActivityForResult(i, REQUEST_PLAYER);
                    } catch (RuntimeException e) { toast(getString(R.string.player_failed)); }
                });
            } catch (IOException | JSONException e) {
                final String why = CatalogRepository.describe(e);
                main.post(() -> {
                    toast(getString(R.string.plex_play_failed, why));
                    if (isInstalled(PlexClient.PACKAGE)) openPlexApp(m);
                });
            }
        }, "phonetv-plex-play").start();
    }

    private MediaItem plexInPlayer; // the Plex title Phone TV's player was opened for, if any
    private MediaItem playerItem;   // whatever the player was opened for, to come back to its page

    /** After watching: the sources page has done its job, and the title's page is where Back should land. */
    private void returnToTitle(MediaItem m) {
        while (overlay instanceof StreamScreen) closeOverlay();
        if (overlay instanceof DetailsScreen && ((DetailsScreen) overlay).shows(m)) { overlay.rebuild(); return; } // refresh watched marks
        showDetails(m);
    }

    void openPlexApp(MediaItem m) {
        if (!isInstalled(PlexClient.PACKAGE)) { showMissingApp(Prefs.PLAY_PLEX, null); return; }
        Intent resume = new Intent(Intent.ACTION_VIEW, Uri.parse(PlexClient.playUri(m))).setPackage(PlexClient.PACKAGE)
                .putExtra("android.intent.extra.START_PLAYBACK", true); // still read by older Plex builds
        if (startSafely(resume)) return;
        if (openUrl(PlexClient.webUrl(m), PlexClient.PACKAGE)) return;
        AppRepository.App app = apps.byPackage(PlexClient.PACKAGE);
        if (app != null && launch(app)) toast(getString(R.string.opening_search, "Plex", m.title));
        else showMissingApp(Prefs.PLAY_PLEX, null);
    }

    /** Explains that an app isn't on the device, with a way to get it or pick another. */
    void showMissingApp(String player, MediaItem m) {
        String name = playerName(player);
        boolean canChoose = m != null && m.source != MediaItem.Source.PLEX && !(overlay instanceof DetailsScreen);
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add(getString(R.string.missing_get, name));
        actions.add(() -> openStore(player));
        if (canChoose) { labels.add(getString(R.string.missing_choose)); actions.add(() -> showDetails(m)); }
        labels.add(getString(R.string.close));
        actions.add(null);
        showNotice(getString(R.string.missing_title, name), getString(R.string.missing_body, name),
                labels.toArray(new String[0]), actions.toArray(new Runnable[0]));
    }

    private void openStore(String player) {
        if (Prefs.PLAY_NUVIO.equals(player)) { if (!openUrl(NUVIO_URL, null)) toast(getString(R.string.no_store)); return; }
        String pkg = Prefs.PLAY_PLEX.equals(player) ? PlexClient.PACKAGE : STREMIO_PACKAGE;
        if (startSafely(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg)))) return;
        if (!openUrl("https://play.google.com/store/apps/details?id=" + pkg, null)) toast(getString(R.string.no_store));
    }

    /**
     * Plays a trailer. With a known YouTube id the video opens directly; otherwise
     * we search. YouTube's TV apps don't take search URLs, so they get a search intent.
     */
    void openTrailer(MediaItem m, String youtubeId) {
        boolean known = youtubeId != null && !youtubeId.isEmpty();
        // YouTube left open in the background brings back whatever it was last playing and drops
        // what it was handed. Started afresh, in its own clean task, it plays this trailer.
        for (String pkg : YOUTUBE_APPS) {
            if (!known || apps.byPackage(pkg) == null) continue;
            Intent watch = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=" + youtubeId))
                    .setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
            if (startSafely(watch)) return;
        }
        if (known && startSafely(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=" + youtubeId)).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK))) return;
        String query = m.title + " " + m.year + " trailer";
        for (String pkg : YOUTUBE_APPS) {
            if (apps.byPackage(pkg) == null) continue;
            if (startSafely(new Intent(Intent.ACTION_SEARCH).setPackage(pkg).putExtra(SearchManager.QUERY, query).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK))) return;
        }
        if (openUrl("https://www.youtube.com/results?search_query=" + Uri.encode(query), null)) return;
        showNotice(getString(R.string.no_trailer_title), getString(R.string.no_trailer_app),
                new String[]{getString(R.string.close)}, new Runnable[]{null});
    }

    /** YouTube's apps, TV builds first. */
    private static final String[] YOUTUBE_APPS = {"com.google.android.youtube.tv", "com.amazon.firetv.youtube",
            "com.google.android.youtube.googletv", "com.google.android.youtube"};

    /** Opens a URL, optionally pinned to one app. @return false if nothing could handle it. */
    boolean openUrl(String url, String pkg) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        if (pkg != null) i.setPackage(pkg);
        return startSafely(i);
    }

    /** Opens an installed app. @return false if it couldn't be started. */
    private boolean launch(AppRepository.App app) { return startSafely(apps.launchIntent(app)); }

    boolean startSafely(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Bundle onThisScreen = launchOptions();
        if (onThisScreen != null) {
            try { startActivity(i, onThisScreen); return true; }
            catch (RuntimeException refused) { /* this app won't open on the TV; let Android place it */ }
        }
        try {
            startActivity(i);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * A passing line at the foot of the screen. A long one would be gone, or cut off, before
     * it could be read from a sofa, so anything long is put in a box that waits to be closed.
     */
    void toast(String s) {
        if (s == null || s.isEmpty()) return;
        if (s.length() > TOAST_AT_MOST && !isFinishing() && !isDestroyed()) {
            showNotice(getString(R.string.app_name), s, new String[]{getString(R.string.close)}, new Runnable[]{null});
            return;
        }
        Said.say(this, s);
    }

    private static final int TOAST_AT_MOST = 110;

    // ================================================================ built-in player

    /**
     * The sources for a movie or episode from the user's add-ons. With none installed,
     * says so and offers the add-on settings instead of an empty list.
     */
    void showStreams(MediaItem m, String episodeId) { showStreams(m, episodeId, true); }

    /** @param mayAutoPlay false when the viewer wants to choose, whatever "Play the first source" says */
    void showStreams(MediaItem m, String episodeId, boolean mayAutoPlay) {
        // Sources opened for anything but the scene just asked for: that scene is over with.
        if (!sceneStays) sceneKey = null;
        sceneStays = false;
        if (!hasStreamAddon()) {
            showNotice(getString(R.string.sources_no_addons_title), getString(R.string.sources_no_addons_body),
                    new String[]{getString(R.string.sources_open_addons), getString(R.string.cancel)},
                    new Runnable[]{() -> showSettingsAt(SettingsScreen.ADDONS), null});
            return;
        }
        // A show with no episode named: there is nothing to ask the add-ons for until one is chosen.
        if (m.isShow() && episodeId == null) { playShow(m, mayAutoPlay); return; }
        String label = Library.episodeLabel(episodeId);
        String next = null, nextLabel = null;
        CatalogRepository.Details d = catalog.cachedDetails(m);
        if (episodeId != null && d != null) {
            CatalogRepository.Episode after = nextEpisode(d, episodeId);
            if (after != null) { next = after.id; nextLabel = Library.episodeLabel(after.season, after.number); }
            for (CatalogRepository.Episode e : d.episodes) if (e.id.equals(episodeId) && !e.title.isEmpty()) label += "  ·  " + e.title;
        }
        openOverlay(new StreamScreen(this, m, episodeId, label, next, nextLabel, mayAutoPlay));
    }

    /**
     * The episode after this one, in viewing order, skipping specials. Null at the end, and
     * null when the one after hasn't aired: there is nothing to play yet.
     */
    static CatalogRepository.Episode nextEpisode(CatalogRepository.Details d, String episodeId) {
        List<CatalogRepository.Episode> order = new ArrayList<>();
        for (int season : d.seasons()) if (season != 0) order.addAll(d.season(season));
        int at = -1;
        for (int i = 0; i < order.size() && at < 0; i++) if (order.get(i).id.equals(episodeId)) at = i;
        // Ids aren't always written the same way twice; the season and episode numbers in them are.
        int[] n = at < 0 ? CatalogRepository.numbered(episodeId) : null;
        for (int i = 0; n != null && i < order.size() && at < 0; i++) if (order.get(i).season == n[0] && order.get(i).number == n[1]) at = i;
        if (at < 0 || at + 1 >= order.size()) return null;
        CatalogRepository.Episode after = order.get(at + 1);
        return after.unaired(System.currentTimeMillis()) ? null : after;
    }

    /** The first episode still to come, by the catalog's dates; null when none is announced. */
    static CatalogRepository.Episode upcoming(CatalogRepository.Details d, long now) {
        CatalogRepository.Episode soonest = null;
        for (CatalogRepository.Episode e : d.episodes) {
            if (e.season == 0 || !e.unaired(now)) continue;
            if (soonest == null || CatalogRepository.airTime(e.released) < CatalogRepository.airTime(soonest.released)) soonest = e;
        }
        return soonest;
    }

    /**
     * Plays a show from where it was left: the unfinished episode, the one after the last
     * finished, or the first. Its episode list is fetched first if it isn't to hand.
     */
    private void playShow(final MediaItem m, final boolean mayAutoPlay) {
        new Thread(() -> {
            CatalogRepository.Details found;
            try { found = catalog.details(m); } catch (IOException | JSONException | RuntimeException unanswered) { found = null; }
            final CatalogRepository.Details d = found;
            main.post(() -> {
                CatalogRepository.Episode pick = d == null ? null : whereLeft(d, Progress.of(this).get(m.id));
                if (pick == null) { showDetails(m); return; } // no list to choose from: the page says why
                showStreams(m, pick.id, mayAutoPlay);
            });
        }, "phonetv-play-show").start();
    }

    /** The episode a saved place points at (or the one after, when that was finished); the first episode without one. */
    static CatalogRepository.Episode whereLeft(CatalogRepository.Details d, Progress.Entry left) {
        List<CatalogRepository.Episode> order = new ArrayList<>();
        for (int season : d.seasons()) if (season != 0) order.addAll(d.season(season));
        if (order.isEmpty()) return null;
        if (left == null || left.episodeId.isEmpty()) return order.get(0);
        for (CatalogRepository.Episode e : order) {
            if (!e.id.equals(left.episodeId)) continue;
            if (!left.finished()) return e;
            CatalogRepository.Episode after = nextEpisode(d, e.id);
            return after == null ? e : after;
        }
        return order.get(0);
    }

    void startPlayer(MediaItem m, String episodeId, String label, String url, Map<String, String> headers, String addon,
                     long resumeMs, String nextEpisodeId, String nextLabel) {
        startPlayer(m, episodeId, label, url, headers, addon, resumeMs, nextEpisodeId, nextLabel, null);
    }

    private static Bundle asBundle(Map<String, String> headers) {
        Bundle h = new Bundle();
        for (Map.Entry<String, String> e : headers.entrySet()) h.putString(e.getKey(), e.getValue());
        return h;
    }

    /** @param spares other sources for the same thing, in order, for the player to fall back on; may be null */
    void startPlayer(MediaItem m, String episodeId, String label, String url, Map<String, String> headers, String addon,
                     long resumeMs, String nextEpisodeId, String nextLabel, List<Addons.Stream> spares) {
        Bundle h = asBundle(headers);
        Intent i = new Intent(this, PlayerActivity.class)
                .putExtra(PlayerActivity.X_URL, url).putExtra(PlayerActivity.X_HEADERS, h)
                .putExtra(PlayerActivity.X_ID, m.id).putExtra(PlayerActivity.X_TYPE, m.isShow() ? "series" : "movie")
                .putExtra(PlayerActivity.X_EPISODE, episodeId).putExtra(PlayerActivity.X_TITLE, m.title)
                .putExtra(PlayerActivity.X_LABEL, label).putExtra(PlayerActivity.X_ADDON, addon)
                .putExtra(PlayerActivity.X_POSTER, m.posterRef).putExtra(PlayerActivity.X_BACKDROP, m.backdropRef)
                .putExtra(PlayerActivity.X_LOGO, m.logoRef).putExtra(PlayerActivity.X_RESUME, resumeMs)
                .putExtra(PlayerActivity.X_NEXT_EPISODE, nextEpisodeId).putExtra(PlayerActivity.X_NEXT_LABEL, nextLabel);
        // A show brings its episode list along, so the player can offer them without leaving.
        CatalogRepository.Details known = episodeId == null ? null : catalog.cachedDetails(m);
        if (known != null && !known.episodes.isEmpty()) {
            ArrayList<String> list = new ArrayList<>();
            for (CatalogRepository.Episode e : known.episodes) {
                if (e.season <= 0) continue; // specials aren't part of the run
                list.add(e.id + "\t" + Library.episodeLabel(e.season, e.number) + "\t" + (e.title == null ? "" : e.title.replace('\t', ' ')));
            }
            i.putExtra(PlayerActivity.X_EPISODES, list);
        }
        if (spares != null && !spares.isEmpty()) {
            ArrayList<Bundle> others = new ArrayList<>();
            for (Addons.Stream s : spares) {
                Bundle b = new Bundle();
                b.putString(PlayerActivity.X_URL, s.url);
                b.putString(PlayerActivity.X_ADDON, s.addon);
                b.putBundle(PlayerActivity.X_HEADERS, asBundle(s.headers));
                others.add(b);
            }
            i.putParcelableArrayListExtra(PlayerActivity.X_SPARES, others);
        }
        playerItem = m;
        try {
            Bundle onThisScreen = launchOptions();
            if (onThisScreen != null) startActivityForResult(i, REQUEST_PLAYER, onThisScreen);
            else startActivityForResult(i, REQUEST_PLAYER);
        } catch (RuntimeException e) {
            toast(getString(R.string.player_failed));
        }
    }

    /** A stream link handed to another video app (VLC, MX Player, Just Player…). */
    void playElsewhere(String url, String title) {
        Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*").putExtra("title", title);
        if (!startSafely(Intent.createChooser(view, getString(R.string.player_open_elsewhere)))) toast(getString(R.string.player_no_other));
    }

    // ------------------------------------------------------------ videos on this device

    private static final int REQUEST_LOCAL_FOLDER = 48;

    /** One video file in the chosen folder. */
    static final class LocalVideo {
        final String name, address;
        final long size;
        LocalVideo(String name, String address, long size) { this.name = name; this.address = address; this.size = size; }
    }

    /** A file's name as a title: no extension, dots and underscores as spaces. */
    static String localTitle(String file) {
        String t = file;
        int dot = t.lastIndexOf('.');
        if (dot > 0 && t.length() - dot <= 6) t = t.substring(0, dot);
        return t.replace('_', ' ').replaceAll("\\.(?=\\S)", " ").replaceAll("\\s+", " ").trim();
    }

    static boolean localVideoName(String name, String mime) {
        if (mime != null && mime.startsWith("video/")) return true;
        String n = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        for (String ext : new String[]{".mkv", ".mp4", ".m4v", ".avi", ".mov", ".webm", ".ts", ".m2ts", ".wmv", ".mpg", ".mpeg", ".flv"}) if (n.endsWith(ext)) return true;
        return false;
    }

    /**
     * Settings › Sources › Videos on this device. The viewer picks a folder once with Android's
     * own folder chooser, which is the only thing Phone TV is then allowed to read: no blanket
     * storage permission is asked for. Its videos, and those one folder down, are listed to play.
     */
    void localVideos() {
        final String folder = prefs.localFolder();
        if (folder.isEmpty()) { pickLocalFolder(); return; }
        toast(getString(R.string.local_reading));
        io.execute(() -> {
            final List<LocalVideo> found = new ArrayList<>();
            String problem = null;
            try {
                Uri tree = Uri.parse(folder);
                listLocal(tree, android.provider.DocumentsContract.getTreeDocumentId(tree), "", 0, found);
            } catch (RuntimeException e) { problem = String.valueOf(e.getMessage()); }
            java.util.Collections.sort(found, (x, y) -> x.name.compareToIgnoreCase(y.name));
            final String p = problem;
            main.post(() -> {
                if (p != null && found.isEmpty()) { prefs.setLocalFolder(""); toast(getString(R.string.local_gone)); return; }
                String[] lines = new String[found.size() + 1];
                for (int i = 0; i < found.size(); i++) lines[i] = found.get(i).name + (found.get(i).size > 0 ? "  ·  " + Addons.sizeLabel(found.get(i).size) : "");
                lines[found.size()] = getString(R.string.local_change);
                new Pad.Builder(this, R.style.PhoneTvDialog)
                        .setTitle(found.isEmpty() ? getString(R.string.local_empty) : getResources().getQuantityString(R.plurals.local_count, found.size(), found.size()))
                        .setItems(lines, (d, which) -> { if (which == found.size()) pickLocalFolder(); else playLocal(found.get(which)); })
                        .setNegativeButton(R.string.close, null).show();
            });
        });
    }

    private void pickLocalFolder() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(pick, REQUEST_LOCAL_FOLDER); }
        catch (android.content.ActivityNotFoundException e) { toast(getString(R.string.local_no_picker)); }
    }

    private void listLocal(Uri tree, String folderId, String prefix, int depth, List<LocalVideo> out) {
        Uri children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId);
        String[] want = {android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE, android.provider.DocumentsContract.Document.COLUMN_SIZE};
        List<String[]> folders = new ArrayList<>();
        try (android.database.Cursor c = getContentResolver().query(children, want, null, null, null)) {
            while (c != null && c.moveToNext() && out.size() < 500) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (name == null || name.startsWith(".")) continue;
                if (android.provider.DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) { if (depth < 2) folders.add(new String[]{id, name}); continue; }
                if (!localVideoName(name, mime)) continue;
                out.add(new LocalVideo(prefix + localTitle(name), android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), c.isNull(3) ? 0 : c.getLong(3)));
            }
        }
        for (String[] f : folders) if (out.size() < 500) listLocal(tree, f[0], prefix + f[1] + " / ", depth + 1, out);
    }

    private void playLocal(LocalVideo v) {
        Intent i = new Intent(this, PlayerActivity.class)
                .putExtra(PlayerActivity.X_URL, v.address).putExtra(PlayerActivity.X_TYPE, "movie")
                .putExtra(PlayerActivity.X_TITLE, v.name).putExtra(PlayerActivity.X_ADDON, getString(R.string.local_title))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            Bundle onThisScreen = launchOptions();
            if (onThisScreen != null) startActivityForResult(i, REQUEST_PLAYER, onThisScreen);
            else startActivityForResult(i, REQUEST_PLAYER);
        } catch (RuntimeException e) { toast(getString(R.string.player_failed)); }
    }

    /** The link that opens the web version with this device's add-ons already in it. */
    static String webSetupLink(JSONArray addons) throws JSONException {
        String json = new JSONObject().put("addons", addons).toString();
        return "https://zgenmedia.github.io/phone-tv/app/#/import/"
                + android.util.Base64.encodeToString(json.getBytes(java.nio.charset.StandardCharsets.UTF_8), android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
    }

    /**
     * Settings › System › Your setup › Open on the web: a code for a phone's camera that opens Phone TV's
     * web version with this device's add-ons in it. Nothing is uploaded: the add-ons ride in the
     * link itself, after the "#", which a browser keeps to itself.
     */
    void webSetup() {
        final String page;
        try { page = webSetupLink(Addons.of(this).exportList()); }
        catch (JSONException e) { toast(getString(R.string.setup_failed, e.getMessage())); return; }
        android.graphics.Bitmap code = QrCode.of(page, ui.dp(260));
        if (code == null) {
            // More add-ons than one code can hold.
            new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.web_setup_title)
                    .setView(dialogForm(dialogText(getString(R.string.web_setup_too_many)))).setPositiveButton(R.string.close, null).show();
            return;
        }
        ImageView qr = new ImageView(this);
        qr.setImageBitmap(code);
        qr.setBackgroundColor(0xFFFFFFFF);
        qr.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
        LinearLayout qrRow = new LinearLayout(this);
        qrRow.setGravity(Gravity.CENTER);
        qrRow.addView(qr, new LinearLayout.LayoutParams(ui.dp(240), ui.dp(240)));
        final Intent browse = new Intent(Intent.ACTION_VIEW, Uri.parse(page));
        Pad.Builder b = new Pad.Builder(this, R.style.PhoneTvDialog);
        b.setTitle(R.string.web_setup_title).setView(dialogForm(dialogText(getString(R.string.web_setup_help)), qrRow)).setNegativeButton(R.string.close, null);
        if (!tvDevice && browse.resolveActivity(getPackageManager()) != null)
            b.setPositiveButton(R.string.addon_configure_here, (d, w) -> { if (!startSafely(browse)) toast(getString(R.string.report_no_browser)); });
        b.show();
    }

    /** A long press on a source: play it in another app, or send it to a TV. */
    void sourceMenu(final String url, final String title, final String poster) {
        String[] lines = {getString(R.string.player_open_elsewhere), getString(R.string.cast_send)};
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(title)
                .setItems(lines, (d, which) -> { if (which == 0) playElsewhere(url, title); else castVideo(url, title, poster); })
                .setNegativeButton(R.string.close, null).show();
    }

    private Cast.Session casting;

    /** Finds Chromecasts on the network, sends the video to the one picked, and stays up as its remote. */
    void castVideo(final String url, final String title, final String poster) {
        final TextView status = dialogText(getString(R.string.cast_looking));
        final LinearLayout found = new LinearLayout(this);
        found.setOrientation(LinearLayout.VERTICAL);
        final AlertDialog dialog = new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.cast_send)
                .setView(dialogForm(status, found))
                .setNeutralButton(R.string.cast_pause, null)
                .setPositiveButton(R.string.cast_stop, null)
                .setNegativeButton(R.string.close, null).create();
        dialog.show();
        final android.widget.Button pause = dialog.getButton(AlertDialog.BUTTON_NEUTRAL), stop = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        pause.setVisibility(View.GONE);
        stop.setVisibility(View.GONE);
        final Cast.Session[] session = {null};
        pause.setOnClickListener(v -> {
            final Cast.Session s = session[0];
            if (s == null) return;
            final boolean paused = "PAUSED".equals(s.state);
            io.execute(() -> { try { if (paused) s.resume(); else s.pause(); } catch (IOException | JSONException ignored) { /* the watcher notices a lost TV */ } });
        });
        stop.setOnClickListener(v -> { final Cast.Session s = session[0]; if (s != null) io.execute(s::stop); casting = null; dialog.dismiss(); });
        new Thread(() -> {
            final List<Cast.Device> devices = Cast.find(4000);
            main.post(() -> {
                if (!dialog.isShowing()) return;
                if (devices.isEmpty()) { status.setText(R.string.cast_none); return; }
                status.setText(R.string.cast_pick);
                for (final Cast.Device dev : devices) {
                    TextView line = ui.label(dev.name, 16, Ui.TEXT, Ui.MEDIUM);
                    line.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
                    line.setFocusable(true);
                    line.setBackground(ui.ripple(ui.round(0x1FFFFFFF, 10)));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.topMargin = ui.dp(8);
                    line.setOnClickListener(v -> {
                        found.removeAllViews();
                        status.setText(getString(R.string.cast_sending, dev.name));
                        new Thread(() -> {
                            String problem = null;
                            Cast.Session s = null;
                            try {
                                String address = Cast.forTv(url);
                                if (address == null) problem = getString(R.string.cast_not_this);
                                else {
                                    Cast.Session old = casting;
                                    if (old != null) old.close();
                                    s = new Cast.Session(dev);
                                    s.play(address, Cast.mime(address), title, poster, 0);
                                }
                            } catch (IOException | JSONException | RuntimeException e) {
                                problem = e.getMessage() == null ? CatalogRepository.describe(e) : e.getMessage();
                                if (s != null) s.close();
                                s = null;
                            }
                            final Cast.Session live = s;
                            final String p = problem;
                            main.post(() -> {
                                if (p != null) { status.setText(getString(R.string.cast_failed, p)); return; }
                                session[0] = casting = live;
                                status.setText(getString(R.string.cast_playing, title, dev.name));
                                pause.setVisibility(View.VISIBLE);
                                stop.setVisibility(View.VISIBLE);
                                pause.requestFocus();
                            });
                            // Keeps the link to the TV alive for as long as it plays, with the remote open or closed.
                            while (live != null && live.tick()) {
                                final String state = live.state;
                                main.post(() -> { if (dialog.isShowing()) pause.setText("PAUSED".equals(state) ? R.string.cast_resume : R.string.cast_pause); });
                                if ("IDLE".equals(state) && "FINISHED".equals(live.idleReason)) { live.stop(); break; }
                            }
                            if (live != null) main.post(() -> { if (casting == live) casting = null; if (dialog.isShowing() && session[0] == live) dialog.dismiss(); });
                        }, "phonetv-cast").start();
                    });
                    found.addView(line, lp);
                }
                if (found.getChildCount() > 0) found.getChildAt(0).requestFocus();
            });
        }, "phonetv-cast-find").start();
    }

    /** Settings, opened on one section. */
    void showSettingsAt(int section) {
        if (kidsNow() && Profiles.anyGrownUpPin(this)) {
            askPin(getString(R.string.profile_pin_grownup), typed -> { if (Profiles.grownUpFor(this, typed) != null) openOverlay(new SettingsScreen(this, section)); else toast(getString(R.string.profile_pin_wrong)); });
            return;
        }
        openOverlay(new SettingsScreen(this, section));
    }

    // ===================================================================== add-ons

    /** One link, or many at once (one per line, or separated by spaces): handy for a list copied from another app. */
    void askAddonLinks() {
        EditText box = new EditText(this);
        box.setHint(R.string.addon_link_hint);
        box.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        box.setMinLines(2);
        keyboardOnSelect(box);
        AlertDialog d = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.set_addon_add)
                .setView(dialogForm(dialogText(getString(R.string.addon_link_help)), box))
                .setPositiveButton(R.string.addon_install, null)
                .setNegativeButton(R.string.cancel, null).create();
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            List<String> links = new ArrayList<>();
            for (String part : box.getText().toString().split("[\\s,]+")) if (part.contains(".") || part.startsWith("stremio://")) links.add(part);
            if (links.isEmpty()) { box.setError(getString(R.string.addon_link_hint)); return; }
            d.dismiss();
            installAddons(links);
        }));
        d.show();
    }

    /**
     * Installs a list of add-on links, reporting as it goes. Anything that didn't install is
     * named with the reason, so nothing fails silently.
     */
    void installAddons(List<String> links) {
        final TextView body = dialogText(getString(R.string.addon_installing, links.size()));
        final AlertDialog d = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.set_addons).setView(dialogForm(body))
                .setPositiveButton(R.string.close, null).create();
        d.show();
        new Thread(() -> {
            final List<String> added = new ArrayList<>(), failed = new ArrayList<>();
            for (int i = 0; i < links.size(); i++) {
                String link = links.get(i);
                final int n = i + 1;
                main.post(() -> body.setText(getString(R.string.addon_progress, n, links.size())));
                try { added.add(Addons.of(this).install(link).name); }
                catch (IOException | org.json.JSONException | RuntimeException e) {
                    String host = Uri.parse(link.replace("stremio://", "https://")).getHost();
                    failed.add((host == null ? link : host) + ": " + Addons.why(this, e));
                }
            }
            main.post(() -> {
                StringBuilder report = new StringBuilder();
                if (!added.isEmpty()) report.append(getString(R.string.addon_added_list, added.size(), TextUtils.join(", ", added)));
                if (!failed.isEmpty()) {
                    if (report.length() > 0) report.append("\n\n");
                    report.append(getString(R.string.addon_failed_list, failed.size(), TextUtils.join("\n", failed)));
                    report.append("\n\n").append(getString(R.string.addon_failed_note));
                }
                body.setText(report);
                if (overlay instanceof SettingsScreen) overlay.rebuild();
                refreshAddonRows();
            });
        }, "phonetv-addons").start();
    }

    void manageAddon(Addons.Addon addon, Runnable changed) {
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        // Settings first when the add-on has a settings page (or might: older lists didn't say).
        if (!Boolean.FALSE.equals(addon.configurable)) { labels.add(getString(R.string.addon_configure)); acts.add(() -> configureAddon(addon)); }
        labels.add(getString(addon.enabled ? R.string.addon_turn_off : R.string.addon_turn_on));
        acts.add(() -> { Addons.of(this).setEnabled(addon, !addon.enabled); changed.run(); refreshAddonRows(); });
        labels.add(getString(R.string.addon_move_up)); acts.add(() -> { Addons.of(this).move(addon, -1); changed.run(); });
        labels.add(getString(R.string.addon_move_down)); acts.add(() -> { Addons.of(this).move(addon, 1); changed.run(); });
        labels.add(getString(R.string.addon_remove)); acts.add(() -> { Addons.of(this).remove(addon); changed.run(); refreshAddonRows(); });
        showNotice(addon.name, addon.description.isEmpty() ? addon.base : addon.description,
                labels.toArray(new String[0]), acts.toArray(new Runnable[0]));
    }

    /**
     * An add-on's own settings page. A TV can't type well, so the page opens on a phone from a QR
     * code (or here, where there's a browser). The page hands back a new link: tapped on this device
     * it comes straight to Phone TV; from a phone it's sent with "Set up from a phone". Either way it
     * takes the old one's place in the list.
     */
    /**
     * Settings › System › About › Report a problem: a new issue on Phone TV's GitHub page with the version
     * and the kind of device already written in. A TV has no keyboard worth typing on, so the
     * page is offered as a code to scan with a phone as well. The app itself sends nothing.
     */
    void reportProblem() {
        String body = "What happened:\n\n\nWhat I expected:\n\n\n---\nPhone TV " + BuildConfig.VERSION_NAME + (BuildConfig.STORE ? " (store)" : "") + "\n"
                + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL + ", Android " + android.os.Build.VERSION.RELEASE + (tvDevice ? ", TV" : "") + "\n"
                + "Add-ons installed: " + Addons.of(this).all().size();
        final String page = "https://github.com/zGenMedia/phone-tv/issues/new?body=" + Uri.encode(body);
        final Intent browse = new Intent(Intent.ACTION_VIEW, Uri.parse(page));
        boolean browser = browse.resolveActivity(getPackageManager()) != null;
        android.graphics.Bitmap code = QrCode.of(page, ui.dp(200));
        List<View> parts = new ArrayList<>();
        parts.add(dialogText(getString(R.string.report_help)));
        if (code != null) {
            ImageView qr = new ImageView(this);
            qr.setImageBitmap(code);
            qr.setBackgroundColor(0xFFFFFFFF);
            qr.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
            LinearLayout qrRow = new LinearLayout(this);
            qrRow.setGravity(Gravity.CENTER);
            qrRow.addView(qr, new LinearLayout.LayoutParams(ui.dp(184), ui.dp(184)));
            parts.add(qrRow);
        }
        TextView address = dialogText("github.com/zGenMedia/phone-tv/issues");
        address.setTextColor(Ui.TEXT_DIM);
        parts.add(address);
        Pad.Builder b = new Pad.Builder(this, R.style.PhoneTvDialog);
        b.setTitle(R.string.set_report).setView(dialogForm(parts.toArray(new View[0]))).setNegativeButton(R.string.close, null);
        if (browser) b.setPositiveButton(R.string.addon_configure_here, (d, w) -> { if (!startSafely(browse)) toast(getString(R.string.report_no_browser)); });
        b.show();
    }

    void configureAddon(Addons.Addon addon) {
        Addons.of(this).reconfigure(addon);
        final String page = Addons.configurePage(addon);
        final Intent browse = new Intent(Intent.ACTION_VIEW, Uri.parse(page));
        boolean browser = browse.resolveActivity(getPackageManager()) != null;
        android.graphics.Bitmap code = QrCode.of(page, ui.dp(200));
        List<View> parts = new ArrayList<>();
        parts.add(dialogText(getString(R.string.addon_configure_help, addon.name)));
        if (code != null) {
            ImageView qr = new ImageView(this);
            qr.setImageBitmap(code);
            qr.setBackgroundColor(0xFFFFFFFF);
            qr.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
            LinearLayout qrRow = new LinearLayout(this);
            qrRow.setGravity(Gravity.CENTER);
            qrRow.addView(qr, new LinearLayout.LayoutParams(ui.dp(184), ui.dp(184)));
            parts.add(qrRow);
        }
        TextView address = dialogText(page);
        address.setTextColor(Ui.TEXT_DIM);
        parts.add(address);
        parts.add(dialogText(getString(R.string.addon_configure_back)));
        Pad.Builder b = new Pad.Builder(this, R.style.PhoneTvDialog);
        b.setTitle(getString(R.string.addon_configure_title, addon.name))
                .setView(dialogForm(parts.toArray(new View[0])))
                .setPositiveButton(R.string.addon_configure_send, (d, w) -> setupFromBrowser())
                .setNegativeButton(R.string.close, null);
        if (browser) b.setNeutralButton(R.string.addon_configure_here, (d, w) -> { if (!startSafely(browse)) toast(getString(R.string.plex_no_browser)); });
        b.show();
    }

    /**
     * Brings over every add-on on a Stremio account. Stremio's own link sign-in: a code to
     * enter at link.stremio.com on a phone or computer that's signed in, so Phone TV never
     * sees the Stremio password. Only the add-on list is read.
     */
    void importStremioAddons() {
        final TextView body = dialogText(getString(R.string.stremio_link_help));
        final TextView code = dialogCode("…");
        // A QR code for the phone's camera: scanning it opens Stremio's page with the code filled in.
        final ImageView qr = new Art(this);
        qr.setBackgroundColor(0xFFFFFFFF);
        qr.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
        qr.setVisibility(View.GONE);
        LinearLayout qrRow = new LinearLayout(this);
        qrRow.setGravity(Gravity.CENTER);
        qrRow.addView(qr, new LinearLayout.LayoutParams(ui.dp(168), ui.dp(168)));
        final AlertDialog d = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.set_addon_stremio).setView(dialogForm(body, qrRow, code))
                .setPositiveButton(R.string.stremio_open_link, null)
                .setNegativeButton(R.string.cancel, null).create();
        final String[] link = {null};
        final boolean[] open = {true};
        d.setOnDismissListener(x -> open[0] = false);
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (link[0] != null && !openUrl(link[0], null)) toast(getString(R.string.stremio_no_browser));
        }));
        d.show();
        // Its own thread: the wait can last minutes and must not hold up anything else the app loads.
        new Thread(() -> {
            String stage = getString(R.string.stremio_stage_code);
            try {
                StremioLink.Code c = StremioLink.create();
                link[0] = c.link;
                main.post(() -> {
                    code.setText(c.code);
                    if (c.qr != null) images.load(qr, c.qr, ui.dp(168), true, () -> qr.setVisibility(View.VISIBLE));
                });
                stage = getString(R.string.stremio_stage_wait);
                String token = null;
                long until = System.currentTimeMillis() + 10 * 60_000L;
                while (open[0] && System.currentTimeMillis() < until && token == null) {
                    Thread.sleep(2_500);
                    try { token = StremioLink.read(c.code); }
                    catch (IOException | org.json.JSONException hiccup) { /* a dropped request: ask again */ }
                }
                if (!open[0]) return;
                if (token == null) throw new IOException(getString(R.string.stremio_link_expired));
                main.post(() -> { qr.setVisibility(View.GONE); code.setText("✓"); body.setText(R.string.stremio_connected); });
                stage = getString(R.string.stremio_stage_signin);
                String session;
                try { session = StremioLink.session(token); }
                catch (IOException | org.json.JSONException refused) { session = token; } // some accounts hand back a ready session
                stage = getString(R.string.stremio_stage_list);
                final List<String> links;
                try { links = StremioLink.addonLinks(session); }
                finally { StremioLink.logout(session); }
                main.post(() -> {
                    if (links.isEmpty()) {
                        code.setVisibility(View.GONE);
                        body.setText(R.string.stremio_no_addons);
                        d.getButton(AlertDialog.BUTTON_POSITIVE).setVisibility(View.GONE);
                        d.getButton(AlertDialog.BUTTON_NEGATIVE).setText(R.string.close);
                    } else {
                        d.dismiss();
                        installAddons(links);
                    }
                });
            } catch (IOException | org.json.JSONException e) {
                // Stay on screen and say which step failed and why, so it can be reported or retried.
                final String at = stage, why = String.valueOf(e.getMessage());
                main.post(() -> {
                    if (!open[0]) return;
                    code.setVisibility(View.GONE);
                    body.setText(getString(R.string.stremio_failed, at, why));
                    d.getButton(AlertDialog.BUTTON_POSITIVE).setVisibility(View.GONE);
                    d.getButton(AlertDialog.BUTTON_NEGATIVE).setText(R.string.close);
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "phonetv-stremio").start();
    }

    /** Add-on catalogs appear as rows; changing add-ons redraws the screen once the rows are fetched again. */
    void refreshAddonRows() {
        addonRows.clear();
        loadAddonRows();
    }
}
