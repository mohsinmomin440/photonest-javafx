package com.photonest.session;

import com.photonest.core.CancelToken;
import com.photonest.core.PhotonestException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.ReadOnlyDoubleProperty;
import javafx.beans.property.ReadOnlyDoubleWrapper;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.ReadOnlyStringWrapper;

/**
 * Runs long I/O and image operations off the JavaFX Application Thread with cancellation,
 * progress reporting, and safe error delivery.
 */
public final class TaskRunner {

    @FunctionalInterface
    public interface ProgressCallback {
        void update(double progress, String message);
    }

    @FunctionalInterface
    public interface BackgroundTask<T> {
        T run(CancelToken token, ProgressCallback progress) throws Exception;
    }

    private static final Logger LOGGER = System.getLogger(TaskRunner.class.getName());

    private final Executor uiExecutor;
    private final ExecutorService workerPool;
    private final AtomicInteger threadSeq = new AtomicInteger(1);
    private final AtomicInteger activeCount = new AtomicInteger(0);
    private final Set<CancelToken> activeTokens = ConcurrentHashMap.newKeySet();

    private final ReadOnlyBooleanWrapper running = new ReadOnlyBooleanWrapper(false);
    private final ReadOnlyDoubleWrapper progress = new ReadOnlyDoubleWrapper(0.0);
    private final ReadOnlyStringWrapper message = new ReadOnlyStringWrapper("");

    private volatile Consumer<Throwable> defaultErrorHandler;

    public TaskRunner() {
        this(TaskRunner::runOnFxThread);
    }

    public TaskRunner(Executor uiExecutor) {
        this.uiExecutor = Objects.requireNonNull(uiExecutor, "uiExecutor");
        this.workerPool = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "photonest-worker-" + threadSeq.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        });
    }

    public ReadOnlyBooleanProperty runningProperty() {
        return running.getReadOnlyProperty();
    }

    public boolean isRunning() {
        return running.get();
    }

    public ReadOnlyDoubleProperty progressProperty() {
        return progress.getReadOnlyProperty();
    }

    public double progress() {
        return progress.get();
    }

    public ReadOnlyStringProperty messageProperty() {
        return message.getReadOnlyProperty();
    }

    public String message() {
        return message.get();
    }

    public void setDefaultErrorHandler(Consumer<Throwable> handler) {
        this.defaultErrorHandler = handler;
    }

    /**
     * Submits a background task without cancelling already-running tasks.
     */
    public <T> CancelToken run(
            String description,
            BackgroundTask<T> task,
            Consumer<T> onSuccess,
            Consumer<Throwable> onError) {
        return submit(description, task, onSuccess, onError, false);
    }

    /**
     * Cancels the currently tracked cancellable task (if any) before starting this task.
     */
    public <T> CancelToken runExclusive(
            String description,
            BackgroundTask<T> task,
            Consumer<T> onSuccess,
            Consumer<Throwable> onError) {
        return submit(description, task, onSuccess, onError, true);
    }

    public void cancelCurrent() {
        for (CancelToken token : activeTokens) {
            token.cancel();
        }
    }

    public void shutdown() {
        cancelCurrent();
        workerPool.shutdownNow();
    }

    private <T> CancelToken submit(
            String description,
            BackgroundTask<T> task,
            Consumer<T> onSuccess,
            Consumer<Throwable> onError,
            boolean cancelPrevious) {
        Objects.requireNonNull(task, "task");
        String taskLabel = description == null ? "" : description;
        if (cancelPrevious) {
            cancelCurrent();
        }
        CancelToken token = new CancelToken();
        activeTokens.add(token);
        activeCount.incrementAndGet();

        uiExecutor.execute(() -> {
            running.set(true);
            progress.set(-1.0);
            message.set(taskLabel);
        });

        workerPool.execute(() -> {
            try {
                ProgressCallback callback = (p, msg) -> {
                    if (token.isCancelled()) {
                        return;
                    }
                    double clamped = p < 0 ? -1.0 : Math.clamp(p, 0.0, 1.0);
                    String text = (msg == null || msg.isBlank()) ? taskLabel : msg;
                    uiExecutor.execute(() -> {
                        if (!token.isCancelled()) {
                            progress.set(clamped);
                            message.set(text);
                        }
                    });
                };

                T result = task.run(token, callback);
                if (token.isCancelled()) {
                    return;
                }
                if (onSuccess != null) {
                    uiExecutor.execute(() -> {
                        if (!token.isCancelled()) {
                            onSuccess.accept(result);
                        }
                    });
                }
            } catch (CancellationException ignored) {
                LOGGER.log(Level.DEBUG, "Background task cancelled: " + taskLabel);
            } catch (OutOfMemoryError oom) {
                LOGGER.log(Level.ERROR, "Out of memory during task: " + taskLabel, oom);
                PhotonestException wrapped = new PhotonestException(
                        "Not enough memory for \"" + taskLabel
                                + "\". Close other tabs or use a smaller image.",
                        oom);
                deliverError(wrapped, onError);
            } catch (Throwable throwable) {
                if (!token.isCancelled()) {
                    LOGGER.log(Level.ERROR, "Background task failed: " + taskLabel, throwable);
                    deliverError(throwable, onError);
                }
            } finally {
                activeTokens.remove(token);
                int remaining = activeCount.decrementAndGet();
                if (remaining <= 0) {
                    uiExecutor.execute(() -> {
                        if (activeCount.get() <= 0) {
                            running.set(false);
                            progress.set(0.0);
                            message.set("");
                        }
                    });
                }
            }
        });
        return token;
    }

    private void deliverError(Throwable error, Consumer<Throwable> specificHandler) {
        Consumer<Throwable> handler = specificHandler != null ? specificHandler : defaultErrorHandler;
        if (handler != null) {
            uiExecutor.execute(() -> handler.accept(error));
        }
    }

    private static void runOnFxThread(Runnable command) {
        if (Platform.isFxApplicationThread()) {
            command.run();
        } else {
            Platform.runLater(command);
        }
    }
}
