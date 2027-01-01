package com.zgenmedia.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Two to four channels at once. One has the sound; OK on another gives it over.
 *
 * Each picture is a separate stream from the provider, so the number the playlist allows is said
 * when it is about to be passed. Pictures are asked for no bigger than their part of the screen.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class WallActivity extends Activity {
    private static final int MOST = 4;
    private static final String X_KEYS = "keys";

    private final List<Tile> tiles = new ArrayList<>();
    private Ui ui;
    private FrameLayout root;
    private TextView add;
    private int loud;

    private static final class Tile {
        Iptv.Channel channel;
        FrameLayout box;
        TextView name;
        ExoPlayer player;
    }

    static void open(Activity from, Iptv.Channel first) {
        Intent i = new Intent(from, WallActivity.class);
        if (first != null) i.putStringArrayListExtra(X_KEYS, new ArrayList<>(java.util.Collections.singletonList(first.key)));
        from.startActivity(i);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this, new Prefs(this).scale());
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setKeepScreenOn(true);
        setContentView(root);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        add = ui.label("+  " + getString(R.string.wall_add), 17, Ui.TEXT, Ui.BOLD);
        add.setGravity(Gravity.CENTER);
        add.setFocusable(true);
        add.setOnFocusChangeListener((v, has) -> v.setBackground(frame(has, 0xFF161922)));
        add.setBackground(frame(false, 0xFF161922));
        add.setOnClickListener(v -> pick(-1));
        root.addView(add);
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (r - l != or - ol || b - t != ob - ot) root.post(this::place); });
        List<String> keys = state != null ? state.getStringArrayList(X_KEYS) : getIntent().getStringArrayListExtra(X_KEYS);
        if (state != null) loud = state.getInt("loud");
        if (keys != null) for (String k : keys) { Iptv.Channel c = Iptv.of(this).channel(k); if (c != null) put(c, -1); }
        if (tiles.isEmpty()) pick(-1); else if (state == null) Said.say(this, R.string.wall_help);
        root.post(() -> { place(); add.requestFocus(); });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        ArrayList<String> keys = new ArrayList<>();
        for (Tile t : tiles) keys.add(t.channel.key);
        out.putStringArrayList(X_KEYS, keys);
        out.putInt("loud", loud);
        super.onSaveInstanceState(out);
    }

    private android.graphics.drawable.Drawable frame(boolean chosen, int fill) {
        android.graphics.drawable.GradientDrawable g = ui.round(fill, 10);
        if (chosen) g.setStroke(ui.dp(3), Ui.ACCENT);
        return g;
    }

    /** Every channel has its part: one fills the screen, two stand side by side, more make a square. The space left offers another. */
    private void place() {
        int cells = Math.min(MOST, tiles.size() + (tiles.size() < MOST ? 1 : 0)), w = root.getWidth(), h = root.getHeight(), gap = ui.dp(6);
        if (w == 0) return;
        int across = cells <= 1 ? 1 : 2, down = cells <= 2 ? 1 : 2;
        int cw = (w - gap * (across + 1)) / across, ch = (h - gap * (down + 1)) / down;
        for (int i = 0; i < cells; i++) {
            View v = i < tiles.size() ? tiles.get(i).box : add;
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(cw, ch);
            lp.leftMargin = gap + i % across * (cw + gap);
            lp.topMargin = gap + i / across * (ch + gap);
            v.setLayoutParams(lp);
        }
        add.setVisibility(tiles.size() < MOST ? View.VISIBLE : View.GONE);
    }

    private void put(Iptv.Channel c, int at) {
        final Tile t = new Tile();
        t.channel = c;
        t.box = new FrameLayout(this);
        t.box.setFocusable(true);
        t.box.setClickable(true);
        t.box.setContentDescription(c.name);
        t.box.setBackgroundColor(0xFF0B0D12);
        final TextureView picture = new TextureView(this);
        t.box.addView(picture, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        t.name = ui.label(c.name, 13, Ui.TEXT, Ui.BOLD);
        t.name.setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5));
        t.name.setBackground(ui.round(0xB3000000, 8));
        t.name.setMaxLines(1);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        nlp.setMargins(ui.dp(10), 0, ui.dp(10), ui.dp(10));
        t.box.addView(t.name, nlp);
        t.box.setOnFocusChangeListener((v, has) -> v.setForeground(has ? frame(true, 0x00000000) : null));
        t.box.setOnClickListener(v -> { loud = tiles.indexOf(t); sound(); });
        t.box.setOnLongClickListener(v -> { options(t); return true; });
        if (at >= 0 && at < tiles.size()) { root.removeView(tiles.get(at).box); stop(tiles.get(at)); tiles.set(at, t); } else tiles.add(t);
        root.addView(t.box, 0);
        start(t, picture);
        sound();
        place();
    }

    private void start(final Tile t, TextureView picture) {
        Map<String, String> headers = t.channel.headerMap();
        String agent = Http.USER_AGENT;
        for (Map.Entry<String, String> h : headers.entrySet()) if ("user-agent".equalsIgnoreCase(h.getKey())) agent = h.getValue();
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory().setUserAgent(agent).setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(20_000).setReadTimeoutMs(30_000).setDefaultRequestProperties(Streaming.cleanHeaders(headers));
        t.player = new ExoPlayer.Builder(this, new PlayerDecoders(this, false)).setMediaSourceFactory(new DefaultMediaSourceFactory(this).setDataSourceFactory(http)).build();
        t.player.setTrackSelectionParameters(t.player.getTrackSelectionParameters().buildUpon().setMaxVideoSize(1280, 720).build());
        t.player.setVideoTextureView(picture);
        final int[] tries = {0};
        t.player.addListener(new Player.Listener() {
            @Override public void onPlayerError(PlaybackException e) {
                if (t.player == null) return;
                if (tries[0]++ < 2) { root.postDelayed(() -> { if (t.player != null) { t.player.prepare(); t.player.play(); } }, 1500); return; }
                t.name.setText(t.channel.name + "  \u00b7  " + getString(R.string.wall_failed));
            }
            @Override public void onVideoSizeChanged(androidx.media3.common.VideoSize s) {
                if (s.width == 0 || s.height == 0) return;
                // The whole picture, never stretched.
                final float shape = s.width * s.pixelWidthHeightRatio / s.height;
                picture.post(() -> {
                    float w = t.box.getWidth(), h = t.box.getHeight();
                    if (w == 0 || h == 0) return;
                    picture.setScaleX(Math.min(1, h * shape / w));
                    picture.setScaleY(Math.min(1, w / shape / h));
                });
            }
        });
        androidx.media3.common.MediaItem.Builder item = new androidx.media3.common.MediaItem.Builder().setUri(Uri.parse(t.channel.url));
        String kind = Streaming.kindOf(t.channel.url, null);
        if (kind != null) item.setMimeType(kind);
        t.player.setMediaItem(item.build());
        t.player.prepare();
        t.player.play();
    }

    private static void stop(Tile t) { if (t.player != null) { t.player.release(); t.player = null; } }

    private void sound() {
        loud = Math.max(0, Math.min(tiles.size() - 1, loud));
        for (int i = 0; i < tiles.size(); i++) {
            Tile t = tiles.get(i);
            if (t.player != null) {
                t.player.setVolume(i == loud ? 1f : 0f);
                t.player.setTrackSelectionParameters(t.player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, i != loud).build());
            }
            t.name.setText((i == loud ? "\uD83D\uDD0A  " : "") + t.channel.name);
        }
    }

    private void options(final Tile t) {
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(t.channel.name)
                .setItems(new String[]{getString(R.string.wall_full), getString(R.string.wall_swap), getString(R.string.wall_off)}, (d, which) -> {
                    int at = tiles.indexOf(t);
                    if (at < 0) return;
                    if (which == 0) { ReminderAlarm.watch(this, t.channel.key); finish(); }
                    else if (which == 1) pick(at);
                    else { stop(t); root.removeView(t.box); tiles.remove(t); sound(); place(); if (tiles.isEmpty()) finish(); else tiles.get(0).box.requestFocus(); }
                }).show();
    }

    /** Favorites and the ones watched lately first, then by group. Locked groups stay out. */
    private void pick(final int at) {
        final Iptv tv = Iptv.of(this);
        if (at < 0 && !tiles.isEmpty()) {
            Iptv.Source s = tv.source(tiles.get(0).channel.source);
            if (s != null && s.screens > 0 && tiles.size() + 1 > s.screens) Said.say(this, getString(R.string.wall_limit, s.screens));
        }
        final Map<String, List<Iptv.Channel>> from = new LinkedHashMap<>();
        if (!tv.favorites().isEmpty()) from.put(getString(R.string.live_favorites), tv.favorites());
        if (!tv.recent().isEmpty()) from.put(getString(R.string.live_recent), tv.recent());
        for (Iptv.Group g : tv.groups(false)) if (!g.locked) from.put(g.name, g.channels);
        final String[] names = from.keySet().toArray(new String[0]);
        AlertDialog d = new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.wall_pick).setItems(names, (x, which) -> {
            final List<Iptv.Channel> line = from.get(names[which]);
            String[] says = new String[line.size()];
            for (int i = 0; i < says.length; i++) says[i] = line.get(i).name;
            new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(names[which]).setItems(says, (y, i) -> put(line.get(i), at))
                    .setOnCancelListener(y -> pick(at)).show();
        }).create();
        d.setOnCancelListener(x -> { if (tiles.isEmpty()) finish(); });
        d.show();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) { return super.dispatchKeyEvent(Pad.asRemote(e)); }

    @Override protected void onStop() {
        super.onStop();
        for (Tile t : tiles) if (t.player != null) t.player.setPlayWhenReady(false);
    }

    @Override protected void onStart() {
        super.onStart();
        for (Tile t : tiles) if (t.player != null) { t.player.seekToDefaultPosition(); t.player.setPlayWhenReady(true); }
    }

    @Override protected void onDestroy() {
        for (Tile t : tiles) stop(t);
        super.onDestroy();
    }
}
