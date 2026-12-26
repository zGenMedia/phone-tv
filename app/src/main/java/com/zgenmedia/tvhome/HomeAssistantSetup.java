package com.zgenmedia.tvhome;

import android.app.AlertDialog;
import android.widget.EditText;
import java.io.IOException;
import java.util.List;

/**
 * Connecting Home Assistant. Home Assistant lets an app in with a long-lived access token,
 * which is long, so it is pasted from a phone through Phone TV's setup page rather than
 * typed with a remote. Its address is found by itself on most home networks. Then one
 * question: which room's lights follow what plays.
 */
final class HomeAssistantSetup {

    private HomeAssistantSetup() {}

    /** The three steps, and the two ways to hand over the token. */
    static void start(final HomeActivity a) {
        // On a TV the picture comes straight up; the steps are on the phone's page, where they are followed.
        if (a.tvDevice && a.phoneCanReach()) {
            List<BrowserSetup.Ask> asks = java.util.Arrays.asList(
                    new BrowserSetup.Ask(a.getString(R.string.ha_token_hint), a.getString(R.string.ha_token_steps), "", false),
                    new BrowserSetup.Ask(a.getString(R.string.ha_address_label), a.getString(R.string.ha_address_help), HomeAssistant.of(a).url(), false));
            a.askPhone(a.getString(R.string.ha_setup_title), a.getString(R.string.ha_phone_body), asks,
                    got -> connect(a, got.get(1), got.get(0)), a.getString(R.string.ha_setup_type), () -> type(a));
            return;
        }
        new Pad.Builder(a, R.style.PhoneTvDialog)
                .setTitle(R.string.ha_setup_title)
                .setView(a.dialogForm(a.dialogText(a.getString(R.string.ha_setup_steps))))
                .setPositiveButton(R.string.ha_setup_phone, (d, w) -> a.setupFromBrowser())
                .setNeutralButton(R.string.ha_setup_type, (d, w) -> type(a))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** Typed or pasted here instead (a keyboard, or a phone used as the remote's keyboard). */
    private static void type(final HomeActivity a) {
        final EditText where = new EditText(a), token = new EditText(a);
        where.setSingleLine(true);
        where.setHint(R.string.ha_address_hint);
        where.setText(HomeAssistant.of(a).url());
        token.setSingleLine(true);
        token.setHint(R.string.ha_token_hint);
        a.keyboardOnSelect(where);
        a.keyboardOnSelect(token);
        new Pad.Builder(a, R.style.PhoneTvDialog)
                .setTitle(R.string.ha_setup_title)
                .setView(a.dialogForm(a.dialogText(a.getString(R.string.ha_type_help)), where, token))
                .setPositiveButton(R.string.lights_connect, (d, w) -> connect(a, where.getText().toString(), token.getText().toString()))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /**
     * Checks the token against Home Assistant (found by itself when no address was given) and,
     * once it is accepted, asks for the room. Says plainly what went wrong when it isn't.
     */
    static void connect(final HomeActivity a, final String address, final String token) {
        a.toast(a.getString(R.string.ha_connecting));
        later(() -> {
            String where = address == null || address.trim().isEmpty() ? HomeAssistant.find() : address;
            final String problem = where.isEmpty() ? a.getString(R.string.ha_not_found) : HomeAssistant.of(a).connect(where, token, a);
            a.main.post(() -> {
                if (a.isFinishing()) return;
                if (problem != null) {
                    a.showNotice(a.getString(R.string.ha_setup_title), problem,
                            new String[]{a.getString(R.string.ha_setup_type), a.getString(R.string.close)},
                            new Runnable[]{() -> type(a), null});
                    return;
                }
                Chime.ring();
                a.toast(a.getString(R.string.ha_connected));
                chooseRoom(a);
            });
        });
    }

    /** Which room's lights dim while something plays. "None" keeps Home Assistant for scenes and automations only. */
    static void chooseRoom(final HomeActivity a) {
        later(() -> {
            List<HomeAssistant.Choice> areas;
            try { areas = HomeAssistant.of(a).areas(); } catch (IOException e) { areas = null; }
            final List<HomeAssistant.Choice> found = areas;
            a.main.post(() -> {
                if (a.isFinishing()) return;
                if (found == null) { a.toast(a.getString(R.string.ha_no_answer, HomeAssistant.of(a).url())); return; }
                String[] names = new String[found.size() + 1];
                for (int i = 0; i < found.size(); i++) names[i] = found.get(i).name;
                names[found.size()] = a.getString(R.string.ha_no_room);
                new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.lights_which_room)
                        .setItems(names, (d, which) -> {
                            if (which < found.size()) {
                                HomeAssistant.of(a).setArea(found.get(which));
                                a.toast(a.getString(R.string.lights_ready, found.get(which).name));
                            } else {
                                HomeAssistant.of(a).setDims(false);
                            }
                            a.settingsChanged();
                        })
                        .show();
            });
        });
    }

    /** A scene or script for one moment ("playing", "paused" or "ended"), or none. */
    static void chooseScene(final HomeActivity a, final String when) {
        later(() -> {
            List<HomeAssistant.Choice> scenes;
            try { scenes = HomeAssistant.of(a).scenes(); } catch (IOException e) { scenes = null; }
            final List<HomeAssistant.Choice> found = scenes;
            a.main.post(() -> {
                if (a.isFinishing()) return;
                if (found == null) { a.toast(a.getString(R.string.ha_no_answer, HomeAssistant.of(a).url())); return; }
                String[] names = new String[found.size() + 1];
                names[0] = a.getString(R.string.ha_scene_none);
                for (int i = 0; i < found.size(); i++) names[i + 1] = found.get(i).name;
                new Pad.Builder(a, R.style.PhoneTvDialog).setTitle(R.string.ha_scene_pick)
                        .setItems(names, (d, which) -> {
                            HomeAssistant.of(a).setRuns(when, which == 0 ? null : found.get(which - 1));
                            a.settingsChanged();
                        })
                        .show();
            });
        });
    }

    private static void later(Runnable work) {
        Thread t = new Thread(work, "phonetv-home-setup");
        t.setDaemon(true);
        t.start();
    }
}
