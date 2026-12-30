package com.photonest.tool;

import java.util.Objects;

/**
 * Pointer event expressed in document coordinates.
 */
public record ToolEvent(
        double x,
        double y,
        boolean shift,
        boolean alt,
        boolean ctrl,
        Button button,
        int clickCount) {

    public enum Button {
        PRIMARY,
        SECONDARY,
        MIDDLE,
        NONE
    }

    public ToolEvent {
        button = Objects.requireNonNullElse(button, Button.NONE);
    }
}
