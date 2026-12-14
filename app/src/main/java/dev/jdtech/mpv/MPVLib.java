package dev.jdtech.mpv;

import android.content.Context;
import android.view.Surface;

/**
 * The Java side of the second engine (mpv), which arrives as a plug-in.
 *
 * The package, the class name and every native method here are fixed by the plug-in's native
 * library, which looks them up by name; so are the callbacks at the bottom, which its event
 * thread calls. Nothing else in the app touches this class until the plug-in is known to be
 * installed, because loading it without the libraries throws.
 */
public final class MPVLib {
    /** What the engine reports. Called on the engine's own thread, never the main one. */
    public interface Listener {
        void event(int id);
        /** @param reason one of the END_* values; error is mpv's own code when reason is END_ERROR */
        void endFile(int reason, int error);
        /** A watched property changed. value is a Long, Double, Boolean, String or null. */
        void property(String name, Object value);
        void log(String prefix, int level, String text);
    }

    // mpv's own numbers (client.h).
    public static final int EVENT_SHUTDOWN = 1, EVENT_START_FILE = 6, EVENT_END_FILE = 7, EVENT_FILE_LOADED = 8,
            EVENT_PLAYBACK_RESTART = 21;
    public static final int FORMAT_NONE = 0, FORMAT_STRING = 1, FORMAT_FLAG = 3, FORMAT_INT64 = 4, FORMAT_DOUBLE = 5;
    public static final int END_EOF = 0, END_STOP = 2, END_QUIT = 3, END_ERROR = 4;

    static {
        System.loadLibrary("mpv");
        System.loadLibrary("player");
    }

    private long instance;
    private final Listener listener;

    private MPVLib(Listener listener) { this.listener = listener; }

    public static MPVLib create(Context context, Listener listener) {
        MPVLib m = new MPVLib(listener);
        m.instance = m.nativeCreate(m, context.getApplicationContext());
        if (m.instance == 0) throw new IllegalStateException("mpv wouldn't start");
        return m;
    }

    public void init() { nativeInit(instance); }

    public void destroy() {
        if (instance == 0) return;
        long was = instance;
        instance = 0;
        nativeDestroy(was);
    }

    public void attachSurface(Surface s) { if (instance != 0) nativeAttachSurface(instance, s); }
    public void detachSurface() { if (instance != 0) nativeDetachSurface(instance); }
    public void command(String... args) { if (instance != 0) nativeCommand(instance, args); }
    public int setOptionString(String name, String value) { return instance == 0 ? -1 : nativeSetOptionString(instance, name, value); }
    public Integer getPropertyInt(String name) { return instance == 0 ? null : nativeGetPropertyInt(instance, name); }
    public Double getPropertyDouble(String name) { return instance == 0 ? null : nativeGetPropertyDouble(instance, name); }
    public Boolean getPropertyBoolean(String name) { return instance == 0 ? null : nativeGetPropertyBoolean(instance, name); }
    public String getPropertyString(String name) { return instance == 0 ? null : nativeGetPropertyString(instance, name); }
    public void setPropertyInt(String name, int v) { if (instance != 0) nativeSetPropertyInt(instance, name, v); }
    public void setPropertyDouble(String name, double v) { if (instance != 0) nativeSetPropertyDouble(instance, name, v); }
    public void setPropertyBoolean(String name, boolean v) { if (instance != 0) nativeSetPropertyBoolean(instance, name, v); }
    public void setPropertyString(String name, String v) { if (instance != 0) nativeSetPropertyString(instance, name, v); }
    public void observeProperty(String name, int format) { if (instance != 0) nativeObserveProperty(instance, name, format); }
    public int requestLogMessages(String level) { return instance == 0 ? -1 : nativeRequestLogMessages(instance, level); }

    private native long nativeCreate(MPVLib self, Context context);
    private native void nativeInit(long instance);
    private native void nativeDestroy(long instance);
    private native void nativeAttachSurface(long instance, Surface surface);
    private native void nativeDetachSurface(long instance);
    private native void nativeCommand(long instance, String[] args);
    private native int nativeRequestLogMessages(long instance, String level);
    private native int nativeSetOptionString(long instance, String name, String value);
    private native Integer nativeGetPropertyInt(long instance, String name);
    private native void nativeSetPropertyInt(long instance, String name, int value);
    private native Double nativeGetPropertyDouble(long instance, String name);
    private native void nativeSetPropertyDouble(long instance, String name, double value);
    private native Boolean nativeGetPropertyBoolean(long instance, String name);
    private native void nativeSetPropertyBoolean(long instance, String name, boolean value);
    private native String nativeGetPropertyString(long instance, String name);
    private native void nativeSetPropertyString(long instance, String name, String value);
    private native void nativeObserveProperty(long instance, String name, int format);

    // Called by the native side, by name.
    public void event(int id) { listener.event(id); }
    public void eventEndFile(int reason, int error) { listener.endFile(reason, error); }
    public void eventProperty(String name) { listener.property(name, null); }
    public void eventProperty(String name, long value) { listener.property(name, value); }
    public void eventProperty(String name, double value) { listener.property(name, value); }
    public void eventProperty(String name, boolean value) { listener.property(name, value); }
    public void eventProperty(String name, String value) { listener.property(name, value); }
    public void logMessage(String prefix, int level, String text) { listener.log(prefix, level, text); }
}
