package com.photonest.core;

import java.util.Objects;

/**
 * Immutable typography specification for a re-editable {@link TextLayer} (PRD {@code G01}).
 */
public record TextSpec(
        String text,
        String fontFamily,
        double fontSize,
        int argb,
        boolean bold,
        boolean italic,
        Alignment alignment) {

    public static final double MIN_FONT_SIZE = 4.0;
    public static final double MAX_FONT_SIZE = 1000.0;

    public enum Alignment {
        LEFT("Left"),
        CENTER("Center"),
        RIGHT("Right");

        private final String displayName;

        Alignment(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public TextSpec {
        text = text == null ? "" : text;
        fontFamily = (fontFamily == null || fontFamily.isBlank()) ? "SansSerif" : fontFamily;
        if (!Double.isFinite(fontSize)) {
            throw new IllegalArgumentException("Font size must be finite");
        }
        fontSize = Math.clamp(fontSize, MIN_FONT_SIZE, MAX_FONT_SIZE);
        alignment = alignment == null ? Alignment.LEFT : alignment;
    }

    public static TextSpec defaults() {
        return new TextSpec("Text", "SansSerif", 36.0, 0xFF000000, false, false, Alignment.LEFT);
    }
}
