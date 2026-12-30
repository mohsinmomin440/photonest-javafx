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
 * Tonal Color Balance adjustment (PRD {@code A04}) on straight ARGB pixels. Applies smooth
 * Bernstein-weighted colour shifts across shadows {@code (1-L)^2}, midtones {@code 2L(1-L)}, and
 * highlights {@code L^2}, with optional Rec.709 luminance preservation. Alpha is unchanged.
 */
public final class ColorBalanceFilter
        implements AdjustmentFilter<ColorBalanceFilter.Params> {

    public static final String ID = "adjust.color_balance";
    private static final double SHIFT_SCALE = 0.5;

    public record Params(
            double shadowsRed,
            double shadowsGreen,
            double shadowsBlue,
            double midtonesRed,
            double midtonesGreen,
            double midtonesBlue,
            double highlightsRed,
            double highlightsGreen,
            double highlightsBlue,
            boolean preserveLuminosity) {

        public Params {
            shadowsRed = AdjustSupport.clampFinite(shadowsRed, -100.0, 100.0, "shadowsRed");
            shadowsGreen = AdjustSupport.clampFinite(shadowsGreen, -100.0, 100.0, "shadowsGreen");
            shadowsBlue = AdjustSupport.clampFinite(shadowsBlue, -100.0, 100.0, "shadowsBlue");
            midtonesRed = AdjustSupport.clampFinite(midtonesRed, -100.0, 100.0, "midtonesRed");
            midtonesGreen = AdjustSupport.clampFinite(midtonesGreen, -100.0, 100.0, "midtonesGreen");
            midtonesBlue = AdjustSupport.clampFinite(midtonesBlue, -100.0, 100.0, "midtonesBlue");
            highlightsRed = AdjustSupport.clampFinite(highlightsRed, -100.0, 100.0, "highlightsRed");
            highlightsGreen =
                    AdjustSupport.clampFinite(highlightsGreen, -100.0, 100.0, "highlightsGreen");
            highlightsBlue = AdjustSupport.clampFinite(highlightsBlue, -100.0, 100.0, "highlightsBlue");
        }

        public static Params defaults() {
            return new Params(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, true);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.DoubleRange("shadowsRed", "Shadows Cyan / Red", -100.0, 100.0, 1.0, 0.0, false, 0),
            new ParamSpec.DoubleRange("shadowsGreen", "Shadows Magenta / Green", -100.0, 100.0, 1.0, 0.0, false, 0),
            new ParamSpec.DoubleRange("shadowsBlue", "Shadows Yellow / Blue", -100.0, 100.0, 1.0, 0.0, false, 0),
            new ParamSpec.DoubleRange("midtonesRed", "Midtones Cyan / Red", -100.0, 100.0, 1.0, 0.0, false, 0),
            new ParamSpec.DoubleRange("midtonesGreen", "Midtones Magenta / Green", -100.0, 100.0, 1.0, 0.0, false, 0),
            new ParamSpec.DoubleRange("midtonesBlue", "Midtones Yellow / Blue", -100.0, 100.0, 1.0, 0.0, false, 0),
            new ParamSpec.DoubleRange("highlightsRed", "Highlights Cyan / Red", -100.0, 100.0, 1.0, 0.0, false, 0),
            new ParamSpec.DoubleRange("highlightsGreen", "Highlights Magenta / Green", -100.0, 100.0, 1.0, 0.0, false, 0),
            new ParamSpec.DoubleRange("highlightsBlue", "Highlights Yellow / Blue", -100.0, 100.0, 1.0, 0.0, false, 0),
            new ParamSpec.Bool("preserveLuminosity", "Preserve Luminosity", true));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("shadowsRed", params.shadowsRed());
                    map.put("shadowsGreen", params.shadowsGreen());
                    map.put("shadowsBlue", params.shadowsBlue());
                    map.put("midtonesRed", params.midtonesRed());
                    map.put("midtonesGreen", params.midtonesGreen());
                    map.put("midtonesBlue", params.midtonesBlue());
                    map.put("highlightsRed", params.highlightsRed());
                    map.put("highlightsGreen", params.highlightsGreen());
                    map.put("highlightsBlue", params.highlightsBlue());
                    map.put("preserveLuminosity", params.preserveLuminosity());
                    return Map.copyOf(map);
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    return new Params(
                            AdjustSupport.doubleParam(values, "shadowsRed", 0.0),
                            AdjustSupport.doubleParam(values, "shadowsGreen", 0.0),
                            AdjustSupport.doubleParam(values, "shadowsBlue", 0.0),
                            AdjustSupport.doubleParam(values, "midtonesRed", 0.0),
                            AdjustSupport.doubleParam(values, "midtonesGreen", 0.0),
                            AdjustSupport.doubleParam(values, "midtonesBlue", 0.0),
                            AdjustSupport.doubleParam(values, "highlightsRed", 0.0),
                            AdjustSupport.doubleParam(values, "highlightsGreen", 0.0),
                            AdjustSupport.doubleParam(values, "highlightsBlue", 0.0),
                            AdjustSupport.boolParam(values, "preserveLuminosity", true));
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Color Balance";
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
        if (params.shadowsRed() == 0.0
                && params.shadowsGreen() == 0.0
                && params.shadowsBlue() == 0.0
                && params.midtonesRed() == 0.0
                && params.midtonesGreen() == 0.0
                && params.midtonesBlue() == 0.0
                && params.highlightsRed() == 0.0
                && params.highlightsGreen() == 0.0
                && params.highlightsBlue() == 0.0) {
            return AdjustSupport.identityAdjustment(ID);
        }

        double sr = (params.shadowsRed() / 100.0) * SHIFT_SCALE;
        double sg = (params.shadowsGreen() / 100.0) * SHIFT_SCALE;
        double sb = (params.shadowsBlue() / 100.0) * SHIFT_SCALE;
        double mr = (params.midtonesRed() / 100.0) * SHIFT_SCALE;
        double mg = (params.midtonesGreen() / 100.0) * SHIFT_SCALE;
        double mb = (params.midtonesBlue() / 100.0) * SHIFT_SCALE;
        double hr = (params.highlightsRed() / 100.0) * SHIFT_SCALE;
        double hg = (params.highlightsGreen() / 100.0) * SHIFT_SCALE;
        double hb = (params.highlightsBlue() / 100.0) * SHIFT_SCALE;
        boolean preserveLum = params.preserveLuminosity();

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
                double r = ((argb >>> 16) & 0xFF) / 255.0;
                double g = ((argb >>> 8) & 0xFF) / 255.0;
                double b = (argb & 0xFF) / 255.0;

                double l0 = 0.2126 * r + 0.7152 * g + 0.0722 * b;
                double invL = 1.0 - l0;
                double wS = invL * invL;
                double wM = 2.0 * l0 * invL;
                double wH = l0 * l0;

                double r1 = Math.clamp(r + sr * wS + mr * wM + hr * wH, 0.0, 1.0);
                double g1 = Math.clamp(g + sg * wS + mg * wM + hg * wH, 0.0, 1.0);
                double b1 = Math.clamp(b + sb * wS + mb * wM + hb * wH, 0.0, 1.0);

                if (preserveLum) {
                    double l1 = 0.2126 * r1 + 0.7152 * g1 + 0.0722 * b1;
                    if (l1 > 1e-6) {
                        double ratio = l0 / l1;
                        r1 *= ratio;
                        g1 *= ratio;
                        b1 *= ratio;
                        double maxC = Math.max(r1, Math.max(g1, b1));
                        if (maxC > 1.0) {
                            // Desaturate linearly toward (l0, l0, l0) so gamut clamping preserves l0.
                            double denom = maxC - l0;
                            double t = denom > 1e-9 ? (1.0 - l0) / denom : 0.0;
                            r1 = l0 + t * (r1 - l0);
                            g1 = l0 + t * (g1 - l0);
                            b1 = l0 + t * (b1 - l0);
                        }
                    } else {
                        r1 = l0;
                        g1 = l0;
                        b1 = l0;
                    }
                }

                int ir = Math.clamp(Math.round(r1 * 255.0), 0, 255);
                int ig = Math.clamp(Math.round(g1 * 255.0), 0, 255);
                int ib = Math.clamp(Math.round(b1 * 255.0), 0, 255);
                return (argb & 0xFF000000) | (ir << 16) | (ig << 8) | ib;
            }
        };
    }
}
