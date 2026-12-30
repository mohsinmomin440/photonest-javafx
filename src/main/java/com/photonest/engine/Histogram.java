package com.photonest.engine;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

/**
 * Immutable 256-bin colour histogram for Red, Green, Blue, and Rec.709 Luminance (PRD {@code A05},
 * Algorithm 7). Skips fully transparent pixels and optionally restricts counting to a
 * {@link Selection}.
 */
public final class Histogram {

    public static final int BINS = 256;

    private static final long PARALLEL_AREA_THRESHOLD = 4096L;
    private static final int PARALLEL_HEIGHT_THRESHOLD = 16;

    private static final Histogram EMPTY =
            new Histogram(new int[BINS], new int[BINS], new int[BINS], new int[BINS], 0);

    public enum Channel {
        RED,
        GREEN,
        BLUE,
        LUMINANCE
    }

    private final int[] red;
    private final int[] green;
    private final int[] blue;
    private final int[] luminance;
    private final int pixelCount;
    private final int maxRgbCount;
    private final int maxLuminanceCount;
    private final int maxCount;

    private Histogram(int[] red, int[] green, int[] blue, int[] luminance, int pixelCount) {
        this.red = red;
        this.green = green;
        this.blue = blue;
        this.luminance = luminance;
        this.pixelCount = pixelCount;
        int rgbPeak = 0;
        int lumPeak = 0;
        for (int i = 0; i < BINS; i++) {
            rgbPeak = Math.max(rgbPeak, Math.max(red[i], Math.max(green[i], blue[i])));
            lumPeak = Math.max(lumPeak, luminance[i]);
        }
        this.maxRgbCount = rgbPeak;
        this.maxLuminanceCount = lumPeak;
        this.maxCount = Math.max(rgbPeak, lumPeak);
    }

    public static Histogram empty() {
        return EMPTY;
    }

    public static Histogram compute(PixelImage image) {
        return compute(image, null, 0, 0, CancelToken.none());
    }

    public static Histogram compute(PixelImage image, Selection selection) {
        return compute(image, selection, 0, 0, CancelToken.none());
    }

    public static Histogram compute(
            PixelImage image, Selection selection, int offsetX, int offsetY) {
        return compute(image, selection, offsetX, offsetY, CancelToken.none());
    }

    /**
     * Computes the histogram of straight-ARGB {@code image}. Pixels with alpha {@code 0} are
     * ignored. When {@code selection != null}, only pixels where
     * {@code selection.coverage(offsetX + x, offsetY + y) > 0} are counted.
     */
    public static Histogram compute(
            PixelImage image, Selection selection, int offsetX, int offsetY, CancelToken token) {
        Objects.requireNonNull(image, "image");
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();

        if (selection != null && selection.isEmpty()) {
            return EMPTY;
        }

        int w = image.width();
        int h = image.height();
        int x0 = 0;
        int y0 = 0;
        int x1 = w;
        int y1 = h;
        if (selection != null) {
            Rect selBounds = selection.bounds();
            x0 = (int) Math.clamp((long) selBounds.x() - offsetX, 0L, w);
            x1 = (int) Math.clamp((long) selBounds.right() - offsetX, 0L, w);
            y0 = (int) Math.clamp((long) selBounds.y() - offsetY, 0L, h);
            y1 = (int) Math.clamp((long) selBounds.bottom() - offsetY, 0L, h);
            if (x0 >= x1 || y0 >= y1) {
                return EMPTY;
            }
        }

        int[] data = image.data();
        int spanW = x1 - x0;
        int spanH = y1 - y0;
        long area = (long) spanW * spanH;

        if (area >= PARALLEL_AREA_THRESHOLD && spanH >= PARALLEL_HEIGHT_THRESHOLD) {
            int chunks = Math.min(spanH, Math.max(2, Runtime.getRuntime().availableProcessors() * 2));
            int startY = y0;
            int endY = y1;
            int sx0 = x0;
            int sx1 = x1;
            List<ChunkCounts> partials = IntStream.range(0, chunks)
                    .parallel()
                    .mapToObj(chunk -> {
                        int cy0 = startY + (int) ((long) chunk * spanH / chunks);
                        int cy1 = startY + (int) ((long) (chunk + 1) * spanH / chunks);
                        return countRows(
                                data, w, sx0, sx1, cy0, cy1, selection, offsetX, offsetY, effectiveToken);
                    })
                    .toList();
            return mergeChunks(partials);
        }

        ChunkCounts single = countRows(
                data, w, x0, x1, y0, y1, selection, offsetX, offsetY, effectiveToken);
        return single.count == 0
                ? EMPTY
                : new Histogram(single.red, single.green, single.blue, single.luminance, single.count);
    }

    private static final class ChunkCounts {
        final int[] red = new int[BINS];
        final int[] green = new int[BINS];
        final int[] blue = new int[BINS];
        final int[] luminance = new int[BINS];
        int count;
    }

    private static ChunkCounts countRows(
            int[] data,
            int width,
            int x0,
            int x1,
            int y0,
            int y1,
            Selection selection,
            int offsetX,
            int offsetY,
            CancelToken token) {
        ChunkCounts acc = new ChunkCounts();
        int[] rBins = acc.red;
        int[] gBins = acc.green;
        int[] bBins = acc.blue;
        int[] lBins = acc.luminance;
        int count = 0;

        if (selection == null) {
            for (int y = y0; y < y1; y++) {
                token.throwIfCancelled();
                int rowBase = y * width;
                for (int x = x0; x < x1; x++) {
                    int argb = data[rowBase + x];
                    if (((argb >>> 24) & 0xFF) == 0) {
                        continue;
                    }
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;
                    int lum = Math.clamp(Math.round(0.2126 * r + 0.7152 * g + 0.0722 * b), 0, 255);
                    rBins[r]++;
                    gBins[g]++;
                    bBins[b]++;
                    lBins[lum]++;
                    count++;
                }
            }
        } else {
            for (int y = y0; y < y1; y++) {
                token.throwIfCancelled();
                int rowBase = y * width;
                int docY = offsetY + y;
                for (int x = x0; x < x1; x++) {
                    if (selection.coverage(offsetX + x, docY) <= 0) {
                        continue;
                    }
                    int argb = data[rowBase + x];
                    if (((argb >>> 24) & 0xFF) == 0) {
                        continue;
                    }
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;
                    int lum = Math.clamp(Math.round(0.2126 * r + 0.7152 * g + 0.0722 * b), 0, 255);
                    rBins[r]++;
                    gBins[g]++;
                    bBins[b]++;
                    lBins[lum]++;
                    count++;
                }
            }
        }
        acc.count = count;
        return acc;
    }

    private static Histogram mergeChunks(List<ChunkCounts> chunks) {
        int[] red = new int[BINS];
        int[] green = new int[BINS];
        int[] blue = new int[BINS];
        int[] luminance = new int[BINS];
        int total = 0;
        for (ChunkCounts chunk : chunks) {
            total += chunk.count;
            for (int i = 0; i < BINS; i++) {
                red[i] += chunk.red[i];
                green[i] += chunk.green[i];
                blue[i] += chunk.blue[i];
                luminance[i] += chunk.luminance[i];
            }
        }
        return total == 0 ? EMPTY : new Histogram(red, green, blue, luminance, total);
    }

    public int[] red() {
        return red.clone();
    }

    public int[] green() {
        return green.clone();
    }

    public int[] blue() {
        return blue.clone();
    }

    public int[] luminance() {
        return luminance.clone();
    }

    public int bin(Channel channel, int idx) {
        Objects.requireNonNull(channel, "channel");
        if (idx < 0 || idx >= BINS) {
            throw new IndexOutOfBoundsException("Histogram bin index out of 0..255: " + idx);
        }
        return switch (channel) {
            case RED -> red[idx];
            case GREEN -> green[idx];
            case BLUE -> blue[idx];
            case LUMINANCE -> luminance[idx];
        };
    }

    public int pixelCount() {
        return pixelCount;
    }

    public int maxCount() {
        return maxCount;
    }

    public int maxRgbCount() {
        return maxRgbCount;
    }

    public int maxLuminanceCount() {
        return maxLuminanceCount;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof Histogram other)) {
            return false;
        }
        return pixelCount == other.pixelCount
                && Arrays.equals(red, other.red)
                && Arrays.equals(green, other.green)
                && Arrays.equals(blue, other.blue)
                && Arrays.equals(luminance, other.luminance);
    }

    @Override
    public int hashCode() {
        int result = Integer.hashCode(pixelCount);
        result = 31 * result + Arrays.hashCode(red);
        result = 31 * result + Arrays.hashCode(green);
        result = 31 * result + Arrays.hashCode(blue);
        result = 31 * result + Arrays.hashCode(luminance);
        return result;
    }

    @Override
    public String toString() {
        return "Histogram[pixelCount=" + pixelCount + ", maxCount=" + maxCount + "]";
    }
}
