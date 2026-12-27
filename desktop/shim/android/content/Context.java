package android.content;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * What the shared code knows as "the app": where its files live, its saved settings and its
 * words. On a computer that is a folder in the user's own app-data place.
 */
public class Context {
    public static final int MODE_PRIVATE = 0;

    private final File home;
    private final Properties words = new Properties();
    private final Map<String, Store> stores = new HashMap<>();
    private final Resources resources = new Resources();

    public Context(File home) {
        this.home = home;
        new File(home, "files").mkdirs();
        new File(home, "cache").mkdirs();
        try (InputStream in = Context.class.getResourceAsStream("/strings.properties")) { if (in != null) words.load(in); }
        catch (java.io.IOException ignored) { }
    }

    public Context getApplicationContext() { return this; }
    public File getFilesDir() { return new File(home, "files"); }
    public File getNoBackupFilesDir() { return getFilesDir(); }
    public File getCacheDir() { return new File(home, "cache"); }
    public String getPackageName() { return "com.zgenmedia.phonetv.desktop"; }
    public Resources getResources() { return resources; }

    public String getString(int id) { return words.getProperty("" + id, ""); }
    public String getString(int id, Object... args) { return String.format(getString(id), args); }

    public synchronized SharedPreferences getSharedPreferences(String name, int mode) {
        Store s = stores.get(name);
        if (s == null) stores.put(name, s = new Store(new File(home, "prefs-" + name + ".json")));
        return s;
    }

    public final class Resources {
        public String getQuantityString(int id, int n, Object... args) {
            String one = words.getProperty(id + ".one"), other = words.getProperty(id + ".other", one == null ? "" : one);
            return String.format(n == 1 && one != null ? one : other, args);
        }
        public String getString(int id) { return Context.this.getString(id); }
        public String getString(int id, Object... args) { return Context.this.getString(id, args); }
    }

    /** Settings kept as one small JSON file, written whole each time so a crash can't leave half of one. */
    private static final class Store implements SharedPreferences {
        private final File file;
        private final Map<String, Object> all = new LinkedHashMap<>();

        Store(File file) {
            this.file = file;
            try {
                if (file.length() > 0) {
                    JSONObject o = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                    for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                        String k = it.next();
                        JSONObject e = o.getJSONObject(k);
                        Object v = e.get("v");
                        switch (e.getString("t")) {
                            case "b": all.put(k, (Boolean) v); break;
                            case "i": all.put(k, ((Number) v).intValue()); break;
                            case "l": all.put(k, ((Number) v).longValue()); break;
                            case "f": all.put(k, ((Number) v).floatValue()); break;
                            case "S": { Set<String> set = new HashSet<>(); JSONArray a = (JSONArray) v; for (int i = 0; i < a.length(); i++) set.add(a.getString(i)); all.put(k, set); break; }
                            default: all.put(k, String.valueOf(v));
                        }
                    }
                }
            } catch (Exception ignored) { /* a damaged file starts clean */ }
        }

        private synchronized void save() {
            try {
                JSONObject o = new JSONObject();
                for (Map.Entry<String, Object> e : all.entrySet()) {
                    Object v = e.getValue();
                    String t = v instanceof Boolean ? "b" : v instanceof Integer ? "i" : v instanceof Long ? "l" : v instanceof Float ? "f" : v instanceof Set ? "S" : "s";
                    o.put(e.getKey(), new JSONObject().put("t", t).put("v", v instanceof Set ? new JSONArray((Set<?>) v) : v));
                }
                File tmp = new File(file.getPath() + ".tmp");
                Files.write(tmp.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
                Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception ignored) { /* kept in memory for this run */ }
        }

        @Override public synchronized Map<String, ?> getAll() { return new LinkedHashMap<>(all); }
        @Override public synchronized String getString(String k, String d) { Object v = all.get(k); return v instanceof String ? (String) v : d; }
        @SuppressWarnings("unchecked")
        @Override public synchronized Set<String> getStringSet(String k, Set<String> d) { Object v = all.get(k); return v instanceof Set ? new HashSet<>((Set<String>) v) : d; }
        @Override public synchronized int getInt(String k, int d) { Object v = all.get(k); return v instanceof Integer ? (Integer) v : d; }
        @Override public synchronized long getLong(String k, long d) { Object v = all.get(k); return v instanceof Number ? ((Number) v).longValue() : d; }
        @Override public synchronized float getFloat(String k, float d) { Object v = all.get(k); return v instanceof Number ? ((Number) v).floatValue() : d; }
        @Override public synchronized boolean getBoolean(String k, boolean d) { Object v = all.get(k); return v instanceof Boolean ? (Boolean) v : d; }
        @Override public synchronized boolean contains(String k) { return all.containsKey(k); }
        @Override public Editor edit() { return new Edit(); }

        private final class Edit implements Editor {
            private final Map<String, Object> put = new LinkedHashMap<>();
            private final Set<String> gone = new HashSet<>();
            private boolean wipe;
            private Editor set(String k, Object v) { if (v == null) gone.add(k); else { gone.remove(k); put.put(k, v); } return this; }
            @Override public Editor putString(String k, String v) { return set(k, v); }
            @Override public Editor putStringSet(String k, Set<String> v) { return set(k, v == null ? null : new HashSet<>(v)); }
            @Override public Editor putInt(String k, int v) { return set(k, v); }
            @Override public Editor putLong(String k, long v) { return set(k, v); }
            @Override public Editor putFloat(String k, float v) { return set(k, v); }
            @Override public Editor putBoolean(String k, boolean v) { return set(k, v); }
            @Override public Editor remove(String k) { put.remove(k); gone.add(k); return this; }
            @Override public Editor clear() { wipe = true; return this; }
            @Override public boolean commit() {
                synchronized (Store.this) {
                    if (wipe) all.clear();
                    for (String k : gone) all.remove(k);
                    all.putAll(put);
                    save();
                }
                return true;
            }
            @Override public void apply() { commit(); }
        }
    }
}
