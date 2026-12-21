package com.zgenmedia.tvhome;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where a title's picture can come from, in the order to try. A poster that one server is slow
 * with or doesn't have is asked of the next: the address the catalog gave, the same picture in
 * the server's other size, the picture service's second host, and, when the viewer has put in a
 * TMDB key, TMDB's own copy. A row no longer has gaps because one host had a bad minute.
 */
final class PictureSource {
    /** The viewer's TMDB key when there is one; the app sets it at start and when it changes. */
    static volatile String tmdbKey = "";

    private static final Pattern METAHUB = Pattern.compile("^https://(images|live)\\.metahub\\.space/(poster|background|logo)/(small|medium|large)/(tt\\d+)/img$");
    private static final Pattern IMDB = Pattern.compile("(tt\\d{6,10})");
    /** Hosts that just failed are tried last for a few minutes, so one that is down doesn't slow every picture. */
    private static final Map<String, Long> SLOW = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long SLOW_MS = 3 * 60_000L;
    private static final Map<String, String> TMDB_PATHS = java.util.Collections.synchronizedMap(new LinkedHashMap<String, String>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> e) { return size() > 800; }
    });

    private PictureSource() { }

    /** Every address worth trying for this picture, the given one first unless its host just failed. */
    static List<String> ways(String url) {
        List<String> out = new ArrayList<>();
        if (url == null || url.isEmpty()) return out;
        out.add(url);
        Matcher m = METAHUB.matcher(url);
        if (m.matches()) {
            String host = m.group(1), kind = m.group(2), size = m.group(3), id = m.group(4);
            String other = host.equals("images") ? "live" : "images";
            String otherSize = size.equals("small") ? "medium" : size.equals("medium") ? "small" : "medium";
            out.add("https://" + other + ".metahub.space/" + kind + "/" + size + "/" + id + "/img");
            out.add("https://" + host + ".metahub.space/" + kind + "/" + otherSize + "/" + id + "/img");
            if (!kind.equals("logo")) out.add("tmdb:" + kind + ":" + id);
            // No wide picture anywhere (small films often have none): the poster is better than a blank.
            if (kind.equals("background")) {
                out.add("https://images.metahub.space/poster/medium/" + id + "/img");
                out.add("https://live.metahub.space/poster/medium/" + id + "/img");
            }
        } else {
            // A catalog's own poster address: when it names the title, the picture service has one too.
            Matcher id = IMDB.matcher(url);
            if (id.find() && !url.contains("/background/") && !url.contains("/logo/")) {
                out.add("https://images.metahub.space/poster/medium/" + id.group(1) + "/img");
                out.add("tmdb:poster:" + id.group(1));
            }
        }
        // A host that failed a moment ago goes to the back of the line.
        List<String> first = new ArrayList<>(), last = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (String way : out) {
            Long at = SLOW.get(hostOf(way));
            if (at != null && now - at < SLOW_MS) last.add(way); else first.add(way);
        }
        first.addAll(last);
        return first;
    }

    /** The picture's bytes from the first place that has it. Null when none does. */
    static byte[] fetch(String url, int timeoutMs) { return fetch(url, timeoutMs, false); }

    /**
     * As above. With {@code plainOnly} a WebP copy is passed over for the next place's JPEG or
     * PNG, for a screen that can't draw WebP itself.
     */
    static byte[] fetch(String url, int timeoutMs, boolean plainOnly) {
        for (String way : ways(url)) {
            try {
                String address = way.startsWith("tmdb:") ? fromTmdb(way, timeoutMs) : way;
                if (address == null) continue;
                byte[] data = Http.get(address, new HashMap<String, String>(), timeoutMs);
                if (plainOnly && isWebp(data)) continue;
                if (data != null && data.length > 200) return data; // smaller than any real picture: an empty or error reply
            } catch (Http.StatusException gone) {
                // This place doesn't have it; the next may.
            } catch (IOException slow) {
                SLOW.put(hostOf(way), System.currentTimeMillis());
            } catch (RuntimeException odd) {
                // A malformed address from a catalog: skip it.
            }
        }
        return null;
    }

    static boolean isWebp(byte[] d) {
        return d != null && d.length > 12 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F' && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P';
    }

    private static String hostOf(String way) {
        if (way.startsWith("tmdb:")) return "api.themoviedb.org";
        int from = way.indexOf("://"), to = from < 0 ? -1 : way.indexOf('/', from + 3);
        return from < 0 ? way : way.substring(from + 3, to < 0 ? way.length() : to);
    }

    /** TMDB's picture for an IMDb id, looked up with the viewer's own key. Null without a key or a match. */
    private static String fromTmdb(String way, int timeoutMs) throws IOException {
        String key = tmdbKey;
        if (key == null || key.isEmpty()) return null;
        String[] parts = way.split(":");
        boolean poster = parts[1].equals("poster");
        String id = parts[2], known = TMDB_PATHS.get(way);
        if (known == null) {
            try {
                JSONObject o = new JSONObject(new String(Http.get("https://api.themoviedb.org/3/find/" + id + "?external_source=imdb_id&api_key=" + key,
                        new HashMap<String, String>(), timeoutMs), StandardCharsets.UTF_8));
                known = "";
                for (String list : new String[]{"movie_results", "tv_results"}) {
                    JSONArray a = o.optJSONArray(list);
                    if (a == null || a.length() == 0) continue;
                    String path = a.getJSONObject(0).optString(poster ? "poster_path" : "backdrop_path", "");
                    if (!path.isEmpty() && !"null".equals(path)) { known = path; break; }
                }
            } catch (JSONException e) { known = ""; }
            TMDB_PATHS.put(way, known);
        }
        return known.isEmpty() ? null : "https://image.tmdb.org/t/p/" + (poster ? "w342" : "w780") + known;
    }
}
