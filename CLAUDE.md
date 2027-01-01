# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

The project rules, basic commands, style and git conventions are in AGENTS.md and apply in full:

@AGENTS.md

## More commands

- One test method: `.\mvnw.cmd -ntp test "-Dtest=CompositorTest#methodName"`
- From Git Bash, use `./mvnw.cmd` with the same arguments.
- Packaging with `jpackage`: see `README.md`. The Maven version is still `0.1.0`, so the jar is `photonest-0.1.0.jar`; the release number is set only by `--app-version`.
- There is no separate linter. The compiler runs with `-Xlint:all`, so check the build output for new warnings.
- Performance tests: `.\mvnw.cmd -ntp test "-Dgroups=perf"`. They are excluded from normal builds, so `-Dtest=PerformanceBenchmarkTest` without `-Dgroups=perf` runs 0 tests and still reports BUILD SUCCESS.
- A passing `verify` prints SEVERE stack traces (missing files, failed writes) from tests that exercise error paths. Judge by the `Tests run:` summary.

## Status

All phases in `docs/06-PHASES.md` are done; the latest release tag is v1.0.2. `docs/08-PROGRESS.md` holds the decisions table, known gaps, and the extras skipped on purpose (X06, U04, U05, U06).

## Architecture

`docs/02-ARCHITECTURE.md` has the contracts. This section covers how the pieces connect.

**Layering is enforced by a test.** `ArchitectureTest` scans the sources for forbidden references between packages, including fully qualified ones. Beyond AGENTS.md rule 2: `tool` must also be free of JavaFX, `io` may use only `core` and `filter`, and `session` may use JavaFX properties and concurrency but not `scene`, `stage` or AtlantaFX.

**State.** `EditorContext` is the application-wide state: open sessions, active tool, colours, `TaskRunner`, `ToolRegistry`, `FilterRegistry`. Each tab is a `DocumentSession` that owns one `Document`, its `History`, and its zoom, pan and view toggles. `App` creates the context and `MainWindow` wires everything else to it.

**Edit flow.** Menus, shortcuts and panels call `EditorActions` (layer-tree work is in `LayerOperations`), which runs an `Edit` through `History`. The `Edit` changes the `Document`, which notifies listeners with a dirty rectangle, and `CanvasView` recomposites only that area. Pick the existing `Edit` by scope:
- `PixelPatchEdit`: pixels of one raster layer, including growing the layer
- `LayerTransformEdit`: a layer's whole buffer and offset
- `LayerPropertyEdit`: properties, offset, text spec, adjustment parameters, style
- `LayerStructureEdit`: add, remove, move, group, merge
- `MaskEdit`, `SelectionEdit`, `GuidesEdit`
- `DocumentStateEdit`: anything that changes the document's size or several layers at once

**Mouse input.** `InputRouter` converts view events to document coordinates and calls the active `Tool` with a `ToolContext`, which is how tools reach the document, history, options and text prompt without JavaFX. Live strokes modify the layer while dragging and then call `history.pushApplied` once on release.

**Compositing.** `Compositor` compiles the layer tree into a `CompositePlan` for the dirty rectangle (resolving clipping, masks, groups and layer styles), and `CompositeRenderer` evaluates it row by row, in parallel for large regions.

**Filters.** An `AdjustmentFilter` works per pixel, so it serves both as a destructive filter and as an `AdjustmentLayer`; any other `Filter` is destructive only. A `FilterRegistry` entry carries `ParamSpec`s (which build the generic dialog) and a `ParamCodec` (which also defines the parameter map stored for adjustment layers in `.pnest`). Filter ids and parameter keys are therefore part of the file format: do not rename them. `FilterPreviewSession` handles live preview, cancel and commit for every filter dialog.

**Theming.** `App.applyTheme` stacks three layers: the AtlantaFX Primer theme, then `theme-dark.css` or `theme-light.css` (colour values only), then `app.css` (layout rules that refer to palette colours by name; only the RGB slider gradients and the dark Levels/Curves plot background are fixed there).

## Changes that touch several places

- **New filter or tool:** follow `.agents/skills/add-filter/SKILL.md` or `.agents/skills/add-tool/SKILL.md`. For a tool, also add its icon to `Icons.forTool` (an unknown id silently shows the brush icon) and its options to `ToolOptionsBar`.
- **New layer type or layer property:** `Layer` is sealed, but much of the handling uses `instanceof`, so the compiler will not find every place. Search for `TextLayer` to see them: `CompositePlan`, the `history` edits, `ProjectManifest`/`ProjectWriter`/`ProjectReader`, and the layer panel classes.
- **Theme colours:** define every `-color-*` and `-photonest-*` name in both theme files, or `WorkspaceLayoutTest` fails. Anything drawn on a JavaFX `Canvas` cannot read the CSS, so `CanvasView`, `GridAndGuidesRenderer`, `OverlayRenderer`, `CurvesDialog` and `LevelsGraphRenderer` hold their own colour constants; update them to match.

## UI tests

The tests in `src/test/java/com/photonest/ui` that build a `MainWindow` (`Phase*UiTest`, `Phase8ManualScriptTest`, `WorkspaceLayoutTest`) start the real JavaFX toolkit and need a desktop session. Most `Phase*` tests build it with a stub `EditorActions.UiPrompter`, the interface behind which the modal dialogs sit (`LayerStyleDialog` is the exception and is shown directly). A new dialog should go through `UiPrompter` too, or tests that reach it will block. Dispose the `MainWindow` and shut down its `TaskRunner` at the end of each test.

`WorkspaceLayoutTest` checks that the toolbar, panels and status bar fit at the 1100 x 700 minimum window size in both themes. Run it after any change to panel sizes, padding or CSS.
