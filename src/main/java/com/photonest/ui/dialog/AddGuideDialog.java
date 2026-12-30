package com.photonest.ui.dialog;

import com.photonest.core.Guide;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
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
 * Validated modal dialog for {@code View -> Add Guide...}.
 */
public final class AddGuideDialog extends Dialog<Guide> {

    private final ComboBox<Guide.Axis> axisCombo = new ComboBox<>();
    private final TextField positionField = new TextField();
    private final Label errorLabel = new Label();
    private final ButtonType addButtonType = new ButtonType("Add", ButtonData.OK_DONE);
    private final Button addButton;
    private final int docWidth;
    private final int docHeight;

    public AddGuideDialog(Window owner, int docWidth, int docHeight) {
        this.docWidth = Math.max(1, docWidth);
        this.docHeight = Math.max(1, docHeight);
        if (owner != null) {
            initOwner(owner);
        }
        setTitle("Add Guide");
        setHeaderText("Place a horizontal or vertical guide in document pixels");
        setResizable(false);

        getDialogPane().getStyleClass().add("photonest-dialog");
        getDialogPane().getButtonTypes().addAll(addButtonType, ButtonType.CANCEL);

        this.addButton = (Button) getDialogPane().lookupButton(addButtonType);
        addButton.setDefaultButton(true);
        addButton.setTooltip(new Tooltip("Add guide at the specified position"));
        addButton.setAccessibleText("Add Guide");

        Button cancelButton = (Button) getDialogPane().lookupButton(ButtonType.CANCEL);
        cancelButton.setTooltip(new Tooltip("Cancel adding guide"));
        cancelButton.setAccessibleText("Cancel");

        configureControls();
        getDialogPane().setContent(buildContent());
        setResultConverter(btn -> btn == addButtonType ? parseGuideOrNull() : null);
        validateInputs();
    }

    public ComboBox<Guide.Axis> axisCombo() {
        return axisCombo;
    }

    public TextField positionField() {
        return positionField;
    }

    private void configureControls() {
        axisCombo.getItems().setAll(Guide.Axis.HORIZONTAL, Guide.Axis.VERTICAL);
        axisCombo.setValue(Guide.Axis.HORIZONTAL);
        axisCombo.setTooltip(new Tooltip("Guide orientation"));
        axisCombo.setAccessibleText("Guide axis");
        axisCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (positionField.getText().isBlank()) {
                positionField.setText(Integer.toString(defaultPosition(newVal)));
            }
            validateInputs();
        });

        positionField.setText(Integer.toString(defaultPosition(Guide.Axis.HORIZONTAL)));
        positionField.setTooltip(new Tooltip("Guide position in document pixels"));
        positionField.setAccessibleText("Guide position");
        positionField.textProperty().addListener((obs, oldVal, newVal) -> validateInputs());

        errorLabel.getStyleClass().add("dialog-error");
        errorLabel.setVisible(false);
        errorLabel.setManaged(false);
    }

    private VBox buildContent() {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("dialog-grid");

        Label axisLabel = new Label("Axis");
        axisLabel.getStyleClass().add("panel-field-label");
        Label posLabel = new Label("Position");
        posLabel.getStyleClass().add("panel-field-label");
        Label pxLabel = new Label("px");
        pxLabel.getStyleClass().add("panel-field-label");

        HBox posRow = new HBox(6, positionField, pxLabel);
        posRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(positionField, Priority.ALWAYS);

        grid.add(axisLabel, 0, 0);
        grid.add(axisCombo, 1, 0);
        grid.add(posLabel, 0, 1);
        grid.add(posRow, 1, 1);

        VBox content = new VBox(10, grid, errorLabel);
        content.getStyleClass().add("dialog-content");
        return content;
    }

    private int defaultPosition(Guide.Axis axis) {
        return axis == Guide.Axis.VERTICAL ? docWidth / 2 : docHeight / 2;
    }

    private void validateInputs() {
        Guide parsed = parseGuideOrNull();
        boolean valid = parsed != null;
        addButton.setDisable(!valid);
        if (valid) {
            errorLabel.setText("");
            errorLabel.setVisible(false);
            errorLabel.setManaged(false);
        } else {
            errorLabel.setText("Enter a finite pixel coordinate.");
            errorLabel.setVisible(true);
            errorLabel.setManaged(true);
        }
    }

    private Guide parseGuideOrNull() {
        Guide.Axis axis = axisCombo.getValue();
        if (axis == null) {
            return null;
        }
        String raw = positionField.getText();
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            double pos = Double.parseDouble(raw.trim());
            if (!Double.isFinite(pos)) {
                return null;
            }
            return new Guide(axis, pos);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
