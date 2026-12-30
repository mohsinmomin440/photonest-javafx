package com.photonest.filter.adjust;

import com.photonest.core.Adjustment;
import com.photonest.filter.AdjustmentFilter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Photographic exposure adjustment in EV stops (Algorithm 7). Converts straight sRGB channels to
 * linear light, multiplies by {@code 2^exposure}, and converts back to sRGB via a 256-entry LUT.
 */
public final class ExposureFilter implements AdjustmentFilter<ExposureFilter.Params> {

    public static final String ID = "adjust.exposure";

    public record Params(double exposure) {
        public Params {
            exposure = AdjustSupport.clampFinite(exposure, -5.0, 5.0, "exposure");
        }

        public static Params defaults() {
            return new Params(0.0);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.DoubleRange("exposure", "Exposure (EV)", -5.0, 5.0, 0.05, 0.0, false, 2));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    return Map.of("exposure", params.exposure());
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    return new Params(AdjustSupport.doubleParam(values, "exposure", 0.0));
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Exposure";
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
        double stops = params.exposure();
        if (stops == 0.0) {
            return AdjustSupport.identityAdjustment(ID);
        }
        double scale = Math.pow(2.0, stops);
        int[] lut = new int[256];
        for (int i = 0; i < 256; i++) {
            double srgb = i / 255.0;
            double lin = srgb <= 0.04045
                    ? srgb / 12.92
                    : Math.pow((srgb + 0.055) / 1.055, 2.4);
            double scaled = Math.clamp(lin * scale, 0.0, 1.0);
            double outSrgb = scaled <= 0.0031308
                    ? 12.92 * scaled
                    : 1.055 * Math.pow(scaled, 1.0 / 2.4) - 0.055;
            lut[i] = Math.clamp(Math.round(outSrgb * 255.0), 0, 255);
        }
        return AdjustSupport.singleLutAdjustment(ID, lut);
    }
}
