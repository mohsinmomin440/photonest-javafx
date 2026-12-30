package com.photonest.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link Rect}.
 */
class RectTest {

    @Test
    void emptyConstantAndZeroDimensions() {
        assertEquals(new Rect(0, 0, 0, 0), Rect.EMPTY);
        assertTrue(Rect.EMPTY.isEmpty());
        assertEquals(0, Rect.EMPTY.right());
        assertEquals(0, Rect.EMPTY.bottom());

        Rect zeroWidth = new Rect(10, 20, 0, 5);
        assertTrue(zeroWidth.isEmpty());
        assertEquals(10, zeroWidth.right());
        assertEquals(25, zeroWidth.bottom());

        Rect zeroHeight = new Rect(10, 20, 5, 0);
        assertTrue(zeroHeight.isEmpty());
        assertEquals(15, zeroHeight.right());
        assertEquals(20, zeroHeight.bottom());

        Rect negativeOriginZeroSize = new Rect(-5, -8, 0, 0);
        assertTrue(negativeOriginZeroSize.isEmpty());
        assertEquals(-5, negativeOriginZeroSize.right());
        assertEquals(-8, negativeOriginZeroSize.bottom());
    }

    @Test
    void negativeWidthAndHeightAreClampedToZero() {
        Rect negW = new Rect(4, 7, -10, 5);
        assertEquals(new Rect(4, 7, 0, 5), negW);
        assertTrue(negW.isEmpty());

        Rect negH = new Rect(4, 7, 5, -10);
        assertEquals(new Rect(4, 7, 5, 0), negH);
        assertTrue(negH.isEmpty());

        Rect bothNeg = new Rect(-3, -4, -1, -2);
        assertEquals(new Rect(-3, -4, 0, 0), bothNeg);
        assertTrue(bothNeg.isEmpty());
    }

    @Test
    void oneByOneAndContainsBoundaries() {
        Rect pixel = new Rect(5, 8, 1, 1);
        assertFalse(pixel.isEmpty());
        assertEquals(6, pixel.right());
        assertEquals(9, pixel.bottom());

        assertTrue(pixel.contains(5, 8));
        assertFalse(pixel.contains(6, 8));
        assertFalse(pixel.contains(5, 9));
        assertFalse(pixel.contains(4, 8));
        assertFalse(pixel.contains(5, 7));

        Rect box = new Rect(10, 20, 4, 3);
        assertTrue(box.contains(10, 20));
        assertTrue(box.contains(13, 22));
        assertFalse(box.contains(14, 20));
        assertFalse(box.contains(10, 23));
        assertFalse(box.contains(14, 23));
        assertFalse(box.contains(9, 20));
        assertFalse(box.contains(10, 19));

        assertFalse(Rect.EMPTY.contains(0, 0));
        assertFalse(new Rect(5, 5, 0, 10).contains(5, 5));
        assertFalse(new Rect(5, 5, 10, 0).contains(5, 5));
    }

    @Test
    void negativeCoordinatesWorkForContainsIntersectUnionExpandAndTranslate() {
        Rect neg = new Rect(-10, -20, 4, 6);
        assertFalse(neg.isEmpty());
        assertEquals(-6, neg.right());
        assertEquals(-14, neg.bottom());

        assertTrue(neg.contains(-10, -20));
        assertTrue(neg.contains(-7, -15));
        assertFalse(neg.contains(-6, -20));
        assertFalse(neg.contains(-10, -14));
        assertFalse(neg.contains(-11, -20));
        assertFalse(neg.contains(-10, -21));

        Rect spanningOrigin = new Rect(-8, -18, 12, 22);
        assertEquals(new Rect(-8, -18, 2, 4), neg.intersect(spanningOrigin));
        assertTrue(neg.intersects(spanningOrigin));

        Rect secondNeg = new Rect(-3, -25, 5, 10);
        assertEquals(new Rect(-10, -25, 12, 11), neg.union(secondNeg));

        assertEquals(new Rect(-12, -22, 8, 10), neg.expand(2));
        assertEquals(new Rect(-9, -19, 2, 4), neg.expand(-1));
        assertEquals(new Rect(-13, -15, 4, 6), neg.translate(-3, 5));
    }

    @Test
    void touchingRectsDoNotIntersectButUniteCleanly() {
        Rect left = new Rect(0, 0, 10, 5);
        Rect right = new Rect(10, 0, 8, 5);
        assertEquals(Rect.EMPTY, left.intersect(right));
        assertEquals(Rect.EMPTY, right.intersect(left));
        assertFalse(left.intersects(right));
        assertFalse(right.intersects(left));
        assertEquals(new Rect(0, 0, 18, 5), left.union(right));
        assertEquals(new Rect(0, 0, 18, 5), right.union(left));

        Rect top = new Rect(2, 3, 7, 4);
        Rect bottom = new Rect(2, 7, 7, 6);
        assertEquals(Rect.EMPTY, top.intersect(bottom));
        assertFalse(top.intersects(bottom));
        assertEquals(new Rect(2, 3, 7, 10), top.union(bottom));

        Rect cornerA = new Rect(0, 0, 5, 5);
        Rect cornerB = new Rect(5, 5, 3, 4);
        assertEquals(Rect.EMPTY, cornerA.intersect(cornerB));
        assertFalse(cornerA.intersects(cornerB));
        assertEquals(new Rect(0, 0, 8, 9), cornerA.union(cornerB));
    }

    @Test
    void disjointAndOverlappingIntersectAndUnion() {
        Rect a = new Rect(0, 0, 10, 10);
        Rect disjoint = new Rect(20, 30, 5, 5);
        assertEquals(Rect.EMPTY, a.intersect(disjoint));
        assertFalse(a.intersects(disjoint));
        assertEquals(new Rect(0, 0, 25, 35), a.union(disjoint));

        Rect overlap = new Rect(6, 4, 8, 12);
        assertTrue(a.intersects(overlap));
        assertEquals(new Rect(6, 4, 4, 6), a.intersect(overlap));
        assertEquals(new Rect(6, 4, 4, 6), overlap.intersect(a));
        assertEquals(new Rect(0, 0, 14, 16), a.union(overlap));

        Rect inner = new Rect(2, 3, 4, 5);
        assertEquals(inner, a.intersect(inner));
        assertEquals(a, a.union(inner));
    }

    @Test
    void emptyRectsAreNeutralForUnionAndYieldEmptyOnIntersect() {
        Rect normal = new Rect(15, 25, 10, 20);
        Rect emptyOffset = new Rect(500, 600, 0, 8);
        Rect emptyNegative = new Rect(-100, -200, 7, -3);

        assertEquals(normal, Rect.EMPTY.union(normal));
        assertEquals(normal, normal.union(Rect.EMPTY));
        assertEquals(normal, emptyOffset.union(normal));
        assertEquals(normal, normal.union(emptyOffset));
        assertEquals(normal, emptyNegative.union(normal));
        assertEquals(normal, normal.union(emptyNegative));

        assertEquals(Rect.EMPTY, Rect.EMPTY.union(Rect.EMPTY));
        assertEquals(Rect.EMPTY, emptyOffset.union(emptyNegative));
        assertEquals(Rect.EMPTY, Rect.EMPTY.union(emptyOffset));

        assertEquals(Rect.EMPTY, normal.intersect(Rect.EMPTY));
        assertEquals(Rect.EMPTY, Rect.EMPTY.intersect(normal));
        assertEquals(Rect.EMPTY, normal.intersect(emptyOffset));
        assertFalse(normal.intersects(emptyOffset));
    }

    @Test
    void expandHandlesEmptyShrinkToEmptyAndIdentity() {
        assertEquals(Rect.EMPTY, Rect.EMPTY.expand(5));
        assertEquals(Rect.EMPTY, Rect.EMPTY.expand(-5));
        assertEquals(Rect.EMPTY, new Rect(12, 34, 0, 10).expand(4));
        assertEquals(Rect.EMPTY, new Rect(12, 34, 10, -2).expand(4));

        Rect r = new Rect(10, 20, 6, 8);
        assertEquals(r, r.expand(0));
        assertEquals(new Rect(7, 17, 12, 14), r.expand(3));
        assertEquals(new Rect(12, 22, 2, 4), r.expand(-2));

        // Exact shrink to 0 width or height
        assertEquals(Rect.EMPTY, r.expand(-3));
        assertEquals(Rect.EMPTY, new Rect(10, 20, 8, 6).expand(-3));
        // Over-shrink past 0
        assertEquals(Rect.EMPTY, r.expand(-4));
        assertEquals(Rect.EMPTY, r.expand(Integer.MIN_VALUE));
    }

    @Test
    void translateHandlesEmptyAndValidOffsets() {
        assertEquals(Rect.EMPTY, Rect.EMPTY.translate(10, -5));
        assertEquals(Rect.EMPTY, new Rect(10, 20, 0, 5).translate(3, 4));
        assertEquals(Rect.EMPTY, new Rect(10, 20, 5, 0).translate(3, 4));

        Rect r = new Rect(5, 10, 3, 4);
        assertEquals(r, r.translate(0, 0));
        assertEquals(new Rect(8, 5, 3, 4), r.translate(3, -5));
    }

    @Test
    void nullAndOverflowGuards() {
        Rect r = new Rect(0, 0, 10, 10);
        assertThrows(NullPointerException.class, () -> r.intersect(null));
        assertThrows(NullPointerException.class, () -> r.intersects(null));
        assertThrows(NullPointerException.class, () -> r.union(null));

        Rect nearMax = new Rect(Integer.MAX_VALUE - 2, 0, 5, 5);
        assertThrows(ArithmeticException.class, () -> nearMax.translate(3, 0));
        assertThrows(ArithmeticException.class, () -> new Rect(0, Integer.MAX_VALUE - 2, 5, 5).translate(0, 3));
        assertThrows(ArithmeticException.class, () -> new Rect(0, 0, 10, 10).expand(Integer.MAX_VALUE));
        assertThrows(
                ArithmeticException.class,
                () -> new Rect(-10, 0, 10, 5).union(new Rect(Integer.MAX_VALUE - 5, 0, 5, 5)));
    }

    @Test
    void containsHandlesRectsWhoseRightOrBottomExceedsIntMax() {
        // Non-empty rectangle at x=1 with width=Integer.MAX_VALUE covers [1, 2147483648).
        // Its own top-left origin (1, 0) must be contained in it, consistent with intersects().
        Rect wide = new Rect(1, 0, Integer.MAX_VALUE, 1);
        assertFalse(wide.isEmpty());
        assertTrue(wide.intersects(new Rect(1, 0, 1, 1)));
        assertTrue(wide.contains(1, 0));

        Rect nearMax = new Rect(Integer.MAX_VALUE - 5, Integer.MAX_VALUE - 4, 10, 10);
        assertTrue(nearMax.intersects(new Rect(Integer.MAX_VALUE - 1, Integer.MAX_VALUE - 1, 1, 1)));
        assertTrue(nearMax.contains(Integer.MAX_VALUE - 1, Integer.MAX_VALUE - 1));
        assertThrows(ArithmeticException.class, wide::right);
        assertThrows(ArithmeticException.class, nearMax::bottom);
    }
}
