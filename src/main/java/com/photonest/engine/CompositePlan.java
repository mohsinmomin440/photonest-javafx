package com.photonest.engine;

import com.photonest.core.Adjustment;
import com.photonest.core.AdjustmentLayer;
import com.photonest.core.BlendMode;
import com.photonest.core.GroupLayer;
import com.photonest.core.Layer;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.TextLayer;
import java.util.ArrayList;
import java.util.List;

/**
 * Immutable per-region render plan compiled from a layer tree for a clipped document rectangle.
 * Resolves clipping chains, visibility, opacity, layer bounds, and mask intersections up front
 * so row execution has zero tree traversal or per-pixel bounds checks.
 */
final class CompositePlan {

    sealed interface PlanNode permits SingleNode, ClipGroupNode {
        int scratchDepth();
    }

    sealed interface SingleNode extends PlanNode permits RasterNode, AdjustmentNode, GroupNode {}

    record MaskSlice(
            byte[] data, int width, int yStart, int yEnd, int colStart, int count, int docStartX) {}

    record RasterNode(
            int[] pixels,
            int layerWidth,
            int layerOffsetX,
            int layerOffsetY,
            BlendMode mode,
            double opacity,
            byte[] maskData,
            int maskWidth,
            int yStart,
            int yEnd,
            int colStart,
            int count,
            int srcStartX,
            int maskStartX)
            implements SingleNode {
        @Override
        public int scratchDepth() {
            return 0;
        }
    }

    record AdjustmentNode(Adjustment adjustment, BlendMode mode, double opacity, MaskSlice mask)
            implements SingleNode {
        @Override
        public int scratchDepth() {
            return 0;
        }
    }

    record GroupNode(
            List<PlanNode> children, BlendMode mode, double opacity, MaskSlice mask, int scratchDepth)
            implements SingleNode {}

    record ClipGroupNode(SingleNode base, List<SingleNode> clipped, int scratchDepth)
            implements PlanNode {}

    private record CompiledList(List<PlanNode> nodes, int maxDepth) {}

    private final Rect docClip;
    private final List<PlanNode> nodes;
    private final int maxDepth;

    private CompositePlan(Rect docClip, List<PlanNode> nodes, int maxDepth) {
        this.docClip = docClip;
        this.nodes = nodes;
        this.maxDepth = maxDepth;
    }

    static CompositePlan compile(List<Layer> layers, Rect docClip) {
        CompiledList compiled = compileNodes(layers, docClip);
        return new CompositePlan(docClip, compiled.nodes(), compiled.maxDepth());
    }

    Rect docClip() {
        return docClip;
    }

    List<PlanNode> nodes() {
        return nodes;
    }

    int maxDepth() {
        return maxDepth;
    }

    boolean isEmpty() {
        return nodes.isEmpty();
    }

    private static CompiledList compileNodes(List<Layer> layers, Rect docClip) {
        int size = layers.size();
        List<PlanNode> nodes = new ArrayList<>(size);
        int maxDepth = 0;
        int i = 0;
        while (i < size) {
            Layer current = layers.get(i);
            if (current.clipped()) {
                // Orphaned leading clipped layers have no unclipped base below: contribute 0.
                i++;
                continue;
            }
            int end = i + 1;
            while (end < size && layers.get(end).clipped()) {
                end++;
            }
            PlanNode compiled = end == i + 1
                    ? compileStandalone(current, docClip)
                    : compileClipChain(current, layers, i + 1, end, docClip);
            if (compiled != null) {
                nodes.add(compiled);
                maxDepth = Math.max(maxDepth, compiled.scratchDepth());
            }
            i = end;
        }
        return new CompiledList(List.copyOf(nodes), maxDepth);
    }

    private static PlanNode compileClipChain(
            Layer baseLayer, List<Layer> layers, int clippedStart, int clippedEnd, Rect docClip) {
        if (!baseLayer.visible() || baseLayer.opacity() <= 0.0) {
            return null;
        }
        if (baseLayer instanceof AdjustmentLayer adj) {
            // An adjustment layer has no pixel silhouette of its own; clipped followers see alpha 0.
            return compileAdjustment(adj, docClip);
        }
        SingleNode baseNode = compileStandalone(baseLayer, docClip);
        if (baseNode == null) {
            return null;
        }
        List<SingleNode> clippedNodes = new ArrayList<>(clippedEnd - clippedStart);
        int maxClippedDepth = 0;
        for (int j = clippedStart; j < clippedEnd; j++) {
            SingleNode clippedNode = compileStandalone(layers.get(j), docClip);
            if (clippedNode != null) {
                clippedNodes.add(clippedNode);
                maxClippedDepth = Math.max(maxClippedDepth, clippedNode.scratchDepth());
            }
        }
        if (clippedNodes.isEmpty()) {
            return baseNode;
        }
        int depth = 1 + Math.max(baseNode.scratchDepth(), maxClippedDepth);
        return new ClipGroupNode(baseNode, List.copyOf(clippedNodes), depth);
    }

    private static SingleNode compileStandalone(Layer layer, Rect docClip) {
        if (!layer.visible() || layer.opacity() <= 0.0) {
            return null;
        }
        return switch (layer) {
            case RasterLayer raster -> compilePixelBacked(
                    raster, raster.pixels(), raster.offsetX(), raster.offsetY(), raster.bounds(), docClip);
            case TextLayer textLayer -> compilePixelBacked(
                    textLayer, textLayer.cachedRaster(), textLayer.offsetX(), textLayer.offsetY(), textLayer.bounds(), docClip);
            case AdjustmentLayer adj -> compileAdjustment(adj, docClip);
            case GroupLayer group -> compileGroup(group, docClip);
        };
    }

    private static RasterNode compilePixelBacked(
            Layer layer, PixelImage pixels, int offsetX, int offsetY, Rect bounds, Rect docClip) {
        if (layer.style().isActive()) {
            LayerStyleRenderer.StyledBitmap styled = LayerStyleRenderer.render(
                    pixels, offsetX, offsetY, layer.style(), docClip);
            pixels = styled.pixels();
            offsetX = styled.offsetX();
            offsetY = styled.offsetY();
            bounds = styled.bounds();
        }
        Rect clipped = bounds.intersect(docClip);
        if (clipped.isEmpty()) {
            return null;
        }
        Mask mask = layer.maskEnabled() ? layer.mask() : null;
        byte[] maskData = null;
        int maskWidth = 0;
        int maskStartX = 0;
        if (mask != null) {
            clipped = clipped.intersect(mask.bounds());
            if (clipped.isEmpty()) {
                return null;
            }
            maskData = mask.data();
            maskWidth = mask.width();
            maskStartX = clipped.x();
        }
        return new RasterNode(
                pixels.data(),
                pixels.width(),
                offsetX,
                offsetY,
                layer.blendMode(),
                layer.opacity(),
                maskData,
                maskWidth,
                clipped.y(),
                clipped.bottom(),
                (int) ((long) clipped.x() - docClip.x()),
                clipped.width(),
                (int) ((long) clipped.x() - offsetX),
                maskStartX);
    }

    private static AdjustmentNode compileAdjustment(AdjustmentLayer adj, Rect docClip) {
        Mask mask = adj.maskEnabled() ? adj.mask() : null;
        MaskSlice maskSlice = null;
        if (mask != null) {
            maskSlice = compileMask(mask, docClip);
            if (maskSlice == null) {
                return null;
            }
        }
        return new AdjustmentNode(adj.adjustment(), adj.blendMode(), adj.opacity(), maskSlice);
    }

    private static GroupNode compileGroup(GroupLayer group, Rect docClip) {
        Mask mask = group.maskEnabled() ? group.mask() : null;
        MaskSlice maskSlice = null;
        if (mask != null) {
            maskSlice = compileMask(mask, docClip);
            if (maskSlice == null) {
                return null;
            }
        }
        CompiledList children = compileNodes(group.children(), docClip);
        if (children.nodes().isEmpty()) {
            return null;
        }
        return new GroupNode(
                children.nodes(),
                group.blendMode(),
                group.opacity(),
                maskSlice,
                1 + children.maxDepth());
    }

    private static MaskSlice compileMask(Mask mask, Rect docClip) {
        Rect overlap = docClip.intersect(mask.bounds());
        if (overlap.isEmpty()) {
            return null;
        }
        return new MaskSlice(
                mask.data(),
                mask.width(),
                overlap.y(),
                overlap.bottom(),
                (int) ((long) overlap.x() - docClip.x()),
                overlap.width(),
                overlap.x());
    }
}
