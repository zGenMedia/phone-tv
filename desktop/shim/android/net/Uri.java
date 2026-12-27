package android.net;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;

/** The few things the shared code asks of an address. */
public final class Uri {
    private final String text;
    private URI parsed;

    private Uri(String text) {
        this.text = text;
        try { parsed = new URI(text.replace(" ", "%20").replace("|", "%7C")); } catch (Exception e) { parsed = null; }
    }

    public static Uri parse(String s) { return new Uri(s == null ? "" : s); }

    public static String encode(String s) {
        if (s == null) return null;
        try { return URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("%7E", "~"); }
        catch (UnsupportedEncodingException e) { return s; }
    }

    public static String decode(String s) {
        if (s == null) return null;
        try { return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8"); } catch (Exception e) { return s; }
    }

    public String getScheme() { return parsed == null ? null : parsed.getScheme(); }
    public String getHost() { return parsed == null ? null : parsed.getHost(); }
    public int getPort() { return parsed == null ? -1 : parsed.getPort(); }
    public String getPath() { return parsed == null ? null : parsed.getPath(); }
    public String getQuery() { return parsed == null ? null : parsed.getQuery(); }
    public String getLastPathSegment() {
        String p = getPath();
        if (p == null || p.isEmpty()) return null;
        if (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p.substring(p.lastIndexOf('/') + 1);
    }
    public String getQueryParameter(String key) {
        String q = parsed == null ? null : parsed.getRawQuery();
        if (q == null) return null;
        for (String part : q.split("&")) {
            int eq = part.indexOf('=');
            String k = eq < 0 ? part : part.substring(0, eq);
            if (decode(k).equals(key)) return eq < 0 ? "" : decode(part.substring(eq + 1));
        }
        return null;
    }
    public Builder buildUpon() { return new Builder(this); }

    /** Puts an address together again, piece by piece. */
    public static final class Builder {
        private final String front;
        private String path, query;

        private Builder(Uri from) {
            front = from.getScheme() + "://" + (from.parsed == null ? "" : from.parsed.getRawAuthority());
            path = from.getPath() == null ? "" : from.getPath();
            query = from.parsed == null ? null : from.parsed.getRawQuery();
        }
        public Builder path(String p) { path = p; return this; }
        public Builder clearQuery() { query = null; return this; }
        public Builder appendQueryParameter(String k, String v) { query = (query == null || query.isEmpty() ? "" : query + "&") + encode(k) + "=" + encode(v); return this; }
        public Uri build() { return parse(front + encode(path).replace("%2F", "/") + (query == null ? "" : "?" + query)); }
    }

    @Override public String toString() { return text; }
    @Override public boolean equals(Object o) { return o instanceof Uri && ((Uri) o).text.equals(text); }
    @Override public int hashCode() { return text.hashCode(); }
}
