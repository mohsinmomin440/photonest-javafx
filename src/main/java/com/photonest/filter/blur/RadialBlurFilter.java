package com.photonest.filter.blur;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.filter.Filter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Radial spin and zoom blur filter (Algorithm 8).
 *
 * <p>Averages premultiplied bilinearly sampled pixels symmetrically along circular arcs ({@link
 * Mode#SPIN}) or radial rays ({@link Mode#ZOOM}) around {@code (centerX * (w - 1), centerY * (h -
 * 1))} with edge clamping.
 */
public final class RadialBlurFilter implements Filter<RadialBlurFilter.Params> {

    public static final String ID = "filter.radial_blur";
    private static final double MAX_HALF_SPIN_RAD = Math.PI / 4.0;
    private static final double MAX_HALF_ZOOM_SCALE = 0.35;
    private static final int MAX_SPIN_HALF_STEPS = 40;
    private static final int MAX_ZOOM_HALF_STEPS = 32;

    public enum Mode {
        SPIN,
        ZOOM
    }

    public record Params(Mode mode, int amount, double centerX, double centerY) {
        public Params {
            Objects.requireNonNull(mode, "mode");
            amount = Math.clamp(amount, 1, 100);
            centerX = BlurSupport.clampFinite(centerX, 0.0, 1.0, "centerX");
            centerY = BlurSupport.clampFinite(centerY, 0.0, 1.0, "centerY");
        }

        public static Params defaults() {
            return new Params(Mode.SPIN, 15, 0.5, 0.5);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.Choice<>(
                    "mode",
                    "Mode",
                    Mode.class,
                    List.of(Mode.SPIN, Mode.ZOOM),
                    List.of("Spin", "Zoom"),
                    Mode.SPIN),
            new ParamSpec.IntRange("amount", "Amount", 1, 100, 1, 15, false),
            new ParamSpec.DoubleRange("centerX", "Center X", 0.0, 1.0, 0.01, 0.5, false, 2),
            new ParamSpec.DoubleRange("centerY", "Center Y", 0.0, 1.0, 0.01, 0.5, false, 2));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("mode", params.mode().name());
                    map.put("amount", params.amount());
                    map.put("centerX", params.centerX());
                    map.put("centerY", params.centerY());
                    return Map.copyOf(map);
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    Mode mode = parseMode(values);
                    int amount = BlurSupport.intParam(values, "amount", 15);
                    double cx = BlurSupport.doubleParam(values, "centerX", 0.5);
                    double cy = BlurSupport.doubleParam(values, "centerY", 0.5);
                    return new Params(mode, amount, cx, cy);
                }
            };

    private static Mode parseMode(Map<?, ?> values) {
        if (values == null) {
            return Mode.SPIN;
        }
        Object raw = values.get("mode");
        if (raw == null) {
            return Mode.SPIN;
        }
        if (raw instanceof Mode m) {
            return m;
        }
        if (raw instanceof String s) {
            try {
                return Mode.valueOf(s.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Invalid RadialBlur mode: " + s, ex);
            }
        }
        throw new IllegalArgumentException("Invalid RadialBlur mode: " + raw);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Radial Blur";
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
        PixelImage out = new PixelImage(w, h);
        int[] srcData = src.data();
        int[] dstData = out.data();

        if (w == 1 && h == 1) {
            dstData[0] = (srcData[0] >>> 24) == 0 ? 0 : srcData[0];
            return out;
        }

        float[] premul = BlurSupport.toPremultipliedBuffer(src, effective);
        double cx = params.centerX() * (w - 1);
        double cy = params.centerY() * (h - 1);
        double strength = params.amount() / 100.0;
        Mode mode = params.mode();

        if (mode == Mode.SPIN) {
            double maxHalfAngle = strength * MAX_HALF_SPIN_RAD;
            BlurSupport.forEachRow(w, h, effective, y -> processSpinRow(
                    y, w, h, cx, cy, maxHalfAngle, premul, dstData));
        } else {
            double maxHalfZoom = strength * MAX_HALF_ZOOM_SCALE;
            BlurSupport.forEachRow(w, h, effective, y -> processZoomRow(
                    y, w, h, cx, cy, maxHalfZoom, premul, dstData));
        }
        return out;
    }

    private static void processSpinRow(
            int y,
            int w,
            int h,
            double cx,
            double cy,
            double maxHalfAngle,
            float[] premul,
            int[] dstData) {
        int rowBase = y * w;
        double dy = y - cy;
        double[] acc4 = new double[4];
        for (int x = 0; x < w; x++) {
            double dx = x - cx;
            double radius = Math.sqrt(dx * dx + dy * dy);
            if (radius < 1e-6) {
                int p = (rowBase + x) * 4;
                dstData[rowBase + x] = BlurSupport.premulToStraightArgb(
                        premul[p], premul[p + 1], premul[p + 2], premul[p + 3]);
                continue;
            }
            int halfSteps = Math.clamp((int) Math.ceil(radius * maxHalfAngle), 2, MAX_SPIN_HALF_STEPS);
            double dTheta = maxHalfAngle / halfSteps;
            double cosD = Math.cos(dTheta);
            double sinD = Math.sin(dTheta);

            int centerIdx = (rowBase + x) * 4;
            acc4[0] = premul[centerIdx];
            acc4[1] = premul[centerIdx + 1];
            acc4[2] = premul[centerIdx + 2];
            acc4[3] = premul[centerIdx + 3];

            double fx = dx;
            double fy = dy;
            double bx = dx;
            double by = dy;
            for (int step = 1; step <= halfSteps; step++) {
                double nfx = fx * cosD - fy * sinD;
                double nfy = fx * sinD + fy * cosD;
                fx = nfx;
                fy = nfy;
                BlurSupport.accumulatePremulBilinear(premul, w, h, cx + fx, cy + fy, acc4);

                double nbx = bx * cosD + by * sinD;
                double nby = -bx * sinD + by * cosD;
                bx = nbx;
                by = nby;
                BlurSupport.accumulatePremulBilinear(premul, w, h, cx + bx, cy + by, acc4);
            }

            double invCount = 1.0 / (2 * halfSteps + 1);
            dstData[rowBase + x] = BlurSupport.premulToStraightArgb(
                    acc4[0] * invCount, acc4[1] * invCount, acc4[2] * invCount, acc4[3] * invCount);
        }
    }

    private static void processZoomRow(
            int y,
            int w,
            int h,
            double cx,
            double cy,
            double maxHalfZoom,
            float[] premul,
            int[] dstData) {
        int rowBase = y * w;
        double dy = y - cy;
        double[] acc4 = new double[4];
        for (int x = 0; x < w; x++) {
            double dx = x - cx;
            double radius = Math.sqrt(dx * dx + dy * dy);
            if (radius < 1e-6) {
                int p = (rowBase + x) * 4;
                dstData[rowBase + x] = BlurSupport.premulToStraightArgb(
                        premul[p], premul[p + 1], premul[p + 2], premul[p + 3]);
                continue;
            }
            int halfSteps = Math.clamp((int) Math.ceil(radius * maxHalfZoom), 2, MAX_ZOOM_HALF_STEPS);
            double dScale = maxHalfZoom / halfSteps;

            int centerIdx = (rowBase + x) * 4;
            acc4[0] = premul[centerIdx];
            acc4[1] = premul[centerIdx + 1];
            acc4[2] = premul[centerIdx + 2];
            acc4[3] = premul[centerIdx + 3];

            for (int step = 1; step <= halfSteps; step++) {
                double sPlus = 1.0 + step * dScale;
                double sMinus = 1.0 - step * dScale;
                BlurSupport.accumulatePremulBilinear(
                        premul, w, h, cx + dx * sPlus, cy + dy * sPlus, acc4);
                BlurSupport.accumulatePremulBilinear(
                        premul, w, h, cx + dx * sMinus, cy + dy * sMinus, acc4);
            }

            double invCount = 1.0 / (2 * halfSteps + 1);
            dstData[rowBase + x] = BlurSupport.premulToStraightArgb(
                    acc4[0] * invCount, acc4[1] * invCount, acc4[2] * invCount, acc4[3] * invCount);
        }
    }
}
