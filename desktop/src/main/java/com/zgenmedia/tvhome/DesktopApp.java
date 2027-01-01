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

    Context ctx;
    Prefs prefs;
    Addons addons;
    Library library;
    private CatalogRepository catalog;
    DesktopImages images;
    final ExecutorService io = Executors.newFixedThreadPool(6, r -> { Thread t = new Thread(r, "phonetv-io"); t.setDaemon(true); return t; });

    Stage stage;
    StackPane root;
    private final StackPane toasts = new StackPane(), asks = new StackPane(), leaving = new StackPane();
    private BorderPane shell;
    private HBox bar;
    private final List<Button> tabs = new ArrayList<>();
    private final Deque<Node> pages = new ArrayDeque<>();
    private TextField search;
    final DesktopPlayer player = new DesktopPlayer();
    private TraktClient trakt;
    private Node playerPage;
    private DesktopPeople people;
    private DesktopAccount account;
    DesktopLive live;
    DesktopApps launcher;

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
        images = new DesktopImages(ctx.getCacheDir());
        people = new DesktopPeople(this);
        live = new DesktopLive(this);
        player.tones = prefs;
        trakt = new TraktClient(ctx, prefs);
        launcher = new DesktopApps(this);
        android.widget.Toast.shown = this::say;

        bar = new HBox();
        bar.getStyleClass().add("bar");
        Label brand = new Label("Phone TV");
        brand.getStyleClass().add("brand");
        brand.setPadding(new Insets(0, 12, 0, 0));
        brand.setMinWidth(Region.USE_PREF_SIZE);
        bar.getChildren().add(brand);
        tab("For you", this::home);
        tab("Movies", () -> browse("movie"));
        tab("Shows", () -> browse("series"));
        tab("Live TV", () -> live.page());
        tab("Apps", () -> launcher.page());
        tab("Library", this::myList);
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        search = new TextField();
        search.setPromptText("Search movies and shows");
        search.getStyleClass().add("field");
        search.setPrefWidth(250);
        search.setMinWidth(130);
        search.setOnAction(e -> { String q = search.getText().trim(); if (!q.isEmpty()) { select(null); show(results(q)); } });
        bar.getChildren().addAll(gap, search);
        tab("Add-ons", this::addonsPage);
        tab("Settings", this::settings);

        shell = new BorderPane();
        shell.setTop(bar);
        root = new StackPane(shell);
        // Over everything, and not a page: Back never has to close it.
        toasts.setMouseTransparent(true);
        toasts.setPickOnBounds(false);
        asks.setPickOnBounds(false);
        leaving.setMouseTransparent(true);
        root.getChildren().addListener((javafx.collections.ListChangeListener<Node>) c -> {
            while (c.next()) {
                for (Node n : c.getAddedSubList()) if (n.getStyleClass().contains("shade") && n instanceof StackPane && !((StackPane) n).getChildren().isEmpty()) {
                    Node panel = ((StackPane) n).getChildren().get(0);
                    StackPane.setAlignment(panel, Pos.CENTER_RIGHT);
                    StackPane.setMargin(panel, new Insets(24));
                    fromRight(panel);
                }
                for (Node n : c.getRemoved()) if (n.getStyleClass().contains("shade") && n instanceof StackPane && !((StackPane) n).getChildren().isEmpty())
                    Platform.runLater(() -> { if (n.getParent() == null) leave(((StackPane) n).getChildren().get(0), null); });
            }
        });
        Scene scene = new Scene(new Frame(new StackPane(root, leaving, asks, toasts)), 1280, 760);
        scene.getStylesheets().add(DesktopApp.class.getResource("/desktop/app.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, this::keys);
        scene.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> { if (e.getButton() == MouseButton.BACK) { back(); e.consume(); } });
        stage.setTitle("Phone TV");
        stage.setMinWidth(900);
        stage.setMinHeight(560);
        try { stage.getIcons().add(new Image(DesktopApp.class.getResourceAsStream("/desktop/icon.png"))); } catch (Exception ignored) { }
        stage.setScene(scene);
        paint();
        stage.setFullScreenExitHint("");
        stage.setOnCloseRequest(e -> { player.close(); Platform.exit(); System.exit(0); });
        if (launcher.fullAtStart()) stage.setFullScreen(true);
        stage.show();
        live.starting();
        live.watchReminders();
        account = new DesktopAccount(this);
        go("For you");
        if (System.getProperty("phonetv.selftest") != null) { selfTest(new File(System.getProperty("phonetv.selftest"))); return; }
        String open = System.getProperty("phonetv.open", "");
        if (open.equals("addons")) go("Add-ons");
        else if (open.equals("settings")) go("Settings");
        else if (open.startsWith("live")) go("Live TV");
        else if (open.equals("apps")) go("Apps");
        else if (open.equals("library")) go("Library");
        else if (open.startsWith("Q")) { Library.Person p = new Library.Person(); p.id = open; p.name = System.getProperty("phonetv.name", ""); people.open(p); }
        else if (open.startsWith("play:")) sources(MediaItem.catalog(open.substring(5), "movie", System.getProperty("phonetv.name", ""), ""), null, 0, 0);
        else if (open.startsWith("tt")) push(details(MediaItem.catalog(open, open.contains(":") ? "series" : System.getProperty("phonetv.type", "movie"), "", "")));
        checkForUpdate(false);
        welcome();
        launcher.begin();
    }

    /** Full screen is looked at from the couch, so everything on it is drawn larger, as a TV does. */
    private final class Frame extends Region {
        private final Region all;
        private final javafx.scene.transform.Scale size = new javafx.scene.transform.Scale(1, 1, 0, 0);
        Frame(Region all) {
            this.all = all;
            all.getTransforms().add(size);
            getChildren().add(all);
            stage.fullScreenProperty().addListener((o, was, is) -> requestLayout());
        }
        @Override protected void layoutChildren() {
            double k = stage.isFullScreen() ? Math.max(1, Math.min(getHeight() / 720, getWidth() / 1240)) : 1;
            size.setX(k);
            size.setY(k);
            all.resizeRelocate(0, 0, getWidth() / k, getHeight() / k);
        }
    }

    /** The tab beside this one, for a controller's shoulder buttons. */
    void nextTab(int by) {
        if (playerPage != null) return;
        int at = 0;
        for (int i = 0; i < tabs.size(); i++) if (tabs.get(i).getStyleClass().contains("on")) at = i;
        Button to = tabs.get(Math.floorMod(at + by, tabs.size()));
        to.requestFocus();
        to.fire();
    }

    /** A computer that has never run Phone TV is asked once: look around with the demo, or set it up. */
    private void welcome() {
        final android.content.SharedPreferences own = ctx.getSharedPreferences("desktop", 0);
        if (own.getBoolean("welcomed", false)) return;
        own.edit().putBoolean("welcomed", true).apply();
        // Someone who had Phone TV before this question existed already has there own setup.
        if (!addons.all().isEmpty() || Library.of(ctx).titleCount() > 0) return;
        notice("Welcome to Phone TV", "Have an account? Sign in and most of the set-up is done for you. Or look around with the demo, or set it up yourself. The demo is a ready-made look and a sample list. "
                + "Nothing is signed in and nothing plays until you add your own add-ons. You can do the other one later.",
                "Sign in or register", (Runnable) () -> go("Settings"), "Try the demo", (Runnable) this::demo, "Set it up myself", (Runnable) () -> go("Add-ons"));
    }

    private void demo() {
        final String text;
        try (java.io.InputStream in = DesktopApp.class.getResourceAsStream("/demo_setup.json")) {
            if (in == null) throw new java.io.IOException("no demo");
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (java.io.IOException e) { notice("The demo didn't load", String.valueOf(e.getMessage())); return; }
        io.execute(() -> {
            String said;
            try { said = DesktopSetup.apply(ctx, prefs, text); }
            catch (Exception e) { said = null; }
            final boolean ok = said != null;
            Platform.runLater(() -> {
                if (!ok) { notice("The demo didn't load", "Nothing was changed. You can still set Phone TV up under Add-ons and Settings."); return; }
                go("For you");
                notice("This is the demo", "The look and the sample list are in, so have a look around. Phone TV comes with no films or shows of its own, so nothing plays yet. "
                        + "Add your own under Add-ons and Settings when you are ready. Everything in the demo can be changed or removed.");
            });
        });
    }

    private void selfTest(File report) {
        io.execute(() -> {
            StringBuilder out = new StringBuilder("ui ok\n");
            out.append("vlc folder: ").append(DesktopPlayer.bundled()).append('\n');
            out.append(DesktopPlayer.selfTest()).append('\n');
            if (PcApps.WINDOWS || PcApps.MAC) out.append(launcher.selfTest(report.getAbsoluteFile().getParentFile()));
            try { java.nio.file.Files.write(report.toPath(), out.toString().getBytes(StandardCharsets.UTF_8)); } catch (Exception ignored) { }
            System.exit(out.indexOf("played ok") >= 0 ? 0 : 3);
        });
    }

    // ------------------------------------------------------------------ moving around

    private void tab(String name, Callable<Node> page) {
        Button b = new Button(name);
        b.getStyleClass().add("tab");
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.setOnAction(e -> { if (!b.getStyleClass().contains("on")) looked = ""; select(b); try { show(page.call()); } catch (Exception x) { notice("Phone TV", String.valueOf(x.getMessage())); } });
        tabs.add(b);
        bar.getChildren().add(b);
    }

    /** Opens a tab by its name. */
    void go(String name) {
        for (Button t : tabs) if (t.getText().equals(name)) {
            // The page that is already up, drawn again after a change: it stays where it was, and so does the remote.
            Node was = t.getStyleClass().contains("on") && shell.getCenter() instanceof ScrollPane ? shell.getCenter() : null;
            int at = was == null ? -1 : stops(was).indexOf(shell.getScene().getFocusOwner());
            double down = was == null ? 0 : ((ScrollPane) was).getVvalue();
            t.fire();
            Node now = shell.getCenter();
            if (was == null || now == was || !(now instanceof ScrollPane)) return;
            now.applyCss();
            ((ScrollPane) now).layout();
            List<Node> all = stops(now);
            if (at >= 0 && at < all.size()) all.get(at).requestFocus();
            ((ScrollPane) now).setVvalue(down);
            Platform.runLater(() -> ((ScrollPane) now).setVvalue(down));
            return;
        }
    }

    /** Everything on a page the keys can land on, top to bottom. */
    private static List<Node> stops(Node page) {
        List<Node> out = new ArrayList<>();
        Node in = page instanceof ScrollPane ? ((ScrollPane) page).getContent() : page;
        if (in instanceof Button || in instanceof TextField) { if (in.isVisible()) out.add(in); }
        else if (in instanceof javafx.scene.Parent && in.isVisible()) for (Node n : ((javafx.scene.Parent) in).getChildrenUnmodifiable()) out.addAll(stops(n));
        return out;
    }

    private String looked = "";

    /** The box at the top of Settings: what doesn't match is left out, the rest works as always. */
    private void finder(VBox column) {
        TextField box = new TextField(looked);
        box.setPromptText(ctx.getString(R.string.set_find_box));
        box.getStyleClass().add("field");
        box.setMaxWidth(560);
        Label none = text("", "dim");
        Runnable sift = () -> {
            String want = looked.trim().toLowerCase(java.util.Locale.ROOT);
            boolean any = false, all = false;
            Node heading = null;
            String about = "";
            List<Node> lines = column.getChildren();
            for (int i = 2; i < lines.size(); i++) {
                Node n = lines.get(i);
                boolean head = n.getStyleClass().contains("h2"), show = want.length() < 2;
                if (head) {
                    heading = n;
                    about = said(n) + (i + 1 < lines.size() && lines.get(i + 1).getStyleClass().contains("dim") ? " " + said(lines.get(i + 1)) : "");
                    all = !show && SettingsWords.match(want, about);
                }
                show |= all || !head && !n.getStyleClass().contains("dim") && SettingsWords.match(want, said(heading) + " " + said(n));
                n.setVisible(show);
                n.setManaged(show);
                if (show && heading != null) { heading.setVisible(true); heading.setManaged(true); }
                any |= show;
            }
            none.setText(any ? "" : ctx.getString(R.string.set_find_none, looked.trim()));
            none.setVisible(!any);
            none.setManaged(!any);
        };
        box.textProperty().addListener((o, was, is) -> { looked = is; sift.run(); });
        column.getChildren().add(0, none);
        column.getChildren().add(0, box);
        sift.run();
    }

    private static String said(Node n) {
        if (n == null) return "";
        StringBuilder s = new StringBuilder(n.getUserData() instanceof String ? n.getUserData() + " " : "");
        if (n instanceof javafx.scene.control.Labeled) s.append(((javafx.scene.control.Labeled) n).getText());
        else if (n instanceof TextField) s.append(((TextField) n).getPromptText());
        else if (n instanceof javafx.scene.Parent) for (Node c : ((javafx.scene.Parent) n).getChildrenUnmodifiable()) s.append(said(c)).append(' ');
        return s.toString().toLowerCase(java.util.Locale.ROOT);
    }

    private void select(Button on) { for (Button t : tabs) { t.getStyleClass().remove("on"); if (t == on) t.getStyleClass().add("on"); } }

    /** A tab's page: nothing to go back to. */
    private void show(Node page) { pages.clear(); pages.push(page); shell.setCenter(page); }

    /** A page opened from another: Back (Esc, Backspace or the mouse's back button) returns. */
    void push(Node page) { pages.push(page); shell.setCenter(page); Platform.runLater(() -> focusFirst(page)); }

    /** A box is up over a film or a channel: the keys are for it. */
    private boolean boxOverPlayer() {
        return playerPage != null && root.getChildren().get(root.getChildren().size() - 1).getStyleClass().contains("shade");
    }

    private void back() {
        if (boxOverPlayer() || root.getChildren().size() > 1 && playerPage == null) { root.getChildren().remove(root.getChildren().size() - 1); return; } // a notice
        if (playerPage != null) { if (!live.back()) closePlayer(); return; }
        if (stage.isFullScreen()) { stage.setFullScreen(false); return; }
        if (pages.size() > 1) { pages.pop(); shell.setCenter(pages.peek()); }
    }

    private void keys(KeyEvent e) {
        boolean typing = e.getTarget() instanceof TextField;
        if (e.getCode() == KeyCode.F11) { stage.setFullScreen(!stage.isFullScreen()); e.consume(); return; }
        if (answer != null && !typing && (e.getCode() == KeyCode.ENTER || e.getCode() == KeyCode.ESCAPE)) { answer.accept(e.getCode() == KeyCode.ENTER); e.consume(); return; }
        if (e.getCode() == KeyCode.ESCAPE || (e.getCode() == KeyCode.BACK_SPACE && !typing)) { back(); e.consume(); return; }
        if (playerPage != null && !typing && !boxOverPlayer()) { playerKeys(e); return; }
        if (e.getCode().isArrowKey() && !e.isShortcutDown() && !e.isAltDown() && !e.isShiftDown() && arrow(e)) { e.consume(); return; }
        if (e.getCode() == KeyCode.ENTER && e.getTarget() instanceof Button) { ((Button) e.getTarget()).fire(); e.consume(); return; }
        if (e.isShortcutDown() && e.getCode() == KeyCode.F) { search.requestFocus(); e.consume(); }
    }

    /** Arrow keys and a remote's cross: to the nearest thing that way, a row at a time. False leaves the key to whatever has it now. */
    private boolean arrow(KeyEvent e) {
        KeyCode way = e.getCode();
        boolean upright = way == KeyCode.UP || way == KeyCode.DOWN;
        Node at = stage.getScene().getFocusOwner();
        if (root.getChildren().size() == 1 && shell.getCenter() instanceof DesktopVod && ((DesktopVod) shell.getCenter()).arrow(way, at)) return true;
        if (at instanceof javafx.scene.control.ListView) {
            javafx.scene.control.ListView<?> list = (javafx.scene.control.ListView<?>) at;
            int i = list.getSelectionModel().getSelectedIndex();
            if (upright && !(way == KeyCode.UP && i <= 0)) return false;
        } else if (at instanceof Slider || at instanceof javafx.scene.control.ComboBox || (at instanceof TextField && !upright)) return false;
        Node over = root.getChildren().get(root.getChildren().size() - 1);
        List<Node> all = new ArrayList<>();
        stops(over, all);
        if (all.isEmpty()) return false;
        if (at == null || !all.contains(at)) { all.get(0).requestFocus(); return true; }
        Bounds f = at.localToScene(at.getBoundsInLocal());
        double width = stage.getScene().getWidth(), near = Double.MAX_VALUE, best = Double.MAX_VALUE;
        Node to = null;
        for (Node n : all) { // how far the nearest row that way is
            Bounds b = n.localToScene(n.getBoundsInLocal());
            if (n == at || !upright || !past(way, f, b) || b.getCenterX() < 0 || b.getCenterX() > width) continue;
            near = Math.min(near, way == KeyCode.DOWN ? b.getMinY() - f.getMaxY() : f.getMinY() - b.getMaxY());
        }
        for (Node n : all) {
            Bounds b = n.localToScene(n.getBoundsInLocal());
            if (n == at || !past(way, f, b)) continue;
            double away;
            if (upright) {
                if (b.getCenterX() < 0 || b.getCenterX() > width || (way == KeyCode.DOWN ? b.getMinY() - f.getMaxY() : f.getMinY() - b.getMaxY()) > near + 24) continue;
                away = f.getMinX() < b.getMaxX() && b.getMinX() < f.getMaxX() ? Math.abs(b.getMinX() - f.getMinX()) * 0.01 : Math.abs(b.getCenterX() - f.getCenterX());
            } else {
                if (b.getMaxY() < f.getMinY() + 4 || b.getMinY() > f.getMaxY() - 4) continue; // only along the same row
                away = Math.abs(b.getCenterX() - f.getCenterX()) + Math.abs(b.getCenterY() - f.getCenterY()) * 0.2;
            }
            if (away < best) { best = away; to = n; }
        }
        if (to != null) to.requestFocus();
        else if (way == KeyCode.UP) for (Node p = at.getParent(); p != null; p = p.getParent()) if (p instanceof ScrollPane) ((ScrollPane) p).setVvalue(0);
        return true;
    }

    private static boolean past(KeyCode way, Bounds f, Bounds b) {
        switch (way) {
            case UP: return b.getCenterY() < f.getMinY() + 2;
            case DOWN: return b.getCenterY() > f.getMaxY() - 2;
            case LEFT: return b.getCenterX() < f.getCenterX() - 4;
            default: return b.getCenterX() > f.getCenterX() + 4;
        }
    }

    /** Everything under here that can be stood on. */
    private static void stops(Node n, List<Node> out) {
        if (!n.isVisible() || n.isDisabled()) return;
        if (n.isFocusTraversable() && !(n instanceof ScrollPane)) { out.add(n); return; }
        if (n instanceof ScrollPane) { Node in = ((ScrollPane) n).getContent(); if (in != null) stops(in, out); return; }
        if (n instanceof javafx.scene.Parent) for (Node c : ((javafx.scene.Parent) n).getChildrenUnmodifiable()) stops(c, out);
    }

    private static void focusFirst(Node page) {
        if (page instanceof DesktopVod) { ((DesktopVod) page).start(); return; }
        page.applyCss(); // a page that was only just put up has nothing to be found in it untill it has been styled
        Node n = page.lookup(".primary");
        if (n == null) n = page.lookup(".card");
        if (n == null) n = page.lookup(".rowline");
        if (n == null) n = page.lookup(".pill");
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

    static <T extends Node> T watchFocus(T n) {
        n.focusedProperty().addListener((o, was, is) -> { if (is) reveal(n); });
        return n;
    }

    ScrollPane scroller(Node content) {
        ScrollPane sp = new ScrollPane(content);
        sp.setFitToWidth(true);
        sp.setFocusTraversable(false);
        sp.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        return sp;
    }

    // ------------------------------------------------------------------ parts

    Button pill(String text, Runnable act) {
        Button b = watchFocus(new Button(text));
        b.getStyleClass().add("pill");
        b.setOnAction(e -> act.run());
        return b;
    }

    Button primary(String text, Runnable act) { Button b = pill(text, act); b.getStyleClass().add("primary"); return b; }

    static Label text(String s, String style) {
        Label l = new Label(s == null ? "" : s);
        if (style != null) l.getStyleClass().add(style);
        l.setWrapText(true);
        return l;
    }

    /** A poster drawn from the title, for one that can't be had. */
    static Node blank(MediaItem m, double w) {
        int[] c = Blank.colors(m.title);
        Rectangle back = new Rectangle(w, w * 1.5);
        back.setArcWidth(20);
        back.setArcHeight(20);
        back.setFill(new javafx.scene.paint.LinearGradient(0, 0, 0, 1, true, javafx.scene.paint.CycleMethod.NO_CYCLE,
                new javafx.scene.paint.Stop(0, javafx.scene.paint.Color.rgb(c[0] >> 16 & 255, c[0] >> 8 & 255, c[0] & 255)), new javafx.scene.paint.Stop(1, javafx.scene.paint.Color.rgb(c[1] >> 16 & 255, c[1] >> 8 & 255, c[1] & 255))));
        javafx.scene.text.Text letter = new javafx.scene.text.Text(Blank.letter(m.title));
        letter.setFont(javafx.scene.text.Font.font("System", javafx.scene.text.FontWeight.BOLD, w * 1.15));
        letter.setFill(javafx.scene.paint.Color.rgb(255, 255, 255, 0.12));
        letter.setX(w - letter.getLayoutBounds().getWidth() * 0.82);
        letter.setY(w * 0.94);
        Label title = new Label(m.title), year = new Label(m.year);
        title.setWrapText(true);
        title.setMaxHeight(w * 0.95);
        title.setStyle("-fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: " + w / 8 + "px;");
        year.setStyle("-fx-text-fill: rgba(255,255,255,.7); -fx-font-size: " + w / 10.5 + "px;");
        VBox words = new VBox(w / 30, title);
        if (!m.year.isEmpty()) words.getChildren().add(year);
        words.setAlignment(Pos.BOTTOM_LEFT);
        words.setPadding(new Insets(w / 10));
        words.setPrefSize(w, w * 1.5);
        words.setMinSize(w, w * 1.5);
        words.setMaxSize(w, w * 1.5);
        javafx.scene.layout.Pane all = new javafx.scene.layout.Pane(back, letter, words);
        Rectangle clip = new Rectangle(w, w * 1.5);
        clip.setArcWidth(20);
        clip.setArcHeight(20);
        all.setClip(clip);
        all.setPrefSize(w, w * 1.5);
        return all;
    }

    Button card(MediaItem m, double w) {
        ImageView iv = new ImageView();
        iv.setFitWidth(w);
        iv.setFitHeight(w * 1.5);
        Rectangle clip = new Rectangle(w, w * 1.5);
        clip.setArcWidth(20);
        clip.setArcHeight(20);
        iv.setClip(clip);
        String url = m.poster((int) (w * 2));
        StackPane poster = new StackPane(iv);
        images.load(iv, url, w * 2, w * 3, () -> poster.getChildren().setAll(blank(m, w)));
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

    /**
     * Continue watching: what was stopped part-way, newest first, and for a finished episode the
     * one after it. Read from the record the TV app shares, so it is the same row on both.
     */
    private void continueRow(VBox column) {
        List<Progress.Entry> recent = Progress.of(ctx).recent();
        HBox line = new HBox(10);
        line.setPadding(new Insets(6, 28, 10, 28));
        for (Progress.Entry e : recent) {
            if (line.getChildren().size() >= 20) break;
            if (e.id == null || e.id.startsWith("local:")) continue; // a file on one computer isn't on the next
            final MediaItem m = e.item();
            boolean show = "series".equals(e.type) && !e.episodeId.isEmpty();
            int[] n = show ? CatalogRepository.numbered(e.episodeId) : null;
            final String episodeId;
            final int season, episode;
            String under;
            if (e.finished()) {
                if (n == null) continue; // a finished film is finished
                season = n[0];
                episode = n[1] + 1;
                episodeId = e.id + ":" + season + ":" + episode;
                under = "Next: S" + season + " · E" + episode;
            } else {
                season = n == null ? 0 : n[0];
                episode = n == null ? 0 : n[1];
                episodeId = show ? e.episodeId : null;
                long left = Math.max(1, (e.durationMs - e.positionMs) / 60_000);
                under = (show ? "S" + season + " · E" + episode + "  ·  " : "") + left + " min left";
            }
            Button b = card(m, posterWidth());
            VBox box = (VBox) b.getGraphic();
            Label note = text(under, "dim");
            note.setMaxWidth(posterWidth());
            javafx.scene.control.ProgressBar bar = new javafx.scene.control.ProgressBar(e.finished() ? 0 : e.fraction());
            bar.setMaxWidth(posterWidth());
            bar.setPrefHeight(5);
            box.getChildren().addAll(note, bar);
            b.setOnAction(x -> sources(m, episodeId, season, episode));
            b.setOnContextMenuRequested(x -> {
                javafx.scene.control.MenuItem open = new javafx.scene.control.MenuItem(ctx.getString(R.string.continue_details)), off = new javafx.scene.control.MenuItem(ctx.getString(R.string.continue_remove));
                open.setOnAction(y -> push(details(m)));
                off.setOnAction(y -> { Progress.of(ctx).remove(m.id); line.getChildren().remove(b); });
                new javafx.scene.control.ContextMenu(open, off).show(b, x.getScreenX(), x.getScreenY());
            });
            line.getChildren().add(b);
        }
        if (line.getChildren().isEmpty()) return;
        Region across = across(line);
        across.setMinHeight(posterWidth() * 1.5 + 110);
        Label name = text("Continue watching", "h2");
        name.setPadding(new Insets(14, 28, 0, 28));
        column.getChildren().add(new VBox(name, across));
    }

    private static final double[] POSTER_SIZES = {120, 150, 190};
    double posterWidth() { return POSTER_SIZES[Math.max(0, Math.min(2, ctx.getSharedPreferences("desktop", 0).getInt("posterSize", 1)))]; }

    /** A named row of posters that fills in when its titles arrive, and leaves when there are none. */
    private void row(VBox column, String title, Callable<List<MediaItem>> load) {
        HBox line = new HBox(10);
        line.setPadding(new Insets(6, 28, 10, 28));
        Region across = across(line);
        across.setMinHeight(posterWidth() * 1.5 + 75);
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
                for (int i = 0; i < Math.min(30, items.size()); i++) line.getChildren().add(card(items.get(i), posterWidth()));
            });
        });
    }

    FlowPane grid() {
        FlowPane g = new FlowPane(10, 14);
        g.setPadding(new Insets(10, 28, 28, 28));
        return g;
    }

    /** When this closes, the keys go back to where they were before it opened. */
    private void returnFrom(Node shade) {
        final Node was = stage.getScene().getFocusOwner();
        shade.parentProperty().addListener((o, from, to) -> { if (to == null) Platform.runLater(() -> {
            Node now = stage.getScene().getFocusOwner();
            if (was != null && was.getScene() != null && root.getChildren().size() == 1 && (now == null || now.getScene() == null || now instanceof ScrollPane)) was.requestFocus();
        }); });
    }

    /** A panel over the page with these in it, and a way to close it. */
    StackPane sheet(Node... inside) {
        VBox panel = new VBox(14, inside);
        panel.getStyleClass().add("panel");
        panel.setMaxWidth(480);
        panel.setMaxHeight(Region.USE_PREF_SIZE);
        StackPane shade = new StackPane(panel);
        shade.getStyleClass().add("shade");
        panel.getChildren().add(pill("Close", () -> root.getChildren().remove(shade)));
        returnFrom(shade);
        root.getChildren().add(shade);
        return shade;
    }

    /** A line of things wider than the page. The wheel moves the page, not the line; Shift and the wheel (or a trackpad sideways) moves the line. */
    Region across(HBox line) {
        ScrollPane across = new ScrollPane(line);
        across.setFocusTraversable(false);
        across.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        across.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        across.setFitToHeight(true);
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
        // A mouse without a sideways wheel needs something to press, at whichever end there is more.
        Button back = pill("\u2039", null), next = pill("\u203A", null);
        StackPane strip = new StackPane(across, back, next);
        StackPane.setAlignment(back, Pos.CENTER_LEFT);
        StackPane.setAlignment(next, Pos.CENTER_RIGHT);
        StackPane.setMargin(back, new Insets(0, 0, 0, 8));
        StackPane.setMargin(next, new Insets(0, 8, 0, 0));
        for (Button b : new Button[]{back, next}) {
            b.getStyleClass().add("arrow");
            b.setFocusTraversable(false);
            b.setOnAction(e -> {
                double over = line.getWidth() - across.getViewportBounds().getWidth();
                if (over <= 0) return;
                double to = across.getHvalue() + (b == back ? -1 : 1) * across.getViewportBounds().getWidth() * 0.85 / over;
                new javafx.animation.Timeline(new javafx.animation.KeyFrame(javafx.util.Duration.millis(260),
                        new javafx.animation.KeyValue(across.hvalueProperty(), Math.max(0, Math.min(1, to)), javafx.animation.Interpolator.EASE_BOTH))).play();
            });
        }
        Runnable ends = () -> {
            boolean more = line.getWidth() > across.getViewportBounds().getWidth() + 6;
            back.setVisible(more && across.getHvalue() > 0.005);
            next.setVisible(more && across.getHvalue() < 0.995);
        };
        across.hvalueProperty().addListener((o, was, is) -> ends.run());
        across.viewportBoundsProperty().addListener((o, was, is) -> ends.run());
        line.widthProperty().addListener((o, was, is) -> ends.run());
        ends.run();
        return strip;
    }

    /** A note over the page with one or two answers. */
    void notice(String title, String body, Object... buttons) {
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
        returnFrom(shade);
        root.getChildren().add(shade);
        close.requestFocus();
    }

    // ------------------------------------------------------------------ pages

    /** What is on For you, in its starting order. The keys are the ones the TV app uses. */
    private static final String[] ROWS = {"apps", "continue", "popularMovies", "popularShows", "savedPeople", "more"};

    /** Where the More part sits on For you: right under the row that is picked. */
    private void placeMore() {
        String[] names = {"Under Your apps", "Under Continue watching", "Under Popular movies", "Under Popular shows", "Under Saved actors and studios"};
        VBox choices = new VBox(8);
        VBox panel = new VBox(14, text("Move More", "h2"), text("Pick where it goes on For you.", "dim"), choices);
        panel.getStyleClass().add("panel");
        panel.setMaxWidth(420);
        panel.setMaxHeight(Region.USE_PREF_SIZE);
        StackPane shade = new StackPane(panel);
        shade.getStyleClass().add("shade");
        for (int i = -1; i < names.length; i++) {
            final int at = i;
            choices.getChildren().add(pill(i < 0 ? "At the top" : names[i], () -> {
                List<String> order = prefs.rowOrder(ROWS);
                order.remove("more");
                order.add(at < 0 ? 0 : order.indexOf(ROWS[at]) + 1, "more");
                prefs.setRowOrder(order);
                root.getChildren().remove(shade);
                show(home());
            }));
        }
        choices.getChildren().add(pill("Cancel", () -> root.getChildren().remove(shade)));
        root.getChildren().add(shade);
        choices.getChildren().get(0).requestFocus();
    }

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
        for (String key : prefs.rowOrder(ROWS)) switch (key) {
            case "apps": launcher.row(column); break;
            case "continue": continueRow(column); break;
            case "popularMovies": row(column, "Popular movies", () -> CatalogRepository.browse("movie", "top", null, 0)); break;
            case "popularShows": row(column, "Popular shows", () -> CatalogRepository.browse("series", "top", null, 0)); break;
            case "savedPeople":
                savedFaces(column);
                if (trakt.signedIn()) row(column, "Trakt watchlist", trakt::watchlist);
                break;
            default: more(column); break;
        }
        Region end = new Region();
        end.setMinHeight(30);
        column.getChildren().add(end);
        return scroller(column);
    }

    /** The actors and studios the viewer follows, one press from there pages. */
    private void savedFaces(VBox column) {
        List<Library.Person> who = library.people(false);
        List<Library.Company> made = library.companies(false);
        if (who.isEmpty() && made.isEmpty()) return;
        List<Button> cards = new ArrayList<>();
        for (Library.Person p : who) if (cards.size() < 24) cards.add(people.card(p));
        for (Library.Company c : made) if (cards.size() < 36) cards.add(people.card(c));
        VBox box = (VBox) people.strip("Saved actors and studios", cards.toArray(new Button[0]));
        box.setPadding(new Insets(14, 28, 0, 28));
        column.getChildren().add(box);
    }

    /** The long tail of For you, under one heading that folds away: history, the add-ons' own rows, the best rated. */
    private void more(VBox column) {
        VBox rows = new VBox();
        Button head = pill("", null);
        head.getStyleClass().add("fold");
        Runnable set = () -> {
            boolean open = prefs.moreRowsOpen();
            head.setText((open ? "\u25BE" : "\u25B8") + "  More");
            rows.getChildren().clear();
            if (open) moreRows(rows);
        };
        head.setOnAction(e -> { prefs.setMoreRowsOpen(!prefs.moreRowsOpen()); set.run(); });
        HBox line = new HBox(10, head, pill("Move", this::placeMore));
        VBox.setMargin(line, new Insets(18, 28, 0, 28));
        column.getChildren().addAll(line, rows);
        set.run();
    }

    private void moreRows(VBox column) {
        if (trakt.signedIn() || !seen(new ArrayList<>()).isEmpty()) row(column, "History", () -> {
            List<Library.Watch> theirs = new ArrayList<>();
            try { if (trakt.signedIn()) theirs = trakt.history(); } catch (Exception away) { /* what was watched here is still listed */ }
            return seen(theirs);
        });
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
    }

    /** What has been watched, newest first, each title once. */
    private List<MediaItem> seen(List<Library.Watch> elsewhere) {
        List<MediaItem> out = new ArrayList<>();
        java.util.Set<String> had = new java.util.HashSet<>();
        for (Library.Watch w : library.history(elsewhere, 0)) if (w.item.source != MediaItem.Source.PLEX && had.add(w.item.id)) out.add(w.item);
        return out;
    }

    private void fillHero(StackPane hero, MediaItem m) {
        ImageView art = new ImageView();
        images.load(art, m.backdrop(1280), 1280, 720);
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
                    for (MediaItem m : items) grid.getChildren().add(card(m, posterWidth()));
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
            final List<Vod.Entry> mine = Vod.of(ctx).search(false, typed, 15);
            mine.addAll(Vod.of(ctx).search(true, typed, 15));
            final List<Iptv.Channel> channels = Iptv.of(ctx).any() ? Iptv.of(ctx).search(typed, 12) : new ArrayList<>();
            final List<Iptv.Airing> airings = Iptv.of(ctx).any() ? Iptv.of(ctx).programmes(typed, 12, System.currentTimeMillis()) : new ArrayList<>();
            Platform.runLater(() -> {
                if (!airings.isEmpty()) {
                    FlowPane line = new FlowPane(10, 10);
                    for (Iptv.Airing a : airings) {
                        boolean on = a.show.on(System.currentTimeMillis());
                        String when = on ? ctx.getString(R.string.search_on_now) : airs(a.show.start);
                        line.getChildren().add(found(a.show.title, when + "  ·  " + a.channel.name, a.channel));
                    }
                    under(column, ctx.getString(R.string.search_airings), line);
                }
                if (!channels.isEmpty()) {
                    FlowPane line = new FlowPane(10, 10);
                    for (Iptv.Channel c : channels) line.getChildren().add(found(c.name, c.group, c));
                    under(column, ctx.getString(R.string.search_channels), line);
                }
                if (!mine.isEmpty()) {
                    Label also = text(ctx.getString(R.string.vod_search_row), "h2");
                    also.setPadding(new Insets(6, 28, 0, 28));
                    FlowPane line = grid();
                    for (Vod.Entry e : mine) line.getChildren().add(DesktopVod.card(this, e));
                    line.setPadding(new Insets(10, 28, 8, 28));
                    column.getChildren().addAll(2, List.of(also, line));
                }
                none.setText(!items.isEmpty() || !mine.isEmpty() || !channels.isEmpty() || !airings.isEmpty() ? "" : items.isEmpty() ? "Nothing found. Check the spelling, or try fewer words." : "");
                for (MediaItem m : items) grid.getChildren().add(card(m, posterWidth()));
                focusFirst(grid);
            });
        });
        return scroller(column);
    }

    /** A row of results under the heading, above the films. */
    private static void under(VBox column, String name, FlowPane line) {
        Label also = text(name, "h2");
        also.setPadding(new Insets(6, 28, 0, 28));
        line.setPadding(new Insets(10, 28, 8, 28));
        column.getChildren().addAll(2, List.of(also, line));
    }

    /** Sport from the viewer's own TV guide, their teams first. */
    Node sports() {
        VBox column = new VBox();
        Label name = text(ctx.getString(R.string.sports), "h1");
        name.setPadding(new Insets(20, 28, 6, 28));
        TextField teams = new TextField(String.join(", ", prefs.teams()));
        teams.setPromptText(ctx.getString(R.string.sports_follow_hint));
        teams.getStyleClass().add("field");
        teams.setPrefWidth(420);
        VBox lists = new VBox();
        Runnable fill = () -> io.execute(() -> {
            long now = System.currentTimeMillis();
            List<Iptv.Airing> all = Iptv.of(ctx).sport(240, now);
            List<String> mine = prefs.teams();
            java.util.Map<Integer, List<Iptv.Airing>> parts = new java.util.LinkedHashMap<>();
            for (int k : new int[]{R.string.sports_teams, R.string.sports_now, R.string.sports_today, R.string.sports_days}) parts.put(k, new ArrayList<>());
            java.time.LocalDate today = java.time.LocalDate.now();
            for (Iptv.Airing a : all) {
                boolean day = java.time.Instant.ofEpochMilli(a.show.start).atZone(java.time.ZoneId.systemDefault()).toLocalDate().equals(today);
                parts.get(!mine.isEmpty() && LiveGuide.plays(a.show, mine) ? R.string.sports_teams : a.show.on(now) ? R.string.sports_now : day ? R.string.sports_today : R.string.sports_days).add(a);
            }
            Platform.runLater(() -> {
                lists.getChildren().clear();
                for (java.util.Map.Entry<Integer, List<Iptv.Airing>> p : parts.entrySet()) {
                    if (p.getValue().isEmpty()) continue;
                    FlowPane line = new FlowPane(10, 10);
                    line.setPadding(new Insets(10, 28, 8, 28));
                    for (Iptv.Airing a : p.getValue().subList(0, Math.min(60, p.getValue().size()))) line.getChildren().add(found(a.show.title, (a.show.on(now) ? ctx.getString(R.string.search_on_now) : airs(a.show.start)) + "  \u00b7  " + a.channel.name, a.channel));
                    Label head = text(ctx.getString(p.getKey()), "h2");
                    head.setPadding(new Insets(12, 28, 0, 28));
                    lists.getChildren().addAll(head, line);
                }
                if (all.isEmpty()) { Label none = text(ctx.getString(R.string.sports_none), "dim"); none.setPadding(new Insets(16, 28, 0, 28)); lists.getChildren().add(none); }
            });
        });
        Runnable keep = () -> { prefs.setTeams(teams.getText()); fill.run(); };
        teams.setOnAction(e -> keep.run());
        HBox follow = new HBox(10, text(ctx.getString(R.string.sports_follow), null), teams, pill("Save", keep));
        follow.setAlignment(Pos.CENTER_LEFT);
        follow.setPadding(new Insets(4, 28, 4, 28));
        column.getChildren().addAll(name, follow, lists);
        fill.run();
        return scroller(column);
    }

    /** A channel, or something on one, found by search: pressing it goes to the channel. */
    private Button found(String name, String about, Iptv.Channel c) {
        Label a = text(name, null), b = text(about, "dim");
        for (Label l : new Label[]{a, b}) { l.setWrapText(false); l.setMaxWidth(240); }
        Button line = watchFocus(new Button());
        line.setGraphic(new VBox(2, a, b));
        line.setPrefWidth(270);
        line.getStyleClass().add("rowline");
        line.setOnAction(e -> live.play(c));
        return line;
    }

    private Node myList() {
        VBox column = new VBox();
        FlowPane chips = new FlowPane(8, 8), grid = grid();
        chips.setPadding(new Insets(18, 28, 6, 28));
        Label none = text("", "dim");
        none.setPadding(new Insets(8, 28, 0, 28));
        List<Button> all = new ArrayList<>();
        java.util.function.BiConsumer<String, Runnable> part = (name, fill) -> {
            Button chip = watchFocus(new Button(name));
            chip.getStyleClass().add("chip");
            chip.setOnAction(e -> {
                for (Button c : all) c.getStyleClass().remove("on");
                chip.getStyleClass().add("on");
                grid.getChildren().clear();
                none.setText("");
                fill.run();
            });
            all.add(chip);
            chips.getChildren().add(chip);
        };
        part.accept("Saved", () -> {
            for (MediaItem m : library.titles(0, 0)) grid.getChildren().add(card(m, posterWidth()));
            if (grid.getChildren().isEmpty()) none.setText("Nothing saved yet. Open a title and choose \"Add to my list\".");
        });
        part.accept("People  ·  " + library.peopleCount(), () -> {
            for (Library.Person p : library.people(false)) grid.getChildren().add(people.card(p));
            if (grid.getChildren().isEmpty()) none.setText("No one saved yet. Open a title, pick someone from its cast, and choose Save.");
        });
        part.accept("Studios and networks  ·  " + library.companyCount(), () -> {
            for (Library.Company c : library.companies(false)) grid.getChildren().add(people.card(c));
            if (grid.getChildren().isEmpty()) none.setText("None saved yet. Open a title, pick who made it, and choose Save.");
        });
        part.accept("History", () -> {
            for (MediaItem m : seen(new ArrayList<>())) grid.getChildren().add(card(m, posterWidth()));
            if (grid.getChildren().isEmpty()) none.setText("Nothing watched yet.");
        });
        column.getChildren().addAll(chips, none, grid);
        all.get(0).fire();
        return scroller(column);
    }

    Node details(MediaItem m) {
        Vod.of(ctx).know(m);
        StackPane top = new StackPane();
        VBox words = new VBox(12);
        words.setPadding(new Insets(200, 28, 30, 28));
        words.setMaxWidth(980);
        ImageView art = new ImageView();
        art.setPreserveRatio(true);
        art.fitWidthProperty().bind(top.widthProperty());
        art.setOpacity(0.45);
        String back = m.backdrop(1280);
        images.load(art, back, 1280, 720);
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
        save.setOnAction(e -> { if (saved(m)) library.remove(m); else library.add(m); label.run(); });
        label.run();
        actions.getChildren().add(save);
        VBox credits = new VBox(18);
        words.getChildren().addAll(text(m.title, "h1"), meta, actions, summary, cast, episodes, credits);
        people.credits(m, credits);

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
        Button whole = pill("", null);
        final int[] at = {0};
        final java.util.function.IntFunction<List<CatalogRepository.Episode>> aired = s -> {
            List<CatalogRepository.Episode> out = new ArrayList<>();
            for (CatalogRepository.Episode ep : d.season(s)) if (!ep.unaired(System.currentTimeMillis())) out.add(ep);
            return out;
        };
        final java.util.function.Function<CatalogRepository.Episode, String> label = ep -> Library.episodeLabel(ep.season, ep.number);
        final Runnable[] draw = {null};
        final java.util.function.BiConsumer<List<CatalogRepository.Episode>, Boolean> tick = (some, on) -> {
            List<String> names = new ArrayList<>();
            for (CatalogRepository.Episode ep : some) { names.add(label.apply(ep)); if (on) Progress.of(ctx).finish(m.id, ep.id); }
            library.tick(m, names, on);
            List<int[]> numbers = new ArrayList<>();
            for (CatalogRepository.Episode ep : some) { int[] n = CatalogRepository.numbered(ep.id); if (n != null) numbers.add(n); }
            TraktSend.episodes(ctx, m.id, numbers, on);
            draw[0].run();
        };
        draw[0] = () -> {
            java.util.Set<String> seen = library.seenEpisodes(m, new ArrayList<>());
            String name = at[0] == 0 ? "Specials" : "Season " + at[0];
            boolean all = !aired.apply(at[0]).isEmpty();
            for (CatalogRepository.Episode ep : aired.apply(at[0])) all &= seen.contains(label.apply(ep));
            final boolean had = all;
            whole.setText(ctx.getString(all ? R.string.season_unmark : R.string.season_mark, name));
            whole.setOnAction(e -> tick.accept(aired.apply(at[0]), !had));
            Node on = whole.getScene() == null ? null : whole.getScene().getFocusOwner();
            int held = -1;
            for (int i = 0; i < list.getChildren().size(); i++) if (((HBox) list.getChildren().get(i)).getChildren().contains(on)) held = i;
            boolean onTick = on != null && on.getStyleClass().contains("small");
            list.getChildren().clear();
            for (CatalogRepository.Episode ep : d.season(at[0])) {
                boolean watched = seen.contains(label.apply(ep));
                Label called = text(ep.number + ". " + (ep.title == null || ep.title.isEmpty() ? "Episode " + ep.number : ep.title), null);
                called.setWrapText(false); // or the line is as tall as if it had wrapped
                VBox two = new VBox(2, called);
                if (ep.overview != null && !ep.overview.isEmpty()) { Label o = text(ep.overview, "dim"); o.setWrapText(false); two.getChildren().add(o); }
                Button line = watchFocus(new Button());
                line.setGraphic(two);
                line.setMaxWidth(Double.MAX_VALUE);
                line.setMinWidth(0);
                line.getStyleClass().add("rowline");
                line.setOnAction(x -> sources(m, ep.id, ep.season, ep.number));
                HBox.setHgrow(line, javafx.scene.layout.Priority.ALWAYS);
                Button mark = watchFocus(new Button(watched ? "\u2713  Watched" : "Mark watched"));
                mark.getStyleClass().add("small");
                mark.setMinWidth(130);
                mark.setOnAction(x -> tick.accept(List.of(ep), !watched));
                HBox both = new HBox(8, line, mark);
                both.setAlignment(Pos.CENTER_LEFT);
                list.getChildren().add(both);
            }
            if (held >= 0 && held < list.getChildren().size()) ((HBox) list.getChildren().get(held)).getChildren().get(onTick ? 1 : 0).requestFocus();
        };
        for (int s : d.seasons()) {
            Button chip = watchFocus(new Button(s == 0 ? "Specials" : "Season " + s));
            chip.getStyleClass().add("chip");
            chip.setOnAction(e -> {
                for (Button c : chips) c.getStyleClass().remove("on");
                chip.getStyleClass().add("on");
                at[0] = s;
                draw[0].run();
            });
            chips.add(chip);
            seasons.getChildren().add(chip);
        }
        HBox head = new HBox(14, text("Episodes", "h2"), whole);
        head.setAlignment(Pos.CENTER_LEFT);
        into.getChildren().setAll(head, seasons, list);
        if (!chips.isEmpty()) chips.get(0).fire();
    }

    private boolean saved(MediaItem m) { for (MediaItem x : library.titles(0, 0)) if (x.id.equals(m.id)) return true; return false; }

    /** The ways to watch a title, from the add-ons the viewer installed, listed as they answer. */
    private void sources(MediaItem m, String episodeId, int season, int episode) {
        if (addons.streamers().isEmpty()) {
            notice("No sources yet", "Phone TV comes with no sources of its own. Add a Stremio add-on that offers streams, and titles will play from it.",
                    "Open Add-ons", (Runnable) () -> go("Add-ons"));
            return;
        }
        Button where = pill(castTo == null ? "Playing on: this computer" : "Playing on: " + castTo.name, null);
        where.setOnAction(e -> pickTv(where));
        Vod.of(ctx).know(m);
        final String type = episodeId == null && !m.isShow() ? "movie" : "series", id = episodeId == null ? m.id : episodeId;
        DesktopSources page = new DesktopSources(this, m, episodeId == null ? null : "Season " + season + ", episode " + episode, type, id, where, s -> play(m, episodeId, season, episode, s));
        push(page);
        addons.streams(type, id, (soFar, done, waiting) -> {
            final List<Addons.Stream> now = new ArrayList<>(soFar);
            // A title opened from the provider's own list has the provider's copy on top.
            if (Vod.of(ctx).chose(m.id)) now.sort((x, y) -> Boolean.compare(!Addons.IPTV.equals(x.addon), !Addons.IPTV.equals(y.addon)));
            final java.util.Set<String> still = new java.util.HashSet<>(waiting);
            Platform.runLater(() -> { if (pages.contains(page)) page.answered(now, done, still); });
        });
    }

    /** Videos on this computer: a folder picked once, its videos and those in its subfolders listed to play. */
    private void localVideos() {
        final android.content.SharedPreferences own = ctx.getSharedPreferences("desktop", 0);
        String kept = own.getString("localFolder", "");
        File folder = kept.isEmpty() ? null : new File(kept);
        if (folder == null || !folder.isDirectory()) {
            javafx.stage.DirectoryChooser pick = new javafx.stage.DirectoryChooser();
            pick.setTitle("Where are your videos?");
            File movies = new File(System.getProperty("user.home"), System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac") ? "Movies" : "Videos");
            if (movies.isDirectory()) pick.setInitialDirectory(movies);
            folder = pick.showDialog(stage);
            if (folder == null) return;
            own.edit().putString("localFolder", folder.getPath()).apply();
        }
        final File root = folder;
        VBox column = new VBox(8);
        column.setPadding(new Insets(22, 28, 30, 28));
        Label status = text("Reading " + root.getPath() + "…", "dim");
        VBox list = new VBox(8);
        column.getChildren().addAll(text("Videos on this computer", "h2"), status,
                new HBox(10, pill("Choose another folder", () -> { own.edit().putString("localFolder", "").apply(); back(); localVideos(); }), pill("Back", this::back)), list);
        push(scroller(column));
        io.execute(() -> {
            final List<File> found = new ArrayList<>();
            gather(root, 0, found);
            found.sort((x, y) -> x.getName().compareToIgnoreCase(y.getName()));
            Platform.runLater(() -> {
                status.setText(found.isEmpty() ? "No videos in " + root.getPath() : found.size() + (found.size() == 1 ? " video in " : " videos in ") + root.getPath());
                for (File f : found) {
                    String title = HomeTitles.of(f.getName());
                    Label detail = text(Addons.sizeLabel(f.length()) + (f.getParentFile().equals(root) ? "" : "  ·  " + f.getParentFile().getName()), "dim");
                    Button line = watchFocus(new Button());
                    line.setGraphic(new VBox(2, text(title, null), detail));
                    line.setMaxWidth(Double.MAX_VALUE);
                    line.getStyleClass().add("rowline");
                    line.setOnAction(e -> {
                        MediaItem m = MediaItem.catalog("local:" + Integer.toHexString(f.getPath().hashCode()), "movie", title, "");
                        openPlayer(m, null, 0, 0, f.toURI().toString().replaceFirst("^file:/(?!/)", "file:///"), new Addons.Stream());
                    });
                    list.getChildren().add(line);
                }
                if (!found.isEmpty()) list.getChildren().get(0).requestFocus();
            });
        });
    }

    private static void gather(File dir, int depth, List<File> out) {
        File[] all = dir.listFiles();
        if (all == null) return;
        for (File f : all) {
            if (out.size() >= 2000 || f.getName().startsWith(".")) continue;
            if (f.isDirectory()) { if (depth < 3) gather(f, depth + 1, out); continue; }
            String n = f.getName().toLowerCase(Locale.ROOT);
            for (String ext : new String[]{".mkv", ".mp4", ".m4v", ".avi", ".mov", ".webm", ".ts", ".m2ts", ".wmv", ".mpg", ".mpeg", ".flv"}) if (n.endsWith(ext)) { out.add(f); break; }
        }
    }

    /** A file's name as a title: no extension, dots and underscores as spaces. */
    static final class HomeTitles {
        static String of(String file) {
            String t = file;
            int dot = t.lastIndexOf('.');
            if (dot > 0 && t.length() - dot <= 6) t = t.substring(0, dot);
            return t.replace('_', ' ').replaceAll("\\.(?=\\S)", " ").replaceAll("\\s+", " ").trim();
        }
    }

    /** The Chromecast sources are sent to, or null to play them here. */
    private Cast.Device castTo;
    private Cast.Session casting;

    private void pickTv(Button where) {
        where.setText("Looking for Chromecasts…");
        io.execute(() -> {
            final List<Cast.Device> found = Cast.find(4000);
            Platform.runLater(() -> {
                where.setText(castTo == null ? "Playing on: this computer" : "Playing on: " + castTo.name);
                List<Object> buttons = new ArrayList<>();
                buttons.add("This computer");
                buttons.add((Runnable) () -> { castTo = null; where.setText("Playing on: this computer"); });
                for (Cast.Device d : found) { buttons.add(d.name); buttons.add((Runnable) () -> { castTo = d; where.setText("Playing on: " + d.name); }); }
                notice("Where should it play?", found.isEmpty() ? "No Chromecast found. The TV has to be on and on the same network as this computer."
                        : "Pick a TV and the next source you choose plays there. Sources from a download service or a direct link can be sent.", buttons.toArray());
            });
        });
    }

    private void sendToTv(MediaItem m, String url) {
        final Cast.Device dev = castTo;
        VBox column = new VBox(12);
        column.setPadding(new Insets(22, 28, 30, 28));
        Label status = text("Sending to " + dev.name + "…", "dim");
        Button pause = pill("Pause", null);
        pause.setDisable(true);
        column.getChildren().addAll(text(m.title, "h2"), status, new HBox(10, pause,
                pill("Stop on the TV", () -> { Cast.Session s = casting; casting = null; if (s != null) io.execute(s::stop); back(); }), pill("Back", this::back)));
        push(scroller(column));
        Thread t = new Thread(() -> {
            Cast.Session s = null;
            String problem = null;
            try {
                String address = Cast.forTv(url);
                if (address == null) problem = "This source plays from inside Phone TV, so a TV can't fetch it.";
                else {
                    Cast.Session old = casting;
                    if (old != null) old.close();
                    s = new Cast.Session(dev);
                    s.play(address, Cast.mime(address), m.title, m.poster(342), 0);
                }
            } catch (Exception e) {
                problem = e.getMessage() == null ? CatalogRepository.describe(e) : e.getMessage();
                if (s != null) s.close();
                s = null;
            }
            final Cast.Session live = s;
            final String p = problem;
            Platform.runLater(() -> {
                if (p != null) { status.setText("Couldn't send it: " + p); return; }
                casting = live;
                status.setText("Playing on " + dev.name + ". You can go back and it keeps playing.");
                pause.setDisable(false);
                pause.setOnAction(e -> io.execute(() -> { try { if ("PAUSED".equals(live.state)) live.resume(); else live.pause(); } catch (Exception ignored) { } }));
            });
            while (live != null && live.tick()) {
                final String state = live.state;
                Platform.runLater(() -> pause.setText("PAUSED".equals(state) ? "Resume" : "Pause"));
                if ("IDLE".equals(state) && "FINISHED".equals(live.idleReason)) { live.stop(); break; }
            }
            if (live != null) Platform.runLater(() -> { if (casting == live) casting = null; status.setText("Finished on " + dev.name + "."); pause.setDisable(true); });
        }, "phonetv-cast");
        t.setDaemon(true);
        t.start();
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
                if (castTo != null) { sendToTv(m, address); return; }
                openPlayer(m, episodeId, season, episode, address, s);
            });
        });
    }

    // ------------------------------------------------------------------ the player

    private Label clock, length, opening;
    private Slider line;
    private VBox controls;
    private long hideAt, lastLength;
    private boolean wasPlaying, hasPlayed;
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
        wasPlaying = hasPlayed = false;
        wake();
        hider = new javafx.animation.Timeline(new javafx.animation.KeyFrame(javafx.util.Duration.millis(250), e -> {
            // Paused, they stay three seconds and then leave the picture clear. While it is still opening they stay.
            boolean plays = player.isPlaying();
            if (wasPlaying && !plays) hideAt = System.currentTimeMillis() + 2600; // the engine takes a moment to say it has stopped
            wasPlaying = plays;
            hasPlayed |= plays;
            if (hasPlayed) pause.setText(plays ? "Pause" : "Play");
            boolean show = System.currentTimeMillis() < hideAt || !hasPlayed || dragging;
            controls.setVisible(show);
            page.setCursor(show ? Cursor.DEFAULT : Cursor.NONE);
        }));
        hider.setCycleCount(javafx.animation.Animation.INDEFINITE);
        hider.play();
        // Where it stopped: the same record the TV app keeps, so a film started on the TV carries on here
        // once the setup has come across, and this computer's own note for anything older.
        final Progress progress = Progress.of(ctx);
        long fromTv = progress.resumeAt(m.id, episodeId);
        long resume = fromTv > 0 ? fromTv : places.getLong(key, 0);
        final boolean[] told = {false};
        player.open(picture, url, s.headers, resume, new DesktopPlayer.Events() {
            @Override public void playing() { opening.setVisible(false); pause.setText("Pause"); }
            @Override public void time(long ms, long len) {
                lastLength = len;
                clock.setText(DesktopApp.time(ms));
                length.setText(len > 0 ? DesktopApp.time(len) : "");
                if (!dragging && len > 0) line.setValue(ms / (double) len);
                if (ms > 60_000 && ms % 10_000 < 1_000) {
                    places.edit().putLong(key, len > 0 && ms > len * 0.95 ? 0 : ms).apply();
                    Progress.Entry at = new Progress.Entry();
                    at.id = m.id;
                    at.type = m.isShow() || episodeId != null ? "series" : "movie";
                    at.episodeId = episodeId == null ? "" : episodeId;
                    at.title = m.title;
                    at.episodeLabel = episodeId == null ? "" : "S" + season + " · E" + episode;
                    at.posterRef = m.posterRef == null ? "" : m.posterRef;
                    at.backdropRef = m.backdropRef == null ? "" : m.backdropRef;
                    at.positionMs = ms;
                    at.durationMs = len;
                    progress.update(at);
                    if (at.finished() && !told[0]) { told[0] = true; TraktSend.watched(ctx, m.id, at.type, at.episodeId); }
                }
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
        if (live.on()) { live.keys(e); return; }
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

    void tracks(Button from, List<TrackDescription> list, int current, java.util.function.IntConsumer choose) {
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

    /** The live player draws its own page; it opens and closes where the film player does. */
    void openPlayer(Node page) { playerPage = page; root.getChildren().add(page); }

    void closePlayer() {
        boolean channel = live.on();
        live.stopped();
        if (hider != null) hider.stop();
        player.close();
        if (playerPage != null) root.getChildren().remove(playerPage);
        playerPage = null;
        stopAsking();
        if (stage.isFullScreen()) stage.setFullScreen(false);
        Node page = pages.peek();
        if (channel) live.focus();
        else if (page != null) Platform.runLater(() -> focusFirst(page));
    }

    /** The color of what is picked, and the background: the same choices as on the TV. */
    private static final String[] PICKS = {"#3d8bff", "#ffb547", "#ff6b70", "#3e8bff", "#8e6bff", "#2fbf71", "#f2619c"};
    private void paint() {
        String s = "-pick: " + PICKS[Math.max(0, Math.min(PICKS.length - 1, prefs.accent()))] + "; -back: " + (prefs.pureBlack() ? "#000000" : "#0b0d12") + ";";
        stage.getScene().getRoot().setStyle(s);
    }

    /** How anything that turns up by itself arrives: from the right edge, settling where it belongs. The same as on the TV. */
    private void fromRight(Node n) {
        double far = Math.max(700, stage.getWidth() * 0.6);
        n.setTranslateX(far);
        javafx.animation.TranslateTransition t = new javafx.animation.TranslateTransition(javafx.util.Duration.millis(350), n);
        t.setToX(0);
        t.setInterpolator(javafx.animation.Interpolator.SPLINE(0.05, 0.7, 0.1, 1));
        t.play();
    }

    /** And how it goes: back out the same side. It can't be pressed on its way. */
    private void leave(Node n, StackPane from) {
        if (from != null) from.getChildren().remove(n);
        else if (n.getParent() instanceof StackPane) ((StackPane) n.getParent()).getChildren().remove(n);
        leaving.getChildren().add(n);
        javafx.animation.TranslateTransition t = new javafx.animation.TranslateTransition(javafx.util.Duration.millis(180), n);
        t.setToX(Math.max(700, stage.getWidth() * 0.6));
        t.setInterpolator(javafx.animation.Interpolator.EASE_IN);
        t.setOnFinished(e -> leaving.getChildren().remove(n));
        t.play();
    }

    /** Waiting for a yes or a no; null when nothing is being asked. */
    private java.util.function.Consumer<Boolean> answer;
    private javafx.animation.Timeline asking;

    /** "9:30 PM" today, "Fri 9:30 PM" on another day. */
    private static String airs(long at) {
        String time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new java.util.Date(at));
        java.time.LocalDate day = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate();
        return day.equals(java.time.LocalDate.now()) ? time : new java.text.SimpleDateFormat("EEE ").format(new java.util.Date(at)) + time;
    }

    /** "Add this to your history?", at the top of the picture. Enter is yes, Esc is no, and so is leaving it alone. */
    void ask(String what, Runnable yes) {
        stopAsking();
        final int[] left = {LiveWatch.ASK_SECONDS};
        Label name = text(what, "h2");
        name.setMaxWidth(340);
        final Button no = pill(ctx.getString(R.string.keep_ignore, left[0]), null);
        answer = keep -> { stopAsking(); if (keep) yes.run(); };
        no.setOnAction(e -> { if (answer != null) answer.accept(false); });
        no.setMinWidth(110);
        Button add = primary(ctx.getString(R.string.keep_add), () -> { if (answer != null) answer.accept(true); });
        VBox box = new VBox(8, text(ctx.getString(R.string.keep_question), "dim"), name, new HBox(10, add, no));
        box.setPadding(new Insets(14, 18, 14, 18));
        box.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        box.setStyle("-fx-background-color: rgba(22,25,34,.95); -fx-background-radius: 14; -fx-border-color: rgba(255,255,255,.2); -fx-border-radius: 14;");
        StackPane.setAlignment(box, Pos.TOP_RIGHT);
        StackPane.setMargin(box, new Insets(64, 28, 0, 0));
        asks.getChildren().setAll(box);
        fromRight(box);
        asking = new javafx.animation.Timeline(new javafx.animation.KeyFrame(javafx.util.Duration.seconds(1), e -> {
            if (--left[0] <= 0) stopAsking(); else no.setText(ctx.getString(R.string.keep_ignore, left[0]));
        }));
        asking.setCycleCount(LiveWatch.ASK_SECONDS);
        asking.play();
    }

    void stopAsking() {
        if (asking != null) asking.stop();
        asking = null;
        answer = null;
        for (Node n : new ArrayList<>(asks.getChildren())) leave(n, asks);
    }

    /** A line at the foot of the window that goes away by itself. */
    void say(String words) {
        Label l = text(words, "say");
        l.setMaxWidth(620);
        l.setMouseTransparent(true);
        StackPane.setAlignment(l, Pos.BOTTOM_RIGHT);
        StackPane.setMargin(l, new Insets(0, 24, 34, 24));
        toasts.getChildren().setAll(l);
        fromRight(l);
        javafx.animation.PauseTransition t = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(5));
        t.setOnFinished(e -> { if (toasts.getChildren().contains(l)) leave(l, toasts); });
        t.play();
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
        File drive = DesktopSetup.googleDrive();
        column.getChildren().addAll(text("Your setup", "h2"),
                text("Bring your settings, add-ons, list, saved actors and history from a TV or phone, or send this computer's to one. On the same Wi-Fi it goes straight across with a code, download-service keys included. A setup file works anywhere"
                        + (drive != null ? ": your Google Drive folder is on this computer, so a file saved there reaches your other devices." : " (keep it in Google Drive, a USB stick, or email it to yourself)."), "dim"),
                new HBox(10, primary("Get from a device on this Wi-Fi", this::receiveSetup), pill("Send to a device on this Wi-Fi", this::sendSetup)),
                new HBox(10, pill(drive != null ? "Open from Google Drive" : "Open a setup file", () -> openSetupFile(drive)),
                        pill(drive != null ? "Save to Google Drive" : "Save a setup file", () -> saveSetupFile(drive)),
                        pill("Google Drive sign-in" + (new GoogleDrive(prefs).signedIn() ? "  ✓" : ""), this::googleDrive)));
        Label sizeName = text("Poster size", null);
        sizeName.setMinWidth(110);
        HBox sizes = new HBox(10, sizeName);
        sizes.setAlignment(Pos.CENTER_LEFT);
        String[] names = {"Small", "Medium", "Large"};
        for (int i = 0; i < 3; i++) {
            final int at = i;
            Button chip = watchFocus(new Button(names[i]));
            chip.getStyleClass().add("chip");
            if (posterWidth() == POSTER_SIZES[i]) chip.getStyleClass().add("on");
            chip.setOnAction(e -> { ctx.getSharedPreferences("desktop", 0).edit().putInt("posterSize", at).apply(); go("Settings"); });
            sizes.getChildren().add(chip);
        }
        launcher.settings(column, () -> go("Settings"));
        account.section(column, () -> go("Settings"));
        HBox colors = new HBox(10, text("Color", null));
        ((Label) colors.getChildren().get(0)).setMinWidth(110);
        colors.setAlignment(Pos.CENTER_LEFT);
        int[] called = {R.string.accent_classic, R.string.accent_ember, R.string.accent_crimson, R.string.accent_ocean, R.string.accent_violet, R.string.accent_emerald, R.string.accent_rose};
        for (int i = 0; i < called.length; i++) {
            final int at = i;
            Runnable take = () -> { prefs.setAccent(at); paint(); go("Settings"); };
            Button b = prefs.accent() == i ? primary(ctx.getString(called[i]), take) : pill(ctx.getString(called[i]), take);
            colors.getChildren().add(b);
        }
        column.getChildren().addAll(text("Look", "h2"), sizes, colors, pill("Pure black background: " + (prefs.pureBlack() ? "on" : "off"), () -> { prefs.setPureBlack(!prefs.pureBlack()); paint(); go("Settings"); }));
        live.settings(column, () -> go("Settings"));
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
        column.getChildren().addAll(text("Trakt", "h2"), text(trakt.signedIn()
                ? "Signed in" + (prefs.traktAccount().isEmpty() ? "" : " as " + prefs.traktAccount()) + ". What you finish here goes to your Trakt history, and your watchlist is a row on For you."
                : "Optional. Sign in and what you finish goes to your Trakt history, and your watchlist is a row on For you.", "dim"),
                trakt.signedIn() ? pill("Sign out of Trakt", () -> io.execute(() -> { trakt.signOut(); Platform.runLater(() -> go("Settings")); })) : pill("Sign in to Trakt", this::traktSignIn));
        HBox tones = new HBox(10);
        String[] which = {"low", "mid", "high"};
        int[] named = {R.string.set_tone_low, R.string.set_tone_mid, R.string.set_tone_high};
        for (int i = 0; i < 3; i++) {
            final String key = which[i], title = ctx.getString(named[i]);
            Button b = pill("", null);
            Runnable says = () -> { int db = prefs.tone(key); b.setText(title + ": " + (db == 0 ? ctx.getString(R.string.set_tone_flat) : (db > 0 ? "+" : "") + db + " dB")); };
            b.setOnAction(e -> {
                int at = 3;
                for (int k = 0; k < Prefs.TONES_DB.length; k++) if (Prefs.TONES_DB[k] == prefs.tone(key)) at = k;
                prefs.setTone(key, Prefs.TONES_DB[(at + 1) % Prefs.TONES_DB.length]);
                says.run();
                player.retune();
            });
            says.run();
            tones.getChildren().add(b);
        }
        column.getChildren().addAll(text("Sound", "h2"), tones);
        MediaServer server = MediaServer.of(ctx);
        column.getChildren().addAll(text(ctx.getString(R.string.media_server), "h2"), text(ctx.getString(R.string.media_server_hint).replace(", and what you are part-way through is a row on For you", ""), "dim"));
        if (server.on()) column.getChildren().add(new HBox(10, text(server.name() + "  \u00b7  " + prefs.mediaServer("url"), null), pill(ctx.getString(R.string.media_sign_out), () -> { server.signOut(); Addons.of(ctx).askAgain(); go("Settings"); })));
        else {
            TextField at = new TextField(), name = new TextField(), word = new javafx.scene.control.PasswordField();
            at.setPromptText(ctx.getString(R.string.media_address)); name.setPromptText(ctx.getString(R.string.live_field_user)); word.setPromptText(ctx.getString(R.string.live_field_pass));
            for (TextField f : new TextField[]{at, name, word}) f.getStyleClass().add("field");
            HBox.setHgrow(at, Priority.ALWAYS);
            Label state = text("", "dim");
            Runnable in = () -> {
                String a = at.getText(), n = name.getText(), w = word.getText();
                state.setText("Checking\u2026");
                io.execute(() -> {
                    try { server.signIn(a, n, w); Platform.runLater(() -> { Addons.of(ctx).askAgain(); say(ctx.getString(R.string.media_signed_in, server.name())); go("Settings"); }); }
                    catch (Exception e) { String why = e instanceof Http.StatusException && ((Http.StatusException) e).code == 401 ? ctx.getString(R.string.media_refused) : CatalogRepository.describe(e); Platform.runLater(() -> state.setText(ctx.getString(R.string.media_failed, why))); }
                });
            };
            word.setOnAction(e -> in.run());
            column.getChildren().addAll(new HBox(10, at, name, word, pill(ctx.getString(R.string.media_sign_in), in)), state);
        }
        File vlc = DesktopPlayer.bundled();
        column.getChildren().addAll(text("About", "h2"),
                text("Phone TV " + BuildConfig.VERSION_NAME + " for computers, by zGenMedia. Free and open source (GPL-3.0). It comes with no content: you add your own add-ons and services.", "dim"),
                text("Player: VLC's engine, " + (vlc != null ? "included with this install" : DesktopPlayer.ready() ? "from the VLC on this computer" : "not found (install VLC from videolan.org)"), "dim"),
                text("Your setup is kept in " + dataDir().getPath(), "dim"),
                new HBox(10, pill("Check for updates", () -> checkForUpdate(true)), pill("Website", () -> getHostServices().showDocument(SITE)),
                        pill("Support on Ko-fi", () -> getHostServices().showDocument("https://ko-fi.com/zgenmedia/tiers")),
                        pill("Open the setup folder", () -> getHostServices().showDocument(dataDir().toURI().toString())),
                        pill("Report a problem", this::reportProblem)));
        column.getChildren().add(2, new HBox(10, pill("Videos on this computer", this::localVideos)));
        finder(column);
        return scroller(column);
    }

    /**
     * The same Google Drive copy the TV app keeps: sign in with a code, then save or load. For a
     * computer with no Drive folder on it, or to share one setup with a TV that has no files.
     */
    private void googleDrive() {
        final GoogleDrive drive = new GoogleDrive(prefs);
        VBox column = new VBox(10);
        column.setPadding(new Insets(22, 28, 30, 28));
        Label status = text("", "dim");
        status.setWrapText(true);
        column.getChildren().add(text("Google Drive", "h2"));
        if (!drive.signedIn()) {
            TextField id = new TextField(drive.clientId());
            id.setPromptText("Your Google client ID");
            id.getStyleClass().add("field");
            id.setMaxWidth(560);
            TextField secret = new TextField(drive.clientSecret());
            secret.setPromptText("Its client secret");
            secret.getStyleClass().add("field");
            secret.setMaxWidth(560);
            Label code = text("", "h1");
            final boolean[] waiting = {true};
            Runnable signIn = () -> {
                drive.setClient(id.getText(), secret.getText());
                if (!drive.hasClient()) { status.setText("Type both the client ID and the client secret."); return; }
                status.setText("Asking Google for a code…");
                io.execute(() -> {
                    try {
                        GoogleDrive.Code c = drive.startSignIn();
                        Platform.runLater(() -> {
                            code.setText(c.user);
                            status.setText("Type this code at " + c.page.replace("https://", "") + ". The page is opening in your browser. Phone TV can only see the one file it saves.");
                            getHostServices().showDocument(c.page);
                        });
                        while (waiting[0]) {
                            Thread.sleep(c.intervalSec * 1000L);
                            boolean done;
                            try { done = drive.pollSignIn(c); } catch (GoogleDrive.Ended e) { throw e; } catch (Exception e) { continue; }
                            if (done) { Platform.runLater(() -> { back(); googleDrive(); }); return; }
                        }
                    } catch (GoogleDrive.Ended e) {
                        Platform.runLater(() -> status.setText("expired".equals(e.getMessage()) ? "The code ran out. Press Sign in for a new one." : "Google said: " + e.getMessage()));
                    } catch (Exception e) {
                        final String why = CatalogRepository.describe(e);
                        Platform.runLater(() -> status.setText("Google said: " + why));
                    }
                });
            };
            column.getChildren().addAll(
                    text("Phone TV uses a Google client that is yours alone. At console.cloud.google.com open APIs & Services, switch on the Google Drive API, then make an OAuth client of the type \"TVs and Limited Input devices\". Paste its client ID and secret here, the same two on every device.", "dim"),
                    id, secret, code, status,
                    new HBox(10, primary("Sign in", signIn), pill("Open Google's page", () -> getHostServices().showDocument("https://console.cloud.google.com/apis/credentials")),
                            pill("Back", () -> { waiting[0] = false; back(); })));
        } else {
            long at = drive.savedAt();
            status.setText(at == 0 ? "Signed in. Nothing saved from this computer yet." : "Signed in. Last saved from this computer " + new java.text.SimpleDateFormat("d MMM, HH:mm").format(new java.util.Date(at)) + ".");
            Runnable save = () -> {
                status.setText("Saving…");
                io.execute(() -> {
                    String said;
                    try {
                        org.json.JSONObject setup = new org.json.JSONObject(DesktopSetup.json(ctx, prefs, true));
                        org.json.JSONObject settings = setup.optJSONObject("settings");
                        if (settings != null) {
                            List<String> mine = new ArrayList<>();
                            for (java.util.Iterator<String> k = settings.keys(); k.hasNext(); ) { String key = k.next(); if (GoogleDrive.mine(key)) mine.add(key); }
                            for (String key : mine) settings.remove(key);
                        }
                        drive.save(setup.toString());
                        said = "Saved to your Google Drive.";
                    } catch (Exception e) { said = "Couldn't save: " + CatalogRepository.describe(e); }
                    final String out = said;
                    Platform.runLater(() -> status.setText(out));
                });
            };
            Runnable load = () -> {
                status.setText("Loading…");
                io.execute(() -> {
                    try {
                        String text = drive.load();
                        if (text == null) { Platform.runLater(() -> status.setText("Nothing saved in Google Drive yet. Save from the device that has your setup first.")); return; }
                        String[] kept = drive.keep();
                        String said = DesktopSetup.apply(ctx, prefs, text);
                        drive.putBack(kept);
                        Platform.runLater(() -> { go("For you"); notice("Your setup is here", said); });
                    } catch (Exception e) {
                        final String why = CatalogRepository.describe(e);
                        Platform.runLater(() -> status.setText("Couldn't load: " + why));
                    }
                });
            };
            column.getChildren().addAll(text("One copy of your setup in your own Google Drive, in a folder only this client can read. Save here, then load on a TV, phone or another computer signed in with the same client.", "dim"),
                    status, new HBox(10, primary("Save this setup", save), pill("Load the saved setup", load),
                            pill("Sign out", () -> { drive.signOut(); back(); googleDrive(); }), pill("Back", this::back)));
        }
        push(scroller(column));
    }

    /** Opens a new issue on Phone TV's GitHub page with the version and system already written in. Nothing is sent by the app itself. */
    private void reportProblem() {
        String body = "What happened:\n\n\nWhat I expected:\n\n\n---\nPhone TV " + BuildConfig.VERSION_NAME + " for computers\n"
                + System.getProperty("os.name") + " " + System.getProperty("os.version") + " (" + System.getProperty("os.arch") + ")\n"
                + "Player engine: " + (DesktopPlayer.bundled() != null ? "included" : DesktopPlayer.ready() ? "this computer's VLC" : "not found") + "\n"
                + "Add-ons installed: " + addons.all().size();
        getHostServices().showDocument("https://github.com/zGenMedia/phone-tv/issues/new?labels=desktop&body=" + android.net.Uri.encode(body));
    }

    private void applySetup(String text) {
        io.execute(() -> {
            String said;
            try { said = DesktopSetup.apply(ctx, prefs, text); }
            catch (Exception e) { said = null; }
            final String out = said;
            Platform.runLater(() -> {
                if (out == null) { notice("That isn't a Phone TV setup", "Choose the file Phone TV saved from Settings, Save setup to a file."); return; }
                go("For you");
                notice("Your setup is here", out + " Services that need a fresh sign-in on each device (Plex, Trakt) stay signed in where they were.");
            });
        });
    }

    private void openSetupFile(File drive) {
        javafx.stage.FileChooser pick = new javafx.stage.FileChooser();
        pick.setTitle("Open a Phone TV setup file");
        if (drive != null) pick.setInitialDirectory(drive);
        pick.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("Phone TV setup", "*.json", "*.phonetv", "*.txt"));
        File f = pick.showOpenDialog(stage);
        if (f == null) return;
        try { applySetup(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)); }
        catch (Exception e) { notice("Couldn't read that file", String.valueOf(e.getMessage())); }
    }

    private void saveSetupFile(File drive) {
        javafx.stage.FileChooser pick = new javafx.stage.FileChooser();
        pick.setTitle("Save a Phone TV setup file");
        if (drive != null) pick.setInitialDirectory(drive);
        pick.setInitialFileName("phone-tv-setup.json");
        File f = pick.showSaveDialog(stage);
        if (f == null) return;
        try {
            java.nio.file.Files.write(f.toPath(), DesktopSetup.json(ctx, prefs, false).getBytes(StandardCharsets.UTF_8));
            notice("Setup saved", "Saved to " + f.getPath() + ". Sign-ins are left out of the file; add-on links are in it, and some carry a key, so keep it to yourself.");
        } catch (Exception e) { notice("Couldn't save there", String.valueOf(e.getMessage())); }
    }

    /** Takes a setup from a TV or phone that is offering one (its Settings, Send setup to another device). */
    private void receiveSetup() {
        VBox column = new VBox(10);
        column.setPadding(new Insets(22, 28, 30, 28));
        TextField code = new TextField();
        code.setPromptText("The six-digit code on the other device");
        code.getStyleClass().add("field");
        code.setMaxWidth(360);
        TextField where = new TextField();
        where.setPromptText("Or type its address, like 192.168.1.20");
        where.getStyleClass().add("field");
        where.setMaxWidth(360);
        Label status = text("Looking for Phone TV on this Wi-Fi…", "dim");
        VBox found = new VBox(8);
        final String[] host = {null};
        Runnable get = () -> {
            String h = where.getText().trim().isEmpty() ? host[0] : where.getText().trim();
            String c = code.getText().replaceAll("\\D", "");
            if (h == null) { status.setText("Pick the device above, or type its address."); return; }
            if (c.length() != 6) { status.setText("Type the six-digit code the other device shows."); return; }
            status.setText("Getting it…");
            io.execute(() -> {
                String text = null, said;
                try { text = DesktopSetup.fetch(h, c); said = null; }
                catch (DesktopSetup.WrongCode e) { said = "That code doesn't match. Check it on the other device."; }
                catch (Exception e) { said = "Couldn't reach it: " + CatalogRepository.describe(e) + ". Is its offer still on the screen?"; }
                final String got = text, trouble = said;
                Platform.runLater(() -> { if (got == null) status.setText(trouble); else applySetup(got); });
            });
        };
        code.setOnAction(e -> get.run());
        column.getChildren().addAll(text("Get your setup from another device", "h2"),
                text("On the TV or phone open Settings, then Send my setup to another device. It shows a code. Both devices need to be on the same Wi-Fi or network.", "dim"),
                found, status, code, where, new HBox(10, primary("Get setup", get), pill("Back", this::back)));
        push(scroller(column));
        final java.util.Set<String> seenHosts = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
        ExecutorService pool = DesktopSetup.find((name, h) -> { if (seenHosts.add(h)) Platform.runLater(() -> {
            Button b = watchFocus(new Button(name + "   " + h));
            b.getStyleClass().add("rowline");
            b.setMaxWidth(520);
            b.setOnAction(e -> { host[0] = h; status.setText("Chosen: " + name + ". Now type its code."); code.requestFocus(); });
            found.getChildren().add(b);
            if (host[0] == null) { host[0] = h; status.setText("Found " + name + ". Type its code."); }
        }); });
        io.execute(() -> {
            try { pool.awaitTermination(8, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            Platform.runLater(() -> { if (seenHosts.isEmpty()) status.setText("None found yet. Start the offer on the other device, then open this page again, or type its address."); });
        });
        Platform.runLater(code::requestFocus);
    }

    /** Trakt's own way in for a screen without a keyboard: a short code, typed on its page. */
    private void traktSignIn() {
        io.execute(() -> {
            try {
                final TraktClient.DeviceCode code = trakt.startSignIn();
                final boolean[] open = {true};
                final StackPane[] shade = new StackPane[1];
                Platform.runLater(() -> {
                    shade[0] = sheet(text("Sign in to Trakt", "h2"), text("Open " + code.url.replaceFirst("https?://", "") + " in a browser and type this code:", "dim"), text(code.user, "h1"),
                            primary("Open the page", () -> getHostServices().showDocument(code.url)));
                    shade[0].parentProperty().addListener((o, was, is) -> { if (is == null) open[0] = false; });
                });
                Thread t = new Thread(() -> {
                    String said = null;
                    try {
                        boolean in = false;
                        while (open[0] && !in) { Thread.sleep(code.intervalSec * 1000L); in = open[0] && trakt.pollSignIn(code); }
                        if (in) said = "Signed in to Trakt";
                    } catch (Exception e) { said = e instanceof TraktClient.SignInEnded ? "That code ran out. Ask for a new one." : "Trakt didn't answer: " + CatalogRepository.describe(e); }
                    final String words = said;
                    if (words != null) Platform.runLater(() -> { root.getChildren().remove(shade[0]); say(words); go("Settings"); });
                }, "phonetv-trakt-code");
                t.setDaemon(true);
                t.start();
            } catch (Exception e) { Platform.runLater(() -> notice("Sign in to Trakt", "Trakt didn't answer: " + CatalogRepository.describe(e))); }
        });
    }

    /** Offers this computer's setup to a TV or phone (its Settings, Get setup from another device). */
    private void sendSetup() {
        final String code = DesktopSetup.newCode();
        try {
            DesktopSetup.offer(code, DesktopSetup.json(ctx, prefs, true), said -> Platform.runLater(() -> notice("Send setup", said)));
        } catch (Exception e) {
            notice("Couldn't start the offer", "Another program is using the port Phone TV sends on, or the network refused: " + e.getMessage());
            return;
        }
        String at = DesktopSetup.localAddress();
        notice("Send setup to another device", "On the TV or phone open Settings, then Get setup from another device, and pick " + DesktopSetup.deviceName()
                + (at.isEmpty() ? "" : " (address " + at + ")") + ".\n\nCode: " + code.substring(0, 3) + " " + code.substring(3)
                + "\n\nThe offer stays open for ten minutes or until one device takes it. If Windows asks whether to allow Phone TV on the network, choose Allow.",
                "Stop the offer", (Runnable) DesktopSetup::stopOffer);
    }

    /** The site says which computer version is newest. Asked once at start, quietly, and from Settings. */
    private void checkForUpdate(boolean asked) {
        io.execute(() -> {
            try {
                JSONObject o = new JSONObject(new String(Http.get(SITE + "desktop.json"), StandardCharsets.UTF_8));
                String newest = o.optString("version");
                boolean newer = compare(newest, BuildConfig.VERSION_NAME) > 0;
                Platform.runLater(() -> {
                    if (newer) offerUpdate(newest, o);
                    else if (asked) notice("Up to date", "This is the newest version, " + BuildConfig.VERSION_NAME + ".");
                });
            } catch (Exception e) {
                if (asked) Platform.runLater(() -> notice("Couldn't check", "The update check didn't get an answer. Try again in a while."));
            }
        });
    }

    /** A newer version is out: one button fetches it, installs it and opens Phone TV again. */
    private void offerUpdate(String newest, JSONObject o) {
        final int kind = DesktopUpdate.kind();
        String notes = o.optString("notes", "A newer version is ready.");
        if (kind == DesktopUpdate.NONE) {
            // Not an installed copy (run from source, or a system there is no package for): nothing here can replace itself.
            notice("Phone TV " + newest + " is out", notes, "Open the Phone TV page", (Runnable) () -> getHostServices().showDocument(SITE));
            return;
        }
        notice("Phone TV " + newest + " is out", notes + "\n\nPhone TV will close, update and open again by itself.",
                "Update now", (Runnable) () -> runUpdate(newest, o, kind));
    }

    private void runUpdate(String newest, JSONObject o, int kind) {
        final String file = DesktopUpdate.fileName(newest, kind, System.getProperty("os.arch", ""));
        JSONObject about = o.optJSONObject("files") == null ? null : o.optJSONObject("files").optJSONObject(file);
        final String sha = about == null ? "" : about.optString("sha256");
        final long size = about == null ? 0 : about.optLong("size");
        // A panel that stays up while the new version comes down.
        final javafx.scene.control.Label line = text("Starting…", "dim");
        final javafx.scene.control.ProgressBar bar = new javafx.scene.control.ProgressBar(0);
        bar.setMaxWidth(Double.MAX_VALUE);
        VBox panel = new VBox(14, text("Updating to Phone TV " + newest, "h2"), bar, line);
        panel.getStyleClass().add("panel");
        panel.setMaxWidth(560);
        panel.setMaxHeight(Region.USE_PREF_SIZE);
        final StackPane shade = new StackPane(panel);
        shade.getStyleClass().add("shade");
        root.getChildren().add(shade);
        io.execute(() -> {
            try {
                File pack = DesktopUpdate.fetch(DesktopUpdate.address(newest, file), file, sha, size, (got, total) -> Platform.runLater(() -> {
                    bar.setProgress(total > 0 ? Math.min(1.0, got / (double) total) : -1);
                    line.setText((got >> 20) + " MB" + (total > 0 ? " of " + (total >> 20) + " MB" : ""));
                }));
                DesktopUpdate.install(pack, kind);
                Platform.runLater(() -> { line.setText("Installing. Phone TV will open again in a moment."); });
                Thread.sleep(900);
                Platform.exit();
                System.exit(0);
            } catch (Exception e) {
                final String why = e.getMessage() == null ? "Something went wrong." : e.getMessage();
                Platform.runLater(() -> {
                    root.getChildren().remove(shade);
                    notice("The update didn't go through", why + " Nothing was changed; this version carries on working.",
                            "Try again", (Runnable) () -> runUpdate(newest, o, kind));
                });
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

    static String join(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) { if (p == null || p.isEmpty()) continue; if (b.length() > 0) b.append("  ·  "); b.append(p); }
        return b.toString();
    }

    private static final class TextJoin {
        static String of(List<String> parts, int most) { return String.join(", ", parts.subList(0, Math.min(most, parts.size()))); }
    }
}
