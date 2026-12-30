package com.photonest.ui.canvas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import javafx.geometry.Point2D;
import org.junit.jupiter.api.Test;

class ViewTransformTest {

    private static final double EPS = 1e-9;

    @Test
    void coordinateConversionsRoundTripAcrossZoomAndPan() {
        ViewTransform vt = new ViewTransform(2.75, -143.5, 89.25);

        double[] sampleX = {-100.0, 0.0, 12.5, 1920.0};
        double[] sampleY = {-40.0, 0.0, 333.25, 1080.0};

        for (double dx : sampleX) {
            for (double dy : sampleY) {
                double vx = vt.docToViewX(dx);
                double vy = vt.docToViewY(dy);
                assertEquals(dx * 2.75 - 143.5, vx, EPS);
                assertEquals(dy * 2.75 + 89.25, vy, EPS);

                assertEquals(dx, vt.viewToDocX(vx), EPS);
                assertEquals(dy, vt.viewToDocY(vy), EPS);

                Point2D viewPt = vt.docToView(new Point2D(dx, dy));
                Point2D roundTrip = vt.viewToDoc(viewPt);
                assertEquals(dx, roundTrip.getX(), EPS);
                assertEquals(dy, roundTrip.getY(), EPS);
            }
        }
    }

    @Test
    void zoomAtKeepsPointerDocumentPointInvariant() {
        ViewTransform vt = new ViewTransform(1.5, 120.0, -45.0);
        double pointerViewX = 480.0;
        double pointerViewY = 310.0;

        Point2D docBefore = vt.viewToDoc(pointerViewX, pointerViewY);

        vt.zoomAt(pointerViewX, pointerViewY, 1.8, 0.05, 32.0);
        assertEquals(2.7, vt.zoom(), EPS);
        Point2D docAfterZoomIn = vt.viewToDoc(pointerViewX, pointerViewY);
        assertEquals(docBefore.getX(), docAfterZoomIn.getX(), 1e-6);
        assertEquals(docBefore.getY(), docAfterZoomIn.getY(), 1e-6);

        vt.zoomAt(pointerViewX, pointerViewY, 0.4, 0.05, 32.0);
        assertEquals(1.08, vt.zoom(), EPS);
        Point2D docAfterZoomOut = vt.viewToDoc(pointerViewX, pointerViewY);
        assertEquals(docBefore.getX(), docAfterZoomOut.getX(), 1e-6);
        assertEquals(docBefore.getY(), docAfterZoomOut.getY(), 1e-6);
    }

    @Test
    void zoomAtClampsWithoutPanDriftAtBounds() {
        ViewTransform vt = new ViewTransform(20.0, -300.0, 150.0);
        Point2D pointerDoc = vt.viewToDoc(500.0, 260.0);

        vt.zoomAt(500.0, 260.0, 4.0, 0.05, 32.0);
        assertEquals(32.0, vt.zoom(), EPS);
        assertEquals(pointerDoc.getX(), vt.viewToDocX(500.0), 1e-6);
        assertEquals(pointerDoc.getY(), vt.viewToDocY(260.0), 1e-6);

        double panXAtMax = vt.panX();
        double panYAtMax = vt.panY();
        vt.zoomAt(500.0, 260.0, 2.0, 0.05, 32.0);
        assertEquals(32.0, vt.zoom(), EPS);
        assertEquals(panXAtMax, vt.panX(), EPS);
        assertEquals(panYAtMax, vt.panY(), EPS);

        vt.zoomToAt(500.0, 260.0, 0.001, 0.05, 32.0);
        assertEquals(0.05, vt.zoom(), EPS);
        assertEquals(pointerDoc.getX(), vt.viewToDocX(500.0), 1e-6);
        assertEquals(pointerDoc.getY(), vt.viewToDocY(260.0), 1e-6);
    }

    @Test
    void fitToViewportCentersAndRespectsPaddingAndLimits() {
        ViewTransform vt = new ViewTransform();

        // Wide landscape doc in 1000x800 viewport with 20px padding -> avail 960x760 -> 960/1920 = 0.5
        vt.fitToViewport(1920, 1080, 1000, 800, 20.0, 0.05, 32.0);
        assertEquals(0.5, vt.zoom(), EPS);
        assertEquals(20.0, vt.panX(), EPS);
        assertEquals((800.0 - 1080.0 * 0.5) * 0.5, vt.panY(), EPS);

        // Tall portrait doc in 1000x800 viewport with 20px padding -> avail 960x760 -> 760/2000 = 0.38
        vt.fitToViewport(800, 2000, 1000, 800, 20.0, 0.05, 32.0);
        assertEquals(0.38, vt.zoom(), EPS);
        assertEquals((1000.0 - 800.0 * 0.38) * 0.5, vt.panX(), EPS);
        assertEquals(20.0, vt.panY(), EPS);

        // Tiny 2x2 image in 800x600 viewport clamps at maxZoom 32.0
        vt.fitToViewport(2, 2, 800, 600, 20.0, 0.05, 32.0);
        assertEquals(32.0, vt.zoom(), EPS);
        assertEquals((800.0 - 64.0) * 0.5, vt.panX(), EPS);
        assertEquals((600.0 - 64.0) * 0.5, vt.panY(), EPS);
    }

    @Test
    void actualSizePanAndValidationBehaveCorrectly() {
        ViewTransform vt = new ViewTransform(4.0, 99.0, -77.0);
        vt.actualSize(400, 200, 1000, 800);
        assertEquals(1.0, vt.zoom(), EPS);
        assertEquals(300.0, vt.panX(), EPS);
        assertEquals(300.0, vt.panY(), EPS);

        vt.panBy(-25.0, 15.0);
        assertEquals(275.0, vt.panX(), EPS);
        assertEquals(315.0, vt.panY(), EPS);

        ViewTransform copy = vt.copy();
        assertNotSame(vt, copy);
        assertEquals(vt.zoom(), copy.zoom(), EPS);
        assertEquals(vt.panX(), copy.panX(), EPS);
        assertEquals(vt.panY(), copy.panY(), EPS);

        assertThrows(IllegalArgumentException.class, () -> new ViewTransform(0.0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ViewTransform(-1.0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ViewTransform(Double.NaN, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> vt.zoomAt(0, 0, -2.0, 0.05, 32.0));
        assertThrows(IllegalArgumentException.class, () -> vt.zoomAt(0, 0, 1.5, 2.0, 1.0));
        assertThrows(IllegalArgumentException.class, () -> vt.fitToViewport(0, 100, 500, 500, 10, 0.05, 32.0));
        assertThrows(IllegalArgumentException.class, () -> vt.fitToViewport(100, 100, 500, 500, -1, 0.05, 32.0));
    }
}
