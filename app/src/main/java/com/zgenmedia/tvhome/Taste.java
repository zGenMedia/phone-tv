package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What the viewer said yes and no to in the swipe tune, kept as a score per genre, separately
 * for films and shows. It tunes the banner and puts the liked kinds first in Top picks.
 * Titles already answered are never shown again.
 */
final class Taste {
    private final SharedPreferences sp;

    Taste(Context c) { sp = c.getSharedPreferences("home", Context.MODE_PRIVATE); }

    private JSONObject scores(boolean shows) {
        try { return new JSONObject(sp.getString(shows ? "tasteShows" : "tasteFilms", "{}")); }
        catch (JSONException e) { return new JSONObject(); }
    }

    Set<String> answered() {
        Set<String> out = new LinkedHashSet<>();
        for (String id : sp.getString("tasteSeen", "").split(",")) if (!id.isEmpty()) out.add(id);
        return out;
    }

    /** One answer: +1 to each of the title's genres for yes, -1 for no, nothing for "not sure". */
    void answer(MediaItem m, int vote) {
        Set<String> seen = answered();
        seen.add(m.id);
        List<String> keep = new ArrayList<>(seen);
        if (keep.size() > 600) keep = keep.subList(keep.size() - 600, keep.size());
        SharedPreferences.Editor ed = sp.edit().putString("tasteSeen", android.text.TextUtils.join(",", keep));
        if (vote != 0) {
            boolean shows = m.isShow();
            JSONObject s = scores(shows);
            try {
                for (String g : split(m.genres)) s.put(g, s.optInt(g, 0) + vote);
            } catch (JSONException ignored) { }
            ed.putString(shows ? "tasteShows" : "tasteFilms", s.toString());
        }
        ed.apply();
    }

    /** How much the viewer likes a title's kind, from what they answered. 0 when nothing is known. */
    int score(MediaItem m) {
        JSONObject s = scores(m.isShow());
        int total = 0;
        for (String g : split(m.genres)) total += s.optInt(g, 0);
        return total;
    }

    /** The liked genres, best first, only those with more yes than no. */
    List<String> liked(boolean shows) {
        JSONObject s = scores(shows);
        List<Map.Entry<String, Integer>> all = new ArrayList<>();
        for (java.util.Iterator<String> it = s.keys(); it.hasNext(); ) {
            String g = it.next();
            int v = s.optInt(g, 0);
            if (v > 0) all.add(new java.util.AbstractMap.SimpleEntry<>(g, v));
        }
        Collections.sort(all, (a, b) -> b.getValue() - a.getValue());
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : all) out.add(e.getKey());
        return out;
    }

    /** Two or three liked genres as words the banner tune understands ("comedy thriller"), or "" when too little is known. */
    String bannerWords(boolean shows) {
        List<String> words = new ArrayList<>();
        for (String g : liked(shows)) {
            String w = g.toLowerCase(Locale.ROOT).replace("science fiction", "sci-fi");
            if (HeroMood.parse(w).isEmpty()) continue; // a genre the banner can't search for
            words.add(w);
            if (words.size() == 2) break;
        }
        if (words.isEmpty()) return "";
        if (shows) words.add("shows");
        return android.text.TextUtils.join(" ", words);
    }

    static List<String> split(String genres) {
        List<String> out = new ArrayList<>();
        if (genres == null) return out;
        for (String g : genres.split(",")) { String t = g.trim(); if (!t.isEmpty()) out.add(t); }
        return out;
    }
}
