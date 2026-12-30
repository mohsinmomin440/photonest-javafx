package com.photonest.ui.dialog;

import com.photonest.io.ImageExporter;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.Slider;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;

/**
 * Dialog for choosing export format (PNG or JPG), JPG compression quality, and output destination.
 * Optionally displays a Phase 1 notice banner when invoked from Save / Save As.
 */
public final class ExportDialog extends Dialog<ExportDialog.Result> {

    public record Result(Path file, ImageExporter.Format format, double jpgQuality) {}

    private static final double DEFAULT_JPG_QUALITY_PERCENT = 90.0;

    private final ComboBox<ImageExporter.Format> formatCombo = new ComboBox<>();
    private final TextField pathField = new TextField();
    private final Button browseButton = new Button("Browse...");
    private final Slider qualitySlider = new Slider(10.0, 100.0, DEFAULT_JPG_QUALITY_PERCENT);
    private final Label qualityTitleLabel = new Label("JPG Quality");
    private final Label qualityValueLabel = new Label("90%");
    private final Label formatHintLabel = new Label();
    private final Label saveNoticeLabel = new Label(
            "Phase 1 saves a flattened PNG or JPG image and does not preserve layers. "
                    + "Multi-layer .pnest project files arrive in Phase 5.");
    private final Label errorLabel = new Label();
    private final ButtonType exportButtonType;
    private final Button exportButton;

    private Path initialDirectory;
    private boolean updatingFields;

    public ExportDialog(
            Window owner,
            String defaultBaseName,
            Path initialDirectory,
            Path preselectedFile,
            ImageExporter.Format initialFormat,
            boolean saveNoticeVisible) {
        if (owner != null) {
            initOwner(owner);
        }
        this.initialDirectory = initialDirectory;

        String actionLabel = saveNoticeVisible ? "Save" : "Export";
        setTitle(saveNoticeVisible ? "Save Image" : "Export Image");
        setHeaderText(saveNoticeVisible
                ? "Save flattened image as PNG or JPG"
                : "Export flattened image");
        setResizable(false);

        getDialogPane().getStyleClass().add("photonest-dialog");
        this.exportButtonType = new ButtonType(actionLabel, ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(exportButtonType, ButtonType.CANCEL);

        this.exportButton = (Button) getDialogPane().lookupButton(exportButtonType);
        exportButton.setDefaultButton(true);
        exportButton.setTooltip(new Tooltip(actionLabel + " image to the selected file"));
        exportButton.setAccessibleText(actionLabel);

        Button cancelButton = (Button) getDialogPane().lookupButton(ButtonType.CANCEL);
        cancelButton.setTooltip(new Tooltip("Cancel " + actionLabel.toLowerCase(Locale.ROOT)));
        cancelButton.setAccessibleText("Cancel");

        configureControls(defaultBaseName, preselectedFile, initialFormat, saveNoticeVisible);
        getDialogPane().setContent(buildContent(saveNoticeVisible));

        setResultConverter(buttonType -> buttonType == exportButtonType ? buildResultOrNull() : null);
        validateInputs();
    }

    public ComboBox<ImageExporter.Format> formatCombo() {
        return formatCombo;
    }

    public TextField pathField() {
        return pathField;
    }

    public Button browseButton() {
        return browseButton;
    }

    public Slider qualitySlider() {
        return qualitySlider;
    }

    public Label qualityValueLabel() {
        return qualityValueLabel;
    }

    public Label saveNoticeLabel() {
        return saveNoticeLabel;
    }

    public Label errorLabel() {
        return errorLabel;
    }

    public Button exportButton() {
        return exportButton;
    }

    private void configureControls(
            String defaultBaseName,
            Path preselectedFile,
            ImageExporter.Format initialFormat,
            boolean saveNoticeVisible) {
        ImageExporter.Format chosenFormat = initialFormat != null ? initialFormat : ImageExporter.Format.PNG;

        formatCombo.getItems().addAll(ImageExporter.Format.PNG, ImageExporter.Format.JPG);
        formatCombo.setButtonCell(new FormatCell());
        formatCombo.setCellFactory(lv -> new FormatCell());
        formatCombo.setMaxWidth(Double.MAX_VALUE);
        formatCombo.getSelectionModel().select(chosenFormat);
        formatCombo.setTooltip(new Tooltip("Choose PNG (with transparency) or JPG (flattened on white)"));
        formatCombo.setAccessibleText("Export Format");
        formatCombo.valueProperty().addListener((obs, oldFmt, newFmt) -> onFormatChanged(newFmt));

        pathField.setPromptText("Choose output file path...");
        pathField.setTooltip(new Tooltip("Destination file path"));
        pathField.setAccessibleText("Destination File Path");
        pathField.textProperty().addListener((obs, oldVal, newVal) -> onPathTextChanged());

        browseButton.setTooltip(new Tooltip("Browse for destination folder and file name"));
        browseButton.setAccessibleText("Browse for file");
        browseButton.setOnAction(e -> openFileChooser());

        qualitySlider.setBlockIncrement(5.0);
        qualitySlider.setMajorTickUnit(30.0);
        qualitySlider.setShowTickMarks(false);
        qualitySlider.setTooltip(new Tooltip("JPG compression quality (10% to 100%)"));
        qualitySlider.setAccessibleText("JPG Quality");
        qualitySlider.valueProperty().addListener((obs, oldVal, newVal) ->
                qualityValueLabel.setText(Math.round(newVal.doubleValue()) + "%"));

        saveNoticeLabel.getStyleClass().add("notice-banner");
        saveNoticeLabel.setWrapText(true);
        saveNoticeLabel.setVisible(saveNoticeVisible);
        saveNoticeLabel.setManaged(saveNoticeVisible);

        formatHintLabel.getStyleClass().add("dialog-hint");
        formatHintLabel.setWrapText(true);
        errorLabel.getStyleClass().add("validation-error");
        errorLabel.setWrapText(true);

        Path initialPath = resolveInitialPath(defaultBaseName, preselectedFile, chosenFormat);
        if (initialPath != null) {
            updatingFields = true;
            try {
                pathField.setText(initialPath.toString());
            } finally {
                updatingFields = false;
            }
        }
        syncFormatUi(chosenFormat);
    }

    private VBox buildContent(boolean saveNoticeVisible) {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("dialog-grid");

        HBox pathRow = new HBox(8, pathField, browseButton);
        pathRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(pathField, Priority.ALWAYS);

        HBox qualityRow = new HBox(10, qualitySlider, qualityValueLabel);
        qualityRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(qualitySlider, Priority.ALWAYS);
        qualityValueLabel.getStyleClass().add("dialog-value-label");

        grid.add(new Label("Format"), 0, 0);
        grid.add(formatCombo, 1, 0);
        grid.add(new Label("File"), 0, 1);
        grid.add(pathRow, 1, 1);
        grid.add(qualityTitleLabel, 0, 2);
        grid.add(qualityRow, 1, 2);

        GridPane.setHgrow(formatCombo, Priority.ALWAYS);
        GridPane.setHgrow(pathRow, Priority.ALWAYS);
        GridPane.setHgrow(qualityRow, Priority.ALWAYS);

        VBox content = new VBox(10);
        content.getStyleClass().add("dialog-content");
        if (saveNoticeVisible) {
            content.getChildren().add(saveNoticeLabel);
        }
        content.getChildren().addAll(grid, formatHintLabel, errorLabel);
        return content;
    }

    private void onFormatChanged(ImageExporter.Format newFormat) {
        if (newFormat == null) {
            return;
        }
        syncFormatUi(newFormat);
        if (!updatingFields) {
            String current = pathField.getText();
            if (current != null && !current.isBlank()) {
                String updated = replaceKnownExtension(current.trim(), newFormat);
                if (!updated.equals(current.trim())) {
                    updatingFields = true;
                    try {
                        pathField.setText(updated);
                    } finally {
                        updatingFields = false;
                    }
                }
            }
        }
        validateInputs();
    }

    private void onPathTextChanged() {
        if (!updatingFields) {
            String raw = pathField.getText();
            if (raw != null) {
                String lower = raw.trim().toLowerCase(Locale.ROOT);
                if (lower.endsWith(".png")) {
                    selectFormatWithoutRewritingPath(ImageExporter.Format.PNG);
                } else if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
                    selectFormatWithoutRewritingPath(ImageExporter.Format.JPG);
                }
            }
        }
        validateInputs();
    }

    private void selectFormatWithoutRewritingPath(ImageExporter.Format fmt) {
        if (formatCombo.getValue() == fmt) {
            return;
        }
        updatingFields = true;
        try {
            formatCombo.getSelectionModel().select(fmt);
            syncFormatUi(fmt);
        } finally {
            updatingFields = false;
        }
    }

    private void syncFormatUi(ImageExporter.Format format) {
        boolean isJpg = format == ImageExporter.Format.JPG;
        qualityTitleLabel.setDisable(!isJpg);
        qualitySlider.setDisable(!isJpg);
        qualityValueLabel.setDisable(!isJpg);
        formatHintLabel.setText(isJpg
                ? "JPG does not support transparency; transparent areas are flattened onto white."
                : "PNG is lossless and preserves transparency.");
    }

    private void openFileChooser() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Choose Output File");
        FileChooser.ExtensionFilter pngFilter = new FileChooser.ExtensionFilter("PNG Image (*.png)", "*.png");
        FileChooser.ExtensionFilter jpgFilter = new FileChooser.ExtensionFilter("JPEG Image (*.jpg, *.jpeg)", "*.jpg", "*.jpeg");
        chooser.getExtensionFilters().addAll(pngFilter, jpgFilter);

        ImageExporter.Format currentFormat = Objects.requireNonNullElse(
                formatCombo.getValue(), ImageExporter.Format.PNG);
        chooser.setSelectedExtensionFilter(
                currentFormat == ImageExporter.Format.JPG ? jpgFilter : pngFilter);

        Path existing = tryParsePath(pathField.getText());
        if (existing != null) {
            Path parent = existing.toAbsolutePath().getParent();
            if (parent != null && Files.isDirectory(parent)) {
                chooser.setInitialDirectory(parent.toFile());
            }
            if (existing.getFileName() != null) {
                chooser.setInitialFileName(existing.getFileName().toString());
            }
        } else if (initialDirectory != null && Files.isDirectory(initialDirectory)) {
            chooser.setInitialDirectory(initialDirectory.toFile());
        }

        Window owner = getDialogPane().getScene() != null ? getDialogPane().getScene().getWindow() : null;
        File chosen = chooser.showSaveDialog(owner);
        if (chosen != null) {
            Path chosenPath = chosen.toPath();
            String ext = currentFormat == ImageExporter.Format.JPG ? ".jpg" : ".png";
            String name = chosenPath.getFileName() != null ? chosenPath.getFileName().toString() : "";
            String lower = name.toLowerCase(Locale.ROOT);
            if (!lower.endsWith(".png") && !lower.endsWith(".jpg") && !lower.endsWith(".jpeg")) {
                chosenPath = chosenPath.resolveSibling(name + ext);
            }
            initialDirectory = chosenPath.toAbsolutePath().getParent();
            pathField.setText(chosenPath.toString());
        }
    }

    private void validateInputs() {
        String error = computeValidationError();
        boolean valid = error == null;
        exportButton.setDisable(!valid);
        errorLabel.setText(valid ? "" : error);
        errorLabel.setVisible(!valid);
        errorLabel.setManaged(!valid);
    }

    private String computeValidationError() {
        String raw = pathField.getText();
        if (raw == null || raw.isBlank()) {
            return "Choose a destination file path.";
        }
        Path path = tryParsePath(raw.trim());
        if (path == null || path.getFileName() == null) {
            return "Invalid destination file path.";
        }
        if (Files.isDirectory(path)) {
            return "Destination path is an existing folder.";
        }
        Path parent = path.toAbsolutePath().getParent();
        if (parent == null || !Files.isDirectory(parent)) {
            return "Destination folder does not exist.";
        }
        return null;
    }

    private Result buildResultOrNull() {
        if (computeValidationError() != null) {
            return null;
        }
        ImageExporter.Format format = Objects.requireNonNullElse(formatCombo.getValue(), ImageExporter.Format.PNG);
        String normalized = ensureFormatExtension(pathField.getText().trim(), format);
        Path target = Path.of(normalized);
        double quality = Math.clamp(qualitySlider.getValue() / 100.0, 0.1, 1.0);
        return new Result(target, format, quality);
    }

    private Path resolveInitialPath(
            String defaultBaseName, Path preselectedFile, ImageExporter.Format chosenFormat) {
        String ext = chosenFormat == ImageExporter.Format.JPG ? ".jpg" : ".png";
        if (preselectedFile != null) {
            String updated = replaceKnownExtension(preselectedFile.toString(), chosenFormat);
            return Path.of(updated);
        }
        if (initialDirectory != null && Files.isDirectory(initialDirectory)) {
            String base = stripExtension(
                    (defaultBaseName == null || defaultBaseName.isBlank()) ? "Untitled" : defaultBaseName);
            return initialDirectory.resolve(base + ext);
        }
        return null;
    }

    private static String replaceKnownExtension(String rawPath, ImageExporter.Format format) {
        String ext = format == ImageExporter.Format.JPG ? ".jpg" : ".png";
        String lower = rawPath.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".bmp") || lower.endsWith(".gif")) {
            return rawPath.substring(0, rawPath.length() - 4) + ext;
        }
        if (lower.endsWith(".jpeg")) {
            return rawPath.substring(0, rawPath.length() - 5) + ext;
        }
        return rawPath;
    }

    private static String ensureFormatExtension(String rawPath, ImageExporter.Format format) {
        String lower = rawPath.toLowerCase(Locale.ROOT);
        if (format == ImageExporter.Format.PNG && lower.endsWith(".png")) {
            return rawPath;
        }
        if (format == ImageExporter.Format.JPG && (lower.endsWith(".jpg") || lower.endsWith(".jpeg"))) {
            return rawPath;
        }
        String replaced = replaceKnownExtension(rawPath, format);
        if (!replaced.equals(rawPath)) {
            return replaced;
        }
        return rawPath + (format == ImageExporter.Format.JPG ? ".jpg" : ".png");
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static Path tryParsePath(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Path.of(raw.trim());
        } catch (InvalidPathException ex) {
            return null;
        }
    }

    private static final class FormatCell extends ListCell<ImageExporter.Format> {
        @Override
        protected void updateItem(ImageExporter.Format item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setText(null);
            } else {
                setText(item == ImageExporter.Format.PNG
                        ? "PNG — Lossless (keeps transparency)"
                        : "JPG — Compressed (flattened on white)");
            }
        }
    }
}
