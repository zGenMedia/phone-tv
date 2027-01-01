package com.zgenmedia.tvhome;

/** Whether a setting is the one somebody is looking for. Shared with the computer app; everything in lower case. */
final class SettingsWords {
    private SettingsWords() { }

    /** Said one way here and another way by the person looking: any of a line finds them all. */
    private static final String[][] SAME = {{"color", "colour", "accent"}, {"subtitle", "caption", "subs"}, {"iptv", "live tv", "channel"},
            {"password", "pin", "lock"}, {"dark", "black"}, {"font", "text size"}, {"login", "log in", "sign in", "account"}, {"sound", "audio", "volume"},
            {"wallpaper", "background"}, {"screensaver", "screen saver"}, {"backup", "save setup", "setup file"}, {"language", "translate"}, {"keyboard", "remote"}};

    /** Every word typed has to be there, in any order. */
    static boolean match(String looked, String text) {
        for (String word : looked.split("\\s+")) {
            boolean there = !word.equals("subs") && has(text, word); // people mean subtitles, not subscriptions
            for (String[] line : SAME) {
                if (there) break;
                boolean mine = false;
                for (String w : line) mine |= word.length() > 2 && (w.startsWith(word) || word.startsWith(w));
                if (mine) for (String w : line) there |= !w.equals("subs") && has(text, w);
            }
            if (!there) return false;
        }
        return true;
    }

    /** At the start of a word, so "pin" isn't found in "typing". Chinese and Japanese don't put spaces between words. */
    private static boolean has(String text, String word) {
        for (int at = text.indexOf(word); at >= 0; at = text.indexOf(word, at + 1)) {
            if (at == 0 || word.charAt(0) > 0x2E80 || !Character.isLetterOrDigit(text.charAt(at - 1))) return true;
        }
        return false;
    }
}
