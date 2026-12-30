package com.photonest.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Composite group layer (PRD {@code L07}) containing child layers ordered bottom (index {@code 0})
 * to top. Group visibility, opacity, blend mode, and optional mask apply to its children as a unit.
 */
public final class GroupLayer extends Layer {

    private final List<Layer> children = new ArrayList<>();
    private boolean expanded;

    public GroupLayer(String name) {
        this(name, List.of());
    }

    public GroupLayer(String name, List<Layer> children) {
        this(
                UUID.randomUUID(),
                name,
                true,
                false,
                1.0,
                BlendMode.NORMAL,
                false,
                null,
                true,
                children,
                true);
    }

    public GroupLayer(
            UUID id,
            String name,
            boolean visible,
            boolean locked,
            double opacity,
            BlendMode blendMode,
            boolean clipped,
            Mask mask,
            boolean maskEnabled,
            List<Layer> children,
            boolean expanded) {
        super(id, name, visible, locked, opacity, blendMode, clipped, mask, maskEnabled);
        this.expanded = expanded;
        setChildren(children);
    }

    public List<Layer> children() {
        return Collections.unmodifiableList(children);
    }

    public int childCount() {
        return children.size();
    }

    public Layer child(int index) {
        return children.get(index);
    }

    public boolean expanded() {
        return expanded;
    }

    public void setExpanded(boolean expanded) {
        this.expanded = expanded;
    }

    public void addChild(int index, Layer child) {
        Objects.requireNonNull(child, "child");
        if (wouldCreateCycle(child)) {
            throw new IllegalArgumentException("Cannot add a group inside itself or its descendants");
        }
        children.add(index, child);
    }

    public Layer removeChild(int index) {
        return children.remove(index);
    }

    public boolean removeChild(UUID childId) {
        int idx = indexOfChild(childId);
        if (idx < 0) {
            return false;
        }
        children.remove(idx);
        return true;
    }

    public void moveChild(int fromIndex, int toIndex) {
        if (fromIndex < 0 || fromIndex >= children.size() || toIndex < 0 || toIndex >= children.size()) {
            throw new IndexOutOfBoundsException("Group move indices out of range: " + fromIndex + " -> " + toIndex);
        }
        if (fromIndex == toIndex) {
            return;
        }
        Layer moved = children.remove(fromIndex);
        children.add(toIndex, moved);
    }

    public void setChildren(List<Layer> newChildren) {
        Objects.requireNonNull(newChildren, "newChildren");
        List<Layer> validated = new ArrayList<>(newChildren.size());
        for (Layer child : newChildren) {
            Objects.requireNonNull(child, "child");
            if (wouldCreateCycle(child)) {
                throw new IllegalArgumentException("Cannot add a group inside itself or its descendants");
            }
            validated.add(child);
        }
        children.clear();
        children.addAll(validated);
    }

    public int indexOfChild(UUID id) {
        if (id == null) {
            return -1;
        }
        for (int i = 0; i < children.size(); i++) {
            if (children.get(i).id().equals(id)) {
                return i;
            }
        }
        return -1;
    }

    /** Searches direct children and nested groups for {@code id}. */
    public Optional<Layer> findDescendant(UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        for (Layer child : children) {
            if (child.id().equals(id)) {
                return Optional.of(child);
            }
            if (child instanceof GroupLayer nested) {
                Optional<Layer> found = nested.findDescendant(id);
                if (found.isPresent()) {
                    return found;
                }
            }
        }
        return Optional.empty();
    }

    @Override
    public GroupLayer copy() {
        List<Layer> copiedChildren = new ArrayList<>(children.size());
        for (Layer child : children) {
            copiedChildren.add(child.copy());
        }
        Mask maskCopy = mask() == null ? null : mask().copy();
        return new GroupLayer(
                id(),
                name(),
                visible(),
                locked(),
                opacity(),
                blendMode(),
                clipped(),
                maskCopy,
                maskEnabled(),
                copiedChildren,
                expanded);
    }

    @Override
    public GroupLayer copyWithNewId() {
        List<Layer> copiedChildren = new ArrayList<>(children.size());
        for (Layer child : children) {
            copiedChildren.add(child.copyWithNewId());
        }
        Mask maskCopy = mask() == null ? null : mask().copy();
        return new GroupLayer(
                UUID.randomUUID(),
                name(),
                visible(),
                locked(),
                opacity(),
                blendMode(),
                clipped(),
                maskCopy,
                maskEnabled(),
                copiedChildren,
                expanded);
    }

    private boolean wouldCreateCycle(Layer candidate) {
        if (candidate == this || candidate.id().equals(id())) {
            return true;
        }
        if (candidate instanceof GroupLayer candidateGroup) {
            return candidateGroup.findDescendant(id()).isPresent();
        }
        return false;
    }
}
