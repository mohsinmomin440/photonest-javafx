package com.photonest.ui.panel;

import com.photonest.core.CancelToken;
import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.Compositor;
import com.photonest.engine.Histogram;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.util.Duration;

/**
 * Compact live Histogram panel (PRD {@code A05}) displaying RGB, Luminance, or individual channel
 * distributions for the active document composite and current selection, debounced off the FX thread.
 */
public final class HistogramPanel extends VBox {

    private static final double DEFAULT_CANVAS_WIDTH = 256.0;
    private static final double CANVAS_HEIGHT = 60.0;
    private static final long SYNC_REFRESH_AREA_THRESHOLD = 262_144L;
    private static final Color DARK_CANVAS_BG = Color.web("#191919");
    private static final Color LIGHT_CANVAS_BG = Color.web("#ffffff");

    private final EditorContext context;
    private final ComboBox<HistogramRenderer.DisplayMode> modeCombo = new ComboBox<>();
    private final Canvas histogramCanvas = new Canvas(DEFAULT_CANVAS_WIDTH, CANVAS_HEIGHT);
    private final StackPane canvasFrame = new StackPane();
    private final Label placeholderLabel = new Label("No document");
    private final Label pixelCountLabel = new Label("—");
    private final Label meanLumLabel = new Label("Mean: —");

    private final PauseTransition recalcDebounce = new PauseTransition(Duration.millis(120));
    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "photonest-histogram");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicLong requestSeq = new AtomicLong(0L);
    private final AtomicInteger pendingWorkers = new AtomicInteger(0);

    private DocumentSession boundSession;
    private Document boundDocument;
    private CancelToken activeToken;
    private Histogram currentHistogram = Histogram.empty();
    private volatile boolean disposed;

    private final ChangeListener<DocumentSession> activeSessionListener =
            (obs, oldSession, newSession) -> bindSession(newSession);
    private final ChangeListener<Boolean> darkThemeListener = (obs, oldVal, newVal) -> redrawCanvas();
    private final Document.Listener docListener = this::onDocumentChanged;

    public HistogramPanel(EditorContext context) {
        this.context = Objects.requireNonNull(context, "context");

        getStyleClass().add("histogram-panel");
        setMinWidth(240.0);
        setPrefWidth(280.0);

        Label header = new Label("Histogram");
        header.getStyleClass().add("panel-header");

        Region headerSpacer = new Region();
        HBox.setHgrow(headerSpacer, Priority.ALWAYS);

        modeCombo.getItems().addAll(HistogramRenderer.DisplayMode.values());
        modeCombo.getSelectionModel().select(HistogramRenderer.DisplayMode.RGB);
        modeCombo.getStyleClass().add("histogram-mode-combo");
        modeCombo.setTooltip(new Tooltip("Select histogram channel view"));
        modeCombo.setAccessibleText("Histogram Channel");
        modeCombo.valueProperty().addListener((obs, oldVal, newVal) -> redrawCanvas());

        HBox headerBar = new HBox(8, header, headerSpacer, modeCombo);
        headerBar.getStyleClass().addAll("panel-header-bar", "histogram-header-bar");
        headerBar.setAlignment(Pos.CENTER_LEFT);

        histogramCanvas.setAccessibleText("Document Histogram");
        Tooltip.install(histogramCanvas, new Tooltip("Tonal distribution of opaque pixels in the active selection"));
        placeholderLabel.getStyleClass().add("histogram-placeholder");

        canvasFrame.getStyleClass().add("histogram-canvas-frame");
        // Otherwise the canvas width becomes the minimum width and the panel can never shrink.
        canvasFrame.setMinWidth(0.0);
        canvasFrame.setPrefWidth(DEFAULT_CANVAS_WIDTH);
        canvasFrame.setMinHeight(CANVAS_HEIGHT);
        canvasFrame.setPrefHeight(CANVAS_HEIGHT);
        canvasFrame.setMaxHeight(CANVAS_HEIGHT);
        canvasFrame.getChildren().addAll(histogramCanvas, placeholderLabel);
        canvasFrame.widthProperty().addListener((obs, oldW, newW) -> {
            double targetW = Math.max(80.0, newW.doubleValue() - 2.0);
            if (Math.abs(histogramCanvas.getWidth() - targetW) > 0.5) {
                histogramCanvas.setWidth(targetW);
                redrawCanvas();
            }
        });

        pixelCountLabel.getStyleClass().add("histogram-meta");
        pixelCountLabel.setTooltip(new Tooltip("Sampled non-transparent pixel count"));
        Region footerSpacer = new Region();
        HBox.setHgrow(footerSpacer, Priority.ALWAYS);
        meanLumLabel.getStyleClass().add("histogram-meta");
        meanLumLabel.setTooltip(new Tooltip("Mean Rec.709 luminance (0 to 255)"));

        HBox footer = new HBox(6, pixelCountLabel, footerSpacer, meanLumLabel);
        footer.getStyleClass().add("histogram-footer");
        footer.setAlignment(Pos.CENTER_LEFT);

        VBox body = new VBox(4, canvasFrame, footer);
        body.getStyleClass().add("histogram-panel-body");
        getChildren().addAll(headerBar, body);

        recalcDebounce.setOnFinished(e -> scheduleComputeAsync());
        context.activeSessionProperty().addListener(activeSessionListener);
        context.darkThemeProperty().addListener(darkThemeListener);

        bindSession(context.activeSession());
    }

    public ComboBox<HistogramRenderer.DisplayMode> modeCombo() {
        return modeCombo;
    }

    public Canvas histogramCanvas() {
        return histogramCanvas;
    }

    public Label placeholderLabel() {
        return placeholderLabel;
    }

    public Label pixelCountLabel() {
        return pixelCountLabel;
    }

    public Label meanLumLabel() {
        return meanLumLabel;
    }

    public Histogram currentHistogram() {
        return currentHistogram;
    }

    public boolean isComputing() {
        return pendingWorkers.get() > 0;
    }

    /** Immediately recomputes the histogram (synchronously for small images, off-thread otherwise). */
    public void refreshNow() {
        if (disposed) {
            return;
        }
        recalcDebounce.stop();
        if (boundSession == null || boundDocument == null) {
            clearForNoDocument();
            return;
        }
        long area = (long) boundDocument.width() * boundDocument.height();
        if (area <= SYNC_REFRESH_AREA_THRESHOLD) {
            long seq = requestSeq.incrementAndGet();
            cancelActiveWorkerToken();
            PixelImage composite = new Compositor().compositeFull(boundDocument);
            Histogram hist = Histogram.compute(composite, boundDocument.selection());
            if (!disposed && seq == requestSeq.get()) {
                applyComputedHistogram(hist);
            }
        } else {
            scheduleComputeAsync();
        }
    }

    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        recalcDebounce.stop();
        cancelActiveWorkerToken();
        worker.shutdownNow();
        context.activeSessionProperty().removeListener(activeSessionListener);
        context.darkThemeProperty().removeListener(darkThemeListener);
        unbindSession();
    }

    private void bindSession(DocumentSession session) {
        unbindSession();
        recalcDebounce.stop();
        cancelActiveWorkerToken();
        boundSession = session;
        if (session == null) {
            clearForNoDocument();
            return;
        }
        boundDocument = session.document();
        boundDocument.addListener(docListener);
        modeCombo.setDisable(false);
        placeholderLabel.setVisible(false);
        placeholderLabel.setManaged(false);
        recalcDebounce.playFromStart();
    }

    private void unbindSession() {
        if (boundDocument != null) {
            boundDocument.removeListener(docListener);
            boundDocument = null;
        }
        boundSession = null;
    }

    private void onDocumentChanged(Rect dirty, Document.ChangeKind kind) {
        if (disposed || boundDocument == null) {
            return;
        }
        recalcDebounce.playFromStart();
    }

    private void clearForNoDocument() {
        requestSeq.incrementAndGet();
        currentHistogram = Histogram.empty();
        modeCombo.setDisable(true);
        placeholderLabel.setVisible(true);
        placeholderLabel.setManaged(true);
        pixelCountLabel.setText("—");
        meanLumLabel.setText("Mean: —");
        redrawCanvas();
    }

    private void scheduleComputeAsync() {
        if (disposed || boundSession == null || boundDocument == null) {
            return;
        }
        DocumentSession targetSession = boundSession;
        Document targetDoc = boundDocument;
        long targetRevision = targetDoc.revision();
        long seq = requestSeq.incrementAndGet();

        cancelActiveWorkerToken();
        CancelToken token = new CancelToken();
        activeToken = token;

        Document snapshot = targetDoc.snapshot();
        Selection selection = snapshot.selection();

        pendingWorkers.incrementAndGet();
        worker.execute(() -> {
            try {
                if (disposed || token.isCancelled() || seq != requestSeq.get()) {
                    return;
                }
                token.throwIfCancelled();
                PixelImage composite = new Compositor().compositeFull(snapshot);
                token.throwIfCancelled();
                Histogram computed = Histogram.compute(composite, selection, 0, 0, token);
                Platform.runLater(() -> {
                    if (disposed
                            || token.isCancelled()
                            || seq != requestSeq.get()
                            || boundSession != targetSession
                            || boundDocument != targetDoc
                            || targetDoc.revision() != targetRevision) {
                        return;
                    }
                    applyComputedHistogram(computed);
                });
            } catch (CancellationException ignored) {
                // Superseded by newer edit or disposed.
            } finally {
                pendingWorkers.decrementAndGet();
            }
        });
    }

    private void applyComputedHistogram(Histogram hist) {
        currentHistogram = hist != null ? hist : Histogram.empty();
        boolean hasDoc = boundSession != null;
        modeCombo.setDisable(!hasDoc);
        placeholderLabel.setVisible(!hasDoc);
        placeholderLabel.setManaged(!hasDoc);

        if (!hasDoc) {
            pixelCountLabel.setText("—");
            meanLumLabel.setText("Mean: —");
        } else {
            int count = currentHistogram.pixelCount();
            pixelCountLabel.setText(NumberFormat.getIntegerInstance(Locale.US).format(count) + " px");
            int mean = HistogramRenderer.computeMeanLuminance(currentHistogram);
            meanLumLabel.setText(mean >= 0 ? "Mean: " + mean : "Mean: —");
        }
        redrawCanvas();
    }

    private void redrawCanvas() {
        double w = histogramCanvas.getWidth();
        double h = histogramCanvas.getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        boolean dark = context.isDarkTheme();
        GraphicsContext gc = histogramCanvas.getGraphicsContext2D();
        gc.setFill(dark ? DARK_CANVAS_BG : LIGHT_CANVAS_BG);
        gc.fillRect(0, 0, w, h);

        if (boundSession == null) {
            return;
        }
        HistogramRenderer.DisplayMode mode =
                Objects.requireNonNullElse(modeCombo.getValue(), HistogramRenderer.DisplayMode.RGB);
        HistogramRenderer.drawHistogram(gc, w, h, 2.0, 3.0, 2.0, currentHistogram, mode, dark, false);
    }

    private void cancelActiveWorkerToken() {
        if (activeToken != null) {
            activeToken.cancel();
            activeToken = null;
        }
    }
}
