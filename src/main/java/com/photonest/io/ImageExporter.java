package com.photonest.io;

import com.photonest.core.CancelToken;
import com.photonest.core.PhotonestException;
import com.photonest.core.PixelImage;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.event.IIOWriteProgressListener;
import javax.imageio.stream.ImageOutputStream;

/**
 * Exports straight-ARGB {@link PixelImage} snapshots safely to PNG or JPG using a temporary file in
 * the target directory followed by atomic replacement so failed exports never damage existing files.
 */
public final class ImageExporter {

    private static final Logger LOGGER = System.getLogger(ImageExporter.class.getName());

    /** Supported export image formats. */
    public enum Format {
        PNG,
        JPG;

        /**
         * Infers the export format from {@code path}'s case-insensitive extension
         * ({@code .png}, {@code .jpg}, {@code .jpeg}), or throws {@link PhotonestException}.
         */
        public static Format fromPath(Path path) {
            if (path == null || path.getFileName() == null) {
                throw new PhotonestException("No export file specified.");
            }
            String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
            if (name.endsWith(".png")) {
                return PNG;
            }
            if (name.endsWith(".jpg") || name.endsWith(".jpeg")) {
                return JPG;
            }
            throw new PhotonestException(
                    "Unsupported export format for \"" + path.getFileName() + "\". Choose PNG or JPG.");
        }
    }

    @FunctionalInterface
    private interface TempFileWriter {
        void write(Path tempFile) throws IOException;
    }

    private ImageExporter() {}

    /**
     * Exports {@code image} as straight-ARGB PNG to {@code target}.
     */
    public static void exportPng(PixelImage image, Path target) {
        exportPng(image, target, CancelToken.none());
    }

    /**
     * Exports {@code image} as straight-ARGB PNG to {@code target}, checking {@code token}.
     */
    public static void exportPng(PixelImage image, Path target, CancelToken token) {
        Objects.requireNonNull(image, "image");
        Objects.requireNonNull(target, "target");
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();

        exportWithTempFile(target, effectiveToken, tempFile -> {
            BufferedImage out = toStraightArgbBufferedImage(image, effectiveToken);
            writePng(out, tempFile, target, effectiveToken);
        });
    }

    /**
     * Exports {@code image} as JPG flattened onto white ({@code 0xFFFFFF}) with {@code quality}
     * in {@code 0.0..1.0}.
     */
    public static void exportJpg(PixelImage image, Path target, double quality) {
        exportJpg(image, target, quality, CancelToken.none());
    }

    /**
     * Exports {@code image} as JPG flattened onto white ({@code 0xFFFFFF}) with {@code quality}
     * in {@code 0.0..1.0}, checking {@code token}.
     */
    public static void exportJpg(PixelImage image, Path target, double quality, CancelToken token) {
        Objects.requireNonNull(image, "image");
        Objects.requireNonNull(target, "target");
        if (Double.isNaN(quality)) {
            throw new IllegalArgumentException("JPEG quality must not be NaN.");
        }
        float clampedQuality = (float) Math.clamp(quality, 0.0, 1.0);
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();

        exportWithTempFile(target, effectiveToken, tempFile -> {
            BufferedImage out = flattenOnWhiteRgb(image, effectiveToken);
            writeJpg(out, clampedQuality, tempFile, target, effectiveToken);
        });
    }

    private static void exportWithTempFile(
            Path target, CancelToken token, TempFileWriter writer) {
        Path absoluteTarget = target.toAbsolutePath();
        Path parent = absoluteTarget.getParent();
        if (parent == null || !Files.isDirectory(parent)) {
            throw new PhotonestException(
                    "Could not save image to \"" + target + "\": destination folder does not exist.");
        }
        if (Files.isDirectory(absoluteTarget)) {
            throw new PhotonestException(
                    "Could not save image to \"" + target + "\": destination is a directory.");
        }

        Path tempFile = null;
        try {
            tempFile = Files.createTempFile(parent, ".photonest-export-", ".tmp");
            writer.write(tempFile);
            token.throwIfCancelled();
            moveReplacingTarget(tempFile, absoluteTarget);
            tempFile = null;
        } catch (CancellationException | PhotonestException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            if (token.isCancelled()) {
                token.throwIfCancelled();
            }
            throw new PhotonestException("Could not save image to \"" + target + "\".", e);
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException cleanupEx) {
                    LOGGER.log(Level.WARNING, "Failed to clean up temporary export file: " + tempFile, cleanupEx);
                }
            }
        }
    }

    private static BufferedImage toStraightArgbBufferedImage(PixelImage image, CancelToken token) {
        int width = image.width();
        int height = image.height();
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int[] src = image.data();
        int[] dst = ((DataBufferInt) out.getRaster().getDataBuffer()).getData();
        for (int y = 0; y < height; y++) {
            token.throwIfCancelled();
            int offset = y * width;
            System.arraycopy(src, offset, dst, offset, width);
        }
        return out;
    }

    private static BufferedImage flattenOnWhiteRgb(PixelImage image, CancelToken token) {
        int width = image.width();
        int height = image.height();
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int[] src = image.data();
        int[] dst = ((DataBufferInt) out.getRaster().getDataBuffer()).getData();
        for (int y = 0; y < height; y++) {
            token.throwIfCancelled();
            int rowStart = y * width;
            int rowEnd = rowStart + width;
            for (int i = rowStart; i < rowEnd; i++) {
                int argb = src[i];
                int a = (argb >>> 24) & 0xFF;
                if (a == 255) {
                    dst[i] = argb & 0x00FFFFFF;
                } else if (a == 0) {
                    dst[i] = 0x00FFFFFF;
                } else {
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;
                    int invA = 255 - a;
                    int rOut = Math.clamp(Math.round((r * a + 255 * invA) / 255.0), 0, 255);
                    int gOut = Math.clamp(Math.round((g * a + 255 * invA) / 255.0), 0, 255);
                    int bOut = Math.clamp(Math.round((b * a + 255 * invA) / 255.0), 0, 255);
                    dst[i] = (rOut << 16) | (gOut << 8) | bOut;
                }
            }
        }
        return out;
    }

    private static void writePng(BufferedImage out, Path tempFile, Path target, CancelToken token)
            throws IOException {
        token.throwIfCancelled();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(tempFile.toFile())) {
            if (ios == null) {
                throw new PhotonestException("Could not save image to \"" + target + "\".");
            }
            if (!ImageIO.write(out, "png", ios)) {
                throw new PhotonestException(
                        "Could not save image to \"" + target + "\": no PNG writer is available.");
            }
            ios.flush();
        }
    }

    private static void writeJpg(
            BufferedImage out, float quality, Path tempFile, Path target, CancelToken token)
            throws IOException {
        token.throwIfCancelled();
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpg");
        if (!writers.hasNext()) {
            throw new PhotonestException(
                    "Could not save image to \"" + target + "\": no JPG writer is available.");
        }
        ImageWriter writer = writers.next();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(tempFile.toFile())) {
            if (ios == null) {
                throw new PhotonestException("Could not save image to \"" + target + "\".");
            }
            try {
                attachAbortListener(writer, token);
                writer.setOutput(ios);
                ImageWriteParam param = writer.getDefaultWriteParam();
                if (param.canWriteCompressed()) {
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality(quality);
                }
                writer.write(null, new IIOImage(out, null, null), param);
                ios.flush();
            } finally {
                writer.dispose();
            }
        }
    }

    private static void moveReplacingTarget(Path tempFile, Path target) throws IOException {
        try {
            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void attachAbortListener(ImageWriter writer, CancelToken token) {
        if (token == CancelToken.none()) {
            return;
        }
        writer.addIIOWriteProgressListener(new IIOWriteProgressListener() {
            @Override
            public void imageStarted(ImageWriter source, int imageIndex) {
                if (token.isCancelled()) {
                    source.abort();
                }
            }

            @Override
            public void imageProgress(ImageWriter source, float percentageDone) {
                if (token.isCancelled()) {
                    source.abort();
                }
            }

            @Override
            public void imageComplete(ImageWriter source) {}

            @Override
            public void thumbnailStarted(ImageWriter source, int imageIndex, int thumbnailIndex) {}

            @Override
            public void thumbnailProgress(ImageWriter source, float percentageDone) {}

            @Override
            public void thumbnailComplete(ImageWriter source) {}

            @Override
            public void writeAborted(ImageWriter source) {}
        });
    }
}
