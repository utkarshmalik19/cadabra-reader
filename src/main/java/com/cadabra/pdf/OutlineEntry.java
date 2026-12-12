package com.cadabra.pdf;

import java.util.List;

/** A bookmark. pageIndex is zero-based, or -1 if the bookmark has no resolvable page. */
public record OutlineEntry(String title, int pageIndex, List<OutlineEntry> children) {
}
