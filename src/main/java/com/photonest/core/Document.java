package com.photonest.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Editable document model. Index 0 in {@link #layers()} is the bottom layer.
 * Mutations belong on the JavaFX Application Thread and must only happen inside {@code Edit} implementations.
 */
public final class Document {

    public enum ChangeKind {
        PIXELS,
        STRUCTURE,
        PROPERTIES,
        SELECTION
    }

    @FunctionalInterface
    public interface Listener {
        void documentChanged(Rect dirty, ChangeKind kind);
    }

    private int width;
    private int height;
    private final List<Layer> layers = new ArrayList<>();
    private final List<Guide> guides = new ArrayList<>();
    private UUID activeLayerId;
    private Selection selection;
    private long revision;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    public Document(int width, int height) {
        validateDimensions(width, height);
        this.width = width;
        this.height = height;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public Rect bounds() {
        return new Rect(0, 0, width, height);
    }

    /** Updates document dimensions without notifying listeners; call {@link #notifyChanged} after atomic edits. */
    public void setSize(int width, int height) {
        validateDimensions(width, height);
        this.width = width;
        this.height = height;
    }

    /** Unmodifiable view of layers from bottom (index 0) to top. */
    public List<Layer> layers() {
        return Collections.unmodifiableList(layers);
    }

    public int layerCount() {
        return layers.size();
    }

    public Layer layer(int index) {
        return layers.get(index);
    }

    public Optional<Layer> findLayer(UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        return findInList(layers, id);
    }

    /** Returns the enclosing {@link GroupLayer} for {@code id}, or empty if top-level or missing. */
    public Optional<GroupLayer> parentOf(UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        return findParentInList(layers, null, id);
    }

    public boolean containsLayer(UUID id) {
        return findLayer(id).isPresent();
    }

    /** Returns a flat list of every layer in tree traversal order (bottom to top). */
    public List<Layer> allLayersInTree() {
        List<Layer> all = new ArrayList<>(layers.size());
        collectLayers(layers, all);
        return Collections.unmodifiableList(all);
    }

    private static Optional<Layer> findInList(List<Layer> list, UUID id) {
        for (Layer layer : list) {
            if (layer.id().equals(id)) {
                return Optional.of(layer);
            }
            if (layer instanceof GroupLayer group) {
                Optional<Layer> found = group.findDescendant(id);
                if (found.isPresent()) {
                    return found;
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<GroupLayer> findParentInList(
            List<Layer> list, GroupLayer currentParent, UUID targetId) {
        for (Layer layer : list) {
            if (layer.id().equals(targetId)) {
                return Optional.ofNullable(currentParent);
            }
            if (layer instanceof GroupLayer group) {
                Optional<GroupLayer> nested = findParentInList(group.children(), group, targetId);
                if (nested.isPresent() || group.indexOfChild(targetId) >= 0) {
                    return nested.isPresent() ? nested : Optional.of(group);
                }
            }
        }
        return Optional.empty();
    }

    private static void collectLayers(List<Layer> list, List<Layer> out) {
        for (Layer layer : list) {
            out.add(layer);
            if (layer instanceof GroupLayer group) {
                collectLayers(group.children(), out);
            }
        }
    }

    public int indexOfLayer(UUID id) {
        if (id == null) {
            return -1;
        }
        for (int i = 0; i < layers.size(); i++) {
            if (layers.get(i).id().equals(id)) {
                return i;
            }
        }
        return -1;
    }

    public void addLayer(int index, Layer layer) {
        Objects.requireNonNull(layer, "layer");
        layers.add(index, layer);
    }

    public Layer removeLayer(int index) {
        return layers.remove(index);
    }

    public boolean removeLayer(UUID id) {
        int index = indexOfLayer(id);
        if (index < 0) {
            return false;
        }
        layers.remove(index);
        return true;
    }

    public void moveLayer(int fromIndex, int toIndex) {
        if (fromIndex < 0 || fromIndex >= layers.size() || toIndex < 0 || toIndex >= layers.size()) {
            throw new IndexOutOfBoundsException("Move indices out of range: " + fromIndex + " -> " + toIndex);
        }
        if (fromIndex == toIndex) {
            return;
        }
        Layer moved = layers.remove(fromIndex);
        layers.add(toIndex, moved);
    }

    public void setLayers(List<Layer> newLayers) {
        Objects.requireNonNull(newLayers, "newLayers");
        List<Layer> copy = new ArrayList<>(newLayers.size());
        for (Layer layer : newLayers) {
            copy.add(Objects.requireNonNull(layer, "layer"));
        }
        layers.clear();
        layers.addAll(copy);
    }

    public UUID activeLayerId() {
        return activeLayerId;
    }

    public void setActiveLayerId(UUID activeLayerId) {
        this.activeLayerId = activeLayerId;
    }

    public Optional<Layer> activeLayer() {
        return findLayer(activeLayerId);
    }

    /** Nullable selection. {@code null} means everything is selected; non-null empty means nothing selected. */
    public Selection selection() {
        return selection;
    }

    public void setSelection(Selection selection) {
        this.selection = selection;
    }

    /** Unmodifiable view of canvas guides on this document. */
    public List<Guide> guides() {
        return Collections.unmodifiableList(guides);
    }

    public void addGuide(Guide guide) {
        guides.add(Objects.requireNonNull(guide, "guide"));
        notifyChanged(bounds(), ChangeKind.PROPERTIES);
    }

    public boolean removeGuide(Guide guide) {
        if (guide != null && guides.remove(guide)) {
            notifyChanged(bounds(), ChangeKind.PROPERTIES);
            return true;
        }
        return false;
    }

    public void clearGuides() {
        if (!guides.isEmpty()) {
            guides.clear();
            notifyChanged(bounds(), ChangeKind.PROPERTIES);
        }
    }

    public void setGuides(List<Guide> newGuides) {
        Objects.requireNonNull(newGuides, "newGuides");
        List<Guide> copy = new ArrayList<>(newGuides.size());
        for (Guide guide : newGuides) {
            copy.add(Objects.requireNonNull(guide, "guide"));
        }
        guides.clear();
        guides.addAll(copy);
    }

    public long revision() {
        return revision;
    }

    public void addListener(Listener listener) {
        Objects.requireNonNull(listener, "listener");
        listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    /**
     * Reports a change to all listeners. {@code dirty} is the area where layer content changed
     * ({@code null} = everything) and may extend outside the document: content there can still cast
     * a shadow or glow inside. Listeners receive it widened by layer style effects and clipped to
     * the document.
     */
    public void notifyChanged(Rect dirty, ChangeKind kind) {
        Objects.requireNonNull(kind, "kind");
        revision++;
        Rect effectiveDirty = dirty == null
                ? bounds()
                : widenByStyles(layers, dirty, dirty).intersect(bounds());
        for (Listener listener : listeners) {
            listener.documentChanged(effectiveDirty, kind);
        }
    }

    private static Rect widenByStyles(List<Layer> layers, Rect changed, Rect accumulated) {
        Rect area = accumulated;
        for (Layer layer : layers) {
            if (layer instanceof GroupLayer group) {
                area = widenByStyles(group.children(), changed, area);
            } else if (layer.style().isActive()) {
                area = area.union(layer.style().affectedArea(changed));
            }
        }
        return area;
    }

    /** Creates an isolated deep copy of the document state for background saving or autosave. */
    public Document snapshot() {
        Document copy = new Document(width, height);
        for (Layer layer : layers) {
            copy.layers.add(layer.copy());
        }
        copy.activeLayerId = activeLayerId;
        copy.selection = selection;
        copy.guides.addAll(guides);
        copy.revision = revision;
        return copy;
    }

    private static void validateDimensions(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Document dimensions must be positive: " + width + "x" + height);
        }
        long pixels = (long) width * height;
        if (pixels > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Document size exceeds pixel limit: " + width + "x" + height);
        }
    }
}
