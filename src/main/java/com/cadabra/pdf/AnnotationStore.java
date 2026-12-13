package com.cadabra.pdf;

import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import java.util.ArrayList;
import java.util.List;

/**
 * The annotations the user has added to one open document.
 * Marks live in memory (and are drawn as an overlay) until the user uses Save As.
 * JavaFX application thread only.
 */
public class AnnotationStore {

    private final ObservableList<Mark> marks = FXCollections.observableArrayList();
    private final ObservableList<Mark> readOnlyView = FXCollections.unmodifiableObservableList(marks);
    private final ReadOnlyBooleanWrapper dirty = new ReadOnlyBooleanWrapper(false);

    /** Observable, read-only view. Always the same instance, so listeners can be removed again. */
    public ObservableList<Mark> getMarks() {
        return readOnlyView;
    }

    public void add(Mark mark) {
        marks.add(mark);
        dirty.set(true);
    }

    public void remove(Mark mark) {
        if (marks.remove(mark)) {
            dirty.set(true);
        }
    }

    /** Removes and returns the most recently added mark, or null if there is none. */
    public Mark undo() {
        if (marks.isEmpty()) return null;
        Mark removed = marks.remove(marks.size() - 1);
        dirty.set(true);
        return removed;
    }

    public List<Mark> snapshot() {
        return new ArrayList<>(marks);
    }

    public boolean isDirty() {
        return dirty.get();
    }

    public ReadOnlyBooleanProperty dirtyProperty() {
        return dirty.getReadOnlyProperty();
    }

    public void markClean() {
        dirty.set(false);
    }
}
