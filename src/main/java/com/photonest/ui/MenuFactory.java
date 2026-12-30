package com.photonest.ui;

import com.photonest.core.AdjustmentLayer;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Layer;
import com.photonest.core.RasterLayer;
import com.photonest.core.Selection;
import com.photonest.core.TextLayer;
import com.photonest.engine.AffineTransformer;
import com.photonest.filter.AdjustmentFilter;
import com.photonest.filter.FilterRegistry;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.tool.Tool;
import com.photonest.tool.ToolRegistry;
import com.photonest.ui.dialog.SelectionModifyDialog;
import com.photonest.ui.panel.LayersPanel;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyCombination;

/**
 * Builds and synchronizes the Phase 1 {@link MenuBar} containing only active, wired actions.
 */
public final class MenuFactory {

    private final EditorContext context;
    private final EditorActions actions;
    private final MenuBar menuBar = new MenuBar();

    private final Menu recentMenu = new Menu("Open Recent");
    private final MenuItem openAsLayerItem = new MenuItem("Open as Layer...");
    private final MenuItem closeTabItem = new MenuItem("Close Tab");
    private final MenuItem saveItem = new MenuItem("Save");
    private final MenuItem saveAsItem = new MenuItem("Save As...");
    private final MenuItem exportItem = new MenuItem("Export...");

    private final MenuItem undoItem = new MenuItem("Undo");
    private final MenuItem redoItem = new MenuItem("Redo");
    private final MenuItem cutItem = new MenuItem("Cut");
    private final MenuItem copyItem = new MenuItem("Copy");
    private final MenuItem pasteItem = new MenuItem("Paste");
    private final MenuItem clearItem = new MenuItem("Clear");
    private final MenuItem fillItem = new MenuItem("Fill...");
    private final MenuItem freeTransformItem = new MenuItem("Free Transform");

    private final MenuItem imageSizeItem = new MenuItem("Image Size...");
    private final MenuItem canvasSizeItem = new MenuItem("Canvas Size...");
    private final MenuItem cropItem = new MenuItem("Crop");
    private final MenuItem rotate90CwItem = new MenuItem("Rotate 90° CW");
    private final MenuItem rotate90CcwItem = new MenuItem("Rotate 90° CCW");
    private final MenuItem rotate180Item = new MenuItem("Rotate 180°");
    private final MenuItem flipHorizontalItem = new MenuItem("Flip Horizontal");
    private final MenuItem flipVerticalItem = new MenuItem("Flip Vertical");

    private final MenuItem newLayerItem = new MenuItem("New Layer");
    private final MenuItem newGroupItem = new MenuItem("New Group");
    private final Menu newAdjustmentLayerMenu = new Menu("New Adjustment Layer");
    private final MenuItem editAdjustmentItem = new MenuItem("Edit Adjustment...");
    private final MenuItem editTextItem = new MenuItem("Edit Text...");
    private final MenuItem layerStyleItem = new MenuItem("Layer Style...");
    private final MenuItem duplicateLayerItem = new MenuItem("Duplicate Layer");
    private final MenuItem deleteLayerItem = new MenuItem("Delete Layer");
    private final MenuItem renameLayerItem = new MenuItem("Rename Layer");
    private final MenuItem groupLayersItem = new MenuItem("Group Layers");
    private final MenuItem ungroupLayersItem = new MenuItem("Ungroup Layers");
    private final MenuItem clippingMaskItem = new MenuItem("Create Clipping Mask");
    private final MenuItem addMaskItem = new MenuItem("Add Layer Mask");
    private final MenuItem toggleMaskEnabledItem = new MenuItem("Disable Layer Mask");
    private final MenuItem applyMaskItem = new MenuItem("Apply Layer Mask");
    private final MenuItem deleteMaskItem = new MenuItem("Delete Layer Mask");
    private final MenuItem mergeDownItem = new MenuItem("Merge Down");
    private final MenuItem flattenImageItem = new MenuItem("Flatten Image");
    private final MenuItem toggleVisibilityItem = new MenuItem("Toggle Visibility");
    private final MenuItem toggleLockItem = new MenuItem("Toggle Lock");

    private final MenuItem selectAllItem = new MenuItem("All");
    private final MenuItem deselectItem = new MenuItem("Deselect");
    private final MenuItem invertSelectionItem = new MenuItem("Invert");
    private final MenuItem featherItem = new MenuItem("Feather...");
    private final MenuItem expandItem = new MenuItem("Expand...");
    private final MenuItem contractItem = new MenuItem("Contract...");

    private final MenuItem zoomInItem = new MenuItem("Zoom In");
    private final MenuItem zoomOutItem = new MenuItem("Zoom Out");
    private final MenuItem zoomFitItem = new MenuItem("Fit to Window");
    private final MenuItem zoomActualItem = new MenuItem("100% (Actual Size)");
    private final CheckMenuItem showRulersItem = new CheckMenuItem("Show Rulers");
    private final CheckMenuItem showGridItem = new CheckMenuItem("Show Grid");
    private final CheckMenuItem showGuidesItem = new CheckMenuItem("Show Guides");
    private final CheckMenuItem snapToGridItem = new CheckMenuItem("Snap to Grid");
    private final CheckMenuItem snapToGuidesItem = new CheckMenuItem("Snap to Guides");
    private final MenuItem addGuideItem = new MenuItem("Add Guide...");
    private final MenuItem clearGuidesItem = new MenuItem("Clear Guides");
    private final ToggleGroup toolMenuGroup = new ToggleGroup();
    private final Map<String, RadioMenuItem> toolMenuItems = new LinkedHashMap<>();
    private final List<MenuItem> filterMenuItems = new ArrayList<>();
    private final ToggleGroup themeGroup = new ToggleGroup();
    private final RadioMenuItem darkThemeItem = new RadioMenuItem("Dark Theme");
    private final RadioMenuItem lightThemeItem = new RadioMenuItem("Light Theme");

    private DocumentSession boundSession;
    private Document boundDocument;
    private boolean syncingChecks;
    private boolean disposed;

    private final ListChangeListener<Path> recentFilesListener = change -> rebuildRecentMenu();
    private final ChangeListener<DocumentSession> activeSessionListener =
            (obs, oldSession, newSession) -> bindSession(newSession);
    private final ChangeListener<Boolean> canUndoListener = (obs, oldVal, newVal) -> refreshState();
    private final ChangeListener<Boolean> canRedoListener = (obs, oldVal, newVal) -> refreshState();
    private final ChangeListener<String> undoLabelListener = (obs, oldVal, newVal) -> refreshState();
    private final ChangeListener<String> redoLabelListener = (obs, oldVal, newVal) -> refreshState();
    private final ChangeListener<Boolean> editingMaskListener = (obs, oldVal, newVal) -> refreshState();
    private final ChangeListener<Boolean> viewToggleListener = (obs, oldVal, newVal) -> refreshState();
    private final ChangeListener<Tool> activeToolListener = (obs, oldTool, newTool) -> refreshState();
    private final ChangeListener<Boolean> darkThemeListener = (obs, oldVal, newVal) -> refreshState();
    private final Document.Listener docListener = (dirty, kind) -> {
        if (kind != Document.ChangeKind.PIXELS) {
            refreshState();
        }
    };

    private MenuFactory(EditorContext context, EditorActions actions) {
        this.context = Objects.requireNonNull(context, "context");
        this.actions = Objects.requireNonNull(actions, "actions");

        menuBar.getStyleClass().add("main-menu-bar");
        menuBar.getMenus().addAll(
                buildFileMenu(),
                buildEditMenu(),
                buildImageMenu(),
                buildLayerMenu(),
                buildSelectMenu(),
                buildAdjustmentsMenu(),
                buildFilterMenu(),
                buildViewMenu(),
                buildHelpMenu());

        context.recentFiles().addListener(recentFilesListener);
        context.activeSessionProperty().addListener(activeSessionListener);
        context.activeToolProperty().addListener(activeToolListener);
        context.darkThemeProperty().addListener(darkThemeListener);

        rebuildRecentMenu();
        bindSession(context.activeSession());
        refreshState();
    }

    public static MenuFactory create(EditorContext context, EditorActions actions) {
        return new MenuFactory(context, actions);
    }

    public MenuBar menuBar() {
        return menuBar;
    }

    public void refreshState() {
        if (disposed) {
            return;
        }
        DocumentSession session = context.activeSession();
        boolean hasSession = session != null;
        Document doc = hasSession ? session.document() : null;
        Layer activeLayer = doc != null ? doc.activeLayer().orElse(null) : null;
        boolean hasLayer = activeLayer != null;
        boolean isRaster = activeLayer instanceof RasterLayer;
        boolean editingMask = hasSession && session.isEditingMask();
        boolean editableRaster = isRaster && activeLayer.visible() && !activeLayer.locked() && !editingMask;
        boolean hasMask = hasLayer && activeLayer.mask() != null;
        boolean locked = hasLayer && activeLayer.locked();
        Selection selection = doc != null ? doc.selection() : null;
        boolean hasSelectionObj = selection != null;
        boolean hasNonEmptySelection = selection != null && !selection.isEmpty();
        boolean selectionBlocksPixelOps = selection != null && selection.isEmpty();

        openAsLayerItem.setDisable(!hasSession);
        closeTabItem.setDisable(!hasSession);
        saveItem.setDisable(!hasSession);
        saveAsItem.setDisable(!hasSession);
        exportItem.setDisable(!hasSession);

        boolean canUndo = hasSession && session.canUndo();
        undoItem.setDisable(!canUndo);
        undoItem.setText(canUndo && !session.undoLabel().isBlank()
                ? "Undo " + session.undoLabel()
                : "Undo");

        boolean canRedo = hasSession && session.canRedo();
        redoItem.setDisable(!canRedo);
        redoItem.setText(canRedo && !session.redoLabel().isBlank()
                ? "Redo " + session.redoLabel()
                : "Redo");

        cutItem.setDisable(!hasSession || !editableRaster || selectionBlocksPixelOps);
        copyItem.setDisable(!hasSession || !isRaster || editingMask || selectionBlocksPixelOps);
        pasteItem.setDisable(!hasSession);
        clearItem.setDisable(!hasSession || !editableRaster || selectionBlocksPixelOps);
        fillItem.setDisable(!hasSession || !editableRaster || selectionBlocksPixelOps);
        freeTransformItem.setDisable(!hasSession || !editableRaster);

        imageSizeItem.setDisable(!hasSession);
        canvasSizeItem.setDisable(!hasSession);
        cropItem.setDisable(!hasSession);
        rotate90CwItem.setDisable(!hasSession);
        rotate90CcwItem.setDisable(!hasSession);
        rotate180Item.setDisable(!hasSession);
        flipHorizontalItem.setDisable(!hasSession);
        flipVerticalItem.setDisable(!hasSession);

        newLayerItem.setDisable(!hasSession);
        newGroupItem.setDisable(!hasSession);
        newAdjustmentLayerMenu.setDisable(!hasSession);
        editAdjustmentItem.setDisable(!(activeLayer instanceof AdjustmentLayer));
        editTextItem.setDisable(!(activeLayer instanceof TextLayer) || locked);
        layerStyleItem.setDisable(!(activeLayer instanceof RasterLayer || activeLayer instanceof TextLayer) || locked);
        duplicateLayerItem.setDisable(!hasLayer);
        deleteLayerItem.setDisable(!hasLayer || locked);
        renameLayerItem.setDisable(!hasLayer);
        groupLayersItem.setDisable(!hasLayer);
        boolean canUngroup = hasLayer
                && (activeLayer instanceof GroupLayer || doc.parentOf(activeLayer.id()).isPresent());
        ungroupLayersItem.setDisable(!canUngroup);
        clippingMaskItem.setDisable(!hasLayer || locked);
        clippingMaskItem.setText(hasLayer && activeLayer.clipped()
                ? "Release Clipping Mask"
                : "Create Clipping Mask");
        addMaskItem.setDisable(!hasLayer || hasMask || locked);
        toggleMaskEnabledItem.setDisable(!hasMask || locked);
        toggleMaskEnabledItem.setText(hasMask && !activeLayer.maskEnabled()
                ? "Enable Layer Mask"
                : "Disable Layer Mask");
        applyMaskItem.setDisable(!isRaster || !hasMask || locked);
        deleteMaskItem.setDisable(!hasMask || locked);
        mergeDownItem.setDisable(!hasSession || LayersPanel.mergeDownBlockingReason(doc) != null);
        flattenImageItem.setDisable(!hasSession || doc.layerCount() == 0);
        toggleVisibilityItem.setDisable(!hasLayer);
        toggleLockItem.setDisable(!hasLayer);
        if (hasLayer) {
            toggleVisibilityItem.setText(activeLayer.visible() ? "Hide Layer" : "Show Layer");
            toggleLockItem.setText(activeLayer.locked() ? "Unlock Layer" : "Lock Layer");
        } else {
            toggleVisibilityItem.setText("Toggle Visibility");
            toggleLockItem.setText("Toggle Lock");
        }

        selectAllItem.setDisable(!hasSession);
        deselectItem.setDisable(!hasSession || !hasSelectionObj);
        invertSelectionItem.setDisable(!hasSession || !hasSelectionObj);
        featherItem.setDisable(!hasSession || !hasNonEmptySelection);
        expandItem.setDisable(!hasSession || !hasNonEmptySelection);
        contractItem.setDisable(!hasSession || !hasNonEmptySelection);

        boolean canApplyFilter = hasSession && editableRaster && !selectionBlocksPixelOps;
        for (MenuItem filterItem : filterMenuItems) {
            filterItem.setDisable(!canApplyFilter);
        }

        zoomInItem.setDisable(!hasSession);
        zoomOutItem.setDisable(!hasSession);
        zoomFitItem.setDisable(!hasSession);
        zoomActualItem.setDisable(!hasSession);
        showRulersItem.setDisable(!hasSession);
        showGridItem.setDisable(!hasSession);
        showGuidesItem.setDisable(!hasSession);
        snapToGridItem.setDisable(!hasSession);
        snapToGuidesItem.setDisable(!hasSession);
        addGuideItem.setDisable(!hasSession);
        clearGuidesItem.setDisable(!hasSession || doc.guides().isEmpty());

        syncingChecks = true;
        try {
            Tool active = context.activeTool();
            RadioMenuItem targetItem = active != null ? toolMenuItems.get(active.id()) : null;
            if (targetItem != null) {
                targetItem.setSelected(true);
            } else {
                toolMenuGroup.selectToggle(null);
            }
            showRulersItem.setSelected(hasSession && session.isShowRulers());
            showGridItem.setSelected(hasSession && session.isShowGrid());
            showGuidesItem.setSelected(hasSession && session.isShowGuides());
            snapToGridItem.setSelected(hasSession && session.isSnapToGrid());
            snapToGuidesItem.setSelected(hasSession && session.isSnapToGuides());
            darkThemeItem.setSelected(context.isDarkTheme());
            lightThemeItem.setSelected(!context.isDarkTheme());
        } finally {
            syncingChecks = false;
        }
    }

    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        context.recentFiles().removeListener(recentFilesListener);
        context.activeSessionProperty().removeListener(activeSessionListener);
        context.activeToolProperty().removeListener(activeToolListener);
        context.darkThemeProperty().removeListener(darkThemeListener);
        unbindSession();
    }

    private Menu buildFileMenu() {
        MenuItem newItem = menuItem("New...", Shortcuts.NEW_DOCUMENT, actions::newDocument);
        MenuItem openItem = menuItem("Open...", Shortcuts.OPEN_IMAGE, actions::openImage);
        configureItem(openAsLayerItem, null, actions::openAsLayer);
        configureItem(closeTabItem, Shortcuts.CLOSE_TAB,
                () -> actions.requestCloseTab(context.activeSession()));
        configureItem(saveItem, Shortcuts.SAVE, actions::save);
        configureItem(saveAsItem, Shortcuts.SAVE_AS, actions::saveAs);
        configureItem(exportItem, Shortcuts.EXPORT, actions::exportImage);
        MenuItem exitItem = menuItem("Exit", null, actions::exitApplication);

        Menu fileMenu = new Menu("File");
        fileMenu.getItems().addAll(
                newItem,
                openItem,
                openAsLayerItem,
                recentMenu,
                new SeparatorMenuItem(),
                closeTabItem,
                new SeparatorMenuItem(),
                saveItem,
                saveAsItem,
                exportItem,
                new SeparatorMenuItem(),
                exitItem);
        return fileMenu;
    }

    private Menu buildEditMenu() {
        configureItem(undoItem, Shortcuts.UNDO, actions::undo);
        configureItem(redoItem, Shortcuts.REDO, actions::redo);
        configureItem(cutItem, Shortcuts.CUT, actions::cut);
        configureItem(copyItem, Shortcuts.COPY, actions::copy);
        configureItem(pasteItem, Shortcuts.PASTE, actions::paste);
        configureItem(clearItem, Shortcuts.CLEAR, actions::clearSelection);
        configureItem(fillItem, Shortcuts.FILL, actions::fillSelection);
        configureItem(freeTransformItem, Shortcuts.FREE_TRANSFORM, actions::freeTransform);

        Menu editMenu = new Menu("Edit");
        editMenu.setOnShowing(e -> refreshState());
        editMenu.getItems().addAll(
                undoItem,
                redoItem,
                new SeparatorMenuItem(),
                cutItem,
                copyItem,
                pasteItem,
                clearItem,
                fillItem,
                new SeparatorMenuItem(),
                freeTransformItem);
        return editMenu;
    }

    private Menu buildImageMenu() {
        configureItem(imageSizeItem, null, actions::imageSize);
        configureItem(canvasSizeItem, null, actions::canvasSize);
        configureItem(cropItem, null, actions::crop);
        configureItem(rotate90CwItem, null, () -> actions.transformDocumentOrtho(
                "Rotate 90° CW", AffineTransformer.OrthoTransform.ROTATE_90_CW));
        configureItem(rotate90CcwItem, null, () -> actions.transformDocumentOrtho(
                "Rotate 90° CCW", AffineTransformer.OrthoTransform.ROTATE_90_CCW));
        configureItem(rotate180Item, null, () -> actions.transformDocumentOrtho(
                "Rotate 180°", AffineTransformer.OrthoTransform.ROTATE_180));
        configureItem(flipHorizontalItem, null, () -> actions.transformDocumentOrtho(
                "Flip Horizontal", AffineTransformer.OrthoTransform.FLIP_HORIZONTAL));
        configureItem(flipVerticalItem, null, () -> actions.transformDocumentOrtho(
                "Flip Vertical", AffineTransformer.OrthoTransform.FLIP_VERTICAL));

        Menu imageMenu = new Menu("Image");
        imageMenu.setOnShowing(e -> refreshState());
        imageMenu.getItems().addAll(
                imageSizeItem,
                canvasSizeItem,
                cropItem,
                new SeparatorMenuItem(),
                rotate90CwItem,
                rotate90CcwItem,
                rotate180Item,
                flipHorizontalItem,
                flipVerticalItem);
        return imageMenu;
    }

    private Menu buildLayerMenu() {
        configureItem(newLayerItem, Shortcuts.NEW_LAYER, actions::newLayer);
        configureItem(newGroupItem, null, actions::newGroup);
        buildNewAdjustmentLayerSubmenu();
        configureItem(editAdjustmentItem, null, () -> {
            DocumentSession s = context.activeSession();
            if (s != null) {
                s.document().activeLayer()
                        .filter(AdjustmentLayer.class::isInstance)
                        .map(AdjustmentLayer.class::cast)
                        .ifPresent(actions::editAdjustmentLayer);
            }
        });
        configureItem(editTextItem, null, actions::editActiveTextLayer);
        configureItem(layerStyleItem, null, actions::editLayerStyle);
        configureItem(duplicateLayerItem, Shortcuts.DUPLICATE_LAYER, actions::duplicateLayer);
        configureItem(deleteLayerItem, null, actions::deleteLayer);
        configureItem(renameLayerItem, null, actions::renameLayer);
        configureItem(groupLayersItem, Shortcuts.GROUP_LAYERS, actions::groupLayers);
        configureItem(ungroupLayersItem, Shortcuts.UNGROUP_LAYERS, actions::ungroupLayers);
        configureItem(clippingMaskItem, Shortcuts.CLIPPING_MASK, actions::toggleClippingMask);
        configureItem(addMaskItem, null, actions::addLayerMask);
        configureItem(toggleMaskEnabledItem, null, actions::toggleMaskEnabled);
        configureItem(applyMaskItem, null, actions::applyLayerMask);
        configureItem(deleteMaskItem, null, actions::deleteLayerMask);
        configureItem(mergeDownItem, Shortcuts.MERGE_DOWN, actions::mergeDown);
        configureItem(flattenImageItem, null, actions::flattenImage);
        configureItem(toggleVisibilityItem, null, actions::toggleLayerVisibility);
        configureItem(toggleLockItem, null, actions::toggleLayerLock);

        Menu layerMenu = new Menu("Layer");
        layerMenu.setOnShowing(e -> refreshState());
        layerMenu.getItems().addAll(
                newLayerItem,
                newGroupItem,
                newAdjustmentLayerMenu,
                editAdjustmentItem,
                editTextItem,
                layerStyleItem,
                new SeparatorMenuItem(),
                duplicateLayerItem,
                deleteLayerItem,
                renameLayerItem,
                new SeparatorMenuItem(),
                groupLayersItem,
                ungroupLayersItem,
                clippingMaskItem,
                new SeparatorMenuItem(),
                addMaskItem,
                toggleMaskEnabledItem,
                applyMaskItem,
                deleteMaskItem,
                new SeparatorMenuItem(),
                mergeDownItem,
                flattenImageItem,
                new SeparatorMenuItem(),
                toggleVisibilityItem,
                toggleLockItem);
        return layerMenu;
    }

    private void buildNewAdjustmentLayerSubmenu() {
        newAdjustmentLayerMenu.getItems().clear();
        for (FilterRegistry.Entry<?> entry :
                context.filterRegistry().entries(FilterRegistry.Category.ADJUSTMENTS)) {
            if (entry.filter() instanceof AdjustmentFilter<?>) {
                String text = entry.uiKind() == FilterRegistry.UiKind.IMMEDIATE
                        ? entry.displayName()
                        : entry.displayName() + "...";
                MenuItem item = new MenuItem(text);
                item.setOnAction(e -> actions.createAdjustmentLayer(entry));
                newAdjustmentLayerMenu.getItems().add(item);
            }
        }
    }

    private Menu buildSelectMenu() {
        configureItem(selectAllItem, Shortcuts.SELECT_ALL, actions::selectAll);
        configureItem(deselectItem, Shortcuts.DESELECT, actions::deselect);
        configureItem(invertSelectionItem, Shortcuts.INVERT_SELECTION, actions::invertSelection);
        configureItem(featherItem, null, () -> actions.modifySelection(SelectionModifyDialog.Mode.FEATHER));
        configureItem(expandItem, null, () -> actions.modifySelection(SelectionModifyDialog.Mode.EXPAND));
        configureItem(contractItem, null, () -> actions.modifySelection(SelectionModifyDialog.Mode.CONTRACT));

        Menu selectMenu = new Menu("Select");
        selectMenu.setOnShowing(e -> refreshState());
        selectMenu.getItems().addAll(
                selectAllItem,
                deselectItem,
                invertSelectionItem,
                new SeparatorMenuItem(),
                featherItem,
                expandItem,
                contractItem);
        return selectMenu;
    }

    private Menu buildAdjustmentsMenu() {
        Menu adjustmentsMenu = new Menu("Adjustments");
        adjustmentsMenu.setOnShowing(e -> refreshState());
        for (FilterRegistry.Entry<?> entry :
                context.filterRegistry().entries(FilterRegistry.Category.ADJUSTMENTS)) {
            adjustmentsMenu.getItems().add(createFilterMenuItem(entry));
        }
        return adjustmentsMenu;
    }

    private Menu buildFilterMenu() {
        Menu filterMenu = new Menu("Filter");
        filterMenu.setOnShowing(e -> refreshState());

        List<FilterRegistry.Entry<?>> blurEntries =
                context.filterRegistry().entries(FilterRegistry.Category.BLUR);
        if (!blurEntries.isEmpty()) {
            Menu blurSubmenu = new Menu("Blur");
            for (FilterRegistry.Entry<?> entry : blurEntries) {
                blurSubmenu.getItems().add(createFilterMenuItem(entry));
            }
            filterMenu.getItems().add(blurSubmenu);
        }

        List<FilterRegistry.Entry<?>> effectEntries =
                context.filterRegistry().entries(FilterRegistry.Category.EFFECTS);
        if (!effectEntries.isEmpty()) {
            if (!filterMenu.getItems().isEmpty()) {
                filterMenu.getItems().add(new SeparatorMenuItem());
            }
            for (FilterRegistry.Entry<?> entry : effectEntries) {
                filterMenu.getItems().add(createFilterMenuItem(entry));
            }
        }
        return filterMenu;
    }

    private MenuItem createFilterMenuItem(FilterRegistry.Entry<?> entry) {
        String text = entry.uiKind() == FilterRegistry.UiKind.IMMEDIATE
                ? entry.displayName()
                : entry.displayName() + "...";
        MenuItem item = new MenuItem(text);
        KeyCombination accelerator = parseAcceleratorHint(entry.acceleratorHint());
        if (accelerator != null) {
            item.setAccelerator(accelerator);
        }
        item.setOnAction(e -> actions.applyFilter(entry));
        filterMenuItems.add(item);
        return item;
    }

    private static KeyCombination parseAcceleratorHint(String hint) {
        if (hint == null || hint.isBlank()) {
            return null;
        }
        String normalized = hint.trim().replace("Ctrl+", "Shortcut+");
        return switch (normalized.toUpperCase(Locale.ROOT)) {
            case "SHORTCUT+L" -> Shortcuts.LEVELS;
            case "SHORTCUT+M" -> Shortcuts.CURVES;
            case "SHORTCUT+U" -> Shortcuts.HUE_SATURATION;
            case "SHORTCUT+I" -> Shortcuts.INVERT_COLORS;
            default -> KeyCombination.valueOf(normalized);
        };
    }

    private Menu buildViewMenu() {
        configureItem(zoomInItem, Shortcuts.ZOOM_IN, actions::zoomIn);
        configureItem(zoomOutItem, Shortcuts.ZOOM_OUT, actions::zoomOut);
        configureItem(zoomFitItem, Shortcuts.ZOOM_FIT, actions::zoomFit);
        configureItem(zoomActualItem, Shortcuts.ZOOM_ACTUAL, actions::zoomActualSize);

        showRulersItem.setAccelerator(Shortcuts.TOGGLE_RULERS);
        showRulersItem.setOnAction(e -> {
            if (!syncingChecks) {
                actions.toggleRulers();
            }
        });
        showGridItem.setOnAction(e -> {
            if (!syncingChecks) {
                actions.toggleGrid();
            }
        });
        showGuidesItem.setOnAction(e -> {
            if (!syncingChecks) {
                actions.toggleGuides();
            }
        });
        snapToGridItem.setOnAction(e -> {
            if (!syncingChecks) {
                actions.toggleSnapToGrid();
            }
        });
        snapToGuidesItem.setOnAction(e -> {
            if (!syncingChecks) {
                actions.toggleSnapToGuides();
            }
        });
        configureItem(addGuideItem, null, actions::addGuide);
        configureItem(clearGuidesItem, null, actions::clearGuides);

        darkThemeItem.setToggleGroup(themeGroup);
        lightThemeItem.setToggleGroup(themeGroup);
        darkThemeItem.setOnAction(e -> {
            if (!syncingChecks) {
                actions.setDarkTheme(true);
            }
        });
        lightThemeItem.setOnAction(e -> {
            if (!syncingChecks) {
                actions.setDarkTheme(false);
            }
        });

        Menu viewMenu = new Menu("View");
        viewMenu.setOnShowing(e -> refreshState());
        viewMenu.getItems().addAll(
                zoomInItem,
                zoomOutItem,
                zoomFitItem,
                zoomActualItem,
                new SeparatorMenuItem(),
                showRulersItem,
                showGridItem,
                showGuidesItem,
                snapToGridItem,
                snapToGuidesItem,
                addGuideItem,
                clearGuidesItem,
                new SeparatorMenuItem());

        for (ToolRegistry.Entry entry : context.toolRegistry().entries()) {
            String label = entry.shortcutKey().isEmpty()
                    ? entry.displayName()
                    : entry.displayName() + " (" + entry.shortcutKey() + ")";
            RadioMenuItem item = new RadioMenuItem(label);
            item.setToggleGroup(toolMenuGroup);
            item.setOnAction(e -> {
                if (!syncingChecks) {
                    actions.selectTool(entry.tool());
                }
            });
            toolMenuItems.put(entry.tool().id(), item);
            viewMenu.getItems().add(item);
        }

        viewMenu.getItems().addAll(new SeparatorMenuItem(), darkThemeItem, lightThemeItem);
        return viewMenu;
    }

    private Menu buildHelpMenu() {
        MenuItem shortcutsItem = menuItem("Keyboard Shortcuts...", null, actions::showShortcuts);
        MenuItem aboutItem = menuItem("About Photonest", null, actions::showAbout);
        Menu helpMenu = new Menu("Help");
        helpMenu.getItems().addAll(shortcutsItem, new SeparatorMenuItem(), aboutItem);
        return helpMenu;
    }

    private void rebuildRecentMenu() {
        recentMenu.getItems().clear();
        if (context.recentFiles().isEmpty()) {
            MenuItem emptyItem = new MenuItem("(No recent files)");
            emptyItem.setDisable(true);
            recentMenu.getItems().add(emptyItem);
            return;
        }
        int index = 1;
        for (Path path : context.recentFiles()) {
            String fileName = path.getFileName() != null ? path.getFileName().toString() : path.toString();
            MenuItem item = new MenuItem(index + ". " + fileName);
            item.setOnAction(e -> actions.openFile(path));
            recentMenu.getItems().add(item);
            index++;
        }
    }

    private void bindSession(DocumentSession session) {
        unbindSession();
        boundSession = session;
        if (session != null) {
            boundDocument = session.document();
            boundDocument.addListener(docListener);
            session.canUndoProperty().addListener(canUndoListener);
            session.canRedoProperty().addListener(canRedoListener);
            session.undoLabelProperty().addListener(undoLabelListener);
            session.redoLabelProperty().addListener(redoLabelListener);
            session.editingMaskProperty().addListener(editingMaskListener);
            session.showRulersProperty().addListener(viewToggleListener);
            session.showGridProperty().addListener(viewToggleListener);
            session.showGuidesProperty().addListener(viewToggleListener);
            session.snapToGridProperty().addListener(viewToggleListener);
            session.snapToGuidesProperty().addListener(viewToggleListener);
        }
        refreshState();
    }

    private void unbindSession() {
        if (boundDocument != null) {
            boundDocument.removeListener(docListener);
            boundDocument = null;
        }
        if (boundSession != null) {
            boundSession.canUndoProperty().removeListener(canUndoListener);
            boundSession.canRedoProperty().removeListener(canRedoListener);
            boundSession.undoLabelProperty().removeListener(undoLabelListener);
            boundSession.redoLabelProperty().removeListener(redoLabelListener);
            boundSession.editingMaskProperty().removeListener(editingMaskListener);
            boundSession.showRulersProperty().removeListener(viewToggleListener);
            boundSession.showGridProperty().removeListener(viewToggleListener);
            boundSession.showGuidesProperty().removeListener(viewToggleListener);
            boundSession.snapToGridProperty().removeListener(viewToggleListener);
            boundSession.snapToGuidesProperty().removeListener(viewToggleListener);
            boundSession = null;
        }
    }

    private static MenuItem menuItem(String text, KeyCombination accelerator, Runnable action) {
        MenuItem item = new MenuItem(text);
        configureItem(item, accelerator, action);
        return item;
    }

    private static void configureItem(MenuItem item, KeyCombination accelerator, Runnable action) {
        if (accelerator != null) {
            item.setAccelerator(accelerator);
        }
        item.setOnAction(e -> action.run());
    }
}
