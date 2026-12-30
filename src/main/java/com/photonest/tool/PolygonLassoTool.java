package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.Selection;
import com.photonest.selection.SelectionShapes;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Interactive polygonal lasso selection tool ({@code id = "polygon_lasso"}). Adds vertices per
 * click, renders a rubber-band preview with square vertex handles, supports Backspace undo of the
 * last vertex, and closes on double-click, clicking near the first vertex, or Enter.
 */
public final class PolygonLassoTool implements Tool {

    public static final String ID = "polygon_lasso";

    private static final double CLOSE_RADIUS = 6.0;
    private static final double DUPLICATE_CLICK_DIST_SQ = 1.0;
    private static final double HANDLE_RADIUS = 4.0;

    private final List<double[]> points = new ArrayList<>();
    private boolean drawing;
    private Document startedDoc;
    private boolean hasHover;
    private double hoverX;
    private double hoverY;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void onPress(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (e.button() != ToolEvent.Button.PRIMARY) {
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
        if (drawing && doc != startedDoc) {
            cancel(c);
        }

        if (!drawing) {
            startedDoc = doc;
            points.clear();
            points.add(new double[] {e.x(), e.y()});
            hoverX = e.x();
            hoverY = e.y();
            hasHover = true;
            drawing = true;
            return;
        }

        hoverX = e.x();
        hoverY = e.y();
        hasHover = true;

        double[] first = points.get(0);
        double distFirstSq = distSq(e.x(), e.y(), first[0], first[1]);
        double z = Double.isFinite(c.zoom()) && c.zoom() > 0.0 ? Math.max(c.zoom(), 1e-3) : 1.0;
        double closeR = CLOSE_RADIUS / z;
        if (points.size() >= 3 && distFirstSq <= closeR * closeR) {
            commitPolygon(c);
            return;
        }

        if (e.clickCount() >= 2) {
            double[] last = points.get(points.size() - 1);
            if (distSq(e.x(), e.y(), last[0], last[1]) >= DUPLICATE_CLICK_DIST_SQ) {
                points.add(new double[] {e.x(), e.y()});
            }
            if (points.size() >= 3) {
                commitPolygon(c);
            }
            return;
        }

        points.add(new double[] {e.x(), e.y()});
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        updateHoverIfDrawing(e, c);
    }

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
    }

    @Override
    public void onMove(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        updateHoverIfDrawing(e, c);
    }

    @Override
    public void onKey(ToolKey key, ToolContext c) {
        if (key == null || c == null || !drawing) {
            return;
        }
        switch (key.code()) {
            case ESCAPE -> cancel(c);
            case BACKSPACE -> {
                if (points.size() <= 1) {
                    cancel(c);
                } else {
                    points.remove(points.size() - 1);
                }
            }
            case ENTER -> {
                if (c.document() != startedDoc) {
                    cancel(c);
                    return;
                }
                if (points.size() >= 3) {
                    commitPolygon(c);
                } else {
                    c.reportStatus("Add at least 3 points to close the selection.");
                }
            }
            default -> {}
        }
    }

    @Override
    public void cancel(ToolContext c) {
        resetSession();
    }

    @Override
    public List<OverlayShape> overlay(ToolContext c) {
        if (!drawing || c == null || c.document() != startedDoc || points.isEmpty()) {
            return List.of();
        }
        List<OverlayShape> shapes = new ArrayList<>(points.size() + 1);
        List<OverlayShape.Point> polyPoints = new ArrayList<>(points.size() + 1);
        for (double[] pt : points) {
            polyPoints.add(new OverlayShape.Point(pt[0], pt[1]));
        }
        if (hasHover) {
            double[] last = points.get(points.size() - 1);
            if (hoverX != last[0] || hoverY != last[1]) {
                polyPoints.add(new OverlayShape.Point(hoverX, hoverY));
            }
        }
        if (polyPoints.size() >= 2) {
            shapes.add(new OverlayShape.Polyline(
                    polyPoints, polyPoints.size() >= 3, OverlayShape.Style.PRIMARY));
        }
        for (double[] pt : points) {
            shapes.add(new OverlayShape.Handle(
                    pt[0], pt[1], HANDLE_RADIUS, OverlayShape.Handle.Kind.SQUARE));
        }
        return shapes;
    }

    private void updateHoverIfDrawing(ToolEvent e, ToolContext c) {
        if (!drawing) {
            return;
        }
        if (c.document() != startedDoc) {
            cancel(c);
            return;
        }
        if (Double.isFinite(e.x()) && Double.isFinite(e.y())) {
            hoverX = e.x();
            hoverY = e.y();
            hasHover = true;
        }
    }

    private void commitPolygon(ToolContext c) {
        Document doc = startedDoc;
        List<double[]> polygonPoints = List.copyOf(points);
        ToolOptions opts = c.options() != null ? c.options() : new ToolOptions();
        ToolOptions.SelectionMode mode = opts.selectionMode();
        double feather = opts.featherRadius();
        resetSession();

        Selection incoming = SelectionShapes.polygon(doc.width(), doc.height(), polygonPoints, feather);
        MarqueeTool.executeCombinedSelection(doc, c, incoming, mode, "Polygon Lasso");
    }

    private void resetSession() {
        drawing = false;
        startedDoc = null;
        points.clear();
        hasHover = false;
    }

    private static double distSq(double x1, double y1, double x2, double y2) {
        double dx = x1 - x2;
        double dy = y1 - y2;
        return dx * dx + dy * dy;
    }
}
