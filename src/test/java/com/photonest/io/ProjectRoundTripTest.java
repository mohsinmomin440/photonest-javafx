package com.photonest.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Adjustment;
import com.photonest.core.AdjustmentLayer;
import com.photonest.core.BlendMode;
import com.photonest.core.CancelToken;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Layer;
import com.photonest.core.Mask;
import com.photonest.core.PhotonestException;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Selection;
import com.photonest.core.TextLayer;
import com.photonest.core.TextSpec;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import com.photonest.filter.adjust.BrightnessContrastFilter;
import com.photonest.filter.adjust.ColorBalanceFilter;
import com.photonest.filter.adjust.CurvesFilter;
import com.photonest.filter.adjust.CurvesParams;
import com.photonest.filter.adjust.GrayscaleFilter;
import com.photonest.filter.adjust.LevelsFilter;
import com.photonest.filter.adjust.LevelsParams;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectRoundTripTest {

    @TempDir
    Path tempDir;

    private final FilterRegistry registry = FilterRegistry.createDefault();

    @Test
    void fullDocumentRoundTripPreservesAllLayersMasksSelectionAndPreview() throws IOException {
        Document original = buildComplexDocument();
        PixelImage preview = new PixelImage(512, 256);
        for (int i = 0; i < preview.data().length; i++) {
            preview.data()[i] = 0xFF336699;
        }

        Path target = tempDir.resolve("ફોટો પ્રોજેક્ટ 1.pnest");
        ProjectWriter.write(original, preview, target, CancelToken.none());

        assertTrue(Files.isRegularFile(target));
        assertNoTempFilesRemain(tempDir);

        try (ZipFile zf = new ZipFile(target.toFile(), StandardCharsets.UTF_8)) {
            ZipEntry previewEntry = zf.getEntry("preview.png");
            assertNotNull(previewEntry);
            try (InputStream in = zf.getInputStream(previewEntry)) {
                BufferedImage previewBi = ImageIO.read(in);
                assertNotNull(previewBi);
                assertEquals(256, previewBi.getWidth());
                assertEquals(128, previewBi.getHeight());
            }
        }

        Document loaded = ProjectReader.read(target, registry, CancelToken.none());
        assertDocumentsBitIdentical(original, loaded);
    }

    @Test
    void writeWithoutPreviewOmitsPreviewAndReadsCleanly() throws IOException {
        Document doc = new Document(12, 10);
        PixelImage pixels = new PixelImage(12, 10);
        pixels.data()[0] = 0x80123456;
        RasterLayer base = new RasterLayer("Base", pixels);
        base.setStyle(new com.photonest.core.LayerStyle(
                true, 0xFF000000, 0.7, 2, 3, 4,
                true, 0xFFFFFFFF, 1,
                false, 0xFFFFFF00, 0.5, 5));
        doc.addLayer(0, base);
        doc.setActiveLayerId(base.id());
        doc.addGuide(new com.photonest.core.Guide(com.photonest.core.Guide.Axis.HORIZONTAL, 4.0));
        doc.addGuide(new com.photonest.core.Guide(com.photonest.core.Guide.Axis.VERTICAL, 7.5));

        Path target = tempDir.resolve("no-preview.pnest");
        ProjectWriter.write(doc, null, target);

        try (ZipFile zf = new ZipFile(target.toFile(), StandardCharsets.UTF_8)) {
            assertNull(zf.getEntry("preview.png"));
        }

        Document loaded = ProjectReader.read(target, registry);
        assertDocumentsBitIdentical(doc, loaded);
    }

    @Test
    void missingAndDamagedZipArchivesAreRejected() throws IOException {
        assertThrows(
                PhotonestException.class,
                () -> ProjectReader.read(tempDir.resolve("missing.pnest"), registry));

        Path corrupt = tempDir.resolve("corrupt.pnest");
        Files.writeString(corrupt, "not a zip archive at all", StandardCharsets.UTF_8);
        assertThrows(PhotonestException.class, () -> ProjectReader.read(corrupt, registry));

        Path emptyZip = tempDir.resolve("no-manifest.pnest");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(emptyZip))) {
            zos.putNextEntry(new ZipEntry("layers/dummy.txt"));
            zos.write("hello".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        assertThrows(PhotonestException.class, () -> ProjectReader.read(emptyZip, registry));
    }

    @Test
    void futureFormatVersionUnknownFilterAndDuplicateUuidAreRejected() throws IOException {
        String validId = UUID.randomUUID().toString();

        Path futureArchive = writeCustomZip(Map.of(
                "manifest.json",
                ("""
                {
                  "formatVersion": 99,
                  "width": 16,
                  "height": 16,
                  "activeLayerId": null,
                  "selectionEntry": null,
                  "layers": [],
                  "guides": []
                }
                """).getBytes(StandardCharsets.UTF_8)));
        PhotonestException futureEx = assertThrows(
                PhotonestException.class, () -> ProjectReader.read(futureArchive, registry));
        assertTrue(futureEx.getMessage().contains("newer"));

        Path unknownFilterArchive = writeCustomZip(Map.of(
                "manifest.json",
                ("""
                {
                  "formatVersion": 1,
                  "width": 16,
                  "height": 16,
                  "activeLayerId": null,
                  "selectionEntry": null,
                  "layers": [
                    {
                      "type": "adjustment",
                      "id": "%s",
                      "name": "Unknown Adj",
                      "visible": true,
                      "locked": false,
                      "opacity": 1.0,
                      "blendMode": "NORMAL",
                      "clipped": false,
                      "maskEntry": null,
                      "maskEnabled": true,
                      "filterId": "adjust.nonexistent",
                      "parameters": {}
                    }
                  ],
                  "guides": []
                }
                """.formatted(validId)).getBytes(StandardCharsets.UTF_8)));
        assertThrows(PhotonestException.class, () -> ProjectReader.read(unknownFilterArchive, registry));

        byte[] png1x1 = encode1x1Png();
        Path duplicateUuidArchive = writeCustomZip(Map.of(
                "manifest.json",
                ("""
                {
                  "formatVersion": 1,
                  "width": 1,
                  "height": 1,
                  "activeLayerId": null,
                  "selectionEntry": null,
                  "layers": [
                    {
                      "type": "raster",
                      "id": "%s",
                      "name": "L1",
                      "visible": true,
                      "locked": false,
                      "opacity": 1.0,
                      "blendMode": "NORMAL",
                      "clipped": false,
                      "maskEntry": null,
                      "maskEnabled": true,
                      "imageEntry": "layers/a.png",
                      "offsetX": 0,
                      "offsetY": 0
                    },
                    {
                      "type": "raster",
                      "id": "%s",
                      "name": "L2",
                      "visible": true,
                      "locked": false,
                      "opacity": 1.0,
                      "blendMode": "NORMAL",
                      "clipped": false,
                      "maskEntry": null,
                      "maskEnabled": true,
                      "imageEntry": "layers/b.png",
                      "offsetX": 0,
                      "offsetY": 0
                    }
                  ],
                  "guides": []
                }
                """.formatted(validId, validId)).getBytes(StandardCharsets.UTF_8),
                "layers/a.png",
                png1x1,
                "layers/b.png",
                png1x1));
        assertThrows(PhotonestException.class, () -> ProjectReader.read(duplicateUuidArchive, registry));
    }

    @Test
    void pathTraversalAndUnreferencedEntriesAreHandledSafely() throws IOException {
        String id = UUID.randomUUID().toString();
        byte[] png1x1 = encode1x1Png();

        for (String badEntry : List.of("../evil.png", "layers/../evil.png", "/evil.png", "layers\\evil.png", "masks/wrong.png")) {
            Path traversalArchive = writeCustomZip(Map.of(
                    "manifest.json",
                    ("""
                    {
                      "formatVersion": 1,
                      "width": 1,
                      "height": 1,
                      "activeLayerId": null,
                      "selectionEntry": null,
                      "layers": [
                        {
                          "type": "raster",
                          "id": "%s",
                          "name": "Bad",
                          "visible": true,
                          "locked": false,
                          "opacity": 1.0,
                          "blendMode": "NORMAL",
                          "clipped": false,
                          "maskEntry": null,
                          "maskEnabled": true,
                          "imageEntry": "%s",
                          "offsetX": 0,
                          "offsetY": 0
                        }
                      ],
                      "guides": []
                    }
                    """.formatted(id, badEntry.replace("\\", "\\\\"))).getBytes(StandardCharsets.UTF_8),
                    badEntry,
                    png1x1));
            assertThrows(
                    PhotonestException.class,
                    () -> ProjectReader.read(traversalArchive, registry),
                    "Should reject unsafe entry: " + badEntry);
        }

        // Unreferenced extra entries in the archive must be ignored and must not break valid loading.
        Path extraEntriesArchive = writeCustomZip(Map.of(
                "manifest.json",
                ("""
                {
                  "formatVersion": 1,
                  "width": 1,
                  "height": 1,
                  "activeLayerId": "%s",
                  "selectionEntry": null,
                  "layers": [
                    {
                      "type": "raster",
                      "id": "%s",
                      "name": "Clean",
                      "visible": true,
                      "locked": false,
                      "opacity": 1.0,
                      "blendMode": "NORMAL",
                      "clipped": false,
                      "maskEntry": null,
                      "maskEnabled": true,
                      "imageEntry": "layers/%s.png",
                      "offsetX": 0,
                      "offsetY": 0
                    }
                  ],
                  "guides": []
                }
                """.formatted(id, id, id)).getBytes(StandardCharsets.UTF_8),
                "layers/" + id + ".png",
                png1x1,
                "../ignored-unreferenced.png",
                new byte[] {1, 2, 3, 4},
                "layers/extra-corrupt.png",
                new byte[] {9, 9, 9}));

        Document loaded = ProjectReader.read(extraEntriesArchive, registry);
        assertEquals(1, loaded.layerCount());
        assertEquals(UUID.fromString(id), loaded.layer(0).id());
    }

    @Test
    void truncatedOversizedAndBudgetBombPngsAreRejectedWithoutOom() throws IOException {
        String id1 = UUID.randomUUID().toString();
        byte[] validPng = encode1x1Png();
        byte[] truncatedPng = new byte[validPng.length / 2];
        System.arraycopy(validPng, 0, truncatedPng, 0, truncatedPng.length);

        Path truncatedArchive = writeCustomZip(Map.of(
                "manifest.json",
                singleRasterManifest(1, 1, id1, "layers/" + id1 + ".png"),
                "layers/" + id1 + ".png",
                truncatedPng));
        assertThrows(PhotonestException.class, () -> ProjectReader.read(truncatedArchive, registry));

        // Forged 9000x9000 PNG header (exceeds DocumentLimits 8192 / 40MP) without allocating 9000x9000 pixels.
        byte[] oversizedHeaderPng = forgedPngHeader(9000, 9000);
        Path oversizedArchive = writeCustomZip(Map.of(
                "manifest.json",
                singleRasterManifest(16, 16, id1, "layers/" + id1 + ".png"),
                "layers/" + id1 + ".png",
                oversizedHeaderPng));
        assertThrows(PhotonestException.class, () -> ProjectReader.read(oversizedArchive, registry));

        // Four 8000x5000 (40MP = 160MB each) forged headers = 640MB > 512MB total budget, rejected before decode.
        byte[] fortyMpHeaderPng = forgedPngHeader(8000, 5000);
        String id2 = UUID.randomUUID().toString();
        String id3 = UUID.randomUUID().toString();
        String id4 = UUID.randomUUID().toString();
        Path budgetBombArchive = writeCustomZip(Map.of(
                "manifest.json",
                ("""
                {
                  "formatVersion": 1,
                  "width": 16,
                  "height": 16,
                  "activeLayerId": null,
                  "selectionEntry": null,
                  "layers": [
                    { "type": "raster", "id": "%s", "name": "1", "visible": true, "locked": false, "opacity": 1.0, "blendMode": "NORMAL", "clipped": false, "maskEntry": null, "maskEnabled": true, "imageEntry": "layers/1.png", "offsetX": 0, "offsetY": 0 },
                    { "type": "raster", "id": "%s", "name": "2", "visible": true, "locked": false, "opacity": 1.0, "blendMode": "NORMAL", "clipped": false, "maskEntry": null, "maskEnabled": true, "imageEntry": "layers/2.png", "offsetX": 0, "offsetY": 0 },
                    { "type": "raster", "id": "%s", "name": "3", "visible": true, "locked": false, "opacity": 1.0, "blendMode": "NORMAL", "clipped": false, "maskEntry": null, "maskEnabled": true, "imageEntry": "layers/3.png", "offsetX": 0, "offsetY": 0 },
                    { "type": "raster", "id": "%s", "name": "4", "visible": true, "locked": false, "opacity": 1.0, "blendMode": "NORMAL", "clipped": false, "maskEntry": null, "maskEnabled": true, "imageEntry": "layers/4.png", "offsetX": 0, "offsetY": 0 }
                  ],
                  "guides": []
                }
                """.formatted(id1, id2, id3, id4)).getBytes(StandardCharsets.UTF_8),
                "layers/1.png", fortyMpHeaderPng,
                "layers/2.png", fortyMpHeaderPng,
                "layers/3.png", fortyMpHeaderPng,
                "layers/4.png", fortyMpHeaderPng));
        assertThrows(PhotonestException.class, () -> ProjectReader.read(budgetBombArchive, registry));
    }

    @Test
    void cancelledSaveKeepsExistingProjectFileIntact() throws IOException {
        Document initial = new Document(8, 8);
        PixelImage p1 = new PixelImage(8, 8);
        p1.data()[0] = 0xFF112233;
        initial.addLayer(0, new RasterLayer("Original", p1));

        Path target = tempDir.resolve("existing.pnest");
        ProjectWriter.write(initial, null, target);
        byte[] originalBytes = Files.readAllBytes(target);

        Document modified = new Document(8, 8);
        PixelImage p2 = new PixelImage(8, 8);
        p2.data()[0] = 0xFFABCDEF;
        modified.addLayer(0, new RasterLayer("Modified", p2));

        CancelToken cancelled = new CancelToken();
        cancelled.cancel();

        assertThrows(
                CancellationException.class,
                () -> ProjectWriter.write(modified, null, target, cancelled));

        assertArrayEquals(originalBytes, Files.readAllBytes(target));
        assertNoTempFilesRemain(tempDir);
    }

    @Test
    void autosaveServiceRoundTripAndCorruptMetadataHandling() throws IOException, InterruptedException {
        Path recoveryDir = tempDir.resolve("recovery");
        AutosaveService service = new AutosaveService(recoveryDir);

        UUID s1 = UUID.randomUUID();
        Document doc1 = new Document(10, 10);
        PixelImage img1 = new PixelImage(10, 10);
        img1.data()[5] = 0x80445566;
        doc1.addLayer(0, new RasterLayer("First", img1));

        service.saveRecovery(s1, "ફોટો 1", tempDir.resolve("doc1.pnest"), doc1.snapshot(), img1, CancelToken.none());
        Thread.sleep(15);

        UUID s2 = UUID.randomUUID();
        Document doc2 = buildComplexDocument();
        service.saveRecovery(s2, "Second Untitled", null, doc2.snapshot(), null, CancelToken.none());

        // Write corrupt metadata and orphaned metadata that must be ignored cleanly.
        Files.writeString(recoveryDir.resolve("corrupt.meta.json"), "{not-json", StandardCharsets.UTF_8);
        UUID orphanId = UUID.randomUUID();
        Files.writeString(
                recoveryDir.resolve(orphanId + ".meta.json"),
                "{\"sessionId\":\"" + orphanId + "\",\"title\":\"Orphan\",\"originalPath\":null,\"savedEpochMillis\":9999999999999}",
                StandardCharsets.UTF_8);

        List<AutosaveService.RecoveryEntry> entries = service.listRecoverable();
        assertEquals(2, entries.size());
        // Sorted newest first.
        assertEquals(s2, entries.get(0).sessionId());
        assertEquals("Second Untitled", entries.get(0).title());
        assertNull(entries.get(0).originalPath());

        assertEquals(s1, entries.get(1).sessionId());
        assertEquals("ફોટો 1", entries.get(1).title());
        assertEquals(tempDir.resolve("doc1.pnest").toAbsolutePath(), entries.get(1).originalPath());

        Document recovered2 = service.readRecovery(entries.get(0), registry, CancelToken.none());
        assertDocumentsBitIdentical(doc2, recovered2);

        service.removeRecovery(s1);
        service.removeRecovery(s1); // idempotent when missing
        List<AutosaveService.RecoveryEntry> remaining = service.listRecoverable();
        assertEquals(1, remaining.size());
        assertEquals(s2, remaining.get(0).sessionId());
    }

    private Document buildComplexDocument() {
        int w = 24;
        int h = 18;
        Document doc = new Document(w, h);

        PixelImage bgPixels = new PixelImage(w, h);
        for (int i = 0; i < bgPixels.data().length; i++) {
            bgPixels.data()[i] = (i % 3 == 0) ? 0x00123456 : (0x80000000 | (i * 0x010203 & 0x00FFFFFF));
        }
        Mask bgMask = Mask.filled(w, h, 200);
        bgMask.set(0, 0, 0);
        bgMask.set(1, 1, 127);
        RasterLayer bg = new RasterLayer(
                UUID.randomUUID(),
                "Background પૃષ્ઠભૂમિ",
                true,
                false,
                0.85,
                BlendMode.NORMAL,
                false,
                bgMask,
                true,
                bgPixels,
                0,
                0);

        PixelImage fgPixels = new PixelImage(10, 8);
        for (int i = 0; i < fgPixels.data().length; i++) {
            fgPixels.data()[i] = 0xC0FFEEDD;
        }
        Mask disabledMask = Mask.filled(w, h, 64);
        RasterLayer clippedFg = new RasterLayer(
                UUID.randomUUID(),
                "Clipped Overlay",
                false,
                true,
                0.42,
                BlendMode.MULTIPLY,
                true,
                disabledMask,
                false,
                fgPixels,
                -3,
                5);

        CurvesFilter curvesFilter = new CurvesFilter();
        CurvesParams curvesParams = new CurvesParams(
                List.of(
                        new CurvesParams.ControlPoint(0, 0),
                        new CurvesParams.ControlPoint(128, 160),
                        new CurvesParams.ControlPoint(255, 255)),
                CurvesParams.identityPoints(),
                CurvesParams.identityPoints(),
                CurvesParams.identityPoints());
        Mask adjMask = Mask.filled(w, h, 180);
        AdjustmentLayer curvesLayer = new AdjustmentLayer(
                UUID.randomUUID(),
                "Curves Boost",
                true,
                false,
                0.75,
                BlendMode.SCREEN,
                false,
                adjMask,
                true,
                curvesFilter.createAdjustment(curvesParams),
                curvesFilter.codec().toMap(curvesParams));

        LevelsFilter levelsFilter = new LevelsFilter();
        LevelsParams levelsParams = new LevelsParams(
                new LevelsParams.ChannelLevels(12, 1.25, 240, 5, 250),
                LevelsParams.ChannelLevels.identity(),
                LevelsParams.ChannelLevels.identity(),
                LevelsParams.ChannelLevels.identity());
        AdjustmentLayer levelsLayer = new AdjustmentLayer(
                "Levels",
                levelsFilter.createAdjustment(levelsParams),
                levelsFilter.codec().toMap(levelsParams));

        BrightnessContrastFilter bcFilter = new BrightnessContrastFilter();
        BrightnessContrastFilter.Params bcParams = new BrightnessContrastFilter.Params(0.15, -0.2);
        AdjustmentLayer bcLayer = new AdjustmentLayer(
                "Brightness/Contrast",
                bcFilter.createAdjustment(bcParams),
                bcFilter.codec().toMap(bcParams));

        ColorBalanceFilter cbFilter = new ColorBalanceFilter();
        ColorBalanceFilter.Params cbParams = new ColorBalanceFilter.Params(
                10, -5, 15, 0, 20, -10, -15, 5, 25, true);
        AdjustmentLayer cbLayer = new AdjustmentLayer(
                "Color Balance",
                cbFilter.createAdjustment(cbParams),
                cbFilter.codec().toMap(cbParams));

        GrayscaleFilter grayFilter = new GrayscaleFilter();
        AdjustmentLayer grayLayer = new AdjustmentLayer(
                UUID.randomUUID(),
                "Grayscale",
                true,
                true,
                0.5,
                BlendMode.OVERLAY,
                true,
                Mask.filled(w, h, 255),
                false,
                grayFilter.createAdjustment(ParamSpec.NoParams.INSTANCE),
                grayFilter.codec().toMap(ParamSpec.NoParams.INSTANCE));

        GroupLayer innerGroup = new GroupLayer(
                UUID.randomUUID(),
                "Inner Group",
                true,
                false,
                0.65,
                BlendMode.SOFT_LIGHT,
                false,
                Mask.filled(w, h, 90),
                true,
                List.of(clippedFg, cbLayer, grayLayer),
                false);

        GroupLayer outerGroup = new GroupLayer(
                UUID.randomUUID(),
                "Outer Group",
                true,
                true,
                0.9,
                BlendMode.DARKEN,
                false,
                null,
                true,
                List.of(levelsLayer, bcLayer, innerGroup),
                true);

        doc.addLayer(0, bg);
        doc.addLayer(1, curvesLayer);
        doc.addLayer(2, outerGroup);
        doc.setActiveLayerId(curvesLayer.id());

        Mask selectionMask = new Mask(w, h);
        for (int y = 2; y < 12; y++) {
            for (int x = 4; x < 18; x++) {
                selectionMask.set(x, y, (x * 13 + y * 7) % 256);
            }
        }
        doc.setSelection(new Selection(selectionMask));
        return doc;
    }

    private static void assertDocumentsBitIdentical(Document expected, Document actual) {
        assertEquals(expected.width(), actual.width());
        assertEquals(expected.height(), actual.height());
        assertEquals(expected.activeLayerId(), actual.activeLayerId());

        if (expected.selection() == null) {
            assertNull(actual.selection());
        } else {
            assertNotNull(actual.selection());
            assertEquals(expected.selection().bounds(), actual.selection().bounds());
            assertArrayEquals(expected.selection().mask().data(), actual.selection().mask().data());
        }

        assertEquals(expected.guides(), actual.guides());
        assertLayerListsEqual(expected.layers(), actual.layers());
    }

    private static void assertLayerListsEqual(List<Layer> expected, List<Layer> actual) {
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) {
            assertLayersEqual(expected.get(i), actual.get(i));
        }
    }

    private static void assertLayersEqual(Layer expected, Layer actual) {
        assertEquals(expected.getClass(), actual.getClass());
        assertEquals(expected.id(), actual.id());
        assertEquals(expected.name(), actual.name());
        assertEquals(expected.visible(), actual.visible());
        assertEquals(expected.locked(), actual.locked());
        assertEquals(expected.opacity(), actual.opacity(), 1e-12);
        assertEquals(expected.blendMode(), actual.blendMode());
        assertEquals(expected.clipped(), actual.clipped());
        assertEquals(expected.maskEnabled(), actual.maskEnabled());
        assertEquals(expected.style(), actual.style());

        if (expected.mask() == null) {
            assertNull(actual.mask());
        } else {
            assertNotNull(actual.mask());
            assertEquals(expected.mask().width(), actual.mask().width());
            assertEquals(expected.mask().height(), actual.mask().height());
            assertArrayEquals(expected.mask().data(), actual.mask().data());
        }

        switch (expected) {
            case RasterLayer expRaster -> {
                RasterLayer actRaster = (RasterLayer) actual;
                assertEquals(expRaster.offsetX(), actRaster.offsetX());
                assertEquals(expRaster.offsetY(), actRaster.offsetY());
                assertEquals(expRaster.pixels().width(), actRaster.pixels().width());
                assertEquals(expRaster.pixels().height(), actRaster.pixels().height());
                assertArrayEquals(expRaster.pixels().data(), actRaster.pixels().data());
            }
            case AdjustmentLayer expAdj -> {
                AdjustmentLayer actAdj = (AdjustmentLayer) actual;
                assertEquals(expAdj.filterId(), actAdj.filterId());
                assertEquals(expAdj.parameters(), actAdj.parameters());
                Adjustment a1 = expAdj.adjustment();
                Adjustment a2 = actAdj.adjustment();
                for (int sample : new int[] {0x00123456, 0x80204060, 0xFF000000, 0xFF80C040, 0xFFFFFFFF}) {
                    assertEquals(a1.applyPixel(sample), a2.applyPixel(sample));
                }
            }
            case GroupLayer expGroup -> {
                GroupLayer actGroup = (GroupLayer) actual;
                assertEquals(expGroup.expanded(), actGroup.expanded());
                assertLayerListsEqual(expGroup.children(), actGroup.children());
            }
            case TextLayer expText -> {
                TextLayer actText = (TextLayer) actual;
                assertEquals(expText.spec(), actText.spec());
                assertEquals(expText.offsetX(), actText.offsetX());
                assertEquals(expText.offsetY(), actText.offsetY());
                assertArrayEquals(expText.cachedRaster().data(), actText.cachedRaster().data());
            }
        }
    }

    private Path writeCustomZip(Map<String, byte[]> entries) throws IOException {
        Path zipPath = Files.createTempFile(tempDir, "custom-", ".pnest");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipPath), StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        return zipPath;
    }

    private static byte[] singleRasterManifest(int w, int h, String id, String imageEntry) {
        return ("""
                {
                  "formatVersion": 1,
                  "width": %d,
                  "height": %d,
                  "activeLayerId": null,
                  "selectionEntry": null,
                  "layers": [
                    {
                      "type": "raster",
                      "id": "%s",
                      "name": "Layer",
                      "visible": true,
                      "locked": false,
                      "opacity": 1.0,
                      "blendMode": "NORMAL",
                      "clipped": false,
                      "maskEntry": null,
                      "maskEnabled": true,
                      "imageEntry": "%s",
                      "offsetX": 0,
                      "offsetY": 0
                    }
                  ],
                  "guides": []
                }
                """.formatted(w, h, id, imageEntry)).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] encode1x1Png() throws IOException {
        BufferedImage bi = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        bi.setRGB(0, 0, 0xFF336699);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(bi, "png", baos));
        return baos.toByteArray();
    }

    private static byte[] forgedPngHeader(int width, int height) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        baos.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        byte[] ihdrData = ByteBuffer.allocate(13)
                .putInt(width)
                .putInt(height)
                .put((byte) 8)
                .put((byte) 6)
                .put((byte) 0)
                .put((byte) 0)
                .put((byte) 0)
                .array();
        writeChunk(baos, "IHDR", ihdrData);
        writeChunk(baos, "IEND", new byte[0]);
        return baos.toByteArray();
    }

    private static void writeChunk(ByteArrayOutputStream out, String type, byte[] data) throws IOException {
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        out.write(ByteBuffer.allocate(4).putInt(data.length).array());
        out.write(typeBytes);
        out.write(data);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        out.write(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }

    private static void assertNoTempFilesRemain(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            List<Path> temps = files
                    .filter(p -> p.getFileName().toString().endsWith(".tmp"))
                    .toList();
            assertTrue(temps.isEmpty(), () -> "Unexpected leftover temp files: " + temps);
        }
    }
}
