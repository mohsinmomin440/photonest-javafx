package com.photonest.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.tool.BrushTool;
import com.photonest.tool.BucketTool;
import com.photonest.tool.EraserTool;
import com.photonest.tool.EyedropperTool;
import com.photonest.tool.HandTool;
import com.photonest.tool.OverlayShape;
import com.photonest.ui.canvas.CanvasView;
import com.photonest.ui.canvas.OverlayRenderer;
import com.photonest.ui.canvas.ViewTransform;
import com.photonest.ui.panel.ColorPanel;
import com.photonest.ui.panel.HistoryPanel;
import com.photonest.ui.panel.ToolBarPanel;
import com.photonest.ui.panel.ToolOptionsBar;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javafx.application.Platform;
import javafx.geometry.Point2D;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.TextField;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class Phase2UiTest {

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
    void toolbarToolOptionsColorPanelAndShortcutsSynchronizeCleanly() throws Exception {
        EditorContext context = new EditorContext();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);
                mw.resize(1100, 700);
                mw.layout();

                ToolBarPanel toolbar = mw.toolBarPanel();
                ToolOptionsBar optionsBar = mw.toolOptionsBar();
                ColorPanel colorPanel = mw.colorPanel();

                // Registry order includes Phase 2 and Phase 3 interactive tools
                assertEquals(context.toolRegistry().entries().size(), toolbar.toolButtons().size());
                assertTrue(toolbar.toolButtons().size() >= 12);
                assertEquals(BrushTool.ID, context.activeTool().id());
                assertTrue(toolbar.buttonForTool(BrushTool.ID).isSelected());

                // Switch via toolbar buttons & shortcuts
                toolbar.buttonForTool(EraserTool.ID).fire();
                assertEquals(EraserTool.ID, context.activeTool().id());
                assertEquals("Eraser", optionsBar.toolBadgeLabel().getText());

                CanvasView dummyTarget = createAndActivateDoc(context, 16, 16, 0xFFFFFFFF);
                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(dummyTarget, KeyCode.G), dummyTarget, mw.actions(), dummyTarget));
                assertEquals(BucketTool.ID, context.activeTool().id());
                assertEquals("Paint Bucket", optionsBar.toolBadgeLabel().getText());
                assertTrue(optionsBar.toleranceSlider().isVisible());

                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(dummyTarget, KeyCode.I), dummyTarget, mw.actions(), dummyTarget));
                assertEquals(EyedropperTool.ID, context.activeTool().id());

                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(dummyTarget, KeyCode.H), dummyTarget, mw.actions(), dummyTarget));
                assertEquals(HandTool.ID, context.activeTool().id());

                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(dummyTarget, KeyCode.B), dummyTarget, mw.actions(), dummyTarget));
                assertEquals(BrushTool.ID, context.activeTool().id());

                // [ and ] step brush size and update ToolOptionsBar
                context.toolOptions().setBrushSize(20.0);
                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(dummyTarget, KeyCode.CLOSE_BRACKET), dummyTarget, mw.actions(), dummyTarget));
                assertEquals(25.0, context.toolOptions().brushSize(), 1e-6);
                assertEquals(25.0, optionsBar.sizeSlider().getValue(), 1e-3);

                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(dummyTarget, KeyCode.OPEN_BRACKET), dummyTarget, mw.actions(), dummyTarget));
                assertEquals(20.0, context.toolOptions().brushSize(), 1e-6);

                // Options bar sliders propagate back to ToolOptions
                optionsBar.hardnessSlider().setValue(50.0);
                assertEquals(0.50, context.toolOptions().brushHardness(), 1e-6);
                optionsBar.opacitySlider().setValue(65.0);
                assertEquals(0.65, context.toolOptions().brushOpacity(), 1e-6);
                optionsBar.flowSlider().setValue(80.0);
                assertEquals(0.80, context.toolOptions().brushFlow(), 1e-6);

                // ColorPanel hex, RGB, swatch, X swap, D reset
                colorPanel.hexField().setText("#123456");
                assertEquals(0xFF123456, context.foregroundArgb());
                colorPanel.selectSlot(false);
                colorPanel.redSlider().setValue(200);
                colorPanel.greenSlider().setValue(100);
                colorPanel.blueSlider().setValue(50);
                assertEquals(0xFFC86432, context.backgroundArgb());

                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(dummyTarget, KeyCode.X), dummyTarget, mw.actions(), dummyTarget));
                assertEquals(0xFFC86432, context.foregroundArgb());
                assertEquals(0xFF123456, context.backgroundArgb());

                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(dummyTarget, KeyCode.D), dummyTarget, mw.actions(), dummyTarget));
                assertEquals(EditorContext.DEFAULT_FOREGROUND_ARGB, context.foregroundArgb());
                assertEquals(EditorContext.DEFAULT_BACKGROUND_ARGB, context.backgroundArgb());

                // Single-key shortcuts (B, X, [, D) MUST NOT fire when TextField is focused
                TextField input = new TextField();
                ((VBox) mw.getTop()).getChildren().add(input);
                context.setForegroundArgb(0xFFAA2233);
                assertFalse(Shortcuts.handleKeyPressed(
                        keyPress(input, KeyCode.D), input, mw.actions(), dummyTarget));
                assertFalse(Shortcuts.handleKeyPressed(
                        keyPress(input, KeyCode.E), input, mw.actions(), dummyTarget));
                assertFalse(Shortcuts.handleKeyPressed(
                        keyPress(input, KeyCode.OPEN_BRACKET), input, mw.actions(), dummyTarget));
                assertEquals(0xFFAA2233, context.foregroundArgb());
                assertEquals(BrushTool.ID, context.activeTool().id());
                assertEquals(20.0, context.toolOptions().brushSize(), 1e-6);
            });
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    @Test
    void zoomedAndPannedCanvasPaintingLandsUnderPointerAnd50UndosRestoreExactImage() throws Exception {
        EditorContext context = new EditorContext();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);
                mw.resize(1100, 700);
                mw.layout();

                Document doc = new Document(40, 40);
                PixelImage baseImg = new PixelImage(40, 40);
                Arrays.fill(baseImg.data(), 0xFFFFFFFF);
                int[] initialSnapshot = baseImg.data().clone();
                RasterLayer layer = new RasterLayer("Canvas", baseImg);
                doc.addLayer(0, layer);
                doc.setActiveLayerId(layer.id());

                DocumentSession session = new DocumentSession(doc, "PaintDoc");
                context.addAndActivateSession(session);

                CanvasView canvas = mw.activeCanvasView();
                canvas.resize(600, 500);
                canvas.layout();
                canvas.zoomTo(4.0);
                session.setPanX(48.0);
                session.setPanY(32.0);
                canvas.renderNow();

                // Paint 50 strokes at zoomed/panned coordinates
                mw.actions().selectToolById(BrushTool.ID);
                context.toolOptions().setBrushSize(2.0);
                context.toolOptions().setBrushHardness(1.0);
                context.toolOptions().setBrushOpacity(1.0);
                context.toolOptions().setBrushFlow(1.0);
                context.setForegroundArgb(0xFFFF0000);

                // First stroke targets doc pixel (10, 15) computed through ViewTransform
                ViewTransform vt = canvas.viewTransform();
                double vx = vt.docToViewX(10.5);
                double vy = vt.docToViewY(15.5);
                Point2D mappedBack = vt.viewToDoc(vx, vy);
                assertEquals(10.5, mappedBack.getX(), 1e-6);
                assertEquals(15.5, mappedBack.getY(), 1e-6);

                fireMouseStroke(canvas, vx, vy, vx, vy);
                assertEquals(0xFFFF0000, layer.pixels().data()[15 * 40 + 10]);
                // Distant origin pixel remains untouched
                assertEquals(0xFFFFFFFF, layer.pixels().data()[0]);

                for (int i = 1; i < 50; i++) {
                    int docX = 1 + (i % 38);
                    int docY = 1 + (i / 38) * 3;
                    double sx = vt.docToViewX(docX + 0.5);
                    double sy = vt.docToViewY(docY + 0.5);
                    double ex = vt.docToViewX(docX + 2.5);
                    double ey = vt.docToViewY(docY + 0.5);
                    fireMouseStroke(canvas, sx, sy, ex, ey);
                }

                assertEquals(50, session.history().size());
                assertEquals(50, session.history().currentIndex());

                // HistoryPanel shows Initial State + 50 strokes = 51 items
                HistoryPanel historyPanel = mw.historyPanel();
                assertEquals(51, historyPanel.stepListView().getItems().size());

                // Undo all 50 strokes -> restores exact initial pixels
                for (int i = 0; i < 50; i++) {
                    mw.actions().undo();
                }
                assertEquals(0, session.history().currentIndex());
                assertArrayEquals(initialSnapshot, layer.pixels().data());

                // Jump forward via HistoryPanel to step 1 -> exact first red dot reappears
                historyPanel.stepListView().getSelectionModel().select(1);
                assertEquals(1, session.history().currentIndex());
                assertEquals(0xFFFF0000, layer.pixels().data()[15 * 40 + 10]);

                // Alt+Click with Brush active samples composite color (red) instead of painting
                context.setForegroundArgb(0xFF000000);
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, vx, vy, MouseButton.PRIMARY, true));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, vx, vy, MouseButton.PRIMARY, true));
                assertEquals(0xFFFF0000, context.foregroundArgb());
                assertEquals(50, session.history().size());

                // Escape during live brush stroke cancels stroke cleanly without pushing to history
                double strokeX = vt.docToViewX(25.5);
                double strokeY = vt.docToViewY(25.5);
                context.setForegroundArgb(0xFF00FF00);
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, strokeX, strokeY, MouseButton.PRIMARY, false));
                assertEquals(0xFF00FF00, layer.pixels().data()[25 * 40 + 25]);
                assertTrue(canvas.hasActiveGesture());

                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(canvas, KeyCode.ESCAPE), canvas, mw.actions(), canvas));
                assertFalse(canvas.hasActiveGesture());
                assertEquals(0xFFFFFFFF, layer.pixels().data()[25 * 40 + 25]);
                assertEquals(50, session.history().size());
                // Dragging/releasing the still-held button does not repaint until a fresh press
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_DRAGGED, strokeX + 4, strokeY, MouseButton.PRIMARY, false));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, strokeX + 4, strokeY, MouseButton.PRIMARY, false));
                assertEquals(0xFFFFFFFF, layer.pixels().data()[25 * 40 + 25]);

                // Secondary press+release while PRIMARY stroke is active must NOT cancel or end PRIMARY gesture
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, strokeX, strokeY, MouseButton.PRIMARY, false, true));
                assertTrue(canvas.hasActiveGesture());
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, strokeX, strokeY, MouseButton.SECONDARY, false, true));
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, strokeX, strokeY, MouseButton.SECONDARY, false, true));
                assertTrue(canvas.hasActiveGesture(), "Releasing secondary button must not clear active primary gesture");
                assertTrue(Shortcuts.handleKeyPressed(
                        keyPress(canvas, KeyCode.ESCAPE), canvas, mw.actions(), canvas));
                assertFalse(canvas.hasActiveGesture());
                assertEquals(0xFFFFFFFF, layer.pixels().data()[25 * 40 + 25]);
                // Release the held primary button cleanly before next interaction
                canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, strokeX, strokeY, MouseButton.PRIMARY, false));

                // OverlayRenderer renders dual-contrast brush cursor ellipse at ViewTransform coordinates
                Canvas testOverlay = new Canvas(600, 500);
                OverlayRenderer renderer = new OverlayRenderer();
                renderer.render(
                        testOverlay.getGraphicsContext2D(),
                        600,
                        500,
                        vt,
                        List.of(
                                new OverlayShape.Ellipse(10.5, 15.5, 4.0, 4.0, OverlayShape.Style.CURSOR),
                                new OverlayShape.Handle(10.5, 15.5, 4.0, OverlayShape.Handle.Kind.CROSSHAIR)));
                SnapshotParameters snapParams = new SnapshotParameters();
                snapParams.setFill(Color.TRANSPARENT);
                WritableImage overlaySnap = testOverlay.snapshot(snapParams, null);
                PixelReader reader = overlaySnap.getPixelReader();
                int ringViewX = (int) Math.round(vt.docToViewX(14.5)); // right perimeter cx + rx
                int ringViewY = (int) Math.round(vt.docToViewY(15.5));
                assertNotEquals(0, reader.getArgb(ringViewX, ringViewY) >>> 24, "Expected cursor ring pixel on perimeter");
                assertEquals(0, reader.getArgb(5, 5) >>> 24, "Expected transparent background outside overlay");
                assertNotEquals(0, layer.pixels().data()[15 * 40 + 10]);

                // Verify all SVG icons in Icons construct non-empty geometry
                for (String id : List.of(BrushTool.ID, EraserTool.ID, BucketTool.ID, EyedropperTool.ID, HandTool.ID)) {
                    assertTrue(Icons.forTool(id, 18).getBoundsInLocal().getWidth() > 0.0);
                }
            });
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    private static CanvasView createAndActivateDoc(EditorContext context, int w, int h, int fillArgb) {
        Document doc = new Document(w, h);
        PixelImage img = new PixelImage(w, h);
        Arrays.fill(img.data(), fillArgb);
        RasterLayer layer = new RasterLayer("Base", img);
        doc.addLayer(0, layer);
        doc.setActiveLayerId(layer.id());
        DocumentSession session = new DocumentSession(doc, "Test");
        context.addAndActivateSession(session);
        return null;
    }

    private static void fireMouseStroke(
            CanvasView canvas, double x1, double y1, double x2, double y2) {
        canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_PRESSED, x1, y1, MouseButton.PRIMARY, false));
        canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_DRAGGED, x2, y2, MouseButton.PRIMARY, false));
        canvas.fireEvent(mouseEvent(MouseEvent.MOUSE_RELEASED, x2, y2, MouseButton.PRIMARY, false));
    }

    private static MouseEvent mouseEvent(
            javafx.event.EventType<MouseEvent> type,
            double x,
            double y,
            MouseButton button,
            boolean altDown) {
        boolean primaryDown = type != MouseEvent.MOUSE_RELEASED && button == MouseButton.PRIMARY;
        return mouseEvent(type, x, y, button, altDown, primaryDown);
    }

    private static MouseEvent mouseEvent(
            javafx.event.EventType<MouseEvent> type,
            double x,
            double y,
            MouseButton button,
            boolean altDown,
            boolean primaryDown) {
        boolean secondaryDown = type != MouseEvent.MOUSE_RELEASED && button == MouseButton.SECONDARY;
        return new MouseEvent(
                type,
                x,
                y,
                x,
                y,
                button,
                1,
                false,
                false,
                altDown,
                false,
                primaryDown,
                false,
                secondaryDown,
                false,
                false,
                false,
                null);
    }

    private static KeyEvent keyPress(javafx.scene.Node target, KeyCode code) {
        return new KeyEvent(
                target,
                target,
                KeyEvent.KEY_PRESSED,
                "",
                code.getName(),
                code,
                false,
                false,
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

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
