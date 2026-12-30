package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.history.History;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Interactive dodge, burn, and blur retouching tool ({@code id = "tone"}, PRD {@code T08},
 * Algorithm 11). Accumulates dab coverage per stroke so repeated passes over the same spot
 * respect stroke strength without exceeding it, and blurs in premultiplied space.
 */
public final class ToneTool implements Tool {

    public static final String ID = "tone";

    private enum State {
        IDLE,
        PAINTING
    }

    private final Phase6ToolSupport.TilePatchBuffer buffer = new Phase6ToolSupport.TilePatchBuffer();

    private State state = State.IDLE;
    private Document startedDoc;
    private UUID startedLayerId;
    private History startedHistory;
    private ToolOptions.ToneMode toneMode;
    private double strength;
    private double radius;
    private double spacing;
    private double hardness;
    private double flow;
    private Selection selection;
    private double lastX;
    private double lastY;
    private double carryDistance;

    private boolean hasHover;
    private double hoverX;
    private double hoverY;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void onPress(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        updateHover(e);
        if (e.button() != ToolEvent.Button.PRIMARY || state == State.PAINTING) {
            return;
        }
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }
        RasterLayer layer = StrokeEngine.validatePaintTarget(
                c,
                "Cannot retouch a non-raster layer.",
                "Cannot retouch a hidden layer.",
                "Cannot retouch a locked layer.");
        if (layer == null) {
            return;
        }

        Document doc = c.document();
        ToolOptions opts = c.options() != null ? c.options() : new ToolOptions();
        startedDoc = doc;
        startedLayerId = layer.id();
        startedHistory = c.history();
        toneMode = opts.toneMode();
        strength = opts.retouchStrength();
        double diameter = opts.brushSize();
        radius = Math.max(0.5, diameter / 2.0);
        spacing = Math.max(1.0, 0.15 * diameter);
        hardness = opts.brushHardness();
        flow = opts.brushFlow();
        selection = doc.selection();
        lastX = e.x();
        lastY = e.y();
        carryDistance = 0.0;

        buffer.begin(doc, layer);
        state = State.PAINTING;

        Rect dirty = stampDab(e.x(), e.y());
        if (!dirty.isEmpty()) {
            buffer.expandDirty(dirty);
            doc.notifyChanged(dirty, Document.ChangeKind.PIXELS);
        }
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        updateHover(e);
        if (state != State.PAINTING) {
            return;
        }
        if (c.document() != startedDoc
                || !Phase6ToolSupport.isRasterTargetValid(startedDoc, startedLayerId)) {
            cancel(c);
            return;
        }
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }
        double dx = e.x() - lastX;
        double dy = e.y() - lastY;
        double segLen = Math.hypot(dx, dy);
        if (segLen == 0.0) {
            return;
        }

        Rect segmentDirty = Rect.EMPTY;
        double traveled = 0.0;
        double step = Math.max(0.0, spacing - carryDistance);
        boolean stamped = false;
        while (traveled + step <= segLen) {
            traveled += step;
            double t = traveled / segLen;
            Rect dabDirty = stampDab(lastX + dx * t, lastY + dy * t);
            if (!dabDirty.isEmpty()) {
                segmentDirty = segmentDirty.union(dabDirty);
            }
            stamped = true;
            step = spacing;
        }
        carryDistance = Math.clamp(stamped ? (segLen - traveled) : (carryDistance + segLen), 0.0, spacing);
        lastX = e.x();
        lastY = e.y();

        if (!segmentDirty.isEmpty()) {
            buffer.expandDirty(segmentDirty);
            startedDoc.notifyChanged(segmentDirty, Document.ChangeKind.PIXELS);
        }
    }

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        updateHover(e);
        if (state != State.PAINTING) {
            return;
        }
        if (e.button() != ToolEvent.Button.PRIMARY && e.button() != ToolEvent.Button.NONE) {
            return;
        }
        if (c.document() != startedDoc
                || !Phase6ToolSupport.isRasterTargetValid(startedDoc, startedLayerId)) {
            cancel(c);
            return;
        }
        History history = c.history() != null ? c.history() : startedHistory;
        String label = switch (toneMode) {
            case DODGE -> "Dodge";
            case BURN -> "Burn";
            case BLUR -> "Blur";
        };
        buffer.finish(history, label);
        resetSession();
    }

    @Override
    public void onMove(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        updateHover(e);
    }

    @Override
    public void onKey(ToolKey key, ToolContext c) {
        if (key != null && key.code() == ToolKey.Code.ESCAPE && state != State.IDLE) {
            cancel(c);
        }
    }

    @Override
    public void cancel(ToolContext c) {
        if (state == State.PAINTING) {
            buffer.cancel();
        }
        resetSession();
    }

    @Override
    public List<OverlayShape> overlay(ToolContext c) {
        if (!hasHover || c == null || c.options() == null) {
            return List.of();
        }
        double r = Math.max(0.5, c.options().brushSize() / 2.0);
        return List.of(new OverlayShape.Ellipse(hoverX, hoverY, r, r, OverlayShape.Style.CURSOR));
    }

    private Rect stampDab(double cx, double cy) {
        if (strength <= 0.0 || flow <= 0.0) {
            return Rect.EMPTY;
        }
        Rect clip = startedDoc.bounds();
        if (selection != null) {
            clip = clip.intersect(selection.bounds());
        }
        if (clip.isEmpty()) {
            return Rect.EMPTY;
        }

        double outerRadius = hardness >= 1.0 - 1e-6 ? radius + 0.5 : radius;
        double outerRadiusSq = outerRadius * outerRadius;
        int minX = Math.max(clip.x(), (int) Math.floor(cx - outerRadius - 0.5));
        int minY = Math.max(clip.y(), (int) Math.floor(cy - outerRadius - 0.5));
        int maxX = Math.min(clip.right(), (int) Math.ceil(cx + outerRadius - 0.5));
        int maxY = Math.min(clip.bottom(), (int) Math.ceil(cy + outerRadius - 0.5));
        if (minX >= maxX || minY >= maxY) {
            return Rect.EMPTY;
        }

        RasterLayer layer = buffer.layer();
        Rect layerBounds = layer.bounds();
        if (minX < layerBounds.x()
                || minY < layerBounds.y()
                || maxX > layerBounds.right()
                || maxY > layerBounds.bottom()) {
            buffer.ensureEnlargedToDocUnion();
        }

        int[] layerData = layer.pixels().data();
        int layerW = layer.pixels().width();
        int offX = layer.offsetX();
        int offY = layer.offsetY();

        int dirtyMinX = Integer.MAX_VALUE;
        int dirtyMinY = Integer.MAX_VALUE;
        int dirtyMaxX = Integer.MIN_VALUE;
        int dirtyMaxY = Integer.MIN_VALUE;

        for (int py = minY; py < maxY; py++) {
            double dy = (py + 0.5) - cy;
            double dySq = dy * dy;
            int tileY = py >> Phase6ToolSupport.TILE_SHIFT;
            int localY = py & Phase6ToolSupport.TILE_MASK;
            int layerRow = (py - offY) * layerW;

            for (int px = minX; px < maxX; px++) {
                double dx = (px + 0.5) - cx;
                double distSq = dx * dx + dySq;
                if (distSq > outerRadiusSq) {
                    continue;
                }
                int selCov = selection == null ? 255 : selection.coverage(px, py);
                if (selCov == 0) {
                    continue;
                }
                double a = Phase6ToolSupport.computeDabAlpha(Math.sqrt(distSq), radius, hardness);
                if (a <= 0.0) {
                    continue;
                }

                int tileX = px >> Phase6ToolSupport.TILE_SHIFT;
                int localX = px & Phase6ToolSupport.TILE_MASK;
                Phase6ToolSupport.Tile tile = buffer.getOrCreateTile(tileX, tileY);
                int tileIdx = (localY << Phase6ToolSupport.TILE_SHIFT) + localX;
                float prevCov = tile.coverage[tileIdx];
                float newCov = (float) Math.clamp(prevCov + (1.0 - prevCov) * a * flow, 0.0, 1.0);
                if (newCov <= prevCov) {
                    continue;
                }
                tile.coverage[tileIdx] = newCov;

                int orig = tile.origPixels[tileIdx];
                double w = Math.clamp(newCov * strength * (selCov / 255.0), 0.0, 1.0);
                int out = applyTone(px, py, orig, w);
                int layerIdx = layerRow + (px - offX);
                if (layerData[layerIdx] != out) {
                    layerData[layerIdx] = out;
                    if (px < dirtyMinX) dirtyMinX = px;
                    if (px > dirtyMaxX) dirtyMaxX = px;
                    if (py < dirtyMinY) dirtyMinY = py;
                    if (py > dirtyMaxY) dirtyMaxY = py;
                }
            }
        }
        return dirtyMaxX < dirtyMinX
                ? Rect.EMPTY
                : new Rect(dirtyMinX, dirtyMinY, dirtyMaxX - dirtyMinX + 1, dirtyMaxY - dirtyMinY + 1);
    }

    private int applyTone(int docX, int docY, int orig, double w) {
        if (w <= 0.0) {
            return orig;
        }
        if (toneMode == ToolOptions.ToneMode.BLUR) {
            return applyPremulBlur(docX, docY, orig, w);
        }
        int origA = (orig >>> 24) & 0xFF;
        if (origA == 0) {
            return 0;
        }
        double r = ((orig >>> 16) & 0xFF) / 255.0;
        double g = ((orig >>> 8) & 0xFF) / 255.0;
        double b = (orig & 0xFF) / 255.0;
        if (toneMode == ToolOptions.ToneMode.DODGE) {
            r = r + (1.0 - r) * w;
            g = g + (1.0 - g) * w;
            b = b + (1.0 - b) * w;
        } else {
            double scale = 1.0 - w;
            r *= scale;
            g *= scale;
            b *= scale;
        }
        int outR = Math.clamp(Math.round(r * 255.0), 0, 255);
        int outG = Math.clamp(Math.round(g * 255.0), 0, 255);
        int outB = Math.clamp(Math.round(b * 255.0), 0, 255);
        return (origA << 24) | (outR << 16) | (outG << 8) | outB;
    }

    private int applyPremulBlur(int docX, int docY, int orig, double w) {
        int docW = startedDoc.width();
        int docH = startedDoc.height();
        double sumPa = 0.0;
        double sumPr = 0.0;
        double sumPg = 0.0;
        double sumPb = 0.0;
        for (int ky = -1; ky <= 1; ky++) {
            int sy = Math.clamp(docY + ky, 0, docH - 1);
            int wy = ky == 0 ? 2 : 1;
            for (int kx = -1; kx <= 1; kx++) {
                int sx = Math.clamp(docX + kx, 0, docW - 1);
                int weight = wy * (kx == 0 ? 2 : 1);
                int p = buffer.getOrigPixel(sx, sy);
                double a = ((p >>> 24) & 0xFF) / 255.0;
                sumPa += weight * a;
                if (a > 0.0) {
                    sumPr += weight * (((p >>> 16) & 0xFF) / 255.0) * a;
                    sumPg += weight * (((p >>> 8) & 0xFF) / 255.0) * a;
                    sumPb += weight * ((p & 0xFF) / 255.0) * a;
                }
            }
        }
        double blurPa = sumPa / 16.0;
        double blurPr = sumPr / 16.0;
        double blurPg = sumPg / 16.0;
        double blurPb = sumPb / 16.0;

        double origA = ((orig >>> 24) & 0xFF) / 255.0;
        double origPr = (((orig >>> 16) & 0xFF) / 255.0) * origA;
        double origPg = (((orig >>> 8) & 0xFF) / 255.0) * origA;
        double origPb = ((orig & 0xFF) / 255.0) * origA;

        double outPa = origA + (blurPa - origA) * w;
        if (outPa <= 0.0) {
            return 0;
        }
        double outPr = origPr + (blurPr - origPr) * w;
        double outPg = origPg + (blurPg - origPg) * w;
        double outPb = origPb + (blurPb - origPb) * w;

        int a = Math.clamp(Math.round(outPa * 255.0), 0, 255);
        int r = Math.clamp(Math.round((outPr / outPa) * 255.0), 0, 255);
        int g = Math.clamp(Math.round((outPg / outPa) * 255.0), 0, 255);
        int b = Math.clamp(Math.round((outPb / outPa) * 255.0), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private void updateHover(ToolEvent e) {
        if (Double.isFinite(e.x()) && Double.isFinite(e.y())) {
            hoverX = e.x();
            hoverY = e.y();
            hasHover = true;
        }
    }

    private void resetSession() {
        state = State.IDLE;
        startedDoc = null;
        startedLayerId = null;
        startedHistory = null;
        selection = null;
    }
}
