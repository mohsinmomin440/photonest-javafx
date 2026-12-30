package com.photonest.ui.panel;

import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Layer;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.Compositor;
import com.photonest.history.LayerPropertyEdit;
import com.photonest.history.LayerStructureEdit;
import com.photonest.history.MaskEdit;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import java.util.List;
import java.util.UUID;

/**
 * Undoable layer creation, duplication, deletion, reordering, grouping, clipping, mask,
 * merge-down, visibility, lock, and rename operations across root and group trees.
 */
final class LayerOperations {

    private LayerOperations() {}

    static List<Layer> siblingList(Document doc, GroupLayer parent) {
        return parent == null ? doc.layers() : parent.children();
    }

    static int indexInParent(Document doc, GroupLayer parent, UUID layerId) {
        if (layerId == null) {
            return -1;
        }
        List<Layer> siblings = siblingList(doc, parent);
        for (int i = 0; i < siblings.size(); i++) {
            if (siblings.get(i).id().equals(layerId)) {
                return i;
            }
        }
        return -1;
    }

    static boolean addNewLayer(EditorContext context, DocumentSession session) {
        if (session == null) {
            context.setStatusMessage("Open or create a document before adding a layer.");
            return false;
        }
        Document doc = session.document();
        Layer active = doc.activeLayer().orElse(null);
        GroupLayer parent = active != null ? doc.parentOf(active.id()).orElse(null) : null;
        int activeIdx = active != null ? indexInParent(doc, parent, active.id()) : -1;
        int insertIndex = activeIdx >= 0 ? activeIdx + 1 : siblingList(doc, parent).size();
        RasterLayer layer = new RasterLayer(nextLayerName(doc, "Layer "), new PixelImage(doc.width(), doc.height()));
        UUID parentId = parent != null ? parent.id() : null;
        session.history().execute(
                LayerStructureEdit.addLayerInParent(parentId, insertIndex, layer, doc.activeLayerId()));
        context.setStatusMessage("");
        return true;
    }

    static boolean addNewGroup(EditorContext context, DocumentSession session) {
        if (session == null) {
            context.setStatusMessage("Open or create a document before adding a group.");
            return false;
        }
        Document doc = session.document();
        Layer active = doc.activeLayer().orElse(null);
        GroupLayer parent = active != null ? doc.parentOf(active.id()).orElse(null) : null;
        int activeIdx = active != null ? indexInParent(doc, parent, active.id()) : -1;
        int insertIndex = activeIdx >= 0 ? activeIdx + 1 : siblingList(doc, parent).size();
        GroupLayer group = new GroupLayer(nextLayerName(doc, "Group "));
        UUID parentId = parent != null ? parent.id() : null;
        session.history().execute(
                LayerStructureEdit.addLayerInParent(parentId, insertIndex, group, doc.activeLayerId()));
        context.setStatusMessage("");
        return true;
    }

    static boolean groupActiveLayer(EditorContext context, DocumentSession session) {
        if (session == null) {
            return false;
        }
        Document doc = session.document();
        Layer active = doc.activeLayer().orElse(null);
        if (active == null) {
            context.setStatusMessage("Select a layer to group.");
            return false;
        }
        GroupLayer parent = doc.parentOf(active.id()).orElse(null);
        int activeIdx = indexInParent(doc, parent, active.id());
        if (activeIdx < 0) {
            return false;
        }
        GroupLayer shell = new GroupLayer(nextLayerName(doc, "Group "));
        UUID parentId = parent != null ? parent.id() : null;
        session.history().execute(
                LayerStructureEdit.groupLayerRange(parentId, activeIdx, activeIdx + 1, shell, active.id()));
        context.setStatusMessage("");
        return true;
    }

    static boolean ungroupActiveLayer(EditorContext context, DocumentSession session) {
        if (session == null) {
            return false;
        }
        Document doc = session.document();
        Layer active = doc.activeLayer().orElse(null);
        if (active == null) {
            context.setStatusMessage("Select a group to ungroup.");
            return false;
        }
        GroupLayer targetGroup = active instanceof GroupLayer g
                ? g
                : doc.parentOf(active.id()).orElse(null);
        if (targetGroup == null) {
            context.setStatusMessage("Select a group or a layer inside a group to ungroup.");
            return false;
        }
        if (targetGroup.locked()) {
            context.setStatusMessage("Cannot ungroup a locked group. Unlock it first.");
            return false;
        }
        GroupLayer grandParent = doc.parentOf(targetGroup.id()).orElse(null);
        int groupIdx = indexInParent(doc, grandParent, targetGroup.id());
        if (groupIdx < 0) {
            return false;
        }
        UUID grandParentId = grandParent != null ? grandParent.id() : null;
        session.history().execute(
                LayerStructureEdit.ungroupLayer(grandParentId, groupIdx, targetGroup, active.id()));
        context.setStatusMessage("");
        return true;
    }

    static boolean toggleClippingMask(EditorContext context, DocumentSession session) {
        if (session == null) {
            return false;
        }
        Document doc = session.document();
        Layer active = doc.activeLayer().orElse(null);
        if (active == null) {
            context.setStatusMessage("Select a layer first.");
            return false;
        }
        if (active.locked()) {
            context.setStatusMessage("Cannot change clipping on a locked layer. Unlock it first.");
            return false;
        }
        session.history().execute(LayerPropertyEdit.clipped(active.id(), active.clipped(), !active.clipped()));
        context.setStatusMessage("");
        return true;
    }

    static boolean toggleGroupExpanded(EditorContext context, DocumentSession session, GroupLayer group) {
        if (session == null || group == null) {
            return false;
        }
        session.history().execute(LayerPropertyEdit.expanded(group.id(), group.expanded(), !group.expanded()));
        context.setStatusMessage("");
        return true;
    }

    static boolean duplicateActiveLayer(EditorContext context, DocumentSession session) {
        if (session == null) {
            context.setStatusMessage("No document is open.");
            return false;
        }
        Document doc = session.document();
        Layer active = doc.activeLayer().orElse(null);
        if (active == null) {
            context.setStatusMessage("Select a layer to duplicate.");
            return false;
        }
        GroupLayer parent = doc.parentOf(active.id()).orElse(null);
        int activeIdx = indexInParent(doc, parent, active.id());
        Layer copy = active.copyWithNewId();
        copy.setName(active.name() + " copy");
        UUID parentId = parent != null ? parent.id() : null;
        session.history().execute(
                LayerStructureEdit.duplicateLayerInParent(parentId, activeIdx + 1, copy, active.id()));
        context.setStatusMessage("");
        return true;
    }

    static boolean moveActiveLayer(EditorContext context, DocumentSession session, int delta) {
        if (session == null) {
            return false;
        }
        Document doc = session.document();
        Layer active = doc.activeLayer().orElse(null);
        if (active == null) {
            return false;
        }
        GroupLayer parent = doc.parentOf(active.id()).orElse(null);
        int activeIdx = indexInParent(doc, parent, active.id());
        int targetIdx = activeIdx + delta;
        int count = siblingList(doc, parent).size();
        if (activeIdx < 0 || targetIdx < 0 || targetIdx >= count) {
            return false;
        }
        UUID parentId = parent != null ? parent.id() : null;
        session.history().execute(LayerStructureEdit.moveLayerInTree(parentId, activeIdx, parentId, targetIdx));
        context.setStatusMessage("");
        return true;
    }

    static boolean moveLayerInTree(
            EditorContext context,
            DocumentSession session,
            Layer source,
            GroupLayer targetParent,
            int targetIndex) {
        if (session == null || source == null) {
            return false;
        }
        if (source instanceof GroupLayer sourceGroup && targetParent != null
                && (sourceGroup.id().equals(targetParent.id()) || isDescendant(sourceGroup, targetParent.id()))) {
            context.setStatusMessage("Cannot move a group into itself or its own children.");
            return false;
        }
        Document doc = session.document();
        GroupLayer fromParent = doc.parentOf(source.id()).orElse(null);
        int fromIndex = indexInParent(doc, fromParent, source.id());
        if (fromIndex < 0) {
            return false;
        }
        UUID fromParentId = fromParent != null ? fromParent.id() : null;
        UUID toParentId = targetParent != null ? targetParent.id() : null;
        if (java.util.Objects.equals(fromParentId, toParentId) && fromIndex == targetIndex) {
            return false;
        }
        session.history().execute(
                LayerStructureEdit.moveLayerInTree(fromParentId, fromIndex, toParentId, targetIndex));
        context.setStatusMessage("");
        return true;
    }

    static boolean mergeDownActiveLayer(EditorContext context, DocumentSession session) {
        if (session == null) {
            context.setStatusMessage("No document is open.");
            return false;
        }
        Document doc = session.document();
        String reason = mergeDownBlockingReason(doc);
        if (reason != null) {
            context.setStatusMessage(reason);
            return false;
        }
        Layer active = doc.activeLayer().orElseThrow();
        GroupLayer parent = doc.parentOf(active.id()).orElse(null);
        List<Layer> siblings = siblingList(doc, parent);
        int activeIdx = indexInParent(doc, parent, active.id());
        RasterLayer lower = (RasterLayer) siblings.get(activeIdx - 1);
        RasterLayer upper = (RasterLayer) siblings.get(activeIdx);
        RasterLayer merged = Compositor.mergeDown(lower, upper);
        UUID parentId = parent != null ? parent.id() : null;
        session.history().execute(
                LayerStructureEdit.mergeDownInParent(parentId, activeIdx - 1, lower, upper, merged, upper.id()));
        context.setStatusMessage("");
        return true;
    }

    static boolean deleteActiveLayer(EditorContext context, DocumentSession session) {
        if (session == null) {
            context.setStatusMessage("No document is open.");
            return false;
        }
        Document doc = session.document();
        Layer active = doc.activeLayer().orElse(null);
        if (active == null) {
            context.setStatusMessage("Select a layer to delete.");
            return false;
        }
        if (active.locked()) {
            context.setStatusMessage("Cannot delete a locked layer. Unlock it first.");
            return false;
        }
        GroupLayer parent = doc.parentOf(active.id()).orElse(null);
        int activeIdx = indexInParent(doc, parent, active.id());
        UUID parentId = parent != null ? parent.id() : null;
        session.history().execute(
                LayerStructureEdit.removeLayerInParent(parentId, activeIdx, active, active.id()));
        context.setStatusMessage("");
        return true;
    }

    static boolean attachMask(EditorContext context, DocumentSession session) {
        if (session == null) {
            return false;
        }
        Document doc = session.document();
        Layer active = doc.activeLayer().orElse(null);
        if (active == null) {
            context.setStatusMessage("Select a layer first.");
            return false;
        }
        if (active.locked()) {
            context.setStatusMessage("Cannot add a mask to a locked layer. Unlock it first.");
            return false;
        }
        if (active.mask() != null) {
            context.setStatusMessage("Layer already has a mask.");
            return false;
        }
        Selection selection = doc.selection();
        Mask mask = (selection != null && !selection.isEmpty())
                ? selection.mask().copy()
                : Mask.filled(doc.width(), doc.height(), 255);
        session.history().execute(MaskEdit.attach(active.id(), null, active.maskEnabled(), mask));
        session.setEditingMask(true);
        context.setStatusMessage("");
        return true;
    }

    static boolean toggleMaskEnabled(EditorContext context, DocumentSession session) {
        if (session == null) {
            return false;
        }
        Layer active = session.document().activeLayer().orElse(null);
        if (active == null || active.mask() == null) {
            context.setStatusMessage("Active layer has no mask.");
            return false;
        }
        if (active.locked()) {
            context.setStatusMessage("Cannot modify mask on a locked layer. Unlock it first.");
            return false;
        }
        session.history().execute(MaskEdit.toggleEnabled(active.id(), active.maskEnabled(), !active.maskEnabled()));
        context.setStatusMessage("");
        return true;
    }

    static boolean removeMask(EditorContext context, DocumentSession session) {
        if (session == null) {
            return false;
        }
        Layer active = session.document().activeLayer().orElse(null);
        if (active == null || active.mask() == null) {
            context.setStatusMessage("Active layer has no mask.");
            return false;
        }
        if (active.locked()) {
            context.setStatusMessage("Cannot delete mask on a locked layer. Unlock it first.");
            return false;
        }
        session.history().execute(MaskEdit.remove(active.id(), active.mask(), active.maskEnabled()));
        session.setEditingMask(false);
        context.setStatusMessage("");
        return true;
    }

    static boolean applyMask(EditorContext context, DocumentSession session) {
        if (session == null) {
            return false;
        }
        Layer active = session.document().activeLayer().orElse(null);
        if (!(active instanceof RasterLayer raster) || active.mask() == null) {
            context.setStatusMessage("Select a raster layer with a mask to apply.");
            return false;
        }
        if (active.locked()) {
            context.setStatusMessage("Cannot apply mask on a locked layer. Unlock it first.");
            return false;
        }
        Mask mask = raster.mask();
        PixelImage before = raster.pixels();
        PixelImage after = before.copy();
        int w = after.width();
        int h = after.height();
        int ox = raster.offsetX();
        int oy = raster.offsetY();
        int mw = mask.width();
        int mh = mask.height();
        byte[] maskData = mask.data();
        int[] pixels = after.data();

        for (int py = 0; py < h; py++) {
            int docY = py + oy;
            int rowBase = py * w;
            boolean yInside = docY >= 0 && docY < mh;
            int maskRow = docY * mw;
            for (int px = 0; px < w; px++) {
                int argb = pixels[rowBase + px];
                int a = (argb >>> 24) & 0xFF;
                if (a == 0) {
                    continue;
                }
                int docX = px + ox;
                int cov = (yInside && docX >= 0 && docX < mw) ? (maskData[maskRow + docX] & 0xFF) : 0;
                int newA = (a * cov + 127) / 255;
                pixels[rowBase + px] = (newA << 24) | (argb & 0x00FFFFFF);
            }
        }
        session.history().execute(MaskEdit.applyToRaster(raster.id(), before, mask, raster.maskEnabled(), after));
        session.setEditingMask(false);
        context.setStatusMessage("");
        return true;
    }

    static boolean toggleVisibility(EditorContext context, DocumentSession session, Layer layer) {
        if (session == null || layer == null) {
            return false;
        }
        session.history().execute(LayerPropertyEdit.visibility(layer.id(), layer.visible(), !layer.visible()));
        context.setStatusMessage("");
        return true;
    }

    static boolean toggleLock(EditorContext context, DocumentSession session, Layer layer) {
        if (session == null || layer == null) {
            return false;
        }
        session.history().execute(LayerPropertyEdit.locked(layer.id(), layer.locked(), !layer.locked()));
        context.setStatusMessage("");
        return true;
    }

    static boolean renameLayer(EditorContext context, DocumentSession session, Layer layer, String newName) {
        if (session == null || layer == null) {
            return false;
        }
        String trimmed = newName == null ? "" : newName.trim();
        if (trimmed.isEmpty() || trimmed.equals(layer.name())) {
            return false;
        }
        session.history().execute(LayerPropertyEdit.rename(layer.id(), layer.name(), trimmed));
        context.setStatusMessage("");
        return true;
    }

    static String mergeDownBlockingReason(Document doc) {
        if (doc == null) {
            return "No document is open.";
        }
        Layer upperLayer = doc.activeLayer().orElse(null);
        if (upperLayer == null) {
            return "Cannot merge down: select a layer first.";
        }
        GroupLayer parent = doc.parentOf(upperLayer.id()).orElse(null);
        List<Layer> siblings = siblingList(doc, parent);
        int activeIdx = indexInParent(doc, parent, upperLayer.id());
        if (activeIdx < 1) {
            return "Cannot merge down: no layer below the active layer.";
        }
        Layer lowerLayer = siblings.get(activeIdx - 1);
        if (!(lowerLayer instanceof RasterLayer lower) || !(upperLayer instanceof RasterLayer upper)) {
            return "Cannot merge down: both layers must be raster layers.";
        }
        if (upperLayer.locked() || lowerLayer.locked()) {
            return "Cannot merge down: unlock both layers first.";
        }
        if (!lowerLayer.visible()) {
            return "Cannot merge down: target layer below is hidden.";
        }
        if ((lower.blendMode() != BlendMode.NORMAL || upper.blendMode() != BlendMode.NORMAL)
                && hasVisibleLayerBelow(siblings, activeIdx - 1)
                && Compositor.hasVisibleContribution(upper)
                && Compositor.hasVisibleContribution(lower)) {
            if (lower.blendMode() != BlendMode.NORMAL) {
                return "Cannot merge down onto a non-Normal blended layer when layers exist below.";
            }
            if (upper.blendMode() != BlendMode.NORMAL && !lowerIsFullyOpaqueOverUpper(doc, lower, upper)) {
                return "Cannot merge down a non-Normal layer over a semi-transparent layer when layers exist below.";
            }
        }
        return null;
    }

    private static boolean hasVisibleLayerBelow(List<Layer> siblings, int lowerIndex) {
        for (int i = 0; i < lowerIndex; i++) {
            Layer layer = siblings.get(i);
            if (layer.visible() && layer.opacity() > 0.0) {
                return true;
            }
        }
        return false;
    }

    private static boolean lowerIsFullyOpaqueOverUpper(Document doc, RasterLayer lower, RasterLayer upper) {
        if (lower.opacity() < 1.0) {
            return false;
        }
        Rect region = upper.bounds().intersect(doc.bounds());
        if (region.isEmpty()) {
            return true;
        }
        if (!lower.bounds().intersect(region).equals(region)) {
            return false;
        }
        int[] lowerPixels = lower.pixels().data();
        int lw = lower.pixels().width();
        int lox = lower.offsetX();
        int loy = lower.offsetY();
        int[] upperPixels = upper.pixels().data();
        int uw = upper.pixels().width();
        int uox = upper.offsetX();
        int uoy = upper.offsetY();
        Mask lowerMask = lower.maskEnabled() ? lower.mask() : null;
        byte[] maskData = lowerMask != null ? lowerMask.data() : null;
        int mw = lowerMask != null ? lowerMask.width() : 0;

        for (int y = region.y(); y < region.bottom(); y++) {
            int lRow = (y - loy) * lw;
            int uRow = (y - uoy) * uw;
            int mRow = y * mw;
            for (int x = region.x(); x < region.right(); x++) {
                if ((upperPixels[uRow + (x - uox)] >>> 24) == 0) {
                    continue;
                }
                if ((lowerPixels[lRow + (x - lox)] >>> 24) != 255) {
                    return false;
                }
                if (maskData != null && (maskData[mRow + x] & 0xFF) != 255) {
                    return false;
                }
            }
        }
        return true;
    }

    static String nextLayerName(Document doc, String prefix) {
        int candidate = doc.allLayersInTree().size() + 1;
        while (hasLayerNamed(doc.allLayersInTree(), prefix + candidate)) {
            candidate++;
        }
        return prefix + candidate;
    }

    private static boolean isDescendant(GroupLayer ancestor, UUID candidateId) {
        for (Layer child : ancestor.children()) {
            if (child.id().equals(candidateId)) {
                return true;
            }
            if (child instanceof GroupLayer nested && isDescendant(nested, candidateId)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasLayerNamed(List<Layer> layers, String name) {
        for (Layer layer : layers) {
            if (layer.name().equals(name)) {
                return true;
            }
        }
        return false;
    }
}
