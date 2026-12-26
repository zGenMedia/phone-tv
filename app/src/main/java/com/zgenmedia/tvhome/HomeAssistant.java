package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Home Assistant, following what plays.
 *
 * Three ways to use it, from simplest:
 * <ul>
 *   <li><b>Dim a room.</b> Pick an area; its lights dim when something plays, come up a little on
 *       pause, and go back exactly as they were at the end (Home Assistant keeps a snapshot).</li>
 *   <li><b>Your own scenes.</b> Pick a scene or script for "playing", "paused" and "ended".</li>
 *   <li><b>Automations.</b> Every play, pause and end is also sent as an event,
 *       {@code phone_tv_playing}, {@code phone_tv_paused} and {@code phone_tv_stopped}, carrying the
 *       title, its kind, year and catalog id, so an automation can do anything with it.</li>
 * </ul>
 *
 * Setting up is the address (found by itself where it can be) and a long-lived access token,
 * pasted from a phone through the setup page. Everything stays on the home network.
 */
final class HomeAssistant {

    static final String SNAPSHOT = "scene.phone_tv_before";
    static final int DIM_PERCENT = 8, PAUSE_PERCENT = 45;
    static long restoreAfterMs = 5_000;
    /** The addresses Home Assistant usually answers at, tried in order when none is given. */
    static final String[] USUAL = {"http://homeassistant.local:8123", "http://homeassistant:8123"};

    private static final String K_URL = "haUrl", K_TOKEN = "haToken", K_AREA = "haArea", K_AREA_NAME = "haAreaName",
            K_PLAY = "haOnPlay", K_PAUSE = "haOnPause", K_END = "haOnEnd", K_EVENTS = "haEvents", K_DIM = "haDim",
            K_SNAPPED = "haSnapped";

    /** A scene, script or area to choose from. */
    static final class Choice {
        String id = "", name = "";
        @Override public String toString() { return name; }
    }

    /** What is playing, for the events automations receive. */
    static final class Playing {
        String title = "", type = "", year = "", id = "", episode = "";
    }

    private static HomeAssistant shared;
    private final SharedPreferences sp;
    private final Context context;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "phonetv-home");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> ending;

    static synchronized HomeAssistant of(Context c) {
        if (shared == null) shared = new HomeAssistant(c.getApplicationContext());
        return shared;
    }

    HomeAssistant(Context c) { context = c; sp = c.getSharedPreferences("home", Context.MODE_PRIVATE); }

    // ------------------------------------------------------------ settings

    boolean connected() { return !url().isEmpty() && !token().isEmpty(); }

    String url() { return sp.getString(K_URL, ""); }

    private String token() { return sp.getString(K_TOKEN, ""); }

    String areaName() { return sp.getString(K_AREA_NAME, ""); }

    /** Dim the chosen area while playing. On once an area is chosen. */
    boolean dims() { return sp.getBoolean(K_DIM, true) && !sp.getString(K_AREA, "").isEmpty(); }

    void setDims(boolean on) { sp.edit().putBoolean(K_DIM, on).apply(); }

    void setArea(Choice a) { sp.edit().putString(K_AREA, a.id).putString(K_AREA_NAME, a.name).putBoolean(K_DIM, true).apply(); }

    /** Events for automations. On unless turned off. */
    boolean events() { return sp.getBoolean(K_EVENTS, true); }

    void setEvents(boolean on) { sp.edit().putBoolean(K_EVENTS, on).apply(); }

    /** The scene or script run at each moment: "playing", "paused" or "ended". Empty for none. */
    String runs(String when) { return sp.getString(key(when), ""); }

    String runsName(String when) { return sp.getString(key(when) + "Name", ""); }

    void setRuns(String when, Choice c) {
        sp.edit().putString(key(when), c == null ? "" : c.id).putString(key(when) + "Name", c == null ? "" : c.name).apply();
    }

    private static String key(String when) { return "paused".equals(when) ? K_PAUSE : "ended".equals(when) ? K_END : K_PLAY; }

    void forget() {
        sp.edit().remove(K_URL).remove(K_TOKEN).remove(K_AREA).remove(K_AREA_NAME).remove(K_PLAY).remove(K_PAUSE).remove(K_END)
                .remove(K_PLAY + "Name").remove(K_PAUSE + "Name").remove(K_END + "Name").remove(K_SNAPPED).apply();
    }

    // ------------------------------------------------------------ setting up (off the main thread)

    /** Cleans up what was typed or pasted: "homeassistant.local:8123/lovelace" becomes "http://homeassistant.local:8123". */
    static String address(String typed) {
        String a = typed == null ? "" : typed.trim();
        if (a.isEmpty()) return "";
        if (!a.matches("(?i)https?://.*")) a = "http://" + a;
        a = a.replaceAll("/+$", "");
        int path = a.indexOf('/', a.indexOf("//") + 2);
        if (path > 0) a = a.substring(0, path); // a pasted dashboard link: just the server
        return a;
    }

    /**
     * The addresses worth trying for what was typed, best first. At home, Home Assistant answers
     * on port 8123. Behind a reverse proxy it has a name of its own and no port ("ha.example.com"),
     * and adding one would miss it; some do need it. So both are tried, whatever was typed.
     */
    static List<String> candidates(String typed) {
        String a = address(typed);
        List<String> out = new ArrayList<>();
        if (a.isEmpty()) return out;
        boolean said = typed.trim().matches("(?i)https?://.*"), safe = a.toLowerCase(java.util.Locale.US).startsWith("https://");
        String host = a.substring(a.indexOf("//") + 2), bare = host.replaceFirst(":\\d+$", "");
        boolean port = !host.equals(bare);
        boolean home = Lights.looksLocal(bare) || !bare.contains(".") || bare.matches("(?i).*\\.(local|lan|home|internal|home\\.arpa)");
        if (port) { out.add(a); out.add((safe ? "http://" : "https://") + host); }
        if (home) {
            if (said && !port) out.add(a);
            out.add("http://" + bare + ":8123");
            out.add("https://" + bare + ":8123");
            out.add("http://" + bare);
            out.add("https://" + bare);
        } else { // a name on the internet: https before plain http, so the token isn't sent in the open when it needn't be
            out.add("https://" + bare);
            out.add("https://" + bare + ":8123");
            out.add("http://" + bare + ":8123");
            out.add("http://" + bare);
        }
        return new ArrayList<>(new java.util.LinkedHashSet<>(out));
    }

    /** Where Home Assistant answers on this network, from the usual addresses; empty when none does. */
    static String find() {
        for (String u : USUAL) {
            try {
                Http.get(u + "/manifest.json", Collections.emptyMap(), 2_500);
                return u;
            } catch (IOException notHere) {
                // the next
            }
        }
        return "";
    }

    /**
     * Checks the address and token, and keeps them when Home Assistant accepts them.
     *
     * @return null when connected, or what went wrong, in words for the viewer
     */
    String connect(String typedUrl, String token, Context c) {
        List<String> tries = candidates(typedUrl);
        String t = token == null ? "" : token.trim().replaceAll("\\s+", "");
        if (tries.isEmpty()) return c.getString(R.string.ha_no_address);
        if (t.length() < 20) return c.getString(R.string.ha_no_token);
        String problem = null;
        for (String u : tries) {
            try {
                JSONObject r = new JSONObject(new String(Http.get(u + "/api/", auth(t), 5_000), StandardCharsets.UTF_8));
                if (r.has("message")) {
                    sp.edit().putString(K_URL, u).putString(K_TOKEN, t).apply();
                    return null;
                }
                if (problem == null) problem = c.getString(R.string.ha_not_ha, u);
            } catch (Http.StatusException e) {
                if (e.code == 401) return c.getString(R.string.ha_bad_token, u); // found it: only the token is wrong
                if (e.code == 400) problem = c.getString(R.string.ha_proxy_refused, u);
                else if (problem == null) problem = c.getString(R.string.ha_not_ha, u);
            } catch (JSONException e) {
                if (problem == null) problem = c.getString(R.string.ha_not_ha, u);
            } catch (IOException e) {
                // nothing there: the next
            }
        }
        return problem != null ? problem : c.getString(R.string.ha_no_answer, android.text.TextUtils.join(", ", tries));
    }

    /** Areas that have lights in them. */
    List<Choice> areas() throws IOException {
        // The template API is the one way to ask for areas over plain HTTP.
        String template = "{% set ns = namespace(out=[]) %}{% for a in areas() %}{% if area_entities(a) | select('match','light\\\\.') | list | count > 0 %}"
                + "{% set ns.out = ns.out + [{'id': a, 'name': area_name(a)}] %}{% endif %}{% endfor %}{{ ns.out | to_json }}";
        try {
            String body = new String(Http.post(url() + "/api/template", auth(token()), new JSONObject().put("template", template).toString(), 8_000), StandardCharsets.UTF_8);
            JSONArray a = new JSONArray(body);
            List<Choice> out = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Choice ch = new Choice();
                ch.id = o.optString("id");
                ch.name = o.optString("name", ch.id);
                out.add(ch);
            }
            return out;
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** Scenes and scripts, by their friendly names. */
    List<Choice> scenes() throws IOException {
        List<Choice> out = new ArrayList<>();
        try {
            JSONArray all = new JSONArray(new String(Http.get(url() + "/api/states", auth(token()), 8_000), StandardCharsets.UTF_8));
            for (int i = 0; i < all.length(); i++) {
                JSONObject s = all.getJSONObject(i);
                String id = s.optString("entity_id");
                if ((!id.startsWith("scene.") && !id.startsWith("script.")) || id.equals(SNAPSHOT)) continue;
                Choice c = new Choice();
                c.id = id;
                JSONObject at = s.optJSONObject("attributes");
                c.name = at == null ? id : at.optString("friendly_name", id);
                out.add(c);
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
        Collections.sort(out, (x, y) -> x.name.compareToIgnoreCase(y.name));
        return out;
    }

    // ------------------------------------------------------------ while something plays (any thread)

    /** Connected, and the lights part of Phone TV is switched on. */
    private boolean active() { return connected() && Features.on(context, Features.HOME); }

    void playing(final Playing what) {
        if (!active()) return;
        cancelEnd();
        worker.execute(() -> {
            try {
                if (dims()) {
                    if (!sp.getBoolean(K_SNAPPED, false)) snapshot();
                    lights(DIM_PERCENT);
                }
                run(runs("playing"));
                event("phone_tv_playing", what);
            } catch (IOException | RuntimeException unreachable) {
                // Home Assistant didn't answer: the film plays on.
            }
        });
    }

    void paused(final Playing what) {
        if (!active()) return;
        worker.execute(() -> {
            try {
                if (dims()) lights(PAUSE_PERCENT);
                run(runs("paused"));
                event("phone_tv_paused", what);
            } catch (IOException | RuntimeException unreachable) { /* left as it is */ }
        });
    }

    /** Ended or closed: after a moment (the next episode may start), the room goes back and "ended" runs. */
    synchronized void stopped(final Playing what) {
        if (!active()) return;
        cancelEnd();
        ending = worker.schedule(() -> {
            try {
                if (sp.getBoolean(K_SNAPPED, false)) {
                    service("scene", "turn_on", new JSONObject().put("entity_id", SNAPSHOT).put("transition", 3));
                    sp.edit().putBoolean(K_SNAPPED, false).apply();
                }
                run(runs("ended"));
                event("phone_tv_stopped", what);
            } catch (IOException | JSONException | RuntimeException unreachable) { /* tried again next time */ }
        }, restoreAfterMs, TimeUnit.MILLISECONDS);
    }

    private synchronized void cancelEnd() {
        if (ending != null) ending.cancel(false);
        ending = null;
    }

    /** Keeps how the area's lights are now, as a scene Home Assistant can put back. */
    private void snapshot() throws IOException {
        try {
            JSONArray lights = areaLights();
            if (lights.length() == 0) return;
            service("scene", "create", new JSONObject().put("scene_id", SNAPSHOT.substring(6)).put("snapshot_entities", lights));
            sp.edit().putBoolean(K_SNAPPED, true).apply();
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private JSONArray areaLights() throws IOException {
        String template = "{{ area_entities('" + sp.getString(K_AREA, "").replace("'", "") + "') | select('match','light\\\\.') | list | to_json }}";
        try {
            return new JSONArray(new String(Http.post(url() + "/api/template", auth(token()), new JSONObject().put("template", template).toString(), 6_000), StandardCharsets.UTF_8));
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** Dims only the lights that are on: a dark room stays dark. */
    private void lights(int percent) throws IOException {
        try {
            JSONArray on = new JSONArray();
            JSONArray all = areaLights();
            for (int i = 0; i < all.length(); i++) {
                String id = all.getString(i);
                JSONObject s = new JSONObject(new String(Http.get(url() + "/api/states/" + id, auth(token()), 5_000), StandardCharsets.UTF_8));
                if ("on".equals(s.optString("state"))) on.put(id);
            }
            if (on.length() == 0) return; // the room is dark: it stays dark, paused or not
            service("light", "turn_on", new JSONObject().put("entity_id", on).put("brightness_pct", percent).put("transition", 2));
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private void run(String entity) throws IOException {
        if (entity.isEmpty()) return;
        try {
            String domain = entity.startsWith("script.") ? "script" : "scene";
            service(domain, "turn_on", new JSONObject().put("entity_id", entity));
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private void event(String name, Playing what) throws IOException {
        if (!events() || what == null) return;
        try {
            JSONObject data = new JSONObject().put("title", what.title).put("type", what.type).put("year", what.year)
                    .put("id", what.id).put("episode", what.episode).put("device", android.os.Build.MODEL);
            Http.post(url() + "/api/events/" + name, auth(token()), data.toString(), 5_000);
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private void service(String domain, String service, JSONObject data) throws IOException {
        Http.post(url() + "/api/services/" + domain + "/" + service, auth(token()), data.toString(), 6_000);
    }

    private static Map<String, String> auth(String token) {
        Map<String, String> h = new HashMap<>();
        h.put("Authorization", "Bearer " + token);
        return h;
    }

    /** For tests: waits until everything asked so far has been sent. */
    void settle() {
        try { worker.submit(() -> { }).get(10, TimeUnit.SECONDS); } catch (Exception ignored) { /* best effort */ }
    }
}
