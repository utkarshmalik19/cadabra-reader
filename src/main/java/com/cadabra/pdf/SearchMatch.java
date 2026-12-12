package com.cadabra.pdf;

import javafx.geometry.Rectangle2D;

import java.util.List;

/**
 * One search hit. Rectangles are in PDF points, origin top-left of the page,
 * one rectangle per line the match spans.
 */
public record SearchMatch(int pageIndex, int start, int end, List<Rectangle2D> rects) {
}
