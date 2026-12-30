package com.photonest.engine;

import com.photonest.core.CancelToken;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import java.util.Objects;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;

/**
 * Image and mask resampling implementing Algorithm 9.
 * Color resampling converts straight ARGB to premultiplied ARGB ({@link Premultiply}),
 * interpolates in premultiplied space so transparent edges never suffer dark halos,
 * and converts back to straight ARGB.
 */
public final class Resampler {

    public enum Method {
        NEAREST,
        BILINEAR,
        BICUBIC,
        AREA_AVERAGE
    }

    private record AxisSpans(int[] startIdx, int[] endIdx, int[] weightOffset, double[] weights) {}

    private static final long PARALLEL_AREA_THRESHOLD = 4096L;
    private static final int PARALLEL_HEIGHT_THRESHOLD = 16;

    private Resampler() {}

    public static PixelImage resample(PixelImage src, int targetW, int targetH, Method method) {
        return resample(src, targetW, targetH, method, CancelToken.none());
    }

    /**
     * Resamples {@code src} to {@code targetW x targetH} without modifying {@code src}.
     */
    public static PixelImage resample(
            PixelImage src, int targetW, int targetH, Method method, CancelToken token) {
        Objects.requireNonNull(src, "src");
        Objects.requireNonNull(method, "method");
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();
        validateTargetDimensions(targetW, targetH);

        int srcW = src.width();
        int srcH = src.height();
        if (srcW == targetW && srcH == targetH) {
            return src.copy();
        }

        PixelImage out = new PixelImage(targetW, targetH);
        int[] dst = out.data();
        if (method == Method.NEAREST) {
            int[] xMap = buildNearestMap(srcW, targetW);
            int[] yMap = buildNearestMap(srcH, targetH);
            int[] srcData = src.data();
            forEachRow(targetW, targetH, effectiveToken, y -> {
                int srcRow = yMap[y] * srcW;
                int dstRow = y * targetW;
                for (int x = 0; x < targetW; x++) {
                    int argb = srcData[srcRow + xMap[x]];
                    dst[dstRow + x] = (argb >>> 24) == 0 ? 0 : argb;
                }
            });
            return out;
        }

        int[] premulSrc = new int[srcW * srcH];
        Premultiply.premultiplyRegion(src, null, premulSrc);
        switch (method) {
            case BILINEAR -> resamplePremulBilinear(premulSrc, srcW, srcH, dst, targetW, targetH, effectiveToken);
            case BICUBIC -> resamplePremulBicubic(premulSrc, srcW, srcH, dst, targetW, targetH, effectiveToken);
            case AREA_AVERAGE -> resamplePremulAreaAverage(premulSrc, srcW, srcH, dst, targetW, targetH, effectiveToken);
            case NEAREST -> throw new IllegalStateException("Unreachable");
        }
        return out;
    }

    public static Mask resampleMask(Mask src, int targetW, int targetH, Method method) {
        return resampleMask(src, targetW, targetH, method, CancelToken.none());
    }

    /**
     * Resamples an 8-bit coverage {@link Mask} to {@code targetW x targetH} without modifying {@code src}.
     */
    public static Mask resampleMask(
            Mask src, int targetW, int targetH, Method method, CancelToken token) {
        Objects.requireNonNull(src, "src");
        Objects.requireNonNull(method, "method");
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();
        validateTargetDimensions(targetW, targetH);

        int srcW = src.width();
        int srcH = src.height();
        if (srcW == targetW && srcH == targetH) {
            return src.copy();
        }

        Mask out = new Mask(targetW, targetH);
        byte[] srcData = src.data();
        byte[] dstData = out.data();
        switch (method) {
            case NEAREST -> {
                int[] xMap = buildNearestMap(srcW, targetW);
                int[] yMap = buildNearestMap(srcH, targetH);
                forEachRow(targetW, targetH, effectiveToken, y -> {
                    int srcRow = yMap[y] * srcW;
                    int dstRow = y * targetW;
                    for (int x = 0; x < targetW; x++) {
                        dstData[dstRow + x] = srcData[srcRow + xMap[x]];
                    }
                });
            }
            case BILINEAR -> resampleMaskSpans(
                    srcData, srcW, srcH, dstData, targetW, targetH,
                    buildBilinearSpans(srcW, targetW), buildBilinearSpans(srcH, targetH), effectiveToken);
            case BICUBIC -> resampleMaskSpans(
                    srcData, srcW, srcH, dstData, targetW, targetH,
                    buildBicubicSpans(srcW, targetW), buildBicubicSpans(srcH, targetH), effectiveToken);
            case AREA_AVERAGE -> resampleMaskSpans(
                    srcData, srcW, srcH, dstData, targetW, targetH,
                    buildAreaOrBilinearSpans(srcW, targetW), buildAreaOrBilinearSpans(srcH, targetH), effectiveToken);
        }
        return out;
    }

    /**
     * Samples a premultiplied {@code srcW x srcH} buffer at fractional source index {@code (sx, sy)},
     * where {@code (0, 0)} is the center of pixel {@code (0, 0)} and taps outside
     * {@code [0..srcW-1, 0..srcH-1]} contribute transparent {@code 0}.
     * Returns packed premultiplied ARGB ({@code INT_ARGB_PRE}).
     */
    public static int samplePremulBoundsTransparent(
            int[] premulSrc, int srcW, int srcH, double sx, double sy, Method method) {
        Objects.requireNonNull(premulSrc, "premulSrc");
        Objects.requireNonNull(method, "method");
        if (srcW <= 0 || srcH <= 0) {
            throw new IllegalArgumentException("Source dimensions must be positive: " + srcW + "x" + srcH);
        }
        if (premulSrc.length < (long) srcW * srcH) {
            throw new IllegalArgumentException("Source buffer too small for " + srcW + "x" + srcH);
        }
        if (!Double.isFinite(sx) || !Double.isFinite(sy)) {
            throw new IllegalArgumentException("Sample coordinates must be finite: (" + sx + ", " + sy + ")");
        }

        return switch (method) {
            case NEAREST -> {
                int ix = (int) Math.floor(sx + 0.5);
                int iy = (int) Math.floor(sy + 0.5);
                yield (ix < 0 || ix >= srcW || iy < 0 || iy >= srcH) ? 0 : premulSrc[iy * srcW + ix];
            }
            case BILINEAR, AREA_AVERAGE -> sampleBilinearTransparent(premulSrc, srcW, srcH, sx, sy);
            case BICUBIC -> sampleBicubicTransparent(premulSrc, srcW, srcH, sx, sy);
        };
    }

    private static int sampleBilinearTransparent(int[] premulSrc, int srcW, int srcH, double sx, double sy) {
        int x0 = (int) Math.floor(sx);
        int y0 = (int) Math.floor(sy);
        int x1 = x0 + 1;
        int y1 = y0 + 1;
        if (x1 < 0 || x0 >= srcW || y1 < 0 || y0 >= srcH) {
            return 0;
        }
        double fx = sx - x0;
        double fy = sy - y0;
        int p00 = (x0 >= 0 && x0 < srcW && y0 >= 0 && y0 < srcH) ? premulSrc[y0 * srcW + x0] : 0;
        int p10 = (x1 >= 0 && x1 < srcW && y0 >= 0 && y0 < srcH) ? premulSrc[y0 * srcW + x1] : 0;
        int p01 = (x0 >= 0 && x0 < srcW && y1 >= 0 && y1 < srcH) ? premulSrc[y1 * srcW + x0] : 0;
        int p11 = (x1 >= 0 && x1 < srcW && y1 >= 0 && y1 < srcH) ? premulSrc[y1 * srcW + x1] : 0;
        return blend4Premul(p00, p10, p01, p11, 1.0 - fx, fx, 1.0 - fy, fy);
    }

    private static int sampleBicubicTransparent(int[] premulSrc, int srcW, int srcH, double sx, double sy) {
        int ix = (int) Math.floor(sx);
        int iy = (int) Math.floor(sy);
        if (ix + 2 < 0 || ix - 1 >= srcW || iy + 2 < 0 || iy - 1 >= srcH) {
            return 0;
        }
        double fx = sx - ix;
        double fy = sy - iy;
        double[] wx = {catmullRomWeight(-1, fx), catmullRomWeight(0, fx), catmullRomWeight(1, fx), catmullRomWeight(2, fx)};
        double[] wy = {catmullRomWeight(-1, fy), catmullRomWeight(0, fy), catmullRomWeight(1, fy), catmullRomWeight(2, fy)};

        double aSum = 0.0;
        double rSum = 0.0;
        double gSum = 0.0;
        double bSum = 0.0;
        for (int dy = 0; dy < 4; dy++) {
            int ty = iy + dy - 1;
            if (ty < 0 || ty >= srcH) {
                continue;
            }
            double rowWeight = wy[dy];
            int rowBase = ty * srcW;
            for (int dx = 0; dx < 4; dx++) {
                int tx = ix + dx - 1;
                if (tx < 0 || tx >= srcW) {
                    continue;
                }
                int p = premulSrc[rowBase + tx];
                if (p == 0) {
                    continue;
                }
                double w = wx[dx] * rowWeight;
                aSum += ((p >>> 24) & 0xFF) * w;
                rSum += ((p >>> 16) & 0xFF) * w;
                gSum += ((p >>> 8) & 0xFF) * w;
                bSum += (p & 0xFF) * w;
            }
        }
        return packClampedPremul(aSum, rSum, gSum, bSum);
    }

    private static void resamplePremulBilinear(
            int[] premulSrc, int srcW, int srcH, int[] dst, int targetW, int targetH, CancelToken token) {
        AxisSpans xSpans = buildBilinearSpans(srcW, targetW);
        AxisSpans ySpans = buildBilinearSpans(srcH, targetH);
        resamplePremulSpans(premulSrc, srcW, dst, targetW, targetH, xSpans, ySpans, token);
    }

    private static void resamplePremulBicubic(
            int[] premulSrc, int srcW, int srcH, int[] dst, int targetW, int targetH, CancelToken token) {
        AxisSpans xSpans = buildBicubicSpans(srcW, targetW);
        AxisSpans ySpans = buildBicubicSpans(srcH, targetH);
        resamplePremulSpans(premulSrc, srcW, dst, targetW, targetH, xSpans, ySpans, token);
    }

    private static void resamplePremulAreaAverage(
            int[] premulSrc, int srcW, int srcH, int[] dst, int targetW, int targetH, CancelToken token) {
        AxisSpans xSpans = buildAreaOrBilinearSpans(srcW, targetW);
        AxisSpans ySpans = buildAreaOrBilinearSpans(srcH, targetH);
        resamplePremulSpans(premulSrc, srcW, dst, targetW, targetH, xSpans, ySpans, token);
    }

    private static void resamplePremulSpans(
            int[] premulSrc,
            int srcW,
            int[] dst,
            int targetW,
            int targetH,
            AxisSpans xSpans,
            AxisSpans ySpans,
            CancelToken token) {
        forEachRow(targetW, targetH, token, y -> {
            int sy0 = ySpans.startIdx[y];
            int sy1 = ySpans.endIdx[y];
            int wyOff = ySpans.weightOffset[y];
            int dstRow = y * targetW;

            for (int x = 0; x < targetW; x++) {
                int sx0 = xSpans.startIdx[x];
                int sx1 = xSpans.endIdx[x];
                int wxOff = xSpans.weightOffset[x];
                double aSum = 0.0;
                double rSum = 0.0;
                double gSum = 0.0;
                double bSum = 0.0;

                for (int sy = sy0; sy <= sy1; sy++) {
                    double wy = ySpans.weights[wyOff + (sy - sy0)];
                    int rowBase = sy * srcW;
                    double rowA = 0.0;
                    double rowR = 0.0;
                    double rowG = 0.0;
                    double rowB = 0.0;
                    for (int sx = sx0; sx <= sx1; sx++) {
                        int p = premulSrc[rowBase + sx];
                        if (p == 0) {
                            continue;
                        }
                        double wx = xSpans.weights[wxOff + (sx - sx0)];
                        rowA += ((p >>> 24) & 0xFF) * wx;
                        rowR += ((p >>> 16) & 0xFF) * wx;
                        rowG += ((p >>> 8) & 0xFF) * wx;
                        rowB += (p & 0xFF) * wx;
                    }
                    aSum += rowA * wy;
                    rSum += rowR * wy;
                    gSum += rowG * wy;
                    bSum += rowB * wy;
                }
                dst[dstRow + x] = Premultiply.toStraight(packClampedPremul(aSum, rSum, gSum, bSum));
            }
        });
    }

    private static void resampleMaskSpans(
            byte[] src,
            int srcW,
            int srcH,
            byte[] dst,
            int targetW,
            int targetH,
            AxisSpans xSpans,
            AxisSpans ySpans,
            CancelToken token) {
        forEachRow(targetW, targetH, token, y -> {
            int sy0 = ySpans.startIdx[y];
            int sy1 = ySpans.endIdx[y];
            int wyOff = ySpans.weightOffset[y];
            int dstRow = y * targetW;

            for (int x = 0; x < targetW; x++) {
                int sx0 = xSpans.startIdx[x];
                int sx1 = xSpans.endIdx[x];
                int wxOff = xSpans.weightOffset[x];
                double sum = 0.0;

                for (int sy = sy0; sy <= sy1; sy++) {
                    double wy = ySpans.weights[wyOff + (sy - sy0)];
                    int rowBase = sy * srcW;
                    double rowSum = 0.0;
                    for (int sx = sx0; sx <= sx1; sx++) {
                        rowSum += (src[rowBase + sx] & 0xFF) * xSpans.weights[wxOff + (sx - sx0)];
                    }
                    sum += rowSum * wy;
                }
                dst[dstRow + x] = (byte) Math.clamp(Math.round(sum), 0, 255);
            }
        });
    }

    private static int blend4Premul(
            int p00, int p10, int p01, int p11, double wx0, double wx1, double wy0, double wy1) {
        if ((p00 | p10 | p01 | p11) == 0) {
            return 0;
        }
        double w00 = wx0 * wy0;
        double w10 = wx1 * wy0;
        double w01 = wx0 * wy1;
        double w11 = wx1 * wy1;
        double a = ((p00 >>> 24) & 0xFF) * w00
                + ((p10 >>> 24) & 0xFF) * w10
                + ((p01 >>> 24) & 0xFF) * w01
                + ((p11 >>> 24) & 0xFF) * w11;
        double r = ((p00 >>> 16) & 0xFF) * w00
                + ((p10 >>> 16) & 0xFF) * w10
                + ((p01 >>> 16) & 0xFF) * w01
                + ((p11 >>> 16) & 0xFF) * w11;
        double g = ((p00 >>> 8) & 0xFF) * w00
                + ((p10 >>> 8) & 0xFF) * w10
                + ((p01 >>> 8) & 0xFF) * w01
                + ((p11 >>> 8) & 0xFF) * w11;
        double b = (p00 & 0xFF) * w00
                + (p10 & 0xFF) * w10
                + (p01 & 0xFF) * w01
                + (p11 & 0xFF) * w11;
        return packClampedPremul(a, r, g, b);
    }

    private static int packClampedPremul(double a, double r, double g, double b) {
        int outA = Math.clamp(Math.round(a), 0, 255);
        if (outA == 0) {
            return 0;
        }
        int outR = Math.clamp(Math.round(r), 0, outA);
        int outG = Math.clamp(Math.round(g), 0, outA);
        int outB = Math.clamp(Math.round(b), 0, outA);
        return (outA << 24) | (outR << 16) | (outG << 8) | outB;
    }

    private static int[] buildNearestMap(int srcLen, int dstLen) {
        int[] map = new int[dstLen];
        for (int i = 0; i < dstLen; i++) {
            map[i] = Math.clamp((int) Math.floor((i + 0.5) * srcLen / dstLen), 0, srcLen - 1);
        }
        return map;
    }

    private static AxisSpans buildBilinearSpans(int srcLen, int dstLen) {
        int[] startIdx = new int[dstLen];
        int[] endIdx = new int[dstLen];
        int[] weightOffset = new int[dstLen];
        double[] weights = new double[dstLen * 2];
        for (int i = 0; i < dstLen; i++) {
            double s = (i + 0.5) * srcLen / dstLen - 0.5;
            int s0 = (int) Math.floor(s);
            double f = s - s0;
            int cs0 = Math.clamp(s0, 0, srcLen - 1);
            int cs1 = Math.clamp(s0 + 1, 0, srcLen - 1);
            int off = i * 2;
            weightOffset[i] = off;
            if (cs0 == cs1) {
                startIdx[i] = cs0;
                endIdx[i] = cs0;
                weights[off] = 1.0;
            } else {
                startIdx[i] = cs0;
                endIdx[i] = cs1;
                weights[off] = 1.0 - f;
                weights[off + 1] = f;
            }
        }
        return new AxisSpans(startIdx, endIdx, weightOffset, weights);
    }

    private static AxisSpans buildBicubicSpans(int srcLen, int dstLen) {
        int[] startIdx = new int[dstLen];
        int[] endIdx = new int[dstLen];
        int[] weightOffset = new int[dstLen];
        int used = 0;
        if (srcLen == 1) {
            double[] oneW = new double[dstLen];
            for (int i = 0; i < dstLen; i++) {
                weightOffset[i] = i;
                oneW[i] = 1.0;
            }
            return new AxisSpans(startIdx, endIdx, weightOffset, oneW);
        }

        // Accumulate clamped taps into contiguous [minTap..maxTap] spans so edge clamping combines cleanly.
        double[] allWeights = new double[dstLen * 4];
        for (int i = 0; i < dstLen; i++) {
            double s = (i + 0.5) * srcLen / dstLen - 0.5;
            int base = (int) Math.floor(s);
            double f = s - base;
            int t0 = Math.clamp(base - 1, 0, srcLen - 1);
            int t1 = Math.clamp(base, 0, srcLen - 1);
            int t2 = Math.clamp(base + 1, 0, srcLen - 1);
            int t3 = Math.clamp(base + 2, 0, srcLen - 1);
            int minT = Math.min(Math.min(t0, t1), Math.min(t2, t3));
            int maxT = Math.max(Math.max(t0, t1), Math.max(t2, t3));
            startIdx[i] = minT;
            endIdx[i] = maxT;
            weightOffset[i] = used;
            int spanLen = maxT - minT + 1;
            for (int k = used; k < used + spanLen; k++) {
                allWeights[k] = 0.0;
            }
            allWeights[used + (t0 - minT)] += catmullRomWeight(-1, f);
            allWeights[used + (t1 - minT)] += catmullRomWeight(0, f);
            allWeights[used + (t2 - minT)] += catmullRomWeight(1, f);
            allWeights[used + (t3 - minT)] += catmullRomWeight(2, f);
            used += spanLen;
        }
        double[] trimmed = new double[used];
        System.arraycopy(allWeights, 0, trimmed, 0, used);
        return new AxisSpans(startIdx, endIdx, weightOffset, trimmed);
    }

    private static AxisSpans buildAreaOrBilinearSpans(int srcLen, int dstLen) {
        if (dstLen > srcLen) {
            return buildBilinearSpans(srcLen, dstLen);
        }
        int[] startIdx = new int[dstLen];
        int[] endIdx = new int[dstLen];
        int[] weightOffset = new int[dstLen];
        int totalWeights = 0;
        double scale = (double) srcLen / dstLen;
        for (int i = 0; i < dstLen; i++) {
            double left = i * scale;
            double right = Math.min(srcLen, (i + 1) * scale);
            int s0 = Math.clamp((int) Math.floor(left), 0, srcLen - 1);
            int s1 = Math.clamp((int) Math.ceil(right) - 1, s0, srcLen - 1);
            startIdx[i] = s0;
            endIdx[i] = s1;
            weightOffset[i] = totalWeights;
            totalWeights += (s1 - s0 + 1);
        }

        double[] weights = new double[totalWeights];
        for (int i = 0; i < dstLen; i++) {
            double left = i * scale;
            double right = Math.min(srcLen, (i + 1) * scale);
            int s0 = startIdx[i];
            int s1 = endIdx[i];
            int off = weightOffset[i];
            double sum = 0.0;
            for (int s = s0; s <= s1; s++) {
                double overlap = Math.max(0.0, Math.min(s + 1.0, right) - Math.max(s, left));
                weights[off + (s - s0)] = overlap;
                sum += overlap;
            }
            if (sum > 0.0) {
                double inv = 1.0 / sum;
                for (int k = 0; k <= s1 - s0; k++) {
                    weights[off + k] *= inv;
                }
            } else {
                weights[off] = 1.0;
            }
        }
        return new AxisSpans(startIdx, endIdx, weightOffset, weights);
    }

    private static double catmullRomWeight(int offset, double f) {
        double t = Math.abs(offset - f);
        if (t < 1.0) {
            return (1.5 * t - 2.5) * t * t + 1.0;
        }
        if (t < 2.0) {
            return ((-0.5 * t + 2.5) * t - 4.0) * t + 2.0;
        }
        return 0.0;
    }

    private static void forEachRow(int width, int height, CancelToken token, IntConsumer rowOp) {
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

    private static void validateTargetDimensions(int targetW, int targetH) {
        if (targetW <= 0 || targetH <= 0) {
            throw new IllegalArgumentException(
                    "Target dimensions must be positive: " + targetW + "x" + targetH);
        }
        if ((long) targetW * targetH > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "Target size exceeds array capacity: " + targetW + "x" + targetH);
        }
    }
}
