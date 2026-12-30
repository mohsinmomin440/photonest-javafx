package com.photonest.engine;

import com.photonest.core.LayerStyle;
import com.photonest.core.PixelImage;
import com.photonest.core.Rect;
import java.util.Objects;

/**
 * Renders non-destructive {@link LayerStyle} effects (drop shadow, outer glow, outer stroke)
 * around a layer's straight-ARGB {@link PixelImage}.
 */
public final class LayerStyleRenderer {

    /**
     * Styled pixels positioned at {@code offsetX/offsetY} in the document. Only pixels inside
     * {@code bounds} are valid; the bitmap may carry a margin around them.
     */
    public record StyledBitmap(PixelImage pixels, int offsetX, int offsetY, Rect bounds) {}

    private LayerStyleRenderer() {}

    /**
     * Renders only the part of the styled layer inside {@code clip} (document coordinates), with
     * exactly the pixels a full render would give. The work area is {@code clip} plus the farthest
     * distance any effect reads, so the cost follows the redrawn area and not the layer size.
     */
    public static StyledBitmap render(
            PixelImage source, int offsetX, int offsetY, LayerStyle style, Rect clip) {
        Objects.requireNonNull(source, "source");
        if (style == null || !style.isActive()) {
            return new StyledBitmap(source, offsetX, offsetY, new Rect(offsetX, offsetY, source.width(), source.height()));
        }

        int padLeft = 0;
        int padRight = 0;
        int padTop = 0;
        int padBottom = 0;
        if (style.dropShadowEnabled()) {
            int blurPad = style.shadowRadius() * 2;
            padLeft = Math.max(padLeft, blurPad - style.shadowOffsetX());
            padRight = Math.max(padRight, blurPad + style.shadowOffsetX());
            padTop = Math.max(padTop, blurPad - style.shadowOffsetY());
            padBottom = Math.max(padBottom, blurPad + style.shadowOffsetY());
        }
        if (style.glowEnabled()) {
            int glowPad = style.glowRadius() * 2;
            padLeft = Math.max(padLeft, glowPad);
            padRight = Math.max(padRight, glowPad);
            padTop = Math.max(padTop, glowPad);
            padBottom = Math.max(padBottom, glowPad);
        }
        if (style.strokeEnabled()) {
            int sPad = style.strokeSize() + 1;
            padLeft = Math.max(padLeft, sPad);
            padRight = Math.max(padRight, sPad);
            padTop = Math.max(padTop, sPad);
            padBottom = Math.max(padBottom, sPad);
        }

        int sw = source.width();
        int sh = source.height();
        Rect styledBounds = new Rect(
                offsetX - padLeft, offsetY - padTop, sw + padLeft + padRight, sh + padTop + padBottom);
        Rect visible = styledBounds.intersect(clip);
        if (visible.isEmpty()) {
            return new StyledBitmap(source, offsetX, offsetY, Rect.EMPTY);
        }
        Rect work = visible.expand(readMargin(style)).intersect(styledBounds);
        int outW = work.width();
        int outH = work.height();
        // Position of the source image inside the work area; negative when it starts outside.
        int srcX = offsetX - work.x();
        int srcY = offsetY - work.y();

        PixelImage out = new PixelImage(outW, outH);
        int[] outData = out.data();
        int[] srcData = source.data();

        // 1. Drop shadow behind everything
        if (style.dropShadowEnabled() && style.shadowOpacity() > 0.0) {
            byte[] alphaMap = extractShiftedAlpha(
                    srcData, sw, sh, outW, outH, srcX + style.shadowOffsetX(), srcY + style.shadowOffsetY());
            if (style.shadowRadius() > 0) {
                alphaMap = boxBlurAlpha(alphaMap, outW, outH, style.shadowRadius());
            }
            compositeTintedAlpha(outData, alphaMap, outW * outH, style.shadowColorArgb(), style.shadowOpacity());
        }

        // 2. Outer glow
        if (style.glowEnabled() && style.glowOpacity() > 0.0) {
            byte[] alphaMap = extractShiftedAlpha(srcData, sw, sh, outW, outH, srcX, srcY);
            if (style.glowRadius() > 0) {
                alphaMap = boxBlurAlpha(alphaMap, outW, outH, style.glowRadius());
            }
            compositeTintedAlpha(outData, alphaMap, outW * outH, style.glowColorArgb(), style.glowOpacity());
        }

        // 3. Outer stroke
        if (style.strokeEnabled() && style.strokeSize() > 0) {
            byte[] alphaMap = extractShiftedAlpha(srcData, sw, sh, outW, outH, srcX, srcY);
            byte[] dilated = dilateAlpha(alphaMap, outW, outH, style.strokeSize());
            compositeTintedAlpha(outData, dilated, outW * outH, style.strokeColorArgb(), 1.0);
        }

        // 4. Original layer pixels on top
        int yEnd = Math.min(outH, srcY + sh);
        int xStart = Math.max(0, srcX);
        int xEnd = Math.min(outW, srcX + sw);
        for (int y = Math.max(0, srcY); y < yEnd; y++) {
            int outRow = y * outW;
            int srcRow = (y - srcY) * sw - srcX;
            for (int x = xStart; x < xEnd; x++) {
                int s = srcData[srcRow + x];
                if ((s >>> 24) == 0) {
                    continue;
                }
                outData[outRow + x] = Blend.blendOver(outData[outRow + x], s, com.photonest.core.BlendMode.NORMAL, 1.0);
            }
        }

        return new StyledBitmap(out, work.x(), work.y(), visible);
    }

    /** Farthest distance at which a blur or stroke reads neighbouring pixels. */
    private static int readMargin(LayerStyle style) {
        int margin = 0;
        if (style.dropShadowEnabled()) {
            margin = LayerStyle.blurReach(style.shadowRadius());
        }
        if (style.glowEnabled()) {
            margin = Math.max(margin, LayerStyle.blurReach(style.glowRadius()));
        }
        if (style.strokeEnabled()) {
            margin = Math.max(margin, style.strokeSize());
        }
        return margin;
    }

    private static byte[] extractShiftedAlpha(
            int[] srcData, int sw, int sh, int outW, int outH, int shiftX, int shiftY) {
        byte[] alpha = new byte[outW * outH];
        int yEnd = Math.min(outH, shiftY + sh);
        int xStart = Math.max(0, shiftX);
        int xEnd = Math.min(outW, shiftX + sw);
        for (int y = Math.max(0, shiftY); y < yEnd; y++) {
            int srcRow = (y - shiftY) * sw - shiftX;
            int dstRow = y * outW;
            for (int x = xStart; x < xEnd; x++) {
                alpha[dstRow + x] = (byte) (srcData[srcRow + x] >>> 24);
            }
        }
        return alpha;
    }

    private static byte[] dilateAlpha(byte[] src, int w, int h, int radius) {
        byte[] dst = new byte[w * h];
        int r2 = radius * radius;
        for (int y = 0; y < h; y++) {
            int yMin = Math.max(0, y - radius);
            int yMax = Math.min(h - 1, y + radius);
            for (int x = 0; x < w; x++) {
                int xMin = Math.max(0, x - radius);
                int xMax = Math.min(w - 1, x + radius);
                int maxA = src[y * w + x] & 0xFF;
                if (maxA == 255) {
                    dst[y * w + x] = (byte) 255;
                    continue;
                }
                for (int ny = yMin; ny <= yMax; ny++) {
                    int dy = ny - y;
                    int dy2 = dy * dy;
                    int row = ny * w;
                    for (int nx = xMin; nx <= xMax; nx++) {
                        int dx = nx - x;
                        if (dx * dx + dy2 <= r2) {
                            int a = src[row + nx] & 0xFF;
                            if (a > maxA) {
                                maxA = a;
                                if (maxA == 255) {
                                    break;
                                }
                            }
                        }
                    }
                    if (maxA == 255) {
                        break;
                    }
                }
                dst[y * w + x] = (byte) maxA;
            }
        }
        return dst;
    }

    private static byte[] boxBlurAlpha(byte[] src, int w, int h, int radius) {
        int r = LayerStyle.blurBoxRadius(radius);
        byte[] a = src.clone();
        byte[] b = new byte[w * h];
        for (int pass = 0; pass < LayerStyle.BLUR_PASSES; pass++) {
            boxPassH(a, b, w, h, r);
            boxPassV(b, a, w, h, r);
        }
        return a;
    }

    private static void boxPassH(byte[] src, byte[] dst, int w, int h, int r) {
        int span = r * 2 + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int sum = 0;
            for (int k = -r; k <= r; k++) {
                sum += src[row + Math.clamp(k, 0, w - 1)] & 0xFF;
            }
            for (int x = 0; x < w; x++) {
                dst[row + x] = (byte) Math.min(255, sum / span);
                int rem = Math.clamp(x - r, 0, w - 1);
                int add = Math.clamp(x + r + 1, 0, w - 1);
                sum += (src[row + add] & 0xFF) - (src[row + rem] & 0xFF);
            }
        }
    }

    private static void boxPassV(byte[] src, byte[] dst, int w, int h, int r) {
        int span = r * 2 + 1;
        for (int x = 0; x < w; x++) {
            int sum = 0;
            for (int k = -r; k <= r; k++) {
                sum += src[Math.clamp(k, 0, h - 1) * w + x] & 0xFF;
            }
            for (int y = 0; y < h; y++) {
                dst[y * w + x] = (byte) Math.min(255, sum / span);
                int rem = Math.clamp(y - r, 0, h - 1);
                int add = Math.clamp(y + r + 1, 0, h - 1);
                sum += (src[add * w + x] & 0xFF) - (src[rem * w + x] & 0xFF);
            }
        }
    }

    private static void compositeTintedAlpha(
            int[] outData, byte[] alphaMap, int len, int colorArgb, double opacity) {
        int colorAlpha = (colorArgb >>> 24) & 0xFF;
        double scale = opacity * (colorAlpha / 255.0);
        int rgb = colorArgb & 0x00FFFFFF;
        for (int i = 0; i < len; i++) {
            int a = (int) Math.round((alphaMap[i] & 0xFF) * scale);
            if (a <= 0) {
                continue;
            }
            a = Math.min(255, a);
            int srcPixel = (a << 24) | rgb;
            outData[i] = Blend.blendOver(outData[i], srcPixel, com.photonest.core.BlendMode.NORMAL, 1.0);
        }
    }
}
