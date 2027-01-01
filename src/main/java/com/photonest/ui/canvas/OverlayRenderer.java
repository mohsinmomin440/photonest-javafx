package com.photonest.ui.canvas;

import com.photonest.core.Document;
import com.photonest.core.Guide;
import com.photonest.selection.OutlineTracer;
import com.photonest.session.DocumentSession;
import com.photonest.tool.OverlayShape;
import java.util.List;
import java.util.Objects;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;

/**
 * Renders animated selection marching ants and tool-provided {@link OverlayShape} primitives onto
 * {@link CanvasView}'s transparent overlay canvas, transforming document coordinates through
 * {@link ViewTransform}.
 */
public final class OverlayRenderer {

    private static final Color CURSOR_OUTER_COLOR = Color.BLACK;
    private static final Color CURSOR_INNER_COLOR = Color.WHITE;
    private static final Color PRIMARY_COLOR = Color.web("#FFA94D");
    private static final Color GUIDE_COLOR = Color.web("#22D3EE");
    private static final Color SELECTION_DARK = Color.BLACK;
    private static final Color SELECTION_LIGHT = Color.WHITE;

    private static final double CURSOR_OUTER_WIDTH = 2.6;
    private static final double CURSOR_INNER_WIDTH = 1.2;
    private static final double DEFAULT_HANDLE_RADIUS = 4.5;
    private static final double ANTS_STROKE_WIDTH = 1.2;
    private static final double ANTS_DASH_LENGTH = 4.0;

    public void render(
            GraphicsContext gc,
            double viewportWidth,
            double viewportHeight,
            ViewTransform transform,
            List<OverlayShape> shapes) {
        render(gc, viewportWidth, viewportHeight, transform, shapes, List.of(), 0.0);
    }

    public void render(
            GraphicsContext gc,
            double viewportWidth,
            double viewportHeight,
            ViewTransform transform,
            List<OverlayShape> shapes,
            List<OutlineTracer.Segment> selectionOutline,
            double dashOffset) {
        render(gc, viewportWidth, viewportHeight, transform, shapes, selectionOutline, dashOffset,
                null, null, null, true);
    }

    public void render(
            GraphicsContext gc,
            double viewportWidth,
            double viewportHeight,
            ViewTransform transform,
            List<OverlayShape> shapes,
            List<OutlineTracer.Segment> selectionOutline,
            double dashOffset,
            Document doc,
            DocumentSession session,
            Guide previewGuide,
            boolean darkTheme) {
        Objects.requireNonNull(gc, "gc");
        Objects.requireNonNull(transform, "transform");
        if (viewportWidth <= 0.0 || viewportHeight <= 0.0) {
            return;
        }
        gc.clearRect(0.0, 0.0, viewportWidth, viewportHeight);

        boolean showGrid = session != null && session.isShowGrid() && doc != null;
        boolean showGuides = session != null && session.isShowGuides() && doc != null;
        boolean showRulers = session != null && session.isShowRulers();
        boolean hasOutline = selectionOutline != null && !selectionOutline.isEmpty();
        boolean hasShapes = shapes != null && !shapes.isEmpty();
        if (!showGrid && !showGuides && !showRulers && previewGuide == null && !hasOutline && !hasShapes) {
            return;
        }

        gc.save();
        try {
            if (showGrid) {
                GridAndGuidesRenderer.renderGrid(
                        gc, doc, transform, viewportWidth, viewportHeight, session.gridSpacing());
            }
            if (showGuides || previewGuide != null) {
                List<Guide> guides = showGuides ? doc.guides() : List.of();
                GridAndGuidesRenderer.renderGuides(
                        gc, guides, previewGuide, transform, viewportWidth, viewportHeight);
            }
            if (hasOutline) {
                renderSelectionOutline(gc, viewportWidth, viewportHeight, transform, selectionOutline, dashOffset);
            }
            if (hasShapes) {
                for (OverlayShape shape : shapes) {
                    if (shape != null) {
                        renderShape(gc, transform, shape);
                    }
                }
            }
            if (showRulers) {
                GridAndGuidesRenderer.renderRulers(
                        gc, transform, viewportWidth, viewportHeight, darkTheme);
            }
        } finally {
            gc.restore();
        }
    }

    private static void renderSelectionOutline(
            GraphicsContext gc,
            double viewportWidth,
            double viewportHeight,
            ViewTransform transform,
            List<OutlineTracer.Segment> segments,
            double dashOffset) {
        double cullMin = -2.0;
        double cullMaxX = viewportWidth + 2.0;
        double cullMaxY = viewportHeight + 2.0;

        gc.beginPath();
        boolean any = false;
        for (OutlineTracer.Segment seg : segments) {
            double x1 = transform.docToViewX(seg.x1());
            double y1 = transform.docToViewY(seg.y1());
            double x2 = transform.docToViewX(seg.x2());
            double y2 = transform.docToViewY(seg.y2());
            if (!allFinite(x1, y1, x2, y2)) {
                continue;
            }
            if ((x1 < cullMin && x2 < cullMin)
                    || (x1 > cullMaxX && x2 > cullMaxX)
                    || (y1 < cullMin && y2 < cullMin)
                    || (y1 > cullMaxY && y2 > cullMaxY)) {
                continue;
            }
            gc.moveTo(x1, y1);
            gc.lineTo(x2, y2);
            any = true;
        }
        if (!any) {
            return;
        }

        gc.setLineDashes();
        gc.setLineDashOffset(0.0);
        gc.setStroke(SELECTION_DARK);
        gc.setLineWidth(ANTS_STROKE_WIDTH);
        gc.stroke();

        gc.setLineDashes(ANTS_DASH_LENGTH, ANTS_DASH_LENGTH);
        gc.setLineDashOffset(Double.isFinite(dashOffset) ? -dashOffset : 0.0);
        gc.setStroke(SELECTION_LIGHT);
        gc.setLineWidth(ANTS_STROKE_WIDTH);
        gc.stroke();

        gc.setLineDashes();
        gc.setLineDashOffset(0.0);
    }

    private void renderShape(GraphicsContext gc, ViewTransform transform, OverlayShape shape) {
        switch (shape) {
            case OverlayShape.Line line -> renderLine(gc, transform, line);
            case OverlayShape.Rectangle rect -> renderRectangle(gc, transform, rect);
            case OverlayShape.Ellipse ellipse -> renderEllipse(gc, transform, ellipse);
            case OverlayShape.Polyline polyline -> renderPolyline(gc, transform, polyline);
            case OverlayShape.Handle handle -> renderHandle(gc, transform, handle);
        }
    }

    private static void renderLine(GraphicsContext gc, ViewTransform transform, OverlayShape.Line line) {
        double x1 = transform.docToViewX(line.x1());
        double y1 = transform.docToViewY(line.y1());
        double x2 = transform.docToViewX(line.x2());
        double y2 = transform.docToViewY(line.y2());
        if (!allFinite(x1, y1, x2, y2)) {
            return;
        }
        strokeStyled(gc, line.style(), () -> gc.strokeLine(x1, y1, x2, y2));
    }

    private static void renderRectangle(
            GraphicsContext gc, ViewTransform transform, OverlayShape.Rectangle rect) {
        double x1 = transform.docToViewX(rect.x());
        double y1 = transform.docToViewY(rect.y());
        double zoom = transform.zoom();
        double w = rect.width() * zoom;
        double h = rect.height() * zoom;
        if (!allFinite(x1, y1, w, h)) {
            return;
        }
        double rx = w < 0.0 ? x1 + w : x1;
        double ry = h < 0.0 ? y1 + h : y1;
        double rw = Math.abs(w);
        double rh = Math.abs(h);
        strokeStyled(gc, rect.style(), () -> gc.strokeRect(rx, ry, rw, rh));
    }

    private static void renderEllipse(
            GraphicsContext gc, ViewTransform transform, OverlayShape.Ellipse ellipse) {
        double cx = transform.docToViewX(ellipse.cx());
        double cy = transform.docToViewY(ellipse.cy());
        double zoom = transform.zoom();
        double rx = Math.abs(ellipse.rx()) * zoom;
        double ry = Math.abs(ellipse.ry()) * zoom;
        if (!allFinite(cx, cy, rx, ry)) {
            return;
        }
        double x = cx - rx;
        double y = cy - ry;
        double w = rx * 2.0;
        double h = ry * 2.0;
        strokeStyled(gc, ellipse.style(), () -> gc.strokeOval(x, y, w, h));
    }

    private static void renderPolyline(
            GraphicsContext gc, ViewTransform transform, OverlayShape.Polyline polyline) {
        List<OverlayShape.Point> pts = polyline.points();
        if (pts.size() < 2) {
            return;
        }
        double[] xs = new double[pts.size()];
        double[] ys = new double[pts.size()];
        for (int i = 0; i < pts.size(); i++) {
            OverlayShape.Point p = pts.get(i);
            double vx = transform.docToViewX(p.x());
            double vy = transform.docToViewY(p.y());
            if (!Double.isFinite(vx) || !Double.isFinite(vy)) {
                return;
            }
            xs[i] = vx;
            ys[i] = vy;
        }
        strokeStyled(gc, polyline.style(), () -> {
            gc.beginPath();
            gc.moveTo(xs[0], ys[0]);
            for (int i = 1; i < xs.length; i++) {
                gc.lineTo(xs[i], ys[i]);
            }
            if (polyline.closed()) {
                gc.closePath();
            }
            gc.stroke();
        });
    }

    private static void renderHandle(
            GraphicsContext gc, ViewTransform transform, OverlayShape.Handle handle) {
        double vx = transform.docToViewX(handle.x());
        double vy = transform.docToViewY(handle.y());
        if (!Double.isFinite(vx) || !Double.isFinite(vy)) {
            return;
        }
        double r = handle.radius() > 0.0 && Double.isFinite(handle.radius())
                ? Math.clamp(handle.radius(), 2.5, 16.0)
                : DEFAULT_HANDLE_RADIUS;

        switch (handle.kind()) {
            case SQUARE -> {
                double x = vx - r;
                double y = vy - r;
                double side = r * 2.0;
                strokeDualContrast(gc, () -> gc.strokeRect(x, y, side, side));
            }
            case CIRCLE -> {
                double x = vx - r;
                double y = vy - r;
                double d = r * 2.0;
                strokeDualContrast(gc, () -> gc.strokeOval(x, y, d, d));
            }
            case CROSSHAIR -> strokeDualContrast(gc, () -> {
                gc.strokeLine(vx - r, vy, vx + r, vy);
                gc.strokeLine(vx, vy - r, vx, vy + r);
            });
        }
    }

    private static void strokeStyled(
            GraphicsContext gc, OverlayShape.Style style, Runnable strokeOp) {
        switch (style) {
            case CURSOR -> strokeDualContrast(gc, strokeOp);
            case SELECTION -> {
                gc.setLineDashes();
                gc.setStroke(SELECTION_DARK);
                gc.setLineWidth(1.5);
                strokeOp.run();
                gc.setLineDashes(4.0, 4.0);
                gc.setStroke(SELECTION_LIGHT);
                gc.setLineWidth(1.1);
                strokeOp.run();
                gc.setLineDashes();
            }
            case GUIDE -> {
                gc.setLineDashes();
                gc.setStroke(GUIDE_COLOR);
                gc.setLineWidth(1.0);
                strokeOp.run();
            }
            case PRIMARY -> {
                gc.setLineDashes();
                gc.setStroke(CURSOR_OUTER_COLOR);
                gc.setLineWidth(2.2);
                strokeOp.run();
                gc.setStroke(PRIMARY_COLOR);
                gc.setLineWidth(1.2);
                strokeOp.run();
            }
        }
    }

    private static void strokeDualContrast(GraphicsContext gc, Runnable strokeOp) {
        gc.setLineDashes();
        gc.setStroke(CURSOR_OUTER_COLOR);
        gc.setLineWidth(CURSOR_OUTER_WIDTH);
        strokeOp.run();
        gc.setStroke(CURSOR_INNER_COLOR);
        gc.setLineWidth(CURSOR_INNER_WIDTH);
        strokeOp.run();
    }

    private static boolean allFinite(double a, double b, double c, double d) {
        return Double.isFinite(a) && Double.isFinite(b) && Double.isFinite(c) && Double.isFinite(d);
    }
}
