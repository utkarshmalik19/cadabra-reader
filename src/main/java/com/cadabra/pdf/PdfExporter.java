package com.cadabra.pdf;

import javafx.geometry.Rectangle2D;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationHighlight;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationUnderline;
import org.apache.pdfbox.util.Matrix;

import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * Writes user marks into a COPY of the PDF.
 * The source file is loaded again from disk (not the instance shown on screen), so the open document
 * is never modified and saving twice never applies a mark twice.
 * Highlights and underlines become real PDF annotations; text notes are drawn onto the page.
 */
public final class PdfExporter {

    private static final float[] YELLOW = {1f, 0.92f, 0f};
    private static final float[] GREEN = {0.35f, 0.9f, 0.35f};
    private static final float[] UNDERLINE = {0.8f, 0f, 0f};

    private PdfExporter() {
    }

    public static void save(File source, String password, List<Mark> marks, File target) throws IOException {
        try (PDDocument doc = (password == null) ? Loader.loadPDF(source) : Loader.loadPDF(source, password)) {
            for (Mark m : marks) {
                if (m.pageIndex() < 0 || m.pageIndex() >= doc.getNumberOfPages()) continue;
                PDPage page = doc.getPage(m.pageIndex());
                if (m.type() == Mark.Type.TEXT) {
                    stampText(doc, page, m);
                } else {
                    addMarkup(doc, page, m);
                }
            }
            doc.save(target);
        }
    }

    /** True if every character can be written with the built-in Helvetica fonts (Latin text only). */
    public static boolean canEncode(String text, boolean bold) {
        PDType1Font font = font(bold);
        for (String line : text.split("\n", -1)) {
            try {
                font.encode(line);
            } catch (IOException | IllegalArgumentException e) {
                return false;
            }
        }
        return true;
    }

    private static PDType1Font font(boolean bold) {
        return new PDType1Font(bold ? Standard14Fonts.FontName.HELVETICA_BOLD : Standard14Fonts.FontName.HELVETICA);
    }

    // ------------------------------------------------------------------ markup

    private static void addMarkup(PDDocument doc, PDPage page, Mark m) throws IOException {
        if (m.rects().isEmpty()) return;
        PageGeometry g = new PageGeometry(page);

        float[] quads = new float[m.rects().size() * 8];
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        int i = 0;
        for (Rectangle2D r : m.rects()) {
            // top-left, top-right, bottom-left, bottom-right (the order Acrobat uses)
            float[][] corners = {
                    g.toUser(r.getMinX(), r.getMinY()),
                    g.toUser(r.getMaxX(), r.getMinY()),
                    g.toUser(r.getMinX(), r.getMaxY()),
                    g.toUser(r.getMaxX(), r.getMaxY())
            };
            for (float[] c : corners) {
                quads[i++] = c[0];
                quads[i++] = c[1];
                minX = Math.min(minX, c[0]);
                maxX = Math.max(maxX, c[0]);
                minY = Math.min(minY, c[1]);
                maxY = Math.max(maxY, c[1]);
            }
        }

        float[] rgb = switch (m.type()) {
            case HIGHLIGHT_YELLOW -> YELLOW;
            case HIGHLIGHT_GREEN -> GREEN;
            default -> UNDERLINE;
        };

        PDAnnotationTextMarkup annotation = (m.type() == Mark.Type.UNDERLINE)
                ? new PDAnnotationUnderline()
                : new PDAnnotationHighlight();
        annotation.setRectangle(new PDRectangle(minX, minY, maxX - minX, maxY - minY));
        annotation.setQuadPoints(quads);
        annotation.setColor(new PDColor(rgb, PDDeviceRGB.INSTANCE));
        annotation.setPrinted(true);
        annotation.constructAppearances(doc);

        List<PDAnnotation> annotations = page.getAnnotations();
        annotations.add(annotation);
        page.setAnnotations(annotations);
    }

    // ------------------------------------------------------------------ text

    private static void stampText(PDDocument doc, PDPage page, Mark m) throws IOException {
        PageGeometry g = new PageGeometry(page);
        float[] p = g.toUser(m.x(), m.y());
        float size = (float) m.fontSize();

        try (PDPageContentStream cs = new PDPageContentStream(
                doc, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
            cs.beginText();
            cs.setFont(font(m.bold()), size);
            cs.setNonStrokingColor(0f, 0f, 0f);
            cs.setLeading(size * 1.2f);
            // rotate the text with the page so it reads upright on rotated pages
            cs.setTextMatrix(Matrix.getRotateInstance(Math.toRadians(g.rotation), p[0], p[1]));
            for (String line : m.text().split("\n", -1)) {
                cs.showText(line);
                cs.newLine();
            }
            cs.endText();
        }
    }

    // ------------------------------------------------------------------ geometry

    /** Converts display coordinates (top-left origin, rotation applied) to PDF user space. */
    private static final class PageGeometry {
        final float llx, lly, w, h;
        final int rotation;

        PageGeometry(PDPage page) {
            PDRectangle box = page.getCropBox();
            llx = box.getLowerLeftX();
            lly = box.getLowerLeftY();
            w = box.getWidth();
            h = box.getHeight();
            rotation = ((page.getRotation() % 360) + 360) % 360;
        }

        float[] toUser(double x, double y) {
            double u, v;
            switch (rotation) {
                case 90 -> {
                    u = y;
                    v = x;
                }
                case 180 -> {
                    u = w - x;
                    v = y;
                }
                case 270 -> {
                    u = w - y;
                    v = h - x;
                }
                default -> {
                    u = x;
                    v = h - y;
                }
            }
            return new float[]{(float) (llx + u), (float) (lly + v)};
        }
    }
}
