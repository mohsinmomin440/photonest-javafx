package com.photonest.ui.dialog;

import com.photonest.core.DocumentLimits;
import com.photonest.core.PhotonestException;
import com.photonest.engine.Resampler;
import java.util.Locale;
import java.util.Objects;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Validated modal dialog for resampling the entire document to new dimensions
 * with optional aspect ratio lock, pixel/percent units, and {@link Resampler.Method} selection.
 */
public final class ImageSizeDialog extends Dialog<ImageSizeDialog.Result> {

    public enum Unit {
        PIXELS("Pixels"),
        PERCENT("Percent");

        private final String displayName;

        Unit(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public record Result(int width, int height, Resampler.Method method) {}

    private final int originalWidth;
    private final int originalHeight;

    private final ComboBox<Unit> unitCombo = new ComboBox<>();
    private final TextField widthField = new TextField();
    private final TextField heightField = new TextField();
    private final CheckBox maintainAspectCheckBox = new CheckBox("Maintain Aspect Ratio");
    private final ComboBox<Resampler.Method> methodCombo = new ComboBox<>();
    private final Label originalLabel = new Label();
    private final Label summaryLabel = new Label();
    private final Label errorLabel = new Label();
    private final ButtonType resizeButtonType = new ButtonType("Resize", ButtonData.OK_DONE);
    private final Button resizeButton;

    private Unit currentUnit = Unit.PIXELS;
    private boolean updatingFields;
    private boolean syncingMethod;
    private boolean userPickedMethod;

    public ImageSizeDialog(Window owner, int currentWidth, int currentHeight) {
        if (currentWidth <= 0 || currentHeight <= 0) {
            throw new IllegalArgumentException(
                    "Current dimensions must be positive: " + currentWidth + "x" + currentHeight);
        }
        this.originalWidth = currentWidth;
        this.originalHeight = currentHeight;

        if (owner != null) {
            initOwner(owner);
        }
        setTitle("Image Size");
        setHeaderText("Scale image and all layers");
        setResizable(false);

        getDialogPane().getStyleClass().add("photonest-dialog");
        getDialogPane().getButtonTypes().addAll(resizeButtonType, ButtonType.CANCEL);

        this.resizeButton = (Button) getDialogPane().lookupButton(resizeButtonType);
        resizeButton.setDefaultButton(true);
        resizeButton.setTooltip(new Tooltip("Resample document to the specified dimensions"));
        resizeButton.setAccessibleText("Resize Image");

        Button cancelButton = (Button) getDialogPane().lookupButton(ButtonType.CANCEL);
        cancelButton.setTooltip(new Tooltip("Cancel image resize"));
        cancelButton.setAccessibleText("Cancel");

        configureControls();
        getDialogPane().setContent(buildContent());

        setResultConverter(buttonType -> buttonType == resizeButtonType ? buildResultOrNull() : null);
        validateInputs();
    }

    public ComboBox<Unit> unitCombo() {
        return unitCombo;
    }

    public TextField widthField() {
        return widthField;
    }

    public TextField heightField() {
        return heightField;
    }

    public CheckBox maintainAspectCheckBox() {
        return maintainAspectCheckBox;
    }

    public ComboBox<Resampler.Method> methodCombo() {
        return methodCombo;
    }

    public Label summaryLabel() {
        return summaryLabel;
    }

    public Label errorLabel() {
        return errorLabel;
    }

    public Button resizeButton() {
        return resizeButton;
    }

    public boolean isValidInput() {
        return buildResultOrNull() != null;
    }

    private void configureControls() {
        originalLabel.setText(String.format(Locale.ROOT, "Current: %d × %d px", originalWidth, originalHeight));
        originalLabel.getStyleClass().add("dialog-hint");

        unitCombo.getItems().addAll(Unit.PIXELS, Unit.PERCENT);
        unitCombo.getSelectionModel().select(Unit.PIXELS);
        unitCombo.setMaxWidth(Double.MAX_VALUE);
        unitCombo.setTooltip(new Tooltip("Enter dimensions in pixels or percentage of original"));
        unitCombo.setAccessibleText("Dimension Unit");
        unitCombo.valueProperty().addListener((obs, oldUnit, newUnit) -> onUnitChanged(newUnit));

        widthField.setText(Integer.toString(originalWidth));
        widthField.setPromptText("Width");
        widthField.setTooltip(new Tooltip("Target width (1 to " + DocumentLimits.MAX_SIDE + " px)"));
        widthField.setAccessibleText("Target Width");
        widthField.textProperty().addListener((obs, oldVal, newVal) -> onWidthChanged());

        heightField.setText(Integer.toString(originalHeight));
        heightField.setPromptText("Height");
        heightField.setTooltip(new Tooltip("Target height (1 to " + DocumentLimits.MAX_SIDE + " px)"));
        heightField.setAccessibleText("Target Height");
        heightField.textProperty().addListener((obs, oldVal, newVal) -> onHeightChanged());

        maintainAspectCheckBox.setSelected(true);
        maintainAspectCheckBox.setTooltip(new Tooltip("Keep original width-to-height proportion"));
        maintainAspectCheckBox.setAccessibleText("Maintain Aspect Ratio");
        maintainAspectCheckBox.selectedProperty().addListener((obs, oldVal, locked) -> {
            if (Boolean.TRUE.equals(locked)) {
                onWidthChanged();
            }
        });

        methodCombo.getItems().addAll(
                Resampler.Method.AREA_AVERAGE,
                Resampler.Method.BICUBIC,
                Resampler.Method.BILINEAR,
                Resampler.Method.NEAREST);
        methodCombo.setButtonCell(new MethodCell());
        methodCombo.setCellFactory(lv -> new MethodCell());
        methodCombo.setMaxWidth(Double.MAX_VALUE);
        methodCombo.getSelectionModel().select(Resampler.Method.BICUBIC);
        methodCombo.setTooltip(new Tooltip("Resampling interpolation algorithm"));
        methodCombo.setAccessibleText("Resampling Method");
        methodCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (!syncingMethod && newVal != null) {
                userPickedMethod = true;
            }
        });

        summaryLabel.getStyleClass().add("dialog-hint");
        errorLabel.getStyleClass().add("validation-error");
        errorLabel.setWrapText(true);
    }

    private VBox buildContent() {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("dialog-grid");

        HBox aspectRow = new HBox(maintainAspectCheckBox);
        aspectRow.setAlignment(Pos.CENTER_LEFT);

        grid.add(new Label("Units"), 0, 0);
        grid.add(unitCombo, 1, 0);
        grid.add(new Label("Width"), 0, 1);
        grid.add(widthField, 1, 1);
        grid.add(new Label("Height"), 0, 2);
        grid.add(heightField, 1, 2);
        grid.add(aspectRow, 1, 3);
        grid.add(new Label("Resample"), 0, 4);
        grid.add(methodCombo, 1, 4);

        GridPane.setHgrow(unitCombo, Priority.ALWAYS);
        GridPane.setHgrow(widthField, Priority.ALWAYS);
        GridPane.setHgrow(heightField, Priority.ALWAYS);
        GridPane.setHgrow(methodCombo, Priority.ALWAYS);

        VBox content = new VBox(10, originalLabel, grid, summaryLabel, errorLabel);
        content.getStyleClass().add("dialog-content");
        return content;
    }

    private void onUnitChanged(Unit newUnit) {
        if (newUnit == null || newUnit == currentUnit) {
            return;
        }
        long[] currentPx = resolvePixelDimensions(currentUnit);
        currentUnit = newUnit;
        updatingFields = true;
        try {
            if (currentPx != null) {
                if (newUnit == Unit.PERCENT) {
                    double pctW = (currentPx[0] * 100.0) / originalWidth;
                    double pctH = (currentPx[1] * 100.0) / originalHeight;
                    widthField.setText(formatPercent(pctW));
                    heightField.setText(formatPercent(pctH));
                } else {
                    widthField.setText(Long.toString(currentPx[0]));
                    heightField.setText(Long.toString(currentPx[1]));
                }
            } else {
                if (newUnit == Unit.PERCENT) {
                    widthField.setText("100");
                    heightField.setText("100");
                } else {
                    widthField.setText(Integer.toString(originalWidth));
                    heightField.setText(Integer.toString(originalHeight));
                }
            }
        } finally {
            updatingFields = false;
        }
        validateInputs();
    }

    private void onWidthChanged() {
        if (updatingFields) {
            return;
        }
        if (maintainAspectCheckBox.isSelected()) {
            updatingFields = true;
            try {
                if (currentUnit == Unit.PIXELS) {
                    Long w = tryParseLong(widthField.getText());
                    if (w != null && w > 0) {
                        long linkedH = Math.max(1L, Math.round(w * (double) originalHeight / originalWidth));
                        heightField.setText(Long.toString(linkedH));
                    }
                } else {
                    Double pct = tryParsePositiveDouble(widthField.getText());
                    if (pct != null) {
                        heightField.setText(widthField.getText().trim());
                    }
                }
            } finally {
                updatingFields = false;
            }
        }
        validateInputs();
    }

    private void onHeightChanged() {
        if (updatingFields) {
            return;
        }
        if (maintainAspectCheckBox.isSelected()) {
            updatingFields = true;
            try {
                if (currentUnit == Unit.PIXELS) {
                    Long h = tryParseLong(heightField.getText());
                    if (h != null && h > 0) {
                        long linkedW = Math.max(1L, Math.round(h * (double) originalWidth / originalHeight));
                        widthField.setText(Long.toString(linkedW));
                    }
                } else {
                    Double pct = tryParsePositiveDouble(heightField.getText());
                    if (pct != null) {
                        widthField.setText(heightField.getText().trim());
                    }
                }
            } finally {
                updatingFields = false;
            }
        }
        validateInputs();
    }

    private void validateInputs() {
        long[] dims = resolvePixelDimensions(currentUnit);
        String error = computeValidationError(dims);
        boolean valid = error == null;
        resizeButton.setDisable(!valid);
        errorLabel.setText(valid ? "" : error);
        errorLabel.setVisible(!valid);
        errorLabel.setManaged(!valid);

        if (valid) {
            long w = dims[0];
            long h = dims[1];
            double mp = (w * (double) h) / 1_000_000.0;
            summaryLabel.setText(String.format(Locale.ROOT, "Output: %d × %d px (%.2f MP)", w, h, mp));
            summaryLabel.setVisible(true);
            summaryLabel.setManaged(true);

            if (!userPickedMethod) {
                syncingMethod = true;
                try {
                    Resampler.Method recommended = (w < originalWidth || h < originalHeight)
                            ? Resampler.Method.AREA_AVERAGE
                            : Resampler.Method.BICUBIC;
                    methodCombo.getSelectionModel().select(recommended);
                } finally {
                    syncingMethod = false;
                }
            }
        } else {
            summaryLabel.setVisible(false);
            summaryLabel.setManaged(false);
        }
    }

    private String computeValidationError(long[] dims) {
        if (dims == null) {
            return currentUnit == Unit.PERCENT
                    ? "Width and height percentages must be positive numbers."
                    : "Width and height must be whole numbers.";
        }
        try {
            DocumentLimits.validateDimensions(dims[0], dims[1]);
            return null;
        } catch (PhotonestException ex) {
            return ex.getMessage();
        }
    }

    private Result buildResultOrNull() {
        long[] dims = resolvePixelDimensions(currentUnit);
        if (computeValidationError(dims) != null) {
            return null;
        }
        Resampler.Method method = Objects.requireNonNullElse(methodCombo.getValue(), Resampler.Method.BICUBIC);
        return new Result((int) dims[0], (int) dims[1], method);
    }

    private long[] resolvePixelDimensions(Unit unit) {
        if (unit == Unit.PIXELS) {
            Long w = tryParseLong(widthField.getText());
            Long h = tryParseLong(heightField.getText());
            if (w == null || h == null) {
                return null;
            }
            return new long[] {w, h};
        }
        Double pctW = tryParsePositiveDouble(widthField.getText());
        Double pctH = tryParsePositiveDouble(heightField.getText());
        if (pctW == null || pctH == null) {
            return null;
        }
        double rawW = originalWidth * (pctW / 100.0);
        double rawH = originalHeight * (pctH / 100.0);
        if (!Double.isFinite(rawW) || !Double.isFinite(rawH) || rawW > 1e9 || rawH > 1e9) {
            return new long[] {Long.MAX_VALUE, Long.MAX_VALUE};
        }
        long pxW = Math.max(1L, Math.round(rawW));
        long pxH = Math.max(1L, Math.round(rawH));
        return new long[] {pxW, pxH};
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

    private static Double tryParsePositiveDouble(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            double val = Double.parseDouble(trimmed);
            return Double.isFinite(val) && val > 0.0 ? val : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String formatPercent(double value) {
        if (Math.abs(value - Math.round(value)) < 0.05) {
            return Long.toString(Math.round(value));
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static final class MethodCell extends ListCell<Resampler.Method> {
        @Override
        protected void updateItem(Resampler.Method item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setText(null);
            } else {
                setText(switch (item) {
                    case AREA_AVERAGE -> "Area Average (Best for shrinking)";
                    case BICUBIC -> "Bicubic (Best for enlarging)";
                    case BILINEAR -> "Bilinear (Smooth)";
                    case NEAREST -> "Nearest Neighbor (Crisp pixels)";
                });
            }
        }
    }
}
