package com.photonest.tool;

import java.util.List;

/**
 * Interactive canvas mouse/keyboard tool implemented as a pure JavaFX-free state machine.
 */
public interface Tool {

    String id();

    void onPress(ToolEvent e, ToolContext c);

    void onDrag(ToolEvent e, ToolContext c);

    void onRelease(ToolEvent e, ToolContext c);

    default void onMove(ToolEvent e, ToolContext c) {}

    default void onKey(ToolKey key, ToolContext c) {}

    /** Called when switching tools or tabs mid-gesture to abort without leaving partial state. */
    default void cancel(ToolContext c) {}

    default List<OverlayShape> overlay(ToolContext c) {
        return List.of();
    }
}
