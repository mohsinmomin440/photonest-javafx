package com.photonest.core;

import java.util.Objects;

/**
 * Immutable canvas guide line in document pixel coordinates.
 */
public record Guide(Axis axis, double position) {

    public enum Axis {
        HORIZONTAL,
        VERTICAL
    }

    public Guide {
        Objects.requireNonNull(axis, "axis");
        if (!Double.isFinite(position)) {
            throw new IllegalArgumentException("Guide position must be finite: " + position);
        }
    }
}
