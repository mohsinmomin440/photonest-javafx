package com.photonest.history;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.engine.Compositor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link LayerPropertyEdit} and {@link LayerStructureEdit}.
 */
class LayerEditsTest {

    @Test
    void propertyEditsUpdatePropertiesNotifyCorrectDirtyRectsAndUndoRedoCleanly() {
        Document doc = new Document(10, 8);
        RasterLayer layer = solidLayer("Base", 4, 3, 2, 1, 0xFFAA5500);
        doc.addLayer(0, layer);
        doc.setActiveLayerId(layer.id());

        List<Rect> dirtyRects = new ArrayList<>();
        List<Document.ChangeKind> kinds = new ArrayList<>();
        doc.addListener((dirty, kind) -> {
            dirtyRects.add(dirty);
            kinds.add(kind);
        });

        History history = new History(doc);

        history.execute(LayerPropertyEdit.rename(layer.id(), "Base", "Foreground"));
        assertEquals("Foreground", layer.name());
        assertEquals(Rect.EMPTY, dirtyRects.getLast());
        assertEquals(Document.ChangeKind.PROPERTIES, kinds.getLast());

        history.execute(LayerPropertyEdit.locked(layer.id(), false, true));
        assertTrue(layer.locked());
        assertEquals(Rect.EMPTY, dirtyRects.getLast());
        assertEquals(Document.ChangeKind.PROPERTIES, kinds.getLast());

        history.execute(LayerPropertyEdit.visibility(layer.id(), true, false));
        assertFalse(layer.visible());
        assertEquals(new Rect(2, 1, 4, 3), dirtyRects.getLast());

        history.execute(LayerPropertyEdit.opacity(layer.id(), 1.0, 0.4));
        assertEquals(0.4, layer.opacity());
        assertEquals(new Rect(2, 1, 4, 3), dirtyRects.getLast());

        history.execute(LayerPropertyEdit.blendMode(layer.id(), BlendMode.NORMAL, BlendMode.MULTIPLY));
        assertEquals(BlendMode.MULTIPLY, layer.blendMode());
        assertEquals(new Rect(2, 1, 4, 3), dirtyRects.getLast());

        // Move partially out of doc bounds: old (2,1,4,3) union new (8,6,4,3) = (2,1,10,8) -> clipped (2,1,8,7)
        history.execute(LayerPropertyEdit.offset(layer.id(), 2, 1, 8, 6));
        assertEquals(8, layer.offsetX());
        assertEquals(6, layer.offsetY());
        assertEquals(new Rect(2, 1, 8, 7), dirtyRects.getLast());

        history.jumpTo(0);
        assertEquals("Base", layer.name());
        assertFalse(layer.locked());
        assertTrue(layer.visible());
        assertEquals(1.0, layer.opacity());
        assertEquals(BlendMode.NORMAL, layer.blendMode());
        assertEquals(2, layer.offsetX());
        assertEquals(1, layer.offsetY());

        history.jumpTo(6);
        assertEquals("Foreground", layer.name());
        assertTrue(layer.locked());
        assertFalse(layer.visible());
        assertEquals(0.4, layer.opacity());
        assertEquals(BlendMode.MULTIPLY, layer.blendMode());
        assertEquals(8, layer.offsetX());
        assertEquals(6, layer.offsetY());
    }

    @Test
    void propertyEditMergingCollapsesConsecutiveSameLayerAndPropertyEdits() {
        Document doc = new Document(6, 6);
        RasterLayer layer1 = solidLayer("L1", 6, 6, 0, 0, 0xFFFF0000);
        RasterLayer layer2 = solidLayer("L2", 6, 6, 0, 0, 0xFF00FF00);
        doc.addLayer(0, layer1);
        doc.addLayer(1, layer2);

        LayerPropertyEdit op1 = LayerPropertyEdit.opacity(layer1.id(), 1.0, 0.7);
        LayerPropertyEdit op2 = LayerPropertyEdit.opacity(layer1.id(), 0.7, 0.35);
        LayerPropertyEdit opOtherLayer = LayerPropertyEdit.opacity(layer2.id(), 1.0, 0.5);
        LayerPropertyEdit blend = LayerPropertyEdit.blendMode(layer1.id(), BlendMode.NORMAL, BlendMode.SCREEN);

        assertTrue(op1.canMerge(op2));
        assertFalse(op1.canMerge(opOtherLayer));
        assertFalse(op1.canMerge(blend));
        assertFalse(op1.canMerge(null));

        assertThrows(NullPointerException.class, () -> op1.mergeWith(null));
        assertThrows(IllegalArgumentException.class, () -> op1.mergeWith(opOtherLayer));
        assertThrows(IllegalArgumentException.class, () -> op1.mergeWith(blend));

        LayerPropertyEdit mergedOp = op1.mergeWith(op2);
        History history = new History(doc);
        history.execute(mergedOp);
        assertEquals(0.35, layer1.opacity());
        history.undo();
        assertEquals(1.0, layer1.opacity());
        history.redo();
        assertEquals(0.35, layer1.opacity());

        // Offset merging
        LayerPropertyEdit mv1 = LayerPropertyEdit.offset(layer1.id(), 0, 0, 3, -1);
        LayerPropertyEdit mv2 = LayerPropertyEdit.offset(layer1.id(), 3, -1, 5, 2);
        assertTrue(mv1.canMerge(mv2));
        LayerPropertyEdit mergedMv = mv1.mergeWith(mv2);
        history.execute(mergedMv);
        assertEquals(5, layer1.offsetX());
        assertEquals(2, layer1.offsetY());
        history.undo();
        assertEquals(0, layer1.offsetX());
        assertEquals(0, layer1.offsetY());

        // Missing layer fails cleanly
        LayerPropertyEdit missing = LayerPropertyEdit.rename(UUID.randomUUID(), "A", "B");
        assertThrows(IllegalStateException.class, () -> missing.redo(doc));
        assertThrows(IllegalArgumentException.class, () -> LayerPropertyEdit.opacity(layer1.id(), Double.NaN, 0.5));
    }

    @Test
    void structureEditsAddDuplicateMoveAndRemoveRestoreLayersAndActiveLayerId() {
        Document doc = new Document(8, 8);
        History history = new History(doc);
        Compositor compositor = new Compositor();

        List<Document.ChangeKind> kinds = new ArrayList<>();
        doc.addListener((dirty, kind) -> kinds.add(kind));

        RasterLayer bottom = solidLayer("Bottom", 8, 8, 0, 0, 0xFF112233);
        RasterLayer top = solidLayer("Top", 4, 4, 2, 2, 0x80FF0000);

        // Add first layer from null active
        history.execute(LayerStructureEdit.addLayer(0, bottom, null));
        assertEquals(List.of(bottom), doc.layers());
        assertEquals(bottom.id(), doc.activeLayerId());
        assertEquals(Document.ChangeKind.STRUCTURE, kinds.getLast());

        // Add second layer
        history.execute(LayerStructureEdit.addLayer(1, top, bottom.id()));
        assertEquals(List.of(bottom, top), doc.layers());
        assertEquals(top.id(), doc.activeLayerId());

        // Duplicate top layer
        RasterLayer dup = top.copyWithNewId();
        dup.setName("Top copy");
        history.execute(LayerStructureEdit.duplicateLayer(2, dup, top.id()));
        assertEquals(List.of(bottom, top, dup), doc.layers());
        assertEquals(dup.id(), doc.activeLayerId());

        // Move bottom to top
        history.execute(LayerStructureEdit.moveLayer(0, 2));
        assertEquals(List.of(top, dup, bottom), doc.layers());

        // Remove active layer (dup at index 1) -> picks adjacent active layer
        doc.setActiveLayerId(dup.id());
        history.execute(LayerStructureEdit.removeLayer(1, dup, dup.id()));
        assertEquals(List.of(top, bottom), doc.layers());
        assertEquals(bottom.id(), doc.activeLayerId());

        // Remove non-active layer -> preserves active layer (bottom)
        history.execute(LayerStructureEdit.removeLayer(0, top, bottom.id()));
        assertEquals(List.of(bottom), doc.layers());
        assertEquals(bottom.id(), doc.activeLayerId());

        // Remove last layer -> activeLayerId becomes null
        history.execute(LayerStructureEdit.removeLayer(0, bottom, bottom.id()));
        assertTrue(doc.layers().isEmpty());
        assertNull(doc.activeLayerId());

        PixelImage endComposite = compositor.compositeFull(doc);

        // Undo everything step by step and verify exact restoration
        history.undo();
        assertEquals(List.of(bottom), doc.layers());
        assertEquals(bottom.id(), doc.activeLayerId());

        history.undo();
        assertEquals(List.of(top, bottom), doc.layers());
        assertEquals(bottom.id(), doc.activeLayerId());

        history.undo();
        assertEquals(List.of(top, dup, bottom), doc.layers());
        assertEquals(dup.id(), doc.activeLayerId());

        history.undo();
        assertEquals(List.of(bottom, top, dup), doc.layers());

        history.undo();
        assertEquals(List.of(bottom, top), doc.layers());
        assertEquals(top.id(), doc.activeLayerId());

        history.undo();
        assertEquals(List.of(bottom), doc.layers());
        assertEquals(bottom.id(), doc.activeLayerId());

        history.undo();
        assertTrue(doc.layers().isEmpty());
        assertNull(doc.activeLayerId());

        // Redo all back to empty
        history.jumpTo(history.size());
        assertArrayEquals(endComposite.data(), compositor.compositeFull(doc).data());
    }

    @Test
    void mergeDownEditPreservesCompositeWithinOneAndUndoRestoresExactPixelsAndOrder() {
        Document doc = new Document(8, 6);
        Compositor compositor = new Compositor();

        RasterLayer bg = solidLayer("Background", 8, 6, 0, 0, 0xFFE0E0E0);
        PixelImage lowerPixels = new PixelImage(4, 4);
        Arrays.fill(lowerPixels.data(), 0xCC2277BB);
        RasterLayer lower = new RasterLayer("Lower", lowerPixels, 1, 1);
        lower.setOpacity(0.8);
        lower.setMask(Mask.filled(8, 6, 190));
        lower.setMaskEnabled(true);

        PixelImage upperPixels = new PixelImage(4, 4);
        Arrays.fill(upperPixels.data(), 0xB0EE6611);
        RasterLayer upper = new RasterLayer("Upper", upperPixels, 3, 2);
        upper.setOpacity(0.75);
        upper.setBlendMode(BlendMode.NORMAL);

        RasterLayer overlayTop = solidLayer("Top", 8, 6, 0, 0, 0x3300FF88);

        doc.addLayer(0, bg);
        doc.addLayer(1, lower);
        doc.addLayer(2, upper);
        doc.addLayer(3, overlayTop);
        doc.setActiveLayerId(upper.id());

        PixelImage compositeBefore = compositor.compositeFull(doc);
        RasterLayer lowerSnapshot = lower.copy();
        RasterLayer upperSnapshot = upper.copy();
        RasterLayer merged = Compositor.mergeDown(lower, upper);

        History history = new History(doc);
        LayerStructureEdit mergeEdit = LayerStructureEdit.mergeDown(
                1, lowerSnapshot, upperSnapshot, merged, upper.id());
        history.execute(mergeEdit);

        assertEquals(3, doc.layerCount());
        assertSame(bg, doc.layer(0));
        assertSame(merged, doc.layer(1));
        assertSame(overlayTop, doc.layer(2));
        assertEquals(merged.id(), doc.activeLayerId());

        PixelImage compositeAfterMerge = compositor.compositeFull(doc);
        assertPixelsWithinTolerance(compositeBefore, compositeAfterMerge, 1);

        // Undo restores exact original layers, order, active layer ID, and bit-for-bit composite
        history.undo();
        assertEquals(4, doc.layerCount());
        assertEquals(bg.id(), doc.layer(0).id());
        assertEquals(lower.id(), doc.layer(1).id());
        assertEquals(upper.id(), doc.layer(2).id());
        assertEquals(overlayTop.id(), doc.layer(3).id());
        assertEquals(upper.id(), doc.activeLayerId());

        PixelImage compositeAfterUndo = compositor.compositeFull(doc);
        assertArrayEquals(compositeBefore.data(), compositeAfterUndo.data());

        // Redo again matches merged composite
        history.redo();
        assertEquals(3, doc.layerCount());
        assertEquals(merged.id(), doc.activeLayerId());
        assertArrayEquals(compositeAfterMerge.data(), compositor.compositeFull(doc).data());
    }

    @Test
    void structureEditMemoryBytesReflectsLayerFootprintsAndDrivesEviction() {
        RasterLayer small = solidLayer("Small", 2, 2, 0, 0, 0xFF000000);
        RasterLayer big = solidLayer("Big", 50, 40, 0, 0, 0xFF000000);
        big.setMask(Mask.filled(50, 40, 255));

        LayerStructureEdit move = LayerStructureEdit.moveLayer(0, 1);
        LayerStructureEdit addSmall = LayerStructureEdit.addLayer(0, small, null);
        LayerStructureEdit addBig = LayerStructureEdit.addLayer(0, big, small.id());

        assertEquals(64L, move.memoryBytes());
        assertEquals(144L, addSmall.memoryBytes());
        assertEquals(10_128L, addBig.memoryBytes());

        // Evicts small edit when budget (10,200) cannot hold 144 + 10,128 = 10,272 bytes
        Document doc = new Document(50, 40);
        History budgeted = new History(doc, 10_200L, 10);
        budgeted.execute(addSmall);
        budgeted.execute(addBig);
        assertEquals(1, budgeted.size());
        assertEquals(List.of(addBig), budgeted.entries());

        // Labels and atomic mismatch guards
        assertFalse(move.label().isBlank());
        assertFalse(addSmall.label().isBlank());
        assertFalse(LayerPropertyEdit.rename(small.id(), "A", "B").label().isBlank());
        assertFalse(LayerPropertyEdit.opacity(small.id(), 1.0, 0.5).label().isBlank());

        Document mismatchDoc = new Document(4, 4);
        mismatchDoc.addLayer(0, solidLayer("X", 4, 4, 0, 0, 0xFF000000));
        LayerStructureEdit badRemove = LayerStructureEdit.removeLayer(0, small, null);
        assertThrows(IllegalStateException.class, () -> badRemove.redo(mismatchDoc));
        assertEquals(1, mismatchDoc.layerCount());
    }

    private static RasterLayer solidLayer(String name, int w, int h, int ox, int oy, int argb) {
        PixelImage img = new PixelImage(w, h);
        Arrays.fill(img.data(), argb);
        return new RasterLayer(name, img, ox, oy);
    }

    private static void assertPixelsWithinTolerance(PixelImage expected, PixelImage actual, int maxDelta) {
        assertEquals(expected.width(), actual.width());
        assertEquals(expected.height(), actual.height());
        int[] e = expected.data();
        int[] a = actual.data();
        for (int i = 0; i < e.length; i++) {
            int ep = e[i];
            int ap = a[i];
            for (int shift = 24; shift >= 0; shift -= 8) {
                int ec = (ep >>> shift) & 0xFF;
                int ac = (ap >>> shift) & 0xFF;
                assertTrue(
                        Math.abs(ec - ac) <= maxDelta,
                        "Channel diff > " + maxDelta + " at index " + i + ": expected " + ec + " got " + ac);
            }
        }
    }
}
