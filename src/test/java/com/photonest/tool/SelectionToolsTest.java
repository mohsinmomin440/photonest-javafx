package com.photonest.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.Compositor;
import com.photonest.history.History;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * State-machine tests for {@link MarqueeTool}, {@link LassoTool}, {@link PolygonLassoTool},
 * and {@link MagicWandTool} driven via {@link ToolEvent} and {@link ToolKey} sequences.
 */
class SelectionToolsTest {

    private static final class TestToolContext implements ToolContext {
        Document document;
        History history;
        final ToolOptions options = new ToolOptions();
        final Compositor compositor = new Compositor();
        int foregroundArgb = 0xFFFF0000;
        int backgroundArgb = 0xFFFFFFFF;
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
    }

    @Test
    void marqueeSupportsRectangleEllipseShiftConstraintModesFeatherDeselectAndCancel() {
        Document doc = new Document(30, 30);
        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        MarqueeTool marquee = new MarqueeTool();
        assertEquals("marquee", marquee.id());

        // 1. Rectangular NEW marquee + overlay + undo/redo
        ctx.options().setMarqueeShape(ToolOptions.MarqueeShape.RECTANGLE);
        ctx.options().setSelectionMode(ToolOptions.SelectionMode.NEW);
        ctx.options().setFeatherRadius(0.0);

        marquee.onPress(press(2.0, 4.0), ctx);
        marquee.onDrag(drag(10.0, 12.0), ctx);
        assertEquals(
                List.of(new OverlayShape.Rectangle(2.0, 4.0, 8.0, 8.0, OverlayShape.Style.PRIMARY)),
                marquee.overlay(ctx));
        marquee.onRelease(release(10.0, 12.0), ctx);
        assertTrue(marquee.overlay(ctx).isEmpty());
        assertEquals(1, history.size());
        assertEquals(new Rect(2, 4, 8, 8), doc.selection().bounds());
        assertEquals(255, doc.selection().coverage(5, 8));
        assertEquals(0, doc.selection().coverage(10, 8));

        history.undo();
        assertNull(doc.selection());
        history.redo();
        assertEquals(new Rect(2, 4, 8, 8), doc.selection().bounds());

        // 2. Shift square constraint preserving negative drag quadrant + ADD mode
        ctx.options().setSelectionMode(ToolOptions.SelectionMode.ADD);
        marquee.onPress(new ToolEvent(20.0, 20.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        marquee.onDrag(new ToolEvent(14.0, 17.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        assertEquals(
                List.of(new OverlayShape.Rectangle(14.0, 14.0, 6.0, 6.0, OverlayShape.Style.PRIMARY)),
                marquee.overlay(ctx));
        marquee.onRelease(new ToolEvent(14.0, 17.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        assertEquals(2, history.size());
        assertEquals(255, doc.selection().coverage(5, 8));
        assertEquals(255, doc.selection().coverage(15, 15));
        assertEquals(255, doc.selection().coverage(19, 19));
        assertEquals(0, doc.selection().coverage(13, 15));

        // 3. Elliptical SUBTRACT mode (with Shift circle constraint)
        ctx.options().setMarqueeShape(ToolOptions.MarqueeShape.ELLIPSE);
        ctx.options().setSelectionMode(ToolOptions.SelectionMode.SUBTRACT);
        marquee.onPress(new ToolEvent(14.0, 14.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        marquee.onDrag(new ToolEvent(20.0, 16.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        assertEquals(
                List.of(new OverlayShape.Ellipse(17.0, 17.0, 3.0, 3.0, OverlayShape.Style.PRIMARY)),
                marquee.overlay(ctx));
        marquee.onRelease(new ToolEvent(20.0, 16.0, true, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        assertEquals(3, history.size());
        assertEquals(0, doc.selection().coverage(17, 17));
        assertEquals(255, doc.selection().coverage(14, 14)); // circle corner left intact

        // 4. INTERSECT mode
        ctx.options().setMarqueeShape(ToolOptions.MarqueeShape.RECTANGLE);
        ctx.options().setSelectionMode(ToolOptions.SelectionMode.INTERSECT);
        marquee.onPress(press(0.0, 0.0), ctx);
        marquee.onDrag(drag(10.0, 10.0), ctx);
        marquee.onRelease(release(10.0, 10.0), ctx);
        assertEquals(4, history.size());
        assertEquals(new Rect(2, 4, 8, 6), doc.selection().bounds());

        // 5. Escape cancel mid-drag leaves selection and history untouched
        Selection beforeEscape = doc.selection();
        marquee.onPress(press(1.0, 1.0), ctx);
        marquee.onDrag(drag(25.0, 25.0), ctx);
        assertFalse(marquee.overlay(ctx).isEmpty());
        marquee.onKey(key(ToolKey.Code.ESCAPE), ctx);
        assertTrue(marquee.overlay(ctx).isEmpty());
        assertEquals(4, history.size());
        assertEquals(beforeEscape, doc.selection());

        // 6. Click without drag (< 1x1) in NEW mode deselects via one SelectionEdit
        ctx.options().setSelectionMode(ToolOptions.SelectionMode.NEW);
        marquee.onPress(press(5.0, 5.0), ctx);
        marquee.onRelease(release(5.2, 5.2), ctx);
        assertEquals(5, history.size());
        assertNull(doc.selection());

        // Clicking again when selection is already null creates 0 edits
        marquee.onPress(press(5.0, 5.0), ctx);
        marquee.onRelease(release(5.0, 5.0), ctx);
        assertEquals(5, history.size());

        // 7. Feathered ellipse produces soft edge coverage
        ctx.options().setMarqueeShape(ToolOptions.MarqueeShape.ELLIPSE);
        ctx.options().setFeatherRadius(2.0);
        marquee.onPress(press(6.0, 6.0), ctx);
        marquee.onDrag(drag(22.0, 22.0), ctx);
        marquee.onRelease(release(22.0, 22.0), ctx);
        assertEquals(6, history.size());
        int rim = doc.selection().coverage(6, 14);
        assertTrue(rim > 0 && rim < 255, "Expected feathered ellipse edge in 1..254, got " + rim);
        assertEquals(255, doc.selection().coverage(14, 14));
    }

    @Test
    void lassoAutoClosesSupportsCancelAndHandlesShortGestures() {
        Document doc = new Document(24, 24);
        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        LassoTool lasso = new LassoTool();
        assertEquals("lasso", lasso.id());

        // Drag triangle with >= 1.5 px vertex spacing
        lasso.onPress(press(4.0, 4.0), ctx);
        lasso.onDrag(drag(4.5, 4.5), ctx); // < 1.5 px, filtered
        lasso.onDrag(drag(20.0, 4.0), ctx);
        lasso.onDrag(drag(12.0, 20.0), ctx);
        List<OverlayShape> duringDrag = lasso.overlay(ctx);
        assertEquals(1, duringDrag.size());
        assertTrue(duringDrag.get(0) instanceof OverlayShape.Polyline poly && !poly.closed() && poly.points().size() == 3);

        lasso.onRelease(release(12.0, 20.0), ctx);
        assertTrue(lasso.overlay(ctx).isEmpty());
        assertEquals(1, history.size());
        Selection tri = doc.selection();
        assertNotNull(tri);
        assertEquals(255, tri.coverage(12, 10));
        assertEquals(0, tri.coverage(2, 2));

        // Escape mid-drag aborts cleanly
        lasso.onPress(press(1.0, 1.0), ctx);
        lasso.onDrag(drag(10.0, 1.0), ctx);
        lasso.onDrag(drag(10.0, 10.0), ctx);
        lasso.onKey(key(ToolKey.Code.ESCAPE), ctx);
        assertTrue(lasso.overlay(ctx).isEmpty());
        assertEquals(1, history.size());
        assertEquals(tri, doc.selection());

        // Tab switch mid-drag + cancel restores nothing and leaves selection intact
        lasso.onPress(press(2.0, 2.0), ctx);
        lasso.onDrag(drag(15.0, 2.0), ctx);
        ctx.document = new Document(10, 10);
        lasso.cancel(ctx);
        assertTrue(lasso.overlay(ctx).isEmpty());
        ctx.document = doc;
        assertEquals(tri, doc.selection());

        // Fewer than 3 vertices in NEW mode clears existing non-null selection
        ctx.options().setSelectionMode(ToolOptions.SelectionMode.NEW);
        lasso.onPress(press(2.0, 2.0), ctx);
        lasso.onRelease(release(2.5, 2.5), ctx);
        assertEquals(2, history.size());
        assertNull(doc.selection());

        history.undo();
        assertEquals(tri, doc.selection());
    }

    @Test
    void polygonLassoSupportsEnterDoubleClickCloseToStartBackspaceAndEscape() {
        Document doc = new Document(30, 30);
        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        PolygonLassoTool polyTool = new PolygonLassoTool();
        assertEquals("polygon_lasso", polyTool.id());

        // 1. Multi-click + hover overlay + Backspace + Enter close
        polyTool.onPress(press(4.0, 4.0), ctx);
        polyTool.onRelease(release(4.0, 4.0), ctx);
        polyTool.onPress(press(24.0, 4.0), ctx);
        polyTool.onRelease(release(24.0, 4.0), ctx);
        polyTool.onPress(press(28.0, 28.0), ctx); // wrong vertex, remove with Backspace
        polyTool.onRelease(release(28.0, 28.0), ctx);
        polyTool.onKey(key(ToolKey.Code.BACKSPACE), ctx);

        polyTool.onPress(press(14.0, 24.0), ctx);
        polyTool.onRelease(release(14.0, 24.0), ctx);
        polyTool.onMove(move(8.0, 14.0), ctx);

        List<OverlayShape> overlay = polyTool.overlay(ctx);
        assertTrue(overlay.stream().anyMatch(s -> s instanceof OverlayShape.Polyline p
                && p.points().size() == 4
                && p.closed()));
        long handleCount = overlay.stream()
                .filter(s -> s instanceof OverlayShape.Handle h && h.kind() == OverlayShape.Handle.Kind.SQUARE)
                .count();
        assertEquals(3, handleCount);

        polyTool.onKey(key(ToolKey.Code.ENTER), ctx);
        assertTrue(polyTool.overlay(ctx).isEmpty());
        assertEquals(1, history.size());
        assertEquals(255, doc.selection().coverage(14, 12));
        assertEquals(0, doc.selection().coverage(2, 2));

        // 2. Close by clicking within 6.0 px of first vertex (with ADD mode)
        ctx.options().setSelectionMode(ToolOptions.SelectionMode.ADD);
        polyTool.onPress(press(2.0, 20.0), ctx);
        polyTool.onRelease(release(2.0, 20.0), ctx);
        polyTool.onPress(press(10.0, 20.0), ctx);
        polyTool.onRelease(release(10.0, 20.0), ctx);
        polyTool.onPress(press(6.0, 28.0), ctx);
        polyTool.onRelease(release(6.0, 28.0), ctx);
        polyTool.onPress(press(5.0, 23.0), ctx); // distance to (2,20) is sqrt(18) ~= 4.24 <= 6.0
        polyTool.onRelease(release(5.0, 23.0), ctx);
        assertEquals(2, history.size());
        assertEquals(255, doc.selection().coverage(6, 23));
        assertEquals(255, doc.selection().coverage(14, 12));

        // 3. Close by double-click (clickCount >= 2) with SUBTRACT mode
        ctx.options().setSelectionMode(ToolOptions.SelectionMode.SUBTRACT);
        polyTool.onPress(press(10.0, 8.0), ctx);
        polyTool.onRelease(release(10.0, 8.0), ctx);
        polyTool.onPress(press(18.0, 8.0), ctx);
        polyTool.onRelease(release(18.0, 8.0), ctx);
        polyTool.onPress(new ToolEvent(14.0, 16.0, false, false, false, ToolEvent.Button.PRIMARY, 2), ctx);
        polyTool.onRelease(new ToolEvent(14.0, 16.0, false, false, false, ToolEvent.Button.PRIMARY, 2), ctx);
        assertEquals(3, history.size());
        assertEquals(0, doc.selection().coverage(14, 11));

        // 4. Backspace down to <= 1 vertex cancels cleanly, and Escape cancels cleanly
        Selection snapshot = doc.selection();
        polyTool.onPress(press(2.0, 2.0), ctx);
        polyTool.onRelease(release(2.0, 2.0), ctx);
        polyTool.onKey(key(ToolKey.Code.BACKSPACE), ctx);
        assertTrue(polyTool.overlay(ctx).isEmpty());

        polyTool.onPress(press(2.0, 2.0), ctx);
        polyTool.onPress(press(10.0, 2.0), ctx);
        polyTool.onKey(key(ToolKey.Code.ESCAPE), ctx);
        assertTrue(polyTool.overlay(ctx).isEmpty());
        assertEquals(3, history.size());
        assertEquals(snapshot, doc.selection());
    }

    @Test
    void magicWandSupportsContiguousNonContiguousSampleAllLayersAndAllFourModes() {
        Document doc = new Document(6, 4);
        PixelImage bottomImg = new PixelImage(6, 4);
        int blue = 0xFF0000FF;
        int wall = 0xFFFFFFFF;
        int green = 0xFF00FF00;
        Arrays.fill(bottomImg.data(), blue);
        RasterLayer bottom = new RasterLayer("Bottom", bottomImg);

        // Top layer has two blue islands separated by a white wall on left/right, plus green pixel at (5,3),
        // and is offset by (1, 0) with a smaller width (5x4) so doc x=0 falls outside top layer!
        PixelImage topImg = new PixelImage(5, 4);
        System.arraycopy(new int[] {
                blue, wall, blue, blue, green,
                blue, wall, blue, wall, green,
                blue, wall, blue, blue, green,
                wall, wall, wall, wall, green
        }, 0, topImg.data(), 0, 20);
        RasterLayer top = new RasterLayer("Top", topImg, 1, 0);

        doc.addLayer(0, bottom);
        doc.addLayer(1, top);
        doc.setActiveLayerId(top.id());
        History history = new History(doc);
        TestToolContext ctx = new TestToolContext(doc, history);
        MagicWandTool wand = new MagicWandTool();
        assertEquals("magic_wand", wand.id());

        // 1. Contiguous + sampleAllLayers=true at (1, 0) blue island: doc x=0 (bottom blue) IS connected!
        ctx.options().setContiguous(true);
        ctx.options().setSampleAllLayers(true);
        ctx.options().setTolerance(0);
        ctx.options().setSelectionMode(ToolOptions.SelectionMode.NEW);

        wand.onPress(press(1.5, 0.5), ctx);
        assertEquals(1, history.size());
        assertEquals(255, doc.selection().coverage(0, 0));
        assertEquals(255, doc.selection().coverage(1, 0));
        assertEquals(255, doc.selection().coverage(0, 3)); // bottom blue reaches (0,3)
        assertEquals(0, doc.selection().coverage(3, 0));   // separated by white wall at x=2

        // 2. Non-contiguous + sampleAllLayers=false on active offset layer at (1, 0):
        // Selects both left & right blue islands on top layer, NOT x=0 (transparent on top)!
        ctx.options().setContiguous(false);
        ctx.options().setSampleAllLayers(false);
        wand.onPress(press(1.5, 0.5), ctx);
        assertEquals(2, history.size());
        assertEquals(0, doc.selection().coverage(0, 0));
        assertEquals(255, doc.selection().coverage(1, 0));
        assertEquals(255, doc.selection().coverage(3, 0));

        // 3. ADD green column at (5, 0)
        ctx.options().setSelectionMode(ToolOptions.SelectionMode.ADD);
        ctx.options().setContiguous(true);
        wand.onPress(press(5.5, 0.5), ctx);
        assertEquals(3, history.size());
        assertEquals(255, doc.selection().coverage(1, 0));
        assertEquals(255, doc.selection().coverage(5, 3));

        // 4. SUBTRACT green column
        ctx.options().setSelectionMode(ToolOptions.SelectionMode.SUBTRACT);
        wand.onPress(press(5.5, 0.5), ctx);
        assertEquals(4, history.size());
        assertEquals(0, doc.selection().coverage(5, 3));
        assertEquals(255, doc.selection().coverage(1, 0));

        // 5. INTERSECT with left blue island only (contiguous at (1, 0))
        ctx.options().setSelectionMode(ToolOptions.SelectionMode.INTERSECT);
        wand.onPress(press(1.5, 0.5), ctx);
        assertEquals(5, history.size());
        assertEquals(255, doc.selection().coverage(1, 0));
        assertEquals(0, doc.selection().coverage(3, 0));

        // 6. Tolerance matching on bottom blue vs top green-ish pixel & out-of-bounds guard
        doc.setActiveLayerId(bottom.id());
        ctx.options().setSampleAllLayers(false);
        ctx.options().setSelectionMode(ToolOptions.SelectionMode.NEW);
        ctx.options().setTolerance(255);
        wand.onPress(press(0.5, 0.5), ctx);
        assertEquals(6, history.size());
        assertEquals(new Rect(0, 0, 6, 4), doc.selection().bounds());

        ctx.lastStatus = null;
        wand.onPress(press(-2.0, 1.0), ctx);
        assertEquals("Click inside the image to select.", ctx.lastStatus);
        assertEquals(6, history.size());

        // 7. Missing active layer guard when sampleAllLayers=false
        doc.setActiveLayerId(null);
        ctx.lastStatus = null;
        wand.onPress(press(1.5, 0.5), ctx);
        assertEquals("No active layer selected.", ctx.lastStatus);
        assertEquals(6, history.size());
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

    private static ToolKey key(ToolKey.Code code) {
        return new ToolKey(code, false, false, false);
    }
}
