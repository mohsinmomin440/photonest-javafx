package com.photonest.core;

import java.util.Objects;

/**
 * Integer rectangle; {@code x}/{@code y} inclusive, {@code right}/{@code bottom} exclusive.
 * Negative width or height values are clamped to 0, producing an empty rectangle.
 */
public record Rect(int x, int y, int width, int height) {

    public static final Rect EMPTY = new Rect(0, 0, 0, 0);

    public Rect {
        if (width < 0) {
            width = 0;
        }
        if (height < 0) {
            height = 0;
        }
    }

    public int right() {
        return Math.addExact(x, width);
    }

    public int bottom() {
        return Math.addExact(y, height);
    }

    public boolean isEmpty() {
        return width <= 0 || height <= 0;
    }

    public boolean contains(int px, int py) {
        return !isEmpty()
                && px >= x
                && (long) px < (long) x + width
                && py >= y
                && (long) py < (long) y + height;
    }

    public boolean intersects(Rect other) {
        Objects.requireNonNull(other, "other");
        return !intersect(other).isEmpty();
    }

    public Rect intersect(Rect other) {
        Objects.requireNonNull(other, "other");
        if (isEmpty() || other.isEmpty()) {
            return EMPTY;
        }
        long x1 = Math.max((long) x, (long) other.x);
        long y1 = Math.max((long) y, (long) other.y);
        long x2 = Math.min((long) x + width, (long) other.x + other.width);
        long y2 = Math.min((long) y + height, (long) other.y + other.height);
        if (x2 <= x1 || y2 <= y1) {
            return EMPTY;
        }
        return new Rect((int) x1, (int) y1, (int) (x2 - x1), (int) (y2 - y1));
    }

    /** Returns the bounding rectangle of this and {@code other}. {@link #EMPTY} is neutral. */
    public Rect union(Rect other) {
        Objects.requireNonNull(other, "other");
        if (isEmpty()) {
            return other.isEmpty() ? EMPTY : other;
        }
        if (other.isEmpty()) {
            return this;
        }
        int x1 = Math.min(x, other.x);
        int y1 = Math.min(y, other.y);
        long x2 = Math.max((long) x + width, (long) other.x + other.width);
        long y2 = Math.max((long) y + height, (long) other.y + other.height);
        return new Rect(x1, y1, Math.toIntExact(x2 - x1), Math.toIntExact(y2 - y1));
    }

    public Rect expand(int amount) {
        if (isEmpty()) {
            return EMPTY;
        }
        long nx = (long) x - amount;
        long ny = (long) y - amount;
        long nw = (long) width + 2L * amount;
        long nh = (long) height + 2L * amount;
        if (nw <= 0 || nh <= 0) {
            return EMPTY;
        }
        return new Rect(
                Math.toIntExact(nx),
                Math.toIntExact(ny),
                Math.toIntExact(nw),
                Math.toIntExact(nh));
    }

    public Rect translate(int dx, int dy) {
        if (isEmpty()) {
            return EMPTY;
        }
        return new Rect(Math.addExact(x, dx), Math.addExact(y, dy), width, height);
    }
}
