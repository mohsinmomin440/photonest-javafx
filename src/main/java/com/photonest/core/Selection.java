package com.photonest.core;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable selection coverage map paired with the tight bounding box of non-zero pixels.
 */
public final class Selection {

    private final Mask mask;
    private final Rect bounds;

    public Selection(Mask mask) {
        Objects.requireNonNull(mask, "mask");
        this.mask = mask.copy();
        this.bounds = computeTightBounds(this.mask);
    }

    public static Selection empty(int width, int height) {
        return new Selection(new Mask(width, height));
    }

    public int width() {
        return mask.width();
    }

    public int height() {
        return mask.height();
    }

    /** Tight bounding box of all non-zero selection pixels, or {@link Rect#EMPTY}. */
    public Rect bounds() {
        return bounds;
    }

    public boolean isEmpty() {
        return bounds.isEmpty();
    }

    /** Returns a defensive copy of the underlying mask so the selection stays immutable. */
    public Mask mask() {
        return mask.copy();
    }

    /** Returns 0..255 coverage at {@code (x, y)}, or 0 outside bounds. */
    public int coverage(int x, int y) {
        if (!bounds.contains(x, y)) {
            return 0;
        }
        return mask.data()[y * mask.width() + x] & 0xFF;
    }

    /** Copies a contiguous horizontal span of unsigned coverage bytes without copying the whole mask. */
    public void copyRow(int y, int x, int length, byte[] dst, int dstOffset) {
        Objects.requireNonNull(dst, "dst");
        if (length < 0 || x < 0 || y < 0 || y >= mask.height() || (long) x + length > mask.width()) {
            throw new IllegalArgumentException("Row span out of selection bounds");
        }
        System.arraycopy(mask.data(), y * mask.width() + x, dst, dstOffset, length);
    }

    private static Rect computeTightBounds(Mask mask) {
        int w = mask.width();
        int h = mask.height();
        byte[] data = mask.data();
        int minX = w;
        int minY = h;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < h; y++) {
            int rowOffset = y * w;
            for (int x = 0; x < w; x++) {
                if ((data[rowOffset + x] & 0xFF) != 0) {
                    if (x < minX) {
                        minX = x;
                    }
                    if (x > maxX) {
                        maxX = x;
                    }
                    if (y < minY) {
                        minY = y;
                    }
                    if (y > maxY) {
                        maxY = y;
                    }
                }
            }
        }
        if (maxX < minX || maxY < minY) {
            return Rect.EMPTY;
        }
        return new Rect(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof Selection other)) {
            return false;
        }
        return mask.width() == other.mask.width()
                && mask.height() == other.mask.height()
                && Arrays.equals(mask.data(), other.mask.data());
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(mask.width(), mask.height());
        result = 31 * result + Arrays.hashCode(mask.data());
        return result;
    }
}
