package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.history.SelectionEdit;
import com.photonest.selection.SelectionOps;
import com.photonest.selection.SelectionShapes;
import java.util.List;
import java.util.Objects;

/**
 * Interactive rectangular and elliptical marquee selection tool ({@code id = "marquee"}).
 * Supports Shift 1:1 constraint, four boolean combine modes, feathering, and click-to-deselect.
 */
public final class MarqueeTool implements Tool {

    public static final String ID = "marquee";

    private boolean dragging;
    private Document startedDoc;
    private double anchorX;
    private double anchorY;
    private double currentX;
    private double currentY;
    private boolean constrainSquare;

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
        if (dragging) {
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
        anchorX = e.x();
        anchorY = e.y();
        currentX = e.x();
        currentY = e.y();
        constrainSquare = e.shift();
        dragging = true;
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (!dragging) {
            return;
        }
        if (c.document() != startedDoc) {
            cancel(c);
            return;
        }
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }
        currentX = e.x();
        currentY = e.y();
        constrainSquare = e.shift();
    }

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (!dragging) {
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
            currentX = e.x();
            currentY = e.y();
            constrainSquare = e.shift();
        }

        Document doc = startedDoc;
        double dx = currentX - anchorX;
        double dy = currentY - anchorY;
        double side = Math.max(Math.abs(dx), Math.abs(dy));
        double endX = constrainSquare ? anchorX + (dx < 0.0 ? -side : side) : currentX;
        double endY = constrainSquare ? anchorY + (dy < 0.0 ? -side : side) : currentY;
        double minX = Math.min(anchorX, endX);
        double minY = Math.min(anchorY, endY);
        double boxW = Math.abs(endX - anchorX);
        double boxH = Math.abs(endY - anchorY);

        Rect rect;
        if (constrainSquare) {
            int ax = (int) Math.round(anchorX);
            int ay = (int) Math.round(anchorY);
            int sidePx = (int) Math.round(side);
            int rx = dx < 0.0 ? ax - sidePx : ax;
            int ry = dy < 0.0 ? ay - sidePx : ay;
            rect = new Rect(rx, ry, sidePx, sidePx);
        } else {
            int x1 = (int) Math.round(minX);
            int y1 = (int) Math.round(minY);
            int x2 = (int) Math.round(minX + boxW);
            int y2 = (int) Math.round(minY + boxH);
            rect = new Rect(x1, y1, x2 - x1, y2 - y1);
        }

        ToolOptions opts = c.options() != null ? c.options() : new ToolOptions();
        ToolOptions.SelectionMode mode = opts.selectionMode();
        ToolOptions.MarqueeShape shape = opts.marqueeShape();
        double feather = opts.featherRadius();
        resetSession();

        if (boxW < 1.0 || boxH < 1.0 || rect.isEmpty()) {
            Selection before = doc.selection();
            if (mode == ToolOptions.SelectionMode.NEW && before != null) {
                c.history().execute(new SelectionEdit("Deselect", before, null));
            }
            return;
        }

        Selection incoming = shape == ToolOptions.MarqueeShape.ELLIPSE
                ? SelectionShapes.ellipse(doc.width(), doc.height(), rect, feather)
                : SelectionShapes.rectangle(doc.width(), doc.height(), rect, feather);
        String label = shape == ToolOptions.MarqueeShape.ELLIPSE
                ? "Elliptical Marquee"
                : "Rectangular Marquee";
        executeCombinedSelection(doc, c, incoming, mode, label);
    }

    @Override
    public void onKey(ToolKey key, ToolContext c) {
        if (key != null && key.code() == ToolKey.Code.ESCAPE && dragging) {
            cancel(c);
        }
    }

    @Override
    public void cancel(ToolContext c) {
        resetSession();
    }

    @Override
    public List<OverlayShape> overlay(ToolContext c) {
        if (!dragging || c == null || c.document() != startedDoc) {
            return List.of();
        }
        double dx = currentX - anchorX;
        double dy = currentY - anchorY;
        double side = Math.max(Math.abs(dx), Math.abs(dy));
        double endX = constrainSquare ? anchorX + (dx < 0.0 ? -side : side) : currentX;
        double endY = constrainSquare ? anchorY + (dy < 0.0 ? -side : side) : currentY;
        double minX = Math.min(anchorX, endX);
        double minY = Math.min(anchorY, endY);
        double boxW = Math.abs(endX - anchorX);
        double boxH = Math.abs(endY - anchorY);

        ToolOptions.MarqueeShape shape = c.options() != null
                ? c.options().marqueeShape()
                : ToolOptions.MarqueeShape.RECTANGLE;
        if (shape == ToolOptions.MarqueeShape.ELLIPSE) {
            return List.of(new OverlayShape.Ellipse(
                    minX + boxW * 0.5,
                    minY + boxH * 0.5,
                    boxW * 0.5,
                    boxH * 0.5,
                    OverlayShape.Style.PRIMARY));
        }
        return List.of(new OverlayShape.Rectangle(minX, minY, boxW, boxH, OverlayShape.Style.PRIMARY));
    }

    static SelectionOps.CombineMode toCombineMode(ToolOptions.SelectionMode mode) {
        return switch (mode) {
            case NEW -> SelectionOps.CombineMode.NEW;
            case ADD -> SelectionOps.CombineMode.ADD;
            case SUBTRACT -> SelectionOps.CombineMode.SUBTRACT;
            case INTERSECT -> SelectionOps.CombineMode.INTERSECT;
        };
    }

    static void executeCombinedSelection(
            Document doc,
            ToolContext c,
            Selection incoming,
            ToolOptions.SelectionMode mode,
            String label) {
        Selection before = doc.selection();
        Selection combined = SelectionOps.combine(
                before, incoming, toCombineMode(mode), doc.width(), doc.height());
        if (!Objects.equals(before, combined)) {
            c.history().execute(new SelectionEdit(label, before, combined));
        }
        if (combined.isEmpty()) {
            c.reportStatus("No pixels selected.");
        }
    }

    private void resetSession() {
        dragging = false;
        startedDoc = null;
    }
}
