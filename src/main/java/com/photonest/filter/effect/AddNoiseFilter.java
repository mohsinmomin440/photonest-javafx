package com.photonest.filter.effect;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.filter.Filter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import com.photonest.filter.blur.BlurSupport;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Deterministic seeded noise filter (Algorithm 8).
 *
 * <p>Uses a stateless 64-bit hash keyed on {@code (seed, x, y)} so parallel row execution, preview,
 * and final application produce identical noise. Skips transparent pixels ({@code alpha == 0}).
 */
public final class AddNoiseFilter implements Filter<AddNoiseFilter.Params> {

    public static final String ID = "filter.add_noise";
    private static final long DEFAULT_SEED = 1337L;
    private static final long GOLDEN_GAMMA = 0x9E3779B97F4A7C15L;

    public record Params(double amount, boolean monochrome, long seed) {
        public Params {
            amount = BlurSupport.clampFinite(amount, 0.0, 100.0, "amount");
        }

        public static Params defaults() {
            return new Params(10.0, false, DEFAULT_SEED);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.DoubleRange("amount", "Amount", 0.0, 100.0, 0.5, 10.0, false, 1),
            new ParamSpec.Bool("monochrome", "Monochrome", false));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("amount", params.amount());
                    map.put("monochrome", params.monochrome());
                    map.put("seed", params.seed());
                    return Map.copyOf(map);
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    double amount = BlurSupport.doubleParam(values, "amount", 10.0);
                    boolean mono = BlurSupport.boolParam(values, "monochrome", false);
                    long seed = BlurSupport.longParam(values, "seed", DEFAULT_SEED);
                    return new Params(amount, mono, seed);
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Add Noise";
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

        if (params.amount() == 0.0) {
            return src.copy();
        }

        int w = src.width();
        int h = src.height();
        PixelImage out = new PixelImage(w, h);
        int[] srcData = src.data();
        int[] dstData = out.data();
        double maxDelta = (params.amount() / 100.0) * 128.0;
        boolean mono = params.monochrome();
        long seedHash = mix64(params.seed());

        BlurSupport.forEachRow(w, h, effective, y -> {
            int rowBase = y * w;
            long yPart = y & 0xFFFFFFFFL;
            for (int x = 0; x < w; x++) {
                int idx = rowBase + x;
                int argb = srcData[idx];
                int a = (argb >>> 24) & 0xFF;
                if (a == 0) {
                    dstData[idx] = 0;
                    continue;
                }
                long base = mix64((((long) x << 32) | yPart) ^ seedHash);
                int r = (argb >>> 16) & 0xFF;
                int g = (argb >>> 8) & 0xFF;
                int b = argb & 0xFF;
                int outR;
                int outG;
                int outB;
                if (mono) {
                    double delta = unitSigned(mix64(base + GOLDEN_GAMMA)) * maxDelta;
                    outR = Math.clamp(Math.round(r + delta), 0, 255);
                    outG = Math.clamp(Math.round(g + delta), 0, 255);
                    outB = Math.clamp(Math.round(b + delta), 0, 255);
                } else {
                    double dr = unitSigned(mix64(base + GOLDEN_GAMMA)) * maxDelta;
                    double dg = unitSigned(mix64(base + GOLDEN_GAMMA * 2L)) * maxDelta;
                    double db = unitSigned(mix64(base + GOLDEN_GAMMA * 3L)) * maxDelta;
                    outR = Math.clamp(Math.round(r + dr), 0, 255);
                    outG = Math.clamp(Math.round(g + dg), 0, 255);
                    outB = Math.clamp(Math.round(b + db), 0, 255);
                }
                dstData[idx] = (a << 24) | (outR << 16) | (outG << 8) | outB;
            }
        });
        return out;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static double unitSigned(long z) {
        return ((z >>> 11) * 0x1.0p-53) * 2.0 - 1.0;
    }
}
