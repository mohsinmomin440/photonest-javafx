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
 * Interactive healing brush tool ({@code id = "healing"}, PRD {@code T07}, Algorithm 10).
 * {@code Alt+click} sets the healing source. During drag, paints a live clone preview while
 * recording stroke coverage; on release, solves Poisson/Laplace boundary-value Gauss-Seidel
 * over the touched region so healed texture seamlessly matches surrounding destination brightness.
 */
public final class HealingTool implements Tool {

    public static final String ID = "healing";
    private static final int MAX_SOLVE_TILE = 512;
    private static final int MAX_ITERATIONS = 300;
    private static final double CONVERGENCE_EPS = 0.1;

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
            c.reportStatus(String.format(
                    "Healing source set at (%d, %d).", Math.round(sourceX), Math.round(sourceY)));
            return;
        }

        RasterLayer layer = StrokeEngine.validatePaintTarget(
                c,
                "Cannot heal a non-raster layer.",
                "Cannot heal a hidden layer.",
                "Cannot heal a locked layer.");
        if (layer == null) {
            return;
        }
        Document doc = c.document();
        if (!hasSource || sourceDoc != doc) {
            c.reportStatus("Alt+click to set healing source first.");
            return;
        }

        ToolOptions opts = c.options() != null ? c.options() : new ToolOptions();
        offsetX = sourceX - e.x();
        offsetY = sourceY - e.y();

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

        Rect solvedDirty = solvePoissonHealing();
        if (!solvedDirty.isEmpty()) {
            buffer.expandDirty(solvedDirty);
            startedDoc.notifyChanged(solvedDirty, Document.ChangeKind.PIXELS);
        }

        History history = c.history() != null ? c.history() : startedHistory;
        buffer.finish(history, "Healing Brush");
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

                int srcArgb = sampleSourceClamped(px, py);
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

    private Rect solvePoissonHealing() {
        Rect covBounds = computeCoveredBounds();
        if (covBounds.isEmpty()) {
            return Rect.EMPTY;
        }
        Rect dirty = Rect.EMPTY;
        int innerTile = MAX_SOLVE_TILE - 2;
        for (int ty = covBounds.y(); ty < covBounds.bottom(); ty += innerTile) {
            int th = Math.min(innerTile, covBounds.bottom() - ty);
            for (int tx = covBounds.x(); tx < covBounds.right(); tx += innerTile) {
                int tw = Math.min(innerTile, covBounds.right() - tx);
                Rect solved = solveRegion(tx - 1, ty - 1, tw + 2, th + 2);
                dirty = dirty.union(solved);
            }
        }
        return dirty;
    }

    private Rect solveRegion(int rx, int ry, int rw, int rh) {
        int n = rw * rh;
        double[] hR = new double[n];
        double[] hG = new double[n];
        double[] hB = new double[n];
        boolean[] inside = new boolean[n];
        float[] cov = new float[n];
        int[] srcPixels = new int[n];
        int[] origPixels = new int[n];

        for (int y = 0; y < rh; y++) {
            int docY = ry + y;
            int rowBase = y * rw;
            for (int x = 0; x < rw; x++) {
                int docX = rx + x;
                int idx = rowBase + x;
                int src = sampleSourceClamped(docX, docY);
                int orig = readOrigClamped(docX, docY);
                srcPixels[idx] = src;
                origPixels[idx] = orig;

                float c = getCoverage(docX, docY);
                cov[idx] = c;

                boolean border = (x == 0 || y == 0 || x == rw - 1 || y == rh - 1);
                boolean inSel = selection == null || selection.coverage(docX, docY) > 0;
                if (!border && c > 0.0f && inSel && startedDoc.bounds().contains(docX, docY)) {
                    inside[idx] = true;
                } else {
                    hR[idx] = ((orig >>> 16) & 0xFF) - ((src >>> 16) & 0xFF);
                    hG[idx] = ((orig >>> 8) & 0xFF) - ((src >>> 8) & 0xFF);
                    hB[idx] = (orig & 0xFF) - (src & 0xFF);
                }
            }
        }

        for (int iter = 0; iter < MAX_ITERATIONS; iter++) {
            double maxDelta = 0.0;
            for (int y = 1; y < rh - 1; y++) {
                int rowBase = y * rw;
                for (int x = 1; x < rw - 1; x++) {
                    int idx = rowBase + x;
                    if (!inside[idx]) {
                        continue;
                    }
                    double newR = 0.25 * (hR[idx - 1] + hR[idx + 1] + hR[idx - rw] + hR[idx + rw]);
                    double newG = 0.25 * (hG[idx - 1] + hG[idx + 1] + hG[idx - rw] + hG[idx + rw]);
                    double newB = 0.25 * (hB[idx - 1] + hB[idx + 1] + hB[idx - rw] + hB[idx + rw]);
                    double d = Math.max(
                            Math.abs(newR - hR[idx]),
                            Math.max(Math.abs(newG - hG[idx]), Math.abs(newB - hB[idx])));
                    if (d > maxDelta) {
                        maxDelta = d;
                    }
                    hR[idx] = newR;
                    hG[idx] = newG;
                    hB[idx] = newB;
                }
            }
            if (maxDelta < CONVERGENCE_EPS) {
                break;
            }
        }

        RasterLayer layer = buffer.layer();
        int[] layerData = layer.pixels().data();
        int layerW = layer.pixels().width();
        int offX = layer.offsetX();
        int offY = layer.offsetY();

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;

        for (int y = 1; y < rh - 1; y++) {
            int docY = ry + y;
            int rowBase = y * rw;
            int layerRow = (docY - offY) * layerW;
            for (int x = 1; x < rw - 1; x++) {
                int idx = rowBase + x;
                if (!inside[idx]) {
                    continue;
                }
                int docX = rx + x;
                int orig = origPixels[idx];
                int origA = (orig >>> 24) & 0xFF;
                if (origA == 0) {
                    layerData[layerRow + (docX - offX)] = orig;
                    continue;
                }
                int src = srcPixels[idx];
                int healR = Math.clamp(Math.round(((src >>> 16) & 0xFF) + hR[idx]), 0, 255);
                int healG = Math.clamp(Math.round(((src >>> 8) & 0xFF) + hG[idx]), 0, 255);
                int healB = Math.clamp(Math.round((src & 0xFF) + hB[idx]), 0, 255);

                int selCov = selection == null ? 255 : selection.coverage(docX, docY);
                double w = cov[idx] * opacity * (selCov / 255.0);
                int origR = (orig >>> 16) & 0xFF;
                int origG = (orig >>> 8) & 0xFF;
                int origB = orig & 0xFF;

                int outR = Math.clamp(Math.round(origR + (healR - origR) * w), 0, 255);
                int outG = Math.clamp(Math.round(origG + (healG - origG) * w), 0, 255);
                int outB = Math.clamp(Math.round(origB + (healB - origB) * w), 0, 255);
                int out = (origA << 24) | (outR << 16) | (outG << 8) | outB;
                layerData[layerRow + (docX - offX)] = out;

                if (docX < minX) minX = docX;
                if (docX > maxX) maxX = docX;
                if (docY < minY) minY = docY;
                if (docY > maxY) maxY = docY;
            }
        }
        return maxX < minX ? Rect.EMPTY : new Rect(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    private Rect computeCoveredBounds() {
        Rect valid = startedDoc.bounds();
        if (selection != null) {
            valid = valid.intersect(selection.bounds());
        }
        if (valid.isEmpty() || buffer.tiles().isEmpty()) {
            return Rect.EMPTY;
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (Phase6ToolSupport.Tile tile : buffer.tiles().values()) {
            int tileDocX = tile.tileX << Phase6ToolSupport.TILE_SHIFT;
            int tileDocY = tile.tileY << Phase6ToolSupport.TILE_SHIFT;
            Rect overlap = new Rect(tileDocX, tileDocY, Phase6ToolSupport.TILE_SIZE, Phase6ToolSupport.TILE_SIZE)
                    .intersect(valid);
            if (overlap.isEmpty()) {
                continue;
            }
            for (int docY = overlap.y(); docY < overlap.bottom(); docY++) {
                int tileRow = (docY - tileDocY) << Phase6ToolSupport.TILE_SHIFT;
                for (int docX = overlap.x(); docX < overlap.right(); docX++) {
                    if (tile.coverage[tileRow + (docX - tileDocX)] > 0.0f) {
                        if (docX < minX) minX = docX;
                        if (docX > maxX) maxX = docX;
                        if (docY < minY) minY = docY;
                        if (docY > maxY) maxY = docY;
                    }
                }
            }
        }
        return maxX < minX ? Rect.EMPTY : new Rect(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    private float getCoverage(int docX, int docY) {
        if (!startedDoc.bounds().contains(docX, docY)) {
            return 0.0f;
        }
        long key = (((long) (docX >> Phase6ToolSupport.TILE_SHIFT)) << 32)
                | ((docY >> Phase6ToolSupport.TILE_SHIFT) & 0xFFFFFFFFL);
        Phase6ToolSupport.Tile tile = buffer.tiles().get(key);
        if (tile == null) {
            return 0.0f;
        }
        int lx = docX & Phase6ToolSupport.TILE_MASK;
        int ly = docY & Phase6ToolSupport.TILE_MASK;
        return tile.coverage[(ly << Phase6ToolSupport.TILE_SHIFT) + lx];
    }

    private int sampleSourceClamped(int docX, int docY) {
        int sx = Math.clamp((int) Math.round(docX + offsetX) - sourceSnapOffX, 0, sourceSnapshot.width() - 1);
        int sy = Math.clamp((int) Math.round(docY + offsetY) - sourceSnapOffY, 0, sourceSnapshot.height() - 1);
        return sourceSnapshot.data()[sy * sourceSnapshot.width() + sx];
    }

    private int readOrigClamped(int docX, int docY) {
        int cx = Math.clamp(docX, 0, startedDoc.width() - 1);
        int cy = Math.clamp(docY, 0, startedDoc.height() - 1);
        return buffer.getOrigPixel(cx, cy);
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
