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
 * Levels adjustment (PRD {@code A02}, Algorithm 7) with master RGB and per-channel input black/white,
 * gamma, and output black/white mappings. Master and per-channel LUTs compose as
 * {@code masterLut[channelLut[i]]}. Alpha is preserved unchanged.
 */
public final class LevelsFilter implements AdjustmentFilter<LevelsParams> {

    public static final String ID = "adjust.levels";

    private static final FilterRegistry.ParamCodec<LevelsParams> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(LevelsParams params) {
                    Objects.requireNonNull(params, "params");
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("master", channelToMap(params.master()));
                    map.put("red", channelToMap(params.red()));
                    map.put("green", channelToMap(params.green()));
                    map.put("blue", channelToMap(params.blue()));
                    return Map.copyOf(map);
                }

                @Override
                public LevelsParams fromMap(Map<String, Object> values) {
                    if (values == null || values.isEmpty()) {
                        return LevelsParams.defaults();
                    }
                    return new LevelsParams(
                            channelFromObj(values.get("master")),
                            channelFromObj(values.get("red")),
                            channelFromObj(values.get("green")),
                            channelFromObj(values.get("blue")));
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Levels";
    }

    @Override
    public LevelsParams defaults() {
        return LevelsParams.defaults();
    }

    public List<ParamSpec> paramSpecs() {
        return List.of();
    }

    public FilterRegistry.ParamCodec<LevelsParams> codec() {
        return CODEC;
    }

    @Override
    public Adjustment createAdjustment(LevelsParams params) {
        Objects.requireNonNull(params, "params");
        LevelsParams.ChannelLevels id = LevelsParams.ChannelLevels.identity();
        if (params.master().equals(id)
                && params.red().equals(id)
                && params.green().equals(id)
                && params.blue().equals(id)) {
            return AdjustSupport.identityAdjustment(ID);
        }

        int[] masterLut = buildChannelLut(params.master());
        boolean masterIdentity = params.master().equals(id);
        int[] rLut = buildComposedLut(masterLut, masterIdentity, params.red(), id);
        int[] gLut = buildComposedLut(masterLut, masterIdentity, params.green(), id);
        int[] bLut = buildComposedLut(masterLut, masterIdentity, params.blue(), id);
        return AdjustSupport.channelLutAdjustment(ID, rLut, gLut, bLut);
    }

    /** Builds the 256-entry LUT for a single {@link LevelsParams.ChannelLevels} mapping. */
    public static int[] buildChannelLut(LevelsParams.ChannelLevels levels) {
        Objects.requireNonNull(levels, "levels");
        int[] lut = new int[256];
        if (levels.equals(LevelsParams.ChannelLevels.identity())) {
            for (int i = 0; i < 256; i++) {
                lut[i] = i;
            }
            return lut;
        }
        double inBlack = levels.inBlack();
        double inSpan = levels.inWhite() - levels.inBlack();
        double invGamma = 1.0 / levels.gamma();
        double outBlack = levels.outBlack();
        double outSpan = levels.outWhite() - levels.outBlack();
        for (int i = 0; i < 256; i++) {
            double t = Math.clamp((i - inBlack) / inSpan, 0.0, 1.0);
            double out = t == 0.0
                    ? outBlack
                    : (t == 1.0 ? levels.outWhite() : outBlack + outSpan * Math.pow(t, invGamma));
            lut[i] = Math.clamp(Math.round(out), 0, 255);
        }
        return lut;
    }

    private static int[] buildComposedLut(
            int[] masterLut,
            boolean masterIdentity,
            LevelsParams.ChannelLevels channel,
            LevelsParams.ChannelLevels identity) {
        if (channel.equals(identity)) {
            return masterLut;
        }
        int[] chLut = buildChannelLut(channel);
        return masterIdentity ? chLut : AdjustSupport.composeLut(masterLut, chLut);
    }

    private static Map<String, Object> channelToMap(LevelsParams.ChannelLevels ch) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("inBlack", ch.inBlack());
        map.put("gamma", ch.gamma());
        map.put("inWhite", ch.inWhite());
        map.put("outBlack", ch.outBlack());
        map.put("outWhite", ch.outWhite());
        return Map.copyOf(map);
    }

    private static LevelsParams.ChannelLevels channelFromObj(Object raw) {
        if (raw == null) {
            return LevelsParams.ChannelLevels.identity();
        }
        if (raw instanceof LevelsParams.ChannelLevels cl) {
            return cl;
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("Expected map for ChannelLevels, got: " + raw);
        }
        int inBlack = AdjustSupport.intParam(map, "inBlack", 0);
        double gamma = AdjustSupport.doubleParam(map, "gamma", 1.0);
        int inWhite = AdjustSupport.intParam(map, "inWhite", 255);
        int outBlack = AdjustSupport.intParam(map, "outBlack", 0);
        int outWhite = AdjustSupport.intParam(map, "outWhite", 255);
        return new LevelsParams.ChannelLevels(inBlack, gamma, inWhite, outBlack, outWhite);
    }
}
