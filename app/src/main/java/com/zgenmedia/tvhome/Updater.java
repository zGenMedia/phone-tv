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
    static final String ACTION_INSTALL_STATUS = "com.zgenmedia.tvhome.INSTALL_STATUS";
    private static final long CHECK_INTERVAL_MS = 12 * 60 * 60 * 1000L;

    /** What the manifest advertises. */
    static final class Release {
        int versionCode;
        String versionName, apkUrl, sha256, notes;
    }

    private final Context ctx;
    private long lastCheck;

    Updater(Context ctx) { this.ctx = ctx; }

    boolean due() { return System.currentTimeMillis() - lastCheck > CHECK_INTERVAL_MS; }

    /** @return the newer release, or null if this build is current. Blocking. */
    Release check() throws IOException, JSONException {
        lastCheck = System.currentTimeMillis();
        JSONObject o = new JSONObject(new String(Http.get(MANIFEST_URL), StandardCharsets.UTF_8));
        Release r = new Release();
        r.versionCode = o.getInt("versionCode");
        r.versionName = o.getString("versionName");
        r.apkUrl = o.getString("apkUrl");
        r.sha256 = o.optString("sha256", "").toLowerCase(java.util.Locale.ROOT);
        // A download made for this device's processor is a third the size of the one that fits all.
        // Where the release has one, that is what is fetched; otherwise the one for all, as before.
        JSONObject made = o.optJSONObject("apks");
        for (String abi : android.os.Build.SUPPORTED_ABIS) {
            JSONObject one = made == null ? null : made.optJSONObject(abi);
            if (one == null || !one.optString("url").startsWith("https://zgenmedia.github.io/phone-tv/")) continue;
            r.apkUrl = one.optString("url");
            r.sha256 = one.optString("sha256", "").toLowerCase(java.util.Locale.ROOT);
            break;
        }
        r.notes = o.optString("notes", "");
        if (r.versionCode > BuildConfig.VERSION_CODE) return r;
        tidy(null); // up to date: whatever was downloaded has been installed
        return null;
    }

    /**
     * Where a downloaded update waits. Not the cache folder: a device short of room empties
     * that without asking, and the update would be gone by the time Install was pressed.
     */
    private File folder() {
        File dir = new File(ctx.getFilesDir(), "update");
        dir.mkdirs();
        return dir;
    }

    private File fileFor(Release r) { return new File(folder(), "update-" + r.versionCode + ".apk"); }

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
        if (apk.length() == 0) return download(r);
        needRoom(apk.length() * 2); // the system's copy, and unpacking it
        return apk;
    }

    /** Downloads the APK straight to storage and verifies it. Blocking. */
    File download(Release r) throws IOException {
        File apk = fileFor(r), part = new File(folder(), apk.getName() + ".part");
        tidy(null);
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(r.apkUrl).openConnection();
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
            if (!r.sha256.isEmpty() && !r.sha256.equals(hex(digest.digest()))) {
                throw new IOException("download didn't match the published checksum");
            }
            if (!part.renameTo(apk)) throw new IOException("couldn't keep the download");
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
    void install(Activity activity, File apk) throws IOException {
        PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(ctx.getPackageName());
        // An install that was started and never confirmed still holds its copy of the file.
        for (PackageInstaller.SessionInfo stale : installer.getMySessions()) {
            try { installer.abandonSession(stale.getSessionId()); } catch (RuntimeException gone) { /* already finished */ }
        }
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = session.openWrite("phonetv.apk", 0, apk.length())) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                session.fsync(out);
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

    private static String hex(byte[] hash) {
        StringBuilder sb = new StringBuilder();
        for (byte b : hash) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
