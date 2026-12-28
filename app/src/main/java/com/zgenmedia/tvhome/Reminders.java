package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Shows the viewer asked to be told about, picked in the TV guide. Kept on this device: a
 * reminder set in the living room shouldn't go off on someone's phone.
 */
final class Reminders {
    static final class Item {
        String channel = "", channelName = "", title = "";
        long start, end;

        private JSONObject json() throws JSONException {
            return new JSONObject().put("c", channel).put("n", channelName).put("t", title).put("s", start).put("e", end);
        }

        private static Item of(JSONObject o) {
            Item i = new Item();
            i.channel = o.optString("c"); i.channelName = o.optString("n"); i.title = o.optString("t");
            i.start = o.optLong("s"); i.end = o.optLong("e");
            return i;
        }
    }

    private static final long MINUTE = 60_000L, MOVED_AT_MOST = 6 * 60 * MINUTE;
    private static final int MOST = 100;
    private final Context context;
    private final SharedPreferences sp;

    Reminders(Context c) { context = c; sp = c.getSharedPreferences("home", Context.MODE_PRIVATE); }

    /** All of them, the soonest first. */
    List<Item> all() {
        List<Item> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp.getString("liveReminders", "[]"));
            for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null) out.add(Item.of(a.optJSONObject(i)));
        } catch (JSONException broken) { /* none, then */ }
        Collections.sort(out, (x, y) -> Long.compare(x.start, y.start));
        return out;
    }

    private void keep(List<Item> list) {
        JSONArray a = new JSONArray();
        try { for (Item i : list) a.put(i.json()); } catch (JSONException impossible) { return; }
        sp.edit().putString("liveReminders", a.toString()).apply();
    }

    boolean has(String channel, long start) {
        for (Item i : all()) if (i.start == start && i.channel.equals(channel)) return true;
        return false;
    }

    /** Sets a reminder, or takes it off again. @return whether there is one now */
    boolean flip(Iptv.Channel c, LiveGuide.Show s) {
        List<Item> list = all();
        for (Item i : list) if (i.start == s.start && i.channel.equals(c.key)) { list.remove(i); keep(list); return false; }
        Item i = new Item();
        i.channel = c.key; i.channelName = LiveSet.trimmed(c.name, new LiveSet(context).trims()); i.title = s.title; i.start = s.start; i.end = s.end;
        list.add(i);
        while (list.size() > MOST) list.remove(0);
        keep(list);
        return true;
    }

    void remove(Item gone) {
        List<Item> list = all();
        for (Item i : list) if (i.start == gone.start && i.channel.equals(gone.channel)) { list.remove(i); break; }
        keep(list);
    }

    /** Guides change: a show that has moved by a few hours takes its reminder along. */
    void follow(LiveGuide guide) {
        List<Item> list = all();
        boolean moved = false;
        for (Item i : list) {
            LiveGuide.Show best = null;
            for (LiveGuide.Show s : guide.shows(i.channel)) {
                if (!s.title.equals(i.title) || Math.abs(s.start - i.start) > MOVED_AT_MOST) continue;
                if (best == null || Math.abs(s.start - i.start) < Math.abs(best.start - i.start)) best = s;
            }
            if (best == null || best.start == i.start && best.end == i.end) continue;
            i.start = best.start;
            i.end = best.end;
            moved = true;
        }
        if (moved) keep(list);
    }

    /** How long before a show starts the viewer wants to hear. */
    private long lead() { return new LiveSet(context).num("remind") * MINUTE; }

    /** When the next one is due; 0 with none. */
    long next() {
        List<Item> list = all();
        return list.isEmpty() ? 0 : list.get(0).start - lead();
    }

    /**
     * Takes out and returns the ones due by now. One whose show ended while the device was off
     * is dropped without a word.
     */
    List<Item> due(long now) {
        List<Item> list = all(), out = new ArrayList<>(), left = new ArrayList<>();
        for (Item i : list) {
            if (i.end <= now) continue;
            if (i.start - lead() <= now) out.add(i); else left.add(i);
        }
        if (left.size() != list.size()) keep(left);
        return out;
    }

    /** "8:00 PM on Channel", or that it is on already. */
    static String line(Context c, Item i, long now) {
        String at = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new java.util.Date(i.start));
        return c.getString(i.start <= now ? R.string.remind_on_now : R.string.remind_starts, at, i.channelName);
    }
}
