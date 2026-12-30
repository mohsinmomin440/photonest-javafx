package com.photonest.filter.effect;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.filter.Filter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import com.photonest.filter.blur.BlurSupport;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Emboss convolution filter using the 3x3 directional relief kernel {@code [-2 -1 0; -1 1 1; 0 1 2]}
 * (Algorithm 8).
 *
 * <p>Convolves premultiplied RGB channels with edge clamping, unpremultiplies by the center pixel's
 * alpha (preserving constant semi-transparent regions and avoiding transparent-RGB halos), and blends
 * linearly between original and embossed values by {@code strength}.
 */
public final class EmbossFilter implements Filter<EmbossFilter.Params> {

    public static final String ID = "filter.emboss";

    public record Params(double strength) {
        public Params {
            strength = BlurSupport.clampFinite(strength, 0.0, 2.0, "strength");
        }

        public static Params defaults() {
            return new Params(1.0);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.DoubleRange("strength", "Strength", 0.0, 2.0, 0.05, 1.0, false, 2));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    return Map.of("strength", params.strength());
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    return new Params(BlurSupport.doubleParam(values, "strength", 1.0));
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Emboss";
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
    public PixelImage apply(PixelImage src, Params params, CancelToken token) {
        Objects.requireNonNull(src, "src");
        Objects.requireNonNull(params, "params");
        CancelToken effective = BlurSupport.effectiveToken(token);
        effective.throwIfCancelled();

        if (params.strength() == 0.0) {
            return src.copy();
        }

        int w = src.width();
        int h = src.height();
        int[] srcData = src.data();
        float[] premul = BlurSupport.toPremultipliedBuffer(src, effective);
        PixelImage out = new PixelImage(w, h);
        int[] dstData = out.data();
        double strength = params.strength();

        BlurSupport.forEachRow(w, h, effective, y -> {
            int rowBase = y * w;
            int ym = Math.max(y - 1, 0) * w;
            int yc = y * w;
            int yp = Math.min(y + 1, h - 1) * w;

            for (int x = 0; x < w; x++) {
                int idx = rowBase + x;
                int argb = srcData[idx];
                int a = (argb >>> 24) & 0xFF;
                if (a == 0) {
                    dstData[idx] = 0;
                    continue;
                }
                int xm = Math.max(x - 1, 0);
                int xp = Math.min(x + 1, w - 1);

                int p00 = (ym + xm) * 4;
                int p10 = (ym + x) * 4;
                int p01 = (yc + xm) * 4;
                int p11 = (yc + x) * 4;
                int p21 = (yc + xp) * 4;
                int p12 = (yp + x) * 4;
                int p22 = (yp + xp) * 4;

                double invA = 255.0 / a;
                int r = (argb >>> 16) & 0xFF;
                int g = (argb >>> 8) & 0xFF;
                int b = argb & 0xFF;

                int outR = embossChannel(premul, p00, p10, p01, p11, p21, p12, p22, 1, invA, r, strength);
                int outG = embossChannel(premul, p00, p10, p01, p11, p21, p12, p22, 2, invA, g, strength);
                int outB = embossChannel(premul, p00, p10, p01, p11, p21, p12, p22, 3, invA, b, strength);
                dstData[idx] = (a << 24) | (outR << 16) | (outG << 8) | outB;
            }
        });
        return out;
    }

    private static int embossChannel(
            float[] premul,
            int p00,
            int p10,
            int p01,
            int p11,
            int p21,
            int p12,
            int p22,
            int channelOffset,
            double invA,
            int orig,
            double strength) {
        double conv = -2.0 * premul[p00 + channelOffset]
                - premul[p10 + channelOffset]
                - premul[p01 + channelOffset]
                + premul[p11 + channelOffset]
                + premul[p21 + channelOffset]
                + premul[p12 + channelOffset]
                + 2.0 * premul[p22 + channelOffset];
        double embossed = conv * invA;
        return Math.clamp(Math.round(orig + strength * (embossed - orig)), 0, 255);
    }
}
