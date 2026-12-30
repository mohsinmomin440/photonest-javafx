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
 * Pixelate cell-averaging filter (Algorithm 8).
 *
 * <p>Computes the premultiplied average of each {@code blockSize x blockSize} cell aligned from
 * {@code (0, 0)} (clipped at right and bottom edges), converts back to straight ARGB, and fills
 * the cell.
 */
public final class PixelateFilter implements Filter<PixelateFilter.Params> {

    public static final String ID = "filter.pixelate";

    public record Params(int blockSize) {
        public Params {
            blockSize = Math.clamp(blockSize, 2, 100);
        }

        public static Params defaults() {
            return new Params(10);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.IntRange("blockSize", "Cell Size", 2, 100, 1, 10, true));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    return Map.of("blockSize", params.blockSize());
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    return new Params(BlurSupport.intParam(values, "blockSize", 10));
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Pixelate";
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
        int blockSize = params.blockSize();
        PixelImage out = new PixelImage(w, h);
        int[] srcData = src.data();
        int[] dstData = out.data();

        int blocksY = (h + blockSize - 1) / blockSize;
        long area = (long) w * h;

        BlurSupport.forEachStrip(area, blocksY, 2, effective, byIdx -> {
            int y0 = byIdx * blockSize;
            int y1 = Math.min(h, y0 + blockSize);
            for (int x0 = 0; x0 < w; x0 += blockSize) {
                effective.throwIfCancelled();
                int x1 = Math.min(w, x0 + blockSize);

                double sumA = 0.0;
                double sumR = 0.0;
                double sumG = 0.0;
                double sumB = 0.0;
                for (int y = y0; y < y1; y++) {
                    int rowBase = y * w;
                    for (int x = x0; x < x1; x++) {
                        int argb = srcData[rowBase + x];
                        int a = (argb >>> 24) & 0xFF;
                        if (a != 0) {
                            double af = a / 255.0;
                            sumA += a;
                            sumR += ((argb >>> 16) & 0xFF) * af;
                            sumG += ((argb >>> 8) & 0xFF) * af;
                            sumB += (argb & 0xFF) * af;
                        }
                    }
                }

                int count = (x1 - x0) * (y1 - y0);
                int outA = Math.clamp(Math.round(sumA / count), 0, 255);
                int fillArgb;
                if (outA == 0) {
                    fillArgb = 0;
                } else {
                    double invA = 255.0 / sumA;
                    int outR = Math.clamp(Math.round(sumR * invA), 0, 255);
                    int outG = Math.clamp(Math.round(sumG * invA), 0, 255);
                    int outB = Math.clamp(Math.round(sumB * invA), 0, 255);
                    fillArgb = (outA << 24) | (outR << 16) | (outG << 8) | outB;
                }

                for (int y = y0; y < y1; y++) {
                    int rowBase = y * w;
                    Arrays.fill(dstData, rowBase + x0, rowBase + x1, fillArgb);
                }
            }
        });
        return out;
    }
}
