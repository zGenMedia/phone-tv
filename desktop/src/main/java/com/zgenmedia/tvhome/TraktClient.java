package com.zgenmedia.tvhome;

import android.content.Context;

/** The computer app has no Trakt sign-in yet, so what is watched on it stays in Phone TV's own history. */
final class TraktClient {
    TraktClient(Context c, Prefs prefs) { }
    boolean signedIn() { return false; }
    boolean addToHistory(String id, boolean film, int season, int episode, long at) throws java.io.IOException, org.json.JSONException { return false; }
}
