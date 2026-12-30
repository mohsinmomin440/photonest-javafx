package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Selection;
import com.photonest.engine.Compositor;
import com.photonest.selection.FloodFill;
import java.util.Objects;

/**
 * Magic Wand selection tool ({@code id = "magic_wand"}). Runs {@link FloodFill} in document
 * space over either the composited document or active raster layer, then combines via
 * {@link com.photonest.selection.SelectionOps}.
 */
public final class MagicWandTool implements Tool {

    public static final String ID = "magic_wand";

    @Override
    public String id() {
        return ID;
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
            c.reportStatus("Click inside the image to select.");
            return;
        }
        int seedX = (int) Math.floor(e.x());
        int seedY = (int) Math.floor(e.y());
        if (!doc.bounds().contains(seedX, seedY)) {
            c.reportStatus("Click inside the image to select.");
            return;
        }

        ToolOptions opts = c.options() != null ? c.options() : new ToolOptions();
        PixelImage source;
        if (opts.sampleAllLayers()) {
            Compositor compositor = c.compositor() != null ? c.compositor() : new Compositor();
            source = compositor.compositeFull(doc);
        } else {
            Layer active = doc.activeLayer().orElse(null);
            if (active == null) {
                c.reportStatus("No active layer selected.");
                return;
            }
            if (!(active instanceof RasterLayer raster)) {
                c.reportStatus("Active layer is not a raster layer.");
                return;
            }
            if (raster.offsetX() == 0
                    && raster.offsetY() == 0
                    && raster.pixels().width() == doc.width()
                    && raster.pixels().height() == doc.height()) {
                source = raster.pixels();
            } else {
                source = new PixelImage(doc.width(), doc.height());
                source.writeRegion(raster.pixels(), raster.offsetX(), raster.offsetY());
            }
        }

        Mask mask = FloodFill.fillMask(source, seedX, seedY, opts.tolerance(), opts.contiguous());
        Selection incoming = new Selection(mask);
        MarqueeTool.executeCombinedSelection(doc, c, incoming, opts.selectionMode(), "Magic Wand");
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {}

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {}
}
