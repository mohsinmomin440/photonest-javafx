package com.photonest.ui;

import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.DocumentLimits;
import com.photonest.core.Layer;
import com.photonest.core.PhotonestException;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.Blend;
import com.photonest.history.LayerStructureEdit;
import com.photonest.history.PixelPatchEdit;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.Objects;
import java.util.UUID;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.PixelReader;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.DataFormat;

/**
 * Handles selection-aware Copy, Cut, Paste, Clear, and Fill operations on {@link RasterLayer}s,
 * bridging lossless straight-ARGB internal clipboard data with the JavaFX system {@link Clipboard}.
 */
final class ClipboardOperations {

    private static final Logger LOGGER = System.getLogger(ClipboardOperations.class.getName());
    private static final DataFormat PHOTONEST_CLIPBOARD_ID =
            new DataFormat("application/x-photonest-clipboard-id");

    interface Gateway {
        void write(WritableImage image, String photonestId);

        String readPhotonestId();

        Image readImage();

        boolean isEmpty();
    }

    private static final Gateway SYSTEM_GATEWAY = new Gateway() {
        @Override
        public void write(WritableImage image, String photonestId) {
            ClipboardContent content = new ClipboardContent();
            content.putImage(image);
            content.put(PHOTONEST_CLIPBOARD_ID, photonestId);
            Clipboard.getSystemClipboard().setContent(content);
        }

        @Override
        public String readPhotonestId() {
            Clipboard clipboard = Clipboard.getSystemClipboard();
            if (clipboard.hasContent(PHOTONEST_CLIPBOARD_ID)) {
                Object val = clipboard.getContent(PHOTONEST_CLIPBOARD_ID);
                return val != null ? val.toString() : null;
            }
            return null;
        }

        @Override
        public Image readImage() {
            Clipboard clipboard = Clipboard.getSystemClipboard();
            return clipboard.hasImage() ? clipboard.getImage() : null;
        }

        @Override
        public boolean isEmpty() {
            return Clipboard.getSystemClipboard().getContentTypes().isEmpty();
        }
    };

    private Gateway gateway = SYSTEM_GATEWAY;
    private String lastClipboardId;
    private PixelImage lastCopiedPixels;
    private int lastCopiedOffsetX;
    private int lastCopiedOffsetY;

    void setGateway(Gateway gateway) {
        this.gateway = Objects.requireNonNull(gateway, "gateway");
    }

    boolean copy(EditorContext context, DocumentSession session) {
        if (session == null) {
            context.setStatusMessage("Open a document before copying.");
            return false;
        }
        Document doc = session.document();
        RasterLayer raster = validateCopySource(context, doc);
        if (raster == null) {
            return false;
        }
        Selection sel = doc.selection();
        if (sel != null && sel.isEmpty()) {
            context.setStatusMessage("Selection is empty.");
            return false;
        }

        ExtractedRegion extracted = extractSelection(doc, raster, sel);
        if (extracted == null) {
            context.setStatusMessage("Nothing to copy (selected area is transparent).");
            return false;
        }

        putOnClipboards(extracted.pixels(), extracted.originX(), extracted.originY());
        context.setStatusMessage("Copied " + extracted.pixels().width() + " × " + extracted.pixels().height());
        return true;
    }

    boolean cut(EditorContext context, DocumentSession session) {
        if (session == null) {
            context.setStatusMessage("Open a document before cutting.");
            return false;
        }
        Document doc = session.document();
        RasterLayer raster = validateEditableTarget(context, doc, "cut");
        if (raster == null) {
            return false;
        }
        Selection sel = doc.selection();
        if (sel != null && sel.isEmpty()) {
            context.setStatusMessage("Selection is empty.");
            return false;
        }

        ExtractedRegion extracted = extractSelection(doc, raster, sel);
        if (extracted == null) {
            context.setStatusMessage("Nothing to cut (selected area is transparent).");
            return false;
        }

        PixelPatchEdit edit = buildClearPatch("Cut", doc, raster, sel);
        if (edit == null) {
            context.setStatusMessage("Nothing to cut (selected area is transparent).");
            return false;
        }

        putOnClipboards(extracted.pixels(), extracted.originX(), extracted.originY());
        session.history().execute(edit);
        context.setStatusMessage("Cut " + extracted.pixels().width() + " × " + extracted.pixels().height());
        return true;
    }

    boolean paste(EditorContext context, DocumentSession session) {
        if (session == null) {
            context.setStatusMessage("Open or create a document before pasting.");
            return false;
        }
        ExtractedRegion payload = readFromClipboard(context);
        if (payload == null) {
            return false;
        }

        Document doc = session.document();
        int ox = payload.originX();
        int oy = payload.originY();
        Rect placedBounds = new Rect(ox, oy, payload.pixels().width(), payload.pixels().height());
        if (placedBounds.intersect(doc.bounds()).isEmpty()) {
            ox = 0;
            oy = 0;
        }

        int activeIdx = doc.indexOfLayer(doc.activeLayerId());
        int insertIdx = activeIdx >= 0 ? activeIdx + 1 : doc.layerCount();
        RasterLayer pasted = new RasterLayer(nextPastedLayerName(doc), payload.pixels(), ox, oy);
        session.history().execute(LayerStructureEdit.addLayer(insertIdx, pasted, doc.activeLayerId()));
        context.setStatusMessage("Pasted as \"" + pasted.name() + "\"");
        return true;
    }

    boolean clear(EditorContext context, DocumentSession session) {
        if (session == null) {
            context.setStatusMessage("Open a document before clearing.");
            return false;
        }
        Document doc = session.document();
        RasterLayer raster = validateEditableTarget(context, doc, "clear");
        if (raster == null) {
            return false;
        }
        Selection sel = doc.selection();
        if (sel != null && sel.isEmpty()) {
            context.setStatusMessage("Selection is empty.");
            return false;
        }

        PixelPatchEdit edit = buildClearPatch("Clear", doc, raster, sel);
        if (edit == null) {
            context.setStatusMessage("Nothing to clear (selected area is already transparent).");
            return false;
        }
        session.history().execute(edit);
        context.setStatusMessage("");
        return true;
    }

    boolean fill(EditorContext context, DocumentSession session, int fillArgb, double opacity) {
        if (session == null) {
            context.setStatusMessage("Open a document before filling.");
            return false;
        }
        Document doc = session.document();
        RasterLayer raster = validateEditableTarget(context, doc, "fill");
        if (raster == null) {
            return false;
        }
        Selection sel = doc.selection();
        if (sel != null && sel.isEmpty()) {
            context.setStatusMessage("Selection is empty.");
            return false;
        }

        Rect docBounds = doc.bounds();
        Rect scanRect = sel == null ? docBounds : sel.bounds().intersect(docBounds);
        if (scanRect.isEmpty()) {
            context.setStatusMessage("Selection is empty.");
            return false;
        }

        Rect layerBounds = raster.bounds();
        int[] layerData = raster.pixels().data();
        int lw = raster.pixels().width();
        int ox = raster.offsetX();
        int oy = raster.offsetY();

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        boolean needsEnlargement = false;

        for (int docY = scanRect.y(); docY < scanRect.bottom(); docY++) {
            for (int docX = scanRect.x(); docX < scanRect.right(); docX++) {
                int selCov = sel == null ? 255 : sel.coverage(docX, docY);
                if (selCov == 0) {
                    continue;
                }
                boolean insideLayer = layerBounds.contains(docX, docY);
                int orig = insideLayer ? layerData[(docY - oy) * lw + (docX - ox)] : 0;
                int filled = Blend.blendOver(orig, fillArgb, BlendMode.NORMAL, opacity, selCov);
                if (filled != orig) {
                    if (docX < minX) {
                        minX = docX;
                    }
                    if (docX > maxX) {
                        maxX = docX;
                    }
                    if (docY < minY) {
                        minY = docY;
                    }
                    if (docY > maxY) {
                        maxY = docY;
                    }
                    if (!insideLayer) {
                        needsEnlargement = true;
                    }
                }
            }
        }

        if (maxX < minX) {
            context.setStatusMessage("No pixels changed.");
            return false;
        }

        Rect changedDocRect = new Rect(minX, minY, maxX - minX + 1, maxY - minY + 1);
        int patchW = changedDocRect.width();
        int patchH = changedDocRect.height();
        PixelImage afterPatch = new PixelImage(patchW, patchH);
        int[] afterData = afterPatch.data();

        for (int row = 0; row < patchH; row++) {
            int docY = changedDocRect.y() + row;
            int patchRow = row * patchW;
            for (int col = 0; col < patchW; col++) {
                int docX = changedDocRect.x() + col;
                int orig = layerBounds.contains(docX, docY)
                        ? layerData[(docY - oy) * lw + (docX - ox)]
                        : 0;
                int selCov = sel == null ? 255 : sel.coverage(docX, docY);
                afterData[patchRow + col] = selCov == 0
                        ? orig
                        : Blend.blendOver(orig, fillArgb, BlendMode.NORMAL, opacity, selCov);
            }
        }

        PixelPatchEdit edit;
        if (needsEnlargement) {
            Rect newBounds = docBounds.union(layerBounds);
            Rect newLayerRegion = changedDocRect.translate(-newBounds.x(), -newBounds.y());
            edit = PixelPatchEdit.withLayerEnlargement(
                    "Fill",
                    raster.id(),
                    ox,
                    oy,
                    raster.pixels(),
                    newBounds.x(),
                    newBounds.y(),
                    newBounds.width(),
                    newBounds.height(),
                    newLayerRegion,
                    afterPatch);
        } else {
            Rect layerRegion = changedDocRect.translate(-ox, -oy);
            PixelImage beforePatch = raster.pixels().copyRegion(layerRegion);
            edit = new PixelPatchEdit("Fill", raster.id(), layerRegion, beforePatch, afterPatch);
        }

        session.history().execute(edit);
        context.setStatusMessage("");
        return true;
    }

    static RasterLayer validateCopySource(EditorContext context, Document doc) {
        if (doc == null) {
            context.setStatusMessage("No open document.");
            return null;
        }
        Layer active = doc.activeLayer().orElse(null);
        if (active == null) {
            context.setStatusMessage("Select a layer first.");
            return null;
        }
        if (!(active instanceof RasterLayer raster)) {
            context.setStatusMessage("Select a raster layer to copy.");
            return null;
        }
        return raster;
    }

    static RasterLayer validateEditableTarget(EditorContext context, Document doc, String verb) {
        if (doc == null) {
            context.setStatusMessage("No open document.");
            return null;
        }
        Layer active = doc.activeLayer().orElse(null);
        if (active == null) {
            context.setStatusMessage("Select a layer first.");
            return null;
        }
        if (!(active instanceof RasterLayer raster)) {
            context.setStatusMessage("Cannot " + verb + " on a non-raster layer.");
            return null;
        }
        if (!raster.visible()) {
            context.setStatusMessage("Cannot " + verb + " on a hidden layer.");
            return null;
        }
        if (raster.locked()) {
            context.setStatusMessage("Cannot " + verb + " on a locked layer. Unlock it first.");
            return null;
        }
        return raster;
    }

    static PixelImage fromFxImage(Image fxImage) {
        if (fxImage == null) {
            return null;
        }
        long widthLong = Math.round(fxImage.getWidth());
        long heightLong = Math.round(fxImage.getHeight());
        DocumentLimits.validateDimensions(widthLong, heightLong);
        int width = (int) widthLong;
        int height = (int) heightLong;
        PixelReader reader = fxImage.getPixelReader();
        if (reader == null) {
            throw new PhotonestException("Clipboard image cannot be read.");
        }
        PixelImage out = new PixelImage(width, height);
        reader.getPixels(0, 0, width, height, PixelFormat.getIntArgbInstance(), out.data(), 0, width);
        return out;
    }

    static WritableImage toFxImage(PixelImage image) {
        Objects.requireNonNull(image, "image");
        WritableImage fxImage = new WritableImage(image.width(), image.height());
        PixelWriter writer = fxImage.getPixelWriter();
        writer.setPixels(
                0,
                0,
                image.width(),
                image.height(),
                PixelFormat.getIntArgbInstance(),
                image.data(),
                0,
                image.width());
        return fxImage;
    }

    private void putOnClipboards(PixelImage pixels, int originX, int originY) {
        String id = UUID.randomUUID().toString();
        this.lastClipboardId = id;
        this.lastCopiedPixels = pixels.copy();
        this.lastCopiedOffsetX = originX;
        this.lastCopiedOffsetY = originY;

        try {
            WritableImage fxImg = toFxImage(pixels);
            gateway.write(fxImg, id);
        } catch (RuntimeException ex) {
            LOGGER.log(Level.WARNING, "Failed to write image to system clipboard; keeping internal clipboard", ex);
        }
    }

    private ExtractedRegion readFromClipboard(EditorContext context) {
        try {
            String clipId = gateway.readPhotonestId();
            if (clipId != null
                    && Objects.equals(lastClipboardId, clipId)
                    && lastCopiedPixels != null) {
                return new ExtractedRegion(lastCopiedPixels.copy(), lastCopiedOffsetX, lastCopiedOffsetY);
            }
            Image fxImg = gateway.readImage();
            if (fxImg != null) {
                PixelImage imported = fromFxImage(fxImg);
                if (imported != null) {
                    return new ExtractedRegion(imported, 0, 0);
                }
            }
            if (gateway.isEmpty() && lastCopiedPixels != null) {
                return new ExtractedRegion(lastCopiedPixels.copy(), lastCopiedOffsetX, lastCopiedOffsetY);
            }
        } catch (PhotonestException ex) {
            context.setStatusMessage(ex.getMessage());
            return null;
        } catch (RuntimeException ex) {
            LOGGER.log(Level.WARNING, "Failed to read image from system clipboard", ex);
            if (lastCopiedPixels != null) {
                return new ExtractedRegion(lastCopiedPixels.copy(), lastCopiedOffsetX, lastCopiedOffsetY);
            }
        }
        context.setStatusMessage("Clipboard does not contain an image.");
        return null;
    }

    private static ExtractedRegion extractSelection(Document doc, RasterLayer raster, Selection sel) {
        Rect region = doc.bounds().intersect(raster.bounds());
        if (sel != null) {
            region = region.intersect(sel.bounds());
        }
        if (region.isEmpty()) {
            return null;
        }

        int[] src = raster.pixels().data();
        int sw = raster.pixels().width();
        int ox = raster.offsetX();
        int oy = raster.offsetY();
        int w = region.width();
        int h = region.height();
        int startX = region.x();
        int startY = region.y();

        PixelImage out = new PixelImage(w, h);
        int[] dst = out.data();
        boolean anyVisible = false;

        for (int row = 0; row < h; row++) {
            int docY = startY + row;
            int srcRow = (docY - oy) * sw;
            int dstRow = row * w;
            for (int col = 0; col < w; col++) {
                int docX = startX + col;
                int argb = src[srcRow + (docX - ox)];
                int a = (argb >>> 24) & 0xFF;
                if (a == 0) {
                    continue;
                }
                int maskVal = sel == null ? 255 : sel.coverage(docX, docY);
                if (maskVal == 0) {
                    continue;
                }
                int outA = maskVal == 255 ? a : (a * maskVal + 127) / 255;
                if (outA != 0) {
                    dst[dstRow + col] = (outA << 24) | (argb & 0x00FFFFFF);
                    anyVisible = true;
                }
            }
        }
        return anyVisible ? new ExtractedRegion(out, startX, startY) : null;
    }

    private static PixelPatchEdit buildClearPatch(
            String label, Document doc, RasterLayer raster, Selection sel) {
        Rect scanRect = doc.bounds().intersect(raster.bounds());
        if (sel != null) {
            scanRect = scanRect.intersect(sel.bounds());
        }
        if (scanRect.isEmpty()) {
            return null;
        }

        int[] src = raster.pixels().data();
        int sw = raster.pixels().width();
        int ox = raster.offsetX();
        int oy = raster.offsetY();

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;

        for (int docY = scanRect.y(); docY < scanRect.bottom(); docY++) {
            int srcRow = (docY - oy) * sw;
            for (int docX = scanRect.x(); docX < scanRect.right(); docX++) {
                int orig = src[srcRow + (docX - ox)];
                int origA = (orig >>> 24) & 0xFF;
                if (origA == 0) {
                    continue;
                }
                int maskVal = sel == null ? 255 : sel.coverage(docX, docY);
                if (maskVal == 0) {
                    continue;
                }
                int newA = maskVal == 255 ? 0 : (origA * (255 - maskVal) + 127) / 255;
                if (newA != origA) {
                    if (docX < minX) {
                        minX = docX;
                    }
                    if (docX > maxX) {
                        maxX = docX;
                    }
                    if (docY < minY) {
                        minY = docY;
                    }
                    if (docY > maxY) {
                        maxY = docY;
                    }
                }
            }
        }

        if (maxX < minX) {
            return null;
        }

        Rect changedDocRect = new Rect(minX, minY, maxX - minX + 1, maxY - minY + 1);
        Rect layerRegion = changedDocRect.translate(-ox, -oy);
        PixelImage beforePatch = raster.pixels().copyRegion(layerRegion);
        PixelImage afterPatch = new PixelImage(layerRegion.width(), layerRegion.height());
        int[] beforeData = beforePatch.data();
        int[] afterData = afterPatch.data();
        int pw = layerRegion.width();
        int ph = layerRegion.height();

        for (int row = 0; row < ph; row++) {
            int docY = changedDocRect.y() + row;
            int patchRow = row * pw;
            for (int col = 0; col < pw; col++) {
                int docX = changedDocRect.x() + col;
                int orig = beforeData[patchRow + col];
                int origA = (orig >>> 24) & 0xFF;
                if (origA == 0) {
                    afterData[patchRow + col] = 0;
                    continue;
                }
                int maskVal = sel == null ? 255 : sel.coverage(docX, docY);
                if (maskVal == 0) {
                    afterData[patchRow + col] = orig;
                } else if (maskVal == 255) {
                    afterData[patchRow + col] = 0;
                } else {
                    int newA = (origA * (255 - maskVal) + 127) / 255;
                    afterData[patchRow + col] = newA == 0 ? 0 : (newA << 24) | (orig & 0x00FFFFFF);
                }
            }
        }

        return new PixelPatchEdit(label, raster.id(), layerRegion, beforePatch, afterPatch);
    }

    private static String nextPastedLayerName(Document doc) {
        int index = 1;
        while (true) {
            String candidate = index == 1 ? "Pasted Layer" : "Pasted Layer " + index;
            boolean exists = false;
            for (Layer layer : doc.layers()) {
                if (layer.name().equals(candidate)) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                return candidate;
            }
            index++;
        }
    }

    private record ExtractedRegion(PixelImage pixels, int originX, int originY) {}
}
