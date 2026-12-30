package com.photonest.engine;

import com.photonest.core.Adjustment;
import com.photonest.core.BlendMode;
import com.photonest.engine.CompositePlan.AdjustmentNode;
import com.photonest.engine.CompositePlan.ClipGroupNode;
import com.photonest.engine.CompositePlan.GroupNode;
import com.photonest.engine.CompositePlan.MaskSlice;
import com.photonest.engine.CompositePlan.PlanNode;
import com.photonest.engine.CompositePlan.RasterNode;
import com.photonest.engine.CompositePlan.SingleNode;
import java.util.Arrays;
import java.util.List;

/**
 * Row-by-row evaluator for a compiled {@link CompositePlan}. Operates strictly on straight ARGB
 * pixels using depth-indexed row scratch buffers so parallel worker threads share no mutable state.
 */
final class CompositeRenderer {

    private CompositeRenderer() {}

    static void renderRow(
            CompositePlan plan, int docY, int[] dst, int dstRowBase, int[][] scratch) {
        int clipW = plan.docClip().width();
        Arrays.fill(dst, dstRowBase, dstRowBase + clipW, 0);
        renderNodes(plan.nodes(), clipW, docY, dst, dstRowBase, scratch, 0);
    }

    private static void renderNodes(
            List<PlanNode> nodes,
            int clipW,
            int docY,
            int[] row,
            int rowBase,
            int[][] scratch,
            int depth) {
        int count = nodes.size();
        for (int i = 0; i < count; i++) {
            switch (nodes.get(i)) {
                case RasterNode raster ->
                        blendRasterOverRow(row, rowBase, docY, raster, raster.mode());
                case AdjustmentNode adj -> applyAdjustmentOverRow(row, rowBase, clipW, docY, adj);
                case GroupNode group ->
                        renderGroupOverRow(row, rowBase, clipW, docY, group, scratch, depth);
                case ClipGroupNode clipGroup ->
                        renderClipGroupOverRow(row, rowBase, clipW, docY, clipGroup, scratch, depth);
            }
        }
    }

    private static void blendRasterOverRow(
            int[] row, int rowBase, int docY, RasterNode raster, BlendMode mode) {
        if (docY < raster.yStart() || docY >= raster.yEnd()) {
            return;
        }
        int srcY = (int) ((long) docY - raster.layerOffsetY());
        int dstIdx = rowBase + raster.colStart();
        int srcIdx = srcY * raster.layerWidth() + raster.srcStartX();
        int count = raster.count();
        int[] srcPixels = raster.pixels();
        double opacity = raster.opacity();
        byte[] maskData = raster.maskData();

        if (maskData == null) {
            for (int i = 0; i < count; i++, dstIdx++, srcIdx++) {
                int srcArgb = srcPixels[srcIdx];
                if ((srcArgb >>> 24) != 0) {
                    row[dstIdx] = Blend.blendOver(row[dstIdx], srcArgb, mode, opacity);
                }
            }
        } else {
            int maskIdx = docY * raster.maskWidth() + raster.maskStartX();
            for (int i = 0; i < count; i++, dstIdx++, srcIdx++, maskIdx++) {
                int cov = maskData[maskIdx] & 0xFF;
                if (cov != 0) {
                    int srcArgb = srcPixels[srcIdx];
                    if ((srcArgb >>> 24) != 0) {
                        row[dstIdx] = Blend.blendOver(row[dstIdx], srcArgb, mode, opacity, cov);
                    }
                }
            }
        }
    }

    private static void applyAdjustmentOverRow(
            int[] row, int rowBase, int clipW, int docY, AdjustmentNode adj) {
        Adjustment adjustment = adj.adjustment();
        BlendMode mode = adj.mode();
        double opacity = adj.opacity();
        MaskSlice mask = adj.mask();

        if (mask == null) {
            boolean opaqueNormal = mode == BlendMode.NORMAL && opacity == 1.0;
            for (int i = 0; i < clipW; i++) {
                int idx = rowBase + i;
                int acc = row[idx];
                if ((acc >>> 24) != 0) {
                    row[idx] = adjustPixel(acc, adjustment, mode, opacity, 255, opaqueNormal);
                }
            }
        } else {
            if (docY < mask.yStart() || docY >= mask.yEnd()) {
                return;
            }
            byte[] maskData = mask.data();
            int maskIdx = docY * mask.width() + mask.docStartX();
            int dstIdx = rowBase + mask.colStart();
            int count = mask.count();
            boolean opaqueNormal = mode == BlendMode.NORMAL && opacity == 1.0;
            for (int i = 0; i < count; i++, dstIdx++, maskIdx++) {
                int cov = maskData[maskIdx] & 0xFF;
                if (cov == 0) {
                    continue;
                }
                int acc = row[dstIdx];
                if ((acc >>> 24) != 0) {
                    row[dstIdx] = adjustPixel(
                            acc, adjustment, mode, opacity, cov, opaqueNormal && cov == 255);
                }
            }
        }
    }

    private static int adjustPixel(
            int accArgb,
            Adjustment adjustment,
            BlendMode mode,
            double opacity,
            int cov,
            boolean directReplaceRgb) {
        int adjusted = adjustment.applyPixel(accArgb);
        if (directReplaceRgb) {
            return (accArgb & 0xFF000000) | (adjusted & 0x00FFFFFF);
        }
        int blendedRgb = Blend.blendOver(
                0xFF000000 | (accArgb & 0x00FFFFFF),
                0xFF000000 | (adjusted & 0x00FFFFFF),
                mode,
                opacity,
                cov);
        return (accArgb & 0xFF000000) | (blendedRgb & 0x00FFFFFF);
    }

    private static void renderGroupOverRow(
            int[] row,
            int rowBase,
            int clipW,
            int docY,
            GroupNode group,
            int[][] scratch,
            int depth) {
        MaskSlice mask = group.mask();
        if (mask != null && (docY < mask.yStart() || docY >= mask.yEnd())) {
            return;
        }
        int[] groupBuf = scratch[depth];
        Arrays.fill(groupBuf, 0, clipW, 0);
        renderNodes(group.children(), clipW, docY, groupBuf, 0, scratch, depth + 1);
        blendBufferOverRow(row, rowBase, clipW, docY, groupBuf, group.mode(), group.opacity(), mask);
    }

    private static void renderClipGroupOverRow(
            int[] row,
            int rowBase,
            int clipW,
            int docY,
            ClipGroupNode clipGroup,
            int[][] scratch,
            int depth) {
        int[] clipBuf = scratch[depth];
        BlendMode baseMode;
        switch (clipGroup.base()) {
            case RasterNode raster -> {
                if (docY < raster.yStart() || docY >= raster.yEnd()) {
                    return;
                }
                baseMode = raster.mode();
                Arrays.fill(clipBuf, 0, clipW, 0);
                blendRasterOverRow(clipBuf, 0, docY, raster, BlendMode.NORMAL);
            }
            case GroupNode group -> {
                MaskSlice baseMask = group.mask();
                if (baseMask != null && (docY < baseMask.yStart() || docY >= baseMask.yEnd())) {
                    return;
                }
                baseMode = group.mode();
                int[] groupBuf = scratch[depth + 1];
                Arrays.fill(groupBuf, 0, clipW, 0);
                renderNodes(group.children(), clipW, docY, groupBuf, 0, scratch, depth + 2);
                Arrays.fill(clipBuf, 0, clipW, 0);
                blendBufferOverRow(
                        clipBuf, 0, clipW, docY, groupBuf, BlendMode.NORMAL, group.opacity(), baseMask);
            }
            case AdjustmentNode adj -> {
                return;
            }
        }

        if (!hasAnyNonZeroAlpha(clipBuf, clipW)) {
            return;
        }

        List<SingleNode> clippedNodes = clipGroup.clipped();
        int clippedCount = clippedNodes.size();
        for (int i = 0; i < clippedCount; i++) {
            switch (clippedNodes.get(i)) {
                case RasterNode raster -> blendClippedRasterOverClipBuf(clipBuf, docY, raster);
                case AdjustmentNode adj -> applyAdjustmentOverRow(clipBuf, 0, clipW, docY, adj);
                case GroupNode group ->
                        blendClippedGroupOverClipBuf(
                                clipBuf, clipW, docY, group, scratch, depth + 1);
            }
        }

        blendBufferOverRow(row, rowBase, clipW, docY, clipBuf, baseMode, 1.0, null);
    }

    private static void blendClippedRasterOverClipBuf(
            int[] clipBuf, int docY, RasterNode raster) {
        if (docY < raster.yStart() || docY >= raster.yEnd()) {
            return;
        }
        int srcY = (int) ((long) docY - raster.layerOffsetY());
        int dstIdx = raster.colStart();
        int srcIdx = srcY * raster.layerWidth() + raster.srcStartX();
        int count = raster.count();
        int[] srcPixels = raster.pixels();
        BlendMode mode = raster.mode();
        double opacity = raster.opacity();
        byte[] maskData = raster.maskData();

        if (maskData == null) {
            for (int i = 0; i < count; i++, dstIdx++, srcIdx++) {
                int basePixel = clipBuf[dstIdx];
                if ((basePixel >>> 24) == 0) {
                    continue;
                }
                int srcArgb = srcPixels[srcIdx];
                if ((srcArgb >>> 24) != 0) {
                    clipBuf[dstIdx] = blendClippedPixel(basePixel, srcArgb, mode, opacity, 255);
                }
            }
        } else {
            int maskIdx = docY * raster.maskWidth() + raster.maskStartX();
            for (int i = 0; i < count; i++, dstIdx++, srcIdx++, maskIdx++) {
                int basePixel = clipBuf[dstIdx];
                if ((basePixel >>> 24) == 0) {
                    continue;
                }
                int cov = maskData[maskIdx] & 0xFF;
                if (cov != 0) {
                    int srcArgb = srcPixels[srcIdx];
                    if ((srcArgb >>> 24) != 0) {
                        clipBuf[dstIdx] = blendClippedPixel(basePixel, srcArgb, mode, opacity, cov);
                    }
                }
            }
        }
    }

    private static void blendClippedGroupOverClipBuf(
            int[] clipBuf, int clipW, int docY, GroupNode group, int[][] scratch, int depth) {
        MaskSlice mask = group.mask();
        if (mask != null && (docY < mask.yStart() || docY >= mask.yEnd())) {
            return;
        }
        int[] groupBuf = scratch[depth];
        Arrays.fill(groupBuf, 0, clipW, 0);
        renderNodes(group.children(), clipW, docY, groupBuf, 0, scratch, depth + 1);

        BlendMode mode = group.mode();
        double opacity = group.opacity();
        if (mask == null) {
            for (int i = 0; i < clipW; i++) {
                int basePixel = clipBuf[i];
                if ((basePixel >>> 24) == 0) {
                    continue;
                }
                int srcArgb = groupBuf[i];
                if ((srcArgb >>> 24) != 0) {
                    clipBuf[i] = blendClippedPixel(basePixel, srcArgb, mode, opacity, 255);
                }
            }
        } else {
            byte[] maskData = mask.data();
            int maskIdx = docY * mask.width() + mask.docStartX();
            int col = mask.colStart();
            int count = mask.count();
            for (int i = 0; i < count; i++, col++, maskIdx++) {
                int basePixel = clipBuf[col];
                if ((basePixel >>> 24) == 0) {
                    continue;
                }
                int cov = maskData[maskIdx] & 0xFF;
                if (cov != 0) {
                    int srcArgb = groupBuf[col];
                    if ((srcArgb >>> 24) != 0) {
                        clipBuf[col] = blendClippedPixel(basePixel, srcArgb, mode, opacity, cov);
                    }
                }
            }
        }
    }

    private static int blendClippedPixel(
            int basePixel, int srcArgb, BlendMode mode, double opacity, int cov) {
        int blendedRgb = Blend.blendOver(
                0xFF000000 | (basePixel & 0x00FFFFFF), srcArgb, mode, opacity, cov);
        return (basePixel & 0xFF000000) | (blendedRgb & 0x00FFFFFF);
    }

    private static void blendBufferOverRow(
            int[] row,
            int rowBase,
            int clipW,
            int docY,
            int[] srcBuf,
            BlendMode mode,
            double opacity,
            MaskSlice mask) {
        if (mask == null) {
            for (int i = 0; i < clipW; i++) {
                int srcArgb = srcBuf[i];
                if ((srcArgb >>> 24) != 0) {
                    int dstIdx = rowBase + i;
                    row[dstIdx] = Blend.blendOver(row[dstIdx], srcArgb, mode, opacity);
                }
            }
        } else {
            if (docY < mask.yStart() || docY >= mask.yEnd()) {
                return;
            }
            byte[] maskData = mask.data();
            int maskIdx = docY * mask.width() + mask.docStartX();
            int col = mask.colStart();
            int dstIdx = rowBase + col;
            int count = mask.count();
            for (int i = 0; i < count; i++, col++, dstIdx++, maskIdx++) {
                int cov = maskData[maskIdx] & 0xFF;
                if (cov != 0) {
                    int srcArgb = srcBuf[col];
                    if ((srcArgb >>> 24) != 0) {
                        row[dstIdx] = Blend.blendOver(row[dstIdx], srcArgb, mode, opacity, cov);
                    }
                }
            }
        }
    }

    private static boolean hasAnyNonZeroAlpha(int[] buf, int count) {
        for (int i = 0; i < count; i++) {
            if ((buf[i] >>> 24) != 0) {
                return true;
            }
        }
        return false;
    }
}
