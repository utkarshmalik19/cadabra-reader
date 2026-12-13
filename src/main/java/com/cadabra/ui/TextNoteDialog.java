package com.cadabra.ui;

import com.cadabra.pdf.PdfExporter;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.util.Optional;

/** Small dialog asking for the text to place on a page, with Bold and size options. */
public final class TextNoteDialog {

    public record Result(String text, boolean bold, int size) {
    }

    // remembered between uses
    private static boolean lastBold = true;
    private static int lastSize = 14;

    private TextNoteDialog() {
    }

    /** @param rootStyle the inline theme style of the main window, so the dialog matches dark mode */
    public static Optional<Result> show(Window owner, String rootStyle) {
        Dialog<Result> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Add text");
        dialog.setHeaderText("Type the text to add to the page");
        dialog.getDialogPane().setStyle(rootStyle);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);

        TextArea area = new TextArea();
        area.setPrefRowCount(4);
        area.setPrefColumnCount(32);

        CheckBox bold = new CheckBox("Bold");
        bold.setSelected(lastBold);

        ComboBox<Integer> size = new ComboBox<>(FXCollections.observableArrayList(8, 10, 12, 14, 16, 18, 24, 32, 48));
        size.setValue(lastSize);

        Label error = new Label();
        error.setStyle("-fx-text-fill: #d9534f;");

        HBox options = new HBox(12, bold, new Label("Size:"), size);
        VBox content = new VBox(10, area, options, error);
        content.setPadding(new Insets(6, 0, 0, 0));
        dialog.getDialogPane().setContent(content);

        Node ok = dialog.getDialogPane().lookupButton(ButtonType.OK);
        ok.addEventFilter(ActionEvent.ACTION, e -> {
            String text = normalize(area.getText());
            if (text.isBlank()) {
                error.setText("Type some text first.");
                e.consume();
            } else if (!PdfExporter.canEncode(text, bold.isSelected())) {
                error.setText("Only Latin characters are supported (standard PDF font).");
                e.consume();
            }
        });

        dialog.setResultConverter(bt -> {
            if (bt != ButtonType.OK) return null;
            lastBold = bold.isSelected();
            lastSize = size.getValue() == null ? 14 : size.getValue();
            return new Result(normalize(area.getText()), lastBold, lastSize);
        });

        Platform.runLater(area::requestFocus);
        return dialog.showAndWait();
    }

    private static String normalize(String s) {
        return s.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ");
    }
}
