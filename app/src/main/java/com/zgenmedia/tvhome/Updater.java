package com.zgenmedia.tvhome;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Self-updater for sideloaded installs.
 *
 * Reads {@code version.json} from the project site, and when a newer build
 * exists downloads the APK, verifies its SHA-256 and hands it to the system
 * PackageInstaller. Android shows one confirmation; since every release is
 * signed with the same key, it installs over the top and keeps all settings.
 *
 * Fully silent installs are reserved for app stores and device owners, so the
 * single confirm tap is the most an independently distributed app can do.
 */
final class Updater {
    static final String MANIFEST_URL = "https://zgenmedia.github.io/phone-tv/version.json";
    /** Where the release list is read from. Only a test points it anywhere else. */
    static String manifestUrl = MANIFEST_URL;
    static final String ACTION_INSTALL_STATUS = "com.zgenmedia.tvhome.INSTALL_STATUS";
    private static final long CHECK_INTERVAL_MS = 12 * 60 * 60 * 1000L;

    /** What the manifest advertises. */
    static final class Release {
        int versionCode;
        String versionName, apkUrl, sha256, notes;
        /** Plug-ins that go in with it, each as {name, address, checksum}. Empty for the complete download. */
        final java.util.List<String[]> plugins = new java.util.ArrayList<>();
        /** The base app (with whatever plug-ins are listed), as opposed to the complete download. */
        boolean base;

        boolean has(String plugin) {
            for (String[] p : plugins) if (p[0].equals(plugin)) return true;
            return false;
        }
    }

    private final Context ctx;
    private long lastCheck;

    Updater(Context ctx) { this.ctx = ctx; }

    boolean due() { return System.currentTimeMillis() - lastCheck > CHECK_INTERVAL_MS; }

    /** @return the newer release, or null if this build is current. Blocking. */
    Release check() throws IOException, JSONException {
        lastCheck = System.currentTimeMillis();
        Release r = latest();
        if (r.versionCode > BuildConfig.VERSION_CODE) return r;
        tidy(null); // up to date: whatever was downloaded has been installed
        return null;
    }

    /**
     * The release as published, put together for this device. A device with every plug-in gets
     * the complete download, the one file that carries everything. A device that chose fewer
     * gets the base app with the plug-ins it has (or has asked for), each made for its
     * processor; where the release lacks one of those, the complete download again. Blocking.
     */
    Release latest() throws IOException, JSONException { return latest(false); }

    /** @param complete the one download that carries every plug-in, whatever this device has */
    Release latest(boolean complete) throws IOException, JSONException {
        JSONObject o = new JSONObject(new String(Http.get(manifestUrl + "?v=" + BuildConfig.VERSION_CODE + "-" + System.currentTimeMillis() / 600_000), StandardCharsets.UTF_8));
        Release r = new Release();
        r.versionCode = o.getInt("versionCode");
        r.versionName = o.getString("versionName");
        r.apkUrl = o.getString("apkUrl");
        r.sha256 = o.optString("sha256", "").toLowerCase(java.util.Locale.ROOT);
        r.notes = o.optString("notes", "");
        JSONObject base = o.optJSONObject("baseApp"), published = o.optJSONObject("plugIns");
        if (complete || base == null || published == null || !ours(base.optString("url"))) return r;
        // A device with what the complete download carries is running the complete Phone TV, and is
        // updated with that download, exactly as it always was. Only a device that chose fewer
        // plug-ins, or added the second engine (which the complete download never carries), gets pieces.
        if (Plugins.wantsComplete(ctx)) return r;
        java.util.List<String[]> with = new java.util.ArrayList<>();
        for (String plugin : Plugins.wanted(ctx)) {
            JSONObject made = published.optJSONObject(plugin);
            String[] found = null;
            for (String abi : Build.SUPPORTED_ABIS) {
                JSONObject one = made == null ? null : made.optJSONObject(abi);
                if (one == null || !ours(one.optString("url"))) continue;
                found = new String[]{plugin, one.optString("url"), one.optString("sha256", "").toLowerCase(java.util.Locale.ROOT)};
                break;
            }
            if (found == null && Plugins.ENGINE.equals(plugin)) continue; // not made for this processor: left out, as the complete download leaves it out
            if (found == null) return r; // no such plug-in for this processor: the complete download has it
            with.add(found);
        }
        r.apkUrl = base.optString("url");
        r.sha256 = base.optString("sha256", "").toLowerCase(java.util.Locale.ROOT);
        r.plugins.addAll(with);
        r.base = true;
        return r;
    }

    /** Downloads only ever come from Phone TV's own site, whatever a manifest says. */
    private static boolean ours(String url) { return url.startsWith("https://zgenmedia.github.io/phone-tv/"); }

    /**
     * Where a downloaded update waits. Not the cache folder: a device short of room empties
     * that without asking, and the update would be gone by the time Install was pressed.
     */
    private File folder() {
        File dir = new File(ctx.getFilesDir(), "update");
        dir.mkdirs();
        return dir;
    }

    /** The base app and the complete download are different files of one version, so they're kept apart. */
    private File fileFor(Release r) { return new File(folder(), "update-" + r.versionCode + (r.base ? "-base" : "") + ".apk"); }

    private File fileFor(Release r, String plugin) { return new File(folder(), "update-" + r.versionCode + "-" + plugin + ".apk"); }

    /** Throws away every downloaded update but this one (null: all of them), wherever earlier versions left them. */
    void tidy(File keep) {
        for (File dir : new File[]{folder(), ctx.getCacheDir()}) {
            File[] all = dir.listFiles();
            if (all == null) continue;
            for (File f : all) {
                if (f.getName().startsWith("update-") && !f.equals(keep)) f.delete();
            }
        }
    }

    /** The update's file, downloading it again if it has gone missing since it was fetched. Blocking. */
    File ensure(Release r) throws IOException {
        File apk = fileFor(r);
        long all = apk.length();
        // Checked again, not just looked for: a file that sat on a USB drive or a card can come
        // back damaged, and Android then refuses it as "not an APK".
        boolean whole = intact(apk, r.sha256);
        for (String[] p : r.plugins) { File f = fileFor(r, p[0]); whole &= intact(f, p[2]); all += f.length(); }
        if (!whole) return download(r);
        needRoom(all * 3); // the system's copy, and unpacking it
        return apk;
    }

    /** Downloads the APK straight to storage and verifies it. Blocking. */
    File download(Release r) throws IOException {
        // One download at a time. An update found in the background and a plug-in being added
        // could otherwise fetch into the same folder at once, each clearing out the other's
        // files ("couldn't keep the download").
        synchronized (DOWNLOADING) {
            tidy(null);
            File apk = fetch(r.apkUrl, r.sha256, fileFor(r));
            for (String[] p : r.plugins) fetch(p[1], p[2], fileFor(r, p[0]));
            return apk;
        }
    }

    private static final Object DOWNLOADING = new Object();

    private File fetch(String url, String sha256, File apk) throws IOException {
        File part = new File(folder(), apk.getName() + ".part");
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setConnectTimeout(30_000);
        c.setReadTimeout(30_000);
        c.setUseCaches(false);
        c.setRequestProperty("User-Agent", Http.USER_AGENT);
        try {
            if (c.getResponseCode() != 200) throw new IOException("the download answered " + c.getResponseCode());
            // The system copies the file before installing it, and then unpacks it: room for all three.
            long size = c.getContentLength();
            if (size > 0) needRoom(size * 3);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); digest.update(buf, 0, n); }
            }
            if (!sha256.isEmpty() && !sha256.equals(hex(digest.digest()))) {
                throw new IOException("download didn't match the published checksum");
            }
            if (apk.exists() && !apk.delete() || !part.renameTo(apk)) throw new IOException("couldn't keep the download");
            // Read back from where it was kept: storage that drops writes shows up here, not at install time.
            if (!intact(apk, sha256)) { apk.delete(); throw new IOException(ctx.getString(R.string.update_damaged_storage)); }
            return apk;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } finally {
            part.delete();
            c.disconnect();
        }
    }

    /**
     * Makes sure there is this much room before anything is downloaded or handed to the system,
     * so the viewer never meets Android's own "insufficient storage" halfway through. Short of
     * room, Phone TV first gives back what it can spare itself: old update files, then the
     * pictures it keeps to open quickly (they are fetched again as needed), then its cache.
     * Nothing the viewer made (setup, library, scenes) is touched.
     */
    void needRoom(long bytes) throws IOException {
        if (folder().getUsableSpace() >= bytes) return;
        for (PackageInstaller.SessionInfo stale : ctx.getPackageManager().getPackageInstaller().getMySessions()) {
            try { ctx.getPackageManager().getPackageInstaller().abandonSession(stale.getSessionId()); } catch (RuntimeException gone) { /* finished */ }
        }
        if (folder().getUsableSpace() >= bytes) return;
        empty(ImageLoader.folder(ctx));
        if (folder().getUsableSpace() >= bytes) return;
        empty(ctx.getCacheDir());
        long free = folder().getUsableSpace();
        if (free < bytes) {
            throw new IOException(ctx.getString(R.string.update_no_room, (int) mb(bytes), (int) mb(free), (int) mb(bytes - free)));
        }
    }

    /** Deletes what is inside a folder, and leaves the folder. */
    private static void empty(File dir) {
        File[] all = dir.listFiles();
        if (all == null) return;
        for (File f : all) {
            if (f.isDirectory()) empty(f);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private static long mb(long bytes) { return (bytes + 1024 * 1024 - 1) / (1024 * 1024); }

    /**
     * Streams the APK into a PackageInstaller session. The result arrives at
     * {@link HomeActivity#onNewIntent} with {@link #ACTION_INSTALL_STATUS}; when
     * the status is PENDING_USER_ACTION the activity launches the system's
     * confirmation screen.
     */
    void install(Activity activity, File apk) throws IOException { install(activity, apk, new java.util.ArrayList<>()); }

    /** The base app and its plug-ins go to the system as one install: all of it lands, or none of it does. */
    void install(Activity activity, Release r) throws IOException {
        java.util.List<File> with = new java.util.ArrayList<>();
        for (String[] p : r.plugins) with.add(fileFor(r, p[0]));
        install(activity, ensure(r), with);
    }

    void install(Activity activity, File apk, java.util.List<File> plugins) throws IOException {
        PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(ctx.getPackageName());
        // Where Android allows it the update just goes in. Where it doesn't, the system asks as it always has.
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        // An install that was started and never confirmed still holds its copy of the file.
        for (PackageInstaller.SessionInfo stale : installer.getMySessions()) {
            try { installer.abandonSession(stale.getSessionId()); } catch (RuntimeException gone) { /* already finished */ }
        }
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            java.util.List<File> all = new java.util.ArrayList<>(plugins);
            all.add(0, apk);
            for (int i = 0; i < all.size(); i++) {
                File f = all.get(i);
                try (InputStream in = new FileInputStream(f);
                     OutputStream out = session.openWrite(i == 0 ? "phonetv.apk" : f.getName(), 0, f.length())) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    session.fsync(out);
                }
            }
            Intent status = new Intent(activity, HomeActivity.class).setAction(ACTION_INSTALL_STATUS);
            // Must be mutable: the installer fills in the status extras.
            PendingIntent pi = PendingIntent.getActivity(activity, id, status,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
            session.commit(pi.getIntentSender());
        }
    }

    /** True if Android will let this app install packages (the "unknown apps" toggle). */
    boolean canInstall() {
        // Before Android 8 this was one global "Unknown sources" switch the installer checks itself.
        return Build.VERSION.SDK_INT < 26 || ctx.getPackageManager().canRequestPackageInstalls();
    }

    /** The file is there, matches its published checksum, and opens as an app package. */
    static boolean intact(File f, String sha256) {
        if (f == null || f.length() == 0) return false;
        try {
            if (sha256 != null && !sha256.isEmpty()) {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                try (InputStream in = new FileInputStream(f)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) digest.update(buf, 0, n);
                }
                if (!sha256.equals(hex(digest.digest()))) return false;
            }
            try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(f)) { return z.getEntry("AndroidManifest.xml") != null; }
        } catch (IOException | NoSuchAlgorithmException e) {
            return false;
        }
    }

    private static String hex(byte[] hash) {
        StringBuilder sb = new StringBuilder();
        for (byte b : hash) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
