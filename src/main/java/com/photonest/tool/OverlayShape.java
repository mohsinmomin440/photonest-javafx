package com.photonest.tool;

import java.util.List;
import java.util.Objects;

/**
 * Plain geometric overlay shapes in document coordinates, rendered by the UI overlay canvas.
 */
public sealed interface OverlayShape
        permits OverlayShape.Line,
                OverlayShape.Rectangle,
                OverlayShape.Ellipse,
                OverlayShape.Polyline,
                OverlayShape.Handle {

    enum Style {
        PRIMARY,
        SELECTION,
        GUIDE,
        CURSOR
    }

    record Point(double x, double y) {}

    record Line(double x1, double y1, double x2, double y2, Style style) implements OverlayShape {
        public Line {
            style = Objects.requireNonNullElse(style, Style.PRIMARY);
        }
    }

    record Rectangle(double x, double y, double width, double height, Style style) implements OverlayShape {
        public Rectangle {
            style = Objects.requireNonNullElse(style, Style.PRIMARY);
        }
    }

    record Ellipse(double cx, double cy, double rx, double ry, Style style) implements OverlayShape {
        public Ellipse {
            style = Objects.requireNonNullElse(style, Style.PRIMARY);
        }
    }

    record Polyline(List<Point> points, boolean closed, Style style) implements OverlayShape {
        public Polyline {
            points = List.copyOf(Objects.requireNonNull(points, "points"));
            style = Objects.requireNonNullElse(style, Style.PRIMARY);
        }
    }

    record Handle(double x, double y, double radius, Kind kind) implements OverlayShape {
        public enum Kind {
            SQUARE,
            CIRCLE,
            CROSSHAIR
        }

        public Handle {
            kind = Objects.requireNonNullElse(kind, Kind.SQUARE);
        }
    }
}
