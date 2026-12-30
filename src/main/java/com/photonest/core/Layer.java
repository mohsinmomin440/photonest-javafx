package com.photonest.core;

import java.util.Objects;
import java.util.UUID;

/**
 * Base class for document layers. Setters should only be called from {@code Edit} implementations
 * on the JavaFX Application Thread.
 */
public abstract sealed class Layer permits RasterLayer, AdjustmentLayer, GroupLayer, TextLayer {

    private final UUID id;
    private String name;
    private boolean visible;
    private boolean locked;
    private double opacity;
    private BlendMode blendMode;
    private boolean clipped;
    private Mask mask;
    private boolean maskEnabled;
    private LayerStyle style = LayerStyle.NONE;

    protected Layer(
            UUID id,
            String name,
            boolean visible,
            boolean locked,
            double opacity,
            BlendMode blendMode,
            boolean clipped,
            Mask mask,
            boolean maskEnabled) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = Objects.requireNonNull(name, "name");
        this.visible = visible;
        this.locked = locked;
        this.opacity = clampOpacity(opacity);
        this.blendMode = Objects.requireNonNull(blendMode, "blendMode");
        this.clipped = clipped;
        this.mask = mask;
        this.maskEnabled = maskEnabled;
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    public void setName(String name) {
        this.name = Objects.requireNonNull(name, "name");
    }

    public boolean visible() {
        return visible;
    }

    public void setVisible(boolean visible) {
        this.visible = visible;
    }

    public boolean locked() {
        return locked;
    }

    public void setLocked(boolean locked) {
        this.locked = locked;
    }

    public double opacity() {
        return opacity;
    }

    public void setOpacity(double opacity) {
        this.opacity = clampOpacity(opacity);
    }

    public BlendMode blendMode() {
        return blendMode;
    }

    public void setBlendMode(BlendMode blendMode) {
        this.blendMode = Objects.requireNonNull(blendMode, "blendMode");
    }

    public boolean clipped() {
        return clipped;
    }

    public void setClipped(boolean clipped) {
        this.clipped = clipped;
    }

    /** Nullable document-sized mask. */
    public Mask mask() {
        return mask;
    }

    public void setMask(Mask mask) {
        this.mask = mask;
    }

    public boolean maskEnabled() {
        return maskEnabled;
    }

    public void setMaskEnabled(boolean maskEnabled) {
        this.maskEnabled = maskEnabled;
    }

    public LayerStyle style() {
        return style;
    }

    public void setStyle(LayerStyle style) {
        this.style = style == null ? LayerStyle.NONE : style;
    }

    /** Deep-copies this layer and its mutable state while keeping its {@link #id()}. */
    public abstract Layer copy();

    /** Deep-copies this layer and its mutable state under a fresh {@link UUID}. */
    public abstract Layer copyWithNewId();

    private static double clampOpacity(double value) {
        if (Double.isNaN(value)) {
            throw new IllegalArgumentException("Opacity must not be NaN");
        }
        return Math.clamp(value, 0.0, 1.0);
    }
}
