package com.zgenmedia.tvhome;

import java.util.Locale;
import java.util.regex.Pattern;

/** Reads a source's quality from its label, as the TV app does. What a screen can show isn't asked here: VLC's engine plays them all. */
final class VideoSupport {
    private static final Pattern FOUR_K = Pattern.compile("\\b4k\\b"), SD = Pattern.compile("\\bsd\\b");
    private VideoSupport() { }

    static int quality(String label) {
        String l = label.toLowerCase(Locale.ROOT);
        if (l.contains("2160") || FOUR_K.matcher(l).find() || l.contains("uhd")) return 2160;
        if (l.contains("1080")) return 1080;
        if (l.contains("720")) return 720;
        if (l.contains("480") || l.contains("576") || SD.matcher(l).find()) return 480;
        return 0;
    }
}
