package com.zgenmedia.tvhome;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * The icon in a TV's apps row.
 *
 * Phone TV can be a device's Home app, and Fire TV won't start a Home app from its own
 * apps row: pressing the icon does nothing. So the TV icon belongs to this instead, an
 * ordinary activity with no window that opens the home screen and steps aside.
 */
public class OpenActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        startActivity(new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }
}
