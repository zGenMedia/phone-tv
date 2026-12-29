package com.zgenmedia.tvhome;

import javafx.animation.FadeTransition;
import javafx.application.Platform;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.util.Duration;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Pictures for the computer app. Each one is kept on disk once fetched, so the second time a
 * row is seen its posters are there at once, with or without a connection. A picture not yet
 * kept is fetched by one of eight workers, newest request first (what is on screen now, not
 * what scrolled past), from every place that can have it (see PictureSource).
 */
final class DesktopImages {
    private final File dir;
    private final ExecutorService disk, network;
    private final Map<String, Image> memory = new LinkedHashMap<String, Image>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Image> e) { return size() > 400; }
    };
    /** Which picture each view is waiting for: a view reused for another title ignores the old answer. */
    private final Map<ImageView, String> wanted = new WeakHashMap<>();

    DesktopImages(File cacheDir) {
        dir = new File(cacheDir, "pictures");
        dir.mkdirs();
        disk = pool(2, "phonetv-img-disk");
        network = pool(8, "phonetv-img-net");
        disk.execute(this::makeRoom);
    }

    private static ExecutorService pool(int n, String name) {
        // A stack, not a queue: the picture asked for last is the one the viewer is looking at.
        ThreadPoolExecutor p = new ThreadPoolExecutor(n, n, 30, TimeUnit.SECONDS, new LinkedBlockingDeque<Runnable>() {
            @Override public boolean offer(Runnable r) { return offerFirst(r); }
        }, r -> { Thread t = new Thread(r, name); t.setDaemon(true); return t; });
        p.allowCoreThreadTimeOut(true);
        return p;
    }

    /** Shows the picture at {@code url} in {@code view}, decoded to about w by h. Call on the screen's thread. */
    void load(ImageView view, String url, double w, double h) { load(view, url, w, h, null); }

    /** As above. {@code missing} runs on the screen's thread when there is no such picture to be had. */
    void load(ImageView view, String url, double w, double h, Runnable missing) {
        if (url == null || url.isEmpty()) { if (missing != null) missing.run(); return; }
        final String key = Integer.toHexString(url.hashCode()) + "-" + (int) w;
        wanted.put(view, key);
        Image had = memory.get(key);
        if (had != null) { view.setImage(had); return; }
        final File file = new File(dir, key + ".img");
        disk.execute(() -> {
            byte[] data = null;
            try { if (file.length() > 200) { data = Files.readAllBytes(file.toPath()); file.setLastModified(System.currentTimeMillis()); } }
            catch (Exception ignored) { data = null; }
            if (data != null && show(view, key, data, w, h, false)) return;
            network.execute(() -> {
                // A JPEG or PNG copy first: those are drawn directly. Some newer titles only have a
                // WebP poster, which is taken when there is nothign else and decoded by hand.
                byte[] got = PictureSource.fetch(url, 7_000, true);
                if (got == null) got = PictureSource.fetch(url, 7_000);
                if (got == null || !show(view, key, got, w, h, true)) {
                    if (missing != null) Platform.runLater(() -> { if (key.equals(wanted.get(view))) missing.run(); });
                    return;
                }
                try {
                    File part = new File(file.getPath() + ".part");
                    Files.write(part.toPath(), got);
                    Files.move(part.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } catch (Exception ignored) { /* shown either way */ }
            });
        });
    }

    private boolean show(ImageView view, String key, byte[] data, double w, double h, boolean fade) {
        final Image img;
        try { img = PictureSource.isWebp(data) ? webp(data) : new Image(new ByteArrayInputStream(data), w, h, true, true); }
        catch (Exception e) { return false; }
        if (img == null || img.isError() || img.getWidth() < 2) return false;
        Platform.runLater(() -> {
            memory.put(key, img);
            if (!key.equals(wanted.get(view))) return;
            view.setImage(img);
            if (fade) {
                double to = view.getOpacity() <= 0 ? 1 : view.getOpacity();
                FadeTransition f = new FadeTransition(Duration.millis(180), view);
                f.setFromValue(0);
                f.setToValue(to);
                f.play();
            }
        });
        return true;
    }

    /** JavaFX has no WebP reader of its own; this one goes through ImageIO and copies the pixels across. */
    private static Image webp(byte[] data) throws java.io.IOException {
        java.awt.image.BufferedImage b = javax.imageio.ImageIO.read(new ByteArrayInputStream(data));
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight();
        int[] px = b.getRGB(0, 0, w, h, null, 0, w);
        javafx.scene.image.WritableImage out = new javafx.scene.image.WritableImage(w, h);
        out.getPixelWriter().setPixels(0, 0, w, h, javafx.scene.image.PixelFormat.getIntArgbInstance(), px, 0, w);
        return out;
    }

    /** Keeps the folder under 300 MB, letting go of what was looked at longest ago. */
    private void makeRoom() {
        File[] files = dir.listFiles();
        if (files == null) return;
        long total = 0;
        for (File f : files) total += f.length();
        if (total < 300L * 1024 * 1024) return;
        java.util.Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : files) { if (total < 200L * 1024 * 1024) break; total -= f.length(); f.delete(); }
    }
}
