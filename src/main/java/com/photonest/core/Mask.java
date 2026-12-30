package com.photonest.core;

import java.util.Arrays;

/**
 * 8-bit unsigned coverage map ({@code 0} = none, {@code 255} = full), stored row-major.
 * Used by layer masks and selections.
 */
public final class Mask {

    private final int width;
    private final int height;
    private final byte[] data;

    /** Creates an empty (all-zero) mask of the given positive dimensions. */
    public Mask(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Mask dimensions must be positive: " + width + "x" + height);
        }
        long size = (long) width * height;
        if (size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Mask size exceeds array capacity: " + width + "x" + height);
        }
        this.width = width;
        this.height = height;
        this.data = new byte[(int) size];
    }

    /** Creates a mask filled uniformly with {@code coverage} clamped to 0..255. */
    public static Mask filled(int width, int height, int coverage) {
        Mask mask = new Mask(width, height);
        byte fill = (byte) Math.clamp(coverage, 0, 255);
        if (fill != 0) {
            Arrays.fill(mask.data, fill);
        }
        return mask;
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

    /** Returns the live backing array for hot loops. Elements are unsigned 0..255. */
    public byte[] data() {
        return data;
    }

    public int get(int x, int y) {
        if (x < 0 || x >= width || y < 0 || y >= height) {
            throw new IndexOutOfBoundsException("Coordinates (" + x + ", " + y + ") out of " + width + "x" + height);
        }
        return data[y * width + x] & 0xFF;
    }

    public void set(int x, int y, int coverage) {
        if (x < 0 || x >= width || y < 0 || y >= height) {
            throw new IndexOutOfBoundsException("Coordinates (" + x + ", " + y + ") out of " + width + "x" + height);
        }
        data[y * width + x] = (byte) Math.clamp(coverage, 0, 255);
    }

    public Mask copy() {
        Mask copy = new Mask(width, height);
        System.arraycopy(data, 0, copy.data, 0, data.length);
        return copy;
    }
}
