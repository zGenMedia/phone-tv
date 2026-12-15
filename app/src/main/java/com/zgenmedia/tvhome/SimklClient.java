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
 * Simkl, a free tracker for movies, shows and anime, as a second place (besides Trakt) for
 * watchlists and things left part-way. Each viewer brings their own Client ID, made in a
 * minute at simkl.com/settings/developer, so nothing personal ships inside Phone TV.
 * Sign-in is Simkl's PIN flow: the TV shows a short code, the viewer types it at
 * simkl.com/pin on any phone or computer, and the app is let in.
 */
final class SimklClient {
    static final String API = "https://api.simkl.org";
    static final String PIN_URL = "https://simkl.com/pin";
    static final String DEVELOPER_URL = "https://simkl.com/settings/developer/new/";

    static final class Pin {
        String user;
        int intervalSec = 5;
        long expiresAt;
    }

    static final class SignInEnded extends IOException {
        SignInEnded(String why) { super(why); }
    }

    private final Prefs prefs;

    SimklClient(Context c, Prefs prefs) { this.prefs = prefs; }

    boolean hasClientId() { return !prefs.simklClientId().isEmpty(); }
    boolean signedIn() { return hasClientId() && !prefs.simklToken().isEmpty(); }

    Pin startSignIn() throws IOException, JSONException {
        JSONObject o = new JSONObject(get("/oauth/pin", false));
        if (!"OK".equals(o.optString("result"))) throw new IOException(o.optString("message", o.optString("error", "Simkl said no")));
        Pin p = new Pin();
        p.user = o.getString("user_code");
        p.intervalSec = Math.max(2, o.optInt("interval", 5));
        p.expiresAt = System.currentTimeMillis() + o.optInt("expires_in", 900) * 1000L;
        return p;
    }

    /** True once the viewer typed the code in (the sign-in is then kept), false while Simkl waits. */
    boolean pollSignIn(Pin p) throws IOException, JSONException {
        if (System.currentTimeMillis() > p.expiresAt) throw new SignInEnded("expired");
        JSONObject o = new JSONObject(get("/oauth/pin/" + android.net.Uri.encode(p.user), false));
        if ("OK".equals(o.optString("result")) && !o.optString("access_token").isEmpty()) {
            prefs.setSimklToken(o.optString("access_token"));
            try {
                JSONObject me = new JSONObject(get("/users/settings", true)).optJSONObject("user");
                if (me != null) prefs.setSimklAccount(me.optString("name"));
            } catch (IOException | JSONException ignored) { /* the name is only for the Settings line */ }
            return true;
        }
        if (o.has("device_code") && !"DEVICE_CODE".equals(o.optString("device_code"))) throw new SignInEnded("gone");
        return false;
    }

    void signOut() { prefs.setSimklToken(""); prefs.setSimklAccount(""); }

    /** One home row per list the viewer switched on, newest first. */
    List<TraktClient.TraktRow> rows(List<String> errors) {
        List<TraktClient.TraktRow> out = new ArrayList<>();
        if (!signedIn()) return out;
        String[][] wanted = {
                {"watching", "Simkl · Watching", prefs.simklWatching() ? "1" : ""},
                {"plantowatch", "Simkl · Plan to watch", prefs.simklPlanned() ? "1" : ""},
                {"hold", "Simkl · On hold", prefs.simklOnHold() ? "1" : ""},
        };
        for (String[] w : wanted) {
            if (w[2].isEmpty()) continue;
            try {
                List<MediaItem> items = parseItems(new JSONObject(get("/sync/all-items/" + w[0], true)));
                if (!items.isEmpty()) out.add(new TraktClient.TraktRow(w[1], items));
            } catch (IOException | JSONException e) {
                errors.add("Simkl " + w[0] + ": " + CatalogRepository.describe(e));
            }
        }
        return out;
    }

    /** Things paused part-way in any app that reports to Simkl, with how far along they are. */
    List<MediaItem> paused() throws IOException, JSONException {
        List<MediaItem> out = new ArrayList<>();
        if (!signedIn() || !prefs.simklPaused()) return out;
        JSONArray arr = new JSONArray(get("/sync/playback", true));
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            boolean movie = "movie".equals(o.optString("type"));
            JSONObject about = o.optJSONObject(movie ? "movie" : "show");
            if (about == null) about = o.optJSONObject("anime");
            MediaItem m = item(about, movie ? "movie" : "series");
            if (m == null) continue;
            m.progressPercent = (int) Math.round(o.optDouble("progress", 0));
            JSONObject ep = o.optJSONObject("episode");
            m.subtitle = (ep == null ? "" : Library.episodeLabel(ep.optInt("season"), ep.optInt("number")) + "  ·  ") + "Simkl";
            out.add(m);
        }
        return out;
    }

    /** The all-items reply: movies, shows and anime, each wrapped with its watch state. */
    static List<MediaItem> parseItems(JSONObject o) {
        List<MediaItem> out = new ArrayList<>();
        String[][] kinds = {{"movies", "movie", "movie"}, {"shows", "show", "series"}, {"anime", "show", "series"}};
        for (String[] k : kinds) {
            JSONArray arr = o.optJSONArray(k[0]);
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject entry = arr.optJSONObject(i);
                if (entry == null) continue;
                JSONObject about = entry.optJSONObject(k[1]);
                if (about == null) about = entry.optJSONObject("anime");
                MediaItem m = item(about, k[2]);
                if (m == null) continue;
                String next = entry.optString("next_to_watch", "");
                if (!next.isEmpty() && !"null".equals(next)) m.subtitle = next;
                m.listedAt = stamp(entry.optString("last_watched_at", entry.optString("added_to_watchlist_at", "")));
                out.add(m);
            }
        }
        java.util.Collections.sort(out, (a, b) -> Long.compare(b.listedAt, a.listedAt));
        return out;
    }

    private static MediaItem item(JSONObject about, String type) {
        if (about == null) return null;
        JSONObject ids = about.optJSONObject("ids");
        String imdb = ids == null ? "" : ids.optString("imdb", "");
        if (!imdb.startsWith("tt")) return null; // the catalogs and artwork go by IMDb id
        MediaItem m = MediaItem.catalog(imdb, type, about.optString("title"),
                about.isNull("year") || !about.has("year") ? "" : String.valueOf(about.optInt("year")));
        m.posterRef = "https://images.metahub.space/poster/small/" + imdb + "/img";
        m.backdropRef = "https://images.metahub.space/background/medium/" + imdb + "/img";
        m.logoRef = "https://images.metahub.space/logo/medium/" + imdb + "/img";
        return m.title.isEmpty() ? null : m;
    }

    private static long stamp(String iso) {
        if (iso == null || iso.length() < 19) return 0;
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        try { return f.parse(iso.substring(0, 19)).getTime(); } catch (java.text.ParseException e) { return 0; }
    }

    private String get(String path, boolean asUser) throws IOException {
        String id = prefs.simklClientId();
        String url = API + path + (path.contains("?") ? "&" : "?") + "client_id=" + android.net.Uri.encode(id)
                + "&app-name=phonetv&app-version=" + android.net.Uri.encode(BuildConfig.VERSION_NAME);
        Map<String, String> h = new HashMap<>();
        h.put("Content-Type", "application/json");
        h.put("simkl-api-key", id);
        h.put("User-Agent", "phonetv/" + BuildConfig.VERSION_NAME);
        if (asUser) h.put("Authorization", "Bearer " + prefs.simklToken());
        return new String(Http.get(url, h, 15_000), StandardCharsets.UTF_8);
    }
}
