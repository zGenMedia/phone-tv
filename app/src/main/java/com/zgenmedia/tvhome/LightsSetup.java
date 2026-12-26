package com.zgenmedia.tvhome;

import android.app.AlertDialog;
import android.widget.EditText;
import android.widget.TextView;
import java.io.IOException;
import java.util.List;

/**
 * Connecting the lights, in as few steps as there can be: Phone TV finds the bridge, the
 * viewer presses its button, then picks the room the TV is in. Where the bridge can't be found
 * by itself, its address can be typed in (the Hue app shows it under Settings › Bridges).
 */
final class LightsSetup {

    /** How long the bridge's button is waited for, and how often it is asked. */
    static final long WAIT_MS = 120_000, ASK_EVERY_MS = 2_000;

    private LightsSetup() {}

    static void start(final HomeActivity a, final Runnable done) {
        final AlertDialog looking = new Pad.Builder(a, R.style.PhoneTvDialog)
                .setTitle(R.string.lights_setup_title)
                .setMessage(R.string.lights_looking)
                .setNegativeButton(R.string.cancel, null)
                .show();
        later(() -> {
            final List<Lights.Bridge> bridges = Lights.findAll(SetupTransfer.localAddress());
            a.main.post(() -> {
                if (!looking.isShowing()) return; // cancelled
                looking.dismiss();
                if (bridges.isEmpty()) typeAddress(a, done);
                else if (bridges.size() == 1) pair(a, bridges.get(0).address, done);
                else {
                    String[] names = new String[bridges.size()];
                    for (int i = 0; i < names.length; i++) names[i] = a.getString(R.string.lights_bridge_at, bridges.get(i).address);
                    new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.lights_which_bridge)
                            .setItems(names, (d, which) -> pair(a, bridges.get(which).address, done))
                            .setNegativeButton(R.string.cancel, null).show();
                }
            });
        });
    }

    /** No bridge found by itself: its address, typed in. */
    private static void typeAddress(final HomeActivity a, final Runnable done) {
        final EditText box = new EditText(a);
        box.setSingleLine(true);
        box.setHint("192.168.1.20");
        box.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        a.keyboardOnSelect(box);
        new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.lights_not_found)
                .setView(a.dialogForm(a.dialogText(a.getString(R.string.lights_not_found_body)), box))
                .setPositiveButton(R.string.lights_connect, (d, w) -> {
                    String typed = box.getText().toString().trim();
                    if (Lights.looksLocal(typed)) pair(a, typed, done); else a.toast(a.getString(R.string.lights_bad_address));
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** "Press the button on the bridge": asked every couple of seconds until it is, or the time runs out. */
    static void pair(final HomeActivity a, final String address, final Runnable done) {
        final TextView left = a.dialogText(a.getString(R.string.lights_press_left, (int) (WAIT_MS / 1000)));
        final AlertDialog waiting = new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.lights_press)
                .setView(a.dialogForm(a.dialogText(a.getString(R.string.lights_press_body)), left))
                .setNegativeButton(R.string.cancel, null)
                .show();
        final long until = android.os.SystemClock.uptimeMillis() + WAIT_MS;
        final String device = android.os.Build.MODEL == null ? "tv" : android.os.Build.MODEL;
        later(() -> {
            boolean paired = false, reached = false;
            while (!paired && waiting.isShowing() && android.os.SystemClock.uptimeMillis() < until) {
                try {
                    paired = Lights.of(a).pair(address, device);
                    reached = true;
                } catch (IOException notThere) {
                    // asked again in a moment
                }
                if (paired) break;
                final int seconds = (int) Math.max(0, (until - android.os.SystemClock.uptimeMillis()) / 1000);
                a.main.post(() -> left.setText(a.getString(R.string.lights_press_left, seconds)));
                try { Thread.sleep(ASK_EVERY_MS); } catch (InterruptedException e) { return; }
            }
            final boolean ok = paired, answered = reached;
            a.main.post(() -> {
                if (!waiting.isShowing()) return; // cancelled
                waiting.dismiss();
                if (ok) { Chime.ring(); chooseRoom(a, done); } // whoever pressed the button may still be beside the bridge
                else a.showNotice(a.getString(R.string.lights_setup_title),
                        a.getString(answered ? R.string.lights_no_press : R.string.lights_no_answer, address),
                        new String[]{a.getString(R.string.retry), a.getString(R.string.cancel)},
                        new Runnable[]{() -> pair(a, address, done), null});
            });
        });
    }

    /** Which room the TV is in: those lights are the ones that follow what plays. */
    static void chooseRoom(final HomeActivity a, final Runnable done) {
        later(() -> {
            List<Lights.Room> rooms;
            try { rooms = Lights.of(a).rooms(); } catch (IOException e) { rooms = null; }
            final List<Lights.Room> found = rooms;
            a.main.post(() -> {
                if (a.isFinishing()) return;
                if (found == null) { a.toast(a.getString(R.string.lights_no_answer, Lights.of(a).bridgeAddress())); return; }
                // Last, every light the bridge has: a home may never have put its lights in rooms.
                Lights.Room every = new Lights.Room();
                every.id = "0";
                every.name = a.getString(R.string.lights_every);
                found.add(every);
                String[] names = new String[found.size()];
                for (int i = 0; i < names.length; i++) names[i] = found.get(i).name;
                new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.lights_which_room)
                        .setItems(names, (d, which) -> {
                            Lights.of(a).setRoom(found.get(which));
                            a.toast(a.getString(R.string.lights_ready, found.get(which).name));
                            if (done != null) done.run();
                        })
                        .setNegativeButton(R.string.cancel, null).show();
            });
        });
    }

    private static void later(Runnable work) {
        Thread t = new Thread(work, "phonetv-lights-setup");
        t.setDaemon(true);
        t.start();
    }
}
