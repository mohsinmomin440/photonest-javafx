package com.photonest.ui.canvas;

import java.util.Objects;
import javafx.geometry.Point2D;

/**
 * Pure affine viewport transform mapping between document pixel coordinates and view coordinates:
 * {@code view = doc * zoom + pan}, {@code doc = (view - pan) / zoom}.
 * All coordinate conversions in the UI go through this class.
 */
public final class ViewTransform {

    public static final double DEFAULT_FIT_PADDING = 24.0;

    private double zoom;
    private double panX;
    private double panY;

    public ViewTransform() {
        this(1.0, 0.0, 0.0);
    }

    public ViewTransform(double zoom, double panX, double panY) {
        set(zoom, panX, panY);
    }

    public double zoom() {
        return zoom;
    }

    public double panX() {
        return panX;
    }

    public double panY() {
        return panY;
    }

    public void set(double zoom, double panX, double panY) {
        validatePositiveFinite(zoom, "zoom");
        validateFinite(panX, "panX");
        validateFinite(panY, "panY");
        this.zoom = zoom;
        this.panX = panX;
        this.panY = panY;
    }

    public void setZoom(double zoom) {
        validatePositiveFinite(zoom, "zoom");
        this.zoom = zoom;
    }

    public void setPan(double panX, double panY) {
        validateFinite(panX, "panX");
        validateFinite(panY, "panY");
        this.panX = panX;
        this.panY = panY;
    }

    public void panBy(double deltaViewX, double deltaViewY) {
        validateFinite(deltaViewX, "deltaViewX");
        validateFinite(deltaViewY, "deltaViewY");
        this.panX += deltaViewX;
        this.panY += deltaViewY;
    }

    public double docToViewX(double docX) {
        return docX * zoom + panX;
    }

    public double docToViewY(double docY) {
        return docY * zoom + panY;
    }

    public double viewToDocX(double viewX) {
        return (viewX - panX) / zoom;
    }

    public double viewToDocY(double viewY) {
        return (viewY - panY) / zoom;
    }

    public Point2D docToView(double docX, double docY) {
        return new Point2D(docToViewX(docX), docToViewY(docY));
    }

    public Point2D docToView(Point2D docPoint) {
        Objects.requireNonNull(docPoint, "docPoint");
        return docToView(docPoint.getX(), docPoint.getY());
    }

    public Point2D viewToDoc(double viewX, double viewY) {
        return new Point2D(viewToDocX(viewX), viewToDocY(viewY));
    }

    public Point2D viewToDoc(Point2D viewPoint) {
        Objects.requireNonNull(viewPoint, "viewPoint");
        return viewToDoc(viewPoint.getX(), viewPoint.getY());
    }

    /**
     * Multiplies zoom by {@code factor}, clamped to {@code [minZoom, maxZoom]}, keeping the
     * document point under {@code (viewX, viewY)} stationary in view space.
     */
    public void zoomAt(double viewX, double viewY, double factor, double minZoom, double maxZoom) {
        validatePositiveFinite(factor, "factor");
        zoomToAt(viewX, viewY, zoom * factor, minZoom, maxZoom);
    }

    /**
     * Sets zoom to {@code targetZoom}, clamped to {@code [minZoom, maxZoom]}, keeping the
     * document point under {@code (viewX, viewY)} stationary in view space.
     */
    public void zoomToAt(double viewX, double viewY, double targetZoom, double minZoom, double maxZoom) {
        validateFinite(viewX, "viewX");
        validateFinite(viewY, "viewY");
        validatePositiveFinite(targetZoom, "targetZoom");
        validateZoomRange(minZoom, maxZoom);

        double docX = viewToDocX(viewX);
        double docY = viewToDocY(viewY);
        double newZoom = Math.clamp(targetZoom, minZoom, maxZoom);
        this.zoom = newZoom;
        this.panX = viewX - docX * newZoom;
        this.panY = viewY - docY * newZoom;
    }

    /**
     * Fits and centers the document inside the viewport using {@link #DEFAULT_FIT_PADDING}.
     */
    public void fitToViewport(
            double docWidth,
            double docHeight,
            double viewportWidth,
            double viewportHeight,
            double minZoom,
            double maxZoom) {
        fitToViewport(docWidth, docHeight, viewportWidth, viewportHeight, DEFAULT_FIT_PADDING, minZoom, maxZoom);
    }

    /**
     * Fits and centers the document inside the viewport with {@code padding} pixels around it,
     * clamping zoom to {@code [minZoom, maxZoom]}.
     */
    public void fitToViewport(
            double docWidth,
            double docHeight,
            double viewportWidth,
            double viewportHeight,
            double padding,
            double minZoom,
            double maxZoom) {
        validatePositiveFinite(docWidth, "docWidth");
        validatePositiveFinite(docHeight, "docHeight");
        validateFinite(viewportWidth, "viewportWidth");
        validateFinite(viewportHeight, "viewportHeight");
        validateFinite(padding, "padding");
        if (padding < 0) {
            throw new IllegalArgumentException("padding must be >= 0: " + padding);
        }
        validateZoomRange(minZoom, maxZoom);
        if (viewportWidth <= 0 || viewportHeight <= 0) {
            return;
        }

        double availW = Math.max(1.0, viewportWidth - 2.0 * padding);
        double availH = Math.max(1.0, viewportHeight - 2.0 * padding);
        double fitZoom = Math.min(availW / docWidth, availH / docHeight);
        double newZoom = Math.clamp(fitZoom, minZoom, maxZoom);
        this.zoom = newZoom;
        this.panX = (viewportWidth - docWidth * newZoom) * 0.5;
        this.panY = (viewportHeight - docHeight * newZoom) * 0.5;
    }

    /**
     * Sets zoom to 100% ({@code 1.0}) and centers the document inside the viewport.
     */
    public void actualSize(double docWidth, double docHeight, double viewportWidth, double viewportHeight) {
        validatePositiveFinite(docWidth, "docWidth");
        validatePositiveFinite(docHeight, "docHeight");
        validateFinite(viewportWidth, "viewportWidth");
        validateFinite(viewportHeight, "viewportHeight");

        this.zoom = 1.0;
        this.panX = (viewportWidth - docWidth) * 0.5;
        this.panY = (viewportHeight - docHeight) * 0.5;
    }

    public ViewTransform copy() {
        return new ViewTransform(zoom, panX, panY);
    }

    private static void validateZoomRange(double minZoom, double maxZoom) {
        validatePositiveFinite(minZoom, "minZoom");
        validatePositiveFinite(maxZoom, "maxZoom");
        if (maxZoom < minZoom) {
            throw new IllegalArgumentException("maxZoom (" + maxZoom + ") must be >= minZoom (" + minZoom + ")");
        }
    }

    private static void validatePositiveFinite(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be finite and > 0: " + value);
        }
    }

    private static void validateFinite(double value, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite: " + value);
        }
    }
}
