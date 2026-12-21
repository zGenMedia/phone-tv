package com.zgenmedia.tvhome;

import android.net.Uri;
import androidx.media3.common.MimeTypes;
import androidx.media3.datasource.ByteArrayDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The parts of playing a stream that decide whether it plays at all, kept out of the player's
 * screen code so they can be read (and tested) on their own:
 *
 * - what to call ourselves to a server (many file hosts turn away anything that isnt a browser),
 * - which headers an add-on gave can be sent at all,
 * - what kind of stream a link is when its address doesnt say (a playlist with no ".m3u8"),
 * - and subtitles that can never take the film down with them.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class Streaming {
    private Streaming() { }

    /** What playback asks as. File hosts behind bot protection answer a browser and refuse the rest. */
    static final String BROWSER = "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    /** Answered with 403 or 428 as a browser: some servers want to know its a player, not a page. */
    static final Set<Integer> REFUSES_BROWSER = new java.util.HashSet<>(java.util.Arrays.asList(403, 428));
    /** Hosts that refused the browser and took the player's own name; remembered while the app runs. */
    private static final Set<String> wantsPlayerName = Collections.newSetFromMap(new ConcurrentHashMap<>());

    /** The name to ask under for this address: what the add-on said to use, else a browser's, unless this host has asked otherwise. */
    static String agentFor(String url, Map<String, String> headers) {
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if ("user-agent".equalsIgnoreCase(e.getKey()) && e.getValue() != null && !e.getValue().trim().isEmpty()) return e.getValue().trim();
        }
        String host = host(url);
        return host != null && wantsPlayerName.contains(host) ? Http.USER_AGENT : BROWSER;
    }

    /** This host turned the browser away: ask as the player from now on. @return false if that was already so */
    static boolean preferPlayerName(String url) {
        String host = host(url);
        if (host == null) return false;
        if (wantsPlayerName.size() > 64) wantsPlayerName.clear();
        return wantsPlayerName.add(host);
    }

    static String host(String url) {
        try { String h = Uri.parse(url).getHost(); return h == null ? null : h.toLowerCase(Locale.ROOT); } catch (RuntimeException bad) { return null; }
    }

    /**
     * Headers an add-on asked for, with the ones that can't be sent left out. A single header
     * with a space in its name, or a line break in its value, would otherwise fail the whole
     * request before it was made. Range is the player's own business.
     */
    static Map<String, String> cleanHeaders(Map<String, String> headers) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : headers.entrySet()) {
            String k = e.getKey() == null ? "" : e.getKey().trim(), v = e.getValue() == null ? "" : e.getValue().trim();
            if (k.isEmpty() || v.isEmpty() || "range".equalsIgnoreCase(k) || "user-agent".equalsIgnoreCase(k)) continue;
            if (!token(k) || !printable(v)) continue;
            out.put(k, v);
        }
        return out;
    }

    private static boolean token(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= 32 || c >= 127 || "()<>@,;:\\\"/[]?={}".indexOf(c) >= 0) return false;
        }
        return true;
    }

    private static boolean printable(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c < 32 && c != '\t') || c == 127) return false;
        }
        return true;
    }

    /**
     * "http://name:word@host/film.mkv": the player won't send a login written into an address,
     * so it goes in an Authorization header instead and the address loses it. Media servers
     * and file shares on the home network are often given this way.
     *
     * @param headers gains the header (unless one is already there)
     * @return the address without the login, or as it was when it has none
     */
    static String withoutLogin(String url, Map<String, String> headers) {
        if (url == null) return null;
        try {
            java.net.URI u = new java.net.URI(url);
            String info = u.getRawUserInfo();
            if (info == null || info.isEmpty() || u.getScheme() == null || !u.getScheme().startsWith("http")) return url;
            String plain = java.net.URLDecoder.decode(info.replace("+", "%2B"), "UTF-8");
            boolean has = false;
            for (String k : headers.keySet()) has |= "authorization".equalsIgnoreCase(k);
            if (!has) headers.put("Authorization", "Basic " + android.util.Base64.encodeToString(plain.getBytes(java.nio.charset.StandardCharsets.UTF_8), android.util.Base64.NO_WRAP));
            String authority = u.getRawAuthority();
            String rest = url.substring(url.indexOf(authority) + authority.length());
            return u.getScheme() + "://" + authority.substring(authority.lastIndexOf('@') + 1) + rest;
        } catch (java.net.URISyntaxException | java.io.UnsupportedEncodingException | RuntimeException odd) {
            return url;
        }
    }

    /**
     * How hard the player tries a piece of a stream again. More than its default for a dropped
     * connection or a slow answer, sooner after a timeout, and not at all for an answer that
     * won't change (gone, forbidden): the next source is better spent time.
     */
    static final class Patience extends androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy {
        Patience() { super(6); }

        @Override
        public long getRetryDelayMsFor(androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo info) {
            int code = httpStatus(info.exception);
            if (code == 400 || code == 401 || code == 403 || code == 404 || code == 410) return androidx.media3.common.C.TIME_UNSET;
            for (Throwable t = info.exception; t != null; t = t.getCause()) {
                if (t instanceof java.net.SocketTimeoutException) return info.errorCount <= 1 ? 750 : info.errorCount == 2 ? 1500 : 3000;
                if (t.getCause() == t) break;
            }
            return super.getRetryDelayMsFor(info);
        }
    }

    // ------------------------------------------------------------------ what kind of stream

    /**
     * The kind of stream an address is, when it says so: by its extension, or a hint in its
     * query ("?type=m3u8", "&ext=.mpd"). Null leaves it to the player, which reads plain files
     * by their first bytes but can't tell a playlist that way.
     */
    static String kindOf(String url, String filename) {
        String k = byName(filename);
        if (k != null) return k;
        if (url == null) return null;
        String lower = url.toLowerCase(Locale.ROOT);
        String path = lower;
        int cut = path.indexOf('#');
        if (cut >= 0) path = path.substring(0, cut);
        String query = "";
        cut = path.indexOf('?');
        if (cut >= 0) { query = path.substring(cut + 1); path = path.substring(0, cut); }
        k = byName(path);
        if (k != null) return k;
        for (String part : query.split("&")) {
            int eq = part.indexOf('=');
            String v = eq < 0 ? part : part.substring(eq + 1);
            if (v.equals("m3u8") || v.equals("hls") || v.endsWith(".m3u8")) return MimeTypes.APPLICATION_M3U8;
            if (v.equals("mpd") || v.equals("dash") || v.endsWith(".mpd")) return MimeTypes.APPLICATION_MPD;
        }
        return null;
    }

    private static String byName(String name) {
        if (name == null) return null;
        String n = name.toLowerCase(Locale.ROOT).trim();
        if (n.endsWith(".m3u8") || n.endsWith(".m3u")) return MimeTypes.APPLICATION_M3U8;
        if (n.endsWith(".mpd")) return MimeTypes.APPLICATION_MPD;
        return null;
    }

    /** A server's Content-Type, in the player's terms; null for anything it reads by itself. */
    static String kindOfType(String contentType) {
        if (contentType == null) return null;
        String t = contentType.toLowerCase(Locale.ROOT);
        int semi = t.indexOf(';');
        if (semi >= 0) t = t.substring(0, semi);
        t = t.trim();
        switch (t) {
            case "application/vnd.apple.mpegurl": case "application/mpegurl": case "application/x-mpegurl":
            case "audio/mpegurl": case "audio/x-mpegurl": case "application/m3u8":
                return MimeTypes.APPLICATION_M3U8;
            case "application/dash+xml": case "video/vnd.mpeg.dash.mpd":
                return MimeTypes.APPLICATION_MPD;
            default:
                return null;
        }
    }

    /** The first bytes of a response say it's a playlist even when nothing else does. */
    static String kindOfStart(String start) {
        if (start == null) return null;
        String s = start.replace("\uFEFF", "").trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("#extm3u")) return MimeTypes.APPLICATION_M3U8;
        if (s.startsWith("<mpd") || (s.startsWith("<?xml") && s.contains("<mpd"))) return MimeTypes.APPLICATION_MPD;
        return null;
    }

    /**
     * Asks the server what a stream is: where it ends up after redirects, its Content-Type,
     * and failing those its first few hundred bytes. Used only after a stream wouldnt open,
     * so a stream that plays never pays for it. Blocking.
     *
     * @return a playlist type, or null when it's a plain file (or the server wouldn't say)
     */
    static String ask(String url, Map<String, String> headers) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) return null;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(10_000);
            c.setReadTimeout(10_000);
            c.setRequestProperty("User-Agent", agentFor(url, headers));
            for (Map.Entry<String, String> e : cleanHeaders(headers).entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
            c.setRequestProperty("Range", "bytes=0-1023");
            int code = c.getResponseCode();
            if (code >= 400) return null;
            String k = kindOf(c.getURL().toString(), null);
            if (k == null) k = kindOfType(c.getContentType());
            if (k == null) {
                byte[] first = new byte[512];
                int n = 0;
                try (InputStream in = c.getInputStream()) {
                    for (int r; n < first.length && (r = in.read(first, n, first.length - n)) > 0; ) n += r;
                }
                if (n > 0) k = kindOfStart(new String(first, 0, n, java.nio.charset.StandardCharsets.UTF_8));
            }
            return k;
        } catch (IOException | RuntimeException unreachable) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // ------------------------------------------------------------------ subtitles that can't fail the film

    /**
     * Subtitles from add-ons come from servers that have nothing to do with the film's. One of
     * them gone (a 404, a slow host) must not stop the film: the player treats any part of a
     * title that fails to load as the whole title failing. So subtitle addresses are fetched
     * here, quickly, with nothing of the film's headers, and one that can't be had arrives as
     * an empty subtitle instead of an error. What was fetched is kept for the next start of
     * the same film (another source, a retry), so it isn't fetched twice.
     */
    static final class Subtitles implements DataSource.Factory {
        private final DataSource.Factory film;
        private final Set<String> addresses;
        private static final Map<String, byte[]> kept = Collections.synchronizedMap(new LinkedHashMap<String, byte[]>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) { return size() > 60; }
        });

        /** A subtitle made on this device (a translation): played from memory under an address of its own. */
        static void keep(String address, byte[] body) { kept.put(address, body); }

        Subtitles(DataSource.Factory film, List<String> subtitleAddresses) {
            this.film = film;
            this.addresses = new java.util.HashSet<>(subtitleAddresses);
        }

        @Override public DataSource createDataSource() { return new Source(); }

        /** Hands the film's requests to the film's source and answers subtitle ones itself. */
        private final class Source implements DataSource {
            private DataSource now;
            private final List<TransferListener> listeners = new java.util.ArrayList<>();

            @Override public void addTransferListener(TransferListener l) { listeners.add(l); if (now != null) now.addTransferListener(l); }

            @Override public long open(DataSpec spec) throws IOException {
                String address = spec.uri.toString();
                if (addresses.contains(address)) {
                    byte[] body = kept.get(address);
                    if (body == null) {
                        body = fetch(address);
                        if (body.length > 1) kept.put(address, body);
                    }
                    now = new ByteArrayDataSource(body);
                } else {
                    now = film.createDataSource();
                }
                for (TransferListener l : listeners) now.addTransferListener(l);
                return now.open(spec);
            }

            @Override public int read(byte[] buffer, int offset, int length) throws IOException { return now.read(buffer, offset, length); }
            @Override public Uri getUri() { return now == null ? null : now.getUri(); }
            @Override public Map<String, List<String>> getResponseHeaders() { return now == null ? java.util.Collections.emptyMap() : now.getResponseHeaders(); }
            @Override public void close() throws IOException { if (now != null) now.close(); now = null; }
        }

        /** The subtitle file, or a blank one (a single line break) if it couldn't be had in a few seconds. */
        static byte[] fetch(String address) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(address).openConnection();
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout(6_000);
                c.setReadTimeout(8_000);
                c.setRequestProperty("User-Agent", BROWSER);
                if (c.getResponseCode() / 100 != 2) return BLANK;
                InputStream in = c.getInputStream();
                String coding = c.getContentEncoding();
                if (coding != null && coding.toLowerCase(Locale.ROOT).contains("gzip")) in = new java.util.zip.GZIPInputStream(in);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    if (out.size() > 8 * 1024 * 1024) return BLANK; // not a subtitle
                }
                in.close();
                byte[] body = out.toByteArray();
                // Some servers send subtitles gzipped without saying so.
                if (body.length > 2 && (body[0] & 0xff) == 0x1f && (body[1] & 0xff) == 0x8b) {
                    try (InputStream z = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(body))) {
                        ByteArrayOutputStream un = new ByteArrayOutputStream();
                        for (int n; (n = z.read(buf)) > 0; ) un.write(buf, 0, n);
                        body = un.toByteArray();
                    }
                }
                return body.length == 0 ? BLANK : body;
            } catch (IOException | RuntimeException gone) {
                return BLANK;
            } finally {
                if (c != null) c.disconnect();
            }
        }

        private static final byte[] BLANK = {'\n'};
    }

    // ------------------------------------------------------------------ which failures are worth another go

    /** A failure that the same link may well not have a second time: the network, a busy server, a decoder that tripped. */
    static boolean worthAnotherGo(androidx.media3.common.PlaybackException e) {
        switch (e.errorCode) {
            case androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED:
            case androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED:
            case androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT:
            case androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE:
            case androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED:
            case androidx.media3.common.PlaybackException.ERROR_CODE_TIMEOUT:
                return true;
            case androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS: {
                int code = httpStatus(e);
                return code < 0 || code >= 500 || code == 408 || code == 429;
            }
            default:
                return false;
        }
    }

    /** The HTTP status behind a failure, or -1. */
    static int httpStatus(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                return ((androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) t).responseCode;
            }
            if (t.getCause() == t) break;
        }
        return -1;
    }

    /** The player couldn't make out what the stream was (it may be a playlist with a plain-looking address). */
    static boolean unreadable(androidx.media3.common.PlaybackException e) {
        int c = e.errorCode;
        if (c == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                || c == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
                || c == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED
                || c == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED) return true;
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof androidx.media3.exoplayer.source.UnrecognizedInputFormatException) return true;
            if (t.getCause() == t) break;
        }
        return false;
    }

    /** The sound output couldn't be opened or written: usually sound sent as-is to a TV or receiver that then refused it. */
    static boolean soundOutput(androidx.media3.common.PlaybackException e) {
        return e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
                || e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED;
    }

    static boolean decoderStart(androidx.media3.common.PlaybackException e) {
        return e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED;
    }
}
