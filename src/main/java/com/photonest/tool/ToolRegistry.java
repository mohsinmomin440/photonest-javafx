package com.photonest.tool;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Ordered registry of active interactive {@link Tool} instances with display metadata and shortcut keys.
 */
public final class ToolRegistry {

    public record Entry(
            Tool tool,
            String displayName,
            String shortcutKey,
            String tooltipDescription) {
        public Entry {
            Objects.requireNonNull(tool, "tool");
            Objects.requireNonNull(displayName, "displayName");
            shortcutKey = shortcutKey == null ? "" : shortcutKey.toUpperCase(Locale.ROOT);
            tooltipDescription = tooltipDescription == null ? displayName : tooltipDescription;
        }
    }

    private final Map<String, Entry> byId = new LinkedHashMap<>();
    private final List<Entry> ordered = new ArrayList<>();

    public void register(Tool tool, String displayName, String shortcutKey, String tooltipDescription) {
        Entry entry = new Entry(tool, displayName, shortcutKey, tooltipDescription);
        String id = tool.id();
        if (byId.containsKey(id)) {
            throw new IllegalArgumentException("Duplicate tool id: " + id);
        }
        byId.put(id, entry);
        ordered.add(entry);
    }

    public List<Entry> entries() {
        return Collections.unmodifiableList(ordered);
    }

    public Optional<Entry> findById(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(byId.get(id));
    }

    public Optional<Entry> findByShortcut(String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        String upper = key.trim().toUpperCase(Locale.ROOT);
        for (Entry entry : ordered) {
            if (entry.shortcutKey().equals(upper)) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    public Tool defaultTool() {
        return findById(BrushTool.ID)
                .map(Entry::tool)
                .orElseGet(() -> ordered.isEmpty() ? null : ordered.get(0).tool());
    }

    /** Creates the base Photonest tool registry in toolbar order. */
    public static ToolRegistry createBase() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(
                new MoveTool(),
                "Move",
                "V",
                "Move (V) — Move active layer or nudge with arrow keys");
        registry.register(
                new MarqueeTool(),
                "Marquee",
                "M",
                "Marquee (M) — Rectangular or elliptical selection (Shift: square/circle; set mode in options bar)");
        registry.register(
                new LassoTool(),
                "Lasso",
                "L",
                "Lasso (L) — Freehand selection (set New/Add/Subtract/Intersect mode in options bar)");
        registry.register(
                new PolygonLassoTool(),
                "Polygon Lasso",
                "",
                "Polygon Lasso — Click polygon vertices (Double-click/Enter: close, Backspace: undo point)");
        registry.register(
                new MagicWandTool(),
                "Magic Wand",
                "W",
                "Magic Wand (W) — Select matching colour region");
        registry.register(
                new BrushTool(),
                "Brush",
                "B",
                "Brush (B) — Paint soft or hard strokes (Alt: sample colour)");
        registry.register(
                new EraserTool(),
                "Eraser",
                "E",
                "Eraser (E) — Erase pixels to transparency (Alt: sample colour)");
        registry.register(
                new BucketTool(),
                "Paint Bucket",
                "G",
                "Paint Bucket (G) — Fill matching pixels");
        registry.register(
                new GradientTool(),
                "Gradient",
                "",
                "Gradient — Linear or radial colour gradient");
        registry.register(
                new CloneTool(),
                "Clone Stamp",
                "S",
                "Clone Stamp (S) — Alt+click to sample source, drag to stamp");
        registry.register(
                new HealingTool(),
                "Spot Healing",
                "J",
                "Spot Healing (J) — Click or drag to heal spots (Alt: sample source)");
        registry.register(
                new ToneTool(),
                "Dodge / Burn / Blur",
                "O",
                "Dodge / Burn / Blur (O) — Lighten, darken, or soften pixels");
        registry.register(
                new SmudgeTool(),
                "Smudge",
                "",
                "Smudge — Smear pixels along drag direction");
        registry.register(
                new ShapeTool(),
                "Shape",
                "U",
                "Shape (U) — Draw rectangle, rounded rect, ellipse, or line layer (Shift: constrain)");
        registry.register(
                new TextTool(),
                "Text",
                "T",
                "Text (T) — Click canvas to add an editable text layer");
        registry.register(
                new PenTool(),
                "Pen",
                "P",
                "Pen (P) — Click/drag Bezier anchors (Enter: stroke, Shift+Enter: selection)");
        registry.register(
                new EyedropperTool(),
                "Eyedropper",
                "I",
                "Eyedropper (I) — Sample composite colour (Alt: background)");
        registry.register(
                new CropTool(),
                "Crop",
                "C",
                "Crop (C) — Drag crop region and press Enter to crop (Esc: cancel)");
        registry.register(
                new FreeTransformTool(),
                "Free Transform",
                "",
                "Free Transform (Ctrl+T) — Scale & rotate active layer (Enter: apply, Esc: cancel)");
        registry.register(new HandTool(), "Hand", "H", "Hand (H) — Pan canvas");
        return registry;
    }
}
