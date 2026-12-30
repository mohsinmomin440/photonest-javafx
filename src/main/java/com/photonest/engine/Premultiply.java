package com.photonest.engine;

import com.photonest.core.PixelImage;
import com.photonest.core.Rect;
import java.util.Objects;

/**
 * Conversions between straight (non-premultiplied) 8-bit ARGB used by {@link PixelImage}
 * and premultiplied 8-bit ARGB ({@code INT_ARGB_PRE}) used for display buffers and premultiplied filters.
 */
public final class Premultiply {

    private Premultiply() {}

    /**
     * Converts a straight 8-bit ARGB pixel to premultiplied {@code INT_ARGB_PRE}.
     * Channels are rounded to nearest and clamped to {@code 0..alpha}.
     * Alpha {@code 0} yields {@code 0}; alpha {@code 255} is returned unchanged.
     */
    public static int toPremultiplied(int straightArgb) {
        int a = (straightArgb >>> 24) & 0xFF;
        if (a == 0) {
            return 0;
        }
        if (a == 255) {
            return straightArgb;
        }
        int r = (straightArgb >>> 16) & 0xFF;
        int g = (straightArgb >>> 8) & 0xFF;
        int b = straightArgb & 0xFF;
        int pr = Math.clamp((r * a + 127) / 255, 0, a);
        int pg = Math.clamp((g * a + 127) / 255, 0, a);
        int pb = Math.clamp((b * a + 127) / 255, 0, a);
        return (a << 24) | (pr << 16) | (pg << 8) | pb;
    }

    /**
     * Converts a premultiplied {@code INT_ARGB_PRE} pixel back to straight 8-bit ARGB.
     * Channels are rounded to nearest and clamped to {@code 0..255}.
     * Alpha {@code 0} yields {@code 0}; alpha {@code 255} is returned unchanged.
     */
    public static int toStraight(int premulArgb) {
        int a = (premulArgb >>> 24) & 0xFF;
        if (a == 0) {
            return 0;
        }
        if (a == 255) {
            return premulArgb;
        }
        int pr = (premulArgb >>> 16) & 0xFF;
        int pg = (premulArgb >>> 8) & 0xFF;
        int pb = premulArgb & 0xFF;
        int half = a >>> 1;
        int r = Math.clamp((pr * 255 + half) / a, 0, 255);
        int g = Math.clamp((pg * 255 + half) / a, 0, 255);
        int b = Math.clamp((pb * 255 + half) / a, 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /**
     * Converts pixels in {@code region} (clipped to {@code straightSrc.bounds()}; if {@code null},
     * converts the full image) from straight ARGB into premultiplied {@code dstArgbPre} with stride
     * {@code straightSrc.width()}.
     */
    public static void premultiplyRegion(PixelImage straightSrc, Rect region, int[] dstArgbPre) {
        Objects.requireNonNull(straightSrc, "straightSrc");
        Objects.requireNonNull(dstArgbPre, "dstArgbPre");
        int[] src = straightSrc.data();
        if (dstArgbPre.length < src.length) {
            throw new IllegalArgumentException(
                    "Destination buffer length " + dstArgbPre.length + " is smaller than pixel count " + src.length);
        }
        Rect clip = region == null ? straightSrc.bounds() : region.intersect(straightSrc.bounds());
        if (clip.isEmpty()) {
            return;
        }
        int width = straightSrc.width();
        int startX = clip.x();
        int endX = clip.right();
        int startY = clip.y();
        int endY = clip.bottom();
        for (int y = startY; y < endY; y++) {
            int rowOffset = y * width;
            for (int x = startX; x < endX; x++) {
                int idx = rowOffset + x;
                dstArgbPre[idx] = toPremultiplied(src[idx]);
            }
        }
    }
}
