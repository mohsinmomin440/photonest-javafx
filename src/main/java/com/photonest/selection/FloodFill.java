package com.photonest.selection;

import com.photonest.core.CancelToken;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import java.util.Arrays;
import java.util.Objects;
import java.util.stream.IntStream;

/**
 * Flood fill algorithm (Algorithm 5) for Magic Wand and Bucket tools.
 * Operates directly on straight (non-premultiplied) ARGB pixels in {@link PixelImage}.
 * Contiguous fills use an explicit primitive {@code int[]} scanline stack and a bit-packed
 * {@code long[]} visited bitmap without recursion; non-contiguous fills test all candidate
 * pixels row-by-row in parallel on large regions.
 */
public final class FloodFill {

    private static final long PARALLEL_AREA_THRESHOLD = 4096L;
    private static final int PARALLEL_HEIGHT_THRESHOLD = 16;

    private FloodFill() {}

    /**
     * Returns {@code true} if straight-ARGB pixel {@code argb} matches {@code seedArgb} within
     * {@code tolerance} (clamped to {@code 0..255}) across all channels, or if both pixels are
     * fully transparent ({@code alpha == 0}).
     */
    public static boolean matches(int argb, int seedArgb, int tolerance) {
        return matchesClamped(argb, seedArgb, Math.clamp(tolerance, 0, 255));
    }

    public static Mask fillMask(
            PixelImage image, int seedX, int seedY, int tolerance, boolean contiguous) {
        return fillMask(image, seedX, seedY, tolerance, contiguous, null, CancelToken.none());
    }

    public static Mask fillMask(
            PixelImage image,
            int seedX,
            int seedY,
            int tolerance,
            boolean contiguous,
            Selection clipSelection) {
        return fillMask(image, seedX, seedY, tolerance, contiguous, clipSelection, CancelToken.none());
    }

    public static Mask fillMask(
            PixelImage image,
            int seedX,
            int seedY,
            int tolerance,
            boolean contiguous,
            CancelToken token) {
        return fillMask(image, seedX, seedY, tolerance, contiguous, null, token);
    }

    /**
     * Computes an 8-bit {@link Mask} ({@code 255} for matched pixels, {@code 0} otherwise)
     * starting from {@code (seedX, seedY)}. Never modifies {@code image}.
     *
     * @param clipSelection optional selection restricting expansion and marked pixels to
     *     coordinates where {@code clipSelection.coverage(x, y) > 0}
     * @param token optional cooperative cancellation token checked periodically
     */
    public static Mask fillMask(
            PixelImage image,
            int seedX,
            int seedY,
            int tolerance,
            boolean contiguous,
            Selection clipSelection,
            CancelToken token) {
        Objects.requireNonNull(image, "image");
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();

        int width = image.width();
        int height = image.height();
        Mask result = new Mask(width, height);
        if (seedX < 0 || seedX >= width || seedY < 0 || seedY >= height) {
            return result;
        }
        if (clipSelection != null && clipSelection.coverage(seedX, seedY) == 0) {
            return result;
        }

        int[] pixels = image.data();
        byte[] maskData = result.data();
        int seedArgb = pixels[seedY * width + seedX];
        int tol = Math.clamp(tolerance, 0, 255);

        if (contiguous) {
            fillContiguous(
                    pixels, maskData, width, height, seedX, seedY, seedArgb, tol, clipSelection, effectiveToken);
        } else {
            fillNonContiguous(
                    pixels, maskData, width, height, seedArgb, tol, clipSelection, effectiveToken);
        }
        return result;
    }

    private static void fillContiguous(
            int[] pixels,
            byte[] maskData,
            int width,
            int height,
            int seedX,
            int seedY,
            int seedArgb,
            int tol,
            Selection clipSelection,
            CancelToken token) {
        long totalPixels = (long) width * height;
        int bitmapWords = (int) ((totalPixels + 63L) >>> 6);
        long[] visited = new long[bitmapWords];

        int initialCapacity = Math.min(4096, Math.max(64, width));
        IntStack stack = new IntStack(initialCapacity);
        stack.push(seedY * width + seedX);

        while (!stack.isEmpty()) {
            token.throwIfCancelled();
            int idx = stack.pop();
            if (isVisited(visited, idx)) {
                continue;
            }

            int y = idx / width;
            int x = idx - y * width;
            int rowOffset = y * width;

            int xLeft = x;
            while (xLeft > 0) {
                int nx = xLeft - 1;
                int nIdx = rowOffset + nx;
                if (!isEligible(pixels, visited, nIdx, nx, y, seedArgb, tol, clipSelection)) {
                    break;
                }
                xLeft = nx;
            }

            int xRight = x;
            while (xRight + 1 < width) {
                int nx = xRight + 1;
                int nIdx = rowOffset + nx;
                if (!isEligible(pixels, visited, nIdx, nx, y, seedArgb, tol, clipSelection)) {
                    break;
                }
                xRight = nx;
            }

            for (int cx = xLeft; cx <= xRight; cx++) {
                int cIdx = rowOffset + cx;
                markVisited(visited, cIdx);
                maskData[cIdx] = (byte) 255;
            }

            if (y > 0) {
                pushSpanSeeds(
                        pixels, visited, width, y - 1, xLeft, xRight, seedArgb, tol, clipSelection, stack);
            }
            if (y + 1 < height) {
                pushSpanSeeds(
                        pixels, visited, width, y + 1, xLeft, xRight, seedArgb, tol, clipSelection, stack);
            }
        }
    }

    private static void pushSpanSeeds(
            int[] pixels,
            long[] visited,
            int width,
            int rowY,
            int xLeft,
            int xRight,
            int seedArgb,
            int tol,
            Selection clipSelection,
            IntStack stack) {
        int rowOffset = rowY * width;
        boolean inRun = false;
        for (int cx = xLeft; cx <= xRight; cx++) {
            int cIdx = rowOffset + cx;
            if (isEligible(pixels, visited, cIdx, cx, rowY, seedArgb, tol, clipSelection)) {
                if (!inRun) {
                    stack.push(cIdx);
                    inRun = true;
                }
            } else {
                inRun = false;
            }
        }
    }

    private static void fillNonContiguous(
            int[] pixels,
            byte[] maskData,
            int width,
            int height,
            int seedArgb,
            int tol,
            Selection clipSelection,
            CancelToken token) {
        int startX = 0;
        int endX = width;
        int startY = 0;
        int endY = height;
        if (clipSelection != null) {
            Rect clip = clipSelection.bounds().intersect(new Rect(0, 0, width, height));
            if (clip.isEmpty()) {
                return;
            }
            startX = clip.x();
            endX = clip.right();
            startY = clip.y();
            endY = clip.bottom();
        }

        int spanW = endX - startX;
        int spanH = endY - startY;
        long area = (long) spanW * spanH;
        if (area >= PARALLEL_AREA_THRESHOLD && spanH >= PARALLEL_HEIGHT_THRESHOLD) {
            final int fxStart = startX;
            final int fxEnd = endX;
            IntStream.range(startY, endY)
                    .parallel()
                    .forEach(
                            y -> {
                                token.throwIfCancelled();
                                fillNonContiguousRow(
                                        pixels, maskData, width, y, fxStart, fxEnd, seedArgb, tol, clipSelection);
                            });
        } else {
            for (int y = startY; y < endY; y++) {
                token.throwIfCancelled();
                fillNonContiguousRow(
                        pixels, maskData, width, y, startX, endX, seedArgb, tol, clipSelection);
            }
        }
    }

    private static void fillNonContiguousRow(
            int[] pixels,
            byte[] maskData,
            int width,
            int y,
            int startX,
            int endX,
            int seedArgb,
            int tol,
            Selection clipSelection) {
        int rowOffset = y * width;
        if (clipSelection == null) {
            for (int x = startX; x < endX; x++) {
                int idx = rowOffset + x;
                if (matchesClamped(pixels[idx], seedArgb, tol)) {
                    maskData[idx] = (byte) 255;
                }
            }
        } else {
            for (int x = startX; x < endX; x++) {
                if (clipSelection.coverage(x, y) > 0) {
                    int idx = rowOffset + x;
                    if (matchesClamped(pixels[idx], seedArgb, tol)) {
                        maskData[idx] = (byte) 255;
                    }
                }
            }
        }
    }

    private static boolean isEligible(
            int[] pixels,
            long[] visited,
            int idx,
            int x,
            int y,
            int seedArgb,
            int tol,
            Selection clipSelection) {
        return !isVisited(visited, idx)
                && matchesClamped(pixels[idx], seedArgb, tol)
                && (clipSelection == null || clipSelection.coverage(x, y) > 0);
    }

    private static boolean isVisited(long[] visited, int idx) {
        return (visited[idx >>> 6] & (1L << idx)) != 0L;
    }

    private static void markVisited(long[] visited, int idx) {
        visited[idx >>> 6] |= (1L << idx);
    }

    private static boolean matchesClamped(int argb, int seedArgb, int tol) {
        int pa = (argb >>> 24) & 0xFF;
        int sa = (seedArgb >>> 24) & 0xFF;
        if (pa == 0 && sa == 0) {
            return true;
        }
        int da = pa - sa;
        if (da < -tol || da > tol) {
            return false;
        }
        int dr = ((argb >>> 16) & 0xFF) - ((seedArgb >>> 16) & 0xFF);
        if (dr < -tol || dr > tol) {
            return false;
        }
        int dg = ((argb >>> 8) & 0xFF) - ((seedArgb >>> 8) & 0xFF);
        if (dg < -tol || dg > tol) {
            return false;
        }
        int db = (argb & 0xFF) - (seedArgb & 0xFF);
        return db >= -tol && db <= tol;
    }

    private static final class IntStack {
        private int[] data;
        private int size;

        IntStack(int initialCapacity) {
            this.data = new int[initialCapacity];
        }

        void push(int value) {
            if (size == data.length) {
                int nextCapacity = data.length >= (1 << 30) ? Integer.MAX_VALUE : data.length << 1;
                if (nextCapacity == data.length) {
                    throw new OutOfMemoryError("FloodFill stack capacity exceeded");
                }
                data = Arrays.copyOf(data, nextCapacity);
            }
            data[size++] = value;
        }

        int pop() {
            return data[--size];
        }

        boolean isEmpty() {
            return size == 0;
        }
    }
}
