package com.zgenmedia.tvhome;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Phone TV's own keyboard, for a TV whose keyboard doesn't come up when it is asked to. Letters,
 * numbers and what an address or a password needs, all reached with the remote.
 */
final class TvKeys {
    private static final String[] LETTERS = {"1234567890", "qwertyuiop", "asdfghjkl-", "zxcvbnm._@"},
            SIGNS = {"1234567890", "!#$%^&*()+", "=/\\|:;,?'\"", "[]{}<>~`-_"};

    private final HomeActivity a;
    private final EditText box;
    private final StringBuilder text;
    private final boolean secret;
    private Dialog window;
    private TextView shown;
    private LinearLayout keys;
    private boolean capitals, signs;

    private TvKeys(HomeActivity a, EditText box) {
        this.a = a;
        this.box = box;
        text = new StringBuilder(box.getText());
        int kind = box.getInputType() & (InputType.TYPE_MASK_CLASS | InputType.TYPE_MASK_VARIATION);
        secret = kind == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD) || kind == (InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
    }

    static Dialog open(HomeActivity a, EditText box) { return new TvKeys(a, box).show(); }

    private Dialog show() {
        Ui ui = a.ui;
        window = new Dialog(a, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(ui.round(Ui.PANEL, 18));
        panel.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(14));
        if (box.getHint() != null) panel.addView(ui.label(box.getHint().toString(), 13, Ui.MUTED, null));
        shown = ui.label("", 20, Ui.TEXT, Ui.MEDIUM);
        shown.setSingleLine(true);
        shown.setEllipsize(TextUtils.TruncateAt.START); // the end is what is being typed
        shown.setPadding(0, ui.dp(4), 0, ui.dp(10));
        panel.addView(shown);
        keys = new LinearLayout(a);
        keys.setOrientation(LinearLayout.VERTICAL);
        panel.addView(keys);
        Pad.answer(window, (d, code, e) -> typed(code, e));
        window.setContentView(panel, new ViewGroup.LayoutParams(Math.min(a.metrics().widthPixels - ui.dp(24), ui.dp(600)), -2));
        if (window.getWindow() != null) {
            window.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.getWindow().setGravity(Gravity.BOTTOM);
        }
        draw(null);
        window.show();
        return window;
    }

    /** A real keyboard, if one is plugged in, types here as well. */
    private boolean typed(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_DEL) { if (e.getAction() == KeyEvent.ACTION_DOWN) back(); return true; }
        int c = e.getUnicodeChar();
        if (c <= ' ' || code == KeyEvent.KEYCODE_ENTER) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN) add(String.valueOf((char) c));
        return true;
    }

    private void draw(String focus) {
        keys.removeAllViews();
        for (String row : signs ? SIGNS : LETTERS) {
            LinearLayout line = line();
            for (int i = 0; i < row.length(); i++) {
                final String k = capitals && !signs ? row.substring(i, i + 1).toUpperCase(java.util.Locale.ROOT) : row.substring(i, i + 1);
                line.addView(key(k, k, () -> add(k)), cell(1));
            }
        }
        LinearLayout last = line();
        last.addView(key("shift", a.getString(R.string.keys_shift), () -> { capitals = !capitals; signs = false; draw("shift"); }), cell(1.6f));
        last.addView(key("signs", signs ? "abc" : "#+=", () -> { signs = !signs; draw("signs"); }), cell(1.4f));
        boolean url = (box.getInputType() & InputType.TYPE_MASK_VARIATION) == InputType.TYPE_TEXT_VARIATION_URI;
        if (url) { last.addView(key("http", "http://", () -> add("http://")), cell(1.6f)); last.addView(key("com", ".com", () -> add(".com")), cell(1.3f)); }
        last.addView(key("space", a.getString(R.string.keys_space), () -> add(" ")), cell(url ? 1.4f : 3));
        last.addView(key("back", "⌫", this::back), cell(1.2f));
        TextView done = key("done", a.getString(R.string.keys_done), this::done);
        done.setTextColor(Ui.ON_ACCENT);
        done.setBackground(a.ui.ripple(a.ui.round(Ui.ACCENT, 9)));
        a.ui.focusRing(done, 9);
        last.addView(done, cell(1.6f));
        android.view.View at = keys.findViewWithTag("key:" + (focus == null ? "q" : focus));
        if (at != null) at.post(at::requestFocus);
        say();
    }

    private LinearLayout line() { LinearLayout l = new LinearLayout(a); l.setClipChildren(false); keys.addView(l); return l; }

    private LinearLayout.LayoutParams cell(float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, a.ui.dp(40), weight);
        lp.setMargins(a.ui.dp(3), a.ui.dp(3), a.ui.dp(3), a.ui.dp(3));
        return lp;
    }

    private TextView key(String name, String face, Runnable press) {
        TextView k = a.ui.label(face, 16, Ui.TEXT, Ui.MEDIUM);
        k.setGravity(Gravity.CENTER);
        k.setBackground(a.ui.ripple(a.ui.round(Ui.SURFACE, 9)));
        k.setFocusable(true);
        k.setClickable(true);
        a.ui.focusRing(k, 9);
        k.setTag("key:" + name);
        k.setOnClickListener(v -> press.run());
        return k;
    }

    private void add(String s) { text.append(s); say(); if (capitals && !signs) { capitals = false; draw(s.toLowerCase(java.util.Locale.ROOT)); } }

    private void back() { if (text.length() > 0) text.deleteCharAt(text.length() - 1); say(); }

    private void say() {
        StringBuilder s = new StringBuilder();
        // A password shows only its last letter, enough to see a slip.
        for (int i = 0; i < text.length(); i++) s.append(secret && i < text.length() - 1 ? '•' : text.charAt(i));
        shown.setText(s.append('▏'));
    }

    private void done() {
        box.setText(text);
        box.setSelection(box.getText().length());
        window.dismiss();
        if ((box.getImeOptions() & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_SEARCH) { box.onEditorAction(EditorInfo.IME_ACTION_SEARCH); return; }
        android.view.View next = box.focusSearch(android.view.View.FOCUS_DOWN);
        if (next != null) next.requestFocus();
    }
}
