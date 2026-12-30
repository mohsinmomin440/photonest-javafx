# 07. Testing

JUnit 6. Core tests run without JavaFX. Expected values come from the formulas or hand calculation, **not** from copying the program's own output.

## Must exist
| Test | Proves |
|---|---|
| `ArchitectureTest` | Scans sources: no `javafx` import in `core`, `engine`, `history`, `selection`, `filter`, `io`, `tool` |
| `RectTest` | Empty, touching, negative and outside cases |
| `BlendTest` | Every mode at 0, 0.25, 0.5, 1 and with partial alpha |
| `CompositorTest` | Offsets, opacity, order; a dirty-rect composite equals the full composite |
| `HistoryTest` | Exact pixels after undo and redo; branch clearing; memory limit; saved-state flag |
| `StrokeEngineTest` | Same path split into few or many events gives nearly the same stroke; opacity cap |
| `FloodFillTest` | Tolerance, corners, concave shapes, a full 40 MP fill without stack overflow |
| `SelectionOpsTest` | All modes, soft values, empty result |
| `FilterContractTest` | For **every** registered filter: source unchanged, same size, 1x1 image works, cancel works, transparent stays transparent where expected |
| `AdjustmentTest` | Identity parameters change nothing; known points; extremes stay in range |
| `BlurTest` | Constant image unchanged; brightness kept; no dark halo beside transparency |
| `TransformTest` | Four 90 degree turns and double flip are exact |
| `ImageIoTest` | PNG round trip exact, JPG on white, corrupt and oversized files refused |
| `ProjectRoundTripTest` | Every layer type and property; damaged and hostile archives refused; failed save keeps the old file |

Random edit test: apply 200 random edits (fixed seed), undo all, compare with the start; redo all, compare with the end.

Performance tests are tagged `perf` and excluded from the normal build. Record real numbers in `08-PROGRESS.md`.

## Manual script (Phase 8, and after large changes)
1. Start; create 1920x1080; paint; add a text layer; undo and redo everything.
2. Open a 12 MP photo; zoom, pan, crop; curves; blur within a feathered selection.
3. Save the project, close, reopen, export PNG and JPG, view both in Windows Photos.
4. Try: corrupt file, a read-only folder, a file with spaces and Gujarati characters in its name, closing with unsaved work.
5. Press shortcuts during a brush stroke; switch tool, tab and layer in the middle of a gesture.
6. Work for 10 minutes and watch memory: it must level off.
