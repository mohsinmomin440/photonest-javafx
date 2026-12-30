package com.photonest.history;

import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import java.util.Objects;
import java.util.UUID;

/**
 * Reversible {@link Edit} for layer mask lifecycle and pixel painting (PRD {@code L05}):
 * attaching, deleting, enabling/disabling, brush/bucket mask patching, and applying a mask
 * permanently into a {@link RasterLayer}'s alpha channel.
 */
public final class MaskEdit implements Edit {

    private enum Kind {
        ATTACH,
        REMOVE,
        TOGGLE_ENABLED,
        PATCH,
        APPLY_TO_RASTER
    }

    private final Kind kind;
    private final String label;
    private final UUID layerId;

    private final Mask oldMask;
    private final boolean oldEnabled;
    private final Mask newMask;
    private final boolean newEnabled;

    private final Rect region;
    private final Mask beforePatch;
    private final Mask afterPatch;

    private final PixelImage oldRasterPixels;
    private final PixelImage newRasterPixels;
    private final long memoryBytes;

    private MaskEdit(
            Kind kind,
            String label,
            UUID layerId,
            Mask oldMask,
            boolean oldEnabled,
            Mask newMask,
            boolean newEnabled,
            Rect region,
            Mask beforePatch,
            Mask afterPatch,
            PixelImage oldRasterPixels,
            PixelImage newRasterPixels,
            long memoryBytes) {
        this.kind = kind;
        this.label = label;
        this.layerId = layerId;
        this.oldMask = oldMask;
        this.oldEnabled = oldEnabled;
        this.newMask = newMask;
        this.newEnabled = newEnabled;
        this.region = region;
        this.beforePatch = beforePatch;
        this.afterPatch = afterPatch;
        this.oldRasterPixels = oldRasterPixels;
        this.newRasterPixels = newRasterPixels;
        this.memoryBytes = memoryBytes;
    }

    public static MaskEdit attach(
            UUID layerId, Mask oldMask, boolean oldEnabled, Mask newMask) {
        Objects.requireNonNull(layerId, "layerId");
        Objects.requireNonNull(newMask, "newMask");
        Mask oldCopy = oldMask == null ? null : oldMask.copy();
        Mask newCopy = newMask.copy();
        long bytes = 64L + maskBytes(oldCopy) + maskBytes(newCopy);
        return new MaskEdit(
                Kind.ATTACH,
                "Add Layer Mask",
                layerId,
                oldCopy,
                oldEnabled,
                newCopy,
                true,
                null,
                null,
                null,
                null,
                null,
                bytes);
    }

    public static MaskEdit remove(UUID layerId, Mask oldMask, boolean oldEnabled) {
        Objects.requireNonNull(layerId, "layerId");
        Objects.requireNonNull(oldMask, "oldMask");
        Mask oldCopy = oldMask.copy();
        long bytes = 64L + maskBytes(oldCopy);
        return new MaskEdit(
                Kind.REMOVE,
                "Delete Layer Mask",
                layerId,
                oldCopy,
                oldEnabled,
                null,
                false,
                null,
                null,
                null,
                null,
                null,
                bytes);
    }

    public static MaskEdit toggleEnabled(UUID layerId, boolean oldEnabled, boolean newEnabled) {
        Objects.requireNonNull(layerId, "layerId");
        String lbl = newEnabled ? "Enable Layer Mask" : "Disable Layer Mask";
        return new MaskEdit(
                Kind.TOGGLE_ENABLED,
                lbl,
                layerId,
                null,
                oldEnabled,
                null,
                newEnabled,
                null,
                null,
                null,
                null,
                null,
                64L);
    }

    public static MaskEdit patch(
            String label, UUID layerId, Rect region, Mask beforePatch, Mask afterPatch) {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(layerId, "layerId");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(beforePatch, "beforePatch");
        Objects.requireNonNull(afterPatch, "afterPatch");
        if (region.isEmpty()
                || beforePatch.width() != region.width()
                || beforePatch.height() != region.height()
                || afterPatch.width() != region.width()
                || afterPatch.height() != region.height()) {
            throw new IllegalArgumentException("Mask patch dimensions do not match region " + region);
        }
        Mask beforeCopy = beforePatch.copy();
        Mask afterCopy = afterPatch.copy();
        long bytes = 64L + maskBytes(beforeCopy) + maskBytes(afterCopy);
        return new MaskEdit(
                Kind.PATCH,
                label,
                layerId,
                null,
                true,
                null,
                true,
                region,
                beforeCopy,
                afterCopy,
                null,
                null,
                bytes);
    }

    public static MaskEdit applyToRaster(
            UUID layerId,
            PixelImage beforePixels,
            Mask beforeMask,
            boolean beforeEnabled,
            PixelImage afterPixels) {
        Objects.requireNonNull(layerId, "layerId");
        Objects.requireNonNull(beforePixels, "beforePixels");
        Objects.requireNonNull(beforeMask, "beforeMask");
        Objects.requireNonNull(afterPixels, "afterPixels");
        PixelImage beforePxCopy = beforePixels.copy();
        PixelImage afterPxCopy = afterPixels.copy();
        Mask maskCopy = beforeMask.copy();
        long bytes = 64L
                + (long) beforePxCopy.width() * beforePxCopy.height() * 4L
                + (long) afterPxCopy.width() * afterPxCopy.height() * 4L
                + maskBytes(maskCopy);
        return new MaskEdit(
                Kind.APPLY_TO_RASTER,
                "Apply Layer Mask",
                layerId,
                maskCopy,
                beforeEnabled,
                null,
                false,
                null,
                null,
                null,
                beforePxCopy,
                afterPxCopy,
                bytes);
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public void redo(Document doc) {
        Objects.requireNonNull(doc, "doc");
        Layer layer = requireLayer(doc);
        switch (kind) {
            case ATTACH -> {
                layer.setMask(newMask.copy());
                layer.setMaskEnabled(newEnabled);
                doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
            }
            case REMOVE -> {
                layer.setMask(null);
                layer.setMaskEnabled(false);
                doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
            }
            case TOGGLE_ENABLED -> {
                layer.setMaskEnabled(newEnabled);
                doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
            }
            case PATCH -> {
                Mask mask = layer.mask();
                if (mask == null) {
                    throw new IllegalStateException("Layer has no mask for patch: " + layerId);
                }
                copyPatchInto(afterPatch, mask, region);
                doc.notifyChanged(region.intersect(doc.bounds()), Document.ChangeKind.PIXELS);
            }
            case APPLY_TO_RASTER -> {
                if (!(layer instanceof RasterLayer raster)) {
                    throw new IllegalStateException("Apply Mask requires a raster layer: " + layerId);
                }
                raster.setPixels(newRasterPixels.copy());
                raster.setMask(null);
                raster.setMaskEnabled(false);
                doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
            }
        }
    }

    @Override
    public void undo(Document doc) {
        Objects.requireNonNull(doc, "doc");
        Layer layer = requireLayer(doc);
        switch (kind) {
            case ATTACH -> {
                layer.setMask(oldMask == null ? null : oldMask.copy());
                layer.setMaskEnabled(oldEnabled);
                doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
            }
            case REMOVE -> {
                layer.setMask(oldMask.copy());
                layer.setMaskEnabled(oldEnabled);
                doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
            }
            case TOGGLE_ENABLED -> {
                layer.setMaskEnabled(oldEnabled);
                doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
            }
            case PATCH -> {
                Mask mask = layer.mask();
                if (mask == null) {
                    throw new IllegalStateException("Layer has no mask for patch undo: " + layerId);
                }
                copyPatchInto(beforePatch, mask, region);
                doc.notifyChanged(region.intersect(doc.bounds()), Document.ChangeKind.PIXELS);
            }
            case APPLY_TO_RASTER -> {
                if (!(layer instanceof RasterLayer raster)) {
                    throw new IllegalStateException("Apply Mask undo requires a raster layer: " + layerId);
                }
                raster.setPixels(oldRasterPixels.copy());
                raster.setMask(oldMask.copy());
                raster.setMaskEnabled(oldEnabled);
                doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
            }
        }
    }

    @Override
    public long memoryBytes() {
        return memoryBytes;
    }

    private Layer requireLayer(Document doc) {
        return doc.findLayer(layerId)
                .orElseThrow(() -> new IllegalStateException("Layer not found: " + layerId));
    }

    private static void copyPatchInto(Mask patch, Mask target, Rect region) {
        byte[] src = patch.data();
        byte[] dst = target.data();
        int patchW = patch.width();
        int targetW = target.width();
        for (int row = 0; row < region.height(); row++) {
            int dy = region.y() + row;
            if (dy < 0 || dy >= target.height()) {
                continue;
            }
            int xStart = Math.max(0, region.x());
            int xEnd = Math.min(targetW, region.right());
            if (xStart < xEnd) {
                int len = xEnd - xStart;
                System.arraycopy(src, row * patchW + (xStart - region.x()), dst, dy * targetW + xStart, len);
            }
        }
    }

    private static long maskBytes(Mask m) {
        return m == null ? 0L : (long) m.width() * m.height();
    }
}
