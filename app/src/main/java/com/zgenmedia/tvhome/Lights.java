package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The room's lights, following what plays: down (or off, or in the film's own color) when it
 * starts, partly up on pause, and back to exactly how they were when it ends.
 *
 * Lights are reached through a Philips Hue bridge on the home network, the hub most home
 * lighting apps control as well. Setting up is finding the bridge, pressing its button once,
 * and picking the room. Everything stays on the home network: nothing goes through any
 * outside service except the one look-up that finds the bridge's address.
 */
final class Lights {

    /** What the lights do while something plays. */
    static final int LEAVE = 0, DIM = 1, OFF = 2, FILM = 3;
    /** Brightness out of 254: low enough to watch by, enough to find the remote. */
    static final int DIM_LEVEL = 20, PAUSE_LEVEL = 110;
    /** After the end, how long to wait before the lights come back: the next episode may be starting. */
    static long restoreAfterMs = 5_000;
    static final String FIND = "https://discovery.meethue.com/";

    private static final String K_ADDRESS = "lightsBridge", K_USER = "lightsUser", K_ROOM = "lightsRoom",
            K_ROOM_NAME = "lightsRoomName", K_MODE = "lightsMode", K_PAUSE = "lightsOnPause", K_BEFORE = "lightsBefore",
            K_CERT = "lightsCert";

    /** A bridge found on the network. */
    static final class Bridge {
        String id = "", address = "";
        @Override public String toString() { return address; }
    }

    /** A room (or zone) on the bridge, and its lights. */
    static final class Room {
        String id = "", name = "";
        final List<String> lights = new ArrayList<>();
        @Override public String toString() { return name; }
    }

    private static Lights shared;
    private final SharedPreferences sp;
    private final Context context;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "phonetv-lights");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> restoring;
    /** Where the bridge answers. "http://" and its address, unless a test points it elsewhere. */
    private String base;

    static synchronized Lights of(Context c) {
        if (shared == null) shared = new Lights(c.getApplicationContext());
        return shared;
    }

    Lights(Context c) {
        context = c;
        sp = c.getSharedPreferences("home", Context.MODE_PRIVATE);
        String a = sp.getString(K_ADDRESS, "");
        base = a.isEmpty() ? "" : at(a);
    }

    /** Older pairings were kept as a bare address. Bridges answer on https now; {@link #ask} falls back for the first ones. */
    private static String at(String address) { return address.startsWith("http") ? address : "https://" + address; }

    // ------------------------------------------------------------ settings

    /** Paired with a bridge, with a room chosen. */
    boolean connected() { return !sp.getString(K_USER, "").isEmpty() && !sp.getString(K_ROOM, "").isEmpty(); }

    /** Connected and set to do something while playing. */
    boolean following() { return connected() && mode() != LEAVE && Features.on(context, Features.HOME); }

    int mode() { return sp.getInt(K_MODE, DIM); }

    void setMode(int m) { sp.edit().putInt(K_MODE, m).apply(); }

    boolean upOnPause() { return sp.getBoolean(K_PAUSE, true); }

    void setUpOnPause(boolean on) { sp.edit().putBoolean(K_PAUSE, on).apply(); }

    String roomName() { return sp.getString(K_ROOM_NAME, ""); }

    String bridgeAddress() { return sp.getString(K_ADDRESS, "").replaceFirst("^https?://", ""); }

    void setRoom(Room r) { sp.edit().putString(K_ROOM, r.id).putString(K_ROOM_NAME, r.name).apply(); }

    /** Puts the lights back if a film had changed them, then forgets the bridge. */
    void disconnect() {
        cancelRestore();
        worker.execute(() -> { restore(); forget(); });
        // Until the worker gets there, nothing more is sent: the settings already read as disconnected.
        sp.edit().remove(K_ROOM).apply();
    }

    /** Forgets the bridge. The lights are left as they are. */
    void forget() {
        sp.edit().remove(K_ADDRESS).remove(K_USER).remove(K_ROOM).remove(K_ROOM_NAME).remove(K_BEFORE).remove(K_CERT).apply();
        base = "";
    }

    // ------------------------------------------------------------ setting up (off the main thread)

    /** Bridges on this network, as Philips' look-up service knows them. Empty when there are none. */
    static List<Bridge> find() throws IOException { return find(FIND); }

    static List<Bridge> find(String from) throws IOException {
        List<Bridge> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(new String(Http.get(from, Collections.emptyMap(), 8_000), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Bridge b = new Bridge();
                b.id = o.optString("id");
                b.address = o.optString("internalipaddress");
                if (looksLocal(b.address)) out.add(b);
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
        return out;
    }

    /**
     * Every bridge that can be found: Philips' look-up first, since it is quick, and when that
     * knows none that really answers, each address on this network is tried. The look-up misses
     * bridges that aren't online, and turns away homes that asked it too often.
     */
    static List<Bridge> findAll(String mine) {
        List<Bridge> out = new ArrayList<>();
        try { for (Bridge b : find()) if (!HueWire.reach(b.address, 4_000).isEmpty()) out.add(b); }
        catch (IOException none) { /* on to the network itself */ }
        if (!out.isEmpty() || !looksLocal(mine)) return out;
        for (String at : HueWire.sweep(mine.substring(0, mine.lastIndexOf('.') + 1), 443)) {
            Bridge b = new Bridge();
            b.address = at;
            out.add(b);
        }
        return out;
    }

    /** A bridge's address must be on the home network: the look-up is never trusted to send us anywhere else. */
    static boolean looksLocal(String ip) {
        return ip != null && (ip.matches("10(\\.\\d{1,3}){3}") || ip.matches("192\\.168(\\.\\d{1,3}){2}")
                || ip.matches("172\\.(1[6-9]|2\\d|3[01])(\\.\\d{1,3}){2}") || ip.matches("169\\.254(\\.\\d{1,3}){2}"));
    }

    /**
     * Asks the bridge to let Phone TV in. Until its button has been pressed it says no, and this
     * returns false; ask again every couple of seconds while the viewer goes to press it.
     */
    boolean pair(String address, String device) throws IOException {
        String where = HueWire.reach(address, 6_000);
        if (where.isEmpty()) throw new IOException("no bridge at " + address);
        try {
            // The bridge takes no more than 19 letters for the device, and refuses the whole request over it.
            String model = device.replaceAll("[^A-Za-z0-9 ]", "").trim();
            JSONObject ask = new JSONObject().put("devicetype", "phone_tv#" + (model.isEmpty() ? "tv" : model.length() > 19 ? model.substring(0, 19) : model));
            String[] cert = {""};
            JSONArray r = new JSONArray(HueWire.ask("POST", where, "/api", ask.toString(), "", cert, 6_000));
            JSONObject first = r.optJSONObject(0);
            String user = first == null ? "" : first.optJSONObject("success") == null ? "" : first.optJSONObject("success").optString("username");
            if (user.isEmpty()) return false; // 101: the button hasn't been pressed yet
            sp.edit().putString(K_ADDRESS, where).putString(K_USER, user).putString(K_CERT, cert[0]).apply();
            base = where;
            return true;
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** The bridge's rooms and zones, with the lights in each. */
    List<Room> rooms() throws IOException {
        List<Room> out = new ArrayList<>();
        JSONObject groups = getObject("/groups");
        for (Iterator<String> it = groups.keys(); it.hasNext(); ) {
            String id = it.next();
            JSONObject g = groups.optJSONObject(id);
            if (g == null) continue;
            String type = g.optString("type");
            if (!"Room".equals(type) && !"Zone".equals(type) && !"Entertainment".equals(type)) continue;
            Room r = new Room();
            r.id = id;
            r.name = g.optString("name", id);
            JSONArray l = g.optJSONArray("lights");
            for (int i = 0; l != null && i < l.length(); i++) r.lights.add(l.optString(i));
            if (!r.lights.isEmpty()) out.add(r);
        }
        return out;
    }

    // ------------------------------------------------------------ while something plays (any thread)

    /**
     * Playback started (or picked up after a pause). The first time, how each light is now is
     * kept, so the end can put it back exactly.
     *
     * @param art the film's backdrop, for {@link #FILM}; may be null
     */
    void playing(final String art) {
        if (!following()) return;
        cancelRestore();
        worker.execute(() -> {
            try {
                if (sp.getString(K_BEFORE, "").isEmpty()) remember();
                if (wereOn()) apply(mode(), art); // a room already dark is left dark
            } catch (IOException | RuntimeException unreachable) {
                // The bridge didn't answer: the film plays on, the lights stay as they were.
            }
        });
    }

    /** Paused: enough light to get a drink by. */
    void paused() {
        if (!following() || !upOnPause()) return;
        worker.execute(() -> {
            if (!wereOn()) return;
            try { group(new JSONObject().put("on", true).put("bri", PAUSE_LEVEL).put("transitiontime", 10)); }
            catch (IOException | JSONException | RuntimeException unreachable) { /* left as they are */ }
        });
    }

    /** It ended or was closed: after a moment (the next episode may start), the lights go back to how they were. */
    synchronized void stopped() {
        if (!connected() || sp.getString(K_BEFORE, "").isEmpty()) return;
        cancelRestore();
        restoring = worker.schedule(this::restore, restoreAfterMs, TimeUnit.MILLISECONDS);
    }

    private synchronized void cancelRestore() {
        if (restoring != null) restoring.cancel(false);
        restoring = null;
    }

    /** The player's Lights button: change them now, for this time only. LEAVE puts them back as they were. */
    void now(final int m, final String art) {
        if (!connected()) return;
        cancelRestore();
        worker.execute(() -> {
            try {
                if (m == LEAVE) { restore(); return; }
                if (sp.getString(K_BEFORE, "").isEmpty()) remember();
                apply(m, art);
            } catch (IOException | RuntimeException unreachable) { /* left as they are */ }
        });
    }

    private void apply(int m, String art) throws IOException {
        try {
            JSONObject act = new JSONObject().put("transitiontime", 20);
            if (m == OFF) act.put("on", false);
            else {
                act.put("on", true).put("bri", DIM_LEVEL);
                double[] xy = m == FILM ? filmColor(art) : null;
                if (xy != null) act.put("xy", new JSONArray().put(xy[0]).put(xy[1]));
            }
            group(act);
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** Whether any of the room's lights was on before the film. */
    private boolean wereOn() {
        try {
            JSONObject kept = new JSONObject(sp.getString(K_BEFORE, "{}"));
            for (Iterator<String> it = kept.keys(); it.hasNext(); ) {
                JSONObject s = kept.optJSONObject(it.next());
                if (s != null && s.optBoolean("on")) return true;
            }
        } catch (JSONException unreadable) { /* as if none were */ }
        return false;
    }

    /** Keeps each light's state as it is now. Kept on disk too, so lights can be put back even if the app was closed mid-film. */
    private void remember() throws IOException {
        JSONObject all = getObject("/lights"), kept = new JSONObject();
        try {
            for (String id : roomLights(all)) {
                JSONObject light = all.optJSONObject(id), state = light == null ? null : light.optJSONObject("state");
                if (state == null) continue;
                JSONObject s = new JSONObject().put("on", state.optBoolean("on"));
                if (state.has("bri")) s.put("bri", state.optInt("bri"));
                String colorMode = state.optString("colormode");
                if ("xy".equals(colorMode) && state.optJSONArray("xy") != null) s.put("xy", state.optJSONArray("xy"));
                else if ("ct".equals(colorMode) && state.has("ct")) s.put("ct", state.optInt("ct"));
                else if ("hs".equals(colorMode)) s.put("hue", state.optInt("hue")).put("sat", state.optInt("sat"));
                kept.put(id, s);
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
        sp.edit().putString(K_BEFORE, kept.toString()).apply();
    }

    private List<String> roomLights(JSONObject all) {
        String room = sp.getString(K_ROOM, "");
        List<String> ids = new ArrayList<>();
        try {
            JSONObject g = getObject("/groups/" + room);
            JSONArray l = g.optJSONArray("lights");
            for (int i = 0; l != null && i < l.length(); i++) ids.add(l.optString(i));
        } catch (IOException fallback) {
            for (Iterator<String> it = all.keys(); it.hasNext(); ) ids.add(it.next());
        }
        return ids;
    }

    /** Puts every light back as it was before the film. */
    void restore() {
        String before = sp.getString(K_BEFORE, "");
        if (before.isEmpty()) return;
        try {
            JSONObject kept = new JSONObject(before);
            for (Iterator<String> it = kept.keys(); it.hasNext(); ) {
                String id = it.next();
                JSONObject s = kept.optJSONObject(id);
                if (s == null) continue;
                s.put("transitiontime", 30);
                if (!s.optBoolean("on")) s = new JSONObject().put("on", false).put("transitiontime", 30);
                put("/lights/" + id + "/state", s);
            }
            sp.edit().remove(K_BEFORE).apply();
        } catch (IOException | JSONException | RuntimeException unreachable) {
            // Kept for next time: the lights go back once the bridge answers again.
        }
    }

    // ------------------------------------------------------------ the film's color

    /** The film's strongest color, as a Hue color point; null when there is no picture or no color in it. */
    static double[] filmColor(String art) {
        if (art == null || art.isEmpty()) return null;
        try {
            byte[] data = Http.get(art, Collections.emptyMap(), 8_000);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 8;
            Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            return b == null ? null : colorOf(b);
        } catch (IOException | RuntimeException | OutOfMemoryError none) {
            return null;
        }
    }

    /** Averages the picture's colorful pixels (greys, white and near-black say nothing about its mood). */
    static double[] colorOf(Bitmap b) {
        long r = 0, g = 0, bl = 0, n = 0;
        float[] hsv = new float[3];
        int stepX = Math.max(1, b.getWidth() / 48), stepY = Math.max(1, b.getHeight() / 27);
        for (int x = 0; x < b.getWidth(); x += stepX) {
            for (int y = 0; y < b.getHeight(); y += stepY) {
                int p = b.getPixel(x, y);
                android.graphics.Color.colorToHSV(p, hsv);
                if (hsv[1] < 0.35f || hsv[2] < 0.2f) continue; // greys, white and near-black
                r += (p >> 16) & 0xFF; g += (p >> 8) & 0xFF; bl += p & 0xFF; n++;
            }
        }
        if (n < 8) return null;
        return xy((int) (r / n), (int) (g / n), (int) (bl / n));
    }

    /** sRGB to the CIE color point Hue lights take (Philips' published conversion). */
    static double[] xy(int r8, int g8, int b8) {
        double r = gamma(r8 / 255.0), g = gamma(g8 / 255.0), b = gamma(b8 / 255.0);
        double x = r * 0.664511 + g * 0.154324 + b * 0.162028;
        double y = r * 0.283881 + g * 0.668433 + b * 0.047685;
        double z = r * 0.000088 + g * 0.072310 + b * 0.986039;
        double sum = x + y + z;
        if (sum == 0) return null;
        return new double[]{Math.round(x / sum * 10000) / 10000.0, Math.round(y / sum * 10000) / 10000.0};
    }

    private static double gamma(double v) { return v > 0.04045 ? Math.pow((v + 0.055) / 1.055, 2.4) : v / 12.92; }

    // ------------------------------------------------------------ talking to the bridge

    private String api() throws IOException {
        String user = sp.getString(K_USER, "");
        if (base.isEmpty() || user.isEmpty()) throw new IOException("no bridge");
        return "/api/" + user;
    }

    /** Asks the bridge. One that answered on http when it was paired may have had an update since, and the other way is tried. */
    private String ask(String method, String path, String body) throws IOException {
        String known = sp.getString(K_CERT, "");
        String[] met = {""};
        try {
            String said = HueWire.ask(method, base, path, body, known, met, 5_000);
            if (known.isEmpty() && !met[0].isEmpty()) sp.edit().putString(K_CERT, met[0]).apply();
            return said;
        } catch (IOException e) {
            // One bound to a certificate is never spoken to in the open.
            if (!known.isEmpty()) throw e;
            String other = base.startsWith("https://") ? "http://" + base.substring(8) : "https://" + base.substring(7);
            String said = HueWire.ask(method, other, path, body, "", met, 5_000);
            base = other;
            sp.edit().putString(K_ADDRESS, other).putString(K_CERT, met[0]).apply();
            return said;
        }
    }

    private JSONObject getObject(String path) throws IOException {
        String body = ask("GET", api() + path, null);
        try {
            if (body.trim().startsWith("[")) throw new IOException("the bridge said no: " + body); // an error, e.g. the app was removed from the bridge
            return new JSONObject(body);
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private void group(JSONObject action) throws IOException {
        String room = sp.getString(K_ROOM, "");
        if (room.isEmpty()) throw new IOException("no room chosen"); // never every light in the house
        put("/groups/" + room + "/action", action);
    }

    private void put(String path, JSONObject body) throws IOException {
        ask("PUT", api() + path, body.toString());
    }

    /** For tests: the bridge answers here instead. */
    void pointAt(String where) { base = where; }

    /** For tests: waits until the lights have been told everything asked of them so far. */
    void settle() {
        try { worker.submit(() -> { }).get(10, TimeUnit.SECONDS); } catch (Exception ignored) { /* best effort */ }
    }
}
