package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.Blend;
import com.photonest.engine.Premultiply;
import com.photonest.history.PixelPatchEdit;
import com.photonest.history.SelectionEdit;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Interactive cubic Bezier Pen tool ({@code id = "pen"}, shortcut {@code P}).
 * Click/drag to place Bezier anchors, {@code Enter} to stroke onto the active raster layer,
 * {@code Shift+Enter} to convert the closed path to a selection, {@code Backspace} to undo last
 * anchor, and {@code Escape} to cancel.
 */
public final class PenTool implements Tool {

    public static final String ID = "pen";

    private record Anchor(double x, double y, double inX, double inY, double outX, double outY) {}

    private final List<Anchor> anchors = new ArrayList<>();
    private Document startedDoc;
    private boolean draggingHandle;
    private double anchorX;
    private double anchorY;
    private double handleX;
    private double handleY;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void onPress(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (e.button() != ToolEvent.Button.PRIMARY || c.document() == null) {
            return;
        }
        if (startedDoc != null && startedDoc != c.document()) {
            anchors.clear();
        }
        startedDoc = c.document();
        anchorX = e.x();
        anchorY = e.y();
        handleX = e.x();
        handleY = e.y();
        draggingHandle = true;
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {
        if (!draggingHandle) {
            return;
        }
        handleX = e.x();
        handleY = e.y();
    }

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {
        if (!draggingHandle) {
            return;
        }
        draggingHandle = false;
        double dx = e.x() - anchorX;
        double dy = e.y() - anchorY;
        anchors.add(new Anchor(anchorX, anchorY, anchorX - dx, anchorY - dy, anchorX + dx, anchorY + dy));
    }

    @Override
    public void onKey(ToolKey key, ToolContext c) {
        if (key == null || c == null || c.document() == null) {
            return;
        }
        if (key.code() == ToolKey.Code.ESCAPE) {
            cancel(c);
            return;
        }
        if (key.code() == ToolKey.Code.BACKSPACE && !anchors.isEmpty()) {
            anchors.remove(anchors.size() - 1);
            if (anchors.isEmpty()) {
                startedDoc = null;
            }
            return;
        }
        if (key.code() == ToolKey.Code.ENTER && anchors.size() >= 2) {
            if (key.shift()) {
                commitToSelection(c);
            } else {
                commitToStroke(c);
            }
            cancel(c);
        }
    }

    @Override
    public void cancel(ToolContext c) {
        anchors.clear();
        draggingHandle = false;
        startedDoc = null;
    }

    @Override
    public List<OverlayShape> overlay(ToolContext c) {
        List<Anchor> pts = new ArrayList<>(anchors);
        if (draggingHandle) {
            double dx = handleX - anchorX;
            double dy = handleY - anchorY;
            pts.add(new Anchor(anchorX, anchorY, anchorX - dx, anchorY - dy, anchorX + dx, anchorY + dy));
        }
        if (pts.isEmpty()) {
            return List.of();
        }
        List<OverlayShape> shapes = new ArrayList<>();
        for (int i = 0; i + 1 < pts.size(); i++) {
            Anchor a = pts.get(i);
            Anchor b = pts.get(i + 1);
            double prevX = a.x();
            double prevY = a.y();
            for (int step = 1; step <= 12; step++) {
                double t = step / 12.0;
                double u = 1.0 - t;
                double x = u * u * u * a.x()
                        + 3 * u * u * t * a.outX()
                        + 3 * u * t * t * b.inX()
                        + t * t * t * b.x();
                double y = u * u * u * a.y()
                        + 3 * u * u * t * a.outY()
                        + 3 * u * t * t * b.inY()
                        + t * t * t * b.y();
                shapes.add(new OverlayShape.Line(prevX, prevY, x, y, OverlayShape.Style.PRIMARY));
                prevX = x;
                prevY = y;
            }
        }
        for (Anchor a : pts) {
            shapes.add(new OverlayShape.Ellipse(a.x() - 3.5, a.y() - 3.5, 7.0, 7.0, OverlayShape.Style.GUIDE));
        }
        return shapes;
    }

    private Path2D.Double buildPath(boolean close) {
        Path2D.Double path = new Path2D.Double();
        Anchor first = anchors.get(0);
        path.moveTo(first.x(), first.y());
        for (int i = 0; i + 1 < anchors.size(); i++) {
            Anchor a = anchors.get(i);
            Anchor b = anchors.get(i + 1);
            path.curveTo(a.outX(), a.outY(), b.inX(), b.inY(), b.x(), b.y());
        }
        if (close && anchors.size() >= 3) {
            Anchor last = anchors.get(anchors.size() - 1);
            path.curveTo(last.outX(), last.outY(), first.inX(), first.inY(), first.x(), first.y());
            path.closePath();
        }
        return path;
    }

    private void commitToSelection(ToolContext c) {
        if (anchors.size() < 3) {
            c.reportStatus("Pen selection requires at least 3 anchor points.");
            return;
        }
        Document doc = c.document();
        int w = doc.width();
        int h = doc.height();
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fill(buildPath(true));
        g.dispose();

        int[] raw = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
        com.photonest.core.Mask mask = new com.photonest.core.Mask(w, h);
        byte[] mData = mask.data();
        for (int i = 0; i < raw.length; i++) {
            mData[i] = (byte) (raw[i] >>> 24);
        }
        Selection next = new Selection(mask);
        c.history().execute(new SelectionEdit("Pen Path Selection", doc.selection(), next));
    }

    private void commitToStroke(ToolContext c) {
        Document doc = c.document();
        if (!(doc.activeLayer().orElse(null) instanceof RasterLayer layer)) {
            c.reportStatus("Select a raster layer to stroke the Pen path.");
            return;
        }
        if (!layer.visible() || layer.locked()) {
            c.reportStatus("Cannot stroke on a hidden or locked layer.");
            return;
        }
        int w = doc.width();
        int h = doc.height();
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        float strokeW = (float) Math.max(1.0, c.options().brushSize());
        int fg = c.foregroundArgb();
        g.setColor(new Color((fg >> 16) & 0xFF, (fg >> 8) & 0xFF, fg & 0xFF, (fg >>> 24) & 0xFF));
        g.setStroke(new BasicStroke(strokeW, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(buildPath(false));
        g.dispose();

        int[] pre = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();

        Rect patchRect = doc.bounds().intersect(layer.bounds());
        if (patchRect.isEmpty()) {
            return;
        }
        Rect localRect = new Rect(
                patchRect.x() - layer.offsetX(),
                patchRect.y() - layer.offsetY(),
                patchRect.width(),
                patchRect.height());
        PixelImage before = layer.pixels().copyRegion(localRect);
        Selection sel = doc.selection();
        int[] layerData = layer.pixels().data();
        int lw = layer.pixels().width();
        double opacity = c.options().brushOpacity();
        for (int y = patchRect.y(); y < patchRect.bottom(); y++) {
            int ly = y - layer.offsetY();
            for (int x = patchRect.x(); x < patchRect.right(); x++) {
                int sPre = pre[y * w + x];
                if ((sPre >>> 24) == 0) {
                    continue;
                }
                int s = Premultiply.toStraight(sPre);
                int cov = sel == null ? 255 : sel.coverage(x, y);
                if (cov == 0) {
                    continue;
                }
                int lx = x - layer.offsetX();
                int idx = ly * lw + lx;
                layerData[idx] = Blend.blendOver(layerData[idx], s, com.photonest.core.BlendMode.NORMAL, opacity, cov);
            }
        }
        PixelImage after = layer.pixels().copyRegion(localRect);
        c.history().pushApplied(new PixelPatchEdit("Pen Stroke", layer.id(), localRect, before, after));
        doc.notifyChanged(patchRect, Document.ChangeKind.PIXELS);
    }
}
