package com.zgenmedia.tvhome;

import android.content.Context;

/** A short word on screen that goes by itself. On a computer DesktopApp draws it. */
final class Said {
    private Said() { }
    static void say(Context c, String words) { android.widget.Toast.makeText(c, words, android.widget.Toast.LENGTH_LONG).show(); }
}
