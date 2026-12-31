package com.zgenmedia.tvhome;

import android.content.Context;

import org.json.JSONException;

import java.io.IOException;

/**
 * Tells Trakt about something watched to the end, or marked watched by hand, for a viewer who
 * is signed in there and hasn't turned it off. That is what lets the same history show in the
 * web version and on another TV.
 *
 * Films go as they are. An episode goes with its season and number; a show marked as a whole
 * is not sent, because Trakt would take it as every episode watched.
 */
final class TraktSend {
    private TraktSend() { }

    /** Episodes marked by hand, one or a whole season, each {season, episode}; or the marks taken back. */
    static void episodes(Context c, final String id, final java.util.List<int[]> numbers, final boolean on) {
        final Context app = c.getApplicationContext();
        final Prefs prefs = new Prefs(app);
        if (!prefs.traktSendWatched() || id == null || !id.startsWith("tt")) return;
        new Thread(() -> {
            TraktClient trakt = new TraktClient(app, prefs);
            if (!trakt.signedIn()) return;
            try { trakt.episodes(id, numbers, on, System.currentTimeMillis()); }
            catch (IOException | JSONException failed) { /* Phone TV's own marks have it; Trakt missed this one */ }
        }, "phonetv-trakt-marks").start();
    }

    /** @param episodeId the catalog's id for an episode ("tt0944947:1:2"), or null or empty for a film or a whole show */
    static void watched(Context c, final String id, final String type, String episodeId) {
        final Context app = c.getApplicationContext();
        final Prefs prefs = new Prefs(app);
        if (!prefs.traktSendWatched() || id == null || !id.startsWith("tt")) return;
        int season = 0, episode = 0;
        String[] parts = episodeId == null ? new String[0] : episodeId.split(":");
        if (parts.length >= 3) {
            try { season = Integer.parseInt(parts[parts.length - 2]); episode = Integer.parseInt(parts[parts.length - 1]); }
            catch (NumberFormatException odd) { season = episode = 0; }
        }
        final boolean film = "movie".equals(type);
        if (!film && (season <= 0 || episode <= 0)) return;
        final int s = season, e = episode;
        new Thread(() -> {
            TraktClient trakt = new TraktClient(app, prefs);
            if (!trakt.signedIn()) return;
            try { trakt.addToHistory(id, film, s, e, System.currentTimeMillis()); }
            catch (IOException | JSONException failed) { /* Phone TV's own history has it; Trakt missed this one */ }
        }, "phonetv-trakt-watched").start();
    }
}
