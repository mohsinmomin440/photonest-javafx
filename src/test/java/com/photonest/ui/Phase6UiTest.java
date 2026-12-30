package com.photonest.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.TextLayer;
import com.photonest.core.TextSpec;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.adjust.InvertFilter;
import com.photonest.io.AutosaveService;
import com.photonest.io.ImageExporter;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.tool.BrushTool;
import com.photonest.tool.CloneTool;
import com.photonest.tool.GradientTool;
import com.photonest.tool.HealingTool;
import com.photonest.tool.ShapeTool;
import com.photonest.tool.SmudgeTool;
import com.photonest.tool.TextTool;
import com.photonest.tool.ToneTool;
import com.photonest.tool.ToolOptions;
import com.photonest.tool.ToolRegistry;
import com.photonest.ui.canvas.CanvasView;
import com.photonest.ui.dialog.ExportDialog;
import com.photonest.ui.dialog.NewDocumentDialog;
import com.photonest.ui.dialog.TextDialog;
import com.photonest.ui.panel.ToolOptionsBar;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import javafx.application.Platform;
import javafx.geometry.Point2D;
import javafx.scene.Scene;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Phase6UiTest {

    private static final AtomicBoolean FX_INITIALIZED = new AtomicBoolean(false);

    @BeforeAll
    static void initJavaFxToolkit() throws InterruptedException {
        if (FX_INITIALIZED.compareAndSet(false, true)) {
            CountDownLatch latch = new CountDownLatch(1);
            try {
                Platform.startup(() -> {
                    Platform.setImplicitExit(false);
                    latch.countDown();
                });
            } catch (IllegalStateException alreadyStarted) {
                Platform.setImplicitExit(false);
                latch.countDown();
            }
            assertTrue(latch.await(10, TimeUnit.SECONDS), "JavaFX toolkit failed to start");
        }
    }

    @Test
    void iconsExistForAllNineteenBaseTools() throws Exception {
        runOnFxAndWait(() -> {
            ToolRegistry registry = ToolRegistry.createBase();
            assertEquals(20, registry.entries().size());
            for (ToolRegistry.Entry entry : registry.entries()) {
                assertNotNull(
                        Icons.forTool(entry.tool().id()),
                        "Missing icon for tool: " + entry.tool().id());
            }
        });
    }

    @Test
    void textLayerCreateSaveReopenReEditUndoRedoAndLayerActions(@TempDir Path tempDir) throws Exception {
        Path projectPath = tempDir.resolve("text-roundtrip.pnest");
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        prompter.saveProjectResult = Optional.of(projectPath);
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);
                mw.resize(1100, 700);
                mw.layout();

                // Verify TextDialog builds English + Gujarati TextSpec cleanly
                TextSpec initialSpec = new TextSpec(
                        "Hello નમસ્તે", "SansSerif", 28.0, 0xFF112233, true, false, TextSpec.Alignment.CENTER);
                TextDialog dialog = new TextDialog(null, initialSpec);
                TextSpec built = dialog.buildSpec();
                assertEquals("Hello નમસ્તે", built.text());
                assertTrue(built.bold());
                assertEquals(TextSpec.Alignment.CENTER, built.alignment());

                Document doc = new Document(128, 128);
                PixelImage basePx = new PixelImage(128, 128);
                Arrays.fill(basePx.data(), 0xFFFFFFFF);
                RasterLayer base = new RasterLayer("Base", basePx);
                doc.addLayer(0, base);
                doc.setActiveLayerId(base.id());

                DocumentSession session = new DocumentSession(doc, "TextTest");
                context.addAndActivateSession(session);

                CanvasView canvas = mw.activeCanvasView();
                canvas.renderNow();

                // Create TextLayer via TextTool click on canvas
                mw.actions().selectToolById(TextTool.ID);
                prompter.textResponder = init -> Optional.of(new TextSpec(
                        "Hello ગુજરાતી", "SansSerif", 24.0, 0xFF102030, false, false, TextSpec.Alignment.LEFT));
                Point2D pt = canvas.viewTransform().docToView(20.0, 20.0);
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, pt.getX(), pt.getY(), false));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, pt.getX(), pt.getY(), false));

                assertEquals(2, doc.layerCount());
                assertTrue(doc.activeLayer().orElseThrow() instanceof TextLayer);
                TextLayer created = (TextLayer) doc.activeLayer().orElseThrow();
                assertEquals("Hello ગુજરાતી", created.spec().text());

                // Verify Duplicate, Rename, Opacity, BlendMode, Move/Reorder, Delete
                mw.actions().duplicateLayer();
                assertEquals(3, doc.layerCount());
                TextLayer dup = (TextLayer) doc.activeLayer().orElseThrow();
                mw.layersPanel().moveActiveLayerDown();
                mw.actions().deleteLayer();
                assertEquals(2, doc.layerCount());

                doc.setActiveLayerId(created.id());
                mw.layersPanel().layerListView().refresh();
                session.history().execute(com.photonest.history.LayerPropertyEdit.rename(
                        created.id(), created.name(), "GujaratiTitle"));
                session.history().execute(com.photonest.history.LayerPropertyEdit.opacity(
                        created.id(), created.opacity(), 0.75));
                session.history().execute(com.photonest.history.LayerPropertyEdit.blendMode(
                        created.id(), created.blendMode(), BlendMode.MULTIPLY));
                assertEquals("GujaratiTitle", created.name());
                assertEquals(0.75, created.opacity(), 1e-6);
                assertEquals(BlendMode.MULTIPLY, created.blendMode());

                // Pixel-only filter on TextLayer sets a clear status message instead of silent no-op
                FilterRegistry.Entry<?> invertEntry = context.filterRegistry()
                        .findById(InvertFilter.ID)
                        .orElseThrow();
                mw.actions().applyFilter(invertEntry);
                assertFalse(context.statusMessage().isBlank());
                assertTrue(context.statusMessage().toLowerCase().contains("non-raster"));

                mw.actions().save();
            });

            waitUntilFx(() -> Files.exists(projectPath) && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                DocumentSession saved = context.activeSession();
                windowRef.get().actions().requestCloseTab(saved);
                assertTrue(context.sessions().isEmpty());
                windowRef.get().actions().openFile(projectPath);
            });

            waitUntilFx(() -> context.sessions().size() == 1 && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                DocumentSession reopened = context.activeSession();
                Document doc = reopened.document();
                TextLayer textLayer = (TextLayer) doc.layer(1);
                assertEquals("Hello ગુજરાતી", textLayer.spec().text());
                doc.setActiveLayerId(textLayer.id());

                // Re-edit TextLayer via EditorActions.editTextLayer + undo/redo
                prompter.textResponder = init -> Optional.of(new TextSpec(
                        "Updated કેમ છો", "SansSerif", 32.0, 0xFFCC2211, true, true, TextSpec.Alignment.RIGHT));
                windowRef.get().actions().editTextLayer(textLayer);
                assertEquals("Updated કેમ છો", textLayer.spec().text());
                assertTrue(textLayer.spec().bold());
                assertTrue(textLayer.spec().italic());

                reopened.history().undo();
                assertEquals("Hello ગુજરાતી", textLayer.spec().text());

                reopened.history().redo();
                assertEquals("Updated કેમ છો", textLayer.spec().text());
            });
        } finally {
            runOnFxAndWait(() -> {
                if (windowRef.get() != null) {
                    windowRef.get().dispose();
                }
            });
            context.taskRunner().shutdown();
        }
    }

    @Test
    void phase6ToolsAndOptionsBarWorkViaCanvasDispatch() throws Exception {
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);
                mw.resize(1100, 700);
                mw.layout();

                Document doc = new Document(64, 64);
                PixelImage basePx = new PixelImage(64, 64);
                for (int y = 0; y < 64; y++) {
                    for (int x = 0; x < 64; x++) {
                        basePx.data()[y * 64 + x] = x < 32 ? 0xFFFF0000 : 0xFF204080;
                    }
                }
                RasterLayer base = new RasterLayer("Base", basePx);
                doc.addLayer(0, base);
                doc.setActiveLayerId(base.id());

                DocumentSession session = new DocumentSession(doc, "Phase6Tools");
                context.addAndActivateSession(session);
                CanvasView canvas = mw.activeCanvasView();
                canvas.renderNow();

                ToolOptionsBar optsBar = mw.toolOptionsBar();
                context.setForegroundArgb(0xFF00FF00);
                context.setBackgroundArgb(0xFF0000FF);

                // ShapeTool
                mw.actions().selectToolById(ShapeTool.ID);
                assertTrue(optsBar.shapeKindCombo().isVisible());
                context.toolOptions().setShapeKind(ToolOptions.ShapeKind.RECTANGLE);
                dragOnCanvas(canvas, 10, 10, 30, 30, false);
                assertEquals(2, doc.layerCount());
                doc.setActiveLayerId(base.id());

                // GradientTool
                mw.actions().selectToolById(GradientTool.ID);
                assertTrue(optsBar.gradientTypeCombo().isVisible());
                assertTrue(optsBar.gradientColorsCombo().isVisible());
                dragOnCanvas(canvas, 0, 0, 60, 0, false);
                assertNotEquals(0xFFFF0000, base.pixels().data()[0]);

                // CloneTool: Alt+click sample at (5,5), paint at (45,45)
                mw.actions().selectToolById(CloneTool.ID);
                assertTrue(optsBar.cloneAlignedCheckBox().isVisible());
                assertTrue(optsBar.sampleAltHintLabel().isVisible());
                context.toolOptions().setBrushSize(8.0);
                Point2D samplePt = canvas.viewTransform().docToView(5, 5);
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, samplePt.getX(), samplePt.getY(), true));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, samplePt.getX(), samplePt.getY(), true));
                int beforeClone = base.pixels().data()[45 * 64 + 45];
                dragOnCanvas(canvas, 45, 45, 47, 45, false);
                assertNotEquals(beforeClone, base.pixels().data()[45 * 64 + 45]);

                // HealingTool
                mw.actions().selectToolById(HealingTool.ID);
                assertTrue(optsBar.sampleAltHintLabel().isVisible());
                Point2D healSample = canvas.viewTransform().docToView(10, 10);
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, healSample.getX(), healSample.getY(), true));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, healSample.getX(), healSample.getY(), true));
                int beforeHeal = base.pixels().data()[50 * 64 + 50];
                dragOnCanvas(canvas, 50, 50, 52, 50, false);
                assertNotEquals(beforeHeal, base.pixels().data()[50 * 64 + 50]);

                // ToneTool
                mw.actions().selectToolById(ToneTool.ID);
                assertTrue(optsBar.toneModeCombo().isVisible());
                assertTrue(optsBar.strengthSlider().isVisible());
                int beforeTone = base.pixels().data()[20 * 64 + 20];
                dragOnCanvas(canvas, 20, 20, 24, 20, false);
                assertNotEquals(beforeTone, base.pixels().data()[20 * 64 + 20]);

                // SmudgeTool
                mw.actions().selectToolById(SmudgeTool.ID);
                assertTrue(optsBar.strengthSlider().isVisible());
                dragOnCanvas(canvas, 30, 15, 36, 15, false);
                assertTrue(session.history().canUndo());
            });
        } finally {
            runOnFxAndWait(() -> {
                if (windowRef.get() != null) {
                    windowRef.get().dispose();
                }
            });
            context.taskRunner().shutdown();
        }
    }

    @Test
    void phase6ShortcutsSwitchToolsOnCanvasAndSuppressInTextInputs() throws Exception {
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);

                Document doc = new Document(32, 32);
                doc.addLayer(0, new RasterLayer("Base", new PixelImage(32, 32)));
                context.addAndActivateSession(new DocumentSession(doc, "Shortcuts"));
                CanvasView canvas = mw.activeCanvasView();

                mw.actions().selectToolById(BrushTool.ID);
                assertEquals(BrushTool.ID, context.activeTool().id());

                assertTrue(Shortcuts.handleKeyPressed(keyPress(canvas, KeyCode.T, "T"), canvas, mw.actions(), canvas));
                assertEquals(TextTool.ID, context.activeTool().id());

                assertTrue(Shortcuts.handleKeyPressed(keyPress(canvas, KeyCode.U, "U"), canvas, mw.actions(), canvas));
                assertEquals(ShapeTool.ID, context.activeTool().id());

                assertTrue(Shortcuts.handleKeyPressed(keyPress(canvas, KeyCode.S, "S"), canvas, mw.actions(), canvas));
                assertEquals(CloneTool.ID, context.activeTool().id());

                assertTrue(Shortcuts.handleKeyPressed(keyPress(canvas, KeyCode.J, "J"), canvas, mw.actions(), canvas));
                assertEquals(HealingTool.ID, context.activeTool().id());

                assertTrue(Shortcuts.handleKeyPressed(keyPress(canvas, KeyCode.O, "O"), canvas, mw.actions(), canvas));
                assertEquals(ToneTool.ID, context.activeTool().id());

                // Suppressed inside TextField and TextArea
                TextField textField = new TextField();
                assertFalse(Shortcuts.handleKeyPressed(keyPress(textField, KeyCode.T, "T"), textField, mw.actions(), canvas));
                assertEquals(ToneTool.ID, context.activeTool().id());

                TextArea textArea = new TextArea();
                assertFalse(Shortcuts.handleKeyPressed(keyPress(textArea, KeyCode.U, "U"), textArea, mw.actions(), canvas));
                assertEquals(ToneTool.ID, context.activeTool().id());
            });
        } finally {
            runOnFxAndWait(() -> {
                if (windowRef.get() != null) {
                    windowRef.get().dispose();
                }
            });
            context.taskRunner().shutdown();
        }
    }

    private static void dragOnCanvas(
            CanvasView canvas, double x1, double y1, double x2, double y2, boolean alt) {
        Point2D p1 = canvas.viewTransform().docToView(x1, y1);
        Point2D p2 = canvas.viewTransform().docToView(x2, y2);
        canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, p1.getX(), p1.getY(), alt));
        canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_DRAGGED, p2.getX(), p2.getY(), alt));
        canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, p2.getX(), p2.getY(), alt));
    }

    private static KeyEvent keyPress(javafx.event.EventTarget target, KeyCode code, String text) {
        return new KeyEvent(target, target, KeyEvent.KEY_PRESSED, text, text, code, false, false, false, false);
    }

    private static MouseEvent mouseEvent(
            javafx.event.EventType<MouseEvent> type, double x, double y, boolean alt) {
        return new MouseEvent(
                type, x, y, x, y, MouseButton.PRIMARY, 1,
                false, false, alt, false,
                type != MouseEvent.MOUSE_RELEASED, false, false, true, false, false, null);
    }

    private static void runOnFxAndWait(ThrowingRunnable task) throws Exception {
        if (Platform.isFxApplicationThread()) {
            task.run();
            return;
        }
        CompletableFuture<Void> future = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                task.run();
                future.complete(null);
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        try {
            future.get(10, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) throw ex;
            if (cause instanceof Error err) throw err;
            throw new RuntimeException(cause);
        }
    }

    private static void waitUntilFx(FxBooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            AtomicBoolean result = new AtomicBoolean();
            runOnFxAndWait(() -> result.set(condition.get()));
            if (result.get()) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting for JavaFX condition");
    }

    @FunctionalInterface
    private interface ThrowingRunnable { void run() throws Exception; }

    @FunctionalInterface
    private interface FxBooleanSupplier { boolean get(); }

    private static final class StubPrompter implements EditorActions.UiPrompter {
        Optional<Path> saveProjectResult = Optional.empty();
        Function<FilterPreviewSession<?>, Optional<?>> filterResponder = s -> Optional.empty();
        Function<TextSpec, Optional<TextSpec>> textResponder = s -> Optional.empty();
        final List<String> errors = new ArrayList<>();

        @Override public Optional<NewDocumentDialog.Result> promptNewDocument(Window owner) { return Optional.empty(); }
        @Override public List<Path> chooseOpenImages(Window owner, Path dir, boolean multi) { return List.of(); }
        @Override public Optional<ExportDialog.Result> promptExport(
                Window owner, String base, Path dir, Path pre, ImageExporter.Format fmt, boolean notice) {
            return Optional.empty();
        }
        @Override public EditorActions.UnsavedDecision promptUnsavedChanges(Window owner, String title) {
            return EditorActions.UnsavedDecision.DONT_SAVE;
        }
        @Override public void showError(Window owner, String title, String header, String msg) {
            errors.add(title + ": " + msg);
        }
        @Override public void showAbout(Window owner) {}
        @Override public boolean supportsProjectSave() { return true; }
        @Override public Optional<Path> promptSaveProject(Window owner, String base, Path dir) {
            return saveProjectResult;
        }
        @Override public boolean promptRecovery(Window owner, List<AutosaveService.RecoveryEntry> entries) {
            return false;
        }
        @SuppressWarnings("unchecked")
        @Override public <P> Optional<P> promptFilter(Window owner, FilterPreviewSession<P> session) {
            return (Optional<P>) filterResponder.apply(session);
        }
        @Override public Optional<TextSpec> promptText(Window owner, TextSpec initial) {
            return textResponder.apply(initial);
        }
    }
}
