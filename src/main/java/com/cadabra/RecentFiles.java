package com.cadabra;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;

/** Remembers the last few opened files using java.util.prefs. */
public class RecentFiles {

    private static final String KEY = "recentFiles";
    private static final int MAX = 10;

    private final Preferences prefs;

    public RecentFiles(Preferences prefs) {
        this.prefs = prefs;
    }

    public List<File> list() {
        List<File> files = new ArrayList<>();
        String raw = prefs.get(KEY, "");
        for (String line : raw.split("\n")) {
            if (!line.isBlank()) {
                files.add(new File(line));
            }
        }
        return files;
    }

    public void add(File file) {
        List<File> files = list();
        files.removeIf(f -> f.getAbsolutePath().equals(file.getAbsolutePath()));
        files.add(0, file.getAbsoluteFile());
        save(files.subList(0, Math.min(MAX, files.size())));
    }

    public void remove(File file) {
        List<File> files = list();
        files.removeIf(f -> f.getAbsolutePath().equals(file.getAbsolutePath()));
        save(files);
    }

    public void clear() {
        prefs.remove(KEY);
    }

    private void save(List<File> files) {
        StringBuilder sb = new StringBuilder();
        for (File f : files) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(f.getAbsolutePath());
        }
        prefs.put(KEY, sb.toString());
    }
}
