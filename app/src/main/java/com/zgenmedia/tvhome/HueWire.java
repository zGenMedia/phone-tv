package com.zgenmedia.tvhome;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * The line to a Philips Hue bridge. Bridges with current firmware answer on https only, with a
 * certificate that carries the bridge's own number in place of a web address, so no phone or TV
 * can check it the usual way. The certificate met when the bridge's button is pressed is
 * remembered instead, and from then on only that bridge is talked to. The first, round bridges
 * never had https, so plain http on the home network is the second thing tried.
 *
 * Blocking: off the main thread only, and only ever to an address on the home network.
 */
final class HueWire {

    /** The bridge at this address showed another certificate then the one it was paired with. */
    static final class Changed extends CertificateException {
        private static final long serialVersionUID = 1L;
        Changed() { super("the bridge's certificate changed"); }
    }

    private HueWire() {}

    /**
     * @param base  "https://192.168.1.20" or "http://…"
     * @param known the certificate's fingerprint to insist on, or empty to take the one shown
     * @param met   the fingerprint shown is put in here, when not null
     */
    static String ask(String method, String base, String path, String body, String known, String[] met, int timeoutMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        try {
            if (c instanceof HttpsURLConnection) trust((HttpsURLConnection) c, known, met);
            c.setRequestMethod(method);
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setInstanceFollowRedirects(false); // a bridge that points to https is asked there properly
            c.setUseCaches(false);
            if (body != null) {
                byte[] b = body.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(b.length);
                try (java.io.OutputStream out = c.getOutputStream()) { out.write(b); }
            }
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) throw new Http.StatusException(code, base);
            try (java.io.InputStream in = c.getInputStream()) { return new String(Http.readAll(in), StandardCharsets.UTF_8); }
        } finally {
            c.disconnect();
        }
    }

    private static void trust(HttpsURLConnection c, final String known, final String[] met) throws IOException {
        X509TrustManager bridge = new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException { throw new CertificateException("not a server"); }
            @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                if (chain == null || chain.length == 0) throw new CertificateException("no certificate");
                String print = fingerprint(chain[0]);
                if (known != null && !known.isEmpty() && !known.equals(print)) throw new Changed();
                if (met != null) met[0] = print;
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        try {
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(null, new TrustManager[]{bridge}, null);
            c.setSSLSocketFactory(tls.getSocketFactory());
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException(e);
        }
        // The certificate names the bridge's number, never its address: which bridge it is was settled above.
        c.setHostnameVerifier((host, session) -> true);
    }

    /** Of the key, so a renewed certificate on the same bridge is still the same bridge. */
    private static String fingerprint(X509Certificate cert) throws CertificateException {
        try {
            StringBuilder s = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded())) s.append(String.format(java.util.Locale.US, "%02x", b));
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new CertificateException(e);
        }
    }

    /** How a bridge at this address answers: "https://…", "http://…", or empty when it isn't a Hue bridge. */
    static String reach(String address, int timeoutMs) {
        String[] ways = address.startsWith("http") ? new String[]{address} : new String[]{"https://" + address, "http://" + address};
        for (String base : ways) {
            try { if (ask("GET", base, "/api/config", null, "", null, timeoutMs).contains("\"bridgeid\"")) return base; }
            catch (IOException | RuntimeException notThisWay) { /* the other */ }
        }
        return "";
    }

    /** Knocks on every address of a home network ("192.168.1.") and returns the ones a Hue bridge answers at. */
    static List<String> sweep(final String prefix, int port) {
        final List<String> out = Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(40);
        for (int i = 1; i < 255; i++) {
            final String host = prefix + i;
            pool.execute(() -> {
                for (int p : new int[]{port, 80}) {
                    try (Socket s = new Socket()) { s.connect(new InetSocketAddress(host, p), 600); }
                    catch (IOException closed) { continue; }
                    if (!reach(host, 4_000).isEmpty()) out.add(host);
                    return;
                }
            });
        }
        pool.shutdown();
        try { if (!pool.awaitTermination(25, TimeUnit.SECONDS)) pool.shutdownNow(); }
        catch (InterruptedException e) { pool.shutdownNow(); Thread.currentThread().interrupt(); }
        return new ArrayList<>(out);
    }
}
