package dev.nquangit.corestra.ui.component;

/**
 * A view that may hold an edit not saved yet. A drawer whose content implements it is hidden (stashed) instead of
 * closed when the user clicks outside it or presses Esc while this returns {@code true}.
 */
public interface UnsavedChanges {
    /** {@code true} while an edit is open and differs from what is stored. */
    boolean hasUnsavedChanges();
}
