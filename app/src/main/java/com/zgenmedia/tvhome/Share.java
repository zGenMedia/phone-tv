package com.zgenmedia.tvhome;

import android.net.Uri;

/**
 * Links to one thing in Phone TV: a movie, a show, an actor, a network or a studio.
 *
 * A link is an ordinary web address on zGenMedia's site (older ones live on Phone TV's own
 * pages and still work). Opened on a device that has
 * Phone TV, the page hands straight over to the app, which shows the thing. Opened
 * anywhere else, the page says what was shared and offers the download; it also leaves
 * the link on the clipboard, so the first time the freshly installed app opens it can
 * still land on what was shared.
 *
 * The link carries only what is needed to find the subject again: its kind, its public
 * catalog id and its name. Nothing about the person sharing.
 */
final class Share {
    static final String PAGE = "https://zgenmedia.com/tv/";
    /** Every address a link has ever had. Links already out in the world must keep opening. */
    private static final java.util.regex.Pattern LINK = java.util.regex.Pattern.compile(
            "https://(?:(?:www\\.)?zgenmedia\\.com/tv/(?:scenes/)?|zgenmedia\\.github\\.io/phone-tv/s/)\\?\\S+");
    static final String MOVIE = "movie", SERIES = "series", PERSON = "person", COMPANY = "company";
    /** A top 10 posted on the site, named only by its id: the all-time ones, which have no one title. */
    static final String SCENES = "scenes";

    /** What a link points at, once it has been checked. */
    static final class Target {
        String type, id = "", name = "", kind = "";
        /** The site's id for a posted top 10, when the link names one; empty otherwise. */
        String listId = "";
        /** The public name of someone who posted top 10s, for a link to all of theirs; empty otherwise. */
        String userId = "";
        /** A shared top 10 (or any list of scenes): empty for an ordinary link. */
        final java.util.List<Scenes.Scene> scenes = new java.util.ArrayList<>();
    }

    /** At most this many scenes ride on one link, and a shared name is cut to this. */
    private static final int SCENES_AT_MOST = 10, SCENE_NAME_AT_MOST = 60;

    /**
     * A title with its scenes, best first. Each scene is "seconds", or "season:episode:seconds"
     * for an episode, then "~" and its name when it has one. A version of Phone TV from before
     * scenes, or the web page, simply opens the title.
     */
    static String link(MediaItem m, java.util.List<Scenes.Scene> scenes) { return link(m, scenes, null); }

    /**
     * The same, for a top 10 that was posted on the site: the link goes to its page there, which
     * people can vote on, and still carries the scenes for a Phone TV from before posting.
     */
    static String link(MediaItem m, java.util.List<Scenes.Scene> scenes, String listId) {
        Uri.Builder b = Uri.parse(build(m.isShow() ? SERIES : MOVIE, m.id, m.title, null, null)).buildUpon();
        if (listId != null && !listId.isEmpty()) b.path("/tv/scenes/").appendQueryParameter("l", listId);
        for (int i = 0; i < scenes.size() && i < SCENES_AT_MOST; i++) {
            Scenes.Scene s = scenes.get(i);
            int[] ep = CatalogRepository.numbered(s.episodeId);
            String at = (ep == null ? "" : ep[0] + ":" + ep[1] + ":") + s.atMs / 1000;
            String name = s.name.length() > SCENE_NAME_AT_MOST ? s.name.substring(0, SCENE_NAME_AT_MOST) : s.name;
            b.appendQueryParameter("s", name.isEmpty() ? at : at + "~" + name);
        }
        return b.build().toString();
    }

    /** Reads the scenes a link carries. Anything malformed is left out; a link names times and nothing else. */
    private static void readScenes(Uri link, Target t) {
        java.util.List<String> given = link.getQueryParameters("s");
        for (String one : given) {
            if (t.scenes.size() >= SCENES_AT_MOST) break;
            int cut = one.indexOf('~');
            String at = cut < 0 ? one : one.substring(0, cut), name = cut < 0 ? "" : one.substring(cut + 1).trim();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:(\\d{1,3}):(\\d{1,4}):)?(\\d{1,6})").matcher(at);
            if (!m.matches()) continue;
            Scenes.Scene s = new Scenes.Scene();
            s.titleId = t.id;
            s.type = t.type;
            s.title = t.name;
            if (m.group(1) != null) {
                s.episodeId = t.id + ":" + Integer.parseInt(m.group(1)) + ":" + Integer.parseInt(m.group(2));
                s.episodeLabel = Library.episodeLabel(s.episodeId);
            }
            s.atMs = Long.parseLong(m.group(3)) * 1000;
            s.name = name.length() > SCENE_NAME_AT_MOST ? name.substring(0, SCENE_NAME_AT_MOST) : name;
            t.scenes.add(s);
        }
    }

    private Share() {}

    static String link(MediaItem m) { return build(m.isShow() ? SERIES : MOVIE, m.id, m.title, null, null); }

    static String link(Library.Person p) { return build(PERSON, p.id, p.name, null, p.photo); }

    static String link(Library.Company c) { return build(COMPANY, c.id, c.name, c.kind, c.logo); }

    /**
     * @param picture the face or logo to put on the card. A title needs none (its artwork is found
     *                from its id); for a person or company it rides along so the page and any
     *                social card can show it without looking anything up. Only pictures from the
     *                public image hosts Phone TV already uses are passed on.
     */
    private static String build(String type, String id, String name, String kind, String picture) {
        Uri.Builder b = Uri.parse(PAGE).buildUpon().appendQueryParameter("t", type);
        if (id != null && !id.isEmpty()) b.appendQueryParameter("id", id);
        b.appendQueryParameter("n", name == null ? "" : name);
        if (kind != null && !kind.isEmpty()) b.appendQueryParameter("k", kind);
        if (picture != null && fromKnownHost(picture)) {
            // The app keeps thumbnails; a card wants the same picture larger.
            b.appendQueryParameter("i", picture.replace("http://", "https://").replaceAll("\\?width=\\d+$", "?width=720"));
        }
        return b.build().toString();
    }

    /** The image hosts a link may point a card at. The share page and the card service hold the same list. */
    static boolean fromKnownHost(String url) {
        String host = Uri.parse(url.replace("http://", "https://")).getHost();
        return host != null && (host.equals("commons.wikimedia.org") || host.equals("upload.wikimedia.org")
                || host.equals("static.tvmaze.com") || host.equals("images.metahub.space"));
    }

    /** True for text that is (or contains) one of these links: what the clipboard check looks for. */
    static boolean looksLikeLink(CharSequence text) {
        return text != null && LINK.matcher(text).find();
    }

    /** Pulls the link out of a longer pasted message ("Watch this! https://…"). */
    static Uri firstLink(CharSequence text) {
        java.util.regex.Matcher m = LINK.matcher(text);
        return m.find() ? Uri.parse(m.group()) : null;
    }

    /**
     * Reads a link (the web form, or the phonetv:// form the page hands over) and checks it.
     * Anything that isn't one of the four kinds with a well-formed id is refused: a link
     * comes from outside, so it gets to name a subject and nothing else.
     */
    static Target parse(Uri link) {
        if (link == null || link.isOpaque()) return null;
        Target t = new Target();
        t.type = String.valueOf(link.getQueryParameter("t"));
        String id = link.getQueryParameter("id"), name = link.getQueryParameter("n"), kind = link.getQueryParameter("k");
        t.id = id == null ? "" : id;
        t.name = name == null ? "" : name.trim();
        if (t.name.length() > 120) t.name = t.name.substring(0, 120);
        t.kind = Studios.NETWORK.equals(kind) ? Studios.NETWORK : Studios.STUDIO;
        String list = link.getQueryParameter("l");
        if (list != null && list.matches("[a-z0-9]{6,12}")) t.listId = list;
        String user = link.getQueryParameter("u");
        if (user != null && user.matches("[a-f0-9]{12}")) t.userId = user;
        // A posted list's page on the site (or one person's lists), with nothing else: fetched by its id.
        if ("null".equals(t.type) && (!t.listId.isEmpty() || !t.userId.isEmpty())) t.type = SCENES;
        switch (t.type) {
            case MOVIE: case SERIES:
                if (!t.id.matches("tt\\d{5,10}")) return null;
                readScenes(link, t);
                return t;
            case SCENES: return t.listId.isEmpty() && t.userId.isEmpty() ? null : t;
            case COMPANY: return t.id.matches("Q\\d{1,10}") && !t.name.isEmpty() ? t : null;
            case PERSON:
                if (!t.id.isEmpty() && !t.id.matches("Q\\d{1,10}")) return null;
                return t.id.isEmpty() && t.name.isEmpty() ? null : t;
            default: return null;
        }
    }
}
