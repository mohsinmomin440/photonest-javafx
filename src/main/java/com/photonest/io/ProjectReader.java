package com.photonest.io;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.photonest.core.Adjustment;
import com.photonest.core.AdjustmentLayer;
import com.photonest.core.BlendMode;
import com.photonest.core.CancelToken;
import com.photonest.core.Document;
import com.photonest.core.DocumentLimits;
import com.photonest.core.GroupLayer;
import com.photonest.core.Guide;
import com.photonest.core.Layer;
import com.photonest.core.LayerStyle;
import com.photonest.core.Mask;
import com.photonest.core.PhotonestException;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Selection;
import com.photonest.core.TextLayer;
import com.photonest.core.TextSpec;
import com.photonest.filter.FilterRegistry;
import com.photonest.io.ProjectManifest.LayerEntry;
import com.photonest.io.ProjectManifest.Manifest;
import com.photonest.io.ProjectManifest.TextSpecDto;
import com.photonest.io.ProjectPngCodec.BudgetTracker;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Safely reads untrusted {@code .pnest} project archives into a {@link Document} without
 * extracting files to disk, enforcing manifest bounds, path safety, dimension pre-checks,
 * and a total decoded-byte budget.
 */
public final class ProjectReader {

    private static final String MANIFEST_ENTRY = "manifest.json";
    private static final long MAX_MANIFEST_BYTES = 4L * 1024 * 1024;
    private static final long MAX_ENTRY_BYTES = 160L * 1024 * 1024;
    private static final long MAX_DECODED_BYTES = 512L * 1024 * 1024;
    private static final int MAX_GROUP_DEPTH = 64;

    private ProjectReader() {}

    /**
     * Reads {@code source} using {@code registry} to reconstruct adjustment layers.
     */
    public static Document read(Path source, FilterRegistry registry) {
        return read(source, registry, CancelToken.none());
    }

    /**
     * Reads {@code source} using {@code registry} to reconstruct adjustment layers, checking
     * {@code token} between archive entries and image rows.
     */
    public static Document read(Path source, FilterRegistry registry, CancelToken token) {
        Objects.requireNonNull(registry, "registry");
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();
        validateReadableFile(source);

        String fileName = displayName(source);
        try (ZipFile zipFile = new ZipFile(source.toFile(), StandardCharsets.UTF_8)) {
            Manifest manifest = readManifest(zipFile, fileName, effectiveToken);
            validateManifestHeader(manifest);

            Document doc = new Document(manifest.width(), manifest.height());
            BudgetTracker budget = new BudgetTracker(MAX_DECODED_BYTES);
            Set<UUID> seenLayerIds = new HashSet<>();
            Set<String> referencedEntries = new HashSet<>();

            List<Layer> layers = readLayers(
                    manifest.layers(),
                    zipFile,
                    manifest.width(),
                    manifest.height(),
                    registry,
                    budget,
                    seenLayerIds,
                    referencedEntries,
                    0,
                    effectiveToken);
            doc.setLayers(layers);

            if (manifest.selectionEntry() != null) {
                Mask selectionMask = readMaskEntry(
                        zipFile,
                        manifest.selectionEntry(),
                        manifest.width(),
                        manifest.height(),
                        budget,
                        referencedEntries,
                        effectiveToken);
                doc.setSelection(new Selection(selectionMask));
            }

            if (manifest.activeLayerId() != null && !manifest.activeLayerId().isBlank()) {
                UUID activeId = parseUuid(manifest.activeLayerId(), "activeLayerId");
                if (seenLayerIds.contains(activeId)) {
                    doc.setActiveLayerId(activeId);
                }
            }
            if (manifest.guides() != null) {
                List<Guide> loadedGuides = new ArrayList<>();
                for (java.util.Map<String, Object> rawGuide : manifest.guides()) {
                    if (rawGuide == null) {
                        continue;
                    }
                    Object axisObj = rawGuide.get("axis");
                    Object posObj = rawGuide.get("position");
                    if (axisObj instanceof String axisStr && posObj instanceof Number posNum) {
                        try {
                            loadedGuides.add(new Guide(
                                    Guide.Axis.valueOf(axisStr.toUpperCase(java.util.Locale.ROOT)),
                                    posNum.doubleValue()));
                        } catch (IllegalArgumentException ignored) {
                            // Ignore malformed optional guide entry
                        }
                    }
                }
                doc.setGuides(loadedGuides);
            }

            return doc;
        } catch (CancellationException | PhotonestException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            if (effectiveToken.isCancelled()) {
                effectiveToken.throwIfCancelled();
            }
            throw new PhotonestException("Invalid or unreadable project file: " + fileName, e);
        }
    }

    private static Manifest readManifest(ZipFile zipFile, String fileName, CancelToken token)
            throws IOException {
        token.throwIfCancelled();
        ZipEntry entry = zipFile.getEntry(MANIFEST_ENTRY);
        if (entry == null || entry.isDirectory()) {
            throw new PhotonestException(
                    "Project file \"" + fileName + "\" is missing manifest.json.");
        }
        long declaredSize = entry.getSize();
        if (declaredSize > MAX_MANIFEST_BYTES) {
            throw new PhotonestException(
                    "Project manifest in \"" + fileName + "\" exceeds maximum size.");
        }
        byte[] jsonBytes;
        try (InputStream raw = zipFile.getInputStream(entry);
                InputStream bounded = ProjectPngCodec.boundedStream(raw, MAX_MANIFEST_BYTES, MANIFEST_ENTRY)) {
            jsonBytes = bounded.readAllBytes();
        }
        try {
            return ProjectManifest.MAPPER.readValue(jsonBytes, Manifest.class);
        } catch (JsonProcessingException e) {
            throw new PhotonestException(
                    "Project file \"" + fileName + "\" has an invalid manifest.", e);
        }
    }

    private static void validateManifestHeader(Manifest manifest) {
        if (manifest == null) {
            throw new PhotonestException("Project manifest is empty.");
        }
        if (manifest.formatVersion() < 1
                || manifest.formatVersion() > ProjectManifest.CURRENT_FORMAT_VERSION) {
            throw new PhotonestException(
                    "This project was saved by a newer or unsupported version of Photonest "
                            + "(format version " + manifest.formatVersion() + ").");
        }
        DocumentLimits.validateDimensions(manifest.width(), manifest.height());
        if (manifest.layers() == null) {
            throw new PhotonestException("Project manifest is missing layers.");
        }
    }

    private static List<Layer> readLayers(
            List<LayerEntry> entries,
            ZipFile zipFile,
            int docWidth,
            int docHeight,
            FilterRegistry registry,
            BudgetTracker budget,
            Set<UUID> seenLayerIds,
            Set<String> referencedEntries,
            int depth,
            CancelToken token)
            throws IOException {
        if (depth > MAX_GROUP_DEPTH) {
            throw new PhotonestException("Project layer groups exceed maximum nesting depth.");
        }
        List<Layer> result = new ArrayList<>(entries.size());
        for (LayerEntry entry : entries) {
            token.throwIfCancelled();
            result.add(readLayer(
                    entry,
                    zipFile,
                    docWidth,
                    docHeight,
                    registry,
                    budget,
                    seenLayerIds,
                    referencedEntries,
                    depth,
                    token));
        }
        return result;
    }

    private static Layer readLayer(
            LayerEntry entry,
            ZipFile zipFile,
            int docWidth,
            int docHeight,
            FilterRegistry registry,
            BudgetTracker budget,
            Set<UUID> seenLayerIds,
            Set<String> referencedEntries,
            int depth,
            CancelToken token)
            throws IOException {
        if (entry == null) {
            throw new PhotonestException("Project manifest contains a null layer entry.");
        }
        if (entry.type() == null || entry.name() == null) {
            throw new PhotonestException("Project layer entry is missing type or name.");
        }
        if (Double.isNaN(entry.opacity()) || entry.opacity() < 0.0 || entry.opacity() > 1.0) {
            throw new PhotonestException(
                    "Invalid opacity " + entry.opacity() + " for layer \"" + entry.name() + "\".");
        }
        UUID id = parseUuid(entry.id(), "layer id");
        if (!seenLayerIds.add(id)) {
            throw new PhotonestException("Duplicate layer id in project: " + id);
        }
        BlendMode blendMode = parseBlendMode(entry.blendMode());

        Mask mask = null;
        if (entry.maskEntry() != null) {
            mask = readMaskEntry(
                    zipFile,
                    entry.maskEntry(),
                    docWidth,
                    docHeight,
                    budget,
                    referencedEntries,
                    token);
        }

        Layer loaded = switch (entry.type()) {
            case "raster" -> {
                if (entry.imageEntry() == null || entry.offsetX() == null || entry.offsetY() == null) {
                    throw new PhotonestException(
                            "Raster layer \"" + entry.name() + "\" is missing imageEntry or offset.");
                }
                PixelImage pixels = readImageEntry(
                        zipFile, entry.imageEntry(), budget, referencedEntries, token);
                yield new RasterLayer(
                        id,
                        entry.name(),
                        entry.visible(),
                        entry.locked(),
                        entry.opacity(),
                        blendMode,
                        entry.clipped(),
                        mask,
                        entry.maskEnabled(),
                        pixels,
                        entry.offsetX(),
                        entry.offsetY());
            }
            case "adjustment" -> {
                String filterId = entry.filterId();
                if (filterId == null || filterId.isBlank()) {
                    throw new PhotonestException(
                            "Adjustment layer \"" + entry.name() + "\" is missing filterId.");
                }
                Map<String, Object> params = entry.parameters() != null ? entry.parameters() : Map.of();
                Adjustment adjustment;
                try {
                    adjustment = registry.createAdjustment(filterId, params)
                            .orElseThrow(() -> new PhotonestException(
                                    "Unknown adjustment filter: " + filterId));
                } catch (PhotonestException e) {
                    throw e;
                } catch (RuntimeException e) {
                    throw new PhotonestException(
                            "Invalid parameters for adjustment filter \"" + filterId + "\".", e);
                }
                yield new AdjustmentLayer(
                        id,
                        entry.name(),
                        entry.visible(),
                        entry.locked(),
                        entry.opacity(),
                        blendMode,
                        entry.clipped(),
                        mask,
                        entry.maskEnabled(),
                        adjustment,
                        params);
            }
            case "group" -> {
                List<LayerEntry> childEntries =
                        entry.children() != null ? entry.children() : List.of();
                List<Layer> children = readLayers(
                        childEntries,
                        zipFile,
                        docWidth,
                        docHeight,
                        registry,
                        budget,
                        seenLayerIds,
                        referencedEntries,
                        depth + 1,
                        token);
                boolean expanded = entry.expanded() == null || entry.expanded();
                yield new GroupLayer(
                        id,
                        entry.name(),
                        entry.visible(),
                        entry.locked(),
                        entry.opacity(),
                        blendMode,
                        entry.clipped(),
                        mask,
                        entry.maskEnabled(),
                        children,
                        expanded);
            }
            case "text" -> {
                if (entry.imageEntry() == null
                        || entry.offsetX() == null
                        || entry.offsetY() == null
                        || entry.textSpec() == null) {
                    throw new PhotonestException(
                            "Text layer \"" + entry.name() + "\" is missing imageEntry, offset, or textSpec.");
                }
                PixelImage cachedRaster = readImageEntry(
                        zipFile, entry.imageEntry(), budget, referencedEntries, token);
                TextSpecDto dto = entry.textSpec();
                TextSpec.Alignment align = parseTextAlignment(dto.alignment());
                TextSpec spec = new TextSpec(
                        dto.text(),
                        dto.fontFamily(),
                        dto.fontSize(),
                        dto.argb(),
                        dto.bold(),
                        dto.italic(),
                        align);
                yield new TextLayer(
                        id,
                        entry.name(),
                        entry.visible(),
                        entry.locked(),
                        entry.opacity(),
                        blendMode,
                        entry.clipped(),
                        mask,
                        entry.maskEnabled(),
                        spec,
                        cachedRaster,
                        entry.offsetX(),
                        entry.offsetY());
            }
            default -> throw new PhotonestException("Unknown layer type: " + entry.type());
        };
        if (entry.style() != null) {
            ProjectManifest.LayerStyleDto s = entry.style();
            loaded.setStyle(new LayerStyle(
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
        return loaded;
    }

    private static PixelImage readImageEntry(
            ZipFile zipFile,
            String entryName,
            BudgetTracker budget,
            Set<String> referencedEntries,
            CancelToken token)
            throws IOException {
        ZipEntry entry = validateAndLookupEntry(zipFile, entryName, "layers/", referencedEntries);
        try (InputStream raw = zipFile.getInputStream(entry);
                InputStream bounded = ProjectPngCodec.boundedStream(raw, MAX_ENTRY_BYTES, entryName)) {
            return ProjectPngCodec.readStraightArgbPng(bounded, entryName, budget, token);
        }
    }

    private static Mask readMaskEntry(
            ZipFile zipFile,
            String entryName,
            int docWidth,
            int docHeight,
            BudgetTracker budget,
            Set<String> referencedEntries,
            CancelToken token)
            throws IOException {
        ZipEntry entry = validateAndLookupEntry(zipFile, entryName, "masks/", referencedEntries);
        try (InputStream raw = zipFile.getInputStream(entry);
                InputStream bounded = ProjectPngCodec.boundedStream(raw, MAX_ENTRY_BYTES, entryName)) {
            return ProjectPngCodec.readGrayMaskPng(
                    bounded, entryName, docWidth, docHeight, budget, token);
        }
    }

    private static ZipEntry validateAndLookupEntry(
            ZipFile zipFile,
            String entryName,
            String requiredPrefix,
            Set<String> referencedEntries) {
        if (entryName == null || entryName.isBlank()) {
            throw new PhotonestException("Archive entry name must not be blank.");
        }
        if (entryName.startsWith("/")
                || entryName.contains("\\")
                || entryName.contains("..")
                || entryName.indexOf('\0') >= 0
                || !entryName.startsWith(requiredPrefix)) {
            throw new PhotonestException("Unsafe archive entry path: " + entryName);
        }
        if (!referencedEntries.add(entryName)) {
            throw new PhotonestException("Duplicate archive entry reference: " + entryName);
        }
        ZipEntry entry = zipFile.getEntry(entryName);
        if (entry == null || entry.isDirectory()) {
            throw new PhotonestException("Missing archive entry: " + entryName);
        }
        long declaredSize = entry.getSize();
        if (declaredSize > MAX_ENTRY_BYTES) {
            throw new PhotonestException("Archive entry exceeds maximum size: " + entryName);
        }
        return entry;
    }

    private static UUID parseUuid(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new PhotonestException("Missing " + fieldName + " in project manifest.");
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new PhotonestException("Invalid " + fieldName + ": " + value, e);
        }
    }

    private static TextSpec.Alignment parseTextAlignment(String value) {
        if (value == null || value.isBlank()) {
            return TextSpec.Alignment.LEFT;
        }
        try {
            return TextSpec.Alignment.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new PhotonestException("Unknown text alignment in project manifest: " + value, e);
        }
    }

    private static BlendMode parseBlendMode(String value) {
        if (value == null || value.isBlank()) {
            throw new PhotonestException("Missing blendMode in project manifest.");
        }
        try {
            return BlendMode.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new PhotonestException("Unknown blendMode in project manifest: " + value, e);
        }
    }

    private static void validateReadableFile(Path path) {
        if (path == null) {
            throw new PhotonestException("No project file specified.");
        }
        String fileName = displayName(path);
        if (!Files.exists(path)) {
            throw new PhotonestException("Project file does not exist: " + fileName);
        }
        if (!Files.isRegularFile(path)) {
            throw new PhotonestException("Not a regular project file: " + fileName);
        }
        if (!Files.isReadable(path)) {
            throw new PhotonestException("Project file is not readable: " + fileName);
        }
    }

    private static String displayName(Path path) {
        Path fileName = path.getFileName();
        return fileName != null ? fileName.toString() : path.toString();
    }
}
