package com.photonest.ui.dialog;

import java.util.Objects;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Validated modal dialog for {@code Select -> Feather...}, {@code Expand...}, and {@code Contract...}.
 */
public final class SelectionModifyDialog extends Dialog<Double> {

    public enum Mode {
        FEATHER("Feather Selection", "Soften selection edges by Gaussian blur radius", "Feather Radius (px)", 0.0, 250.0, true),
        EXPAND("Expand Selection", "Grow selection outward by circular radius", "Expand By (px)", 1.0, 500.0, false),
        CONTRACT("Contract Selection", "Shrink selection inward by circular radius", "Contract By (px)", 1.0, 500.0, false);

        private final String title;
        private final String header;
        private final String fieldLabel;
        private final double min;
        private final double max;
        private final boolean fractionalAllowed;

        Mode(
                String title,
                String header,
                String fieldLabel,
                double min,
                double max,
                boolean fractionalAllowed) {
            this.title = title;
            this.header = header;
            this.fieldLabel = fieldLabel;
            this.min = min;
            this.max = max;
            this.fractionalAllowed = fractionalAllowed;
        }

        public String title() {
            return title;
        }

        public String header() {
            return header;
        }

        public String fieldLabel() {
            return fieldLabel;
        }
    }

    private final Mode mode;
    private final TextField radiusField = new TextField("5");
    private final Label rangeHintLabel = new Label();
    private final Label errorLabel = new Label();
    private final ButtonType applyButtonType = new ButtonType("Apply", ButtonData.OK_DONE);
    private final Button applyButton;

    public SelectionModifyDialog(Window owner, Mode mode) {
        this.mode = Objects.requireNonNull(mode, "mode");
        if (owner != null) {
            initOwner(owner);
        }
        setTitle(mode.title);
        setHeaderText(mode.header);
        setResizable(false);

        getDialogPane().getStyleClass().add("photonest-dialog");
        getDialogPane().getButtonTypes().addAll(applyButtonType, ButtonType.CANCEL);

        this.applyButton = (Button) getDialogPane().lookupButton(applyButtonType);
        applyButton.setDefaultButton(true);
        applyButton.setTooltip(new Tooltip("Apply selection modification"));
        applyButton.setAccessibleText("Apply");

        Button cancelButton = (Button) getDialogPane().lookupButton(ButtonType.CANCEL);
        cancelButton.setTooltip(new Tooltip("Cancel selection modification"));
        cancelButton.setAccessibleText("Cancel");

        configureControls();
        getDialogPane().setContent(buildContent());

        setResultConverter(buttonType -> buttonType == applyButtonType ? parseRadiusOrNull() : null);
        validateInputs();
    }

    public TextField radiusField() {
        return radiusField;
    }

    public Label errorLabel() {
        return errorLabel;
    }

    public Button applyButton() {
        return applyButton;
    }

    public Double parseRadiusOrNull() {
        if (computeValidationError() != null) {
            return null;
        }
        return Double.parseDouble(radiusField.getText().trim());
    }

    private void configureControls() {
        radiusField.setPromptText("Radius (px)");
        radiusField.setTooltip(new Tooltip("Radius in pixels"));
        radiusField.setAccessibleText(mode.fieldLabel);
        radiusField.textProperty().addListener((obs, oldVal, newVal) -> validateInputs());

        rangeHintLabel.getStyleClass().add("dialog-hint");
        rangeHintLabel.setText(mode.fractionalAllowed
                ? String.format("Range: %.0f to %.0f px (decimals allowed)", mode.min, mode.max)
                : String.format("Range: %.0f to %.0f px (whole pixels)", mode.min, mode.max));

        errorLabel.getStyleClass().add("validation-error");
        errorLabel.setWrapText(true);
    }

    private VBox buildContent() {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("dialog-grid");

        Label pxSuffix = new Label("px");
        pxSuffix.getStyleClass().add("dialog-hint");
        HBox fieldRow = new HBox(8, radiusField, pxSuffix);
        fieldRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(radiusField, Priority.ALWAYS);

        grid.add(new Label(mode.fieldLabel), 0, 0);
        grid.add(fieldRow, 1, 0);
        GridPane.setHgrow(fieldRow, Priority.ALWAYS);

        VBox content = new VBox(10, grid, rangeHintLabel, errorLabel);
        content.getStyleClass().add("dialog-content");
        return content;
    }

    private void validateInputs() {
        String error = computeValidationError();
        boolean valid = error == null;
        applyButton.setDisable(!valid);
        errorLabel.setText(valid ? "" : error);
        errorLabel.setVisible(!valid);
        errorLabel.setManaged(!valid);
    }

    private String computeValidationError() {
        String raw = radiusField.getText();
        if (raw == null || raw.isBlank()) {
            return "Enter a pixel radius.";
        }
        String trimmed = raw.trim();
        if (mode.fractionalAllowed) {
            try {
                double val = Double.parseDouble(trimmed);
                if (!Double.isFinite(val) || val < mode.min || val > mode.max) {
                    return String.format("Radius must be between %.0f and %.0f px.", mode.min, mode.max);
                }
                return null;
            } catch (NumberFormatException ex) {
                return "Radius must be a valid number.";
            }
        }
        try {
            int val = Integer.parseInt(trimmed);
            if (val < mode.min || val > mode.max) {
                return String.format("Radius must be between %.0f and %.0f px.", mode.min, mode.max);
            }
            return null;
        } catch (NumberFormatException ex) {
            return "Radius must be a whole number of pixels.";
        }
    }
}
