package com.photonest.tool;

import com.photonest.core.TextSpec;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Shared mutable tool options without JavaFX dependencies, observable by UI option bars and shortcuts.
 */
public final class ToolOptions {

    public enum SelectionMode {
        NEW("New"),
        ADD("Add"),
        SUBTRACT("Subtract"),
        INTERSECT("Intersect");

        private final String displayName;

        SelectionMode(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum MarqueeShape {
        RECTANGLE("Rectangle"),
        ELLIPSE("Ellipse");

        private final String displayName;

        MarqueeShape(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum CropAspect {
        FREE("Free", 0.0),
        ORIGINAL("Original", -1.0),
        RATIO_1_1("1:1 Square", 1.0),
        RATIO_4_3("4:3", 4.0 / 3.0),
        RATIO_3_2("3:2", 3.0 / 2.0),
        RATIO_16_9("16:9", 16.0 / 9.0);

        private final String displayName;
        private final double ratio;

        CropAspect(String displayName, double ratio) {
            this.displayName = displayName;
            this.ratio = ratio;
        }

        public double ratio() {
            return ratio;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum GradientType {
        LINEAR("Linear"),
        RADIAL("Radial");

        private final String displayName;

        GradientType(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum GradientColors {
        FG_TO_BG("FG to BG"),
        FG_TO_TRANSPARENT("FG to Transparent");

        private final String displayName;

        GradientColors(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum ShapeKind {
        RECTANGLE("Rectangle"),
        ROUNDED_RECTANGLE("Rounded Rect"),
        ELLIPSE("Ellipse"),
        LINE("Line");

        private final String displayName;

        ShapeKind(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum ToneMode {
        DODGE("Dodge"),
        BURN("Burn"),
        BLUR("Blur");

        private final String displayName;

        ToneMode(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public static final double MIN_BRUSH_SIZE = 1.0;
    public static final double MAX_BRUSH_SIZE = 500.0;
    public static final double DEFAULT_BRUSH_SIZE = 24.0;
    public static final double DEFAULT_BRUSH_HARDNESS = 0.8;
    public static final double DEFAULT_BRUSH_OPACITY = 1.0;
    public static final double DEFAULT_BRUSH_FLOW = 1.0;
    public static final int DEFAULT_TOLERANCE = 32;
    public static final double MAX_FEATHER_RADIUS = 100.0;

    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    private double brushSize = DEFAULT_BRUSH_SIZE;
    private double brushHardness = DEFAULT_BRUSH_HARDNESS;
    private double brushOpacity = DEFAULT_BRUSH_OPACITY;
    private double brushFlow = DEFAULT_BRUSH_FLOW;
    private int tolerance = DEFAULT_TOLERANCE;
    private boolean contiguous = true;
    private boolean sampleAllLayers = true;

    private SelectionMode selectionMode = SelectionMode.NEW;
    private MarqueeShape marqueeShape = MarqueeShape.RECTANGLE;
    private double featherRadius = 0.0;
    private CropAspect cropAspect = CropAspect.FREE;
    private boolean transformMaintainAspect = false;

    private GradientType gradientType = GradientType.LINEAR;
    private GradientColors gradientColors = GradientColors.FG_TO_BG;
    private ShapeKind shapeKind = ShapeKind.RECTANGLE;
    private boolean shapeFilled = true;
    private boolean shapeStroked = true;
    private double shapeStrokeWidth = 3.0;
    private double shapeCornerRadius = 16.0;
    private boolean cloneAligned = true;
    private ToneMode toneMode = ToneMode.DODGE;
    private double retouchStrength = 0.5;
    private String textFontFamily = "SansSerif";
    private double textFontSize = 36.0;
    private boolean textBold = false;
    private boolean textItalic = false;
    private TextSpec.Alignment textAlignment = TextSpec.Alignment.LEFT;

    public double brushSize() {
        return brushSize;
    }

    public void setBrushSize(double brushSize) {
        double clamped = clampFinite(brushSize, MIN_BRUSH_SIZE, MAX_BRUSH_SIZE, "brushSize");
        if (Double.compare(this.brushSize, clamped) != 0) {
            this.brushSize = clamped;
            notifyListeners();
        }
    }

    /** Steps brush size using bracket shortcut increments (1 px below 10, 5 px up to 100, 10 px above). */
    public void stepBrushSize(boolean increase) {
        double current = brushSize;
        double step;
        if (increase) {
            step = current < 10.0 ? 1.0 : (current < 100.0 ? 5.0 : 10.0);
            setBrushSize(Math.round(current + step));
        } else {
            step = current <= 10.0 ? 1.0 : (current <= 100.0 ? 5.0 : 10.0);
            setBrushSize(Math.round(current - step));
        }
    }

    public double brushHardness() {
        return brushHardness;
    }

    public void setBrushHardness(double brushHardness) {
        double clamped = clampFinite(brushHardness, 0.0, 1.0, "brushHardness");
        if (Double.compare(this.brushHardness, clamped) != 0) {
            this.brushHardness = clamped;
            notifyListeners();
        }
    }

    public double brushOpacity() {
        return brushOpacity;
    }

    public void setBrushOpacity(double brushOpacity) {
        double clamped = clampFinite(brushOpacity, 0.0, 1.0, "brushOpacity");
        if (Double.compare(this.brushOpacity, clamped) != 0) {
            this.brushOpacity = clamped;
            notifyListeners();
        }
    }

    public double brushFlow() {
        return brushFlow;
    }

    public void setBrushFlow(double brushFlow) {
        double clamped = clampFinite(brushFlow, 0.01, 1.0, "brushFlow");
        if (Double.compare(this.brushFlow, clamped) != 0) {
            this.brushFlow = clamped;
            notifyListeners();
        }
    }

    public int tolerance() {
        return tolerance;
    }

    public void setTolerance(int tolerance) {
        int clamped = Math.clamp(tolerance, 0, 255);
        if (this.tolerance != clamped) {
            this.tolerance = clamped;
            notifyListeners();
        }
    }

    public boolean contiguous() {
        return contiguous;
    }

    public void setContiguous(boolean contiguous) {
        if (this.contiguous != contiguous) {
            this.contiguous = contiguous;
            notifyListeners();
        }
    }

    public boolean sampleAllLayers() {
        return sampleAllLayers;
    }

    public void setSampleAllLayers(boolean sampleAllLayers) {
        if (this.sampleAllLayers != sampleAllLayers) {
            this.sampleAllLayers = sampleAllLayers;
            notifyListeners();
        }
    }

    public SelectionMode selectionMode() {
        return selectionMode;
    }

    public void setSelectionMode(SelectionMode selectionMode) {
        Objects.requireNonNull(selectionMode, "selectionMode");
        if (this.selectionMode != selectionMode) {
            this.selectionMode = selectionMode;
            notifyListeners();
        }
    }

    public MarqueeShape marqueeShape() {
        return marqueeShape;
    }

    public void setMarqueeShape(MarqueeShape marqueeShape) {
        Objects.requireNonNull(marqueeShape, "marqueeShape");
        if (this.marqueeShape != marqueeShape) {
            this.marqueeShape = marqueeShape;
            notifyListeners();
        }
    }

    public double featherRadius() {
        return featherRadius;
    }

    public void setFeatherRadius(double featherRadius) {
        double clamped = clampFinite(featherRadius, 0.0, MAX_FEATHER_RADIUS, "featherRadius");
        if (Double.compare(this.featherRadius, clamped) != 0) {
            this.featherRadius = clamped;
            notifyListeners();
        }
    }

    public CropAspect cropAspect() {
        return cropAspect;
    }

    public void setCropAspect(CropAspect cropAspect) {
        Objects.requireNonNull(cropAspect, "cropAspect");
        if (this.cropAspect != cropAspect) {
            this.cropAspect = cropAspect;
            notifyListeners();
        }
    }

    public boolean transformMaintainAspect() {
        return transformMaintainAspect;
    }

    public void setTransformMaintainAspect(boolean transformMaintainAspect) {
        if (this.transformMaintainAspect != transformMaintainAspect) {
            this.transformMaintainAspect = transformMaintainAspect;
            notifyListeners();
        }
    }

    public GradientType gradientType() {
        return gradientType;
    }

    public void setGradientType(GradientType gradientType) {
        Objects.requireNonNull(gradientType, "gradientType");
        if (this.gradientType != gradientType) {
            this.gradientType = gradientType;
            notifyListeners();
        }
    }

    public GradientColors gradientColors() {
        return gradientColors;
    }

    public void setGradientColors(GradientColors gradientColors) {
        Objects.requireNonNull(gradientColors, "gradientColors");
        if (this.gradientColors != gradientColors) {
            this.gradientColors = gradientColors;
            notifyListeners();
        }
    }

    public ShapeKind shapeKind() {
        return shapeKind;
    }

    public void setShapeKind(ShapeKind shapeKind) {
        Objects.requireNonNull(shapeKind, "shapeKind");
        if (this.shapeKind != shapeKind) {
            this.shapeKind = shapeKind;
            notifyListeners();
        }
    }

    public boolean shapeFilled() {
        return shapeFilled;
    }

    public void setShapeFilled(boolean shapeFilled) {
        if (this.shapeFilled != shapeFilled) {
            this.shapeFilled = shapeFilled;
            notifyListeners();
        }
    }

    public boolean shapeStroked() {
        return shapeStroked;
    }

    public void setShapeStroked(boolean shapeStroked) {
        if (this.shapeStroked != shapeStroked) {
            this.shapeStroked = shapeStroked;
            notifyListeners();
        }
    }

    public double shapeStrokeWidth() {
        return shapeStrokeWidth;
    }

    public void setShapeStrokeWidth(double shapeStrokeWidth) {
        double clamped = clampFinite(shapeStrokeWidth, 1.0, 200.0, "shapeStrokeWidth");
        if (Double.compare(this.shapeStrokeWidth, clamped) != 0) {
            this.shapeStrokeWidth = clamped;
            notifyListeners();
        }
    }

    public double shapeCornerRadius() {
        return shapeCornerRadius;
    }

    public void setShapeCornerRadius(double shapeCornerRadius) {
        double clamped = clampFinite(shapeCornerRadius, 0.0, 200.0, "shapeCornerRadius");
        if (Double.compare(this.shapeCornerRadius, clamped) != 0) {
            this.shapeCornerRadius = clamped;
            notifyListeners();
        }
    }

    public boolean cloneAligned() {
        return cloneAligned;
    }

    public void setCloneAligned(boolean cloneAligned) {
        if (this.cloneAligned != cloneAligned) {
            this.cloneAligned = cloneAligned;
            notifyListeners();
        }
    }

    public ToneMode toneMode() {
        return toneMode;
    }

    public void setToneMode(ToneMode toneMode) {
        Objects.requireNonNull(toneMode, "toneMode");
        if (this.toneMode != toneMode) {
            this.toneMode = toneMode;
            notifyListeners();
        }
    }

    public double retouchStrength() {
        return retouchStrength;
    }

    public void setRetouchStrength(double retouchStrength) {
        double clamped = clampFinite(retouchStrength, 0.01, 1.0, "retouchStrength");
        if (Double.compare(this.retouchStrength, clamped) != 0) {
            this.retouchStrength = clamped;
            notifyListeners();
        }
    }

    public String textFontFamily() {
        return textFontFamily;
    }

    public void setTextFontFamily(String textFontFamily) {
        String effective = (textFontFamily == null || textFontFamily.isBlank()) ? "SansSerif" : textFontFamily;
        if (!this.textFontFamily.equals(effective)) {
            this.textFontFamily = effective;
            notifyListeners();
        }
    }

    public double textFontSize() {
        return textFontSize;
    }

    public void setTextFontSize(double textFontSize) {
        double clamped = clampFinite(textFontSize, TextSpec.MIN_FONT_SIZE, TextSpec.MAX_FONT_SIZE, "textFontSize");
        if (Double.compare(this.textFontSize, clamped) != 0) {
            this.textFontSize = clamped;
            notifyListeners();
        }
    }

    public boolean textBold() {
        return textBold;
    }

    public void setTextBold(boolean textBold) {
        if (this.textBold != textBold) {
            this.textBold = textBold;
            notifyListeners();
        }
    }

    public boolean textItalic() {
        return textItalic;
    }

    public void setTextItalic(boolean textItalic) {
        if (this.textItalic != textItalic) {
            this.textItalic = textItalic;
            notifyListeners();
        }
    }

    public TextSpec.Alignment textAlignment() {
        return textAlignment;
    }

    public void setTextAlignment(TextSpec.Alignment textAlignment) {
        Objects.requireNonNull(textAlignment, "textAlignment");
        if (this.textAlignment != textAlignment) {
            this.textAlignment = textAlignment;
            notifyListeners();
        }
    }

    public void addListener(Runnable listener) {
        Objects.requireNonNull(listener, "listener");
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    private void notifyListeners() {
        for (Runnable listener : listeners) {
            listener.run();
        }
    }

    private static double clampFinite(double value, double min, double max, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite: " + value);
        }
        return Math.clamp(value, min, max);
    }
}
