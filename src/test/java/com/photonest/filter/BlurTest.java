package com.photonest.filter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.filter.blur.GaussianBlurFilter;
import com.photonest.filter.blur.MotionBlurFilter;
import com.photonest.filter.blur.RadialBlurFilter;
import com.photonest.filter.effect.AddNoiseFilter;
import com.photonest.filter.effect.EdgeDetectFilter;
import com.photonest.filter.effect.EmbossFilter;
import com.photonest.filter.effect.MedianFilter;
import com.photonest.filter.effect.PixelateFilter;
import com.photonest.filter.effect.UnsharpMaskFilter;
import com.photonest.filter.effect.VignetteFilter;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Contract, halo-freedom, symmetry, cancellation, and hand-calculated math tests for all Phase 4
 * {@code filter.blur} and {@code filter.effect} filters.
 */
class BlurTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static int rgb(int r, int g, int b) {
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int argb(int a, int r, int g, int b) {
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static PixelImage solidImage(int w, int h, int color) {
        PixelImage img = new PixelImage(w, h);
        Arrays.fill(img.data(), color);
        return img;
    }

    private static <P> P jsonRoundTrip(FilterRegistry.ParamCodec<P> codec, P value) throws Exception {
        String json = JSON.writeValueAsString(codec.toMap(value));
        Map<String, Object> decoded = JSON.readValue(json, new TypeReference<>() {});
        return codec.fromMap(decoded);
    }

    private static <P> void assertFilterContract(
            Filter<P> filter,
            P nonDefaultParams,
            List<ParamSpec> specs,
            FilterRegistry.ParamCodec<P> codec,
            Set<String> expectedCodecOnlyKeys)
            throws Exception {
        assertFalse(filter.id().isBlank());
        assertFalse(filter.displayName().isBlank());

        Set<String> specKeys = specs.stream().map(ParamSpec::key).collect(Collectors.toSet());
        Map<String, Object> defaultMap = codec.toMap(filter.defaults());
        Set<String> expectedAllKeys = new java.util.HashSet<>(specKeys);
        expectedAllKeys.addAll(expectedCodecOnlyKeys);
        assertEquals(expectedAllKeys, defaultMap.keySet(), filter.id() + " codec keys mismatch");
        assertEquals(filter.defaults(), codec.fromMap(defaultMap), filter.id() + " default round-trip");
        assertEquals(filter.defaults(), codec.fromMap(Map.of()), filter.id() + " empty map fallback");
        assertEquals(nonDefaultParams, jsonRoundTrip(codec, nonDefaultParams), filter.id() + " JSON round-trip");

        // 1x1 image works and source is never modified
        PixelImage one = solidImage(1, 1, 0x806496C8);
        int[] oneSnap = one.data().clone();
        PixelImage oneOut = filter.apply(one, nonDefaultParams, CancelToken.none());
        assertNotSame(one, oneOut);
        assertEquals(1, oneOut.width());
        assertEquals(1, oneOut.height());
        assertArrayEquals(oneSnap, one.data(), filter.id() + " mutated 1x1 source");

        // Transparent 1x1 stays transparent
        PixelImage transOne = solidImage(1, 1, 0x00000000);
        assertEquals(0, filter.apply(transOne, nonDefaultParams, CancelToken.none()).data()[0]);

        // Larger parallel-eligible image preserves size, does not mutate source, keeps transparent 0
        PixelImage large = new PixelImage(128, 32);
        for (int i = 0; i < large.data().length; i++) {
            large.data()[i] = (i % 7 == 0) ? 0xFF204080 : 0xFF80A0C0;
        }
        int[] largeSnap = large.data().clone();
        PixelImage largeOut = filter.apply(large, nonDefaultParams, CancelToken.none());
        assertEquals(128, largeOut.width());
        assertEquals(32, largeOut.height());
        assertArrayEquals(largeSnap, large.data(), filter.id() + " mutated large source");

        PixelImage allTrans = new PixelImage(64, 32);
        PixelImage transOut = filter.apply(allTrans, nonDefaultParams, CancelToken.none());
        for (int px : transOut.data()) {
            assertEquals(0, px, filter.id() + " turned transparent pixel non-zero");
        }

        // Pre-cancelled token throws CancellationException
        CancelToken cancelled = new CancelToken();
        cancelled.cancel();
        assertThrows(CancellationException.class, () -> filter.apply(large, nonDefaultParams, cancelled));
    }

    @Test
    void allTenFiltersSatisfyContractsAndCodecs() throws Exception {
        GaussianBlurFilter gaussian = new GaussianBlurFilter();
        MotionBlurFilter motion = new MotionBlurFilter();
        RadialBlurFilter radial = new RadialBlurFilter();
        UnsharpMaskFilter unsharp = new UnsharpMaskFilter();
        AddNoiseFilter noise = new AddNoiseFilter();
        MedianFilter median = new MedianFilter();
        PixelateFilter pixelate = new PixelateFilter();
        VignetteFilter vignette = new VignetteFilter();
        EdgeDetectFilter edgeDetect = new EdgeDetectFilter();
        EmbossFilter emboss = new EmbossFilter();

        Set<String> ids = Set.of(
                gaussian.id(),
                motion.id(),
                radial.id(),
                unsharp.id(),
                noise.id(),
                median.id(),
                pixelate.id(),
                vignette.id(),
                edgeDetect.id(),
                emboss.id());
        assertEquals(
                Set.of(
                        "filter.gaussian_blur",
                        "filter.motion_blur",
                        "filter.radial_blur",
                        "filter.unsharp_mask",
                        "filter.add_noise",
                        "filter.median",
                        "filter.pixelate",
                        "filter.vignette",
                        "filter.edge_detect",
                        "filter.emboss"),
                ids);

        assertFilterContract(
                gaussian, new GaussianBlurFilter.Params(12.5), gaussian.paramSpecs(), gaussian.codec(), Set.of());
        assertFilterContract(
                motion, new MotionBlurFilter.Params(35.0, 12), motion.paramSpecs(), motion.codec(), Set.of());
        assertFilterContract(
                radial,
                new RadialBlurFilter.Params(RadialBlurFilter.Mode.ZOOM, 42, 0.25, 0.75),
                radial.paramSpecs(),
                radial.codec(),
                Set.of());
        assertFilterContract(
                unsharp, new UnsharpMaskFilter.Params(2.2, 5.5, 12), unsharp.paramSpecs(), unsharp.codec(), Set.of());
        assertFilterContract(
                noise, new AddNoiseFilter.Params(25.0, true, 9876543210L), noise.paramSpecs(), noise.codec(), Set.of("seed"));
        assertFilterContract(
                median, new MedianFilter.Params(2), median.paramSpecs(), median.codec(), Set.of());
        assertFilterContract(
                pixelate, new PixelateFilter.Params(8), pixelate.paramSpecs(), pixelate.codec(), Set.of());
        assertFilterContract(
                vignette, new VignetteFilter.Params(75.0, 0.4, 0.8), vignette.paramSpecs(), vignette.codec(), Set.of());
        assertFilterContract(
                edgeDetect, ParamSpec.NoParams.INSTANCE, edgeDetect.paramSpecs(), edgeDetect.codec(), Set.of());
        assertFilterContract(
                emboss, new EmbossFilter.Params(1.5), emboss.paramSpecs(), emboss.codec(), Set.of());

        // Preview scaling preserves non-scaled parameters and scales pixel-based ones
        FilterRegistry reg = new FilterRegistry();
        reg.register(
                gaussian,
                FilterRegistry.Category.BLUR,
                FilterRegistry.UiKind.GENERIC_DIALOG,
                gaussian.paramSpecs(),
                gaussian.codec(),
                "");
        @SuppressWarnings("unchecked")
        FilterRegistry.Entry<GaussianBlurFilter.Params> gEntry =
                (FilterRegistry.Entry<GaussianBlurFilter.Params>) reg.findById(GaussianBlurFilter.ID).orElseThrow();
        assertEquals(new GaussianBlurFilter.Params(5.0), gEntry.scaleForPreview(new GaussianBlurFilter.Params(10.0), 0.5));
    }

    @Test
    void constantOpaqueAndSemiTransparentImagesStayUnchangedAcrossBlurAndEffectFilters() {
        int[] colors = {0xFF123456, 0x806496C8, 0xFFFF8001};
        GaussianBlurFilter gaussian = new GaussianBlurFilter();
        MotionBlurFilter motion = new MotionBlurFilter();
        RadialBlurFilter radial = new RadialBlurFilter();
        UnsharpMaskFilter unsharp = new UnsharpMaskFilter();
        MedianFilter median = new MedianFilter();
        PixelateFilter pixelate = new PixelateFilter();
        EmbossFilter emboss = new EmbossFilter();

        for (int color : colors) {
            PixelImage src = solidImage(64, 32, color);
            int[] expected = src.data().clone();

            assertArrayEquals(expected, gaussian.apply(src, new GaussianBlurFilter.Params(2.5), null).data());
            assertArrayEquals(expected, gaussian.apply(src, new GaussianBlurFilter.Params(12.0), null).data());
            assertArrayEquals(expected, motion.apply(src, new MotionBlurFilter.Params(45.0, 9), null).data());
            assertArrayEquals(
                    expected,
                    radial.apply(src, new RadialBlurFilter.Params(RadialBlurFilter.Mode.SPIN, 40, 0.5, 0.5), null)
                            .data());
            assertArrayEquals(
                    expected,
                    radial.apply(src, new RadialBlurFilter.Params(RadialBlurFilter.Mode.ZOOM, 40, 0.3, 0.7), null)
                            .data());
            assertArrayEquals(
                    expected, unsharp.apply(src, new UnsharpMaskFilter.Params(2.5, 2.0, 0), null).data());
            assertArrayEquals(
                    expected, unsharp.apply(src, new UnsharpMaskFilter.Params(2.5, 10.0, 0), null).data());
            assertArrayEquals(expected, median.apply(src, new MedianFilter.Params(1), null).data());
            assertArrayEquals(expected, median.apply(src, new MedianFilter.Params(3), null).data());
            assertArrayEquals(expected, pixelate.apply(src, new PixelateFilter.Params(7), null).data());
            assertArrayEquals(expected, emboss.apply(src, new EmbossFilter.Params(1.0), null).data());
            assertArrayEquals(expected, emboss.apply(src, new EmbossFilter.Params(2.0), null).data());
        }
    }

    @Test
    void gaussianBlurHandCalculatedSmallLargeBrightnessAndZeroDarkHalo() {
        GaussianBlurFilter gaussian = new GaussianBlurFilter();

        // Hand-calculated 5x1 impulse with sigma = 1.5 (< 8):
        // kernel(0) = 0.2660117, kernel(1) = 0.2130055, kernel(2) = 0.1093607
        // 255 * kernel = 67.83 -> 68, 54.32 -> 54, 27.89 -> 28
        PixelImage impulse = new PixelImage(5, 1);
        Arrays.fill(impulse.data(), rgb(0, 0, 0));
        impulse.data()[2] = rgb(255, 0, 0);
        PixelImage blurredSmall = gaussian.apply(impulse, new GaussianBlurFilter.Params(1.5), CancelToken.none());
        assertEquals(rgb(28, 0, 0), blurredSmall.data()[0]);
        assertEquals(rgb(54, 0, 0), blurredSmall.data()[1]);
        assertEquals(rgb(68, 0, 0), blurredSmall.data()[2]);
        assertEquals(rgb(54, 0, 0), blurredSmall.data()[3]);
        assertEquals(rgb(28, 0, 0), blurredSmall.data()[4]);

        // Brightness preservation: centered bright 16x16 square on 64x64 black canvas
        PixelImage box = solidImage(64, 64, rgb(0, 0, 0));
        long sumBefore = 0;
        for (int y = 24; y < 40; y++) {
            for (int x = 24; x < 40; x++) {
                box.data()[y * 64 + x] = rgb(200, 100, 50);
                sumBefore += 200 + 100 + 50;
            }
        }
        for (double sigma : List.of(2.0, 10.0)) {
            PixelImage out = gaussian.apply(box, new GaussianBlurFilter.Params(sigma), CancelToken.none());
            long sumAfter = 0;
            for (int px : out.data()) {
                sumAfter += ((px >>> 16) & 0xFF) + ((px >>> 8) & 0xFF) + (px & 0xFF);
            }
            double relDiff = Math.abs(sumAfter - sumBefore) / (double) sumBefore;
            assertTrue(relDiff < 0.01, "Brightness drifted for sigma=" + sigma + ": " + sumBefore + " vs " + sumAfter);
        }

        // Large sigma >= 8.0 (Kovesi 3-box path): antisymmetric step edge preserves midpoint symmetry
        PixelImage step = new PixelImage(64, 64);
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                step.data()[y * 64 + x] = x < 32 ? rgb(0, 0, 0) : rgb(200, 200, 200);
            }
        }
        PixelImage largeBlur = gaussian.apply(step, new GaussianBlurFilter.Params(10.0), CancelToken.none());
        int leftEdge = largeBlur.data()[32 * 64 + 31] & 0xFF;
        int rightEdge = largeBlur.data()[32 * 64 + 32] & 0xFF;
        assertTrue(leftEdge > 50 && leftEdge < 100, "Expected smooth left bleed at boundary, got " + leftEdge);
        assertEquals(200, leftEdge + rightEdge, 1, "Expected symmetric step blur around midpoint");
        assertEquals(0, largeBlur.data()[32 * 64] & 0xFF);
        assertEquals(200, largeBlur.data()[32 * 64 + 63] & 0xFF);

        // Zero dark halo beside transparency (including dirty 0x00112233 transparent pixels!)
        PixelImage alphaEdge = new PixelImage(40, 20);
        for (int y = 0; y < 20; y++) {
            for (int x = 0; x < 40; x++) {
                alphaEdge.data()[y * 40 + x] = x < 20 ? 0xFFFF0000 : ((x % 2 == 0) ? 0x00000000 : 0x00112233);
            }
        }
        for (double sigma : List.of(2.5, 10.0)) {
            PixelImage out =
                    GaussianBlurFilter.gaussianBlurPremultiplied(alphaEdge, sigma, CancelToken.none());
            boolean sawSoftEdge = false;
            for (int px : out.data()) {
                int a = (px >>> 24) & 0xFF;
                if (a > 0) {
                    if (a < 255) {
                        sawSoftEdge = true;
                    }
                    assertEquals(255, (px >>> 16) & 0xFF, "Dark halo in red channel at sigma=" + sigma);
                    assertEquals(0, (px >>> 8) & 0xFF);
                    assertEquals(0, px & 0xFF);
                } else {
                    assertEquals(0, px);
                }
            }
            assertTrue(sawSoftEdge, "Expected semi-transparent transition pixels for sigma=" + sigma);
        }
    }

    @Test
    void motionBlurHandCalculatedHorizontalVerticalAndPremultiplied() {
        MotionBlurFilter motion = new MotionBlurFilter();

        // Horizontal distance=3 on 5x1: average of 3 neighbors with edge clamp
        PixelImage row = new PixelImage(5, 1);
        Arrays.fill(row.data(), rgb(0, 0, 0));
        row.data()[2] = rgb(240, 0, 0);
        PixelImage hOut = motion.apply(row, new MotionBlurFilter.Params(0.0, 3), CancelToken.none());
        assertEquals(rgb(0, 0, 0), hOut.data()[0]);
        assertEquals(rgb(80, 0, 0), hOut.data()[1]);
        assertEquals(rgb(80, 0, 0), hOut.data()[2]);
        assertEquals(rgb(80, 0, 0), hOut.data()[3]);
        assertEquals(rgb(0, 0, 0), hOut.data()[4]);

        // Vertical distance=3 on 1x5 (angle = 90)
        PixelImage col = new PixelImage(1, 5);
        Arrays.fill(col.data(), rgb(0, 0, 0));
        col.data()[2] = rgb(0, 150, 0);
        PixelImage vOut = motion.apply(col, new MotionBlurFilter.Params(90.0, 3), CancelToken.none());
        assertEquals(rgb(0, 0, 0), vOut.data()[0]);
        assertEquals(rgb(0, 50, 0), vOut.data()[1]);
        assertEquals(rgb(0, 50, 0), vOut.data()[2]);
        assertEquals(rgb(0, 50, 0), vOut.data()[3]);
        assertEquals(rgb(0, 0, 0), vOut.data()[4]);

        // Premultiplied transparent gap: [opaque red, transparent, opaque red] -> alpha=170, RGB=(255,0,0)
        PixelImage gap = new PixelImage(3, 1);
        gap.data()[0] = 0xFFFF0000;
        gap.data()[1] = 0x00000000;
        gap.data()[2] = 0xFFFF0000;
        PixelImage gapOut = motion.apply(gap, new MotionBlurFilter.Params(0.0, 3), CancelToken.none());
        assertEquals(0xAAFF0000, gapOut.data()[1]);
    }

    @Test
    void radialBlurSpinAndZoomPreserveSymmetryAndAvoidHalos() {
        RadialBlurFilter radial = new RadialBlurFilter();

        // Radially symmetric ring centered at (15, 15) on 31x31 image
        int size = 31;
        int c = 15;
        PixelImage ring = new PixelImage(size, size);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double d = Math.hypot(x - c, y - c);
                ring.data()[y * size + x] = (d >= 5.0 && d <= 8.0) ? 0xFFFF8000 : 0x00000000;
            }
        }

        PixelImage spinOut = radial.apply(
                ring, new RadialBlurFilter.Params(RadialBlurFilter.Mode.SPIN, 60, 0.5, 0.5), CancelToken.none());
        PixelImage zoomOut = radial.apply(
                ring, new RadialBlurFilter.Params(RadialBlurFilter.Mode.ZOOM, 60, 0.5, 0.5), CancelToken.none());

        for (PixelImage out : List.of(spinOut, zoomOut)) {
            assertEquals(0, out.data()[c * size + c]); // center stays transparent
            for (int dy = 1; dy <= 10; dy++) {
                for (int dx = 0; dx <= 10; dx++) {
                    int p0 = out.data()[(c + dy) * size + (c + dx)];
                    int p1 = out.data()[(c - dy) * size + (c - dx)];
                    int p2 = out.data()[(c + dx) * size + (c - dy)];
                    int p3 = out.data()[(c - dx) * size + (c + dy)];
                    assertEquals(p0, p1, "4-fold symmetry broken");
                    assertEquals(p0, p2, "90-deg symmetry broken");
                    assertEquals(p0, p3, "270-deg symmetry broken");
                }
            }
            // Zero dark halo against 0x00000000 background
            for (int px : out.data()) {
                if ((px >>> 24) > 0) {
                    assertEquals(255, (px >>> 16) & 0xFF);
                    assertEquals(128, (px >>> 8) & 0xFF);
                    assertEquals(0, px & 0xFF);
                }
            }
        }

        // Spin preserves circle perimeter crispness while Zoom spreads radially outward/inward
        assertNotEquals(spinOut.data()[(c + 4) * size + c], zoomOut.data()[(c + 4) * size + c]);
    }

    @Test
    void unsharpMaskHandCalculatedSharpeningThresholdAndZeroHalo() {
        UnsharpMaskFilter unsharp = new UnsharpMaskFilter();

        // amount = 0 -> exact copy (even preserving dirty transparent pixel)
        PixelImage mixed = new PixelImage(3, 1);
        mixed.data()[0] = 0x00123456;
        mixed.data()[1] = 0x80406080;
        mixed.data()[2] = 0xFFC0A080;
        assertArrayEquals(
                mixed.data(),
                unsharp.apply(mixed, new UnsharpMaskFilter.Params(0.0, 2.0, 0), CancelToken.none()).data());

        // Hand-calculated 5x1 spike: [100, 100, 160, 100, 100] with radius=1.5, amount=1.0
        // blurred(2) = 100 + 60 * 0.2660117 = 115.9607 -> 160 + (160 - 115.9607) = 204
        // blurred(1) = 100 + 60 * 0.2130055 = 112.7803 -> 100 + (100 - 112.7803) = 87
        PixelImage spike = new PixelImage(5, 1);
        Arrays.fill(spike.data(), rgb(100, 100, 100));
        spike.data()[2] = rgb(160, 160, 160);
        PixelImage sharp = unsharp.apply(spike, new UnsharpMaskFilter.Params(1.0, 1.5, 0), CancelToken.none());
        assertEquals(rgb(87, 87, 87), sharp.data()[1]);
        assertEquals(rgb(204, 204, 204), sharp.data()[2]);
        assertEquals(rgb(87, 87, 87), sharp.data()[3]);

        // Threshold = 50 suppresses sharpening because |160 - 115.96| = 44.04 < 50
        PixelImage gated = unsharp.apply(spike, new UnsharpMaskFilter.Params(1.0, 1.5, 50), CancelToken.none());
        assertArrayEquals(spike.data(), gated.data());

        // Red square next to transparent 0x00000000 gets ZERO false brightening halo
        PixelImage redSquare = new PixelImage(20, 20);
        for (int y = 5; y < 15; y++) {
            for (int x = 5; x < 15; x++) {
                redSquare.data()[y * 20 + x] = 0xFFFF0000;
            }
        }
        PixelImage sharpEdge =
                unsharp.apply(redSquare, new UnsharpMaskFilter.Params(3.0, 2.0, 0), CancelToken.none());
        assertArrayEquals(redSquare.data(), sharpEdge.data());
    }

    @Test
    void addNoiseIsDeterministicAcrossSeedsMonochromeAndParallelExecution() {
        AddNoiseFilter noise = new AddNoiseFilter();

        PixelImage src = solidImage(16, 16, argb(0x80, 128, 128, 128));
        assertArrayEquals(
                src.data(),
                noise.apply(src, new AddNoiseFilter.Params(0.0, false, 1337L), CancelToken.none()).data());

        // Same seed deterministic across repeated calls AND parallel larger image at identical (x, y)
        AddNoiseFilter.Params colorParams = new AddNoiseFilter.Params(20.0, false, 4242L);
        PixelImage smallA = noise.apply(src, colorParams, CancelToken.none());
        PixelImage smallB = noise.apply(src, colorParams, CancelToken.none());
        assertArrayEquals(smallA.data(), smallB.data());

        PixelImage largeSrc = solidImage(128, 32, argb(0x80, 128, 128, 128));
        PixelImage largeOut = noise.apply(largeSrc, colorParams, CancelToken.none());
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                assertEquals(
                        smallA.data()[y * 16 + x],
                        largeOut.data()[y * 128 + x],
                        "Parallel noise differed from sequential at (" + x + "," + y + ")");
            }
        }

        // Monochrome keeps R == G == B on neutral gray and preserves alpha 0x80
        PixelImage monoOut =
                noise.apply(src, new AddNoiseFilter.Params(50.0, true, 4242L), CancelToken.none());
        boolean sawChange = false;
        for (int px : monoOut.data()) {
            assertEquals(0x80, (px >>> 24) & 0xFF);
            int r = (px >>> 16) & 0xFF;
            int g = (px >>> 8) & 0xFF;
            int b = px & 0xFF;
            assertEquals(r, g);
            assertEquals(g, b);
            if (r != 128) {
                sawChange = true;
            }
        }
        assertTrue(sawChange);

        // Different seed produces different noise
        PixelImage diffSeed =
                noise.apply(src, new AddNoiseFilter.Params(20.0, false, 9999L), CancelToken.none());
        assertFalse(Arrays.equals(smallA.data(), diffSeed.data()));
    }

    @Test
    void medianFilterRemovesSaltAndPepperSpikesAndAvoidsTransparentHalos() {
        MedianFilter median = new MedianFilter();

        // 3x3 (radius = 1) removes isolated 1-pixel spike
        PixelImage spike3 = solidImage(7, 7, rgb(120, 140, 160));
        spike3.data()[3 * 7 + 3] = rgb(255, 0, 255);
        PixelImage out3 = median.apply(spike3, new MedianFilter.Params(1), CancelToken.none());
        assertEquals(rgb(120, 140, 160), out3.data()[3 * 7 + 3]);

        // 5x5 (radius = 2) removes 2x2 (4-pixel) outlier cluster
        PixelImage spike5 = solidImage(9, 9, rgb(80, 90, 100));
        for (int y = 3; y <= 4; y++) {
            for (int x = 3; x <= 4; x++) {
                spike5.data()[y * 9 + x] = rgb(255, 255, 255);
            }
        }
        PixelImage out5 = median.apply(spike5, new MedianFilter.Params(2), CancelToken.none());
        assertEquals(rgb(80, 90, 100), out5.data()[4 * 9 + 4]);

        // Transparent border check: 4 transparent (0x00000000), 2 gray (128), 3 white (255) in 3x3
        // Median alpha = 255; median RGB among 5 non-transparent pixels = 255 (NOT 128!)
        PixelImage edge = new PixelImage(3, 3);
        edge.data()[0] = 0x00000000;
        edge.data()[1] = 0x00000000;
        edge.data()[2] = 0x00000000;
        edge.data()[3] = 0x00000000;
        edge.data()[4] = 0xFF808080;
        edge.data()[5] = 0xFF808080;
        edge.data()[6] = 0xFFFFFFFF;
        edge.data()[7] = 0xFFFFFFFF;
        edge.data()[8] = 0xFFFFFFFF;
        PixelImage edgeOut = median.apply(edge, new MedianFilter.Params(1), CancelToken.none());
        assertEquals(0xFFFFFFFF, edgeOut.data()[1 * 3 + 1]);

        // Parallel verification against brute-force reference on 64x64 random-ish pattern
        PixelImage grid = new PixelImage(64, 64);
        for (int i = 0; i < grid.data().length; i++) {
            int r = (i * 37) & 0xFF;
            int g = (i * 73) & 0xFF;
            int b = (i * 113) & 0xFF;
            int a = (i % 5 == 0) ? 0 : 0xFF;
            grid.data()[i] = a == 0 ? 0 : argb(a, r, g, b);
        }
        PixelImage parallelOut = median.apply(grid, new MedianFilter.Params(2), CancelToken.none());
        // Check a few interior and edge pixels against direct sort
        for (int[] pt : new int[][] {{0, 0}, {1, 3}, {31, 31}, {63, 63}}) {
            int px = pt[0];
            int py = pt[1];
            int[] alphas = new int[25];
            int[] reds = new int[25];
            int[] greens = new int[25];
            int[] blues = new int[25];
            int n = 0;
            int opN = 0;
            for (int dy = -2; dy <= 2; dy++) {
                int sy = Math.clamp(py + dy, 0, 63);
                for (int dx = -2; dx <= 2; dx++) {
                    int sx = Math.clamp(px + dx, 0, 63);
                    int c = grid.data()[sy * 64 + sx];
                    int a = (c >>> 24) & 0xFF;
                    alphas[n++] = a;
                    if (a > 0) {
                        reds[opN] = (c >>> 16) & 0xFF;
                        greens[opN] = (c >>> 8) & 0xFF;
                        blues[opN] = c & 0xFF;
                        opN++;
                    }
                }
            }
            Arrays.sort(alphas, 0, n);
            int expectedA = alphas[n / 2];
            int expected;
            if (expectedA == 0) {
                expected = 0;
            } else {
                Arrays.sort(reds, 0, opN);
                Arrays.sort(greens, 0, opN);
                Arrays.sort(blues, 0, opN);
                expected = argb(expectedA, reds[opN / 2], greens[opN / 2], blues[opN / 2]);
            }
            assertEquals(expected, parallelOut.data()[py * 64 + px], "Median mismatch at (" + px + "," + py + ")");
        }
    }

    @Test
    void pixelateComputesExactPremultipliedBlockAveragesAndClippedEdges() {
        PixelateFilter pixelate = new PixelateFilter();

        // 3x3 with blockSize = 2:
        // Top-left 2x2: [0x80FF0000, 0x4000FF00; 0x00000000, 0x00000000]
        // sumA = 192 -> avgA = 48 (0x30); sumR = 128, sumG = 64 -> R = 170 (0xAA), G = 85 (0x55)
        // Top-right 1x2: [0xFFFF0000; 0x00000000] -> avgA = 128 (0x80), R = 255 -> 0x80FF0000
        // Bottom-left 2x1: [0x00000000, 0x00000000] -> 0x00000000
        // Bottom-right 1x1: [0xFF102030] -> 0xFF102030
        PixelImage img = new PixelImage(3, 3);
        img.data()[0] = 0x80FF0000;
        img.data()[1] = 0x4000FF00;
        img.data()[2] = 0xFFFF0000;
        img.data()[3] = 0x00000000;
        img.data()[4] = 0x00000000;
        img.data()[5] = 0x00000000;
        img.data()[6] = 0x00000000;
        img.data()[7] = 0x00000000;
        img.data()[8] = 0xFF102030;

        PixelImage out = pixelate.apply(img, new PixelateFilter.Params(2), CancelToken.none());
        assertEquals(0x30AA5500, out.data()[0]);
        assertEquals(0x30AA5500, out.data()[1]);
        assertEquals(0x30AA5500, out.data()[3]);
        assertEquals(0x30AA5500, out.data()[4]);
        assertEquals(0x80FF0000, out.data()[2]);
        assertEquals(0x80FF0000, out.data()[5]);
        assertEquals(0x00000000, out.data()[6]);
        assertEquals(0x00000000, out.data()[7]);
        assertEquals(0xFF102030, out.data()[8]);
    }

    @Test
    void vignetteKeepsCenterUnchangedAndDarkensCornersBySmoothstep() {
        VignetteFilter vignette = new VignetteFilter();

        PixelImage solid = solidImage(5, 5, argb(0x80, 200, 200, 200));
        assertArrayEquals(
                solid.data(),
                vignette.apply(solid, new VignetteFilter.Params(0.0, 0.5, 0.5), CancelToken.none()).data());

        // amount=50, midpoint=0.5, feather=0.5 -> edge0=0.25, edge1=0.75
        // center (2,2): d=0 -> factor=1.0 -> 200
        // corners: d=1 -> factor=0.5 -> 100
        // edge mid (2,0): d=sqrt(0.5)=0.707107 -> smooth=0.979144 -> factor=0.510428 -> 102
        PixelImage out = vignette.apply(solid, new VignetteFilter.Params(50.0, 0.5, 0.5), CancelToken.none());
        assertEquals(argb(0x80, 200, 200, 200), out.data()[2 * 5 + 2]);
        assertEquals(argb(0x80, 100, 100, 100), out.data()[0]);
        assertEquals(argb(0x80, 100, 100, 100), out.data()[4]);
        assertEquals(argb(0x80, 100, 100, 100), out.data()[4 * 5]);
        assertEquals(argb(0x80, 100, 100, 100), out.data()[4 * 5 + 4]);
        assertEquals(argb(0x80, 102, 102, 102), out.data()[2]);
    }

    @Test
    void edgeDetectAndEmbossMatchHandCalculatedSobelAndConvolutionKernels() {
        EdgeDetectFilter edgeDetect = new EdgeDetectFilter();
        EmbossFilter emboss = new EmbossFilter();

        // Flat constant image -> EdgeDetect outputs RGB 0 keeping alpha
        PixelImage flat = solidImage(5, 5, argb(0x80, 90, 120, 150));
        PixelImage flatEdges = edgeDetect.apply(flat, ParamSpec.NoParams.INSTANCE, CancelToken.none());
        for (int px : flatEdges.data()) {
            assertEquals(argb(0x80, 0, 0, 0), px);
        }

        // Dirty transparent pixels must not generate phantom edges against each other
        PixelImage dirtyTrans = new PixelImage(4, 3);
        for (int i = 0; i < dirtyTrans.data().length; i++) {
            dirtyTrans.data()[i] = (i % 2 == 0) ? 0x00123456 : 0x00FEDCBA;
        }
        for (int px : edgeDetect.apply(dirtyTrans, ParamSpec.NoParams.INSTANCE, CancelToken.none()).data()) {
            assertEquals(0, px);
        }

        // Step edge: cols 0..1 = 0, cols 2..3 = (30,30,30) -> Sobel gx = 4*30 = 120 at cols 1 and 2
        PixelImage step = new PixelImage(4, 3);
        for (int y = 0; y < 3; y++) {
            step.data()[y * 4] = rgb(0, 0, 0);
            step.data()[y * 4 + 1] = rgb(0, 0, 0);
            step.data()[y * 4 + 2] = rgb(30, 30, 30);
            step.data()[y * 4 + 3] = rgb(30, 30, 30);
        }
        PixelImage stepEdges = edgeDetect.apply(step, ParamSpec.NoParams.INSTANCE, CancelToken.none());
        assertEquals(rgb(0, 0, 0), stepEdges.data()[4]);
        assertEquals(rgb(120, 120, 120), stepEdges.data()[5]);
        assertEquals(rgb(120, 120, 120), stepEdges.data()[6]);
        assertEquals(rgb(0, 0, 0), stepEdges.data()[7]);

        // Emboss kernel [-2 -1 0; -1 1 1; 0 1 2] on 3x3:
        // [100, 100, 100; 100, 100, 120; 100, 120, 120]
        // Center (1,1): -200 -100 -100 +100 +120 +120 +240 = 180
        PixelImage embSrc = new PixelImage(3, 3);
        Arrays.fill(embSrc.data(), argb(0xA0, 100, 100, 100));
        embSrc.data()[5] = argb(0xA0, 120, 120, 120);
        embSrc.data()[7] = argb(0xA0, 120, 120, 120);
        embSrc.data()[8] = argb(0xA0, 120, 120, 120);

        PixelImage emb1 = emboss.apply(embSrc, new EmbossFilter.Params(1.0), CancelToken.none());
        assertEquals(argb(0xA0, 180, 180, 180), emb1.data()[4]);

        PixelImage embHalf = emboss.apply(embSrc, new EmbossFilter.Params(0.5), CancelToken.none());
        assertEquals(argb(0xA0, 140, 140, 140), embHalf.data()[4]);

        PixelImage emb2 = emboss.apply(embSrc, new EmbossFilter.Params(2.0), CancelToken.none());
        assertEquals(argb(0xA0, 255, 255, 255), emb2.data()[4]);

        assertArrayEquals(
                embSrc.data(),
                emboss.apply(embSrc, new EmbossFilter.Params(0.0), CancelToken.none()).data());
    }

    @Test
    void extremeAspectRatiosParameterClampingAndUnsharpLargeRadiusWorkCleanly() {
        // Parameter validation and clamping
        assertEquals(new GaussianBlurFilter.Params(0.1), new GaussianBlurFilter.Params(-5.0));
        assertEquals(new GaussianBlurFilter.Params(100.0), new GaussianBlurFilter.Params(500.0));
        assertThrows(IllegalArgumentException.class, () -> new GaussianBlurFilter.Params(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new MotionBlurFilter.Params(Double.POSITIVE_INFINITY, 10));
        assertEquals(new MotionBlurFilter.Params(180.0, 200), new MotionBlurFilter.Params(999.0, 999));
        assertEquals(new RadialBlurFilter.Params(RadialBlurFilter.Mode.ZOOM, 1, 0.0, 1.0),
                new RadialBlurFilter().codec().fromMap(Map.of("mode", "zoom", "amount", -10, "centerX", -1.0, "centerY", 2.0)));
        assertThrows(IllegalArgumentException.class,
                () -> new RadialBlurFilter().codec().fromMap(Map.of("mode", "INVALID")));
        assertEquals(new MedianFilter.Params(5), new MedianFilter.Params(99));
        assertEquals(new PixelateFilter.Params(2), new PixelateFilter.Params(0));

        // 5000x1 and 1x5000 strips (triggers parallel path on single row/col) for small & large sigma
        GaussianBlurFilter gaussian = new GaussianBlurFilter();
        PixelImage wide = solidImage(5000, 1, 0x80507090);
        PixelImage tall = solidImage(1, 5000, 0x80507090);
        assertArrayEquals(wide.data(), gaussian.apply(wide, new GaussianBlurFilter.Params(2.5), CancelToken.none()).data());
        assertArrayEquals(wide.data(), gaussian.apply(wide, new GaussianBlurFilter.Params(12.0), CancelToken.none()).data());
        assertArrayEquals(tall.data(), gaussian.apply(tall, new GaussianBlurFilter.Params(2.5), CancelToken.none()).data());
        assertArrayEquals(tall.data(), gaussian.apply(tall, new GaussianBlurFilter.Params(12.0), CancelToken.none()).data());

        // UnsharpMask with large radius >= 8 exercises boxVerticalThreePass in-place buffer path
        PixelImage step = new PixelImage(48, 32);
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 48; x++) {
                step.data()[y * 48 + x] = x < 24 ? rgb(80, 80, 80) : rgb(140, 140, 140);
            }
        }
        PixelImage sharpLarge = new UnsharpMaskFilter()
                .apply(step, new UnsharpMaskFilter.Params(1.0, 10.0, 0), CancelToken.none());
        int justLeft = sharpLarge.data()[16 * 48 + 23] & 0xFF;
        int justRight = sharpLarge.data()[16 * 48 + 24] & 0xFF;
        assertTrue(justLeft < 80, "Expected dark halo undershoot on low side of edge, got " + justLeft);
        assertTrue(justRight > 140, "Expected bright overshoot on high side of edge, got " + justRight);

        // 1D strip Vignette & 2x2 Median radius=5 clamping
        PixelImage vStrip = solidImage(1, 5, argb(0xFF, 200, 200, 200));
        PixelImage vOut = new VignetteFilter()
                .apply(vStrip, new VignetteFilter.Params(50.0, 0.5, 0.5), CancelToken.none());
        assertEquals(rgb(100, 100, 100), vOut.data()[0]);
        assertEquals(rgb(200, 200, 200), vOut.data()[2]);
        assertEquals(rgb(100, 100, 100), vOut.data()[4]);

        PixelImage small2x2 = solidImage(2, 2, rgb(40, 80, 120));
        assertArrayEquals(
                small2x2.data(),
                new MedianFilter().apply(small2x2, new MedianFilter.Params(5), CancelToken.none()).data());
    }

    @Test
    void cancellationInterruptsLargeGaussianBlurMidFlight() throws Exception {
        GaussianBlurFilter gaussian = new GaussianBlurFilter();
        PixelImage big = solidImage(1024, 1024, 0xFF336699);
        CancelToken token = new CancelToken();
        CountDownLatch started = new CountDownLatch(1);
        ExecutorService exec = Executors.newSingleThreadExecutor();
        try {
            Future<?> future = exec.submit(() -> {
                started.countDown();
                gaussian.apply(big, new GaussianBlurFilter.Params(7.5), token);
            });
            started.await();
            token.cancel();
            Exception ex = assertThrows(Exception.class, future::get);
            assertTrue(
                    ex.getCause() instanceof CancellationException,
                    "Expected CancellationException cause, got " + ex.getCause());
        } finally {
            exec.shutdownNow();
        }
    }
}
