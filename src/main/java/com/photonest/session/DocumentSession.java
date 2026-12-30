package com.photonest.session;

import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.history.Edit;
import com.photonest.history.History;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;

/**
 * State for a single open document tab: document model, undo history, file metadata, and view transform state.
 * Holds no JavaFX UI controls.
 */
public final class DocumentSession {

    public static final double MIN_ZOOM = 0.05;
    public static final double MAX_ZOOM = 32.0;

    private final Document document;
    private final History history;
    private final ObjectProperty<Path> filePath = new SimpleObjectProperty<>();
    private final StringProperty title = new SimpleStringProperty("Untitled");
    private final BooleanProperty projectFile = new SimpleBooleanProperty(false);
    private final ReadOnlyBooleanWrapper dirty = new ReadOnlyBooleanWrapper(false);
    private final ReadOnlyBooleanWrapper canUndo = new ReadOnlyBooleanWrapper(false);
    private final ReadOnlyBooleanWrapper canRedo = new ReadOnlyBooleanWrapper(false);
    private final ReadOnlyStringWrapper undoLabel = new ReadOnlyStringWrapper("");
    private final ReadOnlyStringWrapper redoLabel = new ReadOnlyStringWrapper("");

    private final DoubleProperty zoom = new SimpleDoubleProperty(1.0) {
        @Override
        public void set(double newValue) {
            if (!Double.isFinite(newValue)) {
                throw new IllegalArgumentException("Zoom must be finite: " + newValue);
            }
            super.set(Math.clamp(newValue, MIN_ZOOM, MAX_ZOOM));
        }
    };
    private final DoubleProperty panX = new SimpleDoubleProperty(0.0);
    private final DoubleProperty panY = new SimpleDoubleProperty(0.0);
    private final BooleanProperty fitRequested = new SimpleBooleanProperty(true);
    private final BooleanProperty editingMask = new SimpleBooleanProperty(false);
    private final BooleanProperty showRulers = new SimpleBooleanProperty(false);
    private final BooleanProperty showGrid = new SimpleBooleanProperty(false);
    private final BooleanProperty showGuides = new SimpleBooleanProperty(true);
    private final BooleanProperty snapToGrid = new SimpleBooleanProperty(false);
    private final BooleanProperty snapToGuides = new SimpleBooleanProperty(true);
    private final IntegerProperty gridSpacing = new SimpleIntegerProperty(32) {
        @Override
        public void set(int newValue) {
            super.set(Math.clamp(newValue, 4, 512));
        }
    };

    private final Runnable historyListener = this::syncHistoryState;
    private final Document.Listener maskSyncDocListener = (dirty, kind) -> syncMaskEditTarget();

    public DocumentSession(Document document, String title) {
        this(document, new History(document), title, null, false);
    }

    public DocumentSession(
            Document document,
            History history,
            String title,
            Path filePath,
            boolean projectFile) {
        this.document = Objects.requireNonNull(document, "document");
        this.history = Objects.requireNonNull(history, "history");
        this.title.set((title == null || title.isBlank()) ? "Untitled" : title);
        this.filePath.set(filePath);
        this.projectFile.set(projectFile);
        this.history.addListener(historyListener);
        this.document.addListener(maskSyncDocListener);
        syncHistoryState();
    }

    public Document document() {
        return document;
    }

    public History history() {
        return history;
    }

    public ObjectProperty<Path> filePathProperty() {
        return filePath;
    }

    public Path filePath() {
        return filePath.get();
    }

    public void setFilePath(Path path) {
        filePath.set(path);
        if (path != null && path.getFileName() != null) {
            title.set(path.getFileName().toString());
        }
    }

    public StringProperty titleProperty() {
        return title;
    }

    public String title() {
        return title.get();
    }

    public void setTitle(String title) {
        this.title.set((title == null || title.isBlank()) ? "Untitled" : title);
    }

    public BooleanProperty projectFileProperty() {
        return projectFile;
    }

    public boolean isProjectFile() {
        return projectFile.get();
    }

    public void setProjectFile(boolean isProject) {
        projectFile.set(isProject);
    }

    public ReadOnlyBooleanProperty dirtyProperty() {
        return dirty.getReadOnlyProperty();
    }

    public boolean isDirty() {
        return dirty.get();
    }

    public ReadOnlyBooleanProperty canUndoProperty() {
        return canUndo.getReadOnlyProperty();
    }

    public boolean canUndo() {
        return canUndo.get();
    }

    public ReadOnlyBooleanProperty canRedoProperty() {
        return canRedo.getReadOnlyProperty();
    }

    public boolean canRedo() {
        return canRedo.get();
    }

    public ReadOnlyStringProperty undoLabelProperty() {
        return undoLabel.getReadOnlyProperty();
    }

    public String undoLabel() {
        return undoLabel.get();
    }

    public ReadOnlyStringProperty redoLabelProperty() {
        return redoLabel.getReadOnlyProperty();
    }

    public String redoLabel() {
        return redoLabel.get();
    }

    public DoubleProperty zoomProperty() {
        return zoom;
    }

    public double zoom() {
        return zoom.get();
    }

    public void setZoom(double zoom) {
        this.zoom.set(zoom);
    }

    public DoubleProperty panXProperty() {
        return panX;
    }

    public double panX() {
        return panX.get();
    }

    public void setPanX(double panX) {
        this.panX.set(panX);
    }

    public DoubleProperty panYProperty() {
        return panY;
    }

    public double panY() {
        return panY.get();
    }

    public void setPanY(double panY) {
        this.panY.set(panY);
    }

    public BooleanProperty fitRequestedProperty() {
        return fitRequested;
    }

    public boolean isFitRequested() {
        return fitRequested.get();
    }

    public void setFitRequested(boolean requested) {
        fitRequested.set(requested);
    }

    public BooleanProperty editingMaskProperty() {
        return editingMask;
    }

    public boolean isEditingMask() {
        return editingMask.get();
    }

    public void setEditingMask(boolean active) {
        if (!active) {
            editingMask.set(false);
            return;
        }
        Layer activeLayer = document.activeLayer().orElse(null);
        editingMask.set(activeLayer != null && activeLayer.mask() != null);
    }

    public BooleanProperty showRulersProperty() {
        return showRulers;
    }

    public boolean isShowRulers() {
        return showRulers.get();
    }

    public void setShowRulers(boolean show) {
        showRulers.set(show);
    }

    public BooleanProperty showGridProperty() {
        return showGrid;
    }

    public boolean isShowGrid() {
        return showGrid.get();
    }

    public void setShowGrid(boolean show) {
        showGrid.set(show);
    }

    public BooleanProperty showGuidesProperty() {
        return showGuides;
    }

    public boolean isShowGuides() {
        return showGuides.get();
    }

    public void setShowGuides(boolean show) {
        showGuides.set(show);
    }

    public BooleanProperty snapToGridProperty() {
        return snapToGrid;
    }

    public boolean isSnapToGrid() {
        return snapToGrid.get();
    }

    public void setSnapToGrid(boolean snap) {
        snapToGrid.set(snap);
    }

    public BooleanProperty snapToGuidesProperty() {
        return snapToGuides;
    }

    public boolean isSnapToGuides() {
        return snapToGuides.get();
    }

    public void setSnapToGuides(boolean snap) {
        snapToGuides.set(snap);
    }

    public IntegerProperty gridSpacingProperty() {
        return gridSpacing;
    }

    public int gridSpacing() {
        return gridSpacing.get();
    }

    public void setGridSpacing(int spacing) {
        gridSpacing.set(spacing);
    }

    public void markSaved(Path savedPath, boolean isProject) {
        if (savedPath != null) {
            setFilePath(savedPath);
        }
        projectFile.set(isProject);
        history.markSaved();
    }

    public void dispose() {
        history.removeListener(historyListener);
        document.removeListener(maskSyncDocListener);
    }

    private void syncMaskEditTarget() {
        if (editingMask.get()) {
            Layer activeLayer = document.activeLayer().orElse(null);
            if (activeLayer == null || activeLayer.mask() == null) {
                editingMask.set(false);
            }
        }
    }

    private void syncHistoryState() {
        dirty.set(history.isDirty());
        boolean undo = history.canUndo();
        boolean redo = history.canRedo();
        canUndo.set(undo);
        canRedo.set(redo);
        List<Edit> entries = history.entries();
        int idx = history.currentIndex();
        undoLabel.set(undo && idx > 0 ? entries.get(idx - 1).label() : "");
        redoLabel.set(redo && idx < entries.size() ? entries.get(idx).label() : "");
    }
}
