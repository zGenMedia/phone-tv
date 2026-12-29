package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * How Live TV behaves: what each button on the remote does while a channel plays, and the
 * choices about the guide, the channel list and the panel that says what is on. Every one
 * has a starting value, listed here, and a row in Settings › Live TV.
 */
final class LiveSet {
    /** The way the buttons work: as a TV box does it, or as Phone TV did it before. */
    static final int BOX = 0, EARLIER = 1;

    // What a button can do.
    static final String NEXT = "next", PREVIOUS = "prev", LIST = "list", GUIDE = "guide", GROUPS = "groups", LAST = "last", RECENT = "recent", INFO = "info",
            BUTTONS = "buttons", MENU = "menu", OPTIONS = "options", FAVORITE = "fav", PAUSE = "pause", SUBTITLES = "subs", SOUND = "sound", PICTURE = "picture",
            SEARCH = "search", BACK_A_LITTLE = "back", ON_A_LITTLE = "on", PEEK_UP = "peekUp", PEEK_DOWN = "peekDown", LEAVE = "leave", NOTHING = "none";
    static final String[] ACTIONS = {NEXT, PREVIOUS, LIST, GUIDE, GROUPS, LAST, RECENT, INFO, BUTTONS, MENU, OPTIONS, FAVORITE, PAUSE, SUBTITLES, SOUND, PICTURE,
            SEARCH, BACK_A_LITTLE, ON_A_LITTLE, PEEK_UP, PEEK_DOWN, LEAVE, NOTHING};

    /** The buttons, and what each does until the viewer says otherwise. "+" at the end is the button held down. */
    private static final Map<String, String> KEYS = new LinkedHashMap<>();
    static {
        KEYS.put("ok", RECENT); KEYS.put("ok+", MENU);
        KEYS.put("up", NEXT); KEYS.put("down", PREVIOUS);
        KEYS.put("left", LIST); KEYS.put("left+", GROUPS);
        KEYS.put("right", LAST); KEYS.put("right+", INFO);
        KEYS.put("return", GUIDE); KEYS.put("return+", LEAVE);
        KEYS.put("rewind", PEEK_UP); KEYS.put("forward", PEEK_DOWN);
        KEYS.put("menu", MENU); KEYS.put("menu+", OPTIONS);
        KEYS.put("chUp", NEXT); KEYS.put("chDown", PREVIOUS);
        KEYS.put("info", INFO); KEYS.put("play", PAUSE);
        KEYS.put("red", FAVORITE); KEYS.put("green", GUIDE); KEYS.put("yellow", SUBTITLES); KEYS.put("blue", SEARCH);
    }

    /** What can be taken off the menu under the picture. The player's options always stay. */
    static final String[] MENU_ITEMS = {"mSearch", "mGuide", "mList", "mHistory", "mCaps", "mSound", "mPicture", "mStar"};

    /** Every choice that isn't a button, with the value it starts at. */
    private static final Map<String, Integer> START = new LinkedHashMap<>();
    static {
        START.put("style", BOX);
        START.put("last", 0); START.put("twice", 0);
        START.put("listsAtStart", 0); START.put("listsEvery", 12); START.put("vod", 1);
        START.put("guideAtStart", 0); START.put("guideEvery", 6); START.put("past", 2);
        START.put("groupSort", 0); START.put("showFav", 1); START.put("showRecent", 1); START.put("showAll", 1);
        START.put("preview", 1); START.put("previewPlay", 0); START.put("stay", 1); START.put("sort", 0); START.put("numbers", 1);
        START.put("catchIcon", 1); START.put("bigLogos", 0); START.put("timeLine", 1); START.put("tags", 1); START.put("twoLines", 0); START.put("backNow", 1);
        START.put("listShows", 1); START.put("listAbout", 1); START.put("listStay", 0); START.put("listPlay", 0);
        START.put("panelTop", 0); START.put("panelClock", 1); START.put("panelGroup", 0); START.put("panelAbout", 1); START.put("panelFacts", 1); START.put("panelSecs", 6);
        START.put("recentCount", 10); START.put("recentAfter", 0); START.put("clock", 0); START.put("skip", 15); START.put("remind", 2);
        for (String m : MENU_ITEMS) START.put(m, 1);
    }

    private final SharedPreferences sp;

    LiveSet(Context c) { sp = c.getSharedPreferences("home", Context.MODE_PRIVATE); }

    static String[] keys() { return KEYS.keySet().toArray(new String[0]); }

    int num(String k) {
        Integer first = START.get(k);
        if (first == null) throw new IllegalArgumentException(k);
        return sp.getInt("lv." + k, first);
    }
    boolean on(String k) { return num(k) != 0; }
    void set(String k, int v) { sp.edit().putInt("lv." + k, v).apply(); }

    boolean box() { return num("style") == BOX; }

    /** What this button does while a channel plays; NOTHING for one that isn't used. */
    String does(String key) {
        String first = KEYS.get(key);
        return first == null ? NOTHING : sp.getString("lk." + key, first);
    }
    void setKey(String key, String action) { sp.edit().putString("lk." + key, action).apply(); }

    /** Puts every button back to where it started. */
    void resetKeys() {
        SharedPreferences.Editor e = sp.edit();
        for (String k : KEYS.keySet()) e.remove("lk." + k);
        e.apply();
    }
    boolean ownKeys() { for (String k : KEYS.keySet()) if (sp.contains("lk." + k)) return true; return false; }

    /** Pieces taken off the front or the end of channel names, like "US:" or "FHD"; separated by commas. */
    String trims() { return sp.getString("lvTrim", ""); }
    void setTrims(String s) { sp.edit().putString("lvTrim", s).apply(); }

    /** A channel's name without the pieces the viewer doesn't want to read a thousand times. */
    static String trimmed(String name, String trims) {
        if (trims == null || trims.trim().isEmpty()) return name;
        String out = name.trim();
        for (boolean again = true; again; ) {
            again = false;
            for (String t : trims.split(",")) {
                t = t.trim();
                if (t.isEmpty() || out.length() <= t.length()) continue;
                if (out.regionMatches(true, 0, t, 0, t.length()) && edge(t.charAt(t.length() - 1), out.charAt(t.length()))) { out = out.substring(t.length()).trim(); again = true; }
                else if (out.regionMatches(true, out.length() - t.length(), t, 0, t.length()) && edge(t.charAt(0), out.charAt(out.length() - t.length() - 1))) { out = out.substring(0, out.length() - t.length()).trim(); again = true; }
            }
        }
        // What was between them goes too: "US | ABC" without "US" isn't "| ABC".
        String bare = out.replaceAll("^[\\s|:\\-\\u2013.]+|[\\s|:\\-\\u2013]+$", "");
        return bare.isEmpty() ? name : bare;
    }

    /** "US" is taken off "US ABC", never off "USA Network". */
    private static boolean edge(char piece, char beside) { return !(Character.isLetterOrDigit(piece) && Character.isLetterOrDigit(beside)); }
}
