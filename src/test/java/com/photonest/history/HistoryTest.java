package com.photonest.history;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link History} using real {@link Document}, {@link RasterLayer}, and {@link PixelImage} edits.
 */
class HistoryTest {

    @Test
    void constructorValidationAndInitialState() {
        Document doc = new Document(4, 4);
        assertThrows(NullPointerException.class, () -> new History(null));
        assertThrows(NullPointerException.class, () -> new History(null, 100, 10));
        assertThrows(IllegalArgumentException.class, () -> new History(doc, 0, 10));
        assertThrows(IllegalArgumentException.class, () -> new History(doc, -1, 10));
        assertThrows(IllegalArgumentException.class, () -> new History(doc, 100, 0));
        assertThrows(IllegalArgumentException.class, () -> new History(doc, 100, -5));

        History defaultHistory = new History(doc);
        assertEquals(0, defaultHistory.size());
        assertEquals(0, defaultHistory.currentIndex());
        assertEquals(0L, defaultHistory.memoryBytes());
        assertFalse(defaultHistory.canUndo());
        assertFalse(defaultHistory.canRedo());
        assertFalse(defaultHistory.isDirty());
        assertTrue(defaultHistory.entries().isEmpty());
    }

    @Test
    void executeUndoRedoAndJumpToRestoreExactPixels() {
        Document doc = createDocumentWithPixels(4, 2, new int[] {
                1, 2, 3, 4,
                5, 6, 7, 8
        });
        RasterLayer layer = firstLayer(doc);
        History history = new History(doc);

        PatchEdit e1 = patchEdit(layer, new Rect(1, 0, 1, 2), new int[] {101, 105}, 32, "E1");

        int[] s0 = {1, 2, 3, 4, 5, 6, 7, 8};
        int[] s1 = {1, 101, 3, 4, 5, 105, 7, 8};
        int[] s2 = {1, 101, 3, 4, 5, 105, 207, 208};
        int[] s3 = {0, 302, 3, 4, 305, 0, 207, 208};

        history.execute(e1);
        assertArrayEquals(s1, layer.pixels().data());
        assertEquals(1, history.currentIndex());
        assertEquals(32L, history.memoryBytes());

        PatchEdit e2 = patchEdit(layer, new Rect(2, 1, 2, 1), new int[] {207, 208}, 32, "E2");
        history.execute(e2);
        assertArrayEquals(s2, layer.pixels().data());
        assertEquals(2, history.currentIndex());
        assertEquals(64L, history.memoryBytes());

        PatchEdit e3 = patchEdit(layer, new Rect(0, 0, 2, 2), new int[] {0, 302, 305, 0}, 64, "E3");
        history.execute(e3);
        assertArrayEquals(s3, layer.pixels().data());
        assertEquals(3, history.currentIndex());
        assertEquals(128L, history.memoryBytes());
        assertTrue(history.canUndo());
        assertFalse(history.canRedo());

        // Redo at end is a safe no-op
        history.redo();
        assertArrayEquals(s3, layer.pixels().data());
        assertEquals(3, history.currentIndex());
        assertEquals(1, e3.redoCalls);

        // Undo step by step
        history.undo();
        assertArrayEquals(s2, layer.pixels().data());
        assertEquals(2, history.currentIndex());
        assertTrue(history.canRedo());

        history.undo();
        assertArrayEquals(s1, layer.pixels().data());
        assertEquals(1, history.currentIndex());

        history.undo();
        assertArrayEquals(s0, layer.pixels().data());
        assertEquals(0, history.currentIndex());
        assertFalse(history.canUndo());
        assertTrue(history.canRedo());

        // Undo at start is a safe no-op
        history.undo();
        assertArrayEquals(s0, layer.pixels().data());
        assertEquals(0, history.currentIndex());
        assertEquals(1, e1.undoCalls);

        // Redo step by step
        history.redo();
        assertArrayEquals(s1, layer.pixels().data());
        history.redo();
        assertArrayEquals(s2, layer.pixels().data());
        history.redo();
        assertArrayEquals(s3, layer.pixels().data());
        assertEquals(3, history.currentIndex());

        // jumpTo backward, forward, start, end, same index, and invalid bounds
        history.jumpTo(1);
        assertEquals(1, history.currentIndex());
        assertArrayEquals(s1, layer.pixels().data());

        history.jumpTo(3);
        assertEquals(3, history.currentIndex());
        assertArrayEquals(s3, layer.pixels().data());

        history.jumpTo(0);
        assertEquals(0, history.currentIndex());
        assertArrayEquals(s0, layer.pixels().data());

        history.jumpTo(2);
        assertEquals(2, history.currentIndex());
        assertArrayEquals(s2, layer.pixels().data());

        int undoCountBeforeNoOp = e2.undoCalls;
        int redoCountBeforeNoOp = e3.redoCalls;
        history.jumpTo(2);
        assertEquals(undoCountBeforeNoOp, e2.undoCalls);
        assertEquals(redoCountBeforeNoOp, e3.redoCalls);

        assertThrows(IllegalArgumentException.class, () -> history.jumpTo(-1));
        assertThrows(IllegalArgumentException.class, () -> history.jumpTo(4));
        assertEquals(2, history.currentIndex());
        assertArrayEquals(s2, layer.pixels().data());
    }

    @Test
    void pushAppliedRecordsWithoutReExecutingAndSupportsUndoRedo() {
        Document doc = createDocumentWithPixels(2, 2, new int[] {10, 20, 30, 40});
        RasterLayer layer = firstLayer(doc);
        History history = new History(doc);

        PixelImage before = layer.pixels().copyRegion(new Rect(0, 0, 2, 1));
        PixelImage after = imageFrom(2, 1, new int[] {99, 88});
        // Simulate live brush stroke already painted onto the layer
        layer.pixels().writeRegion(after, 0, 0);

        PatchEdit liveStroke = new PatchEdit("Stroke", layer.id(), new Rect(0, 0, 2, 1), before, after, 16);
        history.pushApplied(liveStroke);

        assertEquals(0, liveStroke.redoCalls);
        assertEquals(0, liveStroke.undoCalls);
        assertEquals(1, history.size());
        assertEquals(1, history.currentIndex());
        assertEquals(16L, history.memoryBytes());
        assertTrue(history.isDirty());
        assertArrayEquals(new int[] {99, 88, 30, 40}, layer.pixels().data());

        history.undo();
        assertEquals(1, liveStroke.undoCalls);
        assertEquals(0, history.currentIndex());
        assertFalse(history.isDirty());
        assertArrayEquals(new int[] {10, 20, 30, 40}, layer.pixels().data());

        history.redo();
        assertEquals(1, liveStroke.redoCalls);
        assertEquals(1, history.currentIndex());
        assertTrue(history.isDirty());
        assertArrayEquals(new int[] {99, 88, 30, 40}, layer.pixels().data());
    }

    @Test
    void executeAndPushAppliedClearRedoBranchAndUpdateMemory() {
        Document doc = createDocumentWithPixels(3, 1, new int[] {1, 2, 3});
        RasterLayer layer = firstLayer(doc);
        History history = new History(doc);

        PatchEdit e1 = patchEdit(layer, new Rect(0, 0, 1, 1), new int[] {10}, 10, "E1");
        PatchEdit e2 = patchEdit(layer, new Rect(1, 0, 1, 1), new int[] {20}, 20, "E2");
        PatchEdit e3 = patchEdit(layer, new Rect(2, 0, 1, 1), new int[] {30}, 30, "E3");

        history.execute(e1);
        history.execute(e2);
        history.execute(e3);
        history.undo();
        history.undo();
        assertEquals(1, history.currentIndex());
        assertTrue(history.canRedo());
        assertArrayEquals(new int[] {10, 2, 3}, layer.pixels().data());

        // Execute clears [E2, E3]
        PatchEdit e4 = patchEdit(layer, new Rect(1, 0, 1, 1), new int[] {40}, 40, "E4");
        history.execute(e4);
        assertEquals(2, history.size());
        assertEquals(2, history.currentIndex());
        assertFalse(history.canRedo());
        assertEquals(List.of(e1, e4), history.entries());
        assertEquals(50L, history.memoryBytes());
        assertArrayEquals(new int[] {10, 40, 3}, layer.pixels().data());

        // Push another edit, undo both, then pushApplied to verify branch clearing via pushApplied
        PatchEdit e5 = patchEdit(layer, new Rect(2, 0, 1, 1), new int[] {50}, 50, "E5");
        history.execute(e5);
        history.jumpTo(1);
        assertArrayEquals(new int[] {10, 2, 3}, layer.pixels().data());

        PixelImage beforeLive = layer.pixels().copyRegion(new Rect(2, 0, 1, 1));
        PixelImage afterLive = imageFrom(1, 1, new int[] {60});
        layer.pixels().writeRegion(afterLive, 2, 0);
        PatchEdit e6 = new PatchEdit("E6", layer.id(), new Rect(2, 0, 1, 1), beforeLive, afterLive, 60);
        history.pushApplied(e6);

        assertEquals(0, e6.redoCalls);
        assertEquals(List.of(e1, e6), history.entries());
        assertEquals(2, history.size());
        assertEquals(2, history.currentIndex());
        assertFalse(history.canRedo());
        assertEquals(70L, history.memoryBytes());
        assertArrayEquals(new int[] {10, 2, 60}, layer.pixels().data());
    }

    @Test
    void stepCapEvictsOldestWhilePreservingLatest() {
        Document doc = createDocumentWithPixels(1, 1, new int[] {0});
        RasterLayer layer = firstLayer(doc);
        History history = new History(doc, 10_000, 3);

        PatchEdit e1 = sequentialEdit(layer, 1, 10);
        history.execute(e1);
        PatchEdit e2 = sequentialEdit(layer, 2, 10);
        history.execute(e2);
        PatchEdit e3 = sequentialEdit(layer, 3, 10);
        history.execute(e3);
        assertEquals(List.of(e1, e2, e3), history.entries());

        PatchEdit e4 = sequentialEdit(layer, 4, 10);
        history.execute(e4);
        assertEquals(3, history.size());
        assertEquals(3, history.currentIndex());
        assertEquals(List.of(e2, e3, e4), history.entries());
        assertEquals(30L, history.memoryBytes());

        PatchEdit e5 = sequentialEdit(layer, 5, 10);
        history.execute(e5);
        assertEquals(3, history.size());
        assertEquals(3, history.currentIndex());
        assertEquals(List.of(e3, e4, e5), history.entries());

        history.jumpTo(0);
        assertFalse(history.canUndo());
        assertArrayEquals(new int[] {2}, layer.pixels().data());

        // maxSteps == 1 always retains the latest edit
        Document singleDoc = createDocumentWithPixels(1, 1, new int[] {0});
        RasterLayer singleLayer = firstLayer(singleDoc);
        History singleCap = new History(singleDoc, 10_000, 1);
        PatchEdit a = sequentialEdit(singleLayer, 10, 25);
        singleCap.execute(a);
        PatchEdit b = sequentialEdit(singleLayer, 20, 25);
        singleCap.execute(b);
        assertEquals(List.of(b), singleCap.entries());
        assertEquals(1, singleCap.size());
        assertEquals(1, singleCap.currentIndex());
        assertTrue(singleCap.canUndo());
        singleCap.undo();
        assertArrayEquals(new int[] {10}, singleLayer.pixels().data());
    }

    @Test
    void memoryBudgetEvictsOldestAndAlwaysKeepsLatestEvenWhenOversized() {
        Document doc = createDocumentWithPixels(1, 1, new int[] {0});
        RasterLayer layer = firstLayer(doc);
        History history = new History(doc, 100L, 50);

        PatchEdit e1 = sequentialEdit(layer, 1, 40L);
        history.execute(e1);
        PatchEdit e2 = sequentialEdit(layer, 2, 40L);
        history.execute(e2);
        assertEquals(2, history.size());
        assertEquals(80L, history.memoryBytes());

        // 40 + 40 + 40 = 120 > 100 -> evicts e1
        PatchEdit e3 = sequentialEdit(layer, 3, 40L);
        history.execute(e3);
        assertEquals(List.of(e2, e3), history.entries());
        assertEquals(80L, history.memoryBytes());
        assertEquals(2, history.currentIndex());

        // Single edit > maxMemoryBytes evicts all prior entries but keeps itself
        PatchEdit e4Oversized = sequentialEdit(layer, 4, 500L);
        history.execute(e4Oversized);
        assertEquals(List.of(e4Oversized), history.entries());
        assertEquals(1, history.size());
        assertEquals(1, history.currentIndex());
        assertEquals(500L, history.memoryBytes());
        assertTrue(history.canUndo());

        history.undo();
        assertArrayEquals(new int[] {3}, layer.pixels().data());
        history.redo();
        assertArrayEquals(new int[] {4}, layer.pixels().data());

        // Next small edit brings total to 510 > 100 -> evicts oversized e4
        PatchEdit e5 = sequentialEdit(layer, 5, 10L);
        history.execute(e5);
        assertEquals(List.of(e5), history.entries());
        assertEquals(10L, history.memoryBytes());

        // Negative memoryBytes is clamped to 0
        PatchEdit e6NegativeBytes = sequentialEdit(layer, 6, -99L);
        history.execute(e6NegativeBytes);
        assertEquals(List.of(e5, e6NegativeBytes), history.entries());
        assertEquals(10L, history.memoryBytes());
    }

    @Test
    void dirtyFlagTracksInitialAndMarkedSavedStateAcrossUndoRedo() {
        Document doc = createDocumentWithPixels(1, 1, new int[] {0});
        RasterLayer layer = firstLayer(doc);
        History history = new History(doc);

        assertFalse(history.isDirty());

        history.execute(sequentialEdit(layer, 1, 10L));
        assertTrue(history.isDirty());
        history.undo();
        assertFalse(history.isDirty());

        history.redo();
        assertTrue(history.isDirty());
        history.execute(sequentialEdit(layer, 2, 10L));
        history.markSaved();
        assertFalse(history.isDirty());

        history.execute(sequentialEdit(layer, 3, 10L));
        assertTrue(history.isDirty());

        history.undo(); // back to saved cursor 2
        assertFalse(history.isDirty());

        history.undo(); // before saved cursor -> index 1
        assertTrue(history.isDirty());

        history.redo(); // back to saved cursor 2
        assertFalse(history.isDirty());

        history.jumpTo(0);
        assertTrue(history.isDirty());
        history.jumpTo(2);
        assertFalse(history.isDirty());
    }

    @Test
    void branchClearingDiscardsSavedStatePermanentlyUntilNextSave() {
        Document doc = createDocumentWithPixels(1, 1, new int[] {0});
        RasterLayer layer = firstLayer(doc);
        History history = new History(doc);

        history.execute(sequentialEdit(layer, 1, 10L));
        history.execute(sequentialEdit(layer, 2, 10L));
        history.markSaved(); // savedCursor == 2
        assertFalse(history.isDirty());

        history.undo(); // cursor == 1
        assertTrue(history.isDirty());

        // New edit overwrites index 2, discarding the saved state
        history.execute(sequentialEdit(layer, 3, 10L));
        assertEquals(2, history.currentIndex());
        assertTrue(history.isDirty());

        history.jumpTo(0);
        assertTrue(history.isDirty());
        history.jumpTo(1);
        assertTrue(history.isDirty());
        history.jumpTo(2);
        assertTrue(history.isDirty());

        history.markSaved();
        assertFalse(history.isDirty());

        // Branch clearing at cursor == savedCursor must NOT discard saved state
        history.undo(); // cursor == 1
        history.markSaved(); // savedCursor == 1
        history.execute(sequentialEdit(layer, 4, 10L));
        assertTrue(history.isDirty());
        history.undo(); // cursor == 1
        assertTrue(history.canRedo());
        history.execute(sequentialEdit(layer, 5, 10L)); // discards 4, keeps 1
        assertTrue(history.isDirty());
        history.undo();
        assertFalse(history.isDirty());
    }

    @Test
    void evictionAtSavedCursorZeroMakesDocumentPermanentlyDirty() {
        // Step-cap eviction at savedCursor == 0
        Document doc = createDocumentWithPixels(1, 1, new int[] {0});
        RasterLayer layer = firstLayer(doc);
        History stepHistory = new History(doc, 10_000L, 2);

        stepHistory.execute(sequentialEdit(layer, 1, 10L));
        stepHistory.execute(sequentialEdit(layer, 2, 10L));
        stepHistory.undo();
        stepHistory.undo();
        assertFalse(stepHistory.isDirty());

        stepHistory.redo();
        stepHistory.redo();
        stepHistory.execute(sequentialEdit(layer, 3, 10L)); // evicts step 0

        stepHistory.jumpTo(0);
        assertTrue(stepHistory.isDirty());
        stepHistory.jumpTo(2);
        assertTrue(stepHistory.isDirty());

        // Memory-budget eviction at savedCursor == 0
        Document memDoc = createDocumentWithPixels(1, 1, new int[] {0});
        RasterLayer memLayer = firstLayer(memDoc);
        History memHistory = new History(memDoc, 100L, 10);

        memHistory.execute(sequentialEdit(memLayer, 1, 60L));
        memHistory.execute(sequentialEdit(memLayer, 2, 60L)); // evicts step 0
        memHistory.jumpTo(0);
        assertTrue(memHistory.isDirty());
    }

    @Test
    void evictionBeforePositiveSavedCursorAdjustsSavedPositionAccurately() {
        Document doc = createDocumentWithPixels(1, 1, new int[] {0});
        RasterLayer layer = firstLayer(doc);
        History history = new History(doc, 10_000L, 3);

        history.execute(sequentialEdit(layer, 1, 10L));
        history.execute(sequentialEdit(layer, 2, 10L));
        history.markSaved(); // saved at value == 2 (cursor 2)
        assertFalse(history.isDirty());

        history.execute(sequentialEdit(layer, 3, 10L)); // [E1, E2, E3], savedCursor=2
        assertTrue(history.isDirty());

        // E4 evicts E1 -> [E2, E3, E4], savedCursor shifts 2 -> 1
        history.execute(sequentialEdit(layer, 4, 10L));
        assertTrue(history.isDirty());
        history.undo(); // cursor 2 (value 3)
        assertTrue(history.isDirty());
        history.undo(); // cursor 1 (value 2 == saved state)
        assertFalse(history.isDirty());
        assertArrayEquals(new int[] {2}, layer.pixels().data());
        history.undo(); // cursor 0 (value 1)
        assertTrue(history.isDirty());

        // E5 evicts E2 -> [E3, E4, E5], savedCursor shifts 1 -> 0
        history.jumpTo(3);
        history.execute(sequentialEdit(layer, 5, 10L));
        history.jumpTo(0);
        assertFalse(history.isDirty());
        assertArrayEquals(new int[] {2}, layer.pixels().data());

        // E6 evicts E3 -> savedCursor shifts 0 -> -1 (saved state unreachable)
        history.jumpTo(3);
        history.execute(sequentialEdit(layer, 6, 10L));
        history.jumpTo(0);
        assertTrue(history.isDirty());
        assertArrayEquals(new int[] {3}, layer.pixels().data());
    }

    @Test
    void listenersAndFailedExecuteAreHandledCleanly() {
        Document doc = createDocumentWithPixels(1, 1, new int[] {0});
        RasterLayer layer = firstLayer(doc);
        History history = new History(doc);

        AtomicInteger calls = new AtomicInteger();
        Runnable listener = calls::incrementAndGet;
        history.addListener(listener);

        assertThrows(NullPointerException.class, () -> history.addListener(null));
        assertThrows(NullPointerException.class, () -> history.execute(null));
        assertThrows(NullPointerException.class, () -> history.pushApplied(null));

        // Boundary no-ops do not notify
        history.undo();
        history.redo();
        history.jumpTo(0);
        assertEquals(0, calls.get());

        // Failed execute must leave history untouched and not notify
        Edit failing = new Edit() {
            @Override
            public String label() {
                return "Fail";
            }

            @Override
            public void redo(Document d) {
                throw new IllegalStateException("boom");
            }

            @Override
            public void undo(Document d) {}

            @Override
            public long memoryBytes() {
                return 50L;
            }
        };
        assertThrows(IllegalStateException.class, () -> history.execute(failing));
        assertEquals(0, history.size());
        assertEquals(0, history.currentIndex());
        assertEquals(0L, history.memoryBytes());
        assertFalse(history.isDirty());
        assertEquals(0, calls.get());

        // Valid operations notify once each
        history.execute(sequentialEdit(layer, 1, 10L));
        assertEquals(1, calls.get());
        history.undo();
        assertEquals(2, calls.get());
        history.redo();
        assertEquals(3, calls.get());
        history.jumpTo(0);
        assertEquals(4, calls.get());
        history.markSaved();
        assertEquals(5, calls.get());

        history.removeListener(listener);
        history.execute(sequentialEdit(layer, 2, 10L));
        assertEquals(5, calls.get());
    }

    @Test
    void deterministic200RandomEditsUndoAndRedoRestoreExactPixels() {
        int width = 16;
        int height = 16;
        Random rng = new Random(20261226L);
        int[] startPixels = new int[width * height];
        for (int i = 0; i < startPixels.length; i++) {
            startPixels[i] = rng.nextInt();
        }

        Document doc = createDocumentWithPixels(width, height, startPixels);
        RasterLayer layer = firstLayer(doc);
        History history = new History(doc, 10_000_000L, 250);

        List<int[]> snapshots = new ArrayList<>();
        snapshots.add(startPixels.clone());

        int[] expected = startPixels.clone();
        for (int step = 0; step < 200; step++) {
            int rx = rng.nextInt(width);
            int ry = rng.nextInt(height);
            int rw = 1 + rng.nextInt(width - rx);
            int rh = 1 + rng.nextInt(height - ry);
            Rect region = new Rect(rx, ry, rw, rh);

            PixelImage before = layer.pixels().copyRegion(region);
            PixelImage after = new PixelImage(rw, rh);
            for (int y = 0; y < rh; y++) {
                for (int x = 0; x < rw; x++) {
                    int argb = (step % 7 == 0) ? 0x00000000 : rng.nextInt();
                    after.data()[y * rw + x] = argb;
                    expected[(ry + y) * width + (rx + x)] = argb;
                }
            }

            PatchEdit edit = new PatchEdit("Step " + step, layer.id(), region, before, after, rw * rh * 8L);
            if (step % 4 == 0) {
                layer.pixels().writeRegion(after, rx, ry);
                history.pushApplied(edit);
            } else {
                history.execute(edit);
            }
            snapshots.add(expected.clone());
        }

        int[] endPixels = expected.clone();
        assertArrayEquals(endPixels, layer.pixels().data());
        assertEquals(200, history.size());
        assertEquals(200, history.currentIndex());

        // Undo all 200 edits and check intermediate snapshots
        for (int i = 199; i >= 0; i--) {
            history.undo();
            assertEquals(i, history.currentIndex());
            if (i % 25 == 0) {
                assertArrayEquals(snapshots.get(i), layer.pixels().data());
            }
        }
        assertArrayEquals(startPixels, layer.pixels().data());
        assertFalse(history.canUndo());
        assertFalse(history.isDirty());

        // Redo all 200 edits and check intermediate snapshots
        for (int i = 1; i <= 200; i++) {
            history.redo();
            assertEquals(i, history.currentIndex());
            if (i % 25 == 0) {
                assertArrayEquals(snapshots.get(i), layer.pixels().data());
            }
        }
        assertArrayEquals(endPixels, layer.pixels().data());
        assertFalse(history.canRedo());
    }

    private static Document createDocumentWithPixels(int width, int height, int[] pixels) {
        Document doc = new Document(width, height);
        PixelImage image = imageFrom(width, height, pixels);
        RasterLayer layer = new RasterLayer("Layer 1", image);
        doc.addLayer(0, layer);
        doc.setActiveLayerId(layer.id());
        return doc;
    }

    private static RasterLayer firstLayer(Document doc) {
        return (RasterLayer) doc.layer(0);
    }

    private static PixelImage imageFrom(int width, int height, int[] pixels) {
        PixelImage img = new PixelImage(width, height);
        System.arraycopy(pixels, 0, img.data(), 0, pixels.length);
        return img;
    }

    private static PatchEdit patchEdit(
            RasterLayer layer, Rect region, int[] newPixels, long memoryBytes, String label) {
        PixelImage before = layer.pixels().copyRegion(region);
        PixelImage after = imageFrom(region.width(), region.height(), newPixels);
        return new PatchEdit(label, layer.id(), region, before, after, memoryBytes);
    }

    private static PatchEdit sequentialEdit(RasterLayer layer, int newValue, long memoryBytes) {
        return patchEdit(layer, new Rect(0, 0, 1, 1), new int[] {newValue}, memoryBytes, "Set " + newValue);
    }

    private static final class PatchEdit implements Edit {

        private final String label;
        private final UUID layerId;
        private final Rect region;
        private final PixelImage before;
        private final PixelImage after;
        private final long memoryBytes;
        private int redoCalls;
        private int undoCalls;

        PatchEdit(
                String label,
                UUID layerId,
                Rect region,
                PixelImage before,
                PixelImage after,
                long memoryBytes) {
            this.label = label;
            this.layerId = layerId;
            this.region = region;
            this.before = before;
            this.after = after;
            this.memoryBytes = memoryBytes;
        }

        @Override
        public String label() {
            return label;
        }

        @Override
        public void redo(Document doc) {
            redoCalls++;
            apply(doc, after);
        }

        @Override
        public void undo(Document doc) {
            undoCalls++;
            apply(doc, before);
        }

        @Override
        public long memoryBytes() {
            return memoryBytes;
        }

        private void apply(Document doc, PixelImage patch) {
            RasterLayer layer = (RasterLayer) doc.findLayer(layerId).orElseThrow();
            layer.pixels().writeRegion(patch, region.x(), region.y());
            doc.notifyChanged(region, Document.ChangeKind.PIXELS);
        }
    }
}
