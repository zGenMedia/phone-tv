package com.zgenmedia.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import java.util.Locale;

/**
 * The language Phone TV speaks. It follows the device unless the viewer picks one here, which
 * matters on TV boxes where changing the whole device's language is a chore (or isnt wanted).
 *
 * A language pack is a strings file under res/values-xx. Anything a pack hasn't translated yet
 * shows in English rather than not at all.
 */
final class Lang {
    /** "" follows the device. The rest are the packs shipped so far. */
    static final String[] CODES = {"", "en", "fr", "pt", "ru", "zh", "ja"};
    private static final String[] NAMES = {"", "English", "Français", "Português", "Русский", "中文", "日本語"};

    private Lang() {}

    static String chosen(Context c) {
        return c.getSharedPreferences("home", Context.MODE_PRIVATE).getString("language", "");
    }

    static int chosenIndex(Context c) {
        String code = chosen(c);
        for (int i = 0; i < CODES.length; i++) if (CODES[i].equals(code)) return i;
        return 0;
    }

    static String[] names(Context c) {
        String[] out = NAMES.clone();
        out[0] = c.getString(R.string.set_language_device);
        return out;
    }

    /** Picks a language and draws the screen again in it. */
    static void choose(Activity a, int index) {
        if (index < 0 || index >= CODES.length || index == chosenIndex(a)) return;
        a.getSharedPreferences("home", Context.MODE_PRIVATE).edit().putString("language", CODES[index]).apply();
        a.recreate();
    }

    /** A screen's context in the chosen language; the context itself when the device's is followed. */
    static Context wrap(Context base) {
        String code = chosen(base);
        if (code.isEmpty()) return base;
        Locale locale = new Locale(code);
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.setLocale(locale);
        return base.createConfigurationContext(cfg);
    }

    /**
     * Words fetched outside a screen (a message put together in the background) come from the
     * app's own resources, so those are set to the chosen language as well.
     */
    @SuppressWarnings("deprecation")
    static void apply(Context c) {
        String code = chosen(c);
        if (code.isEmpty()) return;
        android.content.res.Resources r = c.getApplicationContext().getResources();
        Configuration cfg = new Configuration(r.getConfiguration());
        cfg.setLocale(new Locale(code));
        r.updateConfiguration(cfg, r.getDisplayMetrics());
    }
}
