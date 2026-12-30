package com.photonest;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.AdjustmentLayer;
import com.photonest.core.BlendMode;
import com.photonest.core.CancelToken;
import com.photonest.core.Document;
import com.photonest.core.LayerStyle;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.engine.Compositor;
import com.photonest.filter.adjust.BrightnessContrastFilter;
import com.photonest.filter.blur.GaussianBlurFilter;
import com.photonest.history.History;
import com.photonest.tool.StrokeEngine;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Phase 8 performance benchmarks at 1920x1080 against {@code docs/01-PRD.md} quality targets.
 */
@Tag("perf")
class PerformanceBenchmarkTest {

    private static final int WIDTH = 1920;
    private static final int HEIGHT = 1080;

    @Test
    void recomposite10Layers1080p() {
        Document doc = create10Layer1080pDocument();
        Compositor compositor = new Compositor();
        PixelImage target = new PixelImage(WIDTH, HEIGHT);
        Rect full = doc.bounds();

        // Warmup
        for (int i = 0; i < 3; i++) {
            compositor.composite(doc, full, target);
        }

        int iterations = 10;
        long startNs = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            compositor.composite(doc, full, target);
        }
        long elapsedNs = System.nanoTime() - startNs;
        double avgMs = elapsedNs / 1_000_000.0 / iterations;

        System.out.printf(
                "[PERF] recomposite10Layers1080p (1920x1080, 10 mixed layers): avg=%.2f ms (target < 150.00 ms)%n",
                avgMs);
        assertTrue(avgMs < 150.0, () -> String.format("Expected < 150 ms, got %.2f ms", avgMs));
    }

    @Test
    void redraw100pxOnStyledLayer1080p() {
        Document doc = new Document(WIDTH, HEIGHT);
        RasterLayer layer = new RasterLayer("Styled", createPatternImage(WIDTH, HEIGHT, 0xFF336699), 0, 0);
        layer.setStyle(new LayerStyle(
                true, 0xFF000000, 0.8, 20, 20, 6,
                false, 0xFF000000, 2,
                false, 0xFFFFFF80, 0.65, 8));
        doc.addLayer(0, layer);
        Compositor compositor = new Compositor();
        PixelImage target = new PixelImage(WIDTH, HEIGHT);
        Rect dirty = layer.style().affectedArea(new Rect(500, 500, 100, 100));
        for (int i = 0; i < 20; i++) {
            compositor.composite(doc, dirty, target);
        }

        int iterations = 50;
        long startNs = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            compositor.composite(doc, dirty, target);
        }
        double avgMs = (System.nanoTime() - startNs) / 1_000_000.0 / iterations;

        System.out.printf(
                "[PERF] redraw100pxOnStyledLayer1080p (shadow radius 6): avg=%.2f ms (target <= 33.33 ms)%n", avgMs);
        assertTrue(avgMs <= 33.33, () -> String.format("Expected <= 33.33 ms, got %.2f ms", avgMs));
    }

    @Test
    void gaussianBlurSigma10_1080p() {
        PixelImage src = createPatternImage(WIDTH, HEIGHT, 0xFF336699);
        GaussianBlurFilter filter = new GaussianBlurFilter();
        GaussianBlurFilter.Params params = new GaussianBlurFilter.Params(10.0);

        // Warmup
        filter.apply(src, params, CancelToken.none());

        int iterations = 5;
        long startNs = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            filter.apply(src, params, CancelToken.none());
        }
        long elapsedNs = System.nanoTime() - startNs;
        double avgMs = elapsedNs / 1_000_000.0 / iterations;

        System.out.printf(
                "[PERF] gaussianBlurSigma10_1080p (1920x1080, sigma=10): avg=%.2f ms (target < 1000.00 ms)%n",
                avgMs);
        assertTrue(avgMs < 1000.0, () -> String.format("Expected < 1000 ms, got %.2f ms", avgMs));
    }

    @Test
    void brush100pxWith10Layers1080p() {
        Document doc = create10Layer1080pDocument();
        RasterLayer active = (RasterLayer) doc.layer(doc.layerCount() - 1);
        Compositor compositor = new Compositor();
        PixelImage target = new PixelImage(WIDTH, HEIGHT);
        compositor.composite(doc, doc.bounds(), target);

        AtomicReference<Rect> lastDirty = new AtomicReference<>(Rect.EMPTY);
        doc.addListener((dirty, kind) -> {
            if (kind == Document.ChangeKind.PIXELS && dirty != null && !dirty.isEmpty()) {
                lastDirty.set(dirty);
                compositor.composite(doc, dirty, target);
            }
        });

        StrokeEngine engine = new StrokeEngine();
        History history = new History(doc);

        // Warmup stroke
        engine.begin(doc, active, StrokeEngine.Mode.BRUSH, 0xFFFF4422, 100.0, 0.5, 0.85, 1.0, 200.0, 200.0);
        for (int i = 1; i <= 10; i++) {
            engine.strokeTo(200.0 + i * 25.0, 200.0 + i * 10.0);
        }
        engine.finish(history, "Warmup");

        // Measured stroke: 30 pointer move frames across 1920x1080
        int steps = 30;
        long startNs = System.nanoTime();
        engine.begin(doc, active, StrokeEngine.Mode.BRUSH, 0xFF22AAFF, 100.0, 0.5, 0.85, 1.0, 150.0, 540.0);
        for (int i = 1; i <= steps; i++) {
            engine.strokeTo(150.0 + i * 45.0, 540.0 + Math.sin(i * 0.4) * 80.0);
        }
        engine.finish(history, "Benchmark Brush");
        long elapsedNs = System.nanoTime() - startNs;

        int totalFrames = steps + 1;
        double avgFrameMs = elapsedNs / 1_000_000.0 / totalFrames;
        double fps = 1000.0 / avgFrameMs;

        System.out.printf(
                "[PERF] brush100pxWith10Layers1080p (1920x1080, 100px soft brush, 10 layers): avg=%.2f ms/frame, %.1f fps (target >= 30.0 fps / <= 33.33 ms)%n",
                avgFrameMs,
                fps);
        assertTrue(fps >= 30.0, () -> String.format("Expected >= 30 fps, got %.1f fps (%.2f ms/frame)", fps, avgFrameMs));
    }

    private static Document create10Layer1080pDocument() {
        Document doc = new Document(WIDTH, HEIGHT);
        // 8 raster layers with varied opacities and blend modes
        BlendMode[] modes = {
            BlendMode.NORMAL,
            BlendMode.MULTIPLY,
            BlendMode.SCREEN,
            BlendMode.OVERLAY,
            BlendMode.SOFT_LIGHT,
            BlendMode.DARKEN,
            BlendMode.LIGHTEN,
            BlendMode.NORMAL
        };
        double[] opacities = {1.0, 0.85, 0.70, 0.60, 0.50, 0.75, 0.80, 0.90};
        for (int i = 0; i < 8; i++) {
            PixelImage px = createPatternImage(WIDTH, HEIGHT, (0xCC << 24) | ((i * 37 + 40) << 16) | ((i * 61 + 80) << 8) | (i * 29 + 100));
            RasterLayer rl = new RasterLayer("Raster " + i, px);
            rl.setBlendMode(modes[i]);
            rl.setOpacity(opacities[i]);
            doc.addLayer(i, rl);
        }
        // 1 adjustment layer
        BrightnessContrastFilter bc = new BrightnessContrastFilter();
        AdjustmentLayer adj = new AdjustmentLayer(
                "Brightness/Contrast",
                bc.createAdjustment(new BrightnessContrastFilter.Params(12, 8)),
                Map.of("brightness", 12, "contrast", 8));
        doc.addLayer(8, adj);

        // 1 top raster layer (active for brush)
        PixelImage topPx = new PixelImage(WIDTH, HEIGHT);
        RasterLayer top = new RasterLayer("Top Paint", topPx);
        doc.addLayer(9, top);
        doc.setActiveLayerId(top.id());
        return doc;
    }

    private static PixelImage createPatternImage(int width, int height, int baseArgb) {
        PixelImage img = new PixelImage(width, height);
        int[] data = img.data();
        Arrays.fill(data, baseArgb);
        int a = (baseArgb >>> 24) & 0xFF;
        for (int y = 0; y < height; y += 8) {
            int row = y * width;
            for (int x = 0; x < width; x += 8) {
                data[row + x] = (a << 24) | ((x * 3) & 0xFF) << 16 | ((y * 5) & 0xFF) << 8 | ((x + y) & 0xFF);
            }
        }
        return img;
    }
}
