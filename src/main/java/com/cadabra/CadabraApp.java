package com.cadabra;

import com.cadabra.pdf.Mark;
import com.cadabra.pdf.PdfExporter;
import com.cadabra.pdf.PdfModel;
import com.cadabra.ui.DocumentView;
import com.cadabra.ui.PdfViewer;
import javafx.application.Application;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.concurrent.Task;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.Separator;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Dragboard;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.WindowEvent;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.prefs.Preferences;

public class CadabraApp extends Application {

    public static final String APP_NAME = "Cadabra";
    private static final String PREF_LAST_DIR = "lastDir";

    private final Preferences prefs = Preferences.userNodeForPackage(CadabraApp.class);
    private final RecentFiles recent = new RecentFiles(prefs);
    private final ThemeManager theme = new ThemeManager(prefs);

    private final TabPane tabPane = new TabPane();          // header strip only (no content)
    private final StackPane contentHolder = new StackPane(); // shows the selected tab's DocumentView
    private final BooleanProperty noDocument = new SimpleBooleanProperty(true);
    private final ObjectProperty<PdfViewer.Tool> tool = new SimpleObjectProperty<>(PdfViewer.Tool.SELECT);
    private final TextField pageField = new TextField("0");
    private final Label totalLabel = new Label("/ 0");
    private final Label zoomLabel = new Label("—");
    private final Menu recentMenu = new Menu("Open Recent");

    private Stage stage;
    private BorderPane root;
    private StackPane center;

    @Override
    public void start(Stage stage) {
        this.stage = stage;

        tabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);
        tabPane.setMaxHeight(Region.USE_PREF_SIZE);
        tabPane.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            showSelectedTab();
            updateToolbar();
        });
        tabPane.visibleProperty().bind(Bindings.isNotEmpty(tabPane.getTabs()));
        tabPane.managedProperty().bind(tabPane.visibleProperty());

        root = new BorderPane();
        // top to bottom: menu, document tabs, toolbar
        root.setTop(new VBox(buildMenuBar(), tabPane, buildToolBar()));
        root.setRight(buildSideBar());
        center = buildCenter();
        root.setCenter(center);

        Scene scene = new Scene(root, 1200, 780);
        setupDragAndDrop(scene);

        theme.darkProperty().addListener((o, a, b) -> applyTheme());
        applyTheme();

        stage.setOnCloseRequest(e -> {
            if (!confirmDiscardAll()) e.consume();
        });
        stage.setTitle(APP_NAME);
        stage.setScene(scene);
        stage.show();
        WindowTheme.apply(stage, theme.isDark());

        theme.startWatching();

        // allow: java -jar cadabra.jar a.pdf b.pdf
        for (String arg : getParameters().getRaw()) {
            openFile(new File(arg), null);
        }
    }

    @Override
    public void stop() {
        theme.stop();
        for (Tab t : new ArrayList<>(tabPane.getTabs())) {
            (viewOf(t)).close();
        }
    }

    // ---------------------------------------------------------------- theme

    private void applyTheme() {
        boolean dark = theme.isDark();
        root.setStyle(theme.style());
        center.setStyle("-fx-background-color: " + (dark ? "#1e1f22" : "#525659") + ";");
        WindowTheme.apply(stage, dark);
        for (Tab t : tabPane.getTabs()) {
            (viewOf(t)).setDark(dark);
        }
    }

    private Menu buildThemeMenu() {
        ToggleGroup group = new ToggleGroup();
        Menu menu = new Menu("Theme");
        for (ThemeManager.Mode mode : ThemeManager.Mode.values()) {
            String label = switch (mode) {
                case SYSTEM -> "System default";
                case LIGHT -> "Light";
                case DARK -> "Dark";
            };
            RadioMenuItem item = new RadioMenuItem(label);
            item.setToggleGroup(group);
            item.setSelected(mode == theme.getMode());
            item.setOnAction(e -> theme.setMode(mode));
            menu.getItems().add(item);
        }
        return menu;
    }

    // ---------------------------------------------------------------- helpers

    private static DocumentView viewOf(Tab t) {
        return (DocumentView) t.getUserData();
    }

    private void showSelectedTab() {
        DocumentView v = currentView();
        contentHolder.getChildren().setAll(v == null ? List.<Node>of() : List.<Node>of(v));
    }

    private DocumentView currentView() {
        Tab t = tabPane.getSelectionModel().getSelectedItem();
        return t == null ? null : viewOf(t);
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
                item("Save As…", new KeyCodeCombination(KeyCode.S, KeyCombination.SHORTCUT_DOWN,
                        KeyCombination.SHIFT_DOWN), this::saveAs, true),
                new SeparatorMenuItem(),
                item("Close Tab", shortcut(KeyCode.W), this::closeCurrentTab, true),
                new SeparatorMenuItem(),
                item("Exit", shortcut(KeyCode.Q),
                        () -> stage.fireEvent(new WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST)), false));

        Menu edit = new Menu("Edit", null,
                item("Undo Annotation", shortcut(KeyCode.Z), this::undo, true),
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
                item("Fit Width", shortcut(KeyCode.DIGIT1), () -> currentView().getViewer().fitWidth(), true),
                new SeparatorMenuItem(),
                buildThemeMenu());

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

    /** Top toolbar: open, sidebar, annotation tools, find. */
    private ToolBar buildToolBar() {
        Button open = new Button("Open");
        open.setOnAction(e -> showOpenDialog());

        Button sidebar = new Button("☰");
        sidebar.setTooltip(new Tooltip("Toggle sidebar (F4)"));
        sidebar.setOnAction(e -> currentView().toggleSidebar());

        Button find = new Button("Find");
        find.setTooltip(new Tooltip("Find in document (Ctrl+F)"));
        find.setOnAction(e -> currentView().showSearch());

        for (Node n : new Node[]{sidebar, find}) {
            n.disableProperty().bind(noDocument);
        }

        return new ToolBar(open, sidebar, new Separator(), buildToolButtons(), new Separator(), find);
    }

    /** Vertical bar on the right: page navigation and zoom (only visible while a document is open). */
    private ToolBar buildSideBar() {
        Button prev = sideButton("▲", "Previous page", () -> currentView().getViewer().previousPage());
        Button next = sideButton("▼", "Next page", () -> currentView().getViewer().nextPage());

        pageField.setPrefWidth(46);
        pageField.setMaxWidth(46);
        pageField.setAlignment(Pos.CENTER);
        pageField.setTooltip(new Tooltip("Go to page"));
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
        totalLabel.setPrefWidth(46);
        totalLabel.setAlignment(Pos.CENTER);

        Button zoomIn = sideButton("+", "Zoom in", () -> currentView().getViewer().zoomIn());
        Button zoomOut = sideButton("−", "Zoom out", () -> currentView().getViewer().zoomOut());
        zoomLabel.setPrefWidth(46);
        zoomLabel.setAlignment(Pos.CENTER);
        Button fit = sideButton("Fit", "Fit width", () -> currentView().getViewer().fitWidth());
        Button actual = sideButton("1:1", "Actual size (100%)", () -> currentView().getViewer().actualSize());

        ToolBar bar = new ToolBar(prev, pageField, totalLabel, next, new Separator(),
                zoomIn, zoomLabel, zoomOut, new Separator(), fit, actual);
        bar.setOrientation(Orientation.VERTICAL);
        bar.visibleProperty().bind(noDocument.not());
        bar.managedProperty().bind(bar.visibleProperty());
        return bar;
    }

    private Button sideButton(String text, String tip, Runnable action) {
        Button b = new Button(text);
        b.setPrefWidth(46);
        b.setTooltip(new Tooltip(tip));
        b.setOnAction(e -> action.run());
        return b;
    }

    /** Select / highlight yellow / highlight green / underline / add text. */
    private javafx.scene.layout.HBox buildToolButtons() {
        ToggleGroup group = new ToggleGroup();

        ToggleButton select = toolButton("Select", null, "Select and copy text", PdfViewer.Tool.SELECT, group);

        ToggleButton yellow = toolButton("", swatch("#ffe600"),
                "Highlight selected text in yellow", PdfViewer.Tool.HIGHLIGHT_YELLOW, group);
        ToggleButton green = toolButton("", swatch("#50dc50"),
                "Highlight selected text in green", PdfViewer.Tool.HIGHLIGHT_GREEN, group);

        ToggleButton underline = toolButton("U", null, "Underline selected text", PdfViewer.Tool.UNDERLINE, group);
        underline.setUnderline(true);

        ToggleButton text = toolButton("T", null, "Add text (click on the page)", PdfViewer.Tool.TEXT, group);
        text.setStyle("-fx-font-weight: bold;");

        select.setSelected(true);
        // never allow "nothing selected"
        group.selectedToggleProperty().addListener((o, old, now) -> {
            if (now == null) {
                if (old != null) group.selectToggle(old);
                return;
            }
            tool.set((PdfViewer.Tool) now.getUserData());
        });

        javafx.scene.layout.HBox box = new javafx.scene.layout.HBox(4, select, yellow, green, underline, text);
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    private ToggleButton toolButton(String text, Node graphic, String tip, PdfViewer.Tool t, ToggleGroup group) {
        ToggleButton b = new ToggleButton(text, graphic);
        b.setTooltip(new Tooltip(tip));
        b.setToggleGroup(group);
        b.setUserData(t);
        b.disableProperty().bind(noDocument);
        return b;
    }

    private Rectangle swatch(String color) {
        Rectangle r = new Rectangle(14, 14, Color.web(color));
        r.setArcWidth(3);
        r.setArcHeight(3);
        r.setStroke(Color.rgb(0, 0, 0, 0.35));
        return r;
    }

    private StackPane buildCenter() {
        Label welcome = new Label("Drop PDFs here or press Ctrl+O to open one");
        welcome.setStyle("-fx-text-fill: #d0d0d0; -fx-font-size: 18px;");
        welcome.visibleProperty().bind(Bindings.isEmpty(tabPane.getTabs()));
        welcome.setMouseTransparent(true);
        return new StackPane(contentHolder, welcome);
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

    private void undo() {
        Node focus = stage.getScene().getFocusOwner();
        if (focus instanceof TextInputControl text) {
            text.undo();
            return;
        }
        DocumentView v = currentView();
        if (v != null) {
            v.getViewer().undoLastMark();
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
            DocumentView v = viewOf(t);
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
        view.getViewer().toolProperty().bind(tool); // the toolbar's tool applies to every tab
        view.setDark(theme.isDark());

        Tab tab = new Tab(file.getName());
        tab.setUserData(view);
        tab.setTooltip(new Tooltip(file.getAbsolutePath()));
        tab.setOnCloseRequest(e -> {
            if (!confirmDiscard(view)) e.consume();
        });
        tab.setOnClosed(e -> view.close()); // fired when the user clicks the tab's X

        // a leading bullet marks unsaved annotations
        model.getAnnotations().dirtyProperty().addListener((o, a, dirty) ->
                tab.setText((dirty ? "• " : "") + file.getName()));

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
        if (tab == null) return;
        DocumentView view = viewOf(tab);
        if (!confirmDiscard(view)) return;
        tabPane.getTabs().remove(tab);
        view.close();
    }

    // ---------------------------------------------------------------- saving

    /**
     * Writes the PDF plus all annotations to a NEW file. The file open in Cadabra cannot be overwritten
     * while it is open, so a different name is required.
     */
    private void saveAs() {
        DocumentView view = currentView();
        if (view == null) return;
        PdfModel model = view.getModel();

        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save PDF with annotations");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF files", "*.pdf"));
        File dir = model.getFile().getParentFile();
        if (dir != null && dir.isDirectory()) chooser.setInitialDirectory(dir);
        String base = model.getFile().getName().replaceFirst("(?i)\\.pdf$", "");
        chooser.setInitialFileName(base + "-annotated.pdf");

        File chosen = chooser.showSaveDialog(stage);
        if (chosen == null) return;
        final File target = chosen.getName().toLowerCase().endsWith(".pdf")
                ? chosen : new File(chosen.getParentFile(), chosen.getName() + ".pdf");

        if (sameFile(target, model.getFile())) {
            showError("Choose a different file name",
                    "This PDF is open in Cadabra, so it can't be overwritten. Save it under a new name.");
            return;
        }

        final List<Mark> marks = model.getAnnotations().snapshot();
        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws Exception {
                PdfExporter.save(model.getFile(), model.getPassword(), marks, target);
                return null;
            }
        };
        task.setOnSucceeded(e -> {
            model.getAnnotations().markClean();
            Alert done = new Alert(Alert.AlertType.INFORMATION);
            theme.style(done);
            done.setTitle(APP_NAME);
            done.setHeaderText("Saved");
            done.setContentText(target.getAbsolutePath());
            done.show();
        });
        task.setOnFailed(e -> showError("Could not save " + target.getName(),
                String.valueOf(task.getException().getMessage())));
        Thread t = new Thread(task, "cadabra-save");
        t.setDaemon(true);
        t.start();
    }

    private static boolean sameFile(File a, File b) {
        try {
            return a.getCanonicalFile().equals(b.getCanonicalFile());
        } catch (IOException e) {
            return a.getAbsoluteFile().equals(b.getAbsoluteFile());
        }
    }

    private boolean confirmDiscard(DocumentView view) {
        if (!view.getModel().getAnnotations().isDirty()) return true;

        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        theme.style(alert);
        alert.setTitle(APP_NAME);
        alert.setHeaderText("Discard annotations?");
        alert.setContentText("\"" + view.getFile().getName() + "\" has annotations that are not saved. "
                + "Cancel and use File → Save As… to keep them.");
        ButtonType discard = new ButtonType("Discard", ButtonBar.ButtonData.OK_DONE);
        alert.getButtonTypes().setAll(discard, ButtonType.CANCEL);
        return alert.showAndWait().filter(b -> b == discard).isPresent();
    }

    private boolean confirmDiscardAll() {
        for (Tab t : tabPane.getTabs()) {
            DocumentView v = viewOf(t);
            if (v.getModel().getAnnotations().isDirty()) {
                tabPane.getSelectionModel().select(t);
                if (!confirmDiscard(v)) return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- dialogs

    private void askPassword(File file) {
        TextInputDialog dialog = new TextInputDialog();
        theme.style(dialog);
        dialog.setTitle("Password required");
        dialog.setHeaderText(file.getName() + " is password protected.");
        dialog.setContentText("Password:");
        Optional<String> result = dialog.showAndWait();
        result.ifPresent(pw -> openFile(file, pw));
    }

    private void showError(String header, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        theme.style(alert);
        alert.setTitle(APP_NAME);
        alert.setHeaderText(header);
        alert.setContentText(message);
        alert.showAndWait();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
