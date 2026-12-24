package com.zgenmedia.tvhome;

import java.util.List;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.image.ImageView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/** Actor and studio pages, and the small cards that open them. What is known comes from the code the TV app uses. */
final class DesktopPeople {
    private final DesktopApp app;
    private final People people;
    private final Studios studios;

    DesktopPeople(DesktopApp app) {
        this.app = app;
        people = new People(app.ctx);
        studios = new Studios(app.ctx);
    }

    Button card(Library.Person p) {
        Label name = new Label(p.name);
        name.setMaxWidth(112);
        Label role = new Label(p.role == null ? "" : p.role);
        role.getStyleClass().add("dim");
        role.setMaxWidth(112);
        VBox box = new VBox(6, DesktopSources.face(app, p.name, p.photo, 104), name);
        if (!role.getText().isEmpty()) box.getChildren().add(role);
        box.setAlignment(Pos.TOP_CENTER);
        return small(box, () -> open(p));
    }

    Button card(Library.Company c) {
        VBox box = new VBox(6, logo(c, 150, 84));
        box.setAlignment(Pos.CENTER);
        return small(box, () -> app.push(page(c)));
    }

    private Button small(Node inside, Runnable act) {
        Button b = DesktopApp.watchFocus(new Button());
        b.setGraphic(inside);
        b.getStyleClass().add("card");
        b.setOnAction(e -> act.run());
        return b;
    }

    private StackPane logo(Library.Company c, double w, double h) {
        Label name = DesktopApp.text(c.name, null);
        name.setStyle("-fx-text-fill: #10131a; -fx-font-weight: bold;");
        name.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        StackPane box = new StackPane(name);
        box.getStyleClass().add("logo");
        box.setMinSize(w, h);
        box.setMaxSize(w, h);
        if (c.logo != null && !c.logo.isEmpty()) {
            ImageView iv = new ImageView();
            iv.setPreserveRatio(true);
            iv.setFitWidth(w - 28);
            iv.setFitHeight(h - 24);
            iv.imageProperty().addListener((o, was, is) -> { if (is != null) box.getChildren().setAll(iv); });
            app.images.load(iv, c.logo, w * 2, h * 2);
        }
        return box;
    }

    /** Someone from a cast list may come without an id; they are looked up by name first. */
    void open(Library.Person p) {
        if (p.id != null && !p.id.isEmpty()) { app.push(page(p)); return; }
        app.io.execute(() -> {
            Library.Person found = null;
            try { found = people.find(p.name); } catch (Exception ignored) { /* said below */ }
            final Library.Person who = found;
            Platform.runLater(() -> {
                if (who == null) { app.notice(p.name, "There is no page for them in the catalog yet."); return; }
                if (who.photo == null || who.photo.isEmpty()) who.photo = p.photo;
                app.push(page(who));
            });
        });
    }

    private Node page(Library.Person p) {
        VBox column = new VBox(), words = new VBox(10);
        Label born = DesktopApp.text("", "dim"), about = DesktopApp.text("", "dim"), text = DesktopApp.text("", null);
        text.setMaxWidth(820);
        HBox acts = new HBox(10, save(() -> app.library.has(p), on -> { if (on) app.library.add(p); else app.library.remove(p); }));
        words.getChildren().addAll(DesktopApp.text(p.name, "h1"), about, born, acts, text);
        HBox head = new HBox(28, DesktopSources.face(app, p.name, p.photo, 190), words);
        head.setPadding(new Insets(28, 28, 18, 28));
        Label title = DesktopApp.text("Filmography", "h2"), wait = DesktopApp.text("Looking up what they have been in…", "dim");
        title.setPadding(new Insets(8, 28, 0, 28));
        wait.setPadding(new Insets(6, 28, 0, 28));
        FlowPane grid = app.grid();
        column.getChildren().addAll(head, title, wait, grid);
        app.io.execute(() -> {
            People.Profile got = people.cached(p);
            if (got == null || people.stale(p)) try { got = people.load(p); } catch (Exception e) { /* what was kept is shown */ }
            final People.Profile known = got;
            Platform.runLater(() -> {
                if (known == null) { wait.setText("The catalog didn't answer. Try again in a moment."); return; }
                about.setText(known.about);
                born.setText(DesktopApp.join(known.born.isEmpty() ? "" : "Born " + known.born, known.died.isEmpty() ? "" : "Died " + known.died, known.place));
                text.setText(known.text);
                fill(title, "Filmography", wait, grid, known.credits);
            });
        });
        return app.scroller(column);
    }

    private Node page(Library.Company c) {
        VBox column = new VBox(), words = new VBox(10);
        words.getChildren().addAll(DesktopApp.text(c.name, "h1"), DesktopApp.text(Studios.NETWORK.equals(c.kind) ? "Network" : "Studio", "dim"),
                new HBox(10, save(() -> app.library.has(c), on -> { if (on) app.library.add(c); else app.library.remove(c); })));
        HBox head = new HBox(28, logo(c, 230, 130), words);
        head.setAlignment(Pos.CENTER_LEFT);
        head.setPadding(new Insets(28, 28, 18, 28));
        Label title = DesktopApp.text("What they made", "h2"), wait = DesktopApp.text("Looking up what they made…", "dim");
        title.setPadding(new Insets(8, 28, 0, 28));
        wait.setPadding(new Insets(6, 28, 0, 28));
        FlowPane grid = app.grid();
        column.getChildren().addAll(head, title, wait, grid);
        app.io.execute(() -> {
            List<MediaItem> got = studios.cached(c);
            if (got == null || studios.stale(c)) try { got = studios.titles(c); } catch (Exception e) { /* what was kept is shown */ }
            final List<MediaItem> made = got;
            Platform.runLater(() -> {
                if (made == null) wait.setText("The catalog didn't answer. Try again in a moment.");
                else fill(title, "What they made", wait, grid, made);
            });
        });
        return app.scroller(column);
    }

    private void fill(Label title, String name, Label wait, FlowPane grid, List<MediaItem> items) {
        title.setText(name + "  ·  " + items.size());
        wait.setText(items.isEmpty() ? "Nothing listed yet." : "");
        wait.setManaged(items.isEmpty());
        int n = 0;
        for (MediaItem m : items) if (n++ < 200) grid.getChildren().add(app.card(m, app.posterWidth()));
    }

    private Button save(java.util.function.BooleanSupplier has, java.util.function.Consumer<Boolean> set) {
        Button b = app.pill("", null);
        Runnable label = () -> { b.setText(has.getAsBoolean() ? "✓  Saved" : "Save"); b.getStyleClass().remove("primary"); if (has.getAsBoolean()) b.getStyleClass().add("primary"); };
        b.setOnAction(e -> { set.accept(!has.getAsBoolean()); label.run(); });
        label.run();
        return b;
    }

    /** Who is in a title and who made it, as two rows on its page. Quiet when nothing is known. */
    void credits(MediaItem m, VBox into) {
        if (m.id == null || !m.id.matches("tt\\d+")) return;
        app.io.execute(() -> {
            List<Library.Person> found = people.cachedCast(m.id);
            if (found == null || people.castStale(m.id)) try { found = people.cast(m.id, m.isShow()); } catch (Exception ignored) { /* the names above are enough */ }
            final List<Library.Person> cast = found;
            if (cast != null && !cast.isEmpty()) Platform.runLater(() -> into.getChildren().add(0, strip("Cast", cast.stream().limit(24).map(this::card).toArray(Button[]::new))));
            List<Library.Company> behind = null;
            try { behind = Studios.behind(m.id); } catch (Exception ignored) { /* left out */ }
            final List<Library.Company> made = behind;
            if (made != null && !made.isEmpty()) Platform.runLater(() -> into.getChildren().add(strip("Studios and networks", made.stream().limit(12).map(this::card).toArray(Button[]::new))));
        });
    }

    Node strip(String title, Button... cards) {
        HBox line = new HBox(10, cards);
        return new VBox(8, DesktopApp.text(title, "h2"), app.across(line));
    }
}
