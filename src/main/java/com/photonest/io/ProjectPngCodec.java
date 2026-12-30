package com.photonest.io;

import com.photonest.core.CancelToken;
import com.photonest.core.DocumentLimits;
import com.photonest.core.Mask;
import com.photonest.core.PhotonestException;
import com.photonest.core.PixelImage;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.DataBufferInt;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Iterator;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import javax.imageio.event.IIOReadProgressListener;
import javax.imageio.stream.ImageInputStream;

/**
 * PNG encoding/decoding helpers for {@code .pnest} project archives: straight-ARGB {@code TYPE_INT_ARGB},
 * 8-bit grayscale {@code TYPE_BYTE_GRAY} masks, 256 px preview downscaling, and untrusted header-first validation.
 */
final class ProjectPngCodec {

    static final int MAX_PREVIEW_SIDE = 256;

    static final class BudgetTracker {
        private long remainingBytes;

        BudgetTracker(long maxBytes) {
            this.remainingBytes = maxBytes;
        }

        void consume(long bytes) {
            if (bytes < 0 || bytes > remainingBytes) {
                throw new PhotonestException(
                        "Project exceeds maximum decoded memory budget.");
            }
            remainingBytes -= bytes;
        }
    }

    private ProjectPngCodec() {}

    static InputStream boundedStream(InputStream in, long maxBytes, String entryName) {
        return new FilterInputStream(in) {
            private long remaining = maxBytes;

            @Override
            public int read() throws IOException {
                if (remaining <= 0) {
                    throw new PhotonestException(
                            "Archive entry exceeds maximum allowed size: " + entryName);
                }
                int b = super.read();
                if (b >= 0) {
                    remaining--;
                }
                return b;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                if (len == 0) {
                    return 0;
                }
                if (remaining <= 0) {
                    throw new PhotonestException(
                            "Archive entry exceeds maximum allowed size: " + entryName);
                }
                int toRead = (int) Math.min(len, remaining);
                int n = super.read(b, off, toRead);
                if (n > 0) {
                    remaining -= n;
                }
                return n;
            }
        };
    }

    static void writeStraightArgbPng(PixelImage image, OutputStream out, CancelToken token)
            throws IOException {
        BufferedImage bi = toStraightArgbBufferedImage(image, token);
        if (!ImageIO.write(bi, "png", out)) {
            throw new PhotonestException("No PNG writer is available.");
        }
    }

    static void writeGrayMaskPng(Mask mask, OutputStream out, CancelToken token)
            throws IOException {
        int width = mask.width();
        int height = mask.height();
        BufferedImage bi = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        byte[] src = mask.data();
        byte[] dst = ((DataBufferByte) bi.getRaster().getDataBuffer()).getData();
        for (int y = 0; y < height; y++) {
            token.throwIfCancelled();
            int offset = y * width;
            System.arraycopy(src, offset, dst, offset, width);
        }
        if (!ImageIO.write(bi, "png", out)) {
            throw new PhotonestException("No PNG writer is available.");
        }
    }

    static void writePreviewPng(PixelImage preview, OutputStream out, CancelToken token)
            throws IOException {
        BufferedImage srcBi = toStraightArgbBufferedImage(preview, token);
        int w = srcBi.getWidth();
        int h = srcBi.getHeight();
        BufferedImage outBi = srcBi;
        if (w > MAX_PREVIEW_SIDE || h > MAX_PREVIEW_SIDE) {
            double scale = Math.min((double) MAX_PREVIEW_SIDE / w, (double) MAX_PREVIEW_SIDE / h);
            int targetW = Math.max(1, (int) Math.round(w * scale));
            int targetH = Math.max(1, (int) Math.round(h * scale));
            outBi = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2 = outBi.createGraphics();
            try {
                g2.setRenderingHint(
                        RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g2.setRenderingHint(
                        RenderingHints.KEY_RENDERING,
                        RenderingHints.VALUE_RENDER_QUALITY);
                g2.drawImage(srcBi, 0, 0, targetW, targetH, null);
            } finally {
                g2.dispose();
            }
        }
        token.throwIfCancelled();
        if (!ImageIO.write(outBi, "png", out)) {
            throw new PhotonestException("No PNG writer is available.");
        }
    }

    static PixelImage readStraightArgbPng(
            InputStream in, String entryName, BudgetTracker budget, CancelToken token)
            throws IOException {
        BufferedImage decoded = decodePng(in, entryName, (w, h) -> {
            DocumentLimits.validateDimensions(w, h);
            budget.consume((long) w * h * 4L);
        }, token);
        int width = decoded.getWidth();
        int height = decoded.getHeight();
        PixelImage out = new PixelImage(width, height);
        int[] data = out.data();
        for (int y = 0; y < height; y++) {
            token.throwIfCancelled();
            decoded.getRGB(0, y, width, 1, data, y * width, width);
        }
        return out;
    }

    static Mask readGrayMaskPng(
            InputStream in,
            String entryName,
            int expectedWidth,
            int expectedHeight,
            BudgetTracker budget,
            CancelToken token)
            throws IOException {
        BufferedImage decoded = decodePng(in, entryName, (w, h) -> {
            DocumentLimits.validateDimensions(w, h);
            if (w != expectedWidth || h != expectedHeight) {
                throw new PhotonestException(
                        "Mask dimensions " + w + "x" + h + " do not match document size "
                                + expectedWidth + "x" + expectedHeight + " for \"" + entryName + "\".");
            }
            budget.consume((long) w * h);
        }, token);
        int width = decoded.getWidth();
        int height = decoded.getHeight();
        Mask mask = new Mask(width, height);
        byte[] dst = mask.data();
        if (decoded.getType() == BufferedImage.TYPE_BYTE_GRAY
                && decoded.getRaster().getDataBuffer() instanceof DataBufferByte db
                && db.getData().length == width * height) {
            byte[] src = db.getData();
            for (int y = 0; y < height; y++) {
                token.throwIfCancelled();
                int offset = y * width;
                System.arraycopy(src, offset, dst, offset, width);
            }
        } else {
            for (int y = 0; y < height; y++) {
                token.throwIfCancelled();
                int rowOffset = y * width;
                for (int x = 0; x < width; x++) {
                    dst[rowOffset + x] = (byte) ((decoded.getRGB(x, y) >>> 16) & 0xFF);
                }
            }
        }
        return mask;
    }

    @FunctionalInterface
    private interface DimensionValidator {
        void validate(int width, int height);
    }

    private static BufferedImage decodePng(
            InputStream in, String entryName, DimensionValidator validator, CancelToken token)
            throws IOException {
        try (ImageInputStream iis = ImageIO.createImageInputStream(in)) {
            if (iis == null) {
                throw new PhotonestException("Unreadable PNG entry: " + entryName);
            }
            javax.imageio.ImageReader reader = findPngReader(iis);
            if (reader == null) {
                throw new PhotonestException("Invalid or unsupported PNG entry: " + entryName);
            }
            try {
                reader.setInput(iis, true, true);
                token.throwIfCancelled();

                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                validator.validate(width, height);

                attachAbortListener(reader, token);
                AtomicReference<String> fatalWarning = attachCorruptionWarningListener(reader);
                token.throwIfCancelled();

                BufferedImage decoded = reader.read(0);
                token.throwIfCancelled();
                if (fatalWarning.get() != null) {
                    throw new PhotonestException(
                            "Corrupt or truncated PNG entry \"" + entryName + "\": " + fatalWarning.get());
                }
                if (decoded == null) {
                    throw new PhotonestException("Unreadable PNG entry: " + entryName);
                }
                if (decoded.getWidth() != width || decoded.getHeight() != height) {
                    throw new PhotonestException(
                            "Decoded PNG dimensions mismatch in entry: " + entryName);
                }
                return decoded;
            } finally {
                reader.dispose();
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

    private static javax.imageio.ImageReader findPngReader(ImageInputStream iis) throws IOException {
        Iterator<javax.imageio.ImageReader> readers = ImageIO.getImageReaders(iis);
        javax.imageio.ImageReader selected = null;
        while (readers.hasNext()) {
            javax.imageio.ImageReader candidate = readers.next();
            String fmt = candidate.getFormatName();
            if (selected == null && fmt != null && "png".equals(fmt.toLowerCase(Locale.ROOT))) {
                selected = candidate;
            } else {
                candidate.dispose();
            }
        }
        return selected;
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
            if (warning != null) {
                String lower = warning.toLowerCase(Locale.ROOT);
                if (lower.contains("truncated") || lower.contains("premature end")) {
                    fatalWarning.compareAndSet(null, warning);
                    source.abort();
                }
            }
        });
        return fatalWarning;
    }
}
