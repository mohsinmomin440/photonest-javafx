package com.photonest.filter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Adjustment;
import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.filter.FilterRegistry.Entry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Contract tests covering every registered {@link Filter} in {@link FilterRegistry#createDefault()}:
 * non-mutation of source, identical dimensions, 1x1 safety, cancellation, transparent preservation,
 * parameter codec round-trip, and reduced-preview scaling.
 */
class FilterContractTest {

    private static final FilterRegistry REGISTRY = FilterRegistry.createDefault();

    static List<Entry<?>> registeredEntries() {
        return REGISTRY.entries();
    }

    @Test
    void registryContainsAllPhase4AdjustmentsBlursAndEffectsWithoutDuplicates() {
        assertEquals(23, REGISTRY.entries().size());
        assertEquals(12, REGISTRY.entries(FilterRegistry.Category.ADJUSTMENTS).size());
        assertEquals(3, REGISTRY.entries(FilterRegistry.Category.BLUR).size());
        assertEquals(8, REGISTRY.entries(FilterRegistry.Category.EFFECTS).size());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("registeredEntries")
    <P> void everyRegisteredFilterHonorsContractsAndCancellation(Entry<P> entry) {
        assertNotNull(entry.id());
        assertFalse(entry.id().isBlank());
        assertFalse(entry.displayName().isBlank());
        P defaults = entry.defaults();
        assertNotNull(defaults);

        // Source remains unchanged & output dimensions match (including transparent edge cases)
        PixelImage src = new PixelImage(17, 13);
        int[] raw = src.data();
        for (int i = 0; i < raw.length; i++) {
            raw[i] = (i % 5 == 0) ? 0x00112233 : (0xCC000000 | ((i * 37) & 0xFFFFFF));
        }
        int[] srcBefore = raw.clone();

        PixelImage out = entry.apply(src, defaults, CancelToken.none());
        assertNotNull(out);
        assertEquals(src.width(), out.width());
        assertEquals(src.height(), out.height());
        assertArrayEquals(srcBefore, src.data(), "Source image must never be mutated by " + entry.id());

        // 1x1 edge case
        PixelImage one = new PixelImage(1, 1);
        one.data()[0] = 0xFF4488CC;
        PixelImage oneOut = entry.apply(one, defaults, CancelToken.none());
        assertEquals(1, oneOut.width());
        assertEquals(1, oneOut.height());

        // Pure transparent image stays transparent for every filter
        PixelImage transparent = new PixelImage(12, 10);
        PixelImage transparentOut = entry.apply(transparent, defaults, CancelToken.none());
        for (int argb : transparentOut.data()) {
            assertEquals(0, (argb >>> 24) & 0xFF, "Transparent pixel gained alpha in " + entry.id());
        }

        // Pre-cancelled token throws CancellationException cleanly
        CancelToken cancelled = new CancelToken();
        cancelled.cancel();
        assertThrows(CancellationException.class, () -> entry.apply(src, defaults, cancelled));

        // Param codec round-trip + preview scaling do not throw or produce invalid bounds
        Map<String, Object> serialized = entry.codec().toMap(defaults);
        P reconstructed = entry.codec().fromMap(serialized);
        assertNotNull(reconstructed);
        P scaledPreview = entry.scaleForPreview(defaults, 0.25);
        assertNotNull(scaledPreview);
        PixelImage previewOut = entry.apply(src, scaledPreview, CancelToken.none());
        assertEquals(src.width(), previewOut.width());

        // Every AdjustmentFilter also resolves via createAdjustment and preserves alpha == 0 anywhere
        if (entry.filter() instanceof AdjustmentFilter<P>) {
            Optional<Adjustment> adj = REGISTRY.createAdjustment(entry.id(), new HashMap<>(serialized));
            assertTrue(adj.isPresent());
            for (int i = 0; i < raw.length; i++) {
                if ((raw[i] >>> 24) == 0) {
                    assertEquals(0, (adj.get().applyPixel(raw[i]) >>> 24) & 0xFF);
                }
            }
        }
    }
}
