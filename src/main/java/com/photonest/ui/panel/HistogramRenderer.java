package com.photonest.ui.panel;

import com.photonest.engine.Histogram;
import com.photonest.filter.adjust.LevelsParams;
import java.util.Objects;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;

/**
 * Shared anti-aliased {@link Histogram} plotting helper used by {@link HistogramPanel},
 * {@link com.photonest.ui.dialog.LevelsDialog}, and {@link com.photonest.ui.dialog.CurvesDialog}.
 */
public final class HistogramRenderer {

    public enum DisplayMode {
        RGB("RGB"),
        LUMINANCE("Luminance"),
        RED("Red"),
        GREEN("Green"),
        BLUE("Blue");

        private final String displayName;

        DisplayMode(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    private static final Color RED_STROKE = Color.web("#ef4444");
    private static final Color GREEN_STROKE = Color.web("#22c55e");
    private static final Color BLUE_STROKE = Color.web("#3b82f6");
    private static final Color DARK_LUM_STROKE = Color.web("#d4d8df");
    private static final Color LIGHT_LUM_STROKE = Color.web("#374151");
    private static final Color DARK_GRID = Color.rgb(255, 255, 255, 0.08);
    private static final Color LIGHT_GRID = Color.rgb(0, 0, 0, 0.09);

    private HistogramRenderer() {}

    public static DisplayMode fromCurveChannel(LevelsParams.CurveChannel channel) {
        Objects.requireNonNull(channel, "channel");
        return switch (channel) {
            case RGB -> DisplayMode.RGB;
            case RED -> DisplayMode.RED;
            case GREEN -> DisplayMode.GREEN;
            case BLUE -> DisplayMode.BLUE;
        };
    }

    public static void drawHistogram(
            GraphicsContext gc,
            double width,
            double height,
            double paddingX,
            double paddingTop,
            double paddingBottom,
            Histogram histogram,
            DisplayMode mode,
            boolean darkSurface,
            boolean mutedBackground) {
        Objects.requireNonNull(gc, "gc");
        Objects.requireNonNull(mode, "mode");
        double plotW = Math.max(1.0, width - 2.0 * paddingX);
        double plotH = Math.max(1.0, height - paddingTop - paddingBottom);
        double baseY = height - paddingBottom;

        if (!mutedBackground) {
            gc.setStroke(darkSurface ? DARK_GRID : LIGHT_GRID);
            gc.setLineWidth(1.0);
            for (int q = 1; q <= 3; q++) {
                double gx = Math.floor(paddingX + (q * 0.25) * plotW) + 0.5;
                gc.strokeLine(gx, paddingTop, gx, baseY);
            }
        }

        if (histogram == null || histogram.pixelCount() <= 0) {
            return;
        }

        double fillAlpha = mutedBackground ? 0.22 : 0.30;
        double strokeAlpha = mutedBackground ? 0.48 : 0.92;
        double lineWidth = mutedBackground ? 1.0 : 1.3;

        switch (mode) {
            case RGB -> {
                int peak = Math.max(1, histogram.maxRgbCount());
                plotChannel(gc, paddingX, baseY, plotW, plotH, histogram.red(), peak, RED_STROKE, fillAlpha, strokeAlpha, lineWidth);
                plotChannel(gc, paddingX, baseY, plotW, plotH, histogram.green(), peak, GREEN_STROKE, fillAlpha, strokeAlpha, lineWidth);
                plotChannel(gc, paddingX, baseY, plotW, plotH, histogram.blue(), peak, BLUE_STROKE, fillAlpha, strokeAlpha, lineWidth);
            }
            case LUMINANCE -> {
                int[] bins = histogram.luminance();
                int peak = Math.max(1, histogram.maxLuminanceCount());
                Color stroke = darkSurface ? DARK_LUM_STROKE : LIGHT_LUM_STROKE;
                plotChannel(gc, paddingX, baseY, plotW, plotH, bins, peak, stroke, fillAlpha + 0.06, strokeAlpha, lineWidth);
            }
            case RED -> {
                int[] bins = histogram.red();
                plotChannel(gc, paddingX, baseY, plotW, plotH, bins, Math.max(1, maxBin(bins)), RED_STROKE, fillAlpha + 0.05, strokeAlpha, lineWidth);
            }
            case GREEN -> {
                int[] bins = histogram.green();
                plotChannel(gc, paddingX, baseY, plotW, plotH, bins, Math.max(1, maxBin(bins)), GREEN_STROKE, fillAlpha + 0.05, strokeAlpha, lineWidth);
            }
            case BLUE -> {
                int[] bins = histogram.blue();
                plotChannel(gc, paddingX, baseY, plotW, plotH, bins, Math.max(1, maxBin(bins)), BLUE_STROKE, fillAlpha + 0.05, strokeAlpha, lineWidth);
            }
        }
    }

    public static int computeMeanLuminance(Histogram histogram) {
        if (histogram == null || histogram.pixelCount() <= 0) {
            return -1;
        }
        int[] lum = histogram.luminance();
        long weightedSum = 0L;
        for (int i = 0; i < lum.length; i++) {
            weightedSum += (long) i * lum[i];
        }
        return Math.clamp(Math.round((double) weightedSum / histogram.pixelCount()), 0, 255);
    }

    public static Color channelAccentColor(LevelsParams.CurveChannel channel, boolean darkSurface) {
        return switch (channel) {
            case RGB -> darkSurface ? Color.web("#e6edf3") : Color.web("#1f2328");
            case RED -> RED_STROKE;
            case GREEN -> GREEN_STROKE;
            case BLUE -> BLUE_STROKE;
        };
    }

    private static void plotChannel(
            GraphicsContext gc,
            double padX,
            double baseY,
            double plotW,
            double plotH,
            int[] bins,
            int peak,
            Color baseColor,
            double fillAlpha,
            double strokeAlpha,
            double lineWidth) {
        double usableH = Math.max(1.0, plotH - 2.0);
        Color fill = Color.color(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), fillAlpha);
        Color stroke = Color.color(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), strokeAlpha);

        gc.setFill(fill);
        gc.beginPath();
        gc.moveTo(padX, baseY);
        for (int i = 0; i < Histogram.BINS; i++) {
            double x = padX + (i / 255.0) * plotW;
            double y = baseY - (bins[i] / (double) peak) * usableH;
            gc.lineTo(x, y);
        }
        gc.lineTo(padX + plotW, baseY);
        gc.closePath();
        gc.fill();

        gc.setStroke(stroke);
        gc.setLineWidth(lineWidth);
        gc.beginPath();
        for (int i = 0; i < Histogram.BINS; i++) {
            double x = padX + (i / 255.0) * plotW;
            double y = baseY - (bins[i] / (double) peak) * usableH;
            if (i == 0) {
                gc.moveTo(x, y);
            } else {
                gc.lineTo(x, y);
            }
        }
        gc.stroke();
    }

    private static int maxBin(int[] bins) {
        int max = 0;
        for (int v : bins) {
            if (v > max) {
                max = v;
            }
        }
        return max;
    }
}
