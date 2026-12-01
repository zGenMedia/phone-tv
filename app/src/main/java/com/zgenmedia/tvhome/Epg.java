package com.zgenmedia.tvhome;

import android.content.Context;
import android.util.Xml;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;

/**
 * The viewer's own TV guide: what is on their channels now and for the rest of the day.
 *
 * It is read from an XMLTV address, the same one an IPTV app is given. IPTV apps keep
 * their guides to themselves, so the address is typed in once, in Settings.
 *
 * A guide can list ten thousand channels for a fortnight and run past a hundred
 * megabytes. Very little of that is wanted here, so it is read as a stream and only two
 * things are kept: everything on the viewer's favourite channels, and the films on the
 * group of channels they chose to look through, both for the hours just ahead. The file
 * as downloaded is kept too, so changing those choices re-reads it rather than fetching
 * it again.
 */
final class Epg {
    static final class Channel {
        String id, name, icon = "";
    }

    static final class Show {
        String channel, title, icon = "", year = "";
        /** The catalog's id for a film, when its name was found there; gives it artwork and an "about" page. */
        String imdb = "";
        long start, end;
        boolean film;
        /** On one of the channels the viewer chose to look through for films (not merely a favourite or a Channels network). */
        boolean searched;
        /** Which episode, when the guide numbers it; zero when it doesn't. */
        int season, episode;
        /** Only while reading: the guide gave no category, so its length will have to decide. */
        boolean unlabelled;

        boolean onAt(long t) { return start <= t && t < end; }
    }

    static final class Guide {
        long fetchedAt;
        final List<Channel> channels = new ArrayList<>();
        final List<Show> shows = new ArrayList<>(); // in start order
        private final Map<String, Channel> byId = new HashMap<>();
        /** How many channels the whole guide lists, and the countries among them; kept so the home screen's small copy can still say. */
        int channelCount;
        List<String> countryList = new ArrayList<>();

        Channel channel(String id) { return byId.get(id); }

        /** What a channel is showing at a moment, or null when the guide has a gap there. */
        Show on(String channelId, long at) {
            for (Show s : shows) if (s.channel.equals(channelId) && s.onAt(at)) return s;
            return null;
        }

        /** What follows a show on its channel. */
        Show after(Show now) {
            for (Show s : shows) if (s.channel.equals(now.channel) && s.start >= now.end) return s;
            return null;
        }

        /**
         * Films that are on, or start within {@code aheadMs}: the ones on now first, then by
         * start time. A film shown on several feeds of one network (East, West, HD) is listed
         * once, at its earliest showing.
         */
        List<Show> films(long at, long aheadMs, int limit) {
            List<Show> out = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (Show s : shows) {
                if (!s.film || !s.searched || s.end <= at || s.start > at + aheadMs) continue;
                // Joined in its last ten minutes, a film is just its credits.
                if (s.onAt(at) && s.end - at < 10 * MINUTE) continue;
                if (!seen.add(s.title.toLowerCase(Locale.ROOT))) continue;
                out.add(s);
                if (out.size() >= limit) break;
            }
            return out;
        }

        /** Country endings found among the channel ids ("uk", "ca"), most channels first: the other groups on offer. */
        private List<String> countCountries() {
            final Map<String, Integer> counts = new HashMap<>();
            for (Channel c : channels) {
                String end = ending(c.id);
                if (!end.isEmpty()) counts.put(end, counts.containsKey(end) ? counts.get(end) + 1 : 1);
            }
            List<String> out = new ArrayList<>(counts.keySet());
            Collections.sort(out, (x, y) -> counts.get(y) - counts.get(x));
            return out.size() > 12 ? new ArrayList<>(out.subList(0, 12)) : out;
        }

        List<String> countries() { return countryList; }

        /**
         * The little of a guide the home screen draws from: the favourite channels with
         * their day, and the films on the channels being looked through. A few hundred
         * lines where the whole guide is tens of thousands, so it loads in an instant.
         */
        Guide forHome(Set<String> favourites) {
            Guide small = new Guide();
            small.fetchedAt = fetchedAt;
            small.channelCount = channelCount;
            small.countryList = countryList;
            for (Show s : shows) {
                if (!favourites.contains(s.channel) && !(s.film && s.searched)) continue;
                small.shows.add(s);
                Channel c = byId.get(s.channel);
                if (c != null && small.byId.put(c.id, c) == null) small.channels.add(c);
            }
            for (String id : favourites) {
                Channel c = byId.get(id);
                if (c != null && small.byId.put(c.id, c) == null) small.channels.add(c); // a favourite with nothing listed still has its card
            }
            return small;
        }
    }

    /** Groups of channels to look through for films. Anything else is a country ending, as in "uk". */
    static final String GROUP_US_MAJOR = "us", GROUP_ALL = "all";
    static final int FAVOURITES = 5;

    static final long MINUTE = 60_000L, HOUR = 60 * MINUTE;
    /** A guide older than this is fetched again. */
    static final long FRESH_FOR = 6 * HOUR;
    /** How far ahead of now is kept. Whatever is on now is kept however long ago it began. */
    private static final long KEEP_AHEAD = 18 * HOUR;
    private static final long TOO_BIG = 600L * 1024 * 1024;

    /**
     * The networks most US line-ups carry that show films or scripted series, as guides
     * usually spell them once feed and picture-quality tags are stripped (see {@link #plain}).
     */
    private static final Set<String> US_MAJOR = new HashSet<>(java.util.Arrays.asList(
            "hbo", "hbo 2", "hbo family", "hbo signature", "hbo comedy", "hbo zone", "hbo latino",
            "cinemax", "moremax", "actionmax", "5starmax", "thrillermax", "moviemax",
            "showtime", "showtime 2", "showtime extreme", "showtime showcase", "showtime next", "showtime women", "paramount with showtime",
            "starz", "starz encore", "starz cinema", "starz edge", "starz comedy", "starz kids family", "starz encore action", "starz encore classic",
            "mgm", "mgm plus", "epix", "epix 2", "the movie channel", "tmc", "flix", "hdnet movies", "sony movies", "sony movie channel",
            "amc", "tnt", "tbs", "fx", "fxx", "fxm", "fx movie channel", "usa", "usa network", "syfy", "paramount network",
            "tcm", "turner classic movies", "ifc", "sundancetv", "sundance tv", "freeform", "lifetime", "lmn", "lifetime movies", "lifetime movie network",
            "hallmark", "hallmark channel", "hallmark movies mysteries", "hallmark mystery", "hallmark family",
            "bet", "bet her", "comedy central", "a e", "ae", "bravo", "e", "tv one", "own", "we tv", "oxygen", "pop", "reelz", "ovation",
            "abc", "nbc", "cbs", "fox", "the cw", "cw", "ion", "ion television", "pbs", "mytv", "grit", "gettv", "bounce", "bounce tv",
            "disney channel", "disney xd", "disney junior", "cartoon network", "nickelodeon", "nick", "mtv", "vh1", "tru tv", "trutv"));

    private static Guide loaded; // the parsed guide, kept between screens

    private Epg() {}

    // ------------------------------------------------------------ on disk

    private static File raw(Context c) { return new File(c.getFilesDir(), "guide.xmltv"); }
    private static File kept(Context c) { return new File(c.getFilesDir(), "guide.json"); }
    private static File keptWhole(Context c) { return new File(c.getFilesDir(), "guide-all.json"); }

    private static Guide whole; // every channel, and the day on the networks Channels carries; only loaded when something asks

    /**
     * What the home screen needs of the guide (see {@link Guide#forHome}), or null when no
     * guide has been read. Small enough to read wherever it's asked for.
     */
    static synchronized Guide saved(Context c) {
        if (loaded == null) loaded = read(kept(c));
        return loaded;
    }

    /**
     * The whole guide as last read: every channel, for picking favourites, and the day on
     * the networks the Channels tab carries. Large; ask for it off the main thread.
     */
    static synchronized Guide everything(Context c) {
        if (whole == null) whole = read(keptWhole(c));
        return whole;
    }

    private static Guide read(File f) {
        if (!f.exists()) return null;
        try { return fromJson(new JSONObject(new String(Http.readAll(new FileInputStream(f)), StandardCharsets.UTF_8))); }
        catch (IOException | JSONException damaged) { return null; }
    }

    private static void write(File f, Guide g) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f)) { out.write(toJson(g).toString().getBytes(StandardCharsets.UTF_8)); }
        catch (JSONException e) { throw new IOException(e); }
    }

    static boolean stale(Guide g) {
        if (g == null) return true;
        if (relearn) { relearn = false; return true; }
        long now = System.currentTimeMillis();
        if (now - g.fetchedAt > FRESH_FOR) return true;
        // Fresh by the clock but nearly run out: the download only covered a few hours.
        return !g.shows.isEmpty() && g.shows.get(g.shows.size() - 1).end < now + 2 * HOUR;
    }

    /** Forgets the guide entirely: the address was removed. */
    static synchronized void forget(Context c) {
        loaded = null;
        whole = null;
        for (File f : new File[]{raw(c), kept(c), keptWhole(c)}) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /**
     * Reads the guide afresh. Blocking, and for a large guide on a small box it can take
     * the better part of a minute.
     *
     * @param download fetch the address again; false re-reads the copy already here, which
     *                 is all a change of favourites or group needs
     */
    static Guide refresh(Context c, Prefs prefs, boolean download) throws IOException {
        String address = prefs.epgUrl();
        if (address.isEmpty()) throw new IOException("no guide address");
        File file = raw(c);
        long fetched = file.lastModified();
        if (download || !file.exists()) {
            fetch(address, file);
            fetched = System.currentTimeMillis();
        }
        Set<String> favourites = new HashSet<>(prefs.epgFavourites());
        Guide g;
        try (InputStream in = open(file)) {
            g = parse(in, System.currentTimeMillis(), prefs.epgGroup(), favourites);
        } catch (XmlPullParserException notXmltv) {
            throw new IOException("that address isn't an XMLTV guide");
        }
        if (g.channels.isEmpty()) throw new IOException("the guide lists no channels");
        g.fetchedAt = fetched;
        nameFilms(g);
        artForFavourites(c, g, favourites);
        Guide home = g.forHome(favourites);
        write(keptWhole(c), g);
        write(kept(c), home);
        synchronized (Epg.class) { whole = g; loaded = home; }
        return home;
    }

    /**
     * A favourite channel's card shows the artwork of what's on, so the next few hours on
     * those channels are looked up in the catalog by name. Names once looked up are kept,
     * and most of a channel's day repeats, so this is quick after the first time.
     */
    private static void artForFavourites(Context c, Guide g, Set<String> favourites) {
        long now = System.currentTimeMillis();
        int[] budget = {40};
        for (Show s : g.shows) {
            if (!favourites.contains(s.channel) || s.end <= now || s.start > now + 6 * HOUR || s.imdb.startsWith("tt")) continue;
            s.imdb = lookUp(c, s, budget);
        }
    }

    private static void fetch(String address, File into) throws IOException {
        File part = new File(into.getPath() + ".part");
        HttpURLConnection http = null;
        String next = address;
        try {
            for (int hop = 0; hop < 5; hop++) {
                http = (HttpURLConnection) new URL(next).openConnection();
                http.setConnectTimeout(20_000);
                http.setReadTimeout(40_000);
                http.setInstanceFollowRedirects(false); // followed by hand, so http → https moves are allowed
                http.setRequestProperty("User-Agent", "PhoneTV");
                int code = http.getResponseCode();
                if (code / 100 == 3 && http.getHeaderField("Location") != null) {
                    next = new URL(new URL(next), http.getHeaderField("Location")).toString();
                    http.disconnect();
                    continue;
                }
                if (code != 200) throw new IOException("the guide's server answered " + code);
                break;
            }
            try (InputStream in = http.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[64 * 1024];
                long total = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if ((total += n) > TOO_BIG) throw new IOException("the guide is too large to keep");
                }
            }
            if (!part.renameTo(into)) throw new IOException("couldn't save the guide");
        } finally {
            if (http != null) http.disconnect();
            //noinspection ResultOfMethodCallIgnored
            part.delete();
        }
    }

    /** Guides are usually served gzipped, whatever the address ends in; the first two bytes say. */
    private static InputStream open(File f) throws IOException {
        BufferedInputStream in = new BufferedInputStream(new FileInputStream(f), 64 * 1024);
        in.mark(2);
        int a = in.read(), b = in.read();
        in.reset();
        return a == 0x1f && b == 0x8b ? new GZIPInputStream(in, 64 * 1024) : in;
    }

    // ------------------------------------------------------------ reading XMLTV

    /**
     * @param favourites channel ids whose every show is kept
     * @param group      the channels whose films are kept
     */
    static Guide parse(InputStream in, long now, String group, Set<String> favourites) throws IOException, XmlPullParserException {
        Guide g = new Guide();
        Set<String> searched = new HashSet<>(); // channels in the chosen group
        // The networks Phone TV's Channels tab carries: their whole day is kept, so that tab can follow it.
        Set<String> wantedNames = Channels.networkNames(), networks = new HashSet<>(), named = new HashSet<>();
        long until = now + KEEP_AHEAD;
        Elements file = new Elements(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        for (String element = file.next(); element != null; element = file.next()) {
            if (element.startsWith("<channel")) {
                Channel c = readChannel(parser(element));
                if (c.id.isEmpty() || g.byId.containsKey(c.id)) continue;
                g.channels.add(c);
                g.byId.put(c.id, c);
                if (inGroup(c, group)) searched.add(c.id);
                // One feed per network is enough, and the first listed is nearly always the main (East) one.
                String network = plain(c.name);
                if (wantedNames.contains(network) && named.add(network)) networks.add(c.id);
                continue;
            }
            // A programme. Nearly all of them are on channels nobody asked about or days away, and
            // those are dropped on the strength of three attributes, without being read as XML at all.
            // That is what makes a hundred-megabyte guide a matter of seconds.
            String opening = element.substring(0, element.indexOf('>') + 1);
            String channel = attribute(opening, "channel");
            boolean favourite = favourites.contains(channel) || networks.contains(channel);
            if (!favourite && !searched.contains(channel)) continue;
            long start = time(attribute(opening, "start")), end = time(attribute(opening, "stop"));
            if (end <= now || start >= until || end <= start) continue;
            Show s = readShow(parser(element));
            s.channel = channel;
            s.start = start;
            s.end = end;
            s.searched = searched.contains(channel);
            // A guide with no categories at all: a dated, unnumbered programme of film length is taken for one.
            if (s.unlabelled) s.film = end - start >= 75 * MINUTE && end - start <= 4 * HOUR;
            if (!s.title.isEmpty() && (favourite || s.film)) g.shows.add(s);
        }
        if (!file.sawAny) throw new XmlPullParserException("no channels or programmes");
        Collections.sort(g.shows, (a, b) -> Long.compare(a.start, b.start));
        g.channelCount = g.channels.size();
        g.countryList = g.countCountries();
        return g;
    }

    /**
     * Walks an XMLTV file handing back each {@code <channel>} and {@code <programme>} element
     * as text, whole, and skipping everything between. It knows nothing of XML beyond where
     * those two elements start and stop, which is all it takes to decide whether one is worth
     * parsing properly.
     */
    private static final class Elements {
        private final java.io.Reader in;
        private final StringBuilder text = new StringBuilder(128 * 1024);
        private final char[] chunk = new char[64 * 1024];
        private int at;          // everything before this in {@code text} has been dealt with
        private boolean ended;
        boolean sawAny;

        Elements(java.io.Reader in) { this.in = in; }

        String next() throws IOException {
            while (true) {
                int channel = text.indexOf("<channel", at), programme = text.indexOf("<programme", at);
                int start = channel < 0 ? programme : programme < 0 ? channel : Math.min(channel, programme);
                if (start < 0) {
                    // Nothing in what's been read. Keep the tail in case a tag straddles the next chunk.
                    at = Math.max(at, text.length() - 12);
                    if (!more()) return null;
                    continue;
                }
                String closing = start == channel ? "</channel>" : "</programme>";
                int end = text.indexOf(closing, start);
                int selfClosed = text.indexOf("/>", start), opened = text.indexOf(">", start);
                if (end < 0 && selfClosed >= 0 && selfClosed + 1 == opened) {
                    // "<channel id="x"/>": the whole element is its opening tag.
                    String element = text.substring(start, opened + 1);
                    at = opened + 1;
                    sawAny = true;
                    return element;
                }
                if (end < 0) {
                    at = start;
                    if (!more()) return null; // cut off mid-element: the download was truncated
                    continue;
                }
                String element = text.substring(start, end + closing.length());
                at = end + closing.length();
                sawAny = true;
                return element;
            }
        }

        /** Reads another chunk, first dropping what has been dealt with so the buffer doesn't grow with the file. */
        private boolean more() throws IOException {
            if (ended) return false;
            if (at > 0) { text.delete(0, at); at = 0; }
            int n = in.read(chunk);
            if (n < 0) { ended = true; return false; }
            text.append(chunk, 0, n);
            return true;
        }
    }

    private static XmlPullParser parser(String element) throws IOException, XmlPullParserException {
        XmlPullParser x = Xml.newPullParser();
        x.setInput(new java.io.StringReader(element));
        x.nextTag();
        return x;
    }

    /** An attribute's value out of an opening tag, without parsing it. Empty when it isn't there. */
    private static String attribute(String tag, String name) {
        int at = tag.indexOf(" " + name + "=");
        if (at < 0) return "";
        int from = at + name.length() + 2;
        if (from >= tag.length()) return "";
        char quote = tag.charAt(from);
        int to = tag.indexOf(quote, from + 1);
        if ((quote != '"' && quote != '\'') || to < 0) return "";
        String value = tag.substring(from + 1, to);
        return value.indexOf('&') < 0 ? value : value.replace("&amp;", "&").replace("&apos;", "'").replace("&quot;", "\"");
    }

    private static Channel readChannel(XmlPullParser x) throws IOException, XmlPullParserException {
        Channel c = new Channel();
        c.id = nz(x.getAttributeValue(null, "id"));
        int depth = x.getDepth();
        for (int e = x.next(); !(e == XmlPullParser.END_TAG && x.getDepth() == depth); e = x.next()) {
            if (e != XmlPullParser.START_TAG) continue;
            if ("display-name".equals(x.getName())) {
                String name = x.nextText().trim();
                if (c.name == null && !name.isEmpty()) c.name = name; // the first is the one people know it by
            } else if ("icon".equals(x.getName())) {
                c.icon = nz(x.getAttributeValue(null, "src"));
            }
        }
        if (c.name == null) c.name = c.id;
        return c;
    }

    private static Show readShow(XmlPullParser x) throws IOException, XmlPullParserException {
        Show s = new Show();
        s.title = "";
        boolean saidFilm = false, numbered = false, categorised = false;
        int depth = x.getDepth();
        for (int e = x.next(); !(e == XmlPullParser.END_TAG && x.getDepth() == depth); e = x.next()) {
            if (e != XmlPullParser.START_TAG) continue;
            switch (x.getName()) {
                case "title": if (s.title.isEmpty()) s.title = x.nextText().trim(); break;
                case "category": {
                    String c = x.nextText().toLowerCase(Locale.ROOT);
                    categorised = true;
                    saidFilm |= c.contains("movie") || c.contains("film") || c.contains("cine");
                    break;
                }
                case "date": {
                    String d = x.nextText().trim();
                    if (d.length() >= 4) s.year = d.substring(0, 4);
                    break;
                }
                case "episode-num": {
                    numbered = true;
                    readEpisode(nz(x.getAttributeValue(null, "system")), x.nextText().trim(), s);
                    break;
                }
                case "icon": if (s.icon.isEmpty()) s.icon = nz(x.getAttributeValue(null, "src")); break;
                default: break;
            }
        }
        s.film = saidFilm && !numbered;
        s.unlabelled = !categorised && !numbered && !s.year.isEmpty();
        return s;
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

    /** "20261129203000 -0500": local time and how far it is from UTC. Zero when it can't be read. */
    static long time(String stamp) {
        if (stamp == null || stamp.length() < 12) return 0;
        try {
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US);
            c.clear();
            c.set(Integer.parseInt(stamp.substring(0, 4)), Integer.parseInt(stamp.substring(4, 6)) - 1, Integer.parseInt(stamp.substring(6, 8)),
                    Integer.parseInt(stamp.substring(8, 10)), Integer.parseInt(stamp.substring(10, 12)),
                    stamp.length() >= 14 && Character.isDigit(stamp.charAt(12)) ? Integer.parseInt(stamp.substring(12, 14)) : 0);
            long t = c.getTimeInMillis();
            int sign = Math.max(stamp.indexOf('+', 12), stamp.indexOf('-', 12));
            if (sign > 0 && stamp.length() >= sign + 5) {
                long off = Integer.parseInt(stamp.substring(sign + 1, sign + 3)) * HOUR + Integer.parseInt(stamp.substring(sign + 3, sign + 5)) * MINUTE;
                t += stamp.charAt(sign) == '+' ? -off : off;
            }
            return t;
        } catch (NumberFormatException garbled) {
            return 0;
        }
    }

    // ------------------------------------------------------------ groups

    static boolean inGroup(Channel c, String group) {
        if (GROUP_ALL.equals(group)) return true;
        String end = ending(c.id);
        if (!GROUP_US_MAJOR.equals(group)) return end.equals(group);
        // A US network by name, and not another country's channel of the same name ("FOX" in Portugal).
        return (end.isEmpty() || end.equals("us")) && US_MAJOR.contains(plain(c.name));
    }

    /** The two-letter country a channel id ends in ("HBO.us" → "us"), or nothing. */
    static String ending(String id) {
        int dot = id.lastIndexOf('.');
        if (dot < 0 || id.length() - dot != 3) return "";
        String end = id.substring(dot + 1).toLowerCase(Locale.ROOT);
        return Character.isLetter(end.charAt(0)) && Character.isLetter(end.charAt(1)) ? end : "";
    }

    /**
     * A channel's name without the decoration providers add: "US: HBO 2 HD (East)" → "hbo 2".
     * What is left is compared with {@link #US_MAJOR}.
     */
    static String plain(String name) {
        String n = " " + name.toLowerCase(Locale.ROOT).replace("&", " ").replace("+", " plus ").replaceAll("[^a-z0-9]+", " ") + " ";
        for (String tag : new String[]{"hd", "fhd", "uhd", "4k", "sd", "hevc", "east", "west", "pacific", "eastern", "us", "usa", "plus"}) {
            // "plus" goes too: "MGM+" and "Paramount+ with Showtime" are listed without it.
            // Twice, because two of the same tag side by side share the space between them.
            n = n.replace(" " + tag + " ", " ").replace(" " + tag + " ", " ");
        }
        return n.trim().replaceAll(" +", " ");
    }

    // ------------------------------------------------------------ artwork for films

    /**
     * Guides rarely carry a film's poster. The first couple of dozen films are looked up in
     * the catalog by name and year, which gives them artwork and an "about" page. A film
     * the catalog doesn't know keeps its plain card.
     */
    private static void nameFilms(Guide g) {
        Map<String, String> found = new HashMap<>();
        long now = System.currentTimeMillis();
        int asked = 0;
        for (Show s : g.films(now, 8 * HOUR, 24)) {
            String key = s.title.toLowerCase(Locale.ROOT) + "|" + s.year;
            if (!found.containsKey(key)) {
                if (asked++ >= 24) break;
                try { found.put(key, WatchExtras.findByName(s.title, s.year, false)); }
                catch (IOException | JSONException | RuntimeException unknown) { found.put(key, ""); }
            }
        }
        for (Show s : g.shows) {
            String id = s.film ? found.get(s.title.toLowerCase(Locale.ROOT) + "|" + s.year) : null;
            if (id != null) s.imdb = id;
        }
    }

    // ------------------------------------------------------------ the kept copy

    private static JSONObject toJson(Guide g) throws JSONException {
        JSONArray channels = new JSONArray(), shows = new JSONArray();
        for (Channel c : g.channels) channels.put(new JSONArray().put(c.id).put(c.name).put(c.icon));
        for (Show s : g.shows) {
            shows.put(new JSONArray().put(s.channel).put(s.title).put(s.start).put(s.end).put(s.film).put(s.year).put(s.icon).put(s.imdb)
                    .put(s.season).put(s.episode).put(s.searched));
        }
        return new JSONObject().put("at", g.fetchedAt).put("channels", channels).put("shows", shows)
                .put("count", g.channelCount).put("countries", new JSONArray(g.countryList));
    }

    private static Guide fromJson(JSONObject o) throws JSONException {
        Guide g = new Guide();
        g.fetchedAt = o.optLong("at");
        g.channelCount = o.optInt("count");
        JSONArray countries = o.optJSONArray("countries");
        for (int i = 0; countries != null && i < countries.length(); i++) g.countryList.add(countries.optString(i));
        JSONArray channels = o.getJSONArray("channels"), shows = o.getJSONArray("shows");
        for (int i = 0; i < channels.length(); i++) {
            JSONArray a = channels.getJSONArray(i);
            Channel c = new Channel();
            c.id = a.getString(0);
            c.name = a.getString(1);
            c.icon = a.optString(2);
            g.channels.add(c);
            g.byId.put(c.id, c);
        }
        for (int i = 0; i < shows.length(); i++) {
            JSONArray a = shows.getJSONArray(i);
            Show s = new Show();
            s.channel = a.getString(0);
            s.title = a.getString(1);
            s.start = a.getLong(2);
            s.end = a.getLong(3);
            s.film = a.getBoolean(4);
            s.year = a.optString(5);
            s.icon = a.optString(6);
            s.imdb = a.optString(7);
            s.season = a.optInt(8);
            s.episode = a.optInt(9);
            s.searched = a.optBoolean(10, true);
            g.shows.add(s);
        }
        return g;
    }

    // ------------------------------------------------------------ for the Channels tab

    /** Names already looked up in the catalog ("the matrix|1999|f" → its id, or "" when it isn't there), kept on disk. */
    private static JSONObject names;

    /**
     * What a network really has on for the next few hours, as the Channels tab wants it:
     * each programme with the catalog's id for it. Only films and series the catalog knows
     * can be given; news, sport and anything unrecognised are left out, and the channel
     * fills those hours itself. Looks up at most {@code budget} new names per call (the
     * rest next time), so it can be slow the first time and is quick after. Blocking.
     *
     * @param network a network's name as Channels spells it, e.g. "HBO"
     */
    static List<TvGuide.Airing> airings(Context c, Guide g, String network, int[] budget) {
        List<TvGuide.Airing> out = new ArrayList<>();
        String wanted = plain(network), channel = null;
        for (Channel ch : g.channels) if (plain(ch.name).equals(wanted)) { channel = ch.id; break; }
        if (channel == null) return out;
        long now = System.currentTimeMillis();
        for (Show s : g.shows) {
            if (!s.channel.equals(channel) || s.end <= now || s.start > now + 12 * HOUR) continue;
            String id = s.imdb.startsWith("tt") ? s.imdb : lookUp(c, s, budget);
            if (id.isEmpty()) continue;
            TvGuide.Airing a = new TvGuide.Airing();
            a.imdb = id;
            a.title = s.title;
            a.film = s.film;
            a.listed = true;
            a.episodeId = !s.film && s.season > 0 && s.episode > 0 ? id + ":" + s.season + ":" + s.episode : null;
            a.start = s.start;
            a.end = s.end;
            out.add(a);
        }
        return out;
    }

    private static synchronized String lookUp(Context c, Show s, int[] budget) {
        File kept = new File(c.getFilesDir(), "guide-names.json");
        if (names == null) {
            try { names = new JSONObject(new String(Http.readAll(new FileInputStream(kept)), StandardCharsets.UTF_8)); }
            catch (IOException | JSONException none) { names = new JSONObject(); }
        }
        if (names.optInt(NAMES_MADE_BY) != NAMES_VERSION) {
            // Kept by a version that matched names less carefully: start again, and redo the guide with it.
            names = new JSONObject();
            relearn = true;
        }
        String key = s.title.toLowerCase(Locale.ROOT) + "|" + s.year + "|" + (filmFirst(s) ? "f" : "s");
        if (names.has(key)) return remembered(s, names.optString(key));
        if (budget[0] <= 0) return "";
        budget[0]--;
        String id;
        boolean wasFilm = s.film;
        try {
            id = identify(s);
        } catch (IOException | JSONException | RuntimeException unreachable) {
            return ""; // not remembered: the catalog may answer next time
        }
        try {
            names.put(NAMES_MADE_BY, NAMES_VERSION);
            names.put(key, id.isEmpty() ? "" : (s.film ? "f:" : "s:") + id);
            if (id.isEmpty()) s.film = wasFilm;
            try (FileOutputStream out = new FileOutputStream(kept)) { out.write(names.toString().getBytes(StandardCharsets.UTF_8)); }
        } catch (IOException | JSONException unsaved) { /* asked again next time */ }
        return id;
    }

    private static final String NAMES_MADE_BY = "_version";
    private static final int NAMES_VERSION = 2;
    /** Set when the kept names were thrown away; the guide is then worth doing again. */
    private static volatile boolean relearn;

    /** A remembered answer says which shelf the title was found on as well as its id. */
    private static String remembered(Show s, String kept) {
        if (kept.length() < 3) return "";
        s.film = kept.startsWith("f:");
        return kept.substring(2);
    }

    /**
     * Whether a programme is looked for among films before series. The guide's own word comes
     * first; when it doesn't say, a programme with no episode number that runs the length of
     * a film is taken for one. Many films share a name with a series, and a two-hour slot on
     * a film channel is not an episode.
     */
    static boolean filmFirst(Show s) {
        if (s.film) return true;
        if (s.season > 0 || s.episode > 0) return false;
        long runs = s.end - s.start;
        return runs >= 75 * MINUTE && runs <= 4 * HOUR;
    }

    /**
     * Finds a programme in the catalog by name and year, on the likelier shelf first and then
     * the other. Sets {@code s.film} to the shelf it was found on. Blocking.
     *
     * @return its id, or "" when the catalog has nothing by that name
     */
    static String identify(Show s) throws IOException, JSONException {
        boolean film = filmFirst(s);
        String id = WatchExtras.findByName(s.title, s.year, !film);
        if (id.isEmpty()) {
            // An episode with a number is never a film; anything else may simply be filed the other way round.
            if (!film && (s.season > 0 || s.episode > 0)) return "";
            film = !film;
            id = WatchExtras.findByName(s.title, s.year, !film);
        }
        if (!id.isEmpty()) s.film = film;
        return id;
    }

    /** Channels sorted by name, for the favourites picker. */
    static List<Channel> byName(Guide g) {
        TreeMap<String, Channel> sorted = new TreeMap<>();
        for (Channel c : g.channels) sorted.put(c.name.toLowerCase(Locale.ROOT) + "\u0000" + c.id, c);
        return new ArrayList<>(sorted.values());
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
