package com.photonest.ui.panel;

import com.photonest.core.AdjustmentLayer;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Layer;
import com.photonest.core.RasterLayer;
import com.photonest.core.TextLayer;
import com.photonest.session.DocumentSession;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;

/**
 * Context menu for {@link LayersPanel} exposing adjustment editing, mask lifecycle, grouping,
 * clipping, and layer structure actions based on the active layer type.
 */
final class LayerContextMenu {

    private LayerContextMenu() {}

    static ContextMenu build(LayersPanel panel) {
        MenuItem editAdjustment = new MenuItem("Edit Adjustment...");
        editAdjustment.setOnAction(e -> panel.editActiveAdjustment());

        MenuItem editText = new MenuItem("Edit Text...");
        editText.setOnAction(e -> panel.editActiveText());

        MenuItem layerStyle = new MenuItem("Layer Style...");
        layerStyle.setOnAction(e -> panel.editActiveLayerStyle());

        MenuItem duplicate = new MenuItem("Duplicate Layer");
        duplicate.setOnAction(e -> panel.duplicateActiveLayer());

        MenuItem rename = new MenuItem("Rename Layer");
        rename.setOnAction(e -> panel.beginRenameActiveLayer());

        MenuItem delete = new MenuItem("Delete Layer");
        delete.setOnAction(e -> panel.deleteActiveLayer());

        MenuItem addMask = new MenuItem("Add Layer Mask");
        addMask.setOnAction(e -> panel.attachMask());

        MenuItem toggleMask = new MenuItem("Disable Layer Mask");
        toggleMask.setOnAction(e -> panel.toggleMaskEnabled());

        MenuItem applyMask = new MenuItem("Apply Layer Mask");
        applyMask.setOnAction(e -> panel.applyMask());

        MenuItem deleteMask = new MenuItem("Delete Layer Mask");
        deleteMask.setOnAction(e -> panel.removeMask());

        MenuItem clipping = new MenuItem("Create Clipping Mask");
        clipping.setOnAction(e -> panel.toggleClippingMask());

        MenuItem group = new MenuItem("Group Layers");
        group.setOnAction(e -> panel.groupActiveLayer());

        MenuItem ungroup = new MenuItem("Ungroup Layers");
        ungroup.setOnAction(e -> panel.ungroupActiveLayer());

        MenuItem mergeDown = new MenuItem("Merge Down");
        mergeDown.setOnAction(e -> panel.mergeDownActiveLayer());

        ContextMenu menu = new ContextMenu(
                editAdjustment,
                editText,
                layerStyle,
                new SeparatorMenuItem(),
                duplicate,
                rename,
                delete,
                new SeparatorMenuItem(),
                addMask,
                toggleMask,
                applyMask,
                deleteMask,
                new SeparatorMenuItem(),
                clipping,
                group,
                ungroup,
                mergeDown);

        menu.setOnShowing(e -> {
            DocumentSession session = panel.currentSession();
            Document doc = session != null ? session.document() : null;
            Layer active = doc != null ? doc.activeLayer().orElse(null) : null;
            boolean hasActive = active != null;
            boolean locked = hasActive && active.locked();
            boolean hasMask = hasActive && active.mask() != null;

            editAdjustment.setVisible(active instanceof AdjustmentLayer);
            editAdjustment.setDisable(!(active instanceof AdjustmentLayer));

            editText.setVisible(active instanceof TextLayer);
            editText.setDisable(!(active instanceof TextLayer) || locked);

            layerStyle.setDisable(!(active instanceof RasterLayer || active instanceof TextLayer) || locked);

            duplicate.setDisable(!hasActive);
            rename.setDisable(!hasActive);
            delete.setDisable(!hasActive || locked);

            addMask.setDisable(!hasActive || hasMask || locked);
            toggleMask.setDisable(!hasMask || locked);
            toggleMask.setText(hasMask && !active.maskEnabled() ? "Enable Layer Mask" : "Disable Layer Mask");
            applyMask.setDisable(!(active instanceof RasterLayer) || !hasMask || locked);
            deleteMask.setDisable(!hasMask || locked);

            clipping.setDisable(!hasActive || locked);
            clipping.setText(hasActive && active.clipped() ? "Release Clipping Mask" : "Create Clipping Mask");

            group.setDisable(!hasActive);
            boolean canUngroup = hasActive
                    && (active instanceof GroupLayer || doc.parentOf(active.id()).isPresent());
            ungroup.setDisable(!canUngroup);

            mergeDown.setDisable(doc == null || LayersPanel.mergeDownBlockingReason(doc) != null);
        });

        return menu;
    }
}
