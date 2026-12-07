package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * The parts of Phone TV that can be switched on or off.
 *
 * Phone TV is always a home screen for apps. On top of that sit three parts, each of which
 * the viewer can have or leave out: movies and shows (the catalog, add-ons, library, search
 * and scenes), live TV from a playlist, and the lights. A part that is off dissapears from
 * the menus and does nothing in the background; its settings are kept, so switching it back
 * on brings everything back as it was.
 *
 * Installs from before parts existed have all of them on, which is how they always were.
 */
final class Features {
    static final String MOVIES = "movies", LIVE = "live", HOME = "home";
    static final String[] ALL = {MOVIES, LIVE, HOME};

    private Features() {}

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("home", Context.MODE_PRIVATE); }

    static boolean on(Context c, String part) { return sp(c).getBoolean("part_" + part, true); }

    static void set(Context c, String part, boolean on) { sp(c).edit().putBoolean("part_" + part, on).apply(); }

    static int name(String part) {
        switch (part) {
            case LIVE: return R.string.part_live;
            case HOME: return R.string.part_home;
            default: return R.string.part_movies;
        }
    }

    static int about(String part) {
        switch (part) {
            case LIVE: return R.string.part_live_about;
            case HOME: return R.string.part_home_about;
            default: return R.string.part_movies_about;
        }
    }
}
