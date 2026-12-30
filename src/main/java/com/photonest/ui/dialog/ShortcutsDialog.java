package com.photonest.ui.dialog;

import java.util.List;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Reference dialog opened from {@code Help -> Keyboard Shortcuts...} listing all Photonest
 * menu, tool, and canvas shortcuts.
 */
public final class ShortcutsDialog extends Dialog<Void> {

    public record ShortcutEntry(String category, String keys, String description) {}

    private static final List<ShortcutEntry> ENTRIES = List.of(
            new ShortcutEntry("File", "Ctrl+N", "New Document"),
            new ShortcutEntry("File", "Ctrl+O", "Open Image or Project"),
            new ShortcutEntry("File", "Ctrl+W", "Close Tab"),
            new ShortcutEntry("File", "Ctrl+S", "Save"),
            new ShortcutEntry("File", "Ctrl+Shift+S", "Save As"),
            new ShortcutEntry("File", "Ctrl+Shift+E", "Export Image"),
            new ShortcutEntry("Edit & Selection", "Ctrl+Z", "Undo"),
            new ShortcutEntry("Edit & Selection", "Ctrl+Shift+Z", "Redo"),
            new ShortcutEntry("Edit & Selection", "Ctrl+X / C / V", "Cut / Copy / Paste"),
            new ShortcutEntry("Edit & Selection", "Delete", "Clear Selection"),
            new ShortcutEntry("Edit & Selection", "Shift+Delete", "Fill Selection"),
            new ShortcutEntry("Edit & Selection", "Ctrl+T", "Free Transform"),
            new ShortcutEntry("Edit & Selection", "Ctrl+A / Ctrl+D", "Select All / Deselect"),
            new ShortcutEntry("Edit & Selection", "Ctrl+Shift+I", "Invert Selection"),
            new ShortcutEntry("Layers & Adjustments", "Ctrl+Shift+N", "New Layer"),
            new ShortcutEntry("Layers & Adjustments", "Ctrl+J", "Duplicate Layer"),
            new ShortcutEntry("Layers & Adjustments", "Ctrl+E", "Merge Down"),
            new ShortcutEntry("Layers & Adjustments", "Ctrl+G / Ctrl+Shift+G", "Group / Ungroup Layers"),
            new ShortcutEntry("Layers & Adjustments", "Ctrl+Alt+G", "Create / Release Clipping Mask"),
            new ShortcutEntry("Layers & Adjustments", "Ctrl+L / M / U / I", "Levels / Curves / Hue & Saturation / Invert"),
            new ShortcutEntry("View", "Ctrl++ / Ctrl+-", "Zoom In / Zoom Out"),
            new ShortcutEntry("View", "Ctrl+0 / Ctrl+1", "Fit to Window / 100% Actual Size"),
            new ShortcutEntry("View", "Ctrl+R", "Show / Hide Rulers"),
            new ShortcutEntry("View", "Space + Drag", "Pan Canvas"),
            new ShortcutEntry("Tools & Colours", "V / M / L / W", "Move / Marquee / Lasso / Magic Wand"),
            new ShortcutEntry("Tools & Colours", "C / I / B / E", "Crop / Eyedropper / Brush / Eraser"),
            new ShortcutEntry("Tools & Colours", "G / S / J / O", "Paint Bucket / Clone / Spot Healing / Dodge & Burn"),
            new ShortcutEntry("Tools & Colours", "T / U / H", "Text / Shape / Hand"),
            new ShortcutEntry("Tools & Colours", "[ / ]", "Decrease / Increase Brush Size"),
            new ShortcutEntry("Tools & Colours", "X / D", "Swap / Reset Foreground & Background Colours"));

    public ShortcutsDialog(Window owner) {
        if (owner != null) {
            initOwner(owner);
        }
        setTitle("Keyboard Shortcuts");
        setHeaderText("Photonest Keyboard Shortcuts");
        setResizable(true);

        getDialogPane().getStyleClass().addAll("photonest-dialog", "shortcuts-dialog");
        getDialogPane().getButtonTypes().add(ButtonType.CLOSE);

        Button closeButton = (Button) getDialogPane().lookupButton(ButtonType.CLOSE);
        if (closeButton != null) {
            closeButton.setTooltip(new Tooltip("Close keyboard shortcuts reference"));
            closeButton.setAccessibleText("Close");
        }

        getDialogPane().setContent(buildContent());
    }

    public static List<ShortcutEntry> entries() {
        return ENTRIES;
    }

    private ScrollPane buildContent() {
        VBox sections = new VBox(12);
        sections.getStyleClass().add("shortcuts-sections");

        String currentCategory = null;
        GridPane currentGrid = null;
        int row = 0;

        for (ShortcutEntry entry : ENTRIES) {
            if (!entry.category().equals(currentCategory)) {
                currentCategory = entry.category();
                Label heading = new Label(currentCategory);
                heading.getStyleClass().add("shortcuts-category");
                sections.getChildren().add(heading);

                currentGrid = new GridPane();
                currentGrid.getStyleClass().add("shortcuts-grid");
                ColumnConstraints keyCol = new ColumnConstraints(180.0);
                ColumnConstraints descCol = new ColumnConstraints();
                descCol.setHgrow(Priority.ALWAYS);
                currentGrid.getColumnConstraints().addAll(keyCol, descCol);
                sections.getChildren().add(currentGrid);
                row = 0;
            }
            Label keyLabel = new Label(entry.keys());
            keyLabel.getStyleClass().add("shortcuts-key");
            Label descLabel = new Label(entry.description());
            descLabel.getStyleClass().add("shortcuts-desc");
            currentGrid.add(keyLabel, 0, row);
            currentGrid.add(descLabel, 1, row);
            row++;
        }

        ScrollPane scrollPane = new ScrollPane(sections);
        scrollPane.setFitToWidth(true);
        scrollPane.getStyleClass().add("shortcuts-scroll");
        return scrollPane;
    }
}
