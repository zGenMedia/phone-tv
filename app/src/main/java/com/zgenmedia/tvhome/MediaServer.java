package com.zgenmedia.tvhome;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The viewer's own Jellyfin or Emby server. The two answer the same questions the same way.
 *
 * What is on it is listed as a source on the usual title pages, next to add-ons and playlists,
 * and its "continue" and "new" lists are rows on For you. Titles are matched by their IMDb
 * number, so one the server never identified doesn't show up.
 */
final class MediaServer {
    /** What its sources are listed under. */
    static final String NAME = "My server";
    private static final long INDEX_FOR = 30 * 60_000L;
    private static MediaServer shared;

    private final Prefs prefs;
    private final Map<String, String> byImdb = new HashMap<>(), imdbOf = new HashMap<>();
    private long indexed;

    static synchronized MediaServer of(Context c) {
        if (shared == null) shared = new MediaServer(new Prefs(c.getApplicationContext()));
        return shared;
    }

    private MediaServer(Prefs p) { prefs = p; }

    boolean on() { return !prefs.mediaServer("token").isEmpty(); }
    String name() { String n = prefs.mediaServer("name"); return n.isEmpty() ? NAME : n; }

    /** "192.168.1.5" or "http://host:8096/" as an address to ask. */
    static String address(String typed) {
        String t = typed.trim().replaceAll("/+$", "");
        if (t.isEmpty()) return "";
        if (!t.matches("(?i)https?://.*")) t = "http://" + t;
        return t.matches("(?i)http://[^/:]+") ? t + ":8096" : t;
    }

    private Map<String, String> headers(String token) {
        Map<String, String> h = new HashMap<>();
        String who = "MediaBrowser Client=\"Phone TV\", Device=\"Phone TV\", DeviceId=\"" + prefs.homeKey().substring(0, 12) + "\", Version=\"" + BuildConfig.VERSION_NAME + "\"" + (token.isEmpty() ? "" : ", Token=\"" + token + "\"");
        h.put("Authorization", who);
        h.put("X-Emby-Authorization", who);
        h.put("Accept", "application/json");
        if (!token.isEmpty()) h.put("X-Emby-Token", token);
        return h;
    }

    /** Signs in and keeps the token, never the password. Blocking. @return the server's name */
    String signIn(String typed, String user, String pass) throws IOException, JSONException {
        String at = address(typed);
        JSONObject got = new JSONObject(new String(Http.post(at + "/Users/AuthenticateByName", headers(""),
                new JSONObject().put("Username", user.trim()).put("Pw", pass).toString()), StandardCharsets.UTF_8));
        String token = got.optString("AccessToken");
        JSONObject who = got.optJSONObject("User");
        if (token.isEmpty() || who == null) throw new IOException("the server didn't let that name in");
        String name = "";
        try { name = new JSONObject(new String(Http.get(at + "/System/Info/Public", headers(""), 10_000), StandardCharsets.UTF_8)).optString("ServerName"); } catch (IOException | JSONException unnamed) { /* works without */ }
        prefs.setMediaServer(at, token, who.optString("Id"), name);
        forget();
        return name();
    }

    void signOut() { prefs.setMediaServer("", "", "", ""); forget(); }

    private synchronized void forget() { byImdb.clear(); imdbOf.clear(); indexed = 0; }

    private String ask(String path) throws IOException { return new String(Http.get(prefs.mediaServer("url") + path, headers(prefs.mediaServer("token")), 20_000), StandardCharsets.UTF_8); }
    private String user() { return "/Users/" + prefs.mediaServer("user"); }

    private static String imdb(JSONObject o) {
        JSONObject ids = o.optJSONObject("ProviderIds");
        if (ids == null) return "";
        String id = ids.optString("Imdb", ids.optString("imdb", ids.optString("IMDB")));
        return id.startsWith("tt") ? id : "";
    }

    /** What the server holds, by IMDb number: asked for once in a while, as it is one question for the whole library. */
    private synchronized void index() throws IOException, JSONException {
        if (System.currentTimeMillis() - indexed < INDEX_FOR) return;
        JSONArray all = new JSONObject(ask(user() + "/Items?Recursive=true&IncludeItemTypes=Movie,Series&Fields=ProviderIds&EnableImages=false&EnableUserData=false")).optJSONArray("Items");
        byImdb.clear(); imdbOf.clear();
        for (int i = 0; all != null && i < all.length(); i++) {
            JSONObject o = all.getJSONObject(i);
            String tt = imdb(o);
            if (!tt.isEmpty()) { byImdb.put(tt, o.optString("Id")); imdbOf.put(o.optString("Id"), tt); }
        }
        indexed = System.currentTimeMillis();
    }

    /** The server's copies of a film or an episode. Blocking. */
    List<Addons.Stream> streams(String type, String id) {
        List<Addons.Stream> out = new ArrayList<>();
        if (!on() || !id.startsWith("tt")) return out;
        try {
            index();
            String item;
            synchronized (this) { item = byImdb.get(id.contains(":") ? id.substring(0, id.indexOf(':')) : id); }
            if (item == null) return out;
            JSONObject found;
            int[] n = CatalogRepository.numbered(id);
            if (n == null) found = new JSONObject(ask(user() + "/Items/" + item + "?Fields=MediaSources"));
            else {
                found = null;
                JSONArray eps = new JSONObject(ask("/Shows/" + item + "/Episodes?UserId=" + prefs.mediaServer("user") + "&Season=" + n[0] + "&Fields=MediaSources")).optJSONArray("Items");
                for (int i = 0; eps != null && i < eps.length(); i++) {
                    JSONObject e = eps.getJSONObject(i);
                    if (e.optInt("ParentIndexNumber", n[0]) == n[0] && n[1] >= e.optInt("IndexNumber", -1) && n[1] <= e.optInt("IndexNumberEnd", e.optInt("IndexNumber", -1))) { found = e; break; }
                }
                if (found == null) return out;
            }
            JSONArray files = found.optJSONArray("MediaSources");
            for (int i = 0; files != null && i < files.length(); i++) {
                JSONObject f = files.getJSONObject(i);
                Addons.Stream s = new Addons.Stream();
                s.addon = NAME;
                s.name = name();
                String box = f.optString("Container", "mkv").split(",")[0];
                int high = 0;
                JSONArray parts = f.optJSONArray("MediaStreams");
                for (int k = 0; parts != null && k < parts.length(); k++) high = Math.max(high, parts.getJSONObject(k).optInt("Height"));
                s.size = f.optLong("Size");
                s.title = f.optString("Name", found.optString("Name")) + (high > 0 ? "\n" + (high > 1100 ? "2160p" : high > 730 ? "1080p" : high + "p") + "  " + box : "\n" + box);
                s.filename = f.optString("Name") + "." + box;
                s.url = prefs.mediaServer("url") + "/Videos/" + found.optString("Id") + "/stream." + box + "?static=true&MediaSourceId=" + Iptv.enc(f.optString("Id")) + "&api_key=" + prefs.mediaServer("token");
                out.add(s);
            }
        } catch (IOException | JSONException | RuntimeException away) { /* the server is off, or had nothing: the other sources may */ }
        return out;
    }

    /** What was left part-way on the server, or what is new on it. Blocking. */
    List<MediaItem> row(boolean resume) throws IOException, JSONException {
        index();
        String got = ask(user() + (resume ? "/Items/Resume?MediaTypes=Video&Limit=24&Fields=ProviderIds" : "/Items/Latest?Limit=24&IncludeItemTypes=Movie,Episode&GroupItems=true&Fields=ProviderIds"));
        JSONArray all = resume ? new JSONObject(got).optJSONArray("Items") : new JSONArray(got);
        List<MediaItem> out = new ArrayList<>();
        java.util.Set<String> had = new java.util.HashSet<>();
        for (int i = 0; all != null && i < all.length(); i++) {
            JSONObject o = all.getJSONObject(i);
            String kind = o.optString("Type");
            boolean show = !kind.equals("Movie"), episode = kind.equals("Episode");
            String tt;
            synchronized (this) { tt = episode ? imdbOf.get(o.optString("SeriesId")) : imdb(o); }
            if (tt == null || tt.isEmpty() || !had.add(tt)) continue;
            MediaItem m = MediaItem.catalog(tt, show ? "series" : "movie", episode ? o.optString("SeriesName") : o.optString("Name"), show ? "" : o.optString("ProductionYear"));
            JSONObject seen = o.optJSONObject("UserData");
            if (resume && seen != null) m.progressPercent = (int) Math.round(seen.optDouble("PlayedPercentage", 0));
            out.add(m);
        }
        return out;
    }
}
