package com.photonest.filter;

import java.util.List;
import java.util.Objects;

/**
 * Declarative parameter descriptors for {@link Filter} controls so UI dialogs and parameter codecs
 * can build sliders, checkboxes, choices, and scaled preview parameters without reflection.
 */
public sealed interface ParamSpec
        permits ParamSpec.DoubleRange, ParamSpec.IntRange, ParamSpec.Bool, ParamSpec.Choice {

    String key();

    String label();

    /** Marker value type for filters without configurable parameters. */
    record NoParams() {
        public static final NoParams INSTANCE = new NoParams();
    }

    record DoubleRange(
            String key,
            String label,
            double min,
            double max,
            double step,
            double defaultValue,
            boolean pixelScaled,
            int decimals)
            implements ParamSpec {
        public DoubleRange {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(label, "label");
            if (key.isBlank()) {
                throw new IllegalArgumentException("Parameter key must not be blank");
            }
            if (!Double.isFinite(min)
                    || !Double.isFinite(max)
                    || !Double.isFinite(step)
                    || !Double.isFinite(defaultValue)
                    || min > max
                    || step <= 0.0
                    || defaultValue < min
                    || defaultValue > max
                    || decimals < 0) {
                throw new IllegalArgumentException("Invalid DoubleRange spec for " + key);
            }
        }
    }

    record IntRange(
            String key,
            String label,
            int min,
            int max,
            int step,
            int defaultValue,
            boolean pixelScaled)
            implements ParamSpec {
        public IntRange {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(label, "label");
            if (key.isBlank()) {
                throw new IllegalArgumentException("Parameter key must not be blank");
            }
            if (min > max || step <= 0 || defaultValue < min || defaultValue > max) {
                throw new IllegalArgumentException("Invalid IntRange spec for " + key);
            }
        }
    }

    record Bool(String key, String label, boolean defaultValue) implements ParamSpec {
        public Bool {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(label, "label");
            if (key.isBlank()) {
                throw new IllegalArgumentException("Parameter key must not be blank");
            }
        }
    }

    record Choice<E extends Enum<E>>(
            String key,
            String label,
            Class<E> enumType,
            List<E> options,
            List<String> optionLabels,
            E defaultValue)
            implements ParamSpec {
        public Choice {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(enumType, "enumType");
            Objects.requireNonNull(options, "options");
            Objects.requireNonNull(optionLabels, "optionLabels");
            Objects.requireNonNull(defaultValue, "defaultValue");
            if (key.isBlank()) {
                throw new IllegalArgumentException("Parameter key must not be blank");
            }
            options = List.copyOf(options);
            optionLabels = List.copyOf(optionLabels);
            if (options.isEmpty() || options.size() != optionLabels.size()) {
                throw new IllegalArgumentException("Choice options and labels must match and be non-empty");
            }
            if (!options.contains(defaultValue)) {
                throw new IllegalArgumentException("Choice defaultValue must belong to options");
            }
        }
    }
}
