package com.zgenmedia.tvhome;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;

/**
 * Torrent sources, played in Phone TV's own player by way of Stremio.
 *
 * Phone TV carries no torrent engine of its own. Stremio does: while the Stremio app is
 * running, its engine listens on this device (and only this device) and will hand any
 * torrent over as an ordinary video address, which the built-in player can play like any
 * other. So a torrent source is offered only where Stremio is installed; it plays here
 * when Stremio's engine answers, and opens in Stremio itself when it doesn't.
 */
final class TorrentEngine {
    /** Where Stremio's engine listens. Loopback: nothing outside the device can reach it. */
    static final String BASE = "http://127.0.0.1:11470";

    private TorrentEngine() {}

    /** True for an address this engine serves; the player gives these more time to start. */
    static boolean serves(String url) { return url != null && url.startsWith(BASE + "/"); }

    /** Whether Stremio's engine is answering right now. Blocking, but only for a moment. */
    static boolean running() {
        try { Http.get(BASE + "/settings", new HashMap<String, String>(), 1_200); return true; }
        catch (IOException | RuntimeException asleep) { return false; }
    }

    /** The address a torrent's file will play from, when the add-on said which file it is. Null otherwise. */
    static String address(Addons.Stream s) {
        return s.infoHash == null || s.fileIdx < 0 ? null : BASE + "/" + s.infoHash.toLowerCase(Locale.ROOT) + "/" + s.fileIdx;
    }

    /**
     * Hands the torrent to the engine, with the trackers the add-on named, and returns the
     * address its video will play from. When the add-on didn't say which file is the video,
     * the engine is asked, and failing that the largest file is taken. Blocking: the engine
     * answers once it has found the torrent's contents, which can take a little while.
     */
    static String prepare(Addons.Stream s) throws IOException, JSONException {
        String hash = s.infoHash.toLowerCase(Locale.ROOT);
        JSONArray from = new JSONArray().put("dht:" + hash);
        for (String source : s.sources) from.put(source);
        JSONObject ask = new JSONObject()
                .put("torrent", new JSONObject().put("infoHash", hash))
                .put("peerSearch", new JSONObject().put("sources", from).put("min", 40).put("max", 150));
        if (s.fileIdx < 0) ask.put("guessFileIdx", new JSONObject());
        HashMap<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/json");
        JSONObject told;
        try {
            told = new JSONObject(new String(Http.post(BASE + "/" + hash + "/create", headers, ask.toString(), 60_000), StandardCharsets.UTF_8));
        } catch (IOException | JSONException slow) {
            // Knowing the file, the plain address works without this step: the engine finds the torrent on first read.
            if (s.fileIdx >= 0) return address(s);
            throw slow;
        }
        int file = s.fileIdx >= 0 ? s.fileIdx : told.optInt("guessedFileIdx", -1);
        if (file < 0) file = largest(told.optJSONArray("files"));
        if (file < 0) throw new IOException("no video in this torrent");
        return BASE + "/" + hash + "/" + file;
    }

    private static int largest(JSONArray files) {
        int at = -1;
        long most = 0;
        for (int i = 0; files != null && i < files.length(); i++) {
            long size = files.optJSONObject(i) == null ? 0 : files.optJSONObject(i).optLong("length");
            if (size > most) { most = size; at = i; }
        }
        return at;
    }
}
