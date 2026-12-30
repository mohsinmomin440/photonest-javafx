package com.photonest.ui.dialog;

import com.photonest.core.DocumentLimits;
import com.photonest.core.PhotonestException;
import java.util.Locale;
import java.util.Objects;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Validated modal dialog for expanding or cropping the canvas around a 3x3 anchor grid
 * with selectable extension fill colour.
 */
public final class CanvasSizeDialog extends Dialog<CanvasSizeDialog.Result> {

    public enum ExtensionFill {
        TRANSPARENT("Transparent"),
        FOREGROUND("Foreground Color"),
        BACKGROUND("Background Color"),
        WHITE("White"),
        BLACK("Black");

        private final String displayName;

        ExtensionFill(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public record Result(int width, int height, int anchorX, int anchorY, int fillArgb) {}

    private static final String[][] ANCHOR_LABELS = {
        {"↖", "↑", "↗"},
        {"←", "•", "→"},
        {"↙", "↓", "↘"}
    };

    private static final String[][] ANCHOR_NAMES = {
        {"Top-Left", "Top-Center", "Top-Right"},
        {"Middle-Left", "Center", "Middle-Right"},
        {"Bottom-Left", "Bottom-Center", "Bottom-Right"}
    };

    private final int originalWidth;
    private final int originalHeight;
    private final int foregroundArgb;
    private final int backgroundArgb;

    private final TextField widthField = new TextField();
    private final TextField heightField = new TextField();
    private final ToggleGroup anchorGroup = new ToggleGroup();
    private final ToggleButton[][] anchorButtons = new ToggleButton[3][3];
    private final ComboBox<ExtensionFill> fillCombo = new ComboBox<>();
    private final Label currentLabel = new Label();
    private final Label summaryLabel = new Label();
    private final Label errorLabel = new Label();
    private final ButtonType resizeButtonType = new ButtonType("Resize", ButtonData.OK_DONE);
    private final Button resizeButton;

    private int anchorCol = 1;
    private int anchorRow = 1;
    private boolean syncingAnchor;

    public CanvasSizeDialog(
            Window owner, int currentWidth, int currentHeight, int foregroundArgb, int backgroundArgb) {
        if (currentWidth <= 0 || currentHeight <= 0) {
            throw new IllegalArgumentException(
                    "Current dimensions must be positive: " + currentWidth + "x" + currentHeight);
        }
        this.originalWidth = currentWidth;
        this.originalHeight = currentHeight;
        this.foregroundArgb = foregroundArgb;
        this.backgroundArgb = backgroundArgb;

        if (owner != null) {
            initOwner(owner);
        }
        setTitle("Canvas Size");
        setHeaderText("Resize canvas without scaling layer pixels");
        setResizable(false);

        getDialogPane().getStyleClass().add("photonest-dialog");
        getDialogPane().getButtonTypes().addAll(resizeButtonType, ButtonType.CANCEL);

        this.resizeButton = (Button) getDialogPane().lookupButton(resizeButtonType);
        resizeButton.setDefaultButton(true);
        resizeButton.setTooltip(new Tooltip("Apply new canvas size"));
        resizeButton.setAccessibleText("Resize Canvas");

        Button cancelButton = (Button) getDialogPane().lookupButton(ButtonType.CANCEL);
        cancelButton.setTooltip(new Tooltip("Cancel canvas resize"));
        cancelButton.setAccessibleText("Cancel");

        configureControls();
        getDialogPane().setContent(buildContent());

        setResultConverter(buttonType -> buttonType == resizeButtonType ? buildResultOrNull() : null);
        validateInputs();
    }

    public TextField widthField() {
        return widthField;
    }

    public TextField heightField() {
        return heightField;
    }

    public ToggleButton anchorButton(int col, int row) {
        return anchorButtons[row][col];
    }

    public ComboBox<ExtensionFill> fillCombo() {
        return fillCombo;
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

    public Result buildResultOrNull() {
        if (computeValidationError() != null) {
            return null;
        }
        int newW = Integer.parseInt(widthField.getText().trim());
        int newH = Integer.parseInt(heightField.getText().trim());
        int dx = newW - originalWidth;
        int dy = newH - originalHeight;
        int offsetX = switch (anchorCol) {
            case 0 -> 0;
            case 1 -> dx / 2;
            default -> dx;
        };
        int offsetY = switch (anchorRow) {
            case 0 -> 0;
            case 1 -> dy / 2;
            default -> dy;
        };
        ExtensionFill fill = Objects.requireNonNullElse(fillCombo.getValue(), ExtensionFill.TRANSPARENT);
        int fillArgb = switch (fill) {
            case TRANSPARENT -> 0;
            case FOREGROUND -> foregroundArgb;
            case BACKGROUND -> backgroundArgb;
            case WHITE -> 0xFFFFFFFF;
            case BLACK -> 0xFF000000;
        };
        return new Result(newW, newH, offsetX, offsetY, fillArgb);
    }

    private void configureControls() {
        currentLabel.setText(String.format(Locale.ROOT, "Current: %d × %d px", originalWidth, originalHeight));
        currentLabel.getStyleClass().add("dialog-hint");

        widthField.setText(Integer.toString(originalWidth));
        widthField.setPromptText("Width (px)");
        widthField.setTooltip(new Tooltip("New canvas width in pixels (1 to " + DocumentLimits.MAX_SIDE + ")"));
        widthField.setAccessibleText("Canvas Width");
        widthField.textProperty().addListener((obs, oldVal, newVal) -> validateInputs());

        heightField.setText(Integer.toString(originalHeight));
        heightField.setPromptText("Height (px)");
        heightField.setTooltip(new Tooltip("New canvas height in pixels (1 to " + DocumentLimits.MAX_SIDE + ")"));
        heightField.setAccessibleText("Canvas Height");
        heightField.textProperty().addListener((obs, oldVal, newVal) -> validateInputs());

        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                ToggleButton btn = new ToggleButton(ANCHOR_LABELS[row][col]);
                btn.getStyleClass().add("anchor-cell-button");
                btn.setToggleGroup(anchorGroup);
                btn.setTooltip(new Tooltip("Anchor " + ANCHOR_NAMES[row][col]));
                btn.setAccessibleText("Anchor " + ANCHOR_NAMES[row][col]);
                final int c = col;
                final int r = row;
                btn.setOnAction(e -> {
                    syncingAnchor = true;
                    try {
                        anchorCol = c;
                        anchorRow = r;
                        btn.setSelected(true);
                    } finally {
                        syncingAnchor = false;
                    }
                    validateInputs();
                });
                anchorButtons[row][col] = btn;
            }
        }
        anchorButtons[1][1].setSelected(true);
        anchorGroup.selectedToggleProperty().addListener((obs, oldT, newT) -> {
            if (!syncingAnchor && newT == null && oldT != null) {
                syncingAnchor = true;
                try {
                    anchorGroup.selectToggle(oldT);
                } finally {
                    syncingAnchor = false;
                }
            }
        });

        fillCombo.getItems().addAll(ExtensionFill.values());
        fillCombo.getSelectionModel().select(ExtensionFill.TRANSPARENT);
        fillCombo.setMaxWidth(Double.MAX_VALUE);
        fillCombo.setTooltip(new Tooltip("Color used to fill newly added canvas area"));
        fillCombo.setAccessibleText("Canvas Extension Color");

        summaryLabel.getStyleClass().add("dialog-hint");
        errorLabel.getStyleClass().add("validation-error");
        errorLabel.setWrapText(true);
    }

    private VBox buildContent() {
        GridPane anchorGrid = new GridPane();
        anchorGrid.getStyleClass().add("anchor-grid");
        anchorGrid.setAlignment(Pos.CENTER_LEFT);
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                anchorGrid.add(anchorButtons[row][col], col, row);
            }
        }

        GridPane grid = new GridPane();
        grid.getStyleClass().add("dialog-grid");
        grid.add(new Label("Width (px)"), 0, 0);
        grid.add(widthField, 1, 0);
        grid.add(new Label("Height (px)"), 0, 1);
        grid.add(heightField, 1, 1);
        grid.add(new Label("Anchor"), 0, 2);
        grid.add(anchorGrid, 1, 2);
        grid.add(new Label("Extension Fill"), 0, 3);
        grid.add(fillCombo, 1, 3);

        GridPane.setHgrow(widthField, Priority.ALWAYS);
        GridPane.setHgrow(heightField, Priority.ALWAYS);
        GridPane.setHgrow(fillCombo, Priority.ALWAYS);

        VBox content = new VBox(10, currentLabel, grid, summaryLabel, errorLabel);
        content.getStyleClass().add("dialog-content");
        return content;
    }

    private void validateInputs() {
        String error = computeValidationError();
        boolean valid = error == null;
        resizeButton.setDisable(!valid);
        errorLabel.setText(valid ? "" : error);
        errorLabel.setVisible(!valid);
        errorLabel.setManaged(!valid);

        if (valid) {
            Result res = buildResultOrNull();
            int dw = res.width() - originalWidth;
            int dh = res.height() - originalHeight;
            summaryLabel.setText(String.format(
                    Locale.ROOT,
                    "New: %d × %d px (%+d × %+d px, offset %d, %d)",
                    res.width(),
                    res.height(),
                    dw,
                    dh,
                    res.anchorX(),
                    res.anchorY()));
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
}
