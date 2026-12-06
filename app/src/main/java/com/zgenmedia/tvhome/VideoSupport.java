package com.zgenmedia.tvhome;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import java.util.Locale;

/**
 * What picture formats this device can actually decode.
 *
 * A TV box such as the Shield shows 4K HDR and Dolby Vision; a phone or a PC emulator
 * usually stops at 1080p. Add-ons label their sources ("2160p", "4K", "DV", "HDR"), so the
 * sources page can say in advance which ones are likely to play as sound over a black
 * screen here, and auto-play can pass them over.
 *
 * Asked once and remembered: the answer can't change while the app runs.
 */
final class VideoSupport {
    private static final java.util.regex.Pattern FOUR_K = java.util.regex.Pattern.compile("\\b4k\\b"),
            DOLBY_VISION = java.util.regex.Pattern.compile("\\b(dv|dovi)\\b");
    private static final java.util.regex.Pattern SD = java.util.regex.Pattern.compile("\\bsd\\b");
    private static Boolean fourK, dolbyVision;

    private VideoSupport() {}

    /** False when a source's own label names a format this device has no decoder for. */
    static boolean likelyToShow(String label) {
        String l = label.toLowerCase(Locale.ROOT);
        // Labels run over several lines ("Torrentio\n4K DV"), so these look anywhere in the text.
        boolean is4k = l.contains("2160") || FOUR_K.matcher(l).find() || l.contains("uhd");
        boolean isDv = DOLBY_VISION.matcher(l).find() || l.contains("dolby vision");
        if (isDv && !l.contains("hdr") && !dolbyVision()) return false; // Dolby Vision with no HDR10 layer to fall back to
        return !is4k || fourK();
    }

    /** The quality a source's label claims, as a line count (2160, 1080, 720, 480), or 0 when it doesn't say. */
    static int quality(String label) {
        String l = label.toLowerCase(Locale.ROOT);
        if (l.contains("2160") || FOUR_K.matcher(l).find() || l.contains("uhd")) return 2160;
        if (l.contains("1080")) return 1080;
        if (l.contains("720")) return 720;
        if (l.contains("480") || l.contains("576") || SD.matcher(l).find()) return 480;
        return 0;
    }

    /**
     * Puts the preferred quality first without dropping anything: exact matches, then the
     * next best below it, then sources that don't say, then the ones above it. Within each
     * the add-ons' own order is kept, since they already sort by what they think is best.
     *
     * With no preference ("Best available"), the highest quality this screen can show leads:
     * 4K first on a device that decodes it, then 1080p, 720p, 480p, then sources that don't
     * say. A device without 4K decoding gets its 4K sources after 1080p rather than first.
     */
    static <T> void sortByPreference(java.util.List<T> sources, final java.util.function.Function<T, String> label, final int preferred) {
        final int best = preferred > 0 ? preferred : fourK() ? 2160 : 1080;
        java.util.Collections.sort(sources, (a, b) -> Integer.compare(rank(quality(label.apply(a)), best, preferred <= 0), rank(quality(label.apply(b)), best, preferred <= 0)));
    }

    private static int rank(int quality, int preferred, boolean highestFirst) {
        if (!highestFirst) return rank(quality, preferred);
        if (quality == 0) return 9_000;                      // unlabelled: after every known quality
        if (quality <= preferred) return preferred - quality; // the best this screen shows, then down
        return 5_000 + quality;                              // above what it shows: after the rest it can
    }

    private static int rank(int quality, int preferred) {
        if (quality == preferred) return 0;
        if (quality == 0) return 5_000;                       // unlabelled: after the known lower ones
        if (quality < preferred) return preferred - quality;  // closest below first
        return 10_000 + quality - preferred;                  // above the preference: last
    }

    static synchronized boolean fourK() {
        if (fourK == null) fourK = decodes("video/hevc", 3840, 2160) || decodes("video/avc", 3840, 2160);
        return fourK;
    }

    static synchronized boolean dolbyVision() {
        if (dolbyVision == null) dolbyVision = decodes("video/dolby-vision", 1920, 1080);
        return dolbyVision;
    }

    private static boolean decodes(String mime, int width, int height) {
        try {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (info.isEncoder()) continue;
                for (String type : info.getSupportedTypes()) {
                    if (!type.equalsIgnoreCase(mime)) continue;
                    MediaCodecInfo.VideoCapabilities video = info.getCapabilitiesForType(type).getVideoCapabilities();
                    if (video != null && video.isSizeSupported(width, height)) return true;
                }
            }
        } catch (RuntimeException unknown) {
            return true; // can't tell: don't warn about something that may well work
        }
        return false;
    }
}
