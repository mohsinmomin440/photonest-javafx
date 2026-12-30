package com.photonest.ui.canvas;

import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.Compositor;
import com.photonest.engine.Premultiply;
import com.photonest.selection.OutlineTracer;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.tool.OverlayShape;
import com.photonest.tool.ToolContext;
import com.photonest.tool.ToolKey;
import com.photonest.ui.EditorActions;
import java.nio.IntBuffer;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import javafx.animation.AnimationTimer;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.PixelBuffer;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.paint.ImagePattern;

/**
 * Interactive document viewport combining a composited image {@link Canvas} and an overlay {@link Canvas}.
 * Both canvases remain viewport-sized; document pixels live in a premultiplied {@link PixelBuffer}
 * updated incrementally from coalesced dirty rectangles.
 */
public final class CanvasView extends Pane {

    /** Neutral greys; keep in step with {@code -photonest-surround} in the theme stylesheets. */
    private static final Color SURROUND_DARK = Color.web("#181818");
    private static final Color SURROUND_LIGHT = Color.web("#c6c6c6");
    private static final Color BORDER_DARK = Color.web("#4a4a4a");
    private static final Color BORDER_LIGHT = Color.web("#9a9a9a");
    private static final int CHECKER_LIGHT = 0xFFD0D0D0;
    private static final int CHECKER_DARK = 0xFFA4A4A4;
    private static final int CHECKER_TILE_SIZE = 12;
    private static final double ZOOM_STEP_FACTOR = 1.25;
    private static final double ANTS_SPEED_PX_PER_SEC = 18.0;
    private static final double ANTS_CYCLE_PX = 8.0;

    private static ImagePattern checkerPattern;

    private final EditorContext context;
    private final DocumentSession session;
    private final Compositor compositor = new Compositor();
    private final ViewTransform viewTransform = new ViewTransform();
    private final OverlayRenderer overlayRenderer = new OverlayRenderer();
    private final InputRouter inputRouter;

    private final Canvas imageCanvas = new Canvas();
    private final Canvas overlayCanvas = new Canvas();

    private PixelImage straightComposite;
    private int[] displayArgbPre;
    private PixelBuffer<IntBuffer> pixelBuffer;
    private WritableImage displayImage;

    private Selection cachedSelection;
    private List<OutlineTracer.Segment> cachedSelectionOutline = List.of();
    private double marchingAntsPhase;
    private long lastAntsNanos;
    private Runnable onOverlayUpdated;

    private Rect pendingDirty;
    private boolean needsComposite = true;
    private boolean needsRedraw = true;
    private boolean needsOverlayRedraw = true;
    private boolean updatingSession;
    private boolean disposed;

    private final Document.Listener docListener = this::onDocumentChanged;
    private final ChangeListener<Number> zoomListener =
            (obs, oldVal, newVal) -> onSessionZoomChanged(newVal.doubleValue());
    private final ChangeListener<Number> panXListener = (obs, oldVal, newVal) -> onSessionPanChanged();
    private final ChangeListener<Number> panYListener = (obs, oldVal, newVal) -> onSessionPanChanged();
    private final ChangeListener<Boolean> fitListener = (obs, oldVal, requested) -> {
        if (Boolean.TRUE.equals(requested)) {
            needsRedraw = true;
            needsOverlayRedraw = true;
        }
    };
    private final ChangeListener<Boolean> focusListener;
    private final ChangeListener<Boolean> overlayToggleListener = (obs, oldVal, newVal) -> {
        needsOverlayRedraw = true;
    };
    private final ChangeListener<Number> gridSpacingListener = (obs, oldVal, newVal) -> {
        needsOverlayRedraw = true;
    };
    private final ChangeListener<Boolean> darkThemeListener = (obs, oldVal, newVal) -> {
        needsRedraw = true;
        needsOverlayRedraw = true;
    };

    private final AnimationTimer renderTimer = new AnimationTimer() {
        @Override
        public void handle(long now) {
            renderFrameIfNeeded(now);
        }
    };

    public CanvasView(EditorContext context, DocumentSession session) {
        this.context = Objects.requireNonNull(context, "context");
        this.session = Objects.requireNonNull(session, "session");

        getStyleClass().add("canvas-surround");
        setMinSize(0, 0);
        setPrefSize(800, 600);
        setFocusTraversable(true);

        imageCanvas.setManaged(false);
        overlayCanvas.setManaged(false);
        overlayCanvas.setMouseTransparent(true);
        getChildren().addAll(imageCanvas, overlayCanvas);

        Document doc = session.document();
        rebuildBackingBuffers(doc);
        syncSelectionOutline(doc);
        viewTransform.set(session.zoom(), session.panX(), session.panY());
        pendingDirty = doc.bounds();

        this.inputRouter = new InputRouter(
                context,
                session,
                viewTransform,
                new InputRouter.Host() {
                    @Override
                    public void onViewportTransformed() {
                        session.setFitRequested(false);
                        syncTransformToSession();
                        needsRedraw = true;
                        needsOverlayRedraw = true;
                    }

                    @Override
                    public void requestOverlayRedraw() {
                        needsOverlayRedraw = true;
                        notifyOverlayUpdated();
                    }

                    @Override
                    public void setViewportCursor(Cursor cursor) {
                        setCursor(cursor);
                    }

                    @Override
                    public void requestViewportFocus() {
                        requestFocus();
                    }
                });
        this.focusListener = (obs, oldVal, focused) -> {
            if (!Boolean.TRUE.equals(focused)) {
                inputRouter.onFocusLost();
            }
        };

        doc.addListener(docListener);
        session.zoomProperty().addListener(zoomListener);
        session.panXProperty().addListener(panXListener);
        session.panYProperty().addListener(panYListener);
        session.fitRequestedProperty().addListener(fitListener);
        session.showRulersProperty().addListener(overlayToggleListener);
        session.showGridProperty().addListener(overlayToggleListener);
        session.showGuidesProperty().addListener(overlayToggleListener);
        session.gridSpacingProperty().addListener(gridSpacingListener);
        context.darkThemeProperty().addListener(darkThemeListener);
        focusedProperty().addListener(focusListener);

        inputRouter.install(this);
        inputRouter.updateCursor();
        renderTimer.start();
    }

    public DocumentSession session() {
        return session;
    }

    public ViewTransform viewTransform() {
        return viewTransform.copy();
    }

    public Canvas overlayCanvas() {
        return overlayCanvas;
    }

    public List<OverlayShape> currentOverlayShapes() {
        return inputRouter.collectOverlayShapes();
    }

    public List<OutlineTracer.Segment> cachedSelectionOutline() {
        return cachedSelectionOutline;
    }

    public double marchingAntsPhase() {
        return marchingAntsPhase;
    }

    public ToolContext toolContext() {
        return inputRouter.toolContext();
    }

    public void setOnOverlayUpdated(Runnable callback) {
        this.onOverlayUpdated = callback;
    }

    public void requestOverlayRedraw() {
        needsOverlayRedraw = true;
        notifyOverlayUpdated();
    }

    public void setCursorReporter(BiConsumer<Integer, Integer> cursorReporter) {
        inputRouter.setCursorReporter(cursorReporter);
    }

    public void setUiPrompter(EditorActions.UiPrompter uiPrompter) {
        inputRouter.setUiPrompter(uiPrompter);
    }

    public void setSpacePanActive(boolean active) {
        inputRouter.setSpacePanActive(active);
    }

    public boolean dispatchToolKey(ToolKey key) {
        return inputRouter.dispatchToolKey(key);
    }

    public boolean hasActiveGesture() {
        return inputRouter.hasActiveGesture();
    }

    public boolean hasActiveToolSession() {
        return inputRouter.hasActiveToolSession();
    }

    public void cancelActiveGesture() {
        inputRouter.cancelActiveGesture();
    }

    public void zoomIn() {
        zoomByFactorAtCenter(ZOOM_STEP_FACTOR);
    }

    public void zoomOut() {
        zoomByFactorAtCenter(1.0 / ZOOM_STEP_FACTOR);
    }

    public void zoomTo(double targetZoom) {
        viewTransform.zoomToAt(
                getWidth() * 0.5,
                getHeight() * 0.5,
                targetZoom,
                DocumentSession.MIN_ZOOM,
                DocumentSession.MAX_ZOOM);
        session.setFitRequested(false);
        syncTransformToSession();
        needsRedraw = true;
        needsOverlayRedraw = true;
        inputRouter.onViewportTransformChanged();
    }

    public void fitToViewport() {
        double vw = getWidth();
        double vh = getHeight();
        if (vw <= 0 || vh <= 0) {
            session.setFitRequested(true);
            return;
        }
        Document doc = session.document();
        viewTransform.fitToViewport(
                doc.width(),
                doc.height(),
                vw,
                vh,
                DocumentSession.MIN_ZOOM,
                DocumentSession.MAX_ZOOM);
        session.setFitRequested(false);
        syncTransformToSession();
        needsRedraw = true;
        needsOverlayRedraw = true;
        inputRouter.onViewportTransformChanged();
    }

    public void zoomActualSize() {
        Document doc = session.document();
        viewTransform.actualSize(doc.width(), doc.height(), getWidth(), getHeight());
        session.setFitRequested(false);
        syncTransformToSession();
        needsRedraw = true;
        needsOverlayRedraw = true;
        inputRouter.onViewportTransformChanged();
    }

    /** Renders any pending composite or viewport changes immediately. */
    public void renderNow() {
        renderFrameIfNeeded(System.nanoTime());
    }

    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        renderTimer.stop();
        onOverlayUpdated = null;
        cachedSelection = null;
        cachedSelectionOutline = List.of();
        inputRouter.dispose();
        session.document().removeListener(docListener);
        session.zoomProperty().removeListener(zoomListener);
        session.panXProperty().removeListener(panXListener);
        session.panYProperty().removeListener(panYListener);
        session.fitRequestedProperty().removeListener(fitListener);
        session.showRulersProperty().removeListener(overlayToggleListener);
        session.showGridProperty().removeListener(overlayToggleListener);
        session.showGuidesProperty().removeListener(overlayToggleListener);
        session.gridSpacingProperty().removeListener(gridSpacingListener);
        context.darkThemeProperty().removeListener(darkThemeListener);
        focusedProperty().removeListener(focusListener);
    }

    @Override
    protected void layoutChildren() {
        double w = Math.max(0.0, getWidth());
        double h = Math.max(0.0, getHeight());
        if (imageCanvas.getWidth() != w || imageCanvas.getHeight() != h) {
            imageCanvas.setWidth(w);
            imageCanvas.setHeight(h);
            overlayCanvas.setWidth(w);
            overlayCanvas.setHeight(h);
            needsRedraw = true;
            needsOverlayRedraw = true;
        }
        imageCanvas.resizeRelocate(0, 0, w, h);
        overlayCanvas.resizeRelocate(0, 0, w, h);
        if (session.isFitRequested() && w > 0 && h > 0) {
            fitToViewport();
        }
    }

    private void rebuildBackingBuffers(Document doc) {
        int docW = doc.width();
        int docH = doc.height();
        this.straightComposite = new PixelImage(docW, docH);
        this.displayArgbPre = new int[docW * docH];
        this.pixelBuffer = new PixelBuffer<>(
                docW, docH, IntBuffer.wrap(displayArgbPre), PixelFormat.getIntArgbPreInstance());
        this.displayImage = new WritableImage(pixelBuffer);
    }

    private void syncSelectionOutline(Document doc) {
        Selection current = doc.selection();
        if (current != cachedSelection) {
            cachedSelection = current;
            cachedSelectionOutline = current == null ? List.of() : OutlineTracer.trace(current);
            if (cachedSelectionOutline.isEmpty()) {
                lastAntsNanos = 0L;
                marchingAntsPhase = 0.0;
            }
        }
    }

    private void notifyOverlayUpdated() {
        if (onOverlayUpdated != null && !disposed) {
            onOverlayUpdated.run();
        }
    }

    private void onDocumentChanged(Rect dirty, Document.ChangeKind kind) {
        if (disposed) {
            return;
        }
        Document doc = session.document();
        if (kind == Document.ChangeKind.SELECTION) {
            syncSelectionOutline(doc);
            needsOverlayRedraw = true;
            notifyOverlayUpdated();
            return;
        }
        if (kind == Document.ChangeKind.STRUCTURE) {
            syncSelectionOutline(doc);
            needsComposite = true;
            needsRedraw = true;
            needsOverlayRedraw = true;
            notifyOverlayUpdated();
        } else if (kind == Document.ChangeKind.PROPERTIES) {
            needsOverlayRedraw = true;
            notifyOverlayUpdated();
        } else if (kind == Document.ChangeKind.PIXELS) {
            notifyOverlayUpdated();
        }
        if (dirty != null && !dirty.isEmpty()) {
            pendingDirty = pendingDirty == null ? dirty : pendingDirty.union(dirty);
            needsComposite = true;
            needsRedraw = true;
        }
    }

    private void onSessionZoomChanged(double newZoom) {
        if (updatingSession || disposed) {
            return;
        }
        if (Math.abs(newZoom - viewTransform.zoom()) > 1e-9) {
            viewTransform.zoomToAt(
                    getWidth() * 0.5,
                    getHeight() * 0.5,
                    newZoom,
                    DocumentSession.MIN_ZOOM,
                    DocumentSession.MAX_ZOOM);
            updatingSession = true;
            try {
                session.setPanX(viewTransform.panX());
                session.setPanY(viewTransform.panY());
            } finally {
                updatingSession = false;
            }
            needsRedraw = true;
            needsOverlayRedraw = true;
            inputRouter.onViewportTransformChanged();
        }
    }

    private void onSessionPanChanged() {
        if (updatingSession || disposed) {
            return;
        }
        viewTransform.setPan(session.panX(), session.panY());
        needsRedraw = true;
        needsOverlayRedraw = true;
        inputRouter.onViewportTransformChanged();
    }

    private void syncTransformToSession() {
        updatingSession = true;
        try {
            session.setZoom(viewTransform.zoom());
            session.setPanX(viewTransform.panX());
            session.setPanY(viewTransform.panY());
        } finally {
            updatingSession = false;
        }
    }

    private void zoomByFactorAtCenter(double factor) {
        viewTransform.zoomAt(
                getWidth() * 0.5,
                getHeight() * 0.5,
                factor,
                DocumentSession.MIN_ZOOM,
                DocumentSession.MAX_ZOOM);
        session.setFitRequested(false);
        syncTransformToSession();
        needsRedraw = true;
        needsOverlayRedraw = true;
        inputRouter.onViewportTransformChanged();
    }

    private void renderFrameIfNeeded(long now) {
        if (disposed) {
            return;
        }
        Document doc = session.document();
        syncSelectionOutline(doc);
        if (straightComposite.width() != doc.width() || straightComposite.height() != doc.height()) {
            needsComposite = true;
        }
        if (needsComposite) {
            if (straightComposite.width() != doc.width() || straightComposite.height() != doc.height()) {
                rebuildBackingBuffers(doc);
                pendingDirty = doc.bounds();
            }
            Rect dirty = pendingDirty != null ? pendingDirty.intersect(doc.bounds()) : Rect.EMPTY;
            pendingDirty = null;
            needsComposite = false;
            if (!dirty.isEmpty()) {
                compositor.composite(doc, dirty, straightComposite);
                Premultiply.premultiplyRegion(straightComposite, dirty, displayArgbPre);
                pixelBuffer.updateBuffer(
                        pb -> new Rectangle2D(dirty.x(), dirty.y(), dirty.width(), dirty.height()));
                needsRedraw = true;
            }
        }
        if (session.isFitRequested() && getWidth() > 0 && getHeight() > 0) {
            fitToViewport();
        }
        if (needsRedraw) {
            needsRedraw = false;
            drawViewport();
        }
        stepMarchingAnts(now);
        if (needsOverlayRedraw) {
            needsOverlayRedraw = false;
            drawOverlay();
        }
    }

    private void stepMarchingAnts(long now) {
        if (cachedSelectionOutline.isEmpty()) {
            lastAntsNanos = 0L;
            marchingAntsPhase = 0.0;
            return;
        }
        if (lastAntsNanos > 0L && now > lastAntsNanos) {
            double dtSec = Math.min(0.1, (now - lastAntsNanos) / 1_000_000_000.0);
            double delta = dtSec * ANTS_SPEED_PX_PER_SEC;
            if (delta > 0.0) {
                marchingAntsPhase = (marchingAntsPhase + delta) % ANTS_CYCLE_PX;
                needsOverlayRedraw = true;
            }
        }
        lastAntsNanos = now;
    }

    private void drawOverlay() {
        double vw = overlayCanvas.getWidth();
        double vh = overlayCanvas.getHeight();
        if (vw <= 0 || vh <= 0) {
            return;
        }
        overlayRenderer.render(
                overlayCanvas.getGraphicsContext2D(),
                vw,
                vh,
                viewTransform,
                inputRouter.collectOverlayShapes(),
                cachedSelectionOutline,
                marchingAntsPhase,
                session.document(),
                session,
                inputRouter.previewGuide(),
                context.isDarkTheme());
    }

    private void drawViewport() {
        double vw = imageCanvas.getWidth();
        double vh = imageCanvas.getHeight();
        if (vw <= 0 || vh <= 0) {
            return;
        }
        GraphicsContext gc = imageCanvas.getGraphicsContext2D();
        gc.setFill(context.isDarkTheme() ? SURROUND_DARK : SURROUND_LIGHT);
        gc.fillRect(0, 0, vw, vh);

        Document doc = session.document();
        double dx = viewTransform.docToViewX(0);
        double dy = viewTransform.docToViewY(0);
        double dw = doc.width() * viewTransform.zoom();
        double dh = doc.height() * viewTransform.zoom();
        if (dw <= 0 || dh <= 0) {
            return;
        }

        double clipX0 = Math.max(0.0, dx);
        double clipY0 = Math.max(0.0, dy);
        double clipX1 = Math.min(vw, dx + dw);
        double clipY1 = Math.min(vh, dy + dh);
        if (clipX1 > clipX0 && clipY1 > clipY0) {
            gc.save();
            gc.beginPath();
            gc.rect(clipX0, clipY0, clipX1 - clipX0, clipY1 - clipY0);
            gc.clip();
            gc.setFill(getCheckerPattern());
            gc.fillRect(clipX0, clipY0, clipX1 - clipX0, clipY1 - clipY0);
            gc.restore();
        }

        gc.setImageSmoothing(viewTransform.zoom() < 2.0);
        gc.drawImage(displayImage, dx, dy, dw, dh);
        gc.setImageSmoothing(true);

        gc.setStroke(context.isDarkTheme() ? BORDER_DARK : BORDER_LIGHT);
        gc.setLineWidth(1.0);
        gc.strokeRect(Math.floor(dx) - 0.5, Math.floor(dy) - 0.5, Math.ceil(dw) + 1.0, Math.ceil(dh) + 1.0);
    }

    private static ImagePattern getCheckerPattern() {
        if (checkerPattern == null) {
            int size = CHECKER_TILE_SIZE * 2;
            WritableImage tile = new WritableImage(size, size);
            PixelWriter writer = tile.getPixelWriter();
            for (int y = 0; y < size; y++) {
                boolean yEven = y < CHECKER_TILE_SIZE;
                for (int x = 0; x < size; x++) {
                    boolean xEven = x < CHECKER_TILE_SIZE;
                    writer.setArgb(x, y, (xEven == yEven) ? CHECKER_LIGHT : CHECKER_DARK);
                }
            }
            checkerPattern = new ImagePattern(tile, 0, 0, size, size, false);
        }
        return checkerPattern;
    }
}
