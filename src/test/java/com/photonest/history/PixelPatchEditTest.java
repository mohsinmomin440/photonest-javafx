package com.photonest.history;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.engine.Compositor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link PixelPatchEdit}, including standard patches, offset/clipped dirty rects,
 * atomic layer enlargement undo/redo, memory accounting, and multi-step randomized sequences.
 */
class PixelPatchEditTest {

    @Test
    void constructorAndEnlargementFactoryValidateArguments() {
        UUID layerId = UUID.randomUUID();
        Rect region = new Rect(0, 0, 2, 2);
        PixelImage p2x2 = new PixelImage(2, 2);
        PixelImage p3x2 = new PixelImage(3, 2);
        PixelImage p2x3 = new PixelImage(2, 3);

        assertThrows(NullPointerException.class, () -> new PixelPatchEdit(null, layerId, region, p2x2, p2x2));
        assertThrows(NullPointerException.class, () -> new PixelPatchEdit("E", null, region, p2x2, p2x2));
        assertThrows(NullPointerException.class, () -> new PixelPatchEdit("E", layerId, null, p2x2, p2x2));
        assertThrows(NullPointerException.class, () -> new PixelPatchEdit("E", layerId, region, null, p2x2));
        assertThrows(NullPointerException.class, () -> new PixelPatchEdit("E", layerId, region, p2x2, null));
        assertThrows(IllegalArgumentException.class, () -> new PixelPatchEdit("E", layerId, Rect.EMPTY, p2x2, p2x2));
        assertThrows(IllegalArgumentException.class, () -> new PixelPatchEdit("E", layerId, region, p3x2, p2x2));
        assertThrows(IllegalArgumentException.class, () -> new PixelPatchEdit("E", layerId, region, p2x3, p2x2));
        assertThrows(IllegalArgumentException.class, () -> new PixelPatchEdit("E", layerId, region, p2x2, p3x2));
        assertThrows(IllegalArgumentException.class, () -> new PixelPatchEdit("E", layerId, region, p2x2, p2x3));

        assertThrows(
                NullPointerException.class,
                () -> PixelPatchEdit.withLayerEnlargement(null, layerId, 0, 0, p2x2, 0, 0, 4, 4, region, p2x2));
        assertThrows(
                NullPointerException.class,
                () -> PixelPatchEdit.withLayerEnlargement("E", null, 0, 0, p2x2, 0, 0, 4, 4, region, p2x2));
        assertThrows(
                NullPointerException.class,
                () -> PixelPatchEdit.withLayerEnlargement("E", layerId, 0, 0, null, 0, 0, 4, 4, region, p2x2));
        assertThrows(
                NullPointerException.class,
                () -> PixelPatchEdit.withLayerEnlargement("E", layerId, 0, 0, p2x2, 0, 0, 4, 4, null, p2x2));
        assertThrows(
                NullPointerException.class,
                () -> PixelPatchEdit.withLayerEnlargement("E", layerId, 0, 0, p2x2, 0, 0, 4, 4, region, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> PixelPatchEdit.withLayerEnlargement("E", layerId, 0, 0, p2x2, 0, 0, 0, 4, region, p2x2));
        assertThrows(
                IllegalArgumentException.class,
                () -> PixelPatchEdit.withLayerEnlargement("E", layerId, 0, 0, p2x2, 0, 0, 4, -1, region, p2x2));
        assertThrows(
                IllegalArgumentException.class,
                () -> PixelPatchEdit.withLayerEnlargement(
                        "E", layerId, 0, 0, p2x2, 0, 0, 65_536, 32_768, region, p2x2));
        assertThrows(
                IllegalArgumentException.class,
                () -> PixelPatchEdit.withLayerEnlargement("E", layerId, 0, 0, p2x2, 0, 0, 4, 4, Rect.EMPTY, p2x2));
        assertThrows(
                IllegalArgumentException.class,
                () -> PixelPatchEdit.withLayerEnlargement("E", layerId, 0, 0, p2x2, 0, 0, 4, 4, region, p3x2));

        Document emptyDoc = new Document(4, 4);
        PixelPatchEdit missingLayerEdit = new PixelPatchEdit("Paint", layerId, region, p2x2, p2x2);
        assertEquals("Paint", missingLayerEdit.label());
        assertThrows(NullPointerException.class, () -> missingLayerEdit.redo(null));
        assertThrows(NullPointerException.class, () -> missingLayerEdit.undo(null));
        assertThrows(IllegalStateException.class, () -> missingLayerEdit.redo(emptyDoc));
        assertThrows(IllegalStateException.class, () -> missingLayerEdit.undo(emptyDoc));
    }

    @Test
    void standardPatchRestoresExactPixelsIncludingOneByOneAndDefensiveCopies() {
        // 1x1 document and layer
        Document oneDoc = new Document(1, 1);
        PixelImage oneImg = imageFrom(1, 1, new int[] {0xFF112233});
        RasterLayer oneLayer = new RasterLayer("One", oneImg);
        oneDoc.addLayer(0, oneLayer);
        History oneHistory = new History(oneDoc);

        PixelImage oneBefore = oneLayer.pixels().copy();
        PixelImage oneAfter = imageFrom(1, 1, new int[] {0x80AABBCC});
        PixelPatchEdit oneEdit = new PixelPatchEdit("Dot", oneLayer.id(), new Rect(0, 0, 1, 1), oneBefore, oneAfter);
        // Mutate caller buffers after construction to prove defensive copy
        oneBefore.data()[0] = 0xFFFFFFFF;
        oneAfter.data()[0] = 0x00000000;

        oneHistory.execute(oneEdit);
        assertArrayEquals(new int[] {0x80AABBCC}, oneLayer.pixels().data());
        oneHistory.undo();
        assertArrayEquals(new int[] {0xFF112233}, oneLayer.pixels().data());
        oneHistory.redo();
        assertArrayEquals(new int[] {0x80AABBCC}, oneLayer.pixels().data());

        // 4x3 layer with sub-region edit at (1, 1, 2, 2)
        int[] initial = {
                1, 2, 3, 4,
                5, 6, 7, 8,
                9, 10, 11, 12
        };
        int[] expectedAfter = {
                1, 2, 3, 4,
                5, 0x00000000, 0x80123456, 8,
                9, 0xFFABCDEF, 0x40010203, 12
        };
        Document doc = new Document(4, 3);
        RasterLayer layer = new RasterLayer("Base", imageFrom(4, 3, initial));
        doc.addLayer(0, layer);
        History history = new History(doc);

        Rect sub = new Rect(1, 1, 2, 2);
        PixelImage before = layer.pixels().copyRegion(sub);
        PixelImage after = imageFrom(2, 2, new int[] {0x00000000, 0x80123456, 0xFFABCDEF, 0x40010203});
        PixelPatchEdit edit = new PixelPatchEdit("Brush", layer.id(), sub, before, after);

        history.execute(edit);
        assertArrayEquals(expectedAfter, layer.pixels().data());
        history.undo();
        assertArrayEquals(initial, layer.pixels().data());
        history.redo();
        assertArrayEquals(expectedAfter, layer.pixels().data());
    }

    @Test
    void offsetAndOutsideDocumentLayersNotifyExactClippedDirtyRectsAndPreserveComposite() {
        Document doc = new Document(8, 6);
        Compositor compositor = new Compositor();
        List<Rect> dirtyRects = new ArrayList<>();
        List<Document.ChangeKind> kinds = new ArrayList<>();
        doc.addListener((dirty, kind) -> {
            dirtyRects.add(dirty);
            kinds.add(kind);
        });

        // Partially outside doc on left (-2) and bottom (4..7)
        PixelImage partialImg = imageFrom(4, 4, new int[] {
                0xFF101010, 0xFF202020, 0xFF303030, 0xFF404040,
                0xFF505050, 0xFF606060, 0xFF707070, 0xFF808080,
                0xFF909090, 0xFFA0A0A0, 0xFFB0B0B0, 0xFFC0C0C0,
                0xFFD0D0D0, 0xFFE0E0E0, 0xFFF0F0F0, 0xFFFFFFFF
        });
        RasterLayer partial = new RasterLayer("Partial", partialImg, -2, 4);
        // Completely outside doc
        RasterLayer outside = new RasterLayer("Outside", imageFrom(2, 2, new int[] {1, 2, 3, 4}), 20, 20);
        doc.addLayer(0, partial);
        doc.addLayer(1, outside);

        PixelImage initialComposite = compositor.compositeFull(doc);
        History history = new History(doc);

        // Layer-local (1, 0, 3, 3) -> doc (-1, 4, 3, 3) -> intersect (0, 0, 8, 6) = (0, 4, 2, 2)
        Rect localRegion = new Rect(1, 0, 3, 3);
        PixelImage beforePartial = partial.pixels().copyRegion(localRegion);
        PixelImage afterPartial = imageFrom(3, 3, new int[] {
                0xFFAA0001, 0xFFAA0002, 0xFFAA0003,
                0xFFAA0004, 0xFFAA0005, 0xFFAA0006,
                0xFFAA0007, 0xFFAA0008, 0xFFAA0009
        });
        long revBefore = doc.revision();
        history.execute(new PixelPatchEdit("Patch Partial", partial.id(), localRegion, beforePartial, afterPartial));

        assertEquals(revBefore + 1, doc.revision());
        assertEquals(Document.ChangeKind.PIXELS, kinds.getLast());
        assertEquals(new Rect(0, 4, 2, 2), dirtyRects.getLast());

        PixelImage afterComposite = compositor.compositeFull(doc);
        // Hand-verified pixels inside doc at y=4..5, x=0..1 come from afterPartial columns 1..2, rows 0..1
        assertEquals(0xFFAA0002, afterComposite.data()[4 * 8 + 0]);
        assertEquals(0xFFAA0003, afterComposite.data()[4 * 8 + 1]);
        assertEquals(0xFFAA0005, afterComposite.data()[5 * 8 + 0]);
        assertEquals(0xFFAA0006, afterComposite.data()[5 * 8 + 1]);

        // Patch completely outside doc -> dirty Rect.EMPTY, but offscreen pixels update & undo cleanly
        Rect outRegion = new Rect(0, 0, 2, 2);
        PixelImage beforeOut = outside.pixels().copyRegion(outRegion);
        PixelImage afterOut = imageFrom(2, 2, new int[] {0xFF010101, 0xFF020202, 0xFF030303, 0xFF040404});
        history.execute(new PixelPatchEdit("Patch Outside", outside.id(), outRegion, beforeOut, afterOut));
        assertEquals(Rect.EMPTY, dirtyRects.getLast());
        assertEquals(Document.ChangeKind.PIXELS, kinds.getLast());
        assertArrayEquals(afterOut.data(), outside.pixels().data());

        history.undo();
        assertEquals(Rect.EMPTY, dirtyRects.getLast());
        assertArrayEquals(beforeOut.data(), outside.pixels().data());

        history.undo();
        assertEquals(new Rect(0, 4, 2, 2), dirtyRects.getLast());
        assertArrayEquals(initialComposite.data(), compositor.compositeFull(doc).data());

        history.redo();
        assertArrayEquals(afterComposite.data(), compositor.compositeFull(doc).data());
    }

    @Test
    void enlargementEditIsSingleAtomicUndoStepRestoringExactSmallerDimensionsAndOffset() {
        Document doc = new Document(10, 8);
        List<Rect> dirtyRects = new ArrayList<>();
        List<Document.ChangeKind> kinds = new ArrayList<>();
        doc.addListener((dirty, kind) -> {
            dirtyRects.add(dirty);
            kinds.add(kind);
        });

        int[] oldRaw = {
                0xFF110000, 0xFF220000, 0xFF330000,
                0xFF440000, 0xFF550000, 0xFF660000
        };
        PixelImage oldImage = imageFrom(3, 2, oldRaw);
        RasterLayer layer = new RasterLayer("Small", oldImage, 4, 3);
        doc.addLayer(0, layer);
        History history = new History(doc);

        // Enlarge layer to document bounds (0,0,10,8) and paint newLayerRegion (1,1,4,4),
        // which covers doc x=1..4, y=1..4 (overlapping x=4, y=3..4 of the old layer).
        Rect newPatchRegion = new Rect(1, 1, 4, 4);
        PixelImage afterPatch = new PixelImage(4, 4);
        Arrays.fill(afterPatch.data(), 0xFF00AAFF);
        // Distinct pixel on the overlap column x=4 (local x=3 in patch)
        afterPatch.data()[2 * 4 + 3] = 0xFF778899; // doc (4, 3)
        afterPatch.data()[3 * 4 + 3] = 0xFF998877; // doc (4, 4)

        PixelImage callerOldCopy = oldImage.copy();
        PixelPatchEdit enlargeEdit = PixelPatchEdit.withLayerEnlargement(
                "Paint Outside",
                layer.id(),
                4,
                3,
                callerOldCopy,
                0,
                0,
                10,
                8,
                newPatchRegion,
                afterPatch);
        // Mutating caller copies afterwards must not affect edit
        Arrays.fill(callerOldCopy.data(), 0xDEADBEEF);
        Arrays.fill(afterPatch.data(), 0xCAFEBABE);

        history.execute(enlargeEdit);

        assertEquals(0, layer.offsetX());
        assertEquals(0, layer.offsetY());
        assertEquals(10, layer.pixels().width());
        assertEquals(8, layer.pixels().height());
        // oldBounds (4,3,3,2) union newPatch (1,1,4,4) = (1,1,6,4)
        assertEquals(new Rect(1, 1, 6, 4), dirtyRects.getLast());
        assertEquals(Document.ChangeKind.PIXELS, kinds.getLast());

        int[] enlargedData = layer.pixels().data();
        assertEquals(0xFF00AAFF, enlargedData[1 * 10 + 1]);
        assertEquals(0xFF778899, enlargedData[3 * 10 + 4]); // overwritten old pixel at (4,3)
        assertEquals(0xFF998877, enlargedData[4 * 10 + 4]); // overwritten old pixel at (4,4)
        assertEquals(0xFF220000, enlargedData[3 * 10 + 5]); // preserved old pixel at (5,3)
        assertEquals(0xFF330000, enlargedData[3 * 10 + 6]); // preserved old pixel at (6,3)
        assertEquals(0xFF550000, enlargedData[4 * 10 + 5]); // preserved old pixel at (5,4)
        assertEquals(0xFF660000, enlargedData[4 * 10 + 6]); // preserved old pixel at (6,4)
        assertEquals(0, enlargedData[0]); // untouched background remains transparent

        int[] expectedEnlarged = enlargedData.clone();

        // Single undo restores exact 3x2 dimensions, (4, 3) offset, and exact 6 pixels
        history.undo();
        assertFalse(history.canUndo());
        assertEquals(4, layer.offsetX());
        assertEquals(3, layer.offsetY());
        assertEquals(3, layer.pixels().width());
        assertEquals(2, layer.pixels().height());
        assertArrayEquals(oldRaw, layer.pixels().data());
        assertEquals(new Rect(1, 1, 6, 4), dirtyRects.getLast());

        // Subsequent mutation to restored layer MUST NOT corrupt oldFullPixels inside enlargeEdit
        PixelImage restoredBuffer = layer.pixels();
        assertNotSame(oldImage, restoredBuffer);
        restoredBuffer.data()[0] = 0x12345678;
        enlargeEdit.redo(doc);
        assertEquals(10, layer.pixels().width());
        assertArrayEquals(expectedEnlarged, layer.pixels().data());

        enlargeEdit.undo(doc);
        assertEquals(3, layer.pixels().width());
        assertEquals(2, layer.pixels().height());
        assertArrayEquals(oldRaw, layer.pixels().data());
    }

    @Test
    void enlargementPushAppliedAndNegativeOffsetsWorkLosslessly() {
        Document doc = new Document(6, 6);
        PixelImage oldPixels = imageFrom(1, 1, new int[] {0xFFFF0000});
        RasterLayer layer = new RasterLayer("Tiny", oldPixels, 2, 2);
        doc.addLayer(0, layer);
        History history = new History(doc);

        // Simulate live stroke that enlarged layer to negative offset (-1, -1), size 5x5
        PixelImage liveEnlarged = new PixelImage(5, 5);
        liveEnlarged.writeRegion(oldPixels, 2 - (-1), 2 - (-1)); // local (3, 3)
        Rect strokeLocal = new Rect(0, 0, 2, 2); // doc (-1,-1,2,2)
        PixelImage strokePatch = imageFrom(2, 2, new int[] {0xFF00FF00, 0xFF00FF01, 0xFF00FF02, 0xFF00FF03});
        liveEnlarged.writeRegion(strokePatch, 0, 0);
        layer.setOffset(-1, -1);
        layer.setPixels(liveEnlarged);

        PixelPatchEdit liveEdit = PixelPatchEdit.withLayerEnlargement(
                "Live Enlarge",
                layer.id(),
                2,
                2,
                oldPixels,
                -1,
                -1,
                5,
                5,
                strokeLocal,
                strokePatch);
        history.pushApplied(liveEdit);

        int[] expectedEnlarged = liveEnlarged.data().clone();
        assertEquals(5, layer.pixels().width());
        assertEquals(-1, layer.offsetX());
        assertEquals(0xFFFF0000, layer.pixels().data()[3 * 5 + 3]);
        assertEquals(0xFF00FF03, layer.pixels().data()[1 * 5 + 1]);

        history.undo();
        assertEquals(2, layer.offsetX());
        assertEquals(2, layer.offsetY());
        assertEquals(1, layer.pixels().width());
        assertEquals(1, layer.pixels().height());
        assertArrayEquals(new int[] {0xFFFF0000}, layer.pixels().data());

        history.redo();
        assertEquals(-1, layer.offsetX());
        assertEquals(-1, layer.offsetY());
        assertEquals(5, layer.pixels().width());
        assertEquals(5, layer.pixels().height());
        assertArrayEquals(expectedEnlarged, layer.pixels().data());
    }

    @Test
    void memoryBytesFollowContractAndDriveHistoryBudgetEviction() {
        UUID id = UUID.randomUUID();
        PixelPatchEdit standard = new PixelPatchEdit(
                "Standard", id, new Rect(0, 0, 10, 5), new PixelImage(10, 5), new PixelImage(10, 5));
        assertEquals(10L * 5L * 4L * 2L + 64L, standard.memoryBytes()); // 464 bytes

        PixelPatchEdit enlarged = PixelPatchEdit.withLayerEnlargement(
                "Enlarged",
                id,
                2,
                2,
                new PixelImage(3, 4),
                0,
                0,
                10,
                10,
                new Rect(0, 0, 5, 6),
                new PixelImage(5, 6));
        assertEquals((3L * 4L + 5L * 6L) * 4L + 64L, enlarged.memoryBytes()); // 232 bytes

        Document doc = new Document(10, 10);
        RasterLayer layer = new RasterLayer("L", new PixelImage(10, 10));
        doc.addLayer(0, layer);
        History history = new History(doc, 950L, 50);

        PixelImage pA = imageFrom(10, 5, filledArray(50, 0xFF111111));
        PixelImage pB = imageFrom(10, 5, filledArray(50, 0xFF222222));
        PixelImage pC = imageFrom(10, 5, filledArray(50, 0xFF333333));

        history.execute(new PixelPatchEdit("1", layer.id(), new Rect(0, 0, 10, 5), new PixelImage(10, 5), pA));
        history.execute(new PixelPatchEdit("2", layer.id(), new Rect(0, 0, 10, 5), pA, pB));
        assertEquals(2, history.size());
        assertEquals(928L, history.memoryBytes());

        // Third 464-byte edit exceeds 950 -> evicts step 1
        history.execute(new PixelPatchEdit("3", layer.id(), new Rect(0, 0, 10, 5), pB, pC));
        assertEquals(2, history.size());
        assertEquals(928L, history.memoryBytes());

        history.undo();
        assertEquals(0xFF222222, layer.pixels().data()[0]);
        history.undo();
        assertEquals(0xFF111111, layer.pixels().data()[0]);
        assertFalse(history.canUndo());
    }

    @Test
    void sequential120RandomAndEnlargementEditsUndoAndRedoRestoreExactState() {
        int docW = 16;
        int docH = 14;
        Random rng = new Random(20261227L);

        int initW = 4;
        int initH = 4;
        int initOffX = 6;
        int initOffY = 5;
        int[] startPixels = new int[initW * initH];
        for (int i = 0; i < startPixels.length; i++) {
            startPixels[i] = rng.nextInt();
        }

        Document doc = new Document(docW, docH);
        RasterLayer layer = new RasterLayer("Target", imageFrom(initW, initH, startPixels), initOffX, initOffY);
        doc.addLayer(0, layer);
        History history = new History(doc, 50_000_000L, 200);

        record Snapshot(int offX, int offY, int w, int h, int[] pixels) {}

        List<Snapshot> snapshots = new ArrayList<>();
        snapshots.add(new Snapshot(layer.offsetX(), layer.offsetY(), initW, initH, startPixels.clone()));

        for (int step = 0; step < 120; step++) {
            boolean doEnlarge = (step == 15 || step == 55);
            if (doEnlarge) {
                int newOffX = step == 15 ? 2 : 0;
                int newOffY = step == 15 ? 2 : 0;
                int newW = step == 15 ? 10 : docW;
                int newH = step == 15 ? 9 : docH;
                Rect newLocal = new Rect(0, 0, 3, 3);
                PixelImage afterPatch = new PixelImage(3, 3);
                for (int i = 0; i < afterPatch.data().length; i++) {
                    afterPatch.data()[i] = rng.nextInt();
                }
                PixelPatchEdit edit = PixelPatchEdit.withLayerEnlargement(
                        "Enlarge " + step,
                        layer.id(),
                        layer.offsetX(),
                        layer.offsetY(),
                        layer.pixels(),
                        newOffX,
                        newOffY,
                        newW,
                        newH,
                        newLocal,
                        afterPatch);
                history.execute(edit);
            } else {
                int lw = layer.pixels().width();
                int lh = layer.pixels().height();
                int rx = rng.nextInt(lw);
                int ry = rng.nextInt(lh);
                int rw = 1 + rng.nextInt(lw - rx);
                int rh = 1 + rng.nextInt(lh - ry);
                Rect region = new Rect(rx, ry, rw, rh);

                PixelImage before = layer.pixels().copyRegion(region);
                PixelImage after = new PixelImage(rw, rh);
                for (int i = 0; i < after.data().length; i++) {
                    after.data()[i] = (step % 5 == 0) ? 0 : rng.nextInt();
                }
                PixelPatchEdit edit = new PixelPatchEdit("Step " + step, layer.id(), region, before, after);
                if (step % 3 == 0) {
                    layer.pixels().writeRegion(after, rx, ry);
                    history.pushApplied(edit);
                } else {
                    history.execute(edit);
                }
            }

            snapshots.add(new Snapshot(
                    layer.offsetX(),
                    layer.offsetY(),
                    layer.pixels().width(),
                    layer.pixels().height(),
                    layer.pixels().data().clone()));
        }

        Snapshot end = snapshots.getLast();
        assertEquals(120, history.size());
        assertEquals(120, history.currentIndex());

        for (int i = 119; i >= 0; i--) {
            history.undo();
            Snapshot expected = snapshots.get(i);
            assertEquals(expected.offX(), layer.offsetX());
            assertEquals(expected.offY(), layer.offsetY());
            assertEquals(expected.w(), layer.pixels().width());
            assertEquals(expected.h(), layer.pixels().height());
            assertArrayEquals(expected.pixels(), layer.pixels().data());
        }
        assertFalse(history.canUndo());
        assertFalse(history.isDirty());

        for (int i = 1; i <= 120; i++) {
            history.redo();
            Snapshot expected = snapshots.get(i);
            assertEquals(expected.offX(), layer.offsetX());
            assertEquals(expected.offY(), layer.offsetY());
            assertEquals(expected.w(), layer.pixels().width());
            assertEquals(expected.h(), layer.pixels().height());
            assertArrayEquals(expected.pixels(), layer.pixels().data());
        }
        assertEquals(end.offX(), layer.offsetX());
        assertEquals(end.w(), layer.pixels().width());
        assertArrayEquals(end.pixels(), layer.pixels().data());
        assertFalse(history.canRedo());

        history.jumpTo(15);
        Snapshot at15 = snapshots.get(15);
        assertEquals(at15.w(), layer.pixels().width());
        assertArrayEquals(at15.pixels(), layer.pixels().data());

        history.jumpTo(60);
        Snapshot at60 = snapshots.get(60);
        assertEquals(at60.w(), layer.pixels().width());
        assertArrayEquals(at60.pixels(), layer.pixels().data());
    }

    private static PixelImage imageFrom(int width, int height, int[] pixels) {
        PixelImage image = new PixelImage(width, height);
        System.arraycopy(pixels, 0, image.data(), 0, pixels.length);
        return image;
    }

    private static int[] filledArray(int length, int value) {
        int[] arr = new int[length];
        Arrays.fill(arr, value);
        return arr;
    }
}
