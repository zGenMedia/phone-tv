package com.zgenmedia.tvhome;

import java.io.IOException;

import org.json.JSONException;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/** The optional account on a computer: signing in and out, and keeping the list and history in step. */
final class DesktopAccount {
    private final DesktopApp app;
    private final Account account;
    private boolean busy;
    private String sent = "";
    private long tried;

    DesktopAccount(DesktopApp app) {
        this.app = app;
        account = Account.of(app.ctx);
        // Looked at every half minute: a change here goes up, and every five minutes what others changed comes down.
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(30), e -> {
            if (account.signedIn() && (System.currentTimeMillis() - tried > 5 * 60_000L || !here().equals(sent))) sync(null);
        }));
        t.setCycleCount(Animation.INDEFINITE);
        t.play();
        sync(null);
    }

    private String here() { return Integer.toHexString(app.addons.exportList().toString().hashCode()) + Integer.toHexString(app.library.export().hashCode()) + Integer.toHexString(Progress.of(app.ctx).export().hashCode()) + app.live.mark(); }

    /** @param say where to put how it went, or null to stay quiet */
    void sync(Label say) {
        if (!account.signedIn() || busy) return;
        Progress progress = Progress.of(app.ctx);
        final Iptv tv = Iptv.of(app.ctx);
        if (account.listIsSomeoneElses()) {
            if (app.library.isEmpty() && progress.isEmpty() && app.addons.all().isEmpty() && !tv.any()) account.listIsOurs();
            else {
                if (say != null) app.notice("Whose setup is this?", "This computer has a Library, add-ons or playlists from another account. They haven't been added to " + account.name() + ". Using only yours takes them off this computer.",
                        "Use only mine", (Runnable) () -> { app.library.startOver(); progress.startOver(); for (Addons.Addon one : new java.util.ArrayList<>(app.addons.all())) app.addons.remove(one); for (Iptv.Source list : tv.sources()) tv.remove(list.id); account.listIsOurs(); sync(say); },
                        "Put them together", (Runnable) () -> { app.library.forgetRemovals(); progress.forgetRemovals(); account.listIsOurs(); sync(say); });
                return;
            }
        }
        if (account.firstTime()) { app.library.forgetRemovals(); progress.forgetRemovals(); }
        if (say != null) account.agree();
        busy = true;
        tried = System.currentTimeMillis();
        if (say != null) say.setText("One moment…");
        app.io.execute(() -> {
            String problem = null;
            try {
                String before = app.live.mark();
                account.sync(app.ctx, app.prefs, new Account.Playlists() {
                    @Override public org.json.JSONArray all() { return tv.exportKept(); }
                    @Override public void add(org.json.JSONObject o) { tv.add(Iptv.Source.of(o)); }
                    @Override public void remove(org.json.JSONObject o) { tv.remove(o.optString("id")); }
                }, BuildConfig.VERSION_NAME, DesktopAccount::onScreen);
                onScreen(() -> { sent = here(); if (!before.equals(app.live.mark())) app.live.changed(); });
            } catch (Account.Refused e) {
                problem = e.status == 400 || e.status == 401 || e.status == 403 ? "This computer was signed out of the account. Sign in again to carry on." : "The account couldn't be reached: " + e.getMessage();
            } catch (Exception e) { problem = "The account couldn't be reached: " + e.getMessage(); }
            final String told = problem;
            Platform.runLater(() -> {
                busy = false;
                if (say != null) say.setText(told == null ? "Your account is up to date." : told);
            });
        });
    }

    /** The history is only touched on the screen's own thread. */
    private static void onScreen(Account.Work w) throws Exception {
        java.util.concurrent.FutureTask<Void> t = new java.util.concurrent.FutureTask<>(() -> { w.run(); return null; });
        Platform.runLater(t);
        t.get(20, java.util.concurrent.TimeUnit.SECONDS);
    }

    /** The part of Settings about the account. */
    void section(VBox into, Runnable again) {
        into.getChildren().add(DesktopApp.text("Account", "h2"));
        if (account.signedIn()) {
            Label say = DesktopApp.text("Signed in as " + account.name() + ". Your Library, history, Continue watching, add-ons and Live TV playlists are kept in step with your other devices.", "dim");
            into.getChildren().addAll(say, new HBox(10, app.primary("Sync now", () -> sync(say)),
                    app.pill("Sign out", () -> app.io.execute(() -> { account.signOut(); Platform.runLater(again); })),
                    app.pill("Delete my account", () -> app.notice("Delete your account?", "This removes your account and the Library, history, add-on links and playlists kept with it, for good. What is on this computer stays as it is.",
                            "Delete it", (Runnable) () -> app.io.execute(() -> {
                                String problem = null;
                                try { account.delete(); } catch (Exception e) { problem = e.getMessage(); }
                                final String told = problem;
                                Platform.runLater(() -> { if (told != null) app.notice("That didn't work", told); again.run(); });
                            })))));
            return;
        }
        into.getChildren().addAll(DesktopApp.text("Optional. Sign in and your Library (saved titles, actors and studios), watch history, Continue watching, add-ons and Live TV playlists (with their logins) follow you to your other devices. Which add-ons are on or off, and how each device looks, stay where they are.", "dim"),
                new HBox(10, app.primary("Sign in with Google", () -> byBrowser(again)), app.pill("Sign in with a username", () -> form(false, "", again)), app.pill("Create an account", () -> form(true, "", again))));
    }

    /** The browser signs in, on a page that already knows this computer's code, and this app follows. */
    private void byBrowser(Runnable again) {
        app.io.execute(() -> {
            final Account.Link link;
            try { link = account.startLink(); }
            catch (Exception e) { Platform.runLater(() -> app.notice("That didn't work", "The account couldn't be reached: " + e.getMessage())); return; }
            final boolean[] open = {true};
            Platform.runLater(() -> {
                app.getHostServices().showDocument(link.page());
                Label code = DesktopApp.text(link.code.substring(0, 4) + " " + link.code.substring(4), "h1");
                StackPane shade = app.sheet(DesktopApp.text("Sign in in your browser", "h2"),
                        DesktopApp.text("A page has opened in your browser. Sign in there, and this app follows on its own. The page should show this code:", "dim"), code);
                shade.parentProperty().addListener((o, was, is) -> { if (is == null) open[0] = false; });
                app.io.execute(() -> {
                    long until = System.currentTimeMillis() + 14 * 60_000L;
                    boolean in = false;
                    while (open[0] && !in && System.currentTimeMillis() < until) {
                        try { Thread.sleep(3_000); in = account.finishLink(link); }
                        catch (InterruptedException e) { return; }
                        catch (IOException | JSONException e) { /* try again in a moment */ }
                    }
                    final boolean done = in;
                    Platform.runLater(() -> { app.root.getChildren().remove(shade); if (done) { again.run(); sync(new Label()); } });
                });
            });
        });
    }

    private void form(boolean fresh, String typed, Runnable again) {
        TextField name = new TextField(typed);
        PasswordField pass = new PasswordField(), twice = new PasswordField();
        name.setPromptText("Username");
        pass.setPromptText("Password (8 or more)");
        twice.setPromptText("The same password again");
        for (TextField f : new TextField[]{name, pass, twice}) f.getStyleClass().add("field");
        Label say = DesktopApp.text(fresh ? "No email address is asked for, so a forgotten password can't be reset. Keep it somewhere safe." : "Your Phone TV username and password.", "dim");
        StackPane[] shade = new StackPane[1];
        Runnable go = () -> {
            String n = name.getText().trim(), p = pass.getText();
            if (!Account.goodName(n)) { say.setText("A username is 3 to 24 letters, numbers, dots or dashes."); return; }
            if (!Account.goodPassword(p)) { say.setText("A password needs 8 or more characters."); return; }
            if (fresh && !p.equals(twice.getText())) { say.setText("The two passwords are not the same. Type them again."); twice.clear(); twice.requestFocus(); return; }
            say.setText("One moment…");
            app.io.execute(() -> {
                String problem = null;
                try { if (fresh) account.create(n, p); else account.signIn(n, p); }
                catch (Account.Refused e) {
                    problem = "user_already_exists".equals(e.code) ? "That username is taken. Try another, or sign in if it is yours."
                            : "invalid_credentials".equals(e.code) ? "That username and password don't match an account."
                            : e.status == 429 ? "Too many tries. Wait a minute and try again." : "That didn't work: " + e.getMessage();
                } catch (Exception e) { problem = "That didn't work: " + e.getMessage(); }
                final String told = problem;
                Platform.runLater(() -> {
                    if (told != null) { say.setText(told); return; }
                    app.root.getChildren().remove(shade[0]);
                    again.run();
                    sync(new Label());
                });
            });
        };
        for (TextField f : new TextField[]{name, pass, twice}) f.setOnAction(e -> go.run());
        VBox fields = new VBox(8, name, pass);
        if (fresh) fields.getChildren().add(twice);
        shade[0] = app.sheet(DesktopApp.text(fresh ? "Create an account" : "Sign in", "h2"), say, fields, app.primary(fresh ? "Create my account" : "Sign in", go));
        name.requestFocus();
    }
}
