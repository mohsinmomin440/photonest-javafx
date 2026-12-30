package com.photonest.filter.adjust;

import com.photonest.core.Adjustment;
import com.photonest.filter.AdjustmentFilter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Luminance Threshold adjustment (Algorithm 7) on straight ARGB pixels. Pixels with Rec.709
 * luminance {@code >= threshold} map to white {@code 255}, otherwise black {@code 0}. Alpha is
 * preserved unchanged.
 */
public final class ThresholdFilter implements AdjustmentFilter<ThresholdFilter.Params> {

    public static final String ID = "adjust.threshold";

    public record Params(int threshold) {
        public Params {
            threshold = Math.clamp(threshold, 0, 255);
        }

        public static Params defaults() {
            return new Params(128);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.IntRange("threshold", "Threshold", 0, 255, 1, 128, false));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    return Map.of("threshold", params.threshold());
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    return new Params(AdjustSupport.intParam(values, "threshold", 128));
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Threshold";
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
        int threshold = params.threshold();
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
                int lum = AdjustSupport.luminance8(r, g, b);
                int rgb = lum >= threshold ? 0x00FFFFFF : 0x00000000;
                return (argb & 0xFF000000) | rgb;
            }
        };
    }
}
