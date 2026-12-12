package com.cadabra.ui;

import com.cadabra.pdf.PageText;
import com.cadabra.pdf.PdfModel;
import com.cadabra.pdf.SearchMatch;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyDoubleProperty;
import javafx.beans.property.ReadOnlyDoubleWrapper;
import javafx.beans.property.ReadOnlyIntegerProperty;
import javafx.beans.property.ReadOnlyIntegerWrapper;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.stage.Screen;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Continuous-scroll PDF viewer with text selection and search highlighting.
 * Every page gets a correctly sized placeholder; only pages near the viewport are actually rendered,
 * and pages far away release their image to keep memory low.
 */
public class PdfViewer extends ScrollPane {

    public static final double MIN_ZOOM = 0.25;
    public static final double MAX_ZOOM = 5.0;

    private static final double PAGE_GAP = 12;
    private static final double PADDING = 16;
    private static final double MAX_RENDER_PIXELS = 16_000_000; // cap per page bitmap
    private static final double INITIAL_FIT_MAX_ZOOM = 1.5;

    private static final Color HIGHLIGHT = Color.rgb(255, 235, 59, 0.45);
    private static final Color HIGHLIGHT_ACTIVE = Color.rgb(255, 140, 0, 0.55);
    private static final Color SELECTION = Color.rgb(0, 120, 215, 0.35);

    private final VBox pagesBox = new VBox(PAGE_GAP);
    private final List<PageView> pageViews = new ArrayList<>();

    private final ReadOnlyDoubleWrapper zoom = new ReadOnlyDoubleWrapper(1.0);
    private final ReadOnlyIntegerWrapper currentPage = new ReadOnlyIntegerWrapper(0);
    private final ReadOnlyIntegerWrapper pageCount = new ReadOnlyIntegerWrapper(0);

    private PdfModel model;
    private boolean updateQueued;
    private boolean fitPending;
    private PageView selectedPage;     // page that currently owns the text selection
    private SearchMatch activeMatch;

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
        viewportBoundsProperty().addListener((o, a, b) -> {
            applyPendingFit();
            scheduleUpdate();
        });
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
            pageViews.add(new PageView(i, model.getPageWidth(i), model.getPageHeight(i)));
        }
        pagesBox.getChildren().setAll(pageViews);
        pageCount.set(pageViews.size());
        currentPage.set(0);
        setVvalue(0);
        setHvalue(0);

        // The viewer may not be laid out yet (e.g. inside a background tab), so the first
        // fit-to-width happens as soon as the viewport has a real size.
        fitPending = true;
        Platform.runLater(() -> {
            applyPendingFit();
            scheduleUpdate();
        });
    }

    /** Frees pages and closes the underlying document. Safe to call more than once. */
    public void closeDocument() {
        for (PageView pv : pageViews) {
            pv.release();
        }
        pageViews.clear();
        pagesBox.getChildren().clear();
        selectedPage = null;
        activeMatch = null;
        fitPending = false;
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
        fitPending = false;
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
        fitWidth(MAX_ZOOM);
    }

    private void fitWidth(double maxZoom) {
        if (pageViews.isEmpty()) return;
        PageView pv = pageViews.get(Math.min(getCurrentPage(), pageViews.size() - 1));
        double available = getViewportBounds().getWidth() - 2 * PADDING - 20; // 20 = scrollbar slack
        if (available > 50) {
            setZoomLevel(Math.min(maxZoom, available / pv.pageWidth));
        }
    }

    private void applyPendingFit() {
        if (!fitPending || pageViews.isEmpty()) return;
        if (getViewportBounds().getWidth() < 100) return; // not laid out yet
        fitPending = false;
        fitWidth(INITIAL_FIT_MAX_ZOOM);
    }

    // ---------------------------------------------------------------- selection / copy

    /** Copies the selected text to the system clipboard. Returns false if nothing is selected. */
    public boolean copySelection() {
        if (selectedPage == null) return false;
        String s = selectedPage.getSelectedText();
        if (s.isEmpty()) return false;
        ClipboardContent content = new ClipboardContent();
        content.putString(s);
        Clipboard.getSystemClipboard().setContent(content);
        return true;
    }

    // ---------------------------------------------------------------- search highlights

    public void clearSearch() {
        activeMatch = null;
        for (PageView pv : pageViews) {
            pv.clearMatches();
        }
    }

    public void addSearchMatches(int pageIndex, List<SearchMatch> matches) {
        if (pageIndex >= 0 && pageIndex < pageViews.size()) {
            pageViews.get(pageIndex).addMatches(matches);
        }
    }

    /** Marks one match as the active (orange) one. Pass null to clear. */
    public void setActiveMatch(SearchMatch match) {
        if (activeMatch != null && activeMatch.pageIndex() < pageViews.size()) {
            pageViews.get(activeMatch.pageIndex()).setActive(null);
        }
        activeMatch = match;
        if (match != null && match.pageIndex() < pageViews.size()) {
            pageViews.get(match.pageIndex()).setActive(match);
        }
    }

    public void scrollToMatch(SearchMatch match) {
        if (match == null || match.pageIndex() >= pageViews.size() || match.rects().isEmpty()) return;
        PageView pv = pageViews.get(match.pageIndex());
        double y = pv.getLayoutY() + match.rects().get(0).getMinY() * zoom.get();
        double vh = getViewportBounds().getHeight();
        double range = pagesBox.getHeight() - vh;
        if (range <= 0) return;
        setVvalue(Math.max(0, Math.min(1, (y - vh / 3) / range)));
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
        private final Pane overlay = new Pane(); // search highlights + text selection
        private volatile int token;              // bumped to invalidate in-flight renders
        private double renderedScale = -1;
        private double pendingScale = -1;

        // search
        private final List<SearchMatch> matches = new ArrayList<>();
        private SearchMatch active;

        // text + selection
        private PageText pageText;
        private CompletableFuture<PageText> textFuture;
        private int selStart = -1, selEnd = -1, anchor = -1;
        private boolean pressing;
        private double pressX, pressY;

        PageView(int index, double pageWidth, double pageHeight) {
            this.index = index;
            this.pageWidth = pageWidth;
            this.pageHeight = pageHeight;

            Label placeholder = new Label(String.valueOf(index + 1));
            placeholder.setStyle("-fx-text-fill: #bbbbbb; -fx-font-size: 28px;");

            imageView.setPreserveRatio(false);
            imageView.setSmooth(true);
            overlay.setMouseTransparent(true);

            setStyle("-fx-background-color: white; "
                    + "-fx-effect: dropshadow(gaussian, rgba(0,0,0,0.45), 10, 0, 0, 2);");
            setCursor(Cursor.TEXT);
            getChildren().addAll(placeholder, imageView, overlay);
            applySize();
            installSelectionHandlers();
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
            refreshOverlay();
        }

        // ------------------------------------------------------------ rendering

        void ensureRendered() {
            double outputScale = Screen.getPrimary().getOutputScaleX();
            double wanted = zoom.get() * outputScale;
            double cap = Math.sqrt(MAX_RENDER_PIXELS / (pageWidth * pageHeight));
            double scale = Math.min(wanted, cap);

            if (Math.abs(renderedScale - scale) < 1e-3 || Math.abs(pendingScale - scale) < 1e-3) {
                return;
            }

            final PdfModel m = model;
            if (m == null) return;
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
            if (selStart < 0) { // keep the text only while something is selected
                pageText = null;
                textFuture = null;
            }
        }

        // ------------------------------------------------------------ search

        void addMatches(List<SearchMatch> list) {
            matches.addAll(list);
            refreshOverlay();
        }

        void clearMatches() {
            matches.clear();
            active = null;
            refreshOverlay();
        }

        void setActive(SearchMatch m) {
            active = m;
            refreshOverlay();
        }

        // ------------------------------------------------------------ selection

        private void installSelectionHandlers() {
            setOnMousePressed(e -> {
                if (e.getButton() != MouseButton.PRIMARY) return;
                PdfViewer.this.requestFocus();
                if (selectedPage != null && selectedPage != this) {
                    selectedPage.clearSelection();
                }
                selectedPage = this;
                clearSelection();
                pressing = true;
                pressX = e.getX() / zoom.get();
                pressY = e.getY() / zoom.get();
                loadText(() -> {
                    if (pressing && anchor < 0) {
                        anchor = pageText.indexAt(pressX, pressY);
                    }
                });
            });

            setOnMouseDragged(e -> {
                if (!pressing || pageText == null) return;
                double z = zoom.get();
                if (anchor < 0) anchor = pageText.indexAt(pressX, pressY);
                int idx = pageText.indexAt(e.getX() / z, e.getY() / z);
                if (anchor < 0 || idx < 0) return;
                selStart = Math.min(anchor, idx);
                selEnd = Math.max(anchor, idx);
                refreshOverlay();
            });

            setOnMouseReleased(e -> pressing = false);

            // double-click selects a word
            setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2 && pageText != null) {
                    double z = zoom.get();
                    int[] w = pageText.wordRange(pageText.indexAt(e.getX() / z, e.getY() / z));
                    if (w != null) {
                        selStart = w[0];
                        selEnd = w[1];
                        refreshOverlay();
                    }
                }
            });
        }

        private void loadText(Runnable after) {
            if (pageText != null) {
                after.run();
                return;
            }
            final PdfModel m = model;
            if (m == null) return;
            if (textFuture == null) {
                textFuture = m.getPageTextAsync(index);
            }
            textFuture.whenComplete((pt, err) -> Platform.runLater(() -> {
                if (pt != null) {
                    pageText = pt;
                    after.run();
                }
            }));
        }

        void clearSelection() {
            selStart = selEnd = anchor = -1;
            refreshOverlay();
        }

        String getSelectedText() {
            if (pageText == null || selStart < 0 || selEnd <= selStart) return "";
            return pageText.getText().substring(selStart, Math.min(selEnd, pageText.length()));
        }

        // ------------------------------------------------------------ overlay drawing

        private void refreshOverlay() {
            overlay.getChildren().clear();
            double z = zoom.get();
            for (SearchMatch m : matches) {
                Color c = (m == active) ? HIGHLIGHT_ACTIVE : HIGHLIGHT;
                for (Rectangle2D r : m.rects()) {
                    overlay.getChildren().add(box(r, z, c));
                }
            }
            if (pageText != null && selStart >= 0 && selEnd > selStart) {
                for (Rectangle2D r : pageText.rectsFor(selStart, selEnd)) {
                    overlay.getChildren().add(box(r, z, SELECTION));
                }
            }
        }

        private Rectangle box(Rectangle2D r, double z, Color color) {
            Rectangle rc = new Rectangle(r.getMinX() * z, r.getMinY() * z, r.getWidth() * z, r.getHeight() * z);
            rc.setFill(color);
            rc.setMouseTransparent(true);
            return rc;
        }
    }
}
