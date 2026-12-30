package com.photonest.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link PixelImage}.
 */
class PixelImageTest {

    @Test
    void rejectsNonPositiveAndOverflowingDimensions() {
        assertThrows(IllegalArgumentException.class, () -> new PixelImage(0, 10));
        assertThrows(IllegalArgumentException.class, () -> new PixelImage(10, 0));
        assertThrows(IllegalArgumentException.class, () -> new PixelImage(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PixelImage(-1, 5));
        assertThrows(IllegalArgumentException.class, () -> new PixelImage(5, -1));
        assertThrows(IllegalArgumentException.class, () -> new PixelImage(-4, -4));

        // 65536 * 32768 == 2^31 == Integer.MAX_VALUE + 1L
        assertThrows(IllegalArgumentException.class, () -> new PixelImage(65_536, 32_768));
        assertThrows(IllegalArgumentException.class, () -> new PixelImage(46_341, 46_341));
        assertThrows(IllegalArgumentException.class, () -> new PixelImage(Integer.MAX_VALUE, 2));
    }

    @Test
    void initializesTransparentRowMajorBufferAndSupportsOneByOne() {
        PixelImage oneByOne = new PixelImage(1, 1);
        assertEquals(1, oneByOne.width());
        assertEquals(1, oneByOne.height());
        assertEquals(new Rect(0, 0, 1, 1), oneByOne.bounds());
        assertArrayEquals(new int[] {0}, oneByOne.data());

        PixelImage img = new PixelImage(3, 2);
        assertEquals(3, img.width());
        assertEquals(2, img.height());
        assertEquals(new Rect(0, 0, 3, 2), img.bounds());
        assertArrayEquals(new int[] {0, 0, 0, 0, 0, 0}, img.data());

        int[] live = img.data();
        assertSame(live, img.data());
        // Row-major: y * width + x
        live[0 * 3 + 0] = 0xFF112233;
        live[0 * 3 + 2] = 0x80AABBCC;
        live[1 * 3 + 1] = 0x00445566;
        assertEquals(0xFF112233, img.data()[0]);
        assertEquals(0x80AABBCC, img.data()[2]);
        assertEquals(0x00445566, img.data()[4]);
    }

    @Test
    void copyCreatesIndependentDeepCopy() {
        PixelImage original = new PixelImage(2, 2);
        original.data()[0] = 0xFF010203;
        original.data()[1] = 0x80102030;
        original.data()[2] = 0x00000000;
        original.data()[3] = 0xFFFFFFFF;

        PixelImage copy = original.copy();
        assertNotSame(original, copy);
        assertNotSame(original.data(), copy.data());
        assertEquals(2, copy.width());
        assertEquals(2, copy.height());
        assertArrayEquals(original.data(), copy.data());

        copy.data()[0] = 0xFF999999;
        original.data()[3] = 0x11223344;
        assertEquals(0xFF010203, original.data()[0]);
        assertEquals(0xFFFFFFFF, copy.data()[3]);
    }

    @Test
    void copyRegionExtractsExactPixelsIncludingOneByOneAndFullBounds() {
        PixelImage img = new PixelImage(4, 3);
        int[] expectedFull = {
                0xFF000000, 0xFF000001, 0xFF000002, 0xFF000003,
                0x80010000, 0x00010001, 0x40010002, 0xFF010003,
                0xFF020000, 0xFF020001, 0xFF020002, 0x00000000
        };
        System.arraycopy(expectedFull, 0, img.data(), 0, expectedFull.length);

        PixelImage sub = img.copyRegion(new Rect(1, 1, 2, 2));
        assertEquals(2, sub.width());
        assertEquals(2, sub.height());
        assertArrayEquals(new int[] {0x00010001, 0x40010002, 0xFF020001, 0xFF020002}, sub.data());

        PixelImage corner = img.copyRegion(new Rect(3, 2, 1, 1));
        assertEquals(1, corner.width());
        assertEquals(1, corner.height());
        assertArrayEquals(new int[] {0x00000000}, corner.data());

        PixelImage full = img.copyRegion(img.bounds());
        assertArrayEquals(expectedFull, full.data());

        // Mutating extracted region does not mutate source
        sub.data()[0] = 0xFFABCDEF;
        assertEquals(0x00010001, img.data()[1 * 4 + 1]);
    }

    @Test
    void copyRegionRejectsNullEmptyAndOutOfBounds() {
        PixelImage img = new PixelImage(4, 3);

        assertThrows(NullPointerException.class, () -> img.copyRegion(null));
        assertThrows(IllegalArgumentException.class, () -> img.copyRegion(Rect.EMPTY));
        assertThrows(IllegalArgumentException.class, () -> img.copyRegion(new Rect(1, 1, 0, 2)));
        assertThrows(IllegalArgumentException.class, () -> img.copyRegion(new Rect(1, 1, 2, -1)));
        assertThrows(IllegalArgumentException.class, () -> img.copyRegion(new Rect(-1, 0, 2, 2)));
        assertThrows(IllegalArgumentException.class, () -> img.copyRegion(new Rect(0, -1, 2, 2)));
        assertThrows(IllegalArgumentException.class, () -> img.copyRegion(new Rect(3, 0, 2, 2)));
        assertThrows(IllegalArgumentException.class, () -> img.copyRegion(new Rect(0, 2, 2, 2)));
        assertThrows(IllegalArgumentException.class, () -> img.copyRegion(new Rect(1, 0, Integer.MAX_VALUE, 1)));
    }

    @Test
    void writeRegionReplacesWithoutAlphaBlending() {
        PixelImage dst = new PixelImage(3, 2);
        Arrays.fill(dst.data(), 0xFF112233);

        PixelImage src = new PixelImage(2, 1);
        src.data()[0] = 0x00000000; // alpha 0 must still overwrite opaque destination
        src.data()[1] = 0x80445566; // semi-transparent must replace, not blend

        dst.writeRegion(src, 1, 1);

        assertArrayEquals(
                new int[] {
                        0xFF112233, 0xFF112233, 0xFF112233,
                        0xFF112233, 0x00000000, 0x80445566
                },
                dst.data());
    }

    @Test
    void writeRegionClipsAllEdgesAndIgnoresCompletelyOutsideWrites() {
        assertThrows(NullPointerException.class, () -> new PixelImage(2, 2).writeRegion(null, 0, 0));

        PixelImage src = new PixelImage(2, 2);
        src.data()[0] = 1;
        src.data()[1] = 2;
        src.data()[2] = 3;
        src.data()[3] = 4;

        // Left clip
        PixelImage leftClip = filled(3, 3, 9);
        leftClip.writeRegion(src, -1, 1);
        assertArrayEquals(new int[] {
                9, 9, 9,
                2, 9, 9,
                4, 9, 9
        }, leftClip.data());

        // Top clip
        PixelImage topClip = filled(3, 3, 9);
        topClip.writeRegion(src, 1, -1);
        assertArrayEquals(new int[] {
                9, 3, 4,
                9, 9, 9,
                9, 9, 9
        }, topClip.data());

        // Right clip
        PixelImage rightClip = filled(3, 3, 9);
        rightClip.writeRegion(src, 2, 1);
        assertArrayEquals(new int[] {
                9, 9, 9,
                9, 9, 1,
                9, 9, 3
        }, rightClip.data());

        // Bottom clip
        PixelImage bottomClip = filled(3, 3, 9);
        bottomClip.writeRegion(src, 0, 2);
        assertArrayEquals(new int[] {
                9, 9, 9,
                9, 9, 9,
                1, 2, 9
        }, bottomClip.data());

        // All four edges clipped simultaneously: 4x4 src written at (-1, -1) onto 2x2 dst
        PixelImage bigSrc = new PixelImage(4, 4);
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                bigSrc.data()[y * 4 + x] = y * 100 + x;
            }
        }
        PixelImage smallDst = filled(2, 2, 999);
        smallDst.writeRegion(bigSrc, -1, -1);
        assertArrayEquals(new int[] {101, 102, 201, 202}, smallDst.data());

        // Completely outside: left, top, right, bottom, and extreme coordinates
        PixelImage untouched = filled(2, 2, 77);
        untouched.writeRegion(src, -2, 0);
        untouched.writeRegion(src, 0, -2);
        untouched.writeRegion(src, 2, 0);
        untouched.writeRegion(src, 0, 2);
        untouched.writeRegion(src, Integer.MIN_VALUE, 0);
        untouched.writeRegion(src, Integer.MAX_VALUE, 0);
        untouched.writeRegion(src, 0, Integer.MIN_VALUE);
        untouched.writeRegion(src, 0, Integer.MAX_VALUE);
        assertArrayEquals(new int[] {77, 77, 77, 77}, untouched.data());
    }

    @Test
    void writeRegionHandlesSelfAliasingAcrossAllDirections() {
        // Positive dy (classic row-overwrite trap if copied top-down in place)
        PixelImage down = sequentialGrid(3, 4);
        down.writeRegion(down, 0, 1);
        assertArrayEquals(new int[] {
                0xFF000000, 0xFF000001, 0xFF000002,
                0xFF000000, 0xFF000001, 0xFF000002,
                0xFF000100, 0xFF000101, 0xFF000102,
                0xFF000200, 0xFF000201, 0xFF000202
        }, down.data());

        // Positive dx and dy
        PixelImage downRight = sequentialGrid(3, 4);
        downRight.writeRegion(downRight, 1, 1);
        assertArrayEquals(new int[] {
                0xFF000000, 0xFF000001, 0xFF000002,
                0xFF000100, 0xFF000000, 0xFF000001,
                0xFF000200, 0xFF000100, 0xFF000101,
                0xFF000300, 0xFF000200, 0xFF000201
        }, downRight.data());

        // Positive dx within same row
        PixelImage right = sequentialGrid(3, 2);
        right.writeRegion(right, 1, 0);
        assertArrayEquals(new int[] {
                0xFF000000, 0xFF000000, 0xFF000001,
                0xFF000100, 0xFF000100, 0xFF000101
        }, right.data());

        // Negative dx and dy
        PixelImage upLeft = sequentialGrid(3, 3);
        upLeft.writeRegion(upLeft, -1, -1);
        assertArrayEquals(new int[] {
                0xFF000101, 0xFF000102, 0xFF000002,
                0xFF000201, 0xFF000202, 0xFF000102,
                0xFF000200, 0xFF000201, 0xFF000202
        }, upLeft.data());

        // Zero shift
        PixelImage same = sequentialGrid(2, 2);
        same.writeRegion(same, 0, 0);
        assertArrayEquals(new int[] {0xFF000000, 0xFF000001, 0xFF000100, 0xFF000101}, same.data());
    }

    private static PixelImage filled(int width, int height, int argb) {
        PixelImage img = new PixelImage(width, height);
        Arrays.fill(img.data(), argb);
        return img;
    }

    private static PixelImage sequentialGrid(int width, int height) {
        PixelImage img = new PixelImage(width, height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                img.data()[y * width + x] = 0xFF000000 | (y << 8) | x;
            }
        }
        return img;
    }
}
