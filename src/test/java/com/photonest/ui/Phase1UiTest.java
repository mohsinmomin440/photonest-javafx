package com.photonest.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.history.LayerPropertyEdit;
import com.photonest.history.LayerStructureEdit;
import com.photonest.io.ImageExporter;
import com.photonest.io.ImageReader;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.tool.HandTool;
import com.photonest.tool.Tool;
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
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.geometry.Point2D;
import javafx.scene.Scene;
import javafx.scene.control.Tab;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Phase1UiTest {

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
    void newDocumentDialogValidatesPresetsLimitsAndBackgrounds() throws Exception {
        runOnFxAndWait(() -> {
            NewDocumentDialog dialog = new NewDocumentDialog(null);
            assertFalse(dialog.createButton().isDisabled());
            assertEquals("1920", dialog.widthField().getText());
            assertEquals("1080", dialog.heightField().getText());

            dialog.presetCombo().getSelectionModel().select(NewDocumentDialog.PRESETS.get(2));
            assertEquals("1080", dialog.widthField().getText());
            assertEquals("1080", dialog.heightField().getText());

            dialog.widthField().setText("0");
            assertTrue(dialog.createButton().isDisabled());
            assertTrue(dialog.errorLabel().isVisible());

            dialog.widthField().setText("8193");
            assertTrue(dialog.createButton().isDisabled());

            dialog.widthField().setText("7000");
            dialog.heightField().setText("7000");
            assertTrue(dialog.createButton().isDisabled());

            dialog.widthField().setText("abc");
            assertTrue(dialog.createButton().isDisabled());

            dialog.widthField().setText("640");
            dialog.heightField().setText("480");
            assertFalse(dialog.createButton().isDisabled());
            assertFalse(dialog.errorLabel().isVisible());

            dialog.transparentRadio().setSelected(true);
            NewDocumentDialog.Result transparentResult =
                    new NewDocumentDialog.Result(4, 4, NewDocumentDialog.BackgroundKind.TRANSPARENT, 0);
            Document doc = transparentResult.createDocument();
            assertEquals(1, doc.layerCount());
            assertEquals(0, ((RasterLayer) doc.layer(0)).pixels().data()[0]);
        });
    }

    @Test
    void exportDialogDisablesQualityForPngAndValidatesDestination(@TempDir Path tempDir) throws Exception {
        runOnFxAndWait(() -> {
            Path initialPng = tempDir.resolve("sample.png");
            ExportDialog dialog = new ExportDialog(
                    null, "sample", tempDir, initialPng, ImageExporter.Format.PNG, true);

            assertTrue(dialog.saveNoticeLabel().isVisible());
            assertTrue(dialog.qualitySlider().isDisabled());
            assertFalse(dialog.exportButton().isDisabled());

            dialog.formatCombo().getSelectionModel().select(ImageExporter.Format.JPG);
            assertFalse(dialog.qualitySlider().isDisabled());
            assertTrue(dialog.pathField().getText().endsWith(".jpg"));

            dialog.pathField().setText("");
            assertTrue(dialog.exportButton().isDisabled());
            assertTrue(dialog.errorLabel().isVisible());

            dialog.pathField().setText(tempDir.resolve("missing-dir").resolve("out.jpg").toString());
            assertTrue(dialog.exportButton().isDisabled());

            dialog.pathField().setText(tempDir.resolve("valid.jpg").toString());
            assertFalse(dialog.exportButton().isDisabled());

            ExportDialog exportOnly = new ExportDialog(
                    null, "export", tempDir, null, ImageExporter.Format.PNG, false);
            assertFalse(exportOnly.saveNoticeLabel().isVisible());
        });
    }

    @Test
    void mainWindowManagesTabsRecentFilesCanvasAndAsyncFileOpenExport(@TempDir Path tempDir) throws Exception {
        Path pngPath = tempDir.resolve("photo.png");
        PixelImage sampleImg = new PixelImage(16, 12);
        Arrays.fill(sampleImg.data(), 0xCC336699);
        ImageExporter.exportPng(sampleImg, pngPath);

        Path layerPath = tempDir.resolve("overlay.png");
        PixelImage layerImg = new PixelImage(8, 6);
        Arrays.fill(layerImg.data(), 0xFFDD4422);
        ImageExporter.exportPng(layerImg, layerPath);

        Path corruptPath = tempDir.resolve("corrupt.png");
        Files.writeString(corruptPath, "not-a-valid-png");

        Path exportJpgPath = tempDir.resolve("exported.jpg");

        StubPrompter prompter = new StubPrompter();
        prompter.newDocResult = Optional.of(
                new NewDocumentDialog.Result(40, 30, NewDocumentDialog.BackgroundKind.WHITE, 0xFFFFFFFF));

        EditorContext context = new EditorContext();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();
        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);
                mw.resize(1100, 700);
                mw.layout();

                // Compatibility constructor check
                MainWindow compat = new MainWindow(new SimpleStringProperty("Initial"));
                assertEquals("Initial", compat.context().statusMessage());
                compat.dispose();

                // Empty state -> New document
                mw.actions().newDocument();
                assertEquals(1, context.sessions().size());
                assertEquals(1, mw.tabPane().getTabs().size());
                Tab docTab = mw.tabPane().getTabs().get(0);
                assertFalse(docTab.getText().endsWith(" *"));

                // Dirty state shows '*' on tab title
                DocumentSession created = context.activeSession();
                created.history().execute(LayerPropertyEdit.rename(
                        created.document().activeLayerId(), "Background", "Paper"));
                assertTrue(docTab.getText().endsWith(" *"));

                CanvasView canvasView = mw.activeCanvasView();
                assertNotNull(canvasView);
                canvasView.renderNow();
                canvasView.zoomTo(2.5);
                assertEquals(2.5, created.zoom(), 1e-6);

                // Open valid PNG asynchronously
                mw.actions().openFile(pngPath);
            });

            waitUntilFx(() -> context.sessions().size() == 2 && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                DocumentSession opened = context.activeSession();
                assertEquals(16, opened.document().width());
                assertEquals(12, opened.document().height());
                assertEquals(pngPath.toAbsolutePath().normalize(), context.recentFiles().get(0));

                // Open second image as layer at (0,0) with its own dimensions
                windowRef.get().actions().openFileAsLayer(layerPath, opened);
            });

            waitUntilFx(() -> context.activeSession().document().layerCount() == 2
                    && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                DocumentSession opened = context.activeSession();
                RasterLayer added = (RasterLayer) opened.document().layer(1);
                assertEquals(0, added.offsetX());
                assertEquals(0, added.offsetY());
                assertEquals(8, added.pixels().width());
                assertEquals(6, added.pixels().height());
                assertTrue(opened.isDirty());

                // Export as JPG (must NOT clear dirty state or hijack filePath / title)
                Path beforeExportPath = opened.filePath();
                String beforeExportTitle = opened.title();
                prompter.exportResult = Optional.of(
                        new ExportDialog.Result(exportJpgPath, ImageExporter.Format.JPG, 0.90));
                windowRef.get().actions().exportImage();
            });

            waitUntilFx(() -> Files.exists(exportJpgPath) && !context.taskRunner().isRunning());
            runOnFxAndWait(() -> {
                DocumentSession opened = context.activeSession();
                assertTrue(opened.isDirty(), "Export must leave document dirty");
                assertEquals(pngPath.toAbsolutePath().normalize(), opened.filePath());
                assertEquals("photo.png", opened.title());
            });
            PixelImage exportedReadBack = ImageReader.read(exportJpgPath);
            assertEquals(16, exportedReadBack.width());
            assertEquals(12, exportedReadBack.height());

            // Corrupt file triggers error prompt and does not crash or remove existing tabs
            runOnFxAndWait(() -> windowRef.get().actions().openFile(corruptPath));
            waitUntilFx(() -> !prompter.errors.isEmpty() && !context.taskRunner().isRunning());
            assertEquals(2, context.sessions().size());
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
    void layersPanelHandlesOrderingOpacityDragLockMergeDownAndUndoRedo() throws Exception {
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);

                Document doc = new Document(12, 12);
                PixelImage lowerImg = new PixelImage(12, 12);
                Arrays.fill(lowerImg.data(), 0xFF224466);
                RasterLayer lower = new RasterLayer("Lower", lowerImg);

                PixelImage upperImg = new PixelImage(12, 12);
                Arrays.fill(upperImg.data(), 0x80EE5522);
                RasterLayer upper = new RasterLayer("Upper", upperImg);

                doc.addLayer(0, lower);
                doc.addLayer(1, upper);
                doc.setActiveLayerId(upper.id());

                DocumentSession session = new DocumentSession(doc, "Layered");
                context.addAndActivateSession(session);

                LayersPanel panel = mw.layersPanel();
                // Top layer displayed first
                assertEquals(List.of(upper, lower), List.copyOf(panel.layerListView().getItems()));
                assertEquals(1, LayersPanel.toModelIndex(0, 2));
                assertEquals(0, LayersPanel.toVisualIndex(1, 2));

                // Blend mode edit + undo/redo
                panel.blendModeCombo().getSelectionModel().select(BlendMode.MULTIPLY);
                assertEquals(BlendMode.MULTIPLY, upper.blendMode());
                session.history().undo();
                assertEquals(BlendMode.NORMAL, upper.blendMode());
                assertEquals(BlendMode.NORMAL, panel.blendModeCombo().getValue());
                session.history().redo();
                assertEquals(BlendMode.MULTIPLY, upper.blendMode());

                // Opacity slider drag -> live preview without pushing intermediate steps, 1 edit on release
                int historySizeBeforeDrag = session.history().size();
                panel.opacitySlider().setValueChanging(true);
                panel.opacitySlider().setValue(75.0);
                panel.opacitySlider().setValue(50.0);
                panel.opacitySlider().setValue(40.0);
                assertEquals(0.40, upper.opacity(), 1e-6);
                assertEquals(historySizeBeforeDrag, session.history().size());

                panel.opacitySlider().setValueChanging(false);
                assertEquals(historySizeBeforeDrag + 1, session.history().size());
                assertEquals(0.40, upper.opacity(), 1e-6);

                session.history().undo();
                assertEquals(1.0, upper.opacity(), 1e-6);
                assertEquals(100.0, panel.opacitySlider().getValue(), 1e-3);

                // Move up / down / duplicate / add / delete + undo
                panel.moveActiveLayerDown();
                assertEquals(List.of(lower, upper), List.copyOf(panel.layerListView().getItems()));
                assertEquals(List.of(upper, lower), doc.layers());
                panel.moveActiveLayerUp();
                assertEquals(List.of(upper, lower), List.copyOf(panel.layerListView().getItems()));

                panel.duplicateActiveLayer();
                assertEquals(3, doc.layerCount());
                assertEquals("Upper copy", doc.activeLayer().orElseThrow().name());
                session.history().undo();
                assertEquals(2, doc.layerCount());

                panel.addNewLayer();
                assertEquals(3, doc.layerCount());
                panel.deleteActiveLayer();
                assertEquals(2, doc.layerCount());
                doc.setActiveLayerId(upper.id());

                // Lock rules (L02)
                panel.toggleActiveLayerLock();
                assertTrue(upper.locked());
                assertTrue(panel.deleteLayerButton().isDisabled());
                assertTrue(panel.mergeDownButton().isDisabled());

                // Invoking via actions sets explanatory status message
                mw.actions().deleteLayer();
                assertTrue(context.statusMessage().toLowerCase().contains("locked"));
                mw.actions().mergeDown();
                assertTrue(context.statusMessage().toLowerCase().contains("unlock"));
                assertEquals(2, doc.layerCount());

                // Unlock restores merge-down and delete
                panel.toggleActiveLayerLock();
                assertFalse(upper.locked());
                assertFalse(panel.deleteLayerButton().isDisabled());
                assertFalse(panel.mergeDownButton().isDisabled());

                // Hidden lower blocks merge down with clear status message
                session.history().execute(LayerPropertyEdit.visibility(lower.id(), true, false));
                assertTrue(panel.mergeDownButton().isDisabled());
                mw.actions().mergeDown();
                assertTrue(context.statusMessage().toLowerCase().contains("hidden"));
                session.history().undo();
                assertTrue(lower.visible());

                // Merge down (L04) + undo restores exact two layers
                mw.actions().mergeDown();
                assertEquals(1, doc.layerCount());
                session.history().undo();
                assertEquals(2, doc.layerCount());
                assertEquals(upper.id(), doc.activeLayerId());

                // 3-layer non-Normal merge rules: incompatible blend blocked cleanly, empty merge allowed
                Document threeDoc = new Document(4, 4);
                PixelImage basePx = new PixelImage(4, 4);
                Arrays.fill(basePx.data(), 0xFFFF0000);
                RasterLayer l0 = new RasterLayer("L0", basePx);
                PixelImage midPx = new PixelImage(4, 4);
                Arrays.fill(midPx.data(), 0x80FFFFFF);
                RasterLayer l1 = new RasterLayer("L1", midPx);
                PixelImage topPx = new PixelImage(4, 4);
                Arrays.fill(topPx.data(), 0xFF0000FF);
                RasterLayer l2 = new RasterLayer("L2", topPx);
                l2.setBlendMode(BlendMode.MULTIPLY);
                threeDoc.addLayer(0, l0);
                threeDoc.addLayer(1, l1);
                threeDoc.addLayer(2, l2);
                threeDoc.setActiveLayerId(l2.id());
                DocumentSession threeSession = new DocumentSession(threeDoc, "Three");
                context.addAndActivateSession(threeSession);

                assertTrue(panel.mergeDownButton().isDisabled());
                mw.actions().mergeDown();
                assertEquals(3, threeDoc.layerCount());
                assertTrue(context.statusMessage().toLowerCase().contains("semi-transparent"));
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
    void dirtyClosePromptsRespectCancelDontSaveAndAbortedSave(@TempDir Path tempDir) throws Exception {
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);

                Document cleanDoc = new Document(10, 10);
                RasterLayer cleanLayer = new RasterLayer("Clean", new PixelImage(10, 10));
                cleanDoc.addLayer(0, cleanLayer);
                cleanDoc.setActiveLayerId(cleanLayer.id());
                DocumentSession cleanSession = new DocumentSession(cleanDoc, "CleanDoc");
                context.addAndActivateSession(cleanSession);

                Document doc = new Document(10, 10);
                RasterLayer layer = new RasterLayer("Base", new PixelImage(10, 10));
                doc.addLayer(0, layer);
                doc.setActiveLayerId(layer.id());
                DocumentSession dirtySession = new DocumentSession(doc, "DirtyDoc");
                dirtySession.history().execute(LayerPropertyEdit.rename(layer.id(), "Base", "Edited"));
                context.addAndActivateSession(dirtySession);
                assertTrue(dirtySession.isDirty());

                // Cancel keeps BOTH dirty and clean tabs open
                prompter.unsavedDecision = EditorActions.UnsavedDecision.CANCEL;
                assertFalse(mw.confirmCloseAllTabs());
                assertEquals(2, context.sessions().size());

                // Save chosen in prompt, then ExportDialog cancelled -> aborts closing, keeps both tabs!
                prompter.unsavedDecision = EditorActions.UnsavedDecision.SAVE;
                prompter.exportResult = Optional.empty();
                assertFalse(mw.confirmCloseAllTabs());
                assertEquals(2, context.sessions().size());

                // Don't Save closes both tabs cleanly
                prompter.unsavedDecision = EditorActions.UnsavedDecision.DONT_SAVE;
                assertTrue(mw.confirmCloseAllTabs());
                assertTrue(context.sessions().isEmpty());

                // Save chosen with valid file saves asynchronously and closes tab
                Document doc2 = new Document(10, 10);
                RasterLayer layer2 = new RasterLayer("L", new PixelImage(10, 10));
                doc2.addLayer(0, layer2);
                doc2.setActiveLayerId(layer2.id());
                DocumentSession dirty2 = new DocumentSession(doc2, "SaveOnClose");
                dirty2.history().execute(LayerStructureEdit.addLayer(
                        1, new RasterLayer("Top", new PixelImage(10, 10)), layer2.id()));
                context.addAndActivateSession(dirty2);

                Path savedOut = tempDir.resolve("closed-saved.png");
                prompter.unsavedDecision = EditorActions.UnsavedDecision.SAVE;
                prompter.exportResult = Optional.of(
                        new ExportDialog.Result(savedOut, ImageExporter.Format.PNG, 0.90));
                mw.actions().requestCloseTab(dirty2);
            });

            waitUntilFx(() -> context.sessions().isEmpty() && !context.taskRunner().isRunning());
            assertTrue(Files.exists(tempDir.resolve("closed-saved.png")));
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
    void shortcutsDoNotFireSingleKeysWhenTextInputHasFocus() throws Exception {
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);

                Document doc = new Document(20, 20);
                RasterLayer layer = new RasterLayer("Base", new PixelImage(20, 20));
                doc.addLayer(0, layer);
                doc.setActiveLayerId(layer.id());
                context.addAndActivateSession(new DocumentSession(doc, "Doc"));

                // Switch temporarily to another tool to prove H switches back when canvas focused
                Tool customTool = new Tool() {
                    @Override
                    public String id() {
                        return "dummy";
                    }

                    @Override
                    public void onPress(com.photonest.tool.ToolEvent e, com.photonest.tool.ToolContext c) {}

                    @Override
                    public void onDrag(com.photonest.tool.ToolEvent e, com.photonest.tool.ToolContext c) {}

                    @Override
                    public void onRelease(com.photonest.tool.ToolEvent e, com.photonest.tool.ToolContext c) {}
                };
                context.setActiveTool(customTool);

                TextField textField = new TextField();
                ((VBox) mw.getTop()).getChildren().add(textField);
                new Scene(mw, 1100, 700);
                mw.resize(1100, 700);
                mw.layout();

                KeyEvent hOnTextField = new KeyEvent(
                        textField,
                        textField,
                        KeyEvent.KEY_PRESSED,
                        "h",
                        "H",
                        KeyCode.H,
                        false,
                        false,
                        false,
                        false);
                boolean handledInText = Shortcuts.handleKeyPressed(
                        hOnTextField, textField, mw.actions(), mw.activeCanvasView());
                assertFalse(handledInText);
                assertSame(customTool, context.activeTool());

                CanvasView canvas = mw.activeCanvasView();
                KeyEvent hOnCanvas = new KeyEvent(
                        canvas,
                        canvas,
                        KeyEvent.KEY_PRESSED,
                        "h",
                        "H",
                        KeyCode.H,
                        false,
                        false,
                        false,
                        false);
                boolean handledOnCanvas = Shortcuts.handleKeyPressed(
                        hOnCanvas, canvas, mw.actions(), canvas);
                assertTrue(handledOnCanvas);
                assertTrue(context.activeTool() instanceof HandTool);

                // Ctrl+= zooms in
                double beforeZoom = canvas.session().zoom();
                KeyEvent zoomInKey = new KeyEvent(
                        canvas,
                        canvas,
                        KeyEvent.KEY_PRESSED,
                        "",
                        "=",
                        KeyCode.EQUALS,
                        false,
                        true,
                        false,
                        false);
                assertTrue(Shortcuts.handleKeyPressed(zoomInKey, canvas, mw.actions(), canvas));
                assertTrue(canvas.session().zoom() > beforeZoom);

                // CanvasView Ctrl+Wheel zoom at pointer keeps doc point stationary
                double ptrX = 250.0;
                double ptrY = 180.0;
                Point2D docBeforeWheel = canvas.viewTransform().viewToDoc(ptrX, ptrY);
                canvas.fireEvent(new ScrollEvent(
                        ScrollEvent.SCROLL,
                        ptrX,
                        ptrY,
                        ptrX,
                        ptrY,
                        false,
                        true,
                        false,
                        false,
                        false,
                        false,
                        0.0,
                        40.0,
                        0.0,
                        40.0,
                        ScrollEvent.HorizontalTextScrollUnits.NONE,
                        0.0,
                        ScrollEvent.VerticalTextScrollUnits.NONE,
                        0.0,
                        0,
                        null));
                Point2D docAfterWheel = canvas.viewTransform().viewToDoc(ptrX, ptrY);
                assertEquals(docBeforeWheel.getX(), docAfterWheel.getX(), 1e-6);
                assertEquals(docBeforeWheel.getY(), docAfterWheel.getY(), 1e-6);

                // CanvasView HandTool drag pans viewport
                double panBeforeX = canvas.session().panX();
                double panBeforeY = canvas.session().panY();
                canvas.fireEvent(new MouseEvent(
                        MouseEvent.MOUSE_PRESSED,
                        100,
                        100,
                        100,
                        100,
                        MouseButton.PRIMARY,
                        1,
                        false,
                        false,
                        false,
                        false,
                        true,
                        false,
                        false,
                        false,
                        false,
                        false,
                        null));
                canvas.fireEvent(new MouseEvent(
                        MouseEvent.MOUSE_DRAGGED,
                        135,
                        120,
                        135,
                        120,
                        MouseButton.PRIMARY,
                        1,
                        false,
                        false,
                        false,
                        false,
                        true,
                        false,
                        false,
                        false,
                        false,
                        false,
                        null));
                canvas.fireEvent(new MouseEvent(
                        MouseEvent.MOUSE_RELEASED,
                        135,
                        120,
                        135,
                        120,
                        MouseButton.PRIMARY,
                        1,
                        false,
                        false,
                        false,
                        false,
                        false,
                        false,
                        false,
                        false,
                        false,
                        false,
                        null));
                assertEquals(panBeforeX + 35.0, canvas.session().panX(), 1e-6);
                assertEquals(panBeforeY + 20.0, canvas.session().panY(), 1e-6);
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
            if (cause instanceof Exception ex) {
                throw ex;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new RuntimeException(cause);
        }
    }

    private static void waitUntilFx(FxBooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            AtomicBoolean result = new AtomicBoolean();
            runOnFxAndWait(() -> result.set(condition.get()));
            if (result.get()) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting for JavaFX condition");
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    @FunctionalInterface
    private interface FxBooleanSupplier {
        boolean get();
    }

    private static final class StubPrompter implements EditorActions.UiPrompter {

        Optional<NewDocumentDialog.Result> newDocResult = Optional.empty();
        List<Path> openPaths = List.of();
        Optional<ExportDialog.Result> exportResult = Optional.empty();
        EditorActions.UnsavedDecision unsavedDecision = EditorActions.UnsavedDecision.CANCEL;
        final List<String> errors = new ArrayList<>();

        @Override
        public Optional<NewDocumentDialog.Result> promptNewDocument(Window owner) {
            return newDocResult;
        }

        @Override
        public List<Path> chooseOpenImages(Window owner, Path initialDirectory, boolean allowMultiple) {
            return openPaths;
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
            return unsavedDecision;
        }

        @Override
        public void showError(Window owner, String title, String header, String message) {
            errors.add(title + ": " + message);
        }

        @Override
        public void showAbout(Window owner) {}
    }
}
