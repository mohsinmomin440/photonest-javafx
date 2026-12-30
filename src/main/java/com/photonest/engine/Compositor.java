package com.photonest.engine;

import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ForkJoinPool;
import java.util.stream.IntStream;

/**
 * Composites document layers bottom-to-top into a straight-ARGB {@link PixelImage}, supporting
 * layer masks, adjustment layers, nested isolated groups, and clipping masks. Dirty regions are
 * cleared and recomposited row-by-row; large regions run in parallel across rows on
 * {@link ForkJoinPool#commonPool()} without shared mutable state.
 */
public final class Compositor {

    private static final long PARALLEL_AREA_THRESHOLD = 4096L;
    private static final int PARALLEL_HEIGHT_THRESHOLD = 16;

    /**
     * Composites {@code doc} over {@code dirty} (or {@code doc.bounds()} if {@code dirty == null}),
     * clipped to {@code doc.bounds()}, writing straight ARGB pixels into {@code target}.
     */
    public void composite(Document doc, Rect dirty, PixelImage target) {
        Objects.requireNonNull(doc, "doc");
        Objects.requireNonNull(target, "target");
        if (target.width() != doc.width() || target.height() != doc.height()) {
            throw new IllegalArgumentException(
                    "Target dimensions "
                            + target.width()
                            + "x"
                            + target.height()
                            + " do not match document "
                            + doc.width()
                            + "x"
                            + doc.height());
        }

        Rect docBounds = doc.bounds();
        Rect docClip = dirty == null ? docBounds : dirty.intersect(docBounds);
        if (docClip.isEmpty()) {
            return;
        }

        renderRegion(doc.layers(), docClip, target.data(), target.width(), 0, 0);
    }

    /**
     * Allocates a new {@link PixelImage} matching {@code doc}'s dimensions and composites the full document.
     */
    public PixelImage compositeFull(Document doc) {
        Objects.requireNonNull(doc, "doc");
        PixelImage target = new PixelImage(doc.width(), doc.height());
        composite(doc, doc.bounds(), target);
        return target;
    }

    /**
     * Composites and returns the straight-ARGB pixel at document coordinate {@code (x, y)},
     * or {@code 0} if {@code (x, y)} lies outside {@code doc.bounds()}. Uses the exact same
     * compositing pipeline as {@link #composite} so sampled values are bit-identical.
     */
    public int samplePixel(Document doc, int x, int y) {
        Objects.requireNonNull(doc, "doc");
        if (!doc.bounds().contains(x, y)) {
            return 0;
        }
        int[] one = new int[1];
        renderRegion(doc.layers(), new Rect(x, y, 1, 1), one, 1, x, y);
        return one[0];
    }

    /**
     * Merges {@code upper} down onto {@code lower} into a new {@link RasterLayer} spanning
     * {@code lower.bounds().union(upper.bounds())} (or {@code lower.bounds()} when {@code upper}
     * is clipped to {@code lower}), baking opacity, blend mode, clipping, and active masks
     * in straight ARGB.
     */
    public static RasterLayer mergeDown(RasterLayer lower, RasterLayer upper) {
        Objects.requireNonNull(lower, "lower");
        Objects.requireNonNull(upper, "upper");

        boolean clipUpperToLower = !lower.clipped() && upper.clipped();
        boolean lowerHasPixels = hasVisibleContribution(lower);
        boolean upperHasPixels = hasVisibleContribution(upper);
        if ((!lowerHasPixels && !upperHasPixels) || (clipUpperToLower && !lowerHasPixels)) {
            return transparentMergedLayer(lower);
        }
        if (!upperHasPixels) {
            return new RasterLayer(
                    lower.id(),
                    lower.name(),
                    lower.visible(),
                    false,
                    lower.opacity(),
                    lower.blendMode(),
                    lower.clipped(),
                    lower.mask() == null ? null : lower.mask().copy(),
                    lower.maskEnabled(),
                    lower.pixels().copy(),
                    lower.offsetX(),
                    lower.offsetY());
        }
        if (!lowerHasPixels) {
            return new RasterLayer(
                    lower.id(),
                    lower.name(),
                    true,
                    false,
                    upper.opacity(),
                    upper.blendMode(),
                    lower.clipped(),
                    upper.mask() == null ? null : upper.mask().copy(),
                    upper.maskEnabled(),
                    upper.pixels().copy(),
                    upper.offsetX(),
                    upper.offsetY());
        }

        Rect mergedBounds = clipUpperToLower ? lower.bounds() : lower.bounds().union(upper.bounds());
        if (mergedBounds.isEmpty()) {
            return transparentMergedLayer(lower);
        }

        PixelImage out = new PixelImage(mergedBounds.width(), mergedBounds.height());
        int originX = mergedBounds.x();
        int originY = mergedBounds.y();

        RasterLayer lowerLayer = withBlendAndClip(lower, BlendMode.NORMAL, false);
        RasterLayer upperLayer = clipUpperToLower
                ? upper
                : withBlendAndClip(upper, upper.blendMode(), false);

        renderRegion(
                List.of(lowerLayer, upperLayer),
                mergedBounds,
                out.data(),
                out.width(),
                originX,
                originY);
        return new RasterLayer(
                lower.id(),
                lower.name(),
                true,
                false,
                1.0,
                BlendMode.NORMAL,
                lower.clipped(),
                null,
                true,
                out,
                originX,
                originY);
    }

    /** Returns {@code true} if {@code layer} is visible, has positive opacity, and has any non-zero alpha pixel under its active mask. */
    public static boolean hasVisibleContribution(RasterLayer layer) {
        Objects.requireNonNull(layer, "layer");
        if (!layer.visible() || layer.opacity() <= 0.0) {
            return false;
        }
        int[] data = layer.pixels().data();
        int w = layer.pixels().width();
        int h = layer.pixels().height();
        Mask mask = layer.maskEnabled() ? layer.mask() : null;
        if (mask == null) {
            for (int argb : data) {
                if ((argb >>> 24) != 0) {
                    return true;
                }
            }
            return false;
        }
        byte[] maskData = mask.data();
        int mw = mask.width();
        int mh = mask.height();
        int ox = layer.offsetX();
        int oy = layer.offsetY();
        for (int y = 0; y < h; y++) {
            int my = oy + y;
            if (my < 0 || my >= mh) {
                continue;
            }
            int rowBase = y * w;
            int maskRowBase = my * mw;
            for (int x = 0; x < w; x++) {
                int mx = ox + x;
                if (mx >= 0
                        && mx < mw
                        && (data[rowBase + x] >>> 24) != 0
                        && (maskData[maskRowBase + mx] & 0xFF) != 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void renderRegion(
            List<Layer> layers,
            Rect docClip,
            int[] dst,
            int dstStride,
            int originX,
            int originY) {
        CompositePlan plan = CompositePlan.compile(layers, docClip);
        int clipX = docClip.x();
        int clipY = docClip.y();
        int clipW = docClip.width();
        int clipH = docClip.height();
        int dstColOffset = (int) ((long) clipX - originX);

        long area = (long) clipW * clipH;
        boolean parallel = area >= PARALLEL_AREA_THRESHOLD && clipH >= PARALLEL_HEIGHT_THRESHOLD;

        if (plan.isEmpty()) {
            clearRegion(clipY, clipH, clipW, dstStride, originY, dstColOffset, dst, parallel);
            return;
        }

        int maxDepth = plan.maxDepth();
        if (parallel) {
            int parallelism = Math.max(1, ForkJoinPool.getCommonPoolParallelism());
            int chunkCount = Math.min(clipH, parallelism * 4);
            IntStream.range(0, chunkCount)
                    .parallel()
                    .forEach(chunk -> {
                        int yStart = clipY + (int) ((long) chunk * clipH / chunkCount);
                        int yEnd = clipY + (int) ((long) (chunk + 1) * clipH / chunkCount);
                        int[][] scratch = maxDepth > 0 ? new int[maxDepth][clipW] : null;
                        for (int docY = yStart; docY < yEnd; docY++) {
                            int rowBase = (int) ((long) docY - originY) * dstStride + dstColOffset;
                            CompositeRenderer.renderRow(plan, docY, dst, rowBase, scratch);
                        }
                    });
        } else {
            int[][] scratch = maxDepth > 0 ? new int[maxDepth][clipW] : null;
            int endY = clipY + clipH;
            for (int docY = clipY; docY < endY; docY++) {
                int rowBase = (int) ((long) docY - originY) * dstStride + dstColOffset;
                CompositeRenderer.renderRow(plan, docY, dst, rowBase, scratch);
            }
        }
    }

    private static void clearRegion(
            int clipY,
            int clipH,
            int clipW,
            int dstStride,
            int originY,
            int dstColOffset,
            int[] dst,
            boolean parallel) {
        int endY = clipY + clipH;
        if (parallel) {
            IntStream.range(clipY, endY)
                    .parallel()
                    .forEach(docY -> {
                        int rowBase = (int) ((long) docY - originY) * dstStride + dstColOffset;
                        Arrays.fill(dst, rowBase, rowBase + clipW, 0);
                    });
        } else {
            for (int docY = clipY; docY < endY; docY++) {
                int rowBase = (int) ((long) docY - originY) * dstStride + dstColOffset;
                Arrays.fill(dst, rowBase, rowBase + clipW, 0);
            }
        }
    }

    private static RasterLayer transparentMergedLayer(RasterLayer lower) {
        return new RasterLayer(
                lower.id(),
                lower.name(),
                true,
                false,
                1.0,
                BlendMode.NORMAL,
                lower.clipped(),
                null,
                true,
                new PixelImage(1, 1),
                0,
                0);
    }

    private static RasterLayer withBlendAndClip(
            RasterLayer source, BlendMode blendMode, boolean clipped) {
        return new RasterLayer(
                source.id(),
                source.name(),
                source.visible(),
                source.locked(),
                source.opacity(),
                blendMode,
                clipped,
                source.mask(),
                source.maskEnabled(),
                source.pixels(),
                source.offsetX(),
                source.offsetY());
    }
}
