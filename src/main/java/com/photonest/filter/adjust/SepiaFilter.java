package com.photonest.filter.adjust;

import com.photonest.core.Adjustment;
import com.photonest.filter.AdjustmentFilter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Sepia tone adjustment (PRD {@code A04}) blending straight ARGB channels toward the standard
 * 3x3 sepia matrix by {@code intensity} in {@code 0..1}. Alpha is preserved unchanged.
 */
public final class SepiaFilter implements AdjustmentFilter<SepiaFilter.Params> {

    public static final String ID = "adjust.sepia";

    public record Params(double intensity) {
        public Params {
            intensity = AdjustSupport.clampFinite(intensity, 0.0, 1.0, "intensity");
        }

        public static Params defaults() {
            return new Params(1.0);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.DoubleRange("intensity", "Intensity", 0.0, 1.0, 0.01, 1.0, false, 2));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    return Map.of("intensity", params.intensity());
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    return new Params(AdjustSupport.doubleParam(values, "intensity", 1.0));
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Sepia";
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
    public Adjustment createAdjustment(Params params) {
        Objects.requireNonNull(params, "params");
        double intensity = params.intensity();
        if (intensity == 0.0) {
            return AdjustSupport.identityAdjustment(ID);
        }
        double invIntensity = 1.0 - intensity;
        return new Adjustment() {
            @Override
            public String id() {
                return ID;
            }

            @Override
            public int applyPixel(int argb) {
                if ((argb >>> 24) == 0) {
                    return argb;
                }
                int r = (argb >>> 16) & 0xFF;
                int g = (argb >>> 8) & 0xFF;
                int b = argb & 0xFF;

                double sr = Math.min(255.0, 0.393 * r + 0.769 * g + 0.189 * b);
                double sg = Math.min(255.0, 0.349 * r + 0.686 * g + 0.168 * b);
                double sb = Math.min(255.0, 0.272 * r + 0.534 * g + 0.131 * b);

                int nr = Math.clamp(Math.round(r * invIntensity + sr * intensity), 0, 255);
                int ng = Math.clamp(Math.round(g * invIntensity + sg * intensity), 0, 255);
                int nb = Math.clamp(Math.round(b * invIntensity + sb * intensity), 0, 255);
                return (argb & 0xFF000000) | (nr << 16) | (ng << 8) | nb;
            }
        };
    }
}
