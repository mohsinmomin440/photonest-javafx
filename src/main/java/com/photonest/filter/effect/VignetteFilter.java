package com.photonest.filter.effect;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.filter.Filter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import com.photonest.filter.blur.BlurSupport;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Vignette darkening filter (Algorithm 8).
 *
 * <p>Darkens straight RGB channels toward black using a smoothstep curve over normalized radial
 * distance from the image center, leaving center pixels and source alpha intact.
 */
public final class VignetteFilter implements Filter<VignetteFilter.Params> {

    public static final String ID = "filter.vignette";

    public record Params(double amount, double midpoint, double feather) {
        public Params {
            amount = BlurSupport.clampFinite(amount, 0.0, 100.0, "amount");
            midpoint = BlurSupport.clampFinite(midpoint, 0.05, 0.95, "midpoint");
            feather = BlurSupport.clampFinite(feather, 0.05, 1.0, "feather");
        }

        public static Params defaults() {
            return new Params(50.0, 0.5, 0.5);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.DoubleRange("amount", "Amount", 0.0, 100.0, 1.0, 50.0, false, 0),
            new ParamSpec.DoubleRange("midpoint", "Midpoint", 0.05, 0.95, 0.01, 0.5, false, 2),
            new ParamSpec.DoubleRange("feather", "Feather", 0.05, 1.0, 0.01, 0.5, false, 2));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("amount", params.amount());
                    map.put("midpoint", params.midpoint());
                    map.put("feather", params.feather());
                    return Map.copyOf(map);
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    double amount = BlurSupport.doubleParam(values, "amount", 50.0);
                    double midpoint = BlurSupport.doubleParam(values, "midpoint", 0.5);
                    double feather = BlurSupport.doubleParam(values, "feather", 0.5);
                    return new Params(amount, midpoint, feather);
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Vignette";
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
        PixelImage out = new PixelImage(w, h);
        int[] srcData = src.data();
        int[] dstData = out.data();

        double strength = params.amount() / 100.0;
        double edge0 = params.midpoint() * (1.0 - params.feather());
        double edge1 = params.midpoint() + (1.0 - params.midpoint()) * params.feather();
        double invSpan = 1.0 / (edge1 - edge0);

        double cx = (w - 1) * 0.5;
        double cy = (h - 1) * 0.5;
        int activeAxes = (w > 1 ? 1 : 0) + (h > 1 ? 1 : 0);

        if (activeAxes == 0) {
            int argb = srcData[0];
            dstData[0] = (argb >>> 24) == 0 ? 0 : argb;
            return out;
        }
        double invAxes = 1.0 / activeAxes;

        BlurSupport.forEachRow(w, h, effective, y -> {
            int rowBase = y * w;
            double ny = h > 1 ? (y - cy) / cy : 0.0;
            double nySq = ny * ny;
            for (int x = 0; x < w; x++) {
                int idx = rowBase + x;
                int argb = srcData[idx];
                int a = (argb >>> 24) & 0xFF;
                if (a == 0) {
                    dstData[idx] = 0;
                    continue;
                }
                double nx = w > 1 ? (x - cx) / cx : 0.0;
                double d = Math.sqrt((nx * nx + nySq) * invAxes);
                double t = Math.clamp((d - edge0) * invSpan, 0.0, 1.0);
                double smooth = t * t * (3.0 - 2.0 * t);
                double factor = 1.0 - strength * smooth;

                int r = Math.clamp(Math.round(((argb >>> 16) & 0xFF) * factor), 0, 255);
                int g = Math.clamp(Math.round(((argb >>> 8) & 0xFF) * factor), 0, 255);
                int b = Math.clamp(Math.round((argb & 0xFF) * factor), 0, 255);
                dstData[idx] = (a << 24) | (r << 16) | (g << 8) | b;
            }
        });
        return out;
    }
}
