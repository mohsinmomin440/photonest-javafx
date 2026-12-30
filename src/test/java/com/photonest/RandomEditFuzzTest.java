package com.photonest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Adjustment;
import com.photonest.core.AdjustmentLayer;
import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Guide;
import com.photonest.core.Layer;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.core.TextLayer;
import com.photonest.core.TextSpec;
import com.photonest.engine.AffineTransformer;
import com.photonest.engine.TextRasterizer;
import com.photonest.history.DocumentStateEdit;
import com.photonest.history.GuidesEdit;
import com.photonest.history.History;
import com.photonest.history.LayerPropertyEdit;
import com.photonest.history.LayerStructureEdit;
import com.photonest.history.MaskEdit;
import com.photonest.history.PixelPatchEdit;
import com.photonest.history.SelectionEdit;
import com.photonest.tool.StrokeEngine;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Phase 8 verification: applies 200 deterministic random undoable edits across all edit types,
 * undoes all 200 and verifies bit-for-bit match with the initial document, then redoes all 200
 * and verifies bit-for-bit match with the final document.
 */
class RandomEditFuzzTest {

    private static final int TARGET_EDITS = 200;
    private static final long SEED = 42L;

    @Test
    void twoHundredRandomEditsUndoAndRedoBitIdentical() {
        Document doc = new Document(128, 128);
        PixelImage basePixels = new PixelImage(128, 128);
        Arrays.fill(basePixels.data(), 0xFF224466);
        RasterLayer base = new RasterLayer("Base", basePixels);
        doc.addLayer(0, base);
        doc.setActiveLayerId(base.id());

        TextSpec initialSpec = new TextSpec("Start", "SansSerif", 18.0, 0xFFFFFFFF, false, false, TextSpec.Alignment.LEFT);
        TextLayer initialText = new TextLayer("Title", initialSpec, TextRasterizer.rasterize(initialSpec), 8, 8);
        doc.addLayer(1, initialText);

        History history = new History(doc, 256L * 1024L * 1024L, 250);
        DocumentSnapshot initialSnapshot = DocumentSnapshot.capture(doc);

        Random rng = new Random(SEED);
        int guard = 0;
        while (history.size() < TARGET_EDITS && guard < 2000) {
            guard++;
            applyRandomEdit(doc, history, rng, history.size());
        }
        assertEquals(TARGET_EDITS, history.size(), "Expected exactly 200 edits recorded");
        assertEquals(TARGET_EDITS, history.currentIndex());

        DocumentSnapshot finalSnapshot = DocumentSnapshot.capture(doc);

        // Undo all 200 edits
        for (int i = 0; i < TARGET_EDITS; i++) {
            assertTrue(history.canUndo(), "Should be able to undo at step " + i);
            history.undo();
        }
        assertFalse(history.canUndo());
        assertEquals(0, history.currentIndex());
        assertSnapshotEquals(initialSnapshot, DocumentSnapshot.capture(doc), "after undoing all 200 edits");

        // Redo all 200 edits
        for (int i = 0; i < TARGET_EDITS; i++) {
            assertTrue(history.canRedo(), "Should be able to redo at step " + i);
            history.redo();
        }
        assertFalse(history.canRedo());
        assertEquals(TARGET_EDITS, history.currentIndex());
        assertSnapshotEquals(finalSnapshot, DocumentSnapshot.capture(doc), "after redoing all 200 edits");
    }

    private static void applyRandomEdit(Document doc, History history, Random rng, int step) {
        int op = rng.nextInt(12);
        switch (op) {
            case 0 -> applyPixelPatch(doc, history, rng);
            case 1 -> applyBrushStroke(doc, history, rng);
            case 2 -> applyAddLayer(doc, history, rng, step);
            case 3 -> applyDeleteLayer(doc, history, rng);
            case 4 -> applyReorderLayer(doc, history, rng);
            case 5 -> applyRenameLayer(doc, history, rng, step);
            case 6 -> applyOpacityAndBlend(doc, history, rng);
            case 7 -> applyMaskEdit(doc, history, rng);
            case 8 -> applyTextEdit(doc, history, rng, step);
            case 9 -> applyGuidesEdit(doc, history, rng);
            case 10 -> applySelectionEdit(doc, history, rng);
            case 11 -> applyDocStateEdit(doc, history, rng);
            default -> throw new IllegalStateException("Unexpected op: " + op);
        }
    }

    private static void applyPixelPatch(Document doc, History history, Random rng) {
        List<RasterLayer> rasters = rasterLayers(doc);
        if (rasters.isEmpty()) {
            return;
        }
        RasterLayer target = rasters.get(rng.nextInt(rasters.size()));
        int w = target.pixels().width();
        int h = target.pixels().height();
        if (w <= 0 || h <= 0) {
            return;
        }
        int rx = rng.nextInt(w);
        int ry = rng.nextInt(h);
        int rw = 1 + rng.nextInt(Math.max(1, Math.min(24, w - rx)));
        int rh = 1 + rng.nextInt(Math.max(1, Math.min(24, h - ry)));
        Rect region = new Rect(rx, ry, rw, rh);
        PixelImage before = target.pixels().copyRegion(region);
        PixelImage after = new PixelImage(rw, rh);
        int argb = (0x80 + rng.nextInt(128)) << 24 | rng.nextInt(0x1000000);
        Arrays.fill(after.data(), argb);
        history.execute(new PixelPatchEdit("Fuzz Patch", target.id(), region, before, after));
    }

    private static void applyBrushStroke(Document doc, History history, Random rng) {
        List<RasterLayer> rasters = rasterLayers(doc);
        if (rasters.isEmpty()) {
            return;
        }
        RasterLayer target = rasters.get(rng.nextInt(rasters.size()));
        if (target.locked()) {
            return;
        }
        // Temporarily clear selection if empty so stroke is likely to modify pixels
        StrokeEngine engine = new StrokeEngine();
        double x0 = rng.nextDouble() * doc.width();
        double y0 = rng.nextDouble() * doc.height();
        double x1 = rng.nextDouble() * doc.width();
        double y1 = rng.nextDouble() * doc.height();
        int argb = 0xFF000000 | rng.nextInt(0x1000000);
        StrokeEngine.Mode mode = rng.nextBoolean() ? StrokeEngine.Mode.BRUSH : StrokeEngine.Mode.ERASER;
        engine.begin(doc, target, mode, argb, 8.0 + rng.nextInt(16), 0.5, 0.85, 1.0, x0, y0);
        engine.strokeTo(x1, y1);
        engine.finish(history, "Fuzz Stroke");
    }

    private static void applyAddLayer(Document doc, History history, Random rng, int step) {
        int idx = rng.nextInt(doc.layerCount() + 1);
        Layer layer;
        if (rng.nextInt(4) == 0) {
            TextSpec spec = new TextSpec(
                    "L" + step, "SansSerif", 14.0 + rng.nextInt(10), 0xFF112233, rng.nextBoolean(), false, TextSpec.Alignment.LEFT);
            layer = new TextLayer("Text " + step, spec, TextRasterizer.rasterize(spec), rng.nextInt(16), rng.nextInt(16));
        } else {
            PixelImage px = new PixelImage(doc.width(), doc.height());
            if (rng.nextBoolean()) {
                Arrays.fill(px.data(), (0xFF << 24) | rng.nextInt(0x1000000));
            }
            layer = new RasterLayer("Layer " + step, px);
        }
        history.execute(LayerStructureEdit.addLayer(idx, layer, doc.activeLayerId()));
    }

    private static void applyDeleteLayer(Document doc, History history, Random rng) {
        if (doc.layerCount() <= 1) {
            return;
        }
        int idx = rng.nextInt(doc.layerCount());
        Layer removed = doc.layer(idx);
        history.execute(LayerStructureEdit.removeLayer(idx, removed, doc.activeLayerId()));
    }

    private static void applyReorderLayer(Document doc, History history, Random rng) {
        if (doc.layerCount() <= 1) {
            return;
        }
        int from = rng.nextInt(doc.layerCount());
        int to = rng.nextInt(doc.layerCount());
        if (from == to) {
            to = (from + 1) % doc.layerCount();
        }
        history.execute(LayerStructureEdit.moveLayer(from, to));
    }

    private static void applyRenameLayer(Document doc, History history, Random rng, int step) {
        Layer layer = doc.layer(rng.nextInt(doc.layerCount()));
        String newName = "Renamed_" + step + "_" + rng.nextInt(100);
        if (!newName.equals(layer.name())) {
            history.execute(LayerPropertyEdit.rename(layer.id(), layer.name(), newName));
        }
    }

    private static void applyOpacityAndBlend(Document doc, History history, Random rng) {
        Layer layer = doc.layer(rng.nextInt(doc.layerCount()));
        int sub = rng.nextInt(3);
        if (sub == 0) {
            double newOpacity = Math.round(rng.nextDouble() * 100.0) / 100.0;
            history.execute(LayerPropertyEdit.opacity(layer.id(), layer.opacity(), newOpacity));
        } else if (sub == 1) {
            BlendMode[] modes = BlendMode.values();
            BlendMode next = modes[rng.nextInt(modes.length)];
            history.execute(LayerPropertyEdit.blendMode(layer.id(), layer.blendMode(), next));
        } else {
            history.execute(LayerPropertyEdit.visibility(layer.id(), layer.visible(), !layer.visible()));
        }
    }

    private static void applyMaskEdit(Document doc, History history, Random rng) {
        Layer layer = doc.layer(rng.nextInt(doc.layerCount()));
        if (layer.mask() == null) {
            int mw = doc.width();
            int mh = doc.height();
            if (layer instanceof RasterLayer rl) {
                mw = rl.pixels().width();
                mh = rl.pixels().height();
            } else if (layer instanceof TextLayer tl) {
                mw = tl.cachedRaster().width();
                mh = tl.cachedRaster().height();
            }
            Mask mask = new Mask(mw, mh);
            Arrays.fill(mask.data(), (byte) (rng.nextBoolean() ? 255 : 128));
            history.execute(MaskEdit.attach(layer.id(), null, layer.maskEnabled(), mask));
        } else {
            int sub = rng.nextInt(3);
            if (sub == 0) {
                history.execute(MaskEdit.toggleEnabled(layer.id(), layer.maskEnabled(), !layer.maskEnabled()));
            } else if (sub == 1) {
                Mask m = layer.mask();
                int rx = rng.nextInt(m.width());
                int ry = rng.nextInt(m.height());
                int rw = 1 + rng.nextInt(Math.max(1, Math.min(16, m.width() - rx)));
                int rh = 1 + rng.nextInt(Math.max(1, Math.min(16, m.height() - ry)));
                Rect region = new Rect(rx, ry, rw, rh);
                Mask before = new Mask(rw, rh);
                for (int y = 0; y < rh; y++) {
                    System.arraycopy(m.data(), (ry + y) * m.width() + rx, before.data(), y * rw, rw);
                }
                Mask after = new Mask(rw, rh);
                Arrays.fill(after.data(), (byte) rng.nextInt(256));
                history.execute(MaskEdit.patch("Fuzz Mask Patch", layer.id(), region, before, after));
            } else {
                history.execute(MaskEdit.remove(layer.id(), layer.mask(), layer.maskEnabled()));
            }
        }
    }

    private static void applyTextEdit(Document doc, History history, Random rng, int step) {
        List<TextLayer> textLayers = new ArrayList<>();
        for (Layer l : doc.layers()) {
            if (l instanceof TextLayer tl) {
                textLayers.add(tl);
            }
        }
        if (textLayers.isEmpty()) {
            return;
        }
        TextLayer tl = textLayers.get(rng.nextInt(textLayers.size()));
        String content = rng.nextBoolean() ? "Text " + step : "ફોટો " + step;
        TextSpec nextSpec = new TextSpec(
                content,
                "SansSerif",
                12.0 + rng.nextInt(16),
                0xFF000000 | rng.nextInt(0x1000000),
                rng.nextBoolean(),
                rng.nextBoolean(),
                TextSpec.Alignment.values()[rng.nextInt(3)]);
        PixelImage nextRaster = TextRasterizer.rasterize(nextSpec);
        history.execute(LayerPropertyEdit.textSpec(
                tl.id(),
                tl.spec(),
                tl.cachedRaster(),
                tl.offsetX(),
                tl.offsetY(),
                nextSpec,
                nextRaster,
                tl.offsetX(),
                tl.offsetY()));
    }

    private static void applyGuidesEdit(Document doc, History history, Random rng) {
        if (doc.guides().isEmpty() || rng.nextInt(3) != 0) {
            Guide.Axis axis = rng.nextBoolean() ? Guide.Axis.HORIZONTAL : Guide.Axis.VERTICAL;
            double max = axis == Guide.Axis.HORIZONTAL ? doc.height() : doc.width();
            double pos = Math.round(rng.nextDouble() * max * 10.0) / 10.0;
            history.execute(GuidesEdit.addGuide(doc, new Guide(axis, pos)));
        } else {
            history.execute(GuidesEdit.clearGuides(doc));
        }
    }

    private static void applySelectionEdit(Document doc, History history, Random rng) {
        Selection before = doc.selection();
        Selection after;
        int kind = rng.nextInt(3);
        if (kind == 0) {
            after = null;
        } else if (kind == 1) {
            after = Selection.empty(doc.width(), doc.height());
        } else {
            Mask mask = new Mask(doc.width(), doc.height());
            int x0 = rng.nextInt(doc.width());
            int y0 = rng.nextInt(doc.height());
            int w = 1 + rng.nextInt(doc.width() - x0);
            int h = 1 + rng.nextInt(doc.height() - y0);
            byte cov = (byte) (64 + rng.nextInt(192));
            for (int y = y0; y < y0 + h; y++) {
                Arrays.fill(mask.data(), y * doc.width() + x0, y * doc.width() + x0 + w, cov);
            }
            after = new Selection(mask);
        }
        history.execute(new SelectionEdit("Fuzz Selection", before, after));
    }

    private static void applyDocStateEdit(Document doc, History history, Random rng) {
        if (doc.width() > 48 && doc.height() > 48 && rng.nextBoolean()) {
            int x = rng.nextInt(8);
            int y = rng.nextInt(8);
            int w = Math.max(32, doc.width() - x - rng.nextInt(8));
            int h = Math.max(32, doc.height() - y - rng.nextInt(8));
            history.execute(DocumentStateEdit.crop(doc, new Rect(x, y, w, h)));
        } else {
            AffineTransformer.OrthoTransform[] ops = AffineTransformer.OrthoTransform.values();
            AffineTransformer.OrthoTransform op = ops[rng.nextInt(ops.length)];
            history.execute(DocumentStateEdit.transformOrtho("Fuzz Ortho", doc, op));
        }
    }

    private static List<RasterLayer> rasterLayers(Document doc) {
        List<RasterLayer> list = new ArrayList<>();
        for (Layer l : doc.layers()) {
            if (l instanceof RasterLayer rl) {
                list.add(rl);
            }
        }
        return list;
    }

    private record LayerSnapshot(
            UUID id,
            String name,
            boolean visible,
            boolean locked,
            double opacity,
            BlendMode blendMode,
            boolean clipped,
            boolean maskEnabled,
            int maskW,
            int maskH,
            byte[] maskData,
            String kind,
            int offsetX,
            int offsetY,
            int pxW,
            int pxH,
            int[] pxData,
            TextSpec textSpec,
            Adjustment adjustment,
            Map<String, Object> adjustmentParams,
            boolean expanded,
            List<LayerSnapshot> children) {

        static LayerSnapshot capture(Layer l) {
            byte[] mData = l.mask() == null ? null : l.mask().data().clone();
            int mW = l.mask() == null ? 0 : l.mask().width();
            int mH = l.mask() == null ? 0 : l.mask().height();
            return switch (l) {
                case RasterLayer rl -> new LayerSnapshot(
                        rl.id(), rl.name(), rl.visible(), rl.locked(), rl.opacity(), rl.blendMode(), rl.clipped(),
                        rl.maskEnabled(), mW, mH, mData, "RASTER",
                        rl.offsetX(), rl.offsetY(), rl.pixels().width(), rl.pixels().height(), rl.pixels().data().clone(),
                        null, null, null, false, List.of());
                case TextLayer tl -> new LayerSnapshot(
                        tl.id(), tl.name(), tl.visible(), tl.locked(), tl.opacity(), tl.blendMode(), tl.clipped(),
                        tl.maskEnabled(), mW, mH, mData, "TEXT",
                        tl.offsetX(), tl.offsetY(), tl.cachedRaster().width(), tl.cachedRaster().height(), tl.cachedRaster().data().clone(),
                        tl.spec(), null, null, false, List.of());
                case AdjustmentLayer al -> new LayerSnapshot(
                        al.id(), al.name(), al.visible(), al.locked(), al.opacity(), al.blendMode(), al.clipped(),
                        al.maskEnabled(), mW, mH, mData, "ADJUST",
                        0, 0, 0, 0, null, null, al.adjustment(), Map.copyOf(al.parameters()), false, List.of());
                case GroupLayer gl -> {
                    List<LayerSnapshot> kids = new ArrayList<>(gl.childCount());
                    for (Layer c : gl.children()) {
                        kids.add(capture(c));
                    }
                    yield new LayerSnapshot(
                            gl.id(), gl.name(), gl.visible(), gl.locked(), gl.opacity(), gl.blendMode(), gl.clipped(),
                            gl.maskEnabled(), mW, mH, mData, "GROUP",
                            0, 0, 0, 0, null, null, null, null, gl.expanded(), kids);
                }
            };
        }
    }

    private record DocumentSnapshot(
            int width,
            int height,
            UUID activeLayerId,
            int selW,
            int selH,
            byte[] selMask,
            List<Guide> guides,
            List<LayerSnapshot> layers) {

        static DocumentSnapshot capture(Document doc) {
            Selection sel = doc.selection();
            List<LayerSnapshot> layerSnaps = new ArrayList<>(doc.layerCount());
            for (Layer l : doc.layers()) {
                layerSnaps.add(LayerSnapshot.capture(l));
            }
            return new DocumentSnapshot(
                    doc.width(),
                    doc.height(),
                    doc.activeLayerId(),
                    sel == null ? -1 : sel.width(),
                    sel == null ? -1 : sel.height(),
                    sel == null ? null : sel.mask().data().clone(),
                    List.copyOf(doc.guides()),
                    layerSnaps);
        }
    }

    private static void assertSnapshotEquals(DocumentSnapshot expected, DocumentSnapshot actual, String phase) {
        assertEquals(expected.width(), actual.width(), "width " + phase);
        assertEquals(expected.height(), actual.height(), "height " + phase);
        assertEquals(expected.activeLayerId(), actual.activeLayerId(), "activeLayerId " + phase);
        assertEquals(expected.selW(), actual.selW(), "selection width " + phase);
        assertEquals(expected.selH(), actual.selH(), "selection height " + phase);
        assertArrayEquals(expected.selMask(), actual.selMask(), "selection mask " + phase);
        assertEquals(expected.guides(), actual.guides(), "guides " + phase);
        assertEquals(expected.layers().size(), actual.layers().size(), "layer count " + phase);
        for (int i = 0; i < expected.layers().size(); i++) {
            assertLayerEquals(expected.layers().get(i), actual.layers().get(i), phase + " layer[" + i + "]");
        }
    }

    private static void assertLayerEquals(LayerSnapshot expected, LayerSnapshot actual, String ctx) {
        assertEquals(expected.id(), actual.id(), ctx + " id");
        assertEquals(expected.kind(), actual.kind(), ctx + " kind");
        assertEquals(expected.name(), actual.name(), ctx + " name");
        assertEquals(expected.visible(), actual.visible(), ctx + " visible");
        assertEquals(expected.locked(), actual.locked(), ctx + " locked");
        assertEquals(expected.opacity(), actual.opacity(), 1e-12, ctx + " opacity");
        assertEquals(expected.blendMode(), actual.blendMode(), ctx + " blendMode");
        assertEquals(expected.clipped(), actual.clipped(), ctx + " clipped");
        assertEquals(expected.maskEnabled(), actual.maskEnabled(), ctx + " maskEnabled");
        assertEquals(expected.maskW(), actual.maskW(), ctx + " maskW");
        assertEquals(expected.maskH(), actual.maskH(), ctx + " maskH");
        assertArrayEquals(expected.maskData(), actual.maskData(), ctx + " maskData");
        assertEquals(expected.offsetX(), actual.offsetX(), ctx + " offsetX");
        assertEquals(expected.offsetY(), actual.offsetY(), ctx + " offsetY");
        assertEquals(expected.pxW(), actual.pxW(), ctx + " pxW");
        assertEquals(expected.pxH(), actual.pxH(), ctx + " pxH");
        assertArrayEquals(expected.pxData(), actual.pxData(), ctx + " pxData");
        assertEquals(expected.textSpec(), actual.textSpec(), ctx + " textSpec");
        assertEquals(expected.adjustment(), actual.adjustment(), ctx + " adjustment");
        assertEquals(expected.adjustmentParams(), actual.adjustmentParams(), ctx + " adjustmentParams");
        assertEquals(expected.expanded(), actual.expanded(), ctx + " expanded");
        assertEquals(expected.children().size(), actual.children().size(), ctx + " children size");
        for (int i = 0; i < expected.children().size(); i++) {
            assertLayerEquals(expected.children().get(i), actual.children().get(i), ctx + ".child[" + i + "]");
        }
    }
}
