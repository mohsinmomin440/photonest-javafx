package com.photonest.ui.panel;

import com.photonest.session.EditorContext;
import com.photonest.ui.Icons;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.OptionalInt;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;

/**
 * Right-hand Colour panel displaying Foreground and Background previews, Swap ({@code X}) / Reset
 * ({@code D}) controls, RGB sliders, Hex input, and quick swatch chips bound to {@link EditorContext}.
 */
public final class ColorPanel extends VBox {

    public static final List<String> QUICK_SWATCHES = List.of(
            "#000000",
            "#FFFFFF",
            "#EF4444",
            "#F59E0B",
            "#10B981",
            "#3B82F6",
            "#8B5CF6",
            "#EC4899");

    private final EditorContext context;

    private final ToggleGroup slotGroup = new ToggleGroup();
    private final ToggleButton fgToggleButton = new ToggleButton("FG");
    private final ToggleButton bgToggleButton = new ToggleButton("BG");
    private final Rectangle fgPreviewRect = new Rectangle(16, 16);
    private final Rectangle bgPreviewRect = new Rectangle(16, 16);
    private final Button swapButton = new Button();
    private final Button resetButton = new Button();
    private final TextField hexField = new TextField();

    private final Slider redSlider = new Slider(0.0, 255.0, 0.0);
    private final Slider greenSlider = new Slider(0.0, 255.0, 0.0);
    private final Slider blueSlider = new Slider(0.0, 255.0, 0.0);
    private final Label redValueLabel = new Label("0");
    private final Label greenValueLabel = new Label("0");
    private final Label blueValueLabel = new Label("0");

    private final List<Button> swatchButtons = new ArrayList<>();

    private boolean editingForeground = true;
    private boolean updatingFromModel;
    private boolean updatingFromSlider;
    private boolean updatingFromHex;
    private boolean disposed;

    private final ChangeListener<Number> fgListener = (obs, oldVal, newVal) -> syncFromModel();
    private final ChangeListener<Number> bgListener = (obs, oldVal, newVal) -> syncFromModel();

    public ColorPanel(EditorContext context) {
        this.context = Objects.requireNonNull(context, "context");

        getStyleClass().add("color-panel");
        setMinWidth(240.0);
        setPrefWidth(280.0);

        Label header = new Label("Color");
        header.getStyleClass().add("panel-header");
        HBox headerBar = new HBox(header);
        headerBar.getStyleClass().add("panel-header-bar");

        VBox content = new VBox(7, buildPreviewAndHexRow(), buildRgbGrid(), buildQuickSwatches());
        content.getStyleClass().add("color-panel-body");

        getChildren().addAll(headerBar, content);

        context.foregroundArgbProperty().addListener(fgListener);
        context.backgroundArgbProperty().addListener(bgListener);

        syncFromModel();
    }

    public boolean isEditingForeground() {
        return editingForeground;
    }

    public void selectSlot(boolean foreground) {
        if (this.editingForeground != foreground) {
            this.editingForeground = foreground;
            slotGroup.selectToggle(foreground ? fgToggleButton : bgToggleButton);
            syncFromModel();
        }
    }

    public ToggleButton fgToggleButton() {
        return fgToggleButton;
    }

    public ToggleButton bgToggleButton() {
        return bgToggleButton;
    }

    public Button swapButton() {
        return swapButton;
    }

    public Button resetButton() {
        return resetButton;
    }

    public Slider redSlider() {
        return redSlider;
    }

    public Slider greenSlider() {
        return greenSlider;
    }

    public Slider blueSlider() {
        return blueSlider;
    }

    public Label redValueLabel() {
        return redValueLabel;
    }

    public Label greenValueLabel() {
        return greenValueLabel;
    }

    public Label blueValueLabel() {
        return blueValueLabel;
    }

    public TextField hexField() {
        return hexField;
    }

    public List<Button> swatchButtons() {
        return Collections.unmodifiableList(swatchButtons);
    }

    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        context.foregroundArgbProperty().removeListener(fgListener);
        context.backgroundArgbProperty().removeListener(bgListener);
    }

    private HBox buildPreviewAndHexRow() {
        configureSlotToggle(fgToggleButton, fgPreviewRect, "Foreground colour (click to edit)", "Foreground Colour");
        configureSlotToggle(bgToggleButton, bgPreviewRect, "Background colour (click to edit)", "Background Colour");
        fgToggleButton.setSelected(true);

        slotGroup.selectedToggleProperty().addListener((obs, oldToggle, newToggle) -> {
            if (newToggle == null) {
                slotGroup.selectToggle(editingForeground ? fgToggleButton : bgToggleButton);
                return;
            }
            boolean fgSelected = newToggle == fgToggleButton;
            if (editingForeground != fgSelected) {
                editingForeground = fgSelected;
                syncFromModel();
            }
        });

        swapButton.setGraphic(Icons.swapColors(14));
        swapButton.getStyleClass().add("panel-icon-button");
        swapButton.setTooltip(new Tooltip("Swap Foreground and Background Colours (X)"));
        swapButton.setAccessibleText("Swap Colours");
        swapButton.setOnAction(e -> context.swapColors());

        resetButton.setGraphic(Icons.resetColors(14));
        resetButton.getStyleClass().add("panel-icon-button");
        resetButton.setTooltip(new Tooltip("Reset Colours to Black and White (D)"));
        resetButton.setAccessibleText("Reset Colours");
        resetButton.setOnAction(e -> context.resetColors());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        hexField.getStyleClass().add("color-hex-field");
        hexField.setPrefColumnCount(7);
        hexField.setTooltip(new Tooltip("Hex colour (#RRGGBB) for the selected slot"));
        hexField.setAccessibleText("Hex Colour");
        hexField.textProperty().addListener((obs, oldVal, newVal) -> onHexTextChanged(newVal));
        hexField.setOnAction(e -> commitHexInput());
        hexField.focusedProperty().addListener((obs, wasFocused, isFocused) -> {
            if (!Boolean.TRUE.equals(isFocused)) {
                commitHexInput();
            }
        });

        HBox row = new HBox(4, fgToggleButton, bgToggleButton, swapButton, resetButton, spacer, hexField);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private GridPane buildRgbGrid() {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("color-rgb-grid");
        grid.setHgap(6);
        grid.setVgap(3);

        ColumnConstraints labelCol = new ColumnConstraints();
        labelCol.setMinWidth(14);
        ColumnConstraints sliderCol = new ColumnConstraints();
        sliderCol.setHgrow(Priority.ALWAYS);
        ColumnConstraints valueCol = new ColumnConstraints();
        valueCol.setMinWidth(28);
        grid.getColumnConstraints().addAll(labelCol, sliderCol, valueCol);

        configureChannelRow(grid, 0, "R", redSlider, redValueLabel, "Red channel (0 to 255)", "Red Channel");
        configureChannelRow(grid, 1, "G", greenSlider, greenValueLabel, "Green channel (0 to 255)", "Green Channel");
        configureChannelRow(grid, 2, "B", blueSlider, blueValueLabel, "Blue channel (0 to 255)", "Blue Channel");

        redSlider.getStyleClass().add("color-slider-red");
        greenSlider.getStyleClass().add("color-slider-green");
        blueSlider.getStyleClass().add("color-slider-blue");
        return grid;
    }

    private FlowPane buildQuickSwatches() {
        FlowPane pane = new FlowPane(4, 4);
        pane.getStyleClass().add("color-chips-pane");
        pane.setAlignment(Pos.CENTER_LEFT);

        for (String hex : QUICK_SWATCHES) {
            Color fxColor = Color.web(hex);
            Rectangle rect = new Rectangle(16, 16, fxColor);
            rect.setArcWidth(3);
            rect.setArcHeight(3);
            rect.getStyleClass().add("color-chip-rect");

            Button chip = new Button();
            chip.setGraphic(rect);
            chip.getStyleClass().add("color-chip-button");
            chip.setTooltip(new Tooltip("Set active colour to " + hex));
            chip.setAccessibleText("Colour chip " + hex);
            chip.setOnAction(e -> {
                int argb = parseHexArgb(hex).orElse(0xFF000000);
                setActiveSlotArgb(argb);
            });
            swatchButtons.add(chip);
            pane.getChildren().add(chip);
        }
        return pane;
    }

    private void configureSlotToggle(
            ToggleButton toggle,
            Rectangle rect,
            String tooltipText,
            String accessibleText) {
        rect.setArcWidth(3);
        rect.setArcHeight(3);
        rect.getStyleClass().add("color-slot-rect");
        toggle.setGraphic(rect);
        toggle.setGraphicTextGap(4);
        toggle.getStyleClass().add("color-slot-button");
        toggle.setToggleGroup(slotGroup);
        toggle.setTooltip(new Tooltip(tooltipText));
        toggle.setAccessibleText(accessibleText);
    }

    private void configureChannelRow(
            GridPane grid,
            int row,
            String channelName,
            Slider slider,
            Label valueLabel,
            String tooltipText,
            String accessibleText) {
        Label nameLabel = new Label(channelName);
        nameLabel.getStyleClass().add("color-channel-label");

        slider.getStyleClass().add("color-rgb-slider");
        slider.setBlockIncrement(1.0);
        slider.setTooltip(new Tooltip(tooltipText));
        slider.setAccessibleText(accessibleText);
        slider.valueProperty().addListener((obs, oldVal, newVal) -> {
            int rounded = (int) Math.clamp(Math.round(newVal.doubleValue()), 0L, 255L);
            valueLabel.setText(Integer.toString(rounded));
            if (updatingFromModel) {
                return;
            }
            applySlidersToModel();
        });

        valueLabel.getStyleClass().add("color-value-label");
        valueLabel.setMinWidth(Region.USE_PREF_SIZE);

        grid.add(nameLabel, 0, row);
        grid.add(slider, 1, row);
        grid.add(valueLabel, 2, row);
    }

    private void applySlidersToModel() {
        int r = (int) Math.clamp(Math.round(redSlider.getValue()), 0L, 255L);
        int g = (int) Math.clamp(Math.round(greenSlider.getValue()), 0L, 255L);
        int b = (int) Math.clamp(Math.round(blueSlider.getValue()), 0L, 255L);
        int argb = 0xFF000000 | (r << 16) | (g << 8) | b;
        updatingFromSlider = true;
        try {
            setActiveSlotArgb(argb);
        } finally {
            updatingFromSlider = false;
        }
    }

    private void onHexTextChanged(String text) {
        if (updatingFromModel || updatingFromHex) {
            return;
        }
        OptionalInt parsed = parseHexArgb(text);
        if (parsed.isPresent()) {
            updatingFromHex = true;
            try {
                setActiveSlotArgb(parsed.getAsInt());
            } finally {
                updatingFromHex = false;
            }
        }
    }

    private void commitHexInput() {
        OptionalInt parsed = parseHexArgb(hexField.getText());
        if (parsed.isPresent()) {
            int argb = parsed.getAsInt();
            setActiveSlotArgb(argb);
            updatingFromModel = true;
            try {
                hexField.setText(formatHex(argb));
            } finally {
                updatingFromModel = false;
            }
        } else {
            updatingFromModel = true;
            try {
                hexField.setText(formatHex(activeSlotArgb()));
            } finally {
                updatingFromModel = false;
            }
        }
    }

    private void syncFromModel() {
        updatingFromModel = true;
        try {
            int fg = context.foregroundArgb();
            int bg = context.backgroundArgb();
            fgPreviewRect.setFill(argbToColor(fg));
            bgPreviewRect.setFill(argbToColor(bg));
            fgToggleButton.setTooltip(new Tooltip("Foreground colour " + formatHex(fg) + " (click to edit)"));
            bgToggleButton.setTooltip(new Tooltip("Background colour " + formatHex(bg) + " (click to edit)"));

            int target = editingForeground ? fg : bg;
            int r = (target >>> 16) & 0xFF;
            int g = (target >>> 8) & 0xFF;
            int b = target & 0xFF;

            if (!updatingFromSlider) {
                redSlider.setValue(r);
                greenSlider.setValue(g);
                blueSlider.setValue(b);
            }
            redValueLabel.setText(Integer.toString(r));
            greenValueLabel.setText(Integer.toString(g));
            blueValueLabel.setText(Integer.toString(b));

            if (!updatingFromHex) {
                String formatted = formatHex(target);
                if (!formatted.equals(hexField.getText())) {
                    hexField.setText(formatted);
                }
            }
        } finally {
            updatingFromModel = false;
        }
    }

    private int activeSlotArgb() {
        return editingForeground ? context.foregroundArgb() : context.backgroundArgb();
    }

    private void setActiveSlotArgb(int argb) {
        if (editingForeground) {
            context.setForegroundArgb(argb);
        } else {
            context.setBackgroundArgb(argb);
        }
    }

    public static OptionalInt parseHexArgb(String raw) {
        if (raw == null) {
            return OptionalInt.empty();
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("#")) {
            trimmed = trimmed.substring(1);
        }
        if (trimmed.length() != 6) {
            return OptionalInt.empty();
        }
        for (int i = 0; i < 6; i++) {
            char ch = trimmed.charAt(i);
            boolean hex = (ch >= '0' && ch <= '9')
                    || (ch >= 'a' && ch <= 'f')
                    || (ch >= 'A' && ch <= 'F');
            if (!hex) {
                return OptionalInt.empty();
            }
        }
        int rgb = Integer.parseInt(trimmed, 16);
        return OptionalInt.of(0xFF000000 | rgb);
    }

    private static Color argbToColor(int argb) {
        return Color.rgb((argb >>> 16) & 0xFF, (argb >>> 8) & 0xFF, argb & 0xFF);
    }

    private static String formatHex(int argb) {
        return String.format(Locale.ROOT, "#%06X", argb & 0x00FFFFFF);
    }
}
