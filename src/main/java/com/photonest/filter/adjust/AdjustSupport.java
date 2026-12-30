package com.photonest.filter.adjust;

import com.photonest.core.Adjustment;
import java.util.Map;
import java.util.Objects;

/**
 * Package-private helpers shared across LUT and parameter codecs in {@code filter.adjust}.
 * All adjustments operate on straight ARGB channels and preserve alpha unchanged.
 */
final class AdjustSupport {

    private AdjustSupport() {}

    static Adjustment identityAdjustment(String id) {
        Objects.requireNonNull(id, "id");
        return new Adjustment() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public int applyPixel(int argb) {
                return argb;
            }
        };
    }

    static Adjustment singleLutAdjustment(String id, int[] lut) {
        Objects.requireNonNull(id, "id");
        if (lut.length != 256) {
            throw new IllegalArgumentException("LUT must have length 256");
        }
        int[] table = lut.clone();
        return new Adjustment() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public int applyPixel(int argb) {
                if ((argb >>> 24) == 0) {
                    return argb;
                }
                int nr = table[(argb >>> 16) & 0xFF];
                int ng = table[(argb >>> 8) & 0xFF];
                int nb = table[argb & 0xFF];
                return (argb & 0xFF000000) | (nr << 16) | (ng << 8) | nb;
            }
        };
    }

    static Adjustment channelLutAdjustment(
            String id, int[] redLut, int[] greenLut, int[] blueLut) {
        Objects.requireNonNull(id, "id");
        if (redLut.length != 256 || greenLut.length != 256 || blueLut.length != 256) {
            throw new IllegalArgumentException("Channel LUTs must have length 256");
        }
        int[] rTable = redLut.clone();
        int[] gTable = greenLut.clone();
        int[] bTable = blueLut.clone();
        return new Adjustment() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public int applyPixel(int argb) {
                if ((argb >>> 24) == 0) {
                    return argb;
                }
                int nr = rTable[(argb >>> 16) & 0xFF];
                int ng = gTable[(argb >>> 8) & 0xFF];
                int nb = bTable[argb & 0xFF];
                return (argb & 0xFF000000) | (nr << 16) | (ng << 8) | nb;
            }
        };
    }

    static int[] composeLut(int[] outer, int[] inner) {
        int[] composed = new int[256];
        for (int i = 0; i < 256; i++) {
            composed[i] = outer[inner[i]];
        }
        return composed;
    }

    static int luminance8(int r, int g, int b) {
        return Math.clamp(Math.round(0.2126 * r + 0.7152 * g + 0.0722 * b), 0, 255);
    }

    static double clampFinite(double value, double min, double max, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite");
        }
        return Math.clamp(value, min, max);
    }

    static double doubleParam(Map<?, ?> values, String key, double fallback) {
        if (values == null) {
            return fallback;
        }
        Object raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Number n) {
            double v = n.doubleValue();
            if (!Double.isFinite(v)) {
                throw new IllegalArgumentException("Parameter " + key + " must be finite");
            }
            return v;
        }
        if (raw instanceof String s) {
            try {
                double v = Double.parseDouble(s);
                if (!Double.isFinite(v)) {
                    throw new IllegalArgumentException("Parameter " + key + " must be finite");
                }
                return v;
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("Invalid numeric parameter " + key + ": " + s, ex);
            }
        }
        throw new IllegalArgumentException("Invalid numeric parameter " + key + ": " + raw);
    }

    static int intParam(Map<?, ?> values, String key, int fallback) {
        if (values == null) {
            return fallback;
        }
        Object raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Integer i) {
            return i;
        }
        if (raw instanceof Long l) {
            return Math.clamp(l, Integer.MIN_VALUE, Integer.MAX_VALUE);
        }
        if (raw instanceof Number n) {
            double v = n.doubleValue();
            if (!Double.isFinite(v)) {
                throw new IllegalArgumentException("Parameter " + key + " must be finite");
            }
            return Math.clamp(Math.round(v), Integer.MIN_VALUE, Integer.MAX_VALUE);
        }
        if (raw instanceof String s) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("Invalid integer parameter " + key + ": " + s, ex);
            }
        }
        throw new IllegalArgumentException("Invalid integer parameter " + key + ": " + raw);
    }

    static boolean boolParam(Map<?, ?> values, String key, boolean fallback) {
        if (values == null) {
            return fallback;
        }
        Object raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Boolean b) {
            return b;
        }
        if (raw instanceof String s) {
            if ("true".equalsIgnoreCase(s)) {
                return true;
            }
            if ("false".equalsIgnoreCase(s)) {
                return false;
            }
        }
        throw new IllegalArgumentException("Invalid boolean parameter " + key + ": " + raw);
    }
}
