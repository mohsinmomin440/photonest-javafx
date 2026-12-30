package com.photonest.ui;

import com.photonest.core.Adjustment;
import com.photonest.core.AdjustmentLayer;
import com.photonest.core.CancelToken;
import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.Histogram;
import com.photonest.engine.Resampler;
import com.photonest.filter.AdjustmentFilter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.SelectionBlend;
import com.photonest.selection.SelectionOps;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.animation.Animation;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Shared modal live-preview, 12 MP downscaled preview caching, cancellation, restoration, and
 * async {@link com.photonest.session.TaskRunner} commit coordinator for all filter dialogs.
 */
public final class FilterPreviewSession<P> {

    private static final Logger LOGGER = System.getLogger(FilterPreviewSession.class.getName());
    private static final long DOWNSCALE_AREA_THRESHOLD = 750_000L;
    private static final int MAX_PREVIEW_SIDE = 960;
    private static final long SYNC_HISTOGRAM_AREA_THRESHOLD = 262_144L;
    private static final double PREVIEW_DEBOUNCE_MS = 60.0;

    private final EditorContext context;
    private final DocumentSession session;
    private final FilterRegistry.Entry<P> entry;
    private final UUID layerId;
    private final int origW;
    private final int origH;
    private final PixelImage originalPixels;
    private final Selection localSelection;
    private final Supplier<Window> ownerSupplier;
    private final EditorActions.UiPrompter prompter;
    private final Runnable onCompleted;

    private final boolean downscaled;
    private final int previewWidth;
    private final int previewHeight;
    private final double previewScale;

    private final PauseTransition debounce = new PauseTransition(Duration.millis(PREVIEW_DEBOUNCE_MS));
    private final ExecutorService previewExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "photonest-filter-preview");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicLong previewSeq = new AtomicLong(0L);
    private final AtomicInteger activeWorkers = new AtomicInteger(0);
    private final AtomicInteger pendingUiUpdates = new AtomicInteger(0);

    private CancelToken activePreviewToken;
    private CancelToken activeHistogramToken;
    private PixelImage cachedPreviewSrc;
    private Selection cachedPreviewSel;
    private final P initialParams;
    private final boolean adjustmentLayerMode;
    private final Adjustment originalAdjustment;
    private final Map<String, Object> originalAdjParams;
    private P pendingParams;
    private boolean previewApplied;
    private volatile boolean closed;

    FilterPreviewSession(
            EditorContext context,
            DocumentSession session,
            FilterRegistry.Entry<P> entry,
            RasterLayer targetLayer,
            Selection localSelection,
            Supplier<Window> ownerSupplier,
            EditorActions.UiPrompter prompter,
            Runnable onCompleted) {
        this.context = Objects.requireNonNull(context, "context");
        this.session = Objects.requireNonNull(session, "session");
        this.entry = Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(targetLayer, "targetLayer");
        this.layerId = targetLayer.id();
        this.originalPixels = targetLayer.pixels().copy();
        this.origW = originalPixels.width();
        this.origH = originalPixels.height();
        this.localSelection = localSelection;
        this.ownerSupplier = Objects.requireNonNull(ownerSupplier, "ownerSupplier");
        this.prompter = Objects.requireNonNull(prompter, "prompter");
        this.onCompleted = onCompleted;
        this.initialParams = entry.defaults();
        this.pendingParams = this.initialParams;
        this.adjustmentLayerMode = false;
        this.originalAdjustment = null;
        this.originalAdjParams = Map.of();

        long area = (long) origW * origH;
        int maxDim = Math.max(origW, origH);
        if (area > DOWNSCALE_AREA_THRESHOLD && maxDim > MAX_PREVIEW_SIDE) {
            double scale = (double) MAX_PREVIEW_SIDE / maxDim;
            this.previewWidth = Math.max(1, (int) Math.round(origW * scale));
            this.previewHeight = Math.max(1, (int) Math.round(origH * scale));
            this.previewScale = (double) previewWidth / origW;
            this.downscaled = previewWidth < origW || previewHeight < origH;
        } else {
            this.previewWidth = origW;
            this.previewHeight = origH;
            this.previewScale = 1.0;
            this.downscaled = false;
        }

        debounce.setOnFinished(e -> {
            if (!closed) {
                submitPreview(pendingParams);
            }
        });
    }

    FilterPreviewSession(
            EditorContext context,
            DocumentSession session,
            FilterRegistry.Entry<P> entry,
            AdjustmentLayer targetLayer,
            P initialParams,
            PixelImage referenceComposite,
            Supplier<Window> ownerSupplier,
            EditorActions.UiPrompter prompter,
            Runnable onCompleted) {
        this.context = Objects.requireNonNull(context, "context");
        this.session = Objects.requireNonNull(session, "session");
        this.entry = Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(targetLayer, "targetLayer");
        this.layerId = targetLayer.id();
        this.originalPixels = Objects.requireNonNull(referenceComposite, "referenceComposite");
        this.origW = originalPixels.width();
        this.origH = originalPixels.height();
        this.localSelection = null;
        this.ownerSupplier = Objects.requireNonNull(ownerSupplier, "ownerSupplier");
        this.prompter = Objects.requireNonNull(prompter, "prompter");
        this.onCompleted = onCompleted;
        this.initialParams = Objects.requireNonNull(initialParams, "initialParams");
        this.pendingParams = this.initialParams;
        this.adjustmentLayerMode = true;
        this.originalAdjustment = targetLayer.adjustment();
        this.originalAdjParams = targetLayer.parameters();
        this.previewWidth = origW;
        this.previewHeight = origH;
        this.previewScale = 1.0;
        this.downscaled = false;
        debounce.setOnFinished(e -> {
            if (!closed) {
                submitPreview(pendingParams);
            }
        });
    }

    public P initialParams() {
        return initialParams;
    }

    public FilterRegistry.Entry<P> entry() {
        return entry;
    }

    public EditorContext context() {
        return context;
    }

    public DocumentSession session() {
        return session;
    }

    public PixelImage originalPixels() {
        return originalPixels;
    }

    public Selection localSelection() {
        return localSelection;
    }

    public boolean isDownscaledPreview() {
        return downscaled;
    }

    public double previewScale() {
        return previewScale;
    }

    public int previewWidth() {
        return previewWidth;
    }

    public int previewHeight() {
        return previewHeight;
    }

    public boolean isPreviewApplied() {
        return previewApplied;
    }

    public boolean isPreviewBusy() {
        return debounce.getStatus() == Animation.Status.RUNNING
                || activeWorkers.get() > 0
                || pendingUiUpdates.get() > 0;
    }

    /** Schedules a debounced (60 ms) live preview update or restores original if disabled. */
    public void requestPreview(P params, boolean previewEnabled) {
        if (closed) {
            return;
        }
        this.pendingParams = Objects.requireNonNull(params, "params");
        if (!previewEnabled) {
            restoreOriginal();
            return;
        }
        if (adjustmentLayerMode) {
            applyAdjustmentPreview(params);
            return;
        }
        debounce.playFromStart();
    }

    /** Immediately submits a live preview computation without waiting for the 60 ms debounce. */
    public void previewNow(P params) {
        if (closed) {
            return;
        }
        this.pendingParams = Objects.requireNonNull(params, "params");
        debounce.stop();
        if (adjustmentLayerMode) {
            applyAdjustmentPreview(params);
            return;
        }
        submitPreview(pendingParams);
    }

    /** Computes the source histogram of the original layer pixels inside the cropped selection. */
    public void computeSourceHistogramAsync(Consumer<Histogram> onReady) {
        Objects.requireNonNull(onReady, "onReady");
        if (closed) {
            return;
        }
        long area = (long) origW * origH;
        if (area <= SYNC_HISTOGRAM_AREA_THRESHOLD) {
            Histogram hist = Histogram.compute(originalPixels, localSelection, 0, 0, CancelToken.none());
            onReady.accept(hist);
            return;
        }
        cancelActiveHistogramToken();
        CancelToken histToken = new CancelToken();
        activeHistogramToken = histToken;
        previewExecutor.execute(() -> {
            try {
                if (closed || histToken.isCancelled()) {
                    return;
                }
                Histogram hist = Histogram.compute(originalPixels, localSelection, 0, 0, histToken);
                Platform.runLater(() -> {
                    if (!closed && !histToken.isCancelled()) {
                        onReady.accept(hist);
                    }
                });
            } catch (CancellationException ignored) {
                // Dialog closed or superseded while scanning source histogram.
            }
        });
    }

    /** Cancels any pending preview and restores exact original pixels or adjustment on the layer. */
    public void restoreOriginal() {
        debounce.stop();
        previewSeq.incrementAndGet();
        cancelActivePreviewToken();
        if (!previewApplied) {
            return;
        }
        previewApplied = false;
        Document doc = session.document();
        if (adjustmentLayerMode) {
            AdjustmentLayer adjLayer = findAdjustmentLayer(doc);
            if (adjLayer != null) {
                adjLayer.setAdjustment(originalAdjustment);
                adjLayer.setParameters(originalAdjParams);
                doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
            }
            return;
        }
        RasterLayer layer = findTargetLayer(doc);
        if (layer != null) {
            layer.setPixels(originalPixels.copy());
            doc.notifyChanged(layer.bounds(), Document.ChangeKind.PIXELS);
        }
    }

    /** Cancels preview work, restores original pixels, and shuts down the preview worker. */
    public void cancelAndDispose() {
        if (closed) {
            return;
        }
        closed = true;
        cancelActiveHistogramToken();
        restoreOriginal();
        previewExecutor.shutdownNow();
    }

    /** Restores original state, shuts down preview work, and submits full-res TaskRunner apply for raster layers. */
    public void commitAsync(P chosenParams) {
        Objects.requireNonNull(chosenParams, "chosenParams");
        if (closed) {
            return;
        }
        closed = true;
        cancelActiveHistogramToken();
        restoreOriginal();
        previewExecutor.shutdownNow();
        if (adjustmentLayerMode) {
            return;
        }

        Document doc = session.document();
        RasterLayer layer = findTargetLayer(doc);
        if (layer == null) {
            return;
        }
        long applyRevision = doc.revision();
        FilterCoordinator.submitFilterCommit(
                context,
                session,
                entry,
                layerId,
                origW,
                origH,
                originalPixels,
                localSelection,
                chosenParams,
                applyRevision,
                ownerSupplier,
                prompter,
                onCompleted);
    }

    private void submitPreview(P params) {
        long seq = previewSeq.incrementAndGet();
        cancelActivePreviewToken();
        CancelToken token = new CancelToken();
        activePreviewToken = token;

        activeWorkers.incrementAndGet();
        previewExecutor.execute(() -> {
            try {
                if (closed || token.isCancelled() || seq != previewSeq.get()) {
                    return;
                }
                token.throwIfCancelled();
                ensurePreviewSourcePrepared(token);
                token.throwIfCancelled();

                PixelImage srcImg = downscaled ? cachedPreviewSrc : originalPixels;
                Selection srcSel = downscaled ? cachedPreviewSel : localSelection;
                P effectiveParams = downscaled ? entry.scaleForPreview(params, previewScale) : params;

                PixelImage filtered = entry.apply(srcImg, effectiveParams, token);
                token.throwIfCancelled();

                PixelImage blended = srcSel == null
                        ? filtered
                        : SelectionBlend.blend(srcImg, filtered, srcSel, 0, 0, token);
                token.throwIfCancelled();

                PixelImage displayPixels = downscaled
                        ? Resampler.resample(blended, origW, origH, Resampler.Method.BILINEAR, token)
                        : blended;
                token.throwIfCancelled();

                pendingUiUpdates.incrementAndGet();
                Platform.runLater(() -> {
                    try {
                        if (closed
                                || token.isCancelled()
                                || seq != previewSeq.get()
                                || !context.sessions().contains(session)) {
                            return;
                        }
                        Document doc = session.document();
                        RasterLayer layer = findTargetLayer(doc);
                        if (layer == null
                                || layer.pixels().width() != origW
                                || layer.pixels().height() != origH) {
                            return;
                        }
                        layer.setPixels(displayPixels);
                        previewApplied = true;
                        doc.notifyChanged(layer.bounds(), Document.ChangeKind.PIXELS);
                    } finally {
                        pendingUiUpdates.decrementAndGet();
                    }
                });
            } catch (CancellationException ignored) {
                // Superseded by newer slider change or cancelled.
            } catch (Throwable ex) {
                if (!token.isCancelled()) {
                    LOGGER.log(Level.ERROR, "Preview computation failed for " + entry.displayName(), ex);
                }
            } finally {
                activeWorkers.decrementAndGet();
            }
        });
    }

    private void ensurePreviewSourcePrepared(CancelToken token) {
        if (!downscaled || cachedPreviewSrc != null) {
            return;
        }
        PixelImage downSrc = Resampler.resample(
                originalPixels, previewWidth, previewHeight, Resampler.Method.AREA_AVERAGE, token);
        Selection downSel = localSelection == null
                ? null
                : SelectionOps.resize(localSelection, previewWidth, previewHeight, Resampler.Method.AREA_AVERAGE, token);
        token.throwIfCancelled();
        cachedPreviewSrc = downSrc;
        cachedPreviewSel = downSel;
    }

    private RasterLayer findTargetLayer(Document doc) {
        return doc.findLayer(layerId)
                .filter(RasterLayer.class::isInstance)
                .map(RasterLayer.class::cast)
                .orElse(null);
    }

    private AdjustmentLayer findAdjustmentLayer(Document doc) {
        return doc.findLayer(layerId)
                .filter(AdjustmentLayer.class::isInstance)
                .map(AdjustmentLayer.class::cast)
                .orElse(null);
    }

    @SuppressWarnings("unchecked")
    private void applyAdjustmentPreview(P params) {
        if (!(entry.filter() instanceof AdjustmentFilter<?>)) {
            return;
        }
        AdjustmentFilter<P> adjFilter = (AdjustmentFilter<P>) entry.filter();
        Adjustment adj = adjFilter.createAdjustment(params);
        Map<String, Object> paramMap = entry.codec().toMap(params);
        Document doc = session.document();
        AdjustmentLayer adjLayer = findAdjustmentLayer(doc);
        if (adjLayer != null) {
            adjLayer.setAdjustment(adj);
            adjLayer.setParameters(paramMap);
            previewApplied = true;
            doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
        }
    }

    private void cancelActivePreviewToken() {
        if (activePreviewToken != null) {
            activePreviewToken.cancel();
            activePreviewToken = null;
        }
    }

    private void cancelActiveHistogramToken() {
        if (activeHistogramToken != null) {
            activeHistogramToken.cancel();
            activeHistogramToken = null;
        }
    }

}
