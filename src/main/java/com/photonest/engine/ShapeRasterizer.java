package com.photonest.engine;

import com.photonest.core.DocumentLimits;
import com.photonest.core.PixelImage;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.Objects;

/**
 * Rasterizes anti-aliased vector shapes into tight straight-ARGB {@link PixelImage}s
 * with document-space {@code (offsetX, offsetY)} placement (PRD {@code G02}).
 *
 * <p>Java2D renders onto {@link BufferedImage#TYPE_INT_ARGB_PRE}, and every pixel is
 * unpremultiplied via {@link Premultiply#toStraight(int)} so anti-aliased edges
 * remain in straight ARGB without dark premultiplied halos.
 */
public final class ShapeRasterizer {

    private static final int AA_PAD = 2;

    public enum ShapeType {
        RECTANGLE,
        ROUNDED_RECTANGLE,
        ELLIPSE,
        LINE
    }

    public record RenderedShape(PixelImage pixels, int offsetX, int offsetY) {
        public RenderedShape {
            Objects.requireNonNull(pixels, "pixels");
        }
    }

    private ShapeRasterizer() {}

    /**
     * Rasterizes a shape defined by {@code (x1, y1)} and {@code (x2, y2)} into a tight
     * straight-ARGB {@link PixelImage}. If neither filled nor stroked (or fully transparent),
     * returns a {@code 1x1} transparent image at {@code (floor(minX), floor(minY))}.
     */
    public static RenderedShape rasterize(
            ShapeType type,
            double x1,
            double y1,
            double x2,
            double y2,
            boolean filled,
            int fillArgb,
            boolean stroked,
            int strokeArgb,
            double strokeWidth,
            double cornerRadius) {
        Objects.requireNonNull(type, "type");
        requireFinite(x1, "x1");
        requireFinite(y1, "y1");
        requireFinite(x2, "x2");
        requireFinite(y2, "y2");
        requireFinite(strokeWidth, "strokeWidth");
        requireFinite(cornerRadius, "cornerRadius");

        double clampedStroke = Math.max(0.0, strokeWidth);
        double clampedRadius = Math.max(0.0, cornerRadius);

        double minX = Math.min(x1, x2);
        double minY = Math.min(y1, y2);
        double maxX = Math.max(x1, x2);
        double maxY = Math.max(y1, y2);

        if (type == ShapeType.LINE) {
            return rasterizeLine(x1, y1, x2, y2, minX, minY, maxX, maxY,
                    filled, fillArgb, stroked, strokeArgb, clampedStroke);
        }

        double w = maxX - minX;
        double h = maxY - minY;
        boolean hasFill = filled && ((fillArgb >>> 24) & 0xFF) != 0 && w > 0.0 && h > 0.0;
        boolean hasStroke = stroked && clampedStroke > 0.0 && ((strokeArgb >>> 24) & 0xFF) != 0;

        if (!hasFill && !hasStroke) {
            return new RenderedShape(new PixelImage(1, 1), (int) Math.floor(minX), (int) Math.floor(minY));
        }

        double halfStroke = hasStroke ? clampedStroke * 0.5 : 0.0;
        int offsetX = (int) Math.floor(minX - halfStroke) - AA_PAD;
        int offsetY = (int) Math.floor(minY - halfStroke) - AA_PAD;
        int right = (int) Math.ceil(maxX + halfStroke) + AA_PAD;
        int bottom = (int) Math.ceil(maxY + halfStroke) + AA_PAD;

        int[] dims = clampDimensions(right - offsetX, bottom - offsetY);
        int width = dims[0];
        int height = dims[1];

        Shape shape = switch (type) {
            case RECTANGLE -> new Rectangle2D.Double(minX, minY, w, h);
            case ROUNDED_RECTANGLE -> {
                double arc = Math.min(2.0 * clampedRadius, Math.min(w, h));
                yield new RoundRectangle2D.Double(minX, minY, w, h, arc, arc);
            }
            case ELLIPSE -> new Ellipse2D.Double(minX, minY, w, h);
            case LINE -> throw new AssertionError();
        };

        BufferedImage surface = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = surface.createGraphics();
        try {
            configureHints(g);
            g.translate(-offsetX, -offsetY);
            if (hasFill) {
                g.setColor(new Color(fillArgb, true));
                g.fill(shape);
            }
            if (hasStroke) {
                int join = type == ShapeType.RECTANGLE ? BasicStroke.JOIN_MITER : BasicStroke.JOIN_ROUND;
                int cap = type == ShapeType.RECTANGLE ? BasicStroke.CAP_SQUARE : BasicStroke.CAP_ROUND;
                g.setColor(new Color(strokeArgb, true));
                g.setStroke(new BasicStroke((float) clampedStroke, cap, join));
                g.draw(shape);
            }
        } finally {
            g.dispose();
        }

        return new RenderedShape(TextRasterizer.toStraightPixelImage(surface), offsetX, offsetY);
    }

    private static RenderedShape rasterizeLine(
            double x1,
            double y1,
            double x2,
            double y2,
            double minX,
            double minY,
            double maxX,
            double maxY,
            boolean filled,
            int fillArgb,
            boolean stroked,
            int strokeArgb,
            double clampedStroke) {
        if (!stroked && !filled) {
            return new RenderedShape(new PixelImage(1, 1), (int) Math.floor(minX), (int) Math.floor(minY));
        }
        int effectiveColor = stroked ? strokeArgb : fillArgb;
        double effectiveWidth = stroked ? clampedStroke : (clampedStroke > 0.0 ? clampedStroke : 1.0);
        if (effectiveWidth <= 0.0 || ((effectiveColor >>> 24) & 0xFF) == 0) {
            return new RenderedShape(new PixelImage(1, 1), (int) Math.floor(minX), (int) Math.floor(minY));
        }

        double halfStroke = effectiveWidth * 0.5;
        int offsetX = (int) Math.floor(minX - halfStroke) - AA_PAD;
        int offsetY = (int) Math.floor(minY - halfStroke) - AA_PAD;
        int right = (int) Math.ceil(maxX + halfStroke) + AA_PAD;
        int bottom = (int) Math.ceil(maxY + halfStroke) + AA_PAD;

        int[] dims = clampDimensions(right - offsetX, bottom - offsetY);
        int width = dims[0];
        int height = dims[1];

        BufferedImage surface = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = surface.createGraphics();
        try {
            configureHints(g);
            g.translate(-offsetX, -offsetY);
            g.setColor(new Color(effectiveColor, true));
            g.setStroke(new BasicStroke((float) effectiveWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new Line2D.Double(x1, y1, x2, y2));
        } finally {
            g.dispose();
        }

        return new RenderedShape(TextRasterizer.toStraightPixelImage(surface), offsetX, offsetY);
    }

    private static void configureHints(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
    }

    private static int[] clampDimensions(int rawW, int rawH) {
        int width = Math.clamp(rawW, 1, DocumentLimits.MAX_SIDE);
        int height = Math.clamp(rawH, 1, DocumentLimits.MAX_SIDE);
        if ((long) width * height > DocumentLimits.MAX_PIXELS) {
            height = (int) Math.max(1L, DocumentLimits.MAX_PIXELS / width);
        }
        return new int[] {width, height};
    }

    private static void requireFinite(double value, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite, got " + value);
        }
    }
}
