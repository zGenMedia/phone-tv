package com.zgenmedia.tvhome;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import javafx.animation.FadeTransition;
import javafx.animation.Animation;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.effect.GaussianBlur;
import javafx.scene.image.ImageView;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.RowConstraints;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;

/**
 * Where to play a title from: its art over the whole page with the logo in the open on the
 * left, and down the right one frosted panel with a chip for every add-on that was asked and
 * a card for every source. The same page the TV app and the web version have.
 */
final class DesktopSources extends StackPane {
    private static final String[] HUES = {"#e08a3c", "#5b8def", "#3bb59a", "#e0607e", "#d9a441", "#8f6fe8", "#4fb0d8", "#7bb661"};

    private final DesktopApp app;
    private final Consumer<Addons.Stream> play;
    private final HBox chips = new HBox(8);
    private final VBox list = new VBox(10);
    private final List<Addons.Addon> asked = new ArrayList<>();
    private List<Addons.Stream> streams;
    private Set<String> waiting = new HashSet<>();
    private boolean done;
    private String only;

    DesktopSources(DesktopApp app, MediaItem m, String under, String type, String id, Node where, Consumer<Addons.Stream> play) {
        this.app = app;
        this.play = play;
        for (Addons.Addon a : app.addons.askable()) if (a.serves("stream", type, id)) { asked.add(a); waiting.add(a.name); }
        setMinSize(0, 0);

        ImageView art = new ImageView(), glass = new ImageView();
        app.images.load(art, m.backdrop(1280), 1280, 720);
        app.images.load(glass, m.backdrop(1280), 1280, 720);
        cover(art, this);
        Region shade = new Region();
        shade.setStyle("-fx-background-color: linear-gradient(to right, rgba(11,13,18,0.74) 0%, rgba(11,13,18,0.46) 42%, rgba(11,13,18,0.5) 100%);");

        VBox side = new VBox(12);
        side.setAlignment(Pos.CENTER);
        side.setPadding(new Insets(20, 34, 50, 34));
        Label name = DesktopApp.text(m.title, "h1");
        name.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        name.setAlignment(Pos.CENTER);
        StackPane mark = new StackPane(name);
        String logoUrl = m.logo() != null ? m.logo() : m.id != null && m.id.startsWith("tt") ? "https://images.metahub.space/logo/medium/" + m.id + "/img" : null;
        ImageView logo = new ImageView();
        logo.setPreserveRatio(true);
        logo.setFitHeight(150);
        logo.fitWidthProperty().bind(javafx.beans.binding.Bindings.min(420, side.widthProperty().subtract(68)));
        logo.imageProperty().addListener((o, was, is) -> { if (is != null) mark.getChildren().setAll(logo); });
        if (logoUrl != null) app.images.load(logo, logoUrl, 500, 200);
        side.getChildren().add(mark);
        if (under != null) { Label ep = DesktopApp.text(under, null); ep.getStyleClass().add("epname"); side.getChildren().add(ep); }
        Label meta = DesktopApp.text(DesktopApp.join(m.year, m.genres, m.rating == null || m.rating.isEmpty() ? "" : "IMDb " + m.rating), null);
        side.getChildren().add(meta);
        if (m.summary != null && !m.summary.isEmpty() && under == null) {
            Label plot = DesktopApp.text(m.summary, "dim");
            plot.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
            plot.setMaxWidth(420);
            plot.setMaxHeight(88);
            side.getChildren().add(plot);
        }
        side.getChildren().add(where);

        chips.setPadding(new Insets(16, 18, 10, 18));
        chips.setAlignment(Pos.CENTER_LEFT);
        ScrollPane strip = new ScrollPane(chips);
        strip.setFocusTraversable(false);
        strip.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        strip.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        strip.setMinHeight(66);
        strip.addEventFilter(ScrollEvent.SCROLL, e -> { // the wheel runs the chips along, since they go only one way
            double over = chips.getWidth() - strip.getViewportBounds().getWidth();
            if (over > 0) strip.setHvalue(Math.max(0, Math.min(1, strip.getHvalue() - (e.getDeltaY() + e.getDeltaX()) / over)));
            e.consume();
        });
        list.setPadding(new Insets(4, 18, 18, 18));
        ScrollPane down = app.scroller(list);
        down.getStyleClass().add("quietbar");
        VBox.setVgrow(down, Priority.ALWAYS);
        VBox inside = new VBox(strip, down);
        inside.getStyleClass().add("glass");
        StackPane panel = new StackPane();
        cover(glass, panel);
        glass.setEffect(new GaussianBlur(60));
        Rectangle round = new Rectangle();
        round.setArcWidth(52);
        round.setArcHeight(52);
        round.widthProperty().bind(panel.widthProperty());
        round.heightProperty().bind(panel.heightProperty());
        panel.setClip(round);
        panel.setMinSize(0, 0);
        panel.getChildren().addAll(glass, inside);

        GridPane split = new GridPane();
        ColumnConstraints left = new ColumnConstraints(), right = new ColumnConstraints();
        left.setPercentWidth(40);
        right.setPercentWidth(60);
        RowConstraints row = new RowConstraints();
        row.setPercentHeight(100);
        split.getColumnConstraints().addAll(left, right);
        split.getRowConstraints().add(row);
        split.add(side, 0, 0);
        split.add(panel, 1, 0);
        GridPane.setMargin(panel, new Insets(6, 18, 18, 0));
        getChildren().addAll(art, shade, split);
        fill();
    }

    /** A picture that always covers its box, cut evenly at the edges, without pushing the box wider. */
    private static void cover(ImageView v, StackPane box) {
        v.setManaged(false);
        Runnable fit = () -> {
            double w = box.getWidth(), h = box.getHeight();
            if (v.getImage() == null || w < 1 || h < 1) return;
            double iw = v.getImage().getWidth(), ih = v.getImage().getHeight(), k = Math.max(w / iw, h / ih);
            v.setViewport(new Rectangle2D((iw - w / k) / 2, (ih - h / k) / 2, w / k, h / k));
            v.setFitWidth(w);
            v.setFitHeight(h);
        };
        box.widthProperty().addListener((o, a, b) -> fit.run());
        box.heightProperty().addListener((o, a, b) -> fit.run());
        v.imageProperty().addListener((o, a, b) -> fit.run());
    }

    /** More have answered. The keyboard stays on the source it was on. */
    void answered(List<Addons.Stream> soFar, boolean all, Set<String> still) {
        boolean first = streams == null || streams.isEmpty();
        Node on = getScene() == null ? null : getScene().getFocusOwner();
        Object held = on == null ? null : on.getUserData();
        streams = soFar;
        done = all;
        waiting = still;
        fill();
        if (streams.isEmpty()) return;
        Node to = null;
        for (Node n : list.getChildren()) if (n.isFocusTraversable() && (to == null || (held != null && held == n.getUserData()))) to = n;
        if (to != null && (first || held instanceof Addons.Stream)) to.requestFocus();
    }

    private void fill() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, String> logos = new LinkedHashMap<>();
        for (Addons.Addon a : asked) { counts.put(a.name, 0); logos.put(a.name, a.logo); }
        int total = 0;
        if (streams != null) for (Addons.Stream s : streams) { counts.merge(s.addon, 1, Integer::sum); total++; }
        chips.getChildren().clear();
        chips.getChildren().add(chip(null, "All", null, total, !done && total == 0));
        counts.forEach((n, c) -> chips.getChildren().add(chip(n, n, logos.get(n), c, waiting.contains(n) && c == 0)));

        list.getChildren().clear();
        if (streams != null) for (Addons.Stream s : streams) if (only == null || only.equals(s.addon)) list.getChildren().add(card(s));
        if (!done) for (int i = list.getChildren().isEmpty() ? 0 : 3; i < 4; i++) list.getChildren().add(bone());
        else if (list.getChildren().isEmpty()) list.getChildren().add(DesktopApp.text("Your add-ons have nothing for this one.", "dim"));
    }

    private Button chip(String key, String label, String logo, int count, boolean thinking) {
        Label n = new Label(thinking ? "…" : count == 0 && key != null ? "Nothing" : String.valueOf(count));
        n.getStyleClass().add(count > 0 ? "count" : "dim");
        HBox in = new HBox(8);
        in.setAlignment(Pos.CENTER_LEFT);
        if (key != null) in.getChildren().add(face(app, label, logo, 26));
        in.getChildren().addAll(new Label(label), n);
        Button b = DesktopApp.watchFocus(new Button());
        b.setGraphic(in);
        b.getStyleClass().addAll("chip", "who");
        if (key == null ? only == null : key.equals(only)) b.getStyleClass().add("on");
        b.setDisable(key != null && count == 0 && !thinking);
        b.setOnAction(e -> {
            only = key;
            fill();
            for (Node c : chips.getChildren()) if (c.getStyleClass().contains("on")) c.requestFocus();
        });
        return b;
    }

    /** A picture in a circle, or the first letter on a colour of its own untill there is one. */
    static StackPane face(DesktopApp app, String name, String url, double size) {
        int h = 0;
        for (int i = 0; name != null && i < name.length(); i++) h = (h * 31 + name.charAt(i)) % 8;
        Label letter = new Label(name == null || name.isEmpty() ? "" : name.trim().substring(0, 1).toUpperCase(java.util.Locale.ROOT));
        letter.setStyle("-fx-font-weight: bold; -fx-text-fill: white; -fx-font-size: " + (int) (size * 0.45) + "px;");
        StackPane f = new StackPane(letter);
        f.setMinSize(size, size);
        f.setMaxSize(size, size);
        f.setStyle("-fx-background-radius: 999; -fx-background-color: " + HUES[h] + ";");
        if (url != null && url.startsWith("http")) {
            ImageView iv = new ImageView();
            iv.setClip(new Circle(size / 2, size / 2, size / 2));
            iv.imageProperty().addListener((o, was, is) -> {
                if (is == null) return;
                double w = is.getWidth(), t = is.getHeight(), side = Math.min(w, t);
                iv.setViewport(new Rectangle2D((w - side) / 2, (t - side) * 0.15, side, side)); // a face sits near the top of its photo
                iv.setFitWidth(size);
                iv.setFitHeight(size);
                f.getChildren().setAll(iv);
            });
            app.images.load(iv, url, size * 2, size * 2);
        }
        return f;
    }

    private Node card(Addons.Stream s) {
        SourceLabel facts = SourceLabel.of(s);
        String q = facts.quality.replace("p", "");
        Label tile = new Label(q.isEmpty() ? "▶" : q);
        tile.getStyleClass().addAll("quality", "q" + (q.isEmpty() ? "x" : q));
        VBox words = new VBox(5);
        HBox.setHgrow(words, Priority.ALWAYS);
        words.setMinWidth(0);
        Label name = DesktopApp.text(facts.name, null);
        name.setStyle("-fx-font-weight: bold;");
        name.setWrapText(false); // a wrapped line in a button is measured at no width at all, and comes out a page tall
        words.getChildren().add(name);
        HBox tags = new HBox(6);
        for (String x : facts.extras) { Label t = new Label(x); t.getStyleClass().addAll("tag", x.startsWith("Dolby V") ? "dv" : x.equals("HDR") ? "hdr" : x.equals("Atmos") ? "atmos" : "plain"); tags.getChildren().add(t); }
        long size = s.size > 0 ? s.size : facts.size;
        if (size > 0) { Label t = new Label(Addons.sizeLabel(size)); t.getStyleClass().addAll("tag", "plain"); tags.getChildren().add(t); }
        if (!tags.getChildren().isEmpty()) words.getChildren().add(tags);
        Label from = DesktopApp.text(DesktopApp.join(s.addon, facts.more), "dim");
        from.setWrapText(false);
        words.getChildren().add(from);
        String why = s.playable() ? null : s.infoHash != null ? (Debrid.signedIn(app.prefs).isEmpty() ? "Torrent: needs a download service, see Settings" : null)
                : s.ytId != null ? "Opens in YouTube" : s.externalUrl != null ? "Opens a web page" : null;
        if (why != null) { Label w = DesktopApp.text(why, "dim"); w.setWrapText(false); words.getChildren().add(w); }
        Label go = new Label(s.playable() || s.infoHash != null ? "▶" : "↗");
        go.getStyleClass().add("go");
        HBox line = new HBox(14, tile, words, go);
        line.setAlignment(Pos.CENTER_LEFT);
        Button b = DesktopApp.watchFocus(new Button());
        b.setGraphic(line);
        b.setMaxWidth(Double.MAX_VALUE);
        line.prefWidthProperty().bind(b.widthProperty().subtract(36));
        b.getStyleClass().addAll("rowline", "source");
        b.setUserData(s);
        b.setOnAction(e -> play.accept(s));
        return b;
    }

    /** Holds the place of a source that is still being asked for. */
    private static Node bone() {
        Region tile = new Region(), line = new Region();
        tile.getStyleClass().add("bonetile");
        line.getStyleClass().add("boneline");
        HBox b = new HBox(14, tile, line);
        b.setAlignment(Pos.CENTER_LEFT);
        b.getStyleClass().add("bone");
        FadeTransition f = new FadeTransition(Duration.millis(800), b);
        f.setFromValue(1);
        f.setToValue(0.45);
        f.setAutoReverse(true);
        f.setCycleCount(Animation.INDEFINITE);
        b.sceneProperty().addListener((o, was, is) -> { if (is == null) f.stop(); else f.play(); });
        return b;
    }
}
