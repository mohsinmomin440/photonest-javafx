package com.photonest.ui.dialog;

import com.photonest.engine.Histogram;
import com.photonest.filter.adjust.CurvesFilter;
import com.photonest.filter.adjust.CurvesParams;
import com.photonest.filter.adjust.CurvesParams.ControlPoint;
import com.photonest.filter.adjust.LevelsParams.CurveChannel;
import com.photonest.ui.FilterPreviewSession;
import com.photonest.ui.panel.HistogramRenderer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Window;

/**
 * Interactive Curves adjustment dialog (PRD {@code A03}) with per-channel background histogram,
 * Fritsch-Carlson monotone spline rendering via {@link CurvesFilter#buildCurveLut(List)}, and
 * draggable control points for RGB, Red, Green, and Blue channels.
 */
public final class CurvesDialog extends Dialog<CurvesParams> {

    public static final int CURVE_SIZE = 256;
    private static final double HIT_RADIUS = 10.0;
    private static final Color PLOT_BG = Color.web("#181b20");
    private static final Color GRID_COLOR = Color.rgb(255, 255, 255, 0.11);
    private static final Color DIAG_COLOR = Color.rgb(255, 255, 255, 0.24);
    private static final Color HANDLE_ACCENT = Color.web("#3b82f6");

    private final FilterPreviewSession<CurvesParams> previewSession;
    private final FilterDialogSupport.Controls sharedControls;

    private final ComboBox<CurveChannel> channelCombo = new ComboBox<>();
    private final Canvas curveCanvas = new Canvas(CURVE_SIZE, CURVE_SIZE);
    private final Label pointReadoutLabel = new Label("Input: 0   Output: 0");
    private final Button removePointButton = new Button("Remove Point");

    private CurvesParams params = CurvesParams.defaults();
    private CurveChannel activeChannel = CurveChannel.RGB;
    private Histogram sourceHistogram = Histogram.empty();
    private int selectedIndex = 0;
    private int draggingIndex = -1;

    public CurvesDialog(Window owner, FilterPreviewSession<CurvesParams> previewSession) {
        this.previewSession = Objects.requireNonNull(previewSession, "previewSession");
        this.params = previewSession.initialParams();

        this.sharedControls = FilterDialogSupport.configureDialog(
                this,
                owner,
                "Curves",
                "Shape tonal response per channel with spline control points",
                previewSession,
                this::currentParams,
                enabled -> previewSession.requestPreview(currentParams(), enabled),
                this::resetAllChannels);

        configureControls();
        getDialogPane().setContent(buildContent());
        syncReadoutAndRemoveButton();
        redrawCurveCanvas();

        previewSession.computeSourceHistogramAsync(hist -> {
            this.sourceHistogram = hist != null ? hist : Histogram.empty();
            redrawCurveCanvas();
        });
    }

    public ComboBox<CurveChannel> channelCombo() {
        return channelCombo;
    }

    public Canvas curveCanvas() {
        return curveCanvas;
    }

    public Label pointReadoutLabel() {
        return pointReadoutLabel;
    }

    public Button removePointButton() {
        return removePointButton;
    }

    public CurvesParams currentParams() {
        return params;
    }

    public CheckBox previewCheckBox() {
        return sharedControls.previewCheckBox();
    }

    public Button resetButton() {
        return sharedControls.resetButton();
    }

    public Button applyButton() {
        return sharedControls.applyButton();
    }

    public Button cancelButton() {
        return sharedControls.cancelButton();
    }

    /** Adds a control point at {@code (x, y)} or updates an existing point at the same {@code x}. */
    public void addOrUpdatePoint(int x, int y) {
        int cx = Math.clamp(x, 0, 255);
        int cy = Math.clamp(y, 0, 255);
        List<ControlPoint> pts = new ArrayList<>(params.channel(activeChannel));
        int matchIdx = -1;
        for (int i = 0; i < pts.size(); i++) {
            if (pts.get(i).x() == cx) {
                matchIdx = i;
                break;
            }
        }
        ControlPoint next = new ControlPoint(cx, cy);
        if (matchIdx >= 0) {
            pts.set(matchIdx, next);
            selectedIndex = matchIdx;
        } else {
            pts.add(next);
            pts.sort(Comparator.comparingInt(ControlPoint::x));
            selectedIndex = pts.indexOf(next);
        }
        params = params.withChannel(activeChannel, pts);
        syncReadoutAndRemoveButton();
        redrawCurveCanvas();
        previewSession.requestPreview(params, sharedControls.previewCheckBox().isSelected());
    }

    /** Removes an interior control point at {@code idx}; endpoints remain anchored. */
    public void removePoint(int idx) {
        List<ControlPoint> pts = new ArrayList<>(params.channel(activeChannel));
        if (pts.size() <= 2 || idx <= 0 || idx >= pts.size() - 1) {
            return;
        }
        pts.remove(idx);
        selectedIndex = Math.clamp(idx - 1, 0, pts.size() - 1);
        params = params.withChannel(activeChannel, pts);
        syncReadoutAndRemoveButton();
        redrawCurveCanvas();
        previewSession.requestPreview(params, sharedControls.previewCheckBox().isSelected());
    }

    private void configureControls() {
        channelCombo.getItems().addAll(CurveChannel.values());
        channelCombo.getSelectionModel().select(CurveChannel.RGB);
        channelCombo.setCellFactory(lv -> new ChannelCell());
        channelCombo.setButtonCell(new ChannelCell());
        channelCombo.setMaxWidth(Double.MAX_VALUE);
        channelCombo.setTooltip(new Tooltip("Select master RGB or individual colour channel"));
        channelCombo.setAccessibleText("Curves Channel");
        channelCombo.valueProperty().addListener((obs, oldCh, newCh) -> {
            if (newCh != null && newCh != activeChannel) {
                activeChannel = newCh;
                draggingIndex = -1;
                selectedIndex = 0;
                syncReadoutAndRemoveButton();
                redrawCurveCanvas();
            }
        });

        curveCanvas.setFocusTraversable(true);
        curveCanvas.setAccessibleText("Tone Curve Editor");
        Tooltip.install(
                curveCanvas,
                new Tooltip("Click to add a point, drag to adjust, right-click or Delete to remove"));
        installCanvasMouseHandlers();
        curveCanvas.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DELETE || e.getCode() == KeyCode.BACK_SPACE) {
                removePoint(selectedIndex);
                e.consume();
            }
        });

        pointReadoutLabel.getStyleClass().add("dialog-hint");
        pointReadoutLabel.setTooltip(new Tooltip("Selected control point input and output values"));

        removePointButton.getStyleClass().add("filter-remove-point-button");
        removePointButton.setTooltip(new Tooltip("Remove selected interior control point (Delete)"));
        removePointButton.setAccessibleText("Remove Control Point");
        removePointButton.setOnAction(e -> removePoint(selectedIndex));
    }

    private VBox buildContent() {
        HBox channelRow = new HBox(10, new Label("Channel"), channelCombo);
        channelRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(channelCombo, Priority.ALWAYS);

        StackPane canvasFrame = new StackPane(curveCanvas);
        canvasFrame.getStyleClass().add("curves-canvas-frame");
        canvasFrame.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);

        Region readoutSpacer = new Region();
        HBox.setHgrow(readoutSpacer, Priority.ALWAYS);
        HBox pointBar = new HBox(10, pointReadoutLabel, readoutSpacer, removePointButton);
        pointBar.setAlignment(Pos.CENTER_LEFT);

        VBox content = new VBox(10, channelRow, canvasFrame, pointBar, sharedControls.footerBar());
        content.getStyleClass().addAll("dialog-content", "filter-dialog-content");
        content.setAlignment(Pos.CENTER);
        return content;
    }

    private void installCanvasMouseHandlers() {
        curveCanvas.setOnMousePressed(e -> {
            curveCanvas.requestFocus();
            List<ControlPoint> pts = params.channel(activeChannel);
            int hitIdx = findNearestPointIndex(pts, e.getX(), e.getY());
            if (e.getButton() == MouseButton.SECONDARY) {
                if (hitIdx > 0 && hitIdx < pts.size() - 1) {
                    removePoint(hitIdx);
                }
                return;
            }
            if (e.getButton() != MouseButton.PRIMARY) {
                return;
            }
            if (hitIdx >= 0) {
                selectedIndex = hitIdx;
                draggingIndex = hitIdx;
                syncReadoutAndRemoveButton();
                redrawCurveCanvas();
            } else {
                int cx = Math.clamp((int) Math.round(e.getX()), 0, 255);
                int cy = Math.clamp((int) Math.round(255.0 - e.getY()), 0, 255);
                addOrUpdatePoint(cx, cy);
                draggingIndex = selectedIndex;
            }
        });

        curveCanvas.setOnMouseDragged(e -> {
            if (draggingIndex < 0 || !e.isPrimaryButtonDown()) {
                return;
            }
            List<ControlPoint> pts = new ArrayList<>(params.channel(activeChannel));
            if (draggingIndex >= pts.size()) {
                return;
            }
            int minX = draggingIndex == 0 ? 0 : pts.get(draggingIndex - 1).x() + 1;
            int maxX = draggingIndex == pts.size() - 1 ? 255 : pts.get(draggingIndex + 1).x() - 1;
            int nx = minX <= maxX
                    ? Math.clamp((int) Math.round(e.getX()), minX, maxX)
                    : pts.get(draggingIndex).x();
            int ny = Math.clamp((int) Math.round(255.0 - e.getY()), 0, 255);
            pts.set(draggingIndex, new ControlPoint(nx, ny));
            params = params.withChannel(activeChannel, pts);
            syncReadoutAndRemoveButton();
            redrawCurveCanvas();
            previewSession.requestPreview(params, sharedControls.previewCheckBox().isSelected());
        });

        curveCanvas.setOnMouseReleased(e -> draggingIndex = -1);
    }

    private void resetAllChannels() {
        params = CurvesParams.defaults();
        draggingIndex = -1;
        selectedIndex = 0;
        syncReadoutAndRemoveButton();
        redrawCurveCanvas();
        previewSession.requestPreview(params, sharedControls.previewCheckBox().isSelected());
    }

    private void syncReadoutAndRemoveButton() {
        List<ControlPoint> pts = params.channel(activeChannel);
        selectedIndex = Math.clamp(selectedIndex, 0, pts.size() - 1);
        ControlPoint pt = pts.get(selectedIndex);
        pointReadoutLabel.setText("Input: " + pt.x() + "   Output: " + pt.y());
        boolean removable = pts.size() > 2 && selectedIndex > 0 && selectedIndex < pts.size() - 1;
        removePointButton.setDisable(!removable);
    }

    private void redrawCurveCanvas() {
        GraphicsContext gc = curveCanvas.getGraphicsContext2D();
        gc.setFill(PLOT_BG);
        gc.fillRect(0, 0, CURVE_SIZE, CURVE_SIZE);

        HistogramRenderer.drawHistogram(
                gc,
                CURVE_SIZE,
                CURVE_SIZE,
                0.0,
                0.0,
                0.0,
                sourceHistogram,
                HistogramRenderer.fromCurveChannel(activeChannel),
                true,
                true);

        gc.setStroke(GRID_COLOR);
        gc.setLineWidth(1.0);
        for (int g = 64; g < 256; g += 64) {
            double pos = g + 0.5;
            gc.strokeLine(pos, 0, pos, CURVE_SIZE);
            gc.strokeLine(0, pos, CURVE_SIZE, pos);
        }

        gc.setStroke(DIAG_COLOR);
        gc.setLineDashes(4.0, 4.0);
        gc.strokeLine(0, 255, 255, 0);
        gc.setLineDashes(null);

        List<ControlPoint> pts = params.channel(activeChannel);
        int[] lut = CurvesFilter.buildCurveLut(pts);
        Color curveColor = HistogramRenderer.channelAccentColor(activeChannel, true);
        gc.setStroke(curveColor);
        gc.setLineWidth(1.8);
        gc.beginPath();
        for (int i = 0; i < 256; i++) {
            double x = i;
            double y = 255.0 - lut[i];
            if (i == 0) {
                gc.moveTo(x, y);
            } else {
                gc.lineTo(x, y);
            }
        }
        gc.stroke();

        for (int i = 0; i < pts.size(); i++) {
            ControlPoint pt = pts.get(i);
            double hx = pt.x();
            double hy = 255.0 - pt.y();
            boolean selected = i == selectedIndex;
            double r = selected ? 4.5 : 3.5;
            gc.setFill(selected ? HANDLE_ACCENT : PLOT_BG);
            gc.fillOval(hx - r, hy - r, r * 2.0, r * 2.0);
            gc.setStroke(selected ? Color.WHITE : curveColor);
            gc.setLineWidth(1.5);
            gc.strokeOval(hx - r, hy - r, r * 2.0, r * 2.0);
        }
    }

    private static int findNearestPointIndex(List<ControlPoint> pts, double mx, double my) {
        int bestIdx = -1;
        double bestDist = HIT_RADIUS;
        for (int i = 0; i < pts.size(); i++) {
            ControlPoint pt = pts.get(i);
            double dist = Math.hypot(pt.x() - mx, (255.0 - pt.y()) - my);
            if (dist <= bestDist) {
                bestDist = dist;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private static final class ChannelCell extends ListCell<CurveChannel> {
        @Override
        protected void updateItem(CurveChannel item, boolean empty) {
            super.updateItem(item, empty);
            setText(empty || item == null ? null : item.displayName());
        }
    }
}
