package com.photonest.filter.adjust;

import com.photonest.core.Adjustment;
import com.photonest.filter.AdjustmentFilter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Tone Curves adjustment (PRD {@code A03}, Algorithm 7) using Fritsch-Carlson monotone cubic spline
 * interpolation across sorted control points per channel. Composes channel then master LUTs as
 * {@code masterLut[channelLut[i]]}. Alpha is preserved unchanged.
 */
public final class CurvesFilter implements AdjustmentFilter<CurvesParams> {

    public static final String ID = "adjust.curves";

    private static final FilterRegistry.ParamCodec<CurvesParams> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(CurvesParams params) {
                    Objects.requireNonNull(params, "params");
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("master", pointsToList(params.master()));
                    map.put("red", pointsToList(params.red()));
                    map.put("green", pointsToList(params.green()));
                    map.put("blue", pointsToList(params.blue()));
                    return Map.copyOf(map);
                }

                @Override
                public CurvesParams fromMap(Map<String, Object> values) {
                    if (values == null || values.isEmpty()) {
                        return CurvesParams.defaults();
                    }
                    return new CurvesParams(
                            pointsFromObj(values.get("master")),
                            pointsFromObj(values.get("red")),
                            pointsFromObj(values.get("green")),
                            pointsFromObj(values.get("blue")));
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Curves";
    }

    @Override
    public CurvesParams defaults() {
        return CurvesParams.defaults();
    }

    public List<ParamSpec> paramSpecs() {
        return List.of();
    }

    public FilterRegistry.ParamCodec<CurvesParams> codec() {
        return CODEC;
    }

    @Override
    public Adjustment createAdjustment(CurvesParams params) {
        Objects.requireNonNull(params, "params");
        List<CurvesParams.ControlPoint> id = CurvesParams.identityPoints();
        if (params.master().equals(id)
                && params.red().equals(id)
                && params.green().equals(id)
                && params.blue().equals(id)) {
            return AdjustSupport.identityAdjustment(ID);
        }

        int[] masterLut = buildCurveLut(params.master());
        boolean masterIdentity = params.master().equals(id);
        int[] rLut = buildComposedLut(masterLut, masterIdentity, params.red(), id);
        int[] gLut = buildComposedLut(masterLut, masterIdentity, params.green(), id);
        int[] bLut = buildComposedLut(masterLut, masterIdentity, params.blue(), id);
        return AdjustSupport.channelLutAdjustment(ID, rLut, gLut, bLut);
    }

    /**
     * Evaluates a Fritsch-Carlson monotone cubic spline through {@code points} into a 256-entry
     * LUT clamped to {@code 0..255}. Two points on the diagonal {@code [(0,0), (255,255)]} produce
     * exact identity {@code lut[i] == i}.
     */
    public static int[] buildCurveLut(List<CurvesParams.ControlPoint> points) {
        List<CurvesParams.ControlPoint> pts = normalize(points);
        int n = pts.size();
        int[] lut = new int[256];

        if (n == 2) {
            CurvesParams.ControlPoint p0 = pts.get(0);
            CurvesParams.ControlPoint p1 = pts.get(1);
            if (p0.x() == 0 && p0.y() == 0 && p1.x() == 255 && p1.y() == 255) {
                for (int i = 0; i < 256; i++) {
                    lut[i] = i;
                }
                return lut;
            }
            double span = p1.x() - p0.x();
            double dy = p1.y() - p0.y();
            for (int i = 0; i < 256; i++) {
                if (i <= p0.x()) {
                    lut[i] = p0.y();
                } else if (i >= p1.x()) {
                    lut[i] = p1.y();
                } else {
                    double t = (i - p0.x()) / span;
                    lut[i] = Math.clamp(Math.round(p0.y() + t * dy), 0, 255);
                }
            }
            return lut;
        }

        double[] xs = new double[n];
        double[] ys = new double[n];
        for (int i = 0; i < n; i++) {
            xs[i] = pts.get(i).x();
            ys[i] = pts.get(i).y();
        }

        double[] dx = new double[n - 1];
        double[] delta = new double[n - 1];
        for (int k = 0; k < n - 1; k++) {
            dx[k] = xs[k + 1] - xs[k];
            delta[k] = (ys[k + 1] - ys[k]) / dx[k];
        }

        double[] m = new double[n];
        m[0] = delta[0];
        m[n - 1] = delta[n - 2];
        for (int k = 1; k < n - 1; k++) {
            if (delta[k - 1] * delta[k] <= 0.0) {
                m[k] = 0.0;
            } else {
                m[k] = 0.5 * (delta[k - 1] + delta[k]);
            }
        }

        // Fritsch-Carlson monotonicity clamp so Hermite segments never overshoot local extrema.
        for (int k = 0; k < n - 1; k++) {
            if (Math.abs(delta[k]) < 1e-12) {
                m[k] = 0.0;
                m[k + 1] = 0.0;
                continue;
            }
            double alpha = m[k] / delta[k];
            double beta = m[k + 1] / delta[k];
            if (alpha < 0.0) {
                alpha = 0.0;
                m[k] = 0.0;
            }
            if (beta < 0.0) {
                beta = 0.0;
                m[k + 1] = 0.0;
            }
            double sumSq = alpha * alpha + beta * beta;
            if (sumSq > 9.0) {
                double tau = 3.0 / Math.sqrt(sumSq);
                m[k] = tau * alpha * delta[k];
                m[k + 1] = tau * beta * delta[k];
            }
        }

        int seg = 0;
        for (int i = 0; i < 256; i++) {
            if (i <= xs[0]) {
                lut[i] = (int) ys[0];
                continue;
            }
            if (i >= xs[n - 1]) {
                lut[i] = (int) ys[n - 1];
                continue;
            }
            while (seg < n - 2 && i >= xs[seg + 1]) {
                seg++;
            }
            double h = dx[seg];
            double t = (i - xs[seg]) / h;
            double t2 = t * t;
            double t3 = t2 * t;
            double h00 = 2.0 * t3 - 3.0 * t2 + 1.0;
            double h10 = t3 - 2.0 * t2 + t;
            double h01 = -2.0 * t3 + 3.0 * t2;
            double h11 = t3 - t2;
            double val = h00 * ys[seg] + h10 * h * m[seg] + h01 * ys[seg + 1] + h11 * h * m[seg + 1];
            lut[i] = Math.clamp(Math.round(val), 0, 255);
        }
        return lut;
    }

    private static int[] buildComposedLut(
            int[] masterLut,
            boolean masterIdentity,
            List<CurvesParams.ControlPoint> channelPoints,
            List<CurvesParams.ControlPoint> identityPoints) {
        if (channelPoints.equals(identityPoints)) {
            return masterLut;
        }
        int[] chLut = buildCurveLut(channelPoints);
        return masterIdentity ? chLut : AdjustSupport.composeLut(masterLut, chLut);
    }

    private static List<CurvesParams.ControlPoint> normalize(List<CurvesParams.ControlPoint> raw) {
        if (raw == null || raw.isEmpty()) {
            return CurvesParams.identityPoints();
        }
        List<CurvesParams.ControlPoint> sorted = new ArrayList<>(raw.size());
        for (CurvesParams.ControlPoint pt : raw) {
            if (pt != null) {
                sorted.add(pt);
            }
        }
        if (sorted.size() < 2) {
            return CurvesParams.identityPoints();
        }
        sorted.sort(
                Comparator.comparingInt(CurvesParams.ControlPoint::x)
                        .thenComparingInt(CurvesParams.ControlPoint::y));
        List<CurvesParams.ControlPoint> deduped = new ArrayList<>(sorted.size());
        for (CurvesParams.ControlPoint pt : sorted) {
            if (!deduped.isEmpty() && deduped.get(deduped.size() - 1).x() == pt.x()) {
                deduped.set(deduped.size() - 1, pt);
            } else {
                deduped.add(pt);
            }
        }
        return deduped.size() < 2 ? CurvesParams.identityPoints() : deduped;
    }

    private static List<Map<String, Integer>> pointsToList(List<CurvesParams.ControlPoint> points) {
        List<Map<String, Integer>> list = new ArrayList<>(points.size());
        for (CurvesParams.ControlPoint pt : points) {
            Map<String, Integer> entry = new LinkedHashMap<>();
            entry.put("x", pt.x());
            entry.put("y", pt.y());
            list.add(Map.copyOf(entry));
        }
        return List.copyOf(list);
    }

    private static List<CurvesParams.ControlPoint> pointsFromObj(Object raw) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException("Expected list of control points, got: " + raw);
        }
        List<CurvesParams.ControlPoint> result = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof CurvesParams.ControlPoint pt) {
                result.add(pt);
            } else if (item instanceof Map<?, ?> map) {
                int x = AdjustSupport.intParam(map, "x", 0);
                int y = AdjustSupport.intParam(map, "y", 0);
                result.add(new CurvesParams.ControlPoint(x, y));
            } else if (item != null) {
                throw new IllegalArgumentException("Expected control point map, got: " + item);
            }
        }
        return result;
    }
}
