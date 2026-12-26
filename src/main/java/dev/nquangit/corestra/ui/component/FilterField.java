package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.actions.HotkeyAction;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.Color;
import java.awt.event.ActionEvent;
import java.util.Locale;
import java.util.function.Consumer;

/** The filter above a list or table: clear button, "12 of 200", Ctrl+F from {@code scope}, Esc clears and then leaves. */
public final class FilterField extends JTextField {
    /** Lists with fewer items show no filter. */
    public static final int FROM = 15;
    private final JLabel count = new JLabel() {
        @Override public Color getForeground() { return UiPalette.muted(); }
    };

    /** {@code changed} gets the lower-case, trimmed text after every edit, on the EDT. */
    public FilterField(String placeholder, JComponent scope, Consumer<String> changed) {
        super(14);
        putClientProperty("JTextField.placeholderText", placeholder);
        putClientProperty("JTextField.showClearButton", true);
        count.setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 6));
        putClientProperty("JTextField.trailingComponent", count);
        getAccessibleContext().setAccessibleName(placeholder);
        getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { changed.accept(filter()); }
            @Override public void removeUpdate(DocumentEvent event) { changed.accept(filter()); }
            @Override public void changedUpdate(DocumentEvent event) { }
        });
        scope.getActionMap().put("corestra.filter", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) {
                requestFocusInWindow();
                selectAll();
            }

            @Override public boolean isEnabled() { return isShowing(); }
        });
        HotkeyBinder.bind(scope, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, HotkeyAction.FILTER_LIST, "corestra.filter");
        getInputMap().put(KeyStroke.getKeyStroke("ESCAPE"), "corestra.filterEscape");
        getActionMap().put("corestra.filterEscape", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) {
                if (getText().isEmpty()) transferFocus(); else setText("");
            }
        });
    }

    /** The lower-case, trimmed text; empty = everything is shown. */
    public String filter() {
        return getText().strip().toLowerCase(Locale.ROOT);
    }

    /** Says how much is hidden; nothing while everything is shown. */
    public void setCount(int shown, int total) {
        count.setText(shown == total ? "" : shown + " of " + total);
    }

    /** The "12 of 200" shown now, or empty. */
    public String countText() {
        return count.getText();
    }
}
