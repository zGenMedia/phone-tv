package com.zgenmedia.tvhome;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Favorite scenes: a moment in a movie or an episode, kept so it can be watched again.
 *
 * Each viewer (profile) has their own. A title with ten or more can have a top 10, in an
 * order the viewer chooses, which is what gets shared. A frame of the scene is kept beside
 * it as a small picture when the device lets the player's picture be copied; otherwise the
 * title's own artwork stands in.
 */
final class Scenes {

    /** Scenes this close together, in the same thing, are the same scene saved twice. */
    static final long SAME_SCENE_MS = 5_000;
    static final int TOP = 10;
    /** The key of the all-time top 10: ten scenes from any titles, in the viewer's order. */
    static final String ALL = "all";
    private static final int KEPT = 2_000;

    static final class Scene {
        String id = "", titleId = "", type = "movie", title = "";
        String episodeId = "", episodeLabel = "", name = "";
        String posterRef = "", backdropRef = "";
        long atMs, made;

        MediaItem item() {
            MediaItem m = MediaItem.catalog(titleId, type, title, "");
            if (!posterRef.isEmpty()) m.posterRef = posterRef;
            if (!backdropRef.isEmpty()) m.backdropRef = backdropRef;
            return m;
        }

        /** What the viewer called it, or "Scene at 1:02:33". */
        String label(Context c) { return name.isEmpty() ? c.getString(R.string.scene_at, clock(atMs)) : name; }
    }

    private static Scenes shared;
    private static String sharedProfile;
    private static final ExecutorService DISK = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "phonetv-scenes");
        t.setDaemon(true);
        return t;
    });

    private final File file, pictures;
    private final List<Scene> all = new ArrayList<>();
    private final Map<String, List<String>> tops = new LinkedHashMap<>();
    /** Where each top 10 was posted on the site, by the same key: so posting again updates it. */
    private final Map<String, String> posted = new LinkedHashMap<>();

    /** The scenes of whoever is watching now. */
    static synchronized Scenes of(Context c) {
        String profile = Profiles.currentId(c);
        if (shared == null || !profile.equals(sharedProfile)) {
            shared = forProfile(c, profile);
            sharedProfile = profile;
        }
        return shared;
    }

    static Scenes forProfile(Context c, String profileId) {
        File dir = c.getApplicationContext().getFilesDir();
        return new Scenes(new File(dir, Profiles.fileName("scenes", profileId)), new File(dir, "scenes"));
    }

    Scenes(File file, File pictures) {
        this.file = file;
        this.pictures = pictures;
        try (FileInputStream in = new FileInputStream(file)) {
            read(new String(Http.readAll(in), StandardCharsets.UTF_8), true);
        } catch (IOException | JSONException none) {
            // Nothing saved yet, or a file that can't be read: start with none rather than lose the app.
        }
    }

    // ------------------------------------------------------------ reading

    synchronized int count() { return all.size(); }

    /** The titles that have scenes, most recently added to first, each once. */
    synchronized List<MediaItem> titles() {
        Map<String, Scene> latest = new LinkedHashMap<>();
        List<Scene> newestFirst = new ArrayList<>(all);
        Collections.sort(newestFirst, (a, b) -> Long.compare(b.made, a.made));
        for (Scene s : newestFirst) if (!latest.containsKey(s.titleId)) latest.put(s.titleId, s);
        List<MediaItem> out = new ArrayList<>();
        for (Scene s : latest.values()) out.add(s.item());
        return out;
    }

    /** A title's scenes, in watching order: by episode, then by time. */
    synchronized List<Scene> forTitle(String titleId) {
        List<Scene> out = new ArrayList<>();
        for (Scene s : all) if (s.titleId.equals(titleId)) out.add(s);
        Collections.sort(out, Scenes::inWatchingOrder);
        return out;
    }

    /** The scenes of one movie, or of one episode. */
    synchronized List<Scene> forPlaying(String titleId, String episodeId) {
        String ep = episodeId == null ? "" : episodeId;
        List<Scene> out = new ArrayList<>();
        for (Scene s : forTitle(titleId)) if (s.episodeId.equals(ep)) out.add(s);
        return out;
    }

    synchronized Scene get(String id) {
        for (Scene s : all) if (s.id.equals(id)) return s;
        return null;
    }

    /** The title's top 10 in the viewer's order; empty when there isn't one. */
    synchronized List<Scene> top(String titleId) {
        List<Scene> out = new ArrayList<>();
        List<String> ids = tops.get(titleId);
        if (ids == null) return out;
        for (String id : ids) {
            Scene s = get(id);
            if (s != null) out.add(s);
        }
        return out;
    }

    /** Where a scene stands in its title's top 10, from 1; 0 when it isn't in it. */
    synchronized int rank(Scene s) {
        List<String> ids = tops.get(s.titleId);
        return ids == null ? 0 : ids.indexOf(s.id) + 1;
    }

    /** Where a scene stands in the all-time top 10, from 1; 0 when it isn't in it. */
    synchronized int allTimeRank(Scene s) {
        List<String> ids = tops.get(ALL);
        return ids == null ? 0 : ids.indexOf(s.id) + 1;
    }

    /** Every scene, newest first: what the all-time top 10 is picked from. */
    synchronized List<Scene> everything() {
        List<Scene> out = new ArrayList<>(all);
        Collections.sort(out, (a, b) -> Long.compare(b.made, a.made));
        return out;
    }

    /** The site's id for this top 10 once it has been posted; empty before. */
    synchronized String posted(String key) {
        String id = posted.get(key);
        return id == null ? "" : id;
    }

    synchronized void setPosted(String key, String listId) {
        if (listId == null || listId.isEmpty()) posted.remove(key); else posted.put(key, listId);
        save();
    }

    private static int inWatchingOrder(Scene a, Scene b) {
        int[] x = CatalogRepository.numbered(a.episodeId), y = CatalogRepository.numbered(b.episodeId);
        if (x != null && y != null && (x[0] != y[0] || x[1] != y[1])) return x[0] != y[0] ? Integer.compare(x[0], y[0]) : Integer.compare(x[1], y[1]);
        if (!a.episodeId.equals(b.episodeId)) return a.episodeId.compareTo(b.episodeId);
        return Long.compare(a.atMs, b.atMs);
    }

    // ------------------------------------------------------------ changing

    /**
     * Saves a scene. One within a few seconds of a scene already saved in the same movie or
     * episode is that scene: nothing new is added and the one already there comes back.
     *
     * @return the scene as kept, and whether it is new
     */
    synchronized Scene add(Scene s) {
        for (Scene had : all) {
            if (had.titleId.equals(s.titleId) && had.episodeId.equals(s.episodeId) && Math.abs(had.atMs - s.atMs) < SAME_SCENE_MS) return had;
        }
        if (s.made == 0) s.made = System.currentTimeMillis();
        if (s.id.isEmpty()) s.id = Long.toString(s.made, 36) + Integer.toString((int) (Math.random() * 1296), 36);
        all.add(s);
        while (all.size() > KEPT) remove(oldest().id);
        save();
        return s;
    }

    private Scene oldest() {
        Scene o = all.get(0);
        for (Scene s : all) if (s.made < o.made) o = s;
        return o;
    }

    synchronized void rename(String id, String name) {
        Scene s = get(id);
        if (s == null) return;
        s.name = name == null ? "" : name.trim();
        if (s.name.length() > 60) s.name = s.name.substring(0, 60);
        save();
    }

    /** Takes a scene away, and out of its title's top 10, which then no longer has ten. */
    synchronized void remove(String id) {
        Scene s = get(id);
        if (s == null) return;
        all.remove(s);
        for (String key : new String[]{s.titleId, ALL}) {
            List<String> ids = tops.get(key);
            if (ids != null && ids.remove(id) && ids.isEmpty()) tops.remove(key);
        }
        //noinspection ResultOfMethodCallIgnored
        picture(id).delete();
        save();
    }

    /**
     * Sets a top 10: exactly ten scenes, best first. For a title they must be its own scenes;
     * for {@link #ALL} they can come from anything. Anything else clears it.
     */
    synchronized void setTop(String key, List<String> ids) {
        List<String> kept = new ArrayList<>();
        for (String id : ids) {
            Scene s = get(id);
            if (s != null && (ALL.equals(key) || s.titleId.equals(key)) && !kept.contains(id)) kept.add(id);
        }
        if (kept.size() == TOP) tops.put(key, kept); else tops.remove(key);
        save();
    }

    /** Moves one place of a top 10 to another; the ones between shift by one. */
    synchronized void move(String key, int from, int to) {
        List<String> ids = tops.get(key);
        if (ids == null || from < 0 || to < 0 || from >= ids.size() || to >= ids.size() || from == to) return;
        ids.add(to, ids.remove(from));
        save();
    }

    /** Puts another scene in one place of a top 10, in place of the one there. */
    synchronized void replace(String key, int place, String id) {
        List<String> ids = tops.get(key);
        Scene s = get(id);
        if (ids == null || s == null || place < 0 || place >= ids.size() || ids.contains(id)) return;
        if (!ALL.equals(key) && !s.titleId.equals(key)) return;
        ids.set(place, id);
        save();
    }

    // ------------------------------------------------------------ the frame

    /** Where a scene's picture is kept. It may not exist. */
    File picture(String id) { return new File(pictures, id.replaceAll("[^A-Za-z0-9]", "") + ".jpg"); }

    void savePicture(String id, android.graphics.Bitmap frame) {
        if (frame == null) return;
        final android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(frame, 384, 384 * frame.getHeight() / Math.max(1, frame.getWidth()), true);
        DISK.execute(() -> {
            //noinspection ResultOfMethodCallIgnored
            pictures.mkdirs();
            try (FileOutputStream out = new FileOutputStream(picture(id))) {
                small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out);
            } catch (IOException noRoom) {
                // The title's artwork stands in.
            }
        });
    }

    // ------------------------------------------------------------ the file, and other devices

    synchronized String export() {
        try { return snapshot(); } catch (JSONException e) { return "{}"; }
    }

    /**
     * Adds another device's scenes to these. A scene already here is left as it is; a top 10
     * is taken from the other device only where this one has none for that title.
     *
     * @return how many scenes were new here
     */
    synchronized int merge(String json) {
        int before = all.size();
        try { read(json, false); } catch (JSONException unreadable) { return 0; }
        save();
        return all.size() - before;
    }

    private void read(String json, boolean ours) throws JSONException {
        JSONObject o = new JSONObject(json);
        JSONArray list = o.optJSONArray("scenes");
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject j = list.optJSONObject(i);
            if (j == null || j.optString("id").isEmpty() || j.optString("t").isEmpty()) continue; // one bad line doesn't cost the rest
            if (get(j.optString("id")) != null) continue;
            Scene s = new Scene();
            s.id = j.optString("id");
            s.titleId = j.optString("t");
            s.type = j.optString("type", "movie");
            s.title = j.optString("title");
            s.episodeId = j.optString("ep");
            s.episodeLabel = j.optString("epLabel");
            s.name = j.optString("name");
            s.posterRef = j.optString("poster");
            s.backdropRef = j.optString("backdrop");
            s.atMs = Math.max(0, j.optLong("at"));
            s.made = j.optLong("made");
            all.add(s);
        }
        JSONObject top = o.optJSONObject("top");
        for (java.util.Iterator<String> it = top == null ? null : top.keys(); it != null && it.hasNext(); ) {
            String title = it.next();
            if (!ours && tops.containsKey(title)) continue;
            JSONArray ids = top.optJSONArray(title);
            List<String> kept = new ArrayList<>();
            for (int i = 0; ids != null && i < ids.length(); i++) if (get(ids.optString(i)) != null) kept.add(ids.optString(i));
            if (kept.size() == TOP) tops.put(title, kept);
        }
        // A list posted from here belongs to this device: another device's posts stay its own.
        JSONObject was = ours ? o.optJSONObject("posted") : null;
        for (java.util.Iterator<String> it = was == null ? null : was.keys(); it != null && it.hasNext(); ) {
            String key = it.next(), id = was.optString(key);
            if (id.matches("[a-z0-9]{6,12}")) posted.put(key, id);
        }
    }

    private String snapshot() throws JSONException {
        JSONArray list = new JSONArray();
        for (Scene s : all) {
            list.put(new JSONObject().put("id", s.id).put("t", s.titleId).put("type", s.type).put("title", s.title)
                    .put("ep", s.episodeId).put("epLabel", s.episodeLabel).put("name", s.name)
                    .put("poster", s.posterRef).put("backdrop", s.backdropRef).put("at", s.atMs).put("made", s.made));
        }
        JSONObject top = new JSONObject();
        for (Map.Entry<String, List<String>> e : tops.entrySet()) top.put(e.getKey(), new JSONArray(e.getValue()));
        return new JSONObject().put("scenes", list).put("top", top).put("posted", new JSONObject(posted)).toString();
    }

    private void save() {
        final String snapshot;
        try { snapshot = snapshot(); } catch (JSONException e) { return; }
        DISK.execute(() -> {
            File temp = new File(file.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(snapshot.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                return;
            }
            //noinspection ResultOfMethodCallIgnored
            temp.renameTo(file);
        });
    }

    /** 754000 → "12:34"; 3753000 → "1:02:33". */
    static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }
}
