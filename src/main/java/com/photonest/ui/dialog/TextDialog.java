package com.photonest.ui.dialog;

import com.photonest.core.TextSpec;
import com.photonest.engine.TextRasterizer;
import java.util.List;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Window;

/**
 * Modal dialog for creating or re-editing a {@link TextSpec} (supports English, Gujarati, and
 * mixed Unicode scripts).
 */
public final class TextDialog extends Dialog<TextSpec> {

    private final TextArea textArea = new TextArea();
    private final ComboBox<String> fontFamilyCombo = new ComboBox<>();
    private final Spinner<Double> fontSizeSpinner;
    private final ColorPicker colorPicker = new ColorPicker();
    private final ToggleButton boldButton = new ToggleButton("B");
    private final ToggleButton italicButton = new ToggleButton("I");
    private final ComboBox<TextSpec.Alignment> alignmentCombo = new ComboBox<>();
    private final ButtonType okButtonType = new ButtonType("OK", ButtonData.OK_DONE);
    private final Button okButton;

    public TextDialog(Window owner, TextSpec initial) {
        TextSpec base = initial != null ? initial : TextSpec.defaults();

        if (owner != null) {
            initOwner(owner);
        }
        setTitle(base.text().isBlank() ? "Add Text Layer" : "Edit Text Layer");
        setHeaderText("Enter text and typography settings");
        setResizable(true);

        getDialogPane().getStyleClass().addAll("photonest-dialog", "text-dialog");
        getDialogPane().getButtonTypes().addAll(okButtonType, ButtonType.CANCEL);

        this.fontSizeSpinner = new Spinner<>(
                new SpinnerValueFactory.DoubleSpinnerValueFactory(
                        TextSpec.MIN_FONT_SIZE,
                        TextSpec.MAX_FONT_SIZE,
                        base.fontSize(),
                        1.0));
        this.okButton = (Button) getDialogPane().lookupButton(okButtonType);
        okButton.setDefaultButton(true);
        okButton.setTooltip(new Tooltip("Apply text to layer"));
        okButton.setAccessibleText("Apply text");

        Button cancelButton = (Button) getDialogPane().lookupButton(ButtonType.CANCEL);
        cancelButton.setTooltip(new Tooltip("Cancel text edit"));
        cancelButton.setAccessibleText("Cancel");

        configureControls(base);
        getDialogPane().setContent(buildContent());

        okButton.disableProperty().bind(Bindings.createBooleanBinding(
                () -> textArea.getText() == null || textArea.getText().isBlank(),
                textArea.textProperty()));

        setOnShown(e -> Platform.runLater(textArea::requestFocus));
        setResultConverter(buttonType -> buttonType == okButtonType ? buildSpec() : null);
    }

    public TextArea textArea() {
        return textArea;
    }

    public ComboBox<String> fontFamilyCombo() {
        return fontFamilyCombo;
    }

    public Spinner<Double> fontSizeSpinner() {
        return fontSizeSpinner;
    }

    public ColorPicker colorPicker() {
        return colorPicker;
    }

    public ToggleButton boldButton() {
        return boldButton;
    }

    public ToggleButton italicButton() {
        return italicButton;
    }

    public ComboBox<TextSpec.Alignment> alignmentCombo() {
        return alignmentCombo;
    }

    public Button okButton() {
        return okButton;
    }

    public TextSpec buildSpec() {
        String text = textArea.getText() == null ? "" : textArea.getText();
        String family = fontFamilyCombo.getValue();
        if (family == null || family.isBlank()) {
            family = "SansSerif";
        }
        fontSizeSpinner.increment(0);
        Double sizeVal = fontSizeSpinner.getValue();
        double size = sizeVal != null ? sizeVal : 36.0;
        int argb = NewDocumentDialog.toArgb(colorPicker.getValue());
        TextSpec.Alignment alignment = alignmentCombo.getValue() != null
                ? alignmentCombo.getValue()
                : TextSpec.Alignment.LEFT;
        return new TextSpec(
                text,
                family,
                size,
                argb,
                boldButton.isSelected(),
                italicButton.isSelected(),
                alignment);
    }

    private void configureControls(TextSpec base) {
        textArea.setText(base.text());
        textArea.setPromptText("Type text (English, ગુજરાતી, or mixed)...");
        textArea.setWrapText(true);
        textArea.setPrefRowCount(4);
        textArea.setPrefColumnCount(32);
        textArea.getStyleClass().add("text-dialog-area");
        textArea.setTooltip(new Tooltip("Text content (supports multi-line Unicode)"));
        textArea.setAccessibleText("Text content");

        List<String> families = TextRasterizer.availableFontFamilies();
        fontFamilyCombo.getItems().setAll(families);
        fontFamilyCombo.setPrefWidth(200);
        fontFamilyCombo.setTooltip(new Tooltip("Font family"));
        fontFamilyCombo.setAccessibleText("Font family");
        if (families.contains(base.fontFamily())) {
            fontFamilyCombo.getSelectionModel().select(base.fontFamily());
        } else if (families.contains("SansSerif")) {
            fontFamilyCombo.getSelectionModel().select("SansSerif");
        } else if (!families.isEmpty()) {
            fontFamilyCombo.getSelectionModel().selectFirst();
        }

        fontSizeSpinner.setEditable(true);
        fontSizeSpinner.setPrefWidth(100);
        fontSizeSpinner.setTooltip(new Tooltip("Font size in pixels (4 to 1000)"));
        fontSizeSpinner.setAccessibleText("Font size");
        fontSizeSpinner.focusedProperty().addListener((obs, wasFocused, isFocused) -> {
            if (!isFocused) {
                commitSpinnerEditor();
            }
        });

        colorPicker.setValue(fromArgb(base.argb()));
        colorPicker.setTooltip(new Tooltip("Text colour"));
        colorPicker.setAccessibleText("Text colour");

        boldButton.setSelected(base.bold());
        boldButton.getStyleClass().addAll("text-style-toggle", "text-style-bold");
        boldButton.setTooltip(new Tooltip("Bold"));
        boldButton.setAccessibleText("Bold");

        italicButton.setSelected(base.italic());
        italicButton.getStyleClass().addAll("text-style-toggle", "text-style-italic");
        italicButton.setTooltip(new Tooltip("Italic"));
        italicButton.setAccessibleText("Italic");

        alignmentCombo.getItems().setAll(TextSpec.Alignment.values());
        alignmentCombo.getSelectionModel().select(base.alignment());
        alignmentCombo.setTooltip(new Tooltip("Text alignment"));
        alignmentCombo.setAccessibleText("Text alignment");
    }

    private void commitSpinnerEditor() {
        String raw = fontSizeSpinner.getEditor().getText();
        if (raw == null || raw.isBlank()) {
            return;
        }
        try {
            double parsed = Double.parseDouble(raw.trim());
            if (Double.isFinite(parsed)) {
                double clamped = Math.clamp(parsed, TextSpec.MIN_FONT_SIZE, TextSpec.MAX_FONT_SIZE);
                fontSizeSpinner.getValueFactory().setValue(clamped);
            }
        } catch (NumberFormatException ignored) {
            fontSizeSpinner.getEditor().setText(String.valueOf(fontSizeSpinner.getValue()));
        }
    }

    private VBox buildContent() {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("dialog-grid");

        grid.add(new Label("Font:"), 0, 0);
        grid.add(fontFamilyCombo, 1, 0);
        grid.add(new Label("Size:"), 2, 0);
        grid.add(fontSizeSpinner, 3, 0);

        HBox styleRow = new HBox(8, boldButton, italicButton, colorPicker);
        styleRow.setAlignment(Pos.CENTER_LEFT);
        grid.add(new Label("Style:"), 0, 1);
        grid.add(styleRow, 1, 1);
        grid.add(new Label("Align:"), 2, 1);
        grid.add(alignmentCombo, 3, 1);

        VBox.setVgrow(textArea, Priority.ALWAYS);
        VBox box = new VBox(10, grid, textArea);
        box.getStyleClass().add("dialog-content");
        return box;
    }

    private static Color fromArgb(int argb) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        return Color.rgb(r, g, b, a / 255.0);
    }
}
