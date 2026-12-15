package com.zgenmedia.tvhome;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ForwardingRenderer;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.text.TextOutput;
import androidx.media3.exoplayer.video.VideoRendererEventListener;
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegLibrary;
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegVideoRenderer;
import java.util.ArrayList;

/**
 * What the player decodes with.
 *
 * The device's own decoders always go first: they are the ones that play 4K without warming
 * the room. Behind them sits a software decoder for pictures the device has no chip for
 * (HEVC and AV1 on older sticks, MPEG-2 and VC-1 from disc rips, 10-bit H.264 from anime
 * releases), and it is only reached when nothing in front of it will take the format.
 *
 * When the viewer has asked for subtitles to be moved, they pass through a thin wrapper that
 * does it. Until then nothing stands between the player and its subtitles.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class PlayerDecoders extends DefaultRenderersFactory {

    /** How far subtitles are moved, in milliseconds. Above zero they appear later. */
    private volatile long subtitleShiftMs;
    /** Whether subtitles can be moved in this player. When they can't, they are exactly the player's own. */
    final boolean movable;

    /** @param movableSubtitles false leaves the subtitle path untouched; a later shift then needs a new player */
    PlayerDecoders(Context context, boolean movableSubtitles) {
        super(context);
        movable = movableSubtitles;
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON);
        setEnableDecoderFallback(true);
    }

    void shiftSubtitles(long ms) { subtitleShiftMs = ms; }

    /**
     * Sound decoded here and sent as plain PCM, never passed through as Dolby or DTS. Set after
     * the TV or receiver refused passed-through sound, which it can do even after saying it
     * takes it; the film then plays with its sound instead of failing.
     */
    boolean plainSound;

    /**
     * How late the sound reaches the viewer's ears, in microseconds (Bluetooth headphones and
     * some sound bars run behind). The picture follows the sound's clock, so reporting that
     * clock this much earlier holds the picture back by the same amount and lip sync returns.
     */
    volatile long soundDelayUs;

    @Override
    protected androidx.media3.exoplayer.audio.AudioSink buildAudioSink(Context context, boolean floatOutput, boolean playbackParams) {
        androidx.media3.exoplayer.audio.AudioSink sink = !plainSound ? super.buildAudioSink(context, floatOutput, playbackParams)
                : new androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                .setAudioCapabilities(androidx.media3.exoplayer.audio.AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                .setEnableFloatOutput(floatOutput)
                .setEnableAudioTrackPlaybackParams(playbackParams)
                .build();
        if (sink == null) return null;
        return new androidx.media3.exoplayer.audio.ForwardingAudioSink(sink) {
            @Override public long getCurrentPositionUs(boolean sourceEnded) {
                long p = super.getCurrentPositionUs(sourceEnded);
                long d = soundDelayUs;
                return p == CURRENT_POSITION_NOT_SET || d == 0 ? p : Math.max(0, p - d);
            }
        };
    }

    /** Whether the software picture decoder came with this build and loads on this device. */
    static boolean softwarePicture() {
        try { return FfmpegLibrary.isAvailable(); } catch (Throwable missing) { return false; }
    }

    @Override
    protected void buildVideoRenderers(Context context, int extensionRendererMode, MediaCodecSelector selector, boolean fallback,
                                       Handler handler, VideoRendererEventListener listener, long joiningMs, ArrayList<Renderer> out) {
        super.buildVideoRenderers(context, extensionRendererMode, selector, fallback, handler, listener, joiningMs, out);
        if (!softwarePicture()) return;
        try {
            // Last in the list: it is asked only after every decoder the device has said no.
            out.add(new FfmpegVideoRenderer(joiningMs, handler, listener, MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY));
        } catch (Throwable unusable) {
            // The player is no worse off than it was without it.
        }
    }

    @Override
    protected void buildTextRenderers(Context context, TextOutput output, Looper looper, int extensionRendererMode, ArrayList<Renderer> out) {
        int from = out.size();
        super.buildTextRenderers(context, output, looper, extensionRendererMode, out);
        if (!movable) return;
        for (int i = from; i < out.size(); i++) out.set(i, new Shifted(out.get(i)));
    }

    /** Tells the subtitle renderer the film is a little earlier or later than it is. */
    private final class Shifted extends ForwardingRenderer {
        Shifted(Renderer renderer) { super(renderer); }

        @Override
        public void render(long positionUs, long elapsedRealtimeUs) throws ExoPlaybackException {
            super.render(Math.max(0, positionUs - subtitleShiftMs * 1000), elapsedRealtimeUs);
        }
    }
}
