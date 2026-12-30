package com.photonest.filter.effect;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.filter.Filter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import com.photonest.filter.blur.BlurSupport;
import com.photonest.filter.blur.GaussianBlurFilter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Unsharp Mask sharpening filter (Algorithm 8).
 *
 * <p>Blurs the source image using premultiplied {@link GaussianBlurFilter} at {@code radius} so
 * transparent edges do not introduce dark halos, then applies {@code v + amount * (v - blurred)}
 * on straight RGB channels wherever {@code |v - blurred| >= threshold}, preserving source alpha.
 */
public final class UnsharpMaskFilter implements Filter<UnsharpMaskFilter.Params> {

    public static final String ID = "filter.unsharp_mask";

    public record Params(double amount, double radius, int threshold) {
        public Params {
            amount = BlurSupport.clampFinite(amount, 0.0, 5.0, "amount");
            radius = BlurSupport.clampFinite(radius, 0.3, 20.0, "radius");
            threshold = Math.clamp(threshold, 0, 255);
        }

        public static Params defaults() {
            return new Params(1.0, 2.0, 0);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.DoubleRange("amount", "Amount", 0.0, 5.0, 0.05, 1.0, false, 2),
            new ParamSpec.DoubleRange("radius", "Radius", 0.3, 20.0, 0.1, 2.0, true, 1),
            new ParamSpec.IntRange("threshold", "Threshold", 0, 255, 1, 0, false));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("amount", params.amount());
                    map.put("radius", params.radius());
                    map.put("threshold", params.threshold());
                    return Map.copyOf(map);
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    double amount = BlurSupport.doubleParam(values, "amount", 1.0);
                    double radius = BlurSupport.doubleParam(values, "radius", 2.0);
                    int threshold = BlurSupport.intParam(values, "threshold", 0);
                    return new Params(amount, radius, threshold);
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Unsharp Mask";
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

        if (params.amount() == 0.0) {
            return src.copy();
        }

        int w = src.width();
        int h = src.height();
        float[] blurred =
                GaussianBlurFilter.gaussianBlurPremultipliedBuffer(src, params.radius(), effective);
        PixelImage out = new PixelImage(w, h);
        int[] srcData = src.data();
        int[] dstData = out.data();
        double amount = params.amount();
        int threshold = params.threshold();

        BlurSupport.forEachRow(w, h, effective, y -> {
            int rowBase = y * w;
            for (int x = 0; x < w; x++) {
                int idx = rowBase + x;
                int argb = srcData[idx];
                int a = (argb >>> 24) & 0xFF;
                if (a == 0) {
                    dstData[idx] = 0;
                    continue;
                }
                int p = idx * 4;
                float ba = blurred[p];
                if (ba <= 1e-6f) {
                    dstData[idx] = argb;
                    continue;
                }
                double invBa = 255.0 / ba;
                double br = Math.clamp(blurred[p + 1] * invBa, 0.0, 255.0);
                double bg = Math.clamp(blurred[p + 2] * invBa, 0.0, 255.0);
                double bb = Math.clamp(blurred[p + 3] * invBa, 0.0, 255.0);

                int r = (argb >>> 16) & 0xFF;
                int g = (argb >>> 8) & 0xFF;
                int b = argb & 0xFF;
                int outR = sharpenChannel(r, br, amount, threshold);
                int outG = sharpenChannel(g, bg, amount, threshold);
                int outB = sharpenChannel(b, bb, amount, threshold);
                dstData[idx] = (a << 24) | (outR << 16) | (outG << 8) | outB;
            }
        });
        return out;
    }

    private static int sharpenChannel(int v, double blurred, double amount, int threshold) {
        double diff = v - blurred;
        if (Math.abs(diff) < threshold) {
            return v;
        }
        return Math.clamp(Math.round(v + amount * diff), 0, 255);
    }
}
