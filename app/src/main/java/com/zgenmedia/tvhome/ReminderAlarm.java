package com.zgenmedia.tvhome;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.lang.ref.WeakReference;

/**
 * Tells the viewer that a show they asked about is starting. With Phone TV on the screen, home
 * or film, it is a box with Watch on it. With another app there it is a notification, and a
 * line over the picture, since most TVs keep notifications out of sight.
 */
public final class ReminderAlarm extends BroadcastReceiver {
    static final String ACTION = "com.zgenmedia.tvhome.REMIND", X_WATCH = "watchChannel";
    private static final String CHANNEL = "reminders";
    private static final long MINUTE = 60_000L, BOX_STAYS = 90_000;
    private static final int ASK_NOTIFICATIONS = 47;

    private static WeakReference<Activity> front = new WeakReference<>(null);
    private static AlertDialog box;
    private static Class<?> home = HomeActivity.class;
    private static boolean watching;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Runnable check;

    /** Keeps an eye on which screen is in front, and sets the next alarm. Called as each screen opens. */
    static void start(Activity a) {
        final Application app = a.getApplication();
        if (check == null) check = () -> tell(app);
        if (!watching) {
            watching = true;
            app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityResumed(Activity on) {
                    front = new WeakReference<>(on);
                    if (on instanceof HomeActivity) home = on.getClass();
                    tell(app);
                }
                @Override public void onActivityPaused(Activity on) { if (front.get() == on) front = new WeakReference<>(null); }
                @Override public void onActivityDestroyed(Activity on) {
                    if (box != null && box.isShowing() && box.getOwnerActivity() == on) { box.dismiss(); box = null; }
                }
                @Override public void onActivityCreated(Activity on, Bundle b) { }
                @Override public void onActivityStarted(Activity on) { }
                @Override public void onActivityStopped(Activity on) { }
                @Override public void onActivitySaveInstanceState(Activity on, Bundle b) { }
            });
        }
        arm(app);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        // Straight after a restart, or an update, alarms are gone: tell() sets the next one again.
        tell(context.getApplicationContext());
    }

    static boolean exact(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        return am != null && (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms());
    }

    /** The alarm for the next reminder. Without leave to be exact, Android picks the moment inside ten minutes, so it is asked for early. */
    static void arm(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        long next = new Reminders(c).next(), now = System.currentTimeMillis();
        if (check != null) {
            main.removeCallbacks(check);
            if (next > 0 && next - now < 24 * 60 * MINUTE) main.postDelayed(check, Math.max(0, next - now) + 200);
        }
        if (am == null) return;
        PendingIntent pi = PendingIntent.getBroadcast(c, 0, new Intent(c, ReminderAlarm.class).setAction(ACTION),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (next == 0) { am.cancel(pi); return; }
        next = Math.max(next, now + 1000);
        if (exact(c)) {
            try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi); return; }
            catch (SecurityException takenBack) { /* the other way, then */ }
        }
        am.setWindow(AlarmManager.RTC_WAKEUP, Math.max(now + 1000, next - 9 * MINUTE), 10 * MINUTE, pi);
    }

    /** Says what is due, and sets the alarm for what comes after. */
    private static void tell(Context c) {
        Reminders all = new Reminders(c);
        if (all.next() == 0) return;
        final Activity on = front.get();
        boolean seen = on != null && !on.isFinishing() && !on.isDestroyed();
        // With no exact alarm to wait for, one that came a little early is still the one meant.
        long now = System.currentTimeMillis(), early = seen || exact(c) ? 2_000 : 10 * MINUTE;
        for (Reminders.Item i : all.due(now + early)) {
            if (seen) show(on, i); else post(c, i);
        }
        arm(c);
    }

    private static void show(final Activity on, final Reminders.Item i) {
        final AlertDialog d = new Pad.Builder(on, R.style.PhoneTvDialog)
                .setTitle(i.title)
                .setMessage(Reminders.line(on, i, System.currentTimeMillis()))
                .setPositiveButton(R.string.remind_watch, (x, w) -> watch(on, i.channel))
                .setNegativeButton(R.string.remind_dismiss, null).create();
        d.setOwnerActivity(on);
        d.show();
        box = d;
        // Nobody there to answer: it goes by itself, and what was playing plays on.
        main.postDelayed(() -> { if (d.isShowing() && !on.isDestroyed()) d.dismiss(); }, BOX_STAYS);
    }

    static void watch(Activity on, String channel) {
        if (on instanceof PlayerActivity && ((PlayerActivity) on).tunedTo(channel)) return;
        on.startActivity(new Intent(on, home).putExtra(X_WATCH, channel).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private static void post(Context c, Reminders.Item i) {
        String line = Reminders.line(c, i, System.currentTimeMillis());
        android.widget.Toast.makeText(c, i.title + "\n" + line, android.widget.Toast.LENGTH_LONG).show();
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, c.getString(R.string.set_live_reminders), NotificationManager.IMPORTANCE_HIGH));
            b = new Notification.Builder(c, CHANNEL);
        } else b = old(c);
        int id = (i.channel + i.start).hashCode();
        b.setSmallIcon(R.drawable.ic_remind).setContentTitle(i.title).setContentText(line).setAutoCancel(true).setWhen(i.start).setShowWhen(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setContentIntent(PendingIntent.getActivity(c, id, new Intent(c, HomeActivity.class).putExtra(X_WATCH, i.channel)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        // Nothing to say it for once the show is over.
        if (Build.VERSION.SDK_INT >= 26) b.setTimeoutAfter(Math.max(MINUTE, i.end - System.currentTimeMillis()));
        nm.notify(id, b.build());
    }

    @SuppressWarnings("deprecation") // before Android 8 notifications had no channels
    private static Notification.Builder old(Context c) { return new Notification.Builder(c).setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL); }

    /** Sets or removes one from a screen, asking to show notifications the first time. @return whether it is set now */
    static boolean flip(Context c, Iptv.Channel ch, LiveGuide.Show s) {
        boolean on = new Reminders(c).flip(ch, s);
        arm(c);
        if (on && Build.VERSION.SDK_INT >= 33 && c instanceof Activity
                && c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            ((Activity) c).requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, ASK_NOTIFICATIONS);
        }
        return on;
    }
}
