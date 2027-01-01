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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Where playback stopped in Phone TV's own player, for Continue watching.
 *
 * One entry per movie or show: a show remembers only its latest episode, the way a
 * person thinks of it ("I'm on season 2"). The stream link is kept too, so resuming
 * can skip the source picker; links from some add-ons expire, and then the picker
 * opens instead.
 */
final class Progress {
    /** Finished means at least this share watched; then the entry turns into "next episode". */
    static final float DONE = 0.90f;
    private static final int KEPT = 60;

    static final class Entry {
        String id;              // the movie's or show's IMDb id
        String type;            // "movie" or "series"
        String episodeId = "";  // "tt…:season:episode", empty for a movie
        String title = "", episodeLabel = "";
        String posterRef = "", backdropRef = "", logoRef = "";
        String url = "", addon = "";
        final Map<String, String> headers = new LinkedHashMap<>();
        long positionMs, durationMs, updatedAt;

        float fraction() { return durationMs <= 0 ? 0 : Math.min(1f, positionMs / (float) durationMs); }
        boolean finished() { return fraction() >= DONE; }

        MediaItem item() {
            MediaItem m = MediaItem.catalog(id, type, title, "");
            if (!posterRef.isEmpty()) m.posterRef = posterRef;
            if (!backdropRef.isEmpty()) m.backdropRef = backdropRef;
            if (!logoRef.isEmpty()) m.logoRef = logoRef;
            m.subtitle = episodeLabel;
            m.progressPercent = Math.round(fraction() * 100);
            m.viewOffsetMs = positionMs;
            return m;
        }
    }

    private static final ExecutorService DISK = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "phonetv-progress");
        t.setDaemon(true);
        return t;
    });
    private static Progress shared;
    private static String sharedProfile;

    private final File file;
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    /** The current profile's progress. Switching profiles switches the file. */
    static synchronized Progress of(Context c) {
        String profile = Profiles.currentId(c);
        if (shared == null || !profile.equals(sharedProfile)) {
            shared = new Progress(new File(c.getApplicationContext().getFilesDir(), Profiles.fileName("progress", profile)));
            sharedProfile = profile;
        }
        return shared;
    }

    Progress(File file) {
        this.file = file;
        load();
    }

    /** Another profile's positions, for a setup transfer. The current profile's come from {@link #of}. */
    static Progress forProfile(Context c, String profileId) {
        return new Progress(new File(c.getApplicationContext().getFilesDir(), Profiles.fileName("progress", profileId)));
    }

    synchronized Entry get(String id) { return entries.get(id); }

    /** The saved position for exactly this movie or episode, or 0. */
    synchronized long resumeAt(String id, String episodeId) {
        Entry e = entries.get(id);
        if (e == null || e.finished()) return 0;
        return (episodeId == null ? "" : episodeId).equals(e.episodeId) ? e.positionMs : 0;
    }

    synchronized void update(Entry e) {
        e.updatedAt = System.currentTimeMillis();
        entries.remove(e.id);
        entries.put(e.id, e);
        while (entries.size() > KEPT) entries.remove(entries.keySet().iterator().next());
        save();
    }

    synchronized void remove(String id) {
        entries.remove(id); // it may only have been on the row because Trakt has it part-way
        gone.remove(id);
        gone.put(id, System.currentTimeMillis());
        while (gone.size() > 200) gone.remove(gone.keySet().iterator().next());
        save();
    }

    /** What was finished or taken off the row here, and when, so an account can take it off the other devices. */
    private final Map<String, Long> gone = new LinkedHashMap<>();

    /** Reads that list back. It travels in an entry with no id, wich older versions pass over. */
    private static Map<String, Long> goneIn(String json) throws JSONException {
        Map<String, Long> out = new LinkedHashMap<>();
        JSONArray arr = new JSONArray(json);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i), g = o == null ? null : o.optJSONObject("gone");
            if (g != null) for (java.util.Iterator<String> it = g.keys(); it.hasNext(); ) { String k = it.next(); out.put(k, g.optLong(k)); }
        }
        return out;
    }

    /** As {@link #merge}, and what the person finished or removed on either side since goes from both. */
    synchronized void mergeAccount(String json) throws JSONException {
        for (Map.Entry<String, Long> e : goneIn(json).entrySet()) {
            Long mine = gone.get(e.getKey());
            if (mine == null || mine < e.getValue()) gone.put(e.getKey(), e.getValue());
        }
        merge(json);
        entries.values().removeIf(e -> { Long at = gone.get(e.id); return at != null && at >= e.updatedAt; });
        save();
    }

    /** Taken off Continue watching here, and not watched since: another service that still has it part-way doesn't put it back. */
    synchronized boolean removedSince(String id, long watchedAt) { Long at = gone.get(id); return at != null && at >= watchedAt; }

    /** Marked watched by hand: an episode left part-way becomes a finished one, so the row offers the next. */
    synchronized void finish(String id, String episodeId) {
        Entry e = entries.get(id);
        if (e == null || !e.episodeId.equals(episodeId) || e.finished()) return;
        e.positionMs = e.durationMs = 1;
        e.url = "";
        e.updatedAt = System.currentTimeMillis();
        save();
    }

    synchronized void forgetRemovals() { if (!gone.isEmpty()) { gone.clear(); save(); } }
    synchronized void startOver() { entries.clear(); gone.clear(); save(); }
    synchronized boolean isEmpty() { return entries.isEmpty(); }

    /** Unfinished things, most recent first. Finished episodes are handled as "next up" by the caller. */
    synchronized List<Entry> recent() {
        List<Entry> out = new ArrayList<>(entries.values());
        Collections.reverse(out);
        // Newest first by when each was last watched. The order they were stored in is only
        // right untill another device's positions are merged in, wich lands them out of place.
        Collections.sort(out, (a, b) -> Long.compare(b.updatedAt, a.updatedAt));
        return out;
    }

    private void load() {
        if (!file.exists()) return;
        try (FileInputStream in = new FileInputStream(file)) {
            String text = new String(Http.readAll(in), StandardCharsets.UTF_8);
            for (Entry e : parse(text)) entries.put(e.id, e);
            gone.putAll(goneIn(text));
        } catch (IOException | JSONException e) {
            //noinspection ResultOfMethodCallIgnored
            file.renameTo(new File(file.getPath() + ".damaged"));
        }
    }

    private static List<Entry> parse(String json) throws JSONException {
        List<Entry> out = new ArrayList<>();
        JSONArray arr = new JSONArray(json);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || o.optString("id").isEmpty()) continue; // one unreadable place doesn't lose the rest
            Entry e = new Entry();
            e.id = o.getString("id");
            e.type = o.optString("type", "movie");
            e.episodeId = o.optString("episodeId");
            e.title = o.optString("title");
            e.episodeLabel = o.optString("episodeLabel");
            e.posterRef = o.optString("poster");
            e.backdropRef = o.optString("backdrop");
            e.logoRef = o.optString("logo");
            e.url = o.optString("url");
            e.addon = o.optString("addon");
            JSONObject h = o.optJSONObject("headers");
            if (h != null) for (java.util.Iterator<String> k = h.keys(); k.hasNext(); ) { String key = k.next(); e.headers.put(key, h.optString(key)); }
            e.positionMs = o.optLong("position");
            e.durationMs = o.optLong("duration");
            e.updatedAt = o.optLong("updated");
            out.add(e);
        }
        return out;
    }

    /** Everything here as text, for a setup transfer. */
    synchronized String export() {
        try { return snapshot(); } catch (JSONException e) { return "[]"; }
    }

    /** What is part-way and in wich order, without how far along each is. */
    synchronized String face() {
        StringBuilder s = new StringBuilder();
        for (Entry e : recent()) s.append(e.id).append('|').append(e.episodeId).append('|').append(e.finished()).append('\n');
        return s.toString();
    }

    /**
     * Adds another device's positions to this one. Nothing here is removed: a title both
     * sides know keeps whichever position was saved more recently.
     */
    synchronized void merge(String json) throws JSONException {
        for (Entry theirs : parse(json)) {
            Entry mine = entries.get(theirs.id);
            if (mine == null || theirs.updatedAt > mine.updatedAt) entries.put(theirs.id, theirs);
        }
        save();
    }

    private String snapshot() throws JSONException {
        JSONArray arr = new JSONArray();
        for (Entry e : entries.values()) {
            arr.put(new JSONObject().put("id", e.id).put("type", e.type).put("episodeId", e.episodeId)
                    .put("title", e.title).put("episodeLabel", e.episodeLabel)
                    .put("poster", e.posterRef).put("backdrop", e.backdropRef).put("logo", e.logoRef)
                    .put("url", e.url).put("addon", e.addon).put("headers", new JSONObject(e.headers))
                    .put("position", e.positionMs).put("duration", e.durationMs).put("updated", e.updatedAt));
        }
        if (!gone.isEmpty()) arr.put(new JSONObject().put("id", "").put("gone", new JSONObject(gone)));
        return arr.toString();
    }

    private void save() {
        final String json;
        try { json = snapshot(); }
        catch (JSONException e) { return; }
        DISK.execute(() -> {
            File tmp = new File(file.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                return;
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(file);
        });
    }
}
