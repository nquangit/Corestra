package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.AbstractButton;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Record editors of the Access Testing workspace as drawers. They keep the old dialog semantics: nothing is stored
 * until Save (the one orange button, also Ctrl+S); a refused save shows the reason next to Save and keeps the drawer
 * open; ✕ / Close with unsaved edits ask Save · Discard · Keep editing.
 */
final class AccessDrawers {
    private AccessDrawers() {
    }

    /** Client property: {@link #watchChanges} skips this subtree (it reloads itself; its edits land elsewhere). */
    static final String NO_WATCH = "corestra.noDirtyWatch";

    /** A form part whose edits the change watcher cannot see (e.g. Burp's message editor). */
    interface DirtySource {
        boolean dirty();
    }

    /** Stores the form; throws with a readable message when the form is invalid. */
    @FunctionalInterface
    interface Save {
        void run();
    }

    /** Opens an editor with one body. */
    static Drawer.Handle editor(Component anchor, String title, Component body, Save save, Runnable afterSave) {
        return editor(anchor, title, body, List.of(), save, afterSave);
    }

    /** Opens an editor with a section nav (empty {@code sections} = {@code body} only). */
    static Drawer.Handle editor(Component anchor, String title, Component body, List<Drawer.Section> sections,
                                Save save, Runnable afterSave) {
        String saved = "Saved \"" + title.replaceFirst("^(Add|Edit) ", "") + "\"";
        return action(anchor, title, body, sections, "Save", () -> {
            save.run();
            return saved;
        }, afterSave);
    }

    /**
     * Opens an editor filled from a stored record: when {@code stored} is no longer what it was on opening, Save asks
     * before it replaces the newer record or stores a deleted one again.
     */
    static Drawer.Handle editor(Component anchor, String title, Component body, List<Drawer.Section> sections,
                                java.util.function.Supplier<? extends java.util.Optional<?>> stored, Save save, Runnable afterSave) {
        java.util.Optional<?> opened = stored.get();
        return editor(anchor, title, body, sections, () -> {
            java.util.Optional<?> now = stored.get();
            if (!now.equals(opened)) {
                String what = now.isEmpty() ? "deleted" : "changed elsewhere";
                String[] options = {"Save anyway", "Keep editing"};
                if (MessageDialogs.showOptionDialog(anchor, "\"" + title.replaceFirst("^Edit ", "") + "\" was " + what
                                + " while it was open here.\n" + (now.isEmpty() ? "Saving stores it again."
                                : "Saving replaces that with what this form shows."), "Not saved yet",
                        JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]) != 0) {
                    throw new IllegalStateException("Not saved: it was " + what);
                }
            }
            save.run();
        }, afterSave);
    }

    /**
     * Opens a drawer whose orange {@code buttonLabel} button runs {@code run} (which returns the toast text, or
     * throws with a readable message), then closes it and calls {@code after}.
     */
    static Drawer.Handle action(Component anchor, String title, Component body, List<Drawer.Section> sections,
                                String buttonLabel, java.util.function.Supplier<String> run, Runnable after) {
        JLabel error = errorLabel();
        JButton saveButton = StyledButton.primary(buttonLabel);
        boolean record = "Save".equals(buttonLabel);
        AtomicBoolean dirty = new AtomicBoolean();
        AtomicReference<Drawer.Handle> handle = new AtomicReference<>();
        Component watched = sections.isEmpty() ? body : null;
        // One drawer of each kind (the panel that opens it + its button) can wait stashed while it has unsaved edits.
        Drawer.Spec spec = new Drawer.Spec(title)
                .key(anchor == null ? null : "access." + anchor.getClass().getSimpleName() + "." + buttonLabel)
                .dirty(() -> dirty.get() || body instanceof DirtySource source && source.dirty())
                .footerText(record ? "Nothing is stored until Save · Esc to close" : "Esc to close")
                .footerButtons(error, saveButton);
        spec = sections.isEmpty() ? spec.body(body) : spec.sections(sections);
        java.util.function.BooleanSupplier store = () -> {
            String toast;
            try {
                if (body != null) FormDialogs.commitEdits(body);
                sections.forEach(section -> FormDialogs.commitEdits(section.component()));
                toast = run.get();
            } catch (RuntimeException exception) {
                error.setText(clip(rootMessage(exception)));
                error.setToolTipText(Tooltips.text(rootMessage(exception)));
                return false;
            }
            if (after != null) after.run();
            if (toast != null && !toast.isBlank()) Toast.success(anchor, toast);
            return true;
        };
        Runnable storeAndClose = () -> {
            if (store.getAsBoolean() && handle.get() != null) handle.get().dispose();
        };
        saveButton.addActionListener(event -> storeAndClose.run());
        if (record) spec.onSave(storeAndClose);
        spec.onCloseRequest(() -> {
            if (!dirty.get() && !(body instanceof DirtySource source && source.dirty())) return true;
            if (!record) return MessageDialogs.confirm(anchor, "Discard what you set here? Nothing was done yet.", title, "Discard", "Keep editing");
            String[] options = {"Save", "Discard", "Keep editing"};
            int choice = MessageDialogs.showOptionDialog(anchor, "\"" + title.replaceFirst("^Edit ", "") + "\" has unsaved changes.",
                    "Unsaved changes", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[2]);
            return choice == 1 || choice == 0 && store.getAsBoolean();
        });
        Runnable markDirty = () -> {
            dirty.set(true);
            error.setText("");
        };
        if (watched != null) watchChanges(watched, markDirty);
        for (Drawer.Section section : sections) watchChanges(section.component(), markDirty);
        handle.set(Drawer.open(anchor, spec));
        return handle.get();
    }

    /** A red one-line message for drawer footers/headers. */
    static JLabel errorLabel() {
        return new JLabel("") {
            @Override
            public Color getForeground() {
                return UiPalette.Tone.BAD.foreground();
            }
        };
    }

    static String rootMessage(Throwable exception) {
        Throwable current = exception;
        // the top-level message is the readable one; unwrap only wrappers (SwingWorker's ExecutionException)
        while ((current.getMessage() == null || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.toString() : current.getMessage();
    }

    private static String clip(String text) {
        String line = text.replace('\n', ' ');
        return line.length() > 90 ? line.substring(0, 89) + "…" : line;
    }

    /** Calls {@code changed} on the first user edit anywhere inside {@code root} (text, toggles, combos, tables, spinners). */
    static void watchChanges(Component root, Runnable changed) {
        if (root instanceof javax.swing.JComponent component && component.getClientProperty(NO_WATCH) != null) return;
        if (root instanceof JTextComponent text && text.isEditable()) {
            text.getDocument().addDocumentListener(new DocumentListener() {
                @Override public void insertUpdate(DocumentEvent e) { changed.run(); }
                @Override public void removeUpdate(DocumentEvent e) { changed.run(); }
                @Override public void changedUpdate(DocumentEvent e) { }
            });
        } else if (root instanceof AbstractButton button && !(root instanceof JButton)) {
            button.addItemListener(event -> changed.run());
        } else if (root instanceof JComboBox<?> combo) {
            combo.addActionListener(event -> changed.run());
        } else if (root instanceof JTable table) {
            table.getModel().addTableModelListener(event -> changed.run());
        } else if (root instanceof JSpinner spinner) {
            spinner.addChangeListener(event -> changed.run());
            JTextComponent field = ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField();
            String opened = field.getText();
            // Half-typed counts too; the field rewriting its own text on focus (remove, then insert) does not.
            watchChanges(field, () -> SwingUtilities.invokeLater(() -> { if (!field.getText().equals(opened)) changed.run(); }));
        }
        if (root instanceof Container container && !(root instanceof JComboBox<?>) && !(root instanceof JSpinner)) {
            for (Component child : container.getComponents()) watchChanges(child, changed);
        }
    }
}
