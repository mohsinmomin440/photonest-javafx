package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.RasterLayer;
import com.photonest.engine.ShapeRasterizer;
import java.util.List;
import java.util.Objects;

/**
 * Interactive vector-rasterized shape tool ({@code id = "shape"}, PRD {@code G02}).
 * Draws rectangles, rounded rectangles, ellipses, and lines into a new {@link RasterLayer}
 * inserted above the active layer, with Shift 1:1 / 45-degree constraints and live overlay preview.
 */
public final class ShapeTool implements Tool {

    public static final String ID = "shape";

    private enum State {
        IDLE,
        DRAGGING
    }

    private State state = State.IDLE;
    private Document startedDoc;
    private double startX;
    private double startY;
    private double endX;
    private double endY;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void onPress(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (e.button() != ToolEvent.Button.PRIMARY || state == State.DRAGGING) {
            return;
        }
        Document doc = c.document();
        if (doc == null) {
            c.reportStatus("No open document.");
            return;
        }
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }
        startedDoc = doc;
        startX = e.x();
        startY = e.y();
        endX = startX;
        endY = startY;
        state = State.DRAGGING;
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (state != State.DRAGGING) {
            return;
        }
        if (c.document() != startedDoc) {
            cancel(c);
            return;
        }
        updateEndPoint(e, c.options());
    }

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (state != State.DRAGGING) {
            return;
        }
        if (e.button() != ToolEvent.Button.PRIMARY && e.button() != ToolEvent.Button.NONE) {
            return;
        }
        if (c.document() != startedDoc) {
            cancel(c);
            return;
        }
        ToolOptions opts = c.options() != null ? c.options() : new ToolOptions();
        updateEndPoint(e, opts);

        Document doc = startedDoc;
        double sx = startX;
        double sy = startY;
        double ex = endX;
        double ey = endY;
        resetState();

        if (Math.hypot(ex - sx, ey - sy) < 1.0) {
            return;
        }
        if (!opts.shapeFilled() && !opts.shapeStroked()) {
            c.reportStatus("Enable Fill or Stroke to draw a shape.");
            return;
        }

        ShapeRasterizer.ShapeType type = mapShapeType(opts.shapeKind());
        ShapeRasterizer.RenderedShape rendered = ShapeRasterizer.rasterize(
                type,
                sx,
                sy,
                ex,
                ey,
                opts.shapeFilled(),
                c.foregroundArgb(),
                opts.shapeStroked(),
                c.backgroundArgb(),
                opts.shapeStrokeWidth(),
                opts.shapeCornerRadius());

        String baseName = switch (opts.shapeKind()) {
            case RECTANGLE -> "Rectangle";
            case ROUNDED_RECTANGLE -> "Rounded Rect";
            case ELLIPSE -> "Ellipse";
            case LINE -> "Line";
        };
        String layerName = Phase6ToolSupport.nextLayerName(doc, baseName);
        RasterLayer layer = new RasterLayer(
                layerName, rendered.pixels(), rendered.offsetX(), rendered.offsetY());
        if (c.history() != null) {
            Phase6ToolSupport.insertLayerAboveActive(doc, c.history(), layer);
        }
    }

    @Override
    public void onKey(ToolKey key, ToolContext c) {
        if (key != null && key.code() == ToolKey.Code.ESCAPE && state != State.IDLE) {
            cancel(c);
        }
    }

    @Override
    public void cancel(ToolContext c) {
        resetState();
    }

    @Override
    public List<OverlayShape> overlay(ToolContext c) {
        if (state != State.DRAGGING) {
            return List.of();
        }
        ToolOptions opts = c != null && c.options() != null ? c.options() : new ToolOptions();
        return switch (opts.shapeKind()) {
            case LINE -> List.of(
                    new OverlayShape.Line(startX, startY, endX, endY, OverlayShape.Style.PRIMARY));
            case ELLIPSE -> {
                double cx = (startX + endX) * 0.5;
                double cy = (startY + endY) * 0.5;
                double rx = Math.abs(endX - startX) * 0.5;
                double ry = Math.abs(endY - startY) * 0.5;
                yield List.of(new OverlayShape.Ellipse(cx, cy, rx, ry, OverlayShape.Style.PRIMARY));
            }
            case RECTANGLE, ROUNDED_RECTANGLE -> List.of(new OverlayShape.Rectangle(
                    Math.min(startX, endX),
                    Math.min(startY, endY),
                    Math.abs(endX - startX),
                    Math.abs(endY - startY),
                    OverlayShape.Style.PRIMARY));
        };
    }

    private void updateEndPoint(ToolEvent e, ToolOptions opts) {
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }
        ToolOptions effective = opts != null ? opts : new ToolOptions();
        if (!e.shift()) {
            endX = e.x();
            endY = e.y();
            return;
        }
        if (effective.shapeKind() == ToolOptions.ShapeKind.LINE) {
            double[] snapped = Phase6ToolSupport.snapAngle45(startX, startY, e.x(), e.y());
            endX = snapped[0];
            endY = snapped[1];
            return;
        }
        double dx = e.x() - startX;
        double dy = e.y() - startY;
        double side = Math.max(Math.abs(dx), Math.abs(dy));
        endX = startX + (dx < 0 ? -side : side);
        endY = startY + (dy < 0 ? -side : side);
    }

    private static ShapeRasterizer.ShapeType mapShapeType(ToolOptions.ShapeKind kind) {
        return switch (kind) {
            case RECTANGLE -> ShapeRasterizer.ShapeType.RECTANGLE;
            case ROUNDED_RECTANGLE -> ShapeRasterizer.ShapeType.ROUNDED_RECTANGLE;
            case ELLIPSE -> ShapeRasterizer.ShapeType.ELLIPSE;
            case LINE -> ShapeRasterizer.ShapeType.LINE;
        };
    }

    private void resetState() {
        state = State.IDLE;
        startedDoc = null;
    }
}
