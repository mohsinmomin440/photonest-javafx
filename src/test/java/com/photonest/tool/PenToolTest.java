package com.photonest.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.photonest.core.Document;
import com.photonest.core.PixelImage;
import com.photonest.core.RasterLayer;
import com.photonest.history.History;
import org.junit.jupiter.api.Test;

class PenToolTest {

    @Test
    void strokesBezierPathAndConvertsClosedPathToSelectionWithUndo() {
        Document doc = new Document(40, 40);
        PixelImage img = new PixelImage(40, 40);
        RasterLayer layer = new RasterLayer("Base", img);
        doc.addLayer(0, layer);
        doc.setActiveLayerId(layer.id());

        History history = new History(doc);
        ToolOptions options = new ToolOptions();
        options.setBrushSize(3.0);
        options.setBrushOpacity(1.0);
        ToolContext ctx = new ToolContext() {
            @Override
            public Document document() { return doc; }
            @Override
            public History history() { return history; }
            @Override
            public ToolOptions options() { return options; }
            @Override
            public int foregroundArgb() { return 0xFFFF0000; }
            @Override
            public int backgroundArgb() { return 0xFFFFFFFF; }
            @Override
            public void setForegroundArgb(int argb) {}
            @Override
            public void setBackgroundArgb(int argb) {}
            @Override
            public void reportStatus(String message) {}
            @Override
            public com.photonest.engine.Compositor compositor() { return new com.photonest.engine.Compositor(); }
        };

        PenTool pen = new PenTool();
        pen.onPress(new ToolEvent(5, 5, false, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        pen.onRelease(new ToolEvent(5, 5, false, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        pen.onPress(new ToolEvent(35, 35, false, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        pen.onRelease(new ToolEvent(35, 35, false, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        assertTrue(pen.overlay(ctx).size() > 2);

        pen.onKey(new ToolKey(ToolKey.Code.ENTER, false, false, false), ctx);
        assertEquals(0xFFFF0000, layer.pixels().data()[20 * 40 + 20]);
        history.undo();
        assertEquals(0, layer.pixels().data()[20 * 40 + 20]);

        pen.onPress(new ToolEvent(5, 5, false, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        pen.onRelease(new ToolEvent(5, 5, false, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        pen.onPress(new ToolEvent(35, 5, false, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        pen.onRelease(new ToolEvent(35, 5, false, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        pen.onPress(new ToolEvent(20, 35, false, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        pen.onRelease(new ToolEvent(20, 35, false, false, false, ToolEvent.Button.PRIMARY, 1), ctx);
        pen.onKey(new ToolKey(ToolKey.Code.ENTER, true, false, false), ctx);
        assertNotNull(doc.selection());
        history.undo();
        assertNull(doc.selection());
    }
}
