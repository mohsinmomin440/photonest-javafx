package com.photonest.engine;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.BlendMode;
import com.photonest.core.PixelImage;
import com.photonest.core.Rect;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link Blend} and {@link Premultiply} using hand-calculated values.
 */
class BlendTest {

    private static final double EPS = 1e-12;

    @Test
    void premultiplyToPremultipliedHandlesAlphaZeroOpaqueHalfAndClamping() {
        assertEquals(0, Premultiply.toPremultiplied(0x00000000));
        assertEquals(0, Premultiply.toPremultiplied(0x00123456));
        assertEquals(0, Premultiply.toPremultiplied(0x00FFFFFF));

        assertEquals(0xFF000000, Premultiply.toPremultiplied(0xFF000000));
        assertEquals(0xFF123456, Premultiply.toPremultiplied(0xFF123456));
        assertEquals(0xFFFFFFFF, Premultiply.toPremultiplied(0xFFFFFFFF));

        // a=128: r=255 -> 128; g=128 -> round(128*128/255)=64; b=1 -> round(128/255)=1
        assertEquals(0x80804001, Premultiply.toPremultiplied(0x80FF8001));
        // a=128, r=254 -> round(254*128/255)=round(127.498)=127
        assertEquals(0x807F0000, Premultiply.toPremultiplied(0x80FE0000));
        // a=127, r=1 -> round(127/255)=0
        assertEquals(0x7F000000, Premultiply.toPremultiplied(0x7F010000));
        // a=51 (0.2), r=255->51, g=153->round(30.6)=31, b=100->20
        assertEquals(0x33331F14, Premultiply.toPremultiplied(0x33FF9964));

        // Invariant: for every alpha, premultiplied RGB never exceeds alpha
        for (int a = 0; a <= 255; a += 17) {
            for (int c = 0; c <= 255; c += 15) {
                int argb = (a << 24) | (c << 16) | (c << 8) | c;
                int pre = Premultiply.toPremultiplied(argb);
                int pa = (pre >>> 24) & 0xFF;
                int pr = (pre >>> 16) & 0xFF;
                int pg = (pre >>> 8) & 0xFF;
                int pb = pre & 0xFF;
                assertEquals(a, pa);
                assertTrue(pr >= 0 && pr <= pa);
                assertTrue(pg >= 0 && pg <= pa);
                assertTrue(pb >= 0 && pb <= pa);
            }
        }
    }

    @Test
    void premultiplyToStraightHandlesAlphaZeroOpaqueHalfRoundingAndClamping() {
        assertEquals(0, Premultiply.toStraight(0x00000000));
        assertEquals(0, Premultiply.toStraight(0x00ABCDEF));

        assertEquals(0xFF000000, Premultiply.toStraight(0xFF000000));
        assertEquals(0xFFABCDEF, Premultiply.toStraight(0xFFABCDEF));

        // Exact 0.5 rounding: a=2, pr=1 -> 1*255/2 = 127.5 -> 128
        assertEquals(0x02800000, Premultiply.toStraight(0x02010000));
        // a=128, pr=64 -> 64*255/128 = 127.5 -> 128; pg=1 -> 1*255/128 = 1.992 -> 2
        assertEquals(0x808002FF, Premultiply.toStraight(0x80400180));

        // Out-of-gamut premultiplied channel (> alpha) clamps to 255
        assertEquals(0x40FFFFFF, Premultiply.toStraight(0x40FF8041));

        // Round trip of opaque and exact premultiplied gray
        assertEquals(0x80402010, Premultiply.toPremultiplied(Premultiply.toStraight(0x80402010)));
        assertEquals(0xFF336699, Premultiply.toStraight(Premultiply.toPremultiplied(0xFF336699)));
    }

    @Test
    void premultiplyRegionConvertsOnlyClippedRectWithoutTouchingOutside() {
        PixelImage src = new PixelImage(4, 3);
        Arrays.fill(src.data(), 0x80FF8000);
        src.data()[1 * 4 + 1] = 0x80FF0080;
        src.data()[1 * 4 + 2] = 0x00123456;
        src.data()[2 * 4 + 1] = 0xFF112233;
        src.data()[2 * 4 + 2] = 0x33FF9964;

        int sentinel = 0xDEADBEEF;
        int[] dst = new int[4 * 3];
        Arrays.fill(dst, sentinel);

        Premultiply.premultiplyRegion(src, new Rect(1, 1, 2, 2), dst);
        assertArrayEquals(
                new int[] {
                        sentinel, sentinel, sentinel, sentinel,
                        sentinel, 0x80800040, 0x00000000, sentinel,
                        sentinel, 0xFF112233, 0x33331F14, sentinel
                },
                dst);

        // Region extending past bounds (positive and negative) clips cleanly
        Arrays.fill(dst, sentinel);
        Premultiply.premultiplyRegion(src, new Rect(-1, 0, 2, 2), dst);
        assertEquals(0x80804000, dst[0]);
        assertEquals(0x80804000, dst[1 * 4 + 0]);
        assertEquals(sentinel, dst[0 * 4 + 1]);

        Arrays.fill(dst, sentinel);
        Premultiply.premultiplyRegion(src, new Rect(3, 2, 5, 5), dst);
        assertEquals(0x80804000, dst[2 * 4 + 3]);
        assertEquals(sentinel, dst[0]);
        assertEquals(sentinel, dst[2 * 4 + 2]);

        // Empty or outside region leaves dst unchanged
        Arrays.fill(dst, sentinel);
        Premultiply.premultiplyRegion(src, Rect.EMPTY, dst);
        Premultiply.premultiplyRegion(src, new Rect(10, 10, 2, 2), dst);
        for (int v : dst) {
            assertEquals(sentinel, v);
        }

        // 1x1 image and null region (full bounds)
        PixelImage one = new PixelImage(1, 1);
        one.data()[0] = 0x80FF0000;
        int[] oneDst = new int[1];
        Premultiply.premultiplyRegion(one, null, oneDst);
        assertEquals(0x80800000, oneDst[0]);

        assertThrows(NullPointerException.class, () -> Premultiply.premultiplyRegion(null, Rect.EMPTY, dst));
        assertThrows(NullPointerException.class, () -> Premultiply.premultiplyRegion(src, Rect.EMPTY, null));
        assertThrows(IllegalArgumentException.class, () -> Premultiply.premultiplyRegion(src, src.bounds(), new int[4]));
    }

    @Test
    void blendChannelMatchesHandCalculatedFormulasForAllTwelveModes() {
        // Normal: B(cb, cs) = cs
        assertEquals(0.0, Blend.blendChannel(0.25, 0.0, BlendMode.NORMAL), EPS);
        assertEquals(0.25, Blend.blendChannel(0.5, 0.25, BlendMode.NORMAL), EPS);
        assertEquals(0.5, Blend.blendChannel(0.25, 0.5, BlendMode.NORMAL), EPS);
        assertEquals(1.0, Blend.blendChannel(0.25, 1.0, BlendMode.NORMAL), EPS);

        // Multiply: cb * cs
        assertEquals(0.0, Blend.blendChannel(0.5, 0.0, BlendMode.MULTIPLY), EPS);
        assertEquals(0.125, Blend.blendChannel(0.5, 0.25, BlendMode.MULTIPLY), EPS);
        assertEquals(0.25, Blend.blendChannel(0.5, 0.5, BlendMode.MULTIPLY), EPS);
        assertEquals(0.5, Blend.blendChannel(0.5, 1.0, BlendMode.MULTIPLY), EPS);

        // Screen: cb + cs - cb * cs
        assertEquals(0.5, Blend.blendChannel(0.5, 0.0, BlendMode.SCREEN), EPS);
        assertEquals(0.625, Blend.blendChannel(0.5, 0.25, BlendMode.SCREEN), EPS);
        assertEquals(0.75, Blend.blendChannel(0.5, 0.5, BlendMode.SCREEN), EPS);
        assertEquals(1.0, Blend.blendChannel(0.5, 1.0, BlendMode.SCREEN), EPS);

        // Overlay: HardLight(cs, cb)
        assertEquals(0.0, Blend.blendChannel(0.25, 0.0, BlendMode.OVERLAY), EPS);
        assertEquals(0.125, Blend.blendChannel(0.25, 0.25, BlendMode.OVERLAY), EPS);
        assertEquals(0.25, Blend.blendChannel(0.25, 0.5, BlendMode.OVERLAY), EPS);
        assertEquals(0.5, Blend.blendChannel(0.25, 1.0, BlendMode.OVERLAY), EPS);
        assertEquals(0.625, Blend.blendChannel(0.75, 0.25, BlendMode.OVERLAY), EPS);
        assertEquals(0.75, Blend.blendChannel(0.75, 0.5, BlendMode.OVERLAY), EPS);
        assertEquals(1.0, Blend.blendChannel(0.75, 1.0, BlendMode.OVERLAY), EPS);

        // Darken: min(cb, cs)
        assertEquals(0.0, Blend.blendChannel(0.5, 0.0, BlendMode.DARKEN), EPS);
        assertEquals(0.25, Blend.blendChannel(0.5, 0.25, BlendMode.DARKEN), EPS);
        assertEquals(0.5, Blend.blendChannel(0.5, 0.5, BlendMode.DARKEN), EPS);
        assertEquals(0.5, Blend.blendChannel(0.5, 1.0, BlendMode.DARKEN), EPS);

        // Lighten: max(cb, cs)
        assertEquals(0.5, Blend.blendChannel(0.5, 0.0, BlendMode.LIGHTEN), EPS);
        assertEquals(0.5, Blend.blendChannel(0.5, 0.25, BlendMode.LIGHTEN), EPS);
        assertEquals(0.5, Blend.blendChannel(0.5, 0.5, BlendMode.LIGHTEN), EPS);
        assertEquals(1.0, Blend.blendChannel(0.5, 1.0, BlendMode.LIGHTEN), EPS);

        // Color Dodge: cb==0 ? 0 : cs==1 ? 1 : min(1, cb/(1-cs))
        assertEquals(0.0, Blend.blendChannel(0.0, 0.0, BlendMode.COLOR_DODGE), EPS);
        assertEquals(0.0, Blend.blendChannel(0.0, 1.0, BlendMode.COLOR_DODGE), EPS);
        assertEquals(0.5, Blend.blendChannel(0.5, 0.0, BlendMode.COLOR_DODGE), EPS);
        assertEquals(1.0 / 3.0, Blend.blendChannel(0.25, 0.25, BlendMode.COLOR_DODGE), EPS);
        assertEquals(0.5, Blend.blendChannel(0.25, 0.5, BlendMode.COLOR_DODGE), EPS);
        assertEquals(1.0, Blend.blendChannel(0.5, 0.5, BlendMode.COLOR_DODGE), EPS);
        assertEquals(1.0, Blend.blendChannel(0.25, 1.0, BlendMode.COLOR_DODGE), EPS);

        // Color Burn: cb==1 ? 1 : cs==0 ? 0 : 1 - min(1, (1-cb)/cs)
        assertEquals(1.0, Blend.blendChannel(1.0, 0.0, BlendMode.COLOR_BURN), EPS);
        assertEquals(1.0, Blend.blendChannel(1.0, 1.0, BlendMode.COLOR_BURN), EPS);
        assertEquals(0.0, Blend.blendChannel(0.5, 0.0, BlendMode.COLOR_BURN), EPS);
        assertEquals(0.0, Blend.blendChannel(0.25, 0.25, BlendMode.COLOR_BURN), EPS);
        assertEquals(0.0, Blend.blendChannel(0.5, 0.5, BlendMode.COLOR_BURN), EPS);
        assertEquals(0.5, Blend.blendChannel(0.75, 0.5, BlendMode.COLOR_BURN), EPS);
        assertEquals(0.5, Blend.blendChannel(0.5, 1.0, BlendMode.COLOR_BURN), EPS);

        // Hard Light: cs<=0.5 ? 2*cb*cs : Screen(cb, 2*cs-1)
        assertEquals(0.0, Blend.blendChannel(0.5, 0.0, BlendMode.HARD_LIGHT), EPS);
        assertEquals(0.25, Blend.blendChannel(0.5, 0.25, BlendMode.HARD_LIGHT), EPS);
        assertEquals(0.5, Blend.blendChannel(0.5, 0.5, BlendMode.HARD_LIGHT), EPS);
        assertEquals(0.625, Blend.blendChannel(0.25, 0.75, BlendMode.HARD_LIGHT), EPS);
        assertEquals(1.0, Blend.blendChannel(0.5, 1.0, BlendMode.HARD_LIGHT), EPS);

        // Soft Light: cs<=0.5 ? cb - (1-2cs)*cb*(1-cb) : cb + (2cs-1)*(D(cb)-cb)
        assertEquals(0.25, Blend.blendChannel(0.5, 0.0, BlendMode.SOFT_LIGHT), EPS);
        assertEquals(0.375, Blend.blendChannel(0.5, 0.25, BlendMode.SOFT_LIGHT), EPS);
        assertEquals(0.5, Blend.blendChannel(0.5, 0.5, BlendMode.SOFT_LIGHT), EPS);
        assertEquals(0.15625, Blend.blendChannel(0.25, 0.25, BlendMode.SOFT_LIGHT), EPS);
        assertEquals(0.375, Blend.blendChannel(0.25, 0.75, BlendMode.SOFT_LIGHT), EPS);
        assertEquals(0.34375, Blend.blendChannel(0.125, 1.0, BlendMode.SOFT_LIGHT), EPS);
        assertEquals(Math.sqrt(0.5), Blend.blendChannel(0.5, 1.0, BlendMode.SOFT_LIGHT), EPS);

        // Difference: abs(cb - cs)
        assertEquals(0.5, Blend.blendChannel(0.5, 0.0, BlendMode.DIFFERENCE), EPS);
        assertEquals(0.25, Blend.blendChannel(0.5, 0.25, BlendMode.DIFFERENCE), EPS);
        assertEquals(0.0, Blend.blendChannel(0.5, 0.5, BlendMode.DIFFERENCE), EPS);
        assertEquals(0.5, Blend.blendChannel(0.5, 1.0, BlendMode.DIFFERENCE), EPS);

        // Exclusion: cb + cs - 2*cb*cs
        assertEquals(0.5, Blend.blendChannel(0.5, 0.0, BlendMode.EXCLUSION), EPS);
        assertEquals(0.5, Blend.blendChannel(0.5, 0.25, BlendMode.EXCLUSION), EPS);
        assertEquals(0.5, Blend.blendChannel(0.5, 0.5, BlendMode.EXCLUSION), EPS);
        assertEquals(0.5, Blend.blendChannel(0.5, 1.0, BlendMode.EXCLUSION), EPS);
        assertEquals(0.375, Blend.blendChannel(0.25, 0.25, BlendMode.EXCLUSION), EPS);
        assertEquals(0.75, Blend.blendChannel(0.25, 1.0, BlendMode.EXCLUSION), EPS);
    }

    @Test
    void blendOverFastPathsAndPartialAlphaMaskingMatchHandCalculations() {
        int backdrop = 0x80112233;
        int transparentBackdrop = 0x00123456;

        // as == 0 fast paths return exact backdropArgb
        assertEquals(backdrop, Blend.blendOver(backdrop, 0x00FFFFFF, BlendMode.MULTIPLY, 1.0, 255));
        assertEquals(backdrop, Blend.blendOver(backdrop, 0xFFFF0000, BlendMode.NORMAL, 0.0, 255));
        assertEquals(backdrop, Blend.blendOver(backdrop, 0xFFFF0000, BlendMode.SCREEN, 1.0, 0));
        assertEquals(transparentBackdrop, Blend.blendOver(transparentBackdrop, 0x00FF0000, BlendMode.NORMAL, 1.0));

        // Normal + as == 1.0 fast path replaces backdrop with opaque source
        assertEquals(0xFF445566, Blend.blendOver(backdrop, 0xFF445566, BlendMode.NORMAL, 1.0));
        assertEquals(0xFF445566, Blend.blendOver(0x00000000, 0xFF445566, BlendMode.NORMAL, 1.0, 255));

        // Partial alpha + partial opacity (Normal): 0x8000FF00 at opacity 0.5 over 0x80FF0000
        // as=64/255, ab=128/255, ao=0.62695886->160, R=0.599686->153, G=0.400314->102
        assertEquals(0xA0996600, Blend.blendOver(0x80FF0000, 0x8000FF00, BlendMode.NORMAL, 0.5));

        // Partial alpha + opacity (Multiply): 0xFF6699CC at opacity 0.5 over 0xCC80C040
        // as=0.5, ab=0.8, ao=0.9->230, R->91, G->154, B->74
        assertEquals(0xE65B9A4A, Blend.blendOver(0xCC80C040, 0xFF6699CC, BlendMode.MULTIPLY, 0.5, 255));

        // Mask coverage 128 on opaque black over opaque white (Normal):
        // as=128/255, ao=1, Co=(1-128/255)=127/255 -> 127
        assertEquals(0xFF7F7F7F, Blend.blendOver(0xFFFFFFFF, 0xFF000000, BlendMode.NORMAL, 1.0, 128));

        // Opaque source over transparent backdrop with non-Normal mode preserves source RGB and scales alpha
        assertEquals(0x80102030, Blend.blendOver(0x00000000, 0xFF102030, BlendMode.COLOR_DODGE, 128.0 / 255.0));

        // Opacity and mask coverage clamping
        assertEquals(backdrop, Blend.blendOver(backdrop, 0xFFFF0000, BlendMode.NORMAL, -0.5, 255));
        assertEquals(0xFFFF0000, Blend.blendOver(backdrop, 0xFFFF0000, BlendMode.NORMAL, 2.0, 300));
        assertEquals(backdrop, Blend.blendOver(backdrop, 0xFFFF0000, BlendMode.NORMAL, 1.0, -10));

        assertThrows(NullPointerException.class, () -> Blend.blendOver(0, 0, null, 1.0));
        assertThrows(IllegalArgumentException.class, () -> Blend.blendOver(0, 0, BlendMode.NORMAL, Double.NaN));
    }

    @Test
    void blendOverOpaqueAndPartialAlphaAcrossAllModesMatchFormula() {
        int[] samples = {0, 51, 102, 153, 204, 255};
        int[] alphas = {64, 128, 255};
        double[] opacities = {0.25, 0.5, 1.0};

        for (BlendMode mode : BlendMode.values()) {
            // Opaque backdrop + opaque source at opacity 1.0 -> exact 8-bit rounded Blend.blendChannel
            for (int cbInt : samples) {
                for (int csInt : samples) {
                    int bg = (0xFF << 24) | (cbInt << 16) | (102 << 8) | 204;
                    int fg = (0xFF << 24) | (csInt << 16) | (153 << 8) | 51;
                    int out = Blend.blendOver(bg, fg, mode, 1.0);
                    assertEquals(255, (out >>> 24) & 0xFF, "alpha for " + mode);
                    int expectedR = Math.clamp(
                            Math.round(Blend.blendChannel(cbInt / 255.0, csInt / 255.0, mode) * 255.0), 0, 255);
                    int expectedG = Math.clamp(
                            Math.round(Blend.blendChannel(102 / 255.0, 153 / 255.0, mode) * 255.0), 0, 255);
                    int expectedB = Math.clamp(
                            Math.round(Blend.blendChannel(204 / 255.0, 51 / 255.0, mode) * 255.0), 0, 255);
                    assertEquals(expectedR, (out >>> 16) & 0xFF, "R for " + mode);
                    assertEquals(expectedG, (out >>> 8) & 0xFF, "G for " + mode);
                    assertEquals(expectedB, out & 0xFF, "B for " + mode);
                }
            }

            // Partial alpha + opacity + mask coverage
            for (int abInt : alphas) {
                for (int asInt : alphas) {
                    for (double op : opacities) {
                        int bg = (abInt << 24) | (51 << 16) | (153 << 8) | 204;
                        int fg = (asInt << 24) | (204 << 16) | (102 << 8) | 51;
                        int mask = 170;
                        int out = Blend.blendOver(bg, fg, mode, op, mask);

                        double as = (asInt / 255.0) * op * (mask / 255.0);
                        double ab = abInt / 255.0;
                        double ao = as + ab * (1.0 - as);
                        int expectedA = Math.clamp(Math.round(ao * 255.0), 0, 255);
                        int expectedR = expectedMixedChannel(51, 204, ab, as, ao, mode);
                        int expectedG = expectedMixedChannel(153, 102, ab, as, ao, mode);
                        int expectedB = expectedMixedChannel(204, 51, ab, as, ao, mode);

                        assertEquals(
                                (expectedA << 24) | (expectedR << 16) | (expectedG << 8) | expectedB,
                                out,
                                "Mismatch for " + mode + " ab=" + abInt + " as=" + asInt + " op=" + op);
                    }
                }
            }
        }
    }

    private static int expectedMixedChannel(
            int cbInt, int csInt, double ab, double as, double ao, BlendMode mode) {
        double cb = cbInt / 255.0;
        double cs = csInt / 255.0;
        double blended = Blend.blendChannel(cb, cs, mode);
        double co = (as * (1.0 - ab) * cs + as * ab * blended + (1.0 - as) * ab * cb) / ao;
        return Math.clamp(Math.round(co * 255.0), 0, 255);
    }
}
