package com.photonest.filter;

import com.photonest.core.Adjustment;
import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.filter.adjust.BrightnessContrastFilter;
import com.photonest.filter.adjust.ColorBalanceFilter;
import com.photonest.filter.adjust.CurvesFilter;
import com.photonest.filter.adjust.ExposureFilter;
import com.photonest.filter.adjust.GrayscaleFilter;
import com.photonest.filter.adjust.HueSaturationFilter;
import com.photonest.filter.adjust.InvertFilter;
import com.photonest.filter.adjust.LevelsFilter;
import com.photonest.filter.adjust.PosterizeFilter;
import com.photonest.filter.adjust.SepiaFilter;
import com.photonest.filter.adjust.ThresholdFilter;
import com.photonest.filter.adjust.WhiteBalanceFilter;
import com.photonest.filter.blur.GaussianBlurFilter;
import com.photonest.filter.blur.MotionBlurFilter;
import com.photonest.filter.blur.RadialBlurFilter;
import com.photonest.filter.effect.AddNoiseFilter;
import com.photonest.filter.effect.EdgeDetectFilter;
import com.photonest.filter.effect.EmbossFilter;
import com.photonest.filter.effect.MedianFilter;
import com.photonest.filter.effect.OilPaintFilter;
import com.photonest.filter.effect.PixelateFilter;
import com.photonest.filter.effect.UnsharpMaskFilter;
import com.photonest.filter.effect.VignetteFilter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Ordered registry of adjustments and image filters grouped by menu category, carrying declarative
 * {@link ParamSpec} definitions and serialization codecs.
 */
public final class FilterRegistry {

    public enum Category {
        ADJUSTMENTS("Adjustments"),
        BLUR("Blur"),
        EFFECTS("Effects");

        private final String displayName;

        Category(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }

    public enum UiKind {
        IMMEDIATE,
        GENERIC_DIALOG,
        LEVELS_DIALOG,
        CURVES_DIALOG
    }

    /** Bidirectional parameter map codec shared between generic dialogs and project persistence. */
    public interface ParamCodec<P> {

        ParamCodec<ParamSpec.NoParams> NONE = new ParamCodec<>() {
            @Override
            public Map<String, Object> toMap(ParamSpec.NoParams params) {
                return Map.of();
            }

            @Override
            public ParamSpec.NoParams fromMap(Map<String, Object> values) {
                return ParamSpec.NoParams.INSTANCE;
            }
        };

        Map<String, Object> toMap(P params);

        P fromMap(Map<String, Object> values);
    }

    public record Entry<P>(
            Filter<P> filter,
            Category category,
            UiKind uiKind,
            List<ParamSpec> params,
            ParamCodec<P> codec,
            String acceleratorHint) {

        public Entry {
            Objects.requireNonNull(filter, "filter");
            Objects.requireNonNull(category, "category");
            Objects.requireNonNull(uiKind, "uiKind");
            Objects.requireNonNull(params, "params");
            Objects.requireNonNull(codec, "codec");
            params = List.copyOf(params);
            acceleratorHint = acceleratorHint == null ? "" : acceleratorHint;
        }

        public String id() {
            return filter.id();
        }

        public String displayName() {
            return filter.displayName();
        }

        public P defaults() {
            return filter.defaults();
        }

        public PixelImage apply(PixelImage src, P value, CancelToken token) {
            return filter.apply(src, value, token);
        }

        /**
         * Scales pixel-based parameters cleanly for reduced-resolution live previews.
         */
        public P scaleForPreview(P value, double scaleFactor) {
            if (!Double.isFinite(scaleFactor) || scaleFactor <= 0.0 || Math.abs(scaleFactor - 1.0) < 1e-6) {
                return value;
            }
            boolean anyScaled = false;
            for (ParamSpec spec : params) {
                if ((spec instanceof ParamSpec.DoubleRange d && d.pixelScaled())
                        || (spec instanceof ParamSpec.IntRange r && r.pixelScaled())) {
                    anyScaled = true;
                    break;
                }
            }
            if (!anyScaled) {
                return value;
            }
            Map<String, Object> map = new LinkedHashMap<>(codec.toMap(value));
            for (ParamSpec spec : params) {
                if (spec instanceof ParamSpec.DoubleRange d && d.pixelScaled()) {
                    Object raw = map.get(d.key());
                    double v = raw instanceof Number n ? n.doubleValue() : d.defaultValue();
                    double scaled = Math.clamp(v * scaleFactor, d.min(), d.max());
                    map.put(d.key(), scaled);
                } else if (spec instanceof ParamSpec.IntRange r && r.pixelScaled()) {
                    Object raw = map.get(r.key());
                    int v = raw instanceof Number n ? n.intValue() : r.defaultValue();
                    int scaled = Math.clamp((int) Math.round(v * scaleFactor), r.min(), r.max());
                    map.put(r.key(), scaled);
                }
            }
            return codec.fromMap(map);
        }
    }

    private final Map<String, Entry<?>> byId = new LinkedHashMap<>();
    private final List<Entry<?>> ordered = new ArrayList<>();

    public <P> void register(
            Filter<P> filter,
            Category category,
            UiKind uiKind,
            List<ParamSpec> params,
            ParamCodec<P> codec,
            String acceleratorHint) {
        Entry<P> entry = new Entry<>(filter, category, uiKind, params, codec, acceleratorHint);
        String id = entry.id();
        if (byId.containsKey(id)) {
            throw new IllegalArgumentException("Duplicate filter id: " + id);
        }
        byId.put(id, entry);
        ordered.add(entry);
    }

    public List<Entry<?>> entries() {
        return Collections.unmodifiableList(ordered);
    }

    public List<Entry<?>> entries(Category category) {
        Objects.requireNonNull(category, "category");
        List<Entry<?>> result = new ArrayList<>();
        for (Entry<?> entry : ordered) {
            if (entry.category() == category) {
                result.add(entry);
            }
        }
        return Collections.unmodifiableList(result);
    }

    public Optional<Entry<?>> findById(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(byId.get(id));
    }

    /**
     * Reconstructs an {@link Adjustment} from a registered adjustment filter id and serialized
     * parameter map. Used by non-destructive adjustment layers and project loading.
     */
    public Optional<Adjustment> createAdjustment(String id, Map<String, Object> rawParams) {
        Optional<Entry<?>> found = findById(id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        return createAdjustmentFromEntry(found.get(), rawParams);
    }

    private static <P> Optional<Adjustment> createAdjustmentFromEntry(
            Entry<P> entry, Map<String, Object> rawParams) {
        if (!(entry.filter() instanceof AdjustmentFilter<P> adjustFilter)) {
            return Optional.empty();
        }
        P params = rawParams == null || rawParams.isEmpty()
                ? entry.defaults()
                : entry.codec().fromMap(rawParams);
        return Optional.of(adjustFilter.createAdjustment(params));
    }

    /** Creates the default Photonest filter registry containing all Phase 4 adjustments and filters. */
    public static FilterRegistry createDefault() {
        FilterRegistry registry = new FilterRegistry();

        BrightnessContrastFilter brightnessContrast = new BrightnessContrastFilter();
        registry.register(
                brightnessContrast,
                Category.ADJUSTMENTS,
                UiKind.GENERIC_DIALOG,
                brightnessContrast.paramSpecs(),
                brightnessContrast.codec(),
                "");

        ExposureFilter exposure = new ExposureFilter();
        registry.register(
                exposure, Category.ADJUSTMENTS, UiKind.GENERIC_DIALOG, exposure.paramSpecs(), exposure.codec(), "");

        HueSaturationFilter hueSaturation = new HueSaturationFilter();
        registry.register(
                hueSaturation,
                Category.ADJUSTMENTS,
                UiKind.GENERIC_DIALOG,
                hueSaturation.paramSpecs(),
                hueSaturation.codec(),
                "Ctrl+U");

        LevelsFilter levels = new LevelsFilter();
        registry.register(
                levels,
                Category.ADJUSTMENTS,
                UiKind.LEVELS_DIALOG,
                levels.paramSpecs(),
                levels.codec(),
                "Ctrl+L");

        CurvesFilter curves = new CurvesFilter();
        registry.register(
                curves,
                Category.ADJUSTMENTS,
                UiKind.CURVES_DIALOG,
                curves.paramSpecs(),
                curves.codec(),
                "Ctrl+M");

        ColorBalanceFilter colorBalance = new ColorBalanceFilter();
        registry.register(
                colorBalance,
                Category.ADJUSTMENTS,
                UiKind.GENERIC_DIALOG,
                colorBalance.paramSpecs(),
                colorBalance.codec(),
                "");

        WhiteBalanceFilter whiteBalance = new WhiteBalanceFilter();
        registry.register(
                whiteBalance,
                Category.ADJUSTMENTS,
                UiKind.GENERIC_DIALOG,
                whiteBalance.paramSpecs(),
                whiteBalance.codec(),
                "");

        InvertFilter invert = new InvertFilter();
        registry.register(
                invert, Category.ADJUSTMENTS, UiKind.IMMEDIATE, invert.paramSpecs(), invert.codec(), "Ctrl+I");

        GrayscaleFilter grayscale = new GrayscaleFilter();
        registry.register(
                grayscale,
                Category.ADJUSTMENTS,
                UiKind.IMMEDIATE,
                grayscale.paramSpecs(),
                grayscale.codec(),
                "");

        SepiaFilter sepia = new SepiaFilter();
        registry.register(
                sepia, Category.ADJUSTMENTS, UiKind.GENERIC_DIALOG, sepia.paramSpecs(), sepia.codec(), "");

        ThresholdFilter threshold = new ThresholdFilter();
        registry.register(
                threshold, Category.ADJUSTMENTS, UiKind.GENERIC_DIALOG, threshold.paramSpecs(), threshold.codec(), "");

        PosterizeFilter posterize = new PosterizeFilter();
        registry.register(
                posterize, Category.ADJUSTMENTS, UiKind.GENERIC_DIALOG, posterize.paramSpecs(), posterize.codec(), "");

        GaussianBlurFilter gaussianBlur = new GaussianBlurFilter();
        registry.register(
                gaussianBlur,
                Category.BLUR,
                UiKind.GENERIC_DIALOG,
                gaussianBlur.paramSpecs(),
                gaussianBlur.codec(),
                "");

        MotionBlurFilter motionBlur = new MotionBlurFilter();
        registry.register(
                motionBlur, Category.BLUR, UiKind.GENERIC_DIALOG, motionBlur.paramSpecs(), motionBlur.codec(), "");

        RadialBlurFilter radialBlur = new RadialBlurFilter();
        registry.register(
                radialBlur, Category.BLUR, UiKind.GENERIC_DIALOG, radialBlur.paramSpecs(), radialBlur.codec(), "");

        UnsharpMaskFilter unsharpMask = new UnsharpMaskFilter();
        registry.register(
                unsharpMask,
                Category.EFFECTS,
                UiKind.GENERIC_DIALOG,
                unsharpMask.paramSpecs(),
                unsharpMask.codec(),
                "");

        AddNoiseFilter addNoise = new AddNoiseFilter();
        registry.register(
                addNoise, Category.EFFECTS, UiKind.GENERIC_DIALOG, addNoise.paramSpecs(), addNoise.codec(), "");

        MedianFilter median = new MedianFilter();
        registry.register(
                median, Category.EFFECTS, UiKind.GENERIC_DIALOG, median.paramSpecs(), median.codec(), "");

        PixelateFilter pixelate = new PixelateFilter();
        registry.register(
                pixelate, Category.EFFECTS, UiKind.GENERIC_DIALOG, pixelate.paramSpecs(), pixelate.codec(), "");

        VignetteFilter vignette = new VignetteFilter();
        registry.register(
                vignette, Category.EFFECTS, UiKind.GENERIC_DIALOG, vignette.paramSpecs(), vignette.codec(), "");

        EdgeDetectFilter edgeDetect = new EdgeDetectFilter();
        registry.register(
                edgeDetect, Category.EFFECTS, UiKind.IMMEDIATE, edgeDetect.paramSpecs(), edgeDetect.codec(), "");

        EmbossFilter emboss = new EmbossFilter();
        registry.register(
                emboss, Category.EFFECTS, UiKind.GENERIC_DIALOG, emboss.paramSpecs(), emboss.codec(), "");

        OilPaintFilter oilPaint = new OilPaintFilter();
        registry.register(
                oilPaint, Category.EFFECTS, UiKind.GENERIC_DIALOG, oilPaint.paramSpecs(), oilPaint.codec(), "");

        return registry;
    }
}
