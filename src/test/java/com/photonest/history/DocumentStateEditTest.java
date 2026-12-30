package com.photonest.history;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Adjustment;
import com.photonest.core.AdjustmentLayer;
import com.photonest.core.BlendMode;
import com.photonest.core.CancelToken;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.AffineTransformer;
import com.photonest.engine.Compositor;
import com.photonest.engine.Resampler;
import com.photonest.filter.adjust.BrightnessContrastFilter;
import com.photonest.filter.adjust.InvertFilter;
import com.photonest.selection.SelectionShapes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link SelectionEdit} and {@link DocumentStateEdit} covering crop, image resize,
 * canvas resize, orthogonal rotation/flip cycles, flatten, snapshot isolation, and undo/redo.
 */
class DocumentStateEditTest {

    @Test
    void selectionEditUpdatesSelectionNotifiesListenerAndUndoesRedoes() {
        Document doc = new Document(8, 6);
        List<Document.ChangeKind> kinds = new ArrayList<>();
        doc.addListener((dirty, kind) -> kinds.add(kind));

        Selection rect = SelectionShapes.rectangle(8, 6, new Rect(1, 1, 4, 3), 0.0);
        Selection empty = Selection.empty(8, 6);

        History history = new History(doc);
        history.execute(new SelectionEdit("Select Rect", null, rect));
        assertEquals(rect, doc.selection());
        assertEquals(Document.ChangeKind.SELECTION, kinds.getLast());

        history.execute(new SelectionEdit("Deselect", rect, null));
        assertNull(doc.selection());

        history.execute(new SelectionEdit("Empty Selection", null, empty));
        assertEquals(empty, doc.selection());

        history.undo();
        assertNull(doc.selection());
        history.undo();
        assertEquals(rect, doc.selection());
        history.undo();
        assertNull(doc.selection());
        history.jumpTo(history.size());
        assertEquals(empty, doc.selection());
    }

    @Test
    void cropSlicesLayersMasksAndSelectionAndRestoresExactStateOnUndo() {
        Document doc = new Document(10, 8);
        PixelImage bgImg = patternImage(10, 8);
        Mask bgMask = patternMask(10, 8);
        RasterLayer bg = new RasterLayer("BG", bgImg, 0, 0);
        bg.setMask(bgMask);
        bg.setMaskEnabled(true);

        PixelImage floatingImg = patternImage(4, 4);
        RasterLayer floating = new RasterLayer("Floating", floatingImg, 2, 2);

        PixelImage outsideImg = patternImage(2, 2);
        RasterLayer outside = new RasterLayer("Outside", outsideImg, 8, 6);

        doc.addLayer(0, bg);
        doc.addLayer(1, floating);
        doc.addLayer(2, outside);
        doc.setActiveLayerId(floating.id());
        Selection initialSel = SelectionShapes.rectangle(10, 8, new Rect(2, 1, 4, 3), 0.0);
        doc.setSelection(initialSel);

        int[] expectedBgBefore = bgImg.data().clone();
        int[] expectedFloatingBefore = floatingImg.data().clone();
        byte[] expectedMaskBefore = bgMask.data().clone();

        List<Document.ChangeKind> kinds = new ArrayList<>();
        doc.addListener((dirty, kind) -> kinds.add(kind));

        History history = new History(doc);
        Rect cropRect = new Rect(3, 1, 5, 4); // x: 3..7, y: 1..4
        history.execute(DocumentStateEdit.crop(doc, cropRect));

        assertEquals(5, doc.width());
        assertEquals(4, doc.height());
        assertEquals(floating.id(), doc.activeLayerId());
        assertTrue(kinds.contains(Document.ChangeKind.STRUCTURE));
        assertTrue(kinds.contains(Document.ChangeKind.SELECTION));

        RasterLayer croppedBg = (RasterLayer) doc.layer(0);
        assertEquals(0, croppedBg.offsetX());
        assertEquals(0, croppedBg.offsetY());
        assertArrayEquals(bgImg.copyRegion(cropRect).data(), croppedBg.pixels().data());
        assertEquals(5, croppedBg.mask().width());
        assertEquals(4, croppedBg.mask().height());
        assertEquals(bgMask.get(3, 1), croppedBg.mask().get(0, 0));
        assertEquals(bgMask.get(7, 4), croppedBg.mask().get(4, 3));

        // Floating at (2,2,4,4) intersected with (3,1,5,4) -> (3,2,3,3) -> new offset (0, 1)
        RasterLayer croppedFloating = (RasterLayer) doc.layer(1);
        assertEquals(0, croppedFloating.offsetX());
        assertEquals(1, croppedFloating.offsetY());
        assertEquals(3, croppedFloating.pixels().width());
        assertEquals(3, croppedFloating.pixels().height());
        assertArrayEquals(floatingImg.copyRegion(new Rect(1, 0, 3, 3)).data(), croppedFloating.pixels().data());

        // Outside layer collapsed cleanly to 1x1 transparent
        RasterLayer croppedOutside = (RasterLayer) doc.layer(2);
        assertEquals(1, croppedOutside.pixels().width());
        assertEquals(1, croppedOutside.pixels().height());
        assertEquals(0, croppedOutside.pixels().data()[0]);

        // Selection (2,1,4,3) cropped by (3,1,5,4) -> (0,0,3,3) in 5x4
        assertEquals(new Rect(0, 0, 3, 3), doc.selection().bounds());

        // Mutate cropped pixel after edit to verify snapshot isolation
        croppedBg.pixels().data()[0] = 0xDEADBEEF;

        // Undo restores exact pre-crop state
        history.undo();
        assertEquals(10, doc.width());
        assertEquals(8, doc.height());
        assertEquals(floating.id(), doc.activeLayerId());
        assertEquals(initialSel, doc.selection());
        RasterLayer restoredBg = (RasterLayer) doc.layer(0);
        assertArrayEquals(expectedBgBefore, restoredBg.pixels().data());
        assertArrayEquals(expectedMaskBefore, restoredBg.mask().data());
        RasterLayer restoredFloating = (RasterLayer) doc.layer(1);
        assertEquals(2, restoredFloating.offsetX());
        assertEquals(2, restoredFloating.offsetY());
        assertArrayEquals(expectedFloatingBefore, restoredFloating.pixels().data());

        // Redo restores cropped state (uncorrupted by post-edit mutation)
        history.redo();
        assertEquals(5, doc.width());
        assertEquals(4, doc.height());
        assertArrayEquals(bgImg.copyRegion(cropRect).data(), ((RasterLayer) doc.layer(0)).pixels().data());
    }

    @Test
    void imageResizeSupportsBackgroundComputeCommitAndUndoRedo() {
        Document doc = new Document(4, 4);
        PixelImage bgImg = new PixelImage(4, 4);
        Arrays.fill(bgImg.data(), 0xFF000000);
        // Make 2x2 checkerboard pattern on top-left and solid white on bottom-right
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                bgImg.data()[y * 4 + x] = ((x + y) % 2 == 0) ? 0xFF000000 : 0xFFFFFFFF;
            }
        }
        RasterLayer bg = new RasterLayer("BG", bgImg, 0, 0);
        bg.setMask(Mask.filled(4, 4, 200));

        PixelImage smallImg = new PixelImage(2, 2);
        Arrays.fill(smallImg.data(), 0xFFFF0000);
        RasterLayer small = new RasterLayer("Small", smallImg, 1, 1);

        doc.addLayer(0, bg);
        doc.addLayer(1, small);
        doc.setActiveLayerId(small.id());
        Selection sel = SelectionShapes.rectangle(4, 4, new Rect(0, 0, 2, 2), 0.0);
        doc.setSelection(sel);

        int[] beforeBg = bgImg.data().clone();

        // Simulate TaskRunner flow: compute off snapshot -> commit replaceDocumentState
        Document snapshot = doc.snapshot();
        DocumentStateEdit.TransformedDoc computed = DocumentStateEdit.computeImageResize(
                snapshot, 2, 2, Resampler.Method.AREA_AVERAGE, CancelToken.none());
        History history = new History(doc);
        history.execute(DocumentStateEdit.replaceDocumentState(
                "Image Size",
                doc,
                computed.width(),
                computed.height(),
                computed.layers(),
                computed.activeLayerId(),
                computed.selection()));

        assertEquals(2, doc.width());
        assertEquals(2, doc.height());
        assertEquals(small.id(), doc.activeLayerId());
        for (int p : ((RasterLayer) doc.layer(0)).pixels().data()) {
            assertEquals(0xFF808080, p);
        }
        assertEquals(2, ((RasterLayer) doc.layer(0)).mask().width());
        assertEquals(200, ((RasterLayer) doc.layer(0)).mask().get(0, 0));
        assertEquals(new Rect(0, 0, 1, 1), doc.selection().bounds());

        // Also test upscale 2x2 -> 4x4 via direct resizeImage
        history.execute(DocumentStateEdit.resizeImage(doc, 4, 4, Resampler.Method.BICUBIC, CancelToken.none()));
        assertEquals(4, doc.width());
        assertEquals(4, doc.height());

        history.jumpTo(0);
        assertEquals(4, doc.width());
        assertEquals(4, doc.height());
        assertArrayEquals(beforeBg, ((RasterLayer) doc.layer(0)).pixels().data());
        assertEquals(sel, doc.selection());
        assertEquals(small.id(), doc.activeLayerId());

        CancelToken cancelled = new CancelToken();
        cancelled.cancel();
        assertThrows(
                CancellationException.class,
                () -> DocumentStateEdit.computeImageResize(doc, 8, 8, Resampler.Method.BILINEAR, cancelled));
    }

    @Test
    void canvasResizeHandlesAnchorsFillColorsMasksSelectionAndUndoRedo() {
        // Case 1: bottom layer covers old bounds -> extending with white fill preserves old pixels + fills border
        Document doc = new Document(4, 3);
        PixelImage bgImg = new PixelImage(4, 3);
        Arrays.fill(bgImg.data(), 0xFFFF0000);
        bgImg.data()[0] = 0x00000000; // transparent hole inside old layer must stay transparent
        RasterLayer bg = new RasterLayer("BG", bgImg, 0, 0);
        bg.setMask(Mask.filled(4, 3, 180));

        PixelImage stickerImg = new PixelImage(2, 1);
        Arrays.fill(stickerImg.data(), 0xFF0000FF);
        RasterLayer sticker = new RasterLayer("Sticker", stickerImg, 1, 1);

        doc.addLayer(0, bg);
        doc.addLayer(1, sticker);
        doc.setActiveLayerId(sticker.id());
        Selection sel = SelectionShapes.rectangle(4, 3, new Rect(1, 1, 2, 1), 0.0);
        doc.setSelection(sel);

        History history = new History(doc);

        // Center anchor: expand 4x3 -> 8x5 with anchor (2, 1) and white fill
        history.execute(DocumentStateEdit.resizeCanvas(doc, 8, 5, 2, 1, 0xFFFFFFFF));
        assertEquals(8, doc.width());
        assertEquals(5, doc.height());
        assertEquals(2, doc.layerCount());
        RasterLayer extBg = (RasterLayer) doc.layer(0);
        assertEquals(8, extBg.pixels().width());
        assertEquals(5, extBg.pixels().height());
        assertEquals(0xFFFFFFFF, extBg.pixels().data()[0]); // new border is white
        assertEquals(0x00000000, extBg.pixels().data()[1 * 8 + 2]); // old hole at (2, 1) preserved!
        assertEquals(0xFFFF0000, extBg.pixels().data()[1 * 8 + 3]); // old red pixel shifted to (3, 1)
        assertEquals(0, extBg.mask().get(0, 0));
        assertEquals(180, extBg.mask().get(2, 1));

        RasterLayer extSticker = (RasterLayer) doc.layer(1);
        assertEquals(3, extSticker.offsetX()); // 1 + 2
        assertEquals(2, extSticker.offsetY()); // 1 + 1
        assertEquals(new Rect(3, 2, 2, 1), doc.selection().bounds());

        history.undo();
        assertEquals(4, doc.width());
        assertEquals(3, doc.height());
        assertEquals(1, ((RasterLayer) doc.layer(1)).offsetX());
        assertEquals(sel, doc.selection());

        // Case 2: bottom layer does NOT cover old bounds, custom fill != 0 adds Canvas Fill bottom layer
        Document floatingDoc = new Document(4, 4);
        RasterLayer onlyFloating = new RasterLayer("Float", new PixelImage(2, 2), 1, 1);
        floatingDoc.addLayer(0, onlyFloating);
        floatingDoc.setActiveLayerId(onlyFloating.id());
        History h2 = new History(floatingDoc);
        // Bottom-right anchor (2, 2) expanding 4x4 -> 6x6 with green fill
        h2.execute(DocumentStateEdit.resizeCanvas(floatingDoc, 6, 6, 2, 2, 0xFF00FF00));
        assertEquals(2, floatingDoc.layerCount());
        assertEquals("Canvas Fill", floatingDoc.layer(0).name());
        assertEquals(0xFF00FF00, ((RasterLayer) floatingDoc.layer(0)).pixels().data()[0]);
        assertEquals(3, ((RasterLayer) floatingDoc.layer(1)).offsetX());
        assertEquals(3, ((RasterLayer) floatingDoc.layer(1)).offsetY());
        assertEquals(onlyFloating.id(), floatingDoc.activeLayerId());

        h2.undo();
        assertEquals(1, floatingDoc.layerCount());
        assertEquals(4, floatingDoc.width());
        assertEquals(1, ((RasterLayer) floatingDoc.layer(0)).offsetX());

        // Case 3: transparent fill (0) shifts layers without adding or resizing bottom layer
        h2.execute(DocumentStateEdit.resizeCanvas(floatingDoc, 6, 6, 0, 0, 0)); // top-left anchor
        assertEquals(1, floatingDoc.layerCount());
        assertEquals(1, ((RasterLayer) floatingDoc.layer(0)).offsetX());
    }

    @Test
    void transformOrthoRotate90FourTimesAndFlattenRestoreExactDocumentState() {
        Document doc = new Document(6, 4);
        PixelImage bgImg = patternImage(6, 4);
        RasterLayer bg = new RasterLayer("BG", bgImg, 0, 0);
        bg.setMask(patternMask(6, 4));

        PixelImage topImg = patternImage(3, 2);
        RasterLayer top = new RasterLayer("Top", topImg, 2, 1);
        top.setBlendMode(BlendMode.MULTIPLY);
        top.setOpacity(0.6);

        PixelImage hiddenImg = patternImage(2, 2);
        RasterLayer hidden = new RasterLayer("Hidden", hiddenImg, 0, 0);
        hidden.setVisible(false);

        doc.addLayer(0, bg);
        doc.addLayer(1, top);
        doc.addLayer(2, hidden);
        doc.setActiveLayerId(top.id());
        Selection sel = SelectionShapes.rectangle(6, 4, new Rect(1, 0, 2, 3), 0.0);
        doc.setSelection(sel);

        Compositor compositor = new Compositor();
        PixelImage compositeBefore = compositor.compositeFull(doc);
        int[] bgBefore = bgImg.data().clone();
        int[] topBefore = topImg.data().clone();
        byte[] maskBefore = bg.mask().data().clone();

        History history = new History(doc);
        for (int i = 0; i < 4; i++) {
            history.execute(DocumentStateEdit.transformOrtho(
                    "Rotate 90 CW", doc, AffineTransformer.OrthoTransform.ROTATE_90_CW));
        }

        assertEquals(6, doc.width());
        assertEquals(4, doc.height());
        assertEquals(top.id(), doc.activeLayerId());
        assertEquals(sel, doc.selection());
        assertArrayEquals(bgBefore, ((RasterLayer) doc.layer(0)).pixels().data());
        assertArrayEquals(maskBefore, ((RasterLayer) doc.layer(0)).mask().data());
        assertEquals(2, ((RasterLayer) doc.layer(1)).offsetX());
        assertEquals(1, ((RasterLayer) doc.layer(1)).offsetY());
        assertArrayEquals(topBefore, ((RasterLayer) doc.layer(1)).pixels().data());
        assertArrayEquals(compositeBefore.data(), compositor.compositeFull(doc).data());

        // Flatten Image
        history.execute(DocumentStateEdit.flatten(doc, compositeBefore));
        assertEquals(1, doc.layerCount());
        assertEquals("Background", doc.layer(0).name());
        assertEquals(BlendMode.NORMAL, doc.layer(0).blendMode());
        assertEquals(1.0, doc.layer(0).opacity());
        assertEquals(doc.layer(0).id(), doc.activeLayerId());
        assertEquals(sel, doc.selection());
        assertArrayEquals(compositeBefore.data(), ((RasterLayer) doc.layer(0)).pixels().data());

        // Undo flatten restores all 3 layers, exact IDs, properties, and activeLayerId
        history.undo();
        assertEquals(3, doc.layerCount());
        assertEquals(bg.id(), doc.layer(0).id());
        assertEquals(top.id(), doc.layer(1).id());
        assertEquals(hidden.id(), doc.layer(2).id());
        assertEquals(BlendMode.MULTIPLY, doc.layer(1).blendMode());
        assertEquals(0.6, doc.layer(1).opacity());
        assertEquals(top.id(), doc.activeLayerId());
        assertNotEquals(UUID.randomUUID(), doc.activeLayerId());
        assertArrayEquals(compositeBefore.data(), compositor.compositeFull(doc).data());

        // Undo all rotations back to 0 and redo all back to flattened
        history.jumpTo(0);
        assertEquals(6, doc.width());
        assertArrayEquals(compositeBefore.data(), compositor.compositeFull(doc).data());
        history.jumpTo(history.size());
        assertEquals(1, doc.layerCount());
        assertArrayEquals(compositeBefore.data(), compositor.compositeFull(doc).data());
    }

    @Test
    void recursiveGroupAdjustmentClippedAndMaskTransformsRestoreExactStateOnFourRotationsFlipsCropResizeAndUndo() {
        Document doc = buildRecursiveTreeDocument();
        Compositor compositor = new Compositor();
        PixelImage initialComposite = compositor.compositeFull(doc);
        byte[] topGroupMaskBefore = doc.layer(1).mask().data().clone();
        GroupLayer topGroup = (GroupLayer) doc.layer(1);
        RasterLayer childRaster = (RasterLayer) topGroup.child(0);
        int[] childPixelsBefore = childRaster.pixels().data().clone();
        byte[] childMaskBefore = childRaster.mask().data().clone();
        AdjustmentLayer childClippedAdj = (AdjustmentLayer) topGroup.child(1);
        byte[] adjMaskBefore = childClippedAdj.mask().data().clone();
        GroupLayer nestedGroup = (GroupLayer) topGroup.child(2);
        RasterLayer deepRaster = (RasterLayer) nestedGroup.child(0);
        int[] deepPixelsBefore = deepRaster.pixels().data().clone();
        AdjustmentLayer topAdj = (AdjustmentLayer) doc.layer(2);
        byte[] topAdjMaskBefore = topAdj.mask().data().clone();

        History history = new History(doc);

        // 1. Rotate 90 CW four times -> exact restoration of dimensions, tree, masks, pixels, composite
        for (int i = 0; i < 4; i++) {
            history.execute(DocumentStateEdit.transformOrtho(
                    "Rotate 90 CW", doc, AffineTransformer.OrthoTransform.ROTATE_90_CW));
            if (i == 0) {
                assertEquals(6, doc.width());
                assertEquals(8, doc.height());
                assertEquals(6, doc.layer(1).mask().width());
                assertEquals(8, doc.layer(1).mask().height());
                GroupLayer rotatedGroup = (GroupLayer) doc.layer(1);
                assertEquals(6, rotatedGroup.child(1).mask().width());
                assertEquals(8, rotatedGroup.child(1).mask().height());
            }
        }
        assertEquals(8, doc.width());
        assertEquals(6, doc.height());
        assertArrayEquals(initialComposite.data(), compositor.compositeFull(doc).data());
        GroupLayer restoredGroupAfter4 = (GroupLayer) doc.layer(1);
        assertArrayEquals(topGroupMaskBefore, restoredGroupAfter4.mask().data());
        RasterLayer restoredChildAfter4 = (RasterLayer) restoredGroupAfter4.child(0);
        assertEquals(1, restoredChildAfter4.offsetX());
        assertEquals(1, restoredChildAfter4.offsetY());
        assertArrayEquals(childPixelsBefore, restoredChildAfter4.pixels().data());
        assertArrayEquals(childMaskBefore, restoredChildAfter4.mask().data());
        assertTrue(restoredGroupAfter4.child(1).clipped());
        assertArrayEquals(adjMaskBefore, restoredGroupAfter4.child(1).mask().data());
        RasterLayer restoredDeepAfter4 = (RasterLayer) ((GroupLayer) restoredGroupAfter4.child(2)).child(0);
        assertEquals(3, restoredDeepAfter4.offsetX());
        assertEquals(2, restoredDeepAfter4.offsetY());
        assertArrayEquals(deepPixelsBefore, restoredDeepAfter4.pixels().data());
        assertArrayEquals(topAdjMaskBefore, doc.layer(2).mask().data());
        assertEquals(deepRaster.id(), doc.activeLayerId());

        // 2. Flip H x2 and Flip V x2
        history.execute(DocumentStateEdit.transformOrtho(
                "Flip H", doc, AffineTransformer.OrthoTransform.FLIP_HORIZONTAL));
        history.execute(DocumentStateEdit.transformOrtho(
                "Flip H", doc, AffineTransformer.OrthoTransform.FLIP_HORIZONTAL));
        assertArrayEquals(initialComposite.data(), compositor.compositeFull(doc).data());

        history.execute(DocumentStateEdit.transformOrtho(
                "Flip V", doc, AffineTransformer.OrthoTransform.FLIP_VERTICAL));
        history.execute(DocumentStateEdit.transformOrtho(
                "Flip V", doc, AffineTransformer.OrthoTransform.FLIP_VERTICAL));
        assertArrayEquals(initialComposite.data(), compositor.compositeFull(doc).data());

        // 3. Crop to (2, 1, 4, 4)
        Rect cropRect = new Rect(2, 1, 4, 4);
        history.execute(DocumentStateEdit.crop(doc, cropRect));
        assertEquals(4, doc.width());
        assertEquals(4, doc.height());
        GroupLayer croppedGroup = (GroupLayer) doc.layer(1);
        assertEquals(4, croppedGroup.mask().width());
        assertEquals(4, croppedGroup.mask().height());
        assertEquals(topGroupMaskBefore[1 * 8 + 2], croppedGroup.mask().get(0, 0));
        RasterLayer croppedChild = (RasterLayer) croppedGroup.child(0);
        assertEquals(0, croppedChild.offsetX());
        assertEquals(0, croppedChild.offsetY());
        assertEquals(3, croppedChild.pixels().width());
        assertEquals(4, croppedChild.pixels().height());
        assertTrue(croppedGroup.child(1).clipped());
        assertEquals(4, croppedGroup.child(1).mask().width());
        assertEquals(adjMaskBefore[1 * 8 + 2], croppedGroup.child(1).mask().get(0, 0));
        RasterLayer croppedDeep = (RasterLayer) ((GroupLayer) croppedGroup.child(2)).child(0);
        assertEquals(1, croppedDeep.offsetX());
        assertEquals(1, croppedDeep.offsetY());
        assertEquals(4, doc.layer(2).mask().width());
        assertEquals(topAdjMaskBefore[1 * 8 + 2], doc.layer(2).mask().get(0, 0));

        history.undo();
        assertEquals(8, doc.width());
        assertEquals(6, doc.height());
        assertArrayEquals(initialComposite.data(), compositor.compositeFull(doc).data());

        // 4. Resize Image with AREA_AVERAGE (8x6 -> 4x3)
        history.execute(DocumentStateEdit.resizeImage(
                doc, 4, 3, Resampler.Method.AREA_AVERAGE, CancelToken.none()));
        assertEquals(4, doc.width());
        assertEquals(3, doc.height());
        GroupLayer resizedGroup = (GroupLayer) doc.layer(1);
        assertEquals(4, resizedGroup.mask().width());
        assertEquals(3, resizedGroup.mask().height());
        RasterLayer resizedChild = (RasterLayer) resizedGroup.child(0);
        assertEquals(4, resizedChild.mask().width());
        assertEquals(3, resizedChild.mask().height());
        assertEquals(2, resizedChild.pixels().width());
        assertEquals(2, resizedChild.pixels().height());
        AdjustmentLayer resizedAdj = (AdjustmentLayer) resizedGroup.child(1);
        assertEquals(4, resizedAdj.mask().width());
        assertEquals(3, resizedAdj.mask().height());
        assertEquals(4, doc.layer(2).mask().width());
        assertEquals(3, doc.layer(2).mask().height());

        history.undo();
        assertEquals(8, doc.width());
        assertEquals(6, doc.height());
        assertArrayEquals(initialComposite.data(), compositor.compositeFull(doc).data());

        // 5. Resize Canvas (8x6 -> 12x10, anchor (2, 2))
        history.execute(DocumentStateEdit.resizeCanvas(doc, 12, 10, 2, 2, 0xFF112233));
        assertEquals(12, doc.width());
        assertEquals(10, doc.height());
        GroupLayer canvasGroup = (GroupLayer) doc.layer(1);
        assertEquals(12, canvasGroup.mask().width());
        assertEquals(10, canvasGroup.mask().height());
        assertEquals(0, canvasGroup.mask().get(0, 0));
        assertEquals(topGroupMaskBefore[0], canvasGroup.mask().get(2, 2));
        RasterLayer canvasChild = (RasterLayer) canvasGroup.child(0);
        assertEquals(3, canvasChild.offsetX()); // 1 + 2
        assertEquals(3, canvasChild.offsetY()); // 1 + 2
        assertEquals(adjMaskBefore[0], canvasGroup.child(1).mask().get(2, 2));
        RasterLayer canvasDeep = (RasterLayer) ((GroupLayer) canvasGroup.child(2)).child(0);
        assertEquals(5, canvasDeep.offsetX()); // 3 + 2
        assertEquals(4, canvasDeep.offsetY()); // 2 + 2
        assertEquals(topAdjMaskBefore[0], doc.layer(2).mask().get(2, 2));
        PixelImage canvasComposite = compositor.compositeFull(doc);

        // Undo everything back to step 0 and redo to end
        history.jumpTo(0);
        assertEquals(8, doc.width());
        assertEquals(6, doc.height());
        assertEquals(deepRaster.id(), doc.activeLayerId());
        assertArrayEquals(initialComposite.data(), compositor.compositeFull(doc).data());

        history.jumpTo(history.size());
        assertEquals(12, doc.width());
        assertEquals(10, doc.height());
        assertTrue(doc.findLayer(deepRaster.id()).isPresent());
        assertArrayEquals(canvasComposite.data(), compositor.compositeFull(doc).data());
    }

    private static Document buildRecursiveTreeDocument() {
        Document doc = new Document(8, 6);

        RasterLayer bg = new RasterLayer("BG", patternImage(8, 6), 0, 0);
        bg.setMask(patternMask(8, 6));
        bg.setMaskEnabled(true);

        RasterLayer childRaster = new RasterLayer("Child", patternImage(4, 4), 1, 1);
        childRaster.setMask(patternMask(8, 6));
        childRaster.setMaskEnabled(true);

        BrightnessContrastFilter bcFilter = new BrightnessContrastFilter();
        BrightnessContrastFilter.Params bcParams = new BrightnessContrastFilter.Params(0.15, 0.25);
        Adjustment bcAdj = bcFilter.createAdjustment(bcParams);
        AdjustmentLayer childClippedAdj = new AdjustmentLayer(
                "ClippedBC", bcAdj, bcFilter.codec().toMap(bcParams));
        childClippedAdj.setClipped(true);
        childClippedAdj.setOpacity(0.8);
        childClippedAdj.setMask(patternMask(8, 6));
        childClippedAdj.setMaskEnabled(true);

        RasterLayer deepRaster = new RasterLayer("Deep", patternImage(3, 3), 3, 2);
        GroupLayer innerGroup = new GroupLayer("Inner", List.of(deepRaster));
        innerGroup.setOpacity(0.7);
        innerGroup.setBlendMode(BlendMode.SCREEN);

        GroupLayer outerGroup = new GroupLayer(
                "Outer", List.of(childRaster, childClippedAdj, innerGroup));
        outerGroup.setOpacity(0.75);
        outerGroup.setBlendMode(BlendMode.MULTIPLY);
        outerGroup.setMask(patternMask(8, 6));
        outerGroup.setMaskEnabled(true);

        InvertFilter invertFilter = new InvertFilter();
        AdjustmentLayer topAdj = new AdjustmentLayer(
                "TopInvert", invertFilter.createAdjustment(invertFilter.defaults()), Map.of());
        topAdj.setMask(patternMask(8, 6));
        topAdj.setMaskEnabled(false);

        doc.addLayer(0, bg);
        doc.addLayer(1, outerGroup);
        doc.addLayer(2, topAdj);
        doc.setActiveLayerId(deepRaster.id());
        doc.setSelection(SelectionShapes.rectangle(8, 6, new Rect(1, 1, 5, 4), 0.0));
        return doc;
    }

    private static PixelImage patternImage(int w, int h) {
        PixelImage img = new PixelImage(w, h);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                img.data()[y * w + x] = ((180 + (x + y) % 70) << 24)
                        | ((x * 23) << 16)
                        | ((y * 31) << 8)
                        | ((x * 7 + y * 13) & 0xFF);
            }
        }
        return img;
    }

    private static Mask patternMask(int w, int h) {
        Mask mask = new Mask(w, h);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                mask.set(x, y, (x * 29 + y * 43) & 0xFF);
            }
        }
        return mask;
    }

    @Test
    void guidesEditUndoRedoAndDirtyTracking() {
        Document doc = new Document(100, 80);
        History history = new History(doc);
        org.junit.jupiter.api.Assertions.assertFalse(history.isDirty());

        com.photonest.core.Guide hGuide = new com.photonest.core.Guide(com.photonest.core.Guide.Axis.HORIZONTAL, 25.0);
        com.photonest.core.Guide vGuide = new com.photonest.core.Guide(com.photonest.core.Guide.Axis.VERTICAL, 60.0);

        history.execute(GuidesEdit.addGuide(doc, hGuide));
        history.execute(GuidesEdit.addGuide(doc, vGuide));
        assertTrue(history.isDirty());
        assertEquals(2, doc.guides().size());

        history.execute(GuidesEdit.clearGuides(doc));
        assertTrue(doc.guides().isEmpty());

        history.undo();
        assertEquals(java.util.List.of(hGuide, vGuide), doc.guides());

        history.undo();
        assertEquals(java.util.List.of(hGuide), doc.guides());

        history.undo();
        assertTrue(doc.guides().isEmpty());
        org.junit.jupiter.api.Assertions.assertFalse(history.isDirty());

        history.redo();
        assertEquals(java.util.List.of(hGuide), doc.guides());
    }
}
