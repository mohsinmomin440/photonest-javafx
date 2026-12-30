package com.photonest.io;

import com.photonest.core.CancelToken;
import com.photonest.core.DocumentLimits;
import com.photonest.core.PhotonestException;
import com.photonest.core.PixelImage;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import javax.imageio.event.IIOReadProgressListener;
import javax.imageio.stream.ImageInputStream;

/**
 * Safely imports PNG, JPG/JPEG, BMP, and GIF (first frame) files into straight-ARGB {@link PixelImage}
 * instances, validating dimensions against {@link DocumentLimits} before decoding pixel buffers.
 */
public final class ImageReader {

    private static final Set<String> SUPPORTED_FORMAT_NAMES = Set.of("png", "jpg", "jpeg", "bmp", "gif");
    private static final Set<String> SUPPORTED_EXTENSIONS = Set.of(".png", ".jpg", ".jpeg", ".bmp", ".gif", ".psd");

    private ImageReader() {}

    /**
     * Returns {@code true} if {@code path} has a case-insensitive supported raster extension
     * ({@code .png}, {@code .jpg}, {@code .jpeg}, {@code .bmp}, or {@code .gif}).
     */
    public static boolean isSupportedExtension(Path path) {
        if (path == null) {
            return false;
        }
        Path fileName = path.getFileName();
        if (fileName == null) {
            return false;
        }
        String lowerName = fileName.toString().toLowerCase(Locale.ROOT);
        for (String ext : SUPPORTED_EXTENSIONS) {
            if (lowerName.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Reads the first frame of {@code path} into a straight-ARGB {@link PixelImage}.
     */
    public static PixelImage read(Path path) {
        return read(path, CancelToken.none());
    }

    /**
     * Reads the first frame of {@code path} into a straight-ARGB {@link PixelImage}, checking
     * {@code token} before decoding, during ImageIO progress callbacks, and between output rows.
     */
    public static PixelImage read(Path path, CancelToken token) {
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();
        validateReadableFile(path);

        String fileName = displayName(path);
        if (fileName.toLowerCase(Locale.ROOT).endsWith(".psd")) {
            return PsdReader.read(path, effectiveToken);
        }
        try (ImageInputStream iis = ImageIO.createImageInputStream(path.toFile())) {
            if (iis == null) {
                throw new PhotonestException("Unsupported or unreadable image file: " + fileName);
            }
            javax.imageio.ImageReader reader = findSupportedReader(iis);
            if (reader == null) {
                throw new PhotonestException("Unsupported or unreadable image file: " + fileName);
            }
            try {
                return decodeFirstFrame(reader, iis, fileName, effectiveToken);
            } finally {
                reader.dispose();
            }
        } catch (CancellationException | PhotonestException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            if (effectiveToken.isCancelled()) {
                effectiveToken.throwIfCancelled();
            }
            throw new PhotonestException("Unsupported or unreadable image file: " + fileName, e);
        }
    }

    private static void validateReadableFile(Path path) {
        if (path == null) {
            throw new PhotonestException("No image file specified.");
        }
        String fileName = displayName(path);
        if (!Files.exists(path)) {
            throw new PhotonestException("Image file does not exist: " + fileName);
        }
        if (!Files.isRegularFile(path)) {
            throw new PhotonestException("Not a regular image file: " + fileName);
        }
        if (!Files.isReadable(path)) {
            throw new PhotonestException("Image file is not readable: " + fileName);
        }
    }

    private static javax.imageio.ImageReader findSupportedReader(ImageInputStream iis) throws IOException {
        Iterator<javax.imageio.ImageReader> readers = ImageIO.getImageReaders(iis);
        javax.imageio.ImageReader selected = null;
        while (readers.hasNext()) {
            javax.imageio.ImageReader candidate = readers.next();
            if (selected == null && isSupportedFormat(candidate)) {
                selected = candidate;
            } else {
                candidate.dispose();
            }
        }
        return selected;
    }

    private static boolean isSupportedFormat(javax.imageio.ImageReader reader) throws IOException {
        String formatName = reader.getFormatName();
        return formatName != null && SUPPORTED_FORMAT_NAMES.contains(formatName.toLowerCase(Locale.ROOT));
    }

    private static PixelImage decodeFirstFrame(
            javax.imageio.ImageReader reader,
            ImageInputStream iis,
            String fileName,
            CancelToken token) throws IOException {
        reader.setInput(iis, true, true);
        token.throwIfCancelled();

        // Check header dimensions before allocating any decoded raster buffer.
        int width = reader.getWidth(0);
        int height = reader.getHeight(0);
        DocumentLimits.validateDimensions(width, height);

        attachAbortListener(reader, token);
        AtomicReference<String> fatalWarning = attachCorruptionWarningListener(reader);
        token.throwIfCancelled();

        BufferedImage decoded = reader.read(0);
        token.throwIfCancelled();
        if (fatalWarning.get() != null) {
            throw new PhotonestException(
                    "Corrupt or truncated image file: " + fileName + " (" + fatalWarning.get() + ")");
        }
        if (decoded == null) {
            throw new PhotonestException("Unsupported or unreadable image file: " + fileName);
        }

        int actualWidth = decoded.getWidth();
        int actualHeight = decoded.getHeight();
        if (actualWidth != width || actualHeight != height) {
            DocumentLimits.validateDimensions(actualWidth, actualHeight);
        }

        return toStraightArgb(decoded, token);
    }

    private static PixelImage toStraightArgb(BufferedImage decoded, CancelToken token) {
        int width = decoded.getWidth();
        int height = decoded.getHeight();
        PixelImage out = new PixelImage(width, height);
        int[] data = out.data();
        // BufferedImage.getRGB normalizes indexed, BGR, grayscale, and premultiplied rasters to straight ARGB.
        for (int y = 0; y < height; y++) {
            token.throwIfCancelled();
            decoded.getRGB(0, y, width, 1, data, y * width, width);
        }
        return out;
    }

    private static void attachAbortListener(javax.imageio.ImageReader reader, CancelToken token) {
        if (token == CancelToken.none()) {
            return;
        }
        reader.addIIOReadProgressListener(new IIOReadProgressListener() {
            @Override
            public void sequenceStarted(javax.imageio.ImageReader source, int minIndex) {}

            @Override
            public void sequenceComplete(javax.imageio.ImageReader source) {}

            @Override
            public void imageStarted(javax.imageio.ImageReader source, int imageIndex) {
                if (token.isCancelled()) {
                    source.abort();
                }
            }

            @Override
            public void imageProgress(javax.imageio.ImageReader source, float percentageDone) {
                if (token.isCancelled()) {
                    source.abort();
                }
            }

            @Override
            public void imageComplete(javax.imageio.ImageReader source) {}

            @Override
            public void thumbnailStarted(
                    javax.imageio.ImageReader source, int imageIndex, int thumbnailIndex) {}

            @Override
            public void thumbnailProgress(javax.imageio.ImageReader source, float percentageDone) {}

            @Override
            public void thumbnailComplete(javax.imageio.ImageReader source) {}

            @Override
            public void readAborted(javax.imageio.ImageReader source) {}
        });
    }

    private static AtomicReference<String> attachCorruptionWarningListener(javax.imageio.ImageReader reader) {
        AtomicReference<String> fatalWarning = new AtomicReference<>();
        reader.addIIOReadWarningListener((source, warning) -> {
            if (isTruncationWarning(warning)) {
                fatalWarning.compareAndSet(null, warning);
                source.abort();
            }
        });
        return fatalWarning;
    }

    private static boolean isTruncationWarning(String warning) {
        if (warning == null) {
            return false;
        }
        String lower = warning.toLowerCase(Locale.ROOT);
        return lower.contains("truncated") || lower.contains("premature end");
    }

    private static String displayName(Path path) {
        Path fileName = path.getFileName();
        return fileName != null ? fileName.toString() : path.toString();
    }
}
