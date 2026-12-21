package com.zgenmedia.tvhome;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * Finishing the Home button setup on the TV itself, with no computer.
 *
 * A TV won't let an app installed from a file switch on its own accessibility service, and
 * newer Google TV won't let the viewer do it from Settings either. The way round has always
 * been a few commands sent from a computer over ADB. This sends the same commands from the TV
 * to itself: Phone TV connects to the TV's own debugging service, which the viewer switches on
 * and pairs with a code, and runs them there.
 *
 * This class is the part every edition has: which commands, in what order, and what the answers
 * mean. The connection is {@code AdbLink}, which only the site edition carries.
 */
final class SelfSetup {
    /** {@code AdbLink.setUp}'s answer when the TV wants a pairing code first. */
    static final String NEEDS_CODE = "needs-code";

    interface Progress { void at(String step); }

    /** Runs one command on the TV and gives back what it printed. */
    interface Shell { String run(String command) throws Exception; }

    private SelfSetup() { }

    /** Whether this edition can do it at all. */
    static boolean available() {
        try { Class.forName("com.zgenmedia.tvhome.AdbLink"); return true; }
        catch (ClassNotFoundException | LinkageError none) { return false; }
    }

    /**
     * Connects and runs the setup. Blocking, up to a couple of minutes.
     *
     * @param pairPort the port on the TV's "Pair device with pairing code" popup, or 0 to find it
     * @param pairCode the six digits on that popup, or null when the TV is already paired or uses network debugging
     * @return null when it worked, {@link #NEEDS_CODE}, or a sentence saying what went wrong
     */
    static String run(Context c, int pairPort, String pairCode, Progress progress) {
        try {
            Object said = Class.forName("com.zgenmedia.tvhome.AdbLink")
                    .getMethod("setUp", Context.class, int.class, String.class, Progress.class)
                    .invoke(null, c.getApplicationContext(), pairPort, pairCode, progress);
            return (String) said;
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable why = e.getCause() == null ? e : e.getCause();
            return why.getMessage() == null ? why.getClass().getSimpleName() : why.getMessage();
        } catch (ReflectiveOperationException | LinkageError e) {
            return "This edition of Phone TV can't do the setup itself.";
        }
    }

    /** The list of switched-on accessibility services with ours in it once, the others kept as they were. */
    static String withService(String current, String service) {
        List<String> all = new ArrayList<>();
        if (current != null) for (String s : current.trim().split(":")) {
            String one = s.trim();
            if (!one.isEmpty() && !one.equals("null") && !all.contains(one)) all.add(one);
        }
        String shortForm = shortName(service);
        for (String s : all) if (s.equals(service) || s.equals(shortForm)) return join(all);
        all.add(service);
        return join(all);
    }

    /** "pkg/pkg.Service" written the short way some TVs use: "pkg/.Service". Others come back unchanged. */
    static String shortName(String service) {
        int slash = service.indexOf('/');
        if (slash < 0) return service;
        String pkg = service.substring(0, slash), cls = service.substring(slash + 1);
        return cls.startsWith(pkg + ".") ? pkg + "/" + cls.substring(pkg.length()) : service;
    }

    private static String join(List<String> parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) b.append(b.length() == 0 ? "" : ":").append(p);
        return b.toString();
    }

    /**
     * The setup itself, over any way of running commands. Each step is tried even if the one
     * before it failed: an older TV doesn't know the first command and doesn't need it.
     *
     * @return null when the Home button service ended up switched on, else what stood in the way
     */
    static String apply(Shell shell, String pkg, String service, String homeActivity, Progress progress) {
        step(progress, "allow");
        quiet(shell, "appops set " + pkg + " ACCESS_RESTRICTED_SETTINGS allow");
        quiet(shell, "pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS");
        step(progress, "service");
        String list;
        try {
            list = withService(shell.run("settings get secure enabled_accessibility_services"), service);
            shell.run("settings put secure enabled_accessibility_services " + list);
            shell.run("settings put secure accessibility_enabled 1");
        } catch (Exception e) {
            return "The TV didn't take the command that switches Phone TV home on (" + said(e) + ").";
        }
        step(progress, "home");
        quiet(shell, "cmd package set-home-activity " + homeActivity);
        try {
            String now = shell.run("settings get secure enabled_accessibility_services");
            if (now != null && (now.contains(service) || now.contains(shortName(service)))) return null;
            return "The commands ran, but the TV didn't keep Phone TV home switched on. Some TVs restrict debugging.";
        } catch (Exception e) {
            return null; // the write went through; only the look back failed
        }
    }

    private static void step(Progress p, String s) { if (p != null) p.at(s); }

    private static void quiet(Shell shell, String command) {
        try { shell.run(command); } catch (Exception notHere) { /* not every TV knows every command */ }
    }

    private static String said(Exception e) { return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(); }
}
