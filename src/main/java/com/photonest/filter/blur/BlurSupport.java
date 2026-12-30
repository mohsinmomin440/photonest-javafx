package com.photonest.filter.blur;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;

/**
 * Shared premultiplied-channel helpers, parameter codec utilities, and row-parallel execution
 * routines for {@code filter.blur} and {@code filter.effect}.
 *
 * <p>Premultiplied floating-point representation keeps all four channels {@code (a, a*r, a*g, a*b)}
 * in {@code 0..255} scale: {@code a = alpha}, {@code ar = r * (alpha / 255.0)}. Alpha {@code 0}
 * maps to {@code (0, 0, 0, 0)} so transparent pixels never bleed RGB halos into neighbors.
 */
public final class BlurSupport {

    public static final long PARALLEL_AREA_THRESHOLD = 4096L;
    public static final int PARALLEL_HEIGHT_THRESHOLD = 16;

    private BlurSupport() {}

    /** Converts straight ARGB {@link PixelImage} into interleaved premultiplied {@code float[4*w*h]}. */
    public static float[] toPremultipliedBuffer(PixelImage src, CancelToken token) {
        Objects.requireNonNull(src, "src");
        CancelToken effective = effectiveToken(token);
        effective.throwIfCancelled();
        int w = src.width();
        int h = src.height();
        long totalFloats = 4L * w * h;
        if (totalFloats > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Image too large for premultiplied buffer: " + w + "x" + h);
        }
        int[] srcData = src.data();
        float[] premul = new float[(int) totalFloats];
        forEachRow(w, h, effective, y -> loadPremulRow(srcData, y * w, premul, y * w * 4, w));
        return premul;
    }

    /** Converts {@code w} straight ARGB pixels starting at {@code srcRowOffset} into premultiplied floats. */
    public static void loadPremulRow(
            int[] srcData, int srcRowOffset, float[] dstPremul, int dstOffset, int w) {
        int dstIdx = dstOffset;
        for (int x = 0; x < w; x++) {
            int argb = srcData[srcRowOffset + x];
            int a = (argb >>> 24) & 0xFF;
            if (a == 0) {
                dstPremul[dstIdx] = 0f;
                dstPremul[dstIdx + 1] = 0f;
                dstPremul[dstIdx + 2] = 0f;
                dstPremul[dstIdx + 3] = 0f;
            } else {
                float af = a / 255.0f;
                dstPremul[dstIdx] = a;
                dstPremul[dstIdx + 1] = ((argb >>> 16) & 0xFF) * af;
                dstPremul[dstIdx + 2] = ((argb >>> 8) & 0xFF) * af;
                dstPremul[dstIdx + 3] = (argb & 0xFF) * af;
            }
            dstIdx += 4;
        }
    }

    /**
     * Converts premultiplied {@code (a, ar, ag, ab)} in {@code 0..255} scale back to straight 8-bit
     * ARGB. Returns {@code 0} whenever the rounded alpha is {@code 0}.
     */
    public static int premulToStraightArgb(double a, double ar, double ag, double ab) {
        int outA = Math.clamp(Math.round(a), 0, 255);
        if (outA == 0) {
            return 0;
        }
        double invA = 255.0 / a;
        int outR = Math.clamp(Math.round(ar * invA), 0, 255);
        int outG = Math.clamp(Math.round(ag * invA), 0, 255);
        int outB = Math.clamp(Math.round(ab * invA), 0, 255);
        return (outA << 24) | (outR << 16) | (outG << 8) | outB;
    }

    /**
     * Bilinearly samples an interleaved premultiplied {@code float[4*w*h]} buffer at {@code (sx, sy)}
     * with coordinates clamped to {@code [0, w - 1] x [0, h - 1]} and adds {@code (a, ar, ag, ab)}
     * into {@code acc4}.
     */
    public static void accumulatePremulBilinear(
            float[] premul, int w, int h, double sx, double sy, double[] acc4) {
        double cx = Math.clamp(sx, 0.0, w - 1.0);
        double cy = Math.clamp(sy, 0.0, h - 1.0);
        int x0 = (int) Math.floor(cx);
        int y0 = (int) Math.floor(cy);
        int x1 = Math.min(x0 + 1, w - 1);
        int y1 = Math.min(y0 + 1, h - 1);
        double fx = cx - x0;
        double fy = cy - y0;
        double invFx = 1.0 - fx;
        double invFy = 1.0 - fy;

        double w00 = invFx * invFy;
        double w10 = fx * invFy;
        double w01 = invFx * fy;
        double w11 = fx * fy;

        int i00 = (y0 * w + x0) * 4;
        int i10 = (y0 * w + x1) * 4;
        int i01 = (y1 * w + x0) * 4;
        int i11 = (y1 * w + x1) * 4;

        acc4[0] += premul[i00] * w00 + premul[i10] * w10 + premul[i01] * w01 + premul[i11] * w11;
        acc4[1] += premul[i00 + 1] * w00 + premul[i10 + 1] * w10 + premul[i01 + 1] * w01 + premul[i11 + 1] * w11;
        acc4[2] += premul[i00 + 2] * w00 + premul[i10 + 2] * w10 + premul[i01 + 2] * w01 + premul[i11 + 2] * w11;
        acc4[3] += premul[i00 + 3] * w00 + premul[i10 + 3] * w10 + premul[i01 + 3] * w01 + premul[i11 + 3] * w11;
    }

    public static CancelToken effectiveToken(CancelToken token) {
        return token != null ? token : CancelToken.none();
    }

    public static void forEachRow(int width, int height, CancelToken token, IntConsumer rowOp) {
        long area = (long) width * height;
        if (area >= PARALLEL_AREA_THRESHOLD && height >= PARALLEL_HEIGHT_THRESHOLD) {
            IntStream.range(0, height)
                    .parallel()
                    .forEach(y -> {
                        token.throwIfCancelled();
                        rowOp.accept(y);
                    });
        } else {
            for (int y = 0; y < height; y++) {
                token.throwIfCancelled();
                rowOp.accept(y);
            }
        }
    }

    public static void forEachStrip(
            long totalArea, int count, int minTasksForParallel, CancelToken token, IntConsumer stripOp) {
        if (totalArea >= PARALLEL_AREA_THRESHOLD && count >= minTasksForParallel) {
            IntStream.range(0, count)
                    .parallel()
                    .forEach(idx -> {
                        token.throwIfCancelled();
                        stripOp.accept(idx);
                    });
        } else {
            for (int idx = 0; idx < count; idx++) {
                token.throwIfCancelled();
                stripOp.accept(idx);
            }
        }
    }

    public static double clampFinite(double value, double min, double max, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite");
        }
        return Math.clamp(value, min, max);
    }

    public static double doubleParam(Map<?, ?> values, String key, double fallback) {
        if (values == null) {
            return fallback;
        }
        Object raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Number n) {
            double v = n.doubleValue();
            if (!Double.isFinite(v)) {
                throw new IllegalArgumentException("Parameter " + key + " must be finite");
            }
            return v;
        }
        if (raw instanceof String s) {
            try {
                double v = Double.parseDouble(s);
                if (!Double.isFinite(v)) {
                    throw new IllegalArgumentException("Parameter " + key + " must be finite");
                }
                return v;
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("Invalid numeric parameter " + key + ": " + s, ex);
            }
        }
        throw new IllegalArgumentException("Invalid numeric parameter " + key + ": " + raw);
    }

    public static int intParam(Map<?, ?> values, String key, int fallback) {
        if (values == null) {
            return fallback;
        }
        Object raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Integer i) {
            return i;
        }
        if (raw instanceof Long l) {
            return Math.clamp(l, Integer.MIN_VALUE, Integer.MAX_VALUE);
        }
        if (raw instanceof Number n) {
            double v = n.doubleValue();
            if (!Double.isFinite(v)) {
                throw new IllegalArgumentException("Parameter " + key + " must be finite");
            }
            return Math.clamp(Math.round(v), Integer.MIN_VALUE, Integer.MAX_VALUE);
        }
        if (raw instanceof String s) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("Invalid integer parameter " + key + ": " + s, ex);
            }
        }
        throw new IllegalArgumentException("Invalid integer parameter " + key + ": " + raw);
    }

    public static long longParam(Map<?, ?> values, String key, long fallback) {
        if (values == null) {
            return fallback;
        }
        Object raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Long l) {
            return l;
        }
        if (raw instanceof Integer i) {
            return i.longValue();
        }
        if (raw instanceof Number n) {
            double v = n.doubleValue();
            if (!Double.isFinite(v)) {
                throw new IllegalArgumentException("Parameter " + key + " must be finite");
            }
            return Math.round(v);
        }
        if (raw instanceof String s) {
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("Invalid long parameter " + key + ": " + s, ex);
            }
        }
        throw new IllegalArgumentException("Invalid long parameter " + key + ": " + raw);
    }

    public static boolean boolParam(Map<?, ?> values, String key, boolean fallback) {
        if (values == null) {
            return fallback;
        }
        Object raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Boolean b) {
            return b;
        }
        if (raw instanceof String s) {
            if ("true".equalsIgnoreCase(s)) {
                return true;
            }
            if ("false".equalsIgnoreCase(s)) {
                return false;
            }
        }
        throw new IllegalArgumentException("Invalid boolean parameter " + key + ": " + raw);
    }
}
