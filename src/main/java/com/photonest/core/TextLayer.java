package com.photonest.core;

import java.util.Objects;
import java.util.UUID;

/**
 * Re-editable vector-backed text layer (PRD {@code G01}) storing its immutable {@link TextSpec},
 * cached straight-ARGB raster rendering, and document-space {@code (offsetX, offsetY)} anchor.
 */
public final class TextLayer extends Layer {

    private TextSpec spec;
    private PixelImage cachedRaster;
    private int offsetX;
    private int offsetY;

    public TextLayer(
            String name, TextSpec spec, PixelImage cachedRaster, int offsetX, int offsetY) {
        this(
                UUID.randomUUID(),
                name,
                true,
                false,
                1.0,
                BlendMode.NORMAL,
                false,
                null,
                true,
                spec,
                cachedRaster,
                offsetX,
                offsetY);
    }

    public TextLayer(
            UUID id,
            String name,
            boolean visible,
            boolean locked,
            double opacity,
            BlendMode blendMode,
            boolean clipped,
            Mask mask,
            boolean maskEnabled,
            TextSpec spec,
            PixelImage cachedRaster,
            int offsetX,
            int offsetY) {
        super(id, name, visible, locked, opacity, blendMode, clipped, mask, maskEnabled);
        this.spec = Objects.requireNonNull(spec, "spec");
        this.cachedRaster = Objects.requireNonNull(cachedRaster, "cachedRaster");
        this.offsetX = offsetX;
        this.offsetY = offsetY;
    }

    public TextSpec spec() {
        return spec;
    }

    public void setSpec(TextSpec spec) {
        this.spec = Objects.requireNonNull(spec, "spec");
    }

    public PixelImage cachedRaster() {
        return cachedRaster;
    }

    public void setCachedRaster(PixelImage cachedRaster) {
        this.cachedRaster = Objects.requireNonNull(cachedRaster, "cachedRaster");
    }

    public int offsetX() {
        return offsetX;
    }

    public int offsetY() {
        return offsetY;
    }

    public void setOffset(int offsetX, int offsetY) {
        this.offsetX = offsetX;
        this.offsetY = offsetY;
    }

    public Rect bounds() {
        return new Rect(offsetX, offsetY, cachedRaster.width(), cachedRaster.height());
    }

    @Override
    public TextLayer copy() {
        return copyWithId(id());
    }

    @Override
    public TextLayer copyWithNewId() {
        return copyWithId(UUID.randomUUID());
    }

    private TextLayer copyWithId(UUID targetId) {
        Mask maskCopy = mask() == null ? null : mask().copy();
        TextLayer copy = new TextLayer(
                targetId,
                name(),
                visible(),
                locked(),
                opacity(),
                blendMode(),
                clipped(),
                maskCopy,
                maskEnabled(),
                spec,
                cachedRaster.copy(),
                offsetX,
                offsetY);
        copy.setStyle(style());
        return copy;
    }
}
