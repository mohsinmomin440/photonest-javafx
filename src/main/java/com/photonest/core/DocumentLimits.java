package com.photonest.core;

/**
 * Shared image and document dimension limits enforced across dialogs, document creation, and image I/O.
 */
public final class DocumentLimits {

    public static final int MAX_SIDE = 8192;
    public static final long MAX_PIXELS = 40_000_000L;

    private DocumentLimits() {}

    public static boolean isValidDimensions(long width, long height) {
        return width > 0
                && height > 0
                && width <= MAX_SIDE
                && height <= MAX_SIDE
                && width <= MAX_PIXELS / height;
    }

    /**
     * Validates that {@code width} and {@code height} are positive and within Photonest's
     * 8192 px side and 40 MP limits, throwing a user-readable {@link PhotonestException} otherwise.
     */
    public static void validateDimensions(long width, long height) {
        if (width <= 0 || height <= 0) {
            throw new PhotonestException(
                    "Image dimensions must be positive (got " + width + "x" + height + ").");
        }
        if (width > MAX_SIDE || height > MAX_SIDE) {
            throw new PhotonestException(
                    "Image size " + width + "x" + height + " exceeds the maximum side of " + MAX_SIDE + " px.");
        }
        if (width > MAX_PIXELS / height) {
            throw new PhotonestException(
                    "Image size " + width + "x" + height + " exceeds the maximum of 40 megapixels.");
        }
    }
}
