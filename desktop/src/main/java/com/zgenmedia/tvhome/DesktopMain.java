package com.zgenmedia.tvhome;

/** Starts the app. Kept apart from the JavaFX class so a plain "java -jar" works without module flags. */
public final class DesktopMain {
    public static void main(String[] args) {
        // "--selftest <file>": the build's own check of an installed copy. The window opens, the
        // player engine plays a second of sound, the result is written to the file, and it closes.
        if (args.length >= 2 && "--selftest".equals(args[0])) System.setProperty("phonetv.selftest", args[1]);
        // "--open tt0816692" starts on that title's page; "--open addons" or "--open settings" on that tab.
        if (args.length >= 2 && "--open".equals(args[0])) System.setProperty("phonetv.open", args[1]);
        DesktopApp.launch(DesktopApp.class, args);
    }
}
