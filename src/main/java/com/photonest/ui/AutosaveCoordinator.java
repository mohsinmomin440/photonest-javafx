package com.photonest.ui;

import com.photonest.core.CancelToken;
import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.engine.Compositor;
import com.photonest.engine.Resampler;
import com.photonest.history.Edit;
import com.photonest.history.History;
import com.photonest.io.AutosaveService;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Coordinates periodic 2-minute background autosave snapshots and startup crash recovery
 * using {@link AutosaveService}.
 */
public final class AutosaveCoordinator {

    private static final Logger LOGGER = System.getLogger(AutosaveCoordinator.class.getName());
    private static final double AUTOSAVE_INTERVAL_MS = 120_000.0;
    private static final int PREVIEW_MAX_SIDE = 256;

    private final EditorContext context;
    private final Supplier<Window> ownerSupplier;
    private final EditorActions.UiPrompter prompter;
    private final AutosaveService autosaveService;
    private final Map<DocumentSession, UUID> sessionIds = new IdentityHashMap<>();
    private final Timeline timer;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "photonest-autosave");
        t.setDaemon(true);
        return t;
    });

    private boolean disposed;

    public AutosaveCoordinator(
            EditorContext context,
            Supplier<Window> ownerSupplier,
            EditorActions.UiPrompter prompter,
            AutosaveService autosaveService) {
        this.context = Objects.requireNonNull(context, "context");
        this.ownerSupplier = Objects.requireNonNull(ownerSupplier, "ownerSupplier");
        this.prompter = Objects.requireNonNullElseGet(prompter, DefaultUiPrompter::new);
        this.autosaveService = autosaveService != null ? autosaveService : new AutosaveService();
        this.timer = new Timeline(new KeyFrame(Duration.millis(AUTOSAVE_INTERVAL_MS), e -> autosaveDirtySessionsNow()));
        this.timer.setCycleCount(Animation.INDEFINITE);
        this.timer.play();
    }

    public AutosaveService autosaveService() {
        return autosaveService;
    }

    /**
     * Snapshots all dirty open sessions on the FX thread and writes recovery files asynchronously.
     *
     * @return future that completes when queued autosave writes finish
     */
    public CompletableFuture<Void> autosaveDirtySessionsNow() {
        if (disposed) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> last = CompletableFuture.completedFuture(null);
        for (DocumentSession session : List.copyOf(context.sessions())) {
            if (!session.isDirty()) {
                continue;
            }
            UUID id = sessionIds.computeIfAbsent(session, s -> UUID.randomUUID());
            Document snapshot = session.document().snapshot();
            String title = session.title();
            Path origPath = session.filePath();
            last = CompletableFuture.runAsync(() -> {
                try {
                    PixelImage preview = buildPreview(snapshot);
                    autosaveService.saveRecovery(id, title, origPath, snapshot, preview, CancelToken.none());
                } catch (Throwable ex) {
                    LOGGER.log(Level.WARNING, "Autosave failed for " + title, ex);
                }
            }, executor);
        }
        return last;
    }

    public void clearRecovery(DocumentSession session) {
        if (session == null) {
            return;
        }
        UUID id = sessionIds.remove(session);
        if (id == null || disposed) {
            return;
        }
        executor.execute(() -> {
            try {
                autosaveService.removeRecovery(id);
            } catch (Throwable ex) {
                LOGGER.log(Level.WARNING, "Failed to remove recovery entry " + id, ex);
            }
        });
    }

    public void checkRecoveryOnStartup() {
        if (disposed) {
            return;
        }
        List<AutosaveService.RecoveryEntry> entries = autosaveService.listRecoverable();
        if (entries.isEmpty()) {
            return;
        }
        boolean recover = prompter.promptRecovery(ownerSupplier.get(), entries);
        if (!recover) {
            executor.execute(() -> {
                for (AutosaveService.RecoveryEntry entry : entries) {
                    try {
                        autosaveService.removeRecovery(entry.sessionId());
                    } catch (Throwable ex) {
                        LOGGER.log(Level.WARNING, "Failed to discard recovery entry " + entry.sessionId(), ex);
                    }
                }
            });
            return;
        }

        for (AutosaveService.RecoveryEntry entry : entries) {
            context.taskRunner().run(
                    "Recovering " + entry.title(),
                    (token, progress) -> {
                        progress.update(-1.0, "Recovering " + entry.title() + "...");
                        return autosaveService.readRecovery(entry, context.filterRegistry(), token);
                    },
                    doc -> {
                        History history = new History(doc);
                        history.pushApplied(new RecoveredSessionEdit());
                        boolean isProject = isProjectPath(entry.originalPath());
                        DocumentSession session = new DocumentSession(
                                doc, history, entry.title(), entry.originalPath(), isProject);
                        sessionIds.put(session, entry.sessionId());
                        context.addAndActivateSession(session);
                        context.setStatusMessage("Recovered \"" + entry.title() + "\"");
                    },
                    error -> {
                        String msg = error != null && error.getMessage() != null
                                ? error.getMessage()
                                : "Could not recover \"" + entry.title() + "\".";
                        prompter.showError(ownerSupplier.get(), "Recovery Failed",
                                "Failed to recover \"" + entry.title() + "\".", msg);
                    });
        }
    }

    public void shutdown() {
        if (disposed) {
            return;
        }
        disposed = true;
        timer.stop();
        executor.shutdown();
    }

    static PixelImage buildPreview(Document doc) {
        PixelImage composite = new Compositor().compositeFull(doc);
        int w = composite.width();
        int h = composite.height();
        int maxDim = Math.max(w, h);
        if (maxDim <= PREVIEW_MAX_SIDE) {
            return composite;
        }
        double scale = (double) PREVIEW_MAX_SIDE / maxDim;
        int tw = Math.max(1, (int) Math.round(w * scale));
        int th = Math.max(1, (int) Math.round(h * scale));
        return Resampler.resample(composite, tw, th, Resampler.Method.BILINEAR, CancelToken.none());
    }

    private static boolean isProjectPath(Path path) {
        if (path == null || path.getFileName() == null) {
            return false;
        }
        return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".pnest");
    }

    private static final class RecoveredSessionEdit implements Edit {
        @Override
        public String label() {
            return "Recovered Session";
        }

        @Override
        public void redo(Document doc) {}

        @Override
        public void undo(Document doc) {}

        @Override
        public long memoryBytes() {
            return 64L;
        }
    }
}
