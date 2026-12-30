package com.photonest.selection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Mask;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link OutlineTracer} verifying 128-threshold edge emission,
 * maximal collinear run joining, L-shapes, holes, and empty/null handling.
 */
class OutlineTracerTest {

    @Test
    void nullEmptyAndSubThresholdSelectionsEmitNoSegments() {
        assertTrue(OutlineTracer.trace(null).isEmpty());
        assertTrue(OutlineTracer.trace(Selection.empty(10, 10)).isEmpty());

        Mask subThreshold = Mask.filled(4, 4, 127);
        assertTrue(OutlineTracer.trace(new Selection(subThreshold)).isEmpty());
    }

    @Test
    void oneByOnePixelEmitsFourUnitSegments() {
        Mask mask = new Mask(5, 5);
        mask.set(2, 3, 128); // exact threshold >= 128
        List<OutlineTracer.Segment> segments = OutlineTracer.trace(new Selection(mask));

        assertEquals(4, segments.size());
        assertEquals(
                Set.of(
                        new OutlineTracer.Segment(2, 3, 3, 3),
                        new OutlineTracer.Segment(2, 4, 3, 4),
                        new OutlineTracer.Segment(2, 3, 2, 4),
                        new OutlineTracer.Segment(3, 3, 3, 4)),
                new HashSet<>(segments));
    }

    @Test
    void threeByTwoRectangleEmitsExactlyFourMaximalSegments() {
        Selection rect = SelectionShapes.rectangle(6, 5, new Rect(1, 2, 3, 2), 0.0);
        List<OutlineTracer.Segment> segments = OutlineTracer.trace(rect);

        assertEquals(4, segments.size());
        assertEquals(
                Set.of(
                        new OutlineTracer.Segment(1, 2, 4, 2),
                        new OutlineTracer.Segment(1, 4, 4, 4),
                        new OutlineTracer.Segment(1, 2, 1, 4),
                        new OutlineTracer.Segment(4, 2, 4, 4)),
                new HashSet<>(segments));

        // Rectangle touching all 4 document edges (Select All 3x2) also emits 4 maximal segments
        Selection full = SelectionOps.selectAll(3, 2);
        List<OutlineTracer.Segment> fullSegments = OutlineTracer.trace(full);
        assertEquals(4, fullSegments.size());
        assertEquals(
                Set.of(
                        new OutlineTracer.Segment(0, 0, 3, 0),
                        new OutlineTracer.Segment(0, 2, 3, 2),
                        new OutlineTracer.Segment(0, 0, 0, 2),
                        new OutlineTracer.Segment(3, 0, 3, 2)),
                new HashSet<>(fullSegments));
    }

    @Test
    void lShapeAndHollowSquareJoinCollinearRunsAccurately() {
        // L-shape:
        // X .
        // X X
        // X X
        Mask lMask = new Mask(4, 4);
        lMask.set(1, 1, 255);
        lMask.set(1, 2, 255);
        lMask.set(1, 3, 255);
        lMask.set(2, 2, 255);
        lMask.set(2, 3, 255);
        List<OutlineTracer.Segment> lSegs = OutlineTracer.trace(new Selection(lMask));

        assertEquals(6, lSegs.size());
        assertEquals(
                Set.of(
                        new OutlineTracer.Segment(1, 1, 2, 1),
                        new OutlineTracer.Segment(2, 2, 3, 2),
                        new OutlineTracer.Segment(1, 4, 3, 4),
                        new OutlineTracer.Segment(1, 1, 1, 4),
                        new OutlineTracer.Segment(2, 1, 2, 2),
                        new OutlineTracer.Segment(3, 2, 3, 4)),
                new HashSet<>(lSegs));

        // 3x3 ring with 1x1 hole in center -> 4 outer + 4 inner = 8 maximal segments
        Mask ring = Mask.filled(3, 3, 255);
        ring.set(1, 1, 50);
        List<OutlineTracer.Segment> ringSegs = OutlineTracer.trace(new Selection(ring));
        assertEquals(8, ringSegs.size());
    }
}
