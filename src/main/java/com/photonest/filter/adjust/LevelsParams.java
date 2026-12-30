package com.photonest.filter.adjust;

import java.util.Objects;

/**
 * Immutable parameter set for the Levels adjustment ({@code A02}), holding master RGB and
 * per-channel (R, G, B) input/gamma/output mappings.
 */
public record LevelsParams(
        ChannelLevels master,
        ChannelLevels red,
        ChannelLevels green,
        ChannelLevels blue) {

    public LevelsParams {
        Objects.requireNonNull(master, "master");
        Objects.requireNonNull(red, "red");
        Objects.requireNonNull(green, "green");
        Objects.requireNonNull(blue, "blue");
    }

    public static LevelsParams defaults() {
        ChannelLevels id = ChannelLevels.identity();
        return new LevelsParams(id, id, id, id);
    }

    public LevelsParams withChannel(CurveChannel channel, ChannelLevels levels) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(levels, "levels");
        return switch (channel) {
            case RGB -> new LevelsParams(levels, red, green, blue);
            case RED -> new LevelsParams(master, levels, green, blue);
            case GREEN -> new LevelsParams(master, red, levels, blue);
            case BLUE -> new LevelsParams(master, red, green, levels);
        };
    }

    public ChannelLevels channel(CurveChannel channel) {
        Objects.requireNonNull(channel, "channel");
        return switch (channel) {
            case RGB -> master;
            case RED -> red;
            case GREEN -> green;
            case BLUE -> blue;
        };
    }

    public enum CurveChannel {
        RGB("RGB"),
        RED("Red"),
        GREEN("Green"),
        BLUE("Blue");

        private final String displayName;

        CurveChannel(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }

    public record ChannelLevels(int inBlack, double gamma, int inWhite, int outBlack, int outWhite) {

        public static final double MIN_GAMMA = 0.10;
        public static final double MAX_GAMMA = 9.99;

        public ChannelLevels {
            inBlack = Math.clamp(inBlack, 0, 254);
            inWhite = Math.clamp(inWhite, inBlack + 1, 255);
            if (!Double.isFinite(gamma)) {
                throw new IllegalArgumentException("Gamma must be finite");
            }
            gamma = Math.clamp(gamma, MIN_GAMMA, MAX_GAMMA);
            outBlack = Math.clamp(outBlack, 0, 255);
            outWhite = Math.clamp(outWhite, 0, 255);
        }

        public static ChannelLevels identity() {
            return new ChannelLevels(0, 1.0, 255, 0, 255);
        }
    }
}
