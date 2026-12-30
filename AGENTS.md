---
description: Always-on rules for Photonest, a layered image editor in Java 21 and JavaFX 21.
---
# Photonest: project rules

Photonest is a desktop image editor (layers, brushes, selections, filters) written in Java 21 and JavaFX 21. It is an original product: never use Adobe names, logos or icons in the UI.

## Read before coding
- `docs/02-ARCHITECTURE.md`: packages, contracts, threading. This is the source of truth for design.
- `docs/03-FILE-PLAN.md`: which file does what, in which phase, and who owns it.
- `docs/04-ALGORITHMS.md`: exact formulas. Do not invent alternatives.
- `docs/06-PHASES.md` and `docs/08-PROGRESS.md`: what to do now.

## Commands (Windows, from the project root)
- Build and test: `.\mvnw.cmd -ntp verify`
- Run: `.\mvnw.cmd -ntp javafx:run`
- One test: `.\mvnw.cmd -ntp test "-Dtest=CompositorTest"`

Maven is not installed globally. Always use the wrapper.

## Hard rules
1. **Versions are fixed.** Java 21, JavaFX 21.x, AtlantaFX 2.x. AtlantaFX 3.x needs Java 25 and will break the build. Do not add or upgrade dependencies.
2. **No JavaFX in the core.** Packages `core`, `engine`, `history`, `selection`, `filter` and `io` must not import `javafx.*`. They must be testable without a window.
3. **One pixel format.** `PixelImage` holds straight (non-premultiplied) ARGB in `int[]`. Premultiply only inside algorithms that need it and at the final display step.
4. **The Document is changed only on the JavaFX Application Thread, and only through `History.execute(...)`.** Background tasks work on copies.
5. **Never block the UI thread** with file I/O or filters. Use `TaskRunner`.
6. **Every edit is undoable.** An edit without a tested undo is not finished.
7. **Write the image algorithms ourselves.** Do not use `javafx.scene.effect`, `ColorAdjust`, or an image library for filters, blending or selections.
8. **No unfinished code**: no `TODO`, empty handlers, dead buttons, swallowed exceptions, or fake results. If a feature is not ready, leave its button out.
9. **Never weaken, skip or delete a test to make the build pass.** Fix the code, or report the problem.
10. **Never claim something works without running it.** Paste the real command result in the report.

## Style
- Classes under about 400 lines, one responsibility each. Use records for parameters and value types.
- Document public contracts and any non-obvious maths. Do not comment the obvious.
- Hot loops: work on local `int[]` references, no allocation or boxing per pixel, clamp every channel to 0..255.
- Errors shown to the user are short and say what to do. Log the stack trace with `System.Logger`.

## Git
Small commits, in the form `feat(engine): add multiply blend mode`. Do not push, rewrite history, or delete branches holding unmerged work under any circumstances during the autonomous run.
