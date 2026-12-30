package com.photonest.ui;

import atlantafx.base.theme.PrimerDark;
import atlantafx.base.theme.PrimerLight;
import com.photonest.io.AutosaveService;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.tool.HandTool;
import com.photonest.tool.Tool;
import com.photonest.tool.ToolRegistry;
import com.photonest.ui.canvas.CanvasView;
import com.photonest.ui.panel.ColorPanel;
import com.photonest.ui.panel.HistogramPanel;
import com.photonest.ui.panel.HistoryPanel;
import com.photonest.ui.panel.LayersPanel;
import com.photonest.ui.panel.ToolBarPanel;
import com.photonest.ui.panel.ToolOptionsBar;
import java.io.File;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javafx.application.Application;
import javafx.beans.property.StringProperty;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.collections.ListChangeListener;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.MenuBar;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TabPane.TabClosingPolicy;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Primary Photonest workspace layout: top menu and {@link ToolOptionsBar}, left {@link ToolBarPanel},
 * center empty state or tabbed {@link CanvasView}s, resizable right column ({@link ColorPanel},
 * {@link LayersPanel}, {@link HistoryPanel}), and bottom {@link StatusBar}.
 */
public final class MainWindow extends BorderPane {

    private record TabEntry(Tab tab, CanvasView canvasView, Runnable disposeListeners) {}

    private static final double MIN_COLUMN_HEIGHT_FOR_HISTOGRAM = 640.0;

    private final EditorContext context;
    private final EditorActions.UiPrompter prompter;
    private final boolean manageThemeDirectly;
    private final HandTool handTool;
    private final ColorPanel colorPanel;
    private final HistogramPanel histogramPanel;
    private final LayersPanel layersPanel;
    private final HistoryPanel historyPanel;
    private final EditorActions actions;
    private final ToolOptionsBar toolOptionsBar;
    private final ToolBarPanel toolBarPanel;
    private final MenuFactory menuFactory;
    private final Shortcuts shortcuts;
    private final EmptyWorkspacePane emptyStateCard;
    private final StatusBar statusBar;
    private final AutosaveCoordinator autosaveCoordinator;

    private final StackPane centerSurround = new StackPane();
    private final TabPane tabPane = new TabPane();

    private final Map<DocumentSession, TabEntry> tabEntries = new LinkedHashMap<>();
    private boolean syncingTabSelection;
    private boolean disposed;

    private final ChangeListener<Boolean> darkThemeListener = (obs, oldVal, isDark) -> onDarkThemeChanged(isDark);
    private final ListChangeListener<DocumentSession> sessionsListener = this::onSessionsChanged;
    private final ChangeListener<DocumentSession> activeSessionListener =
            (obs, oldSession, newSession) -> onActiveSessionChanged(newSession);

    /** Primary workspace constructor bound to the shared {@link EditorContext}. */
    public MainWindow(EditorContext context) {
        this(context, null, null, false);
    }

    /** Constructor allowing injection of a custom {@link EditorActions.UiPrompter} for testing. */
    public MainWindow(EditorContext context, EditorActions.UiPrompter prompter) {
        this(context, prompter, null, false);
    }

    /** Constructor allowing injection of custom prompter and {@link AutosaveService} for testing. */
    public MainWindow(
            EditorContext context,
            EditorActions.UiPrompter prompter,
            AutosaveService autosaveService) {
        this(context, prompter, autosaveService, false);
    }

    /** Phase 0 compatibility constructor delegating to a fresh {@link EditorContext}. */
    public MainWindow(ObservableValue<String> statusMessage) {
        this(createContextForStatus(statusMessage), null, null, true);
    }

    private MainWindow(
            EditorContext context,
            EditorActions.UiPrompter prompter,
            AutosaveService autosaveService,
            boolean manageThemeDirectly) {
        this.context = Objects.requireNonNull(context, "context");
        this.prompter = Objects.requireNonNullElseGet(prompter, DefaultUiPrompter::new);
        this.manageThemeDirectly = manageThemeDirectly;
        this.handTool = resolveHandTool(context);
        if (context.activeTool() == null) {
            Tool fallback = context.toolRegistry().defaultTool();
            context.setActiveTool(fallback != null ? fallback : handTool);
        }

        getStyleClass().add("photonest-root");
        syncThemeStyleClass(context.isDarkTheme());

        this.colorPanel = new ColorPanel(context);
        this.histogramPanel = new HistogramPanel(context);
        this.layersPanel = new LayersPanel(context);
        this.historyPanel = new HistoryPanel(context);
        this.actions = new EditorActions(
                context,
                handTool,
                layersPanel,
                this::ownerWindow,
                this::canvasForSession,
                this::closeSessionNow,
                this::closeOwnerWindow,
                prompter);
        this.toolOptionsBar = new ToolOptionsBar(context, actions);
        this.toolBarPanel = new ToolBarPanel(
                context, actions, fg -> colorPanel.selectSlot(Boolean.TRUE.equals(fg)));
        this.menuFactory = MenuFactory.create(context, actions);
        this.shortcuts = Shortcuts.install(this, actions, this::activeCanvasView);
        this.emptyStateCard = new EmptyWorkspacePane(context, actions);
        this.statusBar = new StatusBar(context, actions);
        this.autosaveCoordinator = new AutosaveCoordinator(
                context, this::ownerWindow, prompter, autosaveService);
        this.actions.setAutosaveCoordinator(this.autosaveCoordinator);

        Runnable refreshUiState = () -> {
            menuFactory.refreshState();
            toolOptionsBar.refreshToolState();
        };
        Runnable cancelActiveCanvas = () -> {
            CanvasView active = activeCanvasView();
            if (active != null) {
                active.cancelActiveGesture();
            }
        };
        layersPanel.setBeforeLayerMutation(cancelActiveCanvas);
        layersPanel.setOnLayerStateChanged(refreshUiState);
        layersPanel.setOnEditAdjustment(actions::editAdjustmentLayer);
        layersPanel.setOnEditText(actions::editTextLayer);
        layersPanel.setOnEditLayerStyle(actions::editLayerStyle);
        actions.setOnActionCompleted(refreshUiState);
        historyPanel.setBeforeJump(cancelActiveCanvas);

        setTop(buildTopBar());
        setLeft(toolBarPanel);
        setCenter(buildCenterWorkspace());
        setBottom(statusBar);

        installDragAndDrop();

        context.sessions().addListener(sessionsListener);
        context.activeSessionProperty().addListener(activeSessionListener);
        context.darkThemeProperty().addListener(darkThemeListener);

        for (DocumentSession existing : context.sessions()) {
            addTabForSession(existing);
        }
        syncEmptyOrTabsVisibility();
        onActiveSessionChanged(context.activeSession());
    }

    public EditorContext context() {
        return context;
    }

    public EditorActions actions() {
        return actions;
    }

    public ToolBarPanel toolBarPanel() {
        return toolBarPanel;
    }

    public ToolOptionsBar toolOptionsBar() {
        return toolOptionsBar;
    }

    public ColorPanel colorPanel() {
        return colorPanel;
    }

    public HistogramPanel histogramPanel() {
        return histogramPanel;
    }

    public LayersPanel layersPanel() {
        return layersPanel;
    }

    public HistoryPanel historyPanel() {
        return historyPanel;
    }

    public MenuBar menuBar() {
        return menuFactory.menuBar();
    }

    public TabPane tabPane() {
        return tabPane;
    }

    public CanvasView activeCanvasView() {
        return canvasForSession(context.activeSession());
    }

    public AutosaveCoordinator autosaveCoordinator() {
        return autosaveCoordinator;
    }

    public void checkRecoveryOnStartup() {
        autosaveCoordinator.checkRecoveryOnStartup();
    }

    StatusBar statusBar() {
        return statusBar;
    }

    /**
     * Prompts for any dirty documents and closes tabs before window shutdown.
     *
     * @return {@code true} if closing may proceed immediately, {@code false} if cancelled or saving asynchronously
     */
    public boolean confirmCloseAllTabs() {
        return actions.confirmCloseAllTabs();
    }

    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        context.sessions().removeListener(sessionsListener);
        context.activeSessionProperty().removeListener(activeSessionListener);
        context.darkThemeProperty().removeListener(darkThemeListener);
        statusBar.dispose();
        emptyStateCard.dispose();
        for (TabEntry entry : List.copyOf(tabEntries.values())) {
            entry.disposeListeners().run();
            entry.canvasView().dispose();
        }
        tabEntries.clear();
        toolBarPanel.dispose();
        toolOptionsBar.dispose();
        colorPanel.dispose();
        histogramPanel.dispose();
        layersPanel.dispose();
        historyPanel.dispose();
        menuFactory.dispose();
        shortcuts.dispose();
        autosaveCoordinator.shutdown();
    }

    private Node buildTopBar() {
        return new VBox(menuFactory.menuBar(), toolOptionsBar);
    }

    private Node buildCenterWorkspace() {
        tabPane.getStyleClass().add("editor-tabs");
        tabPane.setTabClosingPolicy(TabClosingPolicy.ALL_TABS);
        tabPane.getSelectionModel().selectedItemProperty().addListener((obs, oldTab, newTab) -> {
            if (syncingTabSelection) {
                return;
            }
            DocumentSession selected = sessionForTab(newTab);
            if (selected != null && context.activeSession() != selected) {
                context.setActiveSession(selected);
            }
        });

        centerSurround.getStyleClass().add("canvas-surround");
        centerSurround.setMinSize(0, 0);
        centerSurround.getChildren().addAll(emptyStateCard, tabPane);
        StackPane.setAlignment(emptyStateCard, Pos.CENTER);

        layersPanel.setMinHeight(210.0);
        historyPanel.setMinHeight(90.0);
        SplitPane lowerRightSplit = new SplitPane(layersPanel, historyPanel);
        lowerRightSplit.setOrientation(Orientation.VERTICAL);
        lowerRightSplit.getStyleClass().add("right-column-split");
        lowerRightSplit.setDividerPositions(0.62);
        VBox.setVgrow(lowerRightSplit, Priority.ALWAYS);

        VBox rightColumn = new VBox(colorPanel, histogramPanel, lowerRightSplit);
        rightColumn.getStyleClass().add("right-column");
        rightColumn.setMinWidth(284.0);
        rightColumn.setPrefWidth(300.0);
        // In a short window the layer list matters more than the histogram.
        histogramPanel.visibleProperty().bind(
                rightColumn.heightProperty().greaterThanOrEqualTo(MIN_COLUMN_HEIGHT_FOR_HISTOGRAM));
        histogramPanel.managedProperty().bind(histogramPanel.visibleProperty());

        SplitPane splitPane = new SplitPane(centerSurround, rightColumn);
        splitPane.getStyleClass().add("workspace-split");
        splitPane.setDividerPositions(0.76);
        SplitPane.setResizableWithParent(rightColumn, false);
        return splitPane;
    }

    private void installDragAndDrop() {
        setOnDragOver(event -> {
            Dragboard db = event.getDragboard();
            if (db.hasFiles() && !db.hasContent(LayersPanel.LAYER_DRAG_FORMAT)) {
                event.acceptTransferModes(TransferMode.COPY);
                if (!centerSurround.getStyleClass().contains("drag-drop-active")) {
                    centerSurround.getStyleClass().add("drag-drop-active");
                }
            }
            event.consume();
        });

        setOnDragExited(event -> centerSurround.getStyleClass().remove("drag-drop-active"));

        setOnDragDropped(event -> {
            centerSurround.getStyleClass().remove("drag-drop-active");
            Dragboard db = event.getDragboard();
            boolean accepted = false;
            if (db.hasFiles() && !db.hasContent(LayersPanel.LAYER_DRAG_FORMAT)) {
                List<File> files = db.getFiles();
                accepted = !files.isEmpty();
                for (File file : files) {
                    if (file != null) {
                        actions.openFile(file.toPath());
                    }
                }
            }
            event.setDropCompleted(accepted);
            event.consume();
        });
    }

    private void onSessionsChanged(ListChangeListener.Change<? extends DocumentSession> change) {
        while (change.next()) {
            for (DocumentSession removed : change.getRemoved()) {
                removeTabForSession(removed);
            }
            for (DocumentSession added : change.getAddedSubList()) {
                addTabForSession(added);
            }
        }
        syncEmptyOrTabsVisibility();
    }

    private void addTabForSession(DocumentSession session) {
        if (tabEntries.containsKey(session)) {
            return;
        }
        CanvasView canvasView = new CanvasView(context, session);
        canvasView.setUiPrompter(prompter);
        canvasView.setCursorReporter((x, y) -> statusBar.updateCursorCoords(session, x, y));
        canvasView.setOnOverlayUpdated(toolOptionsBar::refreshToolState);

        Tab tab = new Tab();
        tab.setContent(canvasView);
        tab.setClosable(true);
        tab.setOnCloseRequest(event -> {
            event.consume();
            actions.requestCloseTab(session);
        });

        ChangeListener<String> titleListener = (obs, oldVal, newVal) -> updateTabTitle(tab, session);
        ChangeListener<Boolean> dirtyListener = (obs, oldVal, newVal) -> updateTabTitle(tab, session);
        ChangeListener<Path> pathListener = (obs, oldVal, newVal) -> updateTabTooltip(tab, session);

        session.titleProperty().addListener(titleListener);
        session.dirtyProperty().addListener(dirtyListener);
        session.filePathProperty().addListener(pathListener);

        updateTabTitle(tab, session);
        updateTabTooltip(tab, session);

        Runnable cleanup = () -> {
            session.titleProperty().removeListener(titleListener);
            session.dirtyProperty().removeListener(dirtyListener);
            session.filePathProperty().removeListener(pathListener);
            canvasView.setCursorReporter(null);
            canvasView.setOnOverlayUpdated(null);
        };

        tabEntries.put(session, new TabEntry(tab, canvasView, cleanup));
        tabPane.getTabs().add(tab);
        if (context.activeSession() == session) {
            selectTabForSession(session);
        }
    }

    private void removeTabForSession(DocumentSession session) {
        TabEntry entry = tabEntries.remove(session);
        if (entry == null) {
            return;
        }
        entry.disposeListeners().run();
        entry.canvasView().dispose();
        syncingTabSelection = true;
        try {
            tabPane.getTabs().remove(entry.tab());
        } finally {
            syncingTabSelection = false;
        }
    }

    private void closeSessionNow(DocumentSession session) {
        autosaveCoordinator.clearRecovery(session);
        context.closeSession(session);
        syncEmptyOrTabsVisibility();
    }

    private void onActiveSessionChanged(DocumentSession session) {
        selectTabForSession(session);
        statusBar.bindSession(session);
        menuFactory.refreshState();
        toolOptionsBar.refreshToolState();
    }

    private void selectTabForSession(DocumentSession session) {
        if (session == null) {
            return;
        }
        TabEntry entry = tabEntries.get(session);
        if (entry != null && tabPane.getSelectionModel().getSelectedItem() != entry.tab()) {
            syncingTabSelection = true;
            try {
                tabPane.getSelectionModel().select(entry.tab());
            } finally {
                syncingTabSelection = false;
            }
        }
    }

    private void syncEmptyOrTabsVisibility() {
        boolean empty = context.sessions().isEmpty();
        emptyStateCard.setVisible(empty);
        emptyStateCard.setManaged(empty);
        tabPane.setVisible(!empty);
        tabPane.setManaged(!empty);
    }

    private CanvasView canvasForSession(DocumentSession session) {
        if (session == null) {
            return null;
        }
        TabEntry entry = tabEntries.get(session);
        return entry != null ? entry.canvasView() : null;
    }

    private DocumentSession sessionForTab(Tab tab) {
        if (tab == null) {
            return null;
        }
        for (Map.Entry<DocumentSession, TabEntry> entry : tabEntries.entrySet()) {
            if (entry.getValue().tab() == tab) {
                return entry.getKey();
            }
        }
        return null;
    }

    private Window ownerWindow() {
        return getScene() != null ? getScene().getWindow() : null;
    }

    private void closeOwnerWindow() {
        Window owner = ownerWindow();
        if (owner != null) {
            owner.hide();
        }
    }

    private static HandTool resolveHandTool(EditorContext context) {
        return context.toolRegistry()
                .findById(HandTool.ID)
                .map(ToolRegistry.Entry::tool)
                .filter(HandTool.class::isInstance)
                .map(HandTool.class::cast)
                .orElseGet(HandTool::new);
    }

    private static void updateTabTitle(Tab tab, DocumentSession session) {
        String title = session.title();
        tab.setText(session.isDirty() ? title + " *" : title);
    }

    private static void updateTabTooltip(Tab tab, DocumentSession session) {
        Path path = session.filePath();
        tab.setTooltip(new Tooltip(path != null ? path.toString() : session.title()));
    }

    private void onDarkThemeChanged(Boolean isDark) {
        boolean dark = Boolean.TRUE.equals(isDark);
        syncThemeStyleClass(dark);
        if (manageThemeDirectly) {
            applyFallbackTheme(dark);
        }
    }

    private void syncThemeStyleClass(boolean dark) {
        getStyleClass().removeAll("theme-dark", "theme-light");
        getStyleClass().add(dark ? "theme-dark" : "theme-light");
    }

    private static void applyFallbackTheme(boolean dark) {
        String stylesheet = dark
                ? new PrimerDark().getUserAgentStylesheet()
                : new PrimerLight().getUserAgentStylesheet();
        Application.setUserAgentStylesheet(stylesheet);
    }

    private static EditorContext createContextForStatus(ObservableValue<String> statusMessage) {
        Objects.requireNonNull(statusMessage, "statusMessage");
        EditorContext fallback = new EditorContext();
        if (statusMessage instanceof StringProperty sp) {
            fallback.setStatusMessage(sp.get());
            fallback.statusMessageProperty().bindBidirectional(sp);
        } else {
            fallback.setStatusMessage(statusMessage.getValue());
            statusMessage.addListener((obs, oldVal, newVal) -> fallback.setStatusMessage(newVal));
        }
        return fallback;
    }
}
