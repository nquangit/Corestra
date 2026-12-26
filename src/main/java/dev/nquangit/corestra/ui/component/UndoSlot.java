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
    private Runnable closeToast = () -> { }; // a toast whose Undo would do nothing must not stay on screen

    /** {@code done} says what happened, e.g. "Deleted 3 rules"; {@code undo} runs at most once, on the EDT. */
    public void offer(Component anchor, String done, Runnable undo) {
        clear();
        this.done = done;
        this.undo = undo;
        closeToast = Toast.show(anchor, UiPalette.Tone.INFO, done, "Undo", () -> { if (this.undo == undo) run(); });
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
        if (undo == last) clear();
    }

    /** Forgets the removal, e.g. when its record is gone. */
    public void clear() {
        undo = null;
        closeToast.run();
    }
}
