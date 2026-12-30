package com.photonest.tool;

import java.util.Objects;

/**
 * Keyboard event routed to the active tool.
 */
public record ToolKey(Code code, boolean shift, boolean alt, boolean ctrl) {

    public enum Code {
        ENTER,
        ESCAPE,
        UP,
        DOWN,
        LEFT,
        RIGHT,
        DELETE,
        BACKSPACE
    }

    public ToolKey {
        Objects.requireNonNull(code, "code");
    }
}
