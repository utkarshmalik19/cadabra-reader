package com.cadabra;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.ptr.IntByReference;
import javafx.stage.Stage;

import java.util.Locale;

/**
 * Makes the native Windows title bar dark or light to match the app theme.
 * JavaFX cannot style the OS title bar, so this asks Windows (DWM) directly through JNA.
 * It does nothing on macOS/Linux, where the title bar follows the OS appearance, and it never throws.
 */
public final class WindowTheme {

    private static final boolean IS_WINDOWS =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE = 20;     // Windows 10 20H1+ and Windows 11
    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE_OLD = 19; // early Windows 10 builds
    private static final int SWP_NOSIZE = 0x0001;
    private static final int SWP_NOMOVE = 0x0002;
    private static final int SWP_NOZORDER = 0x0004;
    private static final int SWP_NOACTIVATE = 0x0010;
    private static final int SWP_FRAMECHANGED = 0x0020;

    private static Stage cachedStage;
    private static WinDef.HWND cachedHandle;

    private WindowTheme() {
    }

    /** Call after stage.show(), and again whenever the theme changes. */
    public static void apply(Stage stage, boolean dark) {
        if (!IS_WINDOWS || stage == null || !stage.isShowing()) return;
        try {
            WinDef.HWND hwnd = findHandle(stage);
            if (hwnd == null) return;

            IntByReference value = new IntByReference(dark ? 1 : 0);
            int result = Dwm.INSTANCE.DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, value, 4);
            if (result != 0) {
                Dwm.INSTANCE.DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE_OLD, value, 4);
            }
            // make Windows repaint the frame right away
            User32.INSTANCE.SetWindowPos(hwnd, null, 0, 0, 0, 0,
                    SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED);
        } catch (RuntimeException | LinkageError ignored) {
            // unsupported Windows version or JNA problem: keep the normal title bar
        }
    }

    /** JavaFX does not expose the HWND, so find the window by briefly giving it a unique title. */
    private static WinDef.HWND findHandle(Stage stage) {
        if (cachedStage == stage && cachedHandle != null) {
            return cachedHandle;
        }
        String original = stage.getTitle();
        String unique = "cadabra-" + System.nanoTime();
        stage.setTitle(unique);
        WinDef.HWND hwnd = User32.INSTANCE.FindWindow(null, unique);
        stage.setTitle(original);
        if (hwnd != null) {
            cachedStage = stage;
            cachedHandle = hwnd;
        }
        return hwnd;
    }

    public interface Dwm extends Library {
        Dwm INSTANCE = Native.load("dwmapi", Dwm.class);

        int DwmSetWindowAttribute(WinDef.HWND hwnd, int attribute, IntByReference value, int size);
    }
}
