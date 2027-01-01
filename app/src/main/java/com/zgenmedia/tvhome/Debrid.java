package com.zgenmedia.tvhome;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The viewer's own download service: Real-Debrid, TorBox, Premiumize, AllDebrid or Debrid-Link.
 *
 * An add-on that finds a torrent hands over only its hash. With a service signed in, the
 * hash goes to the service, which already holds the file if anyone has asked for it before,
 * and answers with an ordinary link on its own servers. This device then never joins the
 * torrent: nobody in the swarm sees its address and it uploads nothing.
 *
 * Each such source is given an address on this device (the gate). Nothing is asked of the
 * service until the player actually opens that address, so a line-up of spare sources
 * costs nothing. The gate asks the service, and sends the player on to the link it gets.
 * If no service has the file, the player is sent to the torrent itself when the viewer
 * allows that, and told there is nothing here when they don't.
 */
final class Debrid {

    static final String REAL_DEBRID = "realdebrid", TORBOX = "torbox", PREMIUMIZE = "premiumize", ALLDEBRID = "alldebrid", DEBRIDLINK = "debridlink";
    static final String[] SERVICES = {REAL_DEBRID, TORBOX, PREMIUMIZE, ALLDEBRID, DEBRIDLINK};

    // Not final: the tests stand a pretend service in for each of these.
    static String RD = "https://api.real-debrid.com/rest/1.0/", RD_AUTH = "https://api.real-debrid.com/oauth/v2/";
    /** Real-Debrid's public id for open-source apps signing in by code. */
    private static final String RD_OPEN_CLIENT = "X245A4XAIBGVM";
    static String TB = "https://api.torbox.app/v1/api/";
    static String PM = "https://www.premiumize.me/api/";
    static String AD = "https://api.alldebrid.com/v4/", DL = "https://debrid-link.com/api/v2/";
    private static final int TIMEOUT_MS = 20_000;
    private static final long LINK_GOOD_FOR_MS = 30 * 60_000L;

    static String name(String service) {
        switch (service) {
            case REAL_DEBRID: return "Real-Debrid";
            case TORBOX: return "TorBox";
            case PREMIUMIZE: return "Premiumize";
            case ALLDEBRID: return "AllDebrid";
            case DEBRIDLINK: return "Debrid-Link";
            default: return service;
        }
    }

    /** Where a key is found on the service's own site, to say next to the box it is typed into. */
    static String keyPage(String service) {
        switch (service) {
            case REAL_DEBRID: return "real-debrid.com/apitoken";
            case TORBOX: return "torbox.app/settings";
            case ALLDEBRID: return "alldebrid.com/apikeys";
            case DEBRIDLINK: return "debrid-link.com/webapp/apikey";
            default: return "premiumize.me/account";
        }
    }

    /** Signing in with a short code on another device, where the service offers it to any app. */
    static boolean hasCodeSignIn(String service) { return REAL_DEBRID.equals(service) || TORBOX.equals(service); }

    /** The service has no copy of this file, so it can't be played from there right now. */
    static final class NotHeld extends IOException {
        NotHeld(String why) { super(why); }
    }

    /** The key was refused: signed out elsewhere, expired, or mistyped. */
    static final class Refused extends IOException {
        Refused(String why) { super(why); }
    }

    static final class Link {
        final String url, filename, service;
        Link(String url, String filename, String service) { this.url = url; this.filename = filename; this.service = service; }
    }

    private Debrid() {}

    // ------------------------------------------------------------ which services

    /** The services signed in on this device, the preferred one first. */
    static List<String> signedIn(Prefs prefs) {
        List<String> out = new ArrayList<>();
        String first = prefs.debridFirst();
        if (!first.isEmpty() && !prefs.debridKey(first).isEmpty()) out.add(first);
        for (String s : SERVICES) if (!out.contains(s) && !prefs.debridKey(s).isEmpty()) out.add(s);
        return out;
    }

    // ------------------------------------------------------------ plain requests

    private static final class Answer {
        final int code;
        final String body;
        Answer(int code, String body) { this.code = code; this.body = body; }
        boolean ok() { return code >= 200 && code < 300; }
        JSONObject json() throws JSONException { return new JSONObject(body.isEmpty() ? "{}" : body); }
    }

    private static Answer send(String method, String url, String bearer, String contentType, byte[] body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", Http.USER_AGENT);
            c.setRequestProperty("Accept", "application/json");
            if (bearer != null) c.setRequestProperty("Authorization", "Bearer " + bearer);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", contentType);
                c.setFixedLengthStreamingMode(body.length);
                try (OutputStream out = c.getOutputStream()) { out.write(body); }
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : new String(Http.readAll(in), StandardCharsets.UTF_8);
            return new Answer(code, text);
        } finally {
            c.disconnect();
        }
    }

    private static Answer get(String url, String bearer) throws IOException { return send("GET", url, bearer, null, null); }

    private static Answer form(String url, String bearer, String... pairs) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            if (b.length() > 0) b.append('&');
            b.append(enc(pairs[i])).append('=').append(enc(pairs[i + 1]));
        }
        return send("POST", url, bearer, "application/x-www-form-urlencoded", b.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static Answer multipart(String url, String bearer, String... pairs) throws IOException {
        String edge = "----phonetv" + Long.toHexString(System.nanoTime());
        StringBuilder b = new StringBuilder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            b.append("--").append(edge).append("\r\nContent-Disposition: form-data; name=\"").append(pairs[i]).append("\"\r\n\r\n").append(pairs[i + 1]).append("\r\n");
        }
        b.append("--").append(edge).append("--\r\n");
        return send("POST", url, bearer, "multipart/form-data; boundary=" + edge, b.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (java.io.UnsupportedEncodingException never) { return s; }
    }

    private static void mustBeLetIn(Answer a) throws Refused {
        if (a.code == 401 || a.code == 403) throw new Refused("the service refused the key");
    }

    // ------------------------------------------------------------ signing in

    /**
     * Checks a key with its service. Blocking.
     *
     * @return the account's name, to show next to the service in Settings
     */
    static String account(String service, String key) throws IOException, JSONException {
        if (REAL_DEBRID.equals(service)) {
            Answer a = get(RD + "user", key);
            mustBeLetIn(a);
            if (!a.ok()) throw new IOException("Real-Debrid answered " + a.code);
            return a.json().optString("username", name(service));
        }
        if (TORBOX.equals(service)) {
            Answer a = get(TB + "user/me", key);
            mustBeLetIn(a);
            if (!a.ok()) throw new IOException("TorBox answered " + a.code);
            JSONObject data = a.json().optJSONObject("data");
            return data == null ? name(service) : data.optString("email", name(service));
        }
        if (ALLDEBRID.equals(service)) {
            Answer a = get(AD + "user", key);
            mustBeLetIn(a);
            JSONObject o = a.json(), data = o.optJSONObject("data"), user = data == null ? null : data.optJSONObject("user");
            if (!"success".equals(o.optString("status")) || user == null) throw new Refused(said(o));
            return user.optString("username", name(service));
        }
        if (DEBRIDLINK.equals(service)) {
            Answer a = get(DL + "account/infos", key);
            mustBeLetIn(a);
            JSONObject o = a.json(), user = o.optJSONObject("value");
            if (!o.optBoolean("success") || user == null) throw new Refused(said(o));
            return user.optString("username", user.optString("email", name(service)));
        }
        Answer a = get(PM + "account/info", key);
        mustBeLetIn(a);
        JSONObject o = a.json();
        if (!a.ok() || !"success".equals(o.optString("status"))) throw new Refused(o.optString("message", "the service refused the key"));
        return o.optString("customer_id", name(service));
    }

    private static String said(JSONObject o) {
        JSONObject e = o.optJSONObject("error");
        String why = e == null ? o.optString("error") : e.optString("message");
        return why.isEmpty() ? "the service refused the key" : why;
    }

    /** A short code the viewer types on the service's site, from a phone or a computer. */
    static final class Code {
        String device, user, page;
        int everySeconds = 5;
        long until;
    }

    /** Asks the service for a sign-in code. Blocking. */
    static Code begin(String service) throws IOException, JSONException {
        Code c = new Code();
        if (REAL_DEBRID.equals(service)) {
            Answer a = get(RD_AUTH + "device/code?client_id=" + RD_OPEN_CLIENT + "&new_credentials=yes", null);
            if (!a.ok()) throw new IOException("Real-Debrid answered " + a.code);
            JSONObject o = a.json();
            c.device = o.getString("device_code");
            c.user = o.getString("user_code");
            c.page = o.optString("verification_url", "https://real-debrid.com/device");
            c.everySeconds = Math.max(5, o.optInt("interval", 5));
            c.until = System.currentTimeMillis() + o.optInt("expires_in", 600) * 1000L;
            return c;
        }
        Answer a = get(TB + "user/auth/device/start?app=" + enc("Phone TV"), null);
        JSONObject data = a.ok() ? a.json().optJSONObject("data") : null;
        if (data == null) throw new IOException("TorBox answered " + a.code);
        c.device = data.getString("device_code");
        c.user = data.optString("code");
        c.page = data.optString("friendly_verification_url", data.optString("verification_url", "https://torbox.app/device"));
        c.everySeconds = Math.max(5, data.optInt("interval", 5));
        c.until = System.currentTimeMillis() + 10 * 60_000L;
        return c;
    }

    /**
     * Asks whether the code has been entered yet. Blocking.
     *
     * @return true once signed in, with the key saved; false while the service is still waiting
     */
    static boolean finish(Prefs prefs, String service, Code c) throws IOException, JSONException {
        if (REAL_DEBRID.equals(service)) {
            Answer waiting = get(RD_AUTH + "device/credentials?client_id=" + RD_OPEN_CLIENT + "&code=" + enc(c.device), null);
            if (!waiting.ok()) return false;
            JSONObject mine = waiting.json();
            String client = mine.optString("client_id"), secret = mine.optString("client_secret");
            if (client.isEmpty() || secret.isEmpty()) return false;
            Answer token = form(RD_AUTH + "token", null, "client_id", client, "client_secret", secret, "code", c.device,
                    "grant_type", "http://oauth.net/grant_type/device/1.0");
            if (!token.ok()) throw new IOException("Real-Debrid answered " + token.code);
            JSONObject t = token.json();
            prefs.setDebridRenewal(client, secret, t.optString("refresh_token"), System.currentTimeMillis() + t.optInt("expires_in", 3600) * 1000L);
            prefs.setDebridKey(service, t.getString("access_token"));
            return true;
        }
        Answer a = send("POST", TB + "user/auth/device/token", null, "application/json",
                new JSONObject().put("device_code", c.device).toString().getBytes(StandardCharsets.UTF_8));
        JSONObject data = a.ok() ? a.json().optJSONObject("data") : null;
        String key = data == null ? "" : data.optString("access_token");
        if (key.isEmpty()) return false;
        prefs.setDebridKey(service, key);
        return true;
    }

    /** Real-Debrid's code sign-in gives a key that lasts an hour and a way to get the next one. */
    private static String realDebridKey(Prefs prefs) throws IOException { return realDebridKey(prefs, null); }

    /**
     * @param refused a key the service has just turned away: a new one is fetched even if this
     *                one should still have time left. Two devices set up from one (a set-up sent
     *                to a new TV) share one sign-in, and each new key one of them fetches ends the
     *                other's, so a refusal means "fetch your own", not "signed out".
     */
    private static String realDebridKey(Prefs prefs, String refused) throws IOException {
        String key = prefs.debridKey(REAL_DEBRID);
        String[] renewal = prefs.debridRenewal(); // client, secret, refresh token, good until
        boolean stale = refused != null && refused.equals(key);
        if (renewal[2].isEmpty() || (!stale && System.currentTimeMillis() < Long.parseLong(renewal[3]) - 60_000)) return key;
        synchronized (Debrid.class) {
            renewal = prefs.debridRenewal();
            stale = refused != null && refused.equals(prefs.debridKey(REAL_DEBRID));
            if (!stale && System.currentTimeMillis() < Long.parseLong(renewal[3]) - 60_000) return prefs.debridKey(REAL_DEBRID);
            Answer token = form(RD_AUTH + "token", null, "client_id", renewal[0], "client_secret", renewal[1], "code", renewal[2],
                    "grant_type", "http://oauth.net/grant_type/device/1.0");
            mustBeLetIn(token);
            if (!token.ok()) throw new IOException("Real-Debrid answered " + token.code);
            try {
                JSONObject t = token.json();
                prefs.setDebridRenewal(renewal[0], renewal[1], t.optString("refresh_token", renewal[2]),
                        System.currentTimeMillis() + t.optInt("expires_in", 3600) * 1000L);
                prefs.setDebridKey(REAL_DEBRID, t.getString("access_token"));
                return prefs.debridKey(REAL_DEBRID);
            } catch (JSONException odd) {
                throw new IOException("Real-Debrid's answer couldn't be read");
            }
        }
    }

    // ------------------------------------------------------------ a torrent, as a link

    /** What an add-on said about a torrent, kept until the player asks for it. */
    static final class Wanted {
        final String hash, filename, swarm;
        final List<String> trackers = new ArrayList<>();
        final int season, episode;
        Link found;
        long foundAt;

        Wanted(String hash, String filename, List<String> sources, int season, int episode, String swarm) {
            this.hash = hash.toLowerCase(Locale.ROOT);
            this.filename = filename == null ? "" : filename;
            for (String s : sources) if (s.startsWith("tracker:")) trackers.add(s.substring(8));
            this.season = season;
            this.episode = episode;
            this.swarm = swarm;
        }

        String magnet() {
            StringBuilder m = new StringBuilder("magnet:?xt=urn:btih:").append(hash);
            for (String t : trackers) m.append("&tr=").append(enc(t));
            return m.toString();
        }
    }

    /** Asks one service for the link. Blocking. */
    static Link resolve(Prefs prefs, String service, Wanted w) throws IOException {
        try {
            switch (service) {
                case REAL_DEBRID: return viaRealDebrid(prefs, w);
                case TORBOX: return viaTorBox(prefs.debridKey(TORBOX), w);
                case ALLDEBRID: return viaAllDebrid(prefs.debridKey(ALLDEBRID), w);
                case DEBRIDLINK: return viaDebridLink(prefs.debridKey(DEBRIDLINK), w);
                default: return viaPremiumize(prefs.debridKey(PREMIUMIZE), w);
            }
        } catch (JSONException odd) {
            throw new IOException(name(service) + "'s answer couldn't be read");
        }
    }

    private static Link viaRealDebrid(Prefs prefs, Wanted w) throws IOException, JSONException {
        String key = realDebridKey(prefs);
        Answer added = form(RD + "torrents/addMagnet", key, "magnet", w.magnet());
        if (added.code == 401 || added.code == 403) {
            // Turned away: most often another device signed in with the same account has fetched a newer key.
            String fresh = realDebridKey(prefs, key);
            if (!fresh.equals(key)) { key = fresh; added = form(RD + "torrents/addMagnet", key, "magnet", w.magnet()); }
        }
        mustBeLetIn(added);
        String id = added.ok() ? added.json().optString("id") : "";
        if (id.isEmpty()) throw new NotHeld("Real-Debrid wouldn't take the torrent");
        boolean kept = false;
        try {
            Answer before = get(RD + "torrents/info/" + id, key);
            if (!before.ok()) throw new NotHeld("Real-Debrid lost track of the torrent");
            JSONArray files = before.json().optJSONArray("files");
            List<String> paths = new ArrayList<>();
            List<Long> sizes = new ArrayList<>();
            for (int i = 0; files != null && i < files.length(); i++) {
                paths.add(files.getJSONObject(i).optString("path"));
                sizes.add(files.getJSONObject(i).optLong("bytes"));
            }
            int pick = choose(paths, sizes, w);
            if (pick < 0) throw new NotHeld("no video in the torrent");
            Answer chosen = form(RD + "torrents/selectFiles/" + id, key, "files", String.valueOf(files.getJSONObject(pick).optInt("id")));
            if (!chosen.ok()) throw new NotHeld("Real-Debrid couldn't pick the file");
            JSONObject after = get(RD + "torrents/info/" + id, key).json();
            JSONArray links = after.optJSONArray("links");
            // "downloaded" straight away means it was already on their servers. Anything else is a wait of unknown length.
            if (!"downloaded".equalsIgnoreCase(after.optString("status")) || links == null || links.length() == 0) {
                throw new NotHeld("Real-Debrid doesn't have it yet");
            }
            Answer open = form(RD + "unrestrict/link", key, "link", links.getString(0));
            String url = open.ok() ? open.json().optString("download") : "";
            if (url.isEmpty()) throw new NotHeld("Real-Debrid gave no link");
            kept = true;
            return new Link(url, open.json().optString("filename", paths.get(pick)), REAL_DEBRID);
        } finally {
            // A torrent that didn't lead anywhere isn't left in the viewer's account.
            if (!kept) try { send("DELETE", RD + "torrents/delete/" + id, key, null, null); } catch (IOException tidyLater) { /* harmless */ }
        }
    }

    private static Link viaTorBox(String key, Wanted w) throws IOException, JSONException {
        Answer made = multipart(TB + "torrents/createtorrent", key, "magnet", w.magnet(), "add_only_if_cached", "true", "allow_zip", "false");
        mustBeLetIn(made);
        JSONObject data = made.ok() && made.json().optBoolean("success", true) ? made.json().optJSONObject("data") : null;
        int id = data == null ? 0 : data.optInt("torrent_id", data.optInt("id"));
        if (id == 0) throw new NotHeld("TorBox doesn't have it yet");
        Answer listed = get(TB + "torrents/mylist?id=" + id + "&bypass_cache=true", key);
        JSONObject torrent = listed.ok() ? listed.json().optJSONObject("data") : null;
        JSONArray files = torrent == null ? null : torrent.optJSONArray("files");
        List<String> paths = new ArrayList<>();
        List<Long> sizes = new ArrayList<>();
        for (int i = 0; files != null && i < files.length(); i++) {
            JSONObject f = files.getJSONObject(i);
            paths.add(f.optString("name", f.optString("short_name")));
            sizes.add(f.optLong("size"));
        }
        int pick = choose(paths, sizes, w);
        if (pick < 0) throw new NotHeld("no video in the torrent");
        Answer link = get(TB + "torrents/requestdl?token=" + enc(key) + "&torrent_id=" + id + "&file_id=" + files.getJSONObject(pick).optInt("id")
                + "&zip_link=false&redirect=false", key);
        String url = link.ok() ? link.json().optString("data") : "";
        if (!url.startsWith("http")) throw new NotHeld("TorBox gave no link");
        return new Link(url, paths.get(pick), TORBOX);
    }

    private static Link viaPremiumize(String key, Wanted w) throws IOException, JSONException {
        Answer a = form(PM + "transfer/directdl", key, "src", w.magnet());
        mustBeLetIn(a);
        JSONObject o = a.json();
        JSONArray files = "success".equals(o.optString("status")) ? o.optJSONArray("content") : null;
        if (files == null || files.length() == 0) throw new NotHeld("Premiumize doesn't have it yet");
        List<String> paths = new ArrayList<>();
        List<Long> sizes = new ArrayList<>();
        for (int i = 0; i < files.length(); i++) {
            paths.add(files.getJSONObject(i).optString("path"));
            sizes.add(files.getJSONObject(i).optLong("size"));
        }
        int pick = choose(paths, sizes, w);
        String url = pick < 0 ? "" : files.getJSONObject(pick).optString("link");
        if (url.isEmpty()) throw new NotHeld("no video in the torrent");
        return new Link(url, paths.get(pick), PREMIUMIZE);
    }

    private static Link viaAllDebrid(String key, Wanted w) throws IOException, JSONException {
        Answer a = form(AD + "magnet/upload", key, "magnets[]", w.magnet());
        mustBeLetIn(a);
        JSONObject data = a.json().optJSONObject("data");
        JSONArray took = data == null ? null : data.optJSONArray("magnets");
        JSONObject magnet = took == null ? null : took.optJSONObject(0);
        String id = magnet == null ? "" : magnet.optString("id");
        if (id.isEmpty()) throw new NotHeld("AllDebrid wouldn't take the torrent");
        boolean kept = false;
        try {
            if (!magnet.optBoolean("ready")) throw new NotHeld("AllDebrid doesn't have it yet");
            JSONObject held = form(AD + "magnet/files", key, "id[]", id).json().optJSONObject("data");
            JSONArray which = held == null ? null : held.optJSONArray("magnets");
            List<String> paths = new ArrayList<>(), links = new ArrayList<>();
            List<Long> sizes = new ArrayList<>();
            if (which != null && which.optJSONObject(0) != null) branch(which.optJSONObject(0).optJSONArray("files"), "", paths, sizes, links);
            int pick = choose(paths, sizes, w);
            if (pick < 0) throw new NotHeld("no video in the torrent");
            JSONObject open = form(AD + "link/unlock", key, "link", links.get(pick)).json().optJSONObject("data");
            String url = open == null ? "" : open.optString("link");
            if (!url.startsWith("http")) throw new NotHeld("AllDebrid gave no link");
            kept = true;
            return new Link(url, paths.get(pick), ALLDEBRID);
        } finally {
            if (!kept) try { form(AD + "magnet/delete", key, "id", id); } catch (IOException tidyLater) { /* harmless */ }
        }
    }

    /** AllDebrid lists files as folders inside folders: n the name, s the size, l the link, e what a folder holds. */
    private static void branch(JSONArray in, String at, List<String> paths, List<Long> sizes, List<String> links) {
        for (int i = 0; in != null && i < in.length(); i++) {
            JSONObject f = in.optJSONObject(i);
            if (f == null) continue;
            String path = at + "/" + f.optString("n");
            if (f.optJSONArray("e") != null) branch(f.optJSONArray("e"), path, paths, sizes, links);
            else if (!f.optString("l").isEmpty()) { paths.add(path); sizes.add(f.optLong("s")); links.add(f.optString("l")); }
        }
    }

    private static Link viaDebridLink(String key, Wanted w) throws IOException, JSONException {
        Answer a = form(DL + "seedbox/add", key, "url", w.magnet(), "async", "true");
        mustBeLetIn(a);
        JSONObject held = a.json().optJSONObject("value");
        if (held == null) throw new NotHeld("Debrid-Link wouldn't take the torrent");
        boolean kept = false;
        try {
            JSONArray files = held.optJSONArray("files");
            if (held.optInt("downloadPercent") < 100 || files == null) throw new NotHeld("Debrid-Link doesn't have it yet");
            List<String> paths = new ArrayList<>();
            List<Long> sizes = new ArrayList<>();
            for (int i = 0; i < files.length(); i++) { paths.add(files.getJSONObject(i).optString("name")); sizes.add(files.getJSONObject(i).optLong("size")); }
            int pick = choose(paths, sizes, w);
            String url = pick < 0 ? "" : files.getJSONObject(pick).optString("downloadUrl");
            if (!url.startsWith("http")) throw new NotHeld("no video in the torrent");
            kept = true;
            return new Link(url, paths.get(pick), DEBRIDLINK);
        } finally {
            if (!kept) try { send("DELETE", DL + "seedbox/" + held.optString("id") + "/remove", key, null, null); } catch (IOException tidyLater) { /* harmless */ }
        }
    }

    private static final String[] VIDEO = {".mkv", ".mp4", ".avi", ".m4v", ".mov", ".ts", ".m2ts", ".webm", ".wmv", ".mpg", ".mpeg", ".flv"};

    /**
     * Which file of a torrent is the one wanted: the file the add-on named; failing that the
     * episode asked for, by the "S02E05" or "2x05" in its name; failing that the biggest video.
     *
     * @return its place in the list, or -1 when the torrent holds no video
     */
    static int choose(List<String> paths, List<Long> sizes, Wanted w) {
        int biggest = -1, episode = -1;
        java.util.regex.Pattern numbered = w.season > 0 && w.episode > 0
                ? java.util.regex.Pattern.compile("(?i)(?:s0*" + w.season + "[ ._-]*e0*" + w.episode + "(?!\\d)|(?<!\\d)0*" + w.season + "x0*" + w.episode + "(?!\\d))")
                : null;
        String named = w.filename.toLowerCase(Locale.ROOT);
        for (int i = 0; i < paths.size(); i++) {
            String path = paths.get(i).toLowerCase(Locale.ROOT);
            boolean video = false;
            for (String ext : VIDEO) video |= path.endsWith(ext);
            if (!video || path.contains("sample")) continue;
            if (!named.isEmpty() && (path.endsWith("/" + named) || path.equals(named))) return i;
            if (numbered != null && numbered.matcher(path).find() && (episode < 0 || sizes.get(i) > sizes.get(episode))) episode = i;
            if (biggest < 0 || sizes.get(i) > sizes.get(biggest)) biggest = i;
        }
        return episode >= 0 ? episode : biggest;
    }

    // ------------------------------------------------------------ the gate

    private static final Map<String, Wanted> wanted = new ConcurrentHashMap<>();
    private static final int REMEMBERED = 400;
    private static volatile ServerSocket gate;
    private static volatile Prefs gatePrefs;

    /** Whether this address is one of the gate's. */
    static boolean gated(String url) {
        ServerSocket s = gate;
        return s != null && url != null && url.startsWith("http://127.0.0.1:" + s.getLocalPort() + "/");
    }

    /**
     * The address a torrent source plays from when a service is signed in.
     *
     * @param swarm where the torrent itself would play from on this device, or null if the viewer doesn't allow that
     */
    static String address(Prefs prefs, Addons.Stream s, int season, int episode, String swarm) throws IOException {
        gatePrefs = prefs;
        synchronized (Debrid.class) {
            if (gate == null) {
                gate = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
                Thread t = new Thread(Debrid::serve, "phonetv-debrid-gate");
                t.setDaemon(true);
                t.start();
            }
        }
        if (wanted.size() > REMEMBERED) wanted.clear(); // an evening's browsing; the sources page hands them out afresh
        String key = s.infoHash.toLowerCase(Locale.ROOT) + "-" + Math.max(0, season) + "-" + Math.max(0, episode);
        Wanted before = wanted.get(key);
        Wanted w = new Wanted(s.infoHash, s.filename, s.sources, season, episode, swarm);
        if (before != null) { w.found = before.found; w.foundAt = before.foundAt; }
        wanted.put(key, w);
        return "http://127.0.0.1:" + gate.getLocalPort() + "/" + key + "/video";
    }

    private static void serve() {
        ServerSocket s = gate;
        while (s != null && !s.isClosed()) {
            try {
                final Socket caller = s.accept();
                Thread t = new Thread(() -> answer(caller), "phonetv-debrid-ask");
                t.setDaemon(true);
                t.start();
            } catch (IOException closed) {
                return;
            }
        }
    }

    private static void answer(Socket caller) {
        try (Socket c = caller) {
            c.setSoTimeout(15_000);
            BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.ISO_8859_1));
            String first = in.readLine();
            for (String line = first; line != null && !line.isEmpty(); line = in.readLine()) { /* headers aren't needed */ }
            String[] parts = first == null ? new String[0] : first.split(" ");
            String path = parts.length < 2 ? "" : parts[1];
            String key = path.length() > 1 && path.indexOf('/', 1) > 0 ? path.substring(1, path.indexOf('/', 1)) : "";
            Wanted w = wanted.get(key);
            String to = w == null ? null : whereToPlay(w);
            String head = to == null
                    ? "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    : "HTTP/1.1 302 Found\r\nLocation: " + to + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
            c.getOutputStream().write(head.getBytes(StandardCharsets.ISO_8859_1));
            c.getOutputStream().flush();
        } catch (IOException gone) {
            // The player hung up; it will ask again if it still wants it.
        }
    }

    /** The service's link if one of them holds the file, the torrent's own address if that is allowed, else null. */
    static String whereToPlay(Wanted w) {
        synchronized (w) {
            if (w.found != null && System.currentTimeMillis() - w.foundAt < LINK_GOOD_FOR_MS) return w.found.url;
            Prefs prefs = gatePrefs;
            for (String service : prefs == null ? new ArrayList<String>() : signedIn(prefs)) {
                try {
                    w.found = resolve(prefs, service, w);
                    w.foundAt = System.currentTimeMillis();
                    lastUsed = service;
                    return w.found.url;
                } catch (IOException notThisOne) {
                    // Not held there, or the service is having a moment: the next one may have it.
                }
            }
            return w.swarm;
        }
    }

    /** The service the last link came from, for the player's source line; null before the first. */
    static volatile String lastUsed;

    /** Test hook and sign-out: forget what was found, so nothing from a signed-out account is used again. */
    static void forget() {
        for (Wanted w : new LinkedHashMap<>(wanted).values()) synchronized (w) { w.found = null; }
    }
}
