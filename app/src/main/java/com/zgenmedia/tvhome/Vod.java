package com.zgenmedia.tvhome;

import android.content.Context;
import android.util.JsonReader;
import android.util.JsonToken;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
 * The movies and shows that come with the viewer's own IPTV playlists.
 *
 * They are used in two ways. They can be looked through by the provider's own categories, and
 * a title's usual page offers the provider's copy among its sources, so a film opened from
 * anywhere in Phone TV can play from the playlist.
 *
 * A provider can list a hundred thousand of them, so the list stays in a file, one title to a
 * line, and is read through for each question instead of being held in memory.
 */
final class Vod {
    static final String MOVIE = "movie", SERIES = "series";
    /** How titles only the provider knows are numbered: iptv-(playlist)-m-(film) or iptv-(playlist)-s-(show). */
    private static final String PREFIX = "iptv-";
    /** What a hidden category is marked with, so hiding "Movies" here leaves the channels called that alone. */
    static final String HIDE = "vod:";
    private static final int MOST = 10_000;
    private static final long FRESH_MS = 24 * 60 * 60_000L, AGAIN_MS = 10 * 60_000L;

    /** A film, or a show, as the provider lists it. */
    static final class Entry {
        String source = "", number = "", title = "", raw = "", year = "", group = "", poster = "", rating = "", at = "";
        boolean show;

        String id() { return PREFIX + source + (show ? "-s-" : "-m-") + number; }

        String line() {
            return (show ? "s" : "m") + '\t' + number + '\t' + Iptv.fold(title) + '\t' + year + '\t' + clean(title) + '\t' + clean(raw) + '\t' + clean(group) + '\t' + clean(poster) + '\t' + clean(rating) + '\t' + at;
        }

        static Entry of(String line, String source) {
            String[] f = line.split("\t", -1);
            if (f.length < 10) return null;
            Entry e = new Entry();
            e.source = source; e.show = f[0].equals("s"); e.number = f[1]; e.year = f[3]; e.title = f[4]; e.raw = f[5]; e.group = f[6]; e.poster = f[7]; e.rating = f[8]; e.at = f[9];
            return e;
        }

        /** With the provider's own picture, or one drawn from the title. */
        MediaItem item() {
            MediaItem m = new MediaItem(MediaItem.Source.CATALOG);
            m.id = id(); m.type = show ? SERIES : MOVIE; m.title = title; m.year = year; m.rating = rating; m.posterRef = poster;
            return m;
        }
    }

    /** One of the provider's categories. */
    static final class Shelf {
        final String name;
        final boolean locked;
        int count;
        Shelf(String name, boolean locked) { this.name = name; this.locked = locked; }
    }

    private static Vod shared;
    private final Context context;
    private final File dir;
    private final Set<String> loading = new HashSet<>();
    private final Map<String, Long> tried = new HashMap<>();
    /** Categories, by kind; dropped when a list changes. */
    private final Map<String, List<Shelf>> shelves = new HashMap<>();
    /** Names and years of titles looked at lately: a source is asked for by number, and the provider only knows names. */
    private final Map<String, String[]> names = recent(60);
    /** The provider's copy a title was opened from, so that is the one that plays first. */
    private final Map<String, String> chosen = recent(60);
    private final Map<String, JSONObject> infos = recent(8);
    /** Told, on whatever thread, when a list has come in or failed. */
    volatile Runnable changed;

    static synchronized Vod of(Context c) {
        if (shared == null) shared = new Vod(c.getApplicationContext());
        return shared;
    }

    private Vod(Context c) { context = c; dir = new File(c.getFilesDir(), "iptv"); }

    static synchronized void forget() { shared = null; }

    private static <V> Map<String, V> recent(final int most) {
        return Collections.synchronizedMap(new LinkedHashMap<String, V>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, V> eldest) { return size() > most; }
        });
    }

    boolean on() { return new LiveSet(context).on("vod"); }

    private static File file(File dir, String source) { return new File(dir, source + ".vod"); }

    /** Any playlist here with movies or shows in it. */
    boolean any() {
        if (!on()) return false;
        for (Iptv.Source s : Iptv.of(context).sources()) if (file(dir, s.id).length() > 0) return true;
        return false;
    }

    /** How many films, or shows, the playlists being looked at have between them. */
    int count(boolean show) {
        if (!on()) return 0;
        int n = 0;
        String only = Iptv.of(context).only();
        for (Iptv.Source s : Iptv.of(context).sources()) if (only.isEmpty() || only.equals(s.id)) n += show ? s.shows : s.films;
        return n;
    }

    synchronized boolean loading() { return !loading.isEmpty(); }

    // ------------------------------------------------------------ names

    /** What providers put in front of names: languages, countries, qualities. Only these, or "CSI: Miami" would be Miami. */
    private static final String CODES = "EN|ENG|US|USA|UK|CA|FR|FRA|QC|DE|GER|ES|ESP|LAT|MX|PT|BR|IT|ITA|NL|BE|PL|RO|TR|AR|ARA|IN|HI|TA|TE|ML|PK|RU|UA|GR|AL|EX|SE|NO|DK|FI|HU|CZ|SK|BG|RS|HR|BA|SI|IR|FA|KU|KR|KO|JP|CN|ZH|TH|VN|PH|ID|IL|HE|AU|NZ|IE|CH|AT|AF|NF|AMZ|D\\+|A\\+|P\\+|4K|UHD|FHD|HD|3D|MULTI|SUB|VO|VF|VOST(?:FR)?";
    private static final Pattern YEAR = Pattern.compile("[(\\[]\\s*((?:19|20)\\d\\d)\\s*[)\\]]|\\s[-|]\\s*((?:19|20)\\d\\d)\\s*$"),
            FRONT = Pattern.compile("^\\s*(?:[|\\[(\\u2503]\\s*[\\p{L}\\p{N}+ -]{2,10}\\s*[|\\])\\u2503]\\s*[-:]?|(?!IT\\W+(?i:chapter))(?:" + CODES + ")(?:[-/ ](?:" + CODES + "))?\\s*(?:[:|\\u2503]|\\s-\\s))\\s*(?=\\S)"),
            BACK = Pattern.compile("(?:\\s*[\\[(][^\\])]*[\\])]|\\s+(?:4K|UHD|FHD|HD|SD|HEVC|H\\.?26[45]|x26[45]|2160p|1080p|720p|480p|MULTI|VOSTFR|VOST|VF|DUBBED|SUBBED|HDCAM|CAM))\\s*$", Pattern.CASE_INSENSITIVE),
            EPISODE = Pattern.compile("(?i)^(.*?)[\\s._|-]*\\b(?:S\\s*(\\d{1,3})\\s*[._ -]?\\s*E(?:P)?\\s*(\\d{1,4})|(\\d{1,2})x(\\d{1,3}))\\b[\\s:._-]*(.*)$");

    /** "EN - The Film (2021) [4K]" is The Film, from 2021. @return the name, then the year or "" */
    static String[] named(String raw) {
        String t = raw == null ? "" : raw.trim(), year = "";
        Matcher y = YEAR.matcher(t);
        int from = -1, to = -1;
        while (y.find()) { from = y.start(); to = y.end(); year = y.group(1) != null ? y.group(1) : y.group(2); }
        if (from > 0) t = t.substring(0, from) + " " + t.substring(to);
        t = t.trim();
        for (int i = 0; i < 3; i++) {
            String less = FRONT.matcher(t).replaceFirst("").trim();
            if (less.isEmpty() || less.equals(t)) break;
            t = less;
        }
        for (int i = 0; i < 4; i++) {
            String less = BACK.matcher(t).replaceFirst("").trim();
            if (less.isEmpty() || less.equals(t)) break;
            t = less;
        }
        return new String[]{t.isEmpty() ? String.valueOf(raw).trim() : t, year};
    }

    /** What an episode in a plain playlist is called: the show, season, number and its own title; null for a film. */
    static String[] episode(String raw) {
        Matcher m = EPISODE.matcher(raw == null ? "" : raw);
        if (!m.find() || m.group(1).trim().isEmpty()) return null;
        return new String[]{m.group(1).trim(), m.group(2) != null ? m.group(2) : m.group(4), m.group(3) != null ? m.group(3) : m.group(5), m.group(6).trim()};
    }

    private static String clean(String s) { return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim(); }

    // ------------------------------------------------------------ keeping a list

    /** Takes the films and episodes out of an M3U as it is read. Kept only once the whole list is in. */
    static final class Keeper {
        private final File temp, real;
        private final Writer out;
        private final String source;
        private final Set<String> shows = new HashSet<>();
        int films, series;

        Keeper(File dir, String source) throws IOException {
            this.source = source;
            real = file(dir, source);
            temp = new File(dir, source + ".vodtmp");
            out = new OutputStreamWriter(new java.io.BufferedOutputStream(new FileOutputStream(temp), 64 * 1024), StandardCharsets.UTF_8);
        }

        void put(Entry e) throws IOException {
            e.source = source;
            if (e.show) series++; else films++;
            out.write(e.line());
            out.write('\n');
        }

        /** One line of an M3U: a film, or an episode of a show that is made up from its episodes. */
        void put(Iptv.Channel c) throws IOException {
            String[] ep = episode(c.name);
            Entry e = new Entry();
            e.raw = ep == null ? c.name : ep[0]; e.group = c.group; e.poster = c.logo; e.show = ep != null;
            String[] n = named(e.raw);
            e.title = n[0]; e.year = n[1];
            if (ep == null) {
                e.number = Integer.toHexString(c.url.hashCode()) + Integer.toHexString(c.name.hashCode());
                e.at = c.url;
                put(e);
                return;
            }
            e.number = Integer.toHexString((Iptv.fold(e.title) + e.year + c.group).hashCode());
            if (shows.add(e.number)) put(e);
            out.write("e\t" + e.number + '\t' + Iptv.parse(ep[1]) + '\t' + Iptv.parse(ep[2]) + '\t' + clean(ep[3]) + '\t' + clean(c.name) + '\t' + clean(c.logo) + '\t' + c.url + '\n');
        }

        void keep() throws IOException {
            out.close();
            if (!temp.renameTo(real) && !(real.delete() && temp.renameTo(real))) throw new IOException("couldn't keep the movies");
        }

        void drop() {
            try { out.close(); } catch (IOException gone) { /* it goes either way */ }
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    void took() {
        synchronized (this) { shelves.clear(); }
        infos.clear();
        Addons.of(context).askAgain();
        Runnable tell = changed;
        if (tell != null) tell.run();
    }

    void remove(String source) {
        //noinspection ResultOfMethodCallIgnored
        file(dir, source).delete();
        synchronized (this) { shelves.clear(); tried.remove(source); }
    }

    /** Brings in, behind the screen, the lists that are missing or a day old. M3U lists come in with their channels. */
    void refresh() {
        if (!on()) return;
        for (Iptv.Source s : Iptv.of(context).sources()) {
            File f = file(dir, s.id);
            if (s.loaded == 0 || !Iptv.XTREAM.equals(s.kind) && f.exists()) continue;
            if (f.exists() && System.currentTimeMillis() - f.lastModified() < FRESH_MS) continue;
            synchronized (this) {
                Long at = tried.get(s.id);
                if (loading.contains(s.id) || at != null && System.currentTimeMillis() - at < AGAIN_MS) continue;
                loading.add(s.id);
                tried.put(s.id, System.currentTimeMillis());
            }
            Thread t = new Thread(() -> {
                try { if (Iptv.XTREAM.equals(s.kind)) load(s); else Iptv.of(context).load(s, null); }
                catch (IOException | RuntimeException none) { /* the provider has none, or didn't answer: the channels are not held up by it */ }
                finally { synchronized (Vod.this) { loading.remove(s.id); } took(); }
            }, "phonetv-vod");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
        }
    }

    /** A login's movies and shows. Off the main thread. */
    void load(Iptv.Source s) throws IOException {
        Iptv tv = Iptv.of(context);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        Keeper k = new Keeper(dir, s.id);
        boolean kept = false;
        try {
            int answered = 0;
            IOException why = null;
            for (boolean show : new boolean[]{false, true}) {
                try {
                    Map<String, String> groups = new HashMap<>();
                    try { each(tv.ask(s, show ? "get_series_categories" : "get_vod_categories"), o -> groups.put(o.get("category_id"), o.get("category_name"))); }
                    catch (IOException noGroups) { /* titles without categories are still titles */ }
                    each(tv.ask(s, show ? "get_series" : "get_vod_streams"), o -> {
                        String number = o.get(show ? "series_id" : "stream_id"), raw = o.get("name");
                        if (number == null || number.isEmpty() || raw == null || raw.trim().isEmpty()) return;
                        Entry e = new Entry();
                        e.show = show; e.number = number; e.raw = raw;
                        String[] n = named(raw);
                        e.title = n[0];
                        e.year = !n[1].isEmpty() ? n[1] : first4(o.get("year"), o.get("releaseDate"), o.get("release_date"), o.get("releasedate"));
                        String g = groups.get(o.get("category_id"));
                        e.group = g == null ? "" : g;
                        e.poster = web(show ? o.get("cover") : o.get("stream_icon"));
                        e.rating = rated(o.get("rating"));
                        e.at = show ? "" : o.get("container_extension") == null || o.get("container_extension").isEmpty() ? "mp4" : o.get("container_extension");
                        k.put(e);
                    });
                    answered++;
                } catch (IOException one) { why = one; }
            }
            if (answered == 0) throw why == null ? new IOException("nothing") : why;
            k.keep();
            kept = true;
            s.films = k.films;
            s.shows = k.series;
            s.onDemand = k.films + k.series;
            tv.update(s);
        } finally { if (!kept) k.drop(); }
    }

    private interface Took { void one(Map<String, String> o) throws IOException; }

    /** Reads a long JSON list as it arrives, one entry at a time, keeping only its plain values. */
    private static void each(InputStream from, Took took) throws IOException {
        try (InputStream in = from) {
            JsonReader r = new JsonReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            r.setLenient(true);
            if (r.peek() != JsonToken.BEGIN_ARRAY) return; // some answer {} or false for none
            r.beginArray();
            while (r.hasNext()) {
                if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue; }
                Map<String, String> o = new HashMap<>();
                r.beginObject();
                while (r.hasNext()) {
                    String k = r.nextName();
                    JsonToken t = r.peek();
                    if (t == JsonToken.STRING || t == JsonToken.NUMBER) o.put(k, r.nextString()); else r.skipValue();
                }
                r.endObject();
                took.one(o);
            }
        } catch (IllegalStateException | NumberFormatException broken) { throw new IOException("not a list", broken); }
    }

    private static String first4(String... dates) {
        for (String d : dates) if (d != null && d.matches("(19|20)\\d\\d.*")) return d.substring(0, 4);
        return "";
    }
    private static String web(String url) { return url != null && url.trim().matches("(?i)https?://.*") ? url.trim() : ""; }
    private static String rated(String r) {
        try { double d = Double.parseDouble(r.trim()); return d > 0 && d <= 10 ? String.format(Locale.US, "%.1f", d) : ""; }
        catch (RuntimeException none) { return ""; }
    }

    // ------------------------------------------------------------ looking through them (any thread but the screen's)

    /** Looks at one line; false to stop. */
    private interface Look { boolean at(String line, String source) throws IOException; }

    private void through(Look look) {
        String only = Iptv.of(context).only();
        for (Iptv.Source s : Iptv.of(context).sources()) if (only.isEmpty() || only.equals(s.id)) if (!through(s.id, look)) return;
    }

    private boolean through(String source, Look look) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file(dir, source)), StandardCharsets.UTF_8), 64 * 1024)) {
            for (String l = in.readLine(); l != null; l = in.readLine()) if (!look.at(l, source)) return false;
        } catch (IOException none) { /* no list yet */ }
        return true;
    }

    private static String part(String line, int n) {
        int at = 0;
        for (int i = 0; i < n; i++) { at = line.indexOf('\t', at) + 1; if (at == 0) return ""; }
        int end = line.indexOf('\t', at);
        return end < 0 ? line.substring(at) : line.substring(at, end);
    }

    private String ungrouped() { return context.getString(R.string.vod_ungrouped); }

    /** The provider's categories in its own order, without the hidden ones. */
    List<Shelf> shelves(boolean show) {
        String key = (show ? "s" : "m") + Iptv.of(context).only();
        synchronized (this) { if (shelves.containsKey(key)) return shelves.get(key); }
        final Iptv tv = Iptv.of(context);
        final Map<String, Shelf> out = new LinkedHashMap<>();
        final char kind = show ? 's' : 'm';
        through((l, s) -> {
            if (l.charAt(0) != kind) return true;
            String g = part(l, 6);
            Shelf one = out.get(g);
            if (one == null) out.put(g, one = new Shelf(g.isEmpty() ? ungrouped() : g, tv.locked(g)));
            one.count++;
            return true;
        });
        List<Shelf> list = new ArrayList<>();
        Set<String> hidden = new HashSet<>(tv.list("iptvHiddenGroups"));
        for (Shelf one : out.values()) if (!hidden.contains(HIDE + one.name)) list.add(one);
        synchronized (this) { shelves.put(key, list); }
        return list;
    }

    /** Choices about locks changed: the categories are worked out again. */
    void lockChanged() { synchronized (this) { shelves.clear(); } Addons.of(context).askAgain(); }

    /** The titles in one category (null for all that aren't locked), as the provider lists them. */
    List<Entry> titles(boolean show, String group) {
        final List<Entry> out = new ArrayList<>();
        final char kind = show ? 's' : 'm';
        final Map<String, Boolean> shut = new HashMap<>();
        final String none = ungrouped();
        through((l, s) -> {
            if (l.charAt(0) != kind) return true;
            String g = part(l, 6);
            if (group == null ? shut(shut, g) : !(g.isEmpty() ? none : g).equals(group)) return true;
            Entry e = Entry.of(l, s);
            if (e != null) out.add(e);
            return out.size() < MOST;
        });
        return out;
    }

    /** As the provider lists them, or the newest, the best rated, or A to Z first. */
    static void order(List<Vod.Entry> l, int by) {
        if (by == 1) Collections.sort(l, (x, y) -> y.year.compareTo(x.year));
        else if (by == 2) Collections.sort(l, (x, y) -> Double.compare(number(y.rating), number(x.rating)));
        else if (by == 3) { final java.text.Collator c = java.text.Collator.getInstance(); Collections.sort(l, (x, y) -> c.compare(x.title, y.title)); }
    }
    private static double number(String s) { try { return Double.parseDouble(s); } catch (NumberFormatException none) { return 0; } }

    private boolean shut(Map<String, Boolean> known, String g) {
        Boolean is = known.get(g);
        if (is == null) known.put(g, is = Iptv.of(context).locked(g) || Iptv.of(context).list("iptvHiddenGroups").contains(HIDE + (g.isEmpty() ? ungrouped() : g)));
        return is;
    }

    /** Titles with these words in their name, the closest first; never from a locked or hidden category. */
    List<Entry> search(boolean show, String typed, int max) {
        final String q = Iptv.fold(typed);
        if (q.isEmpty()) return new ArrayList<>();
        final char kind = show ? 's' : 'm';
        final Set<String> had = new HashSet<>();
        final List<Entry> exact = new ArrayList<>(), start = new ArrayList<>(), inside = new ArrayList<>();
        final Map<String, Boolean> shut = new HashMap<>();
        through((l, s) -> {
            if (l.charAt(0) != kind) return true;
            String name = part(l, 2);
            int at = name.indexOf(q);
            if (at < 0 || at > 0 && name.charAt(at - 1) != ' ' || shut(shut, part(l, 6))) return true;
            if (!had.add(name + part(l, 3))) return true; // one of each: its page has every copy
            List<Entry> to = name.length() == q.length() ? exact : at == 0 ? start : inside;
            if (to.size() < max) to.add(Entry.of(l, s));
            return true;
        });
        exact.addAll(start);
        exact.addAll(inside);
        exact.remove(null);
        return exact.size() > max ? new ArrayList<>(exact.subList(0, max)) : exact;
    }

    // ------------------------------------------------------------ one title

    static boolean ours(String id) { return id != null && id.startsWith(PREFIX); }

    /** The title on screen, so its sources can be asked for by number later. */
    void know(MediaItem m) { if (m != null && m.id != null && m.title != null && !m.title.isEmpty() && m.source == MediaItem.Source.CATALOG) names.put(m.id, new String[]{m.title, year(m.year)}); }

    private static String year(String y) { return y != null && y.length() >= 4 ? y.substring(0, 4) : ""; }

    /** Whether the viewer came to this title from the provider's own list: its copy is then the one to play. */
    boolean chose(String id) { return id != null && chosen.containsKey(base(id)); }

    private static String base(String id) { int at = id.indexOf(':'); return at < 0 ? id : id.substring(0, at); }

    private static boolean near(String a, String b) { return a.isEmpty() || b.isEmpty() || Math.abs(Iptv.parse(a) - Iptv.parse(b)) <= 1; }

    /**
     * The page for a title picked from the provider's list: its usual one when the catalog knows
     * the film, with the cast, the trailer and more like it; the provider's own words when it doesn't.
     */
    MediaItem page(Entry e) {
        String year = e.year;
        if (year.isEmpty()) {
            try { JSONObject i = info(e.source, e.show, e.number); if (i != null) year = first4(i.optString("releasedate"), i.optString("releaseDate"), i.optString("release_date")); }
            catch (IOException | RuntimeException unsaid) { /* the name will have to do */ }
        }
        try {
            String want = Iptv.fold(e.title);
            MediaItem found = null;
            int same = 0;
            for (MediaItem m : CatalogRepository.search(e.show ? SERIES : MOVIE, e.title)) {
                if (!m.id.startsWith("tt") || !Iptv.fold(m.title).equals(want)) continue;
                if (!year.isEmpty() && (year(m.year).isEmpty() || !near(year, year(m.year)))) continue;
                same++;
                // The very year before the one beside it: remakes come close together now and then.
                if (found == null || !year(found.year).equals(year) && year(m.year).equals(year)) found = m;
            }
            if (found != null && (!year.isEmpty() || same == 1)) {
                chosen.put(found.id, e.id());
                know(found);
                return found;
            }
        } catch (IOException | JSONException | RuntimeException unanswered) { /* the provider's own page then */ }
        MediaItem m = e.item();
        m.year = year;
        chosen.put(m.id, m.id);
        know(m);
        return m;
    }

    private Entry entry(String id) {
        final String[] f = base(id).split("-", 4);
        if (f.length < 4 || !ours(id)) return null;
        final Entry[] got = {null};
        final String head = f[2] + "\t" + f[3] + "\t";
        through(f[1], (l, s) -> { if (!l.startsWith(head)) return true; got[0] = Entry.of(l, s); return false; });
        return got[0];
    }

    /** A login's own answer about one title: "info" for a film, the whole of it (with "episodes") for a show. */
    private JSONObject info(String source, boolean show, String number) throws IOException {
        Iptv.Source s = Iptv.of(context).source(source);
        if (s == null || !Iptv.XTREAM.equals(s.kind)) return null;
        String key = source + show + number;
        JSONObject had = infos.get(key);
        if (had == null) {
            try (InputStream in = Iptv.of(context).ask(s, show ? "get_series_info&series_id=" + number : "get_vod_info&vod_id=" + number)) {
                had = new JSONObject(new String(Http.readAll(in), StandardCharsets.UTF_8));
            } catch (JSONException notSaid) { throw new IOException(notSaid); }
            infos.put(key, had);
        }
        JSONObject i = had.optJSONObject("info");
        if (show) { if (i != null) for (String k : new String[]{"releaseDate", "plot"}) try { had.put(k, i.opt(k)); } catch (JSONException never) { /* plain names */ } return had; }
        return i;
    }

    /** What is known about a title only the provider has, for its page. */
    CatalogRepository.Details details(String id) throws IOException {
        Entry e = entry(id);
        if (e == null) throw new IOException(context.getString(R.string.vod_gone));
        CatalogRepository.Details d = new CatalogRepository.Details();
        d.rating = e.rating;
        JSONObject all = info(e.source, e.show, e.number), i = all == null ? null : e.show ? all.optJSONObject("info") : all;
        if (i != null) {
            d.summary = said(i, "plot", "description");
            d.runtime = minutes(said(i, "duration", "episode_run_time"));
            d.country = said(i, "country");
            split(d.genres, said(i, "genre"));
            split(d.cast, said(i, "cast", "actors"));
            split(d.directors, said(i, "director"));
            JSONArray backs = i.optJSONArray("backdrop_path");
            d.backdropRef = web(backs != null ? backs.optString(0) : i.optString("backdrop_path"));
            String trailer = said(i, "youtube_trailer");
            d.trailerId = trailer.matches("[\\w-]{11}") ? trailer : "";
        }
        if (e.show) for (String[] ep : episodes(e)) {
            CatalogRepository.Episode one = new CatalogRepository.Episode();
            one.season = Iptv.parse(ep[0]); one.number = Iptv.parse(ep[1]); one.title = ep[2]; one.overview = ep[5]; one.thumbnail = ep[4]; one.released = "";
            one.id = e.id() + ":" + one.season + ":" + one.number;
            d.episodes.add(one);
        }
        Collections.sort(d.episodes, (x, y) -> x.season != y.season ? Integer.compare(x.season, y.season) : Integer.compare(x.number, y.number));
        return d;
    }

    private static String said(JSONObject o, String... keys) {
        for (String k : keys) { String v = o.isNull(k) ? "" : o.optString(k).trim(); if (!v.isEmpty() && !v.equals("0")) return v; }
        return "";
    }
    private static void split(List<String> into, String words) { for (String w : words.split("[,/]")) if (!w.trim().isEmpty() && into.size() < 12) into.add(w.trim()); }

    /** "01:45:10" and "105" are both 105 min. */
    static String minutes(String said) {
        Matcher m = Pattern.compile("^(\\d{1,2}):(\\d\\d)(?::\\d\\d)?$").matcher(said);
        int n = m.find() ? Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2)) : Iptv.parse(said);
        return n > 0 ? n + " min" : "";
    }

    /** A show's episodes: season, number, title, address, picture, about, and the name it is listed under. */
    private List<String[]> episodes(Entry e) throws IOException {
        final List<String[]> out = new ArrayList<>();
        Iptv.Source s = Iptv.of(context).source(e.source);
        JSONObject all = info(e.source, true, e.number);
        if (all == null || s == null) {
            final String head = "e\t" + e.number + "\t";
            through(e.source, (l, x) -> {
                if (l.startsWith(head)) { String[] f = l.split("\t", -1); if (f.length > 7) out.add(new String[]{f[2], f[3], f[4], f[7], web(f[6]), "", f[5]}); }
                return true;
            });
            return out;
        }
        // Seasons come as {"1": [...]} from most, and as a list of lists from some.
        JSONObject by = all.optJSONObject("episodes");
        JSONArray lists = all.optJSONArray("episodes");
        List<JSONArray> seasons = new ArrayList<>();
        if (by != null) for (java.util.Iterator<String> it = by.keys(); it.hasNext(); ) seasons.add(by.optJSONArray(it.next()));
        for (int n = 0; lists != null && n < lists.length(); n++) seasons.add(lists.optJSONArray(n));
        for (JSONArray season : seasons) for (int n = 0; season != null && n < season.length(); n++) {
            JSONObject o = season.optJSONObject(n);
            if (o == null || o.optString("id").isEmpty()) continue;
            JSONObject i = o.optJSONObject("info");
            String raw = said(o, "title"), kind = said(o, "container_extension");
            String[] own = episode(raw);
            out.add(new String[]{o.optString("season", "1"), o.optString("episode_num"), own == null ? raw : own[3], address(s, "series", o.optString("id"), kind.isEmpty() ? "mp4" : kind),
                    i == null ? "" : web(said(i, "movie_image", "cover_big")), i == null ? "" : said(i, "plot"), raw});
        }
        return out;
    }

    private static String address(Iptv.Source s, String kind, String number, String extension) {
        return s.server() + "/" + kind + "/" + Iptv.enc(s.user) + "/" + Iptv.enc(s.pass) + "/" + number + "." + extension;
    }

    // ------------------------------------------------------------ playing

    static final int FIRST_FEW = 8;

    /**
     * The provider's copies of a film or an episode. A title of its own is asked for by number;
     * any other is found by its name and year.
     */
    List<Addons.Stream> streams(String type, String id) {
        List<Addons.Stream> out = new ArrayList<>();
        if (!on()) return out;
        final boolean show = SERIES.equals(type);
        String at = base(id), mine = chosen.get(at);
        List<Entry> found = new ArrayList<>();
        Entry picked = ours(at) ? entry(at) : mine == null ? null : entry(mine);
        if (picked != null) found.add(picked);
        if (!ours(at)) {
            String[] n = names.get(at);
            if (n == null) n = lookUp(type, at);
            if (n != null) {
                final String want = Iptv.fold(n[0]), year = n[1], dated = want + " " + year;
                final char kind = show ? 's' : 'm';
                final Map<String, Boolean> shut = new HashMap<>();
                final String had = picked == null ? "" : picked.id();
                for (Iptv.Source s : Iptv.of(context).sources()) through(s.id, (l, src) -> {
                    if (l.charAt(0) != kind) return true;
                    String name = part(l, 2);
                    if (!name.equals(want) && (year.isEmpty() || !name.equals(dated)) || !near(year, part(l, 3)) || shut(shut, part(l, 6))) return true;
                    Entry e = Entry.of(l, src);
                    if (e != null && !e.id().equals(had)) found.add(e);
                    return found.size() < FIRST_FEW;
                });
            }
        }
        int[] numbers = CatalogRepository.numbered(id);
        for (Entry e : found) {
            Iptv.Source s = Iptv.of(context).source(e.source);
            if (s == null) continue;
            if (!e.show) {
                String url = Iptv.XTREAM.equals(s.kind) ? address(s, "movie", e.number, e.at) : e.at;
                out.add(stream(s, e, url, e.raw));
            } else if (numbers != null) {
                try {
                    for (String[] ep : episodes(e)) if (Iptv.parse(ep[0]) == numbers[0] && Iptv.parse(ep[1]) == numbers[1]) out.add(stream(s, e, ep[3], ep[6].isEmpty() ? e.raw : ep[6]));
                } catch (IOException | RuntimeException notAnswered) { /* the other playlists may */ }
            }
        }
        return out;
    }

    private static Addons.Stream stream(Iptv.Source s, Entry e, String url, String raw) {
        Addons.Stream one = new Addons.Stream();
        one.addon = Addons.IPTV;
        one.name = s.name;
        one.title = raw + (e.group.isEmpty() ? "" : "\n" + e.group);
        one.url = url;
        one.bingeGroup = "iptv|" + s.id;
        return one;
    }

    private String[] lookUp(String type, String id) {
        if (!id.startsWith("tt")) return null;
        try {
            String[] n = CatalogRepository.nameOf(type, id);
            if (n != null) names.put(id, n);
            return n;
        } catch (IOException | JSONException | RuntimeException unknown) { return null; }
    }
}
