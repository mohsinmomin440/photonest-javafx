package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.core.PixelImage;
import com.photonest.core.Rect;
import com.photonest.core.TextLayer;
import com.photonest.core.TextSpec;
import com.photonest.engine.TextRasterizer;
import com.photonest.history.LayerPropertyEdit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Interactive text tool ({@code id = "text"}, PRD {@code G01}).
 * Clicking an active unlocked {@link TextLayer} re-edits its {@link TextSpec}; clicking elsewhere
 * creates a new {@link TextLayer} via {@link ToolContext#promptText(TextSpec)}.
 */
public final class TextTool implements Tool {

    public static final String ID = "text";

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
            return;
        }

        int clickX = (int) Math.floor(e.x());
        int clickY = (int) Math.floor(e.y());
        Layer active = doc.activeLayer().orElse(null);
        if (active instanceof TextLayer textLayer && textLayer.bounds().contains(clickX, clickY)) {
            if (textLayer.locked()) {
                c.reportStatus("Cannot edit a locked text layer.");
                return;
            }
            if (!textLayer.visible()) {
                c.reportStatus("Cannot edit a hidden text layer.");
                return;
            }
            Optional<TextSpec> edited = c.promptText(textLayer.spec());
            if (edited.isPresent() && !edited.get().text().isBlank() && !edited.get().equals(textLayer.spec())) {
                TextSpec newSpec = edited.get();
                PixelImage newRaster = TextRasterizer.rasterize(newSpec);
                int ox = textLayer.offsetX();
                int oy = textLayer.offsetY();
                if (c.history() != null) {
                    c.history().execute(LayerPropertyEdit.textSpec(
                            textLayer.id(),
                            textLayer.spec(),
                            textLayer.cachedRaster(),
                            ox,
                            oy,
                            newSpec,
                            newRaster,
                            ox,
                            oy));
                }
            }
            return;
        }

        ToolOptions opts = c.options() != null ? c.options() : new ToolOptions();
        TextSpec initial = new TextSpec(
                "",
                opts.textFontFamily(),
                opts.textFontSize(),
                c.foregroundArgb(),
                opts.textBold(),
                opts.textItalic(),
                opts.textAlignment());
        Optional<TextSpec> created = c.promptText(initial);
        if (created.isEmpty() || created.get().text().isBlank()) {
            return;
        }

        TextSpec spec = created.get();
        PixelImage raster = TextRasterizer.rasterize(spec);
        int ox = (int) Math.round(e.x());
        int oy = (int) Math.round(e.y());
        String firstLine = spec.text().strip().lines().findFirst().orElse("Text").strip();
        String layerName = firstLine.isEmpty()
                ? Phase6ToolSupport.nextLayerName(doc, "Text")
                : (firstLine.length() > 24 ? firstLine.substring(0, 24) : firstLine);
        TextLayer textLayer = new TextLayer(layerName, spec, raster, ox, oy);
        if (c.history() != null) {
            Phase6ToolSupport.insertLayerAboveActive(doc, c.history(), textLayer);
        }
    }

    @Override
    public void onDrag(ToolEvent e, ToolContext c) {}

    @Override
    public void onRelease(ToolEvent e, ToolContext c) {}

    @Override
    public List<OverlayShape> overlay(ToolContext c) {
        if (c == null || c.document() == null) {
            return List.of();
        }
        Layer active = c.document().activeLayer().orElse(null);
        if (active instanceof TextLayer tl) {
            Rect b = tl.bounds();
            return List.of(new OverlayShape.Rectangle(
                    b.x(), b.y(), b.width(), b.height(), OverlayShape.Style.GUIDE));
        }
        return List.of();
    }
}
