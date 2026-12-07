package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Plug-ins: the heavy pieces of Phone TV that not everyone needs, kept out of the base app.
 *
 * The base app is the launcher, the player and everything on the menus, and is a few MB.
 * What made the download big were two engines written for the processor itself: the one
 * that plays torrents on the device, and the decoders for the sound and picture formats a
 * device can't play by itself. Each is now a plug-in that is added only if its wanted.
 *
 * A plug-in is a split of this same app, the way Android splits apps for the Play Store. It
 * is installed by the system's own installer, which refuses anything not signed with the key
 * the base app was signed with, so a plug-in can only ever come from where Phone TV did.
 * Nothing is loaded from a download by the app itself, and the files are checked against the
 * published checksum before the installer is even asked. With every plug-in added, the app
 * is exactly the complete Phone TV: same screens, same settings, nothing looks diffrent.
 */
final class Plugins {
    /** Plays torrents on this device. Not needed with a download service, or without torrents at all. */
    static final String TORRENTS = "torrents";
    /** Sound and picture formats beyond the device's own: DTS, AC3, some 10-bit video, styled subtitles. */
    static final String FORMATS = "formats";
    static final String[] ALL = {FORMATS, TORRENTS};

    private Plugins() {}

    /** The library each plug-in is known by: there once the plug-in is installed, however it got there. */
    private static String marker(String plugin) { return TORRENTS.equals(plugin) ? "torrent4j" : "ffmpegJNI"; }

    /**
     * Whether a plug-in is installed. True on the complete download (which carries them all)
     * and on a base app the plug-in was added to; the two can't be told apart, and don't need to be.
     */
    static boolean has(Context c, String plugin) {
        ClassLoader loader = c.getClassLoader();
        if (loader instanceof dalvik.system.BaseDexClassLoader) {
            return ((dalvik.system.BaseDexClassLoader) loader).findLibrary(marker(plugin)) != null;
        }
        return true; // not on a device (the tests): everything is there
    }

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("home", Context.MODE_PRIVATE); }

    /**
     * The plug-ins the next install should leave this device with: the ones it has, with
     * whatever the viewer just asked to add or take away.
     */
    static Set<String> wanted(Context c) {
        Set<String> out = new LinkedHashSet<>();
        for (String p : ALL) {
            String asked = sp(c).getString("plugin_" + p, "");
            if ("add".equals(asked) || (has(c, p) && !"remove".equals(asked))) out.add(p);
        }
        return out;
    }

    /** Asks for a plug-in to be added or taken away. It happens at the install that follows. */
    static void ask(Context c, String plugin, boolean add) { sp(c).edit().putString("plugin_" + plugin, add ? "add" : "remove").apply(); }

    /** An install went through (or was given up): the device is as it is, and nothing more is asked. */
    static void settled(Context c) {
        SharedPreferences.Editor e = sp(c).edit();
        for (String p : ALL) e.remove("plugin_" + p);
        e.apply();
    }

    static int name(String plugin) { return TORRENTS.equals(plugin) ? R.string.plugin_torrents : R.string.plugin_formats; }

    static int about(String plugin) { return TORRENTS.equals(plugin) ? R.string.plugin_torrents_about : R.string.plugin_formats_about; }
}
