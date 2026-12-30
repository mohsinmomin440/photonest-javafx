package com.photonest.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Document;
import com.photonest.core.DocumentLimits;
import com.photonest.core.PhotonestException;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.history.Edit;
import com.photonest.tool.HandTool;
import com.photonest.tool.ToolOptions;
import com.photonest.tool.ToolRegistry;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class SessionAndLimitsTest {

    @Test
    void documentLimitsRejectsBadAndOversizedDimensions() {
        assertTrue(DocumentLimits.isValidDimensions(1920, 1080));
        assertTrue(DocumentLimits.isValidDimensions(8192, 4882));
        assertFalse(DocumentLimits.isValidDimensions(0, 10));
        assertFalse(DocumentLimits.isValidDimensions(10, 0));
        assertFalse(DocumentLimits.isValidDimensions(8193, 100));
        assertFalse(DocumentLimits.isValidDimensions(8192, 8192)); // 67M > 40M

        DocumentLimits.validateDimensions(8192, 4882);
        assertThrows(PhotonestException.class, () -> DocumentLimits.validateDimensions(0, 5));
        assertThrows(PhotonestException.class, () -> DocumentLimits.validateDimensions(8193, 10));
        assertThrows(PhotonestException.class, () -> DocumentLimits.validateDimensions(7000, 7000));
    }

    @Test
    void copyWithNewIdPreservesStateWithFreshUuid() {
        PixelImage img = new PixelImage(2, 2);
        img.data()[0] = 0xFF112233;
        RasterLayer original = new RasterLayer("Photo", img, 3, -4);
        RasterLayer copy = original.copyWithNewId();

        assertNotEquals(original.id(), copy.id());
        assertEquals(original.name(), copy.name());
        assertEquals(original.offsetX(), copy.offsetX());
        assertEquals(original.offsetY(), copy.offsetY());
        assertEquals(0xFF112233, copy.pixels().data()[0]);

        img.data()[0] = 0;
        assertEquals(0xFF112233, copy.pixels().data()[0]);
    }

    @Test
    void editorContextManagesSessionsRecentFilesAndZoomClamping() {
        TaskRunner runner = new TaskRunner(Runnable::run);
        EditorContext ctx = new EditorContext(runner);

        Document d1 = new Document(100, 100);
        Document d2 = new Document(200, 200);
        DocumentSession s1 = new DocumentSession(d1, ctx.nextUntitledName());
        DocumentSession s2 = new DocumentSession(d2, ctx.nextUntitledName());

        s1.setZoom(100.0);
        assertEquals(DocumentSession.MAX_ZOOM, s1.zoom());
        s1.setZoom(0.001);
        assertEquals(DocumentSession.MIN_ZOOM, s1.zoom());
        assertThrows(IllegalArgumentException.class, () -> s1.setZoom(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> s1.setZoom(Double.POSITIVE_INFINITY));

        ctx.addAndActivateSession(s1);
        ctx.addAndActivateSession(s2);
        assertEquals(2, ctx.sessions().size());
        assertSame(s2, ctx.activeSession());

        s2.history().execute(new DummyEdit("Test"));
        assertTrue(s2.isDirty());
        assertTrue(s2.canUndo());
        assertEquals("Test", s2.undoLabel());

        s2.history().undo();
        assertFalse(s2.isDirty());
        assertTrue(s2.canRedo());
        assertEquals("Test", s2.redoLabel());

        ctx.closeSession(s2);
        assertEquals(1, ctx.sessions().size());
        assertSame(s1, ctx.activeSession());

        ctx.closeSession(s1);
        assertTrue(ctx.sessions().isEmpty());
        assertNull(ctx.activeSession());

        ctx.addRecentFile(Path.of("a.png"));
        ctx.addRecentFile(Path.of("b.png"));
        ctx.addRecentFile(Path.of("a.png"));
        assertEquals(2, ctx.recentFiles().size());
        assertEquals(Path.of("a.png").toAbsolutePath().normalize(), ctx.recentFiles().get(0));

        ToolOptions opts = ctx.toolOptions();
        opts.setBrushSize(5.0);
        opts.stepBrushSize(true);
        assertEquals(6.0, opts.brushSize());
        opts.setBrushSize(9999.0);
        assertEquals(ToolOptions.MAX_BRUSH_SIZE, opts.brushSize());
        opts.setTolerance(500);
        assertEquals(255, opts.tolerance());
        assertThrows(IllegalArgumentException.class, () -> opts.setBrushOpacity(Double.NaN));

        ToolRegistry registry = ctx.toolRegistry();
        assertEquals(20, registry.entries().size());
        assertTrue(registry.findById("pen").isPresent());
        assertTrue(registry.findByShortcut("p").isPresent());
        assertTrue(registry.findById("move").isPresent());
        assertTrue(registry.findById("marquee").isPresent());
        assertTrue(registry.findById("lasso").isPresent());
        assertTrue(registry.findById("polygon_lasso").isPresent());
        assertTrue(registry.findById("magic_wand").isPresent());
        assertTrue(registry.findById("crop").isPresent());
        assertTrue(registry.findById("free_transform").isPresent());
        assertTrue(registry.findById(HandTool.ID).isPresent());
        assertTrue(registry.findById("brush").isPresent());
        assertTrue(registry.findById("eraser").isPresent());
        assertTrue(registry.findById("bucket").isPresent());
        assertTrue(registry.findById("gradient").isPresent());
        assertTrue(registry.findById("clone").isPresent());
        assertTrue(registry.findById("healing").isPresent());
        assertTrue(registry.findById("tone").isPresent());
        assertTrue(registry.findById("smudge").isPresent());
        assertTrue(registry.findById("shape").isPresent());
        assertTrue(registry.findById("text").isPresent());
        assertTrue(registry.findById("eyedropper").isPresent());
        assertTrue(registry.findByShortcut("v").isPresent());
        assertTrue(registry.findByShortcut("m").isPresent());
        assertTrue(registry.findByShortcut("l").isPresent());
        assertTrue(registry.findByShortcut("w").isPresent());
        assertTrue(registry.findByShortcut("c").isPresent());
        assertTrue(registry.findByShortcut("h").isPresent());
        assertTrue(registry.findByShortcut("b").isPresent());
        assertTrue(registry.findByShortcut("s").isPresent());
        assertTrue(registry.findByShortcut("j").isPresent());
        assertTrue(registry.findByShortcut("o").isPresent());
        assertTrue(registry.findByShortcut("u").isPresent());
        assertTrue(registry.findByShortcut("t").isPresent());
        assertEquals("brush", ctx.activeTool().id());
        runner.shutdown();
    }

    @Test
    void taskRunnerCompletesAndCancelsSafely() throws InterruptedException {
        TaskRunner runner = new TaskRunner(Runnable::run);
        try {
            CountDownLatch latch = new CountDownLatch(1);
            AtomicReference<String> result = new AtomicReference<>();
            runner.run(
                    "Compute",
                    (token, progress) -> {
                        progress.update(0.5, "Halfway");
                        return "done";
                    },
                    val -> {
                        result.set(val);
                        latch.countDown();
                    },
                    err -> latch.countDown());
            assertTrue(latch.await(3, TimeUnit.SECONDS));
            assertEquals("done", result.get());

            CountDownLatch errorLatch = new CountDownLatch(1);
            AtomicReference<Throwable> errRef = new AtomicReference<>();
            runner.run(
                    "Fail",
                    (token, progress) -> {
                        throw new PhotonestException("bad input");
                    },
                    val -> errorLatch.countDown(),
                    err -> {
                        errRef.set(err);
                        errorLatch.countDown();
                    });
            assertTrue(errorLatch.await(3, TimeUnit.SECONDS));
            assertTrue(errRef.get() instanceof PhotonestException);

            // TaskRunner.cancelCurrent cancels running tasks and prevents onSuccess/onError callbacks
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch finished = new CountDownLatch(1);
            AtomicReference<String> cancelledOutcome = new AtomicReference<>("none");
            runner.run(
                    "SlowTask",
                    (token, progress) -> {
                        started.countDown();
                        while (!token.isCancelled()) {
                            Thread.sleep(5);
                        }
                        token.throwIfCancelled();
                        return "unexpected";
                    },
                    val -> cancelledOutcome.set("success"),
                    err -> cancelledOutcome.set("error"));
            assertTrue(started.await(3, TimeUnit.SECONDS));
            runner.cancelCurrent();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (runner.isRunning() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertFalse(runner.isRunning());
            assertEquals("none", cancelledOutcome.get());
            finished.countDown();
        } finally {
            runner.shutdown();
        }
    }

    private record DummyEdit(String label) implements Edit {
        @Override
        public void redo(Document doc) {
            doc.notifyChanged(null, Document.ChangeKind.PROPERTIES);
        }

        @Override
        public void undo(Document doc) {
            doc.notifyChanged(null, Document.ChangeKind.PROPERTIES);
        }

        @Override
        public long memoryBytes() {
            return 0;
        }
    }
}
