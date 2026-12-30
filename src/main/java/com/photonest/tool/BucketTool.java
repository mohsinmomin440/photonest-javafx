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
import com.photonest.history.MaskEdit;
import com.photonest.history.PixelPatchEdit;
import com.photonest.selection.FloodFill;
import java.util.Objects;

/**
 * Interactive paint bucket fill tool ({@code id = "bucket"}). Uses {@link FloodFill} in document
 * coordinates, blends {@link ToolContext#foregroundArgb()} through optional feathered selections,
 * enlarges smaller layers atomically if needed, and pushes one {@link PixelPatchEdit} via history.
 */
public final class BucketTool implements Tool {

    public static final String ID = "bucket";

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

        if (c.editingLayerMask()) {
            Layer layer = StrokeEngine.validateMaskTarget(c);
            if (layer == null) {
                return;
            }
            fillLayerMask(e, c, layer);
            return;
        }

        RasterLayer layer = StrokeEngine.validatePaintTarget(
                c,
                "Cannot fill a non-raster layer.",
                "Cannot fill a hidden layer.",
                "Cannot fill a locked layer.");
        if (layer == null) {
            return;
        }

        Document doc = c.document();
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            c.reportStatus("Click inside the image to fill.");
            return;
        }
        int seedX = (int) Math.floor(e.x());
        int seedY = (int) Math.floor(e.y());
        if (!doc.bounds().contains(seedX, seedY)) {
            c.reportStatus("Click inside the image to fill.");
            return;
        }

        Selection selection = doc.selection();
        if (selection != null && selection.coverage(seedX, seedY) == 0) {
            c.reportStatus("Click inside the selection to fill.");
            return;
        }

        int tolerance = c.options() != null ? c.options().tolerance() : ToolOptions.DEFAULT_TOLERANCE;
        boolean contiguous = c.options() == null || c.options().contiguous();
        int fillArgb = c.foregroundArgb();

        Rect docBounds = doc.bounds();
        Rect layerBounds = layer.bounds();
        PixelImage docAlignedSource = buildDocAlignedImage(docBounds, layerBounds, layer);
        Mask fillMask = FloodFill.fillMask(
                docAlignedSource, seedX, seedY, tolerance, contiguous, selection);

        Rect scanRect = selection == null ? docBounds : selection.bounds().intersect(docBounds);
        if (scanRect.isEmpty()) {
            return;
        }

        int docW = docBounds.width();
        byte[] maskData = fillMask.data();
        int[] srcData = docAlignedSource.data();

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        boolean needsEnlargement = false;

        for (int docY = scanRect.y(); docY < scanRect.bottom(); docY++) {
            int rowBase = docY * docW;
            for (int docX = scanRect.x(); docX < scanRect.right(); docX++) {
                int idx = rowBase + docX;
                if (maskData[idx] == 0) {
                    continue;
                }
                int orig = srcData[idx];
                int selCov = selection == null ? 255 : selection.coverage(docX, docY);
                int filled = Blend.blendOver(orig, fillArgb, BlendMode.NORMAL, 1.0, selCov);
                if (filled != orig) {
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
                    if (!needsEnlargement && !layerBounds.contains(docX, docY)) {
                        needsEnlargement = true;
                    }
                }
            }
        }

        if (maxX < minX) {
            c.reportStatus("No pixels changed.");
            return;
        }

        Rect changedDocRect = new Rect(minX, minY, maxX - minX + 1, maxY - minY + 1);
        PixelPatchEdit edit = buildFillEdit(
                docBounds, layerBounds, layer, changedDocRect, srcData, maskData, docW, selection, fillArgb, needsEnlargement);
        c.history().execute(edit);
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {}

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {}

    private static PixelImage buildDocAlignedImage(Rect docBounds, Rect layerBounds, RasterLayer layer) {
        if (layerBounds.equals(docBounds)) {
            return layer.pixels();
        }
        PixelImage aligned = new PixelImage(docBounds.width(), docBounds.height());
        aligned.writeRegion(layer.pixels(), layer.offsetX(), layer.offsetY());
        return aligned;
    }

    private static PixelPatchEdit buildFillEdit(
            Rect docBounds,
            Rect layerBounds,
            RasterLayer layer,
            Rect changedDocRect,
            int[] docOrigData,
            byte[] maskData,
            int docW,
            Selection selection,
            int fillArgb,
            boolean needsEnlargement) {
        int patchW = changedDocRect.width();
        int patchH = changedDocRect.height();
        PixelImage afterPatch = new PixelImage(patchW, patchH);
        int[] afterData = afterPatch.data();

        for (int row = 0; row < patchH; row++) {
            int docY = changedDocRect.y() + row;
            int docRow = docY * docW;
            int patchRow = row * patchW;
            for (int col = 0; col < patchW; col++) {
                int docX = changedDocRect.x() + col;
                int docIdx = docRow + docX;
                int orig = docOrigData[docIdx];
                if (maskData[docIdx] != 0) {
                    int selCov = selection == null ? 255 : selection.coverage(docX, docY);
                    afterData[patchRow + col] = Blend.blendOver(orig, fillArgb, BlendMode.NORMAL, 1.0, selCov);
                } else {
                    afterData[patchRow + col] = orig;
                }
            }
        }

        if (needsEnlargement) {
            Rect newBounds = docBounds.union(layerBounds);
            Rect newLayerRegion = changedDocRect.translate(-newBounds.x(), -newBounds.y());
            return PixelPatchEdit.withLayerEnlargement(
                    "Bucket Fill",
                    layer.id(),
                    layer.offsetX(),
                    layer.offsetY(),
                    layer.pixels(),
                    newBounds.x(),
                    newBounds.y(),
                    newBounds.width(),
                    newBounds.height(),
                    newLayerRegion,
                    afterPatch);
        }

        Rect layerRegion = changedDocRect.translate(-layer.offsetX(), -layer.offsetY());
        PixelImage beforePatch = layer.pixels().copyRegion(layerRegion);
        return new PixelPatchEdit("Bucket Fill", layer.id(), layerRegion, beforePatch, afterPatch);
    }

    private static void fillLayerMask(ToolEvent e, ToolContext c, Layer layer) {
        Document doc = c.document();
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            c.reportStatus("Click inside the image to fill.");
            return;
        }
        int seedX = (int) Math.floor(e.x());
        int seedY = (int) Math.floor(e.y());
        Rect docBounds = doc.bounds();
        if (!docBounds.contains(seedX, seedY)) {
            c.reportStatus("Click inside the image to fill.");
            return;
        }

        Selection selection = doc.selection();
        if (selection != null && selection.coverage(seedX, seedY) == 0) {
            c.reportStatus("Click inside the selection to fill.");
            return;
        }

        int tolerance = c.options() != null ? c.options().tolerance() : ToolOptions.DEFAULT_TOLERANCE;
        boolean contiguous = c.options() == null || c.options().contiguous();
        int targetLum = StrokeEngine.luminanceRec709(c.foregroundArgb());

        Mask layerMask = layer.mask();
        int docW = docBounds.width();
        int docH = docBounds.height();
        PixelImage maskAsImage = new PixelImage(docW, docH);
        byte[] layerMaskData = layerMask.data();
        int[] imgData = maskAsImage.data();
        for (int i = 0; i < imgData.length; i++) {
            int v = layerMaskData[i] & 0xFF;
            imgData[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
        }

        Mask fillMask = FloodFill.fillMask(maskAsImage, seedX, seedY, tolerance, contiguous, selection);
        Rect scanRect = selection == null ? docBounds : selection.bounds().intersect(docBounds);
        if (scanRect.isEmpty()) {
            return;
        }

        byte[] fillMaskData = fillMask.data();
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;

        for (int docY = scanRect.y(); docY < scanRect.bottom(); docY++) {
            int rowBase = docY * docW;
            for (int docX = scanRect.x(); docX < scanRect.right(); docX++) {
                int idx = rowBase + docX;
                if (fillMaskData[idx] == 0) {
                    continue;
                }
                int orig = layerMaskData[idx] & 0xFF;
                int selCov = selection == null ? 255 : selection.coverage(docX, docY);
                int filled = blendMaskByte(orig, targetLum, selCov);
                if (filled != orig) {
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

        if (maxX < minX) {
            c.reportStatus("No pixels changed.");
            return;
        }

        Rect changedDocRect = new Rect(minX, minY, maxX - minX + 1, maxY - minY + 1);
        int patchW = changedDocRect.width();
        int patchH = changedDocRect.height();
        Mask beforePatch = new Mask(patchW, patchH);
        Mask afterPatch = new Mask(patchW, patchH);
        byte[] beforeData = beforePatch.data();
        byte[] afterData = afterPatch.data();

        for (int row = 0; row < patchH; row++) {
            int docY = changedDocRect.y() + row;
            int docRow = docY * docW;
            int patchRow = row * patchW;
            for (int col = 0; col < patchW; col++) {
                int docX = changedDocRect.x() + col;
                int docIdx = docRow + docX;
                int orig = layerMaskData[docIdx] & 0xFF;
                beforeData[patchRow + col] = (byte) orig;
                if (fillMaskData[docIdx] != 0) {
                    int selCov = selection == null ? 255 : selection.coverage(docX, docY);
                    afterData[patchRow + col] = (byte) blendMaskByte(orig, targetLum, selCov);
                } else {
                    afterData[patchRow + col] = (byte) orig;
                }
            }
        }

        c.history().execute(MaskEdit.patch("Mask Fill", layer.id(), changedDocRect, beforePatch, afterPatch));
    }

    private static int blendMaskByte(int orig, int targetLum, int selCov) {
        if (selCov == 255) {
            return targetLum;
        }
        if (selCov == 0) {
            return orig;
        }
        double strength = selCov / 255.0;
        return Math.clamp(Math.round(orig * (1.0 - strength) + targetLum * strength), 0, 255);
    }
}
