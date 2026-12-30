---
name: add-tool
description: Steps for adding an interactive mouse tool to Photonest with overlay, options, shortcut, undo and tests. Use when creating a class in the tool package. Don't use for filters or adjustments (use add-filter).
---
# Add a tool

1. **Write down the states** first, for example `IDLE -> DRAGGING -> IDLE`, or `IDLE -> EDITING -> commit/cancel`. Decide what each event does in each state.
2. **Implement `Tool`** without JavaFX. Return handles and outlines as `OverlayShape` data.
3. **Guard at press:** no document, no active layer, hidden, locked, or wrong layer type. Give a short reason.
4. **Undo:** live painting uses `history.pushApplied` once on release. Everything else uses `history.execute`.
5. **Cancel:** Escape and switching away restore the exact earlier state.
6. **Register:** the lead adds it to `ToolRegistry` with icon, tooltip and the shortcut from `docs/05-UI-SPEC.md`.
7. **Test:** send events and check pixels, history size, undo, cancel, a layer with an offset, and a selection.
8. **Check in the app** at 100%, zoomed in, and panned.
