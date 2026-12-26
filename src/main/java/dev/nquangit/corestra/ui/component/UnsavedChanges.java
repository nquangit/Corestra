package dev.nquangit.corestra.ui.component;

import javax.swing.JFormattedTextField;
import javax.swing.JSpinner;
import java.text.ParseException;

/**
 * A view that may hold an edit not saved yet: the one save model of drawer content. A drawer whose content implements
 * it is hidden (stashed) instead of closed when the user clicks outside it or presses Esc while
 * {@link #hasUnsavedChanges()} is {@code true}, shows a "Not saved" pill in its header meanwhile, and the drawer save
 * hotkey ({@code HotkeyAction.DRAWER_SAVE}, Ctrl+S) calls {@link #saveChanges()}.
 */
public interface UnsavedChanges {
    /** {@code true} while an edit is open and differs from what is stored. Polled while shown: no side effects. */
    boolean hasUnsavedChanges();

    /** Saves the open edit (showing its own errors); returns whether it is stored now. Default: nothing to save here. */
    default boolean saveChanges() {
        return !hasUnsavedChanges();
    }

    /**
     * Asked before the drawer closes (✕, Close) over an open edit: Save, Discard or Keep editing. {@code false} keeps the
     * drawer open. Default: close, for a view that is still there with its edit when opened again.
     */
    default boolean confirmLeave() {
        return true;
    }

    /** Sets the value and replaces typed text, which a spinner keeps when its value does not change. */
    static void show(JSpinner spinner, Object value) {
        spinner.setValue(value);
        ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField().setValue(value);
    }

    /** Whether {@code spinner} shows typed text it has not taken as its value yet. Only reads: the edit goes on. */
    static boolean typing(JSpinner spinner) {
        JFormattedTextField field = ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField();
        try {
            return !field.getText().equals(field.getFormatter().valueToString(spinner.getValue()))
                    && !spinner.getValue().equals(field.getFormatter().stringToValue(field.getText()));
        } catch (ParseException incomplete) {
            return true;
        }
    }
}
