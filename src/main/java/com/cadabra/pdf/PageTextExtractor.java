package com.cadabra.pdf;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/** Extracts one page's text together with the position of each character. */
class PageTextExtractor extends PDFTextStripper {

    private final StringBuilder text = new StringBuilder();
    private float[] geom = new float[4 * 2048];
    private int count;

    private PageTextExtractor() throws IOException {
        super();
    }

    static PageText extract(PDDocument doc, int pageIndex) throws IOException {
        PageTextExtractor ex = new PageTextExtractor();
        ex.setStartPage(pageIndex + 1);
        ex.setEndPage(pageIndex + 1);
        ex.getText(doc); // output is discarded; we collect through the overrides below
        return new PageText(ex.text.toString(), Arrays.copyOf(ex.geom, ex.count * 4));
    }

    @Override
    protected void writeString(String string, List<TextPosition> positions) throws IOException {
        for (TextPosition tp : positions) {
            String u = tp.getUnicode();
            if (u == null || u.isEmpty()) continue;
            float h = tp.getHeightDir();
            float x = tp.getXDirAdj();
            float y = tp.getYDirAdj() - h; // YDirAdj is the baseline
            float w = tp.getWidthDirAdj();
            for (int k = 0; k < u.length(); k++) {
                add(u.charAt(k), x, y, w, h);
            }
        }
    }

    @Override
    protected void writeWordSeparator() throws IOException {
        add(' ', 0, 0, -1, 0);
    }

    @Override
    protected void writeLineSeparator() throws IOException {
        add('\n', 0, 0, -1, 0);
    }

    private void add(char c, float x, float y, float w, float h) {
        if ((count + 1) * 4 > geom.length) {
            geom = Arrays.copyOf(geom, geom.length * 2);
        }
        text.append(c);
        int o = count * 4;
        geom[o] = x;
        geom[o + 1] = y;
        geom[o + 2] = w;
        geom[o + 3] = h;
        count++;
    }
}
