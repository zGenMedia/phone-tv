package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * People who share the TV. Each profile has its own Library (saved titles, actors,
 * history) and its own Continue watching; settings, sign-ins and add-ons are shared
 * by the household, as on a streaming box.
 *
 * The first profile is the one every install already has: its id is empty, so its
 * files keep their original names and nothing moves when profiles are first used.
 */
final class Profiles {
    static final int[] COLORS = {0xFFE5A50A, 0xFF3D8BFD, 0xFFE0457B, 0xFF2BB673, 0xFF9B5DE5, 0xFFF26B38, 0xFF13B5C8};
    private static final String PREFS = "profiles", K_LIST = "list", K_CURRENT = "current", K_ASK = "askOnStart";

    static final class Profile {
        String id = "", name = "";
        int color = COLORS[0];
        /** The PIN, scrambled, or empty when the profile opens without one. */
        String pin = "";
        /** A kids profile shows family titles only. */
        boolean kids;
    }

    private Profiles() {}

    private static SharedPreferences sp(Context c) { return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    static String currentId(Context c) { return sp(c).getString(K_CURRENT, ""); }

    /** "library.json" for the first profile, "library-ab12cd.json" for the others. */
    static String fileName(String base, String profileId) {
        return profileId == null || profileId.isEmpty() ? base + ".json" : base + "-" + profileId + ".json";
    }

    static List<Profile> all(Context c) {
        List<Profile> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp(c).getString(K_LIST, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Profile p = new Profile();
                p.id = o.optString("id");
                p.name = o.optString("name");
                p.color = o.optInt("color", COLORS[i % COLORS.length]);
                p.pin = o.optString("pin", "");
                p.kids = o.optBoolean("kids", false);
                out.add(p);
            }
        } catch (JSONException ignored) { /* start over with the default below */ }
        if (out.isEmpty() || !out.get(0).id.isEmpty()) {
            Profile first = new Profile();
            first.name = c.getString(R.string.profile_default_name);
            out.add(0, first);
        }
        return out;
    }

    static Profile current(Context c) {
        String id = currentId(c);
        for (Profile p : all(c)) if (p.id.equals(id)) return p;
        return all(c).get(0);
    }

    static boolean several(Context c) { return all(c).size() > 1; }

    static Profile add(Context c, String name) {
        List<Profile> list = all(c);
        Profile p = new Profile();
        p.id = UUID.randomUUID().toString().substring(0, 8);
        p.name = name.trim().isEmpty() ? c.getString(R.string.profile_new_name, list.size() + 1) : name.trim();
        p.color = COLORS[list.size() % COLORS.length];
        list.add(p);
        save(c, list);
        return p;
    }

    /** Makes sure a profile from another device exists here, under the same id. One that's here already is left as it is. */
    static void adopt(Context c, String id, String name, int color) {
        if (id == null || id.isEmpty()) return; // the first profile always exists
        List<Profile> list = all(c);
        for (Profile p : list) if (p.id.equals(id)) return;
        Profile p = new Profile();
        p.id = id.replaceAll("[^A-Za-z0-9]", "");
        if (p.id.isEmpty()) return;
        p.name = name == null || name.trim().isEmpty() ? c.getString(R.string.profile_new_name, list.size() + 1) : name.trim();
        p.color = color;
        list.add(p);
        save(c, list);
    }

    static void rename(Context c, String id, String name) {
        List<Profile> list = all(c);
        for (Profile p : list) if (p.id.equals(id) && !name.trim().isEmpty()) p.name = name.trim();
        save(c, list);
    }

    /** The PIN as it is kept: scrambled together with the profile it belongs to, never the digits themselves. */
    static String scramble(String id, String pin) {
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(("phonetv:" + id + ":" + pin).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x));
            return b.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** Sets a profile's PIN; an empty one takes it off. Four to eight digits. False when it isn't that. */
    static boolean setPin(Context c, String id, String pin) {
        if (!pin.isEmpty() && !pin.matches("\\d{4,8}")) return false;
        List<Profile> list = all(c);
        for (Profile p : list) if (p.id.equals(id)) p.pin = pin.isEmpty() ? "" : scramble(id, pin);
        save(c, list);
        return true;
    }

    static boolean opens(Profile p, String typed) { return p.pin.isEmpty() || p.pin.equals(scramble(p.id, typed == null ? "" : typed.trim())); }

    static void setKids(Context c, String id, boolean kids) {
        List<Profile> list = all(c);
        for (Profile p : list) if (p.id.equals(id)) p.kids = kids;
        save(c, list);
    }

    /** A grown-up's PIN: any profile that isn't a kids one and has a PIN. Null when no such profile exists. */
    static Profile grownUpFor(Context c, String typed) {
        for (Profile p : all(c)) if (!p.kids && !p.pin.isEmpty() && opens(p, typed)) return p;
        return null;
    }

    static boolean anyGrownUpPin(Context c) {
        for (Profile p : all(c)) if (!p.kids && !p.pin.isEmpty()) return true;
        return false;
    }

    /**
     * Whether a kids profile shows this title: it has to be marked Family, Kids or Children, or
     * be animation that isn't also horror, crime or the like. A title with no genres at all is
     * left out: not knowing is not the same as suitable.
     */
    static boolean forKids(MediaItem m) {
        String g = (m.allGenres == null || m.allGenres.isEmpty() ? String.valueOf(m.genres) : m.allGenres).toLowerCase(java.util.Locale.ROOT);
        if (g.isEmpty()) return false;
        for (String no : new String[]{"horror", "thriller", "crime", "war", "adult", "erotic", "reality"}) if (g.contains(no)) return false;
        return g.contains("family") || g.contains("kids") || g.contains("children") || g.contains("animation");
    }

    /** The titles a kids profile shows, of these. */
    static List<MediaItem> forKids(List<MediaItem> items) {
        List<MediaItem> out = new ArrayList<>();
        for (MediaItem m : items) if (forKids(m)) out.add(m);
        return out;
    }

    /** Removes a profile and its files. The first profile can't be removed. */
    static void remove(Context c, String id) {
        if (id.isEmpty()) return;
        List<Profile> list = all(c);
        list.removeIf(p -> p.id.equals(id));
        save(c, list);
        for (String base : new String[]{"library", "progress"}) {
            //noinspection ResultOfMethodCallIgnored
            new java.io.File(c.getFilesDir(), fileName(base, id)).delete();
        }
        if (currentId(c).equals(id)) switchTo(c, "");
    }

    static void switchTo(Context c, String id) { sp(c).edit().putString(K_CURRENT, id).apply(); }

    static boolean askOnStart(Context c) { return sp(c).getBoolean(K_ASK, true); }
    static void setAskOnStart(Context c, boolean ask) { sp(c).edit().putBoolean(K_ASK, ask).apply(); }

    private static void save(Context c, List<Profile> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Profile p : list) arr.put(new JSONObject().put("id", p.id).put("name", p.name).put("color", p.color).put("pin", p.pin).put("kids", p.kids));
        } catch (JSONException ignored) { /* plain values only */ }
        sp(c).edit().putString(K_LIST, arr.toString()).apply();
    }
}
