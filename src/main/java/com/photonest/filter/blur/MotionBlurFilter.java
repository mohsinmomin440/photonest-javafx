package com.photonest.filter.blur;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.filter.Filter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Directional motion blur filter (Algorithm 8).
 *
 * <p>Averages premultiplied samples along a line of length {@code distance} pixels centered on each
 * pixel at {@code angle} degrees using bilinear interpolation with edge clamping.
 */
public final class MotionBlurFilter implements Filter<MotionBlurFilter.Params> {

    public static final String ID = "filter.motion_blur";

    public record Params(double angle, int distance) {
        public Params {
            angle = BlurSupport.clampFinite(angle, -180.0, 180.0, "angle");
            distance = Math.clamp(distance, 1, 200);
        }

        public static Params defaults() {
            return new Params(0.0, 15);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.DoubleRange("angle", "Angle", -180.0, 180.0, 1.0, 0.0, false, 0),
            new ParamSpec.IntRange("distance", "Distance", 1, 200, 1, 15, true));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("angle", params.angle());
                    map.put("distance", params.distance());
                    return Map.copyOf(map);
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    double angle = BlurSupport.doubleParam(values, "angle", 0.0);
                    int distance = BlurSupport.intParam(values, "distance", 15);
                    return new Params(angle, distance);
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Motion Blur";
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

        int w = src.width();
        int h = src.height();
        int distance = params.distance();
        PixelImage out = new PixelImage(w, h);
        int[] srcData = src.data();
        int[] dstData = out.data();

        if (distance == 1 || (w == 1 && h == 1)) {
            BlurSupport.forEachRow(w, h, effective, y -> {
                int rowBase = y * w;
                for (int x = 0; x < w; x++) {
                    int argb = srcData[rowBase + x];
                    dstData[rowBase + x] = (argb >>> 24) == 0 ? 0 : argb;
                }
            });
            return out;
        }

        float[] premul = BlurSupport.toPremultipliedBuffer(src, effective);
        double radians = Math.toRadians(params.angle());
        double dx = Math.cos(radians);
        double dy = Math.sin(radians);
        if (Math.abs(dx) < 1e-12) {
            dx = 0.0;
        }
        if (Math.abs(dy) < 1e-12) {
            dy = 0.0;
        }

        double[] offX = new double[distance];
        double[] offY = new double[distance];
        double center = (distance - 1) * 0.5;
        for (int i = 0; i < distance; i++) {
            double t = i - center;
            offX[i] = t * dx;
            offY[i] = t * dy;
        }
        double invCount = 1.0 / distance;

        BlurSupport.forEachRow(w, h, effective, y -> {
            int rowBase = y * w;
            double[] acc4 = new double[4];
            for (int x = 0; x < w; x++) {
                acc4[0] = 0.0;
                acc4[1] = 0.0;
                acc4[2] = 0.0;
                acc4[3] = 0.0;
                for (int k = 0; k < distance; k++) {
                    BlurSupport.accumulatePremulBilinear(
                            premul, w, h, x + offX[k], y + offY[k], acc4);
                }
                dstData[rowBase + x] = BlurSupport.premulToStraightArgb(
                        acc4[0] * invCount,
                        acc4[1] * invCount,
                        acc4[2] * invCount,
                        acc4[3] * invCount);
            }
        });
        return out;
    }
}
