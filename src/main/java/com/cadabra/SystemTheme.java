package com.cadabra;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Detects whether the operating system is currently using a dark theme.
 * Works on JavaFX 21 without any extra API by asking the OS directly.
 * Returns false (light) whenever detection fails.
 */
final class SystemTheme {

    private SystemTheme() {
    }

    static boolean isDark() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.contains("win")) {
                String out = run("reg", "query",
                        "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                        "/v", "AppsUseLightTheme");
                return out.contains("0x0"); // 0x0 = dark, 0x1 = light
            }
            if (os.contains("mac")) {
                return run("defaults", "read", "-g", "AppleInterfaceStyle")
                        .toLowerCase(Locale.ROOT).contains("dark");
            }
            // Linux (GNOME and most GTK-based desktops)
            String scheme = run("gsettings", "get", "org.gnome.desktop.interface", "color-scheme");
            if (scheme.toLowerCase(Locale.ROOT).contains("dark")) return true;
            String gtk = run("gsettings", "get", "org.gnome.desktop.interface", "gtk-theme");
            return gtk.toLowerCase(Locale.ROOT).contains("dark");
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String run(String... command) {
        try {
            Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(2, TimeUnit.SECONDS)) {
                p.destroyForcibly();
            }
            return out;
        } catch (Exception e) {
            return "";
        }
    }
}
