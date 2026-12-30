package com.photonest.ui.panel;

import com.photonest.core.Document;
import com.photonest.core.Layer;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.TextLayer;
import com.photonest.core.TextSpec;
import com.photonest.engine.TextRasterizer;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.tool.BrushTool;
import com.photonest.tool.BucketTool;
import com.photonest.tool.CloneTool;
import com.photonest.tool.CropTool;
import com.photonest.tool.EraserTool;
import com.photonest.tool.EyedropperTool;
import com.photonest.tool.FreeTransformTool;
import com.photonest.tool.GradientTool;
import com.photonest.tool.HandTool;
import com.photonest.tool.HealingTool;
import com.photonest.tool.LassoTool;
import com.photonest.tool.MagicWandTool;
import com.photonest.tool.MarqueeTool;
import com.photonest.tool.MoveTool;
import com.photonest.tool.PolygonLassoTool;
import com.photonest.tool.ShapeTool;
import com.photonest.tool.SmudgeTool;
import com.photonest.tool.TextTool;
import com.photonest.tool.ToneTool;
import com.photonest.tool.Tool;
import com.photonest.tool.ToolOptions;
import com.photonest.tool.ToolRegistry;
import com.photonest.ui.EditorActions;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;

/**
 * Top contextual tool options bar synchronized bidirectionally with {@link ToolOptions},
 * {@link EditorContext#activeToolProperty()}, and active interactive tool sessions.
 */
public final class ToolOptionsBar extends HBox {

    private static final double MAX_UI_FEATHER_PX = 50.0;

    private final EditorContext context;
    private final EditorActions actions;

    private final Label toolBadgeLabel = new Label();
    private final Label maskTargetBadge = new Label("Mask");
    private DocumentSession boundSession;

    // Brush / Eraser / Retouch / Gradient shared controls
    private final HBox brushGroup = new HBox(12);
    private final Slider sizeSlider = new Slider(ToolOptions.MIN_BRUSH_SIZE, ToolOptions.MAX_BRUSH_SIZE, ToolOptions.DEFAULT_BRUSH_SIZE);
    private final Label sizeValueLabel = new Label();
    private HBox sizeBox;
    private final Slider hardnessSlider = new Slider(0.0, 100.0, ToolOptions.DEFAULT_BRUSH_HARDNESS * 100.0);
    private final Label hardnessValueLabel = new Label();
    private HBox hardnessBox;
    private final Slider opacitySlider = new Slider(0.0, 100.0, ToolOptions.DEFAULT_BRUSH_OPACITY * 100.0);
    private final Label opacityValueLabel = new Label();
    private HBox opacityBox;
    private final Slider flowSlider = new Slider(1.0, 100.0, ToolOptions.DEFAULT_BRUSH_FLOW * 100.0);
    private final Label flowValueLabel = new Label();
    private HBox flowBox;

    // Gradient controls
    private final ComboBox<ToolOptions.GradientType> gradientTypeCombo = new ComboBox<>();
    private final HBox gradientTypeBox;
    private final ComboBox<ToolOptions.GradientColors> gradientColorsCombo = new ComboBox<>();
    private final HBox gradientColorsBox;

    // Clone / Healing / Tone / Smudge controls
    private final CheckBox cloneAlignedCheckBox = new CheckBox("Aligned");
    private final Label sampleAltHintLabel = new Label("Alt+click to sample");
    private final ComboBox<ToolOptions.ToneMode> toneModeCombo = new ComboBox<>();
    private final HBox toneModeBox;
    private final Slider strengthSlider = new Slider(1.0, 100.0, 50.0);
    private final Label strengthValueLabel = new Label("50%");
    private final HBox strengthBox;

    // Shape controls
    private final ComboBox<ToolOptions.ShapeKind> shapeKindCombo = new ComboBox<>();
    private final HBox shapeKindBox;
    private final CheckBox shapeFilledCheckBox = new CheckBox("Fill");
    private final CheckBox shapeStrokedCheckBox = new CheckBox("Stroke");
    private final Slider shapeStrokeWidthSlider = new Slider(1.0, 50.0, 3.0);
    private final Label shapeStrokeWidthValueLabel = new Label("3 px");
    private final HBox shapeStrokeWidthBox;
    private final Slider shapeCornerRadiusSlider = new Slider(0.0, 100.0, 16.0);
    private final Label shapeCornerRadiusValueLabel = new Label("16 px");
    private final HBox shapeCornerRadiusBox;

    // Text controls
    private final ComboBox<String> textFontFamilyCombo = new ComboBox<>();
    private final HBox textFontFamilyBox;
    private final Spinner<Double> textFontSizeSpinner = new Spinner<>(
            new SpinnerValueFactory.DoubleSpinnerValueFactory(
                    TextSpec.MIN_FONT_SIZE, TextSpec.MAX_FONT_SIZE, 36.0, 1.0));
    private final HBox textFontSizeBox;
    private final ToggleButton textBoldButton = new ToggleButton("B");
    private final ToggleButton textItalicButton = new ToggleButton("I");
    private final ComboBox<TextSpec.Alignment> textAlignmentCombo = new ComboBox<>();
    private final HBox textAlignmentBox;

    // Shared Selection / Marquee / Lasso / Magic Wand controls
    private final ComboBox<ToolOptions.MarqueeShape> marqueeShapeCombo = new ComboBox<>();
    private final HBox marqueeShapeBox;
    private final ComboBox<ToolOptions.SelectionMode> selectionModeCombo = new ComboBox<>();
    private final HBox selectionModeBox;
    private final Slider featherSlider = new Slider(0.0, MAX_UI_FEATHER_PX, 0.0);
    private final Label featherValueLabel = new Label("0 px");
    private final HBox featherBox;
    private final Label polygonHintLabel = new Label("Click points  •  Double-click / Enter: Close  •  Backspace: Undo point");

    // Bucket / Magic Wand tolerance + contiguous + sample all layers
    private final Slider toleranceSlider = new Slider(0.0, 255.0, ToolOptions.DEFAULT_TOLERANCE);
    private final Label toleranceValueLabel = new Label();
    private final HBox toleranceBox;
    private final CheckBox contiguousCheckBox = new CheckBox("Contiguous");
    private final CheckBox sampleAllLayersCheckBox = new CheckBox("Sample All Layers");
    private final Label eyedropperHintLabel = new Label("Click: Foreground   Alt+Click or Right-Click: Background");

    // Move controls
    private final HBox moveGroup = new HBox(10);
    private final Button centerLayerButton = new Button("Center in Canvas");
    private final Label moveHintLabel = new Label("Drag layer or use Arrow keys (Shift: 10 px)");

    // Crop controls
    private final HBox cropGroup = new HBox(10);
    private final ComboBox<ToolOptions.CropAspect> cropAspectCombo = new ComboBox<>();
    private final HBox cropAspectBox;
    private final Label cropInfoLabel = new Label("Drag to crop");
    private final Button applyCropButton = new Button("Apply Crop");
    private final Button cancelCropButton = new Button("Cancel");

    // Free Transform controls
    private final HBox transformGroup = new HBox(10);
    private final CheckBox maintainAspectCheckBox = new CheckBox("Maintain Aspect");
    private final Label transformInfoLabel = new Label();
    private final Button applyTransformButton = new Button("Apply");
    private final Button cancelTransformButton = new Button("Cancel");

    // Hand controls
    private final HBox handGroup = new HBox(10);
    private final Button fitButton = new Button("Fit to Window");
    private final Button actualSizeButton = new Button("100%");
    private final Label handHintLabel = new Label("Drag or Space+Drag to pan, Ctrl+Wheel to zoom");

    private final Label fallbackHintLabel = new Label("Ready");

    private boolean syncingFromModel;
    private boolean updatingOptionsFromUi;
    private boolean disposed;

    private final ChangeListener<Tool> activeToolListener = (obs, oldVal, newVal) -> syncActiveTool();
    private final ChangeListener<DocumentSession> activeSessionListener =
            (obs, oldVal, newVal) -> syncSessionState();
    private final ChangeListener<Boolean> editingMaskListener =
            (obs, oldVal, newVal) -> refreshToolState();
    private final Runnable optionsListener = () -> {
        if (disposed || updatingOptionsFromUi) {
            return;
        }
        if (Platform.isFxApplicationThread()) {
            syncFromOptions();
        } else {
            Platform.runLater(() -> {
                if (!disposed) {
                    syncFromOptions();
                }
            });
        }
    };

    public ToolOptionsBar(EditorContext context, EditorActions actions) {
        super(12);
        this.context = Objects.requireNonNull(context, "context");
        this.actions = Objects.requireNonNull(actions, "actions");

        getStyleClass().add("tool-options-bar");
        setAlignment(Pos.CENTER_LEFT);

        toolBadgeLabel.getStyleClass().add("tool-options-badge");
        toolBadgeLabel.setMinWidth(Region.USE_PREF_SIZE);
        maskTargetBadge.getStyleClass().add("tool-options-mask-badge");
        maskTargetBadge.setMinWidth(Region.USE_PREF_SIZE);
        maskTargetBadge.setTooltip(new Tooltip("Painting on the active layer mask"));
        setGroupVisible(maskTargetBadge, false);

        buildBrushGroup();
        this.gradientTypeBox = buildGradientTypeBox();
        this.gradientColorsBox = buildGradientColorsBox();
        this.toneModeBox = buildToneModeBox();
        this.strengthBox = buildStrengthBox();
        this.shapeKindBox = buildShapeKindBox();
        this.shapeStrokeWidthBox = buildShapeStrokeWidthBox();
        this.shapeCornerRadiusBox = buildShapeCornerRadiusBox();
        this.textFontFamilyBox = buildTextFontFamilyBox();
        this.textFontSizeBox = buildTextFontSizeBox();
        this.textAlignmentBox = buildTextAlignmentBox();
        configurePhase6Controls();
        this.marqueeShapeBox = buildMarqueeShapeBox();
        this.selectionModeBox = buildSelectionModeBox();
        this.featherBox = buildFeatherBox();
        this.toleranceBox = buildToleranceBox();
        configureSharedCheckBoxes();
        buildMoveGroup();
        this.cropAspectBox = buildCropAspectBox();
        buildCropGroup();
        buildTransformGroup();
        buildHandGroup();
        polygonHintLabel.getStyleClass().add("tool-options-summary");
        eyedropperHintLabel.getStyleClass().add("tool-options-summary");
        sampleAltHintLabel.getStyleClass().add("tool-options-summary");
        fallbackHintLabel.getStyleClass().add("tool-options-summary");

        getChildren().addAll(
                toolBadgeLabel,
                maskTargetBadge,
                gradientTypeBox,
                gradientColorsBox,
                toneModeBox,
                brushGroup,
                strengthBox,
                cloneAlignedCheckBox,
                marqueeShapeBox,
                selectionModeBox,
                featherBox,
                toleranceBox,
                contiguousCheckBox,
                sampleAllLayersCheckBox,
                sampleAltHintLabel,
                eyedropperHintLabel,
                polygonHintLabel,
                shapeKindBox,
                shapeFilledCheckBox,
                shapeStrokedCheckBox,
                shapeStrokeWidthBox,
                shapeCornerRadiusBox,
                textFontFamilyBox,
                textFontSizeBox,
                textBoldButton,
                textItalicButton,
                textAlignmentBox,
                moveGroup,
                cropGroup,
                transformGroup,
                handGroup,
                fallbackHintLabel);

        context.activeToolProperty().addListener(activeToolListener);
        context.activeSessionProperty().addListener(activeSessionListener);
        context.toolOptions().addListener(optionsListener);

        syncFromOptions();
        syncActiveTool();
        syncSessionState();
    }

    public Label toolBadgeLabel() {
        return toolBadgeLabel;
    }

    public Label maskTargetBadge() {
        return maskTargetBadge;
    }

    public Slider sizeSlider() {
        return sizeSlider;
    }

    public Label sizeValueLabel() {
        return sizeValueLabel;
    }

    public Slider hardnessSlider() {
        return hardnessSlider;
    }

    public Label hardnessValueLabel() {
        return hardnessValueLabel;
    }

    public Slider opacitySlider() {
        return opacitySlider;
    }

    public Label opacityValueLabel() {
        return opacityValueLabel;
    }

    public Slider flowSlider() {
        return flowSlider;
    }

    public Label flowValueLabel() {
        return flowValueLabel;
    }

    public ComboBox<ToolOptions.MarqueeShape> marqueeShapeCombo() {
        return marqueeShapeCombo;
    }

    public ComboBox<ToolOptions.SelectionMode> selectionModeCombo() {
        return selectionModeCombo;
    }

    public Slider featherSlider() {
        return featherSlider;
    }

    public Label featherValueLabel() {
        return featherValueLabel;
    }

    public Slider toleranceSlider() {
        return toleranceSlider;
    }

    public Label toleranceValueLabel() {
        return toleranceValueLabel;
    }

    public CheckBox contiguousCheckBox() {
        return contiguousCheckBox;
    }

    public CheckBox sampleAllLayersCheckBox() {
        return sampleAllLayersCheckBox;
    }

    public Button centerLayerButton() {
        return centerLayerButton;
    }

    public ComboBox<ToolOptions.CropAspect> cropAspectCombo() {
        return cropAspectCombo;
    }

    public Button applyCropButton() {
        return applyCropButton;
    }

    public Button cancelCropButton() {
        return cancelCropButton;
    }

    public CheckBox maintainAspectCheckBox() {
        return maintainAspectCheckBox;
    }

    public Label transformInfoLabel() {
        return transformInfoLabel;
    }

    public Button applyTransformButton() {
        return applyTransformButton;
    }

    public Button cancelTransformButton() {
        return cancelTransformButton;
    }

    public Button fitButton() {
        return fitButton;
    }

    public Button actualSizeButton() {
        return actualSizeButton;
    }

    public ComboBox<ToolOptions.GradientType> gradientTypeCombo() {
        return gradientTypeCombo;
    }

    public ComboBox<ToolOptions.GradientColors> gradientColorsCombo() {
        return gradientColorsCombo;
    }

    public CheckBox cloneAlignedCheckBox() {
        return cloneAlignedCheckBox;
    }

    public Label sampleAltHintLabel() {
        return sampleAltHintLabel;
    }

    public ComboBox<ToolOptions.ToneMode> toneModeCombo() {
        return toneModeCombo;
    }

    public Slider strengthSlider() {
        return strengthSlider;
    }

    public Label strengthValueLabel() {
        return strengthValueLabel;
    }

    public ComboBox<ToolOptions.ShapeKind> shapeKindCombo() {
        return shapeKindCombo;
    }

    public CheckBox shapeFilledCheckBox() {
        return shapeFilledCheckBox;
    }

    public CheckBox shapeStrokedCheckBox() {
        return shapeStrokedCheckBox;
    }

    public Slider shapeStrokeWidthSlider() {
        return shapeStrokeWidthSlider;
    }

    public Slider shapeCornerRadiusSlider() {
        return shapeCornerRadiusSlider;
    }

    public ComboBox<String> textFontFamilyCombo() {
        return textFontFamilyCombo;
    }

    public Spinner<Double> textFontSizeSpinner() {
        return textFontSizeSpinner;
    }

    public ToggleButton textBoldButton() {
        return textBoldButton;
    }

    public ToggleButton textItalicButton() {
        return textItalicButton;
    }

    public ComboBox<TextSpec.Alignment> textAlignmentCombo() {
        return textAlignmentCombo;
    }

    public void refreshToolState() {
        if (disposed) {
            return;
        }
        DocumentSession session = context.activeSession();
        boolean hasSession = session != null;
        Tool active = context.activeTool();
        String id = active != null ? active.id() : "";

        if (MoveTool.ID.equals(id)) {
            Document doc = hasSession ? session.document() : null;
            Layer activeLayer = doc != null ? doc.activeLayer().orElse(null) : null;
            boolean canMove = (activeLayer instanceof RasterLayer || activeLayer instanceof TextLayer)
                    && activeLayer.visible()
                    && !activeLayer.locked();
            centerLayerButton.setDisable(!canMove);
        } else if (ShapeTool.ID.equals(id)) {
            shapeStrokeWidthSlider.setDisable(!context.toolOptions().shapeStroked());
            shapeCornerRadiusSlider.setDisable(
                    context.toolOptions().shapeKind() != ToolOptions.ShapeKind.ROUNDED_RECTANGLE);
        } else if (CropTool.ID.equals(id)) {
            CropTool cropTool = actions.findTool(CropTool.ID, CropTool.class);
            boolean hasCrop = hasSession && cropTool != null && cropTool.hasCropRect();
            cropAspectCombo.setDisable(!hasSession);
            applyCropButton.setDisable(!hasCrop);
            cancelCropButton.setDisable(!hasCrop);
            if (hasCrop) {
                Rect r = cropTool.currentCropRect();
                cropInfoLabel.setText(r.width() + " × " + r.height() + " px");
            } else {
                cropInfoLabel.setText("Drag to define crop region");
            }
        } else if (FreeTransformTool.ID.equals(id)) {
            FreeTransformTool ft = actions.findTool(FreeTransformTool.ID, FreeTransformTool.class);
            boolean editing = hasSession && ft != null && ft.isEditing();
            maintainAspectCheckBox.setDisable(!hasSession);
            applyTransformButton.setDisable(!editing);
            cancelTransformButton.setDisable(!editing);
            if (editing) {
                int sxPct = (int) Math.round(ft.scaleX() * 100.0);
                int syPct = (int) Math.round(ft.scaleY() * 100.0);
                transformInfoLabel.setText(String.format(
                        Locale.ROOT,
                        "Scale: %d%% × %d%%   Angle: %.1f°",
                        sxPct,
                        syPct,
                        ft.angleDegrees()));
            } else {
                transformInfoLabel.setText("Click canvas or press Ctrl+T to transform");
            }
        } else if (HandTool.ID.equals(id)) {
            fitButton.setDisable(!hasSession);
            actualSizeButton.setDisable(!hasSession);
        }

        boolean maskTool = BrushTool.ID.equals(id) || EraserTool.ID.equals(id) || BucketTool.ID.equals(id);
        boolean showMaskBadge = hasSession && session.isEditingMask() && maskTool;
        setGroupVisible(maskTargetBadge, showMaskBadge);
    }

    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        if (boundSession != null) {
            boundSession.editingMaskProperty().removeListener(editingMaskListener);
            boundSession = null;
        }
        context.activeToolProperty().removeListener(activeToolListener);
        context.activeSessionProperty().removeListener(activeSessionListener);
        context.toolOptions().removeListener(optionsListener);
    }

    private void buildBrushGroup() {
        brushGroup.setAlignment(Pos.CENTER_LEFT);
        configureSlider(sizeSlider, 115, 1.0, "Brush diameter in pixels (1 to 500 px; [ and ] to step)", "Brush Size");
        configureSlider(hardnessSlider, 90, 5.0, "Brush edge hardness (0% soft to 100% hard)", "Brush Hardness");
        configureSlider(opacitySlider, 90, 5.0, "Stroke maximum opacity (0% to 100%)", "Brush Opacity");
        configureSlider(flowSlider, 90, 5.0, "Per-dab paint flow rate (1% to 100%)", "Brush Flow");

        sizeValueLabel.getStyleClass().addAll("tool-option-value", "tool-option-size-value");
        hardnessValueLabel.getStyleClass().add("tool-option-value");
        opacityValueLabel.getStyleClass().add("tool-option-value");
        flowValueLabel.getStyleClass().add("tool-option-value");

        sizeSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            double rounded = Math.round(newVal.doubleValue());
            sizeValueLabel.setText(Math.round(rounded) + " px");
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setBrushSize(rounded);
            } finally {
                updatingOptionsFromUi = false;
            }
        });

        hardnessSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            double pct = Math.round(newVal.doubleValue());
            hardnessValueLabel.setText(Math.round(pct) + "%");
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setBrushHardness(pct / 100.0);
            } finally {
                updatingOptionsFromUi = false;
            }
        });

        opacitySlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            double pct = Math.round(newVal.doubleValue());
            opacityValueLabel.setText(Math.round(pct) + "%");
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setBrushOpacity(pct / 100.0);
            } finally {
                updatingOptionsFromUi = false;
            }
        });

        flowSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            double pct = Math.clamp(Math.round(newVal.doubleValue()), 1L, 100L);
            flowValueLabel.setText(Math.round(pct) + "%");
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setBrushFlow(pct / 100.0);
            } finally {
                updatingOptionsFromUi = false;
            }
        });

        this.sizeBox = optionSliderItem("Size", sizeSlider, sizeValueLabel);
        this.hardnessBox = optionSliderItem("Hardness", hardnessSlider, hardnessValueLabel);
        this.opacityBox = optionSliderItem("Opacity", opacitySlider, opacityValueLabel);
        this.flowBox = optionSliderItem("Flow", flowSlider, flowValueLabel);
        brushGroup.getChildren().addAll(sizeBox, hardnessBox, opacityBox, flowBox);
    }

    private HBox buildMarqueeShapeBox() {
        marqueeShapeCombo.getItems().addAll(ToolOptions.MarqueeShape.values());
        marqueeShapeCombo.getStyleClass().add("tool-option-combo");
        marqueeShapeCombo.setTooltip(new Tooltip("Marquee shape (Rectangle or Ellipse)"));
        marqueeShapeCombo.setAccessibleText("Marquee Shape");
        marqueeShapeCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (syncingFromModel || newVal == null) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setMarqueeShape(newVal);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionNodeItem("Shape", marqueeShapeCombo);
    }

    private HBox buildSelectionModeBox() {
        selectionModeCombo.getItems().addAll(ToolOptions.SelectionMode.values());
        selectionModeCombo.getStyleClass().add("tool-option-combo");
        selectionModeCombo.setTooltip(new Tooltip("How new selection combines with existing selection"));
        selectionModeCombo.setAccessibleText("Selection Mode");
        selectionModeCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (syncingFromModel || newVal == null) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setSelectionMode(newVal);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionNodeItem("Mode", selectionModeCombo);
    }

    private HBox buildFeatherBox() {
        configureSlider(featherSlider, 100, 1.0, "Selection edge feather radius (0 to 50 px)", "Selection Feather");
        featherValueLabel.getStyleClass().add("tool-option-value");
        featherSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            double rounded = Math.round(newVal.doubleValue());
            featherValueLabel.setText(Math.round(rounded) + " px");
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setFeatherRadius(rounded);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionSliderItem("Feather", featherSlider, featherValueLabel);
    }

    private HBox buildToleranceBox() {
        configureSlider(toleranceSlider, 120, 5.0, "Colour matching tolerance (0 exact to 255 all)", "Tolerance");
        toleranceValueLabel.getStyleClass().add("tool-option-value");
        toleranceSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            int tol = (int) Math.round(newVal.doubleValue());
            toleranceValueLabel.setText(Integer.toString(tol));
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setTolerance(tol);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionSliderItem("Tolerance", toleranceSlider, toleranceValueLabel);
    }

    private void configureSharedCheckBoxes() {
        contiguousCheckBox.getStyleClass().add("tool-option-checkbox");
        contiguousCheckBox.setTooltip(new Tooltip("Only include connected matching pixels"));
        contiguousCheckBox.setAccessibleText("Contiguous");
        contiguousCheckBox.selectedProperty().addListener((obs, oldVal, selected) -> {
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setContiguous(selected);
            } finally {
                updatingOptionsFromUi = false;
            }
        });

        sampleAllLayersCheckBox.getStyleClass().add("tool-option-checkbox");
        sampleAllLayersCheckBox.setTooltip(new Tooltip("Sample composited colour across all visible layers"));
        sampleAllLayersCheckBox.setAccessibleText("Sample All Layers");
        sampleAllLayersCheckBox.selectedProperty().addListener((obs, oldVal, selected) -> {
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setSampleAllLayers(selected);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
    }

    private void buildMoveGroup() {
        moveGroup.setAlignment(Pos.CENTER_LEFT);
        centerLayerButton.getStyleClass().add("tool-option-button");
        centerLayerButton.setTooltip(new Tooltip("Center the active raster layer in the canvas"));
        centerLayerButton.setAccessibleText("Center Active Layer");
        centerLayerButton.setOnAction(e -> actions.centerActiveLayer());

        moveHintLabel.getStyleClass().add("tool-options-summary");
        moveGroup.getChildren().addAll(centerLayerButton, moveHintLabel);
    }

    private HBox buildCropAspectBox() {
        cropAspectCombo.getItems().addAll(ToolOptions.CropAspect.values());
        cropAspectCombo.getStyleClass().add("tool-option-combo");
        cropAspectCombo.setTooltip(new Tooltip("Constrain crop box aspect ratio"));
        cropAspectCombo.setAccessibleText("Crop Aspect Preset");
        cropAspectCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (syncingFromModel || newVal == null) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setCropAspect(newVal);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionNodeItem("Aspect", cropAspectCombo);
    }

    private void buildCropGroup() {
        cropGroup.setAlignment(Pos.CENTER_LEFT);
        cropInfoLabel.getStyleClass().add("tool-options-summary");

        applyCropButton.getStyleClass().addAll("tool-option-primary-button", "accent");
        applyCropButton.setTooltip(new Tooltip("Commit crop region (Enter or double-click)"));
        applyCropButton.setAccessibleText("Apply Crop");
        applyCropButton.setOnAction(e -> actions.commitCrop());

        cancelCropButton.getStyleClass().add("tool-option-button");
        cancelCropButton.setTooltip(new Tooltip("Discard crop region (Esc)"));
        cancelCropButton.setAccessibleText("Cancel Crop");
        cancelCropButton.setOnAction(e -> actions.cancelCrop());

        cropGroup.getChildren().addAll(cropAspectBox, applyCropButton, cancelCropButton, cropInfoLabel);
    }

    private void buildTransformGroup() {
        transformGroup.setAlignment(Pos.CENTER_LEFT);
        maintainAspectCheckBox.getStyleClass().add("tool-option-checkbox");
        maintainAspectCheckBox.setTooltip(new Tooltip("Lock aspect ratio while dragging corner handles (or hold Shift)"));
        maintainAspectCheckBox.setAccessibleText("Maintain Aspect");
        maintainAspectCheckBox.selectedProperty().addListener((obs, oldVal, selected) -> {
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setTransformMaintainAspect(selected);
            } finally {
                updatingOptionsFromUi = false;
            }
        });

        applyTransformButton.getStyleClass().addAll("tool-option-primary-button", "accent");
        applyTransformButton.setTooltip(new Tooltip("Commit free transform (Enter)"));
        applyTransformButton.setAccessibleText("Apply Transform");
        applyTransformButton.setOnAction(e -> actions.commitFreeTransform());

        cancelTransformButton.getStyleClass().add("tool-option-button");
        cancelTransformButton.setTooltip(new Tooltip("Cancel free transform and restore original pixels (Esc)"));
        cancelTransformButton.setAccessibleText("Cancel Transform");
        cancelTransformButton.setOnAction(e -> actions.cancelFreeTransform());

        transformInfoLabel.getStyleClass().add("tool-options-summary");
        transformGroup.getChildren().addAll(
                maintainAspectCheckBox,
                applyTransformButton,
                cancelTransformButton,
                transformInfoLabel);
    }

    private void buildHandGroup() {
        handGroup.setAlignment(Pos.CENTER_LEFT);

        fitButton.getStyleClass().add("tool-option-button");
        fitButton.setTooltip(new Tooltip("Fit image inside viewport (Ctrl+0)"));
        fitButton.setAccessibleText("Fit to Window");
        fitButton.setOnAction(e -> actions.zoomFit());

        actualSizeButton.getStyleClass().add("tool-option-button");
        actualSizeButton.setTooltip(new Tooltip("Zoom to 100% actual pixels (Ctrl+1)"));
        actualSizeButton.setAccessibleText("100 Percent Zoom");
        actualSizeButton.setOnAction(e -> actions.zoomActualSize());

        handHintLabel.getStyleClass().add("tool-options-summary");
        handGroup.getChildren().addAll(fitButton, actualSizeButton, handHintLabel);
    }

    private void syncFromOptions() {
        syncingFromModel = true;
        try {
            ToolOptions opts = context.toolOptions();
            double size = opts.brushSize();
            sizeSlider.setValue(size);
            sizeValueLabel.setText(Math.round(size) + " px");

            double hardnessPct = Math.round(opts.brushHardness() * 100.0);
            hardnessSlider.setValue(hardnessPct);
            hardnessValueLabel.setText(Math.round(hardnessPct) + "%");

            double opacityPct = Math.round(opts.brushOpacity() * 100.0);
            opacitySlider.setValue(opacityPct);
            opacityValueLabel.setText(Math.round(opacityPct) + "%");

            double flowPct = Math.clamp(Math.round(opts.brushFlow() * 100.0), 1L, 100L);
            flowSlider.setValue(flowPct);
            flowValueLabel.setText(Math.round(flowPct) + "%");

            marqueeShapeCombo.getSelectionModel().select(opts.marqueeShape());
            selectionModeCombo.getSelectionModel().select(opts.selectionMode());
            double feather = opts.featherRadius();
            featherSlider.setValue(Math.clamp(feather, 0.0, MAX_UI_FEATHER_PX));
            featherValueLabel.setText(Math.round(feather) + " px");

            int tol = opts.tolerance();
            toleranceSlider.setValue(tol);
            toleranceValueLabel.setText(Integer.toString(tol));

            contiguousCheckBox.setSelected(opts.contiguous());
            sampleAllLayersCheckBox.setSelected(opts.sampleAllLayers());
            cropAspectCombo.getSelectionModel().select(opts.cropAspect());
            maintainAspectCheckBox.setSelected(opts.transformMaintainAspect());

            gradientTypeCombo.getSelectionModel().select(opts.gradientType());
            gradientColorsCombo.getSelectionModel().select(opts.gradientColors());
            cloneAlignedCheckBox.setSelected(opts.cloneAligned());
            toneModeCombo.getSelectionModel().select(opts.toneMode());

            double strengthPct = Math.clamp(Math.round(opts.retouchStrength() * 100.0), 1L, 100L);
            strengthSlider.setValue(strengthPct);
            strengthValueLabel.setText(Math.round(strengthPct) + "%");

            shapeKindCombo.getSelectionModel().select(opts.shapeKind());
            shapeFilledCheckBox.setSelected(opts.shapeFilled());
            shapeStrokedCheckBox.setSelected(opts.shapeStroked());
            double strokeW = opts.shapeStrokeWidth();
            shapeStrokeWidthSlider.setValue(Math.clamp(strokeW, 1.0, 50.0));
            shapeStrokeWidthValueLabel.setText(Math.round(strokeW) + " px");
            double cornerR = opts.shapeCornerRadius();
            shapeCornerRadiusSlider.setValue(Math.clamp(cornerR, 0.0, 100.0));
            shapeCornerRadiusValueLabel.setText(Math.round(cornerR) + " px");

            textFontFamilyCombo.getSelectionModel().select(opts.textFontFamily());
            if (textFontSizeSpinner.getValueFactory() != null) {
                textFontSizeSpinner.getValueFactory().setValue(opts.textFontSize());
            }
            textBoldButton.setSelected(opts.textBold());
            textItalicButton.setSelected(opts.textItalic());
            textAlignmentCombo.getSelectionModel().select(opts.textAlignment());
        } finally {
            syncingFromModel = false;
        }
        refreshToolState();
    }

    private void syncActiveTool() {
        Tool active = context.activeTool();
        String id = active != null ? active.id() : "";
        String badgeText = active != null
                ? context.toolRegistry()
                        .findById(id)
                        .map(ToolRegistry.Entry::displayName)
                        .orElse("Tool")
                : "Tool";
        toolBadgeLabel.setText(badgeText);

        boolean showBrush = BrushTool.ID.equals(id) || EraserTool.ID.equals(id);
        boolean showGradient = GradientTool.ID.equals(id);
        boolean showClone = CloneTool.ID.equals(id);
        boolean showHealing = HealingTool.ID.equals(id);
        boolean showTone = ToneTool.ID.equals(id);
        boolean showSmudge = SmudgeTool.ID.equals(id);
        boolean showShape = ShapeTool.ID.equals(id);
        boolean showText = TextTool.ID.equals(id);
        boolean showMarquee = MarqueeTool.ID.equals(id);
        boolean showLasso = LassoTool.ID.equals(id);
        boolean showPolygonLasso = PolygonLassoTool.ID.equals(id);
        boolean showWand = MagicWandTool.ID.equals(id);
        boolean showBucket = BucketTool.ID.equals(id);
        boolean showEyedropper = EyedropperTool.ID.equals(id);
        boolean showMove = MoveTool.ID.equals(id);
        boolean showCrop = CropTool.ID.equals(id);
        boolean showTransform = FreeTransformTool.ID.equals(id);
        boolean showHand = HandTool.ID.equals(id);

        boolean showSize = showBrush || showClone || showHealing || showTone || showSmudge;
        boolean showHardness = showBrush || showClone || showHealing || showTone || showSmudge;
        boolean showOpacity = showBrush || showGradient || showClone || showHealing;
        boolean showFlow = showBrush || showClone;
        boolean showBrushGroup = showSize || showHardness || showOpacity || showFlow;
        boolean showStrength = showTone || showSmudge;
        boolean showAltSampleHint = showClone || showHealing;
        boolean showSelectionMode = showMarquee || showLasso || showPolygonLasso || showWand;
        boolean showFeather = showMarquee || showLasso || showPolygonLasso;
        boolean showTolerance = showBucket || showWand;
        boolean showSampleAll = showEyedropper || showWand || showClone;
        boolean showAnyKnown = showBrushGroup || showGradient || showStrength || showShape || showText
                || showSelectionMode || showBucket || showEyedropper || showMove || showCrop
                || showTransform || showHand;

        setGroupVisible(brushGroup, showBrushGroup);
        setGroupVisible(sizeBox, showSize);
        setGroupVisible(hardnessBox, showHardness);
        setGroupVisible(opacityBox, showOpacity);
        setGroupVisible(flowBox, showFlow);

        setGroupVisible(gradientTypeBox, showGradient);
        gradientTypeCombo.setVisible(showGradient);
        setGroupVisible(gradientColorsBox, showGradient);
        gradientColorsCombo.setVisible(showGradient);

        setGroupVisible(toneModeBox, showTone);
        toneModeCombo.setVisible(showTone);
        setGroupVisible(strengthBox, showStrength);
        setGroupVisible(cloneAlignedCheckBox, showClone);
        setGroupVisible(sampleAltHintLabel, showAltSampleHint);

        setGroupVisible(shapeKindBox, showShape);
        shapeKindCombo.setVisible(showShape);
        setGroupVisible(shapeFilledCheckBox, showShape);
        setGroupVisible(shapeStrokedCheckBox, showShape);
        setGroupVisible(shapeStrokeWidthBox, showShape);
        setGroupVisible(shapeCornerRadiusBox, showShape);

        setGroupVisible(textFontFamilyBox, showText);
        textFontFamilyCombo.setVisible(showText);
        setGroupVisible(textFontSizeBox, showText);
        setGroupVisible(textBoldButton, showText);
        setGroupVisible(textItalicButton, showText);
        setGroupVisible(textAlignmentBox, showText);
        textAlignmentCombo.setVisible(showText);

        setGroupVisible(marqueeShapeBox, showMarquee);
        marqueeShapeCombo.setVisible(showMarquee);
        setGroupVisible(selectionModeBox, showSelectionMode);
        selectionModeCombo.setVisible(showSelectionMode);
        setGroupVisible(featherBox, showFeather);
        featherSlider.setVisible(showFeather);
        setGroupVisible(polygonHintLabel, showPolygonLasso);
        setGroupVisible(toleranceBox, showTolerance);
        toleranceSlider.setVisible(showTolerance);
        setGroupVisible(contiguousCheckBox, showTolerance);
        setGroupVisible(sampleAllLayersCheckBox, showSampleAll);
        setGroupVisible(eyedropperHintLabel, showEyedropper);
        setGroupVisible(moveGroup, showMove);
        setGroupVisible(cropGroup, showCrop);
        cropAspectCombo.setVisible(showCrop);
        applyCropButton.setVisible(showCrop);
        cancelCropButton.setVisible(showCrop);
        setGroupVisible(transformGroup, showTransform);
        maintainAspectCheckBox.setVisible(showTransform);
        applyTransformButton.setVisible(showTransform);
        cancelTransformButton.setVisible(showTransform);
        setGroupVisible(handGroup, showHand);
        fitButton.setVisible(showHand);
        actualSizeButton.setVisible(showHand);
        setGroupVisible(fallbackHintLabel, !showAnyKnown);

        refreshToolState();
    }

    private void syncSessionState() {
        if (boundSession != null) {
            boundSession.editingMaskProperty().removeListener(editingMaskListener);
        }
        boundSession = context.activeSession();
        if (boundSession != null) {
            boundSession.editingMaskProperty().addListener(editingMaskListener);
        }
        refreshToolState();
    }

    private static HBox optionNodeItem(String title, Node control) {
        Label label = new Label(title);
        label.getStyleClass().add("tool-option-label");
        label.setMinWidth(Region.USE_PREF_SIZE);
        HBox row = new HBox(6, label, control);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private static HBox optionSliderItem(String title, Slider slider, Label valueLabel) {
        Label label = new Label(title);
        label.getStyleClass().add("tool-option-label");
        label.setMinWidth(Region.USE_PREF_SIZE);
        valueLabel.setMinWidth(Region.USE_PREF_SIZE);
        HBox row = new HBox(6, label, slider, valueLabel);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private static void configureSlider(
            Slider slider,
            double prefWidth,
            double blockIncrement,
            String tooltip,
            String accessibleText) {
        slider.getStyleClass().add("tool-option-slider");
        slider.setPrefWidth(prefWidth);
        slider.setMinWidth(65.0);
        slider.setBlockIncrement(blockIncrement);
        slider.setTooltip(new Tooltip(tooltip));
        slider.setAccessibleText(accessibleText);
    }

    private static void setGroupVisible(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    private HBox buildGradientTypeBox() {
        gradientTypeCombo.getItems().addAll(ToolOptions.GradientType.values());
        gradientTypeCombo.getStyleClass().add("tool-option-combo");
        gradientTypeCombo.setTooltip(new Tooltip("Gradient geometry (Linear or Radial)"));
        gradientTypeCombo.setAccessibleText("Gradient Type");
        gradientTypeCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (syncingFromModel || newVal == null) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setGradientType(newVal);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionNodeItem("Type", gradientTypeCombo);
    }

    private HBox buildGradientColorsBox() {
        gradientColorsCombo.getItems().addAll(ToolOptions.GradientColors.values());
        gradientColorsCombo.getStyleClass().add("tool-option-combo");
        gradientColorsCombo.setTooltip(new Tooltip("Gradient colour stops"));
        gradientColorsCombo.setAccessibleText("Gradient Mode");
        gradientColorsCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (syncingFromModel || newVal == null) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setGradientColors(newVal);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionNodeItem("Mode", gradientColorsCombo);
    }

    private HBox buildToneModeBox() {
        toneModeCombo.getItems().addAll(ToolOptions.ToneMode.values());
        toneModeCombo.getStyleClass().add("tool-option-combo");
        toneModeCombo.setTooltip(new Tooltip("Retouch mode (Dodge, Burn, or Blur)"));
        toneModeCombo.setAccessibleText("Tone Mode");
        toneModeCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (syncingFromModel || newVal == null) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setToneMode(newVal);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionNodeItem("Mode", toneModeCombo);
    }

    private HBox buildStrengthBox() {
        configureSlider(strengthSlider, 90, 5.0, "Retouch effect strength (1% to 100%)", "Strength");
        strengthValueLabel.getStyleClass().add("tool-option-value");
        strengthSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            double pct = Math.clamp(Math.round(newVal.doubleValue()), 1L, 100L);
            strengthValueLabel.setText(Math.round(pct) + "%");
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setRetouchStrength(pct / 100.0);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionSliderItem("Strength", strengthSlider, strengthValueLabel);
    }

    private HBox buildShapeKindBox() {
        shapeKindCombo.getItems().addAll(ToolOptions.ShapeKind.values());
        shapeKindCombo.getStyleClass().add("tool-option-combo");
        shapeKindCombo.setTooltip(new Tooltip("Shape geometry"));
        shapeKindCombo.setAccessibleText("Shape Type");
        shapeKindCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (syncingFromModel || newVal == null) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setShapeKind(newVal);
            } finally {
                updatingOptionsFromUi = false;
            }
            refreshToolState();
        });
        return optionNodeItem("Shape", shapeKindCombo);
    }

    private HBox buildShapeStrokeWidthBox() {
        configureSlider(shapeStrokeWidthSlider, 80, 1.0, "Shape outline stroke width (1 to 50 px)", "Stroke Width");
        shapeStrokeWidthValueLabel.getStyleClass().add("tool-option-value");
        shapeStrokeWidthSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            double px = Math.max(1.0, Math.round(newVal.doubleValue()));
            shapeStrokeWidthValueLabel.setText(Math.round(px) + " px");
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setShapeStrokeWidth(px);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionSliderItem("Width", shapeStrokeWidthSlider, shapeStrokeWidthValueLabel);
    }

    private HBox buildShapeCornerRadiusBox() {
        configureSlider(shapeCornerRadiusSlider, 80, 2.0, "Rounded rectangle corner radius (0 to 100 px)", "Corner Radius");
        shapeCornerRadiusValueLabel.getStyleClass().add("tool-option-value");
        shapeCornerRadiusSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            double px = Math.max(0.0, Math.round(newVal.doubleValue()));
            shapeCornerRadiusValueLabel.setText(Math.round(px) + " px");
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setShapeCornerRadius(px);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionSliderItem("Radius", shapeCornerRadiusSlider, shapeCornerRadiusValueLabel);
    }

    private HBox buildTextFontFamilyBox() {
        List<String> families = TextRasterizer.availableFontFamilies();
        textFontFamilyCombo.getItems().setAll(families);
        textFontFamilyCombo.getStyleClass().add("tool-option-combo");
        textFontFamilyCombo.setPrefWidth(140);
        textFontFamilyCombo.setTooltip(new Tooltip("Default font family for new text layers"));
        textFontFamilyCombo.setAccessibleText("Font Family");
        textFontFamilyCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (syncingFromModel || newVal == null) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setTextFontFamily(newVal);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionNodeItem("Font", textFontFamilyCombo);
    }

    private HBox buildTextFontSizeBox() {
        textFontSizeSpinner.setEditable(true);
        textFontSizeSpinner.setPrefWidth(78);
        textFontSizeSpinner.setTooltip(new Tooltip("Default font size in pixels (4 to 1000)"));
        textFontSizeSpinner.setAccessibleText("Font Size");
        textFontSizeSpinner.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (syncingFromModel || newVal == null) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setTextFontSize(newVal);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionNodeItem("Size", textFontSizeSpinner);
    }

    private HBox buildTextAlignmentBox() {
        textAlignmentCombo.getItems().addAll(TextSpec.Alignment.values());
        textAlignmentCombo.getStyleClass().add("tool-option-combo");
        textAlignmentCombo.setTooltip(new Tooltip("Text alignment"));
        textAlignmentCombo.setAccessibleText("Text Alignment");
        textAlignmentCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (syncingFromModel || newVal == null) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setTextAlignment(newVal);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
        return optionNodeItem("Align", textAlignmentCombo);
    }

    private void configurePhase6Controls() {
        cloneAlignedCheckBox.getStyleClass().add("tool-option-checkbox");
        cloneAlignedCheckBox.setTooltip(new Tooltip("Keep source offset aligned across strokes"));
        cloneAlignedCheckBox.setAccessibleText("Aligned");
        cloneAlignedCheckBox.selectedProperty().addListener((obs, oldVal, selected) -> {
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setCloneAligned(selected);
            } finally {
                updatingOptionsFromUi = false;
            }
        });

        shapeFilledCheckBox.getStyleClass().add("tool-option-checkbox");
        shapeFilledCheckBox.setTooltip(new Tooltip("Fill shape interior with foreground colour"));
        shapeFilledCheckBox.setAccessibleText("Fill Shape");
        shapeFilledCheckBox.selectedProperty().addListener((obs, oldVal, selected) -> {
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setShapeFilled(selected);
            } finally {
                updatingOptionsFromUi = false;
            }
        });

        shapeStrokedCheckBox.getStyleClass().add("tool-option-checkbox");
        shapeStrokedCheckBox.setTooltip(new Tooltip("Stroke shape outline with background colour"));
        shapeStrokedCheckBox.setAccessibleText("Stroke Shape");
        shapeStrokedCheckBox.selectedProperty().addListener((obs, oldVal, selected) -> {
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setShapeStroked(selected);
            } finally {
                updatingOptionsFromUi = false;
            }
            refreshToolState();
        });

        textBoldButton.getStyleClass().addAll("text-style-toggle", "text-style-bold");
        textBoldButton.setTooltip(new Tooltip("Bold text"));
        textBoldButton.setAccessibleText("Bold");
        textBoldButton.selectedProperty().addListener((obs, oldVal, selected) -> {
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setTextBold(selected);
            } finally {
                updatingOptionsFromUi = false;
            }
        });

        textItalicButton.getStyleClass().addAll("text-style-toggle", "text-style-italic");
        textItalicButton.setTooltip(new Tooltip("Italic text"));
        textItalicButton.setAccessibleText("Italic");
        textItalicButton.selectedProperty().addListener((obs, oldVal, selected) -> {
            if (syncingFromModel) {
                return;
            }
            updatingOptionsFromUi = true;
            try {
                context.toolOptions().setTextItalic(selected);
            } finally {
                updatingOptionsFromUi = false;
            }
        });
    }
}
