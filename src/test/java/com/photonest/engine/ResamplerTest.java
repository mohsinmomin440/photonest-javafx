package com.photonest.engine;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.CancelToken;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import java.util.Arrays;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Unit tests for {@link Resampler} with hand-calculated expectations across all 4 methods,
 * premultiplied transparency boundaries, mask resampling, 1x1 edge cases, and cancellation.
 */
class ResamplerTest {

    @ParameterizedTest
    @EnumSource(Resampler.Method.class)
    void constantOpaqueAndExactAlphaImagesRemainUnchangedAcrossAllMethods(Resampler.Method method) {
        // Opaque constant image: 3x2 -> 9x7 -> 3x2, and 1x1 -> 5x5 -> 1x1
        int opaqueColor = 0xFF336699;
        PixelImage src = solidImage(3, 2, opaqueColor);
        int[] srcCopy = src.data().clone();

        PixelImage upscaled = Resampler.resample(src, 9, 7, method);
        assertEquals(9, upscaled.width());
        assertEquals(7, upscaled.height());
        for (int p : upscaled.data()) {
            assertEquals(opaqueColor, p);
        }

        PixelImage downscaled = Resampler.resample(upscaled, 3, 2, method);
        assertEquals(3, downscaled.width());
        assertEquals(2, downscaled.height());
        for (int p : downscaled.data()) {
            assertEquals(opaqueColor, p);
        }

        // Exact semi-transparent color (a=128, r=128 -> pr=64, r=(64*255+64)/128=128)
        int semiColor = 0x80804020;
        PixelImage semi = solidImage(4, 3, semiColor);
        PixelImage semiUp = Resampler.resample(semi, 8, 6, method);
        for (int p : semiUp.data()) {
            assertEquals(semiColor, p);
        }

        // 1x1 works for all methods
        PixelImage oneByOne = solidImage(1, 1, 0xFF123456);
        PixelImage fromOne = Resampler.resample(oneByOne, 4, 3, method);
        for (int p : fromOne.data()) {
            assertEquals(0xFF123456, p);
        }
        PixelImage backToOne = Resampler.resample(fromOne, 1, 1, method);
        assertArrayEquals(new int[] {0xFF123456}, backToOne.data());

        // Source is never mutated
        assertArrayEquals(srcCopy, src.data());
    }

    @Test
    void areaAverageDownscaleMatchesHandCalculatedCheckerboardAndMixedAxisScaling() {
        // 2x2 black/white checkerboard -> 1x1 exact mid-gray (128, 128, 128): (0 + 255 + 255 + 0) / 4 = 127.5 -> 128
        PixelImage checker = new PixelImage(2, 2);
        checker.data()[0] = 0xFF000000;
        checker.data()[1] = 0xFFFFFFFF;
        checker.data()[2] = 0xFFFFFFFF;
        checker.data()[3] = 0xFF000000;

        PixelImage avg = Resampler.resample(checker, 1, 1, Resampler.Method.AREA_AVERAGE);
        assertArrayEquals(new int[] {0xFF808080}, avg.data());

        // 3x1 [0, 153, 255] -> 2x1:
        // x=0 covers [0, 1.5]: (1.0*0 + 0.5*153) / 1.5 = 51 (0x33)
        // x=1 covers [1.5, 3.0]: (0.5*153 + 1.0*255) / 1.5 = 221 (0xDD)
        PixelImage ramp3 = new PixelImage(3, 1);
        ramp3.data()[0] = 0xFF000000;
        ramp3.data()[1] = 0xFF999999;
        ramp3.data()[2] = 0xFFFFFFFF;
        PixelImage ramp2 = Resampler.resample(ramp3, 2, 1, Resampler.Method.AREA_AVERAGE);
        assertArrayEquals(new int[] {0xFF333333, 0xFFDDDDDD}, ramp2.data());

        // Mixed axes: downscale X (4 -> 2), upscale Y (1 -> 2) gracefully uses area average X + bilinear Y
        PixelImage row = new PixelImage(4, 1);
        row.data()[0] = 0xFF000000;
        row.data()[1] = 0xFFFFFFFF;
        row.data()[2] = 0xFF0000FF;
        row.data()[3] = 0xFF0000FF;
        PixelImage mixed = Resampler.resample(row, 2, 2, Resampler.Method.AREA_AVERAGE);
        assertArrayEquals(
                new int[] {
                        0xFF808080, 0xFF0000FF,
                        0xFF808080, 0xFF0000FF
                },
                mixed.data());
    }

    @Test
    void nearestBilinearAndBicubicMatchHandCalculatedValues() {
        // Nearest: 2x1 [red, blue] -> 3x1
        // x=0: floor(0.5*2/3)=0 (red); x=1: floor(1.5*2/3)=1 (blue); x=2: floor(2.5*2/3)=1 (blue)
        PixelImage pair = new PixelImage(2, 1);
        pair.data()[0] = 0xFFFF0000;
        pair.data()[1] = 0xFF0000FF;
        assertArrayEquals(
                new int[] {0xFFFF0000, 0xFF0000FF, 0xFF0000FF},
                Resampler.resample(pair, 3, 1, Resampler.Method.NEAREST).data());

        // Bilinear: 2x1 [black, white] -> 4x1: [0, 64, 191, 255]
        PixelImage bw = new PixelImage(2, 1);
        bw.data()[0] = 0xFF000000;
        bw.data()[1] = 0xFFFFFFFF;
        assertArrayEquals(
                new int[] {0xFF000000, 0xFF404040, 0xFFBFBFBF, 0xFFFFFFFF},
                Resampler.resample(bw, 4, 1, Resampler.Method.BILINEAR).data());

        // Bicubic step [0, 0, 255, 255] -> 8x1: negative Catmull-Rom lobes are clamped cleanly to 0..255
        PixelImage step = new PixelImage(4, 1);
        step.data()[0] = 0xFF000000;
        step.data()[1] = 0xFF000000;
        step.data()[2] = 0xFFFFFFFF;
        step.data()[3] = 0xFFFFFFFF;
        PixelImage bicubicStep = Resampler.resample(step, 8, 1, Resampler.Method.BICUBIC);
        for (int p : bicubicStep.data()) {
            int a = (p >>> 24) & 0xFF;
            int r = (p >>> 16) & 0xFF;
            int g = (p >>> 8) & 0xFF;
            int b = p & 0xFF;
            assertEquals(255, a);
            assertEquals(r, g);
            assertEquals(g, b);
            assertTrue(r >= 0 && r <= 255);
        }
        // Center transition between x=3 (s=1.25 -> <128) and x=4 (s=1.75 -> >128) is symmetric:
        assertEquals(0xFF000000, bicubicStep.data()[0]);
        assertEquals(0xFFFFFFFF, bicubicStep.data()[7]);
    }

    @Test
    void alphaZeroBoundaryProducesNoDarkHaloOrHiddenColorBleed() {
        // Opaque red next to transparent green-garbage (alpha=0, RGB=0x00FF00):
        // Premultiplied interpolation must yield pure red (R=255, G=0, B=0) with partial alpha, never dark or greenish!
        PixelImage edge = new PixelImage(4, 1);
        edge.data()[0] = 0xFFFF0000;
        edge.data()[1] = 0xFFFF0000;
        edge.data()[2] = 0x0000FF00;
        edge.data()[3] = 0x0000FF00;

        for (Resampler.Method method :
                new Resampler.Method[] {
                        Resampler.Method.BILINEAR,
                        Resampler.Method.BICUBIC,
                        Resampler.Method.AREA_AVERAGE
                }) {
            PixelImage up = Resampler.resample(edge, 8, 1, method);
            for (int p : up.data()) {
                int a = (p >>> 24) & 0xFF;
                int r = (p >>> 16) & 0xFF;
                int g = (p >>> 8) & 0xFF;
                int b = p & 0xFF;
                if (a == 0) {
                    assertEquals(0, p);
                } else {
                    assertEquals(255, r, "Dark halo or bleed on R for " + method + ": 0x" + Integer.toHexString(p));
                    assertEquals(0, g, "Hidden G bled through alpha=0 for " + method);
                    assertEquals(0, b, "Unexpected B for " + method);
                }
            }
        }

        // Downscale 2x1 [0xFFFF0000, 0x00000000] -> 1x1 via AREA_AVERAGE:
        // premul: (255,255,0,0) + (0,0,0,0) -> avg (128,128,0,0) -> straight (128, 255, 0, 0) = 0x80FF0000
        PixelImage two = new PixelImage(2, 1);
        two.data()[0] = 0xFFFF0000;
        two.data()[1] = 0x00000000;
        PixelImage down = Resampler.resample(two, 1, 1, Resampler.Method.AREA_AVERAGE);
        assertArrayEquals(new int[] {0x80FF0000}, down.data());
    }

    @Test
    void samplePremulBoundsTransparentFadesOutWithoutDarkening() {
        int[] premul = {0xFFFF0000}; // 1x1 opaque red
        assertEquals(0xFFFF0000, Resampler.samplePremulBoundsTransparent(premul, 1, 1, 0.0, 0.0, Resampler.Method.NEAREST));
        assertEquals(0, Resampler.samplePremulBoundsTransparent(premul, 1, 1, -0.6, 0.0, Resampler.Method.NEAREST));
        assertEquals(0, Resampler.samplePremulBoundsTransparent(premul, 1, 1, 0.6, 0.0, Resampler.Method.NEAREST));

        // Bilinear at sx = -0.25: 75% weight on pixel 0 (255,255,0,0) + 25% on out-of-bounds (0) -> premul (191,191,0,0)
        int edgeSample = Resampler.samplePremulBoundsTransparent(premul, 1, 1, -0.25, 0.0, Resampler.Method.BILINEAR);
        assertEquals(191, (edgeSample >>> 24) & 0xFF);
        assertEquals(191, (edgeSample >>> 16) & 0xFF);
        assertEquals(0, (edgeSample >>> 8) & 0xFF);
        assertEquals(0, edgeSample & 0xFF);
        assertEquals(0xBFFF0000, Premultiply.toStraight(edgeSample));
    }

    @Test
    void maskResamplingParallelPathAndCancelTokenWork() {
        Mask checker = new Mask(2, 2);
        checker.set(0, 0, 0);
        checker.set(1, 0, 255);
        checker.set(0, 1, 255);
        checker.set(1, 1, 0);
        Mask avgMask = Resampler.resampleMask(checker, 1, 1, Resampler.Method.AREA_AVERAGE, CancelToken.none());
        assertEquals(128, avgMask.get(0, 0));

        // Large parallel image (128x96 -> 64x48) constant check & cancellation
        PixelImage large = solidImage(128, 96, 0xFF4488CC);
        PixelImage largeDown = Resampler.resample(large, 64, 48, Resampler.Method.AREA_AVERAGE);
        for (int p : largeDown.data()) {
            assertEquals(0xFF4488CC, p);
        }

        CancelToken cancelled = new CancelToken();
        cancelled.cancel();
        assertThrows(
                CancellationException.class,
                () -> Resampler.resample(large, 64, 48, Resampler.Method.BICUBIC, cancelled));
        assertThrows(
                CancellationException.class,
                () -> Resampler.resampleMask(checker, 100, 80, Resampler.Method.BILINEAR, cancelled));

        assertThrows(IllegalArgumentException.class, () -> Resampler.resample(large, 0, 10, Resampler.Method.NEAREST));
        assertThrows(IllegalArgumentException.class, () -> Resampler.resample(large, 10, -1, Resampler.Method.NEAREST));
        assertThrows(NullPointerException.class, () -> Resampler.resample(null, 2, 2, Resampler.Method.NEAREST));
    }

    private static PixelImage solidImage(int w, int h, int argb) {
        PixelImage img = new PixelImage(w, h);
        Arrays.fill(img.data(), argb);
        return img;
    }
}
