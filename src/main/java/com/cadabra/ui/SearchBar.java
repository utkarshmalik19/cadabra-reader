package com.cadabra.ui;

import com.cadabra.pdf.PageText;
import com.cadabra.pdf.PdfModel;
import com.cadabra.pdf.SearchMatch;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.List;

/**
 * Find bar shown above the viewer (Ctrl+F). Searches page by page in the background:
 * each page is a separate task on the PDF thread, so page rendering stays responsive.
 */
public class SearchBar extends HBox {

    private final PdfModel model;
    private final PdfViewer viewer;

    private final TextField field = new TextField();
    private final CheckBox matchCase = new CheckBox("Match case");
    private final Label status = new Label();
    private final PauseTransition debounce = new PauseTransition(Duration.millis(300));

    private final List<SearchMatch> matches = new ArrayList<>();
    private int current = -1;
    private int runId;
    private boolean searching;
    private String lastQuery = "";

    public SearchBar(PdfModel model, PdfViewer viewer) {
        super(6);
        this.model = model;
        this.viewer = viewer;

        field.setPromptText("Find in document");
        field.setPrefColumnCount(24);

        Button prev = new Button("▲");
        prev.setOnAction(e -> findPrevious());
        Button next = new Button("▼");
        next.setOnAction(e -> findNext());
        Button close = new Button("✕");
        close.setOnAction(e -> hideBar());

        status.setMinWidth(100);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        debounce.setOnFinished(e -> startSearch());
        field.textProperty().addListener((o, a, b) -> debounce.playFromStart());
        matchCase.setOnAction(e -> startSearch());
        field.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                if (!field.getText().trim().equals(lastQuery)) {
                    debounce.stop();
                    startSearch();
                } else if (e.isShiftDown()) {
                    findPrevious();
                } else {
                    findNext();
                }
                e.consume();
            } else if (e.getCode() == KeyCode.ESCAPE) {
                hideBar();
                e.consume();
            }
        });

        getChildren().addAll(new Label("Find:"), field, prev, next, matchCase, status, spacer, close);
        setAlignment(Pos.CENTER_LEFT);
        setPadding(new Insets(6, 10, 6, 10));
        setStyle("-fx-background-color: derive(-fx-base, 8%); -fx-border-color: derive(-fx-base, -20%); -fx-border-width: 0 0 1 0;");        setVisible(false);
        setManaged(false);
    }

    // ------------------------------------------------------------------ public API

    public void show() {
        setVisible(true);
        setManaged(true);
        field.requestFocus();
        field.selectAll();
        if (matches.isEmpty() && !field.getText().isBlank()) {
            startSearch();
        }
    }

    public void findNext() {
        if (!isVisible()) {
            show();
            return;
        }
        if (matches.isEmpty()) return;
        select((current + 1) % matches.size());
    }

    public void findPrevious() {
        if (!isVisible()) {
            show();
            return;
        }
        if (matches.isEmpty()) return;
        select((current - 1 + matches.size()) % matches.size());
    }

    public void hideBar() {
        runId++; // cancels a running search
        searching = false;
        matches.clear();
        current = -1;
        lastQuery = "";
        debounce.stop();
        viewer.clearSearch();
        setVisible(false);
        setManaged(false);
        status.setText("");
        viewer.requestFocus();
    }

    /** Stops any running search (call when the tab closes). */
    public void dispose() {
        runId++;
        debounce.stop();
    }

    // ------------------------------------------------------------------ search

    private void startSearch() {
        final int run = ++runId;
        final String query = field.getText().trim();
        final boolean cs = matchCase.isSelected();
        lastQuery = query;

        matches.clear();
        current = -1;
        viewer.clearSearch();

        if (query.isEmpty()) {
            searching = false;
            updateStatus();
            return;
        }
        searching = true;
        updateStatus();
        searchPage(run, 0, query, cs);
    }

    private void searchPage(int run, int page, String query, boolean cs) {
        if (run != runId) return;
        if (page >= model.getPageCount()) {
            searching = false;
            if (current < 0 && !matches.isEmpty()) {
                select(0);
            } else {
                updateStatus();
            }
            return;
        }
        model.getPageTextAsync(page).whenComplete((pt, err) -> Platform.runLater(() -> {
            if (run != runId) return;
            if (pt != null) {
                collect(page, pt, query, cs);
            }
            searchPage(run, page + 1, query, cs);
        }));
    }

    private void collect(int page, PageText pt, String query, boolean cs) {
        List<SearchMatch> found = pt.find(page, query, cs);
        if (found.isEmpty()) return;
        matches.addAll(found);
        viewer.addSearchMatches(page, found);
        // select the first hit at or after the page the user is looking at
        if (current < 0 && page >= viewer.getCurrentPage()) {
            select(matches.size() - found.size());
        } else {
            updateStatus();
        }
    }

    private void select(int index) {
        current = index;
        SearchMatch m = matches.get(index);
        viewer.setActiveMatch(m);
        viewer.scrollToMatch(m);
        updateStatus();
    }

    private void updateStatus() {
        if (lastQuery.isEmpty()) {
            status.setText("");
        } else if (matches.isEmpty()) {
            status.setText(searching ? "Searching…" : "No results");
        } else {
            status.setText((current + 1) + " of " + matches.size() + (searching ? "+" : ""));
        }
    }
}
