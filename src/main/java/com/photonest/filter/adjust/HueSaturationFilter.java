package com.photonest.filter.adjust;

import com.photonest.core.Adjustment;
import com.photonest.filter.AdjustmentFilter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Hue, Saturation, and Lightness adjustment (Algorithm 7) on straight ARGB pixels via RGB <-> HSL
 * conversion. Lightness shifts toward white (positive) or black (negative). Alpha is unchanged.
 */
public final class HueSaturationFilter
        implements AdjustmentFilter<HueSaturationFilter.Params> {

    public static final String ID = "adjust.hue_saturation";

    public record Params(double hue, double saturation, double lightness) {
        public Params {
            hue = AdjustSupport.clampFinite(hue, -180.0, 180.0, "hue");
            saturation = AdjustSupport.clampFinite(saturation, -1.0, 1.0, "saturation");
            lightness = AdjustSupport.clampFinite(lightness, -1.0, 1.0, "lightness");
        }

        public static Params defaults() {
            return new Params(0.0, 0.0, 0.0);
        }
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec.DoubleRange("hue", "Hue", -180.0, 180.0, 1.0, 0.0, false, 0),
            new ParamSpec.DoubleRange("saturation", "Saturation", -1.0, 1.0, 0.01, 0.0, false, 2),
            new ParamSpec.DoubleRange("lightness", "Lightness", -1.0, 1.0, 0.01, 0.0, false, 2));

    private static final FilterRegistry.ParamCodec<Params> CODEC =
            new FilterRegistry.ParamCodec<>() {
                @Override
                public Map<String, Object> toMap(Params params) {
                    Objects.requireNonNull(params, "params");
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("hue", params.hue());
                    map.put("saturation", params.saturation());
                    map.put("lightness", params.lightness());
                    return Map.copyOf(map);
                }

                @Override
                public Params fromMap(Map<String, Object> values) {
                    double h = AdjustSupport.doubleParam(values, "hue", 0.0);
                    double s = AdjustSupport.doubleParam(values, "saturation", 0.0);
                    double l = AdjustSupport.doubleParam(values, "lightness", 0.0);
                    return new Params(h, s, l);
                }
            };

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Hue / Saturation";
    }

    @Override
    public Params defaults() {
        return Params.defaults();
    }

    public List<ParamSpec> paramSpecs() {
        return SPECS;
    }

    public FilterRegistry.ParamCodec<Params> codec() {
        return CODEC;
    }

    @Override
    public Adjustment createAdjustment(Params params) {
        Objects.requireNonNull(params, "params");
        double dh = params.hue() / 360.0;
        double satMul = 1.0 + params.saturation();
        double dl = params.lightness();
        if (params.hue() == 0.0 && params.saturation() == 0.0 && dl == 0.0) {
            return AdjustSupport.identityAdjustment(ID);
        }
        return new Adjustment() {
            @Override
            public String id() {
                return ID;
            }

            @Override
            public int applyPixel(int argb) {
                if ((argb >>> 24) == 0) {
                    return argb;
                }
                double r = ((argb >>> 16) & 0xFF) / 255.0;
                double g = ((argb >>> 8) & 0xFF) / 255.0;
                double b = (argb & 0xFF) / 255.0;

                double max = Math.max(r, Math.max(g, b));
                double min = Math.min(r, Math.min(g, b));
                double l = 0.5 * (max + min);
                double d = max - min;
                double h;
                double s;
                if (d == 0.0) {
                    h = 0.0;
                    s = 0.0;
                } else {
                    s = l <= 0.5 ? d / (max + min) : d / (2.0 - max - min);
                    if (max == r) {
                        h = (g - b) / d + (g < b ? 6.0 : 0.0);
                    } else if (max == g) {
                        h = (b - r) / d + 2.0;
                    } else {
                        h = (r - g) / d + 4.0;
                    }
                    h /= 6.0;
                }

                h = (h + dh) % 1.0;
                if (h < 0.0) {
                    h += 1.0;
                }
                s = Math.clamp(s * satMul, 0.0, 1.0);
                if (dl > 0.0) {
                    l = l + (1.0 - l) * dl;
                } else if (dl < 0.0) {
                    l = l * (1.0 + dl);
                }
                l = Math.clamp(l, 0.0, 1.0);

                double nr;
                double ng;
                double nb;
                if (s == 0.0) {
                    nr = l;
                    ng = l;
                    nb = l;
                } else {
                    double q = l < 0.5 ? l * (1.0 + s) : l + s - l * s;
                    double p = 2.0 * l - q;
                    nr = hueToRgb(p, q, h + 1.0 / 3.0);
                    ng = hueToRgb(p, q, h);
                    nb = hueToRgb(p, q, h - 1.0 / 3.0);
                }

                int ir = Math.clamp(Math.round(nr * 255.0), 0, 255);
                int ig = Math.clamp(Math.round(ng * 255.0), 0, 255);
                int ib = Math.clamp(Math.round(nb * 255.0), 0, 255);
                return (argb & 0xFF000000) | (ir << 16) | (ig << 8) | ib;
            }
        };
    }

    private static double hueToRgb(double p, double q, double t) {
        if (t < 0.0) {
            t += 1.0;
        }
        if (t > 1.0) {
            t -= 1.0;
        }
        if (t < 1.0 / 6.0) {
            return p + (q - p) * 6.0 * t;
        }
        if (t < 0.5) {
            return q;
        }
        if (t < 2.0 / 3.0) {
            return p + (q - p) * (2.0 / 3.0 - t) * 6.0;
        }
        return p;
    }
}
