package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.Selection;
import com.photonest.history.SelectionEdit;
import com.photonest.selection.SelectionShapes;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Interactive freehand lasso selection tool ({@code id = "lasso"}). Samples pointer vertices
 * spaced at least 1.5 document pixels apart and auto-closes on release.
 */
public final class LassoTool implements Tool {

    public static final String ID = "lasso";

    private static final double MIN_VERTEX_STEP_SQ = 1.5 * 1.5;

    private final List<double[]> points = new ArrayList<>();
    private boolean drawing;
    private Document startedDoc;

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
        if (drawing) {
            cancel(c);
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
        points.clear();
        points.add(new double[] {e.x(), e.y()});
        drawing = true;
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (!drawing) {
            return;
        }
        if (c.document() != startedDoc) {
            cancel(c);
            return;
        }
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }
        appendPointIfSpaced(e.x(), e.y());
    }

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (!drawing) {
            return;
        }
        if (e.button() != ToolEvent.Button.PRIMARY && e.button() != ToolEvent.Button.NONE) {
            return;
        }
        if (c.document() != startedDoc) {
            cancel(c);
            return;
        }
        if (Double.isFinite(e.x()) && Double.isFinite(e.y())) {
            appendPointIfSpaced(e.x(), e.y());
        }

        Document doc = startedDoc;
        List<double[]> polygonPoints = List.copyOf(points);
        ToolOptions opts = c.options() != null ? c.options() : new ToolOptions();
        ToolOptions.SelectionMode mode = opts.selectionMode();
        double feather = opts.featherRadius();
        resetSession();

        if (polygonPoints.size() < 3) {
            Selection before = doc.selection();
            if (mode == ToolOptions.SelectionMode.NEW && before != null) {
                c.history().execute(new SelectionEdit("Deselect", before, null));
            }
            return;
        }

        Selection incoming = SelectionShapes.polygon(doc.width(), doc.height(), polygonPoints, feather);
        MarqueeTool.executeCombinedSelection(doc, c, incoming, mode, "Lasso Selection");
    }

    @Override
    public void onKey(ToolKey key, ToolContext c) {
        if (key != null && key.code() == ToolKey.Code.ESCAPE && drawing) {
            cancel(c);
        }
    }

    @Override
    public void cancel(ToolContext c) {
        resetSession();
    }

    @Override
    public List<OverlayShape> overlay(ToolContext c) {
        if (!drawing || c == null || c.document() != startedDoc || points.size() < 2) {
            return List.of();
        }
        List<OverlayShape.Point> overlayPoints = new ArrayList<>(points.size());
        for (double[] pt : points) {
            overlayPoints.add(new OverlayShape.Point(pt[0], pt[1]));
        }
        return List.of(new OverlayShape.Polyline(overlayPoints, false, OverlayShape.Style.PRIMARY));
    }

    private void appendPointIfSpaced(double x, double y) {
        double[] last = points.get(points.size() - 1);
        double dx = x - last[0];
        double dy = y - last[1];
        if (dx * dx + dy * dy >= MIN_VERTEX_STEP_SQ) {
            points.add(new double[] {x, y});
        }
    }

    private void resetSession() {
        drawing = false;
        startedDoc = null;
        points.clear();
    }
}
