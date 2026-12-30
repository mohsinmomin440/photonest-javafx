package com.photonest.ui.dialog;

import com.photonest.core.Document;
import com.photonest.core.DocumentLimits;
import com.photonest.core.PhotonestException;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Window;

/**
 * Validated modal dialog for creating a new document with preset or custom dimensions
 * and a transparent, white, or custom solid background layer.
 */
public final class NewDocumentDialog extends Dialog<NewDocumentDialog.Result> {

    public enum BackgroundKind {
        TRANSPARENT("Transparent"),
        WHITE("White"),
        CUSTOM("Custom Color");

        private final String displayName;

        BackgroundKind(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public record Preset(String name, int width, int height) {
        @Override
        public String toString() {
            return width > 0 ? name + " (" + width + " × " + height + ")" : name;
        }
    }

    public record Result(int width, int height, BackgroundKind background, int fillArgb) {
        public Document createDocument() {
            Document doc = new Document(width, height);
            PixelImage pixels = new PixelImage(width, height);
            if (fillArgb != 0) {
                Arrays.fill(pixels.data(), fillArgb);
            }
            RasterLayer backgroundLayer = new RasterLayer("Background", pixels);
            doc.addLayer(0, backgroundLayer);
            doc.setActiveLayerId(backgroundLayer.id());
            return doc;
        }
    }

    public static final List<Preset> PRESETS = List.of(
            new Preset("Full HD", 1920, 1080),
            new Preset("HD", 1280, 720),
            new Preset("Square", 1080, 1080),
            new Preset("4K UHD", 3840, 2160));
    private static final Preset CUSTOM_PRESET = new Preset("Custom", -1, -1);

    private final ComboBox<Preset> presetCombo = new ComboBox<>();
    private final TextField widthField = new TextField("1920");
    private final TextField heightField = new TextField("1080");
    private final ToggleGroup backgroundGroup = new ToggleGroup();
    private final RadioButton transparentRadio = new RadioButton("Transparent");
    private final RadioButton whiteRadio = new RadioButton("White");
    private final RadioButton customRadio = new RadioButton("Custom");
    private final ColorPicker colorPicker = new ColorPicker(Color.web("#3b82f6"));
    private final Label summaryLabel = new Label();
    private final Label errorLabel = new Label();
    private final ButtonType createButtonType = new ButtonType("Create", ButtonData.OK_DONE);
    private final Button createButton;

    private boolean syncingPreset;

    public NewDocumentDialog(Window owner) {
        if (owner != null) {
            initOwner(owner);
        }
        setTitle("New Document");
        setHeaderText("Choose dimensions and initial background");
        setResizable(false);

        getDialogPane().getStyleClass().add("photonest-dialog");
        getDialogPane().getButtonTypes().addAll(createButtonType, ButtonType.CANCEL);

        this.createButton = (Button) getDialogPane().lookupButton(createButtonType);
        createButton.setDefaultButton(true);
        createButton.setTooltip(new Tooltip("Create document with the specified dimensions"));
        createButton.setAccessibleText("Create Document");

        Button cancelButton = (Button) getDialogPane().lookupButton(ButtonType.CANCEL);
        cancelButton.setTooltip(new Tooltip("Cancel document creation"));
        cancelButton.setAccessibleText("Cancel");

        configureControls();
        getDialogPane().setContent(buildContent());

        setResultConverter(buttonType -> buttonType == createButtonType ? buildResultOrNull() : null);
        validateInputs();
    }

    public ComboBox<Preset> presetCombo() {
        return presetCombo;
    }

    public TextField widthField() {
        return widthField;
    }

    public TextField heightField() {
        return heightField;
    }

    public RadioButton transparentRadio() {
        return transparentRadio;
    }

    public RadioButton whiteRadio() {
        return whiteRadio;
    }

    public RadioButton customRadio() {
        return customRadio;
    }

    public ColorPicker colorPicker() {
        return colorPicker;
    }

    public Label errorLabel() {
        return errorLabel;
    }

    public Button createButton() {
        return createButton;
    }

    public boolean isValidInput() {
        return buildResultOrNull() != null;
    }

    private void configureControls() {
        presetCombo.getItems().addAll(PRESETS);
        presetCombo.getItems().add(CUSTOM_PRESET);
        presetCombo.getSelectionModel().select(PRESETS.get(0));
        presetCombo.setMaxWidth(Double.MAX_VALUE);
        presetCombo.setTooltip(new Tooltip("Select a standard document size preset"));
        presetCombo.setAccessibleText("Dimension Preset");
        presetCombo.valueProperty().addListener((obs, oldVal, preset) -> {
            if (syncingPreset || preset == null || preset.width() <= 0) {
                return;
            }
            syncingPreset = true;
            try {
                widthField.setText(Integer.toString(preset.width()));
                heightField.setText(Integer.toString(preset.height()));
            } finally {
                syncingPreset = false;
            }
            validateInputs();
        });

        widthField.setPromptText("Width (px)");
        widthField.setTooltip(new Tooltip("Document width in pixels (1 to " + DocumentLimits.MAX_SIDE + ")"));
        widthField.setAccessibleText("Width in pixels");
        widthField.textProperty().addListener((obs, oldVal, newVal) -> onDimensionTextChanged());

        heightField.setPromptText("Height (px)");
        heightField.setTooltip(new Tooltip("Document height in pixels (1 to " + DocumentLimits.MAX_SIDE + ")"));
        heightField.setAccessibleText("Height in pixels");
        heightField.textProperty().addListener((obs, oldVal, newVal) -> onDimensionTextChanged());

        transparentRadio.setToggleGroup(backgroundGroup);
        whiteRadio.setToggleGroup(backgroundGroup);
        customRadio.setToggleGroup(backgroundGroup);
        whiteRadio.setSelected(true);

        transparentRadio.setTooltip(new Tooltip("Start with a fully transparent background layer"));
        transparentRadio.setAccessibleText("Transparent background");
        whiteRadio.setTooltip(new Tooltip("Start with an opaque white background layer"));
        whiteRadio.setAccessibleText("White background");
        customRadio.setTooltip(new Tooltip("Start with a chosen solid background color"));
        customRadio.setAccessibleText("Custom background color");

        colorPicker.setTooltip(new Tooltip("Choose custom background fill color"));
        colorPicker.setAccessibleText("Custom background color picker");
        colorPicker.disableProperty().bind(customRadio.selectedProperty().not());
        colorPicker.setOnAction(e -> {
            if (!customRadio.isSelected()) {
                customRadio.setSelected(true);
            }
        });

        summaryLabel.getStyleClass().add("dialog-hint");
        errorLabel.getStyleClass().add("validation-error");
        errorLabel.setWrapText(true);
    }

    private VBox buildContent() {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("dialog-grid");

        Label presetLabel = new Label("Preset");
        Label widthLabel = new Label("Width (px)");
        Label heightLabel = new Label("Height (px)");
        Label backgroundLabel = new Label("Background");

        HBox customRow = new HBox(8, customRadio, colorPicker);
        customRow.setAlignment(Pos.CENTER_LEFT);
        VBox backgroundOptions = new VBox(6, transparentRadio, whiteRadio, customRow);

        grid.add(presetLabel, 0, 0);
        grid.add(presetCombo, 1, 0);
        grid.add(widthLabel, 0, 1);
        grid.add(widthField, 1, 1);
        grid.add(heightLabel, 0, 2);
        grid.add(heightField, 1, 2);
        grid.add(backgroundLabel, 0, 3);
        grid.add(backgroundOptions, 1, 3);

        GridPane.setHgrow(presetCombo, Priority.ALWAYS);
        GridPane.setHgrow(widthField, Priority.ALWAYS);
        GridPane.setHgrow(heightField, Priority.ALWAYS);

        VBox content = new VBox(10, grid, summaryLabel, errorLabel);
        content.getStyleClass().add("dialog-content");
        return content;
    }

    private void onDimensionTextChanged() {
        if (!syncingPreset) {
            syncPresetSelectionFromFields();
        }
        validateInputs();
    }

    private void syncPresetSelectionFromFields() {
        Long w = tryParseLong(widthField.getText());
        Long h = tryParseLong(heightField.getText());
        Preset matched = CUSTOM_PRESET;
        if (w != null && h != null) {
            for (Preset preset : PRESETS) {
                if (preset.width() == w && preset.height() == h) {
                    matched = preset;
                    break;
                }
            }
        }
        syncingPreset = true;
        try {
            if (!Objects.equals(presetCombo.getValue(), matched)) {
                presetCombo.getSelectionModel().select(matched);
            }
        } finally {
            syncingPreset = false;
        }
    }

    private void validateInputs() {
        String validationError = computeValidationError();
        boolean valid = validationError == null;
        createButton.setDisable(!valid);
        errorLabel.setText(valid ? "" : validationError);
        errorLabel.setVisible(!valid);
        errorLabel.setManaged(!valid);

        if (valid) {
            long w = Long.parseLong(widthField.getText().trim());
            long h = Long.parseLong(heightField.getText().trim());
            double mp = (w * (double) h) / 1_000_000.0;
            summaryLabel.setText(String.format(Locale.ROOT, "%d × %d px (%.2f MP)", w, h, mp));
            summaryLabel.setVisible(true);
            summaryLabel.setManaged(true);
        } else {
            summaryLabel.setVisible(false);
            summaryLabel.setManaged(false);
        }
    }

    private String computeValidationError() {
        Long w = tryParseLong(widthField.getText());
        Long h = tryParseLong(heightField.getText());
        if (w == null || h == null) {
            return "Width and height must be whole numbers.";
        }
        try {
            DocumentLimits.validateDimensions(w, h);
            return null;
        } catch (PhotonestException ex) {
            return ex.getMessage();
        }
    }

    private Result buildResultOrNull() {
        if (computeValidationError() != null) {
            return null;
        }
        int width = Integer.parseInt(widthField.getText().trim());
        int height = Integer.parseInt(heightField.getText().trim());
        BackgroundKind bgKind;
        int fillArgb;
        if (transparentRadio.isSelected()) {
            bgKind = BackgroundKind.TRANSPARENT;
            fillArgb = 0;
        } else if (whiteRadio.isSelected()) {
            bgKind = BackgroundKind.WHITE;
            fillArgb = 0xFFFFFFFF;
        } else {
            bgKind = BackgroundKind.CUSTOM;
            fillArgb = toArgb(colorPicker.getValue());
        }
        return new Result(width, height, bgKind, fillArgb);
    }

    private static Long tryParseLong(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    public static int toArgb(Color color) {
        if (color == null) {
            return 0xFFFFFFFF;
        }
        int a = Math.clamp(Math.round(color.getOpacity() * 255.0), 0, 255);
        int r = Math.clamp(Math.round(color.getRed() * 255.0), 0, 255);
        int g = Math.clamp(Math.round(color.getGreen() * 255.0), 0, 255);
        int b = Math.clamp(Math.round(color.getBlue() * 255.0), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
