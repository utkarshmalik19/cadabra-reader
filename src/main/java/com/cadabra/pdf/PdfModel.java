package com.cadabra.pdf;

import javafx.embed.swing.SwingFXUtils;
import javafx.scene.image.Image;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Thin wrapper around a PDFBox document.
 * PDFBox is not thread-safe, so EVERY operation on the document (rendering, text extraction,
 * outline reading) runs on one dedicated thread.
 */
public class PdfModel implements AutoCloseable {

    private static final int TEXT_CACHE_PAGES = 40;

    private final File file;
    private final PDDocument document;
    private final PDFRenderer renderer;
    private final AnnotationStore annotations = new AnnotationStore();
    private String password;
    private final double[] widths;   // in PDF points (1/72 inch), rotation applied
    private final double[] heights;

    private final Map<Integer, PageText> textCache = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, PageText> eldest) {
                    return size() > TEXT_CACHE_PAGES;
                }
            });

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cadabra-pdf");
        t.setDaemon(true);
        return t;
    });

    private PdfModel(File file, PDDocument document) {
        this.file = file;
        this.document = document;
        this.renderer = new PDFRenderer(document);

        int n = document.getNumberOfPages();
        widths = new double[n];
        heights = new double[n];
        for (int i = 0; i < n; i++) {
            PDPage page = document.getPage(i);
            PDRectangle box = page.getCropBox();
            int rotation = ((page.getRotation() % 360) + 360) % 360;
            boolean swap = rotation == 90 || rotation == 270;
            widths[i] = swap ? box.getHeight() : box.getWidth();
            heights[i] = swap ? box.getWidth() : box.getHeight();
        }
    }

    /**
     * Opens a PDF. Pass null as password if none is known.
     * Throws org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException when a password is needed.
     */
    public static PdfModel open(File file, String password) throws IOException {
        PDDocument doc = (password == null) ? Loader.loadPDF(file) : Loader.loadPDF(file, password);
        PdfModel model = new PdfModel(file, doc);
        model.password = password;
        return model;
    }

    public File getFile() {
        return file;
    }
    public AnnotationStore getAnnotations() { return annotations; }
    public String getPassword() { return password; }

    public int getPageCount() {
        return widths.length;
    }

    public double getPageWidth(int index) {
        return widths[index];
    }

    public double getPageHeight(int index) {
        return heights[index];
    }

    // ------------------------------------------------------------------ rendering

    /**
     * Renders a page in the background. scale 1.0 = 72 DPI.
     * The future completes with null if {@code cancelled} returned true before rendering started.
     */
    public CompletableFuture<Image> renderAsync(int pageIndex, float scale, BooleanSupplier cancelled) {
        return CompletableFuture.supplyAsync(() -> {
            if (cancelled.getAsBoolean()) {
                return null;
            }
            try {
                BufferedImage bi = renderer.renderImage(pageIndex, scale, ImageType.RGB);
                return SwingFXUtils.toFXImage(bi, null);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, executor);
    }

    // ------------------------------------------------------------------ text

    /** Text + glyph positions of one page (cached for the most recently used pages). */
    public CompletableFuture<PageText> getPageTextAsync(int pageIndex) {
        PageText cached = textCache.get(pageIndex);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                PageText pt = PageTextExtractor.extract(document, pageIndex);
                textCache.put(pageIndex, pt);
                return pt;
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, executor);
    }

    // ------------------------------------------------------------------ outline / bookmarks

    public CompletableFuture<List<OutlineEntry>> getOutlineAsync() {
        return CompletableFuture.supplyAsync(() -> {
            PDDocumentOutline outline = document.getDocumentCatalog().getDocumentOutline();
            if (outline == null) {
                return List.<OutlineEntry>of();
            }
            return readOutline(outline, 0);
        }, executor);
    }

    private List<OutlineEntry> readOutline(PDOutlineNode node, int depth) {
        List<OutlineEntry> list = new ArrayList<>();
        for (PDOutlineItem item : node.children()) {
            int page = -1;
            try {
                PDPage p = item.findDestinationPage(document);
                if (p != null) {
                    page = document.getPages().indexOf(p);
                }
            } catch (IOException | RuntimeException ignored) {
                // unresolvable destination: show the bookmark but make it inert
            }
            String title = item.getTitle() == null ? "(untitled)" : item.getTitle();
            List<OutlineEntry> children = depth < 12 ? readOutline(item, depth + 1) : List.of();
            list.add(new OutlineEntry(title, page, children));
        }
        return list;
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void close() {
        executor.shutdownNow(); // drop queued work
        // close the document only once the in-flight task (if any) has finished
        Thread closer = new Thread(() -> {
            try {
                executor.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            try {
                document.close();
            } catch (IOException ignored) {
                // nothing useful to do on close
            }
        }, "cadabra-close");
        closer.setDaemon(true);
        closer.start();
    }
}
