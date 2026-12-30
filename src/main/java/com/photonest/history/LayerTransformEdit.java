package com.photonest.history;

import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import java.util.Objects;
import java.util.UUID;

/**
 * Reversible {@link Edit} replacing a {@link RasterLayer}'s full pixel buffer and offset
 * (used by Free Transform and per-layer transforms where size and offset may both change).
 */
public final class LayerTransformEdit implements Edit {

    private final String label;
    private final UUID layerId;
    private final int oldOffsetX;
    private final int oldOffsetY;
    private final PixelImage oldPixels;
    private final int newOffsetX;
    private final int newOffsetY;
    private final PixelImage newPixels;
    private final long memoryBytes;

    public LayerTransformEdit(
            String label,
            UUID layerId,
            int oldOffsetX,
            int oldOffsetY,
            PixelImage oldPixels,
            int newOffsetX,
            int newOffsetY,
            PixelImage newPixels) {
        this.label = Objects.requireNonNull(label, "label");
        this.layerId = Objects.requireNonNull(layerId, "layerId");
        this.oldOffsetX = oldOffsetX;
        this.oldOffsetY = oldOffsetY;
        this.oldPixels = Objects.requireNonNull(oldPixels, "oldPixels").copy();
        this.newOffsetX = newOffsetX;
        this.newOffsetY = newOffsetY;
        this.newPixels = Objects.requireNonNull(newPixels, "newPixels").copy();
        this.memoryBytes =
                (long) this.oldPixels.width() * this.oldPixels.height() * 4L
                        + (long) this.newPixels.width() * this.newPixels.height() * 4L
                        + 64L;
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public void redo(Document doc) {
        apply(doc, newOffsetX, newOffsetY, newPixels);
    }

    @Override
    public void undo(Document doc) {
        apply(doc, oldOffsetX, oldOffsetY, oldPixels);
    }

    @Override
    public long memoryBytes() {
        return memoryBytes;
    }

    private void apply(Document doc, int offsetX, int offsetY, PixelImage pixels) {
        Objects.requireNonNull(doc, "doc");
        Layer layer = doc.findLayer(layerId)
                .orElseThrow(() -> new IllegalStateException("Layer not found: " + layerId));
        if (!(layer instanceof RasterLayer raster)) {
            throw new IllegalStateException("Layer is not a RasterLayer: " + layerId);
        }
        raster.setOffset(offsetX, offsetY);
        raster.setPixels(pixels.copy());
        Rect oldBounds = new Rect(oldOffsetX, oldOffsetY, oldPixels.width(), oldPixels.height());
        Rect newBounds = new Rect(newOffsetX, newOffsetY, newPixels.width(), newPixels.height());
        doc.notifyChanged(oldBounds.union(newBounds), Document.ChangeKind.PIXELS);
    }
}
