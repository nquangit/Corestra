package dev.nquangit.corestra.ui.component;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.AWTEvent;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseEvent;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Burp-Repeater-style in-place rename: swaps a {@link JLabel} for a text field in the same slot.
 * Enter, focus loss, a click elsewhere, or removal of the field from the UI commits; Esc cancels.
 * {@code onCommit} runs at most once, only with a non-blank, changed (stripped) name.
 */
public final class InlineEditor {
    private final JLabel label;
    private JTextField field;
    private final Consumer<String> onCommit;
    private final AWTEventListener clickElsewhere;
    private boolean active = true;

    private InlineEditor(JLabel label, Consumer<String> onCommit) {
        this.label = label;
        this.onCommit = onCommit;
        field = field(Objects.toString(label.getText(), ""));
        clickElsewhere = event -> {
            if (event.getID() == MouseEvent.MOUSE_PRESSED && event.getSource() instanceof Component c
                    && !SwingUtilities.isDescendingFrom(c, field)) later(field);
        };
    }

    private JTextField field(String text) {
        JTextField field = new JTextField(text, Math.max(10, text.length() + 2));
        field.setFont(label.getFont());
        field.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UiTheme.pick(new Color(0x2563BE), new Color(0x79B8FF))),
                BorderFactory.createEmptyBorder(0, 2, 0, 2)));
        field.setMinimumSize(new java.awt.Dimension(0, field.getPreferredSize().height));
        field.setName("inlineEditor");
        field.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ESCAPE"), "inlineCancel");
        field.getActionMap().put("inlineCancel", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { cancel(); }
        });
        field.addActionListener(e -> commit());
        // External triggers are deferred so the commit never runs inside a focus transfer, mouse dispatch or remove().
        field.addFocusListener(new FocusAdapter() {
            @Override public void focusLost(FocusEvent e) { if (!e.isTemporary()) later(field); }
        });
        field.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.PARENT_CHANGED) != 0 && e.getChanged().getParent() == null) later(field);
        });
        return field;
    }

    /** Replaces {@code label} (which must have a parent) with an editor holding its text; call on the EDT. */
    public static InlineEditor start(JLabel label, Consumer<String> onCommit) {
        Objects.requireNonNull(onCommit, "onCommit");
        Container parent = Objects.requireNonNull(label.getParent(), "label must be displayed");
        InlineEditor editor = new InlineEditor(label, onCommit);
        editor.open(parent);
        return editor;
    }

    private void open(Container parent) {
        swap(parent, label, field);
        Toolkit.getDefaultToolkit().addAWTEventListener(clickElsewhere, AWTEvent.MOUSE_EVENT_MASK);
        field.selectAll();
        field.requestFocusInWindow();
    }

    /** New name to save, or {@code null} when the edit is blank or unchanged. */
    static String accepted(String original, String typed) {
        if (typed == null || typed.isBlank()) return null;
        String name = typed.strip();
        return name.equals(original) ? null : name;
    }

    public boolean isActive() { return active; }

    public JTextField field() { return field; }

    /** Ends the edit and reports the typed name when it is a real change; a refused name stays in its field. */
    public void commit() {
        if (!finish()) return;
        String name = accepted(label.getText(), field.getText());
        if (name == null) return;
        try {
            onCommit.accept(name);
        } catch (IllegalStateException refused) { // not stored (the store said why): the typed name is not lost
            if (label.getParent() != null) {
                field = field(name); // late focus events of the old field must not commit this one
                active = true;
                open(label.getParent());
            }
            throw refused;
        }
    }

    /** Ends the edit, restoring the label without reporting anything. */
    public void cancel() {
        finish();
    }

    private void later(JTextField from) {
        if (active && from == field) SwingUtilities.invokeLater(() -> { if (from == field) commit(); });
    }

    private boolean finish() {
        if (!active) return false;
        active = false;
        Toolkit.getDefaultToolkit().removeAWTEventListener(clickElsewhere);
        Container parent = field.getParent();
        if (parent != null) swap(parent, field, label);
        return true;
    }

    private static void swap(Container parent, Component out, Component in) {
        int index = java.util.Arrays.asList(parent.getComponents()).indexOf(out);
        Object constraints = parent.getLayout() instanceof BorderLayout layout ? layout.getConstraints(out) : null;
        parent.remove(index);
        parent.add(in, constraints, index);
        parent.revalidate();
        parent.repaint();
    }
}
