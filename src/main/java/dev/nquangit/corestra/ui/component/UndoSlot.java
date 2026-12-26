package dev.nquangit.corestra.ui.component;

import java.awt.Component;

/**
 * The last removal of one view that can be taken back: offered in a toast, and kept afterwards for the row menu and
 * Ctrl+Z ({@link RowActions#undo}) until the next removal. The undo itself changes the record as it is then, never
 * an old copy of it.
 */
public final class UndoSlot {
    private String done;
    private Runnable undo;

    /** {@code done} says what happened, e.g. "Deleted 3 rules"; {@code undo} runs at most once, on the EDT. */
    public void offer(Component anchor, String done, Runnable undo) {
        this.done = done;
        this.undo = undo;
        Toast.show(anchor, UiPalette.Tone.INFO, done, "Undo", () -> { if (this.undo == undo) run(); });
    }

    public boolean available() {
        return undo != null;
    }

    /** Menu text, e.g. "Undo: Deleted 3 rules". */
    public String label() {
        return "Undo: " + done;
    }

    /** Takes the change back; a refused undo stays available. */
    public void run() {
        Runnable last = undo;
        if (last == null) return;
        last.run();
        if (undo == last) undo = null;
    }

    /** Forgets the removal, e.g. when its record is gone. */
    public void clear() {
        undo = null;
    }
}
