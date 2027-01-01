package com.zgenmedia.tvhome;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phone TV for the other screens in the house.
 *
 * Many providers answer a player but not a web page, and an iPhone only has the web version. So this
 * device can serve that web version on the home network itself, and fetch the channels on its behalf:
 * the page asks this device, and this device asks the provider, as a player would.
 *
 * It is off until switched on, answers only addresses inside the home, and only a browser that was
 * given the key (it is in the address shown on screen, and kept in a cookie from then on).
 */
final class HomeServer {
    static final int PORT = 41510;
    private static final String SITE = "https://zgenmedia.github.io/phone-tv/";
    /** What a page may be made of. Everything else on the site stays on the site. */
    private static final Pattern PAGE = Pattern.compile("/(app|assets)/[A-Za-z0-9_./-]*");
    private static final Pattern URI_IN_LIST = Pattern.compile("URI=\"([^\"]+)\"");
    private static final int AT_ONCE = 24, HEAD_MAX = 32 * 1024, LIST_MAX = 8 * 1024 * 1024;

    private static HomeServer running;
    private final Context context;
    private final String key;
    private ServerSocket server;
    private ExecutorService hands;
    private final Map<String, byte[]> pages = new LinkedHashMap<>();
    private long pagesFrom;

    private HomeServer(Context c, String key) { context = c.getApplicationContext(); this.key = key; }

    /** Starts or stops it, as the setting says. Safe to call again and again. */
    static synchronized void follow(Context c) {
        Prefs prefs = new Prefs(c);
        if (!prefs.homeServer()) { if (running != null) running.stop(); running = null; return; }
        if (running != null && running.server != null && !running.server.isClosed()) return;
        HomeServer s = new HomeServer(c, prefs.homeKey());
        try { s.start(); running = s; } catch (IOException taken) { running = null; }
    }

    static synchronized boolean on() { return running != null; }

    /** The address to open on the other screen, with the key in it. */
    static synchronized String address(String ip) { return running == null || ip == null || ip.isEmpty() ? "" : "http://" + ip + ":" + running.server.getLocalPort() + "/?k=" + running.key; }

    private void start() throws IOException {
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        try { s.bind(new InetSocketAddress(PORT)); } catch (IOException taken) { s.bind(new InetSocketAddress(0)); }
        server = s;
        hands = new ThreadPoolExecutor(0, AT_ONCE, 20, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> { Thread t = new Thread(r, "phonetv-home"); t.setDaemon(true); return t; });
        Thread t = new Thread(() -> {
            while (!s.isClosed()) {
                try {
                    Socket caller = s.accept();
                    try { hands.execute(() -> serve(caller)); } catch (RuntimeException full) { caller.close(); }
                } catch (IOException over) { /* closed, or one caller that went away */ }
            }
        }, "phonetv-home-door");
        t.setDaemon(true);
        t.start();
    }

    private void stop() {
        try { server.close(); } catch (IOException gone) { /* fine */ }
        hands.shutdownNow();
    }

    /** Only the home network, or this device itself. */
    static boolean inside(InetAddress a) {
        byte[] b = a.getAddress();
        return a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || b.length == 16 && (b[0] & 0xFE) == 0xFC;
    }

    private void serve(Socket caller) {
        try (Socket s = caller) {
            if (!inside(s.getInetAddress())) return;
            s.setSoTimeout(20_000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            Map<String, String> head = head(in);
            String line = head == null ? "" : head.get("");
            String[] asked = line.split(" ");
            if (asked.length < 2 || !asked[0].equals("GET") && !asked[0].equals("HEAD")) { say(out, "405 Method Not Allowed", "text/plain", new byte[0]); return; }
            // Asked for by a name instead of a number, it may be a page elsewhere that found its way here.
            String host = head.containsKey("host") ? head.get("host") : "";
            if (!host.matches("(\\d{1,3}(\\.\\d{1,3}){3}|localhost|\\[[0-9a-fA-F:.%]+\\])(:\\d+)?")) { say(out, "403 Forbidden", "text/plain", new byte[0]); return; }
            String path = asked[1], query = "";
            int q = path.indexOf('?');
            if (q >= 0) { query = path.substring(q + 1); path = path.substring(0, q); }
            if (path.equals("/") && same(param(query, "k"), key)) {
                out.write(("HTTP/1.1 302 Found\r\nLocation: /app/\r\nSet-Cookie: phonetv_key=" + key + "; Path=/; HttpOnly; SameSite=Strict; Max-Age=31536000\r\n"
                        + "Set-Cookie: phonetv_home=1; Path=/; SameSite=Strict; Max-Age=31536000\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (!letIn(head.get("cookie"))) { say(out, "403 Forbidden", "text/plain; charset=utf-8", context.getString(R.string.home_server_locked).getBytes(StandardCharsets.UTF_8)); return; }
            if (path.equals("/")) { out.write("HTTP/1.1 302 Found\r\nLocation: /app/\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.UTF_8)); return; }
            if (path.equals("/home.json")) { say(out, "200 OK", "application/json", ("{\"playlists\":" + Iptv.of(context).exportKept() + "}").getBytes(StandardCharsets.UTF_8)); return; }
            if (path.startsWith("/relay")) { relay(param(query, "u"), head.get("range"), asked[0].equals("HEAD"), out); return; }
            if (!PAGE.matcher(path).matches() || path.contains("..")) { say(out, "404 Not Found", "text/plain", new byte[0]); return; }
            page(path, out);
        } catch (IOException | RuntimeException wentAway) { /* the other side closed, or sent nonsense */ }
    }

    private static boolean same(String a, String b) { return java.security.MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8)); }

    private boolean letIn(String cookies) {
        if (cookies == null) return false;
        for (String c : cookies.split(";")) if (c.trim().startsWith("phonetv_key=") && same(c.trim().substring(12), key)) return true;
        return false;
    }

    /** The first line under "", then the headers by their name in small letters. */
    private static Map<String, String> head(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int last = 0;
        for (int c; (c = in.read()) != -1; ) {
            b.write(c);
            if (c == '\n') { if (last == 1) break; last = 1; } else if (c != '\r') last = 0;
            if (b.size() > HEAD_MAX) return null;
        }
        Map<String, String> out = new HashMap<>();
        for (String l : b.toString("UTF-8").split("\r?\n")) {
            if (out.isEmpty()) { out.put("", l); continue; }
            int at = l.indexOf(':');
            if (at > 0) out.put(l.substring(0, at).trim().toLowerCase(Locale.ROOT), l.substring(at + 1).trim());
        }
        out.putIfAbsent("", "");
        return out;
    }

    private static String param(String query, String name) {
        for (String p : query.split("&")) if (p.startsWith(name + "=")) {
            try { return URLDecoder.decode(p.substring(name.length() + 1), "UTF-8"); } catch (java.io.UnsupportedEncodingException | IllegalArgumentException odd) { return ""; }
        }
        return "";
    }

    private static void say(OutputStream out, String status, String type, byte[] body) throws IOException {
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length + "\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    // ------------------------------------------------------------ the web version itself

    private void page(String path, OutputStream out) throws IOException {
        if (path.endsWith("/")) path += "index.html";
        byte[] body;
        synchronized (pages) {
            if (System.currentTimeMillis() - pagesFrom > 30 * 60_000L) { pages.clear(); pagesFrom = System.currentTimeMillis(); }
            body = pages.get(path);
        }
        if (body == null) {
            try { body = Http.get(SITE + path.substring(1)); } catch (IOException none) { say(out, "404 Not Found", "text/plain", new byte[0]); return; }
            synchronized (pages) { pages.put(path, body); }
        }
        String p = path.toLowerCase(Locale.ROOT);
        say(out, "200 OK", p.endsWith(".html") ? "text/html; charset=utf-8" : p.endsWith(".js") ? "text/javascript; charset=utf-8" : p.endsWith(".css") ? "text/css; charset=utf-8"
                : p.endsWith(".png") ? "image/png" : p.endsWith(".jpg") ? "image/jpeg" : p.endsWith(".svg") ? "image/svg+xml" : p.endsWith(".json") || p.endsWith(".webmanifest") ? "application/json" : "application/octet-stream", body);
    }

    // ------------------------------------------------------------ the provider's side

    /** Fetches one address as a player would and hands it on as it comes, with the part asked for. */
    private void relay(String url, String range, boolean headOnly, OutputStream out) throws IOException {
        if (!url.matches("(?i)https?://\\S+")) { say(out, "400 Bad Request", "text/plain", new byte[0]); return; }
        HttpURLConnection c = null;
        int code = 0;
        try {
            for (int hop = 0; hop < 6; hop++) {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(12_000);
                c.setReadTimeout(30_000);
                c.setRequestProperty("User-Agent", "VLC/3.0.20 LibVLC/3.0.20");
                c.setRequestProperty("Accept-Encoding", "identity");
                if (range != null && range.startsWith("bytes=")) c.setRequestProperty("Range", range);
                code = c.getResponseCode();
                String to = c.getHeaderField("Location");
                if (code < 300 || code >= 400 || to == null) break;
                url = new URL(new URL(url), to).toString();
                if (!url.matches("(?i)https?://.*")) throw new IOException("sent somewhere else");
                c.disconnect();
            }
        } catch (IOException | RuntimeException unreachable) {
            say(out, "502 Bad Gateway", "text/plain", new byte[0]);
            return;
        }
        try {
            String type = c.getContentType() == null ? "application/octet-stream" : c.getContentType();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String bare = url.toLowerCase(Locale.ROOT).replaceAll("[?#].*", "");
            if (code == 200 && in != null && (type.toLowerCase(Locale.ROOT).contains("mpegurl") && !bare.endsWith("get.php") || bare.endsWith(".m3u8"))) {
                // A list of pieces: each piece has to come through here too.
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[16 * 1024];
                for (int n; (n = in.read(buf)) > 0 && b.size() < LIST_MAX; ) b.write(buf, 0, n);
                say(out, "200 OK", "application/vnd.apple.mpegurl", throughHere(b.toString("UTF-8"), url).getBytes(StandardCharsets.UTF_8));
                return;
            }
            StringBuilder h = new StringBuilder("HTTP/1.1 ").append(code).append(code == 206 ? " Partial Content" : code == 200 ? " OK" : " Answer").append("\r\nContent-Type: ").append(type.replaceAll("[\\r\\n]", "")).append("\r\n");
            for (String k : new String[]{"Content-Length", "Content-Range", "Accept-Ranges"}) { String v = c.getHeaderField(k); if (v != null) h.append(k).append(": ").append(v).append("\r\n"); }
            out.write(h.append("Cache-Control: no-store\r\nConnection: close\r\n\r\n").toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            if (headOnly || in == null) return;
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            out.flush();
        } finally { c.disconnect(); }
    }

    /** An HLS list with every address in it pointed at this device. */
    static String throughHere(String list, String from) throws IOException {
        StringBuilder out = new StringBuilder();
        URL base = new URL(from);
        for (String l : list.split("\r?\n")) {
            String t = l.trim();
            if (!t.isEmpty() && !t.startsWith("#")) l = here(base, t);
            else if (t.startsWith("#") && t.contains("URI=\"")) {
                Matcher m = URI_IN_LIST.matcher(l);
                StringBuffer s = new StringBuffer();
                while (m.find()) m.appendReplacement(s, Matcher.quoteReplacement("URI=\"" + (m.group(1).startsWith("data:") ? m.group(1) : here(base, m.group(1))) + "\""));
                l = m.appendTail(s).toString();
            }
            out.append(l).append('\n');
        }
        return out.toString();
    }

    private static String here(URL base, String to) throws IOException { return "/relay?u=" + URLEncoder.encode(new URL(base, to).toString(), "UTF-8"); }
}
