package com.photonest.tool;

import java.util.List;

/**
 * Interactive eraser tool ({@code id = "eraser"}). Shares {@link BrushTool}'s dab/coverage/undo
 * state machine in {@link StrokeEngine.Mode#ERASER}, reducing alpha while respecting selections
 * and layer guards.
 */
public final class EraserTool implements Tool {

    public static final String ID = "eraser";

    private final BrushTool.StrokeToolDelegate delegate =
            new BrushTool.StrokeToolDelegate(ID, "Eraser", StrokeEngine.Mode.ERASER);

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void onPress(ToolEvent e, ToolContext c) {
        delegate.onPress(e, c);
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {
        delegate.onDrag(e, c);
    }

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {
        delegate.onRelease(e, c);
    }

    @Override
    public void onMove(ToolEvent e, ToolContext c) {
        delegate.onMove(e, c);
    }

    @Override
    public void onKey(ToolKey key, ToolContext c) {
        delegate.onKey(key, c);
    }

    @Override
    public void cancel(ToolContext c) {
        delegate.cancel(c);
    }

    @Override
    public List<OverlayShape> overlay(ToolContext c) {
        return delegate.overlay(c);
    }
}
