package com.zgenmedia.tvhome;

import android.content.Context;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Stremio add-ons: the open protocol Stremio uses to find streams,
 * subtitles and extra catalogs. An add-on is a web address serving a
 * manifest.json; everything else is a JSON request under the same address.
 *
 * Phone TV installs none by itself. The user adds the ones they choose by
 * link, and is responsible for what those add-ons serve.
 *
 * Network calls block; the list itself is kept in memory and on disk.
 */
final class Addons {
    /** One installed add-on, as its manifest describes it. */
    static final class Addon {
        String base;            // the manifest's address without "/manifest.json"
        String id, name, version, description, logo;
        boolean enabled = true;
        /** The add-on has its own settings page (Stremio's "configurable"). Null: not known, from before this was kept. */
        Boolean configurable;
        final List<String> resources = new ArrayList<>();   // "stream", "subtitles", "catalog", "meta"
        final List<String> types = new ArrayList<>();       // "movie", "series", ...
        final List<String> idPrefixes = new ArrayList<>();  // "tt", "kitsu:" ... empty: any
        final List<Catalog> catalogs = new ArrayList<>();

        boolean serves(String resource, String type, String id) {
            if (!enabled || !resources.contains(resource)) return false;
            if (!types.isEmpty() && type != null && !types.contains(type)) return false;
            if (idPrefixes.isEmpty() || id == null) return true;
            for (String p : idPrefixes) if (id.startsWith(p)) return true;
            return false;
        }
    }

    /** A catalog an add-on offers, shown as a row when it needs no search words. */
    static final class Catalog {
        String type, id, name;
        boolean needsInput; // requires "search" or another extra the home screen can't supply
    }

    /** One way to watch something, as an add-on offers it. */
    static final class Stream {
        String addon;           // add-on name, for grouping
        String name, title;     // add-on's own labels: quality on the first line, details below
        String url;             // direct http(s) link: plays in Phone TV
        String infoHash;        // torrent: played through TorrentEngine, which gives it a url
        int fileIdx = -1;
        final List<String> sources = new ArrayList<>(); // a torrent's trackers, as the add-on names them
        String externalUrl;     // a web page the add-on wants opened
        String ytId;            // a YouTube video
        String bingeGroup;      // same group for the next episode
        String filename;
        long size;
        final java.util.Map<String, String> headers = new java.util.HashMap<>();

        boolean playable() { return url != null && (url.startsWith("http://") || url.startsWith("https://")); }
    }

    /** A subtitle file an add-on offers. */
    static final class Subtitle {
        String id, url, lang, addon;
    }

    private final File file;
    private final List<Addon> installed = new CopyOnWriteArrayList<>();

    private static Addons shared;

    static synchronized Addons of(Context c) {
        if (shared == null) shared = new Addons(c.getApplicationContext());
        return shared;
    }

    private final Context context;

    private Addons(Context c) {
        context = c;
        playlists.base = playlists.id = "iptv";
        playlists.name = IPTV;
        playlists.resources.add("stream");
        playlists.types.add("movie");
        playlists.types.add("series");
        playlists.idPrefixes.add("tt");
        playlists.idPrefixes.add("iptv-");
        server.base = server.id = "media-server";
        server.name = MediaServer.NAME;
        server.resources.add("stream");
        server.types.add("movie");
        server.types.add("series");
        server.idPrefixes.add("tt");
        file = new File(c.getFilesDir(), "addons.json");
        load();
    }

    List<Addon> all() { return Collections.unmodifiableList(installed); }

    /** What the movies and shows in the viewer's own playlists are listed under, beside the add-ons. */
    static final String IPTV = "IPTV";
    private final Addon playlists = new Addon(), server = new Addon();

    /** Everything that can be asked for sources: the add-ons, then the viewer's own playlists when they have movies or shows. */
    List<Addon> askable() {
        List<Addon> out = new ArrayList<>(installed);
        if (Vod.of(context).any()) out.add(playlists);
        if (MediaServer.of(context).on()) out.add(server);
        return out;
    }

    boolean hasStreams(String type, String id) {
        for (Addon a : askable()) if (a.serves("stream", type, id)) return true;
        return false;
    }

    // ================================================================ managing

    /** The manifest address as typed: "stremio://" and a missing "/manifest.json" are fine. */
    static String manifestUrl(String typed) {
        String u = typed.trim();
        if (u.startsWith("stremio://")) u = "https://" + u.substring("stremio://".length());
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;
        if (!u.endsWith("/manifest.json")) u = u.replaceAll("/+$", "") + "/manifest.json";
        // Configured add-ons carry their settings in the address, and those use characters ("|", spaces)
        // that must be escaped to travel; an account's list often has them raw.
        return u.replace("|", "%7C").replace(" ", "%20");
    }

    /** Fetches a manifest and installs (or refreshes) the add-on. Blocks. */
    /** An add-on being given new settings: the next link for the same add-on takes its place, not a place beside it. */
    private volatile Addon reconfiguring;

    void reconfigure(Addon a) { reconfiguring = a; }

    /** The configuration page of an add-on: Stremio's convention, its address with /configure after it. */
    static String configurePage(Addon a) { return a.base + "/configure"; }

    Addon install(String typed) throws IOException, JSONException {
        String url = manifestUrl(typed);
        Addon a = parseManifest(new JSONObject(get(url)), url.substring(0, url.length() - "/manifest.json".length()));
        Addon old = reconfiguring;
        if (old != null && old.id.equals(a.id)) {
            synchronized (this) {
                int at = installed.indexOf(old);
                if (at >= 0) {
                    reconfiguring = null;
                    a.enabled = old.enabled;
                    installed.set(at, a); // same place in the list, new settings
                    save();
                    return a;
                }
            }
        }
        for (int i = 0; i < installed.size(); i++) {
            // The same address is the same add-on. The same id at another address is not: that is a second
            // configuration of it (two set-ups of one torrent add-on, say), and both are kept, as Stremio keeps them.
            if (installed.get(i).base.equals(a.base)) {
                a.enabled = installed.get(i).enabled;
                installed.set(i, a);
                save();
                return a;
            }
        }
        installed.add(a);
        save();
        return a;
    }

    void remove(Addon a) { installed.remove(a); save(); }

    void setEnabled(Addon a, boolean on) { a.enabled = on; save(); }

    void move(Addon a, int by) {
        int from = installed.indexOf(a), to = Math.max(0, Math.min(installed.size() - 1, from + by));
        if (from < 0 || from == to) return;
        installed.remove(from);
        installed.add(to, a);
        save();
    }

    static Addon parseManifest(JSONObject m, String base) throws JSONException {
        Addon a = new Addon();
        a.base = base;
        a.id = m.optString("id", base);
        a.name = m.optString("name", a.id);
        a.version = m.optString("version");
        a.description = m.optString("description");
        a.logo = m.optString("logo");
        JSONObject hints = m.optJSONObject("behaviorHints");
        if (hints != null) a.configurable = hints.optBoolean("configurable", false) || hints.optBoolean("configurationRequired", false);
        else if (m.has("phoneTvKept")) a.configurable = false; // kept by a Phone TV that knew, and there were no hints
        strings(m.optJSONArray("types"), a.types);
        strings(m.optJSONArray("idPrefixes"), a.idPrefixes);
        JSONArray res = m.optJSONArray("resources");
        if (res != null) {
            for (int i = 0; i < res.length(); i++) {
                Object r = res.get(i);
                if (r instanceof String) a.resources.add((String) r);
                else if (r instanceof JSONObject) {
                    JSONObject o = (JSONObject) r;
                    a.resources.add(o.optString("name"));
                    // A resource can narrow types and prefixes for itself; the widest set is kept.
                    for (String t : strings(o.optJSONArray("types"), new ArrayList<>())) if (!a.types.contains(t)) a.types.add(t);
                    for (String p : strings(o.optJSONArray("idPrefixes"), new ArrayList<>())) if (!a.idPrefixes.contains(p)) a.idPrefixes.add(p);
                }
            }
        }
        JSONArray cats = m.optJSONArray("catalogs");
        if (cats != null) {
            for (int i = 0; i < cats.length(); i++) {
                JSONObject c = cats.getJSONObject(i);
                Catalog cat = new Catalog();
                cat.type = c.optString("type");
                cat.id = c.optString("id");
                cat.name = c.optString("name", cat.id);
                JSONArray extra = c.optJSONArray("extra");
                if (extra != null) {
                    for (int j = 0; j < extra.length(); j++) {
                        JSONObject e = extra.optJSONObject(j);
                        if (e != null && e.optBoolean("isRequired")) cat.needsInput = true;
                    }
                }
                JSONArray required = c.optJSONArray("extraRequired");
                if (required != null && required.length() > 0) cat.needsInput = true;
                if (!cat.type.isEmpty() && !cat.id.isEmpty()) a.catalogs.add(cat);
            }
        }
        return a;
    }

    // ================================================================= asking

    /** Every add-on's sources for a title, waiting for the last of them (at most half a minute). Blocks. */
    List<Stream> streams(String type, String id) {
        final List<Stream> all = new ArrayList<>();
        final java.util.concurrent.CountDownLatch finished = new java.util.concurrent.CountDownLatch(1);
        streams(type, id, (soFar, done, waiting) -> {
            if (!done) return;
            synchronized (all) { all.addAll(soFar); }
            finished.countDown();
        });
        try { finished.await(30, java.util.concurrent.TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        synchronized (all) { return new ArrayList<>(all); }
    }

    /** Told as sources come in. Called on worker threads, once per add-on that answers. */
    interface Arrivals {
        /**
         * @param soFar   everything found up to now, add-ons in the viewer's order
         * @param done    every add-on has answered or given up
         * @param waiting the names of the add-ons still to answer
         */
        void more(List<Stream> soFar, boolean done, java.util.Set<String> waiting);
    }

    /** Answers kept for a few minutes, so going back to a title and in again doesn't ask the add-ons twice. */
    private static final long REMEMBER_MS = 3 * 60_000L;
    private final Map<String, List<Stream>> remembered = new java.util.HashMap<>();
    private final Map<String, Long> rememberedAt = new java.util.HashMap<>();

    /**
     * Asks every add-on that serves this title for its sources, all at once, and reports
     * each one's answer the moment it lands. A slow add-on holds nothing up: the quick
     * ones are on screen while it is still thinking. Returns at once.
     */
    void streams(final String type, final String id, final Arrivals arrivals) {
        final String key = type + "/" + id;
        synchronized (remembered) {
            Long at = rememberedAt.get(key);
            if (at != null && System.currentTimeMillis() - at < REMEMBER_MS) {
                final List<Stream> again = new ArrayList<>(remembered.get(key));
                new Thread(() -> arrivals.more(again, true, new java.util.HashSet<String>()), "phonetv-streams").start();
                return;
            }
        }
        final List<Addon> asked = new ArrayList<>();
        for (Addon a : askable()) if (a.serves("stream", type, id)) asked.add(a);
        if (asked.isEmpty()) {
            new Thread(() -> arrivals.more(new ArrayList<Stream>(), true, new java.util.HashSet<String>()), "phonetv-streams").start();
            return;
        }
        final List<List<Stream>> answers = new ArrayList<>();
        for (int i = 0; i < asked.size(); i++) answers.add(null);
        final int[] waiting = {asked.size()};
        for (int i = 0; i < asked.size(); i++) {
            final Addon a = asked.get(i);
            final int slot = i;
            new Thread(() -> {
                List<Stream> mine = new ArrayList<>();
                try {
                    if (a == playlists) mine.addAll(Vod.of(context).streams(type, id));
                    if (a == server) mine.addAll(MediaServer.of(context).streams(type, id));
                    JSONArray arr = a == playlists || a == server ? null : new JSONObject(get(a.base + "/stream/" + type + "/" + Uri.encode(id) + ".json")).optJSONArray("streams");
                    if (arr != null) for (int k = 0; k < arr.length(); k++) { if (!chore(arr.getJSONObject(k))) mine.add(stream(arr.getJSONObject(k), a.name)); }
                } catch (IOException | JSONException | RuntimeException nothing) { /* this add-on had nothing or failed */ }
                List<Stream> soFar = new ArrayList<>();
                java.util.Set<String> still = new java.util.HashSet<>();
                boolean done;
                synchronized (answers) {
                    answers.set(slot, mine);
                    done = --waiting[0] == 0;
                    for (int n = 0; n < answers.size(); n++) {
                        if (answers.get(n) != null) soFar.addAll(answers.get(n)); else still.add(asked.get(n).name);
                    }
                }
                if (done) synchronized (remembered) {
                    remembered.put(key, new ArrayList<>(soFar));
                    rememberedAt.put(key, System.currentTimeMillis());
                }
                arrivals.more(soFar, done, still);
            }, "phonetv-streams").start();
        }
    }

    /** Some add-ons list a button of their own among the sources ("Sync debrid account library now"). It plays nothing, so it isn't shown. */
    static boolean chore(JSONObject o) {
        String all = (o.optString("name") + " " + o.optString("title") + " " + o.optString("description")).replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
        return CHORE.matcher(all).find();
    }
    private static final java.util.regex.Pattern CHORE = java.util.regex.Pattern.compile("\\bsync\\b.{0,40}\\bdebrid\\b.{0,40}\\blibrary\\b");

    static Stream stream(JSONObject o, String addon) {
        Stream s = new Stream();
        s.addon = addon;
        s.name = o.optString("name", addon).trim();
        s.title = o.optString("title", o.optString("description", "")).trim();
        s.url = o.has("url") ? o.optString("url") : null;
        s.infoHash = o.has("infoHash") ? o.optString("infoHash") : null;
        s.fileIdx = o.optInt("fileIdx", -1);
        JSONArray sources = o.optJSONArray("sources");
        for (int i = 0; sources != null && i < sources.length() && i < 40; i++) s.sources.add(sources.optString(i));
        s.externalUrl = o.has("externalUrl") ? o.optString("externalUrl") : null;
        s.ytId = o.has("ytId") ? o.optString("ytId") : null;
        JSONObject hints = o.optJSONObject("behaviorHints");
        if (hints != null) {
            s.bingeGroup = hints.optString("bingeGroup", null);
            s.filename = hints.optString("filename", null);
            s.size = hints.optLong("videoSize", 0);
            JSONObject proxy = hints.optJSONObject("proxyHeaders");
            JSONObject request = proxy == null ? null : proxy.optJSONObject("request");
            if (request != null) for (java.util.Iterator<String> k = request.keys(); k.hasNext(); ) {
                String key = k.next();
                s.headers.put(key, request.optString(key));
            }
        }
        return s;
    }

    /** Subtitles for a title or episode from every subtitle add-on. Blocks; failures are skipped. */
    List<Subtitle> subtitles(String type, String id) { return subtitles(type, id, 60_000); }

    /** Subtitle lists already in, by title, for a few minutes: an add-on that answered late still counts next time. */
    private static final Map<String, List<Subtitle>> subtitlesKnown = new java.util.concurrent.ConcurrentHashMap<>();
    /** The playlists' movies or shows changed: answers given without them are asked for again. */
    void askAgain() { synchronized (remembered) { remembered.clear(); rememberedAt.clear(); } }

    private static final Map<String, Long> subtitlesKnownAt = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Subtitles from every subtitle add-on at once, for as long as the film can wait: a film
     * doesn't sit on a black screen because one subtitle add-on is slow. What comes after the
     * wait is kept, and is there the next time this title is played (or the player starts again).
     */
    List<Subtitle> subtitles(String type, String id, long waitMs) {
        final String key = type + "/" + id;
        Long at = subtitlesKnownAt.get(key);
        if (at != null && System.currentTimeMillis() - at < REMEMBER_MS * 5) return new ArrayList<>(subtitlesKnown.get(key));
        final List<Addon> asked = new ArrayList<>();
        for (Addon a : installed) if (a.serves("subtitles", type, id)) asked.add(a);
        if (asked.isEmpty()) return new ArrayList<>();
        final List<List<Subtitle>> answers = new ArrayList<>();
        for (int i = 0; i < asked.size(); i++) answers.add(null);
        final java.util.concurrent.CountDownLatch all = new java.util.concurrent.CountDownLatch(asked.size());
        for (int n = 0; n < asked.size(); n++) {
            final Addon a = asked.get(n);
            final int slot = n;
            Thread t = new Thread(() -> {
                List<Subtitle> mine = new ArrayList<>();
                try {
                    JSONArray arr = new JSONObject(get(a.base + "/subtitles/" + type + "/" + Uri.encode(id) + ".json")).optJSONArray("subtitles");
                    for (int i = 0; arr != null && i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        Subtitle sub = new Subtitle();
                        sub.id = o.optString("id", String.valueOf(i));
                        sub.url = o.optString("url");
                        sub.lang = o.optString("lang", "und");
                        sub.addon = a.name;
                        if (sub.url.startsWith("http")) mine.add(sub);
                    }
                } catch (IOException | JSONException | RuntimeException ignored) { /* next add-on */ }
                synchronized (answers) {
                    answers.set(slot, mine);
                    all.countDown();
                    if (all.getCount() == 0) {
                        List<Subtitle> every = new ArrayList<>();
                        for (List<Subtitle> one : answers) every.addAll(one);
                        subtitlesKnown.put(key, every);
                        subtitlesKnownAt.put(key, System.currentTimeMillis());
                    }
                }
            }, "phonetv-subtitles-ask");
            t.setDaemon(true);
            t.start();
        }
        try { all.await(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        List<Subtitle> out = new ArrayList<>();
        synchronized (answers) { for (List<Subtitle> one : answers) if (one != null) out.addAll(one); }
        return out;
    }

    /** Titles from one add-on catalog. Only IMDb-numbered titles: those are the ones the rest of Phone TV can describe. */
    List<MediaItem> catalog(Addon a, Catalog c) throws IOException, JSONException {
        List<MediaItem> items = CatalogRepository.parse(get(a.base + "/catalog/" + c.type + "/" + Uri.encode(c.id) + ".json"));
        List<MediaItem> out = new ArrayList<>();
        for (MediaItem m : items) if (m.id.startsWith("tt")) out.add(m);
        return out;
    }

    // ================================================================= storage

    private void load() {
        if (!file.exists()) return;
        try (FileInputStream in = new FileInputStream(file)) {
            JSONArray arr = new JSONArray(new String(Http.readAll(in), StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Addon a = parseManifest(o.getJSONObject("manifest"), o.getString("base"));
                a.enabled = o.optBoolean("enabled", true);
                installed.add(a);
            }
        } catch (IOException | JSONException e) {
            //noinspection ResultOfMethodCallIgnored
            file.renameTo(new File(file.getPath() + ".damaged"));
        }
    }

    /** The add-ons are re-saved from what their manifests said, so a reload rebuilds them the same way. */
    private void save() {
        try {
            JSONArray arr = new JSONArray();
            for (Addon a : installed) arr.put(new JSONObject().put("base", a.base).put("enabled", a.enabled).put("manifest", manifestJson(a)));
            File tmp = new File(file.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(arr.toString().getBytes(StandardCharsets.UTF_8)); }
            if (!tmp.renameTo(file)) throw new IOException("rename");
        } catch (IOException | JSONException ignored) { /* kept in memory for this session */ }
    }

    private static JSONObject manifestJson(Addon a) throws JSONException {
        JSONArray cats = new JSONArray();
        for (Catalog c : a.catalogs) {
            JSONObject o = new JSONObject().put("type", c.type).put("id", c.id).put("name", c.name);
            if (c.needsInput) o.put("extraRequired", new JSONArray().put("search"));
            cats.put(o);
        }
        JSONObject out = new JSONObject();
        if (a.configurable != null) {
            out.put("phoneTvKept", 1);
            if (a.configurable) out.put("behaviorHints", new JSONObject().put("configurable", true));
        }
        return out.put("id", a.id).put("name", a.name).put("version", a.version)
                .put("description", a.description).put("logo", a.logo)
                .put("resources", new JSONArray(a.resources)).put("types", new JSONArray(a.types))
                .put("idPrefixes", new JSONArray(a.idPrefixes)).put("catalogs", cats);
    }

    /** Every add-on with its manifest and whether it is on, for the copy kept through a reinstall: nothing to fetch again. */
    synchronized JSONArray exportKept() {
        JSONArray arr = new JSONArray();
        try {
            for (Addon a : installed) arr.put(new JSONObject().put("base", a.base).put("enabled", a.enabled).put("manifest", manifestJson(a)));
        } catch (JSONException ignored) { /* what was written stays */ }
        return arr;
    }

    /** Puts back kept add-ons, on a device that has none yet. */
    synchronized void importKept(JSONArray arr) {
        if (arr == null || !installed.isEmpty()) return;
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject o = arr.getJSONObject(i);
                Addon a = parseManifest(o.getJSONObject("manifest"), o.getString("base"));
                a.enabled = o.optBoolean("enabled", true);
                installed.add(a);
            } catch (JSONException | RuntimeException skip) { /* one fewer */ }
        }
        save();
    }

    /** Settings backups carry the add-on list; sign-ins inside add-on links are the user's choice to share. */
    JSONArray exportList() {
        JSONArray arr = new JSONArray();
        for (Addon a : installed) arr.put(a.base + "/manifest.json");
        return arr;
    }

    /** The add-ons that find sources and are switched on: the ones there is an order to choose among. */
    List<Addon> streamers() {
        List<Addon> out = new ArrayList<>();
        for (Addon a : askable()) if (a.enabled && a.resources.contains("stream")) out.add(a);
        return out;
    }

    /** The addresses of the add-ons that are switched off here, for a device that has been told to follow this one. */
    JSONArray exportOff() {
        JSONArray arr = new JSONArray();
        for (Addon a : installed) if (!a.enabled) arr.put(a.base + "/manifest.json");
        return arr;
    }

    private static List<String> strings(JSONArray arr, List<String> into) {
        if (arr != null) for (int i = 0; i < arr.length(); i++) into.add(arr.optString(i));
        return into;
    }

    private static String get(String url) throws IOException {
        return new String(Http.get(url, new java.util.HashMap<String, String>(), 20_000), StandardCharsets.UTF_8);
    }

    static String sizeLabel(long bytes) {
        if (bytes <= 0) return "";
        double gb = bytes / 1_073_741_824.0;
        return gb >= 1 ? String.format(Locale.US, "%.1f GB", gb) : String.format(Locale.US, "%d MB", bytes / 1_048_576);
    }

    /**
     * Why an add-on couldn't be added, in words: almost always its server, not Phone TV
     * (gone, down, or answering with something that isn't an add-on).
     */
    static String why(android.content.Context c, Exception e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            if (t instanceof java.net.UnknownHostException || t instanceof java.net.ConnectException) break;
            t = t.getCause();
        }
        String m = String.valueOf(e.getMessage());
        if (t instanceof java.net.UnknownHostException || e instanceof java.net.UnknownHostException) return c.getString(R.string.addon_why_gone);
        if (t instanceof java.net.ConnectException || m.contains("Failed to connect")) return c.getString(R.string.addon_why_not_answering);
        if (e instanceof java.net.SocketTimeoutException) return c.getString(R.string.addon_why_slow);
        if (e instanceof javax.net.ssl.SSLException) return c.getString(R.string.addon_why_certificate);
        if (e instanceof org.json.JSONException) return c.getString(R.string.addon_why_not_addon);
        java.util.regex.Matcher code = java.util.regex.Pattern.compile("HTTP (\\d{3})").matcher(m);
        if (code.find()) {
            int n = Integer.parseInt(code.group(1));
            if (n == 404 || n == 410) return c.getString(R.string.addon_why_moved, n);
            if (n == 401 || n == 403) return c.getString(R.string.addon_why_refused, n);
            if (n >= 500) return c.getString(R.string.addon_why_down, n);
            return c.getString(R.string.addon_why_status, n);
        }
        return m.equals("null") ? e.getClass().getSimpleName() : m;
    }
}
