package com.photonest.history;

import com.photonest.core.Adjustment;
import com.photonest.core.AdjustmentLayer;
import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Layer;
import com.photonest.core.LayerStyle;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.TextLayer;
import com.photonest.core.TextSpec;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Reversible {@link Edit} for single-layer properties (name, visibility, lock, opacity,
 * blend mode, and raster offset). Consecutive edits targeting the same layer and property
 * can merge so slider drags and move gestures collapse cleanly.
 */
public final class LayerPropertyEdit implements Edit {

    private enum Kind {
        NAME,
        VISIBILITY,
        LOCKED,
        OPACITY,
        BLEND_MODE,
        OFFSET,
        CLIPPED,
        EXPANDED,
        ADJUSTMENT,
        TEXT_SPEC,
        STYLE
    }

    private record AdjustmentSnapshot(Adjustment adjustment, Map<String, Object> parameters) {}

    private record TextSnapshot(TextSpec spec, PixelImage raster, int offsetX, int offsetY) {}

    private final UUID layerId;
    private final Kind kind;
    private final String label;
    private final Object oldValue;
    private final Object newValue;
    private final int oldX;
    private final int oldY;
    private final int newX;
    private final int newY;

    private LayerPropertyEdit(
            UUID layerId,
            Kind kind,
            String label,
            Object oldValue,
            Object newValue,
            int oldX,
            int oldY,
            int newX,
            int newY) {
        this.layerId = Objects.requireNonNull(layerId, "layerId");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.label = Objects.requireNonNull(label, "label");
        this.oldValue = oldValue;
        this.newValue = newValue;
        this.oldX = oldX;
        this.oldY = oldY;
        this.newX = newX;
        this.newY = newY;
    }

    public static LayerPropertyEdit rename(UUID layerId, String oldName, String newName) {
        Objects.requireNonNull(oldName, "oldName");
        Objects.requireNonNull(newName, "newName");
        return new LayerPropertyEdit(layerId, Kind.NAME, "Rename Layer", oldName, newName, 0, 0, 0, 0);
    }

    public static LayerPropertyEdit visibility(UUID layerId, boolean oldVisible, boolean newVisible) {
        String label = newVisible ? "Show Layer" : "Hide Layer";
        return new LayerPropertyEdit(layerId, Kind.VISIBILITY, label, oldVisible, newVisible, 0, 0, 0, 0);
    }

    public static LayerPropertyEdit locked(UUID layerId, boolean oldLocked, boolean newLocked) {
        String label = newLocked ? "Lock Layer" : "Unlock Layer";
        return new LayerPropertyEdit(layerId, Kind.LOCKED, label, oldLocked, newLocked, 0, 0, 0, 0);
    }

    public static LayerPropertyEdit opacity(UUID layerId, double oldOpacity, double newOpacity) {
        double clampedOld = clampOpacity(oldOpacity);
        double clampedNew = clampOpacity(newOpacity);
        return new LayerPropertyEdit(
                layerId, Kind.OPACITY, "Layer Opacity", clampedOld, clampedNew, 0, 0, 0, 0);
    }

    public static LayerPropertyEdit blendMode(UUID layerId, BlendMode oldMode, BlendMode newMode) {
        Objects.requireNonNull(oldMode, "oldMode");
        Objects.requireNonNull(newMode, "newMode");
        return new LayerPropertyEdit(layerId, Kind.BLEND_MODE, "Blend Mode", oldMode, newMode, 0, 0, 0, 0);
    }

    public static LayerPropertyEdit offset(UUID layerId, int oldX, int oldY, int newX, int newY) {
        return new LayerPropertyEdit(layerId, Kind.OFFSET, "Move Layer", null, null, oldX, oldY, newX, newY);
    }

    public static LayerPropertyEdit clipped(UUID layerId, boolean oldClipped, boolean newClipped) {
        String label = newClipped ? "Create Clipping Mask" : "Release Clipping Mask";
        return new LayerPropertyEdit(layerId, Kind.CLIPPED, label, oldClipped, newClipped, 0, 0, 0, 0);
    }

    public static LayerPropertyEdit expanded(UUID groupId, boolean oldExpanded, boolean newExpanded) {
        return new LayerPropertyEdit(
                groupId, Kind.EXPANDED, "Toggle Group", oldExpanded, newExpanded, 0, 0, 0, 0);
    }

    public static LayerPropertyEdit adjustment(
            UUID layerId,
            Adjustment oldAdjustment,
            Map<String, Object> oldParams,
            Adjustment newAdjustment,
            Map<String, Object> newParams) {
        Objects.requireNonNull(oldAdjustment, "oldAdjustment");
        Objects.requireNonNull(newAdjustment, "newAdjustment");
        return new LayerPropertyEdit(
                layerId,
                Kind.ADJUSTMENT,
                "Edit Adjustment",
                new AdjustmentSnapshot(oldAdjustment, oldParams),
                new AdjustmentSnapshot(newAdjustment, newParams),
                0,
                0,
                0,
                0);
    }

    public static LayerPropertyEdit textSpec(
            UUID layerId,
            TextSpec oldSpec,
            PixelImage oldRaster,
            int oldOx,
            int oldOy,
            TextSpec newSpec,
            PixelImage newRaster,
            int newOx,
            int newOy) {
        Objects.requireNonNull(oldSpec, "oldSpec");
        Objects.requireNonNull(oldRaster, "oldRaster");
        Objects.requireNonNull(newSpec, "newSpec");
        Objects.requireNonNull(newRaster, "newRaster");
        return new LayerPropertyEdit(
                layerId,
                Kind.TEXT_SPEC,
                "Edit Text",
                new TextSnapshot(oldSpec, oldRaster.copy(), oldOx, oldOy),
                new TextSnapshot(newSpec, newRaster.copy(), newOx, newOy),
                0,
                0,
                0,
                0);
    }

    public static LayerPropertyEdit style(UUID layerId, LayerStyle oldStyle, LayerStyle newStyle) {
        Objects.requireNonNull(oldStyle, "oldStyle");
        Objects.requireNonNull(newStyle, "newStyle");
        return new LayerPropertyEdit(
                layerId, Kind.STYLE, "Layer Style", oldStyle, newStyle, 0, 0, 0, 0);
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public void redo(Document doc) {
        apply(doc, true);
    }

    @Override
    public void undo(Document doc) {
        apply(doc, false);
    }

    @Override
    public long memoryBytes() {
        if (kind == Kind.NAME) {
            String oldStr = (String) oldValue;
            String newStr = (String) newValue;
            return 64L + ((long) oldStr.length() + newStr.length()) * 2L;
        }
        if (kind == Kind.TEXT_SPEC) {
            TextSnapshot oldSnap = (TextSnapshot) oldValue;
            TextSnapshot newSnap = (TextSnapshot) newValue;
            long oldBytes = oldSnap.raster() == null
                    ? 0L
                    : (long) oldSnap.raster().width() * oldSnap.raster().height() * 4L;
            long newBytes = newSnap.raster() == null
                    ? 0L
                    : (long) newSnap.raster().width() * newSnap.raster().height() * 4L;
            return 128L + oldBytes + newBytes;
        }
        return 64L;
    }

    /**
     * Returns {@code true} if {@code other} modifies the same property on the same layer.
     */
    public boolean canMerge(LayerPropertyEdit other) {
        return other != null && this.kind == other.kind && this.layerId.equals(other.layerId);
    }

    /**
     * Merges this edit with a subsequent compatible edit {@code other}, keeping this edit's
     * initial state and {@code other}'s final state.
     */
    public LayerPropertyEdit mergeWith(LayerPropertyEdit other) {
        Objects.requireNonNull(other, "other");
        if (!canMerge(other)) {
            throw new IllegalArgumentException("Cannot merge incompatible LayerPropertyEdit instances");
        }
        return new LayerPropertyEdit(
                layerId,
                kind,
                other.label,
                oldValue,
                other.newValue,
                oldX,
                oldY,
                other.newX,
                other.newY);
    }

    private void apply(Document doc, boolean isRedo) {
        Objects.requireNonNull(doc, "doc");
        Layer layer = doc.findLayer(layerId)
                .orElseThrow(() -> new IllegalStateException("Layer not found: " + layerId));
        Rect docBounds = doc.bounds();
        Rect dirty = switch (kind) {
            case NAME -> {
                layer.setName((String) (isRedo ? newValue : oldValue));
                yield Rect.EMPTY;
            }
            case LOCKED -> {
                layer.setLocked((Boolean) (isRedo ? newValue : oldValue));
                yield Rect.EMPTY;
            }
            case VISIBILITY -> {
                layer.setVisible((Boolean) (isRedo ? newValue : oldValue));
                yield visualBounds(layer, docBounds);
            }
            case OPACITY -> {
                layer.setOpacity((Double) (isRedo ? newValue : oldValue));
                yield visualBounds(layer, docBounds);
            }
            case BLEND_MODE -> {
                layer.setBlendMode((BlendMode) (isRedo ? newValue : oldValue));
                yield visualBounds(layer, docBounds);
            }
            case OFFSET -> {
                if (layer instanceof RasterLayer raster) {
                    int w = raster.pixels().width();
                    int h = raster.pixels().height();
                    Rect oldRect = new Rect(oldX, oldY, w, h);
                    Rect newRect = new Rect(newX, newY, w, h);
                    raster.setOffset(isRedo ? newX : oldX, isRedo ? newY : oldY);
                    yield oldRect.union(newRect);
                } else if (layer instanceof TextLayer textLayer) {
                    int w = textLayer.cachedRaster().width();
                    int h = textLayer.cachedRaster().height();
                    Rect oldRect = new Rect(oldX, oldY, w, h);
                    Rect newRect = new Rect(newX, newY, w, h);
                    textLayer.setOffset(isRedo ? newX : oldX, isRedo ? newY : oldY);
                    yield oldRect.union(newRect);
                }
                throw new IllegalStateException("Layer does not support offset: " + layerId);
            }
            case CLIPPED -> {
                layer.setClipped((Boolean) (isRedo ? newValue : oldValue));
                yield docBounds;
            }
            case EXPANDED -> {
                if (!(layer instanceof GroupLayer group)) {
                    throw new IllegalStateException("Layer is not a group: " + layerId);
                }
                group.setExpanded((Boolean) (isRedo ? newValue : oldValue));
                yield Rect.EMPTY;
            }
            case ADJUSTMENT -> {
                if (!(layer instanceof AdjustmentLayer adjLayer)) {
                    throw new IllegalStateException("Layer is not an adjustment layer: " + layerId);
                }
                AdjustmentSnapshot snap = (AdjustmentSnapshot) (isRedo ? newValue : oldValue);
                adjLayer.setAdjustment(snap.adjustment());
                adjLayer.setParameters(snap.parameters());
                yield docBounds;
            }
            case TEXT_SPEC -> {
                if (!(layer instanceof TextLayer textLayer)) {
                    throw new IllegalStateException("Layer is not a text layer: " + layerId);
                }
                TextSnapshot beforeSnap = (TextSnapshot) oldValue;
                TextSnapshot afterSnap = (TextSnapshot) newValue;
                TextSnapshot target = isRedo ? afterSnap : beforeSnap;
                Rect oldRect = textLayer.bounds();
                textLayer.setSpec(target.spec());
                textLayer.setCachedRaster(target.raster().copy());
                textLayer.setOffset(target.offsetX(), target.offsetY());
                yield oldRect.union(textLayer.bounds());
            }
            case STYLE -> {
                layer.setStyle((LayerStyle) (isRedo ? newValue : oldValue));
                yield docBounds;
            }
        };
        doc.notifyChanged(dirty, Document.ChangeKind.PROPERTIES);
    }

    private static Rect visualBounds(Layer layer, Rect docBounds) {
        return switch (layer) {
            case RasterLayer raster -> raster.bounds();
            case TextLayer textLayer -> textLayer.bounds();
            case AdjustmentLayer adj -> docBounds;
            case GroupLayer group -> {
                Rect acc = Rect.EMPTY;
                for (Layer child : group.children()) {
                    Rect cb = visualBounds(child, docBounds);
                    acc = acc.isEmpty() ? cb : (cb.isEmpty() ? acc : acc.union(cb));
                }
                yield acc.isEmpty() ? docBounds : acc;
            }
        };
    }

    private static double clampOpacity(double value) {
        if (Double.isNaN(value)) {
            throw new IllegalArgumentException("Opacity must not be NaN");
        }
        return Math.clamp(value, 0.0, 1.0);
    }
}
