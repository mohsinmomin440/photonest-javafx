package com.photonest.tool;

import com.photonest.core.CancelToken;
import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.engine.AffineTransformer;
import com.photonest.engine.Resampler;
import com.photonest.history.History;
import com.photonest.history.LayerTransformEdit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Interactive Free Transform tool ({@code id = "free_transform"}). Maintains the original layer
 * snapshot while previewing scale, rotation, and translation via {@link AffineTransformer} with
 * bilinear filtering, and commits once from the original pixels via {@link LayerTransformEdit}.
 */
public final class FreeTransformTool implements Tool {

    public static final String ID = "free_transform";

    private enum DragMode {
        NONE,
        SCALE_HANDLE,
        ROTATING,
        MOVING
    }

    // Order: NW, N, NE, E, SE, S, SW, W
    private static final int[] HANDLE_SIGN_X = {-1, 0, 1, 1, 1, 0, -1, -1};
    private static final int[] HANDLE_SIGN_Y = {-1, -1, -1, 0, 1, 1, 1, 0};

    private static final double ROTATE_HANDLE_OFFSET = 24.0;
    private static final double HANDLE_HIT_RADIUS = 7.0;
    private static final double ROTATE_HIT_RADIUS = 8.0;
    private static final double HANDLE_DRAW_RADIUS = 4.5;
    private static final double ROTATE_DRAW_RADIUS = 5.0;
    private static final double SNAP_15_RAD = Math.toRadians(15.0);
    private static final double IDENTITY_EPS = 1e-6;

    private boolean editing;
    private Document startedDoc;
    private RasterLayer startedLayer;
    private UUID startedLayerId;
    private History startedHistory;
    private PixelImage origPixels;
    private int origOffsetX;
    private int origOffsetY;
    private int origWidth;
    private int origHeight;
    private double pivotDocX;
    private double pivotDocY;

    private double translateX;
    private double translateY;
    private double scaleX = 1.0;
    private double scaleY = 1.0;
    private double angleRadians;
    private boolean previewApplied;

    private DragMode dragMode = DragMode.NONE;
    private int activeHandleIndex = -1;
    private double dragStartX;
    private double dragStartY;
    private double startTranslateX;
    private double startTranslateY;
    private double startScaleX = 1.0;
    private double startScaleY = 1.0;
    private double anchorDocX;
    private double anchorDocY;
    private double lastPointerAngle;
    private double unwrappedAngleRadians;

    @Override
    public String id() {
        return ID;
    }

    public boolean isEditing() {
        return editing;
    }

    public double scaleX() {
        return scaleX;
    }

    public double scaleY() {
        return scaleY;
    }

    public double angleDegrees() {
        return Math.toDegrees(angleRadians);
    }

    public boolean begin(ToolContext c) {
        if (c == null) {
            return false;
        }
        RasterLayer layer = MoveTool.validateEditableLayer(c, "transform");
        if (layer == null) {
            return false;
        }
        if (editing) {
            if (c.document() == startedDoc
                    && Objects.equals(startedLayerId, layer.id())
                    && startedLayer == layer) {
                return true;
            }
            cancel(c);
        }

        startedDoc = c.document();
        startedLayer = layer;
        startedLayerId = layer.id();
        startedHistory = c.history();
        origPixels = layer.pixels().copy();
        origOffsetX = layer.offsetX();
        origOffsetY = layer.offsetY();
        origWidth = origPixels.width();
        origHeight = origPixels.height();
        pivotDocX = origOffsetX + origWidth / 2.0;
        pivotDocY = origOffsetY + origHeight / 2.0;

        translateX = 0.0;
        translateY = 0.0;
        scaleX = 1.0;
        scaleY = 1.0;
        angleRadians = 0.0;
        previewApplied = false;
        dragMode = DragMode.NONE;
        activeHandleIndex = -1;
        editing = true;
        return true;
    }

    public boolean commit(ToolContext c) {
        if (c == null || !editing) {
            return false;
        }
        if (!isGestureValid(c)) {
            cancel(c);
            return false;
        }

        if (isIdentityTransform()) {
            if (previewApplied) {
                restoreOriginalToLayer();
            }
            resetSession();
            return true;
        }

        Resampler.Method commitMethod = (Math.abs(scaleX) < 1.0 && Math.abs(scaleY) < 1.0)
                ? Resampler.Method.AREA_AVERAGE
                : Resampler.Method.BICUBIC;
        AffineTransformer.TransformResult res = applyLayerTransform(commitMethod);

        History history = c.history() != null ? c.history() : startedHistory;
        history.pushApplied(new LayerTransformEdit(
                "Free Transform",
                startedLayerId,
                origOffsetX,
                origOffsetY,
                origPixels,
                res.offsetX(),
                res.offsetY(),
                res.pixels()));

        resetSession();
        return true;
    }

    @Override
    public void onPress(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (e.button() != ToolEvent.Button.PRIMARY) {
            return;
        }
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }
        Document doc = c.document();
        Layer active = doc != null ? doc.activeLayer().orElse(null) : null;
        if (!editing
                || doc != startedDoc
                || !Objects.equals(doc.activeLayerId(), startedLayerId)
                || active != startedLayer) {
            if (!begin(c)) {
                return;
            }
        } else if (!isGestureValid(c)) {
            cancel(c);
            MoveTool.validateEditableLayer(c, "transform");
            return;
        }

        double zoom = zoomScale(c);
        OverlayShape.Point rotHandle = rotationHandlePoint(zoom);
        double rotHitR = ROTATE_HIT_RADIUS / zoom;
        if (distSq(e.x(), e.y(), rotHandle.x(), rotHandle.y()) <= rotHitR * rotHitR) {
            beginRotation(e.x(), e.y());
            return;
        }

        int handleIdx = hitTestScaleHandle(e.x(), e.y(), zoom);
        if (handleIdx >= 0) {
            dragMode = DragMode.SCALE_HANDLE;
            activeHandleIndex = handleIdx;
            startScaleX = scaleX;
            startScaleY = scaleY;
            startTranslateX = translateX;
            startTranslateY = translateY;
            int hx = HANDLE_SIGN_X[handleIdx];
            int hy = HANDLE_SIGN_Y[handleIdx];
            OverlayShape.Point anchor = transformLocalPoint(-hx * (origWidth * 0.5), -hy * (origHeight * 0.5));
            anchorDocX = anchor.x();
            anchorDocY = anchor.y();
            dragStartX = e.x();
            dragStartY = e.y();
            return;
        }

        if (isInsideTransformedQuad(e.x(), e.y())) {
            dragMode = DragMode.MOVING;
            dragStartX = e.x();
            dragStartY = e.y();
            startTranslateX = translateX;
            startTranslateY = translateY;
            return;
        }

        beginRotation(e.x(), e.y());
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (!editing || dragMode == DragMode.NONE) {
            return;
        }
        if (!isGestureValid(c)) {
            cancel(c);
            return;
        }
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }

        switch (dragMode) {
            case MOVING -> {
                translateX = startTranslateX + (e.x() - dragStartX);
                translateY = startTranslateY + (e.y() - dragStartY);
            }
            case ROTATING -> {
                double pivotDstX = pivotDocX + translateX;
                double pivotDstY = pivotDocY + translateY;
                double dx = e.x() - pivotDstX;
                double dy = e.y() - pivotDstY;
                if (dx * dx + dy * dy >= 1e-6) {
                    double curAngle = Math.atan2(dy, dx);
                    double step = Math.IEEEremainder(curAngle - lastPointerAngle, 2.0 * Math.PI);
                    unwrappedAngleRadians += step;
                    lastPointerAngle = curAngle;
                    angleRadians = e.shift()
                            ? Math.round(unwrappedAngleRadians / SNAP_15_RAD) * SNAP_15_RAD
                            : unwrappedAngleRadians;
                }
            }
            case SCALE_HANDLE -> {
                boolean lockAspect = e.shift()
                        || (c.options() != null && c.options().transformMaintainAspect());
                updateScaleFromHandle(e.x(), e.y(), lockAspect);
            }
            default -> {
                return;
            }
        }
        applyLayerTransform(Resampler.Method.BILINEAR);
        previewApplied = true;
    }

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (!editing) {
            return;
        }
        if (e.button() != ToolEvent.Button.PRIMARY && e.button() != ToolEvent.Button.NONE) {
            return;
        }
        if (!isGestureValid(c)) {
            cancel(c);
            return;
        }
        dragMode = DragMode.NONE;
        activeHandleIndex = -1;
    }

    @Override
    public void onKey(ToolKey key, ToolContext c) {
        if (key == null || c == null || !editing) {
            return;
        }
        switch (key.code()) {
            case ESCAPE -> cancel(c);
            case ENTER -> commit(c);
            default -> {}
        }
    }

    @Override
    public void cancel(ToolContext c) {
        if (!editing) {
            return;
        }
        if (startedLayer != null
                && startedDoc != null
                && startedDoc.findLayer(startedLayerId).orElse(null) == startedLayer
                && previewApplied) {
            restoreOriginalToLayer();
        }
        resetSession();
    }

    @Override
    public List<OverlayShape> overlay(ToolContext c) {
        if (!editing
                || c == null
                || c.document() != startedDoc
                || startedDoc == null
                || !Objects.equals(startedDoc.activeLayerId(), startedLayerId)) {
            return List.of();
        }

        double halfW = origWidth * 0.5;
        double halfH = origHeight * 0.5;
        OverlayShape.Point nw = transformLocalPoint(-halfW, -halfH);
        OverlayShape.Point n = transformLocalPoint(0.0, -halfH);
        OverlayShape.Point ne = transformLocalPoint(halfW, -halfH);
        OverlayShape.Point e = transformLocalPoint(halfW, 0.0);
        OverlayShape.Point se = transformLocalPoint(halfW, halfH);
        OverlayShape.Point s = transformLocalPoint(0.0, halfH);
        OverlayShape.Point sw = transformLocalPoint(-halfW, halfH);
        OverlayShape.Point w = transformLocalPoint(-halfW, 0.0);
        OverlayShape.Point rot = rotationHandlePoint(zoomScale(c));

        List<OverlayShape> shapes = new ArrayList<>(11);
        shapes.add(new OverlayShape.Polyline(List.of(nw, ne, se, sw), true, OverlayShape.Style.PRIMARY));
        shapes.add(new OverlayShape.Line(n.x(), n.y(), rot.x(), rot.y(), OverlayShape.Style.PRIMARY));
        OverlayShape.Point[] handles = {nw, n, ne, e, se, s, sw, w};
        for (OverlayShape.Point h : handles) {
            shapes.add(new OverlayShape.Handle(
                    h.x(), h.y(), HANDLE_DRAW_RADIUS, OverlayShape.Handle.Kind.SQUARE));
        }
        shapes.add(new OverlayShape.Handle(
                rot.x(), rot.y(), ROTATE_DRAW_RADIUS, OverlayShape.Handle.Kind.CIRCLE));
        return shapes;
    }

    private void beginRotation(double px, double py) {
        dragMode = DragMode.ROTATING;
        double pivotDstX = pivotDocX + translateX;
        double pivotDstY = pivotDocY + translateY;
        lastPointerAngle = Math.atan2(py - pivotDstY, px - pivotDstX);
        unwrappedAngleRadians = angleRadians;
    }

    private void updateScaleFromHandle(double px, double py, boolean lockAspect) {
        int hx = HANDLE_SIGN_X[activeHandleIndex];
        int hy = HANDLE_SIGN_Y[activeHandleIndex];
        double cos = Math.cos(angleRadians);
        double sin = Math.sin(angleRadians);
        double dx = px - anchorDocX;
        double dy = py - anchorDocY;
        double projX = dx * cos + dy * sin;
        double projY = -dx * sin + dy * cos;

        double minScaleX = Math.min(0.05, 1.0 / Math.max(1, origWidth));
        double minScaleY = Math.min(0.05, 1.0 / Math.max(1, origHeight));
        double rawSx = hx != 0 ? projX / (hx * (double) origWidth) : startScaleX;
        double rawSy = hy != 0 ? projY / (hy * (double) origHeight) : startScaleY;

        if (hx != 0 && hy != 0 && lockAspect) {
            double mag = Math.max(Math.abs(rawSx), Math.abs(rawSy));
            mag = Math.max(mag, Math.max(minScaleX, minScaleY));
            double signX = rawSx < 0.0 ? -1.0 : (rawSx > 0.0 ? 1.0 : (startScaleX < 0.0 ? -1.0 : 1.0));
            double signY = rawSy < 0.0 ? -1.0 : (rawSy > 0.0 ? 1.0 : (startScaleY < 0.0 ? -1.0 : 1.0));
            scaleX = signX * mag;
            scaleY = signY * mag;
        } else {
            scaleX = hx != 0 ? clampAbsMin(rawSx, minScaleX, startScaleX) : startScaleX;
            scaleY = hy != 0 ? clampAbsMin(rawSy, minScaleY, startScaleY) : startScaleY;
        }

        double ax = (-hx * (origWidth * 0.5)) * scaleX;
        double ay = (-hy * (origHeight * 0.5)) * scaleY;
        double rotAx = ax * cos - ay * sin;
        double rotAy = ax * sin + ay * cos;
        translateX = anchorDocX - pivotDocX - rotAx;
        translateY = anchorDocY - pivotDocY - rotAy;
    }

    private AffineTransformer.TransformResult applyLayerTransform(Resampler.Method method) {
        AffineTransformer.TransformResult res = AffineTransformer.transformLayer(
                origPixels,
                origOffsetX,
                origOffsetY,
                pivotDocX,
                pivotDocY,
                translateX,
                translateY,
                scaleX,
                scaleY,
                angleRadians,
                method,
                CancelToken.none());
        Rect prevBounds = startedLayer.bounds();
        startedLayer.setOffset(res.offsetX(), res.offsetY());
        startedLayer.setPixels(res.pixels());
        startedDoc.notifyChanged(
                prevBounds.union(startedLayer.bounds()),
                Document.ChangeKind.PIXELS);
        return res;
    }

    private void restoreOriginalToLayer() {
        Rect prevBounds = startedLayer.bounds();
        startedLayer.setOffset(origOffsetX, origOffsetY);
        startedLayer.setPixels(origPixels.copy());
        Rect restoredBounds = startedLayer.bounds();
        startedDoc.notifyChanged(
                prevBounds.union(restoredBounds),
                Document.ChangeKind.PIXELS);
    }

    private OverlayShape.Point transformLocalPoint(double lx, double ly) {
        double cos = Math.cos(angleRadians);
        double sin = Math.sin(angleRadians);
        double sx = lx * scaleX;
        double sy = ly * scaleY;
        double rx = sx * cos - sy * sin;
        double ry = sx * sin + sy * cos;
        return new OverlayShape.Point(pivotDocX + translateX + rx, pivotDocY + translateY + ry);
    }

    private OverlayShape.Point rotationHandlePoint(double zoom) {
        OverlayShape.Point topCenter = transformLocalPoint(0.0, -(origHeight * 0.5));
        double sign = scaleY < 0.0 ? -1.0 : 1.0;
        double upX = Math.sin(angleRadians) * sign;
        double upY = -Math.cos(angleRadians) * sign;
        double docOffset = ROTATE_HANDLE_OFFSET / zoom;
        return new OverlayShape.Point(
                topCenter.x() + upX * docOffset,
                topCenter.y() + upY * docOffset);
    }

    private int hitTestScaleHandle(double px, double py, double zoom) {
        double halfW = origWidth * 0.5;
        double halfH = origHeight * 0.5;
        double docHitRadius = HANDLE_HIT_RADIUS / zoom;
        double limit = isInsideTransformedQuad(px, py)
                ? Math.min(docHitRadius, Math.min(Math.abs(origWidth * scaleX), Math.abs(origHeight * scaleY)) * 0.35)
                : docHitRadius;
        double bestDistSq = limit * limit;
        int bestIdx = -1;
        for (int i = 0; i < 8; i++) {
            OverlayShape.Point hp = transformLocalPoint(HANDLE_SIGN_X[i] * halfW, HANDLE_SIGN_Y[i] * halfH);
            double dSq = distSq(px, py, hp.x(), hp.y());
            if (dSq <= bestDistSq) {
                bestDistSq = dSq;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private static double zoomScale(ToolContext c) {
        double z = c != null ? c.zoom() : 1.0;
        return Double.isFinite(z) && z > 0.0 ? Math.max(z, 1e-3) : 1.0;
    }

    private boolean isInsideTransformedQuad(double px, double py) {
        double dx = px - (pivotDocX + translateX);
        double dy = py - (pivotDocY + translateY);
        double cos = Math.cos(angleRadians);
        double sin = Math.sin(angleRadians);
        double ux = dx * cos + dy * sin;
        double uy = -dx * sin + dy * cos;
        double halfScaledW = Math.abs(origWidth * scaleX) * 0.5;
        double halfScaledH = Math.abs(origHeight * scaleY) * 0.5;
        return Math.abs(ux) <= halfScaledW && Math.abs(uy) <= halfScaledH;
    }

    private boolean isIdentityTransform() {
        double wrappedAngle = Math.IEEEremainder(angleRadians, 2.0 * Math.PI);
        return Math.abs(translateX) < IDENTITY_EPS
                && Math.abs(translateY) < IDENTITY_EPS
                && Math.abs(scaleX - 1.0) < IDENTITY_EPS
                && Math.abs(scaleY - 1.0) < IDENTITY_EPS
                && Math.abs(wrappedAngle) < IDENTITY_EPS;
    }

    private boolean isGestureValid(ToolContext c) {
        return MoveTool.isTargetStillValid(c, startedDoc, startedLayerId, startedLayer);
    }

    private void resetSession() {
        editing = false;
        startedDoc = null;
        startedLayer = null;
        startedLayerId = null;
        startedHistory = null;
        origPixels = null;
        translateX = 0.0;
        translateY = 0.0;
        scaleX = 1.0;
        scaleY = 1.0;
        angleRadians = 0.0;
        previewApplied = false;
        dragMode = DragMode.NONE;
        activeHandleIndex = -1;
    }

    private static double clampAbsMin(double value, double minAbs, double fallbackSign) {
        if (Math.abs(value) >= minAbs) {
            return value;
        }
        double sign = value < 0.0 ? -1.0 : (value > 0.0 ? 1.0 : (fallbackSign < 0.0 ? -1.0 : 1.0));
        return sign * minAbs;
    }

    private static double distSq(double x1, double y1, double x2, double y2) {
        double dx = x1 - x2;
        double dy = y1 - y2;
        return dx * dx + dy * dy;
    }
}
