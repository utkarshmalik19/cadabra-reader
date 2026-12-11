package com.cadabra.ui;

import com.cadabra.pdf.PdfModel;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyDoubleProperty;
import javafx.beans.property.ReadOnlyDoubleWrapper;
import javafx.beans.property.ReadOnlyIntegerProperty;
import javafx.beans.property.ReadOnlyIntegerWrapper;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.ImageView;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Screen;

import java.util.ArrayList;
import java.util.List;

/**
 * Continuous-scroll PDF viewer.
 * Every page gets a correctly sized placeholder; only pages near the viewport are actually rendered,
 * and pages far away release their image to keep memory low.
 */
public class PdfViewer extends ScrollPane {

    public static final double MIN_ZOOM = 0.25;
    public static final double MAX_ZOOM = 5.0;

    private static final double PAGE_GAP = 12;
    private static final double PADDING = 16;
    private static final double MAX_RENDER_PIXELS = 16_000_000; // cap per page bitmap

    private final VBox pagesBox = new VBox(PAGE_GAP);
    private final List<PageView> pageViews = new ArrayList<>();

    private final ReadOnlyDoubleWrapper zoom = new ReadOnlyDoubleWrapper(1.0);
    private final ReadOnlyIntegerWrapper currentPage = new ReadOnlyIntegerWrapper(0);
    private final ReadOnlyIntegerWrapper pageCount = new ReadOnlyIntegerWrapper(0);

    private PdfModel model;
    private boolean updateQueued;

    public PdfViewer() {
        pagesBox.setAlignment(Pos.TOP_CENTER);
        pagesBox.setPadding(new Insets(PADDING));
        // keep pages centred when they are narrower than the window
        pagesBox.minWidthProperty().bind(viewportBoundsProperty().map(Bounds::getWidth));

        setContent(pagesBox);
        setPannable(false);
        setFitToWidth(false);
        setStyle("-fx-background: #525659; -fx-background-color: #525659;");

        vvalueProperty().addListener((o, a, b) -> scheduleUpdate());
        viewportBoundsProperty().addListener((o, a, b) -> scheduleUpdate());
        pagesBox.heightProperty().addListener((o, a, b) -> scheduleUpdate());

        // Ctrl/Cmd + mouse wheel = zoom
        addEventFilter(ScrollEvent.SCROLL, e -> {
            if (e.isShortcutDown() && model != null) {
                if (e.getDeltaY() > 0) zoomIn();
                else if (e.getDeltaY() < 0) zoomOut();
                e.consume();
            }
        });
    }

    // ---------------------------------------------------------------- properties

    public ReadOnlyDoubleProperty zoomProperty() {
        return zoom.getReadOnlyProperty();
    }

    public double getZoom() {
        return zoom.get();
    }

    /** Zero-based index of the page currently most visible. */
    public ReadOnlyIntegerProperty currentPageProperty() {
        return currentPage.getReadOnlyProperty();
    }

    public int getCurrentPage() {
        return currentPage.get();
    }

    public ReadOnlyIntegerProperty pageCountProperty() {
        return pageCount.getReadOnlyProperty();
    }

    public int getPageCount() {
        return pageCount.get();
    }

    // ---------------------------------------------------------------- document

    public void setDocument(PdfModel newModel) {
        closeDocument();
        model = newModel;

        for (int i = 0; i < model.getPageCount(); i++) {
            PageView pv = new PageView(i, model.getPageWidth(i), model.getPageHeight(i));
            pageViews.add(pv);
        }
        pagesBox.getChildren().setAll(pageViews);
        pageCount.set(pageViews.size());
        currentPage.set(0);
        setVvalue(0);
        setHvalue(0);

        // wait for the first layout pass so the viewport size is known
        Platform.runLater(() -> {
            fitWidth();
            scheduleUpdate();
        });
    }

    public void closeDocument() {
        for (PageView pv : pageViews) {
            pv.release();
        }
        pageViews.clear();
        pagesBox.getChildren().clear();
        if (model != null) {
            model.close();
            model = null;
        }
        pageCount.set(0);
        currentPage.set(0);
    }

    // ---------------------------------------------------------------- navigation

    public void goToPage(int index) {
        if (pageViews.isEmpty()) return;
        index = Math.max(0, Math.min(index, pageViews.size() - 1));
        double y = pageViews.get(index).getLayoutY() - PADDING / 2;
        double range = pagesBox.getHeight() - getViewportBounds().getHeight();
        setVvalue(range <= 0 ? 0 : Math.max(0, Math.min(1, y / range)));
        currentPage.set(index);
    }

    public void nextPage() {
        goToPage(getCurrentPage() + 1);
    }

    public void previousPage() {
        goToPage(getCurrentPage() - 1);
    }

    // ---------------------------------------------------------------- zoom

    public void setZoomLevel(double z) {
        z = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, z));
        if (Math.abs(z - zoom.get()) < 1e-4) return;
        zoom.set(z);
        for (PageView pv : pageViews) {
            pv.applySize();
            pv.invalidate(); // old bitmap stays (scaled) until the new one arrives
        }
        scheduleUpdate();
    }

    public void zoomIn() {
        setZoomLevel(zoom.get() * 1.2);
    }

    public void zoomOut() {
        setZoomLevel(zoom.get() / 1.2);
    }

    public void actualSize() {
        setZoomLevel(1.0);
    }

    public void fitWidth() {
        if (pageViews.isEmpty()) return;
        PageView pv = pageViews.get(Math.min(getCurrentPage(), pageViews.size() - 1));
        double available = getViewportBounds().getWidth() - 2 * PADDING - 20; // 20 = scrollbar slack
        if (available > 50) {
            setZoomLevel(available / pv.pageWidth);
        }
    }

    // ---------------------------------------------------------------- lazy rendering

    private void scheduleUpdate() {
        if (updateQueued) return;
        updateQueued = true;
        Platform.runLater(() -> {
            updateQueued = false;
            updateVisiblePages();
        });
    }

    private void updateVisiblePages() {
        if (model == null || pageViews.isEmpty()) return;

        double viewportHeight = getViewportBounds().getHeight();
        double contentHeight = pagesBox.getHeight();
        double top = Math.max(0, contentHeight - viewportHeight) * getVvalue();
        double bottom = top + viewportHeight;

        double renderMargin = viewportHeight;       // pre-render one screen above/below
        double keepMargin = viewportHeight * 3;     // free bitmaps further away than this

        int best = getCurrentPage();
        double bestOverlap = -1;

        for (PageView pv : pageViews) {
            double y = pv.getLayoutY();
            double h = pv.pageHeightPx();

            boolean near = y + h >= top - renderMargin && y <= bottom + renderMargin;
            boolean keep = y + h >= top - keepMargin && y <= bottom + keepMargin;
            if (near) {
                pv.ensureRendered();
            } else if (!keep) {
                pv.release();
            }

            double overlap = Math.min(y + h, bottom) - Math.max(y, top);
            if (overlap > bestOverlap) {
                bestOverlap = overlap;
                best = pv.index;
            }
        }
        if (best != currentPage.get()) {
            currentPage.set(best);
        }
    }

    // ---------------------------------------------------------------- one page

    private class PageView extends StackPane {
        final int index;
        final double pageWidth;   // PDF points
        final double pageHeight;

        private final ImageView imageView = new ImageView();
        private volatile int token;     // bumped to invalidate in-flight renders
        private double renderedScale = -1;
        private double pendingScale = -1;

        PageView(int index, double pageWidth, double pageHeight) {
            this.index = index;
            this.pageWidth = pageWidth;
            this.pageHeight = pageHeight;

            Label placeholder = new Label(String.valueOf(index + 1));
            placeholder.setStyle("-fx-text-fill: #bbbbbb; -fx-font-size: 28px;");

            imageView.setPreserveRatio(false);
            imageView.setSmooth(true);

            setStyle("-fx-background-color: white; "
                    + "-fx-effect: dropshadow(gaussian, rgba(0,0,0,0.45), 10, 0, 0, 2);");
            getChildren().addAll(placeholder, imageView);
            applySize();
        }

        double pageHeightPx() {
            return pageHeight * zoom.get();
        }

        void applySize() {
            double w = pageWidth * zoom.get();
            double h = pageHeight * zoom.get();
            setMinSize(w, h);
            setPrefSize(w, h);
            setMaxSize(w, h);
            imageView.setFitWidth(w);
            imageView.setFitHeight(h);
        }

        void ensureRendered() {
            double outputScale = Screen.getPrimary().getOutputScaleX();
            double wanted = zoom.get() * outputScale;
            double cap = Math.sqrt(MAX_RENDER_PIXELS / (pageWidth * pageHeight));
            double scale = Math.min(wanted, cap);

            if (Math.abs(renderedScale - scale) < 1e-3 || Math.abs(pendingScale - scale) < 1e-3) {
                return;
            }

            final PdfModel m = model;
            final int myToken = ++token;
            pendingScale = scale;

            m.renderAsync(index, (float) scale, () -> myToken != token)
                    .whenComplete((img, err) -> Platform.runLater(() -> {
                        if (myToken != token) return; // stale
                        pendingScale = -1;
                        renderedScale = scale;        // also set on error: avoids endless retries
                        if (err != null || img == null) {
                            imageView.setImage(null);
                            return;
                        }
                        imageView.setImage(img);
                    }));
        }

        /** Cancel pending work but keep the current bitmap (used when zooming). */
        void invalidate() {
            token++;
            pendingScale = -1;
        }

        /** Cancel pending work and free the bitmap. */
        void release() {
            token++;
            pendingScale = -1;
            renderedScale = -1;
            imageView.setImage(null);
        }
    }
}
