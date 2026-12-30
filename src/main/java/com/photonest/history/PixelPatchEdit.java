package com.photonest.history;

import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import java.util.Objects;
import java.util.UUID;

/**
 * Reversible {@link Edit} for pixel changes on a single {@link RasterLayer}.
 * Stores only the changed layer-local rectangle ({@code before} and {@code after}),
 * or, when painting or filling outside a smaller layer's bounds, the full pre-enlargement
 * pixels and offset alongside the enlarged post-edit patch as one atomic undo step.
 */
public final class PixelPatchEdit implements Edit {

    private final String label;
    private final UUID layerId;

    private final Rect layerRegion;
    private final PixelImage beforePatch;
    private final PixelImage afterPatch;

    private final boolean enlarged;
    private final int oldOffsetX;
    private final int oldOffsetY;
    private final PixelImage oldFullPixels;
    private final int newOffsetX;
    private final int newOffsetY;
    private final int newWidth;
    private final int newHeight;
    private final long memoryBytes;

    /**
     * Creates a pixel patch edit targeting {@code layerRegion} in layer-local coordinates of
     * {@code layerId}. Both {@code before} and {@code after} must match {@code layerRegion}'s
     * dimensions and are defensively copied.
     */
    public PixelPatchEdit(
            String label, UUID layerId, Rect layerRegion, PixelImage before, PixelImage after) {
        this.label = Objects.requireNonNull(label, "label");
        this.layerId = Objects.requireNonNull(layerId, "layerId");
        this.layerRegion = Objects.requireNonNull(layerRegion, "layerRegion");
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        if (layerRegion.isEmpty()) {
            throw new IllegalArgumentException("layerRegion must not be empty: " + layerRegion);
        }
        validateDimensionsMatch(layerRegion, before, "before");
        validateDimensionsMatch(layerRegion, after, "after");

        this.beforePatch = before.copy();
        this.afterPatch = after.copy();
        this.enlarged = false;
        this.oldOffsetX = 0;
        this.oldOffsetY = 0;
        this.oldFullPixels = null;
        this.newOffsetX = 0;
        this.newOffsetY = 0;
        this.newWidth = 0;
        this.newHeight = 0;
        this.memoryBytes = pixelBytes(this.beforePatch) + pixelBytes(this.afterPatch) + 64L;
    }

    private PixelPatchEdit(
            String label,
            UUID layerId,
            int oldOffsetX,
            int oldOffsetY,
            PixelImage oldFullPixels,
            int newOffsetX,
            int newOffsetY,
            int newWidth,
            int newHeight,
            Rect newLayerRegion,
            PixelImage afterNewLayerPatch) {
        this.label = label;
        this.layerId = layerId;
        this.layerRegion = newLayerRegion;
        this.beforePatch = null;
        this.afterPatch = afterNewLayerPatch;
        this.enlarged = true;
        this.oldOffsetX = oldOffsetX;
        this.oldOffsetY = oldOffsetY;
        this.oldFullPixels = oldFullPixels;
        this.newOffsetX = newOffsetX;
        this.newOffsetY = newOffsetY;
        this.newWidth = newWidth;
        this.newHeight = newHeight;
        this.memoryBytes = pixelBytes(this.oldFullPixels) + pixelBytes(this.afterPatch) + 64L;
    }

    /**
     * Creates an atomic edit that enlarges a {@link RasterLayer} from {@code oldFullPixels} at
     * {@code (oldOffsetX, oldOffsetY)} to {@code newWidth x newHeight} at
     * {@code (newOffsetX, newOffsetY)} and writes {@code afterNewLayerPatch} at
     * {@code newLayerRegion} (in the enlarged layer's local coordinates).
     */
    public static PixelPatchEdit withLayerEnlargement(
            String label,
            UUID layerId,
            int oldOffsetX,
            int oldOffsetY,
            PixelImage oldFullPixels,
            int newOffsetX,
            int newOffsetY,
            int newWidth,
            int newHeight,
            Rect newLayerRegion,
            PixelImage afterNewLayerPatch) {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(layerId, "layerId");
        Objects.requireNonNull(oldFullPixels, "oldFullPixels");
        Objects.requireNonNull(newLayerRegion, "newLayerRegion");
        Objects.requireNonNull(afterNewLayerPatch, "afterNewLayerPatch");
        if (newWidth <= 0 || newHeight <= 0) {
            throw new IllegalArgumentException(
                    "New layer dimensions must be positive: " + newWidth + "x" + newHeight);
        }
        if ((long) newWidth * newHeight > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "New layer size exceeds array capacity: " + newWidth + "x" + newHeight);
        }
        if (newLayerRegion.isEmpty()) {
            throw new IllegalArgumentException("newLayerRegion must not be empty: " + newLayerRegion);
        }
        validateDimensionsMatch(newLayerRegion, afterNewLayerPatch, "afterNewLayerPatch");

        return new PixelPatchEdit(
                label,
                layerId,
                oldOffsetX,
                oldOffsetY,
                oldFullPixels.copy(),
                newOffsetX,
                newOffsetY,
                newWidth,
                newHeight,
                newLayerRegion,
                afterNewLayerPatch.copy());
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public void redo(Document doc) {
        Objects.requireNonNull(doc, "doc");
        RasterLayer raster = findRasterLayer(doc);
        if (!enlarged) {
            raster.pixels().writeRegion(afterPatch, layerRegion.x(), layerRegion.y());
            Rect dirty = layerRegion.translate(raster.offsetX(), raster.offsetY());
            doc.notifyChanged(dirty, Document.ChangeKind.PIXELS);
            return;
        }

        PixelImage enlargedPixels = new PixelImage(newWidth, newHeight);
        enlargedPixels.writeRegion(
                oldFullPixels,
                Math.subtractExact(oldOffsetX, newOffsetX),
                Math.subtractExact(oldOffsetY, newOffsetY));
        enlargedPixels.writeRegion(afterPatch, layerRegion.x(), layerRegion.y());
        raster.setOffset(newOffsetX, newOffsetY);
        raster.setPixels(enlargedPixels);
        doc.notifyChanged(enlargementDirtyRect(), Document.ChangeKind.PIXELS);
    }

    @Override
    public void undo(Document doc) {
        Objects.requireNonNull(doc, "doc");
        RasterLayer raster = findRasterLayer(doc);
        if (!enlarged) {
            raster.pixels().writeRegion(beforePatch, layerRegion.x(), layerRegion.y());
            Rect dirty = layerRegion.translate(raster.offsetX(), raster.offsetY());
            doc.notifyChanged(dirty, Document.ChangeKind.PIXELS);
            return;
        }

        raster.setOffset(oldOffsetX, oldOffsetY);
        raster.setPixels(oldFullPixels.copy());
        doc.notifyChanged(enlargementDirtyRect(), Document.ChangeKind.PIXELS);
    }

    @Override
    public long memoryBytes() {
        return memoryBytes;
    }

    private RasterLayer findRasterLayer(Document doc) {
        Layer layer = doc.findLayer(layerId)
                .orElseThrow(() -> new IllegalStateException("Layer not found: " + layerId));
        if (!(layer instanceof RasterLayer raster)) {
            throw new IllegalStateException("Layer is not a RasterLayer: " + layerId);
        }
        return raster;
    }

    private Rect enlargementDirtyRect() {
        Rect oldBounds = new Rect(oldOffsetX, oldOffsetY, oldFullPixels.width(), oldFullPixels.height());
        Rect newPatchBounds = layerRegion.translate(newOffsetX, newOffsetY);
        return oldBounds.union(newPatchBounds);
    }

    private static void validateDimensionsMatch(Rect region, PixelImage image, String name) {
        if (image.width() != region.width() || image.height() != region.height()) {
            throw new IllegalArgumentException(
                    name
                            + " dimensions "
                            + image.width()
                            + "x"
                            + image.height()
                            + " do not match region "
                            + region.width()
                            + "x"
                            + region.height());
        }
    }

    private static long pixelBytes(PixelImage image) {
        return (long) image.width() * image.height() * 4L;
    }
}
