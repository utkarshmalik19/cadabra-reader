package com.cadabra.pdf;

import javafx.embed.swing.SwingFXUtils;
import javafx.scene.image.Image;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/**
 * Thin wrapper around a PDFBox document.
 * PDFBox's renderer is not thread-safe, so every render runs on one dedicated thread.
 */
public class PdfModel implements AutoCloseable {

    private final File file;
    private final PDDocument document;
    private final PDFRenderer renderer;
    private final double[] widths;   // in PDF points (1/72 inch), rotation applied
    private final double[] heights;

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cadabra-render");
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
        return new PdfModel(file, doc);
    }

    public File getFile() {
        return file;
    }

    public int getPageCount() {
        return widths.length;
    }

    public double getPageWidth(int index) {
        return widths[index];
    }

    public double getPageHeight(int index) {
        return heights[index];
    }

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

    @Override
    public void close() {
        executor.shutdownNow();
        try {
            document.close();
        } catch (IOException ignored) {
            // nothing useful to do on close
        }
    }
}
