package com.zgenmedia.tvhome;

import javafx.application.Platform;
import javafx.scene.image.ImageView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import uk.co.caprica.vlcj.factory.MediaPlayerFactory;
import uk.co.caprica.vlcj.javafx.videosurface.ImageViewVideoSurface;
import uk.co.caprica.vlcj.player.base.MediaPlayer;
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter;
import uk.co.caprica.vlcj.player.base.TrackDescription;
import uk.co.caprica.vlcj.player.embedded.EmbeddedMediaPlayer;

/**
 * The picture and sound, through libVLC. The installer carries its own copy of VLC's engine
 * (in a "vlc" folder beside the app); a VLC installed on the computer is used when there isn't one.
 */
final class DesktopPlayer {
    interface Events {
        void playing();
        void time(long ms, long length);
        void ended();
        void failed();
    }

    private static MediaPlayerFactory factory;
    private static String why = "";
    private EmbeddedMediaPlayer player;

    /** The folder the installer put VLC's engine in, or null when this isn't an installed copy. */
    static File bundled() {
        String at = System.getProperty("phonetv.vlc");
        if (at != null && new File(at).isDirectory()) return new File(at);
        try {
            File jar = new File(DesktopPlayer.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            for (File dir = jar.getParentFile(); dir != null; dir = dir.getParentFile()) {
                File vlc = new File(dir, "vlc");
                if (new File(vlc, "plugins").isDirectory()) return vlc;
                if (dir.getName().endsWith(".app") || dir.getParentFile() == null) break;
            }
        } catch (Exception ignored) { }
        return null;
    }

    static synchronized boolean ready() {
        if (factory != null) return true;
        try {
            File vlc = bundled();
            if (vlc != null) {
                File lib = new File(vlc, "lib").isDirectory() ? new File(vlc, "lib") : vlc;
                boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
                // Windows names the two files libvlc and libvlccore; elsewhere they are vlc and vlccore.
                String core = win ? "libvlccore" : "vlccore", front = win ? "libvlc" : "vlc";
                com.sun.jna.NativeLibrary.addSearchPath(core, lib.getPath());
                com.sun.jna.NativeLibrary.addSearchPath(front, lib.getPath());
                // Away from Windows the engine has to be told where its parts are.
                if (!win) uk.co.caprica.vlcj.binding.lib.LibC.INSTANCE.setenv("VLC_PLUGIN_PATH", new File(vlc, "plugins").getPath(), 1);
                // The core first: the front library needs it, and on its own wouldn't know where to look.
                com.sun.jna.NativeLibrary.getInstance(core);
            }
            factory = new MediaPlayerFactory("--no-video-title-show", "--quiet", "--network-caching=3000", "--file-caching=1500");
            return true;
        } catch (Throwable t) {
            why = String.valueOf(t.getMessage());
            return false;
        }
    }

    static String whyNot() { return why; }

    /** Plays a second of generated sound with no speaker or screen attached: proof the engine and its parts load. */
    static String selfTest() {
        if (!ready()) return "vlc missing: " + why;
        try {
            File wav = File.createTempFile("phonetv-test", ".wav");
            int rate = 8000, n = rate * 2;
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream d = new java.io.DataOutputStream(b);
            d.writeBytes("RIFF"); d.writeInt(Integer.reverseBytes(36 + n)); d.writeBytes("WAVEfmt "); d.writeInt(Integer.reverseBytes(16));
            d.writeShort(Short.reverseBytes((short) 1)); d.writeShort(Short.reverseBytes((short) 1)); d.writeInt(Integer.reverseBytes(rate));
            d.writeInt(Integer.reverseBytes(rate)); d.writeShort(Short.reverseBytes((short) 1)); d.writeShort(Short.reverseBytes((short) 8));
            d.writeBytes("data"); d.writeInt(Integer.reverseBytes(n));
            for (int i = 0; i < n; i++) d.writeByte(128 + (int) (40 * Math.sin(i * 0.2)));
            java.nio.file.Files.write(wav.toPath(), b.toByteArray());
            MediaPlayerFactory quiet = new MediaPlayerFactory("--aout=dummy", "--vout=dummy", "--quiet");
            MediaPlayer p = quiet.mediaPlayers().newMediaPlayer();
            final java.util.concurrent.CountDownLatch playing = new java.util.concurrent.CountDownLatch(1);
            p.events().addMediaPlayerEventListener(new MediaPlayerEventAdapter() {
                @Override public void playing(MediaPlayer mp) { playing.countDown(); }
            });
            p.media().play(wav.getPath());
            boolean ok = playing.await(15, java.util.concurrent.TimeUnit.SECONDS);
            p.controls().stop();
            p.release();
            quiet.release();
            return ok ? "played ok (libVLC " + factory.application().version() + ")" : "vlc loaded but nothing played";
        } catch (Throwable t) {
            return "vlc test failed: " + t;
        }
    }

    void open(ImageView into, String url, Map<String, String> headers, long startMs, Events events, String... more) {
        close();
        player = factory.mediaPlayers().newEmbeddedMediaPlayer();
        player.videoSurface().set(new ImageViewVideoSurface(into));
        player.events().addMediaPlayerEventListener(new MediaPlayerEventAdapter() {
            @Override public void playing(MediaPlayer p) { Platform.runLater(events::playing); }
            @Override public void timeChanged(MediaPlayer p, long t) { long len = p.status().length(); Platform.runLater(() -> events.time(t, len)); }
            @Override public void finished(MediaPlayer p) { Platform.runLater(events::ended); }
            @Override public void error(MediaPlayer p) { Platform.runLater(events::failed); }
        });
        List<String> options = new ArrayList<>(java.util.Arrays.asList(more));
        if (headers != null) for (Map.Entry<String, String> h : headers.entrySet()) {
            if ("user-agent".equalsIgnoreCase(h.getKey())) options.add(":http-user-agent=" + h.getValue());
            if ("referer".equalsIgnoreCase(h.getKey())) options.add(":http-referrer=" + h.getValue());
        }
        player.audio().setEqualizer(equalizer());
        if (startMs > 0) options.add(":start-time=" + (startMs / 1000));
        player.media().play(url, options.toArray(new String[0]));
    }

    /** What the bass, voices and treble settings come to on VLC's ten bands; null leaves the sound alone. */
    Prefs tones;
    private uk.co.caprica.vlcj.player.base.Equalizer equalizer() {
        if (tones == null || !tones.toned()) return null;
        uk.co.caprica.vlcj.player.base.Equalizer e = factory.equalizer().newEqualizer();
        List<Float> at = factory.equalizer().bands();
        for (int i = 0; i < at.size() && i < e.bandCount(); i++) e.setAmp(i, tones.toneAt(at.get(i)));
        return e;
    }
    void retune() { if (player != null) player.audio().setEqualizer(equalizer()); }

    boolean isOpen() { return player != null; }
    void toggle() { if (player != null) player.controls().pause(); }
    boolean isPlaying() { return player != null && player.status().isPlaying(); }
    void seekBy(long ms) { if (player != null) player.controls().skipTime(ms); }
    void seekTo(long ms) { if (player != null) player.controls().setTime(ms); }
    void mute() { if (player != null) player.audio().mute(); }
    int volume() { return player == null ? 100 : player.audio().volume(); }
    void volume(int v) { if (player != null) player.audio().setVolume(Math.max(0, Math.min(150, v))); }

    List<TrackDescription> audios() { return player == null ? new ArrayList<>() : player.audio().trackDescriptions(); }
    List<TrackDescription> subtitles() { return player == null ? new ArrayList<>() : player.subpictures().trackDescriptions(); }
    int audio() { return player == null ? -1 : player.audio().track(); }
    int subtitle() { return player == null ? -1 : player.subpictures().track(); }
    void audio(int id) { if (player != null) player.audio().setTrack(id); }
    void subtitle(int id) { if (player != null) player.subpictures().setTrack(id); }
    void addSubtitle(String url) { if (player != null) player.subpictures().setSubTitleUri(url); }

    void close() {
        final EmbeddedMediaPlayer old = player;
        player = null;
        if (old == null) return;
        // Let go of off the screen's thread: a stream that has stalled can hold this for seconds.
        Thread t = new Thread(() -> { try { old.controls().stop(); old.release(); } catch (Throwable ignored) { } }, "phonetv-player-close");
        t.setDaemon(true);
        t.start();
    }
}
