package com.photonest.ui.canvas;

import com.photonest.core.Document;
import com.photonest.core.Guide;
import com.photonest.session.DocumentSession;
import java.util.List;
import java.util.Objects;
import javafx.geometry.Point2D;
import javafx.geometry.VPos;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;

/**
 * Renders viewport rulers, pixel grid, and canvas guides on the overlay canvas, and computes
 * coordinate snapping against active grid lines and guides.
 */
public final class GridAndGuidesRenderer {

    public static final double RULER_SIZE = 20.0;
    public static final double SNAP_THRESHOLD_VIEW_PX = 6.0;

    private static final double[] TICK_STEPS = {
        1, 2, 5, 10, 20, 25, 50, 100, 200, 250, 500, 1000, 2000, 5000
    };
    private static final Color GRID_COLOR = Color.rgb(180, 180, 180, 0.28);
    private static final Color GUIDE_COLOR = Color.web("#22D3EE");
    private static final Color GUIDE_PREVIEW_COLOR = Color.web("#38BDF8", 0.85);
    private static final Color RULER_BG_DARK = Color.web("#2a2a2a");
    private static final Color RULER_BG_LIGHT = Color.web("#f3f3f3");
    private static final Color RULER_BORDER_DARK = Color.web("#444444");
    private static final Color RULER_BORDER_LIGHT = Color.web("#c9c9c9");
    private static final Color RULER_TICK_DARK = Color.web("#a8a8a8");
    private static final Color RULER_TICK_LIGHT = Color.web("#5c5c5c");
    private static final Font RULER_FONT = Font.font(9.5);

    private GridAndGuidesRenderer() {}

    /** Renders a subtle pixel grid over the document bounds when enabled. */
    public static void renderGrid(
            GraphicsContext gc,
            Document doc,
            ViewTransform transform,
            double viewportWidth,
            double viewportHeight,
            int spacing) {
        if (doc == null || spacing <= 0 || viewportWidth <= 0 || viewportHeight <= 0) {
            return;
        }
        double zoom = transform.zoom();
        if (zoom <= 0.0 || !Double.isFinite(zoom)) {
            return;
        }
        int effectiveSpacing = spacing;
        while (effectiveSpacing * zoom < 4.0 && effectiveSpacing < 4096) {
            effectiveSpacing *= 2;
        }

        double docLeft = transform.docToViewX(0.0);
        double docTop = transform.docToViewY(0.0);
        double docRight = transform.docToViewX(doc.width());
        double docBottom = transform.docToViewY(doc.height());

        double x0 = Math.max(0.0, docLeft);
        double y0 = Math.max(0.0, docTop);
        double x1 = Math.min(viewportWidth, docRight);
        double y1 = Math.min(viewportHeight, docBottom);
        if (x1 <= x0 || y1 <= y0) {
            return;
        }

        int startCol = Math.max(0, (int) Math.floor(transform.viewToDocX(x0) / effectiveSpacing));
        int endCol = Math.min(doc.width() / effectiveSpacing, (int) Math.ceil(transform.viewToDocX(x1) / effectiveSpacing));
        int startRow = Math.max(0, (int) Math.floor(transform.viewToDocY(y0) / effectiveSpacing));
        int endRow = Math.min(doc.height() / effectiveSpacing, (int) Math.ceil(transform.viewToDocY(y1) / effectiveSpacing));

        gc.save();
        try {
            gc.setLineDashes();
            gc.setStroke(GRID_COLOR);
            gc.setLineWidth(1.0);
            gc.beginPath();
            for (int col = startCol; col <= endCol; col++) {
                double vx = Math.round(transform.docToViewX(col * (double) effectiveSpacing)) + 0.5;
                if (vx >= x0 && vx <= x1) {
                    gc.moveTo(vx, y0);
                    gc.lineTo(vx, y1);
                }
            }
            for (int row = startRow; row <= endRow; row++) {
                double vy = Math.round(transform.docToViewY(row * (double) effectiveSpacing)) + 0.5;
                if (vy >= y0 && vy <= y1) {
                    gc.moveTo(x0, vy);
                    gc.lineTo(x1, vy);
                }
            }
            gc.stroke();
        } finally {
            gc.restore();
        }
    }

    /** Renders document guides and any live drag-preview guide across the viewport. */
    public static void renderGuides(
            GraphicsContext gc,
            List<Guide> guides,
            Guide previewGuide,
            ViewTransform transform,
            double viewportWidth,
            double viewportHeight) {
        boolean hasGuides = guides != null && !guides.isEmpty();
        if ((!hasGuides && previewGuide == null) || viewportWidth <= 0 || viewportHeight <= 0) {
            return;
        }
        gc.save();
        try {
            gc.setLineDashes();
            gc.setLineWidth(1.0);
            if (hasGuides) {
                gc.setStroke(GUIDE_COLOR);
                for (Guide guide : guides) {
                    strokeGuide(gc, guide, transform, viewportWidth, viewportHeight);
                }
            }
            if (previewGuide != null) {
                gc.setStroke(GUIDE_PREVIEW_COLOR);
                gc.setLineDashes(4.0, 3.0);
                strokeGuide(gc, previewGuide, transform, viewportWidth, viewportHeight);
            }
        } finally {
            gc.restore();
        }
    }

    /** Renders top and left pixel rulers scaled with {@link ViewTransform}. */
    public static void renderRulers(
            GraphicsContext gc,
            ViewTransform transform,
            double viewportWidth,
            double viewportHeight,
            boolean darkTheme) {
        if (viewportWidth <= RULER_SIZE || viewportHeight <= RULER_SIZE) {
            return;
        }
        Color bg = darkTheme ? RULER_BG_DARK : RULER_BG_LIGHT;
        Color border = darkTheme ? RULER_BORDER_DARK : RULER_BORDER_LIGHT;
        Color tickColor = darkTheme ? RULER_TICK_DARK : RULER_TICK_LIGHT;

        double step = chooseTickStep(transform.zoom());
        double minorStep = step / 5.0;

        gc.save();
        try {
            gc.setLineDashes();
            gc.setLineWidth(1.0);
            gc.setFont(RULER_FONT);

            // Top ruler
            gc.setFill(bg);
            gc.fillRect(RULER_SIZE, 0.0, viewportWidth - RULER_SIZE, RULER_SIZE);
            // Left ruler
            gc.fillRect(0.0, RULER_SIZE, RULER_SIZE, viewportHeight - RULER_SIZE);
            // Corner square
            gc.fillRect(0.0, 0.0, RULER_SIZE, RULER_SIZE);

            gc.setStroke(tickColor);
            gc.setFill(tickColor);
            gc.setTextAlign(TextAlignment.LEFT);
            gc.setTextBaseline(VPos.TOP);

            double docMinX = transform.viewToDocX(RULER_SIZE);
            double docMaxX = transform.viewToDocX(viewportWidth);
            double firstMinorX = Math.floor(docMinX / minorStep) * minorStep;
            for (double dx = firstMinorX; dx <= docMaxX; dx += minorStep) {
                double vx = transform.docToViewX(dx);
                if (vx < RULER_SIZE || vx > viewportWidth) {
                    continue;
                }
                double snappedVx = Math.round(vx) + 0.5;
                boolean isMajor = isMultiple(dx, step);
                double tickLen = isMajor ? 10.0 : 4.0;
                gc.strokeLine(snappedVx, RULER_SIZE - tickLen, snappedVx, RULER_SIZE);
                if (isMajor) {
                    gc.fillText(formatTick(dx), snappedVx + 2.0, 2.0);
                }
            }

            double docMinY = transform.viewToDocY(RULER_SIZE);
            double docMaxY = transform.viewToDocY(viewportHeight);
            double firstMinorY = Math.floor(docMinY / minorStep) * minorStep;
            for (double dy = firstMinorY; dy <= docMaxY; dy += minorStep) {
                double vy = transform.docToViewY(dy);
                if (vy < RULER_SIZE || vy > viewportHeight) {
                    continue;
                }
                double snappedVy = Math.round(vy) + 0.5;
                boolean isMajor = isMultiple(dy, step);
                double tickLen = isMajor ? 10.0 : 4.0;
                gc.strokeLine(RULER_SIZE - tickLen, snappedVy, RULER_SIZE, snappedVy);
                if (isMajor) {
                    gc.save();
                    gc.translate(2.0, snappedVy + 2.0);
                    gc.rotate(90.0);
                    gc.fillText(formatTick(dy), 0.0, -9.0);
                    gc.restore();
                }
            }

            // Ruler borders
            gc.setStroke(border);
            gc.strokeLine(0.0, RULER_SIZE - 0.5, viewportWidth, RULER_SIZE - 0.5);
            gc.strokeLine(RULER_SIZE - 0.5, 0.0, RULER_SIZE - 0.5, viewportHeight);
        } finally {
            gc.restore();
        }
    }

    /** Chooses a readable major tick step in document pixels for the given zoom. */
    public static double chooseTickStep(double zoom) {
        double safeZoom = Math.max(zoom, 1e-4);
        for (double step : TICK_STEPS) {
            if (step * safeZoom >= 50.0) {
                return step;
            }
        }
        return TICK_STEPS[TICK_STEPS.length - 1];
    }

    /**
     * Snaps document coordinates to the nearest guide or grid line within {@code 6.0 / zoom}
     * document pixels, unless {@code altDown} is true.
     */
    public static Point2D snapPoint(
            double docX,
            double docY,
            DocumentSession session,
            double zoom,
            boolean altDown) {
        Objects.requireNonNull(session, "session");
        if (altDown || zoom <= 0.0 || !Double.isFinite(zoom)) {
            return new Point2D(docX, docY);
        }
        double threshold = SNAP_THRESHOLD_VIEW_PX / zoom;
        double snappedX = snapAxis(docX, Guide.Axis.VERTICAL, session, threshold);
        double snappedY = snapAxis(docY, Guide.Axis.HORIZONTAL, session, threshold);
        return new Point2D(snappedX, snappedY);
    }

    private static double snapAxis(
            double coord,
            Guide.Axis guideAxis,
            DocumentSession session,
            double threshold) {
        double best = coord;
        double bestDist = threshold;

        if (session.isSnapToGuides()) {
            for (Guide guide : session.document().guides()) {
                if (guide.axis() == guideAxis) {
                    double dist = Math.abs(guide.position() - coord);
                    if (dist <= bestDist) {
                        bestDist = dist;
                        best = guide.position();
                    }
                }
            }
        }
        if (session.isSnapToGrid()) {
            int spacing = session.gridSpacing();
            if (spacing > 0) {
                double gridCoord = Math.round(coord / spacing) * (double) spacing;
                double dist = Math.abs(gridCoord - coord);
                if (dist <= bestDist) {
                    best = gridCoord;
                }
            }
        }
        return best;
    }

    private static void strokeGuide(
            GraphicsContext gc,
            Guide guide,
            ViewTransform transform,
            double viewportWidth,
            double viewportHeight) {
        if (guide.axis() == Guide.Axis.HORIZONTAL) {
            double vy = Math.round(transform.docToViewY(guide.position())) + 0.5;
            if (vy >= 0.0 && vy <= viewportHeight) {
                gc.strokeLine(0.0, vy, viewportWidth, vy);
            }
        } else {
            double vx = Math.round(transform.docToViewX(guide.position())) + 0.5;
            if (vx >= 0.0 && vx <= viewportWidth) {
                gc.strokeLine(vx, 0.0, vx, viewportHeight);
            }
        }
    }

    private static boolean isMultiple(double value, double step) {
        double ratio = value / step;
        return Math.abs(ratio - Math.round(ratio)) < 1e-4;
    }

    private static String formatTick(double value) {
        long rounded = Math.round(value);
        return Long.toString(rounded);
    }
}
