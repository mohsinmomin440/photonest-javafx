package com.photonest.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.AdjustmentLayer;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Layer;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.engine.Compositor;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.adjust.BrightnessContrastFilter;
import com.photonest.io.AutosaveService;
import com.photonest.io.ImageExporter;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.tool.BrushTool;
import com.photonest.ui.canvas.CanvasView;
import com.photonest.ui.dialog.ExportDialog;
import com.photonest.ui.dialog.NewDocumentDialog;
import com.photonest.ui.panel.LayersPanel;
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
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Phase5UiTest {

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
    void layerTreeMasksAdjustmentsGroupsAndClippingWorkWithUndoRedo() throws Exception {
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

                Document doc = new Document(32, 32);
                PixelImage basePx = new PixelImage(32, 32);
                Arrays.fill(basePx.data(), 0xFFFF0000);
                RasterLayer base = new RasterLayer("Base", basePx);
                doc.addLayer(0, base);
                doc.setActiveLayerId(base.id());

                DocumentSession session = new DocumentSession(doc, "Phase5");
                context.addAndActivateSession(session);

                // Group + child expand/collapse + opacity/visibility
                mw.actions().newLayer();
                assertEquals(2, doc.layerCount());
                RasterLayer child = (RasterLayer) doc.layer(1);
                Arrays.fill(child.pixels().data(), 0xFF00FF00);
                mw.actions().groupLayers();
                assertEquals(2, doc.layerCount());
                GroupLayer group = (GroupLayer) doc.layer(1);
                assertEquals(1, group.childCount());

                LayersPanel panel = mw.layersPanel();
                assertEquals(List.of(group, child, base), List.copyOf(panel.layerListView().getItems()));

                // Collapse group -> child hidden from flat list; expand restores
                session.history().execute(com.photonest.history.LayerPropertyEdit.expanded(group.id(), true, false));
                assertEquals(List.of(group, base), List.copyOf(panel.layerListView().getItems()));
                session.history().undo();
                assertEquals(List.of(group, child, base), List.copyOf(panel.layerListView().getItems()));

                // Attach mask on child -> editingMask true -> ToolOptionsBar shows Mask badge
                doc.setActiveLayerId(child.id());
                mw.actions().addLayerMask();
                assertNotNull(child.mask());
                assertTrue(session.isEditingMask());
                mw.actions().selectToolById(BrushTool.ID);
                assertTrue(mw.toolOptionsBar().maskTargetBadge().isVisible());

                // Paint black on mask via CanvasView -> mask coverage drops, raster pixels untouched
                context.setForegroundArgb(0xFF000000);
                context.toolOptions().setBrushSize(10.0);
                context.toolOptions().setBrushOpacity(1.0);
                context.toolOptions().setBrushFlow(1.0);
                CanvasView canvas = mw.activeCanvasView();
                canvas.renderNow();
                Point2D p1 = canvas.viewTransform().docToView(16.0, 16.0);
                Point2D p2 = canvas.viewTransform().docToView(18.0, 16.0);
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, p1.getX(), p1.getY()));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_DRAGGED, p2.getX(), p2.getY()));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, p2.getX(), p2.getY()));

                assertTrue(child.mask().get(16, 16) < 255);
                assertEquals(0xFF00FF00, child.pixels().data()[16 * 32 + 16]);

                // Disable/enable mask + apply mask + undo
                mw.actions().toggleMaskEnabled();
                assertFalse(child.maskEnabled());
                mw.actions().toggleMaskEnabled();
                assertTrue(child.maskEnabled());

                mw.actions().applyLayerMask();
                assertNull(child.mask());
                assertFalse(session.isEditingMask());
                assertTrue((child.pixels().data()[16 * 32 + 16] >>> 24) < 255);
                session.history().undo();
                assertNotNull(child.mask());
                assertEquals(0xFF00FF00, child.pixels().data()[16 * 32 + 16]);

                // Clipping mask toggle via Ctrl+Alt+G shortcut + undo
                KeyEvent clipShortcut = new KeyEvent(
                        canvas, canvas, KeyEvent.KEY_PRESSED, "", "G",
                        KeyCode.G, false, true, true, false);
                assertTrue(Shortcuts.handleKeyPressed(clipShortcut, canvas, mw.actions(), canvas));
                assertTrue(child.clipped());
                session.history().undo();
                assertFalse(child.clipped());

                // Adjustment layer: Cancel on create leaves 0 edits; Apply creates AdjustmentLayer;
                // Re-edit Cancel restores; Re-edit Apply updates + undo restores
                FilterRegistry.Entry<?> bcEntry = context.filterRegistry()
                        .findById(BrightnessContrastFilter.ID)
                        .orElseThrow();
                int historyBeforeAdj = session.history().currentIndex();
                prompter.filterResponder = s -> Optional.empty();
                mw.actions().createAdjustmentLayer(bcEntry);
                assertEquals(historyBeforeAdj, session.history().currentIndex());

                prompter.filterResponder = s -> Optional.of(new BrightnessContrastFilter.Params(0.4, 0.2));
                mw.actions().createAdjustmentLayer(bcEntry);
                assertEquals(historyBeforeAdj + 1, session.history().currentIndex());
                Layer activeAdj = doc.activeLayer().orElseThrow();
                assertTrue(activeAdj instanceof AdjustmentLayer);
                AdjustmentLayer adjLayer = (AdjustmentLayer) activeAdj;
                assertEquals(0.4, ((Number) adjLayer.parameters().get("brightness")).doubleValue(), 1e-6);

                prompter.filterResponder = s -> Optional.empty();
                mw.actions().editAdjustmentLayer(adjLayer);
                assertEquals(0.4, ((Number) adjLayer.parameters().get("brightness")).doubleValue(), 1e-6);

                prompter.filterResponder = s -> Optional.of(new BrightnessContrastFilter.Params(-0.3, 0.1));
                mw.actions().editAdjustmentLayer(adjLayer);
                assertEquals(-0.3, ((Number) adjLayer.parameters().get("brightness")).doubleValue(), 1e-6);
                session.history().undo();
                assertEquals(0.4, ((Number) adjLayer.parameters().get("brightness")).doubleValue(), 1e-6);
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
    void projectSaveCloseReopenRoundTripPreservesTreeMasksAndAdjustments(@TempDir Path tempDir)
            throws Exception {
        Path projectPath = tempDir.resolve("roundtrip.pnest");
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        prompter.saveProjectResult = Optional.of(projectPath);
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();
        AtomicReference<PixelImage> expectedCompositeRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);

                Document doc = new Document(16, 16);
                PixelImage basePx = new PixelImage(16, 16);
                Arrays.fill(basePx.data(), 0xFF335577);
                RasterLayer base = new RasterLayer("Base", basePx);
                doc.addLayer(0, base);

                PixelImage maskedPx = new PixelImage(16, 16);
                Arrays.fill(maskedPx.data(), 0xFFEE4422);
                RasterLayer masked = new RasterLayer("Masked", maskedPx);
                masked.setClipped(true);
                doc.addLayer(1, masked);

                GroupLayer group = new GroupLayer("Group 1");
                PixelImage childPx = new PixelImage(16, 16);
                Arrays.fill(childPx.data(), 0x8022AA44);
                group.addChild(0, new RasterLayer("Child", childPx));
                doc.addLayer(2, group);
                doc.setActiveLayerId(masked.id());

                DocumentSession session = new DocumentSession(doc, "Project");
                context.addAndActivateSession(session);

                mw.actions().addLayerMask();
                masked.mask().set(5, 5, 128);

                FilterRegistry.Entry<?> bcEntry = context.filterRegistry()
                        .findById(BrightnessContrastFilter.ID)
                        .orElseThrow();
                prompter.filterResponder = s -> Optional.of(new BrightnessContrastFilter.Params(0.25, 0.1));
                mw.actions().createAdjustmentLayer(bcEntry);

                expectedCompositeRef.set(new Compositor().compositeFull(doc));
                mw.actions().save();
            });

            waitUntilFx(() -> Files.exists(projectPath) && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                DocumentSession savedSession = context.activeSession();
                assertFalse(savedSession.isDirty());
                assertTrue(savedSession.isProjectFile());
                assertEquals(projectPath.toAbsolutePath().normalize(), savedSession.filePath());

                windowRef.get().actions().requestCloseTab(savedSession);
                assertTrue(context.sessions().isEmpty());

                windowRef.get().actions().openFile(projectPath);
            });

            waitUntilFx(() -> context.sessions().size() == 1 && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                DocumentSession reopened = context.activeSession();
                assertTrue(reopened.isProjectFile());
                Document doc = reopened.document();
                assertEquals(4, doc.layerCount());
                RasterLayer masked = (RasterLayer) doc.layer(1);
                assertTrue(masked.clipped());
                assertNotNull(masked.mask());
                assertEquals(128, masked.mask().get(5, 5));
                assertTrue(doc.layer(2) instanceof AdjustmentLayer);
                assertTrue(doc.layer(3) instanceof GroupLayer);
                GroupLayer group = (GroupLayer) doc.layer(3);
                assertEquals(1, group.childCount());

                PixelImage actualComposite = new Compositor().compositeFull(doc);
                assertArrayEquals(expectedCompositeRef.get().data(), actualComposite.data());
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
    void autosaveAndCrashRecoveryRestoresDirtySession(@TempDir Path tempDir) throws Exception {
        Path recoveryDir = tempDir.resolve("recovery");
        AutosaveService autosave1 = new AutosaveService(recoveryDir);
        EditorContext ctx1 = new EditorContext();
        StubPrompter prompter1 = new StubPrompter();
        AtomicReference<MainWindow> mw1Ref = new AtomicReference<>();
        int[] expectedPixels = new int[16 * 16];
        Arrays.fill(expectedPixels, 0xFF4488CC);

        try {
            runOnFxAndWait(() -> {
                MainWindow mw1 = new MainWindow(ctx1, prompter1, autosave1);
                mw1Ref.set(mw1);
                new Scene(mw1, 1100, 700);

                Document doc = new Document(16, 16);
                PixelImage px = new PixelImage(16, 16);
                System.arraycopy(expectedPixels, 0, px.data(), 0, expectedPixels.length);
                RasterLayer layer = new RasterLayer("Painted", px);
                doc.addLayer(0, layer);
                doc.setActiveLayerId(layer.id());

                DocumentSession dirty = new DocumentSession(doc, "CrashedDoc");
                dirty.history().execute(com.photonest.history.LayerPropertyEdit.rename(
                        layer.id(), "Painted", "UnsavedWork"));
                ctx1.addAndActivateSession(dirty);
            });

            mw1Ref.get().autosaveCoordinator().autosaveDirtySessionsNow().get(10, TimeUnit.SECONDS);
            assertEquals(1, autosave1.listRecoverable().size());
        } finally {
            runOnFxAndWait(() -> {
                if (mw1Ref.get() != null) {
                    mw1Ref.get().dispose();
                }
            });
            ctx1.taskRunner().shutdown();
        }

        // Simulate restart after crash into a fresh MainWindow pointing to the same recoveryDir
        AutosaveService autosave2 = new AutosaveService(recoveryDir);
        EditorContext ctx2 = new EditorContext();
        StubPrompter prompter2 = new StubPrompter();
        prompter2.recoverOnStartup = true;
        AtomicReference<MainWindow> mw2Ref = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw2 = new MainWindow(ctx2, prompter2, autosave2);
                mw2Ref.set(mw2);
                new Scene(mw2, 1100, 700);
                mw2.checkRecoveryOnStartup();
            });

            waitUntilFx(() -> ctx2.sessions().size() == 1 && !ctx2.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                DocumentSession recovered = ctx2.activeSession();
                assertTrue(recovered.isDirty());
                assertEquals("CrashedDoc", recovered.title());
                RasterLayer layer = (RasterLayer) recovered.document().layer(0);
                assertEquals("UnsavedWork", layer.name());
                assertArrayEquals(expectedPixels, layer.pixels().data());
            });
        } finally {
            runOnFxAndWait(() -> {
                if (mw2Ref.get() != null) {
                    mw2Ref.get().dispose();
                }
            });
            ctx2.taskRunner().shutdown();
        }
    }

    private static MouseEvent mouseEvent(
            javafx.event.EventType<MouseEvent> type, double x, double y) {
        return new MouseEvent(
                type, x, y, x, y, MouseButton.PRIMARY, 1,
                false, false, false, false,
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
        boolean recoverOnStartup;
        Function<FilterPreviewSession<?>, Optional<?>> filterResponder = s -> Optional.empty();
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
            return recoverOnStartup;
        }
        @SuppressWarnings("unchecked")
        @Override public <P> Optional<P> promptFilter(Window owner, FilterPreviewSession<P> session) {
            return (Optional<P>) filterResponder.apply(session);
        }
    }
}
