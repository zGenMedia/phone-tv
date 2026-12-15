package com.zgenmedia.tvhome;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * MDBList: every rating for a title in one answer (IMDb, TMDB, Trakt, Letterboxd, Rotten
 * Tomatoes and its audience score, Metacritic, MyAnimeList), with the viewer's own free key
 * from mdblist.com. Settings choose which are shown, in which order, and whether the banner
 * shows them too.
 *
 * Answers are kept for a day on the device: a rating barely moves, and the free key allows
 * only so many questions a day.
 */
final class MdbList {
    /** Every source, in the order shown until the viewer changes it. */
    static final String[] SOURCES = {"imdb", "tmdb", "trakt", "letterboxd", "tomatoes", "audience", "metacritic", "mal"};
    private static final long KEEP_MS = 24L * 60 * 60 * 1000;
    private static final Map<String, Map<String, String>> memory = new LinkedHashMap<String, Map<String, String>>(32, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Map<String, String>> e) { return size() > 120; }
    };

    private MdbList() {}

    static String label(String source) {
        switch (source) {
            case "imdb": return "IMDb";
            case "tmdb": return "TMDB";
            case "trakt": return "Trakt";
            case "letterboxd": return "Letterboxd";
            case "tomatoes": return "Rotten Tomatoes";
            case "audience": return "Audience";
            case "metacritic": return "Metacritic";
            default: return "MAL";
        }
    }

    /** A short label for a crowded line: "RT 92%". */
    static String shortLabel(String source) {
        switch (source) {
            case "tomatoes": return "RT";
            case "audience": return "Audience";
            case "metacritic": return "MC";
            case "letterboxd": return "LB";
            default: return label(source);
        }
    }

    /** The viewer's sources, in their order, only those switched on. */
    static List<String> shown(Prefs prefs) {
        List<String> out = new ArrayList<>();
        for (String s : prefs.mdbOrder()) if (prefs.mdbShows(s)) out.add(s);
        return out;
    }

    /**
     * The ratings of a title, each already written for display ("7.8", "92%"), by source. Empty
     * without a key, for a title without an IMDb number, or when MDBList can't be reached. Blocking.
     */
    static Map<String, String> ratings(Context c, Prefs prefs, MediaItem m) {
        Map<String, String> none = new LinkedHashMap<>();
        String key = prefs.mdbKey();
        if (key.isEmpty() || m.id == null || !m.id.startsWith("tt")) return none;
        String type = m.isShow() ? "show" : "movie";
        String cacheKey = type + ":" + m.id;
        synchronized (memory) { Map<String, String> hit = memory.get(cacheKey); if (hit != null) return hit; }
        File f = new File(new File(c.getCacheDir(), "mdblist"), cacheKey.replace(':', '_') + ".json");
        String text = null;
        try {
            if (f.exists() && System.currentTimeMillis() - f.lastModified() < KEEP_MS) text = read(f);
            if (text == null) {
                text = new String(Http.get("https://api.mdblist.com/imdb/" + type + "/" + m.id + "?apikey=" + android.net.Uri.encode(key)), StandardCharsets.UTF_8);
                //noinspection ResultOfMethodCallIgnored
                f.getParentFile().mkdirs();
                try (FileOutputStream out = new FileOutputStream(f)) { out.write(text.getBytes(StandardCharsets.UTF_8)); }
            }
            Map<String, String> found = parse(new JSONObject(text));
            synchronized (memory) { memory.put(cacheKey, found); }
            return found;
        } catch (IOException | JSONException | RuntimeException unavailable) {
            return none;
        }
    }

    /** MDBList's answer to display strings. Values outside each source's own scale are dropped. */
    static Map<String, String> parse(JSONObject o) throws JSONException {
        Map<String, String> out = new LinkedHashMap<>();
        JSONArray list = o.optJSONArray("ratings");
        if (list == null) return out;
        for (int i = 0; i < list.length(); i++) {
            JSONObject r = list.getJSONObject(i);
            String src = r.optString("source");
            if (src.equals("popcorn") || src.equals("tomatoesaudience")) src = "audience";
            if (src.equals("myanimelist")) src = "mal";
            boolean known = false;
            for (String s : SOURCES) known |= s.equals(src);
            if (!known || out.containsKey(src) || r.isNull("value")) continue;
            double v = r.optDouble("value", -1);
            if (src.equals("letterboxd") && !r.isNull("score")) v = r.optDouble("score", -1) / 20.0;
            double max = src.equals("imdb") || src.equals("mal") ? 10 : src.equals("letterboxd") ? 5 : 100;
            if (v <= 0 || v > max) continue;
            out.put(src, max == 100 ? Math.round(v) + "%" : String.format(Locale.US, "%.1f", v));
        }
        return out;
    }

    /** Checks a key by asking for one well-known film. Blocking. */
    static boolean works(String key) {
        try {
            JSONObject o = new JSONObject(new String(Http.get("https://api.mdblist.com/imdb/movie/tt0111161?apikey=" + android.net.Uri.encode(key)), StandardCharsets.UTF_8));
            return o.has("ratings") || o.has("title");
        } catch (IOException | JSONException | RuntimeException refused) {
            return false;
        }
    }

    private static String read(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) { return new String(Http.readAll(in), StandardCharsets.UTF_8); }
    }
}
