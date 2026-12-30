package com.photonest.ui.canvas;

import com.photonest.core.Document;
import com.photonest.core.Guide;
import com.photonest.core.TextSpec;
import com.photonest.engine.Compositor;
import com.photonest.history.History;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.tool.BrushTool;
import com.photonest.tool.BucketTool;
import com.photonest.tool.CloneTool;
import com.photonest.tool.CropTool;
import com.photonest.tool.EraserTool;
import com.photonest.tool.EyedropperTool;
import com.photonest.tool.FreeTransformTool;
import com.photonest.tool.GradientTool;
import com.photonest.tool.HandTool;
import com.photonest.tool.HealingTool;
import com.photonest.tool.LassoTool;
import com.photonest.tool.MagicWandTool;
import com.photonest.tool.MarqueeTool;
import com.photonest.tool.MoveTool;
import com.photonest.tool.OverlayShape;
import com.photonest.tool.PolygonLassoTool;
import com.photonest.tool.ShapeTool;
import com.photonest.tool.SmudgeTool;
import com.photonest.tool.TextTool;
import com.photonest.tool.ToneTool;
import com.photonest.tool.Tool;
import com.photonest.tool.ToolContext;
import com.photonest.tool.ToolEvent;
import com.photonest.tool.ToolKey;
import com.photonest.tool.ToolOptions;
import com.photonest.ui.EditorActions;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.event.EventHandler;
import javafx.geometry.Point2D;
import javafx.scene.Cursor;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.stage.Window;

/**
 * Routes mouse, scroll-wheel, keyboard ({@link ToolKey}), and Space-pan events on {@link CanvasView}
 * to the active {@link Tool} in document coordinates via {@link ViewTransform}.
 */
public final class InputRouter {

    private static final double WHEEL_STEP_FACTOR = 1.15;

    interface Host {
        void onViewportTransformed();

        void requestOverlayRedraw();

        void setViewportCursor(Cursor cursor);

        void requestViewportFocus();
    }

    private final EditorContext context;
    private final DocumentSession session;
    private final ViewTransform viewTransform;
    private final Host host;
    private final Compositor compositor = new Compositor();

    private CanvasView installedView;
    private boolean panning;
    private boolean spacePressed;
    private boolean pointerInside;
    private boolean suppressDragUntilRelease;
    private Tool activeGestureTool;
    private MouseButton activeGestureButton;
    private MouseButton activePanButton;
    private Guide.Axis draggingGuideAxis;
    private Guide previewGuide;
    private double lastDragX;
    private double lastDragY;
    private double lastViewX = Double.NaN;
    private double lastViewY = Double.NaN;
    private BiConsumer<Integer, Integer> cursorReporter;
    private EditorActions.UiPrompter uiPrompter;
    private boolean disposed;

    private final EventHandler<ScrollEvent> scrollHandler = this::handleScroll;
    private final EventHandler<MouseEvent> mousePressedHandler = this::handleMousePressed;
    private final EventHandler<MouseEvent> mouseDraggedHandler = this::handleMouseDragged;
    private final EventHandler<MouseEvent> mouseReleasedHandler = this::handleMouseReleased;
    private final EventHandler<MouseEvent> mouseMovedHandler = this::handleMouseMoved;
    private final EventHandler<MouseEvent> mouseEnteredHandler = this::handleMouseEntered;
    private final EventHandler<MouseEvent> mouseExitedHandler = this::handleMouseExited;
    private final EventHandler<KeyEvent> keyPressedHandler = this::handleKeyPressed;
    private final EventHandler<KeyEvent> keyReleasedHandler = this::handleKeyReleased;

    private final Runnable toolOptionsListener;
    private final ChangeListener<Tool> activeToolListener;
    private final ChangeListener<DocumentSession> activeSessionListener;

    InputRouter(
            EditorContext context,
            DocumentSession session,
            ViewTransform viewTransform,
            Host host) {
        this.context = Objects.requireNonNull(context, "context");
        this.session = Objects.requireNonNull(session, "session");
        this.viewTransform = Objects.requireNonNull(viewTransform, "viewTransform");
        this.host = Objects.requireNonNull(host, "host");

        this.toolOptionsListener = this::onToolOptionsChanged;
        this.activeToolListener = (obs, oldTool, newTool) -> onActiveToolChanged(oldTool, newTool);
        this.activeSessionListener = (obs, oldSession, newSession) -> onActiveSessionChanged(oldSession, newSession);

        context.toolOptions().addListener(toolOptionsListener);
        context.activeToolProperty().addListener(activeToolListener);
        context.activeSessionProperty().addListener(activeSessionListener);
    }

    private void onToolOptionsChanged() {
        if (disposed) {
            return;
        }
        if (Platform.isFxApplicationThread()) {
            host.requestOverlayRedraw();
        } else {
            Platform.runLater(() -> {
                if (!disposed) {
                    host.requestOverlayRedraw();
                }
            });
        }
    }

    private void onActiveToolChanged(Tool oldTool, Tool newTool) {
        if (disposed) {
            return;
        }
        if (oldTool != null && oldTool != newTool) {
            if (activeGestureTool == oldTool) {
                oldTool.cancel(toolContext());
                activeGestureTool = null;
                suppressDragUntilRelease = true;
            } else if (context.activeSession() == session) {
                oldTool.cancel(toolContext());
            }
        }
        if (pointerInside && Double.isFinite(lastViewX) && Double.isFinite(lastViewY) && newTool != null) {
            newTool.onMove(
                    new ToolEvent(
                            viewTransform.viewToDocX(lastViewX),
                            viewTransform.viewToDocY(lastViewY),
                            false,
                            false,
                            false,
                            ToolEvent.Button.NONE,
                            0),
                    toolContext());
        }
        updateCursor();
        host.requestOverlayRedraw();
    }

    private void onActiveSessionChanged(DocumentSession oldSession, DocumentSession newSession) {
        if (disposed) {
            return;
        }
        if (oldSession == session && newSession != session) {
            cancelActiveGesture();
            panning = false;
            spacePressed = false;
            updateCursor();
        }
    }

    void setCursorReporter(BiConsumer<Integer, Integer> cursorReporter) {
        this.cursorReporter = cursorReporter;
    }

    public void setUiPrompter(EditorActions.UiPrompter uiPrompter) {
        this.uiPrompter = uiPrompter;
    }

    void setSpacePanActive(boolean active) {
        if (this.spacePressed != active) {
            this.spacePressed = active;
            updateCursor();
        }
    }

    void onFocusLost() {
        if (!panning) {
            spacePressed = false;
            updateCursor();
        }
    }

    Guide previewGuide() {
        return previewGuide;
    }

    boolean hasActiveGesture() {
        return activeGestureTool != null || draggingGuideAxis != null;
    }

    boolean hasActiveToolSession() {
        if (activeGestureTool != null) {
            return true;
        }
        Tool active = context.activeTool();
        if (active instanceof CropTool ct) {
            return ct.hasCropRect();
        }
        if (active instanceof FreeTransformTool ft) {
            return ft.isEditing();
        }
        if (active instanceof PolygonLassoTool pt) {
            return !pt.overlay(toolContext()).isEmpty();
        }
        return false;
    }

    void cancelActiveGesture() {
        boolean cancelled = false;
        if (draggingGuideAxis != null) {
            draggingGuideAxis = null;
            previewGuide = null;
            cancelled = true;
        }
        if (activeGestureTool != null) {
            activeGestureTool.cancel(toolContext());
            activeGestureTool = null;
            suppressDragUntilRelease = true;
            cancelled = true;
        }
        Tool active = context.activeTool();
        if (active != null && hasActiveToolSession()) {
            active.cancel(toolContext());
            cancelled = true;
        }
        if (cancelled) {
            host.requestOverlayRedraw();
        }
    }

    void onViewportTransformChanged() {
        if (disposed || !pointerInside || activeGestureTool != null) {
            return;
        }
        if (Double.isFinite(lastViewX) && Double.isFinite(lastViewY)) {
            Tool active = context.activeTool();
            if (active != null) {
                Point2D docPt = viewTransform.viewToDoc(lastViewX, lastViewY);
                active.onMove(
                        new ToolEvent(
                                docPt.getX(),
                                docPt.getY(),
                                false,
                                false,
                                false,
                                ToolEvent.Button.NONE,
                                0),
                        toolContext());
                host.requestOverlayRedraw();
            }
        }
    }

    boolean dispatchToolKey(ToolKey key) {
        if (disposed || key == null) {
            return false;
        }
        Tool target = activeGestureTool != null ? activeGestureTool : context.activeTool();
        if (target == null || !doesToolAcceptKey(target, key)) {
            return false;
        }
        boolean hadGesture = activeGestureTool != null;
        target.onKey(key, toolContext());
        if (key.code() == ToolKey.Code.ESCAPE && hadGesture) {
            activeGestureTool = null;
            suppressDragUntilRelease = true;
        }
        host.requestOverlayRedraw();
        return true;
    }

    private boolean doesToolAcceptKey(Tool target, ToolKey key) {
        return switch (key.code()) {
            case DELETE -> false;
            case UP, DOWN, LEFT, RIGHT -> target instanceof MoveTool;
            case ENTER -> (target instanceof CropTool ct && ct.hasCropRect())
                    || (target instanceof FreeTransformTool ft && ft.isEditing())
                    || (target instanceof PolygonLassoTool pt && !pt.overlay(toolContext()).isEmpty());
            case BACKSPACE -> target instanceof PolygonLassoTool pt
                    && !pt.overlay(toolContext()).isEmpty();
            case ESCAPE -> activeGestureTool == target
                    || (target instanceof CropTool ct && ct.hasCropRect())
                    || (target instanceof FreeTransformTool ft && ft.isEditing())
                    || (target instanceof PolygonLassoTool pt && !pt.overlay(toolContext()).isEmpty());
        };
    }

    List<OverlayShape> collectOverlayShapes() {
        if (disposed) {
            return List.of();
        }
        Tool active = context.activeTool();
        if (active == null) {
            return List.of();
        }
        List<OverlayShape> raw = active.overlay(toolContext());
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        if (pointerInside || activeGestureTool != null) {
            return raw;
        }
        List<OverlayShape> nonCursor = new ArrayList<>(raw.size());
        for (OverlayShape shape : raw) {
            if (!isCursorShape(shape)) {
                nonCursor.add(shape);
            }
        }
        return nonCursor;
    }

    void updateCursor() {
        if (panning) {
            host.setViewportCursor(Cursor.CLOSED_HAND);
            return;
        }
        Tool active = context.activeTool();
        if (spacePressed || active instanceof HandTool) {
            host.setViewportCursor(Cursor.OPEN_HAND);
            return;
        }
        if (active instanceof MoveTool) {
            host.setViewportCursor(Cursor.MOVE);
            return;
        }
        if (active instanceof TextTool) {
            host.setViewportCursor(Cursor.TEXT);
            return;
        }
        if (active instanceof BrushTool
                || active instanceof EraserTool
                || active instanceof BucketTool
                || active instanceof GradientTool
                || active instanceof CloneTool
                || active instanceof HealingTool
                || active instanceof ToneTool
                || active instanceof SmudgeTool
                || active instanceof ShapeTool
                || active instanceof EyedropperTool
                || active instanceof MarqueeTool
                || active instanceof LassoTool
                || active instanceof PolygonLassoTool
                || active instanceof MagicWandTool
                || active instanceof CropTool
                || active instanceof FreeTransformTool) {
            host.setViewportCursor(Cursor.CROSSHAIR);
            return;
        }
        host.setViewportCursor(Cursor.DEFAULT);
    }

    void install(CanvasView view) {
        Objects.requireNonNull(view, "view");
        this.installedView = view;
        view.addEventHandler(ScrollEvent.SCROLL, scrollHandler);
        view.addEventHandler(MouseEvent.MOUSE_PRESSED, mousePressedHandler);
        view.addEventHandler(MouseEvent.MOUSE_DRAGGED, mouseDraggedHandler);
        view.addEventHandler(MouseEvent.MOUSE_RELEASED, mouseReleasedHandler);
        view.addEventHandler(MouseEvent.MOUSE_MOVED, mouseMovedHandler);
        view.addEventHandler(MouseEvent.MOUSE_ENTERED, mouseEnteredHandler);
        view.addEventHandler(MouseEvent.MOUSE_EXITED, mouseExitedHandler);
        view.addEventHandler(KeyEvent.KEY_PRESSED, keyPressedHandler);
        view.addEventHandler(KeyEvent.KEY_RELEASED, keyReleasedHandler);
    }

    void dispose() {
        if (disposed) {
            return;
        }
        cancelActiveGesture();
        disposed = true;
        context.toolOptions().removeListener(toolOptionsListener);
        context.activeToolProperty().removeListener(activeToolListener);
        context.activeSessionProperty().removeListener(activeSessionListener);
        if (installedView != null) {
            installedView.removeEventHandler(ScrollEvent.SCROLL, scrollHandler);
            installedView.removeEventHandler(MouseEvent.MOUSE_PRESSED, mousePressedHandler);
            installedView.removeEventHandler(MouseEvent.MOUSE_DRAGGED, mouseDraggedHandler);
            installedView.removeEventHandler(MouseEvent.MOUSE_RELEASED, mouseReleasedHandler);
            installedView.removeEventHandler(MouseEvent.MOUSE_MOVED, mouseMovedHandler);
            installedView.removeEventHandler(MouseEvent.MOUSE_ENTERED, mouseEnteredHandler);
            installedView.removeEventHandler(MouseEvent.MOUSE_EXITED, mouseExitedHandler);
            installedView.removeEventHandler(KeyEvent.KEY_PRESSED, keyPressedHandler);
            installedView.removeEventHandler(KeyEvent.KEY_RELEASED, keyReleasedHandler);
            installedView = null;
        }
        cursorReporter = null;
    }

    public static ToolKey mapToolKey(KeyEvent event) {
        if (event == null) {
            return null;
        }
        ToolKey.Code mapped = switch (event.getCode()) {
            case ENTER -> ToolKey.Code.ENTER;
            case ESCAPE -> ToolKey.Code.ESCAPE;
            case UP -> ToolKey.Code.UP;
            case DOWN -> ToolKey.Code.DOWN;
            case LEFT -> ToolKey.Code.LEFT;
            case RIGHT -> ToolKey.Code.RIGHT;
            case DELETE -> ToolKey.Code.DELETE;
            case BACK_SPACE -> ToolKey.Code.BACKSPACE;
            default -> null;
        };
        if (mapped == null) {
            return null;
        }
        return new ToolKey(
                mapped,
                event.isShiftDown(),
                event.isAltDown(),
                event.isControlDown() || event.isShortcutDown());
    }

    private void handleScroll(ScrollEvent event) {
        lastViewX = event.getX();
        lastViewY = event.getY();
        if (event.isControlDown() || event.isShortcutDown()) {
            double delta = event.getDeltaY();
            if (delta != 0.0) {
                double rawFactor = Math.pow(WHEEL_STEP_FACTOR, delta / 40.0);
                double factor = Double.isFinite(rawFactor) ? Math.clamp(rawFactor, 0.1, 10.0) : 1.0;
                viewTransform.zoomAt(
                        event.getX(),
                        event.getY(),
                        factor,
                        DocumentSession.MIN_ZOOM,
                        DocumentSession.MAX_ZOOM);
                host.onViewportTransformed();
                reportCursorAtView(event.getX(), event.getY());
            }
            event.consume();
            return;
        }

        double dx = event.getDeltaX();
        double dy = event.getDeltaY();
        if (event.isShiftDown() && dx == 0.0 && dy != 0.0) {
            dx = dy;
            dy = 0.0;
        }
        if (dx != 0.0 || dy != 0.0) {
            viewTransform.panBy(dx, dy);
            host.onViewportTransformed();
            reportCursorAtView(event.getX(), event.getY());
            Tool active = context.activeTool();
            if (active != null && activeGestureTool == null) {
                Point2D docPt = viewTransform.viewToDoc(event.getX(), event.getY());
                active.onMove(
                        new ToolEvent(
                                docPt.getX(),
                                docPt.getY(),
                                event.isShiftDown(),
                                event.isAltDown(),
                                event.isControlDown() || event.isShortcutDown(),
                                ToolEvent.Button.NONE,
                                0),
                        toolContext());
            }
        }
        event.consume();
    }

    private void handleMousePressed(MouseEvent event) {
        host.requestViewportFocus();
        pointerInside = true;
        lastViewX = event.getX();
        lastViewY = event.getY();
        reportCursorAtView(event.getX(), event.getY());

        if (panning || activeGestureTool != null || draggingGuideAxis != null || suppressDragUntilRelease) {
            event.consume();
            return;
        }

        if (session.isShowRulers() && event.getButton() == MouseButton.PRIMARY && !spacePressed) {
            double vx = event.getX();
            double vy = event.getY();
            if (vy >= 0.0 && vy < GridAndGuidesRenderer.RULER_SIZE && vx >= GridAndGuidesRenderer.RULER_SIZE) {
                draggingGuideAxis = Guide.Axis.HORIZONTAL;
                previewGuide = new Guide(Guide.Axis.HORIZONTAL, viewTransform.viewToDocY(vy));
                host.requestOverlayRedraw();
                event.consume();
                return;
            }
            if (vx >= 0.0 && vx < GridAndGuidesRenderer.RULER_SIZE && vy >= GridAndGuidesRenderer.RULER_SIZE) {
                draggingGuideAxis = Guide.Axis.VERTICAL;
                previewGuide = new Guide(Guide.Axis.VERTICAL, viewTransform.viewToDocX(vx));
                host.requestOverlayRedraw();
                event.consume();
                return;
            }
        }

        boolean panGesture = event.getButton() == MouseButton.MIDDLE
                || (spacePressed && event.getButton() == MouseButton.PRIMARY)
                || (context.activeTool() instanceof HandTool
                        && event.getButton() == MouseButton.PRIMARY);
        if (panGesture) {
            panning = true;
            activePanButton = event.getButton();
            lastDragX = event.getX();
            lastDragY = event.getY();
            host.setViewportCursor(Cursor.CLOSED_HAND);
            event.consume();
            return;
        }

        Tool tool = context.activeTool();
        if (tool != null && event.getButton() != MouseButton.NONE) {
            activeGestureTool = tool;
            activeGestureButton = event.getButton();
            tool.onPress(toToolEvent(event, true), toolContext());
            host.requestOverlayRedraw();
            event.consume();
        }
    }

    private void handleMouseDragged(MouseEvent event) {
        pointerInside = true;
        lastViewX = event.getX();
        lastViewY = event.getY();
        reportCursorAtView(event.getX(), event.getY());
        if (draggingGuideAxis != null) {
            double pos = draggingGuideAxis == Guide.Axis.HORIZONTAL
                    ? viewTransform.viewToDocY(event.getY())
                    : viewTransform.viewToDocX(event.getX());
            previewGuide = new Guide(draggingGuideAxis, pos);
            host.requestOverlayRedraw();
            event.consume();
            return;
        }
        if (panning) {
            if (!isButtonStillDown(event, activePanButton)) {
                return;
            }
            double dx = event.getX() - lastDragX;
            double dy = event.getY() - lastDragY;
            lastDragX = event.getX();
            lastDragY = event.getY();
            if (dx != 0.0 || dy != 0.0) {
                viewTransform.panBy(dx, dy);
                host.onViewportTransformed();
            }
            event.consume();
            return;
        }
        if (suppressDragUntilRelease) {
            event.consume();
            return;
        }

        Tool tool = activeGestureTool != null ? activeGestureTool : context.activeTool();
        if (tool != null && (activeGestureButton == null || isButtonStillDown(event, activeGestureButton))) {
            tool.onDrag(toToolEvent(event, true), toolContext());
            host.requestOverlayRedraw();
            event.consume();
        }
    }

    private void handleMouseReleased(MouseEvent event) {
        lastViewX = event.getX();
        lastViewY = event.getY();
        boolean allButtonsReleased =
                !event.isPrimaryButtonDown()
                        && !event.isSecondaryButtonDown()
                        && !event.isMiddleButtonDown();

        if (draggingGuideAxis != null) {
            if (event.getButton() == MouseButton.PRIMARY || allButtonsReleased) {
                Guide.Axis axis = draggingGuideAxis;
                boolean insideCanvas = axis == Guide.Axis.HORIZONTAL
                        ? event.getY() >= GridAndGuidesRenderer.RULER_SIZE
                        : event.getX() >= GridAndGuidesRenderer.RULER_SIZE;
                if (insideCanvas) {
                    double pos = axis == Guide.Axis.HORIZONTAL
                            ? viewTransform.viewToDocY(event.getY())
                            : viewTransform.viewToDocX(event.getX());
                    session.history().execute(
                            com.photonest.history.GuidesEdit.addGuide(session.document(), new Guide(axis, pos)));
                    if (!session.isShowGuides()) {
                        session.setShowGuides(true);
                    }
                }
                draggingGuideAxis = null;
                previewGuide = null;
                host.requestOverlayRedraw();
            }
            event.consume();
            return;
        }

        if (panning) {
            if (event.getButton() == activePanButton || allButtonsReleased) {
                panning = false;
                activePanButton = null;
                updateCursor();
                host.requestOverlayRedraw();
            }
            event.consume();
            return;
        }
        if (suppressDragUntilRelease) {
            if (event.getButton() == activeGestureButton || allButtonsReleased) {
                suppressDragUntilRelease = false;
                activeGestureButton = null;
                host.requestOverlayRedraw();
            }
            event.consume();
            return;
        }

        if (activeGestureTool != null && event.getButton() != activeGestureButton && !allButtonsReleased) {
            event.consume();
            return;
        }

        Tool tool = activeGestureTool != null ? activeGestureTool : context.activeTool();
        activeGestureTool = null;
        activeGestureButton = null;
        if (tool != null) {
            tool.onRelease(toToolEvent(event, true), toolContext());
            host.requestOverlayRedraw();
            event.consume();
        }
    }

    private static boolean isButtonStillDown(MouseEvent event, MouseButton button) {
        if (button == null) {
            return false;
        }
        return switch (button) {
            case PRIMARY -> event.isPrimaryButtonDown();
            case SECONDARY -> event.isSecondaryButtonDown();
            case MIDDLE -> event.isMiddleButtonDown();
            default -> false;
        };
    }

    private void handleMouseMoved(MouseEvent event) {
        pointerInside = true;
        lastViewX = event.getX();
        lastViewY = event.getY();
        reportCursorAtView(event.getX(), event.getY());
        Tool tool = context.activeTool();
        if (tool != null) {
            tool.onMove(toToolEvent(event), toolContext());
            host.requestOverlayRedraw();
        }
    }

    private void handleMouseEntered(MouseEvent event) {
        pointerInside = true;
        lastViewX = event.getX();
        lastViewY = event.getY();
        reportCursorAtView(event.getX(), event.getY());
        Tool tool = context.activeTool();
        if (tool != null && activeGestureTool == null) {
            tool.onMove(toToolEvent(event), toolContext());
        }
        host.requestOverlayRedraw();
    }

    private void handleMouseExited(MouseEvent event) {
        pointerInside = false;
        reportCursor(null, null);
        host.requestOverlayRedraw();
    }

    private void handleKeyPressed(KeyEvent event) {
        if (event.getCode() == KeyCode.SPACE && !event.isShortcutDown() && !event.isAltDown()) {
            setSpacePanActive(true);
            event.consume();
            return;
        }
        ToolKey toolKey = mapToolKey(event);
        if (toolKey != null && !event.isShortcutDown() && !event.isAltDown()) {
            if (dispatchToolKey(toolKey)) {
                event.consume();
            }
        }
    }

    private void handleKeyReleased(KeyEvent event) {
        if (event.getCode() == KeyCode.SPACE) {
            setSpacePanActive(false);
            event.consume();
        }
    }

    private void reportCursorAtView(double viewX, double viewY) {
        Point2D docPoint = viewTransform.viewToDoc(viewX, viewY);
        reportCursor((int) Math.floor(docPoint.getX()), (int) Math.floor(docPoint.getY()));
    }

    private void reportCursor(Integer docX, Integer docY) {
        if (cursorReporter != null) {
            cursorReporter.accept(docX, docY);
        }
    }

    private ToolEvent toToolEvent(MouseEvent event) {
        return toToolEvent(event, false);
    }

    private ToolEvent toToolEvent(MouseEvent event, boolean applySnap) {
        Point2D docPoint = viewTransform.viewToDoc(event.getX(), event.getY());
        if (applySnap) {
            docPoint = GridAndGuidesRenderer.snapPoint(
                    docPoint.getX(),
                    docPoint.getY(),
                    session,
                    viewTransform.zoom(),
                    event.isAltDown());
        }
        ToolEvent.Button button = switch (event.getButton()) {
            case PRIMARY -> ToolEvent.Button.PRIMARY;
            case SECONDARY -> ToolEvent.Button.SECONDARY;
            case MIDDLE -> ToolEvent.Button.MIDDLE;
            default -> ToolEvent.Button.NONE;
        };
        return new ToolEvent(
                docPoint.getX(),
                docPoint.getY(),
                event.isShiftDown(),
                event.isAltDown(),
                event.isControlDown() || event.isShortcutDown(),
                button,
                event.getClickCount());
    }

    ToolContext toolContext() {
        return new ToolContext() {
            @Override
            public Document document() {
                return session.document();
            }

            @Override
            public History history() {
                return session.history();
            }

            @Override
            public ToolOptions options() {
                return context.toolOptions();
            }

            @Override
            public Compositor compositor() {
                return compositor;
            }

            @Override
            public int foregroundArgb() {
                return context.foregroundArgb();
            }

            @Override
            public int backgroundArgb() {
                return context.backgroundArgb();
            }

            @Override
            public void setForegroundArgb(int argb) {
                context.setForegroundArgb(argb);
            }

            @Override
            public void setBackgroundArgb(int argb) {
                context.setBackgroundArgb(argb);
            }

            @Override
            public void reportStatus(String message) {
                context.setStatusMessage(message);
            }

            @Override
            public double zoom() {
                return viewTransform.zoom();
            }

            @Override
            public boolean editingLayerMask() {
                return session.isEditingMask();
            }

            @Override
            public Optional<TextSpec> promptText(TextSpec initial) {
                if (uiPrompter == null) {
                    return Optional.empty();
                }
                Window owner = installedView != null && installedView.getScene() != null
                        ? installedView.getScene().getWindow()
                        : null;
                return uiPrompter.promptText(owner, initial);
            }
        };
    }

    private static boolean isCursorShape(OverlayShape shape) {
        return switch (shape) {
            case OverlayShape.Line line -> line.style() == OverlayShape.Style.CURSOR;
            case OverlayShape.Rectangle rect -> rect.style() == OverlayShape.Style.CURSOR;
            case OverlayShape.Ellipse ellipse -> ellipse.style() == OverlayShape.Style.CURSOR;
            case OverlayShape.Polyline polyline -> polyline.style() == OverlayShape.Style.CURSOR;
            case OverlayShape.Handle handle -> false;
        };
    }
}
