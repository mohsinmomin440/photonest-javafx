package com.photonest.ui.dialog;

import com.photonest.engine.Histogram;
import com.photonest.filter.adjust.LevelsParams;
import com.photonest.filter.adjust.LevelsParams.ChannelLevels;
import com.photonest.filter.adjust.LevelsParams.CurveChannel;
import com.photonest.ui.FilterPreviewSession;
import java.util.Locale;
import java.util.Objects;
import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.Slider;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Modal Levels adjustment dialog (PRD {@code A02}) with per-channel histogram visualization,
 * interactive input black/gamma/white markers, and output black/white ramp controls.
 */
public final class LevelsDialog extends Dialog<LevelsParams> {

    private enum DragHandle {
        NONE,
        IN_BLACK,
        GAMMA,
        IN_WHITE,
        OUT_BLACK,
        OUT_WHITE
    }

    private final FilterPreviewSession<LevelsParams> previewSession;
    private final FilterDialogSupport.Controls sharedControls;

    private final ComboBox<CurveChannel> channelCombo = new ComboBox<>();
    private final Canvas histogramCanvas =
            new Canvas(LevelsGraphRenderer.GRAPH_WIDTH, LevelsGraphRenderer.HISTOGRAM_HEIGHT);
    private final Canvas outputRampCanvas =
            new Canvas(LevelsGraphRenderer.GRAPH_WIDTH, LevelsGraphRenderer.RAMP_HEIGHT);

    private final Slider inBlackSlider = new Slider(0.0, 254.0, 0.0);
    private final Slider gammaSlider = new Slider(ChannelLevels.MIN_GAMMA, ChannelLevels.MAX_GAMMA, 1.0);
    private final Slider inWhiteSlider = new Slider(1.0, 255.0, 255.0);
    private final Slider outBlackSlider = new Slider(0.0, 255.0, 0.0);
    private final Slider outWhiteSlider = new Slider(0.0, 255.0, 255.0);

    private final Label inBlackValueLabel = new Label("0");
    private final Label gammaValueLabel = new Label("1.00");
    private final Label inWhiteValueLabel = new Label("255");
    private final Label outBlackValueLabel = new Label("0");
    private final Label outWhiteValueLabel = new Label("255");

    private LevelsParams params = LevelsParams.defaults();
    private CurveChannel activeChannel = CurveChannel.RGB;
    private Histogram sourceHistogram = Histogram.empty();
    private DragHandle activeDrag = DragHandle.NONE;
    private boolean updatingControls;

    public LevelsDialog(Window owner, FilterPreviewSession<LevelsParams> previewSession) {
        this.previewSession = Objects.requireNonNull(previewSession, "previewSession");
        this.params = previewSession.initialParams();

        this.sharedControls = FilterDialogSupport.configureDialog(
                this,
                owner,
                "Levels",
                "Adjust tonal range, midtone gamma, and output levels",
                previewSession,
                this::currentParams,
                enabled -> previewSession.requestPreview(currentParams(), enabled),
                this::resetAllChannels);

        configureControls();
        getDialogPane().setContent(buildContent());
        syncControlsFromChannel();
        redrawGraphs();

        previewSession.computeSourceHistogramAsync(hist -> {
            this.sourceHistogram = hist != null ? hist : Histogram.empty();
            redrawGraphs();
        });
    }

    public ComboBox<CurveChannel> channelCombo() {
        return channelCombo;
    }

    public Canvas histogramCanvas() {
        return histogramCanvas;
    }

    public Canvas outputRampCanvas() {
        return outputRampCanvas;
    }

    public Slider inBlackSlider() {
        return inBlackSlider;
    }

    public Slider gammaSlider() {
        return gammaSlider;
    }

    public Slider inWhiteSlider() {
        return inWhiteSlider;
    }

    public Slider outBlackSlider() {
        return outBlackSlider;
    }

    public Slider outWhiteSlider() {
        return outWhiteSlider;
    }

    public Histogram sourceHistogram() {
        return sourceHistogram;
    }

    public LevelsParams currentParams() {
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

    private void configureControls() {
        channelCombo.getItems().addAll(CurveChannel.values());
        channelCombo.getSelectionModel().select(CurveChannel.RGB);
        channelCombo.setCellFactory(lv -> new ChannelCell());
        channelCombo.setButtonCell(new ChannelCell());
        channelCombo.setMaxWidth(Double.MAX_VALUE);
        channelCombo.setTooltip(new Tooltip("Select master RGB or individual colour channel"));
        channelCombo.setAccessibleText("Levels Channel");
        channelCombo.valueProperty().addListener((obs, oldCh, newCh) -> {
            if (newCh != null && newCh != activeChannel) {
                activeChannel = newCh;
                syncControlsFromChannel();
                redrawGraphs();
            }
        });

        configureIntSlider(inBlackSlider, inBlackValueLabel, "Input Black Point (0 to 254)", v -> onInputBoundChanged(true, v));
        configureIntSlider(inWhiteSlider, inWhiteValueLabel, "Input White Point (1 to 255)", v -> onInputBoundChanged(false, v));
        configureIntSlider(outBlackSlider, outBlackValueLabel, "Output Black Level (0 to 255)", v -> onOutputChanged(outBlackValueLabel, v));
        configureIntSlider(outWhiteSlider, outWhiteValueLabel, "Output White Level (0 to 255)", v -> onOutputChanged(outWhiteValueLabel, v));

        gammaSlider.setBlockIncrement(0.05);
        gammaSlider.setTooltip(new Tooltip("Midtone Gamma (0.10 to 9.99)"));
        gammaSlider.setAccessibleText("Midtone Gamma");
        gammaValueLabel.getStyleClass().addAll("dialog-value-label", "filter-value-label");
        gammaValueLabel.setMinWidth(Region.USE_PREF_SIZE);
        gammaSlider.valueProperty().addListener((obs, o, n) -> onGammaChanged(n.doubleValue()));

        Tooltip.install(histogramCanvas, new Tooltip("Drag black, gamma, or white markers to adjust input levels"));
        histogramCanvas.setAccessibleText("Input Levels Histogram");
        installHistogramMouseHandlers();

        Tooltip.install(outputRampCanvas, new Tooltip("Drag black or white markers to constrain output levels"));
        outputRampCanvas.setAccessibleText("Output Levels Ramp");
        installOutputRampMouseHandlers();
    }

    private VBox buildContent() {
        HBox channelRow = new HBox(10, new Label("Channel"), channelCombo);
        channelRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(channelCombo, Priority.ALWAYS);

        StackPane histFrame = new StackPane(histogramCanvas);
        histFrame.getStyleClass().add("levels-canvas-frame");

        StackPane rampFrame = new StackPane(outputRampCanvas);
        rampFrame.getStyleClass().add("levels-canvas-frame");

        GridPane grid = new GridPane();
        grid.getStyleClass().add("dialog-grid");
        ColumnConstraints labelCol = new ColumnConstraints();
        labelCol.setMinWidth(95.0);
        ColumnConstraints sliderCol = new ColumnConstraints();
        sliderCol.setHgrow(Priority.ALWAYS);
        grid.getColumnConstraints().addAll(labelCol, sliderCol);

        addSliderRow(grid, 0, "Input Black", inBlackSlider, inBlackValueLabel);
        addSliderRow(grid, 1, "Gamma", gammaSlider, gammaValueLabel);
        addSliderRow(grid, 2, "Input White", inWhiteSlider, inWhiteValueLabel);
        addSliderRow(grid, 3, "Output Black", outBlackSlider, outBlackValueLabel);
        addSliderRow(grid, 4, "Output White", outWhiteSlider, outWhiteValueLabel);

        VBox content = new VBox(10, channelRow, histFrame, rampFrame, grid, sharedControls.footerBar());
        content.getStyleClass().addAll("dialog-content", "filter-dialog-content");
        return content;
    }

    private static void addSliderRow(GridPane grid, int row, String label, Slider slider, Label valueLabel) {
        Label nameLabel = new Label(label);
        nameLabel.getStyleClass().add("panel-field-label");
        HBox rowBox = new HBox(10, slider, valueLabel);
        rowBox.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(slider, Priority.ALWAYS);
        grid.add(nameLabel, 0, row);
        grid.add(rowBox, 1, row);
    }

    private static void configureIntSlider(
            Slider slider, Label valueLabel, String tooltipText, java.util.function.DoubleConsumer onChanged) {
        slider.setBlockIncrement(1.0);
        slider.setTooltip(new Tooltip(tooltipText));
        slider.setAccessibleText(tooltipText);
        valueLabel.getStyleClass().addAll("dialog-value-label", "filter-value-label");
        valueLabel.setMinWidth(Region.USE_PREF_SIZE);
        slider.valueProperty().addListener((obs, o, n) -> onChanged.accept(n.doubleValue()));
    }

    private void onInputBoundChanged(boolean blackChanged, double raw) {
        int val = blackChanged
                ? (int) Math.clamp(Math.round(raw), 0L, 254L)
                : (int) Math.clamp(Math.round(raw), 1L, 255L);
        (blackChanged ? inBlackValueLabel : inWhiteValueLabel).setText(Integer.toString(val));
        if (updatingControls) {
            return;
        }
        int peerVal = (int) Math.clamp(
                Math.round((blackChanged ? inWhiteSlider : inBlackSlider).getValue()),
                blackChanged ? 1L : 0L,
                blackChanged ? 255L : 254L);
        boolean conflict = blackChanged ? val >= peerVal : val <= peerVal;
        if (conflict) {
            int nudged = blackChanged ? Math.min(255, val + 1) : Math.max(0, val - 1);
            updatingControls = true;
            try {
                (blackChanged ? inWhiteSlider : inBlackSlider).setValue(nudged);
                (blackChanged ? inWhiteValueLabel : inBlackValueLabel).setText(Integer.toString(nudged));
            } finally {
                updatingControls = false;
            }
        }
        commitControlsToParams();
    }

    private void onGammaChanged(double raw) {
        double clamped = Math.clamp(raw, ChannelLevels.MIN_GAMMA, ChannelLevels.MAX_GAMMA);
        gammaValueLabel.setText(String.format(Locale.ROOT, "%.2f", clamped));
        if (!updatingControls) {
            commitControlsToParams();
        }
    }

    private void onOutputChanged(Label targetLabel, double raw) {
        int val = (int) Math.clamp(Math.round(raw), 0L, 255L);
        targetLabel.setText(Integer.toString(val));
        if (!updatingControls) {
            commitControlsToParams();
        }
    }

    private void commitControlsToParams() {
        int inB = (int) Math.clamp(Math.round(inBlackSlider.getValue()), 0L, 254L);
        int inW = (int) Math.clamp(Math.round(inWhiteSlider.getValue()), inB + 1L, 255L);
        double gamma = Math.clamp(gammaSlider.getValue(), ChannelLevels.MIN_GAMMA, ChannelLevels.MAX_GAMMA);
        int outB = (int) Math.clamp(Math.round(outBlackSlider.getValue()), 0L, 255L);
        int outW = (int) Math.clamp(Math.round(outWhiteSlider.getValue()), 0L, 255L);
        ChannelLevels updated = new ChannelLevels(inB, gamma, inW, outB, outW);
        params = params.withChannel(activeChannel, updated);
        redrawGraphs();
        previewSession.requestPreview(params, sharedControls.previewCheckBox().isSelected());
    }

    private void syncControlsFromChannel() {
        ChannelLevels levels = params.channel(activeChannel);
        updatingControls = true;
        try {
            inBlackSlider.setValue(levels.inBlack());
            gammaSlider.setValue(levels.gamma());
            inWhiteSlider.setValue(levels.inWhite());
            outBlackSlider.setValue(levels.outBlack());
            outWhiteSlider.setValue(levels.outWhite());
            inBlackValueLabel.setText(Integer.toString(levels.inBlack()));
            gammaValueLabel.setText(String.format(Locale.ROOT, "%.2f", levels.gamma()));
            inWhiteValueLabel.setText(Integer.toString(levels.inWhite()));
            outBlackValueLabel.setText(Integer.toString(levels.outBlack()));
            outWhiteValueLabel.setText(Integer.toString(levels.outWhite()));
        } finally {
            updatingControls = false;
        }
    }

    private void resetAllChannels() {
        params = LevelsParams.defaults();
        syncControlsFromChannel();
        redrawGraphs();
        previewSession.requestPreview(params, sharedControls.previewCheckBox().isSelected());
    }

    private void installHistogramMouseHandlers() {
        histogramCanvas.setOnMousePressed(e -> {
            if (e.getButton() != MouseButton.PRIMARY) {
                return;
            }
            int hit = LevelsGraphRenderer.hitTestInputHandle(e.getX(), params.channel(activeChannel));
            activeDrag = hit == 0 ? DragHandle.IN_BLACK : (hit == 2 ? DragHandle.IN_WHITE : DragHandle.GAMMA);
            updateInputHandleAtX(e.getX());
        });
        histogramCanvas.setOnMouseDragged(e -> {
            if (e.isPrimaryButtonDown()) {
                updateInputHandleAtX(e.getX());
            }
        });
        histogramCanvas.setOnMouseReleased(e -> activeDrag = DragHandle.NONE);
    }

    private void installOutputRampMouseHandlers() {
        outputRampCanvas.setOnMousePressed(e -> {
            if (e.getButton() != MouseButton.PRIMARY) {
                return;
            }
            activeDrag = LevelsGraphRenderer.hitTestOutputIsBlack(e.getX(), params.channel(activeChannel))
                    ? DragHandle.OUT_BLACK
                    : DragHandle.OUT_WHITE;
            updateOutputHandleAtX(e.getX());
        });
        outputRampCanvas.setOnMouseDragged(e -> {
            if (e.isPrimaryButtonDown()) {
                updateOutputHandleAtX(e.getX());
            }
        });
        outputRampCanvas.setOnMouseReleased(e -> activeDrag = DragHandle.NONE);
    }

    private void updateInputHandleAtX(double x) {
        ChannelLevels ch = params.channel(activeChannel);
        double val = LevelsGraphRenderer.xToValue(x);
        switch (activeDrag) {
            case IN_BLACK -> inBlackSlider.setValue(Math.clamp(Math.round(val), 0, ch.inWhite() - 1));
            case IN_WHITE -> inWhiteSlider.setValue(Math.clamp(Math.round(val), ch.inBlack() + 1, 255));
            case GAMMA -> {
                double span = Math.max(1.0, ch.inWhite() - ch.inBlack());
                double t = Math.clamp((val - ch.inBlack()) / span, 0.02, 0.98);
                double gamma = Math.clamp(Math.log(t) / Math.log(0.5), ChannelLevels.MIN_GAMMA, ChannelLevels.MAX_GAMMA);
                gammaSlider.setValue(gamma);
            }
            default -> {
                // Ignore non-input handles.
            }
        }
    }

    private void updateOutputHandleAtX(double x) {
        int val = (int) Math.clamp(Math.round(LevelsGraphRenderer.xToValue(x)), 0L, 255L);
        if (activeDrag == DragHandle.OUT_BLACK) {
            outBlackSlider.setValue(val);
        } else if (activeDrag == DragHandle.OUT_WHITE) {
            outWhiteSlider.setValue(val);
        }
    }

    private void redrawGraphs() {
        ChannelLevels levels = params.channel(activeChannel);
        LevelsGraphRenderer.drawHistogramCanvas(histogramCanvas, sourceHistogram, activeChannel, levels);
        LevelsGraphRenderer.drawOutputRampCanvas(outputRampCanvas, activeChannel, levels);
    }

    private static final class ChannelCell extends ListCell<CurveChannel> {
        @Override
        protected void updateItem(CurveChannel item, boolean empty) {
            super.updateItem(item, empty);
            setText(empty || item == null ? null : item.displayName());
        }
    }
}
