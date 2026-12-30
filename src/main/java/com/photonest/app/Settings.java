package com.photonest.app;

import com.photonest.session.EditorContext;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.prefs.Preferences;
import javafx.geometry.Rectangle2D;
import javafx.stage.Screen;
import javafx.stage.Stage;

/**
 * Persists user preferences (theme, recent files, window bounds, default canvas guides/grid
 * settings) via {@link Preferences}.
 */
public final class Settings {

    private static final Logger LOGGER = System.getLogger(Settings.class.getName());
    private static final String KEY_DARK_THEME = "ui.darkTheme";
    private static final String KEY_WINDOW_X = "window.x";
    private static final String KEY_WINDOW_Y = "window.y";
    private static final String KEY_WINDOW_W = "window.width";
    private static final String KEY_WINDOW_H = "window.height";
    private static final String KEY_WINDOW_MAXIMIZED = "window.maximized";
    private static final String KEY_RECENT_COUNT = "recent.count";
    private static final String KEY_RECENT_PREFIX = "recent.item.";
    private static final String KEY_DEFAULT_RULERS = "view.rulers";
    private static final String KEY_DEFAULT_GRID = "view.grid";
    private static final String KEY_DEFAULT_SNAP_GRID = "view.snapGrid";
    private static final String KEY_DEFAULT_SNAP_GUIDES = "view.snapGuides";

    private final Preferences prefs;

    public Settings() {
        this(Preferences.userNodeForPackage(App.class));
    }

    public Settings(Preferences prefs) {
        this.prefs = Objects.requireNonNull(prefs, "prefs");
    }

    public void loadInto(EditorContext context) {
        Objects.requireNonNull(context, "context");
        context.setDarkTheme(prefs.getBoolean(KEY_DARK_THEME, true));
        context.setDefaultShowRulers(prefs.getBoolean(KEY_DEFAULT_RULERS, false));
        context.setDefaultShowGrid(prefs.getBoolean(KEY_DEFAULT_GRID, false));
        context.setDefaultSnapToGrid(prefs.getBoolean(KEY_DEFAULT_SNAP_GRID, false));
        context.setDefaultSnapToGuides(prefs.getBoolean(KEY_DEFAULT_SNAP_GUIDES, true));

        int count = Math.clamp(prefs.getInt(KEY_RECENT_COUNT, 0), 0, EditorContext.MAX_RECENT_FILES);
        List<Path> loaded = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String raw = prefs.get(KEY_RECENT_PREFIX + i, "");
            if (raw != null && !raw.isBlank()) {
                try {
                    loaded.add(Path.of(raw));
                } catch (IllegalArgumentException ex) {
                    LOGGER.log(Level.DEBUG, "Ignoring invalid recent path preference: " + raw, ex);
                }
            }
        }
        Collections.reverse(loaded);
        for (Path path : loaded) {
            context.addRecentFile(path);
        }
    }

    public void saveFrom(EditorContext context) {
        Objects.requireNonNull(context, "context");
        prefs.putBoolean(KEY_DARK_THEME, context.isDarkTheme());
        prefs.putBoolean(KEY_DEFAULT_RULERS, context.isDefaultShowRulers());
        prefs.putBoolean(KEY_DEFAULT_GRID, context.isDefaultShowGrid());
        prefs.putBoolean(KEY_DEFAULT_SNAP_GRID, context.isDefaultSnapToGrid());
        prefs.putBoolean(KEY_DEFAULT_SNAP_GUIDES, context.isDefaultSnapToGuides());

        int oldCount = prefs.getInt(KEY_RECENT_COUNT, 0);
        for (int i = 0; i < oldCount; i++) {
            prefs.remove(KEY_RECENT_PREFIX + i);
        }
        List<Path> recent = context.recentFiles();
        int count = Math.min(recent.size(), EditorContext.MAX_RECENT_FILES);
        prefs.putInt(KEY_RECENT_COUNT, count);
        for (int i = 0; i < count; i++) {
            prefs.put(KEY_RECENT_PREFIX + i, recent.get(i).toString());
        }
    }

    public void applyWindowBounds(Stage stage, double minWidth, double minHeight) {
        Objects.requireNonNull(stage, "stage");
        double width = prefs.getDouble(KEY_WINDOW_W, Double.NaN);
        double height = prefs.getDouble(KEY_WINDOW_H, Double.NaN);
        double x = prefs.getDouble(KEY_WINDOW_X, Double.NaN);
        double y = prefs.getDouble(KEY_WINDOW_Y, Double.NaN);
        boolean maximized = prefs.getBoolean(KEY_WINDOW_MAXIMIZED, false);

        if (Double.isFinite(width) && width >= minWidth) {
            stage.setWidth(width);
        }
        if (Double.isFinite(height) && height >= minHeight) {
            stage.setHeight(height);
        }
        if (Double.isFinite(x) && Double.isFinite(y) && isWithinAnyScreen(x, y)) {
            stage.setX(x);
            stage.setY(y);
        }
        stage.setMaximized(maximized);
    }

    public void saveWindowBounds(Stage stage) {
        Objects.requireNonNull(stage, "stage");
        boolean maximized = stage.isMaximized();
        prefs.putBoolean(KEY_WINDOW_MAXIMIZED, maximized);
        if (!maximized) {
            if (Double.isFinite(stage.getX())) {
                prefs.putDouble(KEY_WINDOW_X, stage.getX());
            }
            if (Double.isFinite(stage.getY())) {
                prefs.putDouble(KEY_WINDOW_Y, stage.getY());
            }
            if (Double.isFinite(stage.getWidth()) && stage.getWidth() > 0) {
                prefs.putDouble(KEY_WINDOW_W, stage.getWidth());
            }
            if (Double.isFinite(stage.getHeight()) && stage.getHeight() > 0) {
                prefs.putDouble(KEY_WINDOW_H, stage.getHeight());
            }
        }
    }

    private static boolean isWithinAnyScreen(double x, double y) {
        for (Screen screen : Screen.getScreens()) {
            Rectangle2D bounds = screen.getVisualBounds();
            if (bounds.contains(x + 40, y + 40)) {
                return true;
            }
        }
        return false;
    }
}
