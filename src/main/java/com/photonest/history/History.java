package com.photonest.history;

import com.photonest.core.Document;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Undo/redo history stack enforcing a memory budget (default 25% of max heap) and step cap
 * (default 100 steps), always keeping at least the latest step when non-empty.
 */
public final class History {

    public static final int DEFAULT_MAX_STEPS = 100;

    private final Document document;
    private final long maxMemoryBytes;
    private final int maxSteps;
    private final List<Edit> entries = new ArrayList<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    private int cursor;
    private int savedCursor;
    private long usedBytes;

    public History(Document document) {
        this(document, Math.max(1L, Runtime.getRuntime().maxMemory() / 4L), DEFAULT_MAX_STEPS);
    }

    public History(Document document, long maxMemoryBytes, int maxSteps) {
        this.document = Objects.requireNonNull(document, "document");
        if (maxMemoryBytes <= 0) {
            throw new IllegalArgumentException("maxMemoryBytes must be positive: " + maxMemoryBytes);
        }
        if (maxSteps <= 0) {
            throw new IllegalArgumentException("maxSteps must be positive: " + maxSteps);
        }
        this.maxMemoryBytes = maxMemoryBytes;
        this.maxSteps = maxSteps;
    }

    /** Executes {@code edit}, pushes it onto the stack, and clears any redo branch. */
    public void execute(Edit edit) {
        Objects.requireNonNull(edit, "edit");
        edit.redo(document);
        recordApplied(edit);
    }

    /** Records an edit whose effects were already applied live to the document. */
    public void pushApplied(Edit edit) {
        Objects.requireNonNull(edit, "edit");
        recordApplied(edit);
    }

    public boolean canUndo() {
        return cursor > 0;
    }

    public boolean canRedo() {
        return cursor < entries.size();
    }

    public void undo() {
        if (!canUndo()) {
            return;
        }
        Edit edit = entries.get(cursor - 1);
        edit.undo(document);
        cursor--;
        notifyListeners();
    }

    public void redo() {
        if (!canRedo()) {
            return;
        }
        Edit edit = entries.get(cursor);
        edit.redo(document);
        cursor++;
        notifyListeners();
    }

    /** Moves through history until {@link #currentIndex()} equals {@code index}. */
    public void jumpTo(int index) {
        if (index < 0 || index > entries.size()) {
            throw new IllegalArgumentException("History index out of range: " + index + " (size " + entries.size() + ")");
        }
        if (index == cursor) {
            return;
        }
        while (cursor > index) {
            entries.get(cursor - 1).undo(document);
            cursor--;
        }
        while (cursor < index) {
            entries.get(cursor).redo(document);
            cursor++;
        }
        notifyListeners();
    }

    public int size() {
        return entries.size();
    }

    public int currentIndex() {
        return cursor;
    }

    public long memoryBytes() {
        return usedBytes;
    }

    public List<Edit> entries() {
        return Collections.unmodifiableList(entries);
    }

    /** True if the current position differs from the saved position or the saved state is unreachable. */
    public boolean isDirty() {
        return cursor != savedCursor;
    }

    public void markSaved() {
        savedCursor = cursor;
        notifyListeners();
    }

    public void addListener(Runnable listener) {
        Objects.requireNonNull(listener, "listener");
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    private void recordApplied(Edit edit) {
        if (cursor < entries.size()) {
            if (savedCursor > cursor) {
                savedCursor = -1;
            }
            for (int i = entries.size() - 1; i >= cursor; i--) {
                Edit removed = entries.remove(i);
                usedBytes -= Math.max(0L, removed.memoryBytes());
            }
        }
        entries.add(edit);
        usedBytes += Math.max(0L, edit.memoryBytes());
        cursor = entries.size();

        // Evict oldest steps when exceeding budget or step cap, always preserving the latest step.
        while (entries.size() > 1 && (entries.size() > maxSteps || usedBytes > maxMemoryBytes)) {
            Edit evicted = entries.remove(0);
            usedBytes -= Math.max(0L, evicted.memoryBytes());
            cursor--;
            if (savedCursor == 0) {
                savedCursor = -1;
            } else if (savedCursor > 0) {
                savedCursor--;
            }
        }
        notifyListeners();
    }

    private void notifyListeners() {
        for (Runnable listener : listeners) {
            listener.run();
        }
    }
}
