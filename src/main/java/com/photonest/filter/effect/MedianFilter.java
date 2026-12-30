package com.photonest.filter.effect;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.filter.Filter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import com.photonest.filter.blur.BlurSupport;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Median filter using Huang's O(radius) sliding 256-bin histogram per pixel (Algorithm 8).
 *
 * <p>Tracks alpha across the full {@code (2*radius+1) x (2*radius+1)} edge-clamped window while
 * tracking R/G/B histograms exclusively over non-transparent ({@code alpha > 0}) pixels so
 * transparent {@code 0x00000000} borders do not inject dark RGB halos.
 */
public final class MedianFilter implements Filter<MedianFilter.Params> {

    public static final String ID = "filter.median";
    private static final int TARGET_STRIP_TASKS = 64;

    public record Params(int radius) {
        public Params {
            radius = Math.clamp(radius, 1, 5);
        }

        public static Params defaults() {
            return new Params(1);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.IntRange("radius", "Radius", 1, 5, 1, 1, true));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    return Map.of("radius", params.radius());
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    return new Params(BlurSupport.intParam(values, "radius", 1));
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Median";
    }

    @Override
    public Params defaults() {
        return Params.defaults();
    }

    public List<ParamSpec> paramSpecs() {
        return SPECS;
    }

    public FilterRegistry.ParamCodec<Params> codec() {
        return CODEC;
    }

    @Override
    public PixelImage apply(PixelImage src, Params params, CancelToken token) {
        Objects.requireNonNull(src, "src");
        Objects.requireNonNull(params, "params");
        CancelToken effective = BlurSupport.effectiveToken(token);
        effective.throwIfCancelled();

        int w = src.width();
        int h = src.height();
        int radius = params.radius();
        PixelImage out = new PixelImage(w, h);
        int[] srcData = src.data();
        int[] dstData = out.data();

        int stripHeight = Math.max(1, (h + TARGET_STRIP_TASKS - 1) / TARGET_STRIP_TASKS);
        int stripCount = (h + stripHeight - 1) / stripHeight;
        long area = (long) w * h;

        BlurSupport.forEachStrip(area, stripCount, 2, effective, stripIdx -> {
            int y0 = stripIdx * stripHeight;
            int y1 = Math.min(h, y0 + stripHeight);
            HistTracker histA = new HistTracker();
            HistTracker histR = new HistTracker();
            HistTracker histG = new HistTracker();
            HistTracker histB = new HistTracker();

            for (int y = y0; y < y1; y++) {
                effective.throwIfCancelled();
                histA.clear();
                histR.clear();
                histG.clear();
                histB.clear();

                for (int dy = -radius; dy <= radius; dy++) {
                    int sy = Math.clamp(y + dy, 0, h - 1);
                    int sRow = sy * w;
                    for (int dx = -radius; dx <= radius; dx++) {
                        int sx = Math.clamp(dx, 0, w - 1);
                        addPixel(srcData[sRow + sx], histA, histR, histG, histB);
                    }
                }

                int dstRow = y * w;
                dstData[dstRow] = emitPixel(histA, histR, histG, histB);

                for (int x = 1; x < w; x++) {
                    int addX = Math.min(x + radius, w - 1);
                    int subX = Math.max(x - 1 - radius, 0);
                    for (int dy = -radius; dy <= radius; dy++) {
                        int sRow = Math.clamp(y + dy, 0, h - 1) * w;
                        addPixel(srcData[sRow + addX], histA, histR, histG, histB);
                        removePixel(srcData[sRow + subX], histA, histR, histG, histB);
                    }
                    dstData[dstRow + x] = emitPixel(histA, histR, histG, histB);
                }
            }
        });
        return out;
    }

    private static void addPixel(
            int argb, HistTracker histA, HistTracker histR, HistTracker histG, HistTracker histB) {
        int a = (argb >>> 24) & 0xFF;
        histA.add(a);
        if (a > 0) {
            histR.add((argb >>> 16) & 0xFF);
            histG.add((argb >>> 8) & 0xFF);
            histB.add(argb & 0xFF);
        }
    }

    private static void removePixel(
            int argb, HistTracker histA, HistTracker histR, HistTracker histG, HistTracker histB) {
        int a = (argb >>> 24) & 0xFF;
        histA.remove(a);
        if (a > 0) {
            histR.remove((argb >>> 16) & 0xFF);
            histG.remove((argb >>> 8) & 0xFF);
            histB.remove(argb & 0xFF);
        }
    }

    private static int emitPixel(
            HistTracker histA, HistTracker histR, HistTracker histG, HistTracker histB) {
        int outA = histA.median();
        if (outA == 0) {
            return 0;
        }
        int outR = histR.median();
        int outG = histG.median();
        int outB = histB.median();
        return (outA << 24) | (outR << 16) | (outG << 8) | outB;
    }

    /** Maintains exact running count {@code lt} of entries strictly below {@code median}. */
    private static final class HistTracker {
        final int[] hist = new int[256];
        int total;
        int median;
        int lt;

        void clear() {
            Arrays.fill(hist, 0);
            total = 0;
            median = 0;
            lt = 0;
        }

        void add(int val) {
            hist[val]++;
            total++;
            if (val < median) {
                lt++;
            }
        }

        void remove(int val) {
            hist[val]--;
            total--;
            if (val < median) {
                lt--;
            }
        }

        int median() {
            int target = total >>> 1;
            while (lt > target) {
                median--;
                lt -= hist[median];
            }
            while (lt + hist[median] <= target) {
                lt += hist[median];
                median++;
            }
            return median;
        }
    }
}
