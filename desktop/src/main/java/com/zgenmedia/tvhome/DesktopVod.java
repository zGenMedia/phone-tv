package com.zgenmedia.tvhome;

import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The movies, or the shows, that come with the viewer's playlists: categories down the left, posters beside them. */
final class DesktopVod extends BorderPane {
    private static final int[] SORTS = {R.string.vod_sort_listed, R.string.sort_newest, R.string.sort_rating, R.string.sort_title};
    private static final Set<String> opened = new HashSet<>();

    private final DesktopApp app;
    private final DesktopLive live;
    private final boolean show;
    private final Vod vod;
    private final android.content.SharedPreferences own;
    private final ListView<Vod.Shelf> shelves = new ListView<>();
    private final TextField find = new TextField();
    private final FlowPane grid;
    private final ScrollPane down;
    private final Label none = DesktopApp.text("", "dim");
    private List<Vod.Entry> current = new ArrayList<>();
    private String group = "";
    private int drawn, asked, sort;
    private boolean filling;

    DesktopVod(DesktopApp app, DesktopLive live, boolean show) {
        this.app = app;
        this.live = live;
        this.show = show;
        grid = app.grid();
        vod = Vod.of(app.ctx);
        own = app.ctx.getSharedPreferences("home", 0);
        group = own.getString("vodGroup" + show, "");
        sort = own.getInt("vodSort", 0);
        setPadding(new Insets(14, 0, 0, 28));

        find.setPromptText(app.ctx.getString(show ? R.string.vod_search_shows : R.string.vod_search_movies));
        find.getStyleClass().add("field");
        find.setPrefWidth(300);
        PauseTransition typed = new PauseTransition(Duration.millis(250));
        typed.setOnFinished(e -> fill());
        find.textProperty().addListener((o, was, is) -> { if (!filling) typed.playFromStart(); });
        Button order = app.pill(app.ctx.getString(SORTS[sort]), null);
        order.setOnAction(e -> { sort = (sort + 1) % SORTS.length; own.edit().putInt("vodSort", sort).apply(); order.setText(app.ctx.getString(SORTS[sort])); fill(); });
        HBox top = new HBox(12, app.pill("Back to the channels", () -> app.go("Live TV")), DesktopApp.text(app.ctx.getString(show ? R.string.only_shows : R.string.only_movies), "h2"), find, order);
        for (Node n : top.getChildren()) if (n instanceof Region && n != find) ((Region) n).setMinWidth(Region.USE_PREF_SIZE);
        top.setAlignment(Pos.CENTER_LEFT);
        top.setPadding(new Insets(0, 0, 12, 0));
        setTop(top);

        shelves.getStyleClass().add("shelves");
        shelves.setPrefWidth(260);
        shelves.setMinWidth(200);
        shelves.setCellFactory(v -> new Cell());
        shelves.getSelectionModel().selectedItemProperty().addListener((o, was, is) -> { if (is != null && !filling) pick(is, was); });
        setLeft(shelves);

        grid.setPadding(new Insets(4, 24, 28, 18));
        down = app.scroller(grid);
        down.vvalueProperty().addListener((o, was, is) -> more());
        down.viewportBoundsProperty().addListener((o, was, is) -> Platform.runLater(this::more));
        none.setPadding(new Insets(12, 24, 0, 18));
        setCenter(none);
        none.setText(app.ctx.getString(R.string.vod_reading));
        BorderPane.setAlignment(none, Pos.TOP_LEFT);
        read();
    }

    /** Right goes in among the posters and Left comes back out. Up and Down pass by what is locked, which opens with a click. */
    boolean arrow(KeyCode way, Node at) {
        if (at == shelves && way == KeyCode.RIGHT) {
            if (!grid.getChildren().isEmpty() && getCenter() == down) grid.getChildren().get(0).requestFocus();
            return true;
        }
        if (at == shelves && (way == KeyCode.UP || way == KeyCode.DOWN)) {
            int by = way == KeyCode.DOWN ? 1 : -1, from = shelves.getSelectionModel().getSelectedIndex(), to = from + by;
            while (to >= 0 && to < shelves.getItems().size() && shut(shelves.getItems().get(to))) to += by;
            if (from < 0) return false;
            if (to < 0) { find.requestFocus(); return true; }
            if (to < shelves.getItems().size()) { shelves.getSelectionModel().select(to); shelves.getFocusModel().focus(to); shelves.scrollTo(Math.max(0, to - 3)); }
            return true;
        }
        if (way == KeyCode.LEFT && at != null && at.getParent() == grid && at.getLayoutX() <= grid.getPadding().getLeft() + 4) { shelves.requestFocus(); return true; }
        if (way == KeyCode.DOWN && at == find) { shelves.requestFocus(); return true; }
        return false;
    }

    void start() { shelves.requestFocus(); }

    private void read() {
        app.io.execute(() -> {
            final List<Vod.Shelf> got = vod.shelves(show);
            Platform.runLater(() -> {
                filling = true;
                shelves.getItems().setAll(got);
                Vod.Shelf on = null;
                for (Vod.Shelf s : got) if (s.name.equals(group) && !shut(s)) on = s;
                if (on == null) for (Vod.Shelf s : got) if (!shut(s)) { on = s; break; }
                group = on == null ? "" : on.name;
                if (on != null) { shelves.getSelectionModel().select(on); shelves.scrollTo(on); }
                filling = false;
                fill();
                shelves.requestFocus();
            });
        });
    }

    private boolean shut(Vod.Shelf s) { return s.locked && !opened.contains(s.name); }

    private void pick(Vod.Shelf s, Vod.Shelf was) {
        if (shut(s)) {
            Platform.runLater(() -> {
                filling = true;
                if (was != null) shelves.getSelectionModel().select(was); else shelves.getSelectionModel().clearSelection();
                filling = false;
                live.askPin(() -> { opened.add(s.name); group = s.name; shelves.refresh(); shelves.getSelectionModel().select(s); });
            });
            return;
        }
        group = s.name;
        if (!s.locked) own.edit().putString("vodGroup" + show, group).apply();
        if (!find.getText().isEmpty()) { filling = true; find.clear(); filling = false; }
        fill();
    }

    private void fill() {
        final int ticket = ++asked;
        final String q = find.getText().trim(), g = group;
        final int by = sort;
        app.io.execute(() -> {
            final List<Vod.Entry> got = q.isEmpty() ? vod.titles(show, g) : vod.search(show, q, 240);
            if (q.isEmpty()) Vod.order(got, by);
            Platform.runLater(() -> {
                if (ticket != asked) return;
                current = got;
                drawn = 0;
                grid.getChildren().clear();
                none.setText(app.ctx.getString(q.isEmpty() ? R.string.vod_empty : R.string.vod_none));
                setCenter(got.isEmpty() ? none : down);
                down.setVvalue(0);
                more();
            });
        });
    }

    /** The next posters, when the end of what is drawn comes near. */
    private void more() {
        double seen = down.getViewportBounds().getHeight(), all = grid.getHeight();
        if (drawn >= current.size() || drawn > 0 && all - seen - down.getVvalue() * Math.max(0, all - seen) > 900) return;
        int upTo = Math.min(current.size(), drawn + 48);
        for (; drawn < upTo; drawn++) grid.getChildren().add(card(app, current.get(drawn)));
    }

    /** A poster from the provider's list. Its page is the one it has everywhere else, when the catalog knows it. */
    static Button card(DesktopApp app, Vod.Entry e) {
        Button b = app.card(e.item(), app.posterWidth());
        final boolean[] busy = {false};
        b.setOnAction(x -> {
            if (busy[0]) return; // pressed twice
            busy[0] = true;
            app.io.execute(() -> {
                final MediaItem m = Vod.of(app.ctx).page(e);
                Platform.runLater(() -> { busy[0] = false; app.push(app.details(m)); });
            });
        });
        return b;
    }

    private final class Cell extends ListCell<Vod.Shelf> {
        private final Label name = new Label(), count = DesktopApp.text("", "dim");
        private final HBox line = new HBox(8, name, count);

        Cell() {
            HBox.setHgrow(name, Priority.ALWAYS);
            name.setMaxWidth(Double.MAX_VALUE);
            name.setMinWidth(0);
            count.setMinWidth(Region.USE_PREF_SIZE);
            line.setAlignment(Pos.CENTER_LEFT);
            setPrefWidth(0);
            setOnContextMenuRequested(e -> {
                final Vod.Shelf s = getItem();
                if (s == null) return;
                final Iptv tv = Iptv.of(app.ctx);
                MenuItem hide = new MenuItem(app.ctx.getString(R.string.live_hide_group)), lock = new MenuItem(app.ctx.getString(s.locked ? R.string.live_unlock : R.string.live_lock));
                hide.setOnAction(x -> { tv.hideGroup(Vod.HIDE + s.name, true); vod.lockChanged(); read(); });
                lock.setOnAction(x -> live.askPin(() -> { tv.lock(s.name, !s.locked); vod.lockChanged(); read(); }));
                new ContextMenu(hide, lock).show(this, e.getScreenX(), e.getScreenY());
            });
        }

        @Override protected void updateItem(Vod.Shelf s, boolean empty) {
            super.updateItem(s, empty);
            setGraphic(empty || s == null ? null : line);
            if (empty || s == null) return;
            name.setText(s.name);
            count.setText(shut(s) ? "Locked" : String.format("%,d", s.count));
        }
    }
}
