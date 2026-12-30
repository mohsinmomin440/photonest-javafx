package com.photonest.ui.dialog;

import com.photonest.core.LayerStyle;
import java.util.Optional;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.control.Spinner;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Window;

/**
 * Modal dialog for editing non-destructive {@link LayerStyle} (drop shadow, stroke, outer glow)
 * with live canvas preview, Reset, Cancel, and OK.
 */
public final class LayerStyleDialog extends Dialog<LayerStyle> {

    private final CheckBox shadowCheck;
    private final ColorPicker shadowColor;
    private final Spinner<Integer> shadowOpacity;
    private final Spinner<Integer> shadowOffsetX;
    private final Spinner<Integer> shadowOffsetY;
    private final Spinner<Integer> shadowRadius;

    private final CheckBox strokeCheck;
    private final ColorPicker strokeColor;
    private final Spinner<Integer> strokeSize;

    private final CheckBox glowCheck;
    private final ColorPicker glowColor;
    private final Spinner<Integer> glowOpacity;
    private final Spinner<Integer> glowRadius;

    private final CheckBox previewCheck = new CheckBox("Preview");
    private final Consumer<LayerStyle> onPreview;

    private LayerStyleDialog(Window owner, LayerStyle initial, Consumer<LayerStyle> onPreview) {
        this.onPreview = onPreview;
        LayerStyle seed = initial != null ? initial : LayerStyle.NONE;
        if (owner != null) {
            initOwner(owner);
        }
        setTitle("Layer Style");
        setHeaderText("Non-destructive Drop Shadow, Stroke, and Outer Glow");

        shadowCheck = new CheckBox("Drop Shadow");
        shadowCheck.setSelected(seed.dropShadowEnabled());
        shadowColor = new ColorPicker(toFxColor(seed.shadowColorArgb()));
        shadowOpacity = new Spinner<>(0, 100, (int) Math.round(seed.shadowOpacity() * 100));
        shadowOffsetX = new Spinner<>(-200, 200, seed.shadowOffsetX());
        shadowOffsetY = new Spinner<>(-200, 200, seed.shadowOffsetY());
        shadowRadius = new Spinner<>(0, 100, seed.shadowRadius());

        strokeCheck = new CheckBox("Stroke");
        strokeCheck.setSelected(seed.strokeEnabled());
        strokeColor = new ColorPicker(toFxColor(seed.strokeColorArgb()));
        strokeSize = new Spinner<>(1, 50, seed.strokeSize());

        glowCheck = new CheckBox("Outer Glow");
        glowCheck.setSelected(seed.glowEnabled());
        glowColor = new ColorPicker(toFxColor(seed.glowColorArgb()));
        glowOpacity = new Spinner<>(0, 100, (int) Math.round(seed.glowOpacity() * 100));
        glowRadius = new Spinner<>(0, 100, seed.glowRadius());

        previewCheck.setSelected(true);

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(8);
        grid.setPadding(new Insets(0, 0, 6, 0));

        int row = 0;
        grid.add(shadowCheck, 0, row++, 2, 1);
        grid.add(new Label("Shadow Colour:"), 0, row);
        grid.add(shadowColor, 1, row++);
        grid.add(new Label("Shadow Opacity (%):"), 0, row);
        grid.add(shadowOpacity, 1, row++);
        grid.add(new Label("Offset X / Y:"), 0, row);
        grid.add(shadowOffsetX, 1, row);
        grid.add(shadowOffsetY, 2, row++);
        grid.add(new Label("Shadow Radius:"), 0, row);
        grid.add(shadowRadius, 1, row++);

        grid.add(new Separator(), 0, row++, 3, 1);
        grid.add(strokeCheck, 0, row++, 2, 1);
        grid.add(new Label("Stroke Colour:"), 0, row);
        grid.add(strokeColor, 1, row++);
        grid.add(new Label("Stroke Size (px):"), 0, row);
        grid.add(strokeSize, 1, row++);

        grid.add(new Separator(), 0, row++, 3, 1);
        grid.add(glowCheck, 0, row++, 2, 1);
        grid.add(new Label("Glow Colour:"), 0, row);
        grid.add(glowColor, 1, row++);
        grid.add(new Label("Glow Opacity (%):"), 0, row);
        grid.add(glowOpacity, 1, row++);
        grid.add(new Label("Glow Radius:"), 0, row);
        grid.add(glowRadius, 1, row++);

        VBox content = new VBox(8, grid, previewCheck);
        content.setPadding(new Insets(16, 16, 6, 16));
        getDialogPane().setContent(content);
        getDialogPane().getStyleClass().add("layer-style-dialog");

        ButtonType resetType = new ButtonType("Reset", ButtonData.LEFT);
        getDialogPane().getButtonTypes().addAll(resetType, ButtonType.CANCEL, ButtonType.OK);
        getDialogPane().lookupButton(resetType).addEventFilter(javafx.event.ActionEvent.ACTION, ev -> {
            ev.consume();
            applyToControls(LayerStyle.NONE);
            firePreview(seed);
        });

        wirePreviewListeners(seed);

        setResultConverter(btn -> btn == ButtonType.OK ? buildStyle() : null);
    }

    public static Optional<LayerStyle> prompt(
            Window owner, LayerStyle initial, Consumer<LayerStyle> onPreview) {
        LayerStyleDialog dialog = new LayerStyleDialog(owner, initial, onPreview);
        return dialog.showAndWait();
    }

    private void wirePreviewListeners(LayerStyle original) {
        Runnable trigger = () -> firePreview(original);
        shadowCheck.selectedProperty().addListener((o, a, b) -> trigger.run());
        shadowColor.valueProperty().addListener((o, a, b) -> trigger.run());
        shadowOpacity.valueProperty().addListener((o, a, b) -> trigger.run());
        shadowOffsetX.valueProperty().addListener((o, a, b) -> trigger.run());
        shadowOffsetY.valueProperty().addListener((o, a, b) -> trigger.run());
        shadowRadius.valueProperty().addListener((o, a, b) -> trigger.run());
        strokeCheck.selectedProperty().addListener((o, a, b) -> trigger.run());
        strokeColor.valueProperty().addListener((o, a, b) -> trigger.run());
        strokeSize.valueProperty().addListener((o, a, b) -> trigger.run());
        glowCheck.selectedProperty().addListener((o, a, b) -> trigger.run());
        glowColor.valueProperty().addListener((o, a, b) -> trigger.run());
        glowOpacity.valueProperty().addListener((o, a, b) -> trigger.run());
        glowRadius.valueProperty().addListener((o, a, b) -> trigger.run());
        previewCheck.selectedProperty().addListener((o, a, b) -> trigger.run());
    }

    private void firePreview(LayerStyle original) {
        if (onPreview != null) {
            onPreview.accept(previewCheck.isSelected() ? buildStyle() : original);
        }
    }

    private void applyToControls(LayerStyle s) {
        shadowCheck.setSelected(s.dropShadowEnabled());
        shadowColor.setValue(toFxColor(s.shadowColorArgb()));
        shadowOpacity.getValueFactory().setValue((int) Math.round(s.shadowOpacity() * 100));
        shadowOffsetX.getValueFactory().setValue(s.shadowOffsetX());
        shadowOffsetY.getValueFactory().setValue(s.shadowOffsetY());
        shadowRadius.getValueFactory().setValue(s.shadowRadius());
        strokeCheck.setSelected(s.strokeEnabled());
        strokeColor.setValue(toFxColor(s.strokeColorArgb()));
        strokeSize.getValueFactory().setValue(s.strokeSize());
        glowCheck.setSelected(s.glowEnabled());
        glowColor.setValue(toFxColor(s.glowColorArgb()));
        glowOpacity.getValueFactory().setValue((int) Math.round(s.glowOpacity() * 100));
        glowRadius.getValueFactory().setValue(s.glowRadius());
    }

    private LayerStyle buildStyle() {
        return new LayerStyle(
                shadowCheck.isSelected(),
                toArgb(shadowColor.getValue()),
                shadowOpacity.getValue() / 100.0,
                shadowOffsetX.getValue(),
                shadowOffsetY.getValue(),
                shadowRadius.getValue(),
                strokeCheck.isSelected(),
                toArgb(strokeColor.getValue()),
                strokeSize.getValue(),
                glowCheck.isSelected(),
                toArgb(glowColor.getValue()),
                glowOpacity.getValue() / 100.0,
                glowRadius.getValue());
    }

    private static Color toFxColor(int argb) {
        return Color.rgb((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF, ((argb >>> 24) & 0xFF) / 255.0);
    }

    private static int toArgb(Color c) {
        int a = (int) Math.round(c.getOpacity() * 255.0);
        int r = (int) Math.round(c.getRed() * 255.0);
        int g = (int) Math.round(c.getGreen() * 255.0);
        int b = (int) Math.round(c.getBlue() * 255.0);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
