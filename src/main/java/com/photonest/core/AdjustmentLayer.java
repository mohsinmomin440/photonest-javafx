package com.photonest.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Non-destructive adjustment layer (PRD {@code L06}) holding a per-pixel {@link Adjustment}
 * alongside immutable JSON-compatible parameter values for re-editing and {@code .pnest} storage.
 */
public final class AdjustmentLayer extends Layer {

    private Adjustment adjustment;
    private Map<String, Object> parameters;

    public AdjustmentLayer(String name, Adjustment adjustment, Map<String, Object> parameters) {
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
                adjustment,
                parameters);
    }

    public AdjustmentLayer(
            UUID id,
            String name,
            boolean visible,
            boolean locked,
            double opacity,
            BlendMode blendMode,
            boolean clipped,
            Mask mask,
            boolean maskEnabled,
            Adjustment adjustment,
            Map<String, Object> parameters) {
        super(id, name, visible, locked, opacity, blendMode, clipped, mask, maskEnabled);
        this.adjustment = Objects.requireNonNull(adjustment, "adjustment");
        this.parameters = freezeMap(parameters);
    }

    public Adjustment adjustment() {
        return adjustment;
    }

    public void setAdjustment(Adjustment adjustment) {
        this.adjustment = Objects.requireNonNull(adjustment, "adjustment");
    }

    public String filterId() {
        return adjustment.id();
    }

    public Map<String, Object> parameters() {
        return parameters;
    }

    public void setParameters(Map<String, Object> parameters) {
        this.parameters = freezeMap(parameters);
    }

    @Override
    public AdjustmentLayer copy() {
        return copyWithId(id());
    }

    @Override
    public AdjustmentLayer copyWithNewId() {
        return copyWithId(UUID.randomUUID());
    }

    private AdjustmentLayer copyWithId(UUID targetId) {
        Mask maskCopy = mask() == null ? null : mask().copy();
        return new AdjustmentLayer(
                targetId,
                name(),
                visible(),
                locked(),
                opacity(),
                blendMode(),
                clipped(),
                maskCopy,
                maskEnabled(),
                adjustment,
                parameters);
    }

    private static Map<String, Object> freezeMap(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), "parameter key");
            copy.put(key, freezeValue(entry.getValue()));
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Object freezeValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>(map.size());
            for (Map.Entry<?, ?> e : map.entrySet()) {
                copy.put(String.valueOf(e.getKey()), freezeValue(e.getValue()));
            }
            return Collections.unmodifiableMap(copy);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(freezeValue(item));
            }
            return Collections.unmodifiableList(copy);
        }
        return value;
    }
}
