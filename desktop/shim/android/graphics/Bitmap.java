package android.graphics;

import java.io.OutputStream;

/** Named so shared code that saves a scene's picture builds; the computer app doesn't take scene pictures yet. */
public final class Bitmap {
    public enum CompressFormat { JPEG, PNG, WEBP }
    private Bitmap() { }
    public int getWidth() { return 0; }
    public int getHeight() { return 0; }
    public void recycle() { }
    public boolean compress(CompressFormat format, int quality, OutputStream out) { return false; }
    public static Bitmap createScaledBitmap(Bitmap src, int w, int h, boolean filter) { return src; }
}
