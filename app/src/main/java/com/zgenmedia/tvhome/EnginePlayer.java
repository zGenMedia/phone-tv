package com.zgenmedia.tvhome;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import dev.jdtech.mpv.MPVLib;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;

/**
 * The second engine: plays a film with mpv when the usual player can't.
 *
 * Opened by {@link PlayerActivity} with the same link, headers and moment, after the usual
 * player gave up on a file (a format it couldn't read or decode). mpv carries its own FFmpeg
 * and reads nearly anything, which is why it's worth the size of its plug-in. The controls
 * are kept to what a remote needs: play and pause, move through the film, sound, subtitles.
 *
 * Says how it went with its result: {@link #RESULT_ENDED} when the film played to the end,
 * {@link #RESULT_FAILED} when mpv couldn't play it either, RESULT_OK when the viewer left.
 */
public class EnginePlayer extends Activity implements MPVLib.Listener {
    static final int RESULT_ENDED = 10, RESULT_FAILED = 11;
    /** Subtitle addresses the add-ons offered (ArrayList of String). */
    static final String X_SUBTITLES = "subtitles";
    static final String X_WHY = "why";

    private static final long BAR_FOR_MS = 4_000, SAVE_EVERY_MS = 15_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private Ui ui;
    private MPVLib mpv;
    private FrameLayout root;
    private SurfaceView surface;
    private LinearLayout bar;
    private SeekBar seek;
    private TextView time, playButton, soundButton, subtitleButton;
    private ProgressBar buffering;

    private String url, id, type, episodeId, title, label, addon;
    private final java.util.HashMap<String, String> headers = new java.util.HashMap<>();
    private long resumeMs;
    private volatile double position, duration;
    private volatile boolean paused, loaded, played;
    private boolean leaving;
    private int seekRepeat;

    @Override
    protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Lang.wrap(base)); }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        Ui.applyTheme(prefs);
        ui = new Ui(this, prefs.scale());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (prefs.orientationChosen() == Prefs.TURN_PORTRAIT) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        Intent i = getIntent();
        url = i.getStringExtra(PlayerActivity.X_URL);
        id = i.getStringExtra(PlayerActivity.X_ID);
        type = i.getStringExtra(PlayerActivity.X_TYPE);
        episodeId = i.getStringExtra(PlayerActivity.X_EPISODE);
        title = nz(i.getStringExtra(PlayerActivity.X_TITLE));
        label = nz(i.getStringExtra(PlayerActivity.X_LABEL));
        addon = nz(i.getStringExtra(PlayerActivity.X_ADDON));
        resumeMs = i.getLongExtra(PlayerActivity.X_RESUME, 0);
        Bundle h = i.getBundleExtra(PlayerActivity.X_HEADERS);
        if (h != null) for (String k : h.keySet()) if (h.getString(k) != null) headers.put(k, h.getString(k));
        if (url == null || !Plugins.has(this, Plugins.ENGINE)) { fail("no engine"); return; }
        buildViews();
        setContentView(root);
        hideSystemBars();
        try {
            start();
        } catch (Throwable t) { // a plug-in from another release, or a device the engine doesn't run on
            fail(t.getClass().getSimpleName());
        }
    }

    // ================================================================== the engine

    private void start() {
        mpv = MPVLib.create(this, this);
        mpv.setOptionString("config", "no");
        mpv.setOptionString("vo", "gpu");
        mpv.setOptionString("gpu-context", "android");
        mpv.setOptionString("opengl-es", "yes");
        // The device's own decoders first, as the usual player does; mpv's own when they can't.
        mpv.setOptionString("hwdec", "mediacodec,mediacodec-copy");
        mpv.setOptionString("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1");
        mpv.setOptionString("ao", "audiotrack,opensles");
        mpv.setOptionString("cache", "yes");
        mpv.setOptionString("demuxer-max-bytes", "64MiB");
        mpv.setOptionString("demuxer-max-back-bytes", "32MiB");
        mpv.setOptionString("force-window", "no");
        mpv.setOptionString("idle", "yes");
        mpv.setOptionString("keep-open", "yes");
        mpv.setOptionString("sub-fonts-dir", "/system/fonts");
        mpv.setOptionString("sub-scale-with-window", "yes");
        mpv.setOptionString("network-timeout", "30");
        String agent = null;
        StringBuilder fields = new StringBuilder();
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if ("user-agent".equalsIgnoreCase(e.getKey())) { agent = e.getValue(); continue; }
            if (fields.length() > 0) fields.append(',');
            // mpv splits the list on commas, so one inside a value is escaped.
            fields.append(e.getKey()).append(": ").append(e.getValue().replace(",", "\\,"));
        }
        mpv.setOptionString("user-agent", agent != null ? agent : Streaming.agentFor(url, headers));
        if (fields.length() > 0) mpv.setOptionString("http-header-fields", fields.toString());
        String lang = Locale.getDefault().getLanguage();
        mpv.setOptionString("alang", lang + ",eng,en");
        mpv.setOptionString("slang", lang + ",eng,en");
        mpv.init();
        mpv.observeProperty("time-pos", MPVLib.FORMAT_DOUBLE);
        mpv.observeProperty("duration", MPVLib.FORMAT_DOUBLE);
        mpv.observeProperty("pause", MPVLib.FORMAT_FLAG);
        mpv.observeProperty("paused-for-cache", MPVLib.FORMAT_FLAG);
        if (resumeMs > 0) mpv.setOptionString("start", String.format(Locale.ROOT, "%.3f", resumeMs / 1000.0));
        mpv.command("loadfile", url);
        main.postDelayed(saver, SAVE_EVERY_MS);
    }

    private final SurfaceHolder.Callback surfaceCallback = new SurfaceHolder.Callback() {
        @Override public void surfaceCreated(SurfaceHolder h) {
            if (mpv == null) return;
            mpv.attachSurface(h.getSurface());
            mpv.setOptionString("force-window", "yes");
            mpv.setPropertyString("vo", "gpu");
        }
        @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int hh) {
            if (mpv != null) mpv.setPropertyString("android-surface-size", w + "x" + hh);
        }
        @Override public void surfaceDestroyed(SurfaceHolder h) {
            if (mpv == null) return;
            mpv.setPropertyString("vo", "null");
            mpv.setOptionString("force-window", "no");
            mpv.detachSurface();
        }
    };

    // Called on the engine's thread.
    @Override public void event(int eventId) {
        if (eventId == MPVLib.EVENT_FILE_LOADED) main.post(() -> {
            if (!loaded) addSubtitles();
            loaded = true;
            buffering.setVisibility(View.GONE);
            showBar();
        });
        else if (eventId == MPVLib.EVENT_PLAYBACK_RESTART) main.post(() -> buffering.setVisibility(View.GONE));
    }

    @Override public void endFile(int reason, int error) {
        main.post(() -> {
            if (leaving) return;
            if (reason == MPVLib.END_ERROR && !played) { fail("mpv " + error); return; }
            if (reason == MPVLib.END_EOF || reason == MPVLib.END_ERROR) {
                boolean nearEnd = duration > 0 && position / duration >= Progress.DONE;
                if (reason == MPVLib.END_EOF || nearEnd) { done(RESULT_ENDED); return; }
                saveProgress();
                fail("mpv " + error);
            }
        });
    }

    @Override public void property(String name, Object value) {
        if (value instanceof Double && "time-pos".equals(name)) {
            position = (Double) value;
            if (position > 0.5) played = true;
            main.post(this::tick);
        } else if (value instanceof Double && "duration".equals(name)) {
            duration = (Double) value;
        } else if (value instanceof Boolean && "pause".equals(name)) {
            paused = (Boolean) value;
            main.post(() -> {
                playButton.setText(paused ? R.string.engine_play : R.string.engine_pause);
                // Paused: the picture is left clear a little sooner than usual.
                if (paused && bar.getVisibility() == View.VISIBLE) { main.removeCallbacks(hide); main.postDelayed(hide, PlayerActivity.PAUSED_HIDE_MS); }
            });
        } else if (value instanceof Boolean && "paused-for-cache".equals(name)) {
            final boolean waiting = (Boolean) value;
            main.post(() -> buffering.setVisibility(waiting ? View.VISIBLE : View.GONE));
        }
    }

    @Override public void log(String prefix, int level, String text) { }

    // ================================================================== the screen

    private void buildViews() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        surface = new SurfaceView(this);
        surface.getHolder().addCallback(surfaceCallback);
        root.addView(surface, new FrameLayout.LayoutParams(-1, -1));
        root.setOnClickListener(v -> { if (bar.getVisibility() == View.VISIBLE) hideBar(); else showBar(); });

        buffering = new ProgressBar(this);
        buffering.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        root.addView(buffering, new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.CENTER));

        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(ui.dp(28), ui.dp(40), ui.dp(28), ui.dp(20));
        bar.setBackground(Ui.gradient(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, 0xE6000000, 0x00000000));
        TextView name = ui.label(label.isEmpty() ? title : title + " · " + label, 18, Ui.TEXT, Typeface.DEFAULT_BOLD);
        name.setSingleLine(true);
        bar.addView(name);
        TextView which = ui.label(getString(R.string.engine_playing), 12, Ui.TEXT_DIM, Typeface.DEFAULT);
        bar.addView(which);

        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        seek = new SeekBar(this);
        seek.setMax(1000);
        seek.setFocusable(true);
        seek.setOnFocusChangeListener((v, has) -> {
            seek.setThumbTintList(has ? android.content.res.ColorStateList.valueOf(Ui.ACCENT) : null);
            seek.setProgressTintList(has ? android.content.res.ColorStateList.valueOf(Ui.ACCENT) : null);
            seek.setScaleY(has ? 1.25f : 1f);
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser && duration > 0 && mpv != null) mpv.command("seek", String.valueOf(duration * p / 1000.0), "absolute");
            }
            @Override public void onStartTrackingTouch(SeekBar s) { keepBar(); }
            @Override public void onStopTrackingTouch(SeekBar s) { keepBar(); }
        });
        line.addView(seek, new LinearLayout.LayoutParams(0, -2, 1));
        time = ui.label("", 13, Ui.TEXT_DIM, Typeface.DEFAULT);
        line.addView(time);
        bar.addView(line, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setPadding(0, ui.dp(10), 0, 0);
        playButton = button(buttons, getString(R.string.engine_pause), this::togglePause);
        soundButton = button(buttons, getString(R.string.engine_sound), () -> cycle("aid", soundButton, R.string.engine_sound));
        subtitleButton = button(buttons, getString(R.string.engine_subtitles), () -> cycle("sid", subtitleButton, R.string.engine_subtitles));
        button(buttons, getString(R.string.player_close), () -> done(RESULT_OK));
        bar.addView(buttons);
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        bar.setVisibility(View.GONE);
    }

    private TextView button(LinearLayout row, String text, Runnable run) {
        TextView b = ui.pill(text, 0x33FFFFFF, Color.WHITE);
        b.setOnClickListener(v -> { run.run(); keepBar(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = ui.dp(8);
        row.addView(b, lp);
        return b;
    }

    /** Next sound or subtitle track, round to the first again (and, for subtitles, off). */
    private void cycle(String what, TextView button, int named) {
        if (mpv == null) return;
        mpv.command("cycle", what);
        main.postDelayed(() -> {
            if (mpv == null) return;
            String lang = mpv.getPropertyString("current-tracks/" + ("aid".equals(what) ? "audio" : "sub") + "/lang");
            String chosen = mpv.getPropertyString(what);
            String shown = "no".equals(chosen) || chosen == null ? getString(R.string.player_off)
                    : lang != null && !lang.isEmpty() ? new Locale(lang).getDisplayLanguage() : "#" + chosen;
            button.setText(getString(named) + " · " + shown);
        }, 300);
    }

    /** The add-ons' subtitles, there to pick from with the Subtitles button. A dead one is simply skipped by mpv. */
    private void addSubtitles() {
        ArrayList<String> subs = getIntent().getStringArrayListExtra(X_SUBTITLES);
        if (subs == null || mpv == null) return;
        for (String s : subs.subList(0, Math.min(subs.size(), 40))) mpv.command("sub-add", s, "auto");
    }

    private void togglePause() {
        if (mpv == null) return;
        mpv.setPropertyBoolean("pause", !paused);
    }

    private void tick() {
        if (duration > 0 && !seek.isPressed()) seek.setProgress((int) (1000 * position / duration));
        time.setText(clock(position) + " / " + clock(duration));
    }

    private static String clock(double s) {
        long t = (long) Math.max(0, s);
        return t >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60) : String.format(Locale.ROOT, "%d:%02d", t / 60, t % 60);
    }

    private final Runnable hide = this::hideBar;

    private void showBar() {
        if (bar.getVisibility() != View.VISIBLE) {
            bar.setVisibility(View.VISIBLE);
            seek.requestFocus();
        }
        keepBar();
    }

    private void keepBar() {
        main.removeCallbacks(hide);
        main.postDelayed(hide, BAR_FOR_MS);
    }

    private void hideBar() {
        main.removeCallbacks(hide);
        bar.setVisibility(View.GONE);
        root.requestFocus();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        e = Pad.asRemote(e);
        int k = e.getKeyCode();
        if (e.getAction() != KeyEvent.ACTION_DOWN) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) seekRepeat = 0;
            return super.dispatchKeyEvent(e);
        }
        boolean shown = bar.getVisibility() == View.VISIBLE;
        View focused = root.findFocus();
        switch (k) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_SPACE:
                togglePause(); showBar(); return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                if (mpv != null) mpv.setPropertyBoolean("pause", false); return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (mpv != null) mpv.setPropertyBoolean("pause", true); return true;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER: case KeyEvent.KEYCODE_BUTTON_A:
                if (!shown || focused == seek || focused == null) { togglePause(); showBar(); return true; }
                if (k == KeyEvent.KEYCODE_BUTTON_A) { focused.performClick(); keepBar(); return true; }
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_MEDIA_REWIND: case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                if (!shown || focused == seek || k == KeyEvent.KEYCODE_MEDIA_REWIND || k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                    // The longer it's held, the further each step goes.
                    int step = seekRepeat < 5 ? 10 : seekRepeat < 15 ? 30 : 60;
                    seekRepeat++;
                    boolean back = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_MEDIA_REWIND;
                    if (mpv != null) mpv.command("seek", String.valueOf(back ? -step : step), "relative");
                    showBar();
                    return true;
                }
                break;
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN:
                if (!shown) { showBar(); return true; }
                break;
            case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_BUTTON_B:
                if (shown) { hideBar(); return true; }
                done(RESULT_OK);
                return true;
            default:
        }
        if (shown) keepBar();
        return super.dispatchKeyEvent(e);
    }

    // ================================================================== progress and leaving

    private final Runnable saver = new Runnable() {
        @Override public void run() { saveProgress(); main.postDelayed(this, SAVE_EVERY_MS); }
    };

    /** The same Continue watching card the usual player keeps. The end is left to it (it knows the next episode). */
    private void saveProgress() {
        if (id == null || duration <= 0 || position < 30) return;
        if (position / duration >= Progress.DONE) return;
        Progress.Entry e = new Progress.Entry();
        e.id = id;
        e.type = type;
        e.episodeId = episodeId == null ? "" : episodeId;
        e.title = title;
        e.episodeLabel = label;
        e.posterRef = nz(getIntent().getStringExtra(PlayerActivity.X_POSTER));
        e.backdropRef = nz(getIntent().getStringExtra(PlayerActivity.X_BACKDROP));
        e.logoRef = nz(getIntent().getStringExtra(PlayerActivity.X_LOGO));
        e.url = url;
        e.addon = addon;
        e.headers.putAll(headers);
        e.positionMs = (long) (position * 1000);
        e.durationMs = (long) (duration * 1000);
        Progress.of(this).update(e);
    }

    private void fail(String why) {
        if (leaving) return;
        leaving = true;
        setResult(RESULT_FAILED, new Intent().putExtra(X_WHY, why));
        finish();
    }

    private void done(int result) {
        if (leaving) return;
        leaving = true;
        if (result != RESULT_ENDED) saveProgress();
        setResult(result, new Intent().putExtra(PlayerActivity.X_RESUME, (long) (position * 1000)));
        finish();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mpv != null && !isFinishing()) mpv.setPropertyBoolean("pause", true);
        if (played) saveProgress();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        leaving = true;
        if (mpv != null) {
            MPVLib m = mpv;
            mpv = null;
            try { m.destroy(); } catch (Throwable ignored) { }
        }
        super.onDestroy();
    }

    private void hideSystemBars() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
