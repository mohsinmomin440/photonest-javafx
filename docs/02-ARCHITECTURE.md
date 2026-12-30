# 02. Architecture

## 1. Layers of the application

```
app  ->  ui  ->  session  ->  tool  ->  history, selection, filter, engine  ->  core
                 io    ->  filter, core
```
Arrows show allowed dependencies: a package may use anything to its right, never to its left. `session`, `ui` and `app` may use `io`. `io` never composites: callers pass it an already composited image for export and previews. `tool` may use only JavaFX-free types. The types `Selection` and `Adjustment` live in `core`, because `Document` and `AdjustmentLayer` hold them; their operations live in `selection` and `filter`.

Base package: `com.photonest`. No `module-info.java`; run on the classpath through `Launcher`.

| Package | Job | JavaFX? |
|---|---|---|
| `core` | `PixelImage`, `Rect`, `Document`, layers, masks, `Selection`, `Adjustment` | No |
| `engine` | Blending, compositing, resampling, histogram | No |
| `history` | Undo and redo | No |
| `selection` | Selection operations | No |
| `filter` | Filters and adjustments | No |
| `io` | Image files, project files, autosave | No |
| `tool` | Mouse tools as state machines | No |
| `ui` | Panels, canvas, dialogs | Yes |
| `session` | Shared editor state without any controls: `EditorContext`, `DocumentSession`, `TaskRunner` | Properties and concurrency only |
| `app` | Startup, wiring, settings | Yes |

## 2. Core contracts

Written by the lead in Phase 0. Names and meaning are fixed; add members only when needed.

```java
/** Integer rectangle; x/y inclusive, right/bottom exclusive. */
public record Rect(int x, int y, int width, int height) {
    public static final Rect EMPTY = new Rect(0, 0, 0, 0);
    public int right();  public int bottom();  public boolean isEmpty();
    public Rect intersect(Rect o);  public Rect union(Rect o);   // EMPTY is neutral for union
    public Rect expand(int amount); public Rect translate(int dx, int dy);
}

/** Straight (non-premultiplied) ARGB, row-major: argb[y * width + x]. */
public final class PixelImage {
    public PixelImage(int width, int height);          // transparent
    public int width();  public int height();
    public int[] data();                               // live array, for hot loops
    public PixelImage copy();
    public PixelImage copyRegion(Rect r);              // r must lie inside
    public void writeRegion(PixelImage src, int x, int y);   // replaces, does not blend; clips
}

/** 8-bit coverage, 0 = none, 255 = full. Used by layer masks and selections. */
public final class Mask { int width(); int height(); byte[] data(); Mask copy(); }
```

```java
public abstract sealed class Layer
        permits RasterLayer, TextLayer, AdjustmentLayer, GroupLayer {
    // id (UUID), name, visible, locked, opacity 0..1, blendMode, clipped, mask (nullable), maskEnabled
}
// RasterLayer:     PixelImage pixels, int offsetX, offsetY (position in the document)
// TextLayer:       TextSpec spec + cached raster, offsetX, offsetY
// AdjustmentLayer: Adjustment adjustment
// GroupLayer:      List<Layer> children

public final class Document {
    // width, height, List<Layer> layers (index 0 = BOTTOM), activeLayerId, Selection selection (null = everything)
    // Setters are only called from Edit implementations.
    // Listener: documentChanged(Rect dirty, ChangeKind kind)   kind: PIXELS, STRUCTURE, PROPERTIES, SELECTION
}
```
A layer mask always has the **document's** size and coordinates. Moving a layer does not move its mask. Resize, crop, rotate and flip also transform every mask and the selection.

```java
public interface Edit {
    String label();
    void redo(Document doc);      // also used for the first execution
    void undo(Document doc);
    long memoryBytes();
}
public final class History {
    void execute(Edit edit);      // redo(), push, clear the redo branch
    void pushApplied(Edit edit);  // for strokes already painted live
    boolean canUndo(); boolean canRedo(); void undo(); void redo(); void jumpTo(int index);
}
```

```java
public interface Filter<P> {
    String id();  String displayName();  P defaults();
    /** Never modifies src. Same size as src. Checks token between rows. */
    PixelImage apply(PixelImage src, P params, CancelToken token);
}
/** Depends only on the pixel's own colour, so it can be an adjustment layer. Alpha is unchanged. */
public interface Adjustment { String id(); int applyPixel(int argb); }

public interface Tool {
    String id();
    void onPress(ToolEvent e, ToolContext c);
    void onDrag(ToolEvent e, ToolContext c);
    void onRelease(ToolEvent e, ToolContext c);
    default void onMove(ToolEvent e, ToolContext c) {}
    default void onKey(ToolKey key, ToolContext c) {}     // ENTER, ESCAPE, arrows
    default void cancel(ToolContext c) {}                 // tool or tab switched mid-gesture
    default List<OverlayShape> overlay(ToolContext c) { return List.of(); }
}
// ToolEvent:    document x, y (double), shift, alt, ctrl, button, clickCount
// ToolContext:  document, history, colours, options, compositor
// OverlayShape: plain data (line, rect, ellipse, polyline, handle) drawn by the UI
```

## 3. Design patterns, and why
| Pattern | Where | Reason |
|---|---|---|
| Command | `Edit`, `History` | Undo and redo |
| Strategy | `Tool`, `Filter`, `BlendMode` | Add a new one without editing old ones |
| Observer | `Document` listeners | Panels and canvas refresh themselves |
| Registry | `ToolRegistry`, `FilterRegistry` | Menus and toolbar are built from data |
| Composite | `GroupLayer` | A group behaves like a layer |

## 4. Threading
1. `Document` and `History` belong to the JavaFX Application Thread. No locks are needed.
2. Long work goes through `TaskRunner`:
   - On the FX thread: copy the input pixels, and remember the layer ID and `document.revision()`.
   - On the worker: compute a new `PixelImage`.
   - Back on the FX thread: if the revision is unchanged and the layer still exists, execute an `Edit`; otherwise discard the result.
3. While a modal filter dialog is open, editing is blocked. Preview changes cancel the previous job (`CancelToken`) and are debounced by about 60 ms.
4. The compositor runs on the FX thread but splits rows over the common ForkJoin pool and joins. It only processes the dirty rectangle.
5. Save and autosave: take a snapshot (deep copy) on the FX thread, write on the worker.

## 5. Rendering pipeline
```
Edit changes the document
 -> documentChanged(dirty)
 -> CanvasView unites dirty rects until the next frame (AnimationTimer)
 -> Compositor.composite(doc, dirty, result)          straight ARGB
 -> premultiply the dirty rect into the display int[] (INT_ARGB_PRE)
 -> pixelBuffer.updateBuffer(pb -> dirtyRectangle2D)
 -> draw on the viewport Canvas: checkerboard, image at zoom/pan, then overlay
```
- `PixelBuffer` accepts only premultiplied formats: use `PixelFormat.getIntArgbPreInstance()`. An 8192x5000 buffer was tested successfully on this laptop.
- The `Canvas` node has the size of the **viewport**, not of the image.
- Draw overlays (marching ants, handles, guides, brush cursor) on a second transparent Canvas, so moving the pointer never recomposites.
- `setImageSmoothing(false)` from 200% zoom.
- Coordinates: `docX = (viewX - panX) / zoom`. Only `ViewTransform` does this maths.

## 6. Undo memory
- Pixel edits store **only the changed rectangle**, before and after (`PixelPatchEdit`).
- Property edits store the old and new value.
- Structure edits keep a reference to the removed layer.
- Whole-document operations (crop, resize) store the old layer list and size.
- Budget: 25% of max heap, and at most 100 steps. Drop the oldest first, but always keep the latest step.
- "Dirty" state: compare the current history position with the saved position. If the saved step was dropped, or its branch was discarded, the document is dirty.

## 7. Project file `.pnest`
A ZIP file:
```
manifest.json          formatVersion, size, layer tree, properties, text specs, adjustments, guides
layers/<uuid>.png      raster pixels
masks/<uuid>.png       8-bit grayscale
preview.png            max 256 px
```
- Save to a temporary file in the same folder, then move it over the target (atomic if supported). A failed save must not damage the old file.
- When reading: refuse unknown newer `formatVersion`; read only names listed in the manifest; never extract to disk; check image dimensions **before** decoding; limit the total decoded size. A project file is untrusted input.
- Adjustments are saved as `id` plus parameters. Never use Java serialization or Jackson default typing.

## 8. Errors
- `io` throws `PhotonestException` with a readable message and the cause.
- `TaskRunner` shows an error dialog. A global handler logs uncaught exceptions and suggests saving.
- `OutOfMemoryError` in a task: drop the result, tell the user, keep the document.
