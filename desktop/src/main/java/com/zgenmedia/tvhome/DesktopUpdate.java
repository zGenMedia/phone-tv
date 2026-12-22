package com.zgenmedia.tvhome;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Updates the computer app from inside itself: fetches the new version's package, checks it
 * arrived whole, closes Phone TV, puts the new version in its place and opens it again. The
 * viewer never has to find a download page or run an installer by hand.
 *
 * How the new version goes in depends on how this one got there:
 *   Windows, installed    the .msi, run quietly; it upgrades the installed copy
 *   Windows, portable     the .zip, unpacked over the folder Phone TV runs from
 *   Mac                   the app inside the .dmg, copied over this one
 * Each is done by a small script that waits for Phone TV to close first, since a program
 * can't replace its own files while it is running.
 */
final class DesktopUpdate {
    interface Progress { void at(long got, long total); }

    static final int WINDOWS_INSTALLED = 0, WINDOWS_PORTABLE = 1, MAC = 2, NONE = 3;

    private static final String FILES = "https://github.com/zGenMedia/phone-tv/releases/download/desktop-v";

    private DesktopUpdate() { }

    /** The packaged program this is running as, or null when run some other way (from source, say). */
    static File launcher() {
        String path = System.getProperty("jpackage.app-path");
        if (path == null || path.isEmpty()) return null;
        File f = new File(path);
        return f.exists() ? f : null;
    }

    /** Which of the ways above fits this computer and this copy of Phone TV. */
    static int kind() {
        return kind(System.getProperty("os.name", ""), launcher(), System.getenv("LOCALAPPDATA"));
    }

    static int kind(String osName, File launcher, String localAppData) {
        String os = osName.toLowerCase(Locale.ROOT);
        if (launcher == null) return NONE;
        if (os.contains("mac")) return MAC;
        if (!os.contains("win")) return NONE;
        // The installer puts Phone TV under the user's own programs folder; anywhere else is the unpacked zip.
        String at = launcher.getAbsolutePath().toLowerCase(Locale.ROOT);
        boolean installed = localAppData != null && !localAppData.isEmpty() && at.startsWith(localAppData.toLowerCase(Locale.ROOT));
        return installed ? WINDOWS_INSTALLED : WINDOWS_PORTABLE;
    }

    /** The package's file name for this computer, as the release names it. */
    static String fileName(String version, int kind, String arch) {
        String a = arch == null ? "" : arch.toLowerCase(Locale.ROOT);
        switch (kind) {
            case WINDOWS_INSTALLED: return "PhoneTV-" + version + "-windows.msi";
            case WINDOWS_PORTABLE: return "PhoneTV-" + version + "-windows-portable.zip";
            case MAC: return "PhoneTV-" + version + (a.contains("aarch64") || a.contains("arm") ? "-mac-arm64.dmg" : "-mac-intel.dmg");
            default: return null;
        }
    }

    static String address(String version, String fileName) { return FILES + version + "/" + fileName; }

    /**
     * Fetches the package into the temp folder.
     *
     * @param sha256 what the file's checksum should be, or empty when the site didn't say
     * @throws IOException when it couldn't be fetched, came short, or doesn't match its checksum
     */
    static File fetch(String address, String fileName, String sha256, long size, Progress progress) throws IOException {
        File dir = new File(System.getProperty("java.io.tmpdir"), "PhoneTV-update");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File into = new File(dir, fileName);
        HttpURLConnection c = open(address, 0);
        long total = c.getContentLengthLong() > 0 ? c.getContentLengthLong() : size;
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
        long got = 0, told = 0;
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(into)) {
            byte[] buf = new byte[1 << 16];
            for (int n = in.read(buf); n >= 0; n = in.read(buf)) {
                out.write(buf, 0, n);
                digest.update(buf, 0, n);
                got += n;
                if (progress != null && got - told > (1 << 20)) { told = got; progress.at(got, total); }
            }
        } finally {
            c.disconnect();
        }
        if (progress != null) progress.at(got, Math.max(got, total));
        if (size > 0 && got != size) throw new IOException("The download stopped short.");
        if (sha256 != null && !sha256.isEmpty() && !hex(digest.digest()).equalsIgnoreCase(sha256.trim())) {
            //noinspection ResultOfMethodCallIgnored
            into.delete();
            throw new IOException("The download didn't arrive whole.");
        }
        return into;
    }

    /** Follows the file to where it is really kept; the release's address only points there. */
    private static HttpURLConnection open(String address, int hops) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(20_000);
        c.setReadTimeout(60_000);
        c.setRequestProperty("User-Agent", "PhoneTV-desktop");
        int code = c.getResponseCode();
        if (code >= 300 && code < 400 && hops < 6) {
            String to = c.getHeaderField("Location");
            c.disconnect();
            if (to == null) throw new IOException("The download moved and didn't say where.");
            return open(new URL(new URL(address), to).toString(), hops + 1);
        }
        if (code != 200) { c.disconnect(); throw new IOException("The download answered " + code + "."); }
        return c;
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }

    /**
     * Starts the script that swaps the versions once Phone TV has closed. The caller closes
     * Phone TV straight after.
     */
    static void install(File pack, int kind) throws IOException {
        File launcher = launcher();
        if (launcher == null) throw new IOException("This copy of Phone TV wasn't installed, so it can't replace itself.");
        long pid = ProcessHandle.current().pid();
        File dir = pack.getParentFile();
        if (kind == MAC) {
            File app = macApp(launcher);
            if (app == null) throw new IOException("Couldn't tell where Phone TV is installed.");
            File script = new File(dir, "update.sh");
            Files.write(script.toPath(), macScript(pid, pack, app).getBytes(StandardCharsets.UTF_8));
            new ProcessBuilder("/bin/sh", "-c", "nohup /bin/sh " + sh(script.getAbsolutePath()) + " >/dev/null 2>&1 &").start();
            return;
        }
        File script = new File(dir, "update.cmd");
        String text = kind == WINDOWS_INSTALLED ? msiScript(pid, pack, launcher) : zipScript(pid, pack, launcher, new File(dir, "unpacked"));
        Files.write(script.toPath(), text.getBytes(StandardCharsets.UTF_8));
        // "start" gives the script a life of its own, so it is still there after Phone TV closes.
        new ProcessBuilder("cmd", "/c", "start", "Phone TV update", "/min", script.getAbsolutePath()).start();
    }

    /** ".../Phone TV.app/Contents/MacOS/Phone TV" to ".../Phone TV.app". */
    static File macApp(File launcher) {
        File app = launcher.getParentFile() == null ? null : launcher.getParentFile().getParentFile();
        app = app == null ? null : app.getParentFile();
        return app != null && app.getName().endsWith(".app") ? app : null;
    }

    private static String waitWindows(long pid) {
        return "@echo off\r\n"
                + "chcp 65001 >nul\r\n" // the paths below are written as UTF-8
                + ":wait\r\n"
                + "tasklist /FI \"PID eq " + pid + "\" 2>nul | find \"" + pid + "\" >nul\r\n"
                + "if not errorlevel 1 (\r\n  ping -n 2 127.0.0.1 >nul\r\n  goto wait\r\n)\r\n";
    }

    static String msiScript(long pid, File msi, File launcher) {
        return waitWindows(pid)
                + "start \"\" /wait msiexec /i \"" + msi.getAbsolutePath() + "\" /passive /norestart\r\n"
                + "start \"\" \"" + launcher.getAbsolutePath() + "\"\r\n"
                + "del \"" + msi.getAbsolutePath() + "\"\r\n";
    }

    static String zipScript(long pid, File zip, File launcher, File unpack) {
        String appDir = launcher.getParentFile().getAbsolutePath();
        return waitWindows(pid)
                + "rmdir /s /q \"" + unpack.getAbsolutePath() + "\" 2>nul\r\n"
                + "powershell -NoProfile -ExecutionPolicy Bypass -Command \"Expand-Archive -LiteralPath '" + ps(zip.getAbsolutePath())
                + "' -DestinationPath '" + ps(unpack.getAbsolutePath()) + "' -Force\"\r\n"
                // The zip holds one folder, "Phone TV"; what is in it goes over the folder this copy runs from, whatever that is called.
                + "if exist \"" + unpack.getAbsolutePath() + "\\Phone TV\\Phone TV.exe\" robocopy \"" + unpack.getAbsolutePath() + "\\Phone TV\" \"" + appDir + "\" /E /NFL /NDL /NJH /NJS /NP >nul\r\n"
                + "start \"\" \"" + launcher.getAbsolutePath() + "\"\r\n"
                + "rmdir /s /q \"" + unpack.getAbsolutePath() + "\" 2>nul\r\n"
                + "del \"" + zip.getAbsolutePath() + "\"\r\n";
    }

    static String macScript(long pid, File dmg, File app) {
        String a = sh(app.getAbsolutePath()), fresh = sh(app.getAbsolutePath() + ".new"), d = sh(dmg.getAbsolutePath());
        return "#!/bin/sh\n"
                + "while kill -0 " + pid + " 2>/dev/null; do sleep 1; done\n"
                + "M=$(mktemp -d)\n"
                // Anything that goes wrong ends with the package itself opened, which is the ordinary way to install it.
                + "hdiutil attach -nobrowse -readonly -mountpoint \"$M\" " + d + " >/dev/null || { open " + d + "; exit 1; }\n"
                + "rm -rf " + fresh + "\n"
                + "if ditto \"$M/Phone TV.app\" " + fresh + "; then\n"
                + "  rm -rf " + a + " && mv " + fresh + " " + a + "\n"
                + "  hdiutil detach \"$M\" >/dev/null\n"
                + "  rm -f " + d + "\n"
                + "  open " + a + "\n"
                + "else\n"
                + "  rm -rf " + fresh + "\n"
                + "  hdiutil detach \"$M\" >/dev/null\n"
                + "  open " + d + "\n"
                + "fi\n";
    }

    private static String sh(String path) { return "'" + path.replace("'", "'\\''") + "'"; }

    private static String ps(String path) { return path.replace("'", "''"); }
}
