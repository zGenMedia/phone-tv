package com.zgenmedia.tvhome;

import android.content.Intent;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The streaming apps on this device, and which of them carries a given title.
 *
 * A title that's on a service the viewer already pays for should open there, in that
 * service's own app, ahead of every other way of watching. Two public sources say where a
 * title is:
 *
 *  - TMDB's "where to watch" (JustWatch's data), when the viewer has added a TMDB key.
 *    It knows the viewer's country, so it is the one believed when it's there.
 *  - Wikidata, which records a title's number on each service. No key needed, but a number
 *    only says the service has had the title somewhere, at some time. Without TMDB that is
 *    the best there is, and the service's app says so itself if the title isn't in this country.
 *
 * Wikidata's number is also what opens the title's own page in the app; without one the
 * title's name is handed to the app's search.
 *
 * Nothing is asked of the network unless one of these apps is installed.
 */
final class Services {

    /** One streaming service: its app(s), where it's listed, and how its links are written. */
    static final class Service {
        final String name;
        final String[] packages;   // phone and TV builds
        final int[] tmdbIds;       // TMDB provider numbers, plans with adverts included
        final String filmProp, showProp; // Wikidata properties holding its number for a film / a show
        final String filmLink, showLink; // "%s" is that number
        /** A number on Wikidata is no sign the title is included: a shop lists everything it sells. */
        final boolean numberMeansIncluded;

        Service(String name, String[] packages, int[] tmdbIds, String filmProp, String showProp, String filmLink, String showLink, boolean numberMeansIncluded) {
            this.name = name; this.packages = packages; this.tmdbIds = tmdbIds;
            this.filmProp = filmProp; this.showProp = showProp; this.filmLink = filmLink; this.showLink = showLink;
            this.numberMeansIncluded = numberMeansIncluded;
        }
    }

    static final Service[] ALL = {
            new Service("Netflix", new String[]{"com.netflix.ninja", "com.netflix.mediaclient"}, new int[]{8, 1796},
                    "P1874", "P1874", "https://www.netflix.com/title/%s", "https://www.netflix.com/title/%s", true),
            new Service("HBO Max", new String[]{"com.wbd.stream", "com.hbo.hbonow"}, new int[]{1899, 384},
                    "P8298", "P8298", "https://play.hbomax.com/%s", "https://play.hbomax.com/%s", true),
            new Service("Disney+", new String[]{"com.disney.disneyplus"}, new int[]{337},
                    "P7595", "P7596", "https://www.disneyplus.com/movies/-/%s", "https://www.disneyplus.com/series/-/%s", true),
            new Service("Prime Video", new String[]{"com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient", "com.amazon.avod"}, new int[]{9, 119, 2100},
                    "P8055", "P8055", "https://app.primevideo.com/detail?asin=%s", "https://app.primevideo.com/detail?asin=%s", false),
            new Service("Hulu", new String[]{"com.hulu.livingroomplus", "com.hulu.plus"}, new int[]{15},
                    "P6466", "P6467", "https://www.hulu.com/movie/%s", "https://www.hulu.com/series/%s", true),
            new Service("Apple TV", new String[]{"com.apple.atve.androidtv.appletv", "com.apple.atve.android.appletv"}, new int[]{350},
                    "P9586", "P9751", "https://tv.apple.com/movie/%s", "https://tv.apple.com/show/%s", false),
            new Service("Paramount+", new String[]{"com.cbs.ott", "com.cbs.app"}, new int[]{531, 2303, 2616},
                    null, null, null, null, false),
            new Service("Peacock", new String[]{"com.peacocktv.peacockandroid"}, new int[]{386, 387},
                    null, null, null, null, false),
    };

    /** A service that has the title, and the app on this device to watch it in. */
    static final class Match {
        final Service service;
        final String pkg;
        /** The title's own page in the app, or null when only its name can be handed over. */
        final String link;

        Match(Service service, String pkg, String link) { this.service = service; this.pkg = pkg; this.link = link; }
    }

    /** Tells whether an app is on the device. */
    interface Installed { boolean has(String pkg); }

    private static final int REMEMBERED = 40;
    private static final Map<String, List<Match>> known = new LinkedHashMap<String, List<Match>>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, List<Match>> eldest) { return size() > REMEMBERED; }
    };

    private Services() {}

    /** The services whose app is on this device, each with the package found. */
    static Map<Service, String> onDevice(Installed device) {
        Map<Service, String> out = new LinkedHashMap<>();
        for (Service s : ALL) for (String pkg : s.packages) if (device.has(pkg)) { out.put(s, pkg); break; }
        return out;
    }

    /** Titles seen in an "On Netflix" style row, with the service the row was for. Kept for the sitting. */
    private static final Map<String, java.util.Set<String>> seenOn = new LinkedHashMap<String, java.util.Set<String>>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, java.util.Set<String>> eldest) { return size() > 2000; }
    };

    /** A row said this title is on that service: its page offers the service whatever else is known. */
    static void noteOn(String id, String service) {
        if (id == null || service == null) return;
        synchronized (seenOn) {
            java.util.Set<String> s = seenOn.get(id);
            if (s == null) seenOn.put(id, s = new java.util.LinkedHashSet<>());
            s.add(keyOf(service));
        }
    }

    /** The matches found, plus any installed service a row placed this title on that wasn't among them. */
    static List<Match> withNoted(List<Match> found, MediaItem m, Installed device) {
        java.util.Set<String> noted;
        synchronized (seenOn) { java.util.Set<String> s = m.id == null ? null : seenOn.get(m.id); noted = s == null ? null : new java.util.LinkedHashSet<>(s); }
        if (noted == null || noted.isEmpty()) return found;
        List<Match> out = new ArrayList<>(found == null ? new ArrayList<>() : found);
        for (Match had : out) noted.remove(keyOf(had.service.name));
        if (noted.isEmpty()) return out;
        for (Map.Entry<Service, String> e : onDevice(device).entrySet()) {
            if (noted.contains(keyOf(e.getKey().name))) out.add(0, new Match(e.getKey(), e.getValue(), null));
        }
        return out;
    }

    /** What was found for this title earlier in the sitting, or null. Safe on the main thread. */
    static List<Match> remembered(MediaItem m) {
        synchronized (known) { return known.get(m.id); }
    }

    /**
     * Which installed streaming apps carry this title, in the order of {@link #ALL}. Blocking.
     * Empty when none do, when none is installed, or when nothing could be reached.
     */
    static List<Match> find(Prefs prefs, MediaItem m, Installed device) {
        List<Match> out = new ArrayList<>();
        if (m.id == null || !m.id.startsWith("tt")) return out;
        Map<Service, String> here = onDevice(device);
        // Only the services the viewer said they have, once they've said (Settings › Apps & services).
        if (prefs.myServicesSet()) {
            java.util.Set<String> mine = prefs.myServices();
            here.keySet().removeIf(sv -> !mine.contains(keyOf(sv.name)));
        }
        if (here.isEmpty()) return out;

        Map<String, String> numbers = new HashMap<>();
        try { numbers = numbers(m.id, here); } catch (IOException | JSONException | RuntimeException unknown) { /* names can still be searched for */ }
        List<Integer> carrying = null; // null: TMDB wasn't asked or didn't answer
        String key = prefs.tmdbKey();
        if (!key.isEmpty() && prefs.tmdbUses(Prefs.TMDB_WHERE)) {
            try { carrying = carriedBy(key, m); } catch (IOException | JSONException | RuntimeException unknown) { /* fall back to Wikidata */ }
        }
        for (Map.Entry<Service, String> e : here.entrySet()) {
            Service s = e.getKey();
            String prop = m.isShow() ? s.showProp : s.filmProp;
            String number = prop == null ? null : numbers.get(prop);
            boolean has;
            if (carrying != null) {
                has = false;
                for (int id : s.tmdbIds) has |= carrying.contains(id);
            } else {
                has = number != null && s.numberMeansIncluded;
            }
            if (!has) { synchronized (seenOn) { java.util.Set<String> on = seenOn.get(m.id); has = on != null && on.contains(keyOf(s.name)); } }
            if (!has) continue;
            String template = m.isShow() ? s.showLink : s.filmLink;
            String link = number == null || template == null ? null : String.format(Locale.US, template, number);
            // Prime Video's TV app opens app.primevideo.com links; its newer ids go by "gti", the older by "asin".
            if (link != null && number.startsWith("amzn1.")) link = link.replace("?asin=", "?gti=");
            out.add(new Match(s, e.getValue(), link));
        }
        synchronized (known) { known.put(m.id, out); }
        return out;
    }

    /** The title's number on each installed service that Wikidata has one for, by property. */
    private static Map<String, String> numbers(String imdb, Map<Service, String> here) throws IOException, JSONException {
        StringBuilder props = new StringBuilder();
        for (Service s : here.keySet()) {
            for (String p : new String[]{s.filmProp, s.showProp}) {
                if (p != null && props.indexOf("wdt:" + p + " ") < 0) props.append("wdt:").append(p).append(' ');
            }
        }
        Map<String, String> out = new HashMap<>();
        if (props.length() == 0) return out;
        JSONArray rows = People.sparql("SELECT ?p ?v WHERE { ?t wdt:P345 \"" + imdb + "\". VALUES ?p { " + props + "} ?t ?p ?v } LIMIT 40");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.getJSONObject(i);
            String p = People.value(r, "p"), v = People.value(r, "v");
            p = p.substring(p.lastIndexOf('/') + 1);
            if (!v.isEmpty() && !out.containsKey(p)) out.put(p, v);
        }
        return out;
    }

    /** TMDB provider numbers that include this title in the viewer's country: subscription, free, or with adverts. */
    private static List<Integer> carriedBy(String key, MediaItem m) throws IOException, JSONException {
        JSONObject found = new JSONObject(text("https://api.themoviedb.org/3/find/" + m.id + "?external_source=imdb_id&api_key=" + Uri.encode(key)));
        JSONArray hits = found.optJSONArray(m.isShow() ? "tv_results" : "movie_results");
        List<Integer> out = new ArrayList<>();
        if (hits == null || hits.length() == 0) return out;
        String kind = m.isShow() ? "tv" : "movie";
        JSONObject by = new JSONObject(text("https://api.themoviedb.org/3/" + kind + "/" + hits.getJSONObject(0).getInt("id")
                + "/watch/providers?api_key=" + Uri.encode(key))).optJSONObject("results");
        String country = Locale.getDefault().getCountry().isEmpty() ? "US" : Locale.getDefault().getCountry();
        JSONObject here = by == null ? null : by.optJSONObject(country);
        if (here == null) return out;
        for (String plan : new String[]{"flatrate", "free", "ads"}) {
            JSONArray list = here.optJSONArray(plan);
            for (int i = 0; list != null && i < list.length(); i++) out.add(list.getJSONObject(i).optInt("provider_id"));
        }
        return out;
    }

    private static String text(String url) throws IOException {
        return new String(Http.get(url, new HashMap<String, String>(), 8_000), StandardCharsets.UTF_8);
    }

    /**
     * The intents to try, best first: the title's own page, the app's search for its name,
     * then simply the app. The caller starts the first one the device accepts.
     */
    static final java.util.Set<String> NO_SEARCH = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"));

    static List<Intent> intents(Match match, String title, Intent launcher) {
        List<Intent> out = new ArrayList<>();
        if (match.link != null) {
            Intent page = new Intent(Intent.ACTION_VIEW, Uri.parse(match.link)).setPackage(match.pkg);
            // Netflix's TV app only follows a link that says it came from a launcher.
            if ("com.netflix.ninja".equals(match.pkg)) page.putExtra("source", "30");
            out.add(page);
        }
        // Prime Video's TV app takes a search and shows nothing at all, so it isn't asked.
        if (!NO_SEARCH.contains(match.pkg)) out.add(new Intent(Intent.ACTION_SEARCH).setPackage(match.pkg).putExtra(android.app.SearchManager.QUERY, title));
        if (launcher != null) out.add(launcher);
        return out;
    }

    // ================================================================ the viewer's services

    /**
     * The services offered in Settings › Apps & services when TMDB can't be asked for this
     * country's list, each with the other names it goes by (in add-on catalogs, on TMDB).
     * The first name is the one kept in the viewer's choices.
     */
    static final String[][] KNOWN = {
            {"Netflix"}, {"Prime Video", "Amazon Prime Video", "Amazon Prime", "Prime"}, {"Disney+", "Disney Plus", "Disney"},
            {"Max", "HBO Max", "HBO"}, {"Apple TV", "Apple TV+", "Apple TV Plus"}, {"Hulu"}, {"Paramount+", "Paramount Plus", "Paramount"},
            {"Peacock", "Peacock Premium"}, {"Crunchyroll"}, {"AMC+", "AMC Plus"}, {"BritBox"}, {"Crave"}, {"CBC Gem"},
            {"Fubo", "fuboTV"}, {"ICI Tou.tv", "Tou.tv", "ICI TOU.TV"}, {"iQIYI"}, {"aha"}, {"Sony LIV", "SonyLIV"}, {"Sun NXT", "Sun Nxt"},
            {"Viki", "Rakuten Viki"}, {"Zee5"}, {"Starz"}, {"MGM+", "MGM Plus"}, {"Showtime"}, {"MUBI"}, {"Shudder"}, {"Tubi", "Tubi TV"},
            {"Pluto TV"}, {"Plex"}, {"YouTube Premium", "YouTube"},
    };

    /** One service the viewer can say they have: its kept name, TMDB's number for it (0: unknown) and its logo. */
    static final class Offer {
        final String name;
        final int tmdb;
        final String logo;
        Offer(String name, int tmdb, String logo) { this.name = name; this.tmdb = tmdb; this.logo = logo; }
    }

    private static String plain(String s) {
        return s.toLowerCase(Locale.ROOT).replace("+", " plus").replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
    }

    /** The name a service is kept under: "Amazon Prime Video" and "Prime Video" are one choice. */
    static String keyOf(String name) {
        String p = plain(name);
        for (String[] names : KNOWN) for (String n : names) if (plain(n).equals(p)) return names[0];
        // "Netflix basic with Ads", "Amazon Prime Video with Ads": the plan isn't a different service.
        for (String[] names : KNOWN) for (String n : names) if (p.startsWith(plain(n) + " ")) return names[0];
        return name;
    }

    /** Whether some text (an add-on catalog's name) is about this service. */
    static boolean mentions(String text, String service) {
        String t = " " + plain(text) + " ";
        for (String[] names : KNOWN) {
            if (!names[0].equals(service)) continue;
            for (String n : names) { String p = plain(n); if (p.length() >= 3 && t.contains(" " + p + " ")) return true; }
            return false;
        }
        return t.contains(" " + plain(service) + " ");
    }

    /** The streaming apps on this device, by the names their services are kept under. */
    static java.util.Set<String> installed(Installed device) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (Service s : onDevice(device).keySet()) out.add(keyOf(s.name));
        return out;
    }

    /**
     * What Settings › Apps & services lists: this country's services as TMDB knows them (with
     * logos) when a TMDB key has fetched them, else the ones Phone TV knows by name.
     */
    static List<Offer> offers(android.content.Context c) {
        List<Offer> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        try {
            java.io.File f = regionalFile(c);
            if (f.exists()) {
                JSONArray list = new JSONObject(read(f)).getJSONArray("list");
                for (int i = 0; i < list.length(); i++) {
                    JSONObject o = list.getJSONObject(i);
                    String key = keyOf(o.getString("name"));
                    if (seen.add(key)) out.add(new Offer(key, o.optInt("id"), o.optString("logo", "")));
                }
            }
        } catch (IOException | JSONException | RuntimeException unreadable) { out.clear(); seen.clear(); }
        for (String[] names : KNOWN) if (seen.add(names[0])) out.add(new Offer(names[0], 0, ""));
        return out;
    }

    private static String read(java.io.File f) throws IOException {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { return new String(Http.readAll(in), StandardCharsets.UTF_8); }
    }

    /** The services that count as the viewer's: what they chose, or until they choose, the apps on this device. */
    static java.util.Set<String> mine(Prefs prefs, Installed device) {
        return prefs.myServicesSet() ? prefs.myServices() : installed(device);
    }

    private static java.io.File regionalFile(android.content.Context c) { return new java.io.File(c.getFilesDir(), "services.json"); }

    /** Asks TMDB for this country's services, at most once a week. Blocking; quiet on failure. */
    static boolean refreshOffers(android.content.Context c, String key) {
        if (key == null || key.isEmpty()) return false;
        java.io.File f = regionalFile(c);
        String region = Locale.getDefault().getCountry().isEmpty() ? "US" : Locale.getDefault().getCountry();
        try {
            if (f.exists() && System.currentTimeMillis() - f.lastModified() < 7L * 24 * 60 * 60 * 1000
                    && region.equals(new JSONObject(read(f)).optString("region"))) return false;
            Map<String, JSONObject> byName = new LinkedHashMap<>();
            for (String kind : new String[]{"movie", "tv"}) {
                JSONArray results = new JSONObject(text("https://api.themoviedb.org/3/watch/providers/" + kind + "?watch_region=" + region
                        + "&api_key=" + Uri.encode(key))).optJSONArray("results");
                if (results == null) continue;
                for (int i = 0; i < results.length(); i++) {
                    JSONObject r = results.getJSONObject(i);
                    String name = r.optString("provider_name");
                    if (name.isEmpty() || byName.containsKey(keyOf(name))) continue;
                    JSONObject o = new JSONObject().put("name", name).put("id", r.optInt("provider_id"))
                            .put("logo", r.optString("logo_path").isEmpty() ? "" : "https://image.tmdb.org/t/p/w154" + r.optString("logo_path"));
                    JSONObject prio = r.optJSONObject("display_priorities");
                    o.put("rank", prio != null && prio.has(region) ? prio.optInt(region) : r.optInt("display_priority", 999));
                    byName.put(keyOf(name), o);
                }
            }
            List<JSONObject> sorted = new ArrayList<>(byName.values());
            java.util.Collections.sort(sorted, (x, y) -> Integer.compare(x.optInt("rank", 999), y.optInt("rank", 999)));
            JSONArray list = new JSONArray();
            for (JSONObject o : sorted.subList(0, Math.min(60, sorted.size()))) list.put(o);
            java.io.File temp = new java.io.File(f.getPath() + ".part");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(temp)) {
                out.write(new JSONObject().put("region", region).put("list", list).toString().getBytes(StandardCharsets.UTF_8));
            }
            return temp.renameTo(f);
        } catch (IOException | JSONException | RuntimeException unknown) {
            return false;
        }
    }
}
