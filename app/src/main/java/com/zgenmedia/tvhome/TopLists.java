package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Top 10s posted on zGenMedia's site, where anyone can see them and vote for the best.
 *
 * A list is posted with a display name the viewer chooses (or none) and a key made on this
 * device, which is what lets the same device update or take down its own list later. The key
 * says nothing about who anyone is; the site keeps only a scrambled copy of it. The same key
 * counts this device's votes, one per list.
 */
final class TopLists {

    /** Where the site answers. Only a test points it anywhere else. */
    static String api = "https://zgenmedia.com/tv/scenes/api";
    static final String PAGE = "https://zgenmedia.com/tv/scenes/";
    private static final String KEY = "scenesDeviceKey", NAME = "scenesShownName", ASKED = "scenesPostAsked",
            POST = "scenesPost", OTHERS = "scenesFromOthers";

    /** One posted top 10, as the site gives it back. */
    static final class Posted {
        String id = "", titleId = "", kind = "movie", title = "", year = "", by = "";
        /** The poster's public name on the site, the same for all their lists; empty on lists from before it existed. */
        String who = "";
        int votes;
        boolean voted;
        /** The site already counted a vote from this connection today, so this one didn't add. */
        boolean once;
        final List<Scenes.Scene> scenes = new ArrayList<>();

        boolean mixed() { return Scenes.ALL.equals(titleId); }
    }

    private TopLists() {}

    // ------------------------------------------------------------ choices kept on this device

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("home", Context.MODE_PRIVATE); }

    /** Whether the viewer has been asked about posting yet; the question comes once. */
    static boolean asked(Context c) { return prefs(c).getBoolean(ASKED, false); }

    /** Post top 10s on the site when sharing them. Off means sharing sends the link and the list only. */
    static boolean posting(Context c) { return prefs(c).getBoolean(POST, false); }

    static void setPosting(Context c, boolean on) { prefs(c).edit().putBoolean(ASKED, true).putBoolean(POST, on).apply(); }

    /** The name shown with posted lists; empty shows none. */
    static String shownName(Context c) { return prefs(c).getString(NAME, ""); }

    static void setShownName(Context c, String name) {
        String n = name == null ? "" : name.trim();
        prefs(c).edit().putString(NAME, n.length() > 30 ? n.substring(0, 30) : n).apply();
    }

    /** Other people's top 10s on title pages. On unless turned off. */
    static boolean fromOthers(Context c) { return prefs(c).getBoolean(OTHERS, true); }

    static void setFromOthers(Context c, boolean on) { prefs(c).edit().putBoolean(OTHERS, on).apply(); }

    /**
     * Who this viewer is to the site: a random key made once on this device, mixed with the
     * profile, so two people sharing a TV each have their own lists. 64 hex characters.
     */
    static String owner(Context c) {
        SharedPreferences p = prefs(c);
        String key = p.getString(KEY, "");
        if (!key.matches("[a-f0-9]{40}")) {
            byte[] b = new byte[20];
            new SecureRandom().nextBytes(b);
            key = hex(b);
            p.edit().putString(KEY, key).apply();
        }
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            return hex(sha.digest((key + "|" + Profiles.currentId(c)).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException never) {
            return key;
        }
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format(java.util.Locale.US, "%02x", x));
        return s.toString();
    }

    // ------------------------------------------------------------ the site (call these off the main thread)

    /**
     * Posts a top 10, or updates the one this viewer already posted for the same title.
     *
     * @param key a title's id, or {@link Scenes#ALL} for the all-time top 10
     * @param m   the title; null for the all-time top 10
     * @return the list's id on the site
     */
    static String publish(Context c, String key, MediaItem m, List<Scenes.Scene> ten) throws IOException {
        try {
            JSONObject o = new JSONObject();
            boolean mixed = Scenes.ALL.equals(key);
            o.put("t", mixed ? "mixed" : (m.isShow() ? "series" : "movie")).put("id", mixed ? Scenes.ALL : m.id)
                    .put("by", shownName(c)).put("owner", owner(c));
            if (!mixed) o.put("n", m.title).put("y", m.year == null ? "" : m.year);
            JSONArray list = new JSONArray();
            for (Scenes.Scene s : ten) {
                JSONObject j = new JSONObject().put("at", s.atMs / 1000).put("name", s.name);
                int[] ep = CatalogRepository.numbered(s.episodeId);
                if (ep != null) j.put("s", ep[0]).put("e", ep[1]);
                if (mixed) j.put("t", s.titleId).put("n", s.title).put("k", "series".equals(s.type) ? "series" : "movie");
                list.put(j);
            }
            o.put("scenes", list);
            JSONObject r = answer(Http.post(api + "?do=publish", Collections.emptyMap(), o.toString()));
            String id = r.optString("list");
            if (!r.optBoolean("ok") || !id.matches("[a-z0-9]{6,12}")) throw new IOException("not posted: " + r.optString("why"));
            return id;
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** Takes a posted list down. True when the site had it and it is gone. */
    static boolean remove(Context c, String listId) throws IOException {
        try {
            JSONObject o = new JSONObject().put("l", listId).put("owner", owner(c));
            return answer(Http.post(api + "?do=remove", Collections.emptyMap(), o.toString())).optBoolean("ok");
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** Votes for a list, or takes the vote back when this viewer had voted. Returns the list with its new count. */
    static Posted vote(Context c, Posted p) throws IOException {
        try {
            JSONObject o = new JSONObject().put("l", p.id).put("voter", owner(c));
            JSONObject r = answer(Http.post(api + "?do=vote", Collections.emptyMap(), o.toString()));
            if (!r.optBoolean("ok")) throw new IOException("vote: " + r.optString("why"));
            p.votes = r.optInt("votes", p.votes);
            p.voted = r.optBoolean("voted", p.voted);
            p.once = "once".equals(r.optString("why"));
            return p;
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** One list by its id; null when it has been taken down. */
    static Posted one(Context c, String listId) throws IOException {
        if (!listId.matches("[a-z0-9]{6,12}")) return null;
        try {
            JSONObject r = answer(Http.get(fresh(api + "?do=list&l=" + listId + "&voter=" + owner(c))));
            return r.optBoolean("ok") ? read(r.optJSONObject("list")) : null;
        } catch (Http.StatusException gone) {
            if (gone.code == 404) return null;
            throw gone;
        }
    }

    /** Everyone's lists for a title (or {@link Scenes#ALL}), best-liked first. */
    static List<Posted> forTitle(Context c, String titleId) throws IOException {
        JSONObject r = answer(Http.get(fresh(api + "?do=title&id=" + android.net.Uri.encode(titleId) + "&voter=" + owner(c))));
        return readAll(r.optJSONArray("lists"));
    }

    /** Everything one person posted: their all-time top 10 first, then each film's. */
    static List<Posted> byPerson(Context c, String who) throws IOException {
        if (!who.matches("[a-f0-9]{12}")) return new ArrayList<>();
        return readAll(answer(Http.get(fresh(api + "?do=user&u=" + who + "&voter=" + owner(c)))).optJSONArray("lists"));
    }

    /** The best-liked lists anywhere, then the newest: [liked, newest]. */
    static List<List<Posted>> recent() throws IOException {
        JSONObject r = answer(Http.get(fresh(api + "?do=recent")));
        List<List<Posted>> out = new ArrayList<>();
        out.add(readAll(r.optJSONArray("liked")));
        out.add(readAll(r.optJSONArray("newest")));
        return out;
    }

    /**
     * The same address, asked for fresh. The host's cache would otherwise answer with an old
     * copy: old votes, or a list its owner already took down.
     */
    private static String fresh(String url) { return url + "&_=" + Long.toString(System.currentTimeMillis(), 36); }

    /** The web page for a posted list. */
    static String page(String listId) { return PAGE + "?l=" + listId; }

    // ------------------------------------------------------------ reading what the site says

    private static JSONObject answer(byte[] body) throws IOException {
        try {
            return new JSONObject(new String(body, StandardCharsets.UTF_8));
        } catch (JSONException e) {
            throw new IOException("not an answer from the site");
        }
    }

    private static List<Posted> readAll(JSONArray a) {
        List<Posted> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            Posted p = read(a.optJSONObject(i));
            if (p != null) out.add(p);
        }
        return out;
    }

    /**
     * A list as the site sends it. What comes from the site is checked like a shared link:
     * ids must look like ids, and a list that isn't ten good scenes isn't shown.
     */
    static Posted read(JSONObject o) {
        if (o == null) return null;
        Posted p = new Posted();
        p.id = o.optString("id");
        p.titleId = o.optString("title_id");
        p.kind = "series".equals(o.optString("kind")) ? "series" : "movie";
        p.title = clip(o.optString("title"), 160);
        p.year = clip(o.optString("year"), 12);
        p.by = clip(o.optString("by"), 30);
        p.who = o.optString("who").matches("[a-f0-9]{12}") ? o.optString("who") : "";
        p.votes = Math.max(0, o.optInt("votes"));
        p.voted = o.optBoolean("voted");
        if (!p.id.matches("[a-z0-9]{6,12}") || !(p.mixed() || p.titleId.matches("tt\\d{5,10}"))) return null;
        JSONArray list = o.optJSONArray("scenes");
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject j = list.optJSONObject(i);
            if (j == null) return null;
            Scenes.Scene s = new Scenes.Scene();
            if (p.mixed()) {
                s.titleId = j.optString("t");
                s.title = clip(j.optString("n"), 160);
                s.type = "series".equals(j.optString("k")) ? "series" : "movie";
                if (!s.titleId.matches("tt\\d{5,10}")) return null;
            } else {
                s.titleId = p.titleId;
                s.title = p.title;
                s.type = p.kind;
            }
            int season = j.optInt("s"), episode = j.optInt("e");
            if (season > 0 && episode > 0) {
                s.episodeId = s.titleId + ":" + season + ":" + episode;
                s.episodeLabel = Library.episodeLabel(s.episodeId);
            }
            s.atMs = Math.max(0, j.optLong("at")) * 1000;
            s.name = clip(j.optString("name"), 60);
            p.scenes.add(s);
        }
        return p.scenes.size() == Scenes.TOP ? p : null;
    }

    private static String clip(String s, int at) {
        String t = s == null ? "" : s.trim();
        return t.length() > at ? t.substring(0, at) : t;
    }
}
