package com.photonest.selection;

import com.photonest.core.CancelToken;
import com.photonest.core.Mask;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.Resampler;
import java.util.Objects;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;

/**
 * Boolean combination and morphological/blur operations on immutable {@link Selection} objects
 * (Algorithm 6). Every empty result produces a non-null {@link Selection#empty(int, int)} rather
 * than {@code null} (which in {@code Document} means "everything selected").
 */
public final class SelectionOps {

    public enum CombineMode {
        NEW,
        ADD,
        SUBTRACT,
        INTERSECT
    }

    private static final long PARALLEL_AREA_THRESHOLD = 4096L;
    private static final int PARALLEL_HEIGHT_THRESHOLD = 16;
    private static final double BOX_BLUR_SIGMA_THRESHOLD = 8.0;
    private static final int GRAYSCALE_BOX_OPTIMIZATION_THRESHOLD = 4;
    private static final int EDT_INF_1D = 16385;
    private static final int EDT_INF_SQ = EDT_INF_1D * EDT_INF_1D;

    private SelectionOps() {}

    /**
     * Combines {@code existing} (nullable; {@code null} means no active selection yet for {@code NEW}/
     * {@code ADD}/{@code SUBTRACT}, or full canvas for {@code INTERSECT}) with {@code incoming} inside
     * a {@code docW x docH} document. Never returns {@code null}.
     */
    public static Selection combine(
            Selection existing, Selection incoming, CombineMode mode, int docW, int docH) {
        Objects.requireNonNull(mode, "mode");
        validateDimensions(docW, docH);

        if (mode == CombineMode.NEW) {
            return normalizeToDoc(incoming, docW, docH);
        }
        if (existing == null) {
            return switch (mode) {
                case NEW, ADD, INTERSECT -> normalizeToDoc(incoming, docW, docH);
                case SUBTRACT -> Selection.empty(docW, docH);
            };
        }
        if (incoming == null || incoming.isEmpty()) {
            return switch (mode) {
                case NEW, INTERSECT -> Selection.empty(docW, docH);
                case ADD, SUBTRACT -> normalizeToDoc(existing, docW, docH);
            };
        }

        Mask out = new Mask(docW, docH);
        byte[] dst = out.data();
        forEachRow(docW, docH, CancelToken.none(), y -> {
            int rowBase = y * docW;
            for (int x = 0; x < docW; x++) {
                int a = existing.coverage(x, y);
                int b = incoming.coverage(x, y);
                int v = switch (mode) {
                    case NEW -> b;
                    case ADD -> Math.max(a, b);
                    case SUBTRACT -> Math.min(a, 255 - b);
                    case INTERSECT -> Math.min(a, b);
                };
                dst[rowBase + x] = (byte) v;
            }
        });
        return new Selection(out);
    }

    public static Selection add(Selection existing, Selection incoming, int docW, int docH) {
        return combine(existing, incoming, CombineMode.ADD, docW, docH);
    }

    public static Selection subtract(Selection existing, Selection incoming, int docW, int docH) {
        return combine(existing, incoming, CombineMode.SUBTRACT, docW, docH);
    }

    public static Selection intersect(Selection existing, Selection incoming, int docW, int docH) {
        return combine(existing, incoming, CombineMode.INTERSECT, docW, docH);
    }

    public static Selection selectAll(int docW, int docH) {
        validateDimensions(docW, docH);
        return new Selection(Mask.filled(docW, docH, 255));
    }

    /**
     * Inverts coverage ({@code 255 - a}). When {@code current == null} ("everything selected"),
     * returns {@link Selection#empty(int, int)}.
     */
    public static Selection invert(Selection current, int docW, int docH) {
        validateDimensions(docW, docH);
        if (current == null) {
            return Selection.empty(docW, docH);
        }
        Mask out = new Mask(docW, docH);
        byte[] dst = out.data();
        forEachRow(docW, docH, CancelToken.none(), y -> {
            int rowBase = y * docW;
            for (int x = 0; x < docW; x++) {
                dst[rowBase + x] = (byte) (255 - current.coverage(x, y));
            }
        });
        return new Selection(out);
    }

    /**
     * Feathers {@code current} using a separable Gaussian blur of standard deviation {@code radius}
     * (switching to three running-sum box blurs when {@code radius >= 8.0}) with edge clamping.
     * Returns {@code null} when {@code current == null}.
     */
    public static Selection feather(Selection current, double radius) {
        return feather(current, radius, CancelToken.none());
    }

    /**
     * Cancellation-aware overload of {@link #feather(Selection, double)}.
     */
    public static Selection feather(Selection current, double radius, CancelToken token) {
        if (!Double.isFinite(radius) || radius < 0.0) {
            throw new IllegalArgumentException("Feather radius must be finite and >= 0: " + radius);
        }
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();
        if (current == null || current.isEmpty() || radius == 0.0) {
            return current;
        }

        int w = current.width();
        int h = current.height();
        float[] initBuf = new float[w * h];
        float[] scratchBuf = new float[w * h];

        forEachRow(w, h, effectiveToken, y -> {
            byte[] rowBytes = new byte[w];
            current.copyRow(y, 0, w, rowBytes, 0);
            int rowBase = y * w;
            for (int x = 0; x < w; x++) {
                initBuf[rowBase + x] = rowBytes[x] & 0xFF;
            }
        });

        if (radius < BOX_BLUR_SIGMA_THRESHOLD) {
            double[] kernel = buildGaussianKernel(radius);
            int kRadius = (kernel.length - 1) / 2;

            forEachRow(w, h, effectiveToken, y -> {
                int rowBase = y * w;
                for (int x = 0; x < w; x++) {
                    double sum = 0.0;
                    for (int k = -kRadius; k <= kRadius; k++) {
                        int sx = Math.clamp(x + k, 0, w - 1);
                        sum += initBuf[rowBase + sx] * kernel[k + kRadius];
                    }
                    scratchBuf[rowBase + x] = (float) sum;
                }
            });

            Mask out = new Mask(w, h);
            byte[] dst = out.data();
            forEachRow(w, h, effectiveToken, y -> {
                int rowBase = y * w;
                for (int x = 0; x < w; x++) {
                    double sum = 0.0;
                    for (int k = -kRadius; k <= kRadius; k++) {
                        int sy = Math.clamp(y + k, 0, h - 1);
                        sum += scratchBuf[sy * w + x] * kernel[k + kRadius];
                    }
                    dst[rowBase + x] = (byte) Math.clamp(Math.round(sum), 0, 255);
                }
            });
            return new Selection(out);
        }

        float[] bufA = initBuf;
        float[] bufB = scratchBuf;
        int[] boxRadii = computeBoxBlurRadii(radius);
        for (int r : boxRadii) {
            boxBlurHorizontal(bufA, bufB, w, h, r, effectiveToken);
            float[] tmp = bufA;
            bufA = bufB;
            bufB = tmp;
        }
        for (int r : boxRadii) {
            boxBlurVertical(bufA, bufB, w, h, r, effectiveToken);
            float[] tmp = bufA;
            bufA = bufB;
            bufB = tmp;
        }

        Mask out = new Mask(w, h);
        byte[] dst = out.data();
        float[] finalBuf = bufA;
        forEachRow(w, h, effectiveToken, y -> {
            int rowBase = y * w;
            for (int x = 0; x < w; x++) {
                dst[rowBase + x] = (byte) Math.clamp(Math.round(finalBuf[rowBase + x]), 0, 255);
            }
        });
        return new Selection(out);
    }

    /**
     * Dilates {@code current} with a circular disk of integer {@code radius >= 1}.
     */
    public static Selection expand(Selection current, int radius) {
        return expand(current, radius, CancelToken.none());
    }

    /**
     * Cancellation-aware overload of {@link #expand(Selection, int)} using O(W * H) exact
     * Euclidean distance transform for binary masks and sliding-window bounds pruning for soft masks.
     */
    public static Selection expand(Selection current, int radius, CancelToken token) {
        if (radius < 1) {
            throw new IllegalArgumentException("Expand radius must be >= 1: " + radius);
        }
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();
        if (current == null || current.isEmpty()) {
            return current;
        }

        int w = current.width();
        int h = current.height();
        Rect srcBounds = current.bounds();
        Rect targetRect = srcBounds.expand(radius).intersect(new Rect(0, 0, w, h));
        if (targetRect.isEmpty()) {
            return Selection.empty(w, h);
        }

        Mask srcMask = current.mask();
        byte[] src = srcMask.data();
        Mask out = new Mask(w, h);
        byte[] dst = out.data();

        if (isBinaryMask(src, w, srcBounds)) {
            dilateBinaryEdt(src, w, srcBounds, targetRect, radius, dst, effectiveToken);
            return new Selection(out);
        }

        int[] halfWidths = buildCircleHalfWidths(radius);
        int startX = targetRect.x();
        int endX = targetRect.right();
        int startY = targetRect.y();
        int spanH = targetRect.height();

        byte[] outBox = null;
        byte[] inBox = null;
        if (radius >= GRAYSCALE_BOX_OPTIMIZATION_THRESHOLD) {
            outBox = boxExtrema(src, w, h, targetRect, radius, true, effectiveToken);
            int inR = (int) Math.floor(radius / Math.sqrt(2.0));
            inBox = inR >= 1 ? boxExtrema(src, w, h, targetRect, inR, true, effectiveToken) : null;
        }
        byte[] finalOutBox = outBox;
        byte[] finalInBox = inBox;
        int targetW = targetRect.width();

        forEachRowOffset(startY, spanH, targetRect.width(), effectiveToken, y -> {
            int rowBase = y * w;
            int localRowBase = (y - startY) * targetW;
            int dyMin = Math.max(-radius, srcBounds.y() - y);
            int dyMax = Math.min(radius, srcBounds.bottom() - 1 - y);
            for (int x = startX; x < endX; x++) {
                int centerVal = src[rowBase + x] & 0xFF;
                if (centerVal == 255) {
                    dst[rowBase + x] = (byte) 255;
                    continue;
                }
                if (finalOutBox != null) {
                    int boxMax = finalOutBox[localRowBase + (x - startX)] & 0xFF;
                    if (boxMax <= centerVal) {
                        dst[rowBase + x] = (byte) centerVal;
                        continue;
                    }
                    if (finalInBox != null && (finalInBox[localRowBase + (x - startX)] & 0xFF) == boxMax) {
                        dst[rowBase + x] = (byte) boxMax;
                        continue;
                    }
                }
                int maxVal = centerVal;
                for (int dy = dyMin; dy <= dyMax && maxVal < 255; dy++) {
                    int hw = halfWidths[Math.abs(dy)];
                    int sx0 = Math.max(srcBounds.x(), x - hw);
                    int sx1 = Math.min(srcBounds.right() - 1, x + hw);
                    if (sx0 > sx1) {
                        continue;
                    }
                    int sRowBase = (y + dy) * w;
                    for (int sx = sx0; sx <= sx1; sx++) {
                        int val = src[sRowBase + sx] & 0xFF;
                        if (val > maxVal) {
                            maxVal = val;
                            if (maxVal == 255) {
                                break;
                            }
                        }
                    }
                }
                dst[rowBase + x] = (byte) maxVal;
            }
        });
        return new Selection(out);
    }

    /**
     * Erodes {@code current} with a circular disk of integer {@code radius >= 1},
     * treating coordinates outside the document bounds as {@code 0} so edges contract inward cleanly.
     */
    public static Selection contract(Selection current, int radius) {
        return contract(current, radius, CancelToken.none());
    }

    /**
     * Cancellation-aware overload of {@link #contract(Selection, int)} using O(W * H) exact
     * Euclidean distance transform for binary masks and sliding-window bounds pruning for soft masks.
     */
    public static Selection contract(Selection current, int radius, CancelToken token) {
        if (radius < 1) {
            throw new IllegalArgumentException("Contract radius must be >= 1: " + radius);
        }
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();
        if (current == null || current.isEmpty()) {
            return current;
        }

        int w = current.width();
        int h = current.height();
        if (2L * radius >= w || 2L * radius >= h) {
            return Selection.empty(w, h);
        }

        Rect safeInterior = new Rect(radius, radius, w - 2 * radius, h - 2 * radius);
        Rect scanRect = current.bounds().intersect(safeInterior);
        if (scanRect.isEmpty()) {
            return Selection.empty(w, h);
        }

        Mask srcMask = current.mask();
        byte[] src = srcMask.data();
        Mask out = new Mask(w, h);
        byte[] dst = out.data();

        if (isBinaryMask(src, w, current.bounds())) {
            erodeBinaryEdt(src, w, scanRect, radius, dst, effectiveToken);
            return new Selection(out);
        }

        int[] halfWidths = buildCircleHalfWidths(radius);
        int startX = scanRect.x();
        int endX = scanRect.right();
        int startY = scanRect.y();
        int spanH = scanRect.height();

        byte[] outBox = null;
        byte[] inBox = null;
        if (radius >= GRAYSCALE_BOX_OPTIMIZATION_THRESHOLD) {
            outBox = boxExtrema(src, w, h, scanRect, radius, false, effectiveToken);
            int inR = (int) Math.floor(radius / Math.sqrt(2.0));
            inBox = inR >= 1 ? boxExtrema(src, w, h, scanRect, inR, false, effectiveToken) : null;
        }
        byte[] finalOutBox = outBox;
        byte[] finalInBox = inBox;
        int scanW = scanRect.width();

        forEachRowOffset(startY, spanH, scanRect.width(), effectiveToken, y -> {
            int rowBase = y * w;
            int localRowBase = (y - startY) * scanW;
            for (int x = startX; x < endX; x++) {
                int centerVal = src[rowBase + x] & 0xFF;
                if (centerVal == 0) {
                    continue;
                }
                if (finalOutBox != null) {
                    int boxMin = finalOutBox[localRowBase + (x - startX)] & 0xFF;
                    if (boxMin >= centerVal) {
                        dst[rowBase + x] = (byte) centerVal;
                        continue;
                    }
                    if (finalInBox != null && (finalInBox[localRowBase + (x - startX)] & 0xFF) == boxMin) {
                        dst[rowBase + x] = (byte) boxMin;
                        continue;
                    }
                }
                int minVal = centerVal;
                for (int dy = -radius; dy <= radius && minVal > 0; dy++) {
                    int hw = halfWidths[Math.abs(dy)];
                    int sRowBase = (y + dy) * w;
                    int sx0 = x - hw;
                    int sx1 = x + hw;
                    for (int sx = sx0; sx <= sx1; sx++) {
                        int val = src[sRowBase + sx] & 0xFF;
                        if (val < minVal) {
                            minVal = val;
                            if (minVal == 0) {
                                break;
                            }
                        }
                    }
                }
                dst[rowBase + x] = (byte) minVal;
            }
        });
        return new Selection(out);
    }

    /**
     * Translates {@code current} by {@code (dx, dy)} inside a {@code newW x newH} document,
     * preserving {@code null} ("everything selected").
     */
    public static Selection translate(Selection current, int dx, int dy, int newW, int newH) {
        validateDimensions(newW, newH);
        if (current == null) {
            return null;
        }
        if (current.isEmpty()) {
            return Selection.empty(newW, newH);
        }

        Rect shiftedBounds = current.bounds().translate(dx, dy).intersect(new Rect(0, 0, newW, newH));
        if (shiftedBounds.isEmpty()) {
            return Selection.empty(newW, newH);
        }

        Mask out = new Mask(newW, newH);
        byte[] dst = out.data();
        int copyW = shiftedBounds.width();
        int dstStartX = shiftedBounds.x();
        int srcStartX = dstStartX - dx;
        for (int row = 0; row < shiftedBounds.height(); row++) {
            int dstY = shiftedBounds.y() + row;
            int srcY = dstY - dy;
            current.copyRow(srcY, srcStartX, copyW, dst, dstY * newW + dstStartX);
        }
        return new Selection(out);
    }

    /**
     * Crops {@code current} to {@code cropRect}, preserving {@code null} ("everything selected").
     */
    public static Selection crop(Selection current, Rect cropRect) {
        Objects.requireNonNull(cropRect, "cropRect");
        if (cropRect.isEmpty()) {
            throw new IllegalArgumentException("Crop rectangle must not be empty: " + cropRect);
        }
        return translate(current, -cropRect.x(), -cropRect.y(), cropRect.width(), cropRect.height());
    }

    public static Selection resize(Selection current, int newW, int newH, CancelToken token) {
        if (current == null) {
            validateDimensions(newW, newH);
            if (token != null) {
                token.throwIfCancelled();
            }
            return null;
        }
        Resampler.Method method = (newW < current.width() || newH < current.height())
                ? Resampler.Method.AREA_AVERAGE
                : Resampler.Method.BILINEAR;
        return resize(current, newW, newH, method, token);
    }

    public static Selection resize(
            Selection current, int newW, int newH, Resampler.Method method, CancelToken token) {
        Objects.requireNonNull(method, "method");
        validateDimensions(newW, newH);
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();
        if (current == null) {
            return null;
        }
        if (current.isEmpty()) {
            return Selection.empty(newW, newH);
        }
        Mask resampled = Resampler.resampleMask(current.mask(), newW, newH, method, effectiveToken);
        return new Selection(resampled);
    }

    private static Selection normalizeToDoc(Selection sel, int docW, int docH) {
        if (sel == null || sel.isEmpty()) {
            return Selection.empty(docW, docH);
        }
        if (sel.width() == docW && sel.height() == docH) {
            return sel;
        }
        return translate(sel, 0, 0, docW, docH);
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

    /**
     * Kovesi's box-size selection matching Gaussian variance {@code sigma^2} across 3 box passes.
     */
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

    private static void boxBlurHorizontal(
            float[] src, float[] dst, int w, int h, int radius, CancelToken token) {
        if (radius <= 0) {
            System.arraycopy(src, 0, dst, 0, w * h);
            return;
        }
        double invWidth = 1.0 / (2.0 * radius + 1.0);
        forEachRow(w, h, token, y -> {
            int rowBase = y * w;
            double sum = src[rowBase] * (radius + 1.0);
            for (int k = 1; k <= radius; k++) {
                sum += src[rowBase + Math.min(k, w - 1)];
            }
            dst[rowBase] = (float) (sum * invWidth);
            for (int x = 1; x < w; x++) {
                int addIdx = Math.min(x + radius, w - 1);
                int subIdx = Math.max(x - 1 - radius, 0);
                sum += src[rowBase + addIdx] - src[rowBase + subIdx];
                dst[rowBase + x] = (float) (sum * invWidth);
            }
        });
    }

    private static void boxBlurVertical(
            float[] src, float[] dst, int w, int h, int radius, CancelToken token) {
        if (radius <= 0) {
            System.arraycopy(src, 0, dst, 0, w * h);
            return;
        }
        double invWidth = 1.0 / (2.0 * radius + 1.0);
        final int tileW = 64;
        int tileCount = (w + tileW - 1) / tileW;
        long area = (long) w * h;
        IntConsumer processTile = tileIdx -> {
            token.throwIfCancelled();
            int x0 = tileIdx * tileW;
            int x1 = Math.min(w, x0 + tileW);
            for (int x = x0; x < x1; x++) {
                double sum = src[x] * (radius + 1.0);
                for (int k = 1; k <= radius; k++) {
                    int sy = Math.min(k, h - 1);
                    sum += src[sy * w + x];
                }
                dst[x] = (float) (sum * invWidth);
                for (int y = 1; y < h; y++) {
                    int addY = Math.min(y + radius, h - 1);
                    int subY = Math.max(y - 1 - radius, 0);
                    sum += src[addY * w + x] - src[subY * w + x];
                    dst[y * w + x] = (float) (sum * invWidth);
                }
            }
        };
        if (area >= PARALLEL_AREA_THRESHOLD && tileCount >= 2) {
            IntStream.range(0, tileCount).parallel().forEach(processTile);
        } else {
            for (int t = 0; t < tileCount; t++) {
                processTile.accept(t);
            }
        }
    }

    private static boolean isBinaryMask(byte[] src, int w, Rect bounds) {
        int x0 = bounds.x();
        int x1 = bounds.right();
        int y0 = bounds.y();
        int y1 = bounds.bottom();
        for (int y = y0; y < y1; y++) {
            int rowBase = y * w;
            for (int x = x0; x < x1; x++) {
                int v = src[rowBase + x] & 0xFF;
                if (v != 0 && v != 255) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void dilateBinaryEdt(
            byte[] src,
            int w,
            Rect srcBounds,
            Rect targetRect,
            int radius,
            byte[] dst,
            CancelToken token) {
        int srcX = srcBounds.x();
        int srcY = srcBounds.y();
        int srcH = srcBounds.height();
        int targetX = targetRect.x();
        int targetY = targetRect.y();
        int targetW = targetRect.width();
        int targetH = targetRect.height();
        int inf1D = Math.min(Math.max(targetW, radius) + 1, EDT_INF_1D);
        int[] gx = new int[targetW * srcH];

        forEachRow(targetW, srcH, token, ry -> {
            int sy = srcY + ry;
            int sRow = sy * w;
            int gRow = ry * targetW;
            int d = inf1D;
            for (int tx = 0; tx < targetW; tx++) {
                int x = targetX + tx;
                if (x >= srcX && x < srcBounds.right() && (src[sRow + x] & 0xFF) == 255) {
                    d = 0;
                } else if (d < inf1D) {
                    d++;
                }
                gx[gRow + tx] = d;
            }
            d = inf1D;
            for (int tx = targetW - 1; tx >= 0; tx--) {
                int x = targetX + tx;
                if (x >= srcX && x < srcBounds.right() && (src[sRow + x] & 0xFF) == 255) {
                    d = 0;
                } else if (d < inf1D) {
                    d++;
                }
                int minD = Math.min(gx[gRow + tx], d);
                gx[gRow + tx] = minD >= inf1D ? EDT_INF_SQ : minD * minD;
            }
        });

        long rSq = (long) radius * radius;
        forEachRange((long) targetW * targetH, targetW, token, tx -> {
            int[] v = new int[srcH];
            double[] z = new double[srcH + 1];
            int k = buildParabolaHull(gx, targetW, tx, srcY, srcH, v, z);
            if (k < 0) {
                return;
            }
            int x = targetX + tx;
            int p = 0;
            for (int y = targetY; y < targetY + targetH; y++) {
                while (z[p + 1] < y) {
                    p++;
                }
                int r = v[p];
                long distSq = (long) (y - r) * (y - r) + gx[(r - srcY) * targetW + tx];
                if (distSq <= rSq) {
                    dst[y * w + x] = (byte) 255;
                }
            }
        });
    }

    private static void erodeBinaryEdt(
            byte[] src,
            int w,
            Rect scanRect,
            int radius,
            byte[] dst,
            CancelToken token) {
        int bandX = scanRect.x() - radius;
        int bandY = scanRect.y() - radius;
        int bandW = scanRect.width() + 2 * radius;
        int bandH = scanRect.height() + 2 * radius;
        int inf1D = Math.min(Math.max(bandW, radius) + 1, EDT_INF_1D);
        int[] gx = new int[bandW * bandH];

        forEachRow(bandW, bandH, token, ry -> {
            int sy = bandY + ry;
            int sRow = sy * w;
            int gRow = ry * bandW;
            int d = inf1D;
            for (int tx = 0; tx < bandW; tx++) {
                int x = bandX + tx;
                if ((src[sRow + x] & 0xFF) == 0) {
                    d = 0;
                } else if (d < inf1D) {
                    d++;
                }
                gx[gRow + tx] = d;
            }
            d = inf1D;
            for (int tx = bandW - 1; tx >= 0; tx--) {
                int x = bandX + tx;
                if ((src[sRow + x] & 0xFF) == 0) {
                    d = 0;
                } else if (d < inf1D) {
                    d++;
                }
                int minD = Math.min(gx[gRow + tx], d);
                gx[gRow + tx] = minD >= inf1D ? EDT_INF_SQ : minD * minD;
            }
        });

        long rSq = (long) radius * radius;
        int scanW = scanRect.width();
        int scanH = scanRect.height();
        int scanY = scanRect.y();
        forEachRange((long) scanW * scanH, scanW, token, col -> {
            int tx = radius + col;
            int x = bandX + tx;
            int[] v = new int[bandH];
            double[] z = new double[bandH + 1];
            int k = buildParabolaHull(gx, bandW, tx, bandY, bandH, v, z);
            if (k < 0) {
                for (int y = scanY; y < scanY + scanH; y++) {
                    dst[y * w + x] = (byte) 255;
                }
                return;
            }
            int p = 0;
            for (int y = scanY; y < scanY + scanH; y++) {
                while (z[p + 1] < y) {
                    p++;
                }
                int r = v[p];
                long distSq = (long) (y - r) * (y - r) + gx[(r - bandY) * bandW + tx];
                if (distSq > rSq) {
                    dst[y * w + x] = (byte) 255;
                }
            }
        });
    }

    private static int buildParabolaHull(
            int[] gx, int stride, int tx, int originY, int count, int[] v, double[] z) {
        int k = -1;
        for (int ry = 0; ry < count; ry++) {
            int gq = gx[ry * stride + tx];
            if (gq >= EDT_INF_SQ) {
                continue;
            }
            int q = originY + ry;
            if (k < 0) {
                k = 0;
                v[0] = q;
                z[0] = Double.NEGATIVE_INFINITY;
                z[1] = Double.POSITIVE_INFINITY;
                continue;
            }
            double qTerm = q * (double) q + gq;
            while (k >= 0) {
                int r = v[k];
                int gr = gx[(r - originY) * stride + tx];
                double s = (qTerm - (r * (double) r + gr)) / (2.0 * (q - r));
                if (s <= z[k]) {
                    k--;
                } else {
                    k++;
                    v[k] = q;
                    z[k] = s;
                    z[k + 1] = Double.POSITIVE_INFINITY;
                    break;
                }
            }
            if (k < 0) {
                k = 0;
                v[0] = q;
                z[0] = Double.NEGATIVE_INFINITY;
                z[1] = Double.POSITIVE_INFINITY;
            }
        }
        return k;
    }

    private static byte[] boxExtrema(
            byte[] src,
            int w,
            int h,
            Rect targetRect,
            int radius,
            boolean computeMax,
            CancelToken token) {
        int targetX = targetRect.x();
        int targetY = targetRect.y();
        int targetW = targetRect.width();
        int targetH = targetRect.height();
        int bandY0 = Math.max(0, targetY - radius);
        int bandY1 = Math.min(h, targetRect.bottom() + radius);
        int bandH = bandY1 - bandY0;
        int srcXMin = Math.max(0, targetX - radius);
        int srcXMax = Math.min(w - 1, targetRect.right() - 1 + radius);
        byte[] horiz = new byte[targetW * bandH];

        forEachRow(targetW, bandH, token, ry -> {
            int y = bandY0 + ry;
            int sRow = y * w;
            int hRow = ry * targetW;
            int[] dqIdx = new int[srcXMax - srcXMin + 1];
            int head = 0;
            int tail = 0;
            int addedRight = srcXMin - 1;
            for (int tx = 0; tx < targetW; tx++) {
                int x = targetX + tx;
                int winL = Math.max(0, x - radius);
                int winR = Math.min(w - 1, x + radius);
                while (addedRight < winR) {
                    addedRight++;
                    int val = src[sRow + addedRight] & 0xFF;
                    while (tail > head) {
                        int tailVal = src[sRow + dqIdx[tail - 1]] & 0xFF;
                        if (computeMax ? val >= tailVal : val <= tailVal) {
                            tail--;
                        } else {
                            break;
                        }
                    }
                    dqIdx[tail++] = addedRight;
                }
                while (head < tail && dqIdx[head] < winL) {
                    head++;
                }
                horiz[hRow + tx] = src[sRow + dqIdx[head]];
            }
        });

        byte[] out = new byte[targetW * targetH];
        forEachRange((long) targetW * targetH, targetW, token, tx -> {
            int[] dqIdx = new int[bandH];
            int head = 0;
            int tail = 0;
            int addedBottom = bandY0 - 1;
            for (int ty = 0; ty < targetH; ty++) {
                int y = targetY + ty;
                int winT = Math.max(bandY0, y - radius);
                int winB = Math.min(bandY1 - 1, y + radius);
                while (addedBottom < winB) {
                    addedBottom++;
                    int val = horiz[(addedBottom - bandY0) * targetW + tx] & 0xFF;
                    while (tail > head) {
                        int tailVal = horiz[(dqIdx[tail - 1] - bandY0) * targetW + tx] & 0xFF;
                        if (computeMax ? val >= tailVal : val <= tailVal) {
                            tail--;
                        } else {
                            break;
                        }
                    }
                    dqIdx[tail++] = addedBottom;
                }
                while (head < tail && dqIdx[head] < winT) {
                    head++;
                }
                out[ty * targetW + tx] = horiz[(dqIdx[head] - bandY0) * targetW + tx];
            }
        });
        return out;
    }

    private static void forEachRange(long totalArea, int count, CancelToken token, IntConsumer op) {
        if (totalArea >= PARALLEL_AREA_THRESHOLD && count >= PARALLEL_HEIGHT_THRESHOLD) {
            IntStream.range(0, count)
                    .parallel()
                    .forEach(i -> {
                        token.throwIfCancelled();
                        op.accept(i);
                    });
        } else {
            for (int i = 0; i < count; i++) {
                token.throwIfCancelled();
                op.accept(i);
            }
        }
    }

    private static int[] buildCircleHalfWidths(int radius) {
        int[] halfWidths = new int[radius + 1];
        long rSq = (long) radius * radius;
        for (int dy = 0; dy <= radius; dy++) {
            halfWidths[dy] = (int) Math.floor(Math.sqrt((double) (rSq - (long) dy * dy)));
        }
        return halfWidths;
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

    private static void forEachRowOffset(
            int startY, int height, int width, CancelToken token, IntConsumer rowOp) {
        long area = (long) width * height;
        int endY = startY + height;
        if (area >= PARALLEL_AREA_THRESHOLD && height >= PARALLEL_HEIGHT_THRESHOLD) {
            IntStream.range(startY, endY)
                    .parallel()
                    .forEach(y -> {
                        token.throwIfCancelled();
                        rowOp.accept(y);
                    });
        } else {
            for (int y = startY; y < endY; y++) {
                token.throwIfCancelled();
                rowOp.accept(y);
            }
        }
    }

    private static void validateDimensions(int w, int h) {
        if (w <= 0 || h <= 0) {
            throw new IllegalArgumentException("Selection dimensions must be positive: " + w + "x" + h);
        }
        if ((long) w * h > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Selection size exceeds array capacity: " + w + "x" + h);
        }
    }
}
