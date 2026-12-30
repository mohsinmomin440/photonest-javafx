package com.photonest.filter.effect;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.filter.Filter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Oil paint effect using local intensity-bucket mode averaging (radius 1..10, intensity levels 4..48).
 * Preserves transparent pixels and respects {@link CancelToken}.
 */
public final class OilPaintFilter implements Filter<OilPaintFilter.Params> {

    public static final String ID = "filter.oil_paint";

    public record Params(int radius, int levels) {
        public Params {
            radius = Math.clamp(radius, 1, 10);
            levels = Math.clamp(levels, 4, 48);
        }

        public static Params defaults() {
            return new Params(4, 20);
        }
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Oil Paint";
    }

    @Override
    public Params defaults() {
        return Params.defaults();
    }

    public List<ParamSpec> paramSpecs() {
        return List.of(
                new ParamSpec.IntRange("radius", "Brush Radius", 1, 10, 1, 4, true),
                new ParamSpec.IntRange("levels", "Intensity Levels", 4, 48, 1, 20, false));
    }

    public FilterRegistry.ParamCodec<Params> codec() {
        return new FilterRegistry.ParamCodec<>() {
            @Override
            public Map<String, Object> toMap(Params value) {
                return Map.of("radius", value.radius(), "levels", value.levels());
            }

            @Override
            public Params fromMap(Map<String, Object> map) {
                int r = map.get("radius") instanceof Number n ? n.intValue() : 4;
                int l = map.get("levels") instanceof Number n ? n.intValue() : 20;
                return new Params(r, l);
            }
        };
    }

    @Override
    public PixelImage apply(PixelImage source, Params params, CancelToken cancel) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(params, "params");
        int w = source.width();
        int h = source.height();
        PixelImage dest = new PixelImage(w, h);
        int[] src = source.data();
        int[] dst = dest.data();
        int r = params.radius();
        int levels = params.levels();
        int[] count = new int[levels];
        int[] sumR = new int[levels];
        int[] sumG = new int[levels];
        int[] sumB = new int[levels];

        for (int y = 0; y < h; y++) {
            if (cancel != null && (y & 15) == 0) {
                cancel.throwIfCancelled();
            }
            int yMin = Math.max(0, y - r);
            int yMax = Math.min(h - 1, y + r);
            for (int x = 0; x < w; x++) {
                int centerA = (src[y * w + x] >>> 24) & 0xFF;
                if (centerA == 0) {
                    dst[y * w + x] = 0;
                    continue;
                }
                Arrays.fill(count, 0);
                Arrays.fill(sumR, 0);
                Arrays.fill(sumG, 0);
                Arrays.fill(sumB, 0);
                int xMin = Math.max(0, x - r);
                int xMax = Math.min(w - 1, x + r);

                for (int ny = yMin; ny <= yMax; ny++) {
                    int row = ny * w;
                    for (int nx = xMin; nx <= xMax; nx++) {
                        int p = src[row + nx];
                        int a = (p >>> 24) & 0xFF;
                        if (a == 0) {
                            continue;
                        }
                        int red = (p >> 16) & 0xFF;
                        int green = (p >> 8) & 0xFF;
                        int blue = p & 0xFF;
                        int lum = (red * 77 + green * 150 + blue * 29) >> 8;
                        int bucket = Math.min(levels - 1, (lum * levels) >> 8);
                        count[bucket]++;
                        sumR[bucket] += red;
                        sumG[bucket] += green;
                        sumB[bucket] += blue;
                    }
                }

                int bestBucket = 0;
                int bestCount = 0;
                for (int b = 0; b < levels; b++) {
                    if (count[b] > bestCount) {
                        bestCount = count[b];
                        bestBucket = b;
                    }
                }
                if (bestCount == 0) {
                    dst[y * w + x] = src[y * w + x];
                } else {
                    int outR = Math.clamp(sumR[bestBucket] / bestCount, 0, 255);
                    int outG = Math.clamp(sumG[bestBucket] / bestCount, 0, 255);
                    int outB = Math.clamp(sumB[bestBucket] / bestCount, 0, 255);
                    dst[y * w + x] = (centerA << 24) | (outR << 16) | (outG << 8) | outB;
                }
            }
        }
        return dest;
    }
}
