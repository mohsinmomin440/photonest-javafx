package com.photonest.engine;

import com.photonest.core.CancelToken;
import com.photonest.core.DocumentLimits;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.Selection;
import java.util.Objects;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;

/**
 * Exact orthogonal pixel/mask transforms (90-degree rotations and axis flips) and general
 * inverse-mapped affine layer transforms operating in premultiplied color space (Algorithm 9).
 */
public final class AffineTransformer {

    public enum OrthoTransform {
        ROTATE_90_CW,
        ROTATE_90_CCW,
        ROTATE_180,
        FLIP_HORIZONTAL,
        FLIP_VERTICAL
    }

    public record TransformResult(PixelImage pixels, int offsetX, int offsetY) {}

    private static final double MIN_ABS_SCALE = 1e-4;
    private static final long PARALLEL_AREA_THRESHOLD = 4096L;
    private static final int PARALLEL_HEIGHT_THRESHOLD = 16;

    private AffineTransformer() {}

    /**
     * Applies an exact orthogonal transform to {@code src} without interpolation or modifying {@code src}.
     */
    public static PixelImage transformOrtho(PixelImage src, OrthoTransform op) {
        Objects.requireNonNull(src, "src");
        Objects.requireNonNull(op, "op");

        int w = src.width();
        int h = src.height();
        boolean swapsAxes = op == OrthoTransform.ROTATE_90_CW || op == OrthoTransform.ROTATE_90_CCW;
        int dstW = swapsAxes ? h : w;
        int dstH = swapsAxes ? w : h;

        PixelImage out = new PixelImage(dstW, dstH);
        int[] srcData = src.data();
        int[] dstData = out.data();

        forEachRow(dstW, dstH, CancelToken.none(), dy -> {
            int dstRow = dy * dstW;
            switch (op) {
                case ROTATE_90_CW -> {
                    int sx = dy;
                    for (int dx = 0; dx < dstW; dx++) {
                        int sy = h - 1 - dx;
                        dstData[dstRow + dx] = srcData[sy * w + sx];
                    }
                }
                case ROTATE_90_CCW -> {
                    int sx = w - 1 - dy;
                    for (int dx = 0; dx < dstW; dx++) {
                        int sy = dx;
                        dstData[dstRow + dx] = srcData[sy * w + sx];
                    }
                }
                case ROTATE_180 -> {
                    int srcRow = (h - 1 - dy) * w;
                    for (int dx = 0; dx < dstW; dx++) {
                        dstData[dstRow + dx] = srcData[srcRow + (w - 1 - dx)];
                    }
                }
                case FLIP_HORIZONTAL -> {
                    int srcRow = dy * w;
                    for (int dx = 0; dx < dstW; dx++) {
                        dstData[dstRow + dx] = srcData[srcRow + (w - 1 - dx)];
                    }
                }
                case FLIP_VERTICAL -> System.arraycopy(srcData, (h - 1 - dy) * w, dstData, dstRow, dstW);
            }
        });
        return out;
    }

    /**
     * Applies an exact orthogonal transform to {@code src} without modifying {@code src}.
     */
    public static Mask transformOrtho(Mask src, OrthoTransform op) {
        Objects.requireNonNull(src, "src");
        Objects.requireNonNull(op, "op");

        int w = src.width();
        int h = src.height();
        boolean swapsAxes = op == OrthoTransform.ROTATE_90_CW || op == OrthoTransform.ROTATE_90_CCW;
        int dstW = swapsAxes ? h : w;
        int dstH = swapsAxes ? w : h;

        Mask out = new Mask(dstW, dstH);
        byte[] srcData = src.data();
        byte[] dstData = out.data();

        forEachRow(dstW, dstH, CancelToken.none(), dy -> {
            int dstRow = dy * dstW;
            switch (op) {
                case ROTATE_90_CW -> {
                    int sx = dy;
                    for (int dx = 0; dx < dstW; dx++) {
                        int sy = h - 1 - dx;
                        dstData[dstRow + dx] = srcData[sy * w + sx];
                    }
                }
                case ROTATE_90_CCW -> {
                    int sx = w - 1 - dy;
                    for (int dx = 0; dx < dstW; dx++) {
                        int sy = dx;
                        dstData[dstRow + dx] = srcData[sy * w + sx];
                    }
                }
                case ROTATE_180 -> {
                    int srcRow = (h - 1 - dy) * w;
                    for (int dx = 0; dx < dstW; dx++) {
                        dstData[dstRow + dx] = srcData[srcRow + (w - 1 - dx)];
                    }
                }
                case FLIP_HORIZONTAL -> {
                    int srcRow = dy * w;
                    for (int dx = 0; dx < dstW; dx++) {
                        dstData[dstRow + dx] = srcData[srcRow + (w - 1 - dx)];
                    }
                }
                case FLIP_VERTICAL -> System.arraycopy(srcData, (h - 1 - dy) * w, dstData, dstRow, dstW);
            }
        });
        return out;
    }

    /**
     * Applies an exact orthogonal transform to {@code src}, returning {@code null} when {@code src} is {@code null}.
     */
    public static Selection transformOrtho(Selection src, OrthoTransform op) {
        Objects.requireNonNull(op, "op");
        if (src == null) {
            return null;
        }
        int w = src.width();
        int h = src.height();
        boolean swapsAxes = op == OrthoTransform.ROTATE_90_CW || op == OrthoTransform.ROTATE_90_CCW;
        int dstW = swapsAxes ? h : w;
        int dstH = swapsAxes ? w : h;
        if (src.isEmpty()) {
            return Selection.empty(dstW, dstH);
        }
        return new Selection(transformOrtho(src.mask(), op));
    }

    /**
     * Computes the transformed document offset {@code [newOffsetX, newOffsetY]} of a
     * {@code layerW x layerH} layer at {@code (offsetX, offsetY)} when the {@code docW x docH}
     * document undergoes {@code op}.
     */
    public static int[] transformOffset(
            int offsetX, int offsetY, int layerW, int layerH, int docW, int docH, OrthoTransform op) {
        Objects.requireNonNull(op, "op");
        if (layerW <= 0 || layerH <= 0 || docW <= 0 || docH <= 0) {
            throw new IllegalArgumentException("Layer and document dimensions must be positive");
        }
        long ox = offsetX;
        long oy = offsetY;
        long lw = layerW;
        long lh = layerH;
        long dw = docW;
        long dh = docH;

        return switch (op) {
            case ROTATE_90_CW -> new int[] {Math.toIntExact(dh - (oy + lh)), offsetX};
            case ROTATE_90_CCW -> new int[] {offsetY, Math.toIntExact(dw - (ox + lw))};
            case ROTATE_180 -> new int[] {Math.toIntExact(dw - (ox + lw)), Math.toIntExact(dh - (oy + lh))};
            case FLIP_HORIZONTAL -> new int[] {Math.toIntExact(dw - (ox + lw)), offsetY};
            case FLIP_VERTICAL -> new int[] {offsetX, Math.toIntExact(dh - (oy + lh))};
        };
    }

    /**
     * Inverse-maps an affine transform (scale around {@code pivotDoc}, rotate by {@code angleRadians},
     * translate by {@code (translateX, translateY)}) over {@code src} at {@code (srcOffsetX, srcOffsetY)}.
     * Samples premultiplied values via {@link Resampler#samplePremulBoundsTransparent}, treating outside
     * the source bounds as transparent {@code 0}, and converts back to straight ARGB.
     */
    public static TransformResult transformLayer(
            PixelImage src,
            int srcOffsetX,
            int srcOffsetY,
            double pivotDocX,
            double pivotDocY,
            double translateX,
            double translateY,
            double scaleX,
            double scaleY,
            double angleRadians,
            Resampler.Method method,
            CancelToken token) {
        Objects.requireNonNull(src, "src");
        Objects.requireNonNull(method, "method");
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();

        validateFinite(pivotDocX, "pivotDocX");
        validateFinite(pivotDocY, "pivotDocY");
        validateFinite(translateX, "translateX");
        validateFinite(translateY, "translateY");
        validateFinite(scaleX, "scaleX");
        validateFinite(scaleY, "scaleY");
        validateFinite(angleRadians, "angleRadians");

        int srcW = src.width();
        int srcH = src.height();
        double sx = clampScale(scaleX);
        double sy = clampScale(scaleY);
        double cos = Math.cos(angleRadians);
        double sin = Math.sin(angleRadians);
        double pivotDstX = pivotDocX + translateX;
        double pivotDstY = pivotDocY + translateY;

        double[] cornerX = {srcOffsetX, (double) srcOffsetX + srcW, srcOffsetX, (double) srcOffsetX + srcW};
        double[] cornerY = {srcOffsetY, srcOffsetY, (double) srcOffsetY + srcH, (double) srcOffsetY + srcH};

        double minCornerX = Double.POSITIVE_INFINITY;
        double minCornerY = Double.POSITIVE_INFINITY;
        double maxCornerX = Double.NEGATIVE_INFINITY;
        double maxCornerY = Double.NEGATIVE_INFINITY;

        for (int i = 0; i < 4; i++) {
            double dx = (cornerX[i] - pivotDocX) * sx;
            double dy = (cornerY[i] - pivotDocY) * sy;
            double tx = pivotDstX + dx * cos - dy * sin;
            double ty = pivotDstY + dx * sin + dy * cos;
            if (tx < minCornerX) {
                minCornerX = tx;
            }
            if (tx > maxCornerX) {
                maxCornerX = tx;
            }
            if (ty < minCornerY) {
                minCornerY = ty;
            }
            if (ty > maxCornerY) {
                maxCornerY = ty;
            }
        }

        // Expand by 1 px around transformed bounds for anti-aliased edge coverage,
        // tolerating ~1e-9 trig rounding (e.g. cos(PI/2)) at exact orthogonal angles.
        long minX = (long) Math.floor(minCornerX + 1e-9) - 1L;
        long minY = (long) Math.floor(minCornerY + 1e-9) - 1L;
        long maxX = (long) Math.ceil(maxCornerX - 1e-9) + 1L;
        long maxY = (long) Math.ceil(maxCornerY - 1e-9) + 1L;
        long rawW = Math.max(1L, maxX - minX);
        long rawH = Math.max(1L, maxY - minY);

        if (rawW > DocumentLimits.MAX_SIDE) {
            minX = minX + (rawW - DocumentLimits.MAX_SIDE) / 2L;
            rawW = DocumentLimits.MAX_SIDE;
        }
        if (rawH > DocumentLimits.MAX_SIDE) {
            minY = minY + (rawH - DocumentLimits.MAX_SIDE) / 2L;
            rawH = DocumentLimits.MAX_SIDE;
        }
        if (rawW * rawH > DocumentLimits.MAX_PIXELS) {
            double ratio = Math.sqrt((double) DocumentLimits.MAX_PIXELS / ((double) rawW * rawH));
            long cappedW = Math.max(1L, (long) Math.floor(rawW * ratio));
            long cappedH = Math.max(1L, Math.min(rawH, DocumentLimits.MAX_PIXELS / cappedW));
            minX = minX + (rawW - cappedW) / 2L;
            minY = minY + (rawH - cappedH) / 2L;
            rawW = cappedW;
            rawH = cappedH;
        }

        int dstOffsetX = Math.toIntExact(minX);
        int dstOffsetY = Math.toIntExact(minY);
        int dstW = (int) rawW;
        int dstH = (int) rawH;

        int[] premulSrc = new int[srcW * srcH];
        Premultiply.premultiplyRegion(src, null, premulSrc);

        PixelImage out = new PixelImage(dstW, dstH);
        int[] dst = out.data();

        double invSx = 1.0 / sx;
        double invSy = 1.0 / sy;
        double dSxDx = cos * invSx;
        double dSyDx = -sin * invSy;
        double tx0 = (dstOffsetX + 0.5) - pivotDstX;

        forEachRow(dstW, dstH, effectiveToken, y -> {
            double ty = (dstOffsetY + y + 0.5) - pivotDstY;
            double sx0 = pivotDocX + (tx0 * cos + ty * sin) * invSx - srcOffsetX - 0.5;
            double sy0 = pivotDocY + (-tx0 * sin + ty * cos) * invSy - srcOffsetY - 0.5;
            int rowBase = y * dstW;
            for (int x = 0; x < dstW; x++) {
                double sampleX = sx0 + x * dSxDx;
                double sampleY = sy0 + x * dSyDx;
                int premul = Resampler.samplePremulBoundsTransparent(
                        premulSrc, srcW, srcH, sampleX, sampleY, method);
                dst[rowBase + x] = Premultiply.toStraight(premul);
            }
        });

        return new TransformResult(out, dstOffsetX, dstOffsetY);
    }

    private static double clampScale(double scale) {
        if (Math.abs(scale) < MIN_ABS_SCALE) {
            return scale < 0.0 ? -MIN_ABS_SCALE : MIN_ABS_SCALE;
        }
        return scale;
    }

    private static void validateFinite(double value, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite: " + value);
        }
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
}
