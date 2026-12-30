package com.photonest.ui;

import com.photonest.filter.adjust.CurvesFilter;
import com.photonest.filter.adjust.HueSaturationFilter;
import com.photonest.filter.adjust.InvertFilter;
import com.photonest.filter.adjust.LevelsFilter;
import com.photonest.tool.ToolKey;
import com.photonest.ui.canvas.CanvasView;
import com.photonest.ui.canvas.InputRouter;
import java.util.Objects;
import java.util.function.Supplier;
import javafx.beans.value.ChangeListener;
import javafx.event.EventHandler;
import javafx.event.EventTarget;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.Slider;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.stage.Window;

/**
 * Central shortcut definitions and scene-level keyboard dispatch.
 * Single-key shortcuts (tools, {@code [} / {@code ]}, {@code X}, {@code D}, and Space-pan)
 * are suppressed whenever focus or event target is inside a {@link TextInputControl}.
 */
public final class Shortcuts {

    public static final KeyCombination NEW_DOCUMENT =
            new KeyCodeCombination(KeyCode.N, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination OPEN_IMAGE =
            new KeyCodeCombination(KeyCode.O, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination CLOSE_TAB =
            new KeyCodeCombination(KeyCode.W, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination SAVE =
            new KeyCodeCombination(KeyCode.S, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination SAVE_AS =
            new KeyCodeCombination(KeyCode.S, KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN);
    public static final KeyCombination EXPORT =
            new KeyCodeCombination(KeyCode.E, KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN);

    public static final KeyCombination UNDO =
            new KeyCodeCombination(KeyCode.Z, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination REDO =
            new KeyCodeCombination(KeyCode.Z, KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN);
    public static final KeyCombination CUT =
            new KeyCodeCombination(KeyCode.X, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination COPY =
            new KeyCodeCombination(KeyCode.C, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination PASTE =
            new KeyCodeCombination(KeyCode.V, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination CLEAR =
            new KeyCodeCombination(KeyCode.DELETE);
    public static final KeyCombination FILL =
            new KeyCodeCombination(KeyCode.DELETE, KeyCombination.SHIFT_DOWN);
    public static final KeyCombination FREE_TRANSFORM =
            new KeyCodeCombination(KeyCode.T, KeyCombination.SHORTCUT_DOWN);

    public static final KeyCombination NEW_LAYER =
            new KeyCodeCombination(KeyCode.N, KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN);
    public static final KeyCombination DUPLICATE_LAYER =
            new KeyCodeCombination(KeyCode.J, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination MERGE_DOWN =
            new KeyCodeCombination(KeyCode.E, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination GROUP_LAYERS =
            new KeyCodeCombination(KeyCode.G, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination UNGROUP_LAYERS =
            new KeyCodeCombination(KeyCode.G, KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN);
    public static final KeyCombination CLIPPING_MASK =
            new KeyCodeCombination(KeyCode.G, KeyCombination.SHORTCUT_DOWN, KeyCombination.ALT_DOWN);

    public static final KeyCombination SELECT_ALL =
            new KeyCodeCombination(KeyCode.A, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination DESELECT =
            new KeyCodeCombination(KeyCode.D, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination INVERT_SELECTION =
            new KeyCodeCombination(KeyCode.I, KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN);

    public static final KeyCombination ZOOM_IN =
            new KeyCodeCombination(KeyCode.EQUALS, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination ZOOM_OUT =
            new KeyCodeCombination(KeyCode.MINUS, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination ZOOM_FIT =
            new KeyCodeCombination(KeyCode.DIGIT0, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination ZOOM_ACTUAL =
            new KeyCodeCombination(KeyCode.DIGIT1, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination TOGGLE_RULERS =
            new KeyCodeCombination(KeyCode.R, KeyCombination.SHORTCUT_DOWN);

    public static final KeyCombination LEVELS =
            new KeyCodeCombination(KeyCode.L, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination CURVES =
            new KeyCodeCombination(KeyCode.M, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination HUE_SATURATION =
            new KeyCodeCombination(KeyCode.U, KeyCombination.SHORTCUT_DOWN);
    public static final KeyCombination INVERT_COLORS =
            new KeyCodeCombination(KeyCode.I, KeyCombination.SHORTCUT_DOWN);

    private final Node root;
    private final EditorActions actions;
    private final Supplier<CanvasView> activeCanvasSupplier;

    private Scene attachedScene;
    private Window attachedWindow;

    private final EventHandler<KeyEvent> keyPressedFilter = this::onKeyPressed;
    private final EventHandler<KeyEvent> keyReleasedFilter = this::onKeyReleased;
    private final ChangeListener<Boolean> windowFocusListener = (obs, oldVal, focused) -> onWindowFocusChanged(focused);
    private final ChangeListener<Window> sceneWindowListener = (obs, oldWin, newWin) -> attachWindow(newWin);
    private final ChangeListener<Scene> rootSceneListener = (obs, oldScene, newScene) -> attachScene(newScene);

    private Shortcuts(Node root, EditorActions actions, Supplier<CanvasView> activeCanvasSupplier) {
        this.root = Objects.requireNonNull(root, "root");
        this.actions = Objects.requireNonNull(actions, "actions");
        this.activeCanvasSupplier = Objects.requireNonNull(activeCanvasSupplier, "activeCanvasSupplier");
        root.sceneProperty().addListener(rootSceneListener);
        attachScene(root.getScene());
    }

    public static Shortcuts install(
            Node root, EditorActions actions, Supplier<CanvasView> activeCanvasSupplier) {
        return new Shortcuts(root, actions, activeCanvasSupplier);
    }

    /**
     * Dispatches a key press event cleanly; returns {@code true} if handled and consumed.
     */
    public static boolean handleKeyPressed(
            KeyEvent event,
            Node focusOwner,
            EditorActions actions,
            CanvasView activeCanvas) {
        if (event == null || actions == null) {
            return false;
        }
        boolean textFocused = isTextInputTarget(event.getTarget()) || isTextInputTarget(focusOwner);
        boolean shortcutDown = event.isShortcutDown();
        boolean shiftDown = event.isShiftDown();
        boolean altDown = event.isAltDown();
        KeyCode code = event.getCode();

        if (!textFocused && code == KeyCode.SPACE && !shortcutDown && !altDown) {
            if (activeCanvas != null && !isSpaceConsumingControl(focusOwner)) {
                activeCanvas.setSpacePanActive(true);
                if (focusOwner == activeCanvas) {
                    event.consume();
                    return true;
                }
            }
            return false;
        }

        if (!textFocused && !shortcutDown && !altDown) {
            if (!shiftDown && code == KeyCode.DELETE) {
                actions.clearSelection();
                event.consume();
                return true;
            }
            if (shiftDown && (code == KeyCode.DELETE || code == KeyCode.BACK_SPACE)) {
                actions.fillSelection();
                event.consume();
                return true;
            }
            if (activeCanvas != null && shouldRouteToolKey(code, shiftDown, focusOwner, activeCanvas)) {
                ToolKey toolKey = InputRouter.mapToolKey(event);
                if (toolKey != null && activeCanvas.dispatchToolKey(toolKey)) {
                    event.consume();
                    return true;
                }
            }
            if (!shiftDown) {
                if (code == KeyCode.OPEN_BRACKET) {
                    actions.stepBrushSize(false);
                    event.consume();
                    return true;
                }
                if (code == KeyCode.CLOSE_BRACKET) {
                    actions.stepBrushSize(true);
                    event.consume();
                    return true;
                }
                if (code == KeyCode.X) {
                    actions.swapColors();
                    event.consume();
                    return true;
                }
                if (code == KeyCode.D) {
                    actions.resetColors();
                    event.consume();
                    return true;
                }
                if (code.isLetterKey() && actions.selectToolByShortcut(code.getName())) {
                    event.consume();
                    return true;
                }
            }
        }

        if (shortcutDown && !altDown) {
            if (!shiftDown && NEW_DOCUMENT.match(event)) {
                actions.newDocument();
                event.consume();
                return true;
            }
            if (!shiftDown && OPEN_IMAGE.match(event)) {
                actions.openImage();
                event.consume();
                return true;
            }
            if (!shiftDown && CLOSE_TAB.match(event)) {
                actions.requestCloseTab(actions.context().activeSession());
                event.consume();
                return true;
            }
            if (!shiftDown && SAVE.match(event)) {
                actions.save();
                event.consume();
                return true;
            }
            if (SAVE_AS.match(event)) {
                actions.saveAs();
                event.consume();
                return true;
            }
            if (EXPORT.match(event)) {
                actions.exportImage();
                event.consume();
                return true;
            }
            if (!textFocused && !shiftDown && UNDO.match(event)) {
                actions.undo();
                event.consume();
                return true;
            }
            if (!textFocused && REDO.match(event)) {
                actions.redo();
                event.consume();
                return true;
            }
            if (NEW_LAYER.match(event)) {
                actions.newLayer();
                event.consume();
                return true;
            }
            if (!textFocused && !shiftDown && DUPLICATE_LAYER.match(event)) {
                actions.duplicateLayer();
                event.consume();
                return true;
            }
            if (!shiftDown && TOGGLE_RULERS.match(event)) {
                actions.toggleRulers();
                event.consume();
                return true;
            }
            if (!textFocused && !shiftDown && SELECT_ALL.match(event)) {
                actions.selectAll();
                event.consume();
                return true;
            }
            if (!shiftDown && DESELECT.match(event)) {
                actions.deselect();
                event.consume();
                return true;
            }
            if (INVERT_SELECTION.match(event)) {
                actions.invertSelection();
                event.consume();
                return true;
            }
            if (!textFocused && !shiftDown && INVERT_COLORS.match(event)) {
                actions.applyFilterById(InvertFilter.ID);
                event.consume();
                return true;
            }
            if (!textFocused && !shiftDown && LEVELS.match(event)) {
                actions.applyFilterById(LevelsFilter.ID);
                event.consume();
                return true;
            }
            if (!textFocused && !shiftDown && CURVES.match(event)) {
                actions.applyFilterById(CurvesFilter.ID);
                event.consume();
                return true;
            }
            if (!textFocused && !shiftDown && HUE_SATURATION.match(event)) {
                actions.applyFilterById(HueSaturationFilter.ID);
                event.consume();
                return true;
            }
            if (!textFocused && !shiftDown && CUT.match(event)) {
                actions.cut();
                event.consume();
                return true;
            }
            if (!textFocused && !shiftDown && COPY.match(event)) {
                actions.copy();
                event.consume();
                return true;
            }
            if (!textFocused && !shiftDown && PASTE.match(event)) {
                actions.paste();
                event.consume();
                return true;
            }
            if (!textFocused && !shiftDown && FREE_TRANSFORM.match(event)) {
                actions.freeTransform();
                event.consume();
                return true;
            }
            if (!textFocused && !shiftDown && MERGE_DOWN.match(event)) {
                actions.mergeDown();
                event.consume();
                return true;
            }
            if (!textFocused && !shiftDown && GROUP_LAYERS.match(event)) {
                actions.groupLayers();
                event.consume();
                return true;
            }
            if (!textFocused && UNGROUP_LAYERS.match(event)) {
                actions.ungroupLayers();
                event.consume();
                return true;
            }
            if (isZoomInKey(code)) {
                actions.zoomIn();
                event.consume();
                return true;
            }
            if (isZoomOutKey(code, shiftDown)) {
                actions.zoomOut();
                event.consume();
                return true;
            }
            if (!shiftDown && (code == KeyCode.DIGIT0 || code == KeyCode.NUMPAD0)) {
                actions.zoomFit();
                event.consume();
                return true;
            }
            if (!shiftDown && (code == KeyCode.DIGIT1 || code == KeyCode.NUMPAD1)) {
                actions.zoomActualSize();
                event.consume();
                return true;
            }
        }
        if (shortcutDown && altDown && !shiftDown && CLIPPING_MASK.match(event)) {
            actions.toggleClippingMask();
            event.consume();
            return true;
        }
        return false;
    }

    private static boolean shouldRouteToolKey(
            KeyCode code, boolean shiftDown, Node focusOwner, CanvasView activeCanvas) {
        if (code == KeyCode.ESCAPE) {
            return (activeCanvas.hasActiveToolSession() && !isComboPopupOpen(focusOwner))
                    || focusOwner == activeCanvas;
        }
        if (code == KeyCode.ENTER) {
            if (isComboPopupOpen(focusOwner) || focusOwner instanceof ButtonBase) {
                return false;
            }
            return activeCanvas.hasActiveToolSession() || focusOwner == activeCanvas;
        }
        if (code == KeyCode.BACK_SPACE && !shiftDown) {
            return activeCanvas.hasActiveToolSession() || focusOwner == activeCanvas;
        }
        return focusOwner == activeCanvas
                && (code == KeyCode.UP || code == KeyCode.DOWN || code == KeyCode.LEFT || code == KeyCode.RIGHT);
    }

    private static boolean isComboPopupOpen(Node focusOwner) {
        return focusOwner instanceof ComboBoxBase<?> combo && combo.isShowing();
    }

    public void dispose() {
        root.sceneProperty().removeListener(rootSceneListener);
        attachScene(null);
    }

    private void onKeyPressed(KeyEvent event) {
        Node focusOwner = attachedScene != null ? attachedScene.getFocusOwner() : null;
        boolean handled = handleKeyPressed(event, focusOwner, actions, activeCanvasSupplier.get());
        if (!handled && isTextSuppressedMenuAccelerator(event, focusOwner)) {
            // Prevent Scene menu accelerators from firing while user is typing in a TextInputControl.
            event.consume();
        }
    }

    private static boolean isTextSuppressedMenuAccelerator(KeyEvent event, Node focusOwner) {
        if (event == null || !event.isShortcutDown() || event.isAltDown() || event.isShiftDown()) {
            return false;
        }
        if (!isTextInputTarget(event.getTarget()) && !isTextInputTarget(focusOwner)) {
            return false;
        }
        return INVERT_COLORS.match(event)
                || LEVELS.match(event)
                || CURVES.match(event)
                || HUE_SATURATION.match(event);
    }

    private void onKeyReleased(KeyEvent event) {
        if (event.getCode() == KeyCode.SPACE) {
            CanvasView canvas = activeCanvasSupplier.get();
            if (canvas != null) {
                canvas.setSpacePanActive(false);
            }
        }
    }

    private void onWindowFocusChanged(Boolean focused) {
        if (!Boolean.TRUE.equals(focused)) {
            CanvasView canvas = activeCanvasSupplier.get();
            if (canvas != null) {
                canvas.setSpacePanActive(false);
            }
        }
    }

    private void attachScene(Scene newScene) {
        if (attachedScene == newScene) {
            return;
        }
        if (attachedScene != null) {
            attachedScene.removeEventFilter(KeyEvent.KEY_PRESSED, keyPressedFilter);
            attachedScene.removeEventFilter(KeyEvent.KEY_RELEASED, keyReleasedFilter);
            attachedScene.windowProperty().removeListener(sceneWindowListener);
        }
        attachWindow(null);
        attachedScene = newScene;
        if (attachedScene != null) {
            attachedScene.addEventFilter(KeyEvent.KEY_PRESSED, keyPressedFilter);
            attachedScene.addEventFilter(KeyEvent.KEY_RELEASED, keyReleasedFilter);
            attachedScene.windowProperty().addListener(sceneWindowListener);
            attachWindow(attachedScene.getWindow());
        }
    }

    private void attachWindow(Window newWindow) {
        if (attachedWindow == newWindow) {
            return;
        }
        if (attachedWindow != null) {
            attachedWindow.focusedProperty().removeListener(windowFocusListener);
        }
        attachedWindow = newWindow;
        if (attachedWindow != null) {
            attachedWindow.focusedProperty().addListener(windowFocusListener);
        }
    }

    private static boolean isZoomInKey(KeyCode code) {
        return code == KeyCode.PLUS || code == KeyCode.ADD || code == KeyCode.EQUALS;
    }

    private static boolean isZoomOutKey(KeyCode code, boolean shiftDown) {
        return !shiftDown && (code == KeyCode.MINUS || code == KeyCode.SUBTRACT);
    }

    private static boolean isTextInputTarget(EventTarget target) {
        if (!(target instanceof Node node)) {
            return false;
        }
        Node current = node;
        while (current != null) {
            if (current instanceof TextInputControl) {
                return true;
            }
            current = current.getParent();
        }
        return false;
    }

    private static boolean isSpaceConsumingControl(Node focusOwner) {
        return focusOwner instanceof ButtonBase
                || focusOwner instanceof ComboBoxBase<?>
                || focusOwner instanceof Slider;
    }
}
