package com.cadabra.ui;

import com.cadabra.pdf.OutlineEntry;
import com.cadabra.pdf.PdfModel;
import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.StackPane;

import java.util.List;

/** Bookmarks (document outline) tree. Click or press Enter on an entry to jump to its page. */
public class OutlinePane extends StackPane {

    private final PdfViewer viewer;
    private final TreeView<OutlineEntry> tree = new TreeView<>();
    private final Label message = new Label("Loading bookmarks…");

    public OutlinePane(PdfModel model, PdfViewer viewer) {
        this.viewer = viewer;

        tree.setStyle("-fx-control-inner-background: #3c3f41;");
        tree.setShowRoot(false);
        tree.setRoot(new TreeItem<>());
        tree.setVisible(false);
        tree.setCellFactory(tv -> {
            TreeCell<OutlineEntry> cell = new TreeCell<>() {
                @Override
                protected void updateItem(OutlineEntry entry, boolean empty) {
                    super.updateItem(entry, empty);
                    setText(empty || entry == null ? null : entry.title());
                }
            };
            cell.setOnMouseClicked(e -> {
                if (!cell.isEmpty() && cell.getItem() != null) {
                    go(cell.getItem());
                }
            });
            return cell;
        });
        tree.setOnKeyPressed(e -> {
            TreeItem<OutlineEntry> sel = tree.getSelectionModel().getSelectedItem();
            if (e.getCode() == KeyCode.ENTER && sel != null && sel.getValue() != null) {
                go(sel.getValue());
            }
        });

        message.setStyle("-fx-text-fill: #cccccc;");
        setStyle("-fx-background-color: #3c3f41;");
        getChildren().addAll(tree, message);

        model.getOutlineAsync().whenComplete((entries, err) -> Platform.runLater(() -> {
            if (err != null || entries == null || entries.isEmpty()) {
                message.setText("This document has no bookmarks");
                return;
            }
            TreeItem<OutlineEntry> root = tree.getRoot();
            root.setExpanded(true);
            fill(root, entries, 0);
            message.setVisible(false);
            tree.setVisible(true);
        }));
    }

    private void fill(TreeItem<OutlineEntry> parent, List<OutlineEntry> entries, int depth) {
        for (OutlineEntry entry : entries) {
            TreeItem<OutlineEntry> item = new TreeItem<>(entry);
            item.setExpanded(depth == 0);
            fill(item, entry.children(), depth + 1);
            parent.getChildren().add(item);
        }
    }

    private void go(OutlineEntry entry) {
        if (entry.pageIndex() >= 0) {
            viewer.goToPage(entry.pageIndex());
        }
    }
}
