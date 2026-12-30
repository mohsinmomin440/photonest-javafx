package com.photonest.tool;

import com.photonest.core.Document;
import com.photonest.core.TextSpec;
import com.photonest.engine.Compositor;
import com.photonest.history.History;
import java.util.Optional;

/**
 * Services exposed by the editor to active tools without leaking JavaFX dependencies.
 */
public interface ToolContext {

    Document document();

    History history();

    ToolOptions options();

    Compositor compositor();

    int foregroundArgb();

    int backgroundArgb();

    void setForegroundArgb(int argb);

    void setBackgroundArgb(int argb);

    void reportStatus(String message);

    /**
     * Current viewport zoom factor ({@code 1.0} = 100%), used to scale handle offsets and hit radii
     * consistently in screen pixels.
     */
    default double zoom() {
        return 1.0;
    }

    /** Returns {@code true} when painting/bucket tools target the active layer's mask. */
    default boolean editingLayerMask() {
        return false;
    }

    /**
     * Prompts the user (in UI) or test stub to author/edit a {@link TextSpec}.
     * Returns empty when cancelled or non-interactive.
     */
    default Optional<TextSpec> promptText(TextSpec initial) {
        return Optional.empty();
    }
}
