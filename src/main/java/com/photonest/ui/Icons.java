package com.photonest.ui;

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
import com.photonest.tool.PenTool;
import com.photonest.tool.PolygonLassoTool;
import com.photonest.tool.ShapeTool;
import com.photonest.tool.SmudgeTool;
import com.photonest.tool.TextTool;
import com.photonest.tool.ToneTool;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.SVGPath;

/**
 * Original vector SVG path icons created for Photonest toolbar and panel controls.
 * Styled through {@code app.css} so icons adapt cleanly across dark and light themes.
 */
public final class Icons {

    private static final String MOVE_PATH =
            "M10 2 L13 5.5 H11 V9 H14.5 V7 L18 10 L14.5 13 V11 H11 V14.5 H13 L10 18 "
                    + "L7 14.5 H9 V11 H5.5 V13 L2 10 L5.5 7 V9 H9 V5.5 H7 Z";

    private static final String MARQUEE_PATH =
            "M3 3 H7 V4.8 H4.8 V7 H3 Z"
                    + "M8.5 3 H11.5 V4.8 H8.5 Z"
                    + "M13 3 H17 V7 H15.2 V4.8 H13 Z"
                    + "M15.2 8.5 H17 V11.5 H15.2 Z"
                    + "M17 13 V17 H13 V15.2 H15.2 V13 Z"
                    + "M8.5 15.2 H11.5 V17 H8.5 Z"
                    + "M7 17 H3 V13 H4.8 V15.2 H7 Z"
                    + "M3 8.5 H4.8 V11.5 H3 Z";

    private static final String LASSO_PATH =
            "M10 3.2 C14.2 3.2 17.2 5.6 17.2 8.6 C17.2 11.6 14.2 14.0 10 14.0 "
                    + "C5.8 14.0 2.8 11.6 2.8 8.6 C2.8 5.6 5.8 3.2 10 3.2 Z"
                    + "M10 5.0 C6.9 5.0 4.6 6.6 4.6 8.6 C4.6 10.6 6.9 12.2 10 12.2 "
                    + "C13.1 12.2 15.4 10.6 15.4 8.6 C15.4 6.6 13.1 5.0 10 5.0 Z"
                    + "M8.2 13.5 H11.2 V15.4 H9.6 L7.6 17.8 L6.1 16.9 L8.2 14.4 Z";

    private static final String POLYGON_LASSO_PATH =
            "M4.5 6.0 L11.5 3.2 L17.0 8.2 L14.2 16.0 L5.8 15.2 Z"
                    + "M6.3 7.2 L7.2 13.6 L13.0 14.2 L15.1 8.7 L11.1 5.0 Z"
                    + "M3.1 4.6 H5.9 V7.4 H3.1 Z"
                    + "M10.1 1.8 H12.9 V4.6 H10.1 Z"
                    + "M15.6 6.8 H18.4 V9.6 H15.6 Z"
                    + "M12.8 14.6 H15.6 V17.4 H12.8 Z"
                    + "M4.4 13.8 H7.2 V16.6 H4.4 Z";

    private static final String MAGIC_WAND_PATH =
            "M2.8 15.8 L8.9 9.7 L10.3 11.1 L4.2 17.2 Z"
                    + "M9.7 8.9 L11.4 7.2 L12.8 8.6 L11.1 10.3 Z"
                    + "M14.5 2.0 L15.4 4.6 L18.0 5.5 L15.4 6.4 L14.5 9.0 L13.6 6.4 L11.0 5.5 L13.6 4.6 Z"
                    + "M9.2 2.4 L9.7 3.3 L10.6 3.8 L9.7 4.3 L9.2 5.2 L8.7 4.3 L7.8 3.8 L8.7 3.3 Z"
                    + "M16.2 9.4 L16.7 10.3 L17.6 10.8 L16.7 11.3 L16.2 12.2 L15.7 11.3 L14.8 10.8 L15.7 10.3 Z";

    private static final String CROP_PATH =
            "M5.2 2.5 H7.0 V13.0 H17.5 V14.8 H5.2 Z"
                    + "M2.5 5.2 H4.3 V7.0 H2.5 Z"
                    + "M7.9 5.2 H14.8 V17.5 H13.0 V7.0 H7.9 Z";

    private static final String FREE_TRANSFORM_PATH =
            "M4.5 6.5 H15.5 V16.5 H4.5 Z"
                    + "M6.1 8.1 V14.9 H13.9 V8.1 Z"
                    + "M3.0 5.0 H6.0 V8.0 H3.0 Z"
                    + "M14.0 5.0 H17.0 V8.0 H14.0 Z"
                    + "M14.0 15.0 H17.0 V18.0 H14.0 Z"
                    + "M3.0 15.0 H6.0 V18.0 H3.0 Z"
                    + "M9.3 4.3 H10.7 V6.5 H9.3 Z"
                    + "M8.4 3.0 A 1.6 1.6 0 1 0 11.6 3.0 A 1.6 1.6 0 1 0 8.4 3.0 Z";

    private static final String BRUSH_PATH =
            "M15.6 2.4a1.6 1.6 0 0 1 2.2 2.2L11.2 11.2l-2.2-2.2L15.6 2.4z"
                    + "M8.4 9.8l2 2c-0.3 2.0-1.4 3.6-3.2 4.5c-1.3 0.6-2.8 0.8-4.2 0.4"
                    + "c0.8-0.9 1.3-1.9 1.6-3.3c0.4-1.8 1.8-3.1 3.8-3.6z";

    private static final String ERASER_PATH =
            "M11.2 3.0L17.2 9.0L13.2 13.0L7.2 7.0Z"
                    + "M6.5 7.7L12.5 13.7L9.2 17.0L3.2 11.0Z"
                    + "M6.5 9.7L5.1 11.1L9.1 15.1L10.5 13.7Z"
                    + "M10.5 15.6H17.4V17H9.1Z";

    private static final String BUCKET_PATH =
            "M7.2 6.5V3.5A1.5 1.5 0 0 1 10.2 3.5V5.0H8.7V3.5Z"
                    + "M9.5 4.2L15.8 10.5L10.3 16.0C9.5 16.8 8.2 16.8 7.4 16.0L4.0 12.6"
                    + "C3.2 11.8 3.2 10.5 4.0 9.7L9.5 4.2Z"
                    + "M16.5 11.5C16.5 11.5 18.5 13.8 18.5 15.1A2 2 0 1 1 14.5 15.1"
                    + "C14.5 13.8 16.5 11.5 16.5 11.5Z";

    private static final String EYEDROPPER_PATH =
            "M13.8 2.8a2.41 2.41 0 0 1 3.4 3.4L14.8 8.6l.8.8-1.2 1.2-5.0-5.0 1.2-1.2.8.8 2.4-2.4z"
                    + "M10.2 6.8L13.2 9.8L6.5 16.5L3.0 17.2L3.7 13.7L10.2 6.8Z"
                    + "M10.3 8.9L5.1 14.1L4.8 15.4L6.1 15.1L11.3 9.9L10.3 8.9Z";

    private static final String SWAP_COLORS_PATH =
            "M4 7h9.5V4.5L17 8l-3.5 3.5V9H4V7z"
                    + "M16 13H6.5v-2.5L3 14l3.5 3.5V15H16v-2z";

    private static final String RESET_COLORS_PATH =
            "M7 7H17V17H7V7ZM8.8 8.8V15.2H15.2V8.8H8.8Z"
                    + "M3 3H12V12H3V3Z";

    private static final String HAND_PATH =
            "M8 2.2a1 1 0 0 1 1 1v5.1h.8V2.9a1 1 0 1 1 2 0v5.4h.8V3.9a1 1 0 1 1 2 0v4.9h.8V5.8"
                    + "a1 1 0 1 1 2 0v6.5c0 3.1-2.2 5.5-5.3 5.5H10c-2.3 0-4.1-1.3-5.2-3.4l-2.1-4.1"
                    + "a1 1 0 0 1 1.7-1l1.8 2.5V3.2a1 1 0 0 1 1-1h.8z";

    private static final String EYE_OPEN_PATH =
            "M10 4.5c-3.9 0-7.1 2.4-8.5 5.5 1.4 3.1 4.6 5.5 8.5 5.5s7.1-2.4 8.5-5.5"
                    + "C17.1 6.9 13.9 4.5 10 4.5zm0 8.6a3.1 3.1 0 1 1 0-6.2 3.1 3.1 0 0 1 0 6.2z"
                    + "M10 8.4a1.6 1.6 0 1 0 0 3.2 1.6 1.6 0 0 0 0-3.2z";

    private static final String EYE_CLOSED_PATH =
            "M3.3 2.5L17.5 16.7l-1.1 1.1-2.2-2.2a8.9 8.9 0 0 1-4.2 1c-3.9 0-7.1-2.4-8.5-5.5"
                    + "a9.6 9.6 0 0 1 3-3.6L2.2 3.6l1.1-1.1zm5.1 5.1L7.3 6.5A9 9 0 0 1 10 4.5"
                    + "c3.9 0 7.1 2.4 8.5 5.5a9.4 9.4 0 0 1-2.4 3.1l-1.4-1.4a3.1 3.1 0 0 0-4.2-4.2"
                    + "L8.4 7.6zm-2 2.4a3.1 3.1 0 0 0 4.3 2.9L6.5 8.7c-.1.4-.1.8-.1 1.3z";

    private static final String LOCK_CLOSED_PATH =
            "M6.5 8.5V6.8a3.5 3.5 0 1 1 7 0v1.7h1.2a1.3 1.3 0 0 1 1.3 1.3v6.4a1.3 1.3 0 0 1-1.3 1.3"
                    + "H5.3A1.3 1.3 0 0 1 4 16.2V9.8a1.3 1.3 0 0 1 1.3-1.3h1.2zm1.8 0h3.4V6.8"
                    + "a1.7 1.7 0 1 0-3.4 0v1.7zm1.7 3.1a1.2 1.2 0 0 0-.7 2.2v1.3h1.4v-1.3"
                    + "a1.2 1.2 0 0 0-.7-2.2z";

    private static final String LOCK_OPEN_PATH =
            "M12.2 8.5V6.8a2.2 2.2 0 0 0-4.3-.6l-1.7-.4A4 4 0 0 1 14 6.8v1.7h.7"
                    + "a1.3 1.3 0 0 1 1.3 1.3v6.4a1.3 1.3 0 0 1-1.3 1.3H5.3A1.3 1.3 0 0 1 4 16.2V9.8"
                    + "a1.3 1.3 0 0 1 1.3-1.3h6.9zm-2.2 3.1a1.2 1.2 0 0 0-.7 2.2v1.3h1.4v-1.3"
                    + "a1.2 1.2 0 0 0-.7-2.2z";

    private static final String ADD_LAYER_PATH =
            "M9.2 3.5h1.6v5.7h5.7v1.6h-5.7v5.7H9.2v-5.7H3.5V9.2h5.7V3.5z";

    private static final String DUPLICATE_LAYER_PATH =
            "M4 6.5A1.5 1.5 0 0 1 5.5 5h7A1.5 1.5 0 0 1 14 6.5v7A1.5 1.5 0 0 1 12.5 15h-7"
                    + "A1.5 1.5 0 0 1 4 13.5v-7zm1.5 0v7h7v-7h-7zM7 2.5h7.5A1.5 1.5 0 0 1 16 4v7.5"
                    + "h-1.5V4H7V2.5z";

    private static final String MOVE_UP_PATH =
            "M10 4.5l5.5 5.5-1.2 1.2-3.4-3.4v7.7H9.1V7.8l-3.4 3.4L4.5 10 10 4.5z";

    private static final String MOVE_DOWN_PATH =
            "M10 15.5l-5.5-5.5 1.2-1.2 3.4 3.4V4.5h1.8v7.7l3.4-3.4 1.2 1.2-5.5 5.5z";

    private static final String MERGE_DOWN_PATH =
            "M9.1 3h1.8v6.1l2.8-2.8 1.2 1.2L10 12.4 5.1 7.5l1.2-1.2 2.8 2.8V3z"
                    + "M4 14.5h12V16H4v-1.5z";

    private static final String DELETE_LAYER_PATH =
            "M7.5 3h5l.8 1.5H16V6H4V4.5h2.7L7.5 3zm-2 4h9l-.7 8.7a1.3 1.3 0 0 1-1.3 1.3h-5"
                    + "a1.3 1.3 0 0 1-1.3-1.3L5.5 7zm2.5 2v5.8h1.4V9H8zm2.6 0v5.8H12V9h-1.4z";

    private static final String LAYER_MASK_PATH =
            "M3.0 4.0H17.0V16.0H3.0V4.0ZM4.6 5.6V14.4H15.4V5.6H4.6Z"
                    + "M10.0 6.5A3.5 3.5 0 1 0 10.0 13.5A3.5 3.5 0 1 0 10.0 6.5Z";

    private static final String LAYER_GROUP_PATH =
            "M2.8 4.2H8.2L9.8 6.0H17.2V15.8H2.8V4.2Z"
                    + "M4.5 7.5V14.2H15.5V7.5H4.5Z";

    private static final String ADJUSTMENT_LAYER_PATH =
            "M10.0 2.8A7.2 7.2 0 1 0 10.0 17.2A7.2 7.2 0 1 0 10.0 2.8Z"
                    + "M10.0 4.5A5.5 5.5 0 0 1 10.0 15.5V4.5Z";

    private static final String GRADIENT_PATH =
            "M3.0 3.0H17.0V17.0H3.0V3.0ZM4.6 4.6V15.4H15.4V4.6H4.6Z"
                    + "M4.6 4.6H11.8L4.6 11.8Z"
                    + "M4.6 13.6L13.6 4.6H15.4V6.4L6.4 15.4H4.6Z"
                    + "M9.0 15.4L15.4 9.0V11.8L11.8 15.4Z";

    private static final String CLONE_PATH =
            "M10.0 2.4A2.3 2.3 0 0 1 11.6 6.3L11.3 10.2H8.7L8.4 6.3A2.3 2.3 0 0 1 10.0 2.4Z"
                    + "M4.0 10.8H16.0V13.6H4.0Z"
                    + "M3.0 15.2H17.0V17.0H3.0Z";

    private static final String HEALING_PATH =
            "M12.6 2.6L17.4 7.4L7.4 17.4L2.6 12.6Z"
                    + "M9.6 6.8L13.2 10.4L10.4 13.2L6.8 9.6Z"
                    + "M5.4 12.2A0.8 0.8 0 1 0 7.0 12.2A0.8 0.8 0 1 0 5.4 12.2Z"
                    + "M12.2 5.4A0.8 0.8 0 1 0 13.8 5.4A0.8 0.8 0 1 0 12.2 5.4Z";

    private static final String TONE_PATH =
            "M10.0 2.4A5.4 5.4 0 1 0 10.0 13.2A5.4 5.4 0 1 0 10.0 2.4Z"
                    + "M10.0 4.0A3.8 3.8 0 0 1 10.0 11.6V4.0Z"
                    + "M9.1 13.0H10.9V17.6H9.1Z";

    private static final String SMUDGE_PATH =
            "M13.6 2.8C15.2 2.8 16.4 4.1 16.4 5.7L11.2 12.8C10.3 14.0 8.7 14.2 7.6 13.3"
                    + "C6.5 12.4 6.2 10.8 7.1 9.7L12.2 3.5C12.6 3.0 13.1 2.8 13.6 2.8Z"
                    + "M3.0 15.6C5.2 14.3 7.6 16.4 10.6 15.9C12.6 15.6 14.6 14.9 17.0 16.1V17.5"
                    + "C14.6 16.4 12.6 17.1 10.6 17.4C7.4 17.9 5.0 15.8 3.0 17.0Z";

    private static final String SHAPE_PATH =
            "M2.8 2.8H11.8V11.8H2.8V2.8ZM4.4 4.4V10.2H10.2V4.4H4.4Z"
                    + "M12.4 7.6A4.8 4.8 0 1 0 12.4 17.2A4.8 4.8 0 1 0 12.4 7.6Z";

    private static final String TEXT_PATH =
            "M3.5 3.2H16.5V6.2H14.8V4.8H11.0V15.2H13.0V16.8H7.0V15.2H9.0V4.8H5.2V6.2H3.5Z";

    private static final String PEN_PATH =
            "M10.0 2.0L14.5 9.0L12.0 16.5H8.0L5.5 9.0L10.0 2.0ZM10.0 5.5A1.2 1.2 0 1 0 10.0 7.9A1.2 1.2 0 1 0 10.0 5.5Z";

    private Icons() {}

    public static Node forTool(String toolId) {
        return forTool(toolId, 20.0);
    }

    public static Node forTool(String toolId, double size) {
        if (toolId == null) {
            return brush(size);
        }
        return switch (toolId) {
            case MoveTool.ID -> move(size);
            case MarqueeTool.ID -> marquee(size);
            case LassoTool.ID -> lasso(size);
            case PolygonLassoTool.ID -> polygonLasso(size);
            case MagicWandTool.ID -> magicWand(size);
            case BrushTool.ID -> brush(size);
            case EraserTool.ID -> eraser(size);
            case BucketTool.ID -> bucket(size);
            case GradientTool.ID -> gradient(size);
            case CloneTool.ID -> cloneStamp(size);
            case HealingTool.ID -> healing(size);
            case ToneTool.ID -> tone(size);
            case SmudgeTool.ID -> smudge(size);
            case ShapeTool.ID -> shape(size);
            case TextTool.ID -> text(size);
            case PenTool.ID -> pen(size);
            case EyedropperTool.ID -> eyedropper(size);
            case CropTool.ID -> crop(size);
            case FreeTransformTool.ID -> freeTransform(size);
            case HandTool.ID -> hand(size);
            default -> brush(size);
        };
    }

    public static Node move(double size) {
        return createIcon(MOVE_PATH, size, "icon-svg");
    }

    public static Node marquee(double size) {
        return createIcon(MARQUEE_PATH, size, "icon-svg");
    }

    public static Node pen(double size) {
        return createIcon(PEN_PATH, size, "icon-svg");
    }

    public static Node lasso(double size) {
        return createIcon(LASSO_PATH, size, "icon-svg");
    }

    public static Node polygonLasso(double size) {
        return createIcon(POLYGON_LASSO_PATH, size, "icon-svg");
    }

    public static Node magicWand(double size) {
        return createIcon(MAGIC_WAND_PATH, size, "icon-svg");
    }

    public static Node crop(double size) {
        return createIcon(CROP_PATH, size, "icon-svg");
    }

    public static Node freeTransform(double size) {
        return createIcon(FREE_TRANSFORM_PATH, size, "icon-svg");
    }

    public static Node brush(double size) {
        return createIcon(BRUSH_PATH, size, "icon-svg");
    }

    public static Node eraser(double size) {
        return createIcon(ERASER_PATH, size, "icon-svg");
    }

    public static Node bucket(double size) {
        return createIcon(BUCKET_PATH, size, "icon-svg");
    }

    public static Node eyedropper(double size) {
        return createIcon(EYEDROPPER_PATH, size, "icon-svg");
    }

    public static Node swapColors(double size) {
        return createIcon(SWAP_COLORS_PATH, size, "icon-svg");
    }

    public static Node resetColors(double size) {
        return createIcon(RESET_COLORS_PATH, size, "icon-svg");
    }

    public static Node hand(double size) {
        return createIcon(HAND_PATH, size, "icon-svg");
    }

    public static Node eye(boolean visible, double size) {
        return createIcon(
                visible ? EYE_OPEN_PATH : EYE_CLOSED_PATH,
                size,
                visible ? "icon-svg" : "icon-svg-muted");
    }

    public static Node lock(boolean locked, double size) {
        return createIcon(
                locked ? LOCK_CLOSED_PATH : LOCK_OPEN_PATH,
                size,
                locked ? "icon-svg-accent" : "icon-svg-muted");
    }

    public static Node addLayer(double size) {
        return createIcon(ADD_LAYER_PATH, size, "icon-svg");
    }

    public static Node duplicateLayer(double size) {
        return createIcon(DUPLICATE_LAYER_PATH, size, "icon-svg");
    }

    public static Node moveUp(double size) {
        return createIcon(MOVE_UP_PATH, size, "icon-svg");
    }

    public static Node moveDown(double size) {
        return createIcon(MOVE_DOWN_PATH, size, "icon-svg");
    }

    public static Node mergeDown(double size) {
        return createIcon(MERGE_DOWN_PATH, size, "icon-svg");
    }

    public static Node deleteLayer(double size) {
        return createIcon(DELETE_LAYER_PATH, size, "icon-svg");
    }

    public static Node layerMask(double size) {
        return createIcon(LAYER_MASK_PATH, size, "icon-svg");
    }

    public static Node layerGroup(double size) {
        return createIcon(LAYER_GROUP_PATH, size, "icon-svg");
    }

    public static Node adjustmentLayer(double size) {
        return createIcon(ADJUSTMENT_LAYER_PATH, size, "icon-svg");
    }

    public static Node gradient(double size) {
        return createIcon(GRADIENT_PATH, size, "icon-svg");
    }

    public static Node cloneStamp(double size) {
        return createIcon(CLONE_PATH, size, "icon-svg");
    }

    public static Node healing(double size) {
        return createIcon(HEALING_PATH, size, "icon-svg");
    }

    public static Node tone(double size) {
        return createIcon(TONE_PATH, size, "icon-svg");
    }

    public static Node smudge(double size) {
        return createIcon(SMUDGE_PATH, size, "icon-svg");
    }

    public static Node shape(double size) {
        return createIcon(SHAPE_PATH, size, "icon-svg");
    }

    public static Node text(double size) {
        return createIcon(TEXT_PATH, size, "icon-svg");
    }

    private static Node createIcon(String svgPathData, double size, String styleClass) {
        Rectangle bounds = new Rectangle(0, 0, 20, 20);
        bounds.setFill(Color.TRANSPARENT);
        SVGPath path = new SVGPath();
        path.setContent(svgPathData);
        path.getStyleClass().add(styleClass);
        Group box = new Group(bounds, path);
        double scale = size / 20.0;
        box.setScaleX(scale);
        box.setScaleY(scale);
        return new Group(box);
    }
}
