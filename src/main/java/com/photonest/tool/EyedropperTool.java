package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.core.RasterLayer;
import com.photonest.engine.Compositor;
import java.util.Locale;
import java.util.Objects;

/**
 * Interactive colour sampling tool ({@code id = "eyedropper"}). Samples either the composited
 * document or the active raster layer depending on {@link ToolOptions#sampleAllLayers()}, never
 * mutating the document or history.
 */
public final class EyedropperTool implements Tool {

    public static final String ID = "eyedropper";

    private boolean sampling;
    private ToolEvent.Button activeButton;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void onPress(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (e.button() != ToolEvent.Button.PRIMARY && e.button() != ToolEvent.Button.SECONDARY) {
            return;
        }
        sampling = true;
        activeButton = e.button();
        boolean sampleAll = c.options() == null || c.options().sampleAllLayers();
        boolean setBackground = e.button() == ToolEvent.Button.SECONDARY || e.alt();
        sampleColor(e, c, sampleAll, setBackground);
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (!sampling) {
            return;
        }
        boolean sampleAll = c.options() == null || c.options().sampleAllLayers();
        boolean setBackground = activeButton == ToolEvent.Button.SECONDARY || e.alt();
        sampleColor(e, c, sampleAll, setBackground);
    }

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(c, "context");
        if (sampling && (e.button() == activeButton || e.button() == ToolEvent.Button.NONE)) {
            sampling = false;
            activeButton = null;
        }
    }

    @Override
    public void onKey(ToolKey key, ToolContext c) {
        if (key != null && key.code() == ToolKey.Code.ESCAPE) {
            cancel(c);
        }
    }

    @Override
    public void cancel(ToolContext c) {
        sampling = false;
        activeButton = null;
    }

    /** Samples the composite pixel at {@code e} into the foreground colour (used by Alt-pick during painting). */
    static void sampleCompositeForeground(ToolEvent e, ToolContext c) {
        sampleColor(e, c, true, false);
    }

    private static void sampleColor(
            ToolEvent e, ToolContext c, boolean sampleAllLayers, boolean setBackground) {
        Document doc = c.document();
        if (doc == null) {
            c.reportStatus("No open document.");
            return;
        }
        if (!Double.isFinite(e.x()) || !Double.isFinite(e.y())) {
            c.reportStatus("Click inside the image to sample a colour.");
            return;
        }
        int ix = (int) Math.floor(e.x());
        int iy = (int) Math.floor(e.y());
        if (!doc.bounds().contains(ix, iy)) {
            c.reportStatus("Click inside the image to sample a colour.");
            return;
        }

        int sampled;
        if (sampleAllLayers) {
            Compositor compositor = c.compositor();
            sampled = compositor != null ? compositor.samplePixel(doc, ix, iy) : 0;
        } else {
            Layer layer = doc.activeLayer().orElse(null);
            if (layer == null) {
                c.reportStatus("No active layer selected.");
                return;
            }
            if (!(layer instanceof RasterLayer raster)) {
                c.reportStatus("Active layer is not a raster layer.");
                return;
            }
            sampled = raster.bounds().contains(ix, iy)
                    ? raster.pixels().data()[(iy - raster.offsetY()) * raster.pixels().width()
                            + (ix - raster.offsetX())]
                    : 0;
        }

        if ((sampled >>> 24) == 0) {
            c.reportStatus("Sampled pixel is transparent");
            return;
        }

        int opaqueArgb = 0xFF000000 | (sampled & 0x00FFFFFF);
        if (setBackground) {
            c.setBackgroundArgb(opaqueArgb);
        } else {
            c.setForegroundArgb(opaqueArgb);
        }
        c.reportStatus(String.format(Locale.ROOT, "Sampled #%06X", opaqueArgb & 0x00FFFFFF));
    }
}
