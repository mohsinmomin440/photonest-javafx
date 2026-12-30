package com.photonest.history;

import com.photonest.core.Document;

/**
 * Reversible command applied to a {@link Document}.
 */
public interface Edit {

    String label();

    /** Applies the change (also used for the first execution). */
    void redo(Document doc);

    /** Reverts the change back to the state immediately before {@link #redo(Document)}. */
    void undo(Document doc);

    /** Approximate memory footprint in bytes for undo budget eviction. */
    long memoryBytes();
}
