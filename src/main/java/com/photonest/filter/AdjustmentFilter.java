package com.photonest.filter;

import com.photonest.core.Adjustment;
import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import java.util.Objects;
import java.util.stream.IntStream;

/**
 * Colour adjustment filter whose output for each pixel depends solely on that pixel's own ARGB
 * value, enabling direct reuse in both non-destructive {@code AdjustmentLayer} compositing and
 * destructive raster filtering.
 */
public interface AdjustmentFilter<P> extends Filter<P> {

    int PARALLEL_AREA_THRESHOLD = 4096;
    int PARALLEL_HEIGHT_THRESHOLD = 16;

    Adjustment createAdjustment(P params);

    @Override
    default PixelImage apply(PixelImage src, P params, CancelToken token) {
        Objects.requireNonNull(src, "src");
        Objects.requireNonNull(params, "params");
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();

        Adjustment adjustment = Objects.requireNonNull(createAdjustment(params), "adjustment");
        int w = src.width();
        int h = src.height();
        int[] srcData = src.data();
        PixelImage out = new PixelImage(w, h);
        int[] dstData = out.data();

        long area = (long) w * h;
        if (area >= PARALLEL_AREA_THRESHOLD && h >= PARALLEL_HEIGHT_THRESHOLD) {
            IntStream.range(0, h)
                    .parallel()
                    .forEach(y -> {
                        effectiveToken.throwIfCancelled();
                        int rowBase = y * w;
                        for (int x = 0; x < w; x++) {
                            dstData[rowBase + x] = adjustment.applyPixel(srcData[rowBase + x]);
                        }
                    });
        } else {
            for (int y = 0; y < h; y++) {
                effectiveToken.throwIfCancelled();
                int rowBase = y * w;
                for (int x = 0; x < w; x++) {
                    dstData[rowBase + x] = adjustment.applyPixel(srcData[rowBase + x]);
                }
            }
        }
        return out;
    }
}
