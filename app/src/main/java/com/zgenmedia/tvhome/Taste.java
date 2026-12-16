package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/**
 * What the viewer said yes and no to in the swipe tune, separately for films and shows.
 *
 * Every answer is counted against the title's traits: each genre ("g:Comedy"), its decade
 * ("d:1990s") and how well it's rated ("r:high"). A trait's chance of a yes is read as a
 * Beta(yes + 1, no + 1): with few answers it stays near even and uncertain, and it firms up
 * as answers come in. That one picture is used three ways:
 *  - which genre to ask about next: a draw from each genre's Beta (Thompson sampling), so
 *    likely favourites come up often but untried genres still get their turn;
 *  - which poster from a batch: the one whose traits together look most like a yes;
 *  - what the home screen leans to: the genres and decade with the best firm odds.
 * Ten yes for a kind is enough to go on; titles already answered never return.
 */
final class Taste {
    static final int ENOUGH = 10;

    private final SharedPreferences sp;

    Taste(Context c) { sp = c.getSharedPreferences("home", Context.MODE_PRIVATE); }

    private static String key(boolean shows) { return shows ? "tasteShows2" : "tasteFilms2"; }

    private JSONObject counts(boolean shows) {
        try { return new JSONObject(sp.getString(key(shows), "{}")); }
        catch (JSONException e) { return new JSONObject(); }
    }

    /** [yes, no] for one trait. */
    private static int[] of(JSONObject counts, String trait) {
        JSONArray a = counts.optJSONArray(trait);
        return a == null ? new int[]{0, 0} : new int[]{a.optInt(0), a.optInt(1)};
    }

    Set<String> answered() {
        Set<String> out = new LinkedHashSet<>();
        for (String id : sp.getString("tasteSeen", "").split(",")) if (!id.isEmpty()) out.add(id);
        return out;
    }

    /** How many yes and no answers a kind has: [yes, no]. */
    int[] tally(boolean shows) { return of(counts(shows), "all"); }

    /** Ten titles they'd watch is enough to go on. */
    boolean enough(boolean shows) { return tally(shows)[0] >= ENOUGH; }

    boolean anything() { int[] f = tally(false), s = tally(true); return f[0] + f[1] + s[0] + s[1] > 0; }

    /** Forgets every answer, so the tune can start again from nothing. */
    void reset() {
        sp.edit().remove("tasteSeen").remove(key(false)).remove(key(true))
                .remove("tasteFilms").remove("tasteShows").apply();
    }

    /** One answer: 1 yes, -1 no, 0 not sure (only remembered as answered). */
    void answer(MediaItem m, int vote) {
        Set<String> seen = answered();
        seen.add(m.id);
        List<String> keep = new ArrayList<>(seen);
        if (keep.size() > 800) keep = keep.subList(keep.size() - 800, keep.size());
        SharedPreferences.Editor ed = sp.edit().putString("tasteSeen", android.text.TextUtils.join(",", keep));
        if (vote != 0) {
            boolean shows = m.isShow();
            JSONObject c = counts(shows);
            try {
                List<String> traits = traits(m);
                traits.add("all");
                for (String t : traits) {
                    int[] yn = of(c, t);
                    if (vote > 0) yn[0]++; else yn[1]++;
                    c.put(t, new JSONArray().put(yn[0]).put(yn[1]));
                }
            } catch (JSONException ignored) { }
            ed.putString(key(shows), c.toString());
        }
        ed.apply();
    }

    /** A title's traits: its genres, its decade, and whether it's well rated. */
    static List<String> traits(MediaItem m) {
        List<String> out = new ArrayList<>();
        for (String g : split(m.genres)) out.add("g:" + g);
        String decade = decade(m.year);
        if (decade != null) out.add("d:" + decade);
        try {
            double r = Double.parseDouble(m.rating);
            out.add(r >= 7.5 ? "r:high" : r >= 6.3 ? "r:mid" : "r:low");
        } catch (RuntimeException unknown) { /* no rating, no trait */ }
        return out;
    }

    static String decade(String year) {
        if (year == null || year.length() < 4) return null;
        try {
            int y = Integer.parseInt(year.substring(0, 4));
            return y < 1900 || y > 2100 ? null : (y / 10 * 10) + "s";
        } catch (NumberFormatException e) { return null; }
    }

    /** The chance of a yes for a title, from its traits' odds taken together (each weighed by how sure it is). */
    double likelihood(MediaItem m) {
        JSONObject c = counts(m.isShow());
        double logOdds = 0;
        for (String t : traits(m)) {
            int[] yn = of(c, t);
            // The log of Beta(yes+1, no+1)'s mean odds: 0 with no answers, moving with each one.
            logOdds += Math.log((yn[0] + 1.0) / (yn[1] + 1.0));
        }
        return 1 / (1 + Math.exp(-logOdds));
    }

    /** -n..n, for putting liked kinds first: the likelihood centred on an even chance. */
    int score(MediaItem m) {
        if (!anything()) return 0;
        return (int) Math.round((likelihood(m) - 0.5) * 100);
    }

    /**
     * The genre to fetch posters for next. Each genre's chance of a yes is drawn from its Beta and
     * the best draw wins, so a favourite comes up often and a genre never asked about soon gets a try.
     * Every fifth turn goes to the least-asked genre outright, so "no" answers keep coming too.
     */
    String nextGenre(boolean shows, String[] genres, Random random, int turn) {
        JSONObject c = counts(shows);
        if (turn % 5 == 4) {
            String least = genres[0];
            int fewest = Integer.MAX_VALUE;
            for (String g : genres) {
                int[] yn = of(c, "g:" + g);
                int asked = yn[0] + yn[1];
                if (asked < fewest || asked == fewest && random.nextBoolean()) { fewest = asked; least = g; }
            }
            return least;
        }
        String best = genres[0];
        double top = -1;
        for (String g : genres) {
            int[] yn = of(c, "g:" + g);
            double draw = beta(yn[0] + 1, yn[1] + 1, random);
            if (draw > top) { top = draw; best = g; }
        }
        return best;
    }

    /** Whether older titles have been liked enough to ask about them (they come from the best-rated list). */
    boolean likesOlder(boolean shows) {
        JSONObject c = counts(shows);
        int yes = 0, no = 0;
        for (java.util.Iterator<String> it = c.keys(); it.hasNext(); ) {
            String t = it.next();
            if (!t.startsWith("d:")) continue;
            String d = decade(t.substring(2));
            if (d == null || Integer.parseInt(d.substring(0, 4)) >= 2000) continue;
            int[] yn = of(c, t);
            yes += yn[0];
            no += yn[1];
        }
        return yes > no;
    }

    /** Liked genres, best first: firm odds only (more yes than no, at least two yes). */
    List<String> liked(boolean shows) {
        JSONObject c = counts(shows);
        List<Object[]> all = new ArrayList<>();
        for (java.util.Iterator<String> it = c.keys(); it.hasNext(); ) {
            String t = it.next();
            if (!t.startsWith("g:")) continue;
            int[] yn = of(c, t);
            if (yn[0] < 2 || yn[0] <= yn[1]) continue;
            // Ranked by the low end of a rough interval, so two of two doesn't beat eight of ten.
            double n = yn[0] + yn[1] + 2.0, mean = (yn[0] + 1) / n;
            double low = mean - Math.sqrt(mean * (1 - mean) / (n + 1));
            all.add(new Object[]{t.substring(2), low});
        }
        Collections.sort(all, (x, y) -> Double.compare((double) y[1], (double) x[1]));
        List<String> out = new ArrayList<>();
        for (Object[] o : all) out.add((String) o[0]);
        return out;
    }

    /** The decade most liked, when it clearly is ("1990s"), else null. */
    String likedDecade(boolean shows) {
        JSONObject c = counts(shows);
        String best = null;
        int bestYes = 0;
        for (java.util.Iterator<String> it = c.keys(); it.hasNext(); ) {
            String t = it.next();
            if (!t.startsWith("d:")) continue;
            int[] yn = of(c, t);
            if (yn[0] >= 3 && yn[0] >= 2 * yn[1] && yn[0] > bestYes) { bestYes = yn[0]; best = t.substring(2); }
        }
        return best;
    }

    /** Words the banner tune understands ("comedy thriller 1990s shows"), or "" when too little is known. */
    String bannerWords(boolean shows) {
        List<String> words = new ArrayList<>();
        for (String g : liked(shows)) {
            String w = g.toLowerCase(Locale.ROOT).replace("science fiction", "sci-fi");
            if (HeroMood.parse(w).isEmpty()) continue; // a genre the banner can't search for
            words.add(w);
            if (words.size() == 2) break;
        }
        if (words.isEmpty()) return "";
        String decade = likedDecade(shows);
        if (decade != null && !decade.startsWith("202")) words.add(decade);
        if (shows) words.add("shows");
        return android.text.TextUtils.join(" ", words);
    }

    /** A draw from Beta(a, b), as two Gamma draws (Marsaglia and Tsang). */
    static double beta(double a, double b, Random r) {
        double x = gamma(a, r), y = gamma(b, r);
        return x / (x + y);
    }

    private static double gamma(double shape, Random r) {
        if (shape < 1) return gamma(shape + 1, r) * Math.pow(r.nextDouble(), 1 / shape);
        double d = shape - 1.0 / 3, c = 1 / Math.sqrt(9 * d);
        while (true) {
            double x = r.nextGaussian(), v = 1 + c * x;
            if (v <= 0) continue;
            v = v * v * v;
            double u = r.nextDouble();
            if (u < 1 - 0.0331 * x * x * x * x || Math.log(u) < 0.5 * x * x + d * (1 - v + Math.log(v))) return d * v;
        }
    }

    static List<String> split(String genres) {
        List<String> out = new ArrayList<>();
        if (genres == null) return out;
        for (String g : genres.split(",")) { String t = g.trim(); if (!t.isEmpty()) out.add(t); }
        return out;
    }
}
