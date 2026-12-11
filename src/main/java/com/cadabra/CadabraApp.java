package com.cadabra;

import com.cadabra.pdf.PdfModel;
import com.cadabra.ui.PdfViewer;
import javafx.application.Application;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Separator;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.ToolBar;
import javafx.scene.input.Dragboard;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

import java.io.File;
import java.util.List;
import java.util.Optional;
import java.util.prefs.Preferences;

public class CadabraApp extends Application {

    public static final String APP_NAME = "Cadabra";
    private static final String PREF_LAST_DIR = "lastDir";

    private final Preferences prefs = Preferences.userNodeForPackage(CadabraApp.class);
    private final PdfViewer viewer = new PdfViewer();
    private final TextField pageField = new TextField("0");
    private Stage stage;

    @Override
    public void start(Stage stage) {
        this.stage = stage;

        BorderPane root = new BorderPane();
        root.setTop(new VBox(buildMenuBar(), buildToolBar()));
        root.setCenter(buildCenter());

        Scene scene = new Scene(root, 1000, 750);
        setupDragAndDrop(scene);

        stage.setTitle(APP_NAME);
        stage.setScene(scene);
        stage.show();

        // allow: java -jar cadabra.jar some.pdf
        List<String> args = getParameters().getRaw();
        if (!args.isEmpty()) {
            openFile(new File(args.get(0)), null);
        }
    }

    @Override
    public void stop() {
        viewer.closeDocument();
    }

    // ---------------------------------------------------------------- UI

    private BooleanBinding noDocument() {
        return viewer.pageCountProperty().isEqualTo(0);
    }

    private MenuBar buildMenuBar() {
        MenuItem open = new MenuItem("Open…");
        open.setAccelerator(new KeyCodeCombination(KeyCode.O, KeyCombination.SHORTCUT_DOWN));
        open.setOnAction(e -> showOpenDialog());

        MenuItem close = new MenuItem("Close");
        close.setAccelerator(new KeyCodeCombination(KeyCode.W, KeyCombination.SHORTCUT_DOWN));
        close.setOnAction(e -> closeDocument());
        close.disableProperty().bind(noDocument());

        MenuItem exit = new MenuItem("Exit");
        exit.setAccelerator(new KeyCodeCombination(KeyCode.Q, KeyCombination.SHORTCUT_DOWN));
        exit.setOnAction(e -> stage.close());

        Menu file = new Menu("File", null, open, close, new SeparatorMenuItem(), exit);

        MenuItem zoomIn = new MenuItem("Zoom In");
        zoomIn.setAccelerator(new KeyCodeCombination(KeyCode.EQUALS, KeyCombination.SHORTCUT_DOWN));
        zoomIn.setOnAction(e -> viewer.zoomIn());

        MenuItem zoomOut = new MenuItem("Zoom Out");
        zoomOut.setAccelerator(new KeyCodeCombination(KeyCode.MINUS, KeyCombination.SHORTCUT_DOWN));
        zoomOut.setOnAction(e -> viewer.zoomOut());

        MenuItem actual = new MenuItem("Actual Size");
        actual.setAccelerator(new KeyCodeCombination(KeyCode.DIGIT0, KeyCombination.SHORTCUT_DOWN));
        actual.setOnAction(e -> viewer.actualSize());

        MenuItem fit = new MenuItem("Fit Width");
        fit.setAccelerator(new KeyCodeCombination(KeyCode.DIGIT1, KeyCombination.SHORTCUT_DOWN));
        fit.setOnAction(e -> viewer.fitWidth());

        for (MenuItem item : new MenuItem[]{zoomIn, zoomOut, actual, fit}) {
            item.disableProperty().bind(noDocument());
        }
        Menu view = new Menu("View", null, zoomIn, zoomOut, actual, fit);

        MenuBar bar = new MenuBar(file, view);
        bar.setUseSystemMenuBar(true); // native menu bar on macOS
        return bar;
    }

    private ToolBar buildToolBar() {
        Button open = new Button("Open");
        open.setOnAction(e -> showOpenDialog());

        Button prev = new Button("◀");
        prev.setOnAction(e -> viewer.previousPage());
        Button next = new Button("▶");
        next.setOnAction(e -> viewer.nextPage());

        pageField.setPrefColumnCount(3);
        pageField.setAlignment(Pos.CENTER);
        pageField.setOnAction(e -> {
            try {
                viewer.goToPage(Integer.parseInt(pageField.getText().trim()) - 1);
            } catch (NumberFormatException ignored) {
                // fall through: text is reset below
            }
            pageField.setText(String.valueOf(viewer.getCurrentPage() + 1));
            viewer.requestFocus();
        });
        viewer.currentPageProperty().addListener((o, a, b) -> pageField.setText(String.valueOf(b.intValue() + 1)));
        viewer.pageCountProperty().addListener((o, a, b) ->
                pageField.setText(b.intValue() == 0 ? "0" : String.valueOf(viewer.getCurrentPage() + 1)));

        Label total = new Label();
        total.textProperty().bind(Bindings.createStringBinding(
                () -> "/ " + viewer.getPageCount(), viewer.pageCountProperty()));

        Button zoomOut = new Button("−");
        zoomOut.setOnAction(e -> viewer.zoomOut());
        Label zoomLabel = new Label();
        zoomLabel.setMinWidth(48);
        zoomLabel.setAlignment(Pos.CENTER);
        zoomLabel.textProperty().bind(Bindings.createStringBinding(
                () -> Math.round(viewer.getZoom() * 100) + "%", viewer.zoomProperty()));
        Button zoomIn = new Button("+");
        zoomIn.setOnAction(e -> viewer.zoomIn());
        Button fit = new Button("Fit width");
        fit.setOnAction(e -> viewer.fitWidth());

        for (javafx.scene.Node n : new javafx.scene.Node[]{prev, next, pageField, zoomOut, zoomIn, fit}) {
            n.disableProperty().bind(noDocument());
        }

        return new ToolBar(open, new Separator(), prev, pageField, total, next,
                new Separator(), zoomOut, zoomLabel, zoomIn, fit);
    }

    private StackPane buildCenter() {
        Label welcome = new Label("Drop a PDF here or press Ctrl+O to open one");
        welcome.setStyle("-fx-text-fill: #d0d0d0; -fx-font-size: 18px;");
        welcome.visibleProperty().bind(noDocument());
        welcome.setMouseTransparent(true);
        return new StackPane(viewer, welcome);
    }

    private void setupDragAndDrop(Scene scene) {
        scene.setOnDragOver(e -> {
            if (firstPdf(e.getDragboard()) != null) {
                e.acceptTransferModes(TransferMode.COPY);
            }
            e.consume();
        });
        scene.setOnDragDropped(e -> {
            File f = firstPdf(e.getDragboard());
            if (f != null) openFile(f, null);
            e.setDropCompleted(f != null);
            e.consume();
        });
    }

    private File firstPdf(Dragboard db) {
        if (!db.hasFiles()) return null;
        return db.getFiles().stream()
                .filter(f -> f.getName().toLowerCase().endsWith(".pdf"))
                .findFirst().orElse(null);
    }

    // ---------------------------------------------------------------- actions

    private void showOpenDialog() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Open PDF");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF files", "*.pdf"));
        File lastDir = new File(prefs.get(PREF_LAST_DIR, System.getProperty("user.home")));
        if (lastDir.isDirectory()) {
            chooser.setInitialDirectory(lastDir);
        }
        File file = chooser.showOpenDialog(stage);
        if (file != null) {
            if (file.getParentFile() != null) {
                prefs.put(PREF_LAST_DIR, file.getParentFile().getAbsolutePath());
            }
            openFile(file, null);
        }
    }

    private void openFile(File file, String password) {
        Task<PdfModel> task = new Task<>() {
            @Override
            protected PdfModel call() throws Exception {
                return PdfModel.open(file, password);
            }
        };
        task.setOnSucceeded(e -> {
            viewer.setDocument(task.getValue());
            stage.setTitle(file.getName() + " — " + APP_NAME);
        });
        task.setOnFailed(e -> {
            Throwable ex = task.getException();
            if (ex instanceof InvalidPasswordException) {
                askPassword(file);
            } else {
                showError("Could not open " + file.getName(), String.valueOf(ex.getMessage()));
            }
        });
        Thread t = new Thread(task, "cadabra-open");
        t.setDaemon(true);
        t.start();
    }

    private void askPassword(File file) {
        TextInputDialog dialog = new TextInputDialog();
        dialog.setTitle("Password required");
        dialog.setHeaderText(file.getName() + " is password protected.");
        dialog.setContentText("Password:");
        Optional<String> result = dialog.showAndWait();
        result.ifPresent(pw -> openFile(file, pw));
    }

    private void closeDocument() {
        viewer.closeDocument();
        stage.setTitle(APP_NAME);
    }

    private void showError(String header, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle(APP_NAME);
        alert.setHeaderText(header);
        alert.setContentText(message);
        alert.showAndWait();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
