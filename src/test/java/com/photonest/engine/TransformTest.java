package com.photonest.engine;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.CancelToken;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link AffineTransformer} covering orthogonal transforms, offset mapping,
 * general inverse-mapped affine layer transforms, premultiplied AA borders, and cancellation.
 */
class TransformTest {

    @Test
    void orthogonalTransformsMatchHandCalculatedPixelsAndRestoreOnFullCycles() {
        PixelImage src = imageFromPixels(3, 2, new int[] {
                0xFF010101, 0xFF020202, 0xFF030303,
                0xFF040404, 0xFF050505, 0xFF060606
        });
        int[] originalData = src.data().clone();

        PixelImage cw1 = AffineTransformer.transformOrtho(src, AffineTransformer.OrthoTransform.ROTATE_90_CW);
        assertEquals(2, cw1.width());
        assertEquals(3, cw1.height());
        assertArrayEquals(
                new int[] {
                        0xFF040404, 0xFF010101,
                        0xFF050505, 0xFF020202,
                        0xFF060606, 0xFF030303
                },
                cw1.data());

        PixelImage ccw1 = AffineTransformer.transformOrtho(src, AffineTransformer.OrthoTransform.ROTATE_90_CCW);
        assertEquals(2, ccw1.width());
        assertEquals(3, ccw1.height());
        assertArrayEquals(
                new int[] {
                        0xFF030303, 0xFF060606,
                        0xFF020202, 0xFF050505,
                        0xFF010101, 0xFF040404
                },
                ccw1.data());

        PixelImage rot180 = AffineTransformer.transformOrtho(src, AffineTransformer.OrthoTransform.ROTATE_180);
        assertArrayEquals(
                new int[] {
                        0xFF060606, 0xFF050505, 0xFF040404,
                        0xFF030303, 0xFF020202, 0xFF010101
                },
                rot180.data());

        PixelImage flipH = AffineTransformer.transformOrtho(src, AffineTransformer.OrthoTransform.FLIP_HORIZONTAL);
        assertArrayEquals(
                new int[] {
                        0xFF030303, 0xFF020202, 0xFF010101,
                        0xFF060606, 0xFF050505, 0xFF040404
                },
                flipH.data());

        PixelImage flipV = AffineTransformer.transformOrtho(src, AffineTransformer.OrthoTransform.FLIP_VERTICAL);
        assertArrayEquals(
                new int[] {
                        0xFF040404, 0xFF050505, 0xFF060606,
                        0xFF010101, 0xFF020202, 0xFF030303
                },
                flipV.data());

        // 4x CW, 4x CCW, 2x 180, 2x flipH, 2x flipV, and algebraic identities
        PixelImage cw4 = cw1;
        PixelImage ccw4 = ccw1;
        for (int i = 0; i < 3; i++) {
            cw4 = AffineTransformer.transformOrtho(cw4, AffineTransformer.OrthoTransform.ROTATE_90_CW);
            ccw4 = AffineTransformer.transformOrtho(ccw4, AffineTransformer.OrthoTransform.ROTATE_90_CCW);
        }
        assertArrayEquals(originalData, cw4.data());
        assertArrayEquals(originalData, ccw4.data());
        assertArrayEquals(
                originalData,
                AffineTransformer.transformOrtho(rot180, AffineTransformer.OrthoTransform.ROTATE_180).data());
        assertArrayEquals(
                originalData,
                AffineTransformer.transformOrtho(flipH, AffineTransformer.OrthoTransform.FLIP_HORIZONTAL).data());
        assertArrayEquals(
                originalData,
                AffineTransformer.transformOrtho(flipV, AffineTransformer.OrthoTransform.FLIP_VERTICAL).data());
        assertArrayEquals(
                rot180.data(),
                AffineTransformer.transformOrtho(flipH, AffineTransformer.OrthoTransform.FLIP_VERTICAL).data());
        assertArrayEquals(
                originalData,
                AffineTransformer.transformOrtho(cw1, AffineTransformer.OrthoTransform.ROTATE_90_CCW).data());

        // Parallel size (128x96) 4x CW exact round-trip and 1x1
        PixelImage large = new PixelImage(128, 96);
        for (int i = 0; i < large.data().length; i++) {
            large.data()[i] = 0xFF000000 | (i * 0x9E3779B1);
        }
        PixelImage largeTurn = large;
        for (int i = 0; i < 4; i++) {
            largeTurn = AffineTransformer.transformOrtho(largeTurn, AffineTransformer.OrthoTransform.ROTATE_90_CW);
        }
        assertEquals(128, largeTurn.width());
        assertEquals(96, largeTurn.height());
        assertArrayEquals(large.data(), largeTurn.data());

        PixelImage one = imageFromPixels(1, 1, new int[] {0x80AABBCC});
        assertArrayEquals(
                one.data(),
                AffineTransformer.transformOrtho(one, AffineTransformer.OrthoTransform.ROTATE_90_CW).data());

        assertArrayEquals(originalData, src.data());
    }

    @Test
    void maskSelectionAndLayerOffsetsTransformOrthogonally() {
        assertNull(AffineTransformer.transformOrtho((Selection) null, AffineTransformer.OrthoTransform.ROTATE_90_CW));

        Selection empty = Selection.empty(5, 3);
        Selection emptyCw = AffineTransformer.transformOrtho(empty, AffineTransformer.OrthoTransform.ROTATE_90_CW);
        assertTrue(emptyCw.isEmpty());
        assertEquals(3, emptyCw.width());
        assertEquals(5, emptyCw.height());

        Mask mask = new Mask(4, 2);
        mask.set(0, 0, 200);
        mask.set(3, 1, 90);
        Selection sel = new Selection(mask);
        Selection rotated = AffineTransformer.transformOrtho(sel, AffineTransformer.OrthoTransform.ROTATE_90_CW);
        assertEquals(2, rotated.width());
        assertEquals(4, rotated.height());
        assertEquals(200, rotated.coverage(1, 0));
        assertEquals(90, rotated.coverage(0, 3));

        // Layer 3x1 at offset (1, 2) in 10x6 doc -> 4x ROTATE_90_CW restores exact offset
        int ox = 1;
        int oy = 2;
        int lw = 3;
        int lh = 1;
        int dw = 10;
        int dh = 6;
        for (int i = 0; i < 4; i++) {
            int[] next = AffineTransformer.transformOffset(
                    ox, oy, lw, lh, dw, dh, AffineTransformer.OrthoTransform.ROTATE_90_CW);
            ox = next[0];
            oy = next[1];
            int tmpL = lw;
            lw = lh;
            lh = tmpL;
            int tmpD = dw;
            dw = dh;
            dh = tmpD;
        }
        assertEquals(1, ox);
        assertEquals(2, oy);
        assertEquals(3, lw);
        assertEquals(1, lh);
    }

    @Test
    void transformLayerMatches90CwRotationScales2xAndKeepsOutsideTransparent() {
        PixelImage src = new PixelImage(4, 4);
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                src.data()[y * 4 + x] = 0xFF000000 | ((x * 60 + 20) << 16) | ((y * 60 + 20) << 8) | 0x40;
            }
        }
        PixelImage expectedCw = AffineTransformer.transformOrtho(src, AffineTransformer.OrthoTransform.ROTATE_90_CW);

        AffineTransformer.TransformResult rotated = AffineTransformer.transformLayer(
                src,
                0,
                0,
                2.0,
                2.0,
                0.0,
                0.0,
                1.0,
                1.0,
                Math.PI / 2.0,
                Resampler.Method.BILINEAR,
                CancelToken.none());
        // Expanded 1px AA border around [0..4) -> offset (-1, -1), size 6x6
        assertEquals(-1, rotated.offsetX());
        assertEquals(-1, rotated.offsetY());
        assertEquals(6, rotated.pixels().width());
        assertEquals(6, rotated.pixels().height());

        for (int y = 0; y < 6; y++) {
            for (int x = 0; x < 6; x++) {
                int docX = rotated.offsetX() + x;
                int docY = rotated.offsetY() + y;
                int actual = rotated.pixels().data()[y * 6 + x];
                if (docX >= 0 && docX < 4 && docY >= 0 && docY < 4) {
                    int expected = expectedCw.data()[docY * 4 + docX];
                    assertPixelClose(expected, actual, 1);
                } else {
                    assertEquals(0, actual, "Outside rotated bounds must be transparent at doc " + docX + "," + docY);
                }
            }
        }

        // Scale 2x around pivot (10, 20) with translation (5, -3)
        PixelImage box = imageFromPixels(2, 2, new int[] {
                0xFFFF0000, 0xFFFF0000,
                0xFFFF0000, 0xFFFF0000
        });
        AffineTransformer.TransformResult scaled = AffineTransformer.transformLayer(
                box,
                10,
                20,
                10.0,
                20.0,
                5.0,
                -3.0,
                2.0,
                2.0,
                0.0,
                Resampler.Method.BICUBIC,
                CancelToken.none());
        // Source [10..12]x[20..22] scaled 2x from (10,20) + (5,-3) -> [15..19]x[17..21], padded by 1 -> offset (14,16), size 6x6
        assertEquals(
                new Rect(14, 16, 6, 6),
                new Rect(scaled.offsetX(), scaled.offsetY(), scaled.pixels().width(), scaled.pixels().height()));
        // Interior [16..18) x [18..20) is opaque red; AA rim and margin preserve pure red (255,0,0) with no dark halo.
        for (int y = 0; y < 6; y++) {
            for (int x = 0; x < 6; x++) {
                int docX = scaled.offsetX() + x;
                int docY = scaled.offsetY() + y;
                int argb = scaled.pixels().data()[y * 6 + x];
                int a = (argb >>> 24) & 0xFF;
                if (docX >= 16 && docX < 18 && docY >= 18 && docY < 20) {
                    assertEquals(0xFFFF0000, argb);
                } else if (a > 0) {
                    assertEquals(255, (argb >>> 16) & 0xFF);
                    assertEquals(0, (argb >>> 8) & 0xFF);
                    assertEquals(0, argb & 0xFF);
                }
            }
        }

        // With NEAREST, the 2x scaled box [15..19)x[17..21) is opaque red and the entire 1px border is transparent (0).
        AffineTransformer.TransformResult scaledNearest = AffineTransformer.transformLayer(
                box, 10, 20, 10.0, 20.0, 5.0, -3.0, 2.0, 2.0, 0.0, Resampler.Method.NEAREST, CancelToken.none());
        for (int y = 0; y < 6; y++) {
            for (int x = 0; x < 6; x++) {
                int docX = scaledNearest.offsetX() + x;
                int docY = scaledNearest.offsetY() + y;
                int expected = (docX >= 15 && docX < 19 && docY >= 17 && docY < 21) ? 0xFFFF0000 : 0;
                assertEquals(expected, scaledNearest.pixels().data()[y * 6 + x]);
            }
        }
    }

    @Test
    void transformLayerHandlesTinyScaleOneByOneCancellationAndValidation() {
        PixelImage one = imageFromPixels(1, 1, new int[] {0xFFAA5500});
        AffineTransformer.TransformResult tiny = AffineTransformer.transformLayer(
                one, 0, 0, 0.5, 0.5, 0.0, 0.0, 0.0, 0.0, 0.0, Resampler.Method.BILINEAR, CancelToken.none());
        assertTrue(tiny.pixels().width() >= 1 && tiny.pixels().height() >= 1);

        PixelImage large = new PixelImage(128, 96);
        CancelToken cancelled = new CancelToken();
        cancelled.cancel();
        assertThrows(
                CancellationException.class,
                () -> AffineTransformer.transformLayer(
                        large, 0, 0, 64, 48, 0, 0, 1, 1, 0.3, Resampler.Method.BILINEAR, cancelled));
        assertThrows(
                IllegalArgumentException.class,
                () -> AffineTransformer.transformLayer(
                        one, 0, 0, Double.NaN, 0, 0, 0, 1, 1, 0, Resampler.Method.NEAREST, null));
    }

    private static PixelImage imageFromPixels(int w, int h, int[] pixels) {
        PixelImage img = new PixelImage(w, h);
        System.arraycopy(pixels, 0, img.data(), 0, pixels.length);
        return img;
    }

    private static void assertPixelClose(int expected, int actual, int maxDelta) {
        for (int shift = 24; shift >= 0; shift -= 8) {
            int ec = (expected >>> shift) & 0xFF;
            int ac = (actual >>> shift) & 0xFF;
            assertTrue(Math.abs(ec - ac) <= maxDelta, "Expected " + ec + " got " + ac);
        }
    }
}
