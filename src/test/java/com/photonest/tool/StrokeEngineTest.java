package com.photonest.tool;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Document;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.history.History;
import com.photonest.history.MaskEdit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link StrokeEngine}: dab spacing across sparse/dense paths, opacity capping,
 * radial hardness profiles, layer enlargement undo/redo, cancellation, selection masking, and
 * 50-step sequential undo/redo fidelity.
 */
class StrokeEngineTest {

    @Test
    void sparseTwoPointVsDenseTwentyPointStrokeHasNoGapsAndMatchesClosely() {
        Document sparseDoc = new Document(96, 64);
        RasterLayer sparseLayer = new RasterLayer("Sparse", new PixelImage(96, 64));
        sparseDoc.addLayer(0, sparseLayer);
        History sparseHistory = new History(sparseDoc);

        Document denseDoc = new Document(96, 64);
        RasterLayer denseLayer = new RasterLayer("Dense", new PixelImage(96, 64));
        denseDoc.addLayer(0, denseLayer);
        History denseHistory = new History(denseDoc);

        double startX = 6.5;
        double startY = 6.5;
        double endX = 74.5;
        double endY = 42.5;
        double diameter = 16.0;
        double hardness = 0.8;
        double opacity = 0.7;
        double flow = 0.6;
        int color = 0xFF3366CC;

        StrokeEngine sparseEngine = new StrokeEngine();
        sparseEngine.begin(
                sparseDoc, sparseLayer, StrokeEngine.Mode.BRUSH, color, diameter, hardness, opacity, flow, startX, startY);
        sparseEngine.strokeTo(endX, endY);
        sparseEngine.finish(sparseHistory, "Sparse");

        StrokeEngine denseEngine = new StrokeEngine();
        denseEngine.begin(
                denseDoc, denseLayer, StrokeEngine.Mode.BRUSH, color, diameter, hardness, opacity, flow, startX, startY);
        int steps = 20;
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            denseEngine.strokeTo(startX + (endX - startX) * t, startY + (endY - startY) * t);
        }
        denseEngine.finish(denseHistory, "Dense");

        int[] sparsePixels = sparseLayer.pixels().data();
        int[] densePixels = denseLayer.pixels().data();

        // Every point sampled along the straight centerline must have strong, gap-free coverage
        for (int s = 0; s <= 100; s++) {
            double t = s / 100.0;
            int px = (int) Math.floor(startX + (endX - startX) * t);
            int py = (int) Math.floor(startY + (endY - startY) * t);
            int alpha = (sparsePixels[py * 96 + px] >>> 24) & 0xFF;
            assertTrue(alpha >= 150, "Expected gap-free centerline coverage at (" + px + "," + py + ") got alpha=" + alpha);
        }

        int maxAlphaDiff = 0;
        for (int i = 0; i < sparsePixels.length; i++) {
            int sa = (sparsePixels[i] >>> 24) & 0xFF;
            int da = (densePixels[i] >>> 24) & 0xFF;
            maxAlphaDiff = Math.max(maxAlphaDiff, Math.abs(sa - da));
        }
        assertTrue(maxAlphaDiff <= 3, "Sparse vs dense straight stroke max alpha diff was " + maxAlphaDiff);

        // Curved stroke split into coarse jumps (4 segments) vs dense (40 segments) has zero gaps
        Document curveCoarseDoc = new Document(96, 64);
        RasterLayer curveCoarse = new RasterLayer("CoarseCurve", new PixelImage(96, 64));
        curveCoarseDoc.addLayer(0, curveCoarse);

        StrokeEngine curveEngine = new StrokeEngine();
        curveEngine.begin(
                curveCoarseDoc, curveCoarse, StrokeEngine.Mode.BRUSH, 0xFFFF0000, 10.0, 1.0, 1.0, 1.0, 8.5, 50.5);
        for (int seg = 1; seg <= 4; seg++) {
            double t = seg / 4.0;
            double bx = quadraticBezier(8.5, 48.5, 88.5, t);
            double by = quadraticBezier(50.5, 4.5, 50.5, t);
            curveEngine.strokeTo(bx, by);
        }
        curveEngine.finish(new History(curveCoarseDoc), "Curve");

        int[] curveData = curveCoarse.pixels().data();
        for (int seg = 0; seg <= 4; seg++) {
            double t0 = Math.max(0.0, (seg - 1) / 4.0);
            double t1 = seg / 4.0;
            if (seg == 0) {
                t0 = 0.0;
            }
            for (int k = 0; k <= 20; k++) {
                double u = t0 + (t1 - t0) * (k / 20.0);
                // Check straight segment chords traversed by strokeTo
                double x0 = quadraticBezier(8.5, 48.5, 88.5, t0);
                double y0 = quadraticBezier(50.5, 4.5, 50.5, t0);
                double x1 = quadraticBezier(8.5, 48.5, 88.5, t1);
                double y1 = quadraticBezier(50.5, 4.5, 50.5, t1);
                double frac = k / 20.0;
                int px = (int) Math.floor(x0 + (x1 - x0) * frac);
                int py = (int) Math.floor(y0 + (y1 - y0) * frac);
                int a = (curveData[py * 96 + px] >>> 24) & 0xFF;
                assertTrue(a > 200, "Gap along fast curved segment at (" + px + "," + py + "), alpha=" + a);
            }
        }
    }

    @Test
    void fiftyPercentOpacityStrokeCrossingItselfNeverExceedsFiftyPercentOpacity() {
        // Over transparent pixels: alpha <= 128 even after crossing center 10 times
        Document transDoc = new Document(64, 64);
        RasterLayer transLayer = new RasterLayer("Trans", new PixelImage(64, 64));
        transDoc.addLayer(0, transLayer);
        History transHistory = new History(transDoc);

        StrokeEngine engine = new StrokeEngine();
        engine.begin(transDoc, transLayer, StrokeEngine.Mode.BRUSH, 0xFFFF0000, 14.0, 1.0, 0.5, 1.0, 12.5, 32.5);
        for (int pass = 0; pass < 10; pass++) {
            engine.strokeTo(pass % 2 == 0 ? 52.5 : 12.5, 32.5);
            engine.strokeTo(32.5, pass % 2 == 0 ? 52.5 : 12.5);
            engine.strokeTo(32.5, 32.5);
        }
        engine.finish(transHistory, "Cross50");

        int maxAlpha = 0;
        for (int argb : transLayer.pixels().data()) {
            maxAlpha = Math.max(maxAlpha, (argb >>> 24) & 0xFF);
        }
        assertEquals(128, maxAlpha, "50% opacity stroke must peak at 128 alpha over transparent");
        int center = transLayer.pixels().data()[32 * 64 + 32];
        assertEquals(0x80FF0000, center);

        // Over opaque white with partial flow (0.35): repeated crossings accumulate coverage to 1.0,
        // yet blended pixel never exceeds 50% opacity (0xFFFF8080).
        Document whiteDoc = new Document(64, 64);
        PixelImage whiteImg = new PixelImage(64, 64);
        Arrays.fill(whiteImg.data(), 0xFFFFFFFF);
        RasterLayer whiteLayer = new RasterLayer("White", whiteImg);
        whiteDoc.addLayer(0, whiteLayer);
        History whiteHistory = new History(whiteDoc);

        engine.begin(whiteDoc, whiteLayer, StrokeEngine.Mode.BRUSH, 0xFFFF0000, 14.0, 1.0, 0.5, 0.35, 16.5, 32.5);
        for (int pass = 0; pass < 20; pass++) {
            engine.strokeTo(pass % 2 == 0 ? 48.5 : 16.5, 32.5);
        }
        engine.finish(whiteHistory, "CrossWhite50");

        int centerWhite = whiteLayer.pixels().data()[32 * 64 + 32];
        assertEquals(0xFFFF8080, centerWhite);
        for (int argb : whiteLayer.pixels().data()) {
            int g = (argb >>> 8) & 0xFF;
            int b = argb & 0xFF;
            assertTrue(g >= 128 && b >= 128, "50% red over white must never push G/B below 128, got " + Integer.toHexString(argb));
        }

        // Exact carryDistance == spacing edge case must not double-stamp at (lastX, lastY) on short segments
        Document carryDoc = new Document(32, 32);
        RasterLayer carryLayer = new RasterLayer("Carry", new PixelImage(32, 32));
        carryDoc.addLayer(0, carryLayer);
        // diameter = 10 -> spacing = 1.5; start at x=10.5, step 0.75 (carry=0.75), step 0.75 (carry=1.5==spacing),
        // then short step 0.5 -> stamps at x=12.0 (traveled 0) so carry must be 0.5, not clamped 1.5!
        engine.begin(carryDoc, carryLayer, StrokeEngine.Mode.BRUSH, 0xFFFF0000, 10.0, 1.0, 0.5, 0.5, 10.5, 16.5);
        engine.strokeTo(11.25, 16.5);
        engine.strokeTo(12.00, 16.5);
        engine.strokeTo(12.50, 16.5);
        engine.strokeTo(13.00, 16.5);
        engine.finish(new History(carryDoc), "CarryEdge");
        Document directDoc = new Document(32, 32);
        RasterLayer directLayer = new RasterLayer("Direct", new PixelImage(32, 32));
        directDoc.addLayer(0, directLayer);
        engine.begin(directDoc, directLayer, StrokeEngine.Mode.BRUSH, 0xFFFF0000, 10.0, 1.0, 0.5, 0.5, 10.5, 16.5);
        engine.strokeTo(13.00, 16.5);
        engine.finish(new History(directDoc), "DirectCarryEdge");
        assertArrayEquals(directLayer.pixels().data(), carryLayer.pixels().data());

        int maxCarryAlpha = 0;
        for (int argb : carryLayer.pixels().data()) {
            maxCarryAlpha = Math.max(maxCarryAlpha, (argb >>> 24) & 0xFF);
        }
        assertTrue(maxCarryAlpha <= 128);
    }

    @Test
    void hardnessZeroHalfAndOneMatchExactRadialProfiles() {
        int[] hardZero = singleDabPixels(0.0);
        int[] hardHalf = singleDabPixels(0.5);
        int[] hardOne = singleDabPixels(1.0);

        // Dab at (30.5, 30.5), diameter=20 (radius=10)
        // Pixel (30+dx, 30) center is at distance = dx from center.
        assertEquals(255, alphaAt(hardOne, 64, 30, 30)); // dist=0
        assertEquals(255, alphaAt(hardOne, 64, 39, 30)); // dist=9 -> clamp(10-9+0.5)=1.0
        assertEquals(128, alphaAt(hardOne, 64, 40, 30)); // dist=10 -> clamp(10-10+0.5)=0.5
        assertEquals(0, alphaAt(hardOne, 64, 41, 30));   // dist=11 -> 0

        // hardness=0.5: d <= 0.5 -> 255; d=0.7 -> t=0.6 -> smoothstep(0.6)=0.648 -> 165; d=0.8 -> 90; d>=1 -> 0
        assertEquals(255, alphaAt(hardHalf, 64, 35, 30)); // dist=5, d=0.5
        assertEquals(165, alphaAt(hardHalf, 64, 37, 30)); // dist=7, d=0.7
        assertEquals(90, alphaAt(hardHalf, 64, 38, 30));  // dist=8, d=0.8
        assertEquals(0, alphaAt(hardHalf, 64, 40, 30));   // dist=10, d=1.0

        // hardness=0.0: d=0 -> 255; d=0.5 -> t=0.5 -> 128; d=0.7 -> t=0.3 -> 0.216 -> 55; d=1.0 -> 0
        assertEquals(255, alphaAt(hardZero, 64, 30, 30));
        assertEquals(128, alphaAt(hardZero, 64, 35, 30));
        assertEquals(55, alphaAt(hardZero, 64, 37, 30));
        assertEquals(0, alphaAt(hardZero, 64, 40, 30));

        // Monotonic ordering across radial distances for hardness 0
        int prev = 255;
        for (int dx = 0; dx <= 11; dx++) {
            int cur = alphaAt(hardZero, 64, 30 + dx, 30);
            assertTrue(cur <= prev, "Hardness 0 profile must not increase radially");
            prev = cur;
        }
    }

    @Test
    void paintingOutsideSmallerLayerEnlargesAtomicallyAndSingleUndoRestoresExactBounds() {
        Document doc = new Document(40, 30);
        int[] initialSmall = new int[6 * 5];
        for (int i = 0; i < initialSmall.length; i++) {
            initialSmall[i] = 0xFF102000 + i;
        }
        PixelImage smallImg = new PixelImage(6, 5);
        System.arraycopy(initialSmall, 0, smallImg.data(), 0, initialSmall.length);
        RasterLayer layer = new RasterLayer("Small", smallImg, 12, 10);
        doc.addLayer(0, layer);
        History history = new History(doc);

        StrokeEngine engine = new StrokeEngine();
        // Start inside small layer (14.5, 12.5), drag outside to (4.5, 4.5)
        engine.begin(doc, layer, StrokeEngine.Mode.BRUSH, 0xFF00FF80, 6.0, 1.0, 1.0, 1.0, 14.5, 12.5);
        engine.strokeTo(4.5, 4.5);
        engine.finish(history, "Brush Enlarge");

        assertEquals(1, history.size());
        assertEquals(0, layer.offsetX());
        assertEquals(0, layer.offsetY());
        assertEquals(40, layer.pixels().width());
        assertEquals(30, layer.pixels().height());

        // Painted outside and inside pixels exist, while untouched corner of original layer is preserved
        assertEquals(0xFF00FF80, layer.pixels().data()[4 * 40 + 4]);
        assertEquals(0xFF00FF80, layer.pixels().data()[12 * 40 + 14]);
        assertEquals(initialSmall[4 * 6 + 5], layer.pixels().data()[14 * 40 + 17]);

        int[] enlargedSnapshot = layer.pixels().data().clone();

        // Single undo restores exact original 6x5 size, (12, 10) offset, and initial pixels
        history.undo();
        assertFalse(history.canUndo());
        assertEquals(12, layer.offsetX());
        assertEquals(10, layer.offsetY());
        assertEquals(6, layer.pixels().width());
        assertEquals(5, layer.pixels().height());
        assertArrayEquals(initialSmall, layer.pixels().data());

        // Redo restores enlarged layer identically
        history.redo();
        assertEquals(0, layer.offsetX());
        assertEquals(0, layer.offsetY());
        assertEquals(40, layer.pixels().width());
        assertEquals(30, layer.pixels().height());
        assertArrayEquals(enlargedSnapshot, layer.pixels().data());

        // Negative-offset layer enlargement preserves offscreen origin union
        Document negDoc = new Document(20, 20);
        PixelImage negImg = new PixelImage(6, 6);
        Arrays.fill(negImg.data(), 0xFF445566);
        RasterLayer negLayer = new RasterLayer("Neg", negImg, -3, -2);
        negDoc.addLayer(0, negLayer);
        History negHistory = new History(negDoc);

        engine.begin(negDoc, negLayer, StrokeEngine.Mode.BRUSH, 0xFFFFAA00, 4.0, 1.0, 1.0, 1.0, 15.5, 15.5);
        engine.finish(negHistory, "Brush Neg");

        assertEquals(1, negHistory.size());
        assertEquals(-3, negLayer.offsetX());
        assertEquals(-2, negLayer.offsetY());
        assertEquals(23, negLayer.pixels().width());
        assertEquals(22, negLayer.pixels().height());
        assertEquals(0xFF445566, negLayer.pixels().data()[0]); // offscreen (-3,-2) preserved
        assertEquals(0xFFFFAA00, negLayer.pixels().data()[(15 - (-2)) * 23 + (15 - (-3))]);

        negHistory.undo();
        assertEquals(-3, negLayer.offsetX());
        assertEquals(-2, negLayer.offsetY());
        assertEquals(6, negLayer.pixels().width());
        assertEquals(6, negLayer.pixels().height());
    }

    @Test
    void cancelRestoresExactEarlierPixelsAndPushesZeroEdits() {
        // Normal in-bounds stroke cancel
        Document doc = new Document(32, 32);
        PixelImage img = new PixelImage(32, 32);
        for (int i = 0; i < img.data().length; i++) {
            img.data()[i] = 0xFF203040 + (i % 17);
        }
        int[] initial = img.data().clone();
        RasterLayer layer = new RasterLayer("Base", img);
        doc.addLayer(0, layer);
        History history = new History(doc);
        List<Rect> notified = new ArrayList<>();
        doc.addListener((dirty, kind) -> notified.add(dirty));

        StrokeEngine engine = new StrokeEngine();
        engine.begin(doc, layer, StrokeEngine.Mode.BRUSH, 0xFFFF00FF, 8.0, 1.0, 1.0, 1.0, 10.5, 10.5);
        engine.strokeTo(22.5, 22.5);
        assertFalse(Arrays.equals(initial, layer.pixels().data()));
        long revBeforeCancel = doc.revision();

        engine.cancel();
        assertFalse(engine.isActive());
        assertEquals(0, history.size());
        assertEquals(revBeforeCancel + 1, doc.revision());
        assertFalse(notified.isEmpty());
        assertArrayEquals(initial, layer.pixels().data());

        // Enlarged stroke cancel restores smaller dimensions & offset
        Document smallDoc = new Document(30, 30);
        PixelImage small = new PixelImage(4, 4);
        Arrays.fill(small.data(), 0xFFABCDEF);
        int[] smallInitial = small.data().clone();
        RasterLayer smallLayer = new RasterLayer("Small", small, 10, 10);
        smallDoc.addLayer(0, smallLayer);
        History smallHistory = new History(smallDoc);

        engine.begin(smallDoc, smallLayer, StrokeEngine.Mode.BRUSH, 0xFF112233, 4.0, 1.0, 1.0, 1.0, 11.5, 11.5);
        engine.strokeTo(2.5, 2.5);
        assertEquals(30, smallLayer.pixels().width());
        assertEquals(0, smallLayer.offsetX());

        engine.cancel();
        assertEquals(0, smallHistory.size());
        assertEquals(10, smallLayer.offsetX());
        assertEquals(10, smallLayer.offsetY());
        assertEquals(4, smallLayer.pixels().width());
        assertEquals(4, smallLayer.pixels().height());
        assertArrayEquals(smallInitial, smallLayer.pixels().data());
    }

    @Test
    void fiftySequentialStrokesAcrossTileBoundariesUndoAndRedoRestoreExactPixels() {
        int docW = 140;
        int docH = 140;
        Document doc = new Document(docW, docH);
        PixelImage startImg = new PixelImage(docW, docH);
        Random rng = new Random(20261226L);
        for (int i = 0; i < startImg.data().length; i++) {
            startImg.data()[i] = 0xFF000000 | (rng.nextInt(0x1000000));
        }
        RasterLayer layer = new RasterLayer("Canvas", startImg);
        doc.addLayer(0, layer);
        History history = new History(doc, 128L * 1024 * 1024, 100);

        List<int[]> snapshots = new ArrayList<>(51);
        snapshots.add(layer.pixels().data().clone());

        StrokeEngine engine = new StrokeEngine();
        for (int step = 0; step < 50; step++) {
            StrokeEngine.Mode mode = (step % 4 == 3) ? StrokeEngine.Mode.ERASER : StrokeEngine.Mode.BRUSH;
            int color = 0xFF000000 | rng.nextInt(0x1000000);
            double diameter = 4.0 + rng.nextInt(28);
            double hardness = (step % 3) * 0.5;
            double opacity = 0.25 + (step % 4) * 0.25;
            double flow = 0.4 + (step % 3) * 0.3;
            // Intentionally cross 64x64 tile boundaries around x=63..65, y=63..65
            double x0 = 50.0 + rng.nextInt(40);
            double y0 = 50.0 + rng.nextInt(40);
            double x1 = 40.0 + rng.nextInt(60);
            double y1 = 40.0 + rng.nextInt(60);

            engine.begin(doc, layer, mode, color, diameter, hardness, opacity, flow, x0, y0);
            engine.strokeTo(x1, y1);
            engine.finish(history, "Stroke " + step);

            snapshots.add(layer.pixels().data().clone());
        }

        assertEquals(50, history.size());
        assertEquals(50, history.currentIndex());

        for (int i = 49; i >= 0; i--) {
            history.undo();
            assertArrayEquals(snapshots.get(i), layer.pixels().data(), "Undo mismatch at step " + i);
        }
        assertFalse(history.canUndo());

        for (int i = 1; i <= 50; i++) {
            history.redo();
            assertArrayEquals(snapshots.get(i), layer.pixels().data(), "Redo mismatch at step " + i);
        }
        assertFalse(history.canRedo());
    }

    @Test
    void respectsFeatheredSelectionAndNoOpProducesZeroHistoryOrEnlargement() {
        Document doc = new Document(20, 20);
        PixelImage small = new PixelImage(6, 6);
        Arrays.fill(small.data(), 0xFF808080);
        RasterLayer layer = new RasterLayer("Target", small, 4, 4);
        doc.addLayer(0, layer);

        Mask selMask = new Mask(20, 20);
        // Inside layer: (6, 6) full 255, (7, 6) soft 128, (8, 6) unselected 0
        selMask.set(6, 6, 255);
        selMask.set(7, 6, 128);
        doc.setSelection(new Selection(selMask));
        History history = new History(doc);

        StrokeEngine engine = new StrokeEngine();

        // Stroke entirely outside selection and with opacity 0 must not enlarge or push history
        engine.begin(doc, layer, StrokeEngine.Mode.BRUSH, 0xFFFF0000, 8.0, 1.0, 1.0, 1.0, 1.5, 1.5);
        assertTrue(engine.finish(history, "OutsideSel").isEmpty());
        assertEquals(0, history.size());
        assertEquals(6, layer.pixels().width());
        assertEquals(4, layer.offsetX());

        engine.begin(doc, layer, StrokeEngine.Mode.BRUSH, 0xFFFF0000, 8.0, 1.0, 0.0, 1.0, 6.5, 6.5);
        assertTrue(engine.finish(history, "ZeroOp").isEmpty());
        assertEquals(0, history.size());

        // Paint across feathered selection at (6.5, 6.5) -> (7.5, 6.5)
        engine.begin(doc, layer, StrokeEngine.Mode.BRUSH, 0xFFFF0000, 6.0, 1.0, 1.0, 1.0, 6.5, 6.5);
        assertTrue(engine.finish(history, "Feathered").isPresent());
        assertEquals(1, history.size());

        int[] data = layer.pixels().data();
        assertEquals(0xFFFF0000, data[2 * 6 + 2]); // doc (6,6): sel=255 -> full red
        // doc (7,6): sel=128/255 over 0xFF808080 -> R=round(128*(1-m)+255*m)=192, G=B=round(128*(1-m))=64
        assertEquals(0xFFC04040, data[2 * 6 + 3]);
        assertEquals(0xFF808080, data[2 * 6 + 4]); // doc (8,6): sel=0 -> unchanged

        // Eraser respects soft selection and turns 0-alpha to 0
        engine.begin(doc, layer, StrokeEngine.Mode.ERASER, 0, 6.0, 1.0, 1.0, 1.0, 6.5, 6.5);
        assertTrue(engine.finish(history, "EraseFeathered").isPresent());
        assertEquals(2, history.size());
        assertEquals(0, data[2 * 6 + 2]); // full erase -> 0
        // doc (7,6): origA=255, strength=128/255 -> newA=round(255*(1-128/255))=127, RGB preserved (0xC04040)
        assertEquals(0x7FC04040, data[2 * 6 + 3]);
    }

    @Test
    void hundredPixelBrushOn1080pCreatesTightCompactPatchEdit() {
        Document doc = new Document(1920, 1080);
        RasterLayer layer = new RasterLayer("HD", new PixelImage(1920, 1080));
        doc.addLayer(0, layer);
        History history = new History(doc);

        StrokeEngine engine = new StrokeEngine();
        engine.begin(doc, layer, StrokeEngine.Mode.BRUSH, 0xFF2288CC, 100.0, 0.8, 0.8, 1.0, 200.5, 300.5);
        engine.strokeTo(350.5, 320.5);
        var editOpt = engine.finish(history, "HD Brush");

        assertTrue(editOpt.isPresent());
        assertEquals(1, history.size());
        long fullDocBytes = 1920L * 1080L * 4L;
        assertTrue(
                editOpt.get().memoryBytes() < fullDocBytes / 10,
                "Patch edit should store only touched bounds, got " + editOpt.get().memoryBytes());

        history.undo();
        assertEquals(0, layer.pixels().data()[300 * 1920 + 200]);
        history.redo();
        assertTrue(((layer.pixels().data()[300 * 1920 + 200] >>> 24) & 0xFF) > 0);
    }

    @Test
    void maskBrushPaintsWhiteRec709GrayAndBlackWithUndoRedo() {
        Document doc = new Document(32, 32);
        RasterLayer layer = new RasterLayer("Masked", new PixelImage(32, 32));
        Mask mask = Mask.filled(32, 32, 0);
        layer.setMask(mask);
        doc.addLayer(0, layer);
        History history = new History(doc);

        StrokeEngine engine = new StrokeEngine();
        // Paint white (255)
        engine.beginMask(doc, layer, StrokeEngine.Mode.BRUSH, 0xFFFFFFFF, 6.0, 1.0, 1.0, 1.0, 8.5, 8.5);
        var whiteEdit = engine.finish(history, "Mask White");
        assertTrue(whiteEdit.isPresent());
        assertTrue(whiteEdit.get() instanceof MaskEdit);
        assertEquals(255, mask.get(8, 8));

        // Paint Rec.709 gray: rgb(128, 64, 32) -> round(0.2126*128 + 0.7152*64 + 0.0722*32) = 75
        engine.beginMask(doc, layer, StrokeEngine.Mode.BRUSH, 0xFF804020, 6.0, 1.0, 1.0, 1.0, 20.5, 8.5);
        assertTrue(engine.finish(history, "Mask Gray").isPresent());
        assertEquals(75, mask.get(20, 8));

        // Paint black (0) over white spot
        engine.beginMask(doc, layer, StrokeEngine.Mode.BRUSH, 0xFF000000, 4.0, 1.0, 1.0, 1.0, 8.5, 8.5);
        assertTrue(engine.finish(history, "Mask Black").isPresent());
        assertEquals(0, mask.get(8, 8));

        byte[] afterAll = mask.data().clone();
        history.undo();
        assertEquals(255, mask.get(8, 8));
        history.undo();
        assertEquals(0, mask.get(20, 8));
        history.undo();
        assertEquals(0, mask.get(8, 8));

        history.redo();
        history.redo();
        history.redo();
        assertArrayEquals(afterAll, mask.data());
    }

    @Test
    void maskBrushSelfCrossingRespectsFiftyPercentOpacityCap() {
        Document doc = new Document(64, 64);
        RasterLayer layer = new RasterLayer("Masked", new PixelImage(64, 64));
        Mask mask = Mask.filled(64, 64, 0);
        layer.setMask(mask);
        doc.addLayer(0, layer);
        History history = new History(doc);

        StrokeEngine engine = new StrokeEngine();
        engine.beginMask(doc, layer, StrokeEngine.Mode.BRUSH, 0xFFFFFFFF, 14.0, 1.0, 0.5, 0.4, 16.5, 32.5);
        for (int pass = 0; pass < 4; pass++) {
            engine.strokeTo(48.5, 32.5);
            engine.strokeTo(16.5, 32.5);
        }
        assertTrue(engine.finish(history, "Mask 50%").isPresent());

        int maxByte = 0;
        for (byte b : mask.data()) {
            maxByte = Math.max(maxByte, b & 0xFF);
        }
        assertTrue(maxByte >= 120 && maxByte <= 128, "Expected 50% opacity cap around 128, got " + maxByte);
    }

    @Test
    void maskBrushAndEraserRespectFeatheredSelectionAndCancelRestoresExactMask() {
        Document doc = new Document(16, 16);
        RasterLayer layer = new RasterLayer("Masked", new PixelImage(16, 16));
        Mask mask = Mask.filled(16, 16, 0);
        layer.setMask(mask);
        doc.addLayer(0, layer);
        History history = new History(doc);

        Mask selMask = new Mask(16, 16);
        selMask.set(6, 6, 255);
        selMask.set(7, 6, 128);
        doc.setSelection(new Selection(selMask));

        StrokeEngine engine = new StrokeEngine();
        engine.beginMask(doc, layer, StrokeEngine.Mode.BRUSH, 0xFFFFFFFF, 8.0, 1.0, 1.0, 1.0, 6.5, 6.5);
        assertTrue(engine.finish(history, "Mask Sel Brush").isPresent());
        assertEquals(255, mask.get(6, 6));
        assertEquals(128, mask.get(7, 6));
        assertEquals(0, mask.get(8, 6));

        // Eraser reduces mask bytes toward 0 weighted by selection
        engine.beginMask(doc, layer, StrokeEngine.Mode.ERASER, 0, 8.0, 1.0, 1.0, 1.0, 6.5, 6.5);
        assertTrue(engine.finish(history, "Mask Sel Erase").isPresent());
        assertEquals(0, mask.get(6, 6));
        assertEquals(64, mask.get(7, 6)); // round(128 * (1 - 128/255.0)) = 64

        byte[] beforeCancel = mask.data().clone();
        engine.beginMask(doc, layer, StrokeEngine.Mode.BRUSH, 0xFFFFFFFF, 8.0, 1.0, 1.0, 1.0, 6.5, 6.5);
        assertEquals(255, mask.get(6, 6));
        engine.cancel();
        assertArrayEquals(beforeCancel, mask.data());
        assertEquals(2, history.size());
    }

    private static int[] singleDabPixels(double hardness) {
        Document doc = new Document(64, 64);
        RasterLayer layer = new RasterLayer("Dab", new PixelImage(64, 64));
        doc.addLayer(0, layer);
        StrokeEngine engine = new StrokeEngine();
        engine.begin(doc, layer, StrokeEngine.Mode.BRUSH, 0xFFFFFFFF, 20.0, hardness, 1.0, 1.0, 30.5, 30.5);
        engine.finish(new History(doc), "Dab");
        return layer.pixels().data();
    }

    private static int alphaAt(int[] data, int width, int x, int y) {
        return (data[y * width + x] >>> 24) & 0xFF;
    }

    private static double quadraticBezier(double p0, double p1, double p2, double t) {
        double u = 1.0 - t;
        return u * u * p0 + 2.0 * u * t * p1 + t * t * p2;
    }
}
