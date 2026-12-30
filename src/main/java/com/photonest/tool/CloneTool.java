package com.photonest.tool;

import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.Blend;
import com.photonest.history.History;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Interactive clone stamp tool ({@code id = "clone"}, PRD {@code T06}, Algorithm 10).
 * {@code Alt+click} sets the clone source; painting reads from an immutable stroke-start snapshot
 * so the stroke never copies its own newly painted pixels.
 */
public final class CloneTool implements Tool {

    public static final String ID = "clone";

    private enum State {
        IDLE,
        PAINTING
    }

    private final Phase6ToolSupport.TilePatchBuffer buffer = new Phase6ToolSupport.TilePatchBuffer();

    private State state = State.IDLE;
    private Document sourceDoc;
    private double sourceX;
    private double sourceY;
    private boolean hasSource;
    private boolean alignedOffsetValid;
    private double offsetX;
    private double offsetY;

    private Document startedDoc;
    private UUID startedLayerId;
    private History startedHistory;
    private PixelImage sourceSnapshot;
    private int sourceSnapOffX;
    private int sourceSnapOffY;
    private double radius;
    private double spacing;
    private double hardness;
    private double opacity;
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
        if (e.alt()) {
            Document doc = c.document();
            if (doc == null) {
                c.reportStatus("No open document.");
                return;
            }
            sourceDoc = doc;
            sourceX = e.x();
            sourceY = e.y();
            hasSource = true;
            alignedOffsetValid = false;
            c.reportStatus(String.format(
                    "Clone source set at (%d, %d).", Math.round(sourceX), Math.round(sourceY)));
            return;
        }

        RasterLayer layer = StrokeEngine.validatePaintTarget(
                c,
                "Cannot clone onto a non-raster layer.",
                "Cannot clone onto a hidden layer.",
                "Cannot clone onto a locked layer.");
        if (layer == null) {
            return;
        }
        Document doc = c.document();
        if (!hasSource || sourceDoc != doc) {
            c.reportStatus("Alt+click to set clone source first.");
            return;
        }

        ToolOptions opts = c.options() != null ? c.options() : new ToolOptions();
        if (opts.cloneAligned() && alignedOffsetValid) {
            // Keep existing delta across strokes when aligned mode is active.
        } else {
            offsetX = sourceX - e.x();
            offsetY = sourceY - e.y();
            alignedOffsetValid = true;
        }

        if (opts.sampleAllLayers() && c.compositor() != null) {
            PixelImage comp = new PixelImage(doc.width(), doc.height());
            c.compositor().composite(doc, doc.bounds(), comp);
            sourceSnapshot = comp;
            sourceSnapOffX = 0;
            sourceSnapOffY = 0;
        } else {
            sourceSnapshot = layer.pixels().copy();
            sourceSnapOffX = layer.offsetX();
            sourceSnapOffY = layer.offsetY();
        }

        startedDoc = doc;
        startedLayerId = layer.id();
        startedHistory = c.history();
        selection = doc.selection();
        double diameter = opts.brushSize();
        radius = Math.max(0.5, diameter / 2.0);
        spacing = Math.max(1.0, 0.15 * diameter);
        hardness = opts.brushHardness();
        opacity = opts.brushOpacity();
        flow = opts.brushFlow();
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
        buffer.finish(history, "Clone Stamp");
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
        List<OverlayShape> shapes = new ArrayList<>(2);
        if (hasSource && c != null && c.document() == sourceDoc) {
            shapes.add(new OverlayShape.Handle(
                    sourceX, sourceY, 6.0, OverlayShape.Handle.Kind.CROSSHAIR));
        }
        if (hasHover && c != null && c.options() != null) {
            double r = Math.max(0.5, c.options().brushSize() / 2.0);
            shapes.add(new OverlayShape.Ellipse(hoverX, hoverY, r, r, OverlayShape.Style.CURSOR));
        }
        return shapes;
    }

    private Rect stampDab(double cx, double cy) {
        if (opacity <= 0.0 || flow <= 0.0) {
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
        int[] srcData = sourceSnapshot.data();
        int srcW = sourceSnapshot.width();
        int srcH = sourceSnapshot.height();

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
            int sy = (int) Math.round(py + offsetY) - sourceSnapOffY;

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

                int sx = (int) Math.round(px + offsetX) - sourceSnapOffX;
                int srcArgb = (sx >= 0 && sy >= 0 && sx < srcW && sy < srcH)
                        ? srcData[sy * srcW + sx]
                        : 0;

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
                double strength = newCov * opacity * (selCov / 255.0);
                int out = Blend.blendOver(orig, srcArgb, BlendMode.NORMAL, strength);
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
        sourceSnapshot = null;
        selection = null;
    }
}
