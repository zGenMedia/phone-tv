package com.zgenmedia.tvhome;

import android.content.Context;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Settings › System › Check this device: how fast and how far away the internet is, how much
 * room and memory there is, and what Phone TV would set because of it.
 *
 * Measures three things, each in a few seconds at most:
 *  - latency: the time to open a connection and get the first answer from the hosts Phone TV
 *    talks to most (the catalog, artwork), the middle of several tries;
 *  - download speed: one file of a few megabytes from a fast public host, timed;
 *  - room: free space where Phone TV keeps pictures and downloads, and the memory Android gives it.
 *
 * The viewer chooses whether a check only reports, or also applies what it suggests.
 */
final class DeviceCheck {
    static final int REPORT = 0, ADJUST = 1;

    static final class Result {
        long latencyMs = -1;        // -1: couldn't reach anything
        double mbps = -1;           // -1: couldn't download
        long freeMb, totalMb;
        int memoryClassMb;
        boolean lowRam;

        // What would suit this device.
        int quality;                // one of Prefs.QUALITIES
        int fastBuffering;          // Prefs.FAST_*
        int connections;            // one of Prefs.CONNECTIONS
        int pictureMb;              // one of ImageLoader.SIZES_MB
        boolean fullColour;
    }

    /** Hosts asked for latency: the catalog and the artwork Phone TV loads on every screen. */
    private static final String[] PING = {
            "https://v3-cinemeta.strem.io/manifest.json",
            "https://images.metahub.space/poster/small/tt0111161/img",
            "https://zgenmedia.github.io/phone-tv/version.json",
    };
    /** A file to time, a little over 8 MB; the second is used if the first can't be reached. */
    private static final String[] SPEED = {
            "https://speed.cloudflare.com/__down?bytes=8388608",
            "https://zgenmedia.github.io/phone-tv/downloads/PhoneTV-base.apk",
    };
    private static final long SPEED_LIMIT_MS = 12_000;

    private DeviceCheck() {}

    /** Runs every measure. Blocking; a few seconds. */
    static Result run(Context c) {
        Result r = new Result();
        r.latencyMs = latency();
        r.mbps = speed();
        java.io.File dir = c.getFilesDir();
        r.freeMb = dir.getUsableSpace() / (1024 * 1024);
        r.totalMb = dir.getTotalSpace() / (1024 * 1024);
        android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) { r.memoryClassMb = am.getMemoryClass(); r.lowRam = am.isLowRamDevice(); }
        suggest(r);
        return r;
    }

    /** What a device like this one is best set to. Separate from measuring so it can be tested. */
    static void suggest(Result r) {
        // Picture quality first: a stream needs roughly 5, 10 and 25 Mbps for 720p, 1080p and 4K.
        if (r.mbps < 0) r.quality = 0;
        else if (r.mbps < 8) r.quality = 720;
        else if (r.mbps < 20) r.quality = 1080;
        else r.quality = 0; // best available
        // Far away or slow: start films on several connections at once. Near and fast: only when it helps.
        boolean far = r.latencyMs > 150 || (r.mbps >= 0 && r.mbps < 20);
        r.fastBuffering = far ? Prefs.FAST_ALWAYS : Prefs.FAST_AUTO;
        r.connections = r.mbps >= 0 && r.mbps < 8 ? 2 : far ? 6 : 4;
        // Room for pictures: a small part of what's free, never so much it crowds anything else.
        if (r.freeMb < 1024) r.pictureMb = 50;
        else if (r.freeMb < 4096) r.pictureMb = 100;
        else if (r.freeMb < 16384) r.pictureMb = 250;
        else r.pictureMb = 500;
        // Full colour pictures take twice the memory; only where there's plenty.
        r.fullColour = !r.lowRam && r.memoryClassMb >= 384;
    }

    /** Applies a result's suggestions. Main thread. */
    static void apply(Context c, Prefs prefs, Result r) {
        prefs.setPreferredQuality(r.quality);
        prefs.setFastBuffering(r.fastBuffering);
        prefs.setBufferConnections(r.connections);
        prefs.setPictureStorageMb(r.pictureMb);
        ImageLoader.setLimit(c, r.pictureMb);
        prefs.setFullColourPictures(r.fullColour);
        ImageLoader.fullColour = r.fullColour;
    }

    private static long latency() {
        List<Long> times = new ArrayList<>();
        for (int round = 0; round < 2; round++) {
            for (String u : PING) {
                long t0 = System.nanoTime();
                HttpURLConnection h = null;
                try {
                    h = (HttpURLConnection) new URL(u).openConnection();
                    h.setConnectTimeout(4_000);
                    h.setReadTimeout(4_000);
                    h.setRequestMethod("HEAD");
                    h.setRequestProperty("User-Agent", Http.USER_AGENT);
                    h.getResponseCode();
                    times.add((System.nanoTime() - t0) / 1_000_000);
                } catch (java.io.IOException | RuntimeException unreachable) {
                    /* another host may answer */
                } finally {
                    if (h != null) h.disconnect();
                }
            }
        }
        if (times.isEmpty()) return -1;
        Collections.sort(times);
        return times.get(times.size() / 2);
    }

    private static double speed() {
        for (String u : SPEED) {
            HttpURLConnection h = null;
            try {
                h = (HttpURLConnection) new URL(u).openConnection();
                h.setConnectTimeout(5_000);
                h.setReadTimeout(5_000);
                h.setUseCaches(false);
                h.setRequestProperty("User-Agent", Http.USER_AGENT);
                if (h.getResponseCode() != 200) continue;
                byte[] buf = new byte[64 * 1024];
                long bytes = 0, t0 = System.nanoTime(), started = 0;
                try (InputStream in = h.getInputStream()) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        // The clock starts at the first byte: the time to connect is latency's, not speed's.
                        if (started == 0) started = System.nanoTime();
                        bytes += n;
                        if ((System.nanoTime() - t0) / 1_000_000 > SPEED_LIMIT_MS) break;
                    }
                }
                double seconds = (System.nanoTime() - (started == 0 ? t0 : started)) / 1e9;
                if (bytes > 512 * 1024 && seconds > 0) return bytes * 8 / seconds / 1_000_000;
            } catch (java.io.IOException | RuntimeException unreachable) {
                /* the next file */
            } finally {
                if (h != null) h.disconnect();
            }
        }
        return -1;
    }
}
