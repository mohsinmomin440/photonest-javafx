package com.photonest.filter.adjust;

import com.photonest.core.Adjustment;
import com.photonest.filter.AdjustmentFilter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import java.util.List;
import java.util.Objects;

/**
 * Channel inversion ({@code 255 - R, 255 - G, 255 - B}) on straight ARGB pixels.
 * Alpha is preserved unchanged.
 */
public final class InvertFilter implements AdjustmentFilter<ParamSpec.NoParams> {

    public static final String ID = "adjust.invert";

    private static final Adjustment INSTANCE =
            new Adjustment() {
                @Override
                public String id() {
                    return ID;
                }

                @Override
                public int applyPixel(int argb) {
                    if ((argb >>> 24) == 0) {
                        return argb;
                    }
                    return argb ^ 0x00FFFFFF;
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Invert";
    }

    @Override
    public ParamSpec.NoParams defaults() {
        return ParamSpec.NoParams.INSTANCE;
    }

    public List<ParamSpec> paramSpecs() {
        return List.of();
    }

    public FilterRegistry.ParamCodec<ParamSpec.NoParams> codec() {
        return FilterRegistry.ParamCodec.NONE;
    }

    @Override
    public Adjustment createAdjustment(ParamSpec.NoParams params) {
        Objects.requireNonNull(params, "params");
        return INSTANCE;
    }
}
