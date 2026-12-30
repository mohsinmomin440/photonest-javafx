package com.photonest.ui;

import com.photonest.core.Document;
import com.photonest.core.Rect;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import java.util.Objects;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Separator;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

/**
 * Bottom status bar displaying zoom presets, active document dimensions, cursor coordinates,
 * status/refusal message, and background task progress with cancel control.
 */
final class StatusBar extends HBox {

    private static final String DEFAULT_STATUS_MESSAGE = "Ready";
    private static final double[] ZOOM_PRESETS = {
        0.05, 0.10, 0.25, 0.50, 1.00, 2.00, 4.00, 8.00, 16.00, 32.00
    };

    private final EditorContext context;
    private final MenuButton zoomMenuButton = new MenuButton("—");
    private final Separator docSeparator = new Separator(Orientation.VERTICAL);
    private final Label dimensionsLabel = new Label();
    private final Label cursorCoordsLabel = new Label();
    private final Label statusLabel = new Label();
    private final HBox taskProgressBox = new HBox(8);

    private DocumentSession boundSession;
    private Document boundDocument;
    private final ChangeListener<Number> activeZoomListener = (obs, oldVal, newVal) -> updateZoomText();
    private final Document.Listener docListener = this::onDocumentChanged;

    StatusBar(EditorContext context, EditorActions actions) {
        super(10);
        this.context = Objects.requireNonNull(context, "context");
        Objects.requireNonNull(actions, "actions");

        getStyleClass().add("status-bar");
        setAlignment(Pos.CENTER_LEFT);

        configureZoomMenu(actions);

        dimensionsLabel.getStyleClass().add("status-meta");
        cursorCoordsLabel.getStyleClass().add("status-meta");

        statusLabel.getStyleClass().add("status-label");
        statusLabel.setMaxWidth(Double.MAX_VALUE);
        statusLabel.textProperty().bind(Bindings.createStringBinding(
                () -> formatStatusMessage(context.statusMessage()),
                context.statusMessageProperty()));
        HBox.setHgrow(statusLabel, Priority.ALWAYS);

        configureTaskProgress();

        getChildren().addAll(
                zoomMenuButton,
                docSeparator,
                dimensionsLabel,
                cursorCoordsLabel,
                statusLabel,
                taskProgressBox);
        bindSession(context.activeSession());
    }

    void bindSession(DocumentSession session) {
        unbindSession();
        boundSession = session;
        if (session != null) {
            session.zoomProperty().addListener(activeZoomListener);
            Document doc = session.document();
            boundDocument = doc;
            doc.addListener(docListener);
            updateDimensionsText(doc);
            setDocumentMetaVisible(true);
            cursorCoordsLabel.setText("x: — y: —");
            zoomMenuButton.setDisable(false);
            updateZoomText();
        } else {
            dimensionsLabel.setText("");
            cursorCoordsLabel.setText("");
            setDocumentMetaVisible(false);
            zoomMenuButton.setDisable(true);
            zoomMenuButton.setText("—");
        }
    }

    Label dimensionsLabel() {
        return dimensionsLabel;
    }

    void updateCursorCoords(DocumentSession session, Integer x, Integer y) {
        if (context.activeSession() != session) {
            return;
        }
        cursorCoordsLabel.setText((x == null || y == null) ? "x: — y: —" : "x: " + x + " y: " + y);
    }

    void dispose() {
        unbindSession();
    }

    private void configureZoomMenu(EditorActions actions) {
        zoomMenuButton.getStyleClass().add("status-zoom-button");
        zoomMenuButton.setTooltip(new Tooltip("Zoom level — Click to choose a preset"));
        zoomMenuButton.setAccessibleText("Zoom Level");

        MenuItem fitItem = new MenuItem("Fit to Window (Ctrl+0)");
        fitItem.setOnAction(e -> actions.zoomFit());
        MenuItem actualItem = new MenuItem("100% — Actual Size (Ctrl+1)");
        actualItem.setOnAction(e -> actions.zoomActualSize());
        zoomMenuButton.getItems().addAll(fitItem, actualItem, new SeparatorMenuItem());
        for (double preset : ZOOM_PRESETS) {
            int pct = (int) Math.round(preset * 100.0);
            MenuItem item = new MenuItem(pct + "%");
            item.setOnAction(e -> actions.zoomTo(preset));
            zoomMenuButton.getItems().add(item);
        }
    }

    private void configureTaskProgress() {
        Label taskMessageLabel = new Label();
        taskMessageLabel.getStyleClass().add("status-task-label");
        taskMessageLabel.textProperty().bind(context.taskRunner().messageProperty());

        ProgressBar progressBar = new ProgressBar(0.0);
        progressBar.getStyleClass().add("status-progress-bar");
        progressBar.progressProperty().bind(context.taskRunner().progressProperty());

        Button cancelButton = new Button("Cancel");
        cancelButton.getStyleClass().add("status-cancel-button");
        cancelButton.setTooltip(new Tooltip("Cancel running background task"));
        cancelButton.setAccessibleText("Cancel Background Task");
        cancelButton.setOnAction(e -> context.taskRunner().cancelCurrent());

        taskProgressBox.getStyleClass().add("status-task-box");
        taskProgressBox.setAlignment(Pos.CENTER_RIGHT);
        taskProgressBox.getChildren().addAll(taskMessageLabel, progressBar, cancelButton);
        taskProgressBox.visibleProperty().bind(context.taskRunner().runningProperty());
        taskProgressBox.managedProperty().bind(context.taskRunner().runningProperty());
    }

    private void setDocumentMetaVisible(boolean visible) {
        dimensionsLabel.setVisible(visible);
        dimensionsLabel.setManaged(visible);
        cursorCoordsLabel.setVisible(visible);
        cursorCoordsLabel.setManaged(visible);
        docSeparator.setVisible(visible);
        docSeparator.setManaged(visible);
    }

    private void unbindSession() {
        if (boundDocument != null) {
            boundDocument.removeListener(docListener);
            boundDocument = null;
        }
        if (boundSession != null) {
            boundSession.zoomProperty().removeListener(activeZoomListener);
            boundSession = null;
        }
    }

    private void onDocumentChanged(Rect dirty, Document.ChangeKind kind) {
        if (kind == Document.ChangeKind.STRUCTURE && boundDocument != null) {
            updateDimensionsText(boundDocument);
        }
    }

    private void updateDimensionsText(Document doc) {
        dimensionsLabel.setText(doc.width() + " x " + doc.height());
    }

    private void updateZoomText() {
        if (boundSession != null) {
            zoomMenuButton.setText(Math.round(boundSession.zoom() * 100.0) + "%");
        }
    }

    private static String formatStatusMessage(String message) {
        return (message == null || message.isBlank()) ? DEFAULT_STATUS_MESSAGE : message;
    }
}
