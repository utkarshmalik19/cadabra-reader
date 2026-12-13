package com.cadabra.ui;

import com.cadabra.pdf.PdfModel;
import javafx.application.Platform;
import javafx.geometry.Side;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.BorderPane;

import java.io.File;

/**
 * Everything that belongs to one open PDF (one tab):
 * sidebar (thumbnails + bookmarks), find bar and the page viewer.
 */
public class DocumentView extends BorderPane {

    private final PdfModel model;
    private final PdfViewer viewer = new PdfViewer();
    private final SearchBar searchBar;
    private final SplitPane split = new SplitPane();
    private final TabPane sidebar = new TabPane();

    private boolean sidebarVisible = true;
    private double sidebarDivider = 0.2;

    public DocumentView(PdfModel model) {
        this.model = model;
        viewer.setDocument(model); // the viewer now owns the model and closes it in closeDocument()

        searchBar = new SearchBar(model, viewer);

        Tab pages = new Tab("Pages", new ThumbnailPane(model, viewer));
        Tab bookmarks = new Tab("Bookmarks", new OutlinePane(model, viewer));
        pages.setClosable(false);
        bookmarks.setClosable(false);
        sidebar.getTabs().addAll(pages, bookmarks);
        sidebar.setSide(Side.TOP);
        sidebar.setMinWidth(160);
        sidebar.setPrefWidth(220);

        BorderPane viewerArea = new BorderPane(viewer);
        viewerArea.setTop(searchBar);

        split.getItems().addAll(sidebar, viewerArea);
        SplitPane.setResizableWithParent(sidebar, false);
        split.setDividerPositions(sidebarDivider);
        setCenter(split);
    }

    public PdfViewer getViewer() {
        return viewer;
    }

    public File getFile() {
        return model.getFile();
    }
    public PdfModel getModel() { return model; }
    public void setDark(boolean dark) { viewer.setDarkTheme(dark); }
    public void showSearch() {
        searchBar.show();
    }

    public void findNext() {
        searchBar.findNext();
    }

    public void findPrevious() {
        searchBar.findPrevious();
    }

    public void toggleSidebar() {
        if (sidebarVisible) {
            sidebarDivider = split.getDividerPositions()[0];
            split.getItems().remove(sidebar);
        } else {
            split.getItems().add(0, sidebar);
            Platform.runLater(() -> split.setDividerPositions(sidebarDivider));
        }
        sidebarVisible = !sidebarVisible;
    }

    /** Releases the document. Safe to call more than once. */
    public void close() {
        searchBar.dispose();
        viewer.closeDocument();
    }
}
