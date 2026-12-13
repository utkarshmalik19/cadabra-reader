# Cadabra Reader

Cadabra Reader is a desktop PDF reader built with **Java and JavaFX**. It provides a focused interface for opening and reading PDF documents, navigating pages, searching document text, and adding annotations. Multiple documents can be kept open in tabs, with reading preferences and recent files persisted between launches.

## Features

### PDF viewing and navigation
- Open one or multiple PDF files.
- Open PDFs by dragging and dropping them into the application.
- Work with multiple documents using tabs.
- Navigate between pages or jump directly to a page number.
- Adjust the zoom level, fit a page to the available width, or return to 100% actual size.
- View page thumbnails and navigate by selecting a thumbnail.
- Browse a document's PDF bookmarks/outline when available.
- Open password-protected PDFs by providing their password.
- Reopen recently accessed documents from the **Open Recent** menu.

### Search and text selection
- Search for text throughout the document.
- Move between search results using Find Next and Find Previous.
- Copy selected PDF text.
- Choose whether searches are case-sensitive.

### Annotation tools
- Highlight selected text in yellow.
- Highlight selected text in green.
- Underline selected text.
- Insert text notes at a chosen position on a page, with bold and font-size options.
- Undo the most recent annotation.
- Save a separate PDF copy containing the annotations.

Annotations are tracked while a document is open. **File → Save As…** exports the original PDF together with the annotations to a new file; Cadabra does not overwrite the PDF currently open in the reader. Unsaved annotations are indicated on the document tab, and the application asks before discarding them when a tab is closed or the application exits.

### Appearance
- Choose **System default**, **Light**, or **Dark** theme.
- In System default mode, Cadabra checks the operating-system appearance periodically and updates the application theme.
- On supported Windows versions, the native window title bar is also updated to match the selected theme.

## Technology stack

| Technology | Purpose |
|---|---|
| Java 17 | Application language and runtime baseline |
| JavaFX 21 | Desktop user interface |
| Apache PDFBox 3.0.3 | PDF loading, rendering, text extraction, and PDF export |
| JNA Platform 5.14.0 | Windows native title-bar appearance integration |
| Maven | Dependency and build management |

## Requirements

- **JDK 17 or later**
- **Apache Maven**
- A desktop environment supported by JavaFX

The project uses the JavaFX Maven plugin, which resolves the JavaFX dependencies declared in `pom.xml`.

## Getting started

### 1. Clone the repository

```bash
git clone https://github.com/<your-username>/cadabra-reader.git
cd cadabra-reader
```

Replace `<your-username>` with your GitHub username, or use the URL of your fork.

### 2. Run with Maven

```bash
mvn clean javafx:run
```

Maven will compile the project, resolve its dependencies, and launch Cadabra Reader.

### 3. Build the project

To compile and package the application:

```bash
mvn clean package
```

The project is configured with `com.cadabra.CadabraApp` as the JavaFX Maven plugin's main class. The `com.cadabra.Launcher` class is also provided as a plain Java entry point for IDE launch configurations.

## Keyboard shortcuts

The shortcuts below use the platform's shortcut modifier (Ctrl on Windows/Linux and Command on macOS) where indicated.

| Action | Shortcut |
|---|---|
| Open PDF | `Ctrl/⌘ + O` |
| Save PDF with annotations as a new file | `Ctrl/⌘ + Shift + S` |
| Close current tab | `Ctrl/⌘ + W` |
| Exit | `Ctrl/⌘ + Q` |
| Find in document | `Ctrl/⌘ + F` |
| Find next | `F3` |
| Find previous | `Shift + F3` |
| Copy selected text | `Ctrl/⌘ + C` |
| Undo annotation | `Ctrl/⌘ + Z` |
| Toggle sidebar | `F4` |
| Zoom in | `Ctrl/⌘ + =` |
| Zoom out | `Ctrl/⌘ + -` |
| Actual size (100%) | `Ctrl/⌘ + 0` |
| Fit width | `Ctrl/⌘ + 1` |

## Using annotations

1. Open a PDF.
2. Select an annotation tool from the toolbar: yellow highlight, green highlight, underline, or text.
3. For highlight and underline tools, select the relevant text on the page. For the text tool, click the location where the note should be inserted and enter the text.
4. Use **Edit → Undo Annotation** to undo the most recent mark.
5. Choose **File → Save As…** to export a new PDF containing the annotations.

The Select tool is used for selecting and copying text. Annotation changes are not written to the source PDF until the Save As export is completed.

### Main components

- **`CadabraApp`** — application entry point; builds the main window, menus, toolbars, document tabs, file-opening flow, and save workflow.
- **`pdf/PdfModel`** — wraps the PDFBox document and provides asynchronous page rendering, text extraction, and outline loading. PDF document operations are serialized on a dedicated executor because PDFBox documents are not thread-safe.
- **`pdf/PageText` and `pdf/PageTextExtractor`** — extract text and retain page-position information used for selection and search highlighting.
- **`pdf/AnnotationStore` and `pdf/Mark`** — represent and manage in-memory annotations, including undo and unsaved-change tracking.
- **`pdf/PdfExporter`** — writes the annotations into an exported PDF copy.
- **`ui/PdfViewer`** — displays PDF pages and handles page navigation, zoom, selection, search matches, and annotation interactions.
- **`ui/DocumentView`** — composes the viewer with document-specific navigation panes and search UI.
- **`ui/ThumbnailPane` and `ui/OutlinePane`** — provide page-thumbnail navigation and PDF outline navigation.
- **`RecentFiles`** — stores the recently opened file list using Java Preferences.
- **`ThemeManager`, `SystemTheme`, and `WindowTheme`** — manage light/dark/system appearance and the Windows title-bar integration.

## Current limitations

- Text notes use PDFBox's built-in Helvetica fonts. The application currently restricts note text to characters supported by those standard fonts (Latin characters); unsupported characters are rejected by the note dialog.
- Text search and text selection depend on extractable text in the PDF. Scanned pages that contain only images do not provide searchable text through the current implementation; OCR is not included.
- Saving annotations creates a **new PDF file**. The currently opened source PDF is not overwritten by the Save As workflow.
- The native title-bar theme integration is Windows-specific. On other operating systems, the application UI theme still works, while the title bar follows the operating system's behavior.

## Configuration and user preferences

Cadabra uses Java's Preferences API to persist settings such as the selected theme, the last-used directory, and recently opened files. These settings are stored per user by the Java runtime rather than in the project directory.

## Contributing

Contributions, bug reports, and suggestions are welcome. If you plan to make a change, please describe the issue or improvement and include steps to reproduce any bug you report.

## License

None.
