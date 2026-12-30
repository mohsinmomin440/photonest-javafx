package com.photonest.selection;

import com.photonest.core.Mask;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

/**
 * Geometric selection shape rasterizers (rectangle, anti-aliased ellipse, and anti-aliased
 * polygon/lasso) producing immutable {@link Selection} masks with optional feathering.
 */
public final class SelectionShapes {

    private static final double[] SUBPIXEL_OFFSETS = {0.125, 0.375, 0.625, 0.875};
    private static final long PARALLEL_AREA_THRESHOLD = 4096L;
    private static final int PARALLEL_HEIGHT_THRESHOLD = 16;

    private SelectionShapes() {}

    public static Selection rectangle(int docW, int docH, Rect rect, double featherRadius) {
        validateDocAndFeather(docW, docH, featherRadius);
        Objects.requireNonNull(rect, "rect");

        Rect clip = rect.intersect(new Rect(0, 0, docW, docH));
        if (clip.isEmpty()) {
            return Selection.empty(docW, docH);
        }

        Mask mask = new Mask(docW, docH);
        byte[] data = mask.data();
        int startX = clip.x();
        int endX = clip.right();
        for (int y = clip.y(); y < clip.bottom(); y++) {
            int rowBase = y * docW;
            Arrays.fill(data, rowBase + startX, rowBase + endX, (byte) 255);
        }

        Selection sel = new Selection(mask);
        return featherRadius > 0.0 ? SelectionOps.feather(sel, featherRadius) : sel;
    }

    /**
     * Rasterizes an axis-aligned ellipse inscribed in {@code rect} using 4x4 subpixel
     * anti-aliasing along the boundary and fast interior/exterior culling.
     */
    public static Selection ellipse(int docW, int docH, Rect rect, double featherRadius) {
        validateDocAndFeather(docW, docH, featherRadius);
        Objects.requireNonNull(rect, "rect");

        Rect clip = rect.intersect(new Rect(0, 0, docW, docH));
        if (clip.isEmpty()) {
            return Selection.empty(docW, docH);
        }

        double cx = rect.x() + rect.width() * 0.5;
        double cy = rect.y() + rect.height() * 0.5;
        double invRx = 1.0 / (rect.width() * 0.5);
        double invRy = 1.0 / (rect.height() * 0.5);

        Mask mask = new Mask(docW, docH);
        byte[] data = mask.data();
        int startX = clip.x();
        int endX = clip.right();
        int startY = clip.y();
        int endY = clip.bottom();

        long area = (long) clip.width() * clip.height();
        if (area >= PARALLEL_AREA_THRESHOLD && clip.height() >= PARALLEL_HEIGHT_THRESHOLD) {
            IntStream.range(startY, endY)
                    .parallel()
                    .forEach(y -> rasterizeEllipseRow(y, startX, endX, docW, cx, cy, invRx, invRy, data));
        } else {
            for (int y = startY; y < endY; y++) {
                rasterizeEllipseRow(y, startX, endX, docW, cx, cy, invRx, invRy, data);
            }
        }

        Selection sel = new Selection(mask);
        return featherRadius > 0.0 ? SelectionOps.feather(sel, featherRadius) : sel;
    }

    /**
     * Rasterizes a closed polygon using Java2D {@link BufferedImage#TYPE_BYTE_GRAY} with
     * anti-aliasing enabled. Returns {@link Selection#empty(int, int)} if fewer than 3 points
     * are supplied or no pixels are covered.
     */
    public static Selection polygon(
            int docW, int docH, List<double[]> points, double featherRadius) {
        validateDocAndFeather(docW, docH, featherRadius);
        Objects.requireNonNull(points, "points");
        if (points.size() < 3) {
            return Selection.empty(docW, docH);
        }

        Path2D.Double path = new Path2D.Double();
        for (int i = 0; i < points.size(); i++) {
            double[] pt = points.get(i);
            if (pt == null || pt.length < 2 || !Double.isFinite(pt[0]) || !Double.isFinite(pt[1])) {
                throw new IllegalArgumentException("Invalid polygon vertex at index " + i);
            }
            if (i == 0) {
                path.moveTo(pt[0], pt[1]);
            } else {
                path.lineTo(pt[0], pt[1]);
            }
        }
        path.closePath();

        BufferedImage gray = new BufferedImage(docW, docH, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = gray.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.fill(path);
        } finally {
            g.dispose();
        }

        Mask mask = new Mask(docW, docH);
        gray.getRaster().getDataElements(0, 0, docW, docH, mask.data());

        Selection sel = new Selection(mask);
        return featherRadius > 0.0 ? SelectionOps.feather(sel, featherRadius) : sel;
    }

    private static void rasterizeEllipseRow(
            int y,
            int startX,
            int endX,
            int docW,
            double cx,
            double cy,
            double invRx,
            double invRy,
            byte[] data) {
        double dy0 = (y - cy) * invRy;
        double dy1 = (y + 1.0 - cy) * invRy;
        double closestY = (dy0 <= 0.0 && dy1 >= 0.0) ? 0.0 : Math.min(Math.abs(dy0), Math.abs(dy1));
        double farthestY = Math.max(Math.abs(dy0), Math.abs(dy1));
        double closestYSq = closestY * closestY;
        double farthestYSq = farthestY * farthestY;
        int rowBase = y * docW;

        for (int x = startX; x < endX; x++) {
            double dx0 = (x - cx) * invRx;
            double dx1 = (x + 1.0 - cx) * invRx;
            double closestX = (dx0 <= 0.0 && dx1 >= 0.0) ? 0.0 : Math.min(Math.abs(dx0), Math.abs(dx1));
            double farthestX = Math.max(Math.abs(dx0), Math.abs(dx1));

            if (farthestX * farthestX + farthestYSq <= 1.0) {
                data[rowBase + x] = (byte) 255;
                continue;
            }
            if (closestX * closestX + closestYSq > 1.0) {
                continue;
            }

            int hits = 0;
            for (double syOff : SUBPIXEL_OFFSETS) {
                double ny = (y + syOff - cy) * invRy;
                double nySq = ny * ny;
                for (double sxOff : SUBPIXEL_OFFSETS) {
                    double nx = (x + sxOff - cx) * invRx;
                    if (nx * nx + nySq <= 1.0) {
                        hits++;
                    }
                }
            }
            if (hits > 0) {
                data[rowBase + x] = (byte) ((hits * 255 + 8) / 16);
            }
        }
    }

    private static void validateDocAndFeather(int docW, int docH, double featherRadius) {
        if (docW <= 0 || docH <= 0) {
            throw new IllegalArgumentException(
                    "Document dimensions must be positive: " + docW + "x" + docH);
        }
        if ((long) docW * docH > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "Document size exceeds array capacity: " + docW + "x" + docH);
        }
        if (!Double.isFinite(featherRadius) || featherRadius < 0.0) {
            throw new IllegalArgumentException(
                    "Feather radius must be finite and >= 0: " + featherRadius);
        }
    }
}
