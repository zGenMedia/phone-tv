package com.zgenmedia.tvhome;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Keeps a copy of the setup in the viewer's own Google Drive, so any device signed in to the
 * same Google account can save it and load it: a TV, a phone, a computer.
 *
 * Nothing of Phone TV's own stands between the viewer and Google. The viewer makes a Google
 * client of their own (type "TVs and Limited Input devices") and puts its ID and secret in
 * here; sign-in is Google's code-on-another-device flow, the same on a TV and on a computer.
 * The copy lives in Drive's hidden app folder, which only this client can read: it can't see
 * or touch any other file in the Drive.
 */
final class GoogleDrive {
    /** Where Google is. Tests point these at a stand-in. */
    static String AUTH = "https://oauth2.googleapis.com", API = "https://www.googleapis.com";

    static final String SCOPE = "https://www.googleapis.com/auth/drive.appdata";
    static final String FILE = "phone-tv-setup.json";
    private static final String K_ID = "gdrive.clientId", K_SECRET = "gdrive.clientSecret", K_REFRESH = "gdrive.refresh",
            K_ACCESS = "gdrive.access", K_UNTIL = "gdrive.accessUntil", K_SAVED = "gdrive.savedAt";

    /** The code to type at Google, and what to hand back while waiting. */
    static final class Code {
        String device, user, page;
        int intervalSec;
        long expiresAt;
    }

    /** Sign-in is over: the code ran out or was refused. */
    static final class Ended extends IOException {
        Ended(String why) { super(why); }
    }

    private final SharedPreferences sp;

    GoogleDrive(Prefs prefs) { sp = prefs.store(); }

    /**
     * Phone TV's own Google client, for signing in with nothing to set up. Empty until zGenMedia
     * registers one; a client the viewer typed in is used ahead of it either way.
     */
    static final String OWN_ID = "", OWN_SECRET = "";

    /** True when signing in needs nothing typed first. */
    static boolean ready() { return !OWN_ID.isEmpty() && !OWN_SECRET.isEmpty(); }

    String clientId() { String mine = sp.getString(K_ID, ""); return mine.isEmpty() ? OWN_ID : mine; }
    String clientSecret() { String mine = sp.getString(K_SECRET, ""); return mine.isEmpty() || sp.getString(K_ID, "").isEmpty() ? OWN_SECRET : mine; }
    boolean hasClient() { return !clientId().isEmpty() && !clientSecret().isEmpty(); }
    boolean signedIn() { return !sp.getString(K_REFRESH, "").isEmpty(); }
    long savedAt() { return sp.getLong(K_SAVED, 0); }

    void setClient(String id, String secret) {
        id = id == null ? "" : id.trim();
        secret = secret == null ? "" : secret.trim();
        boolean changed = !id.equals(clientId()) || !secret.equals(clientSecret());
        SharedPreferences.Editor e = sp.edit().putString(K_ID, id).putString(K_SECRET, secret);
        if (changed) e.remove(K_REFRESH).remove(K_ACCESS).remove(K_UNTIL); // another client's sign-in is no use to this one
        e.apply();
    }

    void signOut() { sp.edit().remove(K_REFRESH).remove(K_ACCESS).remove(K_UNTIL).apply(); }

    /** This device's own Google details, to put back after a loaded setup has replaced the settings. */
    String[] keep() {
        return new String[]{sp.getString(K_ID, ""), sp.getString(K_SECRET, ""), sp.getString(K_REFRESH, ""), sp.getString(K_ACCESS, ""), String.valueOf(sp.getLong(K_UNTIL, 0)), String.valueOf(savedAt())};
    }

    void putBack(String[] kept) {
        sp.edit().putString(K_ID, kept[0]).putString(K_SECRET, kept[1]).putString(K_REFRESH, kept[2]).putString(K_ACCESS, kept[3])
                .putLong(K_UNTIL, Long.parseLong(kept[4])).putLong(K_SAVED, Long.parseLong(kept[5])).apply();
    }

    /** A setting that belongs to this class: left out of every saved or sent setup. */
    static boolean mine(String key) { return key != null && key.startsWith("gdrive."); }

    // ------------------------------------------------------------ signing in

    Code startSignIn() throws IOException, JSONException {
        JSONObject o = form(AUTH + "/device/code", "client_id=" + enc(clientId()) + "&scope=" + enc(SCOPE));
        if (o.has("error")) throw new IOException(describe(o));
        Code c = new Code();
        c.device = o.getString("device_code");
        c.user = o.getString("user_code");
        c.page = o.optString("verification_url", o.optString("verification_uri", "https://www.google.com/device"));
        c.intervalSec = Math.max(2, o.optInt("interval", 5));
        c.expiresAt = System.currentTimeMillis() + o.optInt("expires_in", 1800) * 1000L;
        return c;
    }

    /** True once the viewer has typed the code at Google. False while still waiting. */
    boolean pollSignIn(Code c) throws IOException, JSONException {
        if (System.currentTimeMillis() > c.expiresAt) throw new Ended("expired");
        JSONObject o = form(AUTH + "/token", "client_id=" + enc(clientId()) + "&client_secret=" + enc(clientSecret())
                + "&device_code=" + enc(c.device) + "&grant_type=" + enc("urn:ietf:params:oauth:grant-type:device_code"));
        String error = o.optString("error", "");
        if (error.equals("authorization_pending")) return false;
        if (error.equals("slow_down")) { c.intervalSec += 2; return false; }
        if (!error.isEmpty()) throw new Ended(describe(o));
        sp.edit().putString(K_REFRESH, o.getString("refresh_token")).putString(K_ACCESS, o.getString("access_token"))
                .putLong(K_UNTIL, System.currentTimeMillis() + (o.optInt("expires_in", 3600) - 60) * 1000L).apply();
        return true;
    }

    private String token() throws IOException, JSONException {
        if (System.currentTimeMillis() < sp.getLong(K_UNTIL, 0)) return sp.getString(K_ACCESS, "");
        JSONObject o = form(AUTH + "/token", "client_id=" + enc(clientId()) + "&client_secret=" + enc(clientSecret())
                + "&refresh_token=" + enc(sp.getString(K_REFRESH, "")) + "&grant_type=refresh_token");
        if (o.has("error")) {
            // Google took the sign-in back (password change, access removed): sign in again.
            if ("invalid_grant".equals(o.optString("error"))) signOut();
            throw new IOException(describe(o));
        }
        String access = o.getString("access_token");
        sp.edit().putString(K_ACCESS, access).putLong(K_UNTIL, System.currentTimeMillis() + (o.optInt("expires_in", 3600) - 60) * 1000L).apply();
        return access;
    }

    // ------------------------------------------------------------ the copy in Drive

    /** The id of the saved setup and when it was saved, or null when there is none yet. */
    private JSONObject find(String token) throws IOException, JSONException {
        String q = API + "/drive/v3/files?spaces=appDataFolder&fields=" + enc("files(id,modifiedTime)") + "&orderBy=" + enc("modifiedTime desc")
                + "&q=" + enc("name='" + FILE + "'");
        JSONArray files = new JSONObject(send("GET", q, token, null, null)).optJSONArray("files");
        return files == null || files.length() == 0 ? null : files.getJSONObject(0);
    }

    /** Saves this setup over the one in Drive, or as the first. */
    void save(String setupJson) throws IOException, JSONException {
        String token = token();
        JSONObject had = find(token);
        byte[] body = setupJson.getBytes(StandardCharsets.UTF_8);
        if (had != null) {
            // Same file, new contents. Sent as POST with the override header: not every Java can send PATCH.
            send("PATCH", API + "/upload/drive/v3/files/" + had.getString("id") + "?uploadType=media", token, "application/json", body);
        } else {
            String edge = "phonetv" + Long.toHexString(System.nanoTime());
            String meta = new JSONObject().put("name", FILE).put("parents", new JSONArray().put("appDataFolder")).toString();
            String head = "--" + edge + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n" + meta + "\r\n--" + edge + "\r\nContent-Type: application/json\r\n\r\n";
            byte[] a = head.getBytes(StandardCharsets.UTF_8), z = ("\r\n--" + edge + "--").getBytes(StandardCharsets.UTF_8);
            byte[] all = new byte[a.length + body.length + z.length];
            System.arraycopy(a, 0, all, 0, a.length);
            System.arraycopy(body, 0, all, a.length, body.length);
            System.arraycopy(z, 0, all, a.length + body.length, z.length);
            send("POST", API + "/upload/drive/v3/files?uploadType=multipart", token, "multipart/related; boundary=" + edge, all);
        }
        sp.edit().putLong(K_SAVED, System.currentTimeMillis()).apply();
    }

    /** The setup saved in Drive, or null when nothing has been saved there yet. */
    String load() throws IOException, JSONException {
        String token = token();
        JSONObject had = find(token);
        if (had == null) return null;
        return send("GET", API + "/drive/v3/files/" + had.getString("id") + "?alt=media", token, null, null);
    }

    // ------------------------------------------------------------ talking to Google

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    private static String describe(JSONObject o) {
        String d = o.optString("error_description", "");
        JSONObject e = o.optJSONObject("error");
        if (e != null) return e.optString("message", "Google refused");
        return d.isEmpty() ? o.optString("error", "Google refused") : d;
    }

    /** A form post whose answer is JSON whether Google says yes or no. */
    private static JSONObject form(String url, String body) throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod("POST");
            c.setConnectTimeout(15_000);
            c.setReadTimeout(20_000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = c.getOutputStream()) { out.write(b); }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : new String(Http.readAll(in), StandardCharsets.UTF_8);
            if (text.isEmpty()) throw new IOException("Google answered " + code);
            return new JSONObject(text);
        } finally { c.disconnect(); }
    }

    private static String send(String method, String url, String token, String type, byte[] body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            boolean patch = "PATCH".equals(method);
            c.setRequestMethod(patch ? "POST" : method);
            if (patch) c.setRequestProperty("X-HTTP-Method-Override", "PATCH");
            c.setConnectTimeout(15_000);
            c.setReadTimeout(30_000);
            c.setRequestProperty("Authorization", "Bearer " + token);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", type);
                try (OutputStream out = c.getOutputStream()) { out.write(body); }
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : new String(Http.readAll(in), StandardCharsets.UTF_8);
            if (code >= 400) {
                String why = "Google answered " + code;
                try { why = describe(new JSONObject(text)); } catch (JSONException ignored) { /* not JSON: the code will do */ }
                throw new IOException(why);
            }
            return text;
        } finally { c.disconnect(); }
    }
}
