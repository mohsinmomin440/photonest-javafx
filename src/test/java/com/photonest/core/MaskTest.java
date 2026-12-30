package com.photonest.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link Mask}.
 */
class MaskTest {

    @Test
    void rejectsInvalidDimensions() {
        assertThrows(IllegalArgumentException.class, () -> new Mask(0, 5));
        assertThrows(IllegalArgumentException.class, () -> new Mask(5, 0));
        assertThrows(IllegalArgumentException.class, () -> new Mask(-1, 5));
        assertThrows(IllegalArgumentException.class, () -> new Mask(5, -1));
        assertThrows(IllegalArgumentException.class, () -> new Mask(65_536, 32_768));
    }

    @Test
    void filledAndSetClampToUnsignedEightBitRange() {
        Mask zero = new Mask(1, 1);
        assertEquals(1, zero.width());
        assertEquals(1, zero.height());
        assertEquals(new Rect(0, 0, 1, 1), zero.bounds());
        assertEquals(0, zero.get(0, 0));

        Mask clampedLow = Mask.filled(2, 2, -50);
        Mask clampedHigh = Mask.filled(2, 2, 300);
        Mask clampedMin = Mask.filled(1, 1, Integer.MIN_VALUE);
        Mask clampedMax = Mask.filled(1, 1, Integer.MAX_VALUE);
        Mask midHigh = Mask.filled(2, 2, 200);
        assertEquals(0, clampedMin.get(0, 0));
        assertEquals(255, clampedMax.get(0, 0));
        for (int y = 0; y < 2; y++) {
            for (int x = 0; x < 2; x++) {
                assertEquals(0, clampedLow.get(x, y));
                assertEquals(255, clampedHigh.get(x, y));
                assertEquals(200, midHigh.get(x, y));
            }
        }

        Mask mask = new Mask(3, 2);
        mask.set(0, 0, -10);
        mask.set(1, 0, 128);
        mask.set(2, 0, 255);
        mask.set(2, 1, 999);
        mask.set(0, 1, Integer.MIN_VALUE);
        mask.set(1, 1, Integer.MAX_VALUE);
        assertEquals(0, mask.get(0, 0));
        assertEquals(128, mask.get(1, 0));
        assertEquals(255, mask.get(2, 0));
        assertEquals(255, mask.get(2, 1));
        assertEquals(0, mask.get(0, 1));
        assertEquals(255, mask.get(1, 1));
    }

    @Test
    void getAndSetThrowOnOutOfBounds() {
        Mask mask = new Mask(3, 2);
        assertThrows(IndexOutOfBoundsException.class, () -> mask.get(-1, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> mask.get(0, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> mask.get(3, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> mask.get(0, 2));

        assertThrows(IndexOutOfBoundsException.class, () -> mask.set(-1, 0, 100));
        assertThrows(IndexOutOfBoundsException.class, () -> mask.set(0, -1, 100));
        assertThrows(IndexOutOfBoundsException.class, () -> mask.set(3, 0, 100));
        assertThrows(IndexOutOfBoundsException.class, () -> mask.set(0, 2, 100));
    }

    @Test
    void copyCreatesIndependentDeepCopy() {
        Mask original = Mask.filled(2, 2, 180);
        original.set(1, 0, 42);
        Mask copy = original.copy();

        assertNotSame(original, copy);
        assertNotSame(original.data(), copy.data());
        assertArrayEquals(original.data(), copy.data());

        copy.set(0, 0, 0);
        assertEquals(180, original.get(0, 0));
        assertEquals(0, copy.get(0, 0));
    }
}
