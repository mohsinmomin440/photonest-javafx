package com.photonest.filter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.photonest.core.Adjustment;
import com.photonest.core.CancelToken;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.Selection;
import com.photonest.engine.Histogram;
import com.photonest.filter.adjust.BrightnessContrastFilter;
import com.photonest.filter.adjust.ColorBalanceFilter;
import com.photonest.filter.adjust.CurvesFilter;
import com.photonest.filter.adjust.CurvesParams;
import com.photonest.filter.adjust.ExposureFilter;
import com.photonest.filter.adjust.GrayscaleFilter;
import com.photonest.filter.adjust.HueSaturationFilter;
import com.photonest.filter.adjust.InvertFilter;
import com.photonest.filter.adjust.LevelsFilter;
import com.photonest.filter.adjust.LevelsParams;
import com.photonest.filter.adjust.PosterizeFilter;
import com.photonest.filter.adjust.SepiaFilter;
import com.photonest.filter.adjust.ThresholdFilter;
import com.photonest.filter.adjust.WhiteBalanceFilter;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for all 12 {@code filter.adjust} adjustments, {@link SelectionBlend}, and
 * {@link Histogram} using hand-calculated expected values.
 */
class AdjustmentTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int[] MIXED_PIXELS = {
        0x00000000,
        0x00123456,
        0x01000000,
        0x806496C8,
        0xFF000000,
        0xFFFFFFFF,
        0xFFFF0000,
        0xFF00FF00,
        0xFF0000FF,
        0x40FF8001,
        0xFE112233,
        0xC07F8081
    };

    private static PixelImage mixedImage() {
        PixelImage img = new PixelImage(4, 3);
        System.arraycopy(MIXED_PIXELS, 0, img.data(), 0, MIXED_PIXELS.length);
        return img;
    }

    private static int rgb(int r, int g, int b) {
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int argb(int a, int r, int g, int b) {
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static <P> void assertIdentityPreserved(AdjustmentFilter<P> filter, P identityParams) {
        PixelImage src = mixedImage();
        int[] snapshot = src.data().clone();

        PixelImage out = filter.apply(src, identityParams, CancelToken.none());
        assertArrayEquals(snapshot, src.data(), filter.id() + " must never mutate source");
        assertArrayEquals(snapshot, out.data(), filter.id() + " identity must preserve exact pixels");

        // Also exercise parallel path (>= 4096 pixels and >= 16 rows)
        PixelImage large = new PixelImage(128, 64);
        int[] lData = large.data();
        for (int i = 0; i < lData.length; i++) {
            lData[i] = MIXED_PIXELS[i % MIXED_PIXELS.length];
        }
        int[] largeCopy = lData.clone();
        PixelImage largeOut = filter.apply(large, identityParams, CancelToken.none());
        assertArrayEquals(largeCopy, largeOut.data(), filter.id() + " parallel identity mismatch");
    }

    private static <P> void assertContractBehaviors(AdjustmentFilter<P> filter, P params) {
        PixelImage oneByOne = new PixelImage(1, 1);
        oneByOne.data()[0] = 0x806496C8;
        PixelImage out1 = filter.apply(oneByOne, params, CancelToken.none());
        assertEquals(1, out1.width());
        assertEquals(1, out1.height());
        assertEquals(0x80, (out1.data()[0] >>> 24) & 0xFF, filter.id() + " must preserve alpha");
        assertEquals(0x806496C8, oneByOne.data()[0], filter.id() + " must not mutate 1x1 src");

        PixelImage large = new PixelImage(128, 32);
        Arrays.fill(large.data(), 0xFF4080C0);
        CancelToken cancelled = new CancelToken();
        cancelled.cancel();
        assertThrows(CancellationException.class, () -> filter.apply(large, params, cancelled));

        // Alpha 0 pixels must stay transparent (alpha == 0) and semi-transparent alpha preserved
        PixelImage alphaTest = mixedImage();
        PixelImage alphaOut = filter.apply(alphaTest, params, CancelToken.none());
        for (int i = 0; i < MIXED_PIXELS.length; i++) {
            assertEquals(
                    (MIXED_PIXELS[i] >>> 24) & 0xFF,
                    (alphaOut.data()[i] >>> 24) & 0xFF,
                    filter.id() + " altered alpha at index " + i);
        }
        assertEquals(0, alphaOut.data()[0], filter.id() + " turned 0x00000000 non-zero");
    }

    private static <P> P jsonRoundTrip(FilterRegistry.ParamCodec<P> codec, P value) throws Exception {
        String json = JSON.writeValueAsString(codec.toMap(value));
        Map<String, Object> decoded = JSON.readValue(json, new TypeReference<>() {});
        return codec.fromMap(decoded);
    }

    @Test
    void allTwelveFiltersExposeExpectedIdsAndContracts() throws Exception {
        List<AdjustmentFilter<?>> filters = List.of(
                new BrightnessContrastFilter(),
                new ExposureFilter(),
                new GrayscaleFilter(),
                new InvertFilter(),
                new HueSaturationFilter(),
                new LevelsFilter(),
                new CurvesFilter(),
                new ColorBalanceFilter(),
                new WhiteBalanceFilter(),
                new ThresholdFilter(),
                new PosterizeFilter(),
                new SepiaFilter());

        Set<String> expectedIds = Set.of(
                "adjust.brightness_contrast",
                "adjust.exposure",
                "adjust.grayscale",
                "adjust.invert",
                "adjust.hue_saturation",
                "adjust.levels",
                "adjust.curves",
                "adjust.color_balance",
                "adjust.white_balance",
                "adjust.threshold",
                "adjust.posterize",
                "adjust.sepia");
        assertEquals(
                expectedIds,
                filters.stream().map(Filter::id).collect(java.util.stream.Collectors.toSet()));

        assertContractBehaviors(new BrightnessContrastFilter(), new BrightnessContrastFilter.Params(0.3, -0.4));
        assertContractBehaviors(new ExposureFilter(), new ExposureFilter.Params(1.5));
        assertContractBehaviors(new GrayscaleFilter(), ParamSpec.NoParams.INSTANCE);
        assertContractBehaviors(new InvertFilter(), ParamSpec.NoParams.INSTANCE);
        assertContractBehaviors(new HueSaturationFilter(), new HueSaturationFilter.Params(90, 0.5, -0.2));
        assertContractBehaviors(new LevelsFilter(), LevelsParams.defaults().withChannel(
                LevelsParams.CurveChannel.RGB, new LevelsParams.ChannelLevels(20, 1.4, 230, 10, 240)));
        assertContractBehaviors(new CurvesFilter(), CurvesParams.defaults().withChannel(
                LevelsParams.CurveChannel.RGB,
                List.of(new CurvesParams.ControlPoint(0, 0), new CurvesParams.ControlPoint(128, 180), new CurvesParams.ControlPoint(255, 255))));
        assertContractBehaviors(new ColorBalanceFilter(), new ColorBalanceFilter.Params(10, -20, 30, 40, 0, -40, -15, 25, 10, true));
        assertContractBehaviors(new WhiteBalanceFilter(), new WhiteBalanceFilter.Params(35, -25));
        assertContractBehaviors(new ThresholdFilter(), new ThresholdFilter.Params(128));
        assertContractBehaviors(new PosterizeFilter(), new PosterizeFilter.Params(4));
        assertContractBehaviors(new SepiaFilter(), new SepiaFilter.Params(0.75));
    }

    @Test
    void brightnessContrastIdentityClampingAndHandCalculatedPoints() throws Exception {
        BrightnessContrastFilter filter = new BrightnessContrastFilter();
        assertEquals(BrightnessContrastFilter.ID, filter.id());
        assertIdentityPreserved(filter, filter.defaults());

        // b = +0.5, c = 0: v' = v + 0.5 -> (0, 64, 128, 255) -> (128, 192, 255, 255)
        Adjustment bOnly = filter.createAdjustment(new BrightnessContrastFilter.Params(0.5, 0.0));
        assertEquals(rgb(128, 192, 255), bOnly.applyPixel(rgb(0, 64, 128)));
        assertEquals(rgb(255, 255, 255), bOnly.applyPixel(rgb(255, 200, 128)));

        // b = 0, c = +0.5: k = 2 -> (0, 100, 128, 255) -> (0, 73, 129, 255)
        Adjustment cOnly = filter.createAdjustment(new BrightnessContrastFilter.Params(0.0, 0.5));
        assertEquals(rgb(0, 73, 129), cOnly.applyPixel(rgb(0, 100, 128)));
        assertEquals(rgb(255, 255, 0), cOnly.applyPixel(rgb(255, 200, 50)));

        // b = 0, c = -1.0: k = 0 -> everything maps to 0.5 -> 128
        Adjustment zeroContrast = filter.createAdjustment(new BrightnessContrastFilter.Params(0.0, -1.0));
        assertEquals(rgb(128, 128, 128), zeroContrast.applyPixel(rgb(0, 123, 255)));

        // Clamping & finite validation & JSON codec
        BrightnessContrastFilter.Params clamped = new BrightnessContrastFilter.Params(5.0, -3.0);
        assertEquals(new BrightnessContrastFilter.Params(1.0, -1.0), clamped);
        assertThrows(IllegalArgumentException.class, () -> new BrightnessContrastFilter.Params(Double.NaN, 0.0));
        var rt = jsonRoundTrip(filter.codec(), new BrightnessContrastFilter.Params(-0.35, 0.72));
        assertEquals(new BrightnessContrastFilter.Params(-0.35, 0.72), rt);
        assertEquals(2, filter.paramSpecs().size());
    }

    @Test
    void exposureIdentityAndStopsMath() throws Exception {
        ExposureFilter filter = new ExposureFilter();
        assertEquals(ExposureFilter.ID, filter.id());
        assertIdentityPreserved(filter, filter.defaults());

        // +1 stop doubles linear light: sRGB 128 -> lin 0.21586 -> 0.43172 -> sRGB 176
        Adjustment plusOne = filter.createAdjustment(new ExposureFilter.Params(1.0));
        assertEquals(rgb(0, 176, 255), plusOne.applyPixel(rgb(0, 128, 255)));

        // -1 stop halves linear light: sRGB 255 -> lin 0.5 -> sRGB 188
        Adjustment minusOne = filter.createAdjustment(new ExposureFilter.Params(-1.0));
        assertEquals(rgb(0, 188, 188), minusOne.applyPixel(rgb(0, 255, 255)));

        assertEquals(new ExposureFilter.Params(5.0), new ExposureFilter.Params(99.0));
        assertThrows(IllegalArgumentException.class, () -> new ExposureFilter.Params(Double.POSITIVE_INFINITY));
        assertEquals(new ExposureFilter.Params(-1.75), jsonRoundTrip(filter.codec(), new ExposureFilter.Params(-1.75)));
    }

    @Test
    void grayscaleAndInvertHandCalculated() {
        GrayscaleFilter gray = new GrayscaleFilter();
        assertEquals(GrayscaleFilter.ID, gray.id());
        Adjustment gAdj = gray.createAdjustment(ParamSpec.NoParams.INSTANCE);
        // 0.2126*100 + 0.7152*150 + 0.0722*200 = 142.98 -> 143
        assertEquals(argb(0x80, 143, 143, 143), gAdj.applyPixel(argb(0x80, 100, 150, 200)));
        assertEquals(rgb(77, 77, 77), gAdj.applyPixel(rgb(77, 77, 77)));
        assertEquals(0, gAdj.applyPixel(0));

        InvertFilter invert = new InvertFilter();
        assertEquals(InvertFilter.ID, invert.id());
        Adjustment iAdj = invert.createAdjustment(ParamSpec.NoParams.INSTANCE);
        assertEquals(argb(0x80, 155, 105, 55), iAdj.applyPixel(argb(0x80, 100, 150, 200)));
        assertEquals(0x00000000, iAdj.applyPixel(0x00000000));
        PixelImage src = mixedImage();
        PixelImage twice = invert.apply(invert.apply(src, ParamSpec.NoParams.INSTANCE, null), ParamSpec.NoParams.INSTANCE, null);
        assertArrayEquals(src.data(), twice.data());
    }

    @Test
    void hueSaturationIdentityRotationDesaturationAndLightness() throws Exception {
        HueSaturationFilter filter = new HueSaturationFilter();
        assertEquals(HueSaturationFilter.ID, filter.id());
        assertIdentityPreserved(filter, filter.defaults());

        // Hue +120 rotates pure Red -> pure Green; -120 -> pure Blue
        Adjustment plus120 = filter.createAdjustment(new HueSaturationFilter.Params(120.0, 0.0, 0.0));
        assertEquals(argb(0xB0, 0, 255, 0), plus120.applyPixel(argb(0xB0, 255, 0, 0)));

        Adjustment minus120 = filter.createAdjustment(new HueSaturationFilter.Params(-120.0, 0.0, 0.0));
        assertEquals(rgb(0, 0, 255), minus120.applyPixel(rgb(255, 0, 0)));

        // Saturation -1.0 desaturates Red (l=0.5) to mid-gray (128, 128, 128)
        Adjustment desat = filter.createAdjustment(new HueSaturationFilter.Params(0.0, -1.0, 0.0));
        assertEquals(rgb(128, 128, 128), desat.applyPixel(rgb(255, 0, 0)));

        // Lightness +1.0 -> white, -1.0 -> black, +0.5 on pure Red -> (255, 128, 128)
        assertEquals(rgb(255, 255, 255), filter.createAdjustment(new HueSaturationFilter.Params(0, 0, 1.0)).applyPixel(rgb(10, 20, 30)));
        assertEquals(rgb(0, 0, 0), filter.createAdjustment(new HueSaturationFilter.Params(0, 0, -1.0)).applyPixel(rgb(250, 240, 230)));
        assertEquals(rgb(255, 128, 128), filter.createAdjustment(new HueSaturationFilter.Params(0, 0, 0.5)).applyPixel(rgb(255, 0, 0)));

        var p = new HueSaturationFilter.Params(-45.0, 0.4, -0.2);
        assertEquals(p, jsonRoundTrip(filter.codec(), p));
    }

    @Test
    void levelsIdentityClippingGammaOutputAndComposition() throws Exception {
        LevelsFilter filter = new LevelsFilter();
        assertEquals(LevelsFilter.ID, filter.id());
        assertIdentityPreserved(filter, filter.defaults());

        // Clipping: inBlack=50, inWhite=200 -> 50->0, 200->255, 125->128
        LevelsParams clipParams = LevelsParams.defaults().withChannel(
                LevelsParams.CurveChannel.RGB, new LevelsParams.ChannelLevels(50, 1.0, 200, 0, 255));
        Adjustment clipAdj = filter.createAdjustment(clipParams);
        assertEquals(rgb(0, 128, 255), clipAdj.applyPixel(rgb(30, 125, 220)));

        // Gamma 2.0 on 64 -> sqrt(64/255)*255 = 127.75 -> 128
        LevelsParams gammaParams = LevelsParams.defaults().withChannel(
                LevelsParams.CurveChannel.RGB, new LevelsParams.ChannelLevels(0, 2.0, 255, 0, 255));
        assertEquals(rgb(128, 0, 255), filter.createAdjustment(gammaParams).applyPixel(rgb(64, 0, 255)));

        // Output levels (20..220) and masterLut[channelLut[i]] composition
        LevelsParams composed = new LevelsParams(
                new LevelsParams.ChannelLevels(0, 1.0, 255, 50, 255),
                new LevelsParams.ChannelLevels(0, 1.0, 255, 0, 100),
                LevelsParams.ChannelLevels.identity(),
                LevelsParams.ChannelLevels.identity());
        // Red: 255 -> channelLut 100 -> masterLut(50 + 205*(100/255)) = round(130.39) = 130
        // Green/Blue: 255 -> 255 -> masterLut 255; 0 -> 0 -> masterLut 50
        assertEquals(rgb(130, 255, 50), filter.createAdjustment(composed).applyPixel(rgb(255, 255, 0)));

        assertEquals(composed, jsonRoundTrip(filter.codec(), composed));
    }

    @Test
    void curvesIdentitySplineMonotonicityAndComposition() throws Exception {
        CurvesFilter filter = new CurvesFilter();
        assertEquals(CurvesFilter.ID, filter.id());
        assertIdentityPreserved(filter, filter.defaults());

        int[] diagLut = CurvesFilter.buildCurveLut(CurvesParams.identityPoints());
        for (int i = 0; i < 256; i++) {
            assertEquals(i, diagLut[i], "Identity curve must satisfy lut[i] == i at " + i);
        }

        // Collinear 3 points still give exact diagonal
        int[] collinearLut = CurvesFilter.buildCurveLut(List.of(
                new CurvesParams.ControlPoint(0, 0),
                new CurvesParams.ControlPoint(128, 128),
                new CurvesParams.ControlPoint(255, 255)));
        assertArrayEquals(diagLut, collinearLut);

        // 3-point brightening curve: exact interpolation + monotonic non-decreasing + upward bow
        int[] brightLut = CurvesFilter.buildCurveLut(List.of(
                new CurvesParams.ControlPoint(255, 255),
                new CurvesParams.ControlPoint(0, 0),
                new CurvesParams.ControlPoint(128, 192)));
        assertEquals(0, brightLut[0]);
        assertEquals(192, brightLut[128]);
        assertEquals(255, brightLut[255]);
        assertTrue(brightLut[64] > 64 && brightLut[64] < 192);
        for (int i = 1; i < 256; i++) {
            assertTrue(brightLut[i] >= brightLut[i - 1], "Monotonicity broken at " + i);
        }

        // Flat plateau must never overshoot
        int[] flatLut = CurvesFilter.buildCurveLut(List.of(
                new CurvesParams.ControlPoint(0, 0),
                new CurvesParams.ControlPoint(100, 100),
                new CurvesParams.ControlPoint(150, 100),
                new CurvesParams.ControlPoint(255, 255)));
        for (int i = 100; i <= 150; i++) {
            assertEquals(100, flatLut[i], "Flat curve segment overshot at " + i);
        }

        // Non-monotone peak must stay clamped in 0..255 with no overshoot above 255
        int[] archLut = CurvesFilter.buildCurveLut(List.of(
                new CurvesParams.ControlPoint(0, 0),
                new CurvesParams.ControlPoint(128, 255),
                new CurvesParams.ControlPoint(255, 0)));
        assertEquals(255, archLut[128]);
        for (int i = 0; i < 256; i++) {
            assertTrue(archLut[i] >= 0 && archLut[i] <= 255);
        }

        // Master + channel composition: channel maps 128->192, master maps 192->... (e.g. invert linear 255..0)
        CurvesParams composed = new CurvesParams(
                List.of(new CurvesParams.ControlPoint(0, 255), new CurvesParams.ControlPoint(255, 0)),
                List.of(new CurvesParams.ControlPoint(0, 0), new CurvesParams.ControlPoint(128, 192), new CurvesParams.ControlPoint(255, 255)),
                CurvesParams.identityPoints(),
                CurvesParams.identityPoints());
        // R: 128 -> 192 -> 255-192 = 63; G: 128 -> 128 -> 127; B: 0 -> 0 -> 255
        assertEquals(rgb(63, 127, 255), filter.createAdjustment(composed).applyPixel(rgb(128, 128, 0)));
        assertEquals(composed, jsonRoundTrip(filter.codec(), composed));

        // Edge cases: null/single-point fallback to identity, sub-range flat tails, duplicate-x dedupe
        assertArrayEquals(diagLut, CurvesFilter.buildCurveLut(null));
        assertArrayEquals(diagLut, CurvesFilter.buildCurveLut(List.of(new CurvesParams.ControlPoint(100, 200))));
        int[] subRange = CurvesFilter.buildCurveLut(List.of(
                new CurvesParams.ControlPoint(50, 20),
                new CurvesParams.ControlPoint(200, 220)));
        assertEquals(20, subRange[0]);
        assertEquals(20, subRange[50]);
        assertEquals(120, subRange[125]);
        assertEquals(220, subRange[200]);
        assertEquals(220, subRange[255]);
        int[] deduped = CurvesFilter.buildCurveLut(List.of(
                new CurvesParams.ControlPoint(0, 0),
                new CurvesParams.ControlPoint(128, 60),
                new CurvesParams.ControlPoint(128, 192),
                new CurvesParams.ControlPoint(255, 255)));
        assertEquals(192, deduped[128]);
    }

    @Test
    void colorBalanceIdentityTonalRangesAndLuminancePreservation() throws Exception {
        ColorBalanceFilter filter = new ColorBalanceFilter();
        assertEquals(ColorBalanceFilter.ID, filter.id());
        assertIdentityPreserved(filter, filter.defaults());
        assertIdentityPreserved(filter, new ColorBalanceFilter.Params(0, 0, 0, 0, 0, 0, 0, 0, 0, false));

        // Midtones red +100 without preserveLuminosity on (128, 128, 128) -> (192, 128, 128)
        int midNoLum = filter.createAdjustment(new ColorBalanceFilter.Params(0, 0, 0, 100, 0, 0, 0, 0, 0, false))
                .applyPixel(rgb(128, 128, 128));
        assertEquals(rgb(192, 128, 128), midNoLum);

        // With preserveLuminosity = true on (128, 128, 128) -> (173, 116, 116), luminance ~ 128
        int midPresLum = filter.createAdjustment(new ColorBalanceFilter.Params(0, 0, 0, 100, 0, 0, 0, 0, 0, true))
                .applyPixel(rgb(128, 128, 128));
        assertEquals(rgb(173, 116, 116), midPresLum);
        double lum = 0.2126 * ((midPresLum >>> 16) & 0xFF)
                + 0.7152 * ((midPresLum >>> 8) & 0xFF)
                + 0.0722 * (midPresLum & 0xFF);
        assertTrue(Math.abs(lum - 128.0) <= 1.0);

        // Shadows shift dark tones more than bright tones; highlights shift bright tones more than dark
        Adjustment shadowAdj = filter.createAdjustment(new ColorBalanceFilter.Params(100, 0, 0, 0, 0, 0, 0, 0, 0, false));
        int darkOut = shadowAdj.applyPixel(rgb(32, 32, 32));
        int brightOut = shadowAdj.applyPixel(rgb(224, 224, 224));
        assertTrue((((darkOut >>> 16) & 0xFF) - 32) > (((brightOut >>> 16) & 0xFF) - 224));

        Adjustment highAdj = filter.createAdjustment(new ColorBalanceFilter.Params(0, 0, 0, 0, 0, 0, 0, 0, 100, false));
        int darkBlueOut = highAdj.applyPixel(rgb(32, 32, 32));
        int brightBlueOut = highAdj.applyPixel(rgb(224, 224, 224));
        assertTrue(((brightBlueOut & 0xFF) - 224) > ((darkBlueOut & 0xFF) - 32));

        // Gamut clamping under preserveLuminosity on bright gray +100 highlights red stays valid and keeps luminance
        int gamutPreserved = filter.createAdjustment(new ColorBalanceFilter.Params(0, 0, 0, 0, 0, 0, 100, 0, 0, true))
                .applyPixel(rgb(220, 220, 220));
        double gamutLum = 0.2126 * ((gamutPreserved >>> 16) & 0xFF)
                + 0.7152 * ((gamutPreserved >>> 8) & 0xFF)
                + 0.0722 * (gamutPreserved & 0xFF);
        assertTrue(Math.abs(gamutLum - 220.0) <= 1.5);

        var p = new ColorBalanceFilter.Params(15, -10, 5, -20, 30, 0, 5, 10, -25, false);
        assertEquals(p, jsonRoundTrip(filter.codec(), p));
    }

    @Test
    void paramSpecsMatchCodecKeysAcrossParameterizedFilters() {
        assertSpecMatchesCodec(new BrightnessContrastFilter());
        assertSpecMatchesCodec(new ExposureFilter());
        assertSpecMatchesCodec(new HueSaturationFilter());
        assertSpecMatchesCodec(new ColorBalanceFilter());
        assertSpecMatchesCodec(new WhiteBalanceFilter());
        assertSpecMatchesCodec(new ThresholdFilter());
        assertSpecMatchesCodec(new PosterizeFilter());
        assertSpecMatchesCodec(new SepiaFilter());
    }

    private static <P> void assertSpecMatchesCodec(AdjustmentFilter<P> filter) {
        try {
            @SuppressWarnings("unchecked")
            List<ParamSpec> specs = (List<ParamSpec>) filter.getClass().getMethod("paramSpecs").invoke(filter);
            @SuppressWarnings("unchecked")
            FilterRegistry.ParamCodec<P> codec =
                    (FilterRegistry.ParamCodec<P>) filter.getClass().getMethod("codec").invoke(filter);
            Set<String> specKeys = specs.stream().map(ParamSpec::key).collect(java.util.stream.Collectors.toSet());
            Map<String, Object> encoded = codec.toMap(filter.defaults());
            assertEquals(specKeys, encoded.keySet(), filter.id() + " ParamSpec keys must match codec keys");
            assertEquals(filter.defaults(), codec.fromMap(encoded), filter.id() + " default round-trip");
            assertEquals(filter.defaults(), codec.fromMap(Map.of()), filter.id() + " empty map fallback");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void whiteBalanceThresholdPosterizeAndSepiaHandCalculated() throws Exception {
        // WhiteBalance
        WhiteBalanceFilter wb = new WhiteBalanceFilter();
        assertEquals(WhiteBalanceFilter.ID, wb.id());
        assertIdentityPreserved(wb, wb.defaults());
        assertEquals(rgb(150, 100, 50), wb.createAdjustment(new WhiteBalanceFilter.Params(100, 0)).applyPixel(rgb(100, 100, 100)));
        assertEquals(rgb(100, 50, 100), wb.createAdjustment(new WhiteBalanceFilter.Params(0, 100)).applyPixel(rgb(100, 100, 100)));
        assertEquals(rgb(50, 150, 150), wb.createAdjustment(new WhiteBalanceFilter.Params(-100, -100)).applyPixel(rgb(100, 100, 100)));
        assertEquals(new WhiteBalanceFilter.Params(-25, 40), jsonRoundTrip(wb.codec(), new WhiteBalanceFilter.Params(-25, 40)));

        // Threshold (lum(100, 150, 200) == 143)
        ThresholdFilter th = new ThresholdFilter();
        assertEquals(ThresholdFilter.ID, th.id());
        assertEquals(argb(0x80, 255, 255, 255), th.createAdjustment(new ThresholdFilter.Params(143)).applyPixel(argb(0x80, 100, 150, 200)));
        assertEquals(argb(0x80, 0, 0, 0), th.createAdjustment(new ThresholdFilter.Params(144)).applyPixel(argb(0x80, 100, 150, 200)));
        assertEquals(rgb(255, 255, 255), th.createAdjustment(new ThresholdFilter.Params(0)).applyPixel(rgb(0, 0, 0)));
        assertEquals(rgb(0, 0, 0), th.createAdjustment(new ThresholdFilter.Params(255)).applyPixel(rgb(254, 254, 254)));
        assertEquals(new ThresholdFilter.Params(200), jsonRoundTrip(th.codec(), new ThresholdFilter.Params(200)));

        // Posterize: 4 levels -> {0, 85, 170, 255}
        PosterizeFilter post = new PosterizeFilter();
        assertEquals(PosterizeFilter.ID, post.id());
        Adjustment p4 = post.createAdjustment(new PosterizeFilter.Params(4));
        assertEquals(rgb(0, 0, 85), p4.applyPixel(rgb(0, 42, 43)));
        assertEquals(rgb(85, 170, 255), p4.applyPixel(rgb(85, 128, 255)));
        Adjustment p2 = post.createAdjustment(new PosterizeFilter.Params(2));
        assertEquals(rgb(0, 255, 255), p2.applyPixel(rgb(127, 128, 255)));
        assertEquals(new PosterizeFilter.Params(6), jsonRoundTrip(post.codec(), new PosterizeFilter.Params(6)));

        // Sepia
        SepiaFilter sepia = new SepiaFilter();
        assertEquals(SepiaFilter.ID, sepia.id());
        assertIdentityPreserved(sepia, new SepiaFilter.Params(0.0));
        assertEquals(rgb(192, 171, 134), sepia.createAdjustment(new SepiaFilter.Params(1.0)).applyPixel(rgb(100, 150, 200)));
        assertEquals(rgb(255, 255, 239), sepia.createAdjustment(new SepiaFilter.Params(1.0)).applyPixel(rgb(255, 255, 255)));
        assertEquals(rgb(146, 161, 167), sepia.createAdjustment(new SepiaFilter.Params(0.5)).applyPixel(rgb(100, 150, 200)));
        assertEquals(new SepiaFilter.Params(0.65), jsonRoundTrip(sepia.codec(), new SepiaFilter.Params(0.65)));
    }

    @Test
    void selectionBlendHandlesNullEmptyCoverageHalosOffsetAndCancel() {
        PixelImage orig = new PixelImage(4, 1);
        PixelImage filt = new PixelImage(4, 1);
        orig.data()[0] = 0xFFFF0000;
        filt.data()[0] = 0xFF0000FF;
        orig.data()[1] = 0x00000000; // transparent
        filt.data()[1] = 0xFFFF0000; // opaque red
        orig.data()[2] = 0x80FF0000; // semi-transparent red
        filt.data()[2] = 0xFF0000FF; // opaque blue
        orig.data()[3] = 0xFFFF0000;
        filt.data()[3] = 0xFF0000FF;

        int[] origCopy = orig.data().clone();
        int[] filtCopy = filt.data().clone();

        // Null selection -> copy of filtered
        PixelImage nullSel = SelectionBlend.blend(orig, filt, null, CancelToken.none());
        assertNotSame(filt, nullSel);
        assertArrayEquals(filtCopy, nullSel.data());

        // Empty selection -> copy of original
        PixelImage emptySel = SelectionBlend.blend(orig, filt, Selection.empty(4, 1), CancelToken.none());
        assertNotSame(orig, emptySel);
        assertArrayEquals(origCopy, emptySel.data());

        // Mixed mask: 0, 128, 128, 255
        Mask mask = new Mask(4, 1);
        mask.set(0, 0, 0);
        mask.set(1, 0, 128);
        mask.set(2, 0, 128);
        mask.set(3, 0, 255);
        PixelImage blended = SelectionBlend.blend(orig, filt, new Selection(mask), CancelToken.none());

        assertEquals(0xFFFF0000, blended.data()[0]); // cov=0 -> orig
        assertEquals(0x80FF0000, blended.data()[1]); // transparent-to-opaque: NO dark halo!
        assertEquals(0xC05500AA, blended.data()[2]); // premultiplied blend: a=192, r=85, g=0, b=170
        assertEquals(0xFF0000FF, blended.data()[3]); // cov=255 -> filt
        assertArrayEquals(origCopy, orig.data());
        assertArrayEquals(filtCopy, filt.data());

        // Layer offset: document selection covers x=[2..3], layer is at offsetX=1 (so layer x=1..2 hits)
        Mask docMask = new Mask(5, 3);
        docMask.set(2, 1, 255);
        Selection docSel = new Selection(docMask);
        PixelImage layerOrig = new PixelImage(2, 2);
        PixelImage layerFilt = new PixelImage(2, 2);
        Arrays.fill(layerOrig.data(), 0xFF102030);
        Arrays.fill(layerFilt.data(), 0xFFAABBCC);
        PixelImage offsetOut = SelectionBlend.blend(layerOrig, layerFilt, docSel, 1, 0, CancelToken.none());
        assertEquals(0xFF102030, offsetOut.data()[0]); // (0,0) -> doc (1,0) cov=0
        assertEquals(0xFF102030, offsetOut.data()[1]); // (1,0) -> doc (2,0) cov=0
        assertEquals(0xFF102030, offsetOut.data()[2]); // (0,1) -> doc (1,1) cov=0
        assertEquals(0xFFAABBCC, offsetOut.data()[3]); // (1,1) -> doc (2,1) cov=255

        // Layer completely outside selection returns exact copy of orig
        PixelImage outside = SelectionBlend.blend(layerOrig, layerFilt, docSel, 50, 50, CancelToken.none());
        assertArrayEquals(layerOrig.data(), outside.data());

        // Dirty alpha=0 RGB must not bleed into soft selection, and 1x1 + parallel non-empty blend work
        PixelImage dirtyOrig = new PixelImage(1, 1);
        PixelImage cleanFilt = new PixelImage(1, 1);
        dirtyOrig.data()[0] = 0x00123456;
        cleanFilt.data()[0] = 0xFFFF0000;
        Mask mask1x1 = Mask.filled(1, 1, 128);
        assertEquals(0x80FF0000, SelectionBlend.blend(dirtyOrig, cleanFilt, new Selection(mask1x1), CancelToken.none()).data()[0]);

        PixelImage largeOrig = new PixelImage(128, 32);
        PixelImage largeFilt = new PixelImage(128, 32);
        Arrays.fill(largeOrig.data(), 0xFFFF0000);
        Arrays.fill(largeFilt.data(), 0xFF0000FF);
        Mask largeMask = new Mask(128, 32);
        for (int y = 4; y < 28; y++) {
            for (int x = 10; x < 100; x++) {
                largeMask.set(x, y, 128);
            }
        }
        PixelImage largeBlended = SelectionBlend.blend(largeOrig, largeFilt, new Selection(largeMask), CancelToken.none());
        assertEquals(0xFFFF0000, largeBlended.data()[0]);
        assertEquals(0xFF7F0080, largeBlended.data()[4 * 128 + 10]);

        // Dimension mismatch & cancel token
        assertThrows(
                IllegalArgumentException.class,
                () -> SelectionBlend.blend(new PixelImage(2, 2), new PixelImage(3, 2), null, CancelToken.none()));
        CancelToken cancelled = new CancelToken();
        cancelled.cancel();
        assertThrows(
                CancellationException.class,
                () -> SelectionBlend.blend(new PixelImage(128, 32), new PixelImage(128, 32), Selection.empty(128, 32), cancelled));
    }

    @Test
    void histogramSkipsTransparentRespectsSelectionAndOffsetAndParallelMatchesSequential() {
        PixelImage img = new PixelImage(3, 2);
        img.data()[0] = 0x00FF8040; // alpha 0 -> must be skipped
        img.data()[1] = argb(0xFF, 100, 150, 200); // lum = 143
        img.data()[2] = argb(0x01, 100, 150, 200); // alpha > 0 -> counted
        img.data()[3] = argb(0xFF, 10, 20, 30); // lum = round(2.126+14.304+2.166)=19
        img.data()[4] = argb(0x80, 255, 255, 255); // lum = 255
        img.data()[5] = 0x00000000; // alpha 0 -> skipped

        Histogram full = Histogram.compute(img, null);
        assertEquals(4, full.pixelCount());
        assertEquals(2, full.bin(Histogram.Channel.RED, 100));
        assertEquals(2, full.bin(Histogram.Channel.GREEN, 150));
        assertEquals(2, full.bin(Histogram.Channel.BLUE, 200));
        assertEquals(2, full.bin(Histogram.Channel.LUMINANCE, 143));
        assertEquals(1, full.bin(Histogram.Channel.LUMINANCE, 19));
        assertEquals(1, full.bin(Histogram.Channel.LUMINANCE, 255));
        assertEquals(2, full.maxRgbCount());
        assertEquals(2, full.maxLuminanceCount());
        assertEquals(2, full.maxCount());
        assertThrows(IndexOutOfBoundsException.class, () -> full.bin(Histogram.Channel.RED, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> full.bin(Histogram.Channel.RED, 256));

        // Defensive copy check
        int[] redCopy = full.red();
        redCopy[100] = 999;
        assertEquals(2, full.bin(Histogram.Channel.RED, 100));

        // Selection + layer offset: doc (2, 1) has coverage > 0, layer at offset (1, 1) -> layer (1, 0)
        Mask mask = new Mask(5, 5);
        mask.set(2, 1, 1); // soft cov=1 still counts (> 0)
        mask.set(1, 1, 0); // layer (0,0) is alpha 0 anyway
        Histogram selected = Histogram.compute(img, new Selection(mask), 1, 1);
        assertEquals(1, selected.pixelCount());
        assertEquals(1, selected.bin(Histogram.Channel.LUMINANCE, 143));
        assertEquals(0, selected.bin(Histogram.Channel.LUMINANCE, 19));

        // Empty selection and out-of-bounds offset
        assertEquals(0, Histogram.compute(img, Selection.empty(5, 5)).pixelCount());
        assertEquals(0, Histogram.compute(img, new Selection(mask), 20, 20).pixelCount());

        // Large image parallel vs expected direct tally
        PixelImage large = new PixelImage(128, 64);
        int expectedCount = 0;
        int expectedBin143 = 0;
        for (int i = 0; i < large.data().length; i++) {
            if (i % 3 == 0) {
                large.data()[i] = 0x00112233;
            } else {
                large.data()[i] = argb(0xFF, 100, 150, 200);
                expectedCount++;
                expectedBin143++;
            }
        }
        Histogram largeHist = Histogram.compute(large, null);
        assertEquals(expectedCount, largeHist.pixelCount());
        assertEquals(expectedBin143, largeHist.bin(Histogram.Channel.LUMINANCE, 143));
    }
}
