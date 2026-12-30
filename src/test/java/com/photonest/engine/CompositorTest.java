package com.photonest.engine;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Adjustment;
import com.photonest.core.AdjustmentLayer;
import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.filter.adjust.BrightnessContrastFilter;
import com.photonest.filter.adjust.CurvesFilter;
import com.photonest.filter.adjust.CurvesParams;
import com.photonest.filter.adjust.InvertFilter;
import com.photonest.history.History;
import com.photonest.history.LayerPropertyEdit;
import com.photonest.history.MaskEdit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link Compositor}.
 */
class CompositorTest {

    private final Compositor compositor = new Compositor();

    @Test
    void emptyAndInvisibleLayersClearDirtyRegionWithoutTouchingOutside() {
        Document doc = new Document(4, 3);
        PixelImage target = new PixelImage(4, 3);
        int sentinel = 0xDEADBEEF;
        Arrays.fill(target.data(), sentinel);

        compositor.composite(doc, new Rect(1, 1, 2, 1), target);
        assertArrayEquals(
                new int[] {
                        sentinel, sentinel, sentinel, sentinel,
                        sentinel, 0, 0, sentinel,
                        sentinel, sentinel, sentinel, sentinel
                },
                target.data());

        // Hidden layer and zero-opacity layer contribute nothing
        RasterLayer hidden = solidLayer("Hidden", 4, 3, 0, 0, 0xFFFF0000);
        hidden.setVisible(false);
        RasterLayer zeroOpacity = solidLayer("Zero", 4, 3, 0, 0, 0xFF00FF00);
        zeroOpacity.setOpacity(0.0);
        doc.addLayer(0, hidden);
        doc.addLayer(1, zeroOpacity);

        PixelImage full = compositor.compositeFull(doc);
        assertArrayEquals(new int[12], full.data());

        // Outside or empty dirty rect does not touch target
        Arrays.fill(target.data(), sentinel);
        compositor.composite(doc, Rect.EMPTY, target);
        compositor.composite(doc, new Rect(-5, 0, 5, 3), target);
        compositor.composite(doc, new Rect(4, 0, 3, 3), target);
        for (int p : target.data()) {
            assertEquals(sentinel, p);
        }

        // Null dirty rect composites full document
        compositor.composite(doc, null, target);
        assertArrayEquals(new int[12], target.data());
    }

    @Test
    void supportsOneByOneDocumentAndLayerOrderOpacityAndBlendMode() {
        Document oneDoc = new Document(1, 1);
        RasterLayer bottom = solidLayer("Bottom", 1, 1, 0, 0, 0xFF804020);
        RasterLayer top = solidLayer("Top", 1, 1, 0, 0, 0xFF8080FF);
        top.setBlendMode(BlendMode.MULTIPLY);
        top.setOpacity(0.5);
        oneDoc.addLayer(0, bottom);
        oneDoc.addLayer(1, top);

        PixelImage oneResult = compositor.compositeFull(oneDoc);
        int expectedOne = Blend.blendOver(0xFF804020, 0xFF8080FF, BlendMode.MULTIPLY, 0.5);
        assertEquals(expectedOne, oneResult.data()[0]);

        // Layer order matters for non-commutative blending (Normal with partial opacity)
        Document orderDoc = new Document(1, 1);
        RasterLayer red = solidLayer("Red", 1, 1, 0, 0, 0xFFFF0000);
        RasterLayer green = solidLayer("Green", 1, 1, 0, 0, 0xFF00FF00);
        green.setOpacity(0.5);
        orderDoc.addLayer(0, red);
        orderDoc.addLayer(1, green);
        int redUnderGreen = compositor.compositeFull(orderDoc).data()[0];

        orderDoc.moveLayer(0, 1);
        red.setOpacity(1.0);
        green.setOpacity(0.5);
        // Now green (0.5) is bottom, opaque red (1.0) is top -> opaque red completely covers green
        int greenUnderRed = compositor.compositeFull(orderDoc).data()[0];
        assertEquals(Blend.blendOver(0xFFFF0000, 0xFF00FF00, BlendMode.NORMAL, 0.5), redUnderGreen);
        assertEquals(0xFFFF0000, greenUnderRed);
    }

    @Test
    void handlesOffsetsNegativePartialAndCompletelyOutsideDocument() {
        Document doc = new Document(4, 3);

        // 2x2 placed at (-1, -1): only bottom-right pixel (val 4) lands at doc (0, 0)
        PixelImage tlImg = new PixelImage(2, 2);
        tlImg.data()[0] = 0xFF111111;
        tlImg.data()[1] = 0xFF222222;
        tlImg.data()[2] = 0xFF333333;
        tlImg.data()[3] = 0xFF444444;
        RasterLayer topLeft = new RasterLayer("TL", tlImg, -1, -1);

        // 2x2 placed at (3, 2): only top-left pixel (val 1) lands at doc (3, 2)
        PixelImage brImg = new PixelImage(2, 2);
        brImg.data()[0] = 0xFFAAAAAA;
        brImg.data()[1] = 0xFFBBBBBB;
        brImg.data()[2] = 0xFFCCCCCC;
        brImg.data()[3] = 0xFFDDDDDD;
        RasterLayer bottomRight = new RasterLayer("BR", brImg, 3, 2);

        // Completely outside layers including extreme offsets
        RasterLayer outLeft = solidLayer("OutLeft", 2, 2, -2, 0, 0xFFFF0000);
        RasterLayer outRight = solidLayer("OutRight", 2, 2, 4, 0, 0xFFFF0000);
        RasterLayer outMin = solidLayer("OutMin", 2, 2, Integer.MIN_VALUE, 0, 0xFFFF0000);
        RasterLayer outMax = solidLayer("OutMax", 2, 2, Integer.MAX_VALUE, Integer.MAX_VALUE, 0xFFFF0000);

        doc.addLayer(0, topLeft);
        doc.addLayer(1, bottomRight);
        doc.addLayer(2, outLeft);
        doc.addLayer(3, outRight);
        doc.addLayer(4, outMin);
        doc.addLayer(5, outMax);

        PixelImage result = compositor.compositeFull(doc);
        assertArrayEquals(
                new int[] {
                        0xFF444444, 0, 0, 0,
                        0, 0, 0, 0,
                        0, 0, 0, 0xFFAAAAAA
                },
                result.data());
    }

    @Test
    void appliesDocumentSpaceMaskWhenEnabledAndIgnoresWhenDisabled() {
        Document doc = new Document(3, 2);
        RasterLayer bg = solidLayer("BG", 3, 2, 0, 0, 0xFFFFFFFF);

        // Layer offset to (1, 0), 2x2 solid red
        RasterLayer fg = solidLayer("FG", 2, 2, 1, 0, 0xFFFF0000);
        Mask mask = new Mask(3, 2);
        mask.set(0, 0, 255); // outside fg bounds
        mask.set(1, 0, 128); // inside fg at doc (1, 0)
        mask.set(2, 0, 0);   // inside fg at doc (2, 0) -> masked out
        mask.set(1, 1, 255); // inside fg at doc (1, 1)
        mask.set(2, 1, 64);  // inside fg at doc (2, 1)
        fg.setMask(mask);
        fg.setMaskEnabled(true);

        doc.addLayer(0, bg);
        doc.addLayer(1, fg);

        PixelImage masked = compositor.compositeFull(doc);
        assertEquals(0xFFFFFFFF, masked.data()[0]);
        assertEquals(Blend.blendOver(0xFFFFFFFF, 0xFFFF0000, BlendMode.NORMAL, 1.0, 128), masked.data()[1]);
        assertEquals(0xFFFFFFFF, masked.data()[2]);
        assertEquals(0xFFFFFFFF, masked.data()[3]);
        assertEquals(0xFFFF0000, masked.data()[4]);
        assertEquals(Blend.blendOver(0xFFFFFFFF, 0xFFFF0000, BlendMode.NORMAL, 1.0, 64), masked.data()[5]);

        fg.setMaskEnabled(false);
        PixelImage unmasked = compositor.compositeFull(doc);
        assertArrayEquals(
                new int[] {
                        0xFFFFFFFF, 0xFFFF0000, 0xFFFF0000,
                        0xFFFFFFFF, 0xFFFF0000, 0xFFFF0000
                },
                unmasked.data());
    }

    @Test
    void dirtyRectanglePartitionMatchesParallelFullCompositePixelForPixel() {
        // Large enough (128x96 = 12288 px, height >= 16) to exercise parallel row path in Compositor
        int width = 128;
        int height = 96;
        Document doc = new Document(width, height);

        PixelImage baseImg = new PixelImage(width, height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                baseImg.data()[y * width + x] =
                        ((180 + (x + y) % 76) << 24) | ((x * 2) << 16) | ((y * 2) << 8) | ((x ^ y) & 0xFF);
            }
        }
        RasterLayer base = new RasterLayer("Base", baseImg, 0, 0);

        // Partially negative offset layer with Screen + mask
        PixelImage midImg = new PixelImage(90, 70);
        for (int y = 0; y < 70; y++) {
            for (int x = 0; x < 90; x++) {
                midImg.data()[y * 90 + x] =
                        (((x * 7 + y * 5) & 0xFF) << 24) | (0x40 << 16) | (0xC0 << 8) | 0x80;
            }
        }
        RasterLayer mid = new RasterLayer("Mid", midImg, -10, -5);
        mid.setBlendMode(BlendMode.SCREEN);
        mid.setOpacity(0.7);
        Mask midMask = new Mask(width, height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                midMask.set(x, y, (x * 3 + y * 5) & 0xFF);
            }
        }
        mid.setMask(midMask);
        mid.setMaskEnabled(true);

        // Positive offset layer extending past right/bottom with Overlay
        PixelImage topImg = new PixelImage(80, 60);
        for (int y = 0; y < 60; y++) {
            for (int x = 0; x < 80; x++) {
                topImg.data()[y * 80 + x] = 0xCC9933AA;
            }
        }
        RasterLayer top = new RasterLayer("Top", topImg, 70, 50);
        top.setBlendMode(BlendMode.OVERLAY);
        top.setOpacity(0.85);

        doc.addLayer(0, base);
        doc.addLayer(1, mid);
        doc.addLayer(2, top);

        PixelImage full = compositor.compositeFull(doc);

        // Tile partition with odd prime dimensions (17x19) including overhanging edge tiles
        PixelImage tiled = new PixelImage(width, height);
        Arrays.fill(tiled.data(), 0x12345678);
        for (int ty = -3; ty < height + 5; ty += 19) {
            for (int tx = -4; tx < width + 6; tx += 17) {
                Rect dirty = new Rect(tx, ty, 17, 19);
                compositor.composite(doc, dirty, tiled);
            }
        }
        assertArrayEquals(full.data(), tiled.data());

        // Single small sequential dirty rect must also match full and preserve outside pixels
        PixelImage isolated = new PixelImage(width, height);
        int sentinel = 0xCAFEBABE;
        Arrays.fill(isolated.data(), sentinel);
        Rect smallDirty = new Rect(45, 35, 11, 9);
        compositor.composite(doc, smallDirty, isolated);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int idx = y * width + x;
                if (smallDirty.contains(x, y)) {
                    assertEquals(full.data()[idx], isolated.data()[idx], "Pixel mismatch at " + x + "," + y);
                } else {
                    assertEquals(sentinel, isolated.data()[idx], "Outside pixel modified at " + x + "," + y);
                }
            }
        }
    }

    @Test
    void mergeDownUnitesBoundsBakesPropertiesAndMasksAndMatchesCompositeWithinOne() {
        Document doc = new Document(10, 8);

        PixelImage lowerImg = new PixelImage(5, 4);
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 5; x++) {
                lowerImg.data()[y * 5 + x] = 0xCC339966;
            }
        }
        RasterLayer lower = new RasterLayer("Lower", lowerImg, 1, 1);
        lower.setOpacity(0.75);
        lower.setLocked(true);
        lower.setClipped(false);
        Mask lowerMask = Mask.filled(10, 8, 200);
        lowerMask.set(1, 1, 0);
        lower.setMask(lowerMask);
        lower.setMaskEnabled(true);

        PixelImage upperImg = new PixelImage(5, 5);
        for (int y = 0; y < 5; y++) {
            for (int x = 0; x < 5; x++) {
                upperImg.data()[y * 5 + x] = 0xAAEE5522;
            }
        }
        RasterLayer upper = new RasterLayer("Upper", upperImg, 3, 2);
        upper.setOpacity(0.6);
        upper.setBlendMode(BlendMode.SCREEN);
        Mask upperMask = Mask.filled(10, 8, 150);
        upperMask.set(4, 4, 255);
        upper.setMask(upperMask);
        upper.setMaskEnabled(true);

        doc.addLayer(0, lower);
        doc.addLayer(1, upper);
        PixelImage beforeComposite = compositor.compositeFull(doc);

        RasterLayer merged = Compositor.mergeDown(lower, upper);
        assertEquals(lower.id(), merged.id());
        assertEquals("Lower", merged.name());
        assertTrue(merged.visible());
        assertFalse(merged.locked());
        assertEquals(1.0, merged.opacity());
        assertEquals(BlendMode.NORMAL, merged.blendMode());
        assertFalse(merged.clipped());
        assertNull(merged.mask());
        assertTrue(merged.maskEnabled());
        assertEquals(new Rect(1, 1, 7, 6), merged.bounds());

        // Disjoint area inside merged bounds (e.g., upper's bottom-right where lower wasn't, lower's top-left)
        assertEquals(0, merged.pixels().data()[0]); // masked to 0 at doc(1,1)

        Document afterDoc = new Document(10, 8);
        afterDoc.addLayer(0, merged);
        PixelImage afterComposite = compositor.compositeFull(afterDoc);

        assertPixelsWithinTolerance(beforeComposite, afterComposite, 1);

        // Merging two layers clipped to a base preserves lower.clipped() == true and matches composite
        Document clipBaseDoc = new Document(10, 8);
        RasterLayer clipBase = solidLayer("ClipBase", 10, 8, 0, 0, 0xFFFFFFFF);
        RasterLayer clippedLower = solidLayer("ClippedLower", 4, 4, 1, 1, 0xFFFF0000);
        clippedLower.setClipped(true);
        RasterLayer clippedUpper = solidLayer("ClippedUpper", 4, 4, 2, 2, 0x800000FF);
        clippedUpper.setClipped(true);
        clipBaseDoc.addLayer(0, clipBase);
        clipBaseDoc.addLayer(1, clippedLower);
        clipBaseDoc.addLayer(2, clippedUpper);
        PixelImage beforeClipMerge = compositor.compositeFull(clipBaseDoc);

        RasterLayer mergedClipped = Compositor.mergeDown(clippedLower, clippedUpper);
        assertTrue(mergedClipped.clipped());
        Document afterClipMergeDoc = new Document(10, 8);
        afterClipMergeDoc.addLayer(0, clipBase);
        afterClipMergeDoc.addLayer(1, mergedClipped);
        assertPixelsWithinTolerance(beforeClipMerge, compositor.compositeFull(afterClipMergeDoc), 1);
    }

    @Test
    void mergeDownClipsPixelsOutsideMaskBoundsAndValidatesArguments() {
        // Layer at (-2, -2) size 4x4, mask size 2x2 (doc space 0..1, 0..1)
        RasterLayer lower = solidLayer("L", 4, 4, -2, -2, 0xFFFF0000);
        lower.setMask(Mask.filled(2, 2, 255));
        lower.setMaskEnabled(true);
        RasterLayer upper = solidLayer("U", 2, 2, 1, 1, 0xFF0000FF);

        RasterLayer merged = Compositor.mergeDown(lower, upper);
        assertEquals(new Rect(-2, -2, 5, 5), merged.bounds());
        // At doc(-2, -2) -> target(0, 0): outside lower's 2x2 mask -> transparent
        assertEquals(0, merged.pixels().data()[0]);
        // At doc(0, 0) -> target(2, 2): inside lower's 2x2 mask -> opaque red
        assertEquals(0xFFFF0000, merged.pixels().data()[2 * 5 + 2]);
        // At doc(1, 1) -> target(3, 3): inside both lower's mask and upper -> opaque blue
        assertEquals(0xFF0000FF, merged.pixels().data()[3 * 5 + 3]);

        assertThrows(NullPointerException.class, () -> Compositor.mergeDown(null, upper));
        assertThrows(NullPointerException.class, () -> Compositor.mergeDown(lower, null));
        assertThrows(NullPointerException.class, () -> compositor.composite(null, Rect.EMPTY, new PixelImage(1, 1)));
        assertThrows(NullPointerException.class, () -> compositor.composite(new Document(1, 1), Rect.EMPTY, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> compositor.composite(new Document(2, 2), null, new PixelImage(2, 3)));
    }

    @Test
    void mergeDownHandlesHiddenLayersOneByOneAndParallelSizes() {
        // Hidden lower + visible upper preserves visible composite
        Document doc = new Document(2, 2);
        RasterLayer hiddenLower = solidLayer("L", 2, 2, 0, 0, 0xFFFF0000);
        hiddenLower.setVisible(false);
        RasterLayer visibleUpper = solidLayer("U", 2, 2, 0, 0, 0x8000FF00);
        doc.addLayer(0, hiddenLower);
        doc.addLayer(1, visibleUpper);

        PixelImage expected = compositor.compositeFull(doc);
        RasterLayer merged = Compositor.mergeDown(hiddenLower, visibleUpper);
        Document mergedDoc = new Document(2, 2);
        mergedDoc.addLayer(0, merged);
        assertArrayEquals(expected.data(), compositor.compositeFull(mergedDoc).data());

        // Both hidden -> transparent 1x1
        RasterLayer oneA = solidLayer("A", 1, 1, 0, 0, 0xFFFF0000);
        oneA.setVisible(false);
        RasterLayer oneB = solidLayer("B", 1, 1, 0, 0, 0xFF00FF00);
        oneB.setVisible(false);
        RasterLayer mergedEmpty = Compositor.mergeDown(oneA, oneB);
        assertEquals(new Rect(0, 0, 1, 1), mergedEmpty.bounds());
        assertArrayEquals(new int[] {0}, mergedEmpty.pixels().data());

        // Large mergeDown (> 4096 pixels, height >= 16) exercises parallel row loop
        RasterLayer bigLower = solidLayer("BigL", 100, 60, 0, 0, 0xFF406080);
        RasterLayer bigUpper = solidLayer("BigU", 100, 60, 10, 5, 0x80C04020);
        bigUpper.setBlendMode(BlendMode.OVERLAY);
        RasterLayer bigMerged = Compositor.mergeDown(bigLower, bigUpper);
        assertEquals(new Rect(0, 0, 110, 65), bigMerged.bounds());
        assertEquals(0xFF406080, bigMerged.pixels().data()[0]);
        int expectedOverlap = Blend.blendOver(0xFF406080, 0x80C04020, BlendMode.OVERLAY, 1.0);
        assertEquals(expectedOverlap, bigMerged.pixels().data()[5 * 110 + 10]);
    }

    @Test
    void mergeDownPreservesThreeLayerNonNormalCompositesWhenEitherLayerIsEmpty() {
        // Case A: Layer 0 red, Layer 1 Multiply white, Layer 2 empty Normal -> merge 2 into 1 keeps Multiply
        Document docA = new Document(2, 2);
        RasterLayer base = solidLayer("Base", 2, 2, 0, 0, 0xFFFF0000);
        RasterLayer midWhiteMul = solidLayer("Mid", 2, 2, 0, 0, 0xFFFFFFFF);
        midWhiteMul.setBlendMode(BlendMode.MULTIPLY);
        RasterLayer topEmpty = solidLayer("TopEmpty", 2, 2, 0, 0, 0x00000000);
        docA.addLayer(0, base);
        docA.addLayer(1, midWhiteMul);
        docA.addLayer(2, topEmpty);

        PixelImage beforeA = compositor.compositeFull(docA);
        RasterLayer mergedA = Compositor.mergeDown(midWhiteMul, topEmpty);
        Document afterDocA = new Document(2, 2);
        afterDocA.addLayer(0, base);
        afterDocA.addLayer(1, mergedA);
        assertEquals(BlendMode.MULTIPLY, mergedA.blendMode());
        assertPixelsWithinTolerance(beforeA, compositor.compositeFull(afterDocA), 0);

        // Case B: Layer 0 red, Layer 1 empty Normal, Layer 2 Multiply blue -> merge 2 into 1 keeps Multiply blue
        Document docB = new Document(2, 2);
        RasterLayer midEmpty = solidLayer("MidEmpty", 2, 2, 0, 0, 0x00000000);
        RasterLayer topBlueMul = solidLayer("TopBlue", 2, 2, 0, 0, 0xFF0000FF);
        topBlueMul.setBlendMode(BlendMode.MULTIPLY);
        docB.addLayer(0, base);
        docB.addLayer(1, midEmpty);
        docB.addLayer(2, topBlueMul);

        PixelImage beforeB = compositor.compositeFull(docB);
        RasterLayer mergedB = Compositor.mergeDown(midEmpty, topBlueMul);
        Document afterDocB = new Document(2, 2);
        afterDocB.addLayer(0, base);
        afterDocB.addLayer(1, mergedB);
        assertEquals(BlendMode.MULTIPLY, mergedB.blendMode());
        assertPixelsWithinTolerance(beforeB, compositor.compositeFull(afterDocB), 0);
    }

    @Test
    void samplePixelMatchesFullCompositeAtEveryCoordinate() {
        Document doc = new Document(4, 3);
        RasterLayer bottom = solidLayer("Bottom", 4, 3, 0, 0, 0xFF336699);
        RasterLayer top = solidLayer("Top", 2, 2, 1, 1, 0x80CC4422);
        top.setBlendMode(BlendMode.SCREEN);
        top.setOpacity(0.75);
        doc.addLayer(0, bottom);
        doc.addLayer(1, top);

        PixelImage full = compositor.compositeFull(doc);
        for (int y = 0; y < doc.height(); y++) {
            for (int x = 0; x < doc.width(); x++) {
                assertEquals(full.data()[y * doc.width() + x], compositor.samplePixel(doc, x, y));
            }
        }
        assertEquals(0, compositor.samplePixel(doc, -1, 0));
        assertEquals(0, compositor.samplePixel(doc, 4, 0));
    }

    @Test
    void layerMasksWorkAcrossRasterAdjustmentAndGroupAndIgnoreWhenDisabled() {
        // 1. AdjustmentLayer with soft mask smaller than document + enable/disable toggle
        Document adjDoc = new Document(4, 1);
        RasterLayer base = solidLayer("Base", 4, 1, 0, 0, 0xFF4080C0);
        InvertFilter invertFilter = new InvertFilter();
        AdjustmentLayer invertLayer = new AdjustmentLayer(
                "Invert", invertFilter.createAdjustment(invertFilter.defaults()), Map.of());
        Mask adjMask = new Mask(3, 1); // x=3 is outside mask bounds -> coverage 0
        adjMask.set(0, 0, 0);
        adjMask.set(1, 0, 128);
        adjMask.set(2, 0, 255);
        invertLayer.setMask(adjMask);
        invertLayer.setMaskEnabled(true);
        adjDoc.addLayer(0, base);
        adjDoc.addLayer(1, invertLayer);

        PixelImage maskedAdj = compositor.compositeFull(adjDoc);
        assertArrayEquals(
                new int[] {0xFF4080C0, 0xFF807F7F, 0xFFBF7F3F, 0xFF4080C0},
                maskedAdj.data());

        invertLayer.setMaskEnabled(false);
        assertArrayEquals(
                new int[] {0xFFBF7F3F, 0xFFBF7F3F, 0xFFBF7F3F, 0xFFBF7F3F},
                compositor.compositeFull(adjDoc).data());

        // 2. GroupLayer with soft mask, partial opacity, and Multiply blend mode
        Document grpDoc = new Document(3, 1);
        RasterLayer whiteBg = solidLayer("White", 3, 1, 0, 0, 0xFFFFFFFF);
        RasterLayer grpChild = solidLayer("Child", 3, 1, 0, 0, 0xFF8040C0);
        GroupLayer group = new GroupLayer("Group", List.of(grpChild));
        group.setOpacity(0.5);
        group.setBlendMode(BlendMode.MULTIPLY);
        Mask grpMask = new Mask(3, 1);
        grpMask.set(0, 0, 0);
        grpMask.set(1, 0, 128);
        grpMask.set(2, 0, 255);
        group.setMask(grpMask);
        group.setMaskEnabled(true);
        grpDoc.addLayer(0, whiteBg);
        grpDoc.addLayer(1, group);

        PixelImage maskedGroup = compositor.compositeFull(grpDoc);
        assertEquals(0xFFFFFFFF, maskedGroup.data()[0]);
        assertEquals(
                Blend.blendOver(0xFFFFFFFF, 0xFF8040C0, BlendMode.MULTIPLY, 0.5, 128),
                maskedGroup.data()[1]);
        assertEquals(0xFFC0A0E0, maskedGroup.data()[2]);

        group.setMaskEnabled(false);
        PixelImage unmaskedGroup = compositor.compositeFull(grpDoc);
        assertArrayEquals(new int[] {0xFFC0A0E0, 0xFFC0A0E0, 0xFFC0A0E0}, unmaskedGroup.data());
    }

    @Test
    void adjustmentLayersAreNonDestructivePreserveAlphaAndSupportOpacityBlendModesAndUndo() {
        Document doc = new Document(4, 1);
        PixelImage basePixels = new PixelImage(4, 1);
        int[] initialPixels = {0x00123456, 0x80FF8040, 0xFF2060A0, 0x40FFFFFF};
        System.arraycopy(initialPixels, 0, basePixels.data(), 0, 4);
        RasterLayer base = new RasterLayer("Base", basePixels, 0, 0);

        InvertFilter invertFilter = new InvertFilter();
        Adjustment invertAdj = invertFilter.createAdjustment(invertFilter.defaults());
        AdjustmentLayer adjLayer = new AdjustmentLayer("Invert", invertAdj, Map.of());
        doc.addLayer(0, base);
        doc.addLayer(1, adjLayer);

        // Transparent stays 0; semi-transparent preserves alpha; source raster untouched
        PixelImage fullInvert = compositor.compositeFull(doc);
        assertArrayEquals(initialPixels, base.pixels().data());
        assertArrayEquals(
                new int[] {0, 0x80007FBF, 0xFFDF9F5F, 0x40000000},
                fullInvert.data());

        // Opacity 0.5 mixes straight RGB while preserving exact alpha
        adjLayer.setOpacity(0.5);
        PixelImage halfInvert = compositor.compositeFull(doc);
        assertEquals(0, halfInvert.data()[0]);
        assertEquals(0x80808080, halfInvert.data()[1]);
        assertEquals(0x40808080, halfInvert.data()[3]);

        // Non-Normal blend mode (Multiply) on AdjustmentLayer
        adjLayer.setOpacity(1.0);
        adjLayer.setBlendMode(BlendMode.MULTIPLY);
        PixelImage mulInvert = compositor.compositeFull(doc);
        assertEquals(0, mulInvert.data()[0]);
        assertEquals(0xFF1C3C3C, mulInvert.data()[2]);
        assertEquals(0x40000000, mulInvert.data()[3]);

        // BrightnessContrast and Curves adjustment layers + History undo/redo
        BrightnessContrastFilter bcFilter = new BrightnessContrastFilter();
        BrightnessContrastFilter.Params bcParams = new BrightnessContrastFilter.Params(0.2, 0.4);
        Adjustment bcAdj = bcFilter.createAdjustment(bcParams);

        CurvesFilter curvesFilter = new CurvesFilter();
        CurvesParams curvesParams = CurvesParams.defaults().withChannel(
                com.photonest.filter.adjust.LevelsParams.CurveChannel.RGB,
                List.of(
                        new CurvesParams.ControlPoint(0, 0),
                        new CurvesParams.ControlPoint(64, 32),
                        new CurvesParams.ControlPoint(192, 224),
                        new CurvesParams.ControlPoint(255, 255)));
        Adjustment curvesAdj = curvesFilter.createAdjustment(curvesParams);

        adjLayer.setBlendMode(BlendMode.NORMAL);
        History history = new History(doc);
        history.execute(LayerPropertyEdit.adjustment(
                adjLayer.id(),
                invertAdj,
                Map.of(),
                bcAdj,
                bcFilter.codec().toMap(bcParams)));
        PixelImage bcComposite = compositor.compositeFull(doc);
        assertEquals(0, bcComposite.data()[0]);
        assertEquals(bcAdj.applyPixel(0x80FF8040), bcComposite.data()[1]);
        assertEquals(bcAdj.applyPixel(0xFF2060A0), bcComposite.data()[2]);
        assertArrayEquals(initialPixels, base.pixels().data());

        history.execute(LayerPropertyEdit.adjustment(
                adjLayer.id(),
                bcAdj,
                bcFilter.codec().toMap(bcParams),
                curvesAdj,
                curvesFilter.codec().toMap(curvesParams)));
        PixelImage curvesComposite = compositor.compositeFull(doc);
        assertEquals(0, curvesComposite.data()[0]);
        assertEquals(curvesAdj.applyPixel(0x80FF8040), curvesComposite.data()[1]);
        assertEquals(curvesAdj.applyPixel(0xFF2060A0), curvesComposite.data()[2]);

        Mask softMask = new Mask(4, 1);
        softMask.set(0, 0, 255);
        softMask.set(1, 0, 0);
        softMask.set(2, 0, 255);
        softMask.set(3, 0, 128);
        history.execute(MaskEdit.attach(adjLayer.id(), null, true, softMask));
        PixelImage maskedCurves = compositor.compositeFull(doc);
        assertEquals(0x80FF8040, maskedCurves.data()[1]); // masked out -> unchanged!
        assertEquals(curvesAdj.applyPixel(0xFF2060A0), maskedCurves.data()[2]);

        history.undo();
        assertArrayEquals(curvesComposite.data(), compositor.compositeFull(doc).data());
        history.undo();
        assertArrayEquals(bcComposite.data(), compositor.compositeFull(doc).data());
        history.undo();
        assertArrayEquals(fullInvert.data(), compositor.compositeFull(doc).data());
        assertArrayEquals(initialPixels, base.pixels().data());
    }

    @Test
    void groupLayersIsolateChildrenOpacityVisibilityAndAdjustments() {
        // 1. Group opacity isolates children: Red under opaque Green inside 0.5-opacity group over Blue
        Document doc = new Document(2, 1);
        RasterLayer blueBg = solidLayer("Blue", 2, 1, 0, 0, 0xFF0000FF);
        RasterLayer groupRed = solidLayer("Red", 2, 1, 0, 0, 0xFFFF0000);
        RasterLayer groupGreen = solidLayer("Green", 2, 1, 0, 0, 0xFF00FF00);
        GroupLayer group = new GroupLayer("G", List.of(groupRed, groupGreen));
        group.setOpacity(0.5);
        doc.addLayer(0, blueBg);
        doc.addLayer(1, group);

        // Inside group -> 0xFF00FF00; blended at 0.5 over Blue -> 0xFF008080 (NO Red bleed!)
        assertArrayEquals(new int[] {0xFF008080, 0xFF008080}, compositor.compositeFull(doc).data());

        // Hidden group hides all visible children
        group.setVisible(false);
        assertArrayEquals(new int[] {0xFF0000FF, 0xFF0000FF}, compositor.compositeFull(doc).data());

        // Zero-opacity group hides all visible children
        group.setVisible(true);
        group.setOpacity(0.0);
        assertArrayEquals(new int[] {0xFF0000FF, 0xFF0000FF}, compositor.compositeFull(doc).data());

        // 2. AdjustmentLayer inside GroupLayer operates ONLY on group buffer, NOT below group
        Document isolatedDoc = new Document(2, 1);
        RasterLayer bottomRed = solidLayer("BottomRed", 2, 1, 0, 0, 0xFFFF0000);
        PixelImage partialImg = new PixelImage(2, 1);
        partialImg.data()[0] = 0x8000FF00; // 50% green on left
        partialImg.data()[1] = 0x00000000; // transparent on right
        RasterLayer childRaster = new RasterLayer("Child", partialImg, 0, 0);
        InvertFilter invert = new InvertFilter();
        AdjustmentLayer groupInvert = new AdjustmentLayer(
                "GroupInvert", invert.createAdjustment(invert.defaults()), Map.of());
        GroupLayer adjGroup = new GroupLayer("AdjGroup", List.of(childRaster, groupInvert));
        isolatedDoc.addLayer(0, bottomRed);
        isolatedDoc.addLayer(1, adjGroup);

        PixelImage isolatedOut = compositor.compositeFull(isolatedDoc);
        assertEquals(
                Blend.blendOver(0xFFFF0000, 0x80FF00FF, BlendMode.NORMAL, 1.0),
                isolatedOut.data()[0]);
        assertEquals(0xFFFF0000, isolatedOut.data()[1]); // right pixel untouched by group's Invert!

        // 3. Nested groups with Multiply + Screen + masks
        Document nestedDoc = new Document(1, 1);
        RasterLayer white = solidLayer("W", 1, 1, 0, 0, 0xFFFFFFFF);
        RasterLayer innerChild = solidLayer("InnerChild", 1, 1, 0, 0, 0xFF804020);
        GroupLayer inner = new GroupLayer("Inner", List.of(innerChild));
        inner.setOpacity(0.5);
        GroupLayer outer = new GroupLayer("Outer", List.of(inner));
        outer.setBlendMode(BlendMode.MULTIPLY);
        outer.setOpacity(0.8);
        nestedDoc.addLayer(0, white);
        nestedDoc.addLayer(1, outer);

        int expectedInner = Blend.blendOver(0, 0xFF804020, BlendMode.NORMAL, 0.5);
        int expectedOuter = Blend.blendOver(0xFFFFFFFF, expectedInner, BlendMode.MULTIPLY, 0.8);
        assertEquals(expectedOuter, compositor.compositeFull(nestedDoc).data()[0]);
    }

    @Test
    void clippingMasksFollowL08RulesAcrossPartialAlphaMultiLayerGroupsAndAdjustments() {
        // 1. Hand-calculated partial-alpha Red base + opaque Blue clipped over White
        Document clipDoc = new Document(3, 1);
        RasterLayer white = solidLayer("White", 3, 1, 0, 0, 0xFFFFFFFF);
        PixelImage baseImg = new PixelImage(3, 1);
        baseImg.data()[0] = 0x7FFF0000; // 127/255 alpha Red -> 50% Blue over White = 0xFF8080FF
        baseImg.data()[1] = 0x80FF0000; // 128/255 alpha Red -> 0xFF7F7FFF
        baseImg.data()[2] = 0x00FF0000; // transparent -> clipped Blue must not appear
        RasterLayer base = new RasterLayer("Base", baseImg, 0, 0);
        RasterLayer clippedBlue = solidLayer("ClippedBlue", 3, 1, 0, 0, 0xFF0000FF);
        clippedBlue.setClipped(true);
        clipDoc.addLayer(0, white);
        clipDoc.addLayer(1, base);
        clipDoc.addLayer(2, clippedBlue);

        assertArrayEquals(
                new int[] {0xFF8080FF, 0xFF7F7FFF, 0xFFFFFFFF},
                compositor.compositeFull(clipDoc).data());

        // Hidden base hides all clipped layers
        base.setVisible(false);
        assertArrayEquals(
                new int[] {0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF},
                compositor.compositeFull(clipDoc).data());
        base.setVisible(true);
        base.setOpacity(0.0);
        assertArrayEquals(
                new int[] {0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF},
                compositor.compositeFull(clipDoc).data());
        base.setOpacity(1.0);

        // 2. Multi-layer clipping (including hidden middle clipped layer + clipped AdjustmentLayer)
        Document multiDoc = new Document(3, 1);
        RasterLayer bgGreen = solidLayer("GreenBG", 3, 1, 0, 0, 0xFF00FF00);
        PixelImage shapeImg = new PixelImage(2, 1);
        shapeImg.data()[0] = 0xFFFFFFFF; // inside base at x=0
        shapeImg.data()[1] = 0x80FFFFFF; // half-alpha base at x=1; x=2 outside base
        RasterLayer shapeBase = new RasterLayer("Shape", shapeImg, 0, 0);
        shapeBase.setBlendMode(BlendMode.NORMAL);

        RasterLayer c1Red = solidLayer("C1", 3, 1, 0, 0, 0xFFFF0000);
        c1Red.setClipped(true);
        RasterLayer c2Hidden = solidLayer("C2Hidden", 3, 1, 0, 0, 0xFF000000);
        c2Hidden.setClipped(true);
        c2Hidden.setVisible(false);
        InvertFilter invert = new InvertFilter();
        AdjustmentLayer c3Invert = new AdjustmentLayer(
                "C3Invert", invert.createAdjustment(invert.defaults()), Map.of());
        c3Invert.setClipped(true);

        multiDoc.addLayer(0, bgGreen);
        multiDoc.addLayer(1, shapeBase);
        multiDoc.addLayer(2, c1Red);
        multiDoc.addLayer(3, c2Hidden);
        multiDoc.addLayer(4, c3Invert);

        PixelImage multiOut = compositor.compositeFull(multiDoc);
        // Inside base: Red inverted to Cyan (0xFF00FFFF); at x=1 alpha is 0x80 blended over Green
        assertEquals(0xFF00FFFF, multiOut.data()[0]);
        assertEquals(
                Blend.blendOver(0xFF00FF00, 0x8000FFFF, BlendMode.NORMAL, 1.0),
                multiOut.data()[1]);
        assertEquals(0xFF00FF00, multiOut.data()[2]); // outside base -> NOT inverted!

        // 3. Orphaned leading clipped layers at top-level and inside GroupLayer contribute 0
        Document orphanDoc = new Document(2, 1);
        RasterLayer orphanTop = solidLayer("OrphanTop", 2, 1, 0, 0, 0xFFFF0000);
        orphanTop.setClipped(true);
        RasterLayer orphanChild = solidLayer("OrphanChild", 2, 1, 0, 0, 0xFF00FF00);
        orphanChild.setClipped(true);
        GroupLayer orphanGroup = new GroupLayer("OrphanGroup", List.of(orphanChild));
        orphanDoc.addLayer(0, orphanTop);
        orphanDoc.addLayer(1, orphanGroup);
        assertArrayEquals(new int[] {0, 0}, compositor.compositeFull(orphanDoc).data());

        // 4. GroupLayer as clipping base + GroupLayer as clipped layer
        Document groupClipDoc = new Document(2, 1);
        RasterLayer whiteBg = solidLayer("W", 2, 1, 0, 0, 0xFFFFFFFF);
        RasterLayer baseChild = solidLayer("BaseChild", 1, 1, 0, 0, 0xFF808080); // covers x=0 only
        GroupLayer baseGroup = new GroupLayer("BaseGroup", List.of(baseChild));
        baseGroup.setOpacity(0.5);
        baseGroup.setBlendMode(BlendMode.MULTIPLY);

        RasterLayer clippedGrpChild = solidLayer("ClippedGrpChild", 2, 1, 0, 0, 0xFF00FF00);
        GroupLayer clippedGroup = new GroupLayer("ClippedGroup", List.of(clippedGrpChild));
        clippedGroup.setClipped(true);

        groupClipDoc.addLayer(0, whiteBg);
        groupClipDoc.addLayer(1, baseGroup);
        groupClipDoc.addLayer(2, clippedGroup);

        PixelImage groupClipOut = compositor.compositeFull(groupClipDoc);
        // At x=0: baseGroup alpha = 128, clippedGroup turns RGB to Green -> 0x8000FF00 multiplied over White
        assertEquals(
                Blend.blendOver(0xFFFFFFFF, 0x8000FF00, BlendMode.MULTIPLY, 1.0),
                groupClipOut.data()[0]);
        assertEquals(0xFFFFFFFF, groupClipOut.data()[1]); // x=1 outside baseGroup -> untouched!

        // 5. AdjustmentLayer as clipping base applies itself, clipped layers contribute 0
        Document adjBaseDoc = new Document(2, 1);
        adjBaseDoc.addLayer(0, solidLayer("W", 2, 1, 0, 0, 0xFFFFFFFF));
        AdjustmentLayer adjBase = new AdjustmentLayer(
                "AdjBase", invert.createAdjustment(invert.defaults()), Map.of());
        RasterLayer clippedToAdj = solidLayer("ClippedToAdj", 2, 1, 0, 0, 0xFFFF0000);
        clippedToAdj.setClipped(true);
        adjBaseDoc.addLayer(1, adjBase);
        adjBaseDoc.addLayer(2, clippedToAdj);
        assertArrayEquals(new int[] {0xFF000000, 0xFF000000}, compositor.compositeFull(adjBaseDoc).data());

        // 6. mergeDown with upper clipped to lower (including mask, opacity, blend mode, and empty lower)
        Document mergeClipDoc = new Document(4, 3);
        RasterLayer mergeBg = solidLayer("BG", 4, 3, 0, 0, 0xFFEEEEEE);
        RasterLayer mLower = solidLayer("Lower", 2, 2, 1, 1, 0xCCFF8040);
        mLower.setOpacity(0.6);
        Mask mLowerMask = Mask.filled(4, 3, 200);
        mLowerMask.set(1, 1, 0);
        mLower.setMask(mLowerMask);
        mLower.setMaskEnabled(true);
        RasterLayer mUpper = solidLayer("Upper", 4, 3, 0, 0, 0xFF4080CC);
        mUpper.setBlendMode(BlendMode.MULTIPLY);
        mUpper.setOpacity(0.75);
        mUpper.setClipped(true);
        mergeClipDoc.addLayer(0, mergeBg);
        mergeClipDoc.addLayer(1, mLower);
        mergeClipDoc.addLayer(2, mUpper);
        PixelImage beforeMerge = compositor.compositeFull(mergeClipDoc);

        RasterLayer mergedClippedUpper = Compositor.mergeDown(mLower, mUpper);
        assertFalse(mergedClippedUpper.clipped());
        assertEquals(new Rect(1, 1, 2, 2), mergedClippedUpper.bounds());
        assertEquals(0, mergedClippedUpper.pixels().data()[0]); // masked out at doc(1,1)
        Document afterMergeDoc = new Document(4, 3);
        afterMergeDoc.addLayer(0, mergeBg);
        afterMergeDoc.addLayer(1, mergedClippedUpper);
        assertPixelsWithinTolerance(beforeMerge, compositor.compositeFull(afterMergeDoc), 1);

        // Transparent/empty lower with clipped upper produces transparent 1x1 (does not leak upper)
        RasterLayer emptyBase = solidLayer("EmptyBase", 4, 3, 0, 0, 0x00000000);
        RasterLayer clippedOverEmpty = solidLayer("ClippedOverEmpty", 4, 3, 0, 0, 0xFF0000FF);
        clippedOverEmpty.setClipped(true);
        RasterLayer mergedOverEmpty = Compositor.mergeDown(emptyBase, clippedOverEmpty);
        assertEquals(new Rect(0, 0, 1, 1), mergedOverEmpty.bounds());
        assertArrayEquals(new int[] {0}, mergedOverEmpty.pixels().data());
    }

    @Test
    void complexPhase5DocumentMatchesDirtyRectsParallelAndSamplePixel() {
        int width = 128;
        int height = 96;
        Document doc = new Document(width, height);

        // Background raster
        PixelImage bgImg = new PixelImage(width, height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                bgImg.data()[y * width + x] =
                        ((190 + (x + y) % 65) << 24)
                                | (((x * 3) & 0xFF) << 16)
                                | (((y * 5) & 0xFF) << 8)
                                | ((x ^ y) & 0xFF);
            }
        }
        doc.addLayer(0, new RasterLayer("BG", bgImg, 0, 0));

        // Nested GroupLayer with mask, Multiply, internal clipping chain, and AdjustmentLayer
        RasterLayer innerBase = solidLayer("InnerBase", 64, 48, 20, 16, 0xCCDD8844);
        RasterLayer innerClipped = solidLayer("InnerClipped", 80, 60, 10, 10, 0xAA3366CC);
        innerClipped.setClipped(true);
        innerClipped.setBlendMode(BlendMode.OVERLAY);
        InvertFilter invertFilter = new InvertFilter();
        AdjustmentLayer innerAdj = new AdjustmentLayer(
                "InnerInvert", invertFilter.createAdjustment(invertFilter.defaults()), Map.of());
        innerAdj.setClipped(true);
        innerAdj.setOpacity(0.6);

        RasterLayer orphanChild = solidLayer("Orphan", 40, 40, 0, 0, 0xFFFF0000);
        orphanChild.setClipped(true);
        GroupLayer innerGroup = new GroupLayer(
                "Inner", List.of(orphanChild, innerBase, innerClipped, innerAdj));
        innerGroup.setOpacity(0.8);

        GroupLayer outerGroup = new GroupLayer("Outer", List.of(innerGroup));
        outerGroup.setBlendMode(BlendMode.MULTIPLY);
        outerGroup.setOpacity(0.85);
        Mask outerMask = new Mask(width, height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                outerMask.set(x, y, (x * 7 + y * 11) & 0xFF);
            }
        }
        outerGroup.setMask(outerMask);
        outerGroup.setMaskEnabled(true);
        doc.addLayer(1, outerGroup);

        // Top-level clipping chain with GroupLayer base + clipped GroupLayer + clipped AdjustmentLayer
        RasterLayer clipBaseChild = solidLayer("ClipBaseChild", 50, 40, 50, 30, 0xE044BB88);
        GroupLayer clipBaseGroup = new GroupLayer("ClipBaseGroup", List.of(clipBaseChild));
        clipBaseGroup.setBlendMode(BlendMode.SCREEN);
        clipBaseGroup.setOpacity(0.75);

        RasterLayer cgChild = solidLayer("CGChild", 70, 50, 40, 20, 0xFFAA2299);
        GroupLayer clippedGroup = new GroupLayer("ClippedGroup", List.of(cgChild));
        clippedGroup.setClipped(true);
        clippedGroup.setOpacity(0.65);

        BrightnessContrastFilter bcFilter = new BrightnessContrastFilter();
        AdjustmentLayer clippedBc = new AdjustmentLayer(
                "ClippedBC",
                bcFilter.createAdjustment(new BrightnessContrastFilter.Params(0.15, 0.3)),
                Map.of());
        clippedBc.setClipped(true);

        doc.addLayer(2, clipBaseGroup);
        doc.addLayer(3, clippedGroup);
        doc.addLayer(4, clippedBc);

        // Top-level masked Curves AdjustmentLayer
        CurvesFilter curvesFilter = new CurvesFilter();
        CurvesParams curvesParams = CurvesParams.defaults().withChannel(
                com.photonest.filter.adjust.LevelsParams.CurveChannel.RGB,
                List.of(
                        new CurvesParams.ControlPoint(0, 0),
                        new CurvesParams.ControlPoint(128, 160),
                        new CurvesParams.ControlPoint(255, 255)));
        AdjustmentLayer topCurves = new AdjustmentLayer(
                "TopCurves", curvesFilter.createAdjustment(curvesParams), Map.of());
        Mask curvesMask = new Mask(width, height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                curvesMask.set(x, y, (x * 13 + y * 3) & 0xFF);
            }
        }
        topCurves.setMask(curvesMask);
        topCurves.setMaskEnabled(true);
        topCurves.setBlendMode(BlendMode.SOFT_LIGHT);
        topCurves.setOpacity(0.7);
        doc.addLayer(5, topCurves);

        // Hidden base with visible clipped layer must contribute nothing
        RasterLayer hiddenBase = solidLayer("HiddenBase", width, height, 0, 0, 0xFFFF0000);
        hiddenBase.setVisible(false);
        RasterLayer clippedToHidden = solidLayer("ClippedToHidden", width, height, 0, 0, 0xFF00FF00);
        clippedToHidden.setClipped(true);
        doc.addLayer(6, hiddenBase);
        doc.addLayer(7, clippedToHidden);

        PixelImage full = compositor.compositeFull(doc);

        // Partitioned 17x19 dirty tiles must match parallel full composite pixel-for-pixel
        PixelImage tiled = new PixelImage(width, height);
        Arrays.fill(tiled.data(), 0x13572468);
        for (int ty = -5; ty < height + 4; ty += 19) {
            for (int tx = -3; tx < width + 6; tx += 17) {
                compositor.composite(doc, new Rect(tx, ty, 17, 19), tiled);
            }
        }
        assertArrayEquals(full.data(), tiled.data());

        // Single small sequential dirty rect must match full inside and keep sentinel outside
        PixelImage isolated = new PixelImage(width, height);
        int sentinel = 0xCAFEBABE;
        Arrays.fill(isolated.data(), sentinel);
        Rect smallDirty = new Rect(37, 29, 13, 11);
        compositor.composite(doc, smallDirty, isolated);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int idx = y * width + x;
                if (smallDirty.contains(x, y)) {
                    assertEquals(full.data()[idx], isolated.data()[idx]);
                } else {
                    assertEquals(sentinel, isolated.data()[idx]);
                }
            }
        }

        // samplePixel matches full composite across strided coordinates and outside bounds
        for (int y = 0; y < height; y += 7) {
            for (int x = 0; x < width; x += 9) {
                assertEquals(full.data()[y * width + x], compositor.samplePixel(doc, x, y));
            }
        }
        assertEquals(0, compositor.samplePixel(doc, -1, 10));
        assertEquals(0, compositor.samplePixel(doc, width, 10));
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
