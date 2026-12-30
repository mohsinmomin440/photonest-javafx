package com.photonest.selection;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.CancelToken;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.Selection;
import java.util.Arrays;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link FloodFill} covering tolerance matching, transparency rules,
 * 4-connected walls, concave/spiral shapes, selection clipping, cancellation, and 40 MP fills.
 */
class FloodFillTest {

    @Test
    void matchesImplementsToleranceClampingAndTransparentShortcut() {
        // Two fully transparent pixels with completely different RGB always match, even at tol <= 0
        assertTrue(FloodFill.matches(0x00112233, 0x00AABBCC, 0));
        assertTrue(FloodFill.matches(0x00000000, 0x00FFFFFF, -10));

        // Non-zero alpha disables transparent shortcut and checks all 4 channels
        assertFalse(FloodFill.matches(0x00112233, 0x01112233, 0));
        assertTrue(FloodFill.matches(0x00112233, 0x01112233, 1));
        assertFalse(FloodFill.matches(0x00000000, 0x05100000, 15));
        assertTrue(FloodFill.matches(0x00000000, 0x05100000, 16));

        int seed = 0xFF648096; // A=255, R=100, G=128, B=150
        assertTrue(FloodFill.matches(seed, seed, 0));
        assertFalse(FloodFill.matches(0xFF658096, seed, 0)); // dR=1
        assertTrue(FloodFill.matches(0xFF6E8A8C, seed, 10)); // dR=+10, dG=+10, dB=-10
        assertFalse(FloodFill.matches(0xFF6F8A8C, seed, 10)); // dR=11
        assertFalse(FloodFill.matches(0xFF6E8B8C, seed, 10)); // dG=11
        assertFalse(FloodFill.matches(0xFF6E8A8B, seed, 10)); // dB=-11
        assertFalse(FloodFill.matches(0xF4648096, seed, 10)); // dA=-11
        assertTrue(FloodFill.matches(0xF5648096, seed, 10)); // dA=-10

        // Tolerance > 255 clamps to 255 so extremes match
        assertTrue(FloodFill.matches(0xFF000000, 0xFFFFFFFF, 500));
        assertTrue(FloodFill.matches(0x01000000, 0xFFFFFFFF, 255));
    }

    @Test
    void contiguousVsNonContiguousRespectsDiagonalWallsAndTransparentRegions() {
        int bg = 0xFF204060;
        int wall = 0xFFFF0000;
        // 5x5 with anti-diagonal 1px wall from (4,0) to (0,4): tests 4-connectivity barrier
        PixelImage image = imageFromGrid(5, 5, new int[] {
                bg,   bg,   bg,   bg,   wall,
                bg,   bg,   bg,   wall, bg,
                bg,   bg,   wall, bg,   bg,
                bg,   wall, bg,   bg,   bg,
                wall, bg,   bg,   bg,   bg
        });

        Mask topLeft = FloodFill.fillMask(image, 0, 0, 0, true);
        assertMaskEquals(topLeft, 5, 5, new int[] {
                255, 255, 255, 255, 0,
                255, 255, 255, 0,   0,
                255, 255, 0,   0,   0,
                255, 0,   0,   0,   0,
                0,   0,   0,   0,   0
        });

        Mask bottomRight = FloodFill.fillMask(image, 4, 4, 0, true);
        assertMaskEquals(bottomRight, 5, 5, new int[] {
                0, 0, 0, 0, 0,
                0, 0, 0, 0, 255,
                0, 0, 0, 255, 255,
                0, 0, 255, 255, 255,
                0, 255, 255, 255, 255
        });

        Mask nonContiguous = FloodFill.fillMask(image, 0, 0, 0, false);
        assertMaskEquals(nonContiguous, 5, 5, new int[] {
                255, 255, 255, 255, 0,
                255, 255, 255, 0,   255,
                255, 255, 0,   255, 255,
                255, 0,   255, 255, 255,
                0,   255, 255, 255, 255
        });

        // Transparent pixels with differing hidden RGB enclosed by opaque border
        int w = 0xFF000000;
        PixelImage transparentMix = imageFromGrid(4, 3, new int[] {
                0x00112233, 0x00AABBCC, w, 0x00998877,
                0x00000000, w,          w, 0x00FFFFFF,
                0x00445566, 0x00778899, w, 0x00010203
        });
        Mask transparentIsland = FloodFill.fillMask(transparentMix, 0, 0, 0, true);
        assertMaskEquals(transparentIsland, 4, 3, new int[] {
                255, 255, 0, 0,
                255, 0,   0, 0,
                255, 255, 0, 0
        });
    }

    @Test
    void cornersConcaveUShapeAndSpiralAreFilledCompletely() {
        int a = 0xFF102030;
        int b = 0xFFFFFFFF;
        // 7x5 concave U-shape wrapping around an inner obstacle
        PixelImage uShape = imageFromGrid(7, 5, new int[] {
                b, b, b, b, b, b, b,
                b, a, b, a, a, a, b,
                b, a, b, a, b, a, b,
                b, a, a, a, b, a, b,
                b, b, b, b, b, b, b
        });

        Mask fromLeftArm = FloodFill.fillMask(uShape, 1, 1, 0, true);
        assertMaskEquals(fromLeftArm, 7, 5, new int[] {
                0, 0,   0,   0,   0, 0,   0,
                0, 255, 0,   255, 255, 255, 0,
                0, 255, 0,   255, 0,   255, 0,
                0, 255, 255, 255, 0,   255, 0,
                0, 0,   0,   0,   0,   0,   0
        });

        // All 4 corners of border color b are connected around the outer perimeter
        for (int[] corner : new int[][] {{0, 0}, {6, 0}, {0, 4}, {6, 4}}) {
            Mask borderFill = FloodFill.fillMask(uShape, corner[0], corner[1], 0, true);
            assertMaskEquals(borderFill, 7, 5, new int[] {
                    255, 255, 255, 255, 255, 255, 255,
                    255, 0,   255, 0,   0,   0,   255,
                    255, 0,   255, 0,   255, 0,   255,
                    255, 0,   0,   0,   255, 0,   255,
                    255, 255, 255, 255, 255, 255, 255
            });
        }

        // 9x9 multi-turn inward spiral (P=path, W=wall) from (0,0) to center (4,4)
        int P = 0xFF00AA00;
        int W = 0xFF000000;
        int[] spiralPixels = {
                P, P, P, P, P, P, P, P, P,
                W, W, W, W, W, W, W, W, P,
                P, P, P, P, P, P, P, W, P,
                P, W, W, W, W, W, P, W, P,
                P, W, P, P, P, W, P, W, P,
                P, W, P, W, W, W, P, W, P,
                P, W, P, P, P, P, P, W, P,
                P, W, W, W, W, W, W, W, P,
                P, P, P, P, P, P, P, P, P
        };
        int[] expectedSpiralMask = new int[81];
        for (int i = 0; i < 81; i++) {
            expectedSpiralMask[i] = spiralPixels[i] == P ? 255 : 0;
        }
        PixelImage spiral = imageFromGrid(9, 9, spiralPixels);
        assertMaskEquals(FloodFill.fillMask(spiral, 0, 0, 0, true), 9, 9, expectedSpiralMask);
        assertMaskEquals(FloodFill.fillMask(spiral, 4, 4, 0, true), 9, 9, expectedSpiralMask);

        // Adversarial comb (512x512) exercising IntStack growth beyond initial capacity
        int combSize = 512;
        PixelImage comb = new PixelImage(combSize, combSize);
        int[] combData = comb.data();
        long expectedCombCount = 0;
        for (int y = 0; y < combSize; y++) {
            int row = y * combSize;
            for (int x = 0; x < combSize; x++) {
                boolean isPath = (y % 2 == 0) || (x % 2 == 0);
                combData[row + x] = isPath ? P : W;
                if (isPath) {
                    expectedCombCount++;
                }
            }
        }
        Mask combMask = FloodFill.fillMask(comb, 0, 0, 0, true);
        assertEquals(expectedCombCount, countFilled(combMask));
    }

    @Test
    void toleranceComparesAgainstStartPixelNotNeighborToNeighbor() {
        // Step-by-step increment of +15 per column: [0, 15, 30, 45]
        // With seed at col 0 and tolerance 20, col 2 (30) must NOT match even though |30-15| <= 20.
        PixelImage ramp = imageFromGrid(4, 2, new int[] {
                0xFF000000, 0xFF0F0F0F, 0xFF1E1E1E, 0xFF2D2D2D,
                0xFF000000, 0xFF141414, 0xFF151515, 0xFF000000
        });

        Mask mask = FloodFill.fillMask(ramp, 0, 0, 20, true);
        assertMaskEquals(mask, 4, 2, new int[] {
                255, 255, 0, 0,
                255, 255, 0, 0
        });

        // Non-contiguous reaches isolated (3, 1) because it matches seed (0)
        Mask nonContig = FloodFill.fillMask(ramp, 0, 0, 20, false);
        assertMaskEquals(nonContig, 4, 2, new int[] {
                255, 255, 0, 0,
                255, 255, 0, 255
        });
    }

    @Test
    void clipSelectionConstrainsContiguousAndNonContiguousFills() {
        PixelImage uniform = new PixelImage(6, 4);
        Arrays.fill(uniform.data(), 0xFF336699);

        Mask selMask = new Mask(6, 4);
        // Island 1: (1,1)..(2,2) with partial coverage 1 and full 255
        selMask.set(1, 1, 1);
        selMask.set(2, 1, 255);
        selMask.set(1, 2, 128);
        selMask.set(2, 2, 255);
        // Island 2 separated by unselected column x=3: (4,1)..(5,2)
        selMask.set(4, 1, 200);
        selMask.set(5, 2, 255);
        Selection selection = new Selection(selMask);

        // Clicking outside selection fills nothing
        Mask outside = FloodFill.fillMask(uniform, 0, 0, 0, true, selection);
        assertEquals(0, countFilled(outside));

        // Empty selection fills nothing
        Mask emptySel = FloodFill.fillMask(uniform, 2, 1, 0, true, Selection.empty(6, 4));
        assertEquals(0, countFilled(emptySel));

        // Contiguous inside Island 1 does not cross unselected gap to Island 2
        Mask contigClipped = FloodFill.fillMask(uniform, 1, 1, 0, true, selection);
        assertMaskEquals(contigClipped, 6, 4, new int[] {
                0, 0,   0,   0, 0, 0,
                0, 255, 255, 0, 0, 0,
                0, 255, 255, 0, 0, 0,
                0, 0,   0,   0, 0, 0
        });

        // Non-contiguous inside Island 1 fills both islands within selection
        Mask nonContigClipped = FloodFill.fillMask(uniform, 1, 1, 0, false, selection);
        assertMaskEquals(nonContigClipped, 6, 4, new int[] {
                0, 0,   0,   0, 0,   0,
                0, 255, 255, 0, 255, 0,
                0, 255, 255, 0, 0,   255,
                0, 0,   0,   0, 0,   0
        });

        // Selection smaller than image must not throw and must clip safely
        Selection smallSel = new Selection(Mask.filled(2, 2, 255));
        assertEquals(0, countFilled(FloodFill.fillMask(uniform, 3, 3, 0, true, smallSel)));
        assertEquals(4, countFilled(FloodFill.fillMask(uniform, 1, 1, 0, true, smallSel)));
    }

    @Test
    void handlesOneByOneOutOfBoundsCancelTokenNullsAndNeverMutatesSource() {
        PixelImage oneByOne = imageFromGrid(1, 1, new int[] {0xFF424242});
        assertMaskEquals(FloodFill.fillMask(oneByOne, 0, 0, 0, true), 1, 1, new int[] {255});
        assertMaskEquals(FloodFill.fillMask(oneByOne, 0, 0, 0, false), 1, 1, new int[] {255});
        assertMaskEquals(FloodFill.fillMask(oneByOne, -1, 0, 0, true), 1, 1, new int[] {0});
        assertMaskEquals(FloodFill.fillMask(oneByOne, 1, 0, 0, true), 1, 1, new int[] {0});
        assertMaskEquals(FloodFill.fillMask(oneByOne, 0, -1, 0, false), 1, 1, new int[] {0});
        assertMaskEquals(FloodFill.fillMask(oneByOne, 0, 1, 0, false), 1, 1, new int[] {0});
        assertArrayEquals(new int[] {0xFF424242}, oneByOne.data());

        PixelImage src = imageFromGrid(3, 3, new int[] {
                1, 2, 3,
                4, 1, 5,
                6, 7, 1
        });
        int[] snapshot = src.data().clone();
        FloodFill.fillMask(src, 0, 0, 10, true, (CancelToken) null);
        FloodFill.fillMask(src, 0, 0, 10, false, (CancelToken) null);
        assertArrayEquals(snapshot, src.data());

        assertThrows(NullPointerException.class, () -> FloodFill.fillMask(null, 0, 0, 0, true));

        CancelToken cancelled = new CancelToken();
        cancelled.cancel();
        assertThrows(CancellationException.class, () -> FloodFill.fillMask(src, 0, 0, 0, true, cancelled));
        assertThrows(CancellationException.class, () -> FloodFill.fillMask(src, 0, 0, 0, false, cancelled));

        // Parallel non-contiguous path respects pre-cancelled token too
        PixelImage large = new PixelImage(128, 128);
        assertThrows(CancellationException.class, () -> FloodFill.fillMask(large, 0, 0, 0, false, cancelled));
    }

    @Test
    void full40MegapixelContiguousFillCompletesWithoutStackOverflow() {
        int width = 8000;
        int height = 5000;
        PixelImage image = new PixelImage(width, height);
        int[] pixels = image.data();
        int fill = 0xFF336699;
        int border = 0xFF000000;
        Arrays.fill(pixels, fill);
        // 1-pixel border around the 40 MP image so scanline hits walls on all 4 sides
        Arrays.fill(pixels, 0, width, border);
        Arrays.fill(pixels, (height - 1) * width, height * width, border);
        for (int y = 0; y < height; y++) {
            int row = y * width;
            pixels[row] = border;
            pixels[row + width - 1] = border;
        }

        Mask mask = FloodFill.fillMask(image, 4000, 2500, 0, true);
        assertEquals(width, mask.width());
        assertEquals(height, mask.height());

        byte[] data = mask.data();
        long filledCount = 0;
        for (byte b : data) {
            if ((b & 0xFF) == 255) {
                filledCount++;
            }
        }
        assertEquals((long) (width - 2) * (height - 2), filledCount);
        assertEquals(0, mask.get(0, 0));
        assertEquals(0, mask.get(width - 1, height - 1));
        assertEquals(255, mask.get(1, 1));
        assertEquals(255, mask.get(width - 2, 1));
        assertEquals(255, mask.get(1, height - 2));
        assertEquals(255, mask.get(width - 2, height - 2));
        assertFalse(mask.get(0, 2500) == 255);
    }

    private static PixelImage imageFromGrid(int width, int height, int[] pixels) {
        PixelImage image = new PixelImage(width, height);
        System.arraycopy(pixels, 0, image.data(), 0, pixels.length);
        return image;
    }

    private static void assertMaskEquals(Mask mask, int width, int height, int[] expected) {
        assertEquals(width, mask.width());
        assertEquals(height, mask.height());
        byte[] actual = mask.data();
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], actual[i] & 0xFF, "Mismatch at index " + i);
        }
    }

    private static int countFilled(Mask mask) {
        int count = 0;
        for (byte b : mask.data()) {
            if ((b & 0xFF) == 255) {
                count++;
            }
        }
        return count;
    }
}
