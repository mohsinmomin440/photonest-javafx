---
name: add-filter
description: Steps for adding a filter or colour adjustment to Photonest so that it gets a menu entry, dialog, preview, undo and tests. Use when creating a class in the filter package. Don't use for mouse tools (use add-tool).
---
# Add a filter or adjustment

1. **Choose the type.** Output depends only on the pixel's own colour: `Adjustment` (can also be an adjustment layer). It needs neighbours or position: `Filter<P>`.
2. **Find the formula** in `docs/04-ALGORITHMS.md`, section 7 or 8. If it is missing, the lead adds it first.
3. **Parameters:** a record with valid ranges, checked in the constructor, and neutral defaults where they make sense.
4. **Implement:** never modify `src`; parallel rows; check the token; premultiply when averaging neighbours.
5. **Describe the controls** with `ParamSpec`. Mark pixel-based parameters so that the reduced preview scales them.
6. **Register:** the lead adds it to `FilterRegistry`. The menu and dialog then appear automatically.
7. **Test:** `FilterContractTest` covers it automatically. Add a test with hand-calculated values.
8. **Check in the app:** preview, cancel, apply, undo, and use with a feathered selection.
