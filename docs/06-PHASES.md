# 06. Phases

One phase at a time, without pausing between them. Each ends with the `phase-gate` skill. "Parallel" lists tasks that may run together in separate worktrees after the lead has committed the contracts.

## Phase 0: Foundation
Lead: all contracts marked phase 0, `Launcher`, `App`, `EditorContext`. Then `ui-dev`: empty `MainWindow`. `test-engineer`: `Rect`, `PixelImage`, `History` tests and `ArchitectureTest`.

**Check:** the themed window opens; build passes; no `javafx` import in the core packages.

## Phase 1: See an image, with layers
PRD: F01 F02 F03 F05 V01 V02 V03 L01 L02 L03 L04 (merge down; flatten waits for phase 3)

Parallel: `engine-dev` (Blend, Compositor, layer edits), `io-dev` (reader, exporter), `ui-dev` (canvas, layers panel, dialogs, menus).

**Check:** open a photo, add a second one as a layer, change its blend mode and opacity, zoom at the pointer, undo everything, export, and open the exported file. Open a corrupt file.

## Phase 2: Paint and undo
PRD: T01 T02 T03 T04 H01 H02

Order: `engine-dev` (PixelPatchEdit, FloodFill) and `ui-dev` (input, colour, history, options) in parallel; then `tools-dev`.

**Check:** fast curved strokes have no gaps; a 50% stroke crossing itself stays even; 50 undos restore the exact image; painting while zoomed and panned lands under the cursor.

## Phase 3: Select and transform
PRD: S01 S02 S03 S04 S05 S06 X01 X02 X03 X04 X05, flatten

Order: `engine-dev` first, then `tools-dev` and `ui-dev` in parallel.

**Check:** feathered ellipse, paint inside it, invert, delete. Crop and undo. Rotate by 90 degrees four times. Copy from another program and paste.

## Phase 4: Adjustments and filters
PRD: A01 A02 A03 A04 A05 E01 E02 E03

Lead: registry and `ParamSpec`. Parallel: `engine-dev` for adjustments, a second `engine-dev` for blur and effects (different subpackages), `ui-dev` for dialogs and the histogram.

**Check:** live preview is smooth on a 12 MP photo; Cancel restores the image; cancelling a slow filter works; a filter with a feathered selection has a soft edge; blur on a transparent layer has no dark halo.

## Phase 5: Non-destructive editing and projects
PRD: L05 L06 L07 L08 F04 F06

Lead: new layer types. `engine-dev`: compositor. Then `io-dev` and `ui-dev` in parallel.

**Check:** build a document with a group, mask, clipped layer and curves layer; save, reopen and compare. Kill the app from Task Manager and recover.

## Phase 6: Text, shapes and retouching
PRD: G01 G02 T05 T06 T07 T08. Text must also be added to the project format.

**Check:** edit text after reopening; Gujarati and English text both render with a suitable font; heal a spot in a portrait.

## Phase 7: Complete experience
PRD: F07 V04 U01 U02 U03, all shortcuts, empty and error states.

**Check:** the whole shortcut table, both themes, two tabs with separate histories, 125% and 150% Windows scaling.

## Phase 8: Release
PRD: U07. Performance tests against the PRD targets, full manual script, README with real screenshots, installer.

`jpackage` ships with JDK 21. `--type app-image` needs nothing else. `--type exe` or `msi` needs the WiX Toolset: use it only if it is already installed, otherwise deliver the app image as a ZIP in `dist/`.

**Check:** the packaged app starts and works without using the installed JDK.

In the final report, tell the user that `09-VERIFICATION.md` describes the independent review.

## Phase 9: Optional extras
Only after `v1.0` is tagged, one at a time, in this order: L09, E04, G03, X06, U04, U05, F08. Write the PSD reader for F08 by hand: it only needs the flattened 8-bit RGB image stored in the file. Skip any item that would make the app unstable, and record why.

U06 (AI background removal) is **not** part of the autonomous run: it needs a new dependency and a model file whose licence the user must accept.
