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
 * Interactive smudge tool ({@code id = "smudge"}, PRD {@code T08}, Algorithm 11).
 * Maintains a premultiplied dab-sized colour buffer initialized at stroke start; at each dab
 * along the path mixes {@code out = lerp(pixel, buffer, strength * a)} and refreshes the buffer.
 */
public final class SmudgeTool implements Tool {

    public static final String ID = "smudge";

    private enum State {
        IDLE,
        PAINTING
    }

    private final Phase6ToolSupport.TilePatchBuffer buffer = new Phase6ToolSupport.TilePatchBuffer();

    private State state = State.IDLE;
    private Document startedDoc;
    private UUID startedLayerId;
    private History startedHistory;
    private double strength;
    private double radius;
    private double spacing;
    private double hardness;
    private Selection selection;
    private double lastX;
    private double lastY;
    private double carryDistance;

    private int bufHalf;
    private int bufSize;
    private double[] bufA;
    private double[] bufR;
    private double[] bufG;
    private double[] bufB;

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
                "Cannot smudge a non-raster layer.",
                "Cannot smudge a hidden layer.",
                "Cannot smudge a locked layer.");
        if (layer == null) {
            return;
        }

        Document doc = c.document();
        ToolOptions opts = c.options() != null ? c.options() : new ToolOptions();
        startedDoc = doc;
        startedLayerId = layer.id();
        startedHistory = c.history();
        strength = opts.retouchStrength();
        double diameter = opts.brushSize();
        radius = Math.max(0.5, diameter / 2.0);
        spacing = Math.max(1.0, 0.15 * diameter);
        hardness = opts.brushHardness();
        selection = doc.selection();
        lastX = e.x();
        lastY = e.y();
        carryDistance = 0.0;

        buffer.begin(doc, layer);
        initSmudgeBuffer(layer, e.x(), e.y());
        state = State.PAINTING;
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
        buffer.finish(history, "Smudge");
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

    private void initSmudgeBuffer(RasterLayer layer, double startX, double startY) {
        double outerRadius = hardness >= 1.0 - 1e-6 ? radius + 0.5 : radius;
        bufHalf = (int) Math.ceil(outerRadius) + 1;
        bufSize = bufHalf * 2 + 1;
        int n = bufSize * bufSize;
        bufA = new double[n];
        bufR = new double[n];
        bufG = new double[n];
        bufB = new double[n];

        int cx = (int) Math.round(startX);
        int cy = (int) Math.round(startY);
        for (int by = 0; by < bufSize; by++) {
            int docY = cy + (by - bufHalf);
            int rowBase = by * bufSize;
            for (int bx = 0; bx < bufSize; bx++) {
                int docX = cx + (bx - bufHalf);
                int argb = Phase6ToolSupport.readLayerPixel(layer, docX, docY);
                double a = ((argb >>> 24) & 0xFF) / 255.0;
                int idx = rowBase + bx;
                bufA[idx] = a;
                if (a > 0.0) {
                    bufR[idx] = (((argb >>> 16) & 0xFF) / 255.0) * a;
                    bufG[idx] = (((argb >>> 8) & 0xFF) / 255.0) * a;
                    bufB[idx] = ((argb & 0xFF) / 255.0) * a;
                }
            }
        }
    }

    private Rect stampDab(double cx, double cy) {
        if (strength <= 0.0) {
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
        int icx = (int) Math.round(cx);
        int icy = (int) Math.round(cy);

        int dirtyMinX = Integer.MAX_VALUE;
        int dirtyMinY = Integer.MAX_VALUE;
        int dirtyMaxX = Integer.MIN_VALUE;
        int dirtyMaxY = Integer.MIN_VALUE;

        for (int py = minY; py < maxY; py++) {
            double dy = (py + 0.5) - cy;
            double dySq = dy * dy;
            int by = py - icy + bufHalf;
            if (by < 0 || by >= bufSize) {
                continue;
            }
            int tileY = py >> Phase6ToolSupport.TILE_SHIFT;
            int layerRow = (py - offY) * layerW;
            int bufRow = by * bufSize;

            for (int px = minX; px < maxX; px++) {
                double dx = (px + 0.5) - cx;
                double distSq = dx * dx + dySq;
                if (distSq > outerRadiusSq) {
                    continue;
                }
                int bx = px - icx + bufHalf;
                if (bx < 0 || bx >= bufSize) {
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
                buffer.getOrCreateTile(tileX, tileY);

                int layerIdx = layerRow + (px - offX);
                int curArgb = layerData[layerIdx];
                double curA = ((curArgb >>> 24) & 0xFF) / 255.0;
                double curPr = (((curArgb >>> 16) & 0xFF) / 255.0) * curA;
                double curPg = (((curArgb >>> 8) & 0xFF) / 255.0) * curA;
                double curPb = ((curArgb & 0xFF) / 255.0) * curA;

                int bIdx = bufRow + bx;
                double mix = Math.clamp(strength * a * (selCov / 255.0), 0.0, 1.0);
                double outA = curA + (bufA[bIdx] - curA) * mix;
                double outPr = curPr + (bufR[bIdx] - curPr) * mix;
                double outPg = curPg + (bufG[bIdx] - curPg) * mix;
                double outPb = curPb + (bufB[bIdx] - curPb) * mix;

                bufA[bIdx] = outA;
                bufR[bIdx] = outPr;
                bufG[bIdx] = outPg;
                bufB[bIdx] = outPb;

                int outArgb;
                if (outA <= 0.0) {
                    outArgb = 0;
                } else {
                    int ia = Math.clamp(Math.round(outA * 255.0), 0, 255);
                    int ir = Math.clamp(Math.round((outPr / outA) * 255.0), 0, 255);
                    int ig = Math.clamp(Math.round((outPg / outA) * 255.0), 0, 255);
                    int ib = Math.clamp(Math.round((outPb / outA) * 255.0), 0, 255);
                    outArgb = (ia << 24) | (ir << 16) | (ig << 8) | ib;
                }

                if (layerData[layerIdx] != outArgb) {
                    layerData[layerIdx] = outArgb;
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
        selection = null;
        bufA = null;
        bufR = null;
        bufG = null;
        bufB = null;
    }
}
