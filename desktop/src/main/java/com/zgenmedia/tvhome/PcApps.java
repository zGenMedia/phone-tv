package com.zgenmedia.tvhome;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The programs on this computer: found (the Start menu on Windows, the Applications folders on a
 * Mac, Steam and Epic games on both), started, and watched until they close. No screens here.
 */
final class PcApps {
    static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win"), MAC = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");

    /** One thing that can be started. */
    static final class App {
        /** What it is known by from one look to the next. */
        String id = "", name = "";
        /** "app", "game" or "web". */
        String kind = "app";
        /** How it is started: a Start menu id, an .app folder, a program's file, or an address. */
        String start = "";
        /** The program itself, or the folder it lives in: how Phone TV tells that it is still running. */
        String home = "";
        /** A square sign for it, or a wide picture (games). */
        String icon = "", art = "";

        JSONObject json() throws JSONException {
            return new JSONObject().put("id", id).put("name", name).put("kind", kind).put("start", start).put("home", home).put("icon", icon).put("art", art);
        }
        static App of(JSONObject o) {
            App a = new App();
            a.id = o.optString("id"); a.name = o.optString("name"); a.kind = o.optString("kind", "app"); a.start = o.optString("start");
            a.home = o.optString("home"); a.icon = o.optString("icon"); a.art = o.optString("art");
            return a;
        }
    }

    private final File dir, kept;
    private final android.content.SharedPreferences sp;
    private volatile List<App> found = new ArrayList<>();

    PcApps(android.content.Context c) {
        dir = new File(c.getFilesDir(), "apps");
        dir.mkdirs();
        kept = new File(dir, "kept.json");
        sp = c.getSharedPreferences("apps", 0);
        try { found = read(new JSONArray(new String(Files.readAllBytes(kept.toPath()), StandardCharsets.UTF_8))); }
        catch (IOException | JSONException first) { /* looked for in a moment */ }
    }

    private static List<App> read(JSONArray a) {
        List<App> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null) out.add(App.of(a.optJSONObject(i)));
        return out;
    }

    /** Whether this computer has been looked through yet. */
    boolean looked() { return kept.exists(); }

    // ------------------------------------------------------------------ what the person chose

    private List<String> list(String k) {
        List<String> out = new ArrayList<>();
        try { JSONArray a = new JSONArray(sp.getString(k, "[]")); for (int i = 0; i < a.length(); i++) out.add(a.getString(i)); } catch (JSONException e) { /* none */ }
        return out;
    }
    private void keep(String k, List<String> v) { sp.edit().putString(k, new JSONArray(v).toString()).apply(); }

    /** Added by hand: a program's file, or a web address. */
    private List<App> own() { try { return read(new JSONArray(sp.getString("own", "[]"))); } catch (JSONException e) { return new ArrayList<>(); } }

    List<App> all() {
        List<App> out = new ArrayList<>(own());
        out.addAll(found);
        return out;
    }

    /** Everything that isn't hidden, by name. */
    List<App> shown(String kind) {
        Set<String> gone = new HashSet<>(list("hidden"));
        List<App> out = new ArrayList<>();
        for (App a : all()) if (!gone.contains(a.id) && (kind == null || a.kind.equals(kind))) out.add(a);
        out.sort((x, y) -> x.name.compareToIgnoreCase(y.name));
        return out;
    }

    /** The ones on the home screen, in the person's order. */
    List<App> picked() {
        List<App> out = new ArrayList<>();
        List<App> all = all();
        for (String id : list("home")) for (App a : all) if (a.id.equals(id)) { out.add(a); break; }
        return out;
    }
    boolean isPicked(App a) { return list("home").contains(a.id); }
    void pick(App a, boolean on) { List<String> l = list("home"); l.remove(a.id); if (on) l.add(a.id); keep("home", l); }

    void move(App a, int by) {
        List<String> l = list("home");
        // Ones no longer on this computer are passed over, so a press always moves something.
        List<String> here = new ArrayList<>();
        for (App p : picked()) here.add(p.id);
        int at = here.indexOf(a.id), to = at + by;
        if (at < 0 || to < 0 || to >= here.size()) return;
        Collections.swap(l, l.indexOf(a.id), l.indexOf(here.get(to)));
        keep("home", l);
    }

    int hidden() { return list("hidden").size(); }
    void hide(App a) { List<String> l = list("hidden"); if (!l.contains(a.id)) l.add(a.id); keep("hidden", l); pick(a, false); }
    void showAll() { keep("hidden", new ArrayList<>()); }

    boolean isOwn(App a) { for (App o : own()) if (o.id.equals(a.id)) return true; return false; }

    App addOwn(String name, String start, boolean web) {
        App a = new App();
        a.id = "own:" + start;
        a.name = name;
        a.kind = web ? "web" : "app";
        a.start = start;
        a.home = web ? "" : start;
        List<App> mine = own();
        mine.removeIf(o -> o.id.equals(a.id));
        mine.add(a);
        keepOwn(mine);
        pick(a, true);
        return a;
    }
    void removeOwn(App a) { List<App> mine = own(); mine.removeIf(o -> o.id.equals(a.id)); keepOwn(mine); pick(a, false); }
    private void keepOwn(List<App> mine) {
        JSONArray a = new JSONArray();
        try { for (App o : mine) a.put(o.json()); } catch (JSONException e) { return; }
        sp.edit().putString("own", a.toString()).apply();
    }

    // ------------------------------------------------------------------ finding them (off the screen's thread)

    /** Looks through the computer again. Takes some seconds the first time, for the pictures. */
    synchronized void look() throws IOException {
        List<App> out = new ArrayList<>();
        String pretend = System.getProperty("phonetv.apps"); // for trying the screens on a computer with nothing on it
        if (pretend != null) {
            try { out = read(new JSONArray(new String(Files.readAllBytes(new File(pretend).toPath()), StandardCharsets.UTF_8))); } catch (JSONException e) { throw new IOException(e); }
        } else {
            out.addAll(games());
            if (WINDOWS) startMenu(out); else if (MAC) applications(out);
        }
        found = out;
        JSONArray a = new JSONArray();
        try { for (App p : out) a.put(p.json()); } catch (JSONException e) { throw new IOException(e); }
        Files.write(kept.toPath(), a.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void startMenu(List<App> out) throws IOException {
        File script = new File(dir, "apps.ps1"), answer = new File(dir, "found.json");
        try (InputStream in = PcApps.class.getResourceAsStream("/desktop/apps.ps1")) { Files.write(script.toPath(), in.readAllBytes()); }
        answer.delete();
        run(120, "powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", script.getPath(), "-out", dir.getPath());
        Set<String> names = new HashSet<>();
        for (App g : out) names.add(g.name.toLowerCase(Locale.ROOT));
        try {
            JSONArray a = new JSONArray(new String(Files.readAllBytes(answer.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                App p = new App();
                p.name = o.optString("name").trim();
                p.id = p.start = o.optString("id");
                p.icon = o.optString("icon");
                p.home = o.optString("target");
                int bang = p.start.indexOf('!'), last = p.start.lastIndexOf('_', bang < 0 ? 0 : bang);
                // A Store app lives in a folder named after it, its version and its maker's mark.
                if (p.home.isEmpty() && last > 0) p.home = "store:" + p.start.substring(0, last).toLowerCase(Locale.ROOT) + "|" + p.start.substring(last + 1, bang).toLowerCase(Locale.ROOT);
                if (p.name.isEmpty() || names.contains(p.name.toLowerCase(Locale.ROOT)) || p.name.equals("Phone TV")) continue; // a game's shortcut is the game again
                out.add(p);
            }
        } catch (JSONException e) { throw new IOException(e); }
    }

    private void applications(List<App> out) {
        List<File> places = new ArrayList<>(Arrays.asList(new File("/Applications"), new File(System.getProperty("user.home"), "Applications"), new File("/System/Applications")));
        Set<String> names = new HashSet<>();
        for (App g : out) names.add(g.name.toLowerCase(Locale.ROOT));
        for (int i = 0; i < places.size(); i++) {
            File[] in = places.get(i).listFiles();
            if (in == null) continue;
            Arrays.sort(in);
            for (File f : in) {
                if (!f.getName().endsWith(".app")) { if (f.isDirectory() && i < 3 && !f.getName().startsWith(".")) places.add(f); continue; } // one folder down: Utilities, a maker's own folder
                App p = new App();
                p.name = f.getName().substring(0, f.getName().length() - 4);
                if (p.name.equals("Phone TV") || !names.add(p.name.toLowerCase(Locale.ROOT))) continue;
                p.id = p.start = p.home = f.getPath();
                p.icon = macIcon(f);
                out.add(p);
            }
        }
    }

    private String macIcon(File app) {
        File png = new File(dir, Integer.toHexString(app.getPath().hashCode()) + ".png");
        if (png.length() > 0) return png.getPath();
        try {
            File res = new File(app, "Contents/Resources");
            String name = run(10, "/usr/bin/plutil", "-extract", "CFBundleIconFile", "raw", "-o", "-", new File(app, "Contents/Info.plist").getPath()).trim();
            File icns = new File(res, name.endsWith(".icns") ? name : name + ".icns");
            if (!icns.isFile()) {
                File[] any = res.listFiles((d, n) -> n.endsWith(".icns"));
                if (any == null || any.length == 0) return "";
                icns = any[0];
            }
            run(15, "/usr/bin/sips", "-s", "format", "png", "-Z", "256", icns.getPath(), "--out", png.getPath());
        } catch (IOException e) { return ""; }
        return png.length() > 0 ? png.getPath() : "";
    }

    private static final Pattern PAIR = Pattern.compile("\"([^\"]+)\"\\s+\"([^\"]*)\"");

    private static List<App> games() {
        List<App> out = new ArrayList<>();
        String home = System.getProperty("user.home");
        Set<File> steam = new HashSet<>();
        for (String at : WINDOWS ? new String[]{"C:\\Program Files (x86)\\Steam", "C:\\Program Files\\Steam", steamAt()} : new String[]{home + "/Library/Application Support/Steam", home + "/.steam/steam"}) {
            if (at.isEmpty()) continue;
            steam.add(new File(at));
            // Games can be kept on other drives; Steam lists the places.
            try {
                Matcher m = PAIR.matcher(new String(Files.readAllBytes(new File(at, "steamapps/libraryfolders.vdf").toPath()), StandardCharsets.UTF_8));
                while (m.find()) if (m.group(1).equals("path")) steam.add(new File(m.group(2).replace("\\\\", "\\")));
            } catch (IOException none) { /* no Steam here */ }
        }
        Set<String> seen = new HashSet<>();
        for (File lib : steam) {
            File[] cards = new File(lib, "steamapps").listFiles((d, n) -> n.startsWith("appmanifest_") && n.endsWith(".acf"));
            if (cards != null) for (File f : cards) try { steamGame(lib, new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8), out, seen); } catch (IOException skip) { /* one fewer */ }
        }
        File[] epic = new File(WINDOWS ? "C:\\ProgramData\\Epic\\EpicGamesLauncher\\Data\\Manifests" : home + "/Library/Application Support/Epic/EpicGamesLauncher/Data/Manifests").listFiles((d, n) -> n.endsWith(".item"));
        if (epic != null) for (File f : epic) try {
            JSONObject o = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            if (o.optString("DisplayName").isEmpty() || o.optString("LaunchExecutable").isEmpty()) continue; // a part of a game, not one to start
            App a = new App();
            a.kind = "game";
            a.name = o.optString("DisplayName");
            a.start = "com.epicgames.launcher://apps/" + o.optString("AppName") + "?action=launch&silent=true";
            a.id = "epic:" + o.optString("AppName");
            a.home = o.optString("InstallLocation");
            if (seen.add(a.id)) out.add(a);
        } catch (IOException | JSONException skip) { /* one fewer */ }
        return out;
    }

    static void steamGame(File lib, String card, List<App> out, Set<String> seen) {
        Map<String, String> v = new TreeMap<>();
        Matcher m = PAIR.matcher(card);
        while (m.find()) v.putIfAbsent(m.group(1).toLowerCase(Locale.ROOT), m.group(2));
        String id = v.getOrDefault("appid", ""), name = v.getOrDefault("name", "");
        if (id.isEmpty() || name.isEmpty() || id.equals("228980") || name.startsWith("Proton ") || name.startsWith("Steam Linux Runtime") || !seen.add("steam:" + id)) return; // Steam's own parts
        App a = new App();
        a.kind = "game";
        a.id = "steam:" + id;
        a.name = name;
        a.start = "steam://rungameid/" + id;
        a.home = new File(lib, "steamapps/common/" + v.getOrDefault("installdir", "?")).getPath();
        a.art = "https://cdn.cloudflare.steamstatic.com/steam/apps/" + id + "/header.jpg";
        out.add(a);
    }

    private static String steamAt() {
        try {
            Matcher m = Pattern.compile("SteamPath\\s+REG_SZ\\s+(.+)").matcher(run(8, "reg", "query", "HKCU\\Software\\Valve\\Steam", "/v", "SteamPath"));
            return m.find() ? m.group(1).trim().replace('/', '\\') : "";
        } catch (IOException e) { return ""; }
    }

    static String run(int seconds, String... what) throws IOException {
        File said = File.createTempFile("phonetv", ".txt");
        try {
            Process p = new ProcessBuilder(what).redirectErrorStream(true).redirectOutput(said).start();
            p.getOutputStream().close();
            if (!p.waitFor(seconds, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly();
            return new String(Files.readAllBytes(said.toPath()), StandardCharsets.UTF_8);
        } catch (InterruptedException e) { throw new IOException(e); }
        finally { said.delete(); }
    }

    // ------------------------------------------------------------------ starting one, and knowing when it closes

    /**
     * Starts it and waits, off the screen's thread, until it has been closed again.
     *
     * @return true once it has been and gone; false when Phone TV can't tell (it stays out of the way then)
     */
    boolean open(App a) throws IOException {
        Set<Long> before = WINDOWS ? PcWindows.open() : new HashSet<>();
        boolean waits = false;
        Process door = null;
        if (a.kind.equals("web")) {
            List<String> how = browser(a.start);
            if (how == null) { if (WINDOWS) new ProcessBuilder("explorer.exe", a.start).start(); else if (MAC) new ProcessBuilder("/usr/bin/open", a.start).start(); else return false; }
            else { door = new ProcessBuilder(how).start(); waits = !WINDOWS; }
        } else if (a.start.contains("://")) new ProcessBuilder(WINDOWS ? "explorer.exe" : MAC ? "/usr/bin/open" : "xdg-open", a.start).start();
        else if (WINDOWS && a.id.startsWith("own:")) new ProcessBuilder("cmd.exe", "/c", "start", "", "/d", String.valueOf(new File(a.start).getParent()), a.start).start();
        else if (WINDOWS) new ProcessBuilder("explorer.exe", "shell:AppsFolder\\" + a.start).start();
        else if (MAC) { door = new ProcessBuilder("/usr/bin/open", "-W", "-a", a.start).start(); waits = true; } // stays until the app has quit
        else { door = new ProcessBuilder(a.start).start(); waits = true; }
        if (waits) {
            try { door.waitFor(); return true; } catch (InterruptedException e) { return false; }
        }
        return follow(a, before);
    }

    /** Watches the program itself and any window it opened. Games started by Steam or Epic come up late, so they get longer. */
    private static boolean follow(App a, Set<Long> before) {
        boolean game = a.kind.equals("game"), seen = false;
        long started = System.currentTimeMillis(), patience = game ? 180_000 : 45_000;
        int away = 0;
        while (true) {
            try { Thread.sleep(700); } catch (InterruptedException e) { return false; }
            boolean here = running(a.home);
            // A game's launcher puts up windows of its own, before and after. Only the game counts.
            if (!here && WINDOWS && !game) { Set<Long> now = PcWindows.open(); now.removeAll(before); here = !now.isEmpty(); }
            if (here) { seen = true; away = 0; continue; }
            if (!seen) { if (System.currentTimeMillis() - started > patience) return false; continue; }
            if (++away >= 3) return true; // gone for two seconds: not just one window making way for the next
        }
    }

    static boolean running(String home) {
        if (home == null || home.isEmpty()) return false;
        String want = home.toLowerCase(Locale.ROOT);
        boolean store = want.startsWith("store:"), folder = new File(home).isDirectory();
        String name = store ? "\\windowsapps\\" + want.substring(6, want.indexOf('|')) + "_" : want + (folder && !want.endsWith(File.separator) ? File.separator : ""), maker = store ? "_" + want.substring(want.indexOf('|') + 1) + "\\" : "";
        return ProcessHandle.allProcesses().anyMatch(p -> {
            String at = p.info().command().orElse("").toLowerCase(Locale.ROOT);
            return store ? at.contains(name) && at.contains(maker) : folder ? at.startsWith(name) : at.equals(name);
        });
    }

    /** A browser that can open one page with no bars around it, or null for the computer's own choice. */
    private static List<String> browser(String address) {
        String[] at = WINDOWS ? new String[]{System.getenv("ProgramFiles") + "\\Google\\Chrome\\Application\\chrome.exe", System.getenv("ProgramFiles(x86)") + "\\Google\\Chrome\\Application\\chrome.exe",
                System.getenv("LOCALAPPDATA") + "\\Google\\Chrome\\Application\\chrome.exe", System.getenv("ProgramFiles(x86)") + "\\Microsoft\\Edge\\Application\\msedge.exe", System.getenv("ProgramFiles") + "\\Microsoft\\Edge\\Application\\msedge.exe"} : new String[0];
        for (String b : at) if (new File(b).isFile()) return Arrays.asList(b, "--app=" + address, "--start-fullscreen");
        return null;
    }

    // ------------------------------------------------------------------ with the computer

    private static File loginItem() { return new File(System.getProperty("user.home"), "Library/LaunchAgents/com.zgenmedia.phonetv.plist"); }
    private static String self() { return ProcessHandle.current().info().command().orElse(""); }
    /** Only an installed copy can be started with the computer; one run from its parts has no program to name. */
    static boolean installed() { return self().toLowerCase(Locale.ROOT).contains("phone tv"); }

    static boolean startsWithComputer() {
        if (MAC) return loginItem().exists();
        try { return WINDOWS && run(8, "reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run", "/v", "Phone TV").contains("REG_SZ"); } catch (IOException e) { return false; }
    }

    static void startWithComputer(boolean on) throws IOException {
        if (WINDOWS) {
            if (on) run(8, "reg", "add", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run", "/v", "Phone TV", "/t", "REG_SZ", "/d", "\"" + self() + "\"", "/f");
            else run(8, "reg", "delete", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run", "/v", "Phone TV", "/f");
        } else if (MAC) {
            if (!on) { loginItem().delete(); return; }
            loginItem().getParentFile().mkdirs();
            Files.write(loginItem().toPath(), ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n<plist version=\"1.0\"><dict>"
                    + "<key>Label</key><string>com.zgenmedia.phonetv</string><key>ProgramArguments</key><array><string>" + self().replace("&", "&amp;") + "</string></array><key>RunAtLoad</key><true/></dict></plist>\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    /** "sleep", "restart" or "off". */
    static void power(String what) throws IOException {
        if (WINDOWS) {
            if (what.equals("sleep")) new ProcessBuilder("rundll32.exe", "powrprof.dll,SetSuspendState", "0,1,0").start();
            else new ProcessBuilder("shutdown", what.equals("off") ? "/s" : "/r", "/t", "0").start();
        } else if (MAC) new ProcessBuilder("/usr/bin/osascript", "-e", "tell application \"System Events\" to " + (what.equals("sleep") ? "sleep" : what.equals("off") ? "shut down" : "restart")).start();
    }
}
