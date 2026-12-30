package com.photonest.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Document;
import com.photonest.core.Guide;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.io.AutosaveService;
import com.photonest.io.ImageExporter;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.tool.BrushTool;
import com.photonest.tool.CropTool;
import com.photonest.tool.EraserTool;
import com.photonest.tool.EyedropperTool;
import com.photonest.tool.HandTool;
import com.photonest.tool.LassoTool;
import com.photonest.tool.MagicWandTool;
import com.photonest.tool.MarqueeTool;
import com.photonest.tool.MoveTool;
import com.photonest.tool.ShapeTool;
import com.photonest.tool.TextTool;
import com.photonest.ui.canvas.CanvasView;
import com.photonest.ui.canvas.GridAndGuidesRenderer;
import com.photonest.ui.dialog.AddGuideDialog;
import com.photonest.ui.dialog.ExportDialog;
import com.photonest.ui.dialog.NewDocumentDialog;
import com.photonest.ui.dialog.ShortcutsDialog;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javafx.application.Platform;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Phase7UiTest {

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
    void themeSwitchingUpdatesContextMenuAndRootStyleClass() throws Exception {
        runOnFxAndWait(() -> {
            EditorContext context = new EditorContext();
            MainWindow mw = new MainWindow(context, new StubPrompter());
            try {
                assertTrue(context.isDarkTheme());
                assertTrue(mw.getStyleClass().contains("theme-dark"));

                Menu viewMenu = findMenu(mw, "View");
                RadioMenuItem lightItem = (RadioMenuItem) findMenuItem(viewMenu, "Light Theme");
                RadioMenuItem darkItem = (RadioMenuItem) findMenuItem(viewMenu, "Dark Theme");
                assertTrue(darkItem.isSelected());
                assertFalse(lightItem.isSelected());

                lightItem.fire();
                assertFalse(context.isDarkTheme());
                assertTrue(mw.getStyleClass().contains("theme-light"));
                assertFalse(mw.getStyleClass().contains("theme-dark"));
                assertTrue(lightItem.isSelected());

                darkItem.fire();
                assertTrue(context.isDarkTheme());
                assertTrue(mw.getStyleClass().contains("theme-dark"));
                assertFalse(mw.getStyleClass().contains("theme-light"));
            } finally {
                mw.dispose();
                context.taskRunner().shutdown();
            }
        });
    }

    @Test
    void multipleTabsPreserveIndependentHistoryZoomAndViewState() throws Exception {
        runOnFxAndWait(() -> {
            EditorContext context = new EditorContext();
            MainWindow mw = new MainWindow(context, new StubPrompter());
            try {
                Document doc1 = createDoc(100, 100, 0xFFFFFFFF);
                Document doc2 = createDoc(200, 150, 0xFF0000FF);
                DocumentSession s1 = new DocumentSession(doc1, "Tab1");
                DocumentSession s2 = new DocumentSession(doc2, "Tab2");
                context.addAndActivateSession(s1);
                context.addAndActivateSession(s2);
                assertEquals(2, mw.tabPane().getTabs().size());

                // Tab2 edits and view state
                mw.actions().newLayer();
                s2.setZoom(2.0);
                s2.setShowRulers(true);
                s2.setShowGrid(true);

                // Switch to Tab1 and give it independent edits and view state
                mw.tabPane().getSelectionModel().select(0);
                assertEquals(s1, context.activeSession());
                s1.setZoom(0.5);
                s1.setShowRulers(false);
                assertFalse(s1.canUndo());
                assertTrue(s2.canUndo());

                // Undo in Tab1 does nothing; switch back to Tab2 and verify its state is preserved
                mw.tabPane().getSelectionModel().select(1);
                assertEquals(s2, context.activeSession());
                assertEquals(2.0, s2.zoom(), 1e-6);
                assertTrue(s2.isShowRulers());
                assertTrue(s2.isShowGrid());
                assertTrue(s2.canUndo());
                mw.actions().undo();
                assertFalse(s2.canUndo());
                assertEquals(1, doc2.layerCount());
            } finally {
                mw.dispose();
                context.taskRunner().shutdown();
            }
        });
    }

    @Test
    void rulersGridGuidesAndInputRouterSnapping() throws Exception {
        runOnFxAndWait(() -> {
            EditorContext context = new EditorContext();
            context.setDefaultShowRulers(true);
            context.setDefaultSnapToGuides(true);
            StubPrompter prompter = new StubPrompter();
            prompter.newDocResult = Optional.of(new NewDocumentDialog.Result(
                    128, 128, NewDocumentDialog.BackgroundKind.WHITE, 0xFFFFFFFF));
            prompter.addGuideResult = Optional.of(new Guide(Guide.Axis.HORIZONTAL, 64.0));

            MainWindow mw = new MainWindow(context, prompter);
            Scene scene = new Scene(mw, 1100, 720);
            try {
                mw.actions().newDocument();
                DocumentSession session = context.activeSession();
                assertNotNull(session);
                assertTrue(session.isShowRulers(), "Session should inherit defaultShowRulers");
                assertTrue(session.isSnapToGuides(), "Session should inherit defaultSnapToGuides");

                CanvasView canvas = mw.activeCanvasView();
                canvas.resizeRelocate(0, 0, 500, 500);
                canvas.layout();
                canvas.zoomActualSize();
                canvas.renderNow();

                // Toggle grid via actions and verify context default updates
                mw.actions().toggleGrid();
                assertTrue(session.isShowGrid());
                assertTrue(context.isDefaultShowGrid());
                mw.actions().toggleSnapToGrid();
                assertTrue(session.isSnapToGrid());
                assertTrue(context.isDefaultSnapToGrid());

                // Add guide via action (prompt) & clearGuides
                mw.actions().addGuide();
                assertEquals(1, session.document().guides().size());
                assertEquals(new Guide(Guide.Axis.HORIZONTAL, 64.0), session.document().guides().get(0));
                mw.actions().clearGuides();
                assertTrue(session.document().guides().isEmpty());

                // Drag from top ruler adds horizontal guide; drag from left ruler adds vertical guide
                double topRulerX = GridAndGuidesRenderer.RULER_SIZE + 40.0;
                double topRulerY = 10.0;
                double targetViewY = canvas.viewTransform().docToViewY(30.0);
                canvas.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, topRulerX, topRulerY, MouseButton.PRIMARY, false));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, topRulerX, targetViewY, MouseButton.PRIMARY, false));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, topRulerX, targetViewY, MouseButton.PRIMARY, false));
                assertEquals(1, session.document().guides().size());
                assertEquals(Guide.Axis.HORIZONTAL, session.document().guides().get(0).axis());
                assertEquals(30.0, session.document().guides().get(0).position(), 1.0);

                // Snap coordinate unit checks: guide snap, grid snap, and Alt bypass
                session.document().clearGuides();
                session.document().addGuide(new Guide(Guide.Axis.VERTICAL, 50.0));
                session.setSnapToGrid(false);
                Point2D snappedGuide = GridAndGuidesRenderer.snapPoint(53.0, 20.0, session, 1.0, false);
                assertEquals(50.0, snappedGuide.getX(), 1e-6);

                // Alt bypasses snapping
                Point2D unsnappedAlt = GridAndGuidesRenderer.snapPoint(53.0, 20.0, session, 1.0, true);
                assertEquals(53.0, unsnappedAlt.getX(), 1e-6);

                // Beyond 6.0 / zoom does not snap
                Point2D outOfRange = GridAndGuidesRenderer.snapPoint(57.0, 20.0, session, 1.0, false);
                assertEquals(57.0, outOfRange.getX(), 1e-6);

                // Grid snapping (spacing = 32)
                session.document().clearGuides();
                session.setSnapToGrid(true);
                session.setGridSpacing(32);
                Point2D snappedGrid = GridAndGuidesRenderer.snapPoint(61.0, 35.0, session, 1.0, false);
                assertEquals(64.0, snappedGrid.getX(), 1e-6);
                assertEquals(32.0, snappedGrid.getY(), 1e-6);

                // InputRouter onPress snaps brush stroke to guide
                session.setSnapToGrid(false);
                session.document().addGuide(new Guide(Guide.Axis.VERTICAL, 40.0));
                session.document().addGuide(new Guide(Guide.Axis.HORIZONTAL, 40.0));
                mw.actions().selectToolById(BrushTool.ID);
                context.toolOptions().setBrushSize(4);
                context.setForegroundArgb(0xFFFF0000);
                double nearX = canvas.viewTransform().docToViewX(43.0);
                double nearY = canvas.viewTransform().docToViewY(43.0);
                canvas.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, nearX, nearY, MouseButton.PRIMARY, false));
                canvas.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, nearX, nearY, MouseButton.PRIMARY, false));
                RasterLayer layer = (RasterLayer) session.document().layers().get(0);
                assertEquals(0xFFFF0000, layer.pixels().data()[40 * layer.pixels().width() + 40],
                        "Brush press at (43,43) should snap to guide intersection (40,40)");
            } finally {
                mw.dispose();
                context.taskRunner().shutdown();
                assertNotNull(scene);
            }
        });
    }

    @Test
    void completeShortcutAuditAndTextInputSuppression() throws Exception {
        runOnFxAndWait(() -> {
            EditorContext context = new EditorContext();
            StubPrompter prompter = new StubPrompter();
            MainWindow mw = new MainWindow(context, prompter);
            try {
                Document doc = createDoc(64, 64, 0xFFFFFFFF);
                DocumentSession session = new DocumentSession(doc, "Audit");
                context.addAndActivateSession(session);
                CanvasView canvas = mw.activeCanvasView();
                canvas.resizeRelocate(0, 0, 400, 400);
                canvas.layout();
                canvas.zoomActualSize();

                // Single-key tool shortcuts
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.V, false, false), canvas, mw.actions(), canvas));
                assertTrue(context.activeTool() instanceof MoveTool);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.M, false, false), canvas, mw.actions(), canvas));
                assertTrue(context.activeTool() instanceof MarqueeTool);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.L, false, false), canvas, mw.actions(), canvas));
                assertTrue(context.activeTool() instanceof LassoTool);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.W, false, false), canvas, mw.actions(), canvas));
                assertTrue(context.activeTool() instanceof MagicWandTool);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.C, false, false), canvas, mw.actions(), canvas));
                assertTrue(context.activeTool() instanceof CropTool);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.I, false, false), canvas, mw.actions(), canvas));
                assertTrue(context.activeTool() instanceof EyedropperTool);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.B, false, false), canvas, mw.actions(), canvas));
                assertTrue(context.activeTool() instanceof BrushTool);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.E, false, false), canvas, mw.actions(), canvas));
                assertTrue(context.activeTool() instanceof EraserTool);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.G, false, false), canvas, mw.actions(), canvas));
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.S, false, false), canvas, mw.actions(), canvas));
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.J, false, false), canvas, mw.actions(), canvas));
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.T, false, false), canvas, mw.actions(), canvas));
                assertTrue(context.activeTool() instanceof TextTool);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.U, false, false), canvas, mw.actions(), canvas));
                assertTrue(context.activeTool() instanceof ShapeTool);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.H, false, false), canvas, mw.actions(), canvas));
                assertTrue(context.activeTool() instanceof HandTool);

                // Brush size [ / ] and colours X / D
                double beforeSize = context.toolOptions().brushSize();
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.CLOSE_BRACKET, false, false), canvas, mw.actions(), canvas));
                assertTrue(context.toolOptions().brushSize() > beforeSize);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.OPEN_BRACKET, false, false), canvas, mw.actions(), canvas));
                assertEquals(beforeSize, context.toolOptions().brushSize());

                context.setForegroundArgb(0xFF112233);
                context.setBackgroundArgb(0xFF445566);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.X, false, false), canvas, mw.actions(), canvas));
                assertEquals(0xFF445566, context.foregroundArgb());
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.D, false, false), canvas, mw.actions(), canvas));
                assertEquals(EditorContext.DEFAULT_FOREGROUND_ARGB, context.foregroundArgb());

                // Shortcut-down actions: Ctrl+R, Ctrl+J, Ctrl+Z, Ctrl+Shift+Z, Ctrl+A, Ctrl+D, Ctrl+Equals/Add/Minus/Subtract/0/1
                assertFalse(session.isShowRulers());
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.R, true, false), canvas, mw.actions(), canvas));
                assertTrue(session.isShowRulers());

                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.J, true, false), canvas, mw.actions(), canvas));
                assertEquals(2, doc.layerCount());
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.Z, true, false), canvas, mw.actions(), canvas));
                assertEquals(1, doc.layerCount());
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.Z, true, true), canvas, mw.actions(), canvas));
                assertEquals(2, doc.layerCount());

                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.A, true, false), canvas, mw.actions(), canvas));
                assertNotNull(doc.selection());
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.I, true, true), canvas, mw.actions(), canvas));
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.D, true, false), canvas, mw.actions(), canvas));

                double z0 = session.zoom();
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.EQUALS, true, false), canvas, mw.actions(), canvas));
                assertTrue(session.zoom() > z0);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.ADD, true, false), canvas, mw.actions(), canvas));
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.MINUS, true, false), canvas, mw.actions(), canvas));
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.SUBTRACT, true, false), canvas, mw.actions(), canvas));
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.DIGIT1, true, false), canvas, mw.actions(), canvas));
                assertEquals(1.0, session.zoom(), 1e-6);
                assertTrue(Shortcuts.handleKeyPressed(key(canvas, KeyCode.DIGIT0, true, false), canvas, mw.actions(), canvas));
                assertNotEquals(1.0, session.zoom(), 1e-6);

                // Suppression inside TextField
                TextField tf = new TextField();
                mw.actions().selectToolById(BrushTool.ID);
                assertFalse(Shortcuts.handleKeyPressed(key(tf, KeyCode.V, false, false), tf, mw.actions(), canvas));
                assertTrue(context.activeTool() instanceof BrushTool);
                assertFalse(Shortcuts.handleKeyPressed(key(tf, KeyCode.Z, true, false), tf, mw.actions(), canvas));
            } finally {
                mw.dispose();
                context.taskRunner().shutdown();
            }
        });
    }

    @Test
    void emptyWorkspaceRecentFilesClearAndShortcutsDialog(@TempDir Path tempDir) throws Exception {
        runOnFxAndWait(() -> {
            EditorContext context = new EditorContext();
            Path sample = tempDir.resolve("sample.png");
            context.addRecentFile(sample);
            StubPrompter prompter = new StubPrompter();
            MainWindow mw = new MainWindow(context, prompter);
            try {
                EmptyWorkspacePane empty = findEmptyWorkspacePane(mw);
                assertNotNull(empty);
                assertTrue(empty.isVisible());

                Button clearBtn = findButtonByText(empty, "Clear Recent Files");
                assertNotNull(clearBtn);
                assertFalse(clearBtn.isDisabled());

                Button recentBtn = findButtonByText(empty, "sample.png");
                assertNotNull(recentBtn);

                clearBtn.fire();
                assertTrue(context.recentFiles().isEmpty());
                assertTrue(clearBtn.isDisabled());

                // Help -> Keyboard Shortcuts... & About Photonest
                Menu helpMenu = findMenu(mw, "Help");
                MenuItem shortcutsItem = findMenuItem(helpMenu, "Keyboard Shortcuts...");
                MenuItem aboutItem = findMenuItem(helpMenu, "About Photonest");
                shortcutsItem.fire();
                aboutItem.fire();
                assertTrue(prompter.shortcutsShown);
                assertTrue(prompter.aboutShown);

                // ShortcutsDialog constructs cleanly and has entries without Adobe references
                ShortcutsDialog dialog = new ShortcutsDialog(null);
                assertFalse(ShortcutsDialog.entries().isEmpty());
                for (ShortcutsDialog.ShortcutEntry entry : ShortcutsDialog.entries()) {
                    assertFalse(entry.description().toLowerCase().contains("adobe"));
                }
                assertNotNull(dialog.getDialogPane().getContent());

                // AddGuideDialog constructs cleanly
                AddGuideDialog guideDialog = new AddGuideDialog(null, 100, 80);
                assertEquals(Guide.Axis.HORIZONTAL, guideDialog.axisCombo().getValue());
                assertEquals("40", guideDialog.positionField().getText());
            } finally {
                mw.dispose();
                context.taskRunner().shutdown();
            }
        });
    }

    private static Document createDoc(int w, int h, int fillArgb) {
        Document doc = new Document(w, h);
        PixelImage img = new PixelImage(w, h);
        java.util.Arrays.fill(img.data(), fillArgb);
        RasterLayer layer = new RasterLayer("Background", img);
        doc.addLayer(0, layer);
        doc.setActiveLayerId(layer.id());
        return doc;
    }

    private static Menu findMenu(MainWindow mw, String text) {
        return mw.menuBar().getMenus().stream()
                .filter(m -> text.equals(m.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Menu not found: " + text));
    }

    private static MenuItem findMenuItem(Menu menu, String text) {
        return menu.getItems().stream()
                .filter(i -> text.equals(i.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("MenuItem not found: " + text));
    }

    private static EmptyWorkspacePane findEmptyWorkspacePane(Node root) {
        if (root instanceof EmptyWorkspacePane e) {
            return e;
        }
        if (root instanceof javafx.scene.control.SplitPane sp) {
            for (Node item : sp.getItems()) {
                EmptyWorkspacePane found = findEmptyWorkspacePane(item);
                if (found != null) {
                    return found;
                }
            }
        }
        if (root instanceof javafx.scene.Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                EmptyWorkspacePane found = findEmptyWorkspacePane(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static Button findButtonByText(Node root, String text) {
        if (root instanceof Button b && text.equals(b.getText())) {
            return b;
        }
        if (root instanceof javafx.scene.Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                Button found = findButtonByText(child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static KeyEvent key(Node target, KeyCode code, boolean shortcut, boolean shift) {
        return new KeyEvent(
                target,
                target,
                KeyEvent.KEY_PRESSED,
                "",
                code.getName(),
                code,
                shift,
                shortcut,
                false,
                false);
    }

    private static MouseEvent mouse(
            javafx.event.EventType<MouseEvent> type, double x, double y, MouseButton button, boolean alt) {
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
                alt,
                false,
                button == MouseButton.PRIMARY && type != MouseEvent.MOUSE_RELEASED,
                false,
                false,
                false,
                false,
                false,
                null);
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
            future.get(15, TimeUnit.SECONDS);
        } catch (Exception ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            if (cause instanceof Exception e) {
                throw e;
            }
            throw new AssertionError(cause);
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static final class StubPrompter implements EditorActions.UiPrompter {
        Optional<NewDocumentDialog.Result> newDocResult = Optional.empty();
        Optional<Guide> addGuideResult = Optional.empty();
        boolean shortcutsShown;
        boolean aboutShown;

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
            return Optional.empty();
        }

        @Override
        public EditorActions.UnsavedDecision promptUnsavedChanges(Window owner, String documentTitle) {
            return EditorActions.UnsavedDecision.DONT_SAVE;
        }

        @Override
        public void showError(Window owner, String title, String header, String message) {}

        @Override
        public void showAbout(Window owner) {
            aboutShown = true;
        }

        @Override
        public Optional<Guide> promptAddGuide(Window owner, int docWidth, int docHeight) {
            return addGuideResult;
        }

        @Override
        public void showShortcuts(Window owner) {
            shortcutsShown = true;
        }

        @Override
        public boolean promptRecovery(Window owner, List<AutosaveService.RecoveryEntry> entries) {
            return false;
        }
    }
}
