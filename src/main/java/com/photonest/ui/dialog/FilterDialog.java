package com.photonest.ui.dialog;

import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import com.photonest.ui.FilterPreviewSession;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Slider;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Dynamic modal filter dialog generated declaratively from {@link FilterRegistry.Entry#params()}
 * ({@link ParamSpec}) without reflection or hardcoded filter IDs.
 */
public final class FilterDialog<P> extends Dialog<P> {

    private record ChoiceItem(Enum<?> value, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private final FilterPreviewSession<P> previewSession;
    private final FilterRegistry.Entry<P> entry;
    private final Map<String, Control> controlsByKey = new LinkedHashMap<>();
    private final Map<String, Label> valueLabelsByKey = new LinkedHashMap<>();
    private final List<Runnable> resetters = new ArrayList<>();
    private final FilterDialogSupport.Controls sharedControls;

    private boolean updatingControls;

    public FilterDialog(Window owner, FilterPreviewSession<P> previewSession) {
        this.previewSession = Objects.requireNonNull(previewSession, "previewSession");
        this.entry = previewSession.entry();

        this.sharedControls = FilterDialogSupport.configureDialog(
                this,
                owner,
                entry.displayName(),
                entry.category().displayName() + " — " + entry.displayName(),
                previewSession,
                this::currentParams,
                enabled -> previewSession.requestPreview(currentParams(), enabled),
                this::resetToDefaults);

        getDialogPane().setContent(buildContent());
        previewSession.requestPreview(currentParams(), sharedControls.previewCheckBox().isSelected());
    }

    public FilterRegistry.Entry<P> entry() {
        return entry;
    }

    public FilterPreviewSession<P> previewSession() {
        return previewSession;
    }

    public Control controlForParam(String key) {
        return controlsByKey.get(key);
    }

    public Label valueLabelForParam(String key) {
        return valueLabelsByKey.get(key);
    }

    public CheckBox previewCheckBox() {
        return sharedControls.previewCheckBox();
    }

    public Button resetButton() {
        return sharedControls.resetButton();
    }

    public Button applyButton() {
        return sharedControls.applyButton();
    }

    public Button cancelButton() {
        return sharedControls.cancelButton();
    }

    public P currentParams() {
        Map<String, Object> values = new LinkedHashMap<>(entry.codec().toMap(previewSession.initialParams()));
        for (ParamSpec spec : entry.params()) {
            Control control = controlsByKey.get(spec.key());
            switch (spec) {
                case ParamSpec.DoubleRange d -> {
                    Slider slider = (Slider) control;
                    values.put(d.key(), clampDoubleValue(slider.getValue(), d));
                }
                case ParamSpec.IntRange r -> {
                    Slider slider = (Slider) control;
                    values.put(r.key(), snapIntValue(slider.getValue(), r));
                }
                case ParamSpec.Bool b -> {
                    CheckBox box = (CheckBox) control;
                    values.put(b.key(), box.isSelected());
                }
                case ParamSpec.Choice<?> c -> {
                    @SuppressWarnings("unchecked")
                    ComboBox<ChoiceItem> combo = (ComboBox<ChoiceItem>) control;
                    ChoiceItem selected = combo.getValue();
                    values.put(c.key(), selected != null ? selected.value() : c.defaultValue());
                }
            }
        }
        return entry.codec().fromMap(values);
    }

    private VBox buildContent() {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("dialog-grid");

        ColumnConstraints labelCol = new ColumnConstraints();
        labelCol.setMinWidth(110.0);
        ColumnConstraints controlCol = new ColumnConstraints();
        controlCol.setHgrow(Priority.ALWAYS);
        controlCol.setMinWidth(210.0);
        grid.getColumnConstraints().addAll(labelCol, controlCol);

        int row = 0;
        for (ParamSpec spec : entry.params()) {
            row = addParamRow(grid, row, spec);
        }

        Node paramsBody = grid;
        if (entry.params().size() > 6) {
            ScrollPane scroll = new ScrollPane(grid);
            scroll.getStyleClass().add("filter-params-scroll");
            scroll.setFitToWidth(true);
            scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
            scroll.setPrefViewportHeight(280.0);
            paramsBody = scroll;
        }

        VBox content = new VBox(12, paramsBody, sharedControls.footerBar());
        content.getStyleClass().addAll("dialog-content", "filter-dialog-content");
        return content;
    }

    private int addParamRow(GridPane grid, int row, ParamSpec spec) {
        switch (spec) {
            case ParamSpec.DoubleRange d -> addDoubleRow(grid, row, d);
            case ParamSpec.IntRange r -> addIntRow(grid, row, r);
            case ParamSpec.Bool b -> addBoolRow(grid, row, b);
            case ParamSpec.Choice<?> c -> addChoiceRow(grid, row, c);
        }
        return row + 1;
    }

    private void addDoubleRow(GridPane grid, int row, ParamSpec.DoubleRange spec) {
        Label nameLabel = new Label(spec.label());
        nameLabel.getStyleClass().add("panel-field-label");

        Slider slider = new Slider(spec.min(), spec.max(), spec.defaultValue());
        slider.getStyleClass().add("filter-param-slider");
        slider.setBlockIncrement(spec.step());
        slider.setTooltip(new Tooltip(String.format(
                Locale.ROOT, "%s (%s to %s)", spec.label(), formatDouble(spec.min(), spec.decimals()), formatDouble(spec.max(), spec.decimals()))));
        slider.setAccessibleText(spec.label());

        Label valLabel = new Label(formatDouble(spec.defaultValue(), spec.decimals()));
        valLabel.getStyleClass().addAll("dialog-value-label", "filter-value-label");
        valLabel.setMinWidth(Region.USE_PREF_SIZE);

        slider.valueProperty().addListener((obs, oldVal, newVal) -> {
            double clamped = clampDoubleValue(newVal.doubleValue(), spec);
            valLabel.setText(formatDouble(clamped, spec.decimals()));
            if (!updatingControls) {
                onControlChanged();
            }
        });

        HBox rowBox = new HBox(10, slider, valLabel);
        rowBox.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(slider, Priority.ALWAYS);

        grid.add(nameLabel, 0, row);
        grid.add(rowBox, 1, row);
        controlsByKey.put(spec.key(), slider);
        valueLabelsByKey.put(spec.key(), valLabel);
        resetters.add(() -> {
            slider.setValue(spec.defaultValue());
            valLabel.setText(formatDouble(spec.defaultValue(), spec.decimals()));
        });
    }

    private void addIntRow(GridPane grid, int row, ParamSpec.IntRange spec) {
        Label nameLabel = new Label(spec.label());
        nameLabel.getStyleClass().add("panel-field-label");

        Slider slider = new Slider(spec.min(), spec.max(), spec.defaultValue());
        slider.getStyleClass().add("filter-param-slider");
        slider.setBlockIncrement(spec.step());
        slider.setTooltip(new Tooltip(spec.label() + " (" + spec.min() + " to " + spec.max() + ")"));
        slider.setAccessibleText(spec.label());

        Label valLabel = new Label(Integer.toString(spec.defaultValue()));
        valLabel.getStyleClass().addAll("dialog-value-label", "filter-value-label");
        valLabel.setMinWidth(Region.USE_PREF_SIZE);

        slider.valueProperty().addListener((obs, oldVal, newVal) -> {
            int snapped = snapIntValue(newVal.doubleValue(), spec);
            valLabel.setText(Integer.toString(snapped));
            if (!updatingControls) {
                onControlChanged();
            }
        });

        HBox rowBox = new HBox(10, slider, valLabel);
        rowBox.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(slider, Priority.ALWAYS);

        grid.add(nameLabel, 0, row);
        grid.add(rowBox, 1, row);
        controlsByKey.put(spec.key(), slider);
        valueLabelsByKey.put(spec.key(), valLabel);
        resetters.add(() -> {
            slider.setValue(spec.defaultValue());
            valLabel.setText(Integer.toString(spec.defaultValue()));
        });
    }

    private void addBoolRow(GridPane grid, int row, ParamSpec.Bool spec) {
        CheckBox checkBox = new CheckBox(spec.label());
        checkBox.setSelected(spec.defaultValue());
        checkBox.setTooltip(new Tooltip(spec.label()));
        checkBox.setAccessibleText(spec.label());
        checkBox.selectedProperty().addListener((obs, oldVal, newVal) -> {
            if (!updatingControls) {
                onControlChanged();
            }
        });

        grid.add(checkBox, 1, row);
        controlsByKey.put(spec.key(), checkBox);
        resetters.add(() -> checkBox.setSelected(spec.defaultValue()));
    }

    private void addChoiceRow(GridPane grid, int row, ParamSpec.Choice<?> spec) {
        Label nameLabel = new Label(spec.label());
        nameLabel.getStyleClass().add("panel-field-label");

        ComboBox<ChoiceItem> combo = new ComboBox<>();
        combo.setMaxWidth(Double.MAX_VALUE);
        combo.setTooltip(new Tooltip("Choose " + spec.label().toLowerCase(Locale.ROOT)));
        combo.setAccessibleText(spec.label());

        List<? extends Enum<?>> options = spec.options();
        List<String> labels = spec.optionLabels();
        ChoiceItem defaultItem = null;
        for (int i = 0; i < options.size(); i++) {
            ChoiceItem item = new ChoiceItem(options.get(i), labels.get(i));
            combo.getItems().add(item);
            if (options.get(i).equals(spec.defaultValue())) {
                defaultItem = item;
            }
        }
        if (defaultItem != null) {
            combo.getSelectionModel().select(defaultItem);
        }
        ChoiceItem resetTarget = defaultItem;
        combo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (!updatingControls && newVal != null) {
                onControlChanged();
            }
        });

        grid.add(nameLabel, 0, row);
        grid.add(combo, 1, row);
        controlsByKey.put(spec.key(), combo);
        resetters.add(() -> {
            if (resetTarget != null) {
                combo.getSelectionModel().select(resetTarget);
            }
        });
    }

    private void resetToDefaults() {
        updatingControls = true;
        try {
            for (Runnable resetter : resetters) {
                resetter.run();
            }
        } finally {
            updatingControls = false;
        }
        onControlChanged();
    }

    private void onControlChanged() {
        previewSession.requestPreview(currentParams(), sharedControls.previewCheckBox().isSelected());
    }

    private static double clampDoubleValue(double raw, ParamSpec.DoubleRange spec) {
        return Math.clamp(raw, spec.min(), spec.max());
    }

    private static int snapIntValue(double raw, ParamSpec.IntRange spec) {
        int step = spec.step();
        int offset = Math.round((float) ((raw - spec.min()) / step)) * step;
        return Math.clamp(spec.min() + offset, spec.min(), spec.max());
    }

    private static String formatDouble(double value, int decimals) {
        return String.format(Locale.ROOT, "%." + decimals + "f", value);
    }
}
