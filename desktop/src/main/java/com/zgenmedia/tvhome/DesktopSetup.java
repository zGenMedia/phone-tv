package com.zgenmedia.tvhome;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A setup going in and out of the computer app: as a file (the same file the TV app saves and
 * opens) and straight between devices on the same Wi-Fi with a six-digit code. The Wi-Fi side
 * speaks the TV app's own exchange, so a TV can send to a computer and a computer to a TV.
 */
final class DesktopSetup {
    static final int PORT = 41500;
    private static final String HELLO = "PHONETV-SETUP 1", WHO = "WHO";

    private DesktopSetup() { }

    /** Everything here as one setup. A file leaves sign-ins out; a send to another device carries them. */
    static String json(Context c, Prefs prefs, boolean withSignIns) throws JSONException {
        JSONObject settings = prefs.exportSettings();
        // A file can be copied or shared, so the keys that are a way in to something stay out of it.
        if (!withSignIns) {
            @SuppressWarnings("unchecked") java.util.Iterator<String> keys = settings.keys();
            for (String key : Prefs.signIns(keys)) settings.remove(key);
        }
        return new JSONObject().put("phoneTvSetup", 1).put("version", BuildConfig.VERSION_NAME)
                .put("settings", settings).put("library", new JSONObject(Library.of(c).export()))
                .put("progress", new JSONArray(Progress.of(c).export()))
                .put("scenes", new JSONObject(Scenes.of(c).export()))
                .put("profiles", new JSONArray())
                .put("addons", Addons.of(c).exportList()).put("addonsOff", Addons.of(c).exportOff()).toString();
    }

    /**
     * Puts a setup in place as the TV app does: settings replaced, the library, saved actors and
     * studios, history, places and scenes added to what is here, add-ons installed.
     *
     * @return a line saying what came in
     */
    static String apply(Context c, Prefs prefs, String text) throws JSONException {
        JSONObject o = new JSONObject(text);
        if (o.optInt("phoneTvSetup") != 1) throw new JSONException("not a Phone TV setup");
        if (o.optJSONObject("settings") != null) prefs.importSettings(o.getJSONObject("settings"));
        int added = 0;
        if (o.optJSONObject("library") != null) added += Library.of(c).merge(o.getJSONObject("library").toString());
        if (o.optJSONArray("progress") != null) Progress.of(c).merge(o.getJSONArray("progress").toString());
        if (o.optJSONObject("scenes") != null) added += Scenes.of(c).merge(o.getJSONObject("scenes").toString());
        // Other profiles are kept whole, ready for when the computer app shows profiles.
        JSONArray others = o.optJSONArray("profiles");
        String current = Profiles.currentId(c);
        for (int i = 0; others != null && i < others.length(); i++) {
            JSONObject p = others.getJSONObject(i);
            String id = p.optString("id");
            if (id.isEmpty()) continue;
            Profiles.adopt(c, id, p.optString("name"), p.optInt("color", Profiles.COLORS[i % Profiles.COLORS.length]));
            Library theirs = id.equals(current) ? Library.of(c) : new Library(c, id);
            if (p.optJSONObject("library") != null) added += theirs.merge(p.getJSONObject("library").toString());
            if (p.optJSONArray("progress") != null) (id.equals(current) ? Progress.of(c) : Progress.forProfile(c, id)).merge(p.getJSONArray("progress").toString());
            if (p.optJSONObject("scenes") != null) added += (id.equals(current) ? Scenes.of(c) : Scenes.forProfile(c, id)).merge(p.getJSONObject("scenes").toString());
        }
        int addons = 0, failed = 0;
        JSONArray links = o.optJSONArray("addons");
        for (int i = 0; links != null && i < links.length(); i++) {
            try { Addons.of(c).install(links.optString(i)); addons++; } catch (IOException | JSONException | RuntimeException e) { failed++; }
        }
        JSONArray off = o.optJSONArray("addonsOff");
        for (int i = 0; off != null && i < off.length(); i++) {
            String base = off.optString(i).replace("/manifest.json", "");
            for (Addons.Addon a : Addons.of(c).all()) if (a.base.equals(base)) Addons.of(c).setEnabled(a, false);
        }
        return "Settings are in. " + added + " new saved titles, actors and studios, " + addons + " add-ons"
                + (failed > 0 ? " (" + failed + " didn't answer and can be added again later)" : "") + ".";
    }

    /** The Google Drive folder on this computer when Google Drive for desktop is installed, else null. */
    static File googleDrive() {
        List<File> tries = new ArrayList<>();
        String home = System.getProperty("user.home");
        File cloud = new File(home, "Library/CloudStorage");
        File[] in = cloud.listFiles();
        if (in != null) for (File f : in) if (f.getName().startsWith("GoogleDrive")) { tries.add(new File(f, "My Drive")); tries.add(f); }
        for (char d = 'D'; d <= 'Z'; d++) tries.add(new File(d + ":\\My Drive"));
        tries.add(new File(home, "Google Drive/My Drive"));
        tries.add(new File(home, "Google Drive"));
        tries.add(new File(home, "My Drive"));
        for (File f : tries) try { if (f.isDirectory()) return f; } catch (RuntimeException ignored) { }
        return null;
    }

    // ------------------------------------------------------------------ same Wi-Fi

    static String newCode() { return String.format(Locale.US, "%06d", new java.security.SecureRandom().nextInt(1_000_000)); }

    static String localAddress() {
        try {
            for (java.net.NetworkInterface nic : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback() || nic.isVirtual()) continue;
                for (InetAddress a : java.util.Collections.list(nic.getInetAddresses())) {
                    if (a instanceof java.net.Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (IOException | RuntimeException ignored) { }
        return "";
    }

    static String deviceName() {
        String name = System.getenv("COMPUTERNAME");
        if (name == null || name.isEmpty()) try { name = InetAddress.getLocalHost().getHostName(); } catch (IOException e) { name = "a computer"; }
        return "Phone TV on " + name;
    }

    interface Found { void found(String name, String host); }

    /** Knocks on the offer port of every address beside this one's and reports each Phone TV that answers. */
    static ExecutorService find(Found listener) {
        final String mine = localAddress();
        int dot = mine.lastIndexOf('.');
        ExecutorService pool = Executors.newFixedThreadPool(24, r -> { Thread t = new Thread(r, "phonetv-find"); t.setDaemon(true); return t; });
        if (dot < 0) { pool.shutdown(); return pool; }
        final String prefix = mine.substring(0, dot + 1);
        for (int i = 1; i < 255; i++) {
            final String host = prefix + i;
            if (host.equals(mine)) continue;
            pool.execute(() -> {
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress(host, PORT), 500);
                    s.setSoTimeout(2_000);
                    s.getOutputStream().write((HELLO + "\n" + WHO + "\n").getBytes(StandardCharsets.UTF_8));
                    s.getOutputStream().flush();
                    String reply = line(s.getInputStream());
                    if (reply.startsWith("NAME ")) listener.found(reply.substring(5).trim(), host);
                } catch (IOException | RuntimeException nobody) { /* the usual answer */ }
            });
        }
        pool.shutdown();
        return pool;
    }

    static final class WrongCode extends IOException { WrongCode() { super("wrong code"); } }

    static String fetch(String host, String code) throws IOException {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, PORT), 8_000);
            s.setSoTimeout(20_000);
            OutputStream out = s.getOutputStream();
            out.write((HELLO + "\n" + code.trim() + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            InputStream in = s.getInputStream();
            if (!"OK".equals(line(in))) throw new WrongCode();
            int length;
            try { length = Integer.parseInt(line(in)); } catch (NumberFormatException e) { throw new IOException("bad reply"); }
            if (length < 0 || length > 8 * 1024 * 1024) throw new IOException("bad size");
            ByteArrayOutputStream body = new ByteArrayOutputStream(length);
            byte[] buf = new byte[16 * 1024];
            while (body.size() < length) {
                int n = in.read(buf, 0, Math.min(buf.length, length - body.size()));
                if (n < 0) throw new IOException("cut short");
                body.write(buf, 0, n);
            }
            return new String(body.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') if (b.size() < 4096) b.write(c);
        return new String(b.toByteArray(), StandardCharsets.UTF_8).trim();
    }

    private static volatile ServerSocket offering;

    interface Offer { void ended(String said); }

    /** Offers this setup for ten minutes, or until one device takes it with the code. Five wrong codes end it. */
    static void offer(String code, String setup, Offer listener) throws IOException {
        stopOffer();
        final ServerSocket socket = new ServerSocket(PORT);
        socket.setSoTimeout(1_000);
        offering = socket;
        final byte[] payload = setup.getBytes(StandardCharsets.UTF_8);
        final String name = deviceName();
        final long until = System.currentTimeMillis() + 10 * 60_000L;
        Thread t = new Thread(() -> {
            int wrong = 0;
            String said = "Nobody took it in ten minutes, so the offer closed.";
            try {
                while (offering == socket && System.currentTimeMillis() < until) {
                    Socket peer;
                    try { peer = socket.accept(); } catch (java.net.SocketTimeoutException tick) { continue; }
                    try (Socket s = peer) {
                        s.setSoTimeout(15_000);
                        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                        String hello = in.readLine(), given = in.readLine();
                        given = given == null ? "" : given.trim();
                        OutputStream out = s.getOutputStream();
                        if (HELLO.equals(hello) && WHO.equals(given)) { out.write(("NAME " + name + "\n").getBytes(StandardCharsets.UTF_8)); out.flush(); continue; }
                        if (!HELLO.equals(hello) || !code.equals(given)) {
                            out.write("NO\n".getBytes(StandardCharsets.UTF_8));
                            out.flush();
                            if (HELLO.equals(hello) && ++wrong >= 5) { said = "Too many wrong codes, so the offer closed."; break; }
                            continue;
                        }
                        out.write(("OK\n" + payload.length + "\n").getBytes(StandardCharsets.UTF_8));
                        out.write(payload);
                        out.flush();
                        said = "Sent. The other device has your setup.";
                        break;
                    } catch (IOException oneVisitor) { /* a visitor that hung up doesn't end the offer */ }
                }
            } catch (IOException e) {
                said = "The offer stopped: " + e.getMessage();
            } finally {
                boolean mine = offering == socket;
                try { socket.close(); } catch (IOException ignored) { }
                if (mine) { offering = null; listener.ended(said); }
            }
        }, "phonetv-setup-offer");
        t.setDaemon(true);
        t.start();
    }

    static void stopOffer() {
        ServerSocket s = offering;
        offering = null;
        if (s != null) try { s.close(); } catch (IOException ignored) { }
    }
}
