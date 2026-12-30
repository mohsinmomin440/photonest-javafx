package com.photonest.ui.panel;

import com.photonest.core.AdjustmentLayer;
import com.photonest.core.GroupLayer;
import com.photonest.core.Layer;
import com.photonest.core.Mask;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.TextLayer;
import com.photonest.ui.Icons;
import java.util.Objects;
import java.util.UUID;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.DataFormat;
import javafx.scene.input.Dragboard;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

/**
 * List row cell for {@link LayersPanel} showing tree indentation, clipping indicator, group expand
 * toggle, visibility toggle, 32x32 layer thumbnail, optional 24x24 mask thumbnail, inline rename,
 * lock toggle, and drag-and-drop reordering.
 */
final class LayerListCell extends ListCell<Layer> {

    static final int THUMB_SIZE = 32;
    static final int MASK_THUMB_SIZE = 24;
    private static final int THUMB_CHECKER_LIGHT = 0xFFD4D4D4;
    private static final int THUMB_CHECKER_DARK = 0xFFA6A6A6;
    private static final int THUMB_OUTER_BG = 0xFF2B2B2B;

    interface Host {
        DataFormat dragFormat();

        LayersPanel.VisibleLayerRow rowInfo(Layer layer);

        boolean isActiveLayer(Layer layer);

        boolean isEditingMask();

        WritableImage thumbnailFor(Layer layer);

        WritableImage maskThumbnailFor(Layer layer);

        void onToggleVisibility(Layer layer);

        void onToggleLock(Layer layer);

        void onToggleExpand(GroupLayer group);

        void onSelectTarget(Layer layer, boolean editingMask);

        void onEditAdjustment(AdjustmentLayer adjustmentLayer);

        void onEditText(TextLayer textLayer);

        void onRename(Layer layer, String newName);

        void onReorder(int fromVisual, int toVisual);

        boolean consumePendingRename(UUID layerId);

        void focusList();
    }

    private final Host host;
    private final HBox row = new HBox(6);
    private final Region indentSpacer = new Region();
    private final Label clipIndicator = new Label("↳");
    private final Button expandButton = new Button();
    private final Button visibilityButton = new Button();
    private final ImageView thumbnailView = new ImageView();
    private final StackPane typeIconSlot = new StackPane();
    private final StackPane thumbnailFrame = new StackPane(thumbnailView, typeIconSlot);
    private final ImageView maskThumbView = new ImageView();
    private final StackPane maskThumbFrame = new StackPane(maskThumbView);
    private final Label nameLabel = new Label();
    private final TextField renameField = new TextField();
    private final StackPane nameBox = new StackPane(nameLabel, renameField);
    private final Button lockButton = new Button();

    private boolean editingName;
    private boolean committingRename;

    LayerListCell(Host host) {
        this.host = Objects.requireNonNull(host, "host");
        getStyleClass().add("layer-cell");
        row.getStyleClass().add("layer-row");
        row.setAlignment(Pos.CENTER_LEFT);

        clipIndicator.getStyleClass().add("layer-clip-indicator");
        clipIndicator.setTooltip(new Tooltip("Clipped to layer below"));

        expandButton.getStyleClass().add("layer-group-toggle");
        expandButton.setFocusTraversable(false);
        expandButton.setOnAction(e -> {
            if (getItem() instanceof GroupLayer group) {
                host.onToggleExpand(group);
            }
        });

        visibilityButton.getStyleClass().add("layer-row-icon-button");
        visibilityButton.setFocusTraversable(false);
        visibilityButton.setOnAction(e -> {
            Layer item = getItem();
            if (item != null) {
                host.onToggleVisibility(item);
            }
        });

        thumbnailView.setFitWidth(THUMB_SIZE);
        thumbnailView.setFitHeight(THUMB_SIZE);
        thumbnailView.setPreserveRatio(false);
        typeIconSlot.setMouseTransparent(true);
        thumbnailFrame.getStyleClass().add("layer-thumbnail-frame");
        thumbnailFrame.setMinSize(THUMB_SIZE + 2, THUMB_SIZE + 2);
        thumbnailFrame.setPrefSize(THUMB_SIZE + 2, THUMB_SIZE + 2);
        thumbnailFrame.setMaxSize(THUMB_SIZE + 2, THUMB_SIZE + 2);
        thumbnailFrame.setOnMouseClicked(e -> {
            Layer item = getItem();
            if (item != null && e.getButton() == MouseButton.PRIMARY) {
                host.onSelectTarget(item, false);
                e.consume();
            }
        });

        maskThumbView.setFitWidth(MASK_THUMB_SIZE);
        maskThumbView.setFitHeight(MASK_THUMB_SIZE);
        maskThumbView.setPreserveRatio(false);
        maskThumbFrame.getStyleClass().add("layer-mask-thumbnail-frame");
        maskThumbFrame.setMinSize(MASK_THUMB_SIZE + 2, MASK_THUMB_SIZE + 2);
        maskThumbFrame.setPrefSize(MASK_THUMB_SIZE + 2, MASK_THUMB_SIZE + 2);
        maskThumbFrame.setMaxSize(MASK_THUMB_SIZE + 2, MASK_THUMB_SIZE + 2);
        maskThumbFrame.setOnMouseClicked(e -> {
            Layer item = getItem();
            if (item != null && item.mask() != null && e.getButton() == MouseButton.PRIMARY) {
                host.onSelectTarget(item, true);
                e.consume();
            }
        });

        nameLabel.getStyleClass().add("layer-name-label");
        nameLabel.setMaxWidth(Double.MAX_VALUE);
        renameField.getStyleClass().add("layer-rename-field");
        renameField.setVisible(false);
        renameField.setManaged(false);

        nameBox.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(nameBox, Priority.ALWAYS);

        lockButton.getStyleClass().add("layer-row-icon-button");
        lockButton.setFocusTraversable(false);
        lockButton.setOnAction(e -> {
            Layer item = getItem();
            if (item != null) {
                host.onToggleLock(item);
            }
        });

        row.getChildren().addAll(
                visibilityButton,
                indentSpacer,
                clipIndicator,
                expandButton,
                thumbnailFrame,
                maskThumbFrame,
                nameBox,
                lockButton);
        installCellInteractions();
    }

    @Override
    protected void updateItem(Layer item, boolean empty) {
        super.updateItem(item, empty);
        getStyleClass().removeAll("layer-row-hidden", "layer-row-locked", "layer-drop-target");
        thumbnailFrame.getStyleClass().remove("mask-target-active");
        maskThumbFrame.getStyleClass().removeAll("mask-target-active", "mask-disabled-badge");

        if (empty || item == null) {
            cancelRenameVisuals();
            setText(null);
            setGraphic(null);
            return;
        }

        LayersPanel.VisibleLayerRow rowInfo = host.rowInfo(item);
        int depth = rowInfo != null ? rowInfo.depth() : 0;
        double indentPx = depth * 16.0;
        indentSpacer.setMinWidth(indentPx);
        indentSpacer.setPrefWidth(indentPx);
        indentSpacer.setMaxWidth(indentPx);

        boolean clipped = item.clipped();
        clipIndicator.setVisible(clipped);
        clipIndicator.setManaged(clipped);

        if (item instanceof GroupLayer group) {
            expandButton.setText(group.expanded() ? "▾" : "▸");
            expandButton.setTooltip(new Tooltip(group.expanded() ? "Collapse group" : "Expand group"));
            expandButton.setVisible(true);
            expandButton.setManaged(true);
        } else {
            expandButton.setVisible(false);
            expandButton.setManaged(false);
        }

        visibilityButton.setGraphic(Icons.eye(item.visible(), 14));
        visibilityButton.setTooltip(new Tooltip(item.visible() ? "Hide layer" : "Show layer"));
        visibilityButton.setAccessibleText(
                item.visible() ? "Hide layer " + item.name() : "Show layer " + item.name());

        lockButton.setGraphic(Icons.lock(item.locked(), 14));
        lockButton.setTooltip(new Tooltip(item.locked() ? "Unlock layer" : "Lock layer"));
        lockButton.setAccessibleText(
                item.locked() ? "Unlock layer " + item.name() : "Lock layer " + item.name());

        updateThumbnailContent(item);
        updateMaskThumbnail(item);
        nameLabel.setText(item.name());

        if (!item.visible()) {
            getStyleClass().add("layer-row-hidden");
        }
        if (item.locked()) {
            getStyleClass().add("layer-row-locked");
        }

        setText(null);
        setGraphic(row);

        if (host.consumePendingRename(item.id())) {
            startInlineRename(item);
        }
    }

    private void updateThumbnailContent(Layer item) {
        if (item instanceof GroupLayer) {
            thumbnailView.setVisible(false);
            thumbnailView.setImage(null);
            typeIconSlot.getChildren().setAll(Icons.layerGroup(18));
            typeIconSlot.setVisible(true);
        } else if (item instanceof AdjustmentLayer) {
            thumbnailView.setVisible(false);
            thumbnailView.setImage(null);
            typeIconSlot.getChildren().setAll(Icons.adjustmentLayer(18));
            typeIconSlot.setVisible(true);
        } else if (item instanceof TextLayer) {
            thumbnailView.setVisible(false);
            thumbnailView.setImage(null);
            typeIconSlot.getChildren().setAll(Icons.text(18));
            typeIconSlot.setVisible(true);
        } else {
            typeIconSlot.getChildren().clear();
            typeIconSlot.setVisible(false);
            thumbnailView.setVisible(true);
            thumbnailView.setImage(host.thumbnailFor(item));
        }
    }

    private void updateMaskThumbnail(Layer item) {
        boolean hasMask = item.mask() != null;
        maskThumbFrame.setVisible(hasMask);
        maskThumbFrame.setManaged(hasMask);
        if (!hasMask) {
            maskThumbView.setImage(null);
            return;
        }
        maskThumbView.setImage(host.maskThumbnailFor(item));
        if (!item.maskEnabled()) {
            maskThumbFrame.getStyleClass().add("mask-disabled-badge");
        }
        if (host.isActiveLayer(item)) {
            if (host.isEditingMask()) {
                maskThumbFrame.getStyleClass().add("mask-target-active");
            } else {
                thumbnailFrame.getStyleClass().add("mask-target-active");
            }
        }
    }

    static WritableImage buildThumbnail(Layer layer) {
        WritableImage thumb = new WritableImage(THUMB_SIZE, THUMB_SIZE);
        PixelWriter writer = thumb.getPixelWriter();
        for (int y = 0; y < THUMB_SIZE; y++) {
            for (int x = 0; x < THUMB_SIZE; x++) {
                writer.setArgb(x, y, THUMB_OUTER_BG);
            }
        }
        if (!(layer instanceof RasterLayer raster)) {
            return thumb;
        }
        PixelImage src = raster.pixels();
        int srcW = src.width();
        int srcH = src.height();
        double scale = Math.min((double) THUMB_SIZE / srcW, (double) THUMB_SIZE / srcH);
        int drawW = Math.max(1, (int) Math.round(srcW * scale));
        int drawH = Math.max(1, (int) Math.round(srcH * scale));
        int ox = (THUMB_SIZE - drawW) / 2;
        int oy = (THUMB_SIZE - drawH) / 2;
        int[] srcData = src.data();

        for (int py = 0; py < drawH; py++) {
            int ty = oy + py;
            int sy = Math.min(srcH - 1, (int) (((py + 0.5) * srcH) / drawH));
            for (int px = 0; px < drawW; px++) {
                int tx = ox + px;
                int sx = Math.min(srcW - 1, (int) (((px + 0.5) * srcW) / drawW));
                int bg = (((tx / 4) + (ty / 4)) & 1) == 0 ? THUMB_CHECKER_LIGHT : THUMB_CHECKER_DARK;
                writer.setArgb(tx, ty, blendOverOpaque(bg, srcData[sy * srcW + sx]));
            }
        }
        return thumb;
    }

    static WritableImage buildMaskThumbnail(Mask mask) {
        WritableImage thumb = new WritableImage(MASK_THUMB_SIZE, MASK_THUMB_SIZE);
        PixelWriter writer = thumb.getPixelWriter();
        if (mask == null) {
            return thumb;
        }
        int srcW = mask.width();
        int srcH = mask.height();
        byte[] data = mask.data();
        for (int py = 0; py < MASK_THUMB_SIZE; py++) {
            int sy = Math.min(srcH - 1, (int) (((py + 0.5) * srcH) / MASK_THUMB_SIZE));
            int rowBase = sy * srcW;
            for (int px = 0; px < MASK_THUMB_SIZE; px++) {
                int sx = Math.min(srcW - 1, (int) (((px + 0.5) * srcW) / MASK_THUMB_SIZE));
                int v = data[rowBase + sx] & 0xFF;
                writer.setArgb(px, py, 0xFF000000 | (v << 16) | (v << 8) | v);
            }
        }
        return thumb;
    }

    private void installCellInteractions() {
        setOnMouseClicked(event -> {
            Layer item = getItem();
            if (item != null
                    && event.getButton() == MouseButton.PRIMARY
                    && event.getClickCount() == 2
                    && !isInteractiveChildTarget(event.getTarget())) {
                if (item instanceof AdjustmentLayer adj) {
                    host.onEditAdjustment(adj);
                } else if (item instanceof TextLayer textLayer) {
                    host.onEditText(textLayer);
                } else {
                    startInlineRename(item);
                }
                event.consume();
            }
        });

        renameField.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER) {
                commitInlineRename();
                event.consume();
            } else if (event.getCode() == KeyCode.ESCAPE) {
                cancelInlineRename();
                event.consume();
            }
        });
        renameField.focusedProperty().addListener((obs, wasFocused, isFocused) -> {
            if (editingName && Boolean.FALSE.equals(isFocused)) {
                commitInlineRename();
            }
        });

        setOnDragDetected(event -> {
            Layer item = getItem();
            if (item == null || editingName || isInteractiveChildTarget(event.getTarget())) {
                return;
            }
            Dragboard db = startDragAndDrop(TransferMode.MOVE);
            ClipboardContent content = new ClipboardContent();
            content.put(host.dragFormat(), Integer.valueOf(getIndex()));
            db.setContent(content);
            event.consume();
        });

        setOnDragOver(event -> {
            Dragboard db = event.getDragboard();
            if (!isEmpty() && db.hasContent(host.dragFormat())) {
                Object rawIdx = db.getContent(host.dragFormat());
                if (rawIdx instanceof Integer sourceIdx && sourceIdx != getIndex()) {
                    event.acceptTransferModes(TransferMode.MOVE);
                    if (!getStyleClass().contains("layer-drop-target")) {
                        getStyleClass().add("layer-drop-target");
                    }
                }
            }
            event.consume();
        });

        setOnDragExited(event -> getStyleClass().remove("layer-drop-target"));

        setOnDragDropped(event -> {
            getStyleClass().remove("layer-drop-target");
            Dragboard db = event.getDragboard();
            boolean success = false;
            if (!isEmpty() && db.hasContent(host.dragFormat())) {
                Object rawIdx = db.getContent(host.dragFormat());
                if (rawIdx instanceof Integer fromVisual) {
                    host.onReorder(fromVisual, getIndex());
                    success = true;
                }
            }
            event.setDropCompleted(success);
            event.consume();
        });

        setOnDragDone(event -> getStyleClass().remove("layer-drop-target"));
    }

    private void startInlineRename(Layer item) {
        editingName = true;
        renameField.setText(item.name());
        nameLabel.setVisible(false);
        nameLabel.setManaged(false);
        renameField.setVisible(true);
        renameField.setManaged(true);
        Platform.runLater(() -> {
            if (editingName) {
                renameField.requestFocus();
                renameField.selectAll();
            }
        });
    }

    private void commitInlineRename() {
        if (!editingName || committingRename) {
            return;
        }
        committingRename = true;
        try {
            Layer item = getItem();
            String newName = renameField.getText();
            cancelRenameVisuals();
            if (item != null) {
                host.onRename(item, newName);
            }
        } finally {
            committingRename = false;
        }
    }

    private void cancelInlineRename() {
        cancelRenameVisuals();
        host.focusList();
    }

    private void cancelRenameVisuals() {
        editingName = false;
        renameField.setVisible(false);
        renameField.setManaged(false);
        nameLabel.setVisible(true);
        nameLabel.setManaged(true);
    }

    private static int blendOverOpaque(int opaqueBg, int fgArgb) {
        int a = (fgArgb >>> 24) & 0xFF;
        if (a == 0) {
            return opaqueBg;
        }
        if (a == 255) {
            return fgArgb;
        }
        int inv = 255 - a;
        int r = (((fgArgb >>> 16) & 0xFF) * a + ((opaqueBg >>> 16) & 0xFF) * inv + 127) / 255;
        int g = (((fgArgb >>> 8) & 0xFF) * a + ((opaqueBg >>> 8) & 0xFF) * inv + 127) / 255;
        int b = ((fgArgb & 0xFF) * a + (opaqueBg & 0xFF) * inv + 127) / 255;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private boolean isInteractiveChildTarget(Object target) {
        if (!(target instanceof Node node)) {
            return false;
        }
        Node current = node;
        while (current != null) {
            if (current instanceof Button
                    || current instanceof TextInputControl
                    || current == maskThumbFrame
                    || current == thumbnailFrame) {
                return true;
            }
            current = current.getParent();
        }
        return false;
    }
}
