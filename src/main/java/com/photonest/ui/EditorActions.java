package com.photonest.ui;

import com.photonest.core.AdjustmentLayer;
import com.photonest.core.Document;
import com.photonest.core.Guide;
import com.photonest.core.Layer;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.core.TextLayer;
import com.photonest.core.TextSpec;
import com.photonest.engine.AffineTransformer;
import com.photonest.engine.Compositor;
import com.photonest.engine.TextRasterizer;
import com.photonest.filter.FilterRegistry;
import com.photonest.history.DocumentStateEdit;
import com.photonest.history.History;
import com.photonest.history.LayerPropertyEdit;
import com.photonest.history.LayerStructureEdit;
import com.photonest.history.SelectionEdit;
import com.photonest.io.AutosaveService;
import com.photonest.io.ImageExporter;
import com.photonest.io.ImageReader;
import com.photonest.io.ProjectReader;
import com.photonest.io.ProjectWriter;
import com.photonest.selection.SelectionOps;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.tool.CropTool;
import com.photonest.tool.FreeTransformTool;
import com.photonest.tool.HandTool;
import com.photonest.tool.Tool;
import com.photonest.tool.ToolRegistry;
import com.photonest.ui.canvas.CanvasView;
import com.photonest.ui.dialog.CanvasSizeDialog;
import com.photonest.ui.dialog.ExportDialog;
import com.photonest.ui.dialog.FillDialog;
import com.photonest.ui.dialog.ImageSizeDialog;
import com.photonest.ui.dialog.NewDocumentDialog;
import com.photonest.ui.dialog.SelectionModifyDialog;
import com.photonest.ui.panel.LayersPanel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javafx.stage.Window;

/**
 * Coordinates Phase 1 document, async file I/O, layer, view, and tab-closing workflows
 * between the UI controls, {@link EditorContext}, {@link com.photonest.session.TaskRunner}, and {@code io}.
 */
public final class EditorActions {

    public enum UnsavedDecision {
        SAVE,
        DONT_SAVE,
        CANCEL
    }

    /** Abstraction over modal dialogs/choosers so UI flows remain cleanly testable. */
    public interface UiPrompter {
        Optional<NewDocumentDialog.Result> promptNewDocument(Window owner);

        List<Path> chooseOpenImages(Window owner, Path initialDirectory, boolean allowMultiple);

        Optional<ExportDialog.Result> promptExport(
                Window owner,
                String defaultBaseName,
                Path initialDirectory,
                Path preselectedFile,
                ImageExporter.Format initialFormat,
                boolean saveNoticeVisible);

        UnsavedDecision promptUnsavedChanges(Window owner, String documentTitle);

        void showError(Window owner, String title, String header, String message);

        void showAbout(Window owner);

        default Optional<ImageSizeDialog.Result> promptImageSize(
                Window owner, int currentWidth, int currentHeight) {
            return Optional.empty();
        }

        default Optional<CanvasSizeDialog.Result> promptCanvasSize(
                Window owner,
                int currentWidth,
                int currentHeight,
                int foregroundArgb,
                int backgroundArgb) {
            return Optional.empty();
        }

        default Optional<Double> promptSelectionModify(Window owner, SelectionModifyDialog.Mode mode) {
            return Optional.empty();
        }

        default Optional<FillDialog.Result> promptFill(
                Window owner, int foregroundArgb, int backgroundArgb) {
            return Optional.empty();
        }

        default <P> Optional<P> promptFilter(Window owner, FilterPreviewSession<P> session) {
            return Optional.empty();
        }

        default boolean supportsProjectSave() {
            return false;
        }

        default Optional<Path> promptSaveProject(
                Window owner, String defaultBaseName, Path initialDirectory) {
            return Optional.empty();
        }

        default boolean promptRecovery(Window owner, List<AutosaveService.RecoveryEntry> entries) {
            return false;
        }

        default Optional<TextSpec> promptText(Window owner, TextSpec initial) {
            return Optional.empty();
        }

        default Optional<Guide> promptAddGuide(Window owner, int docWidth, int docHeight) {
            return Optional.empty();
        }

        default void showShortcuts(Window owner) {}
    }

    private static final double DEFAULT_JPG_QUALITY = 0.90;

    private final EditorContext context;
    private final HandTool handTool;
    private final LayersPanel layersPanel;
    private final Supplier<Window> ownerSupplier;
    private final Function<DocumentSession, CanvasView> canvasLookup;
    private final Consumer<DocumentSession> closeSessionCallback;
    private final Runnable closeWindowCallback;
    private final UiPrompter prompter;
    private final ClipboardOperations clipboardOps = new ClipboardOperations();
    private final FilterCoordinator filterCoordinator;

    private Path lastDirectory;
    private Runnable onActionCompleted;
    private AutosaveCoordinator autosaveCoordinator;

    public EditorActions(
            EditorContext context,
            HandTool handTool,
            LayersPanel layersPanel,
            Supplier<Window> ownerSupplier,
            Function<DocumentSession, CanvasView> canvasLookup,
            Consumer<DocumentSession> closeSessionCallback,
            Runnable closeWindowCallback,
            UiPrompter prompter) {
        this.context = Objects.requireNonNull(context, "context");
        this.handTool = Objects.requireNonNull(handTool, "handTool");
        this.layersPanel = Objects.requireNonNull(layersPanel, "layersPanel");
        this.ownerSupplier = Objects.requireNonNull(ownerSupplier, "ownerSupplier");
        this.canvasLookup = Objects.requireNonNull(canvasLookup, "canvasLookup");
        this.closeSessionCallback = Objects.requireNonNull(closeSessionCallback, "closeSessionCallback");
        this.closeWindowCallback = Objects.requireNonNull(closeWindowCallback, "closeWindowCallback");
        this.prompter = Objects.requireNonNullElseGet(prompter, DefaultUiPrompter::new);
        this.filterCoordinator = new FilterCoordinator(
                this.context,
                this.ownerSupplier,
                this.canvasLookup,
                this.prompter,
                this::notifyActionCompleted);
    }

    public void setOnActionCompleted(Runnable onActionCompleted) {
        this.onActionCompleted = onActionCompleted;
    }

    public void setAutosaveCoordinator(AutosaveCoordinator autosaveCoordinator) {
        this.autosaveCoordinator = autosaveCoordinator;
    }

    public EditorContext context() {
        return context;
    }

    public HandTool handTool() {
        return handTool;
    }

    ClipboardOperations clipboardOperations() {
        return clipboardOps;
    }

    public void newDocument() {
        prompter.promptNewDocument(owner()).ifPresent(result -> {
            Document doc = result.createDocument();
            context.addAndActivateSession(
                    createSession(doc, new History(doc), context.nextUntitledName(), null, false));
            context.setStatusMessage("");
            notifyActionCompleted();
        });
    }

    public void openImage() {
        for (Path path : prompter.chooseOpenImages(owner(), resolveInitialDirectory(null), true)) {
            openFile(path);
        }
    }

    public void openFile(Path path) {
        if (path == null) {
            return;
        }
        Path normalized = path.toAbsolutePath().normalize();
        rememberDirectory(normalized);
        String name = normalized.getFileName() != null ? normalized.getFileName().toString() : normalized.toString();

        if (isProjectFile(normalized)) {
            context.taskRunner().run(
                    "Opening " + name,
                    (token, progress) -> {
                        progress.update(-1.0, "Reading " + name + "...");
                        return ProjectReader.read(normalized, context.filterRegistry(), token);
                    },
                    doc -> {
                        context.addAndActivateSession(createSession(doc, new History(doc), name, normalized, true));
                        context.addRecentFile(normalized);
                        context.setStatusMessage("Opened " + name);
                        notifyActionCompleted();
                    },
                    error -> reportTaskError("Could Not Open Project", "Failed to open \"" + name + "\".", error));
            return;
        }

        context.taskRunner().run(
                "Opening " + name,
                (token, progress) -> {
                    progress.update(-1.0, "Reading " + name + "...");
                    return ImageReader.read(normalized, token);
                },
                decoded -> {
                    Document doc = new Document(decoded.width(), decoded.height());
                    RasterLayer layer = new RasterLayer("Background", decoded);
                    doc.addLayer(0, layer);
                    doc.setActiveLayerId(layer.id());

                    context.addAndActivateSession(createSession(doc, new History(doc), name, normalized, false));
                    context.addRecentFile(normalized);
                    if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".psd")) {
                        context.setStatusMessage("Opened " + name + " (flattened PSD as one raster layer)");
                    } else {
                        context.setStatusMessage("Opened " + name);
                    }
                    notifyActionCompleted();
                },
                error -> reportTaskError("Could Not Open Image", "Failed to open \"" + name + "\".", error));
    }

    public void openAsLayer() {
        DocumentSession targetSession = context.activeSession();
        if (targetSession == null) {
            context.setStatusMessage("Open or create a document first.");
            return;
        }
        List<Path> files = prompter.chooseOpenImages(owner(), resolveInitialDirectory(targetSession), false);
        if (!files.isEmpty()) {
            openFileAsLayer(files.get(0), targetSession);
        }
    }

    public void openFileAsLayer(Path path, DocumentSession targetSession) {
        if (path == null || targetSession == null) {
            return;
        }
        Path normalized = path.toAbsolutePath().normalize();
        rememberDirectory(normalized);
        String name = normalized.getFileName() != null ? normalized.getFileName().toString() : normalized.toString();

        context.taskRunner().run(
                "Importing layer " + name,
                (token, progress) -> {
                    progress.update(-1.0, "Reading " + name + "...");
                    return ImageReader.read(normalized, token);
                },
                decoded -> {
                    if (!context.sessions().contains(targetSession)) {
                        return;
                    }
                    Document doc = targetSession.document();
                    int activeIdx = doc.indexOfLayer(doc.activeLayerId());
                    int insertIdx = activeIdx >= 0 ? activeIdx + 1 : doc.layerCount();
                    RasterLayer layer = new RasterLayer(stripExtension(name), decoded, 0, 0);
                    targetSession.history().execute(LayerStructureEdit.addLayer(insertIdx, layer, doc.activeLayerId()));
                    context.addRecentFile(normalized);
                    context.setStatusMessage("Added layer \"" + layer.name() + "\"");
                    notifyActionCompleted();
                },
                error -> reportTaskError("Could Not Open as Layer", "Failed to import \"" + name + "\".", error));
    }

    public void save() {
        DocumentSession session = context.activeSession();
        if (session != null) {
            cancelActiveCanvasGesture(session);
            saveSession(session, null);
        }
    }

    public void saveAs() {
        DocumentSession session = context.activeSession();
        if (session != null) {
            cancelActiveCanvasGesture(session);
            if (prompter.supportsProjectSave()) {
                promptAndSaveProject(session, null);
            } else {
                promptAndExport(session, true, true, null);
            }
        }
    }

    public void exportImage() {
        DocumentSession session = context.activeSession();
        if (session != null) {
            cancelActiveCanvasGesture(session);
            promptAndExport(session, false, false, null);
        }
    }

    public void requestCloseTab(DocumentSession session) {
        if (session == null) {
            return;
        }
        if (!session.isDirty()) {
            closeSessionCallback.accept(session);
            notifyActionCompleted();
            return;
        }

        context.setActiveSession(session);
        UnsavedDecision decision = prompter.promptUnsavedChanges(owner(), session.title());
        switch (decision) {
            case CANCEL -> {
                // Keep tab open.
            }
            case DONT_SAVE -> {
                closeSessionCallback.accept(session);
                notifyActionCompleted();
            }
            case SAVE -> saveSession(session, () -> {
                if (!session.isDirty()) {
                    closeSessionCallback.accept(session);
                    notifyActionCompleted();
                }
            });
        }
    }

    /**
     * Prompts for any dirty open documents before closing all tabs.
     *
     * @return {@code true} if all tabs closed synchronously; {@code false} if cancelled or saving asynchronously
     */
    public boolean confirmCloseAllTabs() {
        return continueClosingAllTabs(false);
    }

    public void exitApplication() {
        if (continueClosingAllTabs(true)) {
            closeWindowCallback.run();
        }
    }

    public void undo() {
        DocumentSession session = context.activeSession();
        if (session != null && session.canUndo()) {
            cancelActiveCanvasGesture(session);
            session.history().undo();
            context.setStatusMessage("");
            notifyActionCompleted();
        }
    }

    public void redo() {
        DocumentSession session = context.activeSession();
        if (session != null && session.canRedo()) {
            cancelActiveCanvasGesture(session);
            session.history().redo();
            context.setStatusMessage("");
            notifyActionCompleted();
        }
    }

    public void newLayer() {
        cancelActiveCanvasGesture(context.activeSession());
        layersPanel.addNewLayer();
    }

    public void duplicateLayer() {
        cancelActiveCanvasGesture(context.activeSession());
        layersPanel.duplicateActiveLayer();
    }

    public void deleteLayer() {
        cancelActiveCanvasGesture(context.activeSession());
        layersPanel.deleteActiveLayer();
    }

    public void renameLayer() {
        layersPanel.beginRenameActiveLayer();
    }

    public void mergeDown() {
        cancelActiveCanvasGesture(context.activeSession());
        layersPanel.mergeDownActiveLayer();
    }

    public void newGroup() {
        cancelActiveCanvasGesture(context.activeSession());
        layersPanel.addNewGroup();
    }

    public void groupLayers() {
        cancelActiveCanvasGesture(context.activeSession());
        layersPanel.groupActiveLayer();
    }

    public void ungroupLayers() {
        cancelActiveCanvasGesture(context.activeSession());
        layersPanel.ungroupActiveLayer();
    }

    public void toggleClippingMask() {
        cancelActiveCanvasGesture(context.activeSession());
        layersPanel.toggleClippingMask();
    }

    public void addLayerMask() {
        cancelActiveCanvasGesture(context.activeSession());
        layersPanel.attachMask();
    }

    public void toggleMaskEnabled() {
        cancelActiveCanvasGesture(context.activeSession());
        layersPanel.toggleMaskEnabled();
    }

    public void applyLayerMask() {
        cancelActiveCanvasGesture(context.activeSession());
        layersPanel.applyMask();
    }

    public void deleteLayerMask() {
        cancelActiveCanvasGesture(context.activeSession());
        layersPanel.removeMask();
    }

    public <P> void createAdjustmentLayer(FilterRegistry.Entry<P> entry) {
        filterCoordinator.createAdjustmentLayer(entry);
    }

    public void editAdjustmentLayer(AdjustmentLayer adjLayer) {
        filterCoordinator.editAdjustmentLayer(adjLayer);
    }

    public void editActiveTextLayer() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("No open document.");
            return;
        }
        Layer active = session.document().activeLayer().orElse(null);
        if (active instanceof TextLayer textLayer) {
            editTextLayer(textLayer);
        } else {
            context.setStatusMessage("Select a text layer to edit.");
        }
    }

    public void editTextLayer(TextLayer textLayer) {
        DocumentSession session = context.activeSession();
        if (session == null || textLayer == null) {
            return;
        }
        if (textLayer.locked()) {
            context.setStatusMessage("Cannot edit a locked text layer. Unlock it first.");
            return;
        }
        cancelActiveCanvasGesture(session);
        Optional<TextSpec> result = prompter.promptText(ownerSupplier.get(), textLayer.spec());
        if (result.isEmpty()) {
            return;
        }
        TextSpec updated = result.get();
        if (updated.text().isBlank() || updated.equals(textLayer.spec())) {
            return;
        }
        PixelImage newRaster = TextRasterizer.rasterize(updated);
        int ox = textLayer.offsetX();
        int oy = textLayer.offsetY();
        session.history().execute(LayerPropertyEdit.textSpec(
                textLayer.id(),
                textLayer.spec(),
                textLayer.cachedRaster(),
                ox,
                oy,
                updated,
                newRaster,
                ox,
                oy));
        context.setStatusMessage("Updated text layer \"" + textLayer.name() + "\"");
        notifyActionCompleted();
    }

    public void flattenImage() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("No open document.");
            return;
        }
        Document doc = session.document();
        if (doc.layerCount() == 0) {
            context.setStatusMessage("No layers to flatten.");
            return;
        }
        cancelActiveCanvasGesture(session);
        PixelImage flattened = new Compositor().compositeFull(doc);
        session.history().execute(DocumentStateEdit.flatten(doc, flattened));
        context.setStatusMessage("Flattened image");
        notifyActionCompleted();
    }

    public void cut() {
        DocumentSession session = context.activeSession();
        cancelActiveCanvasGesture(session);
        if (clipboardOps.cut(context, session)) {
            notifyActionCompleted();
        }
    }

    public void copy() {
        DocumentSession session = context.activeSession();
        cancelActiveCanvasGesture(session);
        if (clipboardOps.copy(context, session)) {
            notifyActionCompleted();
        }
    }

    public void paste() {
        DocumentSession session = context.activeSession();
        cancelActiveCanvasGesture(session);
        if (clipboardOps.paste(context, session)) {
            notifyActionCompleted();
        }
    }

    public void clearSelection() {
        DocumentSession session = context.activeSession();
        cancelActiveCanvasGesture(session);
        if (clipboardOps.clear(context, session)) {
            notifyActionCompleted();
        }
    }

    public void fillSelection() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("Open a document before filling.");
            return;
        }
        Document doc = session.document();
        if (ClipboardOperations.validateEditableTarget(context, doc, "fill") == null) {
            return;
        }
        Selection sel = doc.selection();
        if (sel != null && sel.isEmpty()) {
            context.setStatusMessage("Selection is empty.");
            return;
        }
        cancelActiveCanvasGesture(session);
        prompter.promptFill(owner(), context.foregroundArgb(), context.backgroundArgb())
                .ifPresent(result -> {
                    if (clipboardOps.fill(context, session, result.fillArgb(), result.opacity())) {
                        notifyActionCompleted();
                    }
                });
    }

    public void selectAll() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("No open document.");
            return;
        }
        Document doc = session.document();
        Selection before = doc.selection();
        Selection after = SelectionOps.selectAll(doc.width(), doc.height());
        if (!Objects.equals(before, after)) {
            session.history().execute(new SelectionEdit("Select All", before, after));
        }
        context.setStatusMessage("");
        notifyActionCompleted();
    }

    public void deselect() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("No open document.");
            return;
        }
        Document doc = session.document();
        Selection before = doc.selection();
        if (before == null) {
            context.setStatusMessage("No active selection.");
            return;
        }
        session.history().execute(new SelectionEdit("Deselect", before, null));
        context.setStatusMessage("");
        notifyActionCompleted();
    }

    public void invertSelection() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("No open document.");
            return;
        }
        Document doc = session.document();
        Selection before = doc.selection();
        if (before == null) {
            context.setStatusMessage("Make a selection before inverting.");
            return;
        }
        Selection after = SelectionOps.invert(before, doc.width(), doc.height());
        if (!Objects.equals(before, after)) {
            session.history().execute(new SelectionEdit("Invert Selection", before, after));
        }
        context.setStatusMessage(after.isEmpty() ? "No pixels selected." : "");
        notifyActionCompleted();
    }

    public void modifySelection(SelectionModifyDialog.Mode mode) {
        Objects.requireNonNull(mode, "mode");
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("No open document.");
            return;
        }
        Document doc = session.document();
        Selection before = doc.selection();
        if (before == null || before.isEmpty()) {
            context.setStatusMessage("Make a selection first.");
            return;
        }
        prompter.promptSelectionModify(owner(), mode).ifPresent(radius -> {
            Document snapshot = doc.snapshot();
            Selection snapshotSelection = snapshot.selection();
            long snapshotRevision = snapshot.revision();
            String label = switch (mode) {
                case FEATHER -> "Feather Selection";
                case EXPAND -> "Expand Selection";
                case CONTRACT -> "Contract Selection";
            };
            context.taskRunner().run(
                    label,
                    (token, progress) -> {
                        progress.update(-1.0, label + "...");
                        return switch (mode) {
                            case FEATHER -> SelectionOps.feather(snapshotSelection, radius, token);
                            case EXPAND -> SelectionOps.expand(
                                    snapshotSelection, Math.max(1, (int) Math.round(radius)), token);
                            case CONTRACT -> SelectionOps.contract(
                                    snapshotSelection, Math.max(1, (int) Math.round(radius)), token);
                        };
                    },
                    after -> {
                        if (!context.sessions().contains(session)) {
                            return;
                        }
                        if (session.document().revision() != snapshotRevision) {
                            context.setStatusMessage(label + " discarded because document changed.");
                            return;
                        }
                        if (!Objects.equals(before, after)) {
                            session.history().execute(new SelectionEdit(label, before, after));
                        }
                        context.setStatusMessage(after != null && after.isEmpty() ? "No pixels selected." : "");
                        notifyActionCompleted();
                    },
                    error -> reportTaskError(
                            "Could Not Modify Selection", "Failed to apply " + label.toLowerCase() + ".", error));
        });
    }

    public void imageSize() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("No open document.");
            return;
        }
        cancelActiveCanvasGesture(session);
        Document doc = session.document();
        prompter.promptImageSize(owner(), doc.width(), doc.height()).ifPresent(result -> {
            if (result.width() == doc.width() && result.height() == doc.height()) {
                context.setStatusMessage("Image dimensions unchanged.");
                return;
            }
            Document snapshot = doc.snapshot();
            long snapshotRevision = doc.revision();
            int targetW = result.width();
            int targetH = result.height();
            context.taskRunner().run(
                    "Resizing image (" + targetW + "x" + targetH + ")",
                    (token, progress) -> {
                        progress.update(-1.0, "Resampling layers to " + targetW + "x" + targetH + "...");
                        return DocumentStateEdit.computeImageResize(
                                snapshot, targetW, targetH, result.method(), token);
                    },
                    transformed -> {
                        if (!context.sessions().contains(session)) {
                            return;
                        }
                        if (session.document().revision() != snapshotRevision) {
                            context.setStatusMessage("Image resize discarded because document changed.");
                            return;
                        }
                        session.history().execute(DocumentStateEdit.replaceDocumentState(
                                "Image Size",
                                session.document(),
                                transformed.width(),
                                transformed.height(),
                                transformed.layers(),
                                transformed.activeLayerId(),
                                transformed.selection()));
                        context.setStatusMessage("Resized image to " + targetW + " × " + targetH);
                        notifyActionCompleted();
                    },
                    error -> reportTaskError("Could Not Resize Image", "Failed to resize image.", error));
        });
    }

    public void canvasSize() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("No open document.");
            return;
        }
        cancelActiveCanvasGesture(session);
        Document doc = session.document();
        prompter.promptCanvasSize(
                        owner(),
                        doc.width(),
                        doc.height(),
                        context.foregroundArgb(),
                        context.backgroundArgb())
                .ifPresent(result -> {
                    if (result.width() == doc.width()
                            && result.height() == doc.height()
                            && result.anchorX() == 0
                            && result.anchorY() == 0) {
                        context.setStatusMessage("Canvas dimensions unchanged.");
                        return;
                    }
                    session.history().execute(DocumentStateEdit.resizeCanvas(
                            doc,
                            result.width(),
                            result.height(),
                            result.anchorX(),
                            result.anchorY(),
                            result.fillArgb()));
                    context.setStatusMessage("Resized canvas to " + result.width() + " × " + result.height());
                    notifyActionCompleted();
                });
    }

    public void crop() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("No open document.");
            return;
        }
        CropTool cropTool = findTool(CropTool.ID, CropTool.class);
        CanvasView canvas = canvasLookup.apply(session);
        if (cropTool != null && cropTool.hasCropRect() && canvas != null) {
            if (cropTool.commit(canvas.toolContext())) {
                canvas.requestOverlayRedraw();
                context.setStatusMessage("Cropped document");
                notifyActionCompleted();
            }
            return;
        }
        cancelActiveCanvasGesture(session);
        Document doc = session.document();
        Selection sel = doc.selection();
        if (sel != null && !sel.isEmpty()) {
            Rect cropRect = sel.bounds().intersect(doc.bounds());
            if (!cropRect.isEmpty()) {
                session.history().execute(DocumentStateEdit.crop(doc, cropRect));
                context.setStatusMessage("Cropped to selection (" + cropRect.width() + " × " + cropRect.height() + ")");
                notifyActionCompleted();
                return;
            }
        }
        context.setStatusMessage("Drag a crop region with Crop (C) or make a selection first.");
    }

    public void commitCrop() {
        DocumentSession session = context.activeSession();
        CropTool cropTool = findTool(CropTool.ID, CropTool.class);
        CanvasView canvas = session != null ? canvasLookup.apply(session) : null;
        if (cropTool != null && cropTool.hasCropRect() && canvas != null) {
            if (cropTool.commit(canvas.toolContext())) {
                canvas.requestOverlayRedraw();
                context.setStatusMessage("Cropped document");
                notifyActionCompleted();
            }
        }
    }

    public void cancelCrop() {
        DocumentSession session = context.activeSession();
        CropTool cropTool = findTool(CropTool.ID, CropTool.class);
        CanvasView canvas = session != null ? canvasLookup.apply(session) : null;
        if (cropTool != null && cropTool.hasCropRect() && canvas != null) {
            cropTool.cancel(canvas.toolContext());
            canvas.requestOverlayRedraw();
            notifyActionCompleted();
        }
    }

    public void transformDocumentOrtho(String label, AffineTransformer.OrthoTransform op) {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(op, "op");
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("No open document.");
            return;
        }
        cancelActiveCanvasGesture(session);
        session.history().execute(DocumentStateEdit.transformOrtho(label, session.document(), op));
        context.setStatusMessage(label);
        notifyActionCompleted();
    }

    public void freeTransform() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("No open document.");
            return;
        }
        FreeTransformTool ft = findTool(FreeTransformTool.ID, FreeTransformTool.class);
        if (ft == null) {
            return;
        }
        selectTool(ft);
        CanvasView canvas = canvasLookup.apply(session);
        if (canvas != null) {
            canvas.requestFocus();
        }
    }

    public void commitFreeTransform() {
        DocumentSession session = context.activeSession();
        FreeTransformTool ft = findTool(FreeTransformTool.ID, FreeTransformTool.class);
        CanvasView canvas = session != null ? canvasLookup.apply(session) : null;
        if (ft != null && ft.isEditing() && canvas != null) {
            if (ft.commit(canvas.toolContext())) {
                canvas.requestOverlayRedraw();
                context.setStatusMessage("");
                notifyActionCompleted();
            }
        }
    }

    public void cancelFreeTransform() {
        DocumentSession session = context.activeSession();
        FreeTransformTool ft = findTool(FreeTransformTool.ID, FreeTransformTool.class);
        CanvasView canvas = session != null ? canvasLookup.apply(session) : null;
        if (ft != null && ft.isEditing() && canvas != null) {
            ft.cancel(canvas.toolContext());
            canvas.requestOverlayRedraw();
            context.setStatusMessage("");
            notifyActionCompleted();
        }
    }

    public void centerActiveLayer() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("No open document.");
            return;
        }
        Document doc = session.document();
        Layer active = doc.activeLayer().orElse(null);
        if (active instanceof TextLayer textLayer) {
            if (!textLayer.visible()) {
                context.setStatusMessage("Cannot move a hidden layer.");
                return;
            }
            if (textLayer.locked()) {
                context.setStatusMessage("Cannot move a locked layer. Unlock it first.");
                return;
            }
            int targetX = (doc.width() - textLayer.cachedRaster().width()) / 2;
            int targetY = (doc.height() - textLayer.cachedRaster().height()) / 2;
            if (targetX != textLayer.offsetX() || targetY != textLayer.offsetY()) {
                session.history().execute(LayerPropertyEdit.offset(
                        textLayer.id(), textLayer.offsetX(), textLayer.offsetY(), targetX, targetY));
                context.setStatusMessage("Centered layer \"" + textLayer.name() + "\"");
                notifyActionCompleted();
            }
            return;
        }
        RasterLayer raster = ClipboardOperations.validateEditableTarget(context, doc, "move");
        if (raster == null) {
            return;
        }
        int targetX = (doc.width() - raster.pixels().width()) / 2;
        int targetY = (doc.height() - raster.pixels().height()) / 2;
        if (targetX != raster.offsetX() || targetY != raster.offsetY()) {
            session.history().execute(
                    LayerPropertyEdit.offset(raster.id(), raster.offsetX(), raster.offsetY(), targetX, targetY));
            context.setStatusMessage("Centered layer \"" + raster.name() + "\"");
            notifyActionCompleted();
        }
    }

    public void toggleLayerVisibility() {
        layersPanel.toggleActiveLayerVisibility();
    }

    public void toggleLayerLock() {
        layersPanel.toggleActiveLayerLock();
    }

    public void zoomIn() {
        runOnActiveCanvas(CanvasView::zoomIn);
    }

    public void zoomOut() {
        runOnActiveCanvas(CanvasView::zoomOut);
    }

    public void zoomFit() {
        runOnActiveCanvas(CanvasView::fitToViewport);
    }

    public void zoomActualSize() {
        runOnActiveCanvas(CanvasView::zoomActualSize);
    }

    public void zoomTo(double targetZoom) {
        runOnActiveCanvas(view -> view.zoomTo(targetZoom));
    }

    public void selectTool(Tool tool) {
        if (tool == null) {
            return;
        }
        DocumentSession session = context.activeSession();
        if (context.activeTool() != tool) {
            cancelActiveCanvasGesture(session);
        }
        context.setStatusMessage("");
        context.setActiveTool(tool);
        if (tool instanceof FreeTransformTool ft) {
            CanvasView canvas = session != null ? canvasLookup.apply(session) : null;
            if (canvas != null && !ft.isEditing()) {
                ft.begin(canvas.toolContext());
                canvas.requestOverlayRedraw();
            }
        }
        notifyActionCompleted();
    }

    public <T extends Tool> T findTool(String toolId, Class<T> type) {
        return context.toolRegistry()
                .findById(toolId)
                .map(ToolRegistry.Entry::tool)
                .filter(type::isInstance)
                .map(type::cast)
                .orElse(null);
    }

    public boolean selectToolById(String toolId) {
        Optional<ToolRegistry.Entry> entry = context.toolRegistry().findById(toolId);
        if (entry.isEmpty()) {
            return false;
        }
        selectTool(entry.get().tool());
        return true;
    }

    public boolean selectToolByShortcut(String shortcutKey) {
        Optional<ToolRegistry.Entry> entry = context.toolRegistry().findByShortcut(shortcutKey);
        if (entry.isEmpty()) {
            return false;
        }
        selectTool(entry.get().tool());
        return true;
    }

    public void selectHandTool() {
        Tool target = context.toolRegistry()
                .findById(HandTool.ID)
                .map(ToolRegistry.Entry::tool)
                .orElse(handTool);
        selectTool(target);
    }

    public void stepBrushSize(boolean increase) {
        context.toolOptions().stepBrushSize(increase);
        notifyActionCompleted();
    }

    public void swapColors() {
        context.swapColors();
        notifyActionCompleted();
    }

    public void resetColors() {
        context.resetColors();
        notifyActionCompleted();
    }

    public void toggleDarkTheme() {
        setDarkTheme(!context.isDarkTheme());
    }

    public void setDarkTheme(boolean dark) {
        context.setDarkTheme(dark);
        notifyActionCompleted();
    }

    public void toggleRulers() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            return;
        }
        boolean next = !session.isShowRulers();
        session.setShowRulers(next);
        context.setDefaultShowRulers(next);
        notifyActionCompleted();
    }

    public void toggleGrid() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            return;
        }
        boolean next = !session.isShowGrid();
        session.setShowGrid(next);
        context.setDefaultShowGrid(next);
        notifyActionCompleted();
    }

    public void toggleGuides() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            return;
        }
        session.setShowGuides(!session.isShowGuides());
        notifyActionCompleted();
    }

    public void toggleSnapToGrid() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            return;
        }
        boolean next = !session.isSnapToGrid();
        session.setSnapToGrid(next);
        context.setDefaultSnapToGrid(next);
        notifyActionCompleted();
    }

    public void toggleSnapToGuides() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            return;
        }
        boolean next = !session.isSnapToGuides();
        session.setSnapToGuides(next);
        context.setDefaultSnapToGuides(next);
        notifyActionCompleted();
    }

    public void addGuide() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            return;
        }
        Document doc = session.document();
        prompter.promptAddGuide(owner(), doc.width(), doc.height()).ifPresent(guide -> {
            session.history().execute(com.photonest.history.GuidesEdit.addGuide(doc, guide));
            if (!session.isShowGuides()) {
                session.setShowGuides(true);
            }
            notifyActionCompleted();
        });
    }

    public void clearGuides() {
        DocumentSession session = context.activeSession();
        if (session == null || session.document().guides().isEmpty()) {
            return;
        }
        session.history().execute(com.photonest.history.GuidesEdit.clearGuides(session.document()));
        notifyActionCompleted();
    }

    public void showShortcuts() {
        prompter.showShortcuts(owner());
    }

    public void editLayerStyle() {
        DocumentSession session = context.activeSession();
        if (session == null) {
            return;
        }
        Document doc = session.document();
        com.photonest.core.Layer active = doc.activeLayer().orElse(null);
        if (!(active instanceof RasterLayer) && !(active instanceof TextLayer)) {
            context.setStatusMessage("Layer styles apply to raster or text layers.");
            return;
        }
        if (active.locked()) {
            context.setStatusMessage("Layer is locked.");
            return;
        }
        com.photonest.core.LayerStyle originalStyle = active.style();
        java.util.Optional<com.photonest.core.LayerStyle> result = com.photonest.ui.dialog.LayerStyleDialog.prompt(
                owner(),
                originalStyle,
                preview -> {
                    active.setStyle(preview);
                    doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
                });
        active.setStyle(originalStyle);
        doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
        result.ifPresent(updated -> {
            if (!updated.equals(originalStyle)) {
                session.history().execute(LayerPropertyEdit.style(active.id(), originalStyle, updated));
                notifyActionCompleted();
            }
        });
    }

    private DocumentSession createSession(
            Document doc, History history, String title, Path filePath, boolean projectFile) {
        DocumentSession session = new DocumentSession(doc, history, title, filePath, projectFile);
        session.setShowRulers(context.isDefaultShowRulers());
        session.setShowGrid(context.isDefaultShowGrid());
        session.setSnapToGrid(context.isDefaultSnapToGrid());
        session.setSnapToGuides(context.isDefaultSnapToGuides());
        return session;
    }

    public <P> void applyFilter(FilterRegistry.Entry<P> entry) {
        filterCoordinator.applyFilter(entry);
    }

    public boolean applyFilterById(String filterId) {
        Optional<FilterRegistry.Entry<?>> entry = context.filterRegistry().findById(filterId);
        if (entry.isEmpty()) {
            return false;
        }
        filterCoordinator.applyFilter(entry.get());
        return true;
    }

    public void showAbout() {
        prompter.showAbout(owner());
    }

    private void cancelActiveCanvasGesture(DocumentSession session) {
        CanvasView view = session != null ? canvasLookup.apply(session) : null;
        if (view != null) {
            view.cancelActiveGesture();
        }
    }

    private void runOnActiveCanvas(Consumer<CanvasView> action) {
        DocumentSession session = context.activeSession();
        CanvasView view = session != null ? canvasLookup.apply(session) : null;
        if (view != null) {
            action.accept(view);
            notifyActionCompleted();
        }
    }

    private boolean continueClosingAllTabs(boolean closeWindowOnCompletion) {
        // Prompt dirty tabs first so Cancel leaves clean tabs untouched.
        for (DocumentSession session : List.copyOf(context.sessions())) {
            if (!context.sessions().contains(session) || !session.isDirty()) {
                continue;
            }
            context.setActiveSession(session);
            UnsavedDecision decision = prompter.promptUnsavedChanges(owner(), session.title());
            switch (decision) {
                case CANCEL -> {
                    return false;
                }
                case DONT_SAVE -> closeSessionCallback.accept(session);
                case SAVE -> {
                    boolean started = saveSession(session, () -> {
                        if (!session.isDirty()) {
                            closeSessionCallback.accept(session);
                            notifyActionCompleted();
                            if (continueClosingAllTabs(true)) {
                                closeWindowCallback.run();
                            }
                        }
                    });
                    if (!started) {
                        return false;
                    }
                    return false;
                }
            }
        }
        for (DocumentSession session : List.copyOf(context.sessions())) {
            if (context.sessions().contains(session) && !session.isDirty()) {
                closeSessionCallback.accept(session);
            }
        }
        notifyActionCompleted();
        return !closeWindowOnCompletion || context.sessions().isEmpty();
    }

    private boolean saveSession(DocumentSession session, Runnable onSavedSuccess) {
        cancelActiveCanvasGesture(session);
        Path existing = session.filePath();
        if (existing != null && session.isProjectFile()) {
            saveProjectAsync(session, existing, onSavedSuccess);
            return true;
        }
        if (prompter.supportsProjectSave()) {
            return promptAndSaveProject(session, onSavedSuccess);
        }
        if (existing != null
                && isDirectlyExportable(existing)
                && session.document().layerCount() <= 1) {
            ImageExporter.Format format = ImageExporter.Format.fromPath(existing);
            exportSessionAsync(
                    session,
                    new ExportDialog.Result(existing, format, DEFAULT_JPG_QUALITY),
                    true,
                    true,
                    onSavedSuccess);
            return true;
        }
        return promptAndExport(session, true, true, onSavedSuccess);
    }

    private boolean promptAndSaveProject(DocumentSession session, Runnable onSavedSuccess) {
        Optional<Path> chosen = prompter.promptSaveProject(
                owner(),
                stripExtension(session.title()),
                resolveInitialDirectory(session));
        if (chosen.isEmpty()) {
            return false;
        }
        saveProjectAsync(session, chosen.get(), onSavedSuccess);
        return true;
    }

    private void saveProjectAsync(DocumentSession session, Path target, Runnable onSavedSuccess) {
        Document snapshot = session.document().snapshot();
        long snapshotRevision = snapshot.revision();
        Path file = target.toAbsolutePath().normalize();
        rememberDirectory(file);
        String fileName = file.getFileName() != null ? file.getFileName().toString() : file.toString();

        context.taskRunner().run(
                "Saving " + fileName,
                (token, progress) -> {
                    token.throwIfCancelled();
                    progress.update(0.30, "Rendering preview...");
                    PixelImage preview = AutosaveCoordinator.buildPreview(snapshot);
                    token.throwIfCancelled();
                    progress.update(0.65, "Writing " + fileName + "...");
                    ProjectWriter.write(snapshot, preview, file, token);
                    return file;
                },
                savedPath -> {
                    if (context.sessions().contains(session)) {
                        if (session.document().revision() == snapshotRevision) {
                            session.markSaved(savedPath, true);
                        } else {
                            session.setFilePath(savedPath);
                            session.setProjectFile(true);
                        }
                    }
                    if (autosaveCoordinator != null) {
                        autosaveCoordinator.clearRecovery(session);
                    }
                    context.addRecentFile(savedPath);
                    context.setStatusMessage("Saved " + fileName);
                    if (onSavedSuccess != null) {
                        onSavedSuccess.run();
                    }
                    notifyActionCompleted();
                },
                error -> reportTaskError("Could Not Save Project", "Failed to save \"" + fileName + "\".", error));
    }

    private boolean promptAndExport(
            DocumentSession session,
            boolean saveNoticeVisible,
            boolean markAsSaved,
            Runnable onSavedSuccess) {
        Path preselected = session.filePath();
        ImageExporter.Format initialFormat = preselected != null && isDirectlyExportable(preselected)
                ? ImageExporter.Format.fromPath(preselected)
                : ImageExporter.Format.PNG;

        Optional<ExportDialog.Result> choice = prompter.promptExport(
                owner(),
                session.title(),
                resolveInitialDirectory(session),
                preselected,
                initialFormat,
                saveNoticeVisible);
        if (choice.isEmpty()) {
            return false;
        }
        exportSessionAsync(session, choice.get(), saveNoticeVisible, markAsSaved, onSavedSuccess);
        return true;
    }

    private void exportSessionAsync(
            DocumentSession session,
            ExportDialog.Result target,
            boolean showFlattenedNotice,
            boolean markAsSaved,
            Runnable onSavedSuccess) {
        Document snapshot = session.document().snapshot();
        long snapshotRevision = snapshot.revision();
        Path file = target.file().toAbsolutePath().normalize();
        rememberDirectory(file);
        String fileName = file.getFileName() != null ? file.getFileName().toString() : file.toString();

        context.taskRunner().run(
                (markAsSaved ? "Saving " : "Exporting ") + fileName,
                (token, progress) -> {
                    token.throwIfCancelled();
                    progress.update(0.25, "Compositing layers...");
                    PixelImage composite = new Compositor().compositeFull(snapshot);
                    token.throwIfCancelled();
                    progress.update(0.65, "Writing " + target.format().name() + "...");
                    if (target.format() == ImageExporter.Format.PNG) {
                        ImageExporter.exportPng(composite, file, token);
                    } else {
                        ImageExporter.exportJpg(composite, file, target.jpgQuality(), token);
                    }
                    return file;
                },
                savedPath -> {
                    if (markAsSaved && context.sessions().contains(session)) {
                        if (session.document().revision() == snapshotRevision) {
                            session.markSaved(savedPath, false);
                        } else {
                            session.setFilePath(savedPath);
                            session.setProjectFile(false);
                        }
                    }
                    context.addRecentFile(savedPath);
                    context.setStatusMessage(markAsSaved && showFlattenedNotice
                            ? "Saved flattened image (layers not kept): " + fileName
                            : (markAsSaved ? "Saved " : "Exported ") + fileName);
                    if (onSavedSuccess != null) {
                        onSavedSuccess.run();
                    }
                    notifyActionCompleted();
                },
                error -> reportTaskError("Could Not Save Image", "Failed to save \"" + fileName + "\".", error));
    }

    private void reportTaskError(String title, String header, Throwable error) {
        String msg = error != null && error.getMessage() != null && !error.getMessage().isBlank()
                ? error.getMessage()
                : "An unexpected file error occurred.";
        context.setStatusMessage(msg);
        prompter.showError(owner(), title, header, msg);
    }

    private Window owner() {
        return ownerSupplier.get();
    }

    private Path resolveInitialDirectory(DocumentSession session) {
        if (session != null && session.filePath() != null) {
            Path parent = session.filePath().toAbsolutePath().getParent();
            if (parent != null && Files.isDirectory(parent)) {
                return parent;
            }
        }
        if (lastDirectory != null && Files.isDirectory(lastDirectory)) {
            return lastDirectory;
        }
        Path home = Path.of(System.getProperty("user.home", "."));
        return Files.isDirectory(home) ? home : Path.of(".");
    }

    private void rememberDirectory(Path file) {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null && Files.isDirectory(parent)) {
            lastDirectory = parent;
        }
    }

    private void notifyActionCompleted() {
        if (onActionCompleted != null) {
            onActionCompleted.run();
        }
    }

    private static boolean isProjectFile(Path path) {
        if (path == null || path.getFileName() == null) {
            return false;
        }
        return path.getFileName().toString().toLowerCase().endsWith(".pnest");
    }

    private static boolean isDirectlyExportable(Path path) {
        if (path == null || path.getFileName() == null) {
            return false;
        }
        String lower = path.getFileName().toString().toLowerCase();
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg");
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}
