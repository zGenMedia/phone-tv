package com.zgenmedia.tvhome;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Slider;
import javafx.scene.control.TextField;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Live TV on a computer: the viewer's own playlists, their groups down the left and a guide of
 * what is on beside them. The playlists, the guide and the history are the TV app's own code
 * (Iptv, LiveGuide, LiveWatch); this is how they look and play with a mouse and a keyboard.
 */
final class DesktopLive {
    private static final long MINUTE = 60_000L, HALF = 30 * MINUTE;
    private static final double NAMES = 370, PER_MINUTE = 5;
    private static final String FAVORITES = "*fav", RECENT = "*recent", ALL = "*all";

    /** A line in the list of groups. */
    private static final class Shelf {
        final String key, name;
        final int count;
        final boolean locked;
        Shelf(String key, String name, int count, boolean locked) { this.key = key; this.name = name; this.count = count; this.locked = locked; }
    }

    private final DesktopApp app;
    private final Iptv tv;
    private final LiveGuide guide;
    private final android.content.SharedPreferences own;
    /** The buttons, the order and the names: the same choices the phone and TV app has. */
    private final LiveSet set;
    private final Reminders reminders;
    /** Groups opened with the PIN since Phone TV started. */
    private final Set<String> opened = new HashSet<>();

    private List<Iptv.Group> groups = new ArrayList<>();
    private Set<String> favorites = new HashSet<>();
    private final ListView<Shelf> shelves = new ListView<>();
    private final ListView<Iptv.Channel> list = new ListView<>();
    private final TextField find = new TextField();
    private final Label status = DesktopApp.text("", "dim"), empty = DesktopApp.text("", "dim");
    private final Pane hours = new Pane();
    private BorderPane page;
    private String shelf;
    private long from;
    private boolean filling, loading;

    DesktopLive(DesktopApp app) {
        this.app = app;
        tv = Iptv.of(app.ctx);
        guide = LiveGuide.of(app.ctx);
        own = app.ctx.getSharedPreferences("desktop", 0);
        set = new LiveSet(app.ctx);
        HomeServer.follow(app.ctx);
        reminders = new Reminders(app.ctx);
        Vod.of(app.ctx).changed = () -> Platform.runLater(() -> { if (showing()) besides(); });
        shelf = own.getString("liveShelf", ALL);
        shelves.getStyleClass().add("shelves");
        shelves.setPrefWidth(240);
        shelves.setMinWidth(190);
        shelves.setCellFactory(v -> new ShelfCell());
        shelves.getSelectionModel().selectedItemProperty().addListener((o, was, is) -> { if (is != null && !filling) pick(is); });
        list.getStyleClass().add("channels");
        list.setCellFactory(v -> new ChannelCell());
        list.setPlaceholder(empty);
        list.setOnKeyPressed(e -> {
            Iptv.Channel c = list.getSelectionModel().getSelectedItem();
            if (c == null) return;
            if (e.getCode() == KeyCode.ENTER) { play(c); e.consume(); }
            if (e.getCode() == KeyCode.F && !e.isShortcutDown()) { star(c); e.consume(); }
        });
        find.setPromptText(app.ctx.getString(R.string.live_search));
        find.getStyleClass().add("field");
        find.setPrefWidth(230);
        find.textProperty().addListener((o, was, is) -> fill());
        find.setOnAction(e -> { if (!list.getItems().isEmpty()) { list.getSelectionModel().select(0); list.requestFocus(); } });
        empty.setPadding(new Insets(30));
        // What is on moves along by itself while the page is open.
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(30), e -> { if (showing()) { if (now() - from > 2 * HALF && from + 3 * HALF < now()) jump(0); header(); list.refresh(); } }));
        t.setCycleCount(Animation.INDEFINITE);
        t.play();
    }

    private static long now() { return System.currentTimeMillis(); }
    private boolean showing() { return page != null && page.getScene() != null; }
    private static Label text(String s, String style) { return DesktopApp.text(s, style); }
    private String called(Iptv.Channel c) { return LiveSet.trimmed(c.name, set.trims()); }

    /** Changes when the playlists or the channels picked and put away do: an account sync looks at it. */
    String mark() {
        StringBuilder b = new StringBuilder();
        for (Iptv.Source s : tv.sources()) b.append(s.id).append(s.name).append(s.url).append(s.user).append(s.pass).append(s.guide);
        for (String k : new String[]{"iptvFavs", "iptvHidden", "iptvHiddenGroups"}) b.append(tv.list(k));
        return Integer.toHexString(b.toString().hashCode());
    }

    /** Playlists or choices came from another device. */
    void changed() {
        if (!showing()) return;
        if (tv.any() != (page.getCenter() != null)) app.go("Live TV");
        else { rebuild(); bringUpToDate(false); }
    }

    // ------------------------------------------------------------------ the page

    Node page() {
        page = new BorderPane();
        page.setPadding(new Insets(14, 28, 14, 28));
        if (!tv.any()) { page.setTop(invite()); return page; }
        find.setMinWidth(190);
        HBox top = new HBox(10, find, app.pill("Playlists", this::playlists), app.pill("Groups", this::chooseGroups), app.pill(app.ctx.getString(R.string.sports), () -> app.push(app.sports())), status);
        HBox.setHgrow(status, Priority.ALWAYS);
        status.setWrapText(false);
        status.setMaxWidth(Double.MAX_VALUE);
        status.setMinWidth(0);
        Button earlier = app.pill("\u2039", () -> jump(-1)), now = app.pill("Now", () -> jump(0)), later = app.pill("\u203A", () -> jump(1));
        top.getChildren().addAll(earlier, now, later);
        vods.setAlignment(Pos.CENTER_LEFT);
        top.getChildren().add(1, vods);
        besides();
        if (tv.sources().size() > 1) top.getChildren().add(1, app.pill(tv.only().isEmpty() ? app.ctx.getString(R.string.live_all_playlists) : app.ctx.getString(R.string.live_only, tv.source(tv.only()).name), this::pickOne));
        for (Node n : top.getChildren()) if (n instanceof Button) { ((Button) n).setMinWidth(Region.USE_PREF_SIZE); ((Button) n).setMaxWidth(240); if (n.prefWidth(-1) > 240) ((Button) n).setMinWidth(240); }
        top.setAlignment(Pos.CENTER_LEFT);
        top.setPadding(new Insets(0, 0, 12, 0));
        page.setTop(top);
        hours.setMinHeight(26);
        hours.setPrefHeight(26);
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(hours.widthProperty());
        clip.setHeight(26);
        hours.setClip(clip);
        VBox right = new VBox(hours, list);
        VBox.setVgrow(list, Priority.ALWAYS);
        BorderPane.setMargin(shelves, new Insets(0, 16, 0, 0));
        page.setLeft(shelves);
        page.setCenter(right);
        jump(0);
        rebuild();
        bringUpToDate(false);
        Platform.runLater(list::requestFocus);
        return page;
    }

    /** What the provider has besides channels. The counts come in after the channels do. */
    private final HBox vods = new HBox(10);

    private void besides() {
        vods.getChildren().clear();
        Vod v = Vod.of(app.ctx);
        for (boolean show : new boolean[]{false, true}) {
            int n = v.count(show);
            if (n == 0) continue;
            Button b = app.pill(app.ctx.getString(show ? R.string.vod_shows : R.string.vod_movies, String.format("%,d", n)), () -> app.push(new DesktopVod(app, this, show)));
            b.setMinWidth(Region.USE_PREF_SIZE);
            vods.getChildren().add(b);
        }
        vods.setVisible(!vods.getChildren().isEmpty());
        vods.setManaged(vods.isVisible());
    }

    private Node invite() {
        VBox v = new VBox(16, text(app.ctx.getString(R.string.live_title), "h1"), text(app.ctx.getString(R.string.live_invite), "dim"),
                new HBox(10, app.primary(app.ctx.getString(R.string.live_add), () -> edit(null)), app.pill("Sign in to bring yours over", () -> app.go("Settings"))),
                text("Already have a playlist in Phone TV on a phone, a TV or the web? Sign in to the same Phone TV account and it is here too.", "dim"));
        v.setMaxWidth(720);
        v.setPadding(new Insets(30, 0, 0, 0));
        return v;
    }

    void focus() { Platform.runLater(() -> { if (showing()) list.requestFocus(); }); }

    /** Moves the guide: back, on, or (0) to what is on now. */
    private void jump(int way) {
        if (way == 0) from = now() / HALF * HALF;
        else from = Math.max(now() / HALF * HALF - Math.max(6, set.num("past") * 48) * HALF, Math.min(now() / HALF * HALF + 24 * HALF, from + way * 3 * HALF));
        header();
        list.refresh();
    }

    private void header() {
        hours.getChildren().clear();
        Label day = text(new SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(new Date(from)), "dim");
        day.setLayoutX(12);
        hours.getChildren().add(day);
        for (int i = 0; i < 14; i++) {
            Label l = text(clock(from + i * HALF), "dim");
            l.setLayoutX(NAMES + i * 30 * PER_MINUTE + 4);
            hours.getChildren().add(l);
        }
    }

    private static String clock(long t) { return java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new Date(t)); }

    /** Reads the groups again, away from the screen: a big playlist takes a moment. */
    private void rebuild() {
        app.io.execute(() -> {
            final List<Iptv.Group> g = tv.groups(false);
            final List<Iptv.Channel> favs = tv.favorites(), recent = tv.recent();
            Platform.runLater(() -> {
                groups = g;
                favorites = new HashSet<>();
                for (Iptv.Channel c : favs) favorites.add(c.key);
                int all = 0;
                for (Iptv.Group one : g) if (!shut(one)) all += one.channels.size();
                List<Shelf> s = new ArrayList<>();
                s.add(new Shelf(FAVORITES, app.ctx.getString(R.string.live_favorites), favs.size(), false));
                if (!recent.isEmpty()) s.add(new Shelf(RECENT, app.ctx.getString(R.string.live_recent), recent.size(), false));
                s.add(new Shelf(ALL, "All channels", all, false));
                for (Iptv.Group one : g) s.add(new Shelf(one.name, one.name, one.channels.size(), shut(one)));
                filling = true;
                shelves.getItems().setAll(s);
                Shelf on = null;
                for (Shelf x : s) if (x.key.equals(shelf) && !x.locked) on = x;
                if (on == null) for (Shelf x : s) if (x.key.equals(ALL)) on = x;
                shelf = on.key;
                shelves.getSelectionModel().select(on);
                filling = false;
                fill();
            });
        });
    }

    private boolean shut(Iptv.Group g) { return g.locked && !opened.contains(g.name); }

    private void pick(Shelf s) {
        if (s.locked) {
            Platform.runLater(() -> askPin(() -> { opened.add(s.name); shelf = s.key; rebuild(); })); // after the press is over, or the list takes the keyboard back
            filling = true;
            for (Shelf x : shelves.getItems()) if (x.key.equals(shelf)) Platform.runLater(() -> { shelves.getSelectionModel().select(x); filling = false; });
            return;
        }
        shelf = s.key;
        own.edit().putString("liveShelf", s.locked || opened.contains(s.name) ? ALL : shelf).apply();
        if (!find.getText().isEmpty()) find.clear(); else fill();
        list.scrollTo(0);
    }

    /** The channels of the group picked, or the ones that match what is typed. */
    private void fill() {
        final String typed = find.getText().trim();
        app.io.execute(() -> {
            final List<Iptv.Channel> out;
            if (!typed.isEmpty()) out = tv.search(typed, 200);
            else if (shelf.equals(FAVORITES)) out = tv.favorites();
            else if (shelf.equals(RECENT)) out = tv.recent();
            else {
                out = new ArrayList<>();
                for (Iptv.Group g : groups) if (shelf.equals(ALL) ? !shut(g) : g.name.equals(shelf)) out.addAll(g.channels);
            }
            final List<Iptv.Channel> sorted = typed.isEmpty() && !shelf.equals(RECENT) ? tv.inOrder(out) : out;
            Platform.runLater(() -> {
                if (!typed.equals(find.getText().trim())) return; // something newer was typed
                empty.setText(!typed.isEmpty() ? app.ctx.getString(R.string.live_search_none)
                        : loading ? app.ctx.getString(R.string.live_opening)
                        : shelf.equals(FAVORITES) ? "No favorites yet. Press the star beside a channel to keep it here." : app.ctx.getString(R.string.live_group_empty));
                Iptv.Channel had = list.getSelectionModel().getSelectedItem();
                list.getItems().setAll(sorted);
                if (had != null) for (int i = 0; i < sorted.size(); i++) if (sorted.get(i).key.equals(had.key)) { list.getSelectionModel().select(i); break; }
                if (list.getSelectionModel().isEmpty() && !out.isEmpty()) list.getSelectionModel().select(0);
            });
        });
    }

    private void star(Iptv.Channel c) {
        boolean on = !favorites.contains(c.key);
        tv.setFavorite(c, on);
        if (on) favorites.add(c.key); else favorites.remove(c.key);
        rebuild();
    }

    // ------------------------------------------------------------------ loading

    /** Fetches the playlists that are old (or all of them), then the guide. */
    private void bringUpToDate(boolean all) {
        Vod.of(app.ctx).refresh();
        if (loading) return;
        final List<Iptv.Source> want = new ArrayList<>();
        for (Iptv.Source s : tv.sources()) if (all || tv.stale(s)) want.add(s);
        loading = !want.isEmpty();
        Thread t = new Thread(() -> {
            String problem = null;
            for (Iptv.Source s : want) {
                String said = tv.load(s, (one, step, channels, bytes, total) -> tell(
                        "channels".equals(step) ? app.ctx.getString(R.string.live_loading_count, one.name, String.format("%,d", channels))
                                : app.ctx.getString("login".equals(step) ? R.string.live_loading_login : R.string.live_loading_start, one.name)));
                if (said != null) problem = said;
                Platform.runLater(this::rebuild);
            }
            final String told = problem;
            Platform.runLater(() -> {
                loading = false;
                fill();
                status.setText(told != null ? told : app.ctx.getString(R.string.live_guide_loading));
                if (told != null && all) app.notice("That playlist didn't load", told);
                guide.refresh(() -> {
                    reminders.follow(guide);
                    if (told == null) status.setText(guide.any() ? "" : app.ctx.getString(R.string.live_guide_none));
                    list.refresh();
                });
            });
        }, "phonetv-live");
        t.setDaemon(true);
        t.start();
    }

    private void tell(String words) { Platform.runLater(() -> status.setText(words)); }

    // ------------------------------------------------------------------ rows

    private final class ShelfCell extends ListCell<Shelf> {
        private final Label name = new Label(), count = text("", "dim");
        private final HBox line = new HBox(8, name, count);
        ShelfCell() {
            HBox.setHgrow(name, Priority.ALWAYS);
            name.setMaxWidth(Double.MAX_VALUE);
            name.setMinWidth(0);
            count.setMinWidth(Region.USE_PREF_SIZE);
            line.setAlignment(Pos.CENTER_LEFT);
            setPrefWidth(0);
            setOnContextMenuRequested(e -> {
                Shelf s = getItem();
                if (s == null || s.key.startsWith("*")) return;
                ContextMenu m = new ContextMenu();
                item(m, app.ctx.getString(R.string.live_hide_group), () -> hideGroup(s.name));
                item(m, app.ctx.getString(R.string.live_move_group), () -> mover(s.name, by -> tv.moveGroup(s.name, by), tv.isMoved(s.name) ? () -> tv.ownOrder(s.name) : null));
                lockItem(m, s.name);
                m.show(this, e.getScreenX(), e.getScreenY());
            });
        }
        @Override protected void updateItem(Shelf s, boolean none) {
            super.updateItem(s, none);
            setGraphic(none || s == null ? null : line);
            if (none || s == null) return;
            name.setText(s.name);
            count.setText(s.locked ? "Locked" : String.format("%,d", s.count));
        }
    }

    private final class ChannelCell extends ListCell<Iptv.Channel> {
        private final Button star = new Button(), more = new Button("\u22EF");
        private final ImageView logo = new ImageView();
        private final Label number = text("", "dim"), name = new Label();
        private final Pane times = new Pane();
        private final HBox line;

        ChannelCell() {
            for (Button b : new Button[]{star, more}) { b.getStyleClass().add("small"); b.setFocusTraversable(false); b.setMinWidth(34); }
            star.setOnAction(e -> { if (getItem() != null) star(getItem()); });
            more.setOnAction(e -> { if (getItem() != null) { Bounds b = more.localToScreen(more.getBoundsInLocal()); menu(getItem()).show(more, b.getMinX(), b.getMaxY()); } });
            logo.setPreserveRatio(true);
            logo.setFitWidth(44);
            logo.setFitHeight(32);
            StackPane mark = new StackPane(logo);
            mark.setMinWidth(50);
            mark.setMaxWidth(50);
            number.setMinWidth(36);
            number.setMaxWidth(36);
            number.setWrapText(false);
            name.setMaxWidth(Double.MAX_VALUE);
            name.setMinWidth(0);
            HBox.setHgrow(name, Priority.ALWAYS);
            HBox who = new HBox(5, star, number, mark, name, more);
            who.setAlignment(Pos.CENTER_LEFT);
            who.setMinWidth(NAMES - 8);
            who.setMaxWidth(NAMES - 8);
            who.setPadding(new Insets(0, 8, 0, 4));
            times.setMinHeight(52);
            times.setPrefSize(0, 52);
            Rectangle clip = new Rectangle();
            clip.widthProperty().bind(times.widthProperty());
            clip.setHeight(52);
            times.setClip(clip);
            HBox.setHgrow(times, Priority.ALWAYS);
            line = new HBox(who, times);
            line.setAlignment(Pos.CENTER_LEFT);
            setPrefWidth(0);
            setOnMouseClicked(e -> { if (e.getButton() == MouseButton.PRIMARY && getItem() != null && !e.isConsumed()) play(getItem()); });
            setOnContextMenuRequested(e -> { if (getItem() != null) menu(getItem()).show(this, e.getScreenX(), e.getScreenY()); });
        }

        @Override protected void updateItem(Iptv.Channel c, boolean none) {
            super.updateItem(c, none);
            if (none || c == null) { setGraphic(null); return; }
            setGraphic(line);
            boolean fav = favorites.contains(c.key);
            star.setText(fav ? "\u2605" : "\u2606");
            number.setText(c.number > 0 ? "" + c.number : "");
            name.setText(called(c) + (c.archiveDays > 0 && set.on("catchIcon") ? "  \u21BA" : ""));
            logo.setImage(null);
            app.images.load(logo, c.logo, 88, 64);
            times.getChildren().clear();
            long t = now(), end = from + 14 * HALF;
            boolean any = false;
            Set<String> reminded = new HashSet<>();
            for (Reminders.Item i : reminders.all()) reminded.add(i.channel + "@" + i.start);
            for (LiveGuide.Show s : guide.shows(c.key)) {
                if (s.end <= from || s.start >= end) continue;
                any = true;
                double x = Math.max(0, (s.start - from) / (double) MINUTE * PER_MINUTE), to = (s.end - from) / (double) MINUTE * PER_MINUTE;
                Label box = new Label((s.start > t && reminded.contains(c.key + "@" + s.start) ? "\u23F0 " : "") + s.title);
                box.getStyleClass().add("show");
                if (s.on(t)) box.getStyleClass().add("now");
                box.setLayoutX(x + 1);
                box.setLayoutY(3);
                box.setMinSize(Math.max(4, to - x - 3), 46);
                box.setMaxSize(Math.max(4, to - x - 3), 46);
                if (!s.on(t)) box.setOnMouseClicked(e -> { if (e.getButton() == MouseButton.PRIMARY) { about(c, s); e.consume(); } });
                times.getChildren().add(box);
            }
            if (!any) {
                Label l = text(app.ctx.getString(R.string.live_no_info), "dim");
                l.setLayoutX(8);
                l.setLayoutY(15);
                times.getChildren().add(l);
            }
        }
    }

    /** What a programme is, for one that isn't on yet (or any more). */
    private void about(Iptv.Channel c, LiveGuide.Show s) {
        String when = clock(s.start) + " to " + clock(s.end) + "  \u00B7  " + c.name;
        app.notice(s.title, when + (s.season > 0 && s.episode > 0 ? "  \u00B7  S" + s.season + " E" + s.episode : "") + (s.about.isEmpty() ? "" : "\n\n" + s.about),
                s.start > now() ? new Object[]{app.ctx.getString(reminders.has(c.key, s.start) ? R.string.remind_off : R.string.remind_me), (Runnable) () -> remind(c, s), "Watch now", (Runnable) () -> play(c)}
                        : CatchUp.has(c, s, now()) ? new Object[]{app.ctx.getString(R.string.live_from_start), (Runnable) () -> playPast(c, s), app.ctx.getString(R.string.live_go_live), (Runnable) () -> play(c)}
                        : new Object[]{"Watch the channel now", (Runnable) () -> play(c)});
    }

    private void remind(Iptv.Channel c, LiveGuide.Show s) {
        app.say(app.ctx.getString(reminders.flip(c, s) ? R.string.remind_set : R.string.remind_removed, s.title));
        list.refresh();
    }

    /** Looks every few seconds for a show that is about to start, whatever page or film is up. */
    void watchReminders() {
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(10), e -> {
            for (Reminders.Item i : reminders.due(now())) {
                app.notice(i.title, Reminders.line(app.ctx, i, now()), app.ctx.getString(R.string.remind_watch), (Runnable) () -> watch(i.channel));
                if (showing()) list.refresh();
            }
        }));
        t.setCycleCount(Animation.INDEFINITE);
        t.play();
    }

    private void watch(String key) {
        app.io.execute(() -> {
            tv.channels();
            final Iptv.Channel c = tv.channel(key);
            final List<Iptv.Channel> beside = c == null ? null : tv.inOrder(tv.inGroup(c.group));
            Platform.runLater(() -> {
                if (c == null) { app.say(app.ctx.getString(R.string.remind_gone)); return; }
                Runnable go = () -> {
                    if (!on()) app.closePlayer(); // a film was on: it stops where it is, and remembers
                    if (!DesktopPlayer.ready()) { play(c); return; }
                    line = new ArrayList<>(beside);
                    if (!on()) build();
                    side.setVisible(false);
                    tune(c);
                };
                if (tv.locked(c.group) && !opened.contains(c.group)) askPin(go); else go.run();
            });
        });
    }

    /** Every reminder, each with a way to take it off. */
    private void listReminders(Runnable again) {
        List<Reminders.Item> all = reminders.all();
        VBox rows = new VBox(8);
        for (Reminders.Item i : all) {
            Label what = text(i.title + "\n" + new SimpleDateFormat("EEE ", Locale.getDefault()).format(new Date(i.start)) + clock(i.start) + "  " + i.channelName, null);
            HBox.setHgrow(what, Priority.ALWAYS);
            what.setMaxWidth(Double.MAX_VALUE);
            HBox row = new HBox(10, what);
            row.getChildren().add(app.pill("Remove", () -> { reminders.remove(i); rows.getChildren().remove(row); again.run(); }));
            row.setAlignment(Pos.CENTER_LEFT);
            rows.getChildren().add(row);
        }
        app.sheet(text(app.ctx.getString(R.string.set_live_reminders), "h2"), all.isEmpty() ? text(app.ctx.getString(R.string.remind_none) + ". " + app.ctx.getString(R.string.set_live_reminders_hint).replace("press OK on", "click"), "dim") : rows);
    }

    private void item(ContextMenu m, String words, Runnable act) {
        MenuItem i = new MenuItem(words);
        i.setOnAction(e -> act.run());
        m.getItems().add(i);
    }

    private ContextMenu menu(Iptv.Channel c) {
        ContextMenu m = new ContextMenu();
        item(m, app.ctx.getString(R.string.live_play), () -> play(c));
        LiveGuide.Show s = guide.at(c.key, now());
        if (s != null) item(m, "About \"" + (s.title.length() > 40 ? s.title.substring(0, 39) + "\u2026" : s.title) + "\"", () -> about(c, s));
        item(m, app.ctx.getString(favorites.contains(c.key) ? R.string.live_unfavorite : R.string.live_favorite), () -> star(c));
        item(m, "Open in another player", () -> elsewhere(c));
        if (tv.list("iptvRecent").contains(c.key)) {
            item(m, app.ctx.getString(R.string.live_forget_recent), () -> { tv.forgetRecent(c); rebuild(); });
            item(m, app.ctx.getString(R.string.live_forget_all), () -> { tv.forgetRecent(null); rebuild(); });
        }
        if (favorites.contains(c.key)) item(m, app.ctx.getString(R.string.live_move_fav), () -> mover(c.name, by -> tv.moveFavorite(c, by), null));
        item(m, app.ctx.getString(R.string.live_move), () -> mover(c.name, by -> tv.move(c, by), tv.isMoved(c.group) ? () -> tv.ownOrder(c.group) : null));
        item(m, app.ctx.getString(R.string.live_hide_channel), () -> { tv.hide(c, true); app.say(c.name + " is hidden. Groups brings it back."); rebuild(); });
        if (!c.group.isEmpty()) {
            item(m, app.ctx.getString(R.string.live_hide_group), () -> hideGroup(c.group));
            lockItem(m, c.group);
        }
        return m;
    }

    private void hideGroup(String name) { tv.hideGroup(name, true); app.say(name + " is hidden. Groups brings it back."); rebuild(); }

    private void lockItem(ContextMenu m, String group) {
        boolean on = tv.locked(group);
        item(m, app.ctx.getString(on ? R.string.live_unlock : R.string.live_lock), () -> askPin(() -> {
            tv.lock(group, !on);
            opened.remove(group);
            rebuild();
        }));
    }

    /** Asks for the PIN, or has one chosen the first time. */
    void askPin(Runnable then) {
        boolean fresh = tv.pin().isEmpty();
        PasswordField pin = new PasswordField();
        pin.getStyleClass().add("field");
        pin.setPromptText(app.ctx.getString(R.string.live_pin_hint));
        Label say = text("", "dim");
        StackPane[] shade = new StackPane[1];
        Runnable go = () -> {
            String p = pin.getText().trim();
            if (fresh && !p.matches("\\d{4,}")) { say.setText(app.ctx.getString(R.string.live_pin_short)); return; }
            if (!fresh && !p.equals(tv.pin())) { say.setText(app.ctx.getString(R.string.live_pin_wrong)); pin.clear(); return; }
            if (fresh) tv.setPin(p);
            app.root.getChildren().remove(shade[0]);
            then.run();
        };
        pin.setOnAction(e -> go.run());
        shade[0] = app.sheet(text(app.ctx.getString(fresh ? R.string.live_pin_set : R.string.live_pin_enter), "h2"), pin, say, app.primary("OK", go));
        Platform.runLater(pin::requestFocus);
    }

    // ------------------------------------------------------------------ playlists

    /** Every playlist together, or one of them by itself. */
    private void pickOne() {
        VBox choices = new VBox(8);
        StackPane[] shade = new StackPane[1];
        List<Iptv.Source> all = new ArrayList<>(tv.sources());
        all.add(0, null);
        for (Iptv.Source s : all) {
            String id = s == null ? "" : s.id;
            Button b = app.pill(s == null ? app.ctx.getString(R.string.live_all_playlists) : s.name, () -> { app.root.getChildren().remove(shade[0]); tv.setOnly(id); app.go("Live TV"); });
            if (id.equals(tv.only())) b.getStyleClass().add("primary");
            choices.getChildren().add(b);
        }
        shade[0] = app.sheet(text(app.ctx.getString(R.string.live_only_title), "h2"), choices);
    }

    /** The rest of Live TV's choices: the same ones, by the same names, as on the TV. */
    /** Found in the Settings search by what is inside it, too. */
    private Button more() {
        Button b = app.pill("More Live TV settings", this::moreSettings);
        StringBuilder in = new StringBuilder();
        for (int name : new int[]{R.string.set_live_vod, R.string.set_live_lists_start, R.string.set_live_lists_every, R.string.set_live_guide_start, R.string.set_live_guide_every, R.string.set_live_past,
                R.string.set_live_catch_icon, R.string.set_live_skip, R.string.set_live_list_stay, R.string.set_live_recent_count}) in.append(app.ctx.getString(name)).append(' ');
        b.setUserData(in.toString());
        return b;
    }

    private void moreSettings() {
        VBox lines = new VBox(8);
        Runnable[] draw = {null};
        draw[0] = () -> {
            lines.getChildren().clear();
            pick(lines, "vod", R.string.set_live_vod, 0, draw[0], 1, 0);
            pick(lines, "listsAtStart", R.string.set_live_lists_start, 0, draw[0], 1, 0);
            pick(lines, "listsEvery", R.string.set_live_lists_every, R.string.short_hours, draw[0], 6, 12, 24, 72);
            pick(lines, "guideAtStart", R.string.set_live_guide_start, 0, draw[0], 1, 0);
            pick(lines, "guideEvery", R.string.set_live_guide_every, R.string.short_hours, draw[0], 3, 6, 12, 24);
            pick(lines, "past", R.string.set_live_past, R.string.short_days, draw[0], 0, 1, 2, 3, 7);
            pick(lines, "catchIcon", R.string.set_live_catch_icon, 0, draw[0], 1, 0);
            pick(lines, "skip", R.string.set_live_skip, R.string.short_seconds, draw[0], 5, 10, 15, 30, 60);
            pick(lines, "listStay", R.string.set_live_list_stay, 0, draw[0], 1, 0);
            pick(lines, "recentCount", R.string.set_live_recent_count, -1, draw[0], 5, 10, 20, 30);
        };
        draw[0].run();
        StackPane shade = app.sheet(text("More Live TV settings", "h2"), lines);
        shade.parentProperty().addListener((o, was, is) -> { if (is == null) Platform.runLater(this::rebuild); });
        Platform.runLater(() -> lines.getChildren().get(0).requestFocus());
    }

    /** One choice: pressed, it moves on to its next value. {@code unit} of 0 is on and off, -1 a plain number. */
    private void pick(VBox in, String key, int title, int unit, Runnable draw, int... values) {
        int at = 0;
        for (int i = 0; i < values.length; i++) if (values[i] == set.num(key)) at = i;
        int next = values[(at + 1) % values.length], place = in.getChildren().size(), now = values[at];
        String says = unit == 0 ? now != 0 ? "on" : "off" : unit < 0 ? String.valueOf(now) : now == 0 ? app.ctx.getString(R.string.live_none) : app.ctx.getString(unit, now);
        Button b = app.pill(app.ctx.getString(title) + ": " + says, () -> { set.set(key, next); draw.run(); Platform.runLater(() -> in.getChildren().get(place).requestFocus()); });
        b.setMaxWidth(Double.MAX_VALUE);
        in.getChildren().add(b);
    }

    /** Serving the web version to the phones and laptops in the house, with this computer fetching the channels. */
    private void house(Prefs p, Runnable again) {
        if (!p.homeServer()) { p.setHomeServer(true); HomeServer.follow(app.ctx); again.run(); }
        String at = HomeServer.address(DesktopSetup.localAddress());
        StackPane[] shade = new StackPane[1];
        Button off = app.pill("Turn it off", () -> { app.root.getChildren().remove(shade[0]); p.setHomeServer(false); HomeServer.follow(app.ctx); again.run(); });
        if (at.isEmpty()) { shade[0] = app.sheet(text(app.ctx.getString(R.string.home_server), "h2"), text(app.ctx.getString(R.string.home_server_none), "dim"), off); return; }
        javafx.scene.control.TextField address = new javafx.scene.control.TextField(at);
        address.setEditable(false);
        address.getStyleClass().add("field");
        shade[0] = app.sheet(text(app.ctx.getString(R.string.home_server), "h2"), text(app.ctx.getString(R.string.home_server_how), "dim"), qr(at, 200), address,
                new HBox(8, app.pill(app.ctx.getString(R.string.home_server_new), () -> { app.root.getChildren().remove(shade[0]); p.setHomeServer(false); HomeServer.follow(app.ctx); p.newHomeKey(); house(p, again); }), off));
    }

    private static Node qr(String words, int size) {
        javafx.scene.image.WritableImage img = new javafx.scene.image.WritableImage(size, size);
        try {
            com.google.zxing.common.BitMatrix m = new com.google.zxing.qrcode.QRCodeWriter().encode(words, com.google.zxing.BarcodeFormat.QR_CODE, size, size);
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) img.getPixelWriter().setColor(x, y, m.get(x, y) ? javafx.scene.paint.Color.BLACK : javafx.scene.paint.Color.WHITE);
        } catch (com.google.zxing.WriterException tooLong) { /* the address is there to type */ }
        return new javafx.scene.image.ImageView(img);
    }

    /** Up, down or to the top, as often as it takes: the box stays until it is closed. */
    private void mover(String name, java.util.function.IntConsumer move, Runnable own) {
        HBox ways = new HBox(8);
        int[] by = {-1, 1, 0}, said = {R.string.live_move_up, R.string.live_move_down, R.string.live_move_top};
        for (int i = 0; i < 3; i++) { final int to = by[i]; ways.getChildren().add(app.pill(app.ctx.getString(said[i]), () -> { new LiveSet(app.ctx).set("sort", Iptv.AS_LISTED); move.accept(to); rebuild(); })); }
        if (own != null) ways.getChildren().add(app.pill(app.ctx.getString(R.string.live_move_own), () -> { own.run(); rebuild(); }));
        app.sheet(text(app.ctx.getString(R.string.live_move_title, name), "h2"), ways);
        Platform.runLater(() -> ways.getChildren().get(0).requestFocus());
    }

    private void playlists() {
        VBox lines = new VBox(14);
        StackPane[] shade = new StackPane[1];
        for (Iptv.Source s : tv.sources()) {
            String state = !s.error.isEmpty() ? s.error : s.loaded == 0 ? app.ctx.getString(R.string.live_never)
                    : String.format("%,d channels, loaded %s", s.channels, java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(new Date(s.loaded))) + (s.ends > 0 ? "\n" + Iptv.endsLine(app.ctx, s) : "");
            lines.getChildren().add(new VBox(8, text(s.name, null), text(state, "dim"), new HBox(8,
                    app.pill(app.ctx.getString(R.string.live_edit), () -> { app.root.getChildren().remove(shade[0]); edit(s); }),
                    app.pill("Remove", () -> {
                        app.root.getChildren().remove(shade[0]);
                        app.notice("Remove " + s.name + "?", "Its channels, favorites and guide go from this computer, and from your other devices if you are signed in to a Phone TV account.",
                                "Remove it", (Runnable) () -> { tv.remove(s.id); app.go("Live TV"); });
                    }))));
        }
        shade[0] = app.sheet(text(app.ctx.getString(R.string.live_playlists), "h2"), lines, new HBox(8,
                app.primary(app.ctx.getString(R.string.live_add), () -> { app.root.getChildren().remove(shade[0]); edit(null); }),
                app.pill("Load them again now", () -> { app.root.getChildren().remove(shade[0]); clearGuides(); bringUpToDate(true); })));
    }

    /** A guide counts as fresh for some hours; asked for by hand it is fetched anyway. */
    private void clearGuides() { for (Iptv.Source s : tv.sources()) guide.file(s.id).setLastModified(0); }

    private TextField field(int prompt, String value, boolean secret) {
        TextField f = secret ? new PasswordField() : new TextField();
        f.setText(value);
        f.setPromptText(app.ctx.getString(prompt));
        f.getStyleClass().add("field");
        return f;
    }

    /** Adds a playlist, or changes one. */
    private void edit(Iptv.Source had) {
        final boolean[] xtream = {had != null && Iptv.XTREAM.equals(had.kind)};
        TextField link = field(R.string.live_field_link, had == null || xtream[0] ? "" : had.url, false), server = field(R.string.live_field_server, had != null && xtream[0] ? had.url : "", false),
                user = field(R.string.live_field_user, had == null ? "" : had.user, false), pass = field(R.string.live_field_pass, had == null ? "" : had.pass, true),
                name = field(R.string.live_field_name, had == null ? "" : had.name, false), epg = field(R.string.live_field_guide, had == null ? "" : had.guide, false);
        Label say = text("", "dim");
        VBox fields = new VBox(8);
        Button m3u = new Button(app.ctx.getString(R.string.live_add_m3u)), login = new Button(app.ctx.getString(R.string.live_add_xtream));
        Runnable draw = () -> {
            m3u.getStyleClass().setAll("button", "chip");
            login.getStyleClass().setAll("button", "chip");
            (xtream[0] ? login : m3u).getStyleClass().add("on");
            if (xtream[0]) fields.getChildren().setAll(server, user, pass, name, epg); else fields.getChildren().setAll(link, name, epg);
        };
        m3u.setOnAction(e -> { xtream[0] = false; draw.run(); });
        login.setOnAction(e -> { xtream[0] = true; draw.run(); });
        draw.run();
        StackPane[] shade = new StackPane[1];
        Runnable save = () -> {
            Iptv.Source s;
            if (xtream[0]) {
                s = new Iptv.Source();
                s.kind = Iptv.XTREAM;
                s.url = Iptv.server(server.getText());
                s.user = user.getText().trim();
                s.pass = pass.getText().trim();
                if (s.url.isEmpty()) { say.setText(app.ctx.getString(R.string.live_need_link)); return; }
                if (s.user.isEmpty() || s.pass.isEmpty()) { say.setText(app.ctx.getString(R.string.live_need_login)); return; }
            } else {
                if (!link.getText().trim().matches("(?i)https?://\\S+")) { say.setText(app.ctx.getString(R.string.live_need_link)); return; }
                s = Iptv.fromLink(link.getText());
            }
            s.name = name.getText().trim();
            s.guide = epg.getText().trim();
            if (had != null) {
                if (had.url.equals(s.url) && had.user.equals(s.user)) { s.id = had.id; s.format = had.format; s.shiftMinutes = had.shiftMinutes; }
                else tv.remove(had.id);
            }
            tv.add(s);
            app.root.getChildren().remove(shade[0]);
            shelf = ALL;
            app.go("Live TV");
        };
        for (TextField f : new TextField[]{link, server, user, pass, name, epg}) f.setOnAction(e -> save.run());
        shade[0] = app.sheet(text(app.ctx.getString(had == null ? R.string.live_add : R.string.live_edit), "h2"),
                text("Use the M3U link or the Xtream login your provider gave you.", "dim"), new HBox(8, m3u, login), fields, say, app.primary("Save", save));
        Platform.runLater((xtream[0] ? server : link)::requestFocus);
    }

    /** Which groups to show: a tick each, and everything hidden comes back with one press. */
    private void chooseGroups() {
        app.io.execute(() -> {
            final List<Iptv.Group> all = tv.groups(true);
            final int single = tv.list("iptvHidden").size();
            Platform.runLater(() -> {
                ListView<Iptv.Group> ticks = new ListView<>();
                ticks.getStyleClass().add("shelves");
                ticks.setPrefHeight(380);
                Set<String> want = new HashSet<>();
                for (Iptv.Group g : all) if (!g.hidden) want.add(g.name);
                ticks.setCellFactory(v -> new ListCell<Iptv.Group>() {
                    private final CheckBox box = new CheckBox();
                    { box.setOnAction(e -> { if (box.isSelected()) want.add(getItem().name); else want.remove(getItem().name); }); }
                    @Override protected void updateItem(Iptv.Group g, boolean none) {
                        super.updateItem(g, none);
                        setGraphic(none || g == null ? null : box);
                        if (none || g == null) return;
                        box.setText(g.name + "  (" + g.channels.size() + ")");
                        box.setSelected(want.contains(g.name));
                    }
                });
                ticks.getItems().setAll(all);
                StackPane[] shade = new StackPane[1];
                HBox quick = new HBox(8, app.pill("Tick all", () -> { for (Iptv.Group g : all) want.add(g.name); ticks.refresh(); }), app.pill("Tick none", () -> { want.clear(); ticks.refresh(); }));
                if (single > 0) quick.getChildren().add(app.pill("Show " + single + " hidden channel" + (single == 1 ? "" : "s"), () -> {
                    tv.showAll();
                    tv.keepOnly(want);
                    app.root.getChildren().remove(shade[0]);
                    rebuild();
                }));
                shade[0] = app.sheet(text(app.ctx.getString(R.string.live_keep_only_title), "h2"), quick, ticks,
                        app.primary("Save", () -> { tv.keepOnly(want); app.root.getChildren().remove(shade[0]); rebuild(); }));
            });
        });
    }

    /** The part of Settings about Live TV. */
    void settings(VBox into, Runnable again) {
        Prefs p = app.prefs;
        int n = tv.sources().size();
        HBox history = new HBox(10, app.pill("Add what I watch to History: " + new String[]{"yes", "ask me", "never"}[p.liveKeep()], () -> { p.setLiveKeep((p.liveKeep() + 1) % 3); again.run(); }));
        if (p.liveHistory()) {
            history.getChildren().add(app.pill("After " + p.liveWatchedAfter() + " minutes", () -> {
                int at = 0;
                for (int i = 0; i < LiveWatch.MARKS.length; i++) if (LiveWatch.MARKS[i] == p.liveWatchedAfter()) at = i;
                p.setLiveWatchedAfter(LiveWatch.MARKS[(at + 1) % LiveWatch.MARKS.length]);
                again.run();
            }));
            history.getChildren().add(app.pill("Say so on screen: " + (p.liveNotices() ? "on" : "off"), () -> { p.setLiveNotices(!p.liveNotices()); again.run(); }));
        }
        into.getChildren().addAll(text(app.ctx.getString(R.string.live_title), "h2"),
                text(n == 0 ? "Watch the channels from your own playlist: an M3U link or an Xtream login." : n == 1 ? "One playlist is set up." : n + " playlists are set up.", "dim"),
                new HBox(10, app.pill(n == 0 ? app.ctx.getString(R.string.live_add) : app.ctx.getString(R.string.live_playlists), () -> { if (tv.any()) playlists(); else edit(null); })),
                history);
        String[] orders = {app.ctx.getString(R.string.live_sort_listed), app.ctx.getString(R.string.live_sort_name), app.ctx.getString(R.string.live_sort_number), app.ctx.getString(R.string.live_sort_watched)};
        into.getChildren().add(new FlowPane(10, 10,
                app.pill("Keys while watching: " + app.ctx.getString(set.box() ? R.string.live_buttons_box : R.string.live_buttons_earlier), () -> { set.set("style", set.box() ? LiveSet.EARLIER : LiveSet.BOX); again.run(); }),
                app.pill(app.ctx.getString(R.string.set_live_sort) + ": " + orders[set.num("sort")], () -> { set.set("sort", (set.num("sort") + 1) % orders.length); again.run(); }),
                app.pill(app.ctx.getString(R.string.set_live_last) + ": " + (set.on("last") ? "on" : "off"), () -> { set.set("last", set.on("last") ? 0 : 1); again.run(); }),
                more(),
                app.pill("Phone TV for your other screens: " + (p.homeServer() ? "on" : "off"), () -> house(p, again))));
        int[] before = {0, 2, 5, 10};
        int lead = 0;
        for (int i = 0; i < before.length; i++) if (before[i] == set.num("remind")) lead = i;
        final int next = before[(lead + 1) % before.length];
        into.getChildren().add(new HBox(10, app.pill(app.ctx.getString(R.string.set_live_reminders) + ": " + reminders.all().size(), () -> listReminders(again)),
                app.pill("Remind me: " + (before[lead] == 0 ? "when it starts" : before[lead] + " minutes before"), () -> { set.set("remind", next); again.run(); })));
        TextField trims = new TextField(set.trims());
        trims.getStyleClass().add("field");
        trims.setPromptText(app.ctx.getString(R.string.set_live_trims_example));
        trims.setPrefWidth(260);
        trims.textProperty().addListener((o, was, is) -> set.setTrims(is.trim()));
        HBox shorter = new HBox(10, text(app.ctx.getString(R.string.set_live_trims), null), trims);
        shorter.setAlignment(Pos.CENTER_LEFT);
        into.getChildren().addAll(text(set.box() ? "Up and Down change channel, Left opens the channel list, Right goes to the last channel, Enter shows the last channels, comma and period look at the next one without changing, plus and minus are the volume."
                : "Up and Down change channel, Left and Right are the volume, L opens the channel list, B goes to the last channel.", "dim"), shorter);
        if (!tv.pin().isEmpty()) history.getChildren().add(app.pill("Change the PIN", () -> askPin(() -> { tv.setPin(""); askPin(again); })));
    }

    // ------------------------------------------------------------------ the player

    private Iptv.Channel playing, before;
    private List<Iptv.Channel> line = new ArrayList<>();
    private StackPane screen;
    private VBox controls, sorry;
    private Label title, showNow, showNext, opening;
    private ProgressBar through;
    private Button pause, heart;
    private ImageView picture;
    private ListView<Iptv.Channel> side;
    private Timeline hider;
    private PauseTransition patience, digits;
    private final StringBuilder typed = new StringBuilder();
    private long hideAt, startedAt, countedAt;
    /** Goes up with every channel and every try, so word from an earlier one is passed over. */
    private int turn;
    private int tries, again;
    private boolean started;

    /** A show from a channel that keeps them, and the moment it was asked for from; null while the channel is live. */
    private LiveGuide.Show past;
    private long pastFrom, pastMs;
    /** The channel the panel shows without playing it, and whether the list is showing groups or the last channels. */
    private Iptv.Channel peek;
    private boolean sideRecent;

    boolean on() { return playing != null; }

    private void playPast(Iptv.Channel c, LiveGuide.Show s) {
        if (!DesktopPlayer.ready()) { play(c); return; }
        line = new ArrayList<>(list.getItems());
        if (!on()) build();
        past(c, s, s.start);
    }

    private void past(Iptv.Channel c, LiveGuide.Show s, long from) {
        if (from >= Math.min(s.end, now()) - 5_000) { tune(c); return; }
        final LiveGuide.Show want = s;
        tune(c, want, Math.max(s.start, from));
    }

    /** Phone TV has just opened: on to the channel watched last, for those who asked for that. */
    void starting() {
        if (!set.on("last") || !tv.any()) return;
        app.io.execute(() -> {
            final List<Iptv.Channel> recent = tv.recent();
            if (recent.isEmpty() || tv.locked(recent.get(0).group)) return;
            final List<Iptv.Channel> beside = tv.inOrder(tv.inGroup(recent.get(0).group));
            Platform.runLater(() -> { if (on() || !DesktopPlayer.ready()) return; line = new ArrayList<>(beside); build(); tune(recent.get(0)); });
        });
    }

    void play(Iptv.Channel c) {
        if (!DesktopPlayer.ready()) {
            app.notice("The player part is missing", "Phone TV plays video with VLC's engine, and it couldn't be found on this computer. Install VLC from videolan.org, or reinstall Phone TV.");
            return;
        }
        line = new ArrayList<>(list.getItems());
        if (!on()) build();
        tune(c);
    }

    private void build() {
        picture = new ImageView();
        picture.setPreserveRatio(!own.getBoolean("liveFill", false));
        picture.fitWidthProperty().bind(app.root.widthProperty());
        picture.fitHeightProperty().bind(app.root.heightProperty());
        opening = text("", "h2");
        title = text("", "h2");
        showNow = text("", null);
        showNext = text("", "dim");
        through = new ProgressBar(0);
        through.setMaxWidth(360);
        through.setPrefHeight(5);
        pause = app.pill("Pause", this::hold);
        heart = app.pill("", () -> { star(playing); drawHeart(); });
        Button audio = app.pill("Audio", null), subs = app.pill("Subtitles", null), fit = app.pill(picture.isPreserveRatio() ? "Fill" : "Fit", null);
        audio.setOnAction(e -> app.tracks(audio, app.player.audios(), app.player.audio(), app.player::audio));
        subs.setOnAction(e -> app.tracks(subs, app.player.subtitles(), app.player.subtitle(), app.player::subtitle));
        fit.setOnAction(e -> { boolean fill = picture.isPreserveRatio(); picture.setPreserveRatio(!fill); fit.setText(fill ? "Fit" : "Fill"); own.edit().putBoolean("liveFill", fill).apply(); });
        Slider volume = new Slider(0, 150, own.getInt("liveVolume", 100));
        volume.setPrefWidth(100);
        volume.setMinWidth(70);
        volume.setFocusTraversable(false);
        volume.valueProperty().addListener((o, was, is) -> { app.player.volume(is.intValue()); own.edit().putInt("liveVolume", is.intValue()).apply(); });
        this.volume = volume;
        // A flow and not a row: in a small window the buttons take a second line.
        FlowPane buttons = new FlowPane(8, 8, app.pill("\u2039 Channel", () -> step(-1)), pause, app.pill("Channel \u203A", () -> step(1)), heart, app.pill("Channels", this::sideList), audio, subs, fit,
                text("Vol", "dim"), volume, app.pill("Full screen", () -> app.stage.setFullScreen(!app.stage.isFullScreen())), app.pill("Back", app::closePlayer));
        for (Node n : buttons.getChildren()) { if (n instanceof Region && n != volume) ((Region) n).setMinWidth(Region.USE_PREF_SIZE); n.setFocusTraversable(false); }
        buttons.setAlignment(Pos.CENTER_LEFT);
        controls = new VBox(8, title, showNow, through, showNext, buttons);
        controls.getStyleClass().add("controls");
        controls.setMaxHeight(Region.USE_PREF_SIZE);
        sorry = new VBox(14);
        sorry.getStyleClass().add("panel");
        sorry.setMaxSize(560, Region.USE_PREF_SIZE);
        sorry.setVisible(false);
        side = new ListView<>();
        side.getStyleClass().addAll("shelves", "side");
        side.setMaxWidth(340);
        side.setFocusTraversable(false);
        side.setVisible(false);
        side.setCellFactory(v -> new ListCell<Iptv.Channel>() {
            private final Label a = new Label(), b = text("", "dim");
            private final VBox both = new VBox(2, a, b);
            { setPrefWidth(0); b.setWrapText(false); setOnMouseClicked(e -> { if (getItem() != null) { tune(getItem()); if (set.box()) side.setVisible(false); } }); }
            @Override protected void updateItem(Iptv.Channel c, boolean none) {
                super.updateItem(c, none);
                setGraphic(none || c == null ? null : both);
                if (none || c == null) return;
                a.setText((c.number > 0 ? c.number + "  " : "") + called(c));
                LiveGuide.Show s = guide.at(c.key, now());
                b.setText(s == null ? app.ctx.getString(R.string.live_no_info) : s.title);
            }
        });
        screen = new StackPane(picture, opening, controls, side, sorry);
        screen.setStyle("-fx-background-color: black;");
        StackPane.setAlignment(controls, Pos.BOTTOM_CENTER);
        StackPane.setAlignment(side, Pos.CENTER_LEFT);
        StackPane.setMargin(side, new Insets(0, 0, 210, 0));
        screen.setOnMouseMoved(e -> wake());
        picture.setOnMouseClicked(e -> { if (e.getClickCount() == 2) app.stage.setFullScreen(!app.stage.isFullScreen()); });
        // The wheel changes the volume over the picture, as players do.
        picture.setOnScroll(e -> louder(e.getDeltaY() > 0 ? 5 : -5));
        app.openPlayer(screen);
        countedAt = 0;
        hider = new Timeline(new KeyFrame(Duration.millis(500), e -> {
            boolean show = now() < hideAt || side.isVisible();
            controls.setVisible(show);
            if (!show && peek != null) { peek = null; describe(); }
            screen.setCursor(show || sorry.isVisible() ? Cursor.DEFAULT : Cursor.NONE);
            count();
        }));
        hider.setCycleCount(Animation.INDEFINITE);
        hider.play();
    }

    private Slider volume;

    private void louder(int by) { volume.setValue(volume.getValue() + by); wake(); app.say("Volume " + (int) volume.getValue()); }

    private final LiveWatch.Asker asker = this::askToKeep;
    private boolean askToKeep(String what, Runnable yes) {
        if (!on() || past != null) return false;
        app.ask(what, yes);
        return true;
    }

    /** Time really watched goes to the count that makes a programme part of the history. */
    private void count() {
        long t = now();
        if (!started || !app.player.isPlaying()) { countedAt = 0; return; }
        if (countedAt == 0) { countedAt = t; return; }
        if (t - countedAt < 10_000) return;
        LiveWatch.of(app.ctx).askThrough(asker);
        if (past == null) LiveWatch.of(app.ctx).played(playing, Math.min(t - countedAt, 20_000));
        countedAt = t;
        describe();
    }

    private void tune(Iptv.Channel c) { tune(c, null, 0); }

    private void tune(Iptv.Channel c, LiveGuide.Show show, long from) {
        past = show;
        pastFrom = from;
        pastMs = 0;
        peek = null;
        if (playing != null && !playing.key.equals(c.key)) { before = playing; app.stopAsking(); }
        playing = c;
        tries = 0;
        again = 0;
        tv.watched(c);
        title.setText((c.number > 0 ? c.number + "  " : "") + called(c));
        describe();
        drawHeart();
        for (int i = 0; i < side.getItems().size(); i++) if (side.getItems().get(i).key.equals(c.key)) side.getSelectionModel().select(i);
        wake();
        attempt();
    }

    private void describe() {
        Iptv.Channel c = peek != null ? peek : playing;
        long t = past != null && peek == null ? pastFrom + pastMs : now();
        LiveGuide.Show s = past != null && peek == null ? past : guide.at(c.key, t), next = guide.after(c.key, t);
        title.setText((c.number > 0 ? c.number + "  " : "") + called(c) + (peek != null ? "   (Enter to watch)" : past != null ? "   (" + app.ctx.getString(R.string.live_tag_past) + ")" : ""));
        showNow.setText(s == null ? "" : s.title + "  \u00B7  " + app.ctx.getString(R.string.live_minutes_left, (int) Math.max(1, (s.end - t) / MINUTE)));
        through.setVisible(s != null);
        through.setManaged(s != null);
        if (s != null) through.setProgress((t - s.start) / (double) Math.max(1, s.end - s.start));
        showNext.setText(next == null ? "" : "Next at " + clock(next.start) + ": " + next.title);
    }

    private void drawHeart() { heart.setText(favorites.contains(playing.key) ? "\u2605 Favorite" : "\u2606 Favorite"); }

    /** The ways to ask for a channel. Xtream servers hand out the same one as a plain stream and as HLS, and some only manage one of them. */
    private static List<String> ways(Iptv.Channel c) {
        List<String> w = new ArrayList<>();
        w.add(c.url);
        if (c.url.matches("(?i)https?://[^/]+/live/.+/\\d+\\.ts")) w.add(c.url.replaceAll("(?i)\\.ts$", ".m3u8"));
        else if (c.url.matches("(?i)https?://[^/]+/live/.+/\\d+\\.m3u8")) w.add(c.url.replaceAll("(?i)\\.m3u8$", ".ts"));
        w.add(c.url); // and once more: a busy provider often lets the second one in
        return w;
    }

    private void attempt() {
        final int mine = ++turn;
        final Iptv.Channel c = playing;
        final List<String> ways = past == null ? ways(c) : new ArrayList<>();
        if (past != null) {
            Iptv.Source src = tv.source(c.source);
            String at = CatchUp.on(c, src, pastFrom, past.end, now());
            if (!at.isEmpty()) { ways.add(at); ways.add(at); }
        }
        if (tries >= ways.size()) { gaveUp(); return; }
        final String url = ways.get(tries);
        final Map<String, String> h = new HashMap<>(c.headerMap());
        if (tries == ways.size() - 1 && !h.containsKey("User-Agent")) h.put("User-Agent", Http.USER_AGENT);
        started = false;
        sorry.setVisible(false);
        opening.setText("Opening " + c.name + "\u2026");
        opening.setVisible(true);
        pause.setText("Pause");
        if (patience != null) patience.stop();
        patience = new PauseTransition(Duration.seconds(18));
        patience.setOnFinished(e -> { if (mine == turn && !started) { tries++; attempt(); } });
        patience.play();
        app.player.open(picture, url, h, 0, new DesktopPlayer.Events() {
            // "Playing" comes before there is a picture; the clock moving is the proof.
            @Override public void playing() { if (mine == turn) app.player.volume((int) volume.getValue()); }
            @Override public void time(long ms, long len) {
                if (mine != turn) return;
                pastMs = ms;
                if (started) return;
                started = true;
                startedAt = now();
                patience.stop();
                opening.setVisible(false);
                app.player.volume((int) volume.getValue());
            }
            @Override public void ended() { if (mine != turn) return; if (past != null && started) { Platform.runLater(() -> { if (on() && mine == turn) tune(c); }); return; } dropped(); }
            @Override public void failed() { if (mine == turn) dropped(); }
        }, ":network-caching=2000");
    }

    /** A channel has no end: when it stops, it was cut off, and it is opened again a few times before saying so. */
    private void dropped() {
        if (started) {
            if (now() - startedAt > 60_000) again = 0;
            if (++again > 4) { gaveUp(); return; }
            tries = 0;
        } else tries++;
        final int mine = ++turn;
        started = false;
        PauseTransition wait = new PauseTransition(Duration.seconds(1));
        wait.setOnFinished(e -> { if (on() && mine == turn) attempt(); });
        wait.play();
    }

    private void gaveUp() {
        final int mine = ++turn;
        final Iptv.Channel c = playing;
        app.player.close();
        if (patience != null) patience.stop();
        started = false;
        opening.setVisible(false);
        Label why = text("Asking the provider why\u2026", "dim");
        sorry.getChildren().setAll(text(app.ctx.getString(R.string.live_channel_failed, c.name), "h2"), why, new FlowPane(8, 8,
                app.primary("Try again", () -> tune(c)), app.pill(app.ctx.getString(R.string.live_next_channel), () -> step(1)),
                app.pill("Open in another player", () -> elsewhere(c)), app.pill("Back", app::closePlayer)));
        sorry.setVisible(true);
        app.io.execute(() -> {
            final String said = reason(c);
            Platform.runLater(() -> { if (mine == turn) why.setText(said); });
        });
    }

    /** What the provider answers for this channel, in words. */
    private String reason(Iptv.Channel c) {
        int code;
        try {
            java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL(c.url).openConnection();
            h.setConnectTimeout(8_000);
            h.setReadTimeout(8_000);
            h.setRequestProperty("User-Agent", Iptv.PLAYER_AGENT);
            for (Map.Entry<String, String> e : c.headerMap().entrySet()) h.setRequestProperty(e.getKey(), e.getValue());
            code = h.getResponseCode();
            h.disconnect();
        } catch (Exception e) { return app.ctx.getString(R.string.live_why_network); }
        if (code == 401 || code == 403) return app.ctx.getString(R.string.live_why_refused, code);
        if (code == 404) return app.ctx.getString(R.string.live_why_gone);
        if (code >= 400) return app.ctx.getString(R.string.live_why_code, code);
        return "The provider answered, but no picture came. The channel may be off the air just now, or too many devices may be watching.";
    }

    private void step(int by) {
        if (line.isEmpty()) return;
        int at = 0;
        for (int i = 0; i < line.size(); i++) if (line.get(i).key.equals(playing.key)) at = i;
        tune(line.get(Math.floorMod(at + by, line.size())));
    }

    private void sideList() {
        side.setVisible(!side.isVisible());
        if (side.isVisible()) fillSide(false);
    }

    /** The group's channels in the list at the side, or the ones watched last. */
    private void fillSide(boolean recent) {
        sideRecent = recent;
        side.setVisible(true);
        if (recent) {
            List<Iptv.Channel> all = tv.recent();
            side.getItems().setAll(all.subList(0, Math.min(all.size(), set.num("recentCount") + 1)));
            // The one before this is ready to go back to.
            side.getSelectionModel().select(side.getItems().size() > 1 && side.getItems().get(0).key.equals(playing.key) ? 1 : 0);
            side.scrollTo(0);
            wake();
            return;
        }
        side.getItems().setAll(line);
        for (int i = 0; i < line.size(); i++) if (line.get(i).key.equals(playing.key)) { side.getSelectionModel().select(i); side.scrollTo(Math.max(0, i - 3)); }
        wake();
    }

    private void hold() {
        if (!started) return;
        boolean was = app.player.isPlaying();
        app.player.toggle();
        pause.setText(was ? "Play" : "Pause");
        wake();
        if (was) hideAt = now() + 3000;
    }

    private void wake() { hideAt = now() + 4000; if (controls != null) controls.setVisible(true); }

    /** The panel for the next channel along or the one before, leaving what plays alone. */
    private void peekBy(int by) {
        if (line.isEmpty()) return;
        String from = peek != null ? peek.key : playing.key;
        int at = 0;
        for (int i = 0; i < line.size(); i++) if (line.get(i).key.equals(from)) at = i;
        Iptv.Channel to = line.get(Math.floorMod(at + by, line.size()));
        peek = to.key.equals(playing.key) ? null : to;
        describe();
        wake();
    }

    private void sideMove(int by, boolean round) {
        int n = side.getItems().size(), to = side.getSelectionModel().getSelectedIndex() + by;
        if (n == 0) return;
        to = round ? Math.floorMod(to, n) : Math.max(0, Math.min(n - 1, to));
        side.getSelectionModel().select(to);
        side.scrollTo(Math.max(0, to - 4));
        wake();
    }

    /** Esc puts away what is over the picture first. @return false when there was nothing, and the player should close */
    boolean back() {
        if (!on() || !set.box()) return false;
        if (side.isVisible()) { side.setVisible(false); return true; }
        if (peek != null) { peek = null; describe(); return true; }
        return false;
    }

    /** A TV box's buttons on a keyboard or a controller. @return whether the key was one of them */
    private boolean boxKeys(KeyEvent e) {
        if (side.isVisible()) {
            switch (e.getCode()) {
                case UP: sideMove(-1, true); return true;
                case DOWN: sideMove(1, true); return true;
                case PAGE_UP: sideMove(-8, false); return true;
                case PAGE_DOWN: sideMove(8, false); return true;
                case LEFT: if (sideRecent) fillSide(false); return true;
                case RIGHT: side.setVisible(false); return true;
                case ENTER: {
                    Iptv.Channel c = side.getSelectionModel().getSelectedItem();
                    if (c == null) return true;
                    if (!set.on("listStay")) side.setVisible(false);
                    if (past != null || !c.key.equals(playing.key)) tune(c);
                    return true;
                }
                default: return false;
            }
        }
        if (sorry.isVisible() && e.getCode() == KeyCode.ENTER) { tune(playing); return true; }
        switch (e.getCode()) {
            case ENTER: if (peek != null) tune(peek); else fillSide(true); return true;
            case UP: case PAGE_UP: step(1); return true;
            case DOWN: case PAGE_DOWN: step(-1); return true;
            case LEFT: if (past != null && e.isShiftDown()) { past(playing, past, pastFrom + pastMs - 1000L * set.num("skip")); return true; } fillSide(false); return true;
            case RIGHT: if (past != null && e.isShiftDown()) { past(playing, past, pastFrom + pastMs + 1000L * set.num("skip")); return true; }
                if (before != null) tune(before); else app.say(app.ctx.getString(R.string.live_no_last)); return true;
            case COMMA: peekBy(1); return true;
            case PERIOD: peekBy(-1); return true;
            default: return false;
        }
    }

    void keys(KeyEvent e) {
        if (set.box() && boxKeys(e)) { e.consume(); return; }
        switch (e.getCode()) {
            case UP: case PAGE_UP: step(-1); break;
            case DOWN: case PAGE_DOWN: step(1); break;
            case LEFT: case MINUS: case SUBTRACT: louder(-5); break;
            case RIGHT: case EQUALS: case ADD: louder(5); break;
            case SPACE: case K: hold(); break;
            case M: app.player.mute(); break;
            case F: app.stage.setFullScreen(!app.stage.isFullScreen()); break;
            case S: star(playing); drawHeart(); wake(); break;
            case L: case TAB: sideList(); break;
            case B: if (before != null) tune(before); break;
            case I: wake(); break;
            default:
                if (!e.getCode().isDigitKey()) return;
                number(e.getCode().getName().replaceAll("\\D", ""));
        }
        e.consume();
    }

    /** A channel's number, typed: it changes once the typing stops. */
    private void number(String digit) {
        typed.append(digit);
        app.say("Channel " + typed);
        if (digits != null) digits.stop();
        digits = new PauseTransition(Duration.seconds(1.4));
        digits.setOnFinished(e -> {
            int want = Iptv.parse(typed.toString());
            typed.setLength(0);
            if (!on()) return;
            for (Iptv.Channel c : line) if (c.number == want) { tune(c); return; }
            app.say("No channel " + want + " in this list.");
        });
        digits.play();
    }

    /** The player was closed. */
    void stopped() {
        if (!on()) return;
        turn++;
        if (hider != null) hider.stop();
        if (patience != null) patience.stop();
        Iptv.Channel last = playing;
        playing = null;
        started = false;
        if (showing()) {
            rebuild();
            for (int i = 0; i < list.getItems().size(); i++) if (list.getItems().get(i).key.equals(last.key)) { list.getSelectionModel().select(i); list.scrollTo(Math.max(0, i - 4)); }
        }
    }

    /** Hands a channel to whatever this computer opens playlists with, usually VLC. */
    private void elsewhere(Iptv.Channel c) {
        try {
            File f = new File(app.ctx.getCacheDir(), "channel.m3u");
            StringBuilder b = new StringBuilder("#EXTM3U\n#EXTINF:-1,").append(c.name).append('\n');
            for (Map.Entry<String, String> h : c.headerMap().entrySet()) {
                if ("User-Agent".equalsIgnoreCase(h.getKey())) b.append("#EXTVLCOPT:http-user-agent=").append(h.getValue()).append('\n');
                if ("Referer".equalsIgnoreCase(h.getKey())) b.append("#EXTVLCOPT:http-referrer=").append(h.getValue()).append('\n');
            }
            Files.write(f.toPath(), b.append(c.url).append('\n').toString().getBytes(StandardCharsets.UTF_8));
            app.getHostServices().showDocument(f.toURI().toString());
        } catch (Exception e) { app.notice("That didn't open", String.valueOf(e.getMessage())); }
    }
}
