package com.zgenmedia.tvhome;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.util.HashSet;
import java.util.Set;

/** The few things asked of Windows itself: wich windows are open, a key that works from anywhere, and coming to the front. */
final class PcWindows {
    interface Dwm extends StdCallLibrary { int DwmGetWindowAttribute(WinDef.HWND w, int what, IntByReference out, int size); }
    interface Keys extends StdCallLibrary { void keybd_event(byte key, byte scan, int flags, Pointer extra); }
    interface XInput extends StdCallLibrary { int XInputGetState(int pad, Pad state); }

    @Structure.FieldOrder({"packet", "buttons", "left", "right", "lx", "ly", "rx", "ry"})
    public static class Pad extends Structure { public int packet; public short buttons; public byte left, right; public short lx, ly, rx, ry; }

    private static Dwm dwm;

    private PcWindows() { }

    /** The windows a person would see on the taskbar, leaving out Phone TV's own. */
    static Set<Long> open() {
        final Set<Long> out = new HashSet<>();
        try {
            if (dwm == null) dwm = Native.load("dwmapi", Dwm.class);
            final int mine = (int) ProcessHandle.current().pid();
            User32.INSTANCE.EnumWindows((w, data) -> {
                if (!User32.INSTANCE.IsWindowVisible(w) || User32.INSTANCE.GetWindowTextLength(w) == 0) return true;
                if ((User32.INSTANCE.GetWindowLong(w, WinUser.GWL_EXSTYLE) & 0x80) != 0) return true; // a tool window
                IntByReference pid = new IntByReference(), hidden = new IntByReference();
                User32.INSTANCE.GetWindowThreadProcessId(w, pid);
                if (pid.getValue() == mine) return true;
                // Store apps keep a window that Windows itself has put away.
                if (dwm.DwmGetWindowAttribute(w, 14, hidden, 4) == 0 && hidden.getValue() != 0) return true;
                out.add(Pointer.nativeValue(w.getPointer()));
                return true;
            }, null);
        } catch (Throwable t) { /* then only the program itself is watched */ }
        return out;
    }

    /** Brings the window with this title to the front, over whatever has it now. */
    static void toFront(String title) {
        try {
            WinDef.HWND w = User32.INSTANCE.FindWindow(null, title);
            if (w == null) return;
            // Windows only lets the program in front hand the place over, unless a key is being pressed.
            Keys k = Native.load("user32", Keys.class);
            k.keybd_event((byte) 0x12, (byte) 0, 0, null);
            User32.INSTANCE.SetForegroundWindow(w);
            k.keybd_event((byte) 0x12, (byte) 0, 2, null);
        } catch (Throwable t) { /* it is still open behind */ }
    }

    /** Ctrl+Alt+Home on the keyboard, or both small middle buttons on a controller, from inside any program. */
    static void homeKey(Runnable pressed) {
        Thread keys = new Thread(() -> {
            try {
                if (!User32.INSTANCE.RegisterHotKey(null, 1, WinUser.MOD_CONTROL | WinUser.MOD_ALT, 0x24)) return;
                WinUser.MSG m = new WinUser.MSG();
                while (User32.INSTANCE.GetMessage(m, null, 0, 0) > 0) if (m.message == WinUser.WM_HOTKEY) pressed.run();
            } catch (Throwable t) { /* no such key then */ }
        }, "phonetv-homekey");
        keys.setDaemon(true);
        keys.start();
        Thread pads = new Thread(() -> {
            try {
                XInput x = Native.load("xinput1_4", XInput.class);
                Pad p = new Pad();
                int held = 0;
                while (true) {
                    Thread.sleep(200);
                    boolean both = false, any = false;
                    for (int i = 0; i < 4; i++) if (x.XInputGetState(i, p) == 0) { any = true; both |= (p.buttons & 0x30) == 0x30; }
                    held = both ? held + 1 : 0;
                    if (held == 3) pressed.run();
                    if (!any) Thread.sleep(3_000);
                }
            } catch (Throwable t) { /* no controllers */ }
        }, "phonetv-homepad");
        pads.setDaemon(true);
        pads.start();
    }
}
