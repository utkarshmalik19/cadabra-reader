package com.cadabra.ui;

import com.cadabra.pdf.PdfModel;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Screen;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * Page thumbnails. ListView only creates cells for visible rows, so thumbnails are rendered lazily.
 * Clicking a thumbnail scrolls the viewer; scrolling the viewer highlights the matching thumbnail.
 */
public class ThumbnailPane extends ListView<Integer> {

    private static final double THUMB_WIDTH = 130;
    private static final double THUMB_MAX_HEIGHT = 220;

    private final PdfModel model;
    private final PdfViewer viewer;
    private final Set<Integer> pending = new HashSet<>();
    private final Map<Integer, Image> cache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Image> eldest) {
            return size() > 120;
        }
    };
    private boolean syncing;

    public ThumbnailPane(PdfModel model, PdfViewer viewer) {
        this.model = model;
        this.viewer = viewer;

        setStyle("-fx-control-inner-background: derive(-fx-base, -6%); -fx-control-inner-background-alt: derive(-fx-base, -6%);");        getItems().setAll(IntStream.range(0, model.getPageCount()).boxed().toList());
        setCellFactory(lv -> new ThumbCell());

        getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> {
            if (!syncing && b.intValue() >= 0) {
                viewer.goToPage(b.intValue());
            }
        });
        viewer.currentPageProperty().addListener((o, a, b) -> syncSelection(b.intValue()));
        Platform.runLater(() -> syncSelection(viewer.getCurrentPage()));
    }

    private void syncSelection(int page) {
        if (page < 0 || page >= getItems().size()) return;
        syncing = true;
        try {
            getSelectionModel().select(page);
            if (!isHover()) { // don't fight the user while they scroll the sidebar
                scrollTo(Math.max(0, page - 1));
            }
        } finally {
            syncing = false;
        }
    }

    private class ThumbCell extends ListCell<Integer> {
        private final ImageView imageView = new ImageView();
        private final StackPane frame = new StackPane(imageView);
        private final Label number = new Label();
        private final VBox box = new VBox(4, frame, number);
        private volatile int shown = -1;

        ThumbCell() {
            imageView.setPreserveRatio(false);
            frame.setStyle("-fx-background-color: white;");
            frame.setMaxSize(StackPane.USE_PREF_SIZE, StackPane.USE_PREF_SIZE);
            number.setStyle("-fx-text-fill: #dddddd;");
            box.setAlignment(Pos.CENTER);
            setAlignment(Pos.CENTER);
        }

        @Override
        protected void updateItem(Integer page, boolean empty) {
            super.updateItem(page, empty);
            if (empty || page == null) {
                shown = -1;
                imageView.setImage(null);
                setGraphic(null);
                return;
            }
            shown = page;

            double pw = model.getPageWidth(page);
            double ph = model.getPageHeight(page);
            double scale = Math.min(THUMB_WIDTH / pw, THUMB_MAX_HEIGHT / ph);
            double w = pw * scale;
            double h = ph * scale;
            frame.setPrefSize(w, h);
            imageView.setFitWidth(w);
            imageView.setFitHeight(h);
            number.setText(String.valueOf(page + 1));
            setGraphic(box);

            Image img = cache.get(page);
            imageView.setImage(img);
            if (img == null) {
                request(page, w);
            }
        }

        private void request(int page, double width) {
            if (!pending.add(page)) return;
            float renderScale = (float) (width / model.getPageWidth(page) * Screen.getPrimary().getOutputScaleX());
            model.renderAsync(page, renderScale, () -> shown != page)
                    .whenComplete((img, err) -> Platform.runLater(() -> {
                        pending.remove(page);
                        if (img == null || err != null) return;
                        cache.put(page, img);
                        if (Objects.equals(getItem(), page)) {
                            imageView.setImage(img);
                        }
                    }));
        }
    }
}
