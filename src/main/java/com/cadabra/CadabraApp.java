package com.cadabra;

import com.cadabra.pdf.PdfModel;
import com.cadabra.ui.DocumentView;
import com.cadabra.ui.PdfViewer;
import javafx.application.Application;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Separator;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.prefs.Preferences;

public class CadabraApp extends Application {

    public static final String APP_NAME = "Cadabra";
    private static final String PREF_LAST_DIR = "lastDir";

    private final Preferences prefs = Preferences.userNodeForPackage(CadabraApp.class);
    private final RecentFiles recent = new RecentFiles(prefs);

    private final TabPane tabPane = new TabPane();
    private final BooleanProperty noDocument = new SimpleBooleanProperty(true);
    private final TextField pageField = new TextField("0");
    private final Label totalLabel = new Label("/ 0");
    private final Label zoomLabel = new Label("—");
    private final Menu recentMenu = new Menu("Open Recent");
    private Stage stage;

    @Override
    public void start(Stage stage) {
        this.stage = stage;

        tabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);
        tabPane.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> updateToolbar());
        tabPane.visibleProperty().bind(Bindings.isNotEmpty(tabPane.getTabs()));

        BorderPane root = new BorderPane();
        root.setTop(new VBox(buildMenuBar(), buildToolBar()));
        root.setCenter(buildCenter());

        Scene scene = new Scene(root, 1100, 780);
        setupDragAndDrop(scene);

        stage.setTitle(APP_NAME);
        stage.setScene(scene);
        stage.show();

        // allow: java -jar cadabra.jar a.pdf b.pdf
        for (String arg : getParameters().getRaw()) {
            openFile(new File(arg), null);
        }
    }

    @Override
    public void stop() {
        for (Tab t : new ArrayList<>(tabPane.getTabs())) {
            ((DocumentView) t.getContent()).close();
        }
    }

    // ---------------------------------------------------------------- helpers

    private DocumentView currentView() {
        Tab t = tabPane.getSelectionModel().getSelectedItem();
        return t == null ? null : (DocumentView) t.getContent();
    }

    private static KeyCodeCombination shortcut(KeyCode code) {
        return new KeyCodeCombination(code, KeyCombination.SHORTCUT_DOWN);
    }

    private MenuItem item(String text, KeyCombination accelerator, Runnable action, boolean needsDocument) {
        MenuItem mi = new MenuItem(text);
        if (accelerator != null) mi.setAccelerator(accelerator);
        mi.setOnAction(e -> action.run());
        if (needsDocument) mi.disableProperty().bind(noDocument);
        return mi;
    }

    /** Keeps the toolbar and window title in sync with the selected tab. */
    private void updateToolbar() {
        DocumentView v = currentView();
        noDocument.set(v == null);
        if (v == null) {
            pageField.setText("0");
            totalLabel.setText("/ 0");
            zoomLabel.setText("—");
            stage.setTitle(APP_NAME);
            return;
        }
        PdfViewer pv = v.getViewer();
        pageField.setText(String.valueOf(pv.getCurrentPage() + 1));
        totalLabel.setText("/ " + pv.getPageCount());
        zoomLabel.setText(Math.round(pv.getZoom() * 100) + "%");
        stage.setTitle(v.getFile().getName() + " — " + APP_NAME);
    }

    // ---------------------------------------------------------------- menu / toolbar

    private MenuBar buildMenuBar() {
        rebuildRecentMenu();

        Menu file = new Menu("File", null,
                item("Open…", shortcut(KeyCode.O), this::showOpenDialog, false),
                recentMenu,
                new SeparatorMenuItem(),
                item("Close Tab", shortcut(KeyCode.W), this::closeCurrentTab, true),
                new SeparatorMenuItem(),
                item("Exit", shortcut(KeyCode.Q), () -> stage.close(), false));

        Menu edit = new Menu("Edit", null,
                item("Copy", shortcut(KeyCode.C), this::copy, true),
                new SeparatorMenuItem(),
                item("Find…", shortcut(KeyCode.F), () -> currentView().showSearch(), true),
                item("Find Next", new KeyCodeCombination(KeyCode.F3), () -> currentView().findNext(), true),
                item("Find Previous", new KeyCodeCombination(KeyCode.F3, KeyCombination.SHIFT_DOWN),
                        () -> currentView().findPrevious(), true));

        Menu view = new Menu("View", null,
                item("Toggle Sidebar", new KeyCodeCombination(KeyCode.F4), () -> currentView().toggleSidebar(), true),
                new SeparatorMenuItem(),
                item("Zoom In", shortcut(KeyCode.EQUALS), () -> currentView().getViewer().zoomIn(), true),
                item("Zoom Out", shortcut(KeyCode.MINUS), () -> currentView().getViewer().zoomOut(), true),
                item("Actual Size", shortcut(KeyCode.DIGIT0), () -> currentView().getViewer().actualSize(), true),
                item("Fit Width", shortcut(KeyCode.DIGIT1), () -> currentView().getViewer().fitWidth(), true));

        MenuBar bar = new MenuBar(file, edit, view);
        bar.setUseSystemMenuBar(true); // native menu bar on macOS
        return bar;
    }

    private void rebuildRecentMenu() {
        recentMenu.getItems().clear();
        List<File> files = recent.list();
        if (files.isEmpty()) {
            MenuItem none = new MenuItem("(No recent files)");
            none.setDisable(true);
            recentMenu.getItems().add(none);
            return;
        }
        for (File f : files) {
            String parent = f.getParent() == null ? "" : f.getParent();
            MenuItem mi = new MenuItem(f.getName() + "  —  " + parent);
            mi.setMnemonicParsing(false); // file names often contain '_'
            mi.setOnAction(e -> openFile(f, null));
            recentMenu.getItems().add(mi);
        }
        recentMenu.getItems().add(new SeparatorMenuItem());
        MenuItem clear = new MenuItem("Clear Recent Files");
        clear.setOnAction(e -> {
            recent.clear();
            rebuildRecentMenu();
        });
        recentMenu.getItems().add(clear);
    }

    private ToolBar buildToolBar() {
        Button open = new Button("Open");
        open.setOnAction(e -> showOpenDialog());

        Button sidebar = new Button("☰");
        sidebar.setTooltip(new Tooltip("Toggle sidebar (F4)"));
        sidebar.setOnAction(e -> currentView().toggleSidebar());

        Button prev = new Button("◀");
        prev.setOnAction(e -> currentView().getViewer().previousPage());
        Button next = new Button("▶");
        next.setOnAction(e -> currentView().getViewer().nextPage());

        pageField.setPrefColumnCount(3);
        pageField.setAlignment(Pos.CENTER);
        pageField.setOnAction(e -> {
            DocumentView v = currentView();
            if (v == null) return;
            try {
                v.getViewer().goToPage(Integer.parseInt(pageField.getText().trim()) - 1);
            } catch (NumberFormatException ignored) {
                // text is reset below
            }
            pageField.setText(String.valueOf(v.getViewer().getCurrentPage() + 1));
            v.getViewer().requestFocus();
        });

        Button zoomOut = new Button("−");
        zoomOut.setOnAction(e -> currentView().getViewer().zoomOut());
        zoomLabel.setMinWidth(48);
        zoomLabel.setAlignment(Pos.CENTER);
        Button zoomIn = new Button("+");
        zoomIn.setOnAction(e -> currentView().getViewer().zoomIn());
        Button fit = new Button("Fit width");
        fit.setOnAction(e -> currentView().getViewer().fitWidth());

        Button find = new Button("Find");
        find.setOnAction(e -> currentView().showSearch());

        for (Node n : new Node[]{sidebar, prev, next, pageField, zoomOut, zoomIn, fit, find}) {
            n.disableProperty().bind(noDocument);
        }

        return new ToolBar(open, sidebar, new Separator(), prev, pageField, totalLabel, next,
                new Separator(), zoomOut, zoomLabel, zoomIn, fit, new Separator(), find);
    }

    private StackPane buildCenter() {
        Label welcome = new Label("Drop PDFs here or press Ctrl+O to open one");
        welcome.setStyle("-fx-text-fill: #d0d0d0; -fx-font-size: 18px;");
        welcome.visibleProperty().bind(Bindings.isEmpty(tabPane.getTabs()));
        welcome.setMouseTransparent(true);

        StackPane center = new StackPane(tabPane, welcome);
        center.setStyle("-fx-background-color: #525659;");
        return center;
    }

    private void setupDragAndDrop(Scene scene) {
        scene.setOnDragOver(e -> {
            if (!pdfFiles(e.getDragboard()).isEmpty()) {
                e.acceptTransferModes(TransferMode.COPY);
            }
            e.consume();
        });
        scene.setOnDragDropped(e -> {
            List<File> files = pdfFiles(e.getDragboard());
            files.forEach(f -> openFile(f, null));
            e.setDropCompleted(!files.isEmpty());
            e.consume();
        });
    }

    private List<File> pdfFiles(Dragboard db) {
        if (!db.hasFiles()) return List.of();
        return db.getFiles().stream()
                .filter(f -> f.getName().toLowerCase().endsWith(".pdf"))
                .toList();
    }

    // ---------------------------------------------------------------- actions

    private void copy() {
        Node focus = stage.getScene().getFocusOwner();
        if (focus instanceof TextInputControl text) { // e.g. the find field
            text.copy();
            return;
        }
        DocumentView v = currentView();
        if (v != null) {
            v.getViewer().copySelection();
        }
    }

    private void showOpenDialog() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Open PDF");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF files", "*.pdf"));
        File lastDir = new File(prefs.get(PREF_LAST_DIR, System.getProperty("user.home")));
        if (lastDir.isDirectory()) {
            chooser.setInitialDirectory(lastDir);
        }
        List<File> files = chooser.showOpenMultipleDialog(stage);
        if (files != null) {
            for (File file : files) {
                if (file.getParentFile() != null) {
                    prefs.put(PREF_LAST_DIR, file.getParentFile().getAbsolutePath());
                }
                openFile(file, null);
            }
        }
    }

    private void openFile(File file, String password) {
        // already open? just switch to its tab
        for (Tab t : tabPane.getTabs()) {
            DocumentView v = (DocumentView) t.getContent();
            if (v.getFile().getAbsoluteFile().equals(file.getAbsoluteFile())) {
                tabPane.getSelectionModel().select(t);
                return;
            }
        }

        Task<PdfModel> task = new Task<>() {
            @Override
            protected PdfModel call() throws Exception {
                return PdfModel.open(file, password);
            }
        };
        task.setOnSucceeded(e -> {
            addDocumentTab(file, task.getValue());
            recent.add(file);
            rebuildRecentMenu();
        });
        task.setOnFailed(e -> {
            Throwable ex = task.getException();
            if (ex instanceof InvalidPasswordException) {
                askPassword(file);
            } else {
                if (!file.exists()) {
                    recent.remove(file);
                    rebuildRecentMenu();
                }
                showError("Could not open " + file.getName(), String.valueOf(ex.getMessage()));
            }
        });
        Thread t = new Thread(task, "cadabra-open");
        t.setDaemon(true);
        t.start();
    }

    private void addDocumentTab(File file, PdfModel model) {
        DocumentView view = new DocumentView(model);

        Tab tab = new Tab(file.getName(), view);
        tab.setTooltip(new Tooltip(file.getAbsolutePath()));
        tab.setOnClosed(e -> view.close()); // fired when the user clicks the tab's X

        view.getViewer().currentPageProperty().addListener((o, a, b) -> {
            if (view == currentView()) updateToolbar();
        });
        view.getViewer().zoomProperty().addListener((o, a, b) -> {
            if (view == currentView()) updateToolbar();
        });

        tabPane.getTabs().add(tab);
        tabPane.getSelectionModel().select(tab);
    }

    private void closeCurrentTab() {
        Tab tab = tabPane.getSelectionModel().getSelectedItem();
        if (tab != null) {
            tabPane.getTabs().remove(tab);
            ((DocumentView) tab.getContent()).close();
        }
    }

    private void askPassword(File file) {
        TextInputDialog dialog = new TextInputDialog();
        dialog.setTitle("Password required");
        dialog.setHeaderText(file.getName() + " is password protected.");
        dialog.setContentText("Password:");
        Optional<String> result = dialog.showAndWait();
        result.ifPresent(pw -> openFile(file, pw));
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
