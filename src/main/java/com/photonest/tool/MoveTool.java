package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.TextLayer;
import com.photonest.history.History;
import com.photonest.history.LayerPropertyEdit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Interactive layer move tool ({@code id = "move"}). Supports live mouse dragging (one undo step
 * per non-zero drag) and 1 px / 10 px arrow-key nudging of the active {@link RasterLayer}.
 */
public final class MoveTool implements Tool {

    public static final String ID = "move";

    private boolean dragging;
    private Document startedDoc;
    private Layer startedLayer;
    private UUID startedLayerId;
    private History startedHistory;
    private int startOffsetX;
    private int startOffsetY;
    private int currentOffsetX;
    private int currentOffsetY;
    private double dragStartX;
    private double dragStartY;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void onPress(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (e.button() != ToolEvent.Button.PRIMARY) {
            return;
        }
        if (dragging) {
            cancel(c);
        }
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }
        Layer layer = validateMovableLayer(c);
        if (layer == null) {
            return;
        }

        startedDoc = c.document();
        startedLayer = layer;
        startedLayerId = layer.id();
        startedHistory = c.history();
        startOffsetX = offsetX(layer);
        startOffsetY = offsetY(layer);
        currentOffsetX = startOffsetX;
        currentOffsetY = startOffsetY;
        dragStartX = e.x();
        dragStartY = e.y();
        dragging = true;
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (!dragging) {
            return;
        }
        if (!isGestureValid(c)) {
            cancel(c);
            return;
        }
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }
        applyDragPosition(e.x(), e.y());
    }

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (!dragging) {
            return;
        }
        if (e.button() != ToolEvent.Button.PRIMARY && e.button() != ToolEvent.Button.NONE) {
            return;
        }
        if (!isGestureValid(c)) {
            cancel(c);
            return;
        }
        if (Double.isFinite(e.x()) && Double.isFinite(e.y())) {
            applyDragPosition(e.x(), e.y());
        }

        int finalX = currentOffsetX;
        int finalY = currentOffsetY;
        if (finalX != startOffsetX || finalY != startOffsetY) {
            History history = c.history() != null ? c.history() : startedHistory;
            history.pushApplied(LayerPropertyEdit.offset(startedLayerId, startOffsetX, startOffsetY, finalX, finalY));
        }
        resetSession();
    }

    @Override
    public void onKey(ToolKey key, ToolContext c) {
        if (key == null || c == null) {
            return;
        }
        if (key.code() == ToolKey.Code.ESCAPE) {
            if (dragging) {
                cancel(c);
            }
            return;
        }
        int step = key.shift() ? 10 : 1;
        int dx = 0;
        int dy = 0;
        switch (key.code()) {
            case UP -> dy = -step;
            case DOWN -> dy = step;
            case LEFT -> dx = -step;
            case RIGHT -> dx = step;
            default -> {
                return;
            }
        }
        if (dragging) {
            return;
        }
        Layer layer = validateMovableLayer(c);
        if (layer == null) {
            return;
        }
        int oldX = offsetX(layer);
        int oldY = offsetY(layer);
        c.history().execute(LayerPropertyEdit.offset(layer.id(), oldX, oldY, oldX + dx, oldY + dy));
    }

    @Override
    public void cancel(ToolContext c) {
        if (!dragging) {
            return;
        }
        if (startedLayer != null
                && startedDoc != null
                && startedDoc.findLayer(startedLayerId).orElse(null) == startedLayer
                && (offsetX(startedLayer) != startOffsetX || offsetY(startedLayer) != startOffsetY)) {
            Rect prevBounds = boundsOf(startedLayer);
            setOffset(startedLayer, startOffsetX, startOffsetY);
            Rect restoredBounds = boundsOf(startedLayer);
            startedDoc.notifyChanged(
                    prevBounds.union(restoredBounds),
                    Document.ChangeKind.PROPERTIES);
        }
        resetSession();
    }

    @Override
    public List<OverlayShape> overlay(ToolContext c) {
        if (c == null || c.document() == null) {
            return List.of();
        }
        Layer active = c.document().activeLayer().orElse(null);
        if (!(active instanceof RasterLayer) && !(active instanceof TextLayer)) {
            return List.of();
        }
        Rect bounds = boundsOf(active);
        return List.of(new OverlayShape.Rectangle(
                bounds.x(),
                bounds.y(),
                bounds.width(),
                bounds.height(),
                OverlayShape.Style.GUIDE));
    }

    private void applyDragPosition(double x, double y) {
        int dx = (int) Math.round(x - dragStartX);
        int dy = (int) Math.round(y - dragStartY);
        int targetX = startOffsetX + dx;
        int targetY = startOffsetY + dy;
        if (targetX == currentOffsetX && targetY == currentOffsetY) {
            return;
        }
        Rect oldRect = boundsOf(startedLayer);
        setOffset(startedLayer, targetX, targetY);
        Rect newRect = boundsOf(startedLayer);
        currentOffsetX = targetX;
        currentOffsetY = targetY;
        startedDoc.notifyChanged(
                oldRect.union(newRect),
                Document.ChangeKind.PROPERTIES);
    }

    private boolean isGestureValid(ToolContext c) {
        return isMovableStillValid(c, startedDoc, startedLayerId, startedLayer);
    }

    private static boolean isMovableStillValid(
            ToolContext c, Document doc, UUID layerId, Layer expectedLayer) {
        if (c.document() != doc || doc == null) {
            return false;
        }
        if (!Objects.equals(doc.activeLayerId(), layerId)) {
            return false;
        }
        Layer active = doc.findLayer(layerId).orElse(null);
        return active == expectedLayer && expectedLayer.visible() && !expectedLayer.locked();
    }

    private static Layer validateMovableLayer(ToolContext c) {
        Document doc = c.document();
        if (doc == null) {
            c.reportStatus("No open document.");
            return null;
        }
        Layer active = doc.activeLayer().orElse(null);
        if (active == null) {
            c.reportStatus("No active layer selected.");
            return null;
        }
        if (!(active instanceof RasterLayer) && !(active instanceof TextLayer)) {
            c.reportStatus("Cannot move an adjustment or group layer directly.");
            return null;
        }
        if (!active.visible()) {
            c.reportStatus("Cannot move a hidden layer.");
            return null;
        }
        if (active.locked()) {
            c.reportStatus("Cannot move a locked layer.");
            return null;
        }
        return active;
    }

    private static int offsetX(Layer layer) {
        if (layer instanceof RasterLayer raster) {
            return raster.offsetX();
        }
        if (layer instanceof TextLayer text) {
            return text.offsetX();
        }
        throw new IllegalStateException("Unsupported movable layer: " + layer.getClass().getSimpleName());
    }

    private static int offsetY(Layer layer) {
        if (layer instanceof RasterLayer raster) {
            return raster.offsetY();
        }
        if (layer instanceof TextLayer text) {
            return text.offsetY();
        }
        throw new IllegalStateException("Unsupported movable layer: " + layer.getClass().getSimpleName());
    }

    private static void setOffset(Layer layer, int x, int y) {
        if (layer instanceof RasterLayer raster) {
            raster.setOffset(x, y);
        } else if (layer instanceof TextLayer text) {
            text.setOffset(x, y);
        }
    }

    private static Rect boundsOf(Layer layer) {
        if (layer instanceof RasterLayer raster) {
            return raster.bounds();
        }
        if (layer instanceof TextLayer text) {
            return text.bounds();
        }
        throw new IllegalStateException("Unsupported movable layer: " + layer.getClass().getSimpleName());
    }

    static boolean isTargetStillValid(
            ToolContext c, Document doc, UUID layerId, RasterLayer expectedLayer) {
        if (c.document() != doc || doc == null) {
            return false;
        }
        if (!Objects.equals(doc.activeLayerId(), layerId)) {
            return false;
        }
        Layer active = doc.findLayer(layerId).orElse(null);
        return active == expectedLayer && expectedLayer.visible() && !expectedLayer.locked();
    }

    static RasterLayer validateEditableLayer(ToolContext c, String verb) {
        Document doc = c.document();
        if (doc == null) {
            c.reportStatus("No open document.");
            return null;
        }
        Layer active = doc.activeLayer().orElse(null);
        if (active == null) {
            c.reportStatus("No active layer selected.");
            return null;
        }
        if (!(active instanceof RasterLayer raster)) {
            c.reportStatus("Cannot " + verb + " a non-raster layer.");
            return null;
        }
        if (!raster.visible()) {
            c.reportStatus("Cannot " + verb + " a hidden layer.");
            return null;
        }
        if (raster.locked()) {
            c.reportStatus("Cannot " + verb + " a locked layer.");
            return null;
        }
        return raster;
    }

    private void resetSession() {
        dragging = false;
        startedDoc = null;
        startedLayer = null;
        startedLayerId = null;
        startedHistory = null;
    }
}
