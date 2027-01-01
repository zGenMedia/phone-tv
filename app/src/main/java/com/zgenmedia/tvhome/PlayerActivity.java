package com.zgenmedia.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem.SubtitleConfiguration;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Phone TV's own player, for streams from the user's add-ons.
 *
 * Plain framework views around Media3's ExoPlayer: a surface sized to the video,
 * subtitles drawn as text, and a bar with the few controls a remote needs.
 * The remote: OK shows the bar and pauses or plays, left and right seek, up and
 * down show the bar, Back hides it and then leaves. Down again from the buttons opens
 * "More like this". What comes and goes over the film (the opening line, Skip intro,
 * the card at the credits) lives in {@link PlayerCards}.
 *
 * Position is saved to {@link Progress} as it plays; past 90 % the title counts as
 * watched. Leaving with "Next episode" or "Other source" hands back to the home
 * screen, which opens the source list for that.
 */
// Media3 marks its data-source and track classes "unstable" (their API may change between
// versions); the version is pinned in build.gradle, so using them here is deliberate.
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class PlayerActivity extends Activity {

    @Override
    protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Lang.wrap(base)); }

    static final String X_URL = "url", X_HEADERS = "headers", X_ID = "id", X_TYPE = "type", X_EPISODE = "episode",
            X_TITLE = "title", X_LABEL = "label", X_POSTER = "poster", X_BACKDROP = "backdrop", X_LOGO = "logo",
            X_RESUME = "resume", X_ADDON = "addon", X_NEXT_EPISODE = "nextEpisode", X_NEXT_LABEL = "nextLabel",
            X_PLEX = "plex", X_EPISODES = "episodes";
    /** A channel from the viewer's own playlist (its key in {@link Iptv}), and the group it was chosen from, for changing channel. */
    static final String X_LIVE = "live", X_LIVE_GROUP = "liveGroup", X_LIVE_GUIDE = "liveGuide", X_REMOTE = "remote";
    /** With RESULT_NEXT from a Plex title: the next episode's key on the server, when the server has it. */
    static final String X_PLEX_NEXT = "plexNext";
    static final int RESULT_NEXT = 2, RESULT_OTHER_SOURCE = 3, RESULT_OPEN_TITLE = 4;
    /** Back pressed twice: the viewer wants For you, not the page they came from. */
    static final int RESULT_HOME = 5;
    /** Other sources for the same film, in order (bundles of X_URL, X_ADDON, X_HEADERS), to move on to if this one fails. */
    static final String X_SPARES = "spares";
    /** With any result: how far in the viewer was on leaving, or -1 if nothing ever played. */
    static final String X_LEFT_AT = "leftAt";
    /** With RESULT_OPEN_TITLE: the title chosen from the suggestions. */
    static final String X_OPEN_ID = "openId", X_OPEN_TYPE = "openType", X_OPEN_TITLE = "openTitle";
    private static final long SEEK_MS = 10_000, BAR_HIDE_MS = 4_000, SAVE_EVERY_MS = 10_000;
    /** How long "More like this" stays up with nobody touching the remote. */
    private static final long STRIP_HIDE_MS = 12_000;
    /** Paused, the controls leave the picture clear this soon. */
    static final long PAUSED_HIDE_MS = 3_000;
    /** When it was last paused; the controls brought up later than that stay as long as they always do. */
    private long pausedAt = -PAUSED_HIDE_MS;

    private ExoPlayer player;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Ui ui;
    private Prefs prefs;
    private FrameLayout root, videoBox;
    private SurfaceView surface;
    private TextView captions, timeNow, timeLeft, status, playButton, nextButton, details;
    private String nextLabel;
    private View buffering;
    private LinearLayout bar;
    /** The buttons under the time bar; they go onto more lines when large text makes them too wide. */
    private WrapRow buttons;
    PlayerCards cards;
    /** The last thing the viewer used was a remote or a key, not a finger. A TV starts out that way. */
    private boolean remote;
    private SeekBar seek;
    private float videoAspect;
    private boolean finishedMarked, seeking;
    /** Two minutes of it actually playing is watching it; less is a look. */
    private static final long HISTORY_AFTER_MS = 2 * 60_000L;
    private long playedMs;
    private boolean inHistory;
    private String id, type, episodeId, title, label, url, addon, nextEpisode;
    private final Map<String, String> headers = new HashMap<>();

    private final Runnable hideBar = this::hideBar;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateTimes();
            main.postDelayed(this, 500);
        }
    };
    private int starts;
    private final Runnable saver = new Runnable() {
        @Override public void run() {
            if (player != null && player.isPlaying()) playedMs += SAVE_EVERY_MS;
            if (playedMs >= HISTORY_AFTER_MS) noteInHistory();
            saveProgress();
            main.postDelayed(this, SAVE_EVERY_MS);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        // A Back pressed before this film started is not the first of two pressed in it.
        HomeActivity.lastBackAt = HomeActivity.NEVER;
        HomeActivity.homeOnReturn = false;
        prefs = new Prefs(this);
        Ui.applyTheme(prefs);
        ui = new Ui(this, prefs.scale());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // Video is landscape unless the user has held the whole app to portrait (Settings › Look).
        if (prefs.orientationChosen() == Prefs.TURN_PORTRAIT) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        remote = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_TYPE_MASK)
                == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION;
        if (getIntent().getBooleanExtra(X_REMOTE, false)) remote = true; // a remote opened this, whatever the device is
        ReminderAlarm.start(this);
        readIntent(getIntent());
        buildViews();
        setContentView(root);
        hideSystemBars();
        startPlayer(getIntent().getLongExtra(X_RESUME, 0));
    }

    /** Set when the title comes from the user's Plex server: where to report progress, and a second link to try. */
    private Bundle plex;
    private boolean triedPlexFallback;
    /** Every episode of the show being watched, one per entry as "id, tab, S1 · E3, tab, title"; null for a movie. */
    private ArrayList<String> episodes;

    @SuppressWarnings("deprecation") // the typed getter arrived in Android 13; this one reads the same list on every version
    private void readIntent(Intent i) {
        ArrayList<Bundle> others = i.getParcelableArrayListExtra(X_SPARES);
        if (others != null) spares.addAll(others);
        sourceCount = 1 + spares.size();
        url = i.getStringExtra(X_URL);
        id = i.getStringExtra(X_ID);
        type = i.getStringExtra(X_TYPE);
        episodeId = i.getStringExtra(X_EPISODE);
        title = nz(i.getStringExtra(X_TITLE));
        label = nz(i.getStringExtra(X_LABEL));
        addon = nz(i.getStringExtra(X_ADDON));
        nextEpisode = i.getStringExtra(X_NEXT_EPISODE);
        nextLabel = i.getStringExtra(X_NEXT_LABEL);
        plex = i.getBundleExtra(X_PLEX);
        episodes = i.getStringArrayListExtra(X_EPISODES);
        Bundle h = i.getBundleExtra(X_HEADERS);
        if (h != null) for (String k : h.keySet()) headers.put(k, h.getString(k));
        url = Streaming.withoutLogin(url, headers); // a login in the address travels as a header instead
        liveKey = i.getStringExtra(X_LIVE);
        liveGroup = nz(i.getStringExtra(X_LIVE_GROUP));
    }

    // ===================================================================== views

    private void buildViews() {
        root = new FrameLayout(this) {
            /**
             * Android shows only the film wherever it believes nothing lies over it, and works that
             * out once, from where things stand at that moment. A card that was still sliding in or
             * growing lost its edge for good, so while one is up nothing is left out.
             */
            @Override
            public boolean gatherTransparentRegion(android.graphics.Region region) {
                boolean covered = super.gatherTransparentRegion(region);
                if (region != null && (cards != null && cards.showing() || keepCard != null && keepCard.showing() || Said.on(this) || glance != null && glance.getVisibility() == View.VISIBLE)) region.setEmpty();
                return covered;
            }
        };
        root.setBackgroundColor(Color.BLACK);
        root.setKeepScreenOn(true);
        root.setOnClickListener(v -> {
            if (live != null && bar.getVisibility() != View.VISIBLE) live.tapped(); else toggleBar();
        });

        videoBox = new FrameLayout(this);
        surface = new SurfaceView(this);
        videoBox.addView(surface);
        root.addView(videoBox, new FrameLayout.LayoutParams(-1, -1));
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fitVideo());

        captions = new Ui.OutlinedText(this);
        captions.setTextSize(prefs.subtitleSize());
        captions.setGravity(Gravity.CENTER);
        captions.setPadding(ui.dp(40), 0, ui.dp(40), 0);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        captions.setVisibility(View.INVISIBLE); // until there's a line to show
        root.addView(captions, clp);
        styleCaptions();

        addCover();

        status = ui.label("", 15, Ui.TEXT, Ui.MEDIUM);
        status.setGravity(Gravity.CENTER);
        root.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        // While the video is loading or catching up: three dots over the picture, no words needed.
        buffering = new Loading.Dots(this, ui.dp(12), 0xFFFFFFFF);
        buffering.setVisibility(View.GONE);
        root.addView(buffering, new FrameLayout.LayoutParams(ui.dp(76), ui.dp(40), Gravity.CENTER));

        // The bar: title on top, the timeline and the buttons below, over a soft shade.
        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(ui.dp(36), ui.dp(60), ui.dp(36), ui.dp(24));
        GradientDrawable shade = new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xE6000000, 0x00000000});
        bar.setBackground(shade);
        TextView name = nameView = ui.label(title, 22, Color.WHITE, Ui.BOLD);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        if (prefs.playerClock()) {
            // The time of day, at the top of the controls, as on a TV box.
            android.widget.TextClock clockView = new android.widget.TextClock(this);
            clockView.setTextSize(15);
            clockView.setTextColor(Ui.TEXT_DIM);
            clockView.setTypeface(Ui.MEDIUM);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
            cl.gravity = Gravity.END;
            bar.addView(clockView, cl);
        }
        bar.addView(name);
        if (!label.isEmpty() || !addon.isEmpty()) {
            TextView sub = sourceLine = ui.label(TextUtils.join("  ·  ", nonEmpty(label, addon)), 13, Ui.TEXT_DIM, null);
            sub.setPadding(0, ui.dp(2), 0, ui.dp(10));
            sub.setMaxLines(1);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            bar.addView(sub);
        }
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        timeNow = ui.label("0:00", 13, Color.WHITE, Ui.MEDIUM);
        timeLeft = ui.label("", 13, Ui.TEXT_DIM, Ui.MEDIUM);
        seek = new SeekBar(this);
        seek.setMax(1000);
        seek.setFocusable(true);
        seek.setKeyProgressIncrement(10);
        // Under the remote the bar lights up in the accent, so it's plain that left and right move the film.
        seek.setOnFocusChangeListener((v, has) -> {
            seek.setBackground(has ? ui.round(0x26FFFFFF, 14) : null);
            seek.setThumbTintList(has ? android.content.res.ColorStateList.valueOf(Ui.ACCENT) : null);
            seek.setProgressTintList(has ? android.content.res.ColorStateList.valueOf(Ui.ACCENT) : null);
            seek.setScaleY(has ? 1.25f : 1f);
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser && player != null && player.getDuration() > 0) {
                    player.seekTo(player.getDuration() * p / 1000);
                    keepBar();
                    glance(player.getDuration() * p / 1000, p);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar s) { seeking = false; }
        });
        line.addView(timeNow);
        line.addView(seek, new LinearLayout.LayoutParams(0, -2, 1));
        line.addView(timeLeft);
        bar.addView(line);

        // The buttons, in three groups a thumb can find without reading: playing (play, back, forward),
        // how it looks and sounds (each button showing what's chosen now, so nothing has to be opened to
        // find out), and where to go next.
        buttons = new WrapRow(this);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setPadding(ui.dp(4), ui.dp(12), 0, ui.dp(4));
        buttons.setClipChildren(false);
        playButton = button(buttons, "❚❚", this::togglePlay);
        ui.text(playButton, 16);
        playButton.setMinWidth(ui.dp(64));
        playButton.setGravity(Gravity.CENTER);
        button(buttons, "−10", () -> seekBy(-SEEK_MS));
        button(buttons, "+30", () -> seekBy(3 * SEEK_MS));
        // Plex titles are matched to the catalog once playing; until then a save says so.
        if (sceneTitle() != null || plex != null) {
            button(buttons, getString(R.string.player_save_scene), this::saveScene);
            scenesButton = option(buttons, R.string.player_scenes, this::pickScene);
        }

        if (Lights.of(this).connected() && Features.on(this, Features.HOME)) option(buttons, R.string.player_lights, this::pickLights);
        gap(buttons);
        audioButton = option(buttons, R.string.player_audio, () -> pickTrack(C.TRACK_TYPE_AUDIO));
        subtitleButton = option(buttons, R.string.player_subtitles, () -> pickTrack(C.TRACK_TYPE_TEXT));
        pictureButton = option(buttons, R.string.player_picture, this::pickPicture);
        speedButton = option(buttons, R.string.player_speed, this::pickSpeed);
        timingButton = option(buttons, R.string.player_sub_timing, this::pickSubtitleTiming);
        soundDelayButton = option(buttons, R.string.player_sound_delay, this::pickSoundDelay);
        sleepButton = option(buttons, R.string.player_sleep, this::pickSleep);

        gap(buttons);
        if (nextEpisode != null) nextButton = button(buttons, getString(R.string.player_next), () -> leave(RESULT_NEXT));
        if (episodes != null && episodes.size() > 1) button(buttons, getString(R.string.player_episodes), this::pickEpisode);
        if (plex == null && id != null && id.startsWith("tt")) addMoreLikeThis();
        if (liveKey != null) button(buttons, getString(R.string.player_channels), this::pickChannel);
        else if (plex == null) button(buttons, getString(R.string.player_sources), () -> leave(RESULT_OTHER_SOURCE));
        refreshOptions();
        bar.addView(buttons, new LinearLayout.LayoutParams(-1, -2));
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        cards = new PlayerCards(this, ui, prefs, root, bar, new PlayerCards.Host() {
            @Override public void seekTo(long positionMs) { if (player != null) { player.seekTo(positionMs); updateTimes(); } }
            @Override public void playNext() { nextByItself = true; leave(RESULT_NEXT); }
            @Override public void openTitle(MediaItem chosen) { PlayerActivity.this.openTitle(chosen); }
            @Override public boolean barShowing() { return bar.getVisibility() == View.VISIBLE; }
            @Override public void holdBar() { keepBar(); }
            @Override public boolean usingRemote() { return remote; }
            @Override public void focusControls() { if (!playButton.requestFocus()) playButton.requestFocusFromTouch(); }
        }, "series".equals(type), nextEpisode == null ? null : nz(nextLabel), episodeTitle(nextEpisode),
                MediaItem.catalog(nz(id), type, title, "").backdrop(ui.dp(112)));
        if (liveKey != null) startLive(); // a channel: no catalog title behind it, and a TV box's controls
        else if (plex == null) loadExtras(id, episodeId);
        else identifyPlexTitle();

        // Playback details, for when something isn't behaving: off unless switched on in Settings › Playback.
        if (prefs.playbackDetails()) {
            details = ui.label("", 11, 0xFFE6E8EE, null);
            details.setTypeface(android.graphics.Typeface.MONOSPACE);
            details.setBackground(ui.round(0xB3000000, 8));
            details.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8));
            details.setLineSpacing(0, 1.15f);
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            dlp.setMargins(ui.dp(16), ui.dp(16), ui.dp(16), 0);
            root.addView(details, dlp);
        }
    }

    /** Everything the player knows about what it's doing, as lines of plain text. */
    private String describePlayback(long position, long duration) {
        StringBuilder s = new StringBuilder();
        Uri from = Uri.parse(nz(url));
        s.append(getString(R.string.diag_source)).append(' ').append(plex != null ? "Plex" : nz(addon).isEmpty() ? "?" : addon)
                .append("  ·  ").append(nz(from.getScheme())).append("  ·  ").append(nz(from.getHost()));
        if (sourceCount > 1) s.append("  ·  ").append(sourceNumber).append('/').append(sourceCount);
        if (player != null) {
            androidx.media3.common.Format v = player.getVideoFormat(), au = player.getAudioFormat();
            s.append('\n').append(getString(R.string.diag_picture)).append(' ').append(v == null ? getString(R.string.diag_none)
                    : nz(v.codecs != null ? v.codecs : v.sampleMimeType) + "  " + v.width + "×" + v.height + (v.colorInfo != null && v.colorInfo.colorTransfer == C.COLOR_TRANSFER_ST2084 ? "  HDR10" : v.colorInfo != null && v.colorInfo.colorTransfer == C.COLOR_TRANSFER_HLG ? "  HLG" : ""));
            s.append('\n').append(getString(R.string.diag_sound)).append(' ').append(au == null ? getString(R.string.diag_none)
                    : nz(au.codecs != null ? au.codecs : au.sampleMimeType) + "  " + au.channelCount + " ch");
            s.append('\n').append(getString(R.string.diag_time)).append(' ').append(clock(position)).append(" / ").append(duration > 0 ? clock(duration) : "?")
                    .append("  ·  +").append(Math.max(0, player.getTotalBufferedDuration() / 1000)).append("s  ·  ")
                    .append(getString(severalConnections && plainFile() ? R.string.diag_several : R.string.diag_single));
        }
        s.append('\n').append(cards.factsState());
        s.append('\n').append(getString(R.string.diag_end)).append(' ').append(cards.endCardState(position, duration));
        return s.toString();
    }

    /** The name of an episode from the list the show brought along, or "". */
    // ------------------------------------------------------------ while it starts

    private FrameLayout cover;
    private ImageLoader coverImages;

    /**
     * Until the first frame arrives there is nothing to look at but black, and a slow source
     * can take a while. So the title's artwork stands in: its backdrop, dimmed, with its logo
     * (or its name, where there's no logo) above the loading dots. It fades once the film shows.
     */
    private void addCover() {
        Intent i = getIntent();
        MediaItem art = MediaItem.catalog(nz(id), type, title, "");
        String backdrop = nz(i.getStringExtra(X_BACKDROP)), logo = nz(i.getStringExtra(X_LOGO));
        boolean known = id != null && id.startsWith("tt");
        if (!backdrop.isEmpty()) art.backdropRef = backdrop; else if (!known) art.backdropRef = null;
        if (!logo.isEmpty()) art.logoRef = logo; else if (!known) art.logoRef = null;
        lightsArt = art.backdropRef == null && !known ? null : art.backdrop(640);

        cover = new FrameLayout(this);
        cover.setBackgroundColor(Color.BLACK);
        ImageView picture = new ImageView(this);
        picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        picture.setAlpha(0.45f); // dim enough that the logo and the dots read over any picture
        cover.addView(picture, new FrameLayout.LayoutParams(-1, -1));

        final TextView name = ui.label(title, 30, Color.WHITE, Ui.BOLD);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setShadowLayer(ui.dp(6), 0, ui.dp(2), 0xB3000000);
        FrameLayout.LayoutParams above = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        above.bottomMargin = ui.dp(150); // clear of the dots and the line under them
        above.leftMargin = above.rightMargin = ui.dp(48);
        cover.addView(name, above);
        final ImageView mark = new ImageView(this);
        mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mark.setVisibility(View.GONE);
        FrameLayout.LayoutParams markAt = new FrameLayout.LayoutParams(ui.dp(300), ui.dp(110), Gravity.CENTER);
        markAt.bottomMargin = ui.dp(170);
        cover.addView(mark, markAt);
        root.addView(cover, new FrameLayout.LayoutParams(-1, -1));

        coverImages = new ImageLoader(this);
        String wide = art.backdrop(1280);
        if (wide != null) coverImages.load(picture, wide, 1280, false, null);
        if (art.logo() != null) coverImages.load(mark, art.logo(), ui.dp(300), true, () -> { mark.setVisibility(View.VISIBLE); name.setVisibility(View.GONE); });
    }

    /** The film is showing: the artwork has done its job. */
    private void dropCover() {
        final FrameLayout gone = cover;
        if (gone == null) return;
        cover = null;
        gone.animate().alpha(0f).setDuration(350).withEndAction(() -> root.removeView(gone)).start();
    }

    private void addMoreLikeThis() {
        button(buttons, getString(R.string.player_more_like), () -> { if (cards.stripOpen()) cards.closeStrip(); else cards.openStrip(); });
    }

    /** The catalog's number for what is playing; the title's own id, except for Plex, where it is worked out. */
    private String knownId, knownEpisode;
    /** The picture the lights take the film's color from, when they're set to. */
    private String lightsArt;
    /** A Plex title's name as the catalog knows it (an episode's show, rather than the episode). */
    private String knownTitle;
    private String plexNextKey;

    /**
     * Skip times, the opening line, suggestions, and a second opinion on what comes next.
     * The second opinion matters: playback can start without the show's episode list to hand
     * (from a channel, from history, from Plex), and the catalog then says what follows.
     */
    private void loadExtras(String catalogId, String catalogEpisode) {
        knownId = catalogId;
        knownEpisode = catalogEpisode;
        main.post(this::refreshOptions); // a Plex title now known: its saved scenes can be counted
        WatchExtras.load(this, prefs, catalogId, type, catalogEpisode, main, extras -> {
            if (isFinishing()) return;
            if (nextEpisode == null && extras.nextId != null) offerNext(extras.nextId, extras.nextLabel, extras.nextTitle);
            cards.setExtras(extras);
        });
    }

    private void offerNext(String nextId, String label, String nextTitle) {
        nextEpisode = nextId;
        nextLabel = label;
        cards.setNext(nextLabel, nextTitle);
        if (nextButton == null) nextButton = button(buttons, getString(R.string.player_next), () -> leave(RESULT_NEXT));
    }

    /**
     * A Plex title arrives with only the server's own key. This asks the server who it is
     * (and, failing a number there, the catalog by name), then everything a catalog title
     * gets follows: the next episode, suggestions, skip times. The next episode is taken
     * from the server when the server has it, and from the catalog when it doesn't.
     */
    private void identifyPlexTitle() {
        final Bundle p = plex;
        new Thread(() -> {
            PlexClient.Identity who;
            try { who = PlexClient.identify(p.getString("base"), p.getString("token"), p.getString("client"), p.getString("key")); }
            catch (java.io.IOException | org.json.JSONException | RuntimeException unknown) { return; }
            PlexClient.Following onServer = null;
            try { onServer = PlexClient.following(p.getString("base"), p.getString("token"), p.getString("client"), who); }
            catch (java.io.IOException | org.json.JSONException | RuntimeException unknown) { /* the catalog may still know */ }
            String imdb = who.imdb;
            if (imdb.isEmpty()) {
                try { imdb = WatchExtras.findByName(who.title, who.year, who.episode); }
                catch (java.io.IOException | org.json.JSONException | RuntimeException unknown) { /* stays unknown */ }
            }
            final String found = imdb;
            final PlexClient.Following next = onServer;
            main.post(() -> {
                if (isFinishing()) return;
                if (next != null) { plexNextKey = next.ratingKey; offerNext(next.ratingKey, next.label, next.title); }
                if (!found.startsWith("tt")) return;
                addMoreLikeThis();
                knownTitle = who.title;
                loadExtras(found, who.episode && who.season > 0 && who.number > 0 ? found + ":" + who.season + ":" + who.number : null);
            });
        }, "phonetv-plex-who").start();
    }

    private String episodeTitle(String wanted) {
        if (wanted == null || episodes == null) return "";
        for (String row : episodes) {
            String[] parts = row.split("\t", 3);
            if (parts[0].equals(wanted)) return parts.length > 2 ? parts[2] : "";
        }
        return "";
    }

    /** A suggestion was chosen: keep the place in this film and hand the choice to the home screen. */
    private void openTitle(MediaItem chosen) {
        saveProgress();
        setResult(RESULT_OPEN_TITLE, new Intent().putExtra(X_ID, knownId != null ? knownId : id).putExtra(X_TYPE, type).putExtra(X_TITLE, title)
                .putExtra(X_OPEN_ID, chosen.id).putExtra(X_OPEN_TYPE, chosen.isShow() ? "series" : "movie").putExtra(X_OPEN_TITLE, chosen.title));
        finish();
    }

    private TextView audioButton, subtitleButton, pictureButton, speedButton, timingButton, sleepButton, scenesButton, soundDelayButton;

    /** A little air and a hairline between groups of buttons. */
    private void gap(LinearLayout row) {
        View line = new View(this);
        line.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(1), ui.dp(26));
        lp.setMargins(ui.dp(8), 0, ui.dp(16), 0);
        row.addView(line, lp);
    }

    /** A button for a choice: its name small on top, what's chosen now beneath. {@link #refreshOptions} fills the second line. */
    private TextView option(LinearLayout row, int name, Runnable run) {
        TextView b = button(row, getString(name), () -> { run.run(); refreshOptions(); });
        b.setTag(getString(name));
        b.setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(6));
        b.setLineSpacing(0, 1.05f);
        return b;
    }

    private void setOption(TextView button, String chosen) {
        if (button == null) return;
        String name = (String) button.getTag();
        android.text.SpannableString text = new android.text.SpannableString(name + "\n" + chosen);
        // The name is the smaller of the two: what's chosen is what the eye is after.
        text.setSpan(new android.text.style.RelativeSizeSpan(0.78f), 0, name.length(), 0);
        text.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), name.length() + 1, text.length(), 0);
        button.setText(text);
        button.setContentDescription(name + ", " + chosen);
    }

    /** Writes what's chosen now onto the Audio, Subtitles, Picture and Speed buttons. */
    private void refreshOptions() {
        if (pictureButton == null) return;
        setOption(pictureButton, getString(Picture.name(Picture.seen(pictureMode(), videoAspect, root.getWidth(), root.getHeight()))));
        setOption(speedButton, player == null ? getString(R.string.player_speed_normal) : speedName(player.getPlaybackParameters().speed));
        setOption(audioButton, chosenTrack(C.TRACK_TYPE_AUDIO));
        setOption(subtitleButton, chosenTrack(C.TRACK_TYPE_TEXT));
        setOption(timingButton, timingName(subtitleShift()));
        if (soundDelayButton != null) setOption(soundDelayButton, delayName(prefs.soundDelay(soundRoute())));
        if (scenesButton != null) {
            int saved = sceneTitle() == null ? 0 : Scenes.of(this).forPlaying(sceneTitle(), sceneEpisode()).size();
            setOption(scenesButton, String.valueOf(saved));
            scenesButton.setVisibility(saved > 0 ? View.VISIBLE : View.GONE);
        }
        // Nothing to time with subtitles off, unless a shift is already waiting for them.
        boolean subtitled = !getString(R.string.player_off).equals(chosenTrack(C.TRACK_TYPE_TEXT));
        timingButton.setVisibility(subtitled || subtitleShift() != 0 ? View.VISIBLE : View.GONE);
        setOption(sleepButton, sleepName());
    }

    /** The track playing now, briefly: "English · 5.1", or "Off" for subtitles. */
    private String chosenTrack(int trackType) {
        if (player != null) {
            if (trackType == C.TRACK_TYPE_TEXT && player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) return getString(R.string.player_off);
            for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
                if (g.getType() != trackType) continue;
                for (int i = 0; i < g.length; i++) {
                    if (!g.isTrackSelected(i)) continue;
                    Format f = g.getMediaTrackGroup().getFormat(i);
                    List<String> parts = new ArrayList<>();
                    if (f.language != null && !"und".equals(f.language)) parts.add(language(f.language));
                    else if (f.label != null && !f.label.isEmpty()) parts.add(f.label);
                    if (trackType == C.TRACK_TYPE_AUDIO && f.channelCount > 0) parts.add(f.channelCount >= 6 ? (f.channelCount - 1) + ".1" : f.channelCount == 2 ? "Stereo" : f.channelCount + " ch");
                    return parts.isEmpty() ? getString(R.string.player_track_unnamed) : TextUtils.join(" · ", parts);
                }
            }
        }
        return getString(trackType == C.TRACK_TYPE_TEXT ? R.string.player_off : R.string.player_track_default);
    }

    private TextView button(LinearLayout row, String text, Runnable run) {
        TextView b = ui.pill(text, 0x33FFFFFF, Color.WHITE);
        b.setOnClickListener(v -> { run.run(); keepBar(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = ui.dp(8);
        row.addView(b, lp);
        return b;
    }

    // =================================================================== picture

    private PanoramaView panorama;
    private Surface panoramaSurface;
    private boolean bending, panoramaFailed;

    /**
     * Fits the picture to the screen the way the viewer chose (see {@link Picture}). Every mode
     * but one is the ordinary video surface at a different size. Panorama needs the picture
     * bent, which a plain surface can't do, so for that one the player draws through
     * {@link PanoramaView} instead, and goes back to the plain surface when it's switched away.
     */
    private void fitVideo() {
        int w = videoFrame != null ? videoFrame.width() : root.getWidth(), h = videoFrame != null ? videoFrame.height() : root.getHeight();
        if (w == 0 || h == 0) return;
        int mode = pictureMode();
        float widen = videoAspect > 0 ? (w / (float) h) / videoAspect : 1f;
        boolean bend = mode == Picture.PANORAMA && widen > Picture.WORTH_BENDING && !panoramaFailed;
        if (bend) {
            if (panorama == null) {
                panorama = new PanoramaView(this, new PanoramaView.Listener() {
                    @Override public void onSurface(Surface made) {
                        panoramaSurface = made;
                        if (bending && player != null) { player.setVideoSurface(made); surface.setVisibility(View.INVISIBLE); }
                    }
                    @Override public void onFailed() {
                        // No shader on this device: an even stretch is the nearest thing, and it says so.
                        panoramaFailed = true;
                        prefs.setPictureMode(pictureKey(), Picture.STRETCH);
                        say(getString(R.string.picture_panorama_unavailable), 4000);
                        fitVideo();
                        refreshOptions();
                    }
                });
                videoBox.addView(panorama, new FrameLayout.LayoutParams(-1, -1));
            }
            panorama.setVisibility(View.VISIBLE);
            panorama.shape(widen);
            if (!bending) {
                bending = true;
                if (panoramaSurface != null && player != null) { player.setVideoSurface(panoramaSurface); surface.setVisibility(View.INVISIBLE); }
            }
            return;
        }
        if (bending) {
            bending = false;
            surface.setVisibility(View.VISIBLE);
            if (player != null) player.setVideoSurfaceView(surface);
            if (panorama != null) panorama.setVisibility(View.GONE);
        }
        // Panorama on a picture that already fills the screen is just the picture.
        int[] size = Picture.size(mode == Picture.PANORAMA ? Picture.FIT : mode, videoAspect, w, h);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size[0], size[1], Gravity.CENTER);
        if (surface.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams old = (FrameLayout.LayoutParams) surface.getLayoutParams();
            if (old.width == size[0] && old.height == size[1] && old.gravity == Gravity.CENTER) return;
        }
        surface.setLayoutParams(lp);
    }

    /** Points a (new) player at whichever surface is showing. */
    private void attachVideo() {
        if (bending && panoramaSurface != null) player.setVideoSurface(panoramaSurface);
        else player.setVideoSurfaceView(surface);
    }

    /** What every episode of this show shares: the catalog id, or for a Plex title its name. */
    private String pictureKey() { return id != null && id.startsWith("tt") ? id : "name:" + nz(title).toLowerCase(java.util.Locale.ROOT); }

    private int pictureMode() { return prefs.pictureMode(pictureKey()); }

    /** One press, the next picture mode; its name shows on the button and, briefly, on screen. */
    private void pickPicture() {
        int w = root.getWidth(), h = root.getHeight();
        int next = Picture.next(pictureMode(), videoAspect, w, h);
        prefs.setPictureMode(pictureKey(), next);
        fitVideo();
        refreshOptions();
        say(getString(Picture.name(next)), 1500);
    }

    /** Every picture mode in a list, the one in use marked, for where one press at a time is the wrong fit. */
    private void choosePicture() {
        final int w = root.getWidth(), h = root.getHeight();
        final int[] modes = Picture.MODES;
        String[] names = new String[modes.length];
        int now = Picture.seen(pictureMode(), videoAspect, w, h), chosen = 0;
        for (int i = 0; i < modes.length; i++) {
            names[i] = getString(Picture.name(modes[i]));
            if (modes[i] == now) chosen = i;
        }
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.player_picture)
                .setSingleChoiceItems(names, chosen, (d, which) -> {
                    prefs.setPictureMode(pictureKey(), modes[which]);
                    fitVideo();
                    refreshOptions();
                    say(getString(Picture.name(modes[which])), 1500);
                    d.dismiss();
                }).show();
    }

    private static final float[] SPEEDS = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};

    private void pickSpeed() {
        if (player == null) return;
        String[] names = new String[SPEEDS.length];
        int chosen = 2;
        for (int i = 0; i < SPEEDS.length; i++) {
            names[i] = speedName(SPEEDS[i]);
            if (Math.abs(SPEEDS[i] - player.getPlaybackParameters().speed) < 0.01f) chosen = i;
        }
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.player_speed)
                .setSingleChoiceItems(names, chosen, (d, which) -> { player.setPlaybackSpeed(SPEEDS[which]); refreshOptions(); d.dismiss(); }).show();
    }

    // Subtitles that run ahead of the talking, or behind it. Kept for the show, so a marathon is fixed once.
    private static final long[] SHIFTS_MS = {-10_000, -5_000, -3_000, -2_000, -1_500, -1_000, -750, -500, -250, 0,
            250, 500, 750, 1_000, 1_500, 2_000, 3_000, 5_000, 10_000};
    private static final Map<String, Long> SHIFTED = new java.util.HashMap<>();
    private PlayerDecoders decoders;

    private long subtitleShift() {
        Long ms = SHIFTED.get(pictureKey());
        return ms == null ? 0 : ms;
    }

    private void pickSubtitleTiming() {
        String[] names = new String[SHIFTS_MS.length];
        int chosen = 0;
        for (int i = 0; i < SHIFTS_MS.length; i++) {
            names[i] = timingName(SHIFTS_MS[i]);
            if (SHIFTS_MS[i] == subtitleShift()) chosen = i;
        }
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.player_sub_timing)
                .setSingleChoiceItems(names, chosen, (d, which) -> {
                    if (SHIFTS_MS[which] == 0) SHIFTED.remove(pictureKey()); else SHIFTED.put(pictureKey(), SHIFTS_MS[which]);
                    if (decoders != null && (decoders.movable || SHIFTS_MS[which] == 0)) decoders.shiftSubtitles(SHIFTS_MS[which]);
                    else startOverForSubtitles();
                    refreshOptions();
                    d.dismiss();
                }).show();
    }

    private androidx.media3.common.TrackSelectionParameters keptChoices;

    /**
     * Subtitles are left exactly as the player makes them until a shift is asked for. The first
     * time one is, the player is started again at the same spot with the part that moves them.
     */
    private void startOverForSubtitles() {
        if (player == null) return;
        long at = Math.max(0, player.getCurrentPosition());
        keptChoices = player.getTrackSelectionParameters();
        main.removeCallbacks(saver);
        main.removeCallbacks(slowStart);
        player.release();
        player = null;
        startPlayer(at);
    }

    /** Where the sound is going now, so a delay set for headphones doesn't follow onto the TV. */
    String soundRoute() {
        if (android.os.Build.VERSION.SDK_INT < 23) return "device";
        android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) return "device";
        String best = "device";
        int rank = 0;
        for (android.media.AudioDeviceInfo d : am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType(), r = 0;
            String name = null;
            if (t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO) { r = 5; name = "bluetooth"; }
            else if (android.os.Build.VERSION.SDK_INT >= 31 && (t == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET || t == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER)) { r = 5; name = "bluetooth"; }
            else if (t == android.media.AudioDeviceInfo.TYPE_USB_DEVICE || t == android.media.AudioDeviceInfo.TYPE_USB_HEADSET) { r = 4; name = "usb"; }
            else if (t == android.media.AudioDeviceInfo.TYPE_HDMI || t == android.media.AudioDeviceInfo.TYPE_HDMI_ARC
                    || (android.os.Build.VERSION.SDK_INT >= 31 && t == android.media.AudioDeviceInfo.TYPE_HDMI_EARC)) { r = 3; name = "hdmi"; }
            else if (t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES || t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET) { r = 2; name = "wired"; }
            if (r > rank) { rank = r; best = name; }
        }
        return best;
    }

    private String delayName(int ms) {
        if (ms == 0) return getString(R.string.player_sound_in_sync);
        return getString(ms > 0 ? R.string.player_sound_late : R.string.player_sound_early, Math.abs(ms));
    }

    private void pickSoundDelay() {
        final String route = soundRoute();
        int[] all = Prefs.SOUND_DELAYS_MS;
        String[] names = new String[all.length];
        int chosen = 0;
        for (int i = 0; i < all.length; i++) { names[i] = delayName(all[i]); if (all[i] == prefs.soundDelay(route)) chosen = i; }
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(getString(R.string.player_sound_delay_for, routeName(route)))
                .setSingleChoiceItems(names, chosen, (d, which) -> {
                    prefs.setSoundDelay(route, all[which]);
                    if (decoders != null) decoders.soundDelayUs = all[which] * 1000L;
                    refreshOptions();
                    d.dismiss();
                }).show();
    }

    private String routeName(String route) {
        switch (route) {
            case "bluetooth": return getString(R.string.route_bluetooth);
            case "usb": return getString(R.string.route_usb);
            case "hdmi": return getString(R.string.route_hdmi);
            case "wired": return getString(R.string.route_wired);
            default: return getString(R.string.route_device);
        }
    }

    private String timingName(long ms) {
        if (ms == 0) return getString(R.string.player_sub_timing_none);
        String seconds = new java.text.DecimalFormat("0.##").format(Math.abs(ms) / 1000.0);
        return getString(ms > 0 ? R.string.player_sub_later : R.string.player_sub_earlier, seconds);
    }

    // Falling asleep in front of it. The timer belongs to the sitting, not the episode, so it
    // carries on counting when the next one starts.
    private static final int[] SLEEP_MINUTES = {0, 15, 30, 45, 60, 90, 120};
    private static long sleepAt;          // on the clock that keeps running while the device dozes; 0 for none
    private static boolean sleepAfterThis;
    private final Runnable goToSleep = () -> {
        clearSleep();
        if (player != null) player.pause();
        leave(RESULT_CANCELED);
    };

    private static void clearSleep() { sleepAt = 0; sleepAfterThis = false; }

    private void armSleep() {
        main.removeCallbacks(goToSleep);
        if (sleepAt > 0) main.postDelayed(goToSleep, Math.max(0, sleepAt - android.os.SystemClock.elapsedRealtime()));
    }

    private void pickSleep() {
        String[] names = new String[SLEEP_MINUTES.length + 1];
        names[0] = getString(R.string.player_off);
        for (int i = 1; i < SLEEP_MINUTES.length; i++) names[i] = getString(R.string.player_sleep_minutes, SLEEP_MINUTES[i]);
        names[SLEEP_MINUTES.length] = getString(R.string.player_sleep_end);
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.player_sleep)
                .setSingleChoiceItems(names, sleepAfterThis ? SLEEP_MINUTES.length : sleepAt > 0 ? -1 : 0, (d, which) -> {
                    clearSleep();
                    if (which == SLEEP_MINUTES.length) sleepAfterThis = true;
                    else if (which > 0) sleepAt = android.os.SystemClock.elapsedRealtime() + SLEEP_MINUTES[which] * 60_000L;
                    armSleep();
                    refreshOptions();
                    d.dismiss();
                }).show();
    }

    private String sleepName() {
        if (sleepAfterThis) return getString(R.string.player_sleep_end_short);
        if (sleepAt == 0) return getString(R.string.player_off);
        long left = Math.max(1, (sleepAt - android.os.SystemClock.elapsedRealtime() + 59_999) / 60_000);
        return getString(R.string.player_sleep_minutes, (int) left);
    }

    /** On a TV that can, runs the screen at the film's own rate. Asked once per start. */
    private boolean screenMatched;

    private void matchScreen(Tracks tracks) {
        if (screenMatched || !prefs.matchFrameRate()) return;
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_VIDEO) continue;
            for (int i = 0; i < g.length; i++) {
                float rate = g.getTrackFormat(i).frameRate;
                if (!g.isTrackSelected(i) || rate <= 0) continue;
                screenMatched = true;
                FrameRate.match(getWindow(), rate);
                return;
            }
        }
    }

    private String speedName(float speed) {
        return speed == 1f ? getString(R.string.player_speed_normal) : (speed == Math.round(speed) ? String.valueOf(Math.round(speed)) : String.valueOf(speed)) + "×";
    }

    /** A line under the loading dots for a few seconds. */
    private void say(String text, long forMs) {
        noticeUntil = android.os.SystemClock.uptimeMillis() + forMs;
        status.setTranslationY(ui.dp(44)); // under the dots, not through them
        status.setText(text);
        main.postDelayed(() -> { status.setText(""); status.setTranslationY(0); }, forMs);
    }

    // ==================================================================== player

    /** Hosts that couldn't keep up over one connection earlier in this sitting: start them on several. */
    private static final java.util.Set<String> SLOW_HOSTS = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private static final long SETTLE_MS = 8_000;
    private boolean severalConnections, hasPlayed;
    private int stalls;
    private long noticeUntil;  // a message on screen that a state change shouldn't wipe
    private long quietSince;   // the last start or seek: loading right after either isn't a stall

    /** True for a plain video file. Playlists (HLS, DASH) already arrive in pieces and are left alone. */
    private boolean plainFile() {
        return androidx.media3.common.util.Util.inferContentType(Uri.parse(url)) == C.CONTENT_TYPE_OTHER;
    }

    /**
     * Automatic mode: the film has stopped to load twice while simply playing, so one
     * connection isn't keeping up. Start again from the same moment on several.
     */
    private void noteStall() {
        if (severalConnections || oneConnection || prefs.fastBuffering() != Prefs.FAST_AUTO || !plainFile() || TorrentEngine.serves(url) || player == null) return;
        if (android.os.SystemClock.uptimeMillis() - quietSince < SETTLE_MS) return;
        if (++stalls < 2) return;
        severalConnections = true;
        String host = Uri.parse(url).getHost();
        if (host != null) SLOW_HOSTS.add(host);
        long at = Math.max(0, player.getCurrentPosition());
        main.removeCallbacks(saver);
        player.release();
        player = null;
        startPlayer(at);
        // Said under the loading dots for a few seconds, so the short restart isn't a mystery.
        say(getString(R.string.player_more_connections), 5000);
    }

    private void startPlayer(long resumeMs) {
        if (url == null) { finish(); return; }
        hasPlayed = false;
        screenMatched = false;
        armSleep();
        quietSince = android.os.SystemClock.uptimeMillis();
        main.removeCallbacks(slowStart);
        // A torrent has to find its peers before the first byte; it gets longer before the next source is tried.
        boolean torrent = TorrentEngine.serves(url);
        if (!spares.isEmpty()) main.postDelayed(slowStart, torrent ? 3 * START_PATIENCE_MS : START_PATIENCE_MS);
        if (!oneConnection && (prefs.fastBuffering() == Prefs.FAST_ALWAYS
                || (prefs.fastBuffering() == Prefs.FAST_AUTO && SLOW_HOSTS.contains(Uri.parse(url).getHost())))) severalConnections = true;
        if (torrent) severalConnections = false; // it is served from this device; more connections to it gain nothing
        // Films and shows ask as a browser (or as whatever the add-on said to), since many file hosts
        // turn anything else away; a host that refuses a browser gets the player's own name next time.
        // A channel keeps asking as before: some TV providers refuse browsers instead.
        String agent = liveKey != null ? agentGiven(Http.USER_AGENT) : Streaming.agentFor(url, headers);
        askedAsBrowser = Streaming.BROWSER.equals(agent);
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(agent)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(20_000).setReadTimeoutMs(torrent ? 100_000 : 30_000)
                .setDefaultRequestProperties(Streaming.cleanHeaders(headers));
        // Sound: the device's own decoders first; for formats it lacks (Dolby and DTS on most phones
        // and PC emulators) the bundled software decoder takes over, so a film is never silent.
        // Picture: the same order. Formats the device has no chip for are decoded in software.
        decoders = new PlayerDecoders(this, subtitleShift() != 0);
        decoders.shiftSubtitles(subtitleShift());
        decoders.soundDelayUs = prefs.soundDelay(soundRoute()) * 1000L;
        decoders.plainSound = plainSound;
        filmData = severalConnections && plainFile() ? new ParallelSource.Factory(http, Uri.parse(url), prefs.bufferConnections()) : http;
        // A video on this device (the local library) is read from storage, not fetched.
        if (url.startsWith("content:") || url.startsWith("file:")) filmData = new androidx.media3.datasource.DefaultDataSource.Factory(this);
        player = new ExoPlayer.Builder(this, decoders)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(this).setDataSourceFactory(filmData))
                .setLoadControl(loadControl())
                .build();
        player.addAnalyticsListener(new androidx.media3.exoplayer.analytics.AnalyticsListener() {
            @Override public void onAudioSessionIdChanged(androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime t, int session) { shapeSound(session); }
        });
        // Tell Android this is a film: it takes audio focus and gets the movie sound profile.
        player.setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true);
        player.setVolume(1f);
        attachVideo();
        androidx.media3.common.TrackSelectionParameters.Builder wanted = player.getTrackSelectionParameters().buildUpon()
                .setPreferredTextLanguages(prefs.subPick() == 2 ? new String[0] : languages(prefs.subtitleLanguage(), prefs.subtitleLanguage2()))
                .setPreferredAudioLanguages(languages(prefs.audioLanguage(), prefs.audioLanguage2()));
        if (prefs.preferStereo()) wanted.setMaxAudioChannelCount(2);
        // A track the film marks "default" turns on whatever its language unless the viewer said otherwise.
        if (prefs.subPick() != 0) wanted.setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT).setSelectUndeterminedTextLanguage(false);
        player.setTrackSelectionParameters(wanted.build());
        player.setSkipSilenceEnabled(prefs.skipSilence());
        // Started over for the same source: the sound and subtitles the viewer had picked stay picked.
        if (keptChoices != null) { player.setTrackSelectionParameters(keptChoices); keptChoices = null; }
        // A device often decodes more than it advertises (4K on a chip that claims 1080p).
        // Without this the player quietly drops such a picture and plays the sound alone;
        // with it the picture is tried, and only a real failure is reported.
        if (player.getTrackSelector() instanceof androidx.media3.exoplayer.trackselection.DefaultTrackSelector) {
            androidx.media3.exoplayer.trackselection.DefaultTrackSelector selector =
                    (androidx.media3.exoplayer.trackselection.DefaultTrackSelector) player.getTrackSelector();
            selector.setParameters(selector.buildUponParameters()
                    .setExceedRendererCapabilitiesIfNecessary(true)
                    .setExceedVideoConstraintsIfNecessary(true)
                    // Tunnelling hands sound and picture to the TV's own pipeline. It needs a plain surface.
                    .setTunnelingEnabled(prefs.tunneling() && !bending && !noTunnel)
                    .clearViewportSizeConstraints());
        }
        player.addListener(new Player.Listener() {
            @Override public void onVideoSizeChanged(VideoSize size) {
                if (size.width > 0 && size.height > 0) { videoAspect = size.width * size.pixelWidthHeightRatio / size.height; fitVideo(); refreshOptions(); }
            }
            @Override public void onCues(CueGroup cues) {
                StringBuilder text = new StringBuilder();
                for (Cue c : cues.cues) if (c.text != null) {
                    CharSequence line = prefs.subStripNotes() ? withoutNotes(c.text) : c.text;
                    if (line.length() == 0) continue;
                    if (text.length() > 0) text.append('\n');
                    text.append(line);
                }
                captions.setText(text);
                captions.setVisibility(text.length() == 0 ? View.INVISIBLE : (videoFrame == null ? View.VISIBLE : View.INVISIBLE));
            }
            @Override public void onPositionDiscontinuity(Player.PositionInfo from, Player.PositionInfo to, int reason) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) quietSince = android.os.SystemClock.uptimeMillis();
            }
            @Override public void onRenderedFirstFrame() {
                dropCover();
                // It's playing. The other links have a minute left to be useful, then they're forgotten.
                main.removeCallbacks(forgetSpares);
                main.postDelayed(forgetSpares, KEEP_SPARES_MS);
            }
            @Override public void onPlaybackStateChanged(int state) {
                if (android.os.SystemClock.uptimeMillis() >= noticeUntil) status.setText("");
                buffering.setVisibility(state == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                if (state == Player.STATE_READY) {
                    if (tooShortToBeIt()) { nextSource(); return; }
                    hasPlayed = true;
                    main.removeCallbacks(slowStart);
                    cards.onStarted();
                }
                if (state == Player.STATE_BUFFERING && hasPlayed && player != null && player.getPlayWhenReady()) noteStall();
                if (state == Player.STATE_ENDED) {
                    // The show caught up on is over: the channel carries on as it is now.
                    if (past != null) { Iptv.Channel c = Iptv.of(PlayerActivity.this).channel(liveKey); main.post(() -> { if (!isFinishing() && past != null) tune(c); }); return; }
                    markFinished();
                    boolean bedtime = sleepAfterThis;
                    if (bedtime) clearSleep();
                    if (nextEpisode != null && !bedtime) { nextByItself = true; leave(RESULT_NEXT); } else finish();
                }
            }
            @Override public void onIsPlayingChanged(boolean playing) {
                playButton.setText(playing ? "❚❚" : "▶");
                if (heldStill()) pausedAt = android.os.SystemClock.uptimeMillis();
                pauseCard(heldStill());
                if (playing) {
                    Lights.of(PlayerActivity.this).playing(lightsArt);
                    HomeAssistant.of(PlayerActivity.this).playing(nowPlaying());
                } else if (player != null && player.getPlaybackState() != Player.STATE_ENDED && !isFinishing()) {
                    Lights.of(PlayerActivity.this).paused();
                    HomeAssistant.of(PlayerActivity.this).paused(nowPlaying());
                }
                if (live != null) { live.playingChanged(); if (bar.getVisibility() == View.VISIBLE) keepBar(); }
                else if (!playing) { saveProgress(); showBar(); } else keepBar();
            }
            @Override public void onTracksChanged(androidx.media3.common.Tracks tracks) {
                refreshOptions();
                // Sound that exists but can't be decoded here would otherwise just be silence. Say so.
                boolean hasAudio = false, playable = false;
                for (androidx.media3.common.Tracks.Group g : tracks.getGroups()) {
                    if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
                    hasAudio = true;
                    playable |= g.isSupported();
                }
                if (hasAudio && !playable) {
                    // Without the Extra formats plug-in, that is what would play it.
                    boolean plugin = !Plugins.has(PlayerActivity.this, Plugins.FORMATS);
                    status.setText(plugin ? R.string.player_no_sound_plugin : R.string.player_no_sound_format);
                    main.postDelayed(() -> status.setText(""), plugin ? 15000 : 8000);
                }
                // The same for the picture: a film with sound and a black screen needs explaining.
                String unplayed = null;
                boolean hasVideo = false, showing = false;
                for (androidx.media3.common.Tracks.Group g : tracks.getGroups()) {
                    if (g.getType() != C.TRACK_TYPE_VIDEO) continue;
                    hasVideo = true;
                    showing |= g.isSelected();
                    if (unplayed == null && g.length > 0) unplayed = describeVideo(g.getTrackFormat(0));
                }
                if (hasVideo && !showing && !toldNoPicture) { toldNoPicture = true; noPicture(unplayed); }
                matchScreen(tracks);
                if (live != null) live.playingChanged();
            }
            @Override public void onPlayerError(PlaybackException e) { failed(e); }
        });
        buffering.setVisibility(View.VISIBLE);
        // Subtitles from add-ons are fetched first (a few seconds at most), then playback starts.
        // The player can be started over (another source, more connections, Plex converting the file).
        // Only the latest start may set things going; an earlier one's subtitles arriving late are dropped.
        final int thisStart = ++starts;
        new Thread(() -> {
            // Asked once per film: a retry or the next source uses the same list.
            List<Addons.Subtitle> subs = knownSubtitles;
            if (subs == null) {
                // The film waits a few seconds for subtitle add-ons, not for the slowest of them.
                subs = id == null ? new ArrayList<>() : Addons.of(this).subtitles(type, episodeId != null ? episodeId : id, SUBTITLE_WAIT_MS);
                if (!subs.isEmpty()) knownSubtitles = subs; // empty may only mean late: ask again on the next start
            }
            final List<Addons.Subtitle> found = subs;
            main.post(() -> {
                if (isFinishing() || player == null || thisStart != starts) return;
                List<Addons.Subtitle> subsHere = found;
                androidx.media3.common.MediaItem.Builder item = new androidx.media3.common.MediaItem.Builder().setUri(Uri.parse(url));
                // A playlist whose address doesn't say so (no ".m3u8") is named here, or the player reads it as a file and fails.
                String kind = streamKind != null ? streamKind : Streaming.kindOf(url, null);
                if (kind != null) item.setMimeType(kind);
                List<SubtitleConfiguration> configs = new ArrayList<>();
                List<String> subtitleAddresses = new ArrayList<>();
                for (Addons.Subtitle s : subsHere.subList(0, Math.min(subsHere.size(), 40))) {
                    subtitleAddresses.add(Uri.parse(s.url).toString());
                    configs.add(new SubtitleConfiguration.Builder(Uri.parse(s.url))
                            .setMimeType(subtitleMime(s.url)).setLanguage(s.lang).setLabel(language(s.lang) + " · " + s.addon)
                            .setId(s.id).build());
                }
                item.setSubtitleConfigurations(configs);
                // Subtitles go through their own door: fetched with nothing of the film's headers, and a
                // missing one becomes an empty subtitle rather than a film that won't play.
                DataSource.Factory data = subtitleAddresses.isEmpty() ? filmData : new Streaming.Subtitles(filmData, subtitleAddresses);
                player.setMediaSource(new DefaultMediaSourceFactory(this).setDataSourceFactory(data)
                        .setLoadErrorHandlingPolicy(new Streaming.Patience()).createMediaSource(item.build()), Math.max(0, resumeMs));
                player.prepare();
                player.play();
                // One clock and one saver, however many times the player has been started over.
                main.removeCallbacks(tick);
                main.removeCallbacks(saver);
                main.post(tick);
                main.postDelayed(saver, SAVE_EVERY_MS);
            });
        }, "phonetv-subtitles").start();
        // A channel says what it is on the banner, as a TV does; anything else shows its controls.
        if (live != null) live.tuned(); else showBar();
    }

    private static String subtitleMime(String url) {
        String u = url.toLowerCase(Locale.ROOT);
        if (u.contains(".vtt")) return MimeTypes.TEXT_VTT;
        if (u.contains(".ass") || u.contains(".ssa")) return MimeTypes.TEXT_SSA;
        if (u.contains(".ttml") || u.contains(".dfxp")) return MimeTypes.APPLICATION_TTML;
        return MimeTypes.APPLICATION_SUBRIP; // what subtitle add-ons almost always serve, often without an extension
    }

    private boolean toldNoPicture;

    /** "4K HDR (Dolby Vision)", "4K (HEVC)": the picture format in the words on the box. */
    private static String describeVideo(androidx.media3.common.Format f) {
        String mime = f.sampleMimeType == null ? "" : f.sampleMimeType;
        String codec = mime.contains("dolby-vision") ? "Dolby Vision" : mime.contains("hevc") ? "HEVC" : mime.contains("av01") ? "AV1"
                : mime.contains("avc") ? "H.264" : mime.contains("vp9") ? "VP9" : mime.replace("video/", "");
        String size = f.height >= 2000 || f.width >= 3800 ? "4K" : f.height >= 1000 ? "1080p" : f.height > 0 ? f.height + "p" : "";
        boolean hdr = f.colorInfo != null && (f.colorInfo.colorTransfer == C.COLOR_TRANSFER_ST2084 || f.colorInfo.colorTransfer == C.COLOR_TRANSFER_HLG);
        return (size + (hdr && !mime.contains("dolby-vision") ? " HDR" : "") + " (" + codec + ")").trim();
    }

    /** The sound is playing but this device has no way to show the picture: say which format, and offer the way out. */
    private void noPicture(String format) {
        if (isFinishing()) return;
        if (nextSource()) return; // sound without a picture isn't what "play it for me" meant
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.player_no_picture)
                .setMessage(getString(R.string.player_no_picture_body, format == null || format.isEmpty() ? "?" : format))
                .setPositiveButton(plex != null ? R.string.player_open_plex : R.string.player_try_other, (d, w) -> leave(RESULT_OTHER_SOURCE))
                .setNeutralButton(R.string.player_open_elsewhere, (d, w) -> openElsewhere())
                .setNegativeButton(R.string.player_keep_listening, null)
                .show();
    }

    // ------------------------------------------------------------ the next source

    private final java.util.ArrayDeque<Bundle> spares = new java.util.ArrayDeque<>();
    /** How long the other links are kept once a source is showing. They live in memory only and are never written to the device. */
    private static final long KEEP_SPARES_MS = 60_000;
    /** A "film" shorter than this is a placeholder (a host's "file removed" clip, a sample), not the film. */
    private static final long TOO_SHORT_MS = 5 * 60_000;
    private final Runnable forgetSpares = () -> { spares.clear(); refreshSourceLine(); };

    /** True when what has loaded is a few minutes long and there is another source to try instead. */
    private boolean tooShortToBeIt() {
        if (plex != null || spares.isEmpty() || player == null) return false;
        long length = player.getDuration();
        if (length == C.TIME_UNSET || length <= 0 || length >= TOO_SHORT_MS) return false;
        say(getString(R.string.player_too_short), 5000);
        return true;
    }

    private void refreshSourceLine() {
        if (sourceLine != null) sourceLine.setText(TextUtils.join("  ·  ", nonEmpty(label, addon)));
    }
    private int sourceNumber = 1, sourceCount = 1;
    private TextView sourceLine;
    /** A source that hasn't shown a frame after this long is treated as dead, when there's another to try. */
    private static final long START_PATIENCE_MS = 30_000;
    private final Runnable slowStart = () -> { if (!hasPlayed) nextSource(); };

    /**
     * "Play the first source" picked this one, and it didn't play. The viewer asked not to be
     * shown a list, so don't hand them an error either: move on to the next source, from the
     * same moment, and say so in a line under the loading dots.
     *
     * @return false when there is nothing left to try (or this isn't an auto-played film)
     */
    private boolean nextSource() {
        if (plex != null || spares.isEmpty() || isFinishing()) return false;
        Bundle next = spares.poll();
        long at = player == null ? 0 : Math.max(0, player.getCurrentPosition());
        if (at == 0) at = getIntent().getLongExtra(X_RESUME, 0);
        url = next.getString(X_URL);
        addon = nz(next.getString(X_ADDON));
        headers.clear();
        Bundle h = next.getBundle(X_HEADERS);
        if (h != null) for (String k : h.keySet()) headers.put(k, h.getString(k));
        url = Streaming.withoutLogin(url, headers);
        sourceNumber++;
        // A new source starts with a clean slate: what was learned about the last one doesn't carry over.
        // (What was learned about this device, its sound and its tunnelling, does.)
        streamKind = null;
        askedKind = false;
        freshLinkAsked = false;
        oneConnection = false;
        againForThisSource = 0;
        engineTried = false;
        severalConnections = false;
        stalls = 0;
        toldNoPicture = false;
        main.removeCallbacks(saver);
        main.removeCallbacks(slowStart);
        main.removeCallbacks(forgetSpares);
        if (player != null) { player.release(); player = null; }
        refreshSourceLine();
        startPlayer(at);
        say(getString(R.string.player_next_source, sourceNumber, sourceCount), 6000);
        return true;
    }

    private void failed(PlaybackException e) {
        if (plex != null && !triedPlexFallback && plex.getString("fallback") != null) {
            // The file itself wouldn't play here (a codec this device lacks, usually): let the server convert it.
            triedPlexFallback = true;
            long at = player == null ? 0 : Math.max(0, player.getCurrentPosition());
            if (at == 0) at = getIntent().getLongExtra(X_RESUME, 0);
            url = plex.getString("fallback");
            main.removeCallbacks(saver);
            if (player != null) { player.release(); player = null; }
            startPlayer(at);
            return;
        }
        if (recover(e)) return;
        if (toSecondEngine(e)) return;
        if (nextSource()) return;
        giveUp(e);
    }

    /** Nothing more to try: says so, with the ways on from here. */
    private void giveUp(PlaybackException e) {
        main.removeCallbacks(slowStart);
        saveProgress();
        buffering.setVisibility(View.GONE);
        if (liveKey != null) { channelFailed(e); return; }
        String why = e.getErrorCodeName().replace("ERROR_CODE_", "").replace('_', ' ').toLowerCase(Locale.ROOT);
        String body = getString(R.string.player_failed_body, why);
        if (engineTried) body += "\n\n" + getString(R.string.engine_failed_too);
        else if (engineCouldRead(e) && Plugins.madeFor(Plugins.ENGINE) && !Plugins.has(this, Plugins.ENGINE)) body += "\n\n" + getString(R.string.engine_might);
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(R.string.player_failed)
                .setMessage(body)
                .setPositiveButton(plex != null ? R.string.player_open_plex : R.string.player_try_other, (d, w) -> leave(RESULT_OTHER_SOURCE))
                .setNeutralButton(R.string.player_open_elsewhere, (d, w) -> openElsewhere())
                .setNegativeButton(R.string.player_close, (d, w) -> finish())
                .setOnCancelListener(d -> finish())
                .show();
    }

    // ------------------------------------------------------------ getting a failed stream going again

    /** The part of the film's data that comes from its own server (one connection or several). */
    private DataSource.Factory filmData;
    /** Subtitles the add-ons offered for this film, asked once. */
    private volatile List<Addons.Subtitle> knownSubtitles;
    /** What the stream turned out to be when its address didn't say (a playlist), once asked. */
    private String streamKind;
    private boolean askedAsBrowser, askedKind, plainSound, noTunnel, freshLinkAsked, oneConnection;
    /** Times this same source has been started again after a passing failure. */
    private int againForThisSource;
    private static final long AGAIN_AFTER_MS = 1_500;
    /** How long a film's start waits for the subtitle add-ons. What comes later is there the next time. */
    private static final long SUBTITLE_WAIT_MS = 5_000;

    /** The User-Agent the add-on or playlist gave, else this. */
    private String agentGiven(String otherwise) {
        for (Map.Entry<String, String> h : headers.entrySet()) {
            if ("user-agent".equalsIgnoreCase(h.getKey()) && h.getValue() != null && !h.getValue().trim().isEmpty()) return h.getValue().trim();
        }
        return otherwise;
    }

    /**
     * Before giving up on a source, the things that fix it without another source: as a TV box
     * would, rather than as a web page would.
     *
     * - The server turned away a browser: ask again as the player.
     * - The player couldn't tell what the stream was: ask the server, and start again knowing.
     * - The TV or receiver refused sound passed through to it: decode it here instead.
     * - A decoder wouldn't start with tunnelling on: start again without it.
     * - A live stream fell behind its window: jump to now.
     * - The network or a busy server: the same link again, from the same moment, a few times.
     *
     * @return true when something is being tried
     */
    private boolean recover(PlaybackException e) {
        if (isFinishing()) return false;
        long at = player == null ? 0 : Math.max(0, player.getCurrentPosition());
        if (at == 0 && !hasPlayed) at = getIntent().getLongExtra(X_RESUME, 0);
        final long from = liveKey != null ? 0 : at;
        int status = Streaming.httpStatus(e);
        if (liveKey == null && askedAsBrowser && Streaming.REFUSES_BROWSER.contains(status) && Streaming.preferPlayerName(url)) {
            again(from);
            return true;
        }
        // The download service's link for this torrent has gone stale (they expire): ask the service for a fresh one.
        if (Debrid.gated(url) && (status == 401 || status == 403 || status == 404 || status == 410) && !freshLinkAsked) {
            freshLinkAsked = true;
            Debrid.forget();
            again(from);
            return true;
        }
        // Several connections at once and the host objected: back to one, from the same moment.
        if (severalConnections && e.errorCode / 1000 == 2) {
            severalConnections = false;
            oneConnection = true;
            String host = Uri.parse(url).getHost();
            if (host != null) SLOW_HOSTS.remove(host);
            again(from);
            return true;
        }
        if (Streaming.unreadable(e) && !askedKind) {
            askedKind = true;
            final String link = url;
            final Map<String, String> asked = new HashMap<>(headers);
            new Thread(() -> {
                String kind = Streaming.ask(link, asked);
                main.post(() -> {
                    if (isFinishing() || !link.equals(url)) return;
                    if (kind != null && !kind.equals(streamKind)) { streamKind = kind; again(from); }
                    else failed(e); // the rest of the ladder, then the next source, then the message
                });
            }, "phonetv-stream-kind").start();
            return true;
        }
        if (Streaming.soundOutput(e) && !plainSound) {
            plainSound = true;
            again(from);
            return true;
        }
        if (Streaming.decoderStart(e) && prefs.tunneling() && !noTunnel) {
            noTunnel = true;
            again(from);
            return true;
        }
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && player != null) {
            player.seekToDefaultPosition();
            player.prepare();
            return true;
        }
        // A film that was playing gets more patience than one that never started (the next source is waiting for that one).
        if (Streaming.worthAnotherGo(e) && againForThisSource < (hasPlayed ? 3 : 1)) {
            againForThisSource++;
            buffering.setVisibility(View.VISIBLE);
            main.postDelayed(() -> { if (!isFinishing()) again(from); }, AGAIN_AFTER_MS);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------ the second engine

    private static final int ENGINE_REQUEST = 41;
    /** The second engine has had this source (whatever it made of it). */
    private boolean engineTried;
    /** What the usual player said, kept for the message if the second engine can't play it either. */
    private PlaybackException beforeEngine;

    /** A failure that's about the file itself (its container, codec or sound), which mpv reads differently. */
    private static boolean engineCouldRead(PlaybackException e) {
        int kind = e.errorCode / 1000;
        return kind == 3 || kind == 4 || kind == 5 || Streaming.unreadable(e);
    }

    /**
     * Hands the film to the second engine (when it's installed and the viewer leaves it on),
     * from the same moment, with the same link and headers. Its result comes back to
     * {@link #onActivityResult}: played, left, or no better, in which case the next source.
     */
    private boolean toSecondEngine(PlaybackException e) {
        if (engineTried || liveKey != null || plex != null || isFinishing() || !prefs.secondEngine()
                || !engineCouldRead(e) || !Plugins.has(this, Plugins.ENGINE)) return false;
        engineTried = true;
        beforeEngine = e;
        long at = player == null ? 0 : Math.max(0, player.getCurrentPosition());
        if (at == 0 && !hasPlayed) at = getIntent().getLongExtra(X_RESUME, 0);
        main.removeCallbacks(saver);
        main.removeCallbacks(slowStart);
        main.removeCallbacks(tick);
        saveProgress();
        if (player != null) { player.release(); player = null; }
        Bundle h = new Bundle();
        for (Map.Entry<String, String> one : headers.entrySet()) h.putString(one.getKey(), one.getValue());
        ArrayList<String> subs = new ArrayList<>();
        List<Addons.Subtitle> known = knownSubtitles;
        if (known != null) for (Addons.Subtitle sub : known) subs.add(sub.url);
        Intent go = new Intent(this, EnginePlayer.class)
                .putExtra(X_URL, url).putExtra(X_HEADERS, h).putExtra(X_RESUME, at)
                .putExtra(X_ID, id).putExtra(X_TYPE, type).putExtra(X_EPISODE, episodeId)
                .putExtra(X_TITLE, title).putExtra(X_LABEL, label).putExtra(X_ADDON, addon)
                .putExtra(X_POSTER, getIntent().getStringExtra(X_POSTER))
                .putExtra(X_BACKDROP, getIntent().getStringExtra(X_BACKDROP))
                .putExtra(X_LOGO, getIntent().getStringExtra(X_LOGO))
                .putStringArrayListExtra(EnginePlayer.X_SUBTITLES, subs);
        say(getString(R.string.engine_trying), 3000);
        try {
            startActivityForResult(go, ENGINE_REQUEST);
        } catch (RuntimeException notThere) {
            return false;
        }
        return true;
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != ENGINE_REQUEST) return;
        if (result == EnginePlayer.RESULT_ENDED) {
            markFinished();
            boolean bedtime = sleepAfterThis;
            if (bedtime) clearSleep();
            if (nextEpisode != null && !bedtime) { nextByItself = true; leave(RESULT_NEXT); } else finish();
        } else if (result == EnginePlayer.RESULT_FAILED) {
            if (nextSource()) return;
            giveUp(beforeEngine);
        } else {
            leave(RESULT_CANCELED); // watched with the engine, and left
        }
    }

    /** This same source started over from a moment, keeping the sound and subtitles chosen. */
    private void again(long fromMs) {
        main.removeCallbacks(saver);
        main.removeCallbacks(slowStart);
        if (player != null) {
            keptChoices = player.getTrackSelectionParameters();
            player.release();
            player = null;
        }
        startPlayer(fromMs);
    }

    /** Hands the same stream to another installed player (VLC, MX Player, Just Player…). */
    private void openElsewhere() {
        Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*")
                .putExtra("title", title).putExtra("position", (int) (player == null ? 0 : player.getCurrentPosition()));
        if (!headers.isEmpty()) view.putExtra("headers", toHeaderArray());
        try { startActivity(Intent.createChooser(view, getString(R.string.player_open_elsewhere))); }
        catch (android.content.ActivityNotFoundException ignored) { /* nothing else can play video */ }
        finish();
    }

    private String[] toHeaderArray() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> e : headers.entrySet()) { out.add(e.getKey()); out.add(e.getValue()); }
        return out.toArray(new String[0]);
    }

    private void pickTrack(int trackType) {
        if (player == null) return;
        List<String> labels = new ArrayList<>();
        List<Runnable> picks = new ArrayList<>();
        if (trackType == C.TRACK_TYPE_TEXT) {
            labels.add(getString(R.string.player_off));
            picks.add(() -> player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()));
        }
        int chosen = trackType == C.TRACK_TYPE_TEXT && player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) ? 0 : -1;
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != trackType) continue;
            TrackGroup group = g.getMediaTrackGroup();
            for (int i = 0; i < group.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                Format f = group.getFormat(i);
                if (g.isTrackSelected(i) && chosen < 0) chosen = labels.size();
                labels.add(trackName(f, trackType));
                final int index = i;
                picks.add(() -> player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                        .setTrackTypeDisabled(trackType, false)
                        .setOverrideForType(new TrackSelectionOverride(group, index)).build()));
            }
        }
        // With the viewer's own AI key in Settings, subtitles from an add-on can be put into their language.
        final Prefs prefs = new Prefs(this);
        final List<Addons.Subtitle> known = knownSubtitles;
        if (trackType == C.TRACK_TYPE_TEXT && !prefs.aiKey().isEmpty() && known != null && !known.isEmpty() && !translating) {
            labels.add(getString(R.string.sub_translate, language(prefs.subtitleLanguage())));
            picks.add(() -> translateSubtitles(prefs, known));
        }
        if (labels.isEmpty() || (trackType == C.TRACK_TYPE_TEXT && labels.size() == 1)) {
            status.setText(trackType == C.TRACK_TYPE_TEXT ? R.string.player_no_subtitles : R.string.player_no_audio);
            main.postDelayed(() -> status.setText(""), 2500);
            return;
        }
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(trackType == C.TRACK_TYPE_TEXT ? R.string.player_subtitles : R.string.player_audio)
                .setSingleChoiceItems(labels.toArray(new String[0]), Math.max(0, chosen), (d, which) -> { picks.get(which).run(); d.dismiss(); })
                .show();
    }

    private volatile boolean translating;

    /**
     * Translates one of the add-on subtitles into the viewer's language and switches to it. The
     * film keeps playing meanwhile; when the translation is ready the player is started again at
     * the same spot with the new subtitle in its list.
     */
    private void translateSubtitles(final Prefs prefs, final List<Addons.Subtitle> known) {
        final String to = prefs.subtitleLanguage();
        // English is what services translate from best; failing that, whatever comes first that isn't already the language wanted.
        Addons.Subtitle from = null;
        for (Addons.Subtitle s : known) if (s.lang != null && s.lang.toLowerCase(Locale.ROOT).startsWith("en") && !"AI".equals(s.addon)) { from = s; break; }
        if (from == null) for (Addons.Subtitle s : known) if (!"AI".equals(s.addon) && (s.lang == null || !s.lang.toLowerCase(Locale.ROOT).startsWith(to))) { from = s; break; }
        if (from == null) { status.setText(R.string.sub_translate_none); main.postDelayed(() -> status.setText(""), 3000); return; }
        final Addons.Subtitle source = from;
        translating = true;
        status.setText(getString(R.string.sub_translate_progress, 0));
        new Thread(() -> {
            String problem = null;
            byte[] made = null;
            try {
                byte[] raw = Streaming.Subtitles.fetch(source.url);
                List<SubTranslate.Cue> cues = SubTranslate.parse(new String(raw, java.nio.charset.StandardCharsets.UTF_8));
                if (cues.isEmpty()) problem = getString(R.string.sub_translate_unreadable);
                else {
                    SubTranslate.translate(cues, java.util.Locale.forLanguageTag(to).getDisplayLanguage(java.util.Locale.ENGLISH), prefs.aiBase(), prefs.aiKey(), prefs.aiModel(),
                            (done, of) -> main.post(() -> { if (!isFinishing()) status.setText(getString(R.string.sub_translate_progress, done * 100 / Math.max(1, of))); }));
                    made = SubTranslate.toVtt(cues).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                }
            } catch (java.io.IOException | RuntimeException e) {
                problem = e.getMessage() == null ? CatalogRepository.describe(e) : e.getMessage();
            }
            final String p = problem;
            final byte[] vtt = made;
            main.post(() -> {
                translating = false;
                if (isFinishing() || player == null) return;
                if (p != null) { status.setText(getString(R.string.sub_translate_failed, p)); main.postDelayed(() -> status.setText(""), 6000); return; }
                Addons.Subtitle done = new Addons.Subtitle();
                done.id = "ai-" + to + "-" + Integer.toHexString(source.url.hashCode());
                done.url = "https://translated.phonetv.invalid/" + done.id + ".vtt";
                done.lang = to;
                done.addon = "AI";
                Streaming.Subtitles.keep(done.url, vtt);
                List<Addons.Subtitle> list = new ArrayList<>();
                list.add(done); // first, so it is inside the forty the player takes
                for (Addons.Subtitle s : known) if (!done.id.equals(s.id)) list.add(s);
                knownSubtitles = list;
                status.setText("");
                startOverForSubtitles();
                // The new one is the first in the viewer's language, which is what the player picks by itself.
                if (player != null) player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).clearOverridesOfType(C.TRACK_TYPE_TEXT).setPreferredTextLanguage(to).build());
            });
        }, "phonetv-sub-translate").start();
    }

    private String trackName(Format f, int trackType) {
        List<String> parts = new ArrayList<>();
        if (f.label != null && !f.label.isEmpty()) parts.add(f.label);
        else if (f.language != null && !"und".equals(f.language)) parts.add(language(f.language));
        if (trackType == C.TRACK_TYPE_AUDIO) {
            if (f.channelCount > 0) parts.add(f.channelCount >= 6 ? (f.channelCount - 1) + ".1" : f.channelCount == 2 ? "Stereo" : f.channelCount + " ch");
            if (f.sampleMimeType != null) parts.add(codec(f.sampleMimeType));
        }
        return parts.isEmpty() ? getString(R.string.player_track_unnamed) : TextUtils.join(" · ", parts);
    }

    private static String codec(String mime) {
        switch (mime) {
            case MimeTypes.AUDIO_AC3: return "Dolby Digital";
            case MimeTypes.AUDIO_E_AC3: case MimeTypes.AUDIO_E_AC3_JOC: return "Dolby Digital Plus";
            case MimeTypes.AUDIO_DTS: case MimeTypes.AUDIO_DTS_HD: return "DTS";
            case MimeTypes.AUDIO_TRUEHD: return "TrueHD";
            case MimeTypes.AUDIO_AAC: return "AAC";
            case MimeTypes.AUDIO_OPUS: return "Opus";
            default: return mime.substring(mime.indexOf('/') + 1).toUpperCase(Locale.ROOT);
        }
    }

    private static String language(String code) {
        if (code == null || code.isEmpty()) return "";
        String name = Locale.forLanguageTag(code).getDisplayLanguage();
        return name.isEmpty() || name.equalsIgnoreCase(code) ? code : name;
    }

    // ================================================================== progress

    private void saveProgress() {
        if (player != null && plex != null) { reportToPlex(isFinishing() ? "stopped" : player.isPlaying() ? "playing" : "paused"); return; }
        if (player == null || id == null) return;
        long duration = player.getDuration(), position = player.getCurrentPosition();
        if (duration <= 0 || duration == C.TIME_UNSET) return;
        if (position / (float) duration >= Progress.DONE) { markFinished(); return; }
        if (position < 30_000) return; // a peek isn't worth a Continue watching card
        Progress.Entry e = new Progress.Entry();
        e.id = id;
        e.type = type;
        e.episodeId = episodeId == null ? "" : episodeId;
        e.title = title;
        e.episodeLabel = label;
        e.posterRef = nz(getIntent().getStringExtra(X_POSTER));
        e.backdropRef = nz(getIntent().getStringExtra(X_BACKDROP));
        e.logoRef = nz(getIntent().getStringExtra(X_LOGO));
        e.url = url;
        e.addon = addon;
        e.headers.putAll(headers);
        e.positionMs = position;
        e.durationMs = duration;
        Progress.of(this).update(e);
    }

    /** Plex keeps its own Continue Watching: tell the server where this got to. */
    private void reportToPlex(String state) {
        long duration = player.getDuration(), position = player.getCurrentPosition();
        if (duration <= 0 || duration == C.TIME_UNSET) return;
        if (position / (float) duration >= Progress.DONE) { markFinished(); return; }
        final Bundle p = plex;
        new Thread(() -> PlexClient.report(p.getString("base"), p.getString("token"), p.getString("client"), p.getString("key"), state, position, duration),
                "phonetv-plex-progress").start();
    }

    /**
     * Puts what is playing in the history, once. It used to go in only when the end was
     * reached, so an episode joined part-way on a channel, or anything stopped before its
     * credits, was never there, while a title handed to another app went in the moment it opened.
     */
    private void noteInHistory() {
        if (inHistory || plex != null || id == null) return;
        inHistory = true;
        Library.of(this).watched(MediaItem.catalog(id, type, title, ""), Library.episodeLabel(episodeId), getString(R.string.player_name));
    }

    /** Past 90 %: watched. A movie leaves Continue watching; a show stays as "next episode". */
    private void markFinished() {
        if (plex != null && !finishedMarked) {
            finishedMarked = true;
            final Bundle p = plex;
            new Thread(() -> PlexClient.markWatched(p.getString("base"), p.getString("token"), p.getString("client"), p.getString("key")), "phonetv-plex-watched").start();
            return;
        }
        if (finishedMarked || id == null) return;
        finishedMarked = true;
        noteInHistory();
        if (liveKey == null) TraktSend.watched(this, id, type, episodeId); // watched to the end: Trakt hears of it too
        Progress progress = Progress.of(this);
        if (episodeId == null) { progress.remove(id); return; }
        Progress.Entry e = new Progress.Entry();
        e.id = id;
        e.type = type;
        e.episodeId = episodeId;
        e.title = title;
        e.episodeLabel = label;
        e.posterRef = nz(getIntent().getStringExtra(X_POSTER));
        e.backdropRef = nz(getIntent().getStringExtra(X_BACKDROP));
        e.logoRef = nz(getIntent().getStringExtra(X_LOGO));
        e.positionMs = 1;
        e.durationMs = 1; // finished: the home screen offers the next episode
        progress.update(e);
    }

    // ==================================================================== remote

    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) {
        // A stick pushed while "Skip intro" waits: that's an answer too, and the button goes.
        if (cards != null && (e.getSource() & android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK
                && (Math.abs(e.getAxisValue(android.view.MotionEvent.AXIS_X)) > 0.5f || Math.abs(e.getAxisValue(android.view.MotionEvent.AXIS_Y)) > 0.5f
                || Math.abs(e.getAxisValue(android.view.MotionEvent.AXIS_HAT_X)) > 0.5f || Math.abs(e.getAxisValue(android.view.MotionEvent.AXIS_HAT_Y)) > 0.5f)) {
            cards.waveSkipAway();
        }
        return super.dispatchGenericMotionEvent(e);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        e = Pad.asRemote(e);
        int code = e.getKeyCode();
        if (isFinishing()) {
            // Closing already, on the first Back: a second one that lands here still means For you.
            boolean back = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_BUTTON_B;
            if (back && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0
                    && android.os.SystemClock.uptimeMillis() - HomeActivity.lastBackAt < HomeActivity.TWICE_MS) {
                HomeActivity.homeOnReturn = true;
                HomeActivity.lastBackAt = HomeActivity.NEVER;
            }
            return true;
        }
        boolean barUp = bar.getVisibility() == View.VISIBLE;
        if (e.getAction() == KeyEvent.ACTION_UP && live != null && live.onKeyUp(e)) return true;
        if (e.getAction() != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(e);
        if (code != KeyEvent.KEYCODE_BACK) remote = true;
        if (keepCard != null && keepCard.showing() && !barUp && (live == null || !live.showing()) && keepCard.onKey(code)) return true;
        if (live != null && !barUp) {
            int used = live.onKey(e);
            if (used == LiveControls.USED) return true;
            if (used == LiveControls.FOR_VIEWS) return super.dispatchKeyEvent(e);
        }
        // A channel has nothing to suggest: Down on its buttons is just Down.
        // With the buttons on two lines, Down goes to the second line first; only from the last line does it open the suggestions.
        View held = root.findFocus();
        if (barUp && held != null && held.getParent() == buttons) {
            View next = code == KeyEvent.KEYCODE_DPAD_DOWN ? buttons.below(held) : code == KeyEvent.KEYCODE_DPAD_UP ? buttons.above(held) : null;
            if (next != null) { next.requestFocus(); keepBar(); return true; }
        }
        if (live == null && e.getRepeatCount() == 0 && cards.onKey(code, barUp, !seek.isFocused() && buttons.onLastLine(held))) return true;
        switch (code) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_SPACE: togglePlay(); showBar(); return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY: if (player != null) player.play(); return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE: if (player != null) player.pause(); return true;
            // Every way of saying back or forward does what −10 and +30 do: remotes, keyboards, controllers.
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: case KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD: case KeyEvent.KEYCODE_FORWARD:
            case KeyEvent.KEYCODE_BUTTON_R1: case KeyEvent.KEYCODE_BUTTON_R2:
                seekBy(3 * SEEK_MS); showBar(); return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND: case KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD:
            case KeyEvent.KEYCODE_BUTTON_L1: case KeyEvent.KEYCODE_BUTTON_L2:
                seekBy(-SEEK_MS); showBar(); return true;
            case KeyEvent.KEYCODE_BOOKMARK: if (sceneTitle() != null) saveScene(); return true;
            case KeyEvent.KEYCODE_CHANNEL_UP: case KeyEvent.KEYCODE_PAGE_UP: if (liveKey != null) { stepChannel(-1); return true; } break;
            case KeyEvent.KEYCODE_CHANNEL_DOWN: case KeyEvent.KEYCODE_PAGE_DOWN: if (liveKey != null) { stepChannel(1); return true; } break;
            case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE: case KeyEvent.KEYCODE_BUTTON_B:
                if (e.getRepeatCount() > 0) return true;
                long now = android.os.SystemClock.uptimeMillis();
                boolean twice = now - HomeActivity.lastBackAt < HomeActivity.TWICE_MS;
                HomeActivity.lastBackAt = now;
                if (twice) { leave(RESULT_HOME); return true; }
                if (barUp) { hideBar(); return true; }
                // Closed on the press itself, not when it's let go: the sooner this screen is gone,
                // the more likely a quick second Back reaches the home screen.
                finish();
                return true;
            default: break;
        }
        // The bar is up but nothing on it has the remote yet: the arrows go to the time bar, and move the film.
        if (barUp && liveKey == null && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)
                && (getCurrentFocus() == null || getCurrentFocus() == root) && seek.requestFocus()) { /* falls to the time bar below */ }
        // On the time bar the arrows step as the buttons do, not by a hundredth of the film.
        if (seek.isFocused() && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            // Held down, the steps grow, so a long way through a film is a short hold.
            long step = e.getRepeatCount() > 20 ? 4 : e.getRepeatCount() > 8 ? 2 : 1;
            seekBy(code == KeyEvent.KEYCODE_DPAD_LEFT ? -SEEK_MS * step : 3 * SEEK_MS * step);
            keepBar();
            return true;
        }
        if (seek.isFocused() && code == KeyEvent.KEYCODE_DPAD_DOWN) { playButton.requestFocus(); keepBar(); return true; }
        // A game controller's A presses what is under the remote, as OK does.
        if (code == KeyEvent.KEYCODE_BUTTON_A && barUp && !seek.isFocused()) {
            View under = root.findFocus();
            if (under != null && under.isClickable()) { under.performClick(); keepBar(); return true; }
        }
        if (seek.isFocused() && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
                || code == KeyEvent.KEYCODE_BUTTON_A)) {
            togglePlay();
            keepBar();
            return true;
        }
        // On a suggestion card the arrows move along it; they don't seek the film behind.
        if (cards.hasFocus()) { keepBar(); return super.dispatchKeyEvent(e); }
        if (!barUp) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT: seekBy(-SEEK_MS); showBar(); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: seekBy(3 * SEEK_MS); showBar(); return true;
                case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_BUTTON_A:
                    togglePlay(); showBar(); return true;
                case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN:
                    // On a channel, up and down change channel, as on any TV. Elsewhere they bring up the bar.
                    if (liveKey != null) { stepChannel(code == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1); return true; }
                    showBar(); return true;
                default: break;
            }
        }
        keepBar();
        return super.dispatchKeyEvent(e);
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        remote = false;
        if (swipedChannel(e)) return true;
        return super.dispatchTouchEvent(e);
    }

    /** "Add this to your history?", for viewers who asked to be asked. */
    private KeepCard keepCard;
    private final LiveWatch.Asker asker = this::askToKeep;

    private boolean askToKeep(String what, Runnable yes) {
        if (liveKey == null || past != null || isFinishing() || isInPictureInPictureMode()) return false;
        // A menu or the guide is open: the question waits untill it has gone.
        if (bar.getVisibility() == View.VISIBLE || live != null && live.showing()) {
            final String on = liveKey;
            main.postDelayed(() -> { if (on.equals(liveKey) && !isFinishing()) askToKeep(what, yes); }, 2000);
            return true;
        }
        if (keepCard == null) keepCard = new KeepCard(this, ui, root);
        keepCard.ask(what, yes);
        return true;
    }

    private static final long LIVE_COUNT_MS = 30_000;
    private long liveCountedAt;
    /** While a channel is really playing, its programme's watched time is added up for the history. */
    private final Runnable liveCount = new Runnable() {
        @Override public void run() {
            long now = android.os.SystemClock.elapsedRealtime();
            // Only what has just played counts: a pause, a stall or a wait for the stream doesn't.
            if (liveKey != null && past == null && player != null && player.isPlaying() && liveCountedAt > 0) {
                LiveWatch.of(PlayerActivity.this).played(Iptv.of(PlayerActivity.this).channel(liveKey), Math.min(now - liveCountedAt, LIVE_COUNT_MS * 2));
            }
            liveCountedAt = now;
            main.removeCallbacks(this);
            if (liveKey != null) main.postDelayed(this, LIVE_COUNT_MS);
        }
    };

    private float swipeX, swipeY;
    private boolean swipeOn;

    /**
     * On a channel with nothing showing, a swipe up is the next channel and a swipe down the one
     * before: what Up and Down are on a remote. With the row showing they are Up and Down there. Swipes that start at the very top or bottom are
     * left alone, those are the phone's own.
     */
    private boolean swipedChannel(android.view.MotionEvent e) {
        int what = e.getActionMasked();
        if (what == android.view.MotionEvent.ACTION_DOWN) {
            float edge = getResources().getDisplayMetrics().density * 48;
            swipeX = e.getX(); swipeY = e.getY();
            swipeOn = liveKey != null && live != null && live.state() != LiveControls.GUIDE && live.state() != LiveControls.SIDE && bar.getVisibility() != View.VISIBLE
                    && swipeY > edge && swipeY < root.getHeight() - edge;
            return false;
        }
        if (!swipeOn || what != android.view.MotionEvent.ACTION_UP) return false;
        swipeOn = false;
        float dx = e.getX() - swipeX, dy = e.getY() - swipeY, far = getResources().getDisplayMetrics().density * 70;
        if (Math.abs(dy) < far || Math.abs(dy) < Math.abs(dx) * 1.5f) return false;
        // The views saw the finger go down; tell them it came to nothing, so the swipe isn't a tap as well.
        android.view.MotionEvent off = android.view.MotionEvent.obtain(e);
        off.setAction(android.view.MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(off);
        off.recycle();
        // With the row up the swipe moves between it, the playback buttons and the menu; with nothing up it is the channel.
        if (!live.swiped(dy < 0)) stepChannel(dy < 0 ? 1 : -1);
        return true;
    }

    // ================================================================== live channels

    private String liveKey, liveGroup = "";
    private TextView nameView;

    /** The channels up and down step through: the group it was chosen from (favorites, recents, or a provider's group). */
    private List<Iptv.Channel> lineUp() {
        Iptv tv = Iptv.of(this);
        if (LiveTv.RECENT.equals(liveGroup)) return tv.recent();
        if (LiveTv.FAVORITES.equals(liveGroup)) return tv.inOrder(tv.favorites());
        // Kept as it was when the group was opened: with the ones watched last on top, the next channel would move at every press.
        if (line == null || !liveGroup.equals(lineOf)) {
            line = tv.inOrder(LiveTv.ALL.equals(liveGroup) ? tv.everything() : tv.inGroup(liveGroup));
            lineOf = liveGroup;
        }
        return line;
    }
    private List<Iptv.Channel> line;
    private String lineOf;

    private void stepChannel(int by) {
        List<Iptv.Channel> line = lineUp();
        if (line.isEmpty()) return;
        int at = 0;
        for (int i = 0; i < line.size(); i++) if (line.get(i).key.equals(liveKey)) at = i;
        tune(line.get(((at + by) % line.size() + line.size()) % line.size()));
    }

    /** The group's channels over the picture, the one playing picked out: a press changes to another. */
    private void pickChannel() {
        final List<Iptv.Channel> line = lineUp();
        if (line.isEmpty()) return;
        String[] names = new String[line.size()];
        int at = 0;
        for (int i = 0; i < names.length; i++) {
            Iptv.Channel c = line.get(i);
            names[i] = (c.number > 0 ? c.number + "  " : "") + c.name;
            if (c.key.equals(liveKey)) at = i;
        }
        AlertDialog box = new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(LiveTv.groupName(this, liveGroup))
                .setItems(names, (d, which) -> tune(line.get(which)))
                .create();
        box.show();
        final int current = at;
        box.getListView().post(() -> box.getListView().setSelection(current));
    }

    /** A reminder's Watch while a channel plays: over to that one, here. @return false when this can't, and the home screen should */
    boolean tunedTo(String key) {
        Iptv.Channel c = liveKey == null ? null : Iptv.of(this).channel(key);
        if (c == null || Iptv.of(this).locked(c.group)) return false;
        if (live != null && live.state() != LiveControls.HIDDEN) live.show(LiveControls.HIDDEN);
        if (!c.group.equals(liveGroup)) liveGroup = c.group;
        tune(c);
        return true;
    }

    /** Changes channel without leaving the player. */
    private void tune(Iptv.Channel c) {
        if (keepCard != null) keepCard.close();
        if (c == null || past == null && c.key.equals(liveKey) && player != null && player.isPlaying()) return;
        past = null;
        change(c, c.url);
    }

    /** A show from a channel that keeps them, from {@code from} on; null while the channel plays live. */
    private LiveGuide.Show past;
    private long pastFrom;

    /**
     * Plays a show already over. Each provider hands over the piece asked for and little else,
     * so moving about in it is asking again from another moment.
     */
    private void catchUp(Iptv.Channel c, LiveGuide.Show s, long from) {
        if (c == null || s == null) return;
        Iptv.Source src = null;
        for (Iptv.Source each : Iptv.of(this).sources()) if (each.id.equals(c.source)) src = each;
        long now = System.currentTimeMillis();
        from = Math.max(s.start, from);
        if (from >= Math.min(s.end, now) - 5_000) { past = null; liveKey = ""; tune(c); return; } // past its end is the channel as it is now
        String at = CatchUp.on(c, src, from, s.end, now);
        if (at.isEmpty()) { say(getString(R.string.live_cant_wind), 2500); return; }
        past = s;
        pastFrom = from;
        change(c, at);
    }

    /** Counts a channel as watched once it has been on long enough to be one the viewer meant. */
    private final Runnable watchedNow = () -> { Iptv.Channel c = liveKey == null ? null : Iptv.of(this).channel(liveKey); if (c != null) Iptv.of(this).watched(c); };

    private void change(Iptv.Channel c, String address) {
        liveKey = c.key;
        liveCountedAt = android.os.SystemClock.elapsedRealtime(); // the new channel's count starts here
        url = address;
        title = c.name;
        headers.clear();
        headers.putAll(c.headerMap());
        spares.clear();
        if (past == null) for (String other : LiveTv.otherWays(this, c)) {
            Bundle b = new Bundle();
            b.putString(X_URL, other);
            b.putBundle(X_HEADERS, new Bundle());
            spares.add(b);
        }
        sourceCount = 1 + spares.size();
        sourceNumber = 1;
        if (nameView != null) nameView.setText(c.name);
        main.removeCallbacks(watchedNow);
        int wait = new LiveSet(this).num("recentAfter");
        if (wait == 0) Iptv.of(this).watched(c); else main.postDelayed(watchedNow, wait * 1000L);
        main.removeCallbacks(slowStart);
        if (player != null) { player.release(); player = null; }
        startPlayer(0);
        if (live == null) say((c.number > 0 ? c.number + "  " : "") + c.name, 2500);
    }

    // ------------------------------------------------------------ a TV box's controls

    private LiveControls live;
    /** Where the picture is while the guide is open; null for the whole screen. */
    private android.graphics.Rect videoFrame;

    private void startLive() {
        // A channel starts clean: no controls over the picture until they're asked for.
        bar.setVisibility(View.GONE);
        live = new LiveControls(this, ui, root, new LiveControls.Host() {
            @Override public String playing() { return liveKey; }
            @Override public List<Iptv.Channel> lineUp() { return PlayerActivity.this.lineUp(); }
            @Override public String group() { return liveGroup; }
            @Override public void tune(Iptv.Channel c) { PlayerActivity.this.tune(c); }
            @Override public void tune(Iptv.Channel c, String group) { liveGroup = group == null ? "" : group; PlayerActivity.this.tune(c); }
            @Override public void togglePlay() { PlayerActivity.this.togglePlay(); }
            @Override public boolean paused() { return player != null && !player.getPlayWhenReady(); }
            @Override public List<String> facts() { return liveFacts(); }
            @Override public void showOptions() { showBar(); }
            @Override public void videoIn(android.graphics.Rect frame) { placeVideo(frame); }
            @Override public String label(int what) { return liveLabel(what); }
            @Override public void pick(int what) {
                // Picture is how the picture sits on the screen. It used to ask for a video track, wich came up as a sound list.
                if (what == LiveControls.PICTURE) choosePicture();
                else pickTrack(what == LiveControls.CAPTIONS ? C.TRACK_TYPE_TEXT : C.TRACK_TYPE_AUDIO);
            }
            @Override public void leave() {
                HomeActivity.lastBackAt = android.os.SystemClock.uptimeMillis(); // a second Back right after is the home screen, as everywhere
                finish();
            }
            @Override public void catchUp(Iptv.Channel c, LiveGuide.Show s, String group) { liveGroup = group == null ? "" : group; PlayerActivity.this.catchUp(c, s, s.start); }
            @Override public LiveGuide.Show past() { return past; }
            @Override public long pastAt() { return pastFrom + (player == null ? 0 : Math.max(0, player.getCurrentPosition())); }
            @Override public boolean byFinger() { return !remote; }
            @Override public boolean canSeek() { return past != null || player != null && player.isCurrentMediaItemSeekable() && player.getDuration() > 30_000; }
            @Override public void seekBy(long ms) {
                if (player == null) return;
                if (past != null && !(player.isCurrentMediaItemSeekable() && player.getDuration() > 30_000)) {
                    Iptv.Channel c = Iptv.of(PlayerActivity.this).channel(liveKey);
                    PlayerActivity.this.catchUp(c, past, pastAt() + ms);
                    return;
                }
                long to = player.getCurrentPosition() + ms, end = player.getDuration();
                if (past != null) { player.seekTo(Math.max(0, Math.min(to, end - 1000))); return; }
                // On past what has been sent is the live edge itself.
                if (ms > 0 && end > 0 && to >= end - 4_000) player.seekToDefaultPosition(); else player.seekTo(Math.max(0, to));
            }
        });
        LiveGuide.of(this).refresh(() -> { if (live != null && !isFinishing()) live.guideChanged(); });
        // Opened from the Live TV tab's guide: the guide is the first thing seen, with the channel playing in its corner.
        if (getIntent().getBooleanExtra(X_LIVE_GUIDE, false)) root.post(() -> { if (live != null && !isFinishing()) live.show(LiveControls.GUIDE); });
    }

    /** The word under a menu sign: the subtitles on now, the sound, or the picture's size. */
    private String liveLabel(int what) {
        if (player == null) return "";
        if (what == LiveControls.PICTURE) {
            Format v = player.getVideoFormat();
            return v != null && v.width > 0 && v.height > 0 ? v.width + " × " + v.height : getString(R.string.live_picture);
        }
        if (what == LiveControls.SOUND) {
            Format au = player.getAudioFormat();
            if (au == null || au.channelCount <= 0) return getString(R.string.live_sound);
            return au.channelCount >= 6 ? (au.channelCount - 1) + ".1" : au.channelCount == 2 ? getString(R.string.live_stereo) : au.channelCount == 1 ? getString(R.string.live_mono) : au.channelCount + " ch";
        }
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != C.TRACK_TYPE_TEXT || !g.isSelected()) continue;
            for (int i = 0; i < g.length; i++) if (g.isTrackSelected(i)) {
                String lang = g.getTrackFormat(i).language;
                return lang == null || lang.isEmpty() || "und".equals(lang) ? getString(R.string.live_subs_on) : new Locale(lang).getDisplayLanguage();
            }
        }
        return getString(R.string.live_subs_off);
    }

    /** HD, 30 FPS, Stereo: what the channel is sending, as the banner's tags. */
    private List<String> liveFacts() {
        List<String> f = new ArrayList<>();
        if (player == null) return f;
        Format v = player.getVideoFormat(), au = player.getAudioFormat();
        if (v != null && v.height > 0) f.add(v.height >= 2000 ? "4K" : v.height >= 1000 ? "FHD" : v.height >= 700 ? "HD" : "SD");
        if (v != null && v.frameRate > 0) f.add(Math.round(v.frameRate) + " FPS");
        if (au != null && au.channelCount > 0) {
            f.add(au.channelCount >= 6 ? (au.channelCount - 1) + ".1" : au.channelCount == 2 ? "Stereo" : au.channelCount == 1 ? "Mono" : au.channelCount + " ch");
        }
        return f;
    }

    /** Moves the picture into a frame (the guide's corner) or back to the whole screen. */
    private void placeVideo(android.graphics.Rect frame) {
        videoFrame = frame;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(frame == null ? -1 : frame.width(), frame == null ? -1 : frame.height());
        if (frame != null) {
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.leftMargin = frame.left;
            lp.topMargin = frame.top;
        }
        videoBox.setLayoutParams(lp);
        // Only with words in it: empty, its dark backing showed as a small box under the picture.
        captions.setVisibility(frame == null && captions.getText().length() > 0 ? View.VISIBLE : View.INVISIBLE);
        main.post(this::fitVideo);
    }

    /**
     * A channel that won't play: say so plainly, and offer the next channel, trying again, or
     * another player. A provider that is down for one channel is often fine for the next.
     */
    private void channelFailed(PlaybackException e) {
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && player != null) {
            // Fell behind the live edge: back to now.
            player.seekToDefaultPosition();
            player.prepare();
            return;
        }
        String why = LiveTv.whyNot(this, e);
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(getString(R.string.live_channel_failed, title))
                .setMessage(why)
                .setPositiveButton(R.string.live_next_channel, (d, w) -> stepChannel(1))
                .setNeutralButton(R.string.retry, (d, w) -> { Iptv.Channel c = Iptv.of(this).channel(liveKey); liveKey = ""; tune(c); })
                .setNegativeButton(R.string.player_open_elsewhere, (d, w) -> openElsewhere())
                .setOnCancelListener(d -> finish())
                .show();
    }

    // ================================================================== lights

    /** What is playing, for Home Assistant's automations. */
    private HomeAssistant.Playing nowPlaying() {
        HomeAssistant.Playing p = new HomeAssistant.Playing();
        p.title = knownTitle != null && !knownTitle.isEmpty() ? knownTitle : nz(title);
        p.type = nz(type);
        p.id = sceneTitle() == null ? "" : sceneTitle();
        p.episode = sceneEpisode();
        return p;
    }

    /** Changes the room's lights now, for this time only; Settings says what they do by default. */
    private void pickLights() {
        final int[] modes = {Lights.DIM, Lights.OFF, Lights.FILM, Lights.LEAVE};
        String[] names = {getString(R.string.lights_dim), getString(R.string.lights_off), getString(R.string.lights_film), getString(R.string.lights_up)};
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(getString(R.string.player_lights_title, Lights.of(this).roomName()))
                .setItems(names, (d, which) -> Lights.of(this).now(modes[which], lightsArt))
                .show();
    }

    // ================================================================== scenes

    /** The id scenes are kept under: the title's catalog id, or null where there is none to keep them by. */
    private String sceneTitle() {
        String known = knownId != null ? knownId : id;
        return known != null && known.startsWith("tt") ? known : null;
    }

    /**
     * The episode scenes are kept under. A Plex episode has the server's own key, so the
     * catalog's episode, worked out once playing, is used instead.
     */
    private String sceneEpisode() {
        if (plex == null) return nz(episodeId);
        return knownEpisode == null ? "" : knownEpisode;
    }

    /** Keeps the moment on screen as a favorite scene, with a picture of it where the device allows. */
    private void saveScene() {
        if (player == null) return;
        if (sceneTitle() == null) {
            // Plex, not matched (yet) to a catalog title: scenes are kept by the catalog's id, so they can be shared and played anywhere.
            Said.say(this, R.string.player_scene_unknown);
            return;
        }
        Scenes.Scene s = new Scenes.Scene();
        s.titleId = sceneTitle();
        s.episodeId = sceneEpisode();
        s.type = !s.episodeId.isEmpty() ? "series" : nz(type).isEmpty() ? "movie" : type;
        s.title = knownTitle != null && !knownTitle.isEmpty() ? knownTitle : nz(title);
        s.episodeLabel = s.episodeId.isEmpty() ? "" : Library.episodeLabel(s.episodeId);
        s.posterRef = nz(getIntent().getStringExtra(X_POSTER));
        s.backdropRef = nz(getIntent().getStringExtra(X_BACKDROP));
        s.atMs = player.getCurrentPosition();
        Scenes scenes = Scenes.of(this);
        Scenes.Scene kept = scenes.add(s);
        if (kept != s) {
            Said.say(this, getString(R.string.player_scene_already, Scenes.clock(kept.atMs)));
            return;
        }
        copyFrame(kept.id);
        int n = scenes.forTitle(s.titleId).size();
        String said = getString(R.string.player_scene_saved, Scenes.clock(s.atMs));
        if (n == Scenes.TOP) said += "\n" + getString(R.string.player_scene_ten);
        Said.say(this, said);
        refreshOptions();
    }

    /** A copy of the picture as it is now, for the scene's card. Not possible on every device or with every video. */
    private void copyFrame(String sceneId) {
        android.view.Surface drawing = surface == null ? null : surface.getHolder().getSurface();
        if (drawing == null || !drawing.isValid() || surface.getWidth() == 0 || bending || prefs.tunneling()) return;
        try {
            final android.graphics.Bitmap frame = android.graphics.Bitmap.createBitmap(surface.getWidth(), surface.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
            android.view.PixelCopy.request(surface, frame, result -> {
                if (result == android.view.PixelCopy.SUCCESS && !blank(frame)) Scenes.of(this).savePicture(sceneId, frame);
            }, main);
        } catch (RuntimeException | OutOfMemoryError notThisTime) {
            // The title's artwork stands in.
        }
    }

    /** Protected video copies as black. A black picture is no picture of the scene. */
    private static boolean blank(android.graphics.Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        for (int x = 1; x < 8; x++) for (int y = 1; y < 6; y++) {
            int p = b.getPixel(w * x / 8, h * y / 6);
            if ((p & 0xF0F0F0) != 0) return false;
        }
        return true;
    }

    /** The saved scenes of what is playing; picking one goes there. */
    private void pickScene() {
        if (sceneTitle() == null) return;
        final java.util.List<Scenes.Scene> here = Scenes.of(this).forPlaying(sceneTitle(), sceneEpisode());
        if (here.isEmpty()) return;
        String[] names = new String[here.size()];
        for (int i = 0; i < names.length; i++) {
            Scenes.Scene s = here.get(i);
            names[i] = s.name.isEmpty() ? Scenes.clock(s.atMs) : Scenes.clock(s.atMs) + "  ·  " + s.name;
        }
        new Pad.Builder(this, R.style.PhoneTvDialog).setTitle(R.string.player_scenes)
                .setItems(names, (d, which) -> { if (player != null) { player.seekTo(here.get(which).atMs); updateTimes(); } })
                .show();
    }

    private void togglePlay() {
        if (player == null) return;
        if (player.isPlaying()) player.pause(); else player.play();
    }

    private void seekBy(long ms) {
        if (player == null) return;
        long to = Math.max(0, player.getCurrentPosition() + ms);
        if (player.getDuration() > 0) to = Math.min(to, player.getDuration() - 1000);
        player.seekTo(to);
        updateTimes();
    }

    private void toggleBar() { if (bar.getVisibility() == View.VISIBLE) hideBar(); else showBar(); }

    private void showBar() {
        if (bar.getVisibility() != View.VISIBLE) {
            bar.setVisibility(View.VISIBLE);
            bar.setAlpha(0f);
            bar.animate().alpha(1f).setDuration(Motion.FAST).start();
            refreshOptions();
            // The time bar takes the remote first, so left and right go back and forward as soon as
            // the bar is up; Down reaches the buttons. A channel has no time to move along.
            if (liveKey == null && seek.isEnabled()) seek.requestFocus(); else playButton.requestFocus();
            if (heldStill()) pauseCard(true);
        }
        keepBar();
    }

    private void keepBar() {
        main.removeCallbacks(hideBar);
        // The controls go away by themselves, paused or playing, so a paused picture can be looked at
        // whole. That includes the moments it stops to load: a key pressed just then used to cancel
        // the timer for good. Looking along "More like this" gets longer than a glance at the time.
        if (player == null) return;
        boolean justPaused = heldStill() && android.os.SystemClock.uptimeMillis() - pausedAt < 500;
        main.postDelayed(hideBar, cards != null && cards.stripOpen() ? STRIP_HIDE_MS : justPaused ? PAUSED_HIDE_MS : BAR_HIDE_MS);
    }

    /** Paused by the viewer, with a picture to look at. */
    private boolean heldStill() { return player != null && !player.getPlayWhenReady() && player.getPlaybackState() == Player.STATE_READY; }

    private void hideBar() {
        main.removeCallbacks(hideBar);
        if (seeking) { keepBar(); return; } // a finger is on the time bar
        pauseCard(false);
        if (cards != null) cards.closeStrip();
        bar.animate().alpha(0f).setDuration(Motion.FAST).withEndAction(() -> bar.setVisibility(View.GONE)).start();
        root.requestFocus();
        if (cards != null) cards.onBarHidden();
    }

    private boolean nextAsked;

    private void updateTimes() {
        if (player == null) return;
        long d = player.getDuration(), p = player.getCurrentPosition();
        // Near the end the next episode's sources are asked for already, so it starts at once.
        if (!nextAsked && nextEpisode != null && plex == null && prefs.preloadNext()
                && d > 0 && d != C.TIME_UNSET && p > 60_000 && d - p < 120_000) {
            nextAsked = true;
            Addons.of(this).streams("series", nextEpisode, (soFar, done, waiting) -> { });
        }
        timeNow.setText(clock(p));
        boolean known = d > 0 && d != C.TIME_UNSET;
        timeLeft.setText(known ? "−" + clock(d - p) : "");
        if (known && !seeking) seek.setProgress((int) (1000 * p / d));
        if (known && nextButton != null && d - p < 90_000) nextButton.setVisibility(View.VISIBLE);
        cards.onTick(p, known ? d : 0);
        if (details != null) details.setText(describePlayback(p, known ? d : 0));
    }

    static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
                : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    // ================================================================= lifecycle

    /**
     * The show's episodes as one long list to scroll, opened on the one that's playing.
     * Choosing another goes to its sources, exactly as "Next episode" does.
     */
    private void pickEpisode() {
        if (episodes == null || episodes.isEmpty()) return;
        final String[] ids = new String[episodes.size()], labels = new String[episodes.size()], lines = new String[episodes.size()];
        int current = -1;
        for (int i = 0; i < ids.length; i++) {
            String[] parts = episodes.get(i).split("\t", 3);
            ids[i] = parts[0];
            labels[i] = parts.length > 1 ? parts[1] : "";
            lines[i] = labels[i] + (parts.length > 2 && !parts[2].isEmpty() ? "  ·  " + parts[2] : "");
            if (ids[i].equals(episodeId)) current = i;
        }
        new Pad.Builder(this, R.style.PhoneTvDialog)
                .setTitle(title)
                .setSingleChoiceItems(lines, current, (d, which) -> {
                    d.dismiss();
                    if (ids[which].equals(episodeId)) return; // already watching it
                    saveProgress();
                    setResult(RESULT_NEXT, new Intent().putExtra(X_ID, id).putExtra(X_TYPE, type).putExtra(X_TITLE, title)
                            .putExtra(X_EPISODE, ids[which]).putExtra(X_LABEL, labels[which]).putExtra(X_ADDON, addon));
                    finish();
                })
                .setNegativeButton(R.string.player_close, null)
                .show();
    }

    // ------------------------------------------------------------ the viewer's player choices

    private static String[] languages(String first, String second) {
        if (second == null || second.isEmpty() || second.equals(first)) return new String[]{first};
        return new String[]{first, second};
    }

    /** Subtitles as the viewer set them: colour, weight, backing, edge and height. */
    private void styleCaptions() {
        Ui.OutlinedText c = (Ui.OutlinedText) captions;
        c.setTextColor(Prefs.SUB_COLOURS[Math.max(0, Math.min(Prefs.SUB_COLOURS.length - 1, prefs.subColour()))]);
        c.setTypeface(subTypeface(prefs.subFont(), prefs.subBold()));
        int edge = prefs.subEdge();
        c.outline(edge == Prefs.SUB_EDGE_OUTLINE ? Math.max(2, ui.dp(2.5f)) : 0);
        if (edge == Prefs.SUB_EDGE_SHADOW) c.setShadowLayer(ui.dp(3), 0, ui.dp(1), Color.BLACK); else c.setShadowLayer(0, 0, 0, 0);
        int back = prefs.subBacking();
        if (back == Prefs.SUB_BACK_NONE) c.setBackground(null);
        else c.setBackground(ui.round(back == Prefs.SUB_BACK_SOLID ? 0xFF000000 : 0x99000000, 6));
        // A backing hugs the words, not the whole width.
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) c.getLayoutParams();
        lp.width = back == Prefs.SUB_BACK_NONE ? -1 : -2;
        int lift = ui.dp(Prefs.SUB_HEIGHTS_DP[Math.max(0, Math.min(Prefs.SUB_HEIGHTS_DP.length - 1, prefs.subHeight()))]);
        lp.gravity = (prefs.subTop() ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = prefs.subTop() ? 0 : lift;
        lp.topMargin = prefs.subTop() ? lift : 0;
        c.setPadding(ui.dp(back == Prefs.SUB_BACK_NONE ? 40 : 10), ui.dp(back == Prefs.SUB_BACK_NONE ? 0 : 3),
                ui.dp(back == Prefs.SUB_BACK_NONE ? 40 : 10), ui.dp(back == Prefs.SUB_BACK_NONE ? 0 : 3));
        c.setLayoutParams(lp);
    }

    static android.graphics.Typeface subTypeface(int font, boolean bold) {
        String family;
        switch (font) {
            case 1: family = "serif"; break;
            case 2: family = "monospace"; break;
            case 3: family = "sans-serif-condensed"; break;
            case 4: family = "casual"; break;
            default: return bold ? Ui.BOLD : Ui.MEDIUM;
        }
        return android.graphics.Typeface.create(family, bold ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
    }

    private static final java.util.regex.Pattern NOTES = java.util.regex.Pattern.compile(
            "\\[[^\\]]*\\]|\\([^)]*\\)|[♪♫]+|^\\s*-?\\s*[A-Z][A-Z .'-]{1,24}:\\s*", java.util.regex.Pattern.MULTILINE);

    /** A line without the notes for the hard of hearing; blank lines left by them are dropped. */
    static String withoutNotes(CharSequence line) {
        String t = NOTES.matcher(line.toString()).replaceAll("");
        StringBuilder out = new StringBuilder();
        for (String part : t.split("\n")) {
            String p = part.trim();
            if (p.isEmpty() || p.equals("-")) continue;
            if (out.length() > 0) out.append('\n');
            out.append(p);
        }
        return out.toString();
    }

    /** How far ahead a film is loaded. More helps an uneven connection, at the cost of memory. */
    private androidx.media3.exoplayer.LoadControl loadControl() {
        int size = prefs.bufferSize();
        if (size <= 0) return new androidx.media3.exoplayer.DefaultLoadControl();
        int min = size == 1 ? 60_000 : 90_000, max = size == 1 ? 120_000 : 240_000;
        return new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(min, max, 2_500, 5_000)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();
    }

    private SkipPictures glances;
    private android.widget.ImageView glance;
    private final Runnable glanceOff = () -> { if (glance != null) glance.setVisibility(View.GONE); };

    /** A small picture of where the film is going, above the line, for those who switched it on. */
    private void glance(long toMs, int thousandths) {
        if (!prefs.skipPictures() || liveKey != null || url == null || TorrentEngine.serves(url)) return;
        if (glances == null) glances = new SkipPictures(this, url, headers);
        if (glance == null) {
            glance = new android.widget.ImageView(this);
            glance.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            glance.setBackground(ui.round(0xFF161922, 10));
            glance.setClipToOutline(true);
            glance.setVisibility(View.GONE);
            root.addView(glance, new FrameLayout.LayoutParams(ui.dp(192), ui.dp(108)));
        }
        final int at = thousandths;
        glances.want(toMs, picture -> {
            if (isFinishing() || glance == null || bar.getVisibility() != View.VISIBLE) return;
            glance.setImageBitmap(picture);
            int[] line = new int[2], page = new int[2];
            seek.getLocationInWindow(line);
            root.getLocationInWindow(page);
            float x = line[0] - page[0] + seek.getWidth() * at / 1000f - ui.dp(96);
            glance.setX(Math.max(ui.dp(16), Math.min(root.getWidth() - ui.dp(208), x)));
            glance.setY(bar.getTop() - ui.dp(114));
            glance.setVisibility(View.VISIBLE);
            main.removeCallbacks(glanceOff);
            main.postDelayed(glanceOff, 1600);
        });
    }

    private android.media.audiofx.LoudnessEnhancer louder;
    private android.media.audiofx.DynamicsProcessing evener;
    private android.media.audiofx.Equalizer tone;

    /** Volume boost and night mode, on the player's own sound. A device without the effect just plays normally. */
    private void shapeSound(int session) {
        releaseSound();
        if (session == C.AUDIO_SESSION_ID_UNSET) return;
        int boost = Prefs.BOOSTS_DB[Math.max(0, Math.min(Prefs.BOOSTS_DB.length - 1, prefs.soundBoost()))];
        try {
            if (boost > 0) {
                louder = new android.media.audiofx.LoudnessEnhancer(session);
                louder.setTargetGain(boost * 100); // millibels
                louder.setEnabled(true);
            }
        } catch (RuntimeException unsupported) { louder = null; }
        if (prefs.toned()) {
            try {
                tone = new android.media.audiofx.Equalizer(0, session);
                short[] most = tone.getBandLevelRange();
                for (short b = 0; b < tone.getNumberOfBands(); b++) tone.setBandLevel(b, (short) Math.max(most[0], Math.min(most[1], prefs.toneAt(tone.getCenterFreq(b) / 1000f) * 100)));
                tone.setEnabled(true);
            } catch (RuntimeException unsupported) { tone = null; }
        }
        if (prefs.nightMode() && android.os.Build.VERSION.SDK_INT >= 28) {
            try {
                // Night: loud parts pressed down, quiet speech brought up, so nothing has to be turned up and down.
                android.media.audiofx.DynamicsProcessing.Config cfg = new android.media.audiofx.DynamicsProcessing.Config.Builder(
                        android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, false, 0, true, 1, false, 0, true).build();
                android.media.audiofx.DynamicsProcessing.MbcBand band = new android.media.audiofx.DynamicsProcessing.MbcBand(
                        true, 20_000f, 3f, 80f, 4f, -32f, 6f, -90f, 1f, 0f, 10f);
                cfg.setMbcBandAllChannelsTo(0, band);
                cfg.setLimiterAllChannelsTo(new android.media.audiofx.DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -3f, 0f));
                evener = new android.media.audiofx.DynamicsProcessing(0, session, cfg);
                evener.setEnabled(true);
            } catch (RuntimeException unsupported) { evener = null; }
        }
    }

    private void releaseSound() {
        if (louder != null) { try { louder.release(); } catch (RuntimeException ignored) { } louder = null; }
        if (tone != null) { try { tone.release(); } catch (RuntimeException ignored) { } tone = null; }
        if (evener != null) { try { evener.release(); } catch (RuntimeException ignored) { } evener = null; }
    }

    private View pauseInfo;

    /** Paused: the title, the episode and where it is, over the picture, until it plays again. */
    private void pauseCard(boolean show) {
        if (!prefs.pauseDetails() || liveKey != null) show = false;
        if (show && pauseInfo == null) {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(ui.dp(48), ui.dp(48), ui.dp(48), ui.dp(48));
            box.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xCC000000, 0x00000000}));
            TextView paused = ui.label(getString(R.string.player_paused), 14, Ui.TEXT_DIM, Ui.MEDIUM);
            box.addView(paused);
            TextView name = ui.label(title, 30, Color.WHITE, Ui.BOLD);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(name);
            if (!label.isEmpty()) box.addView(ui.label(label, 16, Ui.TEXT_DIM, null));
            pauseInfo = box;
            root.addView(box, root.indexOfChild(bar), new FrameLayout.LayoutParams((int) (root.getWidth() * 0.6f), -1, Gravity.START));
            box.setAlpha(0f);
            box.animate().alpha(1f).setDuration(Motion.MEDIUM).start();
        } else if (!show && pauseInfo != null) {
            root.removeView(pauseInfo);
            pauseInfo = null;
        }
    }

    /** The next episode is starting because this one ended (not because the viewer asked): counts toward "Still watching?". */
    private boolean nextByItself;
    static final String X_BY_ITSELF = "byItself";

    private void leave(int result) {
        saveProgress();
        Intent data = new Intent().putExtra(X_ID, knownId != null ? knownId : id).putExtra(X_TYPE, type).putExtra(X_TITLE, title)
                .putExtra(X_EPISODE, result == RESULT_NEXT ? nextEpisode : episodeId)
                .putExtra(X_PLEX_NEXT, result == RESULT_NEXT ? plexNextKey : null)
                .putExtra(X_LABEL, result == RESULT_NEXT ? nextLabel : label)
                .putExtra(X_ADDON, addon)
                .putExtra(X_LEFT_AT, hasPlayed && player != null ? player.getCurrentPosition() : -1L)
                .putExtra(X_BY_ITSELF, result == RESULT_NEXT && nextByItself);
        setResult(result, data);
        finish();
    }

    private void hideSystemBars() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            //noinspection deprecation
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacks(liveCount);
        LiveWatch.of(this).askNoLonger(asker);
        if (keepCard != null) keepCard.close();
        saveProgress();
        if (player != null) player.pause();
        if (panorama != null) panorama.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        liveCountedAt = 0;
        LiveWatch.of(this).askThrough(asker);
        if (liveKey != null) main.post(liveCount);
        // Back from another app, it is paused: the controls say so for a moment.
        else if (hasPlayed && heldStill()) showBar();
        if (panorama != null) panorama.onResume();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (glances != null) glances.stop();
        if (player != null) { player.release(); player = null; }
        releaseSound();
        Lights.of(this).stopped();
        HomeAssistant.of(this).stopped(nowPlaying());
        if (cards != null) cards.release();
        if (coverImages != null) coverImages.shutdown();
        TorrentEngine.release(); // a torrent is only kept while it plays
        if (panorama != null) panorama.release();
        super.onDestroy();
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static List<String> nonEmpty(String... parts) {
        List<String> out = new ArrayList<>();
        for (String p : parts) if (p != null && !p.isEmpty()) out.add(p);
        return out;
    }
}
