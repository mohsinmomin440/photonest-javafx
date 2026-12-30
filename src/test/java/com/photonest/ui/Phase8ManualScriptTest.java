package com.photonest.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Document;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Selection;
import com.photonest.core.TextLayer;
import com.photonest.core.TextSpec;
import com.photonest.engine.Compositor;
import com.photonest.filter.adjust.CurvesFilter;
import com.photonest.filter.adjust.CurvesParams;
import com.photonest.filter.adjust.LevelsParams;
import com.photonest.filter.blur.GaussianBlurFilter;
import com.photonest.history.SelectionEdit;
import com.photonest.io.AutosaveService;
import com.photonest.io.ImageExporter;
import com.photonest.io.ImageReader;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.tool.BrushTool;
import com.photonest.tool.CropTool;
import com.photonest.tool.HandTool;
import com.photonest.tool.TextTool;
import com.photonest.ui.canvas.CanvasView;
import com.photonest.ui.dialog.ExportDialog;
import com.photonest.ui.dialog.NewDocumentDialog;
import com.photonest.ui.dialog.SelectionModifyDialog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Automated JavaFX verification of the Phase 8 Manual Test Script ({@code docs/07-TESTING.md}).
 */
class Phase8ManualScriptTest {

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
    void scriptA_new1080pPaintGujaratiTextUndoAllRedoAll() throws Exception {
        List<Throwable> uncaught = installUncaughtTracker();
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1200, 800);
                mw.resize(1200, 800);
                mw.layout();

                prompter.newDocResult = Optional.of(new NewDocumentDialog.Result(
                        1920, 1080, NewDocumentDialog.BackgroundKind.WHITE, 0xFFFFFFFF));
                mw.actions().newDocument();

                DocumentSession session = context.activeSession();
                assertNotNull(session);
                Document doc = session.document();
                assertEquals(1920, doc.width());
                assertEquals(1080, doc.height());

                CanvasView canvas = mw.activeCanvasView();
                canvas.resizeRelocate(0, 0, 900, 600);
                canvas.layout();
                canvas.zoomActualSize();
                canvas.renderNow();

                RasterLayer base = (RasterLayer) doc.layer(0);
                int[] initialBasePixels = base.pixels().data().clone();

                // Paint a brush stroke
                mw.actions().selectToolById(BrushTool.ID);
                context.toolOptions().setBrushSize(24);
                context.setForegroundArgb(0xFFCC2211);
                Point2D p1 = canvas.viewTransform().docToView(100, 100);
                Point2D p2 = canvas.viewTransform().docToView(300, 200);
                canvas.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, p1.getX(), p1.getY(), MouseButton.PRIMARY));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, p2.getX(), p2.getY(), MouseButton.PRIMARY));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, p2.getX(), p2.getY(), MouseButton.PRIMARY));

                assertEquals(1, session.history().currentIndex());
                assertFalse(Arrays.equals(initialBasePixels, base.pixels().data()));
                int[] paintedPixels = base.pixels().data().clone();

                // Add English + Gujarati TextLayer
                mw.actions().selectToolById(TextTool.ID);
                prompter.textResponder = init -> Optional.of(new TextSpec(
                        "Photonest ફોટો", "SansSerif", 42.0, 0xFF112233, true, false, TextSpec.Alignment.LEFT));
                Point2D tp = canvas.viewTransform().docToView(400, 300);
                canvas.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, tp.getX(), tp.getY(), MouseButton.PRIMARY));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, tp.getX(), tp.getY(), MouseButton.PRIMARY));

                assertEquals(2, doc.layerCount());
                assertEquals(2, session.history().currentIndex());
                assertTrue(doc.layer(1) instanceof TextLayer);
                TextLayer tl = (TextLayer) doc.layer(1);
                assertEquals("Photonest ફોટો", tl.spec().text());

                // Undo all
                while (session.canUndo()) {
                    mw.actions().undo();
                }
                assertEquals(0, session.history().currentIndex());
                assertEquals(1, doc.layerCount());
                assertArrayEquals(initialBasePixels, base.pixels().data());

                // Redo all
                while (session.canRedo()) {
                    mw.actions().redo();
                }
                assertEquals(2, session.history().currentIndex());
                assertEquals(2, doc.layerCount());
                assertArrayEquals(paintedPixels, base.pixels().data());
                assertEquals("Photonest ફોટો", ((TextLayer) doc.layer(1)).spec().text());
            });
            assertTrue(uncaught.isEmpty(), () -> "Uncaught exceptions: " + uncaught);
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    @Test
    void scriptB_twelveMpPhotoZoomPanCropCurvesGaussianBlurInFeatheredSelection(@TempDir Path tempDir)
            throws Exception {
        List<Throwable> uncaught = installUncaughtTracker();
        Path photoPath = tempDir.resolve("sample_12mp.png");
        PixelImage photo = new PixelImage(4000, 3000);
        int[] px = photo.data();
        for (int y = 0; y < 3000; y++) {
            int row = y * 4000;
            for (int x = 0; x < 4000; x++) {
                int r = (x * 255) / 4000;
                int g = (y * 255) / 3000;
                int b = ((x ^ y) & 0xFF);
                px[row + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        ImageExporter.exportPng(photo, photoPath);

        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1200, 800);
                mw.resize(1200, 800);
                mw.layout();
                mw.actions().openFile(photoPath);
            });

            waitUntilFx(() -> context.activeSession() != null && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                MainWindow mw = windowRef.get();
                DocumentSession session = context.activeSession();
                Document doc = session.document();
                assertEquals(4000, doc.width());
                assertEquals(3000, doc.height());

                CanvasView canvas = mw.activeCanvasView();
                canvas.resizeRelocate(0, 0, 900, 600);
                canvas.layout();
                mw.actions().zoomFit();
                double fitZoom = session.zoom();

                // Zoom and pan via HandTool
                mw.actions().zoomIn();
                assertTrue(session.zoom() > fitZoom);
                double beforePanX = session.panX();
                mw.actions().selectToolById(HandTool.ID);
                canvas.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 100, 100, MouseButton.PRIMARY));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, 220, 40, MouseButton.PRIMARY));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, 220, 40, MouseButton.PRIMARY));
                assertNotEquals(beforePanX, session.panX());

                // Crop to 2000x1500
                canvas.zoomActualSize();
                mw.actions().selectToolById(CropTool.ID);
                Point2D c1 = canvas.viewTransform().docToView(200, 150);
                Point2D c2 = canvas.viewTransform().docToView(2200, 1650);
                canvas.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, c1.getX(), c1.getY(), MouseButton.PRIMARY));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, c2.getX(), c2.getY(), MouseButton.PRIMARY));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, c2.getX(), c2.getY(), MouseButton.PRIMARY));
                mw.actions().commitCrop();

                assertEquals(2000, doc.width());
                assertEquals(1500, doc.height());

                // CurvesFilter
                CurvesParams curves = CurvesParams.defaults().withChannel(
                        LevelsParams.CurveChannel.RGB,
                        List.of(
                                new CurvesParams.ControlPoint(0, 0),
                                new CurvesParams.ControlPoint(128, 180),
                                new CurvesParams.ControlPoint(255, 255)));
                prompter.filterResponder = s -> Optional.of(curves);
                mw.actions().applyFilterById(CurvesFilter.ID);
            });

            waitUntilFx(() -> context.activeSession().history().currentIndex() == 2
                    && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                MainWindow mw = windowRef.get();
                DocumentSession session = context.activeSession();
                Document doc = session.document();

                // Create rectangular selection then feather it
                Mask selMask = new Mask(doc.width(), doc.height());
                for (int y = 200; y < 800; y++) {
                    Arrays.fill(selMask.data(), y * doc.width() + 300, y * doc.width() + 900, (byte) 255);
                }
                session.history().execute(new SelectionEdit("Rect Selection", doc.selection(), new Selection(selMask)));
                prompter.selectionModifyResult = Optional.of(10.0);
                mw.actions().modifySelection(SelectionModifyDialog.Mode.FEATHER);
            });

            waitUntilFx(() -> context.activeSession().history().currentIndex() == 4
                    && !context.taskRunner().isRunning());

            AtomicReference<Integer> outsideBeforeRef = new AtomicReference<>();
            runOnFxAndWait(() -> {
                MainWindow mw = windowRef.get();
                DocumentSession session = context.activeSession();
                Document doc = session.document();
                assertNotNull(doc.selection());
                // Check feathered edge has partial coverage
                int edgeCov = doc.selection().coverage(300, 500);
                assertTrue(edgeCov > 0 && edgeCov < 255, "Expected feathered edge coverage, got " + edgeCov);

                RasterLayer layer = (RasterLayer) doc.layer(0);
                outsideBeforeRef.set(layer.pixels().data()[10 * doc.width() + 10]);

                prompter.filterResponder = s -> Optional.of(new GaussianBlurFilter.Params(8.0));
                mw.actions().applyFilterById(GaussianBlurFilter.ID);
            });

            waitUntilFx(() -> context.activeSession().history().currentIndex() == 5
                    && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                Document doc = context.activeSession().document();
                RasterLayer layer = (RasterLayer) doc.layer(0);
                assertEquals(outsideBeforeRef.get(), layer.pixels().data()[10 * doc.width() + 10]);
            });

            assertTrue(uncaught.isEmpty(), () -> "Uncaught exceptions: " + uncaught);
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    @Test
    void scriptC_saveGujaratiProjectReopenExportAndErrorHandling(@TempDir Path tempDir) throws Exception {
        List<Throwable> uncaught = installUncaughtTracker();
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        Path pnestPath = tempDir.resolve("ફોટો ટેસ્ટ.pnest");
        Path exportPng = tempDir.resolve("ફોટો ટેસ્ટ out.png");
        Path exportJpg = tempDir.resolve("ફોટો ટેસ્ટ out.jpg");
        Path corruptFile = tempDir.resolve("corrupt.png");
        Files.writeString(corruptFile, "NOT_A_VALID_PNG_OR_PNEST");
        Path impossibleSaveTarget = corruptFile.resolve("impossible_child.pnest");

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1000, 700);

                prompter.newDocResult = Optional.of(new NewDocumentDialog.Result(
                        64, 64, NewDocumentDialog.BackgroundKind.TRANSPARENT, 0));
                mw.actions().newDocument();
                DocumentSession session = context.activeSession();
                Document doc = session.document();

                RasterLayer rl = (RasterLayer) doc.layer(0);
                Arrays.fill(rl.pixels().data(), 0x802266AA);
                mw.actions().selectToolById(TextTool.ID);
                prompter.textResponder = init -> Optional.of(new TextSpec(
                        "નમસ્તે World", "SansSerif", 16.0, 0xFF000000, false, false, TextSpec.Alignment.LEFT));
                CanvasView canvas = mw.activeCanvasView();
                canvas.resizeRelocate(0, 0, 400, 400);
                canvas.layout();
                canvas.zoomActualSize();
                Point2D pt = canvas.viewTransform().docToView(10, 10);
                canvas.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, pt.getX(), pt.getY(), MouseButton.PRIMARY));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, pt.getX(), pt.getY(), MouseButton.PRIMARY));

                prompter.saveProjectResult = Optional.of(pnestPath);
                mw.actions().saveAs();
            });

            waitUntilFx(() -> Files.exists(pnestPath) && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                MainWindow mw = windowRef.get();
                DocumentSession session = context.activeSession();
                assertFalse(session.isDirty());
                mw.actions().requestCloseTab(session);
                assertEquals(0, context.sessions().size());

                mw.actions().openFile(pnestPath);
            });

            waitUntilFx(() -> context.activeSession() != null && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                MainWindow mw = windowRef.get();
                DocumentSession reopened = context.activeSession();
                assertEquals(64, reopened.document().width());
                assertEquals(2, reopened.document().layerCount());
                assertEquals("નમસ્તે World", ((TextLayer) reopened.document().layer(1)).spec().text());

                prompter.exportResult = Optional.of(new ExportDialog.Result(exportPng, ImageExporter.Format.PNG, 0.9));
                mw.actions().exportImage();
            });

            waitUntilFx(() -> Files.exists(exportPng) && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                MainWindow mw = windowRef.get();
                prompter.exportResult = Optional.of(new ExportDialog.Result(exportJpg, ImageExporter.Format.JPG, 0.85));
                mw.actions().exportImage();
            });

            waitUntilFx(() -> Files.exists(exportJpg) && !context.taskRunner().isRunning());

            assertTrue(Files.size(exportPng) > 0);
            assertTrue(Files.size(exportJpg) > 0);
            PixelImage importedPng = ImageReader.read(exportPng);
            PixelImage expectedComposite = new Compositor().compositeFull(context.activeSession().document());
            assertArrayEquals(expectedComposite.data(), importedPng.data());

            // Corrupt file & non-existent parent path should report error cleanly without crashing
            runOnFxAndWait(() -> windowRef.get().actions().openFile(corruptFile));
            waitUntilFx(() -> !prompter.errors.isEmpty() && !context.taskRunner().isRunning());
            int errorsAfterCorrupt = prompter.errors.size();

            runOnFxAndWait(() -> {
                prompter.saveProjectResult = Optional.of(impossibleSaveTarget);
                windowRef.get().actions().saveAs();
            });
            waitUntilFx(() -> prompter.errors.size() > errorsAfterCorrupt && !context.taskRunner().isRunning());

            int errorsAfterSaveFail = prompter.errors.size();
            runOnFxAndWait(() -> windowRef.get().actions().openFile(tempDir.resolve("does_not_exist.png")));
            waitUntilFx(() -> prompter.errors.size() > errorsAfterSaveFail && !context.taskRunner().isRunning());

            assertTrue(uncaught.isEmpty(), () -> "Uncaught exceptions: " + uncaught);
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    @Test
    void scriptD_interruptBrushMidDragByToolTabAndLayerSwitch() throws Exception {
        List<Throwable> uncaught = installUncaughtTracker();
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1000, 700);
                mw.resize(1000, 700);
                mw.layout();

                Document doc1 = new Document(128, 128);
                RasterLayer d1L0 = new RasterLayer("Layer 0", new PixelImage(128, 128));
                RasterLayer d1L1 = new RasterLayer("Layer 1", new PixelImage(128, 128));
                doc1.addLayer(0, d1L0);
                doc1.addLayer(1, d1L1);
                doc1.setActiveLayerId(d1L1.id());
                DocumentSession s1 = new DocumentSession(doc1, "Doc1");

                Document doc2 = new Document(128, 128);
                RasterLayer d2L0 = new RasterLayer("Layer 0", new PixelImage(128, 128));
                doc2.addLayer(0, d2L0);
                doc2.setActiveLayerId(d2L0.id());
                DocumentSession s2 = new DocumentSession(doc2, "Doc2");

                context.addAndActivateSession(s1);
                context.addAndActivateSession(s2);
                mw.tabPane().getSelectionModel().select(0);
                assertEquals(s1, context.activeSession());

                CanvasView canvas = mw.activeCanvasView();
                canvas.resizeRelocate(0, 0, 500, 500);
                canvas.layout();
                canvas.zoomActualSize();

                // 1) Interrupt brush mid-drag by switching tool
                mw.actions().selectToolById(BrushTool.ID);
                Point2D p1 = canvas.viewTransform().docToView(20, 20);
                Point2D p2 = canvas.viewTransform().docToView(50, 50);
                canvas.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, p1.getX(), p1.getY(), MouseButton.PRIMARY));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, p2.getX(), p2.getY(), MouseButton.PRIMARY));
                mw.actions().selectToolById(HandTool.ID);
                assertEquals(HandTool.ID, context.activeTool().id());

                // 2) Interrupt brush mid-drag by switching active layer
                mw.actions().selectToolById(BrushTool.ID);
                canvas.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, p1.getX(), p1.getY(), MouseButton.PRIMARY));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, p2.getX(), p2.getY(), MouseButton.PRIMARY));
                doc1.setActiveLayerId(d1L0.id());

                // 3) Interrupt brush mid-drag by switching tab
                canvas.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, p1.getX(), p1.getY(), MouseButton.PRIMARY));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, p2.getX(), p2.getY(), MouseButton.PRIMARY));
                mw.tabPane().getSelectionModel().select(1);
                assertEquals(s2, context.activeSession());
            });
            assertTrue(uncaught.isEmpty(), () -> "Uncaught exceptions: " + uncaught);
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    private static List<Throwable> installUncaughtTracker() {
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> errors.add(e));
        return errors;
    }

    private static MouseEvent mouse(
            javafx.event.EventType<MouseEvent> type, double x, double y, MouseButton button) {
        return new MouseEvent(
                type, x, y, x, y, button, 1,
                false, false, false, false,
                button == MouseButton.PRIMARY && type != MouseEvent.MOUSE_RELEASED,
                false, false, false, false, false, null);
    }

    private static void runOnFxAndWait(ThrowingRunnable action) throws Exception {
        if (Platform.isFxApplicationThread()) {
            action.run();
            return;
        }
        CompletableFuture<Void> future = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                action.run();
                future.complete(null);
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        try {
            future.get(30, TimeUnit.SECONDS);
        } catch (Exception ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            if (cause instanceof Exception e) {
                throw e;
            }
            throw new AssertionError(cause);
        }
    }

    private static void waitUntilFx(java.util.function.BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            AtomicBoolean met = new AtomicBoolean(false);
            runOnFxAndWait(() -> met.set(condition.getAsBoolean()));
            if (met.get()) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting for condition");
    }

    private static void disposeMainWindow(EditorContext context, AtomicReference<MainWindow> windowRef)
            throws Exception {
        runOnFxAndWait(() -> {
            MainWindow mw = windowRef.get();
            if (mw != null) {
                mw.dispose();
            }
            context.taskRunner().shutdown();
        });
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static final class StubPrompter implements EditorActions.UiPrompter {
        Optional<NewDocumentDialog.Result> newDocResult = Optional.empty();
        Optional<Path> saveProjectResult = Optional.empty();
        Optional<ExportDialog.Result> exportResult = Optional.empty();
        Optional<Double> selectionModifyResult = Optional.empty();
        Function<TextSpec, Optional<TextSpec>> textResponder = s -> Optional.empty();
        Function<FilterPreviewSession<?>, Optional<?>> filterResponder = s -> Optional.empty();
        final List<String> errors = Collections.synchronizedList(new ArrayList<>());

        @Override
        public Optional<NewDocumentDialog.Result> promptNewDocument(Window owner) {
            return newDocResult;
        }

        @Override
        public List<Path> chooseOpenImages(Window owner, Path initialDirectory, boolean allowMultiple) {
            return List.of();
        }

        @Override
        public Optional<ExportDialog.Result> promptExport(
                Window owner,
                String defaultBaseName,
                Path initialDirectory,
                Path preselectedFile,
                ImageExporter.Format initialFormat,
                boolean saveNoticeVisible) {
            return exportResult;
        }

        @Override
        public EditorActions.UnsavedDecision promptUnsavedChanges(Window owner, String documentTitle) {
            return EditorActions.UnsavedDecision.DONT_SAVE;
        }

        @Override
        public void showError(Window owner, String title, String header, String message) {
            errors.add(title + ": " + message);
        }

        @Override
        public void showAbout(Window owner) {}

        @Override
        public boolean supportsProjectSave() {
            return true;
        }

        @Override
        public Optional<Path> promptSaveProject(
                Window owner, String defaultBaseName, Path initialDirectory) {
            return saveProjectResult;
        }

        @Override
        public Optional<TextSpec> promptText(Window owner, TextSpec initial) {
            return textResponder.apply(initial);
        }

        @Override
        public Optional<Double> promptSelectionModify(Window owner, SelectionModifyDialog.Mode mode) {
            return selectionModifyResult;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <P> Optional<P> promptFilter(Window owner, FilterPreviewSession<P> session) {
            return (Optional<P>) filterResponder.apply(session);
        }

        @Override
        public boolean promptRecovery(Window owner, List<AutosaveService.RecoveryEntry> entries) {
            return false;
        }
    }
}
