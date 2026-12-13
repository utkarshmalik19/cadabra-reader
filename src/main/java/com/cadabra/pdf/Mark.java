package com.cadabra.pdf;

import javafx.geometry.Rectangle2D;

import java.util.List;

/**
 * One user annotation: a highlight, an underline or a text note.
 * All coordinates are PDF points with the origin at the top-left of the page as displayed.
 * For TEXT marks, (x, y) is the baseline start of the first line.
 */
public record Mark(Type type, int pageIndex, List<Rectangle2D> rects,
                   String text, boolean bold, double fontSize, double x, double y) {

    public enum Type {HIGHLIGHT_YELLOW, HIGHLIGHT_GREEN, UNDERLINE, TEXT}

    public static Mark markup(Type type, int pageIndex, List<Rectangle2D> rects) {
        return new Mark(type, pageIndex, List.copyOf(rects), null, false, 0, 0, 0);
    }

    public static Mark text(int pageIndex, String text, boolean bold, double fontSize, double x, double baselineY) {
        return new Mark(Type.TEXT, pageIndex, List.of(), text, bold, fontSize, x, baselineY);
    }

    /** Approximate box of a TEXT mark, used for hit-testing. */
    public Rectangle2D bounds() {
        String[] lines = text.split("\n", -1);
        int longest = 0;
        for (String l : lines) longest = Math.max(longest, l.length());
        double width = Math.max(fontSize, longest * fontSize * (bold ? 0.6 : 0.55));
        double height = lines.length * fontSize * 1.2;
        return new Rectangle2D(x, y - fontSize * 0.9, width, height);
    }
}
