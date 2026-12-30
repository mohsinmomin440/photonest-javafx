package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.Rect;
import com.photonest.history.DocumentStateEdit;
import java.util.List;
import java.util.Objects;

/**
 * Interactive canvas crop tool ({@code id = "crop"}). Supports dragging a new crop box, resizing
 * via 8 corner/edge handles, moving the box, aspect presets (and Shift 1:1 constraint), rule-of-thirds
 * guide overlay, Enter / double-click commit via {@link DocumentStateEdit#crop}, and Escape cancel.
 */
public final class CropTool implements Tool {

    public static final String ID = "crop";

    private enum State {
        IDLE,
        DRAGGING_NEW,
        EDITING,
        DRAGGING_HANDLE,
        MOVING_RECT
    }

    private static final double HANDLE_HIT_RADIUS = 6.0;
    private static final double HANDLE_DRAW_RADIUS = 4.5;

    private State state = State.IDLE;
    private Document startedDoc;
    private Rect cropRect = Rect.EMPTY;
    private Rect startCropRect = Rect.EMPTY;
    private double anchorX;
    private double anchorY;
    private double dragStartX;
    private double dragStartY;
    private int activeHandle = -1;

    @Override
    public String id() {
        return ID;
    }

    public boolean hasCropRect() {
        return startedDoc != null && !cropRect.isEmpty();
    }

    public Rect currentCropRect() {
        return hasCropRect() ? cropRect : Rect.EMPTY;
    }

    public boolean commit(ToolContext c) {
        if (c == null || !hasCropRect()) {
            return false;
        }
        Document doc = c.document();
        if (doc == null || doc != startedDoc) {
            cancel(c);
            return false;
        }
        Rect target = cropRect.intersect(doc.bounds());
        if (target.isEmpty()) {
            cancel(c);
            return false;
        }
        resetSession();
        c.history().execute(DocumentStateEdit.crop(doc, target));
        return true;
    }

    @Override
    public void onPress(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (e.button() != ToolEvent.Button.PRIMARY) {
            return;
        }
        Document doc = c.document();
        if (doc == null) {
            c.reportStatus("No open document.");
            return;
        }
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }
        if (state != State.IDLE && doc != startedDoc) {
            cancel(c);
        }

        if (state == State.EDITING && !cropRect.isEmpty()) {
            int handle = hitTestHandle(cropRect, e.x(), e.y(), zoomScale(c));
            if (handle >= 0) {
                activeHandle = handle;
                startCropRect = cropRect;
                dragStartX = e.x();
                dragStartY = e.y();
                state = State.DRAGGING_HANDLE;
                return;
            }
            if (containsPoint(cropRect, e.x(), e.y())) {
                if (e.clickCount() >= 2) {
                    commit(c);
                    return;
                }
                startCropRect = cropRect;
                dragStartX = e.x();
                dragStartY = e.y();
                state = State.MOVING_RECT;
                return;
            }
        }

        startedDoc = doc;
        anchorX = Math.clamp(e.x(), 0.0, (double) doc.width());
        anchorY = Math.clamp(e.y(), 0.0, (double) doc.height());
        cropRect = Rect.EMPTY;
        state = State.DRAGGING_NEW;
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (state == State.IDLE) {
            return;
        }
        if (c.document() != startedDoc) {
            cancel(c);
            return;
        }
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            return;
        }
        int docW = startedDoc.width();
        int docH = startedDoc.height();
        double aspect = resolveAspect(c, e.shift(), docW, docH);

        switch (state) {
            case DRAGGING_NEW -> {
                double curX = Math.clamp(e.x(), 0.0, (double) docW);
                double curY = Math.clamp(e.y(), 0.0, (double) docH);
                cropRect = computeNewCropRect(anchorX, anchorY, curX, curY, aspect, docW, docH);
            }
            case DRAGGING_HANDLE -> {
                double curX = Math.clamp(e.x(), 0.0, (double) docW);
                double curY = Math.clamp(e.y(), 0.0, (double) docH);
                cropRect = resizeCropRect(startCropRect, activeHandle, curX, curY, aspect, docW, docH);
            }
            case MOVING_RECT -> {
                int dx = (int) Math.round(e.x() - dragStartX);
                int dy = (int) Math.round(e.y() - dragStartY);
                int nx = Math.clamp(startCropRect.x() + dx, 0, docW - startCropRect.width());
                int ny = Math.clamp(startCropRect.y() + dy, 0, docH - startCropRect.height());
                cropRect = new Rect(nx, ny, startCropRect.width(), startCropRect.height());
            }
            default -> {}
        }
    }

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (state == State.IDLE) {
            return;
        }
        if (e.button() != ToolEvent.Button.PRIMARY && e.button() != ToolEvent.Button.NONE) {
            return;
        }
        if (c.document() != startedDoc) {
            cancel(c);
            return;
        }
        if (state == State.DRAGGING_NEW) {
            if (cropRect.isEmpty()) {
                resetSession();
            } else {
                state = State.EDITING;
            }
        } else if (state == State.DRAGGING_HANDLE || state == State.MOVING_RECT) {
            activeHandle = -1;
            state = State.EDITING;
        }
    }

    @Override
    public void onKey(ToolKey key, ToolContext c) {
        if (key == null || c == null || state == State.IDLE) {
            return;
        }
        switch (key.code()) {
            case ESCAPE -> cancel(c);
            case ENTER -> {
                if (hasCropRect()) {
                    commit(c);
                }
            }
            default -> {}
        }
    }

    @Override
    public void cancel(ToolContext c) {
        resetSession();
    }

    @Override
    public List<OverlayShape> overlay(ToolContext c) {
        if (!hasCropRect() || c == null || c.document() != startedDoc) {
            return List.of();
        }
        double x = cropRect.x();
        double y = cropRect.y();
        double w = cropRect.width();
        double h = cropRect.height();
        double xThird1 = x + w / 3.0;
        double xThird2 = x + (2.0 * w) / 3.0;
        double yThird1 = y + h / 3.0;
        double yThird2 = y + (2.0 * h) / 3.0;
        double midX = x + w * 0.5;
        double midY = y + h * 0.5;
        double right = x + w;
        double bottom = y + h;

        return List.of(
                new OverlayShape.Rectangle(x, y, w, h, OverlayShape.Style.PRIMARY),
                new OverlayShape.Line(xThird1, y, xThird1, bottom, OverlayShape.Style.GUIDE),
                new OverlayShape.Line(xThird2, y, xThird2, bottom, OverlayShape.Style.GUIDE),
                new OverlayShape.Line(x, yThird1, right, yThird1, OverlayShape.Style.GUIDE),
                new OverlayShape.Line(x, yThird2, right, yThird2, OverlayShape.Style.GUIDE),
                new OverlayShape.Handle(x, y, HANDLE_DRAW_RADIUS, OverlayShape.Handle.Kind.SQUARE),
                new OverlayShape.Handle(midX, y, HANDLE_DRAW_RADIUS, OverlayShape.Handle.Kind.SQUARE),
                new OverlayShape.Handle(right, y, HANDLE_DRAW_RADIUS, OverlayShape.Handle.Kind.SQUARE),
                new OverlayShape.Handle(right, midY, HANDLE_DRAW_RADIUS, OverlayShape.Handle.Kind.SQUARE),
                new OverlayShape.Handle(right, bottom, HANDLE_DRAW_RADIUS, OverlayShape.Handle.Kind.SQUARE),
                new OverlayShape.Handle(midX, bottom, HANDLE_DRAW_RADIUS, OverlayShape.Handle.Kind.SQUARE),
                new OverlayShape.Handle(x, bottom, HANDLE_DRAW_RADIUS, OverlayShape.Handle.Kind.SQUARE),
                new OverlayShape.Handle(x, midY, HANDLE_DRAW_RADIUS, OverlayShape.Handle.Kind.SQUARE));
    }

    private static double resolveAspect(ToolContext c, boolean shift, int docW, int docH) {
        ToolOptions.CropAspect preset = c.options() != null
                ? c.options().cropAspect()
                : ToolOptions.CropAspect.FREE;
        return switch (preset) {
            case FREE -> shift ? 1.0 : 0.0;
            case ORIGINAL -> (double) docW / docH;
            default -> preset.ratio();
        };
    }

    private static Rect computeNewCropRect(
            double axDouble, double ayDouble, double curX, double curY, double aspect, int docW, int docH) {
        double dx = curX - axDouble;
        double dy = curY - ayDouble;
        if (Math.abs(dx) < 1.0 && Math.abs(dy) < 1.0 && aspect <= 0.0) {
            return Rect.EMPTY;
        }
        if (Math.hypot(dx, dy) < 1.0) {
            return Rect.EMPTY;
        }

        int ax = Math.clamp((int) Math.round(axDouble), 0, docW);
        int ay = Math.clamp((int) Math.round(ayDouble), 0, docH);
        boolean goLeft = dx < 0.0 || (dx == 0.0 && ax == docW);
        boolean goUp = dy < 0.0 || (dy == 0.0 && ay == docH);
        if (goLeft && ax == 0) {
            goLeft = false;
        } else if (!goLeft && ax == docW) {
            goLeft = true;
        }
        if (goUp && ay == 0) {
            goUp = false;
        } else if (!goUp && ay == docH) {
            goUp = true;
        }

        int maxW = goLeft ? ax : (docW - ax);
        int maxH = goUp ? ay : (docH - ay);
        return buildAnchoredRect(ax, ay, goLeft, goUp, Math.abs(dx), Math.abs(dy), maxW, maxH, aspect);
    }

    private static Rect resizeCropRect(
            Rect r, int handle, double curX, double curY, double aspect, int docW, int docH) {
        return switch (handle) {
            case 0 -> { // NW
                int ax = r.right();
                int ay = r.bottom();
                yield buildAnchoredRect(ax, ay, true, true, Math.max(1.0, ax - curX), Math.max(1.0, ay - curY), ax, ay, aspect);
            }
            case 2 -> { // NE
                int ax = r.x();
                int ay = r.bottom();
                yield buildAnchoredRect(ax, ay, false, true, Math.max(1.0, curX - ax), Math.max(1.0, ay - curY), docW - ax, ay, aspect);
            }
            case 4 -> { // SE
                int ax = r.x();
                int ay = r.y();
                yield buildAnchoredRect(ax, ay, false, false, Math.max(1.0, curX - ax), Math.max(1.0, curY - ay), docW - ax, docH - ay, aspect);
            }
            case 6 -> { // SW
                int ax = r.right();
                int ay = r.y();
                yield buildAnchoredRect(ax, ay, true, false, Math.max(1.0, ax - curX), Math.max(1.0, curY - ay), ax, docH - ay, aspect);
            }
            case 1, 5 -> resizeEdge(r, true, handle == 1, curY, aspect, docW, docH);
            case 3, 7 -> resizeEdge(r, false, handle == 7, curX, aspect, docW, docH);
            default -> r;
        };
    }

    private static Rect resizeEdge(
            Rect r, boolean vertical, boolean minEdge, double coord, double aspect, int docW, int docH) {
        int primaryAnchor = vertical ? (minEdge ? r.bottom() : r.y()) : (minEdge ? r.right() : r.x());
        int primaryLimit = vertical ? docH : docW;
        int secondaryLimit = vertical ? docW : docH;
        int maxPrimary = minEdge ? primaryAnchor : (primaryLimit - primaryAnchor);
        int rawPrimary = minEdge
                ? primaryAnchor - (int) Math.round(coord)
                : (int) Math.round(coord) - primaryAnchor;
        int primaryLen = Math.clamp(rawPrimary, 1, maxPrimary);

        if (aspect <= 0.0) {
            int pStart = minEdge ? primaryAnchor - primaryLen : primaryAnchor;
            return vertical
                    ? new Rect(r.x(), pStart, r.width(), primaryLen)
                    : new Rect(pStart, r.y(), primaryLen, r.height());
        }

        double ratioToSecondary = vertical ? aspect : (1.0 / aspect);
        int secondaryLen;
        if (Math.abs(aspect - 1.0) < 1e-9) {
            int side = Math.min(primaryLen, secondaryLimit);
            primaryLen = side;
            secondaryLen = side;
        } else {
            double desiredSecondary = primaryLen * ratioToSecondary;
            if (desiredSecondary > secondaryLimit) {
                primaryLen = Math.clamp((int) Math.round(secondaryLimit / ratioToSecondary), 1, maxPrimary);
                secondaryLen = Math.clamp((int) Math.round(primaryLen * ratioToSecondary), 1, secondaryLimit);
            } else {
                secondaryLen = Math.clamp((int) Math.round(desiredSecondary), 1, secondaryLimit);
            }
        }

        int pStart = minEdge ? primaryAnchor - primaryLen : primaryAnchor;
        int secOrigin = vertical ? r.x() : r.y();
        int secPrevLen = vertical ? r.width() : r.height();
        int sStart = Math.clamp((int) Math.round(secOrigin + (secPrevLen - secondaryLen) * 0.5), 0, secondaryLimit - secondaryLen);
        return vertical
                ? new Rect(sStart, pStart, secondaryLen, primaryLen)
                : new Rect(pStart, sStart, primaryLen, secondaryLen);
    }

    private static Rect buildAnchoredRect(
            int ax,
            int ay,
            boolean goLeft,
            boolean goUp,
            double rawW,
            double rawH,
            int maxW,
            int maxH,
            double aspect) {
        int intW;
        int intH;
        if (aspect > 0.0) {
            double w = rawW >= rawH * aspect ? rawW : rawH * aspect;
            double h = w / aspect;
            if (w > maxW) {
                w = maxW;
                h = w / aspect;
            }
            if (h > maxH) {
                h = maxH;
                w = h * aspect;
            }
            if (Math.abs(aspect - 1.0) < 1e-9) {
                int side = Math.clamp((int) Math.round(w), 1, Math.min(maxW, maxH));
                intW = side;
                intH = side;
            } else {
                intW = Math.clamp((int) Math.round(w), 1, maxW);
                intH = Math.clamp((int) Math.round(h), 1, maxH);
            }
        } else {
            intW = Math.clamp((int) Math.round(rawW), 1, maxW);
            intH = Math.clamp((int) Math.round(rawH), 1, maxH);
        }
        int x = goLeft ? ax - intW : ax;
        int y = goUp ? ay - intH : ay;
        return new Rect(x, y, intW, intH);
    }

    private static int hitTestHandle(Rect r, double px, double py, double zoom) {
        double left = r.x();
        double midX = r.x() + r.width() * 0.5;
        double right = r.right();
        double top = r.y();
        double midY = r.y() + r.height() * 0.5;
        double bottom = r.bottom();

        double[] hx = {left, midX, right, right, right, midX, left, left};
        double[] hy = {top, top, top, midY, bottom, bottom, bottom, midY};

        double docHitRadius = HANDLE_HIT_RADIUS / zoom;
        double limit = containsPoint(r, px, py)
                ? Math.min(docHitRadius, Math.min(r.width(), r.height()) * 0.35)
                : docHitRadius;
        double bestDistSq = limit * limit;
        int bestIdx = -1;
        for (int i = 0; i < 8; i++) {
            double dx = px - hx[i];
            double dy = py - hy[i];
            double dSq = dx * dx + dy * dy;
            if (dSq <= bestDistSq) {
                bestDistSq = dSq;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private static double zoomScale(ToolContext c) {
        double z = c != null ? c.zoom() : 1.0;
        return Double.isFinite(z) && z > 0.0 ? Math.max(z, 1e-3) : 1.0;
    }

    private static boolean containsPoint(Rect r, double px, double py) {
        return !r.isEmpty()
                && px >= r.x()
                && px <= r.right()
                && py >= r.y()
                && py <= r.bottom();
    }

    private void resetSession() {
        state = State.IDLE;
        startedDoc = null;
        cropRect = Rect.EMPTY;
        startCropRect = Rect.EMPTY;
        activeHandle = -1;
    }
}
