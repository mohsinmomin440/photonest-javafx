package com.photonest.ui.dialog;

import java.util.Objects;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Window;

/**
 * Modal dialog for {@code Edit -> Fill...} choosing fill source colour and opacity.
 */
public final class FillDialog extends Dialog<FillDialog.Result> {

    public enum Source {
        FOREGROUND("Foreground Color"),
        BACKGROUND("Background Color"),
        WHITE("White"),
        BLACK("Black"),
        CUSTOM("Custom Color");

        private final String displayName;

        Source(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public record Result(int fillArgb, double opacity) {}

    private final int foregroundArgb;
    private final int backgroundArgb;

    private final ComboBox<Source> sourceCombo = new ComboBox<>();
    private final ColorPicker colorPicker = new ColorPicker(Color.WHITE);
    private final Slider opacitySlider = new Slider(1.0, 100.0, 100.0);
    private final Label opacityValueLabel = new Label("100%");
    private final ButtonType fillButtonType = new ButtonType("Fill", ButtonData.OK_DONE);
    private final Button fillButton;

    private boolean syncingColor;

    public FillDialog(Window owner, int foregroundArgb, int backgroundArgb) {
        this.foregroundArgb = foregroundArgb;
        this.backgroundArgb = backgroundArgb;

        if (owner != null) {
            initOwner(owner);
        }
        setTitle("Fill");
        setHeaderText("Fill active layer or selection");
        setResizable(false);

        getDialogPane().getStyleClass().add("photonest-dialog");
        getDialogPane().getButtonTypes().addAll(fillButtonType, ButtonType.CANCEL);

        this.fillButton = (Button) getDialogPane().lookupButton(fillButtonType);
        fillButton.setDefaultButton(true);
        fillButton.setTooltip(new Tooltip("Fill active layer inside current selection"));
        fillButton.setAccessibleText("Fill");

        Button cancelButton = (Button) getDialogPane().lookupButton(ButtonType.CANCEL);
        cancelButton.setTooltip(new Tooltip("Cancel fill"));
        cancelButton.setAccessibleText("Cancel");

        configureControls();
        getDialogPane().setContent(buildContent());

        setResultConverter(buttonType -> buttonType == fillButtonType ? buildResult() : null);
    }

    public ComboBox<Source> sourceCombo() {
        return sourceCombo;
    }

    public ColorPicker colorPicker() {
        return colorPicker;
    }

    public Slider opacitySlider() {
        return opacitySlider;
    }

    public Label opacityValueLabel() {
        return opacityValueLabel;
    }

    public Button fillButton() {
        return fillButton;
    }

    public Result buildResult() {
        Source src = Objects.requireNonNullElse(sourceCombo.getValue(), Source.FOREGROUND);
        int argb = switch (src) {
            case FOREGROUND -> foregroundArgb;
            case BACKGROUND -> backgroundArgb;
            case WHITE -> 0xFFFFFFFF;
            case BLACK -> 0xFF000000;
            case CUSTOM -> NewDocumentDialog.toArgb(colorPicker.getValue());
        };
        double opacity = Math.clamp(Math.round(opacitySlider.getValue()) / 100.0, 0.01, 1.0);
        return new Result(argb, opacity);
    }

    private void configureControls() {
        sourceCombo.getItems().addAll(Source.values());
        sourceCombo.getSelectionModel().select(Source.FOREGROUND);
        sourceCombo.setMaxWidth(Double.MAX_VALUE);
        sourceCombo.setTooltip(new Tooltip("Choose fill colour source"));
        sourceCombo.setAccessibleText("Fill Source");
        sourceCombo.valueProperty().addListener((obs, oldVal, newVal) -> syncColorPreview(newVal));

        colorPicker.setTooltip(new Tooltip("Choose custom fill colour"));
        colorPicker.setAccessibleText("Custom Fill Color");
        colorPicker.disableProperty().bind(sourceCombo.valueProperty().isNotEqualTo(Source.CUSTOM));
        colorPicker.setOnAction(e -> {
            if (!syncingColor && sourceCombo.getValue() != Source.CUSTOM) {
                sourceCombo.getSelectionModel().select(Source.CUSTOM);
            }
        });

        opacitySlider.setBlockIncrement(5.0);
        opacitySlider.setTooltip(new Tooltip("Fill opacity (1% to 100%)"));
        opacitySlider.setAccessibleText("Fill Opacity");
        opacitySlider.valueProperty().addListener((obs, oldVal, newVal) ->
                opacityValueLabel.setText(Math.round(newVal.doubleValue()) + "%"));
        opacityValueLabel.getStyleClass().add("dialog-value-label");

        syncColorPreview(Source.FOREGROUND);
    }

    private VBox buildContent() {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("dialog-grid");

        HBox opacityRow = new HBox(10, opacitySlider, opacityValueLabel);
        opacityRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(opacitySlider, Priority.ALWAYS);

        grid.add(new Label("Contents"), 0, 0);
        grid.add(sourceCombo, 1, 0);
        grid.add(new Label("Custom Color"), 0, 1);
        grid.add(colorPicker, 1, 1);
        grid.add(new Label("Opacity"), 0, 2);
        grid.add(opacityRow, 1, 2);

        GridPane.setHgrow(sourceCombo, Priority.ALWAYS);
        GridPane.setHgrow(colorPicker, Priority.ALWAYS);
        GridPane.setHgrow(opacityRow, Priority.ALWAYS);

        VBox content = new VBox(10, grid);
        content.getStyleClass().add("dialog-content");
        return content;
    }

    private void syncColorPreview(Source source) {
        if (source == null || source == Source.CUSTOM) {
            return;
        }
        int argb = switch (source) {
            case FOREGROUND -> foregroundArgb;
            case BACKGROUND -> backgroundArgb;
            case WHITE -> 0xFFFFFFFF;
            case BLACK -> 0xFF000000;
            case CUSTOM -> 0xFFFFFFFF;
        };
        syncingColor = true;
        try {
            colorPicker.setValue(argbToColor(argb));
        } finally {
            syncingColor = false;
        }
    }

    private static Color argbToColor(int argb) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        return Color.rgb(r, g, b, a / 255.0);
    }
}
