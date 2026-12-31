package com.zgenmedia.tvhome;

import com.studiohartman.jamepad.ControllerManager;
import com.studiohartman.jamepad.ControllerState;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;
import javafx.util.Duration;

import java.io.File;
import java.util.List;

/**
 * Phone TV as the computer's launcher: the person's own programs and games on the home screen,
 * the page that has them all, and coming back when one of them closes. A game controller works
 * like a TV remote here.
 */
final class DesktopApps {
    /** The tiles, at the size picked under Settings. */
    private double W = 186, H = 105;
    private int size() { return Math.max(0, Math.min(Prefs.APP_SIZES.length - 1, own.getInt("appSize", 0))); }
    private void measure() { W = Math.round(186 * Prefs.APP_SIZES[size()] / 100.0); H = Math.round(W * 105 / 186); }
    private final DesktopApp app;
    final PcApps apps;
    private final android.content.SharedPreferences own;
    private Runnable redraw;
    private boolean looking;
    private String find = "";

    DesktopApps(DesktopApp app) {
        this.app = app;
        apps = new PcApps(app.ctx);
        own = app.ctx.getSharedPreferences("desktop", 0);
    }

    private static Label text(String s, String style) { return DesktopApp.text(s, style); }
    boolean fullAtStart() { return own.getBoolean("fullAtStart", false); }

    /** Once the window is up: what is installed, the home key and the controllers. */
    void begin() {
        look();
        String was = own.getString("version", "");
        if (!was.equals(BuildConfig.VERSION_NAME)) {
            own.edit().putString("version", BuildConfig.VERSION_NAME).apply();
            if (!was.isEmpty()) app.say("Phone TV was updated to " + BuildConfig.VERSION_NAME + ".");
        }
        if (PcApps.WINDOWS) PcWindows.homeKey(() -> Platform.runLater(this::comeBack));
        controllers();
    }

    private void look() {
        if (looking) return;
        looking = true;
        app.io.execute(() -> {
            String problem = null;
            try { apps.look(); } catch (Exception e) { problem = String.valueOf(e.getMessage()); }
            final String told = problem;
            Platform.runLater(() -> {
                looking = false;
                if (told != null) app.say("The apps on this computer couldn't be read: " + told);
                if (redraw != null) redraw.run();
            });
        });
    }

    // ------------------------------------------------------------------ tiles

    private Button tile(PcApps.App a, boolean home) {
        ImageView iv = new ImageView();
        StackPane face = new StackPane(iv);
        face.getStyleClass().add("apptile");
        face.setMinSize(W, H);
        face.setMaxSize(W, H);
        Rectangle clip = new Rectangle(W, H);
        clip.setArcWidth(24);
        clip.setArcHeight(24);
        face.setClip(clip);
        if (!a.art.isEmpty()) {
            iv.setFitWidth(W);
            iv.setFitHeight(H);
            Label under = text(a.name, "appname");
            under.setMaxWidth(W - 20);
            face.getChildren().add(0, under); // seen until the picture is there, or when there is none
            app.images.load(iv, a.art, W * 2, H * 2);
        } else {
            iv.setFitWidth(Math.min(60, H * 0.57));
            iv.setFitHeight(Math.min(60, H * 0.57));
            iv.setPreserveRatio(true);
            File f = new File(a.icon);
            if (!a.icon.isEmpty() && f.isFile()) app.io.execute(() -> {
                Image img = new Image(f.toURI().toString(), 128, 128, true, true);
                if (img.isError() || img.getWidth() < 2) { // a picture this can't read: its first letter, as for one with none
                    Platform.runLater(() -> { face.setStyle("-fx-background-color: " + tint(a.name) + ";"); face.getChildren().add(text(a.name.substring(0, 1).toUpperCase(), "h1")); });
                    return;
                }
                final boolean small = new Image(f.toURI().toString()).getWidth() <= 64; // drawn at its own size, not blown up
                String tint = tint(img);
                Platform.runLater(() -> { if (small) { iv.setFitWidth(Math.min(46, H * 0.44)); iv.setFitHeight(Math.min(46, H * 0.44)); } iv.setImage(img); face.setStyle("-fx-background-color: " + tint + ";"); });
            });
            else {
                face.setStyle("-fx-background-color: " + tint(a.name) + ";");
                face.getChildren().add(text(a.name.isEmpty() ? "?" : a.name.substring(0, 1).toUpperCase(), "h1"));
            }
        }
        Label name = new Label(a.name);
        name.setMaxWidth(W);
        Button b = DesktopApp.watchFocus(new Button());
        b.setGraphic(new VBox(6, face, name));
        b.setUserData(a.id);
        b.getStyleClass().addAll("card", "appcard");
        b.setOnAction(e -> open(a));
        b.setOnContextMenuRequested(e -> { menu(a, home); e.consume(); });
        b.addEventHandler(KeyEvent.KEY_PRESSED, e -> { if (e.getCode() == KeyCode.CONTEXT_MENU || e.getCode() == KeyCode.M) { menu(a, home); e.consume(); } });
        b.focusedProperty().addListener((o, was, is) -> { b.setScaleX(is ? 1.06 : 1); b.setScaleY(is ? 1.06 : 1); b.setViewOrder(is ? -1 : 0); });
        return b;
    }

    /** A quiet color for the tile, from the app's own sign. */
    private static String tint(Image img) {
        double r = 0, g = 0, b = 0, n = 0;
        for (int y = 4; y < img.getHeight(); y += 7) for (int x = 4; x < img.getWidth(); x += 7) {
            Color c = img.getPixelReader().getColor(x, y);
            double weight = c.getOpacity() * (0.08 + c.getSaturation());
            r += c.getRed() * weight; g += c.getGreen() * weight; b += c.getBlue() * weight; n += weight;
        }
        if (n < 1) return "#262c3d";
        Color c = Color.color(r / n, g / n, b / n);
        return shade(Color.hsb(c.getHue(), Math.min(0.62, c.getSaturation()), 0.40), Color.hsb(c.getHue(), Math.min(0.66, c.getSaturation()), 0.22));
    }
    private static String tint(String name) { double hue = Math.floorMod(name.hashCode(), 360); return shade(Color.hsb(hue, 0.5, 0.42), Color.hsb(hue, 0.55, 0.24)); }
    private static String shade(Color a, Color b) { return "linear-gradient(to bottom right, " + hex(a) + ", " + hex(b) + ")"; }
    private static String hex(Color c) { return String.format("#%02x%02x%02x", (int) (c.getRed() * 255), (int) (c.getGreen() * 255), (int) (c.getBlue() * 255)); }

    private Button adder(String words) {
        StackPane face = new StackPane(text("+", "h1"));
        face.getStyleClass().add("addtile");
        face.setMinSize(W, H);
        face.setMaxSize(W, H);
        Button b = DesktopApp.watchFocus(new Button());
        b.setGraphic(new VBox(6, face, new Label(words)));
        b.getStyleClass().addAll("card", "appcard");
        b.setOnAction(e -> app.go("Apps"));
        return b;
    }

    /** The row on For you. */
    void row(VBox column) {
        VBox box = new VBox();
        column.getChildren().add(box);
        Runnable fill = () -> {
            measure();
            HBox line = new HBox(8);
            line.setPadding(new Insets(6, 28, 10, 28));
            for (PcApps.App a : apps.picked()) line.getChildren().add(tile(a, true));
            line.getChildren().add(adder(line.getChildren().isEmpty() ? "Add your apps and games" : "Add more"));
            Region across = app.across(line);
            across.setMinHeight(H + 62);
            Label name = text("Your apps", "h2");
            name.setPadding(new Insets(14, 28, 0, 28));
            box.getChildren().setAll(name, across);
        };
        fill.run();
        redraw = fill;
    }

    // ------------------------------------------------------------------ the page

    Node page() {
        VBox column = new VBox(6);
        column.setPadding(new Insets(18, 0, 30, 0));
        TextField search = new TextField(find);
        search.setPromptText("Find an app");
        search.getStyleClass().add("field");
        search.setPrefWidth(240);
        HBox top = new HBox(10, search, app.pill("Add a program", this::addFile), app.pill("Add a website", this::addSite), app.pill("Look again", () -> { app.say("Looking for new apps\u2026"); look(); }), app.pill("Power", this::power));
        for (Node n : top.getChildren()) if (n instanceof Button) ((Button) n).setMinWidth(Region.USE_PREF_SIZE);
        top.setPadding(new Insets(0, 28, 4, 28));
        VBox body = new VBox(4);
        column.getChildren().addAll(top, body);
        Runnable fill = () -> {
            body.getChildren().clear();
            List<PcApps.App> picked = apps.picked(), games = apps.shown("game"), rest = apps.shown(null);
            String want = Iptv.fold(find);
            if (!want.isEmpty()) {
                rest.removeIf(a -> !Iptv.fold(a.name).contains(want));
                section(body, rest.isEmpty() ? "Nothing by that name" : "Found", rest, false);
                return;
            }
            rest.removeIf(a -> a.kind.equals("game"));
            section(body, "On your home screen", picked, true);
            if (picked.isEmpty()) body.getChildren().add(note("Nothing here yet. Right-click an app below, or press M on it (X on a controller), and choose Put on the home screen."));
            section(body, "Games", games, false);
            section(body, "All apps", rest, false);
            if (rest.isEmpty()) body.getChildren().add(note(looking || !apps.looked() ? "Looking through this computer\u2026 the first time takes a minute." : "No apps were found. Look again, or add a program by hand."));
            if (apps.hidden() > 0) { HBox h = new HBox(app.pill("Bring back " + apps.hidden() + " hidden", () -> { apps.showAll(); redraw.run(); })); h.setPadding(new Insets(10, 28, 0, 28)); body.getChildren().add(h); }
        };
        search.textProperty().addListener((o, was, is) -> { find = is.trim(); fill.run(); });
        fill.run();
        redraw = fill;
        return app.scroller(column);
    }

    private static Label note(String s) { Label l = text(s, "dim"); l.setPadding(new Insets(2, 28, 8, 28)); return l; }

    private void section(VBox into, String title, List<PcApps.App> list, boolean home) {
        measure();
        if (list.isEmpty() && !title.startsWith("Nothing")) { if (home) into.getChildren().add(head(title)); return; }
        FlowPane g = new FlowPane(8, 8);
        g.setPadding(new Insets(6, 24, 6, 24));
        for (PcApps.App a : list) g.getChildren().add(tile(a, home));
        into.getChildren().addAll(head(title), g);
    }
    private static Label head(String s) { Label l = text(s, "h2"); l.setPadding(new Insets(10, 28, 0, 28)); return l; }

    /** What can be done with one: the same choices as on the TV. */
    private void menu(PcApps.App a, boolean home) {
        VBox list = new VBox(8);
        StackPane[] shade = new StackPane[1];
        Runnable[] first = {null};
        class Add { void it(String words, Runnable act) { Button b = app.pill(words, () -> { app.root.getChildren().remove(shade[0]); act.run(); if (redraw != null) redraw.run(); javafx.animation.PauseTransition t = new javafx.animation.PauseTransition(Duration.millis(60)); t.setOnFinished(x -> stand(a.id)); t.play(); }); b.setMaxWidth(Double.MAX_VALUE); list.getChildren().add(b); if (first[0] == null) first[0] = b::requestFocus; } }
        Add add = new Add();
        add.it("Open", () -> open(a));
        if (apps.isPicked(a)) {
            add.it("Move left", () -> apps.move(a, -1));
            add.it("Move right", () -> apps.move(a, 1));
            add.it("Take off the home screen", () -> apps.pick(a, false));
        } else add.it("Put on the home screen", () -> { apps.pick(a, true); app.say(a.name + " is on your home screen."); });
        if (apps.isOwn(a)) add.it("Remove from Phone TV", () -> apps.removeOwn(a));
        else if (!home) add.it("Hide", () -> apps.hide(a));
        shade[0] = app.sheet(text(a.name, "h2"), list);
        Platform.runLater(first[0]);
    }

    /** The rows were drawn again: back on the tile it was about, or the first one when it left. */
    private void stand(String id) {
        if (app.root.getChildren().size() > 1) return; // something else is asking a question
        Node to = null;
        for (Node n : app.root.lookupAll(".appcard")) if (id.equals(n.getUserData())) { to = n; break; }
        if (to == null) to = app.root.lookup(".appcard");
        if (to != null) to.requestFocus();
    }

    private void addFile() {
        FileChooser c = new FileChooser();
        c.setTitle("Pick a program");
        if (PcApps.WINDOWS) c.getExtensionFilters().add(new FileChooser.ExtensionFilter("Programs", "*.exe", "*.lnk", "*.bat", "*.cmd"));
        if (PcApps.MAC) c.setInitialDirectory(new File("/Applications"));
        File f = c.showOpenDialog(app.stage);
        if (f == null) return;
        apps.addOwn(f.getName().replaceFirst("\\.[A-Za-z]{2,4}$", ""), f.getPath(), false);
        if (redraw != null) redraw.run();
    }

    private void addSite() {
        TextField name = new TextField(), address = new TextField();
        name.setPromptText("Name, like Netflix");
        address.setPromptText("Address, like netflix.com");
        for (TextField f : new TextField[]{name, address}) f.getStyleClass().add("field");
        Label say = text("", "dim");
        StackPane[] shade = new StackPane[1];
        Runnable go = () -> {
            String a = address.getText().trim();
            if (!a.matches("(?i)(https?://)?[^\\s/]+\\.[^\\s]+")) { say.setText("That doesn't look like a web address."); return; }
            if (!a.matches("(?i)https?://.*")) a = "https://" + a;
            String n = name.getText().trim();
            apps.addOwn(n.isEmpty() ? a.replaceFirst("(?i)https?://(www\\.)?", "").replaceFirst("/.*", "") : n, a, true);
            app.root.getChildren().remove(shade[0]);
            if (redraw != null) redraw.run();
        };
        name.setOnAction(e -> address.requestFocus());
        address.setOnAction(e -> go.run());
        shade[0] = app.sheet(text("Add a website", "h2"), text("It gets a tile like any app and opens full screen in your browser.", "dim"), name, address, say, app.primary("Add it", go));
        Platform.runLater(name::requestFocus);
    }

    // ------------------------------------------------------------------ opening one, and coming back

    private StackPane out;
    private boolean wasFull;

    void open(PcApps.App a) {
        wasFull = app.stage.isFullScreen();
        if (out != null) app.root.getChildren().remove(out);
        out = app.sheet(text(a.name + " is open", "h2"), text("Phone TV comes back when you close it." + (PcApps.WINDOWS ? " To come back sooner, press Ctrl+Alt+Home, or hold both small middle buttons on a controller." : ""), "dim"));
        final StackPane mine = out;
        Thread t = new Thread(() -> {
            boolean closed = false;
            String problem = null;
            try { closed = apps.open(a); } catch (Exception e) { problem = String.valueOf(e.getMessage()); }
            final boolean back = closed;
            final String told = problem;
            Platform.runLater(() -> {
                app.root.getChildren().remove(mine);
                if (told != null) { app.notice(a.name + " didn't open", told); return; }
                if (back && out == mine) comeBack();
            });
        }, "phonetv-app");
        t.setDaemon(true);
        t.start();
    }

    /** Phone TV in front again, as it was. */
    void comeBack() {
        app.stage.setIconified(false);
        app.stage.setAlwaysOnTop(true);
        app.stage.toFront();
        if (PcApps.WINDOWS) PcWindows.toFront(app.stage.getTitle());
        if (PcApps.MAC) try {
            String me = ProcessHandle.current().info().command().orElse("");
            int at = me.indexOf(".app/");
            if (at > 0) new ProcessBuilder("/usr/bin/open", me.substring(0, at + 4)).start();
        } catch (java.io.IOException e) { /* toFront will have to do */ }
        app.stage.requestFocus();
        app.stage.setAlwaysOnTop(false);
        if (wasFull && !app.stage.isFullScreen()) app.stage.setFullScreen(true);
        if (System.getProperty("phonetv.backfile") != null) try { new File(System.getProperty("phonetv.backfile")).createNewFile(); } catch (java.io.IOException e) { /* only for checking */ }
    }

    /** For the build's own check of a packaged copy: finds what is installed, opens a program, closes it, and sees Phone TV notice. */
    String selfTest(File beside) {
        StringBuilder out = new StringBuilder();
        try {
            apps.look();
            List<PcApps.App> all = apps.shown(null);
            int pictures = 0;
            for (PcApps.App a : all) if (new File(a.icon).length() > 200) pictures++;
            out.append("apps found: ").append(all.size()).append(", with a picture: ").append(pictures).append('\n');
            for (int i = 0; i < Math.min(12, all.size()); i++) { apps.pick(all.get(i), true); out.append("  ").append(all.get(i).name).append(" | ").append(all.get(i).start).append(" | ").append(all.get(i).home).append('\n'); }
            java.util.concurrent.CountDownLatch drawn = new java.util.concurrent.CountDownLatch(1);
            Platform.runLater(() -> {
                app.go("Apps");
                javafx.animation.PauseTransition t = new javafx.animation.PauseTransition(Duration.seconds(4));
                t.setOnFinished(e -> {
                    try { javax.imageio.ImageIO.write(copy(app.stage.getScene().snapshot(null)), "png", new File(beside, "selftest-apps.png")); } catch (Exception x) { out.append("no picture: ").append(x).append('\n'); }
                    drawn.countDown();
                });
                t.play();
            });
            drawn.await(20, java.util.concurrent.TimeUnit.SECONDS);
            PcApps.App a = new PcApps.App();
            a.name = "test";
            a.start = a.home = PcApps.WINDOWS ? "C:\\Windows\\System32\\notepad.exe" : "/System/Applications/Calculator.app";
            a.id = "own:" + a.start;
            Thread close = new Thread(() -> { try { Thread.sleep(9_000); if (PcApps.WINDOWS) PcApps.run(10, "taskkill", "/im", "notepad.exe", "/f"); else PcApps.run(10, "/usr/bin/pkill", "-x", "Calculator"); } catch (Exception e) { /* the wait below says so */ } });
            close.setDaemon(true);
            close.start();
            long t = System.currentTimeMillis();
            boolean back = apps.open(a);
            long took = System.currentTimeMillis() - t;
            out.append(back && took > 6_000 && took < 25_000 ? "launcher ok" : "launcher not ok").append(", came back after ").append(took).append(" ms\n");
        } catch (Throwable e) { out.append("launcher failed: ").append(e).append('\n'); }
        return out.toString();
    }

    private static java.awt.image.BufferedImage copy(javafx.scene.image.WritableImage in) {
        int w = (int) in.getWidth(), h = (int) in.getHeight();
        java.awt.image.BufferedImage b = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) b.setRGB(x, y, in.getPixelReader().getArgb(x, y));
        return b;
    }

    // ------------------------------------------------------------------ with the computer

    void power() {
        VBox list = new VBox(8);
        StackPane[] shade = new StackPane[1];
        String[][] what = {{"Close Phone TV", ""}, {"Sleep", "sleep"}, {"Restart the computer", "restart"}, {"Shut the computer down", "off"}};
        for (String[] w : what) {
            Button b = app.pill(w[0], () -> {
                app.root.getChildren().remove(shade[0]);
                if (w[1].isEmpty()) { app.stage.fireEvent(new javafx.stage.WindowEvent(app.stage, javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST)); return; }
                Runnable go = () -> { try { PcApps.power(w[1]); } catch (java.io.IOException e) { app.notice("That didn't work", String.valueOf(e.getMessage())); } };
                if (w[1].equals("sleep")) go.run(); else app.notice(w[0] + "?", "Anything not saved in other programs is lost.", w[0], go);
            });
            b.setMaxWidth(Double.MAX_VALUE);
            list.getChildren().add(b);
        }
        shade[0] = app.sheet(text("Power", "h2"), list);
        Platform.runLater(() -> list.getChildren().get(0).requestFocus());
    }

    /** The part of Settings about being this computer's launcher. */
    void settings(VBox into, Runnable again) {
        HBox line = new HBox(10, app.pill("Open full screen: " + (fullAtStart() ? "on" : "off"), () -> { own.edit().putBoolean("fullAtStart", !fullAtStart()).apply(); app.stage.setFullScreen(fullAtStart()); again.run(); }));
        into.getChildren().addAll(text("On this computer", "h2"), text("Full screen looks and moves like a TV: arrow keys, a remote or a game controller. F11 switches at any time. Your apps and games are under Apps.", "dim"), line);
        if (PcApps.installed()) app.io.execute(() -> {
            boolean on = PcApps.startsWithComputer();
            Platform.runLater(() -> line.getChildren().add(app.pill("Start with the computer: " + (on ? "on" : "off"), () -> app.io.execute(() -> {
                String problem = null;
                try { PcApps.startWithComputer(!on); } catch (Exception e) { problem = String.valueOf(e.getMessage()); }
                final String told = problem;
                Platform.runLater(() -> { if (told != null) app.notice("That didn't work", told); again.run(); });
            }))));
        });
        line.getChildren().add(app.pill("Power", this::power));
        line.getChildren().add(app.pill("Size of my apps: " + Prefs.APP_SIZES[size()] + "%", () -> { own.edit().putInt("appSize", (size() + 1) % Prefs.APP_SIZES.length).apply(); again.run(); }));
    }

    // ------------------------------------------------------------------ controllers

    private ControllerManager pads;
    private long next;
    private KeyCode held;

    private void controllers() {
        try {
            pads = new ControllerManager();
            pads.initSDLGamepad();
        } catch (Throwable none) { pads = null; return; }
        Timeline t = new Timeline(new KeyFrame(Duration.millis(33), e -> {
            try { pads(); } catch (Throwable gone) { pads = null; ((Animation) e.getSource()).stop(); }
        }));
        t.setCycleCount(Animation.INDEFINITE);
        t.play();
    }

    /** Buttons as a TV remote's: the cross and the stick move, A is OK, B is Back, X is the menu, the shoulders change tab. */
    private void pads() {
        pads.update();
        KeyCode want = null;
        for (int i = 0; i < pads.getNumControllers(); i++) {
            ControllerState s = pads.getState(i);
            if (!s.isConnected) continue;
            if (!app.stage.isFocused()) return;
            if (s.dpadUp || s.leftStickY > 0.6) want = KeyCode.UP;
            else if (s.dpadDown || s.leftStickY < -0.6) want = KeyCode.DOWN;
            else if (s.dpadLeft || s.leftStickX < -0.6) want = KeyCode.LEFT;
            else if (s.dpadRight || s.leftStickX > 0.6) want = KeyCode.RIGHT;
            if (s.aJustPressed) press(KeyCode.ENTER);
            if (s.bJustPressed) press(KeyCode.ESCAPE);
            if (s.xJustPressed) press(KeyCode.CONTEXT_MENU);
            if (s.lbJustPressed) app.nextTab(-1);
            if (s.rbJustPressed) app.nextTab(1);
        }
        long now = System.currentTimeMillis();
        if (want == null) { held = null; return; }
        if (want != held) { held = want; next = now + 380; press(want); }
        else if (now >= next) { next = now + 110; press(want); }
    }

    private void press(KeyCode code) {
        Node at = app.stage.getScene().getFocusOwner();
        for (javafx.event.EventType<KeyEvent> type : java.util.Arrays.asList(KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED))
            Event.fireEvent(at != null ? at : app.stage.getScene(), new KeyEvent(type, "", "", code, false, false, false, false));
    }
}
