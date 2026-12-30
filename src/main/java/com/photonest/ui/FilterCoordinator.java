package com.photonest.ui;

import com.photonest.core.Adjustment;
import com.photonest.core.AdjustmentLayer;
import com.photonest.core.Document;
import com.photonest.core.GroupLayer;
import com.photonest.core.Layer;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.engine.Compositor;
import com.photonest.filter.AdjustmentFilter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.SelectionBlend;
import com.photonest.history.LayerPropertyEdit;
import com.photonest.history.LayerStructureEdit;
import com.photonest.history.PixelPatchEdit;
import com.photonest.selection.SelectionOps;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.ui.canvas.CanvasView;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import javafx.stage.Window;

/**
 * Shared coordinator for validating filter targets, launching immediate or modal dialog filter
 * workflows, and committing full-resolution results asynchronously through {@code TaskRunner} and
 * {@link PixelPatchEdit}.
 */
final class FilterCoordinator {

    private final EditorContext context;
    private final Supplier<Window> ownerSupplier;
    private final Function<DocumentSession, CanvasView> canvasLookup;
    private final EditorActions.UiPrompter prompter;
    private final Runnable onActionCompleted;

    FilterCoordinator(
            EditorContext context,
            Supplier<Window> ownerSupplier,
            Function<DocumentSession, CanvasView> canvasLookup,
            EditorActions.UiPrompter prompter,
            Runnable onActionCompleted) {
        this.context = Objects.requireNonNull(context, "context");
        this.ownerSupplier = Objects.requireNonNull(ownerSupplier, "ownerSupplier");
        this.canvasLookup = Objects.requireNonNull(canvasLookup, "canvasLookup");
        this.prompter = Objects.requireNonNull(prompter, "prompter");
        this.onActionCompleted = onActionCompleted;
    }

    <P> void applyFilter(FilterRegistry.Entry<P> entry) {
        Objects.requireNonNull(entry, "entry");
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("Open a document before applying a filter.");
            return;
        }
        Document doc = session.document();
        RasterLayer target = ClipboardOperations.validateEditableTarget(context, doc, "apply filter");
        if (target == null) {
            return;
        }
        Selection selection = doc.selection();
        if (selection != null && selection.isEmpty()) {
            context.setStatusMessage("Selection is empty.");
            return;
        }

        CanvasView canvas = canvasLookup.apply(session);
        if (canvas != null) {
            canvas.cancelActiveGesture();
        }

        PixelImage originalSnapshot = target.pixels().copy();
        int origW = originalSnapshot.width();
        int origH = originalSnapshot.height();
        Selection localSel = selection == null
                ? null
                : SelectionOps.crop(selection, new Rect(target.offsetX(), target.offsetY(), origW, origH));
        if (localSel != null && localSel.isEmpty()) {
            context.setStatusMessage("Selection does not overlap the active layer.");
            return;
        }

        if (entry.uiKind() == FilterRegistry.UiKind.IMMEDIATE) {
            submitFilterCommit(
                    context,
                    session,
                    entry,
                    target.id(),
                    origW,
                    origH,
                    originalSnapshot,
                    localSel,
                    entry.defaults(),
                    doc.revision(),
                    ownerSupplier,
                    prompter,
                    onActionCompleted);
            return;
        }

        FilterPreviewSession<P> previewSession = new FilterPreviewSession<>(
                context,
                session,
                entry,
                target,
                localSel,
                ownerSupplier,
                prompter,
                onActionCompleted);
        Optional<P> chosen = prompter.promptFilter(ownerSupplier.get(), previewSession);
        if (chosen.isPresent()) {
            previewSession.commitAsync(chosen.get());
        } else {
            previewSession.cancelAndDispose();
        }
    }

    <P> void createAdjustmentLayer(FilterRegistry.Entry<P> entry) {
        Objects.requireNonNull(entry, "entry");
        if (!(entry.filter() instanceof AdjustmentFilter<P> adjFilter)) {
            return;
        }
        DocumentSession session = context.activeSession();
        if (session == null) {
            context.setStatusMessage("Open a document before adding an adjustment layer.");
            return;
        }
        CanvasView canvas = canvasLookup.apply(session);
        if (canvas != null) {
            canvas.cancelActiveGesture();
        }

        Document doc = session.document();
        Layer active = doc.activeLayer().orElse(null);
        GroupLayer parent = active != null ? doc.parentOf(active.id()).orElse(null) : null;
        List<Layer> siblings = parent == null ? doc.layers() : parent.children();
        int activeIdx = active != null ? siblings.indexOf(active) : -1;
        int insertIdx = activeIdx >= 0 ? activeIdx + 1 : siblings.size();
        UUID parentId = parent != null ? parent.id() : null;
        UUID prevActiveId = doc.activeLayerId();

        P defaults = entry.defaults();
        AdjustmentLayer adjLayer = new AdjustmentLayer(
                entry.displayName(),
                adjFilter.createAdjustment(defaults),
                entry.codec().toMap(defaults));

        if (entry.uiKind() == FilterRegistry.UiKind.IMMEDIATE) {
            session.history().execute(
                    LayerStructureEdit.addLayerInParent(parentId, insertIdx, adjLayer, prevActiveId));
            context.setStatusMessage("Added " + entry.displayName() + " adjustment layer");
            if (onActionCompleted != null) {
                onActionCompleted.run();
            }
            return;
        }

        PixelImage referenceComposite = new Compositor().compositeFull(doc);
        if (parent != null) {
            parent.addChild(insertIdx, adjLayer);
        } else {
            doc.addLayer(insertIdx, adjLayer);
        }
        doc.setActiveLayerId(adjLayer.id());
        doc.notifyChanged(doc.bounds(), Document.ChangeKind.STRUCTURE);

        FilterPreviewSession<P> previewSession = new FilterPreviewSession<>(
                context,
                session,
                entry,
                adjLayer,
                defaults,
                referenceComposite,
                ownerSupplier,
                prompter,
                onActionCompleted);
        Optional<P> chosen = prompter.promptFilter(ownerSupplier.get(), previewSession);
        previewSession.cancelAndDispose();

        if (parent != null) {
            parent.removeChild(adjLayer.id());
        } else {
            doc.removeLayer(adjLayer.id());
        }
        doc.setActiveLayerId(prevActiveId);

        if (chosen.isPresent()) {
            P params = chosen.get();
            adjLayer.setAdjustment(adjFilter.createAdjustment(params));
            adjLayer.setParameters(entry.codec().toMap(params));
            session.history().execute(
                    LayerStructureEdit.addLayerInParent(parentId, insertIdx, adjLayer, prevActiveId));
            context.setStatusMessage("Added " + entry.displayName() + " adjustment layer");
            if (onActionCompleted != null) {
                onActionCompleted.run();
            }
        } else {
            doc.notifyChanged(doc.bounds(), Document.ChangeKind.STRUCTURE);
            context.setStatusMessage("");
        }
    }

    void editAdjustmentLayer(AdjustmentLayer adjLayer) {
        if (adjLayer == null) {
            return;
        }
        DocumentSession session = context.activeSession();
        if (session == null) {
            return;
        }
        Optional<FilterRegistry.Entry<?>> optEntry = context.filterRegistry().findById(adjLayer.filterId());
        if (optEntry.isEmpty()) {
            context.setStatusMessage("Unknown adjustment type: " + adjLayer.filterId());
            return;
        }
        editAdjustmentLayerTyped(session, adjLayer, optEntry.get());
    }

    @SuppressWarnings("unchecked")
    private <P> void editAdjustmentLayerTyped(
            DocumentSession session, AdjustmentLayer adjLayer, FilterRegistry.Entry<P> entry) {
        if (!(entry.filter() instanceof AdjustmentFilter<?>)) {
            return;
        }
        if (entry.uiKind() == FilterRegistry.UiKind.IMMEDIATE) {
            context.setStatusMessage(entry.displayName() + " has no editable parameters.");
            return;
        }
        CanvasView canvas = canvasLookup.apply(session);
        if (canvas != null) {
            canvas.cancelActiveGesture();
        }
        Document doc = session.document();
        boolean wasVisible = adjLayer.visible();
        adjLayer.setVisible(false);
        PixelImage referenceComposite = new Compositor().compositeFull(doc);
        adjLayer.setVisible(wasVisible);

        Adjustment oldAdj = adjLayer.adjustment();
        Map<String, Object> oldParams = adjLayer.parameters();
        P initialParams = entry.codec().fromMap(oldParams);

        FilterPreviewSession<P> previewSession = new FilterPreviewSession<>(
                context,
                session,
                entry,
                adjLayer,
                initialParams,
                referenceComposite,
                ownerSupplier,
                prompter,
                onActionCompleted);
        Optional<P> chosen = prompter.promptFilter(ownerSupplier.get(), previewSession);
        previewSession.cancelAndDispose();

        if (chosen.isPresent()) {
            P params = chosen.get();
            AdjustmentFilter<P> adjFilter = (AdjustmentFilter<P>) entry.filter();
            Adjustment newAdj = adjFilter.createAdjustment(params);
            Map<String, Object> newParamMap = entry.codec().toMap(params);
            session.history().execute(
                    LayerPropertyEdit.adjustment(adjLayer.id(), oldAdj, oldParams, newAdj, newParamMap));
            context.setStatusMessage("Updated " + adjLayer.name());
            if (onActionCompleted != null) {
                onActionCompleted.run();
            }
        }
    }

    static <P> void submitFilterCommit(
            EditorContext context,
            DocumentSession session,
            FilterRegistry.Entry<P> entry,
            UUID layerId,
            int origW,
            int origH,
            PixelImage originalSnapshot,
            Selection localSel,
            P params,
            long applyRevision,
            Supplier<Window> ownerSupplier,
            EditorActions.UiPrompter prompter,
            Runnable onCompleted) {
        String title = entry.displayName();
        context.taskRunner().run(
                title,
                (token, progress) -> {
                    token.throwIfCancelled();
                    progress.update(-1.0, "Applying " + title + "...");
                    PixelImage filtered = entry.apply(originalSnapshot, params, token);
                    token.throwIfCancelled();
                    if (localSel == null) {
                        return filtered;
                    }
                    progress.update(0.75, "Blending selection...");
                    return SelectionBlend.blend(originalSnapshot, filtered, localSel, 0, 0, token);
                },
                finalBlended -> {
                    if (!context.sessions().contains(session)) {
                        return;
                    }
                    Document currentDoc = session.document();
                    if (currentDoc.revision() != applyRevision) {
                        context.setStatusMessage(title + " discarded because document changed.");
                        return;
                    }
                    RasterLayer currentLayer = currentDoc.findLayer(layerId)
                            .filter(RasterLayer.class::isInstance)
                            .map(RasterLayer.class::cast)
                            .orElse(null);
                    if (currentLayer == null
                            || currentLayer.locked()
                            || !currentLayer.visible()
                            || currentLayer.pixels().width() != origW
                            || currentLayer.pixels().height() != origH) {
                        context.setStatusMessage(title + " discarded because target layer changed.");
                        return;
                    }
                    if (Arrays.equals(originalSnapshot.data(), finalBlended.data())) {
                        context.setStatusMessage("No pixels changed.");
                        return;
                    }
                    session.history().execute(new PixelPatchEdit(
                            title,
                            layerId,
                            new Rect(0, 0, origW, origH),
                            originalSnapshot,
                            finalBlended));
                    context.setStatusMessage("Applied " + title);
                    if (onCompleted != null) {
                        onCompleted.run();
                    }
                },
                error -> {
                    String msg = error != null && error.getMessage() != null && !error.getMessage().isBlank()
                            ? error.getMessage()
                            : "Failed to apply " + title + ".";
                    context.setStatusMessage(msg);
                    prompter.showError(ownerSupplier.get(), "Filter Error", "Could not apply " + title + ".", msg);
                });
    }
}
