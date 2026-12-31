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

    /** Puts the question on the screen: whoever is showing the channel. */
    interface Asker {
        /** @return false when it can't be asked just now (nothing on screen, or something in the way) */
        boolean askToKeep(String what, Runnable yes);
    }
    /** How long the question waits. Left alone that long, it means no. */
    static final int ASK_SECONDS = 15;
    private java.lang.ref.WeakReference<Asker> asker = new java.lang.ref.WeakReference<>(null);
    void askThrough(Asker a) { asker = new java.lang.ref.WeakReference<>(a); }
    void askNoLonger(Asker a) { if (asker.get() == a) asker.clear(); }

    /** News and the like were said to be left out, once since Phone TV opened. */
    private boolean toldSkipped;

    /**
     * Called every so often while a channel is really playing (not paused, not still loading).
     *
     * @param ms how long it has been playing since the last call
     */
    void played(Iptv.Channel c, long ms) {
        if (c == null || ms <= 0 || !prefs.liveHistory()) return;
        final LiveGuide.Show s = LiveGuide.of(context).at(c.key, System.currentTimeMillis());
        if (s == null || s.title.isEmpty()) return;
        // The same airing on another channel (an HD and an SD copy, say) is one programme.
        final String airing = s.start + "|" + LiveGuide.plainName(s.title);
        if (done.contains(airing)) return;
        Long so = watched.get(airing);
        long total = (so == null ? 0 : so) + ms;
        watched.put(airing, total);
        if (total < needed(s, prefs.liveWatchedAfter())) return;
        watched.remove(airing);
        remember(airing);
        if (s.skip) {
            if (!toldSkipped && prefs.liveKeep() == Prefs.KEEP_YES) say(context.getString(R.string.live_not_added_kind));
            toldSkipped = true;
            return;
        }
        final String channel = c.name;
        new Thread(() -> record(s, channel), "phonetv-live-history").start();
    }

    /** A short word on screen about what was or wasn't added, for viewers who have that turned on. */
    private void say(final String words) {
        if (!prefs.liveNotices()) return;
        main.post(() -> android.widget.Toast.makeText(context, words, android.widget.Toast.LENGTH_LONG).show());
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
        final String title = LiveGuide.withoutEpisode(s.title);
        int season = s.season, episode = s.episode;
        if (season <= 0 || episode <= 0) {
            // A guide kept from before episodes were read, or one that only says it in its text.
            int[] n = LiveGuide.episodeIn(s.part);
            if (n == null) n = LiveGuide.episodeIn(s.title);
            if (n == null) n = LiveGuide.episodeIn(s.about);
            if (n != null) { season = n[0]; episode = n[1]; }
        }
        Epg.Show named = new Epg.Show();
        named.title = title;
        named.year = s.year;
        named.film = s.film;
        named.season = season;
        named.episode = episode;
        named.start = s.start;
        named.end = s.end;
        final String id;
        try { id = Epg.identify(named); }
        catch (IOException | JSONException e) { forget(s); return; } // no network just now: let it count again later
        if (id.isEmpty()) { if (prefs.liveKeep() == Prefs.KEEP_YES) say(context.getString(R.string.live_not_added, title)); return; }
        final boolean film = named.film;
        if (!film && (season <= 0 || episode <= 0) && !s.part.isEmpty()) {
            // No number anywhere, but the episode has a name: the catalog's list of episodes can turn it into one.
            try {
                int[] n = episodeNamed(id, s.part);
                if (n != null) { season = n[0]; episode = n[1]; }
            } catch (IOException | JSONException e) { /* stays without its number */ }
        }
        final boolean numbered = !film && season > 0 && episode > 0;
        final MediaItem item = MediaItem.catalog(id, film ? "movie" : "series", title, "");
        final String label = numbered ? Library.episodeLabel(season, episode) : "";
        final String what = numbered ? title + " · " + label : title;
        final int s1 = season, e1 = episode;
        final Runnable keep = () -> {
            Library.of(context).watched(item, label, context.getString(R.string.live_history_via, channel));
            new Thread(() -> tell(id, film, numbered, s1, e1, what), "phonetv-live-trakt").start();
        };
        main.post(() -> {
            if (prefs.liveKeep() == Prefs.KEEP_YES) { keep.run(); return; }
            Asker a = asker.get();
            if (prefs.liveKeep() == Prefs.KEEP_NO) return;
            if (a == null || !a.askToKeep(what, keep)) forget(s); // asked again after the same stretch, if it is still on
        });
    }

    /** Trakt hears of it too, for someone signed in, and the screen says it is in. */
    private void tell(String id, boolean film, boolean numbered, int season, int episode, String what) {
        boolean sent = false;
        if (prefs.liveToTrakt() && (film || numbered)) {
            TraktClient trakt = new TraktClient(context, prefs);
            if (trakt.signedIn()) {
                try { sent = trakt.addToHistory(id, film, season, episode, System.currentTimeMillis()); }
                catch (IOException | JSONException e) { /* Phone TV's own history has it; Trakt missed this one */ }
            }
        }
        say(context.getString(sent ? R.string.live_added_trakt : R.string.live_added, what)
                + (!film && !numbered ? " " + context.getString(R.string.live_added_no_episode) : ""));
    }

    /**
     * Which episode of a show has this name, going by the catalog's own list.
     *
     * @return {season, episode}, or null when no episode is called that
     */
    static int[] episodeNamed(String showId, String name) throws IOException, JSONException {
        String want = bare(name);
        if (want.length() < 3) return null;
        org.json.JSONObject meta = new org.json.JSONObject(new String(Http.get("https://v3-cinemeta.strem.io/meta/series/" + showId + ".json"),
                java.nio.charset.StandardCharsets.UTF_8)).optJSONObject("meta");
        org.json.JSONArray videos = meta == null ? null : meta.optJSONArray("videos");
        if (videos == null) return null;
        for (int i = 0; i < videos.length(); i++) {
            org.json.JSONObject v = videos.getJSONObject(i);
            String called = v.optString("name", v.optString("title"));
            int season = v.optInt("season"), episode = v.optInt("episode", v.optInt("number"));
            if (season > 0 && episode > 0 && bare(called).equals(want)) return new int[]{season, episode};
        }
        return null;
    }

    /** A name down to its letters and digits, with a trailing "(1)" or "Part 2" left off, so two spellings of it meet. */
    private static String bare(String name) {
        String n = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        n = n.replaceAll("\\(\\s*(part\\s*)?\\d+\\s*\\)\\s*$", "").replaceAll("[,:\\-]?\\s*part\\s*\\d+\\s*$", "");
        return java.text.Normalizer.normalize(n, java.text.Normalizer.Form.NFD).replaceAll("[^a-z0-9]", "");
    }

    private void forget(LiveGuide.Show s) {
        done.edit().remove(s.start + "|" + LiveGuide.plainName(s.title)).apply();
    }
}
