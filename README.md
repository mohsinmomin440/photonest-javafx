# Photonest

A layered image editor for the desktop, built with Java 21 and JavaFX 21. The compositing engine, 12 blend modes, tile-based stroke engine, selections, transforms, adjustments, filters, non-destructive masks/groups, text/shape rasterization, and `.pnest` project persistence are written from scratch.

**Download for Windows:** [Photonest 1.0.1](https://github.com/mohsinmomin440/photonest-javafx/releases/tag/v1.0.1). Extract the zip and run `Photonest.exe`; Java is not required.

**Status:** `v1.0.1` released. See [docs/08-PROGRESS.md](docs/08-PROGRESS.md) for verified test and performance results.

![Photonest Workspace](docs/screenshots/photonest-workspace.png)

## Key Features
- **Layers & Non-Destructive Editing:** Raster, Text (English & Gujarati Unicode, re-editable after `.pnest` reopen), Adjustment, and Group layers; 12 blend modes, opacity, visibility, lock, clipping chains, layer masks, and merge down / flatten.
- **Paint & Retouching:** Soft/hard Brush (`B`), Eraser (`E`), Paint Bucket (`G`), Gradient, Eyedropper (`I`), Clone Stamp (`S`), Spot Healing (`J`, Poisson Gauss-Seidel), Dodge/Burn/Blur (`O`), Smudge, Shape (`U`), Text (`T`).
- **Selections & Transforms:** Rectangle/Ellipse Marquee (`M`), Lasso (`L`), Polygon Lasso, Magic Wand (`W`), Feather/Expand/Contract, Marching Ants, Move (`V`), Crop (`C`), Image/Canvas Size, 90°/180°/Flip, Free Transform (`Ctrl+T`).
- **Adjustments & Filters:** Brightness/Contrast, Exposure, Hue/Saturation, Levels (`Ctrl+L`) with live histogram, Curves (`Ctrl+M`, Fritsch-Carlson spline), Color/White Balance, Threshold, Posterize, Sepia, Gaussian/Motion/Radial Blur, Unsharp Mask, Add Noise, Median, Pixelate, Vignette, Edge Detect, Emboss.
- **Workspace & Projects:** Multiple tabs with independent undo/redo histories, Rulers (`Ctrl+R`), Grid, Guides, Snapping, Dark (`PrimerDark`) & Light (`PrimerLight`) themes, `Preferences` persistence, `.pnest` project archives, PNG/JPG export, and crash autosave recovery.

## Run & Test

Requires JDK 21. Maven is downloaded automatically by the wrapper on first use.

```powershell
.\mvnw.cmd -ntp javafx:run
.\mvnw.cmd -ntp clean verify
```

## Packaging (`dist/`)

```powershell
.\mvnw.cmd -ntp -DskipTests package dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory=target/jpackage-input
Copy-Item target/photonest-0.1.0.jar target/jpackage-input/
jpackage --type app-image --name Photonest --app-version 1.0.1 --vendor Photonest --input target/jpackage-input --main-jar photonest-0.1.0.jar --main-class com.photonest.app.Launcher --dest dist
```

## Icons & Licences
All UI tool icons in `src/main/java/com/photonest/ui/Icons.java` are original SVG paths authored for Photonest under the project's own licence. UI theming uses AtlantaFX (`PrimerDark` / `PrimerLight`, MIT Licence) and JSON serialization uses Jackson (Apache 2.0 Licence).

## Documentation

| File | Content |
|---|---|
| [01-PRD](docs/01-PRD.md) | Features and acceptance criteria |
| [02-ARCHITECTURE](docs/02-ARCHITECTURE.md) | Design, contracts, threading |
| [03-FILE-PLAN](docs/03-FILE-PLAN.md) | Every source file, its job and its phase |
| [04-ALGORITHMS](docs/04-ALGORITHMS.md) | Formulas and logic |
| [05-UI-SPEC](docs/05-UI-SPEC.md) | Layout, shortcuts, behaviour |
| [06-PHASES](docs/06-PHASES.md) | Build order and phase checks |
| [07-TESTING](docs/07-TESTING.md) | Test strategy |
| [08-PROGRESS](docs/08-PROGRESS.md) | Live status and real benchmark results |
| [09-VERIFICATION](docs/09-VERIFICATION.md) | Independent final review checklist |
