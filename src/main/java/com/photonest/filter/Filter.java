package com.photonest.filter;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;

/**
 * Image filter or colour adjustment algorithm.
 * Implementations must never modify {@code src}, must return an image of identical dimensions,
 * and must check {@code token} between rows.
 */
public interface Filter<P> {

    String id();

    String displayName();

    P defaults();

    PixelImage apply(PixelImage src, P params, CancelToken token);
}
