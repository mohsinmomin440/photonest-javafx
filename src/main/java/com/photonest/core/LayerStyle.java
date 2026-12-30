package com.photonest.core;

/**
 * Non-destructive, re-editable layer style effects: drop shadow, outer stroke, and outer glow.
 */
public record LayerStyle(
        boolean dropShadowEnabled,
        int shadowColorArgb,
        double shadowOpacity,
        int shadowOffsetX,
        int shadowOffsetY,
        int shadowRadius,
        boolean strokeEnabled,
        int strokeColorArgb,
        int strokeSize,
        boolean glowEnabled,
        int glowColorArgb,
        double glowOpacity,
        int glowRadius) {

    /** Number of box blur passes used to soften a shadow or glow. */
    public static final int BLUR_PASSES = 3;

    public static final LayerStyle NONE = new LayerStyle(
            false, 0xFF000000, 0.55, 4, 4, 6,
            false, 0xFF000000, 2,
            false, 0xFFFFFF80, 0.65, 8);

    public LayerStyle {
        shadowOpacity = clampUnit(shadowOpacity);
        shadowOffsetX = Math.clamp(shadowOffsetX, -200, 200);
        shadowOffsetY = Math.clamp(shadowOffsetY, -200, 200);
        shadowRadius = Math.clamp(shadowRadius, 0, 100);
        strokeSize = Math.clamp(strokeSize, 1, 50);
        glowOpacity = clampUnit(glowOpacity);
        glowRadius = Math.clamp(glowRadius, 0, 100);
    }

    public boolean isActive() {
        return dropShadowEnabled || strokeEnabled || glowEnabled;
    }

    /**
     * Area whose rendered appearance may change when the layer's own pixels change inside
     * {@code changed}: that area plus the reach of every enabled effect.
     */
    public Rect affectedArea(Rect changed) {
        if (changed.isEmpty() || !isActive()) {
            return changed;
        }
        Rect area = changed;
        if (dropShadowEnabled) {
            area = area.union(changed.translate(shadowOffsetX, shadowOffsetY).expand(blurReach(shadowRadius)));
        }
        if (glowEnabled) {
            area = area.union(changed.expand(blurReach(glowRadius)));
        }
        if (strokeEnabled) {
            area = area.union(changed.expand(strokeSize));
        }
        return area;
    }

    /** Box radius of each of the {@link #BLUR_PASSES} passes that soften a shadow or glow. */
    public static int blurBoxRadius(int radius) {
        return radius <= 0 ? 0 : Math.max(1, radius / 2);
    }

    /** Farthest distance in pixels over which a shadow or glow blur spreads one source pixel. */
    public static int blurReach(int radius) {
        return BLUR_PASSES * blurBoxRadius(radius);
    }

    private static double clampUnit(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.clamp(value, 0.0, 1.0);
    }
}
