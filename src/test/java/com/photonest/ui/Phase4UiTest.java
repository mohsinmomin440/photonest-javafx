package com.photonest.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.CancelToken;
import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import com.photonest.filter.Filter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import com.photonest.filter.SelectionBlend;
import com.photonest.filter.adjust.BrightnessContrastFilter;
import com.photonest.filter.adjust.ColorBalanceFilter;
import com.photonest.filter.adjust.CurvesFilter;
import com.photonest.filter.adjust.CurvesParams;
import com.photonest.filter.adjust.GrayscaleFilter;
import com.photonest.filter.adjust.HueSaturationFilter;
import com.photonest.filter.adjust.InvertFilter;
import com.photonest.filter.adjust.LevelsFilter;
import com.photonest.filter.adjust.LevelsParams;
import com.photonest.filter.blur.GaussianBlurFilter;
import com.photonest.filter.blur.RadialBlurFilter;
import com.photonest.filter.effect.EdgeDetectFilter;
import com.photonest.filter.effect.PixelateFilter;
import com.photonest.history.LayerPropertyEdit;
import com.photonest.history.PixelPatchEdit;
import com.photonest.history.SelectionEdit;
import com.photonest.io.ImageExporter;
import com.photonest.selection.SelectionShapes;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import com.photonest.ui.canvas.CanvasView;
import com.photonest.ui.dialog.CurvesDialog;
import com.photonest.ui.dialog.ExportDialog;
import com.photonest.ui.dialog.FilterDialog;
import com.photonest.ui.dialog.LevelsDialog;
import com.photonest.ui.dialog.NewDocumentDialog;
import com.photonest.ui.panel.HistogramPanel;
import com.photonest.ui.panel.HistogramRenderer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Slider;
import javafx.scene.control.TextField;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class Phase4UiTest {

    private static final AtomicBoolean FX_INITIALIZED = new AtomicBoolean(false);

    @BeforeAll
    static void initJavaFxToolkit() throws InterruptedException {
        if (FX_INITIALIZED.compareAndSet(false, true)) {
            CountDownLatch latch = new CountDownLatch(1);
            try {
                Platform.startup(() -> {
                    Platform.setImplicitExit(false);
                    latch.countDown();
                });
            } catch (IllegalStateException alreadyStarted) {
                Platform.setImplicitExit(false);
                latch.countDown();
            }
            assertTrue(latch.await(10, TimeUnit.SECONDS), "JavaFX toolkit failed to start");
        }
    }

    @Test
    void histogramPanelRendersUpdatesOnPixelAndSelectionChangesSwitchesModesAndClears()
            throws Exception {
        EditorContext context = new EditorContext();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);
                mw.resize(1100, 700);
                mw.layout();

                HistogramPanel histPanel = mw.histogramPanel();
                assertNotNull(histPanel);
                assertTrue(histPanel.placeholderLabel().isVisible());
                assertTrue(histPanel.modeCombo().isDisabled());

                Document doc = new Document(24, 24);
                PixelImage img = new PixelImage(24, 24);
                int[] px = img.data();
                for (int y = 0; y < 24; y++) {
                    for (int x = 0; x < 24; x++) {
                        px[y * 24 + x] = x < 12 ? 0xFFFF0000 : 0xFF0040C0;
                    }
                }
                RasterLayer layer = new RasterLayer("Colors", img);
                doc.addLayer(0, layer);
                doc.setActiveLayerId(layer.id());
                context.addAndActivateSession(new DocumentSession(doc, "HistDoc"));
            });

            waitUntilFx(() -> {
                HistogramPanel hp = windowRef.get().histogramPanel();
                return hp.currentHistogram().pixelCount() == 24 * 24 && !hp.isComputing();
            });

            runOnFxAndWait(() -> {
                MainWindow mw = windowRef.get();
                HistogramPanel hp = mw.histogramPanel();
                Document doc = context.activeSession().document();
                assertFalse(hp.placeholderLabel().isVisible());
                assertFalse(hp.modeCombo().isDisabled());
                assertEquals("576 px", hp.pixelCountLabel().getText());
                int expectedMean = HistogramRenderer.computeMeanLuminance(hp.currentHistogram());
                assertEquals("Mean: " + expectedMean, hp.meanLumLabel().getText());

                for (HistogramRenderer.DisplayMode mode : HistogramRenderer.DisplayMode.values()) {
                    hp.modeCombo().getSelectionModel().select(mode);
                    assertTrue(hasNonUniformCanvasPixels(hp.histogramCanvas()),
                            "Expected plotted bars in mode " + mode);
                }

                // Restrict histogram via selection to left red half only
                Selection leftHalf = SelectionShapes.rectangle(24, 24, new Rect(0, 0, 12, 24), 0.0);
                context.activeSession().history().execute(new SelectionEdit("Left", null, leftHalf));
                hp.refreshNow();
                assertEquals(288, hp.currentHistogram().pixelCount());
                assertEquals(288, hp.currentHistogram().red()[255]);
                assertEquals(0, hp.currentHistogram().blue()[192]);

                // Pixel mutation updates histogram
                PixelImage before = ((RasterLayer) doc.layer(0)).pixels().copyRegion(new Rect(0, 0, 12, 24));
                PixelImage after = new PixelImage(12, 24);
                Arrays.fill(after.data(), 0xFF00FF00);
                context.activeSession().history().execute(
                        new PixelPatchEdit("Green", doc.layer(0).id(), new Rect(0, 0, 12, 24), before, after));
                hp.refreshNow();
                assertEquals(288, hp.currentHistogram().green()[255]);
                assertEquals(0, hp.currentHistogram().red()[255]);

                // Closing session clears back to "No document"
                context.closeSession(context.activeSession());
                assertTrue(hp.placeholderLabel().isVisible());
                assertTrue(hp.modeCombo().isDisabled());
                assertEquals("—", hp.pixelCountLabel().getText());
            });
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    @Test
    void filterDialogBuildsControlsDynamicallyPreviewsResetsCancelsAppliesAndBlendsFeatheredSelection()
            throws Exception {
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            AtomicReference<FilterPreviewSession<BrightnessContrastFilter.Params>> sessionRef =
                    new AtomicReference<>();
            AtomicReference<FilterDialog<BrightnessContrastFilter.Params>> dialogRef =
                    new AtomicReference<>();
            AtomicReference<int[]> origSnapshotRef = new AtomicReference<>();

            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);

                // Verify dynamic ParamSpec dialog creation across DoubleRange, IntRange, Choice, Bool
                Document doc = new Document(32, 32);
                PixelImage img = new PixelImage(32, 32);
                for (int y = 0; y < 32; y++) {
                    for (int x = 0; x < 32; x++) {
                        img.data()[y * 32 + x] = x < 16 ? 0xFF204080 : 0xFF805030;
                    }
                }
                origSnapshotRef.set(img.data().clone());
                RasterLayer layer = new RasterLayer("Base", img);
                doc.addLayer(0, layer);
                doc.setActiveLayerId(layer.id());

                Selection feathered = SelectionShapes.ellipse(32, 32, new Rect(6, 6, 20, 20), 2.0);
                doc.setSelection(feathered);

                DocumentSession docSession = new DocumentSession(doc, "FilterDoc");
                context.addAndActivateSession(docSession);
                CanvasView canvas = mw.activeCanvasView();
                canvas.resize(400, 300);
                canvas.layout();
                canvas.renderNow();

                FilterRegistry reg = context.filterRegistry();

                // Verify Choice + IntRange + DoubleRange controls on RadialBlurFilter
                FilterRegistry.Entry<?> radialEntry = reg.findById(RadialBlurFilter.ID).orElseThrow();
                FilterPreviewSession<?> radialPreview = createPreviewSession(context, docSession, radialEntry, layer, feathered);
                FilterDialog<?> radialDlg = new FilterDialog<>(null, radialPreview);
                assertTrue(radialDlg.controlForParam("mode") instanceof ComboBox<?>);
                assertTrue(radialDlg.controlForParam("amount") instanceof Slider);
                assertTrue(radialDlg.controlForParam("centerX") instanceof Slider);
                radialPreview.cancelAndDispose();

                // Verify Bool + 9 DoubleRange controls on ColorBalanceFilter
                FilterRegistry.Entry<?> balanceEntry = reg.findById(ColorBalanceFilter.ID).orElseThrow();
                FilterPreviewSession<?> balancePreview = createPreviewSession(context, docSession, balanceEntry, layer, feathered);
                FilterDialog<?> balanceDlg = new FilterDialog<>(null, balancePreview);
                assertTrue(balanceDlg.controlForParam("preserveLuminosity") instanceof CheckBox);
                balancePreview.cancelAndDispose();

                // Verify IntRange on PixelateFilter
                FilterRegistry.Entry<?> pixEntry = reg.findById(PixelateFilter.ID).orElseThrow();
                FilterPreviewSession<?> pixPreview = createPreviewSession(context, docSession, pixEntry, layer, feathered);
                FilterDialog<?> pixDlg = new FilterDialog<>(null, pixPreview);
                Slider blockSlider = (Slider) pixDlg.controlForParam("blockSize");
                blockSlider.setValue(18.0);
                assertEquals("18", pixDlg.valueLabelForParam("blockSize").getText());
                pixPreview.cancelAndDispose();

                // Interactive live preview + Reset + Preview toggle + Cancel on Brightness/Contrast
                @SuppressWarnings("unchecked")
                FilterRegistry.Entry<BrightnessContrastFilter.Params> bcEntry =
                        (FilterRegistry.Entry<BrightnessContrastFilter.Params>)
                                reg.findById(BrightnessContrastFilter.ID).orElseThrow();
                FilterPreviewSession<BrightnessContrastFilter.Params> bcPreview =
                        createPreviewSession(context, docSession, bcEntry, layer, feathered);
                sessionRef.set(bcPreview);

                FilterDialog<BrightnessContrastFilter.Params> bcDlg = new FilterDialog<>(null, bcPreview);
                dialogRef.set(bcDlg);

                Slider brightnessSlider = (Slider) bcDlg.controlForParam("brightness");
                brightnessSlider.setValue(0.5);
                assertEquals(0.5, bcDlg.currentParams().brightness(), 1e-6);
            });

            waitUntilFx(() -> sessionRef.get().isPreviewApplied() && !sessionRef.get().isPreviewBusy());

            runOnFxAndWait(() -> {
                DocumentSession docSession = context.activeSession();
                RasterLayer layer = (RasterLayer) docSession.document().layer(0);
                Selection feathered = docSession.document().selection();
                mwRenderIfPresent(windowRef.get());

                // Center inside selection brightened; outside unchanged; feathered border has soft edge
                int centerBefore = origSnapshotRef.get()[16 * 32 + 16];
                int centerAfter = layer.pixels().data()[16 * 32 + 16];
                assertTrue(((centerAfter >>> 16) & 0xFF) > ((centerBefore >>> 16) & 0xFF));
                assertEquals(origSnapshotRef.get()[0], layer.pixels().data()[0]);

                int edgeIdx = 16 * 32 + 6;
                int edgeCov = feathered.coverage(6, 16);
                assertTrue(edgeCov > 0 && edgeCov < 255);
                int edgeOrigR = (origSnapshotRef.get()[edgeIdx] >>> 16) & 0xFF;
                int edgePreviewR = (layer.pixels().data()[edgeIdx] >>> 16) & 0xFF;
                int fullBrightR = (centerAfter >>> 16) & 0xFF;
                assertTrue(edgePreviewR > edgeOrigR && edgePreviewR < fullBrightR,
                        "Expected feathered edge interpolation between " + edgeOrigR + " and " + fullBrightR);

                // Uncheck Preview restores exact original pixels
                FilterDialog<BrightnessContrastFilter.Params> bcDlg = dialogRef.get();
                bcDlg.previewCheckBox().setSelected(false);
                assertArrayEquals(origSnapshotRef.get(), layer.pixels().data());

                // Reset restores default parameter values
                bcDlg.resetButton().fire();
                assertEquals(0.0, bcDlg.currentParams().brightness(), 1e-6);
                assertEquals(0.0, bcDlg.currentParams().contrast(), 1e-6);

                // Re-enable preview with non-zero brightness, then Cancel -> restores exact original & 0 history
                bcDlg.previewCheckBox().setSelected(true);
                ((Slider) bcDlg.controlForParam("brightness")).setValue(0.4);
            });

            waitUntilFx(() -> sessionRef.get().isPreviewApplied() && !sessionRef.get().isPreviewBusy());

            runOnFxAndWait(() -> {
                DocumentSession docSession = context.activeSession();
                RasterLayer layer = (RasterLayer) docSession.document().layer(0);
                dialogRef.get().cancelButton().fire();
                assertArrayEquals(origSnapshotRef.get(), layer.pixels().data());
                assertEquals(0, docSession.history().size());

                // Apply through EditorActions + StubPrompter -> executes ONE PixelPatchEdit undoable to exact original
                prompter.filterResponder = session ->
                        Optional.of(new BrightnessContrastFilter.Params(0.5, 0.2));
                windowRef.get().actions().applyFilterById(BrightnessContrastFilter.ID);
            });

            waitUntilFx(() -> context.activeSession().history().size() == 1
                    && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                MainWindow mw = windowRef.get();
                DocumentSession docSession = context.activeSession();
                RasterLayer layer = (RasterLayer) docSession.document().layer(0);
                assertEquals("Brightness / Contrast", docSession.history().entries().get(0).label());

                int[] committed = layer.pixels().data().clone();
                assertNotEquals(origSnapshotRef.get()[16 * 32 + 16], committed[16 * 32 + 16]);
                assertEquals(origSnapshotRef.get()[0], committed[0]);

                mw.actions().undo();
                assertArrayEquals(origSnapshotRef.get(), layer.pixels().data());

                mw.actions().redo();
                assertArrayEquals(committed, layer.pixels().data());

                // Verify Dialog.show() + Apply button fires resultConverter and returns non-null params
                @SuppressWarnings("unchecked")
                FilterRegistry.Entry<BrightnessContrastFilter.Params> bcEntry =
                        (FilterRegistry.Entry<BrightnessContrastFilter.Params>)
                                context.filterRegistry().findById(BrightnessContrastFilter.ID).orElseThrow();
                FilterPreviewSession<BrightnessContrastFilter.Params> shownSession =
                        createPreviewSession(context, docSession, bcEntry, layer, null);
                FilterDialog<BrightnessContrastFilter.Params> shownDlg =
                        new FilterDialog<>(mw.getScene().getWindow(), shownSession);
                shownDlg.show();
                ((Slider) shownDlg.controlForParam("brightness")).setValue(0.25);
                shownDlg.applyButton().fire();
                assertNotNull(shownDlg.getResult());
                assertEquals(0.25, shownDlg.getResult().brightness(), 1e-6);
                shownSession.cancelAndDispose();
            });
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    @Test
    void gaussianBlurOnTransparentLayerHasZeroDarkHaloInPreviewAndCommit() throws Exception {
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            AtomicReference<FilterPreviewSession<GaussianBlurFilter.Params>> previewRef =
                    new AtomicReference<>();
            AtomicReference<int[]> origRef = new AtomicReference<>();

            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);

                Document doc = new Document(32, 32);
                PixelImage img = new PixelImage(32, 32);
                for (int y = 10; y < 22; y++) {
                    for (int x = 10; x < 22; x++) {
                        img.data()[y * 32 + x] = 0xFFFF0000;
                    }
                }
                origRef.set(img.data().clone());
                RasterLayer layer = new RasterLayer("RedSquare", img);
                doc.addLayer(0, layer);
                doc.setActiveLayerId(layer.id());
                DocumentSession docSession = new DocumentSession(doc, "HaloDoc");
                context.addAndActivateSession(docSession);

                @SuppressWarnings("unchecked")
                FilterRegistry.Entry<GaussianBlurFilter.Params> blurEntry =
                        (FilterRegistry.Entry<GaussianBlurFilter.Params>)
                                context.filterRegistry().findById(GaussianBlurFilter.ID).orElseThrow();
                FilterPreviewSession<GaussianBlurFilter.Params> session =
                        createPreviewSession(context, docSession, blurEntry, layer, null);
                previewRef.set(session);
                session.previewNow(new GaussianBlurFilter.Params(2.0));
            });

            waitUntilFx(() -> previewRef.get().isPreviewApplied() && !previewRef.get().isPreviewBusy());

            runOnFxAndWait(() -> {
                RasterLayer layer = (RasterLayer) context.activeSession().document().layer(0);
                assertNoDarkHaloAroundPureRed(layer.pixels());
                previewRef.get().cancelAndDispose();
                assertArrayEquals(origRef.get(), layer.pixels().data());

                prompter.filterResponder = s -> Optional.of(new GaussianBlurFilter.Params(2.0));
                windowRef.get().actions().applyFilterById(GaussianBlurFilter.ID);
            });

            waitUntilFx(() -> context.activeSession().history().size() == 1
                    && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                RasterLayer layer = (RasterLayer) context.activeSession().document().layer(0);
                assertNoDarkHaloAroundPureRed(layer.pixels());
                windowRef.get().actions().undo();
                assertArrayEquals(origRef.get(), layer.pixels().data());
            });
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    @Test
    void twelveMegapixelDownscaledPreviewAndSlowFilterTaskRunnerCancellationWorkCleanly()
            throws Exception {
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            AtomicReference<FilterPreviewSession<GaussianBlurFilter.Params>> previewRef =
                    new AtomicReference<>();
            AtomicReference<RasterLayer> bigLayerRef = new AtomicReference<>();

            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);

                // 12 MP (4000 x 3000) document -> preview downscales to 960 x 720
                Document bigDoc = new Document(4000, 3000);
                PixelImage bigImg = new PixelImage(4000, 3000);
                int[] data = bigImg.data();
                Arrays.fill(data, 0xFF336699);
                for (int y = 1000; y < 2000; y++) {
                    Arrays.fill(data, y * 4000 + 1500, y * 4000 + 2500, 0xFFFF8800);
                }
                RasterLayer bigLayer = new RasterLayer("Photo12MP", bigImg);
                bigLayerRef.set(bigLayer);
                bigDoc.addLayer(0, bigLayer);
                bigDoc.setActiveLayerId(bigLayer.id());
                DocumentSession bigSession = new DocumentSession(bigDoc, "BigPhoto");
                context.addAndActivateSession(bigSession);

                @SuppressWarnings("unchecked")
                FilterRegistry.Entry<GaussianBlurFilter.Params> blurEntry =
                        (FilterRegistry.Entry<GaussianBlurFilter.Params>)
                                context.filterRegistry().findById(GaussianBlurFilter.ID).orElseThrow();
                FilterPreviewSession<GaussianBlurFilter.Params> preview =
                        createPreviewSession(context, bigSession, blurEntry, bigLayer, null);
                previewRef.set(preview);

                assertTrue(preview.isDownscaledPreview());
                assertEquals(960, preview.previewWidth());
                assertEquals(720, preview.previewHeight());
                assertEquals(0.24, preview.previewScale(), 1e-6);
                assertEquals(2.4, blurEntry.scaleForPreview(new GaussianBlurFilter.Params(10.0), preview.previewScale()).sigma(), 1e-6);

                preview.previewNow(new GaussianBlurFilter.Params(10.0));
            });

            waitUntilFx(() -> previewRef.get().isPreviewApplied() && !previewRef.get().isPreviewBusy());

            runOnFxAndWait(() -> {
                RasterLayer bigLayer = bigLayerRef.get();
                assertEquals(4000, bigLayer.pixels().width());
                assertEquals(3000, bigLayer.pixels().height());
                assertEquals(0xFF336699, bigLayer.pixels().data()[0]);

                previewRef.get().cancelAndDispose();
                assertEquals(0xFFFF8800, bigLayer.pixels().data()[1500 * 4000 + 2000]);
                assertEquals(0, context.activeSession().history().size());
            });

            // Test TaskRunner cancellation while a slow filter is running
            CountDownLatch slowStarted = new CountDownLatch(1);
            Filter<ParamSpec.NoParams> slowFilter = new Filter<>() {
                @Override
                public String id() {
                    return "test.slow";
                }

                @Override
                public String displayName() {
                    return "Slow Test Filter";
                }

                @Override
                public ParamSpec.NoParams defaults() {
                    return ParamSpec.NoParams.INSTANCE;
                }

                @Override
                public PixelImage apply(PixelImage src, ParamSpec.NoParams params, CancelToken token) {
                    slowStarted.countDown();
                    while (true) {
                        token.throwIfCancelled();
                        try {
                            Thread.sleep(5);
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            token.throwIfCancelled();
                        }
                    }
                }
            };
            FilterRegistry.Entry<ParamSpec.NoParams> slowEntry = new FilterRegistry.Entry<>(
                    slowFilter,
                    FilterRegistry.Category.EFFECTS,
                    FilterRegistry.UiKind.IMMEDIATE,
                    List.of(),
                    FilterRegistry.ParamCodec.NONE,
                    "");

            AtomicReference<int[]> smallOrigRef = new AtomicReference<>();
            runOnFxAndWait(() -> {
                Document smallDoc = new Document(16, 16);
                PixelImage smallImg = new PixelImage(16, 16);
                Arrays.fill(smallImg.data(), 0xFF445566);
                smallOrigRef.set(smallImg.data().clone());
                RasterLayer smallLayer = new RasterLayer("Small", smallImg);
                smallDoc.addLayer(0, smallLayer);
                smallDoc.setActiveLayerId(smallLayer.id());
                context.addAndActivateSession(new DocumentSession(smallDoc, "CancelSlow"));

                windowRef.get().actions().applyFilter(slowEntry);
            });

            assertTrue(slowStarted.await(5, TimeUnit.SECONDS), "Slow filter did not start");
            runOnFxAndWait(() -> context.taskRunner().cancelCurrent());
            waitUntilFx(() -> !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                DocumentSession active = context.activeSession();
                assertEquals(0, active.history().size());
                assertArrayEquals(smallOrigRef.get(), ((RasterLayer) active.document().layer(0)).pixels().data());
            });
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    @Test
    void levelsAndCurvesDialogsRenderGraphsUpdatePerChannelAndCommitUndoableEdits()
            throws Exception {
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            AtomicReference<int[]> origRef = new AtomicReference<>();
            AtomicReference<FilterPreviewSession<LevelsParams>> levelsSessionRef = new AtomicReference<>();
            AtomicReference<LevelsDialog> levelsDlgRef = new AtomicReference<>();
            AtomicReference<FilterPreviewSession<CurvesParams>> curvesSessionRef = new AtomicReference<>();
            AtomicReference<CurvesDialog> curvesDlgRef = new AtomicReference<>();

            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);

                Document doc = new Document(20, 20);
                PixelImage img = new PixelImage(20, 20);
                for (int y = 0; y < 20; y++) {
                    for (int x = 0; x < 20; x++) {
                        int v = 40 + x * 8;
                        img.data()[y * 20 + x] = 0xFF000000 | (v << 16) | ((v / 2) << 8) | (255 - v);
                    }
                }
                origRef.set(img.data().clone());
                RasterLayer layer = new RasterLayer("Tone", img);
                doc.addLayer(0, layer);
                doc.setActiveLayerId(layer.id());
                DocumentSession docSession = new DocumentSession(doc, "ToneDoc");
                context.addAndActivateSession(docSession);

                @SuppressWarnings("unchecked")
                FilterRegistry.Entry<LevelsParams> levelsEntry =
                        (FilterRegistry.Entry<LevelsParams>)
                                context.filterRegistry().findById(LevelsFilter.ID).orElseThrow();
                FilterPreviewSession<LevelsParams> lvSession =
                        createPreviewSession(context, docSession, levelsEntry, layer, null);
                levelsSessionRef.set(lvSession);
                LevelsDialog lvDlg = new LevelsDialog(null, lvSession);
                levelsDlgRef.set(lvDlg);

                assertEquals(400, lvDlg.sourceHistogram().pixelCount());
                assertTrue(hasNonUniformCanvasPixels(lvDlg.histogramCanvas()));
                assertTrue(hasNonUniformCanvasPixels(lvDlg.outputRampCanvas()));

                // Drag gamma handle left to t = 0.25 on default 0..255 span -> gamma = 2.0
                lvDlg.getDialogPane().applyCss();
                lvDlg.getDialogPane().layout();
                double plotW = 304.0 - 16.0;
                double gammaStartX = 8.0 + 0.5 * plotW;
                double gammaLeftX = 8.0 + 0.25 * plotW;
                javafx.geometry.Point2D startScene = lvDlg.histogramCanvas().localToScene(gammaStartX, 120);
                javafx.geometry.Point2D leftScene = lvDlg.histogramCanvas().localToScene(gammaLeftX, 120);
                lvDlg.histogramCanvas().fireEvent(new MouseEvent(
                        MouseEvent.MOUSE_PRESSED, startScene.getX(), startScene.getY(),
                        startScene.getX(), startScene.getY(),
                        MouseButton.PRIMARY, 1, false, false, false, false,
                        true, false, false, false, false, false, null));
                lvDlg.histogramCanvas().fireEvent(new MouseEvent(
                        MouseEvent.MOUSE_DRAGGED, leftScene.getX(), leftScene.getY(),
                        leftScene.getX(), leftScene.getY(),
                        MouseButton.PRIMARY, 1, false, false, false, false,
                        true, false, false, false, false, false, null));
                lvDlg.histogramCanvas().fireEvent(new MouseEvent(
                        MouseEvent.MOUSE_RELEASED, leftScene.getX(), leftScene.getY(),
                        leftScene.getX(), leftScene.getY(),
                        MouseButton.PRIMARY, 1, false, false, false, false,
                        false, false, false, false, false, false, null));
                assertEquals(2.0, lvDlg.currentParams().master().gamma(), 0.05);

                // Master channel + enforce inBlack < inWhite
                lvDlg.inBlackSlider().setValue(40);
                lvDlg.gammaSlider().setValue(1.4);
                lvDlg.inWhiteSlider().setValue(220);
                lvDlg.inBlackSlider().setValue(250);
                assertTrue(lvDlg.inWhiteSlider().getValue() > 250);
                lvDlg.inBlackSlider().setValue(30);
                lvDlg.inWhiteSlider().setValue(220);

                // Per-channel Red adjustments retained independently
                lvDlg.channelCombo().getSelectionModel().select(LevelsParams.CurveChannel.RED);
                lvDlg.outBlackSlider().setValue(15);
                lvDlg.outWhiteSlider().setValue(235);
                assertEquals(30, lvDlg.currentParams().master().inBlack());
                assertEquals(15, lvDlg.currentParams().red().outBlack());
                assertEquals(235, lvDlg.currentParams().red().outWhite());
            });

            waitUntilFx(() -> levelsSessionRef.get().isPreviewApplied() && !levelsSessionRef.get().isPreviewBusy());

            runOnFxAndWait(() -> {
                LevelsDialog lvDlg = levelsDlgRef.get();
                RasterLayer layer = (RasterLayer) context.activeSession().document().layer(0);
                assertFalse(Arrays.equals(origRef.get(), layer.pixels().data()));

                lvDlg.resetButton().fire();
                assertEquals(LevelsParams.defaults(), lvDlg.currentParams());
                lvDlg.inBlackSlider().setValue(25);
                lvDlg.cancelButton().fire();
                assertArrayEquals(origRef.get(), layer.pixels().data());
                assertEquals(0, context.activeSession().history().size());

                LevelsParams chosenLevels = new LevelsParams(
                        new LevelsParams.ChannelLevels(25, 1.3, 230, 5, 250),
                        new LevelsParams.ChannelLevels(0, 1.0, 255, 10, 240),
                        LevelsParams.ChannelLevels.identity(),
                        LevelsParams.ChannelLevels.identity());
                prompter.filterResponder = s -> Optional.of(chosenLevels);
                windowRef.get().actions().applyFilterById(LevelsFilter.ID);
            });

            waitUntilFx(() -> context.activeSession().history().size() == 1
                    && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                DocumentSession docSession = context.activeSession();
                RasterLayer layer = (RasterLayer) docSession.document().layer(0);
                assertFalse(Arrays.equals(origRef.get(), layer.pixels().data()));
                windowRef.get().actions().undo();
                assertArrayEquals(origRef.get(), layer.pixels().data());

                // CurvesDialog test
                @SuppressWarnings("unchecked")
                FilterRegistry.Entry<CurvesParams> curvesEntry =
                        (FilterRegistry.Entry<CurvesParams>)
                                context.filterRegistry().findById(CurvesFilter.ID).orElseThrow();
                FilterPreviewSession<CurvesParams> cvSession =
                        createPreviewSession(context, docSession, curvesEntry, layer, null);
                curvesSessionRef.set(cvSession);
                CurvesDialog cvDlg = new CurvesDialog(null, cvSession);
                curvesDlgRef.set(cvDlg);

                assertEquals(256, (int) cvDlg.curveCanvas().getWidth());
                assertEquals(256, (int) cvDlg.curveCanvas().getHeight());

                cvDlg.addOrUpdatePoint(128, 192);
                assertEquals(3, cvDlg.currentParams().master().size());
                int[] masterLut = CurvesFilter.buildCurveLut(cvDlg.currentParams().master());
                assertEquals(192, masterLut[128]);

                // Per-channel Green curve
                cvDlg.channelCombo().getSelectionModel().select(LevelsParams.CurveChannel.GREEN);
                cvDlg.addOrUpdatePoint(100, 150);
                assertEquals(3, cvDlg.currentParams().master().size());
                assertEquals(3, cvDlg.currentParams().green().size());

                // Remove interior point restores 2 endpoints
                cvDlg.removePoint(1);
                assertEquals(2, cvDlg.currentParams().green().size());

                // Re-add on master via mouse click on canvas at (96, 255 - 160)
                cvDlg.channelCombo().getSelectionModel().select(LevelsParams.CurveChannel.RGB);
                cvDlg.curveCanvas().fireEvent(new MouseEvent(
                        MouseEvent.MOUSE_PRESSED, 96, 255 - 160, 96, 255 - 160,
                        MouseButton.PRIMARY, 1, false, false, false, false,
                        true, false, false, false, false, false, null));
                cvDlg.curveCanvas().fireEvent(new MouseEvent(
                        MouseEvent.MOUSE_RELEASED, 96, 255 - 160, 96, 255 - 160,
                        MouseButton.PRIMARY, 1, false, false, false, false,
                        false, false, false, false, false, false, null));
                assertEquals(4, cvDlg.currentParams().master().size());
            });

            waitUntilFx(() -> curvesSessionRef.get().isPreviewApplied() && !curvesSessionRef.get().isPreviewBusy());

            runOnFxAndWait(() -> {
                CurvesDialog cvDlg = curvesDlgRef.get();
                RasterLayer layer = (RasterLayer) context.activeSession().document().layer(0);
                cvDlg.resetButton().fire();
                assertEquals(CurvesParams.defaults(), cvDlg.currentParams());
                cvDlg.cancelButton().fire();
                assertArrayEquals(origRef.get(), layer.pixels().data());

                CurvesParams chosenCurves = CurvesParams.defaults().withChannel(
                        LevelsParams.CurveChannel.RGB,
                        List.of(
                                new CurvesParams.ControlPoint(0, 0),
                                new CurvesParams.ControlPoint(128, 192),
                                new CurvesParams.ControlPoint(255, 255)));
                prompter.filterResponder = s -> Optional.of(chosenCurves);
                windowRef.get().actions().applyFilterById(CurvesFilter.ID);
            });

            waitUntilFx(() -> context.activeSession().history().currentIndex() == 1
                    && "Curves".equals(context.activeSession().history().entries().get(0).label())
                    && !context.taskRunner().isRunning());

            runOnFxAndWait(() -> {
                RasterLayer layer = (RasterLayer) context.activeSession().document().layer(0);
                assertFalse(Arrays.equals(origRef.get(), layer.pixels().data()));
                windowRef.get().actions().undo();
                assertArrayEquals(origRef.get(), layer.pixels().data());
            });
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    @Test
    void menusBuiltDynamicallyFromRegistryDisableStatesImmediateFiltersAndShortcuts()
            throws Exception {
        EditorContext context = new EditorContext();
        StubPrompter prompter = new StubPrompter();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();

        try {
            AtomicReference<List<String>> invokedFilterIds = new AtomicReference<>(new ArrayList<>());
            AtomicReference<int[]> origRef = new AtomicReference<>();

            runOnFxAndWait(() -> {
                MainWindow mw = new MainWindow(context, prompter);
                windowRef.set(mw);
                new Scene(mw, 1100, 700);

                Menu adjustmentsMenu = findMenu(mw, "Adjustments");
                Menu filterMenu = findMenu(mw, "Filter");

                List<MenuItem> allFilterItems = new ArrayList<>();
                collectLeafMenuItems(adjustmentsMenu, allFilterItems);
                collectLeafMenuItems(filterMenu, allFilterItems);
                assertEquals(context.filterRegistry().entries().size(), allFilterItems.size());
                assertEquals(23, allFilterItems.size());

                // With no document open, all filter menu items are disabled
                assertTrue(allFilterItems.stream().allMatch(MenuItem::isDisable));

                Document doc = new Document(12, 12);
                PixelImage img = new PixelImage(12, 12);
                Arrays.fill(img.data(), 0xFF204060);
                origRef.set(img.data().clone());
                RasterLayer layer = new RasterLayer("Layer", img);
                doc.addLayer(0, layer);
                doc.setActiveLayerId(layer.id());
                DocumentSession session = new DocumentSession(doc, "MenuDoc");
                context.addAndActivateSession(session);
                CanvasView canvas = mw.activeCanvasView();

                assertTrue(allFilterItems.stream().noneMatch(MenuItem::isDisable));

                // Locked layer disables all filter items and refuses action with status message
                session.history().execute(LayerPropertyEdit.locked(layer.id(), false, true));
                assertTrue(allFilterItems.stream().allMatch(MenuItem::isDisable));
                mw.actions().applyFilterById(InvertFilter.ID);
                assertTrue(context.statusMessage().toLowerCase().contains("locked"));
                session.history().undo();
                assertTrue(allFilterItems.stream().noneMatch(MenuItem::isDisable));

                // Hidden layer disables all filter items
                session.history().execute(LayerPropertyEdit.visibility(layer.id(), true, false));
                assertTrue(allFilterItems.stream().allMatch(MenuItem::isDisable));
                session.history().undo();

                // Empty selection disables all filter items and refuses action
                Selection emptySel = Selection.empty(12, 12);
                session.history().execute(new SelectionEdit("Empty", null, emptySel));
                assertTrue(allFilterItems.stream().allMatch(MenuItem::isDisable));
                mw.actions().applyFilterById(InvertFilter.ID);
                assertTrue(context.statusMessage().toLowerCase().contains("empty"));
                session.history().undo();
                assertTrue(allFilterItems.stream().noneMatch(MenuItem::isDisable));

                // TextField suppresses Ctrl+L, Ctrl+M, Ctrl+U, Ctrl+I (both direct & live Scene accelerator)
                TextField textField = new TextField("abc");
                ((VBox) mw.getTop()).getChildren().add(textField);
                assertFalse(Shortcuts.handleKeyPressed(shortcutKey(textField, KeyCode.L), textField, mw.actions(), canvas));
                assertFalse(Shortcuts.handleKeyPressed(shortcutKey(textField, KeyCode.M), textField, mw.actions(), canvas));
                assertFalse(Shortcuts.handleKeyPressed(shortcutKey(textField, KeyCode.U), textField, mw.actions(), canvas));
                assertFalse(Shortcuts.handleKeyPressed(shortcutKey(textField, KeyCode.I), textField, mw.actions(), canvas));

                prompter.filterResponder = s -> {
                    invokedFilterIds.get().add(s.entry().id());
                    return Optional.empty();
                };
                textField.requestFocus();
                javafx.event.Event.fireEvent(textField, shortcutKey(textField, KeyCode.L));
                javafx.event.Event.fireEvent(textField, shortcutKey(textField, KeyCode.M));
                javafx.event.Event.fireEvent(textField, shortcutKey(textField, KeyCode.U));
                javafx.event.Event.fireEvent(textField, shortcutKey(textField, KeyCode.I));
                assertTrue(invokedFilterIds.get().isEmpty());
                assertArrayEquals(origRef.get(), layer.pixels().data());

                // Ctrl+L, Ctrl+M, Ctrl+U open corresponding filter dialogs via prompter
                assertTrue(Shortcuts.handleKeyPressed(shortcutKey(canvas, KeyCode.L), canvas, mw.actions(), canvas));
                assertTrue(Shortcuts.handleKeyPressed(shortcutKey(canvas, KeyCode.M), canvas, mw.actions(), canvas));
                assertTrue(Shortcuts.handleKeyPressed(shortcutKey(canvas, KeyCode.U), canvas, mw.actions(), canvas));
                assertEquals(
                        List.of(LevelsFilter.ID, CurvesFilter.ID, HueSaturationFilter.ID),
                        invokedFilterIds.get());

                // Ctrl+I runs IMMEDIATE Invert asynchronously
                assertTrue(Shortcuts.handleKeyPressed(shortcutKey(canvas, KeyCode.I), canvas, mw.actions(), canvas));
            });

            waitUntilFx(() -> !context.taskRunner().isRunning()
                    && ((RasterLayer) context.activeSession().document().layer(0)).pixels().data()[0] == 0xFFDFBF9F);

            runOnFxAndWait(() -> {
                RasterLayer layer = (RasterLayer) context.activeSession().document().layer(0);
                assertEquals(0xFFDFBF9F, layer.pixels().data()[0]);
                windowRef.get().actions().undo();
                assertArrayEquals(origRef.get(), layer.pixels().data());

                // Also verify IMMEDIATE Grayscale and EdgeDetect execute and undo cleanly
                windowRef.get().actions().applyFilterById(GrayscaleFilter.ID);
            });

            waitUntilFx(() -> !context.taskRunner().isRunning()
                    && context.activeSession().history().currentIndex() == 1
                    && "Grayscale".equals(context.activeSession().history().entries().get(0).label()));

            runOnFxAndWait(() -> {
                RasterLayer layer = (RasterLayer) context.activeSession().document().layer(0);
                assertNotEquals(origRef.get()[0], layer.pixels().data()[0]);
                windowRef.get().actions().undo();
                assertArrayEquals(origRef.get(), layer.pixels().data());

                windowRef.get().actions().applyFilterById(EdgeDetectFilter.ID);
            });

            waitUntilFx(() -> !context.taskRunner().isRunning()
                    && context.activeSession().history().currentIndex() == 1
                    && "Edge Detect".equals(context.activeSession().history().entries().get(0).label()));

            runOnFxAndWait(() -> {
                RasterLayer layer = (RasterLayer) context.activeSession().document().layer(0);
                // Uniform color has zero edges -> black opaque pixels
                assertEquals(0xFF000000, layer.pixels().data()[0]);
                windowRef.get().actions().undo();
                assertArrayEquals(origRef.get(), layer.pixels().data());
            });
        } finally {
            disposeMainWindow(context, windowRef);
        }
    }

    private static <P> FilterPreviewSession<P> createPreviewSession(
            EditorContext context,
            DocumentSession docSession,
            FilterRegistry.Entry<P> entry,
            RasterLayer layer,
            Selection docSel) {
        Selection localSel = docSel == null
                ? null
                : com.photonest.selection.SelectionOps.crop(
                        docSel,
                        new Rect(layer.offsetX(), layer.offsetY(), layer.pixels().width(), layer.pixels().height()));
        return new FilterPreviewSession<>(
                context,
                docSession,
                entry,
                layer,
                localSel,
                () -> null,
                new StubPrompter(),
                null);
    }

    private static void mwRenderIfPresent(MainWindow mw) {
        CanvasView cv = mw.activeCanvasView();
        if (cv != null) {
            cv.renderNow();
        }
    }

    private static void assertNoDarkHaloAroundPureRed(PixelImage img) {
        boolean foundPartialAlpha = false;
        for (int argb : img.data()) {
            int a = (argb >>> 24) & 0xFF;
            if (a > 0 && a < 255) {
                foundPartialAlpha = true;
                int r = (argb >>> 16) & 0xFF;
                int g = (argb >>> 8) & 0xFF;
                int b = argb & 0xFF;
                assertTrue(r >= 253, "Expected pure red without dark halo, got R=" + r + " at alpha=" + a);
                assertEquals(0, g);
                assertEquals(0, b);
            }
        }
        assertTrue(foundPartialAlpha, "Expected semi-transparent edge pixels after blur");
    }

    private static boolean hasNonUniformCanvasPixels(javafx.scene.canvas.Canvas canvas) {
        SnapshotParameters params = new SnapshotParameters();
        WritableImage snap = canvas.snapshot(params, null);
        PixelReader reader = snap.getPixelReader();
        int w = (int) snap.getWidth();
        int h = (int) snap.getHeight();
        int first = reader.getArgb(0, 0);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (reader.getArgb(x, y) != first) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Menu findMenu(MainWindow mw, String title) {
        return mw.menuBar().getMenus().stream()
                .filter(m -> title.equals(m.getText()))
                .findFirst()
                .orElseThrow();
    }

    private static void collectLeafMenuItems(Menu menu, List<MenuItem> out) {
        for (MenuItem item : menu.getItems()) {
            if (item instanceof Menu submenu) {
                collectLeafMenuItems(submenu, out);
            } else if (!(item instanceof javafx.scene.control.SeparatorMenuItem)) {
                out.add(item);
            }
        }
    }

    private static KeyEvent shortcutKey(javafx.scene.Node target, KeyCode code) {
        return new KeyEvent(
                target,
                target,
                KeyEvent.KEY_PRESSED,
                "",
                code.getName(),
                code,
                false,
                true,
                false,
                false);
    }

    private static void disposeMainWindow(EditorContext context, AtomicReference<MainWindow> ref)
            throws Exception {
        runOnFxAndWait(() -> {
            if (ref.get() != null) {
                ref.get().dispose();
            }
        });
        context.taskRunner().shutdown();
    }

    private static void runOnFxAndWait(ThrowingRunnable task) throws Exception {
        if (Platform.isFxApplicationThread()) {
            task.run();
            return;
        }
        CompletableFuture<Void> future = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                task.run();
                future.complete(null);
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        try {
            future.get(10, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) {
                throw ex;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new RuntimeException(cause);
        }
    }

    private static void waitUntilFx(FxBooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            AtomicBoolean result = new AtomicBoolean();
            runOnFxAndWait(() -> result.set(condition.get()));
            if (result.get()) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting for JavaFX condition");
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    @FunctionalInterface
    private interface FxBooleanSupplier {
        boolean get();
    }

    private static final class StubPrompter implements EditorActions.UiPrompter {

        Function<FilterPreviewSession<?>, Optional<?>> filterResponder = s -> Optional.empty();
        final List<String> errors = new ArrayList<>();

        @Override
        public Optional<NewDocumentDialog.Result> promptNewDocument(Window owner) {
            return Optional.empty();
        }

        @Override
        public List<Path> chooseOpenImages(Window owner, Path initialDirectory, boolean allowMultiple) {
            return List.of();
        }

        @Override
        public Optional<ExportDialog.Result> promptExport(
                Window owner,
                String defaultBaseName,
                Path initialDirectory,
                Path preselectedFile,
                ImageExporter.Format initialFormat,
                boolean saveNoticeVisible) {
            return Optional.empty();
        }

        @Override
        public EditorActions.UnsavedDecision promptUnsavedChanges(Window owner, String documentTitle) {
            return EditorActions.UnsavedDecision.CANCEL;
        }

        @Override
        public void showError(Window owner, String title, String header, String message) {
            errors.add(title + ": " + message);
        }

        @Override
        public void showAbout(Window owner) {}

        @Override
        @SuppressWarnings("unchecked")
        public <P> Optional<P> promptFilter(Window owner, FilterPreviewSession<P> session) {
            return (Optional<P>) filterResponder.apply(session);
        }
    }
}
