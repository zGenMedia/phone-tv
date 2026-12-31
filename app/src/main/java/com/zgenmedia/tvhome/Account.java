package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * An optional Phone TV account, so a person's settings and history follow them from one
 * device to the next. Nothing here is needed to use the app.
 *
 * What is kept on the server is one copy per person: their Library (saved titles, actors
 * and studios, watch history), where things were stopped, the add-ons they use, and their
 * Live TV playlists and guide. Nothing else goes: not wich add-ons are switched off here,
 * not the home screen, look, pictures or plug-ins, and not the sign-ins to other services.
 * Those belong to the device.
 *
 * There are two ways in. A username and password, typed here: no email address is asked
 * for, so a forgotten password can't be recovered. Or any sign-in done on a phone, handed
 * to this device with a short code, wich is how Google sign-in reaches a TV.
 */
final class Account {
    /** Where accounts live, and the key that lets the app talk to it. The key is public by design: the rules on the server decide what anyone may read. */
    static final String SERVER = "https://mzyjylpadxopiafkeily.supabase.co";
    static final String KEY = "sb_publishable_polYfu9yMcwvOWLw1WEThQ_kgs5dBfZ";
    /** The page a phone opens to sign a TV in. */
    static final String LINK_PAGE = "https://zgenmedia.github.io/phone-tv/app/#/link/";
    /** Usernames become addresses under this name. No mail is ever sent to them. */
    private static final String NAMES_AT = "@phonetv.zgenmedia.com";

    /** What went wrong, in a form the screens can put into words. */
    static final class Refused extends IOException {
        private static final long serialVersionUID = 1L;
        final int status;
        final String code;
        Refused(int status, String code, String message) { super(message); this.status = status; this.code = code == null ? "" : code; }
    }

    private static Account shared;
    private final SharedPreferences sp;

    private Account(Context c) { sp = c.getApplicationContext().getSharedPreferences("account", Context.MODE_PRIVATE); }

    static synchronized Account of(Context c) {
        if (shared == null) shared = new Account(c);
        return shared;
    }

    /** Signed out, but whose list this device holds is remembered, so the next person isn't handed it. */
    private void leave() {
        String whose = sp.getString("listOf", "");
        sp.edit().clear().putString("listOf", whose).apply();
    }

    /** True when the list on this device was kept with a different account then the one now signed in. */
    boolean listIsSomeoneElses() {
        String whose = sp.getString("listOf", "");
        return signedIn() && !whose.isEmpty() && !whose.equals(sp.getString("id", ""));
    }
    /** The list here is this person's from now on. */
    void listIsOurs() { sp.edit().putString("listOf", sp.getString("id", "")).apply(); }
    /** Nothing has been exchanged since this sign-in. */
    boolean firstTime() { return sp.getString("rev", "").isEmpty(); }

    boolean signedIn() { return !sp.getString("refresh", "").isEmpty(); }
    /** The username, or the Google address, to show as "Signed in as". */
    String name() { return sp.getString("name", ""); }
    long lastSync() { return sp.getLong("synced", 0); }

    /** A username is 3 to 24 letters, digits, dots, dashes or underscores. */
    static boolean goodName(String name) { return name != null && name.trim().toLowerCase(Locale.ROOT).matches("[a-z0-9][a-z0-9._-]{2,23}"); }
    static boolean goodPassword(String password) { return password != null && password.length() >= 8 && password.length() <= 72; }
    private static String address(String username) { return username.trim().toLowerCase(Locale.ROOT) + NAMES_AT; }

    void create(String username, String password) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("email", address(username)).put("password", password)
                .put("data", new JSONObject().put("username", username.trim()));
        JSONObject got = new JSONObject(call("POST", "/auth/v1/signup", null, body.toString()));
        if (got.optString("refresh_token").isEmpty()) throw new Refused(0, "no_session", "no session");
        keep(got, username.trim());
        agree();
    }

    void signIn(String username, String password) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("email", address(username)).put("password", password);
        keep(new JSONObject(call("POST", "/auth/v1/token?grant_type=password", null, body.toString())), username.trim());
        agree();
    }

    /** Signs this device out. The copy on the server stays for the next sign-in. */
    void signOut() {
        String token = sp.getString("access", "");
        leave();
        if (!token.isEmpty()) {
            try { call("POST", "/auth/v1/logout?scope=local", token, "{}"); } catch (IOException ignored) { /* signed out here either way */ }
        }
    }

    /** Removes the account and everything kept under it, for good. */
    void delete() throws IOException, JSONException {
        call("POST", "/rest/v1/rpc/delete_account", access(), "{}");
        leave();
    }

    // ---- what may leave the device

    /** Things that only mean something on the device they came from, or that point into someone's own server. */
    private static boolean local(String id) { return id.startsWith("live:") || id.startsWith("plex:") || id.startsWith("file:"); }

    /** A picture's address is kept only when nothing in it could be a login. */
    private static String picture(String url) {
        String low = url.toLowerCase(Locale.ROOT);
        boolean login = low.contains("username=") || low.contains("password=") || low.contains("token=") || low.contains("key=")
                || low.matches("^[a-z]+://[^/]*@.*");
        return login || !low.startsWith("https://") ? "" : url;
    }

    /** What was removed, without anything that was only ever on this device. */
    private static JSONObject travels(JSONObject gone) throws JSONException {
        JSONObject out = new JSONObject();
        for (java.util.Iterator<String> it = gone.keys(); it.hasNext(); ) {
            String k = it.next();
            if (!k.contains("plex:") && !k.contains("live:") && !k.contains("file:") && !k.contains("local:")) out.put(k, gone.getLong(k));
        }
        return out;
    }

    private static JSONArray clean(JSONArray in, boolean positions) throws JSONException {
        JSONArray out = new JSONArray();
        for (int i = 0; in != null && i < in.length(); i++) {
            JSONObject o = new JSONObject(in.getJSONObject(i).toString());
            if (local(o.optString("id")) || local(o.optString("t")) || "plex".equals(o.optString("source"))) continue;
            for (String k : new String[]{"poster", "backdrop", "logo", "photo"}) if (o.has(k)) o.put(k, picture(o.optString(k)));
            if (o.has("gone")) { out.put(new JSONObject().put("id", "").put("gone", travels(o.getJSONObject("gone")))); continue; }
            if (positions) o.put("url", "").put("headers", new JSONObject()); // where a stream came from can carry a login
            out.put(o);
        }
        return out;
    }

    /** Live TV as a device keeps it. A device with none passes on what it was given. */
    interface Playlists {
        JSONArray all();
        void add(JSONObject playlist);
        void remove(JSONObject playlist);
    }
    /** Runs something on the screen's own thread and waits: the history is only touched there. */
    interface Screen { void run(Work w) throws Exception; }
    interface Work { void run() throws JSONException; }

    private static final String[] SHELVES = {"titles", "people", "companies", "watched"};

    /** The Library and positions, with no address or key in them. */
    static JSONObject history(JSONObject library, JSONArray progress, String version) throws JSONException {
        JSONObject lib = new JSONObject();
        for (String shelf : SHELVES) lib.put(shelf, clean(library.optJSONArray(shelf), false));
        if (library.optJSONObject("ticks") != null) lib.put("ticks", travels(library.getJSONObject("ticks")));
        if (library.optJSONObject("gone") != null) lib.put("gone", travels(library.getJSONObject("gone")));
        return new JSONObject().put("phoneTvSetup", 1).put("version", version).put("library", lib).put("progress", clean(progress, true));
    }

    /** Takes in the Library and positions from the account's copy. A version that didn't send saved titles leaves the ones here alone. */
    static void takeHistory(Context c, JSONObject theirs) throws JSONException {
        JSONObject lib = theirs.optJSONObject("library");
        if (lib != null) {
            JSONObject in = new JSONObject().put("gone", lib.optJSONObject("gone") == null ? new JSONObject() : travels(lib.getJSONObject("gone")));
            for (String shelf : SHELVES) in.put(shelf, lib.optJSONArray(shelf));
            if (lib.optJSONObject("ticks") != null) in.put("ticks", travels(lib.getJSONObject("ticks")));
            Library.of(c).mergeAccount(in.toString());
        }
        if (theirs.optJSONArray("progress") != null) Progress.of(c).mergeAccount(theirs.getJSONArray("progress").toString());
    }

    /**
     * Two lists that were the same when last seen as {@code before}, each changed since: what
     * either added is in, what either took out is out.
     */
    static java.util.List<String> together(java.util.Collection<String> mine, java.util.Collection<String> theirs, java.util.Collection<String> before) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (String m : mine) if (theirs.contains(m) || !before.contains(m)) out.add(m);
        for (String t : theirs) if (!mine.contains(t) && !before.contains(t)) out.add(t);
        return new java.util.ArrayList<>(out);
    }

    private static java.util.List<String> strings(JSONArray a) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) if (!a.optString(i).isEmpty()) out.add(a.optString(i));
        return out;
    }
    private java.util.List<String> kept(String key) {
        try { return strings(new JSONArray(sp.getString(key, "[]"))); } catch (JSONException e) { return new java.util.ArrayList<>(); }
    }
    private void keepList(String key, java.util.Collection<String> list) { sp.edit().putString(key, new JSONArray(list).toString()).apply(); }

    /** Which playlist this is, whatever number a device gave it. */
    private static String which(JSONObject playlist) { return playlist.optString("url") + "\n" + playlist.optString("user"); }

    /**
     * Add-on links and playlists can hold logins. Someone who signed in before they were part
     * of an account is not taken to have agreed: they go only after a sign-in, or a press on
     * Sync now, on a screen that says so.
     */
    boolean agreed() { return sp.getBoolean("logins", false); }
    void agree() { sp.edit().putBoolean("logins", true).apply(); }

    /**
     * The whole exchange: what others changed comes in, then this device's copy goes up. Not on the screen's thread.
     *
     * @return true when another device had written since this one last looked
     */
    boolean sync(Context c, Prefs prefs, Playlists tv, String version, Screen screen) throws Exception {
        final JSONObject theirs = pull();
        final boolean news = theirs != null && pulledIsNews() && theirs.optInt("phoneTvSetup") == 1;
        JSONArray sendAddons = theirs == null ? null : theirs.optJSONArray("addons");
        JSONObject sendTv = theirs == null ? null : theirs.optJSONObject("iptv");
        java.util.List<String> addonsNow = null, listsNow = null;
        if (agreed()) {
            addonsNow = addons(c, theirs == null || sendAddons == null ? null : strings(sendAddons));
            sendAddons = new JSONArray(addonsNow);
            if (tv != null) {
                listsNow = new java.util.ArrayList<>();
                sendTv = liveTv(prefs, tv, sendTv, news, listsNow, kept("listsSeen"));
            }
        }
        final JSONObject[] mine = new JSONObject[1];
        screen.run(() -> {
            // For a while saved titles stayed on each device. What was taken off this one's list back then was meant for this device only.
            if (!sp.getBoolean("shelf", false)) { Library.of(c).forgetSavedRemovals(); sp.edit().putBoolean("shelf", true).apply(); }
            if (news) takeHistory(c, theirs);
            mine[0] = history(new JSONObject(Library.of(c).export()), new JSONArray(Progress.of(c).export()), version);
        });
        if (mine[0] == null) return news;
        if (sendAddons != null) mine[0].put("addons", sendAddons);
        if (sendTv != null) mine[0].put("iptv", sendTv);
        push(mine[0]);
        if (addonsNow != null) keepList("addonsSeen", addonsNow);
        if (listsNow != null) keepList("listsSeen", listsNow);
        listIsOurs();
        return news;
    }

    /** Brings the add-ons in step and says wich the person now has. On or off is each device's own. */
    private java.util.List<String> addons(Context c, java.util.List<String> theirs) {
        Addons store = Addons.of(c);
        java.util.List<String> mine = new java.util.ArrayList<>(), late = kept("addonsLate"), stillLate = new java.util.ArrayList<>();
        for (Addons.Addon a : new java.util.ArrayList<>(store.all())) if (!a.base.matches("https?://(localhost|127\\.).*")) mine.add(a.base + "/manifest.json");
        java.util.List<String> have = new java.util.ArrayList<>(mine);
        for (String l : late) if (!mine.contains(l)) mine.add(l); // not here yet, but the person's all the same
        java.util.List<String> all = theirs == null ? mine : together(mine, theirs, kept("addonsSeen"));
        for (Addons.Addon a : new java.util.ArrayList<>(store.all())) {
            String link = a.base + "/manifest.json";
            if (have.contains(link) && !all.contains(link)) store.remove(a);
        }
        for (String link : all) {
            if (have.contains(link)) continue;
            try { store.install(link); }
            catch (IOException | JSONException | RuntimeException e) { stillLate.add(link); } // its server is down: tried again next time, and not dropped for the others
        }
        keepList("addonsLate", stillLate);
        return all;
    }

    private static JSONObject liveTv(Prefs prefs, Playlists tv, JSONObject theirs, boolean news, java.util.List<String> now, java.util.List<String> seen) throws JSONException {
        java.util.Map<String, JSONObject> mine = new java.util.LinkedHashMap<>(), other = new java.util.LinkedHashMap<>();
        JSONArray a = tv.all(), b = theirs == null ? null : theirs.optJSONArray("playlists");
        for (int i = 0; i < a.length(); i++) mine.put(which(a.getJSONObject(i)), a.getJSONObject(i));
        for (int i = 0; b != null && i < b.length(); i++) other.put(which(b.getJSONObject(i)), b.getJSONObject(i));
        now.addAll(b == null ? mine.keySet() : together(mine.keySet(), other.keySet(), seen));
        for (java.util.Map.Entry<String, JSONObject> e : mine.entrySet()) if (!now.contains(e.getKey())) tv.remove(e.getValue());
        for (java.util.Map.Entry<String, JSONObject> e : other.entrySet()) if (now.contains(e.getKey()) && !mine.containsKey(e.getKey())) tv.add(e.getValue());
        if (news && theirs != null) prefs.importSettings(Prefs.forAccount(theirs.optJSONObject("settings")));
        JSONArray lists = new JSONArray();
        for (String k : now) {
            JSONObject one = new JSONObject((mine.containsKey(k) ? mine.get(k) : other.get(k)).toString());
            for (String here : new String[]{"loaded", "channels", "onDemand", "films", "shows", "error"}) one.remove(here); // how loading went is this device's news
            lists.put(one);
        }
        return new JSONObject().put("playlists", lists).put("settings", prefs.exportForAccount());
    }

    // ---- the copy on the server

    /** The setup kept on the server, or null when there is none yet. */
    JSONObject pull() throws IOException, JSONException {
        JSONArray rows = new JSONArray(call("GET", "/rest/v1/setups?select=data,updated_at", access(), null));
        if (rows.length() == 0) { pulledRev = ""; return null; }
        pulledRev = rows.getJSONObject(0).optString("updated_at");
        return rows.getJSONObject(0).optJSONObject("data");
    }

    private String pulledRev = "";

    /** Whether the copy just pulled was written by another device since this one last wrote or read it. */
    boolean pulledIsNews() { return !pulledRev.isEmpty() && !pulledRev.equals(sp.getString("rev", "")); }
    /** The copy just pulled has been taken in here. */
    void pulledTaken() { sp.edit().putString("rev", pulledRev).apply(); }

    void push(JSONObject setup) throws IOException, JSONException {
        JSONObject row = new JSONObject().put("user_id", sp.getString("id", "")).put("data", setup).put("updated_at", "now()");
        String got = call("POST", "/rest/v1/setups?on_conflict=user_id&select=updated_at", access(), row.toString(), "resolution=merge-duplicates,return=representation");
        JSONArray rows = new JSONArray(got);
        sp.edit().putLong("synced", System.currentTimeMillis())
                .putString("rev", rows.length() > 0 ? rows.getJSONObject(0).optString("updated_at") : "").apply();
    }

    // ---- signing in from a phone

    /** A code for a phone to approve, and the secret that proves this device asked for it. */
    static final class Link {
        final String code, secret;
        Link(String code, String secret) { this.code = code; this.secret = secret; }
        String page() { return LINK_PAGE + code; }
    }

    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // none that look alike

    Link startLink() throws IOException, JSONException {
        SecureRandom r = new SecureRandom();
        StringBuilder code = new StringBuilder(), secret = new StringBuilder();
        for (int i = 0; i < 8; i++) code.append(LETTERS.charAt(r.nextInt(LETTERS.length())));
        for (int i = 0; i < 40; i++) secret.append(LETTERS.charAt(r.nextInt(LETTERS.length())));
        JSONObject body = new JSONObject().put("p_code", code.toString()).put("p_secret_hash", sha256(secret.toString()));
        call("POST", "/rest/v1/rpc/link_start", null, body.toString());
        return new Link(code.toString(), secret.toString());
    }

    /** True once the phone has approved and this device is signed in; false while still waiting. */
    boolean finishLink(Link link) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("p_code", link.code).put("p_secret", link.secret);
        String got = call("POST", "/rest/v1/rpc/link_take", null, body.toString()).trim();
        if (got.isEmpty() || "null".equals(got)) return false;
        String handed = new JSONArray("[" + got + "]").getString(0);
        JSONObject session = new JSONObject(call("POST", "/auth/v1/token?grant_type=refresh_token", null,
                new JSONObject().put("refresh_token", handed).toString()));
        keep(session, "");
        agree();
        return true;
    }

    static String sha256(String text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : d) out.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
            return out.toString();
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    // ---- the session

    private void keep(JSONObject session, String typedName) throws JSONException {
        JSONObject user = session.optJSONObject("user");
        String name = typedName;
        if (name.isEmpty() && user != null) {
            JSONObject meta = user.optJSONObject("user_metadata");
            name = meta == null ? "" : meta.optString("username", "");
            if (name.isEmpty()) name = user.optString("email", "");
            if (name.endsWith(NAMES_AT)) name = name.substring(0, name.length() - NAMES_AT.length());
        }
        sp.edit().putString("access", session.getString("access_token")).putString("refresh", session.getString("refresh_token"))
                .putLong("expires", System.currentTimeMillis() + session.optLong("expires_in", 3600) * 1000L)
                .putString("id", user == null ? sp.getString("id", "") : user.optString("id"))
                .putString("name", name.isEmpty() ? sp.getString("name", "") : name).apply();
    }

    /** A token that is good for the next request, renewed first when it is about to run out. */
    private synchronized String access() throws IOException, JSONException {
        String refresh = sp.getString("refresh", "");
        if (refresh.isEmpty()) throw new Refused(401, "signed_out", "signed out");
        if (System.currentTimeMillis() < sp.getLong("expires", 0) - 60_000) return sp.getString("access", "");
        try {
            keep(new JSONObject(call("POST", "/auth/v1/token?grant_type=refresh_token", null,
                    new JSONObject().put("refresh_token", refresh).toString())), "");
        } catch (Refused e) {
            // The sign-in was ended somewhere else (the account was removed, or signed out everywhere).
            if (e.status == 400 || e.status == 401 || e.status == 403) leave();
            throw e;
        }
        return sp.getString("access", "");
    }

    private static String call(String method, String path, String token, String json) throws IOException {
        return call(method, path, token, json, null);
    }

    private static String call(String method, String path, String token, String json, String prefer) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(SERVER + path).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(15_000);
            c.setReadTimeout(20_000);
            c.setRequestProperty("apikey", KEY);
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
            if (prefer != null) c.setRequestProperty("Prefer", prefer);
            if (json != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) { out.write(json.getBytes(StandardCharsets.UTF_8)); }
            }
            int status = c.getResponseCode();
            InputStream in = status >= 200 && status < 300 ? c.getInputStream() : c.getErrorStream();
            String text = in == null ? "" : read(in);
            if (status >= 200 && status < 300) return text;
            String code = "", message = "HTTP " + status;
            try {
                JSONObject o = new JSONObject(text);
                code = o.optString("error_code", o.optString("code", ""));
                message = o.optString("msg", o.optString("message", message));
            } catch (JSONException ignored) { /* not ours to read */ }
            throw new Refused(status, code, message);
        } finally {
            c.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        try (InputStream src = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = src.read(buf)) > 0; ) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
