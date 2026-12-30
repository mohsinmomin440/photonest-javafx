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
 * White Balance adjustment (Algorithm 7) on straight ARGB pixels using per-channel 256-entry LUTs.
 * Positive temperature warms the image (boosts Red, lowers Blue); positive tint shifts toward
 * magenta (lowers Green), negative tint shifts toward green (boosts Green). Alpha is unchanged.
 */
public final class WhiteBalanceFilter
        implements AdjustmentFilter<WhiteBalanceFilter.Params> {

    public static final String ID = "adjust.white_balance";
    private static final double MAX_SCALE_DELTA = 0.5;

    public record Params(double temperature, double tint) {
        public Params {
            temperature = AdjustSupport.clampFinite(temperature, -100.0, 100.0, "temperature");
            tint = AdjustSupport.clampFinite(tint, -100.0, 100.0, "tint");
        }

        public static Params defaults() {
            return new Params(0.0, 0.0);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.DoubleRange("temperature", "Temperature", -100.0, 100.0, 1.0, 0.0, false, 0),
            new ParamSpec.DoubleRange("tint", "Tint", -100.0, 100.0, 1.0, 0.0, false, 0));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("temperature", params.temperature());
                    map.put("tint", params.tint());
                    return Map.copyOf(map);
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    double temp = AdjustSupport.doubleParam(values, "temperature", 0.0);
                    double tint = AdjustSupport.doubleParam(values, "tint", 0.0);
                    return new Params(temp, tint);
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "White Balance";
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
        if (params.temperature() == 0.0 && params.tint() == 0.0) {
            return AdjustSupport.identityAdjustment(ID);
        }
        double temp = params.temperature() / 100.0;
        double tint = params.tint() / 100.0;
        double rScale = 1.0 + MAX_SCALE_DELTA * temp;
        double gScale = 1.0 - MAX_SCALE_DELTA * tint;
        double bScale = 1.0 - MAX_SCALE_DELTA * temp;

        int[] rLut = buildScaledLut(rScale);
        int[] gLut = buildScaledLut(gScale);
        int[] bLut = buildScaledLut(bScale);
        return AdjustSupport.channelLutAdjustment(ID, rLut, gLut, bLut);
    }

    private static int[] buildScaledLut(double scale) {
        int[] lut = new int[256];
        for (int i = 0; i < 256; i++) {
            lut[i] = Math.clamp(Math.round(i * scale), 0, 255);
        }
        return lut;
    }
}
