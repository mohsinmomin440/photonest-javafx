package com.photonest.history;

import com.photonest.core.AdjustmentLayer;
import com.photonest.core.CancelToken;
import com.photonest.core.Document;
import com.photonest.core.DocumentLimits;
import com.photonest.core.GroupLayer;
import com.photonest.core.Layer;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.core.TextLayer;
import com.photonest.engine.AffineTransformer;
import com.photonest.engine.Resampler;
import com.photonest.selection.SelectionOps;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Reversible whole-document {@link Edit} for operations that alter document dimensions,
 * multiple layers, layer masks, and selection together (crop, image resize, canvas resize,
 * orthogonal document rotation/flip, and flatten).
 */
public final class DocumentStateEdit implements Edit {

    /**
     * Immutable-by-convention result produced off-thread for slow document transforms
     * such as {@link #computeImageResize} before committing via {@link #replaceDocumentState}.
     */
    public record TransformedDoc(
            int width,
            int height,
            List<Layer> layers,
            UUID activeLayerId,
            Selection selection) {}

    private final String label;
    private final int beforeWidth;
    private final int beforeHeight;
    private final List<Layer> beforeLayers;
    private final UUID beforeActiveId;
    private final Selection beforeSelection;

    private final int afterWidth;
    private final int afterHeight;
    private final List<Layer> afterLayers;
    private final UUID afterActiveId;
    private final Selection afterSelection;

    private final long memoryBytes;

    private DocumentStateEdit(
            String label,
            int beforeWidth,
            int beforeHeight,
            List<Layer> beforeLayers,
            UUID beforeActiveId,
            Selection beforeSelection,
            int afterWidth,
            int afterHeight,
            List<Layer> afterLayers,
            UUID afterActiveId,
            Selection afterSelection) {
        this.label = Objects.requireNonNull(label, "label");
        this.beforeWidth = beforeWidth;
        this.beforeHeight = beforeHeight;
        this.beforeLayers = deepCopyLayers(beforeLayers);
        this.beforeActiveId = beforeActiveId;
        this.beforeSelection = beforeSelection;
        this.afterWidth = afterWidth;
        this.afterHeight = afterHeight;
        this.afterLayers = deepCopyLayers(afterLayers);
        this.afterActiveId = afterActiveId;
        this.afterSelection = afterSelection;
        this.memoryBytes =
                128L
                        + stateMemoryBytes(this.beforeLayers, this.beforeSelection)
                        + stateMemoryBytes(this.afterLayers, this.afterSelection);
    }

    public static DocumentStateEdit snapshotChange(
            String label, Document beforeDoc, Document afterDoc) {
        Objects.requireNonNull(beforeDoc, "beforeDoc");
        Objects.requireNonNull(afterDoc, "afterDoc");
        return new DocumentStateEdit(
                label,
                beforeDoc.width(),
                beforeDoc.height(),
                beforeDoc.layers(),
                beforeDoc.activeLayerId(),
                beforeDoc.selection(),
                afterDoc.width(),
                afterDoc.height(),
                afterDoc.layers(),
                afterDoc.activeLayerId(),
                afterDoc.selection());
    }

    public static DocumentStateEdit replaceDocumentState(
            String label,
            Document beforeDoc,
            int afterW,
            int afterH,
            List<Layer> afterLayers,
            UUID afterActiveId,
            Selection afterSelection) {
        Objects.requireNonNull(beforeDoc, "beforeDoc");
        Objects.requireNonNull(afterLayers, "afterLayers");
        DocumentLimits.validateDimensions(afterW, afterH);
        if (afterSelection != null
                && (afterSelection.width() != afterW || afterSelection.height() != afterH)) {
            throw new IllegalArgumentException(
                    "Selection size "
                            + afterSelection.width()
                            + "x"
                            + afterSelection.height()
                            + " does not match document size "
                            + afterW
                            + "x"
                            + afterH);
        }
        return new DocumentStateEdit(
                label,
                beforeDoc.width(),
                beforeDoc.height(),
                beforeDoc.layers(),
                beforeDoc.activeLayerId(),
                beforeDoc.selection(),
                afterW,
                afterH,
                afterLayers,
                afterActiveId,
                afterSelection);
    }

    public static DocumentStateEdit crop(Document doc, Rect cropRect) {
        Objects.requireNonNull(doc, "doc");
        Objects.requireNonNull(cropRect, "cropRect");
        if (cropRect.isEmpty()) {
            throw new IllegalArgumentException("Crop rectangle must not be empty: " + cropRect);
        }
        DocumentLimits.validateDimensions(cropRect.width(), cropRect.height());

        int newW = cropRect.width();
        int newH = cropRect.height();
        List<Layer> croppedLayers = new ArrayList<>(doc.layerCount());
        for (Layer layer : doc.layers()) {
            croppedLayers.add(cropLayer(layer, cropRect, newW, newH));
        }

        Selection croppedSelection = SelectionOps.crop(doc.selection(), cropRect);
        return replaceDocumentState(
                "Crop", doc, newW, newH, croppedLayers, doc.activeLayerId(), croppedSelection);
    }

    private static Layer cropLayer(Layer layer, Rect cropRect, int newW, int newH) {
        Mask newMask = translateAndClipMask(layer.mask(), -cropRect.x(), -cropRect.y(), newW, newH);
        return switch (layer) {
            case RasterLayer raster -> {
                Rect overlap = raster.bounds().intersect(cropRect);
                PixelImage newPixels;
                int newOx;
                int newOy;
                if (overlap.isEmpty()) {
                    newPixels = new PixelImage(1, 1);
                    newOx = 0;
                    newOy = 0;
                } else {
                    Rect localRegion = overlap.translate(-raster.offsetX(), -raster.offsetY());
                    newPixels = raster.pixels().copyRegion(localRegion);
                    newOx = Math.subtractExact(overlap.x(), cropRect.x());
                    newOy = Math.subtractExact(overlap.y(), cropRect.y());
                }
                yield copyRasterWith(raster, newPixels, newOx, newOy, newMask);
            }
            case AdjustmentLayer adj -> copyAdjustmentWith(adj, newMask);
            case TextLayer textLayer -> {
                int newOx = Math.subtractExact(textLayer.offsetX(), cropRect.x());
                int newOy = Math.subtractExact(textLayer.offsetY(), cropRect.y());
                yield copyTextWith(textLayer, textLayer.cachedRaster().copy(), newOx, newOy, newMask);
            }
            case GroupLayer group -> {
                List<Layer> children = new ArrayList<>(group.childCount());
                for (Layer child : group.children()) {
                    children.add(cropLayer(child, cropRect, newW, newH));
                }
                yield copyGroupWith(group, newMask, children);
            }
        };
    }

    /**
     * Pure background-safe image resize over {@code snapshot}, resampling all layers,
     * masks, and any active selection. Checks {@code token} between rows.
     */
    public static TransformedDoc computeImageResize(
            Document snapshot,
            int newWidth,
            int newHeight,
            Resampler.Method method,
            CancelToken token) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(method, "method");
        DocumentLimits.validateDimensions(newWidth, newHeight);
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();

        double scaleX = (double) newWidth / snapshot.width();
        double scaleY = (double) newHeight / snapshot.height();

        List<Layer> resizedLayers = new ArrayList<>(snapshot.layerCount());
        for (Layer layer : snapshot.layers()) {
            effectiveToken.throwIfCancelled();
            resizedLayers.add(resizeLayer(layer, newWidth, newHeight, scaleX, scaleY, method, effectiveToken));
        }

        Selection resizedSelection = SelectionOps.resize(
                snapshot.selection(), newWidth, newHeight, method, effectiveToken);
        return new TransformedDoc(
                newWidth, newHeight, resizedLayers, snapshot.activeLayerId(), resizedSelection);
    }

    private static Layer resizeLayer(
            Layer layer,
            int newWidth,
            int newHeight,
            double scaleX,
            double scaleY,
            Resampler.Method method,
            CancelToken token) {
        token.throwIfCancelled();
        Mask resampledMask = layer.mask() == null
                ? null
                : Resampler.resampleMask(layer.mask(), newWidth, newHeight, method, token);
        return switch (layer) {
            case RasterLayer raster -> {
                int newOx = (int) Math.round(raster.offsetX() * scaleX);
                int newOy = (int) Math.round(raster.offsetY() * scaleY);
                int newRight = (int) Math.round(((long) raster.offsetX() + raster.pixels().width()) * scaleX);
                int newBottom = (int) Math.round(((long) raster.offsetY() + raster.pixels().height()) * scaleY);
                int newLw = Math.max(1, newRight - newOx);
                int newLh = Math.max(1, newBottom - newOy);
                PixelImage resampledPixels = Resampler.resample(
                        raster.pixels(), newLw, newLh, method, token);
                yield copyRasterWith(raster, resampledPixels, newOx, newOy, resampledMask);
            }
            case AdjustmentLayer adj -> copyAdjustmentWith(adj, resampledMask);
            case TextLayer textLayer -> {
                int newOx = (int) Math.round(textLayer.offsetX() * scaleX);
                int newOy = (int) Math.round(textLayer.offsetY() * scaleY);
                int newRight = (int) Math.round(((long) textLayer.offsetX() + textLayer.cachedRaster().width()) * scaleX);
                int newBottom = (int) Math.round(((long) textLayer.offsetY() + textLayer.cachedRaster().height()) * scaleY);
                int newLw = Math.max(1, newRight - newOx);
                int newLh = Math.max(1, newBottom - newOy);
                PixelImage resampledPixels = Resampler.resample(
                        textLayer.cachedRaster(), newLw, newLh, method, token);
                yield copyTextWith(textLayer, resampledPixels, newOx, newOy, resampledMask);
            }
            case GroupLayer group -> {
                List<Layer> children = new ArrayList<>(group.childCount());
                for (Layer child : group.children()) {
                    children.add(resizeLayer(child, newWidth, newHeight, scaleX, scaleY, method, token));
                }
                yield copyGroupWith(group, resampledMask, children);
            }
        };
    }

    public static DocumentStateEdit resizeImage(
            Document doc,
            int newWidth,
            int newHeight,
            Resampler.Method method,
            CancelToken token) {
        TransformedDoc result = computeImageResize(doc, newWidth, newHeight, method, token);
        return replaceDocumentState(
                "Image Size",
                doc,
                result.width(),
                result.height(),
                result.layers(),
                result.activeLayerId(),
                result.selection());
    }

    public static DocumentStateEdit resizeImage(
            Document doc,
            int newWidth,
            int newHeight,
            List<Layer> resizedLayers,
            Selection resizedSelection) {
        Objects.requireNonNull(doc, "doc");
        return replaceDocumentState(
                "Image Size",
                doc,
                newWidth,
                newHeight,
                resizedLayers,
                doc.activeLayerId(),
                resizedSelection);
    }

    public static DocumentStateEdit resizeCanvas(
            Document doc, int newWidth, int newHeight, int anchorX, int anchorY, int fillArgb) {
        Objects.requireNonNull(doc, "doc");
        DocumentLimits.validateDimensions(newWidth, newHeight);

        Rect oldDocBounds = doc.bounds();
        List<Layer> existing = doc.layers();
        List<Layer> newLayers = new ArrayList<>(existing.size() + 1);

        boolean extendedBottomLayer = false;
        if (fillArgb != 0
                && !existing.isEmpty()
                && existing.get(0) instanceof RasterLayer bottom
                && bottom.bounds().equals(oldDocBounds)) {
            PixelImage extendedPixels = new PixelImage(newWidth, newHeight);
            Arrays.fill(extendedPixels.data(), fillArgb);
            extendedPixels.writeRegion(bottom.pixels(), anchorX, anchorY);
            Mask shiftedMask = translateAndClipMask(bottom.mask(), anchorX, anchorY, newWidth, newHeight);
            newLayers.add(copyRasterWith(bottom, extendedPixels, 0, 0, shiftedMask));
            extendedBottomLayer = true;
        } else if (fillArgb != 0) {
            PixelImage fillPixels = new PixelImage(newWidth, newHeight);
            Arrays.fill(fillPixels.data(), fillArgb);
            newLayers.add(new RasterLayer("Canvas Fill", fillPixels, 0, 0));
        }

        int startIndex = extendedBottomLayer ? 1 : 0;
        for (int i = startIndex; i < existing.size(); i++) {
            newLayers.add(shiftLayer(existing.get(i), anchorX, anchorY, newWidth, newHeight));
        }

        Selection shiftedSelection = SelectionOps.translate(
                doc.selection(), anchorX, anchorY, newWidth, newHeight);
        return replaceDocumentState(
                "Canvas Size", doc, newWidth, newHeight, newLayers, doc.activeLayerId(), shiftedSelection);
    }

    private static Layer shiftLayer(Layer layer, int anchorX, int anchorY, int newWidth, int newHeight) {
        Mask shiftedMask = translateAndClipMask(layer.mask(), anchorX, anchorY, newWidth, newHeight);
        return switch (layer) {
            case RasterLayer raster -> {
                int newOx = Math.addExact(raster.offsetX(), anchorX);
                int newOy = Math.addExact(raster.offsetY(), anchorY);
                yield copyRasterWith(raster, raster.pixels().copy(), newOx, newOy, shiftedMask);
            }
            case AdjustmentLayer adj -> copyAdjustmentWith(adj, shiftedMask);
            case TextLayer textLayer -> {
                int newOx = Math.addExact(textLayer.offsetX(), anchorX);
                int newOy = Math.addExact(textLayer.offsetY(), anchorY);
                yield copyTextWith(textLayer, textLayer.cachedRaster().copy(), newOx, newOy, shiftedMask);
            }
            case GroupLayer group -> {
                List<Layer> children = new ArrayList<>(group.childCount());
                for (Layer child : group.children()) {
                    children.add(shiftLayer(child, anchorX, anchorY, newWidth, newHeight));
                }
                yield copyGroupWith(group, shiftedMask, children);
            }
        };
    }

    public static DocumentStateEdit transformOrtho(
            String label, Document doc, AffineTransformer.OrthoTransform op) {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(doc, "doc");
        Objects.requireNonNull(op, "op");

        int oldW = doc.width();
        int oldH = doc.height();
        boolean swaps = op == AffineTransformer.OrthoTransform.ROTATE_90_CW
                || op == AffineTransformer.OrthoTransform.ROTATE_90_CCW;
        int newW = swaps ? oldH : oldW;
        int newH = swaps ? oldW : oldH;

        List<Layer> transformedLayers = new ArrayList<>(doc.layerCount());
        for (Layer layer : doc.layers()) {
            transformedLayers.add(transformOrthoLayer(layer, oldW, oldH, op));
        }

        Selection rotatedSelection = AffineTransformer.transformOrtho(doc.selection(), op);
        return replaceDocumentState(
                label, doc, newW, newH, transformedLayers, doc.activeLayerId(), rotatedSelection);
    }

    private static Layer transformOrthoLayer(
            Layer layer, int oldW, int oldH, AffineTransformer.OrthoTransform op) {
        Mask rotatedMask = layer.mask() == null ? null : AffineTransformer.transformOrtho(layer.mask(), op);
        return switch (layer) {
            case RasterLayer raster -> {
                PixelImage rotatedPixels = AffineTransformer.transformOrtho(raster.pixels(), op);
                int[] newOffset = AffineTransformer.transformOffset(
                        raster.offsetX(),
                        raster.offsetY(),
                        raster.pixels().width(),
                        raster.pixels().height(),
                        oldW,
                        oldH,
                        op);
                yield copyRasterWith(raster, rotatedPixels, newOffset[0], newOffset[1], rotatedMask);
            }
            case AdjustmentLayer adj -> copyAdjustmentWith(adj, rotatedMask);
            case TextLayer textLayer -> {
                PixelImage rotatedPixels = AffineTransformer.transformOrtho(textLayer.cachedRaster(), op);
                int[] newOffset = AffineTransformer.transformOffset(
                        textLayer.offsetX(),
                        textLayer.offsetY(),
                        textLayer.cachedRaster().width(),
                        textLayer.cachedRaster().height(),
                        oldW,
                        oldH,
                        op);
                yield copyTextWith(textLayer, rotatedPixels, newOffset[0], newOffset[1], rotatedMask);
            }
            case GroupLayer group -> {
                List<Layer> children = new ArrayList<>(group.childCount());
                for (Layer child : group.children()) {
                    children.add(transformOrthoLayer(child, oldW, oldH, op));
                }
                yield copyGroupWith(group, rotatedMask, children);
            }
        };
    }

    public static DocumentStateEdit flatten(Document doc, PixelImage flattenedComposite) {
        Objects.requireNonNull(doc, "doc");
        Objects.requireNonNull(flattenedComposite, "flattenedComposite");
        if (flattenedComposite.width() != doc.width() || flattenedComposite.height() != doc.height()) {
            throw new IllegalArgumentException(
                    "Flattened composite "
                            + flattenedComposite.width()
                            + "x"
                            + flattenedComposite.height()
                            + " does not match document "
                            + doc.width()
                            + "x"
                            + doc.height());
        }
        RasterLayer background = new RasterLayer("Background", flattenedComposite.copy(), 0, 0);
        return replaceDocumentState(
                "Flatten Image",
                doc,
                doc.width(),
                doc.height(),
                List.of(background),
                background.id(),
                doc.selection());
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public void redo(Document doc) {
        applyState(doc, afterWidth, afterHeight, afterLayers, afterActiveId, afterSelection);
    }

    @Override
    public void undo(Document doc) {
        applyState(doc, beforeWidth, beforeHeight, beforeLayers, beforeActiveId, beforeSelection);
    }

    @Override
    public long memoryBytes() {
        return memoryBytes;
    }

    private void applyState(
            Document doc,
            int targetW,
            int targetH,
            List<Layer> targetLayers,
            UUID targetActiveId,
            Selection targetSelection) {
        Objects.requireNonNull(doc, "doc");
        boolean sizeChanged = doc.width() != targetW || doc.height() != targetH;
        boolean selectionChanged = !Objects.equals(doc.selection(), targetSelection);

        doc.setSize(targetW, targetH);
        doc.setLayers(deepCopyLayers(targetLayers));
        doc.setActiveLayerId(targetActiveId);
        doc.setSelection(targetSelection);
        doc.notifyChanged(null, Document.ChangeKind.STRUCTURE);
        if (selectionChanged || sizeChanged) {
            doc.notifyChanged(null, Document.ChangeKind.SELECTION);
        }
    }

    private static RasterLayer copyRasterWith(
            RasterLayer source, PixelImage pixels, int offsetX, int offsetY, Mask mask) {
        RasterLayer copy = new RasterLayer(
                source.id(),
                source.name(),
                source.visible(),
                source.locked(),
                source.opacity(),
                source.blendMode(),
                source.clipped(),
                mask,
                source.maskEnabled(),
                pixels,
                offsetX,
                offsetY);
        copy.setStyle(source.style());
        return copy;
    }

    private static Mask translateAndClipMask(Mask mask, int dx, int dy, int newW, int newH) {
        if (mask == null) {
            return null;
        }
        Mask out = new Mask(newW, newH);
        Rect overlap = mask.bounds().translate(dx, dy).intersect(new Rect(0, 0, newW, newH));
        if (overlap.isEmpty()) {
            return out;
        }
        byte[] src = mask.data();
        byte[] dst = out.data();
        int srcW = mask.width();
        int copyW = overlap.width();
        int dstStartX = overlap.x();
        int srcStartX = dstStartX - dx;
        for (int row = 0; row < overlap.height(); row++) {
            int dstY = overlap.y() + row;
            int srcY = dstY - dy;
            System.arraycopy(src, srcY * srcW + srcStartX, dst, dstY * newW + dstStartX, copyW);
        }
        return out;
    }

    private static List<Layer> deepCopyLayers(List<Layer> layers) {
        List<Layer> copy = new ArrayList<>(layers.size());
        for (Layer layer : layers) {
            copy.add(Objects.requireNonNull(layer, "layer").copy());
        }
        return copy;
    }

    private static AdjustmentLayer copyAdjustmentWith(AdjustmentLayer source, Mask mask) {
        return new AdjustmentLayer(
                source.id(),
                source.name(),
                source.visible(),
                source.locked(),
                source.opacity(),
                source.blendMode(),
                source.clipped(),
                mask,
                source.maskEnabled(),
                source.adjustment(),
                source.parameters());
    }

    private static TextLayer copyTextWith(
            TextLayer source, PixelImage raster, int offsetX, int offsetY, Mask mask) {
        TextLayer copy = new TextLayer(
                source.id(),
                source.name(),
                source.visible(),
                source.locked(),
                source.opacity(),
                source.blendMode(),
                source.clipped(),
                mask,
                source.maskEnabled(),
                source.spec(),
                raster,
                offsetX,
                offsetY);
        copy.setStyle(source.style());
        return copy;
    }

    private static GroupLayer copyGroupWith(GroupLayer source, Mask mask, List<Layer> children) {
        return new GroupLayer(
                source.id(),
                source.name(),
                source.visible(),
                source.locked(),
                source.opacity(),
                source.blendMode(),
                source.clipped(),
                mask,
                source.maskEnabled(),
                children,
                source.expanded());
    }

    private static long layerMemoryBytes(Layer layer) {
        long bytes = 64L;
        switch (layer) {
            case RasterLayer raster ->
                    bytes += (long) raster.pixels().width() * raster.pixels().height() * 4L;
            case TextLayer textLayer ->
                    bytes += (long) textLayer.cachedRaster().width() * textLayer.cachedRaster().height() * 4L;
            case AdjustmentLayer adj -> bytes += 128L;
            case GroupLayer group -> {
                for (Layer child : group.children()) {
                    bytes += layerMemoryBytes(child);
                }
            }
        }
        Mask mask = layer.mask();
        if (mask != null) {
            bytes += (long) mask.width() * mask.height();
        }
        return bytes;
    }

    private static long stateMemoryBytes(List<Layer> layers, Selection selection) {
        long bytes = 0L;
        for (Layer layer : layers) {
            bytes += layerMemoryBytes(layer);
        }
        if (selection != null) {
            bytes += (long) selection.width() * selection.height();
        }
        return bytes;
    }
}
