package com.photonest.engine;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.LayerStyle;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.TextLayer;
import com.photonest.core.TextSpec;
import com.photonest.history.DocumentStateEdit;
import com.photonest.history.History;
import com.photonest.history.LayerPropertyEdit;
import com.photonest.history.LayerStructureEdit;
import com.photonest.history.PixelPatchEdit;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class LayerStyleTest {

    private static final LayerStyle SHADOW = new LayerStyle(
            true, 0xFF000000, 0.8, 20, 12, 6,
            false, 0xFF00FF00, 2,
            false, 0xFF0000FF, 0.6, 3);
    private static final LayerStyle ALL_EFFECTS = new LayerStyle(
            true, 0xFF000000, 0.8, 9, -11, 5,
            true, 0xFF00FF00, 3,
            true, 0xFF0000FF, 0.6, 8);

    @Test
    void rendersDropShadowStrokeGlowWithoutMutatingSourceAndUndoesCleanly() {
        Document doc = new Document(30, 30);
        PixelImage img = new PixelImage(10, 10);
        Arrays.fill(img.data(), 0xFFFF0000);
        RasterLayer layer = new RasterLayer("Box", img, 10, 10);
        doc.addLayer(0, layer);
        doc.setActiveLayerId(layer.id());

        History history = new History(doc);
        LayerStyle styled = new LayerStyle(
                true, 0xFF000000, 0.8, 3, 3, 2,
                true, 0xFF00FF00, 2,
                true, 0xFF0000FF, 0.6, 3);
        history.execute(LayerPropertyEdit.style(layer.id(), LayerStyle.NONE, styled));

        PixelImage out = new PixelImage(30, 30);
        new Compositor().composite(doc, doc.bounds(), out);

        // Center remains opaque red; outside (e.g. 9,9 adjacent stroke) has non-zero alpha
        assertEquals(0xFFFF0000, out.data()[15 * 30 + 15]);
        assertTrue((out.data()[12 * 30 + 9] >>> 24) > 0);
        assertEquals(0xFFFF0000, layer.pixels().data()[0]);

        history.undo();
        assertEquals(LayerStyle.NONE, layer.style());
        PixelImage unstyledOut = new PixelImage(30, 30);
        new Compositor().composite(doc, doc.bounds(), unstyledOut);
        assertEquals(0, unstyledOut.data()[12 * 30 + 9]);
    }

    @Test
    void wholeDocumentEditsKeepLayerStyles() {
        Function<Document, List<DocumentStateEdit>> edits = doc -> List.of(
                DocumentStateEdit.crop(doc, new Rect(5, 5, 60, 50)),
                DocumentStateEdit.resizeImage(doc, 40, 40, Resampler.Method.BILINEAR, null),
                DocumentStateEdit.resizeCanvas(doc, 120, 110, 10, 10, 0),
                DocumentStateEdit.transformOrtho("Rotate", doc, AffineTransformer.OrthoTransform.ROTATE_90_CW));
        for (int i = 0; i < 4; i++) {
            Document doc = new Document(80, 80);
            RasterLayer raster = new RasterLayer("Box", solid(20, 20), 10, 10);
            raster.setStyle(ALL_EFFECTS);
            TextLayer text = new TextLayer("Text", TextSpec.defaults(), solid(20, 10), 20, 20);
            text.setStyle(SHADOW);
            GroupLayer group = new GroupLayer("Group");
            group.addChild(0, text);
            doc.addLayer(0, raster);
            doc.addLayer(1, group);
            History history = new History(doc);

            DocumentStateEdit edit = edits.apply(doc).get(i);
            history.execute(edit);
            assertStyles(doc, edit.label());
            history.undo();
            assertStyles(doc, "undo " + edit.label());
            history.redo();
            assertStyles(doc, "redo " + edit.label());
        }
    }

    private static void assertStyles(Document doc, String step) {
        assertEquals(ALL_EFFECTS, doc.layers().get(0).style(), step);
        assertEquals(SHADOW, ((GroupLayer) doc.layers().get(1)).children().get(0).style(), step);
    }

    @Test
    void dirtyRedrawAfterEveryEditEqualsFullRedraw() {
        for (LayerStyle style : List.of(SHADOW, ALL_EFFECTS, radiusOne())) {
            Document doc = new Document(120, 100);
            RasterLayer layer = new RasterLayer("Painted", new PixelImage(120, 100), 0, 0);
            layer.setStyle(style);
            doc.addLayer(0, layer);
            History history = new History(doc);
            Compositor compositor = new Compositor();
            PixelImage screen = compositor.compositeFull(doc);
            doc.addListener((dirty, kind) -> compositor.composite(doc, dirty, screen));

            Runnable check = () -> assertArrayEquals(compositor.compositeFull(doc).data(), screen.data());
            history.execute(new PixelPatchEdit(
                    "Paint", layer.id(), new Rect(30, 30, 20, 20), new PixelImage(20, 20), solid(20, 20)));
            check.run();

            RasterLayer added = new RasterLayer("Added", solid(15, 15), 70, 20);
            added.setStyle(style);
            history.execute(LayerStructureEdit.addLayer(1, added, null));
            check.run();
            history.execute(LayerPropertyEdit.offset(added.id(), 70, 20, 50, 60));
            check.run();
            // Completely outside the document, while its shadow still falls inside.
            history.execute(LayerPropertyEdit.offset(added.id(), 50, 60, -16, 40));
            check.run();
            history.execute(LayerPropertyEdit.visibility(added.id(), true, false));
            check.run();
            while (history.canUndo()) {
                history.undo();
                check.run();
            }
            while (history.canRedo()) {
                history.redo();
                check.run();
            }
        }
    }

    @Test
    void renderedRegionEqualsSameRegionOfFullRender() {
        Random random = new Random(42);
        PixelImage source = new PixelImage(60, 50);
        for (int i = 0; i < source.data().length; i++) {
            source.data()[i] = random.nextInt(4) == 0 ? random.nextInt() : 0;
        }
        for (LayerStyle style : List.of(SHADOW, ALL_EFFECTS, radiusOne())) {
            LayerStyleRenderer.StyledBitmap full =
                    LayerStyleRenderer.render(source, 20, 20, style, new Rect(-500, -500, 1000, 1000));
            for (int i = 0; i < 40; i++) {
                Rect clip = new Rect(
                        random.nextInt(-10, 100), random.nextInt(-10, 90), random.nextInt(1, 40), random.nextInt(1, 40));
                LayerStyleRenderer.StyledBitmap part = LayerStyleRenderer.render(source, 20, 20, style, clip);
                assertEquals(full.bounds().intersect(clip), part.bounds());
                for (int y = part.bounds().y(); y < part.bounds().bottom(); y++) {
                    for (int x = part.bounds().x(); x < part.bounds().right(); x++) {
                        assertEquals(pixelAt(full, x, y), pixelAt(part, x, y), clip + " at " + x + "," + y);
                    }
                }
            }
        }
    }

    @Test
    void smallRedrawOfLargeStyledLayerDoesNotRenderWholeLayer() {
        PixelImage large = new PixelImage(1920, 1080);
        LayerStyleRenderer.StyledBitmap part =
                LayerStyleRenderer.render(large, 0, 0, SHADOW, new Rect(500, 500, 100, 100));
        int side = 100 + 2 * LayerStyle.blurReach(SHADOW.shadowRadius());
        assertEquals(side, part.pixels().width());
        assertEquals(side, part.pixels().height());
    }

    private static int pixelAt(LayerStyleRenderer.StyledBitmap bitmap, int x, int y) {
        return bitmap.pixels().data()[(y - bitmap.offsetY()) * bitmap.pixels().width() + x - bitmap.offsetX()];
    }

    private static PixelImage solid(int width, int height) {
        PixelImage image = new PixelImage(width, height);
        Arrays.fill(image.data(), 0xFFFF0000);
        return image;
    }

    /** Radius 1 is the case where the blur reaches farther than the bitmap's own padding. */
    private static LayerStyle radiusOne() {
        return new LayerStyle(
                true, 0xFF000000, 0.8, -7, 5, 1,
                false, 0xFF00FF00, 2,
                true, 0xFF0000FF, 0.6, 1);
    }
}
