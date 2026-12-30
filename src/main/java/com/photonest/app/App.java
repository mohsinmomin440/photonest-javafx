package com.photonest.app;

import atlantafx.base.theme.PrimerDark;
import atlantafx.base.theme.PrimerLight;
import com.photonest.session.EditorContext;
import com.photonest.ui.AppLogo;
import com.photonest.ui.MainWindow;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.URL;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Alert.AlertType;
import javafx.stage.Stage;

/**
 * JavaFX application bootstrap: applies theme, installs the uncaught exception handler,
 * and opens the primary window.
 */
public final class App extends Application {

    private static final Logger LOGGER = System.getLogger(App.class.getName());
    private static final double MIN_WIDTH = 1100.0;
    private static final double MIN_HEIGHT = 700.0;
    private static final String CSS_FOLDER = "/com/photonest/css/";

    private final AtomicBoolean errorDialogOpen = new AtomicBoolean(false);
    private final Settings settings = new Settings();
    private EditorContext editorContext;
    private MainWindow mainWindow;
    private Stage primaryStage;

    @Override
    public void start(Stage stage) {
        installExceptionHandler();
        this.primaryStage = stage;

        EditorContext context = new EditorContext();
        this.editorContext = context;
        settings.loadInto(context);

        MainWindow root = new MainWindow(context);
        this.mainWindow = root;
        Scene scene = new Scene(root, MIN_WIDTH, MIN_HEIGHT);
        applyTheme(scene, context.isDarkTheme());
        context.darkThemeProperty().addListener((obs, oldVal, isDark) -> applyTheme(scene, isDark));

        stage.setTitle("Photonest");
        stage.getIcons().addAll(AppLogo.windowIcons());
        stage.setMinWidth(MIN_WIDTH);
        stage.setMinHeight(MIN_HEIGHT);
        settings.applyWindowBounds(stage, MIN_WIDTH, MIN_HEIGHT);
        stage.setOnCloseRequest(event -> {
            if (!root.confirmCloseAllTabs()) {
                event.consume();
            } else {
                settings.saveWindowBounds(stage);
                settings.saveFrom(context);
            }
        });
        stage.setScene(scene);
        stage.show();
        root.checkRecoveryOnStartup();
    }

    @Override
    public void stop() {
        if (primaryStage != null) {
            settings.saveWindowBounds(primaryStage);
        }
        if (editorContext != null) {
            settings.saveFrom(editorContext);
        }
        if (mainWindow != null) {
            mainWindow.dispose();
        }
        if (editorContext != null) {
            editorContext.taskRunner().shutdown();
        }
    }

    /** Base AtlantaFX theme, then the Photonest palette, then the layout rules that use both. */
    public static void applyTheme(Scene scene, boolean dark) {
        String stylesheet = dark
                ? new PrimerDark().getUserAgentStylesheet()
                : new PrimerLight().getUserAgentStylesheet();
        Application.setUserAgentStylesheet(stylesheet);
        scene.getStylesheets().setAll(
                cssUrl(dark ? "theme-dark.css" : "theme-light.css"), cssUrl("app.css"));
    }

    private static String cssUrl(String fileName) {
        URL url = App.class.getResource(CSS_FOLDER + fileName);
        return Objects.requireNonNull(url, () -> "Missing stylesheet " + fileName).toExternalForm();
    }

    private void installExceptionHandler() {
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            LOGGER.log(Level.ERROR, "Uncaught exception on thread " + thread.getName(), throwable);
            showUncaughtErrorDialog();
        });
    }

    private void showUncaughtErrorDialog() {
        if (!errorDialogOpen.compareAndSet(false, true)) {
            return;
        }
        try {
            Platform.runLater(() -> {
                try {
                    Alert alert = new Alert(AlertType.ERROR);
                    alert.setTitle("Unexpected Error");
                    alert.setHeaderText("Something went wrong in Photonest.");
                    alert.setContentText(
                            "Please save your open work and restart the application if issues persist.");
                    alert.showAndWait();
                } finally {
                    errorDialogOpen.set(false);
                }
            });
        } catch (IllegalStateException ex) {
            LOGGER.log(Level.DEBUG, "Cannot display error dialog after toolkit shutdown", ex);
            errorDialogOpen.set(false);
        }
    }
}
