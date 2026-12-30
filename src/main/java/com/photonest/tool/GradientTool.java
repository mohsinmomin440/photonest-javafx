package com.photonest.tool;

import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.Blend;
import com.photonest.history.History;
import com.photonest.history.PixelPatchEdit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Interactive gradient fill tool ({@code id = "gradient"}, PRD {@code T05}).
 * Supports linear and radial gradients, FG-to-BG and FG-to-transparent color stops,
 * premultiplied interpolation, 45-degree Shift snapping, selection clipping, and atomic undo.
 */
public final class GradientTool implements Tool {

    public static final String ID = "gradient";

    private enum State {
        IDLE,
        DRAGGING
    }

    private State state = State.IDLE;
    private Document startedDoc;
    private UUID startedLayerId;
    private double startX;
    private double startY;
    private double endX;
    private double endY;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void onPress(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (e.button() != ToolEvent.Button.PRIMARY || state == State.DRAGGING) {
            return;
        }
        RasterLayer layer = StrokeEngine.validatePaintTarget(
                c,
                "Cannot apply gradient to a non-raster layer.",
                "Cannot apply gradient to a hidden layer.",
                "Cannot apply gradient to a locked layer.");
        if (layer == null) {
            return;
        }
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }
        startedDoc = c.document();
        startedLayerId = layer.id();
        startX = e.x();
        startY = e.y();
        endX = startX;
        endY = startY;
        state = State.DRAGGING;
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (state != State.DRAGGING) {
            return;
        }
        if (!Phase6ToolSupport.isRasterTargetValid(c.document(), startedLayerId)
                || c.document() != startedDoc) {
            cancel(c);
            return;
        }
        updateEndPoint(e);
    }

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (state != State.DRAGGING) {
            return;
        }
        if (e.button() != ToolEvent.Button.PRIMARY && e.button() != ToolEvent.Button.NONE) {
            return;
        }
        if (!Phase6ToolSupport.isRasterTargetValid(c.document(), startedLayerId)
                || c.document() != startedDoc) {
            cancel(c);
            return;
        }
        updateEndPoint(e);

        Document doc = startedDoc;
        RasterLayer layer = (RasterLayer) doc.activeLayer().orElse(null);
        double sx = startX;
        double sy = startY;
        double ex = endX;
        double ey = endY;
        resetState();

        if (layer == null) {
            return;
        }
        double dx = ex - sx;
        double dy = ey - sy;
        double len = Math.hypot(dx, dy);
        if (len < 1.0) {
            return;
        }

        ToolOptions opts = c.options() != null ? c.options() : new ToolOptions();
        double opacity = opts.brushOpacity();
        if (opacity <= 0.0) {
            return;
        }

        applyGradient(doc, layer, c.history(), opts, c.foregroundArgb(), c.backgroundArgb(), sx, sy, dx, dy, len, opacity);
    }

    @Override
    public void onKey(ToolKey key, ToolContext c) {
        if (key != null && key.code() == ToolKey.Code.ESCAPE && state != State.IDLE) {
            cancel(c);
        }
    }

    @Override
    public void cancel(ToolContext c) {
        resetState();
    }

    @Override
    public List<OverlayShape> overlay(ToolContext c) {
        if (state != State.DRAGGING) {
            return List.of();
        }
        return List.of(new OverlayShape.Line(startX, startY, endX, endY, OverlayShape.Style.PRIMARY));
    }

    private void updateEndPoint(ToolEvent e) {
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }
        if (e.shift()) {
            double[] snapped = Phase6ToolSupport.snapAngle45(startX, startY, e.x(), e.y());
            endX = snapped[0];
            endY = snapped[1];
        } else {
            endX = e.x();
            endY = e.y();
        }
    }

    private static void applyGradient(
            Document doc,
            RasterLayer layer,
            History history,
            ToolOptions opts,
            int fgArgb,
            int bgArgb,
            double sx,
            double sy,
            double dx,
            double dy,
            double len,
            double opacity) {
        Rect docBounds = doc.bounds();
        Selection sel = doc.selection();
        Rect scanRect = sel == null ? docBounds : sel.bounds().intersect(docBounds);
        if (scanRect.isEmpty()) {
            return;
        }

        int endArgb = opts.gradientColors() == ToolOptions.GradientColors.FG_TO_TRANSPARENT
                ? (fgArgb & 0x00FFFFFF)
                : bgArgb;
        boolean radial = opts.gradientType() == ToolOptions.GradientType.RADIAL;
        double invLenSq = 1.0 / (len * len);

        double a0 = ((fgArgb >>> 24) & 0xFF) / 255.0;
        double pr0 = (((fgArgb >>> 16) & 0xFF) / 255.0) * a0;
        double pg0 = (((fgArgb >>> 8) & 0xFF) / 255.0) * a0;
        double pb0 = ((fgArgb & 0xFF) / 255.0) * a0;

        double a1 = ((endArgb >>> 24) & 0xFF) / 255.0;
        double pr1 = (((endArgb >>> 16) & 0xFF) / 255.0) * a1;
        double pg1 = (((endArgb >>> 8) & 0xFF) / 255.0) * a1;
        double pb1 = ((endArgb & 0xFF) / 255.0) * a1;

        int scanW = scanRect.width();
        int scanH = scanRect.height();
        int[] computed = new int[scanW * scanH];
        Rect layerBounds = layer.bounds();

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        boolean needsEnlargement = false;

        for (int row = 0; row < scanH; row++) {
            int docY = scanRect.y() + row;
            double py = docY + 0.5 - sy;
            int rowBase = row * scanW;
            for (int col = 0; col < scanW; col++) {
                int docX = scanRect.x() + col;
                int orig = Phase6ToolSupport.readLayerPixel(layer, docX, docY);
                int selCov = sel == null ? 255 : sel.coverage(docX, docY);
                if (selCov == 0) {
                    computed[rowBase + col] = orig;
                    continue;
                }
                double px = docX + 0.5 - sx;
                double t = radial
                        ? Math.clamp(Math.hypot(px, py) / len, 0.0, 1.0)
                        : Math.clamp((px * dx + py * dy) * invLenSq, 0.0, 1.0);
                int gradArgb = interpolatePremul(a0, pr0, pg0, pb0, a1, pr1, pg1, pb1, t);
                int out = Blend.blendOver(orig, gradArgb, BlendMode.NORMAL, opacity, selCov);
                computed[rowBase + col] = out;
                if (out != orig) {
                    if (docX < minX) minX = docX;
                    if (docX > maxX) maxX = docX;
                    if (docY < minY) minY = docY;
                    if (docY > maxY) maxY = docY;
                    if (!needsEnlargement && !layerBounds.contains(docX, docY)) {
                        needsEnlargement = true;
                    }
                }
            }
        }

        if (maxX < minX) {
            return;
        }

        Rect changedDocRect = new Rect(minX, minY, maxX - minX + 1, maxY - minY + 1);
        int patchW = changedDocRect.width();
        int patchH = changedDocRect.height();
        PixelImage afterPatch = new PixelImage(patchW, patchH);
        int[] afterData = afterPatch.data();
        for (int row = 0; row < patchH; row++) {
            int srcOffset = (changedDocRect.y() - scanRect.y() + row) * scanW
                    + (changedDocRect.x() - scanRect.x());
            System.arraycopy(computed, srcOffset, afterData, row * patchW, patchW);
        }

        PixelPatchEdit edit;
        if (needsEnlargement) {
            Rect newBounds = docBounds.union(layerBounds);
            Rect newLayerRegion = changedDocRect.translate(-newBounds.x(), -newBounds.y());
            edit = PixelPatchEdit.withLayerEnlargement(
                    "Gradient",
                    layer.id(),
                    layer.offsetX(),
                    layer.offsetY(),
                    layer.pixels(),
                    newBounds.x(),
                    newBounds.y(),
                    newBounds.width(),
                    newBounds.height(),
                    newLayerRegion,
                    afterPatch);
        } else {
            Rect layerRegion = changedDocRect.translate(-layer.offsetX(), -layer.offsetY());
            PixelImage beforePatch = layer.pixels().copyRegion(layerRegion);
            edit = new PixelPatchEdit("Gradient", layer.id(), layerRegion, beforePatch, afterPatch);
        }
        if (history != null) {
            history.execute(edit);
        }
    }

    private static int interpolatePremul(
            double a0,
            double pr0,
            double pg0,
            double pb0,
            double a1,
            double pr1,
            double pg1,
            double pb1,
            double t) {
        double pa = a0 + (a1 - a0) * t;
        if (pa <= 0.0) {
            return 0;
        }
        double pr = pr0 + (pr1 - pr0) * t;
        double pg = pg0 + (pg1 - pg0) * t;
        double pb = pb0 + (pb1 - pb0) * t;
        int a = Math.clamp(Math.round(pa * 255.0), 0, 255);
        int r = Math.clamp(Math.round((pr / pa) * 255.0), 0, 255);
        int g = Math.clamp(Math.round((pg / pa) * 255.0), 0, 255);
        int b = Math.clamp(Math.round((pb / pa) * 255.0), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private void resetState() {
        state = State.IDLE;
        startedDoc = null;
        startedLayerId = null;
    }
}
