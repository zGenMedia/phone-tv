package com.zgenmedia.tvhome;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.view.KeyEvent;

/**
 * A game controller works exactly like a remote: A is OK and B is Back, everywhere.
 *
 * Android itself only treats the remote's centre key, Enter and Space as "press", so a
 * controller's A reached the app as a key nothing knew. Rather than teach every screen
 * about A, each window turns A into OK (and B into Back) the moment it arrives, and the
 * rest of the app only ever sees the remote's keys.
 */
final class Pad {
    private Pad() { }

    /** The same press as the remote key it stands for; any other key unchanged. */
    static KeyEvent asRemote(KeyEvent e) {
        int to;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_A: to = KeyEvent.KEYCODE_DPAD_CENTER; break;
            case KeyEvent.KEYCODE_BUTTON_B: to = KeyEvent.KEYCODE_BACK; break;
            default: return e;
        }
        return new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), to, e.getRepeatCount(),
                e.getMetaState(), e.getDeviceId(), e.getScanCode(), e.getFlags(), e.getSource());
    }

    /** Builds notices whose buttons answer a controller as they answer the remote. */
    static final class Builder extends AlertDialog.Builder {
        private DialogInterface.OnKeyListener theirs;

        Builder(Context c, int theme) { super(c, theme); }

        @Override
        public AlertDialog.Builder setOnKeyListener(DialogInterface.OnKeyListener l) {
            theirs = l;
            return this;
        }

        @Override
        public AlertDialog create() {
            AlertDialog d = super.create();
            answer(d, theirs);
            return d;
        }

    }

    /** Makes any notice or card answer a controller as it answers the remote. */
    static void answer(final android.app.Dialog d, final DialogInterface.OnKeyListener theirs) {
        fromTheRight(d);
        d.setOnKeyListener((dialog, code, e) -> {
            KeyEvent remote = asRemote(e);
            if (remote != e) {
                // Sent on as the remote's key, to the notice's own buttons (and its listener, if it has one).
                if (theirs != null && theirs.onKey(dialog, remote.getKeyCode(), remote)) return true;
                return d.getWindow() != null && (d.getWindow().superDispatchKeyEvent(remote) || backOut(d, remote));
            }
            return theirs != null && theirs.onKey(dialog, code, e);
        });
    }

    /** A box slides in from the right. Where there is room it stays on that side, so the page behind can still be seen. */
    private static void fromTheRight(android.app.Dialog d) {
        android.view.Window w = d.getWindow();
        if (w == null) return;
        w.setWindowAnimations(R.style.FromTheRight);
        android.util.DisplayMetrics m = d.getContext().getResources().getDisplayMetrics();
        if (m.widthPixels < 600 * m.density) return;
        w.setGravity(android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
        android.view.WindowManager.LayoutParams at = w.getAttributes();
        at.x = (int) (24 * m.density);
        w.setAttributes(at);
    }

    /** B on a notice closes it, as Back does (when the notice can be closed). */
    private static boolean backOut(android.app.Dialog d, KeyEvent remote) {
        if (remote.getKeyCode() != KeyEvent.KEYCODE_BACK) return false;
        if (remote.getAction() == KeyEvent.ACTION_UP && !remote.isCanceled()) d.onBackPressed();
        return true;
    }
}
