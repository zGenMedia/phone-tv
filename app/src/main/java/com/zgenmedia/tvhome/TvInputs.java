package com.zgenmedia.tvhome;

import android.content.Context;
import android.content.Intent;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import java.util.ArrayList;
import java.util.List;

/** The sockets on the back of a television: HDMI 1, HDMI 2, and whatever else it has. */
final class TvInputs {

    static final class Input {
        final String name;
        final Intent open;
        Input(String name, Intent open) { this.name = name; this.open = open; }
    }

    private TvInputs() {}

    /** Empty on phones, sticks and boxes: they have no sockets of their own to switch to. */
    static List<Input> on(Context c) {
        List<Input> out = new ArrayList<>();
        try {
            TvInputManager tv = (TvInputManager) c.getSystemService(Context.TV_INPUT_SERVICE);
            if (tv == null) return out;
            for (TvInputInfo info : tv.getTvInputList()) {
                if (!info.isPassthroughInput()) continue;
                CharSequence custom = info.loadCustomLabel(c), label = custom != null ? custom : info.loadLabel(c);
                out.add(new Input(label == null ? info.getId() : label.toString(),
                        new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(info.getId()))));
            }
        } catch (RuntimeException noTvService) {
            // No TV framework on this device.
        }
        return out;
    }
}
