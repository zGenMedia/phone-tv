package com.zgenmedia.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.util.HashMap;
import java.util.Map;

/** Frames of a film for the moments skipped to, one at a time and only ever the latest asked for. */
final class SkipPictures {
    interface Got { void picture(Bitmap b); }
    private static final long STEP_MS = 10_000;

    private final Context context;
    private final String url;
    private final Map<String, String> headers;
    private final LruCache<Long, Bitmap> kept = new LruCache<>(60);
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaMetadataRetriever film;
    private boolean working, over;
    private long next = -1;
    private Got then;

    SkipPictures(Context c, String url, Map<String, String> headers) { context = c.getApplicationContext(); this.url = url; this.headers = headers == null ? new HashMap<>() : headers; }

    synchronized void want(long ms, Got got) {
        if (over) return;
        long at = ms / STEP_MS * STEP_MS;
        Bitmap had = kept.get(at);
        if (had != null) { got.picture(had); return; }
        next = at;
        then = got;
        if (working) return;
        working = true;
        Thread t = new Thread(this::work, "phonetv-skip-pictures");
        t.setDaemon(true);
        t.start();
    }

    private void work() {
        while (true) {
            final long at;
            final Got got;
            synchronized (this) {
                if (next < 0 || over) { working = false; if (over) letGo(); return; }
                at = next; got = then; next = -1;
            }
            try {
                if (film == null) {
                    MediaMetadataRetriever m = new MediaMetadataRetriever();
                    if (url.startsWith("http")) m.setDataSource(url, headers); else m.setDataSource(context, Uri.parse(url));
                    film = m;
                }
                final Bitmap b = android.os.Build.VERSION.SDK_INT >= 27 ? film.getScaledFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 384, 216)
                        : film.getFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (b != null) { kept.put(at, b); main.post(() -> got.picture(b)); }
            } catch (RuntimeException cannot) {
                // A kind of file the device can't take pictures from: not asked again for this film.
                synchronized (this) { over = true; }
            }
        }
    }

    private void letGo() { try { if (film != null) film.release(); } catch (Exception gone) { /* fine */ } film = null; }

    synchronized void stop() { over = true; if (!working) letGo(); }
}
