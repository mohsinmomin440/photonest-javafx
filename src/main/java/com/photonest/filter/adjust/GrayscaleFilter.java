package com.photonest.filter.adjust;

import com.photonest.core.Adjustment;
import com.photonest.filter.AdjustmentFilter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import java.util.List;
import java.util.Objects;

/**
 * Rec.709 luminance grayscale conversion (Algorithm 7) on straight ARGB pixels.
 * Alpha is preserved unchanged.
 */
public final class GrayscaleFilter implements AdjustmentFilter<ParamSpec.NoParams> {

    public static final String ID = "adjust.grayscale";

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
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;
                    int y = AdjustSupport.luminance8(r, g, b);
                    return (argb & 0xFF000000) | (y << 16) | (y << 8) | y;
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Grayscale";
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
