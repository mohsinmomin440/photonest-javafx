# 05. UI specification

Theme: AtlantaFX `PrimerDark` (default) and `PrimerLight`. The canvas surround is neutral grey in both, so colours are judged correctly. One amber accent on neutral grey panels. Gradients (amber to orange, or grey for secondary) are used only on push buttons and the selected tool. Colours are defined only in `theme-dark.css` and `theme-light.css` (same names in both); layout and control styles go in `app.css`; no inline styles. The tool strip has two columns, and the histogram hides when the window is too short for it.

```
+--------------------------------------------------------------+
| File Edit Image Layer Select Filter View Help                |
+--------------------------------------------------------------+
| Tool options: size, hardness, opacity, flow ...              |
+----+--------------------------------------------+------------+
| T  | [photo.png *] [poster.pnest]               | Color      |
| o  |                                            | Histogram  |
| o  |               canvas                       +------------+
| l  |                                            | Layers     |
| s  |                                            +------------+
|    |                                            | History    |
+----+--------------------------------------------+------------+
| 100%   1920x1080   x: 210 y: 88   progress [cancel]          |
+--------------------------------------------------------------+
```
Minimum window 1100x700. The right column is resizable. With no document, show New, Open, recent files and a drop hint.

## Behaviour
- Layers panel shows the **top** layer first, while the model stores the bottom first. Convert the index in one place only.
- Slider drags create **one** undo step, on release.
- Disabled commands are grey, for example Undo with nothing to undo. No command may do nothing silently: painting on a locked or hidden layer shows a short message in the status bar.
- Filter dialogs: controls, Preview checkbox, Reset, Cancel, Apply. Cancel restores the exact original.
- Icon buttons have tooltips with the shortcut and an accessible name. Keyboard focus is visible.
- The brush cursor is a circle of the real size, visible on dark and light images.
- Single-key shortcuts do not fire while a text field has focus.

## Shortcuts
| Keys | Action | Keys | Action |
|---|---|---|---|
| Ctrl+N / O / S | New / Open / Save | V | Move |
| Ctrl+Shift+S | Save as | M | Marquee |
| Ctrl+Shift+E | Export | L | Lasso |
| Ctrl+Z / Ctrl+Shift+Z | Undo / Redo | W | Magic wand |
| Ctrl+X / C / V | Cut / Copy / Paste | C | Crop |
| Ctrl+A / D | Select all / none | I | Eyedropper |
| Ctrl+Shift+I | Invert selection | B / E | Brush / Eraser |
| Ctrl+J | Duplicate layer | G | Bucket or gradient |
| Ctrl+E | Merge down | S / J | Clone / Healing |
| Ctrl+T | Free transform | T / U | Text / Shape |
| Ctrl+L / M / U | Levels / Curves / Hue | H | Hand |
| Ctrl+I | Invert colours | [ and ] | Brush size |
| Ctrl+0 / 1 | Fit / 100% | X / D | Swap / default colours |
| Ctrl+plus / minus | Zoom | Delete | Clear selection |
