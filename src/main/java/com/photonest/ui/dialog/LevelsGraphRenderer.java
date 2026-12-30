package com.photonest.ui.dialog;

import com.photonest.engine.Histogram;
import com.photonest.filter.adjust.LevelsFilter;
import com.photonest.filter.adjust.LevelsParams.ChannelLevels;
import com.photonest.filter.adjust.LevelsParams.CurveChannel;
import com.photonest.ui.panel.HistogramRenderer;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;

/**
 * Stateless graph rendering and coordinate conversion helpers for {@link LevelsDialog}'s input
 * histogram and output ramp canvases.
 */
final class LevelsGraphRenderer {

    static final double GRAPH_WIDTH = 304.0;
    static final double HISTOGRAM_HEIGHT = 132.0;
    static final double RAMP_HEIGHT = 32.0;
    private static final double MARKER_TRACK_HEIGHT = 18.0;
    private static final double RAMP_BAR_HEIGHT = 14.0;
    private static final double PAD_X = 8.0;

    private static final Color PLOT_BG = Color.web("#181b20");
    private static final Color LUT_GUIDE_COLOR = Color.rgb(255, 255, 255, 0.35);

    private LevelsGraphRenderer() {}

    static void drawHistogramCanvas(
            Canvas canvas,
            Histogram sourceHistogram,
            CurveChannel channel,
            ChannelLevels levels) {
        GraphicsContext gc = canvas.getGraphicsContext2D();
        double w = canvas.getWidth();
        double h = canvas.getHeight();
        double plotBottom = h - MARKER_TRACK_HEIGHT;

        gc.setFill(PLOT_BG);
        gc.fillRect(0, 0, w, h);

        HistogramRenderer.drawHistogram(
                gc,
                w,
                plotBottom,
                PAD_X,
                6.0,
                2.0,
                sourceHistogram,
                HistogramRenderer.fromCurveChannel(channel),
                true,
                false);

        int[] lut = LevelsFilter.buildChannelLut(levels);
        double plotH = plotBottom - 8.0;
        gc.setStroke(LUT_GUIDE_COLOR);
        gc.setLineWidth(1.1);
        gc.beginPath();
        for (int i = 0; i < 256; i++) {
            double x = valueToX(i);
            double y = (plotBottom - 2.0) - (lut[i] / 255.0) * plotH;
            if (i == 0) {
                gc.moveTo(x, y);
            } else {
                gc.lineTo(x, y);
            }
        }
        gc.stroke();

        double xB = valueToX(levels.inBlack());
        double xG = valueToX(gammaValuePosition(levels));
        double xW = valueToX(levels.inWhite());

        gc.setStroke(Color.rgb(255, 255, 255, 0.16));
        gc.setLineWidth(1.0);
        gc.strokeLine(xB, 4.0, xB, plotBottom);
        gc.strokeLine(xG, 4.0, xG, plotBottom);
        gc.strokeLine(xW, 4.0, xW, plotBottom);

        gc.setFill(Color.web("#252930"));
        gc.fillRect(0, plotBottom, w, MARKER_TRACK_HEIGHT);
        drawTriangleMarker(gc, xB, plotBottom + 2.0, Color.web("#111317"), Color.web("#d1d5db"));
        drawTriangleMarker(gc, xG, plotBottom + 2.0, Color.web("#7b8494"), Color.web("#e5e7eb"));
        drawTriangleMarker(gc, xW, plotBottom + 2.0, Color.web("#f9fafb"), Color.web("#374151"));
    }

    static void drawOutputRampCanvas(Canvas canvas, CurveChannel channel, ChannelLevels levels) {
        GraphicsContext gc = canvas.getGraphicsContext2D();
        double w = canvas.getWidth();
        double h = canvas.getHeight();
        gc.setFill(PLOT_BG);
        gc.fillRect(0, 0, w, h);

        double rampW = w - 2.0 * PAD_X;
        Color endColor = switch (channel) {
            case RGB -> Color.WHITE;
            case RED -> Color.web("#ef4444");
            case GREEN -> Color.web("#22c55e");
            case BLUE -> Color.web("#3b82f6");
        };
        LinearGradient grad = new LinearGradient(
                PAD_X, 0, PAD_X + rampW, 0, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.BLACK), new Stop(1.0, endColor));
        gc.setFill(grad);
        gc.fillRect(PAD_X, 2.0, rampW, RAMP_BAR_HEIGHT);
        gc.setStroke(Color.rgb(255, 255, 255, 0.25));
        gc.setLineWidth(1.0);
        gc.strokeRect(PAD_X + 0.5, 2.5, rampW - 1.0, RAMP_BAR_HEIGHT - 1.0);

        double trackY = RAMP_BAR_HEIGHT + 4.0;
        drawTriangleMarker(gc, valueToX(levels.outBlack()), trackY, Color.web("#111317"), Color.web("#d1d5db"));
        drawTriangleMarker(gc, valueToX(levels.outWhite()), trackY, Color.web("#f9fafb"), Color.web("#374151"));
    }

    static double gammaValuePosition(ChannelLevels ch) {
        return ch.inBlack() + Math.pow(0.5, ch.gamma()) * (ch.inWhite() - ch.inBlack());
    }

    static double valueToX(double value) {
        double plotW = GRAPH_WIDTH - 2.0 * PAD_X;
        return PAD_X + (Math.clamp(value, 0.0, 255.0) / 255.0) * plotW;
    }

    static double xToValue(double x) {
        double plotW = GRAPH_WIDTH - 2.0 * PAD_X;
        return Math.clamp((x - PAD_X) / plotW, 0.0, 1.0) * 255.0;
    }

    static int hitTestInputHandle(double mx, ChannelLevels ch) {
        double dB = Math.abs(mx - valueToX(ch.inBlack()));
        double dG = Math.abs(mx - valueToX(gammaValuePosition(ch)));
        double dW = Math.abs(mx - valueToX(ch.inWhite()));
        if (dB <= dG && dB <= dW) {
            return 0;
        }
        return dW <= dG ? 2 : 1;
    }

    static boolean hitTestOutputIsBlack(double mx, ChannelLevels ch) {
        double dB = Math.abs(mx - valueToX(ch.outBlack()));
        double dW = Math.abs(mx - valueToX(ch.outWhite()));
        return dB <= dW;
    }

    private static void drawTriangleMarker(
            GraphicsContext gc, double cx, double topY, Color fill, Color stroke) {
        double[] xs = {cx, cx - 5.5, cx + 5.5};
        double[] ys = {topY, topY + 11.0, topY + 11.0};
        gc.setFill(fill);
        gc.fillPolygon(xs, ys, 3);
        gc.setStroke(stroke);
        gc.setLineWidth(1.0);
        gc.strokePolygon(xs, ys, 3);
    }
}
