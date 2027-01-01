package com.zgenmedia.tvhome;

import android.content.SharedPreferences;
import android.view.KeyEvent;

import java.util.Map;
import java.util.TreeMap;

/**
 * Buttons on the remote that do what the viewer picked: the one with a service's logo on it, a
 * coloured one, a spare one. They work while Phone TV is on screen; an app can't change what the
 * remote does in other apps. Live TV has its own choices for the buttons while a channel plays.
 */
final class RemoteButtons {
    static final String LIVE = "live", GUIDE = "guide", SEARCH = "search", VOICE = "voice", LIBRARY = "library", APPS = "apps", SETTINGS = "settings", SAVER = "saver", TOP = "top";
    static final String[] ACTIONS = {TOP, LIVE, GUIDE, SEARCH, VOICE, LIBRARY, APPS, SETTINGS, SAVER};
    static final int[] NAMES = {R.string.button_top, R.string.button_live, R.string.button_guide, R.string.button_search, R.string.button_voice, R.string.button_library,
            R.string.button_apps, R.string.button_settings, R.string.button_saver};
    /** In front of a package name: open that app. */
    static final String APP = "app:";
    private static final String KEY = "button_";

    private RemoteButtons() { }

    /** The ones that move around, type, or belong to the system stay what they are. */
    static boolean free(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_UNKNOWN || e.isPrintingKey() || KeyEvent.isModifierKey(k)) return false;
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER: case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE: case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_TAB: case KeyEvent.KEYCODE_SPACE: case KeyEvent.KEYCODE_DEL: case KeyEvent.KEYCODE_FORWARD_DEL:
            case KeyEvent.KEYCODE_VOLUME_UP: case KeyEvent.KEYCODE_VOLUME_DOWN: case KeyEvent.KEYCODE_VOLUME_MUTE: case KeyEvent.KEYCODE_POWER: case KeyEvent.KEYCODE_SLEEP:
            case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_BUTTON_B:
                return false;
            default: return true;
        }
    }

    static String does(SharedPreferences sp, int key) { return sp.getString(KEY + key, ""); }
    static void set(SharedPreferences sp, int key, String action) { if (action.isEmpty()) sp.edit().remove(KEY + key).apply(); else sp.edit().putString(KEY + key, action).apply(); }

    /** Every button with a job, by its number. */
    static Map<Integer, String> all(SharedPreferences sp) {
        Map<Integer, String> out = new TreeMap<>();
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) if (e.getKey().startsWith(KEY) && e.getValue() instanceof String) {
            try { out.put(Integer.parseInt(e.getKey().substring(KEY.length())), (String) e.getValue()); } catch (NumberFormatException other) { /* not one of these */ }
        }
        return out;
    }

    /** "Red", "Button 3", "Key 183": what Android calls it, tidied up. */
    static String name(int key) {
        String n = KeyEvent.keyCodeToString(key);
        if (!n.startsWith("KEYCODE_")) return "Key " + key;
        n = n.substring(8).replace("PROG_", "").replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }
}
