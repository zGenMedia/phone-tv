package com.zgenmedia.tvhome;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * What a channel looks like while it plays, the way a TV box does it.
 *
 * Nothing on the picture until it's asked for. OK brings up the banner: the channel's logo,
 * what is on, how far through it is, what comes next. Down from there brings the row under
 * it: the TV guide, the channels watched lately, the player's options, and the channels of
 * the group being watched, each with what's on. The guide is a grid of channels against time
 * with the picture still playing in its corner.
 *
 * Every colour comes from the accent the viewer picked, and the picture behind the text is
 * shaded just enough to read over.
 */
@SuppressLint("ViewConstructor")
final class LiveControls {
    /** What the player does for these controls. */
    interface Host {
        String playing();
        List<Iptv.Channel> lineUp();
        /** The line-up's own name: a provider's group, or the favorites or recents. */
        String group();
        void tune(Iptv.Channel c);
        /** Plays a channel picked from another group; up and down then step through that group. */
        void tune(Iptv.Channel c, String group);
        void togglePlay();
        boolean paused();
        /** HD, 30 FPS, STEREO: what the picture and sound are, as short tags. */
        List<String> facts();
        /** The full control bar: sound, subtitles, picture, sleep and the rest. */
        void showOptions();
        /** Where the picture goes: a frame on the screen, or null for all of it. */
        void videoIn(Rect frame);
        /** What the subtitles, sound or picture are right now, in a word or two ("Off", "Stereo", "1280 × 720"). */
        String label(int what);
        /** Opens the choice of subtitles, sound or picture. */
        void pick(int what);
        /** Whether this channel can be wound back and forward (it keeps some of what it has sent). */
        boolean canSeek();
        void seekBy(long ms);
    }

    /** What {@link Host#label} and {@link Host#pick} are asked about. */
    static final int CAPTIONS = 0, SOUND = 1, PICTURE = 2;

    /** TRANSPORT is the playback buttons (Up from the banner); ROW is the menu and the channels (Down). */
    static final int HIDDEN = 0, BANNER = 1, ROW = 2, GUIDE = 3, TRANSPORT = 4, MENU = 5;
    /** What {@link #onKey} did with a key. */
    static final int NOT_MINE = 0, USED = 1, FOR_VIEWS = 2;
    /** Two OKs this close together are a double press. */
    private static final long TWICE_MS = 450;
    private long lastOkAt;
    private static final long BANNER_MS = 6_000, ROW_MS = 12_000, HALF_HOUR = 30 * 60_000L;

    private final Context a;
    private final Ui ui;
    private final Host host;
    private final FrameLayout root;
    private final ImageLoader images;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final DateFormat clock;
    private int state = HIDDEN;

    private LinearLayout banner, tiles;
    private ImageView logo;
    private TextView showTitle, times, left, channelName, about, upNext;
    private LinearLayout tags;
    private Bar showBar, timeline;
    private HorizontalScrollView tileStrip;
    private TextView guideTile, historyTile, playTile;
    private HorizontalScrollView menuStrip;
    private LinearLayout menu;
    private TextView capsWord, soundWord, pictureWord;
    private LinearLayout transport;
    private ImageView pauseButton;
    private boolean showingHistory;
    /** The last thing used was a finger, not a remote. */
    private boolean byTouch;

    private FrameLayout guide;
    private Grid grid;
    private TextView gTitle, gTimes, gLeft, gChannel, gAbout;
    private Bar gBar;

    /** A television, whose edges may be hidden, as against a phone, tablet or window that shows every pixel. */
    private final boolean tvScreen;

    private final Runnable hide = () -> show(HIDDEN);
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (state == HIDDEN) return;
            fill();
            if (grid != null && state == GUIDE) grid.invalidate();
            main.postDelayed(this, 30_000);
        }
    };

    LiveControls(Context a, Ui ui, FrameLayout root, Host host) {
        this.a = a;
        this.ui = ui;
        this.root = root;
        this.host = host;
        images = new ImageLoader(a);
        clock = android.text.format.DateFormat.getTimeFormat(a);
        int kind = a.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_TYPE_MASK;
        tvScreen = kind == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION || a.getPackageManager().hasSystemFeature("android.software.leanback");
        buildBanner();
    }

    int state() { return state; }

    boolean showing() { return state != HIDDEN; }

    // ================================================================ banner and row

    private void buildBanner() {
        banner = new LinearLayout(a);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setClipChildren(false);
        banner.setClipToPadding(false);
        banner.setPadding(ui.dp(28), ui.dp(90), ui.dp(28), ui.dp(22));
        // Dark enough at the bottom to read over a snowfield; clear by the middle of the picture.
        banner.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{Ui.bg(0xF2), Ui.bg(0xD0), Ui.bg(0x70), 0x00000000}));
        banner.setVisibility(View.GONE);

        LinearLayout info = new LinearLayout(a);
        info.setGravity(Gravity.CENTER_VERTICAL);
        logo = new ImageView(a);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        info.addView(logo, new LinearLayout.LayoutParams(ui.dp(128), ui.dp(76)));
        LinearLayout text = new LinearLayout(a);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(ui.dp(18), 0, 0, 0);
        showTitle = ui.label("", 24, Color.WHITE, Ui.BOLD);
        showTitle.setSingleLine(true);
        showTitle.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(showTitle);

        LinearLayout meta = new LinearLayout(a);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.setPadding(0, ui.dp(4), 0, 0);
        times = ui.label("", 15, Color.WHITE, Ui.MEDIUM);
        meta.addView(times);
        showBar = new Bar(a, false);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ui.dp(70), ui.dp(4));
        blp.setMargins(ui.dp(12), 0, ui.dp(10), 0);
        meta.addView(showBar, blp);
        left = ui.label("", 15, Ui.TEXT_DIM, Ui.MEDIUM);
        meta.addView(left);
        channelName = ui.label("", 15, Ui.ACCENT, Ui.BOLD);
        channelName.setSingleLine(true);
        channelName.setEllipsize(TextUtils.TruncateAt.END);
        channelName.setPadding(ui.dp(22), 0, ui.dp(10), 0);
        meta.addView(channelName, new LinearLayout.LayoutParams(-2, -2));
        tags = new LinearLayout(a);
        meta.addView(tags);
        text.addView(meta);

        about = ui.label("", 14, Ui.TEXT_DIM, null);
        about.setMaxLines(3);
        about.setEllipsize(TextUtils.TruncateAt.END);
        about.setPadding(0, ui.dp(6), 0, 0);
        text.addView(about);
        upNext = ui.label("", 14, Ui.MUTED, Ui.MEDIUM);
        upNext.setSingleLine(true);
        upNext.setEllipsize(TextUtils.TruncateAt.END);
        upNext.setPadding(0, ui.dp(6), 0, 0);
        text.addView(upNext);
        info.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        banner.addView(info);

        // The row: how far through the show, then what can be done.
        timeline = new Bar(a, true);
        timeline.setFocusable(true);
        timeline.setOnClickListener(v -> { host.togglePlay(); fill(); });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, ui.dp(22));
        tlp.topMargin = ui.dp(12);
        banner.addView(timeline, tlp);

        tiles = new LinearLayout(a);
        tiles.setClipChildren(false);
        tiles.setClipToPadding(false);
        tiles.setPadding(ui.dp(4), ui.dp(10), ui.dp(24), ui.dp(10));
        tileStrip = new HorizontalScrollView(a);
        tileStrip.setHorizontalScrollBarEnabled(false);
        tileStrip.setClipChildren(false);
        tileStrip.setClipToPadding(false);
        tileStrip.addView(tiles);
        banner.addView(tileStrip, new LinearLayout.LayoutParams(-1, -2));

        // The fuller menu, one step down from the row: signs with a word under each.
        menu = new LinearLayout(a);
        menu.setPadding(0, ui.dp(12), 0, ui.dp(6));
        menuStrip = new HorizontalScrollView(a);
        menuStrip.setHorizontalScrollBarEnabled(false);
        menuStrip.addView(menu);
        menuStrip.setVisibility(View.GONE);
        banner.addView(menuStrip, new LinearLayout.LayoutParams(-1, -2));

        // The playback buttons, under the same line: the channel before, back a little, pause, on a little, the channel after.
        transport = new LinearLayout(a);
        transport.setGravity(Gravity.CENTER);
        transport.setClipChildren(false);
        transport.setClipToPadding(false);
        transport.setPadding(0, ui.dp(14), 0, ui.dp(10));
        round(Glyph.PREVIOUS, 54, R.string.live_previous_channel, () -> stepChannel(-1));
        round(Glyph.REWIND, 54, R.string.live_back_a_little, () -> wind(-15_000L));
        pauseButton = round(Glyph.PAUSE, 68, R.string.live_pause, () -> { host.togglePlay(); fill(); });
        round(Glyph.FORWARD, 54, R.string.live_on_a_little, () -> wind(15_000L));
        round(Glyph.NEXT, 54, R.string.live_next_channel, () -> stepChannel(1));
        transport.setVisibility(View.GONE);
        banner.addView(transport, banner.indexOfChild(tileStrip), new LinearLayout.LayoutParams(-1, -2));

        root.addView(banner, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
    }

    /** One of the round playback buttons: a ring at rest, filled white under the remote. */
    private ImageView round(final int glyph, int sizeDp, int says, final Runnable action) {
        final ImageView b = new ImageView(a);
        final Glyph g = new Glyph(glyph, Color.WHITE);
        b.setImageDrawable(g);
        int pad = ui.dp(sizeDp * 0.27f);
        b.setPadding(pad, pad, pad, pad);
        b.setFocusable(true);
        b.setContentDescription(a.getString(says));
        final GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(0x33000000);
        ring.setStroke(Math.max(2, ui.dp(1.5f)), 0xCCFFFFFF);
        final GradientDrawable full = new GradientDrawable();
        full.setShape(GradientDrawable.OVAL);
        full.setColor(Color.WHITE);
        b.setBackground(ring);
        b.setOnFocusChangeListener((v, has) -> {
            b.setBackground(has ? full : ring);
            ((Glyph) b.getDrawable()).setColor(has ? 0xFF14161B : Color.WHITE);
            Ui.lift(v, has);
        });
        b.setOnClickListener(v -> { action.run(); stillThere(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(sizeDp), ui.dp(sizeDp));
        lp.leftMargin = lp.rightMargin = ui.dp(11);
        transport.addView(b, lp);
        return b;
    }

    /** The channel before or after this one in the group being watched. */
    private void stepChannel(int by) {
        List<Iptv.Channel> line = host.lineUp();
        if (line.isEmpty()) return;
        int at = 0;
        for (int i = 0; i < line.size(); i++) if (line.get(i).key.equals(host.playing())) at = i;
        host.tune(line.get(((at + by) % line.size() + line.size()) % line.size()));
    }

    /** Back or on a little, on a channel that keeps what it has sent. Others say that they can't. */
    private void wind(long ms) {
        if (!host.canSeek()) { android.widget.Toast.makeText(a, R.string.live_cant_wind, android.widget.Toast.LENGTH_SHORT).show(); return; }
        host.seekBy(ms);
    }

    /**
     * One thing on the menu: a sign in a circle with a word or two under it. At rest the sign is
     * plain white on the picture; under the remote its circle fills white and the sign goes dark.
     */
    private View menuItem(int glyph, String word, final Runnable action) {
        final LinearLayout item = new LinearLayout(a);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setFocusable(true);
        final ImageView sign = new ImageView(a);
        final Glyph g = new Glyph(glyph, Color.WHITE);
        sign.setImageDrawable(g);
        int pad = ui.dp(13);
        sign.setPadding(pad, pad, pad, pad);
        final GradientDrawable full = new GradientDrawable();
        full.setShape(GradientDrawable.OVAL);
        full.setColor(Color.WHITE);
        item.addView(sign, new LinearLayout.LayoutParams(ui.dp(52), ui.dp(52)));
        TextView label = ui.label(word, 13, Color.WHITE, Ui.MEDIUM);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(2);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setShadowLayer(ui.dp(3), 0, ui.dp(1), 0xCC000000);
        label.setPadding(0, ui.dp(5), 0, 0);
        item.addView(label, new LinearLayout.LayoutParams(-1, -2));
        item.setOnFocusChangeListener((v, has) -> {
            sign.setBackground(has ? full : null);
            g.setColor(has ? 0xFF14161B : Color.WHITE);
            label.setTypeface(has ? Ui.BOLD : Ui.MEDIUM);
        });
        item.setOnClickListener(v -> action.run());
        item.setTag(label);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(104), ui.dp(92));
        lp.rightMargin = ui.dp(6);
        menu.addView(item, lp);
        return item;
    }

    /** One of the action tiles: a sign over a word, white under the remote like every button. */
    private TextView actionTile(String sign, String word, Runnable action) {
        TextView t = ui.label(tileText(sign, word), 14, Color.WHITE, Ui.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setLineSpacing(ui.dp(4), 1f);
        t.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8));
        ui.roundButton(t, 12, (Ui.SURFACE & 0x00FFFFFF) | 0xD9000000);
        t.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(128), ui.dp(92));
        lp.rightMargin = ui.dp(12);
        tiles.addView(t, lp);
        return t;
    }

    /** The sign big, the word under it. */
    private static CharSequence tileText(String sign, String word) {
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder(sign);
        b.setSpan(new android.text.style.RelativeSizeSpan(1.9f), 0, sign.length(), 0);
        return b.append('\n').append(word);
    }

    /** The fuller menu's items, made afresh each time it opens so its words are right for this channel. */
    private void fillMenu() {
        menu.removeAllViews();
        final Iptv.Channel now0 = Iptv.of(a).channel(host.playing());
        menuItem(Glyph.SEARCH, a.getString(R.string.live_search), this::searchChannels);
        menuItem(Glyph.LIST, a.getString(R.string.live_tv_guide), () -> show(GUIDE));
        menuItem(Glyph.HISTORY, a.getString(R.string.live_history), this::openHistory);
        capsWord = (TextView) menuItem(Glyph.CAPTIONS, host.label(CAPTIONS), () -> { show(HIDDEN); host.pick(CAPTIONS); }).getTag();
        soundWord = (TextView) menuItem(Glyph.SOUND, host.label(SOUND), () -> { show(HIDDEN); host.pick(SOUND); }).getTag();
        pictureWord = (TextView) menuItem(Glyph.PICTURE, host.label(PICTURE), () -> { show(HIDDEN); host.pick(PICTURE); }).getTag();
        final boolean fav = now0 != null && Iptv.of(a).favorite(now0);
        final View[] star = {null};
        star[0] = menuItem(fav ? Glyph.STAR_ON : Glyph.STAR, a.getString(fav ? R.string.live_in_favorites : R.string.live_add_favorite), () -> {
            if (now0 == null) return;
            Iptv.of(a).setFavorite(now0, !fav);
            int at = menu.indexOfChild(star[0]);
            boolean held = star[0].isFocused();
            fillMenu();
            if (held && at >= 0 && at < menu.getChildCount()) menu.getChildAt(at).requestFocus();
        });
        menuItem(Glyph.GEAR, a.getString(R.string.live_options), () -> { show(HIDDEN); host.showOptions(); });
    }

    /** Find a channel by name, from inside the player. */
    private void searchChannels() {
        final android.widget.EditText box = new android.widget.EditText(a);
        box.setSingleLine(true);
        box.setHint(R.string.live_search_hint);
        FrameLayout frame = new FrameLayout(a);
        frame.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0);
        frame.addView(box);
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.live_search).setView(frame)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    final List<Iptv.Channel> found = Iptv.of(a).search(box.getText().toString().trim(), 40);
                    if (found.isEmpty()) { android.widget.Toast.makeText(a, R.string.live_search_none, android.widget.Toast.LENGTH_SHORT).show(); return; }
                    String[] names = new String[found.size()];
                    for (int i = 0; i < names.length; i++) names[i] = (found.get(i).number > 0 ? found.get(i).number + "  " : "") + found.get(i).name;
                    new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.live_search)
                            .setItems(names, (d2, which) -> { host.tune(found.get(which), found.get(which).group); show(BANNER); })
                            .setNegativeButton(R.string.cancel, null).show();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** A channel in the row: its logo, and what's on under it with how far through. */
    private View channelTile(final Iptv.Channel c, long now) {
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(6));
        boolean here = c.key.equals(host.playing());
        t.setBackground(tileLook(here));
        t.setFocusable(true);
        t.setOnFocusChangeListener((v, has) -> Ui.lift(v, has));
        t.setOnClickListener(v -> { host.tune(c); show(BANNER); });
        ImageView mark = new ImageView(a);
        mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
        t.addView(mark, new LinearLayout.LayoutParams(-1, 0, 1));
        LiveGuide.Show on = LiveGuide.of(a).at(c.key, now);
        String name = on != null ? on.title : c.name;
        TextView line = ui.label(name, 13, Color.WHITE, Ui.MEDIUM);
        line.setSingleLine(true);
        line.setEllipsize(TextUtils.TruncateAt.END);
        line.setGravity(Gravity.CENTER);
        t.addView(line, new LinearLayout.LayoutParams(-1, -2));
        Bar b = new Bar(a, false);
        b.set(on == null ? -1f : part(on, now));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, ui.dp(3));
        blp.topMargin = ui.dp(4);
        t.addView(b, blp);
        if (!c.logo.isEmpty()) images.load(mark, c.logo, ui.dp(140), true, null);
        else { line.setText(c.name); }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(168), ui.dp(92));
        lp.rightMargin = ui.dp(12);
        tiles.addView(t, lp);
        return t;
    }

    /** A surface at rest; under the remote, lighter and banded with the accent. The playing channel is underlined. */
    private android.graphics.drawable.Drawable tileLook(boolean playing) {
        StateListDrawable d = new StateListDrawable();
        GradientDrawable focused = ui.round(lighter(Ui.SURFACE), 12);
        focused.setStroke(Math.max(4, ui.dp(3)), Ui.ACCENT);
        d.addState(new int[]{android.R.attr.state_focused}, focused);
        GradientDrawable rest = ui.round((Ui.SURFACE & 0x00FFFFFF) | 0xD9000000, 12);
        if (playing) rest.setStroke(Math.max(2, ui.dp(1.5f)), Ui.ACCENT);
        d.addState(new int[]{}, rest);
        return d;
    }

    private static int lighter(int c) {
        int r = Math.min(255, Color.red(c) + 40), g = Math.min(255, Color.green(c) + 40), b = Math.min(255, Color.blue(c) + 44);
        return Color.rgb(r, g, b);
    }

    /** What the row was last built for: the channel playing and which list. Built again only when that changes, or a minute on. */
    private String tilesFor = "";
    private long tilesAt;
    private List<Iptv.Channel> tileLine = new ArrayList<>();
    private int tileStart, tilesMade;
    private static final int TILES_AT_ONCE = 14;

    private void fillTiles() { fillTiles(false); }

    private void fillTiles(boolean always) {
        String wanted = host.playing() + "|" + showingHistory;
        long now = System.currentTimeMillis();
        if (!always && wanted.equals(tilesFor) && now - tilesAt < 60_000 && tiles.getChildCount() > 0) return;
        tilesFor = wanted;
        tilesAt = now;
        View had = tiles.findFocus();
        rowFocusAt = had == null ? -1 : tiles.indexOfChild(had);
        tiles.removeAllViews();
        playTile = actionTile(host.paused() ? "▶" : "❚❚", a.getString(host.paused() ? R.string.live_resume : R.string.live_pause), () -> { host.togglePlay(); fill(); });
        guideTile = actionTile("▦", a.getString(R.string.live_tv_guide), () -> show(GUIDE));
        historyTile = actionTile("↺", a.getString(showingHistory ? R.string.live_this_group : R.string.live_history), () -> {
            showingHistory = !showingHistory;
            fillTiles(true);
            if (historyTile != null) historyTile.requestFocus();
        });
        actionTile("⋯", a.getString(R.string.live_options), () -> { show(HIDDEN); host.showOptions(); });
        tileLine = showingHistory ? Iptv.of(a).recent() : host.lineUp();
        // The group starts at the channel playing and goes round, so the ones after it are a
        // press away and the guide and history tiles stay in sight.
        tileStart = 0;
        if (!showingHistory) for (int i = 0; i < tileLine.size(); i++) if (tileLine.get(i).key.equals(host.playing())) tileStart = i;
        tilesMade = 0;
        moreTiles();
        tileStrip.scrollTo(0, 0);
        // Rebuilt under the remote: it stays where it was (the same place along the row), not nowhere.
        if (rowFocusAt >= 0 && state == ROW) {
            View back = tiles.getChildAt(Math.min(rowFocusAt, tiles.getChildCount() - 1));
            if (back != null) back.requestFocus();
        }
    }

    /** Where along the row the remote was before the row was rebuilt; -1 when it wasn't on the row. */
    private int rowFocusAt = -1;

    /** Puts the remote back on the row: where it was, else the guide tile. */
    private void focusRow() {
        View to = rowFocusAt >= 0 && rowFocusAt < tiles.getChildCount() ? tiles.getChildAt(rowFocusAt) : guideTile;
        if (to == null) to = timeline;
        to.requestFocus();
        stillThere();
    }

    /** A few more channels on the end of the row; called again as the remote nears the last one. */
    private void moreTiles() {
        long now = System.currentTimeMillis();
        int upTo = Math.min(tileLine.size(), tilesMade + TILES_AT_ONCE);
        for (; tilesMade < upTo; tilesMade++) {
            final int n = tilesMade;
            View t = channelTile(tileLine.get((tileStart + n) % tileLine.size()), now);
            t.setOnFocusChangeListener((v, has) -> {
                Ui.lift(v, has);
                if (has && n >= tilesMade - 3 && tilesMade < tileLine.size()) v.post(this::moreTiles);
            });
        }
    }

    /** OK twice, quickly: the channels watched lately, with the one before this ready to go back to. */
    private void openHistory() {
        showingHistory = true;
        if (state != ROW) show(ROW); else fillTiles();
        // Action tiles first (four), then the history: this channel, then the one before it.
        int previous = 4 + (tileLine.size() > 1 && tileLine.get(0).key.equals(host.playing()) ? 1 : 0);
        View pick = tiles.getChildCount() > previous ? tiles.getChildAt(previous) : historyTile;
        if (pick != null) pick.requestFocus();
        stillThere();
    }

    /**
     * The channel's name sits after the times, never so long that it pushes the tags away. Held
     * upright there's no room left on that line, so it has one of its own above the show.
     */
    private void placeName() {
        LinearLayout meta = (LinearLayout) times.getParent(), words = (LinearLayout) meta.getParent();
        android.util.DisplayMetrics dm = a.getResources().getDisplayMetrics();
        boolean upright = dm.heightPixels > dm.widthPixels;
        channelName.setMaxWidth(upright ? Integer.MAX_VALUE : ui.dp(360));
        if (upright != (channelName.getParent() == words)) {
            ((ViewGroup) channelName.getParent()).removeView(channelName);
            if (upright) words.addView(channelName, 0, new LinearLayout.LayoutParams(-1, -2));
            else meta.addView(channelName, meta.indexOfChild(tags), new LinearLayout.LayoutParams(-2, -2));
        }
        if (upright) channelName.setPadding(0, 0, 0, ui.dp(2));
    }

    /** Puts what's on now into the banner. */
    private void fill() {
        Iptv.Channel c = Iptv.of(a).channel(host.playing());
        if (c == null) return;
        long now = System.currentTimeMillis();
        LiveGuide g = LiveGuide.of(a);
        LiveGuide.Show on = g.at(c.key, now), next = g.after(c.key, now);
        String number = c.number > 0 ? c.number + "  " : "";
        if (on != null) {
            showTitle.setText(on.title);
            times.setText(span(on));
            times.setVisibility(View.VISIBLE);
            showBar.setVisibility(View.VISIBLE);
            showBar.set(part(on, now));
            left.setText(a.getString(R.string.live_minutes_left, (int) Math.max(1, (on.end - now) / 60_000L)));
            about.setText(on.about);
            about.setVisibility(on.about.isEmpty() || state != BANNER ? View.GONE : View.VISIBLE);
            channelName.setText(number + c.name);
            channelName.setPadding(ui.dp(22), 0, ui.dp(10), 0);
            timeline.set(part(on, now));
        } else {
            showTitle.setText(c.name);
            times.setVisibility(View.GONE);
            showBar.setVisibility(View.GONE);
            left.setText(LiveGuide.of(a).busy() ? a.getString(R.string.live_guide_loading) : LiveGuide.of(a).any() ? a.getString(R.string.live_no_info) : "");
            about.setVisibility(View.GONE);
            channelName.setText(number.isEmpty() ? LiveTv.groupName(a, c.group) : number.trim());
            channelName.setPadding(left.getText().length() > 0 ? ui.dp(22) : 0, 0, ui.dp(10), 0);
            timeline.set(-1f);
        }
        placeName();
        timeline.paused = host.paused();
        timeline.invalidate();
        upNext.setText(next == null ? "" : span(next) + "    " + next.title);
        upNext.setVisibility(next == null ? View.GONE : View.VISIBLE);
        tags.removeAllViews();
        List<String> all = new ArrayList<>(host.facts());
        if (on != null && on.live) all.add(0, a.getString(R.string.live_tag_live));
        if (on != null && on.fresh) all.add(0, a.getString(R.string.live_tag_new));
        for (String t : all) {
            TextView tag = ui.label(t.toUpperCase(Locale.getDefault()), 11, Color.WHITE, Ui.BOLD);
            GradientDrawable box = ui.round(0x33FFFFFF, 4);
            box.setStroke(Math.max(1, ui.dp(1)), 0x99FFFFFF);
            tag.setBackground(box);
            tag.setPadding(ui.dp(6), ui.dp(1), ui.dp(6), ui.dp(1));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = ui.dp(6);
            tags.addView(tag, lp);
        }
        if (!c.logo.isEmpty()) images.load(logo, c.logo, ui.dp(128), true, null);
        else logo.setImageDrawable(null);
        logo.setVisibility(c.logo.isEmpty() ? View.GONE : View.VISIBLE);
        if (playTile != null) playTile.setText(tileText(host.paused() ? "▶" : "❚❚", a.getString(host.paused() ? R.string.live_resume : R.string.live_pause)));
        if (pauseButton != null) {
            boolean lit = pauseButton.isFocused();
            pauseButton.setImageDrawable(new Glyph(host.paused() ? Glyph.PLAY : Glyph.PAUSE, lit ? 0xFF14161B : Color.WHITE));
            pauseButton.setContentDescription(a.getString(host.paused() ? R.string.live_resume : R.string.live_pause));
        }
        if (capsWord != null) capsWord.setText(host.label(CAPTIONS));
        if (soundWord != null) soundWord.setText(host.label(SOUND));
        if (pictureWord != null) pictureWord.setText(host.label(PICTURE));
        if (state == GUIDE && grid != null) focusInfo();
    }

    private String span(LiveGuide.Show s) {
        return clock.format(new Date(s.start)) + " – " + clock.format(new Date(s.end));
    }

    private static float part(LiveGuide.Show s, long now) {
        return Math.max(0f, Math.min(1f, (now - s.start) / (float) Math.max(1, s.end - s.start)));
    }

    // ================================================================ moving between states

    /** Changes what is on screen. */
    void show(int to) {
        main.removeCallbacks(hide);
        int was = state;
        state = to;
        if (to != GUIDE && guide != null && guide.getVisibility() == View.VISIBLE) {
            guide.setVisibility(View.GONE);
            host.videoIn(null);
        }
        if (to == HIDDEN) {
            if (banner.getVisibility() == View.VISIBLE) banner.animate().alpha(0f).setDuration(Motion.FAST).withEndAction(() -> banner.setVisibility(View.GONE)).start();
            root.requestFocus();
            main.removeCallbacks(ticker);
            return;
        }
        if (to == GUIDE) {
            banner.setVisibility(View.GONE);
            openGuide();
        } else {
            boolean row = to == ROW, buttons = to == TRANSPORT, more = to == MENU;
            timeline.setVisibility(row || buttons || more ? View.VISIBLE : View.GONE);
            timeline.setFocusable(false); // Up from the row is the playback buttons now; a tap on it still pauses
            tileStrip.setVisibility(row ? View.VISIBLE : View.GONE);
            transport.setVisibility(buttons ? View.VISIBLE : View.GONE);
            menuStrip.setVisibility(more ? View.VISIBLE : View.GONE);
            if (more) { fillMenu(); menuStrip.scrollTo(0, 0); }
            if (row && (was != ROW || tiles.getChildCount() == 0)) fillTiles();
            banner.animate().cancel();
            if (banner.getVisibility() != View.VISIBLE) { banner.setAlpha(0f); banner.setVisibility(View.VISIBLE); }
            banner.animate().alpha(1f).setDuration(Motion.FAST).start();
            fill();
            if (row && guideTile != null && !byTouch) {
                // Back from the buttons or the menu, the remote lands where it left the row.
                if (was == TRANSPORT || was == MENU) focusRow(); else if (was != ROW) guideTile.requestFocus();
            }
            if (buttons && was != TRANSPORT && !byTouch) pauseButton.requestFocus();
            if (more && !byTouch && menu.getChildCount() > 0) menu.getChildAt(0).requestFocus();
            if (!row && !buttons && !more) root.requestFocus();
            stillThere();
        }
        main.removeCallbacks(ticker);
        main.postDelayed(ticker, 30_000);
    }

    /** Something was pressed: the banner and row stay a while longer. */
    void stillThere() {
        main.removeCallbacks(hide);
        if (state == BANNER) main.postDelayed(hide, BANNER_MS);
        else if ((state == ROW || state == TRANSPORT || state == MENU) && !host.paused()) main.postDelayed(hide, ROW_MS);
    }

    /** A new channel is playing: say what it is, briefly. */
    void tuned() {
        if (state == GUIDE) { if (grid != null) { grid.invalidate(); focusInfo(); } return; }
        if (state == ROW) { fillTiles(); fill(); stillThere(); return; }
        if (state == TRANSPORT) { fill(); stillThere(); return; }
        if (state == MENU) { fillMenu(); fill(); stillThere(); return; }
        show(BANNER);
    }

    /** The guide arrived or changed. */
    void guideChanged() {
        if (state == HIDDEN) return;
        fill();
        if (state == ROW) fillTiles();
        if (grid != null) grid.invalidate();
    }

    /** The player started or stopped: the pause tile and the timeline say which. */
    void playingChanged() {
        if (state == BANNER || state == ROW || state == TRANSPORT || state == MENU) { fill(); stillThere(); }
    }

    /** A tap on the picture: the row for a finger (it has every control), or away if it's up. */
    /** A tap on the picture brings the row, as OK does on a remote; a second tap puts everything away. */
    void tapped() {
        byTouch = true;
        show(state == HIDDEN ? ROW : HIDDEN);
    }

    /**
     * A swipe up or down while the row is showing, which is Up or Down on a remote: up for the
     * playback buttons, down for the fuller menu, and the other way to come back to the row.
     *
     * @return false when nothing is showing, so the swipe can change the channel instead
     */
    boolean swiped(boolean up) {
        if (state == HIDDEN || state == GUIDE) return false;
        byTouch = true;
        if (state == TRANSPORT) { if (!up) show(ROW); }
        else if (state == MENU) { if (up) show(ROW); }
        else show(up ? TRANSPORT : MENU);
        return true;
    }

    /**
     * @return {@link #USED} if the key was handled here, {@link #FOR_VIEWS} if it should go to
     *         whatever has focus (moving along the row), {@link #NOT_MINE} if the player should have it
     */
    int onKey(KeyEvent e) {
        int code = e.getKeyCode();
        byTouch = false;
        // A game controller's A is OK too, everywhere here.
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
                || code == KeyEvent.KEYCODE_BUTTON_A;
        boolean back = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_BUTTON_B;
        // A remote with a guide button opens the guide from anywhere.
        if (code == KeyEvent.KEYCODE_GUIDE) { show(state == GUIDE ? HIDDEN : GUIDE); return USED; }
        switch (state) {
            case HIDDEN:
                if (ok) { lastOkAt = e.getEventTime(); show(BANNER); return USED; }
                if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_INFO) { show(code == KeyEvent.KEYCODE_INFO ? BANNER : ROW); return USED; }
                return NOT_MINE;
            case BANNER:
                if (back) { show(HIDDEN); return USED; }
                if (ok && e.getEventTime() - lastOkAt < TWICE_MS) { lastOkAt = 0; openHistory(); return USED; }
                if (ok) lastOkAt = e.getEventTime();
                if (ok || code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_MENU) {
                    if (showingHistory && !ok) { showingHistory = false; }
                    show(ROW);
                    return USED;
                }
                if (code == KeyEvent.KEYCODE_DPAD_UP) { show(HIDDEN); return USED; }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) { stillThere(); return USED; }
                return NOT_MINE;
            case TRANSPORT: {
                stillThere();
                // One step up from the row: Down or Back is the row again.
                if (back || code == KeyEvent.KEYCODE_DPAD_DOWN) { show(ROW); return USED; }
                if (code == KeyEvent.KEYCODE_DPAD_UP) return USED;
                if (code == KeyEvent.KEYCODE_MENU) { show(MENU); return USED; }
                boolean side = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
                View on = transport.findFocus();
                if ((side || ok) && on == null) { pauseButton.requestFocus(); return USED; }
                if (side) {
                    // Along the five buttons and no futher: the ends don't let the remote wander off.
                    int at = transport.indexOfChild(on) + (code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                    if (at >= 0 && at < transport.getChildCount()) transport.getChildAt(at).requestFocus();
                    return USED;
                }
                if (ok) { on.performClick(); return USED; }
                return NOT_MINE;
            }
            case ROW:
                stillThere();
                if (back) { show(HIDDEN); return USED; }
                // The second of two quick OKs that opened the row: the history, not the tile under the remote.
                if (ok && e.getEventTime() - lastOkAt < TWICE_MS) { lastOkAt = 0; openHistory(); return USED; }
                // From the row there are two ways on: Up for the playback buttons, Down for the fuller menu.
                if (code == KeyEvent.KEYCODE_DPAD_UP) { show(TRANSPORT); return USED; }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_MENU) { show(MENU); return USED; }
                boolean moving = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                        || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
                // The remote is never left with nothing under it (the row may have been rebuilt beneath it):
                // the first press puts it back on the row.
                View held = banner.findFocus();
                if ((moving || ok) && held == null) { focusRow(); return USED; }
                // A controller's A presses what is under the remote, as OK does.
                if (code == KeyEvent.KEYCODE_BUTTON_A) { held.performClick(); return USED; }
                if (moving || ok) return FOR_VIEWS;
                return NOT_MINE;
            case MENU: {
                stillThere();
                // One step down from the row: Up or Back is the row again.
                if (back || code == KeyEvent.KEYCODE_DPAD_UP) { show(ROW); return USED; }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) return USED;
                boolean side = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
                View on = menu.findFocus();
                if ((side || ok) && on == null) { if (menu.getChildCount() > 0) menu.getChildAt(0).requestFocus(); return USED; }
                if (side) {
                    int at = menu.indexOfChild(on) + (code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                    if (at >= 0 && at < menu.getChildCount()) menu.getChildAt(at).requestFocus();
                    return USED;
                }
                if (ok) { on.performClick(); return USED; }
                return NOT_MINE;
            }
            case GUIDE:
                if (back) { show(HIDDEN); return USED; }
                if (inGroups && pane != null) { if (pane.key(code)) { focusInfo(); return USED; } }
                else if (grid != null && grid.key(code)) { focusInfo(); return USED; }
                return code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_MEDIA_PLAY || code == KeyEvent.KEYCODE_MEDIA_PAUSE ? NOT_MINE : USED;
            default:
                return NOT_MINE;
        }
    }

    // ================================================================ the guide

    private void openGuide() {
        if (guide == null) buildGuide();
        guide.setVisibility(View.VISIBLE);
        guide.setAlpha(0f);
        guide.animate().alpha(1f).setDuration(Motion.FAST).start();
        inGroups = false;
        pane.start();
        grid.start();
        guide.post(this::placePreview);
        focusInfo();
        LiveGuide.of(a).refresh(this::guideChanged);
    }

    private FrameLayout top;
    private View frame;
    private Shade shade;
    private LinearLayout guideColumn;
    private Pane pane;
    /** True while the remote is in the list of groups rather than the grid. */
    private boolean inGroups;
    /** The group whose channels the grid lists: the one playing to begin with, another once one is picked on the left. */
    private String browse = "";

    private void buildGuide() {
        guide = new FrameLayout(a);
        guide.setClickable(true);
        shade = new Shade(a);
        guide.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        top = new FrameLayout(a);
        // A tap on the picture in the corner is back to the whole screen, as Back is on a remote.
        top.setOnClickListener(v -> show(HIDDEN));
        column.addView(top, new LinearLayout.LayoutParams(-1, 0, 42));
        grid = new Grid(a);
        column.addView(grid, new LinearLayout.LayoutParams(-1, 0, 58));
        guideColumn = column;
        guide.addView(column, new FrameLayout.LayoutParams(-1, -1));
        pane = new Pane(a);
        guide.addView(pane, new FrameLayout.LayoutParams(0, -1));

        frame = new View(a);
        GradientDrawable edge = new GradientDrawable();
        edge.setColor(Color.TRANSPARENT);
        edge.setStroke(Math.max(2, ui.dp(1.5f)), 0x55FFFFFF);
        edge.setCornerRadius(ui.dp(10));
        frame.setBackground(edge);
        top.addView(frame, new FrameLayout.LayoutParams(0, 0));

        LinearLayout info = new LinearLayout(a);
        info.setOrientation(LinearLayout.VERTICAL);
        gChannel = ui.label("", 14, Ui.ACCENT, Ui.BOLD);
        gChannel.setSingleLine(true);
        gChannel.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(gChannel);
        gTitle = ui.label("", 26, Color.WHITE, Ui.BOLD);
        gTitle.setMaxLines(2);
        gTitle.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(gTitle);
        LinearLayout meta = new LinearLayout(a);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.setPadding(0, ui.dp(6), 0, ui.dp(8));
        gTimes = ui.label("", 16, Color.WHITE, Ui.MEDIUM);
        meta.addView(gTimes);
        gBar = new Bar(a, false);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ui.dp(70), ui.dp(4));
        blp.setMargins(ui.dp(12), 0, ui.dp(10), 0);
        meta.addView(gBar, blp);
        gLeft = ui.label("", 16, Ui.TEXT_DIM, Ui.MEDIUM);
        meta.addView(gLeft);
        info.addView(meta);
        gAbout = ui.label("", 15, Ui.TEXT_DIM, null);
        gAbout.setMaxLines(4);
        gAbout.setEllipsize(TextUtils.TruncateAt.END);
        gAbout.setLineSpacing(ui.dp(2), 1f);
        info.addView(gAbout);
        top.addView(info, new FrameLayout.LayoutParams(-1, -1));
        root.addView(guide, new FrameLayout.LayoutParams(-1, -1));
        guide.setVisibility(View.GONE);
    }

    /**
     * The picture goes into the guide's corner, at the picture's own shape, with what's under
     * the remote beside it. On a phone held upright the picture goes across the top instead,
     * with the words under it, and the grid takes the rest.
     */
    private void placePreview() {
        if (state != GUIDE) return;
        int gw = guide.getWidth(), gh = guide.getHeight();
        if (gw == 0 || gh == 0) { guide.post(this::placePreview); return; }
        boolean upright = gh > gw;
        int pad = ui.dp(18);
        // A TV often hides a few percent of the picture round the edge. On one, the guide keeps clear of it.
        final int safeX = tvScreen ? Math.round(gw * 0.035f) : 0, safeY = tvScreen ? Math.round(gh * 0.03f) : 0;
        pane.inset(safeX, safeY);
        // The groups go down the left, the whole height. Held upright there is no room beside the grid:
        // the list comes over the grid when it's asked for (left from a channel) and goes when one is picked.
        int paneW = upright ? 0 : Math.min(ui.dp(330), (int) (gw * 0.24f)) + safeX;
        FrameLayout.LayoutParams clp = (FrameLayout.LayoutParams) guideColumn.getLayoutParams();
        FrameLayout.LayoutParams plp = (FrameLayout.LayoutParams) pane.getLayoutParams();
        int paneTop = upright ? top.getBottom() : 0, wantW = upright ? gw : paneW;
        boolean paneOn = !upright || inGroups;
        if (plp.width != wantW || plp.topMargin != paneTop || (pane.getVisibility() == View.VISIBLE) != paneOn) {
            plp.width = wantW;
            plp.topMargin = paneTop;
            pane.setLayoutParams(plp);
            pane.setVisibility(paneOn ? View.VISIBLE : View.GONE);
        }
        if (clp.leftMargin != paneW || clp.rightMargin != safeX || clp.topMargin != safeY) {
            clp.leftMargin = paneW;
            clp.rightMargin = safeX;
            clp.topMargin = safeY;
            clp.bottomMargin = safeY;
            guideColumn.setLayoutParams(clp);
            guideColumn.post(this::placePreview);
            return;
        }
        LinearLayout.LayoutParams tlp = (LinearLayout.LayoutParams) top.getLayoutParams();
        int pw, ph;
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(-1, -1);
        if (upright) {
            pw = gw - 2 * pad;
            ph = pw * 9 / 16;
            // Room for the channel, the show, its times and three lines about it, in whatever size the letters are.
            int words = gChannel.getLineHeight() + gTitle.getLineHeight() + gTimes.getLineHeight() + 3 * gAbout.getLineHeight() + ui.dp(28);
            int wanted = pad + ph + ui.dp(14) + words;
            if (tlp.weight != 0 || tlp.height != wanted) {
                tlp.weight = 0;
                tlp.height = wanted;
                top.setLayoutParams(tlp);
                top.post(this::placePreview);
                return;
            }
            ilp.setMargins(pad + ui.dp(4), pad + ph + ui.dp(14), pad, 0);
            gTitle.setMaxLines(1);
        } else {
            if (tlp.weight != 42) {
                tlp.weight = 42;
                tlp.height = 0;
                top.setLayoutParams(tlp);
                top.post(this::placePreview);
                return;
            }
            int w = top.getWidth(), h = top.getHeight();
            if (w == 0 || h == 0) { top.post(this::placePreview); return; }
            ph = h - 2 * pad;
            pw = ph * 16 / 9;
            if (pw > w * 0.5f) { pw = (int) (w * 0.5f); ph = pw * 9 / 16; }
            ilp.setMargins(pad + pw + ui.dp(26), pad, ui.dp(28), pad);
            gTitle.setMaxLines(2);
        }
        Rect at = new Rect(pad, pad, pad + pw, pad + ph);
        int[] here = new int[2], base = new int[2];
        top.getLocationInWindow(here);
        root.getLocationInWindow(base);
        at.offset(here[0] - base[0], here[1] - base[1]);
        host.videoIn(at);
        shade.hole(at, ui.dp(10));
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(pw + ui.dp(4), ph + ui.dp(4));
        flp.setMargins(pad - ui.dp(2), pad - ui.dp(2), 0, 0);
        frame.setLayoutParams(flp);
        top.getChildAt(1).setLayoutParams(ilp);
        grid.invalidate();
        aboutRoom();
    }

    /** As many lines about the show as there's really room for: whole lines, ending in "…", never one cut through the middle. */
    private void aboutRoom() {
        gAbout.post(() -> {
            View words = (View) gAbout.getParent();
            int room = words.getHeight() - gAbout.getTop();
            if (words.getHeight() == 0 || room <= 0) return;
            int lines = Math.max(1, (int) ((room + gAbout.getLineSpacingExtra()) / gAbout.getLineHeight()));
            if (gAbout.getMaxLines() != lines) gAbout.setMaxLines(lines);
        });
    }

    /** The guide's top shows the show under the remote, not the one playing. */
    private void focusInfo() {
        if (grid == null) return;
        Iptv.Channel c = grid.channel();
        if (c == null) {
            // A group with nothing listed: a locked one, before its PIN.
            if (pane == null || pane.lines.isEmpty()) return;
            gChannel.setText("");
            gTitle.setText(pane.lines.get(pane.at).name);
            gTimes.setText(a.getString(R.string.live_group_locked));
            gBar.setVisibility(View.GONE);
            gLeft.setText("");
            gAbout.setText("");
            return;
        }
        LiveGuide.Show s = grid.show();
        long now = System.currentTimeMillis();
        String number = c.number > 0 ? c.number + "  " : "";
        gChannel.setText(number + c.name);
        if (s == null) {
            gTitle.setText(c.name);
            gTimes.setText(a.getString(LiveGuide.of(a).busy() ? R.string.live_guide_loading : LiveGuide.of(a).any() ? R.string.live_no_info : R.string.live_guide_none));
            gBar.setVisibility(View.GONE);
            gLeft.setText("");
            gAbout.setText("");
            return;
        }
        gTitle.setText(s.title);
        gTimes.setText(span(s));
        boolean on = s.on(now);
        gBar.setVisibility(on ? View.VISIBLE : View.GONE);
        gLeft.setPadding(on ? 0 : ui.dp(14), 0, 0, 0);
        gBar.set(part(s, now));
        long minutes = on ? (s.end - now) / 60_000L : (s.end - s.start) / 60_000L;
        gLeft.setText(a.getString(on ? R.string.live_minutes_left : R.string.live_minutes, (int) Math.max(1, minutes)));
        gAbout.setText(s.about);
        aboutRoom(); // a name on one line leaves more room than a name on two
    }

    /**
     * The grid of channels against time. Drawn rather than built of views: a group of
     * thousands of channels is as quick to move through as one of ten, and the remote's keys
     * are its own.
     */
    final class Grid extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ink = new Paint(Paint.ANTI_ALIAS_FLAG), dim = new Paint(Paint.ANTI_ALIAS_FLAG),
                head = new Paint(Paint.ANTI_ALIAS_FLAG), here = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint();
        private final android.graphics.RectF box = new android.graphics.RectF();
        private List<Iptv.Channel> rows = new ArrayList<>();
        /** Where the drawing has got to while it glides after the remote: the top row, and the start of the hours. */
        private float shownFirst;
        private double shownFrom;
        private android.animation.ValueAnimator glider;
        private String today = "", tagNew, tagLive;
        private long todayAt = -1;
        private final Paint onAccent = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int row, first;
        private long from, focusAt;
        private final int rowH = ui.dp(52), headH = ui.dp(40), gap = ui.dp(3);
        private final java.util.Map<String, android.graphics.Bitmap> logos = new java.util.HashMap<>();
        private final java.util.Set<String> asked = new java.util.HashSet<>();

        Grid(Context c) {
            super(c);
            ink.setColor(Color.WHITE);
            ink.setTextSize(sp(16));
            ink.setTypeface(Ui.MEDIUM);
            dim.setColor(Ui.TEXT_DIM);
            dim.setTextSize(sp(15));
            dim.setTypeface(Ui.MEDIUM);
            head.setColor(Ui.TEXT_DIM);
            head.setTextSize(sp(15));
            head.setTypeface(Ui.MEDIUM);
            here.setColor(Ui.ACCENT);
            here.setTextSize(sp(15));
            here.setTypeface(Ui.BOLD);
            line.setColor(Ui.ACCENT);
            line.setStrokeWidth(Math.max(2, ui.dp(1.5f)));
            onAccent.set(ink);
            onAccent.setColor(Ui.ON_ACCENT);
            small.setTypeface(Ui.BOLD);
            tagNew = a.getString(R.string.live_tag_new);
            tagLive = a.getString(R.string.live_tag_live);
        }

        private float sp(float v) {
            TextView probe = new TextView(a);
            ui.text(probe, v);
            return probe.getTextSize();
        }

        /** Opens on the channel playing, at now. */
        void start() {
            browse = host.group();
            rows = host.lineUp();
            settle();
        }

        /** Lists another group's channels, without changing what is playing. */
        void list(String group, List<Iptv.Channel> channels) {
            browse = group;
            rows = channels;
            logos.clear();
            asked.clear();
            settle();
        }

        private void settle() {
            row = 0;
            for (int i = 0; i < rows.size(); i++) if (rows.get(i).key.equals(host.playing())) row = i;
            long now = System.currentTimeMillis();
            from = now - now % HALF_HOUR;
            focusAt = now;
            first = Math.max(0, row - 1);
            shownFirst = first;
            shownFrom = from;
            if (glider != null) glider.cancel();
            invalidate();
        }

        Iptv.Channel channel() { return rows.isEmpty() ? null : rows.get(row); }

        LiveGuide.Show show() {
            Iptv.Channel c = channel();
            return c == null ? null : LiveGuide.of(a).at(c.key, focusAt);
        }

        private int visible() { return Math.max(1, (getHeight() - headH) / rowH); }

        private long span() { return getWidth() > getHeight() * 1.4f ? 4 * HALF_HOUR : 3 * HALF_HOUR; }

        private int nameW() { return getWidth() > getHeight() * 1.4f ? (int) (getWidth() * 0.34f) : (int) (getWidth() * 0.26f); }

        boolean key(int code) {
            // An empty group (a locked one, before its PIN) has nothing to move through: only the way back to the groups.
            if (rows.isEmpty()) { if (code == KeyEvent.KEYCODE_DPAD_LEFT) { toGroups(); return true; } return false; }
            LiveGuide.Show s = show();
            long now = System.currentTimeMillis();
            // Left from what is on now goes to the groups. Shows already over are still a key away: rewind steps back through them.
            if (code == KeyEvent.KEYCODE_DPAD_LEFT && focusAt <= now + 60_000L && (s == null || s.start <= now)) { toGroups(); return true; }
            if (code == KeyEvent.KEYCODE_MEDIA_REWIND) code = KeyEvent.KEYCODE_DPAD_LEFT;
            if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) code = KeyEvent.KEYCODE_DPAD_RIGHT;
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_UP: return moveRow(-1);
                case KeyEvent.KEYCODE_DPAD_DOWN: return moveRow(1);
                case KeyEvent.KEYCODE_CHANNEL_UP: case KeyEvent.KEYCODE_PAGE_UP: return moveRow(-visible());
                case KeyEvent.KEYCODE_CHANNEL_DOWN: case KeyEvent.KEYCODE_PAGE_DOWN: return moveRow(visible());
                case KeyEvent.KEYCODE_DPAD_RIGHT: {
                    LiveGuide.Show next = LiveGuide.of(a).after(channel().key, focusAt);
                    long to = next != null ? next.start : Math.max(focusAt, from) + HALF_HOUR;
                    if (to > now + 13 * 60 * 60_000L) return true;
                    focusAt = to;
                    while (focusAt >= from + span() - HALF_HOUR / 2) from += HALF_HOUR;
                    glide();
                    return true;
                }
                case KeyEvent.KEYCODE_DPAD_LEFT: {
                    long to = s != null ? s.start - 1 : Math.min(focusAt, from + span()) - HALF_HOUR;
                    LiveGuide.Show before = LiveGuide.of(a).at(channel().key, to);
                    if (before != null) to = Math.max(before.start, to - 1);
                    long floor = now - now % HALF_HOUR - 2 * 60 * 60_000L;
                    if (to < floor) return true;
                    focusAt = Math.max(to, floor);
                    while (focusAt < from) from -= HALF_HOUR;
                    glide();
                    return true;
                }
                case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER: case KeyEvent.KEYCODE_BUTTON_A:
                    choose();
                    return true;
                default: return false;
            }
        }

        /** OK on another channel plays it in the corner; OK on the one playing goes back to it full screen. */
        private void choose() {
            Iptv.Channel c = channel();
            if (c == null) return;
            if (c.key.equals(host.playing())) { LiveControls.this.show(HIDDEN); return; }
            host.tune(c, browse);
            invalidate();
            if (pane != null) pane.invalidate();
        }

        private boolean moveRow(int by) {
            int to = Math.max(0, Math.min(rows.size() - 1, row + by));
            if (to == row) return true;
            row = to;
            // A row of what's next stays in view past the focus, so the remote never runs into the edge.
            int seen = visible();
            if (row <= first && first > 0) first = Math.max(0, row - 1);
            if (row >= first + seen - 1) first = Math.min(Math.max(0, rows.size() - seen), row - seen + 2);
            first = Math.max(0, first);
            glide();
            return true;
        }

        /** A finger on the guide: where it went down, where the guide was then, and whether it has moved enough to be a drag. */
        private float downX, downY, firstThen;
        private double fromThen;
        private boolean dragging;
        private android.view.VelocityTracker speed;

        private float lastRow() { return Math.max(0, rows.size() - visible()); }

        /**
         * Drag up and down through the channels and sideways through the hours, with a flick
         * carrying on a little after the finger lifts. A plain tap picks a programme, and a
         * second tap on the same one plays its channel.
         */
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int what = e.getActionMasked();
            if (what == MotionEvent.ACTION_DOWN) {
                if (glider != null) glider.cancel();
                downX = e.getX(); downY = e.getY();
                firstThen = shownFirst; fromThen = shownFrom;
                dragging = false;
                if (speed != null) speed.recycle();
                speed = android.view.VelocityTracker.obtain();
                speed.addMovement(e);
                return true;
            }
            if (speed != null) speed.addMovement(e);
            if (what == MotionEvent.ACTION_MOVE) {
                float dx = e.getX() - downX, dy = e.getY() - downY;
                int slop = android.view.ViewConfiguration.get(a).getScaledTouchSlop();
                if (!dragging && Math.abs(dx) < slop && Math.abs(dy) < slop) return true;
                if (!dragging) { dragging = true; getParent().requestDisallowInterceptTouchEvent(true); }
                shownFirst = Math.max(0, Math.min(lastRow(), firstThen - dy / rowH));
                if (downX > nameW()) shownFrom = hours(fromThen - dx / perMs());
                invalidate();
                return true;
            }
            if (what == MotionEvent.ACTION_CANCEL) { dragging = false; return true; }
            if (what != MotionEvent.ACTION_UP) return true;
            if (dragging) {
                dragging = false;
                speed.computeCurrentVelocity(1000);
                // A flick goes on for about a third of a second's worth of its speed.
                float on = -speed.getYVelocity() * 0.3f / rowH;
                first = Math.round(Math.max(0, Math.min(lastRow(), shownFirst + on)));
                double to = downX > nameW() ? hours(shownFrom + speed.getXVelocity() * -0.3f / perMs()) : shownFrom;
                from = Math.round(to / HALF_HOUR) * HALF_HOUR;
                // The row under the remote comes along, so a remote picked up next starts from what is on screen.
                if (row < first || row >= first + visible()) row = Math.min(rows.size() - 1, first);
                if (focusAt < from || focusAt >= from + span()) focusAt = Math.max(from, System.currentTimeMillis() - 2 * 60 * 60_000L);
                glide(Math.abs(on) > 2 ? 420 : 170);
                focusInfo();
                return true;
            }
            int r = first + (int) ((e.getY() - headH) / rowH);
            if (e.getY() < headH || r < 0 || r >= rows.size()) return true;
            float x = e.getX();
            long t = x <= nameW() ? System.currentTimeMillis() : from + (long) ((x - nameW()) / (getWidth() - nameW()) * span());
            boolean same = r == row && (show() == null || show().on(t));
            if (inGroups) { inGroups = false; pane.invalidate(); placePreview(); }
            row = r;
            focusAt = Math.max(t, System.currentTimeMillis() - 2 * 60 * 60_000L);
            if (same) choose();
            invalidate();
            focusInfo();
            return true;
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight(), names = nameW();
            if (w == 0 || rows.isEmpty()) return;
            long now = System.currentTimeMillis(), span = span(), fromT = (long) shownFrom;
            float perMs = (w - names - ui.dp(16)) / (float) span;
            int left = names;

            // The clock and the half hours along the top.
            if (now / 60_000L != todayAt) {
                todayAt = now / 60_000L;
                today = DateUtils.formatDateTime(a, now, DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_ALL
                        | DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_NO_YEAR | DateUtils.FORMAT_SHOW_TIME);
            }
            here.setTextSize(head.getTextSize());
            c.drawText(fit(today, here, names - ui.dp(30)), ui.dp(24), headH * 0.62f, here);
            c.save();
            c.clipRect(left, 0, w, headH);
            for (long t = fromT - fromT % HALF_HOUR; t < fromT + span; t += HALF_HOUR) {
                float x = left + (t - fromT) * perMs;
                c.drawText(clock.format(new Date(t)), x + ui.dp(8), headH * 0.62f, head);
            }
            c.restore();
            fill.setColor(0x33FFFFFF);
            c.drawRect(left, headH - ui.dp(1), w, headH, fill);

            // Rows slide into place rather than jump: drawn from where the glide has got to.
            int seen = visible(), base = (int) Math.floor(shownFirst);
            float shift = (shownFirst - base) * rowH;
            String none = a.getString(LiveGuide.of(a).busy() ? R.string.live_guide_loading : LiveGuide.of(a).any() ? R.string.live_no_info : R.string.live_guide_none);
            c.save();
            c.clipRect(0, headH, w, h);
            int lastY = headH;
            for (int i = 0; i <= seen && base + i < rows.size(); i++) {
                if (base + i < 0) continue;
                Iptv.Channel ch = rows.get(base + i);
                int y = (int) (headH + i * rowH - shift);
                lastY = y + rowH;
                boolean focused = base + i == row && !inGroups, playing = ch.key.equals(host.playing());
                drawName(c, ch, y, names, playing, focused);
                c.save();
                c.clipRect(left, headH, w, h);
                boolean any = false;
                for (LiveGuide.Show s : LiveGuide.of(a).shows(ch.key)) {
                    if (s.end <= fromT || s.start >= fromT + span) continue;
                    any = true;
                    float x0 = left + (s.start - fromT) * perMs, x1 = left + (s.end - fromT) * perMs;
                    boolean on = focused && s.on(focusAt);
                    cell(c, Math.max(x0, left - ui.dp(8)), y, Math.min(x1, w + ui.dp(8)), s.title, on, focused, s.on(now), s.fresh ? tagNew : s.live ? tagLive : null);
                }
                if (!any) cell(c, left, y, left + span * perMs, none, focused, focused, false, null);
                c.restore();
            }
            c.restore();

            // Now: a line in the accent through every row, with a dot where it meets the hours.
            if (now >= fromT && now < fromT + span) {
                float x = left + (now - fromT) * perMs;
                c.drawLine(x, headH - ui.dp(4), x, Math.min(h, lastY), line);
                fill.setColor(Ui.ACCENT);
                c.drawCircle(x, headH - ui.dp(4), ui.dp(4), fill);
            }
        }

        private float perMs() { return (getWidth() - nameW() - ui.dp(16)) / (float) span(); }

        /** Keeps the start of the hours inside what the guide covers: two hours back, thirteen on. */
        private double hours(double t) {
            long now = System.currentTimeMillis(), floor = now - now % HALF_HOUR - 2 * 60 * 60_000L;
            return Math.max(floor, Math.min(now + 13 * 60 * 60_000L - span(), t));
        }

        private void glide() { glide(170); }

        /** Moves what is drawn toward where the remote or the finger has put it, quickly and without a jump. */
        private void glide(int ms) {
            final float r0 = shownFirst, r1 = first;
            final double f0 = shownFrom, f1 = from;
            if (glider != null) glider.cancel();
            if (r0 == r1 && f0 == f1) { invalidate(); return; }
            glider = android.animation.ValueAnimator.ofFloat(0f, 1f);
            glider.setDuration(ms);
            glider.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
            glider.addUpdateListener(v -> {
                float p = (float) v.getAnimatedValue();
                shownFirst = r0 + (r1 - r0) * p;
                shownFrom = f0 + (f1 - f0) * p;
                invalidate();
            });
            glider.start();
        }

        private void drawName(Canvas c, Iptv.Channel ch, int y, int names, boolean playing, boolean focused) {
            int pad = ui.dp(20), logoW = ui.dp(54), mid = y + rowH / 2;
            if (focused) {
                fill.setColor(0x1FFFFFFF);
                box.set(ui.dp(10), y + gap, names - ui.dp(6), y + rowH - gap);
                c.drawRoundRect(box, ui.dp(8), ui.dp(8), fill);
            }
            android.graphics.Bitmap mark = logo(ch);
            // A channel with no logo gives its name the logo's room.
            int textX = ch.logo.isEmpty() ? pad : pad + logoW + ui.dp(12);
            if (mark != null) {
                float scale = Math.min(logoW / (float) mark.getWidth(), (rowH - ui.dp(16)) / (float) mark.getHeight());
                float bw = mark.getWidth() * scale, bh = mark.getHeight() * scale;
                box.set(pad + (logoW - bw) / 2, mid - bh / 2, pad + (logoW + bw) / 2, mid + bh / 2);
                c.drawBitmap(mark, null, box, null);
            }
            Paint p = playing ? here : ink;
            p.setTextSize(ink.getTextSize());
            String name = (ch.number > 0 ? ch.number + "  " : "") + ch.name;
            float room = names - textX - ui.dp(30);
            if (room < ui.dp(90)) {
                // Narrow (a phone held upright): the logo says it, or the name has the whole column.
                if (mark == null) c.drawText(fit(name, p, names - pad - ui.dp(30)), pad, mid + p.getTextSize() * 0.35f, p);
            } else {
                c.drawText(fit(name, p, room), textX, mid + p.getTextSize() * 0.35f, p);
            }
            if (playing) {
                // The one playing: a small play mark at the end of its name.
                android.graphics.Path tri = new android.graphics.Path();
                float tx = names - ui.dp(22), s = ui.dp(6);
                tri.moveTo(tx, mid - s);
                tri.lineTo(tx + s * 1.5f, mid);
                tri.lineTo(tx, mid + s);
                tri.close();
                fill.setColor(Ui.ACCENT);
                c.drawPath(tri, fill);
            }
        }

        private void cell(Canvas c, float x0, int y, float x1, String title, boolean under, boolean rowFocused, boolean airing, String tag) {
            box.set(x0 + gap, y + gap, x1 - gap, y + rowH - gap);
            if (box.width() < ui.dp(4)) return;
            if (under) {
                fill.setColor(Ui.ACCENT);
                c.drawRoundRect(box, ui.dp(6), ui.dp(6), fill);
            } else {
                fill.setColor(rowFocused ? 0x40FFFFFF : airing ? 0x2EFFFFFF : 0x1AFFFFFF);
                c.drawRoundRect(box, ui.dp(6), ui.dp(6), fill);
            }
            Paint p = under ? onAccent : ink;
            float room = box.width() - ui.dp(24);
            if (room <= ui.dp(10)) return;
            String shown = fit(title, p, tag != null ? room - ui.dp(40) : room);
            float tx = box.left + ui.dp(12), ty = box.centerY() + p.getTextSize() * 0.35f;
            c.save();
            c.clipRect(box);
            c.drawText(shown, tx, ty, p);
            if (tag != null && room > ui.dp(80)) {
                small.setColor(p.getColor());
                small.setTextSize(p.getTextSize() * 0.68f);
                c.drawText(tag, tx + p.measureText(shown) + ui.dp(8), ty - p.getTextSize() * 0.3f, small);
            }
            c.restore();
        }

        private String fit(String s, Paint p, float room) {
            if (room <= 0) return "";
            if (p.measureText(s) <= room) return s;
            int n = p.breakText(s, true, room - p.measureText("…"), null);
            return n <= 0 ? "" : s.substring(0, n).trim() + "…";
        }

        /** A channel's logo, fetched once and kept while the guide is open. */
        private android.graphics.Bitmap logo(final Iptv.Channel ch) {
            if (ch.logo.isEmpty()) return null;
            android.graphics.Bitmap had = logos.get(ch.logo);
            if (had != null || !asked.add(ch.logo)) return had;
            final ImageView holder = new ImageView(a);
            holder.setLayoutParams(new ViewGroup.LayoutParams(ui.dp(54), ui.dp(36)));
            images.load(holder, ch.logo, ui.dp(108), true, () -> {
                android.graphics.drawable.Drawable d = holder.getDrawable();
                if (d instanceof android.graphics.drawable.BitmapDrawable) {
                    logos.put(ch.logo, ((android.graphics.drawable.BitmapDrawable) d).getBitmap());
                    invalidate();
                }
            });
            return null;
        }
    }

    private void toGroups() {
        if (pane == null || pane.lines.isEmpty()) return;
        inGroups = true;
        pane.invalidate();
        grid.invalidate();
        placePreview();
    }

    /** A group in the list on the left: what it's called, how many channels, and the channels themselves. */
    private static final class Line {
        String id, name;
        List<Iptv.Channel> channels;
        boolean locked;
    }

    /**
     * The groups, down the left of the guide: favorites and the channels watched lately first,
     * then the provider's groups in its own order, each with how many channels it has. Moving
     * through the list shows each group's channels in the grid beside it straight away; right or
     * OK goes into them. Nothing changes on the picture until a channel is picked.
     */
    final class Pane extends View {
        final List<Line> lines = new ArrayList<>();
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), name = new Paint(Paint.ANTI_ALIAS_FLAG), count = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF box = new android.graphics.RectF();
        private final java.util.Set<String> opened = new java.util.HashSet<>();
        private final int rowH = ui.dp(46);
        private int at, first;
        /** Room kept clear at the left and top, for a TV that hides its edges. */
        private int insetX, insetY;

        void inset(int x, int y) { if (x != insetX || y != insetY) { insetX = x; insetY = y; invalidate(); } }
        private float shownFirst;
        private android.animation.ValueAnimator glider;

        Pane(Context c) {
            super(c);
            TextView probe = new TextView(a);
            ui.text(probe, 16);
            name.setTextSize(probe.getTextSize());
            name.setTypeface(Ui.MEDIUM);
            ui.text(probe, 14);
            count.setTextSize(probe.getTextSize());
            count.setTypeface(Ui.MEDIUM);
            count.setTextAlign(Paint.Align.RIGHT);
        }

        /** Reads the groups afresh and puts the list on the one being watched. */
        void start() {
            lines.clear();
            Iptv tv = Iptv.of(a);
            add(LiveTv.FAVORITES, tv.favorites(), false);
            add(LiveTv.RECENT, tv.recent(), false);
            for (Iptv.Group g : tv.groups(false)) {
                Line l = new Line();
                l.id = l.name = g.name;
                l.channels = g.channels;
                l.locked = g.locked;
                lines.add(l);
            }
            String on = host.group();
            opened.add(LiveTv.groupName(a, on)); // already being watched: its PIN was given on the way in
            at = 0;
            for (int i = 0; i < lines.size(); i++) if (lines.get(i).id.equals(on) || lines.get(i).name.equals(LiveTv.groupName(a, on))) at = i;
            first = Math.max(0, at - 3);
            shownFirst = first;
            invalidate();
        }

        private void add(String id, List<Iptv.Channel> channels, boolean locked) {
            if (channels.isEmpty()) return;
            Line l = new Line();
            l.id = id;
            l.name = LiveTv.groupName(a, id);
            l.channels = channels;
            l.locked = locked;
            lines.add(l);
        }

        private boolean shut(Line l) { return l.locked && !opened.contains(l.name); }

        private int visible() { return Math.max(1, (getHeight() - 2 * insetY) / rowH); }

        /** Shows the group under the remote in the grid. A locked one shows nothing until its PIN is given. */
        private void preview() {
            Line l = lines.get(at);
            grid.list(l.id, shut(l) ? new ArrayList<Iptv.Channel>() : l.channels);
        }

        boolean key(int code) {
            if (lines.isEmpty()) return false;
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_UP: return move(-1);
                case KeyEvent.KEYCODE_DPAD_DOWN: return move(1);
                case KeyEvent.KEYCODE_CHANNEL_UP: case KeyEvent.KEYCODE_PAGE_UP: return move(-visible());
                case KeyEvent.KEYCODE_CHANNEL_DOWN: case KeyEvent.KEYCODE_PAGE_DOWN: return move(visible());
                case KeyEvent.KEYCODE_DPAD_LEFT: return true; // nothing further left
                case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER: case KeyEvent.KEYCODE_BUTTON_A:
                    enter();
                    return true;
                default: return false;
            }
        }

        private boolean move(int by) {
            int to = Math.max(0, Math.min(lines.size() - 1, at + by));
            if (to == at) return true;
            at = to;
            int seen = visible();
            if (at <= first && first > 0) first = Math.max(0, at - 1);
            if (at >= first + seen - 1) first = Math.min(Math.max(0, lines.size() - seen), at - seen + 2);
            first = Math.max(0, first);
            preview();
            final float from = shownFirst, target = first;
            if (glider != null) glider.cancel();
            if (from == target) { invalidate(); return true; }
            glider = android.animation.ValueAnimator.ofFloat(0f, 1f);
            glider.setDuration(150);
            glider.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
            glider.addUpdateListener(v -> { shownFirst = from + (target - from) * (float) v.getAnimatedValue(); invalidate(); });
            glider.start();
            return true;
        }

        /** Into the group's channels. A locked group asks for the PIN first. */
        private void enter() {
            final Line l = lines.get(at);
            if (shut(l)) {
                final android.widget.EditText pin = new android.widget.EditText(a);
                pin.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
                pin.setHint(R.string.live_pin_hint);
                FrameLayout frame = new FrameLayout(a);
                frame.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0);
                frame.addView(pin);
                new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.live_pin_enter).setView(frame)
                        .setPositiveButton(android.R.string.ok, (d, w) -> {
                            if (!pin.getText().toString().trim().equals(Iptv.of(a).pin())) { android.widget.Toast.makeText(a, R.string.live_pin_wrong, android.widget.Toast.LENGTH_SHORT).show(); return; }
                            opened.add(l.name);
                            preview();
                            enter();
                        })
                        .setNegativeButton(R.string.cancel, null).show();
                return;
            }
            if (l.channels.isEmpty()) return;
            if (!l.id.equals(browse)) preview();
            inGroups = false;
            invalidate();
            grid.invalidate();
            placePreview();
            focusInfo();
        }

        private float downY, firstThen;
        private boolean dragging;

        /** Drag through the groups; a tap opens one. */
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int what = e.getActionMasked();
            if (what == MotionEvent.ACTION_DOWN) {
                if (glider != null) glider.cancel();
                downY = e.getY(); firstThen = shownFirst; dragging = false;
                return true;
            }
            if (what == MotionEvent.ACTION_MOVE) {
                float dy = e.getY() - downY;
                if (!dragging && Math.abs(dy) < android.view.ViewConfiguration.get(a).getScaledTouchSlop()) return true;
                dragging = true;
                shownFirst = Math.max(0, Math.min(Math.max(0, lines.size() - visible()), firstThen - dy / rowH));
                invalidate();
                return true;
            }
            if (what != MotionEvent.ACTION_UP) { dragging = false; return true; }
            if (dragging) {
                dragging = false;
                shownFirst = first = Math.round(shownFirst);
                invalidate();
                return true;
            }
            int r = (int) Math.floor(shownFirst) + (int) ((e.getY() - insetY) / rowH);
            if (r < 0 || r >= lines.size()) return true;
            at = r;
            preview();
            enter();
            focusInfo();
            return true;
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w == 0) return;
            fill.setColor(0xFF101217); // its own surface, a shade off the guide's, so the list reads as a column
            c.drawRect(0, 0, w, h, fill);
            int base = (int) Math.floor(shownFirst);
            float shift = (shownFirst - base) * rowH;
            String playingIn = LiveTv.groupName(a, host.group());
            for (int i = 0; i <= visible() && base + i < lines.size(); i++) {
                if (base + i < 0) continue;
                Line l = lines.get(base + i);
                float y = insetY + i * rowH - shift;
                boolean under = base + i == at, lit = under && inGroups, here = l.name.equals(playingIn);
                box.set(insetX + ui.dp(8), y + ui.dp(3), w - ui.dp(8), y + rowH - ui.dp(3));
                if (lit) { fill.setColor(Ui.ACCENT); c.drawRoundRect(box, ui.dp(9), ui.dp(9), fill); }
                else if (under) { fill.setColor(0x26FFFFFF); c.drawRoundRect(box, ui.dp(9), ui.dp(9), fill); }
                int ink = lit ? Ui.ON_ACCENT : here ? Ui.ACCENT : Color.WHITE;
                name.setColor(ink);
                count.setColor(lit ? Ui.ON_ACCENT : Ui.TEXT_DIM);
                String n = shut(l) ? "\uD83D\uDD12" : String.valueOf(l.channels.size());
                float mid = y + rowH / 2f, countW = count.measureText(n);
                c.drawText(n, w - ui.dp(22), mid + count.getTextSize() * 0.35f, count);
                String shown = l.name;
                float room = w - insetX - ui.dp(22) - ui.dp(22) - countW - ui.dp(12);
                if (name.measureText(shown) > room) {
                    int fits = name.breakText(shown, true, Math.max(0, room - name.measureText("…")), null);
                    shown = fits <= 0 ? "" : shown.substring(0, fits).trim() + "…";
                }
                c.drawText(shown, insetX + ui.dp(22), mid + name.getTextSize() * 0.35f, name);
            }
        }
    }

    // ================================================================ the guide's backdrop

    /**
     * The guide's dark background, with a window left in it where the picture plays. The
     * picture is drawn behind everything else, so the window is what lets it show.
     */
    static final class Shade extends View {
        private final Paint dark = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint();
        private final android.graphics.Path cut = new android.graphics.Path();
        private final android.graphics.RectF hole = new android.graphics.RectF();
        private float radius;

        Shade(Context c) {
            super(c);
            dark.setColor(Ui.bg(0xF5));
        }

        void hole(Rect r, float radius) {
            if (r == null) hole.setEmpty(); else hole.set(r);
            this.radius = radius;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            cut.reset();
            cut.setFillType(android.graphics.Path.FillType.EVEN_ODD);
            cut.addRect(0, 0, w, h, android.graphics.Path.Direction.CW);
            if (!hole.isEmpty()) cut.addRoundRect(hole, radius, radius, android.graphics.Path.Direction.CW);
            c.drawPath(cut, dark);
            // A breath of the accent from the top, so the guide wears the colour the app does.
            glow.setShader(new android.graphics.LinearGradient(0, 0, 0, h * 0.45f, (Ui.ACCENT & 0x00FFFFFF) | 0x26000000, 0, android.graphics.Shader.TileMode.CLAMP));
            c.drawPath(cut, glow);
        }
    }

    // ================================================================ a progress line

    /** A thin line filled in the accent as far as a show has got; the row's version carries a dot and says paused. */
    static final class Bar extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), done = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean big;
        private float part = -1f;
        boolean paused;

        Bar(Context c, boolean big) {
            super(c);
            this.big = big;
            track.setColor(0x4DFFFFFF);
            done.setColor(Ui.ACCENT);
            ring.setColor(Ui.ACCENT);
            ring.setStyle(Paint.Style.STROKE);
        }

        void set(float part) { this.part = part; invalidate(); }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), d = getResources().getDisplayMetrics().density;
            float thick = big ? (isFocused() ? 6 * d : 3 * d) : h, y = h / 2f, r = thick / 2f;
            float x0 = big ? 10 * d : 0, x1 = big ? w - 10 * d : w;
            c.drawRoundRect(x0, y - thick / 2, x1, y + thick / 2, r, r, track);
            if (part < 0) return;
            float x = x0 + (x1 - x0) * part;
            c.drawRoundRect(x0, y - thick / 2, Math.max(x0 + thick, x), y + thick / 2, r, r, done);
            if (!big) return;
            float dot = (isFocused() ? 8 : 6) * d;
            c.drawCircle(x, y, dot, done);
            if (isFocused()) {
                ring.setStrokeWidth(2 * d);
                ring.setColor(Color.WHITE);
                c.drawCircle(x, y, dot + 3 * d, ring);
            }
            if (paused) {
                // Two short bars by the dot: the channel is paused here.
                Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
                white.setColor(Color.WHITE);
                c.drawRect(x + 14 * d, y - 6 * d, x + 17 * d, y + 6 * d, white);
                c.drawRect(x + 20 * d, y - 6 * d, x + 23 * d, y + 6 * d, white);
            }
        }

        @Override
        protected void onFocusChanged(boolean gained, int direction, Rect previous) {
            super.onFocusChanged(gained, direction, previous);
            invalidate();
        }
    }
}
