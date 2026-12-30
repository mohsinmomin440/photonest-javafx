package com.photonest.tool;

import static org.junit.jupiter.api.Assertions.*;

import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.core.TextLayer;
import com.photonest.core.TextSpec;
import com.photonest.engine.Compositor;
import com.photonest.history.History;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class Phase6ToolsTest {

    private static final class StubContext implements ToolContext {
        final Document doc;
        final History history;
        final ToolOptions options = new ToolOptions();
        final Compositor compositor = new Compositor();
        int fg = 0xFFFF0000;
        int bg = 0xFF0000FF;
        String lastStatus = "";
        Function<TextSpec, Optional<TextSpec>> textPrompter = initial -> Optional.empty();

        StubContext(Document doc) {
            this.doc = doc;
            this.history = new History(doc);
        }

        @Override
        public Document document() {
            return doc;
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
            return fg;
        }

        @Override
        public int backgroundArgb() {
            return bg;
        }

        @Override
        public void setForegroundArgb(int argb) {
            this.fg = argb;
        }

        @Override
        public void setBackgroundArgb(int argb) {
            this.bg = argb;
        }

        @Override
        public void reportStatus(String message) {
            this.lastStatus = message;
        }

        @Override
        public Optional<TextSpec> promptText(TextSpec initial) {
            return textPrompter.apply(initial);
        }
    }

    private static ToolEvent press(double x, double y) {
        return new ToolEvent(x, y, false, false, false, ToolEvent.Button.PRIMARY, 1);
    }

    private static ToolEvent pressShift(double x, double y) {
        return new ToolEvent(x, y, true, false, false, ToolEvent.Button.PRIMARY, 1);
    }

    private static ToolEvent pressAlt(double x, double y) {
        return new ToolEvent(x, y, false, true, false, ToolEvent.Button.PRIMARY, 1);
    }

    private static ToolEvent drag(double x, double y) {
        return new ToolEvent(x, y, false, false, false, ToolEvent.Button.PRIMARY, 0);
    }

    private static ToolEvent dragShift(double x, double y) {
        return new ToolEvent(x, y, true, false, false, ToolEvent.Button.PRIMARY, 0);
    }

    private static ToolEvent release(double x, double y) {
        return new ToolEvent(x, y, false, false, false, ToolEvent.Button.PRIMARY, 0);
    }

    private static Document newDocWithLayer(int w, int h, int fillArgb) {
        Document doc = new Document(w, h);
        PixelImage img = new PixelImage(w, h);
        if (fillArgb != 0) {
            java.util.Arrays.fill(img.data(), fillArgb);
        }
        RasterLayer layer = new RasterLayer("Base", img, 0, 0);
        doc.addLayer(0, layer);
        doc.setActiveLayerId(layer.id());
        return doc;
    }

    private static int pixel(RasterLayer layer, int docX, int docY) {
        int lx = docX - layer.offsetX();
        int ly = docY - layer.offsetY();
        return layer.pixels().data()[ly * layer.pixels().width() + lx];
    }

    private static int countNonTransparent(PixelImage img) {
        int count = 0;
        for (int p : img.data()) {
            if (((p >>> 24) & 0xFF) > 0) {
                count++;
            }
        }
        return count;
    }

    @Test
    void gradientToolLinearRadialSelectionAndUndo() {
        Document doc = newDocWithLayer(20, 10, 0xFF000000);
        RasterLayer layer = (RasterLayer) doc.activeLayer().orElseThrow();
        StubContext ctx = new StubContext(doc);
        ctx.fg = 0xFFFF0000;
        ctx.bg = 0xFF0000FF;

        GradientTool tool = new GradientTool();
        ctx.options.setGradientType(ToolOptions.GradientType.LINEAR);
        ctx.options.setGradientColors(ToolOptions.GradientColors.FG_TO_BG);

        // Linear FG->BG
        tool.onPress(press(0.5, 5.0), ctx);
        tool.onDrag(drag(19.5, 5.0), ctx);
        assertEquals(1, tool.overlay(ctx).size());
        tool.onRelease(release(19.5, 5.0), ctx);

        assertEquals(0xFFFF0000, pixel(layer, 0, 5));
        assertEquals(0xFF0000FF, pixel(layer, 19, 5));
        int mid = pixel(layer, 10, 5);
        assertTrue(((mid >>> 16) & 0xFF) > 100 && (mid & 0xFF) > 100);
        assertTrue(ctx.history.canUndo());

        ctx.history.undo();
        assertEquals(0xFF000000, pixel(layer, 0, 5));
        assertEquals(0xFF000000, pixel(layer, 19, 5));

        // Radial FG->Transparent with selection clipping
        Mask mask = new Mask(20, 10);
        for (int y = 0; y < 10; y++) {
            for (int x = 0; x < 10; x++) {
                mask.data()[y * 20 + x] = (byte) 255;
            }
        }
        doc.setSelection(new Selection(mask));
        ctx.options.setGradientType(ToolOptions.GradientType.RADIAL);
        ctx.options.setGradientColors(ToolOptions.GradientColors.FG_TO_TRANSPARENT);

        tool.onPress(press(5.5, 5.5), ctx);
        tool.onDrag(drag(10.5, 5.5), ctx);
        tool.onRelease(release(10.5, 5.5), ctx);

        assertEquals(0xFFFF0000, pixel(layer, 5, 5));
        assertEquals(0xFF000000, pixel(layer, 15, 5), "Outside selection must stay unchanged");

        // Escape cancels without history entry
        int histBefore = ctx.history.size();
        tool.onPress(press(0, 0), ctx);
        tool.onDrag(dragShift(10, 2), ctx);
        tool.onKey(new ToolKey(ToolKey.Code.ESCAPE, false, false, false), ctx);
        assertTrue(tool.overlay(ctx).isEmpty());
        assertEquals(histBefore, ctx.history.size());
    }

    @Test
    void shapeToolCreatesAllShapeKindsAndSupportsUndo() {
        Document doc = newDocWithLayer(80, 80, 0xFFFFFFFF);
        StubContext ctx = new StubContext(doc);
        ctx.fg = 0xFFFF0000;
        ctx.bg = 0xFF000000;
        ShapeTool tool = new ShapeTool();

        for (ToolOptions.ShapeKind kind : ToolOptions.ShapeKind.values()) {
            ctx.options.setShapeKind(kind);
            tool.onPress(press(10, 10), ctx);
            tool.onDrag(dragShift(50, 30), ctx);
            assertEquals(1, tool.overlay(ctx).size());
            tool.onRelease(release(50, 30), ctx);

            assertEquals(2, doc.layers().size());
            Layer added = doc.layers().get(1);
            assertInstanceOf(RasterLayer.class, added);
            assertTrue(countNonTransparent(((RasterLayer) added).pixels()) > 0);
            ctx.history.undo();
            assertEquals(1, doc.layers().size());
        }
    }

    @Test
    void textToolCreatesAndReEditsTextLayerWithUndo() {
        Document doc = newDocWithLayer(120, 60, 0xFFFFFFFF);
        StubContext ctx = new StubContext(doc);
        TextTool tool = new TextTool();

        // Create new TextLayer
        ctx.textPrompter = initial -> Optional.of(new TextSpec(
                "Hello", "SansSerif", 24.0, 0xFF112233, true, false, TextSpec.Alignment.LEFT));
        tool.onPress(press(10, 10), ctx);

        assertEquals(2, doc.layers().size());
        TextLayer textLayer = assertInstanceOf(TextLayer.class, doc.layers().get(1));
        assertEquals("Hello", textLayer.spec().text());
        assertTrue(countNonTransparent(textLayer.cachedRaster()) > 0);
        assertFalse(tool.overlay(ctx).isEmpty());

        // Re-edit existing TextLayer by clicking inside its bounds
        Rect b = textLayer.bounds();
        ctx.textPrompter = initial -> Optional.of(new TextSpec(
                "World", "SansSerif", 28.0, 0xFF445566, false, true, TextSpec.Alignment.LEFT));
        tool.onPress(press(b.x() + 2.0, b.y() + 2.0), ctx);
        assertEquals("World", textLayer.spec().text());

        // Undo re-edit -> back to "Hello"
        ctx.history.undo();
        assertEquals("Hello", textLayer.spec().text());

        // Undo creation -> removed
        ctx.history.undo();
        assertEquals(1, doc.layers().size());

        // Locked text layer guard
        ctx.history.redo();
        TextLayer restored = (TextLayer) doc.layers().get(1);
        restored.setLocked(true);
        doc.setActiveLayerId(restored.id());
        tool.onPress(press(restored.offsetX() + 2.0, restored.offsetY() + 2.0), ctx);
        assertTrue(ctx.lastStatus.toLowerCase().contains("locked"));
    }

    @Test
    void moveToolMovesAndNudgesTextLayerWithUndo() {
        Document doc = newDocWithLayer(120, 60, 0xFFFFFFFF);
        StubContext ctx = new StubContext(doc);
        TextTool textTool = new TextTool();
        ctx.textPrompter = initial -> Optional.of(new TextSpec(
                "MoveMe", "SansSerif", 20.0, 0xFF000000, false, false, TextSpec.Alignment.LEFT));
        textTool.onPress(press(10, 10), ctx);
        TextLayer textLayer = assertInstanceOf(TextLayer.class, doc.activeLayer().orElseThrow());
        int startX = textLayer.offsetX();
        int startY = textLayer.offsetY();

        MoveTool moveTool = new MoveTool();
        assertEquals(1, moveTool.overlay(ctx).size());
        moveTool.onPress(press(15, 15), ctx);
        moveTool.onDrag(dragShift(25, 20), ctx);
        moveTool.onRelease(release(25, 20), ctx);
        assertEquals(startX + 10, textLayer.offsetX());
        assertEquals(startY + 5, textLayer.offsetY());

        moveTool.onKey(new ToolKey(ToolKey.Code.RIGHT, false, false, false), ctx);
        assertEquals(startX + 11, textLayer.offsetX());

        ctx.history.undo();
        assertEquals(startX + 10, textLayer.offsetX());
        ctx.history.undo();
        assertEquals(startX, textLayer.offsetX());
        assertEquals(startY, textLayer.offsetY());
    }

    @Test
    void cloneToolRequiresSourceNeverCopiesSelfAndSupportsAlignedMode() {
        Document doc = newDocWithLayer(40, 20, 0xFF000000);
        RasterLayer layer = (RasterLayer) doc.activeLayer().orElseThrow();
        // Paint a 5x5 red block at (5..9, 5..9)
        for (int y = 5; y < 10; y++) {
            for (int x = 5; x < 10; x++) {
                layer.pixels().data()[y * 40 + x] = 0xFFFF0000;
            }
        }
        StubContext ctx = new StubContext(doc);
        ctx.options.setBrushSize(6.0);
        ctx.options.setBrushHardness(1.0);
        ctx.options.setSampleAllLayers(false);
        CloneTool tool = new CloneTool();

        // Refuses without source
        tool.onPress(press(20, 7), ctx);
        assertTrue(ctx.lastStatus.toLowerCase().contains("alt+click"));
        assertFalse(ctx.history.canUndo());

        // Alt+click sets source at (7, 7)
        tool.onPress(pressAlt(7.5, 7.5), ctx);
        assertTrue(tool.overlay(ctx).stream().anyMatch(s -> s instanceof OverlayShape.Handle));

        // Stroke starting at (11.5, 7.5) (delta = -4, 0) paints (11,7) red from (7,7),
        // and drags to (15.5, 7.5) where (15,7) samples (11,7) which was BLACK at stroke start!
        ctx.options.setBrushSize(4.0);
        ctx.options.setCloneAligned(false);
        tool.onPress(press(11.5, 7.5), ctx);
        tool.onDrag(drag(15.5, 7.5), ctx);
        tool.onRelease(release(15.5, 7.5), ctx);
        assertEquals(0xFFFF0000, pixel(layer, 11, 7));
        assertEquals(0xFF000000, pixel(layer, 15, 7), "Stroke must not copy its own newly painted pixels");
        assertTrue(ctx.history.canUndo());

        // Non-aligned second stroke starts from original (7.5, 7.5)
        tool.onPress(press(25.5, 7.5), ctx);
        tool.onRelease(release(25.5, 7.5), ctx);
        assertEquals(0xFFFF0000, pixel(layer, 25, 7));

        // Undo both
        ctx.history.undo();
        assertEquals(0xFF000000, pixel(layer, 25, 7));
        ctx.history.undo();
        assertEquals(0xFF000000, pixel(layer, 11, 7));

        // Aligned mode keeps delta across strokes
        ctx.options.setCloneAligned(true);
        tool.onPress(pressAlt(7.5, 7.5), ctx);
        tool.onPress(press(20.5, 7.5), ctx); // delta = (-13, 0)
        tool.onRelease(release(20.5, 7.5), ctx);
        assertEquals(0xFFFF0000, pixel(layer, 20, 7));
        // Second stroke at (22.5, 7.5) with delta (-13, 0) samples (9.5, 7.5) -> red,
        // whereas (28.5, 7.5) samples (15.5, 7.5) -> black!
        tool.onPress(press(28.5, 7.5), ctx);
        tool.onRelease(release(28.5, 7.5), ctx);
        assertEquals(0xFF000000, pixel(layer, 28, 7));
    }

    @Test
    void healingToolSmoothlyMatchesSurroundingBrightnessAndUndoes() {
        Document doc = newDocWithLayer(32, 32, 0xFFE0E0E0);
        RasterLayer layer = (RasterLayer) doc.activeLayer().orElseThrow();
        int[] data = layer.pixels().data();
        // Dark source patch around (6, 6) with brightness 100
        for (int y = 0; y < 14; y++) {
            for (int x = 0; x < 14; x++) {
                data[y * 32 + x] = 0xFF646464;
            }
        }
        // Dark spot to heal at (22, 22) inside bright 224 region
        for (int y = 20; y <= 24; y++) {
            for (int x = 20; x <= 24; x++) {
                data[y * 32 + x] = 0xFF101010;
            }
        }

        StubContext ctx = new StubContext(doc);
        ctx.options.setBrushSize(8.0);
        ctx.options.setBrushHardness(1.0);
        ctx.options.setSampleAllLayers(false);
        HealingTool tool = new HealingTool();

        tool.onPress(pressAlt(6.5, 6.5), ctx);
        tool.onPress(press(22.5, 22.5), ctx);
        tool.onRelease(release(22.5, 22.5), ctx);

        int healedCenter = (pixel(layer, 22, 22) >>> 16) & 0xFF;
        // Source was 100, destination surrounding is 224 -> Poisson healing must lift center close to ~224!
        assertTrue(healedCenter > 190, "Healed pixel should match bright surround, got " + healedCenter);
        assertTrue(ctx.history.canUndo());

        ctx.history.undo();
        assertEquals(0xFF101010, pixel(layer, 22, 22));
    }

    @Test
    void toneToolDodgeBurnBlurAndSmudgeToolWorkWithUndo() {
        Document doc = newDocWithLayer(30, 30, 0xFF808080);
        RasterLayer layer = (RasterLayer) doc.activeLayer().orElseThrow();
        StubContext ctx = new StubContext(doc);
        ctx.options.setBrushSize(6.0);
        ctx.options.setBrushHardness(1.0);
        ctx.options.setRetouchStrength(0.5);

        ToneTool tone = new ToneTool();

        // Dodge brightens
        ctx.options.setToneMode(ToolOptions.ToneMode.DODGE);
        tone.onPress(press(5.5, 5.5), ctx);
        tone.onRelease(release(5.5, 5.5), ctx);
        int dodged = (pixel(layer, 5, 5) >>> 16) & 0xFF;
        assertTrue(dodged > 128, "Dodge should brighten 128 -> " + dodged);

        // Burn darkens
        ctx.options.setToneMode(ToolOptions.ToneMode.BURN);
        tone.onPress(press(15.5, 15.5), ctx);
        tone.onRelease(release(15.5, 15.5), ctx);
        int burned = (pixel(layer, 15, 15) >>> 16) & 0xFF;
        assertTrue(burned < 128, "Burn should darken 128 -> " + burned);

        // Blur softens sharp edge without dark halo
        layer.pixels().data()[20 * 30 + 20] = 0xFFFFFFFF;
        layer.pixels().data()[20 * 30 + 21] = 0x00000000;
        ctx.options.setToneMode(ToolOptions.ToneMode.BLUR);
        tone.onPress(press(20.5, 20.5), ctx);
        tone.onRelease(release(20.5, 20.5), ctx);
        int blurredEdge = pixel(layer, 21, 20);
        assertTrue(((blurredEdge >>> 24) & 0xFF) > 0, "Blur should spread alpha into adjacent transparent pixel");
        assertTrue(((blurredEdge >>> 16) & 0xFF) >= 128, "Premultiplied blur must not introduce dark halo");

        ctx.history.undo(); // undo blur
        ctx.history.undo(); // undo burn
        ctx.history.undo(); // undo dodge
        assertEquals(0xFF808080, pixel(layer, 5, 5));

        // Smudge drags red block rightward into gray
        for (int y = 8; y < 14; y++) {
            for (int x = 2; x < 7; x++) {
                layer.pixels().data()[y * 30 + x] = 0xFFFF0000;
            }
        }
        SmudgeTool smudge = new SmudgeTool();
        ctx.options.setRetouchStrength(0.8);
        smudge.onPress(press(4.5, 10.5), ctx);
        smudge.onDrag(drag(12.5, 10.5), ctx);
        smudge.onRelease(release(12.5, 10.5), ctx);

        int smudged = pixel(layer, 9, 10);
        int r = (smudged >>> 16) & 0xFF;
        int g = (smudged >>> 8) & 0xFF;
        assertTrue(r > g + 20, "Smudge should drag red color rightward: r=" + r + ", g=" + g);
        ctx.history.undo();
        assertEquals(0xFF808080, pixel(layer, 9, 10));
    }

    @Test
    void lockedAndHiddenLayerGuardsRefuseAllPixelTools() {
        Document doc = newDocWithLayer(20, 20, 0xFF808080);
        RasterLayer layer = (RasterLayer) doc.activeLayer().orElseThrow();
        StubContext ctx = new StubContext(doc);

        List<Tool> pixelTools = List.of(
                new GradientTool(), new CloneTool(), new HealingTool(), new ToneTool(), new SmudgeTool());

        layer.setLocked(true);
        for (Tool tool : pixelTools) {
            ctx.lastStatus = "";
            tool.onPress(press(5, 5), ctx);
            assertTrue(ctx.lastStatus.toLowerCase().contains("locked"),
                    tool.id() + " should report locked layer");
        }

        layer.setLocked(false);
        layer.setVisible(false);
        for (Tool tool : pixelTools) {
            ctx.lastStatus = "";
            tool.onPress(press(5, 5), ctx);
            assertTrue(ctx.lastStatus.toLowerCase().contains("hidden"),
                    tool.id() + " should report hidden layer");
        }
        assertFalse(ctx.history.canUndo());
    }
}
