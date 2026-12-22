package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Keeps count of how long each programme on Live TV has really been watched, and once that
 * passes the viewer's mark, writes it into the history as watched: Phone TV's own, and Trakt's
 * when the viewer is signed in there and hasn't turned that off.
 *
 * A programme only has a name in the guide, so it is looked up in the catalog first. What the
 * catalog doesn't know (most news and sport) is left out, since the history has nothing to
 * show for it. Trakt is only told about films and about episodes the guide numbers: a show
 * sent without its episode would be marked watched from start to finish.
 */
final class LiveWatch {
    /** Minutes of watching that make a programme count; the viewer picks one. */
    static final int[] MARKS = Prefs.LIVE_MARKS;
    /** A programme shorter than twice the mark counts once half of it has been watched. */
    private static final long MINUTE = 60_000L;
    private static final int REMEMBERED = 200;

    private static LiveWatch shared;

    private final Context context;
    private final Prefs prefs;
    private final SharedPreferences done;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** Time watched so far, by airing. Only this session's: a restart starts the count again. */
    private final Map<String, Long> watched = new HashMap<>();

    static synchronized LiveWatch of(Context c) {
        if (shared == null) shared = new LiveWatch(c.getApplicationContext());
        return shared;
    }

    private LiveWatch(Context c) {
        context = c;
        prefs = new Prefs(c);
        done = c.getSharedPreferences("liveWatched", Context.MODE_PRIVATE);
    }

    /** How long this programme has to be watched before it counts. */
    static long needed(LiveGuide.Show s, int markMinutes) {
        long mark = markMinutes * MINUTE, runs = Math.max(0, s.end - s.start);
        return runs > 0 && runs < mark * 2 ? Math.max(MINUTE, runs / 2) : mark;
    }

    /**
     * Called every so often while a channel is really playing (not paused, not still loading).
     *
     * @param ms how long it has been playing since the last call
     */
    void played(Iptv.Channel c, long ms) {
        if (c == null || ms <= 0 || !prefs.liveHistory()) return;
        final LiveGuide.Show s = LiveGuide.of(context).at(c.key, System.currentTimeMillis());
        if (s == null || s.title.isEmpty() || s.skip) return;
        // The same airing on another channel (an HD and an SD copy, say) is one programme.
        final String airing = s.start + "|" + LiveGuide.plainName(s.title);
        if (done.contains(airing)) return;
        Long so = watched.get(airing);
        long total = (so == null ? 0 : so) + ms;
        watched.put(airing, total);
        if (total < needed(s, prefs.liveWatchedAfter())) return;
        watched.remove(airing);
        remember(airing);
        final String channel = c.name;
        new Thread(() -> record(s, channel), "phonetv-live-history").start();
    }

    private void remember(String airing) {
        SharedPreferences.Editor e = done.edit().putLong(airing, System.currentTimeMillis());
        Map<String, ?> all = done.getAll();
        if (all.size() > REMEMBERED) {
            // Airings from days ago can't come round again; the oldest half goes.
            long cut = System.currentTimeMillis() - 2 * 24 * 60 * MINUTE;
            for (Map.Entry<String, ?> old : all.entrySet()) if (old.getValue() instanceof Long && (Long) old.getValue() < cut) e.remove(old.getKey());
        }
        e.apply();
    }

    /** Finds the programme in the catalog and writes it down. Off the main thread. */
    private void record(LiveGuide.Show s, String channel) {
        Epg.Show named = new Epg.Show();
        named.title = s.title;
        named.year = s.year;
        named.film = s.film;
        named.season = s.season;
        named.episode = s.episode;
        named.start = s.start;
        named.end = s.end;
        final String id;
        try { id = Epg.identify(named); }
        catch (IOException | JSONException e) { forget(s); return; } // no network just now: let it count again later
        if (id.isEmpty()) return;
        final boolean film = named.film;
        final boolean numbered = !film && s.season > 0 && s.episode > 0;
        final MediaItem item = MediaItem.catalog(id, film ? "movie" : "series", s.title, "");
        final String episode = numbered ? Library.episodeLabel(s.season, s.episode) : "";
        main.post(() -> Library.of(context).watched(item, episode, context.getString(R.string.live_history_via, channel)));
        if (!prefs.liveToTrakt() || (!film && !numbered)) return;
        TraktClient trakt = new TraktClient(context, prefs);
        if (!trakt.signedIn()) return;
        try { trakt.addToHistory(id, film, s.season, s.episode, System.currentTimeMillis()); }
        catch (IOException | JSONException e) { /* Phone TV's own history has it; Trakt missed this one */ }
    }

    private void forget(LiveGuide.Show s) {
        done.edit().remove(s.start + "|" + LiveGuide.plainName(s.title)).apply();
    }
}
