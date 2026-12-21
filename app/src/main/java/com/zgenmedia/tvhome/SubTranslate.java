package com.zgenmedia.tvhome;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Subtitles put into another language by an AI service the viewer has their own key for.
 *
 * Phone TV has no service of its own for this and sends nothing anywhere unless the viewer
 * has typed in a key. It speaks the chat format most services answer to (OpenAI's, which
 * OpenRouter, Groq, Google's compatible address and a local Ollama also take), so the viewer
 * chooses the service by giving its address, key and model.
 *
 * Only the words go out, a batch of lines at a time, each numbered. The timings never leave
 * the device and are put back afterwards, so a line the service drops or mangles costs that
 * one line (it stays in the first language), not the timing of the rest.
 */
final class SubTranslate {
    static final String DEFAULT_BASE = "https://api.openai.com/v1", DEFAULT_MODEL = "gpt-4o-mini";
    private static final int BATCH = 60;

    static final class Cue {
        long startMs, endMs;
        String text;
    }

    interface Progress { void at(int done, int of); }

    private SubTranslate() { }

    private static final Pattern TIMES = Pattern.compile("(?:(\\d+):)?(\\d{1,2}):(\\d{2})[.,](\\d{1,3})\\s*-->\\s*(?:(\\d+):)?(\\d{1,2}):(\\d{2})[.,](\\d{1,3})");

    /** The lines of an SRT or WebVTT file. Anything else gives an empty list. */
    static List<Cue> parse(String file) {
        List<Cue> out = new ArrayList<>();
        String[] lines = file.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n').split("\n");
        for (int i = 0; i < lines.length; i++) {
            Matcher m = TIMES.matcher(lines[i]);
            if (!m.find()) continue;
            Cue c = new Cue();
            c.startMs = ms(m.group(1), m.group(2), m.group(3), m.group(4));
            c.endMs = ms(m.group(5), m.group(6), m.group(7), m.group(8));
            StringBuilder text = new StringBuilder();
            while (i + 1 < lines.length && !lines[i + 1].trim().isEmpty()) {
                if (text.length() > 0) text.append('\n');
                text.append(lines[++i].trim());
            }
            c.text = text.toString();
            if (!c.text.isEmpty()) out.add(c);
        }
        return out;
    }

    private static long ms(String h, String m, String s, String frac) {
        while (frac.length() < 3) frac += "0";
        return ((h == null ? 0 : Long.parseLong(h)) * 3600 + Long.parseLong(m) * 60 + Long.parseLong(s)) * 1000 + Long.parseLong(frac);
    }

    static String toVtt(List<Cue> cues) {
        StringBuilder b = new StringBuilder("WEBVTT\n\n");
        for (Cue c : cues) b.append(stamp(c.startMs)).append(" --> ").append(stamp(c.endMs)).append('\n').append(c.text).append("\n\n");
        return b.toString();
    }

    private static String stamp(long ms) {
        return String.format(java.util.Locale.ROOT, "%02d:%02d:%02d.%03d", ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000);
    }

    /** What is asked of the service for one batch: numbered lines in, the same numbers out. */
    static String question(List<Cue> cues, int from, int to) {
        StringBuilder b = new StringBuilder();
        for (int i = from; i < to; i++) b.append(i + 1).append('|').append(cues.get(i).text.replace("\n", " // ")).append('\n');
        return b.toString();
    }

    private static final Pattern ANSWER = Pattern.compile("^\\s*(\\d+)\\s*\\|\\s?(.*)$");

    /** Puts an answer's lines onto the cues they are numbered for. Returns how many were filled. */
    static int fill(List<Cue> cues, int from, int to, String answer) {
        int filled = 0;
        for (String line : answer.split("\n")) {
            Matcher m = ANSWER.matcher(line);
            if (!m.matches()) continue;
            int n;
            try { n = Integer.parseInt(m.group(1)) - 1; } catch (NumberFormatException e) { continue; }
            String text = m.group(2).trim();
            if (n < from || n >= to || text.isEmpty()) continue; // a number that was never asked about
            cues.get(n).text = text.replace(" // ", "\n").replace("//", "\n").trim();
            filled++;
        }
        return filled;
    }

    /**
     * Translates every cue in place. Blocking; a film takes about a minute.
     *
     * @throws IOException with the service's own words when it refuses (a wrong key, no credit, an unknown model)
     */
    static void translate(List<Cue> cues, String language, String base, String key, String model, Progress progress) throws IOException {
        String address = (base == null || base.trim().isEmpty() ? DEFAULT_BASE : base.trim()).replaceAll("/+$", "") + "/chat/completions";
        String ask = "You translate film subtitles into " + language + ". Each input line is a number, a bar, and the words. "
                + "Answer with the same numbers, one line each, in the form number|translation. Keep \" // \" where it appears: it marks a line break. "
                + "Translate naturally, as spoken. Do not add notes, do not merge or drop lines.";
        for (int from = 0; from < cues.size(); from += BATCH) {
            int to = Math.min(cues.size(), from + BATCH);
            String answer = null;
            IOException last = null;
            for (int attempt = 0; attempt < 2 && answer == null; attempt++) {
                try { answer = chat(address, key, model == null || model.trim().isEmpty() ? DEFAULT_MODEL : model.trim(), ask, question(cues, from, to)); }
                catch (Refused no) { throw no; } // asking again won't change a wrong key
                catch (IOException slow) { last = slow; }
            }
            if (answer == null) throw last;
            fill(cues, from, to, answer);
            if (progress != null) progress.at(to, cues.size());
        }
    }

    /** The service said no, in its own words. */
    static final class Refused extends IOException {
        Refused(String why) { super(why); }
    }

    private static String chat(String address, String key, String model, String system, String user) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        try {
            JSONObject body = new JSONObject().put("model", model).put("temperature", 0)
                    .put("messages", new JSONArray().put(new JSONObject().put("role", "system").put("content", system))
                            .put(new JSONObject().put("role", "user").put("content", user)));
            byte[] b = body.toString().getBytes(StandardCharsets.UTF_8);
            c.setRequestMethod("POST");
            c.setConnectTimeout(15_000);
            c.setReadTimeout(120_000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            if (key != null && !key.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + key);
            try (OutputStream out = c.getOutputStream()) { out.write(b); }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : new String(Http.readAll(in), StandardCharsets.UTF_8);
            if (code >= 400) {
                String why = "the service answered " + code;
                try {
                    JSONObject e = new JSONObject(text).optJSONObject("error");
                    if (e != null && !e.optString("message").isEmpty()) why = e.optString("message");
                } catch (JSONException ignored) { /* the number will do */ }
                if (code == 429 || code >= 500) throw new IOException(why); // busy: worth one more try
                throw new Refused(why);
            }
            return new JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "");
        } catch (JSONException e) {
            throw new IOException("the service's answer couldn't be read");
        } finally { c.disconnect(); }
    }
}
