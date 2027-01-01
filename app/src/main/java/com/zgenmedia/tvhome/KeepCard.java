package com.zgenmedia.tvhome;

import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * "Add this to your history?" over a channel, once its programme has been on long enough.
 *
 * It takes OK, Left, Right and Back while it is up, and nothing else: Up and Down still change
 * the channel. Left alone it goes by itself, and that means no.
 */
final class KeepCard {
    private final android.app.Activity a;
    private final Ui ui;
    private final FrameLayout root;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private LinearLayout card;
    private TextView yes, ignore;
    private Runnable then;
    private boolean onYes;
    private int left;
    private final Runnable second = this::tick;

    KeepCard(android.app.Activity activity, Ui ui, FrameLayout root) { a = activity; this.ui = ui; this.root = root; }

    boolean showing() { return card != null; }

    void ask(String what, Runnable onKeep) {
        close();
        then = onKeep;
        left = LiveWatch.ASK_SECONDS;
        onYes = true;
        card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(14));
        android.graphics.drawable.GradientDrawable back = ui.round(0xF0161922, 16);
        back.setStroke(ui.dp(1), 0x33FFFFFF);
        card.setBackground(back);
        card.setClickable(true);
        TextView words = ui.label(a.getString(R.string.keep_question), 13, Ui.TEXT_DIM, null);
        card.addView(words);
        TextView name = ui.label(what, 16, Ui.TEXT, Ui.BOLD);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(0, ui.dp(2), 0, ui.dp(12));
        card.addView(name);
        LinearLayout line = new LinearLayout(a);
        yes = button(() -> answer(true));
        yes.setText(R.string.keep_add);
        ignore = button(() -> answer(false));
        line.addView(yes);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = ui.dp(10);
        line.addView(ignore, lp);
        card.addView(line);
        int wide = Math.min(ui.dp(360), root.getWidth() > 0 ? root.getWidth() - ui.dp(32) : ui.dp(320));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(wide, -2, Gravity.TOP | Gravity.END);
        clp.setMargins(ui.dp(16), ui.dp(48), ui.dp(24), 0);
        card.setElevation(ui.dp(12));
        root.addView(card, clp);
        Motion.slideIn(card);
        look();
        main.postDelayed(second, 1000);
    }

    private TextView button(Runnable press) {
        TextView b = ui.label("", 14, Ui.TEXT, Ui.BOLD);
        b.setPadding(ui.dp(18), ui.dp(9), ui.dp(18), ui.dp(9));
        b.setOnClickListener(v -> press.run());
        return b;
    }

    private void look() {
        if (card == null) return;
        ignore.setText(a.getString(R.string.keep_ignore, left));
        yes.setBackground(ui.round(onYes ? 0xFFFFFFFF : 0x33FFFFFF, 99));
        yes.setTextColor(onYes ? 0xFF111318 : Ui.TEXT);
        ignore.setBackground(ui.round(onYes ? 0x33FFFFFF : 0xFFFFFFFF, 99));
        ignore.setTextColor(onYes ? Ui.TEXT : 0xFF111318);
    }

    private void tick() {
        if (card == null) return;
        if (--left <= 0) { answer(false); return; }
        look();
        main.postDelayed(second, 1000);
    }

    private void answer(boolean keep) {
        Runnable act = then;
        close();
        if (keep && act != null) act.run();
    }

    /** The channel changed, or the player is going: no answer is no. */
    void close() {
        main.removeCallbacks(second);
        then = null;
        final View gone = card;
        if (gone != null) Motion.slideOut(gone, () -> root.removeView(gone));
        card = null;
    }

    /** @return true when the key was an answer */
    boolean onKey(int code) {
        if (card == null) return false;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT: onYes = true; look(); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: onYes = false; look(); return true;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER: answer(onYes); return true;
            case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE: answer(false); return true;
            default: return false;
        }
    }
}
