package com.photonest.filter.blur;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.filter.Filter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Separable premultiplied Gaussian blur filter (Algorithm 8).
 *
 * <p>Operates strictly on premultiplied {@code (a, a*r, a*g, a*b)} values with edge coordinate
 * clamping so transparent regions never produce dark halos. Uses an exact 1D Gaussian kernel for
 * {@code sigma < 8.0} and three O(W * H) running-sum box blurs with Kovesi's optimal odd widths for
 * {@code sigma >= 8.0}.
 */
public final class GaussianBlurFilter implements Filter<GaussianBlurFilter.Params> {

    public static final String ID = "filter.gaussian_blur";
    private static final double BOX_BLUR_SIGMA_THRESHOLD = 8.0;
    private static final int VERTICAL_CHUNK_WIDTH = 256;
    private static final int TARGET_STRIP_TASKS = 64;

    public record Params(double sigma) {
        public Params {
            sigma = BlurSupport.clampFinite(sigma, 0.1, 100.0, "sigma");
        }

        public static Params defaults() {
            return new Params(4.0);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.DoubleRange("sigma", "Sigma", 0.1, 100.0, 0.1, 4.0, true, 1));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    return Map.of("sigma", params.sigma());
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    return new Params(BlurSupport.doubleParam(values, "sigma", 4.0));
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Gaussian Blur";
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
        return gaussianBlurPremultiplied(src, params.sigma(), token);
    }

    /**
     * Applies premultiplied separable Gaussian blur with standard deviation {@code sigma} (clamped
     * to {@code 0.1..100.0}) and returns a new straight-ARGB {@link PixelImage}.
     */
    public static PixelImage gaussianBlurPremultiplied(
            PixelImage src, double sigma, CancelToken token) {
        Objects.requireNonNull(src, "src");
        double clampedSigma = BlurSupport.clampFinite(sigma, 0.1, 100.0, "sigma");
        CancelToken effective = BlurSupport.effectiveToken(token);
        effective.throwIfCancelled();

        PixelImage out = new PixelImage(src.width(), src.height());
        runBlur(src, clampedSigma, effective, out.data());
        return out;
    }

    /**
     * Computes premultiplied Gaussian blur channels {@code (a, a*r, a*g, a*b)} in {@code 0..255}
     * scale as interleaved {@code float[4 * w * h]} without 8-bit intermediate quantization.
     */
    public static float[] gaussianBlurPremultipliedBuffer(
            PixelImage src, double sigma, CancelToken token) {
        Objects.requireNonNull(src, "src");
        double clampedSigma = BlurSupport.clampFinite(sigma, 0.1, 100.0, "sigma");
        CancelToken effective = BlurSupport.effectiveToken(token);
        effective.throwIfCancelled();
        return runBlur(src, clampedSigma, effective, null);
    }

    private static float[] runBlur(
            PixelImage src, double sigma, CancelToken token, int[] dstArgbOrNull) {
        int w = src.width();
        int h = src.height();
        long totalFloats = 4L * w * h;
        if (totalFloats > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Image too large for Gaussian blur: " + w + "x" + h);
        }
        int[] srcData = src.data();
        float[] mid = new float[(int) totalFloats];

        if (sigma < BOX_BLUR_SIGMA_THRESHOLD) {
            double[] kernel = buildGaussianKernel(sigma);
            gaussianHorizontal(srcData, mid, w, h, kernel, token);
            if (dstArgbOrNull != null) {
                gaussianVerticalToArgb(mid, dstArgbOrNull, w, h, kernel, token);
                return null;
            }
            gaussianVerticalInPlace(mid, w, h, kernel, token);
            return mid;
        }

        int[] radii = computeBoxBlurRadii(sigma);
        boxHorizontalThreePass(srcData, mid, w, h, radii, token);
        boxVerticalThreePass(mid, dstArgbOrNull, w, h, radii, token);
        return dstArgbOrNull != null ? null : mid;
    }

    private static void gaussianHorizontal(
            int[] srcData, float[] mid, int w, int h, double[] kernel, CancelToken token) {
        int stripHeight = Math.max(1, (h + TARGET_STRIP_TASKS - 1) / TARGET_STRIP_TASKS);
        int stripCount = (h + stripHeight - 1) / stripHeight;
        long area = (long) w * h;

        BlurSupport.forEachStrip(area, stripCount, 2, token, stripIdx -> {
            int y0 = stripIdx * stripHeight;
            int y1 = Math.min(h, y0 + stripHeight);
            float[] rowPremul = new float[w * 4];
            for (int y = y0; y < y1; y++) {
                token.throwIfCancelled();
                BlurSupport.loadPremulRow(srcData, y * w, rowPremul, 0, w);
                gaussian1D(rowPremul, mid, y * w * 4, w, kernel);
            }
        });
    }

    private static void gaussianVerticalToArgb(
            float[] mid, int[] dstData, int w, int h, double[] kernel, CancelToken token) {
        int radius = (kernel.length - 1) / 2;
        int stripHeight = Math.max(1, (h + TARGET_STRIP_TASKS - 1) / TARGET_STRIP_TASKS);
        int stripCount = (h + stripHeight - 1) / stripHeight;
        long area = (long) w * h;

        BlurSupport.forEachStrip(area, stripCount, 2, token, stripIdx -> {
            int y0 = stripIdx * stripHeight;
            int y1 = Math.min(h, y0 + stripHeight);
            double[] acc = new double[Math.min(w, VERTICAL_CHUNK_WIDTH) * 4];
            for (int y = y0; y < y1; y++) {
                token.throwIfCancelled();
                int dstRow = y * w;
                for (int x0 = 0; x0 < w; x0 += VERTICAL_CHUNK_WIDTH) {
                    int chunkW = Math.min(VERTICAL_CHUNK_WIDTH, w - x0);
                    int accLen = chunkW * 4;
                    for (int i = 0; i < accLen; i++) {
                        acc[i] = 0.0;
                    }
                    for (int k = -radius; k <= radius; k++) {
                        int sy = Math.clamp(y + k, 0, h - 1);
                        double wt = kernel[k + radius];
                        int midBase = (sy * w + x0) * 4;
                        for (int i = 0; i < accLen; i++) {
                            acc[i] += mid[midBase + i] * wt;
                        }
                    }
                    for (int cx = 0; cx < chunkW; cx++) {
                        int ap = cx * 4;
                        dstData[dstRow + x0 + cx] = BlurSupport.premulToStraightArgb(
                                acc[ap], acc[ap + 1], acc[ap + 2], acc[ap + 3]);
                    }
                }
            }
        });
    }

    private static void gaussianVerticalInPlace(
            float[] mid, int w, int h, double[] kernel, CancelToken token) {
        int stripWidth = Math.max(1, (w + TARGET_STRIP_TASKS - 1) / TARGET_STRIP_TASKS);
        int stripCount = (w + stripWidth - 1) / stripWidth;
        long area = (long) w * h;
        int stride = w * 4;

        BlurSupport.forEachStrip(area, stripCount, 2, token, stripIdx -> {
            int x0 = stripIdx * stripWidth;
            int x1 = Math.min(w, x0 + stripWidth);
            float[] colIn = new float[h * 4];
            float[] colOut = new float[h * 4];
            for (int x = x0; x < x1; x++) {
                token.throwIfCancelled();
                gatherColumn(mid, x, h, stride, colIn);
                gaussian1D(colIn, colOut, 0, h, kernel);
                scatterColumn(colOut, mid, x, h, stride);
            }
        });
    }

    private static void boxHorizontalThreePass(
            int[] srcData, float[] mid, int w, int h, int[] radii, CancelToken token) {
        int stripHeight = Math.max(1, (h + TARGET_STRIP_TASKS - 1) / TARGET_STRIP_TASKS);
        int stripCount = (h + stripHeight - 1) / stripHeight;
        long area = (long) w * h;

        BlurSupport.forEachStrip(area, stripCount, 2, token, stripIdx -> {
            int y0 = stripIdx * stripHeight;
            int y1 = Math.min(h, y0 + stripHeight);
            float[] bufA = new float[w * 4];
            float[] bufB = new float[w * 4];
            for (int y = y0; y < y1; y++) {
                token.throwIfCancelled();
                BlurSupport.loadPremulRow(srcData, y * w, bufA, 0, w);
                boxBlur1D(bufA, bufB, 0, w, radii[0]);
                boxBlur1D(bufB, bufA, 0, w, radii[1]);
                boxBlur1D(bufA, mid, y * w * 4, w, radii[2]);
            }
        });
    }

    private static void boxVerticalThreePass(
            float[] mid, int[] dstArgbOrNull, int w, int h, int[] radii, CancelToken token) {
        int stripWidth = Math.max(1, (w + TARGET_STRIP_TASKS - 1) / TARGET_STRIP_TASKS);
        int stripCount = (w + stripWidth - 1) / stripWidth;
        long area = (long) w * h;
        int stride = w * 4;

        BlurSupport.forEachStrip(area, stripCount, 2, token, stripIdx -> {
            int x0 = stripIdx * stripWidth;
            int x1 = Math.min(w, x0 + stripWidth);
            float[] colA = new float[h * 4];
            float[] colB = new float[h * 4];
            for (int x = x0; x < x1; x++) {
                token.throwIfCancelled();
                gatherColumn(mid, x, h, stride, colA);
                boxBlur1D(colA, colB, 0, h, radii[0]);
                boxBlur1D(colB, colA, 0, h, radii[1]);
                boxBlur1D(colA, colB, 0, h, radii[2]);

                if (dstArgbOrNull != null) {
                    int dstIdx = x;
                    for (int y = 0; y < h; y++) {
                        int cp = y * 4;
                        dstArgbOrNull[dstIdx] = BlurSupport.premulToStraightArgb(
                                colB[cp], colB[cp + 1], colB[cp + 2], colB[cp + 3]);
                        dstIdx += w;
                    }
                } else {
                    scatterColumn(colB, mid, x, h, stride);
                }
            }
        });
    }

    private static void gatherColumn(float[] mid, int x, int h, int stride, float[] colOut) {
        int midIdx = x * 4;
        for (int y = 0; y < h; y++) {
            int cp = y * 4;
            colOut[cp] = mid[midIdx];
            colOut[cp + 1] = mid[midIdx + 1];
            colOut[cp + 2] = mid[midIdx + 2];
            colOut[cp + 3] = mid[midIdx + 3];
            midIdx += stride;
        }
    }

    private static void scatterColumn(float[] colIn, float[] mid, int x, int h, int stride) {
        int outIdx = x * 4;
        for (int y = 0; y < h; y++) {
            int cp = y * 4;
            mid[outIdx] = colIn[cp];
            mid[outIdx + 1] = colIn[cp + 1];
            mid[outIdx + 2] = colIn[cp + 2];
            mid[outIdx + 3] = colIn[cp + 3];
            outIdx += stride;
        }
    }

    private static void gaussian1D(
            float[] src, float[] dst, int dstOffset, int len, double[] kernel) {
        int radius = (kernel.length - 1) / 2;
        for (int i = 0; i < len; i++) {
            double sumA = 0.0;
            double sumR = 0.0;
            double sumG = 0.0;
            double sumB = 0.0;
            for (int k = -radius; k <= radius; k++) {
                int s = Math.clamp(i + k, 0, len - 1) * 4;
                double wt = kernel[k + radius];
                sumA += src[s] * wt;
                sumR += src[s + 1] * wt;
                sumG += src[s + 2] * wt;
                sumB += src[s + 3] * wt;
            }
            int dp = dstOffset + i * 4;
            dst[dp] = (float) sumA;
            dst[dp + 1] = (float) sumR;
            dst[dp + 2] = (float) sumG;
            dst[dp + 3] = (float) sumB;
        }
    }

    private static void boxBlur1D(float[] src, float[] dst, int dstOffset, int len, int radius) {
        if (radius <= 0) {
            System.arraycopy(src, 0, dst, dstOffset, len * 4);
            return;
        }
        double invWidth = 1.0 / (2.0 * radius + 1.0);
        double sumA = src[0] * (radius + 1.0);
        double sumR = src[1] * (radius + 1.0);
        double sumG = src[2] * (radius + 1.0);
        double sumB = src[3] * (radius + 1.0);
        for (int k = 1; k <= radius; k++) {
            int p = Math.min(k, len - 1) * 4;
            sumA += src[p];
            sumR += src[p + 1];
            sumG += src[p + 2];
            sumB += src[p + 3];
        }
        dst[dstOffset] = (float) Math.max(0.0, sumA * invWidth);
        dst[dstOffset + 1] = (float) Math.max(0.0, sumR * invWidth);
        dst[dstOffset + 2] = (float) Math.max(0.0, sumG * invWidth);
        dst[dstOffset + 3] = (float) Math.max(0.0, sumB * invWidth);
        for (int i = 1; i < len; i++) {
            int addP = Math.min(i + radius, len - 1) * 4;
            int subP = Math.max(i - 1 - radius, 0) * 4;
            sumA += src[addP] - src[subP];
            sumR += src[addP + 1] - src[subP + 1];
            sumG += src[addP + 2] - src[subP + 2];
            sumB += src[addP + 3] - src[subP + 3];
            int dp = dstOffset + i * 4;
            dst[dp] = (float) Math.max(0.0, sumA * invWidth);
            dst[dp + 1] = (float) Math.max(0.0, sumR * invWidth);
            dst[dp + 2] = (float) Math.max(0.0, sumG * invWidth);
            dst[dp + 3] = (float) Math.max(0.0, sumB * invWidth);
        }
    }

    private static double[] buildGaussianKernel(double sigma) {
        int radius = Math.max(1, (int) Math.ceil(3.0 * sigma));
        double[] kernel = new double[2 * radius + 1];
        double invTwoSigmaSq = 1.0 / (2.0 * sigma * sigma);
        double sum = 0.0;
        for (int i = -radius; i <= radius; i++) {
            double w = Math.exp(-(i * (double) i) * invTwoSigmaSq);
            kernel[i + radius] = w;
            sum += w;
        }
        double invSum = 1.0 / sum;
        for (int i = 0; i < kernel.length; i++) {
            kernel[i] *= invSum;
        }
        return kernel;
    }

    /** Kovesi's optimal odd box widths across 3 passes matching Gaussian variance {@code sigma^2}. */
    private static int[] computeBoxBlurRadii(double sigma) {
        int n = 3;
        double wIdeal = Math.sqrt((12.0 * sigma * sigma / n) + 1.0);
        int wl = (int) Math.floor(wIdeal);
        if ((wl & 1) == 0) {
            wl--;
        }
        int wu = wl + 2;
        double mIdeal = (12.0 * sigma * sigma - n * (double) wl * wl - 4.0 * n * wl - 3.0 * n)
                / (-4.0 * wl - 4.0);
        int m = Math.clamp(Math.round(mIdeal), 0, n);
        int[] radii = new int[n];
        for (int i = 0; i < n; i++) {
            int width = i < m ? wl : wu;
            radii[i] = Math.max(0, (width - 1) / 2);
        }
        return radii;
    }
}
