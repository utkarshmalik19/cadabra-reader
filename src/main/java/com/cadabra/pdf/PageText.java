package com.cadabra.pdf;

import javafx.geometry.Rectangle2D;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The text of one page plus the position of every character.
 * Geometry is stored in a float array (x, y, w, h per char; w &lt; 0 means "no glyph",
 * used for the spaces/newlines inserted between words and lines) to keep memory small.
 * Coordinates are PDF points, origin top-left of the (rotated) page.
 */
public class PageText {

    private final String text;
    private final String searchText; // same as text but line breaks are spaces
    private final float[] geom;

    public PageText(String text, float[] geom) {
        this.text = text;
        this.searchText = text.replace('\n', ' ');
        this.geom = geom;
    }

    public String getText() {
        return text;
    }

    public int length() {
        return text.length();
    }

    private Rectangle2D rect(int i) {
        float w = geom[4 * i + 2];
        if (w < 0) return null;
        return new Rectangle2D(geom[4 * i], geom[4 * i + 1], w, geom[4 * i + 3]);
    }

    // ------------------------------------------------------------------ search

    public List<SearchMatch> find(int pageIndex, String query, boolean caseSensitive) {
        List<SearchMatch> result = new ArrayList<>();
        if (query.isEmpty()) return result;

        String hay = caseSensitive ? searchText : searchText.toLowerCase(Locale.ROOT);
        String needle = caseSensitive ? query : query.toLowerCase(Locale.ROOT);
        if (hay.length() != searchText.length()) { // lower-casing changed the length: fall back
            hay = searchText;
            needle = query;
        }

        int from = 0;
        while ((from = hay.indexOf(needle, from)) >= 0) {
            int end = from + needle.length();
            result.add(new SearchMatch(pageIndex, from, end, rectsFor(from, end)));
            from = end;
        }
        return result;
    }

    // ------------------------------------------------------------------ geometry

    /** Highlight rectangles for the character range [start, end), merged per line. */
    public List<Rectangle2D> rectsFor(int start, int end) {
        List<Rectangle2D> out = new ArrayList<>();
        Rectangle2D cur = null;
        int stop = Math.min(end, text.length());
        for (int i = Math.max(0, start); i < stop; i++) {
            Rectangle2D r = rect(i);
            if (r == null) continue;
            if (cur != null && sameLine(cur, r)) {
                cur = union(cur, r);
            } else {
                if (cur != null) out.add(cur);
                cur = r;
            }
        }
        if (cur != null) out.add(cur);
        return out;
    }

    private static boolean sameLine(Rectangle2D a, Rectangle2D b) {
        double overlap = Math.min(a.getMaxY(), b.getMaxY()) - Math.max(a.getMinY(), b.getMinY());
        return overlap > 0.5 * Math.min(a.getHeight(), b.getHeight());
    }

    private static Rectangle2D union(Rectangle2D a, Rectangle2D b) {
        double minX = Math.min(a.getMinX(), b.getMinX());
        double minY = Math.min(a.getMinY(), b.getMinY());
        double maxX = Math.max(a.getMaxX(), b.getMaxX());
        double maxY = Math.max(a.getMaxY(), b.getMaxY());
        return new Rectangle2D(minX, minY, maxX - minX, maxY - minY);
    }

    // ------------------------------------------------------------------ hit testing

    /**
     * Caret position (0..length) nearest to a point given in PDF points, or -1 if the page has no text.
     */
    public int indexAt(double x, double y) {
        int best = -1;
        double bestDist = Double.MAX_VALUE;
        for (int i = 0; i < text.length(); i++) {
            float w = geom[4 * i + 2];
            if (w < 0) continue;
            double minX = geom[4 * i], minY = geom[4 * i + 1];
            double maxX = minX + w, maxY = minY + geom[4 * i + 3];
            double dx = x < minX ? minX - x : (x > maxX ? x - maxX : 0);
            double dy = y < minY ? minY - y : (y > maxY ? y - maxY : 0);
            double d = dx * dx + 4 * dy * dy; // prefer staying on the same line
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        if (best < 0) return -1;
        double centerX = geom[4 * best] + geom[4 * best + 2] / 2.0;
        return x > centerX ? best + 1 : best;
    }

    /** Start/end of the word around a caret position, or null if there is none. */
    public int[] wordRange(int caret) {
        if (caret < 0) return null;
        int c = caret;
        if (c >= text.length() || Character.isWhitespace(text.charAt(c))) c = caret - 1;
        if (c < 0 || Character.isWhitespace(text.charAt(c))) return null;
        int s = c, e = c + 1;
        while (s > 0 && !Character.isWhitespace(text.charAt(s - 1))) s--;
        while (e < text.length() && !Character.isWhitespace(text.charAt(e))) e++;
        return new int[]{s, e};
    }
}
