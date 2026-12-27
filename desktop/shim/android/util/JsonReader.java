package android.util;

import java.io.IOException;
import java.io.Reader;

/** Reads JSON as it arrives, with the same calls Android has. Gson's reader does the work. */
public final class JsonReader implements java.io.Closeable {
    private final com.google.gson.stream.JsonReader r;

    public JsonReader(Reader in) { r = new com.google.gson.stream.JsonReader(in); }

    public void setLenient(boolean on) { r.setLenient(on); }
    public JsonToken peek() throws IOException { return JsonToken.valueOf(r.peek().name()); }
    public void beginArray() throws IOException { r.beginArray(); }
    public void endArray() throws IOException { r.endArray(); }
    public void beginObject() throws IOException { r.beginObject(); }
    public void endObject() throws IOException { r.endObject(); }
    public boolean hasNext() throws IOException { return r.hasNext(); }
    public String nextName() throws IOException { return r.nextName(); }
    public String nextString() throws IOException {
        // Android gives true and false as words here, Gson refuses.
        return r.peek() == com.google.gson.stream.JsonToken.BOOLEAN ? String.valueOf(r.nextBoolean()) : r.nextString();
    }
    public boolean nextBoolean() throws IOException { return r.nextBoolean(); }
    public int nextInt() throws IOException { return r.nextInt(); }
    public long nextLong() throws IOException { return r.nextLong(); }
    public void nextNull() throws IOException { r.nextNull(); }
    public void skipValue() throws IOException { r.skipValue(); }
    @Override public void close() throws IOException { r.close(); }
}
