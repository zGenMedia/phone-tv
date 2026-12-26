package com.zgenmedia.tvhome;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

/** Two soft notes, going up: something in the room has connected. Heard from the hallway, where the hub's button is. */
final class Chime {
    static final int RATE = 22_050;
    /** How many times it has rung, for tests. */
    static int rung;

    private Chime() {}

    static short[] notes() {
        double[] hz = {659.26, 987.77}; // E5, then B5
        int each = RATE / 6, tail = RATE / 2;
        short[] out = new short[each + tail + each];
        for (int n = 0; n < hz.length; n++) {
            int from = n * each;
            for (int i = 0; from + i < out.length && i < each + tail; i++) {
                double t = i / (double) RATE, fade = Math.min(1, t / 0.008) * Math.exp(-t * 6.5);
                double v = (Math.sin(2 * Math.PI * hz[n] * t) + 0.25 * Math.sin(4 * Math.PI * hz[n] * t)) * fade * 0.32;
                out[from + i] = (short) Math.max(-32767, Math.min(32767, out[from + i] + v * 32767));
            }
        }
        return out;
    }

    static void ring() {
        rung++;
        Thread t = new Thread(() -> {
            AudioTrack track = null;
            try {
                short[] pcm = notes();
                track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                        .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length * 2).build();
                track.write(pcm, 0, pcm.length);
                track.play();
                Thread.sleep(pcm.length * 1000L / RATE + 200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException silent) {
                // No sound to be had here: the screen says it as well.
            } finally {
                if (track != null) track.release();
            }
        }, "phonetv-chime");
        t.setDaemon(true);
        t.start();
    }
}
