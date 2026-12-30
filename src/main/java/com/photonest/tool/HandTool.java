package com.photonest.tool;

/**
 * Navigation tool for panning the viewport without modifying document pixels.
 */
public final class HandTool implements Tool {

    public static final String ID = "hand";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void onPress(ToolEvent e, ToolContext c) {}

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {}

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {}
}
