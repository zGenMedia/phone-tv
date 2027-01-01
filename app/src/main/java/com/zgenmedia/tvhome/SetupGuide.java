package com.zgenmedia.tvhome;

import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * The set-up guide: a few short pages, shown the first time Phone TV opens, that walk through
 * everything there is to connect, in the order it makes sense to do it.
 *
 * It starts by asking which parts of Phone TV are wanted, so the pages that follow are only
 * the ones that apply, and it says how many there are. Every page can be skipped: nobody has
 * every service, and a page skipped now is in Settings later. Someone with another TV already
 * set up can bring that set-up over on the second page and skip the rest.
 *
 * The guide doesn't do the connecting itself. Each page opens the same screens Settings does,
 * so there is one way of signing in to anything, and it shows a tick once its done.
 */
final class SetupGuide implements Overlay {
    /** Off in tests, which start with an empty device every time and aren't about the guide. */
    static boolean offer = true;

    private static final String START = "start", PARTS = "parts", BRING = "bring", ADDONS = "addons", SERVICE = "service",
            TRAKT = "trakt", PLEX = "plex", LIVE = "live", LIGHTS = "lights", MORE = "more", CHECK = "check", DONE = "done";
    /** What the last check on the Check page found, in a line, so the page can say it was done. */
    private String checked = "";

    private final HomeActivity a;
    private final Ui ui;
    private final boolean firstRun;
    private final FrameLayout root;
    private View first;
    private int at;
    private String shownState = "";
    private final Runnable watch = this::check;

    SetupGuide(HomeActivity activity, boolean firstRun) {
        a = activity;
        ui = activity.ui;
        this.firstRun = firstRun;
        root = new FrameLayout(activity);
        root.setClickable(true);
        build();
    }

    /** True the first time a new install opens. Installs from before the guide existed are never asked. */
    static boolean wanted(android.content.Context c) {
        return offer && !c.getSharedPreferences("home", android.content.Context.MODE_PRIVATE).getBoolean("setupDone", false);
    }

    static void markDone(android.content.Context c) {
        c.getSharedPreferences("home", android.content.Context.MODE_PRIVATE).edit().putBoolean("setupDone", true).apply();
    }

    @Override public View view() { return root; }
    @Override public View firstFocus() { return first; }
    @Override public void rebuild() { build(); }

    @Override
    public boolean onBack() {
        if (at > 0) { at--; build(); return true; }
        finish();
        return true;
    }

    @Override
    public boolean move(View focused, int direction) {
        View next = HomeActivity.nextFocus(root, focused, direction);
        if (next != null && next != focused) next.requestFocus();
        return true;
    }

    /** The pages there are, given the parts that are switched on. */
    private List<String> pages() {
        List<String> p = new ArrayList<>();
        if (firstRun) p.add(START); // a new install picks first: look around with the demo, or set it up
        p.add(PARTS);
        // Someone who just signed in has brought what there is to bring.
        if (!firstRun || !Account.of(a).signedIn()) p.add(BRING);
        if (Features.on(a, Features.MOVIES)) { p.add(ADDONS); if (Prefs.TORRENTS) p.add(SERVICE); p.add(TRAKT); p.add(PLEX); }
        if (Features.on(a, Features.LIVE)) p.add(LIVE);
        if (Features.on(a, Features.HOME)) p.add(LIGHTS);
        if (!BuildConfig.STORE) p.add(MORE);
        p.add(CHECK);
        p.add(DONE);
        return p;
    }

    private void build() {
        a.main.removeCallbacks(watch);
        root.removeAllViews();
        root.setBackgroundColor(Ui.BG);
        first = null;
        final List<String> pages = pages();
        if (at >= pages.size()) at = pages.size() - 1;
        final String page = pages.get(at);

        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        LinearLayout column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        column.setClipToPadding(false);
        int side = Math.max(a.gutter(), a.metrics().widthPixels / (a.land() ? 6 : 14));
        column.setPadding(side, a.insetTop + ui.dp(a.land() ? 34 : 26), side, a.insetBottom + ui.dp(28));
        scroll.addView(column, new FrameLayout.LayoutParams(-1, -2));
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        // Where the viewer is: "Step 3 of 8", and a row of dots that says the same at a glance.
        LinearLayout where = new LinearLayout(a);
        where.setGravity(Gravity.CENTER_VERTICAL);
        where.addView(ui.label(a.getString(R.string.first_step, at + 1, pages.size()), 12, Ui.ACCENT, Ui.BOLD));
        LinearLayout dots = new LinearLayout(a);
        dots.setPadding(ui.dp(12), 0, 0, 0);
        for (int i = 0; i < pages.size(); i++) {
            View dot = new View(a);
            dot.setBackground(ui.round(i <= at ? Ui.ACCENT : 0x33FFFFFF, 3));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(i == at ? 18 : 6), ui.dp(6));
            lp.rightMargin = ui.dp(4);
            dots.addView(dot, lp);
        }
        where.addView(dots);
        column.addView(where);

        TextView title = ui.label(a.getString(title(page)), a.land() ? 30 : 24, Ui.TEXT, Ui.BOLD);
        title.setPadding(0, ui.dp(10), 0, ui.dp(6));
        column.addView(title);
        TextView body = ui.label(a.getString(body(page)), 15, Ui.TEXT_DIM, null);
        body.setLineSpacing(0, 1.25f);
        body.setPadding(0, 0, 0, ui.dp(14));
        column.addView(body);

        fill(page, column);

        String done = state(page);
        shownState = page + "|" + done + "|" + pages.size();
        if (!done.isEmpty() && !PARTS.equals(page)) {
            TextView tick = ui.label("✓  " + done, 14, Ui.ACCENT, Ui.MEDIUM);
            tick.setPadding(0, ui.dp(12), 0, 0);
            column.addView(tick);
        }

        // Back, and the way on: "Skip" until the page has something set up, then "Next".
        LinearLayout foot = new LinearLayout(a);
        foot.setClipChildren(false);
        foot.setPadding(0, ui.dp(26), 0, ui.dp(8));
        if (at > 0) {
            TextView back = ui.pill(a.getString(R.string.first_back), 0x26FFFFFF, Ui.TEXT);
            back.setOnClickListener(v -> { at--; build(); focusFirst(); });
            foot.addView(back, spaced());
        }
        boolean last = DONE.equals(page);
        boolean choose = START.equals(page); // its two rows are the way on, so it has no Next
        boolean skip = !last && !PARTS.equals(page) && done.isEmpty();
        TextView next = ui.primary(a.getString(last ? R.string.first_finish : skip ? R.string.first_skip : R.string.first_next));
        next.setTag("guide:next");
        next.setOnClickListener(v -> { if (last) finish(); else { at++; build(); focusFirst(); } });
        if (!choose) foot.addView(next, spaced());
        if (!last && firstRun) {
            TextView later = ui.pill(a.getString(R.string.first_later), 0x00000000, Ui.MUTED);
            later.setOnClickListener(v -> finish());
            foot.addView(later);
        }
        column.addView(foot);
        if (!choose && (first == null || !done.isEmpty() || last)) first = next;
        a.main.postDelayed(watch, 1000);
    }

    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = ui.dp(10);
        return lp;
    }

    private void focusFirst() { if (first != null) first.post(first::requestFocus); }

    /** While a page is up, what it connects may get connected (in a dialog over it, or from a phone): the page catches up. */
    private void check() {
        if (root.getParent() == null) return;
        List<String> pages = pages();
        String page = pages.get(Math.min(at, pages.size() - 1));
        if (!shownState.equals(page + "|" + state(page) + "|" + pages.size())) { build(); if (root.hasFocus() || root.findFocus() == null) focusFirst(); }
        else a.main.postDelayed(watch, 1000);
    }

    /** How many pages come after the one where the parts are ticked. */
    private int after() {
        List<String> p = pages();
        return p.size() - 1 - p.indexOf(PARTS);
    }

    /**
     * The demo: a ready made look and a sample list, so there is something to see strait away.
     * It signs in to nothing and brings no sources, so nothing plays untill the viewer adds
     * their own. The guide stays in Settings for when they want to do that.
     */
    private void demo() {
        final String text;
        final List<String> links = new ArrayList<>();
        try (java.io.InputStream in = a.getResources().openRawResource(R.raw.demo_setup)) {
            org.json.JSONObject o = new org.json.JSONObject(new String(Http.readAll(in), java.nio.charset.StandardCharsets.UTF_8));
            org.json.JSONArray list = o.optJSONArray("addons");
            for (int i = 0; list != null && i < list.length(); i++) links.add(list.optString(i));
            o.remove("addons"); // put in quietly below, with no dialog to close
            text = o.toString();
        } catch (java.io.IOException | org.json.JSONException | RuntimeException e) {
            a.toast(a.getString(R.string.setup_failed, String.valueOf(e.getMessage())));
            return;
        }
        a.main.removeCallbacks(watch);
        markDone(a);
        a.closeOverlay();
        a.applySetup(text);
        a.partsChanged();
        new Thread(() -> {
            int in = 0;
            for (String link : links) {
                try { Addons.of(a).install(link); in++; }
                catch (java.io.IOException | org.json.JSONException | RuntimeException e) { /* one that is down can be added later */ }
            }
            if (in > 0) a.main.post(a::render);
        }, "demo-addons").start();
        a.showNotice(a.getString(R.string.first_demo_in_title), a.getString(R.string.first_demo_in_body),
                new String[]{a.getString(R.string.first_demo_look), a.getString(R.string.first_run)},
                new Runnable[]{null, () -> a.showPage(new SetupGuide(a, false))});
    }

    /**
     * Signing in, or making an account. One that already holds a history, add-ons or playlists
     * brings them, and the guide is over; a new one goes on with it.
     */
    private void account() {
        a.accountReady = () -> {
            if (root.getParent() == null) return;
            int addons = Addons.of(a).all().size(), lists = Iptv.of(a).sources().size();
            if (addons == 0 && lists == 0 && a.library.noHistory()) {
                a.toast(a.getString(R.string.first_account_new));
                at = pages().indexOf(PARTS);
                build();
                focusFirst();
                return;
            }
            a.main.removeCallbacks(watch);
            markDone(a);
            a.closeOverlay();
            a.partsChanged();
            a.showNotice(a.getString(R.string.first_account_in_title),
                    a.getString(R.string.first_account_in_body,
                            a.getResources().getQuantityString(R.plurals.first_addons_have, addons, addons),
                            a.getResources().getQuantityString(R.plurals.first_playlists_have, lists, lists)),
                    new String[]{a.getString(R.string.first_account_home), a.getString(R.string.first_account_rest)},
                    new Runnable[]{null, () -> a.showPage(new SetupGuide(a, false))});
        };
        a.accountByPhone(true);
    }

    private void finish() {
        a.main.removeCallbacks(watch);
        markDone(a);
        a.closeOverlay();
        a.partsChanged();
        if (firstRun) {
            a.toast(a.getString(R.string.first_again));
            // A first start ends with the swipe tune offered once, so the home screen learns what they like.
            a.showNotice(a.getString(R.string.taste_offer_title), a.getString(R.string.taste_offer_body),
                    new String[]{a.getString(R.string.tune_swipe), a.getString(R.string.taste_later)},
                    new Runnable[]{() -> a.showPage(new TasteScreen(a)), null});
        }
    }

    // ------------------------------------------------------------ what each page says and offers

    private int title(String page) {
        switch (page) {
            case START: return R.string.first_start_title;
            case BRING: return R.string.first_bring_title;
            case ADDONS: return R.string.first_addons_title;
            case SERVICE: return R.string.first_service_title;
            case TRAKT: return R.string.first_trakt_title;
            case PLEX: return R.string.first_plex_title;
            case LIVE: return R.string.first_live_title;
            case LIGHTS: return R.string.first_lights_title;
            case MORE: return R.string.first_more_title;
            case CHECK: return R.string.first_check_title;
            case DONE: return R.string.first_done_title;
            default: return R.string.first_parts_title;
        }
    }

    private int body(String page) {
        switch (page) {
            case START: return R.string.first_start_body;
            case BRING: return R.string.first_bring_body;
            case ADDONS: return R.string.first_addons_body;
            case SERVICE: return R.string.first_service_body;
            case TRAKT: return R.string.first_trakt_body;
            case PLEX: return R.string.first_plex_body;
            case LIVE: return R.string.first_live_body;
            case LIGHTS: return R.string.first_lights_body;
            case MORE: return R.string.first_more_body;
            case CHECK: return R.string.first_check_body;
            case DONE: return R.string.first_done_body;
            default: return R.string.first_parts_body;
        }
    }

    /** What is already set up on a page, in a few words; empty when nothing is. */
    private String state(String page) {
        switch (page) {
            case PARTS: {
                StringBuilder on = new StringBuilder();
                for (String p : Features.ALL) on.append(Features.on(a, p) ? '1' : '0');
                return on.toString();
            }
            case ADDONS: {
                int n = Addons.of(a).all().size();
                return n == 0 ? "" : a.getResources().getQuantityString(R.plurals.first_addons_have, n, n);
            }
            case SERVICE: {
                List<String> in = Debrid.signedIn(a.prefs);
                if (!in.isEmpty()) return Debrid.name(in.get(0));
                return a.prefs.torrentsHere() ? a.getString(R.string.first_service_here) : "";
            }
            case TRAKT: return a.trakt.signedIn() ? a.getString(R.string.first_connected) : a.prefs.traktUser();
            case PLEX: return a.plex.isLinked() ? a.getString(R.string.first_connected) : "";
            case LIVE: {
                int n = Iptv.of(a).sources().size();
                return n == 0 ? "" : a.getResources().getQuantityString(R.plurals.first_playlists_have, n, n);
            }
            case LIGHTS: {
                if (HomeAssistant.of(a).connected()) return "Home Assistant";
                return Lights.of(a).connected() ? "Philips Hue · " + Lights.of(a).roomName() : "";
            }
            case MORE: return a.canInstall() ? a.getString(R.string.first_more_have) : "";
            case CHECK: return checked;
            default: return "";
        }
    }

    private void fill(String page, LinearLayout column) {
        switch (page) {
            case START:
                offer(column, R.string.first_start_account, R.string.first_start_account_about, this::account);
                offer(column, R.string.first_start_demo, R.string.first_start_demo_about, this::demo);
                offer(column, R.string.first_start_own, R.string.first_start_own_about, () -> { at++; build(); focusFirst(); });
                break;
            case PARTS:
                for (final String part : Features.ALL) column.addView(check(part));
                // How long this will take, worked out from what's ticked.
                TextView count = ui.label(a.getResources().getQuantityString(R.plurals.first_parts_count, after(), after()), 13, Ui.MUTED, null);
                count.setPadding(0, ui.dp(12), 0, 0);
                column.addView(count);
                break;
            case BRING:
                offer(column, R.string.set_setup_get, R.string.first_bring_get, a::receiveSetup);
                offer(column, R.string.set_setup_restore, R.string.first_bring_file, a::restoreSetup);
                offer(column, R.string.browser_setup_title, R.string.first_bring_phone, a::setupFromBrowser);
                break;
            case ADDONS:
                offer(column, R.string.set_addon_stremio, R.string.first_addons_stremio, a::importStremioAddons);
                offer(column, R.string.set_addon_add, R.string.first_addons_link, a::askAddonLinks);
                offer(column, R.string.browser_setup_title, R.string.first_bring_phone, a::setupFromBrowser);
                break;
            case SERVICE:
                for (final String s : Debrid.SERVICES) {
                    boolean in = !a.prefs.debridKey(s).isEmpty();
                    offer(column, Debrid.name(s) + (in ? "  ✓" : ""), a.getString(R.string.first_service_sign), () -> a.debridAccount(s, this::build));
                }
                boolean here = a.prefs.torrentsHere();
                offer(column, a.getString(R.string.set_torrents_here) + (here ? "  ✓" : ""), a.getString(R.string.first_service_torrents),
                        () -> {
                            a.prefs.setTorrentsHere(!here);
                            build();
                            focusFirst();
                            if (!here && !Plugins.has(a, Plugins.TORRENTS)) a.offerPlugin(Plugins.TORRENTS);
                        });
                break;
            case TRAKT:
                offer(column, R.string.set_trakt_signin, R.string.first_trakt_sign, a::signInTrakt);
                break;
            case PLEX:
                offer(column, R.string.settings_plex_connect, R.string.first_plex_sign, a::linkPlex);
                break;
            case LIVE:
                offer(column, R.string.live_add, R.string.first_live_add, () -> a.liveTv().addPlaylist());
                break;
            case LIGHTS:
                offer(column, "Philips Hue", a.getString(R.string.first_lights_hue), () -> LightsSetup.start(a, this::build));
                offer(column, "Home Assistant", a.getString(R.string.first_lights_ha), () -> HomeAssistantSetup.start(a));
                break;
            case MORE:
                if (!a.canInstall()) {
                    TextView how = ui.label(a.allowInstallsSteps(), 14, Ui.TEXT, null);
                    how.setLineSpacing(0, 1.3f);
                    how.setPadding(0, 0, 0, ui.dp(14));
                    column.addView(how);
                    offer(column, R.string.unknown_open, R.string.first_more_open, a::openInstallPermission);
                } else if (!Plugins.has(a, Plugins.FORMATS)) {
                    offer(column, Plugins.name(Plugins.FORMATS), Plugins.about(Plugins.FORMATS), () -> a.offerPlugin(Plugins.FORMATS));
                }
                break;
            case CHECK:
                // The same check Settings has. It sets picture quality, buffering and picture storage to suit this device.
                offer(column, R.string.set_device_check, R.string.first_check_run, () -> {
                    a.checkDevice(() -> { checked = a.getString(R.string.first_check_done); build(); focusFirst(); }, true);
                });
                break;
            default:
                break;
        }
    }

    private void offer(LinearLayout column, int name, int about, Runnable run) { offer(column, a.getString(name), a.getString(about), run); }

    /** One thing a page can do: its name, a line about it, and a press to do it. */
    private void offer(LinearLayout column, String name, String about, Runnable run) {
        LinearLayout row = row();
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(ui.label(name, 15, Ui.TEXT, Ui.MEDIUM));
        TextView hint = ui.label(about, 12, Ui.MUTED, null);
        hint.setLineSpacing(0, 1.2f);
        words.addView(hint);
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(ui.label("›", 20, Ui.MUTED, null));
        row.setContentDescription(name + ". " + about);
        row.setOnClickListener(v -> run.run());
        column.addView(row, rowSpace());
        if (first == null) first = row;
    }

    /** A part of Phone TV, with a box that is ticked when its wanted. */
    private View check(final String part) {
        final boolean on = Features.on(a, part);
        LinearLayout row = row();
        TextView box = ui.label(on ? "✓" : "", 15, Ui.ON_ACCENT, Ui.BOLD);
        box.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable square = ui.round(on ? Ui.ACCENT : 0x00000000, 6);
        if (!on) square.setStroke(Math.max(2, ui.dp(1.5f)), Ui.MUTED);
        box.setBackground(square);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ui.dp(26), ui.dp(26));
        blp.rightMargin = ui.dp(14);
        row.addView(box, blp);
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(ui.label(a.getString(Features.name(part)), 15, Ui.TEXT, Ui.MEDIUM));
        TextView hint = ui.label(a.getString(Features.about(part)), 12, Ui.MUTED, null);
        hint.setLineSpacing(0, 1.2f);
        words.addView(hint);
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        row.setTag("guide:part:" + part);
        row.setContentDescription(a.getString(Features.name(part)) + ", " + a.getString(on ? R.string.on : R.string.off));
        row.setOnClickListener(v -> {
            Features.set(a, part, !on);
            build();
            View same = root.findViewWithTag("guide:part:" + part);
            if (same != null) same.post(same::requestFocus);
        });
        if (first == null) first = row;
        return wrap(row);
    }

    private View wrap(LinearLayout row) { row.setLayoutParams(rowSpace()); return row; }

    private LinearLayout.LayoutParams rowSpace() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = ui.dp(8);
        return lp;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        row.setBackground(ui.ripple(ui.round(Ui.SURFACE, 14)));
        row.setFocusable(true);
        row.setClickable(true);
        ui.focusRing(row, 14);
        return row;
    }
}
