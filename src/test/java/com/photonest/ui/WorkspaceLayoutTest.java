package com.photonest.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.app.App;
import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ListView;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Checks that the styled workspace fits the window and that both palettes are complete. */
class WorkspaceLayoutTest {

    /** Content area of the 1100 x 700 minimum window, less the title bar and borders. */
    private static final double MIN_CONTENT_WIDTH = 1084.0;
    private static final double MIN_CONTENT_HEIGHT = 660.0;

    @BeforeAll
    static void startToolkit() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        try {
            Platform.startup(latch::countDown);
        } catch (IllegalStateException alreadyStarted) {
            latch.countDown();
        }
        assertTrue(latch.await(10, TimeUnit.SECONDS), "JavaFX toolkit failed to start");
        Platform.setImplicitExit(false);
    }

    @Test
    void everythingFitsAtMinimumWindowSizeInBothThemes() throws Exception {
        for (boolean dark : new boolean[] {true, false}) {
            onFx(() -> {
                EditorContext context = new EditorContext();
                context.setDarkTheme(dark);
                MainWindow window = new MainWindow(context);
                try {
                    Document doc = new Document(200, 100);
                    doc.addLayer(0, new RasterLayer("Background", new PixelImage(200, 100)));
                    context.addAndActivateSession(new DocumentSession(doc, "Test"));
                    Scene scene = new Scene(window, MIN_CONTENT_WIDTH, MIN_CONTENT_HEIGHT);
                    App.applyTheme(scene, dark);
                    window.applyCss();
                    window.layout();

                    window.toolBarPanel().toolButtons().forEach((id, button) -> assertInside(button, id));
                    assertInside(window.toolBarPanel().foregroundButton(), "foreground swatch");
                    assertInside(window.toolBarPanel().resetButton(), "reset colours");
                    assertInside(window.statusBar(), "status bar");
                    assertInside(window.colorPanel(), "colour panel");
                    assertInside(window.layersPanel(), "layers panel");
                    assertInside(window.historyPanel(), "history panel");
                    assertTrue(
                            window.layersPanel().layerListView().getHeight() >= 60.0,
                            "Layer list must stay usable, height was "
                                    + window.layersPanel().layerListView().getHeight());
                } finally {
                    window.dispose();
                    context.taskRunner().shutdown();
                }
            });
        }
    }

    @Test
    void newDocumentShowsInitialHistoryStep() throws Exception {
        onFx(() -> {
            EditorContext context = new EditorContext();
            MainWindow window = new MainWindow(context);
            try {
                context.addAndActivateSession(new DocumentSession(new Document(20, 20), "Test"));
                new Scene(window, MIN_CONTENT_WIDTH, MIN_CONTENT_HEIGHT);
                window.applyCss();
                ListView<?> steps = (ListView<?>) window.historyPanel().lookup(".history-list");
                assertEquals(1, steps.getItems().size());
            } finally {
                window.dispose();
                context.taskRunner().shutdown();
            }
        });
    }

    @Test
    void bothPalettesDefineTheSameColours() throws IOException {
        Set<String> dark = definedNames("theme-dark.css");
        assertFalse(dark.isEmpty());
        assertEquals(dark, definedNames("theme-light.css"));
    }

    private static Set<String> definedNames(String fileName) throws IOException {
        try (InputStream in = App.class.getResourceAsStream("/com/photonest/css/" + fileName)) {
            String css = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Matcher matcher = Pattern.compile("(?m)^\\s+(-(?:color|photonest)-[a-z0-9-]+):").matcher(css);
            Set<String> names = new TreeSet<>();
            while (matcher.find()) {
                names.add(matcher.group(1));
            }
            return names;
        }
    }

    private static void assertInside(Node node, String name) {
        Bounds b = node.localToScene(node.getBoundsInLocal());
        assertTrue(
                b.getMinX() >= -1 && b.getMinY() >= -1
                        && b.getMaxX() <= MIN_CONTENT_WIDTH + 1 && b.getMaxY() <= MIN_CONTENT_HEIGHT + 1
                        && b.getHeight() > 0,
                () -> name + " is outside the window: " + b);
    }

    private static void onFx(Runnable action) throws Exception {
        FutureTask<Void> task = new FutureTask<>(action, null);
        Platform.runLater(task);
        task.get(20, TimeUnit.SECONDS);
    }
}
