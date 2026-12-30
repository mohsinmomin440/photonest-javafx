package com.photonest.engine;

import com.photonest.core.BlendMode;
import java.util.Objects;

/**
 * Per-pixel alpha compositing and blend mode functions operating on straight (non-premultiplied)
 * 8-bit ARGB pixels, using normalized {@code 0..1} doubles internally per algorithms 1 and 2.
 */
public final class Blend {

    private Blend() {}

    /**
     * Composites straight ARGB {@code sourceArgb} over straight ARGB {@code backdropArgb} with full
     * mask coverage ({@code 255}).
     */
    public static int blendOver(int backdropArgb, int sourceArgb, BlendMode mode, double opacity) {
        return blendOver(backdropArgb, sourceArgb, mode, opacity, 255);
    }

    /**
     * Composites straight ARGB {@code sourceArgb} over straight ARGB {@code backdropArgb} using
     * {@code mode}, {@code opacity} in {@code 0..1}, and 8-bit {@code maskCoverage} in {@code 0..255}.
     * Returns straight 8-bit ARGB.
     */
    public static int blendOver(
            int backdropArgb, int sourceArgb, BlendMode mode, double opacity, int maskCoverage) {
        Objects.requireNonNull(mode, "mode");
        if (Double.isNaN(opacity)) {
            throw new IllegalArgumentException("opacity must not be NaN");
        }
        int srcA = (sourceArgb >>> 24) & 0xFF;
        double op = Math.clamp(opacity, 0.0, 1.0);
        int cov = Math.clamp(maskCoverage, 0, 255);
        if (srcA == 0 || op == 0.0 || cov == 0) {
            return backdropArgb;
        }
        if (mode == BlendMode.NORMAL && srcA == 255 && op == 1.0 && cov == 255) {
            return 0xFF000000 | (sourceArgb & 0x00FFFFFF);
        }

        double as = (srcA / 255.0) * op * (cov / 255.0);
        if (as == 0.0) {
            return backdropArgb;
        }
        if (mode == BlendMode.NORMAL && as == 1.0) {
            return 0xFF000000 | (sourceArgb & 0x00FFFFFF);
        }

        double ab = ((backdropArgb >>> 24) & 0xFF) / 255.0;
        double ao = as + ab * (1.0 - as);
        if (ao == 0.0) {
            return 0;
        }

        double csR = ((sourceArgb >>> 16) & 0xFF) / 255.0;
        double csG = ((sourceArgb >>> 8) & 0xFF) / 255.0;
        double csB = (sourceArgb & 0xFF) / 255.0;

        double cbR = ((backdropArgb >>> 16) & 0xFF) / 255.0;
        double cbG = ((backdropArgb >>> 8) & 0xFF) / 255.0;
        double cbB = (backdropArgb & 0xFF) / 255.0;

        double wSrc = as * (1.0 - ab);
        double wBlend = as * ab;
        double wDst = (1.0 - as) * ab;

        double coR = (wSrc * csR + wBlend * blendChannel(cbR, csR, mode) + wDst * cbR) / ao;
        double coG = (wSrc * csG + wBlend * blendChannel(cbG, csG, mode) + wDst * cbG) / ao;
        double coB = (wSrc * csB + wBlend * blendChannel(cbB, csB, mode) + wDst * cbB) / ao;

        int a = Math.clamp(Math.round(ao * 255.0), 0, 255);
        int r = Math.clamp(Math.round(coR * 255.0), 0, 255);
        int g = Math.clamp(Math.round(coG * 255.0), 0, 255);
        int b = Math.clamp(Math.round(coB * 255.0), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /**
     * Evaluates the blend function {@code B(cb, cs)} for normalized channel values in {@code 0..1}.
     */
    public static double blendChannel(double cb, double cs, BlendMode mode) {
        Objects.requireNonNull(mode, "mode");
        double result = switch (mode) {
            case NORMAL -> cs;
            case MULTIPLY -> cb * cs;
            case SCREEN -> screen(cb, cs);
            case OVERLAY -> hardLight(cs, cb);
            case DARKEN -> Math.min(cb, cs);
            case LIGHTEN -> Math.max(cb, cs);
            case COLOR_DODGE -> cb <= 0.0 ? 0.0 : (cs >= 1.0 ? 1.0 : Math.min(1.0, cb / (1.0 - cs)));
            case COLOR_BURN -> cb >= 1.0 ? 1.0 : (cs <= 0.0 ? 0.0 : 1.0 - Math.min(1.0, (1.0 - cb) / cs));
            case HARD_LIGHT -> hardLight(cb, cs);
            case SOFT_LIGHT -> softLight(cb, cs);
            case DIFFERENCE -> Math.abs(cb - cs);
            case EXCLUSION -> cb + cs - 2.0 * cb * cs;
        };
        return Math.clamp(result, 0.0, 1.0);
    }

    private static double screen(double cb, double cs) {
        return cb + cs - cb * cs;
    }

    private static double hardLight(double cb, double cs) {
        return cs <= 0.5 ? 2.0 * cb * cs : screen(cb, 2.0 * cs - 1.0);
    }

    private static double softLight(double cb, double cs) {
        if (cs <= 0.5) {
            return cb - (1.0 - 2.0 * cs) * cb * (1.0 - cb);
        }
        double d = cb <= 0.25 ? ((16.0 * cb - 12.0) * cb + 4.0) * cb : Math.sqrt(cb);
        return cb + (2.0 * cs - 1.0) * (d - cb);
    }
}
