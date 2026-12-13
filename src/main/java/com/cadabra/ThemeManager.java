package com.cadabra;

import javafx.application.Platform;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.scene.control.Dialog;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.prefs.Preferences;

/**
 * Light / Dark / follow-the-system theme.
 * Dark mode is a set of Modena "looked-up colour" overrides put on the scene root,
 * so no extra CSS file is needed. In SYSTEM mode the OS setting is re-checked every few seconds.
 */
public final class ThemeManager {

    public enum Mode {SYSTEM, LIGHT, DARK}

    private static final String PREF_KEY = "themeMode";

    private static final String DARK_STYLE =
            "-fx-base: #3c3f41;"
                    + "-fx-background: #2f3133;"
                    + "-fx-control-inner-background: #2b2d2f;"
                    + "-fx-control-inner-background-alt: #303234;"
                    + "-fx-accent: #4a88c7;"
                    + "-fx-focus-color: #4a88c7;"
                    + "-fx-faint-focus-color: #4a88c722;";

    private final Preferences prefs;
    private final ReadOnlyBooleanWrapper dark = new ReadOnlyBooleanWrapper(false);
    private volatile Mode mode;
    private boolean systemDark;
    private ScheduledExecutorService watcher;

    public ThemeManager(Preferences prefs) {
        this.prefs = prefs;
        Mode saved;
        try {
            saved = Mode.valueOf(prefs.get(PREF_KEY, Mode.SYSTEM.name()));
        } catch (IllegalArgumentException e) {
            saved = Mode.SYSTEM;
        }
        this.mode = saved;
        this.systemDark = SystemTheme.isDark();
        recompute();
    }

    public ReadOnlyBooleanProperty darkProperty() {
        return dark.getReadOnlyProperty();
    }

    public boolean isDark() {
        return dark.get();
    }

    public Mode getMode() {
        return mode;
    }

    public void setMode(Mode newMode) {
        mode = newMode;
        prefs.put(PREF_KEY, newMode.name());
        if (newMode == Mode.SYSTEM) {
            systemDark = SystemTheme.isDark();
        }
        recompute();
    }

    /** Inline style for a scene root (empty string = default light look). */
    public String style() {
        return isDark() ? DARK_STYLE : "";
    }

    /** Dialogs live in their own scene, so they need the theme applied separately. */
    public void style(Dialog<?> dialog) {
        dialog.getDialogPane().setStyle(style());
    }

    /** Starts polling the OS theme so the app follows changes while running. */
    public void startWatching() {
        if (watcher != null) return;
        watcher = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "cadabra-theme");
            t.setDaemon(true);
            return t;
        });
        watcher.scheduleWithFixedDelay(() -> {
            if (mode != Mode.SYSTEM) return;
            boolean now = SystemTheme.isDark();
            Platform.runLater(() -> {
                if (now != systemDark) {
                    systemDark = now;
                    recompute();
                }
            });
        }, 5, 5, TimeUnit.SECONDS);
    }

    public void stop() {
        if (watcher != null) {
            watcher.shutdownNow();
            watcher = null;
        }
    }

    private void recompute() {
        dark.set(mode == Mode.DARK || (mode == Mode.SYSTEM && systemDark));
    }
}
