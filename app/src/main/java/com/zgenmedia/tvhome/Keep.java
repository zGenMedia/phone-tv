package com.zgenmedia.tvhome;

import android.content.Context;
import android.provider.Settings;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The viewer's setup kept safe through an uninstall: settings, add-ons, channels and
 * playlists, every profile's library, history and places, and sign-ins. It is one
 * encrypted file, and it is the only thing Android's own backup is allowed to carry
 * (see the backup rules), so a reinstall on the same device brings it all back by itself.
 *
 * The key is made from this device's id for Phone TV, which Android keeps the same through
 * a reinstall, so the file means nothing anywhere else. "Delete everything" in Settings
 * removes it too.
 */
final class Keep {
    private static final String NAME = "setup.enc";
    private static final int VERSION = 1;

    private Keep() { }

    static File file(Context c) {
        File dir = new File(c.getFilesDir(), "keep");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, NAME);
    }

    static boolean has(Context c) { return file(c).length() > 0; }

    static void forget(Context c) {
        //noinspection ResultOfMethodCallIgnored
        file(c).delete();
    }

    /** Writes the setup, encrypted. Safe to call from any thread; a half-written file never replaces a whole one. */
    static synchronized void save(Context c, String json) throws IOException {
        byte[] plain = json.getBytes(StandardCharsets.UTF_8);
        byte[] sealed;
        try { sealed = seal(key(c), plain); } catch (GeneralSecurityException e) { throw new IOException(e); }
        File target = file(c), part = new File(target.getParentFile(), NAME + ".part");
        try (FileOutputStream out = new FileOutputStream(part)) {
            out.write(sealed);
            out.getFD().sync();
        }
        if (!part.renameTo(target)) { //noinspection ResultOfMethodCallIgnored
            part.delete(); throw new IOException("couldn't keep the setup");
        }
        try { new android.app.backup.BackupManager(c).dataChanged(); } catch (RuntimeException ignored) { /* the daily backup still runs */ }
    }

    /** The kept setup, or null when there is none or it was made on another device. */
    static String read(Context c) {
        File f = file(c);
        if (f.length() == 0) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            return new String(open(key(c), Http.readAll(in)), StandardCharsets.UTF_8);
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            return null;
        }
    }

    static byte[] seal(byte[] key, byte[] plain) throws GeneralSecurityException {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        byte[] body = c.doFinal(plain);
        byte[] out = new byte[2 + iv.length + body.length];
        out[0] = 'K';
        out[1] = (byte) VERSION;
        System.arraycopy(iv, 0, out, 2, iv.length);
        System.arraycopy(body, 0, out, 2 + iv.length, body.length);
        return out;
    }

    static byte[] open(byte[] key, byte[] sealed) throws GeneralSecurityException {
        if (sealed.length < 2 + 12 + 16 || sealed[0] != 'K' || sealed[1] != VERSION) throw new GeneralSecurityException("not a kept setup");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, sealed, 2, 12));
        return c.doFinal(sealed, 14, sealed.length - 14);
    }

    static byte[] key(Context c) throws GeneralSecurityException {
        String device = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID);
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        d.update(("phonetv-keep|" + c.getPackageName() + "|" + (device == null ? "" : device)).getBytes(StandardCharsets.UTF_8));
        return d.digest();
    }
}
