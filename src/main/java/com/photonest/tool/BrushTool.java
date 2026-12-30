package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.core.RasterLayer;
import com.photonest.history.History;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Interactive paint brush tool ({@code id = "brush"}). Delegates stroke accumulation to
 * {@link StrokeEngine} in {@link StrokeEngine.Mode#BRUSH}, supports Alt composite colour picking,
 * and emits a document-space cursor circle via {@link #overlay(ToolContext)}.
 */
public final class BrushTool implements Tool {

    public static final String ID = "brush";

    private final StrokeToolDelegate delegate =
            new StrokeToolDelegate(ID, "Brush", StrokeEngine.Mode.BRUSH);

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

    /** Shared state machine for {@link BrushTool} and {@link EraserTool}. */
    static final class StrokeToolDelegate implements Tool {

        private enum State {
            IDLE,
            PAINTING,
            ALT_SAMPLING
        }

        private final String id;
        private final String editLabel;
        private final StrokeEngine.Mode mode;
        private final StrokeEngine engine = new StrokeEngine();

        private State state = State.IDLE;
        private Document startedDoc;
        private UUID startedLayerId;
        private History startedHistory;
        private boolean startedMaskMode;
        private boolean hasHover;
        private double hoverX;
        private double hoverY;

        StrokeToolDelegate(String id, String editLabel, StrokeEngine.Mode mode) {
            this.id = Objects.requireNonNull(id, "id");
            this.editLabel = Objects.requireNonNull(editLabel, "editLabel");
            this.mode = Objects.requireNonNull(mode, "mode");
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public void onPress(ToolEvent e, ToolContext c) {
            Objects.requireNonNull(e, "event");
            Objects.requireNonNull(c, "context");
            updateHover(e);
            if (e.button() != ToolEvent.Button.PRIMARY || state == State.PAINTING) {
                return;
            }
            if (e.alt()) {
                state = State.ALT_SAMPLING;
                EyedropperTool.sampleCompositeForeground(e, c);
                return;
            }
            if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
                return;
            }
            ToolOptions opts = c.options() != null ? c.options() : new ToolOptions();
            int colorArgb = mode == StrokeEngine.Mode.BRUSH ? c.foregroundArgb() : 0;
            if (c.editingLayerMask()) {
                Layer layer = StrokeEngine.validateMaskTarget(c);
                if (layer == null) {
                    return;
                }
                startedDoc = c.document();
                startedLayerId = layer.id();
                startedHistory = c.history();
                startedMaskMode = true;
                engine.beginMask(
                        startedDoc,
                        layer,
                        mode,
                        colorArgb,
                        opts.brushSize(),
                        opts.brushHardness(),
                        opts.brushOpacity(),
                        opts.brushFlow(),
                        e.x(),
                        e.y());
            } else {
                RasterLayer layer = StrokeEngine.validatePaintTarget(
                        c,
                        "Cannot paint on a non-raster layer.",
                        "Cannot paint on a hidden layer.",
                        "Cannot paint on a locked layer.");
                if (layer == null) {
                    return;
                }
                startedDoc = c.document();
                startedLayerId = layer.id();
                startedHistory = c.history();
                startedMaskMode = false;
                engine.begin(
                        startedDoc,
                        layer,
                        mode,
                        colorArgb,
                        opts.brushSize(),
                        opts.brushHardness(),
                        opts.brushOpacity(),
                        opts.brushFlow(),
                        e.x(),
                        e.y());
            }
            state = State.PAINTING;
        }

        @Override
        public void onDrag(ToolEvent e, ToolContext c) {
            Objects.requireNonNull(e, "event");
            Objects.requireNonNull(c, "context");
            updateHover(e);
            if (state == State.ALT_SAMPLING) {
                if (e.alt()) {
                    EyedropperTool.sampleCompositeForeground(e, c);
                }
                return;
            }
            if (state == State.IDLE) {
                if (e.alt()
                        && (e.button() == ToolEvent.Button.PRIMARY
                                || e.button() == ToolEvent.Button.NONE)) {
                    EyedropperTool.sampleCompositeForeground(e, c);
                }
                return;
            }
            if (!isGestureTargetStillValid(c)) {
                cancel(c);
                return;
            }
            engine.strokeTo(e.x(), e.y());
        }

        @Override
        public void onRelease(ToolEvent e, ToolContext c) {
            Objects.requireNonNull(e, "event");
            Objects.requireNonNull(c, "context");
            updateHover(e);
            if (state == State.ALT_SAMPLING) {
                if (e.button() == ToolEvent.Button.PRIMARY || e.button() == ToolEvent.Button.NONE) {
                    state = State.IDLE;
                }
                return;
            }
            if (state != State.PAINTING) {
                return;
            }
            if (e.button() != ToolEvent.Button.PRIMARY && e.button() != ToolEvent.Button.NONE) {
                return;
            }
            if (!isGestureTargetStillValid(c)) {
                cancel(c);
                return;
            }
            History history = c.history() != null ? c.history() : startedHistory;
            String label = startedMaskMode ? "Mask " + editLabel : editLabel;
            engine.finish(history, label);
            resetSession();
        }

        @Override
        public void onMove(ToolEvent e, ToolContext c) {
            Objects.requireNonNull(e, "event");
            Objects.requireNonNull(c, "context");
            updateHover(e);
        }

        @Override
        public void onKey(ToolKey key, ToolContext c) {
            if (key != null && key.code() == ToolKey.Code.ESCAPE && state != State.IDLE) {
                cancel(c);
            }
        }

        @Override
        public void cancel(ToolContext c) {
            if (state == State.PAINTING) {
                engine.cancel();
            }
            resetSession();
        }

        @Override
        public List<OverlayShape> overlay(ToolContext c) {
            if (!hasHover || c == null || c.options() == null) {
                return List.of();
            }
            double radius = Math.max(0.5, c.options().brushSize() / 2.0);
            return List.of(new OverlayShape.Ellipse(hoverX, hoverY, radius, radius, OverlayShape.Style.CURSOR));
        }

        private void updateHover(ToolEvent e) {
            if (Double.isFinite(e.x()) && Double.isFinite(e.y())) {
                hoverX = e.x();
                hoverY = e.y();
                hasHover = true;
            }
        }

        private boolean isGestureTargetStillValid(ToolContext c) {
            if (c.document() != startedDoc || startedDoc == null) {
                return false;
            }
            if (c.editingLayerMask() != startedMaskMode) {
                return false;
            }
            if (!Objects.equals(startedDoc.activeLayerId(), startedLayerId)) {
                return false;
            }
            Layer active = startedDoc.activeLayer().orElse(null);
            if (startedMaskMode) {
                return active != null && active.mask() != null && active.visible() && !active.locked();
            }
            return active instanceof RasterLayer raster && raster.visible() && !raster.locked();
        }

        private void resetSession() {
            state = State.IDLE;
            startedDoc = null;
            startedLayerId = null;
            startedHistory = null;
            startedMaskMode = false;
        }
    }
}
