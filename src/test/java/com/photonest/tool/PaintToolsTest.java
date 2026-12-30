package com.photonest.tool;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Adjustment;
import com.photonest.core.AdjustmentLayer;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Selection;
import com.photonest.engine.Compositor;
import com.photonest.history.History;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Integration-style state-machine tests for {@link BrushTool}, {@link EraserTool},
 * {@link EyedropperTool}, and {@link BucketTool} driven via {@link ToolEvent} sequences.
 */
class PaintToolsTest {

    private static final class TestToolContext implements ToolContext {
        Document document;
        History history;
        final ToolOptions options = new ToolOptions();
        final Compositor compositor = new Compositor();
        int foregroundArgb = 0xFFFF0000;
        int backgroundArgb = 0xFFFFFFFF;
        boolean editingLayerMask = false;
        String lastStatus;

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
        public boolean editingLayerMask() {
            return editingLayerMask;
        }
    }

    @Test
    void brushToolPaintsOneUndoStepEmitsCursorOverlayAndSupportsCancelEscapeAndSwitches() {
        Document doc = new Document(32, 32);
        RasterLayer layer1 = new RasterLayer("L1", new PixelImage(32, 32));
        RasterLayer layer2 = new RasterLayer("L2", new PixelImage(32, 32));
        doc.addLayer(0, layer1);
        doc.addLayer(1, layer2);
        doc.setActiveLayerId(layer1.id());
        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        ctx.options().setBrushSize(10.0);
        ctx.options().setBrushHardness(1.0);
        ctx.options().setBrushOpacity(1.0);
        ctx.options().setBrushFlow(1.0);
        ctx.setForegroundArgb(0xFF112233);

        BrushTool brush = new BrushTool();
        assertEquals("brush", brush.id());
        assertTrue(brush.overlay(ctx).isEmpty(), "Cursor overlay should be empty before hover");

        brush.onMove(move(8.5, 8.5), ctx);
        assertEquals(
                List.of(new OverlayShape.Ellipse(8.5, 8.5, 5.0, 5.0, OverlayShape.Style.CURSOR)),
                brush.overlay(ctx));

        // Paint one stroke
        brush.onPress(press(8.5, 8.5), ctx);
        brush.onDrag(drag(20.5, 8.5), ctx);
        brush.onRelease(release(20.5, 8.5), ctx);

        assertEquals(1, history.size());
        assertEquals(0xFF112233, layer1.pixels().data()[8 * 32 + 8]);
        assertEquals(0xFF112233, layer1.pixels().data()[8 * 32 + 20]);
        assertEquals(
                List.of(new OverlayShape.Ellipse(20.5, 8.5, 5.0, 5.0, OverlayShape.Style.CURSOR)),
                brush.overlay(ctx));

        int[] afterStroke1 = layer1.pixels().data().clone();
        history.undo();
        assertArrayEquals(new int[32 * 32], layer1.pixels().data());
        history.redo();
        assertArrayEquals(afterStroke1, layer1.pixels().data());

        // Escape mid-stroke restores exact earlier state and pushes 0 edits
        brush.onPress(press(8.5, 20.5), ctx);
        brush.onDrag(drag(18.5, 20.5), ctx);
        assertEquals(0xFF112233, layer1.pixels().data()[20 * 32 + 12]);
        brush.onKey(new ToolKey(ToolKey.Code.ESCAPE, false, false, false), ctx);
        assertEquals(1, history.size());
        assertArrayEquals(afterStroke1, layer1.pixels().data());

        // Tab switch mid-stroke followed by cancel(ctx) restores started doc even after ctx.document changes
        Document otherDoc = new Document(16, 16);
        otherDoc.addLayer(0, new RasterLayer("Other", new PixelImage(16, 16)));
        otherDoc.setActiveLayerId(otherDoc.layer(0).id());
        History otherHistory = new History(otherDoc);

        ctx.setForegroundArgb(0xFFAA5500);
        brush.onPress(press(15.5, 22.5), ctx);
        brush.onDrag(drag(22.5, 22.5), ctx);
        ctx.document = otherDoc;
        ctx.history = otherHistory;
        brush.cancel(ctx);
        assertArrayEquals(afterStroke1, layer1.pixels().data());
        assertEquals(1, history.size());
        assertEquals(0, otherHistory.size());

        // Active layer switch mid-stroke without explicit cancel aborts cleanly without touching layer2
        ctx.document = doc;
        ctx.history = history;
        brush.onPress(press(12.5, 24.5), ctx);
        brush.onDrag(drag(18.5, 24.5), ctx);
        doc.setActiveLayerId(layer2.id());
        brush.onDrag(drag(22.5, 24.5), ctx);
        brush.onRelease(release(22.5, 24.5), ctx);
        assertArrayEquals(afterStroke1, layer1.pixels().data());
        assertArrayEquals(new int[32 * 32], layer2.pixels().data());
        assertEquals(1, history.size());
    }

    @Test
    void eraserToolReducesAlphaCleanlyAndRespectsSoftSelection() {
        Document doc = new Document(24, 24);
        PixelImage img = new PixelImage(24, 24);
        Arrays.fill(img.data(), 0xFF336699);
        RasterLayer layer = new RasterLayer("Base", img);
        doc.addLayer(0, layer);
        doc.setActiveLayerId(layer.id());

        Mask selMask = new Mask(24, 24);
        for (int y = 0; y < 24; y++) {
            for (int x = 0; x < 24; x++) {
                selMask.set(x, y, x < 12 ? 255 : (x == 12 ? 128 : 0));
            }
        }
        doc.setSelection(new Selection(selMask));
        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        ctx.options().setBrushSize(10.0);
        ctx.options().setBrushHardness(1.0);
        ctx.options().setBrushOpacity(1.0);
        ctx.options().setBrushFlow(1.0);

        EraserTool eraser = new EraserTool();
        assertEquals("eraser", eraser.id());
        eraser.onMove(move(12.5, 12.5), ctx);
        assertEquals(1, eraser.overlay(ctx).size());

        eraser.onPress(press(10.5, 12.5), ctx);
        eraser.onDrag(drag(14.5, 12.5), ctx);
        eraser.onRelease(release(14.5, 12.5), ctx);

        assertEquals(1, history.size());
        int[] data = layer.pixels().data();
        assertEquals(0, data[12 * 24 + 10]);          // full selection: erased to 0
        assertEquals(0x7F336699, data[12 * 24 + 12]); // 128/255 selection: alpha reduced to 127, RGB kept
        assertEquals(0xFF336699, data[12 * 24 + 14]); // 0 selection: untouched

        history.undo();
        for (int pixel : layer.pixels().data()) {
            assertEquals(0xFF336699, pixel);
        }
        history.redo();
        assertEquals(0, layer.pixels().data()[12 * 24 + 10]);
        assertEquals(0x7F336699, layer.pixels().data()[12 * 24 + 12]);
    }

    @Test
    void altWhilePaintingSamplesCompositeColorWithoutStartingStroke() {
        Document doc = new Document(16, 16);
        PixelImage bottomImg = new PixelImage(16, 16);
        Arrays.fill(bottomImg.data(), 0xFF00AAFF);
        RasterLayer bottom = new RasterLayer("Bottom", bottomImg);

        PixelImage topImg = new PixelImage(16, 16);
        topImg.data()[4 * 16 + 4] = 0x80FF0000; // semi-transparent red over cyan
        RasterLayer top = new RasterLayer("Top", topImg);

        doc.addLayer(0, bottom);
        doc.addLayer(1, top);
        doc.setActiveLayerId(top.id());
        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        ctx.setForegroundArgb(0xFF000000);
        int expectedComposite = ctx.compositor().samplePixel(doc, 4, 4);

        BrushTool brush = new BrushTool();
        // Alt + press samples composite and does NOT paint
        brush.onPress(new ToolEvent(4.5, 4.5, false, true, false, ToolEvent.Button.PRIMARY, 1), ctx);
        assertEquals(0xFF000000 | (expectedComposite & 0x00FFFFFF), ctx.foregroundArgb());
        assertTrue(ctx.lastStatus.startsWith("Sampled #"));
        assertEquals(0, history.size());
        assertEquals(0x80FF0000, top.pixels().data()[4 * 16 + 4]);

        // Alt + drag over bottom-only pixel picks bottom cyan
        brush.onDrag(new ToolEvent(2.5, 2.5, false, true, false, ToolEvent.Button.PRIMARY, 1), ctx);
        assertEquals(0xFF00AAFF, ctx.foregroundArgb());
        assertEquals("Sampled #00AAFF", ctx.lastStatus);
        brush.onRelease(new ToolEvent(2.5, 2.5, false, true, false, ToolEvent.Button.PRIMARY, 1), ctx);
        assertEquals(0, history.size());

        // Eraser also supports Alt sampling; transparent pixel reports without overwriting foreground
        Document emptyDoc = new Document(8, 8);
        emptyDoc.addLayer(0, new RasterLayer("Empty", new PixelImage(8, 8)));
        emptyDoc.setActiveLayerId(emptyDoc.layer(0).id());
        TestToolContext emptyCtx = new TestToolContext(emptyDoc, new History(emptyDoc));
        emptyCtx.setForegroundArgb(0xFF123456);

        EraserTool eraser = new EraserTool();
        eraser.onPress(new ToolEvent(3.5, 3.5, false, true, false, ToolEvent.Button.PRIMARY, 1), emptyCtx);
        assertEquals(0xFF123456, emptyCtx.foregroundArgb());
        assertEquals("Sampled pixel is transparent", emptyCtx.lastStatus);
        assertEquals(0, emptyCtx.history().size());
    }

    @Test
    void eyedropperSamplesAllLayersOrActiveOffsetLayerAndNeverMutatesDocOrHistory() {
        Document doc = new Document(12, 12);
        PixelImage baseImg = new PixelImage(12, 12);
        Arrays.fill(baseImg.data(), 0xFF114477);
        RasterLayer base = new RasterLayer("Base", baseImg);

        PixelImage upperImg = new PixelImage(4, 4);
        Arrays.fill(upperImg.data(), 0xFFCC3300);
        upperImg.data()[0] = 0x00000000; // transparent at doc (5, 5)
        RasterLayer upper = new RasterLayer("Upper", upperImg, 5, 5);

        doc.addLayer(0, base);
        doc.addLayer(1, upper);
        doc.setActiveLayerId(upper.id());
        long startRev = doc.revision();
        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        ctx.setForegroundArgb(0xFF010203);
        ctx.setBackgroundArgb(0xFF040506);

        EyedropperTool eyedropper = new EyedropperTool();
        assertEquals("eyedropper", eyedropper.id());

        // sampleAllLayers = true: doc (5,5) sees base color through transparent hole in upper
        ctx.options().setSampleAllLayers(true);
        eyedropper.onPress(press(5.5, 5.5), ctx);
        assertEquals(0xFF114477, ctx.foregroundArgb());
        assertEquals("Sampled #114477", ctx.lastStatus);

        // Drag onto upper opaque pixel (6,6)
        eyedropper.onDrag(drag(6.5, 6.5), ctx);
        assertEquals(0xFFCC3300, ctx.foregroundArgb());
        assertEquals("Sampled #CC3300", ctx.lastStatus);
        eyedropper.onRelease(release(6.5, 6.5), ctx);

        // Alt or secondary button sets background without altering foreground
        eyedropper.onPress(new ToolEvent(1.5, 1.5, false, true, false, ToolEvent.Button.PRIMARY, 1), ctx);
        assertEquals(0xFF114477, ctx.backgroundArgb());
        assertEquals(0xFFCC3300, ctx.foregroundArgb());
        eyedropper.onRelease(release(1.5, 1.5), ctx);

        eyedropper.onPress(new ToolEvent(6.5, 6.5, false, false, false, ToolEvent.Button.SECONDARY, 1), ctx);
        assertEquals(0xFFCC3300, ctx.backgroundArgb());
        eyedropper.onRelease(new ToolEvent(6.5, 6.5, false, false, false, ToolEvent.Button.SECONDARY, 1), ctx);

        // sampleAllLayers = false: reads active layer only at (ix - offsetX, iy - offsetY)
        ctx.options().setSampleAllLayers(false);
        ctx.setForegroundArgb(0xFFABCDEF);
        // (1,1) is outside upper.bounds() -> transparent -> keeps existing foreground
        eyedropper.onPress(press(1.5, 1.5), ctx);
        assertEquals(0xFFABCDEF, ctx.foregroundArgb());
        assertEquals("Sampled pixel is transparent", ctx.lastStatus);
        eyedropper.onRelease(release(1.5, 1.5), ctx);

        // (5,5) is transparent hole on upper -> keeps existing foreground
        eyedropper.onPress(press(5.5, 5.5), ctx);
        assertEquals(0xFFABCDEF, ctx.foregroundArgb());
        assertEquals("Sampled pixel is transparent", ctx.lastStatus);
        eyedropper.onRelease(release(5.5, 5.5), ctx);

        // (6,6) is opaque on upper
        eyedropper.onPress(press(6.5, 6.5), ctx);
        assertEquals(0xFFCC3300, ctx.foregroundArgb());
        eyedropper.onRelease(release(6.5, 6.5), ctx);

        // Outside document bounds reports helpful status and leaves colours intact
        eyedropper.onPress(press(-1.0, 2.0), ctx);
        assertEquals("Click inside the image to sample a colour.", ctx.lastStatus);
        assertEquals(0xFFCC3300, ctx.foregroundArgb());

        assertEquals(startRev, doc.revision());
        assertEquals(0, history.size());
    }

    @Test
    void bucketToolSupportsContiguousToleranceSelectionOffsetEnlargementAndNoOp() {
        // 1. Contiguous vs non-contiguous & tolerance
        Document doc = new Document(6, 4);
        int a = 0xFF202020;
        int aNear = 0xFF2A2020; // delta R = 10
        int wall = 0xFFFFFFFF;
        PixelImage grid = new PixelImage(6, 4);
        System.arraycopy(new int[] {
                a, aNear, wall, a, a, a,
                a, a,     wall, a, wall, a,
                a, a,     wall, a, a, a,
                wall, wall, wall, wall, wall, wall
        }, 0, grid.data(), 0, 24);
        RasterLayer layer = new RasterLayer("Grid", grid);
        doc.addLayer(0, layer);
        doc.setActiveLayerId(layer.id());
        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        ctx.setForegroundArgb(0xFF00FF00);
        ctx.options().setTolerance(0);
        ctx.options().setContiguous(true);

        BucketTool bucket = new BucketTool();
        assertEquals("bucket", bucket.id());

        // Tolerance 0 contiguous at (0,0): skips aNear at (1,0) and isolated right island
        bucket.onPress(press(0.5, 0.5), ctx);
        assertEquals(1, history.size());
        assertEquals(0xFF00FF00, layer.pixels().data()[0]);
        assertEquals(aNear, layer.pixels().data()[1]);
        assertEquals(a, layer.pixels().data()[3]);

        // Undo, try tolerance 15 non-contiguous -> fills aNear AND right island!
        history.undo();
        ctx.options().setTolerance(15);
        ctx.options().setContiguous(false);
        bucket.onPress(press(0.5, 0.5), ctx);
        assertEquals(1, history.size());
        assertEquals(0xFF00FF00, layer.pixels().data()[1]);
        assertEquals(0xFF00FF00, layer.pixels().data()[3]);
        assertEquals(wall, layer.pixels().data()[2]);

        // No-op when filling already exact same color
        bucket.onPress(press(0.5, 0.5), ctx);
        assertEquals(1, history.size());

        // 2. Feathered selection + smaller offset layer enlargement & atomic undo
        Document smallDoc = new Document(10, 8);
        PixelImage smallImg = new PixelImage(4, 3);
        Arrays.fill(smallImg.data(), 0xFF112233);
        RasterLayer smallLayer = new RasterLayer("Small", smallImg, 3, 3);
        smallDoc.addLayer(0, smallLayer);
        smallDoc.setActiveLayerId(smallLayer.id());

        Mask selMask = new Mask(10, 8);
        selMask.set(1, 1, 255);
        selMask.set(2, 1, 128);
        selMask.set(3, 3, 255); // overlaps smallLayer corner (3,3)
        smallDoc.setSelection(new Selection(selMask));

        History smallHistory = new History(smallDoc);
        TestToolContext smallCtx = new TestToolContext(smallDoc, smallHistory);
        smallCtx.setForegroundArgb(0xFFFF0000);
        smallCtx.options().setContiguous(false);
        smallCtx.options().setTolerance(0);

        // Click transparent pixel (1,1) outside smallLayer bounds -> enlarges and fills masked pixels
        bucket.onPress(press(1.5, 1.5), smallCtx);
        assertEquals(1, smallHistory.size());
        assertEquals(0, smallLayer.offsetX());
        assertEquals(0, smallLayer.offsetY());
        assertEquals(10, smallLayer.pixels().width());
        assertEquals(8, smallLayer.pixels().height());
        assertEquals(0xFFFF0000, smallLayer.pixels().data()[1 * 10 + 1]); // full selection
        assertEquals(0x80FF0000, smallLayer.pixels().data()[1 * 10 + 2]); // soft selection 128/255 over transparent
        assertEquals(0xFF112233, smallLayer.pixels().data()[3 * 10 + 3]); // non-matching color preserved

        smallHistory.undo();
        assertEquals(3, smallLayer.offsetX());
        assertEquals(3, smallLayer.offsetY());
        assertEquals(4, smallLayer.pixels().width());
        assertEquals(3, smallLayer.pixels().height());
    }

    @Test
    void paintAndFillToolsRefuseLockedHiddenEmptySelectionAndMissingTargetsWithStatus() {
        Document doc = new Document(10, 10);
        PixelImage img = new PixelImage(10, 10);
        Arrays.fill(img.data(), 0xFF445566);
        int[] snapshot = img.data().clone();
        RasterLayer layer = new RasterLayer("Layer", img);
        doc.addLayer(0, layer);
        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);

        List<Tool> mutatingTools = List.of(new BrushTool(), new EraserTool(), new BucketTool());

        // No document
        ctx.document = null;
        for (Tool tool : mutatingTools) {
            ctx.lastStatus = null;
            tool.onPress(press(5.5, 5.5), ctx);
            assertTrue(ctx.lastStatus != null && !ctx.lastStatus.isBlank(), tool.id() + " must report no doc");
        }

        // No active layer
        ctx.document = doc;
        doc.setActiveLayerId(null);
        for (Tool tool : mutatingTools) {
            ctx.lastStatus = null;
            tool.onPress(press(5.5, 5.5), ctx);
            assertTrue(ctx.lastStatus != null && !ctx.lastStatus.isBlank(), tool.id() + " must report no layer");
        }

        // Hidden layer
        doc.setActiveLayerId(layer.id());
        layer.setVisible(false);
        for (Tool tool : mutatingTools) {
            ctx.lastStatus = null;
            tool.onPress(press(5.5, 5.5), ctx);
            tool.onDrag(drag(7.5, 5.5), ctx);
            tool.onRelease(release(7.5, 5.5), ctx);
            assertTrue(ctx.lastStatus != null && ctx.lastStatus.toLowerCase().contains("hidden"), tool.id());
        }

        // Locked layer
        layer.setVisible(true);
        layer.setLocked(true);
        for (Tool tool : mutatingTools) {
            ctx.lastStatus = null;
            tool.onPress(press(5.5, 5.5), ctx);
            tool.onDrag(drag(7.5, 5.5), ctx);
            tool.onRelease(release(7.5, 5.5), ctx);
            assertTrue(ctx.lastStatus != null && ctx.lastStatus.toLowerCase().contains("locked"), tool.id());
        }

        // Empty selection
        layer.setLocked(false);
        doc.setSelection(Selection.empty(10, 10));
        for (Tool tool : mutatingTools) {
            ctx.lastStatus = null;
            tool.onPress(press(5.5, 5.5), ctx);
            tool.onDrag(drag(7.5, 5.5), ctx);
            tool.onRelease(release(7.5, 5.5), ctx);
            assertEquals("Selection is empty.", ctx.lastStatus, tool.id());
        }

        assertEquals(0, history.size());
        assertArrayEquals(snapshot, layer.pixels().data());
    }

    @Test
    void maskBrushAndEraserOnAdjustmentAndGroupLayerMasks() {
        Document doc = new Document(24, 24);
        PixelImage baseImg = new PixelImage(24, 24);
        Arrays.fill(baseImg.data(), 0xFF11AA44);
        RasterLayer base = new RasterLayer("Base", baseImg);
        AdjustmentLayer adj = new AdjustmentLayer("Invert", identityAdjustment(), Map.of());
        Mask adjMask = Mask.filled(24, 24, 0);
        adj.setMask(adjMask);
        GroupLayer group = new GroupLayer("Group");
        Mask groupMask = Mask.filled(24, 24, 255);
        group.setMask(groupMask);

        doc.addLayer(0, base);
        doc.addLayer(1, adj);
        doc.addLayer(2, group);
        doc.setActiveLayerId(adj.id());

        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        ctx.editingLayerMask = true;
        ctx.options().setBrushSize(6.0);
        ctx.options().setBrushHardness(1.0);
        ctx.options().setBrushOpacity(1.0);
        ctx.options().setBrushFlow(1.0);
        ctx.setForegroundArgb(0xFFFFFFFF);

        BrushTool brush = new BrushTool();
        EraserTool eraser = new EraserTool();

        // Cursor overlay displays when editingLayerMask == true on AdjustmentLayer
        brush.onMove(move(10.5, 10.5), ctx);
        assertEquals(1, brush.overlay(ctx).size());

        // Alt+click still samples composite color
        brush.onPress(new ToolEvent(2.5, 2.5, false, true, false, ToolEvent.Button.PRIMARY, 1), ctx);
        brush.onRelease(new ToolEvent(2.5, 2.5, false, true, false, ToolEvent.Button.PRIMARY, 1), ctx);
        assertEquals(0xFF11AA44, ctx.foregroundArgb());

        // Paint white on AdjustmentLayer mask
        ctx.setForegroundArgb(0xFFFFFFFF);
        brush.onPress(press(10.5, 10.5), ctx);
        brush.onDrag(drag(14.5, 10.5), ctx);
        brush.onRelease(release(14.5, 10.5), ctx);
        assertEquals(1, history.size());
        assertEquals("Mask Brush", history.entries().get(history.currentIndex() - 1).label());
        assertEquals(255, adjMask.get(10, 10));
        assertEquals(255, adjMask.get(14, 10));

        // Escape mid-stroke cancels and restores exact mask bytes
        byte[] adjSnapshot = adjMask.data().clone();
        ctx.setForegroundArgb(0xFF000000);
        brush.onPress(press(10.5, 10.5), ctx);
        assertEquals(0, adjMask.get(10, 10));
        brush.onKey(new ToolKey(ToolKey.Code.ESCAPE, false, false, false), ctx);
        assertArrayEquals(adjSnapshot, adjMask.data());
        assertEquals(1, history.size());

        // Eraser on GroupLayer mask reduces bytes to 0 and undoes cleanly
        doc.setActiveLayerId(group.id());
        eraser.onMove(move(12.5, 12.5), ctx);
        assertEquals(1, eraser.overlay(ctx).size());
        eraser.onPress(press(12.5, 12.5), ctx);
        eraser.onRelease(release(12.5, 12.5), ctx);
        assertEquals(2, history.size());
        assertEquals("Mask Eraser", history.entries().get(history.currentIndex() - 1).label());
        assertEquals(0, groupMask.get(12, 12));

        history.undo();
        assertEquals(255, groupMask.get(12, 12));
        history.undo();
        assertEquals(0, adjMask.get(10, 10));
        history.redo();
        assertEquals(255, adjMask.get(10, 10));
    }

    @Test
    void maskBucketFloodFillsContiguousRegionOnAdjustmentAndGroupLayers() {
        Document doc = new Document(12, 12);
        AdjustmentLayer adj = new AdjustmentLayer("Adj", identityAdjustment(), Map.of());
        Mask adjMask = Mask.filled(12, 12, 0);
        // Draw a 255 border around (2..7, 2..7), leaving interior (3..6, 3..6) at 0
        for (int i = 2; i <= 7; i++) {
            adjMask.set(i, 2, 255);
            adjMask.set(i, 7, 255);
            adjMask.set(2, i, 255);
            adjMask.set(7, i, 255);
        }
        adj.setMask(adjMask);

        GroupLayer group = new GroupLayer("Group");
        Mask groupMask = Mask.filled(12, 12, 255);
        group.setMask(groupMask);

        doc.addLayer(0, adj);
        doc.addLayer(1, group);
        doc.setActiveLayerId(adj.id());

        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        ctx.editingLayerMask = true;
        ctx.options().setTolerance(0);
        ctx.options().setContiguous(true);
        // Green (0, 255, 0) -> Rec.709 luminance = round(0.7152 * 255) = 182
        ctx.setForegroundArgb(0xFF00FF00);

        BucketTool bucket = new BucketTool();
        bucket.onPress(press(4.5, 4.5), ctx);

        assertEquals(1, history.size());
        assertEquals("Mask Fill", history.entries().get(history.currentIndex() - 1).label());
        assertEquals(182, adjMask.get(4, 4));
        assertEquals(255, adjMask.get(2, 2)); // border untouched
        assertEquals(0, adjMask.get(0, 0));   // outside border untouched

        // GroupLayer mask fill to black
        doc.setActiveLayerId(group.id());
        ctx.setForegroundArgb(0xFF000000);
        bucket.onPress(press(1.5, 1.5), ctx);
        assertEquals(2, history.size());
        assertEquals(0, groupMask.get(1, 1));

        history.undo();
        assertEquals(255, groupMask.get(1, 1));
        history.undo();
        assertEquals(0, adjMask.get(4, 4));
        history.redo();
        assertEquals(182, adjMask.get(4, 4));
    }

    @Test
    void maskEditingRefusesMissingMaskLockedHiddenNoLayerAndNoDoc() {
        Document doc = new Document(10, 10);
        AdjustmentLayer noMaskLayer = new AdjustmentLayer("NoMask", identityAdjustment(), Map.of());
        doc.addLayer(0, noMaskLayer);
        History history = new History(doc);

        TestToolContext ctx = new TestToolContext(null, history);
        ctx.editingLayerMask = true;
        List<Tool> tools = List.of(new BrushTool(), new EraserTool(), new BucketTool());

        // No open document
        for (Tool tool : tools) {
            ctx.lastStatus = null;
            tool.onPress(press(5.5, 5.5), ctx);
            assertEquals("No open document.", ctx.lastStatus, tool.id());
        }

        // No active layer
        ctx.document = doc;
        doc.setActiveLayerId(null);
        for (Tool tool : tools) {
            ctx.lastStatus = null;
            tool.onPress(press(5.5, 5.5), ctx);
            assertEquals("Select a layer first.", ctx.lastStatus, tool.id());
        }

        // Active layer has no mask
        doc.setActiveLayerId(noMaskLayer.id());
        for (Tool tool : tools) {
            ctx.lastStatus = null;
            tool.onPress(press(5.5, 5.5), ctx);
            assertEquals("Active layer has no mask.", ctx.lastStatus, tool.id());
        }

        // Hidden layer with mask
        Mask mask = Mask.filled(10, 10, 128);
        noMaskLayer.setMask(mask);
        noMaskLayer.setVisible(false);
        for (Tool tool : tools) {
            ctx.lastStatus = null;
            tool.onPress(press(5.5, 5.5), ctx);
            assertEquals("Cannot paint a hidden layer.", ctx.lastStatus, tool.id());
        }

        // Locked layer with mask
        noMaskLayer.setVisible(true);
        noMaskLayer.setLocked(true);
        for (Tool tool : tools) {
            ctx.lastStatus = null;
            tool.onPress(press(5.5, 5.5), ctx);
            assertEquals("Cannot paint a locked layer.", ctx.lastStatus, tool.id());
        }

        assertEquals(0, history.size());
        assertEquals(128, mask.get(5, 5));
    }

    private static Adjustment identityAdjustment() {
        return new Adjustment() {
            @Override
            public String id() {
                return "test";
            }

            @Override
            public int applyPixel(int argb) {
                return argb;
            }
        };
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

    private static ToolEvent move(double x, double y) {
        return new ToolEvent(x, y, false, false, false, ToolEvent.Button.NONE, 0);
    }
}
