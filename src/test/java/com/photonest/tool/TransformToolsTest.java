package com.photonest.tool;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.CancelToken;
import com.photonest.core.Document;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.AffineTransformer;
import com.photonest.engine.Compositor;
import com.photonest.engine.Resampler;
import com.photonest.history.History;
import com.photonest.history.LayerTransformEdit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * State-machine tests for {@link MoveTool}, {@link CropTool}, and {@link FreeTransformTool}
 * driven via {@link ToolEvent} and {@link ToolKey} sequences.
 */
class TransformToolsTest {

    private static final class TestToolContext implements ToolContext {
        Document document;
        History history;
        final ToolOptions options = new ToolOptions();
        final Compositor compositor = new Compositor();
        int foregroundArgb = 0xFFFF0000;
        int backgroundArgb = 0xFFFFFFFF;
        String lastStatus;
        double zoom = 1.0;

        TestToolContext(Document document, History history) {
            this.document = document;
            this.history = history;
        }

        @Override
        public Document document() {
            return document;
        }

        @Override
        public History history() {
            return history;
        }

        @Override
        public ToolOptions options() {
            return options;
        }

        @Override
        public Compositor compositor() {
            return compositor;
        }

        @Override
        public int foregroundArgb() {
            return foregroundArgb;
        }

        @Override
        public int backgroundArgb() {
            return backgroundArgb;
        }

        @Override
        public void setForegroundArgb(int argb) {
            this.foregroundArgb = argb;
        }

        @Override
        public void setBackgroundArgb(int argb) {
            this.backgroundArgb = argb;
        }

        @Override
        public void reportStatus(String message) {
            this.lastStatus = message;
        }

        @Override
        public double zoom() {
            return zoom;
        }
    }

    @Test
    void moveToolSupportsLiveDragOneEditZeroDeltaArrowsGuardsAndEscapeCancel() {
        Document doc = new Document(40, 40);
        PixelImage img = new PixelImage(10, 8);
        Arrays.fill(img.data(), 0xFF3366CC);
        RasterLayer layer = new RasterLayer("Box", img, 5, 6);
        RasterLayer otherLayer = new RasterLayer("Other", new PixelImage(10, 10));
        doc.addLayer(0, layer);
        doc.addLayer(1, otherLayer);
        doc.setActiveLayerId(layer.id());

        List<Document.ChangeKind> changeKinds = new ArrayList<>();
        doc.addListener((dirty, kind) -> changeKinds.add(kind));

        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        MoveTool move = new MoveTool();
        assertEquals("move", move.id());

        // Guide overlay shows active layer bounds
        assertEquals(
                List.of(new OverlayShape.Rectangle(5, 6, 10, 8, OverlayShape.Style.GUIDE)),
                move.overlay(ctx));

        // 1. Live drag produces live offset updates and 1 edit on release
        move.onPress(press(10.0, 10.0), ctx);
        move.onDrag(drag(14.0, 13.0), ctx);
        assertEquals(9, layer.offsetX());
        assertEquals(9, layer.offsetY());
        assertTrue(changeKinds.contains(Document.ChangeKind.PROPERTIES));

        move.onDrag(drag(17.0, 11.0), ctx);
        assertEquals(12, layer.offsetX());
        assertEquals(7, layer.offsetY());

        move.onRelease(release(17.0, 11.0), ctx);
        assertEquals(1, history.size());
        assertEquals(12, layer.offsetX());
        assertEquals(7, layer.offsetY());

        history.undo();
        assertEquals(5, layer.offsetX());
        assertEquals(6, layer.offsetY());
        history.redo();
        assertEquals(12, layer.offsetX());
        assertEquals(7, layer.offsetY());

        // 2. 0-delta click or drag-and-return produces 0 edits
        move.onPress(press(5.0, 5.0), ctx);
        move.onDrag(drag(15.0, 15.0), ctx);
        move.onDrag(drag(5.0, 5.0), ctx);
        move.onRelease(release(5.0, 5.0), ctx);
        assertEquals(1, history.size());
        assertEquals(12, layer.offsetX());
        assertEquals(7, layer.offsetY());

        // 3. Arrow keys (1 px) and Shift+arrow keys (10 px)
        move.onKey(new ToolKey(ToolKey.Code.RIGHT, false, false, false), ctx);
        assertEquals(13, layer.offsetX());
        assertEquals(7, layer.offsetY());
        assertEquals(2, history.size());

        move.onKey(new ToolKey(ToolKey.Code.DOWN, true, false, false), ctx);
        assertEquals(13, layer.offsetX());
        assertEquals(17, layer.offsetY());
        assertEquals(3, history.size());

        move.onKey(new ToolKey(ToolKey.Code.LEFT, true, false, false), ctx);
        assertEquals(3, layer.offsetX());
        move.onKey(new ToolKey(ToolKey.Code.UP, false, false, false), ctx);
        assertEquals(16, layer.offsetY());
        assertEquals(5, history.size());

        history.undo();
        assertEquals(17, layer.offsetY());

        // 4. Escape mid-drag restores exact pre-drag offset with 0 new edits
        int beforeEscX = layer.offsetX();
        int beforeEscY = layer.offsetY();
        move.onPress(press(10.0, 10.0), ctx);
        move.onDrag(drag(25.0, 22.0), ctx);
        assertEquals(beforeEscX + 15, layer.offsetX());
        move.onKey(new ToolKey(ToolKey.Code.ESCAPE, false, false, false), ctx);
        assertEquals(beforeEscX, layer.offsetX());
        assertEquals(beforeEscY, layer.offsetY());
        assertEquals(5, history.size());

        // 5. Tab switch mid-drag + cancel restores original layer offset
        Document otherDoc = new Document(20, 20);
        otherDoc.addLayer(0, new RasterLayer("Alt", new PixelImage(20, 20)));
        otherDoc.setActiveLayerId(otherDoc.layer(0).id());
        move.onPress(press(10.0, 10.0), ctx);
        move.onDrag(drag(15.0, 15.0), ctx);
        ctx.document = otherDoc;
        move.cancel(ctx);
        assertEquals(beforeEscX, layer.offsetX());
        assertEquals(beforeEscY, layer.offsetY());
        ctx.document = doc;

        // 6. Hidden and locked layer guards refuse drag and arrow keys
        layer.setVisible(false);
        ctx.lastStatus = null;
        move.onPress(press(10.0, 10.0), ctx);
        move.onDrag(drag(20.0, 20.0), ctx);
        move.onRelease(release(20.0, 20.0), ctx);
        assertEquals("Cannot move a hidden layer.", ctx.lastStatus);
        assertEquals(beforeEscX, layer.offsetX());

        ctx.lastStatus = null;
        move.onKey(new ToolKey(ToolKey.Code.RIGHT, false, false, false), ctx);
        assertEquals("Cannot move a hidden layer.", ctx.lastStatus);

        layer.setVisible(true);
        layer.setLocked(true);
        ctx.lastStatus = null;
        move.onPress(press(10.0, 10.0), ctx);
        move.onDrag(drag(20.0, 20.0), ctx);
        move.onRelease(release(20.0, 20.0), ctx);
        assertEquals("Cannot move a locked layer.", ctx.lastStatus);
        assertEquals(beforeEscX, layer.offsetX());
        assertEquals(5, history.size());
    }

    @Test
    void cropToolSupportsDragHandleResizeRatioPresetMoveCommitUndoAndEscapeCancel() {
        Document doc = new Document(40, 30);
        PixelImage bgImg = new PixelImage(40, 30);
        for (int y = 0; y < 30; y++) {
            for (int x = 0; x < 40; x++) {
                bgImg.data()[y * 40 + x] = 0xFF000000 | (x << 8) | y;
            }
        }
        Mask mask = new Mask(40, 30);
        mask.set(15, 12, 200);
        RasterLayer bg = new RasterLayer("Bg", bgImg);
        bg.setMask(mask);

        PixelImage fgImg = new PixelImage(10, 10);
        Arrays.fill(fgImg.data(), 0xFFFF8800);
        RasterLayer fg = new RasterLayer("Fg", fgImg, 12, 10);

        doc.addLayer(0, bg);
        doc.addLayer(1, fg);
        doc.setActiveLayerId(fg.id());

        Mask selMask = new Mask(40, 30);
        selMask.set(14, 11, 255);
        doc.setSelection(new Selection(selMask));

        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        CropTool crop = new CropTool();
        assertEquals("crop", crop.id());
        assertFalse(crop.hasCropRect());

        // 1. Drag new crop rect, verify overlay has rect + 4 thirds lines + 8 square handles
        crop.onPress(press(8.0, 6.0), ctx);
        crop.onDrag(drag(28.0, 22.0), ctx);
        assertTrue(crop.hasCropRect());
        assertEquals(new Rect(8, 6, 20, 16), crop.currentCropRect());
        List<OverlayShape> overlay = crop.overlay(ctx);
        assertEquals(13, overlay.size());
        assertEquals(1, overlay.stream().filter(s -> s instanceof OverlayShape.Rectangle r && r.style() == OverlayShape.Style.PRIMARY).count());
        assertEquals(4, overlay.stream().filter(s -> s instanceof OverlayShape.Line l && l.style() == OverlayShape.Style.GUIDE).count());
        assertEquals(8, overlay.stream().filter(s -> s instanceof OverlayShape.Handle h && h.kind() == OverlayShape.Handle.Kind.SQUARE).count());
        crop.onRelease(release(28.0, 22.0), ctx);

        // 2. Resize SE handle from (28, 22) to (24, 20)
        crop.onPress(press(28.0, 22.0), ctx);
        crop.onDrag(drag(24.0, 20.0), ctx);
        crop.onRelease(release(24.0, 20.0), ctx);
        assertEquals(new Rect(8, 6, 16, 14), crop.currentCropRect());

        // 3. Move crop rect inside document (+2, +2)
        crop.onPress(press(16.0, 13.0), ctx);
        crop.onDrag(drag(18.0, 15.0), ctx);
        crop.onRelease(release(18.0, 15.0), ctx);
        assertEquals(new Rect(10, 8, 16, 14), crop.currentCropRect());

        // 4. Escape clears crop rect with 0 edits
        crop.onKey(new ToolKey(ToolKey.Code.ESCAPE, false, false, false), ctx);
        assertFalse(crop.hasCropRect());
        assertTrue(crop.currentCropRect().isEmpty());
        assertTrue(crop.overlay(ctx).isEmpty());
        assertEquals(0, history.size());

        // 5. Ratio preset 1:1 and Enter commit + exact undo
        ctx.options().setCropAspect(ToolOptions.CropAspect.RATIO_1_1);
        crop.onPress(press(10.0, 8.0), ctx);
        crop.onDrag(drag(22.0, 14.0), ctx); // width 12 drives 12x12 square
        crop.onRelease(release(22.0, 14.0), ctx);
        assertEquals(new Rect(10, 8, 12, 12), crop.currentCropRect());

        crop.onKey(new ToolKey(ToolKey.Code.ENTER, false, false, false), ctx);
        assertFalse(crop.hasCropRect());
        assertEquals(1, history.size());
        assertEquals(12, doc.width());
        assertEquals(12, doc.height());

        RasterLayer croppedBg = (RasterLayer) doc.layer(0);
        assertEquals(0xFF000000 | (10 << 8) | 8, croppedBg.pixels().data()[0]);
        assertEquals(200, croppedBg.mask().get(5, 4)); // (15,12) - (10,8) = (5,4)
        RasterLayer croppedFg = (RasterLayer) doc.layer(1);
        assertEquals(2, croppedFg.offsetX()); // 12 - 10
        assertEquals(2, croppedFg.offsetY()); // 10 - 8
        assertEquals(255, doc.selection().coverage(4, 3)); // (14,11) - (10,8)

        history.undo();
        assertEquals(40, doc.width());
        assertEquals(30, doc.height());
        RasterLayer restoredBg = (RasterLayer) doc.layer(0);
        assertArrayEquals(bgImg.data(), restoredBg.pixels().data());
        assertEquals(200, restoredBg.mask().get(15, 12));
        RasterLayer restoredFg = (RasterLayer) doc.layer(1);
        assertEquals(12, restoredFg.offsetX());
        assertEquals(10, restoredFg.offsetY());
        assertEquals(255, doc.selection().coverage(14, 11));

        // 6. Clamping to doc.bounds(), min 1x1 resize clamp, ORIGINAL aspect, Shift 1:1, & double-click commit
        ctx.options().setCropAspect(ToolOptions.CropAspect.FREE);
        crop.onPress(press(-10.0, -5.0), ctx);
        crop.onDrag(drag(55.0, 40.0), ctx);
        crop.onRelease(release(55.0, 40.0), ctx);
        assertEquals(new Rect(0, 0, 40, 30), crop.currentCropRect());

        // Resize E edge past W edge -> clamps width to min 1
        crop.onPress(press(40.0, 15.0), ctx);
        crop.onDrag(drag(-5.0, 15.0), ctx);
        crop.onRelease(release(-5.0, 15.0), ctx);
        assertEquals(new Rect(0, 0, 1, 30), crop.currentCropRect());
        crop.cancel(ctx);

        // Shift enforces 1:1 in FREE mode, and double-click inside commits
        crop.onPress(new ToolEvent(5.0, 5.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        crop.onDrag(new ToolEvent(25.0, 12.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        crop.onRelease(new ToolEvent(25.0, 12.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        assertEquals(new Rect(5, 5, 20, 20), crop.currentCropRect());

        crop.onPress(new ToolEvent(15.0, 15.0, false, false, false, ToolEvent.Button.PRIMARY, 2), ctx);
        crop.onRelease(new ToolEvent(15.0, 15.0, false, false, false, ToolEvent.Button.PRIMARY, 2), ctx);
        assertFalse(crop.hasCropRect());
        assertEquals(20, doc.width());
        assertEquals(20, doc.height());
    }

    @Test
    void freeTransformToolPreviewsWithoutDegradationCommitsOnceAndSupportsShiftEscapeUndoAndGuards() {
        Document doc = new Document(60, 60);
        PixelImage origImg = new PixelImage(20, 20);
        for (int y = 0; y < 20; y++) {
            for (int x = 0; x < 20; x++) {
                origImg.data()[y * 20 + x] = 0xFF000000 | ((x * 12) << 16) | ((y * 12) << 8) | 0x80;
            }
        }
        int[] origData = origImg.data().clone();
        RasterLayer layer = new RasterLayer("Sprite", origImg, 10, 12);
        doc.addLayer(0, layer);
        doc.setActiveLayerId(layer.id());

        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        FreeTransformTool ft = new FreeTransformTool();
        assertEquals("free_transform", ft.id());

        // 1. Begin session and verify initial overlay (quad + line + 8 square handles + 1 circle rotate handle)
        assertTrue(ft.begin(ctx));
        assertTrue(ft.isEditing());
        assertEquals(1.0, ft.scaleX(), 1e-9);
        assertEquals(1.0, ft.scaleY(), 1e-9);
        assertEquals(0.0, ft.angleDegrees(), 1e-9);

        List<OverlayShape> overlay = ft.overlay(ctx);
        assertEquals(11, overlay.size());
        assertEquals(1, overlay.stream().filter(s -> s instanceof OverlayShape.Polyline p && p.closed()).count());
        assertEquals(8, overlay.stream().filter(s -> s instanceof OverlayShape.Handle h && h.kind() == OverlayShape.Handle.Kind.SQUARE).count());
        OverlayShape.Handle rotHandle = overlay.stream()
                .filter(s -> s instanceof OverlayShape.Handle h && h.kind() == OverlayShape.Handle.Kind.CIRCLE)
                .map(OverlayShape.Handle.class::cast)
                .findFirst()
                .orElseThrow();
        // Top-center of 20x20 at (10,12) is (20, 12); rotation handle is 24 px above -> (20, -12)
        assertEquals(20.0, rotHandle.x(), 1e-6);
        assertEquals(-12.0, rotHandle.y(), 1e-6);

        // 2. Multiple scale & rotation drags preview via BILINEAR from origPixels without compounding error
        // Drag SE corner (30, 32) to (40, 42) -> 1.5x scale (box [10..40] x [12..42], center (25, 27))
        ft.onPress(press(30.0, 32.0), ctx);
        ft.onDrag(drag(35.0, 37.0), ctx);
        ft.onDrag(drag(40.0, 42.0), ctx);
        ft.onRelease(release(40.0, 42.0), ctx);
        assertEquals(1.5, ft.scaleX(), 1e-6);
        assertEquals(1.5, ft.scaleY(), 1e-6);
        assertEquals(0, history.size()); // still live preview, not committed yet

        // Rotate via rotation handle with Shift (snaps to 15-degree increments!)
        OverlayShape.Handle updatedRotHandle = ft.overlay(ctx).stream()
                .filter(s -> s instanceof OverlayShape.Handle h && h.kind() == OverlayShape.Handle.Kind.CIRCLE)
                .map(OverlayShape.Handle.class::cast)
                .findFirst()
                .orElseThrow();
        // Center is (25, 27). Top handle is directly above at (25, -12). Dragging toward right -> +90° CW!
        ft.onPress(new ToolEvent(updatedRotHandle.x(), updatedRotHandle.y(), true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        ft.onDrag(new ToolEvent(45.0, 18.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        ft.onDrag(new ToolEvent(55.0, 27.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        ft.onRelease(new ToolEvent(55.0, 27.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        assertEquals(90.0, ft.angleDegrees(), 1e-6);
        assertEquals(0, history.size());

        // 3. Enter commits ONCE from origPixels using BICUBIC and pushes ONE LayerTransformEdit
        PixelImage origCopy = new PixelImage(20, 20);
        System.arraycopy(origData, 0, origCopy.data(), 0, origData.length);
        AffineTransformer.TransformResult expectedCommit = AffineTransformer.transformLayer(
                origCopy,
                10,
                12,
                20.0,
                22.0,
                5.0,
                5.0,
                1.5,
                1.5,
                Math.PI / 2.0,
                Resampler.Method.BICUBIC,
                CancelToken.none());

        ft.onKey(new ToolKey(ToolKey.Code.ENTER, false, false, false), ctx);
        assertFalse(ft.isEditing());
        assertTrue(ft.overlay(ctx).isEmpty());
        assertEquals(1, history.size());
        assertTrue(history.entries().get(0) instanceof LayerTransformEdit);
        assertEquals(expectedCommit.offsetX(), layer.offsetX());
        assertEquals(expectedCommit.offsetY(), layer.offsetY());
        assertArrayEquals(expectedCommit.pixels().data(), layer.pixels().data());

        // Undo restores exact original pixels & offset; redo restores exact commit
        int[] committedData = layer.pixels().data().clone();
        int committedOx = layer.offsetX();
        int committedOy = layer.offsetY();
        history.undo();
        assertEquals(10, layer.offsetX());
        assertEquals(12, layer.offsetY());
        assertArrayEquals(origData, layer.pixels().data());

        history.redo();
        assertEquals(committedOx, layer.offsetX());
        assertEquals(committedOy, layer.offsetY());
        assertArrayEquals(committedData, layer.pixels().data());

        // Undo back to original for Shift-aspect & Escape tests
        history.undo();

        // 4. Shift locks uniform aspect scale on corner handle, and Escape restores exact original pixels
        assertTrue(ft.begin(ctx));
        ft.onPress(new ToolEvent(30.0, 32.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        ft.onDrag(new ToolEvent(50.0, 38.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx); // raw sx=2.0, sy=1.3 -> locked to 2.0
        ft.onRelease(new ToolEvent(50.0, 38.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        assertEquals(ft.scaleX(), ft.scaleY(), 1e-6);
        assertEquals(2.0, ft.scaleX(), 1e-6);
        assertNotEquals(20, layer.pixels().width()); // preview altered layer

        ft.onKey(new ToolKey(ToolKey.Code.ESCAPE, false, false, false), ctx);
        assertFalse(ft.isEditing());
        assertEquals(1, history.size()); // 0 new edits
        assertEquals(10, layer.offsetX());
        assertEquals(12, layer.offsetY());
        assertArrayEquals(origData, layer.pixels().data());

        // 5. Unchanged begin -> Enter ends cleanly with 0 new edits
        assertTrue(ft.begin(ctx));
        assertTrue(ft.commit(ctx));
        assertFalse(ft.isEditing());
        assertEquals(1, history.size());

        // 6. Locked layer guard refuses begin & press
        layer.setLocked(true);
        ctx.lastStatus = null;
        assertFalse(ft.begin(ctx));
        assertFalse(ft.isEditing());
        assertEquals("Cannot transform a locked layer.", ctx.lastStatus);

        ctx.lastStatus = null;
        ft.onPress(press(15.0, 15.0), ctx);
        assertFalse(ft.isEditing());
        assertEquals("Cannot transform a locked layer.", ctx.lastStatus);
        assertEquals(1, history.size());

        // 7. Downscale (< 1.0) commits via AREA_AVERAGE, moving inside quad, outside rotation, transformMaintainAspect, & tab cancel
        layer.setLocked(false);
        history.undo(); // back to original 20x20 at (10,12)
        assertEquals(10, layer.offsetX());

        ctx.options().setTransformMaintainAspect(true);
        assertTrue(ft.begin(ctx));
        // Drag SE (30,32) to (20,24): raw sx=0.5, sy=0.6 -> uniform 0.6 (<1.0), anchor NW(10,12) pinned -> box [10..22]x[12..24]
        ft.onPress(press(30.0, 32.0), ctx);
        ft.onDrag(drag(20.0, 24.0), ctx);
        ft.onRelease(release(20.0, 24.0), ctx);
        assertEquals(0.6, ft.scaleX(), 1e-6);
        assertEquals(0.6, ft.scaleY(), 1e-6);

        // Move inside quad by (+4, -2)
        ft.onPress(press(16.0, 18.0), ctx);
        ft.onDrag(drag(20.0, 16.0), ctx);
        ft.onRelease(release(20.0, 16.0), ctx);

        // Rotate outside quad freely (no Shift)
        ft.onPress(press(55.0, 55.0), ctx);
        ft.onDrag(drag(55.0, 20.0), ctx);
        ft.onRelease(release(55.0, 20.0), ctx);
        assertTrue(Math.abs(ft.angleDegrees()) > 1.0);

        double downSx = ft.scaleX();
        double downSy = ft.scaleY();
        double downAngleRad = Math.toRadians(ft.angleDegrees());
        // Center shifted from (16, 18) -> +4, -2 = (20, 16) vs orig center (20, 22) -> translate (0, -6)
        AffineTransformer.TransformResult expectedDown = AffineTransformer.transformLayer(
                origCopy,
                10,
                12,
                20.0,
                22.0,
                0.0,
                -6.0,
                downSx,
                downSy,
                downAngleRad,
                Resampler.Method.AREA_AVERAGE,
                CancelToken.none());
        assertTrue(ft.commit(ctx));
        assertArrayEquals(expectedDown.pixels().data(), layer.pixels().data());

        // Tab switch cancel restores original layer cleanly
        history.undo();
        assertTrue(ft.begin(ctx));
        ft.onPress(press(30.0, 32.0), ctx);
        ft.onDrag(drag(40.0, 42.0), ctx);
        ft.onRelease(release(40.0, 42.0), ctx);
        ctx.document = new Document(10, 10);
        ft.cancel(ctx);
        assertFalse(ft.isEditing());
        assertArrayEquals(origData, layer.pixels().data());
        assertEquals(10, layer.offsetX());
        assertEquals(12, layer.offsetY());

        // Regression test: CropTool drag starting within 0.5px of right/bottom border never throws
        Document cropEdgeDoc = new Document(100, 100);
        cropEdgeDoc.addLayer(0, new RasterLayer("Base", new PixelImage(100, 100)));
        TestToolContext cropEdgeCtx = new TestToolContext(cropEdgeDoc, new History(cropEdgeDoc));
        CropTool cropEdge = new CropTool();
        cropEdge.onPress(press(99.6, 99.7), cropEdgeCtx);
        cropEdge.onDrag(drag(100.0, 100.0), cropEdgeCtx);
        cropEdge.onRelease(release(100.0, 100.0), cropEdgeCtx);

        cropEdge.onPress(press(99.6, 50.0), cropEdgeCtx);
        cropEdge.onDrag(drag(99.9, 60.0), cropEdgeCtx);
        cropEdge.onRelease(release(99.9, 60.0), cropEdgeCtx);
        assertFalse(cropEdge.currentCropRect().isEmpty());
        assertEquals(100, cropEdge.currentCropRect().right());

        // Screen-space handle targeting works at low zoom (0.2x) on large document
        cropEdgeCtx.zoom = 0.2;
        cropEdge.onPress(press(cropEdge.currentCropRect().x() + 20.0, cropEdge.currentCropRect().y()), cropEdgeCtx);
        cropEdge.onDrag(drag(cropEdge.currentCropRect().x() + 20.0, 10.0), cropEdgeCtx);
        cropEdge.onRelease(release(cropEdge.currentCropRect().x() + 20.0, 10.0), cropEdgeCtx);
        assertEquals(10, cropEdge.currentCropRect().y());
    }

    private static ToolEvent press(double x, double y) {
        return new ToolEvent(x, y, false, false, false, ToolEvent.Button.PRIMARY, 1);
    }

    private static ToolEvent drag(double x, double y) {
        return new ToolEvent(x, y, false, false, false, ToolEvent.Button.PRIMARY, 1);
    }

    private static ToolEvent release(double x, double y) {
        return new ToolEvent(x, y, false, false, false, ToolEvent.Button.PRIMARY, 1);
    }
}
