package com.photonest.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.CancelToken;
import com.photonest.core.PhotonestException;
import com.photonest.core.PixelImage;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CancellationException;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImageIoTest {

    @TempDir
    Path tempDir;

    @Test
    void supportedExtensionsAreCaseInsensitiveAndHandleUnicode() {
        assertTrue(ImageReader.isSupportedExtension(Path.of("photo.png")));
        assertTrue(ImageReader.isSupportedExtension(Path.of("PHOTO.PNG")));
        assertTrue(ImageReader.isSupportedExtension(Path.of("image.jpg")));
        assertTrue(ImageReader.isSupportedExtension(Path.of("image.JPEG")));
        assertTrue(ImageReader.isSupportedExtension(Path.of("icon.bmp")));
        assertTrue(ImageReader.isSupportedExtension(Path.of("anim.GiF")));
        assertTrue(ImageReader.isSupportedExtension(Path.of("ફોટો test 1.png")));
        assertTrue(ImageReader.isSupportedExtension(Path.of("નમૂનો export.JPG")));

        assertFalse(ImageReader.isSupportedExtension(null));
        assertFalse(ImageReader.isSupportedExtension(Path.of("")));
        assertFalse(ImageReader.isSupportedExtension(Path.of("noextension")));
        assertFalse(ImageReader.isSupportedExtension(Path.of("project.pnest")));
        assertFalse(ImageReader.isSupportedExtension(Path.of("image.webp")));
        assertFalse(ImageReader.isSupportedExtension(Path.of("scan.tiff")));
    }

    @Test
    void exportFormatFromPathInfersFormatAndRejectsUnsupported() {
        assertEquals(ImageExporter.Format.PNG, ImageExporter.Format.fromPath(Path.of("out.png")));
        assertEquals(ImageExporter.Format.PNG, ImageExporter.Format.fromPath(Path.of("OUT.PNG")));
        assertEquals(ImageExporter.Format.JPG, ImageExporter.Format.fromPath(Path.of("out.jpg")));
        assertEquals(ImageExporter.Format.JPG, ImageExporter.Format.fromPath(Path.of("OUT.JPEG")));
        assertEquals(ImageExporter.Format.JPG, ImageExporter.Format.fromPath(Path.of("નમૂનો export.jpeg")));

        assertThrows(PhotonestException.class, () -> ImageExporter.Format.fromPath(null));
        assertThrows(PhotonestException.class, () -> ImageExporter.Format.fromPath(Path.of("out.bmp")));
        assertThrows(PhotonestException.class, () -> ImageExporter.Format.fromPath(Path.of("out.gif")));
    }

    @Test
    void pngRoundTripIsBitExactForTransparentSemiTransparentAndOpaquePixels() throws IOException {
        int[] samples = {
            0x00000000,
            0x00123456,
            0x01FF8040,
            0x40102030,
            0x80123456,
            0xC0FFEEDD,
            0xFEABCDEF,
            0xFF000000,
            0xFFFFFFFF,
            0xFF336699,
            0xFF00FF7F,
            0xFF8000FF
        };
        PixelImage original = new PixelImage(4, 3);
        System.arraycopy(samples, 0, original.data(), 0, samples.length);

        Path target = tempDir.resolve("exact.png");
        ImageExporter.exportPng(original, target);

        PixelImage reloaded = ImageReader.read(target);
        assertEquals(original.width(), reloaded.width());
        assertEquals(original.height(), reloaded.height());
        assertArrayEquals(original.data(), reloaded.data());

        // Overwrite existing PNG with modified image and verify clean replacement with no leftover temp files.
        PixelImage replacement = new PixelImage(2, 2);
        Arrays.fill(replacement.data(), 0x80224466);
        ImageExporter.exportPng(replacement, target);

        PixelImage reloadedReplacement = ImageReader.read(target);
        assertEquals(2, reloadedReplacement.width());
        assertEquals(2, reloadedReplacement.height());
        assertArrayEquals(replacement.data(), reloadedReplacement.data());
        assertNoTempFilesRemain(tempDir);
    }

    @Test
    void jpgExportFlattensTransparencyOntoWhiteAndRespectsQuality() throws IOException {
        PixelImage source = new PixelImage(32, 32);
        int[] data = source.data();
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) {
                int argb;
                if (y < 16 && x < 16) {
                    argb = 0x00000000; // fully transparent
                } else if (y < 16) {
                    argb = 0x00102030; // transparent with non-zero RGB must still become white
                } else if (x < 16) {
                    argb = 0x80000000; // 50% black -> (127, 127, 127) on white
                } else {
                    argb = 0x80FF0000; // 50% red -> (255, 127, 127) on white
                }
                data[y * 32 + x] = argb;
            }
        }

        Path flattenedPath = tempDir.resolve("flattened.jpg");
        ImageExporter.exportJpg(source, flattenedPath, 0.98);

        PixelImage readBack = ImageReader.read(flattenedPath);
        assertEquals(32, readBack.width());
        assertEquals(32, readBack.height());
        for (int pixel : readBack.data()) {
            assertEquals(0xFF, (pixel >>> 24) & 0xFF);
        }

        // Sample interior of each 16x16 block to avoid block-boundary DCT ringing.
        assertRgbNear(0xFFFFFFFF, readBack.data()[4 * 32 + 4], 2);
        assertRgbNear(0xFFFFFFFF, readBack.data()[4 * 32 + 20], 2);
        assertRgbNear(0xFF7F7F7F, readBack.data()[20 * 32 + 4], 2);
        assertRgbNear(0xFFFF7F7F, readBack.data()[20 * 32 + 20], 4);

        // Verify quality parameter affects compression output size while staying readable.
        PixelImage textured = new PixelImage(64, 64);
        Random rng = new Random(12345L);
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                int r = (x * 4 + rng.nextInt(40)) & 0xFF;
                int g = (y * 4 + rng.nextInt(40)) & 0xFF;
                int b = ((x + y) * 2 + rng.nextInt(40)) & 0xFF;
                textured.data()[y * 64 + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }

        Path lowQ = tempDir.resolve("low-quality.jpg");
        Path highQ = tempDir.resolve("high-quality.jpg");
        ImageExporter.exportJpg(textured, lowQ, 0.1);
        ImageExporter.exportJpg(textured, highQ, 0.95);

        assertTrue(Files.size(highQ) > Files.size(lowQ), "Higher JPG quality should produce a larger file");
        assertEquals(64, ImageReader.read(lowQ).width());
        assertEquals(64, ImageReader.read(highQ).width());

        assertThrows(IllegalArgumentException.class, () -> ImageExporter.exportJpg(source, flattenedPath, Double.NaN));
        ImageExporter.exportJpg(source, tempDir.resolve("clamped-low.jpg"), -0.5);
        ImageExporter.exportJpg(source, tempDir.resolve("clamped-high.jpg"), 1.5);
        assertNoTempFilesRemain(tempDir);
    }

    @Test
    void bmpRoundTripAndGrayscalePngDecodeToStraightArgb() throws IOException {
        BufferedImage bmp = new BufferedImage(3, 2, BufferedImage.TYPE_3BYTE_BGR);
        int[] expectedBmp = {
            0xFF000000, 0xFFFF0000, 0xFF00FF00,
            0xFF0000FF, 0xFF123456, 0xFFFFFFFF
        };
        bmp.setRGB(0, 0, 3, 2, expectedBmp, 0, 3);
        Path bmpPath = tempDir.resolve("sample.bmp");
        assertTrue(ImageIO.write(bmp, "bmp", bmpPath.toFile()));

        PixelImage readBmp = ImageReader.read(bmpPath);
        assertEquals(3, readBmp.width());
        assertEquals(2, readBmp.height());
        assertArrayEquals(expectedBmp, readBmp.data());

        BufferedImage gray = new BufferedImage(3, 1, BufferedImage.TYPE_BYTE_GRAY);
        gray.getRaster().setSample(0, 0, 0, 0);
        gray.getRaster().setSample(1, 0, 0, 128);
        gray.getRaster().setSample(2, 0, 0, 255);
        Path grayPngPath = tempDir.resolve("gray.png");
        assertTrue(ImageIO.write(gray, "png", grayPngPath.toFile()));

        PixelImage readGray = ImageReader.read(grayPngPath);
        assertEquals(3, readGray.width());
        assertEquals(1, readGray.height());
        for (int pixel : readGray.data()) {
            assertEquals(0xFF, (pixel >>> 24) & 0xFF);
            int r = (pixel >>> 16) & 0xFF;
            int g = (pixel >>> 8) & 0xFF;
            int b = pixel & 0xFF;
            assertEquals(r, g);
            assertEquals(g, b);
        }
    }

    @Test
    void gifReadsFirstFrameAndPreservesTransparentPaletteIndex() throws IOException {
        byte[] reds = {0, (byte) 255, 0, 0, (byte) 255, 0, 0, 0};
        byte[] greens = {0, 0, (byte) 255, 0, (byte) 255, 0, 0, 0};
        byte[] blues = {0, 0, 0, (byte) 255, (byte) 255, 0, 0, 0};
        IndexColorModel icm = new IndexColorModel(8, 8, reds, greens, blues, 0);

        BufferedImage frame0 = new BufferedImage(2, 2, BufferedImage.TYPE_BYTE_INDEXED, icm);
        frame0.getRaster().setSample(0, 0, 0, 0); // transparent
        frame0.getRaster().setSample(1, 0, 0, 1); // red
        frame0.getRaster().setSample(0, 1, 0, 2); // green
        frame0.getRaster().setSample(1, 1, 0, 3); // blue

        BufferedImage frame1 = new BufferedImage(2, 2, BufferedImage.TYPE_BYTE_INDEXED, icm);
        frame1.getRaster().setSample(0, 0, 0, 4); // white
        frame1.getRaster().setSample(1, 0, 0, 4);
        frame1.getRaster().setSample(0, 1, 0, 4);
        frame1.getRaster().setSample(1, 1, 0, 4);

        Path gifPath = tempDir.resolve("animated.gif");
        ImageWriter gifWriter = ImageIO.getImageWritersByFormatName("gif").next();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(gifPath.toFile())) {
            try {
                gifWriter.setOutput(ios);
                ImageWriteParam param = gifWriter.getDefaultWriteParam();
                param.setProgressiveMode(ImageWriteParam.MODE_DISABLED);
                gifWriter.prepareWriteSequence(null);
                gifWriter.writeToSequence(new IIOImage(frame0, null, null), param);
                gifWriter.writeToSequence(new IIOImage(frame1, null, null), param);
                gifWriter.endWriteSequence();
                ios.flush();
            } finally {
                gifWriter.dispose();
            }
        }

        PixelImage readGif = ImageReader.read(gifPath);
        assertEquals(2, readGif.width());
        assertEquals(2, readGif.height());
        assertArrayEquals(
                new int[] {0x00000000, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF},
                readGif.data());

        // Also verify indexed PNG with tRNS chunk decodes straight ARGB cleanly.
        Path indexedPngPath = tempDir.resolve("indexed-alpha.png");
        assertTrue(ImageIO.write(frame0, "png", indexedPngPath.toFile()));
        PixelImage readIndexedPng = ImageReader.read(indexedPngPath);
        assertArrayEquals(
                new int[] {0x00000000, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF},
                readIndexedPng.data());
    }

    @Test
    void unicodeGujaratiAndSpaceFilenamesWorkForExportAndImport() {
        PixelImage image = new PixelImage(16, 16);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                image.data()[y * 16 + x] = (x < 8) ? 0x802060A0 : 0xFF40A060;
            }
        }

        Path pngFile = tempDir.resolve("ફોટો test 1.png");
        Path jpgFile = tempDir.resolve("નમૂનો export.jpg");

        ImageExporter.exportPng(image, pngFile);
        ImageExporter.exportJpg(image, jpgFile, 0.9);

        PixelImage readPng = ImageReader.read(pngFile);
        assertArrayEquals(image.data(), readPng.data());

        PixelImage readJpg = ImageReader.read(jpgFile);
        assertEquals(16, readJpg.width());
        assertEquals(16, readJpg.height());
        assertRgbNear(0xFF90AFCF, readJpg.data()[4 * 16 + 4], 3);
        assertRgbNear(0xFF40A060, readJpg.data()[4 * 16 + 12], 3);
    }

    @Test
    void missingCorruptEmptyAndUnsupportedFilesThrowPhotonestException() throws IOException {
        assertThrows(PhotonestException.class, () -> ImageReader.read(null));
        assertThrows(PhotonestException.class, () -> ImageReader.read(tempDir.resolve("missing.png")));
        assertThrows(PhotonestException.class, () -> ImageReader.read(tempDir));

        Path empty = tempDir.resolve("empty.png");
        Files.write(empty, new byte[0]);
        assertThrows(PhotonestException.class, () -> ImageReader.read(empty));

        Path text = tempDir.resolve("not-an-image.png");
        Files.writeString(text, "not really a png file", StandardCharsets.UTF_8);
        assertThrows(PhotonestException.class, () -> ImageReader.read(text));

        // Zero-filled header would match JDK's WBMP plugin if unsupported formats were not filtered out.
        Path zeros = tempDir.resolve("zeros.png");
        byte[] zeroBytes = new byte[128];
        zeroBytes[2] = 4;
        zeroBytes[3] = 4;
        Files.write(zeros, zeroBytes);
        assertThrows(PhotonestException.class, () -> ImageReader.read(zeros));

        // Truncated PNG mid-IDAT.
        byte[] validPng = encodeNoisyImageBytes("png", 128, 128);
        Path truncatedPng = tempDir.resolve("truncated.png");
        Files.write(truncatedPng, Arrays.copyOf(validPng, validPng.length / 2));
        assertThrows(PhotonestException.class, () -> ImageReader.read(truncatedPng));

        // Truncated JPG.
        byte[] validJpg = encodeNoisyImageBytes("jpg", 128, 128);
        Path truncatedJpg = tempDir.resolve("truncated.jpg");
        Files.write(truncatedJpg, Arrays.copyOf(validJpg, validJpg.length / 2));
        assertThrows(PhotonestException.class, () -> ImageReader.read(truncatedJpg));

        // Truncated BMP and GIF.
        byte[] validBmp = encodeNoisyImageBytes("bmp", 64, 64);
        Path truncatedBmp = tempDir.resolve("truncated.bmp");
        Files.write(truncatedBmp, Arrays.copyOf(validBmp, validBmp.length / 2));
        assertThrows(PhotonestException.class, () -> ImageReader.read(truncatedBmp));

        byte[] validGif = encodeNoisyImageBytes("gif", 64, 64);
        Path truncatedGif = tempDir.resolve("truncated.gif");
        Files.write(truncatedGif, Arrays.copyOf(validGif, validGif.length / 2));
        assertThrows(PhotonestException.class, () -> ImageReader.read(truncatedGif));

        // 0-frame GIF header (triggers IndexOutOfBoundsException in GIFImageReader.getWidth(0)).
        Path emptyGif = tempDir.resolve("no-frames.gif");
        Files.write(emptyGif, new byte[] {'G', 'I', 'F', '8', '9', 'a', 1, 0, 1, 0, 0, 0, 0, ';'});
        assertThrows(PhotonestException.class, () -> ImageReader.read(emptyGif));
    }

    @Test
    void oversizedImageHeadersAreRejectedBeforeDecoding() throws IOException {
        Path tooWidePng = tempDir.resolve("wide.png");
        Files.write(tooWidePng, buildPngHeaderOnly(9000, 10));
        PhotonestException wideEx = assertThrows(PhotonestException.class, () -> ImageReader.read(tooWidePng));
        assertTrue(wideEx.getMessage().contains("8192"));

        Path tooManyPixelsPng = tempDir.resolve("huge.png");
        Files.write(tooManyPixelsPng, buildPngHeaderOnly(7000, 7000));
        PhotonestException mpEx = assertThrows(PhotonestException.class, () -> ImageReader.read(tooManyPixelsPng));
        assertTrue(mpEx.getMessage().contains("40 megapixels"));

        Path tooWideBmp = tempDir.resolve("wide.bmp");
        Files.write(tooWideBmp, buildBmpHeaderOnly(9000, 10));
        assertThrows(PhotonestException.class, () -> ImageReader.read(tooWideBmp));

        Path tooManyPixelsBmp = tempDir.resolve("huge.bmp");
        Files.write(tooManyPixelsBmp, buildBmpHeaderOnly(7000, 7000));
        assertThrows(PhotonestException.class, () -> ImageReader.read(tooManyPixelsBmp));
    }

    @Test
    void failedSaveThrowsPhotonestExceptionCleansTempFilesAndKeepsOldFile() throws IOException {
        PixelImage original = new PixelImage(2, 2);
        Arrays.fill(original.data(), 0xFF112233);
        PixelImage updated = new PixelImage(2, 2);
        Arrays.fill(updated.data(), 0xFFAA5500);

        // 1. Missing parent folder.
        Path missingParentTarget = tempDir.resolve("no-such-folder/out.png");
        assertThrows(PhotonestException.class, () -> ImageExporter.exportPng(updated, missingParentTarget));
        assertThrows(PhotonestException.class, () -> ImageExporter.exportJpg(updated, missingParentTarget, 0.9));

        // 2. Target path is an existing directory containing an existing file.
        Path subDir = Files.createDirectory(tempDir.resolve("existing-dir"));
        Path innerFile = subDir.resolve("keep.png");
        ImageExporter.exportPng(original, innerFile);
        byte[] innerBytesBefore = Files.readAllBytes(innerFile);

        assertThrows(PhotonestException.class, () -> ImageExporter.exportPng(updated, subDir));
        assertThrows(PhotonestException.class, () -> ImageExporter.exportJpg(updated, subDir, 0.85));
        assertArrayEquals(innerBytesBefore, Files.readAllBytes(innerFile));
        assertNoTempFilesRemain(tempDir);

        // 3. Target file exists and cannot be overwritten (fails after encoding into temp file).
        Path protectedFolder = Files.createDirectory(tempDir.resolve("protected"));
        Path existingTarget = protectedFolder.resolve("existing.png");
        ImageExporter.exportPng(original, existingTarget);
        byte[] originalBytes = Files.readAllBytes(existingTarget);

        if (isWindows()) {
            try (FileChannel lockChannel = FileChannel.open(
                    existingTarget, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
                assertTrue(lockChannel.isOpen());
                assertThrows(PhotonestException.class, () -> ImageExporter.exportPng(updated, existingTarget));
                assertThrows(PhotonestException.class, () -> ImageExporter.exportJpg(updated, existingTarget, 0.85));
            }
        } else {
            boolean readOnlyApplied = protectedFolder.toFile().setWritable(false);
            try {
                assertTrue(readOnlyApplied);
                assertThrows(PhotonestException.class, () -> ImageExporter.exportPng(updated, existingTarget));
            } finally {
                protectedFolder.toFile().setWritable(true);
            }
        }

        assertArrayEquals(originalBytes, Files.readAllBytes(existingTarget));
        assertNoTempFilesRemain(protectedFolder);
    }

    @Test
    void cancellationAbortsReadAndExportWithoutModifyingExistingTarget() throws IOException {
        PixelImage original = new PixelImage(4, 4);
        Arrays.fill(original.data(), 0xFF335577);
        Path target = tempDir.resolve("cancel-target.png");
        ImageExporter.exportPng(original, target);
        byte[] beforeBytes = Files.readAllBytes(target);

        CancelToken cancelled = new CancelToken();
        cancelled.cancel();

        assertThrows(CancellationException.class, () -> ImageReader.read(target, cancelled));

        PixelImage replacement = new PixelImage(4, 4);
        Arrays.fill(replacement.data(), 0xFFFF0000);
        assertThrows(CancellationException.class, () -> ImageExporter.exportPng(replacement, target, cancelled));
        assertThrows(
                CancellationException.class,
                () -> ImageExporter.exportJpg(replacement, target, 0.9, cancelled));

        assertArrayEquals(beforeBytes, Files.readAllBytes(target));
        assertNoTempFilesRemain(tempDir);
    }

    private static void assertRgbNear(int expectedArgb, int actualArgb, int tolerance) {
        int er = (expectedArgb >>> 16) & 0xFF;
        int eg = (expectedArgb >>> 8) & 0xFF;
        int eb = expectedArgb & 0xFF;
        int ar = (actualArgb >>> 16) & 0xFF;
        int ag = (actualArgb >>> 8) & 0xFF;
        int ab = actualArgb & 0xFF;
        assertTrue(
                Math.abs(er - ar) <= tolerance
                        && Math.abs(eg - ag) <= tolerance
                        && Math.abs(eb - ab) <= tolerance,
                String.format(
                        Locale.ROOT,
                        "Expected RGB near (%d,%d,%d) +/- %d but got (%d,%d,%d)",
                        er,
                        eg,
                        eb,
                        tolerance,
                        ar,
                        ag,
                        ab));
    }

    private static void assertNoTempFilesRemain(Path folder) throws IOException {
        try (Stream<Path> entries = Files.list(folder)) {
            List<Path> leftovers = entries
                    .filter(p -> p.getFileName().toString().startsWith(".photonest-export-"))
                    .toList();
            assertTrue(leftovers.isEmpty(), () -> "Found leftover temp export files: " + leftovers);
        }
    }

    private static byte[] encodeNoisyImageBytes(String format, int width, int height) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Random rng = new Random(99L);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                img.setRGB(x, y, 0xFF000000 | rng.nextInt(0x1000000));
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(img, format, out));
        return out.toByteArray();
    }

    private static byte[] buildPngHeaderOnly(int width, int height) throws IOException {
        byte[] pngSig = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
        ByteBuffer ihdr = ByteBuffer.allocate(17);
        ihdr.put(new byte[] {'I', 'H', 'D', 'R'});
        ihdr.putInt(width);
        ihdr.putInt(height);
        ihdr.put((byte) 8); // bit depth
        ihdr.put((byte) 6); // RGBA
        ihdr.put((byte) 0); // compression
        ihdr.put((byte) 0); // filter
        ihdr.put((byte) 0); // interlace
        CRC32 crc = new CRC32();
        crc.update(ihdr.array());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(pngSig);
        out.write(ByteBuffer.allocate(4).putInt(13).array());
        out.write(ihdr.array());
        out.write(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
        return out.toByteArray();
    }

    private static byte[] buildBmpHeaderOnly(int width, int height) {
        int headerAndPaletteSize = 54 + 1024;
        ByteBuffer bmp = ByteBuffer.allocate(headerAndPaletteSize).order(ByteOrder.LITTLE_ENDIAN);
        bmp.put((byte) 'B').put((byte) 'M');
        bmp.putInt(headerAndPaletteSize + 4096); // file size
        bmp.putInt(0); // reserved
        bmp.putInt(headerAndPaletteSize); // pixel offset
        bmp.putInt(40); // BITMAPINFOHEADER size
        bmp.putInt(width);
        bmp.putInt(height);
        bmp.putShort((short) 1); // planes
        bmp.putShort((short) 8); // bpp
        bmp.putInt(1); // BI_RLE8 allows small header without matching raw pixel buffer size
        return bmp.array();
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}
