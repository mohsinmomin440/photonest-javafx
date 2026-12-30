package com.photonest.tool;

import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.Blend;
import com.photonest.history.Edit;
import com.photonest.history.History;
import com.photonest.history.MaskEdit;
import com.photonest.history.PixelPatchEdit;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Tile-backed stroke accumulation engine implementing Algorithm 3 for {@link Mode#BRUSH} and
 * {@link Mode#ERASER}. Stores 64x64 tiles of per-pixel stroke coverage and lazy pre-stroke
 * straight-ARGB snapshots in document coordinates so one stroke never exceeds its chosen opacity
 * and large images do not allocate full-document float buffers.
 */
public final class StrokeEngine {

    public enum Mode {
        BRUSH,
        ERASER
    }

    private static final int TILE_SIZE = 64;
    private static final int TILE_SHIFT = 6;
    private static final int TILE_MASK = TILE_SIZE - 1;
    private static final int TILE_PIXELS = TILE_SIZE * TILE_SIZE;
    private static final double HARD_EDGE_EPSILON = 1e-6;

    private static final class Tile {
        final int tileX;
        final int tileY;
        final float[] coverage = new float[TILE_PIXELS];
        final int[] origPixels;
        final byte[] origMask;

        Tile(int tileX, int tileY, boolean maskMode) {
            this.tileX = tileX;
            this.tileY = tileY;
            this.origPixels = maskMode ? null : new int[TILE_PIXELS];
            this.origMask = maskMode ? new byte[TILE_PIXELS] : null;
        }
    }

    private final Map<Long, Tile> tiles = new HashMap<>();

    private boolean active;
    private boolean maskMode;
    private Document doc;
    private RasterLayer layer;
    private Layer targetLayer;
    private Mask targetMask;
    private Mode mode;
    private int brushArgb;
    private int targetLum;
    private double radius;
    private double spacing;
    private double hardness;
    private double opacity;
    private double flow;
    private Selection selection;

    private double lastX;
    private double lastY;
    private double carryDistance;

    private boolean enlarged;
    private int oldOffsetX;
    private int oldOffsetY;
    private PixelImage oldFullPixels;
    private Rect overallDirtyRect = Rect.EMPTY;

    public boolean isActive() {
        return active;
    }

    /**
     * Begins a live stroke on {@code layer} inside {@code doc}, stamping the initial dab at
     * {@code (startX, startY)} and notifying document pixel listeners if anything changed.
     */
    public void begin(
            Document doc,
            RasterLayer layer,
            Mode mode,
            int brushArgb,
            double diameter,
            double hardness,
            double opacity,
            double flow,
            double startX,
            double startY) {
        Objects.requireNonNull(layer, "layer");
        initStroke(doc, mode, brushArgb, diameter, hardness, opacity, flow, startX, startY);
        this.maskMode = false;
        this.layer = layer;
        this.targetLayer = layer;
        this.targetMask = null;
        this.targetLum = 0;
        stampInitialDab(startX, startY);
    }

    /**
     * Begins a live mask stroke on {@code layer.mask()} inside {@code doc}, stamping the initial dab
     * at {@code (startX, startY)} and notifying document pixel listeners if anything changed.
     */
    public void beginMask(
            Document doc,
            Layer layer,
            Mode mode,
            int brushArgb,
            double diameter,
            double hardness,
            double opacity,
            double flow,
            double startX,
            double startY) {
        Objects.requireNonNull(layer, "layer");
        Mask mask = Objects.requireNonNull(layer.mask(), "layer.mask()");
        initStroke(doc, mode, brushArgb, diameter, hardness, opacity, flow, startX, startY);
        this.maskMode = true;
        this.layer = null;
        this.targetLayer = layer;
        this.targetMask = mask;
        this.targetLum = mode == Mode.BRUSH ? luminanceRec709(brushArgb) : 0;
        stampInitialDab(startX, startY);
    }

    private void initStroke(
            Document doc,
            Mode mode,
            int brushArgb,
            double diameter,
            double hardness,
            double opacity,
            double flow,
            double startX,
            double startY) {
        if (active) {
            throw new IllegalStateException("Stroke already active; call finish() or cancel() first.");
        }
        Objects.requireNonNull(doc, "doc");
        Objects.requireNonNull(mode, "mode");
        validateFinite(diameter, "diameter");
        validateFinite(hardness, "hardness");
        validateFinite(opacity, "opacity");
        validateFinite(flow, "flow");
        validateFinite(startX, "startX");
        validateFinite(startY, "startY");

        this.tiles.clear();
        this.doc = doc;
        this.mode = mode;
        this.brushArgb = brushArgb;
        this.radius = Math.max(0.5, diameter / 2.0);
        this.spacing = Math.max(1.0, 0.15 * diameter);
        this.hardness = Math.clamp(hardness, 0.0, 1.0);
        this.opacity = Math.clamp(opacity, 0.0, 1.0);
        this.flow = Math.clamp(flow, 0.0, 1.0);
        this.selection = doc.selection();
        this.lastX = startX;
        this.lastY = startY;
        this.carryDistance = 0.0;
        this.enlarged = false;
        this.oldOffsetX = 0;
        this.oldOffsetY = 0;
        this.oldFullPixels = null;
        this.overallDirtyRect = Rect.EMPTY;
        this.active = true;
    }

    private void stampInitialDab(double startX, double startY) {
        Rect dirty = stampDab(startX, startY);
        if (!dirty.isEmpty()) {
            overallDirtyRect = overallDirtyRect.union(dirty);
            doc.notifyChanged(dirty, Document.ChangeKind.PIXELS);
        }
    }

    /**
     * Continues the active stroke to {@code (x, y)}, carrying remaining dab spacing distance across
     * segments so fast strokes have no gaps and dense vs sparse paths stay consistent.
     */
    public void strokeTo(double x, double y) {
        if (!active) {
            throw new IllegalStateException("No active stroke.");
        }
        if (!Double.isFinite(x) || !Double.isFinite(y)) {
            return;
        }
        double dx = x - lastX;
        double dy = y - lastY;
        double segLen = Math.hypot(dx, dy);
        if (segLen == 0.0) {
            return;
        }

        Rect segmentDirty = Rect.EMPTY;
        double traveled = 0.0;
        double step = Math.max(0.0, spacing - carryDistance);
        boolean stamped = false;
        while (traveled + step <= segLen) {
            traveled += step;
            double t = traveled / segLen;
            Rect dabDirty = stampDab(lastX + dx * t, lastY + dy * t);
            if (!dabDirty.isEmpty()) {
                segmentDirty = segmentDirty.union(dabDirty);
            }
            stamped = true;
            step = spacing;
        }
        carryDistance = stamped ? (segLen - traveled) : (carryDistance + segLen);
        carryDistance = Math.clamp(carryDistance, 0.0, spacing);
        lastX = x;
        lastY = y;

        if (!segmentDirty.isEmpty()) {
            overallDirtyRect = overallDirtyRect.union(segmentDirty);
            doc.notifyChanged(segmentDirty, Document.ChangeKind.PIXELS);
        }
    }

    /**
     * Finalizes the active stroke, pushing a single {@link PixelPatchEdit} or {@link MaskEdit} via
     * {@link History#pushApplied} if any pixel changed, or discarding/reverting if nothing changed.
     */
    public Optional<Edit> finish(History history, String label) {
        if (!active) {
            throw new IllegalStateException("No active stroke.");
        }
        Objects.requireNonNull(label, "label");
        try {
            if (maskMode) {
                Rect changedDocRect = computeChangedMaskBounds();
                if (changedDocRect.isEmpty()) {
                    return Optional.empty();
                }
                MaskEdit edit = buildMaskPatchEdit(label, changedDocRect);
                if (history != null) {
                    history.pushApplied(edit);
                }
                return Optional.of(edit);
            }

            Rect changedDocRect = computeChangedDocBounds();
            if (changedDocRect.isEmpty()) {
                if (enlarged) {
                    layer.setOffset(oldOffsetX, oldOffsetY);
                    layer.setPixels(oldFullPixels);
                }
                return Optional.empty();
            }

            PixelPatchEdit edit = buildPatchEdit(label, changedDocRect);
            if (history != null) {
                history.pushApplied(edit);
            }
            return Optional.of(edit);
        } finally {
            resetState();
        }
    }

    /**
     * Cancels the active stroke and restores the exact pre-stroke layer pixels, bounds, offset,
     * or mask bytes without pushing anything to {@link History}.
     */
    public void cancel() {
        if (!active) {
            return;
        }
        try {
            if (maskMode) {
                if (!overallDirtyRect.isEmpty()) {
                    restoreMaskTiles();
                    doc.notifyChanged(overallDirtyRect, Document.ChangeKind.PIXELS);
                }
            } else if (enlarged) {
                Rect oldBounds = new Rect(oldOffsetX, oldOffsetY, oldFullPixels.width(), oldFullPixels.height());
                Rect dirty = oldBounds.union(layer.bounds());
                layer.setOffset(oldOffsetX, oldOffsetY);
                layer.setPixels(oldFullPixels);
                doc.notifyChanged(dirty, Document.ChangeKind.PIXELS);
            } else if (!overallDirtyRect.isEmpty()) {
                restoreTilesToLayer();
                doc.notifyChanged(overallDirtyRect, Document.ChangeKind.PIXELS);
            }
        } finally {
            resetState();
        }
    }

    static RasterLayer validatePaintTarget(
            ToolContext c, String nonRasterMessage, String hiddenMessage, String lockedMessage) {
        Objects.requireNonNull(c, "context");
        Document doc = c.document();
        if (doc == null) {
            c.reportStatus("No open document.");
            return null;
        }
        Layer activeLayer = doc.activeLayer().orElse(null);
        if (activeLayer == null) {
            c.reportStatus("No active layer selected.");
            return null;
        }
        if (!(activeLayer instanceof RasterLayer raster)) {
            c.reportStatus(nonRasterMessage);
            return null;
        }
        if (!raster.visible()) {
            c.reportStatus(hiddenMessage);
            return null;
        }
        if (raster.locked()) {
            c.reportStatus(lockedMessage);
            return null;
        }
        Selection selection = doc.selection();
        if (selection != null && selection.isEmpty()) {
            c.reportStatus("Selection is empty.");
            return null;
        }
        return raster;
    }

    static Layer validateMaskTarget(ToolContext c) {
        Objects.requireNonNull(c, "context");
        Document doc = c.document();
        if (doc == null) {
            c.reportStatus("No open document.");
            return null;
        }
        Layer activeLayer = doc.activeLayer().orElse(null);
        if (activeLayer == null) {
            c.reportStatus("Select a layer first.");
            return null;
        }
        if (activeLayer.mask() == null) {
            c.reportStatus("Active layer has no mask.");
            return null;
        }
        if (!activeLayer.visible()) {
            c.reportStatus("Cannot paint a hidden layer.");
            return null;
        }
        if (activeLayer.locked()) {
            c.reportStatus("Cannot paint a locked layer.");
            return null;
        }
        Selection selection = doc.selection();
        if (selection != null && selection.isEmpty()) {
            c.reportStatus("Selection is empty.");
            return null;
        }
        return activeLayer;
    }

    static int luminanceRec709(int argb) {
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        return Math.clamp(Math.round(0.2126 * r + 0.7152 * g + 0.0722 * b), 0, 255);
    }

    private Rect stampDab(double cx, double cy) {
        if (opacity <= 0.0 || flow <= 0.0) {
            return Rect.EMPTY;
        }
        if (!maskMode && mode == Mode.BRUSH && ((brushArgb >>> 24) & 0xFF) == 0) {
            return Rect.EMPTY;
        }

        Rect clip = maskMode ? doc.bounds().intersect(targetMask.bounds()) : doc.bounds();
        if (selection != null) {
            clip = clip.intersect(selection.bounds());
        }
        if (clip.isEmpty()) {
            return Rect.EMPTY;
        }

        boolean hardEdge = hardness >= 1.0 - HARD_EDGE_EPSILON;
        double outerRadius = hardEdge ? radius + 0.5 : radius;
        double outerRadiusSq = outerRadius * outerRadius;
        int dabMinX = Math.max(clip.x(), (int) Math.floor(cx - outerRadius - 0.5));
        int dabMinY = Math.max(clip.y(), (int) Math.floor(cy - outerRadius - 0.5));
        int dabMaxX = Math.min(clip.right(), (int) Math.ceil(cx + outerRadius - 0.5));
        int dabMaxY = Math.min(clip.bottom(), (int) Math.ceil(cy + outerRadius - 0.5));
        if (dabMinX >= dabMaxX || dabMinY >= dabMaxY) {
            return Rect.EMPTY;
        }

        int minTileX = Math.floorDiv(dabMinX, TILE_SIZE);
        int maxTileX = Math.floorDiv(dabMaxX - 1, TILE_SIZE);
        int minTileY = Math.floorDiv(dabMinY, TILE_SIZE);
        int maxTileY = Math.floorDiv(dabMaxY - 1, TILE_SIZE);

        int dirtyMinX = Integer.MAX_VALUE;
        int dirtyMinY = Integer.MAX_VALUE;
        int dirtyMaxX = Integer.MIN_VALUE;
        int dirtyMaxY = Integer.MIN_VALUE;

        Rect layerBounds = maskMode ? Rect.EMPTY : layer.bounds();
        int[] layerData = maskMode ? null : layer.pixels().data();
        int layerWidth = maskMode ? 0 : layer.pixels().width();
        int layerOffsetX = maskMode ? 0 : layer.offsetX();
        int layerOffsetY = maskMode ? 0 : layer.offsetY();
        byte[] maskData = maskMode ? targetMask.data() : null;
        int maskWidth = maskMode ? targetMask.width() : 0;
        double invSoftRange = hardEdge ? 0.0 : 1.0 / (1.0 - hardness);

        for (int ty = minTileY; ty <= maxTileY; ty++) {
            int tileDocY = ty << TILE_SHIFT;
            int y0 = Math.max(dabMinY, tileDocY);
            int y1 = Math.min(dabMaxY, tileDocY + TILE_SIZE);
            for (int tx = minTileX; tx <= maxTileX; tx++) {
                int tileDocX = tx << TILE_SHIFT;
                int x0 = Math.max(dabMinX, tileDocX);
                int x1 = Math.min(dabMaxX, tileDocX + TILE_SIZE);
                if (x0 >= x1 || y0 >= y1) {
                    continue;
                }

                Tile tile = getOrCreateTile(tx, ty);
                float[] covArr = tile.coverage;
                int[] origArr = tile.origPixels;
                byte[] origMaskArr = tile.origMask;

                for (int py = y0; py < y1; py++) {
                    double dy = (py + 0.5) - cy;
                    double dySq = dy * dy;
                    if (dySq >= outerRadiusSq) {
                        continue;
                    }
                    double maxDx = Math.sqrt(outerRadiusSq - dySq);
                    int rowX0 = Math.max(x0, (int) Math.floor(cx - maxDx - 0.5));
                    int rowX1 = Math.min(x1, (int) Math.ceil(cx + maxDx - 0.5));
                    int tileRowBase = (py & TILE_MASK) << TILE_SHIFT;

                    for (int px = rowX0; px < rowX1; px++) {
                        double dx = (px + 0.5) - cx;
                        double distance = Math.sqrt(dx * dx + dySq);
                        double a = computeDabAlpha(distance, hardEdge, invSoftRange);
                        if (a <= 0.0) {
                            continue;
                        }

                        int selByte = selection == null ? 255 : selection.coverage(px, py);
                        if (selByte == 0) {
                            continue;
                        }

                        int tileIdx = tileRowBase + (px & TILE_MASK);
                        float oldCov = covArr[tileIdx];
                        if (oldCov >= 1.0f) {
                            continue;
                        }
                        float newCov = oldCov + (1.0f - oldCov) * (float) a * (float) flow;
                        if (newCov > 1.0f) {
                            newCov = 1.0f;
                        }
                        if (newCov == oldCov) {
                            continue;
                        }
                        covArr[tileIdx] = newCov;

                        double sel = selByte == 255 ? 1.0 : (selByte / 255.0);
                        double strength = Math.clamp(newCov * opacity * sel, 0.0, 1.0);

                        if (maskMode) {
                            int origByte = origMaskArr[tileIdx] & 0xFF;
                            int newByte = Math.clamp(
                                    Math.round(origByte * (1.0 - strength) + targetLum * strength), 0, 255);
                            int maskIdx = py * maskWidth + px;
                            if (newByte == (maskData[maskIdx] & 0xFF)) {
                                continue;
                            }
                            maskData[maskIdx] = (byte) newByte;
                        } else {
                            int origArgb = origArr[tileIdx];
                            int newArgb = computeResultPixel(origArgb, strength);

                            boolean insideLayer = enlarged || layerBounds.contains(px, py);
                            int prevArgb = insideLayer
                                    ? layerData[(py - layerOffsetY) * layerWidth + (px - layerOffsetX)]
                                    : 0;
                            if (newArgb == prevArgb) {
                                continue;
                            }

                            if (!insideLayer) {
                                enlargeLayerToDocUnion();
                                layerBounds = layer.bounds();
                                layerData = layer.pixels().data();
                                layerWidth = layer.pixels().width();
                                layerOffsetX = layer.offsetX();
                                layerOffsetY = layer.offsetY();
                            }

                            layerData[(py - layerOffsetY) * layerWidth + (px - layerOffsetX)] = newArgb;
                        }

                        if (px < dirtyMinX) {
                            dirtyMinX = px;
                        }
                        if (px > dirtyMaxX) {
                            dirtyMaxX = px;
                        }
                        if (py < dirtyMinY) {
                            dirtyMinY = py;
                        }
                        if (py > dirtyMaxY) {
                            dirtyMaxY = py;
                        }
                    }
                }
            }
        }

        if (dirtyMaxX < dirtyMinX) {
            return Rect.EMPTY;
        }
        return new Rect(dirtyMinX, dirtyMinY, dirtyMaxX - dirtyMinX + 1, dirtyMaxY - dirtyMinY + 1);
    }

    private double computeDabAlpha(double distance, boolean hardEdge, double invSoftRange) {
        if (hardEdge) {
            return Math.clamp(radius - distance + 0.5, 0.0, 1.0);
        }
        double d = distance / radius;
        if (d <= hardness) {
            return 1.0;
        }
        if (d >= 1.0) {
            return 0.0;
        }
        double t = (1.0 - d) * invSoftRange;
        return t * t * (3.0 - 2.0 * t);
    }

    private int computeResultPixel(int origArgb, double strength) {
        if (mode == Mode.BRUSH) {
            return Blend.blendOver(origArgb, brushArgb, BlendMode.NORMAL, strength);
        }
        int origA = (origArgb >>> 24) & 0xFF;
        if (origA == 0 || strength <= 0.0) {
            return origArgb;
        }
        int newA = Math.clamp(Math.round(origA * (1.0 - strength)), 0, 255);
        return newA == 0 ? 0 : (newA << 24) | (origArgb & 0x00FFFFFF);
    }

    private Tile getOrCreateTile(int tileX, int tileY) {
        long key = tileKey(tileX, tileY);
        Tile tile = tiles.get(key);
        if (tile != null) {
            return tile;
        }
        tile = new Tile(tileX, tileY, maskMode);
        int tileDocX = tileX << TILE_SHIFT;
        int tileDocY = tileY << TILE_SHIFT;
        if (maskMode) {
            Rect overlap = new Rect(tileDocX, tileDocY, TILE_SIZE, TILE_SIZE).intersect(targetMask.bounds());
            if (!overlap.isEmpty()) {
                byte[] srcData = targetMask.data();
                int srcW = targetMask.width();
                int copyW = overlap.width();
                int localStartX = overlap.x() - tileDocX;
                int srcStartX = overlap.x();
                for (int docY = overlap.y(); docY < overlap.bottom(); docY++) {
                    int srcRow = docY * srcW + srcStartX;
                    int dstRow = ((docY - tileDocY) << TILE_SHIFT) + localStartX;
                    System.arraycopy(srcData, srcRow, tile.origMask, dstRow, copyW);
                }
            }
        } else {
            Rect overlap = new Rect(tileDocX, tileDocY, TILE_SIZE, TILE_SIZE).intersect(layer.bounds());
            if (!overlap.isEmpty()) {
                int[] srcData = layer.pixels().data();
                int srcW = layer.pixels().width();
                int offX = layer.offsetX();
                int offY = layer.offsetY();
                int copyW = overlap.width();
                int localStartX = overlap.x() - tileDocX;
                int srcStartX = overlap.x() - offX;
                for (int docY = overlap.y(); docY < overlap.bottom(); docY++) {
                    int srcRow = (docY - offY) * srcW + srcStartX;
                    int dstRow = ((docY - tileDocY) << TILE_SHIFT) + localStartX;
                    System.arraycopy(srcData, srcRow, tile.origPixels, dstRow, copyW);
                }
            }
        }
        tiles.put(key, tile);
        return tile;
    }

    private void enlargeLayerToDocUnion() {
        if (enlarged) {
            return;
        }
        Rect oldBounds = layer.bounds();
        Rect newBounds = doc.bounds().union(oldBounds);
        oldOffsetX = layer.offsetX();
        oldOffsetY = layer.offsetY();

        PixelImage currentPixels = layer.pixels();
        oldFullPixels = currentPixels.copy();
        copyTilesOriginToBuffer(oldBounds, oldFullPixels.data(), oldFullPixels.width(), oldOffsetX, oldOffsetY);

        PixelImage enlargedPixels = new PixelImage(newBounds.width(), newBounds.height());
        enlargedPixels.writeRegion(
                currentPixels,
                Math.subtractExact(oldOffsetX, newBounds.x()),
                Math.subtractExact(oldOffsetY, newBounds.y()));
        layer.setOffset(newBounds.x(), newBounds.y());
        layer.setPixels(enlargedPixels);
        enlarged = true;
    }

    private Rect computeChangedDocBounds() {
        if (tiles.isEmpty()) {
            return Rect.EMPTY;
        }
        Rect validBounds = doc.bounds().intersect(layer.bounds());
        if (validBounds.isEmpty()) {
            return Rect.EMPTY;
        }
        int[] layerData = layer.pixels().data();
        int layerW = layer.pixels().width();
        int offX = layer.offsetX();
        int offY = layer.offsetY();

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;

        for (Tile tile : tiles.values()) {
            int tileDocX = tile.tileX << TILE_SHIFT;
            int tileDocY = tile.tileY << TILE_SHIFT;
            Rect overlap = new Rect(tileDocX, tileDocY, TILE_SIZE, TILE_SIZE).intersect(validBounds);
            if (overlap.isEmpty()) {
                continue;
            }
            int[] origArr = tile.origPixels;
            for (int docY = overlap.y(); docY < overlap.bottom(); docY++) {
                int layerRow = (docY - offY) * layerW;
                int tileRow = (docY - tileDocY) << TILE_SHIFT;
                for (int docX = overlap.x(); docX < overlap.right(); docX++) {
                    int layerIdx = layerRow + (docX - offX);
                    int tileIdx = tileRow + (docX - tileDocX);
                    if (layerData[layerIdx] != origArr[tileIdx]) {
                        if (docX < minX) {
                            minX = docX;
                        }
                        if (docX > maxX) {
                            maxX = docX;
                        }
                        if (docY < minY) {
                            minY = docY;
                        }
                        if (docY > maxY) {
                            maxY = docY;
                        }
                    }
                }
            }
        }

        if (maxX < minX) {
            return Rect.EMPTY;
        }
        return new Rect(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    private PixelPatchEdit buildPatchEdit(String label, Rect changedDocRect) {
        int offX = layer.offsetX();
        int offY = layer.offsetY();
        Rect layerRegion = changedDocRect.translate(-offX, -offY);
        PixelImage afterPatch = layer.pixels().copyRegion(layerRegion);
        if (enlarged) {
            return PixelPatchEdit.withLayerEnlargement(
                    label,
                    layer.id(),
                    oldOffsetX,
                    oldOffsetY,
                    oldFullPixels,
                    offX,
                    offY,
                    layer.pixels().width(),
                    layer.pixels().height(),
                    layerRegion,
                    afterPatch);
        }

        PixelImage beforePatch = layer.pixels().copyRegion(layerRegion);
        copyTilesOriginToBuffer(
                changedDocRect,
                beforePatch.data(),
                beforePatch.width(),
                changedDocRect.x(),
                changedDocRect.y());
        return new PixelPatchEdit(label, layer.id(), layerRegion, beforePatch, afterPatch);
    }

    private void restoreTilesToLayer() {
        copyTilesOriginToBuffer(
                layer.bounds(),
                layer.pixels().data(),
                layer.pixels().width(),
                layer.offsetX(),
                layer.offsetY());
    }

    private void copyTilesOriginToBuffer(
            Rect clipRect, int[] dstData, int dstWidth, int dstOriginX, int dstOriginY) {
        for (Tile tile : tiles.values()) {
            int tileDocX = tile.tileX << TILE_SHIFT;
            int tileDocY = tile.tileY << TILE_SHIFT;
            Rect overlap = new Rect(tileDocX, tileDocY, TILE_SIZE, TILE_SIZE).intersect(clipRect);
            if (overlap.isEmpty()) {
                continue;
            }
            int copyW = overlap.width();
            int tileStartX = overlap.x() - tileDocX;
            int dstStartX = overlap.x() - dstOriginX;
            for (int docY = overlap.y(); docY < overlap.bottom(); docY++) {
                int tileRow = ((docY - tileDocY) << TILE_SHIFT) + tileStartX;
                int dstRow = (docY - dstOriginY) * dstWidth + dstStartX;
                System.arraycopy(tile.origPixels, tileRow, dstData, dstRow, copyW);
            }
        }
    }

    private Rect computeChangedMaskBounds() {
        if (tiles.isEmpty()) {
            return Rect.EMPTY;
        }
        Rect validBounds = doc.bounds().intersect(targetMask.bounds());
        if (validBounds.isEmpty()) {
            return Rect.EMPTY;
        }
        byte[] maskData = targetMask.data();
        int maskW = targetMask.width();

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;

        for (Tile tile : tiles.values()) {
            int tileDocX = tile.tileX << TILE_SHIFT;
            int tileDocY = tile.tileY << TILE_SHIFT;
            Rect overlap = new Rect(tileDocX, tileDocY, TILE_SIZE, TILE_SIZE).intersect(validBounds);
            if (overlap.isEmpty()) {
                continue;
            }
            byte[] origArr = tile.origMask;
            for (int docY = overlap.y(); docY < overlap.bottom(); docY++) {
                int maskRow = docY * maskW;
                int tileRow = (docY - tileDocY) << TILE_SHIFT;
                for (int docX = overlap.x(); docX < overlap.right(); docX++) {
                    if (maskData[maskRow + docX] != origArr[tileRow + (docX - tileDocX)]) {
                        if (docX < minX) {
                            minX = docX;
                        }
                        if (docX > maxX) {
                            maxX = docX;
                        }
                        if (docY < minY) {
                            minY = docY;
                        }
                        if (docY > maxY) {
                            maxY = docY;
                        }
                    }
                }
            }
        }

        if (maxX < minX) {
            return Rect.EMPTY;
        }
        return new Rect(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    private MaskEdit buildMaskPatchEdit(String label, Rect changedDocRect) {
        int patchW = changedDocRect.width();
        int patchH = changedDocRect.height();
        Mask afterPatch = new Mask(patchW, patchH);
        byte[] maskData = targetMask.data();
        int maskW = targetMask.width();
        byte[] afterData = afterPatch.data();
        for (int row = 0; row < patchH; row++) {
            int srcOffset = (changedDocRect.y() + row) * maskW + changedDocRect.x();
            System.arraycopy(maskData, srcOffset, afterData, row * patchW, patchW);
        }
        Mask beforePatch = afterPatch.copy();
        copyMaskTilesOriginToBuffer(
                changedDocRect,
                beforePatch.data(),
                patchW,
                changedDocRect.x(),
                changedDocRect.y());
        return MaskEdit.patch(label, targetLayer.id(), changedDocRect, beforePatch, afterPatch);
    }

    private void restoreMaskTiles() {
        copyMaskTilesOriginToBuffer(targetMask.bounds(), targetMask.data(), targetMask.width(), 0, 0);
    }

    private void copyMaskTilesOriginToBuffer(
            Rect clipRect, byte[] dstData, int dstWidth, int dstOriginX, int dstOriginY) {
        for (Tile tile : tiles.values()) {
            int tileDocX = tile.tileX << TILE_SHIFT;
            int tileDocY = tile.tileY << TILE_SHIFT;
            Rect overlap = new Rect(tileDocX, tileDocY, TILE_SIZE, TILE_SIZE).intersect(clipRect);
            if (overlap.isEmpty()) {
                continue;
            }
            int copyW = overlap.width();
            int tileStartX = overlap.x() - tileDocX;
            int dstStartX = overlap.x() - dstOriginX;
            for (int docY = overlap.y(); docY < overlap.bottom(); docY++) {
                int tileRow = ((docY - tileDocY) << TILE_SHIFT) + tileStartX;
                int dstRow = (docY - dstOriginY) * dstWidth + dstStartX;
                System.arraycopy(tile.origMask, tileRow, dstData, dstRow, copyW);
            }
        }
    }

    private void resetState() {
        active = false;
        maskMode = false;
        tiles.clear();
        doc = null;
        layer = null;
        targetLayer = null;
        targetMask = null;
        selection = null;
        oldFullPixels = null;
        overallDirtyRect = Rect.EMPTY;
        enlarged = false;
    }

    private static long tileKey(int tileX, int tileY) {
        return (((long) tileX) << 32) | (tileY & 0xFFFFFFFFL);
    }

    private static void validateFinite(double value, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite: " + value);
        }
    }
}
