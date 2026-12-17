package com.zgenmedia.tvhome;

import android.content.Context;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Slider;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.stage.Stage;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import uk.co.caprica.vlcj.player.base.TrackDescription;

/**
 * Phone TV on a computer. The catalogs, add-ons, library and sign-ins are the Android app's own
 * classes; this file is the screens: a top bar, rows of posters, a title's page, its sources and
 * the player. Arrow keys and Enter work everywhere, as a remote does on a TV, and so does a mouse.
 */
public class DesktopApp extends Application {
    private static final String[] GENRES = {"Action", "Adventure", "Animation", "Comedy", "Crime", "Documentary", "Drama",
            "Family", "Fantasy", "Horror", "Mystery", "Romance", "Sci-Fi", "Thriller"};
    private static final String SITE = "https://zgenmedia.github.io/phone-tv/";

    private Context ctx;
    private Prefs prefs;
    private Addons addons;
    private Library library;
    private CatalogRepository catalog;
    private final ExecutorService io = Executors.newFixedThreadPool(6, r -> { Thread t = new Thread(r, "phonetv-io"); t.setDaemon(true); return t; });

    private Stage stage;
    private StackPane root;
    private BorderPane shell;
    private HBox bar;
    private final List<Button> tabs = new ArrayList<>();
    private final Deque<Node> pages = new ArrayDeque<>();
    private TextField search;
    private final DesktopPlayer player = new DesktopPlayer();
    private Node playerPage;

    static File dataDir() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT), home = System.getProperty("user.home");
        File dir;
        if (os.contains("win")) dir = new File(System.getenv("APPDATA") != null ? System.getenv("APPDATA") : home, "Phone TV");
        else if (os.contains("mac")) dir = new File(home, "Library/Application Support/Phone TV");
        else dir = new File(System.getenv("XDG_DATA_HOME") != null ? System.getenv("XDG_DATA_HOME") : home + "/.local/share", "phone-tv");
        dir.mkdirs();
        return dir;
    }

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        android.os.Handler.main = Platform::runLater;
        ctx = new Context(dataDir());
        prefs = new Prefs(ctx);
        addons = Addons.of(ctx);
        library = Library.of(ctx);
        catalog = new CatalogRepository(ctx, io);

        bar = new HBox();
        bar.getStyleClass().add("bar");
        Label brand = new Label("Phone TV");
        brand.getStyleClass().add("brand");
        brand.setPadding(new Insets(0, 18, 0, 0));
        bar.getChildren().add(brand);
        tab("For you", this::home);
        tab("Movies", () -> browse("movie"));
        tab("Shows", () -> browse("series"));
        tab("My list", this::myList);
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        search = new TextField();
        search.setPromptText("Search movies and shows");
        search.getStyleClass().add("field");
        search.setPrefWidth(280);
        search.setOnAction(e -> { String q = search.getText().trim(); if (!q.isEmpty()) { select(null); show(results(q)); } });
        bar.getChildren().addAll(gap, search);
        tab("Add-ons", this::addonsPage);
        tab("Settings", this::settings);

        shell = new BorderPane();
        shell.setTop(bar);
        root = new StackPane(shell);
        Scene scene = new Scene(root, 1280, 760);
        scene.getStylesheets().add(DesktopApp.class.getResource("/desktop/app.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, this::keys);
        scene.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> { if (e.getButton() == MouseButton.BACK) { back(); e.consume(); } });
        stage.setTitle("Phone TV");
        stage.setMinWidth(900);
        stage.setMinHeight(560);
        try { stage.getIcons().add(new Image(DesktopApp.class.getResourceAsStream("/desktop/icon.png"))); } catch (Exception ignored) { }
        stage.setScene(scene);
        stage.setFullScreenExitHint("");
        stage.setOnCloseRequest(e -> { player.close(); Platform.exit(); System.exit(0); });
        stage.show();
        tabs.get(0).fire();
        if (System.getProperty("phonetv.selftest") != null) { selfTest(new File(System.getProperty("phonetv.selftest"))); return; }
        String open = System.getProperty("phonetv.open", "");
        if (open.equals("addons")) tabs.get(4).fire();
        else if (open.equals("settings")) tabs.get(5).fire();
        else if (open.startsWith("tt")) push(details(MediaItem.catalog(open, open.contains(":") ? "series" : System.getProperty("phonetv.type", "movie"), "", "")));
        checkForUpdate(false);
    }

    private void selfTest(File report) {
        io.execute(() -> {
            StringBuilder out = new StringBuilder("ui ok\n");
            out.append("vlc folder: ").append(DesktopPlayer.bundled()).append('\n');
            out.append(DesktopPlayer.selfTest()).append('\n');
            try { java.nio.file.Files.write(report.toPath(), out.toString().getBytes(StandardCharsets.UTF_8)); } catch (Exception ignored) { }
            System.exit(out.indexOf("played ok") >= 0 ? 0 : 3);
        });
    }

    // ------------------------------------------------------------------ moving around

    private void tab(String name, Callable<Node> page) {
        Button b = new Button(name);
        b.getStyleClass().add("tab");
        b.setOnAction(e -> { select(b); try { show(page.call()); } catch (Exception x) { notice("Phone TV", String.valueOf(x.getMessage())); } });
        tabs.add(b);
        bar.getChildren().add(b);
    }

    private void select(Button on) { for (Button t : tabs) { t.getStyleClass().remove("on"); if (t == on) t.getStyleClass().add("on"); } }

    /** A tab's page: nothing to go back to. */
    private void show(Node page) { pages.clear(); pages.push(page); shell.setCenter(page); }

    /** A page opened from another: Back (Esc, Backspace or the mouse's back button) returns. */
    private void push(Node page) { pages.push(page); shell.setCenter(page); Platform.runLater(() -> focusFirst(page)); }

    private void back() {
        if (root.getChildren().size() > 1 && playerPage == null) { root.getChildren().remove(root.getChildren().size() - 1); return; } // a notice
        if (playerPage != null) { closePlayer(); return; }
        if (stage.isFullScreen()) { stage.setFullScreen(false); return; }
        if (pages.size() > 1) { pages.pop(); shell.setCenter(pages.peek()); }
    }

    private void keys(KeyEvent e) {
        boolean typing = e.getTarget() instanceof TextField;
        if (e.getCode() == KeyCode.F11) { stage.setFullScreen(!stage.isFullScreen()); e.consume(); return; }
        if (e.getCode() == KeyCode.ESCAPE || (e.getCode() == KeyCode.BACK_SPACE && !typing)) { back(); e.consume(); return; }
        if (playerPage != null && !typing) { playerKeys(e); return; }
        if (e.isShortcutDown() && e.getCode() == KeyCode.F) { search.requestFocus(); e.consume(); }
    }

    private static void focusFirst(Node page) {
        Node n = page.lookup(".primary");
        if (n == null) n = page.lookup(".card");
        if (n == null) n = page.lookup(".rowline");
        if (n != null) n.requestFocus();
    }

    /** Brings a focused poster or button into view in every list it sits in, as the TV app does. */
    private static void reveal(Node n) {
        for (Node p = n.getParent(); p != null; p = p.getParent()) {
            if (!(p instanceof ScrollPane)) continue;
            ScrollPane sp = (ScrollPane) p;
            Node content = sp.getContent();
            if (content == null) continue;
            Bounds nb = content.sceneToLocal(n.localToScene(n.getBoundsInLocal()));
            Bounds vb = sp.getViewportBounds(), cb = content.getBoundsInLocal();
            double pad = 40, overW = cb.getWidth() - vb.getWidth(), overH = cb.getHeight() - vb.getHeight();
            if (overW > 0) {
                double x = sp.getHvalue() * overW;
                if (nb.getMinX() < x + pad) x = nb.getMinX() - pad; else if (nb.getMaxX() > x + vb.getWidth() - pad) x = nb.getMaxX() - vb.getWidth() + pad;
                sp.setHvalue(Math.max(0, Math.min(1, x / overW)));
            }
            if (overH > 0) {
                double y = sp.getVvalue() * overH;
                if (nb.getMinY() < y + pad) y = nb.getMinY() - pad; else if (nb.getMaxY() > y + vb.getHeight() - pad) y = nb.getMaxY() - vb.getHeight() + pad;
                sp.setVvalue(Math.max(0, Math.min(1, y / overH)));
            }
        }
    }

    private static <T extends Node> T watchFocus(T n) {
        n.focusedProperty().addListener((o, was, is) -> { if (is) reveal(n); });
        return n;
    }

    private ScrollPane scroller(Node content) {
        ScrollPane sp = new ScrollPane(content);
        sp.setFitToWidth(true);
        sp.setFocusTraversable(false);
        sp.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        return sp;
    }

    // ------------------------------------------------------------------ parts

    private Button pill(String text, Runnable act) {
        Button b = watchFocus(new Button(text));
        b.getStyleClass().add("pill");
        b.setOnAction(e -> act.run());
        return b;
    }

    private Button primary(String text, Runnable act) { Button b = pill(text, act); b.getStyleClass().add("primary"); return b; }

    private static Label text(String s, String style) {
        Label l = new Label(s == null ? "" : s);
        if (style != null) l.getStyleClass().add(style);
        l.setWrapText(true);
        return l;
    }

    private Button card(MediaItem m, double w) {
        ImageView iv = new ImageView();
        iv.setFitWidth(w);
        iv.setFitHeight(w * 1.5);
        Rectangle clip = new Rectangle(w, w * 1.5);
        clip.setArcWidth(20);
        clip.setArcHeight(20);
        iv.setClip(clip);
        String url = m.poster((int) (w * 2));
        if (url != null && !url.isEmpty()) iv.setImage(new Image(url, w * 2, w * 3, true, true, true));
        StackPane poster = new StackPane(iv);
        poster.getStyleClass().add("poster");
        poster.setMinSize(w, w * 1.5);
        poster.setMaxSize(w, w * 1.5);
        Label name = new Label(m.title);
        name.setMaxWidth(w);
        VBox box = new VBox(6, poster, name);
        Button b = watchFocus(new Button());
        b.setGraphic(box);
        b.getStyleClass().add("card");
        b.setOnAction(e -> push(details(m)));
        b.focusedProperty().addListener((o, was, is) -> { b.setScaleX(is ? 1.06 : 1); b.setScaleY(is ? 1.06 : 1); b.setViewOrder(is ? -1 : 0); });
        return b;
    }

    /** A named row of posters that fills in when its titles arrive, and leaves when there are none. */
    private void row(VBox column, String title, Callable<List<MediaItem>> load) {
        HBox line = new HBox(10);
        line.setPadding(new Insets(6, 28, 10, 28));
        ScrollPane across = new ScrollPane(line);
        across.setFocusTraversable(false);
        across.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        across.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        across.setFitToHeight(true);
        across.setMinHeight(300);
        // The wheel moves the page, not the row; Shift and the wheel (or a trackpad sideways) moves the row.
        across.addEventFilter(ScrollEvent.SCROLL, e -> {
            if (Math.abs(e.getDeltaY()) <= Math.abs(e.getDeltaX())) return;
            for (Node p = across.getParent(); p != null; p = p.getParent()) if (p instanceof ScrollPane) {
                ScrollPane page = (ScrollPane) p;
                double over = page.getContent().getBoundsInLocal().getHeight() - page.getViewportBounds().getHeight();
                if (over > 0) page.setVvalue(Math.max(0, Math.min(1, page.getVvalue() - e.getDeltaY() * 1.5 / over)));
                break;
            }
            e.consume();
        });
        Label name = text(title, "h2");
        name.setPadding(new Insets(14, 28, 0, 28));
        VBox box = new VBox(name, across);
        column.getChildren().add(box);
        io.execute(() -> {
            List<MediaItem> found;
            try { found = load.call(); } catch (Exception e) { found = new ArrayList<>(); }
            final List<MediaItem> items = found;
            Platform.runLater(() -> {
                if (items.isEmpty()) { column.getChildren().remove(box); return; }
                for (int i = 0; i < Math.min(30, items.size()); i++) line.getChildren().add(card(items.get(i), 150));
            });
        });
    }

    private FlowPane grid() {
        FlowPane g = new FlowPane(10, 14);
        g.setPadding(new Insets(10, 28, 28, 28));
        return g;
    }

    /** A note over the page with one or two answers. */
    private void notice(String title, String body, Object... buttons) {
        VBox panel = new VBox(14, text(title, "h2"), text(body, "dim"));
        panel.getStyleClass().add("panel");
        panel.setMaxWidth(560);
        panel.setMaxHeight(Region.USE_PREF_SIZE);
        StackPane shade = new StackPane(panel);
        shade.getStyleClass().add("shade");
        HBox answers = new HBox(10);
        for (int i = 0; i + 1 < buttons.length; i += 2) {
            final Runnable act = (Runnable) buttons[i + 1];
            answers.getChildren().add(pill((String) buttons[i], () -> { root.getChildren().remove(shade); if (act != null) act.run(); }));
        }
        Button close = primary(buttons.length == 0 ? "OK" : "Close", () -> root.getChildren().remove(shade));
        answers.getChildren().add(close);
        panel.getChildren().add(answers);
        root.getChildren().add(shade);
        close.requestFocus();
    }

    // ------------------------------------------------------------------ pages

    private Node home() {
        VBox column = new VBox();
        StackPane hero = new StackPane();
        hero.setMinHeight(380);
        hero.setMaxHeight(380);
        column.getChildren().add(hero);
        io.execute(() -> {
            try {
                List<MediaItem> top = CatalogRepository.browse("movie", "top", null, 0);
                if (top.isEmpty()) return;
                MediaItem m = top.get((int) (System.currentTimeMillis() / 3_600_000L % Math.min(8, top.size())));
                Platform.runLater(() -> fillHero(hero, m));
            } catch (Exception ignored) { /* the rows say enough */ }
        });
        row(column, "Popular movies", () -> CatalogRepository.browse("movie", "top", null, 0));
        row(column, "Popular shows", () -> CatalogRepository.browse("series", "top", null, 0));
        int shown = 0;
        for (Addons.Addon a : new ArrayList<>(addons.all())) {
            if (!a.enabled) continue;
            for (Addons.Catalog c : a.catalogs) {
                if (c.needsInput || shown >= 10) continue;
                shown++;
                row(column, c.name + "  ·  " + a.name, () -> addons.catalog(a, c));
            }
        }
        row(column, "Top rated movies", () -> CatalogRepository.browse("movie", "imdbRating", null, 0));
        row(column, "Top rated shows", () -> CatalogRepository.browse("series", "imdbRating", null, 0));
        return scroller(column);
    }

    private void fillHero(StackPane hero, MediaItem m) {
        ImageView art = new ImageView(new Image(m.backdrop(1280), true));
        art.setPreserveRatio(true);
        art.fitWidthProperty().bind(hero.widthProperty());
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(hero.widthProperty());
        clip.setHeight(380);
        hero.setClip(clip);
        Region fade = new Region();
        fade.setStyle("-fx-background-color: linear-gradient(to right, rgba(11,13,18,0.95) 0%, rgba(11,13,18,0.55) 45%, transparent 80%), linear-gradient(to top, #0b0d12 0%, transparent 40%);");
        Label summary = text(m.summary, "dim");
        summary.setMaxWidth(560);
        summary.setMaxHeight(66);
        VBox words = new VBox(10, text(m.title, "h1"), text(join(m.year, m.genres, m.rating.isEmpty() ? "" : "IMDb " + m.rating), "dim"), summary,
                new HBox(10, primary("Play", () -> sources(m, null, 0, 0)), pill("Details", () -> push(details(m)))));
        words.setAlignment(Pos.BOTTOM_LEFT);
        words.setPadding(new Insets(0, 28, 26, 28));
        hero.getChildren().setAll(art, fade, words);
        StackPane.setAlignment(art, Pos.TOP_CENTER);
    }

    private Node browse(String type) {
        VBox column = new VBox();
        FlowPane chips = new FlowPane(8, 8);
        chips.setPadding(new Insets(16, 28, 6, 28));
        FlowPane grid = grid();
        Button more = pill("Show more", null);
        HBox moreLine = new HBox(more);
        moreLine.setPadding(new Insets(0, 28, 30, 28));
        final String[] genre = {null};
        final int[] skip = {0};
        final List<Button> all = new ArrayList<>();
        Runnable load = () -> {
            final String g = genre[0];
            final int from = skip[0];
            io.execute(() -> {
                List<MediaItem> found;
                try { found = CatalogRepository.browse(type, "top", g, from); } catch (Exception e) { found = new ArrayList<>(); }
                final List<MediaItem> items = found;
                Platform.runLater(() -> {
                    if (g != genre[0] && (g == null || !g.equals(genre[0]))) return;
                    if (from == 0) grid.getChildren().clear();
                    for (MediaItem m : items) grid.getChildren().add(card(m, 150));
                    skip[0] = from + items.size();
                    moreLine.setVisible(!items.isEmpty());
                });
            });
        };
        more.setOnAction(e -> load.run());
        String[] names = new String[GENRES.length + 1];
        names[0] = "All";
        System.arraycopy(GENRES, 0, names, 1, GENRES.length);
        for (String n : names) {
            Button chip = watchFocus(new Button(n));
            chip.getStyleClass().add("chip");
            if (n.equals("All")) chip.getStyleClass().add("on");
            chip.setOnAction(e -> {
                for (Button c : all) c.getStyleClass().remove("on");
                chip.getStyleClass().add("on");
                genre[0] = n.equals("All") ? null : n;
                skip[0] = 0;
                load.run();
            });
            all.add(chip);
            chips.getChildren().add(chip);
        }
        column.getChildren().addAll(chips, grid, moreLine);
        load.run();
        return scroller(column);
    }

    private Node results(String typed) {
        VBox column = new VBox();
        Label head = text("Results for \"" + typed + "\"", "h2");
        head.setPadding(new Insets(18, 28, 0, 28));
        FlowPane grid = grid();
        Label none = text("Looking…", "dim");
        none.setPadding(new Insets(8, 28, 0, 28));
        column.getChildren().addAll(head, none, grid);
        io.execute(() -> {
            List<MediaItem> found = new ArrayList<>();
            try { found.addAll(CatalogRepository.search("movie", typed)); } catch (Exception ignored) { }
            try { found.addAll(CatalogRepository.search("series", typed)); } catch (Exception ignored) { }
            final List<MediaItem> items = found;
            Platform.runLater(() -> {
                none.setText(items.isEmpty() ? "Nothing found. Check the spelling, or try fewer words." : "");
                for (MediaItem m : items) grid.getChildren().add(card(m, 150));
                focusFirst(grid);
            });
        });
        return scroller(column);
    }

    private Node myList() {
        VBox column = new VBox();
        Label head = text("My list", "h2");
        head.setPadding(new Insets(18, 28, 0, 28));
        FlowPane grid = grid();
        List<MediaItem> mine = library.titles(0, 0);
        for (MediaItem m : mine) grid.getChildren().add(card(m, 150));
        column.getChildren().addAll(head, grid);
        if (mine.isEmpty()) { Label none = text("Nothing saved yet. Open a title and choose \"Add to my list\".", "dim"); none.setPadding(new Insets(0, 28, 0, 28)); column.getChildren().add(none); }
        return scroller(column);
    }

    private Node details(MediaItem m) {
        StackPane top = new StackPane();
        VBox words = new VBox(12);
        words.setPadding(new Insets(200, 28, 30, 28));
        words.setMaxWidth(980);
        ImageView art = new ImageView();
        art.setPreserveRatio(true);
        art.fitWidthProperty().bind(top.widthProperty());
        art.setOpacity(0.45);
        String back = m.backdrop(1280);
        if (back != null && !back.isEmpty()) art.setImage(new Image(back, true));
        Region fade = new Region();
        fade.setStyle("-fx-background-color: linear-gradient(to top, #0b0d12 35%, transparent 100%);");
        top.getChildren().addAll(art, fade, words);
        StackPane.setAlignment(art, Pos.TOP_CENTER);
        StackPane.setAlignment(words, Pos.TOP_LEFT);

        Label meta = text(join(m.year, m.genres, m.rating.isEmpty() ? "" : "IMDb " + m.rating), "dim");
        Label summary = text(m.summary, null);
        Label cast = text("", "dim");
        HBox actions = new HBox(10);
        VBox episodes = new VBox(8);
        if (!m.isShow()) actions.getChildren().add(primary("Play", () -> sources(m, null, 0, 0)));
        Button save = pill("", null);
        Runnable label = () -> save.setText(saved(m) ? "Remove from my list" : "Add to my list");
        save.setOnAction(e -> { if (saved(m)) library.forget(m); else library.add(m); label.run(); });
        label.run();
        actions.getChildren().add(save);
        words.getChildren().addAll(text(m.title, "h1"), meta, actions, summary, cast, episodes);

        io.execute(() -> {
            CatalogRepository.Details d;
            try { d = catalog.details(m); } catch (Exception e) { return; }
            Platform.runLater(() -> {
                if (!d.summary.isEmpty()) summary.setText(d.summary);
                meta.setText(join(m.year, d.runtime, TextJoin.of(d.genres, 3), d.rating.isEmpty() ? "" : "IMDb " + d.rating));
                if (!d.cast.isEmpty()) cast.setText("With " + TextJoin.of(d.cast, 6));
                if (m.isShow() && !d.episodes.isEmpty()) fillEpisodes(m, d, episodes);
            });
        });
        return scroller(top);
    }

    private void fillEpisodes(MediaItem m, CatalogRepository.Details d, VBox into) {
        FlowPane seasons = new FlowPane(8, 8);
        VBox list = new VBox(8);
        List<Button> chips = new ArrayList<>();
        for (int s : d.seasons()) {
            Button chip = watchFocus(new Button(s == 0 ? "Specials" : "Season " + s));
            chip.getStyleClass().add("chip");
            chip.setOnAction(e -> {
                for (Button c : chips) c.getStyleClass().remove("on");
                chip.getStyleClass().add("on");
                list.getChildren().clear();
                for (CatalogRepository.Episode ep : d.season(s)) {
                    VBox two = new VBox(2, text(ep.number + ". " + (ep.title == null || ep.title.isEmpty() ? "Episode " + ep.number : ep.title), null));
                    if (ep.overview != null && !ep.overview.isEmpty()) { Label o = text(ep.overview, "dim"); o.setWrapText(false); two.getChildren().add(o); }
                    Button line = watchFocus(new Button());
                    line.setGraphic(two);
                    line.setMaxWidth(Double.MAX_VALUE);
                    line.getStyleClass().add("rowline");
                    line.setOnAction(x -> sources(m, ep.id, ep.season, ep.number));
                    list.getChildren().add(line);
                }
            });
            chips.add(chip);
            seasons.getChildren().add(chip);
        }
        into.getChildren().setAll(text("Episodes", "h2"), seasons, list);
        if (!chips.isEmpty()) chips.get(0).fire();
    }

    private boolean saved(MediaItem m) { for (MediaItem x : library.titles(0, 0)) if (x.id.equals(m.id)) return true; return false; }

    /** The ways to watch a title, from the add-ons the viewer installed, listed as they answer. */
    private void sources(MediaItem m, String episodeId, int season, int episode) {
        if (addons.streamers().isEmpty()) {
            notice("No sources yet", "Phone TV comes with no sources of its own. Add a Stremio add-on that offers streams, and titles will play from it.",
                    "Open Add-ons", (Runnable) () -> tabs.get(4).fire());
            return;
        }
        VBox column = new VBox(8);
        column.setPadding(new Insets(22, 28, 30, 28));
        Label status = text("Asking your add-ons…", "dim");
        VBox list = new VBox(8);
        column.getChildren().addAll(text(m.title + (episodeId == null ? "" : "  ·  S" + season + " E" + episode), "h2"), status, list);
        Node page = scroller(column);
        push(page);
        final String type = episodeId == null && !m.isShow() ? "movie" : "series";
        addons.streams(type, episodeId == null ? m.id : episodeId, (soFar, done, waiting) -> {
            final List<Addons.Stream> now = new ArrayList<>(soFar);
            Platform.runLater(() -> {
                if (!pages.contains(page)) return;
                boolean had = !list.getChildren().isEmpty();
                list.getChildren().clear();
                for (Addons.Stream s : now) {
                    String first = s.name == null ? "" : s.name.replace('\n', ' ');
                    String second = join(s.title == null ? "" : s.title.replace('\n', ' '), s.size > 0 ? Addons.sizeLabel(s.size) : "", s.addon);
                    Label detail = text(second, "dim");
                    detail.setWrapText(false);
                    Button line = watchFocus(new Button());
                    line.setGraphic(new VBox(2, text(first, null), detail));
                    line.setMaxWidth(Double.MAX_VALUE);
                    line.getStyleClass().add("rowline");
                    line.setOnAction(e -> play(m, episodeId, season, episode, s));
                    list.getChildren().add(line);
                }
                status.setText(done ? (now.isEmpty() ? "Your add-ons have nothing for this one." : now.size() + " sources") : "Asking your add-ons… " + now.size() + " so far");
                if (!had && !now.isEmpty()) list.getChildren().get(0).requestFocus();
            });
        });
    }

    private void play(MediaItem m, String episodeId, int season, int episode, Addons.Stream s) {
        if (s.externalUrl != null && !s.playable() && s.infoHash == null) { getHostServices().showDocument(s.externalUrl); return; }
        if (s.ytId != null && !s.playable()) { getHostServices().showDocument("https://www.youtube.com/watch?v=" + s.ytId); return; }
        io.execute(() -> {
            String url = null, problem = null;
            try {
                if (s.playable()) url = s.url;
                else if (s.infoHash != null) {
                    if (Debrid.signedIn(prefs).isEmpty()) problem = "This source is a torrent. On a computer, Phone TV plays torrents through a download service (Real-Debrid, TorBox or Premiumize). Add yours in Settings, or pick a source with a direct link.";
                    else url = Debrid.address(prefs, s, season, episode, null);
                } else problem = "This source has nothing Phone TV can play.";
            } catch (Exception e) { problem = CatalogRepository.describe(e); }
            final String address = url, trouble = problem;
            Platform.runLater(() -> {
                if (address == null) { notice("Can't play this source", trouble); return; }
                openPlayer(m, episodeId, season, episode, address, s);
            });
        });
    }

    // ------------------------------------------------------------------ the player

    private Label clock, length, opening;
    private Slider line;
    private VBox controls;
    private long hideAt, lastLength;
    private boolean dragging, logged;
    private javafx.animation.Timeline hider;

    private void openPlayer(MediaItem m, String episodeId, int season, int episode, String url, Addons.Stream s) {
        if (!DesktopPlayer.ready()) {
            notice("The player part is missing", "Phone TV plays video with VLC's engine, and it couldn't be found on this computer. Install VLC from videolan.org, or reinstall Phone TV. You can also open this source in another player.",
                    "Open in another player", (Runnable) () -> getHostServices().showDocument(url));
            return;
        }
        final String key = episodeId == null ? m.id : episodeId;
        final android.content.SharedPreferences places = ctx.getSharedPreferences("places", 0);
        ImageView picture = new ImageView();
        picture.setPreserveRatio(true);
        picture.fitWidthProperty().bind(root.widthProperty());
        picture.fitHeightProperty().bind(root.heightProperty());
        opening = text("Opening…", "h2");
        clock = text("0:00", null);
        length = text("", null);
        line = new Slider(0, 1, 0);
        HBox.setHgrow(line, Priority.ALWAYS);
        line.setFocusTraversable(false);
        line.valueChangingProperty().addListener((o, was, is) -> { dragging = is; if (!is && lastLength > 0) player.seekTo((long) (line.getValue() * lastLength)); });
        line.setOnMouseReleased(e -> { if (lastLength > 0) player.seekTo((long) (line.getValue() * lastLength)); });
        Button pause = pill("Pause", null);
        pause.setOnAction(e -> { player.toggle(); pause.setText(player.isPlaying() ? "Play" : "Pause"); });
        Button audio = pill("Audio", null), subs = pill("Subtitles", null);
        audio.setOnAction(e -> tracks(audio, player.audios(), player.audio(), player::audio));
        subs.setOnAction(e -> tracks(subs, player.subtitles(), player.subtitle(), player::subtitle));
        Slider volume = new Slider(0, 150, 100);
        volume.setPrefWidth(110);
        volume.setFocusTraversable(false);
        volume.valueProperty().addListener((o, was, is) -> player.volume(is.intValue()));
        Button full = pill("Full screen", () -> stage.setFullScreen(!stage.isFullScreen()));
        Button leave = pill("Back", this::closePlayer);
        HBox buttons = new HBox(10, pause, clock, line, length, audio, subs, text("Vol", "dim"), volume, full, leave);
        buttons.setAlignment(Pos.CENTER_LEFT);
        controls = new VBox(8, text(m.title + (episodeId == null ? "" : "  ·  S" + season + " E" + episode), "h2"), buttons);
        controls.getStyleClass().add("controls");
        controls.setMaxHeight(Region.USE_PREF_SIZE);
        StackPane page = new StackPane(picture, opening, controls);
        page.setStyle("-fx-background-color: black;");
        StackPane.setAlignment(controls, Pos.BOTTOM_CENTER);
        page.setOnMouseMoved(e -> wake());
        page.setOnMouseClicked(e -> { if (e.getClickCount() == 2) stage.setFullScreen(!stage.isFullScreen()); });
        playerPage = page;
        root.getChildren().add(page);
        logged = false;
        lastLength = 0;
        wake();
        hider = new javafx.animation.Timeline(new javafx.animation.KeyFrame(javafx.util.Duration.millis(500), e -> {
            boolean show = System.currentTimeMillis() < hideAt || !player.isPlaying();
            controls.setVisible(show);
            page.setCursor(show ? Cursor.DEFAULT : Cursor.NONE);
        }));
        hider.setCycleCount(javafx.animation.Animation.INDEFINITE);
        hider.play();
        long resume = places.getLong(key, 0);
        player.open(picture, url, s.headers, resume, new DesktopPlayer.Events() {
            @Override public void playing() { opening.setVisible(false); pause.setText("Pause"); }
            @Override public void time(long ms, long len) {
                lastLength = len;
                clock.setText(DesktopApp.time(ms));
                length.setText(len > 0 ? DesktopApp.time(len) : "");
                if (!dragging && len > 0) line.setValue(ms / (double) len);
                if (ms > 60_000 && ms % 10_000 < 1_000) places.edit().putLong(key, len > 0 && ms > len * 0.95 ? 0 : ms).apply();
                // Two minutes in counts as watched, as on the TV app.
                if (!logged && ms > 120_000) { logged = true; library.watched(m, episodeId == null ? "" : "S" + season + " · E" + episode, "Phone TV"); }
            }
            @Override public void ended() { places.edit().putLong(key, 0).apply(); closePlayer(); }
            @Override public void failed() {
                closePlayer();
                notice("This source didn't play", "The link may have expired or the server refused it. Pick another source.");
            }
        });
        pause.requestFocus();
    }

    private void wake() { hideAt = System.currentTimeMillis() + 3500; if (controls != null) controls.setVisible(true); }

    private void playerKeys(KeyEvent e) {
        wake();
        switch (e.getCode()) {
            case SPACE: case K: player.toggle(); break;
            case LEFT: player.seekBy(e.isShiftDown() ? -60_000 : -10_000); break;
            case RIGHT: player.seekBy(e.isShiftDown() ? 60_000 : 10_000); break;
            case UP: player.volume(player.volume() + 5); break;
            case DOWN: player.volume(player.volume() - 5); break;
            case F: stage.setFullScreen(!stage.isFullScreen()); break;
            default: return;
        }
        e.consume();
    }

    private void tracks(Button from, List<TrackDescription> list, int current, java.util.function.IntConsumer choose) {
        ContextMenu menu = new ContextMenu();
        for (TrackDescription t : list) {
            MenuItem item = new MenuItem((t.id() == current ? "\u2713  " : "     ") + t.description());
            item.setOnAction(e -> choose.accept(t.id()));
            menu.getItems().add(item);
        }
        if (menu.getItems().isEmpty()) menu.getItems().add(new MenuItem("None in this video"));
        Bounds b = from.localToScreen(from.getBoundsInLocal());
        menu.show(from, b.getMinX(), b.getMinY() - 30 * menu.getItems().size() - 12);
    }

    private void closePlayer() {
        if (hider != null) hider.stop();
        player.close();
        if (playerPage != null) root.getChildren().remove(playerPage);
        playerPage = null;
        if (stage.isFullScreen()) stage.setFullScreen(false);
        Node page = pages.peek();
        if (page != null) Platform.runLater(() -> focusFirst(page));
    }

    private static String time(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format("%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) : String.format("%d:%02d", s / 60, s % 60);
    }

    // ------------------------------------------------------------------ add-ons and settings

    private Node addonsPage() {
        VBox column = new VBox(10);
        column.setPadding(new Insets(22, 28, 30, 28));
        TextField link = new TextField();
        link.setPromptText("Paste an add-on's link (it ends in manifest.json)");
        link.getStyleClass().add("field");
        HBox.setHgrow(link, Priority.ALWAYS);
        VBox list = new VBox(8);
        Label status = text("", "dim");
        Runnable[] fill = new Runnable[1];
        Runnable install = () -> {
            String typed = link.getText().trim();
            if (typed.isEmpty()) return;
            status.setText("Adding…");
            io.execute(() -> {
                String said;
                try { said = "Added " + addons.install(typed).name + "."; link.clear(); }
                catch (Exception e) { said = "That didn't work: " + Addons.why(ctx, e); }
                final String out = said;
                Platform.runLater(() -> { status.setText(out); fill[0].run(); });
            });
        };
        link.setOnAction(e -> install.run());
        fill[0] = () -> {
            list.getChildren().clear();
            for (Addons.Addon a : new ArrayList<>(addons.all())) {
                Label about = text(a.description, "dim");
                about.setWrapText(false);
                VBox words = new VBox(2, text(a.name + (a.enabled ? "" : "  (off)"), null), about);
                HBox.setHgrow(words, Priority.ALWAYS);
                HBox line = new HBox(10, words);
                if (!Boolean.FALSE.equals(a.configurable)) line.getChildren().add(pill("Configure", () -> { addons.reconfigure(a); getHostServices().showDocument(Addons.configurePage(a)); status.setText("Its settings page is open in your browser. Copy the new install link it gives you and paste it above: it takes this one's place."); }));
                line.getChildren().add(pill(a.enabled ? "Turn off" : "Turn on", () -> { addons.setEnabled(a, !a.enabled); fill[0].run(); }));
                line.getChildren().add(pill("Remove", () -> { addons.remove(a); fill[0].run(); }));
                line.getStyleClass().add("rowline");
                list.getChildren().add(line);
            }
            if (list.getChildren().isEmpty()) list.getChildren().add(text("No add-ons yet. Phone TV works with Stremio add-ons: catalogs, sources and subtitles.", "dim"));
        };
        fill[0].run();
        column.getChildren().addAll(text("Add-ons", "h2"), new HBox(10, link, primary("Add", install)), status, list);
        return scroller(column);
    }

    private Node settings() {
        VBox column = new VBox(12);
        column.setPadding(new Insets(22, 28, 30, 28));
        column.getChildren().addAll(text("Download services", "h2"), text("With one of these signed in, torrent sources play as ordinary links. Paste the key from your account page.", "dim"));
        for (String service : Debrid.SERVICES) {
            TextField key = new TextField(prefs.debridKey(service));
            key.setPromptText(Debrid.name(service) + " key");
            key.getStyleClass().add("field");
            HBox.setHgrow(key, Priority.ALWAYS);
            Label state = text(prefs.debridKey(service).isEmpty() ? "Not signed in" : "Signed in" + (prefs.debridAccount(service).isEmpty() ? "" : " as " + prefs.debridAccount(service)), "dim");
            Runnable save = () -> {
                String typed = key.getText().trim();
                if (typed.isEmpty()) { prefs.setDebridKey(service, ""); prefs.setDebridAccount(service, ""); state.setText("Not signed in"); return; }
                state.setText("Checking…");
                io.execute(() -> {
                    String said;
                    try { String who = Debrid.account(service, typed); prefs.setDebridKey(service, typed); prefs.setDebridAccount(service, who == null ? "" : who); said = "Signed in" + (who == null || who.isEmpty() ? "" : " as " + who); }
                    catch (Exception e) { said = "That key wasn't accepted: " + CatalogRepository.describe(e); }
                    final String out = said;
                    Platform.runLater(() -> state.setText(out));
                });
            };
            key.setOnAction(e -> save.run());
            Label name = text(Debrid.name(service), null);
            name.setMinWidth(110);
            HBox line = new HBox(10, name, key, pill("Save", save), pill("Get a key", () -> getHostServices().showDocument(Debrid.keyPage(service))));
            line.setAlignment(Pos.CENTER_LEFT);
            column.getChildren().addAll(line, state);
        }
        File vlc = DesktopPlayer.bundled();
        column.getChildren().addAll(text("About", "h2"),
                text("Phone TV " + BuildConfig.VERSION_NAME + " for computers, by zGenMedia. Free and open source (GPL-3.0). It comes with no content: you add your own add-ons and services.", "dim"),
                text("Player: VLC's engine, " + (vlc != null ? "included with this install" : DesktopPlayer.ready() ? "from the VLC on this computer" : "not found (install VLC from videolan.org)"), "dim"),
                text("Your setup is kept in " + dataDir().getPath(), "dim"),
                new HBox(10, pill("Check for updates", () -> checkForUpdate(true)), pill("Website", () -> getHostServices().showDocument(SITE)),
                        pill("Open the setup folder", () -> getHostServices().showDocument(dataDir().toURI().toString()))));
        return scroller(column);
    }

    /** The site says which computer version is newest. Asked once at start, quietly, and from Settings. */
    private void checkForUpdate(boolean asked) {
        io.execute(() -> {
            try {
                JSONObject o = new JSONObject(new String(Http.get(SITE + "desktop.json"), StandardCharsets.UTF_8));
                String newest = o.optString("version");
                boolean newer = compare(newest, BuildConfig.VERSION_NAME) > 0;
                Platform.runLater(() -> {
                    if (newer) notice("Phone TV " + newest + " is out", o.optString("notes", "A newer version is ready to download."),
                            "Download", (Runnable) () -> getHostServices().showDocument(o.optString("page", SITE)));
                    else if (asked) notice("Up to date", "This is the newest version, " + BuildConfig.VERSION_NAME + ".");
                });
            } catch (Exception e) {
                if (asked) Platform.runLater(() -> notice("Couldn't check", "The update check didn't get an answer. Try again in a while."));
            }
        });
    }

    static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = 0, q = 0;
            try { if (i < x.length) p = Integer.parseInt(x[i].replaceAll("\\D", "")); if (i < y.length) q = Integer.parseInt(y[i].replaceAll("\\D", "")); } catch (NumberFormatException ignored) { }
            if (p != q) return p - q;
        }
        return 0;
    }

    private static String join(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) { if (p == null || p.isEmpty()) continue; if (b.length() > 0) b.append("  ·  "); b.append(p); }
        return b.toString();
    }

    private static final class TextJoin {
        static String of(List<String> parts, int most) { return String.join(", ", parts.subList(0, Math.min(most, parts.size()))); }
    }
}
