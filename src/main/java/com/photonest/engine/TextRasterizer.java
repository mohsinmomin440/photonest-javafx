package com.photonest.engine;

import com.photonest.core.DocumentLimits;
import com.photonest.core.PixelImage;
import com.photonest.core.TextSpec;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.LineMetrics;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

/**
 * Rasterizes {@link TextSpec} into straight-ARGB {@link PixelImage} using Java2D
 * with automatic per-run font fallback (supporting English, Gujarati, and mixed scripts).
 *
 * <p>Java2D renders onto {@link BufferedImage#TYPE_INT_ARGB_PRE} (premultiplied ARGB),
 * and every pixel is converted via {@link Premultiply#toStraight(int)} so anti-aliased
 * edges remain in straight (non-premultiplied) ARGB without dark halos.
 */
public final class TextRasterizer {

    private static final int AA_PAD = 2;
    private static final int PARALLEL_PIXEL_THRESHOLD = 65_536;

    private static final List<String> PREFERRED_FALLBACK_FAMILIES = List.of(
            "Nirmala UI",
            "Noto Sans Gujarati",
            "Shruti",
            "Segoe UI",
            "Dialog",
            "SansSerif");

    private static final FontRenderContext MEASURE_FRC =
            new FontRenderContext(null, true, true);

    private static volatile List<String> cachedFamilies;
    private static final ConcurrentHashMap<Integer, String> FALLBACK_FAMILY_CACHE =
            new ConcurrentHashMap<>();

    private TextRasterizer() {}

    /**
     * Returns a sorted, unmodifiable list of available font family names on this JVM,
     * ensuring standard logical families ({@code SansSerif}, {@code Serif}, {@code Monospaced})
     * and installed Gujarati-capable families are discoverable.
     */
    public static List<String> availableFontFamilies() {
        List<String> cached = cachedFamilies;
        if (cached != null) {
            return cached;
        }
        String[] installed =
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames();
        Set<String> sorted = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        sorted.addAll(Arrays.asList(installed));
        sorted.add("SansSerif");
        sorted.add("Serif");
        sorted.add("Monospaced");
        List<String> result = Collections.unmodifiableList(new ArrayList<>(sorted));
        cachedFamilies = result;
        return result;
    }

    /**
     * Resolves a Java2D {@link Font} for {@code spec}. If {@code spec.text()} contains
     * characters that the requested {@code spec.fontFamily()} cannot display, falls back
     * to an installed font family capable of displaying those characters.
     */
    public static Font resolveFont(TextSpec spec) {
        Objects.requireNonNull(spec, "spec");
        int style = (spec.bold() ? Font.BOLD : Font.PLAIN)
                | (spec.italic() ? Font.ITALIC : Font.PLAIN);
        float size = (float) spec.fontSize();
        Font primary = new Font(spec.fontFamily(), style, 1).deriveFont(size);

        String text = spec.text();
        if (text.isEmpty()) {
            return primary;
        }
        int badIndex = primary.canDisplayUpTo(text);
        if (badIndex < 0) {
            return primary;
        }

        // First look for a single fallback font that can display the entire string.
        for (String candidateName : candidateFallbackFamilies()) {
            Font candidate = new Font(candidateName, style, 1).deriveFont(size);
            if (candidate.canDisplayUpTo(text) < 0) {
                return candidate;
            }
        }

        // Otherwise fall back to a font capable of displaying the first missing code point.
        int badCodePoint = text.codePointAt(badIndex);
        String fallbackName = findFallbackFamilyForCodePoint(badCodePoint);
        if (fallbackName != null) {
            return new Font(fallbackName, style, 1).deriveFont(size);
        }
        return primary;
    }

    /**
     * Rasterizes {@code spec} into a tight straight-ARGB {@link PixelImage}.
     * Empty or whitespace-only text returns a {@code 1x1} transparent {@link PixelImage}.
     */
    public static PixelImage rasterize(TextSpec spec) {
        Objects.requireNonNull(spec, "spec");
        String normalized = spec.text().replace("\r\n", "\n").replace('\r', '\n');
        if (normalized.isEmpty() || ((spec.argb() >>> 24) & 0xFF) == 0) {
            return new PixelImage(1, 1);
        }

        int style = (spec.bold() ? Font.BOLD : Font.PLAIN)
                | (spec.italic() ? Font.ITALIC : Font.PLAIN);
        float size = (float) spec.fontSize();
        Font primaryFont = new Font(spec.fontFamily(), style, 1).deriveFont(size);

        String[] lines = normalized.split("\n", -1);
        LineMetrics baseMetrics = primaryFont.getLineMetrics("Ag", MEASURE_FRC);
        double lineStep = Math.max(1.0, baseMetrics.getHeight());

        List<TextLayout> layouts = new ArrayList<>(lines.length);
        double[] advances = new double[lines.length];
        double maxWidth = 0.0;

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.isEmpty()) {
                layouts.add(null);
                advances[i] = 0.0;
            } else {
                AttributedString attr = buildAttributedLine(line, primaryFont, style, size);
                TextLayout layout = new TextLayout(attr.getIterator(), MEASURE_FRC);
                layouts.add(layout);
                double adv = Math.max(layout.getAdvance(), layout.getBounds().getMaxX());
                advances[i] = adv;
                if (adv > maxWidth) {
                    maxWidth = adv;
                }
            }
        }

        double[] lineX = new double[lines.length];
        double[] baselineY = new double[lines.length];
        double cursorY = baseMetrics.getAscent();

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        boolean hasInk = false;

        for (int i = 0; i < lines.length; i++) {
            TextLayout layout = layouts.get(i);
            baselineY[i] = cursorY;
            cursorY += lineStep;
            if (layout == null) {
                continue;
            }
            lineX[i] = switch (spec.alignment()) {
                case LEFT -> 0.0;
                case CENTER -> (maxWidth - advances[i]) * 0.5;
                case RIGHT -> maxWidth - advances[i];
            };
            Rectangle pixelBounds = layout.getPixelBounds(
                    MEASURE_FRC, (float) lineX[i], (float) baselineY[i]);
            if (pixelBounds.width > 0 && pixelBounds.height > 0) {
                hasInk = true;
                minX = Math.min(minX, pixelBounds.x);
                minY = Math.min(minY, pixelBounds.y);
                maxX = Math.max(maxX, pixelBounds.x + pixelBounds.width);
                maxY = Math.max(maxY, pixelBounds.y + pixelBounds.height);
            }
        }

        if (!hasInk) {
            return new PixelImage(1, 1);
        }

        int originX = minX - AA_PAD;
        int originY = minY - AA_PAD;
        int rawW = (maxX + AA_PAD) - originX;
        int rawH = (maxY + AA_PAD) - originY;

        int width = Math.clamp(rawW, 1, DocumentLimits.MAX_SIDE);
        int height = Math.clamp(rawH, 1, DocumentLimits.MAX_SIDE);
        if ((long) width * height > DocumentLimits.MAX_PIXELS) {
            height = (int) Math.max(1L, DocumentLimits.MAX_PIXELS / width);
        }

        BufferedImage surface = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = surface.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setColor(new Color(spec.argb(), true));
            g.translate(-originX, -originY);

            for (int i = 0; i < layouts.size(); i++) {
                TextLayout layout = layouts.get(i);
                if (layout != null) {
                    layout.draw(g, (float) lineX[i], (float) baselineY[i]);
                }
            }
        } finally {
            g.dispose();
        }

        return toStraightPixelImage(surface);
    }

    private static AttributedString buildAttributedLine(
            String line, Font primaryFont, int style, float size) {
        AttributedString attr = new AttributedString(line);
        if (primaryFont.canDisplayUpTo(line) < 0) {
            attr.addAttribute(TextAttribute.FONT, primaryFont, 0, line.length());
            return attr;
        }

        int len = line.length();
        int runStart = 0;
        Font runFont = fontForCodePoint(line.codePointAt(0), primaryFont, style, size);
        int i = Character.charCount(line.codePointAt(0));

        while (i < len) {
            int cp = line.codePointAt(i);
            Font nextFont = fontForCodePoint(cp, primaryFont, style, size);
            if (!nextFont.getFamily(Locale.ROOT).equals(runFont.getFamily(Locale.ROOT))) {
                attr.addAttribute(TextAttribute.FONT, runFont, runStart, i);
                runStart = i;
                runFont = nextFont;
            }
            i += Character.charCount(cp);
        }
        attr.addAttribute(TextAttribute.FONT, runFont, runStart, len);
        return attr;
    }

    private static Font fontForCodePoint(int codePoint, Font primaryFont, int style, float size) {
        if (primaryFont.canDisplay(codePoint)) {
            return primaryFont;
        }
        String fallbackName = findFallbackFamilyForCodePoint(codePoint);
        if (fallbackName != null) {
            return new Font(fallbackName, style, 1).deriveFont(size);
        }
        return primaryFont;
    }

    private static String findFallbackFamilyForCodePoint(int codePoint) {
        String cached = FALLBACK_FAMILY_CACHE.get(codePoint);
        if (cached != null) {
            return cached;
        }
        for (String family : candidateFallbackFamilies()) {
            Font probe = new Font(family, Font.PLAIN, 12);
            if (probe.canDisplay(codePoint)) {
                FALLBACK_FAMILY_CACHE.putIfAbsent(codePoint, family);
                return family;
            }
        }
        return null;
    }

    private static List<String> candidateFallbackFamilies() {
        List<String> available = availableFontFamilies();
        List<String> candidates = new ArrayList<>(PREFERRED_FALLBACK_FAMILIES.size() + available.size());
        for (String preferred : PREFERRED_FALLBACK_FAMILIES) {
            if (available.contains(preferred)) {
                candidates.add(preferred);
            }
        }
        candidates.addAll(available);
        return candidates;
    }

    static PixelImage toStraightPixelImage(BufferedImage premulSurface) {
        int width = premulSurface.getWidth();
        int height = premulSurface.getHeight();
        int[] src = ((DataBufferInt) premulSurface.getRaster().getDataBuffer()).getData();
        PixelImage out = new PixelImage(width, height);
        int[] dst = out.data();

        if ((long) width * height >= PARALLEL_PIXEL_THRESHOLD) {
            IntStream.range(0, height).parallel().forEach(y -> {
                int rowOffset = y * width;
                for (int x = 0; x < width; x++) {
                    int idx = rowOffset + x;
                    dst[idx] = Premultiply.toStraight(src[idx]);
                }
            });
        } else {
            for (int i = 0; i < src.length; i++) {
                dst[i] = Premultiply.toStraight(src[i]);
            }
        }
        return out;
    }
}
