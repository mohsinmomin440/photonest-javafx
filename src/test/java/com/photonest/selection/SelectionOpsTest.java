package com.photonest.selection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Mask;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link SelectionOps} and {@link SelectionShapes}.
 */
class SelectionOpsTest {

    @Test
    void shapesRasterizeRectangleEllipseAndPolygonWithEdgeCases() {
        // Rectangle clipped and empty cases
        Selection rect = SelectionShapes.rectangle(10, 8, new Rect(2, 1, 4, 3), 0.0);
        assertEquals(new Rect(2, 1, 4, 3), rect.bounds());
        assertEquals(255, rect.coverage(2, 1));
        assertEquals(255, rect.coverage(5, 3));
        assertEquals(0, rect.coverage(6, 3));

        Selection emptyRect = SelectionShapes.rectangle(10, 8, Rect.EMPTY, 0.0);
        assertNotNull(emptyRect);
        assertTrue(emptyRect.isEmpty());
        Selection outsideRect = SelectionShapes.rectangle(10, 8, new Rect(12, 0, 4, 4), 0.0);
        assertTrue(outsideRect.isEmpty());

        // Ellipse: 1x1 inscribed circle -> 12/16 subpixels = 191; 8x8 -> center 255, corners 0, AA rim
        Selection oneEllipse = SelectionShapes.ellipse(1, 1, new Rect(0, 0, 1, 1), 0.0);
        assertEquals(191, oneEllipse.coverage(0, 0));

        Selection circle = SelectionShapes.ellipse(12, 12, new Rect(2, 2, 8, 8), 0.0);
        assertEquals(255, circle.coverage(5, 5));
        assertEquals(0, circle.coverage(2, 2));
        int rim = circle.coverage(3, 2);
        assertTrue(rim > 0 && rim < 255, "Expected AA rim coverage in 1..254, got " + rim);

        // Polygon (Java2D TYPE_BYTE_GRAY AA) and < 3 points empty
        assertTrue(SelectionShapes.polygon(10, 10, List.of(new double[] {1, 1}, new double[] {5, 5}), 0.0).isEmpty());
        Selection tri = SelectionShapes.polygon(
                20,
                20,
                List.of(new double[] {2.0, 2.0}, new double[] {18.0, 2.0}, new double[] {10.0, 18.0}),
                0.0);
        assertEquals(255, tri.coverage(10, 6));
        assertEquals(0, tri.coverage(1, 1));

        // Feathered ellipse creates soft boundary values
        Selection featheredEllipse = SelectionShapes.ellipse(24, 24, new Rect(6, 6, 12, 12), 1.5);
        int outerFeather = featheredEllipse.coverage(5, 12);
        assertTrue(outerFeather > 0 && outerFeather < 128);
        assertEquals(255, featheredEllipse.coverage(12, 12));

        // 1x1 selection operations (feather, expand, contract)
        Selection one = SelectionOps.selectAll(1, 1);
        assertEquals(255, SelectionOps.feather(one, 2.0).coverage(0, 0));
        assertEquals(255, SelectionOps.expand(one, 1).coverage(0, 0));
        assertTrue(SelectionOps.contract(one, 1).isEmpty());
    }

    @Test
    void combineModesInvertAndSoftCoverageMatchExactFormulas() {
        Selection a = SelectionShapes.rectangle(10, 10, new Rect(1, 1, 4, 4), 0.0); // 1..4
        Selection b = SelectionShapes.rectangle(10, 10, new Rect(3, 3, 4, 4), 0.0); // 3..6

        assertEquals(b, SelectionOps.combine(a, b, SelectionOps.CombineMode.NEW, 10, 10));
        assertEquals(a, SelectionOps.combine(null, a, SelectionOps.CombineMode.ADD, 10, 10));
        assertEquals(a, SelectionOps.combine(null, a, SelectionOps.CombineMode.INTERSECT, 10, 10));
        assertTrue(SelectionOps.combine(null, a, SelectionOps.CombineMode.SUBTRACT, 10, 10).isEmpty());

        Selection union = SelectionOps.add(a, b, 10, 10);
        assertEquals(255, union.coverage(2, 2));
        assertEquals(255, union.coverage(3, 3));
        assertEquals(255, union.coverage(5, 5));
        assertEquals(0, union.coverage(0, 0));

        Selection sub = SelectionOps.subtract(a, b, 10, 10);
        assertEquals(255, sub.coverage(2, 2));
        assertEquals(0, sub.coverage(3, 3));
        assertEquals(0, sub.coverage(5, 5));

        Selection inter = SelectionOps.intersect(a, b, 10, 10);
        assertEquals(new Rect(3, 3, 2, 2), inter.bounds());
        assertEquals(255, inter.coverage(4, 4));
        assertEquals(0, inter.coverage(2, 2));

        // Disjoint intersection or full subtraction returns non-null Selection.empty
        Selection disjoint = SelectionShapes.rectangle(10, 10, new Rect(7, 7, 2, 2), 0.0);
        Selection emptyInter = SelectionOps.intersect(a, disjoint, 10, 10);
        assertNotNull(emptyInter);
        assertTrue(emptyInter.isEmpty());
        Selection emptySub = SelectionOps.subtract(a, a, 10, 10);
        assertNotNull(emptySub);
        assertTrue(emptySub.isEmpty());

        // Soft values: a=100, b=180
        Mask ma = Mask.filled(2, 2, 100);
        Mask mb = Mask.filled(2, 2, 180);
        Selection sa = new Selection(ma);
        Selection sb = new Selection(mb);
        assertEquals(180, SelectionOps.add(sa, sb, 2, 2).coverage(0, 0));
        assertEquals(75, SelectionOps.subtract(sa, sb, 2, 2).coverage(0, 0)); // min(100, 255-180)
        assertEquals(100, SelectionOps.intersect(sa, sb, 2, 2).coverage(0, 0));
        assertEquals(155, SelectionOps.invert(sa, 2, 2).coverage(0, 0));

        // Select All and Invert symmetry (empty never null)
        Selection all = SelectionOps.selectAll(6, 5);
        assertEquals(255, all.coverage(0, 0));
        assertEquals(255, all.coverage(5, 4));
        Selection invAll = SelectionOps.invert(all, 6, 5);
        assertNotNull(invAll);
        assertTrue(invAll.isEmpty());
        assertEquals(all, SelectionOps.invert(invAll, 6, 5));
        assertTrue(SelectionOps.invert(null, 6, 5).isEmpty());
        assertEquals(a, SelectionOps.invert(SelectionOps.invert(a, 10, 10), 10, 10));
    }

    @Test
    void featherProducesSoftEdgesForBothGaussianAndBoxBlurPaths() {
        assertNull(SelectionOps.feather(null, 3.0));
        Selection empty = Selection.empty(10, 10);
        assertTrue(SelectionOps.feather(empty, 3.0).isEmpty());

        // Edge clamping preserves constant Select All = 255 for both sigma < 8 and sigma >= 8
        Selection all = SelectionOps.selectAll(40, 40);
        assertEquals(all, SelectionOps.feather(all, 2.5));
        assertEquals(all, SelectionOps.feather(all, 10.0));

        // Exact Gaussian path (radius = 2.0 < 8.0): 16x16 box has center 8 px (> 3*sigma=6) from all edges -> 255
        Selection box = SelectionShapes.rectangle(36, 36, new Rect(10, 10, 16, 16), 0.0);
        Selection featheredSmall = SelectionOps.feather(box, 2.0);
        assertEquals(255, featheredSmall.coverage(18, 18));
        int justOutside = featheredSmall.coverage(9, 18);
        int justInside = featheredSmall.coverage(10, 18);
        assertTrue(justOutside > 0 && justOutside < 128, "Expected soft outer bleed, got " + justOutside);
        assertTrue(justInside > 128 && justInside < 255, "Expected soft inner edge, got " + justInside);
        assertEquals(justOutside, featheredSmall.coverage(26, 18)); // symmetry

        // Box-blur Gaussian path (radius = 10.0 >= 8.0) on large parallel mask (120x90)
        Selection bigBox = SelectionShapes.rectangle(120, 90, new Rect(20, 10, 80, 70), 0.0);
        Selection featheredLarge = SelectionOps.feather(bigBox, 10.0);
        assertEquals(255, featheredLarge.coverage(60, 45));
        int outerLarge = featheredLarge.coverage(15, 45);
        int innerLarge = featheredLarge.coverage(22, 45);
        assertTrue(outerLarge > 0 && outerLarge < 128, "Expected soft outer bleed for r=10, got " + outerLarge);
        assertTrue(innerLarge > 128 && innerLarge < 255, "Expected soft inner edge for r=10, got " + innerLarge);
    }

    @Test
    void expandAndContractUseCircularRadiiAndContractFromDocumentEdges() {
        // 1-px seed expanded by circular radius 2
        Mask dotMask = new Mask(11, 11);
        dotMask.set(5, 5, 255);
        Selection expanded = SelectionOps.expand(new Selection(dotMask), 2);
        assertEquals(255, expanded.coverage(5, 3)); // dist=2 -> inside
        assertEquals(255, expanded.coverage(7, 5)); // dist=2 -> inside
        assertEquals(255, expanded.coverage(6, 6)); // dist=sqrt(2) -> inside
        assertEquals(0, expanded.coverage(7, 6));   // dist=sqrt(5) > 2 -> outside
        assertEquals(0, expanded.coverage(3, 3));   // dist=sqrt(8) > 2 -> outside

        // Select All + Contract shrinks inward from all 4 document edges
        Selection all = SelectionOps.selectAll(10, 8);
        Selection contracted = SelectionOps.contract(all, 2);
        assertEquals(new Rect(2, 2, 6, 4), contracted.bounds());
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 10; x++) {
                int expected = (x >= 2 && x < 8 && y >= 2 && y < 6) ? 255 : 0;
                assertEquals(expected, contracted.coverage(x, y), "Mismatch at (" + x + "," + y + ")");
            }
        }

        // Binary mask with holes matches circular Euclidean distance on both expand and contract
        Mask binaryHole = Mask.filled(31, 31, 255);
        for (int y = 12; y <= 18; y++) {
            for (int x = 14; x <= 16; x++) {
                binaryHole.set(x, y, 0);
            }
        }
        Selection holeSel = new Selection(binaryHole);
        Selection eroded = SelectionOps.contract(holeSel, 4);
        assertEquals(0, eroded.coverage(10, 15)); // distance 4 from x=14
        assertEquals(255, eroded.coverage(9, 15)); // distance 5 from x=14 and x=0 border (x >= 4)
        Selection dilated = SelectionOps.expand(SelectionShapes.rectangle(31, 31, new Rect(10, 10, 5, 5), 0.0), 4);
        assertEquals(0, dilated.coverage(17, 17));   // dx=3, dy=3 -> 3^2+3^2=18 > 16
        assertEquals(255, dilated.coverage(17, 16)); // dx=3, dy=2 -> 13 <= 16

        // Soft/feathered mask contract & expand match brute-force circular disk extrema bit-for-bit
        Selection soft = SelectionOps.feather(SelectionShapes.rectangle(36, 36, new Rect(10, 10, 16, 16), 0.0), 2.5);
        Selection softExp = SelectionOps.expand(soft, 5);
        Selection softCon = SelectionOps.contract(soft, 5);
        assertEquals(soft.coverage(10, 18), softExp.coverage(5, 18));
        assertTrue(softExp.coverage(6, 18) > soft.coverage(6, 18));
        assertTrue(softCon.coverage(18, 18) < soft.coverage(18, 18));
        for (int y = 0; y < 36; y++) {
            for (int x = 0; x < 36; x++) {
                int refMax = 0;
                int refMin = 255;
                for (int dy = -5; dy <= 5; dy++) {
                    for (int dx = -5; dx <= 5; dx++) {
                        if (dx * dx + dy * dy <= 25) {
                            int sx = x + dx;
                            int sy = y + dy;
                            int v = (sx >= 0 && sx < 36 && sy >= 0 && sy < 36) ? soft.coverage(sx, sy) : 0;
                            if (v > refMax) refMax = v;
                            if (v < refMin) refMin = v;
                        }
                    }
                }
                assertEquals(refMax, softExp.coverage(x, y), "Expand mismatch at (" + x + "," + y + ")");
                assertEquals(refMin, softCon.coverage(x, y), "Contract mismatch at (" + x + "," + y + ")");
            }
        }

        // Large 1920x1080 Select All + Contract(100) runs in linear O(W*H) time well under 1s
        Selection hdAll = SelectionOps.selectAll(1920, 1080);
        long startNs = System.nanoTime();
        Selection hdContracted = SelectionOps.contract(hdAll, 100);
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        assertEquals(new Rect(100, 100, 1720, 880), hdContracted.bounds());
        assertTrue(elapsedMs < 1500L, "Expected fast 1080p Contract(100), took " + elapsedMs + " ms");

        // Over-contracting returns empty, never null
        Selection overContracted = SelectionOps.contract(SelectionOps.selectAll(5, 5), 3);
        assertNotNull(overContracted);
        assertTrue(overContracted.isEmpty());

        assertThrows(IllegalArgumentException.class, () -> SelectionOps.expand(all, 0));
        assertThrows(IllegalArgumentException.class, () -> SelectionOps.contract(all, 0));
        assertThrows(IllegalArgumentException.class, () -> SelectionOps.feather(all, -1.0));
    }
}
