package com.photonest.filter.adjust;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Immutable parameter set for the Curves adjustment ({@code A03}) using sorted control points in
 * {@code 0..255} per channel (master RGB plus R, G, B).
 */
public record CurvesParams(
        List<ControlPoint> master,
        List<ControlPoint> red,
        List<ControlPoint> green,
        List<ControlPoint> blue) {

    public record ControlPoint(int x, int y) {
        public ControlPoint {
            x = Math.clamp(x, 0, 255);
            y = Math.clamp(y, 0, 255);
        }
    }

    public CurvesParams {
        master = normalizePoints(master);
        red = normalizePoints(red);
        green = normalizePoints(green);
        blue = normalizePoints(blue);
    }

    public static CurvesParams defaults() {
        List<ControlPoint> diag = identityPoints();
        return new CurvesParams(diag, diag, diag, diag);
    }

    public static List<ControlPoint> identityPoints() {
        return List.of(new ControlPoint(0, 0), new ControlPoint(255, 255));
    }

    public List<ControlPoint> channel(LevelsParams.CurveChannel channel) {
        Objects.requireNonNull(channel, "channel");
        return switch (channel) {
            case RGB -> master;
            case RED -> red;
            case GREEN -> green;
            case BLUE -> blue;
        };
    }

    public CurvesParams withChannel(LevelsParams.CurveChannel channel, List<ControlPoint> points) {
        Objects.requireNonNull(channel, "channel");
        return switch (channel) {
            case RGB -> new CurvesParams(points, red, green, blue);
            case RED -> new CurvesParams(master, points, green, blue);
            case GREEN -> new CurvesParams(master, red, points, blue);
            case BLUE -> new CurvesParams(master, red, green, points);
        };
    }

    private static List<ControlPoint> normalizePoints(List<ControlPoint> raw) {
        if (raw == null || raw.isEmpty()) {
            return identityPoints();
        }
        List<ControlPoint> sorted = new ArrayList<>(raw.size());
        for (ControlPoint pt : raw) {
            if (pt != null) {
                sorted.add(pt);
            }
        }
        if (sorted.size() < 2) {
            return identityPoints();
        }
        sorted.sort(Comparator.comparingInt(ControlPoint::x).thenComparingInt(ControlPoint::y));
        // Enforce strictly increasing x so Fritsch-Carlson tangent slopes are well-defined.
        List<ControlPoint> deduped = new ArrayList<>(sorted.size());
        for (ControlPoint pt : sorted) {
            if (!deduped.isEmpty() && deduped.get(deduped.size() - 1).x() == pt.x()) {
                deduped.set(deduped.size() - 1, pt);
            } else {
                deduped.add(pt);
            }
        }
        if (deduped.size() < 2) {
            return identityPoints();
        }
        return List.copyOf(deduped);
    }
}
