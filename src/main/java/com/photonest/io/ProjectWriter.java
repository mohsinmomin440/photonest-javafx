package com.photonest.io;

import com.photonest.core.AdjustmentLayer;
import com.photonest.core.CancelToken;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Guide;
import com.photonest.core.Layer;
import com.photonest.core.LayerStyle;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Selection;
import com.photonest.core.TextLayer;
import com.photonest.core.TextSpec;
import com.photonest.io.ProjectManifest.LayerEntry;
import com.photonest.io.ProjectManifest.Manifest;
import com.photonest.io.ProjectManifest.TextSpecDto;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes a {@link Document} snapshot to a {@code .pnest} ZIP archive atomically via a temporary
 * file in the target directory. Never modifies the live document.
 */
public final class ProjectWriter {

    private static final String MANIFEST_ENTRY = "manifest.json";
    private static final String PREVIEW_ENTRY = "preview.png";
    private static final String SELECTION_ENTRY = "masks/selection.png";

    private ProjectWriter() {}

    /**
     * Writes {@code doc} and optional {@code preview} to {@code target}.
     */
    public static void write(Document doc, PixelImage preview, Path target) {
        write(doc, preview, target, CancelToken.none());
    }

    /**
     * Writes {@code doc} and optional {@code preview} to {@code target}, checking {@code token}
     * between entries and cleaning up temporary files on failure or cancellation.
     */
    public static void write(Document doc, PixelImage preview, Path target, CancelToken token) {
        Objects.requireNonNull(doc, "doc");
        Objects.requireNonNull(target, "target");
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();

        AtomicFileOps.writeAtomically(
                target,
                ".photonest-project-",
                true,
                "Could not save project to",
                effectiveToken,
                tempFile -> writeArchive(doc, preview, tempFile, effectiveToken));
    }

    private static void writeArchive(
            Document doc, PixelImage preview, Path tempFile, CancelToken token) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(
                new BufferedOutputStream(Files.newOutputStream(tempFile)),
                StandardCharsets.UTF_8)) {
            List<LayerEntry> layerEntries = writeLayers(doc.layers(), zos, token);

            String selectionEntry = null;
            Selection selection = doc.selection();
            if (selection != null) {
                token.throwIfCancelled();
                writeMaskEntry(SELECTION_ENTRY, selection.mask(), zos, token);
                selectionEntry = SELECTION_ENTRY;
            }

            token.throwIfCancelled();
            List<java.util.Map<String, Object>> guideEntries = new ArrayList<>(doc.guides().size());
            for (Guide guide : doc.guides()) {
                guideEntries.add(java.util.Map.of(
                        "axis", guide.axis().name(),
                        "position", guide.position()));
            }
            Manifest manifest = new Manifest(
                    ProjectManifest.CURRENT_FORMAT_VERSION,
                    doc.width(),
                    doc.height(),
                    doc.activeLayerId() != null ? doc.activeLayerId().toString() : null,
                    selectionEntry,
                    layerEntries,
                    guideEntries);
            writeManifestEntry(manifest, zos);

            if (preview != null) {
                token.throwIfCancelled();
                zos.putNextEntry(new ZipEntry(PREVIEW_ENTRY));
                ProjectPngCodec.writePreviewPng(preview, zos, token);
                zos.closeEntry();
            }
        }
    }

    private static List<LayerEntry> writeLayers(
            List<Layer> layers, ZipOutputStream zos, CancelToken token) throws IOException {
        List<LayerEntry> entries = new ArrayList<>(layers.size());
        for (Layer layer : layers) {
            token.throwIfCancelled();
            entries.add(writeLayer(layer, zos, token));
        }
        return entries;
    }

    private static LayerEntry writeLayer(
            Layer layer, ZipOutputStream zos, CancelToken token) throws IOException {
        String id = layer.id().toString();
        String maskEntry = null;
        Mask mask = layer.mask();
        if (mask != null) {
            maskEntry = "masks/" + id + ".png";
            writeMaskEntry(maskEntry, mask, zos, token);
        }

        LayerEntry entry = switch (layer) {
            case RasterLayer raster -> {
                String imageEntry = "layers/" + id + ".png";
                token.throwIfCancelled();
                zos.putNextEntry(new ZipEntry(imageEntry));
                ProjectPngCodec.writeStraightArgbPng(raster.pixels(), zos, token);
                zos.closeEntry();
                yield LayerEntry.raster(
                        id,
                        raster.name(),
                        raster.visible(),
                        raster.locked(),
                        raster.opacity(),
                        raster.blendMode().name(),
                        raster.clipped(),
                        maskEntry,
                        raster.maskEnabled(),
                        imageEntry,
                        raster.offsetX(),
                        raster.offsetY());
            }
            case AdjustmentLayer adjustment -> LayerEntry.adjustment(
                    id,
                    adjustment.name(),
                    adjustment.visible(),
                    adjustment.locked(),
                    adjustment.opacity(),
                    adjustment.blendMode().name(),
                    adjustment.clipped(),
                    maskEntry,
                    adjustment.maskEnabled(),
                    adjustment.filterId(),
                    adjustment.parameters());
            case GroupLayer group -> {
                List<LayerEntry> children = writeLayers(group.children(), zos, token);
                yield LayerEntry.group(
                        id,
                        group.name(),
                        group.visible(),
                        group.locked(),
                        group.opacity(),
                        group.blendMode().name(),
                        group.clipped(),
                        maskEntry,
                        group.maskEnabled(),
                        group.expanded(),
                        children);
            }
            case TextLayer textLayer -> {
                String imageEntry = "layers/" + id + ".png";
                token.throwIfCancelled();
                zos.putNextEntry(new ZipEntry(imageEntry));
                ProjectPngCodec.writeStraightArgbPng(textLayer.cachedRaster(), zos, token);
                zos.closeEntry();
                TextSpec spec = textLayer.spec();
                TextSpecDto dto = new TextSpecDto(
                        spec.text(),
                        spec.fontFamily(),
                        spec.fontSize(),
                        spec.argb(),
                        spec.bold(),
                        spec.italic(),
                        spec.alignment().name());
                yield LayerEntry.text(
                        id,
                        textLayer.name(),
                        textLayer.visible(),
                        textLayer.locked(),
                        textLayer.opacity(),
                        textLayer.blendMode().name(),
                        textLayer.clipped(),
                        maskEntry,
                        textLayer.maskEnabled(),
                        imageEntry,
                        textLayer.offsetX(),
                        textLayer.offsetY(),
                        dto);
            }
        };
        if (layer.style().isActive()) {
            LayerStyle s = layer.style();
            entry = entry.withStyle(new ProjectManifest.LayerStyleDto(
                    s.dropShadowEnabled(),
                    s.shadowColorArgb(),
                    s.shadowOpacity(),
                    s.shadowOffsetX(),
                    s.shadowOffsetY(),
                    s.shadowRadius(),
                    s.strokeEnabled(),
                    s.strokeColorArgb(),
                    s.strokeSize(),
                    s.glowEnabled(),
                    s.glowColorArgb(),
                    s.glowOpacity(),
                    s.glowRadius()));
        }
        return entry;
    }

    private static void writeMaskEntry(
            String entryName, Mask mask, ZipOutputStream zos, CancelToken token) throws IOException {
        token.throwIfCancelled();
        zos.putNextEntry(new ZipEntry(entryName));
        ProjectPngCodec.writeGrayMaskPng(mask, zos, token);
        zos.closeEntry();
    }

    private static void writeManifestEntry(Manifest manifest, ZipOutputStream zos)
            throws IOException {
        zos.putNextEntry(new ZipEntry(MANIFEST_ENTRY));
        byte[] json = ProjectManifest.MAPPER.writeValueAsBytes(manifest);
        zos.write(json);
        zos.closeEntry();
    }
}
