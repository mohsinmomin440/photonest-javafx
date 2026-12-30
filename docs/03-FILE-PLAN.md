# 03. File plan

Root: `src/main/java/com/photonest/`. **Ph** = phase in which the file is created. Owner `lead` means the orchestrator only. Small helper classes may be added in the owner's own package; record important ones here.

## core
| File | Job and logic | Ph | Owner |
|---|---|---|---|
| `Rect`, `PixelImage`, `Mask` | See architecture section 2 | 0 | lead |
| `Layer`, `RasterLayer` | Properties; pixels with an offset | 0 | lead |
| `Guide` | Canvas guide line record (horizontal/vertical + position) | 7 | lead |
| `Document` | Layer list, guides, active layer, revision counter, listeners | 0, 7 | lead |
| `BlendMode` | Enum of 12 modes with display names | 0 | lead |
| `Selection` | Immutable `Mask` plus tight bounds | 0 | lead |
| `Adjustment` | Contract for pixel-only colour changes | 0 | lead |
| `DocumentLimits` | One place for 8192 px per side and 40 megapixels; used by dialogs and `ImageReader` | 1 | lead |
| `PhotonestException`, `CancelToken` | Readable errors; volatile cancel flag | 0 | lead |
| `AdjustmentLayer`, `GroupLayer` | Phase 5 non-destructive adjustment & group layers | 5 | lead |
| `TextLayer`, `TextSpec` | Text data and cached raster | 6 | lead |

`Layer` is sealed, so extend its `permits` list when a new type is added, and handle the type in every `switch`.

## engine
| File | Job and logic | Ph | Owner |
|---|---|---|---|
| `Blend` | Per-pixel formulas (alg. 1, 2) | 1 | engine-dev |
| `Compositor` | Bottom to top over the dirty rect; parallel rows; later masks, groups, clipping, adjustments | 1, 5 | engine-dev |
| `Premultiply` | Straight to premultiplied and back | 1 | engine-dev |
| `Resampler` | Nearest, bilinear, bicubic, area average (alg. 9) | 3 | engine-dev |
| `AffineTransformer` | Rotate, flip, free transform by inverse mapping | 3 | engine-dev |
| `Histogram` | 256 bins for R, G, B and luminance | 4 | engine-dev |
| `TextRasterizer` | `TextSpec` to `PixelImage`, with Java2D | 6 | engine-dev |
| `ShapeRasterizer` | Anti-aliased shapes, with Java2D | 6 | engine-dev |

Java2D (`BufferedImage`, `Graphics2D`) is allowed only for text, shapes, lasso rasterising and image files.

## history
| File | Job and logic | Ph | Owner |
|---|---|---|---|
| `Edit`, `History` | Contracts; stack with budget | 0 | lead |
| `PixelPatchEdit` | Before and after of one rectangle of one layer | 2 | engine-dev |
| `LayerPropertyEdit` | Name, opacity, visibility, blend, lock, offset, clipped, group expand, adjustment; merges slider drags | 1, 5 | engine-dev |
| `LayerStructureEdit` | Add, remove, move, merge, group/ungroup | 1, 5 | engine-dev |
| `MaskEdit` | Attach, delete, toggle enabled, paint patch, apply mask to raster | 5 | lead |
| `SelectionEdit` | Old and new selection | 3 | engine-dev |
| `DocumentStateEdit` | Whole-document changes: crop, resize, flatten, rotate | 3 | engine-dev |
| `GuidesEdit` | Undoable add/clear document guides | 7 | lead |
| `LayerTransformEdit` | Reversible pixels + offset transform (`FreeTransformTool`) | 3 | lead |

## selection
| File | Job and logic | Ph | Owner |
|---|---|---|---|
| `SelectionOps` | Add, subtract, intersect, invert, feather, expand, contract | 3 | engine-dev |
| `SelectionShapes` | Rectangle, ellipse, polygon to mask | 3 | engine-dev |
| `FloodFill` | Scanline fill for wand and bucket (alg. 5) | 2 | engine-dev |
| `OutlineTracer` | Mask to line segments for marching ants (alg. 6) | 3 | engine-dev |

## filter
| File | Job and logic | Ph | Owner |
|---|---|---|---|
| `Filter` | Contract | 0 | lead |
| `FilterRegistry`, `AdjustmentFilter` | Ordered list with category; builds the menus; LUT adjustment filter contract | 4 | lead |
| `ParamSpec` | Slider, checkbox or choice description, so the UI can build dialogs | 4 | lead |
| `SelectionBlend` | Mixes filtered and original through the selection (alg. 4) | 4 | engine-dev |
| `adjust/*` | `AdjustSupport`, `BrightnessContrastFilter`, `ExposureFilter`, `GrayscaleFilter`, `InvertFilter`, `HueSaturationFilter`, `LevelsFilter`, `CurvesFilter`, `ColorBalanceFilter`, `WhiteBalanceFilter`, `ThresholdFilter`, `PosterizeFilter`, `SepiaFilter` (`LevelsParams`, `CurvesParams` contracts) | 4 | engine-dev |
| `blur/*` | `BlurSupport`, `GaussianBlurFilter`, `MotionBlurFilter`, `RadialBlurFilter` (alg. 8) | 4 | engine-dev |
| `effect/*` | `UnsharpMaskFilter`, `AddNoiseFilter`, `MedianFilter`, `PixelateFilter`, `VignetteFilter`, `EdgeDetectFilter`, `EmbossFilter` | 4 | engine-dev |

## tool
| File | Job and logic | Ph | Owner |
|---|---|---|---|
| `Tool`, `ToolEvent`, `ToolContext`, `ToolKey`, `OverlayShape` | Contracts | 0 | lead |
| `HandTool` | Viewport pan tool | 1 | lead |
| `ToolRegistry`, `ToolOptions` | All tools; shared option values | 2 | lead |
| `StrokeEngine` | Dabs, spacing, coverage (alg. 3) | 2 | tools-dev |
| `BrushTool`, `EraserTool`, `EyedropperTool`, `BucketTool` | Use `StrokeEngine` and `FloodFill` | 2 | tools-dev |
| `MoveTool` | Moves the layer offset; one edit per drag | 3 | tools-dev |
| `MarqueeTool`, `LassoTool`, `PolygonLassoTool`, `MagicWandTool` | Build selections with four modes | 3 | tools-dev |
| `CropTool`, `FreeTransformTool` | Handles through `overlay()`; Enter commits | 3 | tools-dev |
| `TextTool`, `ShapeTool`, `GradientTool` | Editable text layers, shape layers, linear/radial gradients | 6 | tools-dev |
| `CloneTool`, `HealingTool`, `ToneTool`, `SmudgeTool` | alg. 10, 11 (plus shared `Phase6ToolSupport`) | 6 | tools-dev |

## io
| File | Job and logic | Ph | Owner |
|---|---|---|---|
| `ImageReader` | Check size first, then decode with ImageIO to straight ARGB | 1 | io-dev |
| `ImageExporter` | PNG; JPG on white, with quality | 1 | io-dev |
| `ProjectWriter`, `ProjectReader` | `.pnest`, architecture section 7 (`ProjectManifest`, `ProjectPngCodec`, `AtomicFileOps`) | 5 | io-dev |
| `AutosaveService` | Recovery folder in `~/.photonest/recovery`; atomic recovery write/list/read | 5 | io-dev |

## ui
| File | Job and logic | Ph | Owner |
|---|---|---|---|
| `MainWindow` | Builds the layout (plus `EmptyWorkspacePane`, `StatusBar`, `EditorActions`, `ClipboardOperations`, `FilterCoordinator`, `FilterPreviewSession`, `AutosaveCoordinator`, `DefaultUiPrompter`, `Icons`) | 0, 1 | ui-dev |
| `canvas/CanvasView`, `canvas/ViewTransform` | Render pipeline; zoom and pan maths | 1 | ui-dev |
| `canvas/OverlayRenderer` | Draws `OverlayShape`, ants, cursor (`GridAndGuidesRenderer` for rulers, grid, guides & snap) | 2, 7 | ui-dev |
| `canvas/InputRouter` | Mouse and keys to `ToolEvent`; space-pan | 2 | ui-dev |
| `panel/LayersPanel` | Hierarchical top-first tree, mask/blend/opacity, thumbnails (`LayerListCell`, `LayerOperations`, `LayerContextMenu`) | 1, 5 | ui-dev |
| `panel/HistoryPanel`, `panel/ColorPanel`, `panel/ToolBarPanel`, `panel/ToolOptionsBar` | History jumps, RGB/hex/swatches, tool strip, contextual options | 2 | ui-dev |
| `panel/HistogramPanel` | Debounced live document histogram (`HistogramRenderer` shared plotter) | 4 | ui-dev |
| `dialog/NewDocumentDialog`, `dialog/ExportDialog` | Validated input | 1 | ui-dev |
| `dialog/ImageSizeDialog`, `dialog/CanvasSizeDialog`, `dialog/SelectionModifyDialog`, `dialog/FillDialog` | Validated Phase 3 transform, selection modify & fill dialogs | 3 | ui-dev |
| `dialog/FilterDialog` | Generic dialog generated from `ParamSpec` (`FilterDialogSupport` shared preview/reset/cancel wiring) | 4 | ui-dev |
| `dialog/LevelsDialog`, `dialog/CurvesDialog` | Custom interactive tone graphs (`LevelsGraphRenderer` for Levels; Fritsch-Carlson spline for Curves) | 4 | ui-dev |
| `dialog/TextDialog` | Modal English + Gujarati text, font, size, color & alignment dialog | 6 | ui-dev |
| `dialog/AddGuideDialog`, `dialog/ShortcutsDialog` | Add Guide axis/position prompt & Keyboard Shortcuts reference | 7 | ui-dev |
| `MenuFactory`, `Shortcuts` | Menus from registries; one table of shortcuts | 1 | ui-dev |

## session
| File | Job and logic | Ph | Owner |
|---|---|---|---|
| `EditorContext` | Active session, tool, colours, theme and status as observable properties. Created in `app` in phase 0; move it here at the start of phase 1 | 1 | lead |
| `DocumentSession` | Document, history and file path of one tab. Holds no view | 1 | lead |
| `TaskRunner` | Background jobs, progress, cancel, errors reported through a callback | 1 | lead |

## app
| File | Job and logic | Ph | Owner |
|---|---|---|---|
| `Launcher` | Plain `main` that calls `Application.launch(App.class)`; must **not** extend `Application` | 0 | lead |
| `App` | Theme, window, global exception handler | 0 | lead |
| `Settings` | `java.util.prefs.Preferences` | 7 | ui-dev |

## resources
`src/main/resources/com/photonest/`: `css/app.css`, `icons/` (own SVG paths or an openly licensed set; record the licence in the README).

## tests
Mirror the main packages. See `07-TESTING.md`.
