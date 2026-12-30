package com.photonest.filter.adjust;

import com.photonest.core.Adjustment;
import com.photonest.filter.AdjustmentFilter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Brightness and Contrast adjustment (Algorithm 7) using straight 8-bit ARGB channels via a
 * 256-entry per-channel LUT. Alpha is preserved unchanged.
 */
public final class BrightnessContrastFilter
        implements AdjustmentFilter<BrightnessContrastFilter.Params> {

    public static final String ID = "adjust.brightness_contrast";

    public record Params(double brightness, double contrast) {
        public Params {
            brightness = AdjustSupport.clampFinite(brightness, -1.0, 1.0, "brightness");
            contrast = AdjustSupport.clampFinite(contrast, -1.0, 1.0, "contrast");
        }

        public static Params defaults() {
            return new Params(0.0, 0.0);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.DoubleRange("brightness", "Brightness", -1.0, 1.0, 0.01, 0.0, false, 2),
            new ParamSpec.DoubleRange("contrast", "Contrast", -1.0, 1.0, 0.01, 0.0, false, 2));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("brightness", params.brightness());
                    map.put("contrast", params.contrast());
                    return Map.copyOf(map);
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    double b = AdjustSupport.doubleParam(values, "brightness", 0.0);
                    double c = AdjustSupport.doubleParam(values, "contrast", 0.0);
                    return new Params(b, c);
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Brightness / Contrast";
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
        double b = params.brightness();
        double c = params.contrast();
        if (b == 0.0 && c == 0.0) {
            return AdjustSupport.identityAdjustment(ID);
        }
        double k = c < 0.0 ? 1.0 + c : 1.0 / (1.0 - Math.min(c, 0.99));
        int[] lut = new int[256];
        for (int i = 0; i < 256; i++) {
            double v = i / 255.0;
            double out = (v - 0.5) * k + 0.5 + b;
            lut[i] = Math.clamp(Math.round(out * 255.0), 0, 255);
        }
        return AdjustSupport.singleLutAdjustment(ID, lut);
    }
}
