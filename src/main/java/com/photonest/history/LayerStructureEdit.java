package com.photonest.history;

import com.photonest.core.AdjustmentLayer;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Layer;
import com.photonest.core.Mask;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.TextLayer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Reversible {@link Edit} for document layer-tree mutations: adding, removing, duplicating,
 * reordering, grouping, ungrouping, and merging down layers at both root and group levels.
 */
public final class LayerStructureEdit implements Edit {

    private enum Kind {
        ADD,
        REMOVE,
        DUPLICATE,
        MOVE,
        MERGE_DOWN,
        GROUP,
        UNGROUP
    }

    private final Kind kind;
    private final String label;
    private final UUID parentGroupId;
    private final int index;
    private final UUID targetGroupId;
    private final int targetIndex;
    private final Layer layer;
    private final RasterLayer upperBefore;
    private final RasterLayer mergedLayer;
    private final GroupLayer groupLayer;
    private final int ungroupChildCount;
    private final int[] childIndices;
    private final UUID previousActiveId;
    private final long memoryBytes;

    private LayerStructureEdit(
            Kind kind,
            String label,
            UUID parentGroupId,
            int index,
            UUID targetGroupId,
            int targetIndex,
            Layer layer,
            RasterLayer upperBefore,
            RasterLayer mergedLayer,
            GroupLayer groupLayer,
            int ungroupChildCount,
            int[] childIndices,
            UUID previousActiveId,
            long memoryBytes) {
        this.kind = kind;
        this.label = label;
        this.parentGroupId = parentGroupId;
        this.index = index;
        this.targetGroupId = targetGroupId;
        this.targetIndex = targetIndex;
        this.layer = layer;
        this.upperBefore = upperBefore;
        this.mergedLayer = mergedLayer;
        this.groupLayer = groupLayer;
        this.ungroupChildCount = ungroupChildCount;
        this.childIndices = childIndices;
        this.previousActiveId = previousActiveId;
        this.memoryBytes = memoryBytes;
    }

    public static LayerStructureEdit addLayer(int index, Layer layer, UUID previousActiveId) {
        return addLayerInParent(null, index, layer, previousActiveId);
    }

    public static LayerStructureEdit addLayerInParent(
            UUID parentGroupId, int index, Layer layer, UUID previousActiveId) {
        validateIndex(index, "index");
        Objects.requireNonNull(layer, "layer");
        long bytes = 64L + layerMemoryBytes(layer);
        return new LayerStructureEdit(
                Kind.ADD,
                layer instanceof GroupLayer ? "New Group" : (layer instanceof AdjustmentLayer ? "New Adjustment Layer" : "Add Layer"),
                parentGroupId,
                index,
                parentGroupId,
                -1,
                layer,
                null,
                null,
                null,
                0,
                null,
                previousActiveId,
                bytes);
    }

    public static LayerStructureEdit removeLayer(
            int index, Layer removedLayer, UUID previousActiveId) {
        return removeLayerInParent(null, index, removedLayer, previousActiveId);
    }

    public static LayerStructureEdit removeLayerInParent(
            UUID parentGroupId, int index, Layer removedLayer, UUID previousActiveId) {
        validateIndex(index, "index");
        Objects.requireNonNull(removedLayer, "removedLayer");
        long bytes = 64L + layerMemoryBytes(removedLayer);
        return new LayerStructureEdit(
                Kind.REMOVE,
                "Delete Layer",
                parentGroupId,
                index,
                parentGroupId,
                -1,
                removedLayer,
                null,
                null,
                null,
                0,
                null,
                previousActiveId,
                bytes);
    }

    public static LayerStructureEdit duplicateLayer(
            int insertIndex, Layer duplicatedLayer, UUID previousActiveId) {
        return duplicateLayerInParent(null, insertIndex, duplicatedLayer, previousActiveId);
    }

    public static LayerStructureEdit duplicateLayerInParent(
            UUID parentGroupId, int insertIndex, Layer duplicatedLayer, UUID previousActiveId) {
        validateIndex(insertIndex, "insertIndex");
        Objects.requireNonNull(duplicatedLayer, "duplicatedLayer");
        long bytes = 64L + layerMemoryBytes(duplicatedLayer);
        return new LayerStructureEdit(
                Kind.DUPLICATE,
                "Duplicate Layer",
                parentGroupId,
                insertIndex,
                parentGroupId,
                -1,
                duplicatedLayer,
                null,
                null,
                null,
                0,
                null,
                previousActiveId,
                bytes);
    }

    public static LayerStructureEdit moveLayer(int fromIndex, int toIndex) {
        return moveLayerInTree(null, fromIndex, null, toIndex);
    }

    public static LayerStructureEdit moveLayerInTree(
            UUID fromGroupId, int fromIndex, UUID toGroupId, int toIndex) {
        validateIndex(fromIndex, "fromIndex");
        validateIndex(toIndex, "toIndex");
        return new LayerStructureEdit(
                Kind.MOVE,
                "Reorder Layer",
                fromGroupId,
                fromIndex,
                toGroupId,
                toIndex,
                null,
                null,
                null,
                null,
                0,
                null,
                null,
                64L);
    }

    public static LayerStructureEdit mergeDown(
            int lowerIndex,
            RasterLayer lowerBefore,
            RasterLayer upperBefore,
            RasterLayer mergedLayer,
            UUID previousActiveId) {
        return mergeDownInParent(null, lowerIndex, lowerBefore, upperBefore, mergedLayer, previousActiveId);
    }

    public static LayerStructureEdit mergeDownInParent(
            UUID parentGroupId,
            int lowerIndex,
            RasterLayer lowerBefore,
            RasterLayer upperBefore,
            RasterLayer mergedLayer,
            UUID previousActiveId) {
        validateIndex(lowerIndex, "lowerIndex");
        Objects.requireNonNull(lowerBefore, "lowerBefore");
        Objects.requireNonNull(upperBefore, "upperBefore");
        Objects.requireNonNull(mergedLayer, "mergedLayer");
        long bytes = 64L
                + layerMemoryBytes(lowerBefore)
                + layerMemoryBytes(upperBefore)
                + layerMemoryBytes(mergedLayer);
        return new LayerStructureEdit(
                Kind.MERGE_DOWN,
                "Merge Down",
                parentGroupId,
                lowerIndex,
                parentGroupId,
                -1,
                lowerBefore,
                upperBefore,
                mergedLayer,
                null,
                0,
                null,
                previousActiveId,
                bytes);
    }

    public static LayerStructureEdit groupLayerRange(
            UUID parentGroupId,
            int startIndex,
            int endExclusive,
            GroupLayer emptyGroupShell,
            UUID previousActiveId) {
        validateIndex(startIndex, "startIndex");
        if (endExclusive <= startIndex) {
            throw new IllegalArgumentException("Group range must contain at least one layer");
        }
        Objects.requireNonNull(emptyGroupShell, "emptyGroupShell");
        int[] indices = new int[endExclusive - startIndex];
        for (int i = 0; i < indices.length; i++) {
            indices[i] = startIndex + i;
        }
        return new LayerStructureEdit(
                Kind.GROUP,
                "Group Layers",
                parentGroupId,
                startIndex,
                parentGroupId,
                -1,
                null,
                null,
                null,
                emptyGroupShell,
                0,
                indices,
                previousActiveId,
                128L);
    }

    public static LayerStructureEdit ungroupLayer(
            UUID parentGroupId, int groupIndex, GroupLayer group, UUID previousActiveId) {
        validateIndex(groupIndex, "groupIndex");
        Objects.requireNonNull(group, "group");
        return new LayerStructureEdit(
                Kind.UNGROUP,
                "Ungroup Layers",
                parentGroupId,
                groupIndex,
                parentGroupId,
                -1,
                null,
                null,
                null,
                group,
                group.childCount(),
                null,
                previousActiveId,
                128L);
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public void redo(Document doc) {
        Objects.requireNonNull(doc, "doc");
        switch (kind) {
            case ADD, DUPLICATE -> {
                insertIntoParent(doc, parentGroupId, index, layer);
                doc.setActiveLayerId(layer.id());
                doc.notifyChanged(layerBoundsInDoc(layer, doc), Document.ChangeKind.STRUCTURE);
            }
            case REMOVE -> {
                Layer removed = removeFromParent(doc, parentGroupId, index, layer.id());
                List<Layer> siblings = childrenOf(doc, parentGroupId);
                if (siblings.isEmpty()) {
                    if (parentGroupId != null) {
                        doc.setActiveLayerId(parentGroupId);
                    } else {
                        doc.setActiveLayerId(null);
                    }
                } else {
                    UUID active = doc.activeLayerId();
                    if (active == null
                            || active.equals(removed.id())
                            || doc.findLayer(active).isEmpty()) {
                        int adjacent = Math.min(index, siblings.size() - 1);
                        doc.setActiveLayerId(siblings.get(adjacent).id());
                    }
                }
                doc.notifyChanged(layerBoundsInDoc(removed, doc), Document.ChangeKind.STRUCTURE);
            }
            case MOVE -> {
                if (Objects.equals(parentGroupId, targetGroupId)) {
                    Layer moved = childrenOf(doc, parentGroupId).get(index);
                    moveInParent(doc, parentGroupId, index, targetIndex);
                    doc.notifyChanged(layerBoundsInDoc(moved, doc), Document.ChangeKind.STRUCTURE);
                } else {
                    Layer moved = removeFromParent(doc, parentGroupId, index, null);
                    insertIntoParent(doc, targetGroupId, targetIndex, moved);
                    doc.notifyChanged(layerBoundsInDoc(moved, doc), Document.ChangeKind.STRUCTURE);
                }
            }
            case MERGE_DOWN -> {
                List<Layer> siblings = childrenOf(doc, parentGroupId);
                if (index + 1 >= siblings.size()
                        || !siblings.get(index).id().equals(layer.id())
                        || !siblings.get(index + 1).id().equals(upperBefore.id())) {
                    throw new IllegalStateException(
                            "Layers to merge not found at indices " + index + ".." + (index + 1));
                }
                removeFromParent(doc, parentGroupId, index + 1, upperBefore.id());
                removeFromParent(doc, parentGroupId, index, layer.id());
                insertIntoParent(doc, parentGroupId, index, mergedLayer);
                doc.setActiveLayerId(mergedLayer.id());
                doc.notifyChanged(mergeDirtyRect(doc), Document.ChangeKind.STRUCTURE);
            }
            case GROUP -> {
                List<Layer> captured = new ArrayList<>(childIndices.length);
                for (int i = 0; i < childIndices.length; i++) {
                    captured.add(removeFromParent(doc, parentGroupId, index, null));
                }
                groupLayer.setChildren(captured);
                insertIntoParent(doc, parentGroupId, index, groupLayer);
                doc.setActiveLayerId(groupLayer.id());
                doc.notifyChanged(layerBoundsInDoc(groupLayer, doc), Document.ChangeKind.STRUCTURE);
            }
            case UNGROUP -> {
                GroupLayer targetGroup = (GroupLayer) removeFromParent(doc, parentGroupId, index, groupLayer.id());
                List<Layer> members = List.copyOf(targetGroup.children());
                targetGroup.setChildren(List.of());
                for (int i = 0; i < members.size(); i++) {
                    insertIntoParent(doc, parentGroupId, index + i, members.get(i));
                }
                if (!members.isEmpty()) {
                    doc.setActiveLayerId(members.get(members.size() - 1).id());
                } else {
                    doc.setActiveLayerId(previousActiveId);
                }
                doc.notifyChanged(doc.bounds(), Document.ChangeKind.STRUCTURE);
            }
        }
    }

    @Override
    public void undo(Document doc) {
        Objects.requireNonNull(doc, "doc");
        switch (kind) {
            case ADD, DUPLICATE -> {
                removeFromParent(doc, parentGroupId, index, layer.id());
                doc.setActiveLayerId(previousActiveId);
                doc.notifyChanged(layerBoundsInDoc(layer, doc), Document.ChangeKind.STRUCTURE);
            }
            case REMOVE -> {
                insertIntoParent(doc, parentGroupId, index, layer);
                doc.setActiveLayerId(previousActiveId);
                doc.notifyChanged(layerBoundsInDoc(layer, doc), Document.ChangeKind.STRUCTURE);
            }
            case MOVE -> {
                if (Objects.equals(parentGroupId, targetGroupId)) {
                    Layer moved = childrenOf(doc, parentGroupId).get(targetIndex);
                    moveInParent(doc, parentGroupId, targetIndex, index);
                    doc.notifyChanged(layerBoundsInDoc(moved, doc), Document.ChangeKind.STRUCTURE);
                } else {
                    Layer moved = removeFromParent(doc, targetGroupId, targetIndex, null);
                    insertIntoParent(doc, parentGroupId, index, moved);
                    doc.notifyChanged(layerBoundsInDoc(moved, doc), Document.ChangeKind.STRUCTURE);
                }
            }
            case MERGE_DOWN -> {
                removeFromParent(doc, parentGroupId, index, mergedLayer.id());
                insertIntoParent(doc, parentGroupId, index, layer);
                insertIntoParent(doc, parentGroupId, index + 1, upperBefore);
                doc.setActiveLayerId(previousActiveId);
                doc.notifyChanged(mergeDirtyRect(doc), Document.ChangeKind.STRUCTURE);
            }
            case GROUP -> {
                removeFromParent(doc, parentGroupId, index, groupLayer.id());
                List<Layer> members = List.copyOf(groupLayer.children());
                groupLayer.setChildren(List.of());
                for (int i = 0; i < members.size(); i++) {
                    insertIntoParent(doc, parentGroupId, index + i, members.get(i));
                }
                doc.setActiveLayerId(previousActiveId);
                doc.notifyChanged(doc.bounds(), Document.ChangeKind.STRUCTURE);
            }
            case UNGROUP -> {
                List<Layer> siblings = childrenOf(doc, parentGroupId);
                int remaining = siblings.size() - index;
                if (remaining < ungroupChildCount) {
                    throw new IllegalStateException("Expected " + ungroupChildCount + " ungrouped children");
                }
                List<Layer> gathered = new ArrayList<>(ungroupChildCount);
                for (int i = 0; i < ungroupChildCount; i++) {
                    gathered.add(removeFromParent(doc, parentGroupId, index, null));
                }
                groupLayer.setChildren(gathered);
                insertIntoParent(doc, parentGroupId, index, groupLayer);
                doc.setActiveLayerId(previousActiveId);
                doc.notifyChanged(doc.bounds(), Document.ChangeKind.STRUCTURE);
            }
        }
    }

    @Override
    public long memoryBytes() {
        return memoryBytes;
    }

    private Rect mergeDirtyRect(Document doc) {
        RasterLayer lowerBefore = (RasterLayer) layer;
        return layerBoundsInDoc(lowerBefore, doc)
                .union(layerBoundsInDoc(upperBefore, doc))
                .union(mergedLayer.bounds());
    }

    private static List<Layer> childrenOf(Document doc, UUID parentGroupId) {
        if (parentGroupId == null) {
            return doc.layers();
        }
        return doc.findLayer(parentGroupId)
                .filter(GroupLayer.class::isInstance)
                .map(GroupLayer.class::cast)
                .orElseThrow(() -> new IllegalStateException("Group not found: " + parentGroupId))
                .children();
    }

    private static void insertIntoParent(Document doc, UUID parentGroupId, int idx, Layer target) {
        if (parentGroupId == null) {
            doc.addLayer(idx, target);
            return;
        }
        GroupLayer parent = doc.findLayer(parentGroupId)
                .filter(GroupLayer.class::isInstance)
                .map(GroupLayer.class::cast)
                .orElseThrow(() -> new IllegalStateException("Group not found: " + parentGroupId));
        parent.addChild(idx, target);
    }

    private static Layer removeFromParent(Document doc, UUID parentGroupId, int idx, UUID expectedId) {
        if (parentGroupId == null) {
            if (idx >= doc.layerCount()) {
                throw new IllegalStateException("Layer index out of bounds: " + idx);
            }
            Layer existing = doc.layer(idx);
            if (expectedId != null && !existing.id().equals(expectedId)) {
                throw new IllegalStateException("Expected layer " + expectedId + " at index " + idx);
            }
            return doc.removeLayer(idx);
        }
        GroupLayer parent = doc.findLayer(parentGroupId)
                .filter(GroupLayer.class::isInstance)
                .map(GroupLayer.class::cast)
                .orElseThrow(() -> new IllegalStateException("Group not found: " + parentGroupId));
        if (idx >= parent.childCount()) {
            throw new IllegalStateException("Child index out of bounds: " + idx);
        }
        Layer existing = parent.child(idx);
        if (expectedId != null && !existing.id().equals(expectedId)) {
            throw new IllegalStateException("Expected layer " + expectedId + " at child index " + idx);
        }
        return parent.removeChild(idx);
    }

    private static void moveInParent(Document doc, UUID parentGroupId, int fromIdx, int toIdx) {
        if (parentGroupId == null) {
            doc.moveLayer(fromIdx, toIdx);
            return;
        }
        GroupLayer parent = doc.findLayer(parentGroupId)
                .filter(GroupLayer.class::isInstance)
                .map(GroupLayer.class::cast)
                .orElseThrow(() -> new IllegalStateException("Group not found: " + parentGroupId));
        parent.moveChild(fromIdx, toIdx);
    }

    /**
     * Area a layer draws to, including its style effects. The style is applied here because a
     * removed layer is no longer in the document when the change is reported.
     */
    private static Rect layerBoundsInDoc(Layer target, Document doc) {
        return switch (target) {
            case RasterLayer raster -> raster.style().affectedArea(raster.bounds());
            case TextLayer textLayer -> textLayer.style().affectedArea(textLayer.bounds());
            case AdjustmentLayer adj -> doc.bounds();
            case GroupLayer group -> {
                Rect acc = Rect.EMPTY;
                for (Layer child : group.children()) {
                    Rect cb = layerBoundsInDoc(child, doc);
                    acc = acc.isEmpty() ? cb : (cb.isEmpty() ? acc : acc.union(cb));
                }
                yield acc.isEmpty() ? doc.bounds() : acc;
            }
        };
    }

    private static long layerMemoryBytes(Layer target) {
        long bytes = 64L;
        switch (target) {
            case RasterLayer raster ->
                    bytes += (long) raster.pixels().width() * raster.pixels().height() * 4L;
            case TextLayer textLayer ->
                    bytes += (long) textLayer.cachedRaster().width() * textLayer.cachedRaster().height() * 4L;
            case AdjustmentLayer adj -> bytes += 128L;
            case GroupLayer group -> {
                for (Layer child : group.children()) {
                    bytes += layerMemoryBytes(child);
                }
            }
        }
        Mask mask = target.mask();
        if (mask != null) {
            bytes += (long) mask.width() * mask.height();
        }
        return bytes;
    }

    private static void validateIndex(int index, String name) {
        if (index < 0) {
            throw new IllegalArgumentException(name + " must be >= 0: " + index);
        }
    }
}
