package com.photonest.ui.panel;

import com.photonest.session.EditorContext;
import com.photonest.tool.Tool;
import com.photonest.tool.ToolRegistry;
import com.photonest.ui.EditorActions;
import com.photonest.ui.Icons;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Toggle;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;

/**
 * Left vertical tool strip built dynamically from {@link ToolRegistry}, paired with a footer
 * foreground/background colour swatch widget and Swap ({@code X}) / Reset ({@code D}) controls.
 */
public final class ToolBarPanel extends VBox {

    private static final int TOOL_COLUMNS = 2;

    private final EditorContext context;
    private final EditorActions actions;
    private final Consumer<Boolean> colorSlotSelector;

    private final ToggleGroup toolGroup = new ToggleGroup();
    private final Map<String, ToggleButton> buttonsByToolId = new LinkedHashMap<>();
    private final Map<ToggleButton, Tool> toolsByButton = new LinkedHashMap<>();

    private final Rectangle bgSwatchRect = new Rectangle(18, 18);
    private final Rectangle fgSwatchRect = new Rectangle(18, 18);
    private final Button bgSwatchButton = new Button();
    private final Button fgSwatchButton = new Button();
    private final Button swapButton = new Button();
    private final Button resetButton = new Button();

    private boolean syncingFromModel;
    private boolean disposed;

    private final ChangeListener<Tool> activeToolListener = (obs, oldVal, newVal) -> syncActiveTool();
    private final ChangeListener<Number> fgListener = (obs, oldVal, newVal) -> syncSwatches();
    private final ChangeListener<Number> bgListener = (obs, oldVal, newVal) -> syncSwatches();

    public ToolBarPanel(EditorContext context, EditorActions actions) {
        this(context, actions, null);
    }

    public ToolBarPanel(
            EditorContext context,
            EditorActions actions,
            Consumer<Boolean> colorSlotSelector) {
        super(6);
        this.context = Objects.requireNonNull(context, "context");
        this.actions = Objects.requireNonNull(actions, "actions");
        this.colorSlotSelector = colorSlotSelector;

        getStyleClass().add("tool-strip");
        setAlignment(Pos.TOP_CENTER);

        buildToolButtons();

        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);

        VBox colorFooter = buildColorFooter();
        getChildren().addAll(spacer, colorFooter);

        context.activeToolProperty().addListener(activeToolListener);
        context.foregroundArgbProperty().addListener(fgListener);
        context.backgroundArgbProperty().addListener(bgListener);

        syncActiveTool();
        syncSwatches();
    }

    public ToggleButton buttonForTool(String toolId) {
        return toolId == null ? null : buttonsByToolId.get(toolId);
    }

    public Map<String, ToggleButton> toolButtons() {
        return Collections.unmodifiableMap(buttonsByToolId);
    }

    public Button foregroundButton() {
        return fgSwatchButton;
    }

    public Button backgroundButton() {
        return bgSwatchButton;
    }

    public Button swapButton() {
        return swapButton;
    }

    public Button resetButton() {
        return resetButton;
    }

    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        context.activeToolProperty().removeListener(activeToolListener);
        context.foregroundArgbProperty().removeListener(fgListener);
        context.backgroundArgbProperty().removeListener(bgListener);
    }

    /** Two columns, so that every tool and the colour swatches fit at the minimum window height. */
    private void buildToolButtons() {
        GridPane grid = new GridPane();
        grid.setHgap(2);
        grid.setVgap(2);
        grid.setAlignment(Pos.TOP_CENTER);
        int index = 0;
        for (ToolRegistry.Entry entry : context.toolRegistry().entries()) {
            Tool tool = entry.tool();
            ToggleButton button = new ToggleButton();
            button.setGraphic(Icons.forTool(tool.id(), 18));
            button.getStyleClass().add("tool-button");
            String tooltipText = !entry.tooltipDescription().isBlank()
                    ? entry.tooltipDescription()
                    : (entry.shortcutKey().isEmpty()
                            ? entry.displayName()
                            : entry.displayName() + " (" + entry.shortcutKey() + ")");
            button.setTooltip(new Tooltip(tooltipText));
            button.setAccessibleText(entry.displayName());
            button.setToggleGroup(toolGroup);

            buttonsByToolId.put(tool.id(), button);
            toolsByButton.put(button, tool);
            grid.add(button, index % TOOL_COLUMNS, index / TOOL_COLUMNS);
            index++;
        }
        getChildren().add(grid);

        toolGroup.selectedToggleProperty().addListener((obs, oldToggle, newToggle) -> {
            if (syncingFromModel) {
                return;
            }
            if (newToggle == null) {
                syncActiveTool();
                return;
            }
            if (newToggle instanceof ToggleButton btn) {
                Tool selected = toolsByButton.get(btn);
                if (selected != null && context.activeTool() != selected) {
                    actions.selectTool(selected);
                }
            }
        });
    }

    private VBox buildColorFooter() {
        bgSwatchRect.setArcWidth(3);
        bgSwatchRect.setArcHeight(3);
        bgSwatchRect.getStyleClass().add("tool-swatch-rect");

        fgSwatchRect.setArcWidth(3);
        fgSwatchRect.setArcHeight(3);
        fgSwatchRect.getStyleClass().add("tool-swatch-rect");

        bgSwatchButton.setGraphic(bgSwatchRect);
        bgSwatchButton.getStyleClass().add("tool-swatch-button");
        bgSwatchButton.setAccessibleText("Background Colour");
        bgSwatchButton.relocate(14, 14);
        bgSwatchButton.setOnAction(e -> {
            if (colorSlotSelector != null) {
                colorSlotSelector.accept(Boolean.FALSE);
            } else {
                actions.swapColors();
            }
        });

        fgSwatchButton.setGraphic(fgSwatchRect);
        fgSwatchButton.getStyleClass().add("tool-swatch-button");
        fgSwatchButton.setAccessibleText("Foreground Colour");
        fgSwatchButton.relocate(2, 2);
        fgSwatchButton.setOnAction(e -> {
            if (colorSlotSelector != null) {
                colorSlotSelector.accept(Boolean.TRUE);
            }
        });

        Pane swatchStack = new Pane(bgSwatchButton, fgSwatchButton);
        swatchStack.getStyleClass().add("tool-swatch-stack");
        swatchStack.setMinSize(36, 36);
        swatchStack.setPrefSize(36, 36);
        swatchStack.setMaxSize(36, 36);

        swapButton.setGraphic(Icons.swapColors(12));
        swapButton.getStyleClass().add("tool-color-action-button");
        swapButton.setTooltip(new Tooltip("Swap Foreground and Background Colours (X)"));
        swapButton.setAccessibleText("Swap Colours");
        swapButton.setOnAction(e -> actions.swapColors());

        resetButton.setGraphic(Icons.resetColors(12));
        resetButton.getStyleClass().add("tool-color-action-button");
        resetButton.setTooltip(new Tooltip("Default Black and White Colours (D)"));
        resetButton.setAccessibleText("Reset Default Colours");
        resetButton.setOnAction(e -> actions.resetColors());

        HBox actionRow = new HBox(2, swapButton, resetButton);
        actionRow.setAlignment(Pos.CENTER);

        VBox footer = new VBox(5, swatchStack, actionRow);
        footer.getStyleClass().add("tool-color-footer");
        footer.setAlignment(Pos.CENTER);
        return footer;
    }

    private void syncActiveTool() {
        syncingFromModel = true;
        try {
            Tool active = context.activeTool();
            Toggle targetToggle = active != null ? buttonsByToolId.get(active.id()) : null;
            if (toolGroup.getSelectedToggle() != targetToggle) {
                toolGroup.selectToggle(targetToggle);
            }
        } finally {
            syncingFromModel = false;
        }
    }

    private void syncSwatches() {
        int fg = context.foregroundArgb();
        int bg = context.backgroundArgb();
        fgSwatchRect.setFill(argbToColor(fg));
        bgSwatchRect.setFill(argbToColor(bg));
        fgSwatchButton.setTooltip(new Tooltip("Foreground Colour " + formatHex(fg)));
        bgSwatchButton.setTooltip(new Tooltip("Background Colour " + formatHex(bg)));
    }

    private static Color argbToColor(int argb) {
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        return Color.rgb(r, g, b);
    }

    private static String formatHex(int argb) {
        return String.format(Locale.ROOT, "#%06X", argb & 0x00FFFFFF);
    }
}
