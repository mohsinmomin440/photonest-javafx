package com.photonest.history;

import com.photonest.core.Document;
import com.photonest.core.Guide;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Undoable edit replacing a document's guide list (used for adding or clearing guides).
 */
public final class GuidesEdit implements Edit {

    private final String label;
    private final List<Guide> oldGuides;
    private final List<Guide> newGuides;

    private GuidesEdit(String label, List<Guide> oldGuides, List<Guide> newGuides) {
        this.label = Objects.requireNonNull(label, "label");
        this.oldGuides = List.copyOf(oldGuides);
        this.newGuides = List.copyOf(newGuides);
    }

    public static GuidesEdit addGuide(Document doc, Guide guide) {
        Objects.requireNonNull(doc, "doc");
        Objects.requireNonNull(guide, "guide");
        List<Guide> next = new ArrayList<>(doc.guides().size() + 1);
        next.addAll(doc.guides());
        next.add(guide);
        return new GuidesEdit("Add Guide", doc.guides(), next);
    }

    public static GuidesEdit clearGuides(Document doc) {
        Objects.requireNonNull(doc, "doc");
        return new GuidesEdit("Clear Guides", doc.guides(), List.of());
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public void redo(Document doc) {
        doc.setGuides(newGuides);
        doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
    }

    @Override
    public void undo(Document doc) {
        doc.setGuides(oldGuides);
        doc.notifyChanged(doc.bounds(), Document.ChangeKind.PROPERTIES);
    }

    @Override
    public long memoryBytes() {
        return 64L + (long) (oldGuides.size() + newGuides.size()) * 24L;
    }
}
