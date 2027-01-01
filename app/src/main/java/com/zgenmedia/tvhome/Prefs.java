package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Typed wrapper around the app's SharedPreferences.
 *
 * Key names are part of the on-device data format; renaming one silently resets
 * that setting for existing users, so treat them as frozen.
 */
final class Prefs {
    static final String PLAY_ASK = "ask", PLAY_STREMIO = "stremio", PLAY_NUVIO = "nuvio", PLAY_PLEX = "plex";
    static final float[] SIZE_SCALES = {0.70f, 0.80f, 0.94f};

    private static final String FILE = "home";
    private static final String K_SIZE = "size", K_HIDE_BARS = "hideBars", K_TV_TILES = "tvBanners",
            K_PLAY_WITH = "playWith", K_FAVORITES = "favs", K_PLEX_PROMPT = "plexPromptDismissed",
            K_PLEX_CLIENT = "plexClientId", K_PLEX_ACCOUNT = "plexAccountToken",
            K_PLEX_URI = "plexServerUri", K_PLEX_SERVER_TOKEN = "plexServerToken",
            K_PLEX_SERVER_ID = "plexServerId", K_PLEX_SERVER_NAME = "plexServerName",
            K_PLEX_PIN_ID = "plexPinId", K_PLEX_PIN_EXPIRES = "plexPinExpires",
            K_TRAKT_CLIENT = "traktClientId", K_TRAKT_LISTS = "traktLists", K_HERO_MOOD = "heroMood",
            K_HIDDEN = "hiddenApps", K_KEEPER_PAUSE = "keeperPausedUntil";

    private final SharedPreferences sp;

    Prefs(Context context) {
        sp = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        PictureSource.tmdbKey = sp.getString("tmdbKey", "");
    }

    /** The store itself, for the one thing that needs to watch it change (HouseholdSync). */
    SharedPreferences store() { return sp; }

    // --- display ---
    private int defaultSize = 1;
    /** TVs are read from across the room, so they start one size up unless the user picked a size. */
    void setDefaultSizeIndex(int i) { defaultSize = i; }
    int sizeIndex() { return Math.max(0, Math.min(SIZE_SCALES.length - 1, sp.getInt(K_SIZE, defaultSize))); }

    /** Landscape banner: details left + artwork right (default), the reverse, or full-width artwork. */
    static final int HERO_DETAILS_LEFT = 0, HERO_DETAILS_RIGHT = 1, HERO_FULL = 2;
    int heroLayout() { return sp.getInt("heroLayout", sp.getBoolean("heroDetailsRight", false) ? HERO_DETAILS_RIGHT : HERO_DETAILS_LEFT); }
    void setHeroLayout(int v) { sp.edit().putInt("heroLayout", v).apply(); }

    /** One of Ui.FOCUS_OUTLINE / FOCUS_ZOOM / FOCUS_BOTH. */
    int focusStyle() { return sp.getInt("focusStyle", Ui.FOCUS_BOTH); }
    void setFocusStyle(int v) { sp.edit().putInt("focusStyle", v).apply(); }
    void setSizeIndex(int i) { sp.edit().putInt(K_SIZE, i).apply(); }
    float scale() { return SIZE_SCALES[sizeIndex()]; }

    // --- look ---
    /** Index into Ui.PALETTES. */
    int accent() { return sp.getInt("accent", 0); }
    void setAccent(int v) { sp.edit().putInt("accent", v).apply(); }

    boolean pureBlack() { return sp.getBoolean("pureBlack", false); }
    void setPureBlack(boolean v) { sp.edit().putBoolean("pureBlack", v).apply(); }

    /** Index into Ui.FOCUS_SCALES; the strongest zoom is the long-standing default. */
    int focusZoom() { return clamp(sp.getInt("focusZoom", 2), Ui.FOCUS_SCALES.length); }
    void setFocusZoom(int v) { sp.edit().putInt("focusZoom", v).apply(); }

    /** Index into Ui.CARD_RADII. */
    int cardCorners() { return clamp(sp.getInt("cardCorners", 2), Ui.CARD_RADII.length); }
    void setCardCorners(int v) { sp.edit().putInt("cardCorners", v).apply(); }

    // --- home layout ---
    static final float[] CARD_SCALES = {0.86f, 1f, 1.18f};
    /** Favorite app tiles at their old, smaller size and not the size of the wide cards. */
    boolean smallAppTiles() { return sp.getBoolean("smallAppTiles", false); }
    /** How big the apps on the home screen are, as parts of a wide card. The old "smaller" switch was a little over half. */
    static final int[] APP_SIZES = {100, 85, 70, 60, 50, 40, 30};
    int appSize() { return clamp(sp.getInt("appSize", smallAppTiles() ? 3 : 0), APP_SIZES.length); }
    void setAppSize(int v) { sp.edit().putInt("appSize", v).apply(); }
    int cardSize() { return clamp(sp.getInt("cardSize", 1), CARD_SCALES.length); }
    void setCardSize(int v) { sp.edit().putInt("cardSize", v).apply(); }

    boolean showHero() { return sp.getBoolean("showHero", true); }
    void setShowHero(boolean v) { sp.edit().putBoolean("showHero", v).apply(); }

    boolean posterLabels() { return sp.getBoolean("posterLabels", false); }
    void setPosterLabels(boolean v) { sp.edit().putBoolean("posterLabels", v).apply(); }

    boolean wideCards() { return sp.getBoolean("wideCards", false); }
    void setWideCards(boolean v) { sp.edit().putBoolean("wideCards", v).apply(); }

    /** Seconds a poster stays focused before it widens to show its artwork; 0 turns that off. */
    static final int[] EXPAND_DELAYS = {0, 1, 2, 3, 5};
    int expandDelay() { return sp.getInt("expandDelay", 2); }
    void setExpandDelay(int seconds) { sp.edit().putInt("expandDelay", seconds).apply(); }

    /** Rows the user switched off on the home screen, by row key. */
    /** Settings › Apps & services: the services the viewer has, by the names Services keeps them under. */
    java.util.Set<String> myServices() { return new java.util.LinkedHashSet<>(sp.getStringSet("myServices", new java.util.HashSet<>())); }
    /** Whether the viewer has made any choice yet; until then the streaming apps on the device count. */
    boolean myServicesSet() { return sp.contains("myServices"); }
    void setMyServices(java.util.Set<String> names) { sp.edit().putStringSet("myServices", new java.util.HashSet<>(names)).apply(); }

    /** Rows that start switched off: the extra ones in the folding part of For you, all but History. */
    static final java.util.List<String> ROWS_OFF_AT_FIRST = java.util.Arrays.asList("trendingMovies", "trendingShows", "liveRecent", "scenes", "addonRows", "pickForMe");
    boolean rowShown(String key) { return !sp.getBoolean("rowOff_" + key, ROWS_OFF_AT_FIRST.contains(key)); }
    /** The folding part of For you ("More"), open or folded away. */
    boolean moreRowsOpen() { return sp.getBoolean("moreRowsOpen", true); }
    void setMoreRowsOpen(boolean open) { sp.edit().putBoolean("moreRowsOpen", open).apply(); }

    /** The For you rows in the user's order. Rows added in a later version join at their usual place. */
    java.util.List<String> rowOrder(String[] all) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String saved = sp.getString("rowOrder", "");
        if (saved.isEmpty()) { out.addAll(java.util.Arrays.asList(all)); return out; }
        java.util.List<String> known = java.util.Arrays.asList(all);
        for (String k : saved.split(",")) if (known.contains(k) && !out.contains(k)) out.add(k);
        for (int i = 0; i < all.length; i++) if (!out.contains(all[i])) out.add(Math.min(i, out.size()), all[i]);
        return out;
    }
    void setRowOrder(java.util.List<String> order) { sp.edit().putString("rowOrder", android.text.TextUtils.join(",", order)).apply(); }

    // Banner trailers: off, playing silently, or with sound.
    static final int TRAILER_OFF = 0, TRAILER_MUTED = 1, TRAILER_SOUND = 2;
    int heroTrailer() { return sp.getInt("heroTrailer", TRAILER_MUTED); }
    void setHeroTrailer(int v) { sp.edit().putInt("heroTrailer", v).apply(); }

    /**
     * The picture quality the user would rather watch, as a line count (2160, 1080, 720, 480),
     * or 0 for no preference. Sources of that quality are listed and auto-played first;
     * the others stay on the list underneath.
     */
    static final int[] QUALITIES = {0, 2160, 1080, 720, 480};
    int preferredQuality() { return sp.getInt("preferredQuality", 0); }
    void setPreferredQuality(int lines) { sp.edit().putInt("preferredQuality", lines).apply(); }

    // What comes up over a film while it plays (see PlayerCards). All on unless switched off.
    boolean skipButton() { return sp.getBoolean("skipButton", true); }
    void setSkipButton(boolean on) { sp.edit().putBoolean("skipButton", on).apply(); }
    boolean openingCard() { return sp.getBoolean("openingCard", true); }
    void setOpeningCard(boolean on) { sp.edit().putBoolean("openingCard", on).apply(); }
    /** How the picture is fitted to the screen (see Picture); remembered from one film to the next. */
    private static final int PICTURES_KEPT = 200;

    /**
     * The picture mode a show or film was last watched in, so a marathon stays as it was set
     * and tomorrow's widescreen film isn't stretched like tonight's old show. Fit when the
     * title has never been changed.
     *
     * @param title the catalog id, or any other key that is the same for every episode of a show
     */
    int pictureMode(String title) {
        for (String line : sp.getString("pictureByTitle", "").split("\n")) {
            int at = line.lastIndexOf('=');
            if (at > 0 && line.substring(0, at).equals(title)) {
                try { return Integer.parseInt(line.substring(at + 1)); } catch (NumberFormatException damaged) { return Picture.FIT; }
            }
        }
        return Picture.FIT;
    }

    /** Remembers it, newest last; the titles changed longest ago drop off the far end. */
    void setPictureMode(String title, int mode) {
        List<String> lines = new ArrayList<>();
        for (String line : sp.getString("pictureByTitle", "").split("\n")) {
            int at = line.lastIndexOf('=');
            if (at > 0 && !line.substring(0, at).equals(title)) lines.add(line);
        }
        if (mode != Picture.FIT) lines.add(title.replace('\n', ' ') + "=" + mode);
        while (lines.size() > PICTURES_KEPT) lines.remove(0);
        sp.edit().putString("pictureByTitle", android.text.TextUtils.join("\n", lines)).apply();
    }
    /** A panel of what the player is doing, for finding out why something didn't happen. Off unless asked for. */
    boolean playbackDetails() { return sp.getBoolean("playbackDetails", false); }
    void setPlaybackDetails(boolean on) { sp.edit().putBoolean("playbackDetails", on).apply(); }
    boolean endCard() { return sp.getBoolean("endCard", true); }
    void setEndCard(boolean on) { sp.edit().putBoolean("endCard", on).apply(); }

    // ---- The viewer's TV guide (see Epg)

    /** The XMLTV address; empty until one is given. */
    String epgUrl() { return sp.getString("epgUrl", ""); }
    void setEpgUrl(String url) { sp.edit().putString("epgUrl", url).apply(); }

    /** Which channels are looked through for films: Epg.GROUP_US_MAJOR, GROUP_ALL, or a country ending. */
    String epgGroup() { return sp.getString("epgGroup", Epg.GROUP_US_MAJOR); }
    void setEpgGroup(String group) { sp.edit().putString("epgGroup", group).apply(); }

    /** Up to five channel ids for the home row, in the order they were picked. */
    List<String> epgFavourites() {
        List<String> out = new ArrayList<>();
        for (String id : sp.getString("epgFavourites", "").split("\n")) if (!id.isEmpty()) out.add(id);
        return out;
    }
    void setEpgFavourites(List<String> ids) { sp.edit().putString("epgFavourites", android.text.TextUtils.join("\n", ids)).apply(); }

    /** The once-only note that Channels now follows the viewer's guide, and how far that goes. */
    boolean guideNoticeSeen() { return sp.getBoolean("guideNoticeSeen", false); }
    void setGuideNoticeSeen() { sp.edit().putBoolean("guideNoticeSeen", true).apply(); }

    /** Moving along the top menu opens each tab as it is reached, without pressing OK. */
    boolean tabsFollowFocus() { return sp.getBoolean("tabsFollowFocus", true); }
    void setTabsFollowFocus(boolean on) { sp.edit().putBoolean("tabsFollowFocus", on).apply(); }

    /** The focus outline glides from card to card instead of blinking off one and on the next. */
    /** Title pages show their picture whole, shading only the corner the words are in. Off: the older look, the picture fading into the page. */
    boolean wideMargins() { return sp.getBoolean("wideMargins", false); }
    void setWideMargins(boolean on) { sp.edit().putBoolean("wideMargins", on).apply(); }

    boolean clearTitleArt() { return sp.getBoolean("clearTitleArt", true); }
    void setClearTitleArt(boolean on) { sp.edit().putBoolean("clearTitleArt", on).apply(); }

    boolean floatingOutline() { return sp.getBoolean("floatingOutline", true); }
    void setFloatingOutline(boolean on) { sp.edit().putBoolean("floatingOutline", on).apply(); }

    /** The add-on whose sources are tried first, by name; empty leaves it to Phone TV. */
    String firstAddon() { return sp.getString("firstAddon", ""); }
    void setFirstAddon(String name) { sp.edit().putString("firstAddon", name).apply(); }

    /** A title that's on one of the viewer's streaming apps is offered there first. */
    boolean servicesFirst() { return sp.getBoolean("servicesFirst", true); }
    void setServicesFirst(boolean on) { sp.edit().putBoolean("servicesFirst", on).apply(); }

    /** Megabytes of posters and actor photos kept on the device (see ImageLoader). */
    // ---------------------------------------------------------------- MDBList

    String mdbKey() { return sp.getString("mdbKey", ""); }
    void setMdbKey(String k) { sp.edit().putString("mdbKey", k == null ? "" : k.trim()).apply(); }
    boolean mdbShows(String source) { return sp.getBoolean("mdbShow_" + source, !"mal".equals(source)); }
    void setMdbShows(String source, boolean on) { sp.edit().putBoolean("mdbShow_" + source, on).apply(); }
    /** The sources in the viewer's order; sources a later version adds join at the end. */
    java.util.List<String> mdbOrder() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String s : sp.getString("mdbOrder", "").split(",")) for (String k : MdbList.SOURCES) if (k.equals(s) && !out.contains(s)) out.add(s);
        for (String k : MdbList.SOURCES) if (!out.contains(k)) out.add(k);
        return out;
    }
    void setMdbOrder(java.util.List<String> order) { sp.edit().putString("mdbOrder", android.text.TextUtils.join(",", order)).apply(); }
    boolean mdbOnBanner() { return sp.getBoolean("mdbOnBanner", true); }
    void setMdbOnBanner(boolean on) { sp.edit().putBoolean("mdbOnBanner", on).apply(); }

    // ---------------------------------------------------------------- TMDB, piece by piece

    /** What TMDB (with the viewer's key) adds; each can be turned off. */
    static final String TMDB_RATING = "rating", TMDB_MORE = "more", TMDB_WHERE = "where", TMDB_ART = "art", TMDB_INFO = "info",
            TMDB_TRAILERS = "trailers", TMDB_COLLECTIONS = "collections";
    boolean tmdbUses(String part) { return sp.getBoolean("tmdbUse_" + part, !TMDB_ART.equals(part) && !TMDB_INFO.equals(part)); }
    void setTmdbUses(String part, boolean on) { sp.edit().putBoolean("tmdbUse_" + part, on).apply(); }
    /** The language TMDB answers in ("" = the device's). */
    String tmdbLanguage() { return sp.getString("tmdbLanguage", ""); }
    void setTmdbLanguage(String tag) { sp.edit().putString("tmdbLanguage", tag).apply(); }
    String tmdbLanguageTag() {
        String l = tmdbLanguage();
        if (!l.isEmpty()) return l;
        java.util.Locale d = java.util.Locale.getDefault();
        return d.getCountry().isEmpty() ? d.getLanguage() : d.getLanguage() + "-" + d.getCountry();
    }

    /** Pictures decoded in full colour (twice the memory) rather than the lighter format. */
    boolean fullColourPictures() { return sp.getBoolean("fullColourPictures", false); }
    void setFullColourPictures(boolean on) { sp.edit().putBoolean("fullColourPictures", on).apply(); }
    /** What Check this device does: only report, or also apply what it suggests (DeviceCheck.REPORT / ADJUST). */
    int deviceCheckMode() { return sp.getInt("deviceCheckMode", 0); }
    void setDeviceCheckMode(int m) { sp.edit().putInt("deviceCheckMode", m).apply(); }

    int pictureStorageMb() { return sp.getInt("pictureStorageMb", 250); }
    void setPictureStorageMb(int megabytes) { sp.edit().putInt("pictureStorageMb", megabytes).apply(); }

    // Loading a film over several connections at once (see ParallelSource).
    static final int FAST_AUTO = 0, FAST_ALWAYS = 1, FAST_OFF = 2;
    static final int[] CONNECTIONS = {2, 4, 6, 8};
    /** Automatic: only when a stream keeps stopping to load. */
    // ---- the viewer's download service, and torrents

    /** Serving the web version to other screens in the house: off until switched on, and the key it asks for. */
    boolean homeServer() { return sp.getBoolean("homeServer", false); }
    void setHomeServer(boolean on) { sp.edit().putBoolean("homeServer", on).apply(); }
    synchronized String homeKey() {
        String k = sp.getString("homeKey", "");
        if (k.length() < 16) { k = new java.math.BigInteger(100, new java.security.SecureRandom()).toString(36); while (k.length() < 16) k += "0"; sp.edit().putString("homeKey", k).apply(); }
        return k;
    }
    void newHomeKey() { sp.edit().remove("homeKey").apply(); }

    /** The viewer's own Jellyfin or Emby server: "url", "token", "user" and "name". */
    String mediaServer(String what) { return sp.getString("media_" + what, ""); }
    void setMediaServer(String url, String token, String user, String name) {
        sp.edit().putString("media_url", url).putString("media_token", token).putString("media_user", user).putString("media_name", name).apply();
    }

    /** Torrents and the services that fetch them are in the website edition only; the stores ask for an app without them. */
    static final boolean TORRENTS = !BuildConfig.STORE;
    String debridKey(String service) { return !TORRENTS ? "" : sp.getString("debrid." + service, ""); }
    void setDebridKey(String service, String key) { sp.edit().putString("debrid." + service, key == null ? "" : key.trim()).apply(); }
    String debridAccount(String service) { return sp.getString("debrid." + service + ".who", ""); }
    void setDebridAccount(String service, String who) { sp.edit().putString("debrid." + service + ".who", who).apply(); }

    /** Real-Debrid's code sign-in: client, secret, refresh token, and when the present key runs out. */
    String[] debridRenewal() {
        return new String[]{sp.getString("debrid.rd.client", ""), sp.getString("debrid.rd.secret", ""),
                sp.getString("debrid.rd.refresh", ""), String.valueOf(sp.getLong("debrid.rd.until", 0))};
    }
    void setDebridRenewal(String client, String secret, String refresh, long until) {
        sp.edit().putString("debrid.rd.client", client).putString("debrid.rd.secret", secret)
                .putString("debrid.rd.refresh", refresh).putLong("debrid.rd.until", until).apply();
    }
    void signOutOfDebrid(String service) {
        SharedPreferences.Editor e = sp.edit().remove("debrid." + service).remove("debrid." + service + ".who");
        if (Debrid.REAL_DEBRID.equals(service)) e.remove("debrid.rd.client").remove("debrid.rd.secret").remove("debrid.rd.refresh").remove("debrid.rd.until");
        e.apply();
    }

    /** The service asked first when more than one is signed in; "" for the order they come in. */
    String debridFirst() { return sp.getString("debridFirst", ""); }
    void setDebridFirst(String service) { sp.edit().putString("debridFirst", service).apply(); }

    /**
     * Whether a torrent may be played straight from this device, joining its swarm. Off on a
     * new install. A setup that already had add-ons when this choice arrived keeps what it had.
     */
    boolean torrentsHere() {
        if (!TORRENTS) return false;
        if (!sp.contains("torrentsHere")) sp.edit().putBoolean("torrentsHere", sp.getBoolean("hadAddonsBeforeTorrentChoice", false)).apply();
        return sp.getBoolean("torrentsHere", false);
    }
    void setTorrentsHere(boolean on) { sp.edit().putBoolean("torrentsHere", on).apply(); }
    /** Called once at start, before anything asks: records whether this is a setup from before the choice existed. */
    void noteExistingSetup(boolean hasAddons) {
        if (!sp.contains("torrentsHere") && !sp.contains("hadAddonsBeforeTorrentChoice")) {
            sp.edit().putBoolean("hadAddonsBeforeTorrentChoice", hasAddons).apply();
        }
    }

    /** Give pieces back to other people while a torrent plays. Off: as little as the protocol allows. */
    boolean torrentSharing() { return sp.getBoolean("torrentSharing", false); }
    void setTorrentSharing(boolean on) { sp.edit().putBoolean("torrentSharing", on).apply(); }

    /** A line of drawing figures in the corner, for finding out what is slow on a device. */
    boolean speedReadout() { return sp.getBoolean("speedReadout", false); }
    void setSpeedReadout(boolean on) { sp.edit().putBoolean("speedReadout", on).apply(); }

    /** Run the screen at the film's frame rate, where the screen can. Off until asked for: a TV blanks for a moment as it switches. */
    boolean matchFrameRate() { return sp.getBoolean("matchFrameRate", false); }
    void setMatchFrameRate(boolean on) { sp.edit().putBoolean("matchFrameRate", on).apply(); }

    /** Hand sound and picture to the TV's own pipeline. Smoother on some sets, broken on others, so off until asked for. */
    boolean tunneling() { return sp.getBoolean("tunneling", false); }
    /** Hand a file the usual player can't read to the second engine, when it's installed. */
    boolean secondEngine() { return sp.getBoolean("secondEngine", true); }
    void setSecondEngine(boolean on) { sp.edit().putBoolean("secondEngine", on).apply(); }
    void setTunneling(boolean on) { sp.edit().putBoolean("tunneling", on).apply(); }

    int fastBuffering() { return sp.getInt("fastBuffering", FAST_AUTO); }
    void setFastBuffering(int mode) { sp.edit().putInt("fastBuffering", mode).apply(); }
    int bufferConnections() { return sp.getInt("bufferConnections", 4); }
    void setBufferConnections(int count) { sp.edit().putInt("bufferConnections", count).apply(); }

    // Which way up the screen is held: follow the device, or stay put.
    static final int TURN_AUTO = 0, TURN_LANDSCAPE = 1, TURN_PORTRAIT = 2;
    /** @param fixedByNature true on TVs and PC emulators, which start out held to landscape */
    int orientation(boolean fixedByNature) { return sp.getInt("orientation", fixedByNature ? TURN_LANDSCAPE : TURN_AUTO); }
    void setOrientation(int v) { sp.edit().putInt("orientation", v).apply(); }
    /** The saved choice alone, for the player, which can't tell what kind of device this is. -1 when never chosen. */
    int orientationChosen() { return sp.getInt("orientation", -1); }

    /** OK on a channel: start the title from its beginning (the default), or join where the channel has got to. */
    boolean channelsJoinLive() { return sp.getBoolean("channelsJoinLive", false); }
    void setChannelsJoinLive(boolean live) { sp.edit().putBoolean("channelsJoinLive", live).apply(); }

    /** Whether the one-time look for a shared link left by the download page has happened. */
    boolean sharedLinkChecked() { return sp.getBoolean("sharedLinkChecked", false); }
    void setSharedLinkChecked() { sp.edit().putBoolean("sharedLinkChecked", true).apply(); }

    /** Where a Plex title plays: the Plex app (as before) or Phone TV's own player. */
    boolean plexPlaysHere() { return sp.getBoolean("plexHere", false); }
    void setPlexPlaysHere(boolean here) { sp.edit().putBoolean("plexHere", here).apply(); }
    void setRowShown(String key, boolean shown) { sp.edit().putBoolean("rowOff_" + key, !shown).apply(); }

    // --- the phone's own screen ---
    /** What the phone shows while a TV is attached: the same picture, a cooling loop, or nothing. */
    static final int CASE_MIRROR = 0, CASE_LOOP = 1, CASE_OFF = 2;
    int caseMode() { return clamp(sp.getInt("caseMode", CASE_MIRROR), 3); }
    void setCaseMode(int v) { sp.edit().putInt("caseMode", v).apply(); }

    /** Minutes the home screen may sit idle before the screen saver; 0 turns it off. */
    static final int[] SAVER_MINUTES = {0, 2, 5, 10};
    int saverMinutes() { return sp.getInt("saverMinutes", 0); }
    void setSaverMinutes(int v) { sp.edit().putInt("saverMinutes", v).apply(); }

    private static int clamp(int v, int length) { return Math.max(0, Math.min(length - 1, v)); }

    boolean hideSystemBars() { return sp.getBoolean(K_HIDE_BARS, true); }
    void setHideSystemBars(boolean v) { sp.edit().putBoolean(K_HIDE_BARS, v).apply(); }

    boolean tvStyleTiles() { return sp.getBoolean(K_TV_TILES, true); }
    void setTvStyleTiles(boolean v) { sp.edit().putBoolean(K_TV_TILES, v).apply(); }

    String playWith() { return sp.getString(K_PLAY_WITH, PLAY_ASK); }
    void setPlayWith(String v) { sp.edit().putString(K_PLAY_WITH, v).apply(); }

    // --- favorites (ordered package names) ---
    boolean hasFavorites() { return sp.contains(K_FAVORITES); }
    List<String> favorites() {
        String raw = sp.getString(K_FAVORITES, "");
        List<String> out = new ArrayList<>();
        for (String p : raw.split(",")) if (!p.isEmpty()) out.add(p);
        return out;
    }
    void setFavorites(List<String> packages) { sp.edit().putString(K_FAVORITES, TextUtils.join(",", packages)).apply(); }

    // --- hidden apps (kept out of the Apps tab; a de-bloat tool) ---
    List<String> hiddenApps() {
        List<String> out = new ArrayList<>();
        for (String p : sp.getString(K_HIDDEN, "").split(",")) if (!p.isEmpty()) out.add(p);
        return out;
    }
    void setHiddenApps(List<String> packages) { sp.edit().putString(K_HIDDEN, TextUtils.join(",", packages)).apply(); }

    // --- HomeKeeperService: lets the user reach the stock TV launcher for a minute ---
    long keeperPausedUntil() { return sp.getLong(K_KEEPER_PAUSE, 0); }
    void pauseKeeper(long untilMs) { sp.edit().putLong(K_KEEPER_PAUSE, untilMs).apply(); }

    // --- Plex ---
    /** Stable per-install id; Plex uses it to list this device under "Authorized Devices". */
    String plexClientId() {
        String id = sp.getString(K_PLEX_CLIENT, null);
        if (id == null) { id = "phonetv-" + UUID.randomUUID(); sp.edit().putString(K_PLEX_CLIENT, id).apply(); }
        return id;
    }
    String plexAccountToken() { return sp.getString(K_PLEX_ACCOUNT, null); }
    String plexServerUri() { return sp.getString(K_PLEX_URI, null); }
    String plexServerToken() { return sp.getString(K_PLEX_SERVER_TOKEN, null); }
    String plexServerId() { return sp.getString(K_PLEX_SERVER_ID, null); }
    String plexServerName() { return sp.getString(K_PLEX_SERVER_NAME, ""); }

    /** Saved as soon as the PIN is approved, so the link survives even if no server answers yet. */
    void savePlexAccount(String accountToken) {
        sp.edit().putString(K_PLEX_ACCOUNT, accountToken).putString("plexOwnerToken", accountToken).remove("plexProfileName").apply();
    }

    /** Token of whoever linked the device; used to list and switch Plex Home profiles. */
    String plexOwnerToken() { return sp.getString("plexOwnerToken", plexAccountToken()); }
    String plexProfileName() { return sp.getString("plexProfileName", ""); }

    /** Switches the active Plex Home profile. The server is looked up again with the new token. */
    void setPlexProfile(String profileToken, String name) {
        sp.edit().putString(K_PLEX_ACCOUNT, profileToken).putString("plexProfileName", name)
                .remove(K_PLEX_URI).remove(K_PLEX_SERVER_TOKEN).apply();
    }

    // A PIN the user may still be entering at plex.tv/link. Persisted so linking
    // completes even if Android kills the activity while they're in the browser.
    long plexPendingPin() { return sp.getLong(K_PLEX_PIN_EXPIRES, 0) > System.currentTimeMillis() ? sp.getLong(K_PLEX_PIN_ID, 0) : 0; }
    String plexPendingCode() { return plexPendingPin() != 0 ? sp.getString("plexPinCode", "") : ""; }
    void setPlexPendingPin(long id, String code, long expiresAt) {
        sp.edit().putLong(K_PLEX_PIN_ID, id).putString("plexPinCode", code).putLong(K_PLEX_PIN_EXPIRES, expiresAt).apply();
    }
    void clearPlexPendingPin() { sp.edit().remove(K_PLEX_PIN_ID).remove("plexPinCode").remove(K_PLEX_PIN_EXPIRES).apply(); }

    void savePlex(String accountToken, String uri, String serverToken, String serverId, String serverName) {
        sp.edit().putString(K_PLEX_ACCOUNT, accountToken).putString(K_PLEX_URI, uri)
                .putString(K_PLEX_SERVER_TOKEN, serverToken).putString(K_PLEX_SERVER_ID, serverId)
                .putString(K_PLEX_SERVER_NAME, serverName).apply();
    }
    void clearPlex() {
        sp.edit().remove(K_PLEX_ACCOUNT).remove(K_PLEX_URI).remove(K_PLEX_SERVER_TOKEN)
                .remove(K_PLEX_SERVER_ID).remove(K_PLEX_SERVER_NAME).remove("plexOwnerToken").remove("plexProfileName").apply();
    }
    // --- Hero mood: a few typed words, e.g. "asian romance"; empty = trending ---
    String heroMood() { return sp.getString(K_HERO_MOOD, "").trim(); }
    void setHeroMood(String words) { sp.edit().putString(K_HERO_MOOD, words.trim()).apply(); }

    // --- Trakt (advanced, opt-in) ---
    String traktClientId() { return sp.getString(K_TRAKT_CLIENT, "").trim(); }
    String traktLists() { return sp.getString(K_TRAKT_LISTS, ""); }

    // Trakt sign-in. Kept with the other tokens, which are excluded from backups and device transfer.
    String traktAccess() { return sp.getString("traktAccess", ""); }
    String traktRefresh() { return sp.getString("traktRefresh", ""); }
    long traktExpires() { return sp.getLong("traktExpires", 0); }
    String traktAccount() { return sp.getString("traktAccount", ""); }
    void saveTraktSignIn(String access, String refresh, long expiresAtMs) {
        sp.edit().putString("traktAccess", access).putString("traktRefresh", refresh).putLong("traktExpires", expiresAtMs).apply();
    }
    void setTraktAccount(String name) { sp.edit().putString("traktAccount", name).apply(); }
    void clearTraktSignIn() {
        sp.edit().remove("traktAccess").remove("traktRefresh").remove("traktExpires").remove("traktAccount").apply();
    }

    /** Trakt username whose public watch history is shown in the Library; empty when unused. */
    // Built-in player
    static final String PLAY_HERE = "here";
    /** The intro shown while the home page loads on a fresh start. On unless switched off. */
    boolean introScreen() { return sp.getBoolean("introScreen", true); }
    void setIntroScreen(boolean v) { sp.edit().putBoolean("introScreen", v).apply(); }

    /** The viewer set up the Home button service from the TV itself and wants it kept on. */
    boolean keeperWanted() { return sp.getBoolean("keeperWanted", false); }
    void setKeeperWanted(boolean v) { sp.edit().putBoolean("keeperWanted", v).apply(); }

    /** How the Live TV tab is laid out: one guide with every group down its side, or the older cards. */
    static final int LIVE_GUIDE = 0, LIVE_CARDS = 1;
    /** What is watched on Live TV goes into the watched history once it has been on long enough. */
    boolean liveHistory() { return liveKeep() != KEEP_NO; }
    /** Whether a programme that has been watched long enough goes in: yes, after asking, or never. */
    static final int KEEP_YES = 0, KEEP_ASK = 1, KEEP_NO = 2;
    int liveKeep() {
        // Before there was a choice of three it was on or off; whoever chose then keeps what they chose.
        int before = sp.contains("liveHistory") ? sp.getBoolean("liveHistory", true) ? KEEP_YES : KEEP_NO : KEEP_ASK;
        return clamp(sp.getInt("liveKeep", before), 3);
    }
    void setLiveHistory(boolean v) { setLiveKeep(v ? KEEP_YES : KEEP_NO); }
    void setLiveKeep(int v) { sp.edit().putInt("liveKeep", v).putBoolean("liveHistory", v != KEEP_NO).apply(); }
    /** Films and episodes watched to the end go to the Trakt history of someone signed in. */
    boolean traktSendWatched() { return sp.getBoolean("traktSendWatched", true); }
    void setTraktSendWatched(boolean v) { sp.edit().putBoolean("traktSendWatched", v).apply(); }
    /** A short word on screen when a programme is added, or can't be. */
    boolean liveNotices() { return sp.getBoolean("liveNotices", true); }
    void setLiveNotices(boolean v) { sp.edit().putBoolean("liveNotices", v).apply(); }
    /** And on to Trakt, for someone signed in there. */
    boolean liveToTrakt() { return sp.getBoolean("liveToTrakt", true); }
    void setLiveToTrakt(boolean v) { sp.edit().putBoolean("liveToTrakt", v).apply(); }
    /** The marks a viewer can pick from, in minutes. */
    static final int[] LIVE_MARKS = {5, 10, 15, 20, 30};
    /** Minutes of a programme that make it count as watched. */
    int liveWatchedAfter() {
        int v = sp.getInt("liveWatchedAfter", 10);
        for (int m : LIVE_MARKS) if (m == v) return v;
        return 10;
    }
    void setLiveWatchedAfter(int minutes) { sp.edit().putInt("liveWatchedAfter", minutes).apply(); }

    int liveLayout() { return sp.getInt("liveLayout", LIVE_GUIDE) == LIVE_CARDS ? LIVE_CARDS : LIVE_GUIDE; }
    void setLiveLayout(int v) { sp.edit().putInt("liveLayout", v).apply(); }

    /** The folder picked for Videos on this device, as Android names it. Empty until one is picked. */
    String localFolder() { return sp.getString("localFolder", ""); }
    void setLocalFolder(String v) { sp.edit().putString("localFolder", v == null ? "" : v).apply(); }

    /** The viewer's own AI service for translating subtitles: its key, address and model. Empty key = off. */
    String aiKey() { return sp.getString("ai.key", ""); }
    void setAiKey(String v) { sp.edit().putString("ai.key", v == null ? "" : v.trim()).apply(); }
    String aiBase() { return sp.getString("ai.base", ""); }
    void setAiBase(String v) { sp.edit().putString("ai.base", v == null ? "" : v.trim()).apply(); }
    String aiModel() { return sp.getString("ai.model", ""); }
    void setAiModel(String v) { sp.edit().putString("ai.model", v == null ? "" : v.trim()).apply(); }

    String subtitleLanguage() { return sp.getString("subLang", java.util.Locale.getDefault().getLanguage()); }
    void setSubtitleLanguage(String code) { sp.edit().putString("subLang", code).apply(); }
    String audioLanguage() { return sp.getString("audioLang", java.util.Locale.getDefault().getLanguage()); }
    void setAudioLanguage(String code) { sp.edit().putString("audioLang", code).apply(); }
    static final int[] SUBTITLE_SIZES = {18, 22, 28};
    int subtitleSizeIndex() { return sp.getInt("subSize", 1); }
    void setSubtitleSizeIndex(int i) { sp.edit().putInt("subSize", i).apply(); }
    float subtitleSize() { return SUBTITLE_SIZES[Math.max(0, Math.min(2, subtitleSizeIndex()))]; }
    // ---------------------------------------------------------------- more player choices

    /** A second language for each, used when a film has nothing in the first ("" = none). */
    String subtitleLanguage2() { return sp.getString("subLang2", ""); }
    void setSubtitleLanguage2(String code) { sp.edit().putString("subLang2", code).apply(); }
    String audioLanguage2() { return sp.getString("audioLang2", ""); }
    void setAudioLanguage2(String code) { sp.edit().putString("audioLang2", code).apply(); }

    /** Subtitle look: colour, backing, edge, weight, height above the bottom, and hearing-aid notes. */
    static final int[] SUB_COLOURS = {0xFFFFFFFF, 0xFFFFEB3B, 0xFF80DEEA, 0xFFA5D6A7, 0xFFFFCC80};
    int subColour() { return sp.getInt("subColour", 0); }
    void setSubColour(int i) { sp.edit().putInt("subColour", i).apply(); }
    static final int SUB_BACK_NONE = 0, SUB_BACK_SOFT = 1, SUB_BACK_SOLID = 2;
    int subBacking() { return sp.getInt("subBacking", SUB_BACK_NONE); }
    void setSubBacking(int i) { sp.edit().putInt("subBacking", i).apply(); }
    static final int SUB_EDGE_SHADOW = 0, SUB_EDGE_OUTLINE = 1, SUB_EDGE_NONE = 2;
    int subEdge() { return sp.getInt("subEdge", SUB_EDGE_SHADOW); }
    void setSubEdge(int i) { sp.edit().putInt("subEdge", i).apply(); }
    boolean subBold() { return sp.getBoolean("subBold", false); }
    void setSubBold(boolean on) { sp.edit().putBoolean("subBold", on).apply(); }
    static final int[] SUB_HEIGHTS_DP = {12, 36, 72, 120};
    int subHeight() { return sp.getInt("subHeight", 1); }
    void setSubHeight(int i) { sp.edit().putInt("subHeight", i).apply(); }
    /** Leave out [door slams], (laughs), ♪ and "NAME:" notes meant for the hard of hearing. */
    boolean subStripNotes() { return sp.getBoolean("subStripNotes", false); }
    void setSubStripNotes(boolean on) { sp.edit().putBoolean("subStripNotes", on).apply(); }

    /** Sound: louder (dB of boost), evened out for night, quiet parts skipped. */
    static final int[] BOOSTS_DB = {0, 3, 6, 9, 12};
    /** Bass, voices and treble, in decibels up or down: "low", "mid" and "high". */
    static final int[] TONES_DB = {-9, -6, -3, 0, 3, 6, 9};
    int tone(String which) { return sp.getInt("tone_" + which, 0); }
    void setTone(String which, int db) { sp.edit().putInt("tone_" + which, db).apply(); }
    boolean toned() { return tone("low") != 0 || tone("mid") != 0 || tone("high") != 0; }
    /** How much a frequency is turned up or down: bass below 250 Hz, voices up to 4 kHz, treble above. */
    int toneAt(float hz) { return tone(hz < 250 ? "low" : hz <= 4_000 ? "mid" : "high"); }

    /** Teams the viewer follows, as typed; the Sports page lists theirs first. */
    java.util.List<String> teams() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String t : sp.getString("teams", "").split(",")) if (!t.trim().isEmpty()) out.add(t.trim());
        return out;
    }
    void setTeams(String typed) { sp.edit().putString("teams", typed.trim()).apply(); }
    /** Little pictures while skipping through a film. */
    boolean skipPictures() { return sp.getBoolean("skipPictures", false); }
    void setSkipPictures(boolean on) { sp.edit().putBoolean("skipPictures", on).apply(); }

    String weatherPlace() { return sp.getString("weatherPlace", ""); }
    String weatherAt() { return sp.getString("weatherAt", ""); }
    void setWeather(String name, String at) { sp.edit().putString("weatherPlace", name).putString("weatherAt", at).apply(); }
    boolean weatherFahrenheit() { return sp.getBoolean("weatherF", "US".equals(java.util.Locale.getDefault().getCountry())); }
    void setWeatherFahrenheit(boolean on) { sp.edit().putBoolean("weatherF", on).apply(); }

    /** A name of the viewer's own for an app, or empty. */
    String appName(String pkg) { return sp.getString("appName_" + pkg, ""); }
    void setAppName(String pkg, String name) { if (name.trim().isEmpty()) sp.edit().remove("appName_" + pkg).apply(); else sp.edit().putString("appName_" + pkg, name.trim()).apply(); }
    android.content.SharedPreferences raw() { return sp; }

    int soundBoost() { return sp.getInt("soundBoost", 0); }
    void setSoundBoost(int i) { sp.edit().putInt("soundBoost", i).apply(); }
    boolean nightMode() { return sp.getBoolean("nightMode", false); }
    void setNightMode(boolean on) { sp.edit().putBoolean("nightMode", on).apply(); }
    boolean skipSilence() { return sp.getBoolean("skipSilence", false); }
    void setSkipSilence(boolean on) { sp.edit().putBoolean("skipSilence", on).apply(); }
    /** Choose stereo tracks over surround when a film has both (for headphones and TV speakers). */
    boolean preferStereo() { return sp.getBoolean("preferStereo", false); }
    void setPreferStereo(boolean on) { sp.edit().putBoolean("preferStereo", on).apply(); }

    /** On screen: a clock with the controls, and the title and summary over a paused film. */
    boolean playerClock() { return sp.getBoolean("playerClock", true); }
    void setPlayerClock(boolean on) { sp.edit().putBoolean("playerClock", on).apply(); }
    boolean pauseDetails() { return sp.getBoolean("pauseDetails", true); }
    void setPauseDetails(boolean on) { sp.edit().putBoolean("pauseDetails", on).apply(); }

    /** When the next-episode card shows: 0 at the credits (or near the end), else this many seconds before the end. */
    static final int[] END_CARD_SECONDS = {0, 30, 60, 120, 180};
    int endCardSeconds() { return sp.getInt("endCardSeconds", 0); }
    void setEndCardSeconds(int s) { sp.edit().putInt("endCardSeconds", s).apply(); }
    /** "Still watching?" after this many episodes in a row that started by themselves (0 = never). */
    static final int[] STILL_WATCHING = {0, 2, 3, 4, 5};
    int stillWatchingAfter() { return sp.getInt("stillWatching", 3); }
    void setStillWatchingAfter(int n) { sp.edit().putInt("stillWatching", n).apply(); }

    /** How much of a film is loaded ahead: 0 standard, 1 more, 2 most (for slow or uneven internet). */
    int bufferSize() { return sp.getInt("bufferSize", 0); }
    void setBufferSize(int i) { sp.edit().putInt("bufferSize", i).apply(); }

    /** Source filters: low-quality copies (cam, telesync, screener), HDR, Dolby Vision and 4K can be hidden; lists trimmed. */
    boolean hideCam() { return sp.getBoolean("hideCam", false); }
    void setHideCam(boolean on) { sp.edit().putBoolean("hideCam", on).apply(); }
    boolean hideHdr() { return sp.getBoolean("hideHdr", false); }
    void setHideHdr(boolean on) { sp.edit().putBoolean("hideHdr", on).apply(); }
    boolean hideDv() { return sp.getBoolean("hideDv", false); }
    void setHideDv(boolean on) { sp.edit().putBoolean("hideDv", on).apply(); }
    boolean hide4k() { return sp.getBoolean("hide4k", false); }
    void setHide4k(boolean on) { sp.edit().putBoolean("hide4k", on).apply(); }
    static final int[] MAX_SOURCES = {0, 10, 20, 50};
    int maxSources() { return sp.getInt("maxSources", 0); }
    void setMaxSources(int n) { sp.edit().putInt("maxSources", n).apply(); }
    /** How long auto-play waits for a direct link before starting a torrent. */
    static final long[] AUTOPLAY_WAITS_MS = {2_500, 5_000, 10_000, 20_000};
    int autoPlayWait() { return Math.max(0, Math.min(AUTOPLAY_WAITS_MS.length - 1, sp.getInt("autoPlayWait", 0))); }
    void setAutoPlayWait(int i) { sp.edit().putInt("autoPlayWait", i).apply(); }

    /** Play the same source as last time for a title, when it is still offered, for this many hours (0: off). */
    static final int[] REUSE_HOURS = {0, 1, 6, 24, 168};
    int reuseHours() { return sp.getInt("reuseHours", 0); }
    void setReuseHours(int h) { sp.edit().putInt("reuseHours", h).apply(); }

    String lastSource(String titleId) {
        int hours = reuseHours();
        if (hours <= 0 || titleId == null) return null;
        try {
            org.json.JSONObject o = new org.json.JSONObject(sp.getString("lastSources", "{}")).optJSONObject(titleId);
            if (o == null || System.currentTimeMillis() - o.optLong("at") > hours * 3_600_000L) return null;
            return o.optString("key", null);
        } catch (org.json.JSONException e) { return null; }
    }

    void keepLastSource(String titleId, String key) {
        if (titleId == null) return;
        try {
            org.json.JSONObject all = new org.json.JSONObject(sp.getString("lastSources", "{}"));
            all.put(titleId, new org.json.JSONObject().put("key", key).put("at", System.currentTimeMillis()));
            // Only the most recent couple of hundred are kept.
            if (all.length() > 200) {
                String oldest = null; long at = Long.MAX_VALUE;
                for (java.util.Iterator<String> it = all.keys(); it.hasNext(); ) {
                    String k = it.next(); long t = all.optJSONObject(k) == null ? 0 : all.optJSONObject(k).optLong("at");
                    if (t < at) { at = t; oldest = k; }
                }
                if (oldest != null) all.remove(oldest);
            }
            sp.edit().putString("lastSources", all.toString()).apply();
        } catch (org.json.JSONException ignored) { }
    }

    /** Sound delay for each kind of speaker (Bluetooth, HDMI, the device's own), in milliseconds. */
    static final int[] SOUND_DELAYS_MS = {-200, -100, -50, 0, 50, 100, 150, 200, 250, 300, 400, 500};
    int soundDelay(String route) { return sp.getInt("soundDelay_" + route, 0); }
    void setSoundDelay(String route, int ms) { sp.edit().putInt("soundDelay_" + route, ms).apply(); }

    /** Subtitle typeface: 0 standard, 1 serif, 2 fixed width, 3 narrow, 4 casual. */
    int subFont() { return sp.getInt("subFont", 0); }
    void setSubFont(int f) { sp.edit().putInt("subFont", f).apply(); }
    /** Subtitles at the top of the picture instead of the bottom. */
    boolean subTop() { return sp.getBoolean("subTop", false); }
    void setSubTop(boolean on) { sp.edit().putBoolean("subTop", on).apply(); }
    /** Which subtitles turn on by themselves: 0 as the film says, 1 only in my languages, 2 only forced (signs, foreign lines). */
    int subPick() { return sp.getInt("subPick", 0); }
    void setSubPick(int i) { sp.edit().putInt("subPick", i).apply(); }

    /** Keep an encrypted copy of the setup that comes back after Phone TV is removed and installed again. */
    boolean keepThroughReinstall() { return sp.getBoolean("keepThroughReinstall", true); }
    void setKeepThroughReinstall(boolean on) { sp.edit().putBoolean("keepThroughReinstall", on).apply(); }

    /** Simkl: the viewer's own Client ID, their sign-in, and which lists show on the home screen. */
    String simklClientId() { return sp.getString("simklClientId", ""); }
    void setSimklClientId(String id) { sp.edit().putString("simklClientId", id == null ? "" : id.trim()).apply(); }
    String simklToken() { return sp.getString("simklToken", ""); }
    void setSimklToken(String t) { sp.edit().putString("simklToken", t == null ? "" : t).apply(); }
    String simklAccount() { return sp.getString("simklAccount", ""); }
    void setSimklAccount(String n) { sp.edit().putString("simklAccount", n == null ? "" : n).apply(); }
    boolean simklWatching() { return sp.getBoolean("simklWatching", true); }
    void setSimklWatching(boolean on) { sp.edit().putBoolean("simklWatching", on).apply(); }
    boolean simklPlanned() { return sp.getBoolean("simklPlanned", true); }
    void setSimklPlanned(boolean on) { sp.edit().putBoolean("simklPlanned", on).apply(); }
    boolean simklOnHold() { return sp.getBoolean("simklOnHold", false); }
    void setSimklOnHold(boolean on) { sp.edit().putBoolean("simklOnHold", on).apply(); }
    boolean simklPaused() { return sp.getBoolean("simklPaused", true); }
    void setSimklPaused(boolean on) { sp.edit().putBoolean("simklPaused", on).apply(); }

    /** Ask for the next episode's sources near the end of this one, so it starts at once. */
    boolean preloadNext() { return sp.getBoolean("preloadNext", true); }
    void setPreloadNext(boolean on) { sp.edit().putBoolean("preloadNext", on).apply(); }
    /** Words a source should contain to be played first ("1080p, cached"); empty: no preference. */
    String autoPlayMatch() { return sp.getString("autoPlayMatch", ""); }
    void setAutoPlayMatch(String words) { sp.edit().putString("autoPlayMatch", words == null ? "" : words.trim()).apply(); }

    /** Skip the source list and play the first source. */
    boolean autoPlayFirst() { return sp.getBoolean("autoPlayFirst", false); }
    void setAutoPlayFirst(boolean on) { sp.edit().putBoolean("autoPlayFirst", on).apply(); }

    // Optional TMDB key (Settings › Sources). Empty: Phone TV works without TMDB.
    String tmdbKey() { return sp.getString("tmdbKey", "").trim(); }
    void setTmdbKey(String key) { sp.edit().putString("tmdbKey", key.trim()).apply(); PictureSource.tmdbKey = key.trim(); }

    // What the idle screen saver shows: the cooling loop (as before) or movie and show artwork.
    static final int SAVER_LOOP = 0, SAVER_ART = 1;
    int saverStyle() { return sp.getInt("saverStyle", SAVER_LOOP); }
    void setSaverStyle(int v) { sp.edit().putInt("saverStyle", v).apply(); }

    String traktUser() { return sp.getString("traktUser", "").trim(); }
    void setTraktUser(String user) { sp.edit().putString("traktUser", user.trim()).apply(); }

    // --- library: which part is open and how each part is ordered ---
    int librarySection() { return clamp(sp.getInt("libSection", 0), 5); }
    void setLibrarySection(int v) { sp.edit().putInt("libSection", v).apply(); }
    int librarySort(String part) { return sp.getInt("libSort_" + part, 0); }
    void setLibrarySort(String part, int v) { sp.edit().putInt("libSort_" + part, v).apply(); }
    void saveTrakt(String clientId, String lists) {
        sp.edit().putString(K_TRAKT_CLIENT, clientId.trim()).putString(K_TRAKT_LISTS, lists.trim()).apply();
    }

    boolean plexPromptDismissed() { return sp.getBoolean(K_PLEX_PROMPT, false); }
    void dismissPlexPrompt() { sp.edit().putBoolean(K_PLEX_PROMPT, true).apply(); }

    /** Settings that never go into a setup backup: sign-ins, tokens and this device's Plex link. */
    private static boolean privateKey(String key) {
        if (key.startsWith("plex") || key.startsWith("traktAccess") || key.startsWith("traktRefresh")
                || key.startsWith("traktExpires") || key.startsWith("traktAccount") || key.equals("tmdbKey")
                || key.equals("simklToken") || key.equals("simklAccount")) return true;
        // And what belongs to this device alone, whatever another device has: which parts it has switched on, its language, whether its guide was done.
        return key.startsWith("part_") || key.equals("language") || key.equals("setupDone");
    }

    /**
     * Of these settings, the ones that are a way in to something: a download service's key, the
     * lights' and Home Assistant's pairing, the channel PIN, and the key that owns posted top 10s.
     */
    static java.util.List<String> signIns(java.util.Iterator<String> keys) {
        java.util.List<String> out = new java.util.ArrayList<>();
        while (keys.hasNext()) {
            String k = keys.next();
            boolean ha = k.startsWith("ha") && k.length() > 2 && Character.isUpperCase(k.charAt(2));
            if (k.startsWith("debrid.") || k.startsWith("media_") || k.equals("homeKey") || ha || k.startsWith("lights") || k.startsWith("iptvPin") || k.equals("scenesDeviceKey") || GoogleDrive.mine(k) || k.equals("ai.key")) out.add(k);
        }
        return out;
    }

    /** Every other setting, with its type, so a restore puts back exactly what was there. */
    JSONObject exportSettings() throws JSONException {
        JSONObject out = new JSONObject();
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            Object v = e.getValue();
            if (privateKey(e.getKey()) || v == null) continue;
            String type = v instanceof Boolean ? "b" : v instanceof Integer ? "i" : v instanceof Long ? "l"
                    : v instanceof Float ? "f" : v instanceof String ? "s" : null;
            if (type == null) continue; // string sets aren't used
            out.put(e.getKey(), new JSONObject().put("t", type).put("v", v));
        }
        return out;
    }

    /**
     * The only settings that go with a Phone TV account: what the viewer set up for Live TV.
     * The home screen, its look and pictures, the player, the plug-ins and everything else
     * belong to the device they were set on. (A setup file still carries the lot.) The channel
     * PIN and what it locks stay put as well: they are about who holds this remote.
     */
    private static final List<String> LIVE_TV = Arrays.asList("iptvFavs", "iptvHidden", "iptvHiddenGroups", "epgUrl", "epgGroup", "epgFavourites");

    JSONObject exportForAccount() throws JSONException { return forAccount(exportSettings()); }

    /** Only those of these. Also used on what comes back, since an older version wrote more. */
    static JSONObject forAccount(JSONObject all) throws JSONException {
        JSONObject out = new JSONObject();
        for (String k : LIVE_TV) if (all != null && all.optJSONObject(k) != null) out.put(k, all.getJSONObject(k));
        return out;
    }

    /**
     * The settings a setup file leaves out (sign-ins and what is this device's own), for the
     * encrypted copy that stays on this device through a reinstall. Plex is left out: its link
     * names this exact install and is made again in a minute.
     */
    JSONObject exportPrivate() throws JSONException {
        JSONObject out = new JSONObject();
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            Object v = e.getValue();
            if (!privateKey(e.getKey()) || e.getKey().startsWith("plex") || v == null) continue;
            String type = v instanceof Boolean ? "b" : v instanceof Integer ? "i" : v instanceof Long ? "l"
                    : v instanceof Float ? "f" : v instanceof String ? "s" : null;
            if (type != null) out.put(e.getKey(), new JSONObject().put("t", type).put("v", v));
        }
        return out;
    }

    void importPrivate(JSONObject in) throws JSONException {
        SharedPreferences.Editor ed = sp.edit();
        for (java.util.Iterator<String> it = in.keys(); it.hasNext(); ) {
            String key = it.next();
            JSONObject o = in.getJSONObject(key);
            switch (o.getString("t")) {
                case "b": ed.putBoolean(key, o.getBoolean("v")); break;
                case "i": ed.putInt(key, o.getInt("v")); break;
                case "l": ed.putLong(key, o.getLong("v")); break;
                case "f": ed.putFloat(key, (float) o.getDouble("v")); break;
                case "s": ed.putString(key, o.getString("v")); break;
                default: break;
            }
        }
        ed.apply();
    }

    void importSettings(JSONObject in) throws JSONException {
        SharedPreferences.Editor ed = sp.edit();
        for (java.util.Iterator<String> it = in.keys(); it.hasNext(); ) {
            String key = it.next();
            if (privateKey(key)) continue;
            JSONObject o = in.getJSONObject(key);
            switch (o.getString("t")) {
                case "b": ed.putBoolean(key, o.getBoolean("v")); break;
                case "i": ed.putInt(key, o.getInt("v")); break;
                case "l": ed.putLong(key, o.getLong("v")); break;
                case "f": ed.putFloat(key, (float) o.getDouble("v")); break;
                case "s": ed.putString(key, o.getString("v")); break;
                default: break;
            }
        }
        ed.apply(); // read back from memory at once; the disk write follows
    }

    static List<String> listOf(String... items) { return new ArrayList<>(Arrays.asList(items)); }
}
