package com.zgenmedia.tvhome;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/** The parts of the TV guide that Live TV shares: its settings names, how a guide writes the time, and finding a programme in the catalog. */
final class Epg {
    static final String GROUP_US_MAJOR = "us", GROUP_ALL = "all";
    private static final long MINUTE = 60_000L, HOUR = 60 * MINUTE;
    private Epg() { }

    static final class Show {
        String title = "", year = "";
        long start, end;
        boolean film;
        /** Which episode, when the guide numbers it; zero when it doesn't. */
        int season, episode;
    }

    /** "20260612203000 -0400" as a moment. */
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
        String id = findByName(s.title, s.year, !film);
        if (id.isEmpty()) {
            // An episode with a number is never a film; anything else may simply be filed the other way round.
            if (!film && (s.season > 0 || s.episode > 0)) return "";
            film = !film;
            id = findByName(s.title, s.year, !film);
        }
        if (!id.isEmpty()) s.film = film;
        return id;
    }

    /** The catalog's id for a name that matches exactly, give or take punctuation; the year decides among several. */
    static String findByName(String title, String year, boolean show) throws IOException, JSONException {
        if (title == null || title.trim().isEmpty()) return "";
        String kind = show ? "series" : "movie";
        JSONArray metas = new JSONObject(new String(Http.get("https://v3-cinemeta.strem.io/catalog/" + kind + "/top/search=" + android.net.Uri.encode(title.trim()) + ".json"), StandardCharsets.UTF_8)).optJSONArray("metas");
        String wanted = plain(title), first = "";
        for (int i = 0; metas != null && i < metas.length(); i++) {
            JSONObject m = metas.getJSONObject(i);
            String id = m.optString("id");
            if (!id.startsWith("tt") || !plain(m.optString("name")).equals(wanted)) continue;
            String released = m.optString("releaseInfo", m.optString("year", ""));
            if (year != null && year.length() == 4 && released.startsWith(year)) return id;
            if (first.isEmpty()) first = id;
        }
        return first;
    }

    private static String plain(String name) { return name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", ""); }
}
