package com.zgenmedia.tvhome;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * New episodes of the shows somebody here watches.
 *
 * The catalog lists every episode of a show with the day it airs. For each show in the
 * viewer's history, Continue watching or library, the episodes airing about now are picked
 * out: the ones from the last couple of days (easy to have missed) and the next few weeks.
 * A show's list is asked for at most twice a day and kept in between, so the row costs
 * nothing to draw and very little to keep current.
 */
final class Upcoming {

    static final class Coming {
        MediaItem show;
        int season, number;
        String name = "";
        long airs;
    }

    private static final long HOUR = 60 * 60_000L, DAY = 24 * HOUR;
    /** How often one show's episode list is asked for again. */
    private static final long CHECK_EVERY = 12 * HOUR;
    /** Aired this recently still counts as new; further ahead than this is not news yet. */
    static final long BEHIND = 2 * DAY, AHEAD = 30 * DAY;
    /** The most shows followed, most recently watched first. */
    static final int SHOWS = 40;

    private Upcoming() {}

    private static File file(Context c) { return new File(c.getFilesDir(), "upcoming.json"); }

    /** What was worked out last time, without asking anyone. Safe on the main thread; empty before the first check. */
    static List<Coming> remembered(Context c, List<MediaItem> shows, long now) {
        return collect(read(c), shows, now);
    }

    /**
     * Brings the kept lists up to date for these shows and says what is coming. Blocking; asks
     * the catalog only about shows it hasn't asked about lately.
     */
    static List<Coming> refresh(Context c, CatalogRepository catalog, List<MediaItem> shows, long now) {
        JSONObject kept = read(c);
        boolean changed = false;
        for (MediaItem show : shows) {
            JSONObject had = kept.optJSONObject(show.id);
            if (had != null && now - had.optLong("checked") < CHECK_EVERY) continue;
            try {
                CatalogRepository.Details d = catalog.details(show);
                JSONArray dated = new JSONArray();
                for (CatalogRepository.Episode e : d.episodes) {
                    long airs = CatalogRepository.airTime(e.released);
                    // Only what could matter before the next check is kept.
                    if (e.season == 0 || airs < now - BEHIND || airs > now + AHEAD + CHECK_EVERY) continue;
                    dated.put(new JSONObject().put("s", e.season).put("e", e.number).put("n", e.title == null ? "" : e.title).put("at", airs));
                }
                kept.put(show.id, new JSONObject().put("checked", now).put("episodes", dated));
                changed = true;
            } catch (IOException | JSONException | RuntimeException unanswered) {
                // Whatever was known before still stands; asked again next time.
            }
        }
        if (changed) write(c, kept, shows);
        return collect(kept, shows, now);
    }

    private static List<Coming> collect(JSONObject kept, List<MediaItem> shows, long now) {
        List<Coming> out = new ArrayList<>();
        for (MediaItem show : shows) {
            JSONObject had = kept.optJSONObject(show.id);
            JSONArray episodes = had == null ? null : had.optJSONArray("episodes");
            Coming soonest = null;
            for (int i = 0; episodes != null && i < episodes.length(); i++) {
                JSONObject e = episodes.optJSONObject(i);
                long airs = e == null ? 0 : e.optLong("at");
                if (airs < now - BEHIND || airs > now + AHEAD) continue;
                if (soonest != null && soonest.airs <= airs) continue;
                soonest = new Coming();
                soonest.show = show;
                soonest.season = e.optInt("s");
                soonest.number = e.optInt("e");
                soonest.name = e.optString("n");
                soonest.airs = airs;
            }
            // One card a show: its next episode, or the one just out.
            if (soonest != null) out.add(soonest);
        }
        Collections.sort(out, (a, b) -> Long.compare(a.airs, b.airs));
        return out;
    }

    private static JSONObject read(Context c) {
        try (FileInputStream in = new FileInputStream(file(c))) {
            return new JSONObject(new String(Http.readAll(in), StandardCharsets.UTF_8));
        } catch (IOException | JSONException none) {
            return new JSONObject();
        }
    }

    /** Keeps only the shows still followed, so the file doesn't grow with everything ever watched. */
    private static void write(Context c, JSONObject kept, List<MediaItem> shows) {
        JSONObject out = new JSONObject();
        try {
            for (MediaItem show : shows) if (kept.has(show.id)) out.put(show.id, kept.get(show.id));
            try (FileOutputStream f = new FileOutputStream(file(c))) { f.write(out.toString().getBytes(StandardCharsets.UTF_8)); }
        } catch (IOException | JSONException unsaved) {
            // Worked out again next time.
        }
    }

    /** "Today", "Tomorrow", "Yesterday", or the weekday and date. */
    static String when(Context c, long airs, long now) {
        java.util.Calendar day = java.util.Calendar.getInstance(), today = java.util.Calendar.getInstance();
        day.setTimeInMillis(airs);
        today.setTimeInMillis(now);
        for (java.util.Calendar each : new java.util.Calendar[]{day, today}) {
            each.set(java.util.Calendar.HOUR_OF_DAY, 12); each.set(java.util.Calendar.MINUTE, 0);
            each.set(java.util.Calendar.SECOND, 0); each.set(java.util.Calendar.MILLISECOND, 0);
        }
        long days = Math.round((day.getTimeInMillis() - today.getTimeInMillis()) / (double) DAY);
        if (days == 0) return c.getString(R.string.coming_today);
        if (days == 1) return c.getString(R.string.coming_tomorrow);
        if (days == -1) return c.getString(R.string.coming_yesterday);
        String date = android.text.format.DateFormat.format(days > -7 && days < 7 ? "EEEE" : "EEE, MMM d", airs).toString();
        return days < 0 ? c.getString(R.string.coming_aired, date) : date;
    }
}
