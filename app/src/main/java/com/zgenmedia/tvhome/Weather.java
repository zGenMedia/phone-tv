package com.zgenmedia.tvhome;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The temperature beside the clock, for a town the viewer names. Off until one is.
 *
 * Open-Meteo answers it: no key, no account. It is told the town's position and nothing else;
 * the device's own location is never read.
 */
final class Weather {
    static final class Place { String name; double lat, lon; }
    private static final long GOOD_FOR = 30 * 60_000L;
    private static String line = "", lineFor = "";
    private static long at;

    private Weather() { }

    static List<Place> find(String typed) throws IOException, JSONException {
        JSONArray all = new JSONObject(new String(Http.get("https://geocoding-api.open-meteo.com/v1/search?count=8&name=" + Iptv.enc(typed.trim())), StandardCharsets.UTF_8)).optJSONArray("results");
        List<Place> out = new ArrayList<>();
        for (int i = 0; all != null && i < all.length(); i++) {
            JSONObject o = all.getJSONObject(i);
            Place p = new Place();
            p.name = o.optString("name") + (o.optString("admin1").isEmpty() ? "" : ", " + o.optString("admin1")) + (o.optString("country").isEmpty() ? "" : ", " + o.optString("country"));
            p.lat = o.optDouble("latitude"); p.lon = o.optDouble("longitude");
            out.add(p);
        }
        return out;
    }

    /** What is known without asking: empty the first time. */
    static synchronized String known(Prefs p) { return lineFor.equals(key(p)) ? line : ""; }
    static synchronized boolean old(Prefs p) { return !p.weatherPlace().isEmpty() && (!lineFor.equals(key(p)) || System.currentTimeMillis() - at > GOOD_FOR); }
    private static String key(Prefs p) { return p.weatherAt() + p.weatherFahrenheit(); }

    /** Asks for it. Blocking. */
    static void refresh(Prefs p) throws IOException, JSONException {
        String key = key(p);
        String[] where = p.weatherAt().split(",");
        if (where.length != 2) return;
        JSONObject now = new JSONObject(new String(Http.get("https://api.open-meteo.com/v1/forecast?latitude=" + where[0] + "&longitude=" + where[1]
                + "&current=temperature_2m,weather_code,is_day" + (p.weatherFahrenheit() ? "&temperature_unit=fahrenheit" : "")), StandardCharsets.UTF_8)).getJSONObject("current");
        String said = sign(now.optInt("weather_code"), now.optInt("is_day", 1) == 1) + " " + Math.round(now.getDouble("temperature_2m")) + "\u00b0";
        synchronized (Weather.class) { line = said; lineFor = key; at = System.currentTimeMillis(); }
    }

    /** The World Meteorological Organization's codes, as one sign each. */
    static String sign(int code, boolean day) {
        if (code == 0) return day ? "\u2600" : "\uD83C\uDF19";
        if (code <= 2) return day ? "\u26C5" : "\u2601";
        if (code == 3) return "\u2601";
        if (code <= 48) return "\uD83C\uDF2B";
        if (code <= 67 || code >= 80 && code <= 82) return "\uD83C\uDF27";
        if (code <= 77 || code == 85 || code == 86) return "\u2744";
        return "\u26C8";
    }
}
