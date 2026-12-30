package com.photonest.core;

/**
 * Per-pixel colour adjustment depending only on a pixel's own colour.
 * Alpha must remain unchanged.
 */
public interface Adjustment {

    String id();

    int applyPixel(int argb);
}
