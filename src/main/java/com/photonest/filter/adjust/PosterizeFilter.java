package com.photonest.filter.adjust;

import com.photonest.core.Adjustment;
import com.photonest.filter.AdjustmentFilter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Posterize adjustment (Algorithm 7) quantizing each colour channel into {@code levels} evenly
 * spaced steps in {@code 0..255} via a 256-entry LUT. Alpha is preserved unchanged.
 */
public final class PosterizeFilter implements AdjustmentFilter<PosterizeFilter.Params> {

    public static final String ID = "adjust.posterize";

    public record Params(int levels) {
        public Params {
            levels = Math.clamp(levels, 2, 255);
        }

        public static Params defaults() {
            return new Params(4);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.IntRange("levels", "Levels", 2, 255, 1, 4, false));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    return Map.of("levels", params.levels());
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    return new Params(AdjustSupport.intParam(values, "levels", 4));
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Posterize";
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
        int n = params.levels();
        double steps = n - 1.0;
        int[] lut = new int[256];
        for (int i = 0; i < 256; i++) {
            double v = i / 255.0;
            double quantized = Math.round(v * steps) / steps;
            lut[i] = Math.clamp(Math.round(quantized * 255.0), 0, 255);
        }
        return AdjustSupport.singleLutAdjustment(ID, lut);
    }
}
