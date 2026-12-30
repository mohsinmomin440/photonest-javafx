package com.photonest.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link Document}, {@link Layer}, {@link RasterLayer}, and {@link CancelToken}.
 */
class DocumentTest {

    @Test
    void validatesDocumentDimensionsAndSetSizeDoesNotNotify() {
        assertThrows(IllegalArgumentException.class, () -> new Document(0, 10));
        assertThrows(IllegalArgumentException.class, () -> new Document(10, 0));
        assertThrows(IllegalArgumentException.class, () -> new Document(-1, 10));
        assertThrows(IllegalArgumentException.class, () -> new Document(65_536, 32_768));

        Document doc = new Document(1, 1);
        assertEquals(new Rect(0, 0, 1, 1), doc.bounds());
        AtomicInteger notifications = new AtomicInteger();
        doc.addListener((dirty, kind) -> notifications.incrementAndGet());

        assertThrows(IllegalArgumentException.class, () -> doc.setSize(0, 5));
        assertThrows(IllegalArgumentException.class, () -> doc.setSize(5, -2));
        assertThrows(IllegalArgumentException.class, () -> doc.setSize(46_341, 46_341));

        doc.setSize(10, 20);
        assertEquals(10, doc.width());
        assertEquals(20, doc.height());
        assertEquals(new Rect(0, 0, 10, 20), doc.bounds());
        assertEquals(0L, doc.revision());
        assertEquals(0, notifications.get());
    }

    @Test
    void layerOrderingActiveLayerLookupAndDefensiveSetLayers() {
        Document doc = new Document(4, 4);
        RasterLayer bottom = new RasterLayer("Bottom", new PixelImage(4, 4));
        RasterLayer mid = new RasterLayer("Mid", new PixelImage(4, 4));
        RasterLayer top = new RasterLayer("Top", new PixelImage(4, 4));

        assertThrows(NullPointerException.class, () -> doc.addLayer(0, null));
        doc.addLayer(0, bottom);
        doc.addLayer(1, top);
        doc.addLayer(1, mid);

        assertEquals(3, doc.layerCount());
        assertEquals(List.of(bottom, mid, top), doc.layers());
        assertThrows(UnsupportedOperationException.class, () -> doc.layers().add(bottom));

        doc.moveLayer(0, 2);
        assertEquals(List.of(mid, top, bottom), doc.layers());
        doc.moveLayer(2, 0);
        assertEquals(List.of(bottom, mid, top), doc.layers());
        doc.moveLayer(1, 1);
        assertEquals(List.of(bottom, mid, top), doc.layers());

        assertThrows(IndexOutOfBoundsException.class, () -> doc.moveLayer(-1, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> doc.moveLayer(0, 3));
        assertThrows(IndexOutOfBoundsException.class, () -> doc.moveLayer(3, 0));

        assertTrue(doc.activeLayer().isEmpty());
        doc.setActiveLayerId(mid.id());
        assertSame(mid, doc.activeLayer().orElseThrow());
        assertEquals(1, doc.indexOfLayer(mid.id()));
        assertEquals(-1, doc.indexOfLayer(null));
        assertEquals(-1, doc.indexOfLayer(UUID.randomUUID()));

        assertTrue(doc.removeLayer(mid.id()));
        assertFalse(doc.removeLayer(mid.id()));
        assertFalse(doc.removeLayer((UUID) null));
        assertTrue(doc.activeLayer().isEmpty());
        assertEquals(List.of(bottom, top), doc.layers());

        List<Layer> callerList = new ArrayList<>();
        callerList.add(top);
        doc.setLayers(callerList);
        callerList.clear();
        assertEquals(List.of(top), doc.layers());

        List<Layer> withNull = new ArrayList<>();
        withNull.add(null);
        assertThrows(NullPointerException.class, () -> doc.setLayers(withNull));
        assertThrows(NullPointerException.class, () -> doc.setLayers(null));
    }

    @Test
    void notifyChangedIncrementsRevisionUsesBoundsForNullDirtyAndRespectsRemoveListener() {
        Document doc = new Document(8, 6);
        List<Rect> dirtyRects = new ArrayList<>();
        List<Document.ChangeKind> kinds = new ArrayList<>();
        Document.Listener listener = (dirty, kind) -> {
            dirtyRects.add(dirty);
            kinds.add(kind);
        };
        doc.addListener(listener);

        assertThrows(NullPointerException.class, () -> doc.notifyChanged(Rect.EMPTY, null));

        doc.notifyChanged(null, Document.ChangeKind.STRUCTURE);
        doc.notifyChanged(new Rect(1, 2, 3, 4), Document.ChangeKind.PIXELS);
        assertEquals(2L, doc.revision());
        assertEquals(List.of(new Rect(0, 0, 8, 6), new Rect(1, 2, 3, 4)), dirtyRects);
        assertEquals(List.of(Document.ChangeKind.STRUCTURE, Document.ChangeKind.PIXELS), kinds);

        doc.removeListener(listener);
        doc.notifyChanged(new Rect(0, 0, 1, 1), Document.ChangeKind.SELECTION);
        assertEquals(3L, doc.revision());
        assertEquals(2, dirtyRects.size());
    }

    @Test
    void snapshotDeepCopiesLayersAndDoesNotCopyListeners() {
        Document doc = new Document(3, 3);
        PixelImage img = new PixelImage(2, 2);
        img.data()[0] = 0xFF123456;
        Mask mask = Mask.filled(3, 3, 200);
        RasterLayer layer = new RasterLayer(
                UUID.randomUUID(),
                "Layer A",
                true,
                true,
                0.75,
                BlendMode.MULTIPLY,
                true,
                mask,
                false,
                img,
                -1,
                2);
        doc.addLayer(0, layer);
        doc.setActiveLayerId(layer.id());
        Selection sel = new Selection(Mask.filled(3, 3, 128));
        doc.setSelection(sel);
        AtomicInteger originalListenerCalls = new AtomicInteger();
        doc.addListener((d, k) -> originalListenerCalls.incrementAndGet());
        doc.notifyChanged(null, Document.ChangeKind.PROPERTIES);

        Document snap = doc.snapshot();
        assertEquals(doc.width(), snap.width());
        assertEquals(doc.height(), snap.height());
        assertEquals(doc.activeLayerId(), snap.activeLayerId());
        assertEquals(doc.selection(), snap.selection());
        assertEquals(1L, snap.revision());

        RasterLayer snapLayer = (RasterLayer) snap.layer(0);
        assertNotSame(layer, snapLayer);
        assertEquals(layer.id(), snapLayer.id());
        assertEquals("Layer A", snapLayer.name());
        assertTrue(snapLayer.locked());
        assertEquals(0.75, snapLayer.opacity());
        assertEquals(BlendMode.MULTIPLY, snapLayer.blendMode());
        assertTrue(snapLayer.clipped());
        assertFalse(snapLayer.maskEnabled());
        assertEquals(new Rect(-1, 2, 2, 2), snapLayer.bounds());
        assertArrayEquals(img.data(), snapLayer.pixels().data());
        assertArrayEquals(mask.data(), snapLayer.mask().data());

        // Mutating original does not mutate snapshot
        layer.setName("Mutated");
        layer.setOpacity(0.1);
        layer.setOffset(9, 9);
        img.data()[0] = 0x00000000;
        mask.set(0, 0, 0);

        assertEquals("Layer A", snapLayer.name());
        assertEquals(0.75, snapLayer.opacity());
        assertEquals(-1, snapLayer.offsetX());
        assertEquals(0xFF123456, snapLayer.pixels().data()[0]);
        assertEquals(200, snapLayer.mask().get(0, 0));

        // Listeners were not transferred to snapshot
        snap.notifyChanged(null, Document.ChangeKind.PIXELS);
        assertEquals(1, originalListenerCalls.get());
    }

    @Test
    void layerOpacityClampingAndCancelTokenBehavior() {
        RasterLayer layer = new RasterLayer("L", new PixelImage(1, 1), -5, -10);
        assertEquals(new Rect(-5, -10, 1, 1), layer.bounds());
        assertNull(layer.mask());

        layer.setOpacity(-0.5);
        assertEquals(0.0, layer.opacity());
        layer.setOpacity(1.5);
        assertEquals(1.0, layer.opacity());
        assertThrows(IllegalArgumentException.class, () -> layer.setOpacity(Double.NaN));
        assertThrows(
                IllegalArgumentException.class,
                () -> new RasterLayer(
                        UUID.randomUUID(),
                        "NaN",
                        true,
                        false,
                        Double.NaN,
                        BlendMode.NORMAL,
                        false,
                        null,
                        true,
                        new PixelImage(1, 1),
                        0,
                        0));

        CancelToken none = CancelToken.none();
        none.cancel();
        assertFalse(none.isCancelled());
        none.throwIfCancelled();

        CancelToken token = new CancelToken();
        assertFalse(token.isCancelled());
        token.throwIfCancelled();
        token.cancel();
        assertTrue(token.isCancelled());
        assertThrows(CancellationException.class, token::throwIfCancelled);
    }

    @Test
    void blendModesAndExceptionPreserveContracts() {
        assertEquals(12, BlendMode.values().length);
        for (BlendMode mode : BlendMode.values()) {
            assertFalse(mode.displayName().isBlank());
            assertEquals(mode.displayName(), mode.toString());
        }

        PhotonestException msgOnly = new PhotonestException("bad file");
        assertEquals("bad file", msgOnly.getMessage());
        assertNull(msgOnly.getCause());

        RuntimeException cause = new RuntimeException("io");
        PhotonestException withCause = new PhotonestException("failed", cause);
        assertEquals("failed", withCause.getMessage());
        assertSame(cause, withCause.getCause());
    }
}
