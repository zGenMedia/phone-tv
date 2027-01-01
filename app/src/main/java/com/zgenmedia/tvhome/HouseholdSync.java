package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Keeps every Phone TV in a home the same: library, history, where each title was left,
 * add-ons, the TV guide, and how the app looks.
 *
 * A household is nothing more than a key the devices share. It is made on the first
 * device and reaches the others inside a setup sent the usual way (see SetupTransfer),
 * so joining is "send my setup to the new device" and nothing else. From then on, any
 * two of them that are open on the same network swap what they have: each sends its
 * setup sealed with the key and takes the other's in return. Nothing leaves the home
 * network and there is no account or server.
 *
 * What is swapped only ever adds: a title saved on one device appears on the others,
 * and removing it on one does not take it from the rest. An add-on arriving from
 * another device is installed if it's new; one that is already here keeps its own on or
 * off state. For settings both devices have set differently, the viewer chooses who
 * wins (see the three rules below).
 */
final class HouseholdSync {
    /** When two devices disagree on a setting: the one changed most recently wins, this device keeps its own, or the other device's is taken. */
    static final int NEWEST = 0, MINE = 1, THEIRS = 2;

    static final String SERVICE_TYPE = "_phonetv-home._tcp.";
    private static final String HELLO = "PHONETV-HOME 1";
    static final int PORT = 41501;
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    /** How often a device calls round. A device behind an emulator's own network can't be called, only call, so this is also how stale it can get. */
    private static final long EVERY_MS = 60_000L;
    /** After something changes here, how long to let more changes gather before telling the others. */
    private static final long SOON_MS = 5_000L;

    /**
     * The settings that belong to the household rather than to one device. Left out on
     * purpose: anything about a particular screen or box (orientation, text size, saved
     * pictures, which apps are hidden or pinned, which player app is preferred), and
     * every sign-in.
     */
    private static final List<String> SHARED = Arrays.asList(
            "accent", "pureBlack", "cardCorners", "focusStyle", "focusZoom", "floatingOutline", "posterLabels", "wideCards",
            "showHero", "heroLayout", "heroDetailsRight", "heroTrailer", "heroMood", "expandDelay", "rowOrder", "rowOff_",
            "tabsFollowFocus", "saverMinutes", "saverStyle",
            "autoPlayFirst", "preferredQuality", "audioLang", "subLang", "subSize", "skipButton", "openingCard", "endCard",
            "servicesFirst", "channelsJoinLive", "pictureByTitle",
            "firstAddon", "epgUrl", "epgGroup", "epgFavourites", "traktLists", "traktUser");

    /** What the home screen does with a setup that has arrived. */
    interface Host {
        /** This device's setup, as SetupTransfer would send it. Any thread. */
        String setup() throws JSONException;
        /** Merge another device's setup in. Main thread. {@code settings} holds only the settings that should change here. */
        void merge(JSONObject theirs, JSONObject settings);
    }

    private final Context context;
    private final SharedPreferences sp, settings;
    private final Host host;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private ServerSocket server;
    /** The port this device answers on; zero while it isn't listening. */
    int listening;
    private NsdManager.RegistrationListener registered;
    private NsdManager.DiscoveryListener discovering;
    private boolean swapping;
    /** Set while another device's settings are being written here, so that isn't taken for the viewer changing them. */
    private boolean applying;

    /** Held here because the settings store only keeps a weak hold on its listeners. */
    private final SharedPreferences.OnSharedPreferenceChangeListener watcher;
    private final Runnable round = new Runnable() {
        @Override public void run() {
            swapWithAll();
            main.postDelayed(this, EVERY_MS);
        }
    };

    HouseholdSync(Context context, SharedPreferences settings, Host host) { this(context, settings, host, "household"); }

    /** @param store where this device keeps its household key and notes; only ever different in tests, to stand in for a second device */
    HouseholdSync(Context context, SharedPreferences settings, Host host, String store) {
        this.context = context.getApplicationContext();
        this.sp = this.context.getSharedPreferences(store, Context.MODE_PRIVATE);
        this.settings = settings;
        this.host = host;
        // When a setting was last changed here is what "newest wins" goes by.
        watcher = (prefs, key) -> {
            if (key != null && !applying && shared(key)) sp.edit().putLong("at:" + key, System.currentTimeMillis()).apply();
        };
        settings.registerOnSharedPreferenceChangeListener(watcher);
    }

    // ------------------------------------------------------------ membership

    boolean on() { return !key().isEmpty(); }
    private String key() { return sp.getString("key", ""); }

    /** Starts a household on this device. Others join by being sent this device's setup. */
    void start() {
        if (on()) return;
        byte[] random = new byte[18];
        new SecureRandom().nextBytes(random);
        sp.edit().putString("key", android.util.Base64.encodeToString(random, android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE)).apply();
        open();
    }

    /** Stops sharing from and to this device. What it already has stays. */
    void leave() {
        close();
        sp.edit().remove("key").remove("peers").remove("last").apply();
    }

    /** Added to a setup on its way to another device, so the device that receives it joins. */
    void invite(JSONObject setup) throws JSONException {
        if (on()) setup.put("household", new JSONObject().put("key", key()).put("from", SetupTransfer.localAddress()));
    }

    /** A setup just arrived the ordinary way: if its sender is in a household, so is this device now. */
    void accept(JSONObject setup) {
        JSONObject h = setup.optJSONObject("household");
        if (h == null || h.optString("key").isEmpty()) return;
        // Whatever household this device had started on its own is left behind for the sender's.
        sp.edit().putString("key", h.optString("key")).remove("peers").apply();
        remember(h.optString("from"));
        open();
    }

    int rule() { return sp.getInt("rule", NEWEST); }
    void setRule(int rule) { sp.edit().putInt("rule", rule).apply(); }

    /** When this device last swapped with another; zero if it never has. */
    long lastSwap() { return sp.getLong("last", 0); }
    int knownDevices() { return peers().size(); }

    private Set<String> peers() {
        Set<String> out = new LinkedHashSet<>();
        for (String p : sp.getString("peers", "").split(",")) if (!p.isEmpty()) out.add(p);
        return out;
    }

    private void remember(String address) {
        String self = String.valueOf(SetupTransfer.localAddress());
        if (address == null || address.isEmpty() || address.equals("null") || address.equals(self) || address.startsWith(self + ":")) return;
        // An emulator's inside address: every emulator has the same one and none can be reached at it.
        if (address.startsWith("10.0.2.15") || address.startsWith("10.0.2.16") || address.startsWith("127.")) return;
        Set<String> all = peers();
        if (all.add(address)) sp.edit().putString("peers", android.text.TextUtils.join(",", all)).apply();
    }

    // ------------------------------------------------------------ being reachable

    /** Listens for the other devices and looks for them. Called while the home screen is up. */
    void open() {
        if (!on()) return;
        main.removeCallbacks(round);
        main.postDelayed(round, 4_000); // let the screen draw first
        if (server != null) return;
        final ServerSocket socket;
        try {
            socket = new ServerSocket();
            socket.setReuseAddress(true);
            // The usual port when it's free, so devices that have met find each other by address alone;
            // any port otherwise, which discovery passes on.
            try { socket.bind(new InetSocketAddress(PORT)); }
            catch (IOException taken) { socket.bind(new InetSocketAddress(0)); }
        } catch (IOException noSocket) {
            return;
        }
        listening = socket.getLocalPort();
        server = socket;
        new Thread(() -> {
            while (server == socket) {
                try (Socket peer = socket.accept()) {
                    peer.setSoTimeout(20_000);
                    answer(peer);
                } catch (IOException | RuntimeException oneVisitor) {
                    if (socket.isClosed()) return;
                }
            }
        }, "phonetv-home-listen").start();
        announce(socket.getLocalPort());
        discover();
    }

    void close() {
        main.removeCallbacks(round);
        ServerSocket s = server;
        server = null;
        listening = 0;
        if (s != null) try { s.close(); } catch (IOException alreadyClosed) { /* fine */ }
        NsdManager nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        try { if (registered != null) nsd.unregisterService(registered); } catch (RuntimeException neverRegistered) { /* fine */ }
        try { if (discovering != null) nsd.stopServiceDiscovery(discovering); } catch (RuntimeException neverStarted) { /* fine */ }
        registered = null;
        discovering = null;
    }

    private void announce(int port) {
        try {
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceName(SetupTransfer.deviceName(context));
            info.setServiceType(SERVICE_TYPE);
            info.setPort(port);
            registered = new NsdManager.RegistrationListener() {
                @Override public void onRegistrationFailed(NsdServiceInfo s, int error) { }
                @Override public void onUnregistrationFailed(NsdServiceInfo s, int error) { }
                @Override public void onServiceRegistered(NsdServiceInfo s) { }
                @Override public void onServiceUnregistered(NsdServiceInfo s) { }
            };
            ((NsdManager) context.getSystemService(Context.NSD_SERVICE)).registerService(info, NsdManager.PROTOCOL_DNS_SD, registered);
        } catch (RuntimeException noDiscovery) {
            registered = null; // devices that have met before still find each other by address
        }
    }

    private void discover() {
        final NsdManager nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        discovering = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String type, int error) { }
            @Override public void onStopDiscoveryFailed(String type, int error) { }
            @Override public void onDiscoveryStarted(String type) { }
            @Override public void onDiscoveryStopped(String type) { }
            @Override public void onServiceLost(NsdServiceInfo s) { }
            @Override public void onServiceFound(NsdServiceInfo s) {
                try {
                    //noinspection deprecation (the replacement needs API 34; this works on every version)
                    nsd.resolveService(s, new NsdManager.ResolveListener() {
                        @Override public void onResolveFailed(NsdServiceInfo i, int error) { }
                        @Override public void onServiceResolved(NsdServiceInfo i) {
                            InetAddress at = i.getHost();
                            // Any Phone TV on the network announces itself; only one with the same key will make sense of what's sent.
                            if (at != null && i.getPort() != listening) remember(at.getHostAddress() + (i.getPort() == PORT ? "" : ":" + i.getPort()));
                        }
                    });
                } catch (RuntimeException busy) { /* the next sighting retries */ }
            }
        };
        try { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovering); }
        catch (RuntimeException noDiscovery) { discovering = null; }
    }

    // ------------------------------------------------------------ swapping

    /** Told how a round of sharing went. Main thread. */
    interface Outcome {
        /**
         * @param reached devices that answered and were swapped with
         * @param strangers devices that answered but belong to a different household (or none)
         * @param known how many devices this one tried
         */
        void done(int reached, int strangers, int known);
    }

    /** Swaps with every device known, one after another, off the main thread. Safe to call often. */
    void swapWithAll() { swapWithAll(null); }

    void swapWithAll(final Outcome outcome) {
        if (!on()) return;
        if (swapping) { if (outcome != null) main.postDelayed(() -> swapWithAll(outcome), 1_500); return; }
        swapping = true;
        final List<String> all = new ArrayList<>(peers());
        new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            int reached = 0, strangers = 0;
            try {
                for (String address : all) {
                    try { swap(address); reached++; }
                    catch (IOException away) { if (String.valueOf(away.getMessage()).contains("household")) strangers++; }
                    catch (GeneralSecurityException | JSONException | RuntimeException notOurs) { strangers++; }
                }
            } finally {
                swapping = false;
            }
            final int ok = reached, other = strangers;
            if (outcome != null) main.post(() -> outcome.done(ok, other, all.size()));
        }, "phonetv-home-swap").start();
    }

    /** Sends this device's setup to one other and takes its setup back. Blocking. */
    void swap(String address) throws IOException, GeneralSecurityException, JSONException {
        byte[] mine = seal(payload());
        int colon = address.lastIndexOf(':');
        String at = colon > 0 ? address.substring(0, colon) : address;
        int port = colon > 0 ? Integer.parseInt(address.substring(colon + 1)) : PORT;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(at, port), 4_000);
            s.setSoTimeout(20_000);
            OutputStream out = s.getOutputStream();
            out.write((HELLO + "\n" + mine.length + "\n").getBytes(StandardCharsets.UTF_8));
            out.write(mine);
            out.flush();
            InputStream in = s.getInputStream();
            if (!"OK".equals(line(in))) throw new IOException("not this household");
            take(open(body(in)));
        }
    }

    /** The other side of {@link #swap}: a device has called with its setup. */
    private void answer(Socket peer) throws IOException {
        InputStream in = peer.getInputStream();
        OutputStream out = peer.getOutputStream();
        if (!HELLO.equals(line(in))) return;
        String theirs;
        byte[] mine;
        try {
            theirs = open(body(in));
            mine = seal(payload());
        } catch (GeneralSecurityException | JSONException notOurs) {
            // Sealed with a different key: another household, or none. It learns nothing.
            out.write("NO\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            return;
        }
        out.write(("OK\n" + mine.length + "\n").getBytes(StandardCharsets.UTF_8));
        out.write(mine);
        out.flush();
        if (peer.getInetAddress() != null) remember(peer.getInetAddress().getHostAddress());
        try { take(theirs); } catch (JSONException garbled) { /* sealed properly but not a setup: nothing to take */ }
    }

    /** This device's setup, with when each shared setting was last changed here. */
    private String payload() throws JSONException {
        JSONObject o = new JSONObject(host.setup());
        JSONObject changed = new JSONObject();
        for (String key : sp.getAll().keySet()) if (key.startsWith("at:")) changed.put(key.substring(3), sp.getLong(key, 0));
        // Who else this device knows, so that a newcomer introduced to one member soon knows them all.
        org.json.JSONArray known = new org.json.JSONArray(peers());
        if (listening > 0) known.put(SetupTransfer.localAddress() + (listening == PORT ? "" : ":" + listening));
        return o.put("rule", rule()).put("changedAt", changed).put("members", known).toString();
    }

    private final Runnable soon = this::swapWithAll;

    /**
     * Something was saved, watched or removed on this device. The others hear of it within
     * a few seconds rather than at the next round. Ignored while another device's changes
     * are being written in, which are not this device's news to pass on.
     */
    void changedHere() {
        if (!on() || applying) return;
        main.removeCallbacks(soon);
        main.postDelayed(soon, SOON_MS);
    }

    /** Works out which of the other device's settings should change this one's, then hands the lot to the home screen. */
    private void take(String text) throws JSONException {
        final JSONObject theirs = new JSONObject(text);
        if (theirs.optInt("phoneTvSetup") != 1) return;
        org.json.JSONArray members = theirs.optJSONArray("members");
        for (int i = 0; members != null && i < members.length() && i < 16; i++) remember(members.optString(i));
        final JSONObject wanted = settingsToTake(theirs.optJSONObject("settings"), theirs.optJSONObject("changedAt"), theirs.optInt("rule") == THEIRS);
        main.post(() -> {
            applying = true;
            try { host.merge(theirs, wanted); }
            finally { applying = false; }
            // What was taken is as old here as it was there, so a third device isn't told it is brand new.
            SharedPreferences.Editor ed = sp.edit().putLong("last", System.currentTimeMillis());
            JSONObject when = theirs.optJSONObject("changedAt");
            for (Iterator<String> it = wanted.keys(); it.hasNext(); ) {
                String key = it.next();
                ed.putLong("at:" + key, when == null ? 0 : when.optLong(key, 0));
            }
            ed.apply();
        });
    }

    /**
     * The settings to take from another device, by the viewer's rule. A setting only one
     * side has ever touched isn't a disagreement: the side that set it simply shares it.
     */
    JSONObject settingsToTake(JSONObject theirs, JSONObject theirChanges) throws JSONException { return settingsToTake(theirs, theirChanges, false); }

    /** @param bothGiveWay the other device is set to take this one's as well: then the newest wins, or they would trade places every minute */
    JSONObject settingsToTake(JSONObject theirs, JSONObject theirChanges, boolean bothGiveWay) throws JSONException {
        JSONObject take = new JSONObject();
        if (theirs == null) return take;
        JSONObject mine = new Prefs(context).exportSettings();
        int rule = rule();
        for (Iterator<String> it = theirs.keys(); it.hasNext(); ) {
            String key = it.next();
            if (!shared(key)) continue;
            JSONObject value = theirs.getJSONObject(key);
            JSONObject here = mine.optJSONObject(key);
            if (here != null && String.valueOf(here.opt("v")).equals(String.valueOf(value.opt("v")))) continue; // already the same
            if (here != null && here.opt("v") instanceof Number && value.opt("v") instanceof Number && Math.abs(here.optDouble("v") - value.optDouble("v")) < 0.0001) continue; // 1 and 1.0
            long changedThere = theirChanges == null ? 0 : theirChanges.optLong(key, 0), changedHere = sp.getLong("at:" + key, 0);
            boolean setHere = changedHere > 0, setThere = changedThere > 0;
            boolean theirsWins;
            if (here == null) theirsWins = true;                  // never set on this device at all: nothing to disagree with
            else if (!setHere && setThere) theirsWins = true;     // only they have chosen
            else if (setHere && !setThere) theirsWins = false;    // only this device has
            else if (rule == MINE) theirsWins = false;
            else if (rule == THEIRS && !bothGiveWay) theirsWins = true;
            else theirsWins = changedThere > changedHere;
            if (theirsWins) take.put(key, value);
        }
        return take;
    }

    private static boolean shared(String key) {
        for (String s : SHARED) if (key.equals(s) || (s.endsWith("_") && key.startsWith(s))) return true;
        return false;
    }

    // ------------------------------------------------------------ on the wire

    /** AES-GCM under a key made from the household's: readable, and writable, only by its members. */
    private byte[] seal(String text) throws GeneralSecurityException {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, secret(), new GCMParameterSpec(128, iv));
        byte[] sealed = c.doFinal(text.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[iv.length + sealed.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(sealed, 0, out, iv.length, sealed.length);
        return out;
    }

    private String open(byte[] sealed) throws GeneralSecurityException {
        if (sealed.length < 13) throw new GeneralSecurityException("too short");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, secret(), new GCMParameterSpec(128, sealed, 0, 12));
        return new String(c.doFinal(sealed, 12, sealed.length - 12), StandardCharsets.UTF_8);
    }

    private SecretKeySpec secret() throws GeneralSecurityException {
        return new SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(key().getBytes(StandardCharsets.UTF_8)), "AES");
    }

    private static byte[] body(InputStream in) throws IOException {
        int length;
        try { length = Integer.parseInt(line(in)); } catch (NumberFormatException e) { throw new IOException("bad size"); }
        if (length < 0 || length > MAX_BYTES) throw new IOException("bad size");
        ByteArrayOutputStream body = new ByteArrayOutputStream(length);
        byte[] buf = new byte[16 * 1024];
        while (body.size() < length) {
            int n = in.read(buf, 0, Math.min(buf.length, length - body.size()));
            if (n < 0) throw new IOException("cut off");
            body.write(buf, 0, n);
        }
        return body.toByteArray();
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int c = in.read(); c >= 0 && c != '\n' && sb.length() < 64; c = in.read()) sb.append((char) c);
        return sb.toString().trim();
    }

    /** Names a device this one should swap with: "192.168.1.20", or with a port after a colon. */
    void know(String address) { if (on()) { remember(address); swapWithAll(); } }

    /** Stops the regular rounds while the home screen is out of sight; the device still answers others. */
    void rest() { main.removeCallbacks(round); }
}
