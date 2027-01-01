package com.zgenmedia.tvhome;

import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.FocusFinder;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.EditText;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * Settings, as a full page instead of a dialog.
 *
 * Sideways (TV, PC, phone in landscape) it is two panes: sections down the
 * left, the chosen section's options on the right. Upright it stacks: section
 * chips across the top, options underneath. Every option applies at once and
 * the page stays open, so the user can see what a change does before leaving.
 *
 * Options that need typing or an outside step (Plex linking, Trakt lists, the
 * banner's mood words) keep their own dialogs in {@link HomeActivity}; this
 * page refreshes itself when one of them closes.
 */
final class SettingsScreen implements Overlay {
    static final int LOOK = 0, HOME = 1, PLAYBACK = 2, ADDONS = 3, SOURCES = 4, LIVE = 5, SYSTEM = 6, FIND = 7;
    private static final int[] SECTION_NAMES = {R.string.set_look, R.string.set_home, R.string.set_playback, R.string.set_addons, R.string.set_sources, R.string.set_live, R.string.set_system, R.string.set_find};
    private static final int[] SECTION_HINTS = {R.string.set_look_hint, R.string.set_home_hint, R.string.set_playback_hint, R.string.set_addons_hint, R.string.set_sources_hint, R.string.set_live_page_hint, R.string.set_system_hint, R.string.set_find_hint};

    /** How much has to be redrawn after a change. */
    private static final int PANE = 0, HOME_SCREEN = 1, EVERYTHING = 2;

    private static final String SITE_URL = "https://zgenmedia.github.io/phone-tv/"; // the app's own page, not the company's front page
    private static final String SOURCE_URL = "https://github.com/zGenMedia/phone-tv";

    private final HomeActivity a;
    private final Ui ui;
    private final Prefs prefs;
    private final FrameLayout root;
    private final Map<String, View> controls = new java.util.LinkedHashMap<>(); // in the order they're on the page
    private final List<View> tabs = new ArrayList<>();

    private int section;
    private String lastUsed;     // the control to put the remote back on after a redraw
    private boolean redrawing;   // focus hops around while views are swapped; ignore it
    private View rail;           // sideways only: the section list
    private ScrollView paneScroll;
    /** Where the page was scrolled to before it was redrawn; put back once the new rows are laid out. Below zero: leave it. */
    private int keepAt = -1;
    private LinearLayout pane;

    SettingsScreen(HomeActivity activity) { this(activity, LOOK); }

    SettingsScreen(HomeActivity activity, int startAt) {
        section = Math.max(0, Math.min(FIND, startAt));
        a = activity;
        ui = activity.ui;
        prefs = activity.prefs;
        root = new FrameLayout(activity);
        root.setClickable(true);
        // When a dialog opened from here closes, the values it changed are shown straight away.
        ViewTreeObserver.OnWindowFocusChangeListener onReturn = has -> { if (has && root.isAttachedToWindow()) fillPane(); };
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { v.getViewTreeObserver().addOnWindowFocusChangeListener(onReturn); }
            @Override public void onViewDetachedFromWindow(View v) { v.getViewTreeObserver().removeOnWindowFocusChangeListener(onReturn); }
        });
        build();
    }

    @Override public View view() { return root; }
    @Override public View firstFocus() { return tabs.isEmpty() ? null : tabs.get(section); }
    @Override public boolean onBack() { return false; }
    @Override public void rebuild() { build(); }

    @Override
    public boolean move(View focused, int direction) {
        View next;
        if (rail == null) {
            next = HomeActivity.nextFocus(root, focused, direction);
        } else if (HomeActivity.isInside(focused, rail)) {
            // Right crosses into the options; Up and Down walk the section list.
            if (direction == View.FOCUS_RIGHT) next = paneEntry();
            else next = direction == View.FOCUS_LEFT ? null : FocusFinder.getInstance().findNextFocus((LinearLayout) rail, focused, direction);
        } else {
            next = HomeActivity.nextFocus(pane, focused, direction);
            if ((next == null || next == focused) && direction == View.FOCUS_LEFT) next = tabs.get(section);
        }
        if (next != null && next != focused) next.requestFocus();
        return true;
    }

    /** Where the remote lands when it crosses from the sections into the options. */
    private View paneEntry() {
        View last = lastUsed == null ? null : controls.get(lastUsed);
        if (last != null) return last;
        List<View> all = pane.getFocusables(View.FOCUS_DOWN);
        if (all.isEmpty()) return null;
        View first = all.get(0);
        // A strip of chips is entered at the chosen chip, not at its first one.
        Object chosen = first.getParent() instanceof View ? ((View) first.getParent()).getTag(R.id.selected_chip) : null;
        return chosen instanceof View ? (View) chosen : first;
    }

    // ======================================================================= frame

    private void build() {
        redrawing = true;
        // A rebuild (a new colour, a new size) replaces the page; it should come back where it was.
        if (paneScroll != null) keepAt = paneScroll.getScrollY();
        // So should the remote, on a section or on an option, pressed before or only passed over.
        View on = a.focused();
        boolean onTab = on != null && tabs.contains(on);
        noteFocus(on);
        root.removeAllViews();
        root.setBackgroundColor(Ui.BG);
        tabs.clear();
        boolean land = a.land();
        LinearLayout frame = new LinearLayout(a);
        frame.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.addView(frame, new FrameLayout.LayoutParams(-1, -1));

        if (land) {
            rail = buildRail();
            // On a phone held sideways the list is taller than the screen, so it scrolls.
            ScrollView railScroll = new ScrollView(a);
            railScroll.setVerticalScrollBarEnabled(false);
            railScroll.setFocusable(false);
            railScroll.setFillViewport(true);
            railScroll.addView(rail, new FrameLayout.LayoutParams(-1, -2));
            frame.addView(railScroll, new LinearLayout.LayoutParams(Math.max(ui.dp(220), (int) (a.metrics().widthPixels * 0.27f)), -1));
            View edge = new View(a);
            edge.setBackgroundColor(0x14FFFFFF);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(Math.max(1, ui.dp(1)), -1);
            elp.setMargins(0, a.insetTop + ui.dp(24), 0, a.insetBottom + ui.dp(24));
            frame.addView(edge, elp);
        } else {
            rail = null;
            frame.addView(buildTopStrip(), new LinearLayout.LayoutParams(-1, -2));
        }

        paneScroll = new ScrollView(a);
        paneScroll.setVerticalScrollBarEnabled(false);
        paneScroll.setFocusable(false);
        pane = new LinearLayout(a);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.setPadding(land ? ui.dp(28) : a.gutter(), land ? a.insetTop + ui.dp(26) : ui.dp(8),
                a.insetRight + ui.dp(land ? 36 : 20), a.insetBottom + ui.dp(28));
        paneScroll.addView(pane, new FrameLayout.LayoutParams(-1, -2));
        frame.addView(paneScroll, new LinearLayout.LayoutParams(land ? 0 : -1, land ? -1 : 0, 1));

        styleTabs();
        fillPane();
        if (onTab && a.usingRemote()) { redrawing = true; tabs.get(section).requestFocus(); redrawing = false; }
    }

    /** The option the remote is on is the one to come back to. */
    private void noteFocus(View on) {
        for (Map.Entry<String, View> c : controls.entrySet()) if (on != null && HomeActivity.isInside(on, c.getValue())) { lastUsed = c.getKey(); return; }
    }

    /** Sideways: title, the sections, and Done at the bottom. */
    private LinearLayout buildRail() {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(a.gutter(), a.insetTop + ui.dp(26), ui.dp(16), a.insetBottom + ui.dp(20));
        r.addView(ui.label(a.getString(R.string.set_title), 24, Ui.TEXT, Ui.BOLD));
        TextView version = ui.label(a.getString(R.string.set_version, BuildConfig.VERSION_NAME), 12, Ui.MUTED, null);
        version.setPadding(0, ui.dp(2), 0, ui.dp(18));
        r.addView(version);

        for (int i = 0; i < SECTION_NAMES.length; i++) {
            final int index = i;
            LinearLayout item = new LinearLayout(a);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(ui.dp(10), 0, ui.dp(12), 0);
            View bar = new View(a);
            item.addView(bar, new LinearLayout.LayoutParams(ui.dp(3), ui.dp(18)));
            TextView name = ui.label(a.getString(SECTION_NAMES[i]), 15, Ui.TEXT, Ui.MEDIUM);
            name.setPadding(ui.dp(11), 0, 0, 0);
            item.addView(name);
            sectionTab(item, index, 14);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, ui.dp(46));
            lp.bottomMargin = ui.dp(4);
            if (index == FIND) r.addView(item, 2, lp); else r.addView(item, lp); // the search goes first, under the title
        }
        r.addView(new View(a), new LinearLayout.LayoutParams(-1, 0, 1));
        r.addView(doneButton(), new LinearLayout.LayoutParams(-2, -2));
        return r;
    }

    /** Upright: title and Done on one line, section chips on the next. */
    private View buildTopStrip() {
        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.VERTICAL);
        LinearLayout line = new LinearLayout(a);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(a.gutter(), a.insetTop + ui.dp(18), a.insetRight + ui.dp(16), ui.dp(6));
        line.addView(ui.label(a.getString(R.string.set_title), 22, Ui.TEXT, Ui.BOLD), new LinearLayout.LayoutParams(0, -2, 1));
        line.addView(doneButton());
        top.addView(line);

        HorizontalScrollView shelf = new HorizontalScrollView(a);
        shelf.setHorizontalScrollBarEnabled(false);
        shelf.setClipToPadding(false);
        shelf.setPadding(a.gutter(), ui.dp(6), a.insetRight + ui.dp(12), ui.dp(8));
        LinearLayout chips = new LinearLayout(a);
        for (int i = 0; i < SECTION_NAMES.length; i++) {
            TextView chip = ui.label(a.getString(SECTION_NAMES[i]), 13, Ui.TEXT, Ui.MEDIUM);
            chip.setPadding(ui.dp(15), ui.dp(8), ui.dp(15), ui.dp(8));
            sectionTab(chip, i, 18);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = ui.dp(6);
            if (i == FIND) chips.addView(chip, 0, lp); else chips.addView(chip, lp);
        }
        shelf.addView(chips);
        top.addView(shelf);
        return top;
    }

    /** Makes a view pick its section when tapped, or as soon as the remote lands on it. */
    private void sectionTab(View tab, int index, float radiusDp) {
        tab.setFocusable(true);
        tab.setClickable(true);
        ui.focusRing(tab, radiusDp);
        View.OnFocusChangeListener base = tab.getOnFocusChangeListener();
        tab.setOnFocusChangeListener((v, has) -> {
            if (base != null) base.onFocusChange(v, has);
            if (has && !redrawing) select(index);
        });
        tab.setOnClickListener(v -> {
            select(index);
            if (index == FIND) { findBox().requestFocus(); a.showKeyboard(findBox()); }
        });
        tabs.add(tab);
    }

    private TextView doneButton() {
        TextView done = ui.pill(a.getString(R.string.done), 0x26FFFFFF, Ui.TEXT);
        done.setOnClickListener(v -> a.closeOverlay());
        return done;
    }

    private void select(int index) {
        if (index == section) return;
        section = index;
        lastUsed = null;
        styleTabs();
        keepAt = 0; // a different section starts at its top
        fillPane();
    }

    private void styleTabs() {
        for (int i = 0; i < tabs.size(); i++) {
            View tab = tabs.get(i);
            boolean on = i == section;
            if (tab instanceof LinearLayout) {
                LinearLayout item = (LinearLayout) tab;
                item.setBackground(ui.ripple(ui.round(on ? 0x1AFFFFFF : 0x00000000, 14)));
                item.getChildAt(0).setBackground(ui.round(on ? Ui.ACCENT : 0x00000000, 2));
                TextView name = (TextView) item.getChildAt(1);
                name.setTextColor(on ? Ui.TEXT : Ui.MUTED);
                name.setTypeface(on ? Ui.BOLD : Ui.MEDIUM);
            } else {
                TextView chip = (TextView) tab;
                chip.setBackground(ui.ripple(ui.round(on ? Ui.ACCENT : 0x26FFFFFF, 18)));
                chip.setTextColor(on ? Ui.ON_ACCENT : Ui.TEXT);
                if (on) ((View) chip.getParent()).setTag(R.id.selected_chip, chip);
            }
        }
    }

    // ==================================================================== sections

    private void fillPane() {
        redrawing = true;
        View focused = a.focused();
        boolean hadFocus = focused != null && HomeActivity.isInside(focused, root);
        boolean inTabs = hadFocus && tabs.contains(focused);
        if (hadFocus) noteFocus(focused);
        // Emptying the page drops it to the top; remember where it was, so a choice made
        // half-way down doesn't send the viewer back up to find their place.
        if (keepAt < 0) keepAt = paneScroll.getScrollY();
        final int back = keepAt;
        keepAt = -1;
        paneScroll.post(() -> paneScroll.scrollTo(0, back));
        // Where each control sat, so if the one just used goes away (an add-on removed), the remote
        // stays in that list, on its neighbour, instead of jumping back to the section's tab.
        List<String> wasOrder = new ArrayList<>(controls.keySet());
        Map<String, Integer> wasGroup = new HashMap<>();
        for (Map.Entry<String, View> c : controls.entrySet()) wasGroup.put(c.getKey(), groupOf(c.getValue()));
        boolean finding = section == FIND && findBox().getParent() == pane;
        if (finding) pane.removeViews(1, pane.getChildCount() - 1); // the box stays put, or the keyboard would close
        else pane.removeAllViews();
        controls.clear();
        if (section == FIND) {
            if (!finding) addFindBox();
            controls.put("find", findBox());
        }

        if (rail != null && section != FIND) {
            pane.addView(ui.label(a.getString(SECTION_NAMES[section]), 22, Ui.TEXT, Ui.BOLD));
            TextView hint = ui.label(a.getString(SECTION_HINTS[section]), 13, Ui.MUTED, null);
            hint.setPadding(0, ui.dp(3), 0, ui.dp(6));
            pane.addView(hint);
        }
        if (section == FIND) findings(); else options(section);
        redrawing = false;
        if (!a.usingRemote() || inTabs) return;
        // Views were swapped under the remote: put it back where it was, or on the section.
        View target = lastUsed == null ? null : controls.get(lastUsed);
        if (target == null && lastUsed != null) target = neighbour(wasOrder, wasGroup);
        if (target == null && !tabs.isEmpty()) target = tabs.get(section);
        if (target != null) target.requestFocus();
    }

    private void options(int of) {
        switch (of) {
            case LOOK: look(); break;
            case HOME: home(); break;
            case PLAYBACK: playback(); break;
            case ADDONS: addons(); break;
            case SOURCES: sources(); break;
            case LIVE: live(); break;
            default: system();
        }
    }

    // ------------------------------------------------------------ finding a setting

    private EditText findBox;
    private TextView findNote;
    private String looked = "";
    private final Runnable findNow = this::findNow;
    /** While everything is drawn to be searched: wich section is being drawn, for the captions. Below zero otherwise. */
    private int drawing = -1;

    private void findNow() { if (section == FIND && root.isAttachedToWindow()) { keepAt = 0; fillPane(); } }

    private EditText findBox() {
        if (findBox != null) return findBox;
        findBox = new EditText(a);
        findBox.setSingleLine(true);
        findBox.setHint(R.string.set_find_box);
        findBox.setTextColor(Ui.TEXT);
        findBox.setHintTextColor(Ui.MUTED);
        findBox.setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11));
        findBox.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        a.keyboardOnSelect(findBox);
        findBox.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t, int st, int c, int af) { }
            @Override public void onTextChanged(CharSequence t, int st, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable t) {
                looked = t.toString().trim().toLowerCase(java.util.Locale.ROOT);
                lastUsed = null;
                a.main.removeCallbacks(findNow);
                a.main.postDelayed(findNow, 250);
            }
        });
        return findBox;
    }

    private void addFindBox() {
        EditText box = findBox();
        if (box.getParent() instanceof ViewGroup) ((ViewGroup) box.getParent()).removeView(box);
        box.setBackground(ui.round(Ui.SURFACE, 12));
        pane.addView(box, new LinearLayout.LayoutParams(-1, -2));
    }

    /**
     * The settings themselves, from every section, with the ones that don't match left out. They are
     * the real thing, so what is found can be changed right there.
     */
    private void findings() {
        int found = 0;
        if (looked.length() >= 2) {
            for (int of = 0; of < FIND; of++) {
                drawing = of;
                int from = pane.getChildCount();
                options(of);
                found += sift(from);
            }
            drawing = -1;
        }
        findNote = ui.label(found > 0 ? a.getResources().getQuantityString(R.plurals.set_find_found, found, found)
                : looked.length() < 2 ? a.getString(R.string.set_find_hint) : a.getString(R.string.set_find_none, findBox().getText().toString().trim()), 13, Ui.MUTED, null);
        findNote.setPadding(ui.dp(4), ui.dp(10), 0, 0);
        pane.addView(findNote, 1);
    }

    /** Takes out what doesn't match from the page's children {@code from} on, and the headings left with nothing under them. */
    private int sift(int from) {
        int found = 0;
        String caption = "";
        for (int i = from; i < pane.getChildCount(); i++) {
            View v = pane.getChildAt(i);
            if (v instanceof TextView) { caption = said(v); caption = caption.substring(caption.indexOf('›') + 1); continue; }
            int left = 0;
            if (v instanceof LinearLayout) {
                LinearLayout card = (LinearLayout) v;
                // A heading that matches brings its whole card.
                boolean all = SettingsWords.match(looked, caption);
                for (int k = card.getChildCount() - 1; k >= 0; k--) {
                    View row = card.getChildAt(k);
                    if (!all && !SettingsWords.match(looked, caption + " " + said(row))) { card.removeViewAt(k); continue; }
                    if (row instanceof ViewGroup) left++;
                }
            }
            if (left > 0) { found += left; continue; }
            pane.removeViewAt(i--);
            if (i >= from && pane.getChildAt(i) instanceof TextView) pane.removeViewAt(i--);
        }
        controls.values().removeIf(c -> !HomeActivity.isInside(c, pane));
        return found;
    }

    private static String said(View v) {
        if (v instanceof TextView) return ((TextView) v).getText().toString().toLowerCase(java.util.Locale.ROOT);
        StringBuilder all = new StringBuilder();
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) all.append(said(((ViewGroup) v).getChildAt(i))).append(' ');
        return all.toString();
    }

    private boolean offersAsked;

    /**
     * Apps & services: the streaming services the viewer has. They decide the "On ..." rows of
     * For you and which apps a title's page offers to open it in. Until anything is chosen, the
     * streaming apps on this device are taken as the answer.
     */
    /** Apps & services starts folded: one line with how many are chosen. Opened, it lists every service. */
    private static boolean servicesOpen;

    private void servicesGroup() {
        LinearLayout g = group(R.string.set_group_services);
        final java.util.Set<String> mine = Services.mine(prefs, a::hasApp);
        action(g, "svcFold", a.getString(servicesOpen ? R.string.set_services_close : R.string.set_services_open),
                a.getString(R.string.set_services_fold_hint),
                a.getResources().getQuantityString(R.plurals.set_services_chosen, mine.size(), mine.size()),
                () -> {
                    if (section == FIND) { servicesOpen = true; select(HOME); return; }
                    servicesOpen = !servicesOpen; lastUsed = "svcFold"; apply(HOME_SCREEN);
                });
        if (!servicesOpen && drawing < 0) return;
        info(g, a.getString(prefs.tmdbKey().isEmpty() ? R.string.set_services_hint_nokey : R.string.set_services_hint));
        final java.util.Set<String> here = Services.installed(a::hasApp);
        for (Services.Offer o : Services.offers(a)) {
            final String name = o.name;
            String hint = drawing >= 0 ? null : a.getString(here.contains(name) ? R.string.set_services_installed : R.string.set_services_subscription); // searched by name only
            toggleRow(g, "svc:" + name, name, hint, mine.contains(name), () -> {
                java.util.Set<String> now = Services.mine(prefs, a::hasApp);
                if (!now.remove(name)) now.add(name);
                prefs.setMyServices(now);
                apply(HOME_SCREEN);
            });
            View row = controls.get("svc:" + name);
            if (row instanceof LinearLayout) ((LinearLayout) row).addView(serviceIcon(o), 0);
        }
        // This country's own list, with logos, once a week when there's a TMDB key.
        if (!offersAsked && !prefs.tmdbKey().isEmpty()) {
            offersAsked = true;
            final String key = prefs.tmdbKey();
            new Thread(() -> { if (Services.refreshOffers(a, key)) a.runOnUiThread(() -> { if (section == HOME) fillPane(); }); }, "phonetv-services").start();
        }
    }

    /** The service's logo: its app's icon when installed, else TMDB's logo, else its first letter. */
    /** Each service's app icon, looked up once: asking Android for forty icons on every redraw made the page drag. */
    private static final Map<String, android.graphics.drawable.Drawable.ConstantState> ICONS = new java.util.HashMap<>();
    private static final java.util.Set<String> NO_ICON = new java.util.HashSet<>();

    private View serviceIcon(Services.Offer o) {
        int size = ui.dp(40);
        android.graphics.drawable.Drawable icon = null;
        android.graphics.drawable.Drawable.ConstantState kept = ICONS.get(o.name);
        if (kept != null) icon = kept.newDrawable(a.getResources());
        else if (!NO_ICON.contains(o.name)) {
            for (Services.Service sv : Services.ALL) {
                if (!Services.keyOf(sv.name).equals(o.name)) continue;
                for (String pkg : sv.packages) {
                    if (!a.hasApp(pkg)) continue;
                    try { icon = a.getPackageManager().getApplicationIcon(pkg); break; } catch (android.content.pm.PackageManager.NameNotFoundException absent) { /* next */ }
                }
            }
            if (icon != null && icon.getConstantState() != null) ICONS.put(o.name, icon.getConstantState()); else if (icon == null) NO_ICON.add(o.name);
        }
        View v;
        if (icon != null) {
            android.widget.ImageView iv = new Art(a);
            iv.setImageDrawable(icon);
            v = iv;
        } else if (!o.logo.isEmpty()) {
            android.widget.ImageView iv = new Art(a);
            iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(ui.round(Ui.SURFACE, 8));
            a.images.load(iv, o.logo, size, false, null);
            v = iv;
        } else {
            TextView letter = ui.label(o.name.substring(0, 1).toUpperCase(java.util.Locale.ROOT), 18, Ui.TEXT, Ui.BOLD);
            letter.setGravity(Gravity.CENTER);
            letter.setBackground(ui.round(0x33FFFFFF, 8));
            v = letter;
        }
        v.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.rightMargin = ui.dp(14);
        v.setLayoutParams(lp);
        return v;
    }

    /** Which card on the page a control sits in (counted from the top), or -1. */
    private int groupOf(View v) {
        View at = v;
        while (at != null && at.getParent() != pane) at = at.getParent() instanceof View ? (View) at.getParent() : null;
        return at == null ? -1 : pane.indexOfChild(at);
    }

    /**
     * The control that took the place of one that's gone: the next one that was in the same card,
     * else the one before it, so a list can be worked through to its end. Only when the card is
     * empty does it fall back to the section.
     */
    private View neighbour(List<String> wasOrder, Map<String, Integer> wasGroup) {
        int at = wasOrder.indexOf(lastUsed);
        Integer group = wasGroup.get(lastUsed);
        if (at < 0 || group == null) return null;
        for (int step : new int[]{1, -1}) {
            for (int i = at + step; i >= 0 && i < wasOrder.size(); i += step) {
                String k = wasOrder.get(i);
                if (!group.equals(wasGroup.get(k))) break;
                View v = controls.get(k);
                if (v != null && v.isFocusable()) { lastUsed = k; return v; }
            }
        }
        return null;
    }

    private void look() {
        LinearLayout color = group(R.string.set_group_color);
        themeRow(color);
        accentRow(color);
        toggle(color, "intro", R.string.set_intro, R.string.set_intro_hint, prefs.introScreen(), () -> { prefs.setIntroScreen(!prefs.introScreen()); apply(PANE); });
        toggle(color, "black", R.string.set_black, R.string.set_black_hint, prefs.pureBlack(),
                () -> { prefs.setPureBlack(!prefs.pureBlack()); apply(EVERYTHING); });

        choice(color, "orientation", R.string.set_orientation, R.string.set_orientation_hint,
                names(R.string.orientation_auto, R.string.orientation_landscape, R.string.orientation_portrait),
                prefs.orientation(a.tvDevice || a.isEmulator()), i -> { prefs.setOrientation(i); a.applyOrientation(); apply(PANE); });

        LinearLayout size = group(R.string.set_group_size);
        choice(size, "size", R.string.set_size, R.string.set_size_hint, names(R.string.size_compact, R.string.size_standard, R.string.size_large),
                prefs.sizeIndex(), i -> { prefs.setSizeIndex(i); apply(EVERYTHING); });
        choice(size, "focus", R.string.set_focus, R.string.set_focus_hint, names(R.string.focus_outline, R.string.focus_zoom, R.string.focus_both),
                prefs.focusStyle() % 3, i -> { prefs.setFocusStyle(i); apply(EVERYTHING); });
        if (prefs.focusStyle() != Ui.FOCUS_ZOOM) {
            toggle(size, "floatingOutline", R.string.set_floating_outline, R.string.set_floating_outline_hint, prefs.floatingOutline(),
                    () -> { prefs.setFloatingOutline(!prefs.floatingOutline()); apply(EVERYTHING); });
        }
        toggle(size, "tabsFollow", R.string.set_tabs_follow, R.string.set_tabs_follow_hint, prefs.tabsFollowFocus(),
                () -> { prefs.setTabsFollowFocus(!prefs.tabsFollowFocus()); apply(PANE); });
        toggle(size, "wideMargins", R.string.set_wide_margins, R.string.set_wide_margins_hint, prefs.wideMargins(),
                () -> { prefs.setWideMargins(!prefs.wideMargins()); apply(EVERYTHING); });
        toggle(size, "clearTitleArt", R.string.set_clear_art, R.string.set_clear_art_hint, prefs.clearTitleArt(),
                () -> { prefs.setClearTitleArt(!prefs.clearTitleArt()); apply(PANE); });
        choice(size, "zoom", R.string.set_zoom, R.string.set_zoom_hint, names(R.string.zoom_subtle, R.string.zoom_medium, R.string.zoom_strong),
                prefs.focusZoom(), i -> { prefs.setFocusZoom(i); apply(EVERYTHING); });
        choice(size, "corners", R.string.set_corners, 0, names(R.string.corners_sharp, R.string.corners_soft, R.string.corners_classic, R.string.corners_round),
                prefs.cardCorners(), i -> { prefs.setCardCorners(i); apply(EVERYTHING); });

        LinearLayout screen = group(R.string.set_group_screen);
        toggle(screen, "bars", R.string.set_bars, R.string.set_bars_hint, prefs.hideSystemBars(),
                () -> { prefs.setHideSystemBars(!prefs.hideSystemBars()); a.applySystemBars(); apply(PANE); });
        LinearLayout air = group(R.string.set_group_weather);
        action(air, "weather", a.getString(R.string.weather_place), a.getString(R.string.weather_hint), prefs.weatherPlace().isEmpty() ? a.getString(R.string.weather_off) : prefs.weatherPlace(), () -> a.pickTown(() -> apply(PANE)));
        if (!prefs.weatherPlace().isEmpty()) choice(air, "weatherUnit", R.string.weather_unit, 0, new String[]{"\u00b0C", "\u00b0F"}, prefs.weatherFahrenheit() ? 1 : 0, i -> { prefs.setWeatherFahrenheit(i == 1); apply(PANE); });
        buttons();
        LinearLayout phone = group(R.string.set_group_phone_screen);
        if (!a.tvDevice) {
            // Takes effect when Settings closes, so this page isn't swapped out from under the user.
            choice(phone, "case", R.string.set_case, R.string.set_case_hint, names(R.string.case_mirror, R.string.case_loop, R.string.case_off),
                    prefs.caseMode(), i -> { prefs.setCaseMode(i); apply(PANE); });
        }
        String[] waits = new String[Prefs.SAVER_MINUTES.length];
        int wait = 0;
        for (int i = 0; i < waits.length; i++) {
            int minutes = Prefs.SAVER_MINUTES[i];
            waits[i] = minutes == 0 ? a.getString(R.string.off) : a.getString(R.string.set_minutes, minutes);
            if (minutes == prefs.saverMinutes()) wait = i;
        }
        choice(phone, "saver", R.string.set_saver, R.string.set_saver_hint, waits, wait,
                i -> { prefs.setSaverMinutes(Prefs.SAVER_MINUTES[i]); apply(PANE); });
        choice(phone, "saverStyle", R.string.set_saver_style, R.string.set_saver_style_hint, names(R.string.saver_loop, R.string.saver_art),
                prefs.saverStyle(), i -> { prefs.setSaverStyle(i); apply(PANE); });
        action(phone, "saverPreview", a.getString(R.string.set_saver_preview), a.getString(R.string.set_saver_preview_hint), null, a::previewScreenSaver);
    }

    private void home() {
        LinearLayout people = group(R.string.set_group_profiles);
        String watching = Profiles.currentId(a);
        for (Profiles.Profile p : Profiles.all(a)) {
            boolean me = p.id.equals(watching);
            action(people, "profile:" + p.id, p.name, null, me ? a.getString(R.string.profile_watching) : a.getString(R.string.profile_switch),
                    () -> { if (me) a.manageProfile(p, () -> apply(PANE)); else { a.switchProfile(p.id); apply(PANE); } });
        }
        action(people, "profileAdd", a.getString(R.string.profile_add), a.getString(R.string.profile_add_hint), null, () -> a.addProfile(() -> apply(PANE)));
        if (Profiles.several(a)) {
            toggle(people, "profileAsk", R.string.profile_ask, R.string.profile_ask_hint, Profiles.askOnStart(a),
                    () -> { Profiles.setAskOnStart(a, !Profiles.askOnStart(a)); apply(PANE); });
        }

        // The Home button first on this tab: it's what makes Phone TV the TV's home screen.
        LinearLayout homeGroup = group(R.string.set_group_home_app);
        if (a.tvDevice && !BuildConfig.STORE) {
            // TVs have no "choose Home app" setting; the opt-in HomeKeeperService stands in for it.
            boolean on = a.homeKeeperEnabled();
            action(homeGroup, "keeper", a.getString(on ? R.string.settings_keeper_on : R.string.settings_keeper_off),
                    a.getString(R.string.set_keeper_hint), null, a::explainHomeKeeper);
            if (!on && SelfSetup.available()) action(homeGroup, "keeperSelf", a.getString(R.string.self_setup_title), a.getString(R.string.self_setup_hint), null, a::selfSetup);
            if (on) {
                action(homeGroup, "keeperPause", a.getString(R.string.settings_keeper_pause), null, null, () -> {
                    prefs.pauseKeeper(System.currentTimeMillis() + 60_000);
                    a.toast(a.getString(R.string.keeper_paused));
                    a.moveTaskToBack(true);
                });
            }
        } else {
            action(homeGroup, "home", a.getString(R.string.settings_home), a.getString(R.string.set_home_app_hint),
                    a.isDefaultHome() ? a.getString(R.string.on) : null,
                    () -> { if (!a.startSafely(new Intent(Settings.ACTION_HOME_SETTINGS))) a.startSafely(new Intent(Settings.ACTION_SETTINGS)); });
        }


        LinearLayout banner = group(R.string.set_group_banner);
        toggle(banner, "hero", R.string.set_hero, R.string.set_hero_hint, prefs.showHero(),
                () -> { prefs.setShowHero(!prefs.showHero()); apply(HOME_SCREEN); });
        choice(banner, "heroLayout", R.string.set_hero_layout, R.string.set_hero_layout_hint,
                names(R.string.hero_layout_left, R.string.hero_layout_right, R.string.hero_layout_full),
                prefs.heroLayout() % 3, i -> { prefs.setHeroLayout(i); apply(HOME_SCREEN); });
        choice(banner, "heroTrailer", R.string.set_trailer, R.string.set_trailer_hint,
                names(R.string.off, R.string.trailer_muted, R.string.trailer_sound),
                prefs.heroTrailer() % 3, i -> { prefs.setHeroTrailer(i); apply(HOME_SCREEN); });
        String mood = prefs.heroMood();
        action(banner, "tune", a.getString(R.string.set_tune), a.getString(R.string.set_tune_hint),
                mood.isEmpty() ? a.getString(R.string.set_tune_trending) : mood, a::tuneHero);

        LinearLayout shelves = group(R.string.set_group_shelves);
        toggle(shelves, "tiles", R.string.set_tiles, R.string.set_tiles_hint, prefs.tvStyleTiles(),
                () -> { prefs.setTvStyleTiles(!prefs.tvStyleTiles()); apply(HOME_SCREEN); });
        toggle(shelves, "labels", R.string.set_labels, R.string.set_labels_hint, prefs.posterLabels(),
                () -> { prefs.setPosterLabels(!prefs.posterLabels()); apply(HOME_SCREEN); });
        toggle(shelves, "wide", R.string.set_wide, R.string.set_wide_hint, prefs.wideCards(),
                () -> { prefs.setWideCards(!prefs.wideCards()); apply(HOME_SCREEN); });
        choice(shelves, "cardSize", R.string.set_card_size, 0, names(R.string.size_compact, R.string.size_standard, R.string.size_large),
                prefs.cardSize(), i -> { prefs.setCardSize(i); apply(HOME_SCREEN); });
        String[] sizes = new String[Prefs.APP_SIZES.length];
        for (int i = 0; i < sizes.length; i++) sizes[i] = Prefs.APP_SIZES[i] + "%";
        choice(shelves, "smallApps", R.string.set_app_size, R.string.set_app_size_hint, sizes, prefs.appSize(), i -> { prefs.setAppSize(i); apply(HOME_SCREEN); });
        String[] delays = new String[Prefs.EXPAND_DELAYS.length];
        int current = 0;
        for (int i = 0; i < delays.length; i++) {
            int seconds = Prefs.EXPAND_DELAYS[i];
            delays[i] = seconds == 0 ? a.getString(R.string.off) : a.getString(R.string.set_seconds, seconds);
            if (seconds == prefs.expandDelay()) current = i;
        }
        choice(shelves, "expand", R.string.set_expand, R.string.set_expand_hint, delays, current,
                i -> { prefs.setExpandDelay(Prefs.EXPAND_DELAYS[i]); apply(HOME_SCREEN); });

        LinearLayout rows = group(R.string.set_group_rows);
        // Listed in the order they appear on For you. OK on a row: hide or show it, or move it.
        for (String key : prefs.rowOrder(HomeActivity.ROW_ORDER)) {
            boolean plexRow = key.equals(HomeActivity.ROW_PLEX_CONTINUE) || key.equals(HomeActivity.ROW_PLEX_RECENT);
            if (plexRow && !a.plex.isLinked()) continue;
            if ((key.equals(HomeActivity.ROW_MEDIA_CONTINUE) || key.equals(HomeActivity.ROW_MEDIA_RECENT)) && !MediaServer.of(a).on()) continue;
            boolean guideRow = key.equals(HomeActivity.ROW_TV_CHANNELS) || key.equals(HomeActivity.ROW_TV_FILMS);
            if (guideRow && !a.guide.configured()) continue;
            action(rows, "row:" + key, a.getString(HomeActivity.rowLabel(key)), null,
                    a.getString(prefs.rowShown(key) ? R.string.row_state_on : R.string.row_state_off),
                    () -> a.arrangeRow(key, () -> apply(HOME_SCREEN)));
        }

        // The extra rows, kept together under "More" on For you. That part folds away on the page itself.
        LinearLayout more = group(R.string.set_group_more_rows);
        for (final String key : HomeActivity.MORE_ROWS) {
            toggle(more, "more:" + key, HomeActivity.rowLabel(key), 0, prefs.rowShown(key),
                    () -> { prefs.setRowShown(key, !prefs.rowShown(key)); apply(HOME_SCREEN); });
        }

        servicesGroup();

        int hidden = prefs.hiddenApps().size();
        if (hidden > 0) {
            LinearLayout appsGroup = group(R.string.set_group_apps);
            action(appsGroup, "unhide", a.getString(R.string.set_hidden_apps), a.getString(R.string.set_hidden_apps_hint),
                    String.valueOf(hidden), () -> { prefs.setHiddenApps(new ArrayList<>()); apply(HOME_SCREEN); });
        }
    }

    private void playback() {
        LinearLayout open = group(R.string.set_group_open);
        final String[] values = {Prefs.PLAY_ASK, Prefs.PLAY_HERE, Prefs.PLAY_STREMIO, Prefs.PLAY_NUVIO, Prefs.PLAY_PLEX};
        String[] labels = new String[values.length];
        int current = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = i == 0 ? a.getString(R.string.play_ask) : HomeActivity.playerName(values[i]);
            if (values[i].equals(prefs.playWith())) current = i;
        }
        choice(open, "player", R.string.set_player, R.string.set_player_hint, labels, current,
                i -> { prefs.setPlayWith(values[i]); apply(PANE); });
        toggle(open, "servicesFirst", R.string.set_services_first, R.string.set_services_first_hint, prefs.servicesFirst(),
                () -> { prefs.setServicesFirst(!prefs.servicesFirst()); apply(PANE); });

        if (a.plex.isLinked()) {
            choice(open, "plexPlayer", R.string.set_plex_player, R.string.set_plex_player_hint,
                    names(R.string.plex_player_app, R.string.plex_player_here),
                    prefs.plexPlaysHere() ? 1 : 0, i -> { prefs.setPlexPlaysHere(i == 1); apply(PANE); });
        }

        choice(open, "channelsJoin", R.string.set_channels_join, R.string.set_channels_join_hint,
                names(R.string.channels_join_start, R.string.channels_join_live),
                prefs.channelsJoinLive() ? 1 : 0, i -> { prefs.setChannelsJoinLive(i == 1); apply(PANE); });

        // Say plainly which of them Phone TV can actually see, so a missing app is no surprise later.
        List<String> found = new ArrayList<>(), missing = new ArrayList<>();
        for (String p : HomeActivity.PLAYERS) (a.playerPackage(p) != null ? found : missing).add(HomeActivity.playerName(p));
        StringBuilder status = new StringBuilder();
        if (!found.isEmpty()) status.append(a.getString(R.string.set_players_found, TextUtils.join(", ", found)));
        if (!missing.isEmpty()) {
            if (status.length() > 0) status.append('\n');
            status.append(a.getString(R.string.set_players_missing, TextUtils.join(", ", missing)));
        }
        info(open, status.toString());

        LinearLayout here = group(R.string.set_group_player);
        toggle(here, "autoPlay", R.string.set_autoplay, R.string.set_autoplay_hint, prefs.autoPlayFirst(),
                () -> { prefs.setAutoPlayFirst(!prefs.autoPlayFirst()); apply(PANE); });
        firstAddonRow(here);
        String words = prefs.autoPlayMatch();
        action(here, "autoPlayMatch", a.getString(R.string.set_autoplay_match), a.getString(R.string.set_autoplay_match_hint),
                words.isEmpty() ? a.getString(R.string.off) : words,
                () -> a.askText(R.string.set_autoplay_match, R.string.autoplay_match_help, prefs.autoPlayMatch(), typed -> { prefs.setAutoPlayMatch(typed); apply(PANE); }));
        String[] waits = new String[Prefs.AUTOPLAY_WAITS_MS.length];
        for (int i = 0; i < waits.length; i++) waits[i] = a.getString(R.string.seconds_n, new java.text.DecimalFormat("0.#").format(Prefs.AUTOPLAY_WAITS_MS[i] / 1000.0));
        choice(here, "autoPlayWait", R.string.set_autoplay_wait, R.string.set_autoplay_wait_hint, waits, prefs.autoPlayWait(),
                i -> { prefs.setAutoPlayWait(i); apply(PANE); });
        String[] reuse = new String[Prefs.REUSE_HOURS.length];
        int reuseAt = 0;
        for (int i = 0; i < reuse.length; i++) {
            int h = Prefs.REUSE_HOURS[i];
            reuse[i] = h == 0 ? a.getString(R.string.off) : h < 48 ? a.getString(R.string.hours_n, h) : a.getString(R.string.days_n, h / 24);
            if (h == prefs.reuseHours()) reuseAt = i;
        }
        choice(here, "reuseHours", R.string.set_reuse_link, R.string.set_reuse_link_hint, reuse, reuseAt,
                i -> { prefs.setReuseHours(Prefs.REUSE_HOURS[i]); apply(PANE); });
        LinearLayout filters = group(R.string.set_group_filters);
        toggle(filters, "hideCam", R.string.set_hide_cam, R.string.set_hide_cam_hint, prefs.hideCam(), () -> { prefs.setHideCam(!prefs.hideCam()); apply(PANE); });
        toggle(filters, "hide4k", R.string.set_hide_4k, R.string.set_hide_4k_hint, prefs.hide4k(), () -> { prefs.setHide4k(!prefs.hide4k()); apply(PANE); });
        toggle(filters, "hideHdr", R.string.set_hide_hdr, R.string.set_hide_hdr_hint, prefs.hideHdr(), () -> { prefs.setHideHdr(!prefs.hideHdr()); apply(PANE); });
        toggle(filters, "hideDv", R.string.set_hide_dv, R.string.set_hide_dv_hint, prefs.hideDv(), () -> { prefs.setHideDv(!prefs.hideDv()); apply(PANE); });
        String[] most = new String[Prefs.MAX_SOURCES.length];
        int mostAt = 0;
        for (int i = 0; i < most.length; i++) {
            most[i] = Prefs.MAX_SOURCES[i] == 0 ? a.getString(R.string.all) : String.valueOf(Prefs.MAX_SOURCES[i]);
            if (Prefs.MAX_SOURCES[i] == prefs.maxSources()) mostAt = i;
        }
        choice(filters, "maxSources", R.string.set_max_sources, R.string.set_max_sources_hint, most, mostAt,
                i -> { prefs.setMaxSources(Prefs.MAX_SOURCES[i]); apply(PANE); });
        int wanted = 0;
        for (int i = 0; i < Prefs.QUALITIES.length; i++) if (Prefs.QUALITIES[i] == prefs.preferredQuality()) wanted = i;
        choice(here, "quality", R.string.set_quality, R.string.set_quality_hint,
                new String[]{a.getString(R.string.quality_any), "4K", "1080p", "720p", "480p"}, wanted,
                i -> { prefs.setPreferredQuality(Prefs.QUALITIES[i]); apply(PANE); });
        toggle(here, "skipButton", R.string.set_skip_button, R.string.set_skip_button_hint, prefs.skipButton(),
                () -> { prefs.setSkipButton(!prefs.skipButton()); apply(PANE); });
        toggle(here, "openingCard", R.string.set_opening_card, R.string.set_opening_card_hint, prefs.openingCard(),
                () -> { prefs.setOpeningCard(!prefs.openingCard()); apply(PANE); });
        toggle(here, "endCard", R.string.set_end_card, R.string.set_end_card_hint, prefs.endCard(),
                () -> { prefs.setEndCard(!prefs.endCard()); apply(PANE); });
        toggle(here, "playbackDetails", R.string.set_playback_details, R.string.set_playback_details_hint, prefs.playbackDetails(),
                () -> { prefs.setPlaybackDetails(!prefs.playbackDetails()); apply(PANE); });
        toggle(here, "matchFrameRate", R.string.set_match_rate, R.string.set_match_rate_hint, prefs.matchFrameRate(),
                () -> { prefs.setMatchFrameRate(!prefs.matchFrameRate()); apply(PANE); });
        if (a.tvDevice) {
            toggle(here, "tunneling", R.string.set_tunneling, R.string.set_tunneling_hint, prefs.tunneling(),
                    () -> { prefs.setTunneling(!prefs.tunneling()); apply(PANE); });
        }
        if (Plugins.has(a, Plugins.ENGINE)) {
            toggle(here, "secondEngine", R.string.set_second_engine, R.string.set_second_engine_hint, prefs.secondEngine(),
                    () -> { prefs.setSecondEngine(!prefs.secondEngine()); apply(PANE); });
        }
        choice(here, "fastBuffering", R.string.set_fast_buffering, R.string.set_fast_buffering_hint,
                names(R.string.fast_auto, R.string.fast_always, R.string.fast_off),
                prefs.fastBuffering(), i -> { prefs.setFastBuffering(i); apply(PANE); });
        if (prefs.fastBuffering() != Prefs.FAST_OFF) {
            int lanes = 1;
            for (int i = 0; i < Prefs.CONNECTIONS.length; i++) if (Prefs.CONNECTIONS[i] == prefs.bufferConnections()) lanes = i;
            choice(here, "bufferConnections", R.string.set_connections, R.string.set_connections_hint,
                    new String[]{"2", "4", "6", "8"}, lanes,
                    i -> { prefs.setBufferConnections(Prefs.CONNECTIONS[i]); apply(PANE); });
        }
        final String[] langs = {"en", "es", "fr", "de", "it", "pt", "nl", "pl", "tr", "ru", "ar", "hi", "ja", "ko", "zh"};
        String[] langNames = new String[langs.length];
        int sub = 0, audio = 0;
        for (int i = 0; i < langs.length; i++) {
            langNames[i] = java.util.Locale.forLanguageTag(langs[i]).getDisplayLanguage();
            if (langs[i].equals(prefs.subtitleLanguage())) sub = i;
            if (langs[i].equals(prefs.audioLanguage())) audio = i;
        }
        choice(here, "subLang", R.string.set_sub_lang, R.string.set_sub_lang_hint, langNames, sub, i -> { prefs.setSubtitleLanguage(langs[i]); apply(PANE); });
        boolean ai = !prefs.aiKey().isEmpty();
        action(here, "aiKey", a.getString(R.string.set_ai_key), a.getString(R.string.set_ai_key_hint), ai ? a.getString(R.string.first_connected) : null,
                () -> a.askText(R.string.set_ai_key, R.string.ai_key_help, prefs.aiKey(), typed -> { prefs.setAiKey(typed); apply(PANE); }));
        if (ai) {
            action(here, "aiBase", a.getString(R.string.set_ai_base), a.getString(R.string.set_ai_base_hint), prefs.aiBase().isEmpty() ? "OpenAI" : prefs.aiBase().replaceFirst("https?://", ""),
                    () -> a.askText(R.string.set_ai_base, R.string.ai_base_help, prefs.aiBase(), typed -> { prefs.setAiBase(typed); apply(PANE); }));
            action(here, "aiModel", a.getString(R.string.set_ai_model), a.getString(R.string.set_ai_model_hint), prefs.aiModel().isEmpty() ? SubTranslate.DEFAULT_MODEL : prefs.aiModel(),
                    () -> a.askText(R.string.set_ai_model, R.string.ai_model_help, prefs.aiModel(), typed -> { prefs.setAiModel(typed); apply(PANE); }));
        }
        choice(here, "audioLang", R.string.set_audio_lang, R.string.set_audio_lang_hint, langNames, audio, i -> { prefs.setAudioLanguage(langs[i]); apply(PANE); });
        choice(here, "subSize", R.string.set_sub_size, R.string.set_sub_size_hint, names(R.string.size_compact, R.string.size_standard, R.string.size_large),
                prefs.subtitleSizeIndex(), i -> { prefs.setSubtitleSizeIndex(i); apply(PANE); });
        playerChoices(langs, langNames);

        if (Features.on(a, Features.MOVIES)) scenesGroup();
        if (Features.on(a, Features.HOME)) homeGroups();
    }

    /** The rest of the player's choices: second languages, how subtitles look, sound, the screen, next episodes, loading. */
    private void playerChoices(String[] langs, String[] langNames) {
        // Second languages: "none" first, then the same list.
        String[] seconds = new String[langs.length + 1];
        seconds[0] = a.getString(R.string.none);
        System.arraycopy(langNames, 0, seconds, 1, langNames.length);
        int sub2 = 0, audio2 = 0;
        for (int i = 0; i < langs.length; i++) {
            if (langs[i].equals(prefs.subtitleLanguage2())) sub2 = i + 1;
            if (langs[i].equals(prefs.audioLanguage2())) audio2 = i + 1;
        }

        LinearLayout subs = group(R.string.set_group_subtitles);
        choice(subs, "subLang2", R.string.set_sub_lang2, R.string.set_lang2_hint, seconds, sub2,
                i -> { prefs.setSubtitleLanguage2(i == 0 ? "" : langs[i - 1]); apply(PANE); });
        choice(subs, "subColour", R.string.set_sub_colour, 0, names(R.string.colour_white, R.string.colour_yellow, R.string.colour_cyan,
                R.string.colour_green, R.string.colour_amber), prefs.subColour(), i -> { prefs.setSubColour(i); apply(PANE); });
        choice(subs, "subBacking", R.string.set_sub_backing, 0, names(R.string.sub_back_none, R.string.sub_back_soft, R.string.sub_back_solid),
                prefs.subBacking(), i -> { prefs.setSubBacking(i); apply(PANE); });
        choice(subs, "subEdge", R.string.set_sub_edge, 0, names(R.string.sub_edge_shadow, R.string.sub_edge_outline, R.string.sub_edge_none),
                prefs.subEdge(), i -> { prefs.setSubEdge(i); apply(PANE); });
        choice(subs, "subHeight", R.string.set_sub_height, 0, names(R.string.sub_height_low, R.string.sub_height_normal, R.string.sub_height_raised, R.string.sub_height_high),
                prefs.subHeight(), i -> { prefs.setSubHeight(i); apply(PANE); });
        toggle(subs, "subTop", R.string.set_sub_top, R.string.set_sub_top_hint, prefs.subTop(),
                () -> { prefs.setSubTop(!prefs.subTop()); apply(PANE); });
        choice(subs, "subFont", R.string.set_sub_font, 0, names(R.string.sub_font_standard, R.string.sub_font_serif,
                R.string.sub_font_fixed, R.string.sub_font_narrow, R.string.sub_font_casual), prefs.subFont(), i -> { prefs.setSubFont(i); apply(PANE); });
        choice(subs, "subPick", R.string.set_sub_pick, R.string.set_sub_pick_hint, names(R.string.sub_pick_film, R.string.sub_pick_mine,
                R.string.sub_pick_forced), prefs.subPick(), i -> { prefs.setSubPick(i); apply(PANE); });
        toggle(subs, "subBold", R.string.set_sub_bold, 0, prefs.subBold(), () -> { prefs.setSubBold(!prefs.subBold()); apply(PANE); });
        toggle(subs, "subStripNotes", R.string.set_sub_notes, R.string.set_sub_notes_hint, prefs.subStripNotes(),
                () -> { prefs.setSubStripNotes(!prefs.subStripNotes()); apply(PANE); });

        LinearLayout sound = group(R.string.set_group_sound);
        choice(sound, "audioLang2", R.string.set_audio_lang2, R.string.set_lang2_hint, seconds, audio2,
                i -> { prefs.setAudioLanguage2(i == 0 ? "" : langs[i - 1]); apply(PANE); });
        String[] boosts = new String[Prefs.BOOSTS_DB.length];
        for (int i = 0; i < boosts.length; i++) boosts[i] = Prefs.BOOSTS_DB[i] == 0 ? a.getString(R.string.off) : "+" + Prefs.BOOSTS_DB[i] + " dB";
        tones(sound);
        choice(sound, "soundBoost", R.string.set_sound_boost, R.string.set_sound_boost_hint, boosts, prefs.soundBoost(), i -> { prefs.setSoundBoost(i); apply(PANE); });
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            toggle(sound, "nightMode", R.string.set_night_mode, R.string.set_night_mode_hint, prefs.nightMode(),
                    () -> { prefs.setNightMode(!prefs.nightMode()); apply(PANE); });
        }
        toggle(sound, "preferStereo", R.string.set_prefer_stereo, R.string.set_prefer_stereo_hint, prefs.preferStereo(),
                () -> { prefs.setPreferStereo(!prefs.preferStereo()); apply(PANE); });
        toggle(sound, "skipSilence", R.string.set_skip_silence, R.string.set_skip_silence_hint, prefs.skipSilence(),
                () -> { prefs.setSkipSilence(!prefs.skipSilence()); apply(PANE); });

        LinearLayout screen = group(R.string.set_group_player_screen);
        toggle(screen, "playerClock", R.string.set_player_clock, 0, prefs.playerClock(), () -> { prefs.setPlayerClock(!prefs.playerClock()); apply(PANE); });
        toggle(screen, "pauseDetails", R.string.set_pause_details, R.string.set_pause_details_hint, prefs.pauseDetails(),
                () -> { prefs.setPauseDetails(!prefs.pauseDetails()); apply(PANE); });

        toggle(screen, "skipPictures", R.string.set_skip_pictures, R.string.set_skip_pictures_hint, prefs.skipPictures(), () -> { prefs.setSkipPictures(!prefs.skipPictures()); apply(PANE); });
        LinearLayout next = group(R.string.set_group_next);
        String[] whens = new String[Prefs.END_CARD_SECONDS.length];
        int when = 0;
        for (int i = 0; i < whens.length; i++) {
            int sec = Prefs.END_CARD_SECONDS[i];
            whens[i] = sec == 0 ? a.getString(R.string.end_card_credits) : sec < 60 ? a.getString(R.string.end_card_seconds, sec) : a.getString(R.string.end_card_minutes, sec / 60);
            if (sec == prefs.endCardSeconds()) when = i;
        }
        choice(next, "endCardWhen", R.string.set_end_card_when, R.string.set_end_card_when_hint, whens, when,
                i -> { prefs.setEndCardSeconds(Prefs.END_CARD_SECONDS[i]); apply(PANE); });
        String[] stills = new String[Prefs.STILL_WATCHING.length];
        int still = 0;
        for (int i = 0; i < stills.length; i++) {
            int n = Prefs.STILL_WATCHING[i];
            stills[i] = n == 0 ? a.getString(R.string.never) : a.getString(R.string.still_after, n);
            if (n == prefs.stillWatchingAfter()) still = i;
        }
        toggle(next, "preloadNext", R.string.set_preload_next, R.string.set_preload_next_hint, prefs.preloadNext(),
                () -> { prefs.setPreloadNext(!prefs.preloadNext()); apply(PANE); });
        choice(next, "stillWatching", R.string.set_still_watching, R.string.set_still_watching_hint, stills, still,
                i -> { prefs.setStillWatchingAfter(Prefs.STILL_WATCHING[i]); apply(PANE); });

        LinearLayout loading = group(R.string.set_group_loading);
        choice(loading, "bufferSize", R.string.set_buffer_size, R.string.set_buffer_size_hint,
                names(R.string.buffer_standard, R.string.buffer_more, R.string.buffer_most), prefs.bufferSize(), i -> { prefs.setBufferSize(i); apply(PANE); });
    }

    /** Favorite scenes and top 10s: whether shared ones are posted on the site, under what name, and others' lists. */
    private void scenesGroup() {
        LinearLayout tens = group(R.string.set_group_scenes);
        toggle(tens, "scenesPost", R.string.set_scenes_post, R.string.set_scenes_post_hint, TopLists.posting(a),
                () -> { TopLists.setPosting(a, !TopLists.posting(a)); apply(PANE); });
        String shown = TopLists.shownName(a);
        action(tens, "scenesName", a.getString(R.string.set_scenes_name), a.getString(R.string.set_scenes_name_hint),
                shown.isEmpty() ? a.getString(R.string.set_scenes_name_none) : shown, () -> {
                    final android.widget.EditText box = new android.widget.EditText(a);
                    box.setSingleLine(true);
                    box.setText(TopLists.shownName(a));
                    box.setHint(R.string.scenes_post_name_hint);
                    a.keyboardOnSelect(box);
                    new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.set_scenes_name)
                            .setView(a.dialogForm(box))
                            .setPositiveButton(R.string.save, (d, w) -> { TopLists.setShownName(a, box.getText().toString()); apply(PANE); })
                            .setNegativeButton(R.string.cancel, null)
                            .show();
                });
        toggle(tens, "scenesOthers", R.string.set_scenes_others, R.string.set_scenes_others_hint, TopLists.fromOthers(a),
                () -> { TopLists.setFromOthers(a, !TopLists.fromOthers(a)); apply(PANE); });
    }

    /** Home Assistant (a room that dims, the viewer's own scenes, events for automations) and Philips Hue. */
    private void homeGroups() {
        LinearLayout home = group(R.string.set_group_ha);
        final HomeAssistant ha = HomeAssistant.of(a);
        if (!ha.connected()) {
            action(home, "haConnect", a.getString(R.string.set_ha_connect), a.getString(R.string.set_ha_connect_hint), null,
                    () -> HomeAssistantSetup.start(a));
        } else {
            action(home, "haRoom", a.getString(R.string.set_lights_room), a.getString(R.string.set_ha_room_hint),
                    ha.dims() ? ha.areaName() : a.getString(R.string.set_scenes_name_none), () -> HomeAssistantSetup.chooseRoom(a));
            String none = a.getString(R.string.set_scenes_name_none);
            action(home, "haPlaying", a.getString(R.string.set_ha_playing), null,
                    ha.runsName("playing").isEmpty() ? none : ha.runsName("playing"), () -> HomeAssistantSetup.chooseScene(a, "playing"));
            action(home, "haPaused", a.getString(R.string.set_ha_paused), null,
                    ha.runsName("paused").isEmpty() ? none : ha.runsName("paused"), () -> HomeAssistantSetup.chooseScene(a, "paused"));
            action(home, "haEnded", a.getString(R.string.set_ha_ended), null,
                    ha.runsName("ended").isEmpty() ? none : ha.runsName("ended"), () -> HomeAssistantSetup.chooseScene(a, "ended"));
            toggle(home, "haEvents", R.string.set_ha_events, R.string.set_ha_events_hint, ha.events(),
                    () -> { ha.setEvents(!ha.events()); apply(PANE); });
            action(home, "haForget", a.getString(R.string.set_ha_forget), ha.url(), null, () -> { ha.forget(); apply(PANE); });
        }

        // The room's lights, following what plays (a Philips Hue bridge on the home network).
        LinearLayout lights = group(R.string.set_group_lights);
        final Lights l = Lights.of(a);
        if (!l.connected()) {
            action(lights, "lightsConnect", a.getString(R.string.set_lights_connect), a.getString(R.string.set_lights_connect_hint), null,
                    () -> LightsSetup.start(a, () -> apply(PANE)));
        } else {
            action(lights, "lightsRoom", a.getString(R.string.set_lights_room), a.getString(R.string.set_lights_room_hint), l.roomName(),
                    () -> LightsSetup.chooseRoom(a, () -> apply(PANE)));
            choice(lights, "lightsMode", R.string.set_lights_mode, R.string.set_lights_mode_hint,
                    names(R.string.lights_dim, R.string.lights_off, R.string.lights_film, R.string.lights_leave),
                    l.mode() == Lights.LEAVE ? 3 : l.mode() - 1, i -> { l.setMode(new int[]{Lights.DIM, Lights.OFF, Lights.FILM, Lights.LEAVE}[i]); apply(PANE); });
            toggle(lights, "lightsPause", R.string.set_lights_pause, R.string.set_lights_pause_hint, l.upOnPause(),
                    () -> { l.setUpOnPause(!l.upOnPause()); apply(PANE); });
            action(lights, "lightsForget", a.getString(R.string.set_lights_forget), a.getString(R.string.set_lights_forget_hint, l.bridgeAddress()), null,
                    () -> { l.disconnect(); apply(PANE); });
        }
    }

    /** Stremio add-ons: what's installed, adding one by link, and bringing over a Stremio account's list. */
    private void addons() {
        if (partOff(Features.MOVIES)) return;
        LinearLayout add = group(R.string.set_group_add_addons);
        action(add, "addonAdd", a.getString(R.string.set_addon_add), a.getString(R.string.set_addon_add_hint), null, a::askAddonLinks);
        action(add, "addonStremio", a.getString(R.string.set_addon_stremio), a.getString(R.string.set_addon_stremio_hint), null, a::importStremioAddons);
        info(add, a.getString(R.string.set_addon_note));

        List<Addons.Addon> list = Addons.of(a).all();
        LinearLayout installed = group(R.string.set_group_installed_addons);
        if (list.isEmpty()) { info(installed, a.getString(R.string.set_addon_none)); return; }
        for (Addons.Addon addon : list) {
            List<String> what = new ArrayList<>();
            if (addon.resources.contains("stream")) what.add(a.getString(R.string.addon_streams));
            if (addon.resources.contains("subtitles")) what.add(a.getString(R.string.addon_subtitles));
            if (!addon.catalogs.isEmpty()) what.add(a.getString(R.string.addon_catalogs, addon.catalogs.size()));
            String hint = TextUtils.join(" · ", what) + (addon.version.isEmpty() ? "" : "  ·  v" + addon.version);
            action(installed, "addon:" + addon.base, addon.name, hint,
                    a.getString(addon.enabled ? R.string.addon_on : R.string.addon_off), () -> a.manageAddon(addon, () -> apply(PANE)));
        }
    }

    private void sources() {
        if (partOff(Features.MOVIES)) return;
        LinearLayout plexGroup = group(R.string.set_group_plex);
        action(plexGroup, "localVideos", a.getString(R.string.local_title), a.getString(R.string.local_hint), null, a::localVideos);
        action(plexGroup, "mediaServer", a.getString(R.string.media_server), a.getString(R.string.media_server_hint),
                MediaServer.of(a).on() ? MediaServer.of(a).name() : null, () -> a.mediaServer(() -> apply(PANE)));
        if (a.plex.isLinked()) {
            String profile = prefs.plexProfileName().isEmpty() ? a.getString(R.string.plex_profile_owner) : prefs.plexProfileName();
            action(plexGroup, "plexProfile", a.getString(R.string.set_plex_profile), a.getString(R.string.set_plex_profile_hint), profile, a::choosePlexProfile);
            String server = prefs.plexServerName().isEmpty() ? a.getString(R.string.plex_no_server_short) : prefs.plexServerName();
            action(plexGroup, "plexOff", a.getString(R.string.set_plex_disconnect), null, server, () -> { a.disconnectPlex(); apply(PANE); });
        } else {
            action(plexGroup, "plexOn", a.getString(R.string.settings_plex_connect), a.getString(R.string.set_plex_hint), null, a::linkPlex);
        }

        // The viewer's own TV guide: it feeds the "what's on" rows and puts real schedules on Channels.
        LinearLayout tv = group(R.string.set_group_tv_guide);
        action(tv, "guideAddress", a.getString(R.string.set_tv_guide_address), a.getString(R.string.set_tv_guide_address_hint),
                a.guide.status(), () -> a.guide.editAddress(() -> apply(HOME_SCREEN)));
        if (a.guide.ready()) {
            final List<String> groups = a.guide.groups();
            String[] names = new String[groups.size()];
            for (int i = 0; i < names.length; i++) names[i] = a.guide.groupName(groups.get(i));
            choice(tv, "guideGroup", R.string.set_tv_group, R.string.set_tv_group_hint, names, Math.max(0, groups.indexOf(prefs.epgGroup())),
                    i -> { a.guide.setGroup(groups.get(i)); apply(HOME_SCREEN); });
            action(tv, "guideChannels", a.getString(R.string.set_tv_channels), a.getString(R.string.set_tv_channels_hint, Epg.FAVOURITES),
                    a.getString(R.string.set_tv_channels_count, prefs.epgFavourites().size(), Epg.FAVOURITES), () -> a.guide.pickChannels(() -> apply(HOME_SCREEN)));
            action(tv, "guideUpdate", a.getString(R.string.set_tv_update), null, null, () -> a.guide.updateNow(() -> apply(HOME_SCREEN)));
        }

        if (Prefs.TORRENTS) downloads();

        LinearLayout lists = group(R.string.set_group_lists);
        if (a.trakt.signedIn()) {
            String who = prefs.traktAccount().isEmpty() ? a.getString(R.string.trakt_connected) : prefs.traktAccount();
            action(lists, "traktAccount", a.getString(R.string.set_trakt_signout), a.getString(R.string.set_trakt_account_hint), who, a::signOutTrakt);
            toggle(lists, "traktSend", R.string.set_trakt_send, R.string.set_trakt_send_hint, prefs.traktSendWatched(), () -> { prefs.setTraktSendWatched(!prefs.traktSendWatched()); apply(PANE); });
        } else {
            action(lists, "traktAccount", a.getString(R.string.set_trakt_signin), a.getString(R.string.set_trakt_account_hint), null, a::signInTrakt);
        }
        action(lists, "trakt", a.getString(R.string.set_trakt), a.getString(R.string.set_trakt_hint),
                a.trakt.isConfigured() ? a.getString(R.string.set_trakt_on, a.trakt.refs().size()) : a.getString(R.string.off), a::editTrakt);
        LinearLayout simkl = group(R.string.set_group_simkl);
        action(simkl, "simklId", a.getString(R.string.set_simkl_id), a.getString(R.string.set_simkl_id_hint),
                prefs.simklClientId().isEmpty() ? a.getString(R.string.off) : a.getString(R.string.on), () -> a.editSimklId(() -> apply(PANE)));
        if (a.simkl.signedIn()) {
            action(simkl, "simklAccount", a.getString(R.string.set_simkl_signout), a.getString(R.string.set_simkl_hint),
                    prefs.simklAccount().isEmpty() ? a.getString(R.string.trakt_connected) : prefs.simklAccount(), a::signOutSimkl);
            toggle(simkl, "simklWatching", R.string.set_simkl_watching, R.string.set_simkl_rows_hint, prefs.simklWatching(),
                    () -> { prefs.setSimklWatching(!prefs.simklWatching()); a.refreshTrakt(); apply(PANE); });
            toggle(simkl, "simklPlanned", R.string.set_simkl_planned, R.string.set_simkl_rows_hint, prefs.simklPlanned(),
                    () -> { prefs.setSimklPlanned(!prefs.simklPlanned()); a.refreshTrakt(); apply(PANE); });
            toggle(simkl, "simklOnHold", R.string.set_simkl_hold, R.string.set_simkl_rows_hint, prefs.simklOnHold(),
                    () -> { prefs.setSimklOnHold(!prefs.simklOnHold()); a.refreshTrakt(); apply(PANE); });
            toggle(simkl, "simklPaused", R.string.set_simkl_paused, R.string.set_simkl_paused_hint, prefs.simklPaused(),
                    () -> { prefs.setSimklPaused(!prefs.simklPaused()); a.refreshTraktPaused(); apply(PANE); });
        } else {
            action(simkl, "simklAccount", a.getString(R.string.set_simkl_signin), a.getString(R.string.set_simkl_hint), null, a::signInSimkl);
        }

        action(lists, "tmdb", a.getString(R.string.set_tmdb), a.getString(R.string.set_tmdb_hint),
                prefs.tmdbKey().isEmpty() ? a.getString(R.string.off) : a.getString(R.string.on), () -> a.editTmdb(() -> apply(PANE)));

        // TMDB, piece by piece: each thing it adds can be turned off, and its language chosen.
        if (!prefs.tmdbKey().isEmpty()) {
            LinearLayout tmdb = group(R.string.set_group_tmdb);
            String[][] parts = {
                    {Prefs.TMDB_RATING, a.getString(R.string.tmdb_use_rating)},
                    {Prefs.TMDB_MORE, a.getString(R.string.tmdb_use_more)},
                    {Prefs.TMDB_WHERE, a.getString(R.string.tmdb_use_where)},
                    {Prefs.TMDB_INFO, a.getString(R.string.tmdb_use_info)},
                    {Prefs.TMDB_ART, a.getString(R.string.tmdb_use_art)},
                    {Prefs.TMDB_TRAILERS, a.getString(R.string.tmdb_use_trailers)},
                    {Prefs.TMDB_COLLECTIONS, a.getString(R.string.tmdb_use_collections)},
            };
            for (String[] p : parts) {
                final String part = p[0];
                toggleRow(tmdb, "tmdbUse:" + part, p[1], null, prefs.tmdbUses(part), () -> { prefs.setTmdbUses(part, !prefs.tmdbUses(part)); apply(PANE); });
            }
            final String[] tags = {"", "en-US", "en-GB", "fr-FR", "fr-CA", "es-ES", "es-MX", "pt-BR", "de-DE", "it-IT", "ru-RU", "ja-JP", "ko-KR", "zh-CN", "hi-IN", "ar-SA"};
            String[] labels = new String[tags.length];
            int at = 0;
            for (int i = 0; i < tags.length; i++) {
                labels[i] = tags[i].isEmpty() ? a.getString(R.string.lang_device) : java.util.Locale.forLanguageTag(tags[i]).getDisplayName();
                if (tags[i].equals(prefs.tmdbLanguage())) at = i;
            }
            choice(tmdb, "tmdbLanguage", R.string.tmdb_language, R.string.tmdb_language_hint, labels, at,
                    i -> { prefs.setTmdbLanguage(tags[i]); apply(PANE); });
        }

        // MDBList: every rating in one place, shown in the viewer's order.
        LinearLayout mdb = group(R.string.set_group_mdb);
        action(mdb, "mdbKey", a.getString(R.string.mdb_title), a.getString(R.string.mdb_hint),
                prefs.mdbKey().isEmpty() ? a.getString(R.string.off) : a.getString(R.string.on), () -> a.editMdbKey(() -> apply(PANE)));
        if (!prefs.mdbKey().isEmpty()) {
            for (String src : prefs.mdbOrder()) {
                final String one = src;
                toggleRow(mdb, "mdbShow:" + src, MdbList.label(src), null, prefs.mdbShows(src), () -> { prefs.setMdbShows(one, !prefs.mdbShows(one)); apply(PANE); });
            }
            action(mdb, "mdbOrder", a.getString(R.string.mdb_order_title), a.getString(R.string.mdb_order_hint), null, () -> a.orderRatings(() -> apply(PANE)));
            toggle(mdb, "mdbOnBanner", R.string.mdb_on_banner, R.string.mdb_on_banner_hint, prefs.mdbOnBanner(),
                    () -> { prefs.setMdbOnBanner(!prefs.mdbOnBanner()); apply(HOME_SCREEN); });
        }
        action(lists, "refresh", a.getString(R.string.settings_refresh), a.getString(R.string.set_refresh_hint), null,
                () -> { a.toast(a.getString(R.string.refreshing)); a.refreshContent(); });
    }

    /** The viewer's own download service, and what happens to a torrent without one. */
    private void downloads() {
        LinearLayout service = group(R.string.set_group_debrid);
        final java.util.List<String> in = Debrid.signedIn(prefs);
        for (final String each : Debrid.SERVICES) {
            boolean signed = !prefs.debridKey(each).isEmpty();
            String who = prefs.debridAccount(each);
            action(service, "debrid:" + each, Debrid.name(each), a.getString(signed ? R.string.debrid_row_in : R.string.debrid_row_out),
                    signed ? (who.isEmpty() ? a.getString(R.string.on) : who) : a.getString(R.string.off), () -> a.debridAccount(each, () -> apply(PANE)));
        }
        if (in.size() > 1) {
            String[] names = new String[in.size() + 1];
            names[0] = a.getString(R.string.debrid_first_any);
            for (int i = 0; i < in.size(); i++) names[i + 1] = Debrid.name(in.get(i));
            int chosen = prefs.debridFirst().isEmpty() ? 0 : Math.max(0, in.indexOf(prefs.debridFirst()) + 1);
            choice(service, "debridFirst", R.string.debrid_first, R.string.debrid_first_hint, names, chosen,
                    i -> { prefs.setDebridFirst(i == 0 ? "" : in.get(i - 1)); apply(PANE); });
        }
        toggle(service, "torrentsHere", R.string.set_torrents_here, in.isEmpty() ? R.string.set_torrents_here_hint : R.string.set_torrents_here_hint_service,
                prefs.torrentsHere(), () -> {
                    prefs.setTorrentsHere(!prefs.torrentsHere());
                    apply(PANE);
                    // Switched on without the engine that does it: offered there and then.
                    if (prefs.torrentsHere() && !Plugins.has(a, Plugins.TORRENTS)) a.offerPlugin(Plugins.TORRENTS);
                });
        if (prefs.torrentsHere()) {
            toggle(service, "torrentSharing", R.string.set_torrent_sharing, R.string.set_torrent_sharing_hint, prefs.torrentSharing(),
                    () -> { prefs.setTorrentSharing(!prefs.torrentSharing()); apply(PANE); });
        }
    }

    /** What a newcomer sets up, in the order most people do it, and where each thing lives in Settings. */
    private static final int[][] GUIDE = {
            // title, directions, the section to open (-1 for none)
            {R.string.guide_apps, R.string.guide_apps_how, PLAYBACK},
            {R.string.guide_addons, R.string.guide_addons_how, ADDONS},
            {R.string.guide_debrid, R.string.guide_debrid_how, SOURCES},
            {R.string.guide_plex, R.string.guide_plex_how, SOURCES},
            {R.string.guide_tv, R.string.guide_tv_how, SOURCES},
            {R.string.guide_live, R.string.guide_live_how, LIVE},
            {R.string.guide_lists, R.string.guide_lists_how, SOURCES},
            {R.string.guide_house, R.string.guide_house_how, SYSTEM},
            {R.string.guide_player, R.string.guide_player_how, PLAYBACK},
            {R.string.guide_home, R.string.guide_home_how, SYSTEM},
            {R.string.guide_remote, R.string.guide_remote_how, -1},
    };

    /** A list of things to set up; picking one gives its directions and a way straight to it. */
    private void showGuide() {
        final List<int[]> topics = new ArrayList<>();
        for (int[] t : GUIDE) if (Prefs.TORRENTS || t[0] != R.string.guide_debrid) topics.add(t);
        String[] titles = new String[topics.size()];
        for (int i = 0; i < titles.length; i++) titles[i] = a.getString(topics.get(i)[0]);
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.guide_title)
                .setItems(titles, (d, which) -> {
                    int[] topic = topics.get(which);
                    boolean elsewhere = topic[2] >= 0;
                    a.showNotice(a.getString(topic[0]), a.getString(topic[1]),
                            elsewhere ? new String[]{a.getString(R.string.guide_go, a.getString(SECTION_NAMES[topic[2]])), a.getString(R.string.guide_back)}
                                    : new String[]{a.getString(R.string.guide_back)},
                            elsewhere ? new Runnable[]{() -> select(topic[2]), this::showGuide} : new Runnable[]{this::showGuide});
                }).show();
    }
    // ================================================================ Live TV

    /** Names for the buttons and what they can do, in the order {@link LiveSet} lists them. */
    private static final int[] KEY_NAMES = {R.string.key_ok, R.string.key_ok_held, R.string.key_up, R.string.key_down, R.string.key_left, R.string.key_left_held,
            R.string.key_right, R.string.key_right_held, R.string.key_back, R.string.key_back_held, R.string.key_rewind, R.string.key_forward, R.string.key_menu,
            R.string.key_menu_held, R.string.key_ch_up, R.string.key_ch_down, R.string.key_info, R.string.key_play, R.string.key_red, R.string.key_green,
            R.string.key_yellow, R.string.key_blue};
    private static final int[] DOES = {R.string.does_next, R.string.does_prev, R.string.does_list, R.string.does_guide, R.string.does_groups, R.string.does_last,
            R.string.does_recent, R.string.does_info, R.string.does_buttons, R.string.does_menu, R.string.does_options, R.string.does_fav, R.string.does_pause,
            R.string.does_subs, R.string.does_sound, R.string.does_picture, R.string.does_search, R.string.does_back, R.string.does_on, R.string.does_peek_up,
            R.string.does_peek_down, R.string.does_leave, R.string.does_none};

    /** Bass, voices and treble. */
    private void tones(LinearLayout in) {
        String[] which = {"low", "mid", "high"}, db = new String[Prefs.TONES_DB.length];
        int[] titles = {R.string.set_tone_low, R.string.set_tone_mid, R.string.set_tone_high};
        for (int i = 0; i < db.length; i++) db[i] = Prefs.TONES_DB[i] == 0 ? a.getString(R.string.set_tone_flat) : (Prefs.TONES_DB[i] > 0 ? "+" : "") + Prefs.TONES_DB[i] + " dB";
        for (int t = 0; t < 3; t++) {
            final String key = which[t];
            int at = 3;
            for (int i = 0; i < db.length; i++) if (Prefs.TONES_DB[i] == prefs.tone(key)) at = i;
            choice(in, "tone." + key, titles[t], t == 0 ? R.string.set_tone_hint : 0, db, at, i -> { prefs.setTone(key, Prefs.TONES_DB[i]); apply(PANE); });
        }
    }

    /** The remote's spare buttons: the ones with a job, and a way to give one to another. */
    private void buttons() {
        LinearLayout g = group(R.string.set_group_buttons);
        for (java.util.Map.Entry<Integer, String> e : RemoteButtons.all(prefs.raw()).entrySet())
            action(g, "button." + e.getKey(), RemoteButtons.name(e.getKey()), null, a.buttonJob(e.getValue()), () -> a.pickJob(e.getKey(), () -> apply(PANE)));
        action(g, "button.new", a.getString(R.string.button_add), a.getString(R.string.button_add_hint), null, () -> a.learnButton(() -> apply(PANE)));
    }

    /** One of Live TV's on and off choices. */
    private void flip(LinearLayout in, String key, int title, int hint) {
        LiveSet set = new LiveSet(a);
        toggle(in, "live." + key, title, hint, set.on(key), () -> { set.set(key, set.on(key) ? 0 : 1); apply(PANE); });
    }

    /** One of Live TV's choices between a few numbers. */
    private void pick(LinearLayout in, String key, int title, int hint, int[] values, String[] names) {
        LiveSet set = new LiveSet(a);
        int at = 0;
        for (int i = 0; i < values.length; i++) if (values[i] == set.num(key)) at = i;
        choice(in, "live." + key, title, hint, names, at, i -> { set.set(key, values[i]); apply(PANE); });
    }

    /** "5 s", "12 h": numbers in one unit; nought says what it means instead. */
    private String[] counted(int unit, int zero, int... values) {
        String[] out = new String[values.length];
        for (int i = 0; i < out.length; i++) out[i] = values[i] == 0 && zero != 0 ? a.getString(zero) : a.getString(unit, values[i]);
        return out;
    }

    /** Live TV: the remote's buttons, the guide, the lists and the panel, and how often it all is fetched. */
    private void live() {
        if (partOff(Features.LIVE)) return;
        final LiveSet set = new LiveSet(a);

        LinearLayout remote = group(R.string.set_group_live_remote);
        choice(remote, "live.style", R.string.set_live_buttons, R.string.set_live_buttons_hint, names(R.string.live_buttons_box, R.string.live_buttons_earlier),
                set.num("style"), i -> { set.set("style", i); apply(PANE); });
        if (set.box()) {
            action(remote, "live.keys", a.getString(R.string.set_live_keys), a.getString(R.string.set_live_keys_hint), a.getString(set.ownKeys() ? R.string.live_keys_own : R.string.live_keys_usual), this::chooseKey);
            if (set.ownKeys()) action(remote, "live.keysBack", a.getString(R.string.set_live_keys_reset), null, null, () -> { set.resetKeys(); apply(PANE); });
        }
        int[] skips = {5, 10, 15, 30, 60};
        pick(remote, "skip", R.string.set_live_skip, R.string.set_live_skip_hint, skips, counted(R.string.short_seconds, 0, skips));
        if (set.box()) flip(remote, "twice", R.string.set_live_twice, R.string.set_live_twice_hint);

        LinearLayout begin = group(R.string.set_group_live_start);
        flip(begin, "last", R.string.set_live_last, R.string.set_live_last_hint);
        flip(begin, "vod", R.string.set_live_vod, R.string.set_live_vod_hint);
        flip(begin, "listsAtStart", R.string.set_live_lists_start, 0);
        int[] hours = {6, 12, 24, 72};
        pick(begin, "listsEvery", R.string.set_live_lists_every, 0, hours, counted(R.string.short_hours, 0, hours));

        LinearLayout guide = group(R.string.set_group_live_guide);
        choice(guide, "liveLayout", R.string.set_live_layout, R.string.set_live_layout_hint, names(R.string.live_layout_guide, R.string.live_layout_cards),
                prefs.liveLayout(), i -> { prefs.setLiveLayout(i); apply(HOME_SCREEN); });
        flip(guide, "preview", R.string.set_live_preview, R.string.set_live_preview_hint);
        flip(guide, "stay", R.string.set_live_stay, R.string.set_live_stay_hint);
        flip(guide, "previewPlay", R.string.set_live_preview_play, R.string.set_live_preview_play_hint);
        if (set.box()) flip(guide, "backNow", R.string.set_live_back_now, 0);
        flip(guide, "twoLines", R.string.set_live_two_lines, 0);
        flip(guide, "bigLogos", R.string.set_live_big_logos, 0);
        flip(guide, "tags", R.string.set_live_tags, 0);
        flip(guide, "catchIcon", R.string.set_live_catch_icon, R.string.set_live_catch_icon_hint);
        flip(guide, "timeLine", R.string.set_live_time_line, 0);
        int[] days = {0, 1, 2, 3, 7};
        pick(guide, "past", R.string.set_live_past, R.string.set_live_past_hint, days, counted(R.string.short_days, R.string.live_none, days));
        int[] every = {3, 6, 12, 24};
        pick(guide, "guideEvery", R.string.set_live_guide_every, 0, every, counted(R.string.short_hours, 0, every));
        flip(guide, "guideAtStart", R.string.set_live_guide_start, 0);
        if (Iptv.of(a).any()) {
            long at = LiveGuide.of(a).fetchedAt();
            String when = LiveGuide.of(a).busy() ? a.getString(R.string.live_guide_loading) : at == 0 ? a.getString(R.string.live_never)
                    : android.text.format.DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString();
            action(guide, "live.again", a.getString(R.string.set_live_again), null, when, () -> {
                LiveGuide.of(a).again(() -> { a.toast(a.getString(LiveGuide.of(a).any() ? R.string.live_guide_updated : R.string.live_guide_none)); if (root.isAttachedToWindow()) fillPane(); });
                apply(PANE);
            });
            action(guide, "live.clear", a.getString(R.string.set_live_clear), null, null, () -> { LiveGuide.of(a).clear(); apply(PANE); });
        }

        LinearLayout bells = group(R.string.set_live_reminders);
        final List<Reminders.Item> set2 = new Reminders(a).all();
        action(bells, "live.reminders", a.getString(R.string.set_live_reminders), a.getString(R.string.set_live_reminders_hint),
                set2.isEmpty() ? a.getString(R.string.live_none) : String.valueOf(set2.size()), this::reminders);
        int[] before = {0, 2, 5, 10};
        LiveSet leads = set;
        int lead = 0;
        for (int i = 0; i < before.length; i++) if (before[i] == set.num("remind")) lead = i;
        choice(bells, "live.remind", R.string.set_live_remind_before, 0, counted(R.string.short_minutes, R.string.remind_at_start, before), lead,
                i -> { leads.set("remind", before[i]); ReminderAlarm.arm(a); apply(PANE); });
        if (android.os.Build.VERSION.SDK_INT >= 31 && !BuildConfig.STORE && !ReminderAlarm.exact(a)) {
            action(bells, "live.exact", a.getString(R.string.set_live_exact), a.getString(R.string.set_live_exact_hint), null, () -> {
                try { a.startActivity(new android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:" + a.getPackageName()))); }
                catch (RuntimeException noSuchPage) { a.toast(a.getString(R.string.set_live_exact_none)); }
            });
        }

        LinearLayout house = group(R.string.home_server);
        toggle(house, "live.home", R.string.home_server, R.string.home_server_hint, a.prefs.homeServer(), () -> { a.prefs.setHomeServer(!a.prefs.homeServer()); HomeServer.follow(a); apply(PANE); });
        if (HomeServer.on()) action(house, "live.home.open", a.getString(R.string.home_server_open), null, null, a::showHomeServer);

        LinearLayout lists = group(R.string.set_group_live_channels);
        choice(lists, "live.sort", R.string.set_live_sort, 0, names(R.string.live_sort_listed, R.string.live_sort_name, R.string.live_sort_number, R.string.live_sort_watched),
                set.num("sort"), i -> { set.set("sort", i); apply(PANE); });
        choice(lists, "live.groupSort", R.string.set_live_group_sort, 0, names(R.string.live_sort_listed, R.string.live_sort_name), set.num("groupSort"), i -> { set.set("groupSort", i); apply(PANE); });
        flip(lists, "showFav", R.string.set_live_show_fav, 0);
        flip(lists, "showRecent", R.string.set_live_show_recent, 0);
        flip(lists, "showAll", R.string.set_live_show_all, 0);
        flip(lists, "numbers", R.string.set_live_numbers, 0);
        action(lists, "live.trims", a.getString(R.string.set_live_trims), a.getString(R.string.set_live_trims_hint), set.trims().isEmpty() ? a.getString(R.string.live_none) : set.trims(), this::askTrims);
        flip(lists, "listShows", R.string.set_live_list_shows, 0);
        flip(lists, "listAbout", R.string.set_live_list_about, 0);
        flip(lists, "listStay", R.string.set_live_list_stay, 0);
        flip(lists, "listPlay", R.string.set_live_list_play, 0);
        int[] many = {5, 10, 15, 20};
        pick(lists, "recentCount", R.string.set_live_recent_count, 0, many, new String[]{"5", "10", "15", "20"});
        int[] wait = {0, 10, 30, 60};
        pick(lists, "recentAfter", R.string.set_live_recent_after, 0, wait, counted(R.string.short_seconds, R.string.live_at_once, wait));

        LinearLayout panel = group(R.string.set_group_live_panel);
        choice(panel, "live.panelTop", R.string.set_live_panel_at, 0, names(R.string.live_at_bottom, R.string.live_at_top), set.num("panelTop"), i -> { set.set("panelTop", i); apply(PANE); });
        int[] secs = {3, 6, 10, 20};
        pick(panel, "panelSecs", R.string.set_live_panel_secs, 0, secs, counted(R.string.short_seconds, 0, secs));
        flip(panel, "panelClock", R.string.set_live_panel_clock, 0);
        flip(panel, "panelAbout", R.string.set_live_panel_about, 0);
        flip(panel, "panelFacts", R.string.set_live_panel_facts, 0);
        flip(panel, "panelGroup", R.string.set_live_panel_group, 0);
        choice(panel, "live.clock", R.string.set_live_clock, 0, names(R.string.off, R.string.live_clock_right, R.string.live_clock_left), set.num("clock"), i -> { set.set("clock", i); apply(PANE); });
        action(panel, "live.menu", a.getString(R.string.set_live_menu), null, null, this::chooseMenu);

        LinearLayout keep = group(R.string.set_group_live_history);
        choice(keep, "liveHistory", R.string.set_live_history, R.string.set_live_history_hint, names(R.string.keep_yes, R.string.keep_ask, R.string.keep_no), prefs.liveKeep(), i -> { prefs.setLiveKeep(i); apply(PANE); });
        if (prefs.liveHistory()) {
            String[] marks = new String[LiveWatch.MARKS.length];
            int at = 1;
            for (int i = 0; i < marks.length; i++) {
                marks[i] = a.getString(R.string.set_live_after_minutes, LiveWatch.MARKS[i]);
                if (LiveWatch.MARKS[i] == prefs.liveWatchedAfter()) at = i;
            }
            choice(keep, "liveAfter", R.string.set_live_after, R.string.set_live_after_hint, marks, at, i -> { prefs.setLiveWatchedAfter(LiveWatch.MARKS[i]); apply(PANE); });
            toggle(keep, "liveNotices", R.string.set_live_notices, R.string.set_live_notices_hint, prefs.liveNotices(), () -> { prefs.setLiveNotices(!prefs.liveNotices()); apply(PANE); });
            if (a.trakt.signedIn()) toggle(keep, "liveTrakt", R.string.set_live_trakt, R.string.set_live_trakt_hint, prefs.liveToTrakt(), () -> { prefs.setLiveToTrakt(!prefs.liveToTrakt()); apply(PANE); });
        }
    }

    /** Every button and what it does; picking one asks what it should do instead. */
    private void chooseKey() {
        final LiveSet set = new LiveSet(a);
        final String[] keys = LiveSet.keys();
        String[] lines = new String[keys.length];
        for (int i = 0; i < keys.length; i++) lines[i] = a.getString(KEY_NAMES[i]) + ":  " + a.getString(DOES[java.util.Arrays.asList(LiveSet.ACTIONS).indexOf(set.does(keys[i]))]);
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.set_live_keys)
                .setItems(lines, (d, which) -> chooseDoes(set, keys[which], KEY_NAMES[which]))
                .setNegativeButton(R.string.close, null).show();
    }

    private void chooseDoes(final LiveSet set, final String key, int name) {
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(name)
                .setSingleChoiceItems(names(DOES), java.util.Arrays.asList(LiveSet.ACTIONS).indexOf(set.does(key)), (d, which) -> {
                    set.setKey(key, LiveSet.ACTIONS[which]);
                    d.dismiss();
                    apply(PANE);
                    chooseKey();
                })
                .setNegativeButton(R.string.cancel, (d, w) -> chooseKey()).show();
    }

    /** Every reminder; a press takes one off. */
    private void reminders() {
        final List<Reminders.Item> all = new Reminders(a).all();
        if (all.isEmpty()) { a.toast(a.getString(R.string.remind_none)); return; }
        String[] lines = new String[all.size()];
        for (int i = 0; i < lines.length; i++) {
            Reminders.Item it = all.get(i);
            lines[i] = it.title + "\n" + android.text.format.DateUtils.formatDateTime(a, it.start, android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY
                    | android.text.format.DateUtils.FORMAT_ABBREV_ALL | android.text.format.DateUtils.FORMAT_SHOW_TIME) + "  " + it.channelName;
        }
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.remind_press_to_remove)
                .setItems(lines, (d, which) -> {
                    new Reminders(a).remove(all.get(which));
                    ReminderAlarm.arm(a);
                    a.toast(a.getString(R.string.remind_removed, all.get(which).title));
                    apply(PANE);
                })
                .setNegativeButton(R.string.close, null).show();
    }

    private void chooseMenu() {
        final LiveSet set = new LiveSet(a);
        final boolean[] on = new boolean[LiveSet.MENU_ITEMS.length];
        for (int i = 0; i < on.length; i++) on[i] = set.on(LiveSet.MENU_ITEMS[i]);
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.set_live_menu)
                .setMultiChoiceItems(names(R.string.live_search, R.string.live_tv_guide, R.string.live_channel_list, R.string.live_history, R.string.player_subtitles, R.string.live_sound, R.string.live_picture, R.string.live_add_favorite),
                        on, (d, which, checked) -> on[which] = checked)
                .setPositiveButton(android.R.string.ok, (d, w) -> { for (int i = 0; i < on.length; i++) set.set(LiveSet.MENU_ITEMS[i], on[i] ? 1 : 0); })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void askTrims() {
        final LiveSet set = new LiveSet(a);
        final android.widget.EditText box = new android.widget.EditText(a);
        box.setSingleLine(true);
        box.setText(set.trims());
        box.setHint(R.string.set_live_trims_example);
        FrameLayout frame = new FrameLayout(a);
        frame.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0);
        frame.addView(box);
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.set_live_trims).setView(frame)
                .setPositiveButton(android.R.string.ok, (d, w) -> { set.setTrims(box.getText().toString().trim()); apply(HOME_SCREEN); })
                .setNegativeButton(R.string.cancel, null).show();
    }


    /** A section that belongs to a part that is switched off says so, with the way to switch it on. */
    private boolean partOff(String part) {
        if (Features.on(a, part)) return false;
        LinearLayout off = group(Features.name(part));
        action(off, "partOn:" + part, a.getString(R.string.part_turn_on, a.getString(Features.name(part))), a.getString(Features.about(part)), null,
                () -> { Features.set(a, part, true); a.partsChanged(); apply(EVERYTHING); });
        return true;
    }

    private void system() {
        // What Phone TV is made of: each part on or off, and the set-up guide to run again.
        LinearLayout parts = group(R.string.set_group_parts);
        for (final String part : Features.ALL) {
            toggle(parts, "part:" + part, Features.name(part), Features.about(part), Features.on(a, part),
                    () -> { Features.set(a, part, !Features.on(a, part)); a.partsChanged(); apply(EVERYTHING); });
        }
        action(parts, "setupGuide", a.getString(R.string.first_run), a.getString(R.string.first_run_hint), null, () -> a.showPage(new SetupGuide(a, false)));
        // The heavy pieces, added only where they're wanted.
        // The store edition has every engine built in, and the store does the installing.
        LinearLayout plugins = BuildConfig.STORE ? null : group(R.string.set_group_plugins);
        if (plugins != null) for (final String plugin : Plugins.ALL) {
            if (!Plugins.madeFor(plugin)) continue;
            final boolean here = Plugins.has(a, plugin);
            action(plugins, "plugin:" + plugin, a.getString(Plugins.name(plugin)), a.getString(Plugins.about(plugin)),
                    a.getString(here ? R.string.plugin_installed : R.string.plugin_add), () -> {
                        if (!here) { a.changePlugin(plugin, true); return; }
                        a.showNotice(a.getString(Plugins.name(plugin)), a.getString(R.string.plugin_remove_body),
                                new String[]{a.getString(R.string.plugin_remove), a.getString(R.string.cancel)},
                                new Runnable[]{() -> a.changePlugin(plugin, false), null});
                    });
        }
        LinearLayout langs = group(R.string.set_group_language);
        choice(langs, "language", R.string.set_language, R.string.set_language_hint, Lang.names(a), Lang.chosenIndex(a), i -> Lang.choose(a, i));

        LinearLayout help = group(R.string.set_group_help);
        action(help, "guide", a.getString(R.string.guide_title), a.getString(R.string.guide_hint), null, this::showGuide);
        toggle(help, "speedReadout", R.string.set_speed, R.string.set_speed_hint, prefs.speedReadout(),
                () -> { prefs.setSpeedReadout(!prefs.speedReadout()); a.showSpeed(prefs.speedReadout()); apply(PANE); });

        LinearLayout device = group(R.string.set_group_device);
        action(device, "deviceSettings", a.getString(R.string.set_device_settings), a.getString(R.string.set_device_settings_hint), null,
                () -> { if (!a.startSafely(new Intent(Settings.ACTION_SETTINGS))) a.toast(a.getString(R.string.keeper_no_settings)); });
        java.util.List<TvInputs.Input> inputs = TvInputs.on(a);
        if (!inputs.isEmpty()) {
            action(device, "tvInputs", a.getString(R.string.set_inputs), a.getString(R.string.set_inputs_hint), String.valueOf(inputs.size()), () -> {
                String[] names = new String[inputs.size()];
                for (int i = 0; i < names.length; i++) names[i] = inputs.get(i).name;
                new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.set_inputs)
                        .setItems(names, (d, which) -> a.startSafely(inputs.get(which).open)).show();
            });
        }

        // An account is optional: it only carries settings and history from one device to the next.
        LinearLayout acct = group(R.string.set_group_account);
        final Account account = Account.of(a);
        if (account.signedIn()) {
            long at = account.lastSync();
            info(acct, a.getString(R.string.account_signed_in_as, account.name())
                    + (at > 0 ? "\n" + a.getString(R.string.account_last_sync, android.text.format.DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)) : ""));
            action(acct, "accountSync", a.getString(R.string.account_sync_now), a.getString(R.string.account_sync_hint), null, () -> a.accountSync(true));
            action(acct, "accountOut", a.getString(R.string.account_sign_out), a.getString(R.string.account_sign_out_hint), null, a::accountSignOut);
            action(acct, "accountDelete", a.getString(R.string.account_delete), a.getString(R.string.account_delete_hint), null, a::accountDelete);
        } else {
            info(acct, a.getString(R.string.account_about));
            action(acct, "accountPhone", a.getString(R.string.account_phone), a.getString(R.string.account_phone_hint), null, a::accountByPhone);
            action(acct, "accountIn", a.getString(R.string.account_sign_in), a.getString(R.string.account_sign_in_hint), null, () -> a.accountForm(false));
            action(acct, "accountNew", a.getString(R.string.account_create), a.getString(R.string.account_create_hint), null, () -> a.accountForm(true));
        }

        LinearLayout setup = group(R.string.set_group_setup);
        action(setup, "setupBrowser", a.getString(R.string.browser_setup_title), a.getString(R.string.browser_setup_hint), null, a::setupFromBrowser);
        action(setup, "setupSend", a.getString(R.string.set_setup_send), a.getString(R.string.set_setup_send_hint), null, a::sendSetup);
        action(setup, "setupGet", a.getString(R.string.set_setup_get), a.getString(R.string.set_setup_get_hint), null, a::receiveSetup);
        GoogleDrive gd = new GoogleDrive(prefs);
        action(setup, "setupDrive", a.getString(R.string.drive_title), a.getString(R.string.drive_hint),
                gd.signedIn() ? a.getString(R.string.first_connected) : null, a::googleDrive);
        action(setup, "setupWeb", a.getString(R.string.web_setup_title), a.getString(R.string.web_setup_hint), null, a::webSetup);
        action(setup, "setupSave", a.getString(R.string.set_setup_save), a.getString(R.string.set_setup_save_hint), null, a::saveSetup);
        action(setup, "setupRestore", a.getString(R.string.set_setup_restore), a.getString(R.string.set_setup_restore_hint), null, a::restoreSetup);

        toggle(setup, "keepThroughReinstall", R.string.set_keep, R.string.set_keep_hint, prefs.keepThroughReinstall(),
                () -> { prefs.setKeepThroughReinstall(!prefs.keepThroughReinstall()); a.keepSetup(true); apply(PANE); });

        LinearLayout remove = group(R.string.set_group_remove);
        action(remove, "eraseAll", a.getString(R.string.erase_title), a.getString(R.string.erase_hint), null, a::offerEraseEverything);
        action(remove, "uninstall", a.getString(R.string.uninstall_title), a.getString(R.string.uninstall_hint), null, a::offerUninstall);

        // One home, several Phone TVs: keep them the same.
        LinearLayout home = group(R.string.set_group_household);
        if (!a.household.on()) {
            // Two ways in, and they are different things: the first device starts it, every other device joins it.
            action(home, "householdStart", a.getString(R.string.set_household_start), a.getString(R.string.set_household_start_hint), null,
                    () -> { a.household.start(); apply(PANE); a.householdStarted(); });
            action(home, "householdJoin", a.getString(R.string.set_household_join), a.getString(R.string.set_household_join_hint), null, a::receiveSetup);
        } else {
            int others = a.household.knownDevices();
            long last = a.household.lastSwap();
            String when = last == 0 ? a.getString(R.string.household_never)
                    : android.text.format.DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString();
            action(home, "householdAdd", a.getString(R.string.set_household_add), a.getString(R.string.set_household_add_hint),
                    a.getResources().getQuantityString(R.plurals.household_others, others, others), a::sendSetup);
            action(home, "householdNow", a.getString(R.string.set_household_now), a.getString(R.string.set_household_now_hint), when,
                    () -> a.shareWithHousehold(() -> apply(PANE)));
            choice(home, "householdRule", R.string.set_household_rule, R.string.set_household_rule_hint,
                    names(R.string.household_newest, R.string.household_mine, R.string.household_theirs), a.household.rule(),
                    i -> { a.household.setRule(i); apply(PANE); });
            action(home, "householdLeave", a.getString(R.string.set_household_leave), a.getString(R.string.set_household_leave_hint), null,
                    () -> { a.household.leave(); apply(PANE); });
        }

        LinearLayout check = group(R.string.set_group_check);
        action(check, "deviceCheck", a.getString(R.string.set_device_check), a.getString(R.string.set_device_check_hint), null,
                () -> a.checkDevice(() -> apply(PANE)));
        choice(check, "deviceCheckMode", R.string.set_device_check_mode, R.string.set_device_check_mode_hint,
                names(R.string.device_check_report, R.string.device_check_adjust), prefs.deviceCheckMode(),
                i -> { prefs.setDeviceCheckMode(i); apply(PANE); });
        choice(check, "pictureColour", R.string.set_picture_colour, R.string.set_picture_colour_hint,
                names(R.string.picture_colour_light, R.string.picture_colour_full), prefs.fullColourPictures() ? 1 : 0,
                i -> { prefs.setFullColourPictures(i == 1); ImageLoader.fullColour = i == 1; apply(PANE); });

        LinearLayout storage = group(R.string.set_group_storage);
        int size = 2;
        String[] sizes = new String[ImageLoader.SIZES_MB.length];
        for (int i = 0; i < sizes.length; i++) {
            int mb = ImageLoader.SIZES_MB[i];
            sizes[i] = mb >= 1000 ? a.getString(R.string.size_gb, mb / 1000) : a.getString(R.string.size_mb, mb);
            if (mb == prefs.pictureStorageMb()) size = i;
        }
        choice(storage, "pictureStorage", R.string.set_picture_storage, R.string.set_picture_storage_hint, sizes, size,
                i -> { prefs.setPictureStorageMb(ImageLoader.SIZES_MB[i]); ImageLoader.setLimit(a, ImageLoader.SIZES_MB[i]); apply(PANE); });
        action(storage, "pictureClear", a.getString(R.string.set_picture_clear), a.getString(R.string.set_picture_clear_hint),
                a.getString(R.string.size_mb, ImageLoader.usedMb(a)), () -> { ImageLoader.clear(a); apply(PANE); });

        // The store edition is kept up to date by the store.
        LinearLayout updates = BuildConfig.STORE ? null : group(R.string.set_group_updates);
        boolean ready = a.readyUpdate != null;
        if (updates != null) action(updates, "update", ready ? a.getString(R.string.update_ready, a.readyUpdate.versionName) : a.getString(R.string.settings_check_update),
                a.getString(R.string.set_update_hint, BuildConfig.VERSION_NAME), ready ? a.getString(R.string.update_install) : null,
                () -> { if (a.readyUpdate != null) a.installUpdate(); else { a.toast(a.getString(R.string.update_checking)); a.checkForUpdate(true); } });

        LinearLayout about = group(R.string.set_group_about);
        action(about, "site", a.getString(R.string.set_about, BuildConfig.VERSION_NAME), a.getString(R.string.set_about_hint), "zgenmedia.github.io/phone-tv",
                () -> a.openUrl(SITE_URL, null));
        // Support links are for the website edition; stores have their own rules for payments.
        if (!BuildConfig.STORE) action(about, "kofi", a.getString(R.string.settings_donate), a.getString(R.string.set_donate_hint), null,
                a::donate);
        action(about, "report", a.getString(R.string.set_report), a.getString(R.string.set_report_hint), "GitHub", a::reportProblem);
        action(about, "source", a.getString(R.string.set_source), a.getString(R.string.set_source_hint), "GitHub",
                () -> a.openUrl(SOURCE_URL, null));
        // The actor pages used to say this under every photo; once, here, is enough.
        action(about, "credits", a.getString(R.string.set_credits), a.getString(R.string.set_credits_hint), null,
                () -> a.openUrl(SOURCE_URL + "#credits", null));
    }

    /** Applies a change. Look changes redraw both screens; layout changes redraw the home screen. */
    private void apply(int scope) {
        if (scope == EVERYTHING) { a.applyLook(); a.render(); build(); return; }
        if (scope == HOME_SCREEN) a.render();
        fillPane();
    }

    // ===================================================================== controls

    private String[] names(int... ids) {
        String[] out = new String[ids.length];
        for (int i = 0; i < ids.length; i++) out[i] = a.getString(ids[i]);
        return out;
    }

    /** A captioned card that rows are added to. */
    private LinearLayout group(int caption) {
        // Found by searching: say wich section it lives in, so it can be found there next time.
        String name = drawing < 0 ? a.getString(caption) : a.getString(SECTION_NAMES[drawing]) + "  ›  " + a.getString(caption);
        TextView label = ui.label(name.toUpperCase(java.util.Locale.getDefault()), 11, Ui.MUTED, Ui.MEDIUM);
        label.setLetterSpacing(0.08f);
        label.setPadding(ui.dp(4), ui.dp(16), 0, ui.dp(7));
        pane.addView(label);
        LinearLayout g = new LinearLayout(a);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setBackground(ui.round(Ui.SURFACE, 16));
        g.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4));
        pane.addView(g, new LinearLayout.LayoutParams(-1, -2));
        return g;
    }

    /** Title and optional hint, stacked. */
    private LinearLayout texts(String title, String hint) {
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        t.addView(ui.label(title, 15, Ui.TEXT, Ui.MEDIUM));
        if (hint != null && !hint.isEmpty()) {
            TextView h = ui.label(hint, 12, Ui.MUTED, null);
            h.setLineSpacing(0, 1.15f);
            h.setPadding(0, ui.dp(2), 0, 0);
            t.addView(h);
        }
        return t;
    }

    /** A row that does one thing when pressed; {@code trailing} sits at its right edge. */
    private void pressRow(LinearLayout group, String key, String title, String hint, View trailing, Runnable onPress) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(ui.dp(54));
        row.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10));
        row.setBackground(ui.ripple(ui.round(0x00000000, 12)));
        row.setFocusable(true);
        row.setClickable(true);
        ui.focusRing(row, 12);
        row.addView(texts(title, hint), new LinearLayout.LayoutParams(0, -2, 1));
        if (trailing != null) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = ui.dp(12);
            row.addView(trailing, lp);
        }
        row.setOnClickListener(v -> { lastUsed = key; onPress.run(); });
        controls.put(key, row);
        group.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void toggle(LinearLayout group, String key, int title, int hint, boolean on, Runnable flip) {
        toggleRow(group, key, a.getString(title), hint == 0 ? null : a.getString(hint), on, flip);
    }

    private void toggleRow(LinearLayout group, String key, String title, String hint, boolean on, Runnable flip) {
        FrameLayout track = new FrameLayout(a);
        track.setBackground(ui.round(on ? Ui.ACCENT : 0x33FFFFFF, 12));
        View knob = new View(a);
        knob.setBackground(ui.round(on ? Ui.ON_ACCENT : 0xFFE8EAED, 9));
        FrameLayout.LayoutParams klp = new FrameLayout.LayoutParams(ui.dp(18), ui.dp(18), Gravity.CENTER_VERTICAL | (on ? Gravity.END : Gravity.START));
        klp.setMargins(ui.dp(3), 0, ui.dp(3), 0);
        track.addView(knob, klp);
        track.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(42), ui.dp(24)));
        FrameLayout holder = new FrameLayout(a);
        holder.addView(track, new FrameLayout.LayoutParams(ui.dp(42), ui.dp(24)));
        holder.setContentDescription(a.getString(on ? R.string.on : R.string.off));
        pressRow(group, key, title, hint, holder, flip);
    }

    private void action(LinearLayout group, String key, String title, String hint, String value, Runnable run) {
        TextView trailing = ui.label(value == null ? "›" : value + "  ›", 13, Ui.TEXT_DIM, Ui.MEDIUM);
        trailing.setMaxLines(1);
        trailing.setEllipsize(TextUtils.TruncateAt.END);
        trailing.setMaxWidth(ui.dp(170));
        pressRow(group, key, title, hint, trailing, run);
    }

    /** A plain note inside a group; never takes focus. */
    private void info(LinearLayout group, String text) {
        TextView t = ui.label(text, 12, Ui.MUTED, null);
        t.setLineSpacing(0, 1.25f);
        t.setPadding(ui.dp(14), ui.dp(4), ui.dp(14), ui.dp(12));
        group.addView(t);
    }

    /** A setting with a handful of answers, shown as chips so all of them are visible at once. */
    private void choice(LinearLayout group, String key, int title, int hint, String[] options, int selected, IntConsumer pick) {
        LinearLayout chips = chipRow(group, a.getString(title), hint == 0 ? null : a.getString(hint));
        for (int i = 0; i < options.length; i++) {
            final int index = i;
            boolean on = i == selected;
            TextView chip = chip(options[i], on ? Ui.ACCENT : 0x1FFFFFFF, on ? Ui.ON_ACCENT : Ui.TEXT);
            addChip(chips, chip, key + ":" + i, on, () -> pick.accept(index));
        }
    }

    /**
     * Which add-on's sources are tried first. There is only something to choose with two or
     * more add-ons that find sources; with fewer the row is shown greyed, so the setting is
     * known to exist, and says what it is waiting for.
     */
    private void firstAddonRow(LinearLayout group) {
        final List<Addons.Addon> streamers = Addons.of(a).streamers();
        boolean choosable = streamers.size() >= 2;
        LinearLayout chips = chipRow(group, a.getString(R.string.set_first_addon),
                a.getString(choosable ? R.string.set_first_addon_hint : R.string.set_first_addon_none));
        String chosen = choosable ? prefs.firstAddon() : "";
        boolean known = false;
        for (Addons.Addon each : streamers) known |= each.name.equals(chosen);
        if (!known) chosen = ""; // the add-on it named has gone: back to automatic
        TextView auto = chip(a.getString(R.string.set_first_addon_auto), chosen.isEmpty() ? Ui.ACCENT : 0x1FFFFFFF, chosen.isEmpty() ? Ui.ON_ACCENT : Ui.TEXT);
        if (!choosable) {
            auto.setFocusable(false);
            chips.addView(auto);
            ((View) chips.getParent().getParent()).setAlpha(0.45f);
            return;
        }
        addChip(chips, auto, "firstAddon:auto", chosen.isEmpty(), () -> { prefs.setFirstAddon(""); apply(PANE); });
        for (int i = 0; i < streamers.size() && i < 8; i++) {
            final String name = streamers.get(i).name;
            boolean on = name.equals(chosen);
            addChip(chips, chip(name, on ? Ui.ACCENT : 0x1FFFFFFF, on ? Ui.ON_ACCENT : Ui.TEXT), "firstAddon:" + i, on,
                    () -> { prefs.setFirstAddon(name); apply(PANE); });
        }
    }

    /** Accent colors: each chip carries a dot of its own color. */
    /** A whole look in one press: accent, background, corners and how focus shows. Each can still be changed below. */
    private static final int[][] THEMES = {
            // name, accent, pure black (1/0), card corners, focus style
            {R.string.theme_classic, 0, 0, 2, Ui.FOCUS_BOTH},
            {R.string.theme_cinema, 0, 1, 1, Ui.FOCUS_OUTLINE},
            {R.string.theme_neon, 4, 1, 3, Ui.FOCUS_BOTH},
            {R.string.theme_sunset, 1, 0, 3, Ui.FOCUS_ZOOM},
            {R.string.theme_deep_sea, 3, 0, 2, Ui.FOCUS_BOTH},
            {R.string.theme_studio, 5, 1, 0, Ui.FOCUS_OUTLINE},
    };

    private void themeRow(LinearLayout group) {
        LinearLayout chips = chipRow(group, a.getString(R.string.set_theme), a.getString(R.string.set_theme_hint));
        for (int i = 0; i < THEMES.length; i++) {
            final int[] t = THEMES[i];
            boolean on = prefs.accent() == t[1] && prefs.pureBlack() == (t[2] == 1) && prefs.cardCorners() == t[3] && prefs.focusStyle() == t[4];
            SpannableString text = new SpannableString("●  " + a.getString(t[0]));
            text.setSpan(new ForegroundColorSpan(Ui.PALETTES[t[1]].accent), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            TextView chip = chip(text, 0x1FFFFFFF, Ui.TEXT);
            if (on) {
                GradientDrawable chosen = ui.round(0x33FFFFFF, 18);
                chosen.setStroke(Math.max(2, ui.dp(1.5f)), Ui.PALETTES[t[1]].accent);
                chip.setBackground(ui.ripple(chosen));
            }
            addChip(chips, chip, "theme:" + i, on, () -> {
                prefs.setAccent(t[1]);
                prefs.setPureBlack(t[2] == 1);
                prefs.setCardCorners(t[3]);
                prefs.setFocusStyle(t[4]);
                apply(EVERYTHING);
            });
        }
    }

    private void accentRow(LinearLayout group) {
        LinearLayout chips = chipRow(group, a.getString(R.string.set_accent), a.getString(R.string.set_accent_hint));
        for (int i = 0; i < Ui.PALETTES.length; i++) {
            final int index = i;
            Ui.Palette p = Ui.PALETTES[i];
            boolean on = i == prefs.accent();
            SpannableString text = new SpannableString("●  " + a.getString(p.name));
            text.setSpan(new ForegroundColorSpan(p.accent), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            TextView chip = chip(text, 0x1FFFFFFF, Ui.TEXT);
            if (on) {
                GradientDrawable chosen = ui.round(0x33FFFFFF, 18);
                chosen.setStroke(Math.max(2, ui.dp(1.5f)), p.accent);
                chip.setBackground(ui.ripple(chosen));
            }
            addChip(chips, chip, "accent:" + i, on, () -> { prefs.setAccent(index); apply(EVERYTHING); });
        }
    }

    private LinearLayout chipRow(LinearLayout group, String title, String hint) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(ui.dp(14), ui.dp(10), 0, ui.dp(10));
        box.addView(texts(title, hint));
        HorizontalScrollView shelf = new HorizontalScrollView(a);
        shelf.setHorizontalScrollBarEnabled(false);
        shelf.setClipToPadding(false);
        shelf.setPadding(0, ui.dp(10), ui.dp(14), ui.dp(2));
        LinearLayout chips = new LinearLayout(a);
        shelf.addView(chips);
        box.addView(shelf);
        group.addView(box, new LinearLayout.LayoutParams(-1, -2));
        return chips;
    }

    private TextView chip(CharSequence text, int bg, int fg) {
        TextView chip = ui.label(text, 13, fg, Ui.MEDIUM);
        chip.setPadding(ui.dp(14), ui.dp(7), ui.dp(14), ui.dp(7));
        chip.setBackground(ui.ripple(ui.round(bg, 18)));
        chip.setFocusable(true);
        chip.setClickable(true);
        ui.focusRing(chip, 18);
        return chip;
    }

    private void addChip(LinearLayout chips, TextView chip, String key, boolean chosen, Runnable onPick) {
        chip.setOnClickListener(v -> { lastUsed = key; onPick.run(); });
        controls.put(key, chip);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = ui.dp(6);
        chips.addView(chip, lp);
        if (chosen) chips.setTag(R.id.selected_chip, chip);
    }
}
