package com.zgenmedia.tvhome;

import android.graphics.Bitmap;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.util.EnumMap;
import java.util.Map;

/**
 * A QR code for a link, drawn on the device. A TV has nowhere to send a share to, but the
 * phone in the viewer's hand does: its camera reads this and has the link, to post or
 * message from there. Nothing leaves the device to make it.
 */
final class QrCode {
    private QrCode() {}

    /**
     * @param sizePx the side of the square, quiet border included
     * @return black on white, or null if the text is too long to encode
     */
    static Bitmap of(String text, int sizePx) {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M); // read across a room, off a TV
        hints.put(EncodeHintType.MARGIN, 2);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        BitMatrix cells;
        try { cells = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints); }
        catch (WriterException | RuntimeException tooLong) { return null; }
        int w = cells.getWidth(), h = cells.getHeight();
        int[] pixels = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) pixels[y * w + x] = cells.get(x, y) ? 0xFF000000 : 0xFFFFFFFF;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
        out.setPixels(pixels, 0, w, 0, 0, w, h);
        return out;
    }
}
