package com.zgenmedia.tvhome;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Sends a video to a Chromecast, or a TV with Chromecast built in, on the same network.
 *
 * Written against the protocol the devices speak rather than Google's sender library, which
 * is closed and needs Google Play services: so it works the same on a TV box with no Google
 * apps and in the computer app. Finding devices is one question asked of the local network
 * (who here is a "_googlecast" device); sending is a secure connection to the device, a
 * request to open its plain video player, and the address of the video. The device then
 * fetches the video itself, so only addresses it can reach by itself can be sent: a link
 * from a download service or a direct link, not a torrent running inside this app.
 */
final class Cast {
    static final String PLAYER_APP = "CC1AD845"; // the plain video player every Chromecast has
    private static final String NS_CONNECT = "urn:x-cast:com.google.cast.tp.connection", NS_BEAT = "urn:x-cast:com.google.cast.tp.heartbeat",
            NS_RECEIVER = "urn:x-cast:com.google.cast.receiver", NS_MEDIA = "urn:x-cast:com.google.cast.media";

    static final class Device {
        final String name, host;
        final int port;
        Device(String name, String host, int port) { this.name = name; this.host = host; this.port = port; }
        @Override public String toString() { return name; }
    }

    private Cast() { }

    // ------------------------------------------------------------ finding devices

    /** Asks the network who is a Chromecast and listens for {@code waitMs}. Blocking. */
    static List<Device> find(int waitMs) {
        Map<String, Device> found = new LinkedHashMap<>();
        try (DatagramSocket socket = new DatagramSocket()) {
            byte[] q = question();
            InetAddress all = InetAddress.getByName("224.0.0.251");
            socket.setSoTimeout(400);
            long until = System.currentTimeMillis() + waitMs, asked = 0;
            byte[] buf = new byte[9000];
            while (System.currentTimeMillis() < until) {
                // Asked more than once: the first question is often lost while Wi-Fi wakes up.
                if (System.currentTimeMillis() - asked > 1000) { socket.send(new DatagramPacket(q, q.length, all, 5353)); asked = System.currentTimeMillis(); }
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try { socket.receive(p); } catch (SocketTimeoutException quiet) { continue; }
                Device d = read(buf, p.getLength(), p.getAddress().getHostAddress());
                if (d != null && !found.containsKey(d.host)) found.put(d.host, d);
            }
        } catch (IOException | RuntimeException e) {
            // No network, or one that doesn't pass these questions on: nothing found.
        }
        return new ArrayList<>(found.values());
    }

    /** The question "who is _googlecast._tcp.local", with the bit that asks for the answer straight back to us. */
    static byte[] question() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(new byte[]{0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0}, 0, 12);
        for (String part : new String[]{"_googlecast", "_tcp", "local"}) {
            byte[] b = part.getBytes(StandardCharsets.US_ASCII);
            o.write(b.length);
            o.write(b, 0, b.length);
        }
        o.write(new byte[]{0, 0, 12, (byte) 0x80, 1}, 0, 5); // end of name, type PTR, class IN + answer-to-me
        return o.toByteArray();
    }

    /** A device out of one answer: it must speak of _googlecast, and its name is the "fn=" note. Null when it isn't one. */
    static Device read(byte[] b, int len, String from) {
        if (len < 12 || (b[2] & 0x80) == 0) return null; // not an answer
        if (indexOf(b, len, "_googlecast".getBytes(StandardCharsets.US_ASCII), 0) < 0) return null;
        String name = null;
        byte[] fn = "fn=".getBytes(StandardCharsets.US_ASCII);
        int at = indexOf(b, len, fn, 12);
        if (at > 0) {
            int size = (b[at - 1] & 0xFF) - 3; // each note is a length and then "key=value"
            if (size > 0 && at + 3 + size <= len) name = new String(b, at + 3, size, StandardCharsets.UTF_8);
        }
        return new Device(name == null || name.isEmpty() ? "Chromecast (" + from + ")" : name, from, 8009);
    }

    private static int indexOf(byte[] b, int len, byte[] what, int start) {
        outer:
        for (int i = start; i + what.length <= len; i++) {
            for (int j = 0; j < what.length; j++) if (b[i + j] != what[j]) continue outer;
            return i;
        }
        return -1;
    }

    // ------------------------------------------------------------ the message format

    /** One message as the devices expect it: its length, then the six fields. */
    static byte[] frame(String from, String to, String namespace, String json) {
        ByteArrayOutputStream m = new ByteArrayOutputStream();
        m.write(0x08); m.write(0);                    // 1: protocol version 0
        text(m, 0x12, from);                          // 2: who sends
        text(m, 0x1A, to);                            // 3: who it is for
        text(m, 0x22, namespace);                     // 4: what it is about
        m.write(0x28); m.write(0);                    // 5: the payload is text
        text(m, 0x32, json);                          // 6: the payload
        byte[] body = m.toByteArray(), out = new byte[body.length + 4];
        out[0] = (byte) (body.length >>> 24); out[1] = (byte) (body.length >>> 16); out[2] = (byte) (body.length >>> 8); out[3] = (byte) body.length;
        System.arraycopy(body, 0, out, 4, body.length);
        return out;
    }

    private static void text(ByteArrayOutputStream m, int tag, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        m.write(tag);
        int n = b.length;
        while (n > 0x7F) { m.write((n & 0x7F) | 0x80); n >>>= 7; }
        m.write(n);
        m.write(b, 0, b.length);
    }

    /** The fields of one message body (without its length): {from, to, namespace, payload}. */
    static String[] parse(byte[] body) {
        String[] out = {"", "", "", ""};
        int i = 0;
        while (i < body.length) {
            int tag = body[i++] & 0xFF, field = tag >>> 3, kind = tag & 7;
            long n = 0;
            int shift = 0;
            while (i < body.length) { int c = body[i++] & 0xFF; n |= (long) (c & 0x7F) << shift; shift += 7; if ((c & 0x80) == 0) break; }
            if (kind == 2) {
                int size = (int) n;
                if (size < 0 || i + size > body.length) break;
                if (field == 2 || field == 3 || field == 4 || field == 6) out[field == 6 ? 3 : field - 2] = new String(body, i, size, StandardCharsets.UTF_8);
                i += size;
            } else if (kind != 0) break; // nothing else is ever sent
        }
        return out;
    }

    // ------------------------------------------------------------ one sending

    /** A connection to one device, with a video playing on it. */
    static final class Session implements java.io.Closeable {
        private final Socket socket;
        private final OutputStream out;
        private final DataInputStream in;
        private final String me = "sender-" + Long.toHexString(System.nanoTime() & 0xFFFFFF);
        private String transport;
        private int mediaSession = -1, request = 1;
        private volatile boolean open = true;
        /** "PLAYING", "PAUSED", "BUFFERING", "IDLE", or "" before the device has said. */
        volatile String state = "";
        volatile String idleReason = "";

        Session(Device d) throws IOException {
            try {
                SSLContext tls = SSLContext.getInstance("TLS");
                // The device signs its own certificate; there is no authority to check it against on a home network.
                tls.init(null, new TrustManager[]{new X509TrustManager() {
                    @Override public void checkClientTrusted(java.security.cert.X509Certificate[] c, String a) { }
                    @Override public void checkServerTrusted(java.security.cert.X509Certificate[] c, String a) { }
                    @Override public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
                }}, null);
                Socket plain = new Socket();
                plain.connect(new InetSocketAddress(d.host, d.port), 6000);
                socket = tls.getSocketFactory().createSocket(plain, d.host, d.port, true);
                ((SSLSocket) socket).startHandshake();
            } catch (java.security.GeneralSecurityException e) { throw new IOException(e); }
            socket.setSoTimeout(5000);
            out = socket.getOutputStream();
            in = new DataInputStream(socket.getInputStream());
            send("receiver-0", NS_CONNECT, "{\"type\":\"CONNECT\"}");
        }

        private synchronized void send(String to, String ns, String json) throws IOException {
            out.write(frame(me, to, ns, json));
            out.flush();
        }

        /** The next message, with pings answered along the way. Null when nothing came within the wait. */
        private String[] next() throws IOException {
            int len;
            try { len = in.readInt(); } catch (SocketTimeoutException quiet) { send("receiver-0", NS_BEAT, "{\"type\":\"PING\"}"); return null; }
            if (len <= 0 || len > 1 << 20) throw new IOException("bad message");
            byte[] body = new byte[len];
            in.readFully(body);
            String[] m = parse(body);
            if (NS_BEAT.equals(m[2]) && m[3].contains("PING")) { send(m[0], NS_BEAT, "{\"type\":\"PONG\"}"); return null; }
            return m;
        }

        /**
         * Opens the device's video player and gives it the video. Returns once the device has
         * taken it; throws with the device's own reason when it won't play it.
         */
        void play(String url, String mime, String title, String poster, long startMs) throws IOException, JSONException {
            send("receiver-0", NS_RECEIVER, new JSONObject().put("type", "LAUNCH").put("appId", PLAYER_APP).put("requestId", request++).toString());
            long until = System.currentTimeMillis() + 20_000;
            while (transport == null) {
                if (System.currentTimeMillis() > until) throw new IOException("The TV didn't open its player");
                String[] m = next();
                if (m == null || !NS_RECEIVER.equals(m[2])) continue;
                JSONObject o = new JSONObject(m[3]);
                if ("LAUNCH_ERROR".equals(o.optString("type"))) throw new IOException("The TV refused: " + o.optString("reason"));
                JSONObject status = o.optJSONObject("status");
                JSONArray apps = status == null ? null : status.optJSONArray("applications");
                for (int i = 0; apps != null && i < apps.length(); i++) {
                    if (PLAYER_APP.equals(apps.getJSONObject(i).optString("appId"))) transport = apps.getJSONObject(i).optString("transportId", null);
                }
            }
            send(transport, NS_CONNECT, "{\"type\":\"CONNECT\"}");
            JSONObject meta = new JSONObject().put("metadataType", 0).put("title", title == null ? "" : title);
            if (poster != null && !poster.isEmpty()) meta.put("images", new JSONArray().put(new JSONObject().put("url", poster)));
            JSONObject media = new JSONObject().put("contentId", url).put("streamType", "BUFFERED").put("contentType", mime).put("metadata", meta);
            send(transport, NS_MEDIA, new JSONObject().put("type", "LOAD").put("requestId", request++).put("media", media)
                    .put("autoplay", true).put("currentTime", startMs / 1000.0).toString());
            until = System.currentTimeMillis() + 30_000;
            while (mediaSession < 0) {
                if (System.currentTimeMillis() > until) throw new IOException("The TV didn't start the video");
                String[] m = next();
                if (m == null || !NS_MEDIA.equals(m[2])) continue;
                JSONObject o = new JSONObject(m[3]);
                String type = o.optString("type");
                if ("LOAD_FAILED".equals(type) || "LOAD_CANCELLED".equals(type) || "INVALID_REQUEST".equals(type))
                    throw new IOException("The TV can't play this video. Its player takes MP4, WebM and HLS; some MKV files work and some don't.");
                heard(o);
            }
        }

        private void heard(JSONObject o) {
            JSONArray list = o.optJSONArray("status");
            if (list == null || list.length() == 0) return;
            JSONObject s = list.optJSONObject(0);
            if (s == null) return;
            mediaSession = s.optInt("mediaSessionId", mediaSession);
            state = s.optString("playerState", state);
            idleReason = s.optString("idleReason", "");
        }

        /** Keeps the connection alive and the state current. Call every few seconds from a background thread; false once it is over. */
        boolean tick() {
            if (!open) return false;
            try {
                String[] m = next();
                if (m != null && NS_MEDIA.equals(m[2])) heard(new JSONObject(m[3]));
                if (m != null && NS_CONNECT.equals(m[2]) && m[3].contains("CLOSE")) { open = false; return false; }
                return true;
            } catch (IOException | JSONException e) { open = false; return false; }
        }

        private void media(String type, Double seekTo) throws IOException, JSONException {
            if (transport == null || mediaSession < 0) return;
            JSONObject o = new JSONObject().put("type", type).put("requestId", request++).put("mediaSessionId", mediaSession);
            if (seekTo != null) o.put("currentTime", seekTo);
            send(transport, NS_MEDIA, o.toString());
        }

        void pause() throws IOException, JSONException { media("PAUSE", null); }
        void resume() throws IOException, JSONException { media("PLAY", null); }
        void seekTo(long ms) throws IOException, JSONException { media("SEEK", ms / 1000.0); }

        /** Stops the video and lets the device go back to its own screen. */
        void stop() {
            try { send("receiver-0", NS_RECEIVER, new JSONObject().put("type", "STOP").put("requestId", request++).toString()); }
            catch (IOException | JSONException ignored) { /* it may already be gone */ }
            close();
        }

        @Override public void close() {
            open = false;
            try { socket.close(); } catch (IOException ignored) { }
        }
    }

    /**
     * The address the TV itself can fetch. A link to this device (the download-service gate hands
     * those out) is followed one step to the service's own link; a torrent running here has no
     * such link, and null says so.
     */
    static String forTv(String url) throws IOException {
        if (url == null) return null;
        if (!url.startsWith("http://127.0.0.1") && !url.startsWith("http://localhost")) return url.startsWith("http") ? url : null;
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(8000);
            c.setReadTimeout(60_000); // the service may be fetching the file's link
            int code = c.getResponseCode();
            String to = c.getHeaderField("Location");
            if (code >= 300 && code < 400 && to != null && to.startsWith("http") && !to.startsWith("http://127.0.0.1")) return to;
            return null;
        } finally { c.disconnect(); }
    }

    /** What kind of video an address is, as the device wants to be told. */
    static String mime(String url) {
        String u = url == null ? "" : url.toLowerCase(java.util.Locale.ROOT);
        int q = u.indexOf('?');
        if (q > 0) u = u.substring(0, q);
        if (u.endsWith(".m3u8")) return "application/x-mpegURL";
        if (u.endsWith(".mpd")) return "application/dash+xml";
        if (u.endsWith(".webm")) return "video/webm";
        if (u.endsWith(".mkv")) return "video/x-matroska";
        return "video/mp4";
    }
}
