package android.os;

/** Android's "run this on the screen's thread". The desktop app points it at its own. */
public class Handler {
    public static volatile java.util.concurrent.Executor main = Runnable::run;
    private static final java.util.concurrent.ScheduledExecutorService LATER = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "phonetv-later"); t.setDaemon(true); return t; });
    public Handler() { }
    public Handler(Looper l) { }
    public boolean post(Runnable r) { main.execute(r); return true; }
    public boolean postDelayed(Runnable r, long ms) { LATER.schedule(() -> main.execute(r), ms, java.util.concurrent.TimeUnit.MILLISECONDS); return true; }
}
