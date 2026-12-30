package com.photonest.history;

import com.photonest.core.Document;
import com.photonest.core.Rect;
import com.photonest.core.Selection;
import java.util.Objects;

/**
 * Reversible {@link Edit} replacing {@link Document#selection()}.
 * Both {@code before} and {@code after} may be {@code null} ("everything selected")
 * or non-null {@link Selection} instances (including {@link Selection#empty(int, int)}).
 */
public final class SelectionEdit implements Edit {

    private final String label;
    private final Selection before;
    private final Selection after;
    private final long memoryBytes;

    public SelectionEdit(String label, Selection before, Selection after) {
        this.label = Objects.requireNonNull(label, "label");
        this.before = before;
        this.after = after;
        this.memoryBytes = 64L + maskBytes(before) + maskBytes(after);
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public void redo(Document doc) {
        Objects.requireNonNull(doc, "doc");
        doc.setSelection(after);
        doc.notifyChanged(dirtyRect(doc), Document.ChangeKind.SELECTION);
    }

    @Override
    public void undo(Document doc) {
        Objects.requireNonNull(doc, "doc");
        doc.setSelection(before);
        doc.notifyChanged(dirtyRect(doc), Document.ChangeKind.SELECTION);
    }

    @Override
    public long memoryBytes() {
        return memoryBytes;
    }

    private Rect dirtyRect(Document doc) {
        if (before == null || after == null) {
            return doc.bounds();
        }
        return before.bounds().union(after.bounds()).intersect(doc.bounds());
    }

    private static long maskBytes(Selection sel) {
        if (sel == null) {
            return 0L;
        }
        return (long) sel.width() * sel.height();
    }
}
