package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Layer;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.history.Edit;
import com.photonest.history.History;
import com.photonest.history.LayerStructureEdit;
import com.photonest.history.PixelPatchEdit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Package-private shared helpers for Phase 6 tools: geometry snapping, layer insertion,
 * and tile-backed live pixel stroke buffering with atomic layer enlargement and undo/cancel.
 */
final class Phase6ToolSupport {

    static final int TILE_SIZE = 64;
    static final int TILE_SHIFT = 6;
    static final int TILE_MASK = TILE_SIZE - 1;
    static final int TILE_PIXELS = TILE_SIZE * TILE_SIZE;
    private static final double HARD_EDGE_EPSILON = 1e-6;

    private Phase6ToolSupport() {}

    static double[] snapAngle45(double startX, double startY, double rawX, double rawY) {
        double dx = rawX - startX;
        double dy = rawY - startY;
        double len = Math.hypot(dx, dy);
        if (len == 0.0) {
            return new double[] {startX, startY};
        }
        double angle = Math.atan2(dy, dx);
        double step = Math.PI / 4.0;
        double snapped = Math.round(angle / step) * step;
        return new double[] {startX + len * Math.cos(snapped), startY + len * Math.sin(snapped)};
    }

    static double computeDabAlpha(double distance, double radius, double hardness) {
        if (hardness >= 1.0 - HARD_EDGE_EPSILON) {
            return Math.clamp(radius - distance + 0.5, 0.0, 1.0);
        }
        double d = distance / radius;
        if (d <= hardness) {
            return 1.0;
        }
        if (d >= 1.0) {
            return 0.0;
        }
        double t = (1.0 - d) / (1.0 - hardness);
        return t * t * (3.0 - 2.0 * t);
    }

    static boolean isRasterTargetValid(Document doc, UUID expectedLayerId) {
        if (doc == null || expectedLayerId == null) {
            return false;
        }
        if (!Objects.equals(doc.activeLayerId(), expectedLayerId)) {
            return false;
        }
        Layer active = doc.activeLayer().orElse(null);
        return active instanceof RasterLayer raster && raster.visible() && !raster.locked();
    }

    static int readLayerPixel(RasterLayer layer, int docX, int docY) {
        int lx = docX - layer.offsetX();
        int ly = docY - layer.offsetY();
        PixelImage px = layer.pixels();
        if (lx < 0 || ly < 0 || lx >= px.width() || ly >= px.height()) {
            return 0;
        }
        return px.data()[ly * px.width() + lx];
    }

    static String nextLayerName(Document doc, String baseName) {
        Set<String> existing = new HashSet<>();
        for (Layer layer : doc.allLayersInTree()) {
            existing.add(layer.name());
        }
        int index = 1;
        while (existing.contains(baseName + " " + index)) {
            index++;
        }
        return baseName + " " + index;
    }

    static void insertLayerAboveActive(Document doc, History history, Layer newLayer) {
        UUID activeId = doc.activeLayerId();
        UUID parentGroupId = doc.parentOf(activeId).map(GroupLayer::id).orElse(null);
        int insertIndex;
        if (parentGroupId != null) {
            GroupLayer parent = (GroupLayer) doc.findLayer(parentGroupId).orElse(null);
            if (parent != null) {
                int childIdx = parent.indexOfChild(activeId);
                insertIndex = childIdx >= 0 ? childIdx + 1 : parent.children().size();
            } else {
                parentGroupId = null;
                insertIndex = doc.layers().size();
            }
        } else {
            int rootIdx = doc.indexOfLayer(activeId);
            insertIndex = rootIdx >= 0 ? rootIdx + 1 : doc.layers().size();
        }
        LayerStructureEdit edit =
                LayerStructureEdit.addLayerInParent(parentGroupId, insertIndex, newLayer, activeId);
        history.execute(edit);
    }

    static final class Tile {
        final int tileX;
        final int tileY;
        final float[] coverage = new float[TILE_PIXELS];
        final int[] origPixels = new int[TILE_PIXELS];

        Tile(int tileX, int tileY) {
            this.tileX = tileX;
            this.tileY = tileY;
        }
    }

    /**
     * Tile-backed stroke buffer that lazily snapshots pre-stroke layer pixels in 64x64 tiles,
     * enlarges smaller layers atomically on demand, and commits/cancels as one {@link PixelPatchEdit}.
     */
    static final class TilePatchBuffer {
        private final Map<Long, Tile> tiles = new HashMap<>();
        private Document doc;
        private RasterLayer layer;
        private boolean enlarged;
        private int oldOffsetX;
        private int oldOffsetY;
        private PixelImage oldFullPixels;
        private Rect overallDirtyRect = Rect.EMPTY;

        void begin(Document doc, RasterLayer layer) {
            this.tiles.clear();
            this.doc = Objects.requireNonNull(doc, "doc");
            this.layer = Objects.requireNonNull(layer, "layer");
            this.enlarged = false;
            this.oldOffsetX = 0;
            this.oldOffsetY = 0;
            this.oldFullPixels = null;
            this.overallDirtyRect = Rect.EMPTY;
        }

        Document doc() {
            return doc;
        }

        RasterLayer layer() {
            return layer;
        }

        Map<Long, Tile> tiles() {
            return tiles;
        }

        void expandDirty(Rect rect) {
            if (rect != null && !rect.isEmpty()) {
                overallDirtyRect = overallDirtyRect.union(rect);
            }
        }

        Tile getOrCreateTile(int tileX, int tileY) {
            long key = (((long) tileX) << 32) | (tileY & 0xFFFFFFFFL);
            Tile tile = tiles.get(key);
            if (tile != null) {
                return tile;
            }
            tile = new Tile(tileX, tileY);
            int tileDocX = tileX << TILE_SHIFT;
            int tileDocY = tileY << TILE_SHIFT;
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
            tiles.put(key, tile);
            return tile;
        }

        int getOrigPixel(int docX, int docY) {
            int tileX = docX >> TILE_SHIFT;
            int tileY = docY >> TILE_SHIFT;
            long key = (((long) tileX) << 32) | (tileY & 0xFFFFFFFFL);
            Tile tile = tiles.get(key);
            if (tile != null) {
                int lx = docX & TILE_MASK;
                int ly = docY & TILE_MASK;
                return tile.origPixels[(ly << TILE_SHIFT) + lx];
            }
            return readLayerPixel(layer, docX, docY);
        }

        void ensureEnlargedToDocUnion() {
            if (enlarged) {
                return;
            }
            Rect oldBounds = layer.bounds();
            Rect newBounds = doc.bounds().union(oldBounds);
            oldOffsetX = layer.offsetX();
            oldOffsetY = layer.offsetY();
            PixelImage currentPixels = layer.pixels();
            oldFullPixels = currentPixels.copy();
            copyTilesOriginToBuffer(
                    oldBounds, oldFullPixels.data(), oldFullPixels.width(), oldOffsetX, oldOffsetY);

            PixelImage enlargedPixels = new PixelImage(newBounds.width(), newBounds.height());
            enlargedPixels.writeRegion(
                    currentPixels,
                    Math.subtractExact(oldOffsetX, newBounds.x()),
                    Math.subtractExact(oldOffsetY, newBounds.y()));
            layer.setOffset(newBounds.x(), newBounds.y());
            layer.setPixels(enlargedPixels);
            enlarged = true;
        }

        Optional<Edit> finish(History history, String label) {
            try {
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
                reset();
            }
        }

        void cancel() {
            if (doc == null || layer == null) {
                reset();
                return;
            }
            try {
                if (enlarged) {
                    Rect oldBounds = new Rect(
                            oldOffsetX, oldOffsetY, oldFullPixels.width(), oldFullPixels.height());
                    Rect dirty = oldBounds.union(layer.bounds());
                    layer.setOffset(oldOffsetX, oldOffsetY);
                    layer.setPixels(oldFullPixels);
                    doc.notifyChanged(dirty, Document.ChangeKind.PIXELS);
                } else if (!overallDirtyRect.isEmpty()) {
                    copyTilesOriginToBuffer(
                            layer.bounds(),
                            layer.pixels().data(),
                            layer.pixels().width(),
                            layer.offsetX(),
                            layer.offsetY());
                    doc.notifyChanged(overallDirtyRect, Document.ChangeKind.PIXELS);
                }
            } finally {
                reset();
            }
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
                        if (layerData[layerRow + (docX - offX)] != origArr[tileRow + (docX - tileDocX)]) {
                            if (docX < minX) minX = docX;
                            if (docX > maxX) maxX = docX;
                            if (docY < minY) minY = docY;
                            if (docY > maxY) maxY = docY;
                        }
                    }
                }
            }
            return maxX < minX
                    ? Rect.EMPTY
                    : new Rect(minX, minY, maxX - minX + 1, maxY - minY + 1);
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

        private void reset() {
            tiles.clear();
            doc = null;
            layer = null;
            oldFullPixels = null;
            overallDirtyRect = Rect.EMPTY;
            enlarged = false;
        }
    }
}
