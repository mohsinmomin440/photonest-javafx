# 01. Product requirements

**Goal:** a stable, good-looking image editor that proves skill in graphics algorithms, software design and concurrency. It is a BCA semester 6 and portfolio project.

**Users:** students and casual creators editing photos and simple graphics on Windows.

**Priorities:** P1 = must ship. P2 = should ship. P3 = only after every P1 and P2 is finished and stable.

## Limits
- 8-bit RGBA, sRGB. No CMYK, 16-bit or RAW.
- Maximum side 8192 px and maximum 40 megapixels. Larger files are refused with a clear message.
- Target: 1920x1080 with 10 layers feels smooth. 40 MP must work, but may be slower.

## Features

### Document and files
| ID | Feature | Pri | Accepted when |
|---|---|---|---|
| F01 | New document | P1 | Size, transparent/white/custom background; bad sizes are rejected |
| F02 | Open PNG, JPG, BMP, GIF (first frame) | P1 | Menu and drag-and-drop work; a corrupt file shows an error and the app continues |
| F03 | Export PNG and JPG | P1 | PNG keeps alpha; JPG is flattened on white, with a quality slider |
| F04 | Project file `.pnest` | P1 | Save, close, reopen: all layers, masks and properties are identical |
| F05 | Unsaved-change prompt | P1 | Save / Don't save / Cancel on closing a tab or the app |
| F06 | Autosave and crash recovery | P2 | After a forced kill, the next start offers recovery |
| F07 | Multiple tabs | P2 | Each tab has its own history, zoom and selection |
| F08 | PSD import (flattened) | P3 | Opens as one raster layer, and says so |

### View
| ID | Feature | Pri | Accepted when |
|---|---|---|---|
| V01 | Zoom 5% to 3200% | P1 | Ctrl+wheel zooms at the pointer; pixels are crisp from 200% |
| V02 | Pan | P1 | Space+drag, middle-drag and Hand tool |
| V03 | Transparency checkerboard | P1 | Visible under transparent pixels, never exported |
| V04 | Rulers, grid, guides, snapping | P2 | Each can be toggled |

### Layers
| ID | Feature | Pri | Accepted when |
|---|---|---|---|
| L01 | Add, delete, duplicate, rename, reorder | P1 | Drag reorder works; all undoable |
| L02 | Visibility, opacity, lock | P1 | A locked layer cannot be painted, moved or deleted |
| L03 | 12 blend modes | P1 | Results match `04-ALGORITHMS.md` section 2 |
| L04 | Merge down, flatten | P1 | The visible result does not change by more than 1 per channel |
| L05 | Layer masks | P2 | Paint black/white on the mask; enable, disable, apply, delete |
| L06 | Adjustment layers | P2 | Changing them never alters the pixels of other layers |
| L07 | Layer groups | P2 | Group opacity and visibility affect children |
| L08 | Clipping masks | P2 | Layer shows only where the layer below has alpha |
| L09 | Layer styles: shadow, stroke, glow | P3 | Re-editable |

### History
| ID | Feature | Pri | Accepted when |
|---|---|---|---|
| H01 | Undo and redo | P1 | At least 50 steps within the memory budget; undo restores exact pixels |
| H02 | History panel | P1 | Clicking a step jumps to it |

### Paint and retouch
| ID | Feature | Pri | Accepted when |
|---|---|---|---|
| T01 | Brush | P1 | Size, hardness, opacity, flow; no gaps in fast strokes; one stroke = one undo |
| T02 | Eraser | P1 | Same options as brush; reduces alpha |
| T03 | Eyedropper | P1 | Samples the composite; Alt works while painting |
| T04 | Paint bucket | P1 | Tolerance, contiguous on/off |
| T05 | Gradient | P2 | Linear and radial, foreground to background or transparent |
| T06 | Clone stamp | P2 | Alt+click sets the source; aligned option |
| T07 | Healing brush | P2 | Removes a small spot on skin or sky without a visible edge |
| T08 | Dodge, burn, smudge, blur brush | P2 | Strength option |

### Selection
| ID | Feature | Pri | Accepted when |
|---|---|---|---|
| S01 | Rectangle, ellipse | P1 | Shift constrains the shape; modes new/add/subtract/intersect |
| S02 | Lasso, polygon lasso | P1 | Closed automatically |
| S03 | Magic wand | P1 | Tolerance, contiguous, sample all layers |
| S04 | Select all, none, invert | P1 | |
| S05 | Feather, expand, contract | P2 | |
| S06 | Cut, copy, paste, delete, fill | P1 | Paste makes a new layer; also accepts system clipboard images |

Every paint tool, fill, filter and adjustment respects the selection, including soft edges.

### Transform
| ID | Feature | Pri | Accepted when |
|---|---|---|---|
| X01 | Move layer | P1 | Drag and arrow keys (Shift = 10 px) |
| X02 | Crop | P1 | Handles, ratio presets, Enter/Esc |
| X03 | Image size and canvas size | P1 | Aspect lock; canvas anchor |
| X04 | Rotate 90/180, flip | P1 | Four 90 degree turns restore exact pixels |
| X05 | Free transform | P2 | Scale and rotate with handles; quality is lost only once, on commit |
| X06 | Perspective, warp, liquify | P3 | |

### Adjustments (live preview, reset, cancel)
| ID | Feature | Pri |
|---|---|---|
| A01 | Brightness/contrast, exposure, hue/saturation, invert, grayscale | P1 |
| A02 | Levels with histogram | P1 |
| A03 | Curves (RGB and each channel) | P1 |
| A04 | Color balance, white balance, threshold, posterize, sepia | P2 |
| A05 | Live histogram panel | P1 |

### Filters (preview, progress, cancel)
| ID | Feature | Pri |
|---|---|---|
| E01 | Gaussian blur, sharpen (unsharp mask) | P1 |
| E02 | Motion blur, radial blur, add noise, median | P2 |
| E03 | Pixelate, vignette, edge detect, emboss | P2 |
| E04 | Oil paint | P3 |

### Text and shapes
| ID | Feature | Pri | Accepted when |
|---|---|---|---|
| G01 | Text layer | P1 | Font, size, colour, bold, italic, alignment; re-editable after saving |
| G02 | Rectangle, ellipse, line shapes | P1 | Fill and stroke; a new raster layer |
| G03 | Pen tool (Bezier path) | P3 | Path to stroke or selection |

### Application
| ID | Feature | Pri | Accepted when |
|---|---|---|---|
| U01 | Dark and light themes | P1 | Remembered |
| U02 | Shortcuts | P1 | All in `05-UI-SPEC.md` work |
| U03 | Recent files, window state | P2 | Remembered |
| U04 | Actions (record) and batch run | P3 | Same action on a folder, never overwriting originals |
| U05 | Plugin filters | P3 | JAR loaded through `ServiceLoader`, with a warning that plugins run with full access |
| U06 | AI background removal, on the PC | P3 | Produces a layer mask; the app works normally without the model |
| U07 | Windows installer or app image | P1 | Runs on a PC without Java |

## Not included
Prompt-based image generation, cloud sync, accounts, printing, WebP export. The first two need paid services; Java has no built-in WebP writer.

## Quality targets
Measured on the user's laptop, at 1920x1080:
- Brush: a 100 px brush keeps at least 30 fps with 10 layers.
- Full recomposite of 10 layers: under 150 ms.
- Gaussian blur, sigma 10: under 1 s.
- UI thread is never blocked over 200 ms by a filter, open or save.
- 0 uncaught exceptions during the manual test script.
