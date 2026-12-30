package com.photonest.core;

import java.util.Objects;

/**
 * Straight (non-premultiplied) 8-bit ARGB pixel buffer, stored row-major:
 * {@code data[y * width + x]}.
 */
public final class PixelImage {

    private final int width;
    private final int height;
    private final int[] data;

    /** Creates a fully transparent image of the given positive dimensions. */
    public PixelImage(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Image dimensions must be positive: " + width + "x" + height);
        }
        long pixelCount = (long) width * height;
        if (pixelCount > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Image size exceeds array capacity: " + width + "x" + height);
        }
        this.width = width;
        this.height = height;
        this.data = new int[(int) pixelCount];
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public Rect bounds() {
        return new Rect(0, 0, width, height);
    }

    /** Returns the live backing array for hot pixel loops. */
    public int[] data() {
        return data;
    }

    public PixelImage copy() {
        PixelImage copy = new PixelImage(width, height);
        System.arraycopy(data, 0, copy.data, 0, data.length);
        return copy;
    }

    /** Returns a new image with pixels copied from {@code region}, which must lie inside bounds. */
    public PixelImage copyRegion(Rect region) {
        Objects.requireNonNull(region, "region");
        if (region.isEmpty()
                || region.x() < 0
                || region.y() < 0
                || (long) region.x() + region.width() > width
                || (long) region.y() + region.height() > height) {
            throw new IllegalArgumentException(
                    "Region " + region + " lies outside image bounds " + width + "x" + height);
        }
        PixelImage out = new PixelImage(region.width(), region.height());
        int[] src = this.data;
        int[] dst = out.data;
        int rw = region.width();
        for (int row = 0; row < region.height(); row++) {
            System.arraycopy(src, (region.y() + row) * width + region.x(), dst, row * rw, rw);
        }
        return out;
    }

    /**
     * Replaces pixels starting at {@code (x, y)} with pixels from {@code src}.
     * Does not alpha-blend; clips to this image's bounds.
     */
    public void writeRegion(PixelImage src, int x, int y) {
        Objects.requireNonNull(src, "src");
        Rect clip = new Rect(x, y, src.width, src.height).intersect(bounds());
        if (clip.isEmpty()) {
            return;
        }
        int[] srcData = src == this ? src.data.clone() : src.data;
        int[] dstData = this.data;
        int srcWidth = src.width;
        int dstWidth = this.width;
        int copyWidth = clip.width();
        int srcStartX = clip.x() - x;
        int dstStartX = clip.x();
        for (int row = 0; row < clip.height(); row++) {
            int dstY = clip.y() + row;
            int srcY = dstY - y;
            System.arraycopy(
                    srcData,
                    srcY * srcWidth + srcStartX,
                    dstData,
                    dstY * dstWidth + dstStartX,
                    copyWidth);
        }
    }
}
