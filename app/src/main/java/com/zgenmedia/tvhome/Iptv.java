package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.JsonReader;
import android.util.JsonToken;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Live TV from the viewer's own IPTV playlists: an M3U link, or an Xtream login.
 *
 * Phone TV has no channels of its own and comes with none. What is here is a way to watch a
 * playlist the viewer already has, the way they watch everything else: groups of channels,
 * favorites, channels hidden or locked away, and the player's own up and down for changing
 * channel.
 *
 * Playlists can be huge (a hundred thousand lines and more), so they are read as they arrive,
 * never whole, with a count the screen shows as it goes; and the channels are kept on the
 * device, so the next time Live TV opens at once, and the playlist is brought up to date
 * behind it.
 */
final class Iptv {

    static final String M3U = "m3u", XTREAM = "xtream";
    /** Group names that are locked by themselves until the viewer says otherwise. */
    private static final Pattern ADULT = Pattern.compile("(?i)\\b(xxx|adult|adults|18\\+|for adults|porn|erotic)\\b");
    /** How old a playlist may be before it is fetched again in the background. */
    static final long FRESH_MS = 12 * 60 * 60 * 1000L;
    /** What some providers expect from a player; tried when they turn Phone TV's own name away. */
    static final String PLAYER_AGENT = "VLC/3.0.20 LibVLC/3.0.20";

    // ------------------------------------------------------------ what a playlist is

    static final class Source {
        String id = "", name = "", kind = M3U, url = "", user = "", pass = "", guide = "";
        /** Minutes the provider's guide is off by; most are right, some are an hour or more out. */
        int shiftMinutes;
        /** "ts" or "m3u8": how an Xtream provider is asked for its live streams. */
        String format = "ts";
        /** The time zone the provider's own clock is in; shows already over are asked for by that clock. */
        String zone = "";
        long loaded;
        int channels, onDemand;
        /** Of what is on demand, how many are films and how many are shows. */
        int films, shows;
        String error = "";
        /** When the subscription ends, as the provider tells it; 0 when it doesn't. And how many screens it allows at once. */
        long ends;
        int screens;

        JSONObject json() throws JSONException {
            return new JSONObject().put("id", id).put("name", name).put("kind", kind).put("url", url).put("user", user).put("pass", pass)
                    .put("guide", guide).put("shift", shiftMinutes).put("format", format).put("loaded", loaded).put("channels", channels)
                    .put("onDemand", onDemand).put("films", films).put("shows", shows).put("error", error).put("zone", zone)
                    .put("ends", ends).put("screens", screens);
        }

        static Source of(JSONObject o) {
            Source s = new Source();
            s.id = o.optString("id"); s.name = o.optString("name"); s.kind = XTREAM.equals(o.optString("kind")) ? XTREAM : M3U;
            s.url = o.optString("url"); s.user = o.optString("user"); s.pass = o.optString("pass"); s.guide = o.optString("guide");
            s.shiftMinutes = o.optInt("shift"); s.format = "m3u8".equals(o.optString("format")) ? "m3u8" : "ts";
            s.loaded = o.optLong("loaded"); s.channels = o.optInt("channels"); s.onDemand = o.optInt("onDemand"); s.films = o.optInt("films"); s.shows = o.optInt("shows"); s.error = o.optString("error"); s.zone = o.optString("zone"); s.ends = o.optLong("ends"); s.screens = o.optInt("screens");
            return s;
        }

        /** The provider's guide: given with the playlist, or the one an Xtream login comes with. */
        String guideUrl() {
            if (!guide.isEmpty()) return guide;
            if (XTREAM.equals(kind)) return server() + "/xmltv.php?username=" + enc(user) + "&password=" + enc(pass);
            // Most providers' M3U links are an Xtream server's get.php: the same login reads its guide.
            try {
                android.net.Uri u = android.net.Uri.parse(url);
                String path = u.getPath() == null ? "" : u.getPath();
                String name = u.getQueryParameter("username"), word = u.getQueryParameter("password");
                if (path.endsWith("/get.php") && name != null && word != null) {
                    return u.buildUpon().path(path.substring(0, path.length() - "get.php".length()) + "xmltv.php").clearQuery()
                            .appendQueryParameter("username", name).appendQueryParameter("password", word).build().toString();
                }
            } catch (RuntimeException notAnAddress) {
                // Then there's no guide to find this way.
            }
            return "";
        }

        String server() { return url.replaceAll("/+$", ""); }

        /** The address with the login taken out, for messages: never shows a password. */
        String where() {
            try { URL u = new URL(url); return u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : ""); }
            catch (IOException e) { return "?"; }
        }
    }

    static final class Channel {
        /** Unique across playlists: the playlist's id, a bar, then the provider's number for it or the stream's address. */
        String key = "", source = "", name = "", group = "", logo = "", tvgId = "", url = "";
        int number;
        /** Days back the provider keeps it for catch-up; 0 for none. */
        int archiveDays;
        /** How the provider is asked for a show that is over, and the address to ask with, as the playlist put them. */
        String catchup = "", catchupSource = "";
        /** Headers a playlist asks for (a user agent, a referrer), as "Name: value" lines. */
        String headers = "";
        /** The name as search compares it; worked out the first time it's searched. */
        private String folded;
        String folded() { String f = folded; return f == null ? folded = fold(name) : f; }

        String line() {
            return key + '\t' + clean(name) + '\t' + clean(group) + '\t' + clean(logo) + '\t' + clean(tvgId) + '\t' + url + '\t' + number + '\t' + archiveDays + '\t' + headers.replace('\n', '\u001f')
                    + '\t' + clean(catchup) + '\t' + clean(catchupSource);
        }

        static Channel of(String line, String source) {
            String[] f = line.split("\t", -1);
            if (f.length < 6) return null;
            Channel c = new Channel();
            c.key = f[0]; c.source = source; c.name = f[1]; c.group = f[2]; c.logo = f[3]; c.tvgId = f[4]; c.url = f[5];
            if (f.length > 6) c.number = parse(f[6]);
            if (f.length > 7) c.archiveDays = parse(f[7]);
            if (f.length > 8) c.headers = f[8].replace('\u001f', '\n');
            if (f.length > 10) { c.catchup = f[9]; c.catchupSource = f[10]; }
            return c;
        }

        Map<String, String> headerMap() {
            Map<String, String> h = new HashMap<>();
            for (String l : headers.split("\n")) {
                int at = l.indexOf(':');
                if (at > 0) h.put(l.substring(0, at).trim(), l.substring(at + 1).trim());
            }
            return h;
        }
    }

    /** A group as the screen shows it: its name, how many channels, and the first few logos. */
    static final class Group {
        String name = "";
        final List<Channel> channels = new ArrayList<>();
        boolean locked, hidden;
    }

    /** Told as a playlist loads, on the loading thread. */
    interface Progress {
        void loading(Source s, String step, int channels, long bytes, long total);
    }

    // ------------------------------------------------------------ the store

    private static Iptv shared;
    private final Context context;
    private final File dir, sourcesFile;
    private final SharedPreferences sp;
    private final List<Source> sources = new ArrayList<>();
    /** Every channel of every playlist, in playlist order. Read from disk once, then kept. */
    private final Map<String, List<Channel>> bySource = new LinkedHashMap<>();
    private final Set<String> loading = new HashSet<>();

    static synchronized Iptv of(Context c) {
        if (shared == null) shared = new Iptv(c.getApplicationContext());
        return shared;
    }

    Iptv(Context c) {
        context = c;
        dir = new File(c.getFilesDir(), "iptv");
        // Logins are kept where Android's cloud backup and device transfer don't look.
        sourcesFile = new File(c.getNoBackupFilesDir(), "iptv-sources.json");
        sp = c.getSharedPreferences("home", Context.MODE_PRIVATE);
        try (FileInputStream in = new FileInputStream(sourcesFile)) {
            JSONArray a = new JSONArray(new String(Http.readAll(in), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) sources.add(Source.of(a.getJSONObject(i)));
        } catch (IOException | JSONException none) {
            // No playlists yet.
        }
    }

    synchronized List<Source> sources() { return new ArrayList<>(sources); }

    synchronized boolean any() { return !sources.isEmpty(); }

    synchronized Source source(String id) {
        for (Source s : sources) if (s.id.equals(id)) return s;
        return null;
    }

    synchronized boolean isLoading(String id) { return loading.contains(id); }

    /** Adds a playlist (or, with the same address and login, replaces it). */
    synchronized Source add(Source s) {
        for (Source had : sources) {
            if (had.url.equals(s.url) && had.user.equals(s.user)) { s.id = had.id; sources.remove(had); break; }
        }
        if (s.id.isEmpty()) s.id = Long.toString(System.currentTimeMillis(), 36);
        while (source(s.id) != null) s.id += "x"; // two added in the same moment, or on two devices, are still two
        if (s.name.isEmpty()) s.name = s.where();
        sources.add(s);
        saveSources();
        return s;
    }

    /** Takes a playlist away, with its channels and everything kept about them. */
    synchronized void remove(String id) {
        Source s = source(id);
        if (s == null) return;
        sources.remove(s);
        bySource.remove(id);
        //noinspection ResultOfMethodCallIgnored
        new File(dir, id + ".tsv").delete();
        Vod.of(context).remove(id);
        LiveGuide.of(context).drop(id);
        String prefix = id + "|";
        for (String k : new String[]{"iptvFavs", "iptvHidden", "iptvRecent"}) {
            List<String> kept = new ArrayList<>();
            for (String x : list(k)) if (!x.startsWith(prefix)) kept.add(x);
            putList(k, kept);
        }
        saveSources();
    }

    synchronized void update(Source s) { saveSources(); }

    /** The playlists with their logins, for the encrypted copy kept through a reinstall. */
    synchronized JSONArray exportKept() {
        JSONArray a = new JSONArray();
        try { for (Source s : sources) a.put(s.json()); } catch (JSONException ignored) { /* what was written stays */ }
        return a;
    }

    /** Puts back kept playlists on a device that has none yet. Their channels load again as usual. */
    synchronized void importKept(JSONArray a) {
        if (a == null || !sources.isEmpty()) return;
        for (int i = 0; i < a.length(); i++) {
            try { sources.add(Source.of(a.getJSONObject(i))); } catch (JSONException | RuntimeException skip) { /* one fewer */ }
        }
        saveSources();
    }

    private void saveSources() {
        JSONArray a = new JSONArray();
        try { for (Source s : sources) a.put(s.json()); } catch (JSONException e) { return; }
        try (FileOutputStream out = new FileOutputStream(sourcesFile)) {
            out.write(a.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // Kept in memory; tried again on the next change.
        }
    }

    // ------------------------------------------------------------ channels (any thread)

    /** Every channel, playlists in the order added. Reads the device's copy the first time. */
    synchronized List<Channel> channels() {
        List<Channel> all = new ArrayList<>();
        for (Source s : sources) all.addAll(channels(s.id));
        return all;
    }

    /** With several playlists: the one to show by itself, or "" for all of them together. This device's own choice. */
    synchronized String only() {
        String id = sp.getString("iptvOnly", "");
        return sources.size() > 1 && source(id) != null ? id : "";
    }

    void setOnly(String id) { sp.edit().putString("iptvOnly", id == null ? "" : id).apply(); }

    /** The channels groups and search are made from. Favorites and recents always come from every playlist. */
    private List<Channel> shown() { return only().isEmpty() ? channels() : channels(only()); }

    synchronized List<Channel> channels(String sourceId) {
        List<Channel> had = bySource.get(sourceId);
        if (had != null) return had;
        List<Channel> read = new ArrayList<>();
        File f = new File(dir, sourceId + ".tsv");
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                Channel c = Channel.of(line, sourceId);
                if (c != null) read.add(c);
            }
        } catch (IOException notYet) {
            // Not loaded yet.
        }
        bySource.put(sourceId, read);
        return read;
    }

    /** True once every playlist's channels are in memory, so drawing Live TV never waits on a file. */
    synchronized boolean inMemory() {
        for (Source s : sources) if (!bySource.containsKey(s.id)) return false;
        return true;
    }

    synchronized Channel channel(String key) {
        String source = key.contains("|") ? key.substring(0, key.indexOf('|')) : "";
        for (Channel c : channels(source)) if (c.key.equals(key)) return c;
        return null;
    }

    /**
     * The groups, as the provider orders them, with hidden ones left out unless asked for. A
     * locked group is still listed (with its lock) so it can be opened with the PIN.
     */
    synchronized List<Group> groups(boolean withHidden) {
        Map<String, Group> out = new LinkedHashMap<>();
        Set<String> hiddenGroups = new HashSet<>(list("iptvHiddenGroups")), hiddenChannels = new HashSet<>(list("iptvHidden"));
        for (Channel c : shown()) {
            String name = c.group.isEmpty() ? context.getString(R.string.live_ungrouped) : c.group;
            Group g = out.get(name);
            if (g == null) {
                g = new Group();
                g.name = name;
                g.hidden = hiddenGroups.contains(name);
                g.locked = locked(name);
                out.put(name, g);
            }
            if (!hiddenChannels.contains(c.key)) g.channels.add(c);
        }
        List<Group> list = new ArrayList<>();
        for (Group g : out.values()) {
            if (g.channels.isEmpty()) continue;
            if (g.hidden && !withHidden) continue;
            list.add(g);
        }
        List<String> moved = list("iptvMoved");
        for (Group g : list) if (moved.contains(g.name)) front(g.channels, list("iptvOrder." + g.name), c -> c.key);
        front(list, list("iptvGroupOrder"), g -> g.name);
        return list;
    }

    /** Puts the ones the viewer has moved first, in the viewer's order; the rest keep the provider's. */
    private static <T> void front(List<T> line, List<String> order, java.util.function.Function<T, String> key) {
        if (order.isEmpty()) return;
        Map<String, T> by = new HashMap<>();
        for (T t : line) by.put(key.apply(t), t);
        List<T> out = new ArrayList<>();
        for (String k : order) { T t = by.remove(k); if (t != null) out.add(t); }
        for (T t : line) if (by.containsKey(key.apply(t))) out.add(t);
        line.clear();
        line.addAll(out);
    }

    /** One place up or down ({@code by} of -1 or 1), or to the very top (0). */
    private static List<String> shifted(List<String> line, String key, int by) {
        int from = line.indexOf(key);
        if (from < 0) return null;
        int to = by == 0 ? 0 : Math.max(0, Math.min(line.size() - 1, from + by));
        line.add(to, line.remove(from));
        return new ArrayList<>(line.subList(0, Math.max(from, to) + 1));
    }

    /** Moves a channel inside its group. */
    synchronized void move(Channel c, int by) {
        String name = c.group.isEmpty() ? context.getString(R.string.live_ungrouped) : c.group;
        List<String> keys = new ArrayList<>();
        for (Channel x : inGroup(name)) keys.add(x.key);
        List<String> order = shifted(keys, c.key, by);
        if (order == null) return;
        for (String k : list("iptvOrder." + name)) if (!order.contains(k)) order.add(k);
        putList("iptvOrder." + name, order);
        List<String> moved = list("iptvMoved");
        if (!moved.contains(name)) { moved.add(name); putList("iptvMoved", moved); }
    }

    /** Moves a channel in the favorites. */
    synchronized void moveFavorite(Channel c, int by) {
        List<String> favs = list("iptvFavs"), all = new ArrayList<>(favs);
        List<String> order = shifted(favs, c.key, by);
        if (order == null) return;
        for (String k : all) if (!order.contains(k)) order.add(k);
        putList("iptvFavs", order);
    }

    synchronized void moveGroup(String group, int by) {
        List<String> names = new ArrayList<>();
        for (Group g : groups(false)) names.add(g.name);
        List<String> order = shifted(names, group, by);
        if (order == null) return;
        for (String k : list("iptvGroupOrder")) if (!order.contains(k)) order.add(k);
        putList("iptvGroupOrder", order);
    }

    /** Back to the provider's own order, for one group and its place. */
    synchronized void ownOrder(String group) {
        List<String> moved = list("iptvMoved"), groups = list("iptvGroupOrder");
        moved.remove(group); groups.remove(group);
        putList("iptvMoved", moved); putList("iptvGroupOrder", groups); putList("iptvOrder." + group, new ArrayList<>());
    }

    synchronized boolean isMoved(String group) { return list("iptvMoved").contains(group) || list("iptvGroupOrder").contains(group); }

    /** Every channel that isn't hidden or locked, whatever group it is in. */
    synchronized List<Channel> everything() {
        List<Channel> all = new ArrayList<>();
        for (Group g : groups(false)) if (!g.locked) all.addAll(g.channels);
        return all;
    }

    /** The order channels are listed in: the playlist's own, by name, by number, or the ones watched lately first. */
    static final int AS_LISTED = 0, BY_NAME = 1, BY_NUMBER = 2, WATCHED_FIRST = 3;

    synchronized List<Channel> inOrder(List<Channel> line) {
        int how = new LiveSet(context).num("sort");
        if (how == AS_LISTED || line.size() < 2) return line;
        List<Channel> out = new ArrayList<>(line);
        if (how == BY_NAME) {
            final java.text.Collator words = java.text.Collator.getInstance();
            final String trims = new LiveSet(context).trims();
            final Map<Channel, java.text.CollationKey> as = new HashMap<>();
            for (Channel c : out) as.put(c, words.getCollationKey(LiveSet.trimmed(c.name, trims)));
            java.util.Collections.sort(out, (x, y) -> as.get(x).compareTo(as.get(y)));
        } else if (how == BY_NUMBER) {
            java.util.Collections.sort(out, (x, y) -> Integer.compare(x.number <= 0 ? Integer.MAX_VALUE : x.number, y.number <= 0 ? Integer.MAX_VALUE : y.number));
        } else {
            final List<String> lately = list("iptvRecent");
            java.util.Collections.sort(out, (x, y) -> Integer.compare(place(lately, x.key), place(lately, y.key)));
        }
        return out;
    }

    private static int place(List<String> in, String key) { int at = in.indexOf(key); return at < 0 ? Integer.MAX_VALUE : at; }

    /** The channels of one group, the hidden ones left out. */
    synchronized List<Channel> inGroup(String group) {
        String want = group == null || group.isEmpty() ? context.getString(R.string.live_ungrouped) : group;
        for (Group g : groups(true)) if (g.name.equals(want)) return g.channels;
        return new ArrayList<>();
    }

    // ------------------------------------------------------------ the viewer's choices (per profile)

    private String profileKey(String k) { return Profiles.fileName(k, Profiles.currentId(context)); }

    synchronized List<String> list(String k) {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp.getString(profileKey(k), "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (JSONException unreadable) { /* as if empty */ }
        return out;
    }

    private void putList(String k, List<String> v) { sp.edit().putString(profileKey(k), new JSONArray(v).toString()).apply(); }

    synchronized boolean favorite(Channel c) { return list("iptvFavs").contains(c.key); }

    synchronized void setFavorite(Channel c, boolean on) {
        List<String> f = list("iptvFavs");
        f.remove(c.key);
        if (on) f.add(c.key);
        putList("iptvFavs", f);
    }

    synchronized List<Channel> favorites() { return byKeys(list("iptvFavs")); }

    /** Most recent first, at most twenty. */
    synchronized List<Channel> recent() { return byKeys(list("iptvRecent")); }

    synchronized void watched(Channel c) {
        List<String> r = list("iptvRecent");
        r.remove(c.key);
        r.add(0, c.key);
        // The one after the last asked for is the channel being watched, wich doesn't count as one to go back to.
        int most = Math.max(20, new LiveSet(context).num("recentCount") + 1);
        while (r.size() > most) r.remove(r.size() - 1);
        putList("iptvRecent", r);
    }

    /** Takes a channel off the ones watched lately; null takes them all off. */
    synchronized void forgetRecent(Channel c) {
        List<String> r = list("iptvRecent");
        if (c == null) r.clear(); else r.remove(c.key);
        putList("iptvRecent", r);
    }

    synchronized void hide(Channel c, boolean hidden) {
        List<String> h = list("iptvHidden");
        h.remove(c.key);
        if (hidden) h.add(c.key);
        putList("iptvHidden", h);
    }

    synchronized void hideGroup(String group, boolean hidden) {
        List<String> h = list("iptvHiddenGroups");
        h.remove(group);
        if (hidden) h.add(group);
        putList("iptvHiddenGroups", h);
    }

    /** Hides every group but these: the quick way to keep just the few that matter out of thousands. */
    synchronized void keepOnly(Set<String> wanted) {
        List<String> h = list("iptvHiddenGroups");
        h.removeAll(groupNames()); // what isn't on this list (another playlist's) stays as it was
        for (Group g : groups(true)) if (!wanted.contains(g.name)) h.add(g.name);
        putList("iptvHiddenGroups", h);
    }

    synchronized int hiddenCount() { return list("iptvHidden").size() + list("iptvHiddenGroups").size(); }

    synchronized void showAll() { putList("iptvHidden", new ArrayList<>()); putList("iptvHiddenGroups", new ArrayList<>()); }

    /** Locked: the group asks for the PIN. Adult groups start locked; the viewer can unlock them. */
    synchronized boolean locked(String group) {
        if (list("iptvLocked").contains(group)) return true;
        return ADULT.matcher(group).find() && !list("iptvUnlocked").contains(group);
    }

    synchronized void lock(String group, boolean on) {
        List<String> l = list("iptvLocked"), u = list("iptvUnlocked");
        l.remove(group); u.remove(group);
        if (on) l.add(group); else u.add(group);
        putList("iptvLocked", l);
        putList("iptvUnlocked", u);
    }

    String pin() { return sp.getString("iptvPin", ""); }

    void setPin(String pin) { sp.edit().putString("iptvPin", pin == null ? "" : pin).apply(); }

    private List<Channel> byKeys(List<String> keys) {
        List<Channel> out = new ArrayList<>();
        Map<String, Channel> all = new HashMap<>();
        for (Channel c : channels()) all.put(c.key, c);
        for (String k : keys) { Channel c = all.get(k); if (c != null) out.add(c); }
        return out;
    }

    // ------------------------------------------------------------ search

    /**
     * Channels whose name matches what was typed, best first: the start of a word before the
     * middle of one, and a slip of a letter or two forgiven ("monstr" finds Monsters TV).
     */
    List<Channel> search(String typed, int max) {
        String q = fold(typed);
        List<Channel> out = new ArrayList<>();
        if (q.isEmpty()) return out;
        final Set<String> hiddenChannels, hiddenGroups;
        final List<Channel> all;
        // Only the lists are taken under the lock. Going through tens of thousands of names is done
        // outside it, or a screen that wants anything from here would stand still meanwhile.
        synchronized (this) {
            hiddenChannels = new HashSet<>(list("iptvHidden"));
            hiddenGroups = new HashSet<>(list("iptvHiddenGroups"));
            all = shown();
        }
        List<int[]> scored = new ArrayList<>();
        Map<String, Boolean> shut = new HashMap<>(); // asked once for each group, not once for each channel
        for (int i = 0; i < all.size(); i++) {
            Channel c = all.get(i);
            Boolean no = shut.get(c.group);
            if (no == null) shut.put(c.group, no = locked(c.group));
            if (no || hiddenChannels.contains(c.key)) continue;
            int s = score(c.folded(), q);
            // A group the viewer hid is still searched by name, as before, but after everything else.
            if (s > 0) scored.add(new int[]{hiddenGroups.contains(c.group) ? Math.max(1, s - 50) : s, i});
        }
        Collections.sort(scored, (x, y) -> x[0] != y[0] ? Integer.compare(y[0], x[0]) : Integer.compare(x[1], y[1]));
        for (int[] s : scored) { out.add(all.get(s[1])); if (out.size() >= max) break; }
        return out;
    }

    /** Something in the guide that matches a search: what it is, and the channel it is on. */
    static final class Airing { Channel channel; LiveGuide.Show show; }

    /**
     * What is on now or coming up with these words in its name, the soonest first. The same
     * programme at the same time on several channels is listed once. Not for the main thread.
     */
    List<Airing> programmes(String typed, int max, long now) {
        final String q = fold(typed);
        if (q.isEmpty()) return new ArrayList<>();
        return airings((c, s) -> (" " + fold(s.title)).contains(" " + q), max, now);
    }

    /** Sport on now and later: what the guide files as sport, and everything on a channel in a group called that. */
    List<Airing> sport(int max, long now) {
        final Map<String, Boolean> groups = new HashMap<>();
        return airings((c, s) -> {
            if (s.sport) return true;
            Boolean is = groups.get(c.group);
            if (is == null) groups.put(c.group, is = (" " + fold(c.group)).contains(" sport"));
            return is;
        }, max, now);
    }

    interface Wanted { boolean it(Channel c, LiveGuide.Show s); }

    private List<Airing> airings(Wanted wanted, int max, long now) {
        List<Airing> out = new ArrayList<>();
        final Set<String> hiddenChannels, hiddenGroups;
        final List<Channel> all;
        synchronized (this) {
            hiddenChannels = new HashSet<>(list("iptvHidden"));
            hiddenGroups = new HashSet<>(list("iptvHiddenGroups"));
            all = shown();
        }
        Map<String, Boolean> shut = new HashMap<>();
        Set<String> had = new HashSet<>();
        LiveGuide guide = LiveGuide.of(context);
        if (!guide.any()) return out;
        for (Channel c : all) {
            Boolean no = shut.get(c.group);
            if (no == null) shut.put(c.group, no = hiddenGroups.contains(c.group) || locked(c.group));
            if (no || hiddenChannels.contains(c.key)) continue;
            for (LiveGuide.Show s : guide.shows(c.key)) {
                if (s.end <= now) continue;
                if (!wanted.it(c, s) || !had.add(s.start + "|" + fold(s.title))) continue;
                Airing a = new Airing();
                a.channel = c;
                a.show = s;
                out.add(a);
            }
        }
        Collections.sort(out, (x, y) -> Long.compare(x.show.start, y.show.start));
        return out.size() > max ? new ArrayList<>(out.subList(0, max)) : out;
    }

    static int score(String name, String q) {
        if (name.equals(q)) return 100;
        if (name.startsWith(q)) return 90;
        if (name.contains(" " + q)) return 80;
        if (name.contains(q)) return 60;
        // Each word of the name against what was typed, allowing a letter or two of difference.
        int allowed = q.length() <= 4 ? 1 : 2;
        for (String w : name.split(" ")) {
            if (w.length() < 3) continue;
            String part = w.length() > q.length() + 1 ? w.substring(0, q.length() + 1) : w;
            if (distance(part, q) <= allowed || distance(w, q) <= allowed) return 40;
        }
        return 0;
    }

    private static final java.util.regex.Pattern MARKS = java.util.regex.Pattern.compile("\\p{M}"), NOT_WORDS = java.util.regex.Pattern.compile("[^\\p{L}\\p{N}]+");

    /** Lower case, accents off, punctuation to spaces: "Canal+ Série" and "canal serie" match. */
    static String fold(String s) {
        String n = s == null ? "" : s;
        boolean plain = true;
        for (int i = 0; plain && i < n.length(); i++) plain = n.charAt(i) < 128;
        if (!plain) n = MARKS.matcher(Normalizer.normalize(n, Normalizer.Form.NFD)).replaceAll("");
        return NOT_WORDS.matcher(n.toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
    }

    static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }

    // ------------------------------------------------------------ loading (off the main thread)

    /** Brought up to date when it is more than half a day old, or never loaded. */
    synchronized boolean stale(Source s) { return s.loaded == 0 || System.currentTimeMillis() - s.loaded > new LiveSet(context).num("listsEvery") * 60 * 60_000L; }

    /**
     * Fetches a playlist and keeps its channels. What was there stays in use until the new copy
     * is complete; a failure leaves it as it was and says why on the playlist.
     *
     * @return null when it loaded, or what went wrong, in words for the viewer
     */
    String load(Source s, Progress progress) {
        synchronized (this) {
            if (loading.contains(s.id)) return null;
            loading.add(s.id);
        }
        Vod.Keeper films = null;
        try {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File temp = new File(dir, s.id + ".tmp");
            int[] counts;
            boolean login = XTREAM.equals(s.kind);
            films = login || !new LiveSet(context).on("vod") ? null : new Vod.Keeper(dir, s.id);
            try (Writer out = new OutputStreamWriter(new FileOutputStream(temp), StandardCharsets.UTF_8)) {
                counts = login ? loadXtream(s, out, progress) : loadM3u(s, out, films, progress);
            }
            if (films != null) { films.keep(); s.films = films.films; s.shows = films.series; films = null; }
            // A list of nothing but films is still a playlist.
            if (counts[0] == 0 && (counts[1] == 0 || login || !new LiveSet(context).on("vod"))) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                throw new Problem(context.getString(counts[1] > 0 ? R.string.live_only_on_demand : R.string.live_empty, s.where()));
            }
            File f = new File(dir, s.id + ".tsv");
            if (!temp.renameTo(f) && !(f.delete() && temp.renameTo(f))) throw new IOException("couldn't keep the channels");
            synchronized (this) {
                bySource.remove(s.id);
                s.channels = counts[0];
                if (!login) s.onDemand = counts[1];
                s.loaded = System.currentTimeMillis();
                s.error = "";
                saveSources();
            }
            Vod.of(context).took();
            Vod.of(context).refresh();
            return null;
        } catch (Problem p) {
            return failed(s, p.getMessage());
        } catch (Http.StatusException e) {
            return failed(s, statusWords(s, e.code));
        } catch (IOException e) {
            return failed(s, context.getString(R.string.live_unreachable, s.where()));
        } finally {
            if (films != null) films.drop();
            synchronized (this) { loading.remove(s.id); }
        }
    }

    private String failed(Source s, String why) {
        synchronized (this) { s.error = why; saveSources(); }
        return why;
    }

    /** The provider's answer in words. Codes that aren't the web's own (884, 512…) come from the provider's server. */
    String statusWords(Source s, int code) {
        switch (code) {
            case 401: case 403: return context.getString(R.string.live_refused, s.where(), code);
            case 404: return context.getString(R.string.live_wrong_address, s.where());
            case 429: case 503: return context.getString(R.string.live_busy, s.where(), code);
            default: return context.getString(R.string.live_provider_error, s.where(), code);
        }
    }

    /** A message for the viewer, already in words. */
    static final class Problem extends IOException {
        private static final long serialVersionUID = 1L;
        Problem(String said) { super(said); }
    }

    // --- M3U

    private static final Pattern ATTR = Pattern.compile("([a-zA-Z0-9_-]+)=\"([^\"]*)\"");

    /** @return {live channels, on-demand entries} */
    private int[] loadM3u(Source s, Writer out, Vod.Keeper films, Progress progress) throws IOException {
        int live = 0, onDemand = 0;
        boolean kept = false;
        try (Counted in = open(s.url, progress, s)) {
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 64 * 1024);
            String first = r.readLine();
            if (first == null || !first.trim().replace("\uFEFF", "").startsWith("#EXTM3U")) {
                throw new Problem(context.getString(R.string.live_not_playlist, s.where()));
            }
            Matcher head = ATTR.matcher(first);
            // What the first line says about shows already over goes for every channel that doesn't say otherwise.
            String allCatchup = "", allFrom = "";
            int allDays = 0;
            while (head.find()) {
                String k = head.group(1).toLowerCase(Locale.ROOT);
                if ((k.equals("url-tvg") || k.equals("x-tvg-url")) && s.guide.isEmpty()) s.guide = head.group(2).split(",")[0].trim();
                else if (k.equals("catchup") || k.equals("catchup-type")) allCatchup = head.group(2).trim();
                else if (k.equals("catchup-source")) allFrom = head.group(2).trim();
                else if (k.equals("catchup-days")) allDays = parse(head.group(2).trim());
            }
            Channel c = null;
            StringBuilder headers = new StringBuilder();
            Set<String> seen = new HashSet<>();
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                line = line.trim();
                if (line.isEmpty()) continue;
                if (line.startsWith("#EXTINF")) {
                    c = new Channel();
                    headers.setLength(0);
                    Matcher m = ATTR.matcher(line);
                    String catchup = "";
                    while (m.find()) {
                        String k = m.group(1).toLowerCase(Locale.ROOT), v = m.group(2).trim();
                        switch (k) {
                            case "tvg-id": c.tvgId = v; break;
                            case "tvg-logo": c.logo = v; break;
                            case "group-title": c.group = v; break;
                            case "tvg-chno": c.number = parse(v); break;
                            case "catchup-days": case "tvg-rec": c.archiveDays = parse(v); break;
                            case "catchup": case "catchup-type": catchup = v; break;
                            case "catchup-source": c.catchupSource = v; break;
                            default: break;
                        }
                    }
                    boolean none = catchup.equalsIgnoreCase("disabled") || catchup.equals("0");
                    if (none) { c.archiveDays = 0; c.catchupSource = ""; }
                    else {
                        c.catchup = catchup.isEmpty() ? allCatchup : catchup;
                        if (c.catchupSource.isEmpty()) c.catchupSource = allFrom;
                        if (c.archiveDays == 0 && !(c.catchup.isEmpty() && c.catchupSource.isEmpty())) c.archiveDays = allDays > 0 ? allDays : 1;
                    }
                    kept |= c.archiveDays > 0;
                    int comma = commaAfterAttributes(line);
                    c.name = comma < 0 ? "" : line.substring(comma + 1).trim();
                } else if (line.startsWith("#EXTGRP:") && c != null && c.group.isEmpty()) {
                    c.group = line.substring(8).trim();
                } else if (line.startsWith("#EXTVLCOPT:") && c != null) {
                    String opt = line.substring(11);
                    if (opt.startsWith("http-user-agent=")) headers.append("User-Agent: ").append(opt.substring(16)).append('\n');
                    else if (opt.startsWith("http-referrer=")) headers.append("Referer: ").append(opt.substring(14)).append('\n');
                } else if (!line.startsWith("#") && c != null) {
                    c.url = line;
                    c.headers = headers.toString().trim();
                    if (c.name.isEmpty()) c.name = c.tvgId.isEmpty() ? c.url : c.tvgId;
                    if (onDemand(c.url)) {
                        onDemand++;
                        if (films != null) films.put(c);
                    } else {
                        c.key = s.id + "|" + Integer.toHexString(c.url.hashCode()) + Integer.toHexString(c.name.hashCode());
                        if (seen.add(c.key)) {
                            out.write(c.line());
                            out.write('\n');
                            live++;
                        }
                    }
                    c = null;
                    if ((live + onDemand) % 500 == 0 && progress != null) progress.loading(s, "channels", live, in.read, in.total);
                }
            }
        }
        if (kept) s.zone = zoneOf(s);
        return new int[]{live, onDemand};
    }

    /** Most M3U links are an Xtream server's: its login says what time zone its clock keeps. "" when it doesn't. */
    private String zoneOf(Source s) {
        String guide = s.guideUrl();
        int at = guide.indexOf("/xmltv.php?");
        if (at < 0) return "";
        try {
            JSONObject who = new JSONObject(new String(get(guide.substring(0, at) + "/player_api.php?" + guide.substring(at + 11), s), StandardCharsets.UTF_8));
            terms(s, who.optJSONObject("user_info"));
            return zone(who);
        } catch (JSONException | IOException | RuntimeException notSaid) { return ""; }
    }

    /** The end of the subscription and the screens it allows, where the provider says. */
    private static void terms(Source s, JSONObject user) {
        if (user == null) return;
        s.ends = parseLong(user.optString("exp_date")) * 1000;
        s.screens = parse(user.optString("max_connections"));
    }

    private static long parseLong(String s) { try { return Long.parseLong(s.trim()); } catch (RuntimeException none) { return 0; } }

    /** "Ends 14 March 2027", with the days left once there are fewer than thirty; empty when the provider doesn't say. */
    static String endsLine(Context c, Source s) {
        if (s.ends <= 0) return "";
        String day = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(new java.util.Date(s.ends));
        long left = s.ends - System.currentTimeMillis();
        if (left <= 0) return c.getString(R.string.live_ended, day);
        long days = left / (24 * 60 * 60_000L);
        return days >= 30 ? c.getString(R.string.live_ends, day) : c.getString(R.string.live_ends_soon, day, (int) days);
    }

    /** Within a week of its end, or past it. */
    static boolean endsSoon(Source s) { return s.ends > 0 && s.ends - System.currentTimeMillis() < 7 * 24 * 60 * 60_000L; }

    private static String zone(JSONObject login) {
        JSONObject server = login.optJSONObject("server_info");
        return server == null ? "" : server.optString("timezone", "");
    }

    /** The comma that starts the name, after the attributes (a group can have commas in its quotes). */
    private static int commaAfterAttributes(String line) {
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') quoted = !quoted;
            else if (ch == ',' && !quoted) return i;
        }
        return -1;
    }

    /** Films and episodes in an M3U: kept out of Live TV. */
    static boolean onDemand(String url) {
        String u = url.toLowerCase(Locale.ROOT);
        int q = u.indexOf('?');
        if (q > 0) u = u.substring(0, q);
        return u.contains("/movie/") || u.contains("/series/") || u.endsWith(".mp4") || u.endsWith(".mkv") || u.endsWith(".avi");
    }

    // --- Xtream

    private int[] loadXtream(Source s, Writer out, Progress progress) throws IOException {
        String api = s.server() + "/player_api.php?username=" + enc(s.user) + "&password=" + enc(s.pass);
        if (progress != null) progress.loading(s, "login", 0, 0, -1);
        JSONObject who;
        try {
            who = new JSONObject(new String(get(api, s), StandardCharsets.UTF_8));
        } catch (JSONException e) {
            throw new Problem(context.getString(R.string.live_not_xtream, s.where()));
        }
        JSONObject user = who.optJSONObject("user_info");
        if (user == null || user.optInt("auth", 0) == 0) throw new Problem(context.getString(R.string.live_login_wrong, s.where()));
        String status = user.optString("status", "Active");
        if (!"Active".equalsIgnoreCase(status)) throw new Problem(context.getString(R.string.live_account, s.where(), status));

        s.zone = zone(who);
        terms(s, user);

        Map<String, String> groups = new HashMap<>();
        try {
            JSONArray cats = new JSONArray(new String(get(api + "&action=get_live_categories", s), StandardCharsets.UTF_8));
            for (int i = 0; i < cats.length(); i++) {
                JSONObject g = cats.optJSONObject(i);
                if (g != null) groups.put(g.optString("category_id"), g.optString("category_name"));
            }
        } catch (JSONException | IOException noGroups) {
            // Channels without group names are still channels.
        }

        int live = 0;
        try (Counted in = open(api + "&action=get_live_streams", progress, s)) {
            JsonReader r = new JsonReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            r.setLenient(true);
            if (r.peek() != JsonToken.BEGIN_ARRAY) throw new Problem(context.getString(R.string.live_not_xtream, s.where()));
            r.beginArray();
            while (r.hasNext()) {
                Channel c = new Channel();
                String streamId = "";
                r.beginObject();
                while (r.hasNext()) {
                    String k = r.nextName();
                    if (r.peek() == JsonToken.NULL) { r.nextNull(); continue; }
                    switch (k) {
                        case "stream_id": streamId = r.nextString(); break;
                        case "name": c.name = r.nextString(); break;
                        case "stream_icon": c.logo = r.nextString(); break;
                        case "epg_channel_id": c.tvgId = r.nextString(); break;
                        case "category_id": c.group = r.nextString(); break; // a number or a string, depending on the provider
                        case "num": c.number = parse(r.nextString()); break;
                        case "tv_archive_duration": c.archiveDays = parse(r.nextString()); break;
                        default: r.skipValue();
                    }
                }
                r.endObject();
                if (streamId.isEmpty()) continue;
                String groupName = groups.get(c.group);
                c.group = groupName == null ? "" : groupName;
                c.key = s.id + "|" + streamId;
                c.url = s.server() + "/live/" + enc(s.user) + "/" + enc(s.pass) + "/" + streamId + "." + s.format;
                out.write(c.line());
                out.write('\n');
                live++;
                if (live % 500 == 0 && progress != null) progress.loading(s, "channels", live, in.read, in.total);
            }
        }
        return new int[]{live, 0};
    }

    // ------------------------------------------------------------ fetching

    /** A download that counts what has come in, so the screen can say how far along it is. */
    static final class Counted extends FilterInputStream {
        long read, total;
        private final HttpURLConnection connection;

        Counted(HttpURLConnection c) throws IOException {
            super(c.getInputStream());
            connection = c;
            total = c.getContentLengthLong();
        }

        @Override public int read() throws IOException { int b = super.read(); if (b >= 0) read++; return b; }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) read += n;
            return n;
        }

        @Override public void close() throws IOException { try { super.close(); } finally { connection.disconnect(); } }
    }

    /**
     * Opens a download, as Phone TV first. Some providers only answer players they know: when
     * Phone TV's own name is turned away, it asks again the way a common player does.
     */
    private Counted open(String url, Progress progress, Source s) throws IOException {
        if (progress != null) progress.loading(s, "connecting", 0, 0, -1);
        try {
            return connect(url, Http.USER_AGENT);
        } catch (Http.StatusException refused) {
            return connect(url, PLAYER_AGENT);
        }
    }

    private static Counted connect(String url, String agent) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15_000);
        c.setReadTimeout(60_000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", agent);
        c.setRequestProperty("Accept-Encoding", "identity");
        int code = c.getResponseCode();
        if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
            // Across http and https, which the connection won't follow by itself.
            String next = new URL(new URL(url), c.getHeaderField("Location")).toString();
            c.disconnect();
            return connect(next, agent);
        }
        if (code < 200 || code >= 300) { c.disconnect(); throw new Http.StatusException(code, url); }
        return new Counted(c);
    }

    /** One question to an Xtream login, for its movies and shows. The answer is read as it comes. */
    InputStream ask(Source s, String action) throws IOException {
        return open(s.server() + "/player_api.php?username=" + enc(s.user) + "&password=" + enc(s.pass) + "&action=" + action, null, s);
    }

    private byte[] get(String url, Source s) throws IOException {
        try (Counted in = open(url, null, s)) { return Http.readAll(in); }
    }

    // ------------------------------------------------------------ small things

    static String enc(String s) {
        try { return java.net.URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20"); }
        catch (java.io.UnsupportedEncodingException never) { return s; }
    }

    private static String clean(String s) { return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' '); }

    static int parse(String s) {
        try { return Integer.parseInt(s.trim()); } catch (RuntimeException e) { return 0; }
    }

    /** Cleans what was typed or pasted for an Xtream server: "example.com:8080/" becomes "http://example.com:8080". */
    static String server(String typed) {
        String a = typed == null ? "" : typed.trim();
        if (a.isEmpty()) return "";
        if (!a.matches("(?i)https?://.*")) a = "http://" + a;
        a = a.replaceAll("(?i)/(player_api\\.php|get\\.php).*$", "");
        return a.replaceAll("/+$", "");
    }

    /**
     * An M3U link that is really an Xtream login (".../get.php?username=…&password=…") is
     * read as the login it is: the channels then come with their groups and catch-up.
     */
    static Source fromLink(String link) {
        Source s = new Source();
        String l = link == null ? "" : link.trim();
        Matcher m = Pattern.compile("(?i)^(https?://[^/]+)/get\\.php\\?(.*)$").matcher(l);
        if (m.find()) {
            String user = "", pass = "";
            for (String p : m.group(2).split("&")) {
                int eq = p.indexOf('=');
                if (eq < 0) continue;
                String k = p.substring(0, eq), v = java.net.URLDecoder.decode(p.substring(eq + 1));
                if (k.equals("username")) user = v;
                if (k.equals("password")) pass = v;
            }
            if (!user.isEmpty() && !pass.isEmpty()) {
                s.kind = XTREAM; s.url = m.group(1); s.user = user; s.pass = pass;
                return s;
            }
        }
        s.kind = M3U;
        s.url = l;
        return s;
    }

    /** For tests. */
    static synchronized void forget() { shared = null; }

    Set<String> groupNames() {
        Set<String> out = new LinkedHashSet<>();
        for (Group g : groups(true)) out.add(g.name);
        return out;
    }
}
