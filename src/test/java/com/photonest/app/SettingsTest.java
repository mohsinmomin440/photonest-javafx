package com.photonest.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.session.EditorContext;
import com.photonest.session.TaskRunner;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.prefs.Preferences;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SettingsTest {

    private Preferences tempNode;

    @AfterEach
    void cleanup() throws Exception {
        if (tempNode != null) {
            tempNode.removeNode();
        }
    }

    @Test
    void roundTripsThemeRecentFilesAndViewPreferences() {
        tempNode = Preferences.userRoot().node("photonest-test-" + UUID.randomUUID());
        Settings settings = new Settings(tempNode);
        TaskRunner runner1 = new TaskRunner(Runnable::run);
        EditorContext source = new EditorContext(runner1);
        source.setDarkTheme(false);
        source.setDefaultShowRulers(true);
        source.setDefaultShowGrid(true);
        source.setDefaultSnapToGrid(true);
        source.setDefaultSnapToGuides(false);
        source.addRecentFile(Path.of("first.pnest"));
        source.addRecentFile(Path.of("second.png"));

        settings.saveFrom(source);
        runner1.shutdown();

        TaskRunner runner2 = new TaskRunner(Runnable::run);
        EditorContext restored = new EditorContext(runner2);
        settings.loadInto(restored);
        runner2.shutdown();

        assertFalse(restored.isDarkTheme());
        assertTrue(restored.isDefaultShowRulers());
        assertTrue(restored.isDefaultShowGrid());
        assertTrue(restored.isDefaultSnapToGrid());
        assertFalse(restored.isDefaultSnapToGuides());
        assertEquals(
                List.of(
                        Path.of("second.png").toAbsolutePath().normalize(),
                        Path.of("first.pnest").toAbsolutePath().normalize()),
                restored.recentFiles());
    }
}
