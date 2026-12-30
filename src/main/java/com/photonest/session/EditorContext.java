package com.photonest.session;

import com.photonest.filter.FilterRegistry;
import com.photonest.tool.Tool;
import com.photonest.tool.ToolOptions;
import com.photonest.tool.ToolRegistry;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

/**
 * Observable application-wide editor state shared across the UI without holding JavaFX controls.
 */
public final class EditorContext {

    public static final int DEFAULT_FOREGROUND_ARGB = 0xFF000000;
    public static final int DEFAULT_BACKGROUND_ARGB = 0xFFFFFFFF;
    public static final int MAX_RECENT_FILES = 10;

    private final ObservableList<DocumentSession> sessions = FXCollections.observableArrayList();
    private final ObservableList<DocumentSession> readOnlySessions =
            FXCollections.unmodifiableObservableList(sessions);
    private final ObjectProperty<DocumentSession> activeSession = new SimpleObjectProperty<>();

    private final ObservableList<Path> recentFiles = FXCollections.observableArrayList();
    private final ObservableList<Path> readOnlyRecentFiles =
            FXCollections.unmodifiableObservableList(recentFiles);

    private final ObjectProperty<Tool> activeTool = new SimpleObjectProperty<>();
    private final ToolOptions toolOptions = new ToolOptions();
    private final ToolRegistry toolRegistry = ToolRegistry.createBase();
    private final FilterRegistry filterRegistry = FilterRegistry.createDefault();
    private final IntegerProperty foregroundArgb = new SimpleIntegerProperty(DEFAULT_FOREGROUND_ARGB);
    private final IntegerProperty backgroundArgb = new SimpleIntegerProperty(DEFAULT_BACKGROUND_ARGB);
    private final BooleanProperty darkTheme = new SimpleBooleanProperty(true);
    private final BooleanProperty defaultShowRulers = new SimpleBooleanProperty(false);
    private final BooleanProperty defaultShowGrid = new SimpleBooleanProperty(false);
    private final BooleanProperty defaultSnapToGrid = new SimpleBooleanProperty(false);
    private final BooleanProperty defaultSnapToGuides = new SimpleBooleanProperty(true);
    private final StringProperty statusMessage = new SimpleStringProperty("");
    private final AtomicInteger untitledCounter = new AtomicInteger(1);

    private final TaskRunner taskRunner;

    public EditorContext() {
        this(new TaskRunner());
    }

    public EditorContext(TaskRunner taskRunner) {
        this.taskRunner = Objects.requireNonNull(taskRunner, "taskRunner");
        this.activeTool.set(toolRegistry.defaultTool());
    }

    public ObservableList<DocumentSession> sessions() {
        return readOnlySessions;
    }

    public ObjectProperty<DocumentSession> activeSessionProperty() {
        return activeSession;
    }

    public DocumentSession activeSession() {
        return activeSession.get();
    }

    public void setActiveSession(DocumentSession session) {
        if (session != null && !sessions.contains(session)) {
            sessions.add(session);
        }
        activeSession.set(session);
    }

    public void addAndActivateSession(DocumentSession session) {
        Objects.requireNonNull(session, "session");
        if (!sessions.contains(session)) {
            sessions.add(session);
        }
        activeSession.set(session);
    }

    public void closeSession(DocumentSession session) {
        if (session == null) {
            return;
        }
        int idx = sessions.indexOf(session);
        if (idx < 0) {
            return;
        }
        boolean wasActive = activeSession.get() == session;
        sessions.remove(idx);
        session.dispose();
        if (wasActive) {
            if (sessions.isEmpty()) {
                activeSession.set(null);
            } else {
                int nextIdx = Math.min(idx, sessions.size() - 1);
                activeSession.set(sessions.get(nextIdx));
            }
        }
    }

    public String nextUntitledName() {
        return "Untitled-" + untitledCounter.getAndIncrement();
    }

    public ObservableList<Path> recentFiles() {
        return readOnlyRecentFiles;
    }

    public void addRecentFile(Path path) {
        if (path == null) {
            return;
        }
        Path normalized = path.toAbsolutePath().normalize();
        recentFiles.remove(normalized);
        recentFiles.add(0, normalized);
        while (recentFiles.size() > MAX_RECENT_FILES) {
            recentFiles.remove(recentFiles.size() - 1);
        }
    }

    public void setRecentFiles(java.util.List<Path> paths) {
        recentFiles.clear();
        if (paths == null) {
            return;
        }
        for (Path p : paths) {
            if (p != null && recentFiles.size() < MAX_RECENT_FILES) {
                Path normalized = p.toAbsolutePath().normalize();
                if (!recentFiles.contains(normalized)) {
                    recentFiles.add(normalized);
                }
            }
        }
    }

    public TaskRunner taskRunner() {
        return taskRunner;
    }

    public ObjectProperty<Tool> activeToolProperty() {
        return activeTool;
    }

    public Tool activeTool() {
        return activeTool.get();
    }

    public void setActiveTool(Tool tool) {
        activeTool.set(tool);
    }

    public ToolOptions toolOptions() {
        return toolOptions;
    }

    public ToolRegistry toolRegistry() {
        return toolRegistry;
    }

    public FilterRegistry filterRegistry() {
        return filterRegistry;
    }

    public IntegerProperty foregroundArgbProperty() {
        return foregroundArgb;
    }

    public int foregroundArgb() {
        return foregroundArgb.get();
    }

    public void setForegroundArgb(int argb) {
        foregroundArgb.set(argb);
    }

    public IntegerProperty backgroundArgbProperty() {
        return backgroundArgb;
    }

    public int backgroundArgb() {
        return backgroundArgb.get();
    }

    public void setBackgroundArgb(int argb) {
        backgroundArgb.set(argb);
    }

    public void swapColors() {
        int fg = foregroundArgb.get();
        foregroundArgb.set(backgroundArgb.get());
        backgroundArgb.set(fg);
    }

    public void resetColors() {
        foregroundArgb.set(DEFAULT_FOREGROUND_ARGB);
        backgroundArgb.set(DEFAULT_BACKGROUND_ARGB);
    }

    public BooleanProperty darkThemeProperty() {
        return darkTheme;
    }

    public boolean isDarkTheme() {
        return darkTheme.get();
    }

    public void setDarkTheme(boolean dark) {
        darkTheme.set(dark);
    }

    public BooleanProperty defaultShowRulersProperty() {
        return defaultShowRulers;
    }

    public boolean isDefaultShowRulers() {
        return defaultShowRulers.get();
    }

    public void setDefaultShowRulers(boolean value) {
        defaultShowRulers.set(value);
    }

    public BooleanProperty defaultShowGridProperty() {
        return defaultShowGrid;
    }

    public boolean isDefaultShowGrid() {
        return defaultShowGrid.get();
    }

    public void setDefaultShowGrid(boolean value) {
        defaultShowGrid.set(value);
    }

    public BooleanProperty defaultSnapToGridProperty() {
        return defaultSnapToGrid;
    }

    public boolean isDefaultSnapToGrid() {
        return defaultSnapToGrid.get();
    }

    public void setDefaultSnapToGrid(boolean value) {
        defaultSnapToGrid.set(value);
    }

    public BooleanProperty defaultSnapToGuidesProperty() {
        return defaultSnapToGuides;
    }

    public boolean isDefaultSnapToGuides() {
        return defaultSnapToGuides.get();
    }

    public void setDefaultSnapToGuides(boolean value) {
        defaultSnapToGuides.set(value);
    }

    public void clearRecentFiles() {
        recentFiles.clear();
    }

    public StringProperty statusMessageProperty() {
        return statusMessage;
    }

    public String statusMessage() {
        return statusMessage.get();
    }

    public void setStatusMessage(String message) {
        statusMessage.set(message == null ? "" : message);
    }
}
