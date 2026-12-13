package com.cadabra.ui;

import com.cadabra.pdf.Mark;
import com.cadabra.pdf.PageText;
import com.cadabra.pdf.PdfModel;
import com.cadabra.pdf.SearchMatch;
import javafx.application.Platform;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyDoubleProperty;
import javafx.beans.property.ReadOnlyDoubleWrapper;
import javafx.beans.property.ReadOnlyIntegerProperty;
import javafx.beans.property.ReadOnlyIntegerWrapper;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.ListChangeListener;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Orientation;
import javafx.geometry.Point2D;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Cursor;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.stage.Screen;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Continuous-scroll PDF viewer with text selection, search highlighting and annotation tools.
 * Every page gets a correctly sized placeholder; only pages near the viewport are actually rendered,
 * and pages far away release their image to keep memory low.
 */
public class PdfViewer extends ScrollPane {

    /** What a mouse drag/click on a page does. */
    public enum Tool {SELECT, HIGHLIGHT_YELLOW, HIGHLIGHT_GREEN, UNDERLINE, TEXT}

    public static final double MIN_ZOOM = 0.25;
    public static final double MAX_ZOOM = 5.0;

    private static final double PAGE_GAP = 12;
    private static final double PADDING = 16;
    private static final double MAX_RENDER_PIXELS = 16_000_000; // cap per page bitmap
    private static final double INITIAL_FIT_MAX_ZOOM = 1.5;

    private static final Color SEARCH_HIGHLIGHT = Color.rgb(100, 181, 246, 0.45);
    private static final Color SEARCH_ACTIVE = Color.rgb(255, 140, 0, 0.55);
    private static final Color SELECTION = Color.rgb(0, 120, 215, 0.35);
    private static final Color MARK_YELLOW = Color.rgb(255, 230, 0, 0.45);
    private static final Color MARK_GREEN = Color.rgb(80, 220, 80, 0.45);
    private static final Color MARK_UNDERLINE = Color.rgb(204, 0, 0);

    private final VBox pagesBox = new VBox(PAGE_GAP);
    private final List<PageView> pageViews = new ArrayList<>();

    private final ReadOnlyDoubleWrapper zoom = new ReadOnlyDoubleWrapper(1.0);
    private final ReadOnlyIntegerWrapper currentPage = new ReadOnlyIntegerWrapper(0);
    private final ReadOnlyIntegerWrapper pageCount = new ReadOnlyIntegerWrapper(0);
    private final ObjectProperty<Tool> tool = new SimpleObjectProperty<>(Tool.SELECT);

    private PdfModel model;
    private boolean updateQueued;
    private boolean fitPending;
    private PageView selectedPage;     // page that currently owns the text selection
    private SearchMatch activeMatch;
    private ContextMenu openMenu;
    private Pane floatingLayer;   // supplied by DocumentView, sits on top of the viewer
    private HBox selectionBar;    // the floating Copy / Highlight / Underline bar

    /** Redraws the pages whose annotations changed. */
    private final ListChangeListener<Mark> marksListener = change -> {
        Set<Integer> pages = new HashSet<>();
        while (change.next()) {
            for (Mark m : change.getAddedSubList()) pages.add(m.pageIndex());
            for (Mark m : change.getRemoved()) pages.add(m.pageIndex());
        }
        for (int p : pages) {
            if (p >= 0 && p < pageViews.size()) {
                pageViews.get(p).refreshOverlay();
            }
        }
    };

    public PdfViewer() {
        pagesBox.setAlignment(Pos.TOP_CENTER);
        pagesBox.setPadding(new Insets(PADDING));
        // keep pages centred when they are narrower than the window
        pagesBox.minWidthProperty().bind(viewportBoundsProperty().map(Bounds::getWidth));

        setContent(pagesBox);
        setPannable(false);
        setFitToWidth(false);
        setDarkTheme(false);

        vvalueProperty().addListener((o, a, b) -> {
            hideSelectionBar();
            scheduleUpdate();
        });
        hvalueProperty().addListener((o, a, b) -> hideSelectionBar());
        tool.addListener((o, a, b) -> hideSelectionBar());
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

    /** The active tool (select / highlight / underline / text). */
    public ObjectProperty<Tool> toolProperty() {
        return tool;
    }

    /** Darker surround behind the pages in dark mode. */
    public void setDarkTheme(boolean dark) {
        String c = dark ? "#1e1f22" : "#525659";
        setStyle("-fx-background: " + c + "; -fx-background-color: " + c + ";");
    }

    // ---------------------------------------------------------------- document

    public void setDocument(PdfModel newModel) {
        closeDocument();
        model = newModel;
        model.getAnnotations().getMarks().addListener(marksListener);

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
        hideSelectionBar();
        if (openMenu != null) {
            openMenu.hide();
            openMenu = null;
        }
        for (PageView pv : pageViews) {
            pv.release();
        }
        pageViews.clear();
        pagesBox.getChildren().clear();
        selectedPage = null;
        activeMatch = null;
        fitPending = false;
        if (model != null) {
            model.getAnnotations().getMarks().removeListener(marksListener);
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
        hideSelectionBar();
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

    // ---------------------------------------------------------------- annotations

    /** Removes the most recently added annotation. */
    public void undoLastMark() {
        if (model != null) {
            model.getAnnotations().undo();
        }
    }

    private static Mark.Type markupTypeFor(Tool t) {
        return switch (t) {
            case HIGHLIGHT_YELLOW -> Mark.Type.HIGHLIGHT_YELLOW;
            case HIGHLIGHT_GREEN -> Mark.Type.HIGHLIGHT_GREEN;
            case UNDERLINE -> Mark.Type.UNDERLINE;
            default -> null;
        };
    }

    private void showMenu(ContextMenu menu, double screenX, double screenY) {
        if (openMenu != null) openMenu.hide();
        openMenu = menu;
        menu.show(this, screenX, screenY);
    }

    // ---------------------------------------------------------------- floating selection bar

    /** DocumentView passes in a transparent layer stacked above the viewer. */
    public void setFloatingLayer(Pane layer) {
        this.floatingLayer = layer;
    }

    private HBox buildSelectionBar() {
        Button copy = new Button("Copy");
        copy.setTooltip(new Tooltip("Copy text"));
        copy.setOnAction(e -> {
            copySelection();
            hideSelectionBar();
        });

        Button yellow = markButton(swatch(Color.rgb(255, 230, 0)), "", "Highlight yellow", Mark.Type.HIGHLIGHT_YELLOW);
        Button green = markButton(swatch(Color.rgb(80, 220, 80)), "", "Highlight green", Mark.Type.HIGHLIGHT_GREEN);
        Button underline = markButton(null, "U", "Underline", Mark.Type.UNDERLINE);
        underline.setUnderline(true);

        HBox box = new HBox(4, copy, new Separator(Orientation.VERTICAL), yellow, green, underline);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(5));
        box.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        box.setStyle("-fx-background-color: -fx-base; -fx-background-radius: 7;"
                + "-fx-border-color: derive(-fx-base, -30%); -fx-border-radius: 7;"
                + "-fx-effect: dropshadow(gaussian, rgba(0,0,0,0.45), 10, 0, 0, 3);");
        return box;
    }

    private Button markButton(Node graphic, String text, String tip, Mark.Type type) {
        Button b = new Button(text, graphic);
        b.setTooltip(new Tooltip(tip));
        b.setOnAction(e -> {
            if (selectedPage != null) selectedPage.applyMarkup(type);
            hideSelectionBar();
        });
        return b;
    }

    private static Rectangle swatch(Color color) {
        Rectangle r = new Rectangle(14, 14, color);
        r.setArcWidth(3);
        r.setArcHeight(3);
        r.setStroke(Color.rgb(0, 0, 0, 0.35));
        return r;
    }

    /** Shows the bar just above the selected text (or below it if there is no room above). */
    private void showSelectionBar(PageView pv) {
        if (floatingLayer == null || pv.pageText == null || pv.selStart < 0 || pv.selEnd <= pv.selStart) return;
        List<Rectangle2D> rects = pv.pageText.rectsFor(pv.selStart, pv.selEnd);
        if (rects.isEmpty()) return;

        if (selectionBar == null) selectionBar = buildSelectionBar();
        double z = zoom.get();
        Rectangle2D first = rects.get(0);
        Rectangle2D last = rects.get(rects.size() - 1);
        Point2D top = floatingLayer.sceneToLocal(
                pv.localToScene((first.getMinX() + first.getWidth() / 2) * z, first.getMinY() * z));
        Point2D bottom = floatingLayer.sceneToLocal(
                pv.localToScene((last.getMinX() + last.getWidth() / 2) * z, last.getMaxY() * z));
        if (top == null || bottom == null) return;

        if (!floatingLayer.getChildren().contains(selectionBar)) {
            floatingLayer.getChildren().add(selectionBar);
        }
        selectionBar.applyCss();
        double w = selectionBar.prefWidth(-1);
        double h = selectionBar.prefHeight(-1);
        double x = Math.max(6, Math.min(top.getX() - w / 2, floatingLayer.getWidth() - w - 6));
        double y = top.getY() - h - 8;
        if (y < 6) y = bottom.getY() + 8;
        selectionBar.relocate(x, y);
    }

    private void hideSelectionBar() {
        if (floatingLayer != null && selectionBar != null) {
            floatingLayer.getChildren().remove(selectionBar);
        }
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
        private final Pane overlay = new Pane(); // annotations + search highlights + text selection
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
            // only the annotation hit-areas inside the overlay take mouse events, the rest passes through
            overlay.setPickOnBounds(false);

            setStyle("-fx-background-color: white; "
                    + "-fx-effect: dropshadow(gaussian, rgba(0,0,0,0.45), 10, 0, 0, 2);");
            getChildren().addAll(placeholder, imageView, overlay);
            applySize();
            installMouseHandlers();

            updateCursor();
            tool.addListener((o, a, b) -> updateCursor());
        }

        private void updateCursor() {
            setCursor(tool.get() == Tool.TEXT ? Cursor.CROSSHAIR : Cursor.TEXT);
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

        // ------------------------------------------------------------ mouse: selection + tools

        private void installMouseHandlers() {
            setOnMousePressed(e -> {
                if (e.getButton() != MouseButton.PRIMARY) return;
                PdfViewer.this.requestFocus();
                if (openMenu != null) openMenu.hide();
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

            setOnMouseReleased(e -> {
                if (e.getButton() != MouseButton.PRIMARY || !pressing) return;
                pressing = false;
                Tool t = tool.get();
                Mark.Type type = markupTypeFor(t);
                if (type != null) {
                    applyMarkup(type);               // highlight / underline tool: apply right away
                } else if (t == Tool.TEXT) {
                    double z = zoom.get();
                    boolean wasClick = Math.hypot(e.getX() / z - pressX, e.getY() / z - pressY) < 3;
                    if (wasClick) promptText(pressX, pressY);
                } else {
                    showSelectionBar(this);          // Select tool: offer Copy / Highlight / Underline
                }
            });

            // double-click selects a word
            setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2 && pageText != null) {
                    double z = zoom.get();
                    int[] w = pageText.wordRange(pageText.indexAt(e.getX() / z, e.getY() / z));
                    if (w != null) {
                        selStart = w[0];
                        selEnd = w[1];
                        refreshOverlay();
                        Mark.Type type = markupTypeFor(tool.get());
                        if (type != null) applyMarkup(type);
                        else if (tool.get() == Tool.SELECT) showSelectionBar(this);
                    }
                }
            });

            // right-click on empty page area
            setOnContextMenuRequested(e -> {
                ContextMenu menu = new ContextMenu();
                if (!getSelectedText().isEmpty()) {
                    MenuItem copy = new MenuItem("Copy");
                    copy.setOnAction(a -> copySelection());
                    MenuItem yellow = new MenuItem("Highlight Yellow");
                    yellow.setOnAction(a -> applyMarkup(Mark.Type.HIGHLIGHT_YELLOW));
                    MenuItem green = new MenuItem("Highlight Green");
                    green.setOnAction(a -> applyMarkup(Mark.Type.HIGHLIGHT_GREEN));
                    MenuItem underline = new MenuItem("Underline");
                    underline.setOnAction(a -> applyMarkup(Mark.Type.UNDERLINE));
                    menu.getItems().addAll(copy, new SeparatorMenuItem(), yellow, green, underline,
                            new SeparatorMenuItem());
                }
                double px = e.getX() / zoom.get();
                double py = e.getY() / zoom.get();
                MenuItem addText = new MenuItem("Add Text Here…");
                addText.setOnAction(a -> promptText(px, py));
                menu.getItems().add(addText);
                showMenu(menu, e.getScreenX(), e.getScreenY());
                e.consume();
            });
        }

        private void applyMarkup(Mark.Type type) {
            if (model == null || pageText == null || selStart < 0 || selEnd <= selStart) return;
            List<Rectangle2D> rects = pageText.rectsFor(selStart, selEnd);
            if (rects.isEmpty()) return;
            model.getAnnotations().add(Mark.markup(type, index, rects));
            clearSelection();
        }

        private void promptText(double x, double y) {
            if (model == null || getScene() == null) return;
            Optional<TextNoteDialog.Result> result =
                    TextNoteDialog.show(getScene().getWindow(), getScene().getRoot().getStyle());
            result.ifPresent(r -> {
                if (model == null) return;
                // the click is the top-left of the text, so move down to the first baseline
                model.getAnnotations().add(Mark.text(index, r.text(), r.bold(), r.size(), x, y + r.size() * 0.85));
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
            hideSelectionBar();
            refreshOverlay();
        }

        String getSelectedText() {
            if (pageText == null || selStart < 0 || selEnd <= selStart) return "";
            return pageText.getText().substring(selStart, Math.min(selEnd, pageText.length()));
        }

        // ------------------------------------------------------------ overlay drawing

        void refreshOverlay() {
            overlay.getChildren().clear();
            double z = zoom.get();

            if (model != null) {
                for (Mark m : model.getAnnotations().getMarks()) {
                    if (m.pageIndex() == index) addMarkNodes(m, z);
                }
            }
            for (SearchMatch m : matches) {
                Color c = (m == active) ? SEARCH_ACTIVE : SEARCH_HIGHLIGHT;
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

        private void addMarkNodes(Mark m, double z) {
            switch (m.type()) {
                case HIGHLIGHT_YELLOW, HIGHLIGHT_GREEN -> {
                    Color c = (m.type() == Mark.Type.HIGHLIGHT_YELLOW) ? MARK_YELLOW : MARK_GREEN;
                    for (Rectangle2D r : m.rects()) {
                        overlay.getChildren().add(box(r, z, c));
                        overlay.getChildren().add(hitArea(r, z, m));
                    }
                }
                case UNDERLINE -> {
                    for (Rectangle2D r : m.rects()) {
                        double thickness = Math.max(1.0, 0.9 * z);
                        Rectangle line = new Rectangle(r.getMinX() * z, (r.getMaxY() + 1.0) * z,
                                r.getWidth() * z, thickness);
                        line.setFill(MARK_UNDERLINE);
                        line.setMouseTransparent(true);
                        overlay.getChildren().add(line);
                        overlay.getChildren().add(hitArea(r, z, m));
                    }
                }
                case TEXT -> {
                    Text t = new Text(m.x() * z, m.y() * z, m.text());
                    t.setFont(Font.font("Arial", m.bold() ? FontWeight.BOLD : FontWeight.NORMAL, m.fontSize() * z));
                    t.setFill(Color.BLACK);
                    t.setMouseTransparent(true);
                    overlay.getChildren().add(t);
                    overlay.getChildren().add(hitArea(m.bounds(), z, m));
                }
            }
        }

        /** Invisible rectangle that receives the right-click for one annotation. */
        private Rectangle hitArea(Rectangle2D r, double z, Mark m) {
            Rectangle hit = new Rectangle(r.getMinX() * z, r.getMinY() * z, r.getWidth() * z, r.getHeight() * z);
            hit.setFill(Color.TRANSPARENT);
            hit.setOnContextMenuRequested(e -> {
                String label = switch (m.type()) {
                    case TEXT -> "Remove Text";
                    case UNDERLINE -> "Remove Underline";
                    default -> "Remove Highlight";
                };
                MenuItem remove = new MenuItem(label);
                remove.setOnAction(a -> {
                    if (model != null) model.getAnnotations().remove(m);
                });
                showMenu(new ContextMenu(remove), e.getScreenX(), e.getScreenY());
                e.consume();
            });
            return hit;
        }

        private Rectangle box(Rectangle2D r, double z, Color color) {
            Rectangle rc = new Rectangle(r.getMinX() * z, r.getMinY() * z, r.getWidth() * z, r.getHeight() * z);
            rc.setFill(color);
            rc.setMouseTransparent(true);
            return rc;
        }
    }
}
