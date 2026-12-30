package com.photonest.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link Selection}.
 */
class SelectionTest {

    @Test
    void nullMaskRejectedAndEmptySelectionHasEmptyBounds() {
        assertThrows(NullPointerException.class, () -> new Selection(null));

        Selection empty = Selection.empty(4, 3);
        assertEquals(4, empty.width());
        assertEquals(3, empty.height());
        assertTrue(empty.isEmpty());
        assertEquals(Rect.EMPTY, empty.bounds());
        assertEquals(0, empty.coverage(0, 0));
        assertEquals(0, empty.coverage(-1, 0));
        assertEquals(0, empty.coverage(4, 3));

        Selection oneByOneEmpty = Selection.empty(1, 1);
        assertTrue(oneByOneEmpty.isEmpty());
        assertEquals(Rect.EMPTY, oneByOneEmpty.bounds());
    }

    @Test
    void tightBoundsHandleSingleUnsignedHighByteAndSparsePixels() {
        Mask single = new Mask(5, 4);
        single.set(2, 3, 200); // signed byte -56 must be recognized as non-zero 200
        Selection singleSel = new Selection(single);
        assertFalse(singleSel.isEmpty());
        assertEquals(new Rect(2, 3, 1, 1), singleSel.bounds());
        assertEquals(200, singleSel.coverage(2, 3));
        assertEquals(0, singleSel.coverage(0, 0));

        Mask sparse = new Mask(6, 5);
        sparse.set(4, 2, 1);
        sparse.set(1, 1, 255);
        Selection sparseSel = new Selection(sparse);
        assertEquals(new Rect(1, 1, 4, 2), sparseSel.bounds());
        assertEquals(255, sparseSel.coverage(1, 1));
        assertEquals(1, sparseSel.coverage(4, 2));
        assertEquals(0, sparseSel.coverage(0, 1));
        assertEquals(0, sparseSel.coverage(5, 2));
        assertEquals(0, sparseSel.coverage(-1, -1));
        assertEquals(0, sparseSel.coverage(10, 10));
    }

    @Test
    void selectionIsImmutableAgainstSourceAndReturnedMaskMutations() {
        Mask source = new Mask(3, 3);
        source.set(1, 1, 150);
        Selection sel = new Selection(source);

        source.set(0, 0, 255);
        source.set(1, 1, 0);
        assertEquals(new Rect(1, 1, 1, 1), sel.bounds());
        assertEquals(150, sel.coverage(1, 1));
        assertEquals(0, sel.coverage(0, 0));

        Mask leaked = sel.mask();
        leaked.set(2, 2, 255);
        assertEquals(0, sel.coverage(2, 2));
        assertEquals(new Rect(1, 1, 1, 1), sel.bounds());
    }

    @Test
    void copyRowCopiesExactSpanAndValidatesBounds() {
        Mask mask = new Mask(4, 3);
        mask.set(1, 1, 10);
        mask.set(2, 1, 200);
        mask.set(3, 1, 255);
        Selection sel = new Selection(mask);

        byte[] dst = new byte[] {99, 99, 99, 99, 99};
        sel.copyRow(1, 1, 3, dst, 1);
        assertArrayEquals(new byte[] {99, 10, (byte) 200, (byte) 255, 99}, dst);

        // Zero-length copy at right edge is valid
        sel.copyRow(1, 4, 0, dst, 0);

        assertThrows(NullPointerException.class, () -> sel.copyRow(0, 0, 1, null, 0));
        assertThrows(IllegalArgumentException.class, () -> sel.copyRow(0, 0, -1, dst, 0));
        assertThrows(IllegalArgumentException.class, () -> sel.copyRow(0, -1, 1, dst, 0));
        assertThrows(IllegalArgumentException.class, () -> sel.copyRow(-1, 0, 1, dst, 0));
        assertThrows(IllegalArgumentException.class, () -> sel.copyRow(3, 0, 1, dst, 0));
        assertThrows(IllegalArgumentException.class, () -> sel.copyRow(0, 2, 3, dst, 0));
        assertThrows(IllegalArgumentException.class, () -> sel.copyRow(0, 1, Integer.MAX_VALUE, dst, 0));
    }

    @Test
    void equalsAndHashCodeCompareDimensionsAndCoverage() {
        Mask a = new Mask(2, 2);
        a.set(1, 0, 128);
        Mask b = new Mask(2, 2);
        b.set(1, 0, 128);
        Mask c = new Mask(2, 2);
        c.set(1, 0, 127);
        Mask differentSize = new Mask(4, 1);
        differentSize.set(1, 0, 128);

        Selection selA = new Selection(a);
        Selection selB = new Selection(b);
        Selection selC = new Selection(c);
        Selection selD = new Selection(differentSize);

        assertEquals(selA, selB);
        assertEquals(selA.hashCode(), selB.hashCode());
        assertNotEquals(selA, selC);
        assertNotEquals(selA, selD);
    }
}
