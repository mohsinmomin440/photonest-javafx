package com.photonest.core;

import java.util.Objects;
import java.util.UUID;

/**
 * Layer backed by a straight-ARGB {@link PixelImage} placed at {@code (offsetX, offsetY)}
 * in document coordinates.
 */
public final class RasterLayer extends Layer {

    private PixelImage pixels;
    private int offsetX;
    private int offsetY;

    public RasterLayer(String name, PixelImage pixels) {
        this(name, pixels, 0, 0);
    }

    public RasterLayer(String name, PixelImage pixels, int offsetX, int offsetY) {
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
                pixels,
                offsetX,
                offsetY);
    }

    public RasterLayer(
            UUID id,
            String name,
            boolean visible,
            boolean locked,
            double opacity,
            BlendMode blendMode,
            boolean clipped,
            Mask mask,
            boolean maskEnabled,
            PixelImage pixels,
            int offsetX,
            int offsetY) {
        super(id, name, visible, locked, opacity, blendMode, clipped, mask, maskEnabled);
        this.pixels = Objects.requireNonNull(pixels, "pixels");
        this.offsetX = offsetX;
        this.offsetY = offsetY;
    }

    public PixelImage pixels() {
        return pixels;
    }

    public void setPixels(PixelImage pixels) {
        this.pixels = Objects.requireNonNull(pixels, "pixels");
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
        return new Rect(offsetX, offsetY, pixels.width(), pixels.height());
    }

    @Override
    public RasterLayer copy() {
        return copyWithId(id());
    }

    @Override
    public RasterLayer copyWithNewId() {
        return copyWithId(UUID.randomUUID());
    }

    private RasterLayer copyWithId(UUID targetId) {
        Mask maskCopy = mask() == null ? null : mask().copy();
        RasterLayer copy = new RasterLayer(
                targetId,
                name(),
                visible(),
                locked(),
                opacity(),
                blendMode(),
                clipped(),
                maskCopy,
                maskEnabled(),
                pixels.copy(),
                offsetX,
                offsetY);
        copy.setStyle(style());
        return copy;
    }
}
