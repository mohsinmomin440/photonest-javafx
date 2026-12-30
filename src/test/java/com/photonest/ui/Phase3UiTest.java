package com.photonest.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.AffineTransformer;
import com.photonest.engine.Compositor;
import com.photonest.engine.Resampler;
import com.photonest.history.SelectionEdit;
import com.photonest.io.ImageExporter;
import com.photonest.selection.SelectionOps;
import com.photonest.selection.SelectionShapes;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.tool.CropTool;
import com.photonest.tool.FreeTransformTool;
import com.photonest.tool.HandTool;
import com.photonest.tool.LassoTool;
import com.photonest.tool.MagicWandTool;
import com.photonest.tool.MarqueeTool;
import com.photonest.tool.MoveTool;
import com.photonest.tool.OverlayShape;
import com.photonest.tool.PolygonLassoTool;
import com.photonest.tool.ToolOptions;
import com.photonest.tool.ToolRegistry;
import com.photonest.ui.canvas.CanvasView;
import com.photonest.ui.dialog.CanvasSizeDialog;
import com.photonest.ui.dialog.ExportDialog;
import com.photonest.ui.dialog.FillDialog;
import com.photonest.ui.dialog.ImageSizeDialog;
import com.photonest.ui.dialog.NewDocumentDialog;
import com.photonest.ui.dialog.SelectionModifyDialog;
import com.photonest.ui.panel.ToolOptionsBar;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javafx.application.Platform;
import javafx.scene.Cursor;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextField;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class Phase3UiTest {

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
    void marchingAntsRenderAnimateClearAndStatusBarUpdatesOnStructureChanges() throws Exception {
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

                Document doc = new Document(40, 30);
                PixelImage base = new PixelImage(40, 30);
                Arrays.fill(base.data(), 0xFF335577);
                RasterLayer layer = new RasterLayer("Base", base);
                doc.addLayer(0, layer);
                doc.setActiveLayerId(layer.id());

                DocumentSession session = new DocumentSession(doc, "AntsDoc");
                context.addAndActivateSession(session);
                CanvasView canvas = mw.activeCanvasView();
                canvas.resize(400, 300);
                canvas.layout();
                canvas.zoomTo(2.0);
                session.setPanX(20.0);
                session.setPanY(20.0);
                canvas.renderNow();

                assertEquals("40 x 30", mw.statusBar().dimensionsLabel().getText());
                assertTrue(canvas.cachedSelectionOutline().isEmpty());

                // Create rectangular selection and verify cached outline + rendered ants
                Selection rectSel = SelectionShapes.rectangle(40, 30, new Rect(5, 5, 10, 10), 0.0);
                session.history().execute(new SelectionEdit("Rect", null, rectSel));
                assertFalse(canvas.cachedSelectionOutline().isEmpty());
                canvas.renderNow();

                SnapshotParameters params = new SnapshotParameters();
                params.setFill(Color.TRANSPARENT);
                WritableImage snap1 = canvas.overlayCanvas().snapshot(params, null);
                PixelReader r1 = snap1.getPixelReader();
                int edgeVx = (int) Math.round(canvas.viewTransform().docToViewX(5.0));
                int edgeVy = (int) Math.round(canvas.viewTransform().docToViewY(10.0));
                assertNotEquals(0, r1.getArgb(edgeVx, edgeVy) >>> 24, "Expected marching ants pixel on selection border");
                assertEquals(0, r1.getArgb(2, 2) >>> 24, "Expected transparent pixel outside selection");

                double phaseBefore = canvas.marchingAntsPhase();
                try {
                    Thread.sleep(25);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                canvas.renderNow();
                assertTrue(canvas.marchingAntsPhase() > phaseBefore, "Expected marching ants dash offset to advance");

                // Deselect clears cached outline & overlay canvas
                mw.actions().deselect();
                assertNull(doc.selection());
                assertTrue(canvas.cachedSelectionOutline().isEmpty());
                canvas.renderNow();
                WritableImage snap2 = canvas.overlayCanvas().snapshot(params, null);
                assertEquals(0, snap2.getPixelReader().getArgb(edgeVx, edgeVy) >>> 24);

                // Rotate 90 CW updates StatusBar dimensions label immediately
                mw.actions().transformDocumentOrtho(
                        "Rotate 90° CW", AffineTransformer.OrthoTransform.ROTATE_90_CW);
                assertEquals("30 x 40", mw.statusBar().dimensionsLabel().getText());
            });
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    @Test
    void phase3DialogsValidateAndExecuteWithHistoryUndo() throws Exception {
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                // ImageSizeDialog validation + aspect ratio + unit conversion
                ImageSizeDialog imgDialog = new ImageSizeDialog(null, 200, 100);
                assertTrue(imgDialog.maintainAspectCheckBox().isSelected());
                assertFalse(imgDialog.resizeButton().isDisabled());

                imgDialog.widthField().setText("400");
                assertEquals("200", imgDialog.heightField().getText());
                assertEquals(Resampler.Method.BICUBIC, imgDialog.methodCombo().getValue());

                imgDialog.widthField().setText("100");
                assertEquals("50", imgDialog.heightField().getText());
                assertEquals(Resampler.Method.AREA_AVERAGE, imgDialog.methodCombo().getValue());

                imgDialog.unitCombo().getSelectionModel().select(ImageSizeDialog.Unit.PERCENT);
                assertEquals("50", imgDialog.widthField().getText());
                assertEquals("50", imgDialog.heightField().getText());
                imgDialog.unitCombo().getSelectionModel().select(ImageSizeDialog.Unit.PIXELS);
                assertEquals("100", imgDialog.widthField().getText());

                imgDialog.widthField().setText("0");
                assertTrue(imgDialog.resizeButton().isDisabled());
                imgDialog.widthField().setText("8193");
                assertTrue(imgDialog.resizeButton().isDisabled());
                imgDialog.maintainAspectCheckBox().setSelected(false);
                imgDialog.widthField().setText("7000");
                imgDialog.heightField().setText("7000");
                assertTrue(imgDialog.resizeButton().isDisabled());

                // CanvasSizeDialog 3x3 anchor grid + validation
                CanvasSizeDialog canvasDialog = new CanvasSizeDialog(null, 100, 80, 0xFFFF0000, 0xFF00FF00);
                assertFalse(canvasDialog.resizeButton().isDisabled());
                canvasDialog.widthField().setText("140");
                canvasDialog.heightField().setText("100");
                CanvasSizeDialog.Result centered = canvasDialog.buildResultOrNull();
                assertNotNull(centered);
                assertEquals(20, centered.anchorX());
                assertEquals(10, centered.anchorY());

                canvasDialog.anchorButton(0, 0).fire();
                CanvasSizeDialog.Result topLeft = canvasDialog.buildResultOrNull();
                assertEquals(0, topLeft.anchorX());
                assertEquals(0, topLeft.anchorY());

                canvasDialog.anchorButton(2, 2).fire();
                canvasDialog.fillCombo().getSelectionModel().select(CanvasSizeDialog.ExtensionFill.FOREGROUND);
                CanvasSizeDialog.Result bottomRight = canvasDialog.buildResultOrNull();
                assertEquals(40, bottomRight.anchorX());
                assertEquals(20, bottomRight.anchorY());
                assertEquals(0xFFFF0000, bottomRight.fillArgb());

                canvasDialog.widthField().setText("-5");
                assertTrue(canvasDialog.resizeButton().isDisabled());

                // SelectionModifyDialog validation
                SelectionModifyDialog featherDlg = new SelectionModifyDialog(null, SelectionModifyDialog.Mode.FEATHER);
                assertFalse(featherDlg.applyButton().isDisabled());
                featherDlg.radiusField().setText("2.5");
                assertEquals(2.5, featherDlg.parseRadiusOrNull(), 1e-6);
                featherDlg.radiusField().setText("-1");
                assertTrue(featherDlg.applyButton().isDisabled());

                SelectionModifyDialog expandDlg = new SelectionModifyDialog(null, SelectionModifyDialog.Mode.EXPAND);
                expandDlg.radiusField().setText("0");
                assertTrue(expandDlg.applyButton().isDisabled());
                expandDlg.radiusField().setText("2.5");
                assertTrue(expandDlg.applyButton().isDisabled());
                expandDlg.radiusField().setText("4");
                assertFalse(expandDlg.applyButton().isDisabled());
                assertEquals(4.0, expandDlg.parseRadiusOrNull(), 1e-6);

                // FillDialog
                FillDialog fillDlg = new FillDialog(null, 0xFFAA1122, 0xFF334455);
                fillDlg.sourceCombo().getSelectionModel().select(FillDialog.Source.BACKGROUND);
                fillDlg.opacitySlider().setValue(50.0);
                FillDialog.Result fillRes = fillDlg.buildResult();
                assertEquals(0xFF334455, fillRes.fillArgb());
                assertEquals(0.50, fillRes.opacity(), 1e-6);

                // Wire MainWindow and run async Image Size + synchronous Canvas Size + Selection Modify
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);

                Document doc = new Document(12, 8);
                PixelImage base = new PixelImage(12, 8);
                Arrays.fill(base.data(), 0xFF2266AA);
                RasterLayer layer = new RasterLayer("Bg", base);
                doc.addLayer(0, layer);
                doc.setActiveLayerId(layer.id());
                DocumentSession session = new DocumentSession(doc, "DialogsDoc");
                context.addAndActivateSession(session);

                prompter.canvasSizeResult = Optional.of(new CanvasSizeDialog.Result(20, 16, 4, 4, 0xFFFFFFFF));
                mw.actions().canvasSize();
                assertEquals(20, doc.width());
                assertEquals(16, doc.height());
                assertEquals("20 x 16", mw.statusBar().dimensionsLabel().getText());
                session.history().undo();
                assertEquals(12, doc.width());
                assertEquals(8, doc.height());
                assertEquals("12 x 8", mw.statusBar().dimensionsLabel().getText());

                // Selection modify via async TaskRunner action
                Selection sel = SelectionShapes.rectangle(12, 8, new Rect(3, 2, 4, 4), 0.0);
                session.history().execute(new SelectionEdit("Rect", null, sel));
                prompter.selectionModifyResult = Optional.of(2.0);
                mw.actions().modifySelection(SelectionModifyDialog.Mode.EXPAND);
            });

            waitUntilFx(() -> {
                Document d = context.activeSession().document();
                return d.selection() != null
                        && new Rect(1, 0, 8, 8).equals(d.selection().bounds())
                        && !context.taskRunner().isRunning();
            });

            runOnFxAndWait(() -> {
                MainWindow mw = windowRef.get();
                DocumentSession session = context.activeSession();
                Document doc = session.document();
                session.history().undo();
                assertEquals(new Rect(3, 2, 4, 4), doc.selection().bounds());

                // Async Image Size via TaskRunner
                prompter.imageSizeResult = Optional.of(new ImageSizeDialog.Result(24, 16, Resampler.Method.BILINEAR));
                mw.actions().imageSize();
            });

            waitUntilFx(() -> context.activeSession().document().width() == 24
                    && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                MainWindow mw = windowRef.get();
                DocumentSession session = context.activeSession();
                Document doc = session.document();
                assertEquals(24, doc.width());
                assertEquals(16, doc.height());
                assertEquals("24 x 16", mw.statusBar().dimensionsLabel().getText());

                mw.actions().undo();
                assertEquals(12, doc.width());
                assertEquals(8, doc.height());
                assertEquals("12 x 8", mw.statusBar().dimensionsLabel().getText());
            });
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    @Test
    void clipboardCutCopyPasteClearAndFillRespectFeatheredInvertedSelectionAndSystemClipboard()
            throws Exception {
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);

                Document doc = new Document(32, 32);
                PixelImage base = new PixelImage(32, 32);
                Arrays.fill(base.data(), 0xFF102030);
                int[] initialPixels = base.data().clone();
                RasterLayer layer = new RasterLayer("Base", base);
                doc.addLayer(0, layer);
                doc.setActiveLayerId(layer.id());
                DocumentSession session = new DocumentSession(doc, "SelClipDoc");
                context.addAndActivateSession(session);
                CanvasView canvas = mw.activeCanvasView();

                // Feathered ellipse selection + invert -> Fill inside inverted feathered ellipse
                Selection ellipse = SelectionShapes.ellipse(32, 32, new Rect(8, 8, 16, 16), 1.5);
                session.history().execute(new SelectionEdit("Ellipse", null, ellipse));
                assertTrue(Shortcuts.handleKeyPressed(
                        shortcutKey(canvas, KeyCode.I, true), canvas, mw.actions(), canvas));
                Selection inverted = doc.selection();
                assertNotNull(inverted);
                assertEquals(255, inverted.coverage(0, 0));
                assertEquals(0, inverted.coverage(16, 16));

                prompter.fillResult = Optional.of(new FillDialog.Result(0xFFFF0000, 1.0));
                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(canvas, KeyCode.DELETE, true), canvas, mw.actions(), canvas));
                // Outside ellipse (inside inverted selection) is red; center (16,16) stays original
                assertEquals(0xFFFF0000, layer.pixels().data()[0]);
                assertEquals(0xFF102030, layer.pixels().data()[16 * 32 + 16]);
                // Undo Fill restores exact initial pixels
                mw.actions().undo();
                assertArrayEquals(initialPixels, layer.pixels().data());

                // Copy inside feathered selection -> Paste creates new RasterLayer with modulated alpha
                session.history().execute(new SelectionEdit("Feathered", inverted, ellipse));
                assertTrue(Shortcuts.handleKeyPressed(
                        shortcutKey(canvas, KeyCode.C, false), canvas, mw.actions(), canvas));
                assertTrue(Shortcuts.handleKeyPressed(
                        shortcutKey(canvas, KeyCode.V, false), canvas, mw.actions(), canvas));
                assertEquals(2, doc.layerCount());
                RasterLayer pasted = (RasterLayer) doc.activeLayer().orElseThrow();
                assertTrue(pasted.name().startsWith("Pasted Layer"));
                int edgeDocX = 8;
                int edgeDocY = 16;
                int edgeCov = ellipse.coverage(edgeDocX, edgeDocY);
                assertTrue(edgeCov > 0 && edgeCov < 255, "Expected feathered boundary coverage");
                int edgePasted = pasted.pixels().data()[(edgeDocY - pasted.offsetY()) * pasted.pixels().width()
                        + (edgeDocX - pasted.offsetX())];
                int expectedEdgeA = (255 * edgeCov + 127) / 255;
                assertEquals(expectedEdgeA, (edgePasted >>> 24) & 0xFF);
                assertEquals(0x102030, edgePasted & 0x00FFFFFF);

                // Undo Paste removes pasted layer and restores active layer
                mw.actions().undo();
                assertEquals(1, doc.layerCount());
                assertEquals(layer.id(), doc.activeLayerId());

                // Clear (Delete) inside feathered selection reduces alpha by (255 - maskVal)
                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(canvas, KeyCode.DELETE, false), canvas, mw.actions(), canvas));
                int clearedEdgeA = (layer.pixels().data()[edgeDocY * 32 + edgeDocX] >>> 24) & 0xFF;
                int expectedRemainingA = (255 * (255 - edgeCov) + 127) / 255;
                assertEquals(expectedRemainingA, clearedEdgeA);
                assertEquals(0xFF102030, layer.pixels().data()[0]);
                mw.actions().undo();
                assertArrayEquals(initialPixels, layer.pixels().data());

                // Cut (Ctrl+X) copies and clears atomically, and undo restores
                assertTrue(Shortcuts.handleKeyPressed(
                        shortcutKey(canvas, KeyCode.X, false), canvas, mw.actions(), canvas));
                assertEquals(expectedRemainingA, (layer.pixels().data()[edgeDocY * 32 + edgeDocX] >>> 24) & 0xFF);
                mw.actions().undo();
                assertArrayEquals(initialPixels, layer.pixels().data());

                // External JavaFX Image round-trip (PixelReader without javafx-swing)
                WritableImage externalImg = new WritableImage(6, 5);
                int[] externalPixels = new int[30];
                for (int i = 0; i < externalPixels.length; i++) {
                    externalPixels[i] = 0xFF11AA44 + i;
                }
                externalImg.getPixelWriter().setPixels(
                        0, 0, 6, 5, PixelFormat.getIntArgbInstance(), externalPixels, 0, 6);
                PixelImage converted = ClipboardOperations.fromFxImage(externalImg);
                assertArrayEquals(externalPixels, converted.data());
                WritableImage roundTrippedFx = ClipboardOperations.toFxImage(converted);
                assertArrayEquals(externalPixels, ClipboardOperations.fromFxImage(roundTrippedFx).data());

                // External clipboard paste via Gateway (simulates image copied from another app)
                ClipboardContent clipContent = new ClipboardContent();
                clipContent.putImage(externalImg);
                assertTrue(Clipboard.getSystemClipboard().setContent(clipContent));
                mw.actions().clipboardOperations().setGateway(new ClipboardOperations.Gateway() {
                    @Override
                    public void write(WritableImage image, String photonestId) {}

                    @Override
                    public String readPhotonestId() {
                        return null;
                    }

                    @Override
                    public javafx.scene.image.Image readImage() {
                        return externalImg;
                    }

                    @Override
                    public boolean isEmpty() {
                        return false;
                    }
                });

                mw.actions().paste();
                assertEquals(2, doc.layerCount());
                RasterLayer sysPasted = (RasterLayer) doc.activeLayer().orElseThrow();
                assertEquals(6, sysPasted.pixels().width());
                assertEquals(5, sysPasted.pixels().height());
                assertArrayEquals(externalPixels, sysPasted.pixels().data());
                mw.actions().undo();
                assertEquals(1, doc.layerCount());

                // Locked layer refuses Cut / Clear / Fill with explanatory status message
                layer.setLocked(true);
                mw.actions().clearSelection();
                assertTrue(context.statusMessage().toLowerCase().contains("locked"));
                assertArrayEquals(initialPixels, layer.pixels().data());
                mw.actions().cut();
                assertTrue(context.statusMessage().toLowerCase().contains("locked"));
                mw.actions().fillSelection();
                assertTrue(context.statusMessage().toLowerCase().contains("locked"));
            });
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    @Test
    void cropOrthoTransformsFlattenAndFreeTransformWorkWithUndoAndCancel() throws Exception {
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);

                Document doc = new Document(20, 14);
                PixelImage base = new PixelImage(20, 14);
                for (int y = 0; y < 14; y++) {
                    for (int x = 0; x < 20; x++) {
                        base.data()[y * 20 + x] = 0xFF000000 | (x << 16) | (y << 8) | ((x + y) & 0xFF);
                    }
                }
                int[] baseSnap = base.data().clone();
                RasterLayer lower = new RasterLayer("Lower", base);

                PixelImage upperPx = new PixelImage(20, 14);
                Arrays.fill(upperPx.data(), 0x80FF4400);
                RasterLayer upper = new RasterLayer("Upper", upperPx);
                upper.setBlendMode(BlendMode.MULTIPLY);

                doc.addLayer(0, lower);
                doc.addLayer(1, upper);
                doc.setActiveLayerId(upper.id());

                DocumentSession session = new DocumentSession(doc, "TransformDoc");
                context.addAndActivateSession(session);
                CanvasView canvas = mw.activeCanvasView();
                canvas.resize(400, 300);
                canvas.layout();
                canvas.zoomTo(1.0);
                session.setPanX(0.0);
                session.setPanY(0.0);
                canvas.renderNow();

                // CropTool drag + Enter commit + undo
                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(canvas, KeyCode.C, false), canvas, mw.actions(), canvas));
                assertEquals(CropTool.ID, context.activeTool().id());
                assertEquals(Cursor.CROSSHAIR, canvas.getCursor());
                ToolOptionsBar optionsBar = mw.toolOptionsBar();
                assertTrue(optionsBar.cropAspectCombo().isVisible());
                assertTrue(optionsBar.applyCropButton().isDisabled());

                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, 4, 3, MouseButton.PRIMARY, false, false));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_DRAGGED, 14, 11, MouseButton.PRIMARY, false, false));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, 14, 11, MouseButton.PRIMARY, false, false));
                assertFalse(optionsBar.applyCropButton().isDisabled());

                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(canvas, KeyCode.ENTER, false), canvas, mw.actions(), canvas));
                assertEquals(10, doc.width());
                assertEquals(8, doc.height());
                assertEquals("10 x 8", mw.statusBar().dimensionsLabel().getText());
                mw.actions().undo();
                assertEquals(20, doc.width());
                assertEquals(14, doc.height());
                assertEquals("20 x 14", mw.statusBar().dimensionsLabel().getText());

                // Rotate 90 CW x4 restores exact dimensions and pixels
                for (int i = 0; i < 4; i++) {
                    mw.actions().transformDocumentOrtho(
                            "Rotate 90° CW", AffineTransformer.OrthoTransform.ROTATE_90_CW);
                }
                assertEquals(20, doc.width());
                assertEquals(14, doc.height());
                assertArrayEquals(baseSnap, ((RasterLayer) doc.layer(0)).pixels().data());

                // Flip Horizontal x2 & Vertical x2 preserve exact pixels
                mw.actions().transformDocumentOrtho("Flip H", AffineTransformer.OrthoTransform.FLIP_HORIZONTAL);
                mw.actions().transformDocumentOrtho("Flip H", AffineTransformer.OrthoTransform.FLIP_HORIZONTAL);
                mw.actions().transformDocumentOrtho("Flip V", AffineTransformer.OrthoTransform.FLIP_VERTICAL);
                mw.actions().transformDocumentOrtho("Flip V", AffineTransformer.OrthoTransform.FLIP_VERTICAL);
                assertArrayEquals(baseSnap, ((RasterLayer) doc.layer(0)).pixels().data());

                // Layer -> Flatten Image + undo
                PixelImage expectedFlat = new Compositor().compositeFull(doc);
                mw.actions().flattenImage();
                assertEquals(1, doc.layerCount());
                assertEquals("Background", doc.layer(0).name());
                assertArrayEquals(expectedFlat.data(), ((RasterLayer) doc.layer(0)).pixels().data());
                mw.actions().undo();
                assertEquals(2, doc.layerCount());

                // Free Transform (Ctrl+T): scale & rotate -> Esc cancels cleanly without history entry
                RasterLayer activeLower = (RasterLayer) doc.layer(0);
                doc.setActiveLayerId(activeLower.id());
                int[] lowerBeforeTransform = activeLower.pixels().data().clone();
                int historySizeBeforeTransform = session.history().size();
                int historyIndexBeforeTransform = session.history().currentIndex();

                assertTrue(Shortcuts.handleKeyPressed(
                        shortcutKey(canvas, KeyCode.T, false), canvas, mw.actions(), canvas));
                assertEquals(FreeTransformTool.ID, context.activeTool().id());
                FreeTransformTool ft = mw.actions().findTool(FreeTransformTool.ID, FreeTransformTool.class);
                assertTrue(ft.isEditing());
                assertFalse(optionsBar.applyTransformButton().isDisabled());
                assertFalse(ft.overlay(canvas.toolContext()).isEmpty());

                // Drag SE corner (20, 14) out to (30, 21) -> scales ~1.5x
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, 20, 14, MouseButton.PRIMARY, false, false));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_DRAGGED, 30, 21, MouseButton.PRIMARY, false, false));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, 30, 21, MouseButton.PRIMARY, false, false));
                assertTrue(ft.scaleX() > 1.2);
                assertTrue(optionsBar.transformInfoLabel().getText().contains("Scale:"));

                // Esc cancels cleanly without pushing history
                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(canvas, KeyCode.ESCAPE, false), canvas, mw.actions(), canvas));
                assertFalse(ft.isEditing());
                assertEquals(historySizeBeforeTransform, session.history().size());
                assertEquals(historyIndexBeforeTransform, session.history().currentIndex());
                assertArrayEquals(lowerBeforeTransform, activeLower.pixels().data());

                // Ctrl+T again -> drag SE corner -> Enter commits -> undo restores exact pixels
                assertTrue(Shortcuts.handleKeyPressed(
                        shortcutKey(canvas, KeyCode.T, false), canvas, mw.actions(), canvas));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, 20, 14, MouseButton.PRIMARY, false, false));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_DRAGGED, 30, 21, MouseButton.PRIMARY, false, false));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, 30, 21, MouseButton.PRIMARY, false, false));
                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(canvas, KeyCode.ENTER, false), canvas, mw.actions(), canvas));
                assertFalse(ft.isEditing());
                assertEquals(historyIndexBeforeTransform + 1, session.history().currentIndex());
                assertEquals("Free Transform", session.history().entries().get(session.history().currentIndex() - 1).label());
                assertTrue(activeLower.pixels().width() > 20);

                mw.actions().undo();
                assertEquals(20, activeLower.pixels().width());
                assertEquals(14, activeLower.pixels().height());
                assertArrayEquals(lowerBeforeTransform, activeLower.pixels().data());

                // Layer selection / newLayer / copy cleanly cancels uncommitted FreeTransform preview
                assertTrue(Shortcuts.handleKeyPressed(
                        shortcutKey(canvas, KeyCode.T, false), canvas, mw.actions(), canvas));
                assertTrue(ft.isEditing());
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, 20, 14, MouseButton.PRIMARY, false, false));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_DRAGGED, 30, 21, MouseButton.PRIMARY, false, false));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, 30, 21, MouseButton.PRIMARY, false, false));
                assertTrue(activeLower.pixels().width() > 20);

                // Adding a new layer via LayersPanel cancels FreeTransform and restores clean original pixels
                mw.layersPanel().newLayerButton().fire();
                assertFalse(ft.isEditing());
                assertEquals(20, activeLower.pixels().width());
                assertEquals(14, activeLower.pixels().height());
                assertArrayEquals(lowerBeforeTransform, activeLower.pixels().data());
                mw.actions().undo(); // remove added layer

                // Switching active layer via LayersPanel also cancels FreeTransform
                doc.setActiveLayerId(activeLower.id());
                assertTrue(Shortcuts.handleKeyPressed(
                        shortcutKey(canvas, KeyCode.T, false), canvas, mw.actions(), canvas));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, 20, 14, MouseButton.PRIMARY, false, false));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_DRAGGED, 28, 20, MouseButton.PRIMARY, false, false));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, 28, 20, MouseButton.PRIMARY, false, false));
                mw.layersPanel().layerListView().getSelectionModel().select(0); // Upper
                assertFalse(ft.isEditing());
                assertArrayEquals(lowerBeforeTransform, activeLower.pixels().data());
            });
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    @Test
    void phase3ToolsMenusOptionsShortcutsIconsAndCursorsWorkAndRespectTextFocus()
            throws Exception {
        EditorContext context = new EditorContext();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);
                mw.resize(1100, 700);
                mw.layout();

                // Every registered tool has valid non-empty SVG icon bounds
                for (ToolRegistry.Entry entry : context.toolRegistry().entries()) {
                    assertTrue(
                            Icons.forTool(entry.tool().id(), 18).getBoundsInLocal().getWidth() > 0.0,
                            "Expected icon for " + entry.tool().id());
                }

                // Menu bar contains File, Edit, Image, Layer, Select, Adjustments, Filter, View, Help in order
                List<String> menuTitles = mw.menuBar().getMenus().stream().map(Menu::getText).toList();
                assertEquals(
                        List.of("File", "Edit", "Image", "Layer", "Select", "Adjustments", "Filter", "View", "Help"),
                        menuTitles);

                // With no document open, Edit/Image/Select items are disabled
                Menu selectMenu = findMenu(mw, "Select");
                assertTrue(findItem(selectMenu, "All").isDisable());
                assertTrue(findItem(selectMenu, "Deselect").isDisable());
                assertTrue(findItem(selectMenu, "Invert").isDisable());
                assertTrue(findItem(selectMenu, "Feather...").isDisable());

                Document doc = new Document(30, 30);
                PixelImage img = new PixelImage(10, 10);
                Arrays.fill(img.data(), 0xFF00AAFF);
                RasterLayer layer = new RasterLayer("Tile", img, 0, 0);
                doc.addLayer(0, layer);
                doc.setActiveLayerId(layer.id());
                DocumentSession session = new DocumentSession(doc, "UiDoc");
                context.addAndActivateSession(session);
                CanvasView canvas = mw.activeCanvasView();
                canvas.resize(300, 300);
                canvas.layout();
                canvas.zoomTo(1.0);
                session.setPanX(0.0);
                session.setPanY(0.0);
                canvas.renderNow();

                // Ctrl+A selects all -> Select menu items update dynamically
                assertTrue(Shortcuts.handleKeyPressed(
                        shortcutKey(canvas, KeyCode.A, false), canvas, mw.actions(), canvas));
                assertNotNull(doc.selection());
                assertFalse(findItem(selectMenu, "Deselect").isDisable());
                assertFalse(findItem(selectMenu, "Invert").isDisable());
                assertFalse(findItem(selectMenu, "Feather...").isDisable());
                assertFalse(findItem(selectMenu, "Expand...").isDisable());
                assertFalse(findItem(selectMenu, "Contract...").isDisable());

                // Ctrl+D deselects -> Select items disable cleanly
                assertTrue(Shortcuts.handleKeyPressed(
                        shortcutKey(canvas, KeyCode.D, false), canvas, mw.actions(), canvas));
                assertNull(doc.selection());
                assertTrue(findItem(selectMenu, "Deselect").isDisable());

                // Tool shortcuts V, M, L, W, C update active tool, cursor, and ToolOptionsBar
                ToolOptionsBar optionsBar = mw.toolOptionsBar();
                assertTrue(Shortcuts.handleKeyPressed(keyPress(canvas, KeyCode.V, false), canvas, mw.actions(), canvas));
                assertEquals(MoveTool.ID, context.activeTool().id());
                assertEquals(Cursor.MOVE, canvas.getCursor());
                assertFalse(optionsBar.centerLayerButton().isDisabled());
                optionsBar.centerLayerButton().fire();
                assertEquals(10, layer.offsetX());
                assertEquals(10, layer.offsetY());

                // MoveTool Shift+Right arrow nudges 10px
                assertTrue(Shortcuts.handleKeyPressed(keyPress(canvas, KeyCode.RIGHT, true), canvas, mw.actions(), canvas));
                assertEquals(20, layer.offsetX());

                assertTrue(Shortcuts.handleKeyPressed(keyPress(canvas, KeyCode.M, false), canvas, mw.actions(), canvas));
                assertEquals(MarqueeTool.ID, context.activeTool().id());
                assertEquals(Cursor.CROSSHAIR, canvas.getCursor());
                assertTrue(optionsBar.marqueeShapeCombo().isVisible());
                assertTrue(optionsBar.selectionModeCombo().isVisible());
                assertTrue(optionsBar.featherSlider().isVisible());
                optionsBar.marqueeShapeCombo().getSelectionModel().select(ToolOptions.MarqueeShape.ELLIPSE);
                assertEquals(ToolOptions.MarqueeShape.ELLIPSE, context.toolOptions().marqueeShape());
                optionsBar.featherSlider().setValue(6.0);
                assertEquals(6.0, context.toolOptions().featherRadius(), 1e-6);

                assertTrue(Shortcuts.handleKeyPressed(keyPress(canvas, KeyCode.L, false), canvas, mw.actions(), canvas));
                assertEquals(LassoTool.ID, context.activeTool().id());
                assertEquals(Cursor.CROSSHAIR, canvas.getCursor());

                assertTrue(Shortcuts.handleKeyPressed(keyPress(canvas, KeyCode.W, false), canvas, mw.actions(), canvas));
                assertEquals(MagicWandTool.ID, context.activeTool().id());
                assertEquals(Cursor.CROSSHAIR, canvas.getCursor());
                assertTrue(optionsBar.toleranceSlider().isVisible());
                assertTrue(optionsBar.contiguousCheckBox().isVisible());
                assertTrue(optionsBar.sampleAllLayersCheckBox().isVisible());

                // PolygonLassoTool: clicks, hover, Backspace undo vertex, Enter closes selection
                mw.actions().selectToolById(PolygonLassoTool.ID);
                assertEquals(Cursor.CROSSHAIR, canvas.getCursor());
                context.toolOptions().setFeatherRadius(0.0);
                context.toolOptions().setSelectionMode(ToolOptions.SelectionMode.NEW);
                clickAt(canvas, 2, 2);
                clickAt(canvas, 20, 2);
                clickAt(canvas, 20, 20);
                clickAt(canvas, 2, 20);
                assertEquals(5, canvas.currentOverlayShapes().size()); // 1 polyline + 4 handles
                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(canvas, KeyCode.BACK_SPACE, false), canvas, mw.actions(), canvas));
                assertEquals(4, canvas.currentOverlayShapes().size()); // 1 polyline + 3 handles
                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(canvas, KeyCode.ENTER, false), canvas, mw.actions(), canvas));
                assertNotNull(doc.selection());
                assertFalse(doc.selection().isEmpty());

                // TextField focus suppresses V/M/L/W/C and Ctrl+A/X/C/V and Delete
                TextField textField = new TextField("hello");
                ((VBox) mw.getTop()).getChildren().add(textField);
                mw.actions().selectToolById(HandTool.ID);
                assertFalse(Shortcuts.handleKeyPressed(keyPress(textField, KeyCode.V, false), textField, mw.actions(), canvas));
                assertFalse(Shortcuts.handleKeyPressed(keyPress(textField, KeyCode.M, false), textField, mw.actions(), canvas));
                assertFalse(Shortcuts.handleKeyPressed(keyPress(textField, KeyCode.L, false), textField, mw.actions(), canvas));
                assertFalse(Shortcuts.handleKeyPressed(keyPress(textField, KeyCode.W, false), textField, mw.actions(), canvas));
                assertFalse(Shortcuts.handleKeyPressed(keyPress(textField, KeyCode.C, false), textField, mw.actions(), canvas));
                assertFalse(Shortcuts.handleKeyPressed(keyPress(textField, KeyCode.DELETE, false), textField, mw.actions(), canvas));
                assertFalse(Shortcuts.handleKeyPressed(shortcutKey(textField, KeyCode.A, false), textField, mw.actions(), canvas));
                assertFalse(Shortcuts.handleKeyPressed(shortcutKey(textField, KeyCode.X, false), textField, mw.actions(), canvas));
                assertFalse(Shortcuts.handleKeyPressed(shortcutKey(textField, KeyCode.C, false), textField, mw.actions(), canvas));
                assertFalse(Shortcuts.handleKeyPressed(shortcutKey(textField, KeyCode.V, false), textField, mw.actions(), canvas));
                assertEquals(HandTool.ID, context.activeTool().id());
            });
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    private static Menu findMenu(MainWindow mw, String title) {
        return mw.menuBar().getMenus().stream()
                .filter(m -> title.equals(m.getText()))
                .findFirst()
                .orElseThrow();
    }

    private static MenuItem findItem(Menu menu, String text) {
        return menu.getItems().stream()
                .filter(item -> text.equals(item.getText()))
                .findFirst()
                .orElseThrow();
    }

    private static void clickAt(CanvasView canvas, double x, double y) {
        canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, x, y, MouseButton.PRIMARY, false, false));
        canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, x, y, MouseButton.PRIMARY, false, false));
    }

    private static MouseEvent mouseEvent(
            javafx.event.EventType<MouseEvent> type,
            double x,
            double y,
            MouseButton button,
            boolean shiftDown,
            boolean altDown) {
        boolean primaryDown = type != MouseEvent.MOUSE_RELEASED && button == MouseButton.PRIMARY;
        return new MouseEvent(
                type,
                x,
                y,
                x,
                y,
                button,
                1,
                shiftDown,
                false,
                altDown,
                false,
                primaryDown,
                false,
                false,
                false,
                false,
                false,
                null);
    }

    private static KeyEvent keyPress(javafx.scene.Node target, KeyCode code, boolean shiftDown) {
        return new KeyEvent(
                target,
                target,
                KeyEvent.KEY_PRESSED,
                "",
                code.getName(),
                code,
                shiftDown,
                false,
                false,
                false);
    }

    private static KeyEvent shortcutKey(javafx.scene.Node target, KeyCode code, boolean shiftDown) {
        return new KeyEvent(
                target,
                target,
                KeyEvent.KEY_PRESSED,
                "",
                code.getName(),
                code,
                shiftDown,
                true,
                false,
                false);
    }

    private static void disposeMainWindow(EditorContext context, AtomicReference<MainWindow> ref)
            throws Exception {
        runOnFxAndWait(() -> {
            if (ref.get() != null) {
                ref.get().dispose();
            }
        });
        context.taskRunner().shutdown();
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
        Optional<ImageSizeDialog.Result> imageSizeResult = Optional.empty();
        Optional<CanvasSizeDialog.Result> canvasSizeResult = Optional.empty();
        Optional<Double> selectionModifyResult = Optional.empty();
        Optional<FillDialog.Result> fillResult = Optional.empty();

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
        public void showError(Window owner, String title, String header, String message) {}

        @Override
        public void showAbout(Window owner) {}

        @Override
        public Optional<ImageSizeDialog.Result> promptImageSize(
                Window owner, int currentWidth, int currentHeight) {
            return imageSizeResult;
        }

        @Override
        public Optional<CanvasSizeDialog.Result> promptCanvasSize(
                Window owner,
                int currentWidth,
                int currentHeight,
                int foregroundArgb,
                int backgroundArgb) {
            return canvasSizeResult;
        }

        @Override
        public Optional<Double> promptSelectionModify(Window owner, SelectionModifyDialog.Mode mode) {
            return selectionModifyResult;
        }

        @Override
        public Optional<FillDialog.Result> promptFill(
                Window owner, int foregroundArgb, int backgroundArgb) {
            return fillResult;
        }
    }
}
