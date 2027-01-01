package com.zgenmedia.tvhome;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Xml;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * What is on the viewer's own channels: the guide each playlist comes with, read once every
 * few hours and kept small.
 *
 * A provider's guide can be hundreds of MB for thousands of channels over two weeks. Only the
 * hours around now are wanted (a little behind, half a day ahead), and only for channels in
 * the playlist, so the file is read as it downloads and never kept whole. What is kept is one
 * line per show, per playlist, next to the playlist's channels.
 *
 * Channels are matched to the guide by the id the playlist gives them (tvg-id, or Xtream's
 * epg_channel_id), and failing that by name, with country prefixes like "CA:" left off.
 */
final class LiveGuide {
    static final class Show {
        String title = "", about = "";
        long start, end;
        /** Marked new, or live, in the guide. */
        boolean fresh, live;
        /** Which episode, when the guide numbers it; zero when it doesn't. */
        int season, episode;
        /** The year it was made, when the guide says. */
        String year = "";
        /** The episode's own name, when the guide gives one. */
        String part = "";
        /** The guide files it as a film. */
        boolean film;
        /** News, sport and the like: never a title the catalog would know, so not for the watched history. */
        boolean skip;
        /** Sport, as the guide files it. */
        boolean sport;

        boolean on(long t) { return start <= t && t < end; }

        /** Older kept guides stop after the sixth field; the rest was added later and is read only when there. */
        String line() {
            return start + "\t" + end + "\t" + clean(title) + "\t" + clean(about) + "\t" + (fresh ? "n" : "") + (live ? "l" : "")
                    + "\t" + season + "\t" + episode + "\t" + clean(year) + "\t" + (film ? "f" : "") + (skip ? "s" : "") + (sport ? "p" : "") + "\t" + clean(part);
        }
    }

    static final long MINUTE = 60_000L, HOUR = 60 * MINUTE;
    /** A guide younger than this isn't fetched again. */
    static final long FRESH_FOR = 6 * HOUR;
    private static final long KEEP_BEHIND = 3 * HOUR, KEEP_AHEAD = 14 * HOUR;
    private static final int ABOUT_MAX = 420;
    private static final long TOO_BIG = 700L * 1024 * 1024;

    private static LiveGuide shared;
    private final Context context;
    private final File dir;
    private final Map<String, List<Show>> byChannel = new HashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean readFiles;
    private boolean busy;
    private final List<Runnable> waiting = new ArrayList<>();

    static synchronized LiveGuide of(Context c) {
        if (shared == null) shared = new LiveGuide(c.getApplicationContext());
        return shared;
    }

    static synchronized void forget() { shared = null; }

    private LiveGuide(Context c) {
        context = c;
        dir = new File(c.getFilesDir(), "iptv");
    }

    File file(String sourceId) { return new File(dir, sourceId + ".guide.tsv"); }

    // ------------------------------------------------------------------ asking

    /** Every show known for a channel, in order. Empty when its playlist has no guide (or it hasn't come yet). */
    /** True when one of the teams plays: every word of its name is in the programme's. */
    static boolean plays(Show s, List<String> teams) {
        String said = " " + Iptv.fold(s.title + " " + s.part + " " + s.about) + " ";
        for (String t : teams) {
            boolean all = true;
            for (String w : Iptv.fold(t).split(" ")) all &= said.contains(" " + w + " ");
            if (all) return true;
        }
        return false;
    }

    synchronized List<Show> shows(String channelKey) {
        if (!readFiles) readAll();
        List<Show> s = byChannel.get(channelKey);
        return s == null ? Collections.emptyList() : s;
    }

    /** On now, or null. */
    Show at(String channelKey, long t) {
        for (Show s : shows(channelKey)) if (s.on(t)) return s;
        return null;
    }

    /** The first show starting after this one ends (or after now, with no show on now). */
    Show after(String channelKey, long t) {
        Show now = at(channelKey, t);
        long from = now == null ? t : now.end;
        for (Show s : shows(channelKey)) if (s.start >= from) return s;
        return null;
    }

    /** Fetching a guide now. */
    synchronized boolean busy() { return busy; }

    synchronized boolean any() {
        if (!readFiles) readAll();
        return !byChannel.isEmpty();
    }

    // ------------------------------------------------------------------ fetching

    /**
     * Fetches the guide of every playlist that has one and isn't fresh, in the background.
     * {@code done} runs on the main thread once the guides are in (straight away when nothing
     * needed fetching). A failure leaves the last good guide in place.
     */
    void refresh(Runnable done) {
        synchronized (this) {
            if (done != null) waiting.add(done);
            if (busy) return;
            busy = true;
        }
        new Thread(() -> {
            boolean changed = false;
            for (Iptv.Source s : Iptv.of(context).sources()) {
                String address = s.guideUrl();
                // A playlist that names no guide reads the one set in Settings › TV guide, if there is one.
                if (address.isEmpty()) address = new Prefs(context).epgUrl().trim();
                File f = file(s.id);
                if (address.isEmpty() || (f.exists() && System.currentTimeMillis() - f.lastModified() < new LiveSet(context).num("guideEvery") * HOUR)) continue;
                try {
                    fetch(s, address, f);
                    changed = true;
                } catch (IOException | XmlPullParserException | RuntimeException failed) {
                    // The old guide (if any) stays; the next look tries again.
                    android.util.Log.w("PhoneTV", "guide for " + s.where() + ": " + failed);
                }
            }
            List<Runnable> run;
            synchronized (LiveGuide.this) {
                if (changed) readAll();
                busy = false;
                run = new ArrayList<>(waiting);
                waiting.clear();
            }
            for (Runnable r : run) main.post(r);
        }, "phonetv-live-guide").start();
    }

    /** Fetches every guide again now, fresh or not. */
    void again(Runnable done) {
        for (Iptv.Source s : Iptv.of(context).sources()) {
            File f = file(s.id);
            // Its age is what says it is fresh. The guide itself stays in use until the new one is in.
            if (f.exists() && !f.setLastModified(1)) android.util.Log.w("PhoneTV", "couldn't age " + f);
        }
        refresh(done);
    }

    /** Throws away every guide on the device. */
    synchronized void clear() {
        for (Iptv.Source s : Iptv.of(context).sources()) {
            //noinspection ResultOfMethodCallIgnored
            file(s.id).delete();
        }
        byChannel.clear();
    }

    /** When the oldest guide in use was fetched; 0 with none. */
    long fetchedAt() {
        long t = 0;
        for (Iptv.Source s : Iptv.of(context).sources()) {
            long f = file(s.id).lastModified();
            if (f > 1 && (t == 0 || f < t)) t = f;
        }
        return t;
    }

    /** The guide's file goes with its playlist. (Not locked: the playlists call this while holding their own.) */
    void drop(String sourceId) {
        //noinspection ResultOfMethodCallIgnored
        file(sourceId).delete();
        readFiles = false;
    }

    private void fetch(Iptv.Source s, String address, File into) throws IOException, XmlPullParserException {
        HttpURLConnection http = null;
        String next = address;
        try {
            for (int hop = 0; hop < 5; hop++) {
                http = (HttpURLConnection) new URL(next).openConnection();
                http.setConnectTimeout(20_000);
                http.setReadTimeout(60_000);
                http.setInstanceFollowRedirects(false);
                http.setRequestProperty("User-Agent", Http.USER_AGENT);
                int code = http.getResponseCode();
                if (code / 100 == 3 && http.getHeaderField("Location") != null) {
                    next = new URL(new URL(next), http.getHeaderField("Location")).toString();
                    http.disconnect();
                    continue;
                }
                if (code != 200) throw new IOException("the guide's server answered " + code);
                break;
            }
            try (InputStream in = opened(new Capped(http.getInputStream(), TOO_BIG))) {
                write(read(in, Iptv.of(context).channels(s.id), s.shiftMinutes * MINUTE, System.currentTimeMillis(), new LiveSet(context).num("past")), into);
            }
        } finally {
            if (http != null) http.disconnect();
        }
    }

    /** Guides are often gzipped whatever the address says; the first two bytes tell. */
    static InputStream opened(InputStream raw) throws IOException {
        BufferedInputStream in = new BufferedInputStream(raw, 64 * 1024);
        in.mark(2);
        int a = in.read(), b = in.read();
        in.reset();
        return a == 0x1f && b == 0x8b ? new GZIPInputStream(in, 64 * 1024) : in;
    }

    // ------------------------------------------------------------------ reading XMLTV

    /**
     * Reads an XMLTV guide as it streams in, keeping the shows around {@code now} on the
     * playlist's channels.
     *
     * @return channel key to its shows, in order
     */
    static Map<String, List<Show>> read(InputStream in, List<Iptv.Channel> channels, long shiftMs, long now) throws IOException, XmlPullParserException {
        return read(in, channels, shiftMs, now, 0);
    }

    /** As above, going back this many more days on the channels that can be watched after the fact. */
    static Map<String, List<Show>> read(InputStream in, List<Iptv.Channel> channels, long shiftMs, long now, int past) throws IOException, XmlPullParserException {
        java.util.Set<String> keeps = new java.util.HashSet<>();
        for (Iptv.Channel c : channels) if (c.archiveDays > 0) keeps.add(c.key);
        Map<String, List<String>> byId = new HashMap<>(), byName = new HashMap<>();
        for (Iptv.Channel c : channels) {
            if (!c.tvgId.isEmpty()) put(byId, c.tvgId.trim().toLowerCase(Locale.ROOT), c.key);
            put(byName, plainName(c.name), c.key);
        }
        Map<String, List<String>> guideIds = new HashMap<>(); // the guide's channel id to the playlist's keys
        Map<String, List<Show>> out = new HashMap<>();
        XmlPullParser x = Xml.newPullParser();
        x.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        x.setInput(in, null);
        long from = now - KEEP_BEHIND, to = now + KEEP_AHEAD;
        for (int e = x.getEventType(); e != XmlPullParser.END_DOCUMENT; e = x.next()) {
            if (e != XmlPullParser.START_TAG) continue;
            if ("channel".equals(x.getName())) {
                String id = nz(x.getAttributeValue(null, "id"));
                List<String> keys = new ArrayList<>();
                List<String> named = byId.get(id.trim().toLowerCase(Locale.ROOT));
                if (named != null) keys.addAll(named);
                int depth = x.getDepth();
                while ((e = x.next()) != XmlPullParser.END_DOCUMENT && !(e == XmlPullParser.END_TAG && x.getDepth() == depth)) {
                    if (e == XmlPullParser.START_TAG && "display-name".equals(x.getName()) && keys.isEmpty()) {
                        List<String> byTitle = byName.get(plainName(x.nextText()));
                        if (byTitle != null) keys.addAll(byTitle);
                    }
                }
                if (!keys.isEmpty()) guideIds.put(id, keys);
            } else if ("programme".equals(x.getName())) {
                String channel = nz(x.getAttributeValue(null, "channel"));
                List<String> keys = guideIds.get(channel);
                if (keys == null) keys = byId.get(channel.trim().toLowerCase(Locale.ROOT)); // a guide with no channel list
                long start = Epg.time(nz(x.getAttributeValue(null, "start"))) + shiftMs;
                long end = Epg.time(nz(x.getAttributeValue(null, "stop"))) + shiftMs;
                if (keys == null || start <= 0 || end <= start || end < from - past * 24 * HOUR || start > to) { skip(x); continue; }
                if (end < from) {
                    // Over a while ago: only worth keeping where the provider keeps the show itself.
                    List<String> able = new ArrayList<>();
                    for (String k : keys) if (keeps.contains(k)) able.add(k);
                    if (able.isEmpty()) { skip(x); continue; }
                    keys = able;
                }
                Show s = new Show();
                s.start = start;
                s.end = end;
                int depth = x.getDepth();
                while ((e = x.next()) != XmlPullParser.END_DOCUMENT && !(e == XmlPullParser.END_TAG && x.getDepth() == depth)) {
                    if (e != XmlPullParser.START_TAG) continue;
                    switch (x.getName()) {
                        case "title": if (s.title.isEmpty()) s.title = x.nextText().trim(); break;
                        case "desc": if (s.about.isEmpty()) s.about = x.nextText().trim(); break;
                        case "sub-title": if (s.part.isEmpty()) s.part = x.nextText().trim(); break;
                        case "new": case "premiere": s.fresh = true; break;
                        case "live": s.live = true; break;
                        case "date": {
                            String d = x.nextText().trim();
                            if (d.length() >= 4 && d.substring(0, 4).matches("\\d{4}")) s.year = d.substring(0, 4);
                            break;
                        }
                        case "category": {
                            String c = x.nextText().toLowerCase(Locale.ROOT);
                            if (c.contains("movie") || c.contains("film") || c.contains("cine")) s.film = true;
                            if (c.contains("news") || c.contains("sport") || c.contains("weather")) s.skip = true;
                            if (c.contains("sport") || c.contains("football") || c.contains("soccer") || c.contains("basketball") || c.contains("hockey") || c.contains("baseball")) s.sport = true;
                            break;
                        }
                        case "episode-num": readEpisode(nz(x.getAttributeValue(null, "system")), x.nextText().trim(), s); break;
                        default: break;
                    }
                }
                // Many guides have no episode tag and write "S5 E7" into the episode's name, the title or the text about it.
                if (s.season <= 0 || s.episode <= 0) {
                    int[] n = episodeIn(s.part);
                    if (n == null) n = episodeIn(s.title);
                    if (n == null) n = episodeIn(s.about);
                    if (n != null) { s.season = n[0]; s.episode = n[1]; }
                }
                if (s.season > 0 || s.episode > 0) s.film = false;
                if (s.about.length() > ABOUT_MAX) s.about = s.about.substring(0, ABOUT_MAX - 1).trim() + "…";
                for (String k : keys) {
                    List<Show> list = out.get(k);
                    if (list == null) out.put(k, list = new ArrayList<>());
                    list.add(s);
                }
            }
        }
        for (List<Show> list : out.values()) Collections.sort(list, (a, b) -> Long.compare(a.start, b.start));
        return out;
    }

    /** "1.3." in the xmltv_ns numbering (which counts from zero) or "S02E04" as shown on screen. */
    private static void readEpisode(String system, String text, Show s) {
        try {
            if (system.equals("xmltv_ns")) {
                String[] parts = text.split("\\.", -1);
                if (parts.length >= 2 && !parts[0].trim().isEmpty() && !parts[1].trim().isEmpty()) {
                    s.season = Integer.parseInt(parts[0].trim().split("/")[0].trim()) + 1;
                    s.episode = Integer.parseInt(parts[1].trim().split("/")[0].trim()) + 1;
                }
            } else if (s.season == 0) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("[Ss](\\d{1,3})\\s*[Ee](\\d{1,4})").matcher(text);
                if (m.find()) { s.season = Integer.parseInt(m.group(1)); s.episode = Integer.parseInt(m.group(2)); }
            }
        } catch (NumberFormatException odd) { /* left unnumbered */ }
    }

    private static final java.util.regex.Pattern NUMBERED = java.util.regex.Pattern.compile(
            "(?i)\\bS(?:eason|eries)?\\s*(\\d{1,2})\\s*[,:.\\-]?\\s*E(?:p(?:isode)?)?\\.?\\s*(\\d{1,3})\\b|\\b(\\d{1,2})x(\\d{2,3})\\b");

    /**
     * The season and episode written out in a piece of text, however the guide puts it:
     * "S05E07", "S5 E7", "S5:E7", "Season 5, Episode 7", "Series 5 Ep. 7", "5x07".
     *
     * @return {season, episode}, or null when the text doesn't say
     */
    static int[] episodeIn(String text) {
        if (text == null || text.isEmpty()) return null;
        java.util.regex.Matcher m = NUMBERED.matcher(text);
        if (!m.find()) return null;
        try {
            int season = Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(3)), episode = Integer.parseInt(m.group(2) != null ? m.group(2) : m.group(4));
            return season > 0 && episode > 0 ? new int[]{season, episode} : null;
        } catch (NumberFormatException odd) {
            return null;
        }
    }

    /** A title with any "S5 E7" taken out of it, for looking the show up by name. */
    static String withoutEpisode(String title) {
        String t = NUMBERED.matcher(nz(title)).replaceAll(" ").replaceAll("[\\s\\-:|(\\[]+$", "").replaceAll("\\s+", " ").trim();
        return t.isEmpty() ? nz(title).trim() : t;
    }

    private static void skip(XmlPullParser x) throws IOException, XmlPullParserException {
        int depth = 1;
        while (depth > 0) {
            int e = x.next();
            if (e == XmlPullParser.END_DOCUMENT) return;
            if (e == XmlPullParser.START_TAG) depth++;
            else if (e == XmlPullParser.END_TAG) depth--;
        }
    }

    /** "CA: Cottage Life HD" and "Cottage Life" are the same channel to a guide. */
    static String plainName(String name) {
        String n = nz(name).replaceFirst("^\\s*[A-Za-z]{2,3}\\s*[:|\\-]\\s*", "");
        n = Iptv.fold(n).replaceAll("\\b(hd|fhd|uhd|sd|4k|hevc|h265|backup|east|feed)\\b", " ");
        return n.replaceAll("\\s+", " ").trim();
    }

    private static void put(Map<String, List<String>> m, String k, String v) {
        if (k.isEmpty()) return;
        List<String> list = m.get(k);
        if (list == null) m.put(k, list = new ArrayList<>());
        list.add(v);
    }

    // ------------------------------------------------------------------ keeping

    private static void write(Map<String, List<Show>> shows, File into) throws IOException {
        //noinspection ResultOfMethodCallIgnored
        into.getParentFile().mkdirs();
        File part = new File(into.getPath() + ".part");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(part), StandardCharsets.UTF_8)) {
            for (Map.Entry<String, List<Show>> e : shows.entrySet()) {
                for (Show s : e.getValue()) w.write(e.getKey() + "\t" + s.line() + "\n");
            }
        }
        if (!part.renameTo(into) && !(into.delete() && part.renameTo(into))) { //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("couldn't keep the guide");
        }
    }

    /** Reads every playlist's kept guide into memory, dropping what has already ended a while ago. */
    private synchronized void readAll() {
        readFiles = true;
        byChannel.clear();
        long from = System.currentTimeMillis() - KEEP_BEHIND - new LiveSet(context).num("past") * 24 * HOUR;
        for (Iptv.Source src : Iptv.of(context).sources()) {
            File f = file(src.id);
            if (!f.exists()) continue;
            try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                for (String line = in.readLine(); line != null; line = in.readLine()) {
                    String[] p = line.split("\t", -1);
                    if (p.length < 6) continue;
                    Show s = new Show();
                    try { s.start = Long.parseLong(p[1]); s.end = Long.parseLong(p[2]); } catch (NumberFormatException bad) { continue; }
                    if (s.end < from) continue;
                    s.title = p[3];
                    s.about = p[4];
                    s.fresh = p[5].contains("n");
                    s.live = p[5].contains("l");
                    if (p.length >= 10) {
                        try { s.season = Integer.parseInt(p[6]); s.episode = Integer.parseInt(p[7]); } catch (NumberFormatException bad) { s.season = s.episode = 0; }
                        s.year = p[8];
                        s.film = p[9].contains("f");
                        s.skip = p[9].contains("s");
                        s.sport = p[9].contains("p");
                        if (p.length >= 11) s.part = p[10];
                    }
                    List<Show> list = byChannel.get(p[0]);
                    if (list == null) byChannel.put(p[0], list = new ArrayList<>());
                    list.add(s);
                }
            } catch (IOException unreadable) {
                // Fetched again next time.
            }
        }
        for (List<Show> list : byChannel.values()) tidy(list);
    }

    /**
     * Puts one channel's shows in order with none on top of another. Guides often list a show
     * twice, or let one run past the start of the next, and the grid then drew both names in
     * the same place. The later start wins, as it does on air; of two starting together the
     * one that says more about itself is kept.
     */
    static void tidy(List<Show> list) {
        Collections.sort(list, (a, b) -> Long.compare(a.start, b.start));
        List<Show> kept = new ArrayList<>(list.size());
        for (Show s : list) {
            if (s.end <= s.start) continue;
            Show last = kept.isEmpty() ? null : kept.get(kept.size() - 1);
            if (last != null && s.start < last.end) {
                boolean again = s.end <= last.end && s.title.equalsIgnoreCase(last.title); // the same show, listed inside itself
                if (again) { if (last.about.isEmpty()) last.about = s.about; continue; }
                if (s.start - last.start < 60_000L) {
                    if (s.about.length() > last.about.length()) kept.set(kept.size() - 1, s);
                    // Whichever stays ends where the longer one did, so no gap opens up behind it.
                    kept.get(kept.size() - 1).end = Math.max(s.end, last.end);
                    continue;
                }
                last.end = s.start;
            }
            kept.add(s);
        }
        list.clear();
        list.addAll(kept);
    }

    private static String clean(String s) { return nz(s).replace('\t', ' ').replace('\n', ' ').replace('\r', ' '); }

    private static String nz(String s) { return s == null ? "" : s; }

    /** Stops reading a guide that turns out far bigger than any sane one. */
    private static final class Capped extends java.io.FilterInputStream {
        private final long max;
        private long read;

        Capped(InputStream in, long max) { super(in); this.max = max; }

        @Override public int read() throws IOException {
            int b = super.read();
            if (b >= 0 && ++read > max) throw new IOException("the guide is too large");
            return b;
        }

        @Override public int read(byte[] buf, int off, int len) throws IOException {
            int n = super.read(buf, off, len);
            if (n > 0 && (read += n) > max) throw new IOException("the guide is too large");
            return n;
        }
    }
}
