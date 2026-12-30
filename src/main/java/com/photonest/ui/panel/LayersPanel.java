package com.photonest.ui.panel;

import com.photonest.core.AdjustmentLayer;
import com.photonest.core.BlendMode;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Layer;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.TextLayer;
import com.photonest.history.LayerPropertyEdit;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.ui.Icons;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.beans.value.ChangeListener;
import javafx.event.ActionEvent;
import javafx.event.EventHandler;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.Slider;
import javafx.scene.control.Tooltip;
import javafx.scene.image.WritableImage;
import javafx.scene.input.DataFormat;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/**
 * Right-hand Layers panel displaying hierarchical groups, masks, adjustment layers, clipping
 * indicators, blend mode, opacity slider, and layer structure actions.
 */
public final class LayersPanel extends VBox {

    public record VisibleLayerRow(Layer layer, GroupLayer parentGroup, int depth) {}

    public static final DataFormat LAYER_DRAG_FORMAT =
            new DataFormat("application/x-photonest-layer-visual-index");

    private final EditorContext context;
    private final ComboBox<BlendMode> blendModeCombo = new ComboBox<>();
    private final Slider opacitySlider = new Slider(0.0, 100.0, 100.0);
    private final Label opacityValueLabel = new Label("100%");
    private final ListView<Layer> layerListView = new ListView<>();

    private final Button newLayerButton = new Button();
    private final Button maskButton = new Button();
    private final Button duplicateLayerButton = new Button();
    private final Button moveUpButton = new Button();
    private final Button moveDownButton = new Button();
    private final Button mergeDownButton = new Button();
    private final Button deleteLayerButton = new Button();

    private final Map<UUID, WritableImage> thumbnailCache = new HashMap<>();
    private final Map<UUID, WritableImage> maskThumbnailCache = new HashMap<>();
    private final List<VisibleLayerRow> visibleRows = new ArrayList<>();
    private final Map<UUID, VisibleLayerRow> rowInfoById = new HashMap<>();

    private DocumentSession currentSession;
    private boolean updatingFromModel;
    private boolean previewingOpacity;
    private boolean disposed;
    private UUID opacityDragLayerId;
    private double opacityDragStartValue;
    private UUID pendingRenameLayerId;
    private Runnable onLayerStateChanged;
    private Runnable beforeLayerMutation;
    private Consumer<AdjustmentLayer> onEditAdjustment;
    private Consumer<TextLayer> onEditText;
    private Runnable onEditLayerStyle;
    private final PauseTransition pixelRefreshDebounce = new PauseTransition(Duration.millis(150));

    private final Document.Listener docListener = this::onDocumentChanged;
    private final Runnable historyListener = this::onHistoryChanged;
    private final ChangeListener<Boolean> editingMaskListener = (obs, oldVal, newVal) -> {
        layerListView.refresh();
        notifyStateChanged();
    };
    private final ChangeListener<DocumentSession> sessionListener =
            (obs, oldSession, newSession) -> bindSession(newSession);

    public LayersPanel(EditorContext context) {
        this.context = Objects.requireNonNull(context, "context");
        getStyleClass().add("layers-panel");
        setMinWidth(240.0);
        setPrefWidth(280.0);

        Label header = new Label("Layers");
        header.getStyleClass().add("panel-header");
        HBox headerBar = new HBox(header);
        headerBar.getStyleClass().add("panel-header-bar");

        Node controlsBar = buildControlsBar();
        configureListView();
        Node footerBar = buildFooterBar();

        VBox.setVgrow(layerListView, Priority.ALWAYS);
        getChildren().addAll(headerBar, controlsBar, layerListView, footerBar);

        pixelRefreshDebounce.setOnFinished(e -> applyDebouncedPixelRefresh());
        context.activeSessionProperty().addListener(sessionListener);
        bindSession(context.activeSession());
    }

    /** Converts a visual row index (0 = top layer) to the document model index (0 = bottom layer). */
    public static int toModelIndex(int visualIndex, int layerCount) {
        return layerCount - 1 - visualIndex;
    }

    /** Converts a document model index (0 = bottom layer) to a visual row index (0 = top layer). */
    public static int toVisualIndex(int modelIndex, int layerCount) {
        return layerCount - 1 - modelIndex;
    }

    public static String mergeDownBlockingReason(Document doc) {
        return LayerOperations.mergeDownBlockingReason(doc);
    }

    public void setOnLayerStateChanged(Runnable callback) {
        this.onLayerStateChanged = callback;
    }

    public void setBeforeLayerMutation(Runnable callback) {
        this.beforeLayerMutation = callback;
    }

    public void setOnEditAdjustment(Consumer<AdjustmentLayer> callback) {
        this.onEditAdjustment = callback;
    }

    public void setOnEditText(Consumer<TextLayer> callback) {
        this.onEditText = callback;
    }

    public void setOnEditLayerStyle(Runnable callback) {
        this.onEditLayerStyle = callback;
    }

    void editActiveLayerStyle() {
        if (onEditLayerStyle != null) {
            onEditLayerStyle.run();
        }
    }

    public ComboBox<BlendMode> blendModeCombo() { return blendModeCombo; }
    public Slider opacitySlider() { return opacitySlider; }
    public Label opacityValueLabel() { return opacityValueLabel; }
    public ListView<Layer> layerListView() { return layerListView; }
    public Button newLayerButton() { return newLayerButton; }
    public Button maskButton() { return maskButton; }
    public Button duplicateLayerButton() { return duplicateLayerButton; }
    public Button moveUpButton() { return moveUpButton; }
    public Button moveDownButton() { return moveDownButton; }
    public Button mergeDownButton() { return mergeDownButton; }
    public Button deleteLayerButton() { return deleteLayerButton; }

    DocumentSession currentSession() { return currentSession; }

    public void addNewLayer() {
        notifyBeforeMutation();
        if (LayerOperations.addNewLayer(context, currentSession)) notifyStateChanged();
    }

    public void addNewGroup() {
        notifyBeforeMutation();
        if (LayerOperations.addNewGroup(context, currentSession)) notifyStateChanged();
    }

    public void groupActiveLayer() {
        notifyBeforeMutation();
        if (LayerOperations.groupActiveLayer(context, currentSession)) notifyStateChanged();
    }

    public void ungroupActiveLayer() {
        notifyBeforeMutation();
        if (LayerOperations.ungroupActiveLayer(context, currentSession)) notifyStateChanged();
    }

    public void toggleClippingMask() {
        notifyBeforeMutation();
        if (LayerOperations.toggleClippingMask(context, currentSession)) notifyStateChanged();
    }

    public void attachMask() {
        notifyBeforeMutation();
        if (LayerOperations.attachMask(context, currentSession)) notifyStateChanged();
    }

    public void toggleMaskEnabled() {
        notifyBeforeMutation();
        if (LayerOperations.toggleMaskEnabled(context, currentSession)) notifyStateChanged();
    }

    public void applyMask() {
        notifyBeforeMutation();
        if (LayerOperations.applyMask(context, currentSession)) notifyStateChanged();
    }

    public void removeMask() {
        notifyBeforeMutation();
        if (LayerOperations.removeMask(context, currentSession)) notifyStateChanged();
    }

    public void duplicateActiveLayer() {
        notifyBeforeMutation();
        if (LayerOperations.duplicateActiveLayer(context, currentSession)) notifyStateChanged();
    }

    public void moveActiveLayerUp() {
        notifyBeforeMutation();
        if (LayerOperations.moveActiveLayer(context, currentSession, 1)) notifyStateChanged();
    }

    public void moveActiveLayerDown() {
        notifyBeforeMutation();
        if (LayerOperations.moveActiveLayer(context, currentSession, -1)) notifyStateChanged();
    }

    public void mergeDownActiveLayer() {
        notifyBeforeMutation();
        if (LayerOperations.mergeDownActiveLayer(context, currentSession)) notifyStateChanged();
    }

    public void deleteActiveLayer() {
        notifyBeforeMutation();
        if (LayerOperations.deleteActiveLayer(context, currentSession)) notifyStateChanged();
    }

    public void toggleActiveLayerVisibility() {
        if (currentSession == null) return;
        Layer active = currentSession.document().activeLayer().orElse(null);
        if (active == null) {
            context.setStatusMessage("Select a layer first.");
            return;
        }
        notifyBeforeMutation();
        if (LayerOperations.toggleVisibility(context, currentSession, active)) notifyStateChanged();
    }

    public void toggleActiveLayerLock() {
        if (currentSession == null) return;
        Layer active = currentSession.document().activeLayer().orElse(null);
        if (active == null) {
            context.setStatusMessage("Select a layer first.");
            return;
        }
        notifyBeforeMutation();
        if (LayerOperations.toggleLock(context, currentSession, active)) notifyStateChanged();
    }

    public void editActiveAdjustment() {
        if (currentSession == null || onEditAdjustment == null) return;
        Layer active = currentSession.document().activeLayer().orElse(null);
        if (active instanceof AdjustmentLayer adj) {
            onEditAdjustment.accept(adj);
        }
    }

    public void editActiveText() {
        if (currentSession == null || onEditText == null) return;
        Layer active = currentSession.document().activeLayer().orElse(null);
        if (active instanceof TextLayer textLayer) {
            onEditText.accept(textLayer);
        }
    }

    public void beginRenameActiveLayer() {
        if (currentSession == null) return;
        Layer active = currentSession.document().activeLayer().orElse(null);
        if (active == null) {
            context.setStatusMessage("Select a layer to rename.");
            return;
        }
        int visualIdx = visualIndexOf(active.id());
        if (visualIdx < 0) return;
        pendingRenameLayerId = active.id();
        layerListView.scrollTo(visualIdx);
        layerListView.refresh();
    }

    public void dispose() {
        if (disposed) return;
        disposed = true;
        pixelRefreshDebounce.stop();
        context.activeSessionProperty().removeListener(sessionListener);
        if (currentSession != null) {
            currentSession.document().removeListener(docListener);
            currentSession.history().removeListener(historyListener);
            currentSession.editingMaskProperty().removeListener(editingMaskListener);
            currentSession = null;
        }
        thumbnailCache.clear();
        maskThumbnailCache.clear();
    }

    private Node buildControlsBar() {
        blendModeCombo.getItems().addAll(BlendMode.values());
        blendModeCombo.setMaxWidth(Double.MAX_VALUE);
        blendModeCombo.setTooltip(new Tooltip("Layer blend mode"));
        blendModeCombo.setAccessibleText("Layer Blend Mode");
        blendModeCombo.valueProperty().addListener((obs, oldMode, newMode) -> {
            if (updatingFromModel || currentSession == null || newMode == null) return;
            Layer active = currentSession.document().activeLayer().orElse(null);
            if (active != null && active.blendMode() != newMode) {
                currentSession.history().execute(
                        LayerPropertyEdit.blendMode(active.id(), active.blendMode(), newMode));
                context.setStatusMessage("");
                notifyStateChanged();
            }
        });

        opacitySlider.setBlockIncrement(5.0);
        opacitySlider.setTooltip(new Tooltip("Layer opacity (0% to 100%)"));
        opacitySlider.setAccessibleText("Layer Opacity");
        opacityValueLabel.getStyleClass().add("opacity-value-label");
        opacityValueLabel.setMinWidth(Region.USE_PREF_SIZE);

        opacitySlider.valueChangingProperty().addListener((obs, wasChanging, isChanging) -> {
            if (updatingFromModel || currentSession == null) return;
            Layer active = currentSession.document().activeLayer().orElse(null);
            if (Boolean.TRUE.equals(isChanging)) {
                if (active != null) {
                    opacityDragLayerId = active.id();
                    opacityDragStartValue = active.opacity();
                }
            } else {
                commitOpacityDragIfActive(currentSession);
            }
        });
        opacitySlider.valueProperty().addListener((obs, oldVal, newVal) -> onOpacitySliderChanged(newVal.doubleValue()));

        Label opacityTitle = new Label("Opacity");
        opacityTitle.getStyleClass().add("panel-field-label");
        HBox opacityRow = new HBox(8, opacityTitle, opacitySlider, opacityValueLabel);
        opacityRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(opacitySlider, Priority.ALWAYS);

        VBox box = new VBox(8, blendModeCombo, opacityRow);
        box.getStyleClass().add("layers-controls");
        return box;
    }

    private void onOpacitySliderChanged(double pct) {
        opacityValueLabel.setText(Math.round(pct) + "%");
        if (updatingFromModel || currentSession == null) return;
        Layer active = currentSession.document().activeLayer().orElse(null);
        if (active == null) return;
        double newOpacity = Math.clamp(pct / 100.0, 0.0, 1.0);
        if (opacitySlider.isValueChanging()) {
            if (opacityDragLayerId == null) {
                opacityDragLayerId = active.id();
                opacityDragStartValue = active.opacity();
            }
            if (active.id().equals(opacityDragLayerId)) {
                applyLiveOpacityPreview(currentSession.document(), active, newOpacity);
            }
        } else if (opacityDragLayerId != null && active.id().equals(opacityDragLayerId)) {
            applyLiveOpacityPreview(currentSession.document(), active, newOpacity);
            commitOpacityDragIfActive(currentSession);
        } else if (Math.abs(active.opacity() - newOpacity) > 1e-6) {
            currentSession.history().execute(
                    LayerPropertyEdit.opacity(active.id(), active.opacity(), newOpacity));
            context.setStatusMessage("");
            notifyStateChanged();
        }
    }

    private void configureListView() {
        layerListView.getStyleClass().add("layers-list");
        layerListView.setPlaceholder(new Label("No document open"));
        layerListView.setCellFactory(lv -> new LayerListCell(createCellHost()));
        layerListView.setContextMenu(LayerContextMenu.build(this));
        layerListView.getSelectionModel().selectedItemProperty().addListener((obs, oldLayer, selected) -> {
            if (updatingFromModel || currentSession == null || selected == null) return;
            Document doc = currentSession.document();
            if (!selected.id().equals(doc.activeLayerId())) {
                notifyBeforeMutation();
                doc.setActiveLayerId(selected.id());
                currentSession.setEditingMask(false);
                syncControlsForSelection();
                layerListView.refresh();
                notifyStateChanged();
            }
        });
    }

    private LayerListCell.Host createCellHost() {
        return new LayerListCell.Host() {
            @Override public DataFormat dragFormat() { return LAYER_DRAG_FORMAT; }
            @Override public VisibleLayerRow rowInfo(Layer layer) { return rowInfoById.get(layer.id()); }
            @Override public boolean isActiveLayer(Layer layer) {
                return currentSession != null && layer.id().equals(currentSession.document().activeLayerId());
            }
            @Override public boolean isEditingMask() {
                return currentSession != null && currentSession.isEditingMask();
            }
            @Override public WritableImage thumbnailFor(Layer layer) {
                return thumbnailCache.computeIfAbsent(layer.id(), id -> LayerListCell.buildThumbnail(layer));
            }
            @Override public WritableImage maskThumbnailFor(Layer layer) {
                return maskThumbnailCache.computeIfAbsent(layer.id(), id -> LayerListCell.buildMaskThumbnail(layer.mask()));
            }
            @Override public void onToggleVisibility(Layer layer) {
                notifyBeforeMutation();
                if (LayerOperations.toggleVisibility(context, currentSession, layer)) notifyStateChanged();
            }
            @Override public void onToggleLock(Layer layer) {
                notifyBeforeMutation();
                if (LayerOperations.toggleLock(context, currentSession, layer)) notifyStateChanged();
            }
            @Override public void onToggleExpand(GroupLayer group) {
                notifyBeforeMutation();
                if (LayerOperations.toggleGroupExpanded(context, currentSession, group)) notifyStateChanged();
            }
            @Override public void onSelectTarget(Layer layer, boolean editingMask) {
                if (currentSession == null) return;
                notifyBeforeMutation();
                Document doc = currentSession.document();
                if (!layer.id().equals(doc.activeLayerId())) {
                    doc.setActiveLayerId(layer.id());
                }
                currentSession.setEditingMask(editingMask);
                syncControlsForSelection();
                layerListView.refresh();
                notifyStateChanged();
            }
            @Override public void onEditAdjustment(AdjustmentLayer adj) {
                if (currentSession == null || onEditAdjustment == null) return;
                currentSession.document().setActiveLayerId(adj.id());
                onEditAdjustment.accept(adj);
            }
            @Override public void onEditText(TextLayer textLayer) {
                if (currentSession == null || onEditText == null) return;
                currentSession.document().setActiveLayerId(textLayer.id());
                onEditText.accept(textLayer);
            }
            @Override public void onRename(Layer layer, String newName) {
                notifyBeforeMutation();
                if (LayerOperations.renameLayer(context, currentSession, layer, newName)) notifyStateChanged();
            }
            @Override public void onReorder(int fromVisual, int toVisual) {
                reorderByVisualIndices(fromVisual, toVisual);
            }
            @Override public boolean consumePendingRename(UUID layerId) {
                if (layerId.equals(pendingRenameLayerId)) {
                    pendingRenameLayerId = null;
                    return true;
                }
                return false;
            }
            @Override public void focusList() { layerListView.requestFocus(); }
        };
    }

    private Node buildFooterBar() {
        configureFooterButton(newLayerButton, Icons.addLayer(14), "New Layer", "New Layer (Ctrl+Shift+N)", e -> addNewLayer());
        configureFooterButton(maskButton, Icons.layerMask(14), "Add/Toggle Mask", "Add Layer Mask", e -> {
            Layer active = currentSession != null ? currentSession.document().activeLayer().orElse(null) : null;
            if (active != null && active.mask() != null) {
                toggleMaskEnabled();
            } else {
                attachMask();
            }
        });
        configureFooterButton(duplicateLayerButton, Icons.duplicateLayer(14), "Duplicate Layer", "Duplicate Layer (Ctrl+J)", e -> duplicateActiveLayer());
        configureFooterButton(moveUpButton, Icons.moveUp(14), "Move Layer Up", "Move Layer Up", e -> moveActiveLayerUp());
        configureFooterButton(moveDownButton, Icons.moveDown(14), "Move Layer Down", "Move Layer Down", e -> moveActiveLayerDown());
        configureFooterButton(mergeDownButton, Icons.mergeDown(14), "Merge Down", "Merge Down (Ctrl+E)", e -> mergeDownActiveLayer());
        configureFooterButton(deleteLayerButton, Icons.deleteLayer(14), "Delete Layer", "Delete Layer", e -> deleteActiveLayer());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox footer = new HBox(
                4,
                newLayerButton,
                maskButton,
                duplicateLayerButton,
                moveUpButton,
                moveDownButton,
                mergeDownButton,
                spacer,
                deleteLayerButton);
        footer.getStyleClass().add("layers-footer");
        footer.setAlignment(Pos.CENTER_LEFT);
        return footer;
    }

    private static void configureFooterButton(
            Button button, Node icon, String accessibleName, String tooltipText, EventHandler<ActionEvent> action) {
        button.setGraphic(icon);
        button.getStyleClass().add("panel-icon-button");
        button.setAccessibleText(accessibleName);
        button.setTooltip(new Tooltip(tooltipText));
        button.setOnAction(action);
    }

    private void bindSession(DocumentSession newSession) {
        pixelRefreshDebounce.stop();
        if (currentSession != null) {
            currentSession.document().removeListener(docListener);
            currentSession.history().removeListener(historyListener);
            currentSession.editingMaskProperty().removeListener(editingMaskListener);
        }
        opacityDragLayerId = null;
        pendingRenameLayerId = null;
        thumbnailCache.clear();
        maskThumbnailCache.clear();
        currentSession = newSession;
        if (newSession != null) {
            newSession.document().addListener(docListener);
            newSession.history().addListener(historyListener);
            newSession.editingMaskProperty().addListener(editingMaskListener);
        }
        refreshFromModel();
    }

    private void onDocumentChanged(Rect dirty, Document.ChangeKind kind) {
        if (disposed || previewingOpacity || kind == Document.ChangeKind.SELECTION) return;
        if (kind == Document.ChangeKind.PIXELS) {
            if (currentSession != null) {
                UUID activeId = currentSession.document().activeLayerId();
                if (activeId != null) {
                    thumbnailCache.remove(activeId);
                    maskThumbnailCache.remove(activeId);
                }
            }
            pixelRefreshDebounce.playFromStart();
            return;
        }
        pixelRefreshDebounce.stop();
        if (kind == Document.ChangeKind.STRUCTURE) {
            thumbnailCache.clear();
            maskThumbnailCache.clear();
        }
        refreshFromModel();
    }

    private void onHistoryChanged() {
        if (disposed || currentSession == null) return;
        pixelRefreshDebounce.stop();
        UUID activeId = currentSession.document().activeLayerId();
        if (activeId != null) {
            thumbnailCache.remove(activeId);
            maskThumbnailCache.remove(activeId);
        }
        layerListView.refresh();
        syncControlsForSelection();
    }

    private void applyDebouncedPixelRefresh() {
        if (disposed || currentSession == null) return;
        layerListView.refresh();
        syncControlsForSelection();
    }

    private void refreshFromModel() {
        updatingFromModel = true;
        try {
            Document doc = currentSession != null ? currentSession.document() : null;
            visibleRows.clear();
            rowInfoById.clear();
            if (doc == null) {
                layerListView.getItems().clear();
                layerListView.setPlaceholder(new Label("No document open"));
                syncControlsForSelection();
                return;
            }
            layerListView.setPlaceholder(new Label("No layers"));
            flattenVisibleRows(doc.layers(), null, 0, visibleRows);
            layerListView.getItems().clear();
            for (VisibleLayerRow row : visibleRows) {
                rowInfoById.put(row.layer().id(), row);
                layerListView.getItems().add(row.layer());
            }
            int activeVisual = visualIndexOf(doc.activeLayerId());
            if (activeVisual >= 0) {
                layerListView.getSelectionModel().select(activeVisual);
            } else {
                layerListView.getSelectionModel().clearSelection();
            }
            syncControlsForSelection();
        } finally {
            updatingFromModel = false;
        }
    }

    private static void flattenVisibleRows(
            List<Layer> layers, GroupLayer parent, int depth, List<VisibleLayerRow> out) {
        for (int i = layers.size() - 1; i >= 0; i--) {
            Layer layer = layers.get(i);
            out.add(new VisibleLayerRow(layer, parent, depth));
            if (layer instanceof GroupLayer group && group.expanded()) {
                flattenVisibleRows(group.children(), group, depth + 1, out);
            }
        }
    }

    private int visualIndexOf(UUID layerId) {
        if (layerId == null) return -1;
        for (int i = 0; i < visibleRows.size(); i++) {
            if (visibleRows.get(i).layer().id().equals(layerId)) return i;
        }
        return -1;
    }

    private void syncControlsForSelection() {
        boolean prevUpdating = updatingFromModel;
        updatingFromModel = true;
        try {
            Document doc = currentSession != null ? currentSession.document() : null;
            Layer active = doc != null ? doc.activeLayer().orElse(null) : null;
            boolean hasDoc = doc != null;
            boolean hasActive = active != null;

            blendModeCombo.setDisable(!hasActive);
            opacitySlider.setDisable(!hasActive);
            opacityValueLabel.setDisable(!hasActive);

            if (active != null) {
                blendModeCombo.getSelectionModel().select(active.blendMode());
                double pct = active.opacity() * 100.0;
                opacitySlider.setValue(pct);
                opacityValueLabel.setText(Math.round(pct) + "%");
            } else {
                blendModeCombo.getSelectionModel().clearSelection();
                opacitySlider.setValue(100.0);
                opacityValueLabel.setText("—");
            }

            GroupLayer parent = hasActive ? doc.parentOf(active.id()).orElse(null) : null;
            int activeIdx = hasActive ? LayerOperations.indexInParent(doc, parent, active.id()) : -1;
            int count = hasDoc ? LayerOperations.siblingList(doc, parent).size() : 0;

            newLayerButton.setDisable(!hasDoc);
            maskButton.setDisable(!hasActive || active.locked());
            maskButton.setTooltip(new Tooltip(
                    hasActive && active.mask() != null
                            ? (active.maskEnabled() ? "Disable Layer Mask" : "Enable Layer Mask")
                            : "Add Layer Mask"));
            duplicateLayerButton.setDisable(!hasActive);
            moveUpButton.setDisable(!hasActive || activeIdx >= count - 1);
            moveDownButton.setDisable(!hasActive || activeIdx <= 0);

            String mergeReason = hasDoc ? mergeDownBlockingReason(doc) : "No document is open.";
            mergeDownButton.setDisable(mergeReason != null);
            mergeDownButton.setTooltip(new Tooltip(mergeReason != null ? mergeReason : "Merge Down (Ctrl+E)"));

            boolean deleteBlockedByLock = hasActive && active.locked();
            deleteLayerButton.setDisable(!hasActive || deleteBlockedByLock);
            deleteLayerButton.setTooltip(new Tooltip(deleteBlockedByLock
                    ? "Cannot delete a locked layer — unlock it first"
                    : "Delete Layer"));
        } finally {
            updatingFromModel = prevUpdating;
        }
    }

    private void applyLiveOpacityPreview(Document doc, Layer layer, double opacity) {
        previewingOpacity = true;
        try {
            layer.setOpacity(opacity);
            Rect dirty = layer instanceof RasterLayer r ? r.bounds() : doc.bounds();
            doc.notifyChanged(dirty, Document.ChangeKind.PROPERTIES);
        } finally {
            previewingOpacity = false;
        }
    }

    private void commitOpacityDragIfActive(DocumentSession session) {
        UUID layerId = opacityDragLayerId;
        double startOpacity = opacityDragStartValue;
        opacityDragLayerId = null;
        if (layerId == null) return;
        Layer layer = session.document().findLayer(layerId).orElse(null);
        if (layer != null && Math.abs(layer.opacity() - startOpacity) > 1e-6) {
            session.history().pushApplied(LayerPropertyEdit.opacity(layerId, startOpacity, layer.opacity()));
            context.setStatusMessage("");
            notifyStateChanged();
        }
    }

    private void reorderByVisualIndices(int fromVisual, int toVisual) {
        if (currentSession == null || fromVisual == toVisual) return;
        if (fromVisual < 0 || fromVisual >= visibleRows.size() || toVisual < 0 || toVisual >= visibleRows.size()) {
            return;
        }
        Document doc = currentSession.document();
        VisibleLayerRow fromRow = visibleRows.get(fromVisual);
        VisibleLayerRow toRow = visibleRows.get(toVisual);

        GroupLayer targetParent;
        int targetIndex;
        if (toRow.layer() instanceof GroupLayer targetGroup && fromRow.parentGroup() != targetGroup) {
            targetParent = targetGroup;
            targetIndex = targetGroup.childCount();
        } else {
            targetParent = toRow.parentGroup();
            targetIndex = LayerOperations.indexInParent(doc, targetParent, toRow.layer().id());
        }
        notifyBeforeMutation();
        if (LayerOperations.moveLayerInTree(context, currentSession, fromRow.layer(), targetParent, targetIndex)) {
            notifyStateChanged();
        }
    }

    private void notifyBeforeMutation() {
        if (beforeLayerMutation != null) beforeLayerMutation.run();
    }

    private void notifyStateChanged() {
        if (onLayerStateChanged != null) onLayerStateChanged.run();
    }
}
