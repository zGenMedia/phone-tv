package com.zgenmedia.tvhome;

import android.app.AlertDialog;
import android.widget.EditText;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Making, ordering, sharing and voting on top 10s of scenes.
 *
 * A top 10 belongs to a title (ten of its scenes) or is the viewer's all-time top 10 (ten
 * scenes from anything). Either is put together by picking number one, then two, down to ten;
 * after that any place can be moved up or down, or swapped for another scene. Sharing sends
 * the list with a link, and (when the viewer has said yes once) posts it on zGenMedia's site
 * too, where other people can see it and vote for the best one.
 */
final class TopTen {

    private TopTen() {}

    /** The site is asked on a thread of its own, so a slow answer holds nothing else up. */
    private static void later(Runnable work) {
        Thread t = new Thread(work, "phonetv-top10");
        t.setDaemon(true);
        t.start();
    }

    /** The scenes a top 10 is picked from: a title's, or, for the all-time one, everything. */
    private static List<Scenes.Scene> pool(HomeActivity a, String key) {
        Scenes store = Scenes.of(a);
        return Scenes.ALL.equals(key) ? store.everything() : store.forTitle(key);
    }

    private static String heading(HomeActivity a, String key, MediaItem m) {
        return Scenes.ALL.equals(key) ? a.getString(R.string.scenes_all_title) : a.getString(R.string.scenes_top_title, m.title);
    }

    /** "S2 · E4  12:34  ·  The charge", with the film's name first in the all-time list. */
    static String line(Scenes.Scene s, boolean withTitle) {
        String where = s.episodeLabel.isEmpty() ? Scenes.clock(s.atMs) : s.episodeLabel + "  " + Scenes.clock(s.atMs);
        String said = s.name.isEmpty() ? where : where + "  ·  " + s.name;
        return withTitle && !s.title.isEmpty() ? s.title + "  ·  " + said : said;
    }

    // ------------------------------------------------------------ making it

    /**
     * Picking the ten: number one, then two, and so on, from the scenes not yet placed. Each
     * pick can be taken back; the list is only kept once all ten are placed.
     */
    static void pick(final HomeActivity a, final String key, final MediaItem m, final List<String> placed, final Runnable changed) {
        if (placed.size() == Scenes.TOP) {
            Scenes.of(a).setTop(key, placed);
            if (changed != null) changed.run();
            show(a, key, m, changed);
            return;
        }
        final boolean all = Scenes.ALL.equals(key);
        final List<Scenes.Scene> left = new ArrayList<>();
        for (Scenes.Scene s : pool(a, key)) if (!placed.contains(s.id)) left.add(s);
        String[] names = new String[left.size()];
        for (int i = 0; i < names.length; i++) names[i] = line(left.get(i), all);
        AlertDialog.Builder box = new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle(a.getString(R.string.scenes_top_pick, placed.size() + 1))
                .setItems(names, (d, which) -> { List<String> next = new ArrayList<>(placed); next.add(left.get(which).id); pick(a, key, m, next, changed); })
                .setNegativeButton(R.string.cancel, null);
        if (!placed.isEmpty()) box.setNeutralButton(R.string.scenes_top_undo, (d, w) -> pick(a, key, m, new ArrayList<>(placed.subList(0, placed.size() - 1)), changed));
        box.show();
    }

    /** The top 10 as a list: play any of them, share it, or change it. Makes one when there is none yet. */
    static void show(final HomeActivity a, final String key, final MediaItem m, final Runnable changed) {
        final List<Scenes.Scene> top = Scenes.of(a).top(key);
        if (top.size() < Scenes.TOP) {
            if (pool(a, key).size() >= Scenes.TOP) pick(a, key, m, new ArrayList<>(), changed);
            return;
        }
        final boolean all = Scenes.ALL.equals(key);
        String[] lines = new String[top.size()];
        for (int i = 0; i < lines.length; i++) lines[i] = (i + 1) + ".  " + line(top.get(i), all);
        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle(heading(a, key, m))
                .setItems(lines, (d, which) -> a.playScene(top.get(which).item(), top.get(which).episodeId, top.get(which).atMs))
                .setPositiveButton(R.string.scenes_top_share, (d, w) -> share(a, key, m))
                .setNeutralButton(R.string.scenes_top_change, (d, w) -> change(a, key, m, changed))
                .setNegativeButton(R.string.close, null)
                .show();
    }

    /** Change: put the ten in another order, pick them all again, or take the posted copy off the site. */
    private static void change(final HomeActivity a, final String key, final MediaItem m, final Runnable changed) {
        final String posted = Scenes.of(a).posted(key);
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        labels.add(a.getString(R.string.scenes_top_order));
        runs.add(() -> order(a, key, m, changed));
        labels.add(a.getString(R.string.scenes_top_again));
        runs.add(() -> pick(a, key, m, new ArrayList<>(), changed));
        if (!posted.isEmpty()) {
            labels.add(a.getString(R.string.scenes_top_unpost));
            runs.add(() -> unpost(a, key, posted));
        }
        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle(heading(a, key, m))
                .setItems(labels.toArray(new String[0]), (d, which) -> runs.get(which).run())
                .setNegativeButton(R.string.cancel, (d, w) -> show(a, key, m, changed))
                .show();
    }

    /**
     * Putting the ten in order: pick a place, then move it up, down, to the top, or swap in
     * another scene. Works the same with a remote, a controller or a finger.
     */
    static void order(final HomeActivity a, final String key, final MediaItem m, final Runnable changed) {
        final List<Scenes.Scene> top = Scenes.of(a).top(key);
        if (top.size() < Scenes.TOP) { show(a, key, m, changed); return; }
        final boolean all = Scenes.ALL.equals(key);
        String[] lines = new String[top.size()];
        for (int i = 0; i < lines.length; i++) lines[i] = (i + 1) + ".  " + line(top.get(i), all);
        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle(R.string.scenes_order_title)
                .setItems(lines, (d, which) -> place(a, key, m, which, changed))
                .setPositiveButton(R.string.done, (d, w) -> show(a, key, m, changed))
                .show();
    }

    private static void place(final HomeActivity a, final String key, final MediaItem m, final int at, final Runnable changed) {
        final Scenes store = Scenes.of(a);
        final List<Scenes.Scene> top = store.top(key);
        if (at >= top.size()) return;
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        if (at > 0) {
            labels.add(a.getString(R.string.scenes_move_up, at));
            runs.add(() -> store.move(key, at, at - 1));
            labels.add(a.getString(R.string.scenes_move_first));
            runs.add(() -> store.move(key, at, 0));
        }
        if (at < top.size() - 1) {
            labels.add(a.getString(R.string.scenes_move_down, at + 2));
            runs.add(() -> store.move(key, at, at + 1));
        }
        labels.add(a.getString(R.string.scenes_swap));
        runs.add(null); // the swap opens its own list
        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle((at + 1) + ".  " + line(top.get(at), Scenes.ALL.equals(key)))
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    Runnable run = runs.get(which);
                    if (run == null) { swap(a, key, m, at, changed); return; }
                    run.run();
                    if (changed != null) changed.run();
                    order(a, key, m, changed);
                })
                .setNegativeButton(R.string.cancel, (d, w) -> order(a, key, m, changed))
                .show();
    }

    private static void swap(final HomeActivity a, final String key, final MediaItem m, final int at, final Runnable changed) {
        final Scenes store = Scenes.of(a);
        final List<Scenes.Scene> top = store.top(key);
        final List<Scenes.Scene> others = new ArrayList<>();
        for (Scenes.Scene s : pool(a, key)) if (!top.contains(s)) others.add(s);
        if (others.isEmpty()) {
            a.toast(a.getString(R.string.scenes_swap_none));
            order(a, key, m, changed);
            return;
        }
        String[] names = new String[others.size()];
        for (int i = 0; i < names.length; i++) names[i] = line(others.get(i), Scenes.ALL.equals(key));
        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle(a.getString(R.string.scenes_swap_title, at + 1))
                .setItems(names, (d, which) -> {
                    store.replace(key, at, others.get(which).id);
                    if (changed != null) changed.run();
                    order(a, key, m, changed);
                })
                .setNegativeButton(R.string.cancel, (d, w) -> order(a, key, m, changed))
                .show();
    }

    // ------------------------------------------------------------ sharing and posting

    /**
     * Shares a top 10. The first time, asks once whether to post it on the site too (and under
     * what name); after that it does what was chosen, which Settings can change. Posting needs
     * the internet; without it, or if the site doesn't answer, the list still goes out as a link.
     */
    static void share(final HomeActivity a, final String key, final MediaItem m) {
        if (!TopLists.asked(a)) { askToPost(a, () -> share(a, key, m)); return; }
        final List<Scenes.Scene> top = Scenes.of(a).top(key);
        if (top.size() < Scenes.TOP) return;
        if (!TopLists.posting(a)) { send(a, key, m, top, null); return; }
        a.toast(a.getString(R.string.scenes_posting));
        later(() -> {
            String id = null;
            try {
                id = TopLists.publish(a, key, m, top);
                Scenes.of(a).setPosted(key, id);
            } catch (IOException notNow) {
                // Sent as a plain link below; posting can be tried again next time.
            }
            final String listId = id;
            a.main.post(() -> {
                if (a.isFinishing()) return;
                if (listId == null) a.toast(a.getString(R.string.scenes_post_failed));
                send(a, key, m, top, listId);
            });
        });
    }

    /**
     * The message and link. A posted list links to its page on the site (carrying the scenes
     * as well, so a version of Phone TV from before posting still opens them); one that wasn't
     * posted links the way top 10s always have.
     */
    private static void send(HomeActivity a, String key, MediaItem m, List<Scenes.Scene> top, String listId) {
        boolean all = Scenes.ALL.equals(key);
        String link = all ? (listId == null ? null : TopLists.page(listId)) : Share.link(m, top, listId);
        if (link == null) {
            // An all-time ten that couldn't be posted: there's no page for it yet, so the list itself goes.
            a.shareText(a.getString(R.string.scenes_all_subject), message(a, top, true, a.getString(R.string.scenes_all_subject), ""));
            return;
        }
        String subject = all ? a.getString(R.string.scenes_all_subject) : a.getString(R.string.scenes_share_subject, m.title);
        a.shareWithText(link, subject, message(a, top, all, subject, link), all ? top.get(0).item().poster(500) : m.poster(500));
    }

    static String message(HomeActivity a, List<Scenes.Scene> top, boolean withTitles, String subject, String link) {
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < top.size(); i++) {
            Scenes.Scene s = top.get(i);
            list.append(i + 1).append(". ");
            if (withTitles && !s.title.isEmpty()) list.append(s.title).append(" · ");
            list.append(s.episodeLabel.isEmpty() ? "" : s.episodeLabel + "  ").append(Scenes.clock(s.atMs));
            if (!s.name.isEmpty()) list.append("  ").append(s.name);
            list.append('\n');
        }
        if (link.isEmpty()) return subject + "\n\n" + list.toString().trim();
        return a.getString(R.string.scenes_share_text, subject, list.toString().trim(), link);
    }

    /** The one question before the first share: post on the site or not, and the name to show. */
    static void askToPost(final HomeActivity a, final Runnable then) {
        final EditText name = new EditText(a);
        name.setSingleLine(true);
        name.setHint(R.string.scenes_post_name_hint);
        name.setText(TopLists.shownName(a));
        a.keyboardOnSelect(name);
        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle(R.string.scenes_post_title)
                .setView(a.dialogForm(a.dialogText(a.getString(R.string.scenes_post_body)), name))
                .setPositiveButton(R.string.scenes_post_yes, (d, w) -> {
                    TopLists.setShownName(a, name.getText().toString());
                    TopLists.setPosting(a, true);
                    if (then != null) then.run();
                })
                .setNeutralButton(R.string.scenes_post_no, (d, w) -> { TopLists.setPosting(a, false); if (then != null) then.run(); })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static void unpost(final HomeActivity a, final String key, final String listId) {
        later(() -> {
            boolean gone;
            try { gone = TopLists.remove(a, listId); } catch (IOException e) { gone = false; }
            final boolean done = gone;
            if (done) Scenes.of(a).setPosted(key, "");
            a.main.post(() -> a.toast(a.getString(done ? R.string.scenes_unposted : R.string.scenes_post_failed)));
        });
    }

    // ------------------------------------------------------------ other people's

    /** Somebody's top 10 from the site: play any scene, vote for it, or keep its scenes. */
    static void showPosted(final HomeActivity a, final TopLists.Posted p, final Runnable voted) {
        String[] lines = new String[p.scenes.size()];
        for (int i = 0; i < lines.length; i++) lines[i] = (i + 1) + ".  " + line(p.scenes.get(i), p.mixed());
        String who = p.by.isEmpty() ? a.getString(R.string.scenes_someone) : p.by;
        String title = p.mixed() ? a.getString(R.string.scenes_all_by, who) : a.getString(R.string.scenes_by, who, p.title);
        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle(title)
                .setItems(lines, (d, which) -> oneScene(a, p, which, voted))
                .setPositiveButton(a.getString(p.voted ? R.string.scenes_voted : R.string.scenes_vote, p.votes), (d, w) -> vote(a, p, voted))
                .setNeutralButton(R.string.scenes_take, (d, w) -> take(a, p, voted))
                .setNegativeButton(R.string.close, null)
                .show();
    }

    /** One scene of someone's list: watch it from that moment, or keep it with the viewer's own. */
    private static void oneScene(final HomeActivity a, final TopLists.Posted p, final int at, final Runnable voted) {
        final Scenes.Scene s = p.scenes.get(at);
        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle((at + 1) + ".  " + line(s, p.mixed()))
                .setItems(new String[]{a.getString(R.string.scenes_play_here), a.getString(R.string.scenes_keep_one)}, (d, which) -> {
                    if (which == 0) a.playScene(s.item(), s.episodeId, s.atMs);
                    else { keep(a, java.util.Collections.singletonList(s), null); showPosted(a, p, voted); }
                })
                .setNegativeButton(R.string.cancel, (d, w) -> showPosted(a, p, voted))
                .show();
    }

    /** Taking from someone's list: all ten, the ones the viewer ticks, or a look at everything else they posted. */
    private static void take(final HomeActivity a, final TopLists.Posted p, final Runnable voted) {
        final String who = p.by.isEmpty() ? a.getString(R.string.scenes_someone) : p.by;
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        labels.add(a.getString(R.string.scenes_keep_all));
        runs.add(() -> keep(a, p.scenes, null));
        labels.add(a.getString(R.string.scenes_keep_some));
        runs.add(() -> pickSome(a, p, voted));
        if (!p.who.isEmpty()) {
            labels.add(a.getString(R.string.scenes_more_from, who));
            runs.add(() -> openPerson(a, p.who, who));
        }
        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle(p.mixed() ? a.getString(R.string.scenes_all_by, who) : a.getString(R.string.scenes_by, who, p.title))
                .setItems(labels.toArray(new String[0]), (d, which) -> runs.get(which).run())
                .setNegativeButton(R.string.cancel, (d, w) -> showPosted(a, p, voted))
                .show();
    }

    private static void pickSome(final HomeActivity a, final TopLists.Posted p, final Runnable voted) {
        String[] lines = new String[p.scenes.size()];
        final boolean[] on = new boolean[lines.length];
        for (int i = 0; i < lines.length; i++) lines[i] = (i + 1) + ".  " + line(p.scenes.get(i), p.mixed());
        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle(R.string.scenes_keep_some)
                .setMultiChoiceItems(lines, on, (d, which, checked) -> on[which] = checked)
                .setPositiveButton(R.string.scenes_keep_these, (d, w) -> {
                    List<Scenes.Scene> chosen = new ArrayList<>();
                    for (int i = 0; i < on.length; i++) if (on[i]) chosen.add(p.scenes.get(i));
                    if (!chosen.isEmpty()) keep(a, chosen, null);
                })
                .setNegativeButton(R.string.cancel, (d, w) -> showPosted(a, p, voted))
                .show();
    }

    /** Everything one person posted, from their public name on the site: their all-time ten, then each film's. */
    static void openPerson(final HomeActivity a, final String who, final String name) {
        later(() -> {
            List<TopLists.Posted> got;
            boolean reached = true;
            try { got = TopLists.byPerson(a, who); } catch (IOException e) { got = new ArrayList<>(); reached = false; }
            final List<TopLists.Posted> lists = got;
            final boolean ok = reached;
            a.main.post(() -> {
                if (a.isFinishing()) return;
                if (!ok) { a.toast(a.getString(R.string.scenes_post_failed)); return; }
                String shown = !name.isEmpty() ? name : lists.isEmpty() || lists.get(0).by.isEmpty() ? a.getString(R.string.scenes_someone) : lists.get(0).by;
                choose(a, a.getString(R.string.scenes_person_title, shown), lists, true, null);
            });
        });
    }

    /** Library › Scenes › Open a top 10: the code shown on a list's page, or a link pasted in. */
    static void askForCode(final HomeActivity a) {
        final android.widget.EditText box = new android.widget.EditText(a);
        box.setSingleLine(true);
        box.setHint(R.string.scenes_code_hint);
        box.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        a.keyboardOnSelect(box);
        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle(R.string.scenes_open_code)
                .setView(a.dialogForm(a.dialogText(a.getString(R.string.scenes_code_help)), box))
                .setPositiveButton(R.string.scenes_open_go, (d, w) -> {
                    if (!a.openCodeOrLink(box.getText().toString())) a.toast(a.getString(R.string.scenes_code_bad));
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static void vote(final HomeActivity a, final TopLists.Posted p, final Runnable voted) {
        later(() -> {
            boolean ok;
            try { TopLists.vote(a, p); ok = true; } catch (IOException e) { ok = false; }
            final boolean counted = ok;
            a.main.post(() -> {
                if (a.isFinishing()) return;
                if (!counted) { a.toast(a.getString(R.string.scenes_post_failed)); return; }
                a.toast(a.getString(p.once ? R.string.scenes_vote_once : p.voted ? R.string.scenes_vote_counted : R.string.scenes_vote_back));
                if (voted != null) voted.run();
                showPosted(a, p, voted);
            });
        });
    }

    /** Adds someone else's scenes to the viewer's own. Ones already saved stay as they are. */
    static void keep(HomeActivity a, List<Scenes.Scene> scenes, MediaItem m) {
        int added = 0;
        Scenes mine = Scenes.of(a);
        for (Scenes.Scene s : scenes) {
            Scenes.Scene copy = new Scenes.Scene();
            copy.titleId = s.titleId; copy.type = s.type; copy.title = s.title;
            if (m != null && m.id.equals(s.titleId)) {
                copy.posterRef = m.posterRef == null ? "" : m.posterRef;
                copy.backdropRef = m.backdropRef == null ? "" : m.backdropRef;
            }
            copy.episodeId = s.episodeId; copy.episodeLabel = s.episodeLabel; copy.name = s.name; copy.atMs = s.atMs;
            if (mine.add(copy) == copy) added++;
        }
        a.toast(a.getResources().getQuantityString(R.plurals.scenes_kept, added, added));
        a.refreshAfterScenes();
    }

    /**
     * Several people's lists to choose from, each as "Jay  ·  ♥ 12" over its number one. Where
     * the lists are for different titles, each names its title too.
     */
    static void choose(final HomeActivity a, String title, final List<TopLists.Posted> lists, final boolean named, final Runnable voted) {
        if (lists.isEmpty()) { a.toast(a.getString(R.string.scenes_none_posted)); return; }
        String[] lines = new String[lists.size()];
        for (int i = 0; i < lines.length; i++) {
            TopLists.Posted p = lists.get(i);
            String who = p.by.isEmpty() ? a.getString(R.string.scenes_someone) : p.by;
            String what = !named ? "" : (p.mixed() ? a.getString(R.string.scenes_all_title) : p.title) + "  ·  ";
            lines[i] = what + who + "  ·  ♥ " + p.votes + (p.voted ? " ✓" : "") + "\n#1  " + line(p.scenes.get(0), p.mixed());
        }
        new AlertDialog.Builder(a, R.style.PhoneTvDialog)
                .setTitle(title)
                .setItems(lines, (d, which) -> showPosted(a, lists.get(which), voted))
                .setNegativeButton(R.string.close, null)
                .show();
    }

    /** The best-liked and newest lists anywhere: what Library › Scenes opens to browse. */
    static void browse(final HomeActivity a) {
        a.toast(a.getString(R.string.scenes_loading));
        later(() -> {
            List<TopLists.Posted> shown = new ArrayList<>();
            boolean reached = true;
            try {
                List<List<TopLists.Posted>> got = TopLists.recent();
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (List<TopLists.Posted> part : got) for (TopLists.Posted p : part) if (seen.add(p.id)) shown.add(p);
            } catch (IOException e) {
                reached = false;
            }
            final boolean ok = reached;
            a.main.post(() -> {
                if (a.isFinishing()) return;
                if (!ok) { a.toast(a.getString(R.string.scenes_post_failed)); return; }
                choose(a, a.getString(R.string.scenes_browse_title), shown, true, null);
            });
        });
    }

    /** Opens a list from a link that names only its id (the all-time ones). */
    static void open(final HomeActivity a, final String listId) {
        later(() -> {
            TopLists.Posted p;
            boolean reached = true;
            try { p = TopLists.one(a, listId); } catch (IOException e) { p = null; reached = false; }
            final TopLists.Posted got = p;
            final boolean ok = reached;
            a.main.post(() -> {
                if (a.isFinishing()) return;
                if (got != null) showPosted(a, got, null);
                else a.toast(a.getString(ok ? R.string.scenes_list_gone : R.string.scenes_post_failed));
            });
        });
    }
}
