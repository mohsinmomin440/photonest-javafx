package com.photonest.filter;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import java.util.Objects;
import java.util.stream.IntStream;

/**
 * Blends original and filtered straight-ARGB {@link PixelImage} layers through a {@link Selection}
 * using premultiplied linear interpolation (Algorithm 4) so transparent edges never pick up dark
 * halos.
 */
public final class SelectionBlend {

    private static final long PARALLEL_AREA_THRESHOLD = 4096L;
    private static final int PARALLEL_HEIGHT_THRESHOLD = 16;

    private SelectionBlend() {}

    /**
     * Blends {@code original} and {@code filtered} with zero layer offset.
     * Never mutates {@code original} or {@code filtered}.
     */
    public static PixelImage blend(
            PixelImage original, PixelImage filtered, Selection selection, CancelToken token) {
        return blend(original, filtered, selection, 0, 0, token);
    }

    /**
     * Blends {@code original} and {@code filtered} in layer coordinates where layer pixel
     * {@code (x, y)} maps to document coordinate {@code (offsetX + x, offsetY + y)}.
     *
     * <p>Operates on premultiplied continuous channels {@code (a, a*r, a*g, a*b)} derived from
     * straight ARGB inputs, interpolates {@code orig * (1 - m) + filt * m} where
     * {@code m = cov / 255.0}, and converts back to straight 8-bit ARGB clamped to {@code 0..255}.
     */
    public static PixelImage blend(
            PixelImage original,
            PixelImage filtered,
            Selection selection,
            int offsetX,
            int offsetY,
            CancelToken token) {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(filtered, "filtered");
        int w = original.width();
        int h = original.height();
        if (filtered.width() != w || filtered.height() != h) {
            throw new IllegalArgumentException(
                    "Image dimensions do not match: original "
                            + w
                            + "x"
                            + h
                            + " vs filtered "
                            + filtered.width()
                            + "x"
                            + filtered.height());
        }
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();

        if (selection == null) {
            return filtered.copy();
        }
        if (selection.isEmpty()) {
            return original.copy();
        }

        Rect selBounds = selection.bounds();
        int x0 = (int) Math.clamp((long) selBounds.x() - offsetX, 0L, w);
        int x1 = (int) Math.clamp((long) selBounds.right() - offsetX, 0L, w);
        int y0 = (int) Math.clamp((long) selBounds.y() - offsetY, 0L, h);
        int y1 = (int) Math.clamp((long) selBounds.bottom() - offsetY, 0L, h);
        if (x0 >= x1 || y0 >= y1) {
            return original.copy();
        }

        PixelImage out = new PixelImage(w, h);
        int[] origData = original.data();
        int[] filtData = filtered.data();
        int[] dstData = out.data();

        long area = (long) w * h;
        if (area >= PARALLEL_AREA_THRESHOLD && h >= PARALLEL_HEIGHT_THRESHOLD) {
            IntStream.range(0, h)
                    .parallel()
                    .forEach(y -> {
                        effectiveToken.throwIfCancelled();
                        blendRow(y, w, x0, x1, y0, y1, offsetX, offsetY, selection, origData, filtData, dstData);
                    });
        } else {
            for (int y = 0; y < h; y++) {
                effectiveToken.throwIfCancelled();
                blendRow(y, w, x0, x1, y0, y1, offsetX, offsetY, selection, origData, filtData, dstData);
            }
        }
        return out;
    }

    private static void blendRow(
            int y,
            int w,
            int x0,
            int x1,
            int y0,
            int y1,
            int offsetX,
            int offsetY,
            Selection selection,
            int[] origData,
            int[] filtData,
            int[] dstData) {
        int rowBase = y * w;
        if (y < y0 || y >= y1) {
            System.arraycopy(origData, rowBase, dstData, rowBase, w);
            return;
        }
        if (x0 > 0) {
            System.arraycopy(origData, rowBase, dstData, rowBase, x0);
        }
        int docY = offsetY + y;
        for (int x = x0; x < x1; x++) {
            int idx = rowBase + x;
            int cov = selection.coverage(offsetX + x, docY);
            dstData[idx] = blendPixel(origData[idx], filtData[idx], cov);
        }
        if (x1 < w) {
            System.arraycopy(origData, rowBase + x1, dstData, rowBase + x1, w - x1);
        }
    }

    private static int blendPixel(int origArgb, int filtArgb, int cov) {
        if (cov <= 0) {
            return origArgb;
        }
        if (cov >= 255) {
            return filtArgb;
        }
        int origAInt = (origArgb >>> 24) & 0xFF;
        int filtAInt = (filtArgb >>> 24) & 0xFF;
        if (origAInt == 0 && filtAInt == 0) {
            return 0;
        }
        if (origArgb == filtArgb) {
            return origArgb;
        }

        double m = cov / 255.0;
        double invM = 1.0 - m;

        double ao = origAInt / 255.0;
        double aro = (((origArgb >>> 16) & 0xFF) / 255.0) * ao;
        double ago = (((origArgb >>> 8) & 0xFF) / 255.0) * ao;
        double abo = ((origArgb & 0xFF) / 255.0) * ao;

        double af = filtAInt / 255.0;
        double arf = (((filtArgb >>> 16) & 0xFF) / 255.0) * af;
        double agf = (((filtArgb >>> 8) & 0xFF) / 255.0) * af;
        double abf = ((filtArgb & 0xFF) / 255.0) * af;

        double a = ao * invM + af * m;
        if (a <= 0.0) {
            return 0;
        }
        int outA = Math.clamp(Math.round(a * 255.0), 0, 255);
        if (outA == 0) {
            return 0;
        }

        double ar = aro * invM + arf * m;
        double ag = ago * invM + agf * m;
        double ab = abo * invM + abf * m;

        int outR = Math.clamp(Math.round((ar / a) * 255.0), 0, 255);
        int outG = Math.clamp(Math.round((ag / a) * 255.0), 0, 255);
        int outB = Math.clamp(Math.round((ab / a) * 255.0), 0, 255);
        return (outA << 24) | (outR << 16) | (outG << 8) | outB;
    }
}
