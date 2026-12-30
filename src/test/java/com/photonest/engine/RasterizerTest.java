package com.photonest.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.PixelImage;
import com.photonest.core.TextSpec;
import com.photonest.core.TextSpec.Alignment;
import com.photonest.engine.ShapeRasterizer.RenderedShape;
import com.photonest.engine.ShapeRasterizer.ShapeType;
import java.awt.Font;
import java.util.List;
import org.junit.jupiter.api.Test;

class RasterizerTest {

    @Test
    void availableFontFamiliesIncludesLogicalFamilies() {
        List<String> families = TextRasterizer.availableFontFamilies();
        assertFalse(families.isEmpty());
        assertTrue(families.contains("SansSerif"));
        assertTrue(families.contains("Serif"));
        assertTrue(families.contains("Monospaced"));
    }

    @Test
    void resolveFontFallsBackForGujaratiText() {
        TextSpec gujarati = new TextSpec(
                "ફોટોનેસ્ટ ગુજરાતી",
                "Monospaced",
                28.0,
                0xFFFFFFFF,
                false,
                false,
                Alignment.LEFT);
        Font resolved = TextRasterizer.resolveFont(gujarati);
        assertNotNull(resolved);
        assertEquals(
                -1,
                resolved.canDisplayUpTo(gujarati.text()),
                "Resolved font should display Gujarati text: " + resolved.getFamily());
    }

    @Test
    void textRasterizerRendersEnglishGujaratiAndMixedWithStraightArgb() {
        int white = 0xFFFFFFFF;
        int yellow = 0xFFFFFF00;

        PixelImage english = TextRasterizer.rasterize(
                new TextSpec("Hello World", "SansSerif", 36.0, white, false, false, Alignment.LEFT));
        assertNonEmptyAndNoDarkHalo(english, 255, 255, 255);

        PixelImage gujarati = TextRasterizer.rasterize(
                new TextSpec("ફોટોનેસ્ટ ગુજરાતી", "SansSerif", 36.0, yellow, false, false, Alignment.LEFT));
        assertNonEmptyAndNoDarkHalo(gujarati, 255, 255, 0);

        PixelImage mixed = TextRasterizer.rasterize(
                new TextSpec("Photonest ફોટોનેસ્ટ", "Monospaced", 36.0, white, true, false, Alignment.LEFT));
        assertNonEmptyAndNoDarkHalo(mixed, 255, 255, 255);
    }

    @Test
    void textRasterizerAlignsMultiLineTextAndGrowsHeight() {
        String singleLine = "LongerLine";
        String multiLine = "Hi\nMuchLongerLine";

        PixelImage single = TextRasterizer.rasterize(
                new TextSpec(singleLine, "SansSerif", 28.0, 0xFF000000, false, false, Alignment.LEFT));
        PixelImage left = TextRasterizer.rasterize(
                new TextSpec(multiLine, "SansSerif", 28.0, 0xFF000000, false, false, Alignment.LEFT));
        PixelImage center = TextRasterizer.rasterize(
                new TextSpec(multiLine, "SansSerif", 28.0, 0xFF000000, false, false, Alignment.CENTER));
        PixelImage right = TextRasterizer.rasterize(
                new TextSpec(multiLine, "SansSerif", 28.0, 0xFF000000, false, false, Alignment.RIGHT));

        assertTrue(left.height() > single.height(), "Multi-line text must be taller than single line");

        int topBandYStart = 2;
        int topBandYEnd = Math.min(left.height() / 2, 20);
        int leftFirstX = firstOpaqueXInBand(left, topBandYStart, topBandYEnd);
        int centerFirstX = firstOpaqueXInBand(center, topBandYStart, topBandYEnd);
        int rightFirstX = firstOpaqueXInBand(right, topBandYStart, topBandYEnd);

        assertTrue(leftFirstX < centerFirstX, "LEFT (" + leftFirstX + ") should be left of CENTER (" + centerFirstX + ")");
        assertTrue(centerFirstX < rightFirstX, "CENTER (" + centerFirstX + ") should be left of RIGHT (" + rightFirstX + ")");
    }

    @Test
    void textRasterizerEmptyOrTransparentReturnsOneByOneTransparent() {
        PixelImage empty = TextRasterizer.rasterize(
                new TextSpec("", "SansSerif", 24.0, 0xFF000000, false, false, Alignment.LEFT));
        assertEquals(1, empty.width());
        assertEquals(1, empty.height());
        assertEquals(0, empty.data()[0]);

        PixelImage spaces = TextRasterizer.rasterize(
                new TextSpec("   ", "SansSerif", 24.0, 0xFF000000, false, false, Alignment.LEFT));
        assertEquals(1, spaces.width());
        assertEquals(1, spaces.height());
        assertEquals(0, spaces.data()[0]);

        PixelImage zeroAlpha = TextRasterizer.rasterize(
                new TextSpec("Hello", "SansSerif", 24.0, 0x00FFFFFF, false, false, Alignment.LEFT));
        assertEquals(1, zeroAlpha.width());
        assertEquals(1, zeroAlpha.height());
        assertEquals(0, zeroAlpha.data()[0]);
    }

    @Test
    void shapeRasterizerRectangleBoundsAndFill() {
        int fill = 0xFF3366CC;
        RenderedShape shape = ShapeRasterizer.rasterize(
                ShapeType.RECTANGLE, 10, 20, 50, 40, true, fill, false, 0, 0, 0);
        assertEquals(8, shape.offsetX());
        assertEquals(18, shape.offsetY());
        assertEquals(44, shape.pixels().width());
        assertEquals(24, shape.pixels().height());

        // Interior pixel at doc (30, 30) -> local (22, 12)
        int centerPixel = shape.pixels().data()[12 * shape.pixels().width() + 22];
        assertEquals(fill, centerPixel);

        // Reversed drag coordinates produce identical bounds and center pixel
        RenderedShape reversed = ShapeRasterizer.rasterize(
                ShapeType.RECTANGLE, 50, 40, 10, 20, true, fill, false, 0, 0, 0);
        assertEquals(shape.offsetX(), reversed.offsetX());
        assertEquals(shape.offsetY(), reversed.offsetY());
        assertEquals(shape.pixels().width(), reversed.pixels().width());
        assertEquals(shape.pixels().height(), reversed.pixels().height());
    }

    @Test
    void shapeRasterizerRoundedRectAndEllipseHaveTransparentCornersAndNoHalo() {
        int white = 0xFFFFFFFF;
        int yellow = 0xFFFFFF00;

        RenderedShape rounded = ShapeRasterizer.rasterize(
                ShapeType.ROUNDED_RECTANGLE, 0, 0, 60, 60, true, white, true, yellow, 4.0, 16.0);
        assertEquals(0, rounded.pixels().data()[0], "Top-left pad pixel must be transparent");
        assertEquals(0, rounded.pixels().data()[2 * rounded.pixels().width() + 2],
                "Rounded corner at (0,0) doc must be transparent");
        assertNonEmptyAndNoDarkHalo(rounded.pixels(), 255, 255, 0);

        RenderedShape ellipse = ShapeRasterizer.rasterize(
                ShapeType.ELLIPSE, 0, 0, 60, 60, false, 0, true, white, 4.0, 0);
        assertEquals(0, ellipse.pixels().data()[2 * ellipse.pixels().width() + 2],
                "Ellipse corner must be transparent");
        assertNonEmptyAndNoDarkHalo(ellipse.pixels(), 255, 255, 255);
    }

    @Test
    void shapeRasterizerLineStrokesWithRoundCapAndNoHalo() {
        int white = 0xFFFFFFFF;
        RenderedShape line = ShapeRasterizer.rasterize(
                ShapeType.LINE, 10, 10, 70, 50, false, 0, true, white, 6.0, 0);
        assertTrue(line.pixels().width() > 60);
        assertTrue(line.pixels().height() > 40);
        assertNonEmptyAndNoDarkHalo(line.pixels(), 255, 255, 255);

        // Line with filled=true, stroked=false still strokes using fillArgb
        RenderedShape lineFillFallback = ShapeRasterizer.rasterize(
                ShapeType.LINE, 10, 10, 40, 10, true, 0xFFFFFF00, false, 0, 4.0, 0);
        assertNonEmptyAndNoDarkHalo(lineFillFallback.pixels(), 255, 255, 0);
    }

    @Test
    void shapeRasterizerNeitherFilledNorStrokedReturnsOneByOneTransparent() {
        RenderedShape empty = ShapeRasterizer.rasterize(
                ShapeType.RECTANGLE, 12.7, 24.3, 50.0, 60.0, false, 0xFFFF0000, false, 0xFF00FF00, 3.0, 0);
        assertEquals(12, empty.offsetX());
        assertEquals(24, empty.offsetY());
        assertEquals(1, empty.pixels().width());
        assertEquals(1, empty.pixels().height());
        assertEquals(0, empty.pixels().data()[0]);
    }

    private static void assertNonEmptyAndNoDarkHalo(
            PixelImage img, int expectedR, int expectedG, int expectedB) {
        int[] data = img.data();
        int opaqueCount = 0;
        int aaEdgeCount = 0;
        for (int argb : data) {
            int a = (argb >>> 24) & 0xFF;
            if (a == 0) {
                continue;
            }
            int r = (argb >>> 16) & 0xFF;
            int g = (argb >>> 8) & 0xFF;
            int b = argb & 0xFF;
            if (a == 255) {
                opaqueCount++;
                if (expectedR > 200) {
                    assertTrue(r >= 200);
                }
                if (expectedG > 200) {
                    assertTrue(g >= 200);
                }
                if (expectedB > 200) {
                    assertTrue(b >= 200);
                }
            } else {
                aaEdgeCount++;
                // Straight ARGB edge pixels must retain bright color channels (no premul darkening).
                if (a >= 32) {
                    if (expectedR == 255) {
                        assertTrue(r >= 220, "Premultiplied halo detected on R=" + r + " at alpha=" + a);
                    }
                    if (expectedG == 255) {
                        assertTrue(g >= 220, "Premultiplied halo detected on G=" + g + " at alpha=" + a);
                    }
                    if (expectedB == 255) {
                        assertTrue(b >= 220, "Premultiplied halo detected on B=" + b + " at alpha=" + a);
                    }
                }
            }
        }
        assertTrue(opaqueCount > 0, "Expected opaque rendered pixels");
        assertTrue(aaEdgeCount > 0, "Expected anti-aliased edge pixels with alpha in 1..254");
    }

    private static int firstOpaqueXInBand(PixelImage img, int yStart, int yEnd) {
        int w = img.width();
        int[] data = img.data();
        for (int x = 0; x < w; x++) {
            for (int y = yStart; y < yEnd; y++) {
                if (((data[y * w + x] >>> 24) & 0xFF) > 16) {
                    return x;
                }
            }
        }
        return w;
    }
}
