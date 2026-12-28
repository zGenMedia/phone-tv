package com.zgenmedia.tvhome;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shows that are already over, on channels whose provider keeps them. Each kind of provider
 * asks for them its own way; the playlist says which, and this works out the address.
 */
final class CatchUp {
    private CatchUp() {}

    private static final Pattern XTREAM = Pattern.compile("^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/(\\d+)(?:\\.\\w+)?$");
    private static final Pattern DATED = Pattern.compile("\\$?\\{(utc|start|utcend|end|lutc|now|timestamp|duration|offset|Y|m|d|H|M|S)(?::([^}]*))?\\}");

    /** Whether this show can still be asked for. */
    static boolean has(Iptv.Channel c, LiveGuide.Show s, long now) {
        return c != null && s != null && c.archiveDays > 0 && s.start < now && s.start > now - c.archiveDays * 86_400_000L && !on(c, s, now).isEmpty();
    }

    /** The address of a whole show, from its start to its end. */
    static String on(Iptv.Channel c, LiveGuide.Show s, long now) { return on(c, null, s.start, s.end, now); }

    /**
     * @param src the channel's playlist, for its clock's time zone; null reads the times as UTC
     * @return the address to play, or "" when the playlist doesn't say how to ask
     */
    static String on(Iptv.Channel c, Iptv.Source src, long start, long end, long now) {
        String how = c.catchup.toLowerCase(Locale.ROOT), from = c.catchupSource;
        long a = start / 1000, z = end / 1000;
        Matcher x = XTREAM.matcher(c.url);
        // An address given outright wins over whatever its kind is called.
        if (!from.isEmpty()) {
            String filled = fill(from, a, z, now / 1000);
            return from.matches("(?i)^(https?|rtsp|rtmp|udp)://.*") && !how.equals("append") ? filled : c.url + filled;
        }
        if (how.equals("shift") || how.equals("archive") || how.equals("timeshift")) {
            return c.url + (c.url.contains("?") ? "&" : "?") + "utc=" + a + "&lutc=" + now / 1000;
        }
        if (how.startsWith("flussonic") || how.equals("fs")) {
            int q = c.url.indexOf('?');
            String path = q < 0 ? c.url : c.url.substring(0, q), rest = q < 0 ? "" : c.url.substring(q);
            int slash = path.lastIndexOf('/');
            if (slash < 9) return "";
            String last = path.substring(slash + 1), base = path.substring(0, slash + 1);
            if (last.endsWith(".m3u8")) return base + last.substring(0, last.length() - 5) + "-" + a + "-" + (z - a) + ".m3u8" + rest;
            return base + "timeshift_abs-" + a + ".ts" + rest;
        }
        if (x.matches()) {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone(src == null || src.zone.isEmpty() ? "UTC" : src.zone));
            // The end is rounded up, so a show that ends on the half minute keeps its last words.
            return x.group(1) + "/timeshift/" + x.group(2) + "/" + x.group(3) + "/" + Math.max(1, (z - a + 59) / 60) + "/" + f.format(new Date(start)) + "/" + x.group(4) + ".ts";
        }
        return "";
    }

    /** Puts the times into a provider's template: seconds since 1970, a length, or the date in parts. */
    static String fill(String template, long start, long end, long now) {
        Matcher m = DATED.matcher(template);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String what = m.group(1), as = m.group(2);
            String v;
            switch (what) {
                case "utc": case "start": v = as == null ? String.valueOf(start) : dated(as, start); break;
                case "utcend": case "end": v = as == null ? String.valueOf(end) : dated(as, end); break;
                case "lutc": case "now": case "timestamp": v = as == null ? String.valueOf(now) : dated(as, now); break;
                case "duration": case "offset": {
                    long n = what.equals("duration") ? end - start : now - start;
                    long by = 1;
                    try { if (as != null) by = Math.max(1, Long.parseLong(as.trim())); } catch (NumberFormatException odd) { /* seconds, then */ }
                    v = String.valueOf(n / by);
                    break;
                }
                default: v = dated(what, start);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(v));
        }
        return m.appendTail(out).toString();
    }

    /** "Y-m-d:H-M" with each letter as its part of the date, in UTC. */
    private static String dated(String as, long seconds) {
        java.util.Calendar c = java.util.Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US);
        c.setTimeInMillis(seconds * 1000);
        StringBuilder b = new StringBuilder();
        for (char k : as.toCharArray()) {
            switch (k) {
                case 'Y': b.append(c.get(java.util.Calendar.YEAR)); break;
                case 'm': two(b, c.get(java.util.Calendar.MONTH) + 1); break;
                case 'd': two(b, c.get(java.util.Calendar.DAY_OF_MONTH)); break;
                case 'H': two(b, c.get(java.util.Calendar.HOUR_OF_DAY)); break;
                case 'M': two(b, c.get(java.util.Calendar.MINUTE)); break;
                case 'S': two(b, c.get(java.util.Calendar.SECOND)); break;
                default: b.append(k);
            }
        }
        return b.toString();
    }

    private static void two(StringBuilder b, int n) { if (n < 10) b.append('0'); b.append(n); }
}
