package com.photonest.io;

import com.photonest.core.CancelToken;
import com.photonest.core.DocumentLimits;
import com.photonest.core.PhotonestException;
import com.photonest.core.PixelImage;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CancellationException;

/**
 * Hand-written reader for flattened 8-bit RGB/RGBA PSD files ({@code F08}).
 * Supports Raw (compression 0) and PackBits RLE (compression 1) planar image data.
 */
public final class PsdReader {

    private static final int PSD_SIGNATURE = 0x38425053; // "8BPS"
    private static final int PSD_VERSION = 1;
    private static final int COLOR_MODE_RGB = 3;

    private PsdReader() {}

    public static PixelImage read(Path path, CancelToken token) {
        Objects.requireNonNull(path, "path");
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();

        String fileName = path.getFileName() != null ? path.getFileName().toString() : path.toString();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            int sig = in.readInt();
            if (sig != PSD_SIGNATURE) {
                throw new PhotonestException("Invalid PSD signature in \"" + fileName + "\".");
            }
            int version = in.readUnsignedShort();
            if (version != PSD_VERSION) {
                throw new PhotonestException("Unsupported PSD version (" + version + ") in \"" + fileName + "\".");
            }
            skipFully(in, 6); // reserved

            int channels = in.readUnsignedShort();
            int height = in.readInt();
            int width = in.readInt();
            int depth = in.readUnsignedShort();
            int colorMode = in.readUnsignedShort();

            if (colorMode != COLOR_MODE_RGB || depth != 8 || (channels != 3 && channels != 4)) {
                throw new PhotonestException(
                        "Only 8-bit RGB/RGBA PSD files are supported (\"" + fileName + "\").");
            }
            DocumentLimits.validateDimensions(width, height);

            // 2. Color Mode Data Section
            long colorDataLen = Integer.toUnsignedLong(in.readInt());
            skipFully(in, colorDataLen);

            // 3. Image Resources Section
            long resourcesLen = Integer.toUnsignedLong(in.readInt());
            skipFully(in, resourcesLen);

            // 4. Layer and Mask Information Section
            long layerMaskLen = Integer.toUnsignedLong(in.readInt());
            skipFully(in, layerMaskLen);

            // 5. Flattened Image Data Section
            int compression = in.readUnsignedShort();
            if (compression != 0 && compression != 1) {
                throw new PhotonestException(
                        "Unsupported PSD compression (" + compression + ") in \"" + fileName + "\".");
            }

            int planePixels = width * height;
            byte[][] planes = new byte[channels][planePixels];
            if (compression == 0) {
                for (int ch = 0; ch < channels; ch++) {
                    effectiveToken.throwIfCancelled();
                    in.readFully(planes[ch]);
                }
            } else {
                int totalRows = channels * height;
                int[] rowByteCounts = new int[totalRows];
                for (int i = 0; i < totalRows; i++) {
                    rowByteCounts[i] = in.readUnsignedShort();
                }
                int rowIdx = 0;
                for (int ch = 0; ch < channels; ch++) {
                    for (int y = 0; y < height; y++) {
                        if ((y & 31) == 0) {
                            effectiveToken.throwIfCancelled();
                        }
                        decodePackBitsRow(in, rowByteCounts[rowIdx++], planes[ch], y * width, width);
                    }
                }
            }

            PixelImage result = new PixelImage(width, height);
            int[] out = result.data();
            byte[] rPlane = planes[0];
            byte[] gPlane = planes[1];
            byte[] bPlane = planes[2];
            byte[] aPlane = channels == 4 ? planes[3] : null;
            for (int i = 0; i < planePixels; i++) {
                int a = aPlane != null ? (aPlane[i] & 0xFF) : 255;
                int r = rPlane[i] & 0xFF;
                int g = gPlane[i] & 0xFF;
                int b = bPlane[i] & 0xFF;
                out[i] = (a << 24) | (r << 16) | (g << 8) | b;
            }
            return result;
        } catch (CancellationException | PhotonestException e) {
            throw e;
        } catch (EOFException e) {
            throw new PhotonestException("Truncated or corrupt PSD file: " + fileName, e);
        } catch (IOException | RuntimeException e) {
            if (effectiveToken.isCancelled()) {
                effectiveToken.throwIfCancelled();
            }
            throw new PhotonestException("Unsupported or unreadable PSD file: " + fileName, e);
        }
    }

    private static void decodePackBitsRow(
            DataInputStream in, int packedLen, byte[] dest, int destOffset, int width) throws IOException {
        byte[] packed = in.readNBytes(packedLen);
        if (packed.length != packedLen) {
            throw new EOFException("Unexpected EOF in PackBits scanline");
        }
        int pi = 0;
        int di = 0;
        while (pi < packedLen && di < width) {
            int n = packed[pi++];
            if (n >= 0) {
                int count = n + 1;
                int copy = Math.min(count, Math.min(width - di, packedLen - pi));
                System.arraycopy(packed, pi, dest, destOffset + di, copy);
                pi += count;
                di += copy;
            } else if (n != -128) {
                int count = 1 - n;
                if (pi >= packedLen) {
                    break;
                }
                byte val = packed[pi++];
                int end = Math.min(width, di + count);
                while (di < end) {
                    dest[destOffset + di++] = val;
                }
            }
        }
    }

    private static void skipFully(DataInputStream in, long bytes) throws IOException {
        long remaining = bytes;
        while (remaining > 0) {
            long skipped = in.skip(remaining);
            if (skipped > 0) {
                remaining -= skipped;
            } else {
                if (in.read() == -1) {
                    throw new EOFException("Unexpected EOF while skipping PSD section");
                }
                remaining--;
            }
        }
    }
}
